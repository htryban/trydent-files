package com.trydent.files.core.cloud.dropbox

import com.trydent.files.core.cloud.drive.TokenSource
import com.trydent.files.core.cloud.oauth.CloudHttp
import com.trydent.files.core.cloud.oauth.CloudHttpException
import com.trydent.files.core.cloud.oauth.ClosingInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.InputStream

@Serializable
data class DbxEntry(
    @SerialName(".tag") val tag: String = "",
    val name: String = "",
    @SerialName("path_display") val pathDisplay: String? = null,
    val id: String? = null,
    val size: Long = 0,
    @SerialName("server_modified") val serverModified: String? = null,
    @SerialName("client_modified") val clientModified: String? = null,
) {
    val isFolder get() = tag == "folder"
}

@Serializable
private data class DbxList(val entries: List<DbxEntry> = emptyList(), val cursor: String = "", @SerialName("has_more") val hasMore: Boolean = false)

@Serializable
private data class DbxSearchMeta(val metadata: DbxSearchInner? = null)

@Serializable
private data class DbxSearchInner(val metadata: DbxEntry? = null)

@Serializable
private data class DbxSearch(val matches: List<DbxSearchMeta> = emptyList(), val cursor: String? = null, @SerialName("has_more") val hasMore: Boolean = false)

@Serializable
data class DbxName(@SerialName("display_name") val displayName: String? = null)

@Serializable
data class DbxAccount(@SerialName("account_id") val accountId: String, val name: DbxName? = null, val email: String? = null)

@Serializable
data class DbxAllocation(val allocated: Long? = null)

@Serializable
data class DbxUsage(val used: Long = 0, val allocation: DbxAllocation? = null)

@Serializable
private data class DbxMetaWrap(val metadata: DbxEntry)

@Serializable
private data class DbxSession(@SerialName("session_id") val sessionId: String)

@Serializable
private data class DbxError(@SerialName("error_summary") val summary: String? = null)

/** The error is "not_found" (path/not_found/..). */
val CloudHttpException.notFound get() = reason?.contains("not_found") == true

