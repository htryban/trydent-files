package com.trydent.files.ui.browser

import com.trydent.files.core.cloud.oauth.CloudKind
import com.trydent.files.core.cloud.oauth.CloudSignInNeeded
import com.trydent.files.ui.network.rememberCloudSignIn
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
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.NoteAdd
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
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
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.trydent.files.ui.components.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import com.trydent.files.ui.LocalCornerFab
import com.trydent.files.ui.LocalFabElsewhere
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
import com.trydent.files.core.cloud.drive.DriveFileSystem
import com.trydent.files.core.cloud.drive.DriveSignInNeeded
import com.trydent.files.core.net.NetFileSystem
import com.trydent.files.core.net.NetType
import com.trydent.files.core.net.NetProblem
import com.trydent.files.ui.category.FlattenChip
import com.trydent.files.ui.category.FolderCategorySheets
import com.trydent.files.ui.category.rememberFolderCategory
import com.trydent.files.ui.network.ConnectionSheet
import com.trydent.files.core.ops.ClipState
import com.trydent.files.core.root.RootState
import com.trydent.files.core.settings.SortSpec
import com.trydent.files.core.settings.ViewMode
import com.trydent.files.core.util.Format
import com.trydent.files.core.storage.CategoryFolders
import com.trydent.files.core.storage.CategorySource
import com.trydent.files.core.storage.CustomCategory
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import com.trydent.files.core.vfs.RootFileSystem
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.PaneSide
import com.trydent.files.ui.Route
import com.trydent.files.core.text.TextFiles
import com.trydent.files.ui.heldWhileSliding
import com.trydent.files.ui.network.rememberDriveSignIn
import com.trydent.files.ui.components.EmptyState
import com.trydent.files.ui.components.TipIconButton
import com.trydent.files.core.search.SearchExclusions
import com.trydent.files.ui.components.Pill
import com.trydent.files.ui.components.SortChip
import com.trydent.files.ui.components.DayPickerDialog
import com.trydent.files.ui.components.dateOf
import com.trydent.files.ui.components.dayOf
import androidx.compose.material.icons.rounded.CalendarMonth
import com.trydent.files.ui.components.sortFiles
import com.trydent.files.ui.components.sortScrollLabel
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Job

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
    /** The cloud account to sign in to again before this folder can load. */
    val signIn: String? = null,
    /** A flat custom category: every file inside, not the folder's own items. */
    val flat: Boolean = false,
)

private data class Listing(
    val raw: List<FileItem>?, val error: String?, val loading: Pair<Boolean, Boolean>, val selection: Set<String>, val signIn: String?,
)

class BrowserViewModel(private val c: AppContainer, val location: FsLocation) : ViewModel() {
    private val raw = MutableStateFlow<List<FileItem>?>(null)
    private val error = MutableStateFlow<String?>(null)
    private val loading = MutableStateFlow(true to false) // (initial load, pull refresh)
    private val selection = MutableStateFlow<Set<String>>(emptySet())
    private val signIn = MutableStateFlow<String?>(null)
    val fs get() = c.fileSystems[location]
    val tailscale = TailscaleOffer(c, viewModelScope) { load() }

    private val sortKey = location.toString()
    private val primary = c.storage.primaryPath

    /** This folder is a custom category set to flatten: it lists every file inside, however deep. */
    private val flat = MutableStateFlow(flatIn(c.settings.settings.value.customCategories))
    private fun flatIn(custom: List<CustomCategory>) = CategoryFolders.single(custom, location, primary)?.flat == true

