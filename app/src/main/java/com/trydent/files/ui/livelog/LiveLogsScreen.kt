package com.trydent.files.ui.livelog

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.livelog.LiveLogConfig
import com.trydent.files.core.livelog.LiveLogState
import com.trydent.files.core.livelog.LiveLogRepository
import com.trydent.files.core.livelog.LogEntry
import com.trydent.files.core.livelog.LogFilter
import com.trydent.files.core.livelog.LogPhase
import com.trydent.files.core.livelog.SavedLog
import com.trydent.files.core.livelog.StoreStats
import com.trydent.files.core.settings.AppSettings
import com.trydent.files.core.util.FileOpener
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.Route
import com.trydent.files.ui.components.EmptyState
import com.trydent.files.ui.components.Scaffold
import com.trydent.files.ui.components.TipIconButton
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Locale

private const val LIVE_CAP = 5_000
private const val PAGE = 300

private val TABS = listOf("Live", "Search", "Saved")
private val RANGES = listOf("15 min" to 15 * 60_000L, "1 hour" to 3_600_000L, "6 hours" to 6 * 3_600_000L, "24 hours" to 86_400_000L, "All" to 0L)

/** What a Save view is saving. */
private class SaveRequest(val filter: LogFilter)

/**
 * Live logs: start and stop collecting logcat (as root), watch it as it arrives, search what was kept,
 * and save snapshots as .log files. Collection only runs between Start and Stop (see [LiveLogService]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiveLogsScreen() {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = c.liveLogs
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    val state by repo.state.collectAsStateWithLifecycle()
    val stats by repo.stats.collectAsStateWithLifecycle()
    val saved by repo.saved.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(0) }
    val filter = remember { LogFilterState() }
    var showSettings by remember { mutableStateOf(false) }
    var pickMyApps by remember { mutableStateOf(false) }
    var pickFilterApps by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf<SaveRequest?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    val running = state.phase != LogPhase.Idle

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { runCatching { repo.prune(); repo.refreshSaved() } }
    }

    fun start() {
        if (settings.liveLogMyApps && settings.liveLogApps.isEmpty()) { pickMyApps = true; return }
        repo.start(LiveLogConfig(if (settings.liveLogMyApps) settings.liveLogApps else emptySet(), settings.liveLogBuffers, settings.liveLogBacklog))
    }

    fun share(f: LogFilter) {
        scope.launch {
            val file = repo.exportTemp(f)
            if (file == null) { c.ops.message("No lines to share"); return@launch }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            FileOpener.share(context, listOf(uri), "text/plain")
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Live logs") },
                navigationIcon = { TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = { nav.back() }) },
                actions = { TipIconButton(Icons.Rounded.Settings, "Settings", onClick = { showSettings = true }) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            StatusCard(
                state, stats, settings,
                onStart = ::start, onStop = repo::stop,
                onScope = { myApps -> c.settings.setLiveLogMyApps(myApps); if (myApps && settings.liveLogApps.isEmpty()) pickMyApps = true },
                onEditApps = { pickMyApps = true },
            )
            PrimaryTabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.surface) {
                TABS.forEachIndexed { i, label ->
                    androidx.compose.material3.Tab(selected = tab == i, onClick = { tab = i }, text = { Text(label) })
                }
            }
            val bottom = pad.calculateBottomPadding()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (tab) {
                    0 -> LiveTab(repo, filter, running, bottom, onPickApps = { pickFilterApps = true },
                        onSave = { saving = SaveRequest(it) }, onShare = ::share)
                    1 -> SearchTab(repo, filter, bottom, onPickApps = { pickFilterApps = true },
                        onSave = { saving = SaveRequest(it) }, onShare = ::share)
                    else -> SavedTab(repo, saved, bottom)
                }
            }
        }
    }

    if (showSettings) LiveLogSettingsSheet(settings, c.settings, running, onClear = { confirmClear = true }, onDismiss = {
        showSettings = false
        scope.launch(Dispatchers.IO) { repo.prune() }
    })

    if (pickMyApps) {
        val installed = remember { repo.apps.installed() }
        AppPickerSheet("My apps", installed, settings.liveLogApps, onDone = { chosen ->
            pickMyApps = false
            c.settings.setLiveLogApps(chosen)
            if (chosen.isEmpty()) c.settings.setLiveLogMyApps(false)
        })
    }

    if (pickFilterApps) {
        var candidates by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
        LaunchedEffect(Unit) {
            candidates = withContext(Dispatchers.IO) {
                val seen = (repo.recent.value.lines.map { it.pkg } + runCatching { repo.store.packages() }.getOrDefault(emptyList()) + settings.liveLogApps).distinct()
                seen.map { it to repo.apps.label(it) }
            }
        }
        AppPickerSheet("Filter by app", candidates, filter.pkgs, onDone = { filter.pkgs = it; pickFilterApps = false })
    }

    saving?.let { req ->
        val nowText = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(System.currentTimeMillis())
        SaveLogDialog(
            defaultName = req.filter.describe(repo.apps::label) + " " + nowText,
            detail = "Saved as a .log file in Documents/Trydent Logs. Saved logs aren't pruned.",
            onSave = { name ->
                saving = null
                scope.launch {
                    runCatching { repo.save(name, req.filter) }
                        .onSuccess { c.ops.done("Saved ${NumberFormat.getIntegerInstance().format(it.lines)} lines") }
                        .onFailure { c.ops.message(it.message ?: "Couldn't save") }
                }
            },
            onDismiss = { saving = null },
        )
    }

    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        title = { Text("Clear stored lines?") },
        text = { Text("Every collected line is deleted. Saved logs stay.") },
        confirmButton = { TextButton(onClick = { confirmClear = false; scope.launch(Dispatchers.IO) { repo.clearAll() } }) { Text("Clear", color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
    )
}

// ---- Status card ----

@Composable
private fun StatusCard(
    state: LiveLogState, stats: StoreStats, s: AppSettings,
    onStart: () -> Unit, onStop: () -> Unit, onScope: (Boolean) -> Unit, onEditApps: () -> Unit,
) {
    val nf = NumberFormat.getIntegerInstance()
    val idle = state.phase == LogPhase.Idle
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    when (state.phase) {
                        LogPhase.Idle -> "Not collecting"
                        LogPhase.Starting -> "Starting…"
                        LogPhase.Running -> "Collecting · ${nf.format(state.lines)} lines"
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    if (stats.lines == 0L) "Nothing stored yet" else "${nf.format(stats.lines)} stored · ${Format.size(stats.bytes)} · since ${shortWhen(stats.oldest)}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (idle) Button(onClick = onStart) { Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Start") }
            else Button(
                onClick = onStop,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer),
            ) { Icon(Icons.Rounded.Stop, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Stop") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (idle) {
                FilterChip(selected = !s.liveLogMyApps, onClick = { onScope(false) }, label = { Text("Everything") })
                FilterChip(selected = s.liveLogMyApps, onClick = { onScope(true) }, label = { Text("My apps (${s.liveLogApps.size})") })
                if (s.liveLogMyApps) TextButton(onClick = onEditApps) { Text("Edit my apps") }
            } else {
                FilterChip(selected = true, onClick = {}, enabled = false, label = { Text(state.scopeLabel) })
            }
        }
        state.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, fontFamily = FontFamily.Monospace) }
    }
}

// ---- Live ----

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LiveTab(
    repo: LiveLogRepository, filterState: LogFilterState, running: Boolean, bottom: androidx.compose.ui.unit.Dp,
    onPickApps: () -> Unit, onSave: (LogFilter) -> Unit, onShare: (LogFilter) -> Unit,
) {
    val context = LocalContext.current
    val snap by repo.recent.collectAsStateWithLifecycle()
    val f = filterState.toFilter()
    var lines by remember { mutableStateOf<List<LogEntry>>(emptyList()) }
    // Filtering happens off the main thread, and at most four times a second (the repository publishes in batches).
    LaunchedEffect(snap, f) {
        lines = withContext(kotlinx.coroutines.Dispatchers.Default) {
            val out = ArrayList<LogEntry>()
            val all = snap.lines
            var i = all.lastIndex
            while (i >= 0 && out.size < LIVE_CAP) { if (f.matches(all[i])) out += all[i]; i-- }
            out.reverse()
            out
        }
    }
    val listState = rememberLazyListState()
    var follow by remember { mutableStateOf(true) }
    var open by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress to listState.canScrollForward }.collect { (scrolling, forward) ->
            if (!forward) follow = true else if (scrolling) follow = false
        }
    }
    LaunchedEffect(lines, follow) { if (follow && lines.isNotEmpty()) listState.scrollToItem(lines.lastIndex) }

    Column(Modifier.fillMaxSize()) {
        FilterBar(filterState, repo.apps, regexAllowed = true, onPickApps = onPickApps)
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${NumberFormat.getIntegerInstance().format(lines.size)} lines" + if (lines.size >= LIVE_CAP) " (newest)" else "",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
            )
            val whole = f.copy(since = lines.firstOrNull()?.time ?: 0L)
            TextButton(onClick = { onSave(whole) }, enabled = lines.isNotEmpty()) { Icon(Icons.Rounded.Save, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Save view") }
            TipIconButton(Icons.Rounded.Share, "Share as .log", onClick = { onShare(whole) }, enabled = lines.isNotEmpty())
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (lines.isEmpty()) {
                EmptyState(
                    Icons.Rounded.Terminal,
                    if (snap.lines.isEmpty()) (if (running) "Waiting for lines" else "Not collecting") else "No lines match",
                    if (snap.lines.isEmpty() && !running) "Press Start to collect the device log. Nothing runs until you do." else null,
                    Modifier.verticalScroll(rememberScrollState()), tone = Accent.Slate.tone(),
                )
            } else {
                LazyColumn(state = listState, contentPadding = PaddingValues(bottom = bottom + 8.dp), modifier = Modifier.fillMaxSize()) {
                    items(lines, key = { it.id }) { e ->
                        LogLineRow(
                            e, repo.apps, expanded = open == e.id,
                            onClick = { open = if (open == e.id) null else e.id },
                            onFilterApp = { filterState.pkgs = filterState.pkgs + e.pkg },
                            onFilterTag = { filterState.tag = e.tag },
                            onCopy = { copy(context, plainLine(e)) },
                        )
                    }
                }
            }
            if (!follow && lines.isNotEmpty()) {
                val scope = rememberCoroutineScope()
                Surface(
                    onClick = { follow = true; scope.launch { listState.scrollToItem(lines.lastIndex) } },
                    shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer, shadowElevation = 4.dp,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = bottom + 12.dp),
                ) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.ArrowDownward, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Jump to latest")
                    }
                }
            }
        }
    }
}

private fun copy(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("log", text))
}

// ---- Search ----

@Composable
private fun SearchTab(
    repo: LiveLogRepository, filterState: LogFilterState, bottom: androidx.compose.ui.unit.Dp,
    onPickApps: () -> Unit, onSave: (LogFilter) -> Unit, onShare: (LogFilter) -> Unit,
) {
    val context = LocalContext.current
    var range by rememberSaveable { mutableStateOf(1) }
    // A custom range, once picked: [customFrom, customTo]; range == -1 selects it.
    var customFrom by rememberSaveable { mutableStateOf(0L) }
    var customTo by rememberSaveable { mutableStateOf(0L) }
    var askCustom by remember { mutableStateOf(false) }
    var tick by remember { mutableStateOf(0) }
    val results = remember { mutableStateListOf<LogEntry>() }
    var loading by remember { mutableStateOf(false) }
    var ended by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<Long?>(null) }
    val listState = rememberLazyListState()

    fun current(): LogFilter {
        val now = System.currentTimeMillis()
        return when {
            range == -1 -> filterState.toFilter(customFrom, customTo)
            RANGES[range].second == 0L -> filterState.toFilter()
            else -> filterState.toFilter(now - RANGES[range].second)
        }
    }

    val key = Triple(filterState.toFilter(), range to (customFrom to customTo), tick)
    LaunchedEffect(key) {
        delay(250)
        loading = true; ended = false
        val f = current()
        val page = withContext(Dispatchers.IO) { runCatching { repo.store.query(f, null, PAGE) }.getOrDefault(emptyList()) }
        results.clear(); results.addAll(page)
        ended = page.size < PAGE
        loading = false
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }.collect { last ->
            if (last >= 0 && last >= results.size - 20 && !loading && !ended && results.isNotEmpty()) {
                loading = true
                val before = results.last().id
                val f = current()
                val page = withContext(Dispatchers.IO) { runCatching { repo.store.query(f, before, PAGE) }.getOrDefault(emptyList()) }
                results.addAll(page)
                ended = page.size < PAGE
                loading = false
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        ChipRow(Modifier.padding(top = 8.dp)) {
            RANGES.forEachIndexed { i, (label, _) -> FilterChip(selected = range == i, onClick = { range = i }, label = { Text(label) }) }
            FilterChip(selected = range == -1, onClick = { askCustom = true }, label = { Text("Custom") })
        }
        FilterBar(filterState, repo.apps, regexAllowed = false, onPickApps = onPickApps)
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (results.isEmpty() && !loading) "No results" else NumberFormat.getIntegerInstance().format(results.size) + if (ended) " results" else "+ results (newest first)",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
            )
            TipIconButton(Icons.Rounded.Refresh, "Search again", onClick = { tick++ })
            TextButton(onClick = { onSave(current()) }, enabled = results.isNotEmpty()) { Icon(Icons.Rounded.Save, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Save view") }
            TipIconButton(Icons.Rounded.Share, "Share as .log", onClick = { onShare(current()) }, enabled = results.isNotEmpty())
        }
        LazyColumn(state = listState, contentPadding = PaddingValues(bottom = bottom + 8.dp), modifier = Modifier.weight(1f).fillMaxWidth()) {
            items(results, key = { it.id }) { e ->
                LogLineRow(
                    e, repo.apps, expanded = open == e.id,
                    onClick = { open = if (open == e.id) null else e.id },
                    onFilterApp = { filterState.pkgs = filterState.pkgs + e.pkg },
                    onFilterTag = { filterState.tag = e.tag },
                    onCopy = { copy(context, plainLine(e)) },
                )
            }
        }
    }

    if (askCustom) {
        val fmt = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US) }
        val now = System.currentTimeMillis()
        CustomRangeDialog(
            from = fmt.format(if (customFrom > 0) customFrom else now - 3_600_000L),
            to = fmt.format(if (customTo > 0) customTo else now),
            onApply = { a, b -> customFrom = a; customTo = b; range = -1; askCustom = false },
            onDismiss = { askCustom = false },
        )
    }
}

// ---- Saved ----

@Composable
private fun SavedTab(repo: LiveLogRepository, saved: List<SavedLog>, bottom: androidx.compose.ui.unit.Dp) {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf<Long?>(null) }
    var confirm by remember { mutableStateOf<SavedLog?>(null) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { repo.refreshSaved() } }

    if (saved.isEmpty()) {
        EmptyState(
            Icons.Rounded.Description, "Nothing saved",
            "Use Save view on Live or Search to keep what you're looking at as a .log file. Saved logs aren't pruned.",
            Modifier.verticalScroll(rememberScrollState()), tone = Accent.Slate.tone(),
        )
        return
    }
    val nf = NumberFormat.getIntegerInstance()
    LazyColumn(contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = bottom + 24.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        items(saved, key = { it.id }) { s ->
            val file = File(s.path)
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(6.dp), modifier = Modifier.fillMaxWidth()) {
                Row(
                    Modifier.clickable {
                        if (file.exists()) nav.push(Route.TextEditor(FsLocation(LocalFileSystem.ID, s.path)))
                        else c.ops.message("The file is gone: ${file.name}")
                    }.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(s.name, style = MaterialTheme.typography.titleMedium, maxLines = 2)
                        Text(
                            (if (s.lines > 0) "${shortWhen(s.from)} – ${shortWhen(s.to, s.from)}\n" else "") +
                                "${nf.format(s.lines)} lines · ${Format.size(s.bytes)} · saved ${shortWhen(s.created)}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Box {
                        TipIconButton(Icons.Rounded.MoreVert, "More", onClick = { menu = s.id })
                        DropdownMenu(expanded = menu == s.id, onDismissRequest = { menu = null }) {
                            DropdownMenuItem(text = { Text("Share") }, leadingIcon = { Icon(Icons.Rounded.Share, null) }, onClick = {
                                menu = null
                                if (!file.exists()) { c.ops.message("The file is gone"); return@DropdownMenuItem }
                                FileOpener.share(context, listOf(FileProvider.getUriForFile(context, "${context.packageName}.files", file)), "text/plain")
                            })
                            DropdownMenuItem(text = { Text("Show in folder") }, leadingIcon = { Icon(Icons.Rounded.FolderOpen, null) }, onClick = {
                                menu = null
                                if (file.exists()) nav.reveal(FsLocation(LocalFileSystem.ID, s.path)) else c.ops.message("The file is gone")
                            })
                            DropdownMenuItem(
                                text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                                leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                onClick = { menu = null; confirm = s },
                            )
                        }
                    }
                }
            }
        }
    }
    confirm?.let { s ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Delete “${s.name}”?") },
            text = { Text("The .log file is deleted for good.") },
            confirmButton = { TextButton(onClick = { confirm = null; scope.launch { repo.deleteSaved(s); c.ops.done("Deleted") } }) { Text("Delete", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}