/** The parts of the Dropbox API v2 the file manager needs. */
class DropboxApi(tokens: TokenSource) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }
    private val http = CloudHttp("Dropbox", tokens, ::describe)

    // ---- reading ----

    suspend fun account(): DbxAccount = json.decodeFromString(DbxAccount.serializer(), read("users/get_current_account", null))

    suspend fun usage(): DbxUsage = json.decodeFromString(DbxUsage.serializer(), read("users/get_space_usage", null))

    suspend fun metadata(path: String): DbxEntry =
        json.decodeFromString(DbxEntry.serializer(), read("files/get_metadata", buildJsonObject { put("path", api(path)) }))

    /** Every entry of a folder, all pages; [recursive] reads the whole subtree. [progress]: entries read so far. */
    suspend fun list(path: String, recursive: Boolean = false, progress: (Int) -> Unit = {}): List<DbxEntry> {
        val out = ArrayList<DbxEntry>()
        var page = json.decodeFromString(DbxList.serializer(), read("files/list_folder", buildJsonObject {
            put("path", api(path)); put("recursive", recursive); put("limit", 2000); put("include_deleted", false)
        }))
        while (true) {
            out += page.entries
            progress(out.size)
            if (!page.hasMore) return out
            page = json.decodeFromString(DbxList.serializer(), read("files/list_folder/continue", buildJsonObject { put("cursor", page.cursor) }))
        }
    }

    /** Names matching [query] under [under] (all of Dropbox when blank), up to [limit]. */
    suspend fun search(query: String, under: String, limit: Int): List<DbxEntry> {
        val out = ArrayList<DbxEntry>()
        var page = json.decodeFromString(DbxSearch.serializer(), read("files/search_v2", buildJsonObject {
            put("query", query)
            putJsonObject("options") {
                put("path", api(under)); put("max_results", 100); put("file_status", "active"); put("filename_only", true)
            }
        }))
        while (true) {
            page.matches.mapNotNullTo(out) { it.metadata?.metadata }
            val cursor = page.cursor
            if (!page.hasMore || cursor == null || out.size >= limit) return out
            page = json.decodeFromString(DbxSearch.serializer(), read("files/search/continue_v2", buildJsonObject { put("cursor", cursor) }))
        }
    }

    // ---- changing ----

    suspend fun createFolder(path: String): DbxEntry = meta("files/create_folder_v2", buildJsonObject { put("path", api(path)); put("autorename", false) })

    suspend fun delete(path: String) { rpc("files/delete_v2", buildJsonObject { put("path", api(path)) }) }

    suspend fun move(from: String, to: String): DbxEntry =
        meta("files/move_v2", buildJsonObject { put("from_path", api(from)); put("to_path", api(to)); put("autorename", false) })

    suspend fun copy(from: String, to: String): DbxEntry =
        meta("files/copy_v2", buildJsonObject { put("from_path", api(from)); put("to_path", api(to)); put("autorename", false) })

    suspend fun revoke() { rpc("auth/token/revoke", null) }

    private suspend fun meta(endpoint: String, body: JsonObject): DbxEntry =
        json.decodeFromString(DbxMetaWrap.serializer(), rpc(endpoint, body)).metadata

    // ---- content ----

    /** The file's bytes from [offset] on. */
    suspend fun download(path: String, offset: Long = 0): InputStream = withContext(Dispatchers.IO) {
        val headers = buildMap {
            put("Dropbox-API-Arg", argHeader(buildJsonObject { put("path", api(path)) }))
            if (offset > 0) put("Range", "bytes=$offset-")
        }
        val conn = http.connect("POST", "$CONTENT/files/download", headers = headers, contentType = "text/plain; charset=utf-8", idempotent = true)
        ClosingInput(conn, conn.inputStream)
    }

    /** One call upload; keep it small (it's held in memory). */
    suspend fun upload(path: String, data: ByteArray, overwrite: Boolean = true): DbxEntry = withContext(Dispatchers.IO) {
        val conn = http.connect("POST", "$CONTENT/files/upload", data, "application/octet-stream", mapOf("Dropbox-API-Arg" to argHeader(commit(path, overwrite))))
        try { json.decodeFromString(DbxEntry.serializer(), conn.inputStream.bufferedReader().use { it.readText() }) } finally { conn.disconnect() }
    }

    suspend fun sessionStart(first: ByteArray): String = withContext(Dispatchers.IO) {
        val conn = http.connect("POST", "$CONTENT/files/upload_session/start", first, "application/octet-stream",
            mapOf("Dropbox-API-Arg" to argHeader(buildJsonObject { put("close", false) })))
        try { json.decodeFromString(DbxSession.serializer(), conn.inputStream.bufferedReader().use { it.readText() }).sessionId } finally { conn.disconnect() }
    }

    suspend fun sessionAppend(session: String, offset: Long, data: ByteArray) = withContext(Dispatchers.IO) {
        val arg = buildJsonObject { putJsonObject("cursor") { put("session_id", session); put("offset", offset) }; put("close", false) }
        http.connect("POST", "$CONTENT/files/upload_session/append_v2", data, "application/octet-stream", mapOf("Dropbox-API-Arg" to argHeader(arg))).disconnect()
    }

    suspend fun sessionFinish(session: String, offset: Long, data: ByteArray, path: String): DbxEntry = withContext(Dispatchers.IO) {
        val arg = buildJsonObject {
            putJsonObject("cursor") { put("session_id", session); put("offset", offset) }
            put("commit", commit(path, true))
        }
        val conn = http.connect("POST", "$CONTENT/files/upload_session/finish", data, "application/octet-stream", mapOf("Dropbox-API-Arg" to argHeader(arg)))
        try { json.decodeFromString(DbxEntry.serializer(), conn.inputStream.bufferedReader().use { it.readText() }) } finally { conn.disconnect() }
    }

    suspend fun thumbnail(path: String, size: String): ByteArray = withContext(Dispatchers.IO) {
        val arg = buildJsonObject {
            putJsonObject("resource") { put(".tag", "path"); put("path", api(path)) }
            put("format", "jpeg"); put("size", size); put("mode", "bestfit")
        }
        val conn = http.connect("POST", "$CONTENT/files/get_thumbnail_v2", headers = mapOf("Dropbox-API-Arg" to argHeader(arg)), contentType = "text/plain; charset=utf-8", idempotent = true)
        try { conn.inputStream.use { it.readBytes() } } finally { conn.disconnect() }
    }

    // ---- plumbing ----

    private fun commit(path: String, overwrite: Boolean) = buildJsonObject {
        put("path", api(path))
        put("mode", if (overwrite) "overwrite" else "add")
        put("autorename", false); put("mute", true)
    }

    /**
     * One RPC call. An endpoint without arguments gets the JSON `null`: with no body, Android's
     * HttpURLConnection labels a POST as a form, and Dropbox turns that down.
     */
    private suspend fun rpc(endpoint: String, body: JsonObject?, idempotent: Boolean = false): String =
        http.text("POST", "$API/$endpoint", (body?.toString() ?: "null").toByteArray(), "application/json", idempotent = idempotent)

    /** An RPC call that only reads, so it's safe to send again after a network error. */
    private suspend fun read(endpoint: String, body: JsonObject?): String = rpc(endpoint, body, idempotent = true)

    /** Dropbox's root is the empty string. */
    private fun api(path: String) = if (path == "/" || path.isEmpty()) "" else path.trimEnd('/')

    /** JSON for the Dropbox-API-Arg header: non-ASCII as \uXXXX, which HTTP headers need. */
    private fun argHeader(o: JsonObject): String = buildString {
        for (ch in o.toString()) if (ch.code in 0x20..0x7e) append(ch) else append("\\u%04x".format(ch.code))
    }

    private fun describe(code: Int, body: String?): CloudHttpException {
        val summary = body?.let { runCatching { json.decodeFromString(DbxError.serializer(), it).summary }.getOrNull() }
        val message = when {
            summary?.contains("insufficient_space") == true -> "Your Dropbox storage is full"
            summary?.contains("not_found") == true -> "That's no longer in Dropbox"
            summary?.contains("conflict") == true -> "That already exists in Dropbox"
            summary?.contains("no_write_permission") == true || summary?.contains("restricted_content") == true ->
                "You don't have permission to do that in Dropbox"
            summary?.contains("missing_scope") == true ->
                "This app's Dropbox permissions are incomplete: tick files.metadata.read/write and files.content.read/write in the App Console, then sign in again"
            code == 401 -> "Dropbox turned down the sign-in"
            code == 429 -> "Dropbox is busy; try again in a moment"
            else -> summary ?: body?.take(200) ?: "Dropbox error $code"
        }
        return CloudHttpException(code, summary, message)
    }

    private companion object {
        const val API = "https://api.dropboxapi.com/2"
        const val CONTENT = "https://content.dropboxapi.com/2"
    }
}
