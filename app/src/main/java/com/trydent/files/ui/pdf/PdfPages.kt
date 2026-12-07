package com.trydent.files.ui.pdf

import android.graphics.Bitmap
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.tween
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.trydent.files.core.pdf.PageSize
import com.trydent.files.core.pdf.PdfDocument
import com.trydent.files.core.pdf.PdfMatch
import com.trydent.files.core.util.FileOpener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val MAX_ZOOM = 5f
private const val DOUBLE_TAP_ZOOM = 2.5f
/** Longest side, and bytes, of one rendered image. */
private const val MAX_SIDE = 4096
private const val MAX_BYTES = 32L * 1024 * 1024
/** The whole page is rendered up to this zoom; beyond it only what's on screen is, at full sharpness. */
private const val FULL_PAGE_ZOOM = 1.5f
private val PageGap = 8.dp

/**
 * Pinch zoom and pan over a vertical list: the list scrolls in its own, unzoomed coordinates and a
 * layer scales it from the top-left corner, so [zoom] and [tx] are all the zoom there is.
 */
@Stable
class PdfZoom(private val list: LazyListState, private val scope: CoroutineScope) {
    var zoom by mutableFloatStateOf(1f)
        private set
    /** Horizontal shift of the zoomed content, in pixels (0 or negative). */
    var tx by mutableFloatStateOf(0f)
        private set
    /** The zoom pages are rendered for: [zoom] once it stopped changing. */
    var renderZoom by mutableFloatStateOf(1f)
    var width by mutableIntStateOf(0)
    var height by mutableIntStateOf(0)
    private var fling: Job? = null

    fun stop() { fling?.cancel() }

    /** Scales by [ratio] around ([cx], [cy]) and moves by [pan], keeping the point under the fingers in place. */
    fun transform(cx: Float, cy: Float, ratio: Float, pan: Offset) {
        val old = zoom
        val new = (old * ratio).coerceIn(1f, MAX_ZOOM)
        tx = (cx - (cx - tx) * new / old + pan.x).coerceIn(width * (1 - new), 0f)
        zoom = new
        // Vertical: the list scrolls so that the same document point stays under y.
        list.dispatchRawDelta(cy / old - cy / new - pan.y / new)
    }

    /** Lets the list keep gliding after a drag ended with [velocity] (pixels per second, on screen). */
    fun fling(velocity: Float, decay: DecayAnimationSpec<Float>) {
        fling = scope.launch {
            var last = 0f
            AnimationState(0f, -velocity / zoom).animateDecay(decay) {
                val delta = value - last
                last = value
                if (abs(list.dispatchRawDelta(delta)) < abs(delta) / 2) cancelAnimation()
            }
        }
    }

    /** Zooms to [target] around ([cx], [cy]). */
    fun animateTo(target: Float, cx: Float, cy: Float) {
        fling?.cancel()
        fling = scope.launch {
            val from = zoom
            var current = from
            animate(0f, 1f, animationSpec = tween(250)) { t, _ ->
                val next = from * (target / from).pow(t)
                transform(cx, cy, next / current, Offset.Zero)
                current = next
            }
        }
    }

    /** Puts the document x (in unzoomed pixels) a third in from the left edge. */
    fun showX(x: Float) {
        tx = (-(x * zoom - width / 3f)).coerceIn(width * (1 - zoom), 0f)
    }
}

private val InvertColors = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            -1f, 0f, 0f, 0f, 255f,
            0f, -1f, 0f, 0f, 255f,
            0f, 0f, -1f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

/** One finger drags, two pinch; both move the page, and a drag ends in a fling. Taps are left to [detectTapGestures]. */
private fun Modifier.zoomGestures(z: PdfZoom, decay: DecayAnimationSpec<Float>) = pointerInput(z) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false)
        z.stop()
        val tracker = VelocityTracker()
        var dragged = Offset.Zero
        var panning = false
        var pinched = false
        do {
            val event = awaitPointerEvent()
            val down = event.changes.filter { it.pressed }
            if (down.size >= 2) {
                pinched = true
                val zoom = event.calculateZoom()
                val pan = event.calculatePan()
                val centroid = event.calculateCentroid()
                if (centroid.isSpecified && (zoom != 1f || pan != Offset.Zero)) {
                    z.transform(centroid.x, centroid.y, zoom, pan)
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }
            } else if (down.size == 1 && !pinched) {
                val c = down[0]
                if (!panning) {
                    dragged += c.positionChange()
                    if (dragged.getDistance() > viewConfiguration.touchSlop) panning = true
                }
                if (panning) {
                    val d = c.positionChange()
                    z.transform(0f, 0f, 1f, d)
                    tracker.addPosition(c.uptimeMillis, c.position)
                    c.consume()
                }
            }
        } while (event.changes.any { it.pressed })
        if (panning && !pinched) {
            val v = tracker.calculateVelocity()
            if (abs(v.y) > 200f) z.fling(v.y, decay)
        }
    }
}

