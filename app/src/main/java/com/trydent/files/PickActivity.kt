package com.trydent.files

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.core.provide.FilesProvider
import com.trydent.files.core.provide.MimeFilter
import com.trydent.files.core.settings.PickerMode
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.ui.pick.AskPickerSheet
import com.trydent.files.ui.pick.PickRequest
import com.trydent.files.ui.pick.PickScreen
import com.trydent.files.ui.theme.TrydentTheme

/**
 * Chooses files for another app (attaching to a message or a chat). Android never offers it by itself:
 * xposed/PickerHook sends ACTION_OPEN_DOCUMENT and ACTION_GET_CONTENT here while it's enabled, which
 * follows the "When an app asks for a file" setting ([sync]). The files are handed out by [FilesProvider].
 */
class PickActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val container = (application as TrydentApp).container
        val request = PickRequest(
            appName = callingPackage?.let { pkg ->
                runCatching { packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrNull()
            },
            filter = MimeFilter.of(intent),
            multiple = intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false),
            localOnly = intent.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false),
        )
        setContent {
            val s by container.settings.settings.collectAsStateWithLifecycle()
            // Nothing to draw over the calling app until it's known what to show.
            if (!s.loaded) return@setContent
            var chosen by remember { mutableStateOf(false) }
            TrydentTheme(s.themeMode, s.dynamicColor, s.pureBlack) {
                CompositionLocalProvider(LocalAppContainer provides container) {
                    if (s.pickerMode == PickerMode.Ask && !chosen) {
                        AskPickerSheet(request, onTrydent = { chosen = true }, onSystem = ::useSystemPicker, onDismiss = ::finish)
                    } else {
                        PickScreen(request, onPick = ::give, onSystem = ::useSystemPicker, onClose = ::finish)
                    }
                }
            }
        }
    }

    private fun give(items: List<FileItem>) {
        items.forEach(FilesProvider::remember)
        val uris = items.map { FilesProvider.uriOf(it.location) }
        val result = Intent().addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // An app that opens documents may keep its access, as with Android's picker.
        if (intent.action == Intent.ACTION_OPEN_DOCUMENT) result.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        if (uris.size == 1) result.data = uris[0]
        else result.clipData = ClipData(null, items.map { it.resolvedMime }.distinct().toTypedArray(), ClipData.Item(uris[0]))
            .apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        setResult(RESULT_OK, result)
        finish()
    }

    /** The same request, answered by Android's own picker straight to the app that asked. */
    private fun useSystemPicker() {
        val pkg = systemPicker(this)
        try {
            startActivity(
                Intent(intent).setComponent(null).setPackage(pkg)
                    .addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT),
            )
            finish()
        } catch (_: Exception) {
            Toast.makeText(this, "Couldn't open Android's file picker", Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        private fun systemPicker(context: Context): String? {
            val probe = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            return context.packageManager.queryIntentActivities(probe, PackageManager.MATCH_SYSTEM_ONLY)
                .maxByOrNull { it.priority }?.activityInfo?.packageName
        }

        /** On while the setting sends requests here; the hook leaves everything alone while it's off. */
        fun sync(context: Context, mode: PickerMode) {
            val pm = context.packageManager
            val name = android.content.ComponentName(context.packageName, "com.trydent.files.PickActivity")
            val state = if (mode == PickerMode.System) PackageManager.COMPONENT_ENABLED_STATE_DISABLED else PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            if (pm.getComponentEnabledSetting(name) != state) pm.setComponentEnabledSetting(name, state, PackageManager.DONT_KILL_APP)
        }
    }
}
