package com.trydent.files.core.text

/** What a stretch of text is, for coloring. */
enum class Tok {
    Keyword, Type, Function, Str, Number, Comment, Variable, Key, Tag, Meta,
    Heading, Bold, Italic, Code, Link, Quote, Added, Removed, Error, Warning,
    /** Log levels (verbose to fatal), a dimmed message, a dimmed address, and a crash headline (bold error). */
    LogVerbose, LogDebug, LogInfo, LogWarn, LogError, LogFatal, LogDim, LogAddr, LogCrash,
}

fun interface TokenSink {
    fun emit(start: Int, end: Int, tok: Tok)
}

/** A language: its name for people, and how to find the colored parts of its text. */
abstract class Lang(val label: String) {
    /** Tokens in [from, to) of [s], in order. */
    abstract fun tokenize(s: CharSequence, from: Int, to: Int, out: TokenSink)
    fun tokenize(s: CharSequence, out: TokenSink) = tokenize(s, 0, s.length, out)
}

private fun CharSequence.lineEnd(i: Int, to: Int): Int {
    var j = i
    while (j < to && this[j] != '\n') j++
    return j
}

private fun isIdentStart(c: Char) = c.isLetter() || c == '_'
private fun isIdentPart(c: Char) = c.isLetterOrDigit() || c == '_'

/**
 * The common shape of most languages: comments, strings, numbers, keywords, and a few extras
 * (shell variables, annotations, function calls, JSON keys) switched on per language.
 */
class Generic(
    label: String,
    private val lineComments: List<String> = emptyList(),
    private val blockComments: List<Pair<String, String>> = emptyList(),
    private val quotes: String = "\"'",
    /** Quotes that take no backslash escapes (shell '...'). */
    private val rawQuotes: String = "",
    /** """...""" strings. */
    private val triple: Boolean = false,
    private val keywords: Set<String> = emptySet(),
    private val builtins: Set<String> = emptySet(),
    private val literals: Set<String> = emptySet(),
    private val ignoreCase: Boolean = false,
    /** Capitalized names are types. */
    private val types: Boolean = false,
    /** $name, ${...}, $(...), $1 are variables. */
    private val variables: Boolean = false,
    /** @Name (and @media in CSS) is an annotation. */
    private val annotations: Boolean = false,
    /** A comment starts only at a line start or after a space ("#" in shell, not "$#"). */
    private val commentAfterSpace: Boolean = false,
    /** A string or name followed by ':' is a key (JSON, CSS). */
    private val keysBeforeColon: Boolean = false,
    private val identKeys: Boolean = false,
    /** Lines starting with '#' are preprocessor lines (C). */
    private val preprocessor: Boolean = false,
    /** #fff colors are numbers (CSS). */
    private val hashColors: Boolean = false,
) : Lang(label) {

    override fun tokenize(s: CharSequence, from: Int, to: Int, out: TokenSink) {
        var i = from
        var lineStart = true
        outer@ while (i < to) {
            val c = s[i]
            if (c == '\n') { lineStart = true; i++; continue }
            if (c == ' ' || c == '\t') { i++; continue }
            val atLineStart = lineStart
            lineStart = false

            if (preprocessor && atLineStart && c == '#') {
                val e = s.lineEnd(i, to)
                out.emit(i, e, Tok.Meta)
                i = e
                continue
            }
            for ((open, close) in blockComments) {
                if (s.startsWith(open, i)) {
                    val e = s.indexOf(close, i + open.length).let { if (it < 0 || it >= to) to else it + close.length }
                    out.emit(i, e, Tok.Comment)
                    i = e
                    continue@outer
                }
            }
            for (lc in lineComments) {
                if (s.startsWith(lc, i, ignoreCase) && (!commentAfterSpace || i == from || s[i - 1].isWhitespace())) {
                    val e = s.lineEnd(i, to)
                    out.emit(i, e, Tok.Comment)
                    i = e
                    continue@outer
                }
            }
            if (c in quotes) {
                val e = stringEnd(s, i, to, c)
                out.emit(i, e, if (keysBeforeColon && nextNonSpace(s, e, to) == ':') Tok.Key else Tok.Str)
                i = e
                continue
            }
            if (variables && c == '$' && i + 1 < to) {
                val e = variableEnd(s, i, to)
                if (e > i + 1) {
                    out.emit(i, e, Tok.Variable)
                    i = e
                    continue
                }
            }
            if (annotations && c == '@' && i + 1 < to && isIdentStart(s[i + 1])) {
                var e = i + 1
                while (e < to && (isIdentPart(s[e]) || s[e] == '.' || s[e] == '-')) e++
                out.emit(i, e, Tok.Meta)
                i = e
                continue
            }
            if (hashColors && c == '#' && i + 1 < to && s[i + 1].isLetterOrDigit()) {
                var e = i + 1
                while (e < to && s[e].isLetterOrDigit()) e++
                out.emit(i, e, Tok.Number)
                i = e
                continue
            }
            if (c.isDigit() && (i == from || !isIdentPart(s[i - 1]))) {
                var e = i + 1
                while (e < to && (s[e].isLetterOrDigit() || s[e] == '_' || s[e] == '.' && e + 1 < to && s[e + 1].isDigit())) e++
                out.emit(i, e, Tok.Number)
                i = e
                continue
            }
            if (isIdentStart(c)) {
                var e = i + 1
                while (e < to && isIdentPart(s[e])) e++
                val word = s.subSequence(i, e).toString().let { if (ignoreCase) it.lowercase() else it }
                val tok = when {
                    word in keywords -> Tok.Keyword
                    word in literals -> Tok.Number
                    word in builtins -> Tok.Function
                    keysBeforeColon && identKeys && nextNonSpace(s, e, to) == ':' -> Tok.Key
                    e < to && s[e] == '(' -> Tok.Function
                    types && c.isUpperCase() && e - i > 1 -> Tok.Type
                    else -> null
                }
                if (tok != null) out.emit(i, e, tok)
                i = e
                continue
            }
            i++
        }
    }

    private fun nextNonSpace(s: CharSequence, from: Int, to: Int): Char? {
        var j = from
        while (j < to && (s[j] == ' ' || s[j] == '\t')) j++
        return if (j < to) s[j] else null
    }

    private fun stringEnd(s: CharSequence, start: Int, to: Int, q: Char): Int {
        if (triple && start + 2 < to && s[start + 1] == q && s[start + 2] == q) {
            val close = "$q$q$q"
            val e = s.indexOf(close, start + 3)
            return if (e < 0 || e >= to) to else e + 3
        }
        val raw = q in rawQuotes
        // Backticks and shell quotes span lines; the rest end at the line's end if unclosed.
        val multiline = q == '`' || variables
        var j = start + 1
        while (j < to) {
            val ch = s[j]
            if (ch == '\\' && !raw) { j += 2; continue }
            if (ch == q) return j + 1
            if (ch == '\n' && !multiline) return j
            j++
        }
        return to
    }

    private fun variableEnd(s: CharSequence, start: Int, to: Int): Int {
        val n = s[start + 1]
        return when {
            n == '{' || n == '(' -> {
                val close = if (n == '{') '}' else ')'
                var j = start + 2
                var depth = 1
                while (j < to && s[j] != '\n') {
                    if (s[j] == n) depth++
                    if (s[j] == close && --depth == 0) return j + 1
                    j++
                }
                j
            }
            isIdentStart(n) -> {
                var j = start + 2
                while (j < to && isIdentPart(s[j])) j++
                j
            }
            n.isDigit() || n in "@#?$!*-" -> start + 2
            else -> start + 1
        }
    }
}

/** Line by line: a key, then the rest as values (YAML, INI, properties, TOML). */
private class KeyValue(label: String, private val yaml: Boolean) : Lang(label) {
    private val values = Generic(
        "", lineComments = listOf("#"), commentAfterSpace = true,
        literals = setOf("true", "false", "null", "yes", "no", "on", "off", "~", "True", "False", "TRUE", "FALSE"),
    )

    override fun tokenize(s: CharSequence, from: Int, to: Int, out: TokenSink) {
        var ls = from
        while (ls < to) {
            val le = s.lineEnd(ls, to)
            line(s, ls, le, out)
            ls = le + 1
        }
    }

