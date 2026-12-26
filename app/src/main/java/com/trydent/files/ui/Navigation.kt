package com.trydent.files.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Backup
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.vector.ImageVector
import com.trydent.files.BuildConfig
import com.trydent.files.AppContainer
import com.trydent.files.TrydentApp
import com.trydent.files.core.autobackup.BackupTemplate
import com.trydent.files.core.search.SearchExclusions
import com.trydent.files.core.search.SearchOrigin
import com.trydent.files.core.storage.Category
import com.trydent.files.core.storage.PanePair
import com.trydent.files.ui.panes.currentPair
import com.trydent.files.ui.panes.openPair
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
sealed interface Route {
    @Serializable data object Home : Route
    @Serializable data class Browse(val location: FsLocation) : Route
    @Serializable data class CategoryList(val category: Category) : Route
    /** A category the user made, by id. */
    @Serializable data class CustomCategoryList(val id: String) : Route
    @Serializable data object Network : Route
    @Serializable data object Settings : Route
    @Serializable data object RootModules : Route
    @Serializable data object Lsposed : Route
    @Serializable data class Search(val origin: SearchOrigin) : Route
    /** A text file in the viewer and editor. */
    @Serializable data class TextEditor(val location: FsLocation) : Route
    /** A PDF in the built-in viewer. */
    @Serializable data class PdfViewer(val location: FsLocation) : Route
    /** Settings › Opening files: the built-in viewers and default apps by file type. */
    @Serializable data object DefaultApps : Route
    /** Settings › Search › Excluded from search. */
    @Serializable data object SearchExclusions : Route
    /** Every APK file of one app on the device (the file is where it was opened from). */
    @Serializable data class ApkVersions(val location: FsLocation) : Route
    /** APK files by app, and what can be cleaned up. */
    @Serializable data object ApkCleanup : Route
    /** Every zip of one root module on the device (the zip is where it was opened from). */
    @Serializable data class ModuleZipVersions(val location: FsLocation) : Route
    /** Root module zips by module, and what can be cleaned up. */
    @Serializable data object ModuleZips : Route
    /** Android's trash: what was deleted on this device, to restore or delete for good. */
    @Serializable data object Trash : Route
    /** What takes up the storage, as a treemap. */
    @Serializable data object StorageMap : Route
    /** Apps that keep log files in their own storage (root). */
    @Serializable data object AppLogs : Route
    /** The log files of one app, by package name. */
    @Serializable data class AppLogFiles(val pkg: String) : Route
    /** Live logs: logcat collected on demand, searched and saved. */
    @Serializable data object LiveLogs : Route
    /** Scheduled backups: the list of plans. */
    @Serializable data object Backups : Route
    /** Edits a backup: [planId] for an existing one, else a new one made from [template]. */
    @Serializable data class BackupEditor(val planId: String? = null, val template: BackupTemplate? = null) : Route
    /** The past runs of one backup. */
    @Serializable data class BackupHistory(val planId: String) : Route
    /** Backups running now, live; [planId] is shown even before it starts (just after Run now). */
    @Serializable data class BackupRunning(val planId: String? = null) : Route
    @Serializable data object TransferRunning : Route
}

/** Asks the screen of [item]'s folder, in [pane], to scroll to the item and flash it. */
class RevealRequest(val item: FsLocation, val pane: Int, val also: List<FsLocation> = emptyList())

/** What the divider's menu and the debug hooks ask BrowsePanes to do (it owns the layout state). */
enum class PaneCommand { Menu, Swap }

/** Where a saved pair puts the divider: [share] is the start pane's room, [swapped] which pane starts. */
class SplitRequest(val share: Float, val swapped: Boolean)

/** Which way the other pane lies from a pane, for the transfer bar's arrow. */
enum class PaneSide { Left, Right, Above, Below, OtherScreen }

/** The live progress pages, which folders opened from them stay above. */
private val Route.isRunScreen get() = this is Route.TransferRunning || this is Route.BackupRunning

enum class Tab(val label: String, val icon: ImageVector, val selectedIcon: ImageVector, val root: Route) {
    Browse("Browse", Icons.Outlined.Folder, Icons.Rounded.Folder, Route.Home),
    Network("Network", Icons.Outlined.Cloud, Icons.Rounded.Cloud, Route.Network),
    /** Shown only when [NavState.backupsTab] says so (Settings › Appearance, or automatically once a backup exists). */
    Backups("Backups", Icons.Outlined.Backup, Icons.Rounded.Backup, Route.Backups),
    Settings("Settings", Icons.Outlined.Settings, Icons.Rounded.Settings, Route.Settings),
}

