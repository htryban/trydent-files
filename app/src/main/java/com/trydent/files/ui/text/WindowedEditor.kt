package com.trydent.files.ui.text

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.trydent.files.core.text.Lang
import com.trydent.files.ui.components.FastScrollbar
import com.trydent.files.ui.components.rememberFastScrollTarget
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

private const val WINDOW_KEY = "window"

/**
 * After the window moved (see [BigDoc.recentre]) its item starts at a guessed place: one line of [lineHeightPx]
 * per line, no wrapping. This asks for that now, so the first frame is about right, and has [WindowedLines]
 * fix it once the text is laid out so the line at [offset] sits at [y] px from the top of the list.
 */
fun BigDoc.jumpTo(list: LazyListState, lineHeightPx: Float, offset: Int, y: Int, focus: Boolean = false) {
    val est = ((lineAt(offset) - ws) * lineHeightPx - y).toInt()
    list.requestScrollToItem(ws, if (ws == 0) est.coerceAtLeast(0) else est)
    anchor = WindowAnchor(offset, y, focus, onlyIfHidden = false)
}

/** Shows the cursor at [offset] of the window, if it isn't on screen already, about [y] px from the top. */
fun BigDoc.reveal(offset: Int, y: Int) {
    anchor = WindowAnchor(offset, y, focus = false, onlyIfHidden = true)
}

/**
 * A big file while editing: the lines before the window as read-only rows, then the window as one
 * editable text, then the rows after it, all in one list that scrolls as a whole. Tapping a row moves the
 * window there ([onRowTap]). Lines always wrap here: panning the window sideways apart from its rows
 * would need a second scroll just for it.
 */
@Composable
fun WindowedLines(
    doc: BigDoc,
    lang: Lang?,
    prose: Boolean,
    query: String,
    matches: BigMatches,
    current: Int,
    state: LazyListState,
    focus: FocusRequester,
    /** A row outside the window was tapped: before the window or not, the line in that group, the column, the row's top in px. */
    onRowTap: (before: Boolean, row: Int, col: Int, y: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = rememberCodeColors()
    val style = codeTextStyle()
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val numberStyle = style.copy(color = colors.gutter, fontSize = 12.sp, textAlign = TextAlign.End)
    val d = doc.doc
    val ws = doc.ws
    val we = doc.we.coerceAtMost(d.lines)
    val wl = doc.windowLines
    val digits = (ws + wl + d.lines - we).toString().length.coerceAtLeast(2)
    val gutter = with(density) { (measurer.measure("0", numberStyle).size.width * digits).toDp() } + 14.dp
    val textLeft = with(density) { (gutter + 10.dp).toPx() }
    val nb = matches.before.size
    val ni = matches.inside.size
    val curBefore = if (current in 0 until nb) matches.before[current] else -1
    val curInside = if (current in nb until nb + ni) matches.inside[current - nb] else -1
    val curAfter = if (current >= nb + ni && current < matches.size) matches.after[current - nb - ni] else -1

    var winLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var focused by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val margin = with(density) { 28.dp.roundToPx() }

    // The window moved or a match was found in it: once its text is laid out, put the line where it was asked for.
    LaunchedEffect(doc.anchor) {
        val a = doc.anchor ?: return@LaunchedEffect
        val len = doc.field.text.length
        withTimeoutOrNull(3_000) { snapshotFlow { winLayout }.first { it != null && it.layoutInput.text.length == len } }
        withFrameNanos { }
        withFrameNanos { }
        val l = winLayout
        if (l != null) {
            val off = a.offset.coerceIn(0, l.layoutInput.text.length)
            val top = l.getCursorRect(off).top
            val item = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == WINDOW_KEY }
            val shown = a.onlyIfHidden && item != null && item.offset + top > margin &&
                item.offset + top < state.layoutInfo.viewportSize.height - margin * 2
            if (!shown) state.scrollToItem(doc.ws, (top - a.y).roundToInt())
        }
        if (a.focus) {
            runCatching { focus.requestFocus() }
            keyboard?.show()
        }
        doc.anchor = null
    }

    // Typing: keep the cursor on screen. The field asks for that itself, but it is cheap to be sure
    // (only moves if the cursor is outside the list, after the field had its go).
    LaunchedEffect(doc) {
        snapshotFlow { doc.field.selection.end to doc.field.text.length }.collectLatest { (end, _) ->
            delay(150)
            if (!focused || doc.anchor != null) return@collectLatest
            val l = winLayout ?: return@collectLatest
            val item = state.layoutInfo.visibleItemsInfo.firstOrNull { it.key == WINDOW_KEY } ?: return@collectLatest
            val r = l.getCursorRect(end.coerceIn(0, l.layoutInput.text.length))
            val top = item.offset + r.top
            val bottom = item.offset + r.bottom
            val view = state.layoutInfo.viewportSize.height - state.layoutInfo.afterContentPadding
            if (top < 0) state.scrollBy(top - margin) else if (bottom > view) state.scrollBy(bottom - view + margin)
        }
    }

    Box(modifier) {
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            items(ws) { i ->
                OutsideRow(
                    d, i, i + 1, lang, colors, style, numberStyle, gutter, textLeft, query, curBefore, matches.before,
                ) { col ->
                    val y = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == i }?.offset ?: 0
                    onRowTap(true, i, col, y)
                }
            }
            item(key = WINDOW_KEY) {
                WindowField(
                    doc, lang, prose, query, curInside, colors, style, numberStyle, gutter, focus,
                    onLayout = { winLayout = it },
                    onFocus = { focused = it },
                )
            }
            items((d.lines - we).coerceAtLeast(0)) { j ->
                val lines = ws + doc.windowLines
                OutsideRow(
                    d, we + j, lines + j + 1, lang, colors, style, numberStyle, gutter, textLeft, query, curAfter, matches.after,
                ) { col ->
                    val y = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == ws + 1 + j }?.offset ?: 0
                    onRowTap(false, j, col, y)
                }
            }
        }
        FastScrollbar(rememberFastScrollTarget(state), Modifier.align(androidx.compose.ui.Alignment.TopEnd)) { i ->
            val line = when {
                i <= ws -> i + 1
                else -> ws + doc.windowLines + (i - ws - 1) + 1
            }
            "Line ${"%,d".format(line)}"
        }
    }
}

