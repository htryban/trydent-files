package com.trydent.files.ui.text

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.insert
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownTypography
import com.trydent.files.core.text.Lang
import com.trydent.files.core.text.Tok
import com.trydent.files.ui.components.FastScrollbar
import com.trydent.files.ui.components.rememberFastScrollTarget
import com.trydent.files.ui.theme.LocalDarkTheme
import kotlin.math.max

/** Longer texts skip syntax colors in the editor: restyling them on every key would lag. */
private const val HIGHLIGHT_LIMIT = 300_000
private const val MAX_SPANS = 40_000
/** Find stops counting here. */
const val MAX_MATCHES = 5_000

/** Syntax colors that read well on this theme's background. */
@Immutable
class CodeColors(private val styles: List<SpanStyle>, val match: Color, val current: Color, val gutter: Color) {
    fun style(t: Tok): SpanStyle = styles[t.ordinal]
}

@Composable
fun rememberCodeColors(): CodeColors {
    val dark = LocalDarkTheme.current
    val gutter = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
    val onSurface = MaterialTheme.colorScheme.onSurface
    return remember(dark, gutter, onSurface) {
        fun c(v: Long) = SpanStyle(color = Color(v))
        // Dark: soft pastels; light: deeper versions of the same hues.
        val keyword = if (dark) 0xFFC792EA else 0xFF7B1FA2
        val type = if (dark) 0xFFFFCB6B else 0xFF946200
        val function = if (dark) 0xFF82AAFF else 0xFF1556B8
        val string = if (dark) 0xFFC3E88D else 0xFF2E7D32
        val number = if (dark) 0xFFF78C6C else 0xFFC2410C
        val comment = if (dark) 0xFF8A95A5 else 0xFF6E7781
        val variable = if (dark) 0xFFF07178 else 0xFFC62828
        val key = if (dark) 0xFF89DDFF else 0xFF00737F
        // Log levels: grey, blue, green, amber, red, magenta-red; bold so they read down a column.
        fun level(v: Long) = SpanStyle(color = Color(v), fontWeight = FontWeight.Bold)
        val styles = Tok.entries.map { t ->
            when (t) {
                Tok.Keyword -> c(keyword)
                Tok.Type -> c(type)
                Tok.Function -> c(function)
                Tok.Str -> c(string)
                Tok.Number -> c(number)
                Tok.Comment -> c(comment)
                Tok.Variable -> c(variable)
                Tok.Key -> c(key)
                Tok.Tag -> c(variable)
                Tok.Meta -> c(type)
                Tok.Heading -> SpanStyle(color = Color(function), fontWeight = FontWeight.Bold)
                Tok.Bold -> SpanStyle(fontWeight = FontWeight.Bold)
                Tok.Italic -> SpanStyle(fontStyle = FontStyle.Italic)
                Tok.Code -> c(string)
                Tok.Link -> c(function)
                Tok.Quote -> c(comment)
                Tok.Added -> c(string)
                Tok.Removed -> c(variable)
                Tok.Error -> c(if (dark) 0xFFFF7A7A else 0xFFC62828)
                Tok.Warning -> c(type)
                Tok.LogVerbose -> level(if (dark) 0xFF9AA5B1 else 0xFF6B7280)
                Tok.LogDebug -> level(if (dark) 0xFF6CB6FF else 0xFF1D5FD0)
                Tok.LogInfo -> level(if (dark) 0xFF69DB7C else 0xFF1B7F37)
                Tok.LogWarn -> level(if (dark) 0xFFFFB74D else 0xFFB45309)
                Tok.LogError -> level(if (dark) 0xFFFF6B6B else 0xFFC62828)
                Tok.LogFatal -> level(if (dark) 0xFFFF5FA2 else 0xFFB0126A)
                Tok.LogDim -> SpanStyle(color = onSurface.copy(alpha = 0.72f))
                Tok.LogAddr -> SpanStyle(color = Color(number).copy(alpha = 0.72f))
                Tok.LogCrash -> level(if (dark) 0xFFFF7A7A else 0xFFC62828)
            }
        }
        CodeColors(
            styles,
            match = Color(0xFFFFD54F).copy(alpha = if (dark) 0.28f else 0.45f),
            current = Color(0xFFFF9800).copy(alpha = if (dark) 0.6f else 0.55f),
            gutter = gutter,
        )
    }
}

@Composable
fun codeTextStyle() = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 13.sp,
    lineHeight = 20.sp,
    // Untrimmed: a line on its own (a row of a long file) is as tall as a line inside a text field,
    // so an editing window among the rows doesn't open up the spacing.
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    color = MaterialTheme.colorScheme.onSurface,
)

/** Where [query] occurs in [text] (case ignored), at most [MAX_MATCHES] times. */
fun findAll(text: CharSequence, query: String): List<Int> {
    if (query.isEmpty()) return emptyList()
    val out = ArrayList<Int>()
    var i = 0
    while (out.size < MAX_MATCHES) {
        val at = text.indexOf(query, i, ignoreCase = true)
        if (at < 0) break
        out += at
        i = at + max(1, query.length)
    }
    return out
}

