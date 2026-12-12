package com.trydent.files.core.net.webdav

import android.net.Uri
import com.trydent.files.core.net.CertProblem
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
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * A WebDAV server (Nextcloud, ownCloud, Synology, rclone, Apache, ...) as a file system, over OkHttp.
 * Paths are relative to the server's DAV root ([NetConnection.basePath]). Folders are read with
 * PROPFIND Depth 1 (many servers turn Depth infinity off). Login is Basic or Digest, see [DavAuth];
 * a self-signed HTTPS certificate must be pinned on the connection, see [PinnedTrust].
 */
class WebDavFileSystem(
    override val connection: NetConnection,
    private val secrets: () -> NetSecrets?,
) : NetFileSystem {
    override val id = connection.fsId
    override val label: String get() = connection.name
    override val capabilities = emptySet<Capability>()
    override val rootPath = connection.rootPath
    override val isRemote = true

    private val trust = PinnedTrust(connection.id, connection.host, connection.port, connection.pinnedCert)
    private val auth = DavAuth(connection.username, { secrets()?.password.orEmpty() }) { u ->
        // Only the server's own addresses (main or second), with the same scheme and port.
        bases.values.any { it.scheme == u.scheme && it.host.equals(u.host, ignoreCase = true) && it.port == u.port }
    }
    @Volatile private var warmed = false
    @Volatile private var lastServer: String? = null

    private val http: OkHttpClient by lazy {
        Providers.install()
        OkHttpClient.Builder()
            .sslSocketFactory(trust.sslContext().socketFactory, trust)
            .hostnameVerifier(trust.hostnameVerifier)
            .addInterceptor(auth)
            .authenticator(auth)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .connectionPool(ConnectionPool(4, 2, TimeUnit.MINUTES))
            .build()
    }

    /** The DAV root on the address in use; rebuilt when the address changes (main or second address). */
    private val bases = java.util.concurrent.ConcurrentHashMap<String, HttpUrl>()

    private fun base(): HttpUrl {
        val host = NetRoutes.hostFor(connection)
        return bases.getOrPut(host) {
            try {
                DavUrl.base(connection.https, host, connection.port, connection.basePath)
            } catch (e: IllegalArgumentException) {
                throw NetProblem(connection.id, "That isn't a valid server address", e)
            }
        }
    }

    // ---- requests ----

    /** The URL of [path] (relative to the DAV root); folders end in a slash. */
    private fun url(path: String, folder: Boolean = false): HttpUrl {
        val base = base()
        val b = base.newBuilder()
        // The root URL may already end in an empty segment.
        if (base.pathSegments.lastOrNull() == "") b.removePathSegment(base.pathSize - 1)
        path.split('/').filter { it.isNotEmpty() }.forEach { b.addPathSegment(it) }
        if (folder) b.addPathSegment("")
        return b.build()
    }

    private fun builder(url: HttpUrl) = Request.Builder().url(url).header("User-Agent", "TrydentFiles")

    private fun xml(body: String) = body.toRequestBody("application/xml; charset=utf-8".toMediaType())

    private fun propfind(path: String, depth: Int, props: String = PROPS): Response {
        val body = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop>$props</d:prop></d:propfind>"""
        val req = builder(url(path, folder = path.endsWith("/")))
            .method("PROPFIND", xml(body)).header("Depth", depth.toString()).build()
        return http.newCall(req).execute().also { it.header("Server")?.let { s -> lastServer = s } }
    }

    /** Throws for a status that isn't in [ok]. Closes [r] when it throws. */
    private fun expect(r: Response, vararg ok: Int, what: String? = null): Response {
        if (r.code in ok) return r
        val code = r.code
        r.close()
        throw failure(code, what)
    }

    private fun failure(code: Int, what: String?): FsException = when (code) {
        401 -> NetProblem(
            connection.id,
            if (connection.username.isBlank()) "This server needs a user name and password" else "Wrong user name or password",
        )
        403 -> FsException("Access denied")
        404, 410 -> FsException("Not found")
        405 -> FsException(what ?: "The server doesn't allow that here")
        409 -> FsException("The folder it belongs in doesn't exist")
        412 -> FsException(what ?: "That already exists")
        423 -> FsException("Locked by another user or app")
        413, 507 -> FsException("Not enough space on the server")
        else -> FsException("The server answered $code")
    }

    /** Opens the login before a streamed upload, which can't be repeated after a 401. */
    private fun warmUp() {
        if (warmed || connection.username.isEmpty()) return
        propfind("/", 0).use { r -> if (r.code == 401) throw failure(401, null) }
        warmed = true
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
            is IOException -> NetProblem(connection.id, "Can't reach ${NetRoutes.current(connection)}: ${e.message ?: "connection lost"}", e)
            else -> FsException(e.message ?: e.javaClass.simpleName, e)
        }
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) {
        try {
            try { block() } catch (e: Exception) {
                // A remembered address that stopped answering: choose again once.
                if (connection.altHost.isNotBlank() && (e is ConnectException || e is SocketTimeoutException ||
                        e is UnknownHostException || e is NoRouteToHostException)) {
                    NetRoutes.forget(connection.id)
                    block()
                } else throw e
            }
        } catch (e: Exception) { throw map(e) }
    }

    override fun close() {
        warmed = false
        auth.reset()
        runCatching { http.connectionPool.evictAll() }
    }

    override suspend fun test(): NetTestResult = io {
        close()
        propfind(rootPath, 0).use { r ->
            when (r.code) {
                207 -> NetTestResult(r.header("Server") ?: "WebDAV")
                401 -> throw failure(401, null)
                404 -> throw NetProblem(connection.id, "The server answered, but there's no WebDAV folder at that address")
                200, 301, 302, 405, 501 -> throw NetProblem(
                    connection.id,
                    "The server answered, but it doesn't speak WebDAV at that address. Check the URL" +
                        " (Nextcloud: …/remote.php/dav/files/<user>).",
                )
                else -> throw failure(r.code, null)
            }
        }
    }

    // ---- reading ----

    /** The path (relative to the DAV root) an href stands for, or null if it's outside the root. */
    private fun relative(href: String): String? {
        val raw = if ("://" in href) href.substringAfter("://").substringAfter('/', "").let { "/$it" } else href
        val path = Uri.decode(raw.substringBefore('?').substringBefore('#')).let { if (it.startsWith("/")) it else "/$it" }
        val root = connection.basePath.trimEnd('/')
        if (root.isNotEmpty() && path != root && !path.startsWith("$root/")) return null
        return path.removePrefix(root).trimEnd('/').ifEmpty { "/" }
    }

    private fun item(path: String, e: DavEntry): FileItem {
        val dir = e.collection || e.href.endsWith("/")
        return FileItem(
            location = FsLocation(id, path),
            isDirectory = dir,
            size = if (dir) 0 else e.size.coerceAtLeast(0),
            lastModified = e.modified,
            mimeType = e.type?.takeIf { !dir && it != "application/octet-stream" && "directory" !in it },
        )
    }

    private fun entries(r: Response): List<DavEntry> = r.use {
        val body = expect(it, 207, 200).body ?: return emptyList()
        try { DavXml.parse(body.byteStream()) } catch (e: Exception) { throw FsException("The server's answer wasn't readable", e) }
    }

    override suspend fun list(path: String): List<FileItem> = io {
        val self = path.trimEnd('/').ifEmpty { "/" }
        val seen = HashSet<String>()
        entries(propfind(path.trimEnd('/') + "/", 1)).mapNotNull { e ->
            val p = relative(e.href) ?: return@mapNotNull null
            if (e.missing || p == self || !seen.add(p)) null else item(p, e)
        }
    }

    override suspend fun stat(path: String): FileItem = io {
        val e = entries(propfind(path, 0)).firstOrNull { !it.missing } ?: throw FsException("Not found")
        item(path.trimEnd('/').ifEmpty { "/" }, e)
    }

    override suspend fun exists(path: String): Boolean = io {
        propfind(path, 0).use { r ->
            when (r.code) {
                207, 200 -> true
                404, 410 -> false
                else -> throw failure(r.code, null)
            }
        }
    }

    override suspend fun details(path: String): Map<String, String> = io {
        buildMap {
            put("Server", NetRoutes.current(connection) + (if (connection.port != (if (connection.https) 443 else 80)) ":${connection.port}" else ""))
            lastServer?.let { put("Software", it) }
            put("Protocol", if (connection.https) "WebDAV over HTTPS" else "WebDAV over HTTP (not encrypted)")
            runCatching {
                val e = entries(propfind(path, 0, "$PROPS<d:quota-available-bytes/><d:quota-used-bytes/>")).firstOrNull()
                e?.etag?.let { put("ETag", it) }
                e?.quotaUsed?.takeIf { it >= 0 }?.let { put("Used on the server", size(it)) }
                e?.quotaFree?.takeIf { it >= 0 }?.let { put("Free on the server", size(it)) }
            }
            connection.pinnedCert?.let { put("Trusted certificate", it) }
        }
    }

    private fun size(b: Long): String {
        var v = b.toDouble()
        val units = listOf("B", "KB", "MB", "GB", "TB")
        var i = 0
        while (v >= 1024 && i < units.lastIndex) { v /= 1024; i++ }
        return if (i == 0) "$b B" else "%.1f %s".format(v, units[i])
    }

    override suspend fun openInput(path: String): InputStream = openInput(path, 0)

    override suspend fun openInput(path: String, offset: Long): InputStream = io {
        val b = builder(url(path))
        if (offset > 0) b.header("Range", "bytes=$offset-")
        val r = http.newCall(b.build()).execute()
        try {
            when (r.code) {
                206 -> {}
                200 -> if (offset > 0) skip(r.body!!.byteStream(), offset)
                416 -> { r.close(); return@io ByteArrayInputStream(ByteArray(0)) }
                else -> throw failure(r.code, null)
            }
        } catch (e: Exception) {
            r.close()
            throw e
        }
        object : FilterInputStream(r.body!!.byteStream()) {
            override fun close() {
                try { super.close() } finally { r.close() }
            }
        }
    }

    /** The server ignored Range and sent everything: read past the first [n] bytes. */
    private fun skip(input: InputStream, n: Long) {
        var left = n
        val scratch = ByteArray(64 * 1024)
        while (left > 0) {
            val r = input.read(scratch, 0, minOf(left, scratch.size.toLong()).toInt())
            if (r < 0) break
            left -= r
        }
    }

    // ---- writing ----

    override suspend fun openOutput(path: String): OutputStream = io {
        warmUp()
        Upload(path, replaces = existsNow(path))
    }

    /** Whether [path] is there now. Unsure (the check failed) counts as yes, so nothing is deleted on a guess. */
    private fun existsNow(path: String): Boolean = runCatching {
        http.newCall(builder(url(path)).head().build()).execute().use { it.code != 404 }
    }.getOrDefault(true)

    /**
     * A PUT streamed from the caller's writes: chunks go through a small queue to a thread that runs
     * the request, so memory stays flat for any file size. [close] waits for the server's answer.
     */
    private inner class Upload(private val path: String, private val replaces: Boolean) : OutputStream(), Abortable {
        private val queue = ArrayBlockingQueue<ByteArray>(QUEUE_CHUNKS)
        private val buf = ByteArray(CHUNK)
        private var filled = 0
        private var closed = false
        @Volatile private var finished = false
        @Volatile private var aborted = false
        @Volatile private var failure: Throwable? = null
        @Volatile private var call: Call? = null

        private val body = object : RequestBody() {
            private var started = false
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun isOneShot() = true
            override fun writeTo(sink: BufferedSink) {
                if (started) throw IOException("The upload can't be repeated")
                started = true
                while (true) {
                    val c = queue.poll(200, TimeUnit.MILLISECONDS)
                    if (c == null) { if (aborted) throw IOException("Cancelled"); continue }
                    if (c === END) break
                    sink.write(c)
                }
            }
        }

        private val worker = Thread({
            try {
                val c = http.newCall(builder(url(path)).put(body).build())
                call = c
                c.execute().use { r -> if (r.code !in intArrayOf(200, 201, 204)) failure = failure(r.code, null) }
            } catch (e: Throwable) {
                failure = e
            } finally {
                finished = true
            }
        }, "dav-upload").apply { isDaemon = true; start() }

        private fun put(chunk: ByteArray) {
            while (true) {
                if (finished) throw IOException(failure?.message ?: "The server closed the upload", failure)
                if (queue.offer(chunk, 200, TimeUnit.MILLISECONDS)) return
            }
        }

        override fun write(b: Int) {
            buf[filled++] = b.toByte()
            if (filled == buf.size) drain()
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            var at = off
            var left = len
            while (left > 0) {
                val n = minOf(left, buf.size - filled)
                System.arraycopy(b, at, buf, filled, n)
                filled += n; at += n; left -= n
                if (filled == buf.size) drain()
            }
        }

        private fun drain() {
            if (filled == 0) return
            val chunk = buf.copyOf(filled)
            filled = 0
            put(chunk)
        }

        override fun close() {
            if (closed) return
            closed = true
            try {
                drain()
                put(END)
            } catch (e: IOException) {
                // The request already ended; its failure is reported below.
            }
            worker.join()
            failure?.let { throw if (it is FsException) it else map(it) }
        }

        override fun abort() {
            if (closed) return
            closed = true
            aborted = true
            call?.cancel()
            runCatching { worker.join(2000) }
            // The server may have kept a partial file. Only one this upload created is removed: when it was
            // replacing a file, many servers (Nextcloud, Apache) still hold the original, which must stay.
            if (!replaces) runCatching { http.newCall(builder(url(path)).delete().build()).execute().close() }
        }
    }

    override suspend fun mkdir(path: String) = io {
        val r = http.newCall(builder(url(path, folder = true)).method("MKCOL", null).build()).execute()
        expect(r, 201, 200, what = "“${path.trimEnd('/').substringAfterLast('/')}” already exists").close()
    }

    override suspend fun createFile(path: String) = io {
        val req = builder(url(path)).header("If-None-Match", "*").put(ByteArray(0).toRequestBody(null)).build()
        expect(http.newCall(req).execute(), 200, 201, 204, what = "“${path.substringAfterLast('/')}” already exists").close()
    }

    /**
     * Whether [path] is a folder, so requests can name it with the trailing slash: nginx's WebDAV module
     * refuses DELETE, MOVE and COPY of a folder without it. Unknown (the check failed) counts as a file.
     */
    private fun isFolder(path: String): Boolean = runCatching {
        entries(propfind(path, 0, "<d:resourcetype/>")).firstOrNull { !it.missing }?.let { it.collection || it.href.endsWith("/") }
    }.getOrNull() ?: false

    override suspend fun delete(path: String) = io {
        val r = http.newCall(builder(url(path, folder = isFolder(path))).delete().build()).execute()
        // 207: some of the items inside couldn't be removed.
        if (r.code == 207) { r.close(); throw FsException("Some items couldn't be deleted") }
        expect(r, 200, 202, 204).close()
    }

    override suspend fun rename(path: String, newName: String): String = io {
        val dst = path.trimEnd('/').substringBeforeLast('/', "").let { "$it/$newName" }
        if (!transfer("MOVE", path, dst)) throw FsException("The server can't rename this")
        dst
    }

    override suspend fun move(src: String, dst: String): Boolean = io { transfer("MOVE", src, dst) }

    override suspend fun copyWithin(src: String, dst: String): Boolean = io { transfer("COPY", src, dst) }

    /** MOVE or COPY without overwriting. False if the server doesn't do it. */
    private fun transfer(method: String, src: String, dst: String): Boolean {
        val folder = isFolder(src)
        val req = builder(url(src, folder)).method(method, null)
            .header("Destination", url(dst, folder).toString())
            .header("Overwrite", "F")
            .build()
        val r = http.newCall(req).execute()
        return when (r.code) {
            200, 201, 204 -> { r.close(); true }
            405, 501 -> { r.close(); false }
            else -> expect(r, -1, what = "“${dst.substringAfterLast('/')}” already exists").let { false }
        }
    }

    // ---- indexing ----

    /** Folder by folder, Depth 1 each: Depth infinity is turned off on most servers. */
    override suspend fun listTree(root: String, progress: (Int) -> Unit): Map<String, List<FileItem>> {
        val out = HashMap<String, List<FileItem>>()
        val queue = ArrayDeque<String>().apply { add(root.trimEnd('/').ifEmpty { "/" }) }
        var count = 0
        while (queue.isNotEmpty()) {
            val dir = queue.removeFirst()
            val kids = try {
                list(dir)
            } catch (e: Exception) {
                if (dir == root.trimEnd('/').ifEmpty { "/" }) throw e
                continue
            }
            out[dir] = kids
            count += kids.size
            progress(count)
            kids.filter { it.isDirectory }.forEach { queue.addLast(it.path) }
        }
        return out
    }

    private companion object {
        const val PROPS = "<d:displayname/><d:getcontentlength/><d:getlastmodified/><d:resourcetype/><d:getcontenttype/><d:getetag/>"
        const val CHUNK = 64 * 1024
        const val QUEUE_CHUNKS = 8
        val END = ByteArray(0)
    }
}
