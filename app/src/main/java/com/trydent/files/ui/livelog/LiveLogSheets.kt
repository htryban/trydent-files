package com.trydent.files.ui.livelog

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.trydent.files.core.settings.AppSettings
import com.trydent.files.core.settings.SettingsRepository
import com.trydent.files.ui.components.AppBottomSheet
import com.trydent.files.ui.components.AppIcon

/** Installed apps (or [candidates]) with checkboxes; [onDone] gets the chosen packages when the sheet closes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppPickerSheet(
    title: String,
    candidates: List<Pair<String, String>>,
    initial: Set<String>,
    onDone: (Set<String>) -> Unit,
) {
    var chosen by remember { mutableStateOf(initial) }
    var query by remember { mutableStateOf("") }
    // The chosen ones first, as they were when the sheet opened.
    val list = remember(candidates, query) {
        val q = query.trim().lowercase()
        val all = (candidates + initial.filter { p -> candidates.none { it.first == p } }.map { it to it })
            .filter { q.isEmpty() || it.second.lowercase().contains(q) || it.first.lowercase().contains(q) }
        all.sortedWith(compareBy({ it.first !in initial }, { it.second.lowercase() }))
    }
    AppBottomSheet(onDismissRequest = { onDone(chosen) }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.navigationBarsPadding()) {
            Row(Modifier.padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                TextButton(onClick = { onDone(chosen) }) { Text("Done (${chosen.size})") }
            }
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                placeholder = { Text("Search apps") }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
            )
            LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 560.dp)) {
                items(list, key = { it.first }) { (pkg, label) ->
                    val on = pkg in chosen
                    Row(
                        Modifier.fillMaxWidth().clickable { chosen = if (on) chosen - pkg else chosen + pkg }.padding(horizontal = 24.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppIcon(pkg, size = 36.dp)
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Checkbox(checked = on, onCheckedChange = { chosen = if (on) chosen - pkg else chosen + pkg })
                    }
                }
            }
        }
    }
}

private val SIZES = listOf(50 to "50 MB", 200 to "200 MB", 500 to "500 MB", 1024 to "1 GB", 2048 to "2 GB")
private val AGES = listOf(1 to "1 hour", 6 to "6 hours", 24 to "24 hours", 72 to "3 days", 168 to "7 days", 720 to "30 days")
private val BUFFERS = listOf("main" to "Main", "system" to "System", "crash" to "Crash", "events" to "Events")

/** Retention, backlog and buffers. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LiveLogSettingsSheet(s: AppSettings, settings: SettingsRepository, running: Boolean, onClear: () -> Unit, onDismiss: () -> Unit) {
    AppBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 24.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Live logs settings", style = MaterialTheme.typography.titleLarge)
            Text("Keep at most", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((mb, label) in SIZES) FilterChip(selected = s.liveLogMaxMb == mb, onClick = { settings.setLiveLogMaxMb(mb) }, label = { Text(label) })
            }
            Text("Keep for", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((h, label) in AGES) FilterChip(selected = s.liveLogMaxHours == h, onClick = { settings.setLiveLogMaxHours(h) }, label = { Text(label) })
            }
            Text("The oldest lines go first. Saved logs are files and are never pruned.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            Row(Modifier.fillMaxWidth().clickable { settings.setLiveLogBacklog(!s.liveLogBacklog) }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Include recent backlog on start", style = MaterialTheme.typography.bodyLarge)
                    Text("Also takes the last 10 minutes the system still holds", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = s.liveLogBacklog, onCheckedChange = settings::setLiveLogBacklog)
            }
            Text("Buffers", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((id, label) in BUFFERS) FilterChip(
                    selected = id in s.liveLogBuffers,
                    onClick = {
                        val next = if (id in s.liveLogBuffers) s.liveLogBuffers - id else s.liveLogBuffers + id
                        if (next.isNotEmpty()) settings.setLiveLogBuffers(next)
                    },
                    label = { Text(label) },
                )
            }
            if (running) Text("Backlog and buffer changes apply the next time you press Start.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            OutlinedButton(onClick = onClear, modifier = Modifier.fillMaxWidth()) { Text("Clear stored lines", color = MaterialTheme.colorScheme.error) }
        }
    }
}

/** Asks for a name for the saved log. */
@Composable
fun SaveLogDialog(defaultName: String, detail: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(defaultName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save view") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Name") })
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { Button(onClick = { onSave(name) }, enabled = name.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A custom time range, typed as `yyyy-MM-dd HH:mm`. */
@Composable
fun CustomRangeDialog(from: String, to: String, onApply: (Long, Long) -> Unit, onDismiss: () -> Unit) {
    var a by remember { mutableStateOf(from) }
    var b by remember { mutableStateOf(to) }
    val fmt = remember { java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).apply { isLenient = false } }
    val start = runCatching { fmt.parse(a.trim())?.time }.getOrNull()
    val end = runCatching { fmt.parse(b.trim())?.time }.getOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Custom range") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = a, onValueChange = { a = it }, singleLine = true, label = { Text("From (yyyy-MM-dd HH:mm)") }, isError = start == null)
                OutlinedTextField(value = b, onValueChange = { b = it }, singleLine = true, label = { Text("To (yyyy-MM-dd HH:mm)") }, isError = end == null)
            }
        },
        confirmButton = {
            Button(onClick = { onApply(start!!, end!! + 59_999) }, enabled = start != null && end != null && end >= start) { Text("Apply") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
