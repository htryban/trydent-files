package com.trydent.files.ui.modzip

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.trydent.files.ui.components.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.ui.components.TipIconButton
import com.trydent.files.core.modzip.ModuleZip
import com.trydent.files.core.modzip.ModuleZipGroup
import com.trydent.files.core.util.Format
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.Route
import com.trydent.files.ui.cleanup.CleanupScanningCard
import com.trydent.files.ui.cleanup.CleanupSummary
import com.trydent.files.ui.cleanup.NothingHere
import com.trydent.files.ui.cleanup.folderLabel
import com.trydent.files.ui.components.EmptyState
import com.trydent.files.ui.components.IconTile
import com.trydent.files.ui.components.Pill
import com.trydent.files.ui.components.SectionHeader
import com.trydent.files.ui.components.segmentShape
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import kotlinx.coroutines.launch

private enum class ZipFilter(val label: String) {
    Older("Older versions"), Installed("Installed already"), All("All")
}

private class Cleanup(val files: List<ModuleZip>, val note: String?)

/** Module zip cleanup: every Magisk/KernelSU/APatch module zip on the device by module, with what can go. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ModuleZipCleanupScreen() {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    ModuleZipScanEffects()
    val state by c.moduleZips.state.collectAsStateWithLifecycle()
    val progress by c.moduleZips.progress.collectAsStateWithLifecycle()
    val rootBusy by c.rootAccess.busy.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(ZipFilter.Older) }
    var cleanup by remember { mutableStateOf<Cleanup?>(null) }
    val primary = c.storage.primaryPath
    val tone = Accent.Purple.tone()

    val groups = state.groups
    val withOlder = groups.filter { it.reclaimable.isNotEmpty() }
    val installedCovered = groups.filter { it.coveredByInstalled.isNotEmpty() }
        .sortedByDescending { g -> g.coveredByInstalled.sumOf { it.size } }
    val open = { g: ModuleZipGroup -> nav.push(Route.ModuleZipVersions(g.newest.location)) }

    fun deleteOlder() {
        if (state.reclaimable.isNotEmpty()) cleanup = Cleanup(state.reclaimable, "Keeps the newest zip of every module.")
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            Column {
                LargeTopAppBar(
                    title = { Text("Module zips") },
                    navigationIcon = { TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = { nav.back() }) },
                    actions = {
                        TipIconButton(Icons.Rounded.DeleteSweep, "Select all older versions", onClick = ::deleteOlder, enabled = state.reclaimable.isNotEmpty())
                        TipIconButton(Icons.Rounded.Refresh, "Scan again", onClick = {
                            c.moduleZips.refresh(force = true)
                            if (state.installedKnown) scope.launch { c.modules.refresh() }
                        })
                    },
                    scrollBehavior = scroll,
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                )
                if (progress.running && state.scanned) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
    ) { pad ->
        if (!state.scanned) {
            CleanupScanningCard(Icons.Rounded.Extension, tone, "module zips", progress.found, progress.read, Modifier.padding(top = pad.calculateTopPadding()))
        } else if (state.zips.isEmpty()) {
            EmptyState(
                Icons.Rounded.Extension, "No module zips",
                "No zip on this device's storage is a Magisk, KernelSU or APatch module.",
                Modifier.padding(top = pad.calculateTopPadding()),
                tone = tone,
            )
        } else LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 960.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 24.dp),
        ) {
            item(key = "summary") {
                val n = state.zips.size
                val unknown = state.unknown.size
                CleanupSummary(
                    Icons.Rounded.Extension, tone,
                    title = "$n module ${if (n == 1) "zip" else "zips"} · ${Format.size(state.totalBytes)}",
                    subtitle = if (state.reclaimableBytes > 0) "${Format.size(state.reclaimableBytes)} in older versions and duplicates" else "No older versions or duplicates",
                    note = listOfNotNull(
                        "${groups.size} ${if (groups.size == 1) "module" else "modules"}",
                        if (unknown > 0) "$unknown ${if (unknown == 1) "zip" else "zips"} couldn't be read" else null,
                    ).joinToString(" · "),
                    action = if (state.reclaimableBytes > 0) "Select all older versions" else null,
                    onAction = ::deleteOlder,
                )
            }
            item(key = "chips") {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ZipFilter.entries.forEach { f ->
                        FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) })
                    }
                }
            }
            when (filter) {
                ZipFilter.Older -> {
                    if (withOlder.isEmpty()) item(key = "none") { NothingHere("No older versions or duplicates. Every module has one zip.") }
                    groupSection("Modules with older versions", "older", withOlder,
                        subtitle = { g -> "${filesText(g)} · newest ${g.newest.versionShort}${installedText(g)}" },
                        bytes = { it.reclaimableBytes }, open = open)
                }
                ZipFilter.Installed -> {
                    if (!state.installedKnown) {
                        item(key = "root") {
                            RootNeeded(busy = rootBusy) { c.rootAccess.grant() }
                        }
                    } else if (installedCovered.isEmpty()) {
                        item(key = "none") { NothingHere("No module zip is at or below the version you have installed.") }
                    } else {
                        item(key = "installed-h") {
                            SectionHeader("Same or older than installed", action = {
                                TextButton(onClick = {
                                    cleanup = Cleanup(installedCovered.flatMap { it.coveredByInstalled }, "The installed modules stay as they are.")
                                }) { Text("Delete all") }
                            })
                        }
                        groupSection(null, "installed", installedCovered,
                            subtitle = { g ->
                                val n = g.coveredByInstalled.size
                                "${if (n == 1) "1 zip" else "$n zips"}${installedText(g)}"
                            },
                            bytes = { g -> g.coveredByInstalled.sumOf { it.size } }, open = open)
                    }
                }
                ZipFilter.All -> {
                    if (state.installedKnown) {
                        groupSection("Installed modules", "inst", groups.filter { it.installed != null },
                            subtitle = { g -> "${filesText(g)} · newest ${g.newest.versionShort}${installedText(g)}" },
                            bytes = { it.totalBytes }, open = open)
                        groupSection("Not installed", "not", groups.filter { it.installed == null },
                            subtitle = { g -> "${filesText(g)} · newest ${g.newest.versionShort}" },
                            bytes = { it.totalBytes }, open = open)
                    } else {
                        groupSection("Modules", "all", groups,
                            subtitle = { g -> "${filesText(g)} · newest ${g.newest.versionShort}" },
                            bytes = { it.totalBytes }, open = open)
                    }
                    if (state.unknown.isNotEmpty()) {
                        item(key = "unk-h") { SectionHeader("Couldn't read") }
                        itemsIndexed(state.unknown, key = { _, f -> "unk-${f.path}" }) { i, f ->
                            UnknownRow(f, primary, segmentShape(i, state.unknown.size),
                                Modifier.padding(bottom = if (i == state.unknown.lastIndex) 0.dp else 3.dp)) {
                                nav.push(Route.ModuleZipVersions(f.location))
                            }
                        }
                    }
                }
            }
        }
    }

    cleanup?.let { cl ->
        DeleteModuleZipsDialog(
            cl.files, cl.note,
            onDismiss = { cleanup = null },
            onConfirm = { cleanup = null; c.ops.delete(cl.files.map { it.toItem() }) },
        )
    }
}

private fun filesText(g: ModuleZipGroup) = if (g.files.size == 1) "1 zip" else "${g.files.size} zips"

/** " · installed v3.12", " · not installed", or nothing when installed modules can't be read. */
private fun installedText(g: ModuleZipGroup): String = when {
    !g.installedKnown -> ""
    g.installed == null -> " · not installed"
    else -> " · installed ${g.installed.versionShort}"
}

