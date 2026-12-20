package com.trydent.files.ui.modzip

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import com.trydent.files.ui.components.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.ui.components.TipIconButton
import com.trydent.files.core.modzip.ModuleRelation
import com.trydent.files.core.modzip.ModuleZip
import com.trydent.files.core.modzip.ModuleZipGroup
import com.trydent.files.core.open.AppTarget
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.browser.openItem
import com.trydent.files.ui.cleanup.folderLabel
import com.trydent.files.ui.components.EmptyState
import com.trydent.files.ui.components.Pill
import com.trydent.files.ui.components.SectionHeader
import com.trydent.files.ui.components.segmentShape
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import kotlinx.coroutines.launch

/** Every zip of one root module on the device, with a one-tap way to remove the older ones. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ModuleZipVersionsScreen(location: FsLocation) {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    ModuleZipScanEffects()
    val state by c.moduleZips.state.collectAsStateWithLifecycle()
    val progress by c.moduleZips.progress.collectAsStateWithLifecycle()
    val installer = rememberModuleInstaller()

    val file = state.zipAt(location.path)
    val group: ModuleZipGroup? = state.groupOf(file?.id)
    val files = group?.files ?: listOfNotNull(file)
    val older = group?.reclaimable.orEmpty()

    var selected by remember { mutableStateOf(setOf<String>()) }
    var confirm by remember { mutableStateOf<Pair<List<ModuleZip>, String?>?>(null) }
    LaunchedEffect(files) { selected = selected.filterTo(HashSet()) { p -> files.any { it.path == p } } }
    val chosen = files.filter { it.path in selected }
    val primary = c.storage.primaryPath

    fun keepNote(g: ModuleZipGroup): String {
        val keep = g.newest
        val extra = g.extraCopiesOfNewest().size
        return buildString {
            append("Keeps ${keep.versionShort} (the newest")
            if (extra > 0) append(", of ${extra + 1} copies the most recently saved")
            append(") in “${keep.location.folderLabel(primary)}”.")
        }
    }
    var installAsk by remember { mutableStateOf<ModuleZip?>(null) }
    val install: ((ModuleZip) -> Unit)? = installer?.let { { z -> installAsk = z } }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            Column {
                LargeTopAppBar(
                    title = { Text("Module versions") },
                    navigationIcon = { TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = { nav.back() }) },
                    actions = {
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
        bottomBar = {
            if (file != null && (older.isNotEmpty() || chosen.isNotEmpty())) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = MaterialTheme.shapes.extraLarge,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (group != null && older.isNotEmpty()) {
                            Text(
                                "${keepNote(group)} Frees ${Format.size(group.reclaimableBytes)}.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Button(
                                onClick = {
                                    selected = older.map { it.path }.toSet()
                                    confirm = older to keepNote(group)
                                },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Rounded.DeleteSweep, null, Modifier.size(18.dp))
                                Spacer(Modifier.size(8.dp))
                                Text("Delete older versions (${older.size})")
                            }
                        }
                        if (chosen.isNotEmpty()) {
                            OutlinedButton(
                                onClick = { confirm = chosen to null },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            ) {
                                Icon(Icons.Rounded.Delete, null, Modifier.size(18.dp))
                                Spacer(Modifier.size(8.dp))
                                Text("Delete selected (${chosen.size} · ${Format.size(chosen.sumOf { it.size })})")
                            }
                        }
                    }
                }
            }
        },
    ) { pad ->
        when {
            !state.scanned -> Box(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding()), Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    LoadingIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text("Reading module zips…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            file == null -> EmptyState(
                Icons.Rounded.Extension, "Module zip not found",
                "This file is gone, or it isn't a Magisk, KernelSU or APatch module.",
                Modifier.padding(top = pad.calculateTopPadding()),
                tone = Accent.Purple.tone(),
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().widthIn(max = 960.dp),
                contentPadding = PaddingValues(
                    start = 16.dp, end = 16.dp, top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 24.dp,
                ),
            ) {
                item(key = "header") { Header(file, group) }
                if (group != null && files.size > 1) {
                    item(key = "newest-h") { SectionHeader("Newest on this device") }
                    item(key = "newest") {
                        NewestCard(group, thisPath = file.path, installer = installer,
                            onInstall = { install?.invoke(group.newest) },
                            onShow = { group.newest.folder?.let(nav::browse) })
                    }
                }
                if (file.isUnknown) {
                    item(key = "unknown") {
                        Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                            Text(
                                "Couldn't read this module's details${file.parseError?.let { ": $it" } ?: ""}.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                }
                item(key = "all-h") {
                    SectionHeader(if (files.size == 1) "This zip" else "All versions on this device (${files.size})", action = {
                        if (files.size > 1) {
                            TextButton(onClick = { selected = if (chosen.size == files.size) emptySet() else files.map { it.path }.toSet() }) {
                                Text(if (chosen.size == files.size) "Clear" else "Select all")
                            }
                        }
                    })
                }
                itemsIndexed(files, key = { _, f -> f.path }) { i, f ->
                    VersionRow(
                        f, group, thisPath = file.path, primary = primary,
                        checked = f.path in selected,
                        onChecked = { on -> selected = if (on) selected + f.path else selected - f.path },
                        shape = segmentShape(i, files.size),
                        installer = installer,
                        onInstall = { install?.invoke(f) },
                        onOpenWith = { scope.launch { openItem(context, c, f.toItem(), chooser = true) } },
                        onShow = { f.folder?.let(nav::browse) },
                        onDelete = { confirm = listOf(f) to null },
                        modifier = Modifier.padding(bottom = if (i == files.lastIndex) 0.dp else 3.dp),
                    )
                }
            }
        }
    }

    val asking = installAsk
    if (asking != null && installer != null) {
        AlertDialog(
            onDismissRequest = { installAsk = null },
            icon = { Icon(Icons.Rounded.InstallMobile, null) },
            title = { Text("Install ${asking.title} ${asking.versionShort}?") },
            text = {
                Text(
                    "Opens “${asking.name}” in ${installer.label}, which installs the module. " +
                        "It takes effect after a restart.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    installAsk = null
                    scope.launch { installModuleZip(context, c, asking, installer) }
                }) { Text("Install") }
            },
            dismissButton = { TextButton(onClick = { installAsk = null }) { Text("Cancel") } },
        )
    }

    confirm?.let { (list, note) ->
        DeleteModuleZipsDialog(
            list, note,
            onDismiss = { confirm = null },
            onConfirm = { confirm = null; c.ops.delete(list.map { it.toItem() }) },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Header(file: ModuleZip, group: ModuleZipGroup?) {
    val c = LocalAppContainer.current
    val busy by c.rootAccess.busy.collectAsStateWithLifecycle()
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ModuleZipIcon(file.id, size = 56.dp)
                Spacer(Modifier.size(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(file.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        file.id ?: file.name,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                        maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            if (!file.isUnknown) Text(file.versionLong, style = MaterialTheme.typography.titleMedium)
            Text(
                listOfNotNull(Format.size(file.size), file.author?.let { "by $it" }).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
            )
            file.description?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
            if (file.features.isNotEmpty()) {
                FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    file.features.sortedBy { it.ordinal }.forEach { Pill(it.label, Accent.Slate.tone()) }
                }
            }
            if (group != null) {
                Spacer(Modifier.height(12.dp))
                val inst = group.installed
                val rel = group.relationOf(file)
                val installedLine = inst?.let { i ->
                    buildString {
                        append("Installed: ${i.versionWithCode}")
                        if (!i.enabled) append(", turned off")
                        append(". ")
                    }
                }.orEmpty()
                val pending = when {
                    inst?.removePending == true -> " It's removed at the next restart."
                    inst?.updatePending == true -> " An update is waiting for a restart."
                    else -> ""
                }
                val (text, accent) = when (rel) {
                    ModuleRelation.Unknown -> "Allow root access to compare with the installed module." to Accent.Slate
                    ModuleRelation.NotInstalled -> "Not installed on this device." to Accent.Slate
                    ModuleRelation.Newer -> "${installedLine}This zip is newer.$pending" to Accent.Green
                    ModuleRelation.Same -> "${installedLine}This zip is the same version.$pending" to Accent.Blue
                    ModuleRelation.Older -> "${installedLine}This zip is older.$pending" to Accent.Amber
                }
                Surface(color = accent.tone().container, shape = MaterialTheme.shapes.medium) {
                    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text, style = MaterialTheme.typography.bodyMedium, color = accent.tone().content,
                            modifier = Modifier.weight(1f).padding(vertical = 6.dp),
                        )
                        if (rel == ModuleRelation.Unknown) {
                            TextButton(onClick = { c.rootAccess.grant() }, enabled = !busy) { Text("Allow") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NewestCard(group: ModuleZipGroup, thisPath: String, installer: AppTarget?, onInstall: () -> Unit, onShow: () -> Unit) {
    val n = group.newest
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.clickable(onClick = onShow).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            ModuleZipIcon(n.id, size = 40.dp)
            Spacer(Modifier.size(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    n.versionWithCode,
                    style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOf(if (n.path == thisPath) "This zip" else n.name, Format.size(n.size)).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                )
            }
            Spacer(Modifier.size(12.dp))
            if (installer != null) FilledTonalButton(onClick = onInstall) { Text("Install") }
            else FilledTonalButton(onClick = onShow) { Text("Show") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VersionRow(
    f: ModuleZip,
    group: ModuleZipGroup?,
    thisPath: String,
    primary: String,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
    shape: Shape,
    installer: AppTarget?,
    onInstall: () -> Unit,
    onOpenWith: () -> Unit,
    onShow: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menu by remember { mutableStateOf(false) }
    Box(modifier) {
        Surface(
            color = if (checked) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
            shape = shape,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                Modifier.clickable { menu = true }.padding(start = 4.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = checked, onCheckedChange = onChecked)
                Column(Modifier.weight(1f)) {
                    Text(
                        if (f.isUnknown) f.name else f.versionWithCode,
                        style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                    )
                    val badges = buildList {
                        if (group != null && f === group.newest) add("Newest" to Accent.Green)
                        if (group?.installed?.versionCode == f.versionCode && !f.isUnknown) add("Installed version" to Accent.Blue)
                        if (f.path == thisPath) add("This zip" to Accent.Purple)
                    }
                    if (badges.isNotEmpty()) {
                        FlowRow(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            badges.forEach { (t, a) -> Pill(t, a.tone()) }
                        }
                    }
                    Text(
                        "${Format.size(f.size)} · ${Format.date(f.lastModified)}",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "${f.name} · ${f.location.folderLabel(primary)}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                    )
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (installer != null) {
                DropdownMenuItem(
                    text = { Text("Install with ${installer.label}") },
                    leadingIcon = { Icon(Icons.Rounded.InstallMobile, null) },
                    onClick = { menu = false; onInstall() },
                )
            }
            DropdownMenuItem(
                text = { Text("Open with") },
                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.OpenInNew, null) },
                onClick = { menu = false; onOpenWith() },
            )
            DropdownMenuItem(
                text = { Text("Show in folder") },
                leadingIcon = { Icon(Icons.Rounded.FolderOpen, null) },
                onClick = { menu = false; onShow() },
            )
            DropdownMenuItem(
                text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) },
                onClick = { menu = false; onDelete() },
            )
        }
    }
}