private val Offset.isSpecified get() = x.isFinite() && y.isFinite()

/** The pages of [doc], one under the other, zoomable. */
@OptIn(FlowPreview::class)
@Composable
fun PdfPages(vm: PdfViewerViewModel, doc: PdfDocument, list: LazyListState, z: PdfZoom, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val decay = rememberSplineBasedDecay<Float>()
    val byPage = vm.matchesByPage
    val currentMatch = vm.currentMatch

    // Pages are rendered for the zoom the fingers settled on.
    LaunchedEffect(z) {
        snapshotFlow { z.zoom }.debounce(250).collect { z.renderZoom = ((it * 4).roundToInt() / 4f).coerceAtLeast(1f) }
    }
    // The page in the middle of the screen is the one we're "on".
    LaunchedEffect(list, z) {
        snapshotFlow {
            when {
                z.width == 0 -> null
                !list.canScrollBackward -> 0
                !list.canScrollForward -> doc.pageCount - 1
                else -> {
                    val mid = z.height / (2 * z.zoom)
                    list.layoutInfo.visibleItemsInfo.firstOrNull { mid >= it.offset && mid < it.offset + it.size + PageGap.value * density.density }?.index
                }
            }
        }.filterNotNull().collect { vm.currentPage = it }
    }

    suspend fun follow(page: Int, x: Float, y: Float) {
        val link = vm.linkAt(page, x, y) ?: return
        when {
            link.page in 0 until doc.pageCount -> list.animateScrollToItem(link.page)
            link.url != null -> FileOpener.openLink(context, link.url)
        }
    }

    Box(
        modifier
            .clipToBounds()
            .onSizeChanged { z.width = it.width; z.height = it.height }
            .pointerInput(z) {
                detectTapGestures(
                    onDoubleTap = { at -> z.animateTo(if (z.zoom > 1.05f) 1f else DOUBLE_TAP_ZOOM, at.x, at.y) },
                    onTap = { at ->
                        // Which page, and where on it (in points).
                        val x = (at.x - z.tx) / z.zoom
                        val y = at.y / z.zoom
                        val info = list.layoutInfo.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size } ?: return@detectTapGestures
                        val size = doc.sizes[info.index]
                        val f = size.width / z.width.toFloat()
                        scope.launch { follow(info.index, x * f, (y - info.offset) * f) }
                    },
                )
            }
            .zoomGestures(z, decay)
            .background(if (vm.night) Color(0xFF111111) else MaterialTheme.colorScheme.surfaceContainer),
    ) {
        if (z.width > 0) {
            // Zoomed in, only the top of the list is on screen: room below, so the last page can be scrolled up into view.
            val extra = with(density) { (z.height * (1 - 1 / z.renderZoom)).toDp() }
            LazyColumn(
                state = list,
                userScrollEnabled = false,
                contentPadding = PaddingValues(top = PageGap, bottom = PageGap + extra),
                verticalArrangement = Arrangement.spacedBy(PageGap),
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = z.zoom
                    scaleY = z.zoom
                    translationX = z.tx
                },
            ) {
                items(doc.pageCount, key = { it }) { i ->
                    PdfPage(vm, i, doc.sizes[i], z, list, byPage[i].orEmpty(), currentMatch)
                }
            }
        }
    }
}

/** Part of a page rendered sharper than the whole page can be: where it sits on the page, in pixels as shown at 1x. */
private class Tile(val bitmap: Bitmap, val x: Float, val y: Float, val width: Float, val height: Float)

private data class ViewPos(val offset: Int, val tx: Float, val zoom: Float)

