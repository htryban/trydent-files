package com.trydent.files.ui.search

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.trydent.files.AppContainer
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.root.RootState
import com.trydent.files.core.search.HitSource
import com.trydent.files.core.search.IndexStatus
import com.trydent.files.core.search.PathLookup
import com.trydent.files.core.search.PathSearch
import com.trydent.files.core.search.SearchEngine
import com.trydent.files.core.search.SearchText
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.search.SearchHit
import com.trydent.files.core.search.SearchOrigin
import com.trydent.files.core.search.SearchQuery
import com.trydent.files.core.search.SearchRequest
import com.trydent.files.core.search.SearchExclusions
import com.trydent.files.core.search.SearchResult
import com.trydent.files.core.search.SearchScope
import com.trydent.files.core.search.TypeFilter
import com.trydent.files.core.settings.SortSpec
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import com.trydent.files.core.vfs.RootFileSystem
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.browser.FileActionsHost
import com.trydent.files.ui.browser.FileThumb
import com.trydent.files.ui.browser.displayName
import com.trydent.files.ui.browser.openItem
import com.trydent.files.ui.browser.rememberFileActionsState
import com.trydent.files.ui.components.EmptyState
import com.trydent.files.ui.components.IconTile
import com.trydent.files.ui.components.SortChip
import com.trydent.files.ui.components.primaryTone
import com.trydent.files.ui.components.FastScrollbar
import com.trydent.files.ui.components.rememberFastScrollTarget
import com.trydent.files.ui.components.sortFiles
import com.trydent.files.ui.components.sortScrollLabel
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SearchUi(
    val query: String = "",
    val scope: SearchScope = SearchScope.Device,
    val type: TypeFilter? = null,
    /** null: by relevance. */
    val sort: SortSpec? = null,
    val result: SearchResult = SearchResult(),
    /** Typed but not searched yet (debounce) or still searching. */
    val busy: Boolean = false,
    /** Excluded locations this search leaves out. */
    val excluded: List<FsLocation> = emptyList(),
    /** What a typed path resolved to; null while the query isn't a path. */
    val path: PathLookup? = null,
)

@OptIn(FlowPreview::class)
class SearchViewModel(private val c: AppContainer, val origin: SearchOrigin) : ViewModel() {
    val query = MutableStateFlow("")
    private val scope = MutableStateFlow(origin.scope ?: if (origin.folder != null) SearchScope.Folder else SearchScope.Device)
    private val type = MutableStateFlow(origin.type)
    private val sort = MutableStateFlow<SortSpec?>(null)
    private val result = MutableStateFlow(SearchResult())
    private val pending = MutableStateFlow(false)
    private val pathLookup = MutableStateFlow<PathLookup?>(null)
    private val pathSearch = PathSearch(c.fileSystems, { c.network.connections.value }, c.storage.primaryPath, { c.root.isGranted })

    private val exclusions = c.settings.settings.map { it.searchExcluded }.distinctUntilChanged()

    val state: StateFlow<SearchUi> = combine(
        combine(query, scope, type, sort, ::Quad),
        result, pending, exclusions, pathLookup,
    ) { (q, sc, t, so), r, p, ex, pl ->
        val sorted = if (so == null) r else r.copy(hits = sortHits(r.hits, so))
        val excluded = SearchExclusions.relevant(SearchExclusions.applying(ex, sc, origin.folder), sc, origin.folder)
        SearchUi(q, sc, t, so, sorted, busy = p || r.running, excluded = excluded,
            path = pl.takeIf { PathSearch.isPath(q) })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SearchUi(scope = scope.value, type = type.value))

    private data class Quad(val q: String, val scope: SearchScope, val type: TypeFilter?, val sort: SortSpec?)

    init {
        // A quick freshen of the index (only changed folders are re-read); results re-run when it lands.
        c.index.refreshSoon(maxAgeMs = 60_000)
        viewModelScope.launch {
            combine(
                query.debounce { if (it.isBlank()) 0 else 140 },
                scope, type,
                c.settings.settings.map { it.showHidden to it.searchExcluded }.distinctUntilChanged(),
                c.index.version,
            ) { q, sc, t, (hidden, ex), _ ->
                SearchRequest(SearchQuery.parse(q), sc, origin.folder, t, hidden, SearchExclusions.applying(ex, sc, origin.folder))
            }.collectLatest { req ->
                if (req.query.isEmpty) { result.value = SearchResult(); pathLookup.value = null; pending.value = false; return@collectLatest }
                // A typed path is looked up as it is, whatever the scope.
                if (PathSearch.isPath(req.query.raw)) {
                    result.value = SearchResult()
                    pathLookup.value = pathSearch.lookup(req.query.raw)
                    pending.value = false
                    return@collectLatest
                }
                pathLookup.value = null
                c.search.search(req).collect { result.value = it; pending.value = false }
            }
        }
    }

