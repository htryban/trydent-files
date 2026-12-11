package com.trydent.files.ui.autobackup

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.trydent.files.LocalAppContainer
import com.trydent.files.ui.components.GroupCard
import com.trydent.files.ui.components.GroupRow
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import com.trydent.files.ui.components.primaryTone
import com.trydent.files.ui.theme.Tone
import kotlinx.coroutines.launch

/** A settings row with a switch; the whole row toggles it. */
@Composable
fun SwitchRow(
    title: String,
    icon: ImageVector,
    tone: Tone,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    subtitle: String? = null,
    enabled: Boolean = true,
) {
    GroupRow(
        title, icon, tone, subtitle = subtitle, enabled = enabled,
        onClick = { onChange(!checked) },
        trailing = { Switch(checked = checked, onCheckedChange = onChange, enabled = enabled) },
    )
}

/** A settings row with a radio button; the whole row picks it. */
@Composable
fun RadioRow(title: String, icon: ImageVector, tone: Tone, selected: Boolean, onSelect: () -> Unit, subtitle: String? = null) {
    GroupRow(
        title, icon, tone, subtitle = subtitle,
        onClick = onSelect,
        trailing = { RadioButton(selected = selected, onClick = null) },
    )
}

/** The M3 time picker in a dialog; [minuteOfDay] is minutes after midnight. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeDialog(minuteOfDay: Int, is24: Boolean, onDismiss: () -> Unit, onPicked: (Int) -> Unit) {
    val state = rememberTimePickerState(minuteOfDay / 60, minuteOfDay % 60, is24)
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { TimePicker(state) },
        confirmButton = { TextButton(onClick = { onPicked(state.hour * 60 + state.minute) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/**
 * Adds a Wi-Fi name: the networks saved on the phone (root), the one the phone is on now, or a
 * typed name. Without root the current name needs location access, which Android asks for in two steps.
 */
@Composable
fun AddWifiDialog(have: List<String>, onDismiss: () -> Unit, onAdd: (String) -> Unit) {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rooted = c.backups.environment.value.rootGranted
    var saved by remember { mutableStateOf<List<String>>(emptyList()) }
    var current by remember { mutableStateOf<String?>(null) }
    var checked by remember { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }

    fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    fun hasLocation() = granted(Manifest.permission.ACCESS_FINE_LOCATION) &&
        (Build.VERSION.SDK_INT < 29 || granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION))
    fun readCurrent() { scope.launch { current = c.backups.currentWifi(); checked = true } }

    val backgroundLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { readCurrent() }
    val fineLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) c.ops.message("Without location access Android hides Wi-Fi names")
        else if (Build.VERSION.SDK_INT >= 29 && !granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)) backgroundLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        else readCurrent()
    }

    LaunchedEffect(Unit) {
        if (rooted) saved = c.backups.savedWifi()
        if (rooted || hasLocation()) { current = c.backups.currentWifi(); checked = true }
    }
    val offered = (listOfNotNull(current) + saved).distinct().filter { it !in have }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add a network") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (!rooted && !hasLocation()) {
                    Text(
                        "Android only shows Wi-Fi names to apps with location access. With root, Trydent Files reads it without that.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TextButton(onClick = { fineLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION) }) { Text("Allow location access") }
                    Spacer(Modifier.height(4.dp))
                } else if (checked && current == null && offered.isEmpty()) {
                    Text("Not on Wi-Fi right now.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                offered.forEach { name ->
                    GroupRow(
                        name, Icons.Rounded.Wifi, primaryTone(),
                        subtitle = if (name == current) "Connected now" else "Saved on this phone",
                        onClick = { onAdd(name) },
                        modifier = Modifier.padding(vertical = 2.dp),
                    )
                }
                OutlinedTextField(
                    value = typed, onValueChange = { typed = it }, singleLine = true,
                    label = { Text("Or type a name") },
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
            }
        },
        confirmButton = { TextButton(enabled = typed.isNotBlank(), onClick = { onAdd(typed.trim()) }) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Day counts offered for keeping files on the phone. */
private val KEEP_DAYS = listOf(1, 3, 7, 14, 30, 90)

/**
 * "Free up space on the phone": once a file is in the backup and older than [days], it is deleted from the phone.
 * [days] 0 = off; [onChange] gets the new count (0 to turn it off).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FreeUpOptions(days: Int, onChange: (Int) -> Unit) {
    GroupCard {
        SwitchRow(
            "Free up space on the phone", Icons.Rounded.CleaningServices, Accent.Teal.tone(), days > 0,
            { on -> onChange(if (on) 7 else 0) },
            subtitle = if (days > 0)
                "Deletes files once they're backed up and older than ${daysText(days)}"
            else "Move files to the backup instead of keeping them on the phone too",
        )
    }
    if (days > 0) {
        Text(
            "Keep on the phone for",
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp, top = 12.dp),
        )
        FlowRow(Modifier.padding(top = 4.dp, start = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (KEEP_DAYS + days).distinct().sorted().forEach { d ->
                FilterChip(selected = d == days, onClick = { onChange(d) }, label = { Text(daysText(d)) })
            }
        }
        Text(
            "Counted from when each file was last changed. A file is only deleted after its copy in the backup is checked.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 8.dp, top = 4.dp),
        )
    }
}

private fun daysText(d: Int) = if (d == 1) "1 day" else "$d days"
