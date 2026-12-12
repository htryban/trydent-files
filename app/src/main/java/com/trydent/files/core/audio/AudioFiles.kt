package com.trydent.files.core.audio

import android.net.Uri
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation

/** Which files the built-in audio player takes: what ExoPlayer plays without extra decoders. */
object AudioFiles {
    private val extensions = setOf(
        "mp3", "m4a", "m4b", "aac", "wav", "flac", "ogg", "oga", "opus", "amr", "awb", "mka",
    )

    fun playable(item: FileItem): Boolean = !item.isDirectory && item.extension in extensions
}

/**
 * Files the app can't read directly (root-only, network, cloud) are queued under their own scheme
 * and turned into a cached copy only when the player gets to them; see [PlaybackService].
 */
object LazyAudioUri {
    const val SCHEME = "trydent-audio"

    // The path part ends in the file name, so ExoPlayer can tell the format from the extension.
    fun of(location: FsLocation): Uri = Uri.Builder().scheme(SCHEME).authority("file")
        .appendPath(location.name)
        .appendQueryParameter("fs", location.fsId)
        .appendQueryParameter("path", location.path)
        .build()

    fun location(uri: Uri): FsLocation? {
        val fs = uri.getQueryParameter("fs") ?: return null
        val path = uri.getQueryParameter("path") ?: return null
        return FsLocation(fs, path)
    }
}
