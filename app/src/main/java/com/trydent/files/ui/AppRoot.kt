package com.trydent.files.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import android.view.HapticFeedbackConstants
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.VerticalSplit
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.currentWindowDpSize
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItem
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuite
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.derivedStateOf
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import androidx.navigation3.ui.NavDisplay
import androidx.compose.ui.draw.shadow
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.rememberNavigationEventDispatcherOwner
import com.trydent.files.BuildConfig
import com.trydent.files.DebugBridge
import com.trydent.files.AppStart
import com.trydent.files.core.vfs.LocalFileSystem
import com.trydent.files.core.search.SearchExclusions
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.ops.OpProgress
import com.trydent.files.core.root.RootDialog
import com.trydent.files.core.util.Format
import com.trydent.files.ui.apk.ApkCleanupScreen
import com.trydent.files.ui.storagemap.StorageMapScreen
import com.trydent.files.ui.apk.ApkVersionsScreen
import com.trydent.files.ui.modzip.ModuleZipCleanupScreen
import com.trydent.files.ui.modzip.ModuleZipVersionsScreen
import com.trydent.files.ui.browser.BrowserScreen
import com.trydent.files.ui.pdf.PdfViewerScreen
import com.trydent.files.ui.category.AppLogFilesScreen
import com.trydent.files.ui.category.AppLogsScreen
import com.trydent.files.ui.category.CategoryScreen
import com.trydent.files.ui.category.CustomCategoryScreen
import com.trydent.files.ui.home.HomeScreen
import com.trydent.files.ui.network.NetworkScreen
import com.trydent.files.ui.root.LsposedScreen
import com.trydent.files.ui.root.RootDialogsHost
import com.trydent.files.ui.root.RootModulesScreen
import com.trydent.files.ui.search.SearchScreen
import com.trydent.files.ui.settings.SettingsScreen
import com.trydent.files.ui.settings.DefaultAppsScreen
import com.trydent.files.ui.components.SearchExclusionsScreen
import com.trydent.files.ui.components.Tip
import com.trydent.files.ui.components.TipIconButton
import com.trydent.files.ui.audio.AudioPlayerHost
import com.trydent.files.ui.components.DoneToastHost
import com.trydent.files.ui.components.DoneToastState
import com.trydent.files.ui.audio.MiniPlayer
import com.trydent.files.ui.video.VideoPlayerHost
import com.trydent.files.core.video.debugVideo
import com.trydent.files.ui.viewer.PhotoViewerHost
import com.trydent.files.ui.text.TextEditorScreen
import com.trydent.files.ui.components.aboveKeyboard
import com.trydent.files.AppContainer
import com.trydent.files.core.settings.SortSpec
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.ui.components.sortFiles
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch

/** Debug: "view:<fsId>:<path>" opens a picture in the viewer, with its folder's other pictures, newest first. */
private suspend fun debugView(c: AppContainer, arg: String) {
    val loc = FsLocation(arg.substringBefore(':'), arg.substringAfter(':'))
    val folder = loc.parent ?: return
    runCatching {
        val items = sortFiles(c.fileSystems[folder].list(folder.path), SortSpec.DEFAULT, foldersFirst = false)
        c.viewer.open(items, items.firstOrNull { it.location == loc } ?: c.fileSystems[loc].stat(loc.path))
    }.onFailure { c.ops.message("view: ${it.message}") }
}

/** Debug: "audio:<fsId>:<path>" plays a file, with its folder's audio files as the queue; "audio:close" stops. */
private suspend fun debugAudio(c: AppContainer, arg: String) {
    val loc = FsLocation(arg.substringBefore(':'), arg.substringAfter(':'))
    val folder = loc.parent ?: return
    runCatching {
        val items = sortFiles(c.fileSystems[folder].list(folder.path), SortSpec.DEFAULT, foldersFirst = false)
        c.audio.open(c.fileSystems, items, items.firstOrNull { it.location == loc } ?: c.fileSystems[loc].stat(loc.path))
    }.onFailure { c.ops.message("audio: ${it.message}") }
}

/** The start folder, unless it's gone: a local folder that was deleted, or an account that was signed out. */
private fun startFolderToOpen(c: AppContainer, start: FsLocation?): FsLocation? = when {
    start == null -> null
    c.fileSystems.find(start.fsId) == null -> null
    start.fsId == LocalFileSystem.ID && !java.io.File(start.path).isDirectory -> null
    else -> start
}

