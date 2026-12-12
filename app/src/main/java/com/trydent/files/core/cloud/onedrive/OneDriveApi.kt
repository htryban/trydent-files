package com.trydent.files.core.cloud.onedrive

import android.net.Uri
import com.trydent.files.core.cloud.drive.TokenSource
import com.trydent.files.core.cloud.oauth.CloudHttp
import com.trydent.files.core.cloud.oauth.CloudHttpException
import com.trydent.files.core.cloud.oauth.ClosingInput
import com.trydent.files.core.vfs.FsException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.InputStream
import java.net.HttpURLConnection

@Serializable
data class GraphParent(val id: String? = null, val path: String? = null, val driveId: String? = null)

@Serializable
data class GraphFolder(val childCount: Int? = null)

@Serializable
data class GraphItem(
    val id: String = "",
    val name: String = "",
    val size: Long = 0,
    val lastModifiedDateTime: String? = null,
    val folder: GraphFolder? = null,
    val file: JsonObject? = null,
    val webUrl: String? = null,
    val parentReference: GraphParent? = null,
    val deleted: JsonObject? = null,
    @SerialName("package") val pkg: JsonObject? = null,
) {
    val isFolder get() = folder != null
}

@Serializable
private data class GraphPage(
    val value: List<GraphItem> = emptyList(),
    @SerialName("@odata.nextLink") val next: String? = null,
    @SerialName("@odata.deltaLink") val delta: String? = null,
)

@Serializable
data class GraphUser(val id: String = "", val displayName: String? = null, val mail: String? = null, val userPrincipalName: String? = null)

@Serializable
data class GraphQuota(val used: Long = 0, val total: Long? = null)

@Serializable
private data class GraphDrive(val id: String = "", val quota: GraphQuota? = null)

@Serializable
private data class GraphUpload(val uploadUrl: String)

@Serializable
private data class GraphMonitor(val status: String? = null, val errorCode: String? = null)

@Serializable
private data class GraphError(val error: GraphErrorInfo? = null)

@Serializable
private data class GraphErrorInfo(val code: String? = null, val message: String? = null)

