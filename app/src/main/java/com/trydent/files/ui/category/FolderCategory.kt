package com.trydent.files.ui.category

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.UnfoldLess
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.storage.Category
import com.trydent.files.core.storage.CategoryFolders
import com.trydent.files.core.storage.CustomCategory
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import com.trydent.files.core.vfs.RootFileSystem
import com.trydent.files.ui.browser.displayName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The category sheet open over a folder: settled when it opens, as an add makes the folder a category while it closes. */
internal sealed interface CategorySheet {
    data object Add : CategorySheet
    data class Edit(val category: CustomCategory) : CategorySheet
}

/**
 * What a folder in the browser is to the categories: the custom category that keeps it
 * ([existing]: its ⋮ menu offers "Edit category"), or one it could become ([canAdd]: "Add as
 * category"). The folders behind Downloads, Camera and Screenshots are neither. [single] is the
 * category that is just this folder: browsing it is browsing the category, so it shows the flatten chip.
 */
@Stable
class FolderCategory internal constructor(
    /** The folder as a category keeps it. */
    internal val folder: FsLocation,
    internal val suggestedName: String,
    val existing: CustomCategory?,
    val single: CustomCategory?,
    val canAdd: Boolean,
    private val sheet: MutableState<CategorySheet?>,
) {
    fun add() { sheet.value = CategorySheet.Add }
    fun edit() { existing?.let { sheet.value = CategorySheet.Edit(it) } }
    internal val open: CategorySheet? get() = sheet.value
    internal fun close() { sheet.value = null }
}

@Composable
fun rememberFolderCategory(location: FsLocation): FolderCategory {
    val c = LocalAppContainer.current
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    val primary = c.storage.primaryPath
    val sheet = remember { mutableStateOf<CategorySheet?>(null) }
    val onDevice = location.fsId == LocalFileSystem.ID || location.fsId == RootFileSystem.ID
    val folder = remember(location, primary) { CategoryFolders.normalize(location, primary) }
    // Category.folder() looks at the disk (which Screenshots folder exists).
    val builtin by produceState<Set<FsLocation>?>(null) {
        value = withContext(Dispatchers.IO) {
            Category.entries.mapNotNull { it.folder() }.mapTo(HashSet()) { CategoryFolders.normalize(it, primary) }
        }
    }
    val custom = settings.customCategories
    val existing = if (onDevice) CategoryFolders.containing(custom, location, primary) else null
    return FolderCategory(
        folder = folder,
        suggestedName = remember(location) { categoryNameFor(location.displayName(primary)) },
        existing = existing,
        single = if (onDevice) CategoryFolders.single(custom, location, primary) else null,
        canAdd = onDevice && existing == null && builtin?.contains(folder) == false,
        sheet = sheet,
    )
}

/** The add or edit sheet, when [category]'s menu opened one. */
@Composable
fun FolderCategorySheets(category: FolderCategory) {
    val c = LocalAppContainer.current
    when (val s = category.open) {
        null -> {}
        CategorySheet.Add -> CustomCategorySheet(
            existing = null,
            onDismiss = category::close,
            newFolders = listOf(category.folder),
            newName = category.suggestedName,
            onSaved = { c.ops.message("“${it.name}” is on Home now") },
        )
        is CategorySheet.Edit -> CustomCategorySheet(s.category, onDismiss = category::close)
    }
}

/**
 * Beside the sort chip of a custom category: on, it lists every file in its folders, subfolders'
 * too; off, the folders as they are. Kept with the category.
 */
@Composable
fun FlattenChip(category: CustomCategory, modifier: Modifier = Modifier) {
    val c = LocalAppContainer.current
    FilterChip(
        selected = category.flat,
        onClick = { c.settings.saveCustomCategory(category.copy(flat = !category.flat)) },
        label = { Text("Flatten") },
        leadingIcon = {
            Icon(if (category.flat) Icons.Rounded.Check else Icons.Rounded.UnfoldLess, null, Modifier.size(FilterChipDefaults.IconSize))
        },
        modifier = modifier,
    )
}
