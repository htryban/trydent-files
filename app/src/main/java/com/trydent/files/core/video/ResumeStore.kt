package com.trydent.files.core.video

import android.content.Context
import androidx.core.content.edit

/**
 * Where long videos were left, for the last [LIMIT] ones: one preferences string with a line per
 * video, oldest first ("position<TAB>location").
 */
class ResumeStore(context: Context) {
    private val prefs = context.getSharedPreferences("video_resume", Context.MODE_PRIVATE)

    private fun read(): MutableList<Pair<String, Long>> =
        (prefs.getString(KEY, "") ?: "").lineSequence().mapNotNull { line ->
            val pos = line.substringBefore('\t').toLongOrNull() ?: return@mapNotNull null
            line.substringAfter('\t', "").takeIf { it.isNotEmpty() }?.let { it to pos }
        }.toMutableList()

    @Synchronized
    fun get(location: String): Long? = read().firstOrNull { it.first == location }?.second

    /** Remembers [positionMs], or forgets the video when it's short, barely started or finished. */
    @Synchronized
    fun update(location: String, positionMs: Long, durationMs: Long, finished: Boolean) {
        val list = read().filter { it.first != location }.toMutableList()
        val keep = !finished && durationMs > MIN_DURATION && positionMs >= MIN_POSITION && positionMs <= durationMs - END_MARGIN
        if (keep) list += location to positionMs
        val text = list.takeLast(LIMIT).joinToString("\n") { "${it.second}\t${it.first}" }
        if (text != (prefs.getString(KEY, "") ?: "")) prefs.edit { putString(KEY, text) }
    }

    private companion object {
        const val KEY = "positions"
        const val LIMIT = 50
        const val MIN_DURATION = 120_000L
        const val MIN_POSITION = 5_000L
        const val END_MARGIN = 10_000L
    }
}