/** Index of the line holding [offset], given each line's start. */
fun lineOf(starts: IntArray, offset: Int): Int {
    val i = starts.binarySearch(offset)
    return if (i >= 0) i else (-i - 2).coerceAtLeast(0)
}

fun lineStarts(text: CharSequence): IntArray {
    var n = 1
    for (ch in text) if (ch == '\n') n++
    val out = IntArray(n)
    var k = 1
    for (i in text.indices) if (text[i] == '\n') out[k++] = i + 1
    return out
}

/** Colors the text by its language and marks find matches; the text itself is left alone. */
@OptIn(ExperimentalFoundationApi::class)
internal class Highlighter(
    private val lang: Lang?,
    private val colors: CodeColors,
    private val query: String,
    private val current: Int,
) : OutputTransformation {
    override fun TextFieldBuffer.transformOutput() {
        // One copy: the buffer's own CharSequence costs a call through its gap buffer per character,
        // which made the scanners several times slower (profiled on the phone).
        val text = asCharSequence().toString()
        val len = text.length
        if (lang != null && len <= HIGHLIGHT_LIMIT) {
            var n = 0
            lang.tokenize(text) { s, e, t ->
                if (n < MAX_SPANS && s < e && e <= len) {
                    addStyle(colors.style(t), s, e)
                    n++
                }
            }
        }
        if (query.isNotEmpty()) {
            for (m in findAll(text, query)) {
                val e = m + query.length
                if (e <= len) addStyle(SpanStyle(background = if (m == current) colors.current else colors.match), m, e)
            }
        }
    }
}

/** A new line starts with the same indent as the one before it. */
internal object KeepIndent : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        if (changes.changeCount != 1) return
        val range = changes.getRange(0)
        if (changes.getOriginalRange(0).length != 0 || range.length != 1) return
        val text = asCharSequence()
        if (text[range.start] != '\n') return
        var ls = range.start
        while (ls > 0 && text[ls - 1] != '\n') ls--
        var e = ls
        while (e < range.start && (text[e] == ' ' || text[e] == '\t')) e++
        if (e == ls) return
        val indent = text.subSequence(ls, e).toString()
        insert(range.end, indent)
        placeCursorBeforeCharAt(range.end + indent.length)
    }
}

/**
 * The text in an editable field: syntax colors, line numbers that scroll with it, and find
 * matches marked. [readOnly] for viewing: it still selects and copies.
 */
@Composable
fun CodeField(
    state: TextFieldState,
    readOnly: Boolean,
    lang: Lang?,
    prose: Boolean,
    wrap: Boolean,
    query: String,
    current: Int,
    scroll: ScrollState,
    /** Sideways, when lines don't wrap. */
    sideways: ScrollState,
    layout: TextLayoutResult?,
    onLayout: (TextLayoutResult) -> Unit,
    focus: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val colors = rememberCodeColors()
    val style = codeTextStyle()
    val highlighter = remember(lang, colors, query, current) { Highlighter(lang, colors, query, current) }
    BasicTextField(
        state = state,
        modifier = modifier.focusRequester(focus),
        readOnly = readOnly,
        textStyle = style,
        inputTransformation = if (prose) null else KeepIndent,
        outputTransformation = highlighter,
        lineLimits = TextFieldLineLimits.MultiLine(),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        scrollState = scroll,
        // Code: no autocorrect or capitals getting in the way.
        keyboardOptions = if (prose) KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
        else KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
        onTextLayout = { result -> result()?.let(onLayout) },
        decorator = { inner ->
            Row(Modifier.fillMaxSize()) {
                LineNumbers(layout, scroll, colors, style, Modifier.fillMaxHeight())
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(start = 10.dp, end = 12.dp)
                        .then(if (wrap) Modifier else Modifier.horizontalScroll(sideways)),
                ) { inner() }
            }
        },
    )
}

/** Numbers each line (not each wrapped row), lined up with the text as it scrolls. */
@Composable
private fun LineNumbers(layout: TextLayoutResult?, scroll: ScrollState, colors: CodeColors, style: TextStyle, modifier: Modifier) {
    val measurer = rememberTextMeasurer(cacheSize = 256)
    val numberStyle = style.copy(color = colors.gutter, fontSize = 12.sp)
    val starts = remember(layout) { layout?.let { lineStarts(it.layoutInput.text) } ?: intArrayOf(0) }
    val digits = starts.size.toString().length.coerceAtLeast(2)
    val charWidth = remember(numberStyle) { measurer.measure("0", numberStyle).size.width }
    val width = with(LocalDensity.current) { (charWidth * digits).toDp() } + 14.dp
    Box(
        modifier
            .width(width)
            .clipToBounds()
            .drawBehind {
                val l = layout ?: return@drawBehind
                val text = l.layoutInput.text
                val top = scroll.value
                val first = l.getLineForVerticalPosition(top.toFloat())
                val last = l.getLineForVerticalPosition(top + size.height)
                for (v in first..last) {
                    val off = l.getLineStart(v)
                    if (off > 0 && off <= text.length && text[off - 1] != '\n') continue
                    val n = lineOf(starts, off) + 1
                    val r = measurer.measure("$n", numberStyle)
                    drawText(r, topLeft = Offset(size.width - r.size.width - 4.dp.toPx(), l.getLineBaseline(v) - top - r.firstBaseline))
                }
            },
    )
}