    private fun line(s: CharSequence, ls: Int, le: Int, out: TokenSink) {
        var j = ls
        while (j < le && (s[j] == ' ' || s[j] == '\t')) j++
        if (j >= le) return
        val c = s[j]
        if (c == '#' || c == ';' || !yaml && c == '!') { out.emit(j, le, Tok.Comment); return }
        if (yaml && (s.startsWith("---", ls) || s.startsWith("...", ls)) && j == ls) { out.emit(ls, le, Tok.Meta); return }
        if (!yaml && c == '[') {
            val e = s.indexOf(']', j).let { if (it < 0 || it >= le) le else it + 1 }
            out.emit(j, e, Tok.Type)
            values.tokenize(s, e, le, out)
            return
        }
        if (yaml && c == '-' && (j + 1 == le || s[j + 1] == ' ')) {
            out.emit(j, j + 1, Tok.Keyword)
            j++
            while (j < le && s[j] == ' ') j++
        }
        // The key ends at the first separator outside quotes.
        var k = j
        var quote: Char? = null
        var sep = -1
        while (k < le) {
            val ch = s[k]
            if (quote != null) { if (ch == quote) quote = null }
            else if (ch == '"' || ch == '\'') { if (k == j) quote = ch }
            else if (yaml && ch == ':' && (k + 1 == le || s[k + 1] == ' ')) { sep = k; break }
            else if (!yaml && (ch == '=' || ch == ':')) { sep = k; break }
            else if (yaml && ch == '#' && k > j && s[k - 1] == ' ') break
            k++
        }
        if (sep > j) {
            var ke = sep
            while (ke > j && s[ke - 1] == ' ') ke--
            out.emit(j, ke, Tok.Key)
            if (yaml) values.tokenize(s, sep + 1, le, out)
            else plainValue(s, sep + 1, le, out)
        } else {
            values.tokenize(s, j, le, out)
        }
    }

    /** Properties values are raw text: only numbers and true/false stand out. */
    private fun plainValue(s: CharSequence, from: Int, to: Int, out: TokenSink) {
        var a = from
        while (a < to && s[a] == ' ') a++
        var b = to
        while (b > a && s[b - 1] == ' ') b--
        if (a >= b) return
        val v = s.subSequence(a, b).toString()
        if (v.toDoubleOrNull() != null || v.lowercase() in setOf("true", "false")) out.emit(a, b, Tok.Number)
        else if (v.length >= 2 && (v[0] == '"' && v.last() == '"' || v[0] == '\'' && v.last() == '\'')) out.emit(a, b, Tok.Str)
    }
}

private class Markup(label: String) : Lang(label) {
    override fun tokenize(s: CharSequence, from: Int, to: Int, out: TokenSink) {
        var i = from
        while (i < to) {
            val c = s[i]
            if (c == '<') {
                fun until(close: String, tok: Tok): Int {
                    val e = s.indexOf(close, i).let { if (it < 0 || it >= to) to else it + close.length }
                    out.emit(i, e, tok)
                    return e
                }
                when {
                    s.startsWith("<!--", i) -> { i = until("-->", Tok.Comment); continue }
                    s.startsWith("<![CDATA[", i) -> { i = until("]]>", Tok.Str); continue }
                    s.startsWith("<?", i) -> { i = until("?>", Tok.Meta); continue }
                    s.startsWith("<!", i) -> { i = until(">", Tok.Meta); continue }
                }
                var j = i + 1
                if (j < to && s[j] == '/') j++
                if (j >= to || !(s[j].isLetter() || s[j] == '_')) { i++; continue }
                while (j < to && (s[j].isLetterOrDigit() || s[j] in ":_.-")) j++
                out.emit(i, j, Tok.Tag)
                // Attributes up to the tag's end.
                while (j < to && s[j] != '>' && s[j] != '<') {
                    val ch = s[j]
                    when {
                        ch == '"' || ch == '\'' -> {
                            val e = s.indexOf(ch, j + 1).let { if (it < 0 || it >= to) to else it + 1 }
                            out.emit(j, e, Tok.Str)
                            j = e
                        }
                        ch.isLetter() || ch == '_' -> {
                            var e = j + 1
                            while (e < to && (s[e].isLetterOrDigit() || s[e] in ":_.-")) e++
                            out.emit(j, e, Tok.Key)
                            j = e
                        }
                        ch == '/' && j + 1 < to && s[j + 1] == '>' -> { out.emit(j, j + 2, Tok.Tag); j += 2 }
                        else -> j++
                    }
                }
                if (j < to && s[j] == '>' && (j == 0 || s[j - 1] != '/')) { out.emit(j, j + 1, Tok.Tag); j++ }
                i = j
                continue
            }
            if (c == '&') {
                var e = i + 1
                while (e < to && e - i < 12 && (s[e].isLetterOrDigit() || s[e] == '#')) e++
                if (e < to && s[e] == ';') { out.emit(i, e + 1, Tok.Number); i = e + 1; continue }
            }
            i++
        }
    }
}

private object MarkdownSyntax : Lang("Markdown") {
    override fun tokenize(s: CharSequence, from: Int, to: Int, out: TokenSink) {
        var ls = from
        var fence: String? = null
        while (ls < to) {
            val le = s.lineEnd(ls, to)
            var j = ls
            while (j < le && j - ls < 4 && s[j] == ' ') j++
            val f = when {
                s.startsWith("```", j) -> "```"
                s.startsWith("~~~", j) -> "~~~"
                else -> null
            }
            when {
                fence != null -> { out.emit(ls, le, Tok.Code); if (f == fence) fence = null }
                f != null -> { out.emit(ls, le, Tok.Code); fence = f }
                j < le && s[j] == '#' && heading(s, j, le) -> out.emit(j, le, Tok.Heading)
                j < le && s[j] == '>' -> { out.emit(j, le, Tok.Quote) }
                rule(s, j, le) -> out.emit(j, le, Tok.Meta)
                else -> {
                    var k = j
                    if (k < le && s[k] in "-*+" && k + 1 < le && s[k + 1] == ' ') {
                        out.emit(k, k + 1, Tok.Keyword)
                        k += 2
                        if (s.startsWith("[ ]", k) || s.startsWith("[x]", k) || s.startsWith("[X]", k)) { out.emit(k, k + 3, Tok.Keyword); k += 3 }
                    } else {
                        var d = k
                        while (d < le && s[d].isDigit()) d++
                        if (d > k && d < le && (s[d] == '.' || s[d] == ')') && d + 1 < le && s[d + 1] == ' ') { out.emit(k, d + 1, Tok.Keyword); k = d + 1 }
                    }
                    inline(s, k, le, out)
                }
            }
            ls = le + 1
        }
    }

    private fun heading(s: CharSequence, j: Int, le: Int): Boolean {
        var k = j
        while (k < le && s[k] == '#') k++
        return k - j in 1..6 && (k == le || s[k] == ' ')
    }

    private fun rule(s: CharSequence, j: Int, le: Int): Boolean {
        if (j >= le || s[j] !in "-*_") return false
        val ch = s[j]
        var n = 0
        for (k in j until le) { if (s[k] == ch) n++ else if (s[k] != ' ') return false }
        return n >= 3
    }

    private fun inline(s: CharSequence, from: Int, to: Int, out: TokenSink) {
        var i = from
        while (i < to) {
            val c = s[i]
            when {
                c == '\\' -> { i += 2; continue }
                c == '`' -> {
                    var n = 0
                    while (i + n < to && s[i + n] == '`') n++
                    val close = "`".repeat(n)
                    val e = s.indexOf(close, i + n)
                    if (e in 0 until to) { out.emit(i, e + n, Tok.Code); i = e + n; continue }
                }
                (c == '*' || c == '_') && i + 1 < to && s[i + 1] == c -> {
                    val e = s.indexOf("$c$c", i + 2)
                    if (e in (i + 3) until to) { out.emit(i, e + 2, Tok.Bold); i = e + 2; continue }
                }
                (c == '*' || c == '_') && i + 1 < to && s[i + 1] != ' ' && (i == from || !s[i - 1].isLetterOrDigit()) -> {
                    var e = i + 1
                    while (e < to && s[e] != c) e++
                    if (e < to && e > i + 1 && s[e - 1] != ' ') { out.emit(i, e + 1, Tok.Italic); i = e + 1; continue }
                }
                c == '[' || c == '!' && i + 1 < to && s[i + 1] == '[' -> {
                    val open = if (c == '!') i + 1 else i
                    val close = s.indexOf(']', open)
                    if (close in 0 until to && close + 1 < to && s[close + 1] == '(') {
                        val end = s.indexOf(')', close)
                        if (end in 0 until to) {
                            out.emit(i, close + 1, Tok.Link)
                            out.emit(close + 1, end + 1, Tok.Comment)
                            i = end + 1
                            continue
                        }
                    }
                }
                c == '<' && (s.startsWith("<http", i) || s.startsWith("<mailto:", i)) -> {
                    val e = s.indexOf('>', i)
                    if (e in 0 until to) { out.emit(i, e + 1, Tok.Link); i = e + 1; continue }
                }
            }
            i++
        }
    }
}

