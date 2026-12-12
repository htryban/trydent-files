package com.trydent.files.core.net.ftp

import com.trydent.files.core.net.caseOnly
import com.trydent.files.core.net.FtpTls
import com.trydent.files.core.net.NetConnection
import com.trydent.files.core.net.NetFileSystem
import com.trydent.files.core.net.NetProblem
import com.trydent.files.core.net.NetRoutes
import com.trydent.files.core.net.NetSecrets
import com.trydent.files.core.net.NetTestResult
import com.trydent.files.core.net.PinnedTrust
import com.trydent.files.core.net.Providers
import com.trydent.files.core.vfs.Abortable
import com.trydent.files.core.vfs.Capability
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsException
import com.trydent.files.core.vfs.FsLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPConnectionClosedException
import org.apache.commons.net.ftp.FTPFile
import org.apache.commons.net.ftp.FTPReply
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Calendar
import kotlin.math.abs
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * An FTP or FTPS server as a file system (commons-net). FTP can't run two transfers on one control
 * connection, so a small pool of logged-in connections is kept: browsing works while a file streams.
 * A connection that went stale (idle timeout) is replaced and the call retried once.
 */
class FtpFileSystem(
    override val connection: NetConnection,
    private val secrets: () -> NetSecrets?,
) : NetFileSystem {
    override val id = connection.fsId
    override val label: String get() = connection.name
    override val capabilities = emptySet<Capability>()
    override val rootPath = connection.rootPath
    override val isRemote = true

    private class Conn(val ftp: FTPClient, val mlsd: Boolean) {
        var idleSince = 0L
    }

    private val trust = PinnedTrust(connection.id, connection.host, connection.port, connection.pinnedCert)
    private val idle = ArrayDeque<Conn>()
    /** Connections in use at once; many servers allow only a few per address. */
    private val permits = Semaphore(MAX_CONNECTIONS)

    // ---- connections ----

    private fun open(): Conn = NetRoutes.connecting(connection) { host -> openTo(host) }

    private fun openTo(host: String): Conn {
        Providers.install()
        val secure = connection.tls != FtpTls.None
        val ftp = if (secure) FtpsClient(connection.tls == FtpTls.Implicit, trust.sslContext(), trust, host, connection.port) else FTPClient()
        try {
            ftp.connectTimeout = CONNECT_TIMEOUT
            ftp.defaultTimeout = IO_TIMEOUT
            ftp.controlEncoding = "UTF-8"
            ftp.setDataTimeout(Duration.ofMillis(IO_TIMEOUT.toLong()))
            ftp.bufferSize = 64 * 1024
            ftp.setControlKeepAliveTimeout(Duration.ofSeconds(30))
            ftp.connect(host, connection.port)
            if (!FTPReply.isPositiveCompletion(ftp.replyCode)) {
                throw NetProblem(connection.id, "The server refused the connection: ${text(ftp)}")
            }
            ftp.soTimeout = IO_TIMEOUT
            if (ftp is FtpsClient) {
                ftp.execPBSZ(0)
                ftp.execPROT("P")
            }
            val user = connection.username.trim()
            val ok = if (user.isEmpty()) ftp.login("anonymous", "anonymous@") else ftp.login(user, secrets()?.password.orEmpty())
            if (!ok) {
                throw NetProblem(
                    connection.id,
                    if (user.isEmpty()) "This server doesn't allow anonymous login: enter a user name and password"
                    else if (ftp.replyCode == 530 && text(ftp).isBlank()) "Wrong user name or password"
                    else "The server refused the login: ${text(ftp)}",
                )
            }
            ftp.setFileType(FTP.BINARY_FILE_TYPE)
            ftp.enterLocalPassiveMode()
            // Names in UTF-8 where the server can (it replies 200 or an error that doesn't matter).
            runCatching { ftp.sendCommand("OPTS", "UTF8 ON") }
            val mlsd = runCatching { ftp.features() && ftp.hasFeature("MLST") }.getOrDefault(false)
            return Conn(ftp, mlsd)
        } catch (e: Throwable) {
            runCatching { ftp.disconnect() }
            throw e
        }
    }

    /** Takes a logged-in connection (a pooled one if it's still alive). Give it back with [release] or [discard]. */
    private fun acquire(): Conn {
        if (!permits.tryAcquire(30, TimeUnit.SECONDS)) throw FsException("Too many transfers at once. Try again in a moment")
        try {
            while (true) {
                val c = synchronized(idle) { idle.removeLastOrNull() } ?: return open()
                if (alive(c)) return c
                runCatching { c.ftp.disconnect() }
            }
        } catch (e: Throwable) {
            permits.release()
            throw e
        }
    }

    private fun alive(c: Conn): Boolean {
        val age = System.currentTimeMillis() - c.idleSince
        if (age > MAX_IDLE) return false
        // Servers drop quiet control connections: a pooled one is probed before it's trusted.
        return age < PROBE_AFTER || runCatching { c.ftp.sendNoOp() }.getOrDefault(false)
    }

    private fun release(c: Conn) {
        c.ftp.restartOffset = 0
        c.idleSince = System.currentTimeMillis()
        synchronized(idle) { idle.addLast(c) }
        permits.release()
    }

    private fun discard(c: Conn) {
        runCatching { c.ftp.disconnect() }
        permits.release()
    }

    private fun dropIdle() {
        val old = synchronized(idle) { idle.toList().also { idle.clear() } }
        old.forEach { runCatching { it.ftp.disconnect() } }
    }

    override fun close() = dropIdle()

    /** Runs [block] on a connection. A dropped one is replaced and the call tried once more. */
    private suspend fun <T> pooled(block: (Conn) -> T): T = withContext(Dispatchers.IO) {
        var retried = false
        while (true) {
            val c = try { acquire() } catch (e: Exception) { throw map(e) }
            try {
                val r = block(c)
                release(c)
                return@withContext r
            } catch (e: Exception) {
                // A refusal (not found, access denied) leaves the connection fine.
                if (e is FsException && e !is NetProblem) { release(c); throw e }
                discard(c)
                if (e is IOException && !retried && e !is SSLException) { retried = true; dropIdle(); continue }
                throw map(e)
            }
        }
        @Suppress("UNREACHABLE_CODE") error("unreachable")
    }

    private fun text(ftp: FTPClient) = ftp.replyString.orEmpty().lines().firstOrNull().orEmpty().replace(Regex("^\\d{3}[ -]"), "").trim()

    /** The server's last reply as an exception: a closed connection is an IOException so [pooled] reconnects. */
    private fun refusal(ftp: FTPClient, what: String? = null): Exception {
        val code = ftp.replyCode
        if (code == FTPReply.SERVICE_NOT_AVAILABLE) return FTPConnectionClosedException(text(ftp))
        val msg = text(ftp)
        return when {
            code == 530 || code == 532 -> NetProblem(connection.id, "Wrong user name or password")
            what != null -> FsException(what)
            code == 550 && msg.contains("exist", true) && msg.contains("not", true) -> FsException("Not found")
            code == 552 || code == 452 -> FsException("Not enough space on the server")
            msg.isNotBlank() -> FsException(msg)
            else -> FsException("The server answered $code")
        }
    }

    private fun check(ftp: FTPClient, what: String? = null) {
        if (!FTPReply.isPositiveCompletion(ftp.replyCode)) throw refusal(ftp, what)
    }

    private fun map(e: Throwable): FsException {
        if (e is FsException) return e
        val chain = generateSequence(e) { it.cause }.take(8).toList()
        if (chain.any { it is SSLException || it is java.security.cert.CertificateException }) {
            trust.problem?.let { trust.problem = null; return it }
            val msg = chain.firstNotNullOfOrNull { it.message }.orEmpty()
            return NetProblem(connection.id, "Couldn't make a secure connection to ${connection.host}: $msg", e)
        }
        return when (e) {
            is UnknownHostException, is ConnectException, is NoRouteToHostException, is SocketTimeoutException ->
                NetProblem(connection.id, "Can't reach ${NetRoutes.current(connection)}", e)
            is FTPConnectionClosedException -> NetProblem(connection.id, "The server closed the connection", e)
            is IOException -> FsException(e.message ?: "Connection problem", e)
            else -> FsException(e.message ?: e.javaClass.simpleName, e)
        }
    }

    override suspend fun test(): NetTestResult = withContext(Dispatchers.IO) {
        dropIdle()
        val c = try { acquire() } catch (e: Exception) { throw map(e) }
        try {
            val home = runCatching { c.ftp.printWorkingDirectory() }.getOrNull()
            if (rootPath != "/" && !c.ftp.changeWorkingDirectory(rootPath)) {
                throw NetProblem(connection.id, "The start folder “$rootPath” isn't on the server")
            }
            val sys = runCatching { c.ftp.systemType }.getOrNull()?.takeIf { it.isNotBlank() }
            val enc = when (connection.tls) {
                FtpTls.None -> null
                FtpTls.Explicit -> "TLS"
                FtpTls.Implicit -> "TLS (implicit)"
            }
            release(c)
            NetTestResult(listOfNotNull(enc, sys).joinToString(" · ").ifEmpty { "FTP server" }, home)
        } catch (e: Exception) {
            discard(c)
            throw map(e)
        }
    }

    // ---- reading ----

    private fun child(dir: String, name: String) = if (dir.endsWith("/")) dir + name else "$dir/$name"

    private fun item(dir: String, f: FTPFile, c: Conn): FileItem {
        val ftp = c.ftp
        val path = child(dir, f.name)
        var isDir = f.isDirectory
        var size = f.size
        if (f.isSymbolicLink) {
            // Is the link a folder? Trying to enter it tells.
            isDir = runCatching { ftp.changeWorkingDirectory(path) }.getOrDefault(false)
            if (isDir) size = 0
        }
        return FileItem(
            location = FsLocation(id, path),
            isDirectory = isDir,
            size = if (isDir) 0 else size.coerceAtLeast(0),
            lastModified = if (c.mlsd) f.timestamp?.timeInMillis ?: 0 else listTime(f),
            isSymlink = f.isSymbolicLink,
            linkTarget = f.link,
        )
    }

    private fun read(c: Conn, dir: String): List<FTPFile> {
        val ftp = c.ftp
        val raw: Array<FTPFile> = if (c.mlsd) {
            ftp.mlistDir(dir)
        } else {
            // "-a" shows dot files, but some servers choke on it: then plain LIST.
            ftp.setListHiddenFiles(true)
            val withHidden = ftp.listFiles(dir)
            ftp.setListHiddenFiles(false)
            if (withHidden.isNotEmpty()) withHidden else ftp.listFiles(dir)
        }
        // A refused listing (no such folder, no access) comes back as an empty array.
        if (!FTPReply.isPositiveCompletion(ftp.replyCode)) throw refusal(ftp)
        val files = raw.filterNotNull().filter { f ->
            f.name != null && f.name != "." && f.name != ".." &&
                !f.rawListing.orEmpty().let { it.contains("type=cdir", true) || it.contains("type=pdir", true) }
        }
        if (!c.mlsd) calibrate(ftp, dir, files)
        return files
    }

    /**
     * LIST times carry no time zone: most Unix servers (vsftpd, ProFTPD, pyftpdlib) send UTC, Windows and FileZilla
     * servers their own local time. [listShift] is what to add to a listing's clock time read as UTC, measured once
     * against MDTM, which is always UTC. Until then (or with no MDTM) the times are taken as UTC.
     */
    @Volatile private var listShift: Long? = null
    @Volatile private var mdtmTried = false

    /** The clock time a listing showed, read as UTC (commons-net parsed it in the phone's zone). */
    private fun wallAsUtc(t: Calendar): Long = LocalDateTime.of(
        t.get(Calendar.YEAR), t.get(Calendar.MONTH) + 1, t.get(Calendar.DAY_OF_MONTH),
        t.get(Calendar.HOUR_OF_DAY), t.get(Calendar.MINUTE), t.get(Calendar.SECOND),
    ).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun listTime(f: FTPFile): Long = f.timestamp?.let { wallAsUtc(it) + (listShift ?: 0L) } ?: 0L

    private fun calibrate(ftp: FTPClient, dir: String, files: List<FTPFile>) {
        if (listShift != null || mdtmTried) return
        // A file whose line shows the time of day ("Dec 12 14:39", "12-12-26 02:39PM"), not just the year.
        val f = files.firstOrNull { it.isFile && it.timestamp != null && TIME_OF_DAY.containsMatchIn(it.rawListing.orEmpty()) }
            ?: return
        mdtmTried = true
        val real = runCatching { ftp.mdtmInstant(child(dir, f.name)) }.getOrNull() ?: return
        val quarter = 15 * 60_000L
        val shift = Math.round((real.toEpochMilli() - wallAsUtc(f.timestamp)).toDouble() / quarter) * quarter
        if (abs(shift) <= 14 * 3_600_000L) listShift = shift
    }

    override suspend fun list(path: String): List<FileItem> = pooled { c ->
        val dir = path.trimEnd('/').ifEmpty { "/" }
        read(c, dir).map { item(dir, it, c) }
    }

    private fun lookup(c: Conn, path: String): FileItem? {
        val p = path.trimEnd('/').ifEmpty { "/" }
        if (p == "/") return FileItem(FsLocation(id, "/"), true, 0, 0)
        val parent = p.substringBeforeLast('/').ifEmpty { "/" }
        if (c.mlsd) {
            val f = c.ftp.mlistFile(p)
            if (f != null && f.name != null) {
                return item(parent, f.also { it.name = p.substringAfterLast('/') }, c)
            }
            if (c.ftp.replyCode != 550 && !FTPReply.isPositiveCompletion(c.ftp.replyCode)) throw refusal(c.ftp)
            return null
        }
        val name = p.substringAfterLast('/')
        // Only the server refusing the parent's listing (it isn't there, no access) means "not found". A dropped
        // connection must reach [pooled] as the IOException it is, or an existing file would look missing.
        val listing = try {
            read(c, parent)
        } catch (e: FsException) {
            if (e is NetProblem) throw e
            return null
        }
        return listing.firstOrNull { it.name == name }?.let { item(parent, it, c) }
    }

    override suspend fun stat(path: String): FileItem = pooled { c -> lookup(c, path) ?: throw FsException("Not found") }

    override suspend fun exists(path: String): Boolean = pooled { c -> lookup(c, path) != null }

    override suspend fun details(path: String): Map<String, String> = buildMap {
        put("Server", "${NetRoutes.current(connection)}:${connection.port}")
        put("Protocol", when (connection.tls) {
            FtpTls.None -> "FTP (not encrypted)"
            FtpTls.Explicit -> "FTPS (explicit TLS)"
            FtpTls.Implicit -> "FTPS (implicit TLS)"
        })
        runCatching { pooled { it.ftp.systemType } }.getOrNull()?.takeIf { it.isNotBlank() }?.let { put("Software", it) }
        connection.pinnedCert?.let { put("Trusted certificate", it) }
    }

    /**
     * Opens a data transfer on a connection of its own, which stays taken until the stream is closed.
     * [start] returns the stream or null when the server refused (its reply is then turned into the error).
     */
    private fun <T : Any> transfer(start: (Conn) -> T?): Pair<Conn, T> {
        var retried = false
        while (true) {
            val c = try { acquire() } catch (e: Exception) { throw map(e) }
            try {
                val s = start(c)
                if (s != null) return c to s
                val e = refusal(c.ftp)
                if (e is FsException && e !is NetProblem) { release(c); throw e }
                throw e
            } catch (e: Exception) {
                if (e is FsException && e !is NetProblem && e !is IOException) throw e
                discard(c)
                if (e is IOException && !retried && e !is SSLException) { retried = true; dropIdle(); continue }
                throw map(e)
            }
        }
    }

    override suspend fun openInput(path: String): InputStream = openInput(path, 0)

    override suspend fun openInput(path: String, offset: Long): InputStream = withContext(Dispatchers.IO) {
        var skip = 0L
        val (c, raw) = try {
            transfer { c ->
                c.ftp.restartOffset = offset
                c.ftp.retrieveFileStream(path).also { c.ftp.restartOffset = 0 }
            }
        } catch (e: FsException) {
            if (offset <= 0) throw e
            // No REST: read from the start and skip.
            skip = offset
            transfer { c -> c.ftp.retrieveFileStream(path) }
        }
        val input = object : FilterInputStream(raw) {
            private var eof = false
            private var closed = false
            override fun read(): Int = super.read().also { if (it < 0) eof = true }
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it < 0) eof = true }
            override fun close() {
                if (closed) return
                closed = true
                runCatching { super.close() }
                // Read to the end: the server confirms (226) and the connection is reusable.
                // Closed early the transfer is still running on it, so it's dropped.
                if (eof && runCatching { c.ftp.completePendingCommand() }.getOrDefault(false)) release(c) else discard(c)
            }
        }
        if (skip > 0) {
            try {
                var left = skip
                val scratch = ByteArray(64 * 1024)
                while (left > 0) {
                    val n = input.read(scratch, 0, minOf(left, scratch.size.toLong()).toInt())
                    if (n < 0) break
                    left -= n
                }
            } catch (e: Exception) {
                runCatching { input.close() }
                throw map(e)
            }
        }
        input
    }

    // ---- writing ----

    override suspend fun openOutput(path: String): OutputStream = withContext(Dispatchers.IO) {
        val (c, raw) = transfer { c -> c.ftp.storeFileStream(path) }
        val out = BufferedOutputStream(raw, 64 * 1024)
        object : OutputStream(), Abortable {
            private var done = false
            override fun write(b: Int) = out.write(b)
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun flush() = out.flush()
            override fun close() {
                if (done) return
                done = true
                try {
                    out.close()
                    // The server's 226 says it has the whole file.
                    if (!c.ftp.completePendingCommand()) throw refusal(c.ftp)
                    release(c)
                } catch (e: Exception) {
                    discard(c)
                    throw map(e)
                }
            }
            override fun abort() {
                if (done) return
                done = true
                runCatching { out.close() }
                discard(c)
                // The server may have kept the partial file.
                runCatching { kotlinx.coroutines.runBlocking { pooled { it.ftp.deleteFile(path) } } }
            }
        }
    }

    /** MFMT; servers without it answer with an error, and the date stays the upload time. */
    override suspend fun setModified(path: String, millis: Long): Boolean = pooled { c ->
        val stamp = java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
            .withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.ofEpochMilli(millis))
        c.ftp.setModificationTime(path, stamp)
    }

    override suspend fun mkdir(path: String) = pooled { c ->
        if (!c.ftp.makeDirectory(path.trimEnd('/'))) {
            throw refusal(c.ftp, if (lookup(c, path) != null) "“${path.trimEnd('/').substringAfterLast('/')}” already exists" else null)
        }
    }

    override suspend fun createFile(path: String) = pooled { c ->
        if (lookup(c, path) != null) throw FsException("“${path.substringAfterLast('/')}” already exists")
        if (!c.ftp.storeFile(path, ByteArrayInputStream(ByteArray(0)))) throw refusal(c.ftp)
    }

    override suspend fun delete(path: String) = pooled { c ->
        val it = lookup(c, path) ?: throw FsException("Not found")
        remove(c, it)
    }

    private fun remove(c: Conn, it: FileItem) {
        if (it.isDirectory && !it.isSymlink) {
            read(c, it.path).forEach { f -> remove(c, item(it.path, f, c)) }
            if (!c.ftp.removeDirectory(it.path)) throw refusal(c.ftp)
        } else if (!c.ftp.deleteFile(it.path)) {
            throw refusal(c.ftp)
        }
    }

    override suspend fun rename(path: String, newName: String): String = pooled { c ->
        val dst = path.trimEnd('/').substringBeforeLast('/', "").let { "$it/$newName" }
        val taken = if (caseOnly(path.trimEnd('/'), dst)) {
            // A case-insensitive server finds the file itself under the new name: only an entry with exactly
            // that name is in the way.
            read(c, dst.substringBeforeLast('/').ifEmpty { "/" }).any { it.name == newName }
        } else lookup(c, dst) != null
        if (taken) throw FsException("“$newName” already exists")
        if (!c.ftp.rename(path, dst)) throw refusal(c.ftp)
        dst
    }

    override suspend fun move(src: String, dst: String): Boolean = pooled { c ->
        if (lookup(c, dst) != null) throw FsException("“${dst.substringAfterLast('/')}” already exists")
        c.ftp.rename(src, dst)
    }

    // ---- indexing ----

    override suspend fun listTree(root: String, progress: (Int) -> Unit): Map<String, List<FileItem>> {
        val top = root.trimEnd('/').ifEmpty { "/" }
        val out = HashMap<String, List<FileItem>>()
        val queue = ArrayDeque<String>().apply { add(top) }
        var count = 0
        while (queue.isNotEmpty()) {
            val dir = queue.removeFirst()
            val kids = try { list(dir) } catch (e: Exception) { if (dir == top) throw e else continue }
            out[dir] = kids
            count += kids.size
            progress(count)
            // Links aren't followed: they could loop.
            kids.filter { it.isDirectory && !it.isSymlink }.forEach { queue.addLast(it.path) }
        }
        return out
    }

    private companion object {
        val TIME_OF_DAY = Regex("""\b\d{1,2}:\d{2}""")
        const val MAX_CONNECTIONS = 4
        const val CONNECT_TIMEOUT = 10_000
        const val IO_TIMEOUT = 60_000
        const val PROBE_AFTER = 10_000L
        const val MAX_IDLE = 120_000L
    }
}
