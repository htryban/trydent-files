package com.trydent.files.ui.viewer

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateLeft
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlin.math.roundToInt
import com.trydent.files.BuildConfig
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.image.EditException
import com.trydent.files.core.image.EditSpec
import com.trydent.files.core.image.ImageEditor
import com.trydent.files.core.image.PhotoSaver
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.ui.components.TipIconButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Debug builds only: lets the lead drive the editor over `adb` without taps (see AppRoot's debug routes). */
object EditorDebug {
    /** Opens the editor for the viewer's current picture; set by the viewer while it's open. */
    var openCurrent: (() -> Unit)? = null
    /** Acts on the open editor: "rotate", "crop:l,t,r,b", "save:copy", "save:replace". */
    var command: ((String) -> Unit)? = null
}

/** The picture the editor works on: the viewer's item and the readable file behind it. */
class EditTarget(val item: FileItem, val file: File)

private sealed interface Aspect {
    data object Free : Aspect
    data object Original : Aspect
    data class Fixed(val w: Int, val h: Int) : Aspect
}

private enum class Handle { TopLeft, TopRight, BottomLeft, BottomRight, Left, Top, Right, Bottom, Move }

/**
 * The crop frame and the turn of the picture. The frame is kept as fractions of the turned
 * picture, so a turn only has to move its numbers; screen positions are worked out from the
 * space the picture is fitted into.
 */
@Stable
private class EditState(private val realW: Int, private val realH: Int) {
    var turns by mutableIntStateOf(0)
    var aspect by mutableStateOf<Aspect>(Aspect.Free)
    var crop by mutableStateOf(FULL)
    var dragging by mutableStateOf(false)
    var area by mutableStateOf(Size.Zero)
    var density = 1f
    val angle = Animatable(0f)

    private val odd get() = turns and 1 == 1
    val rotW get() = if (odd) realH else realW
    val rotH get() = if (odd) realW else realH

    val changed get() = turns % 4 != 0 || crop.left > 0.0005f || crop.top > 0.0005f || crop.right < 0.9995f || crop.bottom < 0.9995f
    val animating get() = abs(angle.value - turns * 90f) > 0.5f

    private val pad get() = 28f * density

    /** Screen pixels per real picture pixel once the (turned) picture is fitted into the space. */
    private val fit get() = min((area.width - 2 * pad) / rotW, (area.height - 2 * pad) / rotH).coerceAtLeast(0.001f)

    fun imageRect(): Rect {
        val w = rotW * fit
        val h = rotH * fit
        return Rect((area.width - w) / 2, (area.height - h) / 2, (area.width + w) / 2, (area.height + h) / 2)
    }

    /** The scale to draw with while the picture turns: the box around the tilted picture has to fit. */
    fun drawScale(degrees: Float): Float {
        val r = Math.toRadians(degrees.toDouble())
        val c = abs(cos(r)).toFloat()
        val s = abs(sin(r)).toFloat()
        val bw = realW * c + realH * s
        val bh = realW * s + realH * c
        return min((area.width - 2 * pad) / bw, (area.height - 2 * pad) / bh).coerceAtLeast(0.001f)
    }

    fun frameRect(): Rect {
        val img = imageRect()
        return Rect(
            img.left + crop.left * img.width, img.top + crop.top * img.height,
            img.left + crop.right * img.width, img.top + crop.bottom * img.height,
        )
    }

    private fun ratio(): Float? = when (val a = aspect) {
        Aspect.Free -> null
        Aspect.Original -> rotW.toFloat() / rotH
        is Aspect.Fixed -> a.w.toFloat() / a.h
    }

    val locked get() = aspect != Aspect.Free

    fun rotate(clockwise: Boolean) {
        val o = crop
        // The frame stays on the same part of the picture as the picture turns under it.
        crop = if (clockwise) Rect(1 - o.bottom, o.left, 1 - o.top, o.right) else Rect(o.top, 1 - o.right, o.bottom, 1 - o.left)
        turns += if (clockwise) 1 else -1
        (aspect as? Aspect.Fixed)?.let { aspect = Aspect.Fixed(it.h, it.w) }
    }

    fun reset() {
        turns = 0
        crop = FULL
        aspect = Aspect.Free
    }

    /** The largest frame of the ratio that fits, around the old frame's center. */
    fun pick(a: Aspect) {
        aspect = a
        val r = ratio() ?: return
        val rw = rotW.toFloat()
        val rh = rotH.toFloat()
        val (w, h) = if (rw / rh > r) (rh * r) to rh else rw to (rw / r)
        val fw = w / rw
        val fh = h / rh
        val c = crop.center
        val cx = c.x.coerceIn(fw / 2, 1 - fw / 2)
        val cy = c.y.coerceIn(fh / 2, 1 - fh / 2)
        crop = Rect(cx - fw / 2, cy - fh / 2, cx + fw / 2, cy + fh / 2)
    }

    fun spec() = EditSpec(turns, crop.takeIf { it != FULL }?.let { android.graphics.RectF(it.left, it.top, it.right, it.bottom) })

    // Dragging. Handles are found where the finger lands; the move is then the finger's travel since.

    private var start = Rect.Zero
    private var from = Offset.Zero
    private var held: Handle? = null

    fun grab(p: Offset): Boolean {
        if (animating || area == Size.Zero) return false
        val f = frameRect()
        val corner = 26f * density
        val edge = min(24f * density, min(f.width, f.height) / 3)
        val corners = listOf(
            Handle.TopLeft to f.topLeft, Handle.TopRight to f.topRight,
            Handle.BottomLeft to f.bottomLeft, Handle.BottomRight to f.bottomRight,
        )
        val near = corners.minBy { hypot(p.x - it.second.x, p.y - it.second.y) }
        held = when {
            hypot(p.x - near.second.x, p.y - near.second.y) <= corner * 1.3f -> near.first
            !locked && p.y in f.top - edge..f.bottom + edge && abs(p.x - f.left) <= edge -> Handle.Left
            !locked && p.y in f.top - edge..f.bottom + edge && abs(p.x - f.right) <= edge -> Handle.Right
            !locked && p.x in f.left - edge..f.right + edge && abs(p.y - f.top) <= edge -> Handle.Top
            !locked && p.x in f.left - edge..f.right + edge && abs(p.y - f.bottom) <= edge -> Handle.Bottom
            f.inflate(edge).contains(p) -> Handle.Move
            else -> null
        }
        start = f
        from = p
        return held != null
    }

    fun release() { held = null }

    fun dragTo(p: Offset) {
        val h = held ?: return
        val img = imageRect()
        val s = fit
        val d = p - from
        val minW = min(max(48f * density, 32f * s), img.width)
        val minH = min(max(48f * density, 32f * s), img.height)
        val f = start
        val result = when (h) {
            Handle.Move -> {
                val dx = d.x.coerceIn(img.left - f.left, img.right - f.right)
                val dy = d.y.coerceIn(img.top - f.top, img.bottom - f.bottom)
                f.translate(dx, dy)
            }
            Handle.TopLeft, Handle.TopRight, Handle.BottomLeft, Handle.BottomRight -> {
                val r = ratio()
                if (r == null) freeCorner(h, f, d, img, minW, minH) else lockedCorner(h, f, d, img, minW, minH, r)
            }
            else -> {
                var l = f.left; var t = f.top; var rr = f.right; var b = f.bottom
                when (h) {
                    Handle.Left -> l = (f.left + d.x).coerceIn(img.left, f.right - minW)
                    Handle.Right -> rr = (f.right + d.x).coerceIn(f.left + minW, img.right)
                    Handle.Top -> t = (f.top + d.y).coerceIn(img.top, f.bottom - minH)
                    else -> b = (f.bottom + d.y).coerceIn(f.top + minH, img.bottom)
                }
                Rect(l, t, rr, b)
            }
        }
        crop = Rect(
            ((result.left - img.left) / img.width).coerceIn(0f, 1f), ((result.top - img.top) / img.height).coerceIn(0f, 1f),
            ((result.right - img.left) / img.width).coerceIn(0f, 1f), ((result.bottom - img.top) / img.height).coerceIn(0f, 1f),
        )
    }

    private fun freeCorner(h: Handle, f: Rect, d: Offset, img: Rect, minW: Float, minH: Float): Rect {
        var l = f.left; var t = f.top; var r = f.right; var b = f.bottom
        if (h == Handle.TopLeft || h == Handle.BottomLeft) l = (f.left + d.x).coerceIn(img.left, f.right - minW)
        else r = (f.right + d.x).coerceIn(f.left + minW, img.right)
        if (h == Handle.TopLeft || h == Handle.TopRight) t = (f.top + d.y).coerceIn(img.top, f.bottom - minH)
        else b = (f.bottom + d.y).coerceIn(f.top + minH, img.bottom)
        return Rect(l, t, r, b)
    }

    /** The opposite corner stays; the dragged one follows the finger along the frame's ratio. */
    private fun lockedCorner(h: Handle, f: Rect, d: Offset, img: Rect, minW: Float, minH: Float, ratio: Float): Rect {
        val left = h == Handle.TopLeft || h == Handle.BottomLeft
        val top = h == Handle.TopLeft || h == Handle.TopRight
        val ax = if (left) f.right else f.left
        val ay = if (top) f.bottom else f.top
        val qx = (if (left) f.left else f.right) + d.x
        val qy = (if (top) f.top else f.bottom) + d.y
        val sx = if (left) -1f else 1f
        val sy = if (top) -1f else 1f
        val maxW = min(if (left) ax - img.left else img.right - ax, (if (top) ay - img.top else img.bottom - ay) * ratio)
        var w = max(max(0f, sx * (qx - ax)), max(0f, sy * (qy - ay)) * ratio)
        w = min(max(w, max(minW, minH * ratio)), maxW)
        val hh = w / ratio
        val x2 = ax + sx * w
        val y2 = ay + sy * hh
        return Rect(min(ax, x2), min(ay, y2), max(ax, x2), max(ay, y2))
    }

    companion object {
        val FULL = Rect(0f, 0f, 1f, 1f)
    }
}

private fun Rect.inflate(by: Float) = Rect(left - by, top - by, right + by, bottom + by)

/**
 * Rotate and crop, over the whole window. [onSaved] gets the file as saved and whether it
 * replaced the original (otherwise it's a new copy next to it).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PhotoEditor(target: EditTarget, onClose: () -> Unit, onSaved: (FileItem, Boolean) -> Unit) {
    // Taps and drags must not fall through to the viewer underneath.
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) { detectTapGestures { } }
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        val loaded by produceState<Result<ImageEditor.Preview>?>(null, target.file) {
            value = try {
                Result.success(ImageEditor.preview(target.file))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            } catch (e: OutOfMemoryError) {
                Result.failure(EditException("This picture is too large to edit here"))
            }
        }
        val preview = loaded?.getOrNull()
        if (preview != null) {
            DisposableEffect(preview) { onDispose { preview.bitmap.recycle() } }
            EditorBody(target, preview, onClose, onSaved)
        } else {
            BackHandler(onBack = onClose)
            TipIconButton(Icons.Rounded.Close, "Cancel", onClick = onClose, tint = Color.White, modifier = Modifier.align(Alignment.TopStart))
            val failure = loaded?.exceptionOrNull()
            if (failure == null) LoadingIndicator(Modifier.align(Alignment.Center), color = Color.White)
            else Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Rounded.BrokenImage, null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(48.dp))
                Text(failure.message ?: "This picture can't be edited here", color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditorBody(target: EditTarget, preview: ImageEditor.Preview, onClose: () -> Unit, onSaved: (FileItem, Boolean) -> Unit) {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val st = remember(preview) { EditState(preview.realWidth, preview.realHeight) }
    st.density = LocalDensity.current.density
    var saving by remember { mutableStateOf(false) }
    var discarding by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    val plan = remember(target) { ImageEditor.plan(target.file, target.item.name) }

    LaunchedEffect(st.turns) { st.angle.animateTo(st.turns * 90f, tween(260)) }

    fun cancel() {
        if (saving) return
        if (st.changed) discarding = true else onClose()
    }
    BackHandler(onBack = ::cancel)

    fun save(asCopy: Boolean) {
        if (saving) return
        saving = true
        choosing = false
        val spec = st.spec()
        scope.launch {
            try {
                val fs = c.fileSystems[target.item.location]
                val saved = PhotoSaver.save(context, c.ops, fs, target.item, target.file, spec, asCopy)
                val copy = asCopy || !plan.canReplace
                c.ops.done(if (copy) "Saved a copy" else "Saved")
                onSaved(saved, !copy)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                c.ops.message("Couldn't save “${target.item.name}”: ${e.message ?: "unknown error"}")
            } catch (e: OutOfMemoryError) {
                c.ops.message("Couldn't save “${target.item.name}”: This picture is too large to edit here")
            } finally {
                saving = false
            }
        }
    }

    if (BuildConfig.DEBUG) {
        DisposableEffect(st) {
            EditorDebug.command = { cmd ->
                when {
                    cmd == "rotate" -> st.rotate(true)
                    cmd.startsWith("crop:") -> {
                        val v = cmd.removePrefix("crop:").split(',').mapNotNull { it.trim().toFloatOrNull() }
                        if (v.size == 4) { st.aspect = Aspect.Free; st.crop = Rect(v[0], v[1], v[2], v[3]) }
                    }
                    cmd == "save:copy" -> save(true)
                    cmd == "save:replace" -> save(false)
                }
            }
            onDispose { EditorDebug.command = null }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val landscape = maxWidth > maxHeight
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                TipIconButton(Icons.Rounded.Close, "Cancel", onClick = ::cancel, tint = Color.White)
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = { choosing = true },
                    enabled = st.changed && !saving,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White, contentColor = Color.Black,
                        disabledContainerColor = Color.White.copy(alpha = 0.12f), disabledContentColor = Color.White.copy(alpha = 0.4f),
                    ),
                    modifier = Modifier.padding(end = 8.dp),
                ) {
                    if (saving) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                    else Text("Save")
                }
            }
            if (landscape) {
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    CropArea(st, preview, Modifier.weight(1f).fillMaxSize())
                    Column(Modifier.width(232.dp).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp)) {
                        TurnRow(st)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { AspectChips(st) }
                    }
                }
            } else {
                CropArea(st, preview, Modifier.weight(1f).fillMaxWidth())
                Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                    TurnRow(st)
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) { AspectChips(st) }
                }
            }
        }
    }

    if (discarding) {
        AlertDialog(
            onDismissRequest = { discarding = false },
            icon = { Icon(Icons.Rounded.Edit, null) },
            title = { Text("Discard changes?") },
            confirmButton = { TextButton(onClick = { discarding = false; onClose() }) { Text("Discard", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { discarding = false }) { Text("Keep editing") } },
        )
    }
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text("Save changes") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (plan.canReplace) Text("Save a new picture next to the original, or replace the original. Replacing can't be undone.")
                    else plan.note?.let { Text("$it.") }
                }
            },
            confirmButton = { TextButton(onClick = { save(true) }) { Text("Save as copy") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { choosing = false }) { Text("Cancel") }
                    if (plan.canReplace) {
                        TextButton(onClick = { save(false) }) { Text("Replace original", color = MaterialTheme.colorScheme.error) }
                    }
                }
            },
        )
    }
}

@Composable
private fun TurnRow(st: EditState) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TipIconButton(Icons.AutoMirrored.Rounded.RotateLeft, "Rotate left", onClick = { st.rotate(false) }, tint = Color.White)
        TipIconButton(Icons.AutoMirrored.Rounded.RotateRight, "Rotate right", onClick = { st.rotate(true) }, tint = Color.White)
        Spacer(Modifier.weight(1f))
        TextButton(
            onClick = st::reset,
            enabled = st.changed,
            colors = ButtonDefaults.textButtonColors(contentColor = Color.White, disabledContentColor = Color.White.copy(alpha = 0.35f)),
        ) { Text("Reset") }
    }
}

@Composable
private fun AspectChips(st: EditState) {
    val choices = listOf(
        "Free" to Aspect.Free, "Original" to Aspect.Original, "Square" to Aspect.Fixed(1, 1),
        "4:3" to Aspect.Fixed(4, 3), "3:4" to Aspect.Fixed(3, 4), "16:9" to Aspect.Fixed(16, 9), "9:16" to Aspect.Fixed(9, 16),
    )
    for ((label, a) in choices) {
        val selected = st.aspect == a
        FilterChip(
            selected = selected,
            onClick = { st.pick(a) },
            label = { Text(label) },
            colors = FilterChipDefaults.filterChipColors(
                containerColor = Color.Transparent, labelColor = Color.White,
                selectedContainerColor = Color.White.copy(alpha = 0.22f), selectedLabelColor = Color.White,
            ),
            border = FilterChipDefaults.filterChipBorder(
                enabled = true, selected = selected,
                borderColor = Color.White.copy(alpha = 0.35f), selectedBorderColor = Color.White.copy(alpha = 0.8f),
            ),
        )
    }
}

/** The picture, fitted, with the crop frame over it. */
@Composable
private fun CropArea(st: EditState, preview: ImageEditor.Preview, modifier: Modifier) {
    Box(modifier) {
        CropCanvas(st, preview, Modifier.fillMaxSize())
        // The handles at the frame's sides are often near the screen edge, where a drag would be
        // taken as Back: keep the system's edge gestures off them. Small boxes that follow the
        // handles, so the excluded area stays within Android's limit (200dp per edge).
        if (!st.animating) {
            val half = 24.dp
            for (fx in listOf(0f, 1f)) for (fy in listOf(0f, 0.5f, 1f)) {
                Box(
                    Modifier
                        .offset {
                            val f = st.frameRect()
                            val r = half.roundToPx()
                            IntOffset((f.left + (f.right - f.left) * fx).roundToInt() - r, (f.top + (f.bottom - f.top) * fy).roundToInt() - r)
                        }
                        .size(half * 2)
                        .systemGestureExclusion(),
                )
            }
        }
    }
}

@Composable
private fun CropCanvas(st: EditState, preview: ImageEditor.Preview, modifier: Modifier) {
    val image = remember(preview) { preview.bitmap.asImageBitmap() }
    Canvas(
        modifier
            .onSizeChanged { st.area = it.toSize() }
            .pointerInput(st) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!st.grab(down.position)) return@awaitEachGesture
                    down.consume()
                    st.dragging = true
                    try {
                        drag(down.id) { change ->
                            st.dragTo(change.position)
                            change.consume()
                        }
                    } finally {
                        st.dragging = false
                        st.release()
                    }
                }
            },
    ) {
        val a = st.angle.value
        val s = st.drawScale(a)
        val sx = s * preview.realWidth / image.width
        val sy = s * preview.realHeight / image.height
        withTransform({
            translate(size.width / 2, size.height / 2)
            rotate(a, Offset.Zero)
            scale(sx, sy, Offset.Zero)
            translate(-image.width / 2f, -image.height / 2f)
        }) {
            drawImage(image, filterQuality = FilterQuality.Medium)
        }
        if (st.animating) return@Canvas
        val f = st.frameRect()
        clipPath(Path().apply { addRect(f) }, ClipOp.Difference) { drawRect(Color.Black.copy(alpha = 0.6f)) }
        drawRect(Color.White.copy(alpha = 0.9f), f.topLeft, f.size, style = Stroke(1.dp.toPx()))
        if (st.dragging) {
            val line = Color.White.copy(alpha = 0.5f)
            for (i in 1..2) {
                val x = f.left + f.width * i / 3
                val y = f.top + f.height * i / 3
                drawLine(line, Offset(x, f.top), Offset(x, f.bottom), 1.dp.toPx())
                drawLine(line, Offset(f.left, y), Offset(f.right, y), 1.dp.toPx())
            }
        }
        val th = 3.dp.toPx()
        val len = min(20.dp.toPx(), min(f.width, f.height) / 2.5f)
        val white = Color.White
        for ((cx, cy, sxn, syn) in listOf(
            listOf(f.left, f.top, 1f, 1f), listOf(f.right, f.top, -1f, 1f),
            listOf(f.left, f.bottom, 1f, -1f), listOf(f.right, f.bottom, -1f, -1f),
        )) {
            drawLine(white, Offset(cx, cy + syn * th / 2), Offset(cx + sxn * len, cy + syn * th / 2), th)
            drawLine(white, Offset(cx + sxn * th / 2, cy), Offset(cx + sxn * th / 2, cy + syn * len), th)
        }
        if (!st.locked) {
            val bar = 24.dp.toPx()
            if (f.width - 2 * len > bar) {
                val x = f.center.x
                drawLine(white, Offset(x - bar / 2, f.top + th / 2), Offset(x + bar / 2, f.top + th / 2), th)
                drawLine(white, Offset(x - bar / 2, f.bottom - th / 2), Offset(x + bar / 2, f.bottom - th / 2), th)
            }
            if (f.height - 2 * len > bar) {
                val y = f.center.y
                drawLine(white, Offset(f.left + th / 2, y - bar / 2), Offset(f.left + th / 2, y + bar / 2), th)
                drawLine(white, Offset(f.right - th / 2, y - bar / 2), Offset(f.right - th / 2, y + bar / 2), th)
            }
        }
    }
}
