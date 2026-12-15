package com.trydent.files.core.search

import android.content.Context
import android.os.Build
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import android.util.Log
import com.trydent.files.BuildConfig
import com.trydent.files.core.net.NetProblem
import com.trydent.files.core.root.RootManager
import com.trydent.files.core.storage.RootTrash
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileSystem
import com.trydent.files.core.vfs.FileSystems
import com.trydent.files.core.vfs.FsException
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import com.trydent.files.core.vfs.RootFileSystem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** One crawled tree: a storage volume, a system partition read through root, or a network location. */
data class IndexRoot(val fsId: String, val path: String, val entry: Int)

/**
 * One index, immutable. Entries are in the order folders were read, so a folder's children sit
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
    /** It stopped at the size limit: the deepest folders aren't in it. */
    val truncated: Boolean = false,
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
    data class Ready(
        val files: Int,
        val dirs: Int,
        val builtAt: Long,
        val bytes: Long,
        val system: Boolean,
        /** Stopped at the size limit. */
        val truncated: Boolean = false,
        /** The last update failed (a network location out of reach): this is the index from before. */
        val problem: String? = null,
    ) : IndexStatus
    data class Failed(val message: String) : IndexStatus
}

/**
 * Private indexes of file and folder names, kept in the app's files dir: one for this device's
 * storage (and, with root, its system folders), and one per network location the user picked.
 * Each has its own file and lock, so a slow network crawl never holds up this device's. Opt-in:
 * searching without them uses Android's media index (fast, but blind to hidden files and folders)
 * and walks network locations folder by folder.
 */
