package com.trydent.files.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.trydent.files.ui.components.segmentShape
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Home's sections and the order of what's in them. Every row has a key; the user's order is saved
 * per section, and a row that wasn't there when it was saved (a new connection, a root-only shortcut)
 * appears next to its usual neighbour rather than at the end.
 */
object HomeLayout {
    const val CATEGORIES = "categories"
    const val STORAGE = "storage"
    const val NETWORK = "network"
    const val TOOLS = "tools"

    val defaultSections = listOf(CATEGORIES, STORAGE, NETWORK, TOOLS)

    fun sections(saved: List<String>?): List<String> = arrange(defaultSections, saved.orEmpty())

    /**
     * The keys of [base] (in their usual order) arranged by [ordered]: those [ordered] names come in its
     * order, the rest each go right after the key that comes before them in [base] (first if none).
     * Keys of [ordered] that aren't in [base] are left out.
     */
    fun arrange(base: List<String>, ordered: List<String>): List<String> {
        val present = base.toSet()
        val out = ordered.filter { it in present }.distinct().toMutableList()
        var last: String? = null
        for (k in base) {
            if (k !in out) out.add(if (last == null) 0 else out.indexOf(last) + 1, k)
            last = k
        }
        return out
    }

    /**
     * What to save after the user moved rows to [shown]: that order, with rows saved before but not on
     * Home right now (root-only ones without root, a signed-out account) kept near where they were.
     */
    fun toSave(saved: List<String>?, shown: List<String>): List<String> {
        val old = saved.orEmpty()
        if (old.isEmpty()) return shown
        // arrange() puts each absent one after the row it followed before, and keeps [shown]'s order.
        return arrange((old + shown).distinct(), shown)
    }
}

/**
 * Dragging rows of one Home section up and down while editing. Rows can differ in height; [order]
 * changes as the dragged row passes the middle of a neighbour, and the row follows the finger at
 * [offset] from its place.
 */
@Stable
class RowReorderState internal constructor(
    private val order: SnapshotStateList<String>,
    private val scope: CoroutineScope,
) {
    var dragged by mutableStateOf<String?>(null)
        private set
    var offset by mutableFloatStateOf(0f)
        private set

    internal var onMoved: () -> Unit = {}
    internal var onDropped: () -> Unit = {}
    internal var column: LayoutCoordinates? = null
    var viewport: () -> Rect? = { null }
    var scrollable: ScrollableState? = null

    private var tops = IntArray(0)
    private var heights = IntArray(0)
    private var gap = 0
    private var settle: Job? = null
    private var scrolling: Job? = null

    internal fun measured(tops: IntArray, heights: IntArray, gap: Int) {
        this.tops = tops; this.heights = heights; this.gap = gap
    }

    fun start(key: String) {
        settle?.cancel()
        if (dragged != key) offset = 0f
        dragged = key
        scrolling?.cancel()
        scrolling = scope.launch { autoScroll() }
    }

    fun drag(dy: Float) {
        offset += dy
        follow()
    }

    fun end() {
        if (dragged == null || settle?.isActive == true) return
        scrolling?.cancel()
        onDropped()
        settle = scope.launch {
            Animatable(offset).animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow)) { offset = value }
            dragged = null
        }
    }

    private fun follow() {
        val key = dragged ?: return
        while (true) {
            val i = order.indexOf(key)
            if (i < 0 || i >= tops.size || tops.size != order.size) return
            val center = tops[i] + offset + heights[i] / 2f
            val target = when {
                i > 0 && center < tops[i - 1] + heights[i - 1] / 2f -> i - 1
                i < order.lastIndex && center > tops[i + 1] + heights[i + 1] / 2f -> i + 1
                else -> return
            }
            val oldTop = tops[i]
            order.add(target, order.removeAt(i))
            // Until the next layout: the places as they'll be, so the row stays under the finger.
            val h = heights.copyOf()
            h[target] = heights[i]; h[i] = heights[target]
            val t = IntArray(h.size)
            var y = tops.firstOrNull() ?: 0
            for (j in h.indices) { t[j] = y; y += h[j] + gap }
            heights = h; tops = t
            offset += oldTop - tops[target]
            onMoved()
        }
    }

    private suspend fun autoScroll() {
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val seconds = (now - last) / 1e9f
            last = now
            val key = dragged ?: return
            val list = scrollable ?: return
            val view = viewport() ?: continue
            val col = column?.takeIf { it.isAttached } ?: continue
            val i = order.indexOf(key).takeIf { it in tops.indices } ?: continue
            val h = heights[i].toFloat().coerceAtLeast(1f)
            val top = col.positionInWindow().y + tops[i] + offset
            val bottom = top + h
            val pull = when {
                top < view.top -> -((view.top - top) / (h / 2)).coerceAtMost(1f)
                bottom > view.bottom -> ((bottom - view.bottom) / (h / 2)).coerceAtMost(1f)
                else -> 0f
            }
            if (pull == 0f) continue
            val moved = list.scrollBy(pull * h * 5f * seconds)
            if (moved != 0f) {
                offset += moved
                follow()
            }
        }
    }
}

