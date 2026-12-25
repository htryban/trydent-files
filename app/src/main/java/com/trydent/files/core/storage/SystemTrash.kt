package com.trydent.files.core.storage

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

/** One item in Android's trash. [path] is where it goes back to; [trashedPath] is where it sits now. */
data class TrashedItem(
    val id: Long,
    val name: String,
    val path: String,
    val trashedPath: String,
    val size: Long,
    val mime: String?,
    /** When Android deletes it for good (millis). */
    val expiresAt: Long,
    val isDirectory: Boolean = false,
    /** Which trash holds it. */
    val source: TrashSource = TrashSource.Android,
    /** For [TrashSource.Root]: the entry folder's name under /data/trydent-trash. */
    val entry: String = "",
) {
    val uri: Uri get() = ContentUris.withAppendedId(FILES, id)
    /** Unique across both trashes (MediaStore ids and root entry names could clash), for selection and list keys. */
    val key: String get() = if (source == TrashSource.Root) "r:$entry" else "a:$id"
}

/** Android's MediaStore trash, or the one kept in /data/trydent-trash for files only root can reach ([RootTrash]). */
enum class TrashSource { Android, Root }

private val FILES: Uri = MediaStore.Files.getContentUri("external")

/**
 * Android's own trash (Android 11+), the one Google Files, Photos and the gallery use: a trashed file stays in its
 * folder renamed `.trashed-<expiry>-<name>`, MediaStore marks it IS_TRASHED and deletes it once it expires (30 days).
 * Only what MediaStore knows about can go there: shared storage, not Android/data or obb.
 *
 * Folders work too (the folder's row is trashed and renamed; what's inside gets media type "none", so galleries skip
 * it), but deleting a folder's row leaves the directory on disk, and so does Android's own expiry. So a folder deleted
 * here is removed by hand, and folders this app trashed are remembered and swept once they expire ([sweep]).
 */
class SystemTrash(private val context: Context) {
    private val resolver get() = context.contentResolver

    private val _changes = MutableStateFlow(0)
    /** Bumped whenever something goes into or out of the trash. */
    val changes: StateFlow<Int> = _changes

