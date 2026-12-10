package com.trydent.files.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.autobackup.PlanActivity
import com.trydent.files.core.autobackup.PlanDirection
import com.trydent.files.core.ops.OpProgress
import com.trydent.files.core.util.Format
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.Route
import com.trydent.files.ui.Tab
import com.trydent.files.ui.components.AppBottomSheet
import com.trydent.files.ui.components.IconTile
import com.trydent.files.ui.theme.Tone

/** One thing moving data right now, boiled down for the pill and the sheet. */
private data class Running(
    val key: String,
    val planId: String?,
    /** Short name for the pill ("Copying 3 items", plan name). */
    val label: String,
    /** Sheet title. */
    val title: String,
    val kind: String?,
    val icon: ImageVector,
    val fraction: Float?,
    val waiting: String?,
    val detail: String,
)

/** Debug route "pill:sheet" bumps this; the pill opens its sheet when it sees a new value. */
object TransferPillDebug {
    var openRequests by mutableIntStateOf(0)
}

@Composable
private fun rememberRunning(): List<Running> {
    val c = LocalAppContainer.current
    val progress by c.ops.progress.collectAsStateWithLifecycle()
    val plans by c.backups.plans.collectAsStateWithLifecycle()
    val status by c.backups.status.collectAsStateWithLifecycle()
    val p = progress
    return remember(p, plans, status) {
        buildList {
            if (p != null) add(jobRunning(p))
            for (plan in plans) {
                val act = status[plan.id]?.activity ?: continue
                val download = plan.direction == PlanDirection.Download
                val kind = if (download) "Downloading" else "Backing up"
                val icon = if (download) Icons.Rounded.CloudDownload else Icons.Rounded.CloudUpload
                when (act) {
                    is PlanActivity.Preparing -> add(Running("plan:${plan.id}", plan.id, plan.name, plan.name, kind, icon, null, null, act.what))
                    is PlanActivity.Scanning -> add(
                        Running("plan:${plan.id}", plan.id, plan.name, plan.name, kind, icon, null, null,
                            if (act.filesSeen > 0) "Scanning · ${act.filesSeen} files" else "Scanning"),
                    )
                    is PlanActivity.Copying -> {
                        val f = when {
                            act.bytesTotal > 0 -> (act.bytesDone.toFloat() / act.bytesTotal).coerceIn(0f, 1f)
                            act.filesTotal > 0 -> (act.filesDone.toFloat() / act.filesTotal).coerceIn(0f, 1f)
                            else -> null
                        }
                        val detail = buildList {
                            if (act.bytesTotal > 0) add("${Format.size(act.bytesDone)} of ${Format.size(act.bytesTotal)}")
                            if (act.filesTotal > 0) add("${act.filesDone} of ${act.filesTotal} files")
                            if (!act.current.isNullOrEmpty()) add(act.current)
                        }.joinToString(" · ")
                        add(Running("plan:${plan.id}", plan.id, plan.name, plan.name, kind, icon, f, null, detail))
                    }
                    else -> {}
                }
            }
        }
    }
}

private fun jobRunning(p: OpProgress): Running {
    val detail = buildString {
        if (p.bytesTotal > 0) append("${Format.size(p.bytesDone)} of ${Format.size(p.bytesTotal)}")
        if (p.filesTotal > 0) {
            if (isNotEmpty()) append(" · ")
            append("${p.filesDone} of ${p.filesTotal} files")
        }
        if (p.waiting != null) append(if (isEmpty()) p.waiting else " · ${p.waiting}")
        else if (p.currentName.isNotEmpty()) append(if (isEmpty()) p.currentName else " · ${p.currentName}")
    }
    return Running("job", null, p.title, p.notifyTitle.ifBlank { p.title }, null, Icons.Rounded.ContentCopy, p.fraction, p.waiting, detail)
}

/**
 * Home's transfer pill, next to the update pill: shown while a copy, move, backup or download is
 * actually moving data. Tapping it opens [TransferSheet].
 */
