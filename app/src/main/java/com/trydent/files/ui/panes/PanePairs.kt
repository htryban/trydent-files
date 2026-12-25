package com.trydent.files.ui.panes

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.ui.graphics.vector.ImageVector
import com.trydent.files.AppContainer
import com.trydent.files.TrydentApp
import com.trydent.files.core.net.NetFileSystem
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.ui.network.icon
import com.trydent.files.core.storage.CustomCategory
import com.trydent.files.core.storage.PanePair
import com.trydent.files.core.storage.PanePlace
import com.trydent.files.ui.AppWindows
import com.trydent.files.ui.NavState
import com.trydent.files.ui.Route
import com.trydent.files.ui.SplitRequest
import com.trydent.files.ui.Tab
import com.trydent.files.ui.browser.displayName
import com.trydent.files.ui.category.CategoryIcons
import com.trydent.files.ui.category.icon
import java.util.UUID

/** The place a back stack shows: its top-most screen that is a folder or a category, else Home. */
fun List<Route>.currentPlace(): PanePlace = asReversed().firstNotNullOfOrNull { r ->
    when (r) {
        is Route.Browse -> PanePlace.Folder(r.location)
        is Route.CategoryList -> PanePlace.Builtin(r.category)
        is Route.CustomCategoryList -> PanePlace.Custom(r.id)
        else -> null
    }
} ?: PanePlace.Home

/** The screen that shows [this]; a custom category that no longer exists falls back to Home. */
private fun PanePlace.route(custom: List<CustomCategory>): Route = when (this) {
    PanePlace.Home -> Route.Home
    is PanePlace.Folder -> Route.Browse(location)
    is PanePlace.Builtin -> Route.CategoryList(category)
    is PanePlace.Custom -> if (custom.any { it.id == id }) Route.CustomCategoryList(id) else Route.Home
}

fun PanePlace.title(custom: List<CustomCategory>, primaryPath: String): String = when (this) {
    PanePlace.Home -> "Home"
    // A network share's top is named after its connection ("RAFT"), as the browser's title is.
    is PanePlace.Folder -> netFs(location)?.takeIf { location.path == "/" }?.connection?.name ?: location.displayName(primaryPath)
    is PanePlace.Builtin -> category.name
    is PanePlace.Custom -> custom.firstOrNull { it.id == id }?.name ?: "Home"
}

fun PanePlace.icon(custom: List<CustomCategory>): ImageVector = when (this) {
    PanePlace.Home -> Icons.Rounded.Home
    // A network folder shows its connection's kind (a NAS, an SFTP server...).
    is PanePlace.Folder -> netFs(location)?.connection?.type?.icon() ?: Icons.Rounded.Folder
    is PanePlace.Builtin -> category.icon
    is PanePlace.Custom -> custom.firstOrNull { it.id == id }?.let { CategoryIcons.of(it.icon).icon } ?: Icons.Rounded.Folder
}

private fun netFs(location: FsLocation): NetFileSystem? =
    TrydentApp.instance.container.fileSystems.find(location.fsId) as? NetFileSystem

/** The two panes as they are now, as a pair named [name] (null: named after the two places). */
fun NavState.currentPair(name: String?, c: AppContainer): PanePair {
    val s = c.settings.settings.value
    val primary = c.storage.primaryPath
    val atStart = if (swapped) 1 else 0
    val first = panes[atStart].currentPlace()
    val second = panes[1 - atStart].currentPlace()
    return PanePair(
        id = UUID.randomUUID().toString().take(8),
        name = name?.trim()?.takeIf { it.isNotEmpty() }
            ?: "${first.title(s.customCategories, primary)} + ${second.title(s.customCategories, primary)}",
        first = first,
        second = second,
        stacked = stacked,
        split = splitShare,
    )
}

/**
 * Opens [pair]: each pane gets Home with its place on top (Home alone for a Home place), the layout
 * and divider follow the pair, two panes turn on and the first pane is the active one.
 */
fun NavState.openPair(pair: PanePair, c: AppContainer) {
    val custom = c.settings.settings.value.customCategories
    listOf(pair.first, pair.second).forEachIndexed { i, place ->
        val route = place.route(custom)
        panes[i].run {
            clear()
            add(Route.Home)
            if (route != Route.Home) add(route)
        }
    }
    tab = Tab.Browse
    activePane = 0
    c.settings.setPaneStacked(pair.stacked)
    c.settings.setPanesSwapped(false)
    if (AppWindows.secondOpen) ownSplit = true else c.settings.setDualPane(true)
    splitRequest = SplitRequest(pair.split, swapped = false)
}