private object DiffSyntax : Lang("Diff") {
    override fun tokenize(s: CharSequence, from: Int, to: Int, out: TokenSink) {
        var ls = from
        while (ls < to) {
            val le = s.lineEnd(ls, to)
            val tok = when {
                s.startsWith("+++", ls) || s.startsWith("---", ls) -> Tok.Meta
                s.startsWith("@@", ls) -> Tok.Keyword
                s.startsWith("+", ls) -> Tok.Added
                s.startsWith("-", ls) -> Tok.Removed
                s.startsWith("diff ", ls) || s.startsWith("index ", ls) -> Tok.Comment
                else -> null
            }
            if (tok != null && le > ls) out.emit(ls, le, tok)
            ls = le + 1
        }
    }
}

/**
 * Emits one line's tokens in order, tinting the gaps between them with [base] (the message of an error line).
 * Tokens of one kind that touch, or are only spaces apart, go out as one: an editor pays for every span on
 * every key (a stamp, pid and tid are one dim run, not three).
 */
private class LineOut(private val text: CharSequence, private val sink: TokenSink) {
    var pos = 0
    var base: Tok? = null
    private var ps = 0
    private var pe = 0
    private var pt: Tok? = null

    fun begin(p: Int) { pos = p; base = null }

    fun put(s: Int, e: Int, t: Tok) {
        val st = if (s < pos) pos else s
        if (st >= e) return
        val b = base
        if (b != null && st > pos) emit(pos, st, b)
        emit(st, e, t)
        pos = e
    }

    fun end(e: Int) {
        val b = base
        if (b != null && e > pos) emit(pos, e, b)
        if (e > pos) pos = e
    }

    private fun emit(s: Int, e: Int, t: Tok) {
        val p = pt
        if (p == t && s >= pe && spaces(pe, s)) { pe = e; return }
        if (p != null) sink.emit(ps, pe, p)
        ps = s; pe = e; pt = t
    }

    private fun spaces(a: Int, b: Int): Boolean {
        if (b - a > 8) return false
        for (i in a until b) if (text[i] != ' ') return false
        return true
    }

    /** Sends the last held token. */
    fun flush() {
        val p = pt ?: return
        sink.emit(ps, pe, p)
        pt = null
    }
}

/**
 * Logs: logcat (threadtime and brief), LSPosed, kernel and kmsg lines get a bold level, a tag, dimmed
 * stamps and a tinted message; tombstones, ANR traces, dropbox entries and Java stack traces get their
 * frames, registers and headers colored. Hand-written scanning, one linear pass per line.
 */
private object LogSyntax : Lang("Log") {
    private const val V = 0
    private const val D = 1
    private const val I = 2
    private const val W = 3
    private const val E = 4
    private const val F = 5
    private const val MONTHS = "JanFebMarAprMayJunJulAugSepOctNovDec"

    override fun tokenize(s: CharSequence, from: Int, to: Int, out: TokenSink) {
        val o = LineOut(s, out)
        var ls = from
        while (ls < to) {
            val le = s.lineEnd(ls, to)
            val end = if (le > ls && s[le - 1] == '\r') le - 1 else le
            if (end > ls) line(s, ls, end, o)
            ls = le + 1
        }
        o.flush()
    }

    /** True when the start of a file ([text]) looks like a log or a crash dump. */
    fun sniff(text: CharSequence): Boolean {
        val end = minOf(text.length, 16_384)
        var i = 0
        var total = 0
        var hits = 0
        var process = false
        var build = false
        while (i < end && total < 40) {
            val le = text.lineEnd(i, end)
            var t = i
            while (t < le && (text[t] == ' ' || text[t] == '\t' || text[t] == '\r')) t++
            if (t < le) {
                total++
                if (text.startsWith("*** *** ***", t) || text.startsWith("----- pid ", t)) return true
                if (t == i) {
                    if (text.startsWith("Process: ", t)) process = true
                    if (text.startsWith("Build: ", t) || text.startsWith("PID: ", t) || text.startsWith("Flags: ", t)) build = true
                    if (process && build) return true
                }
                if (looksLogLine(text, t, le)) hits++
            }
            i = le + 1
        }
        return total >= 2 && hits * 10 >= total * 6
    }

    private fun looksLogLine(s: CharSequence, t: Int, le: Int): Boolean {
        val c = s[t]
        if (c == '<') return kernelPrio(s, t, le) >= 0
        if (c == '[') {
            if (kmsgEnd(s, t, le) > 0) return true
            var p = t + 1
            while (p < le && s[p] == ' ') p++
            if (p < le && s[p].isDigit()) return stampEnd(s, p, le) > 0
            return p == t + 1 && p < le && s[p].isLetter() && indexOf(s, "]: [", p, minOf(le, p + 100)) > 0
        }
        if (c.isDigit() || c.isUpperCase()) {
            if (stampEnd(s, t, le) > 0) return true
            if (wordLevel(s, t, le) >= 0) return true
        }
        if (levelOf(c) >= 0 && t + 1 < le && s[t + 1] == '/') {
            var e = t + 2
            while (e < le && e - t < 60 && s[e] != '(' && s[e] != ':' && s[e] != ' ') e++
            return e < le && s[e] == '(' && e + 1 < le && s[e + 1].let { it == ' ' || it.isDigit() }
        }
        if (s.startsWith("at ", t)) return s[le - 1] == ')' && indexOf(s, "(", t, le) > 0
        if (s.startsWith("Caused by: ", t)) return true
        if (s.startsWith("... ", t)) return eq(s, le - 4, le, "more")
        if (c == '#') return s.startsWith(" pc ", t + 3)
        return s.startsWith("native: #", t)
    }

    // ---- small helpers ----

    private fun levelOf(c: Char): Int = when (c) {
        'V' -> V; 'D' -> D; 'I' -> I; 'W' -> W; 'E' -> E; 'F', 'A' -> F
        else -> -1
    }

    private fun levelTok(l: Int): Tok = when (l) {
        V -> Tok.LogVerbose; D -> Tok.LogDebug; I -> Tok.LogInfo; W -> Tok.LogWarn; E -> Tok.LogError
        else -> Tok.LogFatal
    }

    /** What an unmarked message of this level is tinted with. */
    private fun msgBase(l: Int): Tok? = when (l) {
        V -> Tok.Comment; D -> Tok.LogDim; W -> Tok.Warning; E, F -> Tok.Error
        else -> null
    }

    private fun digitsAt(s: CharSequence, p: Int, le: Int): Int {
        var j = p
        while (j < le && s[j] in '0'..'9') j++
        return j - p
    }

    private fun isHex(c: Char) = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

    private fun hexEnd(s: CharSequence, p: Int, le: Int): Int {
        var j = p
        while (j < le && isHex(s[j])) j++
        return j
    }

    private fun eq(s: CharSequence, a: Int, b: Int, w: String): Boolean {
        if (a < 0 || b - a != w.length) return false
        for (k in w.indices) if (s[a + k] != w[k]) return false
        return true
    }

    private fun indexOf(s: CharSequence, w: String, from: Int, to: Int): Int {
        var i = from
        while (i + w.length <= to) {
            if (s[i] == w[0] && s.startsWith(w, i)) return i
            i++
        }
        return -1
    }

    private fun skipSpaces(s: CharSequence, p: Int, le: Int): Int {
        var j = p
        while (j < le && s[j] == ' ') j++
        return j
    }

    /** A level word (ERROR, WARN, INFO...) at [p]: its length shl 4 or its level, else -1. */
    private fun wordLevel(s: CharSequence, p: Int, le: Int): Int {
        var j = p
        while (j < le && j - p < 9 && s[j] in 'A'..'Z') j++
        val n = j - p
        if (n < 3 || (j < le && (s[j].isLetterOrDigit() || s[j] == '_'))) return -1
        val l = when {
            eq(s, p, j, "ERROR") || eq(s, p, j, "ERR") || eq(s, p, j, "SEVERE") || eq(s, p, j, "CRITICAL") -> E
            eq(s, p, j, "FATAL") -> F
            eq(s, p, j, "WARN") || eq(s, p, j, "WARNING") -> W
            eq(s, p, j, "INFO") || eq(s, p, j, "NOTICE") -> I
            eq(s, p, j, "DEBUG") -> D
            eq(s, p, j, "TRACE") || eq(s, p, j, "VERBOSE") -> V
            else -> return -1
        }
        return (n shl 4) or l
    }

