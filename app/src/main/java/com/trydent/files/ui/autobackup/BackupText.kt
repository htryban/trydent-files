package com.trydent.files.ui.autobackup

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.trydent.files.AppContainer
import com.trydent.files.core.autobackup.BackupPlan
import com.trydent.files.core.autobackup.BackupRun
import com.trydent.files.core.autobackup.BackupSources
import com.trydent.files.core.autobackup.DownloadPaths
import com.trydent.files.core.autobackup.PlanDirection
import com.trydent.files.core.autobackup.NetworkRule
import com.trydent.files.core.autobackup.PlanActivity
import com.trydent.files.core.autobackup.PlanStatus
import com.trydent.files.core.autobackup.RunResult
import com.trydent.files.core.autobackup.ScheduleKind
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import com.trydent.files.ui.components.RoutePart
import com.trydent.files.ui.components.folderPart
import com.trydent.files.ui.components.joinParts
import com.trydent.files.ui.components.placeParts
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/** The phone's 12 or 24 hour setting. */
@Composable
fun rememberIs24Hour(): Boolean {
    val context = LocalContext.current
    return remember { DateFormat.is24HourFormat(context) }
}

/** "2:00" in 24 hour mode, "2:00 AM" otherwise. */
fun clockText(minuteOfDay: Int, is24: Boolean): String {
    val h = (minuteOfDay / 60).coerceIn(0, 23)
    val m = (minuteOfDay % 60).coerceIn(0, 59)
    if (is24) return "%d:%02d".format(h, m)
    val h12 = if (h % 12 == 0) 12 else h % 12
    return "%d:%02d %s".format(h12, m, if (h < 12) "AM" else "PM")
}

/**
 * "Today 2:04", "Tonight 2:00", "Tomorrow 2:00", "Yesterday 2:04", a weekday inside the coming
 * or past week ("Sun 2:00"), otherwise the date and time.
 */
fun whenText(ms: Long, now: Long, is24: Boolean): String {
    val zone = ZoneId.systemDefault()
    val at = Instant.ofEpochMilli(ms).atZone(zone)
    val day = at.toLocalDate()
    val today = LocalDate.now(zone)
    val clock = clockText(at.hour * 60 + at.minute, is24)
    val diff = day.toEpochDay() - today.toEpochDay()
    return when {
        diff == 0L -> if (ms > now && (at.hour >= 21 || at.hour < 5)) "Tonight $clock" else "Today $clock"
        diff == 1L -> "Tomorrow $clock"
        diff == -1L -> "Yesterday $clock"
        diff in 2..6 || diff in -6..-2 -> day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.getDefault()) + " " + clock
        else -> Format.date(ms) + " " + clock
    }
}

fun dayName(iso: Int, style: TextStyle = TextStyle.SHORT): String =
    DayOfWeek.of(iso.coerceIn(1, 7)).getDisplayName(style, Locale.getDefault())

/** "Daily at 2:00 · Charging · Wi-Fi", "Weekly on Sun at 2:00", "Every 6 hours", "Manual". */
fun scheduleSummary(plan: BackupPlan, is24: Boolean): String {
    val s = plan.schedule
    val at = clockText(s.minuteOfDay, is24)
    val head = when (s.kind) {
        ScheduleKind.Manual -> return "Manual"
        ScheduleKind.Daily -> "Daily at $at"
        ScheduleKind.Weekly -> {
            val days = s.days.filter { it in 1..7 }.sorted()
            if (days.size == 7) "Daily at $at" else "Weekly on " + days.joinToString(", ") { dayName(it) } + " at $at"
        }
        ScheduleKind.Hours -> if (s.everyHours == 1) "Every hour" else "Every ${s.everyHours} hours"
    }
    val c = plan.conditions
    return listOfNotNull(
        head,
        "Charging".takeIf { c.charging },
        when (c.network) {
            NetworkRule.Any -> null
            NetworkRule.Unmetered -> "Wi-Fi"
            NetworkRule.HomeWifi -> "Home Wi-Fi"
        },
    ).joinToString(" · ")
}

