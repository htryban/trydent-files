package com.trydent.files.ui.browser

import com.trydent.files.ui.components.TipIconButton
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.FileCopy
import com.trydent.files.ui.components.FolderPickerDialog
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.trydent.files.AppContainer
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.util.FileOpener
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.ui.LocalNavigator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun stemOf(item: FileItem) = if (item.isDirectory) item.name else item.name.substringBeforeLast('.').ifEmpty { item.name }

/** The default zip name: the item's stem for one item, else [groupName] (the folder or category). */
private fun zipName(items: List<FileItem>, groupName: String): String =
    (if (items.size == 1) stemOf(items[0]) else groupName.ifBlank { "Archive" }) + ".zip"

/**
 * The ⋮ menu of a multi-selection: select all, compress, share as one zip, and (for one item) rename and properties.
 * [destination] is where a zip goes; without it, the items' common folder, or Downloads when they're from several.
 */
@Composable
fun SelectionMenu(
    selected: () -> List<FileItem>,
    actions: FileActionsState,
    groupName: String,
    destination: FsLocation?,
    downloads: FsLocation?,
    /** The folder these items are listed in, if they are all from one (so "Show in folder" is only offered elsewhere). */
    shownFolder: FsLocation?,
    onSelectAll: () -> Unit,
    onClear: () -> Unit,
    /** Opens the action sheet of the one selected item (for lists where a row has no ⋮ of its own). */
    onActions: ((FileItem) -> Unit)? = null,
) {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var compressing by remember { mutableStateOf<List<FileItem>?>(null) }
    // Move to / Copy to: the items waiting for a folder (and whether they move).
    var sending by remember { mutableStateOf<Pair<List<FileItem>, Boolean>?>(null) }
    val items = selected()
    val one = items.singleOrNull()
    // One folder holds them all, and it isn't the one on screen: the items can be shown there.
    val parent = items.map { it.location.parent }.distinct().singleOrNull()?.takeIf { items.isNotEmpty() && it != shownFolder }

    Box {
        TipIconButton(Icons.Rounded.MoreVert, "More", onClick = { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Select all") },
                leadingIcon = { Icon(Icons.Rounded.SelectAll, null) },
                onClick = { open = false; onSelectAll() },
            )
            DropdownMenuItem(
                text = { Text("Move to…") },
                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.DriveFileMove, null) },
                onClick = { open = false; sending = selected() to true },
            )
            DropdownMenuItem(
                text = { Text("Copy to…") },
                leadingIcon = { Icon(Icons.Rounded.FileCopy, null) },
                onClick = { open = false; sending = selected() to false },
            )
            DropdownMenuItem(
                text = { Text("Compress to zip") },
                leadingIcon = { Icon(Icons.Rounded.FolderZip, null) },
                onClick = { open = false; compressing = selected() },
            )
            DropdownMenuItem(
                text = { Text("Share as zip") },
                leadingIcon = { Icon(Icons.Rounded.Share, null) },
                onClick = {
                    open = false
                    val list = selected(); onClear()
                    scope.launch { shareAsZip(context, c, list, zipName(list, groupName)) }
                },
            )
            DropdownMenuItem(
                text = { Text(if (one != null) "Copy name" else "Copy names") },
                leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) },
                onClick = {
                    open = false
                    val list = selected()
                    copyText(context, "name", list.joinToString("\n") { it.name })
                    c.ops.done(if (list.size == 1) "Copied name" else "Copied names")
                },
            )
            DropdownMenuItem(
                text = { Text(if (one != null) "Copy path" else "Copy paths") },
                leadingIcon = { Icon(Icons.Rounded.Link, null) },
                onClick = {
                    open = false
                    val list = selected()
                    copyText(context, "path", list.joinToString("\n") { pathText(c.fileSystems.find(it.location.fsId), it.location) })
                    c.ops.done(if (list.size == 1) "Copied path" else "Copied paths")
                },
            )
            if (parent != null) DropdownMenuItem(
                text = { Text("Show in folder") },
                leadingIcon = { Icon(Icons.Rounded.FolderOpen, null) },
                onClick = {
                    open = false
                    val list = selected(); onClear()
                    // Scrolls to the first and flashes them all.
                    list.firstOrNull()?.let { nav.reveal(it.location, also = list.drop(1).map { i -> i.location }) }
                },
            )
            if (one != null && onActions != null) DropdownMenuItem(
                text = { Text("All actions…") },
                leadingIcon = { Icon(Icons.Rounded.MoreVert, null) },
                onClick = { open = false; onActions(one); onClear() },
            )
            if (one != null) {
                DropdownMenuItem(
                    text = { Text("Rename") },
                    leadingIcon = { Icon(Icons.Rounded.DriveFileRenameOutline, null) },
                    onClick = { open = false; actions.rename = one; onClear() },
                )
                DropdownMenuItem(
                    text = { Text("Properties") },
                    leadingIcon = { Icon(Icons.Rounded.Info, null) },
                    onClick = { open = false; actions.properties = one; onClear() },
                )
            }
        }
    }

    // The same transfer a paste starts (conflicts, progress, undo), without going through the clipboard.
    sending?.let { (list, move) ->
        FolderPickerDialog(
            initial = emptyList(),
            single = true,
            onDismiss = { sending = null },
            onDone = { picks ->
                sending = null
                val to = picks.singleOrNull() ?: return@FolderPickerDialog
                c.ops.transfer(list, to, move)
                onClear()
            },
        )
    }

    compressing?.let { list ->
        val parents = list.mapNotNull { it.location.parent }.distinct()
        val common = parents.singleOrNull()?.takeIf { parents.size == 1 && list.all { i -> i.location.parent != null } }
        val target = destination ?: common ?: downloads
        NameDialog(
            title = "Compress to zip",
            initial = zipName(list, groupName),
            selectStem = true,
            confirm = "Compress",
            onDismiss = { compressing = null },
        ) { name ->
            compressing = null
            if (target == null) { c.ops.message("No folder to put the zip in"); return@NameDialog }
            c.ops.compress(list, target, if (name.endsWith(".zip", ignoreCase = true)) name else "$name.zip")
            if (destination == null && common == null) c.ops.message("The items are in different folders, so the zip goes in Download")
            onClear()
        }
    }
}

/** Zips all of [items] into one file in the cache, under the progress card, then opens the share sheet. */
suspend fun shareAsZip(context: Context, c: AppContainer, items: List<FileItem>, name: String) {
    if (items.isEmpty()) return
    val title = if (items.size == 1) "Zipping “${items[0].name}”" else "Zipping ${items.size} items"
    c.ops.fetch(title, 0, cancelled = "Sharing cancelled", failed = "Couldn't share") { progress ->
        c.ops.setProgressTotal(com.trydent.files.core.util.Zipper.measure(c.fileSystems, items))
        val uri = FileOpener.zipManyForSharing(context, c.fileSystems, items, name, progress)
        withContext(Dispatchers.Main) { FileOpener.share(context, listOf(uri), "application/zip") }
    }
}
