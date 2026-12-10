package com.trydent.files.core.audio

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.video.StreamUri
import com.trydent.files.core.video.VideoFiles
import com.trydent.files.core.vfs.FileSystems
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The built-in audio player's state, for the UI. The ExoPlayer lives in [PlaybackService]; this
 * holds a MediaController to it, and mirrors what the screens show. One per process, in AppContainer,
 * so it outlives screens and configuration changes.
 */
@Stable
class AudioController(private val context: Context, private val message: (String) -> Unit) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var controller: MediaController? = null
    private var connecting: ListenableFuture<MediaController>? = null
    private val afterConnect = ArrayList<(MediaController) -> Unit>()
    private var failures = 0

    /** The tracks, in the order of the list they were opened from. */
    var queue by mutableStateOf<List<FileItem>>(emptyList())
        private set
    var index by mutableIntStateOf(0)
        private set
    /** Whether the full player is showing (otherwise the mini player). */
    var expanded by mutableStateOf(false)
    var playing by mutableStateOf(false)
        private set
    /** Playback is wanted but waiting for data: a cloud file being fetched, a track loading. */
    var buffering by mutableStateOf(false)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    var title by mutableStateOf<String?>(null)
        private set
    var artist by mutableStateOf<String?>(null)
        private set
    var album by mutableStateOf<String?>(null)
    /** The format of the audio track being played (codec, bitrate, sample rate), once the player knows it. */
    var audioFormat by mutableStateOf<androidx.media3.common.Format?>(null)
        private set
    var artwork by mutableStateOf<ByteArray?>(null)
        private set
    var repeatMode by mutableIntStateOf(Player.REPEAT_MODE_OFF)
        private set
    var shuffle by mutableStateOf(false)
        private set
    var speed by mutableFloatStateOf(1f)
        private set
    /** The UI should ask for the notification permission (Android 13+, once). */
    var askNotifications by mutableStateOf(false)
        private set

    val active: Boolean get() = queue.isNotEmpty()
    val current: FileItem? get() = queue.getOrNull(index)

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = sync(player)

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) failures = 0
        }

        override fun onPlayerError(error: PlaybackException) {
            val p = controller ?: return
            message("Couldn't play “${queue.getOrNull(p.currentMediaItemIndex)?.name ?: "this file"}”")
            // Carry on with the next track, unless every one has failed in a row.
            if (++failures < queue.size && p.hasNextMediaItem()) {
                p.seekToNextMediaItem()
                p.prepare()
                p.play()
            }
        }
    }

    private fun sync(p: Player) {
        playing = p.isPlaying
        buffering = p.playWhenReady && p.playbackState == Player.STATE_BUFFERING
        if (p.mediaItemCount > 0) index = p.currentMediaItemIndex
        durationMs = p.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0) ?: 0L
        repeatMode = p.repeatMode
        shuffle = p.shuffleModeEnabled
        speed = p.playbackParameters.speed
        val md = p.mediaMetadata
        title = (md.title ?: md.displayTitle)?.toString()
        artist = (md.artist ?: md.albumArtist)?.toString()
        album = md.albumTitle?.toString()
        audioFormat = p.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
            ?.takeIf { it.length > 0 }?.getTrackFormat(0)
        val art = md.artworkData
        if (art == null) artwork = null else if (artwork?.contentEquals(art) != true) artwork = art
    }

    /** Plays [item], with the other audio files among [siblings] as the queue. */
    fun open(fileSystems: FileSystems, siblings: List<FileItem>, item: FileItem) {
        val tracks = siblings.filter(AudioFiles::playable)
        val list = if (tracks.any { it.location == item.location }) tracks else listOf(item)
        val start = list.indexOfFirst { it.location == item.location }
        scope.launch {
            val items = withContext(Dispatchers.IO) { list.map { mediaItem(fileSystems, it) } }
            queue = list
            index = start
            title = item.name.substringBeforeLast('.')
            artist = null
            album = null
            artwork = null
            durationMs = 0
            buffering = true
            failures = 0
            expanded = true
            withController {
                it.volume = 1f // a quiet video handoff may have muted it
                it.setMediaItems(items, start, 0L)
                it.prepare()
                it.play()
            }
            if (Build.VERSION.SDK_INT >= 33 && !askedNotifications() &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) askNotifications = true
        }
    }

    /**
     * The video player's "audio only": plays [videos] (siblings of [item]) from [positionMs] in [item].
     * Remote videos stream (the service reads trydent-video:// itself). [quiet]: debug, muted.
     */
    fun openVideos(
        fileSystems: FileSystems, videos: List<FileItem>, item: FileItem, positionMs: Long,
        play: Boolean, expand: Boolean, quiet: Boolean,
    ) {
        val list = if (videos.any { it.location == item.location }) videos else listOf(item)
        val start = list.indexOfFirst { it.location == item.location }
        scope.launch {
            val frame = withContext(Dispatchers.IO) { videoFrame(fileSystems, item, positionMs) }
            val items = withContext(Dispatchers.IO) { list.mapIndexed { i, v -> mediaItem(fileSystems, v, frame.takeIf { i == start }) } }
            queue = list
            index = start
            title = item.name.substringBeforeLast('.')
            artist = null
            album = null
            artwork = frame
            durationMs = 0
            buffering = play
            failures = 0
            expanded = expand
            withController {
                it.volume = if (quiet) 0f else 1f
                it.setMediaItems(items, start, positionMs)
                it.prepare()
                if (play) it.play() else it.pause()
            }
        }
    }

    /** A small JPEG of the picture at [positionMs], for a local video; the art of its audio player. */
    private fun videoFrame(fileSystems: FileSystems, item: FileItem, positionMs: Long): ByteArray? = try {
        val path = fileSystems[item.location].localPath(item.path)
        if (path == null) null else {
            val r = android.media.MediaMetadataRetriever()
            try {
                r.setDataSource(path)
                r.getFrameAtTime(positionMs * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { bmp ->
                    val scaled = android.graphics.Bitmap.createScaledBitmap(bmp, 512, 512 * bmp.height / bmp.width.coerceAtLeast(1), true)
                    java.io.ByteArrayOutputStream().also { scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
                }
            } finally {
                r.release()
            }
        }
    } catch (_: Exception) {
        null
    }

    private fun mediaItem(fileSystems: FileSystems, item: FileItem, art: ByteArray? = null): MediaItem {
        val fs = fileSystems[item.location]
        val local = fs.localPath(item.path)?.let(::File)?.takeIf { it.canRead() }
        val uri: Uri = when {
            local != null -> Uri.fromFile(local)
            VideoFiles.playable(item) -> StreamUri.of(item.location, item.size)
            else -> LazyAudioUri.of(item.location)
        }
        val builder = MediaItem.Builder()
            .setMediaId(item.location.toString())
            .setUri(uri)
            .setMediaMetadata(
                MediaMetadata.Builder().setTitle(item.name.substringBeforeLast('.')).setIsPlayable(true)
                    .apply { if (art != null) setArtworkData(art, MediaMetadata.PICTURE_TYPE_FRONT_COVER) }.build(),
            )
        item.resolvedMime.takeIf { it.startsWith("audio/") }?.let(builder::setMimeType)
        return builder.build()
    }

    /** Runs [block] on the controller, connecting to the service first if needed. */
    private fun withController(block: (MediaController) -> Unit) {
        controller?.let { block(it); return }
        afterConnect += block
        if (connecting != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        connecting = future
        future.addListener({
            // Closed while connecting: this one was released.
            if (connecting !== future) return@addListener
            connecting = null
            val c = try {
                future.get()
            } catch (e: Exception) {
                afterConnect.clear()
                message("Couldn't start the audio player")
                reset()
                return@addListener
            }
            controller = c
            c.addListener(listener)
            val pending = afterConnect.toList()
            afterConnect.clear()
            pending.forEach { it(c) }
            sync(c)
        }, ContextCompat.getMainExecutor(context))
    }

    private fun reset() {
        queue = emptyList()
        index = 0
        expanded = false
        playing = false
        buffering = false
        title = null
        artist = null
        album = null
        artwork = null
        durationMs = 0
    }

    /** Stops playback, clears the queue and lets the service go. */
    fun close() {
        controller?.let {
            it.stop()
            it.clearMediaItems()
            it.release()
        }
        controller = null
        connecting?.let { MediaController.releaseFuture(it) }
        connecting = null
        afterConnect.clear()
        reset()
        context.stopService(Intent(context, PlaybackService::class.java))
    }

    fun positionMs(): Long = controller?.currentPosition?.coerceAtLeast(0) ?: 0L

    fun togglePlay() {
        val p = controller ?: return
        if (p.isPlaying) { p.pause(); return }
        if (p.playbackState == Player.STATE_ENDED) p.seekTo(p.currentMediaItemIndex, 0L)
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        p.play()
    }

    fun seekTo(ms: Long) { controller?.seekTo(ms) }
    fun skipBack() { controller?.seekBack() }
    fun skipForward() { controller?.seekForward() }
    fun next() { controller?.seekToNextMediaItem() }
    fun previous() { controller?.seekToPrevious() }

    fun playAt(i: Int) {
        val p = controller ?: return
        p.seekToDefaultPosition(i)
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        p.play()
    }

    fun cycleRepeat() {
        controller?.repeatMode = when (repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }

    fun toggleShuffle() { controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } }
    fun changeSpeed(value: Float) { controller?.setPlaybackSpeed(value) }

    private val prefs get() = context.getSharedPreferences("audio", Context.MODE_PRIVATE)
    private fun askedNotifications() = prefs.getBoolean("asked_notifications", false)

    /** The permission prompt has been shown (or can't be): don't ask again. */
    fun notificationsAsked() {
        askNotifications = false
        prefs.edit().putBoolean("asked_notifications", true).apply()
    }
}
