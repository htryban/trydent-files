package com.trydent.files.ui.home

import androidx.compose.ui.draw.alpha
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.background
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.material.icons.rounded.DragIndicator
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material3.LoadingIndicator
import androidx.compose.foundation.layout.Box

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Search
import androidx.compose.foundation.shape.CircleShape
import com.trydent.files.core.search.SearchOrigin
import androidx.compose.material.icons.rounded.SdCard
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.trydent.files.ui.components.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.trydent.files.AppContainer
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.root.ManagerApp
import com.trydent.files.core.root.ManagerKind
import com.trydent.files.core.root.ModulesState
import com.trydent.files.core.root.RootState
import com.trydent.files.ui.modzip.rememberDeviceRooted
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import com.trydent.files.core.storage.Category
import com.trydent.files.core.storage.CategoryRef
import com.trydent.files.core.storage.PanePair
import com.trydent.files.ui.panes.PairNameDialog
import com.trydent.files.core.storage.CategorySource
import com.trydent.files.core.storage.CategoryStats
import com.trydent.files.core.storage.CustomCategory
import com.trydent.files.ui.category.CustomCategorySheet
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import com.trydent.files.core.storage.StorageBreakdown
import com.trydent.files.core.storage.Volume
import com.trydent.files.core.settings.StorageCardStyle
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.FileKind
import androidx.compose.material.icons.rounded.Android
import com.trydent.files.core.vfs.RootFileSystem
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.Route
import com.trydent.files.ui.Tab
import com.trydent.files.ui.components.GroupCard
import com.trydent.files.ui.components.GroupRow
import com.trydent.files.ui.components.IconTile
import com.trydent.files.ui.components.Pill
import com.trydent.files.ui.components.SectionHeader
import com.trydent.files.ui.network.accent
import com.trydent.files.ui.network.icon
import com.trydent.files.ui.network.rememberDriveSignIn
import com.trydent.files.ui.network.accent
import com.trydent.files.ui.network.icon
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import com.trydent.files.ui.theme.Tone
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeState(
    val hasAccess: Boolean = true,
    val volumes: List<Volume> = emptyList(),
    /** Counts for the categories on Home, as they arrive. */
    val stats: Map<CategorySource, CategoryStats> = emptyMap(),
)