    fun setQuery(q: String) {
        if (q.trim() != query.value.trim()) pending.value = q.isNotBlank()
        query.value = q
    }
    fun setScope(s: SearchScope) { if (s != scope.value) { pending.value = query.value.isNotBlank(); scope.value = s } }
    fun setType(t: TypeFilter?) { pending.value = query.value.isNotBlank(); type.value = t }
    fun setSort(s: SortSpec?) { sort.value = s }

    private fun sortHits(hits: List<SearchHit>, spec: SortSpec): List<SearchHit> {
        val order = sortFiles(hits.map { it.item }, spec, foldersFirst = false).withIndex().associate { it.value.path to it.index }
        return hits.sortedBy { order[it.item.path] ?: 0 }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun SearchScreen(origin: SearchOrigin) {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vm = viewModel(key = "search:$origin") { SearchViewModel(c, origin) }
    val ui by vm.state.collectAsStateWithLifecycle()
    val typed by vm.query.collectAsStateWithLifecycle()
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    val indexStatus by c.index.status.collectAsStateWithLifecycle()
    val root by c.root.state.collectAsStateWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    var autoFocused by rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    val actions = rememberFileActionsState()
    val primary = c.storage.primaryPath
    // Settings › Search: exclusions and which locations are indexed.
    fun openSearchSettings() { keyboard?.hide(); nav.openSettings("search") }

    LaunchedEffect(Unit) {
        if (!autoFocused) { autoFocused = true; focus.requestFocus() }
    }

    fun commit() { c.settings.addRecentSearch(typed); keyboard?.hide() }
    val pathMode = PathSearch.isPath(typed)
    // The field owns its text and selection. The view model's copy arrives a frame or more later, so syncing back from
    // it would drop fast typing; text set on purpose (a completion, a recent search, clear) goes through setText.
    var field by remember { mutableStateOf(TextFieldValue(vm.query.value, TextRange(vm.query.value.length))) }
    fun setText(q: String) {
        field = TextFieldValue(q, TextRange(q.length))
        vm.setQuery(q)
    }

    Scaffold(
        topBar = {
            Column(Modifier.statusBarsPadding().padding(start = 8.dp, end = 12.dp, top = 8.dp)) {
                TextField(
                    value = field,
                    onValueChange = { field = it; vm.setQuery(it.text) },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    placeholder = {
                        Text(
                            when (ui.scope) {
                                SearchScope.Folder -> "Search in ${origin.folder?.displayName(primary) ?: "folder"}"
                                SearchScope.Device -> "Search all files"
                                SearchScope.Everywhere -> "Search everywhere"
                            },
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = {
                        IconButton(onClick = { keyboard?.hide(); nav.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                    },
                    trailingIcon = {
                        if (field.text.isNotEmpty()) IconButton(onClick = { setText(""); focus.requestFocus() }) {
                            Icon(Icons.Rounded.Close, "Clear")
                        }
                    },
                    singleLine = true,
                    shape = CircleShape,
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        // Uri keeps the keyboard from "fixing" file names and paths (a space after the dot).
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri,
                        imeAction = ImeAction.Search,
                    ),
                    keyboardActions = KeyboardActions(onSearch = { commit() }),
                )
                // A path is looked up as it is: scope and type don't apply to it.
                if (!pathMode) {
                    ScopeChips(
                        origin = origin,
                        scope = ui.scope,
                        folderName = origin.folder?.displayName(primary),
                        onScope = vm::setScope,
                    )
                    TypeChips(ui.type, vm::setType)
                }
            }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding()).imePadding()) {
            val q = typed.isNotBlank()
            if (q && !pathMode) StatusRow(ui, origin, primary, onSort = vm::setSort)
            Box(Modifier.fillMaxWidth().height(4.dp)) {
                if (ui.busy && q) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            }
            val showPrompt = !settings.searchIndex && !settings.searchIndexPrompted &&
                (ui.scope != SearchScope.Folder || !q) && !pathMode
            val building = indexStatus as? IndexStatus.Building
            val listState = rememberLazyListState()
            // The fast scroller's bubble: what the results are sorted on (Relevance has no order to name).
            val hitsByKey = remember(ui.result.hits) {
                ui.result.hits.associateBy { (if (it.similar) "s:" else "h:") + it.item.location }
            }
            val sortLabel = remember(ui.sort) { ui.sort?.let(::sortScrollLabel) }
            val bottomPad = pad.calculateBottomPadding() + 24.dp
            Box(Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(bottom = bottomPad),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (showPrompt) item(key = "prompt") {
                        if (!q) IndexPrompt(
                            onBuild = { c.settings.setSearchIndex(true) },
                            onDismiss = { c.settings.dismissIndexPrompt() },
                        ) else IndexBanner(onBuild = { c.settings.setSearchIndex(true) })
                    }
                    if (building != null && building.first) item(key = "building") { IndexBuilding(building) }
                    if (!q) {
                        item(key = "idle") {
                            IdleContent(
                                recents = settings.recentSearches,
                                onRecent = { setText(it); keyboard?.hide() },
                                onRemove = c.settings::removeRecentSearch,
                                onClear = c.settings::clearRecentSearches,
                            )
                        }
                    } else if (pathMode) {
                        pathItems(
                            lookup = ui.path, busy = ui.busy, primary = primary,
                            onGo = { item ->
                                commit()
                                if (item.isDirectory) nav.browse(item.location)
                                else scope.launch { openItem(context, c, item, nav = nav) }
                            },
                            onReveal = { item -> commit(); nav.reveal(item.location) },
                            onComplete = { item -> setText(ui.path!!.prefix + item.name + "/") },
                            onOpenFile = { item, siblings ->
                                commit()
                                scope.launch { openItem(context, c, item, siblings = siblings, nav = nav) }
                            },
                            onLongPress = { actions.sheet = it },
                        )
                    } else {
                        val r = ui.result
                        // Above "No matches": an exclusion may be why nothing turned up.
                        if (ui.excluded.isNotEmpty()) item(key = "excluded-note") {
                            ExcludedNote(ui.excluded.size, onManage = ::openSearchSettings)
                        }
                        if (r.hits.isEmpty() && !ui.busy) item(key = "none") {
                            NoResults(
                                ui.scope,
                                onWiden = { vm.setScope(SearchScope.Device) },
                                onEverywhere = { vm.setScope(SearchScope.Everywhere) },
                            )
                        }
                        if (ui.scope == SearchScope.Everywhere) item(key = "everywhere-note") {
                            // Of those read folder by folder, the ones whose index is on its way.
                            val building = r.walked.filter { label ->
                                c.fileSystems.all().any { it.label == label && it.id in settings.searchIndexNetwork }
                            }
                            EverywhereNote(r, building, systemIndexed = (indexStatus as? IndexStatus.Ready)?.system == true,
                                rooted = root is RootState.Granted, onSettings = ::openSearchSettings)
                        }
                        val strict = r.hits.filterNot { it.similar }
                        val similar = r.hits.filter { it.similar }
                        items(strict, key = { "h:" + it.item.location }) { hit ->
                            HitRow(
                                hit, primary,
                                onOpen = {
                                    commit()
                                    if (hit.item.isDirectory) nav.browse(hit.item.location)
                                    else scope.launch { openItem(context, c, hit.item, siblings = (strict + similar).map { it.item }, nav = nav) }
                                },
                                onShowInFolder = { commit(); nav.reveal(hit.item.location) },
                                onLongPress = { actions.sheet = hit.item },
                            )
                        }
                        if (similar.isNotEmpty()) {
                            item(key = "similar-h") {
                                Text(
                                    "Similar names",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(start = 24.dp, top = 16.dp, bottom = 4.dp),
                                )
                            }
                            items(similar, key = { "s:" + it.item.location }) { hit ->
                                HitRow(
                                    hit, primary,
                                    onOpen = {
                                        commit()
                                        if (hit.item.isDirectory) nav.browse(hit.item.location)
                                        else scope.launch { openItem(context, c, hit.item, siblings = (strict + similar).map { it.item }, nav = nav) }
                                    },
                                    onShowInFolder = { commit(); nav.reveal(hit.item.location) },
                                    onLongPress = { actions.sheet = hit.item },
                                )
                            }
                        }
                    }
                }
                if (q && ui.result.hits.isNotEmpty()) FastScrollbar(
                    rememberFastScrollTarget(listState),
                    Modifier.align(Alignment.TopEnd).padding(top = 4.dp, bottom = bottomPad + 4.dp),
                    label = sortLabel?.let { l ->
                        { _: Int -> listState.layoutInfo.visibleItemsInfo.firstNotNullOfOrNull { hitsByKey[it.key] }?.item?.let(l) }
                    },
                )
            }
        }
    }
    FileActionsHost(actions, onChanged = { vm.setQuery(vm.query.value) }, shownFolder = null)
}

/** The "Go to" card and the completions for a typed path. */
private fun LazyListScope.pathItems(
    lookup: PathLookup?,
    busy: Boolean,
    primary: String,
    onGo: (FileItem) -> Unit,
    onReveal: (FileItem) -> Unit,
    onComplete: (FileItem) -> Unit,
    onOpenFile: (FileItem, List<FileItem>) -> Unit,
    onLongPress: (FileItem) -> Unit,
) {
    if (lookup == null) return
    lookup.target?.let { t ->
        item(key = "path-go") { GoToCard(t, primary, onGo = { onGo(t) }, onReveal = { onReveal(t) }) }
    }
    if (lookup.suggestions.isNotEmpty()) {
        item(key = "path-head") {
            Text(
                if (lookup.target != null || lookup.segment.isEmpty()) "In this folder" else "Continue with",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 24.dp, top = 16.dp, bottom = 4.dp),
            )
        }
        val files = lookup.suggestions.filterNot { it.isDirectory }
        items(lookup.suggestions, key = { "p:" + it.location }) { entry ->
            val seg = SearchText.normalize(lookup.segment)
            val at = if (seg.isEmpty()) -1 else SearchText.normalize(entry.name).indexOf(seg)
            HitRow(
                SearchHit(entry, 1, if (at >= 0) listOf(at until at + seg.length) else emptyList()), primary,
                onOpen = { if (entry.isDirectory) onComplete(entry) else onOpenFile(entry, files) },
                onShowInFolder = { onReveal(entry) },
                onLongPress = { onLongPress(entry) },
            )
        }
    } else if (lookup.target == null && !busy) {
        item(key = "path-none") {
            Text(
                lookup.note ?: "Nothing matches this path",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 16.dp),
            )
        }
    }
}

@Composable
private fun GoToCard(item: FileItem, primary: String, onGo: () -> Unit, onReveal: () -> Unit) {
    val c = LocalAppContainer.current
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).clip(MaterialTheme.shapes.extraLarge).clickable(onClick = onGo),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 8.dp)) {
            Text("Go to", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                FileThumb(item, runCatching { c.fileSystems[item.location] }.getOrNull(), size = 48.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        item.name.ifEmpty { "/" },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                    )
                    Text(
                        item.location.parent?.let { folderTrail(item.location, primary, c.fileSystems.find(item.location.fsId)?.takeIf { it.isRemote }?.label) }.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                        maxLines = 1, overflow = TextOverflow.StartEllipsis,
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (!item.isDirectory && item.location.parent != null) {
                    TextButton(onClick = onReveal) { Text("Show in folder") }
                }
                FilledTonalButton(onClick = onGo) { Text(if (item.isDirectory) "Open folder" else "Open") }
            }
        }
    }
}

