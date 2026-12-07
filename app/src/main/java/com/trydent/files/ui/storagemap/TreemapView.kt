package com.trydent.files.ui.storagemap

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.drawText
import com.trydent.files.core.storage.SNode
import com.trydent.files.core.storage.TypeGroup
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import kotlin.math.min

/** Fill and text colour of one type group. */
@Immutable
class GroupColors(val fill: Color, val text: Color)

/** The group colours match the Home category tiles: Images green, Videos red, Audio orange, and so on. */
@Composable
fun rememberGroupColors(): List<GroupColors> {
    val accents = listOf(
        Accent.Green, Accent.Red, Accent.Orange, Accent.Purple, Accent.Amber, Accent.Teal, Accent.Blue, Accent.Slate,
    )
    val tones = accents.map { it.tone() }
    return remember(tones) {
        // A little of the content colour in the container keeps flat tiles apart from the page in both themes.
        tones.map { GroupColors(lerp(it.container, it.content, 0.16f), it.content) }
    }
}

val TypeGroup.colorIndex get() = ordinal

/** True when two nodes are the same tile; stand-ins for tiny items are rebuilt on every layout. */
fun sameNode(a: SNode?, b: SNode?): Boolean =
    a === b || (a != null && b != null && a.virtual && b.virtual && a.parent === b.parent && a.size == b.size && a.files == b.files)

/** How visible a tile is while a type is highlighted. */
fun dimFor(node: SNode, highlight: TypeGroup?): Float {
    if (highlight == null || node.size <= 0) return 1f
    val share = node.typeSize(highlight).toFloat() / node.size
    return if (node.isFile) (if (share > 0f) 1f else 0.18f) else 0.18f + 0.82f * share
}

/** Draws [tiles]; with [onTap] it also selects. Taps carry the deepest tile under the finger. */
@Composable
fun TreemapCanvas(
    tiles: List<Tile>,
    colors: List<GroupColors>,
    selected: SNode?,
    highlight: TypeGroup?,
    modifier: Modifier = Modifier,
    onTap: ((Tile?) -> Unit)? = null,
    onDoubleTap: ((Tile) -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val frameBase = scheme.surfaceContainerHigh
    val onSurface = scheme.onSurface
    val onVariant = scheme.onSurfaceVariant
    val halo = scheme.surface
    val input = if (onTap == null) Modifier else Modifier.pointerInput(tiles) {
        fun hit(p: Offset) = tiles.lastOrNull { it.rect.contains(p) }
        detectTapGestures(
            onTap = { onTap(hit(it)) },
            onDoubleTap = { p -> hit(p)?.let { t -> onDoubleTap?.invoke(t) } },
        )
    }
    Box(modifier.fillMaxSize().then(input)) {
        Canvas(Modifier.fillMaxSize()) {
            val d = density
            for (t in tiles) {
                val r = t.rect
                val radius = min(d * (if (t.depth == 0) 7f else if (t.depth == 1) 5f else 4f), min(r.width, r.height) / 2f)
                val c = colors[t.group.colorIndex]
                val alpha = if (t.frame) 1f else dimFor(t.node, highlight)
                if (t.frame) {
                    drawRoundRect(lerp(frameBase, c.fill, 0.28f), r.topLeft, r.size, CornerRadius(radius))
                    t.title?.let { drawText(it, onSurface, Offset(r.left + 6 * d, r.top + (t.headerHeight - it.size.height) / 2f)) }
                    t.sub?.let {
                        drawText(it, onVariant, Offset(r.right - 6 * d - it.size.width, r.top + (t.headerHeight - it.size.height) / 2f))
                    }
                } else {
                    drawRoundRect(c.fill.copy(alpha = alpha), r.topLeft, r.size, CornerRadius(radius))
                    var y = r.top + 4 * d
                    t.title?.let { drawText(it, c.text.copy(alpha = alpha), Offset(r.left + 5 * d, y)); y += it.size.height }
                    t.sub?.let { drawText(it, c.text.copy(alpha = 0.75f * alpha), Offset(r.left + 5 * d, y)) }
                }
            }
            if (selected != null) {
                val t = tiles.firstOrNull { sameNode(it.node, selected) }
                if (t != null) {
                    val r = t.rect
                    val radius = CornerRadius(min(7 * d, min(r.width, r.height) / 2f))
                    // A light edge under the dark one keeps the outline visible on any tile colour.
                    drawRoundRect(halo, r.topLeft, r.size, radius, style = Stroke(5f * d))
                    drawRoundRect(onSurface, r.topLeft + Offset(0.5f * d, 0.5f * d), Size(r.width - d, r.height - d), radius, style = Stroke(2.5f * d))
                }
            }
        }
    }
}
