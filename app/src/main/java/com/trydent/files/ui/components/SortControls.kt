package com.trydent.files.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.DataUsage
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SortByAlpha
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.trydent.files.core.settings.SortBy
import com.trydent.files.core.settings.SortSpec
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FileItem

fun sortFiles(items: List<FileItem>, spec: SortSpec, foldersFirst: Boolean): List<FileItem> {
    val byName = compareBy<FileItem, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
    var cmp: Comparator<FileItem> = when (spec.by) {
        SortBy.Name -> byName
        SortBy.Date -> compareBy<FileItem> { it.lastModified }.then(byName)
        SortBy.Added -> compareBy<FileItem> { it.addedAt ?: it.lastModified }.then(byName)
        SortBy.Size -> compareBy<FileItem> { if (it.isDirectory) (it.childCount ?: 0).toLong() else it.size }.then(byName)
        SortBy.Type -> compareBy<FileItem> { it.extension }.then(byName)
    }
    if (spec.descending) cmp = cmp.reversed()
    if (foldersFirst) cmp = compareBy<FileItem> { !it.isDirectory }.then(cmp)
    return items.sortedWith(cmp)
}

/**
 * What the fast scroller's bubble says for an item, by what the list is sorted on: the first
 * letter of its name, its date, its size, or its type.
 */
fun sortScrollLabel(spec: SortSpec): (FileItem) -> String = when (spec.by) {
    SortBy.Name -> { item ->
        val ch = item.name.firstOrNull()
        when {
            ch == null -> "#"
            ch.isLetter() -> ch.uppercase()
            ch.isDigit() -> "#"
            else -> ch.toString()
        }
    }
    SortBy.Date -> { item -> Format.dateHeading(item.lastModified) }
    SortBy.Added -> { item -> Format.dateHeading(item.addedAt ?: item.lastModified) }
    SortBy.Size -> { item -> if (item.isDirectory) Format.items(item.childCount ?: 0) else Format.size(item.size) }
    SortBy.Type -> { item -> if (item.isDirectory) "Folder" else item.extension.uppercase().ifEmpty { "No type" } }
}

private val SortBy.icon: ImageVector
    get() = when (this) {
        SortBy.Name -> Icons.Rounded.SortByAlpha
        SortBy.Date -> Icons.Rounded.Schedule
        SortBy.Added -> Icons.Rounded.Download
        SortBy.Size -> Icons.Rounded.DataUsage
        SortBy.Type -> Icons.Rounded.Category
    }

/**
 * Sort chip with its menu. [spec] null means "Relevance" (search results only).
 * [custom]: this folder has an order of its own; the chip shows as selected and the menu offers a reset.
 */
@Composable
fun SortChip(
    spec: SortSpec?,
    onSelect: (SortSpec?) -> Unit,
    modifier: Modifier = Modifier,
    allowRelevance: Boolean = false,
    custom: Boolean = false,
    defaultSpec: SortSpec = SortSpec.DEFAULT,
    onReset: (() -> Unit)? = null,
    foldersFirst: Boolean? = null,
    onFoldersFirst: ((Boolean) -> Unit)? = null,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        FilterChip(
            selected = custom,
            onClick = { open = true },
            label = { Text(spec?.by?.label ?: "Relevance") },
            leadingIcon = {
                Icon(
                    when {
                        spec == null -> Icons.Rounded.AutoAwesome
                        spec.descending -> Icons.Rounded.ArrowDownward
                        else -> Icons.Rounded.ArrowUpward
                    },
                    null, Modifier.size(FilterChipDefaults.IconSize),
                )
            },
            trailingIcon = { Icon(Icons.AutoMirrored.Rounded.Sort, null, Modifier.size(FilterChipDefaults.IconSize)) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            MenuLabel("Sort by")
            if (allowRelevance) {
                DropdownMenuItem(
                    text = { Text("Relevance") },
                    leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null) },
                    trailingIcon = { if (spec == null) Icon(Icons.Rounded.Check, null) },
                    onClick = { onSelect(null); open = false },
                )
            }
            SortBy.entries.forEach { by ->
                DropdownMenuItem(
                    text = { Text(by.label) },
                    leadingIcon = { Icon(by.icon, null) },
                    trailingIcon = { if (spec?.by == by) Icon(Icons.Rounded.Check, null) },
                    onClick = {
                                        val desc = if (spec?.by == by) spec.descending else by.descendingByDefault
                        onSelect(SortSpec(by, desc)); open = false
                    },
                )
            }
            if (spec != null) {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                MenuLabel("Order")
                listOf(true, false).forEach { desc ->
                    DropdownMenuItem(
                        text = { Text(if (desc) spec.by.descLabel else spec.by.ascLabel) },
                        leadingIcon = { Icon(if (desc) Icons.Rounded.ArrowDownward else Icons.Rounded.ArrowUpward, null) },
                        trailingIcon = { if (spec.descending == desc) Icon(Icons.Rounded.Check, null) },
                        onClick = { onSelect(spec.copy(descending = desc)); open = false },
                    )
                }
            }
            if (foldersFirst != null && onFoldersFirst != null) {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                DropdownMenuItem(
                    text = { Text("Folders first") },
                    leadingIcon = { Icon(if (foldersFirst) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank, null) },
                    onClick = { onFoldersFirst(!foldersFirst); open = false },
                )
            }
            if (custom && onReset != null) {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                DropdownMenuItem(
                    text = {
                        Text("Use default order\n${defaultSpec.label}", style = MaterialTheme.typography.bodyMedium)
                    },
                    leadingIcon = { Icon(Icons.Rounded.RestartAlt, null) },
                    onClick = { onReset(); open = false },
                )
            }
        }
    }
}

@Composable
private fun MenuLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
    )
}