/** "Whole phone", "DCIM, Pictures", "DCIM and 3 more". */
fun sourceSummary(src: BackupSources): String {
    val files = fileSummary(src)
    if (src.setup.isEmpty()) return files
    return if (files == "Nothing chosen") "Phone setup" else "$files and phone setup"
}

private fun fileSummary(src: BackupSources): String {
    if (src.wholeDevice) return "Whole phone"
    val names = src.folders.map { it.name }
    return when {
        names.isEmpty() -> "Nothing chosen"
        names.size <= 2 -> names.joinToString(", ")
        else -> "${names[0]} and ${names.size - 1} more"
    }
}

/** A plan's sources in words: folders on this phone, or for a download the connection and folder ("RAFT/Music"). */
fun sourceSummary(c: AppContainer, plan: BackupPlan): String {
    if (plan.direction != PlanDirection.Download) return sourceSummary(plan.sources)
    val names = plan.sources.folders.map { DownloadPaths.sourceText(it, c.fileSystems.find(it.fsId)?.label ?: "Not connected") }
    return when {
        names.isEmpty() -> "Nothing chosen"
        names.size <= 2 -> names.joinToString(", ")
        else -> "${names[0]} and ${names.size - 1} more"
    }
}

/** The card line: "DCIM, Pictures → RAFT › Backups" for a backup, "RAFT/Music → Music" for a download. */
fun routeText(c: AppContainer, plan: BackupPlan): String {
    if (plan.direction != PlanDirection.Download) return sourceSummary(plan.sources) + " → " + destinationText(c, plan)
    val to = plan.destination?.name?.takeIf { it.isNotEmpty() && it != "/" } ?: plan.destination?.let { "Phone" } ?: "Not chosen"
    return sourceSummary(c, plan) + " → " + to
}

/**
 * [routeText] with links: each source folder and each folder of the destination opens in the browser.
 * Phone setup and "and 3 more" stay plain.
 */
fun routeParts(c: AppContainer, plan: BackupPlan): List<RoutePart> {
    val src = plan.sources
    val download = plan.direction == PlanDirection.Download
    val from: List<RoutePart> = when {
        !download && src.wholeDevice -> listOfNotNull(
            RoutePart("Whole phone", FsLocation(LocalFileSystem.ID, c.storage.primaryPath)),
            RoutePart(" and phone setup").takeIf { src.setup.isNotEmpty() },
        )
        download -> joinParts(src.folders.map { loc ->
            val label = c.fileSystems.find(loc.fsId)?.label
            if (label == null) RoutePart(DownloadPaths.sourceText(loc, "Not connected"))
            else RoutePart(DownloadPaths.sourceText(loc, label), loc)
        })
        src.folders.isEmpty() -> listOf(RoutePart(if (src.setup.isEmpty()) "Nothing chosen" else "Phone setup"))
        else -> joinParts(src.folders.map { c.folderPart(it) }) + listOfNotNull(RoutePart(" and phone setup").takeIf { src.setup.isNotEmpty() })
    }
    val to = plan.destination?.let { c.placeParts(it) } ?: listOf(RoutePart("Not chosen"))
    return from + RoutePart(" → ") + to
}

/** "RAFT › Backups › razr": the file system's name and the last two folders. */
fun destinationText(c: AppContainer, plan: BackupPlan): String {
    val d = plan.destination ?: return "Not chosen"
    val label = c.fileSystems.find(d.fsId)?.label ?: return "Not connected"
    val tail = d.path.trim('/').split('/').filter { it.isNotEmpty() }.takeLast(2)
    return (listOf(label) + tail).joinToString(" › ")
}

