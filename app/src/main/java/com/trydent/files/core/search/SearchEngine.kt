package com.trydent.files.core.search

import android.content.ContentResolver
import android.content.Context
import android.os.Bundle
import android.os.CancellationSignal
import android.provider.MediaStore
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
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
import kotlinx.coroutines.isActive
import java.io.File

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
)

/**
 * Runs one search, emitting results as they come in. Picks the fastest source that covers the
 * scope: the file index when it is on, Android's media index for the whole device otherwise,
 * and a live walk for folders the index doesn't cover (root, network).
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
        when (r.scope) {
            SearchScope.Folder -> {
                val folder = r.folder ?: return@channelFlow
                val e = idx?.find(folder) ?: -1
                if (idx != null && e >= 0) {
                    val hits = indexSearch(idx, r, under = e, includeRoot = true)
                    send(SearchResult(hits, source = HitSource.Index, elapsedMs = since(started)))
                } else {
                    liveSearch(fss[folder], folder, r, started, emptyList())
                }
            }
            SearchScope.Device, SearchScope.Everywhere -> {
                val everywhere = r.scope == SearchScope.Everywhere
                val remotes = if (everywhere) fss.all().filter { it.isRemote } else emptyList()
                val base = if (idx != null) {
                    indexSearch(idx, r, under = -1, includeRoot = everywhere)
                } else {
                    mediaStoreSearch(r)
                }
                val source = if (idx != null) HitSource.Index else HitSource.MediaStore
                if (remotes.isEmpty()) {
                    send(SearchResult(base, source = source, elapsedMs = since(started)))
                } else {
                    send(SearchResult(base, running = true, source = source, elapsedMs = since(started), remotes = remotes.map { it.label }))
                    var all = base
                    for (fs in remotes) {
                        all = liveSearch(fs, FsLocation(fs.id, fs.rootPath), r, started, all, remotes.map { it.label })
                    }
                }
            }
        }
    }.flowOn(Dispatchers.Default)

    private fun since(t: Long) = System.currentTimeMillis() - t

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
        if (!SearchExclusions.isDevice(loc.fsId)) return null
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
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, where.joinToString(" AND "))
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

    // ---- live walk ----

    /** Walks [start] breadth-first, sending results as they are found. Returns everything found. */
    private suspend fun ProducerScope<SearchResult>.liveSearch(
        fs: FileSystem,
        start: FsLocation,
        r: SearchRequest,
        started: Long,
        earlier: List<SearchHit>,
        remotes: List<String> = emptyList(),
    ): List<SearchHit> {
        val q = r.query
        val hits = ArrayList(earlier)
        val queue = ArrayDeque<String>().apply { add(start.path) }
        var dirs = 0
        var lastEmit = System.currentTimeMillis()
        var truncated = false
        val local = fs.id == LocalFileSystem.ID
        val skip = r.excluded.filter { SearchExclusions.sameFiles(it.fsId, fs.id) }
        if (skip.any { SearchExclusions.covers(it, start) }) queue.clear() // still reports, so the search finishes
        val skipPaths = skip.mapTo(HashSet()) { SearchExclusions.clean(it.path) }
        fun ranked() = hits.sortedWith(compareBy<SearchHit> { it.score }.thenByDescending { it.item.lastModified })
        while (queue.isNotEmpty() && isActive) {
            coroutineContext.ensureActive()
            val dir = queue.removeFirst()
            val entries: List<FileItem> = if (local) localList(dir, start.fsId) else runCatching { fs.list(dir) }.getOrDefault(emptyList())
            for (item in entries) {
                if (!r.showHidden && item.isHidden) continue
                if (skipPaths.isNotEmpty() && SearchExclusions.clean(item.path) in skipPaths) continue
                if (item.isDirectory && !item.isSymlink && dir.trimEnd('/') + "/" + item.name !in SKIP) queue.addLast(item.path)
                val m = q.match(item.name, fuzzy = true, isDir = item.isDirectory) ?: continue
                if (r.type != null && !r.type.accepts(item.isDirectory) { item.kind }) continue
                if (hits.size < LIVE_CAP) hits += SearchHit(item, m.score, m.ranges) else truncated = true
            }
            dirs++
            val now = System.currentTimeMillis()
            if (now - lastEmit > 120) {
                lastEmit = now
                send(SearchResult(ranked().take(LIMIT), running = true, scannedDirs = dirs, source = HitSource.Live,
                    elapsedMs = now - started, truncated = truncated, remotes = remotes))
            }
        }
        val final = ranked()
        send(SearchResult(final.take(LIMIT), running = false, scannedDirs = dirs, source = HitSource.Live,
            elapsedMs = since(started), truncated = truncated || final.size > LIMIT, remotes = remotes))
        return final
    }

    /** Leaner than [LocalFileSystem.list]: no child counts. */
    private fun localList(dir: String, fsId: String): List<FileItem> {
        val names = File(dir).list() ?: return emptyList()
        val base = if (dir.endsWith('/')) dir else "$dir/"
        val out = ArrayList<FileItem>(names.size)
        for (n in names) {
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
        private val SKIP = setOf("/proc", "/sys", "/dev")
    }
}
