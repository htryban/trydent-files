package com.trydent.files.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Settings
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
import com.trydent.files.core.search.SearchOrigin
import com.trydent.files.core.storage.Category
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
sealed interface Route {
    @Serializable data object Home : Route
    @Serializable data class Browse(val location: FsLocation) : Route
    @Serializable data class CategoryList(val category: Category) : Route
    @Serializable data object Network : Route
    @Serializable data object Settings : Route
    @Serializable data object RootModules : Route
    @Serializable data object Lsposed : Route
    @Serializable data class Search(val origin: SearchOrigin) : Route
}

enum class Tab(val label: String, val icon: ImageVector, val selectedIcon: ImageVector, val root: Route) {
    Browse("Browse", Icons.Outlined.Folder, Icons.Rounded.Folder, Route.Home),
    Network("Network", Icons.Outlined.Cloud, Icons.Rounded.Cloud, Route.Network),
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
    var activePane by mutableIntStateOf(activePane)
    /** True while both Browse panes are on screen (set by the layout). */
    var dual by mutableStateOf(false)

    fun stack(tab: Tab, pane: Int): SnapshotStateList<Route> =
        if (tab == Tab.Browse) panes[pane] else others.getValue(tab)

    companion object {
        fun initial(primaryPath: String) = NavState(
            tab = Tab.Browse,
            panes = listOf(
                mutableStateListOf(Route.Home),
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

    /** Where the other pane is, when it shows a folder: the target of "copy to other side". */
    val otherLocation: FsLocation?
        get() = if (!state.dual) null else (state.panes[1 - pane].lastOrNull() as? Route.Browse)?.location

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
        val idx = s.indexOfLast { it is Route.Browse && it.location == location }
        if (idx >= 0) {
            while (s.size > idx + 1) s.removeAt(s.lastIndex)
        } else {
            s.add(Route.Browse(location))
        }
    }

    /** Search scoped to what this pane shows. */
    fun search(origin: SearchOrigin? = null) {
        val o = origin ?: when (val top = stack.lastOrNull()) {
            is Route.Browse -> SearchOrigin(folder = top.location)
            is Route.CategoryList -> SearchOrigin.of(top.category)
            is Route.Search -> return
            else -> SearchOrigin()
        }
        push(Route.Search(o))
    }
}

/** Debug hook: "tab:<Tab>", "browse:<fsId>:<path>", "category:<Category>", "modules", "lsposed", "search", "pane:<0|1>", "back". */
fun Navigator.debugCommand(cmd: String, state: NavState) {
    val (verb, arg) = cmd.substringBefore(':') to cmd.substringAfter(':', "")
    when (verb) {
        "tab" -> Tab.entries.firstOrNull { it.name.equals(arg, true) }?.let(::selectTab)
        "browse" -> browse(FsLocation(arg.substringBefore(':'), arg.substringAfter(':')))
        "category" -> Category.entries.firstOrNull { it.name.equals(arg, true) }?.let {
            if (tab != Tab.Browse) selectTab(Tab.Browse); push(Route.CategoryList(it))
        }
        "modules" -> { if (tab != Tab.Browse) selectTab(Tab.Browse); push(Route.RootModules) }
        "lsposed" -> { if (tab != Tab.Browse) selectTab(Tab.Browse); push(Route.Lsposed) }
        "search" -> search()
        "pane" -> arg.toIntOrNull()?.takeIf { it in 0..1 }?.let { state.activePane = it }
        "back" -> back()
    }
}

val LocalNavigator = staticCompositionLocalOf<Navigator> { error("Navigator not provided") }
