package com.trydent.files.ui.browser

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.NoteAdd
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FileCopy
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.trydent.files.AppContainer
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.ops.ClipState
import com.trydent.files.core.root.RootState
import com.trydent.files.core.settings.SortSpec
import com.trydent.files.core.settings.ViewMode
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import com.trydent.files.core.vfs.RootFileSystem
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.components.EmptyState
import com.trydent.files.core.search.SearchExclusions
import com.trydent.files.ui.components.Pill
import com.trydent.files.ui.components.SortChip
import com.trydent.files.ui.components.sortFiles
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class BrowserState(
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val items: List<FileItem> = emptyList(),
    val error: String? = null,
    val selection: Set<String> = emptySet(),
    val hiddenCount: Int = 0,
    val sort: SortSpec = SortSpec.DEFAULT,
    /** This folder has a sort order of its own. */
    val customSort: Boolean = false,
)

private data class Listing(val raw: List<FileItem>?, val error: String?, val loading: Pair<Boolean, Boolean>, val selection: Set<String>)

class BrowserViewModel(private val c: AppContainer, val location: FsLocation) : ViewModel() {
    private val raw = MutableStateFlow<List<FileItem>?>(null)
    private val error = MutableStateFlow<String?>(null)
    private val loading = MutableStateFlow(true to false) // (initial load, pull refresh)
    private val selection = MutableStateFlow<Set<String>>(emptySet())
    val fs get() = c.fileSystems[location]

    private val sortKey = location.toString()

