package com.trydent.files.ui.category

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import com.trydent.files.ui.components.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.root.RootState
import com.trydent.files.core.settings.SortBy
import com.trydent.files.core.settings.SortSpec
import com.trydent.files.core.storage.AppLogApp
import com.trydent.files.core.storage.AppLogs
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.Route
import com.trydent.files.ui.browser.FileActionsHost
import com.trydent.files.ui.browser.FileThumb
import com.trydent.files.ui.browser.openItem
import com.trydent.files.ui.browser.rememberFileActionsState
import com.trydent.files.ui.components.AppIcon
import com.trydent.files.ui.components.EmptyState
import com.trydent.files.ui.components.SortChip
import com.trydent.files.ui.components.TipIconButton
import com.trydent.files.ui.components.sortFiles
import kotlinx.coroutines.launch
import java.text.NumberFormat

private const val APPS_SORT_KEY = "applogs"
private fun appFilesSortKey(pkg: String) = "applogs:$pkg"

private fun count(n: Int, one: String, many: String) = "${NumberFormat.getIntegerInstance().format(n)} ${if (n == 1) one else many}"

/** Starts a scan when there is none fresh, and again when files change (a log deleted). */
@Composable
private fun ScanEffect() {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    val root by c.root.state.collectAsStateWithLifecycle()
    val granted = root is RootState.Granted
    LaunchedEffect(granted) { AppLogs.refresh(context, c.root) }
    LaunchedEffect(Unit) { c.ops.changes.collect { AppLogs.refresh(context, c.root, force = true) } }
}

@Composable
private fun RootNeeded(modifier: Modifier = Modifier) {
    val c = LocalAppContainer.current
    EmptyState(
        Icons.Rounded.Lock,
        "Root access needed",
        "Apps keep their log files in private storage, which only root can read.",
        modifier,
        action = { Button(onClick = { c.rootAccess.grant() }) { Text("Grant root") } },
    )
}

