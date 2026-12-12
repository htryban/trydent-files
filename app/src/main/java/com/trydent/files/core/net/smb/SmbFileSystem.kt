package com.trydent.files.core.net.smb

import com.trydent.files.core.net.caseOnly
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mserref.NtStatus
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.protocol.commons.EnumWithValue
import com.hierynomus.protocol.transport.TransportException
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.common.SMBRuntimeException
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.rapid7.client.dcerpc.mssrvs.ServerService
import com.rapid7.client.dcerpc.Interface
import com.rapid7.client.dcerpc.transport.SMBTransport
import com.rapid7.helper.smbj.io.SMB2Exception
import com.rapid7.helper.smbj.share.NamedPipe
import com.hierynomus.smbj.share.PipeShare
import android.util.Log
import com.trydent.files.BuildConfig
import com.trydent.files.core.net.NetConnection
import com.trydent.files.core.net.NetFileSystem
import com.trydent.files.core.net.NetProblem
import com.trydent.files.core.net.NetRoutes
import com.trydent.files.core.net.NetSecrets
import com.trydent.files.core.net.NetTestResult
import com.trydent.files.core.net.Providers
import com.trydent.files.core.vfs.Abortable
import com.trydent.files.core.vfs.BlockInput
import com.trydent.files.core.vfs.Capability
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsException
import com.trydent.files.core.vfs.FsLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.EOFException
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.EnumSet
import java.util.concurrent.TimeUnit

/**
 * An SMB server as a file system. With no share chosen, "/" lists the server's shares and paths
 * read "/<share>/dir/file"; with one, "/" is that share's root. One connection and session are
 * reused, and a call that finds them dropped reconnects once and tries again.
 */
