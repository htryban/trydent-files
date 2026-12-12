package com.trydent.files.core.net.sftp

import com.trydent.files.core.net.caseOnly
import com.trydent.files.core.net.NetConnection
import com.trydent.files.core.net.NetFileSystem
import com.trydent.files.core.net.NetProblem
import com.trydent.files.core.net.NetRoutes
import com.trydent.files.core.net.NetSecrets
import com.trydent.files.core.net.NetTestResult
import com.trydent.files.core.net.Providers
import com.trydent.files.core.net.SftpAuth
import com.trydent.files.core.vfs.Abortable
import com.trydent.files.core.vfs.Capability
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsException
import com.trydent.files.core.vfs.FsLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.schmizz.keepalive.KeepAliveProvider
import net.schmizz.sshj.DefaultConfig
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.sftp.FileMode
import net.schmizz.sshj.sftp.OpenMode
import net.schmizz.sshj.sftp.RemoteResourceInfo
import net.schmizz.sshj.sftp.Response
import net.schmizz.sshj.sftp.SFTPClient
import net.schmizz.sshj.sftp.SFTPException
import net.schmizz.sshj.userauth.UserAuthException
import net.schmizz.sshj.userauth.password.PasswordUtils
import java.io.BufferedOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.EnumSet

/**
 * An SFTP server (over SSH) as a file system. One SSH connection is reused; if it dropped, the
 * call that found out reconnects once and tries again. Host keys are checked against [hosts].
 */
