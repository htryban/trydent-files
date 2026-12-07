package com.trydent.files.core.text

/** What a stretch of text is, for coloring. */
enum class Tok {
    Keyword, Type, Function, Str, Number, Comment, Variable, Key, Tag, Meta,
    Heading, Bold, Italic, Code, Link, Quote, Added, Removed, Error, Warning,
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

/** Logs: the time stamp dims, error and warning lines stand out (logcat and the usual words). */
private object LogSyntax : Lang("Log") {
    private val stamp = Regex("""^(\d{2,4}[-/.]\d{2}[-/.]\d{2}[ T]\d{2}:\d{2}:\d{2}(?:[.,]\d+)?Z?|\d{2}-\d{2} \d{2}:\d{2}:\d{2}(?:\.\d+)?|\[\s*\d+\.\d+]|\d{2}:\d{2}:\d{2}(?:[.,]\d+)?)""")
    private val logcat = Regex("""^(?:\S+\s+\S+\s+\d+\s+\d+\s+([VDIWEF])\s|([VDIWEF])/)""")
    private val error = Regex("""\b(ERROR|FATAL|FAILED|FAILURE|SEVERE|CRITICAL|Exception|Error|panic)\b""")
    private val warning = Regex("""\b(WARN|WARNING|Warning|DEPRECATED)\b""")

    override fun tokenize(s: CharSequence, from: Int, to: Int, out: TokenSink) {
        var ls = from
        while (ls < to) {
            val le = s.lineEnd(ls, to)
            if (le > ls) {
                val line = s.subSequence(ls, le)
                var body = ls
                stamp.find(line)?.let { out.emit(ls, ls + it.range.last + 1, Tok.Comment); body = ls + it.range.last + 1 }
                val level = logcat.find(line)?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }
                val tok = when {
                    level == "E" || level == "F" -> Tok.Error
                    level == "W" -> Tok.Warning
                    level != null -> null
                    error.containsMatchIn(line) -> Tok.Error
                    warning.containsMatchIn(line) -> Tok.Warning
                    else -> null
                }
                if (tok != null && body < le) out.emit(body, le, tok)
            }
            ls = le + 1
        }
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
        return null
    }
}
