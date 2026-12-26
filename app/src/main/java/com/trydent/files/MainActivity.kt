package com.trydent.files

import kotlinx.coroutines.launch
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.view.KeyEvent
import android.view.MotionEvent
import com.trydent.files.ui.AppRoot
import com.trydent.files.ui.AppWindows
import com.trydent.files.ui.LocalWindowId
import com.trydent.files.ui.video.VideoPip
import com.trydent.files.ui.theme.TrydentTheme

open class MainActivity : ComponentActivity() {
    /** Which of the app's windows this is (see [AppWindows]); [SecondWindowActivity] is the other. */
    protected open val windowId: String get() = AppWindows.MAIN
    /** The folder to open in, instead of the start folder from Settings. */
    protected open val startAt: com.trydent.files.core.vfs.FsLocation? get() = null

    /** A second copy the launcher stacked on the app's task: it closes at once (see [onCreate]). */
    private var duplicate = false

    override fun onCreate(savedInstanceState: Bundle?) {
        // The launcher icon on a task something else started (a notification, the installer, a debug
        // intent) stacks a fresh copy on top, with fresh navigation: the left pane back at Home. Close
        // it, and the copy underneath, with everything where the user left it, shows again.
        if (!isTaskRoot && intent?.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)) {
            duplicate = true
            super.onCreate(savedInstanceState)
            finish()
            return
        }
        val container = (application as TrydentApp).container
        installSplashScreen().setKeepOnScreenCondition { !container.settings.settings.value.loaded }
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        applyDebugExtras(intent)
        expandAudioIfAsked(intent)
        openBackupIfAsked(intent)
        openLiveLogsIfAsked(intent)
        resumeIfAsked(intent)
        showIfAsked(intent)
        setContent {
            val settings by container.settings.settings.collectAsStateWithLifecycle()
            TrydentTheme(settings.themeMode, settings.dynamicColor, settings.pureBlack) {
                CompositionLocalProvider(LocalAppContainer provides container, LocalWindowId provides windowId) {
                    AppRoot(startAt)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (duplicate) return
        applyDebugExtras(intent)
        expandAudioIfAsked(intent)
        openBackupIfAsked(intent)
        openLiveLogsIfAsked(intent)
        resumeIfAsked(intent)
        showIfAsked(intent)
    }

    /** The viewer window's "Show in folder": "<file|folder>\n<fsId>\n<path>". */
    private fun showIfAsked(intent: Intent?) {
        val parts = intent?.getStringExtra(EXTRA_SHOW)?.split('\n') ?: return
        intent.removeExtra(EXTRA_SHOW)
        if (parts.size == 3) ShowRequest.pending.value = ShowRequest.Show(com.trydent.files.core.vfs.FsLocation(parts[1], parts[2]), parts[0] == "folder")
    }

    // Before the views get it: what a tap opens belongs to the window it was made in.
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) used()
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) used()
        return super.dispatchKeyEvent(event)
    }

    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        if (isTopResumedActivity && !duplicate) used()
    }

    private fun used() = AppWindows.used(windowId, (application as TrydentApp).container)

    override fun onStart() {
        super.onStart()
        if (!duplicate) AppWindows.onStart(windowId)
    }

    /** Home gesture, Recents or another app: the user left on purpose, so the app keeps its place. */
    private var leftOnPurpose = false

    override fun onResume() {
        super.onResume()
        leftOnPurpose = false
    }

    // Picture-in-picture for the video player (see ui/video/VideoPip.kt).
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (duplicate) return
        leftOnPurpose = true
        if (AppWindows.ownsPlayers(windowId)) VideoPip.onUserLeaveHint(this, (application as TrydentApp).container.video)
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (duplicate || !AppWindows.ownsPlayers(windowId)) return
        VideoPip.onModeChanged(this, (application as TrydentApp).container.video, isInPictureInPictureMode)
    }

    override fun onStop() {
        super.onStop()
        if (duplicate) return
        AppWindows.onStop(windowId)
        // Back out of the app (Android 12+ keeps the activity): the next launch opens at the start folder again.
        val container = (application as TrydentApp).container
        if (windowId == AppWindows.MAIN && !leftOnPurpose && !isChangingConfigurations && !isInPictureInPictureMode && AppStart.atBrowseRoot() &&
            container.settings.settings.value.startFolder != null
        ) AppStart.reset()
        if (AppWindows.ownsPlayers(windowId)) VideoPip.onStop(this, (application as TrydentApp).container.video)
    }

    /** The media notification opens the app with the full audio player. */
    private fun expandAudioIfAsked(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_EXPAND_AUDIO, false) == true) (application as TrydentApp).container.audio.let { if (it.active) it.expanded = true }
    }

    /** A backup notification opens that backup's history (works in release builds too). */
    private fun openBackupIfAsked(intent: Intent?) {
        intent?.getStringExtra(com.trydent.files.core.autobackup.BackupRules.EXTRA_OPEN_BACKUP)?.let {
            com.trydent.files.ui.autobackup.BackupDeepLink.planId.value = it
        }
    }

    /** The live logs notification opens the Live logs screen. */
    private fun openLiveLogsIfAsked(intent: Intent?) {
        if (intent?.getBooleanExtra(com.trydent.files.core.livelog.LiveLogService.EXTRA_OPEN, false) == true) {
            intent.removeExtra(com.trydent.files.core.livelog.LiveLogService.EXTRA_OPEN)
            com.trydent.files.ui.livelog.LiveLogDeepLink.open.value = true
        }
    }

    /** The "didn't finish" notification's buttons open the app and run the choice in the foreground. */
    private fun resumeIfAsked(intent: Intent?) {
        val action = intent?.getStringExtra(EXTRA_OPS_RESUME) ?: return
        intent.removeExtra(EXTRA_OPS_RESUME)
        (application as TrydentApp).container.ops.resume(action)
    }

    companion object {
        const val EXTRA_OPS_RESUME = "ops_resume"
        const val EXTRA_EXPAND_AUDIO = "expand_audio"
        const val EXTRA_SHOW = "show_location"
    }

    /**
     * Debug builds only: lets the developer tooling look at the UI on a locked phone.
     *   am start --activity-single-top -n com.trydent.files/.MainActivity --ez debug_show_when_locked true
     *   ... --es debug_route "tab:Settings" | "browse:local:/sdcard" | "category:Images" | "back"
     * --activity-single-top matters on a warm start: without it the intent only brings the task
     * forward and onNewIntent never runs.
     */
    private fun applyDebugExtras(intent: Intent?) {
        if (!BuildConfig.DEBUG || intent == null) return
        if (intent.hasExtra("debug_show_when_locked")) {
            val on = intent.getBooleanExtra("debug_show_when_locked", false)
            setShowWhenLocked(on)
            setTurnScreenOn(on)
        }
        // "--ez debug_keep_screen_on true": the lock screen otherwise turns the display off after ~10 s.
        if (intent.hasExtra("debug_keep_screen_on")) {
            if (intent.getBooleanExtra("debug_keep_screen_on", false)) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        intent.getStringExtra("debug_route")?.let { if (windowId == AppWindows.MAIN) DebugBridge.send(it) else DebugBridge.second?.invoke(it) }
        // "--es debug_trash /sdcard/x.jpg" / "--es debug_restore x.jpg": try Android's trash without its dialog (logcat SystemTrash).
        intent.getStringExtra("debug_trash")?.let { path ->
            val t = TrydentApp.instance.container.trash
            kotlinx.coroutines.GlobalScope.launch {
                runCatching { t.trash(path) }.onFailure { android.util.Log.w("SystemTrash", "probe trash failed", it) }
                android.util.Log.i("SystemTrash", "probe list: " + runCatching { t.list().joinToString { it.name + "@" + it.expiresAt } }.getOrElse { it.toString() })
            }
        }
        intent.getStringExtra("debug_root_trash")?.let { path ->
            val t = TrydentApp.instance.container.rootTrash
            kotlinx.coroutines.GlobalScope.launch {
                runCatching { t.trash(path) }.onFailure { android.util.Log.w("RootTrash", "probe trash $path failed", it) }
                android.util.Log.i("RootTrash", "probe list: " + runCatching { t.list().joinToString { it.path } }.getOrElse { it.toString() })
            }
        }
        intent.getStringExtra("debug_trash_delete")?.let { name ->
            val t = TrydentApp.instance.container.trash
            kotlinx.coroutines.GlobalScope.launch {
                runCatching { t.deleteForever(t.list().filter { it.name == name }) }.onFailure { android.util.Log.w("SystemTrash", "probe delete failed", it) }
            }
        }
        intent.getStringExtra("debug_restore")?.let { name ->
            val t = TrydentApp.instance.container.trash
            kotlinx.coroutines.GlobalScope.launch {
                runCatching { t.restore(t.list().filter { it.name == name }) }.onFailure { android.util.Log.w("SystemTrash", "probe restore failed", it) }
            }
        }
        // Try wide layouts on a folded phone: "landscape" / "unset".
        intent.getStringExtra("debug_orientation")?.let {
            requestedOrientation = if (it == "landscape") android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
}

/** Opening at the start folder (Settings › Browsing › Open at start) again after the user backed out of the app. */
object AppStart {
    /**
     * True when Back would leave the app: the Browse tab at the root (Home) of the active pane. AppRoot
     * provides it; it's read when the activity stops, so it is never stale.
     */
    var atBrowseRoot: () -> Boolean = { false }
    /** Bumped to throw the navigation away and build a fresh one. */
    val generation = kotlinx.coroutines.flow.MutableStateFlow(0)

    fun reset() { generation.value++ }
}

/** Debug-only command channel from intents into the Compose navigation. */
object DebugBridge {
    private val pending = ArrayDeque<String>()
    /** The second window's navigation commands. */
    var second: ((String) -> Unit)? = null
    var handler: ((String) -> Unit)? = null
        set(value) {
            field = value
            if (value != null) while (pending.isNotEmpty()) value(pending.removeFirst())
        }

    fun send(command: String) {
        handler?.invoke(command) ?: pending.addLast(command)
    }
}
