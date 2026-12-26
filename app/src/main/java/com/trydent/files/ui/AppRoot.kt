package com.trydent.files.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.layoutId
import com.trydent.files.ui.panes.PaneMenu
import com.trydent.files.ui.panes.PairNameDialog
import com.trydent.files.ui.panes.currentPair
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
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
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
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffoldDefaults
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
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
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CloseFullscreen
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
import com.trydent.files.ui.autobackup.BackupDeepLink
import com.trydent.files.ui.autobackup.BackupEditorScreen
import com.trydent.files.ui.autobackup.BackupHistoryScreen
import com.trydent.files.ui.autobackup.BackupsScreen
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
import com.trydent.files.ui.components.InterruptedCard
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
/** On a phone on its side the panes may be narrower: it's the only way there to have two. */
private val DualPaneMinWidthShort = 680.dp
/** Shorter than this, a window has no height to spare (a phone on its side). */
private val ShortHeight = 480.dp
/** Shorter than this, the side dock puts its buttons two to a row, or they push the tabs off its end. */
private val CompactDockHeight = 640.dp

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun AppRoot(startAt: FsLocation? = null) {
    val container = LocalAppContainer.current
    val windowId = LocalWindowId.current
    val second = windowId == AppWindows.SECOND
    val inUse = AppWindows.isActive(windowId)
    val settings by container.settings.settings.collectAsStateWithLifecycle()
    val primaryPath = container.storage.primaryPath
    // Wait for the stored settings (the splash screen covers this), so the start folder is known
    // before the first screen and there's no Home -> folder transition.
    if (!settings.loaded) return
    // Not lifecycle-bound: the reset happens while the app is stopped, so it is in place before it shows again.
    val starts by AppStart.generation.collectAsState()
    val generation = if (second) 0 else starts
    val nav = rememberSaveable(generation, saver = NavState.saver(primaryPath)) {
        NavState.initial(primaryPath, startFolderToOpen(container, if (second) startAt else settings.startFolder))
    }
    DisposableEffect(nav) {
        AppWindows.attach(windowId, nav)
        if (!second) AppStart.atBrowseRoot = { nav.tab == Tab.Browse && nav.panes[nav.activePane].size == 1 }
        onDispose {
            AppWindows.detach(windowId, nav)
            if (!second) AppStart.atBrowseRoot = { false }
        }
    }
    val snackbar = remember { SnackbarHostState() }
    val toast = remember { DoneToastState() }
    val progress by container.ops.progress.collectAsStateWithLifecycle()
    val interrupted by container.ops.interrupted.collectAsStateWithLifecycle()
    val askBattery by container.ops.batteryAsk.collectAsStateWithLifecycle()
    if (askBattery && inUse) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { container.ops.answerBattery(false) },
            title = { Text("Keep long transfers running?") },
            text = { Text("Android or the phone's battery manager can stop the app during a long transfer in the background. Let Trydent Files run without battery restrictions?") },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { container.ops.answerBattery(true) }) { Text("Allow") } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { container.ops.answerBattery(false) }) { Text("Not now") } },
        )
    }
    val conflict by container.ops.conflict.collectAsStateWithLifecycle()
    conflict?.takeIf { inUse }?.let { c ->
        val one = c.names.size == 1
        val folders = c.names.size - c.replaceable
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { container.ops.answerConflict(null) },
            title = { Text(if (one) "“${c.names[0]}” is already there" else "${c.names.size} items are already there") },
            text = {
                Text(buildString {
                    if (one) append("${c.where} already has an item with this name.")
                    else {
                        append("${c.where} already has items with these names: ")
                        append(c.names.take(3).joinToString(", ") { "“$it”" })
                        if (c.names.size > 3) append(" and ${c.names.size - 3} more")
                        append(".")
                    }
                    if (c.replaceable > 0) append(" Replacing can't be undone.")
                    if (folders > 0) append(if (one) " Folders aren't replaced: the new one gets its own name." else " Folders aren't replaced: new ones get their own name.")
                })
            },
            // Four choices don't fit in a row: one under the other, the way Material stacks long actions.
            confirmButton = {
                androidx.compose.foundation.layout.Column(horizontalAlignment = androidx.compose.ui.Alignment.End) {
                    if (c.replaceable > 0) androidx.compose.material3.TextButton(onClick = { container.ops.answerConflict(com.trydent.files.core.ops.ConflictChoice.Replace) }) {
                        Text(if (one) "Replace" else "Replace files", color = androidx.compose.material3.MaterialTheme.colorScheme.error)
                    }
                    androidx.compose.material3.TextButton(onClick = { container.ops.answerConflict(com.trydent.files.core.ops.ConflictChoice.KeepBoth) }) { Text("Keep both") }
                    androidx.compose.material3.TextButton(onClick = { container.ops.answerConflict(com.trydent.files.core.ops.ConflictChoice.Skip) }) { Text(if (one) "Skip" else "Skip these") }
                    androidx.compose.material3.TextButton(onClick = { container.ops.answerConflict(null) }) { Text("Cancel") }
                }
            },
        )
    }
    val holder = rememberSaveableStateHolder()
    val adaptive = currentWindowAdaptiveInfo()
    val windowWidth = currentWindowDpSize().width
    val windowHeight = currentWindowDpSize().height
    // Short and wide (a phone on its side): a rail on the side keeps the little height for files.
    val short = windowHeight < ShortHeight
    val wide = windowWidth >= if (short) DualPaneMinWidthShort else DualPaneMinWidth
    var forceDual by remember { mutableStateOf(false) } // debug: try the layout on a narrow screen
    // With a window on each screen, each has its own split, one pane to begin with: the other screen is the other pane.
    val linked = second || AppWindows.secondOpen
    LaunchedEffect(linked) { if (!linked) nav.ownSplit = false }
    val wantsDual = if (linked) nav.ownSplit else settings.dualPane
    fun setDual(on: Boolean) { if (linked) nav.ownSplit = on else container.settings.setDualPane(on) }
    val otherWindow = AppWindows.otherThan(windowId)
    SideEffect { nav.otherWindow = otherWindow }
    val dual = (wide && wantsDual || forceDual) && nav.tab == Tab.Browse
    SideEffect { nav.dual = dual }
    val active = remember(nav.activePane) { Navigator(nav, nav.activePane) }
    // The light tick a tab gives under the finger (Settings › Appearance › Navigation haptics).
    // The phone's own touch-feedback setting still has the last word.
    val view = LocalView.current
    val navTick = { if (settings.navHaptics) view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
    val suiteType = if (short && windowWidth >= 600.dp) NavigationSuiteType.WideNavigationRailCollapsed
    else NavigationSuiteScaffoldDefaults.navigationSuiteType(adaptive)
    // A full-window overlay (the photo viewer, the audio player) takes Back before the screens do.
    // A viewer window opened from another app owns the players meanwhile (see ViewerActivity).
    // With two windows, only one shows them.
    val external = com.trydent.files.ExternalViewing.count > 0 || !AppWindows.ownsPlayers(windowId)
    val viewerOpen = !external && (container.viewer.session != null || container.audio.expanded || container.video.active)
    val scope = rememberCoroutineScope()
    val activity = androidx.activity.compose.LocalActivity.current
    val otherDisplay = rememberOtherDisplay(activity)
    val isRail = suiteType != NavigationSuiteType.NavigationBar &&
        suiteType != NavigationSuiteType.ShortNavigationBarCompact &&
        suiteType != NavigationSuiteType.ShortNavigationBarMedium

    LaunchedEffect(Unit) {
        container.ops.messages.collect { if (AppWindows.isActive(windowId)) snackbar.showSnackbar(it) }
    }
    LaunchedEffect(Unit) {
        container.ops.done.collect { if (AppWindows.isActive(windowId)) toast.show(it) }
    }
    // A message with an Undo button (after a move to the trash).
    LaunchedEffect(Unit) {
        container.ops.undo.collect { offer ->
            if (!AppWindows.isActive(windowId)) return@collect
            snackbar.currentSnackbarData?.dismiss()
            if (snackbar.showSnackbar(offer.text, offer.label, withDismissAction = true) == androidx.compose.material3.SnackbarResult.ActionPerformed) offer.run()
        }
    }
    // A backup notification was tapped (MainActivity): Backups, then that backup's history.
    val openBackup by BackupDeepLink.planId.collectAsState()
    LaunchedEffect(openBackup, active) {
        val id = openBackup?.takeIf { !second } ?: return@LaunchedEffect
        BackupDeepLink.planId.value = null
        if (nav.backupsTab) active.openBackups()
        else {
            if (active.tab != Tab.Browse) active.selectTab(Tab.Browse)
            active.push(Route.Backups)
        }
        // A running backup's notification opens it live; the others its history.
        val a = container.backups.status.value[id]?.activity
        val running = a is com.trydent.files.core.autobackup.PlanActivity.Preparing ||
            a is com.trydent.files.core.autobackup.PlanActivity.Scanning || a is com.trydent.files.core.autobackup.PlanActivity.Copying
        active.push(if (running) Route.BackupRunning(id) else Route.BackupHistory(id))
    }
    // The live logs notification was tapped (MainActivity).
    val openLiveLogs by com.trydent.files.ui.livelog.LiveLogDeepLink.open.collectAsState()
    LaunchedEffect(openLiveLogs, active) {
        if (!openLiveLogs || second) return@LaunchedEffect
        com.trydent.files.ui.livelog.LiveLogDeepLink.open.value = false
        if (active.tab != Tab.Browse) active.selectTab(Tab.Browse)
        if (active.top != Route.LiveLogs) active.push(Route.LiveLogs)
    }
    // "Show in folder" from a viewer window opened by another app (MainActivity passes the request on).
    val show by com.trydent.files.ShowRequest.pending.collectAsState()
    LaunchedEffect(show) {
        val req = show?.takeIf { !second } ?: return@LaunchedEffect
        com.trydent.files.ShowRequest.pending.value = null
        if (active.tab != Tab.Browse) active.selectTab(Tab.Browse)
        if (req.folder) active.browse(req.location) else active.reveal(req.location)
    }
    // Back from the root manager: check whether the app was allowed there.
    LifecycleResumeEffect(Unit) {
        container.rootAccess.onResume()
        onPauseOrDispose { }
    }

    if (BuildConfig.DEBUG && second) {
        DisposableEffect(active) {
            DebugBridge.second = { active.debugCommand(it, nav) }
            onDispose { DebugBridge.second = null }
        }
    }
    if (BuildConfig.DEBUG && !second) {
        DisposableEffect(active) {
            DebugBridge.handler = { cmd ->
                when (cmd) {
                    "rootdialog:notfound" -> container.rootAccess.showDialog(RootDialog.ManagerNotFound)
                    "rootdialog:link" -> container.rootAccess.showDialog(RootDialog.Link(openAfter = false))
                    "rootdialog:none" -> container.rootAccess.showDialog(null)
                    "index:reset" -> container.settings.resetSearchIndex()
                    "tailscale:on" -> com.trydent.files.core.net.Tailscale.connect()
                    "tailscale:off" -> com.trydent.files.core.net.Tailscale.disconnect()
                    "routes" -> com.trydent.files.core.net.NetRoutes.describe(container.network.connections.value).let {
                        android.util.Log.i("TFRoutes", it)
                        container.ops.message(it)
                    }
                    "dual:force" -> forceDual = true
                    "dual:auto" -> forceDual = false
                    "second" -> activity?.let { a -> AppWindows.otherDisplay(a, AppWindows.displayOf(a))?.let { AppWindows.openSecond(a, it) } }
                    "second:close" -> AppWindows.closeSecond()
                    // "start:<fsId>:<path>" sets the folder to open at start, "start:" clears it; "startreset" acts as if the user backed out.
                    "startreset" -> if (settings.startFolder != null) AppStart.reset()
                    "viewer:close" -> container.viewer.close()
                    "viewer:edit" -> com.trydent.files.ui.viewer.EditorDebug.openCurrent?.invoke()
                    "audio:close" -> container.audio.close()
                    "info:open" -> com.trydent.files.ui.viewer.InfoPanelDebug.commands.tryEmit(true)
                    "info:close" -> com.trydent.files.ui.viewer.InfoPanelDebug.commands.tryEmit(false)
                    // "xfer:<fsId>|<path>|<destFsId>|<destFolder>" copies one item there as a background transfer.
                    // "displays:<id>,<id>": the only displays the second window may use.
                    else -> if (cmd.startsWith("displays:")) AppWindows.debugDisplays = cmd.removePrefix("displays:").split(',').mapNotNull { it.toIntOrNull() }.toSet().ifEmpty { null }
                    else if (cmd.startsWith("xfer:")) scope.launch {
                        val (fsId, path, destFs, destPath) = cmd.removePrefix("xfer:").split('|')
                        val item = runCatching { container.fileSystems.find(fsId)!!.stat(path) }.getOrNull() ?: return@launch
                        container.ops.transfer(listOf(item), com.trydent.files.core.vfs.FsLocation(destFs, destPath), move = false)
                    }
                    else if (cmd.startsWith("view:")) scope.launch { debugView(container, cmd.removePrefix("view:")) }
                    else if (cmd.startsWith("edit:")) com.trydent.files.ui.viewer.EditorDebug.command?.invoke(cmd.removePrefix("edit:"))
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
                    else if (cmd == "opsjournal") {
                        val j = container.ops.debugJournal()
                        android.util.Log.i("TFTransfer", "journal: $j")
                        container.ops.message("journal: ${j ?: "none"}")
                    }
                    // Debug: "netdrop:<seconds>" makes remote copy reads and writes fail as a lost connection.
                    else if (cmd.startsWith("netdrop:")) container.ops.debugNetDrop(cmd.removePrefix("netdrop:").toIntOrNull() ?: 30)
                    else if (cmd == "battery") container.ops.message("battery: ${container.ops.debugBattery()}")
                    else if (cmd.startsWith("opsresume:")) container.ops.resume(cmd.removePrefix("opsresume:"))
                    else if (cmd.startsWith("copy:") || cmd.startsWith("move:")) scope.launch {
                        // "copy:<srcFsId>:<srcPath>|<dstFsId>:<dstPath>" copies one item into a folder ("move:" moves it).
                        val (a, b) = cmd.substringAfter(':').split('|')
                        // Network ids hold a colon too ("smb:<id>"): split where the path starts.
                        val src = com.trydent.files.core.search.SearchExclusions.decode(a)
                        val dst = com.trydent.files.core.search.SearchExclusions.decode(b)
                        runCatching { container.ops.transfer(listOf(container.fileSystems[src!!].stat(src.path)), dst!!, move = cmd.startsWith("move:")) }
                            .onFailure { container.ops.message("${cmd.substringBefore(':')}: ${it.message}") }
                    }
                    else if (cmd.startsWith("bkrun:")) container.backups.runNow(cmd.removePrefix("bkrun:"))
                    else if (cmd.startsWith("bkcancel:")) container.backups.cancel(cmd.removePrefix("bkcancel:"))
                    else if (cmd == "bkenv") container.backups.refreshEnvironment()
                    else if (cmd.startsWith("start:")) container.settings.setStartFolder(SearchExclusions.decode(cmd.removePrefix("start:")))
                    else active.debugCommand(cmd, nav)
                }
            }
            onDispose { DebugBridge.handler = null }
        }
    }

    // The Backups tab: the user's choice, else shown once there is a backup.
    val backupPlans by container.backups.plans.collectAsStateWithLifecycle()
    val showBackupsTab = settings.backupsTab ?: backupPlans.isNotEmpty()
    SideEffect { nav.backupsTab = showBackupsTab }
    LaunchedEffect(showBackupsTab) { if (!showBackupsTab && nav.tab == Tab.Backups) nav.tab = Tab.Browse }
    val tabs = Tab.entries.filter { it != Tab.Backups || showBackupsTab }

    val cornerHost = remember { CornerFabHost() }
    // Unfolded, the tabs dock down the side or across the top (the dock's button); a short window keeps them on the side.
    val dockSide = settings.dockSide || short
    // The browser's button goes in the dock's bottom corner when it's on the side and the tabs leave
    // room for it: a short window stacks them from the top, and an estimate of their height says whether they'd reach it.
    val density = LocalDensity.current
    val sys = WindowInsets.systemBars
    val tabsHeight = 68.dp * tabs.size
    val underButtons = with(density) { sys.getTop(this).toDp() } + 8.dp + 48.dp * 3 + 16.dp + tabsHeight
    val compactDock = windowHeight < CompactDockHeight
    val tabsBottom = when {
        short -> underButtons
        compactDock -> maxOf(underButtons, (windowHeight + tabsHeight) / 2)
        else -> (windowHeight + tabsHeight) / 2
    }
    val fabTop = windowHeight - with(density) { sys.getBottom(this).toDp() } - 20.dp - 56.dp
    val cornerFab = if (isRail && dockSide && tabsBottom + 8.dp <= fabTop) cornerHost else null
    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(
            LocalCornerFabHost provides cornerFab,
            com.trydent.files.ui.LocalSnackbarShowing provides (snackbar.currentSnackbarData != null),
            com.trydent.files.ui.components.LocalDockOnTop provides (isRail && !dockSide),
        ) {
        NavFrame(
            rail = isRail,
            side = dockSide,
            cornerFab = cornerFab,
            tabs = tabs,
            selected = nav.tab,
            onSelect = { t -> navTick(); active.selectTab(t) },
            actions = buildList {
                add(DockAction(Icons.Rounded.Search, "Search") { navTick(); active.search() })
                // Off Browse it only keeps its place.
                if (wide) add(
                    DockAction(
                        if (wantsDual) Icons.Rounded.ViewAgenda else Icons.Rounded.VerticalSplit,
                        if (wantsDual) "One pane" else "Two panes",
                        shown = nav.tab == Tab.Browse,
                    ) { setDual(!wantsDual) },
                )
                if (second) add(DockAction(Icons.Rounded.CloseFullscreen, "Close this window") { AppWindows.closeSecond() })
                else if (AppWindows.secondOpen) add(DockAction(Icons.Rounded.CloseFullscreen, "Close the window on the other screen") { AppWindows.closeSecond() })
                else if (otherDisplay != null && activity != null) add(
                    DockAction(Icons.AutoMirrored.Rounded.OpenInNew, "Open on the other screen too") {
                        if (!AppWindows.openSecond(activity, otherDisplay)) container.ops.message("The other screen doesn't take a second window")
                    },
                )
            },
            // A short window (a phone on its side) has no height to spare for a pill across the top.
            compact = compactDock,
            onToggle = if (short) null else ({ navTick(); container.settings.setDockSide(!settings.dockSide) }),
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
                        if (tab == Tab.Browse) BrowsePanes(nav, dual, viewerOpen, railAtEnd = isRail && dockSide, onClosePane = {
                            forceDual = false
                            setDual(false)
                        })
                        else Pane(nav, tab, pane = nav.activePane, backEnabled = !viewerOpen)
                    }
                }
                Column(
                    // Above the keyboard too, or messages from the text editor would hide behind it.
                    Modifier.align(Alignment.BottomCenter).aboveKeyboard().then(
                        // Folded, the screens run on under the dock: messages stay above it.
                        if (com.trydent.files.ui.components.LocalBottomOverlay.current > 0.dp)
                            Modifier.navigationBarsPadding().padding(bottom = com.trydent.files.ui.components.LocalBottomOverlay.current)
                        else Modifier,
                    ).padding(horizontal = 12.dp).widthIn(max = 640.dp),
                ) {
                    AnimatedVisibility(
                        // Not over the transfer's own screen, which shows all of it.
                        visible = progress != null && active.top != Route.TransferRunning,
                        enter = slideInVertically { it } + fadeIn(),
                        exit = slideOutVertically { it } + fadeOut(),
                    ) {
                        progress?.let {
                            ProgressCard(it, onCancel = container.ops::cancel, onOpen = {
                                if (active.top != Route.TransferRunning) active.push(Route.TransferRunning)
                            })
                        }
                    }
                    AnimatedVisibility(
                        visible = progress == null && interrupted != null,
                        enter = slideInVertically { it } + fadeIn(),
                        exit = slideOutVertically { it } + fadeOut(),
                    ) {
                        interrupted?.let { InterruptedCard(it, onAct = container.ops::resume) }
                    }
                    SnackbarHost(snackbar)
                    // Not under a full-window player, which shows its own.
                    if (!viewerOpen) DoneToastHost(toast, Modifier.align(Alignment.CenterHorizontally))
                }
            }
        }

        }

        // Over everything, the rail and the second pane included.
        if (!external) AudioPlayerHost(onShowInFolder = { track ->
            container.audio.expanded = false
            active.reveal(track)
        })
        if (!external) PhotoViewerHost(snackbar, toast, onShowInFolder = { picture ->
            container.viewer.close()
            active.reveal(picture)
        })
        if (!external) VideoPlayerHost(onShowInFolder = { video ->
            container.video.close()
            active.reveal(video)
        })
        // Over the audio and video players, which cover the main one. The photo viewer has its own.
        if (!external && container.viewer.session == null && (container.audio.expanded || container.video.active)) {
            DoneToastHost(
                toast,
                Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 88.dp),
            )
        }
    }

    BackHandler(enabled = !viewerOpen && nav.tab != Tab.Browse && nav.stack(nav.tab, 0).size == 1) {
        active.selectTab(Tab.Browse)
    }

    if (inUse) RootDialogsHost()
    com.trydent.files.ui.apk.InstalledApkHost(show = inUse)
}

