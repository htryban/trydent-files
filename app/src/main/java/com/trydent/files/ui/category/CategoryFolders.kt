package com.trydent.files.ui.category

import com.trydent.files.core.storage.LogFolders
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Surface
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.trydent.files.core.settings.CategoryViewStyle
import com.trydent.files.core.storage.CategorySource
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileSystem
import com.trydent.files.core.vfs.FileSystems
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.ui.browser.FileCell
import com.trydent.files.ui.browser.FileDragSource
import com.trydent.files.ui.browser.FileRow
import com.trydent.files.ui.browser.FileThumb
import com.trydent.files.ui.browser.fileDragSource
import com.trydent.files.ui.browser.subtitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A folder that holds files of a category, with what of the category is in it. */
@Immutable
class FolderGroup(val location: FsLocation, val name: String, val hint: String, val files: List<FileItem>) {
    val path: String get() = location.path
    val size: Long = files.sumOf { it.size }
    val newest: Long = files.maxOf { it.lastModified }

    /** The group as a folder item, for the folder row. */
    fun asItem() = FileItem(location, isDirectory = true, size = size, lastModified = newest, childCount = files.size)

    /** Where it is (left out when that's just its name, at the top of storage), how many and how big. */
    fun detail() = listOfNotNull(hint.takeIf { it != name }, Format.items(files.size), Format.size(size)).joinToString("  ·  ")
}

/** [items] grouped by their folder, the folder with the newest file first; each group keeps the order of [items]. */
fun groupByFolder(items: List<FileItem>, primaryPath: String): List<FolderGroup> {
    // Keyed by the whole location: Logs mixes shared storage with folders only root can open.
    val byFolder = LinkedHashMap<FsLocation, MutableList<FileItem>>()
    for (i in items) byFolder.getOrPut(i.location.parent ?: FsLocation(i.location.fsId, "/")) { ArrayList() }.add(i)
    return byFolder.map { (folder, files) ->
        val path = folder.path
        val rel = if (path == primaryPath) "" else path.removePrefix("$primaryPath/").takeIf { it != path } ?: path
        FolderGroup(
            location = folder,
            // Known log folders by what they hold ("KernelSU", not "log").
            name = LogFolders.label(path) ?: if (rel.isEmpty()) "Internal storage" else path.trimEnd('/').substringAfterLast('/').ifEmpty { "/" },
            hint = rel.ifEmpty { "Internal storage" },
            files = files,
        )
    }.sortedByDescending { it.newest }
}

/** The files and folders directly in a category's own folder, as a file explorer shows them; null if it has none or style doesn't need it. */
suspend fun categoryListing(fileSystems: FileSystems, folder: FsLocation?, style: CategoryViewStyle, showHidden: Boolean): List<FileItem>? {
    if (folder == null || (style != CategoryViewStyle.Folders && style != CategoryViewStyle.FoldersOnTop)) return null
    return withContext(Dispatchers.IO) {
        try {
            fileSystems[folder].list(folder.path).filter { showHidden || !it.isHidden }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }
}

/** The folder behind a built-in category, if it has one. */
fun CategorySource.ownFolder(): FsLocation? = (this as? CategorySource.Builtin)?.category?.folder()

/** One line of a category screen that mixes headings, folders and files. */
@Immutable
sealed interface CategoryEntry {
    val key: String

    data class Heading(val id: String, val title: String, val hint: String?, val count: Int?, val open: FsLocation?) : CategoryEntry {
        override val key get() = "heading:$id"
    }
    data class Folder(val item: FileItem, val detail: String, val title: String = item.name) : CategoryEntry {
        override val key get() = "folder:${item.path}"
    }
    data class File(val item: FileItem) : CategoryEntry {
        override val key get() = item.path
    }
    /** Folders side by side in a row that scrolls sideways. */
    data class FolderStrip(val folders: List<Folder>) : CategoryEntry {
        override val key get() = "folder-strip"
    }
}

fun folderEntries(groups: List<FolderGroup>): List<CategoryEntry> = groups.map { CategoryEntry.Folder(it.asItem(), it.detail(), it.name) }

fun directoryEntries(dirs: List<FileItem>): List<CategoryEntry> = dirs.map { CategoryEntry.Folder(it, it.subtitle()) }

/** A strip of folder cards under a "Folders" heading, then every file under "Files". */
fun foldersOnTop(folders: List<CategoryEntry>, files: List<FileItem>): List<CategoryEntry> = buildList {
    val cards = folders.filterIsInstance<CategoryEntry.Folder>()
    if (cards.isNotEmpty()) {
        add(CategoryEntry.Heading("folders", "Folders", null, cards.size, null))
        add(CategoryEntry.FolderStrip(cards))
        add(CategoryEntry.Heading("files", "Files", null, files.size, null))
    }
    files.mapTo(this) { CategoryEntry.File(it) }
}

/** A heading per folder, with its files below. */
fun grouped(groups: List<FolderGroup>): List<CategoryEntry> = buildList {
    for (g in groups) {
        add(CategoryEntry.Heading(g.location.toString(), g.name, g.hint.takeIf { it != g.name }, g.files.size, g.location))
        g.files.mapTo(this) { CategoryEntry.File(it) }
    }
}

@Composable
private fun FolderRow(entry: CategoryEntry.Folder, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileThumb(entry.item, null, size = 46.dp)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text(
                entry.detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
        }
    }
}

