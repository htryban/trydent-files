package com.trydent.files.core.livelog

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** One log line. [level] is Android's priority (2 = V ... 7 = F). */
data class LogEntry(
    val id: Long,
    val time: Long,
    val uid: Int,
    val pkg: String,
    val pid: Int,
    val tid: Int,
    val level: Int,
    val tag: String,
    val msg: String,
) {
    val levelChar: Char get() = LogLevels.char(level)
}

object LogLevels {
    const val V = 2
    const val D = 3
    const val I = 4
    const val W = 5
    const val E = 6
    const val F = 7
    val shown = listOf(V, D, I, W, E)
    fun char(level: Int): Char = when (level) { V -> 'V'; D -> 'D'; I -> 'I'; W -> 'W'; E -> 'E'; F -> 'F'; else -> '?' }
    fun of(c: Char): Int = when (c) { 'V' -> V; 'D' -> D; 'I' -> I; 'W' -> W; 'E' -> E; 'F' -> F; else -> 0 }
}

/** What the parser makes of `logcat -v threadtime -v uid -v year`, before the app is looked up. */
class RawLine(val time: Long, val uid: Int, val pid: Int, val tid: Int, val level: Int, val tag: String, val msg: String, val uidName: String?)

/**
 * Parses `logcat -v threadtime -v uid -v year` lines, e.g.
 *
 *     2026-12-20 15:46:23.617 10264 13909 31870 I fpp     : Ranging Results Update
 *     2026-12-20 14:36:34.097 radio  6189 17283 D MmsService: handleCarrierConfigChanged()
 *
 * The uid column is a number, or a name for the system's own (gps, radio, wifi, root...). A user's
 * clone has the user number in front (1010264 = user 10, app 10264). Not thread safe.
 */
class LogcatParser(private val zone: ZoneId = ZoneId.systemDefault()) {
    private var dayKey = ""
    private var dayStart = 0L

    /** Null for the "--------- beginning of ..." lines and anything else that isn't a log line. */
    fun parse(line: String): RawLine? {
        val m = LINE.matchEntire(line) ?: return null
        val g = m.groupValues
        val day = g[1]
        if (day != dayKey) {
            dayStart = runCatching { LocalDate.parse(day).atStartOfDay(zone).toInstant().toEpochMilli() }.getOrNull() ?: return null
            dayKey = day
        }
        val time = dayStart + g[2].toInt() * 3_600_000L + g[3].toInt() * 60_000L + g[4].toInt() * 1000L + g[5].toInt()
        val uidText = g[6]
        val uid = uidText.toIntOrNull()
        return RawLine(
            time = time,
            uid = uid ?: nameToUid(uidText),
            pid = g[7].toInt(), tid = g[8].toInt(),
            level = LogLevels.of(g[9][0]),
            tag = g[10], msg = g[11],
            uidName = if (uid == null) uidText else null,
        )
    }

    companion object {
        /** date, h, m, s, ms, uid, pid, tid, level, tag, message (empty when logcat trimmed it). */
        val LINE = Regex("""^(\d{4}-\d\d-\d\d) (\d\d):(\d\d):(\d\d)\.(\d{3}) +(\S+) +(\d+) +(\d+) ([VDIWEFS]) (.*?) *:(?: (.*))?$""")

        // The names logcat prints instead of a number (android_filesystem_config.h).
        private val NAMES = mapOf(
            "root" to 0, "daemon" to 1, "system" to 1000, "radio" to 1001, "bluetooth" to 1002, "graphics" to 1003, "input" to 1004,
            "audio" to 1005, "camera" to 1006, "log" to 1007, "compass" to 1008, "mount" to 1009, "wifi" to 1010, "adb" to 1011,
            "install" to 1012, "media" to 1013, "dhcp" to 1014, "shell" to 2000, "cache" to 2001, "diag" to 2002, "gps" to 1021,
            "lmkd" to 1069, "mediacodec" to 1046, "keystore" to 1017, "nfc" to 1027, "drm" to 1019, "vpn" to 1016,
        )

        fun nameToUid(name: String): Int = NAMES[name] ?: -1
    }
}