    val state: StateFlow<BrowserState> = combine(
        combine(raw, error, loading, selection, signIn, ::Listing),
        c.settings.settings,
        c.folderSort.orders,
        flat,
    ) { l, s, orders, f ->
        val all = l.raw.orEmpty()
        val visible = if (s.showHidden) all else all.filterNot { it.isHidden }
        val custom = orders[sortKey]
        val spec = custom ?: s.defaultSort
        BrowserState(
            loading = l.loading.first, refreshing = l.loading.second, items = sortFiles(visible, spec, s.foldersFirst),
            error = l.error, selection = l.selection, hiddenCount = all.size - visible.size,
            sort = spec, customSort = custom != null, signIn = l.signIn, flat = f,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BrowserState())

    fun setSort(spec: SortSpec) = c.folderSort.set(sortKey, spec, c.settings.settings.value.defaultSort)
    fun resetSort() = c.folderSort.reset(sortKey)

    init {
        load()
        viewModelScope.launch {
            val inside = location.path.trimEnd('/') + "/"
            c.ops.changes.filter { it == location || flat.value && it.fsId == location.fsId && it.path.startsWith(inside) }
                .collect { load(quiet = true) }
        }
        // Flatten turned on or off (or hidden files shown, which a flat list walks for).
        viewModelScope.launch {
            c.settings.settings.map { flatIn(it.customCategories) to it.showHidden }.distinctUntilChanged().drop(1).collect { (f, _) ->
                val switched = f != flat.value
                flat.value = f
                if (switched) {
                    raw.value = null
                    selection.value = emptySet()
                }
                if (switched || f) load()
            }
        }
    }

    fun load(quiet: Boolean = false, pull: Boolean = false): Job =
        viewModelScope.launch {
            if (pull) loading.value = loading.value.first to true
            else if (!quiet && raw.value == null) loading.value = true to false
            try {
                // Flat, as root only once it's granted: listing the folder asks for it, and says why it can't.
                raw.value = if (flat.value && (location.fsId != RootFileSystem.ID || c.root.isGranted)) {
                    c.categories.items(CategorySource.Folders(listOf(location), flat = true), c.settings.settings.value.showHidden)
                } else fs.list(location.path)
                error.value = null
                signIn.value = null
                tailscale.onLoaded()
            } catch (e: NetProblem) {
                tailscale.onError(e)
                error.value = e.message
                signIn.value = "net:${e.connId}"
            } catch (e: CloudSignInNeeded) {
                error.value = e.message
                signIn.value = "cloud:${e.kind.key}"
            } catch (e: DriveSignInNeeded) {
                error.value = e.message
                signIn.value = e.email
            } catch (e: Exception) {
                error.value = e.message ?: e.javaClass.simpleName
                signIn.value = null
            } finally {
                loading.value = false to false
            }
        }

    fun toggle(item: FileItem) = selection.value.let {
        selection.value = if (item.path in it) it - item.path else it + item.path
    }
    fun selectAll() { selection.value = state.value.items.map { it.path }.toSet() }
    /** Selects [items], or deselects them when they all are selected already. */
    fun toggleAll(items: List<FileItem>) = selection.value.let { sel ->
        val paths = items.map { it.path }
        selection.value = if (paths.all { it in sel }) sel - paths.toSet() else sel + paths
    }
    fun select(items: List<FileItem>) { selection.value += items.map { it.path } }
    fun clearSelection() { selection.value = emptySet() }
    fun selected(): List<FileItem> = state.value.items.filter { it.path in selection.value }

    /** A file or folder named [name] is in this folder (shown or hidden; a flat list only counts the folder's own items). */
    fun hasChild(name: String) = raw.value.orEmpty().any { it.name == name && it.location.parent == location }

    /** Makes the file or folder, then calls [onCreated] once it shows in the listing (or after a second, if it's hidden). */
    fun create(name: String, folder: Boolean, onCreated: (FsLocation) -> Unit = {}) {
        viewModelScope.launch {
            try {
                val created = location.child(name)
                if (folder) fs.mkdir(created.path) else fs.createFile(created.path)
                load(quiet = true).join()
                withTimeoutOrNull(1_000) { state.first { s -> s.items.any { it.path == created.path } } }
                onCreated(created)
            } catch (e: Exception) {
                c.ops.message(e.message ?: "Couldn't create “$name”")
            }
        }
    }

}

/** "Internal storage" for the primary volume root, "Root" for /, "Google Drive" for a Drive's top, else the folder name. */
fun FsLocation.displayName(primaryPath: String): String = when {
    fsId == LocalFileSystem.ID && path == primaryPath -> "Internal storage"
    path == "/" -> when {
        fsId == RootFileSystem.ID -> "Root"
        DriveFileSystem.isDrive(fsId) -> "Google Drive"
        CloudKind.entries.any { fsId.startsWith(it.key + "-") } -> CloudKind.entries.first { fsId.startsWith(it.key + "-") }.label
        else -> "/"
    }
    else -> name
}

/** Crumbs worth showing: local paths start at their volume, others at /. */
internal fun crumbs(location: FsLocation, primaryPath: String): List<FsLocation> {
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
    val multiWindow = rememberMultiWindow()
    val scope = rememberCoroutineScope()
    val vm = viewModel(key = location.toString()) { BrowserViewModel(c, location) }
    val live by vm.state.collectAsStateWithLifecycle()
    // A listing that comes in while the screen slides in waits until it's in place.
    val state = heldWhileSliding(live)
    val startedLoading = remember { state.loading }
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    val clip by c.ops.clipboard.collectAsStateWithLifecycle()
    val root by c.root.state.collectAsStateWithLifecycle()
    LaunchedEffect(root is RootState.Granted) {
        if (root is RootState.Granted && location.fsId == RootFileSystem.ID && state.error != null) vm.load()
    }
    val actions = rememberFileActionsState()
    val signInToDrive = rememberDriveSignIn { vm.load() }
    val signInToCloud = rememberCloudSignIn { _, _ -> vm.load() }
    var editingConnection by remember { mutableStateOf<String?>(null) }
    val tsStep by vm.tailscale.step.collectAsStateWithLifecycle()
    if (tsStep == TailscaleOffer.Step.Ask) TailscaleAskDialog(vm.tailscale)
    var newDialog by remember { mutableStateOf<Boolean?>(null) } // true = folder, false = file
    var newForClip by remember { mutableStateOf(false) } // the folder is for what's on the clipboard: open it
    var addOpen by remember { mutableStateOf(false) }
    var clipOpen by remember { mutableStateOf(false) }
    // Arrived in a folder just made from the clipboard card: put the card back up.
    val clipCardAt = ClipCardAt.location
    LaunchedEffect(clipCardAt, location) {
        if (clipCardAt == location) { ClipCardAt.location = null; if (clip != null) clipOpen = true }
    }
    var menu by remember { mutableStateOf(false) }
    var pickingDay by remember { mutableStateOf(false) }
    var scrollDay by remember { mutableStateOf<java.time.LocalDate?>(null) }
    val dateOf = remember(state.sort) { state.sort.dateOf() }
    val selecting = state.selection.isNotEmpty()
    val isRootFs = location.fsId == RootFileSystem.ID
    val category = rememberFolderCategory(location)
    val title = (if (location.path == "/") (c.fileSystems.find(location.fsId) as? NetFileSystem)?.label else null)
        ?: location.displayName(c.storage.primaryPath)
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()

    BackHandler(enabled = selecting) { vm.clearSelection() }
    BackHandler(enabled = addOpen || clipOpen) { addOpen = false; clipOpen = false }
    val drop = rememberPaneDropState(location, nav.pane, enabled = nav.dual)
    // On a rail, the window's corner draws the button (see CornerFabHost); else the Scaffold does.
    val corner = LocalCornerFab.current
    val fabElsewhere = LocalFabElsewhere.current
    val shareList = location.path == "/" && (c.fileSystems.find(location.fsId) as? NetFileSystem)?.connection?.let { it.type == NetType.Smb && it.share == null } == true
    val fab: @Composable () -> Unit = {
        BrowserFab(
            visible = !selecting && !drop.active && !shareList,
            location = location, folderName = title, clip = clip,
            addOpen = addOpen, onAddOpen = { addOpen = it },
            clipOpen = clipOpen, onClipOpen = { clipOpen = it },
            onNewFolder = { newDialog = true }, onNewFile = { newDialog = false },
            onNewFolderForClip = { newForClip = true; newDialog = true },
        )
    }
    val latestFab = rememberUpdatedState(fab)
    if (corner != null) DisposableEffect(corner) {
        corner.register(vm) { latestFab.value() }
        // Handing the corner to the other pane closes this one's menus, so they aren't open when it comes back.
        onDispose { corner.unregister(vm); addOpen = false; clipOpen = false }
    }
    val exclusions = settings.searchExcluded
    // The exclusion that keeps this folder out of search (it, or a folder above it).
    val covering = remember(exclusions, location) { SearchExclusions.coveringOf(exclusions, location) }
    // Items in this folder that are excluded themselves, to mark them.
    val excludedHere = remember(exclusions, location) {
        val here = SearchExclusions.clean(location.path)
        exclusions.filter { SearchExclusions.sameFiles(it.fsId, location.fsId) && it.path.substringBeforeLast('/').ifEmpty { "/" } == here }
            .mapTo(HashSet()) { it.path }
    }

    editingConnection?.let { id ->
        c.network.find(id)?.let { conn ->
            ConnectionSheet(initial = conn, onDismiss = { editingConnection = null }, onSaved = { editingConnection = null; vm.load() })
        }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            if (selecting) {
                TopAppBar(
                    navigationIcon = {
                        TipIconButton(Icons.Rounded.Close, "Clear selection", onClick = vm::clearSelection)
                    },
                    title = { Text("${state.selection.size} selected") },
                    actions = {
                        TipIconButton(Icons.Rounded.FileCopy, "Copy", onClick = { c.ops.copy(vm.selected()); vm.clearSelection() })
                        TipIconButton(Icons.Rounded.ContentCut, "Cut", onClick = { c.ops.cut(vm.selected()); vm.clearSelection() })
                        TipIconButton(Icons.Rounded.Share, "Share", onClick = {
                            val items = vm.selected(); scope.launch { shareItems(context, c, items) }
                        })
                        TipIconButton(Icons.Rounded.Delete, "Delete", onClick = { actions.delete = vm.selected(); vm.clearSelection() })
                        SelectionMenu(
                            selected = vm::selected, actions = actions, groupName = title, destination = location,
                            downloads = null, shownFolder = location.takeUnless { state.flat }, onSelectAll = vm::selectAll, onClear = vm::clearSelection,
                        )
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                )
            } else {
                TopAppBar(
                    scrollBehavior = scroll,
                    navigationIcon = {
                        TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = { nav.back() })
                    },
                    title = {
                        Column {
                            Text(title, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                            Text(
                                buildString {
                                    append(c.fileSystems.find(location.fsId)?.label ?: "Not connected")
                                    if (!state.loading && state.error == null) append(" · ").append(Format.items(state.items.size))
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    actions = {
                        TipIconButton(Icons.Rounded.Search, "Search in this folder", onClick = { nav.search() })
                        TipIconButton(if (settings.viewMode == ViewMode.List) Icons.Rounded.GridView else Icons.AutoMirrored.Rounded.ViewList, "Change view", onClick = {
                            c.settings.setViewMode(if (settings.viewMode == ViewMode.List) ViewMode.Grid else ViewMode.List)
                        })
                        Box {
                            TipIconButton(Icons.Rounded.MoreVert, "More", onClick = { menu = true })
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text(if (settings.showHidden) "Hide hidden files" else "Show hidden files") },
                                    leadingIcon = {
                                        Icon(if (settings.showHidden) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, null)
                                    },
                                    onClick = { c.settings.setShowHidden(!settings.showHidden); menu = false },
                                )
                                if (category.existing != null) DropdownMenuItem(
                                    text = { Text("Edit category") },
                                    leadingIcon = { Icon(Icons.Rounded.Bookmark, null) },
                                    onClick = { menu = false; category.edit() },
                                ) else if (category.canAdd) DropdownMenuItem(
                                    text = { Text("Add as category") },
                                    leadingIcon = { Icon(Icons.Rounded.BookmarkAdd, null) },
                                    onClick = { menu = false; category.add() },
                                )
                                if (covering == null || SearchExclusions.same(covering, location)) {
                                    DropdownMenuItem(
                                        text = { Text(if (covering == null) "Exclude from search" else "Include in search") },
                                        leadingIcon = { Icon(if (covering == null) Icons.Rounded.SearchOff else Icons.Rounded.Search, null) },
                                        onClick = {
                                            menu = false
                                            if (covering == null) {
                                                c.settings.excludeFromSearch(listOf(location))
                                                c.ops.message(excludedMessage(title, location, inside = true))
                                            } else {
                                                c.settings.includeInSearch(covering)
                                                c.ops.message(includedMessage(title, location))
                                            }
                                        },
                                    )
                                }
                                val isStart = settings.startFolder == location
                                DropdownMenuItem(
                                    text = { Text(if (isStart) "Don't open here at start" else "Open here at start") },
                                    leadingIcon = { Icon(Icons.Rounded.Home, null) },
                                    onClick = {
                                        menu = false
                                        if (isStart) {
                                            c.settings.setStartFolder(null)
                                            c.ops.message("Trydent Files opens on Home again")
                                        } else {
                                            c.settings.setStartFolder(location)
                                            c.ops.message("Trydent Files opens in $title from now on")
                                        }
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Copy path") },
                                    leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) },
                                    onClick = {
                                        menu = false
                                        copyText(context, "path", pathText(c.fileSystems.find(location.fsId), location))
                                        c.ops.done("Copied path")
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Refresh") },
                                    leadingIcon = { Icon(Icons.Rounded.Refresh, null) },
                                    onClick = { vm.load(pull = true); menu = false },
                                )
                                if (location.fsId == LocalFileSystem.ID && root is RootState.Granted) {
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
        floatingActionButton = { if (corner == null && !fabElsewhere) fab() },
        bottomBar = {
            val other = nav.otherLocation
            when {
                selecting && other != null && other != location -> TransferBar(
                    destination = other.displayName(c.storage.primaryPath),
                    side = nav.otherSide,
                    onCopy = { c.ops.transfer(vm.selected(), other, move = false); vm.clearSelection() },
                    onMove = { c.ops.transfer(vm.selected(), other, move = true); vm.clearSelection() },
                )
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            Breadcrumbs(location, c.storage.primaryPath, isRootFs) { nav.browse(it) }
            // Shown while loading too, so the files don't move down when they come.
            if (state.error == null) {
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
                    category.single?.let {
                        Spacer(Modifier.width(8.dp))
                        FlattenChip(it)
                    }
                    if (dateOf != null && !state.loading) TipIconButton(Icons.Rounded.CalendarMonth, "Pick a day", onClick = { pickingDay = true })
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
                state.loading -> FileCollectionSkeleton(settings.viewMode == ViewMode.Grid, bottom)
                state.error != null && (tsStep == TailscaleOffer.Step.Connecting || tsStep == TailscaleOffer.Step.Failed) ->
                    TailscaleProgress(vm.tailscale, failed = tsStep == TailscaleOffer.Step.Failed)
                state.error != null -> ErrorState(
                    message = state.error!!,
                    canUseRoot = location.fsId == LocalFileSystem.ID && root is RootState.Granted,
                    needsRoot = isRootFs && root !is RootState.Granted,
                    onRoot = { nav.browse(FsLocation(RootFileSystem.ID, location.path)) },
                    onGrant = { c.rootAccess.grant() },
                    onRetry = { vm.load() },
                    signIn = state.signIn?.takeIf { !it.startsWith("net:") }?.let { who ->
                        if (who.startsWith("cloud:")) { { CloudKind.of(who.removePrefix("cloud:"))?.let(signInToCloud.start) } } else { { signInToDrive(who) } }
                    },
                    editConnection = state.signIn?.takeIf { it.startsWith("net:") }?.let { id -> { editingConnection = id.removePrefix("net:") } },
                    tailscale = if (tsStep == TailscaleOffer.Step.Offer || tsStep == TailscaleOffer.Step.Ask) vm.tailscale::connect else null,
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
                            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        )
                    } else FadeInIfLate(startedLoading) {
                        FileCollection(
                            items = state.items,
                            fs = { c.fileSystems.find(location.fsId) },
                            grid = settings.viewMode == ViewMode.Grid,
                            selection = state.selection,
                            showPermissions = isRootFs,
                            contentPadding = bottom,
                            onOpen = { item ->
                                if (item.isDirectory) nav.browse(item.location)
                                else scope.launch { openItem(context, c, item, siblings = state.items, nav = nav) }
                            },
                            onToggle = vm::toggle,
                            onMore = { actions.sheet = it },
                            scrollResetKey = Triple(state.sort, settings.foldersFirst, state.flat),
                            reveal = nav.revealIn(location),
                            revealAlso = nav.revealAlsoIn(location),
                            onRevealed = nav::clearReveal,
                            scrollLabel = remember(state.sort) { sortScrollLabel(state.sort) },
                            dateOf = dateOf,
                            sortBy = state.sort.by,
                            onToggleDay = vm::toggleAll,
                            scrollToDay = scrollDay,
                            onScrolledToDay = { scrollDay = null },
                            excluded = excludedHere,
                            drag = if (nav.dual || multiWindow) FileDragSource(
                                enabled = true,
                                items = { vm.selected().ifEmpty { listOf(it) } },
                                from = location,
                                pane = nav.pane,
                                done = vm::clearSelection,
                                external = { com.trydent.files.core.util.FileOpener.dragClip(context, c.fileSystems, it) },
                            ) else null,
                        )
                    }
                } }
            }
        }
        FabScrim(visible = addOpen || clipOpen) { addOpen = false; clipOpen = false }
        }
    }

    // A reveal for a folder that turned out empty or unreadable has nothing to scroll to.
    if (nav.revealIn(location) != null && !state.loading && (state.error != null || state.items.isEmpty())) {
        LaunchedEffect(Unit) { nav.clearReveal() }
    }
    if (pickingDay && dateOf != null) DayPickerDialog(
        days = remember(state.items, dateOf) { state.items.mapTo(HashSet()) { dayOf(dateOf(it)) } },
        onDismiss = { pickingDay = false },
        onPick = { day ->
            pickingDay = false
            vm.select(state.items.filter { dayOf(dateOf(it)) == day })
            scrollDay = day
        },
    )
    FileActionsHost(actions, onChanged = { vm.load(quiet = true) }, shownFolder = location.takeUnless { state.flat })
    FolderCategorySheets(category)

    newDialog?.let { folder ->
        // Hidden files count too: they're there even when not shown.
        val taken = { name: String -> vm.hasChild(name) }
        if (folder) NameDialog(
            title = "New folder",
            initial = "New folder",
            confirm = "Create",
            taken = taken,
            onDismiss = { newDialog = null; newForClip = false },
        ) { name ->
            newDialog = null
            if (newForClip) {
                newForClip = false
                vm.create(name, true) { ClipCardAt.location = it; nav.browse(it) }
            } else vm.create(name, true, nav::reveal)
        }
        else NewFileDialog(taken = taken, onDismiss = { newDialog = null }) { name ->
            newDialog = null
            val item = FileItem(location.child(name), isDirectory = false, size = 0, lastModified = 0)
            // A text file opens to be written; anything else is pointed out where it landed.
            vm.create(name, false) { if (settings.textEditor && TextFiles.isText(item)) nav.push(Route.TextEditor(it)) else nav.reveal(it) }
        }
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
private fun TransferBar(destination: String, side: PaneSide, onCopy: () -> Unit, onMove: () -> Unit) {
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
                when (side) {
                    PaneSide.Right -> Icons.AutoMirrored.Rounded.ArrowForward
                    PaneSide.Left -> Icons.AutoMirrored.Rounded.ArrowBack
                    PaneSide.Below -> Icons.Rounded.ArrowDownward
                    PaneSide.Above -> Icons.Rounded.ArrowUpward
                    PaneSide.OtherScreen -> Icons.AutoMirrored.Rounded.OpenInNew
                },
                null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (side == PaneSide.OtherScreen) "To the other screen" else "To the other pane",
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
private fun ErrorState(
    message: String,
    canUseRoot: Boolean,
    needsRoot: Boolean,
    onRoot: () -> Unit,
    onGrant: () -> Unit,
    onRetry: () -> Unit,
    signIn: (() -> Unit)? = null,
    editConnection: (() -> Unit)? = null,
    tailscale: (() -> Unit)? = null,
) {
    EmptyState(
        icon = Icons.Rounded.Lock,
        title = when {
            needsRoot -> "Root access needed"
            signIn != null -> "Sign in needed"
            editConnection != null -> "Can't connect"
            else -> "Can't open this folder"
        },
        message = message,
        tone = Accent.Red.tone(),
    ) {
        // Wraps: three buttons don't fit side by side on the outer screen.
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            TextButton(onClick = onRetry) { Text("Retry") }
            if (tailscale != null) FilledTonalButton(onClick = tailscale) { Text("Connect to Tailscale") }
            when {
                signIn != null -> Button(onClick = signIn) { Text("Sign in") }
                editConnection != null -> Button(onClick = editConnection) { Text("Edit connection") }
                needsRoot -> Button(onClick = onGrant) { Text("Grant root") }
                canUseRoot -> FilledTonalButton(onClick = onRoot) { Text("Open as root") }
            }
        }
    }
}
