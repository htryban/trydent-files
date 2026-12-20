package com.trydent.files.ui.category

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.trydent.files.ui.components.Scaffold
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.root.RootState
import com.trydent.files.core.settings.ViewMode
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.RootFileSystem
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.heldWhileSliding
import com.trydent.files.ui.browser.FadeInIfLate
import com.trydent.files.ui.browser.FileCollectionSkeleton
import com.trydent.files.ui.browser.FileActionsHost
import com.trydent.files.ui.browser.FileCollection
import com.trydent.files.ui.browser.rememberFileActionsState
import com.trydent.files.ui.components.EmptyState
import com.trydent.files.ui.components.TipIconButton
import kotlinx.coroutines.CancellationException
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import com.trydent.files.core.storage.CategorySource
import com.trydent.files.core.util.Format
import com.trydent.files.ui.browser.openItem
import com.trydent.files.ui.components.SortChip
import com.trydent.files.ui.components.sortFiles
import com.trydent.files.ui.components.sortScrollLabel
import kotlinx.coroutines.launch

/** A folder not looked up (yet, or root it can't use): just its name. */
private fun placeholder(f: FsLocation) = FileItem(location = f, isDirectory = true, size = 0, lastModified = 0)

/**
 * A custom category with several folders: the folders, each opening as it is on disk, or flattened,
 * every file in them. (One with a single folder opens straight as that folder; this screen is where
 * Home sends the rest.)
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun CustomCategoryScreen(id: String) {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    val root by c.root.state.collectAsStateWithLifecycle()
    val custom = settings.customCategories.firstOrNull { it.id == id }
    var editing by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val actions = rememberFileActionsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val orders by c.folderSort.orders.collectAsStateWithLifecycle()
    val sortKey = "custom:$id"
    val customSort = orders[sortKey]
    val sort = customSort ?: settings.defaultSort
    val flat = custom?.flat == true
    val granted = root is RootState.Granted
    val folders = custom?.folders.orEmpty()
    // Bumped by a pull to refresh, to look everything up again.
    var pulled by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    // Looked up for their dates and item counts; a root folder only once root is granted.
    val items by produceState(folders.map(::placeholder), folders, granted, pulled) {
        value = folders.map { f ->
            if (f.fsId == RootFileSystem.ID && !granted) return@map placeholder(f)
            try {
                c.fileSystems[f].stat(f.path)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                placeholder(f)
            }
        }
        if (!flat) refreshing = false
    }

    // Flattened: every file inside, listed again when files change.
    var changes by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { c.ops.changes.collect { changes++ } }
    val files by produceState<List<FileItem>?>(null, flat, folders, settings.showHidden, granted, changes, pulled) {
        value = if (!flat) null else c.categories.items(CategorySource.Folders(folders, flat = true), settings.showHidden)
        refreshing = false
    }
    val listed = remember(flat, files, items, sort) {
        if (flat) files?.let { sortFiles(it, sort, foldersFirst = false) } else sortFiles(items, sort, foldersFirst = false)
    }
    // What comes in while the screen slides in (the files, the folders' details) waits until it's in place.
    val shown = heldWhileSliding(listed)
    val startedLoading = remember { shown == null }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = { nav.back() }) },
                title = {
                    Column {
                        Text(custom?.name.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (custom != null) Text(
                            when {
                                flat -> shown?.let { "${Format.items(it.size)} · ${Format.size(it.sumOf { f -> f.size })}" } ?: ""
                                folders.size == 1 -> "1 folder"
                                else -> "${folders.size} folders"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    if (custom != null) {
                        TipIconButton(if (settings.viewMode == ViewMode.List) Icons.Rounded.GridView else Icons.AutoMirrored.Rounded.ViewList, "Change view", onClick = {
                            c.settings.setViewMode(if (settings.viewMode == ViewMode.List) ViewMode.Grid else ViewMode.List)
                        })
                        Box {
                            TipIconButton(Icons.Rounded.MoreVert, "More", onClick = { menu = true })
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Edit category") },
                                    leadingIcon = { Icon(Icons.Rounded.Bookmark, null) },
                                    onClick = { menu = false; editing = true },
                                )
                            }
                        }
                    }
                },
            )
        },
    ) { pad ->
        if (custom == null) {
            // Deleted (from Home, or the other pane).
            EmptyState(Icons.Rounded.FolderOff, "This category was deleted", modifier = Modifier.padding(pad))
            return@Scaffold
        }
        Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            Row(Modifier.padding(start = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                SortChip(
                    spec = sort,
                    onSelect = { it?.let { s -> c.folderSort.set(sortKey, s, settings.defaultSort) } },
                    custom = customSort != null,
                    defaultSpec = settings.defaultSort,
                    onReset = { c.folderSort.reset(sortKey) },
                )
                Spacer(Modifier.width(8.dp))
                FlattenChip(custom)
            }
            val list = shown
            PullToRefreshBox(
                isRefreshing = refreshing,
                onRefresh = { refreshing = true; pulled++ },
                modifier = Modifier.fillMaxSize(),
            ) { when {
                list == null -> FileCollectionSkeleton(settings.viewMode == ViewMode.Grid, PaddingValues(bottom = pad.calculateBottomPadding() + 24.dp))
                list.isEmpty() -> EmptyState(Icons.Rounded.FolderOff, "Nothing in these folders yet", modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()))
                else -> FadeInIfLate(startedLoading) { FileCollection(
                    items = list,
                    fs = { c.fileSystems.find(it.location.fsId) },
                    grid = settings.viewMode == ViewMode.Grid,
                    selection = emptySet(),
                    showPermissions = false,
                    contentPadding = PaddingValues(bottom = pad.calculateBottomPadding() + 24.dp),
                    onOpen = { item ->
                        if (item.isDirectory) nav.browse(item.location)
                        else scope.launch { openItem(context, c, item, siblings = list, nav = nav) }
                    },
                    onToggle = {},
                    onMore = { actions.sheet = it },
                    scrollResetKey = sort to flat,
                    scrollLabel = remember(sort) { sortScrollLabel(sort) },
                    sortBy = sort.by,
                ) }
            } }
        }
    }
    FileActionsHost(actions, onChanged = {}, shownFolder = null)
    if (editing && custom != null) CustomCategorySheet(custom, onDismiss = { editing = false }, onDeleted = { nav.back() })
}
