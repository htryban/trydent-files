package com.trydent.files.core.storage

import android.os.Bundle
import android.os.Build
import android.database.Cursor
import android.content.ContentResolver
import android.content.Context
import android.os.Environment
import android.system.ErrnoException
import android.system.Os
import android.provider.MediaStore
import androidx.compose.runtime.Immutable
import com.trydent.files.core.root.RootManager
import com.trydent.files.core.search.SearchExclusions
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileSystems
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import com.trydent.files.core.vfs.RootFileSystem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File

/** How far back Recents looks. */
const val RECENT_DAYS = 7

enum class Category {
    Downloads, Images, Videos, Audio, Documents, Apps,
    /** Screenshots folders on any volume (Pictures/Screenshots, DCIM/Screenshots). */
    Screenshots,
    /** The camera roll: photos and videos under DCIM, screenshots aside. */
    Camera,
    /** Log files on shared storage, and (with root) the system's log folders (LogFolders). */
    Logs,
    /** Files added or changed in the last [RECENT_DAYS] days, any kind. Off Home until the user adds it. */
    Recents;

    /** Shown as pictures (a grid, opened in the photo viewer) rather than as files. */
    val isGallery: Boolean get() = this == Images || this == Videos || this == Screenshots || this == Camera

    val emptyText: String
        get() = when (this) {
            Camera -> "No camera photos found"
            Logs -> "No logs found"
            Recents -> "Nothing added in the last week"
            else -> "No ${name.lowercase()} found"
        }

    /**
     * The folder behind the category, if it has one: where "Open folder" goes and where a search
     * from it looks. Screenshots: whichever folder exists on internal storage.
     */
    fun folder(): FsLocation? {
        fun pub(dir: String, sub: String? = null) =
            Environment.getExternalStoragePublicDirectory(dir).let { if (sub == null) it else File(it, sub) }
        val dir = when (this) {
            Downloads -> pub(Environment.DIRECTORY_DOWNLOADS)
            Camera -> pub(Environment.DIRECTORY_DCIM, "Camera")
            Screenshots -> listOf(
                pub(Environment.DIRECTORY_PICTURES, "Screenshots"),
                pub(Environment.DIRECTORY_DCIM, "Screenshots"),
            ).firstOrNull { it.isDirectory } ?: return null
            else -> return null
        }
        return FsLocation(LocalFileSystem.ID, dir.path)
    }
}

/**
 * A category the user made: some folders under a name and icon they chose. It opens as its folder
 * (or, with several, as the list of them), shown as it is on disk, or with [flat] as every file in
 * them, subfolders' too.
 */
@Immutable
@Serializable
data class CustomCategory(
    val id: String,
    val name: String,
    /** A key of the icon catalog (ui/category/CategoryLook.kt); an unknown key shows a folder. */
    val icon: String,
    val folders: List<FsLocation>,
    /** Opens as one list of every file inside, instead of as its folders. */
    val flat: Boolean = false,
)

/** Matching folders to the custom categories that keep them. */
object CategoryFolders {
    /**
     * The folder a category keeps for [location]. Shared storage opened as root counts as storage,
     * which MediaStore lists at once instead of a walk through the root process.
     */
    fun normalize(location: FsLocation, primaryPath: String): FsLocation {
        val path = location.path.trimEnd('/').ifEmpty { "/" }
        val shared = path == primaryPath || path.startsWith("$primaryPath/")
        return FsLocation(if (location.fsId == RootFileSystem.ID && shared) LocalFileSystem.ID else location.fsId, path)
    }

    /** The category that keeps [location] among its folders. */
    fun containing(custom: List<CustomCategory>, location: FsLocation, primaryPath: String): CustomCategory? {
        val f = normalize(location, primaryPath)
        return custom.firstOrNull { c -> c.folders.any { normalize(it, primaryPath) == f } }
    }

    /** The category that is just [location]: browsing that folder is browsing the category. */
    fun single(custom: List<CustomCategory>, location: FsLocation, primaryPath: String): CustomCategory? {
        val f = normalize(location, primaryPath)
        return custom.firstOrNull { c -> c.folders.singleOrNull()?.let { normalize(it, primaryPath) } == f }
    }
}

/** What a category lists. Equal sources list the same files. */
sealed interface CategorySource {
    /** Part of it is only reachable as root. */
    val needsRoot: Boolean