/** Wide enough for two file panes side by side (an unfolded foldable, a tablet, a phone in landscape). */
private val DualPaneMinWidth = 800.dp

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun AppRoot() {
    val container = LocalAppContainer.current
    val settings by container.settings.settings.collectAsStateWithLifecycle()
    val primaryPath = container.storage.primaryPath
    // Wait for the stored settings (the splash screen covers this), so the start folder is known
    // before the first screen and there's no Home -> folder transition.
    if (!settings.loaded) return
    // Not lifecycle-bound: the reset happens while the app is stopped, so it is in place before it shows again.
    val generation by AppStart.generation.collectAsState()
    val nav = rememberSaveable(generation, saver = NavState.saver(primaryPath)) {
        NavState.initial(primaryPath, startFolderToOpen(container, settings.startFolder))
    }
    DisposableEffect(nav) {
        AppStart.atBrowseRoot = { nav.tab == Tab.Browse && nav.panes[nav.activePane].size == 1 }
        onDispose { AppStart.atBrowseRoot = { false } }
    }
    val snackbar = remember { SnackbarHostState() }
    val toast = remember { DoneToastState() }
    val progress by container.ops.progress.collectAsStateWithLifecycle()
    val holder = rememberSaveableStateHolder()
    val adaptive = currentWindowAdaptiveInfo()
    val windowWidth = currentWindowDpSize().width
    val wide = windowWidth >= DualPaneMinWidth
    var forceDual by remember { mutableStateOf(false) } // debug: try the layout on a narrow screen
    val dual = (wide && settings.dualPane || forceDual) && nav.tab == Tab.Browse
    SideEffect { nav.dual = dual }
    val active = remember(nav.activePane) { Navigator(nav, nav.activePane) }
    // The light tick a tab gives under the finger (Settings › Appearance › Navigation haptics).
    // The phone's own touch-feedback setting still has the last word.
    val view = LocalView.current
    val navTick = { if (settings.navHaptics) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
    val windowHeight = currentWindowDpSize().height
    // Short and wide (a phone on its side): a rail on the side keeps the little height for files.
    val short = windowHeight < 480.dp
    val suiteType = if (short && windowWidth >= 600.dp) NavigationSuiteType.WideNavigationRailCollapsed
    else NavigationSuiteScaffoldDefaults.navigationSuiteType(adaptive)
    // A full-window overlay (the photo viewer, the audio player) takes Back before the screens do.
    val viewerOpen = container.viewer.session != null || container.audio.expanded || container.video.active
    val scope = rememberCoroutineScope()
    val isRail = suiteType != NavigationSuiteType.NavigationBar &&
        suiteType != NavigationSuiteType.ShortNavigationBarCompact &&
        suiteType != NavigationSuiteType.ShortNavigationBarMedium

    LaunchedEffect(Unit) {
        container.ops.messages.collect { snackbar.showSnackbar(it) }
    }
    LaunchedEffect(Unit) {
        container.ops.done.collect { toast.show(it) }
    }
    // Back from the root manager: check whether the app was allowed there.
    LifecycleResumeEffect(Unit) {
        container.rootAccess.onResume()
        onPauseOrDispose { }
    }

    if (BuildConfig.DEBUG) {
        DisposableEffect(active) {
            DebugBridge.handler = { cmd ->
                when (cmd) {
                    "rootdialog:notfound" -> container.rootAccess.showDialog(RootDialog.ManagerNotFound)
                    "rootdialog:link" -> container.rootAccess.showDialog(RootDialog.Link(openAfter = false))
                    "rootdialog:none" -> container.rootAccess.showDialog(null)
                    "index:reset" -> container.settings.resetSearchIndex()
                    "dual:force" -> forceDual = true
                    "dual:auto" -> forceDual = false
                    // "start:<fsId>:<path>" sets the folder to open at start, "start:" clears it; "startreset" acts as if the user backed out.
                    "startreset" -> if (settings.startFolder != null) AppStart.reset()
                    "viewer:close" -> container.viewer.close()
                    "audio:close" -> container.audio.close()
                    else -> if (cmd.startsWith("view:")) scope.launch { debugView(container, cmd.removePrefix("view:")) }
                    else if (cmd.startsWith("homestyle:")) {
                        com.trydent.files.core.settings.StorageCardStyle.entries
                            .firstOrNull { it.name.equals(cmd.removePrefix("homestyle:"), ignoreCase = true) }
                            ?.let(container.settings::setStorageCardStyle)
                    }
                    else if (cmd.startsWith("done:")) container.ops.done(cmd.removePrefix("done:"))
                    else if (cmd.startsWith("msg:")) container.ops.message(cmd.removePrefix("msg:"))
                    else if (cmd.startsWith("audio:")) scope.launch { debugAudio(container, cmd.removePrefix("audio:")) }
                    else if (cmd.startsWith("video-quiet:")) scope.launch { debugVideo(container, cmd.removePrefix("video-quiet:"), quiet = true) }
                    else if (cmd.startsWith("video:")) scope.launch { debugVideo(container, cmd.removePrefix("video:")) }
                    else if (cmd.startsWith("backup:")) scope.launch {
                        // "backup:export:<file>" / "backup:import:<file>"
                        val (what, path) = cmd.removePrefix("backup:").let { it.substringBefore(':') to it.substringAfter(':') }
                        val uri = android.net.Uri.fromFile(java.io.File(path))
                        runCatching {
                            if (what == "export") container.backup.export(uri)
                            else container.backup.import(container.backup.read(uri).first)
                        }.onSuccess { container.ops.message("Debug backup $what done") }
                            .onFailure { container.ops.message("Debug backup $what failed: ${it.message}") }
                    }
                    else if (cmd.startsWith("start:")) container.settings.setStartFolder(SearchExclusions.decode(cmd.removePrefix("start:")))
                    else active.debugCommand(cmd, nav)
                }
            }
            onDispose { DebugBridge.handler = null }
        }
    }

    val cornerHost = remember { CornerFabHost() }
    // The browser's button goes in the rail's bottom corner when the tabs leave room for it: a short
    // window stacks them from the top, and an estimate of their height says whether they'd reach it.
    val density = LocalDensity.current
    val sys = WindowInsets.systemBars
    val tabsBottom = if (short) with(density) { sys.getTop(this).toDp() } + 72.dp * (Tab.entries.size + 1)
    else (windowHeight + 72.dp * Tab.entries.size) / 2
    val fabTop = windowHeight - with(density) { sys.getBottom(this).toDp() } - 16.dp - 56.dp
    val cornerFab = if (isRail && tabsBottom + 8.dp <= fabTop) cornerHost else null
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalCornerFabHost provides cornerFab) {
        NavFrame(
            type = suiteType,
            cornerFab = cornerFab,
            rail = isRail,
            items = {
                Tab.entries.forEach { t ->
                    NavigationSuiteItem(
                        selected = t == nav.tab,
                        onClick = { navTick(); active.selectTab(t) },
                        icon = { Icon(if (t == nav.tab) t.selectedIcon else t.icon, contentDescription = null) },
                        label = { Text(t.label) },
                        navigationSuiteType = suiteType,
                    )
                }
            },
            // On a rail the tabs sit mid-height, in thumb reach on the big unfolded screen. A short
            // window (a phone on its side) has no room to center below the search button, so there
            // the tabs follow it.
            itemArrangement = if (short) Arrangement.Top else Arrangement.Center,
            railHeader = {
                if (isRail) RailActions(
                    onSearch = { navTick(); active.search() },
                    // Short windows: the toggle doesn't fit; Settings has it.
                    dualAvailable = wide && !short && nav.tab == Tab.Browse,
                    dual = settings.dualPane,
                    onToggleDual = { container.settings.setDualPane(!settings.dualPane) },
                )
            },
        ) {
            Box(Modifier.fillMaxSize()) {
                AnimatedContent(
                    targetState = nav.tab,
                    transitionSpec = {
                        (fadeIn(tween(210, delayMillis = 60)) + scaleIn(tween(270, delayMillis = 60), initialScale = 0.96f)) togetherWith
                            fadeOut(tween(90))
                    },
                    label = "tab",
                ) { tab ->
                    holder.SaveableStateProvider(tab.name) {
                        if (tab == Tab.Browse) BrowsePanes(nav, dual, viewerOpen, railAtEnd = isRail, onClosePane = {
                            forceDual = false
                            container.settings.setDualPane(false)
                        })
                        else Pane(nav, tab, pane = nav.activePane, backEnabled = !viewerOpen)
                    }
                }
                Column(
                    // Above the keyboard too, or messages from the text editor would hide behind it.
                    Modifier.align(Alignment.BottomCenter).aboveKeyboard().padding(horizontal = 12.dp).widthIn(max = 640.dp),
                ) {
                    AnimatedVisibility(
                        visible = progress != null,
                        enter = slideInVertically { it } + fadeIn(),
                        exit = slideOutVertically { it } + fadeOut(),
                    ) {
                        progress?.let { ProgressCard(it, onCancel = container.ops::cancel) }
                    }
                    SnackbarHost(snackbar)
                    // Not under a full-window player, which shows its own.
                    if (!viewerOpen) DoneToastHost(toast, Modifier.align(Alignment.CenterHorizontally))
                }
            }
        }

        }

        // Over everything, the rail and the second pane included.
        AudioPlayerHost(onShowInFolder = { track ->
            container.audio.expanded = false
            active.reveal(track)
        })
        PhotoViewerHost(snackbar, toast, onShowInFolder = { picture ->
            container.viewer.close()
            active.reveal(picture)
        })
        VideoPlayerHost(onShowInFolder = { video ->
            container.video.close()
            active.reveal(video)
        })
        // Over the audio and video players, which cover the main one. The photo viewer has its own.
        if (container.viewer.session == null && (container.audio.expanded || container.video.active)) {
            DoneToastHost(
                toast,
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 88.dp),
            )
        }
    }

    BackHandler(enabled = !viewerOpen && nav.tab != Tab.Browse && nav.stack(nav.tab, 0).size == 1) {
        active.selectTab(Tab.Browse)
    }

    RootDialogsHost()
}

