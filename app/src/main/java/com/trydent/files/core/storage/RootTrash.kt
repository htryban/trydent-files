package com.trydent.files.core.storage

import android.webkit.MimeTypeMap
import com.trydent.files.core.root.RootManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * A trash for files only root can reach (app data, Android/data, anything else on /data). Android's trash
 * (MediaStore) can't hold those, so root moves them to `/data/trydent-trash/<id>/<original name>` with an
 * `info.json` beside them, and they stay 30 days.
 *
 * Moving is always `rename(2)`: instant, and the inode keeps its owner, mode, SELinux label and xattrs. It never
 * copies, and when the rename can't be done it throws: a failed trash never turns into a permanent delete. The only
 * things ever deleted here are whole entry folders directly under [DIR], named like [ENTRY].
 *
 * Only paths on the /data filesystem qualify: a rename can't cross file systems (the `/storage/emulated` view the
 * root process sees is FUSE, so those paths are first turned into the `/data/media/0` they really are).
 */
class RootTrash(private val root: RootManager) {
    private val _changes = MutableStateFlow(0)
    /** Bumped whenever something goes into or out of the trash. */
    val changes: StateFlow<Int> = _changes

    /** Serialises trash, restore and delete, so the entry folders aren't changed under each other. */
    private val lock = Mutex()

    /** Root is granted right now. */
    val available: Boolean get() = root.isGranted

    /** True if [path] can be moved to the root trash: root works and the path is on /data, outside the trash. */
    fun canTrash(path: String): Boolean {
        if (!root.isGranted) return false
        val p = canonical(path) ?: return false
        if (!p.startsWith("/data/") || p == DIR || p.startsWith("$DIR/")) return false
        if (p in PROTECTED) return false
        val name = p.substringAfterLast('/')
        // `info.json` is the entry's own metadata file, and Android's trash markers belong to Android's trash.
        if (name == INFO) return false
        if (p.split('/').any { it.startsWith(".trashed-") || it.startsWith(".pending-") }) return false
        return true
    }

    /** Moves [path] to the trash. Throws when it can't; the caller must not delete it instead. */
    suspend fun trash(path: String) = lock.withLock {
        withContext(Dispatchers.IO) {
            val p = canonical(path)
            if (p == null || !canTrash(path)) throw TrashException("“${File(path).name}” can't go to the root trash")
            val client = root.fs()
            val st = try { client.stat(p) } catch (e: Exception) { throw TrashException("“${File(p).name}” is already gone") }
            val name = File(p).name
            ensureRoot()
            val entry = "${System.currentTimeMillis()}-${java.lang.Long.toHexString(kotlin.random.Random.nextLong() and 0xffffffL)}"
            val dir = "$DIR/$entry"
            client.mkdir(dir)
            client.chmod(dir, 0x1C0) // 0700
            try {
                val size = if (st.isDir && !st.isLink) walkSize(p) else st.size
                val json = JSONObject().put("path", p).put("deletedAt", System.currentTimeMillis())
                    .put("isDir", st.isDir && !st.isLink).put("size", size)
                client.fs.getFile("$dir/$INFO").newOutputStream().use { it.write(json.toString().toByteArray()) }
                val ok = try { client.rename(p, "$dir/$name") } catch (e: Exception) {
                    throw TrashException("Couldn't move “$name” to the trash: ${e.message ?: "rename failed"}")
                }
                if (!ok) throw TrashException("Couldn't move “$name” to the trash: it's on another file system")
            } catch (e: Throwable) {
                // Nothing was moved (the rename is the last step): drop the entry folder made for it.
                if (!client.exists("$dir/$name")) runCatching { removeEntry(entry) }
                throw e
            } finally {
                _changes.value++
            }
        }
    }