    data class Builtin(val category: Category) : CategorySource {
        /** Logs: the system's log folders are only reachable as root. */
        override val needsRoot: Boolean get() = category == Category.Logs
    }

    /** Some folders, as they are on disk; [flat]: every file inside them. */
    data class Folders(val folders: List<FsLocation>, val flat: Boolean = false) : CategorySource {
        /** Some folders are only reachable as root (outside shared storage). */
        override val needsRoot: Boolean get() = folders.any { it.fsId == RootFileSystem.ID }
    }
}

/** A tile among the Home categories: a built-in category or one the user made. */
@Immutable
sealed interface CategoryRef {
    /** How the Home order names it: the built-in's name, or "custom:<id>". */
    val key: String
    val title: String
    /** What the tile counts; null for a tile with nothing to list (a pair of panes). */
    val source: CategorySource?

    data class Builtin(val category: Category) : CategoryRef {
        override val key: String get() = category.name
        override val title: String get() = category.name
        override val source: CategorySource get() = CategorySource.Builtin(category)
    }

    data class Custom(val custom: CustomCategory) : CategoryRef {
        override val key: String get() = keyOf(custom.id)
        override val title: String get() = custom.name
        override val source: CategorySource get() = CategorySource.Folders(custom.folders, custom.flat)
    }

    /** A saved pair of panes. */
    data class Panes(val pair: PanePair) : CategoryRef {
        override val key: String get() = pairKey(pair.id)
        override val title: String get() = pair.name
        override val source: CategorySource? get() = null
    }

    companion object {
        fun keyOf(customId: String) = "custom:$customId"
        fun pairKey(pairId: String) = "pair:$pairId"
    }
}

object CategoryLayout {
    /** Home's categories until the user changes them, in this order. */
    val defaults = listOf(
        Category.Camera, Category.Screenshots, Category.Downloads, Category.Images,
        Category.Videos, Category.Audio, Category.Documents, Category.Apps, Category.Logs,
    )
    val defaultKeys = defaults.map { it.name }

    /** Built-in categories that exist but aren't on Home until added (the Add sheet lists them after the defaults). */
    val optional = listOf(Category.Recents)

    /** What Home shows, in order. [order] null: the default; keys of deleted categories are skipped. */
    fun shown(order: List<String>?, custom: List<CustomCategory>, pairs: List<PanePair> = emptyList()): List<CategoryRef> {
        val customs = custom.associateBy { CategoryRef.keyOf(it.id) }
        val paired = pairs.associateBy { CategoryRef.pairKey(it.id) }
        return (order ?: defaultKeys).distinct().mapNotNull { k ->
            customs[k]?.let(CategoryRef::Custom)
                ?: paired[k]?.let(CategoryRef::Panes)
                ?: Category.entries.firstOrNull { it.name == k }?.let(CategoryRef::Builtin)
        }
    }
}

/**
 * What a Home tile says. A built-in category, or a flat custom one: its files. Any other custom one:
 * what its folder holds at the top ([count]), or how many folders it has ([folders] over 1). In
 * [bytes], everything inside.
 */
data class CategoryStats(val count: Int, val bytes: Long, val needsRoot: Boolean = false, val folders: Int = 0)

/**
 * A file's size as the media index has it, or from the file when the index has none: a file that was
 * never scanned (an app that hides its files with .nomedia may skip that) is listed with a blank size.
 */
internal fun indexedSize(size: Long, path: String?): Long =
    if (size > 0 || path == null) size else File(path).length()

/**
 * Google-Files-style categories, from MediaStore (sees everything with "All files access").
 * For custom categories' sizes, root folders (outside shared storage, which MediaStore doesn't
 * index) are walked through the root file service instead.
 */