/**
 * All navigation state. The Browse tab has two panes, each with its own back stack: on a wide
 * window (an unfolded foldable) both show side by side; on a narrow one only the active pane
 * shows, so folding the phone keeps whatever was last in use on screen.
 */
class NavState(
    tab: Tab,
    val panes: List<SnapshotStateList<Route>>,
    val others: Map<Tab, SnapshotStateList<Route>>,
    activePane: Int,
) {
    var tab by mutableStateOf(tab)
    /** The Backups tab is in the navigation bar (set by AppRoot from the setting and the plans). */
    var backupsTab by mutableStateOf(false)
    var activePane by mutableIntStateOf(activePane)
    /** True while both Browse panes are on screen (set by the layout). */
    var dual by mutableStateOf(false)
    /** Two panes in this window, while there is a window on each screen (else it's the setting). */
    var ownSplit by mutableStateOf(false)
    /** The window on the device's other screen, when there is one (see [AppWindows]). */
    var otherWindow by mutableStateOf<NavState?>(null)
    /** A Settings section to scroll to (its key), until Settings has. */
    var settingsSection by mutableStateOf<String?>(null)
    /** A query to open Settings' search with (debug hook), until Settings has. */
    var settingsQuery by mutableStateOf<String?>(null)
    /** The panes are stacked (one above the other) and which pane is at the start: set by the layout. */
    var stacked by mutableStateOf(false)
    var swapped by mutableStateOf(false)
    /** The start pane's share of the room, as the layout has it (a saved pair keeps it). */
    var splitShare = 0.5f
    var paneCommand by mutableStateOf<PaneCommand?>(null)
    var splitRequest by mutableStateOf<SplitRequest?>(null)
    /** An item to scroll to and highlight once its folder's screen has listed it (see [Navigator.reveal]). */
    var pendingReveal by mutableStateOf<RevealRequest?>(null)

    fun stack(tab: Tab, pane: Int): SnapshotStateList<Route> =
        if (tab == Tab.Browse) panes[pane] else others.getValue(tab)

    companion object {
        /** Pane 0 opens in [start] when there is one, with Home behind it. */
        fun initial(primaryPath: String, start: FsLocation? = null) = NavState(
            tab = Tab.Browse,
            panes = listOf(
                if (start == null) mutableStateListOf(Route.Home) else mutableStateListOf(Route.Home, Route.Browse(start)),
                // The second pane starts in internal storage: it's usually the other end of a transfer.
                mutableStateListOf(Route.Home, Route.Browse(FsLocation(LocalFileSystem.ID, primaryPath))),
            ),
            others = Tab.entries.filter { it != Tab.Browse }.associateWith { mutableStateListOf(it.root) },
            activePane = 0,
        )

        private val json = Json { ignoreUnknownKeys = true }

        @Serializable
        private data class Saved(
            val tab: Tab,
            val panes: List<List<Route>>,
            val others: Map<Tab, List<Route>>,
            val active: Int,
        )

        /** Back stacks survive the activity being recreated (process death, some config changes). */
        fun saver(primaryPath: String) = Saver<NavState, String>(
            save = { s ->
                json.encodeToString(
                    Saved.serializer(),
                    Saved(s.tab, s.panes.map { it.toList() }, s.others.mapValues { it.value.toList() }, s.activePane),
                )
            },
            restore = { str ->
                runCatching {
                    val saved = json.decodeFromString(Saved.serializer(), str)
                    val fresh = initial(primaryPath)
                    NavState(
                        tab = saved.tab,
                        panes = List(2) { i ->
                            saved.panes.getOrNull(i)?.takeIf { it.isNotEmpty() }?.toMutableStateList() ?: fresh.panes[i]
                        },
                        others = fresh.others.mapValues { (t, s) ->
                            saved.others[t]?.takeIf { it.isNotEmpty() }?.toMutableStateList() ?: s
                        },
                        activePane = saved.active.coerceIn(0, 1),
                    )
                }.getOrNull() ?: initial(primaryPath)
            },
        )

        private fun List<Route>.toMutableStateList() = mutableStateListOf<Route>().also { it.addAll(this) }
    }
}

