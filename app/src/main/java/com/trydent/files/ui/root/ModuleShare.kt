package com.trydent.files.ui.root

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.root.LsposedModule
import com.trydent.files.core.root.ModuleSources
import com.trydent.files.core.root.RootModule
import com.trydent.files.core.root.SourceLink
import com.trydent.files.core.util.FileOpener
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.RootFileSystem
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.browser.copyText
import com.trydent.files.ui.browser.shareItems
import com.trydent.files.ui.components.AppBottomSheet
import com.trydent.files.ui.components.FolderPickerDialog
import com.trydent.files.ui.components.IconTile
import com.trydent.files.ui.components.TipIconButton
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import kotlinx.coroutines.launch

/** A file to share: where it is and a line saying where it was found. */
private data class Found(val item: FileItem, val note: String)

/** The file and git link of a root module, for sharing it and finding its source. */
@Composable
internal fun RootModuleShareSection(m: RootModule) {
    val c = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val projects by c.moduleSources.projects.collectAsStateWithLifecycle()
    val zips by c.moduleZips.state.collectAsStateWithLifecycle()
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { c.moduleZips.ensureScanned(); c.moduleSources.ensureScanned(scope) }

    val project = remember(projects, m.id) { c.moduleSources.projectForModule(m.id) }
    val installedCode = m.versionCode?.toLongOrNull()
    val found: Found? = project?.zips?.firstOrNull()?.let { f ->
        Found(FileItem(FsLocation(RootFileSystem.ID, f.path), false, f.size, f.modified), "In project ${project.name}")
    } ?: zips.groupOf(m.id)?.let { g ->
        val z = g.files.firstOrNull { it.versionCode == installedCode } ?: g.newest
        val others = g.files.size - 1
        val what = if (z.versionCode == installedCode) "Installed version" else z.versionShort
        Found(z.toItem(), what + if (others > 0) " · ${others} more on this phone" else "")
    }
    val looking = found == null && (!zips.scanned || projects.scanning)

    ShareSection {
        FileBlock("Module zip", Icons.Rounded.Inventory2, found, looking, missing = "No zip of this module on the phone")
        LinkBlock(
            key = ModuleSources.userKey(m),
            name = m.name,
            offline = remember(m, projects, settings.sourceLinks) { c.moduleSources.linkFor(m) },
            online = { c.moduleSources.resolveOnline(m) },
        )
    }
}

/** The APK and git link of an LSPosed module. */
@Composable
internal fun LsposedShareSection(m: LsposedModule) {
    val c = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val projects by c.moduleSources.projects.collectAsStateWithLifecycle()
    val apks by c.apks.state.collectAsStateWithLifecycle()
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { c.apks.ensureScanned(); c.moduleSources.ensureScanned(scope) }

    val project = remember(projects, m.pkg) { c.moduleSources.projectForPackage(m.pkg) }
    val found: Found? = project?.apks?.firstOrNull()?.let { f ->
        Found(FileItem(FsLocation(RootFileSystem.ID, f.path), false, f.size, f.modified), "In project ${project.name}")
    } ?: apks.packageOf(m.pkg)?.let { p ->
        val a = p.files.firstOrNull { it.versionName == m.versionName } ?: p.newest
        val others = p.files.size - 1
        Found(a.toItem(), (if (a.versionName == m.versionName) "Installed version" else a.versionShort) +
            if (others > 0) " · $others more on this phone" else "")
    } ?: m.apkPath?.takeIf { m.installed }?.let { path ->
        Found(FileItem(FsLocation(RootFileSystem.ID, path), false, 0, 0), "The installed app (no APK file found on the phone)")
    }
    val looking = found == null && (!apks.scanned || projects.scanning)

    ShareSection {
        FileBlock("APK", Icons.Rounded.Inventory2, found, looking, missing = "No APK of this module on the phone")
        LinkBlock(
            key = ModuleSources.userKey(m),
            name = m.label,
            offline = remember(m, projects, settings.sourceLinks) { c.moduleSources.linkFor(m) },
            online = { c.moduleSources.resolveOnline(m) },
        )
    }
}

@Composable
private fun ShareSection(content: @Composable () -> Unit) {
    Spacer(Modifier.height(16.dp))
    Text("Source", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.height(4.dp))
    content()
    Spacer(Modifier.height(8.dp))
    HorizontalDivider()
}

