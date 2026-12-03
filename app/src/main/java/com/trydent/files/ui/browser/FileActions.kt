package com.trydent.files.ui.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.FileCopy
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.trydent.files.AppContainer
import com.trydent.files.LocalAppContainer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.core.search.SearchExclusions
import com.trydent.files.core.util.FileOpener
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.Capability
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileSystem
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.Posix
import kotlinx.coroutines.launch

/** Which sheet or dialog is showing for the file actions. */
class FileActionsState {
    var sheet by mutableStateOf<FileItem?>(null)
    var properties by mutableStateOf<FileItem?>(null)
    var rename by mutableStateOf<FileItem?>(null)
    var delete by mutableStateOf<List<FileItem>?>(null)
    var chmod by mutableStateOf<FileItem?>(null)
}

@Composable
fun rememberFileActionsState() = remember { FileActionsState() }

suspend fun openItem(context: Context, c: AppContainer, item: FileItem, chooser: Boolean = false) {
    try {
        val fs = c.fileSystems[item.location]
        val uri = FileOpener.uriFor(context, fs, item)
        if (!FileOpener.open(context, uri, item.resolvedMime, chooser)) c.ops.message("No app can open “${item.name}”")
    } catch (e: Exception) {
        c.ops.message("Couldn't open “${item.name}”: ${e.message}")
    }
}

suspend fun shareItems(context: Context, c: AppContainer, items: List<FileItem>) {
    val files = items.filter { !it.isDirectory }
    if (files.isEmpty()) { c.ops.message("Folders can't be shared yet"); return }
    try {
        val uris = files.map { FileOpener.uriFor(context, c.fileSystems[it.location], it) }
        val mime = files.map { it.resolvedMime }.distinct().singleOrNull() ?: "*/*"
        FileOpener.share(context, uris, mime)
    } catch (e: Exception) {
        c.ops.message("Couldn't share: ${e.message}")
    }
}

/** Renders whichever action UI is active. [onChanged] runs after a change to the listing. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileActionsHost(state: FileActionsState, onChanged: () -> Unit) {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by c.settings.settings.collectAsStateWithLifecycle()

    state.sheet?.let { item ->
        val fs = c.fileSystems[item.location]
        ModalBottomSheet(
            onDismissRequest = { state.sheet = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(Modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
                Row(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FileThumb(item, fs, size = 52.dp)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
                        Text(item.subtitle(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp, horizontal = 24.dp))
                fun act(block: () -> Unit) { state.sheet = null; block() }
                if (!item.isDirectory) {
                    SheetAction(Icons.AutoMirrored.Rounded.OpenInNew, "Open with") {
                        act { scope.launch { openItem(context, c, item, chooser = true) } }
                    }
                    SheetAction(Icons.Rounded.Share, "Share") { act { scope.launch { shareItems(context, c, listOf(item)) } } }
                }
                SheetAction(Icons.Rounded.FileCopy, "Copy") { act { c.ops.copy(listOf(item)); c.ops.message("Pick a folder, then Paste") } }
                SheetAction(Icons.AutoMirrored.Rounded.DriveFileMove, "Move") {
                    act { c.ops.cut(listOf(item)); c.ops.message("Pick a folder, then Move here") }
                }
                SheetAction(Icons.Rounded.DriveFileRenameOutline, "Rename") { act { state.rename = item } }
                SheetAction(Icons.Rounded.Link, "Copy path") {
                    act {
                        context.getSystemService(ClipboardManager::class.java)
                            .setPrimaryClip(ClipData.newPlainText("path", item.path))
                    }
                }
                SearchExclusionAction(item, settings.searchExcluded) { block -> act(block) }
                if (Capability.Chmod in fs.capabilities) {
                    SheetAction(Icons.Rounded.AdminPanelSettings, "Permissions") { act { state.chmod = item } }
                }
                SheetAction(Icons.Rounded.Info, "Properties") { act { state.properties = item } }
                SheetAction(Icons.Rounded.Delete, "Delete", danger = true) { act { state.delete = listOf(item) } }
            }
        }
    }

    state.properties?.let { item ->
        PropertiesSheet(item, c.fileSystems[item.location], onDismiss = { state.properties = null }, onEditPermissions = {
            state.properties = null; state.chmod = item
        })
    }

    state.rename?.let { item ->
        NameDialog(
            title = "Rename",
            initial = item.name,
            selectStem = !item.isDirectory,
            confirm = "Rename",
            onDismiss = { state.rename = null },
        ) { name ->
            state.rename = null
            scope.launch {
                try {
                    c.fileSystems[item.location].rename(item.path, name)
                    onChanged()
                } catch (e: Exception) {
                    c.ops.message(e.message ?: "Couldn't rename")
                }
            }
        }
    }

    state.delete?.let { items ->
        AlertDialog(
            onDismissRequest = { state.delete = null },
            icon = { Icon(Icons.Rounded.Delete, null) },
            title = { Text(if (items.size == 1) "Delete “${items[0].name}”?" else "Delete ${items.size} items?") },
            text = {
                val root = items.any { it.location.fsId == "root" }
                Text(
                    "This can't be undone." + if (root) " These are being deleted as root: system files can break your device." else "",
                )
            },
            confirmButton = {
                TextButton(onClick = { state.delete = null; c.ops.delete(items) }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { state.delete = null }) { Text("Cancel") } },
        )
    }

    state.chmod?.let { item ->
        ChmodDialog(item, onDismiss = { state.chmod = null }) { mode ->
            state.chmod = null
            scope.launch {
                try {
                    c.fileSystems[item.location].chmod(item.path, mode)
                    c.ops.message("Permissions set to ${Posix.octal(mode)}")
                    onChanged()
                } catch (e: Exception) {
                    c.ops.message(e.message ?: "Couldn't change permissions")
                }
            }
        }
    }
}

/**
 * Exclude from search, or search again. Inside an excluded folder there's nothing to toggle:
 * the row says which folder keeps it out.
 */