/**
 * The rows of one Home section as a segmented group (like GroupCard), in [keys]' order, that can be
 * rearranged: holding a row starts editing Home and picks it up; while editing, rows can be held
 * and dragged. [onOrder] gets the new order when a row is dropped.
 */
@Composable
fun ReorderableGroup(
    keys: List<String>,
    editing: Boolean,
    onStartEditing: () -> Unit,
    onOrder: (List<String>) -> Unit,
    viewport: () -> Rect?,
    scrollable: ScrollableState,
    modifier: Modifier = Modifier,
    row: @Composable (key: String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val order = remember { mutableStateListOf<String>().apply { addAll(keys) } }
    val dropped by rememberUpdatedState(onOrder)
    val state = remember(order) {
        RowReorderState(order, scope).apply {
            onMoved = { haptic.performHapticFeedback(HapticFeedbackType.SegmentTick) }
            onDropped = { dropped(order.toList()) }
        }
    }
    state.viewport = viewport
    state.scrollable = scrollable
    LaunchedEffect(keys) {
        if (state.dragged == null && order.toList() != keys) {
            order.clear()
            order.addAll(keys)
        }
    }
    val isEditing by rememberUpdatedState(editing)
    val startEditing by rememberUpdatedState(onStartEditing)
    val gap = with(LocalDensity.current) { 3.dp.roundToPx() }
    Layout(
        content = {
            order.forEachIndexed { i, k ->
                key(k) {
                    val dragging = state.dragged == k
                    val lift by animateDpAsState(if (dragging) 8.dp else 0.dp, label = "lift")
                    val scale by animateFloatAsState(if (dragging) 1.03f else 1f, label = "scale")
                    val shape = if (dragging) RoundedCornerShape(24.dp) else segmentShape(i, order.size)
                    androidx.compose.foundation.layout.Box(
                        (if (dragging) Modifier.zIndex(1f).graphicsLayer { translationY = state.offset } else Modifier.animatePlacement())
                            .graphicsLayer {
                                scaleX = scale; scaleY = scale
                                shadowElevation = lift.toPx()
                                this.shape = shape
                                clip = true
                            }
                            .clip(shape)
                            .pointerInput(k) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        if (!isEditing) startEditing()
                                        state.start(k)
                                    },
                                    onDragEnd = state::end,
                                    onDragCancel = state::end,
                                ) { change, amount ->
                                    change.consume()
                                    state.drag(amount.y)
                                }
                            },
                    ) {
                        androidx.compose.runtime.CompositionLocalProvider(
                            com.trydent.files.ui.components.LocalRowClicksEnabled provides !editing,
                        ) { row(k) }
                    }
                }
            }
        },
        modifier = modifier.onGloballyPositioned { state.column = it },
    ) { measurables, constraints ->
        val w = constraints.maxWidth
        val placeables = measurables.map { it.measure(Constraints(minWidth = w, maxWidth = w)) }
        val tops = IntArray(placeables.size)
        var y = 0
        placeables.forEachIndexed { i, p -> tops[i] = y; y += p.height + gap }
        state.measured(tops, IntArray(placeables.size) { placeables[it].height }, gap)
        layout(w, (y - gap).coerceAtLeast(0)) {
            placeables.forEachIndexed { i, p -> p.place(0, tops[i]) }
        }
    }
}

/**
 * Dragging whole sections of Home's list while editing. Sections are items of [list] keyed
 * "sec:<key>"; [order] holds every section key (shown or not) and changes as the dragged one passes
 * the middle of a neighbour.
 */