/**
 * Navigation for one Browse pane (and the other tabs). Screens get theirs from [LocalNavigator],
 * so opening a folder in the right pane stays in the right pane.
 */
class Navigator(private val state: NavState, val pane: Int) {
    val tab: Tab get() = state.tab
    private val stack: SnapshotStateList<Route> get() = state.stack(state.tab, pane)

    /** Both panes are on screen. */
    val dual: Boolean get() = state.dual
    val isActivePane: Boolean get() = state.activePane == pane

    /** Where the other pane (or the window on the other screen) is, when it shows a folder: the target of "copy to other side". */
    val otherLocation: FsLocation?
        get() {
            val stack = if (state.dual) state.panes[1 - pane]
            else state.otherWindow?.takeIf { it.tab == Tab.Browse }?.let { it.panes[it.activePane] }
            return (stack?.lastOrNull() as? Route.Browse)?.location
        }

    /** Which way the other pane lies from this one. */
    val otherSide: PaneSide
        get() {
            if (!state.dual) return PaneSide.OtherScreen
            val atStart = (pane == 0) != state.swapped
            return if (state.stacked) (if (atStart) PaneSide.Below else PaneSide.Above)
            else if (atStart) PaneSide.Right else PaneSide.Left
        }

    /** Opens a saved pair of panes (see ui/panes/PanePairs.kt). */
    fun openPair(pair: PanePair, c: AppContainer) = state.openPair(pair, c)

    fun focus() { if (state.tab == Tab.Browse) state.activePane = pane }

    fun selectTab(t: Tab) {
        if (t == state.tab) {
            // Re-selecting a tab returns to its start.
            val s = state.stack(t, pane)
            while (s.size > 1) s.removeAt(s.lastIndex)
        } else {
            state.tab = t
        }
    }

    fun push(route: Route) { stack.add(route) }

    /** The screen showing in this pane. */
    val top: Route? get() = stack.lastOrNull()

    /** Backups: its own tab when that is shown (back at its start), else pushed onto this stack. */
    fun openBackups() {
        if (state.backupsTab) {
            val s = state.stack(Tab.Backups, 0)
            while (s.size > 1) s.removeAt(s.lastIndex)
            state.tab = Tab.Backups
        } else push(Route.Backups)
    }

    /** This screen is the first of its stack (a tab's start): no back arrow. */
    val atRoot: Boolean get() = stack.size <= 1

    /** Settings at its start, scrolled to [section]. */
    fun openSettings(section: String) {
        val s = state.stack(Tab.Settings, pane)
        while (s.size > 1) s.removeAt(s.lastIndex)
        state.tab = Tab.Settings
        state.settingsSection = section
    }

    /** Where [openSettings] asked Settings to scroll; Settings clears it once there. */
    var settingsSection: String?
        get() = state.settingsSection
        set(v) { state.settingsSection = v }

    /** Settings' search query to open with (debug hook); Settings clears it once it has. */
    var settingsQuery: String?
        get() = state.settingsQuery
        set(v) { state.settingsQuery = v }

    /** Returns false when there is nothing left to pop. */
    fun back(): Boolean {
        val s = stack
        if (s.size > 1) { s.removeAt(s.lastIndex); return true }
        if (state.tab != Tab.Browse) { state.tab = Tab.Browse; return true }
        return false
    }

    /** Open a folder in this pane; reuses the entry if that folder is already in the stack. */
    fun browse(location: FsLocation) {
        if (state.tab != Tab.Browse) state.tab = Tab.Browse
        val s = state.panes[pane]
        state.activePane = pane
        // Not past a progress screen opened along the way: back still returns to it.
        val floor = s.indexOfLast { it.isRunScreen } + 1
        val idx = s.indexOfLast { it is Route.Browse && it.location == location }
        if (idx >= floor) {
            while (s.size > idx + 1) s.removeAt(s.lastIndex)
        } else {
            s.add(Route.Browse(location))
        }
    }

