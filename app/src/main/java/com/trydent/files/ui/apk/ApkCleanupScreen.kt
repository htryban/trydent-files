package com.trydent.files.ui.apk

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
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
import com.trydent.files.core.apk.ApkInfo
import com.trydent.files.core.apk.ApkPackage
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FileKind
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.Route
import com.trydent.files.ui.cleanup.CleanupScanningCard
import com.trydent.files.ui.cleanup.CleanupSummary
import com.trydent.files.ui.cleanup.NothingHere
import com.trydent.files.ui.components.EmptyState
import com.trydent.files.ui.components.IconTile
import com.trydent.files.ui.components.Pill
import com.trydent.files.ui.components.SectionHeader
import com.trydent.files.ui.components.segmentShape
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent

private enum class ApkFilter(val label: String) {
    Older("Older versions"), Installed("Installed already"), All("All")
}

/** What a cleanup is about to delete, and the line that says what stays. */
private class Cleanup(val files: List<ApkInfo>, val note: String?)

/** APK cleanup: every APK on the device by app, with what can go. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApkCleanupScreen() {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    ApkScanEffects()
    val state by c.apks.state.collectAsStateWithLifecycle()
    val progress by c.apks.progress.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(ApkFilter.Older) }
    var cleanup by remember { mutableStateOf<Cleanup?>(null) }
    val primary = c.storage.primaryPath

    val packages = state.packages
    val withOlder = packages.filter { it.reclaimable.isNotEmpty() }
    val installedCovered = packages.filter { it.coveredByInstalled.isNotEmpty() }
        .sortedByDescending { p -> p.coveredByInstalled.sumOf { it.size } }
    val installed = packages.filter { it.installed != null }
    val notInstalled = packages.filter { it.installed == null }

    fun deleteOlder() {
        if (state.reclaimable.isNotEmpty()) {
            cleanup = Cleanup(state.reclaimable, "Keeps the newest version of every app.")
        }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            Column {
                LargeTopAppBar(
                    title = { Text("APK cleanup") },
                    navigationIcon = { TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = { nav.back() }) },
                    actions = {
                        TipIconButton(Icons.Rounded.DeleteSweep, "Select all older versions", onClick = ::deleteOlder, enabled = state.reclaimable.isNotEmpty())
                        TipIconButton(Icons.Rounded.Refresh, "Scan again", onClick = { c.apks.refresh(force = true) })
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
            CleanupScanningCard(Icons.Rounded.Android, FileKind.Apk.tone(), "APK files", progress.found, progress.parsed, Modifier.padding(top = pad.calculateTopPadding()))
        } else if (state.apks.isEmpty()) {
            EmptyState(
                Icons.Rounded.Android, "No APK files",
                "Nothing on this device's storage looks like an APK or a split bundle.",
                Modifier.padding(top = pad.calculateTopPadding()),
                tone = FileKind.Apk.tone(),
            )
        } else LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 960.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 24.dp),
        ) {
            item(key = "summary") {
                val n = state.apks.size
                val unknown = state.unknown.size
                CleanupSummary(
                    Icons.Rounded.Android, FileKind.Apk.tone(),
                    title = "$n APK ${if (n == 1) "file" else "files"} · ${Format.size(state.totalBytes)}",
                    subtitle = if (state.reclaimableBytes > 0) "${Format.size(state.reclaimableBytes)} in older versions and duplicates" else "No older versions or duplicates",
                    note = if (unknown > 0) "$unknown ${if (unknown == 1) "file" else "files"} couldn't be read" else null,
                    action = if (state.reclaimableBytes > 0) "Select all older versions" else null,
                    onAction = ::deleteOlder,
                )
            }
            item(key = "chips") {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ApkFilter.entries.forEach { f ->
                        FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) })
                    }
                }
            }
            when (filter) {
                ApkFilter.Older -> {
                    if (withOlder.isEmpty()) item(key = "none") { NothingHere("No older versions or duplicates. Every app has one APK file.") }
                    packageSection("Apps with older versions", "older", withOlder, primary,
                        subtitle = { p -> "${p.files.size} files · newest ${p.newest.versionShort} · ${installedText(p)}" },
                        bytes = { it.reclaimableBytes }, open = { nav.push(Route.ApkVersions(it.newest.location)) })
                }
                ApkFilter.Installed -> {
                    if (installedCovered.isEmpty()) item(key = "none") { NothingHere("No APK file is at or below the version you have installed.") }
                    else item(key = "installed-h") {
                        SectionHeader("Same or older than installed", action = {
                            TextButton(onClick = {
                                cleanup = Cleanup(installedCovered.flatMap { it.coveredByInstalled }, "The apps themselves stay installed.")
                            }) { Text("Delete all") }
                        })
                    }
                    packageSection(null, "installed", installedCovered, primary,
                        subtitle = { p ->
                            val n = p.coveredByInstalled.size
                            "${if (n == 1) "1 file" else "$n files"} · ${installedText(p)}"
                        },
                        bytes = { p -> p.coveredByInstalled.sumOf { it.size } }, open = { nav.push(Route.ApkVersions(it.newest.location)) })
                }
                ApkFilter.All -> {
                    packageSection("Installed apps", "inst", installed, primary,
                        subtitle = { p -> "${filesText(p)} · newest ${p.newest.versionShort} · ${installedText(p)}" },
                        bytes = { it.totalBytes }, open = { nav.push(Route.ApkVersions(it.newest.location)) })
                    packageSection("Not installed", "not", notInstalled, primary,
                        subtitle = { p -> "${filesText(p)} · newest ${p.newest.versionShort}" },
                        bytes = { it.totalBytes }, open = { nav.push(Route.ApkVersions(it.newest.location)) })
                    if (state.unknown.isNotEmpty()) {
                        item(key = "unk-h") { SectionHeader("Unknown files") }
                        itemsIndexed(state.unknown, key = { _, f -> "unk-${f.path}" }) { i, f ->
                            UnknownRow(f, primary, segmentShape(i, state.unknown.size),
                                Modifier.padding(bottom = if (i == state.unknown.lastIndex) 0.dp else 3.dp)) {
                                nav.push(Route.ApkVersions(f.location))
                            }
                        }
                    }
                }
            }
        }
    }

    cleanup?.let { cl ->
        DeleteApksDialog(
            cl.files, cl.note,
            onDismiss = { cleanup = null },
            onConfirm = { cleanup = null; c.ops.delete(cl.files.map { it.toItem() }) },
        )
    }
}

private fun filesText(p: ApkPackage) = if (p.files.size == 1) "1 file" else "${p.files.size} files"

private fun installedText(p: ApkPackage) = p.installed?.let { "installed ${it.versionShort}" } ?: "not installed"

private fun LazyListScope.packageSection(
    title: String?,
    key: String,
    groups: List<ApkPackage>,
    primary: String,
    subtitle: (ApkPackage) -> String,
    bytes: (ApkPackage) -> Long,
    open: (ApkPackage) -> Unit,
) {
    if (groups.isEmpty()) return
    if (title != null) item(key = "$key-h") { SectionHeader(title) }
    itemsIndexed(groups, key = { _, g -> "$key-${g.packageName}" }) { i, g ->
        PackageRow(
            g, subtitle(g), bytes(g), segmentShape(i, groups.size),
            Modifier.padding(bottom = if (i == groups.lastIndex) 0.dp else 3.dp),
        ) { open(g) }
    }
}

@Composable
private fun PackageRow(g: ApkPackage, subtitle: String, bytes: Long, shape: Shape, modifier: Modifier, onClick: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = shape, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            ApkIcon(g.newest, size = 40.dp)
            Spacer(Modifier.size(16.dp))
            Column(Modifier.weight(1f)) {
                Text(g.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
private fun UnknownRow(f: ApkInfo, primary: String, shape: Shape, modifier: Modifier, onClick: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = shape, modifier = modifier.fillMaxWidth()) {
        Row(Modifier.clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTile(Icons.Rounded.Android, Accent.Slate.tone(), size = 40.dp)
            Spacer(Modifier.size(16.dp))
            Column(Modifier.weight(1f)) {
                Text(f.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                Text(
                    "${Format.size(f.size)} · ${f.folderLabel(primary)}",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
