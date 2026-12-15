package com.trydent.files.core.storage

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.provider.MediaStore
import java.io.File

/**
 * Finding files of a kind on shared storage, for the cleanup tools: MediaStore lists them fast,
 * and a bounded walk adds what it misses (hidden folders, files it hasn't indexed).
 */
object StorageWalk {
    /** Paths MediaStore knows that end in one of [suffixes] (".apk") or have one of [mimes]. */
    @Suppress("DEPRECATION")
    fun mediaStorePaths(context: Context, suffixes: List<String>, mimes: List<String> = emptyList()): Set<String> {
        val out = HashSet<String>()
        val volumes = if (Build.VERSION.SDK_INT >= 29) runCatching { MediaStore.getExternalVolumeNames(context) }.getOrNull() else null
        val data = MediaStore.MediaColumns.DATA
        val mime = MediaStore.MediaColumns.MIME_TYPE
        val sel = (suffixes.map { "$data LIKE ?" } + mimes.map { "$mime=?" }).joinToString(" OR ")
        val args = (suffixes.map { "%$it" } + mimes).toTypedArray()
        for (vol in volumes ?: setOf("external")) {
            runCatching {
                context.contentResolver.query(MediaStore.Files.getContentUri(vol), arrayOf(data), sel, args, null)?.use { cur ->
                    while (cur.moveToNext()) cur.getString(0)?.takeIf { !SystemTrash.inTrash(it) }?.let(out::add)
                }
            }
        }
        return out
    }

    /** Files in Android's trash (`.trashed-<expiry>-name`) or still being written (`.pending-…`). */
    fun isTrashed(name: String) = name.startsWith(".trashed-") || name.startsWith(".pending-")

    /**
     * Walks the storage volumes for files whose name passes [match], skipping app data and symlinks,
     * bounded in depth, entries visited and time.
     */
    fun walk(
        context: Context,
        match: (String) -> Boolean,
        budgetNs: Long = 15_000_000_000L,
        maxEntries: Int = 500_000,
        maxDepth: Int = 12,
    ): Set<String> {
        val roots = LinkedHashSet<File>()
        roots += Environment.getExternalStorageDirectory()
        if (Build.VERSION.SDK_INT >= 30) {
            context.getSystemService(StorageManager::class.java).storageVolumes.forEach { v -> v.directory?.let(roots::add) }
        }
        val out = HashSet<String>()
        val deadline = System.nanoTime() + budgetNs
        var visited = 0
        for (root in roots) {
            val skip = setOf("${root.path}/Android/data", "${root.path}/Android/obb")
            val stack = ArrayDeque<Pair<File, Int>>()
            stack.addLast(root to 0)
            while (stack.isNotEmpty()) {
                if (visited > maxEntries || System.nanoTime() > deadline) return out
                val (dir, depth) = stack.removeLast()
                val kids = dir.listFiles() ?: continue
                for (k in kids) {
                    visited++
                    if (k.isDirectory) {
                        // A trashed folder and everything in it is in Android's trash.
                        if (isTrashed(k.name)) continue
                        if (depth < maxDepth && k.path !in skip && !java.nio.file.Files.isSymbolicLink(k.toPath())) {
                            stack.addLast(k to depth + 1)
                        }
                    } else if (match(k.name) && !isTrashed(k.name)) {
                        out += k.path
                    }
                }
            }
        }
        return out
    }
}
