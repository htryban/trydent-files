package com.trydent.files.ui.settings

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Vibration
import androidx.compose.material3.Icon
import com.trydent.files.core.cloud.drive.DriveFileSystem
import com.trydent.files.core.settings.BackupSummary
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.Route
import kotlinx.serialization.json.JsonObject
import androidx.compose.runtime.produceState
import com.trydent.files.AppContainer
import com.trydent.files.core.storage.Volume
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import com.trydent.files.core.vfs.RootFileSystem
import com.trydent.files.ui.components.FolderPickerDialog
import com.trydent.files.ui.components.displayPath
import androidx.compose.material.icons.rounded.Home
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.runtime.snapshotFlow
import com.trydent.files.core.net.NetType
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Contrast
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.BuildConfig
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.root.RootDialog
import com.trydent.files.core.root.RootState
import com.trydent.files.ui.root.sourceText
import com.trydent.files.core.settings.ThemeMode
import com.trydent.files.ui.components.GroupCard
import com.trydent.files.ui.components.GroupRow
import com.trydent.files.ui.components.SectionHeader
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.rounded.PieChart
import com.trydent.files.core.settings.CategoryViewStyle
import com.trydent.files.core.settings.StorageCardStyle
import com.trydent.files.ui.components.AppBottomSheet
import com.trydent.files.ui.home.StorageCardThumb
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Category
import com.trydent.files.core.storage.CategoryLayout
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.VerticalSplit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import com.trydent.files.core.search.IndexStatus
import com.trydent.files.core.settings.SortBy
import com.trydent.files.core.settings.SortSpec
import com.trydent.files.core.util.Format
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen() {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    val s by c.settings.settings.collectAsStateWithLifecycle()
    val root by c.root.state.collectAsStateWithLifecycle()
    val manager by c.rootAccess.manager.collectAsStateWithLifecycle()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    var access by remember { mutableStateOf(c.storage.hasAllFilesAccess) }
    var rootInfo by remember { mutableStateOf<String?>(null) }
    var sortDialog by remember { mutableStateOf(false) }
    var startDialog by remember { mutableStateOf(false) }
    val volumes by produceState<List<Volume>>(emptyList()) { value = c.storage.volumes() }
    val listState = rememberLazyListState()
    val sectionAt = remember { HashMap<String, Int>() }
    val connections by c.network.connections.collectAsStateWithLifecycle()
    val netStatus by c.index.networkStatus.collectAsStateWithLifecycle()
    val driveAccounts by c.drive.accounts.collectAsStateWithLifecycle()
    var resetCategoriesDialog by remember { mutableStateOf(false) }
    var storageStyleSheet by remember { mutableStateOf(false) }
    var categoryViewSheet by remember { mutableStateOf(false) }
    val folderOrders by c.folderSort.orders.collectAsStateWithLifecycle()
    val indexStatus by c.index.status.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val nav = LocalNavigator.current
    var importing by remember { mutableStateOf<Pair<JsonObject, BackupSummary>?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            runCatching { c.backup.export(uri) }
                .onSuccess { c.ops.done("Exported") }
                .onFailure { c.ops.message("Couldn't export: ${it.message}") }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching { c.backup.read(uri) }
                .onSuccess { importing = it }
                .onFailure { c.ops.message(it.message ?: "Couldn't read the file") }
        }
    }

    // Sent here to a section (search's "Manage"): scroll to it once the list is laid out.
    val target = nav.settingsSection
    LaunchedEffect(target) {
        if (target == null) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it > 0 }
        sectionAt[target]?.let { listState.animateScrollToItem(it) }
        nav.settingsSection = null
    }

    LifecycleResumeEffect(Unit) {
        access = c.storage.hasAllFilesAccess
        onPauseOrDispose { }
    }
    LaunchedEffect(root) {
        rootInfo = if (root is RootState.Granted) runCatching {
            withContext(Dispatchers.IO) {
                val (uid, pid, domain) = c.root.fs().info()
                "Root process: uid $uid, pid $pid" + (domain?.let { " · $it" } ?: "")
            }
        }.getOrElse { "Root process didn't start: ${it.message}" } else null
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text("Settings") },
                scrollBehavior = scroll,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
    ) { pad ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().widthIn(max = 960.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding(), bottom = 96.dp),
        ) {
            // Counted as they're added, so a section can be scrolled to by name.
            var n = 0
            fun section(title: String) { sectionAt[title.lowercase()] = n++; item(key = title) { SectionHeader(title) } }
            fun row(content: @Composable LazyItemScope.() -> Unit) { n++; item(content = content) }
            section("Appearance")
            row {
                GroupCard {
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(6.dp)) {
                        Column(Modifier.fillMaxWidth().padding(16.dp)) {
                            Text("Theme", style = MaterialTheme.typography.titleMedium)
                            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                                ThemeMode.entries.forEachIndexed { i, mode ->
                                    SegmentedButton(
                                        selected = s.themeMode == mode,
                                        onClick = { c.settings.setThemeMode(mode) },
                                        shape = SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size),
                                    ) { Text(mode.name) }
                                }
                            }
                        }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        GroupRow(
                            "Dynamic color", Icons.Rounded.Palette, Accent.Purple.tone(),
                            subtitle = "Match your wallpaper colors",
                            onClick = { c.settings.setDynamicColor(!s.dynamicColor) },
                            trailing = { Switch(checked = s.dynamicColor, onCheckedChange = c.settings::setDynamicColor) },
                        )
                    }
                    GroupRow(
                        "Pure black", Icons.Rounded.DarkMode, Accent.Slate.tone(),
                        subtitle = "Black background in dark theme",
                        onClick = { c.settings.setPureBlack(!s.pureBlack) },
                        trailing = { Switch(checked = s.pureBlack, onCheckedChange = c.settings::setPureBlack) },
                    )
                    GroupRow(
                        "Navigation haptics", Icons.Rounded.Vibration, Accent.Orange.tone(),
                        subtitle = "A light tap under your finger when you switch tabs",
                        onClick = { c.settings.setNavHaptics(!s.navHaptics) },
                        trailing = { Switch(checked = s.navHaptics, onCheckedChange = c.settings::setNavHaptics) },
                    )
                }
            }

            section("Home")
            row {
                GroupCard {
                    GroupRow(
                        "Storage card", Icons.Rounded.PieChart, Accent.Teal.tone(),
                        subtitle = "${s.storageCardStyle.label}: ${s.storageCardStyle.description}",
                        onClick = { storageStyleSheet = true },
                    )
                    GroupRow(
                        "Category view", Icons.Rounded.AccountTree, Accent.Blue.tone(),
                        subtitle = "${s.categoryView.label}: ${s.categoryView.description}",
                        onClick = { categoryViewSheet = true },
                    )
                    val changed = s.categoryOrder != null && s.categoryOrder != CategoryLayout.defaultKeys
                    GroupRow(
                        "Reset categories", Icons.Rounded.Category, Accent.Purple.tone(),
                        subtitle = when {
                            !changed -> "The standard ${CategoryLayout.defaults.size}. Long-press a category on Home to change them"
                            s.categories.isEmpty() -> "Hidden on Home. Tap to bring back the standard ${CategoryLayout.defaults.size}"
                            else -> "Changed (${s.categories.size} on Home). Tap for the standard ${CategoryLayout.defaults.size} in their usual order"
                        },
                        onClick = { if (changed) resetCategoriesDialog = true else c.ops.message("Categories are already the standard ones") },
                    )
                }
            }

            section("Browsing")
            row {
                GroupCard {
                    GroupRow(
                        "Open at start", Icons.Rounded.Home, Accent.Green.tone(),
                        subtitle = s.startFolder?.let { startFolderText(c, it, volumes) } ?: "Home",
                        onClick = { startDialog = true },
                    )
                    GroupRow(
                        "Show hidden files", Icons.Rounded.Visibility, Accent.Blue.tone(),
                        subtitle = "Files and folders starting with a dot",
                        onClick = { c.settings.setShowHidden(!s.showHidden) },
                        trailing = { Switch(checked = s.showHidden, onCheckedChange = c.settings::setShowHidden) },
                    )
                    GroupRow(
                        "Folders first", Icons.Rounded.Folder, Accent.Teal.tone(),
                        onClick = { c.settings.setFoldersFirst(!s.foldersFirst) },
                        trailing = { Switch(checked = s.foldersFirst, onCheckedChange = c.settings::setFoldersFirst) },
                    )
                    GroupRow(
                        "Default sort order", Icons.AutoMirrored.Rounded.Sort, Accent.Orange.tone(),
                        subtitle = s.defaultSort.label + "\nFor folders you haven't sorted yourself",
                        onClick = { sortDialog = true },
                    )
                    GroupRow(
                        "Forget folder sort orders", Icons.Rounded.RestartAlt, Accent.Slate.tone(),
                        subtitle = if (folderOrders.isEmpty()) "No folder has its own order"
                        else "${folderOrders.size} folder${if (folderOrders.size == 1) "" else "s"} sorted their own way",
                        onClick = { if (folderOrders.isNotEmpty()) c.folderSort.resetAll() },
                    )
                    GroupRow(
                        "Two panes when unfolded", Icons.Rounded.VerticalSplit, Accent.Blue.tone(),
                        subtitle = "Two folders side by side on wide screens, for quick copies between them",
                        onClick = { c.settings.setDualPane(!s.dualPane) },
                        trailing = { Switch(checked = s.dualPane, onCheckedChange = c.settings::setDualPane) },
                    )
                }
            }

            section("Opening files")
            row {
                GroupCard {
                    val builtIns = listOfNotNull(
                        "pictures".takeIf { s.builtInViewer }, "PDFs".takeIf { s.pdfViewer }, "audio".takeIf { s.audioPlayer }, "video".takeIf { s.videoPlayer }, "text".takeIf { s.textEditor },
                    )
                    GroupRow(
                        "Default apps and viewers", Icons.AutoMirrored.Rounded.OpenInNew, Accent.Green.tone(),
                        subtitle = (if (builtIns.isEmpty()) "Built-in viewers off" else "Built-in viewers for " + builtIns.joinToString(", ")) +
                            "\n" + when (s.defaultApps.size) {
                                0 -> "No default apps set"
                                1 -> "1 file type has a default app"
                                else -> "${s.defaultApps.size} file types have a default app"
                            },
                        onClick = { nav.push(Route.DefaultApps) },
                    )
                }
            }

            section("Search")
            row {
                GroupCard {
                    val idx = indexStatus
                    GroupRow(
                        "Search index", Icons.Rounded.Bolt, if (s.searchIndex) Accent.Green.tone() else Accent.Slate.tone(),
                        subtitle = when {
                            !s.searchIndex -> "Off. Searching everything uses Android's media index, which skips hidden files."
                            idx is IndexStatus.Building -> "Building… ${"%,d".format(idx.entries)} files and folders"
                            idx is IndexStatus.Ready -> "${"%,d".format(idx.files)} files, ${"%,d".format(idx.dirs)} folders · " +
                                "${Format.size(idx.bytes)}\nUpdated ${Format.date(idx.builtAt)}"
                            idx is IndexStatus.Failed -> "Couldn't build: ${idx.message}"
                            else -> "Loading…"
                        },
                        onClick = { c.settings.setSearchIndex(!s.searchIndex) },
                        trailing = { Switch(checked = s.searchIndex, onCheckedChange = c.settings::setSearchIndex) },
                    )
                    if (s.searchIndex) {
                        GroupRow(
                            "Include system files", Icons.Rounded.Memory, Accent.Red.tone(),
                            subtitle = if (root is RootState.Granted) "/system, /vendor, /product and /data/adb, read with root"
                            else "Needs root access",
                            onClick = { if (root is RootState.Granted) c.settings.setSearchIndexSystem(!s.searchIndexSystem) },
                            trailing = {
                                Switch(
                                    checked = s.searchIndexSystem && root is RootState.Granted,
                                    enabled = root is RootState.Granted,
                                    onCheckedChange = c.settings::setSearchIndexSystem,
                                )
                            },
                        )
                        // Network locations: each indexed on its own, if the user wants.
                        connections.forEach { conn ->
                            val on = conn.fsId in s.searchIndexNetwork
                            GroupRow(
                                "Index ${conn.name}",
                                if (conn.type == NetType.Smb) Icons.Rounded.Lan else Icons.Rounded.Terminal,
                                if (conn.type == NetType.Smb) Accent.Teal.tone() else Accent.Purple.tone(),
                                subtitle = networkIndexText(on, netStatus[conn.fsId]),
                                onClick = { c.settings.setSearchIndexNetwork(conn.fsId, !on) },
                                trailing = { Switch(checked = on, onCheckedChange = { c.settings.setSearchIndexNetwork(conn.fsId, it) }) },
                            )
                        }
                        // Google Drive: My Drive, read whole in a few requests. "Shared with me" is still asked of Drive.
                        driveAccounts.forEach { a ->
                            val id = DriveFileSystem.idFor(a.email)
                            val on = id in s.searchIndexNetwork
                            GroupRow(
                                if (driveAccounts.size > 1) "Index Google Drive (${a.email})" else "Index Google Drive",
                                Icons.Rounded.Cloud,
                                Accent.Blue.tone(),
                                subtitle = networkIndexText(
                                    on, netStatus[id],
                                    off = "Off. Search asks Drive each time, which is slower and only matches the starts of words",
                                    what = "My Drive: ",
                                ),
                                onClick = { c.settings.setSearchIndexNetwork(id, !on) },
                                trailing = { Switch(checked = on, onCheckedChange = { c.settings.setSearchIndexNetwork(id, it) }) },
                            )
                        }
                        GroupRow(
                            "Update index now", Icons.Rounded.Refresh, Accent.Blue.tone(),
                            subtitle = if (netStatus.isNotEmpty())
                                "Every folder, network and Drive ones too. It also updates by itself: when you search, and every few hours"
                            else "It also updates by itself: when you search, and every few hours",
                            onClick = { c.index.refreshAll() },
                        )
                    }
                    GroupRow(
                        "Excluded from search", Icons.Rounded.SearchOff, Accent.Slate.tone(),
                        subtitle = s.searchExcluded.size.let { n ->
                            if (n == 0) "Nothing. Exclude a file or folder from its ⋮ menu"
                            else if (n == 1) "1 file or folder" else "$n files and folders"
                        },
                        onClick = { nav.push(Route.SearchExclusions) },
                    )
                    GroupRow(
                        "Clear recent searches", Icons.Rounded.History, Accent.Slate.tone(),
                        subtitle = if (s.recentSearches.isEmpty()) "None saved" else s.recentSearches.take(3).joinToString(", "),
                        onClick = c.settings::clearRecentSearches,
                    )
                }
            }

            section("Access")
            row {
                GroupCard {
                    GroupRow(
                        "All files access", Icons.Rounded.FolderSpecial,
                        if (access) Accent.Green.tone() else Accent.Amber.tone(),
                        subtitle = if (access) "Allowed" else "Not allowed: tap to open system settings",
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                context.startActivity(
                                    Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}")),
                                )
                            }
                        },
                    )
                    val (rootTitle, rootSub) = when (val r = root) {
                        is RootState.Granted -> "Root access granted" to "${r.provider}${r.version?.let { " $it" } ?: ""}" +
                            (rootInfo?.let { "\n$it" } ?: "")
                        RootState.Checking -> "Root access" to "Checking…"
                        is RootState.NotGranted -> "Root access not granted" to when {
                            manager != null -> "Allow Trydent Files in ${manager!!.label}, then tap Grant."
                            r.suPresent -> "su found. Tap Grant to request access."
                            else -> "If this device is rooted, tap Grant to request access."
                        }
                        RootState.Unknown -> "Root access" to "Tap to check"
                    }
                    GroupRow(
                        rootTitle,
                        if (root is RootState.Granted) Icons.Rounded.VerifiedUser else Icons.Rounded.Security,
                        if (root is RootState.Granted) Accent.Green.tone() else Accent.Red.tone(),
                        subtitle = rootSub,
                        onClick = { c.rootAccess.grant() },
                        trailing = if (root is RootState.Granted) null else {
                            { FilledTonalButton(onClick = { c.rootAccess.grant() }) { Text("Grant") } }
                        },
                    )
                    val m = manager
                    GroupRow(
                        "Root manager",
                        Icons.Rounded.AdminPanelSettings,
                        if (m != null) Accent.Amber.tone() else Accent.Slate.tone(),
                        subtitle = if (m != null) "${m.label} · ${m.pkg}\n${m.sourceText()}"
                        else "Not found. If yours is hidden or renamed, link it here.",
                        onClick = c.rootAccess::openManager,
                        trailing = {
                            TextButton(onClick = { c.rootAccess.showDialog(RootDialog.Link(openAfter = false)) }) {
                                Text(if (s.linkedManager != null) "Change" else "Link")
                            }
                        },
                    )
                }
            }

            section("Backup and restore")
            row {
                GroupCard {
                    GroupRow(
                        "Export settings", Icons.Rounded.Upload, Accent.Blue.tone(),
                        subtitle = "Save your settings, categories, default apps and connections to a file. Passwords aren't included",
                        onClick = { exportLauncher.launch(c.backup.fileName()) },
                    )
                    GroupRow(
                        "Import settings", Icons.Rounded.Download, Accent.Teal.tone(),
                        subtitle = "Restore from an exported file, on this phone or another",
                        onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
                    )
                }
            }

            section("About")
            row {
                GroupCard {
                    GroupRow(
                        "Trydent Files", Icons.Rounded.Info, Accent.Blue.tone(),
                        subtitle = "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    )
                    GroupRow(
                        "Open source libraries", Icons.Rounded.Contrast, Accent.Slate.tone(),
                        subtitle = "Jetpack Compose, Material 3, libsu, Coil, telephoto, smbj, sshj, BouncyCastle, Markdown renderer",
                    )
                }
            }
        }
    }

    importing?.let { (doc, sum) ->
        AlertDialog(
            onDismissRequest = { importing = null },
            icon = { Icon(Icons.Rounded.Download, null) },
            title = { Text("Import these settings?") },
            text = {
                Text(
                    buildString {
                        append("Exported")
                        sum.exportedAt?.let { append(" ${Format.dateTime(it)}") }
                        sum.appVersion?.let { append(" from version $it") }
                        append(".\n\n")
                        append("${sum.settings} settings")
                        if (sum.defaultApps > 0) append(", ${sum.defaultApps} default apps")
                        if (sum.customCategories > 0) append(", ${sum.customCategories} custom categories")
                        if (sum.folderSorts > 0) append(", ${sum.folderSorts} folder sort orders")
                        if (sum.connections > 0) append(", ${sum.connections} network connections (enter their passwords again)")
                        append(".\n\nThey replace your current settings. Root access and recent searches stay as they are.")
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    importing = null
                    scope.launch {
                        runCatching { c.backup.import(doc) }
                            .onSuccess { c.ops.done("Imported") }
                            .onFailure { c.ops.message("Couldn't import: ${it.message}") }
                    }
                }) { Text("Import") }
            },
            dismissButton = { TextButton(onClick = { importing = null }) { Text("Cancel") } },
        )
    }
    if (storageStyleSheet) AppBottomSheet(onDismissRequest = { storageStyleSheet = false }) {
        Text(
            "Storage card on Home",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        StorageCardStyle.entries.forEach { style ->
            Row(
                Modifier.fillMaxWidth()
                    .clickable { c.settings.setStorageCardStyle(style); storageStyleSheet = false }
                    .padding(horizontal = 24.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StorageCardThumb(style, Modifier.width(120.dp).height(56.dp))
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(style.label, style = MaterialTheme.typography.titleMedium)
                    Text(
                        style.description, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                RadioButton(selected = style == s.storageCardStyle, onClick = null)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
    if (categoryViewSheet) AppBottomSheet(onDismissRequest = { categoryViewSheet = false }) {
        Text(
            "Category view",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        CategoryViewStyle.entries.forEach { style ->
            Row(
                Modifier.fillMaxWidth()
                    .clickable { c.settings.setCategoryView(style); categoryViewSheet = false }
                    .padding(horizontal = 24.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(style.label, style = MaterialTheme.typography.titleMedium)
                    Text(
                        style.description, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(16.dp))
                RadioButton(selected = style == s.categoryView, onClick = null)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
    if (resetCategoriesDialog) AlertDialog(
        onDismissRequest = { resetCategoriesDialog = false },
        title = { Text("Reset categories?") },
        text = {
            Text(
                "Home shows the 8 standard categories again, in their usual order." +
                    if (s.customCategories.isEmpty()) ""
                    else " Your own categories leave Home but are kept: long-press a category, then Add, to show them again.",
            )
        },
        confirmButton = {
            TextButton(onClick = {
                resetCategoriesDialog = false
                c.settings.resetCategories()
                c.ops.done("Reset")
            }) { Text("Reset") }
        },
        dismissButton = { TextButton(onClick = { resetCategoriesDialog = false }) { Text("Cancel") } },
    )
    if (startDialog) StartFolderDialog(
        current = s.startFolder,
        volumes = volumes,
        onDismiss = { startDialog = false },
        onPick = { c.settings.setStartFolder(it); startDialog = false },
    )
    if (sortDialog) DefaultSortDialog(s.defaultSort, onDismiss = { sortDialog = false }) {
        c.settings.setDefaultSort(it); sortDialog = false
    }
}

/** Where the app opens: local and root folders as "Internal storage › Download", others under their connection's name. */
private fun startFolderText(c: AppContainer, loc: FsLocation, volumes: List<Volume>): String =
    if (loc.fsId == LocalFileSystem.ID || loc.fsId == RootFileSystem.ID) loc.displayPath(volumes)
    else (c.fileSystems.find(loc.fsId)?.label ?: "Not connected") +
        (if (loc.path.trim('/').isEmpty()) "" else " › " + loc.path.trim('/').replace("/", " › "))

@Composable
private fun StartFolderDialog(current: FsLocation?, volumes: List<Volume>, onDismiss: () -> Unit, onPick: (FsLocation?) -> Unit) {
    val c = LocalAppContainer.current
    val internal = FsLocation(LocalFileSystem.ID, c.storage.primaryPath)
    val download = FsLocation(LocalFileSystem.ID, c.storage.primaryPath + "/Download")
    var choosing by remember { mutableStateOf(false) }
    // The folder set now, when it's none of the shortcuts.
    val custom = current?.takeIf { it != internal && it != download }
    @Composable
    fun option(label: String, selected: Boolean, onClick: () -> Unit) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = null)
            Spacer(Modifier.width(12.dp))
            Text(label)
        }
    }
    // The picker takes the screen; the dialog comes back if it's cancelled.
    if (!choosing) AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Open at start") },
        text = {
            Column {
                option("Home", current == null) { onPick(null) }
                option("Internal storage", current == internal) { onPick(internal) }
                option("Download", current == download) { onPick(download) }
                if (custom != null) option(startFolderText(c, custom, volumes), true) { onPick(custom) }
                option("Choose a folder…", false) { choosing = true }
                Text(
                    "For a network or Google Drive folder, open it and use “Open here at start” in its ⋮ menu.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
    if (choosing) FolderPickerDialog(
        initial = listOfNotNull(current?.takeIf { it.fsId == LocalFileSystem.ID || it.fsId == RootFileSystem.ID }),
        single = true,
        onDismiss = { choosing = false },
        onDone = { picks -> choosing = false; picks.singleOrNull()?.let(onPick) },
    )
}

@Composable
private fun DefaultSortDialog(current: SortSpec, onDismiss: () -> Unit, onPick: (SortSpec) -> Unit) {
    var by by remember { mutableStateOf(current.by) }
    var desc by remember { mutableStateOf(current.descending) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Default sort order") },
        text = {
            Column {
                SortBy.entries.forEach { b ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                            if (b != by) desc = b == SortBy.Date || b == SortBy.Size
                            by = b
                        }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = by == b, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(b.label)
                    }
                }
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    listOf(false, true).forEachIndexed { i, d ->
                        SegmentedButton(
                            selected = desc == d,
                            onClick = { desc = d },
                            shape = SegmentedButtonDefaults.itemShape(i, 2),
                        ) { Text(if (d) by.descLabel else by.ascLabel) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onPick(SortSpec(by, desc)) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** A network location's line under Settings › Search. */
private fun networkIndexText(
    on: Boolean,
    st: IndexStatus?,
    off: String = "Off. Searching everywhere reads it folder by folder, which is slow on a big share",
    what: String = "",
): String = when {
    !on -> off
    st is IndexStatus.Building -> (if (st.first) "Indexing… " else "Updating… ") + "${"%,d".format(st.entries)} files and folders"
    st is IndexStatus.Ready -> buildString {
        append("$what${"%,d".format(st.files)} files, ${"%,d".format(st.dirs)} folders · ${Format.size(st.bytes)}")
        // Two lines show: a problem takes the second.
        val problem = st.problem
        if (problem != null) append("\nCouldn't update (last read ${Format.date(st.builtAt)}): $problem")
        else append("\nUpdated ${Format.date(st.builtAt)}")
        if (st.truncated) append(" · stopped at its size limit: exclude big folders you don't search to fit the rest")
    }
    st is IndexStatus.Failed -> "Couldn't index: ${st.message}"
    else -> "Starting…"
}
