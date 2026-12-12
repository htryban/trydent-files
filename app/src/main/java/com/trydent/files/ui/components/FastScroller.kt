package com.trydent.files.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * What the fast scroller reads from a lazy list or grid, and moves. Positions are in rows: a
 * list's items, or a grid's rows of items.
 */
@Stable
interface FastScrollTarget {
    val rows: Float
    /** The top of the screen: the first row showing, plus how much of it is scrolled off. */
    val position: Float
    /** How many rows fit on screen. */
    val visibleRows: Float
    val canScrollBackward: Boolean
    val canScrollForward: Boolean
    val isScrollInProgress: Boolean
    /** The item at the top of the screen. */
    val firstIndex: Int
    suspend fun scrollToRow(row: Float)
}

private class ListTarget(private val s: LazyListState) : FastScrollTarget {
    private val rowSize: Float
        get() {
            val v = s.layoutInfo.visibleItemsInfo
            return if (v.isEmpty()) 1f else (v.sumOf { it.size }.toFloat() / v.size + s.layoutInfo.mainAxisItemSpacing).coerceAtLeast(1f)
        }
    override val rows: Float get() = s.layoutInfo.totalItemsCount.toFloat()
    override val position: Float get() = s.firstVisibleItemIndex + s.firstVisibleItemScrollOffset / rowSize
    override val visibleRows: Float
        get() = s.layoutInfo.let { it.viewportSize.height - it.beforeContentPadding - it.afterContentPadding } / rowSize
    override val canScrollBackward: Boolean get() = s.canScrollBackward
    override val canScrollForward: Boolean get() = s.canScrollForward
    override val isScrollInProgress: Boolean get() = s.isScrollInProgress
    override val firstIndex: Int get() = s.firstVisibleItemIndex

    override suspend fun scrollToRow(row: Float) {
        val last = (s.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
        val i = row.toInt().coerceIn(0, last)
        s.scrollToItem(i, ((row - i).coerceIn(0f, 1f) * rowSize).toInt())
    }
}

private class GridTarget(private val s: LazyGridState) : FastScrollTarget {
    private val columns: Int get() = (s.layoutInfo.visibleItemsInfo.maxOfOrNull { it.column } ?: 0) + 1
    private val rowSize: Float
        get() = ((s.layoutInfo.visibleItemsInfo.firstOrNull()?.size?.height ?: 1) + s.layoutInfo.mainAxisItemSpacing).toFloat().coerceAtLeast(1f)
    override val rows: Float get() = ceil(s.layoutInfo.totalItemsCount / columns.toFloat())
    override val position: Float get() = s.firstVisibleItemIndex / columns + s.firstVisibleItemScrollOffset / rowSize
    override val visibleRows: Float
        get() = s.layoutInfo.let { it.viewportSize.height - it.beforeContentPadding - it.afterContentPadding } / rowSize
    override val canScrollBackward: Boolean get() = s.canScrollBackward
    override val canScrollForward: Boolean get() = s.canScrollForward
    override val isScrollInProgress: Boolean get() = s.isScrollInProgress
    override val firstIndex: Int get() = s.firstVisibleItemIndex