@Composable
private fun ExcludedNote(count: Int, onManage: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.SearchOff, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        Text(
            if (count == 1) "1 excluded location isn't searched" else "$count excluded locations aren't searched",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onManage) { Text("Manage") }
    }
}

@Composable
private fun ScopeChips(origin: SearchOrigin, scope: SearchScope, folderName: String?, onScope: (SearchScope) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 8.dp, top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (origin.folder != null) {
            ScopeChip(scope == SearchScope.Folder, folderName ?: "This folder", Icons.Rounded.Folder) { onScope(SearchScope.Folder) }
        }
        ScopeChip(scope == SearchScope.Device, "All files", Icons.Rounded.PhoneAndroid) { onScope(SearchScope.Device) }
        ScopeChip(scope == SearchScope.Everywhere, "Everywhere", Icons.Rounded.TravelExplore) { onScope(SearchScope.Everywhere) }
    }
}

@Composable
private fun ScopeChip(selected: Boolean, label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(icon, null, Modifier.size(FilterChipDefaults.IconSize)) },
    )
}

@Composable
private fun TypeChips(type: TypeFilter?, onType: (TypeFilter?) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 8.dp, end = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        TypeFilter.entries.forEach { t ->
            FilterChip(
                selected = type == t,
                onClick = { onType(if (type == t) null else t) },
                label = { Text(t.label) },
            )
        }
    }
}