/** One line of a large file, colored on its own (constructs spanning lines aren't followed). */
internal fun styledLine(text: String, start: Int, end: Int, lang: Lang?, colors: CodeColors, query: String, current: Int, matches: List<Int>): AnnotatedString =
    buildAnnotatedString {
        append(text, start, end)
        if (lang != null && end - start <= 20_000) {
            lang.tokenize(text, start, end) { s, e, t -> if (s < e) addStyle(colors.style(t), s - start, e - start) }
        }
        if (query.isNotEmpty()) {
            var i = matches.binarySearch(start).let { if (it < 0) -it - 1 else it }
            while (i < matches.size && matches[i] < end) {
                val m = matches[i]
                addStyle(SpanStyle(background = if (m == current) colors.current else colors.match), m - start, (m + query.length).coerceAtMost(end) - start)
                i++
            }
        }
    }

/**
 * A long text shown line by line (only the lines on screen are laid out), with a handle to get
 * through it fast. Lines may only grow at the end while the rest of a file loads.
 */
@Composable
fun LinesView(
    text: String,
    starts: IntArray,
    longest: Int,
    lang: Lang?,
    wrap: Boolean,
    query: String,
    current: Int,
    matches: List<Int>,
    state: LazyListState,
    modifier: Modifier = Modifier,
) {
    val colors = rememberCodeColors()
    val style = codeTextStyle()
    val measurer = rememberTextMeasurer()
    val numberStyle = style.copy(color = colors.gutter, fontSize = 12.sp, textAlign = TextAlign.End)
    val charWidth = remember(style) { measurer.measure("0", style).size.width.toFloat() }
    val digits = starts.size.toString().length.coerceAtLeast(2)
    val gutter = with(LocalDensity.current) { (measurer.measure("0", numberStyle).size.width * digits).toDp() } + 14.dp
    // Not wrapping: every line pans sideways together; the numbers stay put.
    var pan by remember { mutableFloatStateOf(0f) }
    val maxPan = longest.coerceAtMost(4000) * charWidth
    val panState = rememberScrollableState { d ->
        val old = pan
        pan = (pan - d).coerceIn(0f, maxPan)
        old - pan
    }
    // Not wrapping: pan to the current match, a little in from the left.
    val margin = with(LocalDensity.current) { 48.dp.toPx() }
    LaunchedEffect(current, wrap) {
        if (wrap || current < 0) return@LaunchedEffect
        val col = current - starts[lineOf(starts, current)]
        pan = (col * charWidth - margin).coerceIn(0f, maxPan)
    }
    Box(modifier) {
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize().then(if (wrap) Modifier else Modifier.scrollable(panState, Orientation.Horizontal)),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            items(starts.size) { i ->
                val s = starts[i]
                val e = if (i + 1 < starts.size) starts[i + 1] - 1 else text.length
                val line = remember(text, i, lang, colors, query, current, matches) { styledLine(text, s, e, lang, colors, query, current, matches) }
                Row(Modifier.fillMaxWidth()) {
                    Text("${i + 1}", style = numberStyle, modifier = Modifier.width(gutter).padding(end = 4.dp, top = 1.dp))
                    Box(Modifier.weight(1f).padding(start = 10.dp, end = 12.dp).clipToBounds()) {
                        if (wrap) Text(line, style = style)
                        else Text(
                            line,
                            style = style,
                            softWrap = false,
                            maxLines = 1,
                            modifier = Modifier.wrapContentWidth(Alignment.Start, unbounded = true).graphicsLayer { translationX = -pan },
                        )
                    }
                }
            }
        }
        FastScrollbar(rememberFastScrollTarget(state), Modifier.align(Alignment.TopEnd)) { i -> "Line ${"%,d".format(i + 1)}" }
    }
}

/** Markdown rendered: headings, lists, tables, code, links. [onLink] gets every link tapped. */
@Composable
/** [bottom]: room below the text; the viewer's default clears its floating buttons. */
fun MarkdownPreview(text: String, scroll: ScrollState, onLink: (String) -> Unit, modifier: Modifier = Modifier, bottom: Dp = 96.dp) {
    val handler = remember(onLink) {
        object : UriHandler {
            override fun openUri(uri: String) = onLink(uri)
        }
    }
    CompositionLocalProvider(LocalUriHandler provides handler) {
        // Headings a step down from the library's display sizes, which overwhelm a phone screen.
        val type = MaterialTheme.typography
        Markdown(
            text,
            typography = markdownTypography(
                h1 = type.headlineMedium,
                h2 = type.headlineSmall,
                h3 = type.titleLarge,
                h4 = type.titleMedium,
                h5 = type.titleSmall,
                h6 = type.labelLarge,
            ),
            modifier = modifier.verticalScroll(scroll).padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = bottom),
        )
    }
}