@Composable
private fun BlockHeader(icon: ImageVector, title: String, body: String, note: String?, mono: Boolean) {
    Row(verticalAlignment = Alignment.Top) {
        IconTile(icon, Accent.Blue.tone(), size = 36.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SelectionContainer {
                Text(body, style = MaterialTheme.typography.bodyMedium, fontFamily = if (mono) FontFamily.Monospace else null)
            }
            note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun FileBlock(title: String, icon: ImageVector, found: Found?, looking: Boolean, missing: String) {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Column(Modifier.padding(vertical = 8.dp)) {
        if (found == null) {
            BlockHeader(icon, title, if (looking) "Looking…" else missing, if (looking) null else projectHint(), mono = false)
            return@Column
        }
        val item = found.item
        BlockHeader(
            icon, title, item.location.path,
            listOfNotNull(found.note, item.size.takeIf { it > 0 }?.let(Format::size)).joinToString(" · "),
            mono = true,
        )
        Spacer(Modifier.height(8.dp))
        ButtonRow {
            item { FilledTonalButton(onClick = { scope.launch { shareItems(context, c, listOf(item)) } }) { BtnContent(Icons.Rounded.Share, "Share") } }
            item { OutlinedButton(onClick = { nav.reveal(item.location) }) { BtnContent(Icons.Rounded.FolderOpen, "Show in folder") } }
            item {
                OutlinedButton(onClick = { copyText(context, "Path", item.location.path); c.ops.done("Path copied") }) {
                    BtnContent(Icons.Rounded.ContentCopy, "Copy path")
                }
            }
        }
    }
}

@Composable
private fun projectHint(): String? {
    val c = LocalAppContainer.current
    val s by c.settings.settings.collectAsStateWithLifecycle()
    return if (s.projectFolders.isEmpty()) "Your own modules? Add their project folders (top bar › Project folders)" else null
}

@Composable
private fun LinkBlock(key: String, name: String, offline: SourceLink?, online: suspend () -> SourceLink?) {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    var link by remember(offline) { mutableStateOf(offline) }
    var looking by remember(offline) { mutableStateOf(offline == null) }
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(offline) {
        if (offline == null) { link = online(); looking = false }
    }
    Column(Modifier.padding(vertical = 8.dp)) {
        val l = link
        BlockHeader(
            Icons.Rounded.Code, "Tracking",
            when { l != null -> l.short; looking -> "Looking online…"; else -> "No link found" },
            l?.origin?.label,
            mono = l != null,
        )
        Spacer(Modifier.height(8.dp))
        ButtonRow {
            if (l != null) {
                item {
                    FilledTonalButton(onClick = {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(l.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            .onFailure { c.ops.message("No app can open this link") }
                    }) { BtnContent(Icons.AutoMirrored.Rounded.OpenInNew, "Open") }
                }
                item { OutlinedButton(onClick = { FileOpener.shareText(context, l.url) }) { BtnContent(Icons.Rounded.Share, "Share link") } }
                item {
                    OutlinedButton(onClick = { copyText(context, "Link", l.url); c.ops.done("Link copied") }) {
                        BtnContent(Icons.Rounded.ContentCopy, "Copy")
                    }
                }
            }
            if (!looking) item {
                OutlinedButton(onClick = { editing = true }) {
                    BtnContent(if (l == null) Icons.Rounded.Add else Icons.Rounded.Edit, if (l == null) "Add link" else "Edit")
                }
            }
        }
    }
    if (editing) SourceLinkDialog(
        name = name,
        current = link?.takeIf { it.origin == com.trydent.files.core.root.LinkOrigin.User }?.url ?: link?.url.orEmpty(),
        isUserSet = link?.origin == com.trydent.files.core.root.LinkOrigin.User,
        onDismiss = { editing = false },
        onSave = { c.settings.setSourceLink(key, it); editing = false },
    )
}

@Composable
private fun ButtonRow(content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(start = 50.dp), content = content)
}

@Composable
private fun BtnContent(icon: ImageVector, label: String) {
    Icon(icon, null, Modifier.padding(end = 8.dp)); Text(label)
}

@Composable
private fun SourceLinkDialog(name: String, current: String, isUserSet: Boolean, onDismiss: () -> Unit, onSave: (String?) -> Unit) {
    var text by remember { mutableStateOf(current) }
    val valid = text.isBlank() || ModuleSources.isWebLink(text.trim())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Source link") },
        text = {
            Column {
                Text("Where $name's code lives, e.g. its GitHub repository.", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    label = { Text("Link") },
                    placeholder = { Text("https://github.com/owner/repo") },
                    isError = !valid,
                    supportingText = { if (!valid) Text("Starts with https://") else if (isUserSet) Text("Clear it to find the link by itself again") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(text.trim().ifEmpty { null }) }, enabled = valid) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** The folders searched for the user's own module projects (git checkouts). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProjectFoldersSheet(onDismiss: () -> Unit) {
    val c = LocalAppContainer.current
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    val projects by c.moduleSources.projects.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var picking by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { c.moduleSources.ensureScanned(scope) }
    AppBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 24.dp).padding(bottom = 16.dp)) {
            Text("Project folders", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(6.dp))
            Text(
                "Folders holding your own modules' git checkouts. Each module's sheet then shows the zip or APK " +
                    "it builds and the repository it's pushed to. Read as root.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            settings.projectFolders.forEach { f ->
                Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                    Row(Modifier.padding(start = 16.dp, top = 6.dp, bottom = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Folder, null)
                        Spacer(Modifier.width(14.dp))
                        Text(f, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        TipIconButton(Icons.Rounded.Close, "Remove", onClick = { c.settings.setProjectFolders(settings.projectFolders - f) })
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            FilledTonalButton(onClick = { picking = true }) { BtnContent(Icons.Rounded.Add, "Add folder") }
            if (settings.projectFolders.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                val list = projects.projects
                Text(
                    when {
                        projects.scanning -> "Looking for projects…"
                        list.isEmpty() -> "No git checkouts found in these folders"
                        else -> "${list.size} projects: " + list.joinToString(", ") { it.name }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (picking) FolderPickerDialog(
        initial = emptyList(),
        single = true,
        start = FsLocation(RootFileSystem.ID, "/data/local"),
        onDismiss = { picking = false },
        onDone = { picked ->
            picking = false
            c.settings.setProjectFolders(settings.projectFolders + picked.map { it.path })
        },
    )
}
