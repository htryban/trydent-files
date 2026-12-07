package com.trydent.files.ui.category

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FileCopy
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import com.trydent.files.ui.components.SortChip
import com.trydent.files.ui.components.sortFiles
import com.trydent.files.ui.components.sortScrollLabel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CategoryUi(val loading: Boolean = true, val items: List<FileItem> = emptyList(), val selection: Set<String> = emptySet())

class CategoryViewModel(private val c: AppContainer, private val source: CategorySource) : ViewModel() {
    val state = MutableStateFlow(CategoryUi())
    private var loading: Job? = null

    init {
        load()
        viewModelScope.launch { c.ops.changes.collect { load() } }
        // Hidden files shown or hidden, or something excluded from search (built-in categories leave it out).
        viewModelScope.launch {
            c.settings.settings.map { it.showHidden to it.searchExcluded }.distinctUntilChanged().drop(1).collect { load() }
        }
    }

    fun load() {
        loading?.cancel()
        loading = viewModelScope.launch {
            val items = c.categories.items(source, c.settings.settings.value.showHidden)
            state.update { it.copy(loading = false, items = items, selection = it.selection.filter { p -> items.any { i -> i.path == p } }.toSet()) }
        }
    }

    fun toggle(item: FileItem) = state.update {
        it.copy(selection = if (item.path in it.selection) it.selection - item.path else it.selection + item.path)
    }
    fun clear() = state.update { it.copy(selection = emptySet()) }
    fun selectAll() = state.update { s -> s.copy(selection = s.items.map { it.path }.toSet()) }
    fun selected() = state.value.items.filter { it.path in state.value.selection }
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
            folders = listOfNotNull(folder),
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
    val items = remember(state.items, sort) { sortFiles(state.items, sort, foldersFirst = false) }
    var folderMenu by remember { mutableStateOf(false) }

    BackHandler(enabled = selecting) { vm.clear() }

    Scaffold(
        topBar = {
            if (selecting) {
                TopAppBar(
                    navigationIcon = { IconButton(onClick = vm::clear) { Icon(Icons.Rounded.Close, "Clear") } },
                    title = { Text("${state.selection.size} selected") },
                    actions = {
                        IconButton(onClick = { c.ops.copy(vm.selected()); vm.clear() }) { Icon(Icons.Rounded.FileCopy, "Copy") }
                        IconButton(onClick = { c.ops.cut(vm.selected()); vm.clear() }) { Icon(Icons.Rounded.ContentCut, "Cut") }
                        IconButton(onClick = { val s = vm.selected(); scope.launch { shareItems(context, c, s) } }) {
                            Icon(Icons.Rounded.Share, "Share")
                        }
                        IconButton(onClick = { actions.delete = vm.selected(); vm.clear() }) { Icon(Icons.Rounded.Delete, "Delete") }
                        SelectionMenu(
                            selected = vm::selected, actions = actions, groupName = view.title, destination = null,
                            downloads = remember { Category.Downloads.folder() }, onSelectAll = vm::selectAll, onClear = vm::clear,
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                )
            } else {
                TopAppBar(
                    navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                    title = {
                        Column {
                            Text(view.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            // An empty line while loading keeps the title where it'll stay.
                            Text(
                                if (state.loading) "" else "${Format.items(state.items.size)} · ${Format.size(state.items.sumOf { it.size })}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = { nav.search(view.search) }) { Icon(Icons.Rounded.Search, "Search") }
                        if (view.folders.isNotEmpty()) Box {
                            IconButton(onClick = {
                                view.folders.singleOrNull()?.let(nav::browse) ?: run { folderMenu = true }
                            }) { Icon(Icons.Rounded.FolderOpen, "Open folder") }
                            DropdownMenu(expanded = folderMenu, onDismissRequest = { folderMenu = false }) {
                                view.folders.forEach { f ->
                                    DropdownMenuItem(
                                        text = { Text(f.name) },
                                        leadingIcon = { Icon(Icons.Rounded.Folder, null) },
                                        onClick = { folderMenu = false; nav.browse(f) },
                                    )
                                }
                            }
                        }
                        if (!gallery) {
                            IconButton(onClick = {
                                c.settings.setViewMode(if (settings.viewMode == ViewMode.List) ViewMode.Grid else ViewMode.List)
                            }) {
                                Icon(if (grid) Icons.AutoMirrored.Rounded.ViewList else Icons.Rounded.GridView, "Change view")
                            }
                        }
                    },
                )
            }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            // Shown while loading too, so the files don't move down when they come.
            if (state.loading || state.items.isNotEmpty()) {
                SortChip(
                    spec = sort,
                    onSelect = { it?.let { s -> c.folderSort.set(sortKey, s, settings.defaultSort) } },
                    custom = custom != null,
                    defaultSpec = settings.defaultSort,
                    onReset = { c.folderSort.reset(sortKey) },
                    modifier = Modifier.padding(start = 16.dp, bottom = 4.dp),
                )
            }
            Box(Modifier.fillMaxSize()) { when {
                state.loading -> FileCollectionSkeleton(grid, PaddingValues(bottom = pad.calculateBottomPadding() + 24.dp))
                state.items.isEmpty() -> EmptyState(Icons.Rounded.FolderOff, view.emptyText)
                else -> FadeInIfLate(startedLoading) { FileCollection(
                    items = items,
                    fs = { c.fileSystems[it.location] },
                    grid = grid,
                    selection = state.selection,
                    showPermissions = false,
                    contentPadding = PaddingValues(bottom = pad.calculateBottomPadding() + 24.dp),
                    onOpen = { scope.launch { openItem(context, c, it, siblings = items, nav = nav) } },
                    onToggle = vm::toggle,
                    onMore = { actions.sheet = it },
                    scrollResetKey = sort,
                    scrollLabel = remember(sort) { sortScrollLabel(sort) },
                    excluded = settings.searchExcluded.mapTo(HashSet()) { it.path },
                    // Two panes: drag photos, downloads... straight into the folder open on the other side.
                    drag = if (nav.dual) FileDragSource(
                        enabled = true,
                        items = { vm.selected().ifEmpty { listOf(it) } },
                        from = null,
                        pane = nav.pane,
                        done = vm::clear,
                    ) else null,
                ) }
            } }
        }
    }
    FileActionsHost(actions, onChanged = vm::load, shownFolder = null)
}