    /**
     * Puts [items] back. One that can't go (its original name is taken again) is skipped with a note and the rest
     * still go; the error names the first and counts the others.
     */
    suspend fun restore(items: List<TrashedItem>) = lock.withLock {
        withContext(Dispatchers.IO) {
            val errors = mutableListOf<String>()
            try {
                val client = root.fs()
                for (item in items) {
                    try {
                        val entry = checkedEntry(item)
                        val src = item.trashedPath
                        if (!client.exists(src)) throw TrashException("“${item.name}” is no longer in the trash")
                        val dst = item.path
                        if (client.exists(dst)) throw TrashException("“${item.name}” already exists in its folder")
                        File(dst).parent?.let { ensureFolder(it) }
                        val ok = try { client.rename(src, dst) } catch (e: Exception) {
                            throw TrashException("Couldn't restore “${item.name}”: ${e.message ?: "rename failed"}")
                        }
                        if (!ok) throw TrashException("Couldn't restore “${item.name}”: its folder is on another file system")
                        // Only the info file is left in the entry folder now.
                        if (!client.exists(src)) runCatching { removeEntry(entry) }
                    } catch (e: Exception) {
                        errors += e.message ?: "Couldn't restore “${item.name}”"
                    }
                }
            } finally { _changes.value++ }
            if (errors.isNotEmpty()) throw TrashException(errors.first() + if (errors.size > 1) " (${errors.size - 1} more failed)" else "")
        }
    }

    /** Deletes [items] for good: their entry folders, and nothing else. */
    suspend fun deleteForever(items: List<TrashedItem>) = lock.withLock {
        withContext(Dispatchers.IO) {
            try {
                for (item in items) {
                    val entry = checkedEntry(item)
                    removeEntry(entry)
                    if (root.fs().exists("$DIR/$entry")) throw TrashException("Couldn't delete “${item.name}”")
                }
            } finally { _changes.value++ }
        }
    }

    /**
     * Everything in the trash, soonest to expire first. Throws if root can't be reached; an empty or missing trash is
     * an empty list. Entries whose moved file is gone are cleaned up on the way.
     */
    suspend fun list(): List<TrashedItem> = withContext(Dispatchers.IO) {
        if (!root.isGranted) throw TrashException("Root access isn't available")
        val client = root.fs()
        if (!client.exists(DIR)) return@withContext emptyList()
        val out = ArrayList<TrashedItem>()
        for (e in client.list(DIR)) {
            if (!ENTRY.matches(e.name) || !e.isDir || e.isLink) continue
            val dir = "$DIR/${e.name}"
            val kids = runCatching { client.list(dir) }.getOrNull() ?: continue
            val payload = kids.firstOrNull { it.name != INFO }
            if (payload == null) {
                // Nothing left of it (an interrupted trash or restore). Only an entry holding at most its info file is dropped.
                if (kids.all { it.name == INFO }) runCatching { removeEntry(e.name) }
                continue
            }
            val info = runCatching { JSONObject(client.fs.getFile("$dir/$INFO").newInputStream().use { it.readBytes().decodeToString() }) }
                .getOrNull() ?: continue
            val path = info.optString("path").takeIf { it.startsWith("/") } ?: continue
            val deletedAt = info.optLong("deletedAt", e.mtimeMs)
            out += TrashedItem(
                id = 0, name = payload.name, path = path, trashedPath = "$dir/${payload.name}",
                size = info.optLong("size", 0), mime = mimeFor(payload.name, info.optBoolean("isDir")),
                expiresAt = deletedAt + KEEP_MS, isDirectory = info.optBoolean("isDir"),
                source = TrashSource.Root, entry = e.name,
            )
        }
        out.sortedBy { it.expiresAt }
    }

    /** How many items are in the trash and how much space they take, for the Home row. Zero when root can't be reached. */
    suspend fun summary(): Pair<Int, Long> {
        val all = runCatching { list() }.getOrDefault(emptyList())
        return all.size to all.sumOf { it.size }
    }

    /** Deletes entries older than 30 days. Does nothing without root. */
    suspend fun sweep() {
        if (!root.isGranted) return
        val now = System.currentTimeMillis()
        val expired = list().filter { it.expiresAt <= now }
        if (expired.isNotEmpty()) runCatching { deleteForever(expired) }
    }