/**
 * The tabs and the screens. Folded, the tabs are a floating pill along the bottom; on a window that
 * gets a rail (unfolded), they're a dock that is either a pill across the top or a card down the
 * right side, under the right thumb, and the dock's own button moves it between the two (see
 * [WideDock]). The screens keep one slot either way, so folding, unfolding and moving the dock keep
 * their state. They're clipped to their own area, so a page sliding in or out never passes over the
 * tabs. They jump to their new room at once when the dock moves; the dock travels over them.
 */
@Composable
private fun NavFrame(
    rail: Boolean,
    side: Boolean,
    cornerFab: CornerFabHost?,
    tabs: List<Tab>,
    selected: Tab,
    onSelect: (Tab) -> Unit,
    actions: List<DockAction>,
    compact: Boolean,
    onToggle: (() -> Unit)?,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val sys = WindowInsets.systemBars
    val topInset = sys.getTop(density)
    val bottomInset = sys.getBottom(density)
    val navBarDp = with(density) { bottomInset.toDp() }
    val bottomRoom = Dock.bottomRoom(navBarDp)
    val rightInset = sys.getRight(density, LayoutDirection.Ltr)
    val onSide = !rail || side
    // 0 = across the top, 1 = down the side. Springs between them; folding or unfolding just sets it.
    val move = remember { Animatable(if (onSide) 1f else 0f) }
    LaunchedEffect(side) { if (rail) move.animateTo(if (side) 1f else 0f, Dock.motion()) }
    LaunchedEffect(rail) { move.snapTo(if (onSide) 1f else 0f) }
    // The screens as drawn, for the dock to frost while it moves over them.
    val screensLayer = rememberGraphicsLayer()
    var screensOrigin by remember { mutableStateOf(IntOffset.Zero) }
    // The insets the tabs take care of, so the screens don't pad for them again.
    // Folded, the screens run on under the dock (their lists pad for it, see LocalBottomOverlay),
    // unless the mini player is up: it sits above the dock, and the screens above it.
    val audioUp = LocalAppContainer.current.audio.active
    val underDock = !rail && !audioUp
    val covered = when {
        underDock -> WindowInsets(0)
        !rail -> WindowInsets.systemBars.only(WindowInsetsSides.Bottom).add(WindowInsets(bottom = bottomRoom))
        side -> WindowInsets.systemBars.only(WindowInsetsSides.End)
        else -> WindowInsets.systemBars.only(WindowInsetsSides.Top)
    }
    Surface(
        Modifier.fillMaxSize(),
        color = NavigationSuiteScaffoldDefaults.containerColor,
        contentColor = NavigationSuiteScaffoldDefaults.contentColor,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val w = constraints.maxWidth
            val h = constraints.maxHeight
            val margin = with(density) { Dock.Margin.roundToPx() }
            val card = with(density) {
                IntRect(w - rightInset - margin - Dock.CardWidth.roundToPx(), topInset + margin, w - rightInset - margin, h - bottomInset - margin)
            }
            Layout(
                contents = listOf(
                    {
                        // The mini player sits under the screens, so they get shorter instead of covered.
                        // On a rail it also takes the navigation bar's inset, which the screens then skip.
                        val audio = LocalAppContainer.current.audio
                        val miniInsets = if (rail) WindowInsets.systemBars.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
                        else WindowInsets(0)
                        Column(
                            Modifier
                                .consumeWindowInsets(covered)
                                .clipToBounds()
                                .drawWithContent {
                                    screensLayer.record { this@drawWithContent.drawContent() }
                                    drawLayer(screensLayer)
                                },
                        ) {
                            Box(
                                Modifier.weight(1f).fillMaxWidth().clipToBounds().then(
                                    if (rail && audio.active) Modifier.consumeWindowInsets(WindowInsets.systemBars.only(WindowInsetsSides.Bottom))
                                    else Modifier,
                                ),
                            ) {
                                CompositionLocalProvider(
                                    com.trydent.files.ui.components.LocalBottomOverlay provides if (underDock) bottomRoom else 0.dp,
                                    content = content,
                                )
                            }
                            MiniPlayer(miniInsets)
                        }
                    },
                    {
                        if (rail) WideDock(
                            progress = { move.value },
                            side = side,
                            tabs = tabs,
                            selected = selected,
                            onSelect = onSelect,
                            actions = actions,
                            compact = compact,
                            onToggle = onToggle,
                            card = card,
                            pillTop = topInset + margin,
                            backdrop = screensLayer,
                            backdropOrigin = { screensOrigin },
                        ) else BottomDock(tabs, selected, onSelect)
                    },
                    { if (rail && side) cornerFab?.content?.let { f -> AnimatedContent(f, label = "corner fab") { it() } } },
                ),
                modifier = Modifier.fillMaxSize(),
            ) { (screens, dock, corner), c ->
                when {
                    !rail -> {
                        val room = if (underDock) 0 else bottomInset + bottomRoom.roundToPx()
                        val body = screens.first().measure(Constraints.fixed(w, (h - room).coerceAtLeast(0)))
                        val bar = dock.first().measure(c.copy(minWidth = 0, minHeight = 0))
                        layout(w, h) {
                            screensOrigin = IntOffset.Zero
                            body.placeRelative(0, 0)
                            bar.place((w - bar.width) / 2, h - Dock.bottomGap(navBarDp).roundToPx() - bar.height)
                        }
                    }
                    else -> {
                        val bodyTop = if (side) 0 else topInset + margin + Dock.PillHeight.roundToPx() + 4.dp.roundToPx()
                        val bodyW = if (side) (card.left - margin).coerceAtLeast(0) else w
                        val body = screens.first().measure(Constraints.fixed(bodyW, (h - bodyTop).coerceAtLeast(0)))
                        val bar = dock.first().measure(Constraints.fixed(w, h))
                        // The button sits at the bottom of the card, centred on it; it opens up and to the left.
                        // Not when the tabs (stacked from the top on a short window) would reach it.
                        val fabSize = 56.dp.roundToPx()
                        val bottomY = card.bottom - 12.dp.roundToPx()
                        val centerX = card.left + card.width / 2
                        val fab = if (cornerFab != null && side) corner.firstOrNull()?.measure(
                            Constraints(maxWidth = (centerX + fabSize / 2).coerceAtLeast(0), maxHeight = bottomY.coerceAtLeast(0)),
                        ) else null
                        layout(w, h) {
                            screensOrigin = IntOffset(0, bodyTop)
                            body.place(0, bodyTop)
                            bar.place(0, 0)
                            fab?.place(centerX + fabSize / 2 - fab.width, bottomY - fab.height)
                        }
                    }
                }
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
 * The Browse tab: one pane, or two side by side (or one above the other). Each pane is composed at
 * a fixed spot whether or not the other is showing, so folding and unfolding the phone keeps both
 * panes' places. The divider between them drags; pulled (or flicked) to an edge, it closes the
 * pane it covers and the other one carries on alone. Turning two panes back on slides the second
 * one in. A tap on the divider opens a small menu (swap, direction, save the pair to Home).
 *
 * Panes sit in two "slots", start (left, or top) and end. Which pane is in which slot, and the
 * direction, are layout decisions made in one custom Layout: the pane composables never move
 * between parents, so swapping or turning the split keeps their state. [split] and the divider
 * are in slot terms: the start slot's share of the room.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
private fun BrowsePanes(nav: NavState, dual: Boolean, viewerOpen: Boolean, railAtEnd: Boolean, onClosePane: () -> Unit) {
    val container = LocalAppContainer.current
    val settings by container.settings.settings.collectAsStateWithLifecycle()
    // One above the other, two panes on a phone on its side would be a few rows each.
    val short = currentWindowDpSize().height < ShortHeight
    val stacked = settings.paneStacked && !short
    // Local, so a swap shows in the frame it happens in; the stored value follows.
    var swapped by remember { mutableStateOf(settings.panesSwapped) }
    LaunchedEffect(settings.panesSwapped) { swapped = settings.panesSwapped }
    SideEffect { nav.stacked = stacked; nav.swapped = swapped }
    // Panes and slots trade places the same way.
    fun slotOf(pane: Int) = if (swapped) 1 - pane else pane
    val holder = rememberSaveableStateHolder()
    // Stored, so the divider stays where it was left when the app opens again.
    var split by rememberSaveable { mutableFloatStateOf(settings.paneSplit) }
    SideEffect { nav.splitShare = split }
    fun keepSplit() = container.settings.setPaneSplit(split)
    var origin by remember { mutableStateOf(Offset.Zero) }
    val hinges = currentWindowAdaptiveInfo().windowPosture.hingeList
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    // Where the divider sits, as the start slot's share of the room. Follows the finger while dragging.
    val pos = remember { Animatable(split) }
    var drag by remember { mutableStateOf<Float?>(null) }
    var closing by remember { mutableStateOf(false) }
    // While the second pane slides in: where the divider ends up, so both panes lay out once, at their final sizes.
    var settling by remember { mutableStateOf<Float?>(null) }
    val seen = remember { BooleanArray(2) } // [placed once, was showing two panes]
    var menuOpen by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    // A swap slides the panes past each other: [swapT] runs 0 to 1 from where they were.
    val swapT = remember { Animatable(1f) }
    var swapFromPos by remember { mutableFloatStateOf(0.5f) }
    var swapFromSwapped by remember { mutableStateOf(false) }
    val activeSlot = slotOf(nav.activePane)

    fun swapSides() {
        scope.launch {
            val from = pos.value
            pos.stop()
            swapFromPos = from; swapFromSwapped = swapped
            if (dual) swapT.snapTo(0f)
            pos.snapTo(1f - from)
            split = 1f - split
            keepSplit()
            swapped = !swapped
            container.settings.setPanesSwapped(swapped)
            if (dual) swapT.animateTo(1f, tween(340, easing = FastOutSlowInEasing))
        }
    }

    // A saved pair sets the divider and the order (the layout state is here).
    val request = nav.splitRequest
    LaunchedEffect(request) {
        request ?: return@LaunchedEffect
        nav.splitRequest = null
        swapT.snapTo(1f)
        swapped = request.swapped
        split = request.share
        keepSplit()
    }
    val command = nav.paneCommand
    LaunchedEffect(command) {
        when (command) {
            PaneCommand.Swap -> swapSides()
            PaneCommand.Menu -> if (dual) { menuOpen = true; haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) }
            null -> {}
        }
        nav.paneCommand = null
    }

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
            .onGloballyPositioned { origin = it.positionInWindow() },
    ) {
        val gapPx = with(density) { PaneGap.toPx() }
        // The room the two panes share along the divider's axis: all of it but the gap between them.
        val room = (with(density) { (if (stacked) maxHeight else maxWidth).toPx() } - gapPx).coerceAtLeast(1f)
        // Half-open like a book (or a tabletop, when stacked): split exactly at the hinge so nothing sits in the fold.
        val hinge = hinges.firstOrNull { (it.isVertical != stacked) && (it.isSeparating || it.isOccluding) }
        val target = hinge?.let {
            val at = if (stacked) it.bounds.center.y - origin.y else it.bounds.center.x - origin.x
            ((at - gapPx / 2) / room).coerceIn(0.25f, 0.75f)
        } ?: split
        val handleShown = dual && hinge == null
        // The menu belongs to a visible divider.
        LaunchedEffect(handleShown) { if (!handleShown) menuOpen = false }

        // While one pane shows, the divider waits at the edge the other one will come in from.
        LaunchedEffect(dual, target, if (dual) -1 else activeSlot) {
            val placed = seen[0]; val wasDual = seen[1]
            seen[0] = true; seen[1] = dual
            when {
                !dual -> {
                    if (closing) { closing = false; split = 0.5f; keepSplit() }
                    pos.snapTo(if (activeSlot == 0) 1f else 0f)
                }
                !placed -> pos.snapTo(target)
                // The pane that wasn't showing slides in from its side. It gets a couple of frames to
                // compose first (off screen, at its final size), so the slide doesn't stutter.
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
        // The slot (0 start, 1 end) about to close (or closing), else -1.
        val closingSlot = when {
            !dual || !(drag != null || closing) -> -1
            shown < CloseAt -> 0
            shown > 1f - CloseAt -> 1
            else -> -1
        }

        Layout(
            content = {
                for (pane in 0..1) key(pane) {
                    val visible = dual || nav.activePane == pane
                    if (visible) {
                        val slot = slotOf(pane)
                        val share = if (slot == 0) shown else 1f - shown
                        val isActive = nav.activePane == pane
                        val border by animateFloatAsState(if (dual && isActive) 1f else 0f, label = "active")
                        // Squeezed past its narrowest, a pane dims; its content keeps that size and slides under the edge.
                        val squeeze = if (dual && settling == null) ((MinSplit - share) / MinSplit).coerceIn(0f, 1f) else 0f
                        val fixed = settling?.let { ((if (slot == 0) it else 1f - it) * room).toInt() }
                        Box(
                            Modifier
                                .layoutId(pane)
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
                                    .then(
                                        if (dual) Modifier.paneExtent(
                                            fixed, (room * MinSplit).toInt(), alignEnd = pinEnd(slot, staying = fixed != null && isActive), vertical = stacked,
                                        ) else Modifier,
                                    )
                                    .graphicsLayer { alpha = 1f - 0.5f * squeeze },
                            ) {
                                holder.SaveableStateProvider("pane$pane") {
                                    // The corner button belongs to the active pane, so New and Paste act on the folder the user picked.
                                    Pane(nav, Tab.Browse, pane, backEnabled = isActive && !viewerOpen, cornerPane = railAtEnd && isActive)
                                }
                            }
                            CloseBadge(visible = closingSlot == slot, Modifier.align(Alignment.Center))
                        }
                    }
                }
                if (dual) PaneHandle(visible = hinge == null, armed = closingSlot >= 0, vertical = stacked, modifier = Modifier.layoutId("handle"))
            },
            modifier = Modifier.fillMaxSize(),
        ) { measurables, constraints ->
            val w = constraints.maxWidth
            val h = constraints.maxHeight
            val gap = gapPx.roundToInt()
            val roomPx = room.roundToInt()
            // Start and size along the divider's axis of a slot, for a divider at [at].
            fun startOf(slot: Int, at: Float) = if (!dual || slot == 0) 0 else (roomPx * at).roundToInt() + gap
            fun sizeOf(slot: Int, at: Float): Int {
                val first = (roomPx * at).roundToInt()
                return if (!dual) (if (stacked) h else w) else if (slot == 0) first else roomPx - first
            }
            val t = if (dual) swapT.value else 1f
            val placed = measurables.mapNotNull { m ->
                val id = m.layoutId
                if (id == "handle") {
                    val p = m.measure(if (stacked) Constraints.fixed(w, gap) else Constraints.fixed(gap, h))
                    val at = (roomPx * shown).roundToInt() + ((roomPx * swapFromPos).roundToInt() - (roomPx * shown).roundToInt()) * (1f - t)
                    p to at.roundToInt()
                } else {
                    val pane = id as Int
                    val slot = slotOf(pane)
                    val size = sizeOf(slot, shown)
                    val p = m.measure(if (stacked) Constraints.fixed(w, size) else Constraints.fixed(size, h))
                    val oldSlot = if (swapFromSwapped) 1 - pane else pane
                    val now = startOf(slot, shown)
                    val before = startOf(oldSlot, swapFromPos)
                    p to (before + (now - before) * t).roundToInt()
                }
            }
            layout(w, h) {
                placed.forEach { (p, at) -> if (stacked) p.place(0, at) else p.place(at, 0) }
            }
        }

        if (menuOpen) {
            // Taps outside close it. The divider's own touch strip sits above, so dragging it works.
            Box(
                Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onTap = { menuOpen = false }) },
            )
        }

        // The touch target is wider than the gap it sits in, so the divider is easy to catch.
        if (handleShown) {
            val half = with(density) { HandleTouch.toPx() } / 2
            Box(
                Modifier
                    .offset {
                        val at = (room * shown + gapPx / 2 - half).roundToInt()
                        if (stacked) IntOffset(0, at) else IntOffset(at, 0)
                    }
                    .then(if (stacked) Modifier.fillMaxWidth().height(HandleTouch) else Modifier.width(HandleTouch).fillMaxHeight())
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
                        orientation = if (stacked) Orientation.Vertical else Orientation.Horizontal,
                        onDragStarted = { menuOpen = false; pos.stop(); drag = pos.value },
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
                                nav.activePane = slotOf(if (toStart) 1 else 0)
                                onClosePane()
                            } else {
                                split = at.coerceIn(MinSplit, 1f - MinSplit)
                                keepSplit()
                                pos.animateTo(split, spring(stiffness = Spring.StiffnessMediumLow), initialVelocity = v)
                            }
                        },
                    )
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onDoubleTap = { menuOpen = false; split = 0.5f; keepSplit() },
                            onTap = {
                                menuOpen = !menuOpen
                                if (menuOpen) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            },
                        )
                    },
            )
        }

        if (menuOpen && handleShown) {
            // Centred on the divider, kept inside the panes' area.
            val centre = Offset(
                if (stacked) constraints.maxWidth / 2f else room * shown + gapPx / 2,
                if (stacked) room * shown + gapPx / 2 else constraints.maxHeight / 2f,
            )
            Layout(
                content = {
                    PaneMenu(
                        stacked = stacked,
                        onSwap = { menuOpen = false; swapSides() },
                        onDirection = if (short) null else ({ menuOpen = false; container.settings.setPaneStacked(!stacked) }),
                        onSave = { menuOpen = false; saving = true },
                    )
                },
                modifier = Modifier.fillMaxSize(),
            ) { ms, c ->
                val p = ms.first().measure(c.copy(minWidth = 0, minHeight = 0))
                layout(c.maxWidth, c.maxHeight) {
                    p.place(
                        (centre.x - p.width / 2f).roundToInt().coerceIn(0, (c.maxWidth - p.width).coerceAtLeast(0)),
                        (centre.y - p.height / 2f).roundToInt().coerceIn(0, (c.maxHeight - p.height).coerceAtLeast(0)),
                    )
                }
            }
        }
    }

    if (saving) {
        val initial = remember { nav.currentPair(null, container).name }
        PairNameDialog(
            title = "Save pair to Home",
            initial = initial,
            confirm = "Save",
            onConfirm = { name ->
                saving = false
                container.settings.savePanePair(nav.currentPair(name, container))
                container.ops.done("Saved to Home")
            },
            onDismiss = { saving = false },
        )
    }
}

