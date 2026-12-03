package com.trydent.files.core.search

import android.content.Context
import android.os.Build
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import com.trydent.files.core.root.RootManager
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import com.trydent.files.core.vfs.RootFileSystem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlin.coroutines.coroutineContext

/** One crawled tree: a storage volume, or a system partition read through root. */
data class IndexRoot(val fsId: String, val path: String, val entry: Int)

/**
 * The whole index, immutable. Entries are in breadth-first order, so a folder's children sit
 * next to each other ([firstChild], [childCount]); a refresh reuses a folder's children as-is
 * when the folder's modified time hasn't changed.
 */
class IndexSnapshot(
    val names: Array<String>,
    val norms: Array<String>,
    val parent: IntArray,
    val flags: ByteArray,
    val size: LongArray,
    val mtime: LongArray,
    val firstChild: IntArray,
    val childCount: IntArray,
    val roots: List<IndexRoot>,
    val builtAt: Long,
    /** Paths left out at the user's request ([SearchExclusions]) when this was built. */
    val excluded: Set<String> = emptySet(),
) {
    val count: Int get() = names.size
    /** Per entry, for fast matching: word initials, and the name without separators. */
    val initials: Array<String> = Array(names.size) { SearchText.initials(names[it], norms[it]) }
    val compacts: Array<String> = Array(names.size) { SearchText.compact(norms[it]) }
    val dirs: Int by lazy { flags.count { it.toInt() and DIR != 0 } }
    val files: Int get() = count - dirs

    fun isDir(i: Int) = flags[i].toInt() and DIR != 0
    fun inHidden(i: Int) = flags[i].toInt() and IN_HIDDEN != 0
    fun isLink(i: Int) = flags[i].toInt() and LINK != 0

    fun rootOf(i: Int): IndexRoot {
        var e = i
        while (parent[e] >= 0) e = parent[e]
        return roots.first { it.entry == e }
    }

    fun path(i: Int): String {
        if (parent[i] < 0) return names[i]
        val parts = ArrayList<String>(12)
        var e = i
        while (parent[e] >= 0) { parts += names[e]; e = parent[e] }
        val sb = StringBuilder(names[e].trimEnd('/'))
        for (k in parts.indices.reversed()) sb.append('/').append(parts[k])
        return sb.toString()
    }

    fun location(i: Int) = FsLocation(rootOf(i).fsId, path(i))

    fun item(i: Int) = FileItem(
        location = location(i),
        isDirectory = isDir(i),
        size = size[i],
        lastModified = mtime[i],
        isSymlink = isLink(i),
        childCount = if (isDir(i)) childCount[i].takeIf { it >= 0 } else null,
    )

    fun isUnder(i: Int, ancestor: Int): Boolean {
        var e = parent[i]
        while (e >= 0) { if (e == ancestor) return true; e = parent[e] }
        return false
    }

    /** [i] is [entry] or inside it. */
    fun isWithin(i: Int, entry: Int): Boolean {
        var e = i
        while (e >= 0) { if (e == entry) return true; e = parent[e] }
        return false
    }

    /** The entry for a file or folder, or -1 when the index doesn't cover it. */
    fun find(location: FsLocation): Int {
        val p = location.path.trimEnd('/').ifEmpty { "/" }
        val root = roots.filter { it.fsId == location.fsId && (p == it.path || p.startsWith(it.path.trimEnd('/') + "/")) }
            .maxByOrNull { it.path.length } ?: return -1
        var e = root.entry
        if (p == root.path) return e
        for (part in p.removePrefix(root.path.trimEnd('/')).trim('/').split('/')) {
            val start = firstChild[e]; val n = childCount[e]
            if (start < 0 || n <= 0) return -1
            var found = -1
            for (k in start until start + n) if (names[k] == part) { found = k; break }
            if (found < 0) return -1
            e = found
        }
        return e
    }

    fun childIndex(dir: Int, name: String): Int {
        val start = firstChild[dir]; val n = childCount[dir]
        if (start < 0) return -1
        for (k in start until start + n) if (names[k] == name) return k
        return -1
    }

    companion object {
        const val DIR = 1
        const val LINK = 2
        const val HIDDEN = 4
        const val IN_HIDDEN = 8
    }
}