fun durationText(ms: Long): String {
    val s = ms / 1000
    return when {
        s < 60 -> "$s s"
        s < 3600 -> "${s / 60} min"
        else -> "${s / 3600} h" + (s % 3600 / 60).takeIf { it > 0 }?.let { " $it min" }.orEmpty()
    }
}

fun count(n: Int) = "%,d".format(n)

/** "120 files, 340 MB". */
fun copiedText(run: BackupRun) =
    "${count(run.filesCopied)} ${if (run.filesCopied == 1) "file" else "files"}, ${Format.size(run.bytesCopied)}"

/** "Last: Today 2:04 · 120 files, 340 MB", "Up to date", or the failure in a few words. */
fun lastRunText(run: BackupRun, now: Long, is24: Boolean): String {
    val at = whenText(run.endedAt, now, is24)
    return when (run.result) {
        RunResult.Done ->
            (if (run.filesCopied == 0 && run.filesDeleted == 0) "Up to date · $at" else "Last: $at · ${copiedText(run)}") + freedText(run)
        RunResult.DoneWithErrors -> "Last: $at · ${copiedText(run)}, ${run.errorCount} ${if (run.errorCount == 1) "error" else "errors"}" + freedText(run)
        RunResult.Failed -> "Failed $at" + run.message?.let { ": $it" }.orEmpty()
        RunResult.Cancelled -> "Stopped $at"
        RunResult.Skipped -> if (run.errorCount > 0) "Skipped $at after ${triesText(run.errorCount)}" else "Skipped $at" + run.message?.let { ": $it" }.orEmpty()
        RunResult.Retrying -> "Not started: ${run.message ?: "the destination didn't answer"} · ${triesText(run.errorCount)}"
        RunResult.Retried -> "Started late $at after ${triesText(run.errorCount)}"
    }
}

/** " · freed 3.2 GB", or nothing when the run deleted nothing from the phone. */
fun freedText(run: BackupRun) = if (run.filesFreed > 0) " · freed ${Format.size(run.bytesFreed)}" else ""

fun triesText(n: Int) = if (n == 1) "1 failed try" else "${count(n)} failed tries"

/** "Waiting for charging and phone not in use". */
fun waitingForText(missing: List<String>): String = when (missing.size) {
    0 -> "Starting soon"
    1 -> "Waiting for ${missing[0]}"
    else -> "Waiting for " + missing.dropLast(1).joinToString(", ") + " and " + missing.last()
}

/** True when the last run should be drawn in the error colour. */
fun PlanStatus.lastFailed() = lastRun?.result.let { it == RunResult.Failed || it == RunResult.DoneWithErrors || it == RunResult.Retrying }

/** Home's Backups row: what is going on, in one line. */
fun homeSubtitle(plans: List<BackupPlan>, status: Map<String, PlanStatus>, now: Long, is24: Boolean): String {
    if (plans.isEmpty()) return "Copy your phone to a NAS or cloud on a schedule"
    // "Downloading" when the plan that is busy pulls files to the phone.
    fun verb(id: String) = if (plans.firstOrNull { it.id == id }?.direction == PlanDirection.Download) "Downloading" else "Backing up"
    val copying = status.entries.firstOrNull { it.value.activity is PlanActivity.Copying }
    if (copying != null) {
        val c = copying.value.activity as PlanActivity.Copying
        val pct = if (c.bytesTotal > 0) (c.bytesDone * 100 / c.bytesTotal).toInt().coerceIn(0, 100) else null
        return if (pct != null) "${verb(copying.key)} · $pct%" else verb(copying.key)
    }
    status.entries.firstOrNull { it.value.activity is PlanActivity.Scanning }?.let { return "${verb(it.key)} · checking files" }
    val next = plans.filter { it.enabled }
        .mapNotNull { p -> status[p.id]?.nextRun?.let { p to it } }
        .minByOrNull { it.second }
    if (next != null) return "Next: ${whenText(next.second, now, is24)} · ${next.first.name}"
    return if (plans.size == 1) "1 backup" else "${plans.size} backups"
}
