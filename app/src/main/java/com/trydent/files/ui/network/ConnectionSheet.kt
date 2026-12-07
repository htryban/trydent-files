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
import com.trydent.files.core.net.HostKeyProblem
import com.trydent.files.core.net.NetConnection
import com.trydent.files.core.net.NetSecrets
import com.trydent.files.core.net.NetType
import com.trydent.files.core.net.SftpAuth
import com.trydent.files.ui.components.AppBottomSheet
import kotlinx.coroutines.launch

/** What a discovered server fills in on the add screen. */
data class ConnectionPrefill(val type: NetType, val host: String, val name: String, val port: Int)

private sealed interface TestState {
    data object Running : TestState
    data class Ok(val text: String) : TestState
    data class Failed(val text: String) : TestState
}

/**
 * Add or edit a connection. [initial] is the connection being edited; [prefill] seeds a new one.
 * "Test" connects for real (SFTP asks to trust the server's key); "Save" stores it and calls [onSaved].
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

    var test by remember { mutableStateOf<TestState?>(null) }
    var trust by remember { mutableStateOf<Pair<HostKeyProblem, Boolean>?>(null) }
    var shares by remember { mutableStateOf<List<String>?>(null) }
    var checked by remember { mutableStateOf(false) }

    val portNumber = port.trim().toIntOrNull()
    val hostError = checked && (host.isBlank() || host.any { it.isWhitespace() })
    val portError = checked && (portNumber == null || portNumber !in 1..65535)
    val userError = checked && type == NetType.Sftp && user.isBlank()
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
        name = name.trim().ifBlank { host.trim() },
        host = host.trim(),
        port = portNumber ?: type.defaultPort,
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
        val hostOk = host.isNotBlank() && host.none { it.isWhitespace() }
        val portOk = portNumber != null && portNumber in 1..65535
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
                val r = c.network.test(draft(), entered())
                if (type == NetType.Sftp && startPath.isBlank() && r.homeDir != null && r.homeDir != "/") startPath = r.homeDir
                test = TestState.Ok(r.summary)
                if (thenSave) doSave()
            } catch (e: HostKeyProblem) {
                test = null
                trust = e to thenSave
            } catch (e: Exception) {
                test = TestState.Failed(e.message ?: "Couldn't connect")
            }
        }
    }

    fun save() {
        if (!valid()) return
        if (type == NetType.Sftp && !c.network.hostKeys.isKnown(host.trim(), portNumber ?: 22)) runTest(true)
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
                            if (!portEdited) port = t.defaultPort.toString()
                            test = null
                        },
                        shape = SegmentedButtonDefaults.itemShape(i, NetType.entries.size),
                    ) { Text(if (t == NetType.Smb) "SMB (Windows, NAS)" else "SFTP (SSH)") }
                }
            }

            Field(name, { name = it }, "Name", placeholder = "Optional, e.g. Home NAS")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Field(
                    host, { host = it; test = null }, "Host or IP address", Modifier.weight(1f),
                    error = hostError, keyboard = KeyboardType.Uri,
                )
                Field(
                    port, { port = it.filter(Char::isDigit).take(5); portEdited = true }, "Port", Modifier.width(96.dp),
                    error = portError, keyboard = KeyboardType.Number,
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
                Field(user, { user = it }, "User name", error = userError)
                if (type == NetType.Smb || auth == SftpAuth.Password) {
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
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        visualTransformation = transformation,
        trailingIcon = trailing,
        modifier = modifier.then(if (modifier == Modifier) Modifier.fillMaxWidth() else Modifier),
    )
}
