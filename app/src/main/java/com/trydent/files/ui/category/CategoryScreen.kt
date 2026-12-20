package com.trydent.files.ui.category

import com.trydent.files.core.storage.LogFolders
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FileCopy
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.trydent.files.ui.components.Scaffold
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import com.trydent.files.ui.Route
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.trydent.files.AppContainer
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.search.SearchOrigin
import com.trydent.files.core.settings.CategoryViewStyle
import com.trydent.files.core.settings.SortBy
import com.trydent.files.core.settings.ViewMode
import com.trydent.files.core.storage.Category
import com.trydent.files.core.storage.CategorySource
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.heldWhileSliding
import com.trydent.files.ui.browser.FadeInIfLate
import com.trydent.files.ui.browser.FileCollectionSkeleton
import com.trydent.files.ui.browser.FileActionsHost
import com.trydent.files.ui.browser.FileCollection
import com.trydent.files.ui.browser.FileDragSource
import com.trydent.files.ui.browser.openItem
import com.trydent.files.ui.browser.rememberFileActionsState
import com.trydent.files.ui.browser.shareItems
import com.trydent.files.ui.browser.SelectionMenu
import com.trydent.files.ui.components.EmptyState
import com.trydent.files.ui.components.TipIconButton
import com.trydent.files.ui.components.SortChip
import com.trydent.files.ui.components.DayPickerDialog
import com.trydent.files.ui.components.dateOf
import com.trydent.files.ui.components.dayOf
import androidx.compose.material.icons.rounded.CalendarMonth
import com.trydent.files.ui.components.sortFiles
import com.trydent.files.ui.components.sortScrollLabel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CategoryUi(
    val loading: Boolean = true,
    /** A pull to refresh is listing again (the old files stay on screen meanwhile). */
    val refreshing: Boolean = false,
    val items: List<FileItem> = emptyList(),
    val selection: Set<String> = emptySet(),
    /** The category folder's own files and subfolders, for the styles that list it like a file explorer. */
    val listing: List<FileItem>? = null,
) {
    /**
     * Everything that can be selected: the category's files and its folder's own listing. A file can be in
     * both (a folder category lists its folder), so each path counts once, or a selection would carry it twice.
     */
    val selectable: List<FileItem> get() = (items + listing.orEmpty()).distinctBy { it.path }
}

class CategoryViewModel(private val c: AppContainer, private val source: CategorySource) : ViewModel() {
    val state = MutableStateFlow(CategoryUi())
    private var loading: Job? = null

    init {
        load()
        viewModelScope.launch { c.ops.changes.collect { load() } }
        // Hidden files shown or hidden, or something excluded from search (built-in categories leave it out).
        viewModelScope.launch {
            c.settings.settings.map { Triple(it.showHidden, it.searchExcluded, it.categoryView) }.distinctUntilChanged().drop(1).collect { load() }
        }
    }

