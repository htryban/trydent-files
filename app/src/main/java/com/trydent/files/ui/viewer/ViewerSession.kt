package com.trydent.files.ui.viewer

import android.os.Build
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.trydent.files.core.vfs.FileItem

/** Which pictures the built-in viewer can show (what Android itself decodes). */
object Pictures {
    private val extensions = buildSet {
        addAll(listOf("jpg", "jpeg", "jpe", "jfif", "png", "gif", "webp", "bmp", "heic", "heif"))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add("avif")
    }
    private val mimes = buildSet {
        addAll(listOf("image/jpeg", "image/png", "image/gif", "image/webp", "image/bmp", "image/x-ms-bmp", "image/heic", "image/heif"))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add("image/avif")
    }

    fun viewable(item: FileItem): Boolean =
        !item.isDirectory && (item.extension in extensions || item.mimeType in mimes)
}

/** The pictures the viewer swipes through, in the order of the screen it was opened from. */
@Stable
class ViewerSession(items: List<FileItem>, val start: Int) {
    /** Deleting a picture takes it out of the list. */
    val items = mutableStateListOf<FileItem>().apply { addAll(items) }
}

/** Opens and closes the photo viewer, which shows above everything else. */
class PhotoViewerController {
    var session by mutableStateOf<ViewerSession?>(null)
        private set

    /** Shows [item], with the other pictures among [siblings] a swipe away. */
    fun open(siblings: List<FileItem>, item: FileItem) {
        val pictures = siblings.filter(Pictures::viewable)
        val start = pictures.indexOfFirst { it.location == item.location }
        session = if (start >= 0) ViewerSession(pictures, start) else ViewerSession(listOf(item), 0)
    }

    fun close() { session = null }
}
