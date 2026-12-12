package com.trydent.files.core.net

import android.content.Context
import com.trydent.files.core.net.ftp.FtpFileSystem
import com.trydent.files.core.net.sftp.KnownHosts
import com.trydent.files.core.net.sftp.SftpFileSystem
import com.trydent.files.core.net.smb.SmbFileSystem
import com.trydent.files.core.net.webdav.WebDavFileSystem
import com.trydent.files.core.vfs.FileSystems
import com.trydent.files.core.vfs.FsLocation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Saved SMB and SFTP connections. The list is a JSON file read at startup, and one file system
 * per connection is registered then; each connects on first use. Secrets are in [NetSecretStore].
 */
class NetworkConnections(context: Context, private val fss: FileSystems, private val scope: CoroutineScope) {
    val discovery = Discovery(context)
    val hostKeys = KnownHosts(File(context.filesDir, "known_hosts"))
    private val secrets = NetSecretStore(context)
    private val file = File(context.filesDir, "network-connections.json")
    // Before the connections below: they're read from it as the object is made.
    private val store = SafeFile(file)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val listSerializer = ListSerializer(NetConnection.serializer())

    private val _connections = MutableStateFlow(read())
    val connections: StateFlow<List<NetConnection>> = _connections.asStateFlow()

    init {
        _connections.value.forEach { fss.register(make(it)) }
    }

    fun find(id: String): NetConnection? = _connections.value.firstOrNull { it.id == id }

    /** Where browsing a connection starts. */
    fun home(c: NetConnection) = FsLocation(c.fsId, c.rootPath)

    fun newId(): String = UUID.randomUUID().toString().take(8)

    fun hasSecrets(id: String): NetSecrets? = secrets.get(id)

    /**
     * Adds or updates a connection. [newSecrets] replaces what's stored when given; fields left
     * null in it keep their stored value.
     */
    suspend fun save(c: NetConnection, newSecrets: NetSecrets? = null) {
        withContext(Dispatchers.IO) {
            if (newSecrets != null) {
                val old = secrets.get(c.id)
                secrets.set(
                    c.id,
                    NetSecrets(
                        password = newSecrets.password ?: old?.password,
                        privateKey = newSecrets.privateKey ?: old?.privateKey,
                        passphrase = newSecrets.passphrase ?: old?.passphrase,
                    ),
                )
            }
        }
        val old = find(c.id)
        _connections.update { list -> if (old == null) list + c else list.map { if (it.id == c.id) c else it } }
        write()
        (old?.let { fss.find(it.fsId) } as? NetFileSystem)?.close()
        if (old != null && old.fsId != c.fsId) fss.unregister(old.fsId)
        fss.register(make(c))
    }

    /** Forgets a connection, its saved secrets, and closes its sockets. Nothing on the server changes. */
    suspend fun remove(id: String) {
        val c = find(id) ?: return
        _connections.update { list -> list.filterNot { it.id == id } }
        write()
        (fss.find(c.fsId) as? NetFileSystem)?.close()
        fss.unregister(c.fsId)
        withContext(Dispatchers.IO) { secrets.remove(id) }
    }

    /** Connections without any secrets, for a settings export. */
    fun exportable(): List<NetConnection> = _connections.value

    /** Adds connections from a settings import (ones already here are kept). Passwords must be entered again. */
    fun import(list: List<NetConnection>) {
        val fresh = list.filter { n -> _connections.value.none { it.id == n.id || (it.type == n.type && it.host == n.host && it.port == n.port && it.username == n.username && it.share == n.share) } }
        if (fresh.isEmpty()) return
        _connections.update { it + fresh }
        write()
        fresh.forEach { fss.register(make(it)) }
    }

    /** Trusts an SSH server's key after the user compared its fingerprint. */
    fun trust(p: HostKeyProblem) = hostKeys.trust(p)

    /** Connects with a draft connection and reports what it found; throws what a later browse would. */
    suspend fun test(draft: NetConnection, entered: NetSecrets?): NetTestResult {
        val fs = temp(draft, entered)
        try { return fs.test() } finally { fs.close() }
    }

    /** The disk shares a server offers, for the share picker. */
    suspend fun listShares(draft: NetConnection, entered: NetSecrets?): List<String> {
        val fs = temp(draft.copy(share = null, startPath = ""), entered)
        try { return fs.list("/").map { it.name } } finally { fs.close() }
    }

    /** Tests only the second address of [draft], as its own server; SFTP still checks the key stored for the main address. */
    suspend fun testAlt(draft: NetConnection, entered: NetSecrets?): NetTestResult {
        val alt = draft.copy(host = draft.altHost.trim(), altHost = "")
        val fs = temp(alt, entered, keyHost = draft.host)
        try { return fs.test() } finally { fs.close() }
    }

    private fun temp(c: NetConnection, entered: NetSecrets?, keyHost: String = c.host): NetFileSystem {
        val stored = secrets.get(c.id)
        val merged = NetSecrets(
            password = entered?.password ?: stored?.password,
            privateKey = entered?.privateKey ?: stored?.privateKey,
            passphrase = entered?.passphrase ?: stored?.passphrase,
        )
        return makeWith(c, keyHost) { merged }
    }

    private fun make(c: NetConnection): NetFileSystem = makeWith(c) { secrets.get(c.id) }

    private fun makeWith(c: NetConnection, keyHost: String = c.host, s: () -> NetSecrets?): NetFileSystem = when (c.type) {
        NetType.Smb -> SmbFileSystem(c, s)
        NetType.Sftp -> SftpFileSystem(c, s, hostKeys, keyHost)
        NetType.WebDav -> WebDavFileSystem(c, s)
        NetType.Ftp -> FtpFileSystem(c, s)
    }

    private fun read(): List<NetConnection> = store.read { json.decodeFromString(listSerializer, it) }.orEmpty()

    private val writer = Dispatchers.IO.limitedParallelism(1)

    private fun write() {
        scope.launch(writer) {
            runCatching { store.write(json.encodeToString(listSerializer, _connections.value)) }
                .onFailure { com.trydent.files.core.diag.DiagLog.e("TFNet", "couldn't save connections", it) }
        }
    }
}
