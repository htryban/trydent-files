package com.trydent.files.ui.browser

import android.content.ClipData
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Extension
import com.trydent.files.ui.Route
import com.trydent.files.ui.modzip.rememberDeviceRooted
import com.trydent.files.ui.Navigator
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.core.text.TextFiles
import com.trydent.files.core.audio.AudioFiles
import com.trydent.files.core.video.VideoFiles
import com.trydent.files.core.open.BuiltIn
import com.trydent.files.core.open.DefaultApps
import com.trydent.files.core.open.OpenChoice
import com.trydent.files.core.net.NetFileSystem
import com.trydent.files.core.net.NetType
import com.trydent.files.ui.open.DefaultAppSheet
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.FolderZip
import com.trydent.files.core.vfs.FileKind
import com.trydent.files.ui.components.AppBottomSheet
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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DriveFileRenameOutline
import androidx.compose.material.icons.rounded.FileCopy
import androidx.compose.material.icons.rounded.FolderOpen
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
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
import com.trydent.files.core.util.Zipper
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.Capability
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileSystem
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.Posix
import com.trydent.files.ui.viewer.Pictures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The path as the user would type or paste it: the real path on this phone, an smb:// sftp:// ftp:// or
 * http(s) address for a network connection, else the path within the cloud account.
 */
fun pathText(fs: FileSystem?, location: FsLocation): String {
    val n = (fs as? NetFileSystem)?.connection ?: return location.path
    val path = location.path.let { if (it == "/") "" else it }
    return when (n.type) {
        NetType.WebDav ->
            com.trydent.files.core.net.webdav.DavUrl.format(n.https, n.host, n.port, n.basePath) + path
        NetType.Ftp -> {
            val scheme = if (n.tls == com.trydent.files.core.net.FtpTls.None) "ftp" else "ftps"
            val user = if (n.username.isNotBlank()) "${n.username}@" else ""
            val port = if (n.port != n.tls.port) ":${n.port}" else ""
            "$scheme://$user${n.host}$port$path"
        }
        else -> {
            val scheme = if (n.type == NetType.Smb) "smb" else "sftp"
            val user = if (n.type == NetType.Sftp && n.username.isNotBlank()) "${n.username}@" else ""
            val port = if (n.port != n.type.defaultPort) ":${n.port}" else ""
            val share = if (n.type == NetType.Smb && n.share != null) "/${n.share}" else ""
            "$scheme://$user${n.host}$port$share$path"
        }
    }
}

/** Puts [text] on the system clipboard. */
fun copyText(context: Context, label: String, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))
}

/** Which sheet or dialog is showing for the file actions. */
class FileActionsState {
    var sheet by mutableStateOf<FileItem?>(null)
    var properties by mutableStateOf<FileItem?>(null)
    var rename by mutableStateOf<FileItem?>(null)
    var delete by mutableStateOf<List<FileItem>?>(null)
    var chmod by mutableStateOf<FileItem?>(null)
    /** "Always open with": the file whose type gets a default app. */
    var alwaysOpen by mutableStateOf<FileItem?>(null)
}

@Composable
fun rememberFileActionsState() = remember { FileActionsState() }

/**
 * Opens a file. A default app the user set for its type wins (Settings › Opening files); then
 * pictures, PDFs and text open in the app's own viewers (when on), the rest in another app.
 * Pictures swipe through the other pictures among [siblings] (the list the file was tapped in).
 * [nav] is where PDFs and text open; without it, they go to another app. [chooser] always asks.
 */