@Composable
private fun FolderStripRow(strip: CategoryEntry.FolderStrip, onClick: (FileItem) -> Unit, resetKey: Any?, modifier: Modifier = Modifier) {
    val state = rememberLazyListState()
    // A new sort (or view) starts the strip at its first card, as it does the list below.
    LaunchedEffect(resetKey) { state.scrollToItem(0) }
    LazyRow(
        modifier.fillMaxWidth(),
        state = state,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(strip.folders, key = { it.key }) { f ->
            Surface(
                onClick = { onClick(f.item) },
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.width(150.dp),
            ) {
                Column(Modifier.padding(14.dp)) {
                    FileThumb(f.item, null, size = 40.dp)
                    Spacer(Modifier.height(10.dp))
                    Text(f.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    Text(
                        f.item.childCount?.let { Format.items(it) } ?: f.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun HeadingRow(h: CategoryEntry.Heading, onOpen: (FsLocation) -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .let { m -> h.open?.let { loc -> m.clickable { onOpen(loc) } } ?: m }
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                h.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            h.count?.let {
                Spacer(Modifier.width(12.dp))
                Text(it.toString(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        h.hint?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
        }
    }
}

/**
 * [FileCollection]'s rows or tiles for a list that also has headings and folder rows, which take
 * the full width in a grid. No fast scroller or reveal: these lists are mostly short or grouped.
 */
@Composable
fun SectionedCollection(
    entries: List<CategoryEntry>,
    fs: (FileItem) -> FileSystem?,
    grid: Boolean,
    selection: Set<String>,
    contentPadding: PaddingValues,
    onOpen: (FileItem) -> Unit,
    onFolder: (FileItem) -> Unit,
    onBrowse: (FsLocation) -> Unit,
    onToggle: (FileItem) -> Unit,
    onMore: (FileItem) -> Unit,
    scrollResetKey: Any?,
    modifier: Modifier = Modifier,
    drag: FileDragSource? = null,
    excluded: Set<String> = emptySet(),
) {
    val selecting = selection.isNotEmpty()
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    LaunchedEffect(scrollResetKey) {
        if (grid) gridState.scrollToItem(0) else listState.scrollToItem(0)
    }
    if (grid) LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(118.dp),
        contentPadding = PaddingValues(
            start = 12.dp, end = 12.dp,
            top = contentPadding.calculateTopPadding() + 4.dp,
            bottom = contentPadding.calculateBottomPadding(),
        ),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        gridItems(
            entries, key = { it.key },
            span = { if (it is CategoryEntry.File) GridItemSpan(1) else GridItemSpan(maxLineSpan) },
            contentType = { it::class },
        ) { e ->
            when (e) {
                is CategoryEntry.Heading -> HeadingRow(e, onBrowse)
                is CategoryEntry.Folder -> FolderRow(e, { onFolder(e.item) })
                is CategoryEntry.FolderStrip -> FolderStripRow(e, onFolder, scrollResetKey)
                is CategoryEntry.File -> {
                    val item = e.item
                    val layer = rememberGraphicsLayer()
                    FileCell(
                        item, fs(item),
                        selected = item.path in selection,
                        onClick = { if (selecting) onToggle(item) else onOpen(item) },
                        onLongClick = { if (drag == null || item.path !in selection) onToggle(item) },
                        modifier = Modifier.fileDragSource(drag, item, layer),
                        excluded = item.path in excluded,
                    )
                }
            }
        }
    } else LazyColumn(state = listState, contentPadding = contentPadding, modifier = modifier.fillMaxWidth()) {
        items(entries, key = { it.key }, contentType = { it::class }) { e ->
            when (e) {
                is CategoryEntry.Heading -> HeadingRow(e, onBrowse)
                is CategoryEntry.Folder -> FolderRow(e, { onFolder(e.item) })
                is CategoryEntry.FolderStrip -> FolderStripRow(e, onFolder, scrollResetKey)
                is CategoryEntry.File -> {
                    val item = e.item
                    val layer = rememberGraphicsLayer()
                    FileRow(
                        item, fs(item),
                        selected = item.path in selection,
                        selecting = selecting,
                        showPermissions = false,
                        onClick = { if (selecting) onToggle(item) else onOpen(item) },
                        onLongClick = { if (drag == null || item.path !in selection) onToggle(item) },
                        onMore = { onMore(item) },
                        modifier = Modifier.fileDragSource(drag, item, layer),
                        excluded = item.path in excluded,
                    )
                }
            }
        }
    }
}
