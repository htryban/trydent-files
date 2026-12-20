package com.trydent.files.ui.autobackup

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.SdCard
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import com.trydent.files.ui.components.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.trydent.files.ui.components.DialogSystemBars
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.cloud.oauth.CloudKind
import com.trydent.files.core.net.NetType
import com.trydent.files.core.storage.Volume
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.Tab
import com.trydent.files.ui.components.AppBottomSheet
import com.trydent.files.ui.components.GroupCard
import com.trydent.files.ui.components.GroupRow
import com.trydent.files.ui.components.TipIconButton
import com.trydent.files.ui.components.segmentShape
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.network.accent
import com.trydent.files.ui.network.icon
import com.trydent.files.ui.theme.Accent
import com.trydent.files.ui.theme.Tone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** A place a backup can go to: where its folder browser starts. */
private class Place(
    val title: String,
    val subtitle: String?,
    val icon: ImageVector,
    val accent: Accent,
    val home: FsLocation,
    /** Whether the top of it can hold files (the list of shares on an SMB server can't). */
    val topUsable: Boolean,
)

private sealed interface Dirs {
    data object Loading : Dirs
    data class Ready(val folders: List<FileItem>) : Dirs
    data class Failed(val message: String) : Dirs
}

/**
 * Two steps: a sheet of places (network connections, cloud accounts, other storage), then a
 * full-screen browser for folders there. [onPicked] gets the folder; the new one can be made on the way.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DestinationPicker(
    current: FsLocation?,
    onDismiss: () -> Unit,
    onPicked: (FsLocation) -> Unit,
    /** The sheet's heading: "Back up to", or "Download from" when choosing what to pull. */
    title: String = "Back up to",
    /** Offer SD cards and USB drives as places (not when choosing where to download from). */
    includeStorage: Boolean = true,
    /** Offer making a new folder in the browser (a source has to exist already). */
    allowNewFolder: Boolean = true,
) {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val connections by c.network.connections.collectAsStateWithLifecycle()
    val drive by c.drive.accounts.collectAsStateWithLifecycle()
    val dropbox by c.dropbox.accounts.collectAsStateWithLifecycle()
    val onedrive by c.onedrive.accounts.collectAsStateWithLifecycle()
    val volumes by produceState<List<Volume>>(emptyList()) { value = c.storage.volumes() }
    var place by remember { mutableStateOf<Place?>(null) }

    val places = buildList {
        connections.forEach { n ->
            add(Place(
                n.name, listOfNotNull(n.typeLabel, n.host, n.share).joinToString(" · "), n.type.icon(), n.type.accent(),
                c.network.home(n), topUsable = !(n.type == NetType.Smb && n.share == null),
            ))
        }
        drive.forEach { a -> add(Place("Google Drive", a.email, com.trydent.files.ui.components.BrandIcons.GoogleDrive, Accent.Blue, c.drive.home(a.email), topUsable = true)) }
        listOf(CloudKind.Dropbox to dropbox, CloudKind.OneDrive to onedrive).forEach { (k, list) ->
            list.forEach { a -> add(Place(k.label, a.display, k.icon(), k.accent(), c.accounts(k).home(a.id), topUsable = true)) }
        }
        if (includeStorage) volumes.filter { !it.primary }.forEach { v ->
            add(Place(v.label, if (v.removable) "Removable storage" else "Storage", if (v.label.contains("USB", true)) Icons.Rounded.Usb else Icons.Rounded.SdCard,
                Accent.Slate, v.location, topUsable = true))
        }
    }

    val chosen = place
    if (chosen == null) {
        AppBottomSheet(onDismissRequest = onDismiss) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
                if (places.isEmpty()) {
                    Text(
                        if (includeStorage) "No places to back up to yet. Add a network connection or sign in to a cloud account first." else "No places to download from yet. Add a network connection or sign in to a cloud account first.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                    )
                } else GroupCard {
                    places.forEach { p ->
                        GroupRow(p.title, p.icon, p.accent.tone(), subtitle = p.subtitle, onClick = { place = p }, trailing = { BackupChevron() })
                    }
                }
                Spacer(Modifier.height(12.dp))
                GroupCard {
                    GroupRow(
                        "Add a connection", Icons.Rounded.Lan, Accent.Teal.tone(),
                        subtitle = "A NAS, an SFTP server or a cloud account, on the Network tab",
                        onClick = { onDismiss(); nav.selectTab(Tab.Network) },
                    )
                }
            }
        }
    } else {
        FolderBrowser(chosen, current, allowNewFolder, onBack = { place = null }, onPicked = onPicked)
    }
}

