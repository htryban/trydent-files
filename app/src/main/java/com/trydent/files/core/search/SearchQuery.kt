package com.trydent.files.core.search

import com.trydent.files.core.storage.Category
import com.trydent.files.core.vfs.FileKind
import com.trydent.files.core.vfs.FsLocation
import kotlinx.serialization.Serializable
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

/** Where a search was opened from; decides the default scope and type filter. */
@Serializable
data class SearchOrigin(val folder: FsLocation? = null, val type: TypeFilter? = null, val scope: SearchScope? = null) {
    companion object {
        fun of(c: Category): SearchOrigin = when (c) {
            Category.Downloads -> SearchOrigin(folder = c.folder())
            Category.Screenshots, Category.Camera -> c.folder()?.let { SearchOrigin(folder = it) }
                ?: SearchOrigin(type = if (c == Category.Camera) null else TypeFilter.Images)
            Category.Images -> SearchOrigin(type = TypeFilter.Images)
            Category.Videos -> SearchOrigin(type = TypeFilter.Videos)
            Category.Audio -> SearchOrigin(type = TypeFilter.Audio)
            Category.Documents -> SearchOrigin(type = TypeFilter.Documents)
            Category.Apps -> SearchOrigin(type = TypeFilter.Apps)
            Category.Logs, Category.Recents -> SearchOrigin(scope = SearchScope.Device)
        }
    }
}

enum class SearchScope { Folder, Device, Everywhere }

@Serializable
enum class TypeFilter(val label: String) {
    Folders("Folders"), Images("Images"), Videos("Videos"), Audio("Audio"),
    Documents("Documents"), Archives("Archives"), Apps("APKs");

    fun accepts(isDir: Boolean, kind: () -> FileKind): Boolean = when (this) {
        Folders -> isDir
        else -> !isDir && when (this) {
            Images -> kind() == FileKind.Image
            Videos -> kind() == FileKind.Video
            Audio -> kind() == FileKind.Audio
            Documents -> kind().let {
                it == FileKind.Pdf || it == FileKind.Document || it == FileKind.Spreadsheet ||
                    it == FileKind.Presentation || it == FileKind.Text || it == FileKind.Ebook
            }
            Archives -> kind() == FileKind.Archive
            Apps -> kind() == FileKind.Apk
            Folders -> false
        }
    }
}

/** Case- and accent-folding that keeps every character in place, so match ranges map onto the original name. */
object SearchText {
    private val folded = ConcurrentHashMap<Char, Char>()

    fun fold(c: Char): Char {
        if (c.code < 128) return if (c in 'A'..'Z') c + 32 else c
        return folded.getOrPut(c) {
            Normalizer.normalize(c.toString(), Normalizer.Form.NFD).firstOrNull()?.lowercaseChar() ?: c
        }
    }

    fun normalize(s: String): String {
        var i = 0
        while (i < s.length && fold(s[i]) == s[i]) i++
        if (i == s.length) return s
        val out = s.toCharArray()
        while (i < out.size) { out[i] = fold(out[i]); i++ }
        return String(out)
    }

    /** Word starts: after a separator, at camelCase humps and at letter/digit changes. */
    fun isWordStart(name: String, i: Int): Boolean {
        if (i == 0) return true
        val p = name[i - 1]; val c = name[i]
        if (!p.isLetterOrDigit()) return c.isLetterOrDigit()
        if (p.isLowerCase() && c.isUpperCase()) return true
        if (p.isLetter() && c.isDigit()) return true
        if (p.isDigit() && c.isLetter()) return true
        return false
    }

    /** [s] without separators; [s] itself when it has none (no copy). */
    fun compact(s: String): String {
        if (s.all { it.isLetterOrDigit() }) return s
        return buildString(s.length) { for (c in s) if (c.isLetterOrDigit()) append(c) }
    }

    /** The first letter of every word, normalized: "Super_Secret Movie.mp4" -> "ssmm". */
    fun initials(name: String, norm: String): String {
        val sb = StringBuilder(8)
        for (i in norm.indices) if (isWordStart(name, i)) sb.append(norm[i])
        return sb.toString()
    }
}

data class Match(val score: Int, val ranges: List<IntRange>)

/**
 * A parsed query. Every term has to match the name; how well it matches sets the score
 * (lower is better):
 *  0 the whole name (without extension) is the query
 *  1 a term is a whole word        2 a term starts a word ("rep" in "Q3_report")
 *  3 initials ("ssm" in "super_secret_movie")
 *  4 inside a word                 5 ignoring separators ("myfile" in "my-file")
 *  8 one typo away from a word's start (only when asked, for the "similar names" pass)
 * ".pdf" / "*.pdf" terms filter by extension.
 * A query with "/" ("Download/report") is a partial path: the last part is the name query, each
 * earlier part must be contained in the name of a folder the item is in, in that order.
 */
