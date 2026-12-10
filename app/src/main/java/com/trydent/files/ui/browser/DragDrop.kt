package com.trydent.files.ui.browser

import android.content.ClipData
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.DisposableEffect
import androidx.core.app.MultiWindowModeChangedInfo
import androidx.core.util.Consumer
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.trydent.files.core.util.Format
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.draganddrop.DragAndDropSourceScope
import androidx.compose.foundation.draganddrop.dragAndDropSource
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTransferData
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation

/**
 * What travels with a drag between panes (the drag's local state, which only this app sees; other
 * apps get the files as content links, see [FileDragSource.external]).
 * [from]: the folder dragged from (null for categories). [done]: clears the source's selection.
 */
class FileDrag(val items: List<FileItem>, val from: FsLocation?, val pane: Int, val done: () -> Unit)

fun DragAndDropEvent.fileDrag(): FileDrag? = toAndroidDragEvent().localState as? FileDrag

/** Drag support for file rows and cells, set up once per list. */
class FileDragSource(
    val enabled: Boolean,
    /** The items to carry when dragging starts on this one: the selection, which includes it. */
    val items: (FileItem) -> List<FileItem>,
    val from: FsLocation?,
    val pane: Int,
    val done: () -> Unit,
    /** The dragged items as other apps can take them (see [FileOpener.dragClip]), or null to keep the drag in the app. */
    val external: ((List<FileItem>) -> ClipData?)? = null,
)

/**
 * Long-press selects (as before); keep holding and move, and the selection lifts off as a drag.
 * The row itself, recorded into [layer], is the drag shadow.
 */
@Suppress("DEPRECATION")
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.fileDragSource(source: FileDragSource?, item: FileItem, layer: GraphicsLayer): Modifier {
    if (source == null || !source.enabled) return this
    return this
        .drawWithContent {
            layer.record { this@drawWithContent.drawContent() }
            drawLayer(layer)
        }
        .dragAndDropSource(
            drawDragDecoration = { drawLayer(layer) },
            block = { holdThenDrag(source, item) },
        )
}

@Suppress("DEPRECATION")
@OptIn(ExperimentalFoundationApi::class)
private suspend fun DragAndDropSourceScope.holdThenDrag(source: FileDragSource, item: FileItem) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                // Wait out the long press on the Initial pass: the row's own click handling consumes
                // the touch on the Main pass, which would cancel a stock long-press detector.
                val slop = viewConfiguration.touchSlop
                val cancelled = withTimeoutOrNull<Boolean>(viewConfiguration.longPressTimeoutMillis) {
                    while (true) {
                        val c = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                        // Lifted (a tap) or wandered off (a scroll): not ours.
                        if (c == null || !c.pressed || (c.position - down.position).getDistance() > slop) return@withTimeoutOrNull true
                    }
                    @Suppress("UNREACHABLE_CODE") false
                } ?: false
                if (cancelled) return@awaitEachGesture
                // Held: now wait for the finger to move off the spot before lifting the items.
                while (true) {
                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                    val change = ev.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                    if (!change.pressed) return@awaitEachGesture
                    if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop * 2) break
                }
                val items = source.items(item)
                // Files the app can read where they are go to other apps too (an app side by side, a
                // chat box), with read access granted on drop; the rest stay a drag between panes.
                val outside = source.external?.invoke(items)
                startTransfer(
                    DragAndDropTransferData(
                        clipData = outside ?: ClipData.newPlainText("files", items.joinToString("\n") { it.name }),
                        localState = FileDrag(items, source.from, source.pane, source.done),
                        flags = if (outside != null) View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ else 0,
                    ),
                )
            }
}

/**
 * Pane [pane] showing [destination] takes drags from the other pane, unless they come from this
 * very folder or would put a folder inside itself.
 */