private fun LazyListScope.groupSection(
    title: String?,
    key: String,
    groups: List<ModuleZipGroup>,
    subtitle: (ModuleZipGroup) -> String,
    bytes: (ModuleZipGroup) -> Long,
    open: (ModuleZipGroup) -> Unit,
) {
    if (groups.isEmpty()) return
    if (title != null) item(key = "$key-h") { SectionHeader(title) }
    itemsIndexed(groups, key = { _, g -> "$key-${g.id}" }) { i, g ->
        GroupRow(
            g, subtitle(g), bytes(g), segmentShape(i, groups.size),
            Modifier.padding(bottom = if (i == groups.lastIndex) 0.dp else 3.dp),
        ) { open(g) }
    }
}

@Composable
private fun RootNeeded(busy: Boolean, onAllow: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Icons.Rounded.VerifiedUser, Accent.Green.tone(), size = 40.dp)
                Spacer(Modifier.size(16.dp))
                Text("Compare with installed modules", style = MaterialTheme.typography.titleMedium)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Installed modules live in a folder only root can read. With root access, this shows the zips " +
                    "you've already installed (or that are older than what's installed).",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            FilledTonalButton(onClick = onAllow, enabled = !busy) { Text(if (busy) "Asking…" else "Allow root access") }
        }
    }
}

@Composable
private fun GroupRow(g: ModuleZipGroup, subtitle: String, bytes: Long, shape: Shape, modifier: Modifier, onClick: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = shape, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            ModuleZipIcon(g.id, size = 40.dp)
            Spacer(Modifier.size(16.dp))
            Column(Modifier.weight(1f)) {
                Text(g.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            if (bytes > 0) {
                Spacer(Modifier.size(12.dp))
                Pill(Format.size(bytes), if (g.reclaimable.isNotEmpty()) Accent.Orange.tone() else Accent.Slate.tone())
            }
        }
    }
}

@Composable
private fun UnknownRow(f: ModuleZip, primary: String, shape: Shape, modifier: Modifier, onClick: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = shape, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            ModuleZipIcon(null, size = 40.dp)
            Spacer(Modifier.size(16.dp))
            Column(Modifier.weight(1f)) {
                Text(f.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Text(
                    "${Format.size(f.size)} · ${f.location.folderLabel(primary)}",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