sealed interface IndexStatus {
    data object Off : IndexStatus
    data object Loading : IndexStatus
    data class Building(val dirs: Int, val entries: Int, val first: Boolean) : IndexStatus
    data class Ready(val files: Int, val dirs: Int, val builtAt: Long, val bytes: Long, val system: Boolean) : IndexStatus
    data class Failed(val message: String) : IndexStatus
}

/**
 * A private index of file and folder names, kept in the app's files dir. Opt-in: searching
 * without it uses Android's media index (fast, but blind to hidden files and folders).
 */
class FileIndex(
    private val context: Context,
    private val root: RootManager,
    private val scope: CoroutineScope,
    private val volumes: suspend () -> List<String>,
) {
    private val file = File(context.filesDir, "search-index.bin")
    private val mutex = Mutex()

    private val _status = MutableStateFlow<IndexStatus>(IndexStatus.Off)
    val status: StateFlow<IndexStatus> = _status.asStateFlow()

    @Volatile var snapshot: IndexSnapshot? = null
        private set
    private val _version = MutableStateFlow(0)
    /** Bumps whenever a new snapshot is in place, so open searches re-run. */
    val version: StateFlow<Int> = _version.asStateFlow()

    @Volatile private var enabled = false
    @Volatile private var includeSystem = false
    @Volatile private var excluded: Set<String> = emptySet()
    private var pendingRefresh: Job? = null

    /**
     * Follows the settings: loads the stored index and freshens it, or throws it away. A change to
     * [excluded] (device paths) updates the index right away.
     */
    fun configure(enabled: Boolean, includeSystem: Boolean, excluded: Set<String>) {
        val systemChanged = this.includeSystem != includeSystem
        this.enabled = enabled; this.includeSystem = includeSystem; this.excluded = excluded
        scope.launch {
            if (!enabled) {
                mutex.withLock {
                    snapshot = null; _version.value++
                    withContext(Dispatchers.IO) { file.delete() }
                    _status.value = IndexStatus.Off
                }
            } else {
                load()
                refresh(maxAgeMs = if (systemChanged && snapshot != null) 0 else 10 * 60_000L)
            }
        }
    }

    private suspend fun load() = mutex.withLock {
        if (snapshot != null || !file.exists()) return@withLock
        _status.value = IndexStatus.Loading
        val s = withContext(Dispatchers.IO) { runCatching { read(file) }.getOrNull() }
        if (s != null) { snapshot = s; _version.value++; publishReady(s) }
        else _status.value = IndexStatus.Off
    }

    /** Freshen the index if it is older than [maxAgeMs]. Cheap: only changed folders are re-read. */
    suspend fun refresh(maxAgeMs: Long = 0) {
        if (!enabled) return
        if (snapshot == null) load()
        mutex.withLock {
            val old = snapshot
            if (old != null && System.currentTimeMillis() - old.builtAt < maxAgeMs &&
                old.roots.any { it.fsId == RootFileSystem.ID } == (includeSystem && root.isGranted) &&
                old.excluded == excluded
            ) return@withLock
            try {
                val next = withContext(Dispatchers.IO) { crawl(old) }
                snapshot = next; _version.value++
                withContext(Dispatchers.IO) { write(next, file) }
                publishReady(next)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                _status.value = old?.let { readyOf(it) } ?: IndexStatus.Failed(e.message ?: "Indexing failed")
            }
        }
    }

    /** Something changed on disk (one of our own operations): refresh shortly. */
    fun changed() {
        if (!enabled) return
        pendingRefresh?.cancel()
        pendingRefresh = scope.launch { delay(1500); refresh() }
    }

    fun refreshSoon(maxAgeMs: Long) { if (enabled) scope.launch { refresh(maxAgeMs) } }

    private fun readyOf(s: IndexSnapshot) = IndexStatus.Ready(
        files = s.files, dirs = s.dirs, builtAt = s.builtAt, bytes = file.length(),
        system = s.roots.any { it.fsId == RootFileSystem.ID },
    )

    private fun publishReady(s: IndexSnapshot) { _status.value = readyOf(s) }

    // ---- crawling ----

    private class Lite(val name: String, val isDir: Boolean, val isLink: Boolean, val size: Long, val mtime: Long)

    private interface Lister {
        /** Folder mtime in ms, or null when it is gone or unreadable. */
        suspend fun dirStamp(path: String): Long?
        suspend fun list(path: String): List<Lite>?
    }

    private object LocalLister : Lister {
        override suspend fun dirStamp(path: String): Long? = try { stamp(Os.stat(path)) } catch (_: ErrnoException) { null }

        override suspend fun list(path: String): List<Lite>? {
            val names = File(path).list() ?: return null
            val base = if (path.endsWith('/')) path else "$path/"
            val out = ArrayList<Lite>(names.size)
            for (n in names) {
                val st = try { Os.lstat(base + n) } catch (_: ErrnoException) { continue }
                val link = OsConstants.S_ISLNK(st.st_mode)
                out += Lite(n, OsConstants.S_ISDIR(st.st_mode), link, st.st_size, stamp(st))
            }
            return out
        }

        fun stamp(st: StructStat): Long =
            if (Build.VERSION.SDK_INT >= 27) st.st_mtim.tv_sec * 1000 + st.st_mtim.tv_nsec / 1_000_000
            else st.st_mtime * 1000
    }

    private inner class RootLister : Lister {
        override suspend fun dirStamp(path: String): Long? = runCatching { root.fs().stat(path).mtimeMs }.getOrNull()
        override suspend fun list(path: String): List<Lite>? = runCatching {
            root.fs().list(path).map { Lite(it.name, it.isDir && !it.isLink, it.isLink, it.size, it.mtimeMs) }
        }.getOrNull()
    }

    private suspend fun crawl(old: IndexSnapshot?): IndexSnapshot {
        val excluded = this.excluded
        // Folders holding something that was excluded before but isn't now: an unchanged folder's
        // children are copied from the old index, which left that thing out, so read these afresh.
        val relist = old?.excluded.orEmpty().minus(excluded).mapTo(HashSet()) { it.substringBeforeLast('/').ifEmpty { "/" } }
        val names = ArrayList<String>(old?.count ?: 65536)
        val parent = IntList(); val flags = ByteList(); val size = LongList(); val mtime = LongList()
        val firstChild = IntList(); val childCount = IntList()
        val roots = ArrayList<IndexRoot>()

        fun add(name: String, p: Int, f: Int, sz: Long, mt: Long): Int {
            names += name; parent += p; flags += f.toByte(); size += sz; mtime += mt
            firstChild += -1; childCount += 0
            return names.size - 1
        }

        val specs = buildList {
            volumes().forEach { add(Triple(LocalFileSystem.ID, it, LocalLister as Lister)) }
            if (includeSystem && root.isGranted) {
                val rl = RootLister()
                SYSTEM_ROOTS.forEach { add(Triple(RootFileSystem.ID, it, rl as Lister)) }
            }
        }
        // (new entry, path, entry in the old snapshot or -1, lister)
        val queue = ArrayDeque<Triple<Int, String, Int>>()
        val listerOf = HashMap<Int, Lister>()
        for ((fsId, path, lister) in specs) {
            if (path in excluded) continue
            val stamp = withContext(Dispatchers.IO) { lister.dirStamp(path) } ?: continue
            val e = add(path, -1, PDIR, 0, stamp)
            roots += IndexRoot(fsId, path, e)
            listerOf[e] = lister
            val oldRoot = old?.roots?.firstOrNull { it.fsId == fsId && it.path == path }?.entry ?: -1
            queue.addLast(Triple(e, path, oldRoot))
        }
        val first = old == null
        val started = System.currentTimeMillis()
        var dirsDone = 0
        var lastReport = 0L
        while (queue.isNotEmpty()) {
            coroutineContext.ensureActive()
            val (e, path, o) = queue.removeFirst()
            var top = e
            while (parent[top] >= 0) top = parent[top]
            val lister = listerOf.getValue(top)
            val hiddenHere = flags[e].toInt() and IndexSnapshot.IN_HIDDEN
            val start = names.size
            val stamp = mtime[e]
            if (old != null && o >= 0 && old.mtime[o] == stamp && old.firstChild[o] >= 0 && path !in relist) {
                // Unchanged folder: copy its children, descend into its subfolders.
                val s = old.firstChild[o]
                for (k in s until s + old.childCount[o]) {
                    val childPath = if (path.endsWith('/')) path + old.names[k] else "$path/${old.names[k]}"
                    if (childPath in excluded) continue
                    val ce = add(old.names[k], e, old.flags[k].toInt(), old.size[k], old.mtime[k])
                    if (old.isDir(k) && childPath !in SKIP) queue.addLast(Triple(ce, childPath, k))
                }
            } else {
                val children = lister.list(path)
                // Old subfolders by name, to carry their state over (only worth a map in big folders).
                val oldKids: Map<String, Int>? = if (old != null && o >= 0 && old.childCount[o] > 32) {
                    val s0 = old.firstChild[o]
                    if (s0 < 0) null else HashMap<String, Int>(old.childCount[o] * 2).also { m ->
                        for (k in s0 until s0 + old.childCount[o]) if (old.isDir(k)) m[old.names[k]] = k
                    }
                } else null
                if (children != null) for (c in children) {
                    val childPath = if (path.endsWith('/')) path + c.name else "$path/${c.name}"
                    if (childPath in excluded) continue
                    var f = 0
                    if (c.isDir && !c.isLink) f = f or IndexSnapshot.DIR
                    if (c.isLink) f = f or IndexSnapshot.LINK
                    if (c.name.startsWith('.')) f = f or IndexSnapshot.HIDDEN or IndexSnapshot.IN_HIDDEN
                    f = f or hiddenHere
                    val ce = add(c.name, e, f, if (c.isDir) 0 else c.size, c.mtime)
                    if (f and IndexSnapshot.DIR != 0 && childPath !in SKIP) {
                        val oc = when {
                            oldKids != null -> oldKids[c.name] ?: -1
                            o >= 0 && old != null -> old.childIndex(o, c.name)
                            else -> -1
                        }
                        queue.addLast(Triple(ce, childPath, oc))
                    }
                }
            }
            firstChild[e] = start; childCount[e] = names.size - start
            dirsDone++
            val now = System.currentTimeMillis()
            // A refresh is usually done in well under a second: only show progress for slow ones.
            if (now - lastReport > 250 && (first || now - started > 1500)) {
                lastReport = now
                _status.value = IndexStatus.Building(dirsDone, names.size, first)
            }
            if (names.size > MAX_ENTRIES) break
        }
        val n = names.size
        val nameArr = names.toTypedArray()
        return IndexSnapshot(
            names = nameArr,
            norms = Array(n) { SearchText.normalize(nameArr[it]) },
            parent = parent.toArray(), flags = flags.toArray(), size = size.toArray(), mtime = mtime.toArray(),
            firstChild = firstChild.toArray(), childCount = childCount.toArray(),
            roots = roots, builtAt = System.currentTimeMillis(), excluded = excluded,
        )
    }

    // ---- storage ----

    private fun write(s: IndexSnapshot, target: File) {
        val tmp = File(target.path + ".tmp")
        DataOutputStream(BufferedOutputStream(tmp.outputStream(), 1 shl 16)).use { out ->
            out.writeInt(MAGIC); out.writeInt(FORMAT); out.writeLong(s.builtAt)
            out.writeInt(s.roots.size)
            s.roots.forEach { out.writeUTF(it.fsId); out.writeUTF(it.path); out.writeInt(it.entry) }
            out.writeInt(s.excluded.size)
            s.excluded.forEach { out.writeUTF(it) }
            out.writeInt(s.count)
            for (i in 0 until s.count) {
                out.writeUTF(s.names[i]); out.writeInt(s.parent[i]); out.writeByte(s.flags[i].toInt())
                out.writeLong(s.size[i]); out.writeLong(s.mtime[i])
                out.writeInt(s.firstChild[i]); out.writeInt(s.childCount[i])
            }
        }
        if (!tmp.renameTo(target)) tmp.delete()
    }

    private fun read(f: File): IndexSnapshot? = DataInputStream(BufferedInputStream(f.inputStream(), 1 shl 16)).use { inp ->
        if (inp.readInt() != MAGIC) return null
        val format = inp.readInt()
        if (format != 1 && format != FORMAT) return null
        val builtAt = inp.readLong()
        val roots = List(inp.readInt()) { IndexRoot(inp.readUTF(), inp.readUTF(), inp.readInt()) }
        // Format 1 had no exclusions.
        val excluded = if (format >= 2) List(inp.readInt()) { inp.readUTF() }.toSet() else emptySet()
        val n = inp.readInt()
        val names = arrayOfNulls<String>(n)
        val parent = IntArray(n); val flags = ByteArray(n); val size = LongArray(n); val mtime = LongArray(n)
        val fc = IntArray(n); val cc = IntArray(n)
        for (i in 0 until n) {
            names[i] = inp.readUTF(); parent[i] = inp.readInt(); flags[i] = inp.readByte()
            size[i] = inp.readLong(); mtime[i] = inp.readLong(); fc[i] = inp.readInt(); cc[i] = inp.readInt()
        }
        @Suppress("UNCHECKED_CAST")
        val nameArr = names as Array<String>
        IndexSnapshot(nameArr, Array(n) { SearchText.normalize(nameArr[it]) }, parent, flags, size, mtime, fc, cc, roots, builtAt, excluded)
    }

    companion object {
        private const val MAGIC = 0x54464958 // "TFIX"
        private const val FORMAT = 2
        private const val PDIR = IndexSnapshot.DIR
        private const val MAX_ENTRIES = 1_500_000

        /** Read through root when "system files" is on. /data is left out: it's mostly app caches. */
        val SYSTEM_ROOTS = listOf("/system", "/system_ext", "/product", "/vendor", "/odm", "/data/adb", "/data/local/tmp")

        /** Pseudo or duplicate trees never worth walking. */
        private val SKIP = setOf("/proc", "/sys", "/dev", "/storage/emulated/0/Android/data", "/storage/emulated/0/Android/obb")
    }
}

private class IntList {
    var a = IntArray(1024); var size = 0
    operator fun plusAssign(v: Int) { if (size == a.size) a = a.copyOf(size * 2); a[size++] = v }
    operator fun get(i: Int) = a[i]
    operator fun set(i: Int, v: Int) { a[i] = v }
    fun toArray() = a.copyOf(size)
}

private class LongList {
    var a = LongArray(1024); var size = 0
    operator fun plusAssign(v: Long) { if (size == a.size) a = a.copyOf(size * 2); a[size++] = v }
    operator fun get(i: Int) = a[i]
    fun toArray() = a.copyOf(size)
}

private class ByteList {
    var a = ByteArray(1024); var size = 0
    operator fun plusAssign(v: Byte) { if (size == a.size) a = a.copyOf(size * 2); a[size++] = v }
    operator fun get(i: Int) = a[i]
    fun toArray() = a.copyOf(size)
}