suspend fun openItem(
    context: Context, c: AppContainer, item: FileItem, chooser: Boolean = false, siblings: List<FileItem>? = null,
    nav: Navigator? = null,
) {
    try {
        val fs = c.fileSystems[item.location]
        val settings = c.settings.settings.value
        val web = fs.opensOnWeb(item)
        var pick = if (chooser || web) null else settings.defaultApps[item.extension]
        if (pick?.pkg != null && !DefaultApps.installed(context, pick.pkg!!)) {
            c.ops.message("${pick.label ?: pick.pkg} isn't installed any more")
            pick = null
        }
        pick?.builtIn?.let { if (openBuiltIn(c, item, it, siblings, nav)) return }
        if (pick == null && !chooser && !web) {
            if (settings.builtInViewer && Pictures.viewable(item)) {
                c.viewer.open(siblings ?: listOf(item), item)
                return
            }
            if (settings.audioPlayer && AudioFiles.playable(item)) {
                c.audio.open(c.fileSystems, siblings ?: listOf(item), item)
                return
            }
            if (settings.videoPlayer && VideoFiles.playable(item)) {
                c.video.open(siblings ?: listOf(item), item)
                return
            }
            if (nav != null && settings.pdfViewer && item.kind == FileKind.Pdf) {
                nav.push(Route.PdfViewer(item.location))
                return
            }
            if (nav != null && settings.textEditor && (
                    TextFiles.isText(item) ||
                        // No known type (a script with no extension, a README): look inside, if it's here on the phone.
                        !fs.isRemote && TextFiles.worthSniffing(item) && runCatching { TextFiles.looksLikeText(fs, item.path) }.getOrDefault(false)
                    )
            ) {
                nav.push(Route.TextEditor(item.location))
                return
            }
        }
        val ask = chooser || pick?.ask == true
        val component = pick?.component
        if (web) {
            val link = fs.webLink(item.path)
            if (link == null || !FileOpener.openLink(context, link, chooser)) c.ops.message("No app can open “${item.name}”")
            return
        }
        if (fs.isRemote) {
            c.ops.fetch("Downloading “${item.name}”", item.size) { progress ->
                val uri = FileOpener.uriFor(context, fs, item, progress)
                withContext(Dispatchers.Main) {
                    if (!FileOpener.open(context, uri, item.resolvedMime, ask, component)) c.ops.message("No app can open “${item.name}”")
                }
            }
            return
        }
        val uri = FileOpener.uriFor(context, fs, item)
        if (!FileOpener.open(context, uri, item.resolvedMime, ask, component)) c.ops.message("No app can open “${item.name}”")
    } catch (e: Exception) {
        c.ops.message("Couldn't open “${item.name}”: ${e.message}")
    }
}

/** Opens [item] with [choice] right after the user picked it as the default for its type. */
private suspend fun openWith(context: Context, c: AppContainer, item: FileItem, choice: OpenChoice, nav: Navigator) {
    choice.builtIn?.let { if (openBuiltIn(c, item, it, null, nav)) return }
    try {
        val fs = c.fileSystems[item.location]
        if (fs.isRemote) {
            c.ops.fetch("Downloading “${item.name}”", item.size) { progress ->
                val uri = FileOpener.uriFor(context, fs, item, progress)
                withContext(Dispatchers.Main) { FileOpener.open(context, uri, item.resolvedMime, choice.ask, choice.component) }
            }
        } else {
            FileOpener.open(context, FileOpener.uriFor(context, fs, item), item.resolvedMime, choice.ask, choice.component)
        }
    } catch (e: Exception) {
        c.ops.message("Couldn't open “${item.name}”: ${e.message}")
    }
}

/** Opens [item] in one of the app's own viewers; false when that viewer can't show it from here. */
private fun openBuiltIn(c: AppContainer, item: FileItem, viewer: BuiltIn, siblings: List<FileItem>?, nav: Navigator?): Boolean =
    when (viewer) {
        BuiltIn.Photos -> Pictures.viewable(item).also { if (it) c.viewer.open(siblings ?: listOf(item), item) }
        BuiltIn.Pdf -> (nav != null).also { if (it) nav!!.push(Route.PdfViewer(item.location)) }
        BuiltIn.Text -> (nav != null).also { if (it) nav!!.push(Route.TextEditor(item.location)) }
        BuiltIn.Audio -> AudioFiles.playable(item).also { if (it) c.audio.open(c.fileSystems, siblings ?: listOf(item), item) }
        BuiltIn.Video -> VideoFiles.playable(item).also { if (it) c.video.open(siblings ?: listOf(item), item) }
    }

/**
 * Shares files with another app. Folders go as zips (made in the cache, under the progress card):
 * apps can only receive files.
 */
