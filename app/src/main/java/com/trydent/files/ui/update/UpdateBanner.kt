package com.trydent.files.ui.update

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.update.InstallPhase
import com.trydent.files.core.update.UpdateOffer
import com.trydent.files.core.util.Format
import com.trydent.files.ui.components.IconTile
import com.trydent.files.ui.text.MarkdownPreview

/** "Subtitle" line shared by the banner and Settings: "Trydent Files 0.2 · 12.4 MB · Dec 3". */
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

/** Home's update card: first thing on the screen while a newer, not skipped version is known. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun UpdateBanner(modifier: Modifier = Modifier) {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    val st by c.updater.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        c.updater.onResume()
        c.updater.consumeJustUpdated()
        onPauseOrDispose { }
    }
    val offer = st.bannerOffer
    // Keeps the card's content while it animates out.
    val last = remember { arrayOfNulls<UpdateOffer>(1) }
    if (offer != null) last[0] = offer
    var notes by rememberSaveable { mutableStateOf(false) }

    AnimatedVisibility(
        visible = offer != null,
        modifier = modifier,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
    ) {
        val o = offer ?: last[0] ?: return@AnimatedVisibility
        val phase = st.install
        val tertiaryButton = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.onTertiary)
        val tertiaryText = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onTertiaryContainer)
        Surface(
            color = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
            shape = MaterialTheme.shapes.extraLarge,
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconTile(
                        Icons.Rounded.SystemUpdate,
                        com.trydent.files.ui.theme.Tone(MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.onTertiary),
                    )
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Update available", style = MaterialTheme.typography.titleMedium)
                        Text(o.summary(), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                when (phase) {
                    InstallPhase.Idle -> Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { notes = true }, colors = tertiaryText) { Text("What's new") }
                        TextButton(onClick = c.updater::skip, colors = tertiaryText) { Text("Skip") }
                        Spacer(Modifier.weight(1f))
                        Button(onClick = c.updater::install, colors = tertiaryButton) { Text("Update") }
                    }
                    InstallPhase.NeedsPermission -> {
                        Text("Allow Trydent Files to install updates", style = MaterialTheme.typography.bodyMedium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = c.updater::cancel, colors = tertiaryText) { Text("Not now") }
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
                            TextButton(onClick = c.updater::cancel, colors = tertiaryText) { Text("Cancel") }
                        }
                    }
                    InstallPhase.Verifying -> {
                        LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                        Text("Checking the download…", style = MaterialTheme.typography.bodyMedium)
                    }
                    is InstallPhase.AwaitingConfirm -> {
                        Text("Confirm the update in the system dialog", style = MaterialTheme.typography.bodyMedium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = c.updater::cancel, colors = tertiaryText) { Text("Cancel") }
                            Spacer(Modifier.weight(1f))
                            Button(onClick = c.updater::showPrompt, colors = tertiaryButton) { Text("Show prompt") }
                        }
                    }
                    InstallPhase.Installing -> {
                        LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                        Text("Installing…", style = MaterialTheme.typography.bodyMedium)
                    }
                    is InstallPhase.Failed -> {
                        Text(phase.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = c.updater::cancel, colors = tertiaryText) { Text("Dismiss") }
                            Spacer(Modifier.weight(1f))
                            Button(onClick = c.updater::install, colors = tertiaryButton) { Text("Try again") }
                        }
                    }
                }
            }
        }
    }

    if (notes) last[0]?.let { WhatsNewSheet(it, onDismiss = { notes = false }) }
}

/** The release title and notes (Markdown), with a link to the release page. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhatsNewSheet(offer: UpdateOffer, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val open = { url: String -> runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }; Unit }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 24.dp)) {
            Text(offer.title.ifBlank { "Trydent Files ${offer.version}" }, style = MaterialTheme.typography.titleLarge)
            Text(offer.summary(withName = false), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (offer.notes.isNotBlank()) {
            // The viewer's Markdown has 20dp side padding; the title uses 24dp.
            MarkdownPreview(offer.notes, rememberScrollState(), onLink = open, modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).padding(horizontal = 4.dp))
        } else {
            Text("No release notes.", Modifier.padding(24.dp), style = MaterialTheme.typography.bodyMedium)
        }
        if (offer.htmlUrl.isNotBlank()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                TextButton(onClick = { open(offer.htmlUrl) }) { Text("View on GitHub") }
            }
        }
    }
}
