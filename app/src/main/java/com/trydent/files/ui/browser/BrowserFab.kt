package com.trydent.files.ui.browser

import com.trydent.files.ui.components.Tip
import com.trydent.files.ui.components.TipIconButton
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.NoteAdd
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonMenu
import androidx.compose.material3.FloatingActionButtonMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleFloatingActionButton
import androidx.compose.material3.ToggleFloatingActionButtonDefaults.animateIcon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.ops.ClipState
import com.trydent.files.core.ops.ClipSummary
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FsLocation

private val cornerOrigin = TransformOrigin(1f, 1f)

/**
 * A folder just made from the clipboard card, to open with the card already up, so what's on the
 * clipboard goes into it with one tap. The folder's screen takes it (see [BrowserScreen]).
 */
internal object ClipCardAt {
    var location by mutableStateOf<FsLocation?>(null)
}

/** Dims the content behind an open FAB menu or clipboard card; a tap closes it. */
@Composable
fun FabScrim(visible: Boolean, onDismiss: () -> Unit) {
    AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) {
        Box(
            Modifier.fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
                .pointerInput(Unit) { detectTapGestures { onDismiss() } },
        )
    }
}

/**
 * The folder browser's floating button. Add mode (clipboard empty) opens a menu with New folder and New file.
 * Clipboard mode shows a paste button that grows into a card with what's on the clipboard and Paste here.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun BrowserFab(
    visible: Boolean,
    location: FsLocation,
    folderName: String,
    clip: ClipState?,
    addOpen: Boolean,
    onAddOpen: (Boolean) -> Unit,
    clipOpen: Boolean,
    onClipOpen: (Boolean) -> Unit,
    onNewFolder: () -> Unit,
    onNewFile: () -> Unit,
    /** New folder from the clipboard card: make it, then open it with the card up. */
    onNewFolderForClip: () -> Unit,
) {
    // The clipboard empties while the card shrinks away; keep drawing what it held until it's gone.
    val held = remember { arrayOfNulls<ClipState>(1) }
    if (clip != null) held[0] = clip
    LaunchedEffect(visible) { if (!visible) { onAddOpen(false); onClipOpen(false) } }
    LaunchedEffect(clip == null) { if (clip == null) onClipOpen(false) else onAddOpen(false) }
    val mode = when {
        clip == null -> 0
        clipOpen -> 2
        else -> 1
    }
    // Out of the way of a snackbar (its host sits at the bottom of the window), the way a Scaffold lifts its button.
    val lift by animateDpAsState(if (com.trydent.files.ui.LocalSnackbarShowing.current) 72.dp else 0.dp, label = "fab lift")
    AnimatedVisibility(visible, Modifier.offset(y = -lift), enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
        AnimatedContent(
            targetState = mode,
            contentAlignment = Alignment.BottomEnd,
            transitionSpec = {
                (fadeIn(tween(200, delayMillis = 60)) + scaleIn(tween(240), initialScale = 0.7f, transformOrigin = cornerOrigin)) togetherWith
                    (fadeOut(tween(120)) + scaleOut(tween(200), targetScale = 0.7f, transformOrigin = cornerOrigin)) using
                    SizeTransform(clip = false)
            },
            label = "fab mode",
        ) { m ->
            when (m) {
                0 -> FloatingActionButtonMenu(
                    expanded = addOpen,
                    // The menu pads its button by 16dp on the end and bottom; take that back so the Add
                    // button sits where the clipboard button does (and centred on the rail).
                    modifier = Modifier.offset(x = 16.dp, y = 16.dp),
                    button = {
                        Tip(if (addOpen) "Close" else "Add") {
                            ToggleFloatingActionButton(checked = addOpen, onCheckedChange = onAddOpen) {
                                val icon by remember { derivedStateOf { if (checkedProgress > 0.5f) Icons.Rounded.Close else Icons.Rounded.Add } }
                                Icon(rememberVectorPainter(icon), contentDescription = if (addOpen) "Close" else "Add", modifier = Modifier.animateIcon({ checkedProgress }))
                            }
                        }
                    },
                ) {
                    FloatingActionButtonMenuItem(
                        onClick = { onAddOpen(false); onNewFile() },
                        text = { Text("New file") },
                        icon = { Icon(Icons.AutoMirrored.Rounded.NoteAdd, null) },
                    )
                    FloatingActionButtonMenuItem(
                        onClick = { onAddOpen(false); onNewFolder() },
                        text = { Text("New folder") },
                        icon = { Icon(Icons.Rounded.CreateNewFolder, null) },
                    )
                }
                1 -> Tip("Clipboard") {
                    FloatingActionButton(
                        onClick = { onClipOpen(true) },
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    ) {
                        BadgedBox(badge = { Badge { Text((held[0]?.items?.size ?: 0).toString()) } }) {
                            Icon(Icons.Rounded.ContentPaste, "Clipboard")
                        }
                    }
                }
                else -> held[0]?.let {
                    ClipCard(it, location, folderName, onCollapse = { onClipOpen(false) }, onNewFolder = { onClipOpen(false); onNewFolderForClip() })
                }
            }
        }
    }
}