@Composable
private fun StatusRow(ui: SearchUi, origin: SearchOrigin, primary: String, onSort: (SortSpec?) -> Unit) {
    val r = ui.result
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val count = if (r.hits.size >= SearchEngine.LIMIT) "Best ${SearchEngine.LIMIT}" else "${r.hits.size} result${if (r.hits.size == 1) "" else "s"}"
        val folders = Format.items(r.scannedDirs).replace("item", "folder")
        val text = when {
            // Results show as they're found; this says what's still being looked through.
            r.running && r.remotes.isNotEmpty() && r.searching.isNotEmpty() ->
                if (r.hits.isEmpty()) "Searching ${r.searching.joinToString()}…" + (if (r.scannedDirs > 0) " $folders" else "")
                else "${r.hits.size} so far · searching ${r.searching.joinToString()}…"
            r.running && r.source == HitSource.Live ->
                if (r.hits.isEmpty()) "Searching… $folders" else "${r.hits.size} so far · $folders searched"
            ui.busy && r.hits.isEmpty() -> "Searching…"
            else -> buildString {
                append(count)
                when (r.source) {
                    HitSource.Index -> append(" · ${r.elapsedMs} ms")
                    HitSource.MediaStore -> append(" · media index")
                    HitSource.Live -> append(" · ${Format.items(r.scannedDirs).replace("item", "folder")} searched")
                    null -> {}
                }
            }
        }
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        SortChip(spec = ui.sort, onSelect = onSort, allowRelevance = true)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HitRow(hit: SearchHit, primary: String, onOpen: () -> Unit, onShowInFolder: () -> Unit, onLongPress: () -> Unit) {
    val c = LocalAppContainer.current
    val item = hit.item
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(20.dp))
            .combinedClickable(onClick = onOpen, onLongClick = onLongPress)
            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileThumb(item, runCatching { c.fileSystems[item.location] }.getOrNull(), size = 44.dp)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                highlight(item.name, hit.ranges),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            Text(
                folderTrail(item.location, primary, remember(item.location.fsId) {
                    c.fileSystems.find(item.location.fsId)?.takeIf { it.isRemote }?.label
                }),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.StartEllipsis,
            )
            val meta = buildString {
                if (!item.isDirectory) append(Format.size(item.size))
                val d = Format.date(item.lastModified)
                if (d.isNotEmpty()) { if (isNotEmpty()) append("  ·  "); append(d) }
            }
            if (meta.isNotEmpty()) Text(
                meta,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.outline,
            )
        }
        IconButton(onClick = onShowInFolder) {
            Icon(Icons.Rounded.FolderOpen, "Show in folder", tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun highlight(name: String, ranges: List<IntRange>): AnnotatedString {
    val color = MaterialTheme.colorScheme.primary
    return remember(name, ranges, color) {
        buildAnnotatedString {
            append(name)
            ranges.forEach { r ->
                val s = r.first.coerceIn(0, name.length); val e = (r.last + 1).coerceIn(0, name.length)
                if (e > s) addStyle(SpanStyle(color = color, fontWeight = FontWeight.Bold), s, e)
            }
        }
    }
}

/** "Internal storage › Download › Work", the folder a result is in; "RAFT › Media" on a network or cloud location. */
private fun folderTrail(location: FsLocation, primary: String, remote: String?): String {
    val parent = location.parent ?: return remote.orEmpty()
    val p = parent.path
    return when {
        remote != null -> (listOf(remote) + p.split('/').filter { it.isNotEmpty() }).joinToString(" › ")
        parent.fsId == LocalFileSystem.ID && (p == primary || p.startsWith("$primary/")) ->
            (listOf("Internal storage") + p.removePrefix(primary).split('/').filter { it.isNotEmpty() }).joinToString(" › ")
        parent.fsId == RootFileSystem.ID -> (listOf("Root") + p.split('/').filter { it.isNotEmpty() }).joinToString(" › ")
        else -> p.split('/').filter { it.isNotEmpty() }.joinToString(" › ").ifEmpty { "/" }
    }
}

@Composable
private fun IndexPrompt(onBuild: () -> Unit, onDismiss: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(Icons.Rounded.Bolt, primaryTone(), size = 44.dp)
                Spacer(Modifier.width(14.dp))
                Text("Make search instant", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "Let Trydent Files keep an index of the file and folder names on this phone. Searching " +
                    "everything becomes instant, and finds hidden files and folders that Android's media index skips. " +
                    "The index stays on your device and keeps itself up to date.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("Not now") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = onBuild) { Text("Build index") }
            }
        }
    }
}

