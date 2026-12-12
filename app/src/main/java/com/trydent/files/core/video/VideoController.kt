@file:OptIn(UnstableApi::class)

package com.trydent.files.core.video

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.trydent.files.core.audio.AudioController
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileSystems
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

/**
 * The built-in video player: the videos it was opened with, and its own ExoPlayer, which only
 * exists while a video is open (no service or notification). One per process, in AppContainer,
 * so a video survives configuration changes and picture-in-picture.
 */
@Stable
class VideoController(
    private val context: Context,
    private val fileSystems: FileSystems,
    private val message: (String) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val resume = ResumeStore(context)
    private var loadJob: Job? = null
    private var saveJob: Job? = null

    /** Null when no video is open. */
    var player by mutableStateOf<ExoPlayer?>(null)
        private set
    var items by mutableStateOf<List<FileItem>>(emptyList())
        private set
    var index by mutableIntStateOf(0)
        private set
    val current: FileItem? get() = items.getOrNull(index)
    val active: Boolean get() = player != null

    var playing by mutableStateOf(false)
        private set
    /** Waiting for data: loading, or after a seek. */
    var buffering by mutableStateOf(true)
        private set
    /** The last video played to its end and there is no next one. */
    var ended by mutableStateOf(false)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    /** Width over height as shown, 0 until known. */
    var aspect by mutableFloatStateOf(0f)
        private set
    var speed by mutableFloatStateOf(1f)
        private set
    var tracks by mutableStateOf(Tracks.EMPTY)
        private set
    var cues by mutableStateOf<List<Cue>>(emptyList())
        private set
    var error by mutableStateOf<PlaybackException?>(null)
        private set
    /** Where the video picked up from the last time, until the notice goes away. */
    var resumedAt by mutableStateOf<Long?>(null)
    /** Debug: no sound and no audio focus, so other apps keep playing while this is tested. */
    var quiet = false
        private set
    /** In the small picture-in-picture window: the UI shows only the video. */
    var inPip by mutableStateOf(false)

    val hasNext: Boolean get() = index < items.lastIndex
    val hasPrevious: Boolean get() = index > 0

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = sync(player)

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            aspect = if (videoSize.width > 0 && videoSize.height > 0) videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height else 0f
        }

        override fun onCues(cueGroup: CueGroup) { cues = cueGroup.cues }

        override fun onPlayerError(error: PlaybackException) {
            this@VideoController.error = error
            saveProgress()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState != Player.STATE_ENDED) return
            saveProgress()
            if (hasNext) next() else ended = true
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying) saveProgress()
        }
    }

    private fun sync(p: Player) {
        playing = p.isPlaying
        buffering = p.playWhenReady && p.playbackState == Player.STATE_BUFFERING || p.playbackState == Player.STATE_IDLE && error == null
        durationMs = p.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0) ?: 0L
        speed = p.playbackParameters.speed
        tracks = p.currentTracks
        if (p.playbackState != Player.STATE_ENDED) ended = false
    }

    /** Plays [item], with the other videos among [siblings] a next and previous away. */
    fun open(siblings: List<FileItem>, item: FileItem, quiet: Boolean = false) {
        close()
        this.quiet = quiet
        val videos = siblings.filter(VideoFiles::playable)
        val start = videos.indexOfFirst { it.location == item.location }
        items = if (start >= 0) videos else listOf(item)
        val p = ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(context).setDataSourceFactory(VideoDataSourceFactory(context, fileSystems)))
            // Audio focus (the music player, calls) and unplugged headphones are ExoPlayer's to handle.
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), !quiet,
            )
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
        // Subtitles start off; the menu turns them on.
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        if (quiet) p.volume = 0f
        p.addListener(listener)
        player = p
        saveJob = scope.launch {
            while (true) {
                delay(10_000)
                if (playing) saveProgress()
            }
        }
        load(if (start >= 0) start else 0)
    }

    private fun load(i: Int) {
        val p = player ?: return
        val item = items.getOrNull(i) ?: return
        index = i
        error = null
        ended = false
        buffering = true
        cues = emptyList()
        aspect = 0f
        durationMs = 0L
        resumedAt = null
        loadJob?.cancel()
        loadJob = scope.launch {
            val subs = sidecars(item)
            val saved = resume.get(item.location.toString())
            val mediaItem = MediaItem.Builder()
                .setMediaId(item.location.toString())
                .setUri(uriFor(item))
                .setMediaMetadata(MediaMetadata.Builder().setTitle(item.name.substringBeforeLast('.')).build())
                .setSubtitleConfigurations(subs.map { s ->
                    MediaItem.SubtitleConfiguration.Builder(uriFor(s.item))
                        .setMimeType(s.mime)
                        .setLanguage(s.language)
                        .setLabel(s.language?.let { l -> java.util.Locale.forLanguageTag(l).displayLanguage.takeIf { it.isNotBlank() && it != l } } ?: s.language ?: "Subtitles file")
                        .build()
                })
                .build()
            p.setMediaItem(mediaItem, saved ?: 0L)
            p.prepare()
            p.play()
            if (saved != null) resumedAt = saved
        }
    }

    private suspend fun sidecars(item: FileItem): List<SidecarSubtitle> = try {
        val folder = item.location.parent ?: return emptyList()
        val list = fileSystems[folder].list(folder.path)
        SidecarSubtitles.find(item, list)
    } catch (_: Exception) {
        emptyList()
    }

    /** Files this process can read play in place; everything else is streamed. */
    private fun uriFor(item: FileItem): Uri {
        val fs = fileSystems[item.location]
        val local = fs.localPath(item.path)?.let(::File)?.takeIf { it.canRead() }
        return if (local != null) Uri.fromFile(local) else StreamUri.of(item.location, item.size)
    }

    fun togglePlay() {
        val p = player ?: return
        if (p.playbackState == Player.STATE_ENDED) p.seekTo(0)
        if (p.isPlaying) p.pause() else p.play()
    }

    fun pause() { player?.pause() }

    /**
     * "Audio only": the audio player takes over this video where it is, with the sibling videos as
     * its queue, and this player closes. A quiet (debug) session hands over paused and muted.
     */
    fun handOffToAudio(audio: AudioController, expand: Boolean) {
        val p = player ?: return
        val item = current ?: return
        val queue = items
        val position = p.currentPosition
        val wasPlaying = p.playWhenReady && !ended
        val q = quiet
        close()
        audio.openVideos(fileSystems, queue, item, position, play = wasPlaying && !q, expand = expand, quiet = q)
    }

    fun seekTo(ms: Long) {
        val p = player ?: return
        ended = false
        p.seekTo(ms.coerceIn(0L, if (durationMs > 0) durationMs else Long.MAX_VALUE))
    }

    fun seekBy(deltaMs: Long) { player?.let { seekTo(it.currentPosition + deltaMs) } }

    fun next() { if (hasNext) { saveProgress(); load(index + 1) } }

    fun previous() { if (hasPrevious) { saveProgress(); load(index - 1) } }

    /** Starts the current video over from its beginning (the "Resumed at" notice's action). */
    fun startOver() {
        resumedAt = null
        seekTo(0)
    }

    fun retry() {
        val p = player ?: return
        error = null
        p.prepare()
        p.play()
    }

    fun changeSpeed(s: Float) { player?.setPlaybackSpeed(s) }

    fun selectTrack(type: Int, group: Tracks.Group?, trackIndex: Int) {
        val p = player ?: return
        val b = p.trackSelectionParameters.buildUpon()
        if (group == null) {
            b.setTrackTypeDisabled(type, true)
        } else {
            b.setTrackTypeDisabled(type, false).setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
        }
        p.trackSelectionParameters = b.build()
    }

    fun position(): Long = player?.currentPosition ?: 0L
    fun buffered(): Long = player?.bufferedPosition ?: 0L

    private fun saveProgress() {
        val p = player ?: return
        val item = current ?: return
        if (p.playbackState == Player.STATE_IDLE && error != null) return
        val duration = p.duration.takeIf { it != C.TIME_UNSET } ?: return
        resume.update(item.location.toString(), p.currentPosition, duration, p.playbackState == Player.STATE_ENDED)
    }

    /** The activity stopped: a video in the small window was closed there; otherwise it just pauses. */
    fun onActivityStopped(pip: Boolean) {
        if (!active) return
        if (pip) close() else pause()
    }

    fun close() {
        val p = player ?: return
        saveProgress()
        loadJob?.cancel()
        saveJob?.cancel()
        player = null
        p.removeListener(listener)
        p.release()
        items = emptyList()
        index = 0
        playing = false
        buffering = true
        ended = false
        durationMs = 0
        aspect = 0f
        speed = 1f
        tracks = Tracks.EMPTY
        cues = emptyList()
        error = null
        resumedAt = null
        inPip = false
    }
}