class CategoryRepository(
    private val context: Context,
    private val fileSystems: FileSystems,
    private val root: RootManager,
    /** What the user keeps out of search: the built-in categories leave it out too. */
    private val excluded: () -> List<FsLocation> = { emptyList() },
) {
    private val resolver: ContentResolver get() = context.contentResolver
    private val filesUri = MediaStore.Files.getContentUri("external")

    @Suppress("DEPRECATION")
    private val dataCol = MediaStore.MediaColumns.DATA

    private val docMimes = listOf(
        "application/pdf", "application/msword", "application/rtf", "text/plain", "text/csv",
        "application/epub+zip", "application/vnd.ms-excel", "application/vnd.ms-powerpoint",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "application/vnd.oasis.opendocument.text", "application/vnd.oasis.opendocument.spreadsheet",
        "application/vnd.oasis.opendocument.presentation",
    )

    private val mediaType = MediaStore.Files.FileColumns.MEDIA_TYPE
    private val image = "${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE}"
    private val video = "${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO}"

    /** Null: nothing to list (no folder on this device's storage). */
    private fun selection(source: CategorySource, showHidden: Boolean): Pair<String, Array<String>>? = when (source) {
        is CategorySource.Folders -> inFolders(source.folders, showHidden)
        is CategorySource.Builtin -> builtin(source.category, showHidden)?.let(::withoutExcluded)
    }?.let(::withoutTrash)

    /**
     * Android's own trashed rows are already left out, but what's inside a trashed folder isn't marked trashed
     * (and extension or mime matches would still find it): leave out anything with a `.trashed-` path segment.
     */
    private fun withoutTrash(sel: Pair<String, Array<String>>): Pair<String, Array<String>> =
        "(${sel.first}) AND $dataCol NOT LIKE ?" to (sel.second + "%/.trashed-%")

    private fun builtin(category: Category, showHidden: Boolean): Pair<String, Array<String>>? = when (category) {
        Category.Images -> "$mediaType=?" to arrayOf(image)
        // Paths, not RELATIVE_PATH: that column only exists from Android 10. LIKE ignores ASCII case.
        Category.Screenshots -> "$mediaType=? AND $dataCol LIKE ?" to arrayOf(image, "%/Screenshots/%")
        Category.Camera -> "$mediaType IN (?,?) AND $dataCol LIKE ? AND $dataCol NOT LIKE ?" to
            arrayOf(image, video, "%/DCIM/%", "%/DCIM/Screenshots/%")
        Category.Videos -> "$mediaType=?" to arrayOf(video)
        Category.Audio -> "$mediaType=?" to arrayOf("${MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO}")
        Category.Documents ->
            "${MediaStore.MediaColumns.MIME_TYPE} IN (${docMimes.joinToString { "?" }})" to docMimes.toTypedArray()
        Category.Apps -> "(${MediaStore.MediaColumns.MIME_TYPE}=? OR $dataCol LIKE ?)" to
            arrayOf("application/vnd.android.package-archive", "%.apk")
        Category.Downloads -> inFolders(listOfNotNull(Category.Downloads.folder()), showHidden)
        Category.Recents -> recents()
        // *.log and *.log.<n> (GLOB is case-sensitive, LIKE isn't); hidden names only when they show.
        Category.Logs -> "format!=? AND ($dataCol LIKE ? OR $dataCol GLOB ?)" +
            (if (showHidden) "" else " AND $dataCol NOT LIKE ?") to
            (arrayOf(FORMAT_FOLDER, "%.log", "*.log.[0-9]*") + if (showHidden) arrayOf<String>() else arrayOf("%/.%"))
    }

    /**
     * Files added in the last [RECENT_DAYS] days. Not folders, hidden names or other apps' private folders.
     * Plain columns only: MediaProvider's strict grammar rejected a CASE expression (the list came back empty),
     * and it already leaves out trashed and pending items unless asked for them.
     */
    private fun recents(): Pair<String, Array<String>> {
        val since = System.currentTimeMillis() / 1000 - RECENT_DAYS * 86_400L
        return ("format!=? AND ${MediaStore.MediaColumns.DATE_ADDED}>=? AND $dataCol NOT LIKE ? AND " +
            "$dataCol NOT LIKE ? AND $dataCol NOT LIKE ?") to
            arrayOf(FORMAT_FOLDER, since.toString(), "%/.%", "%/Android/data/%", "%/Android/obb/%")
    }

    /**
     * [sel] without the files and folders excluded from search. Only built-in categories: a custom
     * category's folders are the user's own pick, shown whole even when excluded.
     */
    private fun withoutExcluded(sel: Pair<String, Array<String>>): Pair<String, Array<String>> {
        val paths = excluded().filter { SearchExclusions.isDevice(it.fsId) }.map { SearchExclusions.clean(it.path) }.distinct()
        if (paths.isEmpty()) return sel
        val clauses = paths.joinToString(" AND ") { "($dataCol != ? AND $dataCol NOT LIKE ? ESCAPE '\\')" }
        val args = paths.flatMap { listOf(it, escapeLike(it.trimEnd('/')) + "/%") }
        return "(${sel.first}) AND $clauses" to (sel.second + args)
    }

    /**
     * Files anywhere inside [folders], as Browse would show them: MediaStore also lists the folders
     * themselves, and hidden files, which only count when the user shows hidden files.
     */
    private fun inFolders(folders: List<FsLocation>, showHidden: Boolean): Pair<String, Array<String>>? {
        val dirs = folders.filter { it.fsId == LocalFileSystem.ID }.map { it.path.trimEnd('/') }.filter { it.isNotEmpty() }.distinct()
        if (dirs.isEmpty()) return null
        val args = arrayListOf(FORMAT_FOLDER)
        val like = "$dataCol LIKE ? ESCAPE '\\'"
        val notLike = "$dataCol NOT LIKE ? ESCAPE '\\'"
        val within = dirs.joinToString(" OR ") { dir ->
            val d = escapeLike(dir)
            args += "$d/%"
            if (showHidden) like
            else {
                // A hidden name anywhere below the chosen folder (the folder itself may be a hidden one).
                args += "$d/.%"
                args += "$d/%/.%"
                "($like AND $notLike AND $notLike)"
            }
        }
        return "format!=? AND ($within)" to args.toTypedArray()
    }

    /** Paths already handed to the scanner this run, so a row it keeps anyway isn't rescanned on every load. */
    private val forgotten = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * Has the media index drop its rows for [paths], files that are gone: scanning a missing path removes it,
     * and with it the stale entry from Home's counts and from other apps' galleries.
     */
    private fun forget(paths: List<String>) {
        val fresh = paths.filter { forgotten.add(it) }
        if (fresh.isNotEmpty()) android.media.MediaScannerConnection.scanFile(context, fresh.toTypedArray(), null, null)
    }

    private fun escapeLike(s: String) = s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    /**
     * For folders, pending rows too: a file written by path stays pending until it's scanned, which
     * may be never (see [indexedSize]), and Browse shows it. Before Android 11 there's no such argument.
     */
    private fun query(source: CategorySource, projection: Array<String>, sel: String, args: Array<String>, sort: String? = null): Cursor? =
        if (source is CategorySource.Folders && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            resolver.query(
                filesUri, projection,
                Bundle().apply {
                    putString(ContentResolver.QUERY_ARG_SQL_SELECTION, sel)
                    putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
                    if (sort != null) putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, sort)
                    putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
                },
                null,
            )
        } else resolver.query(filesUri, projection, sel, args, sort)

    suspend fun stats(source: CategorySource, showHidden: Boolean): CategoryStats = withContext(Dispatchers.IO) {
        val media = selection(source, showHidden)?.let { (sel, args) ->
            runCatching {
                query(source, arrayOf(MediaStore.MediaColumns.SIZE, dataCol), sel, args)?.use { cur ->
                    var bytes = 0L
                    var count = 0
                    val gone = ArrayList<String>()
                    while (cur.moveToNext()) {
                        // Files deleted behind the media index's back don't count (see [items]).
                        val path = cur.getString(1)
                        if (path != null && !File(path).exists()) { gone += path; continue }
                        bytes += indexedSize(cur.getLong(0), path)
                        count++
                    }
                    forget(gone)
                    CategoryStats(count, bytes)
                }
            }.getOrNull()
        } ?: CategoryStats(0, 0)
        if (source is CategorySource.Builtin && source.category == Category.Logs) {
            val rootLogs = if (root.isGranted) rootLogs(showHidden) else emptyList()
            return@withContext CategoryStats(media.count + rootLogs.size, media.bytes + rootLogs.sumOf { it.size }, !root.isGranted)
        }
        val folders = (source as? CategorySource.Folders)?.folders ?: return@withContext media
        val needsRoot = source.needsRoot && !root.isGranted
        val walked = if (needsRoot) emptyList() else walk(walkedFolders(source), showHidden)
        if (source.flat) return@withContext CategoryStats(media.count + walked.size, media.bytes + walked.sumOf { it.size }, needsRoot)
        // What opening it shows: the folder's own items, or the folders themselves.
        val top = if (folders.size == 1) {
            if (needsRoot) 0
            else runCatching { fileSystems[folders[0]].list(folders[0].path).count { showHidden || !it.isHidden } }
                .getOrElse { if (it is CancellationException) throw it; 0 }
        } else folders.size
        CategoryStats(top, media.bytes + walked.sumOf { it.size }, needsRoot, folders.size)
    }

    /**
     * The category's files, newest first. For folders, every file inside them, however deep (a
     * flat category); root folders only once root is granted.
     */
    suspend fun items(source: CategorySource, showHidden: Boolean): List<FileItem> = withContext(Dispatchers.IO) {
        val out = ArrayList<FileItem>()
        selection(source, showHidden)?.let { (sel, args) ->
            val projection = arrayOf(
                dataCol, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.MIME_TYPE,
            )
            val gone = ArrayList<String>()
            query(source, projection, sel, args, "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")?.use { cur ->
                while (cur.moveToNext()) {
                    val path = cur.getString(0) ?: continue
                    // The media index keeps a file deleted behind its back (by a root tool, or a computer over
                    // USB) until its next scan: leave it out (a stat is ~0.1 ms) and have it forgotten.
                    val st = try { Os.lstat(path) } catch (_: ErrnoException) { gone += path; continue }
                    out += FileItem(
                        location = FsLocation(LocalFileSystem.ID, path),
                        isDirectory = false,
                        size = cur.getLong(1).takeIf { it > 0 } ?: st.st_size,
                        lastModified = (cur.getLong(2).takeIf { it > 0 } ?: st.st_mtime) * 1000L,
                        addedAt = st.st_ctime * 1000L,
                        mimeType = cur.getString(3),
                    )
                }
            }
            forget(gone)
            // Never-scanned files have no date in the index, so its order isn't theirs.
            if (source is CategorySource.Folders) out.sortByDescending { it.lastModified }
        }
        if (source is CategorySource.Builtin && source.category == Category.Logs) {
            if (!root.isGranted) return@withContext out
            return@withContext (out + rootLogs(showHidden)).sortedByDescending { it.lastModified }
        }
        val walked = walkedFolders(source)
        if (walked.isEmpty() || !root.isGranted) return@withContext out
        (out + walk(walked, showHidden)).sortedByDescending { it.lastModified }
    }

    /** The Logs category's files on the root file system: every file in the log folders that exist, and the single log files. */
    private suspend fun rootLogs(showHidden: Boolean): List<FileItem> {
        val fs = fileSystems.find(RootFileSystem.ID) ?: return emptyList()
        val folders = LogFolders.folders.map { FsLocation(RootFileSystem.ID, it.first) }
        val files = LogFolders.files.mapNotNull { p ->
            try { fs.stat(p).takeIf { !it.isDirectory } } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
        }
        return walk(folders, showHidden) + files
    }

    /** A custom category's folders that MediaStore can't list: those on the root file system. */
    private fun walkedFolders(source: CategorySource): List<FsLocation> =
        (source as? CategorySource.Folders)?.folders.orEmpty().filter { it.fsId == RootFileSystem.ID }.distinct()

    /**
     * Every file under [folders], however deep, as Browse would show them: hidden names below a
     * chosen folder only when hidden files show. Doesn't follow links to folders. Bounded in files
     * and time, for a folder like / that holds the whole device.
     */
    private suspend fun walk(folders: List<FsLocation>, showHidden: Boolean): List<FileItem> {
        val out = LinkedHashMap<FsLocation, FileItem>()
        val deadline = System.nanoTime() + WALK_BUDGET_NS
        for (top in folders) {
            val fs = fileSystems.find(top.fsId) ?: continue
            val stack = ArrayDeque<String>().apply { add(top.path) }
            while (stack.isNotEmpty()) {
                if (out.size >= MAX_WALKED || System.nanoTime() > deadline) return out.values.toList()
                currentCoroutineContext().ensureActive()
                val kids = try {
                    fs.list(stack.removeLast())
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    continue
                }
                for (k in kids) {
                    if (!showHidden && k.isHidden) continue
                    if (k.path == RootTrash.DIR) continue
                    when {
                        k.isDirectory -> if (!k.isSymlink) stack.add(k.path)
                        else -> out.putIfAbsent(k.location, k)
                    }
                }
            }
        }
        return out.values.toList()
    }

    private companion object {
        /** MediaStore's "format" of a folder row (MTP's association). */
        const val FORMAT_FOLDER = "12289"
        const val MAX_WALKED = 50_000
        const val WALK_BUDGET_NS = 20_000_000_000L
    }
}
