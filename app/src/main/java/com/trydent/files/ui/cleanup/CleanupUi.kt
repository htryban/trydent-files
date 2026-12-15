package com.trydent.files.ui.cleanup

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.ui.components.IconTile
import com.trydent.files.ui.theme.Tone

/** Shown until a cleanup tool's first scan finishes: looking for files, then reading them. */
@Composable
fun CleanupScanningCard(
    icon: ImageVector,
    tone: Tone,
    noun: String,
    found: Int,
    read: Int,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
        Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.widthIn(max = 480.dp)) {
            Column(Modifier.padding(24.dp)) {
                IconTile(icon, tone, size = 52.dp)
                Spacer(Modifier.height(14.dp))
                Text(if (found == 0) "Looking for $noun…" else "Reading $noun…", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(4.dp))
                Text(if (found == 0) "Searching your storage." else "$read of $found read", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(16.dp))
                if (found == 0) LinearProgressIndicator(Modifier.fillMaxWidth())
                else LinearProgressIndicator(progress = { read.toFloat() / found }, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

/** The card at the top of a cleanup tool: what was found, what can go, and the button to select it. */
@Composable
fun CleanupSummary(
    icon: ImageVector,
    tone: Tone,
    title: String,
    subtitle: String,
    note: String?,
    action: String?,
    onAction: () -> Unit,
    extra: (@Composable () -> Unit)? = null,
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(icon, tone, size = 52.dp, shape = RoundedCornerShape(18.dp))
                Spacer(Modifier.size(16.dp))
                Column {
                    Text(title, style = MaterialTheme.typography.titleLarge)
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (note != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                )
            }
            extra?.invoke()
            if (action != null) {
                Spacer(Modifier.height(16.dp))
                Button(onClick = onAction, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.DeleteSweep, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(action)
                }
            }
        }
    }
}

/** A list with nothing in it, said kindly. */
@Composable
fun NothingHere(text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 32.dp, horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.size(12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** "Delete 3 APK files?" with what it frees; [note] says what stays. [paths] are the local files, to tell what goes to the trash. */
@Composable
fun DeleteFilesDialog(
    names: List<String>,
    bytes: Long,
    pluralNoun: String,
    note: String?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    paths: List<String> = emptyList(),
) {
    val c = com.trydent.files.LocalAppContainer.current
    val trashed = paths.count { c.localFs.deletesToTrash(it) }
    val all = trashed > 0 && trashed == names.size
    val mixed = trashed > 0 && !all
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Delete, null) },
        title = {
            Text(
                when {
                    all && names.size == 1 -> "Move “${names[0]}” to trash?"
                    all -> "Move ${names.size} $pluralNoun to trash?"
                    names.size == 1 -> "Delete “${names[0]}”?"
                    else -> "Delete ${names.size} $pluralNoun?"
                },
            )
        },
        text = {
            Text(
                buildString {
                    if (all) append(if (names.size == 1) "It stays in the trash for 30 days. " else "They stay in the trash for 30 days. ")
                    else append("This frees ${Format.size(bytes)}. ")
                    if (note != null) append(note).append(' ')
                    if (mixed) {
                        val rest = names.size - trashed
                        append("$trashed ${if (trashed == 1) "goes" else "go"} to the trash. $rest can't (the trash can't take ${if (rest == 1) "it" else "them"}) and ${if (rest == 1) "is" else "are"} deleted for good.")
                    }
                    else if (!all) append("This can't be undone.")
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(if (all) "Move to trash" else "Delete", color = if (all) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Short folder name for lists: "Download" or "Download/Old" relative to the storage root. */
fun FsLocation.folderLabel(primary: String): String {
    val p = parent?.path ?: return ""
    return if (p.startsWith("$primary/")) p.removePrefix("$primary/") else if (p == primary) "Internal storage" else p
}
