package com.trydent.files.core.vfs

import android.webkit.MimeTypeMap
import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/** Where a file lives: which file system (by id) and an absolute, '/'-separated path inside it. */
@Immutable
@Serializable
data class FsLocation(val fsId: String, val path: String) {
    val name: String
        get() = if (path == "/") "/" else path.trimEnd('/').substringAfterLast('/')

    val parent: FsLocation?
        // Files opened from another app (see ContentFileSystem) have no folder to show.
        get() = if (path == "/" || path.isEmpty() || fsId == "content") null
        else copy(path = path.trimEnd('/').substringBeforeLast('/').ifEmpty { "/" })

    fun child(name: String) = copy(path = if (path.endsWith("/")) path + name else "$path/$name")

    /** This location and every ancestor up to the root, root first. */
    fun lineage(): List<FsLocation> = generateSequence(this) { it.parent }.toList().asReversed()

    override fun toString() = "$fsId:$path"
}

@Immutable
data class FileItem(
    val location: FsLocation,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long,
    /** When the file arrived where it is (POSIX ctime, ms); null where the file system has no such thing. */
    val addedAt: Long? = null,
    val isSymlink: Boolean = false,
    val linkTarget: String? = null,
    /** POSIX st_mode, when the file system exposes it. */
    val mode: Int? = null,
    val uid: Int? = null,
    val gid: Int? = null,
    /** Number of entries, for directories, when cheap to know. */
    val childCount: Int? = null,
    val mimeType: String? = null,
    /** What Coil loads for a thumbnail when there's no local file to read (cloud storage). */
    val preview: Any? = null,
    /**
     * Set for files that only exist as a format of their own (Google Docs, Sheets, Slides):
     * a copy taken out of the file system is converted to this type, e.g. "docx".
     */
    val exportExtension: String? = null,
) {
    val name: String get() = location.name
    /** The name a copy gets outside this file system: Google Docs gain their export extension. */
    val copyName: String get() = exportExtension?.let { "$name.$it" } ?: name
    val path: String get() = location.path
    val isHidden: Boolean get() = name.startsWith(".")
    val extension: String get() = if (isDirectory) "" else name.substringAfterLast('.', "").lowercase()
    val kind: FileKind get() = if (isDirectory) FileKind.Folder else FileKind.of(extension, mimeType)
    val resolvedMime: String
        get() = mimeType ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "*/*"
}

enum class FileKind {
    Folder, Image, Video, Audio, Pdf, Document, Spreadsheet, Presentation, Text, Code, Archive, Apk, Font, Ebook, Other;

    companion object {
        private val byExt = buildMap {
            listOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "svg", "avif", "dng", "raw", "tiff")
                .forEach { put(it, Image) }
            listOf("mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v", "ts", "wmv", "flv").forEach { put(it, Video) }
            listOf("mp3", "m4a", "aac", "flac", "ogg", "opus", "wav", "wma", "amr", "mid", "midi").forEach { put(it, Audio) }
            put("pdf", Pdf)
            listOf("doc", "docx", "odt", "rtf", "pages").forEach { put(it, Document) }
            listOf("xls", "xlsx", "ods", "csv", "tsv", "numbers").forEach { put(it, Spreadsheet) }
            listOf("ppt", "pptx", "odp", "key").forEach { put(it, Presentation) }
            listOf("txt", "md", "log", "ini", "conf", "cfg", "prop", "properties", "rc").forEach { put(it, Text) }
            listOf(
                "kt", "java", "c", "h", "cpp", "py", "js", "ts", "json", "xml", "html", "css", "sh", "yml", "yaml",
                "toml", "gradle", "kts", "rs", "go", "smali", "sql",
            ).forEach { put(it, Code) }
            listOf("zip", "7z", "rar", "tar", "gz", "tgz", "xz", "bz2", "zst", "lz4", "img").forEach { put(it, Archive) }
            listOf("apk", "apks", "xapk", "apkm").forEach { put(it, Apk) }
            listOf("ttf", "otf", "woff", "woff2").forEach { put(it, Font) }
            listOf("epub", "mobi", "azw3", "fb2").forEach { put(it, Ebook) }
        }

        fun of(ext: String, mime: String? = null): FileKind = byExt[ext] ?: when {
            mime == null -> Other
            mime == "application/pdf" -> Pdf
            mime.contains("wordprocessing") || mime == "application/msword" || mime.endsWith("opendocument.text") ||
                mime.endsWith("google-apps.document") -> Document
            mime.contains("spreadsheet") || mime == "application/vnd.ms-excel" -> Spreadsheet
            mime.contains("presentation") || mime == "application/vnd.ms-powerpoint" -> Presentation
            mime.endsWith("google-apps.drawing") -> Image
            mime.startsWith("image/") -> Image
            mime.startsWith("video/") -> Video
            mime.startsWith("audio/") -> Audio
            mime.startsWith("text/") -> Text
            else -> Other
        }
    }
}

/** Something a file system can do beyond the basics. */
enum class Capability { Posix, Chmod, Chown, SELinux, Thumbnails, LocalPaths }

open class FsException(message: String, cause: Throwable? = null) : Exception(message, cause)