    override suspend fun scrollToRow(row: Float) {
        val last = (s.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
        val r = row.toInt()
        s.scrollToItem((r * columns).coerceIn(0, last), ((row - r).coerceIn(0f, 1f) * rowSize).toInt())
    }
}

@Composable
fun rememberFastScrollTarget(state: LazyListState): FastScrollTarget = remember(state) { ListTarget(state) }

@Composable
fun rememberFastScrollTarget(state: LazyGridState): FastScrollTarget = remember(state) { GridTarget(state) }

/** The grabbable area, as tall as the handle gets while held. */
private val ThumbHeight = 68.dp
private val TouchWidth = 40.dp
private val BubbleHeight = 56.dp
/** From the screen's edge to the bubble: clear of the thumb that holds the handle. */
private val BubbleGap = 100.dp

/**
 * A scroll handle along the end edge of a long list: it shows where the list is while it scrolls,
 * and can be grabbed to move through it fast. While held, a bubble beside it names what's at the
 * top of the screen ([label] of that item: a letter, a date...). It fades away when the list rests.
 * Place it over the list, filling its height (less the list's content padding).
 */
@Composable
fun FastScrollbar(target: FastScrollTarget, modifier: Modifier = Modifier, label: ((Int) -> String?)? = null) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    // Worth a handle: well over a screen of things to get through.
    val long by remember(target) {
        derivedStateOf { target.rows > target.visibleRows * 1.5f && (target.canScrollForward || target.canScrollBackward) }
    }
    val progress by remember(target) {
        derivedStateOf {
            when {
                !target.canScrollBackward -> 0f
                !target.canScrollForward -> 1f
                else -> (target.position / (target.rows - target.visibleRows).coerceAtLeast(1f)).coerceIn(0f, 1f)
            }
        }
    }
    var shown by remember { mutableStateOf(false) }
    val active = target.isScrollInProgress || dragging
    LaunchedEffect(active) {
        if (active) shown = true
        else {
            delay(1500)
            shown = false
        }
    }
    val visible = shown && long
    val alpha by animateFloatAsState(if (visible) 1f else 0f, label = "scrollbar")
    val thumbWidth by animateDpAsState(if (dragging) 12.dp else 4.dp, label = "thumb")
    val thumbLength by animateDpAsState(if (dragging) ThumbHeight else 44.dp, label = "thumbLength")
    val labelText = if (dragging && label != null) label(target.firstIndex) else null
    LaunchedEffect(labelText) { if (labelText != null) haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick) }

    BoxWithConstraints(modifier.fillMaxHeight()) {
        val thumbPx = with(density) { ThumbHeight.toPx() }
        val travel by rememberUpdatedState((with(density) { maxHeight.toPx() } - thumbPx).coerceAtLeast(1f))
        val currentProgress by rememberUpdatedState(progress)
        // Read while placing, not composing: the handle follows a scroll without recomposing.
        fun y() = ((if (dragging) dragFraction else progress) * travel).roundToInt()

        AnimatedVisibility(
            visible = labelText != null,
            enter = fadeIn() + scaleIn(transformOrigin = TransformOrigin(1f, 0.5f)),
            exit = fadeOut() + scaleOut(transformOrigin = TransformOrigin(1f, 0.5f)),
            modifier = Modifier.align(Alignment.TopEnd).offset {
                IntOffset(-BubbleGap.roundToPx(), y() + ((ThumbHeight - BubbleHeight) / 2).roundToPx())
            },
        ) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                shape = CircleShape,
                shadowElevation = 3.dp,
                modifier = Modifier.height(BubbleHeight).widthIn(min = BubbleHeight),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        labelText.orEmpty(),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 18.dp),
                    )
                }
            }
        }

        Box(
            Modifier
                .align(Alignment.TopEnd)
                .offset { IntOffset(0, y()) }
                .size(TouchWidth, ThumbHeight)
                .graphicsLayer { this.alpha = alpha }
                .clearAndSetSemantics { }
                // Only while it shows, so it never sits over what's beneath it unseen.
                .then(
                    if (!visible) Modifier
                    else Modifier.pointerInput(target) {
                        detectVerticalDragGestures(
                            onDragStart = { dragFraction = currentProgress; dragging = true },
                            onDragEnd = { dragging = false },
                            onDragCancel = { dragging = false },
                        ) { change, dy ->
                            change.consume()
                            dragFraction = (dragFraction + dy / travel).coerceIn(0f, 1f)
                            val f = dragFraction
                            scope.launch {
                                target.scrollToRow(if (f >= 0.999f) target.rows else f * (target.rows - target.visibleRows).coerceAtLeast(0f))
                            }
                        }
                    },
                ),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Box(
                Modifier
                    .padding(end = 4.dp)
                    .width(thumbWidth)
                    .height(thumbLength)
                    .background(
                        if (dragging) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                        CircleShape,
                    ),
            )
        }
    }
}