    /** End of a time hh:mm:ss[.fff][Z] at [p], or -1. */
    private fun timeEnd(s: CharSequence, p: Int, le: Int): Int {
        if (digitsAt(s, p, le) != 2 || p + 2 >= le || s[p + 2] != ':') return -1
        if (digitsAt(s, p + 3, le) != 2 || p + 5 >= le || s[p + 5] != ':') return -1
        if (digitsAt(s, p + 6, le) != 2) return -1
        var e = p + 8
        if (e + 1 < le && (s[e] == '.' || s[e] == ',') && s[e + 1] in '0'..'9') {
            e++
            while (e < le && s[e] in '0'..'9') e++
        }
        if (e < le && s[e] == 'Z') e++
        return e
    }

    /** End of a time stamp (logcat, ISO, syslog, plain time) at [p], or -1. */
    private fun stampEnd(s: CharSequence, p: Int, le: Int): Int {
        val d = digitsAt(s, p, le)
        if (d == 0) {
            if (s[p] !in 'A'..'Z' || p + 7 >= le) return -1
            var m = 0
            while (m < MONTHS.length && !(s[p] == MONTHS[m] && s[p + 1] == MONTHS[m + 1] && s[p + 2] == MONTHS[m + 2])) m += 3
            if (m >= MONTHS.length || s[p + 3] != ' ') return -1
            val q = skipSpaces(s, p + 3, le)
            val dd = digitsAt(s, q, le)
            if (dd !in 1..2 || q + dd >= le || s[q + dd] != ' ') return -1
            return timeEnd(s, q + dd + 1, le)
        }
        if (d == 2 && p + 2 < le && s[p + 2] == ':') return timeEnd(s, p, le)
        if (d != 2 && d != 4) return -1
        var q = p + d
        if (q >= le) return -1
        val sep = s[q]
        if (sep != '-' && sep != '/' && sep != '.') return -1
        if (digitsAt(s, q + 1, le) != 2) return -1
        q += 3
        if (q < le && s[q] == sep) {
            if (digitsAt(s, q + 1, le) != 2) return -1
            q += 3
        } else if (d != 2) return -1
        if (q >= le || (s[q] != ' ' && s[q] != 'T')) return -1
        return timeEnd(s, q + 1, le)
    }

    /** The priority of a kernel `<n>` prefix as a level, or -1. */
    private fun kernelPrio(s: CharSequence, t: Int, le: Int): Int {
        val d = digitsAt(s, t + 1, le)
        if (d !in 1..2 || t + 1 + d >= le || s[t + 1 + d] != '>') return -1
        val n = if (d == 1) s[t + 1] - '0' else (s[t + 1] - '0') * 10 + (s[t + 2] - '0')
        return when {
            n <= 2 -> F
            n == 3 -> E
            n == 4 -> W
            n <= 6 -> I
            else -> D
        }
    }

    /** End of a kmsg `[   2.047120]` stamp at [t], or -1. */
    private fun kmsgEnd(s: CharSequence, t: Int, le: Int): Int {
        var p = skipSpaces(s, t + 1, le)
        val d = digitsAt(s, p, le)
        if (d == 0 || p + d >= le || s[p + d] != '.') return -1
        p += d + 1
        val f = digitsAt(s, p, le)
        if (f == 0 || p + f >= le || s[p + f] != ']') return -1
        return p + f + 1
    }

    // ---- lines ----

    private fun line(s: CharSequence, ls: Int, le: Int, o: LineOut) {
        o.begin(ls)
        var t = ls
        while (t < le && (s[t] == ' ' || s[t] == '\t')) t++
        if (t >= le) return
        val c = s[t]
        val indented = t > ls
        if (!indented) {
            if (c == '<' && kernel(s, t, le, o)) return
            if (c == '[' && bracket(s, t, le, o)) return
        }
        if (c.isDigit() || c in 'A'..'Z') {
            val se = stampEnd(s, t, le)
            if (se > 0) { stamped(s, t, se, le, o); return }
        }
        if (!indented && levelOf(c) >= 0 && t + 1 < le && s[t + 1] == '/' && brief(s, t, le, o)) return
        if (crash(s, t, le, o, indented)) return
        val wl = if (c in 'A'..'Z') wordLevel(s, t, le) else -1
        if (wl >= 0) {
            val n = wl shr 4
            val l = wl and 15
            o.put(t, t + n, levelTok(l))
            message(s, t + n, le, o, l)
            return
        }
        message(s, t, le, o, -1)
    }

    /** The message part of a line: tinted by [level], or by the error and warning words when it is -1. */
    private fun message(s: CharSequence, from: Int, le: Int, o: LineOut, level: Int, colonKeys: Boolean = false) {
        if (from >= le) return
        if (o.pos < from) o.pos = from
        o.base = if (level >= 0) msgBase(level) else severity(s, from, le)
        body(s, from, le, o, colonKeys)
        o.end(le)
    }

    private fun severity(s: CharSequence, from: Int, le: Int): Tok? {
        var warn = false
        var i = from
        while (i < le) {
            if (!s[i].isLetter()) { i++; continue }
            var j = i + 1
            while (j < le && (s[j].isLetterOrDigit() || s[j] == '_')) j++
            val n = j - i
            if (n in 4..8) {
                if (eq(s, i, j, "ERROR") || eq(s, i, j, "FATAL") || eq(s, i, j, "FAILED") || eq(s, i, j, "FAILURE") ||
                    eq(s, i, j, "SEVERE") || eq(s, i, j, "CRITICAL") || eq(s, i, j, "Exception") || eq(s, i, j, "Error") ||
                    eq(s, i, j, "panic")
                ) return Tok.Error
                if (eq(s, i, j, "WARN") || eq(s, i, j, "WARNING") || eq(s, i, j, "Warning") || eq(s, i, j, "DEPRECATED")) warn = true
            }
            i = j
        }
        return if (warn) Tok.Warning else null
    }

    /** `tag: message`, the tag being what comes before the first ": " (at most 40 characters in). */
    private fun tagAndMessage(s: CharSequence, q: Int, le: Int, o: LineOut, level: Int) {
        var e = q
        while (e < le && e - q < 40 && !(s[e] == ':' && (e + 1 >= le || s[e + 1] == ' '))) e++
        if (e < le && e > q && s[e] == ':' && e - q < 40) {
            o.put(q, e, Tok.Key)
            o.put(e, e + 1, Tok.Comment)
            message(s, e + 1, le, o, level)
        } else message(s, q, le, o, level)
    }

    private fun kernel(s: CharSequence, t: Int, le: Int, o: LineOut): Boolean {
        val l = kernelPrio(s, t, le)
        if (l < 0) return false
        var q = s.indexOf('>', t)
        // Nearly every kernel line is <6> or <7>: those stay dim so warnings and errors stand out.
        o.put(t, q + 1, if (l >= W) levelTok(l) else Tok.Comment)
        q++
        if (q < le && s[q] == '[') {
            var e = q + 1
            while (e < le && e - q < 24 && s[e] != ']') e++
            if (e < le && s[e] == ']') { o.put(q, e + 1, Tok.Comment); q = e + 1 }
        }
        tagAndMessage(s, skipSpaces(s, q, le), le, o, l)
        return true
    }

