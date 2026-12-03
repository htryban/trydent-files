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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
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
import androidx.compose.material3.IconButton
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
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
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
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.ops.OpProgress
import com.trydent.files.core.root.RootDialog
import com.trydent.files.core.util.Format
import com.trydent.files.ui.browser.BrowserScreen
import com.trydent.files.ui.category.CategoryScreen
import com.trydent.files.ui.home.HomeScreen
import com.trydent.files.ui.network.NetworkScreen
import com.trydent.files.ui.root.LsposedScreen
import com.trydent.files.ui.root.RootDialogsHost
import com.trydent.files.ui.root.RootModulesScreen
import com.trydent.files.ui.search.SearchScreen
import com.trydent.files.ui.settings.SettingsScreen

/** Wide enough for two file panes side by side (an unfolded foldable, a tablet, a phone in landscape). */
private val DualPaneMinWidth = 800.dp

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun AppRoot() {
    val container = LocalAppContainer.current
    val settings by container.settings.settings.collectAsStateWithLifecycle()
    val primaryPath = container.storage.primaryPath
    val nav = rememberSaveable(saver = NavState.saver(primaryPath)) { NavState.initial(primaryPath) }
    val snackbar = remember { SnackbarHostState() }
    val progress by container.ops.progress.collectAsStateWithLifecycle()
    val holder = rememberSaveableStateHolder()
    val adaptive = currentWindowAdaptiveInfo()
    val windowWidth = currentWindowDpSize().width
    val wide = windowWidth >= DualPaneMinWidth
    var forceDual by remember { mutableStateOf(false) } // debug: try the layout on a narrow screen
    val dual = (wide && settings.dualPane || forceDual) && nav.tab == Tab.Browse
    SideEffect { nav.dual = dual }
    val active = remember(nav.activePane) { Navigator(nav, nav.activePane) }
    val windowHeight = currentWindowDpSize().height
    // Short and wide (a phone on its side): a rail on the side keeps the little height for files.
    val short = windowHeight < 480.dp
    val suiteType = if (short && windowWidth >= 600.dp) NavigationSuiteType.WideNavigationRailCollapsed
    else NavigationSuiteScaffoldDefaults.navigationSuiteType(adaptive)
    val isRail = suiteType != NavigationSuiteType.NavigationBar &&
        suiteType != NavigationSuiteType.ShortNavigationBarCompact &&
        suiteType != NavigationSuiteType.ShortNavigationBarMedium

    LaunchedEffect(Unit) {
        container.ops.messages.collect { snackbar.showSnackbar(it) }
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
                    else -> active.debugCommand(cmd, nav)
                }
            }
            onDispose { DebugBridge.handler = null }
        }
    }

    NavigationSuiteScaffold(
        navigationItems = {
            Tab.entries.forEach { t ->
                NavigationSuiteItem(
                    selected = t == nav.tab,
                    onClick = { active.selectTab(t) },
                    icon = { Icon(if (t == nav.tab) t.selectedIcon else t.icon, contentDescription = null) },
                    label = { Text(t.label) },
                    navigationSuiteType = suiteType,
                )
            }
        },
        navigationSuiteType = suiteType,
        // On a rail the tabs sit mid-height, in thumb reach on the big unfolded screen. A short
        // window (a phone on its side) has no room to center below the search button, so there
        // the tabs follow it.
        navigationItemVerticalArrangement = if (short) Arrangement.Top else Arrangement.Center,
        primaryActionContent = {
            if (isRail) RailActions(
                onSearch = { active.search() },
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
                    if (tab == Tab.Browse) BrowsePanes(nav, dual, onClosePane = {
                        forceDual = false
                        container.settings.setDualPane(false)
                    })
                    else Pane(nav, tab, pane = nav.activePane, backEnabled = true)
                }
            }
            Column(
                Modifier.align(Alignment.BottomCenter).padding(horizontal = 12.dp).widthIn(max = 640.dp),
            ) {
                AnimatedVisibility(
                    visible = progress != null,
                    enter = slideInVertically { it } + fadeIn(),
                    exit = slideOutVertically { it } + fadeOut(),
                ) {
                    progress?.let { ProgressCard(it, onCancel = container.ops::cancel) }
                }
                SnackbarHost(snackbar)
            }
        }
    }

    BackHandler(enabled = nav.tab != Tab.Browse && nav.stack(nav.tab, 0).size == 1) {
        active.selectTab(Tab.Browse)
    }

    RootDialogsHost()
}

