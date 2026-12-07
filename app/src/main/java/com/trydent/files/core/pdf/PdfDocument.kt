package com.trydent.files.core.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.pdf.LoadParams
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** A page's size in points (1/72 inch). */
data class PageSize(val width: Int, val height: Int) {
    val aspect: Float get() = width.toFloat() / height.coerceAtLeast(1)
}

/** One search hit: its page, and the rectangles it covers (a hit that wraps lines has several), in points. */
data class PdfMatch(val page: Int, val rects: List<RectF>)

/** A tappable area of a page, in points: it goes to another [page], or to a web [url]. */
data class PdfLink(val rects: List<RectF>, val page: Int = -1, val url: String? = null)

/** The file needs a password, or the one given was wrong. */
class PdfPasswordException(val wrong: Boolean) : Exception(if (wrong) "Wrong password" else "This PDF is password-protected")

/**
 * A PDF opened with the framework's [PdfRenderer]. The renderer isn't thread-safe and shows one
 * page at a time, so everything that touches it takes [lock] and runs off the main thread.
 */
class PdfDocument private constructor(
    private val pfd: ParcelFileDescriptor,
    private val renderer: PdfRenderer,
    val sizes: List<PageSize>,
) {
    private val lock = Mutex()
    @Volatile private var closed = false
    val pageCount: Int get() = sizes.size

    /**
     * Draws [page] into a new bitmap of [width] x [height]: at [scale] pixels per point, with the
     * page's point ([originX], [originY]) at the bitmap's top-left. Null if the document was closed meanwhile.
     */
    suspend fun render(page: Int, width: Int, height: Int, scale: Float, originX: Float = 0f, originY: Float = 0f): Bitmap? =
        withContext(Dispatchers.IO) {
            ensureActive()
            lock.withLock {
                if (closed) return@withLock null
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                // Pages are drawn on whatever is there: on older versions that must be white.
                bitmap.eraseColor(Color.WHITE)
                val m = Matrix().apply { setScale(scale, scale); postTranslate(-originX * scale, -originY * scale) }
                renderer.openPage(page).use { it.render(bitmap, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
                bitmap
            }
        }

    /** All hits for [query], page by page ([onPage] is called with each page's hits as they are found). Needs Android 15. */
    suspend fun search(query: String, onPage: (Int, List<PdfMatch>) -> Unit) = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < 35) return@withContext
        for (i in 0 until pageCount) {
            ensureActive()
            val found = lock.withLock {
                if (closed) return@withLock emptyList()
                renderer.openPage(i).use { p -> p.searchText(query).map { PdfMatch(i, it.bounds.toList()) } }
            }
            if (found.isNotEmpty()) onPage(i, found)
        }
    }

    /** The links on [page]. Needs Android 15. */
    suspend fun links(page: Int): List<PdfLink> = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < 35) return@withContext emptyList()
        lock.withLock {
            if (closed) return@withLock emptyList()
            renderer.openPage(page).use { p ->
                p.gotoLinks.map { PdfLink(it.bounds.toList(), page = it.destination.pageNumber) } +
                    p.linkContents.map { PdfLink(it.bounds.toList(), url = it.uri.toString()) }
            }
        }
    }

    /** The text of [page]. Needs Android 15. */
    suspend fun text(page: Int): String = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < 35) return@withContext ""
        lock.withLock {
            if (closed) return@withLock ""
            renderer.openPage(page).use { p -> p.textContents.joinToString("\n") { it.text } }
        }
    }

    /** Closes once whatever is rendering is done. */
    fun close() {
        closed = true
        CoroutineScope(Dispatchers.IO).launch {
            lock.withLock {
                runCatching { renderer.close() }
                runCatching { pfd.close() }
            }
        }
    }

    companion object {
        /**
         * Opens [file]. Throws [PdfPasswordException] when it's protected (and [password] is missing or wrong),
         * [java.io.IOException] when it can't be read as a PDF.
         */
        suspend fun open(file: File, password: String? = null): PdfDocument = withContext(Dispatchers.IO) {
            val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            var renderer: PdfRenderer? = null
            try {
                renderer = try {
                    if (password != null && Build.VERSION.SDK_INT >= 35) {
                        PdfRenderer(pfd, LoadParams.Builder().setPassword(password).build())
                    } else {
                        PdfRenderer(pfd)
                    }
                } catch (e: SecurityException) {
                    throw PdfPasswordException(wrong = password != null)
                }
                if (renderer.pageCount == 0) throw java.io.IOException("This PDF has no pages")
                val sizes = List(renderer.pageCount) { i ->
                    ensureActive()
                    renderer.openPage(i).use { PageSize(it.width.coerceAtLeast(1), it.height.coerceAtLeast(1)) }
                }
                PdfDocument(pfd, renderer, sizes)
            } catch (e: Throwable) {
                runCatching { renderer?.close() }
                runCatching { pfd.close() }
                throw e
            }
        }
    }
}