    private fun bracket(s: CharSequence, t: Int, le: Int, o: LineOut): Boolean {
        val ke = kmsgEnd(s, t, le)
        if (ke > 0) {
            o.put(t, ke, Tok.Comment)
            tagAndMessage(s, skipSpaces(s, ke, le), le, o, -1)
            return true
        }
        val p = skipSpaces(s, t + 1, le)
        if (p >= le) return false
        if (s[p].isDigit()) {
            // LSPosed: [ 2026-12-06T01:21:43.281  uid:  pid:  tid I/tag ] message
            val se = stampEnd(s, p, le)
            if (se < 0) return false
            var k = se
            while (k < le && k - se < 80 && s[k] != ']' && !(s[k] == '/' && s[k - 1] in "VDIWEFA" && s[k - 2] == ' ')) k++
            if (k >= le || s[k] != '/') return false
            var close = k + 1
            while (close < le && close - k < 160 && s[close] != ']') close++
            if (close >= le || s[close] != ']') return false
            val l = levelOf(s[k - 1])
            o.put(t, k - 1, Tok.Comment)
            o.put(k - 1, k, levelTok(l))
            o.put(k, k + 1, Tok.Comment)
            var te = close
            while (te > k + 1 && s[te - 1] == ' ') te--
            o.put(k + 1, te, Tok.Key)
            o.put(te, close + 1, Tok.Comment)
            message(s, close + 1, le, o, l)
            return true
        }
        if (p == t + 1 && s[p].isLetter()) {
            // getprop: [ro.build.id]: [W3WBS36]
            val kc = indexOf(s, "]: [", p, minOf(le, p + 100))
            if (kc < 0) return false
            val ve = if (s[le - 1] == ']') le - 1 else le
            o.put(t, t + 1, Tok.Comment)
            o.put(t + 1, kc, Tok.Key)
            o.put(kc, kc + 4, Tok.Comment)
            o.put(kc + 4, ve, Tok.Str)
            o.put(ve, le, Tok.Comment)
            return true
        }
        return false
    }

    /** Logcat brief: `W/Tag( 123): message`. */
    private fun brief(s: CharSequence, t: Int, le: Int, o: LineOut): Boolean {
        var e = t + 2
        while (e < le && e - t < 62 && s[e] != '(' && s[e] != ':') e++
        if (e >= le || e == t + 2) return false
        val l = levelOf(s[t])
        if (s[e] == '(') {
            var close = e + 1
            while (close < le && close - e < 14 && s[close] != ')') close++
            if (close >= le || s[close] != ')' || close + 1 >= le || s[close + 1] != ':') return false
            o.put(t, t + 1, levelTok(l))
            o.put(t + 1, t + 2, Tok.Comment)
            o.put(t + 2, e, Tok.Key)
            o.put(e, close + 2, Tok.Comment)
            message(s, close + 2, le, o, l)
        } else {
            if (e + 1 < le && s[e + 1] != ' ') return false
            o.put(t, t + 1, levelTok(l))
            o.put(t + 1, t + 2, Tok.Comment)
            o.put(t + 2, e, Tok.Key)
            o.put(e, e + 1, Tok.Comment)
            message(s, e + 1, le, o, l)
        }
        return true
    }

    /** A line that starts with a time stamp: logcat threadtime, or ISO with a level word, or just the message. */
    private fun stamped(s: CharSequence, t: Int, se: Int, le: Int, o: LineOut) {
        o.put(t, se, Tok.Comment)
        val j = skipSpaces(s, se, le)
        var p = j
        var cols = 0
        while (true) {
            val d = digitsAt(s, p, le)
            if (d == 0 || p + d >= le || s[p + d] != ' ') break
            cols++
            p = skipSpaces(s, p + d, le)
        }
        if (cols >= 2 && p + 1 < le && levelOf(s[p]) >= 0 && s[p + 1] == ' ') {
            val l = levelOf(s[p])
            o.put(j, p, Tok.Comment)
            o.put(p, p + 1, levelTok(l))
            tagAndMessage(s, skipSpaces(s, p + 2, le), le, o, l)
            return
        }
        var w = j
        if (w < le && s[w] == '[') w++
        val wl = if (w < le) wordLevel(s, w, le) else -1
        if (wl >= 0) {
            val n = wl shr 4
            val l = wl and 15
            o.put(j, w, Tok.Comment)
            o.put(w, w + n, levelTok(l))
            var m = w + n
            if (m < le && s[m] == ']') { o.put(m, m + 1, Tok.Comment); m++ }
            message(s, m, le, o, l)
            return
        }
        message(s, j, le, o, -1)
    }

    // ---- crash dumps ----

    private fun isExceptionName(s: CharSequence, a: Int, b: Int): Boolean {
        var ls = a
        var dots = false
        for (k in a until b) if (s[k] == '.') { ls = k + 1; dots = true }
        if (ls >= b || !s[ls].isUpperCase()) return false
        val n = b - ls
        val ends = (n > 9 && eq(s, b - 9, b, "Exception")) || (n > 5 && eq(s, b - 5, b, "Error")) ||
            (n >= 9 && eq(s, b - 9, b, "Throwable"))
        return ends && (dots || n >= 11)
    }

    /** `pkg.SomeException: message` at [t]; true when it was one. */
    private fun exceptionLine(s: CharSequence, t: Int, le: Int, o: LineOut): Boolean {
        var e = t
        while (e < le && (s[e].isLetterOrDigit() || s[e] == '_' || s[e] == '.' || s[e] == '$')) e++
        if (e == t || !isExceptionName(s, t, e) || (e < le && s[e] != ':' && s[e] != ' ')) return false
        o.put(t, e, Tok.LogCrash)
        message(s, e, le, o, E)
        return true
    }

    /** End of the `Key` of a `Key: value` header line, or -1. */
    private fun keyEnd(s: CharSequence, t: Int, le: Int): Int {
        var k = t
        var spaces = 0
        while (k < le && k - t < 40) {
            val d = s[k]
            if (d == ':') break
            if (d == ' ') spaces++
            else if (!(d.isLetterOrDigit() || d == '_' || d == '-' || d == '.' || d == '/' || d == '(' || d == ')')) return -1
            k++
        }
        if (k >= le || k == t || s[k] != ':' || spaces > 3 || (k + 1 < le && s[k + 1] != ' ')) return -1
        return k
    }

    private fun crash(s: CharSequence, t: Int, le: Int, o: LineOut, indented: Boolean): Boolean {
        val c = s[t]
        if (c == '*' && s.startsWith("***", t)) { o.put(t, le, Tok.Heading); return true }
        if (c == '-' && s.startsWith("---", t)) { o.put(t, le, Tok.Heading); return true }
        if (c == '"' && !indented) {
            val q = s.indexOf('"', t + 1)
            if (q in 0 until le && (s.startsWith(" prio=", q + 1) || s.startsWith(" sysTid=", q + 1) || s.startsWith(" daemon prio=", q + 1))) {
                o.put(t, le, Tok.Heading)
                return true
            }
        }
        if (c == '.' && s.startsWith("... ", t) && eq(s, le - 4, le, "more")) { o.put(t, le, Tok.Comment); return true }
        if (c == '#' || c == 'n') if (nativeFrame(s, t, le, o)) return true
        if (c == 'a' && s.startsWith("at ", t) && javaFrame(s, t, le, o)) return true
        if (c == 's' && s.startsWith("signal ", t) && t + 7 < le && s[t + 7].isDigit()) {
            val q = s.indexOf(')', t)
            val e = if (q in 0 until le) q + 1 else le
            o.put(t, e, Tok.LogCrash)
            message(s, e, le, o, -1)
            return true
        }
        if (!indented) {
            if (c == 'A' && s.startsWith("Abort message:", t)) {
                o.put(t, t + 14, Tok.LogCrash)
                message(s, t + 14, le, o, E)
                return true
            }
            if ((c == 'b' && s.startsWith("backtrace:", t)) || (c == 'm' && (s.startsWith("memory map", t) || s.startsWith("memory near", t))) ||
                (c == 's' && s.startsWith("stack:", t)) || (c == 'o' && s.startsWith("open files:", t)) ||
                (c == 'D' && s.startsWith("DALVIK THREADS", t))
            ) { o.put(t, le, Tok.Heading); return true }
            if (c == 'p' && s.startsWith("pid: ", t)) { body(s, t, le, o, true); return true }
        }
        if (c.isLetter() && c.isLowerCase() && registers(s, t, le, o)) return true
        if (isHex(c) && hexDump(s, t, le, o)) return true
        if (c.isLetter() || c == '_') {
            if (exceptionLine(s, t, le, o)) return true
            if (c == 'C' && s.startsWith("Caused by:", t) || c == 'S' && s.startsWith("Suppressed:", t)) {
                val colon = s.indexOf(':', t)
                o.put(t, colon + 1, Tok.LogCrash)
                val q = skipSpaces(s, colon + 1, le)
                if (!exceptionLine(s, q, le, o)) message(s, colon + 1, le, o, E)
                return true
            }
            if (!indented) {
                val k = keyEnd(s, t, le)
                if (k > 0) {
                    o.put(t, k, Tok.Key)
                    message(s, k + 1, le, o, I)
                    return true
                }
            }
        }
        return false
    }

