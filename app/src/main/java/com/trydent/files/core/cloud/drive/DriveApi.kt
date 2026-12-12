package com.trydent.files.core.cloud.drive

import android.net.Uri
import com.trydent.files.core.vfs.Abortable
import com.trydent.files.core.vfs.FsException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

@Serializable
data class DriveFile(
    val id: String,
    val name: String = "",
    val mimeType: String = "",
    /** Bytes, as a decimal string; absent for Google Docs and folders. */
    val size: String? = null,
    val modifiedTime: String? = null,
    val createdTime: String? = null,
    val parents: List<String>? = null,
    val thumbnailLink: String? = null,
    val shortcutDetails: Shortcut? = null,
    val driveId: String? = null,
    val webViewLink: String? = null,
    val ownedByMe: Boolean? = null,
    val owners: List<DriveUser>? = null,
    val lastModifyingUser: DriveUser? = null,
    val shared: Boolean? = null,
    val description: String? = null,
)

@Serializable
data class Shortcut(val targetId: String? = null, val targetMimeType: String? = null)

@Serializable
data class DriveUser(val displayName: String? = null, val emailAddress: String? = null, val photoLink: String? = null)

@Serializable
data class SharedDrive(val id: String, val name: String = "")

@Serializable
data class StorageQuota(val limit: String? = null, val usage: String? = null, val usageInDrive: String? = null)

@Serializable
data class About(val user: DriveUser? = null, val storageQuota: StorageQuota? = null)

@Serializable
private data class FileList(val files: List<DriveFile> = emptyList(), val nextPageToken: String? = null)

@Serializable
private data class DriveList(val drives: List<SharedDrive> = emptyList(), val nextPageToken: String? = null)

@Serializable
private data class ErrorBody(val error: ErrorInfo? = null)

@Serializable
private data class ErrorInfo(val code: Int = 0, val message: String? = null, val errors: List<ErrorItem>? = null)

@Serializable
private data class ErrorItem(val reason: String? = null)

/** Where [DriveApi] gets its access tokens. */
interface TokenSource {
    suspend fun token(): String
    /** The token was turned down (401): the next [token] must be a new one. */
    suspend fun invalidate(token: String)

    companion object {
        /** One token, for the first call after signing in, before the account is known. */
        fun fixed(token: String) = object : TokenSource {
            override suspend fun token() = token
            override suspend fun invalidate(token: String) = throw DriveHttpException(401, null, "Google turned down the new sign-in")
        }
    }
}

/** Drive answered with an error. [reason] is Drive's own code, e.g. "notFound", "storageQuotaExceeded". */
class DriveHttpException(val code: Int, val reason: String?, message: String) : FsException(message)

/**
 * The parts of the Drive v3 REST API the file manager needs, over HttpURLConnection.
 * Every call runs on the IO dispatcher, renews the token once after a 401 and backs off on
 * rate limits and server errors.
 */
