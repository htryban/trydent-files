package com.trydent.files.ui.browser

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.vfs.FileItem

/**
 * The confirmation before a delete, worded for what will really happen to [items]: each goes to a trash
 * (Google Drive's, Android's for files on this device, or the root trash for what only root can reach) or is
 * deleted for good, and a mix says so plainly.
 */
@Composable
fun DeleteConfirmDialog(items: List<FileItem>, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val c = LocalAppContainer.current
    val plan = remember(items) {
        val trashed = items.filter { runCatching { c.fileSystems.find(it.location.fsId)?.deletesToTrash(it.path) }.getOrNull() == true }
        val cloud = trashed.isNotEmpty() && trashed.all { c.fileSystems.find(it.location.fsId)?.deleteGoesToTrash == true }
        val rest = items - trashed.toSet()
        DeletePlan(trashed.size, rest.size, cloud, reason(c, rest))
    }
    val n = items.size
    val noun = if (n == 1) "“${items[0].name}”" else "$n items"
    val allTrash = plan.trashed == n
    val mixed = plan.trashed > 0 && !allTrash
    // Permanent deletes as root get the system-files warning.
    val permanentRoot = remember(items) {
        items.any { it.location.fsId == "root" && runCatching { c.fileSystems.find("root")?.deletesToTrash(it.path) }.getOrNull() != true }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Delete, null) },
        title = { Text(if (allTrash) "Move $noun to trash?" else "Delete $noun?") },
        text = {
            Text(
                when {
                    allTrash && plan.cloud -> if (n == 1) "It goes to the Google Drive trash, where it stays for 30 days before being deleted."
                        else "They go to the Google Drive trash, where they stay for 30 days before being deleted."
                    allTrash -> if (n == 1) "It stays in the trash for 30 days." else "They stay in the trash for 30 days."
                    mixed -> {
                        val one = plan.trashed == 1
                        val perm = plan.permanent == 1
                        "${itemsText(plan.trashed)} ${if (one) "goes" else "go"} to the trash. ${plan.permanent} can't (${plan.reason(perm)}) " +
                            "and ${if (perm) "is" else "are"} deleted for good." +
                            if (permanentRoot) " Deleting system files as root can break your device." else ""
                    }
                    permanentRoot -> "This can't be undone. These are being deleted as root: system files can break your device."
                    else -> "This can't be undone."
                },
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    if (allTrash) "Move to trash" else "Delete",
                    // Moving to the trash can be undone; deleting for good can't.
                    color = if (allTrash && !plan.cloud) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** [reason] is a predicate like "on /system" with no subject; [reason] with true gives it one ("it's" or "they're"). */
private class DeletePlan(val trashed: Int, val permanent: Int, val cloud: Boolean, private val reason: String?) {
    fun reason(single: Boolean) = when {
        reason == null -> "the trash can't take ${if (single) "it" else "them"}"
        else -> "${if (single) "it's" else "they're"} $reason"
    }
}

private fun itemsText(n: Int) = if (n == 1) "1 item" else "$n items"

/** Why one item can't go to a trash, as a predicate ("on /system", "in Android/data"), or null if there's no simple reason. */
private fun reasonOf(c: com.trydent.files.AppContainer, item: FileItem): String? {
    val p = item.path
    val root = item.location.fsId == "root"
    val canon = com.trydent.files.core.storage.RootTrash.canonical(p)
    return when {
        // Eligible for the root trash, so the only thing in the way is its setting.
        (root || item.location.fsId == "local") && c.rootTrash.canTrash(p) -> "kept out of the root trash in Settings"
        p.contains("/Android/data/") || p.contains("/Android/obb/") -> "in Android/data"
        root && canon != null && canon.startsWith("/data/") -> "a protected system folder"
        root && canon != null -> {
            val mount = canon.trimStart('/').substringBefore('/')
            if (mount.isEmpty()) "on a read-only or separate partition" else "on /$mount"
        }
        else -> null
    }
}

/** The one reason [rest] (what can't go to a trash) shares, or null when they differ or have none. */
private fun reason(c: com.trydent.files.AppContainer, rest: List<FileItem>): String? =
    rest.map { reasonOf(c, it) }.distinct().singleOrNull()
