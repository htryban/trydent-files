package com.trydent.files.ui.browser

import androidx.compose.animation.core.Animatable
import com.trydent.files.ui.components.TipIconButton
import androidx.compose.animation.core.LinearEasing
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawBehind
import com.trydent.files.ui.LocalSliding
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
import com.trydent.files.ui.components.FastScrollbar
import com.trydent.files.ui.components.rememberFastScrollTarget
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
import com.trydent.files.core.settings.SortBy
import com.trydent.files.core.vfs.Capability
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileKind
import com.trydent.files.core.vfs.FileSystem
import com.trydent.files.core.vfs.Posix
import com.trydent.files.core.util.Format
import com.trydent.files.ui.components.DayHeader
import com.trydent.files.ui.components.dayOf
import com.trydent.files.ui.components.groupByDay
import androidx.compose.foundation.lazy.grid.GridItemSpan
import java.time.LocalDate
import com.trydent.files.ui.components.IconTile
import com.trydent.files.ui.components.icon
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Tone
import java.io.File

fun FileItem.subtitle(by: SortBy? = null): String = buildString {
    when {
        isSymlink && linkTarget != null -> append("→ ").append(linkTarget)
        isDirectory -> childCount?.let { append(Format.items(it)) }
        else -> append(Format.size(size))
    }
    // Sorted by Date added, the date shown is the one the order follows.
    val d = Format.date(if (by == SortBy.Added) addedAt ?: lastModified else lastModified)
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
    val model = thumbModel(item, fs)
    if (model == null) {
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
            model = ImageRequest.Builder(context).data(model).build(),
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

/** What to load a picture or video thumbnail from: the file itself, or a cloud thumbnail. */
private fun thumbModel(item: FileItem, fs: FileSystem?): Any? {
    if (item.kind != FileKind.Image && item.kind != FileKind.Video) return null
    item.preview?.let { return it }
    if (fs == null || Capability.Thumbnails !in fs.capabilities) return null
    return fs.localPath(item.path)?.let(::File)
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
    /** What the list is sorted on, for the date the row shows. */
    sortBy: SortBy? = null,
    /** 0 to 1: how strongly the row is tinted (a revealed item fades from 1 to 0). */
    highlight: () -> Float = NoHighlight,
) {
    val bg = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(bg)
            .revealTint(highlight)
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
            Subtitle(item.subtitle(sortBy), excluded)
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
            TipIconButton(Icons.Rounded.MoreVert, "More", onClick = onMore, tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
    highlight: () -> Float = NoHighlight,
) {
    val bg = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
    Column(
        modifier
            .clip(MaterialTheme.shapes.large)
            .background(bg)
            .revealTint(highlight)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(8.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
            val big = item.kind == FileKind.Image || item.kind == FileKind.Video
            if (big && !selected && thumbModel(item, fs) != null) {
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

private val NoHighlight: () -> Float = { 0f }

/** Draws the reveal tint over what's behind; read in the draw phase, so the fade doesn't recompose. */
@Composable
private fun Modifier.revealTint(highlight: () -> Float): Modifier {
    if (highlight === NoHighlight) return this
    val color = MaterialTheme.colorScheme.tertiaryContainer
    return drawBehind { val a = highlight(); if (a > 0f) drawRect(color.copy(alpha = a * 0.9f)) }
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

/** One lazy row of a day-grouped list: a day's header, or one of its items. */
private class Slot(val item: FileItem, val day: LocalDate, val header: Boolean)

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
    /** What the fast scroller's bubble says for an item ([sortScrollLabel] of the sort order). */
    scrollLabel: ((FileItem) -> String?)? = null,
    /** Path of an item to scroll into view and flash; [onRevealed] runs once it has been (or isn't here). */
    reveal: String? = null,
    /** More paths to flash with [reveal] (the first is the one scrolled to). */
    revealAlso: List<String> = emptyList(),
    onRevealed: () -> Unit = {},
    /** The date the list is sorted on, when it is a date sort: its days get headers (see [com.trydent.files.ui.components.dateOf]). */
    dateOf: ((FileItem) -> Long)? = null,
    sortBy: SortBy? = null,
    /** Selects all of a day's items, or deselects them when they all are selected. */
    onToggleDay: ((List<FileItem>) -> Unit)? = null,
    /** A day to scroll to (its header); [onScrolledToDay] runs once it has. */
    scrollToDay: LocalDate? = null,
    onScrolledToDay: () -> Unit = {},
) {
    val selecting = selection.isNotEmpty()
    // With day headers the lazy list has a header row before each day's run: lazy indexes are no longer item indexes.
    val groups = remember(items, dateOf) { dateOf?.let { groupByDay(items, it) } }
    val slots = remember(groups) {
        groups?.flatMap { g -> listOf(Slot(g.items[0], g.day, header = true)) + g.items.map { Slot(it, g.day, header = false) } }
    }
    val itemsOfDay = remember(groups) { groups?.groupBy({ it.day }, { it.items })?.mapValues { it.value.flatten() } }
    fun lazyIndexOf(path: String) = slots?.indexOfFirst { !it.header && it.item.path == path } ?: items.indexOfFirst { it.path == path }
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    // New items sorting before the first one would stay above the top (the lazy layouts keep the old
    // first item anchored): a list that was at the very top stays there.
    val firstKey = items.firstOrNull()?.path
    val seenFirst = remember { arrayOf(firstKey) }
    if (seenFirst[0] != firstKey) {
        seenFirst[0] = firstKey
        if (reveal == null) androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation {
            if (grid && gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset == 0) gridState.requestScrollToItem(0)
            else if (!grid && listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) listState.requestScrollToItem(0)
        }
    }
    var flashPath by remember { mutableStateOf<String?>(null) }
    var flashAlso by remember { mutableStateOf<Set<String>>(emptySet()) }
    val flash = remember { Animatable(0f) }
    // Runs outside the effect: onRevealed() clears the request, which restarts the effect and would cut the fade short.
    val revealScope = rememberCoroutineScope()
    LaunchedEffect(reveal) {
        if (reveal == null) return@LaunchedEffect
        val index = lazyIndexOf(reveal)
        val also = revealAlso.toSet()
        onRevealed()
        if (index < 0) return@LaunchedEffect
        revealScope.launch {
            // Land the item a third of the way down, so it isn't under the top bar.
            if (grid) {
                val h = snapshotFlow { gridState.layoutInfo.viewportSize.height }.first { it > 0 }
                gridState.scrollToItem(index, -h / 3)
            } else {
                val h = snapshotFlow { listState.layoutInfo.viewportSize.height }.first { it > 0 }
                listState.scrollToItem(index, -h / 3)
            }
            flashPath = reveal
            flashAlso = also
            try {
                flash.snapTo(1f)
                flash.animateTo(0f, tween(2000, delayMillis = 300, easing = LinearEasing))
            } finally {
                if (flashPath == reveal) { flashPath = null; flashAlso = emptySet() }
            }
        }
    }
    var lastKey by rememberSaveable { mutableStateOf(scrollResetKey?.toString()) }
    LaunchedEffect(scrollResetKey) {
        val k = scrollResetKey?.toString()
        if (k != lastKey) {
            lastKey = k
            if (grid) gridState.scrollToItem(0) else listState.scrollToItem(0)
        }
    }
    LaunchedEffect(scrollToDay) {
        val day = scrollToDay ?: return@LaunchedEffect
        val at = slots?.indexOfFirst { it.header && it.day == day } ?: -1
        onScrolledToDay()
        if (at >= 0) { if (grid) gridState.scrollToItem(at) else listState.scrollToItem(at) }
    }
    val label: ((Int) -> String?)? = scrollLabel?.let { l -> { i: Int -> (slots?.getOrNull(i)?.item ?: items.getOrNull(i))?.let(l) } }
    @Composable
    fun Header(g: com.trydent.files.ui.components.DayGroup<FileItem>, modifier: Modifier) {
        val day = itemsOfDay?.get(g.day).orEmpty()
        DayHeader(g.day, day.size, selected = day.isNotEmpty() && day.all { it.path in selection },
            onToggle = { onToggleDay?.invoke(day) }, modifier = modifier)
    }
    val scrollbar = Modifier.padding(
        top = contentPadding.calculateTopPadding() + 4.dp,
        bottom = contentPadding.calculateBottomPadding() + 4.dp,
    )
    if (grid) Box(modifier.fillMaxSize()) {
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
            modifier = Modifier.fillMaxSize(),
        ) {
            val cell: @Composable androidx.compose.foundation.lazy.grid.LazyGridItemScope.(FileItem) -> Unit = { item ->
                val layer = rememberGraphicsLayer()
                FileCell(
                    item, fs(item),
                    selected = item.path in selection,
                    onClick = { if (selecting) onToggle(item) else onOpen(item) },
                    // With dragging on, long-press only adds, so a held item lifts the whole selection.
                    onLongClick = { if (drag == null || item.path !in selection) onToggle(item) },
                    modifier = Modifier.animateItem().fileDragSource(drag, item, layer),
                    excluded = item.path in excluded,
                    highlight = if (item.path == flashPath || item.path in flashAlso) flash::value else NoHighlight,
                )
            }
            if (groups == null) items(items, key = { it.path }, itemContent = cell)
            else groups.forEachIndexed { gi, g ->
                item(key = "day:$gi:${g.day}", span = { GridItemSpan(maxLineSpan) }) { Header(g, Modifier.animateItem()) }
                items(g.items, key = { it.path }, itemContent = cell)
            }
        }
        FastScrollbar(rememberFastScrollTarget(gridState), scrollbar.align(Alignment.TopEnd), label)
    } else Box(modifier.fillMaxSize()) {
        LazyColumn(state = listState, contentPadding = contentPadding, modifier = Modifier.fillMaxSize()) {
            val row: @Composable androidx.compose.foundation.lazy.LazyItemScope.(FileItem) -> Unit = { item ->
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
                    sortBy = sortBy,
                    highlight = if (item.path == flashPath || item.path in flashAlso) flash::value else NoHighlight,
                )
            }
            if (groups == null) items(items, key = { it.path }, itemContent = row)
            else groups.forEachIndexed { gi, g ->
                item(key = "day:$gi:${g.day}") { Header(g, Modifier.animateItem()) }
                items(g.items, key = { it.path }, itemContent = row)
            }
        }
        FastScrollbar(rememberFastScrollTarget(listState), scrollbar.align(Alignment.TopEnd), label)
    }
}

/**
 * Stands in for [FileCollection] until its items are there: the same rows or cells, laid out the
 * same way, as blank shapes. Cheap enough to compose with a screen that's about to slide in. Once
 * the screen is in place and the items still haven't come, it pulses gently.
 */
@Composable
fun FileCollectionSkeleton(grid: Boolean, contentPadding: PaddingValues, modifier: Modifier = Modifier) {
    val shade = MaterialTheme.colorScheme.surfaceContainerHighest
    // Nothing that ticks while the screen slides: every frame of the slide counts.
    val pulse: State<Float>? = if (LocalSliding.current) null else
        rememberInfiniteTransition(label = "skeleton")
            .animateFloat(1f, 0.45f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "pulse")
    val faded = modifier.fillMaxSize().graphicsLayer { alpha = pulse?.value ?: 1f }
    if (grid) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(118.dp),
            contentPadding = PaddingValues(
                start = 12.dp, end = 12.dp,
                top = contentPadding.calculateTopPadding() + 4.dp,
                bottom = contentPadding.calculateBottomPadding(),
            ),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            userScrollEnabled = false,
            modifier = faded,
        ) {
            items(SkeletonCells) { i ->
                Column(
                    Modifier
                        .clip(MaterialTheme.shapes.large)
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .padding(8.dp),
                ) {
                    Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(16.dp)).background(shade))
                    Spacer(Modifier.height(10.dp))
                    SkeletonBar(SkeletonWidths[i % SkeletonWidths.size], 12.dp, shade, Modifier.padding(horizontal = 4.dp))
                    Spacer(Modifier.height(8.dp))
                    SkeletonBar(0.4f, 10.dp, shade, Modifier.padding(horizontal = 4.dp))
                    Spacer(Modifier.height(4.dp))
                }
            }
        }
    } else {
        LazyColumn(contentPadding = contentPadding, userScrollEnabled = false, modifier = faded) {
            items(SkeletonRows) { i ->
                // FileRow's paddings, its 46 dp picture and the 48 dp menu button it ends with.
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 1.dp)
                        .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(46.dp).clip(RoundedCornerShape(46.dp * 0.32f)).background(shade))
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        SkeletonBar(SkeletonWidths[i % SkeletonWidths.size], 14.dp, shade)
                        Spacer(Modifier.height(8.dp))
                        SkeletonBar(0.32f, 10.dp, shade)
                    }
                    Spacer(Modifier.size(48.dp))
                }
            }
        }
    }
}

private const val SkeletonRows = 16
private const val SkeletonCells = 24
/** Name lengths vary, so the placeholder's do too. */
private val SkeletonWidths = floatArrayOf(0.62f, 0.45f, 0.74f, 0.53f, 0.68f, 0.4f, 0.58f)

@Composable
private fun SkeletonBar(width: Float, height: Dp, color: Color, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth(width).height(height).clip(RoundedCornerShape(50)).background(color))
}

/**
 * Fades [content] in when it takes over from a placeholder ([late]); content that's there when
 * its screen first shows just appears.
 */
@Composable
fun FadeInIfLate(late: Boolean, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val alpha = remember { Animatable(if (late) 0f else 1f) }
    LaunchedEffect(Unit) { alpha.animateTo(1f, tween(200)) }
    Box(modifier.fillMaxSize().graphicsLayer { this.alpha = alpha.value }, content = content)
}