    // ---- internals ----

    /** The entry folder name of [item], checked to be one of ours (so nothing else can ever be deleted through it). */
    private fun checkedEntry(item: TrashedItem): String {
        if (item.source != TrashSource.Root || !ENTRY.matches(item.entry) || !item.trashedPath.startsWith("$DIR/${item.entry}/")) {
            throw TrashException("“${item.name}” isn't in the root trash")
        }
        return item.entry
    }

    /** Deletes `/data/trydent-trash/<entry>` (its info file and whatever is left in it). */
    private suspend fun removeEntry(entry: String) {
        require(ENTRY.matches(entry)) { "not a trash entry: $entry" }
        root.fs().delete("$DIR/$entry")
    }

    /** Creates the trash folder (0700, root) on first use. */
    private suspend fun ensureRoot() {
        val client = root.fs()
        if (!client.exists(DIR)) {
            client.mkdir(DIR)
            client.chmod(DIR, 0x1C0)
            client.chown(DIR, 0, 0)
        }
    }

    /** Makes [dir] and any missing parents, each taking owner and mode from its nearest existing ancestor. */
    private suspend fun ensureFolder(dir: String) {
        val client = root.fs()
        if (client.exists(dir)) return
        val missing = ArrayList<String>()
        var at: String? = dir
        while (at != null && at != "/" && !client.exists(at)) { missing += at; at = File(at).parent }
        val base = client.stat(at ?: "/")
        for (d in missing.asReversed()) {
            client.mkdir(d)
            client.chown(d, base.uid, base.gid)
            client.chmod(d, base.mode and 0xFFF)
        }
    }

    /** Bytes under [dir], best effort: stops counting after a few thousand entries (the size is only for display). */
    private suspend fun walkSize(dir: String): Long {
        val client = root.fs()
        var bytes = 0L
        var seen = 0
        val stack = ArrayDeque<String>().apply { add(dir) }
        val deadline = System.nanoTime() + 3_000_000_000L
        while (stack.isNotEmpty() && seen < 20_000 && System.nanoTime() < deadline) {
            val d = stack.removeLast()
            val kids = runCatching { client.list(d) }.getOrNull() ?: continue
            for (k in kids) {
                seen++
                if (k.isLink) continue
                if (k.isDir) stack.add(d.trimEnd('/') + "/" + k.name) else bytes += k.size
            }
        }
        return bytes
    }

    private fun mimeFor(name: String, dir: Boolean): String? =
        if (dir) null else MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())

    companion object {
        const val DIR = "/data/trydent-trash"
        private const val INFO = "info.json"
        const val KEEP_MS = 30L * 86_400_000L
        private val ENTRY = Regex("^\\d{10,}-[0-9a-f]{1,8}$")

        /** Folders that may not be trashed themselves (what's inside them may). */
        private val PROTECTED = setOf(
            "/data/data", "/data/app", "/data/media", "/data/media/0", "/data/user", "/data/user/0",
            "/data/user_de", "/data/user_de/0", "/data/adb", "/data/system", "/data/misc", "/data/local",
        )

        /**
         * The path as the root process sees it on the /data file system, or null if it isn't a plain absolute path:
         * `/sdcard`, `/storage/emulated/0` and `/storage/self/primary` are `/data/media/0`.
         */
        fun canonical(path: String): String? {
            if (!path.startsWith("/")) return null
            val p = java.nio.file.Paths.get(path).normalize().toString()
            return when {
                p == "/sdcard" || p.startsWith("/sdcard/") -> "/data/media/0" + p.removePrefix("/sdcard")
                p == "/storage/emulated/0" || p.startsWith("/storage/emulated/0/") -> "/data/media/0" + p.removePrefix("/storage/emulated/0")
                p == "/storage/self/primary" || p.startsWith("/storage/self/primary/") -> "/data/media/0" + p.removePrefix("/storage/self/primary")
                else -> p
            }
        }
    }
}