/**
 * Whether a pane's content keeps to its end side while its size changes. Normally it keeps to the
 * divider's side, so a squeezed pane slides under the screen edge and a pane coming in follows the
 * divider. While the other pane slides in, the one already showing ([staying]) keeps to its outer
 * side: it goes straight to its final place and the newcomer fills the gap. [slot]: 0 start, 1 end.
 */
private fun pinEnd(slot: Int, staying: Boolean) = if (staying) slot == 1 else slot == 0

/**
 * Lays a pane's content out [fixedPx] long along the divider's axis, or at least [minPx] long,
 * clipped and pinned to one side, rather than reflowing it on every frame of a resize.
 */
private fun Modifier.paneExtent(fixedPx: Int?, minPx: Int, alignEnd: Boolean, vertical: Boolean) = clipToBounds().layout { measurable, c ->
    val w = c.maxWidth
    val h = c.maxHeight
    if (vertical) {
        val inner = fixedPx ?: maxOf(h, minPx)
        val p = measurable.measure(c.copy(minHeight = inner, maxHeight = inner))
        layout(w, h) { p.place(0, if (alignEnd) h - inner else 0) }
    } else {
        val inner = fixedPx ?: maxOf(w, minPx)
        val p = measurable.measure(c.copy(minWidth = inner, maxWidth = inner))
        layout(w, h) { p.place(if (alignEnd) w - inner else 0, 0) }
    }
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
private fun PaneHandle(visible: Boolean, armed: Boolean, vertical: Boolean, modifier: Modifier = Modifier) {
    val color by animateColorAsState(
        if (armed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, label = "handle",
    )
    val length by animateDpAsState(if (armed) 72.dp else 48.dp, label = "handleLength")
    Box(modifier, contentAlignment = Alignment.Center) {
        if (visible) Box(
            Modifier
                .size(width = if (vertical) length else 4.dp, height = if (vertical) 4.dp else length)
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
                    // The corner button belongs to the top screen of the active pane; the Browse panes' other screens show none.
                    val top = nav.stack(tab, pane).lastOrNull() == r
                    ScreenFrame { CornerFabScope(owns = cornerPane && top, shared = tab == Tab.Browse) { BrowserScreen(r.location) } }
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
                entry<Route.Trash> { ScreenFrame { com.trydent.files.ui.trash.TrashScreen() } }
                entry<Route.StorageMap> { ScreenFrame { StorageMapScreen() } }
                entry<Route.LiveLogs> { ScreenFrame { com.trydent.files.ui.livelog.LiveLogsScreen() } }
                entry<Route.Backups> { ScreenFrame { BackupsScreen() } }
                entry<Route.BackupEditor> { ScreenFrame { BackupEditorScreen(it.planId, it.template) } }
                entry<Route.BackupHistory> { ScreenFrame { BackupHistoryScreen(it.planId) } }
                entry<Route.BackupRunning> { ScreenFrame { com.trydent.files.ui.autobackup.BackupRunScreen(it.planId) } }
                entry<Route.TransferRunning> { ScreenFrame { com.trydent.files.ui.home.TransferRunScreen() } }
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
private fun ProgressCard(p: OpProgress, onCancel: () -> Unit, onOpen: () -> Unit) {
    Surface(
        // Opens the transfer's own screen: speed, time left, the file being copied.
        onClick = onOpen,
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
                        if (p.waiting != null) append(" · ${p.waiting}")
                        else if (p.currentName.isNotEmpty()) append(" · ${p.currentName}")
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
                val tailscale by com.trydent.files.core.net.Tailscale.state.collectAsStateWithLifecycle()
                if (p.waiting != null && tailscale == com.trydent.files.core.net.Tailscale.State.Off) {
                    androidx.compose.material3.TextButton(onClick = { com.trydent.files.core.net.Tailscale.connect() }) { Text("Connect Tailscale") }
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