    /** `at pkg.Class.method(File.java:12)`: the method stands out, the rest recedes. */
    private fun javaFrame(s: CharSequence, t: Int, le: Int, o: LineOut): Boolean {
        var paren = t + 3
        while (paren < le && s[paren] != '(' && s[paren] != ' ') paren++
        if (paren >= le || s[paren] != '(' || paren == t + 3) return false
        var close = le - 1
        while (close > paren && s[close] == ' ') close--
        if (s[close] != ')') return false
        var dot = paren - 1
        while (dot >= t + 3 && s[dot] != '.') dot--
        o.put(t, t + 2, Tok.Comment)
        o.put(dot + 1, paren, Tok.Function)
        o.put(paren, close + 1, Tok.Comment)
        return true
    }

    /** `#00 pc 0006251c  /system/lib64/libc.so (fn+148) (BuildId: ...)`, also behind `native: `. */
    private fun nativeFrame(s: CharSequence, t: Int, le: Int, o: LineOut): Boolean {
        val pre = s.startsWith("native: ", t)
        val h0 = if (pre) t + 8 else t
        if (h0 >= le || s[h0] != '#') return false
        val d = digitsAt(s, h0 + 1, le)
        if (d == 0 || !s.startsWith(" pc ", h0 + 1 + d)) return false
        val a = h0 + 5 + d
        val h = hexEnd(s, a, le)
        if (h == a) return false
        o.put(t, a, Tok.Comment)
        o.put(a, h, Tok.Number)
        val q = skipSpaces(s, h, le)
        if (q >= le) return true
        if (s[q] == '<') { o.put(q, le, Tok.Comment); return true }
        var pe = q
        while (pe < le && s[pe] != ' ') pe++
        o.put(q, pe, Tok.Str)
        val r = skipSpaces(s, pe, le)
        if (r >= le || s[r] != '(') return true
        val b = indexOf(s, "(BuildId:", r, le)
        if (b == r) { o.put(b, le, Tok.Comment); return true }
        val limit = if (b >= 0) b else le
        var close = limit - 1
        while (close > r && s[close] != ')') close--
        if (close > r) {
            o.put(r, r + 1, Tok.Comment)
            var k = close
            while (k > r + 1 && s[k - 1] in '0'..'9') k--
            val plus = if (k < close && k - 1 > r && s[k - 1] == '+') k - 1 else -1
            o.put(r + 1, if (plus > 0) plus else close, if (s.startsWith("offset ", r + 1)) Tok.Comment else Tok.Function)
            if (plus > 0) o.put(plus, close, Tok.Number)
            o.put(close, close + 1, Tok.Comment)
        }
        if (b >= 0) o.put(b, le, Tok.Comment)
        return true
    }

    /** Register lines: `x0  00000070082f4a60  x1  0000000000000000`. */
    private fun registers(s: CharSequence, t: Int, le: Int, o: LineOut): Boolean {
        var p = t
        var any = false
        while (p < le) {
            var ne = p
            while (ne < le && s[ne].isLetterOrDigit()) ne++
            if (ne - p !in 2..4 || !s[p].isLetter()) break
            val q = skipSpaces(s, ne, le)
            // Two-digit registers get one space ("x10 0000..."), the others two.
            if (q - ne < 1) break
            val h = hexEnd(s, q, le)
            if (h - q < 8 || (h < le && s[h] != ' ')) break
            o.put(p, ne, Tok.Key)
            o.put(q, h, Tok.LogAddr)
            any = true
            p = skipSpaces(s, h, le)
        }
        if (!any) return false
        if (p < le) body(s, p, le, o, false)
        return true
    }

    /** Memory dumps (`addr word word  ascii`) and memory map rows (`start'lo-end'hi perms ...`). */
    private fun hexDump(s: CharSequence, t: Int, le: Int, o: LineOut): Boolean {
        val h1 = hexEnd(s, t, le)
        if (h1 - t < 8 || h1 - t > 16 || h1 >= le) return false
        if (s[h1] == '\'') {
            var e = h1
            while (e < le && s[e] != ' ') e++
            o.put(t, e, Tok.LogAddr)
            body(s, e, le, o, false)
            return true
        }
        if (s[h1] != ' ') return false
        if (!hexGroup(s, skipSpaces(s, h1, le), le)) return false
        var p = t
        while (hexGroup(s, p, le)) {
            val he = hexEnd(s, p, le)
            o.put(p, he, Tok.LogAddr)
            val q = skipSpaces(s, he, le)
            if (q >= le) return true
            if (q - he >= 2 && !hexGroup(s, q, le)) { o.put(q, le, Tok.Comment); return true }
            p = q
        }
        if (p < le) body(s, p, le, o, false)
        return true
    }

    private fun hexGroup(s: CharSequence, p: Int, le: Int): Boolean {
        val h = hexEnd(s, p, le)
        return h - p >= 8 && (h >= le || s[h] == ' ')
    }

    // ---- inside messages ----

    private fun isIdentPart(c: Char) = c.isLetterOrDigit() || c == '_'

    /**
     * Numbers, hex, quoted strings, paths, URLs, key=value keys and exception names inside a message.
     * Tokens are emitted in order; [colonKeys] also makes `word: ` a key (the tombstone `pid: 1, tid: 2` line).
     */
    private fun body(s: CharSequence, from: Int, le: Int, o: LineOut, colonKeys: Boolean) {
        var i = from
        var noDq = false
        var noSq = false
        while (i < le) {
            val c = s[i]
            val prev = if (i > from) s[i - 1] else ' '
            if (c.isLetter() || c == '_') {
                var j = i + 1
                while (j < le && isIdentPart(s[j])) j++
                if (s.startsWith("://", j) && (j - i == 4 || j - i == 5) && (eq(s, i, j, "http") || eq(s, i, j, "https"))) {
                    var e = j + 3
                    while (e < le && s[e] != ' ' && s[e] != ')' && s[e] != '>' && s[e] != '"' && s[e] != '\'' && s[e] != ',') e++
                    while (e > j + 3 && (s[e - 1] == '.' || s[e - 1] == ':')) e--
                    o.put(i, e, Tok.Link)
                    i = e
                    continue
                }
                var k = j
                while (k + 1 < le && (s[k] == '.' || s[k] == '-' || s[k] == '$') && isIdentPart(s[k + 1])) {
                    k++
                    while (k < le && isIdentPart(s[k])) k++
                }
                if (k < le && s[k] == '=') o.put(i, k, Tok.Key)
                else if (colonKeys && k + 1 < le && s[k] == ':' && s[k + 1] == ' ') o.put(i, k, Tok.Key)
                else if (isExceptionName(s, i, k)) o.put(i, k, Tok.LogCrash)
                else if (j == k && k - i >= 8 && hexEnd(s, i, le) == k) o.put(i, k, Tok.Number)
                i = k
            } else if (c in '0'..'9') {
                val e = numEnd(s, i, le)
                if (e > 0) { o.put(i, e, Tok.Number); i = e } else i = -e
            } else if (c == '-' && i + 1 < le && s[i + 1] in '0'..'9' && (prev == ' ' || prev == '=' || prev == '(' || prev == ',')) {
                val e = numEnd(s, i + 1, le)
                if (e > 0) { o.put(i, e, Tok.Number); i = e } else i = -e
            } else if (c == '"' && !noDq) {
                var j = i + 1
                while (j < le && s[j] != '"') j += if (s[j] == '\\') 2 else 1
                if (j < le) { o.put(i, j + 1, Tok.Str); i = j + 1 } else { noDq = true; i++ }
            } else if (c == '\'' && !noSq && !isIdentPart(prev)) {
                var j = i + 1
                while (j < le && !(s[j] == '\'' && (j + 1 >= le || !isIdentPart(s[j + 1])))) j++
                if (j < le) { o.put(i, j + 1, Tok.Str); i = j + 1 } else { noSq = true; i++ }
            } else if (c == '/' && i + 1 < le && (s[i + 1].isLetterOrDigit() || s[i + 1] == '_' || s[i + 1] == '.') &&
                (prev == ' ' || prev == '(' || prev == '[' || prev == '=' || prev == ',' || prev == '"' || prev == '\'' || prev == '<' || prev == '\t')
            ) {
                var e = i + 1
                while (e < le) {
                    val d = s[e]
                    if (d == ' ' || d == ')' || d == ']' || d == '>' || d == ',' || d == ';' || d == '"' || d == '\'' || d == '(' || d == ':' || d == '\t') break
                    e++
                }
                while (e > i + 1 && s[e - 1] == '.') e--
                o.put(i, e, Tok.Str)
                i = e
            } else if (c == '>' && s.startsWith(">>> ", i)) {
                val e = indexOf(s, " <<<", i + 4, le)
                if (e > 0) {
                    o.put(i, i + 3, Tok.Comment)
                    o.put(i + 4, e, Tok.Heading)
                    o.put(e + 1, e + 4, Tok.Comment)
                    i = e + 4
                } else i++
            } else i++
        }
    }