@Composable
private fun RailActions(onSearch: () -> Unit, dualAvailable: Boolean, dual: Boolean, onToggleDual: () -> Unit) {
    // The rail's header slot is start-aligned: span the collapsed rail's width so the button
    // centers over the tab icons.
    Column(Modifier.width(96.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        FloatingActionButton(onClick = onSearch) { Icon(Icons.Rounded.Search, "Search") }
        if (dualAvailable) {
            Spacer(Modifier.height(8.dp))
            IconButton(onClick = onToggleDual) {
                Icon(
                    if (dual) Icons.Rounded.ViewAgenda else Icons.Rounded.VerticalSplit,
                    if (dual) "One pane" else "Two panes",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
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
private fun BrowsePanes(nav: NavState, dual: Boolean, onClosePane: () -> Unit) {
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
    val endInset = WindowInsets.safeDrawing.only(WindowInsetsSides.End).getRight(density, LocalLayoutDirection.current)
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .then(if (dual) Modifier.background(MaterialTheme.colorScheme.surfaceContainer) else Modifier)
            .onGloballyPositioned { originX = it.positionInWindow().x },
    ) {
        val gapPx = with(density) { PaneGap.toPx() }
        // The width the two panes share: the box less the end inset, the end padding and the gap.
        val room = (with(density) { maxWidth.toPx() - 8.dp.toPx() } - endInset - gapPx).coerceAtLeast(1f)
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

        Row(
            Modifier
                .fillMaxSize()
                .then(
                    if (dual) Modifier
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End))
                        .padding(top = 4.dp, bottom = 8.dp, end = 8.dp)
                    else Modifier,
                ),
        ) {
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
                                Pane(nav, Tab.Browse, pane, backEnabled = isActive)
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
private fun Pane(nav: NavState, tab: Tab, pane: Int, backEnabled: Boolean) {
    val navigator = remember(nav, pane) { Navigator(nav, pane) }
    val backOwner = rememberNavigationEventDispatcherOwner(enabled = backEnabled)
    CompositionLocalProvider(
        LocalNavigator provides navigator,
        LocalNavigationEventDispatcherOwner provides backOwner,
    ) {
        NavDisplay(
            backStack = nav.stack(tab, pane),
            onBack = { navigator.back() },
            entryDecorators = listOf(
                rememberSaveableStateHolderNavEntryDecorator(),
                rememberViewModelStoreNavEntryDecorator(),
            ),
            transitionSpec = NavTransitions.push,
            popTransitionSpec = NavTransitions.pop,
            predictivePopTransitionSpec = NavTransitions.predictivePop,
            entryProvider = entryProvider {
                entry<Route.Home> { ScreenFrame { HomeScreen() } }
                entry<Route.Browse> { ScreenFrame { BrowserScreen(it.location) } }
                entry<Route.CategoryList> { ScreenFrame { CategoryScreen(it.category) } }
                entry<Route.Network> { ScreenFrame { NetworkScreen() } }
                entry<Route.Settings> { ScreenFrame { SettingsScreen() } }
                entry<Route.RootModules> { ScreenFrame { RootModulesScreen() } }
                entry<Route.Lsposed> { ScreenFrame { LsposedScreen() } }
                entry<Route.Search> { ScreenFrame { SearchScreen(it.origin) } }
            },
        )
    }
}

/**
 * While a screen slides in or out it is a card: rounded corners and a soft shadow on the edge
 * that leads, so the page reads as lifted above the one underneath.
 */
@Composable
private fun ScreenFrame(content: @Composable () -> Unit) {
    val transition = LocalNavAnimatedContentScope.current.transition
    val moving = transition.currentState != transition.targetState || transition.isRunning
    val shape = RoundedCornerShape(if (moving) 28.dp else 0.dp)
    Box(
        Modifier
            .fillMaxSize()
            .then(if (moving) Modifier.shadow(16.dp, shape, clip = true) else Modifier)
            .background(MaterialTheme.colorScheme.background),
    ) { content() }
}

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
                IconButton(onClick = onCancel) { Icon(Icons.Rounded.Close, contentDescription = "Cancel") }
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