    /**
     * Opens [location] (or, with [reveal], their folder with them highlighted) on top of the screen
     * showing now, so back returns to it: a progress page's links. From another tab, that screen
     * goes along onto the Browse stack first.
     */
    fun browseFrom(location: FsLocation, reveal: List<FsLocation> = emptyList()) {
        val here = top
        val s = state.panes[pane]
        if (state.tab != Tab.Browse) {
            state.tab = Tab.Browse
            if (here != null && s.lastOrNull() != here) s.add(here)
        }
        state.activePane = pane
        val first = reveal.firstOrNull()
        val folder = first?.parent
        if (first != null && folder != null) {
            state.pendingReveal = RevealRequest(first, pane, reveal.drop(1))
            s.add(Route.Browse(folder))
        } else s.add(Route.Browse(location))
    }

    /** Opens [location]'s folder in this pane and has it scroll to the item and highlight it. */
    fun reveal(location: FsLocation, also: List<FsLocation> = emptyList()) {
        val folder = location.parent ?: return
        state.pendingReveal = RevealRequest(location, pane, also)
        browse(folder)
    }

    /** The path to scroll to in the screen of [folder] in this pane, if a reveal is waiting for it. */
    fun revealIn(folder: FsLocation): String? =
        state.pendingReveal?.takeIf { it.pane == pane && it.item.parent == folder }?.item?.path

    /** The other paths to flash along with [revealIn]'s, for a reveal of several items. */
    fun revealAlsoIn(folder: FsLocation): List<String> =
        state.pendingReveal?.takeIf { it.pane == pane && it.item.parent == folder }?.also?.map { it.path }.orEmpty()

    fun clearReveal() { state.pendingReveal = null }

    /** Closes every screen of [fsId], in both panes and every tab (its account was signed out). */
    fun closeAll(fsId: String) {
        for (s in state.panes + state.others.values) {
            val i = s.indexOfFirst {
                it is Route.Browse && it.location.fsId == fsId || it is Route.Search && it.origin.folder?.fsId == fsId ||
                    it is Route.TextEditor && it.location.fsId == fsId || it is Route.PdfViewer && it.location.fsId == fsId
            }
            if (i > 0) while (s.size > i) s.removeAt(s.lastIndex)
        }
    }

    /** Search scoped to what this pane shows. */
    fun search(origin: SearchOrigin? = null) {
        val o = origin ?: when (val top = stack.lastOrNull()) {
            is Route.Browse -> SearchOrigin(folder = top.location)
            is Route.CategoryList -> SearchOrigin.of(top.category)
            // Its own search button knows the folders; from the rail, search everything.
            is Route.CustomCategoryList -> SearchOrigin()
            is Route.TextEditor -> SearchOrigin(folder = top.location.parent)
            is Route.PdfViewer -> SearchOrigin(folder = top.location.parent)
            is Route.Search -> return
            else -> SearchOrigin()
        }
        push(Route.Search(o))
    }
}