    /** True if [path] (a file on this device) can go to Android's trash. */
    fun canTrash(path: String): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 30) return false
        val primary = Environment.getExternalStorageDirectory().path
        val p = canonical(path)
        if (!p.startsWith("$primary/") && !p.startsWith("/storage/")) return false
        val rel = p.removePrefix("/storage/emulated/0/")
        if (rel.startsWith("Android/data/") || rel.startsWith("Android/obb/")) return false
        val name = p.substringAfterLast('/')
        return !name.startsWith(".trashed-") && !name.startsWith(".pending-")
    }

    /** Moves [path] to the trash. Throws when it can't (the caller then asks before deleting for good). */
    suspend fun trash(path: String) = withContext(Dispatchers.IO) {
        val p = canonical(path)
        val id = idFor(p) ?: throw TrashException("Android doesn't know “${File(path).name}” yet")
        val dir = File(p).isDirectory
        setTrashed(ContentUris.withAppendedId(FILES, id), true)
        if (dir) remember(p)
        _changes.value++
    }

    suspend fun restore(items: List<TrashedItem>) = withContext(Dispatchers.IO) {
        try {
            items.forEach { item ->
                if (File(item.path).exists()) throw TrashException("“${item.name}” already exists in its folder")
                setTrashed(item.uri, false)
            }
        } finally { _changes.value++ }
    }

    suspend fun deleteForever(items: List<TrashedItem>) = withContext(Dispatchers.IO) {
        try {
            items.forEach { item ->
                runCatching { resolver.delete(item.uri, null, null) }
                val f = File(item.trashedPath)
                if (f.exists()) com.trydent.files.core.vfs.Posix.deleteTree(item.trashedPath)
                if (f.exists()) throw TrashException("Couldn't delete “${item.name}”")
            }
        } finally { _changes.value++ }
    }

    /** Everything in the trash, soonest to expire first. */
    suspend fun list(): List<TrashedItem> = withContext(Dispatchers.IO) {
        if (android.os.Build.VERSION.SDK_INT < 30) return@withContext emptyList()
        val args = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
            putString(android.content.ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${MediaStore.MediaColumns.DATE_EXPIRES} ASC")
        }
        val cols = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.DATE_EXPIRES,
        )
        val out = ArrayList<TrashedItem>()
        resolver.query(FILES, cols, args, null)?.use { c ->
            while (c.moveToNext()) {
                val data = c.getString(1) ?: continue
                val file = File(data)
                val name = originalName(file.name)
                out += TrashedItem(
                    id = c.getLong(0), name = name,
                    path = File(file.parentFile, name).path, trashedPath = data,
                    size = c.getLong(2), mime = c.getString(3),
                    expiresAt = c.getLong(4) * 1000,
                    isDirectory = file.isDirectory,
                )
            }
        }
        out
    }

    private val folderStats = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Int>>()

    /** Bytes and file count of [item]: MediaStore has no size for a trashed folder, so it's walked once and remembered. */
    suspend fun stats(item: TrashedItem): Pair<Long, Int> {
        if (!item.isDirectory) return item.size to 1
        folderStats[item.trashedPath]?.let { return it }
        return withContext(Dispatchers.IO) {
            var bytes = 0L; var files = 0
            fun walk(d: File) {
                for (f in d.listFiles().orEmpty()) {
                    if (java.nio.file.Files.isSymbolicLink(f.toPath())) continue
                    if (f.isDirectory) walk(f) else { files++; bytes += f.length() }
                }
            }
            walk(File(item.trashedPath))
            (bytes to files).also { folderStats[item.trashedPath] = it }
        }
    }

    /** How many items are in the trash and how much space they take, for the Home row. */
    suspend fun summary(): Pair<Int, Long> {
        val all = list()
        return all.size to all.sumOf { stats(it).first }
    }

    /**
     * Deletes folders this app trashed whose time is up: Android drops their rows but leaves them on disk.
     * Cheap (only the remembered folders are looked at); run at start and when the trash is opened.
     */
    suspend fun sweep() = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val dirs = prefs.getStringSet(KEY_DIRS, emptySet()).orEmpty()
        if (dirs.isEmpty()) return@withContext
        val now = System.currentTimeMillis() / 1000
        val keep = dirs.filter { p ->
            val f = File(p)
            if (!f.exists()) return@filter false
            val expiry = EXPIRY.find(f.name)?.groupValues?.get(1)?.toLongOrNull() ?: return@filter false
            if (expiry > now) return@filter true
            if (query(p) != null) return@filter true // still in MediaStore: Android hasn't expired it yet
            Log.i(TAG, "sweeping expired trashed folder $p")
            runCatching { com.trydent.files.core.vfs.Posix.deleteTree(p) }
            f.exists()
        }.toSet()
        if (keep != dirs) prefs.edit().putStringSet(KEY_DIRS, keep).apply()
    }

    /** Remembers a folder just trashed at [original], under the name Android gave it. */
    private fun remember(original: String) {
        val parent = File(original).parentFile ?: return
        val name = File(original).name
        val now = parent.listFiles()?.filter { it.isDirectory && originalName(it.name) == name && it.name != name }
            ?.maxByOrNull { EXPIRY.find(it.name)?.groupValues?.get(1)?.toLongOrNull() ?: 0 } ?: return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val dirs = prefs.getStringSet(KEY_DIRS, emptySet()).orEmpty() + now.path
        prefs.edit().putStringSet(KEY_DIRS, dirs).apply()
    }

    private fun setTrashed(uri: Uri, trashed: Boolean) {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.IS_TRASHED, if (trashed) 1 else 0)
            // A file an app wrote by its path stays "pending" until Android scans it, and pending wins over trashed:
            // it would be hidden as .pending-..., missing from the trash, and gone in a week.
            if (trashed) put(MediaStore.MediaColumns.IS_PENDING, 0)
        }
        val n = resolver.update(uri, values, null, null)
        Log.i(TAG, "set trashed=$trashed on $uri: $n row(s)")
        if (n == 0) throw TrashException(if (trashed) "Couldn't move it to the trash" else "Couldn't restore it")
    }

    /** MediaStore's id for [path], scanning it in first if MediaStore hasn't seen it. */
    private suspend fun idFor(path: String): Long? = query(path) ?: run {
        scan(path)
        query(path)
    }

    private fun query(path: String): Long? {
        val args = Bundle().apply {
            putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns.DATA} = ?")
            putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(path))
        }
        return resolver.query(FILES, arrayOf(MediaStore.MediaColumns._ID), args, null)?.use { c ->
            if (c.moveToFirst()) c.getLong(0) else null
        }
    }

    private suspend fun scan(path: String) = suspendCancellableCoroutine { cont ->
        MediaScannerConnection.scanFile(context, arrayOf(path), null) { _, _ -> if (cont.isActive) cont.resume(Unit) }
    }

    /** /sdcard/... -> /storage/emulated/0/..., which is how MediaStore stores paths. */
    fun canonical(path: String): String {
        val primary = Environment.getExternalStorageDirectory().path
        return when {
            path == "/sdcard" || path.startsWith("/sdcard/") -> primary + path.removePrefix("/sdcard")
            path.startsWith("/storage/self/primary") -> primary + path.removePrefix("/storage/self/primary")
            path.startsWith("/data/media/0") -> primary + path.removePrefix("/data/media/0")
            else -> path
        }
    }

    companion object {
        private const val TAG = "SystemTrash"
        private const val PREFS = "system_trash"
        private const val KEY_DIRS = "trashed_dirs"
        private val TRASHED = Regex("^\\.trashed-\\d+-")
        private val EXPIRY = Regex("^\\.trashed-(\\d+)-")

        /** True if [path] is in Android's trash or inside a trashed folder. */
        fun inTrash(path: String) = path.contains("/.trashed-") || path.startsWith(".trashed-")

        /** `.trashed-1798353385-IMG_1.jpg` -> `IMG_1.jpg`. */
        fun originalName(name: String) = name.replaceFirst(TRASHED, "")
    }
}

class TrashException(message: String) : Exception(message)