@Composable
fun TransferPill(modifier: Modifier = Modifier) {
    val running = rememberRunning()
    var open by rememberSaveable { mutableStateOf(false) }
    // The sheet has nothing left to show.
    LaunchedEffect(running.isEmpty()) { if (running.isEmpty()) open = false }
    val debugRequests = TransferPillDebug.openRequests
    LaunchedEffect(debugRequests) { if (debugRequests > 0 && running.isNotEmpty()) open = true }
    // Keeps the pill's content while it animates out.
    val last = remember { arrayOfNulls<List<Running>>(1) }
    if (running.isNotEmpty()) last[0] = running

    AnimatedVisibility(
        visible = running.isNotEmpty(),
        modifier = modifier,
        enter = fadeIn() + scaleIn(initialScale = 0.8f),
        exit = fadeOut() + scaleOut(targetScale = 0.8f),
    ) {
        val items = running.ifEmpty { last[0] } ?: return@AnimatedVisibility
        val first = items.first()
        val fg = MaterialTheme.colorScheme.onSecondaryContainer
        Surface(
            onClick = { open = true },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = fg,
            modifier = Modifier.padding(end = 8.dp).heightIn(min = 40.dp),
        ) {
            Row(
                Modifier.padding(start = 12.dp, end = 16.dp).heightIn(min = 40.dp).animateContentSize(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val ring = Modifier.size(18.dp)
                val f = first.fraction
                when {
                    first.waiting != null -> Icon(Icons.Rounded.Pause, null, ring)
                    f != null -> CircularProgressIndicator(
                        progress = { f }, modifier = ring, color = fg, trackColor = fg.copy(alpha = 0.24f), strokeWidth = 2.5.dp,
                    )
                    else -> CircularProgressIndicator(ring, color = fg, strokeWidth = 2.5.dp)
                }
                Spacer(Modifier.width(8.dp))
                val extra = if (items.size > 1) " +${items.size - 1}" else ""
                val style = MaterialTheme.typography.labelLarge
                when {
                    first.waiting != null -> Text(
                        first.waiting, Modifier.widthIn(max = 200.dp), style = style, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    f != null -> {
                        // The percent stays whole; only the name gives way.
                        Text("${(f * 100).toInt()}% · ", style = style, maxLines = 1, softWrap = false)
                        Text(first.label, Modifier.widthIn(max = 150.dp), style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    first.kind != null -> {
                        Text("Scanning · ", style = style, maxLines = 1, softWrap = false)
                        Text(first.label, Modifier.widthIn(max = 130.dp), style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    else -> Text(first.label, Modifier.widthIn(max = 200.dp), style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (extra.isNotEmpty()) Text(extra, style = style, maxLines = 1, softWrap = false)
            }
        }
    }

    if (open) TransferSheet(onDismiss = { open = false })
}

/** Everything running now, each with its progress and a Cancel (and Details for a backup). */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TransferSheet(onDismiss: () -> Unit) {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val running = rememberRunning()
    val tone = Tone(MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)

    AppBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text("Transfers", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleLarge)
        Column(
            Modifier.fillMaxWidth().heightIn(max = 480.dp).verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            for (r in running) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconTile(r.icon, tone)
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(r.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            r.kind?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            if (r.detail.isNotEmpty()) Text(
                                r.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    val f = r.fraction
                    if (f != null) LinearWavyProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth())
                    else LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                        if (r.planId != null) {
                            TextButton(onClick = {
                                onDismiss()
                                if (nav.tab != Tab.Browse) nav.selectTab(Tab.Browse)
                                nav.push(Route.BackupHistory(r.planId))
                            }) { Text("Details") }
                        }
                        TextButton(onClick = { if (r.planId != null) c.backups.cancel(r.planId) else c.ops.cancel() }) { Text("Cancel") }
                    }
                }
            }
        }
    }
}
