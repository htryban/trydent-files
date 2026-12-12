package com.trydent.files.ui.category

import androidx.compose.foundation.border
import com.trydent.files.ui.components.AppBottomSheet
import com.trydent.files.ui.components.TipIconButton
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.storage.CustomCategory
import com.trydent.files.core.storage.Volume
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.RootFileSystem
import com.trydent.files.ui.components.FolderPickerDialog
import com.trydent.files.ui.components.IconTile
import com.trydent.files.ui.components.displayPath
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Makes a category ([existing] null) or changes one: a name, an icon, and the folders whose files
 * it shows. A new one goes at the end of Home's categories, starting from [newFolders] and
 * [newName] when given. [onSaved] runs after a save, [onDeleted] after a delete.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CustomCategorySheet(
    existing: CustomCategory?,
    onDismiss: () -> Unit,
    onDeleted: () -> Unit = {},
    newFolders: List<FsLocation> = emptyList(),
    newName: String = "",
    onSaved: (CustomCategory) -> Unit = {},
) {
    val c = LocalAppContainer.current
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf(existing?.name ?: newName) }
    var nameTouched by rememberSaveable { mutableStateOf(existing != null) }
    var icon by rememberSaveable { mutableStateOf(existing?.icon ?: CategoryIcons.default.key) }
    val folders = remember { mutableStateListOf<FsLocation>().apply { addAll(existing?.folders ?: newFolders) } }
    var picking by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val volumes by produceState<List<Volume>>(emptyList()) { value = c.storage.volumes() }
    val canSave = name.isNotBlank() && folders.isNotEmpty()

    fun close() {
        scope.launch { sheet.hide() }.invokeOnCompletion { onDismiss() }
    }

    AppBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(
            Modifier
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
        ) {
            Text(if (existing == null) "New category" else "Edit category", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(40); nameTouched = true },
                label = { Text("Name") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                leadingIcon = {
                    val look = CategoryIcons.of(icon)
                    IconTile(look.icon, look.accent.tone(), size = 32.dp)
                },
                modifier = Modifier.fillMaxWidth(),
            )

            Label("Icon")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CategoryIcons.all.forEach { choice ->
                    val selected = choice.key == icon
                    val shape = RoundedCornerShape(18.dp)
                    Box(
                        Modifier
                            .size(52.dp)
                            .then(if (selected) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
                            .clip(shape)
                            .clickable(role = Role.RadioButton) { icon = choice.key }
                            .semantics { contentDescription = choice.key },
                        contentAlignment = Alignment.Center,
                    ) {
                        IconTile(choice.icon, choice.accent.tone(), size = 40.dp)
                    }
                }
            }

            Label("Folders")
            Text(
                if (folders.size > 1) "It opens as a list of these folders, each as it is." else "It opens as this folder, as it is.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            folders.forEach { f ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (f.fsId == RootFileSystem.ID) IconTile(Icons.Rounded.Security, Accent.Red.tone(), size = 40.dp)
                    else IconTile(Icons.Rounded.Folder, Accent.Blue.tone(), size = 40.dp)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(f.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        Text(
                            f.displayPath(volumes),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.StartEllipsis,
                        )
                    }
                    TipIconButton(Icons.Rounded.Close, "Remove ${f.name}", onClick = { folders.remove(f) })
                }
            }
            OutlinedButton(onClick = { picking = true }, modifier = Modifier.padding(top = 4.dp)) {
                Icon(Icons.Rounded.CreateNewFolder, null, Modifier.size(ButtonDefaults.IconSize))
                Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                Text(if (folders.isEmpty()) "Choose folders" else "Change folders")
            }

            Spacer(Modifier.height(24.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (existing != null) {
                    TextButton(
                        onClick = { confirmDelete = true },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text("Delete") }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { close() }) { Text("Cancel") }
                Spacer(Modifier.width(8.dp))
                Button(
                    enabled = canSave,
                    onClick = {
                        // An edit keeps what this sheet doesn't show (how it opens).
                        val saved = existing?.copy(name = name.trim(), icon = icon, folders = folders.toList())
                            ?: CustomCategory(
                                id = UUID.randomUUID().toString().replace("-", "").take(12),
                                name = name.trim(),
                                icon = icon,
                                folders = folders.toList(),
                            )
                        c.settings.saveCustomCategory(saved)
                        onSaved(saved)
                        close()
                    },
                ) { Text(if (existing == null) "Add" else "Save") }
            }
        }
    }

    if (picking) FolderPickerDialog(
        initial = folders.toList(),
        onDismiss = { picking = false },
        onDone = { picks ->
            picking = false
            folders.clear()
            folders.addAll(picks)
            // Until the user names it, it's named after its folder.
            if (!nameTouched || name.isBlank()) name = picks.firstOrNull()?.let { categoryNameFor(it.name) }.orEmpty()
        },
    )

    if (confirmDelete && existing != null) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete “${existing.name}”?") },
        text = { Text("The category goes away. The files and folders in it stay where they are.") },
        confirmButton = {
            TextButton(onClick = {
                confirmDelete = false
                c.settings.deleteCustomCategory(existing.id)
                // At once: a screen showing the category leaves with it.
                onDismiss()
                onDeleted()
            }) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
}

/** ".claude" → "Claude": a folder's name, read as a category's. */
internal fun categoryNameFor(folderName: String): String =
    folderName.trimStart('.').ifEmpty { folderName }.replaceFirstChar { it.uppercaseChar() }.take(40)

@Composable
private fun Label(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 24.dp, bottom = 10.dp),
    )
}
