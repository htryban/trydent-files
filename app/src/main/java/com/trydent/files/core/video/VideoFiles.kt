package com.trydent.files.core.video

import android.net.Uri
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation

/** Which files the built-in video player takes: what ExoPlayer's extractors read (no avi or wmv). */
object VideoFiles {
    private val extensions = setOf("mp4", "m4v", "mkv", "webm", "mov", "3gp", "3g2", "m2ts", "mts", "mpg", "mpeg", "flv")
    private val mimes = setOf(
        "video/mp4", "video/x-m4v", "video/x-matroska", "video/webm", "video/quicktime", "video/3gpp", "video/3gpp2",
        "video/mp2t", "video/mpeg", "video/x-flv",
    )

    /** ".ts" is also TypeScript: it only counts as a video when the file system says so. */
    fun playable(item: FileItem): Boolean = !item.isDirectory && (
        item.extension in extensions || item.mimeType in mimes ||
            item.extension == "ts" && item.mimeType?.startsWith("video/") == true
        )
}

/** A subtitle file that sits next to a video. */
class SidecarSubtitle(val item: FileItem, val mime: String, val language: String?)

object SidecarSubtitles {
    private val mimeByExt = mapOf(
        "srt" to "application/x-subrip", "vtt" to "text/vtt", "ass" to "text/x-ssa", "ssa" to "text/x-ssa",
    )

    /** Files in [folder] named like [video] ("Film.mp4": "Film.srt", "Film.en.srt"). */
    fun find(video: FileItem, folder: List<FileItem>): List<SidecarSubtitle> {
        val base = video.name.substringBeforeLast('.')
        return folder.mapNotNull { f ->
            val mime = mimeByExt[f.extension]
            if (f.isDirectory || mime == null || f.size > 5_000_000) return@mapNotNull null
            val stem = f.name.substringBeforeLast('.')
            when {
                stem.equals(base, true) -> SidecarSubtitle(f, mime, null)
                stem.startsWith("$base.", true) && stem.length - base.length <= 9 ->
                    SidecarSubtitle(f, mime, stem.substring(base.length + 1).takeIf { it.isNotBlank() })
                else -> null
            }
        }.sortedBy { it.item.name }
    }
}

/**
 * Files the app can't read directly (root-only, network, cloud) are played under their own
 * scheme and streamed through [FsDataSource]. The path part ends in the file name, so ExoPlayer
 * can tell the format from the extension.
 */
object StreamUri {
    const val SCHEME = "trydent-video"

    fun of(location: FsLocation, size: Long): Uri = Uri.Builder().scheme(SCHEME).authority("file")
        .appendPath(location.name)
        .appendQueryParameter("fs", location.fsId)
        .appendQueryParameter("path", location.path)
        .appendQueryParameter("size", size.toString())
        .build()

    fun location(uri: Uri): FsLocation? {
        val fs = uri.getQueryParameter("fs") ?: return null
        val path = uri.getQueryParameter("path") ?: return null
        return FsLocation(fs, path)
    }

    /** The file's length, or -1 when unknown. */
    fun size(uri: Uri): Long = uri.getQueryParameter("size")?.toLongOrNull()?.takeIf { it > 0 } ?: -1L
}
