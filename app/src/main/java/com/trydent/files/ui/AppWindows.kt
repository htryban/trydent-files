package com.trydent.files.ui

import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import com.trydent.files.AppContainer
import com.trydent.files.SecondWindowActivity
import com.trydent.files.core.vfs.FsLocation

/**
 * The app's file browser windows: the main one and, on a device with two screens (AYN Thor, a phone on
 * a monitor), a second one on the other screen. A display is a separate surface to Android, so one
 * window can't span both; instead each has a window of its own in this one process. They share the
 * clipboard, transfers and settings, and each is the other's "other pane" (see [Navigator.otherLocation]).
 *
 * What the app has only one of goes to one window: messages and dialogs to the [isActive] one, the photo,
 * video and audio players to the one that [ownsPlayers].
 */
object AppWindows {
    const val MAIN = "main"
    const val SECOND = "second"

    private val navs = mutableStateMapOf<String, NavState>()
    /** How many activities of each window are started (two for a moment while one is recreated). */
    private val started = mutableStateMapOf<String, Int>()
    private var last by mutableStateOf(MAIN)
    private var playerWindow by mutableStateOf(MAIN)
    /** Closes the second window's activity, while there is one. */
    private var closeSecond: (() -> Unit)? = null

    /** The second window exists (its screen may be showing another app). */
    val secondOpen: Boolean get() = SECOND in navs

    private fun isStarted(id: String) = (started[id] ?: 0) > 0

    /** The window used last, or the one still showing when that one isn't. */
    fun isActive(id: String): Boolean =
        id == if (isStarted(last)) last else started.entries.firstOrNull { it.value > 0 }?.key ?: last

    /** The players show in this window. */
    fun ownsPlayers(id: String) = playerWindow == id

    /** The other window's navigation, while it is on screen. */
    fun otherThan(id: String): NavState? = navs.entries.firstOrNull { it.key != id && isStarted(it.key) }?.value

    /**
     * The user touched window [id] (or pressed a key in it). A player that is open stays where it is, so
     * a picture on one screen can be swapped by tapping files on the other; the next one opens here.
     */
    fun used(id: String, c: AppContainer) {
        last = id
        if (playerWindow == id) return
        val open = c.viewer.session != null || c.video.active || c.audio.expanded
        if (open && isStarted(playerWindow)) return
        // Left open in a window that is off screen now: it would jump to this one.
        if (open) closePlayers(c)
        playerWindow = id
    }

    private fun closePlayers(c: AppContainer) {
        c.viewer.close()
        c.video.close()
        c.audio.expanded = false
    }

    fun attach(id: String, nav: NavState) { navs[id] = nav }

    fun detach(id: String, nav: NavState) { if (navs[id] === nav) navs.remove(id) }

    fun onStart(id: String) { started[id] = (started[id] ?: 0) + 1 }

    fun onStop(id: String) {
        val n = (started[id] ?: 0) - 1
        if (n > 0) started[id] = n else started.remove(id)
    }

    fun onSecondCreated(close: () -> Unit) { closeSecond = close }

    /** The second window is gone for good: what it was playing goes with it. */
    fun onSecondFinished(c: AppContainer) {
        closeSecond = null
        if (playerWindow == SECOND) { closePlayers(c); playerWindow = MAIN }
        if (last == SECOND) last = MAIN
    }

    fun closeSecond() { closeSecond?.invoke() }

    /**
     * Opens the second window on [display], in the folder of the main window's other pane: opening it is
     * moving that pane to the other screen.
     */
    fun openSecond(activity: Activity, display: Int): Boolean {
        val nav = navs[MAIN]
        val start = nav?.let { (it.panes[1 - it.activePane].lastOrNull() as? Route.Browse)?.location }
        return try {
            activity.startActivity(
                intent(activity, start),
                ActivityOptions.makeBasic().setLaunchDisplayId(display).toBundle(),
            )
            true
        } catch (_: SecurityException) {
            // A display that doesn't take other apps' windows.
            false
        }
    }

    private fun intent(context: Context, start: FsLocation?) = Intent(context, SecondWindowActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        .apply { if (start != null) putExtra(SecondWindowActivity.EXTRA_START, "${start.fsId}\n${start.path}") }

    /** Debug: the only displays to consider, so tests on hidden ones never open a window on the real screen. */
    var debugDisplays by mutableStateOf<Set<Int>?>(null)

    /** A display other than [current] that the second window can open on. */
    fun otherDisplay(context: Context, current: Int): Int? {
        val displays = context.getSystemService(DisplayManager::class.java).displays
        return displays.firstOrNull { d ->
            d.displayId != current && debugDisplays.let { it == null || d.displayId in it } && d.isValid && d.flags and Display.FLAG_PRIVATE == 0 && (
                Build.VERSION.SDK_INT < 29 || context.getSystemService(ActivityManager::class.java)
                    .isActivityStartAllowedOnDisplay(context, d.displayId, intent(context, null))
                )
        }?.displayId
    }

    @Suppress("DEPRECATION")
    fun displayOf(activity: Activity): Int = activity.windowManager.defaultDisplay.displayId
}

/** Which of the [AppWindows] this is. */
val LocalWindowId = staticCompositionLocalOf { AppWindows.MAIN }

/** A second screen to open a window on, kept up to date as displays come and go; null when there is none. */
@Composable
fun rememberOtherDisplay(activity: Activity?): Int? {
    // Also after this window moves to another display, which changes its configuration.
    val config = LocalConfiguration.current
    var other by remember { mutableStateOf<Int?>(null) }
    DisposableEffect(activity, config, AppWindows.debugDisplays) {
        if (activity == null) return@DisposableEffect onDispose { }
        val dm = activity.getSystemService(DisplayManager::class.java)
        fun look() { other = AppWindows.otherDisplay(activity, AppWindows.displayOf(activity)) }
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = look()
            override fun onDisplayRemoved(displayId: Int) = look()
            override fun onDisplayChanged(displayId: Int) {}
        }
        look()
        dm.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        onDispose { dm.unregisterDisplayListener(listener) }
    }
    return other
}
