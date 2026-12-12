package com.trydent.files.ui.storagemap

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import com.trydent.files.core.storage.SNode
import com.trydent.files.core.storage.TypeGroup
import com.trydent.files.core.util.Format
import kotlin.math.max
import kotlin.math.min

/** One rectangle of the map. Parents come before their children in the list. */
class Tile(
    val node: SNode,
    val rect: Rect,
    val depth: Int,
    /** A folder whose contents are drawn inside it. */
    val frame: Boolean,
    val headerHeight: Float,
    val title: TextLayoutResult?,
    val sub: TextLayoutResult?,
    val group: TypeGroup,
)

/** Squarified treemap (Bruls, Huizing, van Wijk): rows of tiles chosen to keep them near square. */
fun squarify(sizes: List<Double>, x: Float, y: Float, w: Float, h: Float): List<Rect> {
    val n = sizes.size
    val total = sizes.sum()
    if (n == 0 || total <= 0.0 || w <= 0f || h <= 0f) return emptyList()
    val scale = w.toDouble() * h / total
    val areas = DoubleArray(n) { sizes[it] * scale }
    val out = ArrayList<Rect>(n)
    var rx = x; var ry = y; var rw = w; var rh = h
    var i = 0
    while (i < n) {
        val side = min(rw, rh).toDouble()
        var j = i
        var sum = 0.0
        var best = Double.MAX_VALUE
        while (j < n) {
            val s = sum + areas[j]
            // Worst aspect ratio of the row if tile j joins it (rows are sorted, so first is largest).
            val worst = max(side * side * areas[i] / (s * s), s * s / (side * side * areas[j]))
            if (j > i && worst > best) break
            best = worst; sum = s; j++
        }
        if (rw >= rh) {
            val cw = (sum / rh).toFloat()
            var cy = ry
            for (k in i until j) {
                val th = (areas[k] / cw).toFloat()
                out.add(Rect(rx, cy, rx + cw, cy + th)); cy += th
            }
            rx += cw; rw -= cw
        } else {
            val ch = (sum / rw).toFloat()
            var cx = rx
            for (k in i until j) {
                val tw = (areas[k] / ch).toFloat()
                out.add(Rect(cx, ry, cx + tw, ry + ch)); cx += tw
            }
            ry += ch; rh -= ch
        }
        i = j
    }
    return out
}

private const val MAX_DEPTH = 6

private class Entry(val node: SNode, val size: Long)

/** Lays out [root]'s children in a [w] x [h] px box, folders subdivided up to two levels deep. */
fun layoutTreemap(
    root: SNode,
    w: Float,
    h: Float,
    density: Float,
    measurer: TextMeasurer,
    titleStyle: TextStyle,
    subStyle: TextStyle,
): List<Tile> {
    val out = ArrayList<Tile>()
    fun d(v: Float) = v * density

    fun measure(text: String, style: TextStyle, maxWidth: Float, overflow: TextOverflow = TextOverflow.Ellipsis): TextLayoutResult? {
        val mw = maxWidth.toInt()
        if (mw < d(10f)) return null
        return measurer.measure(
            text, style, overflow = overflow, softWrap = false, maxLines = 1,
            constraints = Constraints(maxWidth = mw),
        )
    }

    fun level(folder: SNode, items: List<SNode>, rect: Rect, depth: Int) {
        val shown = items.filter { it.size > 0 }
        val total = shown.sumOf { it.size }
        if (total <= 0L || rect.width <= 0f || rect.height <= 0f) return
        val area = rect.width.toDouble() * rect.height
        val minArea = d(24f).toDouble() * d(24f)
        // Items are sorted by size, so everything after the first small one is small too.
        val firstSmall = shown.indexOfFirst { it.size.toDouble() / total * area < minArea }
        val entries = ArrayList<Entry>()
        if (firstSmall < 0 || shown.size - firstSmall < 2) {
            shown.forEach { entries.add(Entry(it, it.size)) }
        } else {
            for (i in 0 until firstSmall) entries.add(Entry(shown[i], shown[i].size))
            val tail = shown.subList(firstSmall, shown.size)
            val g = SNode("${tail.size} smaller items", folder, SNode.Kind.Others)
            g.virtual = true
            g.children = tail
            val t = LongArray(TypeGroup.all.size)
            for (k in tail) {
                g.size += k.size; g.files += k.files
                val kt = k.types
                if (kt != null) for (i in t.indices) t[i] += kt[i] else t[k.group.ordinal] += k.size
            }
            g.types = t
            entries.add(Entry(g, g.size))
            entries.sortByDescending { it.size }
        }
        val rects = squarify(entries.map { it.size.toDouble() }, rect.left, rect.top, rect.width, rect.height)
        val gap = d(1f)
        for ((i, e) in entries.withIndex()) {
            val r = Rect(rects[i].left + gap, rects[i].top + gap, rects[i].right - gap, rects[i].bottom - gap)
            if (r.width <= 1f || r.height <= 1f) continue
            // A chain of single folders is one frame: "backups › apps › local" costs one level.
            var node = e.node
            var label = node.title
            if (node.isFolder) while (node.children.size == 1 && node.children[0].isFolder) {
                node = node.children[0]; label += " › " + node.title
            }
            val dom = node.dominant
            val big = depth == 0
            if (node.isFolder && depth < MAX_DEPTH) {
                val header = if (r.width >= d(56f) && r.height >= d(40f)) d(if (big) 22f else 18f) else 0f
                val pad = d(3f)
                val inner = Rect(r.left + pad, r.top + (if (header > 0f) header else pad), r.right - pad, r.bottom - pad)
                if (inner.width >= d(56f) && inner.height >= d(56f) && node.children.isNotEmpty()) {
                    val sizeText = measure(Format.size(node.size), subStyle, r.width - 2 * pad)
                    val nameMax = r.width - 2 * pad - (sizeText?.size?.width ?: 0) - d(6f)
                    out.add(
                        Tile(
                            node, r, depth, true, header,
                            if (header > 0f) measure(label, titleStyle, nameMax, TextOverflow.StartEllipsis) else null,
                            if (header > 0f && nameMax >= d(24f)) sizeText else null,
                            dom,
                        ),
                    )
                    level(node, node.children, inner, depth + 1)
                    continue
                }
            }
            val pad = d(5f)
            val showTitle = r.width >= d(44f) && r.height >= d(22f)
            val title = if (showTitle) measure(label, titleStyle, r.width - 2 * pad) else null
            val sub = if (showTitle && r.height >= d(38f)) measure(Format.size(node.size), subStyle, r.width - 2 * pad) else null
            out.add(Tile(node, r, depth, false, 0f, title, sub, dom))
        }
    }

    level(root, root.children, Rect(0f, 0f, w, h), 0)
    return out
}

/** Finds the rectangle of [target], or of its closest ancestor that has a tile. */
fun List<Tile>.rectFor(target: SNode): Rect? {
    for (n in target.ancestors().asReversed()) {
        val t = firstOrNull { it.node === n }
        if (t != null) return t.rect
    }
    return null
}
