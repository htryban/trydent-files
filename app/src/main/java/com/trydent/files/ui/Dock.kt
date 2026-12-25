package com.trydent.files.ui

import android.os.Build
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.WebAsset
import androidx.compose.material.icons.rounded.ViewSidebar
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.trydent.files.ui.components.Tip
import kotlin.math.PI
import kotlin.math.sin

/**
 * The tabs as a floating dock, after the LSPosed manager's. Folded it is a pill along the bottom
 * ([BottomDock]); unfolded ([WideDock]) it is either a pill across the top or a card down the
 * right side, and a button moves it between the two: the pill stretches into the card (or the
 * card shrinks back) on a spring while each tab slides from its place in the row to its place in
 * the column, and what's under the moving dock shows through it frosted.
 */
object Dock {
    /** The spring the dock moves on (and the highlight slides between tabs on): LSPosed's. */
    fun <T> motion() = spring<T>(dampingRatio = 0.8f, stiffness = 380f)

    /** Folded: the pill's height, and the room it keeps along the bottom above the system's inset. */
    val BottomHeight = 64.dp
    /**
     * The pill's bottom edge sits this far above the screen's (LSPosed's: about 24dp), or just above
     * the navigation bar when that is taller. With gestures the bar's inset is often 0 here.
     */
    val BottomLift = 24.dp
    fun bottomGap(navBar: Dp): Dp = maxOf(BottomLift, navBar + 8.dp)
    /** The room the dock covers along the bottom, past the navigation bar's own inset. */
    fun bottomRoom(navBar: Dp): Dp = bottomGap(navBar) - navBar + BottomHeight + 8.dp

    /** Unfolded, as a pill across the top. */
    val PillHeight = 56.dp
    /** Unfolded, as a card on the side. */
    val CardWidth = 88.dp
    /** Space between the dock and the window's edges. */
    val Margin = 8.dp
    /** The room the pill keeps across the top, under the status bar. */
    val TopRoom = PillHeight + Margin * 2

    internal val ChipHeight = 48.dp
    /** A tab in the card: icon over label. */
    internal val CardChipHeight = 64.dp
    internal val ChipGap = 4.dp
    internal val ActionSize = 48.dp
}

/** A button that rides along in the wide dock (search, one or two panes). Not [shown], it still holds its place. */
class DockAction(val icon: ImageVector, val label: String, val shown: Boolean = true, val onClick: () -> Unit)

@Composable
private fun dockColor() = MaterialTheme.colorScheme.surfaceContainer

@Composable
private fun highlightColor() = MaterialTheme.colorScheme.secondaryContainer

