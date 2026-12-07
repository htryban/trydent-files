package com.trydent.files.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.trydent.files.core.settings.StorageCardStyle
import com.trydent.files.core.storage.StorageBreakdown
import com.trydent.files.core.storage.TypeGroup
import com.trydent.files.core.storage.Volume
import com.trydent.files.core.util.Format
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import kotlin.math.floor
import kotlin.math.max

/** One part of the storage chart: a file type, "System & apps" or the free space. */
class ChartSlice(val label: String, val bytes: Long, val color: Color, val free: Boolean = false)

class ChartPalette(val groups: List<Color>, val used: Color, val system: Color, val free: Color)

/**
 * The storage-map hues in a stronger mid tone, so small wedges and cells read clearly on the
 * primaryContainer card in both themes.
 */
@Composable
fun rememberChartPalette(): ChartPalette {
    val accents = listOf(
        Accent.Green, Accent.Red, Accent.Orange, Accent.Purple, Accent.Amber, Accent.Teal, Accent.Blue, Accent.Slate,
    )
    val tones = accents.map { it.tone() }
    val scheme = MaterialTheme.colorScheme
    return remember(tones, scheme) {
        ChartPalette(
            groups = tones.map { lerp(it.container, it.content, 0.4f) },
            used = scheme.primary,
            system = scheme.onPrimaryContainer.copy(alpha = 0.4f),
            free = scheme.surface.copy(alpha = 0.6f),
        )
    }
}

/**
 * Slices for a volume, in legend order: the largest file groups (at most four named, the rest and
 * any group under [foldBelow] of the storage folded into "Other files"), System & apps, Free.
 * Without a [breakdown] it is just used and free.
 */
fun storageSlices(v: Volume, breakdown: StorageBreakdown?, p: ChartPalette, foldBelow: Float = 0f): List<ChartSlice> {
    val free = ChartSlice("Free", v.freeBytes, p.free, free = true)
    if (breakdown == null) return listOf(ChartSlice("Used", v.usedBytes, p.used), free)
    val total = max(v.totalBytes, 1L)
    val named = breakdown.bytes.filter { it.key != TypeGroup.Other && it.value > 0 }.entries.sortedByDescending { it.value }
    val shown = named.take(4).filter { it.value.toFloat() / total >= foldBelow }
    val other = breakdown.filesBytes - shown.sumOf { it.value }
    val slices = ArrayList<ChartSlice>()
    shown.forEach { slices += ChartSlice(it.key.label, it.value, p.groups[it.key.ordinal]) }
    if (other > 0) slices += ChartSlice("Other files", other, p.groups[TypeGroup.Other.ordinal])
    val system = v.usedBytes - breakdown.filesBytes
    if (system > 0) slices += ChartSlice("System & apps", system, p.system)
    slices += free
    return slices
}

private fun summary(slices: List<ChartSlice>) =
    slices.filter { it.bytes > 0 }.joinToString(", ") {
        if (it.free) "${Format.size(it.bytes)} free" else "${it.label} ${Format.size(it.bytes)}"
    }

/** The share each slice takes of the whole; the slices add up to the volume unless files outgrow the used space. */
private fun fractions(slices: List<ChartSlice>, total: Long): List<Float> {
    val denom = max(total, slices.sumOf { it.bytes }).coerceAtLeast(1L).toFloat()
    return slices.map { it.bytes / denom }
}

/**
 * Every non-empty part gets at least [min], taken from the bigger ones in proportion, so a type that
 * holds well under 1% of the storage still shows as a wedge or segment.
 */
private fun withMinimum(parts: List<Float>, min: Float): List<Float> {
    val small = parts.map { it > 0f && it < min }
    val need = parts.indices.sumOf { if (small[it]) (min - parts[it]).toDouble() else 0.0 }.toFloat()
    val big = parts.indices.sumOf { if (small[it]) 0.0 else parts[it].toDouble() }.toFloat()
    if (need <= 0f || big <= need) return parts
    val scale = (big - need) / big
    return parts.mapIndexed { i, p -> if (small[i]) min else p * scale }
}