@Composable
private fun SearchExclusionAction(item: FileItem, excluded: List<FsLocation>, act: (() -> Unit) -> Unit) {
    val c = LocalAppContainer.current
    val covering = SearchExclusions.coveringOf(excluded, item.location)
    when {
        covering == null -> SheetAction(Icons.Rounded.SearchOff, "Exclude from search") {
            act { c.settings.excludeFromSearch(listOf(item.location)); c.ops.message("“${item.name}” won't show up in search") }
        }
        SearchExclusions.same(covering, item.location) -> SheetAction(Icons.Rounded.Search, "Include in search") {
            act { c.settings.includeInSearch(covering); c.ops.message("“${item.name}” shows up in search again") }
        }
        else -> SheetAction(Icons.Rounded.SearchOff, "Excluded from search with “${covering.name}”", enabled = false) {}
    }
}

@Composable
private fun SheetAction(icon: ImageVector, label: String, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val color = when {
        danger -> MaterialTheme.colorScheme.error
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onSurface
    }
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (danger) color else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(20.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = color)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PropertiesSheet(item: FileItem, fs: FileSystem, onDismiss: () -> Unit, onEditPermissions: () -> Unit) {
    var folderSize by remember { mutableStateOf<String?>(null) }
    var details by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(item) {
        details = runCatching { fs.details(item.path) }.getOrDefault(emptyMap())
        if (item.isDirectory && !item.isSymlink) {
            folderSize = "Calculating…"
            var bytes = 0L; var files = 0; var dirs = 0
            suspend fun walk(path: String) {
                for (child in runCatching { fs.list(path) }.getOrDefault(emptyList())) {
                    if (child.isDirectory && !child.isSymlink) { dirs++; walk(child.path) } else { files++; bytes += child.size }
                    if ((files + dirs) % 200 == 0) folderSize = "${Format.size(bytes)} so far…"
                }
            }
            walk(item.path)
            folderSize = "${Format.size(bytes)} · $files files, $dirs folders"
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 24.dp).padding(bottom = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FileThumb(item, fs, size = 56.dp)
                Spacer(Modifier.width(16.dp))
                Text(item.name, style = MaterialTheme.typography.titleLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(16.dp))
            Prop("Location", "${fs.label} · ${item.location.parent?.path ?: "/"}")
            Prop("Type", if (item.isDirectory) "Folder" else item.resolvedMime)
            if (item.isDirectory) {
                item.childCount?.let { Prop("Contains", Format.items(it)) }
                folderSize?.let { Prop("Size", it) }
            } else {
                Prop("Size", "${Format.size(item.size)} (${"%,d".format(item.size)} bytes)")
            }
            Prop("Modified", Format.dateTime(item.lastModified))
            item.linkTarget?.let { Prop("Link to", it, mono = true) }
            item.mode?.let { m ->
                Prop("Permissions", "${Posix.modeString(m)}  (${Posix.octal(m)})", mono = true)
            }
            item.uid?.let { Prop("Owner", "${Posix.userName(it)} ($it)", mono = true) }
            item.gid?.let { Prop("Group", "${Posix.userName(it)} ($it)", mono = true) }
            details.forEach { (k, v) -> Prop(k, v, mono = true) }
            if (Capability.Chmod in fs.capabilities) {
                Spacer(Modifier.height(12.dp))
                FilledTonalButton(onClick = onEditPermissions) { Text("Edit permissions") }
            }
        }
    }
}

@Composable
private fun Prop(label: String, value: String, mono: Boolean = false) {
    Column(Modifier.padding(vertical = 8.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge, fontFamily = if (mono) FontFamily.Monospace else null)
    }
}

@Composable
fun NameDialog(
    title: String,
    initial: String,
    confirm: String,
    selectStem: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val stemEnd = if (selectStem) initial.lastIndexOf('.').takeIf { it > 0 } ?: initial.length else initial.length
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, stemEnd))) }
    val focus = remember { FocusRequester() }
    val name = value.text.trim()
    val valid = name.isNotEmpty() && '/' !in name && name != "." && name != ".."
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                singleLine = true,
                label = { Text("Name") },
                isError = name.isNotEmpty() && !valid,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        confirmButton = { TextButton(enabled = valid, onClick = { onConfirm(name) }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ChmodDialog(item: FileItem, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    var mode by remember { mutableIntStateOf((item.mode ?: 0) and 0xFFF) }
    val who = listOf("Owner" to 6, "Group" to 3, "Others" to 0)
    val what = listOf("Read" to 4, "Write" to 2, "Exec" to 1)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Permissions") },
        text = {
            Column {
                Text(item.name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Spacer(Modifier.width(64.dp))
                    what.forEach { (label, _) ->
                        Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(56.dp))
                    }
                }
                who.forEach { (label, shift) ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(64.dp))
                        what.forEach { (_, bit) ->
                            val mask = bit shl shift
                            Checkbox(
                                checked = mode and mask != 0,
                                onCheckedChange = { on -> mode = if (on) mode or mask else mode and mask.inv() },
                                modifier = Modifier.width(56.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "${Posix.octal(mode)}   ${Posix.modeString(mode).drop(1)}",
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(mode) }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

