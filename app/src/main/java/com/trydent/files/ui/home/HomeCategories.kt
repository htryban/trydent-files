package com.trydent.files.ui.home

import androidx.compose.animation.core.Animatable
import com.trydent.files.ui.components.AppBottomSheet
import com.trydent.files.ui.components.Tip
import com.trydent.files.ui.components.TipIconButton
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.zIndex
import com.trydent.files.core.storage.Category
import com.trydent.files.core.storage.CategoryLayout
import com.trydent.files.core.storage.CategoryRef
import com.trydent.files.core.storage.CategorySource
import com.trydent.files.core.storage.CategoryStats
import com.trydent.files.core.storage.CustomCategory
import com.trydent.files.core.storage.PanePair
import com.trydent.files.LocalAppContainer
import com.trydent.files.ui.panes.PairIcon
import com.trydent.files.ui.panes.title
import com.trydent.files.core.util.Format
import com.trydent.files.ui.category.accent
import com.trydent.files.ui.category.icon
import com.trydent.files.ui.components.GroupCard
import com.trydent.files.ui.components.GroupRow
import com.trydent.files.ui.components.IconTile
import com.trydent.files.ui.components.SectionHeader
import com.trydent.files.ui.components.primaryTone
import com.trydent.files.ui.components.tone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.floor

/**
 * Dragging categories around while editing. [order] holds the keys and changes as the dragged
 * tile passes the others; the tile itself follows the finger at [offset] from its slot.
 */
@Stable
class ReorderState internal constructor(private val order: SnapshotStateList<String>, private val scope: CoroutineScope) {
    var dragged by mutableStateOf<String?>(null)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set

    internal var onMoved: () -> Unit = {}
    internal var onDropped: () -> Unit = {}
    internal var grid: LayoutCoordinates? = null

    /** Where the list shows content, in window coordinates: a tile dragged past its edges scrolls [scrollable]. */
    var viewport: () -> Rect? = { null }
    var scrollable: ScrollableState? = null

    private var columns = 1
    private var cellW = 0f
    private var cellH = 0f
    private var gap = 0f
    private var settle: Job? = null
    private var scrolling: Job? = null

    internal fun measured(columns: Int, width: Int, height: Int, gap: Int) {
        this.columns = columns; cellW = width.toFloat(); cellH = height.toFloat(); this.gap = gap.toFloat()
    }

    private fun slot(i: Int) = Offset((i % columns) * (cellW + gap), (i / columns) * (cellH + gap))

    fun start(key: String) {
        settle?.cancel()
        if (dragged != key) offset = Offset.Zero
        dragged = key
        scrolling?.cancel()
        scrolling = scope.launch { autoScroll() }
    }

    fun drag(by: Offset) {
        offset += by
        follow()
    }

    fun end() {
        if (dragged == null || settle?.isActive == true) return
        scrolling?.cancel()
        onDropped()
        settle = scope.launch {
            Animatable(offset, Offset.VectorConverter).animateTo(Offset.Zero, spring(stiffness = Spring.StiffnessMediumLow)) {
                offset = value
            }
            dragged = null
        }
    }

    /** Moves the dragged key to the slot under the tile's center, keeping the tile where it is on screen. */
    private fun follow() {
        val key = dragged ?: return
        val i = order.indexOf(key).takeIf { it >= 0 } ?: return
        if (cellW <= 0f || cellH <= 0f) return
        val center = slot(i) + offset + Offset(cellW / 2, cellH / 2)
        val col = floor(center.x / (cellW + gap)).toInt().coerceIn(0, columns - 1)
        val row = floor(center.y / (cellH + gap)).toInt().coerceAtLeast(0)
        val target = (row * columns + col).coerceIn(0, order.lastIndex)
        if (target == i) return
        order.add(target, order.removeAt(i))
        offset += slot(i) - slot(target)
        onMoved()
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
            val g = grid?.takeIf { it.isAttached } ?: continue
            val i = order.indexOf(key).takeIf { it >= 0 } ?: continue
            val top = g.positionInWindow().y + slot(i).y + offset.y
            val bottom = top + cellH
            // How far the tile hangs over an edge, in half tiles: the further, the faster.
            val pull = when {
                top < view.top -> -((view.top - top) / (cellH / 2)).coerceAtMost(1f)
                bottom > view.bottom -> ((bottom - view.bottom) / (cellH / 2)).coerceAtMost(1f)
                else -> 0f
            }
            if (pull == 0f) continue
            val moved = list.scrollBy(pull * cellH * 4f * seconds)
            if (moved != 0f) {
                offset += Offset(0f, moved)
                follow()
            }
        }
    }
}

@Composable
fun rememberReorderState(order: SnapshotStateList<String>, onDropped: () -> Unit): ReorderState {
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val dropped by rememberUpdatedState(onDropped)
    return remember(order) {
        ReorderState(order, scope).apply {
            onMoved = { haptic.performHapticFeedback(HapticFeedbackType.SegmentTick) }
            this.onDropped = { dropped() }
        }
    }
}