/** Cell counts out of 100 that add up to 100 (largest remainder), or all zero for an empty volume. */
private fun cellCounts(fractions: List<Float>): IntArray {
    val raw = fractions.map { it * 100f }
    val cells = IntArray(raw.size) { floor(raw[it]).toInt() }
    var left = (100 - cells.sum()).coerceAtLeast(0)
    raw.indices.sortedByDescending { raw[it] - cells[it] }.forEach {
        if (left > 0 && raw[it] > 0f) { cells[it]++; left-- }
    }
    return cells
}

@Composable
fun StoragePie(
    slices: List<ChartSlice>,
    total: Long,
    gap: Color,
    size: Dp,
    /** Sweep in once when the file types first arrive; a pie shown with them already stays still. */
    typed: Boolean,
    animate: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val startedTyped = remember { typed }
    val sweep = remember { Animatable(1f) }
    LaunchedEffect(typed) {
        if (animate && typed && !startedTyped) {
            sweep.snapTo(0f)
            sweep.animateTo(1f, tween(600, easing = FastOutSlowInEasing))
        }
    }
    // 5 degrees at least: a thinner wedge disappears behind the gap lines.
    val parts = withMinimum(fractions(slices, total), 5f / 360f)
    Canvas(modifier.size(size).semantics { contentDescription = summary(slices) }) {
        val limit = sweep.value * 360f
        val gapPx = 2.dp.toPx()
        var start = 0f
        val boundaries = ArrayList<Float>()
        slices.forEachIndexed { i, s ->
            val angle = parts[i] * 360f
            val visible = (limit - start).coerceIn(0f, angle)
            if (visible > 0f && s.bytes > 0) {
                drawArc(s.color, startAngle = start - 90f, sweepAngle = visible, useCenter = true)
                boundaries += start
            }
            start += angle
        }
        // Thin gaps in the card colour: a line along each wedge's starting edge.
        if (boundaries.size > 1) boundaries.forEach {
            val rad = Math.toRadians((it - 90f).toDouble())
            val r = this.size.minDimension / 2f
            val c = center
            drawLine(
                gap, c, Offset(c.x + (r * Math.cos(rad)).toFloat(), c.y + (r * Math.sin(rad)).toFloat()),
                strokeWidth = gapPx, cap = StrokeCap.Butt,
            )
        }
    }
}

@Composable
fun StorageStackedBar(slices: List<ChartSlice>, total: Long, height: Dp, modifier: Modifier = Modifier) {
    val raw = fractions(slices, total)
    Canvas(
        modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(height / 2))
            .semantics { contentDescription = summary(slices) },
    ) {
        val gapPx = 2.dp.toPx()
        // Each segment at least 6 dp wide past its gap, or the small types vanish into the gaps.
        val parts = withMinimum(raw, (6.dp.toPx() + gapPx) / size.width)
        // The clip rounds the bar's two ends; segments only get a soft corner (a fully round one
        // turned a narrow first segment into a sliver of a circle).
        val corner = CornerRadius(size.height / 5f)
        val visible = slices.indices.filter { slices[it].bytes > 0 }
        var x = 0f
        visible.forEachIndexed { n, i ->
            val w = parts[i] * size.width
            val left = x + if (n == 0) 0f else gapPx / 2
            val right = x + w - if (n == visible.lastIndex) 0f else gapPx / 2
            if (right - left > 0.5f) {
                drawRoundRect(slices[i].color, Offset(left, 0f), Size(right - left, size.height), corner)
            }
            x += w
        }
    }
}

