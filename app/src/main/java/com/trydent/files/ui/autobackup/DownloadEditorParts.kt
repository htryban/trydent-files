package com.trydent.files.ui.autobackup

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.autobackup.BackupPlan
import com.trydent.files.core.autobackup.DownloadPaths
import com.trydent.files.core.autobackup.RemovedFiles
import com.trydent.files.core.storage.Volume
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.ui.components.FolderPickerDialog
import com.trydent.files.ui.components.GroupCard
import com.trydent.files.ui.components.GroupRow
import com.trydent.files.ui.components.SectionHeader
import com.trydent.files.ui.components.displayPath
import com.trydent.files.ui.components.primaryTone
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent

/** What stops a download plan from being saved, in a few words; null when it is fine. */
fun downloadProblem(plan: BackupPlan, volumes: List<Volume>, primary: String): String? {
    val dest = plan.destination ?: return null
    if (plan.options.removed != RemovedFiles.Remove) return null
    val top = dest.path.trimEnd('/').ifEmpty { "/" }
    val aliases = setOf(primary.trimEnd('/'), "/sdcard", "/storage/emulated/0", "/storage/self/primary", "/data/media/0")
    if (top in aliases || volumes.any { it.path.trimEnd('/') == top }) {
        return "Choose a folder inside the storage, not its top: deleting what's gone from the source would clean out everything else there."
    }
    return null
}

/** "Download from" (the remote folders) and "Save to" (the folder on the phone), with where each one lands. */
@Composable
fun DownloadSections(draft: BackupPlan, volumes: List<Volume>, update: ((BackupPlan) -> BackupPlan) -> Unit) {
    val c = LocalAppContainer.current
    var pickingSource by rememberSaveable { mutableStateOf(false) }
    var pickingTarget by rememberSaveable { mutableStateOf(false) }
    val folders = draft.sources.folders

    SectionHeader("Download from")
    GroupCard {
        folders.forEach { f ->
            val label = c.fileSystems.find(f.fsId)?.label ?: "Not connected"
            GroupRow(
                DownloadPaths.sourceText(f, label), Icons.Rounded.Folder, primaryTone(),
                trailing = {
                    IconButton(onClick = { update { it.copy(sources = it.sources.copy(folders = it.sources.folders - f)) } }) {
                        Icon(Icons.Rounded.Close, "Remove ${f.name}")
                    }
                },
            )
        }
        GroupRow(
            if (folders.isEmpty()) "Choose a folder" else "Add another folder", Icons.Rounded.CloudDownload, Accent.Green.tone(),
            subtitle = if (folders.isEmpty()) "On a NAS or a cloud account" else null,
            onClick = { pickingSource = true },
        )
    }

    SectionHeader("Save to")
    GroupCard {
        val dest = draft.destination
        GroupRow(
            dest?.displayPath(volumes) ?: "Choose a folder on this phone", Icons.Rounded.Storage, Accent.Blue.tone(),
            subtitle = if (dest == null) "Internal storage or an SD card" else null,
            onClick = { pickingTarget = true },
        )
    }
    val dest = draft.destination
    if (dest != null && folders.isNotEmpty()) {
        val rels = remember(draft) { c.backups.folderLayout(draft) }
        val to = dest.displayPath(volumes).replace(" › ", "/")
        Column(Modifier.padding(start = 8.dp, top = 8.dp)) {
            folders.forEachIndexed { i, f ->
                val from = DownloadPaths.sourceText(f, c.fileSystems.find(f.fsId)?.label ?: "Not connected")
                Text(
                    "$from → " + to + (rels[i].takeIf { it.isNotEmpty() }?.let { "/$it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (pickingSource) DestinationPicker(
        current = null,
        title = "Download from",
        includeStorage = false,
        allowNewFolder = false,
        onDismiss = { pickingSource = false },
        onPicked = { loc ->
            pickingSource = false
            update { it.copy(sources = it.sources.copy(folders = (it.sources.folders + loc).distinct())) }
        },
    )
    if (pickingTarget) FolderPickerDialog(
        initial = listOfNotNull(dest),
        single = true,
        onDismiss = { pickingTarget = false },
        onDone = { picked -> pickingTarget = false; picked.firstOrNull()?.let { loc -> update { it.copy(destination = loc) } } },
    )
}

/** The removed-files choice for a download, worded for deleting on the phone. */
@Composable
fun DownloadRemovedOptions(draft: BackupPlan, volumes: List<Volume>, primary: String, update: ((BackupPlan) -> BackupPlan) -> Unit) {
    val opt = draft.options
    GroupCard {
        RadioRow(
            "Keep files deleted at the source", Icons.Rounded.Restore, Accent.Green.tone(), opt.removed == RemovedFiles.Keep,
            { update { it.copy(options = it.options.copy(removed = RemovedFiles.Keep)) } },
            subtitle = "Files stay on the phone after they're gone from the source",
        )
        RadioRow(
            "Mirror the source", Icons.Rounded.DeleteSweep, Accent.Red.tone(), opt.removed == RemovedFiles.Remove,
            { update { it.copy(options = it.options.copy(removed = RemovedFiles.Remove)) } },
            subtitle = "Files deleted there are deleted from the phone",
        )
    }
    if (opt.removed == RemovedFiles.Remove) {
        val problem = downloadProblem(draft, volumes, primary)
        Spacer(Modifier.height(8.dp))
        Text(
            problem ?: "Anything in the save folder that isn't in the source, including files you put there yourself, is deleted from the phone.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}