suspend fun shareItems(context: Context, c: AppContainer, items: List<FileItem>) {
    if (items.isEmpty()) return
    val files = items.filter { !it.isDirectory }
    val folders = items.filter { it.isDirectory }
    try {
        val fs = c.fileSystems[items[0].location]
        // A Google Doc is shared as its link: that's what people expect to receive.
        if (items.size == 1 && files.size == 1 && fs.opensOnWeb(files[0])) {
            fs.webLink(files[0].path)?.let { FileOpener.shareText(context, it) } ?: c.ops.message("This file has no link to share")
            return
        }
        val mime = when {
            folders.isNotEmpty() && files.isEmpty() -> "application/zip"
            folders.isNotEmpty() -> "*/*"
            else -> files.map { it.resolvedMime }.distinct().singleOrNull() ?: "*/*"
        }
        if (folders.isNotEmpty()) {
            val title = if (folders.size == 1) "Zipping “${folders[0].name}”" else "Zipping ${folders.size} folders"
            c.ops.fetch(title, 0, cancelled = "Sharing cancelled", failed = "Couldn't share") { progress ->
                val folderBytes = Zipper.measure(c.fileSystems, folders)
                c.ops.setProgressTotal(folderBytes + files.sumOf { it.size })
                var before = 0L
                val zips = folders.map { f ->
                    val zip = FileOpener.zipForSharing(context, c.fileSystems, f) { progress(before + it) }
                    before += zip.second
                    zip.first
                }
                val uris = zips + files.map { f ->
                    FileOpener.uriFor(context, c.fileSystems[f.location], f) { progress(before + it) }.also { before += f.size }
                }
                withContext(Dispatchers.Main) { FileOpener.share(context, uris, mime) }
            }
            return
        }
        if (files.any { c.fileSystems[it.location].isRemote }) {
            val total = files.sumOf { it.size }
            c.ops.fetch(if (files.size == 1) "Downloading “${files[0].name}”" else "Downloading ${files.size} files", total) { progress ->
                var before = 0L
                val uris = files.map { f ->
                    FileOpener.uriFor(context, c.fileSystems[f.location], f) { progress(before + it) }.also { before += f.size }
                }
                withContext(Dispatchers.Main) { FileOpener.share(context, uris, mime) }
            }
            return
        }
        val uris = files.map { FileOpener.uriFor(context, c.fileSystems[it.location], it) }
        FileOpener.share(context, uris, mime)
    } catch (e: Exception) {
        c.ops.message("Couldn't share: ${e.message}")
    }
}

