package com.trydent.files.ui.network

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.trydent.files.LocalAppContainer
import com.trydent.files.ui.components.Tip
import com.trydent.files.core.net.CertProblem
import com.trydent.files.core.net.FtpTls
import com.trydent.files.core.net.HostKeyProblem
import com.trydent.files.core.net.NetConnection
import com.trydent.files.core.net.NetSecrets
import com.trydent.files.core.net.NetTestResult
import com.trydent.files.core.vfs.FsException
import com.trydent.files.core.net.NetType
import com.trydent.files.core.net.SftpAuth
import com.trydent.files.core.net.webdav.DavUrl
import com.trydent.files.ui.components.AppBottomSheet
import com.trydent.files.ui.theme.Accent
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.ui.graphics.vector.ImageVector
import kotlinx.coroutines.launch

/** What a discovered server fills in on the add screen. */
data class ConnectionPrefill(
    val type: NetType,
    val host: String,
    val name: String,
    val port: Int,
    /** WebDAV: the server announced https. */
    val https: Boolean = false,
    /** WebDAV: the DAV root path it announced. */
    val path: String = "",
)

/** The icon a connection of this type shows in lists. */
fun NetType.icon(): ImageVector = when (this) {
    NetType.Smb -> Icons.Rounded.Lan
    NetType.Sftp -> Icons.Rounded.Terminal
    NetType.WebDav -> Icons.Rounded.Public
    NetType.Ftp -> Icons.Rounded.Dns
}

/** The accent a connection of this type shows in lists. */
fun NetType.accent(): Accent = when (this) {
    NetType.Smb -> Accent.Teal
    NetType.Sftp -> Accent.Purple
    NetType.WebDav -> Accent.Orange
    NetType.Ftp -> Accent.Amber
}

private sealed interface TestState {
    data object Running : TestState
    data class Ok(val text: String) : TestState
    data class Failed(val text: String) : TestState
}

