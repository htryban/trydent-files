package com.trydent.files.core.util

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

object Format {
    private val units = arrayOf("B", "KB", "MB", "GB", "TB", "PB")

    /** Decimal units, like Android's own storage screens. */
    fun size(bytes: Long): String {
        if (bytes < 1000) return "$bytes B"
        var v = bytes.toDouble()
        var i = 0
        while (v >= 1000 && i < units.lastIndex) { v /= 1000; i++ }
        return if (v >= 100) "%.0f %s".format(Locale.getDefault(), v, units[i])
        else "%.1f %s".format(Locale.getDefault(), v, units[i])
    }

    /** Size split into number and unit, for big headline numbers. */
    fun sizeParts(bytes: Long): Pair<String, String> = size(bytes).split(' ').let { it[0] to it.getOrElse(1) { "" } }

    private val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
    private val monthDay = DateTimeFormatter.ofPattern("MMM d")
    private val full = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    private val fullDateTime = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)

    /** "3:41 PM" today, "Dec 3" this year, "Dec 3, 2025" otherwise. */
    fun date(ms: Long): String {
        if (ms <= 0) return ""
        val zone = ZoneId.systemDefault()
        val dt = Instant.ofEpochMilli(ms).atZone(zone)
        val today = LocalDate.now(zone)
        return when {
            dt.toLocalDate() == today -> dt.format(time)
            dt.year == today.year -> dt.format(monthDay)
            else -> dt.format(full)
        }
    }

    private val monthYear = DateTimeFormatter.ofPattern("MMM yyyy")

    /** Coarse, for jumping through dates: "Today", "Yesterday", "Dec 3" this year, "Mar 2024" before. */
    fun dateHeading(ms: Long): String {
        if (ms <= 0) return "—"
        val zone = ZoneId.systemDefault()
        val d = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        val today = LocalDate.now(zone)
        return when {
            d == today -> "Today"
            d == today.minusDays(1) -> "Yesterday"
            d.year == today.year -> d.format(monthDay)
            else -> d.format(monthYear)
        }
    }

    private val weekdayMonthDay = DateTimeFormatter.ofPattern("EEE, MMM d")
    private val weekdayFull = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy")

    /** The day that stands for "no date". Not LocalDate.EPOCH: that field only exists since Android 14. */
    val noDate: LocalDate = LocalDate.ofEpochDay(0)

    /** A day's heading above its files (dateHeading is too coarse for that: "Mar 2024" for every day in March). */
    fun dayHeading(d: LocalDate): String {
        if (d == noDate) return "No date"
        val today = LocalDate.now()
        return when {
            d == today -> "Today"
            d == today.minusDays(1) -> "Yesterday"
            d.year == today.year -> d.format(weekdayMonthDay)
            else -> d.format(weekdayFull)
        }
    }

    fun dateTime(ms: Long): String =
        if (ms <= 0) "" else Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(fullDateTime)

    fun items(n: Int) = if (n == 1) "1 item" else "$n items"
}