    /**
     * End of a number at [i]: decimal, hex (with 0x, or all hex digits), ids like `105d-1a24` and
     * `00000000'02000000`, with a short unit (`10ms`, `8188KB`) kept. A negative result is the end of
     * an identifier that only begins with digits (`3rdparty`), which is not a number.
     */
    private fun numEnd(s: CharSequence, i: Int, le: Int): Int {
        var j = i
        if (s[i] == '0' && i + 1 < le && (s[i + 1] == 'x' || s[i + 1] == 'X')) j = i + 2
        while (j < le) {
            val d = s[j]
            if (isHex(d)) j++
            else if ((d == '\'' || d == '.' || d == ':' || d == '-') && j + 1 < le && (s[j + 1] in '0'..'9' || (d == '\'' && isHex(s[j + 1])))) j++
            else break
        }
        if (j < le && isIdentPart(s[j])) {
            var r = j
            while (r < le && s[r].isLetter()) r++
            if (r - j <= 4 && (r >= le || !isIdentPart(s[r]))) return r
            while (r < le && isIdentPart(s[r])) r++
            return -r
        }
        return j
    }
}

object Languages {
    private val cKeywords = setOf(
        "auto", "break", "case", "char", "const", "continue", "default", "do", "double", "else", "enum", "extern",
        "float", "for", "goto", "if", "inline", "int", "long", "register", "return", "short", "signed", "sizeof",
        "static", "struct", "switch", "typedef", "union", "unsigned", "void", "volatile", "while", "bool", "class",
        "namespace", "template", "typename", "public", "private", "protected", "virtual", "override", "new", "delete",
        "this", "try", "catch", "throw", "using", "constexpr", "operator", "friend", "explicit", "mutable", "noexcept",
        "final", "uint8_t", "uint16_t", "uint32_t", "uint64_t", "int8_t", "int16_t", "int32_t", "int64_t", "size_t",
    )
    private val kotlinKeywords = setOf(
        "package", "import", "class", "interface", "object", "fun", "val", "var", "if", "else", "when", "for", "while",
        "do", "return", "break", "continue", "try", "catch", "finally", "throw", "is", "in", "as", "typealias", "this",
        "super", "constructor", "init", "companion", "data", "sealed", "enum", "open", "abstract", "override",
        "private", "protected", "public", "internal", "lateinit", "inline", "suspend", "operator", "infix", "tailrec",
        "external", "const", "vararg", "reified", "crossinline", "noinline", "out", "by", "where", "annotation",
        "inner", "value", "expect", "actual", "def",
    )
    private val javaKeywords = setOf(
        "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const", "continue",
        "default", "do", "double", "else", "enum", "extends", "final", "finally", "float", "for", "if", "implements",
        "import", "instanceof", "int", "interface", "long", "native", "new", "package", "private", "protected",
        "public", "return", "short", "static", "strictfp", "super", "switch", "synchronized", "this", "throw",
        "throws", "transient", "try", "void", "volatile", "while", "var", "record", "yield", "sealed", "permits", "def",
    )
    private val jsKeywords = setOf(
        "async", "await", "break", "case", "catch", "class", "const", "continue", "debugger", "default", "delete",
        "do", "else", "export", "extends", "finally", "for", "from", "function", "if", "import", "in", "instanceof",
        "let", "new", "of", "return", "static", "super", "switch", "this", "throw", "try", "typeof", "var", "void",
        "while", "with", "yield", "type", "interface", "enum", "implements", "declare", "namespace", "abstract",
        "readonly", "keyof", "as", "satisfies", "private", "protected", "public", "get", "set",
    )
    private val goKeywords = setOf(
        "break", "case", "chan", "const", "continue", "default", "defer", "else", "fallthrough", "for", "func", "go",
        "goto", "if", "import", "interface", "map", "package", "range", "return", "select", "struct", "switch",
        "type", "var",
    )
    private val rustKeywords = setOf(
        "as", "async", "await", "break", "const", "continue", "crate", "dyn", "else", "enum", "extern", "fn", "for",
        "if", "impl", "in", "let", "loop", "match", "mod", "move", "mut", "pub", "ref", "return", "self", "Self",
        "static", "struct", "super", "trait", "type", "unsafe", "use", "where", "while",
    )
    private val otherCKeywords = setOf(
        "abstract", "as", "async", "await", "base", "break", "case", "catch", "class", "const", "continue", "default",
        "do", "else", "enum", "extension", "extends", "final", "finally", "for", "foreach", "func", "guard", "if",
        "import", "in", "interface", "internal", "is", "late", "let", "mixin", "namespace", "new", "operator",
        "override", "private", "protected", "public", "readonly", "required", "return", "sealed", "static",
        "struct", "super", "switch", "this", "throw", "try", "using", "var", "virtual", "void", "while", "with",
        "yield", "protocol", "self", "init", "deinit", "where", "fileprivate", "mutating", "library", "part", "show",
        "string", "int", "double", "bool", "object", "dynamic",
    )
    private val cLiterals = setOf("true", "false", "null", "nil", "undefined", "NaN", "nullptr", "NULL", "None")
    private val shellKeywords = setOf(
        "if", "then", "else", "elif", "fi", "case", "esac", "for", "select", "while", "until", "do", "done", "in",
        "function", "time", "return", "local", "export", "readonly", "declare", "typeset", "unset", "source",
        "alias", "exit", "break", "continue", "shift", "trap", "eval", "exec", "set",
    )
    private val shellBuiltins = setOf(
        "echo", "printf", "cd", "test", "read", "mkdir", "rm", "cp", "mv", "ln", "chmod", "chown", "chcon", "cat",
        "grep", "sed", "awk", "find", "sleep", "kill", "pm", "am", "settings", "setprop", "getprop", "resetprop",
        "mount", "umount", "ui_print", "abort", "set_perm", "set_perm_recursive", "magiskpolicy", "su", "sh",
        "busybox", "touch", "ls", "head", "tail", "sort", "cut", "tr", "wc", "xargs", "true", "false",
    )
    private val pythonKeywords = setOf(
        "and", "as", "assert", "async", "await", "break", "class", "continue", "def", "del", "elif", "else",
        "except", "finally", "for", "from", "global", "if", "import", "in", "is", "lambda", "nonlocal", "not", "or",
        "pass", "raise", "return", "try", "while", "with", "yield", "match", "case", "self",
    )

