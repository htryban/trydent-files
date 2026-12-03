package com.trydent.files

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.ui.AppRoot
import com.trydent.files.ui.theme.TrydentTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val container = (application as TrydentApp).container
        installSplashScreen().setKeepOnScreenCondition { !container.settings.loaded.value }
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        applyDebugExtras(intent)
        setContent {
            val settings by container.settings.settings.collectAsStateWithLifecycle()
            TrydentTheme(settings.themeMode, settings.dynamicColor, settings.pureBlack) {
                CompositionLocalProvider(LocalAppContainer provides container) {
                    AppRoot()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        applyDebugExtras(intent)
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
        intent.getStringExtra("debug_route")?.let { DebugBridge.send(it) }
        // Try wide layouts on a folded phone: "landscape" / "unset".
        intent.getStringExtra("debug_orientation")?.let {
            requestedOrientation = if (it == "landscape") android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
}

/** Debug-only command channel from intents into the Compose navigation. */
object DebugBridge {
    private val pending = ArrayDeque<String>()
    var handler: ((String) -> Unit)? = null
        set(value) {
            field = value
            if (value != null) while (pending.isNotEmpty()) value(pending.removeFirst())
        }

    fun send(command: String) {
        handler?.invoke(command) ?: pending.addLast(command)
    }
}
