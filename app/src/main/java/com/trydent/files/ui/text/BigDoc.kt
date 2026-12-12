package com.trydent.files.ui.text

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextRange
import com.trydent.files.core.text.TextFiles
import com.trydent.files.core.text.textLoadLog

/**
 * A file's text with its line starts. A final line break ends the last line; it doesn't start an empty one
 * (the one exception: a window emptied at the very end can leave an empty last line, harmless).
 */
class Doc(val text: String, val starts: IntArray) {
    val lines: Int get() = starts.size

    /** Where line [i] ends, before its line break. */
    fun lineEnd(i: Int): Int {
        val s = starts[i]
        val e = when {
            i + 1 < starts.size -> starts[i + 1] - 1
            text.isNotEmpty() && text[text.length - 1] == '\n' -> text.length - 1
            else -> text.length
        }
        return e.coerceAtLeast(s)
    }
}

/** Where the line at the cursor or a find match must end up on screen once the window is laid out. */
class WindowAnchor(val offset: Int, val y: Int, val focus: Boolean, val onlyIfHidden: Boolean)

/**
 * A big file being edited: all of it as [doc] (read-only rows), except a WINDOW of consecutive lines
 * [ws] until [we] that lives in [field] and is the only part that is laid out as one editable text, so
 * a keystroke costs the same however big the file is. The window follows the user: [recentre] writes
 * the window's text back into [doc] and opens another one. The undo history belongs to the window and
 * is cleared when the window moves.
 */
class BigDoc(text: String, starts: IntArray, private var saved: String) {
    var doc by mutableStateOf(Doc(text, starts))
        private set
    /** The window's lines in [doc]: [ws] until [we] (as of the last commit; typing can add or remove lines). */
    var ws by mutableIntStateOf(0)
        private set
    var we by mutableIntStateOf(1)
        private set
    val field = TextFieldState()
    /** The window's text as [doc] holds it. */
    private var windowOrig by mutableStateOf("")
    /** [doc] differs from the file as saved (apart from what is typed in the window since). */
    private var committedDirty by mutableStateOf(false)
    var anchor by mutableStateOf<WindowAnchor?>(null)

    val dirty by derivedStateOf { committedDirty || !field.text.contentEquals(windowOrig) }
    /** Lines in the window as it is now. */
    val windowLines by derivedStateOf {
        val t = field.text
        var n = 1
        for (i in 0 until t.length) if (t[i] == '\n') n++
        n
    }

    private fun regionEnd(d: Doc, e: Int) = if (e < d.starts.size) d.starts[e] - 1 else d.text.length

    /** The line number (0-based) of window offset [offset]. */
    fun lineAt(offset: Int): Int {
        val t = field.text
        var n = 0
        for (i in 0 until offset.coerceIn(0, t.length)) if (t[i] == '\n') n++
        return ws + n
    }

    /**
     * Opens the window around [line], the cursor [col] characters into it ([selLen]: and a selection of that
     * length). Returns the cursor's offset in the window. Not for typed-over text: [commit] first.
     */
    private fun place(line: Int, col: Int, selLen: Int): Int {
        var d = doc
        // A leftover empty last line (see [Doc]) goes once the window is elsewhere.
        if (d.lines > 1 && d.starts[d.lines - 1] == d.text.length && line < d.lines - 1) {
            d = Doc(d.text, d.starts.copyOf(d.lines - 1))
            doc = d
        }
        val n = d.lines
        val c = line.coerceIn(0, n - 1)
        var s = (c - TextFiles.WINDOW_LINES).coerceAtLeast(0)
        var e = (c + TextFiles.WINDOW_LINES + 1).coerceAtMost(n)
        // Capped by size: shrink from the side farther from the line.
        while (e - s > 1 && regionEnd(d, e) - d.starts[s] > TextFiles.WINDOW_CHARS) {
            if (c - s > e - 1 - c) s++ else e--
        }
        val w = d.text.substring(d.starts[s], regionEnd(d, e))
        val off = (d.starts[c] - d.starts[s] + col.coerceIn(0, d.lineEnd(c) - d.starts[c])).coerceAtMost(w.length)
        ws = s
        we = e
        windowOrig = w
        field.edit {
            replace(0, length, w)
            selection = TextRange(off, (off + selLen).coerceAtMost(length))
        }
        // Undo can't reach across windows: what it would undo isn't in this text any more.
        field.undoState.clearHistory()
        return off
    }

