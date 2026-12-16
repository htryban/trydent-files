package com.trydent.files.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.trydent.files.core.settings.SortBy
import com.trydent.files.core.settings.SortSpec
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FileItem
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

// Stable instances, so a list can tell the grouping hasn't changed.
private val modifiedDate: (FileItem) -> Long = { it.lastModified }
private val addedDate: (FileItem) -> Long = { it.addedAt ?: it.lastModified }

/** The date a list sorted this way is grouped and labelled by; null when the sort isn't on a date. */
fun SortSpec?.dateOf(): ((FileItem) -> Long)? = when (this?.by) {
    SortBy.Date -> modifiedDate
    SortBy.Added -> addedDate
    else -> null
}

/** The calendar day (local time) of a date; no date at all is [LocalDate.EPOCH]. */
fun dayOf(ms: Long): LocalDate =
    if (ms <= 0) LocalDate.EPOCH else Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()

/** A run of neighbouring items from one day. */
@Immutable
class DayGroup<T>(val day: LocalDate, val items: List<T>)

fun <T> groupByDay(items: List<T>, dateOf: (T) -> Long): List<DayGroup<T>> {
    val out = ArrayList<DayGroup<T>>()
    var day: LocalDate? = null
    var run = ArrayList<T>()
    for (i in items) {
        val d = dayOf(dateOf(i))
        if (d != day) {
            if (day != null) out += DayGroup(day, run)
            day = d; run = ArrayList()
        }
        run += i
    }
    if (day != null) out += DayGroup(day, run)
    return out
}

/** A day's heading above its files, with a checkbox that selects (or deselects) the whole day. */
@Composable
fun DayHeader(day: LocalDate, count: Int, selected: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clickable(onClick = onToggle).padding(start = 20.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            Format.dayHeading(day),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            "  ·  $count",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Checkbox(checked = selected, onCheckedChange = { onToggle() })
    }
}

/** A calendar where only the days in [days] can be picked. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DayPickerDialog(days: Set<LocalDate>, onDismiss: () -> Unit, onPick: (LocalDate) -> Unit) {
    // The picker speaks UTC midnights.
    val utcDays = days.mapTo(HashSet()) { it.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }
    val newest = days.filter { it != LocalDate.EPOCH }.maxOrNull()
    val state = rememberDatePickerState(
        initialSelectedDateMillis = null,
        initialDisplayedMonthMillis = newest?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli(),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis in utcDays
            override fun isSelectableYear(year: Int) = days.any { it.year == year }
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                enabled = state.selectedDateMillis != null,
                onClick = {
                    state.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                },
            ) { Text("Select day") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) { DatePicker(state, title = { Text("Days with files", Modifier.padding(start = 24.dp, top = 16.dp)) }) }
}