/** One read-only line of the file; a tap on it moves the window there. */
@Composable
private fun OutsideRow(
    d: Doc,
    line: Int,
    number: Int,
    lang: Lang?,
    colors: CodeColors,
    style: TextStyle,
    numberStyle: TextStyle,
    gutter: androidx.compose.ui.unit.Dp,
    textLeft: Float,
    query: String,
    current: Int,
    matches: List<Int>,
    onTap: (col: Int) -> Unit,
) {
    val s = d.starts[line.coerceIn(0, d.lines - 1)]
    val e = d.lineEnd(line.coerceIn(0, d.lines - 1))
    val text = remember(d, line, lang, colors, query, current, matches) { styledLine(d.text, s, e, lang, colors, query, current, matches) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val tap by rememberUpdatedState(onTap)
    Row(
        Modifier.fillMaxWidth().pointerInput(Unit) {
            detectTapGestures { pos ->
                val l = layout
                tap(if (l == null) 0 else l.getOffsetForPosition(Offset((pos.x - textLeft).coerceAtLeast(0f), pos.y)))
            }
        },
    ) {
        Text("$number", style = numberStyle, modifier = Modifier.width(gutter).padding(end = 4.dp, top = 1.dp))
        Box(Modifier.weight(1f).padding(start = 10.dp, end = 12.dp).clipToBounds()) {
            Text(text, style = style, onTextLayout = { layout = it })
        }
    }
}

/** The window: a text field as tall as its text, with its own line numbers (from the window's first line). */
@Composable
private fun WindowField(
    doc: BigDoc,
    lang: Lang?,
    prose: Boolean,
    query: String,
    current: Int,
    colors: CodeColors,
    style: TextStyle,
    numberStyle: TextStyle,
    gutter: androidx.compose.ui.unit.Dp,
    focus: FocusRequester,
    onLayout: (TextLayoutResult) -> Unit,
    onFocus: (Boolean) -> Unit,
) {
    val highlighter = remember(lang, colors, query, current) { Highlighter(lang, colors, query, current) }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val measurer = rememberTextMeasurer(cacheSize = 512)
    val density = LocalDensity.current
    val first = doc.ws + 1
    val height = layout?.let { with(density) { it.size.height.toDp() } } ?: 0.dp
    Row(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .width(gutter)
                .height(height)
                .clipToBounds()
                .drawBehind {
                    val l = layout ?: return@drawBehind
                    val text = l.layoutInput.text
                    var n = first
                    for (v in 0 until l.lineCount) {
                        val off = l.getLineStart(v)
                        if (off > 0 && off <= text.length && text[off - 1] != '\n') continue
                        val r = measurer.measure("${n++}", numberStyle)
                        drawText(r, topLeft = Offset(size.width - r.size.width - 4.dp.toPx(), l.getLineBaseline(v) - r.firstBaseline))
                    }
                },
        )
        Box(Modifier.weight(1f).padding(start = 10.dp, end = 12.dp)) {
            BasicTextField(
                state = doc.field,
                modifier = Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { onFocus(it.isFocused) },
                textStyle = style,
                inputTransformation = if (prose) null else KeepIndent,
                outputTransformation = highlighter,
                lineLimits = TextFieldLineLimits.MultiLine(),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                // Never scrolls on its own: it is as tall as its text, inside the list.
                scrollState = rememberScrollState(),
                keyboardOptions = if (prose) KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
                else KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                onTextLayout = { result -> result()?.let { layout = it; onLayout(it) } },
            )
        }
    }
}