/** The prompt, folded down to one line once there are results to look at. */
@Composable
private fun IndexBanner(onBuild: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Bolt, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Text(
                "Index your files for instant, complete results",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onBuild) { Text("Build") }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun IndexBuilding(b: IndexStatus.Building) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(Modifier.padding(20.dp)) {
            Text("Building the search index…", style = MaterialTheme.typography.titleSmall)
            Text(
                "${"%,d".format(b.entries)} files and folders so far. Search works meanwhile.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            LinearWavyProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun IdleContent(recents: List<String>, onRecent: (String) -> Unit, onRemove: (String) -> Unit, onClear: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        if (recents.isNotEmpty()) {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Recent searches", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f))
                TextButton(onClick = onClear) { Text("Clear") }
            }
            recents.forEach { r ->
                Row(
                    Modifier.fillMaxWidth().clickable { onRecent(r) }.padding(start = 24.dp, end = 8.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.History, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(20.dp))
                    Text(r, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconButton(onClick = { onRemove(r) }) { Icon(Icons.Rounded.Close, "Remove", tint = MaterialTheme.colorScheme.outline) }
                }
            }
        }
        Row(Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp)) {
            Icon(Icons.Rounded.Lightbulb, null, tint = Accent.Amber.tone().content, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(16.dp))
            Text(
                "Type part of a name, the initials of its words (“ssm” finds super_secret_movie), " +
                    "or an extension like .pdf. Small typos are forgiven. Paste a path or an smb:// address to go straight to it, " +
                    "or type part of one (Download/report) to search by folder too.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun NoResults(scope: SearchScope, onWiden: () -> Unit, onEverywhere: () -> Unit) {
    Box(Modifier.fillMaxWidth().height(360.dp)) {
        EmptyState(
            Icons.Rounded.SearchOff,
            "No matches",
            when (scope) {
                SearchScope.Folder -> "Nothing in this folder or its subfolders"
                SearchScope.Device -> "Nothing on this device"
                SearchScope.Everywhere -> "Nothing on this device or connected locations"
            },
        ) {
            when (scope) {
                SearchScope.Folder -> FilledTonalButton(onClick = onWiden) { Text("Search all files") }
                SearchScope.Device -> FilledTonalButton(onClick = onEverywhere) { Text("Search everywhere") }
                SearchScope.Everywhere -> {}
            }
        }
    }
}

@Composable
private fun EverywhereNote(r: SearchResult, building: List<String>, systemIndexed: Boolean, rooted: Boolean, onSettings: () -> Unit) {
    val parts = buildList {
        add(if (r.remotes.isEmpty()) "No network or cloud locations are connected yet" else "Also searching ${r.remotes.joinToString()}")
        if (rooted && !systemIndexed) add("system files are searched once they are indexed")
    }
    // Locations without an index are read folder by folder: say why it's slow, and where to fix it.
    val slow = r.walked - building.toSet()
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            buildString {
                append(parts.joinToString("; ")).append('.')
                if (slow.isNotEmpty()) {
                    append(' ').append(slow.joinToString(" and "))
                    append(if (slow.size == 1) " isn't indexed, so it's read folder by folder." else " aren't indexed, so they're read folder by folder.")
                }
                if (building.isNotEmpty()) {
                    append(' ').append(building.joinToString(" and "))
                    append(" is read folder by folder until ").append(if (building.size == 1) "its index is" else "their indexes are").append(" ready.")
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).padding(vertical = 6.dp),
        )
        if (slow.isNotEmpty() || (rooted && !systemIndexed)) TextButton(onClick = onSettings) { Text("Index") }
    }
}