@Composable
fun rememberPaneDropState(destination: FsLocation?, pane: Int, enabled: Boolean): PaneDropState {
    val accepts by rememberUpdatedState { d: FileDrag ->
        enabled && destination != null && d.pane != pane && d.from != destination &&
            d.items.none { it.location == destination || destination.path.startsWith(it.path.trimEnd('/') + "/") }
    }
    return remember { PaneDropState { accepts(it) } }
}

/** Drop handling for one pane: [active] while an acceptable drag is in progress, [over] while it hovers here. */
class PaneDropState(private val accepts: (FileDrag) -> Boolean) {
    var active by mutableStateOf(false); private set
    var over by mutableStateOf(false); private set
    var dropped by mutableStateOf<FileDrag?>(null)

    fun shouldStart(e: DragAndDropEvent) = e.fileDrag()?.let(accepts) == true

    val target = object : DragAndDropTarget {
        override fun onStarted(event: DragAndDropEvent) { active = true }
        override fun onEntered(event: DragAndDropEvent) { over = true }
        override fun onExited(event: DragAndDropEvent) { over = false }
        override fun onEnded(event: DragAndDropEvent) { over = false; active = false }
        override fun onDrop(event: DragAndDropEvent): Boolean {
            dropped = event.fileDrag() ?: return false
            return true
        }
    }
}

/**
 * Makes the pane's content a drop target for files dragged from the other pane: a highlighted
 * landing zone appears while dragging, and dropping asks whether to copy or move.
 */
@Composable
fun PaneDropZone(
    drop: PaneDropState,
    destinationName: String,
    onTransfer: (FileDrag, move: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(modifier.dragAndDropTarget(shouldStartDragAndDrop = drop::shouldStart, target = drop.target)) {
        content()
        AnimatedVisibility(
            visible = drop.active,
            enter = fadeIn(tween(150)) + scaleIn(tween(200), initialScale = 0.97f),
            exit = fadeOut(tween(150)),
            modifier = Modifier.matchParentSize(),
        ) {
            val color by animateColorAsState(
                if (drop.over) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f)
                else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.78f),
                label = "drop",
            )
            val stroke = MaterialTheme.colorScheme.primary
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(12.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(color)
                    .drawBehind {
                        drawRoundRect(
                            stroke, cornerRadius = CornerRadius(28.dp.toPx()),
                            style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 10f))),
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Icon(
                        Icons.Rounded.Download, null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(40.dp).graphicsLayer {
                            val s = if (drop.over) 1.15f else 1f; scaleX = s; scaleY = s
                        },
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        if (drop.over) "Let go to add to $destinationName" else "Drop here",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }

    drop.dropped?.let { d ->
        AlertDialog(
            onDismissRequest = { drop.dropped = null },
            icon = { Icon(Icons.Rounded.Download, null) },
            title = { Text("${Format.items(d.items.size).replaceFirstChar { it.uppercase() }} to $destinationName") },
            text = {
                Text(
                    d.items.joinToString { it.name },
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { drop.dropped = null }) { Text("Cancel") }
                    TextButton(onClick = { drop.dropped = null; onTransfer(d, true); d.done() }) { Text("Move") }
                }
            },
            confirmButton = {
                Button(onClick = { drop.dropped = null; onTransfer(d, false); d.done() }) { Text("Copy") }
            },
        )
    }
}

/**
 * True while the app shares the screen with other apps (split screen, a free-form window): then a
 * file dragged out of a list can be dropped into one of them, so lists offer dragging even with one pane.
 */
@Composable
fun rememberMultiWindow(): Boolean {
    val activity = LocalActivity.current as? ComponentActivity
    var multi by remember(activity) { mutableStateOf(activity?.isInMultiWindowMode == true) }
    DisposableEffect(activity) {
        val listener = Consumer<MultiWindowModeChangedInfo> { multi = it.isInMultiWindowMode }
        activity?.addOnMultiWindowModeChangedListener(listener)
        onDispose { activity?.removeOnMultiWindowModeChangedListener(listener) }
    }
    return multi
}
