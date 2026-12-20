package com.trydent.files.ui.autobackup

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Schedule
import com.trydent.files.core.util.Format
import com.trydent.files.core.diag.DiagLog
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import com.trydent.files.ui.Route
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.trydent.files.ui.components.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.autobackup.BackupRun
import com.trydent.files.core.autobackup.RunResult
import com.trydent.files.core.autobackup.RunTrigger
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.components.EmptyState
import com.trydent.files.ui.components.TipIconButton
import com.trydent.files.ui.components.segmentShape
import androidx.compose.foundation.clickable

/** Past runs of one backup, newest first; runs with errors open to list them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupHistoryScreen(planId: String) {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val plans by c.backups.plans.collectAsStateWithLifecycle()
    val status by c.backups.status.collectAsStateWithLifecycle()
    val plan = plans.firstOrNull { it.id == planId }
    val is24 = rememberIs24Hour()
    // Read again when a run ends, so a run finished while the screen is open shows up.
    val lastEnd = status[planId]?.lastRun?.endedAt
    val runs by produceState<List<BackupRun>?>(null, planId, lastEnd) { value = c.backups.runs(planId) }
    val now = System.currentTimeMillis()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("History")
                        plan?.let { Text(it.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                },
                navigationIcon = { TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = { nav.back() }) },
                actions = {
                    // The app's own log: every backup decision and connection problem, kept for weeks.
                    TipIconButton(Icons.Rounded.Description, "Backup log", onClick = {
                        val f = DiagLog.file
                        if (f == null || !f.exists()) c.ops.message("Nothing logged yet")
                        else nav.push(Route.TextEditor(FsLocation(LocalFileSystem.ID, f.absolutePath)))
                    })
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
    ) { pad ->
        val list = runs
        when {
            list == null -> Column(Modifier.fillMaxSize().padding(pad)) {}
            list.isEmpty() -> Column(Modifier.fillMaxSize().padding(pad)) {
                EmptyState(Icons.Rounded.History, "No runs yet", "Finished backups are listed here.")
            }
            else -> LazyColumn(
                Modifier.fillMaxSize().padding(pad),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                itemsIndexed(list, key = { _, r -> r.startedAt }) { i, run ->
                    RunRow(run, now, is24, segmentShape(i, list.size))
                }
            }
        }
    }
}

@Composable
private fun RunRow(run: BackupRun, now: Long, is24: Boolean, shape: androidx.compose.ui.graphics.Shape) {
    var open by remember { mutableStateOf(false) }
    val hasErrors = run.errors.isNotEmpty()
    val (icon, tint) = when (run.result) {
        RunResult.Done -> Icons.Rounded.CheckCircle to MaterialTheme.colorScheme.primary
        RunResult.DoneWithErrors -> Icons.Rounded.Warning to MaterialTheme.colorScheme.tertiary
        RunResult.Failed -> Icons.Rounded.Error to MaterialTheme.colorScheme.error
        RunResult.Cancelled -> Icons.Rounded.Block to MaterialTheme.colorScheme.onSurfaceVariant
        RunResult.Skipped -> Icons.Rounded.SkipNext to MaterialTheme.colorScheme.onSurfaceVariant
        RunResult.Retrying -> Icons.Rounded.Schedule to MaterialTheme.colorScheme.error
        RunResult.Retried -> Icons.Rounded.Schedule to MaterialTheme.colorScheme.tertiary
    }
    // Entries that count failed tries (a skipped or cancelled one may close them too).
    val tries = run.result == RunResult.Retrying || run.result == RunResult.Retried ||
        (run.result != RunResult.Failed && run.filesChecked == 0 && run.errorCount > 0 && run.errors.isNotEmpty())
    val title = if (tries) whenText(run.startedAt, now, is24) + " · Scheduled"
    else whenText(run.startedAt, now, is24) + " · took " + durationText((run.endedAt - run.startedAt).coerceAtLeast(0)) +
        " · " + if (run.trigger == RunTrigger.Manual) "Manual" else "Scheduled"
    val counts = if (tries) {
        triesText(run.errorCount) + when (run.result) {
            RunResult.Retrying -> ", last ${whenText(run.endedAt, now, is24)} · still trying"
            RunResult.Retried -> " · then it started ${whenText(run.endedAt, now, is24)}"
            RunResult.Skipped -> " · then skipped ${whenText(run.endedAt, now, is24)}"
            else -> " · then stopped ${whenText(run.endedAt, now, is24)}"
        }
    } else buildList {
        add(copiedText(run) + " copied")
        if (run.filesDeleted > 0) add("${count(run.filesDeleted)} removed")
        if (run.filesFreed > 0) add("${count(run.filesFreed)} freed from the phone, ${Format.size(run.bytesFreed)}")
        add("${count(run.filesChecked)} checked")
    }.joinToString(" · ")
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = shape, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.then(if (hasErrors) Modifier.clickable { open = !open } else Modifier).padding(16.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(icon, null, tint = tint)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    Text(counts, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    // A run stopped by the user has no message of its own; say what the icon means.
                    (run.message ?: "Cancelled".takeIf { run.result == RunResult.Cancelled })?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium,
                            color = if (run.result == RunResult.Failed || run.result == RunResult.Retrying) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                    }
                    if (hasErrors) Text(
                        if (tries) "Show each try" else if (run.errorCount == 1) "1 error" else "${count(run.errorCount)} errors",
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                if (hasErrors) Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, if (open) "Hide errors" else "Show errors",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            AnimatedVisibility(open && hasErrors) {
                SelectionContainer {
                    Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        run.errors.forEach {
                            Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = Color.Unspecified)
                        }
                        if (run.errorCount > run.errors.size) Text(
                            "and ${count(run.errorCount - run.errors.size)} more",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
