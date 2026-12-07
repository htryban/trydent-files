package com.trydent.files.ui.network

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import com.trydent.files.LocalAppContainer
import com.trydent.files.ui.components.TipIconButton
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.core.cloud.drive.DriveAccount
import com.trydent.files.core.cloud.drive.DriveFileSystem
import com.trydent.files.core.util.Format
import kotlinx.coroutines.launch
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.trydent.files.core.search.SearchOrigin
import com.trydent.files.core.search.SearchScope
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.components.GroupCard
import com.trydent.files.ui.components.GroupRow
import com.trydent.files.ui.components.IconTile
import com.trydent.files.ui.components.Pill
import com.trydent.files.ui.components.SectionHeader
import com.trydent.files.ui.components.primaryTone
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.trydent.files.core.net.DiscoveredServer
import com.trydent.files.core.net.NetConnection
import com.trydent.files.core.net.NetType

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkScreen() {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val notYet = { name: String -> c.ops.message("$name isn't built yet: it's on the roadmap") }
    val accounts by c.drive.accounts.collectAsStateWithLifecycle()
    val storage by c.drive.storage.collectAsStateWithLifecycle()
    val signIn = rememberDriveSignIn { nav.browse(c.drive.home(it.email)) }
    var signOut by remember { mutableStateOf<DriveAccount?>(null) }
    val scope = rememberCoroutineScope()
    val saved by c.network.connections.collectAsStateWithLifecycle()
    val servers by c.network.discovery.servers.collectAsStateWithLifecycle()
    val scanning by c.network.discovery.scanning.collectAsStateWithLifecycle()
    val onLan by c.network.discovery.onLan.collectAsStateWithLifecycle()
    var editor by remember { mutableStateOf<Editor?>(null) }
    var removing by remember { mutableStateOf<NetConnection?>(null) }
    // Machines not saved yet. One that's saved (any service of it) shows under Saved only; another
    // service of it can still be added by address.
    val found = remember(servers, saved) { servers.filter { sv -> saved.none { it.isOn(sv) } } }
    LifecycleResumeEffect(Unit) {
        c.network.discovery.start()
        onPauseOrDispose { c.network.discovery.stop() }
    }
    LaunchedEffect(accounts) { accounts.forEach { launch { c.drive.refreshStorage(it.email) } } }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text("Network & cloud") },
                actions = {
                    TipIconButton(Icons.Rounded.Search, "Search everywhere", onClick = { nav.search(SearchOrigin(scope = SearchScope.Everywhere)) })
                },
                scrollBehavior = scroll,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
    ) { pad ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 960.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding(), bottom = 96.dp),
        ) {
            if (accounts.isEmpty() && saved.isEmpty()) item {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = MaterialTheme.shapes.extraLarge,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                ) {
                    Column(Modifier.padding(20.dp)) {
                        IconTile(Icons.Rounded.Hub, primaryTone(), size = 52.dp, shape = RoundedCornerShape(18.dp))
                        Spacer(Modifier.height(14.dp))
                        Text("No connections yet", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Connect cloud accounts and the shares on your NAS, then browse them like local storage: " +
                                "copy, move and stream between any of them.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
            // What's connected, cloud and network together; everything below only adds.
            if (accounts.isNotEmpty() || saved.isNotEmpty()) {
                item { SectionHeader("Saved") }
                item {
                    GroupCard {
                        accounts.forEach { a ->
                            val used = storage[a.email]?.let { st ->
                                st.limit?.let { "${Format.size(st.used)} of ${Format.size(it)} used" } ?: "${Format.size(st.used)} used"
                            }
                            GroupRow(
                                "Google Drive", Icons.Rounded.Cloud, Accent.Blue.tone(),
                                subtitle = listOfNotNull(a.email, used, a.microgType?.let { "via microG" }).joinToString(" · "),
                                onClick = { nav.browse(c.drive.home(a.email)) },
                                trailing = { AccountMenu(onSignOut = { signOut = a }) },
                            )
                        }
                        saved.forEach { conn ->
                            GroupRow(
                                conn.name,
                                if (conn.type == NetType.Smb) Icons.Rounded.Lan else Icons.Rounded.Terminal,
                                if (conn.type == NetType.Smb) Accent.Teal.tone() else Accent.Purple.tone(),
                                subtitle = listOfNotNull(conn.type.label, conn.host + if (conn.port != conn.type.defaultPort) ":${conn.port}" else "", conn.share)
                                    .joinToString(" · "),
                                onClick = { nav.browse(c.network.home(conn)) },
                                trailing = { ConnectionMenu(onEdit = { editor = Editor(conn, null) }, onRemove = { removing = conn }) },
                            )
                        }
                    }
                }
            }
            item { SectionHeader("Cloud") }
            item {
                GroupCard {
                    if (accounts.isEmpty()) {
                        GroupRow("Google Drive", Icons.Rounded.Cloud, Accent.Blue.tone(), subtitle = "Sign in with your Google account",
                            onClick = { signIn(null) }, trailing = { Pill("Sign in", Accent.Blue.tone()) })
                    } else {
                        GroupRow("Add a Google account", Icons.Rounded.PersonAdd, Accent.Blue.tone(), subtitle = "Connect another Drive",
                            onClick = { signIn(null) })
                    }
                    GroupRow("Dropbox", Icons.Rounded.CloudQueue, Accent.Slate.tone(), subtitle = "Planned",
                        onClick = { notYet("Dropbox") }, trailing = { Pill("Later", Accent.Slate.tone()) })
                    GroupRow("OneDrive", Icons.Rounded.CloudQueue, Accent.Slate.tone(), subtitle = "Planned",
                        onClick = { notYet("OneDrive") }, trailing = { Pill("Later", Accent.Slate.tone()) })
                }
            }
            item {
                SectionHeader("On this network", action = {
                    if (scanning) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    TipIconButton(Icons.Rounded.Refresh, "Look again", onClick = { c.network.discovery.refresh() })
                })
            }
            item {
                if (found.isEmpty()) {
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            when {
                                !onLan -> "Connect to Wi-Fi to find servers on your network."
                                scanning && servers.isEmpty() -> "Looking for servers…"
                                servers.isNotEmpty() -> "Nothing new: what's on this network is saved above."
                                else -> "No servers found. Add one by its address below."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                } else {
                    GroupCard {
                        found.forEach { sv ->
                            GroupRow(
                                sv.name, Icons.Rounded.Dns, Accent.Teal.tone(),
                                subtitle = listOfNotNull(sv.ip, sv.hint).joinToString(" · "),
                                onClick = {
                                    val (type, port) = sv.services.entries.first().toPair()
                                    editor = Editor(null, ConnectionPrefill(type, sv.ip, sv.name.takeIf { sv.hasName } ?: sv.ip, port))
                                },
                                trailing = {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        sv.services.keys.forEach {
                                            Pill(it.label, if (it == NetType.Smb) Accent.Teal.tone() else Accent.Purple.tone())
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
            item { SectionHeader("Add") }
            item {
                GroupCard {
                    GroupRow("Add a connection", Icons.Rounded.Add, Accent.Teal.tone(), subtitle = "SMB (Synology, TrueNAS, Unraid, Windows, Samba) or SFTP (any SSH server)",
                        onClick = { editor = Editor(null, null) })
                    GroupRow("WebDAV", Icons.Rounded.Public, Accent.Orange.tone(), subtitle = "Nextcloud, ownCloud, NAS WebDAV",
                        onClick = { notYet("WebDAV") }, trailing = { Pill("Soon", Accent.Orange.tone()) })
                    GroupRow("FTP / FTPS", Icons.Rounded.Dns, Accent.Amber.tone(), subtitle = "Classic file servers",
                        onClick = { notYet("FTP") }, trailing = { Pill("Soon", Accent.Amber.tone()) })
                }
            }
        }
    }
    editor?.let { e ->
        ConnectionSheet(
            initial = e.connection,
            prefill = e.prefill,
            onDismiss = { editor = null },
            onSaved = { conn -> editor = null; nav.browse(c.network.home(conn)) },
        )
    }
    removing?.let { conn ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove “${conn.name}”?") },
            text = { Text("Trydent Files forgets this connection and its saved password. Nothing on the server changes.") },
            confirmButton = {
                TextButton(onClick = {
                    removing = null
                    nav.closeAll(conn.fsId)
                    scope.launch { c.network.remove(conn.id); c.ops.done("Removed") }
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
    signOut?.let { a ->
        AlertDialog(
            onDismissRequest = { signOut = null },
            icon = { Icon(Icons.AutoMirrored.Rounded.Logout, null) },
            title = { Text("Sign out of Google Drive?") },
            text = {
                Text("Trydent Files stops seeing ${a.email}'s Drive and gives up its access to it. Nothing in Drive changes.")
            },
            confirmButton = {
                TextButton(onClick = {
                    signOut = null
                    nav.closeAll(DriveFileSystem.idFor(a.email))
                    scope.launch { c.drive.remove(a.email); c.ops.done("Signed out") }
                }) { Text("Sign out") }
            },
            dismissButton = { TextButton(onClick = { signOut = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun AccountMenu(onSignOut: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TipIconButton(Icons.Rounded.MoreVert, "Account options", onClick = { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Sign out") },
                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Logout, null) },
                onClick = { open = false; onSignOut() },
            )
        }
    }
}

private class Editor(val connection: NetConnection?, val prefill: ConnectionPrefill?)

/** This connection is to the machine [sv] (by address or by name, with or without its domain). */
private fun NetConnection.isOn(sv: DiscoveredServer) =
    host == sv.ip || host.equals(sv.name, true) || host.substringBefore('.').equals(sv.name, true)

@Composable
private fun ConnectionMenu(onEdit: () -> Unit, onRemove: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TipIconButton(Icons.Rounded.MoreVert, "Connection options", onClick = { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Edit") },
                leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                onClick = { open = false; onEdit() },
            )
            DropdownMenuItem(
                text = { Text("Remove") },
                leadingIcon = { Icon(Icons.Rounded.Delete, null) },
                onClick = { open = false; onRemove() },
            )
        }
    }
}