class FileIndex(
    private val context: Context,
    private val root: RootManager,
    private val fss: FileSystems,
    private val scope: CoroutineScope,
    private val volumes: suspend () -> List<String>,
) {
    private val _status = MutableStateFlow<IndexStatus>(IndexStatus.Off)
    /** This device's index. */
    val status: StateFlow<IndexStatus> = _status.asStateFlow()

    private val _networkStatus = MutableStateFlow<Map<String, IndexStatus>>(emptyMap())
    /** Each indexed network location's, by file system id. */
    val networkStatus: StateFlow<Map<String, IndexStatus>> = _networkStatus.asStateFlow()

    private val _version = MutableStateFlow(0)
    /** Bumps whenever a new snapshot is in place, so open searches re-run. */
    val version: StateFlow<Int> = _version.asStateFlow()

    @Volatile private var enabled = false
    @Volatile private var includeSystem = false
    private var pendingRefresh: Job? = null
    private val pendingNet = HashMap<String, Pair<Job, Set<String>>>()

    private val device = IndexPart(
        file = File(context.filesDir, "search-index.bin"),
        maxEntries = MAX_ENTRIES,
        parallel = 1,
        network = false,
        specs = {
            buildList {
                volumes().forEach { add(RootSpec(LocalFileSystem.ID, it, LocalLister, Check.Stamps)) }
                if (includeSystem && root.isGranted) {
                    val rl = RootLister(root)
                    // The partitions only change with a system update; /data ones any time.
                    SYSTEM_ROOTS.forEach { add(RootSpec(RootFileSystem.ID, it, rl, if (it.startsWith("/data/")) Check.Stamps else Check.Trust)) }
                }
            }
        },
        matches = { s -> s.roots.any { it.fsId == RootFileSystem.ID } == (includeSystem && root.isGranted) },
        onStatus = { _status.value = it },
        onSnapshot = { _version.update { it + 1 } },
    )
    private val nets = ConcurrentHashMap<String, IndexPart>()

    /** This device's index. */
    val snapshot: IndexSnapshot? get() = device.snapshot

    /** The network locations' indexes there are, by file system id. */
    fun networkSnapshots(): Map<String, IndexSnapshot> = buildMap {
        nets.forEach { (id, p) -> if (fss.find(id) != null) p.snapshot?.let { put(id, it) } }
    }

    /** Network locations being indexed (built or not yet). */
    fun indexedNetworks(): Set<String> = nets.keys.toSet()

    /**
     * Follows the settings: loads the stored indexes and freshens them, or throws them away. A
     * change to [excluded] updates them right away. [network] names the network locations to
     * index (file system ids).
     */
    fun configure(enabled: Boolean, includeSystem: Boolean, excluded: List<FsLocation>, network: Set<String>) {
        val systemChanged = this.includeSystem != includeSystem
        this.enabled = enabled; this.includeSystem = includeSystem
        device.excluded = SearchExclusions.devicePaths(excluded)
        val wanted = if (enabled) network.filterTo(HashSet()) { fss.find(it) != null } else emptySet()
        for (id in nets.keys.toList()) if (id !in wanted) nets.remove(id)?.let { p ->
            scope.launch { p.discard(); _networkStatus.update { it - id } }
        }
        if (!enabled) {
            scope.launch { device.discard() }
        } else {
            device.launch {
                device.load()
                device.refresh(maxAgeMs = if (systemChanged && device.snapshot != null) 0 else 10 * 60_000L)
            }
        }
        for (id in wanted) {
            val p = nets.getOrPut(id) { networkPart(id) }
            p.excluded = excluded.filter { it.fsId == id }.mapTo(HashSet()) { SearchExclusions.clean(it.path) }
            p.launch { p.load(); p.refresh(NET_MAX_AGE) }
        }
        // Files of locations no longer indexed (removed, or switched off before a restart).
        scope.launch(Dispatchers.IO) {
            val keep = wanted.mapTo(HashSet()) { netFile(it).name }
            context.filesDir.listFiles { f -> f.name.startsWith(NET_PREFIX) && f.name !in keep }?.forEach { it.delete() }
        }
    }

    private fun netFile(fsId: String) = File(context.filesDir, NET_PREFIX + fsId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".bin")

    private fun networkPart(fsId: String) = IndexPart(
        file = netFile(fsId),
        maxEntries = MAX_NET_ENTRIES,
        parallel = NET_PARALLEL,
        network = true,
        specs = { listOfNotNull(fss.find(fsId)?.let { RootSpec(fsId, it.rootPath, FsLister(it), Check.All) }) },
        matches = { s -> fss.find(fsId)?.let { fs -> s.roots.singleOrNull()?.path == fs.rootPath } == true },
        onStatus = { st -> if (nets.containsKey(fsId)) _networkStatus.update { it + (fsId to st) } },
        onSnapshot = { _version.update { it + 1 } },
    )

    /** Freshen this device's index if it is older than [maxAgeMs]. Cheap: only changed folders are re-read. */
    suspend fun refresh(maxAgeMs: Long = 0) {
        if (!enabled) return
        device.load()
        device.refresh(maxAgeMs)
    }

    /** Network indexes older than [maxAgeMs] are read again (in the background: join the jobs to wait). */
    fun refreshNetwork(maxAgeMs: Long): List<Job> {
        if (!enabled) return emptyList()
        return nets.values.map { p -> p.launch { p.load(); p.refresh(maxAgeMs) } }
    }

    /** "Update now": every index, every folder read again. */
    fun refreshAll() {
        if (!enabled) return
        device.launch { device.load(); device.refresh(0, full = true) }
        nets.values.forEach { p -> p.launch { p.load(); p.refresh(0, full = true) } }
    }

    /** Something changed at [location] (one of our own operations): update its index shortly. */
    fun changed(location: FsLocation) {
        if (!enabled) return
        if (SearchExclusions.isDevice(location.fsId)) {
            pendingRefresh?.cancel()
            pendingRefresh = device.launch { delay(1500); device.refresh() }
            return
        }
        val p = nets[location.fsId] ?: return
        // Only the folders that changed are read again (the server may be slow); a full read
        // happens when the index is old.
        val path = SearchExclusions.clean(location.path)
        synchronized(pendingNet) {
            val folders = pendingNet[location.fsId]?.let { (job, set) -> job.cancel(); set }.orEmpty() +
                path + path.substringBeforeLast('/', "").ifEmpty { "/" }
            pendingNet[location.fsId] = p.launch {
                delay(2500)
                synchronized(pendingNet) { pendingNet.remove(location.fsId) }
                p.refresh(NET_MAX_AGE, relist = folders)
            } to folders
        }
    }

    fun refreshSoon(maxAgeMs: Long) {
        if (!enabled) return
        device.launch { device.load(); device.refresh(maxAgeMs) }
        refreshNetwork(NET_SEARCH_AGE)
    }

    companion object {
        private const val MAX_ENTRIES = 1_500_000
        /** About 60 MB of memory each, at most. A bigger share keeps its upper folders. */
        private const val MAX_NET_ENTRIES = 400_000
        /** Folders read at once on a network location: its round trips, not the phone, are the limit. */
        private const val NET_PARALLEL = 16
        private const val NET_PREFIX = "search-index-net-"
        /**
         * A network index is read again in full when it's older than this (at launch)... A big
         * share takes minutes: a server can't say what changed, so every folder is read again.
         */
        const val NET_MAX_AGE = 12 * 60 * 60_000L
        /** ...or than this, when a search is opened (or the background job runs). */
        const val NET_SEARCH_AGE = 6 * 60 * 60_000L

        /** Read through root when "system files" is on. /data is left out: it's mostly app caches. */
        val SYSTEM_ROOTS = listOf("/system", "/system_ext", "/product", "/vendor", "/odm", "/data/adb", "/data/local/tmp")
    }
}