/** 20 x 5 rounded squares, each 1% of the storage, in legend order. */
@Composable
fun StorageWaffle(slices: List<ChartSlice>, total: Long, modifier: Modifier = Modifier) {
    val cells = cellCounts(fractions(slices, total))
    // Gap is a fifth of a cell: 20 cells and 19 gaps across, 5 cells and 4 gaps down.
    Canvas(
        modifier.fillMaxWidth().aspectRatio(23.8f / 5.8f).semantics { contentDescription = summary(slices) },
    ) {
        val cell = size.width / 23.8f
        val gap = cell * 0.2f
        val corner = CornerRadius(cell * 0.28f)
        var idx = 0
        var sliceIdx = 0
        var used = 0
        while (idx < 100 && sliceIdx < slices.size) {
            if (used >= cells[sliceIdx]) { sliceIdx++; used = 0; continue }
            val col = idx % 20
            val row = idx / 20
            drawRoundRect(
                slices[sliceIdx].color,
                Offset(col * (cell + gap), row * (cell + gap)),
                Size(cell, cell), corner,
            )
            used++; idx++
        }
    }
}

@Composable
private fun Dot(color: Color) = Box(Modifier.size(8.dp).background(color, CircleShape))

/** Colour dot, label and size in a column, the size right-aligned. */
@Composable
fun StorageLegendColumn(slices: List<ChartSlice>, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.Column(modifier) {
        slices.filter { it.bytes > 0 }.forEach {
            Row(Modifier.fillMaxWidth().padding(vertical = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                Dot(it.color)
                Spacer(Modifier.width(8.dp))
                Text(it.label, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Text(Format.size(it.bytes), style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** Small wrapped legend items under a bar or grid. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StorageLegendFlow(slices: List<ChartSlice>, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        slices.filter { it.bytes > 0 }.forEach {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(it.color)
                Spacer(Modifier.width(6.dp))
                Text("${it.label} ${Format.size(it.bytes)}", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** Rough height of the Home storage card by style, for the placeholder shown while volumes load. */
fun StorageCardStyle.placeholderHeight(): Dp = when (this) {
    StorageCardStyle.Wavy, StorageCardStyle.Bar -> 212.dp
    StorageCardStyle.Pie -> 302.dp
    StorageCardStyle.Stacked -> 260.dp
    StorageCardStyle.Grid -> 304.dp
}

private val sampleVolume = Volume("sample", "Internal storage", "/", true, false, 512L shl 30, 167L shl 30)
private val sampleBreakdown = StorageBreakdown(
    "/",
    mapOf(
        TypeGroup.Images to (62L shl 30), TypeGroup.Videos to (48L shl 30), TypeGroup.Audio to (14L shl 30),
        TypeGroup.Documents to (9L shl 30), TypeGroup.Archives to (7L shl 30), TypeGroup.Other to (4L shl 30),
    ),
    144L shl 30,
)

/** A small fixed-data picture of a style, for the picker in Settings. Sits on the card colour. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun StorageCardThumb(style: StorageCardStyle, modifier: Modifier = Modifier) {
    val p = rememberChartPalette()
    val scheme = MaterialTheme.colorScheme
    val slices = storageSlices(sampleVolume, sampleBreakdown, p, foldBelow = if (style == StorageCardStyle.Grid) 0.005f else 0f)
    val v = sampleVolume
    Box(
        modifier.clip(RoundedCornerShape(12.dp)).background(scheme.primaryContainer).padding(10.dp),
        contentAlignment = Alignment.Center,
    ) {
        when (style) {
            StorageCardStyle.Wavy -> LinearWavyProgressIndicator(
                progress = { v.usedFraction }, modifier = Modifier.fillMaxWidth().height(10.dp),
                color = scheme.primary, trackColor = p.free,
            )
            StorageCardStyle.Bar -> LinearProgressIndicator(
                progress = { v.usedFraction }, modifier = Modifier.fillMaxWidth().height(8.dp),
                color = scheme.primary, trackColor = p.free, gapSize = 0.dp, drawStopIndicator = {},
            )
            StorageCardStyle.Pie -> StoragePie(slices, v.totalBytes, scheme.primaryContainer, 40.dp, typed = true, animate = false)
            StorageCardStyle.Stacked -> StorageStackedBar(slices, v.totalBytes, 12.dp)
            StorageCardStyle.Grid -> StorageWaffle(slices, v.totalBytes)
        }
    }
}