/**
 * Add or edit a connection. [initial] is the connection being edited; [prefill] seeds a new one.
 * "Test" connects for real (SFTP asks to trust the server's key, HTTPS and FTPS the certificate if the
 * system doesn't); "Save" stores it and calls [onSaved].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionSheet(
    initial: NetConnection?,
    prefill: ConnectionPrefill? = null,
    onDismiss: () -> Unit,
    onSaved: (NetConnection) -> Unit,
) {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val id = remember { initial?.id ?: c.network.newId() }
    val hadSecrets = remember { initial != null && c.network.hasSecrets(initial.id) != null }

    var type by remember { mutableStateOf(initial?.type ?: prefill?.type ?: NetType.Smb) }
    var name by remember { mutableStateOf(initial?.name ?: prefill?.name.orEmpty()) }
    var host by remember { mutableStateOf(initial?.host ?: prefill?.host.orEmpty()) }
    var altHost by remember { mutableStateOf(initial?.altHost.orEmpty()) }
    var port by remember { mutableStateOf((initial?.port ?: prefill?.port ?: type.defaultPort).toString()) }
    var portEdited by remember { mutableStateOf(initial != null || prefill != null) }
    var share by remember { mutableStateOf(initial?.share.orEmpty()) }
    var domain by remember { mutableStateOf(initial?.domain.orEmpty()) }
    var guest by remember { mutableStateOf(initial?.guest ?: false) }
    var user by remember { mutableStateOf(initial?.username.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var auth by remember { mutableStateOf(initial?.auth ?: SftpAuth.Password) }
    var keyName by remember { mutableStateOf(initial?.keyName) }
    var keyText by remember { mutableStateOf<String?>(null) }
    var passphrase by remember { mutableStateOf("") }
    var startPath by remember { mutableStateOf(initial?.startPath.orEmpty()) }
    var url by remember {
        mutableStateOf(
            when {
                initial?.type == NetType.WebDav -> DavUrl.format(initial.https, initial.host, initial.port, initial.basePath)
                prefill?.type == NetType.WebDav -> DavUrl.format(prefill.https, prefill.host, prefill.port, prefill.path)
                else -> ""
            },
        )
    }
    var tls by remember { mutableStateOf(initial?.tls ?: FtpTls.None) }
    var pinned by remember { mutableStateOf(initial?.pinnedCert) }

    var test by remember { mutableStateOf<TestState?>(null) }
    var trust by remember { mutableStateOf<Pair<HostKeyProblem, Boolean>?>(null) }
    var certTrust by remember { mutableStateOf<Pair<CertProblem, Boolean>?>(null) }
    var shares by remember { mutableStateOf<List<String>?>(null) }
    var checked by remember { mutableStateOf(false) }

    val dav = if (type == NetType.WebDav) DavUrl.parse(url) else null
    val portNumber = if (type == NetType.WebDav) dav?.port else port.trim().toIntOrNull()
    val hostError = checked && if (type == NetType.WebDav) dav == null else (host.isBlank() || host.any { it.isWhitespace() })
    val portError = checked && type != NetType.WebDav && (portNumber == null || portNumber !in 1..65535)
    val userError = checked && type == NetType.Sftp && user.isBlank()
    val plainText = (type == NetType.WebDav && dav?.https == false) || (type == NetType.Ftp && tls == FtpTls.None)
    /** Encrypted with a certificate to vet. */
    val usesCert = (type == NetType.WebDav && dav?.https == true) || (type == NetType.Ftp && tls != FtpTls.None)
    val keyError = checked && type == NetType.Sftp && auth == SftpAuth.Key && keyText == null && !(hadSecrets && keyName != null)

    val pickKey = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val (text, label) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Couldn't read the file")
                    val label = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                        if (it.moveToFirst()) it.getString(0) else null
                    }
                    String(bytes) to (label ?: "private key")
                }
                if (!text.contains("PRIVATE KEY") && !text.startsWith("PuTTY-User-Key-File")) {
                    c.ops.message("That doesn't look like a private key file")
                } else {
                    keyText = text; keyName = label
                }
            } catch (e: Exception) {
                c.ops.message(e.message ?: "Couldn't read the file")
            }
        }
    }

    fun draft() = NetConnection(
        id = id,
        type = type,
        name = name.trim().ifBlank { dav?.host ?: host.trim() },
        host = dav?.host ?: host.trim(),
        port = portNumber ?: type.defaultPort,
        https = dav?.https ?: false,
        basePath = dav?.basePath.orEmpty(),
        tls = if (type == NetType.Ftp) tls else FtpTls.None,
        pinnedCert = if (usesCert) pinned else null,
        altHost = altHost.trim(),
        share = if (type == NetType.Smb) share.trim().trim('/').ifEmpty { null } else null,
        startPath = startPath.trim(),
        username = if (type == NetType.Smb && guest) "" else user.trim(),
        domain = if (type == NetType.Smb) domain.trim() else "",
        guest = type == NetType.Smb && guest,
        auth = if (type == NetType.Sftp) auth else SftpAuth.Password,
        keyName = if (type == NetType.Sftp && auth == SftpAuth.Key) keyName else null,
    )

    fun entered() = NetSecrets(
        password = password.takeIf { it.isNotEmpty() },
        privateKey = keyText,
        passphrase = passphrase.takeIf { it.isNotEmpty() },
    )

    fun valid(): Boolean {
        checked = true
        val hostOk = if (type == NetType.WebDav) dav != null else host.isNotBlank() && host.none { it.isWhitespace() }
        val portOk = type == NetType.WebDav || (portNumber != null && portNumber in 1..65535)
        val userOk = type != NetType.Sftp || user.isNotBlank()
        val keyOk = !(type == NetType.Sftp && auth == SftpAuth.Key && keyText == null && !(hadSecrets && keyName != null))
        return hostOk && portOk && userOk && keyOk
    }

    suspend fun doSave() {
        val d = draft()
        try {
            c.network.save(d, entered())
            onSaved(d)
        } catch (e: Exception) {
            test = TestState.Failed(e.message ?: "Couldn't save")
        }
    }

    fun runTest(thenSave: Boolean) {
        if (!valid()) return
        test = TestState.Running
        scope.launch {
            try {
                val d = draft()
                val main = runCatching { c.network.test(d.copy(altHost = ""), entered()) }
                // A key or certificate to vet on the main address goes to its own dialog.
                main.exceptionOrNull()?.let { if (it is HostKeyProblem || it is CertProblem || d.altHost.isEmpty()) throw it }
                val alt = if (d.altHost.isEmpty()) null else runCatching { c.network.testAlt(d, entered()) }
                val r = when {
                    alt == null -> main.getOrThrow()
                    main.isSuccess && alt.isSuccess -> main.getOrThrow().let {
                        NetTestResult("${it.summary}. The Tailscale address works too", it.homeDir)
                    }
                    main.isSuccess -> main.getOrThrow().let {
                        throw FsException("${d.host} works, but the Tailscale address ${d.altHost} doesn't: ${alt.exceptionOrNull()?.message}")
                    }
                    alt.isSuccess -> alt.getOrThrow().let {
                        NetTestResult("The Tailscale address works; ${d.host} didn't (${main.exceptionOrNull()?.message})", it.homeDir)
                    }
                    else -> throw FsException("Neither address worked. ${d.host}: ${main.exceptionOrNull()?.message}. ${d.altHost}: ${alt.exceptionOrNull()?.message}")
                }
                if ((type == NetType.Sftp || type == NetType.Ftp) && startPath.isBlank() && r.homeDir != null && r.homeDir != "/") startPath = r.homeDir
                test = TestState.Ok(r.summary)
                if (thenSave) doSave()
            } catch (e: HostKeyProblem) {
                test = null
                trust = e to thenSave
            } catch (e: CertProblem) {
                test = null
                certTrust = e to thenSave
            } catch (e: Exception) {
                test = TestState.Failed(e.message ?: "Couldn't connect")
            }
        }
    }

    fun save() {
        if (!valid()) return
        if (type == NetType.Sftp && !c.network.hostKeys.isKnown(host.trim(), portNumber ?: 22)) runTest(true)
        // A certificate nobody vetted yet: connect once so the trust dialog can show it. That includes an edit
        // that dropped the pin (new host, URL or encryption): saved unpinned, the next connection would fail.
        else if (usesCert && pinned == null && (initial == null || initial.pinnedCert != null)) runTest(true)
        else scope.launch { doSave() }
    }

    fun pickShare() {
        if (!valid()) return
        test = TestState.Running
        scope.launch {
            try {
                val list = c.network.listShares(draft(), entered())
                test = null
                if (list.isEmpty()) test = TestState.Failed("This server has no shares you can see") else shares = list
            } catch (e: Exception) {
                test = TestState.Failed(e.message ?: "Couldn't list the shares")
            }
        }
    }

    AppBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding()
                .padding(horizontal = 24.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(if (initial == null) "Add connection" else "Edit connection", style = MaterialTheme.typography.titleLarge)

            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                NetType.entries.forEachIndexed { i, t ->
                    SegmentedButton(
                        selected = type == t,
                        onClick = {
                            type = t
                            if (!portEdited) port = (if (t == NetType.Ftp) tls.port else t.defaultPort).toString()
                            test = null
                        },
                        shape = SegmentedButtonDefaults.itemShape(i, NetType.entries.size),
                    ) { Text(t.label, maxLines = 1) }
                }
            }

            Field(name, { name = it }, "Name", placeholder = "Optional, e.g. Home NAS")
            if (type == NetType.WebDav) {
                Field(
                    url, { url = it; pinned = null; test = null }, "Server address",
                    placeholder = "https://cloud.example.com/remote.php/dav/files/me",
                    error = hostError, keyboard = KeyboardType.Uri,
                )
                Text(
                    "Nextcloud / ownCloud: …/remote.php/dav/files/<user>. Others: the WebDAV address, e.g. nas.local:5006/dav. " +
                        "Without http:// it connects with https://.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Field(
                    // Addresses never hold spaces; some keyboards add one after a period ("100. 124...").
                    host, { host = it.filterNot(Char::isWhitespace); pinned = null; test = null }, "Host or IP address", Modifier.weight(1f),
                    error = hostError, keyboard = KeyboardType.Uri,
                )
                Field(
                    port, { port = it.filter(Char::isDigit).take(5); portEdited = true }, "Port", Modifier.width(96.dp),
                    error = portError, keyboard = KeyboardType.Number,
                )
            }

            Field(
                altHost, { altHost = it.filterNot(Char::isWhitespace); test = null }, "Tailscale address",
                placeholder = "Optional",
                keyboard = KeyboardType.Uri,
            )
            Text(
                "Used when ${(dav?.host ?: host.trim()).ifBlank { "the host" }} can't be reached, e.g. 100.101.102.103 or nas.tail1234.ts.net",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (type == NetType.Ftp) {
                Text("Encryption", style = MaterialTheme.typography.labelLarge)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    FtpTls.entries.forEachIndexed { i, m ->
                        SegmentedButton(
                            selected = tls == m,
                            onClick = {
                                tls = m
                                pinned = null
                                if (!portEdited) port = m.port.toString()
                                test = null
                            },
                            shape = SegmentedButtonDefaults.itemShape(i, FtpTls.entries.size),
                        ) { Text(m.label, maxLines = 1) }
                    }
                }
            }

            if (plainText) {
                Text(
                    "Not encrypted: your password is sent in plain text",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (type == NetType.Smb) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Field(share, { share = it }, "Share", Modifier.weight(1f), placeholder = "Optional: pick from the server")
                    OutlinedButton(onClick = ::pickShare, enabled = test != TestState.Running) { Text("Pick a share") }
                }
                Field(domain, { domain = it }, "Domain or workgroup", placeholder = "Optional")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Connect as guest", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "No user name or password",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = guest, onCheckedChange = { guest = it })
                }
            }

            if (type == NetType.Sftp) {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SftpAuth.entries.forEachIndexed { i, a ->
                        SegmentedButton(
                            selected = auth == a,
                            onClick = { auth = a },
                            shape = SegmentedButtonDefaults.itemShape(i, SftpAuth.entries.size),
                        ) { Text(if (a == SftpAuth.Password) "Password" else "Private key") }
                    }
                }
            }

            val needsLogin = !(type == NetType.Smb && guest)
            if (needsLogin) {
                Field(
                    user, { user = it }, "User name",
                    placeholder = if (type == NetType.Ftp) "Leave empty for anonymous" else null, error = userError,
                )
                if (type != NetType.Sftp || auth == SftpAuth.Password) {
                    Field(
                        password, { password = it }, "Password",
                        placeholder = if (hadSecrets) "Unchanged" else null,
                        keyboard = KeyboardType.Password,
                        transformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailing = {
                            Tip(if (showPassword) "Hide password" else "Show password") {
                                IconButton(onClick = { showPassword = !showPassword }) {
                                    Icon(
                                        if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        if (showPassword) "Hide password" else "Show password",
                                    )
                                }
                            }
                        },
                    )
                } else {
                    OutlinedButton(onClick = { pickKey.launch(arrayOf("*/*")) }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.FileOpen, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(keyName?.let { "Key: $it" } ?: "Import a private key file")
                    }
                    if (keyError) {
                        Text("Import the private key file first", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    Field(
                        passphrase, { passphrase = it }, "Key passphrase",
                        placeholder = if (hadSecrets) "Unchanged, if the key has one" else "Leave empty if the key has none",
                        keyboard = KeyboardType.Password,
                        transformation = PasswordVisualTransformation(),
                    )
                }
            }

            Field(
                startPath, { startPath = it }, if (type == NetType.Smb) "Start folder in the share" else "Start folder",
                placeholder = "Optional, e.g. /Photos",
            )

            when (val t = test) {
                TestState.Running -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("Connecting…", style = MaterialTheme.typography.bodyMedium)
                }
                is TestState.Ok -> Text(
                    "Connected" + t.text.takeIf { it.isNotBlank() && it != "Connected" }?.let { " · $it" }.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                is TestState.Failed -> Text(t.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                null -> {}
            }

            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { runTest(false) },
                    enabled = test != TestState.Running,
                    modifier = Modifier.weight(1f),
                ) { Text("Test") }
                Button(onClick = ::save, enabled = test != TestState.Running, modifier = Modifier.weight(1f)) { Text("Save") }
            }
        }
    }

    trust?.let { (p, thenSave) ->
        AlertDialog(
            onDismissRequest = { trust = null },
            title = { Text(if (p.changed) "This server's key changed" else "Trust this server?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (p.changed) "The key ${p.host} presents is not the one you trusted before. That can mean the server was reinstalled, or that someone is intercepting the connection. Compare it with the key on the server before you trust it."
                        else "This is the first time you connect to ${p.host}. Compare this key with the one on your server, then trust it.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text("${p.keyType}\n${p.fingerprint}", style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    c.network.trust(p)
                    trust = null
                    runTest(thenSave)
                }) { Text(if (p.changed) "Trust new key" else "Trust") }
            },
            dismissButton = { TextButton(onClick = { trust = null }) { Text("Cancel") } },
        )
    }

    certTrust?.let { (p, thenSave) ->
        AlertDialog(
            onDismissRequest = { certTrust = null },
            title = { Text(if (p.changed) "This server's certificate changed" else "Trust this certificate?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (p.changed) "The certificate ${p.host} presents is not the one you trusted before. That can mean the certificate was renewed or the server reinstalled, or that someone is intercepting the connection. Compare it with the server's before you trust it."
                        else "${p.host} uses a certificate your phone doesn't recognize, which is normal for a NAS with its own certificate. Compare the fingerprint with the one the server shows, then trust it. Only this exact certificate will be accepted.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text("Subject", style = MaterialTheme.typography.labelMedium)
                    Text(p.subject, style = MaterialTheme.typography.bodyMedium)
                    Text("Expires", style = MaterialTheme.typography.labelMedium)
                    Text(java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(p.expires)), style = MaterialTheme.typography.bodyMedium)
                    Text("SHA-256 fingerprint", style = MaterialTheme.typography.labelMedium)
                    Text(p.fingerprint, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    pinned = p.fingerprint
                    certTrust = null
                    runTest(thenSave)
                }) { Text(if (p.changed) "Trust new certificate" else "Trust this certificate") }
            },
            dismissButton = { TextButton(onClick = { certTrust = null }) { Text("Cancel") } },
        )
    }

    shares?.let { list ->
        AlertDialog(
            onDismissRequest = { shares = null },
            title = { Text("Pick a share") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    list.forEach { s ->
                        TextButton(onClick = { share = s; shares = null }, modifier = Modifier.fillMaxWidth()) {
                            Text(s, Modifier.fillMaxWidth())
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { shares = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    error: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    transformation: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        isError = error,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = keyboard != KeyboardType.Uri),
        visualTransformation = transformation,
        trailingIcon = trailing,
        modifier = modifier.then(if (modifier == Modifier) Modifier.fillMaxWidth() else Modifier),
    )
}
