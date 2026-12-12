package com.trydent.files.ui.update

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.update.InstallPhase
import com.trydent.files.core.update.UpdateOffer
import com.trydent.files.core.util.Format
import com.trydent.files.ui.components.AppBottomSheet
import com.trydent.files.ui.components.IconTile
import com.trydent.files.ui.components.TipIconButton
import com.trydent.files.ui.text.MarkdownPreview
import com.trydent.files.ui.theme.Tone

/** "Subtitle" line shared by the sheet and Settings: "Trydent Files 0.2 · 12.4 MB · Dec 3". */
fun UpdateOffer.summary(withName: Boolean = true): String = buildList {
    if (withName) add("Trydent Files $version")
    if (this@summary.size > 0) add(Format.size(this@summary.size))
    if (published > 0) add(Format.date(published))
}.joinToString(" · ")

/** "3.1 of 12.4 MB" (or "3.1 MB of 12.4 MB" when the units differ). */
fun downloadingText(done: Long, total: Long): String {
    if (total <= 0) return "Downloading… ${Format.size(done)}"
    val (d, du) = Format.sizeParts(done)
    val (t, tu) = Format.sizeParts(total)
    return "Downloading… " + if (du == tu) "$d of $t $tu" else "$d $du of $t $tu"
}

/**
 * Home's update pill, in the top bar's empty row above the title (it stays beside the title when the
 * bar collapses). Shown while a newer, not skipped version is known; it follows the download and
 * install. Tapping it opens [UpdateSheet].
 */
@Composable
fun UpdatePill(modifier: Modifier = Modifier) {
    val c = LocalAppContainer.current
    val st by c.updater.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        c.updater.onResume()
        c.updater.consumeJustUpdated()
        onPauseOrDispose { }
    }
    val offer = st.bannerOffer
    // Keeps the pill's content while it animates out.
    val last = remember { arrayOfNulls<UpdateOffer>(1) }
    if (offer != null) last[0] = offer
    var open by rememberSaveable { mutableStateOf(false) }
    // Skipped (or installed): nothing left to show.
    LaunchedEffect(offer == null) { if (offer == null) open = false }

    AnimatedVisibility(
        visible = offer != null,
        modifier = modifier,
        enter = fadeIn() + scaleIn(initialScale = 0.8f),
        exit = fadeOut() + scaleOut(targetScale = 0.8f),
    ) {
        val o = offer ?: last[0] ?: return@AnimatedVisibility
        val phase = st.install
        val failed = phase is InstallPhase.Failed
        val fg = if (failed) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onTertiaryContainer
        Surface(
            onClick = { open = true },
            shape = CircleShape,
            color = if (failed) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = fg,
            modifier = Modifier.padding(end = 8.dp).heightIn(min = 40.dp),
        ) {
            Row(
                Modifier.padding(start = 12.dp, end = 16.dp).heightIn(min = 40.dp).animateContentSize(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val ring = Modifier.size(18.dp)
                when {
                    phase is InstallPhase.Downloading && phase.total > 0 -> CircularProgressIndicator(
                        progress = { (phase.done.toFloat() / phase.total).coerceIn(0f, 1f) },
                        modifier = ring, color = fg, trackColor = fg.copy(alpha = 0.24f), strokeWidth = 2.5.dp,
                    )
                    phase is InstallPhase.Downloading || phase == InstallPhase.Verifying || phase == InstallPhase.Installing ->
                        CircularProgressIndicator(ring, color = fg, strokeWidth = 2.5.dp)
                    failed -> Icon(Icons.Rounded.ErrorOutline, null, ring)
                    else -> Icon(Icons.Rounded.SystemUpdate, null, ring)
                }
                Spacer(Modifier.width(8.dp))
                Text(pillText(o, phase), style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
    }

    if (open) last[0]?.let { UpdateSheet(it, onDismiss = { open = false }) }
}

private fun pillText(o: UpdateOffer, phase: InstallPhase): String = when (phase) {
    InstallPhase.Idle -> "Update to ${o.version}"
    InstallPhase.NeedsPermission -> "Allow updates"
    is InstallPhase.Downloading ->
        if (phase.total > 0) "${(phase.done * 100 / phase.total).coerceIn(0, 100)}%" else "Downloading"
    InstallPhase.Verifying -> "Checking"
    is InstallPhase.AwaitingConfirm -> "Confirm update"
    InstallPhase.Installing -> "Installing"
    is InstallPhase.Failed -> "Update failed"
}

/** The release (title, size, date, notes) and everything to do with it: update, skip, progress, problems. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun UpdateSheet(offer: UpdateOffer, onDismiss: () -> Unit) {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    val st by c.updater.state.collectAsStateWithLifecycle()
    val phase = st.install
    val open = { url: String -> runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }; Unit }
    val tertiaryButton = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.onTertiary)

    AppBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(Modifier.padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTile(Icons.Rounded.SystemUpdate, Tone(MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.onTertiary))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    offer.title.ifBlank { "Trydent Files ${offer.version}" },
                    style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Text(offer.summary(withName = false), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (offer.htmlUrl.isNotBlank()) TipIconButton(Icons.AutoMirrored.Rounded.OpenInNew, "View on GitHub", onClick = { open(offer.htmlUrl) })
        }
        if (offer.notes.isNotBlank()) {
            // The viewer's Markdown has 20dp side padding; the header uses 24dp.
            MarkdownPreview(offer.notes, rememberScrollState(), onLink = open, modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).padding(horizontal = 4.dp), bottom = 8.dp)
        } else {
            Text(
                "No release notes.", Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (phase) {
                InstallPhase.Idle -> Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { c.updater.skip(); onDismiss() }) { Text("Skip this version") }
                    Spacer(Modifier.weight(1f))
                    Button(onClick = c.updater::install, colors = tertiaryButton) { Text("Update") }
                }
                InstallPhase.NeedsPermission -> {
                    Text("Android needs your OK once before Trydent Files can install its own updates.", style = MaterialTheme.typography.bodyMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = c.updater::cancel) { Text("Not now") }
                        Spacer(Modifier.weight(1f))
                        Button(onClick = c.updater::openInstallPermission, colors = tertiaryButton) { Text("Allow") }
                    }
                }
                is InstallPhase.Downloading -> {
                    if (phase.total > 0) LinearWavyProgressIndicator(
                        progress = { (phase.done.toFloat() / phase.total).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth(),
                    ) else LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(downloadingText(phase.done, phase.total), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = c.updater::cancel) { Text("Cancel") }
                    }
                }
                InstallPhase.Verifying -> {
                    LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                    Text("Checking the download…", style = MaterialTheme.typography.bodyMedium)
                }
                is InstallPhase.AwaitingConfirm -> {
                    Text("Confirm the update in the system dialog", style = MaterialTheme.typography.bodyMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = c.updater::cancel) { Text("Cancel") }
                        Spacer(Modifier.weight(1f))
                        Button(onClick = c.updater::showPrompt, colors = tertiaryButton) { Text("Show prompt") }
                    }
                }
                InstallPhase.Installing -> {
                    LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                    Text("Installing… The app restarts when it's done.", style = MaterialTheme.typography.bodyMedium)
                }
                is InstallPhase.Failed -> {
                    Text(phase.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = c.updater::cancel) { Text("Dismiss") }
                        Spacer(Modifier.weight(1f))
                        Button(onClick = c.updater::install, colors = tertiaryButton) { Text("Try again") }
                    }
                }
            }
        }
    }
}