private fun FsLocation.sameFs(o: FsLocation?) = o != null && o.fsId == fsId

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FolderBrowser(place: Place, current: FsLocation?, allowNewFolder: Boolean, onBack: () -> Unit, onPicked: (FsLocation) -> Unit) {
    val c = LocalAppContainer.current
    val scope = rememberCoroutineScope()
    val fs = c.fileSystems.find(place.home.fsId)
    // Opens in the folder already chosen, when it is on this place.
    var at by remember { mutableStateOf(current?.takeIf { place.home.sameFs(it) } ?: place.home) }
    var reload by remember { mutableIntStateOf(0) }
    var newFolder by remember { mutableStateOf<String?>(null) }
    var creating by remember { mutableStateOf(false) }
    val atTop = at.path.trimEnd('/') == place.home.path.trimEnd('/') || at.parent == null

    val dirs by produceState<Dirs>(Dirs.Loading, at, reload) {
        value = Dirs.Loading
        value = try {
            val f = fs ?: error("Not connected")
            Dirs.Ready(f.list(at.path).filter { it.isDirectory }.sortedBy { it.location.name.lowercase() })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Dirs.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    val up = { if (atTop) onBack() else at = at.parent ?: place.home }
    val pathLine = (listOf(fs?.label ?: place.title) + at.path.trim('/').split('/').filter { it.isNotEmpty() }).joinToString(" › ")

    Dialog(
        onDismissRequest = up,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        DialogSystemBars()
        Scaffold(
            topBar = {
                TopAppBar(
                    navigationIcon = { TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, if (atTop) "Back to places" else "Up", onClick = up) },
                    title = {
                        Column {
                            Text("Choose a folder")
                            Text(pathLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.StartEllipsis)
                        }
                    },
                    actions = {
                        // At the top of a server without a share, only shares can be: they're made on the server.
                        if (allowNewFolder && !(atTop && !place.topUsable))
                            TipIconButton(Icons.Rounded.CreateNewFolder, "New folder", onClick = { newFolder = Build.MODEL }, enabled = dirs is Dirs.Ready)
                    },
                )
            },
            bottomBar = {
                Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                    Row(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 24.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (!place.topUsable && atTop) "Open a folder first" else at.name.takeIf { !atTop } ?: (fs?.label ?: place.title),
                            style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        // Only a folder that opened: one that can't be listed would fail every run.
                        Button(onClick = { onPicked(at) }, enabled = !(atTop && !place.topUsable) && dirs is Dirs.Ready) { Text("Use this folder") }
                    }
                }
            },
        ) { pad ->
            Box(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
                when (val d = dirs) {
                    Dirs.Loading -> LoadingIndicator(Modifier.align(Alignment.Center))
                    is Dirs.Failed -> Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Can't connect to ${fs?.label ?: place.title}", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        Text(d.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.height(16.dp))
                        OutlinedButton(onClick = { reload++ }) { Text("Retry") }
                    }
                    is Dirs.Ready -> if (d.folders.isEmpty()) {
                        Text("No folders here", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.Center))
                    } else LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = pad.calculateBottomPadding() + 16.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        items(d.folders.size, key = { d.folders[it].location.path }) { i ->
                            val f = d.folders[i]
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                shape = segmentShape(i, d.folders.size),
                                onClick = { at = f.location },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Rounded.Folder, null, tint = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(16.dp))
                                    Text(f.location.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    newFolder?.let { name ->
        AlertDialog(
            onDismissRequest = { if (!creating) newFolder = null },
            title = { Text("New folder") },
            text = {
                OutlinedTextField(
                    value = name, onValueChange = { newFolder = it }, singleLine = true,
                    label = { Text("Name") }, modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !creating && name.isNotBlank(),
                    onClick = {
                        val clean = name.trim().replace('/', '-')
                        creating = true
                        scope.launch {
                            try {
                                val target = at.child(clean)
                                if (fs?.exists(target.path) != true) fs?.mkdir(target.path)
                                newFolder = null
                                at = target
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                c.ops.message("Couldn't make the folder: ${e.message ?: e.javaClass.simpleName}")
                            } finally {
                                creating = false
                            }
                        }
                    },
                ) { Text("Create") }
            },
            dismissButton = { TextButton(enabled = !creating, onClick = { newFolder = null }) { Text("Cancel") } },
        )
    }
}