    /** First window, around [line]. */
    fun open(line: Int): Int = place(line, 0, 0)

    /** Writes the window's text into [doc]. False if it hasn't changed. */
    fun commit(): Boolean {
        val w = field.text.toString()
        if (w == windowOrig) return false
        val t0 = System.nanoTime()
        val d = doc
        val a = d.starts[ws]
        val b = regionEnd(d, we)
        val sb = StringBuilder(d.text.length - (b - a) + w.length)
        sb.append(d.text, 0, a).append(w).append(d.text, b, d.text.length)
        val text = sb.toString()
        val wStarts = lineStarts(w)
        var k = wStarts.size
        val rest = d.starts.size - we
        // At the end of the file a final line break (or nothing at all) doesn't make another line.
        if (rest == 0) {
            if (w.isEmpty() && ws > 0) k = 1 // an empty last line, see [Doc]
            else if (w.endsWith('\n')) k--
        }
        val delta = w.length - (b - a)
        val ns = IntArray(ws + k + rest)
        System.arraycopy(d.starts, 0, ns, 0, ws)
        for (i in 0 until k) ns[ws + i] = a + wStarts[i]
        for (i in 0 until rest) ns[ws + k + i] = d.starts[we + i] + delta
        doc = Doc(text, ns)
        windowOrig = w
        we = ws + k
        committedDirty = text != saved
        textLoadLog { "window commit ${text.length / 1024} KB, ${(System.nanoTime() - t0) / 1_000_000} ms" }
        return true
    }

    /** Commits the window and moves it to [line] ([col] in); see [place]. */
    fun recentre(line: Int, col: Int = 0, selLen: Int = 0): Int {
        val t0 = System.nanoTime()
        commit()
        val off = place(line, col, selLen)
        textLoadLog { "window re-centre on line ${line + 1}: ${(System.nanoTime() - t0) / 1_000_000} ms (${field.text.length} chars)" }
        return off
    }

    /** A tap on a row outside the window: [before] it or after it, [row] lines in. Returns the cursor's window offset. */
    fun recentreOnRow(before: Boolean, row: Int, col: Int): Int {
        commit()
        // Rows after the window count from its (new) end.
        return recentre(if (before) row else we + row, col)
    }

    /** Moves the window to the match at [at] in [doc] ([after]: past the window), [length] long, and selects it. */
    fun recentreOnMatch(after: Boolean, at: Int, length: Int): Int {
        val d = doc
        val line = lineOf(d.starts, at)
        val col = at - d.starts[line]
        val oldWe = we
        commit()
        return recentre(if (after) we + (line - oldWe) else line, col, length)
    }

    /** All the text, the window's included. */
    fun fullText(): String {
        commit()
        return doc.text
    }

    /** [text] (from [fullText]) is on disk now. */
    fun markSaved(text: String) {
        saved = text
        committedDirty = doc.text != text
    }

    /** Find matches outside the window, as offsets in [doc]. */
    fun outsideMatches(d: Doc, s: Int, e: Int, query: String): Pair<List<Int>, List<Int>> {
        val a = d.starts[s]
        val b = regionEnd(d, e)
        return findBetween(d.text, query, 0, a) to findBetween(d.text, query, b, d.text.length)
    }
}

/** Find matches in a big document: before the window and after it (offsets in the document), and in the window. */
class BigMatches(val before: List<Int>, val inside: List<Int>, val after: List<Int>) {
    val size: Int get() = before.size + inside.size + after.size

    companion object {
        val None = BigMatches(emptyList(), emptyList(), emptyList())
    }
}

/** Where [query] occurs in [text] between [from] and [to] (case ignored), at most [MAX_MATCHES] times. */
fun findBetween(text: String, query: String, from: Int, to: Int): List<Int> {
    if (query.isEmpty()) return emptyList()
    val out = ArrayList<Int>()
    var i = from
    while (out.size < MAX_MATCHES) {
        val at = text.indexOf(query, i, ignoreCase = true)
        if (at < 0 || at + query.length > to) break
        out += at
        i = at + query.length.coerceAtLeast(1)
    }
    return out
}