/** Slides a child to where its parent places it, instead of jumping there. */
internal fun Modifier.animatePlacement(): Modifier = composed {
    val scope = rememberCoroutineScope()
    var target by remember { mutableStateOf(IntOffset.Zero) }
    var anim by remember { mutableStateOf<Animatable<IntOffset, AnimationVector2D>?>(null) }
    onPlaced { coords ->
        val at = coords.positionInParent().round()
        target = at
        // Its first place: start there, rather than flying in from the corner.
        if (anim == null) anim = Animatable(at, IntOffset.VectorConverter)
    }.offset {
        val a = anim ?: return@offset IntOffset.Zero
        if (a.targetValue != target) scope.launch { a.animateTo(target, spring(stiffness = Spring.StiffnessMediumLow)) }
        a.value - target
    }
}

/**
 * Home's categories as a grid of tiles. Holding a tile starts editing and picks it up: then tiles
 * can be held and dragged to a new place or taken off Home, custom ones open their editor on a tap, and an Add tile ends the grid.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CategoriesGrid(
    refs: List<CategoryRef>,
    stats: Map<CategorySource, CategoryStats>,
    columns: Int,
    editing: Boolean,
    reorder: ReorderState,
    onOpen: (CategoryRef) -> Unit,
    onStartEditing: () -> Unit,
    onRemove: (CategoryRef) -> Unit,
    onEdit: (CustomCategory) -> Unit,
    onRenamePair: (PanePair) -> Unit,
    customCategories: List<CustomCategory>,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val isEditing by rememberUpdatedState(editing)
    val startEditing by rememberUpdatedState(onStartEditing)
    // A dragged tile can leave the grid: above the sections after it, not under them.
    Column(modifier.zIndex(if (reorder.dragged != null) 1f else 0f)) {
        if (editing) {
            Text(
                if (refs.isEmpty()) "Nothing left on Home. Add some back, or tap Done to hide this section."
                else "Hold a tile, then drag to move it. × takes one off Home; Add brings it back.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 12.dp),
            )
        }
        val gap = 10.dp
        Layout(
            content = {
                refs.forEach { ref ->
                    key(ref.key) {
                        val dragging = reorder.dragged == ref.key
                        CategoryTile(
                            ref = ref,
                            stats = ref.source?.let(stats::get),
                            customCategories = customCategories,
                            editing = editing,
                            dragging = dragging,
                            onOpen = { onOpen(ref) },
                            onRemove = { onRemove(ref) },
                            onEdit = when (ref) {
                                is CategoryRef.Custom -> ({ onEdit(ref.custom) })
                                is CategoryRef.Panes -> ({ onRenamePair(ref.pair) })
                                else -> null
                            },
                            // Hold, then drag: a quick swipe still scrolls the page. Holding outside
                            // edit mode starts it with this tile already picked up. The gesture stays
                            // the same across that switch (keyed on the tile only), so it carries on.
                            dragHandle = Modifier.pointerInput(ref.key) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        if (!isEditing) startEditing()
                                        reorder.start(ref.key)
                                    },
                                    onDragEnd = reorder::end,
                                    onDragCancel = reorder::end,
                                ) { change, amount ->
                                    change.consume()
                                    reorder.drag(amount)
                                }
                            },
                            modifier = if (dragging) Modifier.zIndex(1f).offset { reorder.offset.round() } else Modifier.animatePlacement(),
                        )
                    }
                }
                if (editing) AddTile(onAdd, Modifier.animatePlacement())
            },
            modifier = Modifier.onGloballyPositioned { reorder.grid = it },
        ) { measurables, constraints ->
            val gapPx = gap.roundToPx()
            val w = ((constraints.maxWidth - gapPx * (columns - 1)) / columns).coerceAtLeast(0)
            // Every tile as tall as the tallest, so rows line up and slots are all alike.
            val h = measurables.maxOfOrNull { it.maxIntrinsicHeight(w) } ?: 0
            val placeables = measurables.map { it.measure(Constraints.fixed(w, h)) }
            reorder.measured(columns, w, h, gapPx)
            val rows = (placeables.size + columns - 1) / columns
            layout(constraints.maxWidth, if (rows == 0) 0 else rows * h + (rows - 1) * gapPx) {
                placeables.forEachIndexed { i, p -> p.place((i % columns) * (w + gapPx), (i / columns) * (h + gapPx)) }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CategoryTile(
    ref: CategoryRef,
    stats: CategoryStats?,
    customCategories: List<CustomCategory>,
    editing: Boolean,
    dragging: Boolean,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
    onEdit: (() -> Unit)?,
    dragHandle: Modifier,
    modifier: Modifier,
) {
    val lift by animateDpAsState(if (dragging) 8.dp else 0.dp, label = "lift")
    val scale by animateFloatAsState(if (dragging) 1.05f else 1f, label = "scale")
    Surface(
        color = if (editing) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.large,
        shadowElevation = lift,
        modifier = modifier.graphicsLayer { scaleX = scale; scaleY = scale },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .clickable(enabled = !editing || onEdit != null) { if (editing) onEdit?.invoke() else onOpen() }
                .then(dragHandle),
        ) {
            Column(Modifier.padding(16.dp)) {
                if (ref is CategoryRef.Panes) PairIcon(ref.pair, customCategories) else IconTile(ref.icon, ref.accent.tone(), size = 44.dp)
                Spacer(Modifier.height(14.dp))
                Text(ref.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    when {
                        ref is CategoryRef.Panes -> if (editing) "Tap to rename" else {
                            val primary = LocalAppContainer.current.storage.primaryPath
                            "${ref.pair.first.title(customCategories, primary)} · ${ref.pair.second.title(customCategories, primary)}"
                        }
                        editing && onEdit != null -> "Tap to edit"
                        stats == null -> "…"
                        stats.count == 0 && stats.needsRoot -> "Needs root access"
                        stats.folders > 1 -> "${stats.folders} folders · ${Format.size(stats.bytes)}"
                        stats.count == 0 -> "Empty"
                        stats.needsRoot -> "${Format.items(stats.count)} · more with root"
                        else -> "${Format.items(stats.count)} · ${Format.size(stats.bytes)}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (editing) {
                Tip("Remove ${ref.title} from Home", Modifier.align(Alignment.TopEnd)) {
                    Surface(
                        onClick = onRemove,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(6.dp).size(32.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Close, "Remove ${ref.title} from Home", Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AddTile(onClick: () -> Unit, modifier: Modifier) {
    val outline = MaterialTheme.colorScheme.outline
    val shape = MaterialTheme.shapes.large
    Box(
        modifier
            .fillMaxSize()
            .clip(shape)
            .drawBehind {
                val stroke = 1.5.dp.toPx()
                drawRoundRect(
                    color = outline,
                    topLeft = Offset(stroke / 2, stroke / 2),
                    size = Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius(24.dp.toPx()),
                    style = Stroke(stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))),
                )
            }
            .clickable(onClick = onClick),
    ) {
        Column(Modifier.padding(16.dp)) {
            IconTile(Icons.Rounded.Add, primaryTone(), size = 44.dp)
            Spacer(Modifier.height(14.dp))
            Text("Add", style = MaterialTheme.typography.titleMedium)
            Text(
                "Show or make one",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val Category.description: String
    get() = when (this) {
        Category.Camera -> "Photos and videos from the camera"
        Category.Screenshots -> "Screenshots on any storage"
        Category.Downloads -> "Your Download folder"
        Category.Images -> "Every picture on the phone"
        Category.Videos -> "Every video"
        Category.Audio -> "Music, recordings and other audio"
        Category.Documents -> "PDFs, Office files, text and e-books"
        Category.Apps -> "APK installers"
        Category.Logs -> "Crash dumps, ANR traces and log files"
        Category.Recents -> "Files added in the last week"
    }

/**
 * Which categories Home shows: the standard ones and the user's own, each with a checkbox, plus
 * a way to make a new one.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryChooserSheet(
    shown: List<String>,
    custom: List<CustomCategory>,
    onShow: (CategoryRef, Boolean) -> Unit,
    onEdit: (CustomCategory) -> Unit,
    onNew: () -> Unit,
    onDismiss: () -> Unit,
) {
    AppBottomSheet(onDismissRequest = onDismiss) {
        LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
            item {
                Text(
                    "Categories on Home",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
            item { SectionHeader("Standard") }
            item {
                GroupCard {
                    (CategoryLayout.defaults + CategoryLayout.optional).forEach { cat ->
                        val ref = CategoryRef.Builtin(cat)
                        val on = ref.key in shown
                        GroupRow(
                            cat.name, ref.icon, ref.accent.tone(),
                            subtitle = cat.description,
                            onClick = { onShow(ref, !on) },
                            trailing = { Checkbox(checked = on, onCheckedChange = { onShow(ref, it) }) },
                        )
                    }
                }
            }
            item { SectionHeader("Yours") }
            if (custom.isNotEmpty()) item {
                GroupCard {
                    custom.forEach { cat ->
                        val ref = CategoryRef.Custom(cat)
                        val on = ref.key in shown
                        GroupRow(
                            cat.name, ref.icon, ref.accent.tone(),
                            subtitle = cat.folders.joinToString(", ") { it.name },
                            onClick = { onShow(ref, !on) },
                            trailing = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TipIconButton(Icons.Rounded.Edit, "Edit ${cat.name}", onClick = { onEdit(cat) })
                                    Checkbox(checked = on, onCheckedChange = { onShow(ref, it) })
                                }
                            },
                        )
                    }
                }
            }
            item {
                FilledTonalButton(
                    onClick = onNew,
                    modifier = Modifier.fillMaxWidth().padding(top = if (custom.isEmpty()) 0.dp else 12.dp).height(52.dp),
                ) {
                    Icon(Icons.Rounded.Add, null)
                    Spacer(Modifier.size(8.dp))
                    Text("New category from folders")
                }
            }
        }
    }
}
