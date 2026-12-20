package com.trydent.files.ui.root

import android.content.Intent
import com.trydent.files.ui.components.AppBottomSheet
import com.trydent.files.ui.components.Tip
import com.trydent.files.ui.components.TipIconButton
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.ExtensionOff
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import com.trydent.files.ui.components.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.root.LsposedModule
import com.trydent.files.core.root.ModulesState
import com.trydent.files.core.root.RootModule
import com.trydent.files.core.root.RootState
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.RootFileSystem
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.components.AppIcon
import com.trydent.files.ui.components.EmptyState
import com.trydent.files.ui.components.IconTile
import com.trydent.files.ui.components.Pill
import com.trydent.files.ui.components.PropRow
import com.trydent.files.ui.components.segmentShape
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import com.trydent.files.ui.theme.Tone
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue

private enum class Filter(val label: String) { All("All"), Enabled("Enabled"), Disabled("Disabled") }

/** A stable, varied color per module, like app icons; grey when it's off. */
@Composable
internal fun moduleTone(id: String, enabled: Boolean): Tone {
    if (!enabled) return Accent.Slate.tone()
    val palette = listOf(Accent.Blue, Accent.Green, Accent.Orange, Accent.Purple, Accent.Pink, Accent.Teal, Accent.Amber)
    return palette[id.hashCode().absoluteValue % palette.size].tone()
}

// ---------------------------------------------------------------------------------------------
// Root modules
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RootModulesScreen() {
    val c = LocalAppContainer.current
    val state by c.modules.state.collectAsStateWithLifecycle()
    val root by c.root.state.collectAsStateWithLifecycle()
    val manager by c.rootAccess.manager.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var filter by rememberSaveable { mutableStateOf(Filter.All) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { c.modules.refresh() }

    val all = state.modules
    val shown = all.filter {
        when (filter) {
            Filter.All -> true
            Filter.Enabled -> it.enabled
            Filter.Disabled -> !it.enabled
        }
    }
    ModulesScaffold(
        title = "Modules",
        root = root,
        state = state,
        onRefresh = { scope.launch { c.modules.refresh(); c.moduleSources.refreshProjects() } },
        onOpenManager = if (manager != null) c.rootAccess::openManager else null,
        openManagerLabel = "Open ${manager?.label ?: "root manager"}",
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().widthIn(max = 960.dp),
            contentPadding = pad,
        ) {
            item(key = "hero") {
                val granted = root as? RootState.Granted
                HeroCard(
                    icon = Icons.Rounded.VerifiedUser,
                    title = granted?.let { "${it.provider}${it.version?.let { v -> " $v" } ?: ""}" } ?: "Root",
                    subtitle = "${plural(all.size, "module")} · ${all.count { it.enabled }} enabled" +
                        (all.count { it.updatePending || it.removePending }.takeIf { it > 0 }?.let { " · $it waiting for reboot" } ?: ""),
                    action = manager?.let { m -> "Open ${m.label}" to c.rootAccess::openManager },
                )
            }
            item(key = "filters") { FilterRow(filter, { filter = it }, all.size, all.count { it.enabled }) }
            if (shown.isEmpty()) item(key = "empty") {
                Text(
                    if (all.isEmpty()) "No modules installed" else "No ${filter.label.lowercase()} modules",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp),
                )
            }
            itemsIndexed(shown, key = { _, m -> m.id }) { i, m ->
                ModuleRow(m, segmentShape(i, shown.size), Modifier.animateItem()) { openId = m.id }
            }
        }
    }
    all.firstOrNull { it.id == openId }?.let { m -> ModuleSheet(m, managerLabel = manager?.label, onDismiss = { openId = null }) }
}