/** The folded dock: a pill of tabs, icon over label, with a highlight that slides to the one picked. */
@Composable
fun BottomDock(tabs: List<Tab>, selected: Tab, onSelect: (Tab) -> Unit, modifier: Modifier = Modifier) {
    val itemWidth = 80.dp
    val index = tabs.indexOf(selected).coerceAtLeast(0)
    val at by animateFloatAsState(index.toFloat(), Dock.motion(), label = "dock highlight")
    val shape = RoundedCornerShape(50)
    Box(
        modifier
            .height(Dock.BottomHeight)
            .shadow(6.dp, shape)
            .clip(shape)
            .background(dockColor())
            // The screens run on underneath: a touch on the dock's edge doesn't reach them.
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .padding(4.dp),
    ) {
        Box(
            Modifier
                .offset { IntOffset((itemWidth * at).roundToPx(), 0) }
                .width(itemWidth)
                .fillMaxHeight()
                .clip(shape)
                .background(highlightColor()),
        )
        Row {
            tabs.forEach { t ->
                val on = t == selected
                Column(
                    Modifier
                        .width(itemWidth)
                        .fillMaxHeight()
                        .clip(shape)
                        .clickable(role = Role.Tab) { onSelect(t) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    val tint = if (on) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                    Icon(if (on) t.selectedIcon else t.icon, null, tint = tint, modifier = Modifier.size(24.dp))
                    Text(t.label, style = MaterialTheme.typography.labelMedium, color = tint, maxLines = 1)
                }
            }
        }
    }
}

/**
 * The unfolded dock. It takes the whole window but only draws (and only takes touches on) the dock
 * itself, which [progress] places: 0 is the pill across the top, 1 the card down the right side,
 * in between the one turning into the other. [backdrop] holds the screens as drawn this frame
 * (placed at [backdropOrigin]), for the frosted look while the dock moves over them.
 */
@Composable
fun WideDock(
    progress: () -> Float,
    side: Boolean,
    tabs: List<Tab>,
    selected: Tab,
    onSelect: (Tab) -> Unit,
    actions: List<DockAction>,
    /** A short window: the card's buttons go two to a row, and its tabs shrink to fit. */
    compact: Boolean,
    onToggle: (() -> Unit)?,
    card: IntRect,
    pillTop: Int,
    backdrop: GraphicsLayer?,
    backdropOrigin: () -> IntOffset,
) {
    val index = tabs.indexOf(selected).coerceAtLeast(0)
    val at by animateFloatAsState(index.toFloat(), Dock.motion(), label = "dock highlight")
    val blurLayer = rememberGraphicsLayer()
    // Where the dock's body was placed last, for lining the frosted backdrop up under it.
    val placedAt = remember { IntArray(2) }
    val surface = dockColor()
    val highlight = highlightColor()
    val toggle = onToggle?.let {
        DockAction(
            if (side) Icons.Rounded.WebAsset else Icons.Rounded.ViewSidebar,
            if (side) "Move the tabs to the top" else "Move the tabs to the side",
            onClick = it,
        )
    }
    val buttons = actions + listOfNotNull(toggle)

    Layout(
        contents = listOf(
            { DockSurface(progress, surface, blurLayer, backdrop) { backdropOrigin().let { o -> IntOffset(o.x - placedAt[0], o.y - placedAt[1]) } } },
            {
                // Fully round in the pill; a softer rounded tile in the card.
                Box(Modifier.drawBehind {
                    val r = androidx.compose.ui.util.lerp(size.height / 2, 20.dp.toPx(), progress().coerceIn(0f, 1f))
                    drawRoundRect(highlight, cornerRadius = CornerRadius(r))
                })
            },
            {
                tabs.forEach { t ->
                    DockChip(t, t == selected, progress, onClick = { onSelect(t) })
                }
            },
            {
                buttons.forEach { b ->
                    // A button that doesn't apply here keeps its place, faded out, so the dock never changes size under the finger.
                    val alpha by animateFloatAsState(if (b.shown) 1f else 0f, label = "dock button")
                    if (!b.shown && alpha == 0f) Box(Modifier) else Tip(if (b.shown) b.label else null) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .alpha(alpha)
                                .clip(RoundedCornerShape(50))
                                .clickable(enabled = b.shown, onClick = b.onClick, role = Role.Button),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(b.icon, b.label, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            },
        ),
    ) { (surfaceM, highlightM, chipsM, buttonsM), c ->
        val w = c.maxWidth
        val t = progress()
        val chipH = Dock.ChipHeight.roundToPx()
        val gap = Dock.ChipGap.roundToPx()
        val btn = Dock.ActionSize.roundToPx()
        val pad = ((Dock.PillHeight - Dock.ChipHeight) / 2).roundToPx()
        val inner = Dock.Margin.roundToPx()

        // The pill: tabs at their own width, then the buttons, centred across the top.
        val chipW = chipsM.map { it.maxIntrinsicWidth(chipH) }
        val pillW = pad * 2 + chipW.sum() + gap * (chipW.size - 1).coerceAtLeast(0) +
            (if (buttonsM.isEmpty()) 0 else inner + btn * buttonsM.size)
        val pillH = Dock.PillHeight.roundToPx()
        val pill = IntRect(IntOffset(((w - pillW) / 2).coerceAtLeast(0), pillTop), androidx.compose.ui.unit.IntSize(pillW, pillH))
        val pillChips = ArrayList<IntRect>()
        var x = pill.left + pad
        chipW.forEach { cw -> pillChips += IntRect(x, pill.top + pad, x + cw, pill.top + pad + chipH); x += cw + gap }
        x += inner - gap
        val pillButtons = buttonsM.indices.map { i -> IntRect(x + btn * i, pill.top + pad, x + btn * (i + 1), pill.top + pad + chipH) }

        // The card: the buttons in a row at the top, ending at the right; the tabs full-width in a
        // column, centred on the card's height (in thumb reach) unless that would run into the buttons.
        // The card is narrow: the buttons stack down its top (the dock's own button first, nearest
        // the corner it sits in as a pill), the tabs below, icon over label, centred on the card's
        // height (in thumb reach) unless that would run into the buttons.
        val cardChipW = card.width - inner * 2
        val perRow = if (compact) 2 else 1
        val headerBottom = card.top + inner + btn * ((buttonsM.size + perRow - 1) / perRow)
        val tabRoom = card.bottom - inner - (headerBottom + inner * 2) - gap * (chipW.size - 1)
        val cardChipH = Dock.CardChipHeight.roundToPx().let { full ->
            if (compact && chipW.isNotEmpty()) (tabRoom / chipW.size).coerceIn(Dock.ChipHeight.roundToPx(), full) else full
        }
        val column = cardChipH * chipW.size + gap * (chipW.size - 1).coerceAtLeast(0)
        val columnTop = maxOf(card.top + (card.height - column) / 2, headerBottom + inner * 2)
        val cardChips = chipW.indices.map { i ->
            val y = columnTop + (cardChipH + gap) * i
            IntRect(card.left + inner, y, card.left + inner + cardChipW, y + cardChipH)
        }
        val btnLeft = card.left + (card.width - btn) / 2
        val cardButtons = buttonsM.indices.map { i ->
            if (compact && buttonsM.size > 1) {
                val half = (card.width - inner) / 2
                val left = card.left + inner / 2 + half * (i % 2)
                val y = card.top + inner + btn * (i / 2)
                IntRect(left, y, left + half, y + btn)
            } else {
                val y = card.top + inner + btn * (buttonsM.size - 1 - i)
                IntRect(btnLeft, y, btnLeft + btn, y + btn)
            }
        }

        fun mix(a: IntRect, b: IntRect) = IntRect(
            lerp(a.left, b.left, t), lerp(a.top, b.top, t), lerp(a.right, b.right, t), lerp(a.bottom, b.bottom, t),
        )
        fun Constraints.of(r: IntRect) = Constraints.fixed(r.width.coerceAtLeast(0), r.height.coerceAtLeast(0))

        val box = mix(pill, card)
        val chips = chipsM.mapIndexed { i, m -> mix(pillChips[i], cardChips[i]).let { r -> r to m.measure(c.of(r)) } }
        val buttonsP = buttonsM.mapIndexed { i, m -> mix(pillButtons[i], cardButtons[i]).let { r -> r to m.measure(c.of(r)) } }
        // The highlight sits between the two tabs it is sliding between.
        val hl = if (chips.isEmpty()) null else {
            val lo = at.toInt().coerceIn(0, chips.lastIndex)
            val hi = (lo + 1).coerceAtMost(chips.lastIndex)
            val f = (at - lo).coerceIn(0f, 1f)
            val a = chips[lo].first
            val b = chips[hi].first
            IntRect(lerp(a.left, b.left, f), lerp(a.top, b.top, f), lerp(a.right, b.right, f), lerp(a.bottom, b.bottom, f))
        }
        val surfaceP = surfaceM.first().measure(c.of(box))
        val hlP = hl?.let { highlightM.first().measure(c.of(it)) }

        layout(w, c.maxHeight) {
            placedAt[0] = box.left; placedAt[1] = box.top
            surfaceP.place(box.left, box.top)
            hlP?.place(hl.left, hl.top)
            chips.forEach { (r, p) -> p.place(r.left, r.top) }
            buttonsP.forEach { (r, p) -> p.place(r.left, r.top) }
        }
    }
}

/**
 * The dock's own body. Settled, an opaque rounded card with a soft shadow; moving, it thins a little and
 * what's under it shows through blurred (Android 12 and up), the way LSPosed's dock frosts as it moves.
 */
@Composable
private fun DockSurface(
    progress: () -> Float,
    color: Color,
    blurLayer: GraphicsLayer,
    backdrop: GraphicsLayer?,
    backdropOrigin: () -> IntOffset,
) {
    val radius = Dock.PillHeight / 2
    val shape = RoundedCornerShape(radius)
    val canBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && backdrop != null
    Box(
        Modifier
            .shadow(6.dp, shape)
            .drawBehind {
                // 0 settled, 1 halfway: how far into the move the dock is.
                val moving = sin(progress().coerceIn(0f, 1f) * PI).toFloat()
                val r = radius.toPx()
                if (moving > 0.01f && canBlur) {
                    val blur = 24.dp.toPx() * moving
                    blurLayer.renderEffect = BlurEffect(blur, blur, TileMode.Clamp)
                    blurLayer.record { drawLayer(backdrop!!) }
                    val outline = Path().apply {
                        addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, size.width, size.height, CornerRadius(r)))
                    }
                    clipPath(outline) {
                        // The screens' origin, as seen from this dock's corner.
                        val o = backdropOrigin()
                        translate(o.x.toFloat(), o.y.toFloat()) { drawLayer(blurLayer) }
                    }
                }
                drawRoundRect(color.copy(alpha = 1f - 0.3f * moving), size = Size(size.width, size.height), cornerRadius = CornerRadius(r))
            },
    )
}

/**
 * A tab in the wide dock. In the pill its label sits beside the icon; in the card, under it. On the
 * way between, both slide from one arrangement to the other (and the label's size with them).
 */
@Composable
private fun DockChip(tab: Tab, selected: Boolean, progress: () -> Float, onClick: () -> Unit) {
    val tint = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    val t = progress().coerceIn(0f, 1f)
    val style = androidx.compose.ui.text.lerp(MaterialTheme.typography.labelLarge, MaterialTheme.typography.labelMedium, t)
    Layout(
        content = {
            Icon(if (selected) tab.selectedIcon else tab.icon, null, tint = tint, modifier = Modifier.size(24.dp))
            Text(tab.label, style = style, color = tint, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
        },
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(),
                role = Role.Tab,
                onClick = onClick,
            ),
        measurePolicy = ChipPolicy(t),
    )
}

private val ChipSide = 16.dp
private val ChipIconGap = 10.dp
private val ChipStackGap = 4.dp

private class ChipPolicy(val t: Float) : androidx.compose.ui.layout.MeasurePolicy {
    override fun androidx.compose.ui.layout.MeasureScope.measure(
        measurables: List<androidx.compose.ui.layout.Measurable>,
        constraints: Constraints,
    ): androidx.compose.ui.layout.MeasureResult {
        val icon = measurables[0].measure(Constraints())
        val label = measurables[1].measure(Constraints(maxWidth = constraints.maxWidth))
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        // Beside: icon then label, from the start. Under: both centred, as one block.
        val rowIconX = ChipSide.roundToPx()
        val rowIconY = (h - icon.height) / 2
        val rowLabelX = rowIconX + icon.width + ChipIconGap.roundToPx()
        val rowLabelY = (h - label.height) / 2
        val block = icon.height + ChipStackGap.roundToPx() + label.height
        val colIconX = (w - icon.width) / 2
        val colIconY = (h - block) / 2
        val colLabelX = (w - label.width) / 2
        val colLabelY = colIconY + icon.height + ChipStackGap.roundToPx()
        return layout(w, h) {
            icon.place(lerp(rowIconX, colIconX, t), lerp(rowIconY, colIconY, t))
            label.place(lerp(rowLabelX, colLabelX, t), lerp(rowLabelY, colLabelY, t))
        }
    }

    // The pill sizes each tab by this: its width with the label beside the icon.
    override fun androidx.compose.ui.layout.IntrinsicMeasureScope.maxIntrinsicWidth(
        measurables: List<androidx.compose.ui.layout.IntrinsicMeasurable>,
        height: Int,
    ): Int = ChipSide.roundToPx() * 2 + measurables[0].maxIntrinsicWidth(height) + ChipIconGap.roundToPx() +
        measurables[1].maxIntrinsicWidth(height)
}
