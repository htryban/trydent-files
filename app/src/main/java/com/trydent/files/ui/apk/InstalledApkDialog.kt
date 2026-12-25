package com.trydent.files.ui.apk

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.util.Format
import kotlinx.coroutines.launch

/** After an APK opened from the app was installed: asks whether to delete the file, or deletes it (Settings › Browsing). */
@Composable
fun InstalledApkHost(show: Boolean) {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val leftover by c.installedApks.ask.collectAsStateWithLifecycle()
    val progress by c.ops.progress.collectAsStateWithLifecycle()

    // Back from the installer; and installs that finish while the app is on screen (split screen, a slow install).
    LifecycleResumeEffect(Unit) {
        scope.launch { c.installedApks.check() }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { scope.launch { c.installedApks.check() } }
        }
        val filter = IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply { addDataScheme("package") }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onPauseOrDispose { context.unregisterReceiver(receiver) }
    }
    // A delete that had to wait for a running operation, or the next of several APKs.
    val idle = progress == null
    LaunchedEffect(idle) { if (idle) c.installedApks.check() }

    // With a window on each screen, only the one in use asks.
    val apk = leftover?.takeIf { show } ?: return
    var always by remember(apk.opened) { mutableStateOf(false) }
    fun answer(delete: Boolean, always: Boolean) { scope.launch { c.installedApks.answer(apk, delete, always) } }
    AlertDialog(
        // Dismissed, the box doesn't count: only a button says what to always do.
        onDismissRequest = { answer(delete = false, always = false) },
        title = { Text("Delete the APK file?") },
        text = {
            // Scrolls: on a phone on its side a long file name leaves little room.
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "${apk.opened.label} is installed. “${apk.item.name}” (${Format.size(apk.item.size)}) isn't needed any more" +
                        if (apk.toTrash) ", and would go to the trash." else ". Deleting it can't be undone.",
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 12.dp).clip(RoundedCornerShape(12.dp))
                        .toggleable(always, role = Role.Checkbox, onValueChange = { always = it }).padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = always, onCheckedChange = null)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("Always do this, don't ask again", color = MaterialTheme.colorScheme.onSurface)
                        Text("Change it in Settings › Browsing", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { answer(delete = true, always = always) }) {
                Text(if (always) "Always delete" else "Delete", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = { answer(delete = false, always = always) }) { Text(if (always) "Always keep" else "Keep") }
        },
    )
}