    val state: StateFlow<BrowserState> = combine(
        combine(raw, error, loading, selection, ::Listing),
        c.settings.settings,
        c.folderSort.orders,
    ) { l, s, orders ->
        val all = l.raw.orEmpty()
        val visible = if (s.showHidden) all else all.filterNot { it.isHidden }
        val custom = orders[sortKey]
        val spec = custom ?: s.defaultSort
        BrowserState(
            loading = l.loading.first, refreshing = l.loading.second, items = sortFiles(visible, spec, s.foldersFirst),
            error = l.error, selection = l.selection, hiddenCount = all.size - visible.size,
            sort = spec, customSort = custom != null,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BrowserState())

    fun setSort(spec: SortSpec) = c.folderSort.set(sortKey, spec, c.settings.settings.value.defaultSort)
    fun resetSort() = c.folderSort.reset(sortKey)

    init {
        load()
        viewModelScope.launch { c.ops.changes.filter { it == location }.collect { load(quiet = true) } }
    }

    fun load(quiet: Boolean = false, pull: Boolean = false) {
        viewModelScope.launch {
            if (pull) loading.value = loading.value.first to true
            else if (!quiet && raw.value == null) loading.value = true to false
            try {
                raw.value = fs.list(location.path)
                error.value = null
            } catch (e: Exception) {
                error.value = e.message ?: e.javaClass.simpleName
            } finally {
                loading.value = false to false
            }
        }
    }

    fun toggle(item: FileItem) = selection.value.let {
        selection.value = if (item.path in it) it - item.path else it + item.path
    }
    fun selectAll() { selection.value = state.value.items.map { it.path }.toSet() }
    fun clearSelection() { selection.value = emptySet() }
    fun selected(): List<FileItem> = state.value.items.filter { it.path in selection.value }

    fun create(name: String, folder: Boolean) {
        viewModelScope.launch {
            try {
                val path = location.child(name).path
                if (folder) fs.mkdir(path) else fs.createFile(path)
                load(quiet = true)
            } catch (e: Exception) {
                c.ops.message(e.message ?: "Couldn't create “$name”")
            }
        }
    }

}

/** "Internal storage" for the primary volume root, "Root" for /, else the folder name. */
fun FsLocation.displayName(primaryPath: String): String = when {
    fsId == LocalFileSystem.ID && path == primaryPath -> "Internal storage"
    path == "/" -> if (fsId == RootFileSystem.ID) "Root" else "/"
    else -> name
}

/** Crumbs worth showing: local paths start at their volume, others at /. */
private fun crumbs(location: FsLocation, primaryPath: String): List<FsLocation> {
    val all = location.lineage()
    if (location.fsId != LocalFileSystem.ID) return all
    val start = when {
        location.path.startsWith(primaryPath) -> primaryPath
        location.path.startsWith("/storage/") -> "/storage/" + location.path.removePrefix("/storage/").substringBefore('/')
        else -> "/"
    }
    return all.filter { it.path.length >= start.length }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun BrowserScreen(location: FsLocation) {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vm = viewModel(key = location.toString()) { BrowserViewModel(c, location) }
    val state by vm.state.collectAsStateWithLifecycle()
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    val clip by c.ops.clipboard.collectAsStateWithLifecycle()
    val root by c.root.state.collectAsStateWithLifecycle()
    LaunchedEffect(root is RootState.Granted) {
        if (root is RootState.Granted && location.fsId == RootFileSystem.ID && state.error != null) vm.load()
    }
    val actions = rememberFileActionsState()
    var newDialog by remember { mutableStateOf<Boolean?>(null) } // true = folder, false = file
    var menu by remember { mutableStateOf(false) }
    val selecting = state.selection.isNotEmpty()
    val isRootFs = location.fsId == RootFileSystem.ID
    val title = location.displayName(c.storage.primaryPath)
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()

    BackHandler(enabled = selecting) { vm.clearSelection() }
    val drop = rememberPaneDropState(location, nav.pane, enabled = nav.dual)
    val exclusions = settings.searchExcluded
    // The exclusion that keeps this folder out of search (it, or a folder above it).
    val covering = remember(exclusions, location) { SearchExclusions.coveringOf(exclusions, location) }
    // Items in this folder that are excluded themselves, to mark them.
    val excludedHere = remember(exclusions, location) {
        val here = SearchExclusions.clean(location.path)
        exclusions.filter { SearchExclusions.sameFiles(it.fsId, location.fsId) && it.path.substringBeforeLast('/').ifEmpty { "/" } == here }
            .mapTo(HashSet()) { it.path }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            if (selecting) {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = vm::clearSelection) { Icon(Icons.Rounded.Close, "Clear selection") }
                    },
                    title = { Text("${state.selection.size} selected") },
                    actions = {
                        IconButton(onClick = vm::selectAll) { Icon(Icons.Rounded.SelectAll, "Select all") }
                        IconButton(onClick = {
                            c.ops.copy(vm.selected()); vm.clearSelection(); c.ops.message("Pick a folder, then Paste")
                        }) { Icon(Icons.Rounded.FileCopy, "Copy") }
                        IconButton(onClick = {
                            c.ops.cut(vm.selected()); vm.clearSelection(); c.ops.message("Pick a folder, then Move here")
                        }) { Icon(Icons.AutoMirrored.Rounded.DriveFileMove, "Move") }
                        IconButton(onClick = {
                            val items = vm.selected(); scope.launch { shareItems(context, c, items) }
                        }) { Icon(Icons.Rounded.Share, "Share") }
                        IconButton(onClick = { actions.delete = vm.selected(); vm.clearSelection() }) {
                            Icon(Icons.Rounded.Delete, "Delete")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                )
            } else {
                TopAppBar(
                    scrollBehavior = scroll,
                    navigationIcon = {
                        IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                    },
                    title = {
                        Column {
                            Text(title, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                            Text(
                                buildString {
                                    append(c.fileSystems[location].label)
                                    if (!state.loading && state.error == null) append(" · ").append(Format.items(state.items.size))
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = { nav.search() }) { Icon(Icons.Rounded.Search, "Search in this folder") }
                        IconButton(onClick = {
                            c.settings.setViewMode(if (settings.viewMode == ViewMode.List) ViewMode.Grid else ViewMode.List)
                        }) {
                            Icon(
                                if (settings.viewMode == ViewMode.List) Icons.Rounded.GridView else Icons.AutoMirrored.Rounded.ViewList,
                                "Change view",
                            )
                        }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text(if (settings.showHidden) "Hide hidden files" else "Show hidden files") },
                                    leadingIcon = {
                                        Icon(if (settings.showHidden) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, null)
                                    },
                                    onClick = { c.settings.setShowHidden(!settings.showHidden); menu = false },
                                )
                                DropdownMenuItem(
                                    text = { Text("New folder") },
                                    leadingIcon = { Icon(Icons.Rounded.CreateNewFolder, null) },
                                    onClick = { newDialog = true; menu = false },
                                )
                                DropdownMenuItem(
                                    text = { Text("New file") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Rounded.NoteAdd, null) },
                                    onClick = { newDialog = false; menu = false },
                                )
                                if (covering == null || SearchExclusions.same(covering, location)) {
                                    DropdownMenuItem(
                                        text = { Text(if (covering == null) "Exclude from search" else "Include in search") },
                                        leadingIcon = { Icon(if (covering == null) Icons.Rounded.SearchOff else Icons.Rounded.Search, null) },
                                        onClick = {
                                            menu = false
                                            if (covering == null) {
                                                c.settings.excludeFromSearch(listOf(location))
                                                c.ops.message("“$title” won't show up in search, except when you search inside it")
                                            } else {
                                                c.settings.includeInSearch(covering)
                                                c.ops.message("“$title” shows up in search again")
                                            }
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text("Refresh") },
                                    leadingIcon = { Icon(Icons.Rounded.Refresh, null) },
                                    onClick = { vm.load(pull = true); menu = false },
                                )
                                if (!isRootFs && root is RootState.Granted) {
                                    DropdownMenuItem(
                                        text = { Text("Open as root") },
                                        leadingIcon = { Icon(Icons.Rounded.Lock, null) },
                                        onClick = { menu = false; nav.browse(FsLocation(RootFileSystem.ID, location.path)) },
                                    )
                                }
                            }
                        }
                    },
                )
            }
        },
        floatingActionButton = {
            AnimatedVisibility(visible = !selecting && clip == null && !drop.active, enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
                ExtendedFloatingActionButton(
                    onClick = { newDialog = true },
                    icon = { Icon(Icons.Rounded.Add, null) },
                    text = { Text("New folder") },
                )
            }
        },
        bottomBar = {
            val other = nav.otherLocation
            when {
                selecting && other != null && other != location -> TransferBar(
                    destination = other.displayName(c.storage.primaryPath),
                    toRight = nav.pane == 0,
                    onCopy = { c.ops.transfer(vm.selected(), other, move = false); vm.clearSelection() },
                    onMove = { c.ops.transfer(vm.selected(), other, move = true); vm.clearSelection() },
                )
                clip != null -> PasteBar(clip!!, onPaste = { c.ops.paste(location) }, onCancel = c.ops::clearClipboard)
            }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            Breadcrumbs(location, c.storage.primaryPath, isRootFs) { nav.browse(it) }
            if (!state.loading && state.error == null) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SortChip(
                        spec = state.sort,
                        onSelect = { it?.let(vm::setSort) },
                        custom = state.customSort,
                        defaultSpec = settings.defaultSort,
                        onReset = vm::resetSort,
                        foldersFirst = settings.foldersFirst,
                        onFoldersFirst = c.settings::setFoldersFirst,
                    )
                    Spacer(Modifier.weight(1f))
                    if (covering != null) {
                        Icon(
                            Icons.Rounded.SearchOff, null, Modifier.size(14.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "Excluded from search",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (state.customSort) Text(
                            "  ·  ",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (state.customSort) {
                        Text(
                            "Saved for this folder",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            val bottom = PaddingValues(bottom = pad.calculateBottomPadding() + 96.dp)
            when {
                state.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator() }
                state.error != null -> ErrorState(
                    message = state.error!!,
                    canUseRoot = !isRootFs && root is RootState.Granted,
                    needsRoot = isRootFs && root !is RootState.Granted,
                    onRoot = { nav.browse(FsLocation(RootFileSystem.ID, location.path)) },
                    onGrant = { c.rootAccess.grant() },
                    onRetry = { vm.load() },
                )
                else -> PaneDropZone(
                    drop = drop,
                    destinationName = title,
                    onTransfer = { d, move -> c.ops.transfer(d.items, location, move) },
                ) { PullToRefreshBox(
                    isRefreshing = state.refreshing,
                    onRefresh = { vm.load(pull = true) },
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (state.items.isEmpty()) {
                        EmptyState(
                            Icons.Rounded.FolderOff,
                            "Nothing here",
                            if (state.hiddenCount > 0) "${Format.items(state.hiddenCount)} hidden" else "This folder is empty",
                        )
                    } else {
                        FileCollection(
                            items = state.items,
                            fs = { vm.fs },
                            grid = settings.viewMode == ViewMode.Grid,
                            selection = state.selection,
                            showPermissions = isRootFs,
                            contentPadding = bottom,
                            onOpen = { item ->
                                if (item.isDirectory) nav.browse(item.location)
                                else scope.launch { openItem(context, c, item) }
                            },
                            onToggle = vm::toggle,
                            onMore = { actions.sheet = it },
                            scrollResetKey = state.sort to settings.foldersFirst,
                            excluded = excludedHere,
                            drag = if (nav.dual) FileDragSource(
                                enabled = true,
                                items = { vm.selected().ifEmpty { listOf(it) } },
                                from = location,
                                pane = nav.pane,
                                done = vm::clearSelection,
                            ) else null,
                        )
                    }
                } }
            }
        }
    }

    FileActionsHost(actions, onChanged = { vm.load(quiet = true) })

    newDialog?.let { folder ->
        NameDialog(
            title = if (folder) "New folder" else "New file",
            initial = if (folder) "New folder" else "New file.txt",
            selectStem = !folder,
            confirm = "Create",
            onDismiss = { newDialog = null },
        ) { name -> newDialog = null; vm.create(name, folder) }
    }
}

@Composable
private fun Breadcrumbs(location: FsLocation, primaryPath: String, rootFs: Boolean, onClick: (FsLocation) -> Unit) {
    val crumbs = crumbs(location, primaryPath)
    val listState = rememberLazyListState()
    LaunchedEffect(location) { listState.scrollToItem((crumbs.size - 1).coerceAtLeast(0)) }
    LazyRow(
        state = listState,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (rootFs) item { Pill("ROOT", Accent.Red.tone(), Modifier.padding(end = 6.dp)) }
        itemsIndexed(crumbs) { i, crumb ->
            val last = i == crumbs.lastIndex
            val shape = Modifier.clip(RoundedCornerShape(50))
            Text(
                crumb.displayName(primaryPath),
                style = MaterialTheme.typography.labelLarge,
                color = if (last) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = (if (last) shape.background(MaterialTheme.colorScheme.secondaryContainer)
                else shape.clickable { onClick(crumb) })
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
            if (!last) {
                Icon(
                    Icons.AutoMirrored.Rounded.KeyboardArrowRight, null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}

@Composable
private fun TransferBar(destination: String, toRight: Boolean, onCopy: () -> Unit, onMove: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(
            Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (toRight) Icons.AutoMirrored.Rounded.ArrowForward else Icons.AutoMirrored.Rounded.ArrowBack,
                null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "To the other pane",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.8f),
                )
                Text(
                    destination,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
            }
            FilledTonalButton(onClick = onMove, contentPadding = PaddingValues(horizontal = 14.dp)) {
                Icon(Icons.AutoMirrored.Rounded.DriveFileMove, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp)); Text("Move")
            }
            Spacer(Modifier.width(6.dp))
            Button(onClick = onCopy, contentPadding = PaddingValues(horizontal = 14.dp)) {
                Icon(Icons.Rounded.FileCopy, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp)); Text("Copy")
            }
        }
    }
}

@Composable
private fun PasteBar(clip: ClipState, onPaste: () -> Unit, onCancel: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "${Format.items(clip.items.size)} to ${if (clip.cut) "move" else "copy"}",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    clip.items.joinToString { it.name },
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = onCancel) { Text("Cancel") }
            Spacer(Modifier.width(4.dp))
            Button(onClick = onPaste) {
                Icon(Icons.Rounded.ContentPaste, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (clip.cut) "Move here" else "Paste")
            }
        }
    }
}

@Composable
private fun ErrorState(
    message: String,
    canUseRoot: Boolean,
    needsRoot: Boolean,
    onRoot: () -> Unit,
    onGrant: () -> Unit,
    onRetry: () -> Unit,
) {
    EmptyState(
        icon = Icons.Rounded.Lock,
        title = if (needsRoot) "Root access needed" else "Can't open this folder",
        message = message,
        tone = Accent.Red.tone(),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onRetry) { Text("Retry") }
            when {
                needsRoot -> Button(onClick = onGrant) { Text("Grant root") }
                canUseRoot -> FilledTonalButton(onClick = onRoot) { Text("Open as root") }
            }
        }
    }
}