@OptIn(FlowPreview::class)
@Composable
private fun PdfPage(
    vm: PdfViewerViewModel, index: Int, size: PageSize, z: PdfZoom, list: LazyListState,
    matches: List<IndexedValue<PdfMatch>>, current: Int,
) {
    val w = z.width
    val h = (w / size.aspect).roundToInt()
    // The most the whole page can be rendered at without a huge image.
    val capZoom = remember(w, h) {
        minOf(MAX_SIDE.toFloat() / maxOf(w, h), sqrt(MAX_BYTES / 4f / (w.toFloat() * h))).coerceAtLeast(1f)
    }
    val rz = z.renderZoom
    val fz = minOf(rz, FULL_PAGE_ZOOM, capZoom)
    val bw = (w * fz).roundToInt()
    val bh = (h * fz).roundToInt()

    var base by remember(index) { mutableStateOf(vm.cachedPage(index, bw, bh)) }
    var tile by remember(index) { mutableStateOf<Tile?>(null) }
    // Near the screen: pages the list composed ahead count too. Only the top of the list shows when zoomed in.
    val near by remember(index) {
        derivedStateOf {
            val info = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return@derivedStateOf true
            val shown = z.height / minOf(z.zoom, z.renderZoom)
            info.offset < shown + z.height / 2 && info.offset + info.size > -z.height / 2
        }
    }

    LaunchedEffect(index, bw, bh, near) {
        if (!near || w == 0) return@LaunchedEffect
        // Keeps showing the old image until the new one is ready.
        base = vm.cachedPage(index, bw, bh) ?: vm.pageBitmap(index, bw, bh) ?: base
    }

    LaunchedEffect(index, rz, fz, w, h) {
        if (rz <= fz * 1.01f || w == 0) { tile = null; return@LaunchedEffect }
        snapshotFlow {
            list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.let { ViewPos(it.offset, z.tx, z.zoom) }
        }.debounce(120).collectLatest { pos ->
            if (pos == null) { tile = null; return@collectLatest }
            // What's on screen, plus a margin so small moves don't show the blurry image.
            val zz = pos.zoom
            val vw = z.width / zz
            val vh = z.height / zz
            val x0 = (-pos.tx / zz - vw / 4).coerceIn(0f, w.toFloat())
            val x1 = (-pos.tx / zz + vw + vw / 4).coerceIn(0f, w.toFloat())
            val y0 = (-pos.offset - vh / 4).coerceIn(0f, h.toFloat())
            val y1 = (-pos.offset + vh + vh / 4).coerceIn(0f, h.toFloat())
            if (x1 - x0 < 1 || y1 - y0 < 1) { tile = null; return@collectLatest }
            val tw = ceil((x1 - x0) * rz).toInt().coerceAtMost(MAX_SIDE)
            val th = ceil((y1 - y0) * rz).toInt().coerceAtMost(MAX_SIDE)
            val toPoints = size.width / w.toFloat()
            val bitmap = vm.tileBitmap(index, x0 * toPoints, y0 * toPoints, tw, th, rz / toPoints) ?: return@collectLatest
            tile = Tile(bitmap, x0, y0, tw / rz, th / rz)
        }
    }

    val filter = if (vm.night) InvertColors else null
    Canvas(
        Modifier.fillMaxWidth().aspectRatio(size.aspect).background(if (vm.night) Color.Black else Color.White),
    ) {
        val pageW = this.size.width
        base?.let { b ->
            drawImage(
                b.asImageBitmap(), dstSize = IntSize(pageW.roundToInt(), this.size.height.roundToInt()),
                filterQuality = FilterQuality.Medium, colorFilter = filter,
            )
        }
        tile?.let { t ->
            // The tile's numbers are for a page [w] wide; this canvas may differ by a pixel.
            val s = pageW / w
            drawImage(
                t.bitmap.asImageBitmap(),
                dstOffset = IntOffset((t.x * s).roundToInt(), (t.y * s).roundToInt()),
                dstSize = IntSize((t.width * s).roundToInt(), (t.height * s).roundToInt()),
                filterQuality = FilterQuality.Medium, colorFilter = filter,
            )
        }
        if (matches.isNotEmpty()) {
            val k = pageW / size.width
            for ((i, m) in matches) {
                val color = if (i == current) Color(0xFFFF9800).copy(alpha = 0.55f) else Color(0xFFFFEB3B).copy(alpha = 0.45f)
                for (r in m.rects) {
                    drawRect(color, Offset(r.left * k, r.top * k), Size(r.width() * k, r.height() * k))
                }
            }
        }
    }
}