/** Every app that keeps log files of its own, newest first. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppLogsScreen() {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    ScanEffect()
    val root by c.root.state.collectAsStateWithLifecycle()
    val state by AppLogs.state.collectAsStateWithLifecycle()
    val orders by c.folderSort.orders.collectAsStateWithLifecycle()
    val custom = orders[APPS_SORT_KEY]
    val sort = custom ?: SortSpec.DEFAULT
    val apps = remember(state.apps, sort) { sortApps(state.apps, sort) }
    val granted = root is RootState.Granted

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = { nav.back() }) },
                title = {
                    Column {
                        Text("App logs", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        // An empty line until the scan is done keeps the title where it'll stay.
                        Text(
                            if (granted && state.scanned) {
                                "${count(state.apps.size, "app", "apps")} · ${count(state.fileCount, "file", "files")} · ${Format.size(state.totalSize)}"
                            } else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    if (granted) TipIconButton(Icons.Rounded.Refresh, "Scan again", onClick = { AppLogs.refresh(context, c.root, force = true) })
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            when {
                !granted -> RootNeeded()
                !state.scanned -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator() }
                else -> {
                    if (state.apps.isNotEmpty()) SortChip(
                        spec = sort,
                        onSelect = { it?.let { s -> c.folderSort.set(APPS_SORT_KEY, s, SortSpec.DEFAULT) } },
                        custom = custom != null,
                        defaultSpec = SortSpec.DEFAULT,
                        onReset = { c.folderSort.reset(APPS_SORT_KEY) },
                        modifier = Modifier.padding(start = 16.dp, bottom = 4.dp),
                    )
                    PullToRefreshBox(
                        isRefreshing = state.scanning,
                        onRefresh = { AppLogs.refresh(context, c.root, force = true) },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        if (apps.isEmpty()) EmptyState(Icons.Rounded.Apps, "No app logs", "None of the apps on this phone keep log files in their own storage.")
                        else LazyColumn(contentPadding = PaddingValues(bottom = pad.calculateBottomPadding() + 24.dp), modifier = Modifier.fillMaxSize()) {
                            items(apps, key = { it.pkg }) { app ->
                                AppRow(app) { nav.push(Route.AppLogFiles(app.pkg)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun sortApps(apps: List<AppLogApp>, sort: SortSpec): List<AppLogApp> {
    val byName = compareBy<AppLogApp, String>(String.CASE_INSENSITIVE_ORDER) { it.label }
    var cmp: Comparator<AppLogApp> = when (sort.by) {
        SortBy.Date, SortBy.Added -> compareBy<AppLogApp> { it.newest }.then(byName)
        SortBy.Size -> compareBy<AppLogApp> { it.size }.then(byName)
        else -> byName
    }
    if (sort.descending) cmp = cmp.reversed()
    return apps.sortedWith(cmp)
}

@Composable
private fun AppRow(app: AppLogApp, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(app.pkg, size = 46.dp)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(app.label, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${count(app.files.size, "log", "logs")} · ${Format.size(app.size)} · ${Format.date(app.newest)}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** One app's log files, newest first, each with the folder it is in. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AppLogFilesScreen(pkg: String) {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    ScanEffect()
    val root by c.root.state.collectAsStateWithLifecycle()
    val state by AppLogs.state.collectAsStateWithLifecycle()
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    val orders by c.folderSort.orders.collectAsStateWithLifecycle()
    val actions = rememberFileActionsState()
    val key = appFilesSortKey(pkg)
    val custom = orders[key]
    val sort = custom ?: SortSpec.DEFAULT
    val app = state.apps.firstOrNull { it.pkg == pkg }
    val files = remember(app, sort) { app?.let { sortFiles(it.files, sort, foldersFirst = false) }.orEmpty() }
    val granted = root is RootState.Granted

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = { nav.back() }) },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AppIcon(pkg, size = 32.dp)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(app?.label ?: pkg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (app != null) "${count(app.files.size, "log", "logs")} · ${Format.size(app.size)}" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                actions = {
                    if (granted) TipIconButton(Icons.Rounded.Refresh, "Scan again", onClick = { AppLogs.refresh(context, c.root, force = true) })
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
            when {
                !granted -> RootNeeded()
                !state.scanned -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator() }
                app == null -> EmptyState(Icons.Rounded.Apps, "No app logs", "This app has no log files in its own storage.")
                else -> {
                    SortChip(
                        spec = sort,
                        onSelect = { it?.let { s -> c.folderSort.set(key, s, SortSpec.DEFAULT) } },
                        custom = custom != null,
                        defaultSpec = SortSpec.DEFAULT,
                        onReset = { c.folderSort.reset(key) },
                        modifier = Modifier.padding(start = 16.dp, bottom = 4.dp),
                    )
                    PullToRefreshBox(
                        isRefreshing = state.scanning,
                        onRefresh = { AppLogs.refresh(context, c.root, force = true) },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        LazyColumn(contentPadding = PaddingValues(bottom = pad.calculateBottomPadding() + 24.dp), modifier = Modifier.fillMaxSize()) {
                            items(files, key = { it.path }) { item ->
                                val open = {
                                    if (!LogFiles.open(nav, item, settings.textEditor))
                                        scope.launch { openItem(context, c, item, siblings = files, nav = nav) }
                                    Unit
                                }
                                LogFileRow(item, app.where[item.path].orEmpty(), c.fileSystems[item.location], open) { actions.sheet = item }
                            }
                        }
                    }
                }
            }
        }
    }
    FileActionsHost(actions, onChanged = { AppLogs.refresh(context, c.root, force = true) }, shownFolder = null)
}

/** Like a file row, but the detail line says which folder of the app the log is in. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LogFileRow(item: FileItem, place: String, fs: com.trydent.files.core.vfs.FileSystem?, onClick: () -> Unit, onMore: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(20.dp))
            .combinedClickable(onClick = onClick, onLongClick = onMore)
            .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileThumb(item, fs, size = 46.dp)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text(
                "${Format.size(item.size)} · ${Format.date(item.lastModified)}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (place.isNotEmpty()) Text(
                place,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
            )
        }
        TipIconButton(Icons.Rounded.MoreVert, "More", onClick = onMore, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