class DriveApi(private val tokens: TokenSource) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    // ---- reading ----

    /** Every page of a files.list query. */
    suspend fun list(
        q: String,
        driveId: String? = null,
        limit: Int = Int.MAX_VALUE,
        allDrives: Boolean = false,
        fields: String = FILE_FIELDS,
        progress: (Int) -> Unit = {},
    ): List<DriveFile> {
        val out = ArrayList<DriveFile>()
        var page: String? = null
        do {
            val url = api("files") {
                appendQueryParameter("q", q)
                appendQueryParameter("fields", "nextPageToken,files($fields)")
                appendQueryParameter("pageSize", minOf(1000, limit - out.size).toString())
                appendQueryParameter("supportsAllDrives", "true")
                appendQueryParameter("includeItemsFromAllDrives", "true")
                when {
                    driveId != null -> { appendQueryParameter("corpora", "drive"); appendQueryParameter("driveId", driveId) }
                    allDrives -> appendQueryParameter("corpora", "allDrives")
                }
                page?.let { appendQueryParameter("pageToken", it) }
            }
            val r = json.decodeFromString(FileList.serializer(), call("GET", url))
            out += r.files
            progress(out.size)
            page = r.nextPageToken
        } while (page != null && out.size < limit)
        return out
    }

    suspend fun get(id: String, fields: String = FILE_FIELDS): DriveFile =
        json.decodeFromString(DriveFile.serializer(), call("GET", api("files/$id") {
            appendQueryParameter("fields", fields)
            appendQueryParameter("supportsAllDrives", "true")
        }))

    suspend fun sharedDrives(): List<SharedDrive> {
        val out = ArrayList<SharedDrive>()
        var page: String? = null
        do {
            val url = api("drives") {
                appendQueryParameter("pageSize", "100")
                appendQueryParameter("fields", "nextPageToken,drives(id,name)")
                page?.let { appendQueryParameter("pageToken", it) }
            }
            val r = json.decodeFromString(DriveList.serializer(), call("GET", url))
            out += r.drives
            page = r.nextPageToken
        } while (page != null)
        return out
    }

    suspend fun about(): About = json.decodeFromString(About.serializer(), call("GET", api("about") {
        appendQueryParameter("fields", "user(displayName,emailAddress,photoLink),storageQuota(limit,usage,usageInDrive)")
    }))

    // ---- changing ----

    suspend fun create(metadata: JsonObject): DriveFile =
        json.decodeFromString(DriveFile.serializer(), call("POST", api("files") {
            appendQueryParameter("fields", FILE_FIELDS)
            appendQueryParameter("supportsAllDrives", "true")
        }, metadata.toString()))

    /** Changes metadata (name, trashed, ...) and optionally moves between folders. */
    suspend fun update(id: String, metadata: JsonObject, addParent: String? = null, removeParents: List<String> = emptyList()): DriveFile =
        json.decodeFromString(DriveFile.serializer(), call("PATCH", api("files/$id") {
            appendQueryParameter("fields", FILE_FIELDS)
            appendQueryParameter("supportsAllDrives", "true")
            addParent?.let { appendQueryParameter("addParents", it) }
            if (removeParents.isNotEmpty()) appendQueryParameter("removeParents", removeParents.joinToString(","))
        }, metadata.toString()))

    suspend fun copy(id: String, metadata: JsonObject): DriveFile =
        json.decodeFromString(DriveFile.serializer(), call("POST", api("files/$id/copy") {
            appendQueryParameter("fields", FILE_FIELDS)
            appendQueryParameter("supportsAllDrives", "true")
        }, metadata.toString()))

    // ---- content ----

    /** Bytes from a link Drive handed out, such as a thumbnailLink. */
    suspend fun fetch(url: String): ByteArray = withContext(Dispatchers.IO) {
        val conn = connect("GET", url, null, emptyMap())
        try { conn.inputStream.use { it.readBytes() } } finally { conn.disconnect() }
    }

    /** The file's bytes, or for a Google Doc its export as [exportMime]. Reconnects mid-file if the connection drops. */
    suspend fun download(id: String, exportMime: String? = null, offset: Long = 0L): InputStream = withContext(Dispatchers.IO) {
        val url = if (exportMime != null) api("files/$id/export") { appendQueryParameter("mimeType", exportMime) }
        else api("files/$id") { appendQueryParameter("alt", "media"); appendQueryParameter("supportsAllDrives", "true") }
        // Playing from the middle of a video starts the download there.
        val conn = connect("GET", url, null, if (offset > 0) mapOf("Range" to "bytes=$offset-") else emptyMap())
        if (exportMime != null) Closing(conn, conn.inputStream) else ResumingDownload(url, conn, offset)
    }

    /**
     * Starts an upload: a new file from [metadata] (name, parents), or new contents for
     * [replaceId]. Write the bytes to the stream and close it; [onDone] gets the stored file.
     */
    suspend fun upload(metadata: JsonObject, replaceId: String?, onDone: (DriveFile) -> Unit): OutputStream =
        withContext(Dispatchers.IO) {
            val url = Uri.parse(UPLOAD).buildUpon().appendEncodedPath(if (replaceId != null) "files/$replaceId" else "files")
                .appendQueryParameter("uploadType", "resumable")
                .appendQueryParameter("supportsAllDrives", "true")
                .appendQueryParameter("fields", FILE_FIELDS)
                .build().toString()
            val conn = connect(if (replaceId != null) "PATCH" else "POST", url, metadata.toString(), emptyMap())
            val session = conn.getHeaderField("Location")
            conn.inputStream.use { it.readBytes() }
            conn.disconnect()
            if (session == null) throw FsException("Drive didn't start the upload")
            Upload(session, onDone)
        }

    // ---- plumbing ----

    private fun api(path: String, params: Uri.Builder.() -> Unit): String =
        Uri.parse(BASE).buildUpon().appendEncodedPath(path).apply(params).build().toString()

    /** One request whose answer is JSON text. */
    private suspend fun call(method: String, url: String, body: String? = null): String = withContext(Dispatchers.IO) {
        val conn = connect(method, url, body, emptyMap())
        try {
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Opens a connection and returns it once it has a 2xx answer; throws [DriveHttpException]
     * otherwise. Retries reads after network errors, and anything after a 401, 429 or 5xx.
     */
    private suspend fun connect(method: String, url: String, body: String?, headers: Map<String, String>): HttpURLConnection {
        var attempt = 0
        var renewed = false
        while (true) {
            val token = tokens.token()
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 60_000
                instanceFollowRedirects = true
                // HttpURLConnection has no PATCH; Google's front end takes the override header.
                requestMethod = if (method == "PATCH") "POST" else method
                if (method == "PATCH") setRequestProperty("X-HTTP-Method-Override", "PATCH")
                setRequestProperty("Authorization", "Bearer $token")
                headers.forEach { (k, v) -> setRequestProperty(k, v) }
            }
            try {
                if (body != null) {
                    val bytes = body.toByteArray()
                    conn.doOutput = true
                    conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                    conn.setFixedLengthStreamingMode(bytes.size)
                    conn.outputStream.use { it.write(bytes) }
                }
                val code = conn.responseCode
                if (code in 200..299) return conn
                val err = error(conn, code)
                conn.disconnect()
                when {
                    code == 401 && !renewed -> { renewed = true; tokens.invalidate(token) }
                    retryable(code, err.reason) && attempt < 4 -> delay(backoff(attempt++))
                    else -> throw err
                }
            } catch (e: IOException) {
                conn.disconnect()
                if (method != "GET" || attempt >= 2) throw FsException(offline(e), e)
                delay(backoff(attempt++))
            }
        }
    }

    private fun error(conn: HttpURLConnection, code: Int): DriveHttpException {
        val text = runCatching { conn.errorStream?.bufferedReader()?.use { it.readText() } }.getOrNull()
        val info = text?.let { runCatching { json.decodeFromString(ErrorBody.serializer(), it).error }.getOrNull() }
        val reason = info?.errors?.firstOrNull()?.reason
        val message = when {
            reason == "storageQuotaExceeded" -> "Your Google Drive storage is full"
            reason == "insufficientFilePermissions" || reason == "forbidden" && info.message?.contains("permission") == true ->
                "You don't have permission to do that in Drive"
            reason == "exportSizeLimitExceeded" -> "This Google Doc is too large to export"
            code == 404 -> "That's no longer in Google Drive"
            code == 401 || code == 403 && reason == "authError" -> "Google Drive turned down the sign-in"
            reason == "accessNotConfigured" || reason == "SERVICE_DISABLED" ->
                "The Google Drive API isn't turned on in this app's Google Cloud project"
            else -> info?.message ?: "Google Drive error $code"
        }
        return DriveHttpException(code, reason, message)
    }

    private fun retryable(code: Int, reason: String?) =
        code == 429 || code >= 500 || code == 403 && (reason == "rateLimitExceeded" || reason == "userRateLimitExceeded")

    private fun backoff(attempt: Int) = (1000L shl attempt) + (0..500).random()

    private fun offline(e: IOException) = when (e) {
        is UnknownHostException -> "No internet connection"
        is SocketTimeoutException -> "Google Drive took too long to answer"
        else -> "Connection to Google Drive failed: ${e.message ?: e.javaClass.simpleName}"
    }

    /** Disconnects when closed. */
    private open class Closing(private val conn: HttpURLConnection, private val input: InputStream) : InputStream() {
        override fun read() = input.read()
        override fun read(b: ByteArray, off: Int, len: Int) = input.read(b, off, len)
        override fun available() = input.available()
        override fun close() { runCatching { input.close() }; conn.disconnect() }
    }

    /** A download that picks up where it stopped (HTTP Range) when the connection drops. */
    private inner class ResumingDownload(private val url: String, private var conn: HttpURLConnection, start: Long = 0L) : InputStream() {
        private var input = conn.inputStream
        private var pos = start
        private var retries = 0

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            while (true) {
                try {
                    val n = input.read(b, off, len)
                    if (n > 0) pos += n
                    return n
                } catch (e: IOException) {
                    if (retries++ >= 3) throw e
                    runCatching { input.close() }; conn.disconnect()
                    Thread.sleep(1000L * retries)
                    conn = runBlocking { connect("GET", url, null, mapOf("Range" to "bytes=$pos-")) }
                    if (conn.responseCode != 206) throw IOException("Drive can't resume this download", e)
                    input = conn.inputStream
                }
            }
        }

        override fun close() { runCatching { input.close() }; conn.disconnect() }
    }

    /**
     * Drive's resumable upload: bytes go up in [CHUNK]-sized pieces, each retried on its own.
     * Closing sends the last piece and finishes the file; [abort] drops the upload instead, so
     * a cancelled copy leaves nothing behind.
     */
    private inner class Upload(private val session: String, private val onDone: (DriveFile) -> Unit) : OutputStream(), Abortable {
        private val buf = ByteArray(CHUNK)
        private var fill = 0
        private var sent = 0L
        private var finished = false

        override fun write(b: Int) {
            buf[fill++] = b.toByte()
            if (fill == CHUNK) push(last = false)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            var o = off; var left = len
            while (left > 0) {
                val n = minOf(left, CHUNK - fill)
                System.arraycopy(b, o, buf, fill, n)
                fill += n; o += n; left -= n
                if (fill == CHUNK) push(last = false)
            }
        }

        override fun close() {
            if (finished) return
            finished = true
            push(last = true)
        }

        override fun abort() {
            if (finished) return
            finished = true
            runCatching {
                (URL(session).openConnection() as HttpURLConnection).apply { requestMethod = "DELETE"; responseCode; disconnect() }
            }
        }

        /** Sends what's buffered. Drive answers 308 with how much it has, or 200/201 once the file is complete. */
        private fun push(last: Boolean) {
            var failures = 0
            var probe = false
            while (true) {
                val total = if (last) (sent + fill).toString() else "*"
                val length = if (probe) 0 else fill
                val range = if (length == 0) "bytes */$total" else "bytes $sent-${sent + fill - 1}/$total"
                try {
                    val conn = (URL(session).openConnection() as HttpURLConnection).apply {
                        requestMethod = "PUT"
                        instanceFollowRedirects = false
                        connectTimeout = 20_000
                        readTimeout = 120_000
                        doOutput = true
                        setFixedLengthStreamingMode(length)
                        setRequestProperty("Content-Range", range)
                    }
                    try {
                        conn.outputStream.use { if (length > 0) it.write(buf, 0, length) }
                        val code = conn.responseCode
                        when {
                            code == 308 -> {
                                probe = false
                                val have = conn.getHeaderField("Range")?.substringAfterLast('-')?.toLongOrNull()?.plus(1) ?: 0L
                                val done = (have - sent).coerceIn(0, fill.toLong()).toInt()
                                if (done > 0) {
                                    System.arraycopy(buf, done, buf, 0, fill - done)
                                    fill -= done; sent += done
                                }
                                if (!last && fill < CHUNK) return
                            }
                            code == 200 || code == 201 -> {
                                val text = conn.inputStream.bufferedReader().use { it.readText() }
                                sent += fill; fill = 0
                                onDone(json.decodeFromString(DriveFile.serializer(), text))
                                return
                            }
                            code == 404 || code == 410 -> throw FsException("Drive dropped the upload; try again")
                            code == 429 || code >= 500 -> {
                                if (++failures > 5) throw error(conn, code)
                                Thread.sleep(1000L shl failures); probe = true
                            }
                            else -> throw error(conn, code)
                        }
                    } finally {
                        conn.disconnect()
                    }
                } catch (e: IOException) {
                    if (++failures > 5) throw IOException(offline(e), e)
                    Thread.sleep(1000L shl failures); probe = true
                }
            }
        }
    }

    companion object {
        private const val BASE = "https://www.googleapis.com/drive/v3/"
        private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3/"
        /** A multiple of 256 KiB, as resumable uploads require. */
        private const val CHUNK = 8 * 1024 * 1024
        /** What an index needs: no links (they're long, and an index doesn't keep them). */
        const val TREE_FIELDS = "id,name,mimeType,size,modifiedTime,createdTime,parents,shortcutDetails(targetId,targetMimeType)"
        const val FILE_FIELDS = "id,name,mimeType,size,modifiedTime,createdTime,parents,thumbnailLink," +
            "shortcutDetails(targetId,targetMimeType),driveId,webViewLink"
        const val DETAIL_FIELDS = "$FILE_FIELDS,ownedByMe,owners(displayName,emailAddress),lastModifyingUser(displayName)," +
            "shared,description"
    }
}
