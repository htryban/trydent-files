package com.trydent.files.ui.pdf

import android.graphics.Bitmap
import android.os.Build
import android.util.LruCache
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.trydent.files.AppContainer
import com.trydent.files.core.pdf.PdfDocument
import com.trydent.files.core.pdf.PdfLink
import com.trydent.files.core.pdf.PdfMatch
import com.trydent.files.core.pdf.PdfPasswordException
import com.trydent.files.core.util.FileOpener
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

/** Search needs the text APIs that came with Android 15. */
val pdfSearchAvailable: Boolean get() = Build.VERSION.SDK_INT >= 35

/** Opens a PDF and keeps what the viewer needs between rotations: the document, the page, the page images. */
class PdfViewerViewModel(private val c: AppContainer, val location: FsLocation) : ViewModel() {
    sealed interface State {
        /** [progress] is 0..1 while a remote file is being fetched. */
        data class Loading(val progress: Float? = null) : State
        data class Failed(val message: String) : State
        /** Asks for a password ([wrong]: the last one didn't fit). */
        data class Password(val wrong: Boolean) : State
        /** Protected, and this Android can't open protected files. */
        data object Protected : State
        class Ready(val doc: PdfDocument) : State
    }

    /** Page images, the cache bounded to an eighth of the heap. Evicted bitmaps are left to the GC: one may still be on screen. */
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    var state by mutableStateOf<State>(State.Loading())
        private set
    var item by mutableStateOf<FileItem?>(null)
        private set
    /** The page at the middle of the screen, from 0. */
    var currentPage by mutableIntStateOf(0)
    var night by mutableStateOf(false)

    // Search
    var matches by mutableStateOf<List<PdfMatch>>(emptyList())
        private set
    var currentMatch by mutableIntStateOf(0)
    var searching by mutableStateOf(false)
        private set
    private var searchJob: Job? = null
    val matchesByPage by derivedStateOf { matches.withIndex().groupBy { it.value.page } }

    private var file: File? = null
    private val links = HashMap<Int, List<PdfLink>>()

    private val fs get() = c.fileSystems[location]
    private val doc: PdfDocument? get() = (state as? State.Ready)?.doc

    init { load() }

    fun load() {
        viewModelScope.launch {
            state = State.Loading()
            try {
                val fs = fs
                val item = fs.stat(location.path)
                this@PdfViewerViewModel.item = item
                val f = FileOpener.readableFile(c.context, fs, item) { done ->
                    if (item.size > 0) state = State.Loading((done.toFloat() / item.size).coerceIn(0f, 1f))
                }
                file = f
                open(null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state = State.Failed(e.message ?: "Couldn't read the file")
            }
        }
    }

    fun submitPassword(password: String) {
        viewModelScope.launch { open(password) }
    }

    private suspend fun open(password: String?) {
        val f = file ?: return
        state = try {
            State.Ready(PdfDocument.open(f, password))
        } catch (e: PdfPasswordException) {
            // Below Android 15 there's no way to give a password.
            if (Build.VERSION.SDK_INT >= 35) State.Password(wrong = e.wrong) else State.Protected
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            State.Failed(e.message?.takeIf { it.isNotBlank() } ?: "This doesn't look like a valid PDF")
        }
    }

    /** The page as an image of [width] x [height] pixels. */
    suspend fun pageBitmap(page: Int, width: Int, height: Int): Bitmap? {
        val d = doc ?: return null
        val key = "$page:$width:$height"
        cache.get(key)?.let { return it }
        val size = d.sizes[page]
        return d.render(page, width, height, width.toFloat() / size.width)?.also { cache.put(key, it) }
    }

    fun cachedPage(page: Int, width: Int, height: Int): Bitmap? = cache.get("$page:$width:$height")

    /** The part of [page] starting at ([x], [y]) points, [width] x [height] pixels, at [scale] pixels per point. Not cached. */
    suspend fun tileBitmap(page: Int, x: Float, y: Float, width: Int, height: Int, scale: Float): Bitmap? =
        doc?.render(page, width, height, scale, x, y)

    fun search(query: String) {
        searchJob?.cancel()
        matches = emptyList()
        currentMatch = 0
        val d = doc
        if (query.isBlank() || d == null || !pdfSearchAvailable) { searching = false; return }
        searching = true
        searchJob = viewModelScope.launch {
            try {
                d.search(query.trim()) { _, found -> if (matches.size < MAX_MATCHES) matches = matches + found }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            } finally {
                searching = false
            }
        }
    }

    fun clearSearch() {
        searchJob?.cancel()
        searching = false
        matches = emptyList()
        currentMatch = 0
    }

    fun nextMatch(step: Int) {
        if (matches.isNotEmpty()) currentMatch = (currentMatch + step).mod(matches.size)
    }

    suspend fun linkAt(page: Int, x: Float, y: Float): PdfLink? {
        val d = doc ?: return null
        val all = links.getOrPut(page) { runCatching { d.links(page) }.getOrDefault(emptyList()) }
        return all.firstOrNull { l -> l.rects.any { it.contains(x, y) } }
    }

    suspend fun pageText(page: Int): String = doc?.text(page).orEmpty()

    override fun onCleared() {
        doc?.close()
        cache.evictAll()
    }

    private companion object {
        const val MAX_MATCHES = 2000
    }
}
