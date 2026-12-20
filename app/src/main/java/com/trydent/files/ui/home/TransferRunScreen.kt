package com.trydent.files.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import com.trydent.files.ui.components.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.AppContainer
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.ui.components.RouteLinks
import com.trydent.files.ui.components.RoutePart
import com.trydent.files.ui.components.folderPart
import com.trydent.files.ui.components.joinParts
import com.trydent.files.ui.components.placeParts
import com.trydent.files.core.ops.OpProgress
import com.trydent.files.core.ops.OpResult
import com.trydent.files.core.ops.OpSpeed
import com.trydent.files.core.util.Format
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.autobackup.SPEED_NOW
import com.trydent.files.ui.autobackup.SpeedGraph
import com.trydent.files.ui.autobackup.Stat
import com.trydent.files.ui.autobackup.durationText
import com.trydent.files.ui.components.TipIconButton
import kotlinx.coroutines.delay

/**
 * The running copy, move or compress, live: what the card at the bottom says, opened up. Speed now
 * and on average, time left, a graph of the last two minutes and the file being copied. Once the
 * job ends it says how it went.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransferRunScreen() {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val progress by c.ops.progress.collectAsStateWithLifecycle()
    val speed by c.ops.speed.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    // Kept for the end: what the job was, how fast it went, and how it ended.
    var last by remember { mutableStateOf<OpProgress?>(null) }
    var lastSpeed by remember { mutableStateOf<OpSpeed?>(null) }
    var endedAt by remember { mutableLongStateOf(0L) }
    var result by remember { mutableStateOf<OpResult?>(null) }
    LaunchedEffect(progress) {
        val now0 = progress
        if (now0 != null) { last = now0; endedAt = 0L } else if (last != null && endedAt == 0L) endedAt = System.currentTimeMillis()
    }
    LaunchedEffect(speed) { speed?.let { lastSpeed = it } }
    LaunchedEffect(Unit) { c.ops.finished.collect { result = it } }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            now = System.currentTimeMillis()
        }
    }

    val p = progress
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (p != null) "Transfer running" else "Transfer") },
                navigationIcon = { TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = { nav.back() }) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val shown = p ?: last
            if (shown == null) {
                Text(
                    "Nothing is being copied right now.", style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp),
                )
                return@Column
            }
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Once it's over, the result says what it was ("Copied “tftest” to RAFT").
                    Column {
                        if (p != null || result == null) Text(shown.notifyTitle.ifBlank { shown.title }, style = MaterialTheme.typography.titleLarge)
                        val route = remember(shown.sources, shown.dest) { c.transferRoute(shown) }
                        if (route.isNotEmpty()) RouteLinks(route)
                    }
                    val sp = speed ?: lastSpeed
                    if (p != null) Running(p, sp, now) else Ended(shown, sp, endedAt, result)
                    if (p != null) OutlinedButton(onClick = { c.ops.cancel() }) { Text("Cancel") }
                }
            }
        }
    }
}

@Composable
private fun Running(p: OpProgress, sp: OpSpeed?, now: Long) {
    val samples = sp?.perSecond.orEmpty()
    val current = samples.takeLast(SPEED_NOW).takeIf { it.isNotEmpty() }?.let { it.sum() / it.size }
    val since = sp?.let { (now - it.startedAt).coerceAtLeast(1) } ?: 1
    val average = if (sp != null && since > 2_000) p.bytesDone * 1000 / since else null
    val left = (p.bytesTotal - p.bytesDone).coerceAtLeast(0)
    val rate = listOfNotNull(current, average).filter { it > 0 }.let { if (it.isEmpty()) null else it.average().toLong() }
    val eta = if (p.bytesTotal > 0) rate?.let { left * 1000 / it } else null

    Column {
        Text(
            when {
                p.waiting != null -> "Waiting"
                p.bytesTotal == 0L && p.filesTotal == 0 -> "Working out how much there is"
                p.filesTotal > 0 -> "File ${(p.filesDone + 1).coerceAtMost(p.filesTotal)} of ${p.filesTotal}"
                else -> "Working"
            },
            style = MaterialTheme.typography.titleMedium,
        )
        val detail = p.waiting ?: buildString {
            if (p.bytesTotal > 0) append("${Format.size(p.bytesDone)} of ${Format.size(p.bytesTotal)} · ${(p.bytesDone * 100 / p.bytesTotal).coerceIn(0, 100)}%")
        }
        if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    val f = p.fraction
    if (f != null) LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth())
    else LinearProgressIndicator(Modifier.fillMaxWidth())

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Stat("Speed", current?.let { Format.size(it) + "/s" } ?: "…")
        Stat("Average", average?.let { Format.size(it) + "/s" } ?: "…")
        Stat("Time left", eta?.let { "about " + durationText(it.coerceAtLeast(1000)) } ?: "…")
        Stat("Running", sp?.let { durationText((now - it.startedAt).coerceAtLeast(0)) } ?: "…")
    }

    SpeedGraph(samples, 140)

    if (p.currentName.isNotEmpty()) {
        val folder = p.currentPath.substringBeforeLast('/', "")
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Now", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(p.currentName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                // The folder it's in, a link when it's known which place it's on (one of the job's sources).
                val fsId = p.sources.firstOrNull { p.currentPath.startsWith(it.path.trimEnd('/') + "/") || p.currentPath == it.path }?.fsId
                if (folder.isNotEmpty()) {
                    if (fsId != null) RouteLinks(
                        listOf(RoutePart(folder, FsLocation(fsId, folder), listOf(FsLocation(fsId, p.currentPath)))),
                        style = MaterialTheme.typography.bodySmall, maxLines = 2,
                    ) else Text(
                        folder, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (p.currentSize > 0) {
                    val done = (p.bytesDone - p.currentStart).coerceIn(0, p.currentSize)
                    LinearProgressIndicator(progress = { done.toFloat() / p.currentSize }, modifier = Modifier.fillMaxWidth())
                    Text(
                        "${Format.size(done)} of ${Format.size(p.currentSize)}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun Ended(p: OpProgress, sp: OpSpeed?, endedAt: Long, result: OpResult?) {
    val ok = result?.ok ?: true
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.Error, null,
            tint = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
        Spacer(Modifier.width(12.dp))
        Column {
            Text(result?.text ?: "Finished", style = MaterialTheme.typography.titleMedium)
            val took = if (sp != null && endedAt > 0) endedAt - sp.startedAt else 0
            if (p.bytesDone > 0 && took > 1000) Text(
                "${Format.size(p.bytesDone)} in ${durationText(took)} · ${Format.size(p.bytesDone * 1000 / took)}/s on average",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (sp != null && sp.perSecond.size > 1) SpeedGraph(sp.perSecond, 140)
}

/**
 * "Download → RAFT › Backups › razr": the folders the items came from (opening one highlights them)
 * and where they go, each a link. Empty for a job that names no places.
 */
private fun AppContainer.transferRoute(p: OpProgress): List<RoutePart> {
    if (p.sources.isEmpty() && p.dest == null) return emptyList()
    val byFolder = p.sources.groupBy { it.parent }
    val from = byFolder.mapNotNull { (folder, items) -> folder?.let { folderPart(it).copy(reveal = items) } }
    return buildList {
        if (from.isNotEmpty()) addAll(joinParts(from))
        p.dest?.let { d ->
            if (isNotEmpty()) add(RoutePart(" → "))
            addAll(placeParts(d))
        }
    }
}
