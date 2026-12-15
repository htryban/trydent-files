package com.trydent.files.core.search

import android.content.ContentResolver
import android.content.Context
import android.os.Bundle
import android.os.CancellationSignal
import android.provider.MediaStore
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileKind
import com.trydent.files.core.vfs.FileSystem
import com.trydent.files.core.vfs.FileSystems
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import com.trydent.files.core.vfs.RootFileSystem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.coroutineContext

data class SearchHit(
    val item: FileItem,
    val score: Int,
    /** Matched character ranges in [FileItem.name], for highlighting. */
    val ranges: List<IntRange>,
) {
    /** Found by the typo-tolerant pass. */
    val similar: Boolean get() = score >= 8
}

enum class HitSource { Index, MediaStore, Live }

data class SearchRequest(
    val query: SearchQuery,
    val scope: SearchScope,
    val folder: FsLocation?,
    val type: TypeFilter?,
    val showHidden: Boolean,
    /** What this search skips ([SearchExclusions.applying]: already without the ones it was opened inside). */
    val excluded: List<FsLocation> = emptyList(),
)

data class SearchResult(
    val hits: List<SearchHit> = emptyList(),
    val running: Boolean = false,
    val scannedDirs: Int = 0,
    val source: HitSource? = null,
    val elapsedMs: Long = 0,
    val truncated: Boolean = false,
    /** Connected locations that were searched besides this device. */
    val remotes: List<String> = emptyList(),
    /** Of [remotes], the ones still being searched. */
    val searching: List<String> = emptyList(),
    /** Of [remotes], the ones searched folder by folder, for want of an index: slow on a big one. */
    val walked: List<String> = emptyList(),
)

/**
 * Runs one search, emitting results as they come in. Picks the fastest source that covers the
 * scope: the file indexes when they are on (this device's and any network location's), Android's
 * media index for the whole device otherwise, a server's own search (Google Drive), and a live
 * walk for whatever else (root folders the index doesn't cover, network locations not indexed).
 */
