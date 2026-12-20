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
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import com.trydent.files.ui.components.Scaffold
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
import com.trydent.files.core.cloud.oauth.CloudAccount
import com.trydent.files.core.cloud.oauth.CloudKind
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
import androidx.compose.material.icons.rounded.Backup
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
    val cloudSignIn = rememberCloudSignIn { kind, a -> nav.browse(c.accounts(kind).home(a.id)) }
    val cloudKinds = remember { CloudKind.entries }
    val cloudAccounts = cloudKinds.associateWith { k -> c.accounts(k).accounts.collectAsStateWithLifecycle().value }
    val cloudStorage = cloudKinds.associateWith { k -> c.accounts(k).storage.collectAsStateWithLifecycle().value }
    var cloudSignOut by remember { mutableStateOf<Pair<CloudKind, CloudAccount>?>(null) }
    // Debug hook "cloudsignin:<provider>": starts that sign-in as if its row was tapped.
    val pendingSignIn by com.trydent.files.core.cloud.oauth.CloudDebug.pending.collectAsStateWithLifecycle()
    LaunchedEffect(pendingSignIn) { pendingSignIn?.let { com.trydent.files.core.cloud.oauth.CloudDebug.pending.value = null; cloudSignIn.start(it) } }
    val scope = rememberCoroutineScope()
    val saved by c.network.connections.collectAsStateWithLifecycle()
    val servers by c.network.discovery.servers.collectAsStateWithLifecycle()
    val scanning by c.network.discovery.scanning.collectAsStateWithLifecycle()
    val onLan by c.network.discovery.onLan.collectAsStateWithLifecycle()
    val tailscale by com.trydent.files.core.net.Tailscale.state.collectAsStateWithLifecycle()
    val via by com.trydent.files.core.net.NetRoutes.via.collectAsStateWithLifecycle()
    // Tailscale may have been started or stopped in its own app meanwhile.
    LifecycleResumeEffect(Unit) { com.trydent.files.core.net.Tailscale.refresh(); onPauseOrDispose { } }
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
    LaunchedEffect(cloudAccounts) { cloudAccounts.forEach { (k, list) -> list.forEach { launch { c.accounts(k).refreshStorage(it.id) } } } }
    val anyCloud = cloudAccounts.values.any { it.isNotEmpty() }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            com.trydent.files.ui.components.TabTopBar(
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
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 24.dp),
        ) {
            if (accounts.isEmpty() && saved.isEmpty() && !anyCloud) item {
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
            if (tailscale != com.trydent.files.core.net.Tailscale.State.NotInstalled) item {
                Spacer(Modifier.height(8.dp))
                GroupCard {
                    GroupRow(
                        "Tailscale",
                        Icons.Rounded.VpnKey,
                        Accent.Teal.tone(),
                        subtitle = when (tailscale) {
                            com.trydent.files.core.net.Tailscale.State.On -> "Connected"
                            com.trydent.files.core.net.Tailscale.State.Connecting -> "Connecting…"
                            else -> "Off"
                        },
                        trailing = {
                            when (tailscale) {
                                com.trydent.files.core.net.Tailscale.State.Connecting -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                                com.trydent.files.core.net.Tailscale.State.On -> androidx.compose.material3.OutlinedButton(onClick = { com.trydent.files.core.net.Tailscale.disconnect() }) { Text("Disconnect") }
                                else -> androidx.compose.material3.FilledTonalButton(onClick = { com.trydent.files.core.net.Tailscale.connect() }) { Text("Connect") }
                            }
                        },
                    )
                }
            }
            // What's connected, cloud and network together; everything below only adds.
            if (accounts.isNotEmpty() || saved.isNotEmpty() || anyCloud) {
                item { SectionHeader("Saved") }
                item {
                    GroupCard {
                        accounts.forEach { a ->
                            val used = storage[a.email]?.let { st ->
                                st.limit?.let { "${Format.size(st.used)} of ${Format.size(it)} used" } ?: "${Format.size(st.used)} used"
                            }
                            GroupRow(
                                "Google Drive", com.trydent.files.ui.components.BrandIcons.GoogleDrive, Accent.Blue.tone(),
                                subtitle = listOfNotNull(a.email, used, a.microgType?.let { "via microG" }).joinToString(" · "),
                                onClick = { nav.browse(c.drive.home(a.email)) },
                                trailing = { AccountMenu(onSignOut = { signOut = a }) },
                            )
                        }
                        cloudKinds.forEach { k ->
                            cloudAccounts[k].orEmpty().forEach { a ->
                                val used = cloudStorage[k]?.get(a.id)?.let { st ->
                                    st.limit?.let { "${Format.size(st.used)} of ${Format.size(it)} used" } ?: "${Format.size(st.used)} used"
                                }
                                GroupRow(
                                    k.label, k.icon(), k.accent().tone(),
                                    subtitle = listOfNotNull(a.display.takeIf { a.email != null } ?: a.name, used).joinToString(" · "),
                                    onClick = { nav.browse(c.accounts(k).home(a.id)) },
                                    trailing = {
                                        AccountMenu(onSignOut = { cloudSignOut = k to a }, onKey = if (c.cloudKeys.isInApp(k)) ({ cloudSignIn.editKey(k) }) else null, keyLabel = k.keyName)
                                    },
                                )
                            }
                        }
                        saved.forEach { conn ->
                            GroupRow(
                                conn.name,
                                conn.type.icon(),
                                conn.type.accent().tone(),
                                subtitle = listOfNotNull(
                                    conn.typeLabel,
                                    conn.host + if (conn.port != conn.defaultPort()) ":${conn.port}" else "",
                                    conn.share,
                                    "via Tailscale".takeIf { via[conn.id] == true },
                                ).joinToString(" · "),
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
                        GroupRow("Google Drive", com.trydent.files.ui.components.BrandIcons.GoogleDrive, Accent.Blue.tone(), subtitle = "Sign in with your Google account",
                            onClick = { signIn(null) }, trailing = { Pill("Sign in", Accent.Blue.tone()) })
                    } else {
                        GroupRow("Add a Google account", Icons.Rounded.PersonAdd, Accent.Blue.tone(), subtitle = "Connect another Drive",
                            onClick = { signIn(null) })
                    }
                    cloudKinds.forEach { k ->
                        if (cloudAccounts[k].orEmpty().isEmpty()) {
                            GroupRow(k.label, k.icon(), k.accent().tone(), subtitle = "Sign in with your ${k.label} account",
                                onClick = { cloudSignIn.start(k) }, trailing = { Pill("Sign in", k.accent().tone()) })
                        } else {
                            GroupRow("Add a ${k.label} account", Icons.Rounded.PersonAdd, k.accent().tone(), subtitle = "Connect another ${k.label}",
                                onClick = { cloudSignIn.start(k) })
                        }
                    }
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
                                    editor = Editor(
                                        null,
                                        ConnectionPrefill(type, sv.ip, sv.name.takeIf { sv.hasName } ?: sv.ip, port, sv.davHttps, sv.davPath),
                                    )
                                },
                                trailing = {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        sv.services.keys.forEach {
                                            Pill(it.label, it.accent().tone())
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
            item { SectionHeader("Backups and downloads") }
            item {
                val backupPlans by c.backups.plans.collectAsStateWithLifecycle()
                val backupStatus by c.backups.status.collectAsStateWithLifecycle()
                val ctx = androidx.compose.ui.platform.LocalContext.current
                var newPlan by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
                GroupCard {
                    GroupRow(
                        "Scheduled backups", Icons.Rounded.Backup, Accent.Green.tone(),
                        subtitle = com.trydent.files.ui.autobackup.homeSubtitle(
                            backupPlans, backupStatus, System.currentTimeMillis(),
                            android.text.format.DateFormat.is24HourFormat(ctx),
                        ),
                        onClick = { nav.openBackups() },
                    )
                    GroupRow(
                        "New backup or download", Icons.Rounded.Add, Accent.Green.tone(),
                        subtitle = "Copy the phone to a NAS or cloud account, or pull a NAS folder to the phone",
                        onClick = { newPlan = true },
                    )
                }
                if (newPlan) {
                    val env by c.backups.environment.collectAsStateWithLifecycle()
                    com.trydent.files.ui.autobackup.TemplateSheet(
                        swift = env.swiftBackup != null,
                        rooted = env.rootGranted,
                        onDismiss = { newPlan = false },
                        onPick = { newPlan = false; nav.push(com.trydent.files.ui.Route.BackupEditor(template = it)) },
                    )
                }
            }
            item { SectionHeader("Add") }
            item {
                GroupCard {
                    GroupRow("Add a connection", Icons.Rounded.Add, Accent.Teal.tone(), subtitle = "SMB, SFTP, WebDAV (Nextcloud, ownCloud) or FTP",
                        onClick = { editor = Editor(null, null) })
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
    cloudSignOut?.let { (k, a) ->
        AlertDialog(
            onDismissRequest = { cloudSignOut = null },
            icon = { Icon(Icons.AutoMirrored.Rounded.Logout, null) },
            title = { Text("Sign out of ${k.label}?") },
            text = { Text("Trydent Files stops seeing ${a.display}'s ${k.label} and forgets its sign-in. Nothing in ${k.label} changes.") },
            confirmButton = {
                TextButton(onClick = {
                    cloudSignOut = null
                    nav.closeAll(c.accounts(k).fsId(a.id))
                    scope.launch { c.accounts(k).remove(a.id); c.ops.done("Signed out") }
                }) { Text("Sign out") }
            },
            dismissButton = { TextButton(onClick = { cloudSignOut = null }) { Text("Cancel") } },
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
private fun AccountMenu(onSignOut: () -> Unit, onKey: (() -> Unit)? = null, keyLabel: String = "app key") {
    var open by remember { mutableStateOf(false) }
    Box {
        TipIconButton(Icons.Rounded.MoreVert, "Account options", onClick = { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (onKey != null) DropdownMenuItem(
                text = { Text(keyLabel.replaceFirstChar { it.uppercase() } + "…") },
                leadingIcon = { Icon(Icons.Rounded.Edit, null) },
                onClick = { open = false; onKey() },
            )
            DropdownMenuItem(
                text = { Text("Sign out") },
                leadingIcon = { Icon(Icons.AutoMirrored.Rounded.Logout, null) },
                onClick = { open = false; onSignOut() },
            )
        }
    }
}

/** The port people expect without typing it: the WebDAV server's scheme, FTPS's mode, or the type's own. */
private fun NetConnection.defaultPort() = when (type) {
    NetType.WebDav -> if (https) 443 else 80
    NetType.Ftp -> tls.port
    else -> type.defaultPort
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