class SearchQuery private constructor(
    val raw: String,
    val terms: List<String>,
    val extensions: Set<String>,
    /** Folder-name parts of a partial path, normalized, outermost first. */
    val dirSegments: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = terms.isEmpty() && extensions.isEmpty() && dirSegments.isEmpty()
    val hasDirs: Boolean get() = dirSegments.isNotEmpty()

    /**
     * Whether the folders around an item fit [dirSegments]. [nextAncestor] gives the normalized name
     * of the next folder up (nearest first) or null at the top. Taking the nearest folder for each
     * part, from the last part backwards, finds a fit whenever there is one.
     */
    fun dirsMatch(nextAncestor: () -> String?): Boolean {
        var k = dirSegments.lastIndex
        while (k >= 0) {
            val n = nextAncestor() ?: return false
            if (n.contains(dirSegments[k])) k--
        }
        return true
    }

    /** [dirsMatch] for an item known by its path in a file system. */
    fun dirsMatchPath(path: String): Boolean {
        if (dirSegments.isEmpty()) return true
        var end = path.lastIndexOf('/')
        return dirsMatch {
            if (end <= 0) null else {
                val start = path.lastIndexOf('/', end - 1)
                SearchText.normalize(path.substring(start + 1, end)).also { end = start }
            }
        }
    }
    /** Worth a typo-tolerant second pass. */
    val fuzzyEligible: Boolean get() = terms.any { it.length >= 4 }
    private val compactTerms = terms.map { SearchText.compact(it) }
    /** Letter pairs of each term: a name one typo away still shares most of them. */
    private val bigrams = terms.map { t -> (0 until t.length - 1).map { t.substring(it, it + 2) }.distinct() }
    private val phrase = terms.joinToString(" ")

    /**
     * [initials] and [compact] can be passed in precomputed (the index keeps them), which turns the
     * common "no match" case into a few native string searches.
     */
    fun match(
        name: String,
        norm: String = SearchText.normalize(name),
        fuzzy: Boolean = false,
        isDir: Boolean = false,
        initials: String? = null,
        compact: String? = null,
    ): Match? {
        if (extensions.isNotEmpty()) {
            if (isDir) return null
            val dot = norm.lastIndexOf('.')
            if (dot <= 0 || norm.length - dot - 1 > 8 || norm.substring(dot + 1) !in extensions) return null
        }
        if (terms.isEmpty() && extensions.isEmpty()) return Match(6, emptyList())
        if (terms.isEmpty()) return Match(6, listOf(norm.lastIndexOf('.').let { it until norm.length }))
        val stemEnd = norm.lastIndexOf('.').takeIf { it > 0 } ?: norm.length
        if (terms.size == 1) {
            val t = terms[0]
            if (stemEnd == t.length && norm.startsWith(t) || norm == t) return Match(0, listOf(0 until t.length))
        }
        // Cheap rejection first: almost every name fails here, without allocating anything.
        if (!fuzzy) for (k in terms.indices) {
            val t = terms[k]
            if (norm.indexOf(t) >= 0) continue
            val ini = if (t.length in 2..6) (initials?.indexOf(t)?.let { it >= 0 } ?: initialsMatch(name, norm, t)) else false
            if (ini) continue
            val ct = compactTerms[k]
            if (ct.length >= 2 && (compact?.indexOf(ct)?.let { it >= 0 } ?: compactContains(norm, ct))) continue
            return null
        } else for (k in terms.indices) {
            // Typo pass: skip names that share too few letter pairs with a term to be one edit away.
            val t = terms[k]
            if (norm.indexOf(t) >= 0 || t.length < 4) continue
            val pairs = bigrams[k]
            var hits = 0
            for (p in pairs) if (norm.indexOf(p) >= 0) hits++
            if (hits < pairs.size - 2) return null
        }
        val ranges = ArrayList<IntRange>(terms.size)
        var score = 0
        for (k in terms.indices) {
            val t = terms[k]
            val tier = wordTier(name, norm, t, ranges)
                ?: initialsTier(name, norm, t, ranges)
                ?: (if (compactContains(norm, compactTerms[k])) 5 else null)
                ?: (if (fuzzy && t.length >= 4) fuzzyTier(name, norm, t, ranges) else null)
                ?: return null
            score += tier
        }
        if (terms.size > 1 && norm.startsWith(phrase)) score -= 2
        else if (norm.startsWith(terms[0])) score -= 1
        return Match(score.coerceAtLeast(1), ranges.sortedBy { it.first })
    }

    private fun wordTier(name: String, norm: String, t: String, ranges: MutableList<IntRange>): Int? {
        var idx = norm.indexOf(t)
        if (idx < 0) return null
        var best = -1; var bestTier = 4
        while (idx >= 0) {
            if (SearchText.isWordStart(name, idx)) {
                val end = idx + t.length
                val whole = end == norm.length || !norm[end].isLetterOrDigit() ||
                    (end < name.length && SearchText.isWordStart(name, end))
                val tier = if (whole) 1 else 2
                if (tier < bestTier) { bestTier = tier; best = idx }
                if (tier == 1) break
            } else if (best < 0) best = idx
            idx = norm.indexOf(t, idx + 1)
        }
        ranges += best until best + t.length
        return bestTier
    }

    /** [t] spelled by the first letters of consecutive words. */
    private fun initialsMatch(name: String, norm: String, t: String): Boolean = initialsEnd(name, norm, t) >= 0

    /** Index in [norm] of the word start that completes the initials, or -1. */
    private fun initialsEnd(name: String, norm: String, t: String): Int {
        if (t.length !in 2..6) return -1
        var j = 0
        for (i in norm.indices) {
            if (!SearchText.isWordStart(name, i)) continue
            val ch = norm[i]
            j = if (ch == t[j]) j + 1 else if (ch == t[0]) 1 else 0
            if (j == t.length) return i
        }
        return -1
    }

    private fun initialsTier(name: String, norm: String, t: String, ranges: MutableList<IntRange>): Int? {
        var end = initialsEnd(name, norm, t)
        if (end < 0) return null
        // Walk back over the word starts that spelled it, for highlighting.
        var left = t.length
        while (end >= 0 && left > 0) {
            if (SearchText.isWordStart(name, end)) { ranges += end..end; left-- }
            end--
        }
        return 3
    }

    /** [ct] inside [norm] when separators are ignored ("myfile" in "my-file"). */
    private fun compactContains(norm: String, ct: String): Boolean {
        if (ct.length < 2) return false
        val first = ct[0]
        var i = norm.indexOf(first)
        while (i >= 0) {
            var j = 1; var k = i + 1
            while (j < ct.length && k < norm.length) {
                val c = norm[k]
                if (!c.isLetterOrDigit()) { k++; continue }
                if (c != ct[j]) break
                j++; k++
            }
            if (j == ct.length) return true
            i = norm.indexOf(first, i + 1)
        }
        return false
    }

    private fun fuzzyTier(name: String, norm: String, t: String, ranges: MutableList<IntRange>): Int? {
        if (norm.length < t.length - 1) return null
        for (i in norm.indices) {
            if (!SearchText.isWordStart(name, i)) continue
            for (len in (t.length - 1)..(t.length + 1)) {
                if (i + len > norm.length) break
                if (withinOneEdit(norm, i, len, t)) { ranges += i until i + len; return 8 }
            }
        }
        return null
    }

    /** Damerau distance ≤ 1 between norm[start, start+len) and t, without allocating. */
    private fun withinOneEdit(s: String, start: Int, len: Int, t: String): Boolean {
        val n = t.length
        if (kotlin.math.abs(len - n) > 1) return false
        var i = 0; var j = 0; var edits = 0
        while (i < len && j < n) {
            val a = s[start + i]; val b = t[j]
            if (a == b) { i++; j++; continue }
            if (++edits > 1) return false
            when {
                len == n && i + 1 < len && j + 1 < n && s[start + i + 1] == b && t[j + 1] == a -> { i += 2; j += 2 }
                len == n -> { i++; j++ }
                len > n -> i++
                else -> j++
            }
        }
        edits += (len - i) + (n - j)
        return edits <= 1
    }

    companion object {
        private val EXT = Regex("""^\*?\.([a-z0-9]{1,8})$""")

        fun parse(raw: String): SearchQuery {
            val terms = ArrayList<String>(); val exts = LinkedHashSet<String>()
            var nameText = raw.trim()
            var dirs: List<String> = emptyList()
            if ('/' in nameText) {
                val parts = nameText.split('/')
                nameText = parts.last()
                dirs = parts.dropLast(1).map { SearchText.normalize(it.trim()) }.filter { it.isNotEmpty() }
            }
            for (tok in SearchText.normalize(nameText).split(Regex("""\s+"""))) {
                if (tok.isEmpty()) continue
                val ext = EXT.find(tok)?.groupValues?.get(1)
                if (ext != null) exts += ext
                else tok.trim('*').takeIf { it.isNotEmpty() }?.let { terms += it }
            }
            return SearchQuery(raw, terms, exts, dirs)
        }
    }
}