@Stable
class SectionDragState internal constructor(
    private val list: LazyListState,
    private val order: SnapshotStateList<String>,
    private val scope: CoroutineScope,
) {
    var dragged by mutableStateOf<String?>(null)
        private set
    private var delta by mutableFloatStateOf(0f)
    private var startTop = 0
    private var touch = 0f
    private var movedAt = -1
    private var scrolling: Job? = null
    private var settle: Job? = null
    internal var onMoved: () -> Unit = {}
    internal var onDropped: () -> Unit = {}
    /** Height of the band at the top and bottom of the list where a dragged section scrolls it. */
    internal var edge = 0f

    private fun item(key: String?): LazyListItemInfo? =
        key?.let { k -> list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == itemKey(k) } }

    /** How far the dragged section is drawn from where the list places it. */
    val offset: Float get() = item(dragged)?.let { startTop + delta - it.offset } ?: 0f

    fun start(key: String, touchY: Float) {
        settle?.cancel()
        val it = item(key) ?: return
        startTop = it.offset
        delta = 0f
        touch = touchY
        movedAt = -1
        dragged = key
        scrolling?.cancel()
        scrolling = scope.launch { autoScroll() }
    }

    fun drag(dy: Float) {
        delta += dy
        follow()
    }

    fun end() {
        if (dragged == null || settle?.isActive == true) return
        scrolling?.cancel()
        onDropped()
        settle = scope.launch {
            val from = offset
            Animatable(from).animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow)) {
                // Expressed through delta so [offset] eases back to the section's place.
                val it = item(dragged)
                if (it != null) delta = it.offset - startTop + value
            }
            dragged = null
        }
    }

    private fun follow() {
        val d = item(dragged) ?: return
        // The list hasn't placed the last move yet.
        if (d.index == movedAt) return
        movedAt = -1
        val top = startTop + delta
        val mid = top + d.size / 2f
        val items = list.layoutInfo.visibleItemsInfo
        val prev = items.firstOrNull { it.index == d.index - 1 }?.takeIf { isSection(it) }
        val next = items.firstOrNull { it.index == d.index + 1 }?.takeIf { isSection(it) }
        val target = when {
            prev != null && mid < prev.offset + prev.size / 2f -> prev
            next != null && mid > next.offset + next.size / 2f -> next
            else -> return
        }
        val from = order.indexOf(dragged)
        val to = order.indexOf(sectionKey(target))
        if (from < 0 || to < 0) return
        // Keep the dragged section placed where it's drawn (under the finger): the list scrolls by the
        // move instead. Otherwise passing a tall section (Categories) would place it a screen away,
        // off the list, which disposes it and ends the gesture.
        list.requestScrollToItem(target.index, (-top).toInt())
        order.add(to, order.removeAt(from))
        movedAt = d.index
        onMoved()
    }

    private suspend fun autoScroll() {
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val seconds = (now - last) / 1e9f
            last = now
            if (dragged == null) return
            val info = list.layoutInfo
            val finger = startTop + delta + touch
            val end = info.viewportEndOffset.toFloat()
            val pull = when {
                finger < edge -> -((edge - finger) / edge).coerceIn(0f, 1f)
                finger > end - edge -> ((finger - (end - edge)) / edge).coerceIn(0f, 1f)
                else -> 0f
            }
            if (pull == 0f) continue
            if (list.scrollBy(pull * edge * 8f * seconds) != 0f) follow()
        }
    }

    companion object {
        fun itemKey(section: String) = "sec:$section"
        private fun isSection(i: LazyListItemInfo) = (i.key as? String)?.startsWith("sec:") == true
        private fun sectionKey(i: LazyListItemInfo) = (i.key as String).removePrefix("sec:")
    }
}

@Composable
fun rememberSectionDragState(list: LazyListState, order: SnapshotStateList<String>, onDropped: () -> Unit): SectionDragState {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val dropped by rememberUpdatedState(onDropped)
    val edge = with(LocalDensity.current) { 72.dp.toPx() }
    return remember(list, order) {
        SectionDragState(list, order, scope).apply {
            onMoved = { haptic.performHapticFeedback(HapticFeedbackType.SegmentTick) }
            this.onDropped = { dropped() }
        }
    }.also { it.edge = edge }
}

/** Hold a section's header to pick the section up (starting Home's edit mode first if needed). */
fun Modifier.sectionDragHandle(
    key: String,
    state: SectionDragState,
    editing: () -> Boolean,
    onStartEditing: () -> Unit,
    onLongPress: () -> Unit,
): Modifier = pointerInput(key) {
    detectDragGesturesAfterLongPress(
        onDragStart = { at ->
            onLongPress()
            if (!editing()) onStartEditing()
            state.start(key, at.y)
        },
        onDragEnd = state::end,
        onDragCancel = state::end,
    ) { change, amount ->
        change.consume()
        state.drag(amount.y)
    }
}
