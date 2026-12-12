package com.trydent.files.core.cloud.onedrive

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
import com.trydent.files.core.vfs.FileKind
import com.trydent.files.core.vfs.FileSystem
import com.trydent.files.core.vfs.FsException
import com.trydent.files.core.vfs.FsLocation
import kotlinx.coroutines.Deferred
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
import java.util.concurrent.ConcurrentHashMap

/**
 * One OneDrive (personal or work/school) as a file system. Graph is path-addressed, so the app's
 * paths are the drive's paths: "/" is the top, "/Pictures/beach.jpg" a file.
 */
class OneDriveFileSystem(
    override val id: String,
    private val account: CloudAccount,
    tokens: TokenSource,
    private val thumbDir: File,
    private val labelOf: () -> String,
) : FileSystem, CloudThumbSource {
    override val label: String get() = labelOf()
    override val capabilities = emptySet<Capability>()
    override val isRemote = true
    /** Deleted items go to the OneDrive recycle bin. */
    override val deleteGoesToTrash = true
    override val searchesNames get() = true

    val api = OneDriveApi(tokens)

    override suspend fun list(path: String): List<FileItem> {
        val p = clean(path)
        return api.list(p).filter { it.deleted == null }.map { item(child(p, it.name), it) }
    }

    override suspend fun stat(path: String): FileItem {
        val p = clean(path)
        if (p == "/") return FileItem(FsLocation(id, "/"), true, 0, 0)
        return item(p, api.stat(p))
    }

    override suspend fun exists(path: String): Boolean = try {
        api.stat(clean(path)); true
    } catch (e: CloudHttpException) {
        if (e.code == 404) false else throw e
    }

    override suspend fun mkdir(path: String) {
        val p = clean(path)
        api.mkdir(parentOf(p), nameOf(p))
    }

    override suspend fun createFile(path: String) { api.putSmall(clean(path), ByteArray(0), replace = false) }

    override suspend fun delete(path: String) { api.delete(clean(path)) }

    override suspend fun rename(path: String, newName: String): String {
        val p = clean(path)
        api.rename(p, newName)
        return child(parentOf(p), newName)
    }

    override suspend fun move(src: String, dst: String): Boolean {
        val d = clean(dst)
        api.move(clean(src), parentOf(d), nameOf(d))
        return true
    }

    override suspend fun copyWithin(src: String, dst: String): Boolean {
        val d = clean(dst)
        api.copy(clean(src), parentOf(d), nameOf(d))
        return true
    }

    override suspend fun openInput(path: String): InputStream = api.download(clean(path))

    override suspend fun openInput(path: String, offset: Long): InputStream = api.download(clean(path), offset)

    /** Written to a temporary file and uploaded when closed; [Abortable.abort] drops it. */
    override suspend fun openOutput(path: String): OutputStream {
        val dir = File(thumbDir.parentFile, "cloud-upload").also { it.mkdirs() }
        return Upload(clean(path), File(dir, "${UUID.randomUUID()}.tmp"))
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
            if (size <= SMALL) { api.putSmall(path, tmp.readBytes()); return }
            val url = api.uploadSession(path)
            try {
                tmp.inputStream().use { input ->
                    val buf = ByteArray(CHUNK)
                    var sent = 0L
                    while (sent < size) {
                        var n = 0
                        while (n < buf.size) { val r = input.read(buf, n, buf.size - n); if (r < 0) break; n += r }
                        if (n == 0) break
                        api.uploadChunk(url, sent, if (n == buf.size) buf else buf.copyOf(n), size)
                        sent += n
                    }
                }
            } catch (e: Exception) {
                api.cancelUpload(url)
                throw e
            }
        }
    }

    override suspend fun webLink(path: String): String? {
        val p = clean(path)
        return runCatching { api.stat(p).webUrl }.getOrNull() ?: if (p == "/") "https://onedrive.live.com/" else null
    }

    // ---- search and index ----

    override suspend fun searchNames(terms: List<String>, extensions: Set<String>, under: String?): List<FileItem> {
        val exts = extensions.map { it.lowercase().removePrefix(".") }.filter { it.isNotEmpty() }.distinct()
        // A search by type alone asks once per extension: one query can't name several.
        val queries = terms.joinToString(" ").takeIf { it.isNotBlank() }?.let { listOf(it) } ?: exts
        if (queries.isEmpty()) return emptyList()
        val within = under?.let { clean(it) }?.takeIf { it != "/" }
        val ownDrive = runCatching { api.driveId() }.getOrNull()
        val folders = ConcurrentHashMap<String, Deferred<String?>>()
        return coroutineScope {
            val found = queries.map { q -> async { api.search(q, SEARCH_LIMIT) } }.awaitAll().flatten().distinctBy { it.id }
            found.map { f ->
                async {
                    if (f.deleted != null) return@async null
                    val name = f.name.lowercase()
                    if (terms.any { it.lowercase() !in name }) return@async null
                    if (exts.isNotEmpty() && !f.isFolder && name.substringAfterLast('.', "") !in exts) return@async null
                    val ref = f.parentReference ?: return@async null
                    // Something in another drive (shared with the user) has no path in this one.
                    if (ref.driveId != null && ownDrive != null && !ref.driveId.equals(ownDrive, ignoreCase = true)) return@async null
                    // Search results often come without the parent's path: look the folder up by id.
                    val parent = ref.path?.let { Uri.decode(it.substringAfter("root:", "")).trimEnd('/').ifEmpty { "/" } }
                        ?: ref.id?.let { id -> folders.computeIfAbsent(id) { async { runCatching { api.folderPath(id) }.getOrNull() } }.await() }
                        ?: return@async null
                    val p = child(parent.ifEmpty { "/" }, f.name)
                    if (within != null && !p.startsWith("$within/")) return@async null
                    item(p, f)
                }
            }.awaitAll().filterNotNull()
        }
    }

    /** The whole drive from the delta feed (every item with its parent's id), placed under its folders. Null for a sub-folder: that's walked. */
    override suspend fun listTree(root: String, progress: (Int) -> Unit): Map<String, List<FileItem>>? {
        if (clean(root) != "/") return null
        val rootId = api.rootId()
        val all = api.everything(progress).filter { it.deleted == null && it.id != rootId }
        val byParent = HashMap<String, MutableList<GraphItem>>()
        for (f in all) f.parentReference?.id?.let { byParent.getOrPut(it) { ArrayList() } += f }
        val out = HashMap<String, List<FileItem>>()
        val queue = ArrayDeque<Pair<String, String>>().apply { add(rootId to "/") }
        val seen = HashSet<String>()
        while (queue.isNotEmpty()) {
            val (folder, path) = queue.removeFirst()
            if (!seen.add(folder)) continue
            val kids = byParent[folder].orEmpty()
            out[path] = kids.map { item(child(path, it.name), it) }
            for (k in kids) if (k.isFolder) queue.addLast(k.id to child(path, k.name))
        }
        return out
    }

    // ---- thumbnails ----

    override suspend fun thumbnail(t: CloudThumb, px: Int): File = withContext(Dispatchers.IO) {
        val (size, key) = if (px <= 256) "medium" to 256 else "large" to 1024
        val file = File(thumbDir, t.cacheName(key))
        if (file.length() > 0) return@withContext file
        val bytes = api.thumbnail(t.path, size)
        thumbDir.mkdirs()
        val tmp = File(thumbDir, "${file.name}.tmp")
        tmp.writeBytes(bytes)
        tmp.renameTo(file)
        file
    }

    private fun item(path: String, f: GraphItem): FileItem {
        val modified = f.lastModifiedDateTime?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L
        val dir = f.isFolder
        val kind = FileKind.of(f.name.substringAfterLast('.', "").lowercase())
        return FileItem(
            location = FsLocation(id, path),
            isDirectory = dir,
            size = if (dir) 0 else f.size,
            lastModified = modified,
            childCount = f.folder?.childCount,
            preview = if (!dir && f.size > 0 && (kind == FileKind.Image || kind == FileKind.Video)) CloudThumb(id, path, modified) else null,
        )
    }

    companion object {
        /** Graph takes files up to 4 MB in a single request. */
        private const val SMALL = 4L * 1024 * 1024
        /** Upload session pieces must be multiples of 320 KiB: 32 of them. */
        private const val CHUNK = 32 * 320 * 1024
        private const val SEARCH_LIMIT = 300

        fun clean(path: String) = path.trimEnd('/').ifEmpty { "/" }
        private fun parentOf(path: String) = path.substringBeforeLast('/').ifEmpty { "/" }
        private fun nameOf(path: String) = path.substringAfterLast('/')
        private fun child(parent: String, name: String) = if (parent == "/") "/$name" else "$parent/$name"
    }
}

object OneDriveBackend : CloudBackend {
    override suspend fun profile(tokens: TokenSource): CloudAccount {
        val u = OneDriveApi(tokens).me()
        if (u.id.isEmpty()) throw FsException("Couldn't read which Microsoft account this is")
        return CloudAccount(u.id, u.displayName, u.mail ?: u.userPrincipalName)
    }

    override fun create(fsId: String, account: CloudAccount, tokens: TokenSource, thumbDir: File, label: () -> String): FileSystem =
        OneDriveFileSystem(fsId, account, tokens, thumbDir, label)

    override suspend fun storage(fs: FileSystem): CloudStorage? =
        (fs as OneDriveFileSystem).api.quota()?.let { CloudStorage(it.used, it.total?.takeIf { t -> t > 0 }) }
}
