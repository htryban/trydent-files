package com.trydent.files.core.livelog

/**
 * What the Live and Search tabs narrow the lines down to. [matches] runs on live lines; the store turns
 * the same filter into SQL (text goes through the full-text index there, as words that start with what's typed).
 */
data class LogFilter(
    /** Package names; empty = every app. */
    val pkgs: Set<String> = emptySet(),
    val minLevel: Int = LogLevels.V,
    /** Part of the tag, any case. */
    val tag: String = "",
    val text: String = "",
    /** [text] is a regular expression (live view only). */
    val regex: Boolean = false,
    val since: Long = 0L,
    val until: Long = Long.MAX_VALUE,
) {
    private val pattern: Regex? by lazy(LazyThreadSafetyMode.NONE) {
        if (regex && text.isNotEmpty()) runCatching { Regex(text, RegexOption.IGNORE_CASE) }.getOrNull() else null
    }

    val isEmpty: Boolean get() = pkgs.isEmpty() && minLevel <= LogLevels.V && tag.isEmpty() && text.isEmpty() && since == 0L && until == Long.MAX_VALUE

    fun matches(e: LogEntry): Boolean {
        if (e.level < minLevel) return false
        if (pkgs.isNotEmpty() && e.pkg !in pkgs) return false
        if (e.time < since || e.time > until) return false
        if (tag.isNotEmpty() && !e.tag.contains(tag, ignoreCase = true)) return false
        if (text.isNotEmpty()) {
            val p = pattern
            if (p != null) { if (!p.containsMatchIn(e.msg)) return false }
            else if (!e.msg.contains(text, ignoreCase = true)) return false
        }
        return true
    }

    /** A short description for a saved log's default name: "DashcamSync", "Trydent Files, Warn+". */
    fun describe(labelOf: (String) -> String): String {
        val parts = mutableListOf<String>()
        if (pkgs.isNotEmpty()) parts += pkgs.take(2).joinToString(" ", transform = labelOf) + if (pkgs.size > 2) " +${pkgs.size - 2}" else ""
        if (tag.isNotEmpty()) parts += tag
        if (text.isNotEmpty()) parts += text
        if (minLevel > LogLevels.V) parts += LogLevels.char(minLevel) + "+"
        return parts.joinToString(" ").ifEmpty { "All logs" }
    }
}