/** Why pasting here can't work, or null when it can. */
private fun blockedReason(clip: ClipState, dest: FsLocation): String? {
    for (item in clip.items) {
        if (!item.isDirectory || item.location.fsId != dest.fsId) continue
        if (dest.path == item.path) return "Can't paste a folder into itself"
        if (dest.path.startsWith(item.path.trimEnd('/') + "/")) return "Can't paste a folder below itself"
    }
    if (clip.cut && clip.items.all { it.location.parent == dest }) return "Already in this folder"
    return null
}

private fun summaryText(s: ClipSummary): String {
    val parts = buildList {
        if (s.folders > 0) add(if (s.folders == 1) "1 folder" else "${s.folders} folders")
        if (s.files > 0) add(if (s.files == 1) "1 file" else "${s.files} files")
    }
    return if (parts.isEmpty()) "Empty" else (parts + Format.size(s.bytes)).joinToString(" · ")
}

@Composable
private fun ClipCard(clip: ClipState, location: FsLocation, folderName: String, onCollapse: () -> Unit, onNewFolder: () -> Unit) {
    val c = LocalAppContainer.current
    val summary by c.ops.clipSummary.collectAsStateWithLifecycle()
    val primary = c.storage.primaryPath
    val parents = clip.items.mapNotNull { it.location.parent }.distinct()
    val from = when {
        parents.size == 1 -> "From ${parents[0].displayName(primary)}"
        else -> "From ${parents.size} folders"
    }
    val reason = blockedReason(clip, location)
    val verb = if (clip.cut) "Move" else "Copy"
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.extraLarge,
        shadowElevation = 6.dp,
        modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("$verb ${Format.items(clip.items.size)}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TipIconButton(Icons.Rounded.KeyboardArrowDown, "Collapse", onClick = onCollapse)
            }
            Column(Modifier.padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    summary?.let(::summaryText) ?: "Counting…",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    from, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                )
            }
            Column(Modifier.padding(top = 10.dp, end = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                clip.items.take(4).forEach { item ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        FileThumb(item, c.fileSystems.find(item.location.fsId), size = 36.dp)
                        Spacer(Modifier.size(12.dp))
                        Text(item.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f))
                        Spacer(Modifier.size(8.dp))
                        Text(
                            if (item.isDirectory) "Folder" else Format.size(item.size),
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (clip.items.size > 4) Text(
                    "+${clip.items.size - 4} more",
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Into $folderName",
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                )
                // Somewhere new to put it: makes the folder and opens it, with this card up again there.
                TextButton(onClick = onNewFolder) {
                    Icon(Icons.Rounded.CreateNewFolder, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("New folder")
                }
            }
            if (reason != null) Text(
                reason, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 2.dp, end = 8.dp),
            )
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = c.ops::clearClipboard) { Text("Clear") }
                Spacer(Modifier.size(4.dp))
                Button(enabled = reason == null, onClick = { onCollapse(); c.ops.paste(location) }) {
                    Icon(Icons.Rounded.ContentPaste, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(if (clip.cut) "Move here" else "Paste here")
                }
            }
        }
    }
}