@Composable
private fun ModuleRow(m: RootModule, shape: androidx.compose.ui.graphics.Shape, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = shape,
        modifier = modifier.fillMaxWidth().padding(bottom = 3.dp),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.Top) {
            IconTile(if (m.enabled) Icons.Rounded.Extension else Icons.Rounded.ExtensionOff, moduleTone(m.id, m.enabled), size = 44.dp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(m.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(m.version, m.author?.let { "by $it" }).joinToString(" · ").ifEmpty { m.id },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                m.description?.let {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            StatusPill(m, Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun StatusPill(m: RootModule, modifier: Modifier = Modifier) {
    when {
        m.removePending -> Pill("Removing", Accent.Red.tone(), modifier)
        m.updatePending -> Pill("Updated", Accent.Amber.tone(), modifier)
        !m.enabled -> Pill("Off", Accent.Slate.tone(), modifier)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ModuleSheet(m: RootModule, managerLabel: String?, onDismiss: () -> Unit) {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val size by produceState<String?>("Calculating…", m.path) {
        value = runCatching { c.modules.sizeOf(m) }.getOrNull()?.let(Format::size) ?: "Unknown"
    }
    AppBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 24.dp).padding(bottom = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(
                    if (m.enabled) Icons.Rounded.Extension else Icons.Rounded.ExtensionOff,
                    moduleTone(m.id, m.enabled), size = 56.dp,
                )
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(m.name, style = MaterialTheme.typography.headlineSmall)
                    Text(
                        listOfNotNull(
                            m.version?.let { v -> m.versionCode?.let { "$v ($it)" } ?: v },
                            m.author?.let { "by $it" },
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (m.enabled) Pill("Enabled", Accent.Green.tone()) else Pill("Disabled", Accent.Slate.tone())
                if (m.removePending) Pill("Removed at next reboot", Accent.Red.tone())
                if (m.updatePending) Pill("Update applies at next reboot", Accent.Amber.tone())
                m.features.forEach { Pill(it.label, Accent.Blue.tone()) }
            }
            m.description?.let {
                Spacer(Modifier.height(16.dp))
                Text(it, style = MaterialTheme.typography.bodyLarge)
            }
            RootModuleShareSection(m)
            Spacer(Modifier.height(4.dp))
            SelectionContainer {
                Column {
                    PropRow("ID", m.id, mono = true)
                    PropRow("Folder", m.path, mono = true)
                    PropRow("Size", size ?: "Unknown")
                    m.updateJson?.let { PropRow("Update info", it, mono = true) }
                    m.props.filterKeys { it !in SHOWN_PROPS }.forEach { (k, v) -> if (v.isNotBlank()) PropRow(k, v, mono = true) }
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = {
                    onDismiss(); nav.browse(FsLocation(RootFileSystem.ID, m.path))
                }) {
                    Icon(Icons.Rounded.FolderOpen, null, Modifier.padding(end = 8.dp)); Text("Browse folder")
                }
                if (managerLabel != null) OutlinedButton(onClick = c.rootAccess::openManager) {
                    Text("Open in $managerLabel", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

private val SHOWN_PROPS = setOf("id", "name", "version", "versionCode", "author", "description", "updateJson")

// ---------------------------------------------------------------------------------------------
// LSPosed
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LsposedScreen() {
    val c = LocalAppContainer.current
    val state by c.modules.state.collectAsStateWithLifecycle()
    val root by c.root.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var filter by rememberSaveable { mutableStateOf(Filter.All) }
    var openPkg by rememberSaveable { mutableStateOf<String?>(null) }
    val openManager: () -> Unit = {
        scope.launch { if (!c.modules.openLsposedManager()) c.ops.message("Couldn't open LSPosed") }
    }

    LaunchedEffect(Unit) { c.modules.refresh() }

    val lsp = state.lsposed
    val all = lsp?.modules.orEmpty()
    val shown = all.filter {
        when (filter) {
            Filter.All -> true
            Filter.Enabled -> it.enabled
            Filter.Disabled -> !it.enabled
        }
    }
    ModulesScaffold(
        title = "LSPosed",
        root = root,
        state = state,
        onRefresh = { scope.launch { c.modules.refresh(); c.moduleSources.refreshProjects() } },
        onOpenManager = if (lsp != null) openManager else null,
        openManagerLabel = "Open LSPosed",
    ) { pad ->
        if (lsp == null) {
            EmptyState(Icons.Rounded.Layers, "LSPosed isn't installed", "No LSPosed module was found in /data/adb/modules.")
            return@ModulesScaffold
        }
        LazyColumn(Modifier.fillMaxSize().widthIn(max = 960.dp), contentPadding = pad) {
            item(key = "hero") {
                val fw = lsp.framework
                HeroCard(
                    icon = Icons.Rounded.Layers,
                    title = "${fw.name}${fw.version?.let { " $it" } ?: ""}",
                    subtitle = if (lsp.error != null) lsp.error
                    else "${plural(all.size, "module")} · ${all.count { it.enabled }} enabled" + if (!fw.enabled) " · framework disabled" else "",
                    action = "Open LSPosed" to openManager,
                )
            }
            item(key = "filters") { FilterRow(filter, { filter = it }, all.size, all.count { it.enabled }) }
            if (shown.isEmpty()) item(key = "empty") {
                Text(
                    if (all.isEmpty()) "No modules" else "No ${filter.label.lowercase()} modules",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp),
                )
            }
            itemsIndexed(shown, key = { _, m -> m.pkg }) { i, m ->
                LsposedRow(m, segmentShape(i, shown.size), Modifier.animateItem()) { openPkg = m.pkg }
            }
        }
    }
    all.firstOrNull { it.pkg == openPkg }?.let { m -> LsposedSheet(m, onDismiss = { openPkg = null }) }
}

@Composable
private fun LsposedRow(m: LsposedModule, shape: androidx.compose.ui.graphics.Shape, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = shape,
        modifier = modifier.fillMaxWidth().padding(bottom = 3.dp),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            AppIcon(m.pkg, size = 44.dp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(m.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    listOfNotNull(m.versionName, scopeSummary(m)).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (m.scope.isNotEmpty()) Text(
                    m.scope.map { it.label }.distinct().joinToString(", "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            when {
                !m.installed -> Pill("Not installed", Accent.Red.tone(), Modifier.padding(start = 8.dp))
                !m.enabled -> Pill("Off", Accent.Slate.tone(), Modifier.padding(start = 8.dp))
            }
        }
    }
}

private fun scopeSummary(m: LsposedModule): String = plural(m.scope.map { it.pkg }.distinct().size, "app") + " in scope"

private fun plural(n: Int, word: String) = if (n == 1) "1 $word" else "$n ${word}s"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun LsposedSheet(m: LsposedModule, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val nav = LocalNavigator.current
    AppBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 24.dp).padding(bottom = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(m.pkg, size = 56.dp)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(m.label, style = MaterialTheme.typography.headlineSmall)
                    Text(
                        listOfNotNull(m.versionName?.let { "Version $it" }, m.api).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (m.enabled) {
                    val users = m.enabledUsers.sorted()
                    Pill(if (users == listOf(0)) "Enabled" else "Enabled for user ${users.joinToString(", ")}", Accent.Green.tone())
                } else Pill("Disabled", Accent.Slate.tone())
                if (!m.installed) Pill("App not installed", Accent.Red.tone())
            }
            m.description?.let {
                Spacer(Modifier.height(16.dp))
                Text(it, style = MaterialTheme.typography.bodyLarge)
            }
            Spacer(Modifier.height(16.dp))
            Text("Scope", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(4.dp))
            if (m.scope.isEmpty()) {
                Text(
                    "No apps selected",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
            m.scope.forEach { s ->
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(s.pkg, size = 36.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            s.pkg,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (s.userId != 0) Pill("User ${s.userId}", Accent.Slate.tone(), Modifier.padding(start = 8.dp))
                }
            }
            LsposedShareSection(m)
            Spacer(Modifier.height(4.dp))
            SelectionContainer {
                Column {
                    PropRow("Package", m.pkg, mono = true)
                    m.apkPath?.let { PropRow("APK", it, mono = true) }
                }
            }
            Spacer(Modifier.height(16.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (m.launchable) item {
                    FilledTonalButton(onClick = {
                        context.packageManager.getLaunchIntentForPackage(m.pkg)?.let { context.startActivity(it) }
                    }) { Icon(Icons.Rounded.Apps, null, Modifier.padding(end = 8.dp)); Text("Open app") }
                }
                if (m.installed) item {
                    OutlinedButton(onClick = {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${m.pkg}")))
                    }) { Icon(Icons.Rounded.Info, null, Modifier.padding(end = 8.dp)); Text("App info") }
                }
                m.apkPath?.substringBeforeLast('/')?.let { dir ->
                    item {
                        OutlinedButton(onClick = { onDismiss(); nav.browse(FsLocation(RootFileSystem.ID, dir)) }) {
                            Icon(Icons.Rounded.FolderOpen, null, Modifier.padding(end = 8.dp)); Text("Browse APK")
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Shared
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ModulesScaffold(
    title: String,
    root: RootState,
    state: ModulesState,
    onRefresh: () -> Unit,
    onOpenManager: (() -> Unit)?,
    openManagerLabel: String,
    content: @Composable (PaddingValues) -> Unit,
) {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var projectFolders by rememberSaveable { mutableStateOf(false) }
    if (projectFolders) ProjectFoldersSheet(onDismiss = { projectFolders = false })
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(title) },
                navigationIcon = { TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = { nav.back() }) },
                actions = {
                    TipIconButton(Icons.Rounded.Refresh, "Refresh", onClick = onRefresh, enabled = root is RootState.Granted)
                    TipIconButton(Icons.Rounded.FolderSpecial, "Project folders", onClick = { projectFolders = true }, enabled = root is RootState.Granted)
                    if (onOpenManager != null) Tip(openManagerLabel) {
                        IconButton(onClick = onOpenManager) {
                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, openManagerLabel)
                        }
                    }
                },
                scrollBehavior = scroll,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
    ) { pad ->
        val inner = PaddingValues(
            start = 16.dp, end = 16.dp, top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 96.dp,
        )
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            when {
                root !is RootState.Granted -> EmptyState(
                    Icons.Rounded.Lock,
                    "Root access needed",
                    "Modules live in /data/adb, which only root can read.",
                    modifier = Modifier.padding(top = pad.calculateTopPadding()),
                    action = { Button(onClick = { c.rootAccess.grant() }) { Text("Grant root") } },
                )
                !state.loaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator() }
                state.error != null && state.modules.isEmpty() -> EmptyState(
                    Icons.Rounded.ExtensionOff, "Couldn't read modules", state.error,
                    modifier = Modifier.padding(top = pad.calculateTopPadding()),
                    action = { FilledTonalButton(onClick = onRefresh) { Text("Retry") } },
                )
                else -> PullToRefreshBox(
                    isRefreshing = state.loading,
                    onRefresh = onRefresh,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { content(inner) }
                }
            }
        }
    }
}

@Composable
private fun HeroCard(icon: ImageVector, title: String, subtitle: String, action: Pair<String, () -> Unit>?) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(icon, Tone(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary), size = 48.dp)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleLarge)
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (action != null) {
                Spacer(Modifier.height(14.dp))
                Button(onClick = action.second, modifier = Modifier.align(Alignment.End)) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.padding(end = 8.dp))
                    Text(action.first, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun FilterRow(filter: Filter, onFilter: (Filter) -> Unit, total: Int, enabled: Int) {
    Row(
        Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Filter.entries.forEach { f ->
            val n = when (f) {
                Filter.All -> total
                Filter.Enabled -> enabled
                Filter.Disabled -> total - enabled
            }
            FilterChip(selected = filter == f, onClick = { onFilter(f) }, label = { Text("${f.label} $n") })
        }
    }
}