/** Debug hook: "tab:<Tab>", "browse:<fsId>:<path>", "text:<fsId>:<path>", "category:<Category>", "modules", "lsposed", "apks", "apk:<path>", "modzips", "modzip:<path>", "storagemap", "livelogs", "trash", "backups", "backupnew:<Template>", "backupedit:<id>", "backuphistory:<id>", "applogs", "applogs:<pkg>", "pdf:<fsId>:<path>", "search", "settings:<section>", "settingsearch:<query>", "pill:sheet", "updatecheck", "updatesource:<url>", "cloudsignin:<dropbox|onedrive>", "exclusions", "panemenu", "panes:<swap|stacked|side>", "pairsave:<name>", "pair:<id or name>", "pane:<0|1>", "back". */
fun Navigator.debugCommand(cmd: String, state: NavState) {
    val (verb, arg) = cmd.substringBefore(':') to cmd.substringAfter(':', "")
    when (verb) {
        "tab" -> Tab.entries.firstOrNull { it.name.equals(arg, true) }?.let(::selectTab)
        "browse" -> SearchExclusions.decode(arg)?.let(::browse)
        "text" -> {
            if (tab != Tab.Browse) selectTab(Tab.Browse)
            push(Route.TextEditor(FsLocation(arg.substringBefore(':'), arg.substringAfter(':'))))
        }
        "pdf" -> {
            if (tab != Tab.Browse) selectTab(Tab.Browse)
            push(Route.PdfViewer(FsLocation(arg.substringBefore(':'), arg.substringAfter(':'))))
        }
        "category" -> Category.entries.firstOrNull { it.name.equals(arg, true) }?.let {
            if (tab != Tab.Browse) selectTab(Tab.Browse); push(Route.CategoryList(it))
        }
        "modules" -> { if (tab != Tab.Browse) selectTab(Tab.Browse); push(Route.RootModules) }
        "lsposed" -> { if (tab != Tab.Browse) selectTab(Tab.Browse); push(Route.Lsposed) }
        "apks" -> { if (tab != Tab.Browse) selectTab(Tab.Browse); push(Route.ApkCleanup) }
        "apk" -> { if (tab != Tab.Browse) selectTab(Tab.Browse); push(Route.ApkVersions(FsLocation(LocalFileSystem.ID, arg))) }
        "modzips" -> { if (tab != Tab.Browse) selectTab(Tab.Browse); push(Route.ModuleZips) }
        "modzip" -> { if (tab != Tab.Browse) selectTab(Tab.Browse); push(Route.ModuleZipVersions(FsLocation(LocalFileSystem.ID, arg))) }
        "trash" -> { if (tab != Tab.Browse) selectTab(Tab.Browse); push(Route.Trash) }
        "livelogs" -> { if (tab != Tab.Browse) selectTab(Tab.Browse); push(Route.LiveLogs) }
        "storagemap" -> { if (tab != Tab.Browse) selectTab(Tab.Browse); push(Route.StorageMap) }
        "backups" -> { if (state.backupsTab) openBackups() else { if (tab != Tab.Browse) selectTab(Tab.Browse); push(Route.Backups) } }
        "backupnew" -> BackupTemplate.entries.firstOrNull { it.name.equals(arg, true) }?.let {
            if (tab != Tab.Browse) selectTab(Tab.Browse); push(Route.BackupEditor(template = it))
        }
        "backupedit" -> { if (tab != Tab.Browse) selectTab(Tab.Browse); push(Route.BackupEditor(planId = arg)) }
        "backuphistory" -> { if (tab != Tab.Browse) selectTab(Tab.Browse); push(Route.BackupHistory(arg)) }
        "applogs" -> {
            if (tab != Tab.Browse) selectTab(Tab.Browse)
            push(if (arg.isEmpty()) Route.AppLogs else Route.AppLogFiles(arg))
        }
        "search" -> search()
        // Starts a cloud sign-in as if its row on the Network screen was tapped: "cloudsignin:dropbox".
        "cloudsignin" -> com.trydent.files.core.cloud.oauth.CloudKind.of(arg)?.let {
            selectTab(Tab.Network)
            com.trydent.files.core.cloud.oauth.CloudDebug.pending.value = it
        }
        "settings" -> openSettings(arg)
        "settingsearch" -> {
            val s = state.stack(Tab.Settings, pane)
            while (s.size > 1) s.removeAt(s.lastIndex)
            state.tab = Tab.Settings
            state.settingsQuery = arg
        }
        "pill" -> if (BuildConfig.DEBUG && arg == "sheet") com.trydent.files.ui.home.TransferPillDebug.openRequests++
        "updatecheck" -> if (BuildConfig.DEBUG) TrydentApp.instance.container.updater.checkNow()
        "updatesource" -> if (BuildConfig.DEBUG) TrydentApp.instance.container.updater.setDebugSource(arg)
        "exclusions" -> { openSettings("search"); push(Route.SearchExclusions) }
        "panemenu" -> state.paneCommand = PaneCommand.Menu
        "panes" -> when (arg) {
            "swap" -> state.paneCommand = PaneCommand.Swap
            "stacked" -> TrydentApp.instance.container.settings.setPaneStacked(true)
            "side" -> TrydentApp.instance.container.settings.setPaneStacked(false)
        }
        "pairsave" -> {
            val c = TrydentApp.instance.container
            c.settings.savePanePair(state.currentPair(arg.ifBlank { null }, c))
        }
        // "pair:<id or name>"
        "pair" -> {
            val c = TrydentApp.instance.container
            c.settings.settings.value.panePairs.firstOrNull { it.id == arg || it.name.equals(arg, true) }?.let { openPair(it, c) }
        }
        "pane" -> arg.toIntOrNull()?.takeIf { it in 0..1 }?.let { state.activePane = it }
        "back" -> back()
    }
}

val LocalNavigator = staticCompositionLocalOf<Navigator> { error("Navigator not provided") }