/** How a refresh decides which folders to read again. */
private enum class Check {
    /** A folder whose modified time changed; an unchanged one's subfolders are stat'd for theirs (cheap here). */
    Stamps,
    /** Every folder (a network location: a stat costs a round trip, like a listing). */
    All,
    /** Only folders seen to change (and ones asked for): the rest is copied from the old index as it was. */
    Trust,
}

private class Lite(val name: String, val isDir: Boolean, val isLink: Boolean, val size: Long, val mtime: Long)

private interface Lister {
    /** Folder mtime in ms (0 when unknown), or null when it is gone or unreadable. Throws when the location is out of reach. */
    suspend fun dirStamp(path: String): Long?
    /** Null when unreadable. Throws when the location is out of reach. */
    suspend fun list(path: String): List<Lite>?
    /** Names never recorded or walked into. */
    val skip: Set<String> get() = emptySet()
    /**
     * About to read everything under [root]: a lister that can fetch it all at once does so here
     * (throws if it can't reach it). [progress]: items fetched so far.
     */
    suspend fun prepare(root: String, progress: (Int) -> Unit) {}
    /** Done: let go of what [prepare] fetched. */
    fun release() {}
}

private class RootSpec(val fsId: String, val path: String, val lister: Lister, val check: Check)

private object LocalLister : Lister {
    override suspend fun dirStamp(path: String): Long? = try { stamp(Os.stat(path)) } catch (_: ErrnoException) { null }