/** The bar the tabs sit in when folded, above the system's own inset (Material's short navigation bar). */
private val BarHeight = 64.dp

/**
 * The tabs and the screens. Folded, the tabs are a bar along the bottom; on a window that gets a
 * rail (unfolded), they're a rail down the right side, under the right thumb. The screens keep
 * one slot either way, so folding and unfolding keeps their state. They're clipped to their own
 * area, so a page sliding in or out never passes over the tabs.
 */
@Composable
private fun NavFrame(
    type: NavigationSuiteType,
    cornerFab: CornerFabHost?,
    rail: Boolean,
    items: @Composable () -> Unit,
    itemArrangement: Arrangement.Vertical,
    railHeader: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val direction = LocalLayoutDirection.current
    // NavigationSuite's rail always pads for the start edge's insets. Laid out mirrored it takes
    // the end edge's instead; what's inside it goes back to the normal direction.
    val mirrored = if (direction == LayoutDirection.Ltr) LayoutDirection.Rtl else LayoutDirection.Ltr
    // The insets the tabs take care of, so the screens don't pad for them again.
    val bottomInset = WindowInsets.systemBars.getBottom(LocalDensity.current)
    val covered = if (rail) WindowInsets.systemBars.only(WindowInsetsSides.End)
    else WindowInsets.systemBars.only(WindowInsetsSides.Bottom).add(WindowInsets(bottom = BarHeight))
    Surface(
        Modifier.fillMaxSize(),
        color = NavigationSuiteScaffoldDefaults.containerColor,
        contentColor = NavigationSuiteScaffoldDefaults.contentColor,
    ) {
        Layout(
            contents = listOf(
                {
                    CompositionLocalProvider(LocalLayoutDirection provides if (rail) mirrored else direction) {
                        NavigationSuite(
                            navigationSuiteType = type,
                            verticalArrangement = itemArrangement,
                            primaryActionContent = { CompositionLocalProvider(LocalLayoutDirection provides direction, railHeader) },
                            content = { CompositionLocalProvider(LocalLayoutDirection provides direction, items) },
                        )
                    }
                },
                {
                    // The mini player sits under the screens, so they get shorter instead of covered.
                    // On a rail it also takes the navigation bar's inset, which the screens then skip.
                    val audio = LocalAppContainer.current.audio
                    val miniInsets = if (rail) WindowInsets.systemBars.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
                    else WindowInsets(0)
                    Column(Modifier.consumeWindowInsets(covered).clipToBounds()) {
                        Box(
                            Modifier.weight(1f).fillMaxWidth().clipToBounds().then(
                                if (rail && audio.active) Modifier.consumeWindowInsets(WindowInsets.systemBars.only(WindowInsetsSides.Bottom))
                                else Modifier,
                            ),
                        ) { content() }
                        MiniPlayer(miniInsets)
                    }
                },
                { if (rail) cornerFab?.content?.let { f -> AnimatedContent(f, label = "corner fab") { it() } } },
            ),
            modifier = Modifier.fillMaxSize(),
        ) { (tabs, screens, corner), c ->
            val w = c.maxWidth
            val h = c.maxHeight
            val bar = tabs.first().measure(c.copy(minWidth = 0, minHeight = 0))
            if (rail) {
                val body = screens.first().measure(Constraints.fixed((w - bar.width).coerceAtLeast(0), h))
                // The button sits at the bottom of the rail, centred on it; it opens up and to the left.
                // Not when the tabs (stacked from the top on a short window) would reach it.
                val fabSize = 56.dp.roundToPx()
                val bottomY = h - bottomInset - 16.dp.roundToPx()
                val fab = if (cornerFab != null) corner.firstOrNull()?.measure(
                    Constraints(maxWidth = (w - bar.width / 2 + fabSize / 2).coerceAtLeast(0), maxHeight = bottomY.coerceAtLeast(0)),
                ) else null
                layout(w, h) {
                    body.placeRelative(0, 0)
                    bar.placeRelative(w - bar.width, 0)
                    fab?.place(w - bar.width / 2 + fabSize / 2 - fab.width, bottomY - fab.height)
                }
            } else {
                val body = screens.first().measure(Constraints.fixed(w, (h - bar.height).coerceAtLeast(0)))
                layout(w, h) {
                    body.placeRelative(0, 0)
                    bar.placeRelative(0, h - bar.height)
                }
            }
        }
    }
}