class SftpFileSystem(
    override val connection: NetConnection,
    private val secrets: () -> NetSecrets?,
    private val hosts: KnownHosts,
    /** The address the server's key is stored under; differs from the connected host when testing a second address. */
    private val keyHost: String = connection.host,
) : NetFileSystem {
    override val id = connection.fsId
    override val label: String get() = connection.name
    override val capabilities = setOf(Capability.Posix, Capability.Chmod)
    override val rootPath = connection.rootPath
    override val isRemote = true

    private val lock = Any()
    private var ssh: SSHClient? = null
    private var sftp: SFTPClient? = null

    // ---- connection ----

    private fun client(): SFTPClient = synchronized(lock) {
        val s = sftp
        if (s != null && ssh?.isConnected == true && ssh?.isAuthenticated == true) s else connect()
    }

    private fun reset() = synchronized(lock) {
        runCatching { sftp?.close() }
        runCatching { ssh?.disconnect() }
        sftp = null; ssh = null
    }

    override fun close() = reset()

    private fun connect(): SFTPClient {
        Providers.install()
        reset()
        return NetRoutes.connecting(connection) { host -> connectTo(host) }
    }

    private fun connectTo(host: String): SFTPClient {
        reset()
        val verifier = hosts.Verifier(connection.id, keyHost)
        val config = DefaultConfig().apply { keepAliveProvider = KeepAliveProvider.KEEP_ALIVE }
        val c = SSHClient(config)
        try {
            c.connectTimeout = CONNECT_TIMEOUT
            c.timeout = IO_TIMEOUT
            c.addHostKeyVerifier(verifier)
            c.connect(host, connection.port)
            c.connection.keepAlive.keepAliveInterval = 30
            authenticate(c)
            val s = c.newSFTPClient()
            ssh = c; sftp = s
            return s
        } catch (e: Exception) {
            runCatching { c.disconnect() }
            throw verifier.problem ?: map(e)
        }
    }

    private fun authenticate(c: SSHClient) {
        val sec = secrets()
        val user = connection.username.ifBlank { throw NetProblem(connection.id, "Enter a user name") }
        if (connection.auth == SftpAuth.Key) {
            val key = sec?.privateKey ?: throw NetProblem(connection.id, "No private key is set for this connection")
            val finder = sec.passphrase?.takeIf { it.isNotEmpty() }?.let { PasswordUtils.createOneOff(it.toCharArray()) }
            val provider = try {
                c.loadKeys(key, null, finder)
            } catch (e: Exception) {
                throw NetProblem(connection.id, "Couldn't read the private key: ${e.message ?: "unknown format"}", e)
            }
            c.authPublickey(user, provider)
        } else {
            c.authPassword(user, sec?.password.orEmpty())
        }
    }

    private fun map(e: Throwable): FsException = when (e) {
        is FsException -> e
        is UserAuthException -> NetProblem(
            connection.id,
            if (connection.auth == SftpAuth.Key) "The server didn't accept the key or its passphrase" else "Wrong user name or password",
            e,
        )
        is ConnectException, is NoRouteToHostException, is UnknownHostException, is SocketTimeoutException ->
            NetProblem(connection.id, "Can't reach ${NetRoutes.current(connection)}", e)
        is SFTPException -> when (e.statusCode) {
            Response.StatusCode.NO_SUCH_FILE, Response.StatusCode.NO_SUCH_PATH -> FsException("Not found", e)
            Response.StatusCode.PERMISSION_DENIED -> FsException("Access denied", e)
            else -> FsException(e.message ?: "The server refused", e)
        }
        is IOException -> if (ssh?.isConnected == false || sftp == null) {
            NetProblem(connection.id, "Can't reach ${NetRoutes.current(connection)}: ${e.message ?: "connection lost"}", e)
        } else FsException(e.message ?: "Connection problem", e)
        else -> FsException(e.message ?: e.javaClass.simpleName, e)
    }

    /** Runs [block] on the connection; reconnects once if it had dropped. */
    private suspend fun <T> io(block: (SFTPClient) -> T): T = withContext(Dispatchers.IO) {
        var used: SFTPClient? = null
        try {
            block(client().also { used = it })
        } catch (e: Exception) {
            if (e is FsException) throw e
            if (e is IOException && e !is SFTPException) {
                // Several operations can fail on the same dropped connection at once: only the one whose
                // client is still current resets it; the rest retry on the new connection.
                synchronized(lock) { if (used == null || sftp === used) reset() }
                try { block(client()) } catch (e2: Exception) { throw map(e2) }
            } else throw map(e)
        }
    }

    override suspend fun test(): NetTestResult = withContext(Dispatchers.IO) {
        reset()
        val s = try { connect() } catch (e: Exception) { throw map(e) }
        val home = runCatching { s.canonicalize(".") }.getOrNull()
        NetTestResult(ssh?.transport?.serverVersion ?: "Connected", home)
    }

    // ---- reading ----

    override suspend fun list(path: String): List<FileItem> = io { s ->
        s.ls(path).filter { it.name != "." && it.name != ".." }.map { item(s, it) }
    }

    override suspend fun stat(path: String): FileItem = io { s ->
        val a = s.lstat(path)
        build(s, path, a)
    }

    override suspend fun exists(path: String): Boolean = io { s -> s.statExistence(path) != null }

    override suspend fun details(path: String): Map<String, String> = buildMap {
        put("Server", "${NetRoutes.current(connection)}:${connection.port}")
        ssh?.transport?.serverVersion?.let { put("Software", it) }
        put("Protocol", "SFTP over SSH")
    }

    override suspend fun openInput(path: String): InputStream = io { s ->
        val f = s.open(path)
        val input = f.ReadAheadRemoteFileInputStream(READ_AHEAD)
        object : FilterInputStream(input) {
            override fun close() {
                try { super.close() } finally { runCatching { f.close() } }
            }
        }
    }

    override suspend fun openInput(path: String, offset: Long): InputStream = io { s ->
        val f = s.open(path)
        val input = f.ReadAheadRemoteFileInputStream(READ_AHEAD, offset)
        object : FilterInputStream(input) {
            override fun close() {
                try { super.close() } finally { runCatching { f.close() } }
            }
        }
    }

    override suspend fun openOutput(path: String): OutputStream = io { s ->
        val f = s.open(path, EnumSet.of(OpenMode.WRITE, OpenMode.CREAT, OpenMode.TRUNC))
        val out = BufferedOutputStream(f.RemoteFileOutputStream(0, WRITE_AHEAD), 64 * 1024)
        object : OutputStream(), Abortable {
            private var done = false
            override fun write(b: Int) = out.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun flush() = out.flush()
            override fun close() {
                if (done) return
                done = true
                try { out.close() } finally { runCatching { f.close() } }
            }
            override fun abort() {
                if (done) return
                done = true
                runCatching { f.close() }
                runCatching { s.rm(path) }
            }
        }
    }

    // ---- changing ----

    override suspend fun mkdir(path: String) = io { s -> s.mkdir(path) }

    override suspend fun createFile(path: String) = io { s ->
        if (s.statExistence(path) != null) throw FsException("“${path.substringAfterLast('/')}” already exists")
        s.open(path, EnumSet.of(OpenMode.WRITE, OpenMode.CREAT, OpenMode.EXCL)).close()
    }

    override suspend fun delete(path: String) = io { s -> remove(s, path) }

    private fun remove(s: SFTPClient, path: String) {
        val a = s.lstat(path)
        if (a.type == FileMode.Type.DIRECTORY) {
            s.ls(path).forEach { if (it.name != "." && it.name != "..") remove(s, it.path) }
            s.rmdir(path)
        } else {
            s.rm(path)
        }
    }

    override suspend fun rename(path: String, newName: String): String = io { s ->
        val dst = path.substringBeforeLast('/', "").let { "$it/$newName" }
        val taken = if (caseOnly(path, dst)) {
            // A case-insensitive server reports the file itself under the new name: only an entry with exactly
            // that name is in the way.
            s.ls(path.substringBeforeLast('/', "").ifEmpty { "/" }).any { it.name == newName }
        } else s.statExistence(dst) != null
        if (taken) throw FsException("“$newName” already exists")
        s.rename(path, dst)
        dst
    }

    override suspend fun move(src: String, dst: String): Boolean = io { s ->
        if (s.statExistence(dst) != null) throw FsException("“${dst.substringAfterLast('/')}” already exists")
        try { s.rename(src, dst); true } catch (e: SFTPException) { false }
    }

    override suspend fun chmod(path: String, mode: Int) = io { s -> s.chmod(path, mode and 0xFFF) }

    override suspend fun setModified(path: String, millis: Long): Boolean = io { s ->
        val secs = millis / 1000
        s.setattr(path, net.schmizz.sshj.sftp.FileAttributes.Builder().withAtimeMtime(secs, secs).build())
        true
    }

    // ---- items ----

    private fun item(s: SFTPClient, r: RemoteResourceInfo) = build(s, r.path, r.attributes)

    private fun build(s: SFTPClient, path: String, a: net.schmizz.sshj.sftp.FileAttributes): FileItem {
        val link = a.type == FileMode.Type.SYMLINK
        var dir = a.type == FileMode.Type.DIRECTORY
        var size = a.size
        var target: String? = null
        if (link) {
            target = runCatching { s.readlink(path) }.getOrNull()
            runCatching { s.stat(path) }.getOrNull()?.let { t ->
                dir = t.type == FileMode.Type.DIRECTORY
                size = t.size
            }
        }
        return FileItem(
            location = FsLocation(id, path),
            isDirectory = dir,
            size = if (dir) 0 else size,
            lastModified = a.mtime * 1000,
            isSymlink = link,
            linkTarget = target,
            mode = a.mode.mask,
            uid = a.uid,
            gid = a.gid,
        )
    }

    private companion object {
        const val CONNECT_TIMEOUT = 8_000
        const val IO_TIMEOUT = 30_000
        const val READ_AHEAD = 16
        const val WRITE_AHEAD = 16
    }
}
