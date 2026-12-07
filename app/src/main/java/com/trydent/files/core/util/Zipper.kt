package com.trydent.files.core.util

import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileSystems
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Packs files and folders from any file system into a zip (sharing a folder, Compress). */
object Zipper {
    /** Already compressed: stored as they are, which is much faster and hardly any bigger. */
    private val packed = setOf(
        "jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "avif", "mp4", "mkv", "webm", "mov", "m4v", "3gp",
        "mp3", "m4a", "aac", "ogg", "opus", "flac", "zip", "7z", "rar", "gz", "tgz", "xz", "bz2", "zst", "lz4",
        "apk", "apks", "xapk", "apkm", "jar", "aab", "docx", "xlsx", "pptx", "odt", "ods", "odp", "epub", "woff2",
    )

    /** Bytes in [items], folders included (what the progress counts up to). */
    suspend fun measure(fss: FileSystems, items: List<FileItem>): Long {
        var total = 0L
        suspend fun walk(item: FileItem) {
            currentCoroutineContext().ensureActive()
            if (item.isDirectory) {
                if (!item.isSymlink) fss[item.location].list(item.path).forEach { walk(it) }
            } else total += item.size
        }
        items.forEach { walk(it) }
        return total
    }

    /**
     * Writes [items] into a zip on [out]: each folder with everything in it under its own name.
     * [progress] gets the bytes read so far. Symlinked folders are skipped (they can loop).
     */
    suspend fun zip(fss: FileSystems, items: List<FileItem>, out: OutputStream, progress: (Long) -> Unit = {}) {
        val ctx = currentCoroutineContext()
        var done = 0L
        val buf = ByteArray(256 * 1024)
        val names = HashSet<String>()
        ZipOutputStream(out.buffered(256 * 1024)).use { zip ->
            suspend fun add(item: FileItem, name: String) {
                ctx.ensureActive()
                val fs = fss[item.location]
                if (item.isDirectory) {
                    if (item.isSymlink) return
                    val children = fs.list(item.path)
                    if (children.isEmpty() && names.add("$name/")) {
                        zip.putNextEntry(ZipEntry("$name/").apply { if (item.lastModified > 0) time = item.lastModified })
                        zip.closeEntry()
                    }
                    children.forEach { add(it, "$name/${it.name}") }
                    return
                }
                // Two items with one name (from different folders): keep both.
                var unique = name
                var i = 1
                while (!names.add(unique)) unique = name.substringBeforeLast('.', name) + " (${i++})" +
                    (if ('.' in name.substringAfterLast('/')) "." + name.substringAfterLast('.') else "")
                zip.setLevel(if (item.extension in packed) Deflater.NO_COMPRESSION else Deflater.DEFAULT_COMPRESSION)
                zip.putNextEntry(ZipEntry(unique).apply { if (item.lastModified > 0) time = item.lastModified })
                fs.openInput(item.path).use { input ->
                    while (true) {
                        ctx.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        zip.write(buf, 0, n)
                        done += n
                        progress(done)
                    }
                }
                zip.closeEntry()
            }
            // Items from different folders can share a name; the later ones get "name (1)".
            val top = HashSet<String>()
            items.forEach { item ->
                var name = item.copyName
                var i = 1
                val dot = name.lastIndexOf('.').takeIf { it > 0 && !item.isDirectory } ?: name.length
                val base = name.substring(0, dot); val ext = name.substring(dot)
                while (!top.add(name)) name = "$base (${i++})$ext"
                add(item, name)
            }
        }
    }
}