class SmbFileSystem(
    override val connection: NetConnection,
    private val secrets: () -> NetSecrets?,
) : NetFileSystem {
    override val id = connection.fsId
    override val label: String get() = connection.name
    override val capabilities = emptySet<Capability>()
    override val rootPath = connection.rootPath
    override val isRemote = true

    private val lock = Any()
    private var client: SMBClient? = null
    private var conn: Connection? = null
    private var session: Session? = null
    private val shares = HashMap<String, DiskShare>()

    private val fixedShare get() = connection.share?.takeIf { it.isNotBlank() }

    // ---- connection ----

    private fun session(): Session = synchronized(lock) {
        val s = session
        if (s != null && conn?.isConnected == true) s else connect()
    }

    private fun connect(): Session {
        Providers.install()
        reset()
        return NetRoutes.connecting(connection) { host -> connectTo(host) }
    }

    private fun connectTo(host: String): Session {
        reset()
        reachable(host)
        val c = SMBClient(
            SmbConfig.builder()
                // Requests time out after 30 s. No socket timeout: smbj's reader thread stops for good on
                // any read error, so a socket timeout killed every connection left idle for 30 s and the
                // next request then waited out its own 30 s before reconnecting.
                .withTimeout(30, TimeUnit.SECONDS)
                // smbj caches folder listings under directory leases (on by default). The server only
                // breaks those for changes made over SMB, so files changed on the NAS itself never showed.
                .withDirectoryLeasingEnabled(false)
                .withMultiProtocolNegotiate(true)
                .build(),
        )
        try {
            val cn = c.connect(host, connection.port)
            val sec = secrets()
            val ctx = when {
                connection.guest -> AuthenticationContext.guest()
                else -> AuthenticationContext(
                    connection.username, (sec?.password ?: "").toCharArray(), connection.domain.ifBlank { null },
                )
            }
            val s = cn.authenticate(ctx)
            client = c; conn = cn; session = s
            return s
        } catch (e: Exception) {
            runCatching { c.close() }
            throw e
        }
    }

    /** A quick TCP check, so an unreachable host fails in 8 s with a clear message. */
    private fun reachable(host: String) {
        Socket().use { it.connect(InetSocketAddress(host, connection.port), CONNECT_TIMEOUT) }
    }

    /** Goes up with every [reset]: an operation only tears down the session it failed on, not a newer one. */
    @Volatile private var generation = 0

    private fun reset() = synchronized(lock) {
        generation++
        shares.values.forEach { runCatching { it.close() } }
        shares.clear()
        runCatching { session?.close() }
        runCatching { conn?.close() }
        runCatching { client?.close() }
        session = null; conn = null; client = null
    }

    override fun close() = reset()

    private fun diskShare(name: String): DiskShare = synchronized(lock) {
        val s = session()
        val cached = shares[name]
        if (cached != null && cached.isConnected) return cached
        (s.connectShare(name) as? DiskShare ?: throw FsException("“$name” isn't a file share")).also { shares[name] = it }
    }

    private fun dropped(e: Exception): Boolean = when (e) {
        is SMBApiException -> e.status in DROPPED
        is TransportException, is SocketException, is EOFException -> true
        is IOException -> e !is SMBApiException
        // smbj's own "DiskShare has already been closed": the tree or session went away under us.
        is SMBRuntimeException -> e.cause is TransportException || e.message?.contains("closed", ignoreCase = true) == true
        else -> e.cause is TransportException
    }

    private fun map(e: Throwable): FsException = when (e) {
        is FsException -> e
        is SMBApiException -> when (e.status) {
            NtStatus.STATUS_LOGON_FAILURE, NtStatus.STATUS_ACCOUNT_DISABLED, NtStatus.STATUS_LOGON_TYPE_NOT_GRANTED,
            -> NetProblem(connection.id, "Wrong user name or password", e)
            NtStatus.STATUS_ACCESS_DENIED -> FsException("Access denied", e)
            NtStatus.STATUS_OBJECT_NAME_NOT_FOUND, NtStatus.STATUS_OBJECT_PATH_NOT_FOUND, NtStatus.STATUS_NO_SUCH_FILE -> FsException("Not found", e)
            NtStatus.STATUS_BAD_NETWORK_NAME -> NetProblem(connection.id, "This server has no share with that name", e)
            NtStatus.STATUS_OBJECT_NAME_COLLISION -> FsException("That name already exists", e)
            NtStatus.STATUS_SHARING_VIOLATION -> FsException("The file is in use on the server", e)
            NtStatus.STATUS_DIRECTORY_NOT_EMPTY -> FsException("The folder isn't empty", e)
            NtStatus.STATUS_DISK_FULL -> FsException("The server's disk is full", e)
            else -> FsException(e.message ?: "The server refused (${e.status})", e)
        }
        is ConnectException, is NoRouteToHostException, is UnknownHostException, is SocketTimeoutException ->
            NetProblem(connection.id, "Can't reach ${NetRoutes.current(connection)}", e)
        is TransportException, is SocketException, is EOFException ->
            NetProblem(connection.id, "Lost the connection to ${NetRoutes.current(connection)}", e)
        else -> e.cause?.takeIf { it !== e && (it is TransportException || it is SMBApiException) }?.let(::map)
            ?: FsException(e.message ?: e.javaClass.simpleName, e)
    }

    /** Runs [block] on the open connection; reconnects once if it had dropped. */
    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) {
        val started = generation
        try {
            block()
        } catch (e: Exception) {
            if (e is FsException) throw e
            if (dropped(e)) {
                // Several operations can fail on the same dropped session at once: the first one resets it,
                // the rest retry on the new one instead of tearing that down too.
                synchronized(lock) { if (generation == started) reset() }
                try { block() } catch (e2: Exception) { throw map(e2) }
            } else throw map(e)
        }
    }

    override suspend fun test(): NetTestResult = withContext(Dispatchers.IO) {
        try {
            reset()
            session()
            val dialect = conn?.negotiatedProtocol?.dialect?.toString()?.removePrefix("SMB_")?.replace('_', '.')
            fixedShare?.let { diskShare(it) }
            NetTestResult(dialect?.let { "SMB $it" } ?: "Connected")
        } catch (e: Exception) { throw map(e) }
    }

    /**
     * The server's disk shares, without IPC$ and the hidden admin ones. The srvsvc pipe is closed
     * after each listing: left open (as the library's own transport factory leaves it), each listing
     * holds one of the server's pipe instances until the session ends, and once they're gone an
     * open waits ("pipe not available") for a minute and more.
     */
    private fun shareNames(): List<String> {
        val started = System.currentTimeMillis()
        val s = session()
        val ipc = s.connectShare("IPC$") as? PipeShare ?: throw FsException("The server has no IPC$ share")
        var attempt = 0
        var opened: NamedPipe? = null
        while (opened == null) {
            try {
                opened = NamedPipe(s, ipc, "srvsvc")
            } catch (e: SMB2Exception) {
                // Busy for a moment (a server starting its RPC helper): a few short retries, not the library's minute and a half.
                if (e.status != NtStatus.STATUS_PIPE_NOT_AVAILABLE || ++attempt >= 6) throw e
                Thread.sleep(500L * attempt)
            }
        }
        val pipe: NamedPipe = opened
        try {
            val transport = SMBTransport(pipe)
            transport.bind(Interface.SRVSVC_V3_0, Interface.NDR_32BIT_V2)
            return ServerService(transport).shares1
                .filter { (it.type and 0xFF) == 0 && !it.netName.endsWith("$") }
                .map { it.netName }
                .sortedBy { it.lowercase() }
        } finally {
            runCatching { pipe.close() }
            if (BuildConfig.DEBUG) Log.d("TrydentSmb", "shares of ${connection.host}: ${System.currentTimeMillis() - started} ms, $attempt retries")
        }
    }

    // ---- paths ----

    private class Target(val share: String?, val rel: String)

    /** Splits an app path into the share and the path inside it ('\\'-separated, no leading slash, names as [SmbNames] stores them). */
    private fun target(path: String): Target {
        val p = path.trim('/')
        val fixed = fixedShare
        if (fixed != null) return Target(fixed, SmbNames.encodePath(p))
        if (p.isEmpty()) return Target(null, "")
        return Target(p.substringBefore('/'), SmbNames.encodePath(p.substringAfter('/', "")))
    }

    private fun needShare(t: Target): String = t.share ?: throw FsException("Open a share first")

    private fun child(parent: String, name: String) = if (parent.endsWith("/")) parent + name else "$parent/$name"

    // ---- reading ----

    override suspend fun list(path: String): List<FileItem> = io {
        val t = target(path)
        if (t.share == null) {
            shareNames().map { FileItem(FsLocation(id, "/$it"), true, 0, 0) }
        } else {
            diskShare(t.share).list(t.rel).filter { it.fileName != "." && it.fileName != ".." }.map { e ->
                FileItem(
                    location = FsLocation(id, child(path.trimEnd('/').ifEmpty { "/" }, SmbNames.decode(e.fileName))),
                    isDirectory = EnumWithValue.EnumUtils.isSet(e.fileAttributes, FileAttributes.FILE_ATTRIBUTE_DIRECTORY),
                    size = e.endOfFile,
                    lastModified = maxOf(e.changeTime.toEpochMillis(), e.lastWriteTime.toEpochMillis()),
                )
            }
        }
    }

    override suspend fun stat(path: String): FileItem = io {
        val t = target(path)
        val loc = FsLocation(id, path)
        if (t.share == null || t.rel.isEmpty()) return@io FileItem(loc, true, 0, 0)
        val info = diskShare(t.share).getFileInformation(t.rel)
        FileItem(
            location = loc,
            isDirectory = info.standardInformation.isDirectory,
            size = info.standardInformation.endOfFile,
            lastModified = maxOf(info.basicInformation.changeTime.toEpochMillis(), info.basicInformation.lastWriteTime.toEpochMillis()),
        )
    }

    override suspend fun exists(path: String): Boolean = io {
        val t = target(path)
        if (t.share == null) return@io true
        // A top-level name is a share: it exists only if the server has one by that name. (This said yes to
        // anything, so a backup could be pointed at "/<name>", a folder that can never be made.)
        if (t.rel.isEmpty()) return@io fixedShare != null || shareNames().any { it.equals(t.share, ignoreCase = true) }
        val s = diskShare(t.share)
        s.fileExists(t.rel) || s.folderExists(t.rel)
    }

    override suspend fun details(path: String): Map<String, String> = io {
        buildMap {
            put("Server", "${NetRoutes.current(connection)}:${connection.port}")
            target(path).share?.let { put("Share", it) }
            conn?.negotiatedProtocol?.dialect?.let { put("SMB version", it.toString().removePrefix("SMB_").replace('_', '.')) }
        }
    }

    override suspend fun openInput(path: String): InputStream = io {
        val t = target(path)
        val f = diskShare(needShare(t)).openFile(
            t.rel, EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null,
        )
        object : FilterInputStream(f.inputStream) {
            override fun close() {
                try { super.close() } finally { runCatching { f.close() } }
            }
        }
    }

    override suspend fun openInput(path: String, offset: Long): InputStream = io {
        val t = target(path)
        val f = diskShare(needShare(t)).openFile(
            t.rel, EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null,
        )
        // smbj's own stream always starts at 0; positional reads start anywhere.
        BlockInput(offset, onClose = { runCatching { f.close() } }) { buf, pos -> f.read(buf, pos, 0, buf.size) }
    }

    override suspend fun openOutput(path: String): OutputStream = io {
        val t = target(path)
        val share = diskShare(needShare(t))
        val f = share.openFile(
            t.rel, EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.DELETE), null, SMB2ShareAccess.ALL,
            SMB2CreateDisposition.FILE_OVERWRITE_IF, null,
        )
        val out = f.outputStream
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
                runCatching { share.rm(t.rel) }
            }
        }
    }

    override suspend fun setModified(path: String, millis: Long): Boolean = io {
        val t = target(path)
        if (t.share == null || t.rel.isEmpty()) return@io false
        val share = diskShare(t.share)
        val f = share.openFile(
            t.rel, EnumSet.of(AccessMask.FILE_WRITE_ATTRIBUTES), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null,
        )
        try {
            val dont = com.hierynomus.msfscc.fileinformation.FileBasicInformation.DONT_SET
            f.setFileInformation(
                com.hierynomus.msfscc.fileinformation.FileBasicInformation(
                    dont, dont, com.hierynomus.msdtyp.FileTime.ofEpochMillis(millis), dont, 0L,
                ),
            )
            true
        } finally { runCatching { f.close() } }
    }

    // ---- changing ----

    override suspend fun mkdir(path: String) = io {
        val t = target(path)
        if (t.rel.isEmpty()) throw FsException("“${t.share}” would be a share, and shares are made on the server: pick a folder inside one of its shares")
        diskShare(needShare(t)).mkdir(t.rel)
    }

    override suspend fun createFile(path: String) = io {
        val t = target(path)
        if (t.rel.isEmpty()) throw FsException("Open a share first")
        diskShare(needShare(t)).openFile(
            t.rel, EnumSet.of(AccessMask.GENERIC_WRITE), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_CREATE, null,
        ).close()
    }

    override suspend fun delete(path: String) = io {
        val t = target(path)
        if (t.rel.isEmpty()) throw FsException("A share can only be removed on the server")
        val s = diskShare(needShare(t))
        if (s.folderExists(t.rel)) s.rmdir(t.rel, true) else s.rm(t.rel)
    }

    override suspend fun rename(path: String, newName: String): String {
        val dst = path.trimEnd('/').substringBeforeLast('/', "").let { child(it.ifEmpty { "/" }, newName) }
        if (!renameTo(path, dst)) throw FsException("Can't rename here")
        return dst
    }

    override suspend fun move(src: String, dst: String): Boolean = renameTo(src, dst)

    /** Renames [src] to [dst] on the server; false if they're on different shares. */
    private suspend fun renameTo(src: String, dst: String): Boolean = io {
        val a = target(src); val b = target(dst)
        if (a.share == null || a.rel.isEmpty() || a.share != b.share) return@io false
        val s = diskShare(a.share)
        val taken = if (caseOnly(src, dst)) {
            // On a case-insensitive share the "existing" item is this one: only a separate item with exactly
            // the new name (a case-sensitive share) is in the way.
            val name = b.rel.substringAfterLast('\\')
            s.list(b.rel.substringBeforeLast('\\', "")).any { it.fileName == name }
        } else s.fileExists(b.rel) || s.folderExists(b.rel)
        if (taken) throw FsException("“${dst.substringAfterLast('/')}” already exists")
        val dir = s.folderExists(a.rel)
        val entry = s.open(
            a.rel, EnumSet.of(AccessMask.DELETE), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN,
            if (dir) EnumSet.of(SMB2CreateOptions.FILE_DIRECTORY_FILE) else EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE),
        )
        entry.use { it.rename(b.rel) }
        true
    }

    private companion object {
        const val CONNECT_TIMEOUT = 8_000
        val DROPPED = setOf(
            NtStatus.STATUS_USER_SESSION_DELETED, NtStatus.STATUS_NETWORK_NAME_DELETED,
            NtStatus.STATUS_CONNECTION_DISCONNECTED, NtStatus.STATUS_NETWORK_SESSION_EXPIRED,
        )
    }
}