class SearchEngine(
    private val context: Context,
    private val fss: FileSystems,
    private val index: FileIndex,
) {
    fun search(r: SearchRequest): Flow<SearchResult> = channelFlow {
        val started = System.currentTimeMillis()
        if (r.query.isEmpty) { send(SearchResult()); return@channelFlow }
        val idx = index.snapshot
        val nets = index.networkSnapshots()
        when (r.scope) {
            SearchScope.Folder -> {
                val folder = r.folder ?: return@channelFlow
                val covering = (listOfNotNull(idx) + nets.values).firstNotNullOfOrNull { s ->
                    // Only if the index read inside it (not a folder it skipped, or past its size limit).
                    s.find(folder).takeIf { it >= 0 && (s.firstChild[it] >= 0 || !s.isDir(it)) }?.let { s to it }
                }
                if (covering != null) {
                    val (s, e) = covering
                    send(SearchResult(indexSearch(s, r, under = e, includeRoot = true), source = HitSource.Index, elapsedMs = since(started)))
                } else {
                    val fs = fss.find(folder.fsId) ?: return@channelFlow
                    stream(emptyList(), null, listOf(Source(fs, folder)), r, started, remotes = emptyList())
                }
            }
            SearchScope.Device, SearchScope.Everywhere -> {
                val everywhere = r.scope == SearchScope.Everywhere
                var base = if (idx != null) indexSearch(idx, r, under = -1, includeRoot = everywhere) else mediaStoreSearch(r)
                val source = if (idx != null) HitSource.Index else HitSource.MediaStore
                if (!everywhere) {
                    send(SearchResult(base, source = source, elapsedMs = since(started)))
                    return@channelFlow
                }
                val remotes = fss.all().filter { it.isRemote }
                // Indexed network locations answer at once, with this device; the rest are searched
                // side by side, their results added as they turn up.
                val indexed = remotes.mapNotNull { fs -> nets[fs.id]?.let { fs.id to indexSearch(it, r, under = -1, includeRoot = true) } }.toMap()
                if (indexed.isNotEmpty()) base = rank(base + indexed.values.flatten()).take(LIMIT)
                // An indexed location that searches by name on its server (Drive) is still asked: for
                // what its index doesn't hold ("Shared with me", and what's new since it was read).
                // One that can only be walked isn't.
                val others = remotes.filter { it.id !in nets || it.searchesNames }.map { fs ->
                    Source(fs, null, indexed = fs.id in nets, known = indexed[fs.id]?.mapTo(HashSet()) { it.item.location }.orEmpty())
                }
                stream(base, source, others, r, started, remotes.map { it.label })
            }
        }
    }.flowOn(Dispatchers.Default)

    private fun since(t: Long) = System.currentTimeMillis() - t

    private fun rank(hits: List<SearchHit>) = hits.sortedWith(compareBy<SearchHit> { it.score }.thenByDescending { it.item.lastModified })

    // ---- index ----

    private fun indexSearch(s: IndexSnapshot, r: SearchRequest, under: Int, includeRoot: Boolean): List<SearchHit> {
        val q = r.query
        val found = ArrayList<Pair<Int, Match>>()
        val parent = s.parent; val flags = s.flags; val names = s.names; val norms = s.norms
        val initials = s.initials; val compacts = s.compacts
        val hiddenMask = if (r.showHidden) 0 else IndexSnapshot.IN_HIDDEN
        // The index leaves exclusions out, but one made a moment ago may still be in it.
        val blocked = r.excluded.mapNotNull { indexEntry(s, it) }.toIntArray()
        fun pass(fuzzy: Boolean, skip: BooleanArray?) {
            for (i in 0 until s.count) {
                val f = flags[i].toInt()
                if (parent[i] < 0 || f and hiddenMask != 0 || skip != null && skip[i]) continue
                val m = q.match(names[i], norms[i], fuzzy, f and IndexSnapshot.DIR != 0, initials[i], compacts[i]) ?: continue
                if (fuzzy && m.score < 8) continue
                if (q.hasDirs) {
                    var up = parent[i]
                    if (!q.dirsMatch { if (up < 0) null else norms[up].also { up = parent[up] } }) continue
                }
                if (r.type != null && !r.type.accepts(s.isDir(i)) { kindOf(s.names[i]) }) continue
                if (under >= 0 && !s.isUnder(i, under)) continue
                if (!includeRoot && under < 0 && s.rootOf(i).fsId == RootFileSystem.ID) continue
                if (blocked.isNotEmpty() && blocked.any { b -> s.isWithin(i, b) }) continue
                found += i to m
            }
        }
        pass(fuzzy = false, skip = null)
        if (found.size < 8 && q.fuzzyEligible) pass(fuzzy = true, skip = BooleanArray(s.count).also { b -> found.forEach { b[it.first] = true } })
        val ranked = found.sortedWith(
            compareBy<Pair<Int, Match>> { it.second.score }
                .thenByDescending { s.mtime[it.first] }
                .thenBy { s.names[it.first] },
        )
        return ranked.take(LIMIT).mapIndexedNotNull { n, (i, m) ->
            val item = s.item(i)
            // The index can lag behind for files changed inside unchanged folders: re-check the top.
            if (n < RESTAT && item.location.fsId == LocalFileSystem.ID) restat(item)?.let { SearchHit(it, m.score, m.ranges) }
            else SearchHit(item, m.score, m.ranges)
        }
    }

    /** Where [loc] is in the index, under either of the two ids for this device's files. */
    private fun indexEntry(s: IndexSnapshot, loc: FsLocation): Int? {
        if (!SearchExclusions.isDevice(loc.fsId)) return s.find(loc).takeIf { it >= 0 }
        val e = s.find(loc).takeIf { it >= 0 }
            ?: s.find(loc.copy(fsId = if (loc.fsId == LocalFileSystem.ID) RootFileSystem.ID else LocalFileSystem.ID))
        return e.takeIf { it >= 0 }
    }

    private fun restat(item: FileItem): FileItem? = try {
        val st = Os.lstat(item.path)
        item.copy(size = if (item.isDirectory) 0 else st.st_size, lastModified = st.st_mtime * 1000)
    } catch (_: ErrnoException) {
        null
    }

    // ---- MediaStore ----

    private fun mediaStoreSearch(r: SearchRequest): List<SearchHit> {
        val q = r.query
        val name = MediaStore.MediaColumns.DISPLAY_NAME
        @Suppress("DEPRECATION") val data = MediaStore.MediaColumns.DATA
        val where = ArrayList<String>(); val args = ArrayList<String>()
        for (t in q.terms) { where += "$name LIKE ? ESCAPE '\\'"; args += "%${escape(t)}%" }
        // A narrowing guess in SQL (it can't fold accents); the real folder check is below.
        for (d in q.dirSegments) if (d.all { it.code < 128 }) { where += "$data LIKE ? ESCAPE '\\'"; args += "%/%${escape(d)}%/%" }
        if (q.extensions.isNotEmpty()) {
            where += q.extensions.joinToString(" OR ", "(", ")") { "$name LIKE ? ESCAPE '\\'" }
            q.extensions.forEach { args += "%.${escape(it)}" }
        }
        if (!r.showHidden) where += "$data NOT LIKE '%/.%'"
        for (ex in r.excluded) {
            if (!SearchExclusions.isDevice(ex.fsId)) continue
            val p = SearchExclusions.clean(ex.path)
            where += "($data != ? AND $data NOT LIKE ? ESCAPE '\\')"
            args += p; args += "${escape(p.trimEnd('/'))}/%"
        }
        val bundle = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, where.joinToString(" AND ").ifEmpty { "1=1" })
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args.toTypedArray())
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")
            putInt(ContentResolver.QUERY_ARG_LIMIT, 4000)
        }
        val projection = arrayOf(data, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.MIME_TYPE, "format")
        val out = ArrayList<SearchHit>()
        val cancel = CancellationSignal()
        runCatching {
            context.contentResolver.query(MediaStore.Files.getContentUri("external"), projection, bundle, cancel)?.use { c ->
                while (c.moveToNext()) {
                    val path = c.getString(0) ?: continue
                    val n = path.substringAfterLast('/')
                    val isDir = c.getInt(4) == 0x3001
                    val m = q.match(n, isDir = isDir) ?: continue
                    if (!q.dirsMatchPath(path)) continue
                    if (r.type != null && !r.type.accepts(isDir) { kindOf(n) }) continue
                    out += SearchHit(
                        FileItem(
                            location = FsLocation(LocalFileSystem.ID, path),
                            isDirectory = isDir,
                            size = if (isDir) 0 else c.getLong(1),
                            lastModified = c.getLong(2) * 1000,
                            mimeType = c.getString(3),
                        ),
                        m.score, m.ranges,
                    )
                }
            }
        }
        return out.sortedWith(compareBy<SearchHit> { it.score }.thenByDescending { it.item.lastModified }).take(LIMIT)
    }

    private fun escape(s: String) = s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    // ---- searched as they are: servers and live walks ----

    /** One location searched without an index; written by its search, read for each update. */
    private class Source(
        val fs: FileSystem,
        /** Null: all of it. */
        val folder: FsLocation?,
        /** It has an index: never walked. */
        val indexed: Boolean = false,
        /** What its index already found: not added again. */
        val known: Set<FsLocation> = emptySet(),
    ) {
        @Volatile var hits: List<SearchHit> = emptyList()
        @Volatile var dirs = 0
        @Volatile var walked = false
        @Volatile var truncated = false
        @Volatile var done = false
    }

    /**
     * Sends [base] at once, then searches [sources] side by side, sending the results so far a
     * few times a second until all are done.
     */
    private suspend fun ProducerScope<SearchResult>.stream(
        base: List<SearchHit>,
        baseSource: HitSource?,
        sources: List<Source>,
        r: SearchRequest,
        started: Long,
        remotes: List<String>,
    ) {
        fun result(running: Boolean): SearchResult {
            val all = if (sources.isEmpty()) base else rank(base + sources.flatMap { it.hits })
            return SearchResult(
                hits = all.take(LIMIT),
                running = running,
                scannedDirs = sources.sumOf { it.dirs },
                source = if (sources.any { it.walked } || baseSource == null) HitSource.Live else baseSource,
                elapsedMs = since(started),
                truncated = all.size > LIMIT || sources.any { it.truncated },
                remotes = remotes,
                searching = sources.filter { !it.done }.map { it.fs.label },
                walked = sources.filter { it.walked }.map { it.fs.label },
            )
        }
        if (sources.isEmpty()) { send(result(running = false)); return }
        send(result(running = true))
        val changes = AtomicInteger()
        coroutineScope {
            val searches = sources.map { s ->
                launch {
                    try { searchSource(s, r) { changes.incrementAndGet() } } finally { s.done = true; changes.incrementAndGet() }
                }
            }
            val updates = launch {
                var sent = 0
                while (true) {
                    delay(150)
                    val now = changes.get()
                    if (now != sent) { sent = now; send(result(running = true)) }
                }
            }
            searches.joinAll()
            updates.cancel()
        }
        send(result(running = false))
    }

    private suspend fun searchSource(s: Source, r: SearchRequest, changed: () -> Unit) {
        val fs = s.fs
        val q = r.query
        val skip = r.excluded.filter { SearchExclusions.sameFiles(it.fsId, fs.id) }
        val start = s.folder ?: FsLocation(fs.id, "/")
        if (skip.any { SearchExclusions.covers(it, start) }) return
        // The server's own name search (Google Drive): one request.
        val found = try {
            fs.searchNames(q.terms, q.extensions, start.path.takeIf { it != "/" })
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("TrydentSearch", "${fs.id}: server search failed", e)
            emptyList() // offline or signed out: the other results still show
        }
        if (found != null) {
            s.hits = found.mapNotNull { item ->
                if (item.location in s.known) return@mapNotNull null
                if (!r.showHidden && item.isHidden) return@mapNotNull null
                if (skip.any { SearchExclusions.covers(it, item.location) }) return@mapNotNull null
                if (!q.dirsMatchPath(item.path)) return@mapNotNull null
                if (r.type != null && !r.type.accepts(item.isDirectory) { item.kind }) return@mapNotNull null
                val m = q.match(item.name, fuzzy = true, isDir = item.isDirectory) ?: return@mapNotNull null
                SearchHit(item, m.score, m.ranges)
            }
            changed()
            return
        }
        if (s.indexed) return
        s.walked = true
        walk(fs, s.folder ?: FsLocation(fs.id, fs.rootPath), r, skip, s, changed)
    }

    /** Walks [start] breadth-first (a few folders at once on a server), publishing hits into [s] as they are found. */
    private suspend fun walk(fs: FileSystem, start: FsLocation, r: SearchRequest, skip: List<FsLocation>, s: Source, changed: () -> Unit) {
        val q = r.query
        val hits = ArrayList<SearchHit>()
        val queue = ArrayDeque<String>().apply { add(start.path) }
        val local = fs.id == LocalFileSystem.ID
        val parallel = if (fs.isRemote) 4 else 1
        val skipNames = if (fs.isRemote) NETWORK_SKIP else emptySet()
        val skipPaths = skip.mapTo(HashSet()) { SearchExclusions.clean(it.path) }
        var lastPublish = 0L
        while (queue.isNotEmpty()) {
            coroutineContext.ensureActive()
            val batch = List(minOf(parallel, queue.size)) { queue.removeFirst() }
            val listed: List<List<FileItem>> = if (batch.size == 1) {
                listOf(if (local) localList(batch[0], start.fsId) else runCatching { fs.list(batch[0]) }.getOrDefault(emptyList()))
            } else coroutineScope {
                batch.map { dir -> async { runCatching { fs.list(dir) }.getOrDefault(emptyList()) } }.awaitAll()
            }
            for ((k, dir) in batch.withIndex()) {
                for (item in listed[k]) {
                    if (!r.showHidden && item.isHidden) continue
                    if (item.name in skipNames) continue
                    if (skipPaths.isNotEmpty() && SearchExclusions.clean(item.path) in skipPaths) continue
                    if (item.isDirectory && !item.isSymlink && dir.trimEnd('/') + "/" + item.name !in SKIP) queue.addLast(item.path)
                    val m = q.match(item.name, fuzzy = true, isDir = item.isDirectory) ?: continue
                    if (!q.dirsMatchPath(item.path)) continue
                    if (r.type != null && !r.type.accepts(item.isDirectory) { item.kind }) continue
                    if (hits.size < LIVE_CAP) hits += SearchHit(item, m.score, m.ranges) else s.truncated = true
                }
                s.dirs++
            }
            val now = System.currentTimeMillis()
            if (now - lastPublish > 100) {
                lastPublish = now
                s.hits = ArrayList(hits)
                changed()
            }
        }
        s.hits = hits
        changed()
    }

    /** Leaner than [LocalFileSystem.list]: no child counts. */
    private fun localList(dir: String, fsId: String): List<FileItem> {
        val names = File(dir).list() ?: return emptyList()
        val base = if (dir.endsWith('/')) dir else "$dir/"
        val out = ArrayList<FileItem>(names.size)
        for (n in names) {
            // Android's trash (renamed `.trashed-…` files and folders) isn't part of the files.
            if (n.startsWith(".trashed-")) continue
            val st = try { Os.lstat(base + n) } catch (_: ErrnoException) { continue }
            val link = OsConstants.S_ISLNK(st.st_mode)
            out += FileItem(
                location = FsLocation(fsId, base + n),
                isDirectory = OsConstants.S_ISDIR(st.st_mode),
                size = st.st_size,
                lastModified = st.st_mtime * 1000,
                isSymlink = link,
            )
        }
        return out
    }

    private fun kindOf(name: String): FileKind = FileKind.of(name.substringAfterLast('.', "").lowercase())

    companion object {
        const val LIMIT = 500
        private const val RESTAT = 120
        private const val LIVE_CAP = 5000
        private val SKIP = setOf("/proc", "/sys", "/dev", com.trydent.files.core.storage.RootTrash.DIR)
    }
}
