package com.trydent.files.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.RootFileSystem
import com.trydent.files.ui.browser.displayName
import com.trydent.files.ui.theme.Accent
import java.io.File

/** The files and folders kept out of search, each with a button to search it again. */
@Composable
fun ExclusionsDialog(onDismiss: () -> Unit) {
    val c = LocalAppContainer.current
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    val list = settings.searchExcluded
    val primary = c.storage.primaryPath
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.SearchOff, null) },
        title = { Text("Excluded from search") },
        text = {
            Column {
                Text(
                    if (list.isEmpty()) "Nothing is excluded. To keep a file or folder out of search, open its ⋮ menu and pick Exclude from search."
                    else "Search skips these and everything inside them, and the index leaves them out. " +
                        "Searching from inside an excluded folder still searches it.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (list.isNotEmpty()) LazyColumn(Modifier.heightIn(max = 340.dp).padding(top = 12.dp)) {
                    items(list, key = { it.toString() }) { loc ->
                        ExclusionRow(loc, primary, onInclude = { c.settings.includeInSearch(loc) })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

@Composable
private fun ExclusionRow(loc: FsLocation, primary: String, onInclude: () -> Unit) {
    val isFile = remember(loc) { File(loc.path).isFile }
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        IconTile(
            if (isFile) Icons.AutoMirrored.Rounded.InsertDriveFile else Icons.Rounded.Folder,
            if (loc.fsId == RootFileSystem.ID) Accent.Red.tone() else Accent.Slate.tone(),
            size = 36.dp,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(loc.displayName(primary), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text(
                trail(loc, primary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.StartEllipsis,
            )
        }
        IconButton(onClick = onInclude) { Icon(Icons.Rounded.Close, "Search “${loc.name}” again") }
    }
}

/** Where it is: "Internal storage › Android", or the raw parent path off the main volume. */
private fun trail(loc: FsLocation, primary: String): String {
    val parent = loc.path.trimEnd('/').substringBeforeLast('/', "").ifEmpty { "/" }
    return when {
        parent == primary -> "Internal storage"
        parent.startsWith("$primary/") -> "Internal storage › " + parent.removePrefix("$primary/").replace("/", " › ")
        else -> parent
    }
}
