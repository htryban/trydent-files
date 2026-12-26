package com.trydent.files.ui.livelog

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.trydent.files.core.livelog.LogApps
import com.trydent.files.core.livelog.LogEntry
import com.trydent.files.core.livelog.LogFilter
import com.trydent.files.core.livelog.LogLevels
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The filters the Live and Search tabs share. */
@Stable
class LogFilterState {
    var pkgs by mutableStateOf(emptySet<String>())
    var minLevel by mutableStateOf(LogLevels.V)
    var tag by mutableStateOf("")
    var text by mutableStateOf("")
    var regex by mutableStateOf(false)
    var expanded by mutableStateOf(false)

    fun toFilter(since: Long = 0L, until: Long = Long.MAX_VALUE) = LogFilter(pkgs, minLevel, tag.trim(), text.trim(), regex, since, until)

    val activeCount: Int get() = (if (pkgs.isNotEmpty()) 1 else 0) + (if (minLevel > LogLevels.V) 1 else 0) + (if (tag.isNotBlank()) 1 else 0)

    fun clear() { pkgs = emptySet(); minLevel = LogLevels.V; tag = ""; text = ""; regex = false }
}

private val TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(ZoneId.systemDefault())
val DAY_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS").withZone(ZoneId.systemDefault())

fun levelColor(level: Int, neutral: Color): Color = when (level) {
    LogLevels.D -> Color(0xFF42A5F5)
    LogLevels.I -> Color(0xFF66BB6A)
    LogLevels.W -> Color(0xFFFFB300)
    LogLevels.E -> Color(0xFFEF5350)
    LogLevels.F -> Color(0xFFE040FB)
    else -> neutral
}

/** One log line, compact: time, level, app, tag, message. Tap to open it fully. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LogLineRow(
    e: LogEntry,
    apps: LogApps,
    expanded: Boolean,
    onClick: () -> Unit,
    onFilterApp: () -> Unit,
    onFilterTag: () -> Unit,
    onCopy: () -> Unit,
) {
    val neutral = MaterialTheme.colorScheme.onSurfaceVariant
    val color = levelColor(e.level, neutral)
    val label = remember(e.pkg) { apps.label(e.pkg) }
    val text = remember(e, label, expanded, neutral) {
        buildAnnotatedString {
            withStyle(SpanStyle(color = neutral)) { append(TIME.format(java.time.Instant.ofEpochMilli(e.time))); append(' ') }
            withStyle(SpanStyle(color = color, fontWeight = FontWeight.Bold)) { append(e.levelChar); append(' ') }
            withStyle(SpanStyle(color = neutral)) { append(label); append(" · ") }
            withStyle(SpanStyle(color = color)) { append(e.tag); append(": ") }
            append(e.msg)
        }
    }
    Column(
        Modifier.fillMaxWidth()
            .combinedClickable(onClick = onClick)
            .then(if (e.level >= LogLevels.E) Modifier.background(color.copy(alpha = 0.08f)) else Modifier)
            .padding(horizontal = 10.dp, vertical = 2.dp),
    ) {
        Text(
            text, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp,
            maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis,
        )
        if (expanded) {
            Text(
                "${DAY_TIME.format(java.time.Instant.ofEpochMilli(e.time))} · ${e.pkg} · uid ${e.uid} · pid ${e.pid} · tid ${e.tid}",
                style = MaterialTheme.typography.labelSmall, color = neutral, fontFamily = FontFamily.Monospace,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onCopy) { Icon(Icons.Rounded.ContentCopy, null, Modifier.size(16.dp)); Spacer(Modifier.size(6.dp)); Text("Copy") }
                TextButton(onClick = onFilterApp) { Text("Only this app") }
                TextButton(onClick = onFilterTag) { Text("Only this tag") }
            }
        }
    }
}

/** The filters: a text box and, behind the button next to it, level, tag and app. [regexAllowed] is the live view's. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FilterBar(state: LogFilterState, apps: LogApps, regexAllowed: Boolean, onPickApps: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = state.text, onValueChange = { state.text = it },
                modifier = Modifier.weight(1f), singleLine = true,
                placeholder = { Text(if (state.regex) "Regex" else "Search messages") },
                leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = if (state.text.isNotEmpty()) ({
                    androidx.compose.material3.IconButton(onClick = { state.text = "" }) { Icon(Icons.Rounded.Close, "Clear") }
                }) else null,
            )
            com.trydent.files.ui.components.TipIconButton(
                Icons.Rounded.FilterList,
                if (state.activeCount > 0) "Filters (${state.activeCount})" else "Filters",
                onClick = { state.expanded = !state.expanded },
                tint = if (state.activeCount > 0) MaterialTheme.colorScheme.primary else Color.Unspecified,
            )
        }
        if (state.expanded) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                for (l in LogLevels.shown) FilterChip(
                    selected = state.minLevel == l, onClick = { state.minLevel = if (state.minLevel == l) LogLevels.V else l },
                    label = { Text(LogLevels.char(l) + if (l == LogLevels.V) "" else "+") },
                )
                if (regexAllowed) FilterChip(selected = state.regex, onClick = { state.regex = !state.regex }, label = { Text("Regex") })
            }
            OutlinedTextField(
                value = state.tag, onValueChange = { state.tag = it },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp), singleLine = true,
                placeholder = { Text("Tag contains") },
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                for (p in state.pkgs.sorted()) InputChip(
                    selected = true, onClick = { state.pkgs = state.pkgs - p },
                    label = { Text(apps.label(p)) },
                    trailingIcon = { Icon(Icons.Rounded.Close, "Remove", Modifier.size(16.dp)) },
                )
                AssistChip(onClick = onPickApps, label = { Text(if (state.pkgs.isEmpty()) "Any app" else "Add app") })
                if (state.activeCount > 0 || state.text.isNotEmpty()) TextButton(onClick = { state.clear() }) { Text("Reset") }
            }
        }
    }
}

/** A row of chips that scrolls sideways. */
@Composable
fun ChipRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { content() }
}

/** The whole line as a log file has it, for Copy. */
fun plainLine(e: LogEntry) = "${DAY_TIME.format(java.time.Instant.ofEpochMilli(e.time))} ${e.pkg} ${e.pid} ${e.tid} ${e.levelChar} ${e.tag}: ${e.msg}"

/** "3:46 PM" today (or on the same day as [sameDayAs]), "Dec 19, 3:46 PM" this year, else with the year. */
fun shortWhen(ms: Long, sameDayAs: Long = System.currentTimeMillis()): String {
    val a = java.util.Calendar.getInstance().apply { timeInMillis = ms }
    val b = java.util.Calendar.getInstance().apply { timeInMillis = sameDayAs }
    val sameYear = a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR)
    val sameDay = sameYear && a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR)
    val pattern = when {
        sameDay -> android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), "jmm")
        sameYear -> android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), "MMMdjmm")
        else -> android.text.format.DateFormat.getBestDateTimePattern(java.util.Locale.getDefault(), "yMMMdjmm")
    }
    return java.text.SimpleDateFormat(pattern, java.util.Locale.getDefault()).format(ms)
}