    private val c = Generic(
        "C / C++", listOf("//"), listOf("/*" to "*/"), keywords = cKeywords, literals = cLiterals,
        types = true, preprocessor = true,
    )
    private fun cFamily(label: String, keywords: Set<String>, quotes: String = "\"'", triple: Boolean = false) = Generic(
        label, listOf("//"), listOf("/*" to "*/"), quotes = quotes, triple = triple, keywords = keywords,
        literals = cLiterals, types = true, annotations = true,
    )
    private val kotlin = cFamily("Kotlin", kotlinKeywords, triple = true)
    private val java = cFamily("Java", javaKeywords)
    private val groovy = cFamily("Gradle", javaKeywords + kotlinKeywords, triple = true)
    private val js = cFamily("JavaScript", jsKeywords, quotes = "\"'`")
    private val ts = cFamily("TypeScript", jsKeywords, quotes = "\"'`")
    private val go = cFamily("Go", goKeywords, quotes = "\"'`")
    private val rust = cFamily("Rust", rustKeywords, quotes = "\"")
    private val swift = cFamily("Swift", otherCKeywords, triple = true)
    private val dart = cFamily("Dart", otherCKeywords, triple = true)
    private val csharp = cFamily("C#", otherCKeywords)
    private val shell = Generic(
        "Shell script", listOf("#"), quotes = "\"'`", rawQuotes = "'", keywords = shellKeywords,
        builtins = shellBuiltins, variables = true, commentAfterSpace = true,
    )
    private val python = Generic(
        "Python", listOf("#"), quotes = "\"'", triple = true, keywords = pythonKeywords,
        literals = setOf("True", "False", "None"), types = true, annotations = true,
    )
    private val ruby = Generic(
        "Ruby", listOf("#"), keywords = setOf(
            "alias", "and", "begin", "break", "case", "class", "def", "do", "else", "elsif", "end", "ensure", "for",
            "if", "in", "module", "next", "not", "or", "redo", "rescue", "retry", "return", "self", "super", "then",
            "undef", "unless", "until", "when", "while", "yield", "require", "attr_accessor", "puts",
        ),
        literals = setOf("true", "false", "nil"), types = true, variables = false,
    )
    private val perl = Generic("Perl", listOf("#"), keywords = setOf("my", "our", "sub", "if", "elsif", "else", "unless", "while", "for", "foreach", "return", "use", "package", "last", "next"), variables = true, commentAfterSpace = true)
    private val php = Generic(
        "PHP", listOf("//", "#"), listOf("/*" to "*/"), keywords = setOf(
            "function", "class", "public", "private", "protected", "static", "return", "if", "else", "elseif",
            "foreach", "for", "while", "as", "new", "echo", "use", "namespace", "require", "include", "array",
        ),
        literals = setOf("true", "false", "null"), variables = true, types = true,
    )
    private val lua = Generic(
        "Lua", listOf("--"), listOf("--[[" to "]]"), keywords = setOf(
            "and", "break", "do", "else", "elseif", "end", "for", "function", "goto", "if", "in", "local", "not",
            "or", "repeat", "return", "then", "until", "while",
        ),
        literals = setOf("true", "false", "nil"),
    )
    private val sql = Generic(
        "SQL", listOf("--"), listOf("/*" to "*/"), quotes = "'\"`", ignoreCase = true, keywords = setOf(
            "select", "from", "where", "insert", "into", "values", "update", "set", "delete", "create", "table", "drop",
            "alter", "add", "index", "primary", "key", "foreign", "references", "join", "left", "right", "inner",
            "outer", "on", "group", "by", "order", "having", "limit", "offset", "as", "distinct", "and", "or", "not",
            "is", "in", "like", "between", "union", "all", "case", "when", "then", "else", "end", "default", "unique",
            "view", "trigger", "begin", "commit", "rollback", "transaction", "pragma", "integer", "text", "real",
            "blob", "varchar", "int", "exists", "if", "replace", "asc", "desc", "count", "with",
        ),
        literals = setOf("null", "true", "false"),
    )
    private val json = Generic("JSON", listOf("//"), listOf("/*" to "*/"), quotes = "\"", literals = setOf("true", "false", "null"), keysBeforeColon = true)
    private val css = Generic(
        "CSS", listOf("//"), listOf("/*" to "*/"), keysBeforeColon = true, identKeys = true, annotations = true,
        hashColors = true, literals = setOf("important", "inherit", "initial", "none", "auto"),
    )
    private val powershell = Generic(
        "PowerShell", listOf("#"), listOf("<#" to "#>"), ignoreCase = true, variables = true, commentAfterSpace = true,
        keywords = setOf("function", "param", "if", "else", "elseif", "foreach", "for", "while", "do", "switch", "return", "break", "continue", "try", "catch", "finally", "throw", "begin", "process", "end"),
    )
    private val batch = Generic(
        "Batch file", listOf("::", "rem ", "@rem "), ignoreCase = true, quotes = "\"",
        keywords = setOf("echo", "set", "if", "else", "goto", "call", "exit", "for", "in", "do", "not", "exist", "setlocal", "endlocal", "off", "on"),
    )
    private val docker = Generic(
        "Dockerfile", listOf("#"), ignoreCase = true, variables = true, commentAfterSpace = true, keywords = setOf(
            "from", "run", "cmd", "label", "expose", "env", "add", "copy", "entrypoint", "volume", "user", "workdir",
            "arg", "onbuild", "stopsignal", "healthcheck", "shell", "as",
        ),
    )
    private val make = Generic(
        "Makefile", listOf("#"), variables = true, commentAfterSpace = true,
        keywords = setOf("ifeq", "ifneq", "ifdef", "ifndef", "else", "endif", "include", "define", "endef", "export", "override"),
    )
    private val hashComments = Generic("Text", listOf("#"), commentAfterSpace = true)
    private val smali = Generic("Smali", listOf("#"), quotes = "\"", commentAfterSpace = true)
    private val yaml: Lang = KeyValue("YAML", yaml = true)
    private val ini: Lang = KeyValue("Settings file", yaml = false)
    private val properties: Lang = KeyValue("Properties", yaml = false)
    private val toml: Lang = KeyValue("TOML", yaml = false)

    private val byExtension: Map<String, Lang> = buildMap {
        listOf("md", "markdown", "mdown", "mkd").forEach { put(it, MarkdownSyntax) }
        listOf("sh", "bash", "zsh", "ksh", "fish", "rc", "profile", "bashrc", "zshrc").forEach { put(it, shell) }
        listOf("kt", "kts").forEach { put(it, kotlin) }
        listOf("java", "aidl").forEach { put(it, java) }
        listOf("gradle", "groovy").forEach { put(it, groovy) }
        listOf("js", "mjs", "cjs", "jsx").forEach { put(it, js) }
        listOf("ts", "tsx").forEach { put(it, ts) }
        listOf("c", "h", "cc", "cpp", "cxx", "hpp", "hh", "m", "mm", "ino").forEach { put(it, c) }
        put("go", go); put("rs", rust); put("swift", swift); put("dart", dart); put("cs", csharp)
        listOf("py", "pyw", "pyi").forEach { put(it, python) }
        put("rb", ruby); listOf("pl", "pm").forEach { put(it, perl) }; put("php", php); put("lua", lua); put("sql", sql)
        listOf("json", "jsonc", "json5", "ndjson", "geojson", "webmanifest", "lock").forEach { put(it, json) }
        val xml = Markup("XML")
        listOf("xml", "plist", "svg").forEach { put(it, xml) }
        val html = Markup("HTML")
        listOf("html", "htm", "xhtml", "vue", "svelte").forEach { put(it, html) }
        listOf("css", "scss", "sass", "less").forEach { put(it, css) }
        listOf("yml", "yaml").forEach { put(it, yaml) }
        listOf("ini", "conf", "cfg", "cnf", "inf", "service", "desktop", "editorconfig", "gitconfig").forEach { put(it, ini) }
        listOf("prop", "properties", "env").forEach { put(it, properties) }
        put("toml", toml)
        listOf("diff", "patch").forEach { put(it, DiffSyntax) }
        put("log", LogSyntax); put("out", LogSyntax)
        put("ps1", powershell); listOf("bat", "cmd").forEach { put(it, batch) }
        listOf("mk", "make", "cmake").forEach { put(it, make) }
        listOf("gitignore", "gitattributes", "dockerignore", "npmrc", "pro", "rules").forEach { put(it, hashComments) }
        put("smali", smali)
    }
    private val byName: Map<String, Lang> = mapOf(
        "makefile" to make, "dockerfile" to docker, "containerfile" to docker, "cmakelists.txt" to make,
        ".bashrc" to shell, ".bash_profile" to shell, ".bash_aliases" to shell, ".profile" to shell,
        ".zshrc" to shell, ".zprofile" to shell, ".mkshrc" to shell, "hosts" to hashComments, "fstab" to hashComments,
        "gemfile" to ruby, "rakefile" to ruby, "build.prop" to properties, "jenkinsfile" to groovy,
    )

    val markdown: Lang get() = MarkdownSyntax

    /** Written for people (plain text, Markdown): the keyboard may correct and capitalize. */
    fun isProse(lang: Lang?) = lang == null || lang === MarkdownSyntax

    /** The language of a file, by its name or a #! line; null for plain text. */
    fun detect(name: String, text: CharSequence): Lang? {
        val lower = name.lowercase()
        byName[lower]?.let { return it }
        byExtension[lower.substringAfterLast('.', "")]?.let { return it }
        if (text.startsWith("#!")) {
            val first = text.subSequence(0, text.lineEnd(0, text.length.coerceAtMost(200))).toString()
            return when {
                "python" in first -> python
                "node" in first -> js
                "perl" in first -> perl
                "ruby" in first -> ruby
                "sh" in first -> shell
                else -> hashComments
            }
        }
        if (LogSyntax.sniff(text)) return LogSyntax
        return null
    }
}
