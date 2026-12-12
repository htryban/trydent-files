package com.trydent.files.core.cloud.dropbox

import android.net.Uri
import com.trydent.files.core.cloud.drive.TokenSource
import com.trydent.files.core.cloud.oauth.CloudAccount
import com.trydent.files.core.cloud.oauth.CloudBackend
import com.trydent.files.core.cloud.oauth.CloudHttpException
import com.trydent.files.core.cloud.oauth.CloudStorage
import com.trydent.files.core.cloud.oauth.CloudThumb
import com.trydent.files.core.cloud.oauth.CloudThumbSource
import com.trydent.files.core.cloud.oauth.cacheName
import com.trydent.files.core.vfs.Abortable
import com.trydent.files.core.vfs.Capability
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileSystem
import com.trydent.files.core.vfs.FsException
import com.trydent.files.core.vfs.FsLocation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.util.UUID

/**
 * One Dropbox account as a file system. Dropbox is path-addressed (and case-insensitive), so the
 * app's paths are Dropbox's paths: "/" is the top, "/Photos/beach.jpg" a file.
 */
class DropboxFileSystem(
    override val id: String,
    private val account: CloudAccount,
    tokens: TokenSource,
    private val thumbDir: File,
    private val labelOf: () -> String,
) : FileSystem, CloudThumbSource {
    override val label: String get() = labelOf()
    override val capabilities = emptySet<Capability>()
    override val isRemote = true
    /** Dropbox keeps deleted files for 30 days (180 on some plans). */
    override val deleteGoesToTrash = true
    override val searchesNames get() = true

    val api = DropboxApi(tokens)

    override suspend fun list(path: String): List<FileItem> {
        val p = clean(path)
        return try {
            api.list(p).filter { it.tag == "file" || it.isFolder }.map { item(child(p, it.name), it) }
        } catch (e: CloudHttpException) {
            if (e.reason?.contains("not_folder") == true) throw FsException("“${nameOf(p)}” isn't a folder")
            throw e
        }
    }

    override suspend fun stat(path: String): FileItem {
        val p = clean(path)
        if (p == "/") return FileItem(FsLocation(id, "/"), true, 0, 0)
        return item(p, api.metadata(p))
    }

    override suspend fun exists(path: String): Boolean = try {
        stat(path); true
    } catch (e: CloudHttpException) {
        if (e.notFound) false else throw e
    }

    override suspend fun mkdir(path: String) { api.createFolder(clean(path)) }

    override suspend fun createFile(path: String) { api.upload(clean(path), ByteArray(0), overwrite = false) }

    override suspend fun delete(path: String) { api.delete(clean(path)) }

    override suspend fun rename(path: String, newName: String): String {
        val p = clean(path)
        val dst = child(parentOf(p), newName)
        if (dst != p) api.move(p, dst)
        return dst
    }

    override suspend fun move(src: String, dst: String): Boolean { api.move(clean(src), clean(dst)); return true }

    override suspend fun copyWithin(src: String, dst: String): Boolean { api.copy(clean(src), clean(dst)); return true }

    override suspend fun openInput(path: String): InputStream = api.download(clean(path))

    override suspend fun openInput(path: String, offset: Long): InputStream = api.download(clean(path), offset)

    /** Written to a temporary file and uploaded when closed; [Abortable.abort] drops it. */
    override suspend fun openOutput(path: String): OutputStream {
        val p = clean(path)
        thumbDir.parentFile?.let { File(it, "cloud-upload").mkdirs() }
        val tmp = File(thumbDir.parentFile, "cloud-upload/${UUID.randomUUID()}.tmp")
        return Upload(p, tmp)
    }

    private inner class Upload(private val path: String, private val tmp: File) : OutputStream(), Abortable {
        private val out = tmp.outputStream().buffered(64 * 1024)
        private var finished = false

        override fun write(b: Int) = out.write(b)
        override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)

        override fun close() {
            if (finished) return
            finished = true
            try {
                out.close() // the last flush can fail too (a full cache): the temp file still goes
                runBlocking(Dispatchers.IO) { send() }
            } finally {
                tmp.delete()
            }
        }

        override fun abort() {
            if (finished) return
            finished = true
            runCatching { out.close() }
            tmp.delete()
        }

        private suspend fun send() {
            val size = tmp.length()
            if (size <= CHUNK) { api.upload(path, tmp.readBytes()); return }
            tmp.inputStream().use { input ->
                var session: String? = null
                var sent = 0L
                val buf = ByteArray(CHUNK.toInt())
                while (true) {
                    val n = readFully(input, buf)
                    val last = sent + n >= size
                    val chunk = if (n == buf.size) buf else buf.copyOf(n)
                    when {
                        session == null -> session = api.sessionStart(chunk).also { if (last) { api.sessionFinish(it, n.toLong(), ByteArray(0), path); return } }
                        last -> { api.sessionFinish(session, sent, chunk, path); return }
                        else -> api.sessionAppend(session, sent, chunk)
                    }
                    sent += n
                }
            }
        }

        private fun readFully(input: InputStream, buf: ByteArray): Int {
            var n = 0
            while (n < buf.size) { val r = input.read(buf, n, buf.size - n); if (r < 0) break; n += r }
            return n
        }
    }

    override suspend fun webLink(path: String): String? {
        val p = clean(path)
        if (p == "/") return "https://www.dropbox.com/home"
        val isDir = runCatching { stat(p).isDirectory }.getOrDefault(true)
        val enc = { s: String -> s.split('/').joinToString("/") { Uri.encode(it) } }
        return if (isDir) "https://www.dropbox.com/home${enc(p)}"
        else "https://www.dropbox.com/home${enc(parentOf(p).let { if (it == "/") "" else it })}?preview=${Uri.encode(nameOf(p))}"
    }

    // ---- search and index ----

    override suspend fun searchNames(terms: List<String>, extensions: Set<String>, under: String?): List<FileItem> {
        val exts = extensions.map { it.lowercase().removePrefix(".") }.filter { it.isNotEmpty() }.distinct()
        // A search by type alone asks once per extension: one query can't name several.
        val queries = terms.joinToString(" ").takeIf { it.isNotBlank() }?.let { listOf(it) } ?: exts
        if (queries.isEmpty()) return emptyList()
        val within = under?.let { clean(it) }?.takeIf { it != "/" }.orEmpty()
        val found = coroutineScope { queries.map { q -> async { api.search(q, within, SEARCH_LIMIT) } }.awaitAll() }
        return found.flatten().mapNotNull { e ->
            val p = e.pathDisplay ?: return@mapNotNull null
            val name = e.name.lowercase()
            if (terms.any { it.lowercase() !in name }) return@mapNotNull null
            if (exts.isNotEmpty() && !e.isFolder && name.substringAfterLast('.', "") !in exts) return@mapNotNull null
            if (e.tag != "file" && !e.isFolder) null else item(p, e)
        }.distinctBy { it.location.path }
    }

    /** The whole of Dropbox in one recursive listing, grouped by folder. */
    override suspend fun listTree(root: String, progress: (Int) -> Unit): Map<String, List<FileItem>> {
        val base = clean(root)
        val out = HashMap<String, MutableList<FileItem>>()
        out[base] = ArrayList()
        for (e in api.list(base, recursive = true, progress = progress)) {
            val p = e.pathDisplay ?: continue
            if (e.tag != "file" && !e.isFolder) continue
            if (e.isFolder) out.getOrPut(p) { ArrayList() }
            out.getOrPut(parentOf(p)) { ArrayList() } += item(p, e)
        }
        return out
    }

    // ---- thumbnails ----

    override suspend fun thumbnail(t: CloudThumb, px: Int): File = withContext(Dispatchers.IO) {
        val (size, key) = when { px <= 256 -> "w256h256" to 256; px <= 512 -> "w640h480" to 512; else -> "w1024h768" to 1024 }
        val file = File(thumbDir, t.cacheName(key))
        if (file.length() > 0) return@withContext file
        val bytes = api.thumbnail(t.path, size)
        thumbDir.mkdirs()
        val tmp = File(thumbDir, "${file.name}.tmp")
        tmp.writeBytes(bytes)
        tmp.renameTo(file)
        file
    }

    private fun item(path: String, e: DbxEntry): FileItem {
        val modified = (e.serverModified ?: e.clientModified)?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L
        val dir = e.isFolder
        val ext = e.name.substringAfterLast('.', "").lowercase()
        return FileItem(
            location = FsLocation(id, path),
            isDirectory = dir,
            size = if (dir) 0 else e.size,
            lastModified = modified,
            preview = if (!dir && ext in THUMB_EXT && e.size in 1..MAX_THUMB_SOURCE) CloudThumb(id, path, modified) else null,
        )
    }

    companion object {
        /** Whole-file upload limit; bigger files go up in an upload session of chunks this size. */
        private const val CHUNK = 8L * 1024 * 1024
        private const val SEARCH_LIMIT = 300
        private const val MAX_THUMB_SOURCE = 20L * 1024 * 1024
        /** What get_thumbnail_v2 can make a picture of. */
        private val THUMB_EXT = setOf("jpg", "jpeg", "png", "tiff", "tif", "gif", "webp", "ppm", "bmp")

        fun clean(path: String) = path.trimEnd('/').ifEmpty { "/" }
        private fun parentOf(path: String) = path.substringBeforeLast('/').ifEmpty { "/" }
        private fun nameOf(path: String) = path.substringAfterLast('/')
        private fun child(parent: String, name: String) = if (parent == "/") "/$name" else "$parent/$name"
    }
}

object DropboxBackend : CloudBackend {
    override suspend fun profile(tokens: TokenSource): CloudAccount {
        val a = DropboxApi(tokens).account()
        return CloudAccount(a.accountId.removePrefix("dbid:"), a.name?.displayName, a.email)
    }

    override fun create(fsId: String, account: CloudAccount, tokens: TokenSource, thumbDir: File, label: () -> String): FileSystem =
        DropboxFileSystem(fsId, account, tokens, thumbDir, label)

    override suspend fun storage(fs: FileSystem): CloudStorage? {
        val u = (fs as DropboxFileSystem).api.usage()
        return CloudStorage(u.used, u.allocation?.allocated)
    }

    override suspend fun revoke(tokens: TokenSource) { DropboxApi(tokens).revoke() }
}
