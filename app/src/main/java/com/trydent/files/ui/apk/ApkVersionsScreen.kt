package com.trydent.files.ui.apk

import androidx.compose.foundation.ExperimentalFoundationApi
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Refresh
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.ui.components.TipIconButton
import com.trydent.files.core.apk.ApkInfo
import com.trydent.files.core.apk.ApkPackage
import com.trydent.files.core.apk.ApkRelation
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FileKind
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.browser.openItem
import com.trydent.files.ui.components.EmptyState
import com.trydent.files.ui.components.Pill
import com.trydent.files.ui.components.SectionHeader
import com.trydent.files.ui.components.segmentShape
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import kotlinx.coroutines.launch

/** Every APK file of one app on the device, with a one-tap way to remove the older ones. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
fun ApkVersionsScreen(location: FsLocation) {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    ApkScanEffects()
    val state by c.apks.state.collectAsStateWithLifecycle()
    val progress by c.apks.progress.collectAsStateWithLifecycle()

    val file = state.infoAt(location.path)
    val pkg: ApkPackage? = state.packageOf(file?.packageName)
    val files = pkg?.files ?: listOfNotNull(file)
    val older = pkg?.reclaimable.orEmpty()

    var selected by remember { mutableStateOf(setOf<String>()) }
    var confirm by remember { mutableStateOf<Pair<List<ApkInfo>, String?>?>(null) }
    // Files that are gone (just deleted) leave the selection.
    LaunchedEffect(files) { selected = selected.filterTo(HashSet()) { p -> files.any { it.path == p } } }
    val chosen = files.filter { it.path in selected }
    val primary = c.storage.primaryPath

    fun keepNote(p: ApkPackage): String {
        val keep = p.newest
        val extra = p.extraCopiesOfNewest().size
        return buildString {
            append("Keeps ${keep.versionShort} (the newest")
            if (extra > 0) append(", of ${extra + 1} copies the most recently saved")
            append(") in “${keep.folderLabel(primary)}”.")
        }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            Column {
                LargeTopAppBar(
                    title = { Text("APK versions") },
                    navigationIcon = { TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = { nav.back() }) },
                    actions = { TipIconButton(Icons.Rounded.Refresh, "Scan again", onClick = { c.apks.refresh(force = true) }) },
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
                        if (pkg != null && older.isNotEmpty()) {
                            Text(
                                "${keepNote(pkg)} Frees ${Format.size(pkg.reclaimableBytes)}.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Button(
                                onClick = {
                                    selected = older.map { it.path }.toSet()
                                    confirm = older to keepNote(pkg)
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
                    Text("Reading APK files…", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            file == null -> EmptyState(
                Icons.Rounded.Android, "APK not found",
                "This file is gone, or it isn't an APK file.",
                Modifier.padding(top = pad.calculateTopPadding()),
                tone = FileKind.Apk.tone(),
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize().widthIn(max = 960.dp),
                contentPadding = PaddingValues(
                    start = 16.dp, end = 16.dp, top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 24.dp,
                ),
            ) {
                item(key = "header") { Header(file, pkg) }
                if (pkg != null && files.size > 1) {
                    item(key = "newest-h") { SectionHeader("Newest on this device") }
                    item(key = "newest") {
                        NewestCard(pkg, thisPath = file.path) { scope.launch { openItem(context, c, pkg.newest.toItem()) } }
                    }
                }
                if (file.isUnknown) {
                    item(key = "unknown") {
                        Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                            Text(
                                "Couldn't read this file as an APK${file.parseError?.let { ": $it" } ?: ""}. It may be damaged or not an APK at all.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                }
                item(key = "all-h") {
                    SectionHeader(if (files.size == 1) "This file" else "All versions on this device (${files.size})", action = {
                        if (files.size > 1) {
                            TextButton(onClick = { selected = if (chosen.size == files.size) emptySet() else files.map { it.path }.toSet() }) {
                                Text(if (chosen.size == files.size) "Clear" else "Select all")
                            }
                        }
                    })
                }
                itemsIndexed(files, key = { _, f -> f.path }) { i, f ->
                    VersionRow(
                        f, pkg, thisPath = file.path, primary = primary,
                        checked = f.path in selected,
                        onChecked = { on -> selected = if (on) selected + f.path else selected - f.path },
                        shape = segmentShape(i, files.size),
                        onOpen = { scope.launch { openItem(context, c, f.toItem()) } },
                        onShow = { f.folder?.let(nav::browse) },
                        onDelete = { confirm = listOf(f) to null },
                        modifier = Modifier.padding(bottom = if (i == files.lastIndex) 0.dp else 3.dp),
                    )
                }
            }
        }
    }

    confirm?.let { (list, note) ->
        DeleteApksDialog(
            list, note,
            onDismiss = { confirm = null },
            onConfirm = { confirm = null; c.ops.delete(list.map { it.toItem() }) },
        )
    }
}

@Composable
private fun Header(file: ApkInfo, pkg: ApkPackage?) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ApkIcon(file, size = 56.dp)
                Spacer(Modifier.size(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(file.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        file.packageName ?: "Unknown package",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                        maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            if (!file.isUnknown) Text(file.versionLong, style = MaterialTheme.typography.titleMedium)
            Text(
                listOfNotNull(
                    Format.size(file.size),
                    file.extension.uppercase().takeIf { file.isBundle }?.let { "$it bundle" },
                    file.minSdk.takeIf { it > 0 }?.let { "Android $it+" },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (pkg != null) {
                Spacer(Modifier.height(12.dp))
                val rel = pkg.relationOf(file)
                val inst = pkg.installed
                val (text, tone) = when (rel) {
                    ApkRelation.NotInstalled -> "Not installed on this device" to Accent.Slate
                    ApkRelation.Newer -> "Installed: ${inst!!.versionShort} (code ${inst.versionCode}). This file is newer." to Accent.Green
                    ApkRelation.Same -> "Installed: ${inst!!.versionShort} (code ${inst.versionCode}). This file is the same version." to Accent.Blue
                    ApkRelation.Older -> "Installed: ${inst!!.versionShort} (code ${inst.versionCode}). This file is older." to Accent.Amber
                }
                Surface(color = tone.tone().container, shape = MaterialTheme.shapes.medium) {
                    Text(
                        text, style = MaterialTheme.typography.bodyMedium, color = tone.tone().content,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun NewestCard(pkg: ApkPackage, thisPath: String, onOpen: () -> Unit) {
    val n = pkg.newest
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.clickable(onClick = onOpen).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            ApkIcon(n, size = 40.dp)
            Spacer(Modifier.size(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "${n.versionShort} (code ${n.versionCode})",
                    style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOf(if (n.path == thisPath) "This file" else n.name, Format.size(n.size)).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                )
            }
            Spacer(Modifier.size(12.dp))
            FilledTonalButton(onClick = onOpen) { Text(if (n.isBundle) "Open" else "Install") }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VersionRow(
    f: ApkInfo,
    pkg: ApkPackage?,
    thisPath: String,
    primary: String,
    checked: Boolean,
    onChecked: (Boolean) -> Unit,
    shape: androidx.compose.ui.graphics.Shape,
    onOpen: () -> Unit,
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
                        if (f.isUnknown) f.name else "${f.versionShort} (code ${f.versionCode})",
                        style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                    )
                    val badges = buildList {
                        if (pkg != null && f === pkg.newest) add("Newest" to Accent.Green)
                        if (pkg?.installed?.versionCode == f.versionCode && !f.isUnknown) add("Installed version" to Accent.Blue)
                        if (f.path == thisPath) add("This file" to Accent.Purple)
                    }
                    if (badges.isNotEmpty()) {
                        FlowRow(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            badges.forEach { (t, a) -> Pill(t, a.tone()) }
                        }
                    }
                    Text(
                        "${Format.size(f.size)} · ${Format.date(f.lastModified)}${if (f.isBundle) " · ${f.extension.uppercase()}" else ""}",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        f.folderLabel(primary),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                    )
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(if (f.isBundle) "Open" else "Install") },
                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.OpenInNew, null) },
                onClick = { menu = false; onOpen() },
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