/** The parts of Microsoft Graph (v1.0, OneDrive) the file manager needs, addressed by path. */
class OneDriveApi(tokens: TokenSource) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val http = CloudHttp("OneDrive", tokens, ::describe)

    // ---- reading ----

    suspend fun me(): GraphUser = json.decodeFromString(GraphUser.serializer(), http.text("GET", "$GRAPH/me?\$select=id,displayName,mail,userPrincipalName"))

    suspend fun quota(): GraphQuota? =
        json.decodeFromString(GraphDrive.serializer(), http.text("GET", "$GRAPH/me/drive?\$select=quota")).quota

    suspend fun stat(path: String): GraphItem =
        json.decodeFromString(GraphItem.serializer(), http.text("GET", "${item(path)}?\$select=$FIELDS"))

    suspend fun list(path: String): List<GraphItem> =
        pages("${item(path, "children")}?\$select=$FIELDS&\$top=1000")

    /** Items whose names match [query], following the paging up to [limit]. */
    suspend fun search(query: String, limit: Int): List<GraphItem> =
        pages("$GRAPH/me/drive/root/search(q='${query.replace("'", "''").let { Uri.encode(it) }}')?\$select=$FIELDS,parentReference&\$top=200", limit)

    /** Every item of the drive through the delta feed, which lists everything with its parent's id. [progress]: items so far. */
    suspend fun everything(progress: (Int) -> Unit): List<GraphItem> {
        val out = ArrayList<GraphItem>()
        var url: String? = "$GRAPH/me/drive/root/delta?\$select=id,name,size,lastModifiedDateTime,folder,file,parentReference,deleted&\$top=1000"
        while (url != null) {
            val page = json.decodeFromString(GraphPage.serializer(), http.text("GET", url))
            out += page.value
            progress(out.size)
            url = page.next
        }
        return out
    }

    /** The id of the user's own drive. */
    suspend fun driveId(): String = json.decodeFromString(GraphDrive.serializer(), http.text("GET", "$GRAPH/me/drive?\$select=id")).id

    /** The path of the folder with [id] in the user's drive, "/" for its root. */
    suspend fun folderPath(id: String): String {
        val f = json.decodeFromString(GraphItem.serializer(), http.text("GET", "$GRAPH/me/drive/items/$id?\$select=id,name,parentReference"))
        val parent = f.parentReference?.path ?: return "/" // only the root has no parent
        val dir = Uri.decode(parent.substringAfter("root:", "")).trimEnd('/')
        return "$dir/${f.name}"
    }

    suspend fun rootId(): String = json.decodeFromString(GraphItem.serializer(), http.text("GET", "$GRAPH/me/drive/root?\$select=id")).id

    private suspend fun pages(first: String, limit: Int = Int.MAX_VALUE): List<GraphItem> {
        val out = ArrayList<GraphItem>()
        var url: String? = first
        while (url != null && out.size < limit) {
            val page = json.decodeFromString(GraphPage.serializer(), http.text("GET", url))
            out += page.value
            url = page.next
        }
        return out
    }

    // ---- changing ----

    suspend fun mkdir(parent: String, name: String): GraphItem {
        val body = buildJsonObject {
            put("name", name); putJsonObject("folder") {}; put("@microsoft.graph.conflictBehavior", "fail")
        }
        return json.decodeFromString(GraphItem.serializer(), http.text("POST", item(parent, "children"), body.toString().toByteArray(), "application/json"))
    }

    suspend fun delete(path: String) { http.connect("DELETE", item(path)).disconnect() }

    suspend fun rename(path: String, newName: String) { patch(path, buildJsonObject { put("name", newName) }) }

    suspend fun move(path: String, newParent: String, name: String) {
        patch(path, buildJsonObject {
            put("name", name)
            putJsonObject("parentReference") { put("path", parentRef(newParent)) }
        })
    }

    private suspend fun patch(path: String, body: JsonObject) {
        http.text("PATCH", item(path), body.toString().toByteArray(), "application/json")
    }

    /** Copies on the server; waits for it, since Graph does it in the background. */
    suspend fun copy(path: String, newParent: String, name: String) {
        val body = buildJsonObject {
            put("name", name)
            putJsonObject("parentReference") { put("path", parentRef(newParent)) }
        }
        val conn = http.connect("POST", item(path, "copy") + "?@microsoft.graph.conflictBehavior=fail", body.toString().toByteArray(), "application/json", accept = setOf(202))
        val monitor = conn.getHeaderField("Location")
        conn.disconnect()
        if (monitor == null) return
        repeat(600) {
            delay(1000)
            // The monitor URL is pre-authenticated: no Authorization header, and it answers 303 when done.
            val m = http.connect("GET", monitor, auth = false, follow = false, accept = setOf(202, 302, 303))
            try {
                if (m.responseCode in 300..399) return
                val st = json.decodeFromString(GraphMonitor.serializer(), m.inputStream.bufferedReader().use { it.readText() })
                when (st.status) {
                    "completed" -> return
                    "failed" -> throw FsException("OneDrive couldn't copy that (${st.errorCode ?: "failed"})")
                }
            } finally { m.disconnect() }
        }
        throw FsException("OneDrive is taking too long to copy that; it may still finish")
    }

    // ---- content ----

    /** The file's bytes from [offset] on: Graph redirects to a pre-authenticated URL, which takes the Range header. */
    suspend fun download(path: String, offset: Long = 0): InputStream = withContext(Dispatchers.IO) {
        val conn = redirected(item(path, "content"), if (offset > 0) mapOf("Range" to "bytes=$offset-") else emptyMap())
        ClosingInput(conn, conn.inputStream)
    }

    suspend fun thumbnail(path: String, size: String): ByteArray = withContext(Dispatchers.IO) {
        val conn = redirected(item(path, "thumbnails/0/$size/content"), emptyMap())
        try { conn.inputStream.use { it.readBytes() } } finally { conn.disconnect() }
    }

    /** GET [url] with the token; if it answers with a redirect, GET that without the token. */
    private suspend fun redirected(url: String, headers: Map<String, String>): HttpURLConnection {
        val first = http.connect("GET", url, headers = headers, follow = false, accept = setOf(301, 302, 303, 307, 308))
        if (first.responseCode !in 300..399) return first
        val target = first.getHeaderField("Location")
        first.disconnect()
        if (target == null) throw FsException("OneDrive didn't say where the file is")
        return http.connect("GET", target, headers = headers, auth = false)
    }

    /** A small file in one request (up to 4 MB). */
    suspend fun putSmall(path: String, data: ByteArray, replace: Boolean = true): GraphItem = withContext(Dispatchers.IO) {
        val url = item(path, "content") + "?@microsoft.graph.conflictBehavior=" + if (replace) "replace" else "fail"
        json.decodeFromString(GraphItem.serializer(), http.text("PUT", url, data, "application/octet-stream"))
    }

    suspend fun uploadSession(path: String): String = withContext(Dispatchers.IO) {
        val body = buildJsonObject { putJsonObject("item") { put("@microsoft.graph.conflictBehavior", "replace") } }
        json.decodeFromString(GraphUpload.serializer(), http.text("POST", item(path, "createUploadSession"), body.toString().toByteArray(), "application/json")).uploadUrl
    }

    /** One piece of an upload session ([from]..[from]+len-1 of [total]); a multiple of 320 KiB unless it is the last. */
    suspend fun uploadChunk(url: String, from: Long, data: ByteArray, total: Long) = withContext(Dispatchers.IO) {
        http.connect(
            "PUT", url, data, "application/octet-stream", mapOf("Content-Range" to "bytes $from-${from + data.size - 1}/$total"),
            auth = false, accept = setOf(202),
        ).disconnect()
    }

    suspend fun cancelUpload(url: String) { runCatching { http.connect("DELETE", url, auth = false).disconnect() } }

    // ---- plumbing ----

    /** Graph's URL for the item at [path], optionally with a sub-resource. */
    private fun item(path: String, sub: String? = null): String {
        val p = path.trim('/')
        val base = if (p.isEmpty()) "$GRAPH/me/drive/root" else "$GRAPH/me/drive/root:/" + p.split('/').joinToString("/") { Uri.encode(it) }
        return when {
            sub == null -> base
            p.isEmpty() -> "$base/$sub"
            else -> "$base:/$sub"
        }
    }

    /** parentReference.path for a folder: "/drive/root:/a/b". */
    private fun parentRef(path: String): String = "/drive/root:" + path.trimEnd('/').let { if (it.isEmpty()) "" else it }

    private fun describe(code: Int, body: String?): CloudHttpException {
        val info = body?.let { runCatching { json.decodeFromString(GraphError.serializer(), it).error }.getOrNull() }
        val c = info?.code
        val message = when {
            c == "nameAlreadyExists" -> "That already exists in OneDrive"
            c == "itemNotFound" || code == 404 -> "That's no longer in OneDrive"
            c == "quotaLimitReached" || code == 507 -> "Your OneDrive storage is full"
            c == "accessDenied" || code == 403 -> "You don't have permission to do that in OneDrive"
            code == 401 -> "OneDrive turned down the sign-in"
            code == 429 || code == 503 -> "OneDrive is busy; try again in a moment"
            else -> info?.message ?: "OneDrive error $code"
        }
        return CloudHttpException(code, c, message)
    }

    private companion object {
        const val GRAPH = "https://graph.microsoft.com/v1.0"
        const val FIELDS = "id,name,size,lastModifiedDateTime,folder,file,webUrl,package"
    }
}