@Composable
private fun RailActions(onSearch: () -> Unit, dualAvailable: Boolean, dual: Boolean, onToggleDual: () -> Unit) {
    // The rail's header slot keeps to one side: span the collapsed rail's width so the button
    // centers over the tab icons.
    Column(Modifier.width(96.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Tip("Search") { FloatingActionButton(onClick = onSearch) { Icon(Icons.Rounded.Search, "Search") } }
        if (dualAvailable) {
            Spacer(Modifier.height(8.dp))
            TipIconButton(
                if (dual) Icons.Rounded.ViewAgenda else Icons.Rounded.VerticalSplit,
                if (dual) "One pane" else "Two panes",
                onClick = onToggleDual,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A pane settles no narrower than this share of the room. */
private const val MinSplit = 0.3f
/** Let go of the divider this close to an edge (as a share of the room) and that pane closes. */
private const val CloseAt = 0.15f
/** A flick toward an edge at this many room widths per second closes the pane from anywhere past [MinSplit]. */
private const val FlingClose = 1.5f
private val PaneGap = 12.dp
private val HandleTouch = 32.dp

/**
 * The Browse tab: one pane, or two side by side. Each pane is composed at a fixed spot whether
 * or not the other is showing, so folding and unfolding the phone keeps both panes' places.
 * The divider between them drags; pulled (or flicked) to an edge, it closes the pane it covers
 * and the other one carries on alone. Turning two panes back on slides the second one in.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
private fun BrowsePanes(nav: NavState, dual: Boolean, viewerOpen: Boolean, railAtEnd: Boolean, onClosePane: () -> Unit) {
    val holder = rememberSaveableStateHolder()
    var split by rememberSaveable { mutableFloatStateOf(0.5f) }
    var originX by remember { mutableFloatStateOf(0f) }
    val hinges = currentWindowAdaptiveInfo().windowPosture.hingeList
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    // Where the divider sits, as pane 0's share of the room. Follows the finger while dragging.
    val pos = remember { Animatable(split) }
    var drag by remember { mutableStateOf<Float?>(null) }
    var closing by remember { mutableStateOf(false) }
    // While the second pane slides in: where the divider ends up, so both panes lay out once, at their final widths.
    var settling by remember { mutableStateOf<Float?>(null) }
    val seen = remember { BooleanArray(2) } // [placed once, was showing two panes]
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .then(
                // Two panes keep clear of the system bars and get a margin from the screen's edges
                // (the rail beside them has room of its own).
                if (dual) Modifier
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.Horizontal))
                    .padding(top = 4.dp, bottom = 8.dp, start = 8.dp, end = if (railAtEnd) 0.dp else 8.dp)
                else Modifier,
            )
            // Where the panes start: the hinge's position is in window coordinates.
            .onGloballyPositioned { originX = it.positionInWindow().x },
    ) {
        val gapPx = with(density) { PaneGap.toPx() }
        // The width the two panes share: all of it but the gap between them.
        val room = (with(density) { maxWidth.toPx() } - gapPx).coerceAtLeast(1f)
        // Half-open like a book: split exactly at the hinge so nothing sits in the fold.
        val hinge = hinges.firstOrNull { it.isVertical && (it.isSeparating || it.isOccluding) }
        val target = hinge?.let { ((it.bounds.center.x - originX - gapPx / 2) / room).coerceIn(0.25f, 0.75f) } ?: split

        // While one pane shows, the divider waits at the edge the other one will come in from.
        LaunchedEffect(dual, target, if (dual) -1 else nav.activePane) {
            val placed = seen[0]; val wasDual = seen[1]
            seen[0] = true; seen[1] = dual
            when {
                !dual -> {
                    if (closing) { closing = false; split = 0.5f }
                    pos.snapTo(if (nav.activePane == 0) 1f else 0f)
                }
                !placed -> pos.snapTo(target)
                // The pane that wasn't showing slides in from its side. It gets a couple of frames to
                // compose first (off screen, at its final width), so the slide doesn't stutter.
                !wasDual -> try {
                    settling = target
                    withFrameNanos { }; withFrameNanos { }
                    pos.animateTo(target, spring(stiffness = Spring.StiffnessMediumLow))
                } finally {
                    settling = null
                }
                drag == null && !closing -> pos.animateTo(target)
            }
        }

        val shown = (drag ?: pos.value).coerceIn(0f, 1f)
        fun armedAt(f: Float?) = f != null && (f < CloseAt || f > 1f - CloseAt)
        // Pane 0 or 1 about to close (or closing), else -1.
        val closingPane = when {
            !dual || !(drag != null || closing) -> -1
            shown < CloseAt -> 0
            shown > 1f - CloseAt -> 1
            else -> -1
        }

        Row(Modifier.fillMaxSize()) {
            for (pane in 0..1) {
                val visible = dual || nav.activePane == pane
                if (visible) {
                    val share = if (pane == 0) shown else 1f - shown
                    val isActive = nav.activePane == pane
                    val border by animateFloatAsState(if (dual && isActive) 1f else 0f, label = "active")
                    // Squeezed past its narrowest, a pane dims; its content keeps that width and slides under the edge.
                    val squeeze = if (dual && settling == null) ((MinSplit - share) / MinSplit).coerceIn(0f, 1f) else 0f
                    val fixed = settling?.let { ((if (pane == 0) it else 1f - it) * room).toInt() }
                    Box(
                        Modifier
                            .weight(if (dual) share.coerceAtLeast(0.0001f) else 1f)
                            .fillMaxHeight()
                            .then(
                                if (dual) Modifier
                                    .clip(RoundedCornerShape(24.dp))
                                    .border(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f * border), RoundedCornerShape(24.dp))
                                else Modifier,
                            )
                            .pointerInput(pane) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                    if (nav.activePane != pane) nav.activePane = pane
                                }
                            },
                    ) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .then(if (dual) Modifier.paneWidth(fixed, (room * MinSplit).toInt(), alignEnd = pinEnd(pane, staying = fixed != null && isActive)) else Modifier)
                                .graphicsLayer { alpha = 1f - 0.5f * squeeze },
                        ) {
                            holder.SaveableStateProvider("pane$pane") {
                                Pane(nav, Tab.Browse, pane, backEnabled = isActive && !viewerOpen, cornerPane = railAtEnd && pane == (if (dual) 1 else nav.activePane))
                            }
                        }
                        CloseBadge(visible = closingPane == pane, Modifier.align(Alignment.Center))
                    }
                }
                if (pane == 0 && dual) PaneHandle(visible = hinge == null, armed = closingPane >= 0)
            }
        }

        // The touch target is wider than the gap it sits in, so the divider is easy to catch.
        if (dual && hinge == null) {
            val half = with(density) { HandleTouch.toPx() } / 2
            Box(
                Modifier
                    .offset { IntOffset((room * shown + gapPx / 2 - half).roundToInt(), 0) }
                    .width(HandleTouch)
                    .fillMaxHeight()
                    .draggable(
                        state = rememberDraggableState { dx ->
                            val before = drag
                            val now = ((before ?: pos.value) + dx / room).coerceIn(0f, 1f)
                            drag = now
                            if (armedAt(now) != armedAt(before)) {
                                haptics.performHapticFeedback(
                                    if (armedAt(now)) HapticFeedbackType.GestureThresholdActivate else HapticFeedbackType.SegmentTick,
                                )
                            }
                        },
                        orientation = Orientation.Horizontal,
                        onDragStarted = { pos.stop(); drag = pos.value },
                        onDragStopped = { velocity ->
                            val at = drag ?: return@draggable
                            val v = velocity / room
                            pos.snapTo(at)
                            drag = null
                            val toStart = at < CloseAt || (v < -FlingClose && at < MinSplit)
                            val toEnd = at > 1f - CloseAt || (v > FlingClose && at > 1f - MinSplit)
                            if (toStart || toEnd) {
                                closing = true
                                pos.animateTo(if (toStart) 0f else 1f, spring(stiffness = Spring.StiffnessMedium), initialVelocity = v)
                                haptics.performHapticFeedback(HapticFeedbackType.GestureEnd)
                                // The pane that's left takes over (and the back gesture with it).
                                nav.activePane = if (toStart) 1 else 0
                                onClosePane()
                            } else {
                                split = at.coerceIn(MinSplit, 1f - MinSplit)
                                pos.animateTo(split, spring(stiffness = Spring.StiffnessMediumLow), initialVelocity = v)
                            }
                        },
                    )
                    .pointerInput(Unit) { detectTapGestures(onDoubleTap = { split = 0.5f }) },
            )
        }
    }
}

/**
 * Whether a pane's content keeps to its right side while the pane's width changes. Normally it
 * keeps to the divider's side, so a squeezed pane slides under the screen edge and a pane coming
 * in follows the divider. While the other pane slides in, the one already showing ([staying])
 * keeps to its outer side: it goes straight to its final place and the newcomer fills the gap.
 */
private fun pinEnd(pane: Int, staying: Boolean) = if (staying) pane == 1 else pane == 0

/**
 * Lays a pane's content out [fixedPx] wide, or at least [minPx] wide, clipped and pinned to one
 * side, rather than reflowing it on every frame of a resize.
 */
private fun Modifier.paneWidth(fixedPx: Int?, minPx: Int, alignEnd: Boolean) = clipToBounds().layout { measurable, c ->
    val w = c.maxWidth
    val inner = fixedPx ?: maxOf(w, minPx)
    val p = measurable.measure(c.copy(minWidth = inner, maxWidth = inner))
    layout(w, p.height) { p.place(if (alignEnd) w - inner else 0, 0) }
}

/** Shows on a pane that closes when the divider is let go. */
@Composable
private fun CloseBadge(visible: Boolean, modifier: Modifier) {
    AnimatedVisibility(visible, modifier, enter = fadeIn() + scaleIn(initialScale = 0.6f), exit = fadeOut()) {
        Box(
            Modifier.size(48.dp).clip(CircleShape).background(MaterialTheme.colorScheme.inverseSurface),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Close, "Close this pane", tint = MaterialTheme.colorScheme.inverseOnSurface) }
    }
}

@Composable
private fun PaneHandle(visible: Boolean, armed: Boolean) {
    val color by animateColorAsState(
        if (armed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, label = "handle",
    )
    val height by animateDpAsState(if (armed) 72.dp else 48.dp, label = "handleHeight")
    Box(Modifier.width(PaneGap).fillMaxHeight(), contentAlignment = Alignment.Center) {
        if (visible) Box(
            Modifier
                .size(width = 4.dp, height = height)
                .clip(RoundedCornerShape(50))
                .background(color),
        )
    }
}

/** One NavDisplay: a Browse pane, or another tab. Only the active pane takes the back gesture. */
@Composable
private fun Pane(nav: NavState, tab: Tab, pane: Int, backEnabled: Boolean, cornerPane: Boolean = false) {
    val navigator = remember(nav, pane) { Navigator(nav, pane) }
    val backOwner = rememberNavigationEventDispatcherOwner(enabled = backEnabled)
    val motionScope = rememberCoroutineScope()
    val motion = remember { PaneMotion(motionScope) }
    CompositionLocalProvider(
        LocalNavigator provides navigator,
        LocalNavigationEventDispatcherOwner provides backOwner,
        LocalPaneMotion provides motion,
    ) {
        NavDisplay(
            backStack = nav.stack(tab, pane),
            onBack = { navigator.back() },
            entryDecorators = listOf(
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator(),
            ),
            // By the slide's kind, not by which of these NavDisplay asked: see PaneMotion.begin.
            transitionSpec = { NavTransitions.selfDriven(motion.begin(SlideKind.Push, initialState.key, targetState.key)) },
            popTransitionSpec = { NavTransitions.selfDriven(motion.begin(SlideKind.Pop, initialState.key, targetState.key)) },
            predictivePopTransitionSpec = { edge ->
                motion.begin(SlideKind.Gesture, initialState.key, targetState.key)
                NavTransitions.predictivePop(this, edge)
            },
            entryProvider = entryProvider {
                entry<Route.Home> { ScreenFrame { HomeScreen() } }
                entry<Route.Browse> { r ->
                    // The corner button belongs to the top screen of the pane beside the rail.
                    val top = nav.stack(tab, pane).lastOrNull() == r
                    ScreenFrame { CornerFabScope(owns = cornerPane && top) { BrowserScreen(r.location) } }
                }
                entry<Route.CategoryList> { ScreenFrame { CategoryScreen(it.category) } }
                entry<Route.CustomCategoryList> { ScreenFrame { CustomCategoryScreen(it.id) } }
                entry<Route.Network> { ScreenFrame { NetworkScreen() } }
                entry<Route.Settings> { ScreenFrame { SettingsScreen() } }
                entry<Route.RootModules> { ScreenFrame { RootModulesScreen() } }
                entry<Route.Lsposed> { ScreenFrame { LsposedScreen() } }
                entry<Route.Search> { ScreenFrame { SearchScreen(it.origin) } }
                entry<Route.TextEditor> { ScreenFrame { TextEditorScreen(it.location) } }
                entry<Route.DefaultApps> { ScreenFrame { DefaultAppsScreen() } }
                entry<Route.SearchExclusions> { ScreenFrame { SearchExclusionsScreen() } }
                entry<Route.PdfViewer> { ScreenFrame { PdfViewerScreen(it.location) } }
                entry<Route.ApkVersions> { ScreenFrame { ApkVersionsScreen(it.location) } }
                entry<Route.ApkCleanup> { ScreenFrame { ApkCleanupScreen() } }
                entry<Route.ModuleZipVersions> { ScreenFrame { ModuleZipVersionsScreen(it.location) } }
                entry<Route.ModuleZips> { ScreenFrame { ModuleZipCleanupScreen() } }
                entry<Route.StorageMap> { ScreenFrame { StorageMapScreen() } }
                entry<Route.AppLogs> { ScreenFrame { AppLogsScreen() } }
                entry<Route.AppLogFiles> { ScreenFrame { AppLogFilesScreen(it.pkg) } }
            },
        )
    }
}

/**
 * A screen in a pane. While it slides in or out it is a card: rounded corners and a soft shadow on
 * the edge that leads, so the page reads as lifted above the one underneath.
 *
 * Opening a screen and going back with a button, the screens move themselves (see
 * [NavTransitions]): the one coming into view starts the [Slide] once it has been drawn, and the
 * one going away follows the same progress. Until then both hold still, so however long the new
 * screen takes to put together comes before the motion instead of out of it.
 */
@Composable
private fun ScreenFrame(content: @Composable () -> Unit) {
    val transition = LocalNavAnimatedContentScope.current.transition
    val motion = LocalPaneMotion.current
    val going = transition.targetState == EnterExitState.PostExit
    val coming = transition.targetState == EnterExitState.Visible && transition.currentState != EnterExitState.Visible
    // The change of screen this one is part of, picked up as it starts coming or going, and kept
    // until the next, so the motion plays out even if NavDisplay is done with the screen first.
    val followed = remember { Followed() }
    val role = if (going) false else if (coming) true else null
    if (role != followed.role) {
        followed.role = role
        if (role != null) {
            followed.slide = motion.current
            followed.coming = role
        }
    }
    // Back at rest, a screen that was going away isn't moved any more: NavDisplay can put it back
    // in place without a slide (when it turns back to a screen it hadn't finished leaving).
    val slide = followed.slide?.takeIf { role != null || followed.coming }
    val comingIn = followed.coming
    val own = slide != null && slide.kind != SlideKind.Gesture
    val sliding by remember(slide) { derivedStateOf { slide != null && slide.progress.value < 1f } }
    if (own) {
        // Keeps both screens with NavDisplay until the motion is over (it starts only once the new
        // screen is drawn). Once it is, the targets change and the animation snaps to them, which
        // ends NavDisplay's transition then and there. (A different value for each state: a screen
        // turned back before it was in view goes from PreEnter to PostExit, and with nothing to
        // animate NavDisplay would drop it at once.)
        val done = !sliding
        transition.animateFloat({ if (done) snap() else tween(slide.kind.durationMs + HoldMaxMs) }, label = "hold") { s ->
            when (s) {
                EnterExitState.PreEnter -> -1f
                EnterExitState.Visible -> if (done) 0.5f else 0f
                EnterExitState.PostExit -> if (done) 2f else 1f
            }
        }
        if (comingIn) LaunchedEffect(slide) {
            withFrameNanos { } // drawn once
            motion.start(slide)
        }
    }
    val moving = if (own) sliding else transition.currentState != transition.targetState || transition.isRunning
    // Either way: a screen turned back as it came in would otherwise put its listing together
    // just as it starts to slide back out.
    val held = if (own) sliding else coming || going
    val shape = RoundedCornerShape(if (moving) 28.dp else 0.dp)
    Box(
        Modifier
            .fillMaxSize()
            .then(
                if (own) Modifier.graphicsLayer {
                    val p = slide.progress.value
                    val w = size.width
                    when (slide.kind) {
                        SlideKind.Push -> if (comingIn) translationX = w * (1f - p) else {
                            translationX = -w / NavTransitions.PARALLAX * p
                            alpha = 1f - 0.3f * p
                        }
                        SlideKind.Pop -> if (comingIn) {
                            translationX = -w / NavTransitions.PARALLAX * (1f - p)
                            alpha = 0.7f + 0.3f * p
                        } else translationX = w * p
                        SlideKind.Gesture -> {}
                    }
                } else Modifier,
            )
            .then(if (moving) Modifier.shadow(16.dp, shape, clip = true) else Modifier)
            .background(MaterialTheme.colorScheme.background)
    ) { CompositionLocalProvider(LocalSliding provides held, content) }
}

/** What a [ScreenFrame] follows: [slide], as the screen [coming] into view or going; [role] is what it is doing now. */
private class Followed {
    var role: Boolean? = null
    var slide: Slide? = null
    var coming = false
}

/**
 * The longest a slide keeps both screens with NavDisplay beyond its motion, for the new screen to
 * be put together and drawn first. It normally lets go as soon as the motion is over; this is in
 * case the motion never gets to start.
 */
private const val HoldMaxMs = 1500

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ProgressCard(p: OpProgress, onCancel: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = MaterialTheme.shapes.large,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
    ) {
        Column(Modifier.padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(p.title, style = MaterialTheme.typography.titleSmall)
                    val detail = buildString {
                        if (p.bytesTotal > 0) append("${Format.size(p.bytesDone)} of ${Format.size(p.bytesTotal)}")
                        else if (p.filesTotal > 0) append("${p.filesDone} of ${p.filesTotal}")
                        if (p.currentName.isNotEmpty()) append(" · ${p.currentName}")
                    }
                    if (detail.isNotEmpty()) {
                        Text(
                            detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                TipIconButton(Icons.Rounded.Close, "Cancel", onClick = onCancel)
            }
            Spacer(Modifier.height(6.dp))
            val f = p.fraction
            if (f != null) {
                LinearWavyProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth().padding(end = 12.dp))
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(end = 12.dp))
            }
        }
    }
}
