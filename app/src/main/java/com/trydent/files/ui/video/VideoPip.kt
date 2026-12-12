package com.trydent.files.ui.video

import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Rational
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.trydent.files.R
import com.trydent.files.core.video.VideoController

/** Picture-in-picture for the video player: the activity forwards its callbacks here. */
object VideoPip {
    const val ACTION_PLAY_PAUSE = "com.trydent.files.VIDEO_PLAY_PAUSE"
    const val ACTION_AUDIO_ONLY = "com.trydent.files.VIDEO_AUDIO_ONLY"

    fun supported(activity: Activity) =
        Build.VERSION.SDK_INT >= 26 && activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun params(activity: Activity, video: VideoController, autoEnter: Boolean): PictureInPictureParams {
        // The window only takes ratios between about 1:2.4 and 2.4:1.
        val ratio = (video.aspect.takeIf { it > 0f } ?: (16f / 9f)).coerceIn(0.42f, 2.38f)
        val playing = video.playing
        val toggle = PendingIntent.getBroadcast(
            activity, 0, Intent(ACTION_PLAY_PAUSE).setPackage(activity.packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val label = if (playing) "Pause" else "Play"
        val action = RemoteAction(
            Icon.createWithResource(activity, if (playing) R.drawable.ic_pip_pause else R.drawable.ic_pip_play), label, label, toggle,
        )
        val audioOnly = RemoteAction(
            Icon.createWithResource(activity, R.drawable.ic_pip_audio), "Audio only", "Play audio only",
            PendingIntent.getBroadcast(
                activity, 1, Intent(ACTION_AUDIO_ONLY).setPackage(activity.packageName),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        // The headphones go first; a window that shows only one button keeps play and pause.
        val actions = if (activity.maxNumPictureInPictureActions >= 2) listOf(audioOnly, action) else listOf(action)
        return PictureInPictureParams.Builder()
            .setAspectRatio(Rational((ratio * 1000).toInt(), 1000))
            .setActions(actions)
            .apply { if (Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(autoEnter).setSeamlessResizeEnabled(true) }
            .build()
    }

    /** Keeps the window's ratio, play button and auto-enter (Home while playing) in step with the video. */
    fun update(activity: Activity, video: VideoController) {
        if (!supported(activity)) return
        try {
            // Loading the next video counts: Home pressed between two videos should still shrink.
            activity.setPictureInPictureParams(params(activity, video, autoEnter = video.active && (video.playing || video.buffering)))
        } catch (_: IllegalStateException) {
        }
    }

    /** The player closed: Home must not shrink the app into a window with nothing to show. */
    fun clear(activity: Activity) {
        if (Build.VERSION.SDK_INT < 31 || !supported(activity)) return
        try {
            activity.setPictureInPictureParams(PictureInPictureParams.Builder().setAutoEnterEnabled(false).build())
        } catch (_: IllegalStateException) {
        }
    }

    fun enter(activity: Activity, video: VideoController) {
        if (!supported(activity) || !video.active) return
        try {
            activity.enterPictureInPictureMode(params(activity, video, autoEnter = true))
        } catch (_: IllegalStateException) {
        }
    }

    /** Android 11 and older don't enter by themselves. */
    fun onUserLeaveHint(activity: Activity, video: VideoController) {
        if (Build.VERSION.SDK_INT < 31 && video.active && (video.playing || video.buffering) && !video.inPip) enter(activity, video)
    }

    fun onModeChanged(activity: Activity, video: VideoController, inPip: Boolean) {
        video.inPip = inPip && video.active
        if (inPip || !video.active) return
        // Closing the small window ends here with the activity stopped (or about to be): close the player too.
        val owner = activity as? LifecycleOwner ?: return
        if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            video.close()
        } else {
            Handler(Looper.getMainLooper()).postDelayed({
                if (video.active && !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) video.close()
            }, 400)
        }
    }

    fun onStop(activity: Activity, video: VideoController) {
        video.onActivityStopped(pip = video.inPip || (Build.VERSION.SDK_INT >= 24 && activity.isInPictureInPictureMode))
    }
}