/**
 * Renders whichever action UI is active. [onChanged] runs after a change to the listing.
 * [shownFolder] is the folder the list behind the sheet shows; null for a list gathered from many
 * folders (categories, search, a flattened folder), where a file offers "Show in folder".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FileActionsHost(state: FileActionsState, onChanged: () -> Unit, shownFolder: FsLocation? = null) {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    val nav = LocalNavigator.current

    state.sheet?.let { item ->
        val fs = c.fileSystems.find(item.location.fsId) ?: return@let
        AppBottomSheet(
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
                val rooted = rememberDeviceRooted()
                val moduleZip by produceState(false, item.location, item.lastModified, rooted) { value = rooted && c.moduleZips.isModuleZip(item) }
                fun act(block: () -> Unit) { state.sheet = null; block() }
                if (item.location.parent.let { it != null && it != shownFolder }) {
                    SheetAction(Icons.Rounded.FolderOpen, "Show in folder") { act { nav.reveal(item.location) } }
                }
                if (!item.isDirectory) {
                    SheetAction(Icons.AutoMirrored.Rounded.OpenInNew, "Open with") {
                        act { scope.launch { openItem(context, c, item, chooser = true) } }
                    }
                    if (!fs.opensOnWeb(item)) {
                        val current = settings.defaultApps[item.extension]
                        SheetAction(
                            Icons.Rounded.PushPin,
                            if (current != null) "Always open with · ${current.describe(context)}" else "Always open with",
                        ) {
                            act { if (item.extension.isEmpty()) c.ops.message("Files without an extension can't have a default app") else state.alwaysOpen = item }
                        }
                        SheetAction(Icons.Rounded.EditNote, "Open as text") { act { nav.push(Route.TextEditor(item.location)) } }
                    }
                    if (item.kind == FileKind.Apk && !fs.isRemote) {
                        SheetAction(Icons.Rounded.Android, "APK versions") { act { nav.push(Route.ApkVersions(item.location)) } }
                    }
                    if (moduleZip) {
                        SheetAction(Icons.Rounded.Extension, "Module versions") { act { nav.push(Route.ModuleZipVersions(item.location)) } }
                    }
                }
                SheetAction(Icons.Rounded.Share, if (item.isDirectory) "Share as zip" else "Share") {
                    act { scope.launch { shareItems(context, c, listOf(item)) } }
                }
                if (!fs.opensOnWeb(item)) {
                    SheetAction(Icons.Rounded.FolderZip, "Compress to zip") {
                        act {
                            val parent = item.location.parent ?: return@act
                            val stem = if (item.isDirectory) item.name else item.name.substringBeforeLast('.').ifEmpty { item.name }
                            c.ops.compress(listOf(item), parent, "$stem.zip")
                        }
                    }
                }
                SheetAction(Icons.Rounded.FileCopy, "Copy") { act { c.ops.copy(listOf(item)) } }
                SheetAction(Icons.Rounded.ContentCut, "Cut") {
                    act { c.ops.cut(listOf(item)) }
                }
                SheetAction(Icons.Rounded.DriveFileRenameOutline, "Rename") { act { state.rename = item } }
                if (fs is NetFileSystem) {
                    SheetAction(Icons.Rounded.Link, "Copy address") {
                        act {
                            val address = pathText(fs, item.location)
                            context.getSystemService(ClipboardManager::class.java)
                                .setPrimaryClip(ClipData.newPlainText("address", address))
                        }
                    }
                } else if (fs.isRemote) {
                    SheetAction(Icons.Rounded.Link, "Copy link") {
                        act {
                            scope.launch {
                                val link = runCatching { fs.webLink(item.path) }.getOrNull()
                                if (link == null) c.ops.message("Couldn't get a link for “${item.name}”")
                                else context.getSystemService(ClipboardManager::class.java)
                                    .setPrimaryClip(ClipData.newPlainText("link", link))
                            }
                        }
                    }
                } else {
                    SheetAction(Icons.Rounded.Link, "Copy path") {
                        act {
                            context.getSystemService(ClipboardManager::class.java)
                                .setPrimaryClip(ClipData.newPlainText("path", item.path))
                        }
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

    state.alwaysOpen?.let { item ->
        DefaultAppSheet(item.extension, settings.defaultApps[item.extension], onDismiss = { state.alwaysOpen = null }) { choice ->
            state.alwaysOpen = null
            c.settings.setDefaultApp(item.extension, choice)
            if (choice != null) {
                c.ops.message(".${item.extension} files now open with ${choice.describe(context)}")
                // Open it now with the new choice (the settings flow may not have it yet).
                scope.launch { openWith(context, c, item, choice, nav) }
            }
        }
    }

    state.properties?.let { item ->
        PropertiesSheet(item, c.fileSystems.find(item.location.fsId) ?: return@let, onDismiss = { state.properties = null }, onEditPermissions = {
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
        val trash = c.fileSystems.find(items[0].location.fsId)?.deleteGoesToTrash == true
        AlertDialog(
            onDismissRequest = { state.delete = null },
            icon = { Icon(Icons.Rounded.Delete, null) },
            title = {
                Text(
                    when {
                        trash && items.size == 1 -> "Move “${items[0].name}” to trash?"
                        trash -> "Move ${items.size} items to trash?"
                        items.size == 1 -> "Delete “${items[0].name}”?"
                        else -> "Delete ${items.size} items?"
                    },
                )
            },
            text = {
                val root = items.any { it.location.fsId == "root" }
                Text(
                    when {
                        trash -> "They go to the Google Drive trash, where they stay for 30 days before being deleted."
                        root -> "This can't be undone. These are being deleted as root: system files can break your device."
                        else -> "This can't be undone."
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = { state.delete = null; c.ops.delete(items) }) {
                    Text(if (trash) "Move to trash" else "Delete", color = MaterialTheme.colorScheme.error)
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
                    c.ops.done("Permissions set")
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
            act { c.settings.excludeFromSearch(listOf(item.location)); c.ops.message(excludedMessage(item.name, item.location)) }
        }
        SearchExclusions.same(covering, item.location) -> SheetAction(Icons.Rounded.Search, "Include in search") {
            act { c.settings.includeInSearch(covering); c.ops.message(includedMessage(item.name, item.location)) }
        }
        else -> SheetAction(Icons.Rounded.SearchOff, "Excluded from search with “${covering.name}”", enabled = false) {}
    }
}

/** Said once something is excluded from search: on this device, the built-in categories leave it out too. */
fun excludedMessage(name: String, location: FsLocation, inside: Boolean = false) = buildString {
    append("“$name” won't show up in search")
    if (SearchExclusions.isDevice(location.fsId)) append(" or the built-in categories")
    if (inside) append(", except when you search inside it")
}

fun includedMessage(name: String, location: FsLocation) =
    "“$name” shows up in search" + (if (SearchExclusions.isDevice(location.fsId)) " and categories" else "") + " again"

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
    AppBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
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
    /** Says whether a name is already used here; the dialog then shows "Already exists". */
    taken: (String) -> Boolean = { false },
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val stemEnd = if (selectStem) initial.lastIndexOf('.').takeIf { it > 0 } ?: initial.length else initial.length
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(0, stemEnd))) }
    val focus = remember { FocusRequester() }
    val name = value.text.trim()
    val exists = taken(name)
    val valid = name.isNotEmpty() && '/' !in name && name != "." && name != ".." && !exists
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
                supportingText = if (exists) ({ Text("Already exists") }) else null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (valid) onConfirm(name) }),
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