    fun load(pull: Boolean = false) {
        loading?.cancel()
        if (pull) state.update { it.copy(refreshing = true) }
        loading = viewModelScope.launch {
            try {
                val settings = c.settings.settings.value
                val items = c.categories.items(source, settings.showHidden)
                val listing = categoryListing(c.fileSystems, source.ownFolder(), settings.categoryView, settings.showHidden)
                state.update {
                    val paths = (items + listing.orEmpty()).mapTo(HashSet()) { i -> i.path }
                    it.copy(loading = false, refreshing = false, items = items, listing = listing, selection = it.selection.filter { p -> p in paths }.toSet())
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e // a newer load took over and ends the refresh
            } catch (e: Exception) {
                state.update { it.copy(loading = false, refreshing = false) }
            }
        }
    }

    fun toggle(item: FileItem) = state.update {
        it.copy(selection = if (item.path in it.selection) it.selection - item.path else it.selection + item.path)
    }
    fun clear() = state.update { it.copy(selection = emptySet()) }
    fun selectAll() = state.update { s -> s.copy(selection = s.selectable.map { it.path }.toSet()) }
    /** Selects [items], or deselects them when they all are selected already. */
    fun toggleAll(items: List<FileItem>) = state.update {
        val paths = items.map { i -> i.path }
        it.copy(selection = if (paths.all { p -> p in it.selection }) it.selection - paths.toSet() else it.selection + paths)
    }
    fun select(items: List<FileItem>) = state.update { it.copy(selection = it.selection + items.map { i -> i.path }) }
    fun selected() = state.value.selectable.filter { it.path in state.value.selection }
}

/** What a built-in category's screen shows and offers. */
private class CategoryView(
    /** Names its view model and its remembered sort order. */
    val key: String,
    val title: String,
    val source: CategorySource,
    val emptyText: String,
    /** Pictures and videos, shown as a grid. */
    val gallery: Boolean,
    /** Where "Open folder" goes. */
    val folders: List<FsLocation>,
    val search: SearchOrigin,
)

@Composable
fun CategoryScreen(category: Category) {
    val folder = remember(category) { category.folder() }
    CategoryScreen(
        CategoryView(
            key = "category:${category.name}",
            title = category.name,
            source = CategorySource.Builtin(category),
            emptyText = category.emptyText,
            gallery = category.isGallery,
            folders = if (category == Category.Logs) rememberLogFolders() else listOfNotNull(folder),
            search = SearchOrigin.of(category),
        ),
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CategoryScreen(view: CategoryView) {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val multiWindow = com.trydent.files.ui.browser.rememberMultiWindow()
    val scope = rememberCoroutineScope()
    val vm = viewModel(key = view.key) { CategoryViewModel(c, view.source) }
    val live by vm.state.collectAsStateWithLifecycle()
    // Files that come in while the screen slides in wait until it's in place.
    val state = heldWhileSliding(live)
    val startedLoading = remember { state.loading }
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    val actions = rememberFileActionsState()
    val selecting = state.selection.isNotEmpty()
    // Pictures and videos read best as a grid.
    val gallery = view.gallery
    val grid = settings.viewMode == ViewMode.Grid || gallery
    val orders by c.folderSort.orders.collectAsStateWithLifecycle()
    val sortKey = view.key
    val custom = orders[sortKey]
    val sort = custom ?: settings.defaultSort
    var folderMenu by remember { mutableStateOf(false) }
    var viewMenu by remember { mutableStateOf(false) }

    // Recents is one newest-first list: grouping it by folder would defeat it.
    val recents = view.key == "category:Recents"
    val style = if (recents) CategoryViewStyle.Flat else settings.categoryView
    val ownFolder = view.folders.singleOrNull()
    val usesFolders = style == CategoryViewStyle.Folders || style == CategoryViewStyle.FoldersOnTop
    // Folders: a category with its own folder lists it like a file explorer.
    val explorer = style == CategoryViewStyle.Folders && ownFolder != null
    // The folder (of a category without its own) whose files fill the screen.
    var drill by rememberSaveable(style) { mutableStateOf<String?>(null) }
    val scoped = remember(state.items, drill) {
        drill?.let { d -> state.items.filter { it.location.parent?.path == d } } ?: state.items
    }
    LaunchedEffect(scoped.isEmpty(), state.loading) { if (drill != null && scoped.isEmpty() && !state.loading) drill = null }
    val items = remember(scoped, sort) { sortFiles(scoped, sort, foldersFirst = false) }
    val listing = state.listing
    val listingMissing = ownFolder != null && usesFolders && listing == null
    val explorerItems = remember(listing, sort) { sortFiles(listing.orEmpty(), sort, foldersFirst = true) }
    val dirs = remember(explorerItems) { explorerItems.filter { it.isDirectory } }
    val primary = remember { c.storage.primaryPath }
    val groups = remember(items, style, explorer, sort) {
        if (style == CategoryViewStyle.Flat || explorer) emptyList()
        else {
            // The folders follow the sort too (by name, newest file, number of files...), as Browse sorts folders.
            val found = groupByFolder(items, primary)
            if (sort.by == SortBy.Name) {
                // By the name shown ("KernelSU", not its folder "log").
                val byName = found.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
                if (sort.descending) byName.reversed() else byName
            } else {
                val rank = sortFiles(found.map { it.asItem() }, sort, foldersFirst = false).withIndex().associate { it.value.location to it.index }
                found.sortedBy { rank[it.location] }
            }
        }
    }
    val entries = remember(style, drill, groups, dirs, items, ownFolder) {
        when {
            drill != null -> null
            style == CategoryViewStyle.Folders && ownFolder == null -> folderEntries(groups)
            style == CategoryViewStyle.FoldersOnTop ->
                foldersOnTop(if (ownFolder != null) directoryEntries(dirs) else folderEntries(groups), items)
            style == CategoryViewStyle.Grouped -> grouped(groups)
            else -> null
        }
    }
    val listItems = if (explorer) explorerItems else items
    // Day headers go with the flat list (the folder-grouped views have their own sections).
    val dateOf = remember(sort) { if (entries == null) sort.dateOf() else null }
    var pickingDay by remember { mutableStateOf(false) }
    var scrollDay by remember { mutableStateOf<java.time.LocalDate?>(null) }
    val files = if (explorer) explorerItems.filter { !it.isDirectory } else items
    val empty = when {
        explorer -> listing.isNullOrEmpty()
        style == CategoryViewStyle.FoldersOnTop && ownFolder != null -> state.items.isEmpty() && dirs.isEmpty()
        else -> state.items.isEmpty()
    }
    val foldersOnly = style == CategoryViewStyle.Folders && !explorer && drill == null
    val drillName = drill?.let { d -> LogFolders.label(d) ?: d.trimEnd('/').substringAfterLast('/') }
    val onFolder: (FileItem) -> Unit = { f -> if (ownFolder != null) nav.browse(f.location) else drill = f.path }

    BackHandler(enabled = selecting) { vm.clear() }
    BackHandler(enabled = drill != null && !selecting) { drill = null }

    Scaffold(
        topBar = {
            if (selecting) {
                TopAppBar(
                    navigationIcon = { TipIconButton(Icons.Rounded.Close, "Clear", onClick = vm::clear) },
                    title = { Text("${state.selection.size} selected") },
                    actions = {
                        TipIconButton(Icons.Rounded.FileCopy, "Copy", onClick = { c.ops.copy(vm.selected()); vm.clear() })
                        TipIconButton(Icons.Rounded.ContentCut, "Cut", onClick = { c.ops.cut(vm.selected()); vm.clear() })
                        TipIconButton(Icons.Rounded.Share, "Share", onClick = { val s = vm.selected(); scope.launch { shareItems(context, c, s) } })
                        TipIconButton(Icons.Rounded.Delete, "Delete", onClick = { actions.delete = vm.selected(); vm.clear() })
                        SelectionMenu(
                            selected = vm::selected, actions = actions, groupName = view.title, destination = null,
                            downloads = remember { Category.Downloads.folder() }, shownFolder = null, onSelectAll = vm::selectAll, onClear = vm::clear,
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                )
            } else {
                TopAppBar(
                    navigationIcon = { TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = { if (drill != null) drill = null else nav.back() }) },
                    title = {
                        Column {
                            Text(drillName ?: view.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            // An empty line while loading keeps the title where it'll stay.
                            Text(
                                if (state.loading) "" else "${Format.items(files.size)} · ${Format.size(files.sumOf { it.size })}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    actions = {
                        TipIconButton(Icons.Rounded.Search, "Search", onClick = { nav.search(view.search) })
                        if (view.folders.isNotEmpty()) Box {
                            TipIconButton(Icons.Rounded.FolderOpen, "Open folder", onClick = {
                                view.folders.singleOrNull()?.let(nav::browse) ?: run { folderMenu = true }
                            })
                            DropdownMenu(expanded = folderMenu, onDismissRequest = { folderMenu = false }) {
                                view.folders.forEach { f ->
                                    DropdownMenuItem(
                                        text = { Text(LogFiles.folderLabel(f)) },
                                        leadingIcon = { Icon(Icons.Rounded.Folder, null) },
                                        onClick = { folderMenu = false; nav.browse(f) },
                                    )
                                }
                            }
                        }
                        if (!recents) Box {
                            TipIconButton(Icons.Rounded.ViewAgenda, "Category view", onClick = { viewMenu = true })
                            DropdownMenu(expanded = viewMenu, onDismissRequest = { viewMenu = false }) {
                                CategoryViewStyle.entries.forEach { st ->
                                    DropdownMenuItem(
                                        text = { Text(st.label) },
                                        trailingIcon = { if (st == style) Icon(Icons.Rounded.Check, null) },
                                        onClick = { viewMenu = false; c.settings.setCategoryView(st) },
                                    )
                                }
                            }
                        }
                        if (!gallery) {
                            TipIconButton(if (grid) Icons.AutoMirrored.Rounded.ViewList else Icons.Rounded.GridView, "Change view", onClick = {
                                c.settings.setViewMode(if (settings.viewMode == ViewMode.List) ViewMode.Grid else ViewMode.List)
                            })
                        }
                    },
                )
            }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            // Shown while loading too, so the files don't move down when they come.
            val showSort = !foldersOnly && (state.loading || !empty)
            val appLogs = view.key == "category:Logs"
            if (showSort || appLogs) Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (showSort) SortChip(
                    spec = sort,
                    onSelect = { it?.let { s -> c.folderSort.set(sortKey, s, settings.defaultSort) } },
                    custom = custom != null,
                    defaultSpec = settings.defaultSort,
                    onReset = { c.folderSort.reset(sortKey) },
                )
                if (showSort && dateOf != null && !state.loading) TipIconButton(Icons.Rounded.CalendarMonth, "Pick a day", onClick = { pickingDay = true })
                Spacer(Modifier.weight(1f))
                // Logs apps keep in their own storage (root): a screen of its own.
                if (appLogs) AssistChip(
                    onClick = { nav.push(Route.AppLogs) },
                    label = { Text("App logs") },
                    leadingIcon = { Icon(Icons.Rounded.Apps, null, Modifier.size(AssistChipDefaults.IconSize)) },
                )
            }
            PullToRefreshBox(isRefreshing = state.refreshing, onRefresh = { vm.load(pull = true) }, modifier = Modifier.fillMaxSize()) { when {
                state.loading || listingMissing -> FileCollectionSkeleton(grid, PaddingValues(bottom = pad.calculateBottomPadding() + 24.dp))
                empty -> EmptyState(Icons.Rounded.FolderOff, view.emptyText, modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()))
                else -> FadeInIfLate(startedLoading) {
                    val open: (FileItem) -> Unit = {
                        if (it.isDirectory) nav.browse(it.location)
                        // Logs: text-like files (most system logs have no extension) open in the text viewer.
                        else if (!(view.key == "category:Logs" && LogFiles.open(nav, it, settings.textEditor)))
                            scope.launch { openItem(context, c, it, siblings = files, nav = nav) }
                    }
                    val fsOf: (FileItem) -> com.trydent.files.core.vfs.FileSystem? = { c.fileSystems[it.location] }
                    val excluded = settings.searchExcluded.mapTo(HashSet()) { it.path }
                    // Two panes: drag photos, downloads... straight into the folder open on the other side.
                    val drag = if (nav.dual || multiWindow) FileDragSource(
                        enabled = true,
                        items = { vm.selected().ifEmpty { listOf(it) } },
                        from = null,
                        pane = nav.pane,
                        done = vm::clear,
                        external = { com.trydent.files.core.util.FileOpener.dragClip(context, c.fileSystems, it) },
                    ) else null
                    val contentPadding = PaddingValues(bottom = pad.calculateBottomPadding() + 24.dp)
                    if (entries != null) SectionedCollection(
                        entries = entries,
                        fs = fsOf,
                        grid = grid,
                        selection = state.selection,
                        contentPadding = contentPadding,
                        onOpen = open,
                        onFolder = onFolder,
                        onBrowse = nav::browse,
                        onToggle = vm::toggle,
                        onMore = { actions.sheet = it },
                        scrollResetKey = sort to style,
                        excluded = excluded,
                        drag = drag,
                    ) else FileCollection(
                        items = listItems,
                        fs = fsOf,
                        grid = grid,
                        selection = state.selection,
                        showPermissions = false,
                        contentPadding = contentPadding,
                        onOpen = open,
                        onToggle = vm::toggle,
                        onMore = { actions.sheet = it },
                        scrollResetKey = Triple(sort, style, drill),
                        scrollLabel = remember(sort) { sortScrollLabel(sort) },
                        dateOf = dateOf,
                        sortBy = sort.by,
                        onToggleDay = vm::toggleAll,
                        scrollToDay = scrollDay,
                        onScrolledToDay = { scrollDay = null },
                        excluded = excluded,
                        drag = drag,
                    )
                }
            } }
        }
    }
    if (pickingDay && dateOf != null) DayPickerDialog(
        days = remember(listItems, dateOf) { listItems.mapTo(HashSet()) { dayOf(dateOf(it)) } },
        onDismiss = { pickingDay = false },
        onPick = { day ->
            pickingDay = false
            vm.select(listItems.filter { dayOf(dateOf(it)) == day })
            scrollDay = day
        },
    )
    FileActionsHost(actions, onChanged = vm::load, shownFolder = null)
}
