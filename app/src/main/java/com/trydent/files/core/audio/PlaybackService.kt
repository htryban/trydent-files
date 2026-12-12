@file:OptIn(UnstableApi::class)

package com.trydent.files.core.audio

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.trydent.files.MainActivity
import com.trydent.files.TrydentApp
import com.trydent.files.core.util.FileOpener
import com.trydent.files.core.video.VideoDataSourceFactory
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Owns the ExoPlayer, so playback goes on with the app in the background: the standard media
 * notification, lock screen and headset buttons come with the session. The app's own UI
 * talks to it through a MediaController (see [AudioController]).
 */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val app = application as TrydentApp
        val copies = ConcurrentHashMap<String, File>()
        val resolver = ResolvingDataSource.Resolver { spec: DataSpec ->
            if (spec.uri.scheme != LazyAudioUri.SCHEME) return@Resolver spec
            val key = spec.uri.toString()
            val file = copies[key]?.takeIf { it.exists() } ?: run {
                val location = LazyAudioUri.location(spec.uri) ?: throw IOException("Unknown file")
                // Runs on the player's loading thread, so waiting here shows as buffering.
                try {
                    runBlocking {
                        val fs = app.container.fileSystems[location]
                        FileOpener.readableFile(app, fs, fs.stat(location.path))
                    }
                } catch (e: IOException) {
                    throw e
                } catch (e: Exception) {
                    throw IOException(e.message ?: "Couldn't read the file", e)
                }.also { copies[key] = it }
            }
            spec.withUri(Uri.fromFile(file))
        }
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(this).setDataSourceFactory(ResolvingDataSource.Factory(VideoDataSourceFactory(this, app.container.fileSystems), resolver)),
            )
            // Audio focus (calls, other players) and unplugged headphones are ExoPlayer's to handle.
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true,
            )
            .setHandleAudioBecomingNoisy(true)
            // Videos handed over from the video player play their sound only.
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_EXPAND_AUDIO, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(open)
            .setCallback(object : MediaSession.Callback {
                // Only this app and the system (notification, Bluetooth) may drive the player.
                override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult =
                    if (controller.packageName == packageName || controller.isTrusted) MediaSession.ConnectionResult.accept(
                        MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS, MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS,
                    ) else MediaSession.ConnectionResult.reject()
            })
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}
