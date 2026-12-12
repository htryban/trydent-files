package com.trydent.files.core.cloud.drive

import android.util.Log
import android.webkit.MimeTypeMap
import com.trydent.files.BuildConfig
import com.trydent.files.core.vfs.Capability
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileSystem
import com.trydent.files.core.vfs.FsException
import com.trydent.files.core.vfs.FsLocation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicIntegerArray

/** A Drive thumbnail for Coil: [version] changes when the file does, so old thumbnails aren't reused. */
data class DriveThumb(val fsId: String, val fileId: String, val link: String, val version: Long)

/**
 * One Google account's Drive as a file system.
 *
 * Drive knows files by id, and a folder can hold several items with the same name; the rest
 * of the app works with paths. So paths are made of names, Drive's way of showing them:
 *   /My Drive/Photos/beach.jpg, /Shared with me/Trip, /Shared drives/Team/Plans
 * Listing a folder records the id behind each child's path. A path that hasn't been seen yet
 * (a saved screen after a restart) is found by listing its parents. A "/" inside a name shows
 * as "∕", and a second item of the same name in one folder gets a mark: "beach ⁽²⁾.jpg".
 */
class DriveFileSystem(
    val email: String,
    tokens: TokenSource,
    private val thumbDir: File,
    private val labelOf: () -> String,
) : FileSystem {
    override val id = idFor(email)
    override val label: String get() = labelOf()
    override val capabilities = emptySet<Capability>()
    override val rootPath = "/$MY_DRIVE"
    override val isRemote = true
    override val deleteGoesToTrash = true

    val api = DriveApi(tokens)

    /** What a path stands for. [id] is the item itself; [target] is what a shortcut points at. */
    private class Node(val id: String, val target: String, val mime: String, val driveId: String?, val file: DriveFile?)

    private val nodes = ConcurrentHashMap<String, Node>()
    /** Folders listed so far, with the paths of their children. */
    private val listed = ConcurrentHashMap<String, Set<String>>()
    /** Folder id to path, for placing search results. */
    private val folderPaths = ConcurrentHashMap<String, String>()
    @Volatile private var rootId: String? = null
    @Volatile private var drives: List<SharedDrive>? = null

    private class NotFound(path: String) : FsException("“${path.substringAfterLast('/')}” isn't in Google Drive")

    // ---- reading ----

    override suspend fun list(path: String): List<FileItem> {
        val p = clean(path)
        return when (p) {
            "/" -> buildList {
                add(virtualItem("/$MY_DRIVE"))
                add(virtualItem("/$SHARED_WITH_ME"))
                if (runCatching { sharedDrives(refresh = true) }.getOrDefault(emptyList()).isNotEmpty()) add(virtualItem("/$SHARED_DRIVES"))
            }
            "/$SHARED_DRIVES" -> {
                val list = sharedDrives(refresh = true)
                val placed = HashSet<String>()
                list.map { d ->
                    val path = child(p, unique(segment(d.name), placed))
                    remember(path, Node(d.id, d.id, FOLDER, d.id, null))
                    virtualItem(path)
                }.also { forgetGone(p, placed.mapTo(HashSet()) { child(p, it) }) }
            }
            "/$SHARED_WITH_ME" -> place(p, api.list("sharedWithMe = true and trashed = false"))
            else -> {
                val n = node(p)
                if (n.mime != FOLDER) throw FsException("“${nameOf(p)}” isn't a folder")
                place(p, api.list("'${n.target}' in parents and trashed = false", driveId = n.driveId))
            }
        }
    }

    override suspend fun stat(path: String): FileItem {
        val p = clean(path)
        if (isVirtual(p) || p == "/$MY_DRIVE") return virtualItem(p)
        val n = node(p)
        if (n.file == null) return virtualItem(p) // a shared drive's top
        val fresh = runCatching { api.get(n.id) }.getOrNull() ?: n.file
        return item(p, fresh)
    }

    override suspend fun exists(path: String): Boolean = try {
        node(clean(path)); true
    } catch (_: NotFound) {
        false
    }

    override suspend fun details(path: String): Map<String, String> {
        val n = node(clean(path))
        if (n.file == null) return emptyMap()
        val f = api.get(n.id, DriveApi.DETAIL_FIELDS)
        return buildMap {
            GOOGLE_TYPES[f.shortcutDetails?.targetMimeType ?: f.mimeType]?.let { put("Kind", it) }
            if (f.shortcutDetails != null) put("Kind", "Shortcut")
            f.owners?.firstOrNull()?.let { o -> put("Owner", listOfNotNull(o.displayName, o.emailAddress).joinToString(" · ")) }
            f.lastModifyingUser?.displayName?.let { put("Last changed by", it) }
            f.shared?.let { put("Shared", if (it) "Yes" else "No") }
            f.description?.takeIf { it.isNotBlank() }?.let { put("Description", it) }
        }
    }

    override suspend fun webLink(path: String): String? {
        val n = node(clean(path))
        if (n.file == null) return if (n.driveId != null) "https://drive.google.com/drive/folders/${n.driveId}" else null
        return n.file.webViewLink ?: api.get(n.id, "webViewLink").webViewLink
    }

    override fun opensOnWeb(item: FileItem) =
        item.exportExtension != null || item.mimeType?.startsWith(GOOGLE_PREFIX) == true

    override suspend fun openInput(path: String): InputStream = openInput(path, 0L)

    override suspend fun openInput(path: String, offset: Long): InputStream {
        val p = clean(path)
        val n = node(p)
        if (n.mime == FOLDER) {
            throw FsException(if (n.id != n.target) "“${nameOf(p)}” is a shortcut to a folder: open it to copy what's inside" else "“${nameOf(p)}” is a folder")
        }
        if (n.mime.startsWith(GOOGLE_PREFIX)) {
            val export = EXPORTS[n.mime] ?: throw FsException("“${nameOf(p)}” only opens in Google Drive on the web")
            return api.download(n.target, export.mime)
        }
        return api.download(n.target, offset = offset)
    }

    // ---- changing ----

    override suspend fun mkdir(path: String) {
        val p = clean(path)
        val parent = writable(parentOf(p))
        if (exists(p)) throw FsException("“${nameOf(p)}” already exists")
        val f = api.create(metadata(realName(nameOf(p)), parent.target, FOLDER))
        added(p, f)
    }

    override suspend fun createFile(path: String) {
        val p = clean(path)
        val parent = writable(parentOf(p))
        if (exists(p)) throw FsException("“${nameOf(p)}” already exists")
        val name = realName(nameOf(p))
        added(p, api.create(metadata(name, parent.target, mimeFor(name))))
    }

    /** Moves to Drive's trash, where it stays for 30 days. */
    override suspend fun delete(path: String) {
        val p = clean(path)
        val n = realNode(p)
        api.update(n.id, buildJsonObject { put("trashed", true) })
        gone(p)
    }

    override suspend fun rename(path: String, newName: String): String {
        val p = clean(path)
        val n = realNode(p)
        val dst = child(parentOf(p), segment(newName))
        if (dst != p && exists(dst)) throw FsException("“$newName” already exists")
        val f = api.update(n.id, buildJsonObject { put("name", newName) })
        gone(p)
        added(dst, f)
        return dst
    }

    override suspend fun move(src: String, dst: String): Boolean {
        val s = clean(src); val d = clean(dst)
        val n = realNode(s)
        val to = writable(parentOf(d))
        val name = realName(nameOf(d))
        val from = n.file?.parents ?: listOfNotNull(nodes[parentOf(s)]?.target)
        val f = api.update(
            n.id,
            buildJsonObject { if (name != n.file?.name) put("name", name) },
            addParent = to.target,
            removeParents = from.filter { it != to.target },
        )
        gone(s)
        added(d, f)
        return true
    }

    /** Drive copies files server-side; folders are copied item by item by the caller. */
    override suspend fun copyWithin(src: String, dst: String): Boolean {
        val n = realNode(clean(src))
        if (n.mime == FOLDER) return false
        val d = clean(dst)
        val to = writable(parentOf(d))
        added(d, api.copy(n.id, buildJsonObject {
            put("name", realName(nameOf(d)))
            putJsonArray("parents") { add(to.target) }
        }))
        return true
    }

    override suspend fun openOutput(path: String): OutputStream {
        val p = clean(path)
        val parent = writable(parentOf(p))
        val existing = try { node(p) } catch (_: NotFound) { null }
        if (existing != null && (existing.mime == FOLDER || existing.mime.startsWith(GOOGLE_PREFIX))) {
            throw FsException("“${nameOf(p)}” already exists")
        }
        val name = realName(nameOf(p))
        val meta = if (existing != null) buildJsonObject { } else metadata(name, parent.target, mimeFor(name))
        return api.upload(meta, existing?.target) { f -> added(p, f) }
    }

    // ---- search ----

    override val searchesNames get() = true

    /**
     * All of My Drive in one paged query (a thousand items a request), placed under their
     * folders the way [list] names them. Shortcuts aren't followed. Doesn't fill the id cache: an
     * index of a big Drive would keep it all in memory; opening a result looks its path up.
     */
    override suspend fun listTree(root: String, progress: (Int) -> Unit): Map<String, List<FileItem>>? {
        if (clean(root) != "/$MY_DRIVE") return null
        val top = myDriveId()
        val byParent = HashMap<String, MutableList<DriveFile>>()
        val started = System.currentTimeMillis()
        // A thousand items a request, one page after the other: read in parts side by side.
        val read = AtomicIntegerArray(TREE_PARTS.size)
        val all = coroutineScope {
            TREE_PARTS.mapIndexed { i, q ->
                async {
                    api.list("trashed = false and $q", fields = DriveApi.TREE_FIELDS) { n ->
                        read.set(i, n)
                        progress((0 until read.length()).sumOf { read.get(it) })
                    }
                }
            }.awaitAll()
        }.flatten().distinctBy { it.id }
        if (BuildConfig.DEBUG) Log.d("TrydentIndex", "Drive: listed ${all.size} items in ${System.currentTimeMillis() - started} ms")
        for (f in all) {
            f.parents?.firstOrNull()?.let { byParent.getOrPut(it) { ArrayList() } += f }
        }
        val out = HashMap<String, List<FileItem>>()
        val queue = ArrayDeque<Pair<String, String>>().apply { add(top to "/$MY_DRIVE") }
        val seen = HashSet<String>()
        while (queue.isNotEmpty()) {
            val (folder, path) = queue.removeFirst()
            if (!seen.add(folder)) continue
            val kids = named(path, byParent[folder].orEmpty())
            out[path] = kids.map { (p, f) -> item(p, f) }
            for ((p, f) in kids) if (f.mimeType == FOLDER) queue.addLast(f.id to p)
        }
        return out
    }

    override suspend fun searchNames(terms: List<String>, extensions: Set<String>, under: String?): List<FileItem> {
        val q = buildList {
            add("trashed = false")
            terms.forEach { add("name contains '${escape(it)}'") }
            if (extensions.isNotEmpty()) add(extensions.joinToString(" or ", "(", ")") { "name contains '${escape(it)}'" })
        }.joinToString(" and ")
        val found = api.list(q, limit = SEARCH_LIMIT, allDrives = true)
        val within = under?.let { clean(it) }?.takeIf { it != "/" }
        return coroutineScope {
            val pending = ConcurrentHashMap<String, Deferred<String?>>()
            val listings = ConcurrentHashMap<String, Deferred<Boolean>>()
            found.map { f ->
                async {
                    val parent = f.parents?.firstOrNull()?.let { folderPath(it, this@coroutineScope, pending, listings) } ?: "/$SHARED_WITH_ME"
                    if (within != null && parent != within && !parent.startsWith("$within/")) return@async null
                    // The path the folder's own listing gives it, so a second "beach.jpg" gets its ⁽²⁾ here too.
                    val path = pathIn(parent, f.id, this@coroutineScope, listings)
                        // Not in its folder's listing (shared from a folder that can't be opened): the plain
                        // name, unless that path already stands for something else.
                        ?: child(parent, segment(f.name)).takeIf { p -> nodes.putIfAbsent(p, nodeOf(f)).let { it == null || it.id == f.id } }
                        ?: return@async null
                    item(path, f)
                }
            }.awaitAll().filterNotNull().distinctBy { it.location.path }
        }
    }

    /**
     * The path item [id] has in folder [parent], from its listing (listed once per search if it's
     * not listed yet, or if an older listing doesn't have it).
     */
    private suspend fun pathIn(parent: String, id: String, scope: CoroutineScope, listings: ConcurrentHashMap<String, Deferred<Boolean>>): String? {
        fun find() = listed[parent]?.firstOrNull { nodes[it]?.id == id }
        find()?.let { return it }
        val ok = listings.computeIfAbsent(parent) { scope.async { runCatching { list(parent) }.isSuccess } }.await()
        return if (ok) find() else null
    }

    /** Where folder [id] is, by walking up its parents; null if it can't be seen (shared from inside someone else's folder). */
    private suspend fun folderPath(
        id: String, scope: CoroutineScope,
        pending: ConcurrentHashMap<String, Deferred<String?>>, listings: ConcurrentHashMap<String, Deferred<Boolean>>,
    ): String? {
        folderPaths[id]?.let { return it }
        return pending.computeIfAbsent(id) {
            scope.async(start = CoroutineStart.LAZY) {
                when {
                    id == myDriveId() -> "/$MY_DRIVE"
                    else -> sharedDrives().firstOrNull { it.id == id }?.let { pathIn("/$SHARED_DRIVES", id, scope, listings) }
                        ?: runCatching { api.get(id, "id,name,parents") }.getOrNull()?.let { f ->
                            val parent = f.parents?.firstOrNull()?.let { folderPath(it, scope, pending, listings) } ?: "/$SHARED_WITH_ME"
                            // If the listing can't be had, the plain name still finds it in most folders.
                            pathIn(parent, id, scope, listings) ?: child(parent, segment(f.name))
                        }
                }?.also { folderPaths[id] = it }
            }
        }.await()
    }

    // ---- thumbnails ----

    /** A thumbnail about [px] wide, from the disk cache or Drive. */
    suspend fun thumbnail(t: DriveThumb, px: Int): File = withContext(Dispatchers.IO) {
        val size = when { px <= 256 -> 256; px <= 512 -> 512; else -> 1024 }
        val file = File(thumbDir, "${t.fileId}-${t.version}-$size")
        if (file.length() > 0) return@withContext file
        fun sized(link: String) = if (SIZE.containsMatchIn(link)) link.replace(SIZE, "=s$size") else link
        val bytes = try {
            api.fetch(sized(t.link))
        } catch (e: DriveHttpException) {
            // Thumbnail links expire after a few hours: ask for a new one.
            val link = api.get(t.fileId, "thumbnailLink").thumbnailLink ?: throw e
            api.fetch(sized(link))
        }
        thumbDir.mkdirs()
        val tmp = File(thumbDir, "${file.name}.tmp")
        tmp.writeBytes(bytes)
        tmp.renameTo(file)
        file
    }

    // ---- paths and the id cache ----

    private suspend fun node(path: String): Node {
        nodes[path]?.let { return it }
        if (path == "/$MY_DRIVE") return Node("root", "root", FOLDER, null, null)
        if (isVirtual(path)) return Node(path, path, FOLDER, null, null)
        val parent = parentOf(path)
        if (listed[parent] == null) list(parent)
        return nodes[path] ?: throw NotFound(path)
    }

    /** A node that is a real Drive item (not My Drive itself, a shared drive or a heading). */
    private suspend fun realNode(path: String): Node {
        val n = node(path)
        if (n.file == null) throw FsException("“${nameOf(path)}” can't be changed from here")
        return n
    }

    /** The folder to put new things in. */
    private suspend fun writable(path: String): Node {
        if (isVirtual(path)) throw FsException("Open My Drive or a shared drive to add files")
        val n = node(path)
        if (n.mime != FOLDER) throw FsException("“${nameOf(path)}” isn't a folder")
        return n
    }

    /** Names the listed children, records their ids and returns them as items. */
    private fun place(parent: String, files: List<DriveFile>): List<FileItem> {
        val out = ArrayList<FileItem>(files.size)
        val placed = HashSet<String>()
        for ((path, f) in named(parent, files)) {
            placed += path
            remember(path, nodeOf(f))
            out += item(path, f)
        }
        forgetGone(parent, placed)
        return out
    }

    /** Each of a folder's children with its path. The oldest of several same-named items keeps the plain name, so the marks don't move around. */
    private fun named(parent: String, files: List<DriveFile>): List<Pair<String, DriveFile>> {
        val taken = HashSet<String>()
        return files.sortedWith(compareBy({ it.createdTime ?: "" }, { it.id }))
            .map { f -> child(parent, unique(segment(f.name), taken)) to f }
    }

    /** [name], or "name ⁽²⁾.ext" if [taken] has it; records the one chosen. */
    private fun unique(name: String, taken: MutableSet<String>): String {
        if (taken.add(name)) return name
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        var i = 2
        while (true) {
            val candidate = name.substring(0, dot) + " " + superscript(i) + name.substring(dot)
            if (taken.add(candidate)) return candidate
            i++
        }
    }

    private fun remember(path: String, n: Node) {
        nodes[path] = n
        if (n.mime == FOLDER) folderPaths[n.target] = path
    }

    /** After a listing: drop children that aren't there any more (and what was cached under them). [now]: their paths. */
    private fun forgetGone(parent: String, now: Set<String>) {
        listed.put(parent, now)?.forEach { if (it !in now) forget(it) }
    }

    private fun forget(path: String) {
        val prefix = "$path/"
        nodes.keys.removeIf { it == path || it.startsWith(prefix) }
        listed.keys.removeIf { it == path || it.startsWith(prefix) }
        folderPaths.values.removeIf { it == path || it.startsWith(prefix) }
    }

    /** [path] was deleted, moved or renamed. */
    private fun gone(path: String) {
        forget(path)
        val parent = parentOf(path)
        listed.computeIfPresent(parent) { _, kids -> kids - path }
    }

    /** [f] now lives at [path]. */
    private fun added(path: String, f: DriveFile) {
        remember(path, nodeOf(f))
        val parent = parentOf(path)
        listed.computeIfPresent(parent) { _, kids -> kids + path }
    }

    private suspend fun myDriveId(): String = rootId ?: api.get("root", "id").id.also { rootId = it }

    private suspend fun sharedDrives(refresh: Boolean = false): List<SharedDrive> {
        if (!refresh) drives?.let { return it }
        return runCatching { api.sharedDrives() }.getOrElse { if (refresh) throw it else emptyList() }.also { drives = it }
    }

    private fun nodeOf(f: DriveFile): Node {
        val s = f.shortcutDetails
        return Node(f.id, s?.targetId ?: f.id, s?.targetMimeType ?: f.mimeType, f.driveId, f)
    }

    private fun item(path: String, f: DriveFile): FileItem {
        val mime = f.shortcutDetails?.targetMimeType ?: f.mimeType
        val dir = mime == FOLDER
        val export = EXPORTS[mime]
        val modified = f.modifiedTime?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() } ?: 0L
        return FileItem(
            location = FsLocation(id, path),
            isDirectory = dir,
            size = f.size?.toLongOrNull() ?: 0L,
            lastModified = modified,
            isSymlink = f.shortcutDetails != null,
            mimeType = when {
                dir -> null
                export != null -> export.mime
                else -> mime.takeIf { it.isNotEmpty() && it != "application/octet-stream" }
            },
            preview = f.thumbnailLink?.takeIf { !dir }?.let { DriveThumb(id, f.shortcutDetails?.targetId ?: f.id, it, modified) },
            exportExtension = export?.ext,
        )
    }

    private fun virtualItem(path: String) =
        FileItem(location = FsLocation(id, path), isDirectory = true, size = 0, lastModified = 0)

    private fun metadata(name: String, parent: String, mime: String?): JsonObject = buildJsonObject {
        put("name", name)
        putJsonArray("parents") { add(parent) }
        mime?.let { put("mimeType", it) }
    }

    private fun mimeFor(name: String): String? =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())

    companion object {
        private const val PREFIX = "gdrive-"
        fun idFor(email: String) = PREFIX + email
        fun isDrive(fsId: String) = fsId.startsWith(PREFIX)

        const val MY_DRIVE = "My Drive"
        const val SHARED_WITH_ME = "Shared with me"
        const val SHARED_DRIVES = "Shared drives"

        const val FOLDER = "application/vnd.google-apps.folder"
        private const val GOOGLE_PREFIX = "application/vnd.google-apps."
        private const val SEARCH_LIMIT = 300
        /** Everything, in parts that don't overlap, to list side by side. */
        private val TREE_PARTS = listOf(
            "mimeType = '$FOLDER'",
            "mimeType contains 'image/'",
            "mimeType contains 'video/'",
            "mimeType != '$FOLDER' and not mimeType contains 'image/' and not mimeType contains 'video/'",
        )
        private val SIZE = Regex("=s\\d+$")

        private class Export(val ext: String, val mime: String)

        /** What Google's own formats turn into when copied out of Drive. */
        private val EXPORTS = mapOf(
            "${GOOGLE_PREFIX}document" to Export("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            "${GOOGLE_PREFIX}spreadsheet" to Export("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            "${GOOGLE_PREFIX}presentation" to Export("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"),
            "${GOOGLE_PREFIX}drawing" to Export("png", "image/png"),
            "${GOOGLE_PREFIX}jam" to Export("pdf", "application/pdf"),
            "${GOOGLE_PREFIX}script" to Export("json", "application/vnd.google-apps.script+json"),
        )

        private val GOOGLE_TYPES = mapOf(
            "${GOOGLE_PREFIX}document" to "Google Docs",
            "${GOOGLE_PREFIX}spreadsheet" to "Google Sheets",
            "${GOOGLE_PREFIX}presentation" to "Google Slides",
            "${GOOGLE_PREFIX}drawing" to "Google Drawings",
            "${GOOGLE_PREFIX}form" to "Google Forms",
            "${GOOGLE_PREFIX}site" to "Google Sites",
            "${GOOGLE_PREFIX}map" to "Google My Maps",
            "${GOOGLE_PREFIX}jam" to "Jamboard",
            "${GOOGLE_PREFIX}script" to "Apps Script",
        )

        private fun isVirtual(path: String) = path == "/" || path == "/$SHARED_WITH_ME" || path == "/$SHARED_DRIVES"

        fun clean(path: String) = path.trimEnd('/').ifEmpty { "/" }
        private fun parentOf(path: String) = path.substringBeforeLast('/').ifEmpty { "/" }
        private fun nameOf(path: String) = path.substringAfterLast('/')
        private fun child(parent: String, name: String) = if (parent == "/") "/$name" else "$parent/$name"

        /** A Drive name as a path segment. */
        private fun segment(name: String) = name.replace('/', '∕').ifEmpty { "(untitled)" }
        /** A path segment back as a Drive name. */
        private fun realName(segment: String) = segment.replace('∕', '/')

        private fun escape(s: String) = s.replace("\\", "\\\\").replace("'", "\\'")

        private fun superscript(n: Int) = "⁽" + n.toString().map { "⁰¹²³⁴⁵⁶⁷⁸⁹"[it - '0'] }.joinToString("") + "⁾"
    }
}
