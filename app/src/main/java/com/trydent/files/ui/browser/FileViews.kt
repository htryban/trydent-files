package com.trydent.files.ui.browser

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.trydent.files.core.vfs.Capability
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileKind
import com.trydent.files.core.vfs.FileSystem
import com.trydent.files.core.vfs.Posix
import com.trydent.files.core.util.Format
import com.trydent.files.ui.components.IconTile
import com.trydent.files.ui.components.icon
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Tone
import java.io.File

fun FileItem.subtitle(): String = buildString {
    when {
        isSymlink && linkTarget != null -> append("→ ").append(linkTarget)
        isDirectory -> childCount?.let { append(Format.items(it)) }
        else -> append(Format.size(size))
    }
    val d = Format.date(lastModified)
    if (d.isNotEmpty()) {
        if (isNotEmpty()) append("  ·  ")
        append(d)
    }
}

fun FileItem.permissionLine(): String? {
    val m = mode ?: return null
    val owner = uid?.let(Posix::userName) ?: return Posix.modeString(m)
    val group = gid?.let(Posix::userName) ?: owner
    return "${Posix.modeString(m)}  $owner:$group"
}

/** Thumbnail for local images/videos, otherwise the type's icon tile. */
@Composable
fun FileThumb(item: FileItem, fs: FileSystem?, size: Dp, selected: Boolean = false, corner: Dp = size * 0.32f) {
    val shape = RoundedCornerShape(corner)
    if (selected) {
        IconTile(
            Icons.Rounded.Check,
            Tone(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary),
            size = size, shape = shape,
        )
        return
    }
    val tone = item.kind.tone()
    val local = if ((item.kind == FileKind.Image || item.kind == FileKind.Video) &&
        fs?.capabilities?.contains(Capability.Thumbnails) == true
    ) fs.localPath(item.path) else null
    if (local == null) {
        Box {
            IconTile(item.kind.icon(), tone, size = size, shape = shape)
            if (item.isSymlink) LinkBadge(Modifier.align(Alignment.BottomEnd))
        }
        return
    }
    val context = LocalContext.current
    Box(Modifier.size(size).clip(shape).background(tone.container), contentAlignment = Alignment.Center) {
        Icon(item.kind.icon(), null, tint = tone.content, modifier = Modifier.size(size * 0.45f))
        AsyncImage(
            model = ImageRequest.Builder(context).data(File(local)).build(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        if (item.kind == FileKind.Video) {
            Box(
                Modifier.size(size * 0.42f).clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(size * 0.3f)) }
        }
    }
}

@Composable
private fun LinkBadge(modifier: Modifier) {
    Box(
        modifier.size(18.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surface),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.Link, null, modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.onSurface)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileRow(
    item: FileItem,
    fs: FileSystem?,
    selected: Boolean,
    selecting: Boolean,
    showPermissions: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    excluded: Boolean = false,
) {
    val bg = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(bg)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileThumb(item, fs, size = 46.dp, selected = selected)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
                color = if (item.isHidden) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
            Subtitle(item.subtitle(), excluded)
            if (showPermissions) item.permissionLine()?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.tertiary,
                    maxLines = 1,
                )
            }
        }
        if (!selecting) {
            IconButton(onClick = onMore) {
                Icon(Icons.Rounded.MoreVert, contentDescription = "More", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            Spacer(Modifier.width(12.dp))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FileCell(
    item: FileItem,
    fs: FileSystem?,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    excluded: Boolean = false,
) {
    val bg = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
    Column(
        modifier
            .clip(MaterialTheme.shapes.large)
            .background(bg)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(8.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
            val big = item.kind == FileKind.Image || item.kind == FileKind.Video
            if (big && !selected && fs?.localPath(item.path) != null &&
                fs.capabilities.contains(Capability.Thumbnails)
            ) {
                BoxFill { FileThumb(item, fs, size = it, corner = 16.dp) }
            } else {
                FileThumb(item, fs, size = 64.dp, selected = selected)
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            item.name,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.MiddleEllipsis,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Subtitle(
            if (item.isDirectory) item.childCount?.let(Format::items) ?: "Folder" else Format.size(item.size),
            excluded,
            Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
        )
    }
}

/** The line under a name; marked when the item is kept out of search. */
@Composable
private fun Subtitle(text: String, excluded: Boolean, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (excluded) {
            Icon(
                Icons.Rounded.SearchOff, "Excluded from search",
                Modifier.padding(end = 4.dp).size(14.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Gives its content the full square size it gets. */
@Composable
private fun BoxFill(content: @Composable (Dp) -> Unit) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) { content(maxWidth) }
}

/** List or grid of files with selection handling. */
@Composable
fun FileCollection(
    items: List<FileItem>,
    fs: (FileItem) -> FileSystem?,
    grid: Boolean,
    selection: Set<String>,
    showPermissions: Boolean,
    contentPadding: PaddingValues,
    onOpen: (FileItem) -> Unit,
    onToggle: (FileItem) -> Unit,
    onMore: (FileItem) -> Unit,
    modifier: Modifier = Modifier,
    /** When this changes (a new sort order), the list goes back to the top instead of following the old first item. */
    scrollResetKey: Any? = null,
    /** Drag items to the other pane (two panes on screen). */
    drag: FileDragSource? = null,
    /** Paths of items that are themselves excluded from search, to mark them. */
    excluded: Set<String> = emptySet(),
) {
    val selecting = selection.isNotEmpty()
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    var lastKey by rememberSaveable { mutableStateOf(scrollResetKey?.toString()) }
    LaunchedEffect(scrollResetKey) {
        val k = scrollResetKey?.toString()
        if (k != lastKey) {
            lastKey = k
            if (grid) gridState.scrollToItem(0) else listState.scrollToItem(0)
        }
    }
    if (grid) {
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Adaptive(118.dp),
            contentPadding = PaddingValues(
                start = 12.dp, end = 12.dp,
                top = contentPadding.calculateTopPadding() + 4.dp,
                bottom = contentPadding.calculateBottomPadding(),
            ),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = modifier.fillMaxSize(),
        ) {
            items(items, key = { it.path }) { item ->
                val layer = rememberGraphicsLayer()
                FileCell(
                    item, fs(item),
                    selected = item.path in selection,
                    onClick = { if (selecting) onToggle(item) else onOpen(item) },
                    // With dragging on, long-press only adds, so a held item lifts the whole selection.
                    onLongClick = { if (drag == null || item.path !in selection) onToggle(item) },
                    modifier = Modifier.animateItem().fileDragSource(drag, item, layer),
                    excluded = item.path in excluded,
                )
            }
        }
    } else {
        LazyColumn(state = listState, contentPadding = contentPadding, modifier = modifier.fillMaxSize()) {
            items(items, key = { it.path }) { item ->
                val layer = rememberGraphicsLayer()
                FileRow(
                    item, fs(item),
                    selected = item.path in selection,
                    selecting = selecting,
                    showPermissions = showPermissions,
                    onClick = { if (selecting) onToggle(item) else onOpen(item) },
                    onLongClick = { if (drag == null || item.path !in selection) onToggle(item) },
                    onMore = { onMore(item) },
                    modifier = Modifier.animateItem().fileDragSource(drag, item, layer),
                    excluded = item.path in excluded,
                )
            }
        }
    }
}