class HomeViewModel(private val c: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(HomeState())
    val state = _state.asStateFlow()

    init {
        // Categories added, edited or shown again need counts; all of them once hidden files show or
        // hide, and the built-in ones when what's excluded from search changes (they leave it out).
        viewModelScope.launch {
            var hidden = c.settings.settings.value.showHidden
            var excluded = c.settings.settings.value.searchExcluded
            c.settings.settings.map { s -> Triple(s.categories.mapNotNull { it.source }, s.showHidden, s.searchExcluded) }
                .distinctUntilChanged()
                .drop(1)
                .collect { (sources, showHidden, ex) ->
                    val all = showHidden != hidden
                    val builtins = ex != excluded
                    hidden = showHidden; excluded = ex
                    if (c.storage.hasAllFilesAccess) loadStats(
                        sources.filter { all || it !in _state.value.stats || builtins && it is CategorySource.Builtin },
                    )
                }
        }
        // Root is asked for as the app starts: categories with root folders count again once it's there.
        viewModelScope.launch {
            c.root.state.map { it is RootState.Granted }.distinctUntilChanged().drop(1).collect {
                if (c.storage.hasAllFilesAccess) loadStats(c.settings.settings.value.categories.mapNotNull { it.source }.filter { s -> s.needsRoot })
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            val access = c.storage.hasAllFilesAccess
            _state.update { it.copy(hasAccess = access, volumes = c.storage.volumes()) }
            if (access) loadStats(c.settings.settings.value.categories.mapNotNull { it.source })
        }
    }

    private fun loadStats(sources: List<CategorySource>) {
        val showHidden = c.settings.settings.value.showHidden
        sources.forEach { source ->
            viewModelScope.launch {
                val s = c.categories.stats(source, showHidden)
                _state.update { it.copy(stats = it.stats + (source to s)) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen() {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val vm = viewModel { HomeViewModel(c) }
    val state by vm.state.collectAsStateWithLifecycle()
    val root by c.root.state.collectAsStateWithLifecycle()
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    val manager by c.rootAccess.manager.collectAsStateWithLifecycle()
    val rooted = rememberDeviceRooted()
    val modules by c.modules.state.collectAsStateWithLifecycle()
    val busy by c.rootAccess.busy.collectAsStateWithLifecycle()
    val driveAccounts by c.drive.accounts.collectAsStateWithLifecycle()
    val netConnections by c.network.connections.collectAsStateWithLifecycle()
    val signInToDrive = rememberDriveSignIn { nav.browse(c.drive.home(it.email)) }
    val dropboxAccounts by c.dropbox.accounts.collectAsStateWithLifecycle()
    val onedriveAccounts by c.onedrive.accounts.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val listState = rememberLazyListState()

    // Categories: the working order shows at once, edits are saved as they happen.
    val shownKeys = settings.categories.map { it.key }
    val order = remember { mutableStateListOf<String>().apply { addAll(shownKeys) } }
    val saveOrder = { c.settings.setCategoryOrder(order.toList()) }
    val reorder = rememberReorderState(order, onDropped = saveOrder)
    LaunchedEffect(settings.loaded) { if (settings.loaded) c.settings.offerLogsCategory() }
    LaunchedEffect(shownKeys) {
        if (reorder.dragged == null && order.toList() != shownKeys) {
            order.clear()
            order.addAll(shownKeys)
        }
    }
    val allCategories = remember(settings.customCategories, settings.panePairs) {
        (Category.entries.map(CategoryRef::Builtin) + settings.customCategories.map(CategoryRef::Custom) +
            settings.panePairs.map(CategoryRef::Panes)).associateBy { it.key }
    }
    var renamingPair by remember { mutableStateOf<PanePair?>(null) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var editorOpen by remember { mutableStateOf(false) }
    var editorTarget by remember { mutableStateOf<CustomCategory?>(null) }
    val finishEditing = {
        editing = false
        if (order.isEmpty()) c.ops.message("Categories hidden. Settings › Reset categories brings them back")
    }
    BackHandler(enabled = editing) { finishEditing() }

    // The Trash row's count: other apps use the same trash, so it's read again whenever Home comes back.
    var trashTick by remember { mutableIntStateOf(0) }
    val trashChanges by c.trash.changes.collectAsStateWithLifecycle()
    val rootTrashChanges by c.rootTrash.changes.collectAsStateWithLifecycle()
    val trashSummary by produceState<Pair<Int, Long>?>(null, trashTick, trashChanges, rootTrashChanges) {
        val android = runCatching { c.trash.summary() }.getOrNull()
        // Root items count too; without root they're simply not there.
        val root = runCatching { c.rootTrash.summary() }.getOrDefault(0 to 0L)
        value = android?.let { (it.first + root.first) to (it.second + root.second) }
            ?: root.takeIf { it.first > 0 }
    }
    val breakdown by c.storageOverview.state.collectAsStateWithLifecycle()
    val overviewLoading by c.storageOverview.loading.collectAsStateWithLifecycle()
    val chartStyle = settings.storageCardStyle
    LifecycleResumeEffect(chartStyle) {
        vm.refresh()
        trashTick++
        if (chartStyle.needsBreakdown()) {
            c.storageOverview.refresh()
        }
        // Module counts on the root card: modules may have changed in the manager meanwhile.
        if (c.root.isGranted) scope.launch { c.modules.refresh() }
        onPauseOrDispose { }
    }

    val legacyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.refresh()
    }
    val requestAccess = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
            runCatching { context.startActivity(intent) }
                .onFailure { context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
        } else {
            legacyPermission.launch(
                arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE, android.Manifest.permission.WRITE_EXTERNAL_STORAGE),
            )
        }
        Unit
    }

    // Home's sections and their rows: every row has a key, so the user can rearrange them (hold one).
    val sectionOrder = remember { mutableStateListOf<String>().apply { addAll(HomeLayout.sections(settings.homeSections)) } }
    val savedSections = HomeLayout.sections(settings.homeSections)
    val sections = rememberSectionDragState(listState, sectionOrder, onDropped = { c.settings.setHomeSections(sectionOrder.toList()) })
    LaunchedEffect(savedSections) {
        if (sections.dragged == null && sectionOrder.toList() != savedSections) {
            sectionOrder.clear()
            sectionOrder.addAll(savedSections)
        }
    }
    val haptic = LocalHapticFeedback.current
    val isEditing by rememberUpdatedState(editing)
    val backupPlans by c.backups.plans.collectAsStateWithLifecycle()
    val backupStatus by c.backups.status.collectAsStateWithLifecycle()
    val granted = root is RootState.Granted

    val storageRows = linkedMapOf<String, @Composable () -> Unit>()
    state.volumes.forEach { v ->
        storageRows["vol:${v.path}"] = {
            GroupRow(
                title = v.label,
                subtitle = "${Format.size(v.freeBytes)} free of ${Format.size(v.totalBytes)}",
                icon = when {
                    v.primary -> Icons.Rounded.PhoneAndroid
                    v.label.contains("USB", true) -> Icons.Rounded.Usb
                    else -> Icons.Rounded.SdCard
                },
                tone = if (v.primary) Accent.Blue.tone() else Accent.Amber.tone(),
                onClick = { nav.browse(v.location) },
                trailing = { Chevron() },
            )
        }
    }
    storageRows["root"] = {
        RootShortcut("Root directory", "/", Icons.Rounded.Security, Accent.Red.tone(), granted) {
            if (granted) nav.browse(FsLocation(RootFileSystem.ID, "/"))
            else c.rootAccess.grant()
        }
    }
    if (granted) {
        storageRows["appdata"] = {
            RootShortcut("App data", "/data/data", Icons.Rounded.FolderSpecial, Accent.Purple.tone(), true) {
                nav.browse(FsLocation(RootFileSystem.ID, "/data/data"))
            }
        }
        storageRows["system"] = {
            RootShortcut("System", "/system", Icons.Rounded.Memory, Accent.Slate.tone(), true) {
                nav.browse(FsLocation(RootFileSystem.ID, "/system"))
            }
        }
    }

    val networkRows = linkedMapOf<String, @Composable () -> Unit>()
    val toNetwork = { nav.selectTab(Tab.Network) }
    driveAccounts.forEach { a ->
        networkRows["drive:${a.email}"] = {
            GroupRow("Google Drive", com.trydent.files.ui.components.BrandIcons.GoogleDrive, Accent.Blue.tone(), subtitle = a.email,
                onClick = { nav.browse(c.drive.home(a.email)) }, trailing = { Chevron() })
        }
    }
    listOf(
        com.trydent.files.core.cloud.oauth.CloudKind.Dropbox to dropboxAccounts,
        com.trydent.files.core.cloud.oauth.CloudKind.OneDrive to onedriveAccounts,
    ).forEach { (k, list) ->
        list.forEach { a ->
            networkRows["${k.name.lowercase()}:${a.id}"] = {
                GroupRow(k.label, k.icon(), k.accent().tone(), subtitle = a.display,
                    onClick = { nav.browse(c.accounts(k).home(a.id)) }, trailing = { Chevron() })
            }
        }
    }
    if (driveAccounts.isEmpty()) networkRows["drive-signin"] = {
        GroupRow("Google Drive", com.trydent.files.ui.components.BrandIcons.GoogleDrive, Accent.Blue.tone(), subtitle = "Sign in with your Google account",
            onClick = { signInToDrive(null) }, trailing = { Pill("Sign in", Accent.Blue.tone()) })
    }
    netConnections.forEach { n ->
        networkRows["net:${n.id}"] = {
            GroupRow(
                n.name, n.type.icon(), n.type.accent().tone(),
                subtitle = "${n.typeLabel} · ${n.host}" + (n.share?.let { " · $it" } ?: ""),
                onClick = { nav.browse(c.network.home(n)) }, trailing = { Chevron() },
            )
        }
    }
    if (netConnections.isEmpty()) {
        networkRows["net-smb"] = {
            GroupRow("Network share", Icons.Rounded.Lan, Accent.Teal.tone(), subtitle = "SMB · Find the NAS and PCs on your Wi-Fi",
                onClick = toNetwork, trailing = { Chevron() })
        }
        networkRows["net-sftp"] = {
            GroupRow("SFTP", Icons.Rounded.Terminal, Accent.Purple.tone(), subtitle = "Files over SSH",
                onClick = toNetwork, trailing = { Chevron() })
        }
    } else networkRows["net-add"] = {
        GroupRow("Add a connection", Icons.Rounded.Lan, Accent.Teal.tone(), subtitle = "SMB, SFTP, WebDAV or FTP, found on your Wi-Fi or typed in",
            onClick = toNetwork)
    }

    val toolRows = linkedMapOf<String, @Composable () -> Unit>()
    toolRows["backups"] = {
        GroupRow(
            "Backups", Icons.Rounded.Backup, Accent.Green.tone(),
            subtitle = com.trydent.files.ui.autobackup.homeSubtitle(
                backupPlans, backupStatus, System.currentTimeMillis(),
                android.text.format.DateFormat.is24HourFormat(context),
            ),
            onClick = { nav.openBackups() }, trailing = { Chevron() },
        )
    }
    toolRows["storage-map"] = {
        GroupRow(
            "Storage map", Icons.Rounded.Dashboard, Accent.Blue.tone(),
            subtitle = "See what takes up space",
            onClick = { nav.push(Route.StorageMap) }, trailing = { Chevron() },
        )
    }
    toolRows["live-logs"] = {
        val log by c.liveLogs.state.collectAsStateWithLifecycle()
        GroupRow(
            "Live logs", Icons.Rounded.Terminal, Accent.Slate.tone(),
            subtitle = if (log.phase == com.trydent.files.core.livelog.LogPhase.Idle) "Collect, search and save the device log"
            else "Collecting · ${java.text.NumberFormat.getIntegerInstance().format(log.lines)} lines",
            onClick = { nav.push(Route.LiveLogs) }, trailing = { Chevron() },
        )
    }
    toolRows["apk-cleanup"] = {
        GroupRow(
            "APK cleanup", Icons.Rounded.Android, FileKind.Apk.tone(),
            subtitle = "Old app versions and installers you no longer need",
            onClick = { nav.push(Route.ApkCleanup) }, trailing = { Chevron() },
        )
    }
    if (rooted) toolRows["module-zips"] = {
        GroupRow(
            "Module zip cleanup", Icons.Rounded.Extension, Accent.Purple.tone(),
            subtitle = "Old Magisk, KernelSU and APatch module zips",
            onClick = { nav.push(Route.ModuleZips) }, trailing = { Chevron() },
        )
    }
    toolRows["trash"] = {
        GroupRow(
            "Trash", Icons.Rounded.Delete, Accent.Red.tone(),
            subtitle = trashSummary?.let { (n, bytes) -> if (n == 0) "Empty" else "${Format.items(n)} · ${Format.size(bytes)}" }
                ?: "Deleted files stay for 30 days",
            onClick = { nav.push(Route.Trash) }, trailing = { Chevron() },
        )
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            com.trydent.files.ui.components.TabTopBar(
                title = {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Files")
                        Spacer(Modifier.weight(1f))
                        // Done is the only action while Home is being rearranged.
                        if (editing) FilledTonalButton(onClick = finishEditing, modifier = Modifier.padding(end = 8.dp)) { Text("Done") }
                        else TextButton(onClick = { nav.push(Route.CategoryList(Category.Recents)) }) {
                            Text("Recents")
                            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(18.dp))
                        }
                    }
                },
                // The update pill sits in the empty row above the title.
                actions = { TransferPill(); com.trydent.files.ui.update.UpdatePill() },
                scrollBehavior = scroll,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
    ) { pad ->
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val columns = if (maxWidth > 600.dp) 3 else 2
            val density = LocalDensity.current
            var listCoords by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
            val topPad = with(density) { pad.calculateTopPadding().toPx() }
            val listViewport = remember(topPad) {
                {
                    listCoords?.takeIf { it.isAttached }?.boundsInWindow()?.let { b -> b.copy(top = b.top + topPad) }
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.widthIn(max = 960.dp).fillMaxSize().onGloballyPositioned { coords ->
                    // A dragged category or row scrolls the list near the edges of what's visible (below the top bar).
                    listCoords = coords
                    reorder.scrollable = listState
                    reorder.viewport = listViewport
                },
                contentPadding = PaddingValues(
                    start = 16.dp, end = 16.dp,
                    top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 96.dp,
                ),
            ) {
                // One always-present item for everything above Categories: LazyColumn anchors its
                // scroll position to the first item, so content arriving late must not insert above it.
                item(key = "top") {
                    Column {
                        SearchPill(onClick = { nav.search(SearchOrigin()) })
                        if (!state.hasAccess) AccessCard(onAllow = requestAccess)
                        val primary = state.volumes.firstOrNull { it.primary }
                        // Loading: the same card, empty, with a spinner, so nothing below moves when it fills in.
                        val chartLoading = chartStyle.needsBreakdown() && breakdown == null && overviewLoading
                        StorageHero(
                            primary, chartStyle, breakdown,
                            loading = primary == null || chartLoading,
                            onClick = { primary?.let { nav.browse(it.location) } },
                            onBreakdown = { nav.push(Route.StorageMap) },
                        )
                        if (!settings.rootCardHidden || root is RootState.Granted) RootCard(
                            state = root,
                            manager = manager,
                            modules = modules,
                            busy = busy,
                            onHide = { c.settings.setRootCardHidden(true) },
                            onGrant = { c.rootAccess.grant() },
                            onOpenManager = c.rootAccess::openManager,
                            onModules = { nav.push(Route.RootModules) },
                            onLsposed = { nav.push(Route.Lsposed) },
                        )
                    }
                }

                if (editing) item(key = "edit-hint") {
                    Text(
                        "Hold a row or tile, then drag to move it within its section. Hold a section's title to move the whole section.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 16.dp),
                    )
                }

                sectionOrder.forEach { section ->
                    // All categories taken off Home: that section goes (Settings › Reset categories brings it back).
                    if (section == HomeLayout.CATEGORIES && order.isEmpty() && !editing) return@forEach
                    if (section !in HomeLayout.defaultSections) return@forEach
                    item(key = SectionDragState.itemKey(section)) {
                        val dragging = sections.dragged == section
                        val lift by animateDpAsState(if (dragging) 8.dp else 0.dp, label = "lift")
                        val sectionShape = MaterialTheme.shapes.large
                        Column(
                            (if (dragging) Modifier.zIndex(1f) else Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null))
                                .graphicsLayer {
                                    translationY = if (dragging) sections.offset else 0f
                                    shadowElevation = lift.toPx()
                                    shape = sectionShape
                                }
                                .then(
                                    if (dragging) Modifier.background(MaterialTheme.colorScheme.surfaceContainer, sectionShape).padding(horizontal = 8.dp, vertical = 4.dp)
                                    else Modifier,
                                ),
                        ) {
                            val title = when (section) {
                                HomeLayout.CATEGORIES -> "Categories"
                                HomeLayout.STORAGE -> "Storage"
                                HomeLayout.NETWORK -> "Network & cloud"
                                else -> "Tools"
                            }
                            SectionHeader(
                                title,
                                modifier = Modifier.sectionDragHandle(
                                    section, sections,
                                    editing = { isEditing },
                                    onStartEditing = { editing = true },
                                    onLongPress = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
                                ),
                                action = if (editing) {
                                    { Icon(Icons.Rounded.DragIndicator, "Hold to move $title", Modifier.padding(end = 8.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                                } else null,
                            )
                            when (section) {
                                HomeLayout.CATEGORIES -> CategoriesGrid(
                                    refs = order.mapNotNull { allCategories[it] },
                                    stats = state.stats,
                                    columns = columns,
                                    editing = editing,
                                    reorder = reorder,
                                    onOpen = { ref ->
                                        when (ref) {
                                            is CategoryRef.Builtin -> nav.push(Route.CategoryList(ref.category))
                                            // A custom category is its folder, as it is on disk; several are listed first.
                                            is CategoryRef.Custom -> ref.custom.folders.singleOrNull()?.let(nav::browse)
                                                ?: nav.push(Route.CustomCategoryList(ref.custom.id))
                                            is CategoryRef.Panes -> nav.openPair(ref.pair, c)
                                        }
                                    },
                                    onStartEditing = { editing = true },
                                    onRemove = { ref ->
                                        order.remove(ref.key)
                                        // A pair has no other way back onto Home, so taking it off deletes it.
                                        if (ref is CategoryRef.Panes) c.settings.deletePanePair(ref.pair.id)
                                        saveOrder()
                                    },
                                    onEdit = { editorTarget = it; editorOpen = true },
                                    onRenamePair = { renamingPair = it },
                                    customCategories = settings.customCategories,
                                    onAdd = { choosing = true },
                                )
                                else -> {
                                    val rows = when (section) {
                                        HomeLayout.STORAGE -> storageRows
                                        HomeLayout.NETWORK -> networkRows
                                        else -> toolRows
                                    }
                                    ReorderableGroup(
                                        keys = HomeLayout.arrange(rows.keys.toList(), settings.homeRows[section].orEmpty()),
                                        editing = editing,
                                        onStartEditing = { editing = true },
                                        onOrder = { c.settings.setHomeRows(section, HomeLayout.toSave(settings.homeRows[section], it)) },
                                        viewport = listViewport,
                                        scrollable = listState,
                                    ) { k -> rows[k]?.invoke() }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (choosing) CategoryChooserSheet(
        shown = order.toList(),
        custom = settings.customCategories,
        onShow = { ref, show ->
            if (show) { if (ref.key !in order) order.add(ref.key) } else order.remove(ref.key)
            saveOrder()
        },
        onEdit = { choosing = false; editorTarget = it; editorOpen = true },
        onNew = { choosing = false; editorTarget = null; editorOpen = true },
        onDismiss = { choosing = false },
    )
    if (editorOpen) CustomCategorySheet(editorTarget, onDismiss = { editorOpen = false })
    renamingPair?.let { pair ->
        PairNameDialog(
            title = "Rename pair",
            initial = pair.name,
            confirm = "Save",
            onConfirm = { c.settings.savePanePair(pair.copy(name = it)); renamingPair = null },
            onDismiss = { renamingPair = null },
        )
    }
}

@Composable
private fun SearchPill(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp).height(56.dp),
    ) {
        Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(16.dp))
            Text("Search files", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Chevron() = Icon(
    Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null,
    tint = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
private fun RootShortcut(title: String, path: String, icon: ImageVector, tone: Tone, granted: Boolean, onClick: () -> Unit) {
    GroupRow(
        title = title,
        subtitle = path,
        icon = if (granted) icon else Icons.Rounded.Lock,
        tone = tone,
        onClick = onClick,
        trailing = { Pill("ROOT", Accent.Red.tone()) },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StorageHero(
    volume: Volume?, style: StorageCardStyle, breakdown: StorageBreakdown?, loading: Boolean,
    onClick: () -> Unit,
    onBreakdown: () -> Unit,
) {
    // No volume yet: lay out the card with stand-in numbers (hidden), so it's exactly as tall as the real one.
    val v = volume ?: Volume("loading", "Internal storage", "/", true, false, 1, 1)
    val (num, unit) = Format.sizeParts(v.usedBytes)
    val scheme = MaterialTheme.colorScheme
    val numbers = if (volume == null) 0f else 1f
    // Two places to tap: the header opens the storage itself, the numbers and chart below open the
    // storage map (what takes the space). Each has its own ripple, clipped by the card's shape.
    Surface(
        color = scheme.primaryContainer,
        contentColor = scheme.onPrimaryContainer,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    ) {
        Column {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = volume != null, onClickLabel = "Open ${v.label}", onClick = onClick)
                    .padding(start = 20.dp, top = 20.dp, end = 20.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconTile(
                    Icons.Rounded.PhoneAndroid,
                    Tone(scheme.primary, scheme.onPrimary),
                    size = 44.dp,
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(v.label, style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (volume == null) "Loading…" else "${(v.usedFraction * 100).toInt()}% used",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = volume != null, onClickLabel = "Open storage map", onClick = onBreakdown)
                    .padding(start = 20.dp, top = 10.dp, end = 20.dp, bottom = 20.dp),
            ) {
            Row(Modifier.alpha(numbers), verticalAlignment = Alignment.Bottom) {
                Text(num, style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.SemiBold)
                Text(" $unit used", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 8.dp))
                Spacer(Modifier.weight(1f))
                Text(
                    "of ${Format.size(v.totalBytes)}",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            val palette = rememberChartPalette()
            // A breakdown of another volume (or none yet) leaves the chart at plain used and free.
            val typed = breakdown?.takeIf { it.volumePath == v.path }
            val chartAlpha by animateFloatAsState(if (loading) 0.25f else 1f, label = "chart")
            Box {
            Column(Modifier.alpha(chartAlpha)) {
            when (style) {
                StorageCardStyle.Wavy, StorageCardStyle.Bar -> {
                    if (style == StorageCardStyle.Wavy) LinearWavyProgressIndicator(
                        progress = { v.usedFraction },
                        modifier = Modifier.fillMaxWidth().height(14.dp),
                        color = scheme.primary,
                        trackColor = palette.free,
                    ) else LinearProgressIndicator(
                        progress = { v.usedFraction },
                        modifier = Modifier.fillMaxWidth().height(12.dp),
                        color = scheme.primary,
                        trackColor = palette.free,
                        gapSize = 0.dp,
                        drawStopIndicator = {},
                    )
                    Spacer(Modifier.height(10.dp))
                    Text("${Format.size(v.freeBytes)} free", style = MaterialTheme.typography.labelLarge, modifier = Modifier.alpha(numbers))
                }
                StorageCardStyle.Pie -> {
                    val slices = storageSlices(v, typed, palette)
                    Row(Modifier.fillMaxWidth().height(132.dp), verticalAlignment = Alignment.CenterVertically) {
                        StoragePie(slices, v.totalBytes, scheme.primaryContainer, 132.dp, typed = typed != null)
                        Spacer(Modifier.width(20.dp))
                        StorageLegendColumn(slices, Modifier.weight(1f).alpha(numbers))
                    }
                }
                StorageCardStyle.Stacked -> {
                    val slices = storageSlices(v, typed, palette)
                    StorageStackedBar(slices, v.totalBytes, 16.dp)
                    Spacer(Modifier.height(12.dp))
                    // Room for the full legend from the start, so the card doesn't grow when types arrive.
                    StorageLegendFlow(slices, Modifier.heightIn(min = 64.dp).alpha(numbers))
                }
                StorageCardStyle.Grid -> {
                    val slices = storageSlices(v, typed, palette, foldBelow = 0.005f)
                    StorageWaffle(slices, v.totalBytes)
                    Spacer(Modifier.height(12.dp))
                    StorageLegendFlow(slices, Modifier.heightIn(min = 42.dp).alpha(numbers))
                }
            }
            }
            if (loading) LoadingIndicator(Modifier.align(Alignment.Center))
            }
            }
        }
    }
}

@Composable
private fun RootCard(
    state: RootState,
    manager: ManagerApp?,
    modules: ModulesState,
    busy: Boolean,
    onHide: () -> Unit,
    onGrant: () -> Unit,
    onOpenManager: () -> Unit,
    onModules: () -> Unit,
    onLsposed: () -> Unit,
) {
    val granted = state as? RootState.Granted
    val checking = state is RootState.Checking || busy
    val (title, subtitle, tone) = when {
        granted != null -> Triple(
            "Root access", "Granted · ${granted.provider}${granted.version?.let { " $it" } ?: ""}", Accent.Green.tone(),
        )
        checking -> Triple("Root access", "Checking…", Accent.Slate.tone())
        state is RootState.NotGranted -> when {
            manager?.kind == ManagerKind.Magisk -> Triple(
                "Root access available", "Tap Grant, then allow the request from ${manager.label}.", Accent.Amber.tone(),
            )
            manager != null -> Triple(
                "Root access available",
                "${manager.label} found. Tap Grant, then allow Trydent Files there.",
                Accent.Amber.tone(),
            )
            state.suPresent -> Triple("Root access available", "Tap Grant to ask for root access.", Accent.Amber.tone())
            // KernelSU and APatch hide su from apps they haven't allowed, so "nothing found" proves little.
            else -> Triple(
                "Root access",
                "If this device is rooted, tap Grant: Trydent Files opens your root manager so you can allow it.",
                Accent.Slate.tone(),
            )
        }
        else -> return
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = if (granted != null) 16.dp else 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (checking) {
                    CircularProgressIndicator(Modifier.size(40.dp).padding(8.dp), strokeWidth = 3.dp)
                } else {
                    IconTile(if (granted != null) Icons.Rounded.VerifiedUser else Icons.Rounded.Security, tone, size = 40.dp)
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (granted != null) {
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RootTile(
                        Icons.Rounded.Extension, "Modules",
                        if (modules.loaded) "${modules.modules.size} installed" else "…",
                        Accent.Purple.tone(), onModules,
                    )
                    modules.lsposed?.let { lsp ->
                        RootTile(Icons.Rounded.Layers, "LSPosed", "${lsp.modules.size} modules", Accent.Teal.tone(), onLsposed)
                    }
                    RootTile(
                        Icons.Rounded.AdminPanelSettings, manager?.label ?: "Manager",
                        if (manager != null) "Open" else "Link app",
                        Accent.Amber.tone(), onOpenManager,
                    )
                }
            } else if (!checking) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    if (manager != null) {
                        TextButton(onClick = onOpenManager) { Text("Open ${manager.label}", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    } else if (state is RootState.NotGranted && !state.suPresent) {
                        TextButton(onClick = onHide) { Text("Hide") }
                    }
                    Button(onClick = onGrant) { Text("Grant") }
                }
            }
        }
    }
}

@Composable
private fun RowScope.RootTile(icon: ImageVector, title: String, subtitle: String, tone: Tone, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.weight(1f),
    ) {
        Column(Modifier.padding(14.dp)) {
            IconTile(icon, tone, size = 36.dp)
            Spacer(Modifier.height(10.dp))
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AccessCard(onAllow: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
    ) {
        Column(Modifier.padding(20.dp)) {
            Text("Allow access to your files", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(6.dp))
            Text(
                "Trydent Files needs “All files access” to browse and manage everything on your storage.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(14.dp))
            Button(onClick = onAllow) { Text("Allow") }
        }
    }
}
