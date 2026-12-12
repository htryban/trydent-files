package com.trydent.files.ui.autobackup

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.autobackup.BackupPlan
import com.trydent.files.core.autobackup.BackupRules
import com.trydent.files.core.autobackup.PlanActivity
import com.trydent.files.core.autobackup.PlanDirection
import com.trydent.files.core.autobackup.PlanStatus
import com.trydent.files.core.autobackup.RunResult
import com.trydent.files.core.util.Format
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.Route
import com.trydent.files.ui.components.TipIconButton
import kotlinx.coroutines.delay

/** Seconds averaged for "now" (a single second jumps around with file boundaries). */
internal const val SPEED_NOW = 4

/** The graph's narrowest time span, in seconds: fewer samples don't stretch across the whole width. */
private const val GRAPH_MIN = 30

private val PlanActivity.running get() = this is PlanActivity.Preparing || this is PlanActivity.Scanning || this is PlanActivity.Copying

/**
 * The backups running now, live: one section per backup (two side by side in time when two run at once).
 * [planId] is shown even before it has started (just after Run now). A backup that finishes while the
 * screen is open stays, with how it ended.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupRunScreen(planId: String?) {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val plans by c.backups.plans.collectAsStateWithLifecycle()
    val status by c.backups.status.collectAsStateWithLifecycle()
    val is24 = rememberIs24Hour()
    val opened = remember { System.currentTimeMillis() }
    val shown = remember { mutableStateListOf<String>().apply { planId?.let { add(it) } } }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    // Every backup that runs while the screen is open gets a section.
    LaunchedEffect(status) {
        status.forEach { (id, st) -> if (st.activity.running && id !in shown) shown += id }
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            now = System.currentTimeMillis()
        }
    }

    val runningCount = shown.count { status[it]?.activity?.running == true }
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(when {
                        runningCount > 1 -> "$runningCount backups running"
                        runningCount == 1 -> "Backup running"
                        else -> "Backups"
                    })
                },
                navigationIcon = { TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = { nav.back() }) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (shown.isEmpty()) Text(
                "No backup is running.", style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp),
            )
            // Running first, then the ones waiting their turn, then the ones that ended.
            shown.sortedBy { id ->
                when (status[id]?.activity) {
                    is PlanActivity.Copying, is PlanActivity.Scanning, is PlanActivity.Preparing -> 0
                    is PlanActivity.Waiting -> 1
                    else -> 2
                }
            }.forEach { id ->
                val plan = plans.firstOrNull { it.id == id } ?: return@forEach
                RunSection(
                    plan, status[id] ?: PlanStatus(), now, opened, is24,
                    // Alone, the graph gets more room.
                    tall = shown.size == 1,
                    onCancel = { c.backups.cancel(id) },
                    onHistory = { nav.push(Route.BackupHistory(id)) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RunSection(
    plan: BackupPlan,
    status: PlanStatus,
    now: Long,
    opened: Long,
    is24: Boolean,
    tall: Boolean,
    onCancel: () -> Unit,
    onHistory: () -> Unit,
) {
    val c = LocalAppContainer.current
    val a = status.activity
    val download = plan.direction == PlanDirection.Download
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column {
                Text(plan.name, style = MaterialTheme.typography.titleLarge)
                Text(
                    routeText(c, plan), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            val last = status.lastRun
            when {
                a is PlanActivity.Copying -> Copying(a, now, tall, download)
                a is PlanActivity.Scanning -> {
                    Phase("Checking what changed", "${count(a.filesSeen)} files looked at" + elapsed(a.startedAt, now))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                a is PlanActivity.Preparing -> {
                    Phase("Getting ready", a.what + elapsed(a.startedAt, now))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                a is PlanActivity.Waiting -> Phase("Waiting", a.reason)
                // Ended while the screen was open (or just before it opened, for the one that was asked for).
                last != null && last.endedAt >= opened - 5_000 -> Finished(plan, last, now, is24)
                // Not started after a while (or the screen came back after the app was closed): how it last went.
                now - opened > 10_000 -> if (last != null) Finished(plan, last, now, is24) else Phase("Not running", "")
                else -> {
                    Phase("Starting", "")
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Waiting its turn (or for the destination): Cancel drops this run.
                if (a.running || a is PlanActivity.Waiting) OutlinedButton(onClick = onCancel) { Text("Cancel") }
                TextButton(onClick = onHistory) { Text("History") }
            }
        }
    }
}

@Composable
private fun Phase(title: String, detail: String) {
    Column {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun elapsed(startedAt: Long, now: Long) =
    if (startedAt > 0) " · " + durationText((now - startedAt).coerceAtLeast(0)) + " so far" else ""

@Composable
private fun Copying(a: PlanActivity.Copying, now: Long, tall: Boolean, download: Boolean) {
    val speed = a.perSecond.takeLast(SPEED_NOW).takeIf { it.isNotEmpty() }?.let { it.sum() / it.size }
    val since = (now - a.copyStartedAt).coerceAtLeast(1)
    val average = if (a.copyStartedAt > 0) a.bytesDone * 1000 / since else null
    val left = (a.bytesTotal - a.bytesDone).coerceAtLeast(0)
    // The recent speed when there is one; the average smooths out a pause.
    val rate = listOfNotNull(speed, average).filter { it > 0 }.let { if (it.isEmpty()) null else it.average().toLong() }
    val eta = rate?.let { left * 1000 / it }

    Phase(
        (if (download) "Downloading" else "Copying") + " ${count((a.filesDone + 1).coerceAtMost(a.filesTotal))} of ${count(a.filesTotal)}",
        "${Format.size(a.bytesDone)} of ${Format.size(a.bytesTotal)}" +
            (if (a.bytesTotal > 0) " · ${(a.bytesDone * 100 / a.bytesTotal).coerceIn(0, 100)}%" else "") +
            (if (a.errorCount > 0) " · ${count(a.errorCount)} ${if (a.errorCount == 1) "problem" else "problems"}" else ""),
    )
    LinearProgressIndicator(
        progress = { if (a.bytesTotal > 0) (a.bytesDone.toFloat() / a.bytesTotal).coerceIn(0f, 1f) else 0f },
        modifier = Modifier.fillMaxWidth(),
    )

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Stat("Speed", speed?.let { Format.size(it) + "/s" } ?: "…")
        Stat("Average", average?.takeIf { since > 2_000 }?.let { Format.size(it) + "/s" } ?: "…")
        Stat("Time left", eta?.let { "about " + durationText(it.coerceAtLeast(1000)) } ?: "…")
        Stat("Running", durationText((now - a.startedAt).coerceAtLeast(0)))
    }

    SpeedGraph(a.perSecond, if (tall) 140 else 80)

    a.current?.let { cur ->
        val name = cur.substringAfterLast('/')
        val folder = cur.substringBeforeLast('/', "")
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Now", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (folder.isNotEmpty()) Text(
                    folder, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                if (a.currentSize > 0) {
                    LinearProgressIndicator(
                        progress = { (a.currentDone.toFloat() / a.currentSize).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "${Format.size(a.currentDone)} of ${Format.size(a.currentSize)}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
internal fun Stat(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}

/** Throughput over the last [BackupRules.SPEED_SECONDS] seconds, newest at the right; the top is the fastest second shown. */
@Composable
internal fun SpeedGraph(perSecond: List<Long>, heightDp: Int) {
    val line = MaterialTheme.colorScheme.primary
    val fill = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
    val grid = MaterialTheme.colorScheme.outlineVariant
    val peak = perSecond.maxOrNull() ?: 0L
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
            Text(if (perSecond.size < 60) "Speed" else "Last ${durationText(perSecond.size * 1000L)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (peak > 0) Text("peak ${Format.size(peak)}/s", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(4.dp))
        Canvas(Modifier.fillMaxWidth().height(heightDp.dp)) {
            drawLine(grid, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1.dp.toPx())
            if (perSecond.size < 2 || peak <= 0) return@Canvas
            // Fills the width early on; once there is more than [GRAPH_MIN] s it scrolls to keep the newest at the right.
            val step = size.width / (maxOf(perSecond.size, GRAPH_MIN) - 1)
            val x0 = size.width - step * (perSecond.size - 1)
            fun y(v: Long) = size.height - (v.toFloat() / peak) * size.height * 0.92f
            val path = Path().apply {
                perSecond.forEachIndexed { i, v -> if (i == 0) moveTo(x0, y(v)) else lineTo(x0 + step * i, y(v)) }
            }
            val area = Path().apply {
                addPath(path)
                lineTo(size.width, size.height)
                lineTo(x0, size.height)
                close()
            }
            drawPath(area, fill)
            drawPath(path, line, style = Stroke(width = 2.dp.toPx()))
        }
    }
}

@Composable
private fun Finished(plan: BackupPlan, run: com.trydent.files.core.autobackup.BackupRun, now: Long, is24: Boolean) {
    val (icon, tint) = when (run.result) {
        RunResult.Done -> Icons.Rounded.CheckCircle to MaterialTheme.colorScheme.primary
        RunResult.DoneWithErrors -> Icons.Rounded.Warning to MaterialTheme.colorScheme.tertiary
        RunResult.Failed -> Icons.Rounded.Error to MaterialTheme.colorScheme.error
        else -> Icons.Rounded.Block to MaterialTheme.colorScheme.onSurfaceVariant
    }
    val took = (run.endedAt - run.startedAt).coerceAtLeast(0)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                when (run.result) {
                    RunResult.Done, RunResult.DoneWithErrors -> "Finished"
                    RunResult.Failed -> "Didn't finish"
                    else -> "Stopped"
                },
                style = MaterialTheme.typography.titleMedium,
            )
            Text(lastRunText(run, now, is24), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (run.bytesCopied > 0 && took > 1000) Text(
                "Took ${durationText(took)} · ${Format.size(run.bytesCopied * 1000 / took)}/s on average",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