    override suspend fun list(path: String): List<Lite>? {
        val names = File(path).list() ?: return null
        val base = if (path.endsWith('/')) path else "$path/"
        val out = ArrayList<Lite>(names.size)
        for (n in names) {
            // Android's trash (renamed `.trashed-…` files and folders) isn't part of the files.
            if (n.startsWith(".trashed-")) continue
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

private class RootLister(private val root: RootManager) : Lister {
    override suspend fun dirStamp(path: String): Long? = runCatching { root.fs().stat(path).mtimeMs }.getOrNull()
    override suspend fun list(path: String): List<Lite>? = runCatching {
        // The root trash (/data/trydent-trash) isn't part of the files.
        root.fs().list(path).filter { path.trimEnd('/') + "/" + it.name != RootTrash.DIR }
            .map { Lite(it.name, it.isDir && !it.isLink, it.isLink, it.size, it.mtimeMs) }
    }.getOrNull()
}

/**
 * A network or cloud location, through its file system. Any failure throws: the crawl keeps what
 * the old index had there rather than lose it to a moment's trouble.
 */
private class FsLister(private val fs: FileSystem) : Lister {
    /** Everything at once, when the server can ([FileSystem.listTree]): folders are then answered from it. */
    @Volatile private var tree: Map<String, List<FileItem>>? = null

    override suspend fun prepare(root: String, progress: (Int) -> Unit) { tree = fs.listTree(root, progress) }
    override fun release() { tree = null }

    override suspend fun dirStamp(path: String): Long = fs.stat(path).lastModified

    override suspend fun list(path: String): List<Lite> =
        (tree?.get(path) ?: fs.list(path)).map { Lite(it.name, it.isDirectory && !it.isSymlink, it.isSymlink, it.size, it.lastModified) }

    override val skip get() = NETWORK_SKIP
}

/** NAS housekeeping, never indexed or searched: thumbnails, recycle bins and snapshots (each a copy of everything). */
internal val NETWORK_SKIP = setOf(
    "@eaDir", "#recycle", "#snapshot", "@Recycle", "@Recently-Snapshot", ".@__thumb", "@__thumb",
    "\$RECYCLE.BIN", "System Volume Information", ".snapshot", ".snapshots", ".zfs", ".AppleDouble", ".TemporaryItems",
)

/** What reading one folder found. */
private sealed interface Read {
    /** Unchanged: its children as the old index has them, with fresh modified times for subfolders where known. */
    class Copy(val stamps: LongArray?) : Read
    class Listed(val children: List<Lite>) : Read
    data object Unreadable : Read
    class Unreachable(val error: Exception) : Read
}

private const val KEEP = Long.MIN_VALUE

/** One stored index and the lock and status that go with it. */
private class IndexPart(
    val file: File,
    private val maxEntries: Int,
    private val parallel: Int,
    private val network: Boolean,
    private val specs: suspend () -> List<RootSpec>,
    /** The snapshot covers what it should now (system folders on or off; the same top folder). */
    private val matches: (IndexSnapshot) -> Boolean,
    private val onStatus: (IndexStatus) -> Unit,
    private val onSnapshot: () -> Unit,
) {
    private val mutex = Mutex()
    private val jobs = SupervisorJob()
    @Volatile var snapshot: IndexSnapshot? = null
        private set
    @Volatile var excluded: Set<String> = emptySet()

    fun launch(block: suspend CoroutineScope.() -> Unit): Job = CoroutineScope(Dispatchers.Default + jobs).launch(block = block)

    /** Stops any update and forgets the index, file and all. */
    suspend fun discard() {
        jobs.cancelChildren()
        jobs.children.toList().joinAll()
        mutex.withLock {
            if (snapshot != null) { snapshot = null; onSnapshot() }
            withContext(Dispatchers.IO) { file.delete(); File(file.path + ".tmp").delete() }
            onStatus(IndexStatus.Off)
        }
    }

    suspend fun load() = mutex.withLock {
        if (snapshot != null) return@withLock
        if (!withContext(Dispatchers.IO) { file.exists() }) return@withLock
        onStatus(IndexStatus.Loading)
        val s = withContext(Dispatchers.IO) { runCatching { read(file) }.getOrNull() }
        if (s != null) { snapshot = s; onSnapshot(); onStatus(readyOf(s)) }
        else onStatus(IndexStatus.Off)
    }

    /**
     * Freshens the index if it is older than [maxAgeMs], or covers what it shouldn't. [relist]
     * names folders to read again whatever their age; [full] reads every folder.
     */
    suspend fun refresh(maxAgeMs: Long = 0, relist: Set<String> = emptySet(), full: Boolean = false) = mutex.withLock {
        val old = snapshot
        val age = old?.let { System.currentTimeMillis() - it.builtAt } ?: Long.MAX_VALUE
        val excluded = this.excluded
        if (old != null && !full && age < maxAgeMs && matches(old) && old.excluded == excluded && relist.isEmpty()) return@withLock
        // A network location is read in full only when its index is old; otherwise only what changed.
        val trustOld = network && !full && old != null && age < maxAgeMs && matches(old)
        try {
            val next = withContext(Dispatchers.IO) { crawl(old, excluded, relist, full, trustOld) }
            snapshot = next; onSnapshot()
            withContext(Dispatchers.IO) { write(next, file) }
            onStatus(readyOf(next))
        } catch (e: CancellationException) {
            old?.let { onStatus(readyOf(it)) }
            throw e
        } catch (e: Throwable) {
            val message = (e as? FsException)?.message ?: e.message ?: "Indexing failed"
            if (BuildConfig.DEBUG) Log.d("TrydentIndex", "${file.name}: failed", e)
            onStatus(old?.let { readyOf(it).copy(problem = message) } ?: IndexStatus.Failed(message))
        }
    }

    private fun readyOf(s: IndexSnapshot) = IndexStatus.Ready(
        files = s.files, dirs = s.dirs, builtAt = s.builtAt, bytes = file.length(),
        system = s.roots.any { it.fsId == RootFileSystem.ID }, truncated = s.truncated,
    )

    // ---- crawling ----

    /** A folder to read: its new entry, path, entry in the old index (or -1), and modified time. */
    private class Dir(val e: Int, val path: String, val o: Int, val stamp: Long, val lister: Lister, val check: Check)

    private suspend fun crawl(old: IndexSnapshot?, excluded: Set<String>, relist0: Set<String>, full: Boolean, trustOld: Boolean): IndexSnapshot {
        // Folders holding something that was excluded before but isn't now: an unchanged folder's
        // children are copied from the old index, which left that thing out, so read these afresh.
        val relist = HashSet(relist0)
        old?.excluded.orEmpty().minus(excluded).forEach { relist += it.substringBeforeLast('/').ifEmpty { "/" } }
        val names = ArrayList<String>(old?.count ?: 65536)
        val parent = IntList(); val flags = ByteList(); val size = LongList(); val mtime = LongList()
        val firstChild = IntList(); val childCount = IntList()
        val roots = ArrayList<IndexRoot>()

        fun add(name: String, p: Int, f: Int, sz: Long, mt: Long): Int {
            names += name; parent += p; flags += f.toByte(); size += sz; mtime += mt
            firstChild += -1; childCount += 0
            return names.size - 1
        }
        fun join(dir: String, name: String) = if (dir.endsWith('/')) dir + name else "$dir/$name"

        val queue = ArrayDeque<Dir>()
        val specList = specs()
        for (spec in specList) {
            if (spec.path in excluded) continue
            val stamp = spec.lister.dirStamp(spec.path) ?: continue
            val e = add(spec.path, -1, IndexSnapshot.DIR, 0, stamp)
            roots += IndexRoot(spec.fsId, spec.path, e)
            val oldRoot = old?.roots?.firstOrNull { it.fsId == spec.fsId && it.path == spec.path }?.entry ?: -1
            val check = when {
                full -> Check.All
                trustOld -> Check.Trust
                else -> spec.check
            }
            if (check == Check.All) spec.lister.prepare(spec.path) { n -> onStatus(IndexStatus.Building(0, n, old == null)) }
            queue.addLast(Dir(e, spec.path, oldRoot, stamp, spec.lister, check))
        }

        suspend fun read(d: Dir): Read {
            val o = d.o; val stamp = d.stamp
            val known = old != null && o >= 0 && old.firstChild[o] >= 0
            // 0: the server doesn't say (its list of shares, a share's top). Trusting the old
            // index, that's as good as unchanged (a full read comes round); otherwise it's read.
            val unchanged = known && d.path !in relist &&
                (if (stamp == 0L) d.check == Check.Trust else old!!.mtime[o] == stamp)
            if (unchanged && d.check == Check.Trust) return Read.Copy(null)
            if (unchanged && d.check == Check.Stamps) {
                // Its own entries are as they were, but a subfolder's may not be: its time tells.
                val s = old!!.firstChild[o]; val n = old.childCount[o]
                val fresh = LongArray(n) { KEEP }
                for (k in 0 until n) if (old.isDir(s + k)) fresh[k] = d.lister.dirStamp(join(d.path, old.names[s + k])) ?: KEEP
                return Read.Copy(fresh)
            }
            return try {
                d.lister.list(d.path)?.let { Read.Listed(it) } ?: Read.Unreadable
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Read.Unreachable(e)
            }
        }

        val first = old == null
        val started = System.currentTimeMillis()
        var dirsDone = 0
        var lastReport = 0L
        var failures = 0
        var truncated = false
        // [parallel] readers keep that many folders in flight (on a server, its round trips are
        // the limit); this loop alone writes the index, a folder's children at once, in the order
        // folders come back.
        val work = Channel<Dir>(Channel.UNLIMITED)
        val done = Channel<Pair<Dir, Read>>(Channel.UNLIMITED)
        var outstanding = 0
        fun enqueue(d: Dir) { outstanding++; work.trySend(d) }
        queue.forEach(::enqueue)
        queue.clear()
        coroutineScope {
            val readers = List(parallel) { launch(Dispatchers.IO) { for (d in work) done.send(d to read(d)) } }
            try {
                while (outstanding > 0) {
                    val (d, got) = done.receive()
                    outstanding--
                    val e = d.e; val o = d.o
                    val start = names.size
                    var r = got
                    if (r is Read.Unreachable) {
                        // The top can't be read, or the connection dropped: give up, keeping the old
                        // index, rather than lose what's known. Any other trouble with one folder (no
                        // access, a server error) keeps what the old index had in it.
                        val connection = r.error !is FsException || r.error is NetProblem
                        if (parent[e] < 0 || connection && ++failures >= 3) throw r.error
                        r = if (old != null && o >= 0 && old.firstChild[o] >= 0) Read.Copy(null) else Read.Unreadable
                    } else if (r is Read.Listed) failures = 0
                    when (r) {
                        is Read.Copy -> {
                            val s = old!!.firstChild[o]
                            for (k in s until s + old.childCount[o]) {
                                val childPath = join(d.path, old.names[k])
                                if (childPath in excluded) continue
                                val st = r.stamps?.get(k - s)?.takeIf { it != KEEP } ?: old.mtime[k]
                                val ce = add(old.names[k], e, old.flags[k].toInt(), old.size[k], st)
                                if (old.isDir(k) && childPath !in SKIP) enqueue(Dir(ce, childPath, k, st, d.lister, d.check))
                            }
                        }
                        is Read.Listed -> {
                            val hiddenHere = flags[e].toInt() and IndexSnapshot.IN_HIDDEN
                            val skipNames = d.lister.skip
                            // Old subfolders by name, to carry their state over (only worth a map in big folders).
                            val oldKids: Map<String, Int>? = if (old != null && o >= 0 && old.childCount[o] > 32) {
                                val s0 = old.firstChild[o]
                                if (s0 < 0) null else HashMap<String, Int>(old.childCount[o] * 2).also { m ->
                                    for (k in s0 until s0 + old.childCount[o]) if (old.isDir(k)) m[old.names[k]] = k
                                }
                            } else null
                            for (c in r.children) {
                                if (c.name in skipNames) continue
                                val childPath = join(d.path, c.name)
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
                                    enqueue(Dir(ce, childPath, oc, c.mtime, d.lister, d.check))
                                }
                            }
                        }
                        else -> {}
                    }
                    firstChild[e] = start; childCount[e] = names.size - start
                    dirsDone++
                    val now = System.currentTimeMillis()
                    // A refresh is usually done in well under a second: only show progress for slow ones.
                    if (now - lastReport > 250 && (first || now - started > 1500)) {
                        if (BuildConfig.DEBUG && now / 5000 != lastReport / 5000) {
                            Log.d("TrydentIndex", "${file.name}: $dirsDone folders, ${names.size} entries, " +
                                "${dirsDone * 1000L / (now - started).coerceAtLeast(1)} folders/s, at ${d.path}")
                        }
                        lastReport = now
                        onStatus(IndexStatus.Building(dirsDone, names.size, first))
                    }
                    if (names.size > maxEntries) { truncated = true; break }
                }
            } finally {
                work.close()
                readers.forEach { it.cancel() }
                queue.clear()
                specList.forEach { it.lister.release() }
            }
        }
        if (BuildConfig.DEBUG) Log.d("TrydentIndex", "${file.name}: done, $dirsDone folders, ${names.size} entries in ${System.currentTimeMillis() - started} ms")
        val n = names.size
        val nameArr = names.toTypedArray()
        return IndexSnapshot(
            names = nameArr,
            norms = Array(n) { SearchText.normalize(nameArr[it]) },
            parent = parent.toArray(), flags = flags.toArray(), size = size.toArray(), mtime = mtime.toArray(),
            firstChild = firstChild.toArray(), childCount = childCount.toArray(),
            // A quick update (only what changed) keeps the time of the last full read, so the full
            // read still comes round when that gets old.
            roots = roots, builtAt = if (trustOld && old != null) old.builtAt else System.currentTimeMillis(),
            excluded = excluded, truncated = truncated,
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
            out.writeBoolean(s.truncated)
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
        if (format !in 1..FORMAT) return null
        val builtAt = inp.readLong()
        val roots = List(inp.readInt()) { IndexRoot(inp.readUTF(), inp.readUTF(), inp.readInt()) }
        // Format 1 had no exclusions; 2 no size limit.
        val excluded = if (format >= 2) List(inp.readInt()) { inp.readUTF() }.toSet() else emptySet()
        val truncated = format >= 3 && inp.readBoolean()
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
        IndexSnapshot(nameArr, Array(n) { SearchText.normalize(nameArr[it]) }, parent, flags, size, mtime, fc, cc, roots, builtAt, excluded, truncated)
    }

    companion object {
        private const val MAGIC = 0x54464958 // "TFIX"
        private const val FORMAT = 3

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
