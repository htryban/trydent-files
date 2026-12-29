package com.trydent.files.ui.settings

import com.trydent.files.core.cloud.oauth.CloudKind
import com.trydent.files.ui.network.accent
import com.trydent.files.ui.network.icon
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextAlign
import com.trydent.files.ui.components.LocalSearchHighlight
import com.trydent.files.ui.components.TipIconButton
import com.trydent.files.ui.components.highlighted
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AccountTree
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Backup
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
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
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material.icons.rounded.FileCopy
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import com.trydent.files.ui.components.Scaffold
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
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.SystemUpdate
import com.trydent.files.core.update.CheckPhase
import com.trydent.files.core.update.InstallPhase
import com.trydent.files.ui.update.downloadingText
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.root.RootDialog
import com.trydent.files.core.root.RootState
import com.trydent.files.ui.root.sourceText
import com.trydent.files.core.settings.ThemeMode
import com.trydent.files.ui.components.GroupCard
import com.trydent.files.ui.components.GroupRow
import com.trydent.files.ui.components.SectionHeader
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.network.accent
import com.trydent.files.ui.network.icon
import com.trydent.files.ui.theme.Accent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.rounded.PieChart
import com.trydent.files.core.settings.AfterInstall
import com.trydent.files.core.settings.PickerMode
import com.trydent.files.core.settings.CategoryViewStyle
import com.trydent.files.core.settings.StorageCardStyle
import com.trydent.files.ui.components.AppBottomSheet
import com.trydent.files.ui.home.StorageCardThumb
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Dashboard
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
    val activity = androidx.activity.compose.LocalActivity.current
    val otherDisplay = com.trydent.files.ui.rememberOtherDisplay(activity)
    var pickerModeDialog by remember { mutableStateOf(false) }
    var afterInstallDialog by remember { mutableStateOf(false) }
    var startDialog by remember { mutableStateOf(false) }
    val volumes by produceState<List<Volume>>(emptyList()) { value = c.storage.volumes() }
    val listState = rememberLazyListState()
    val sectionAt = remember { HashMap<String, Int>() }
    val connections by c.network.connections.collectAsStateWithLifecycle()
    val netStatus by c.index.networkStatus.collectAsStateWithLifecycle()
    val driveAccounts by c.drive.accounts.collectAsStateWithLifecycle()
    val upd by c.updater.state.collectAsStateWithLifecycle()
    val dropboxAccounts by c.dropbox.accounts.collectAsStateWithLifecycle()
    val onedriveAccounts by c.onedrive.accounts.collectAsStateWithLifecycle()
    var resetCategoriesDialog by remember { mutableStateOf(false) }
    var storageStyleSheet by remember { mutableStateOf(false) }
    var categoryViewSheet by remember { mutableStateOf(false) }
    val folderOrders by c.folderSort.orders.collectAsStateWithLifecycle()
    val indexStatus by c.index.status.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val nav = LocalNavigator.current
    var searching by rememberSaveable { mutableStateOf(false) }
    // A TextFieldValue, so the cursor survives opening a result and coming back.
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    val query = field.text
    // Set by the search icon only: focus and keyboard are for opening search, not for coming back to it.
    var focusPending by rememberSaveable { mutableStateOf(false) }
    // Results scroll on their own state, so the normal list keeps its place while searching.
    val searchListState = rememberLazyListState()
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    /** Leaves search: the normal list (and its bar) is exactly as it was before. */
    fun exitSearch() {
        searching = false
        field = TextFieldValue("")
        keyboard?.hide()
    }
    BackHandler(enabled = searching, onBack = ::exitSearch)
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
        if (searching) { exitSearch(); withFrameNanos { } }
        snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it > 0 }
        sectionAt[target]?.let { listState.animateScrollToItem(it) }
        nav.settingsSection = null
    }

    // The debug hook "settingsearch:<query>" opens search with the query typed.
    val wantedQuery = nav.settingsQuery
    LaunchedEffect(wantedQuery) {
        if (wantedQuery == null) return@LaunchedEffect
        field = TextFieldValue(wantedQuery, TextRange(wantedQuery.length))
        searching = true
        nav.settingsQuery = null
    }
    // Typing a new query starts at the top of its results; scrolling them puts the keyboard away.
    LaunchedEffect(query) { if (searching) searchListState.scrollToItem(0) }
    LaunchedEffect(searchListState.isScrollInProgress) {
        if (searching && searchListState.isScrollInProgress) keyboard?.hide()
    }
    LaunchedEffect(focusPending, searching) {
        if (searching && focusPending) {
            focusPending = false
            searchListState.scrollToItem(0)
            focus.requestFocus()
            keyboard?.show()
        }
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

    val rooted = com.trydent.files.ui.modzip.rememberDeviceRooted()
    // Every setting as an entry, so search can filter the same working rows the normal list shows.
    val entries = buildList {
        fun entry(section: String, title: String, terms: String, content: @Composable () -> Unit) {
            add(SettingEntry(section, title, terms, content = content))
        }
        entry("Appearance", "Theme", "dark light system mode night appearance") {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(6.dp)) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(highlighted("Theme", LocalSearchHighlight.current), style = MaterialTheme.typography.titleMedium)
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        ThemeMode.entries.forEachIndexed { i, mode ->
                            SegmentedButton(
                                selected = s.themeMode == mode,
                                onClick = { c.settings.setThemeMode(mode) },
                                shape = SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size),
                            ) { Text(highlighted(mode.name, LocalSearchHighlight.current)) }
                        }
                    }
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            entry("Appearance", "Dynamic color", "material you wallpaper accent colour colors Match your wallpaper colors") {
                GroupRow(
                    "Dynamic color", Icons.Rounded.Palette, Accent.Purple.tone(),
                    subtitle = "Match your wallpaper colors",
                    onClick = { c.settings.setDynamicColor(!s.dynamicColor) },
                    trailing = { Switch(checked = s.dynamicColor, onCheckedChange = c.settings::setDynamicColor) },
                )
            }
        }
        entry("Appearance", "Pure black", "amoled oled black dark battery Black background in dark theme") {
            GroupRow(
                "Pure black", Icons.Rounded.DarkMode, Accent.Slate.tone(),
                subtitle = "Black background in dark theme",
                onClick = { c.settings.setPureBlack(!s.pureBlack) },
                trailing = { Switch(checked = s.pureBlack, onCheckedChange = c.settings::setPureBlack) },
            )
        }
        entry("Appearance", "Navigation haptics", "vibration vibrate haptic feedback tabs A light tap under your finger when you switch tabs") {
            GroupRow(
                "Navigation haptics", Icons.Rounded.Vibration, Accent.Orange.tone(),
                subtitle = "A light tap under your finger when you switch tabs",
                onClick = { c.settings.setNavHaptics(!s.navHaptics) },
                trailing = { Switch(checked = s.navHaptics, onCheckedChange = c.settings::setNavHaptics) },
            )
        }

        entry("Appearance", "Backups tab", "backups tab navigation bar rail nav show hide scheduled backups") {
            val plansNow by c.backups.plans.collectAsStateWithLifecycle()
            val on = s.backupsTab ?: plansNow.isNotEmpty()
            GroupRow(
                "Backups tab", Icons.Rounded.Backup, Accent.Green.tone(),
                subtitle = if (s.backupsTab == null) "Shown in the navigation bar once you have a backup" else "Backups in the navigation bar, next to Settings",
                onClick = { c.settings.setBackupsTab(!on) },
                trailing = { Switch(checked = on, onCheckedChange = c.settings::setBackupsTab) },
            )
        }

        entry("Home", "Storage card", "storage usage chart pie bar grid space card") {
            GroupRow(
                "Storage card", Icons.Rounded.PieChart, Accent.Teal.tone(),
                subtitle = "${s.storageCardStyle.label}: ${s.storageCardStyle.description}",
                onClick = { storageStyleSheet = true },
            )
        }
        entry("Home", "Category view", "folders on top grouped all files strip categories") {
            GroupRow(
                "Category view", Icons.Rounded.AccountTree, Accent.Blue.tone(),
                subtitle = "${s.categoryView.label}: ${s.categoryView.description}",
                onClick = { categoryViewSheet = true },
            )
        }
        entry("Home", "Reset categories", "categories home restore default order") {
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

        entry("Home", "Reset Home layout", "sections rows order arrange rearrange move home layout restore default") {
            val changed = s.homeSections != null || s.homeRows.isNotEmpty()
            GroupRow(
                "Reset Home layout", Icons.Rounded.Dashboard, Accent.Teal.tone(),
                subtitle = if (changed) "Rearranged. Tap to put the sections and their rows back in the usual order"
                else "The usual order. Long-press a row or a section's title on Home to move it",
                onClick = {
                    if (changed) { c.settings.resetHomeLayout(); c.ops.done("Reset") }
                    else c.ops.message("Home is already in the usual order")
                },
            )
        }

        entry("Browsing", "Open at start", "start startup launch first open folder") {
            GroupRow(
                "Open at start", Icons.Rounded.Home, Accent.Green.tone(),
                subtitle = s.startFolder?.let { startFolderText(c, it, volumes) } ?: "Home",
                onClick = { startDialog = true },
            )
        }
        entry("Browsing", "Show hidden files", "hidden dot dotfiles nomedia Files and folders starting with a dot") {
            GroupRow(
                "Show hidden files", Icons.Rounded.Visibility, Accent.Blue.tone(),
                subtitle = "Files and folders starting with a dot",
                onClick = { c.settings.setShowHidden(!s.showHidden) },
                trailing = { Switch(checked = s.showHidden, onCheckedChange = c.settings::setShowHidden) },
            )
        }
        entry("Browsing", "Copy files for other apps", "copy clipboard paste messages share email other apps") {
            GroupRow(
                "Copy files for other apps", Icons.Rounded.FileCopy, Accent.Orange.tone(),
                subtitle = "Copied files can also be pasted in other apps, like Messages",
                onClick = { c.settings.setCopyForOtherApps(!s.copyForOtherApps) },
                trailing = { Switch(checked = s.copyForOtherApps, onCheckedChange = c.settings::setCopyForOtherApps) },
            )
        }
        entry("Browsing", "Hide the “Copied” popup", "clipboard overlay popup toast copied lsposed system ui") {
            GroupRow(
                "Hide the “Copied” popup", Icons.Rounded.VisibilityOff, Accent.Orange.tone(),
                subtitle = "Android's clipboard popup, for files copied here. Needs LSPosed: enable Trydent Files for System UI",
                enabled = s.copyForOtherApps,
                onClick = { c.settings.setQuietCopy(!s.quietCopy) },
                trailing = { Switch(checked = s.quietCopy, enabled = s.copyForOtherApps, onCheckedChange = c.settings::setQuietCopy) },
            )
        }
        entry("Browsing", "Use the trash", "trash recycle bin delete deleted restore undo google files photos 30 days") {
            GroupRow(
                "Use the trash", Icons.Rounded.Delete, Accent.Red.tone(),
                subtitle = "Deleted files on this device stay in Android's trash for 30 days. Shared with Google Files and Photos.",
                onClick = { c.settings.setUseTrash(!s.useTrash) },
                trailing = { Switch(checked = s.useTrash, onCheckedChange = c.settings::setUseTrash) },
            )
        }
        if (rooted) entry("Browsing", "Root trash", "root trash recycle bin app data android data system data data trydent-trash 30 days delete restore") {
            GroupRow(
                "Root trash", Icons.Rounded.Delete, Accent.Red.tone(),
                subtitle = "Files only root can reach (app data, Android/data, system data on /data) go to a trash kept in /data/trydent-trash for 30 days.",
                enabled = s.useTrash,
                onClick = { c.settings.setRootTrash(!s.rootTrash) },
                trailing = { Switch(checked = s.rootTrash, enabled = s.useTrash, onCheckedChange = c.settings::setRootTrash) },
            )
        }
        entry("Browsing", "After installing an APK", "apk install installer delete file automatically ask keep package cleanup") {
            GroupRow(
                "After installing an APK", Icons.Rounded.Android, Accent.Green.tone(),
                subtitle = s.afterInstall.label + "\nWhat happens to an APK file on this device once it's installed",
                onClick = { afterInstallDialog = true },
            )
        }
        entry("Browsing", "Folders first", "folders top directories sort") {
            GroupRow(
                "Folders first", Icons.Rounded.Folder, Accent.Teal.tone(),
                onClick = { c.settings.setFoldersFirst(!s.foldersFirst) },
                trailing = { Switch(checked = s.foldersFirst, onCheckedChange = c.settings::setFoldersFirst) },
            )
        }
        entry("Browsing", "Default sort order", "sort order name date size type ascending descending For folders you haven't sorted yourself") {
            GroupRow(
                "Default sort order", Icons.AutoMirrored.Rounded.Sort, Accent.Orange.tone(),
                subtitle = s.defaultSort.label + "\nFor folders you haven't sorted yourself",
                onClick = { sortDialog = true },
            )
        }
        entry("Browsing", "Forget folder sort orders", "sort reset folders") {
            GroupRow(
                "Forget folder sort orders", Icons.Rounded.RestartAlt, Accent.Slate.tone(),
                subtitle = if (folderOrders.isEmpty()) "No folder has its own order"
                else "${folderOrders.size} folder${if (folderOrders.size == 1) "" else "s"} sorted their own way",
                onClick = { if (folderOrders.isNotEmpty()) c.folderSort.resetAll() },
            )
        }
        entry(
            "Browsing", "Two panes on wide screens",
            "dual pane split side by side landscape unfolded fold foldable tablet wide Two folders side by side on wide screens, for quick copies between them",
        ) {
            GroupRow(
                "Two panes on wide screens", Icons.Rounded.VerticalSplit, Accent.Blue.tone(),
                subtitle = "Two folders side by side when unfolded or in landscape, for quick copies between them",
                onClick = { c.settings.setDualPane(!s.dualPane) },
                trailing = { Switch(checked = s.dualPane, onCheckedChange = c.settings::setDualPane) },
            )
        }

        if (otherDisplay != null || com.trydent.files.ui.AppWindows.secondOpen) entry(
            "Browsing", "Use the other screen too", "second screen dual screen display monitor two screens window ayn thor both",
        ) {
            val open = com.trydent.files.ui.AppWindows.secondOpen
            fun toggle() {
                if (open) com.trydent.files.ui.AppWindows.closeSecond()
                else if (otherDisplay != null && activity != null) com.trydent.files.ui.AppWindows.openSecond(activity, otherDisplay)
            }
            GroupRow(
                "Use the other screen too", Icons.Rounded.VerticalSplit, Accent.Blue.tone(),
                subtitle = "A second window over there, to copy and move files between the two screens",
                onClick = ::toggle,
                trailing = { Switch(checked = open, onCheckedChange = { toggle() }) },
            )
        }

        entry(
            "Opening files", "Default apps and viewers",
            "open with always default viewer player editor file type extension pdf pictures photos audio music video text",
        ) {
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
        entry("Opening files", "Show in Android's file picker", "attach upload documents picker provider saf side menu nas drive cloud other apps") {
            GroupRow(
                "Show in Android's file picker", Icons.Rounded.AttachFile, Accent.Blue.tone(),
                subtitle = "Your storage, servers and clouds in its ☰ menu",
                onClick = { c.settings.setShowInPicker(!s.showInPicker) },
                trailing = { Switch(checked = s.showInPicker, onCheckedChange = c.settings::setShowInPicker) },
            )
        }
        entry("Opening files", "When an app asks for a file", "attach upload choose file picker default replace lsposed system framework documents") {
            GroupRow(
                "When an app asks for a file", Icons.Rounded.AttachFile, Accent.Purple.tone(),
                subtitle = s.pickerMode.label + "\nNeeds LSPosed (System framework)",
                onClick = { pickerModeDialog = true },
            )
        }
        // Only found by searching: they live on the Default apps screen.
        addAll(builtInViewerEntries(c, s, searchOnly = true))

        entry("Search", "Search index", "index fast find database files") {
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
        }
        if (s.searchIndex) {
            entry("Search", "Include system files", "system root vendor product") {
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
            }
            // Network locations: each indexed on its own, if the user wants.
            connections.forEach { conn ->
                entry("Search", "Index ${conn.name}", "network smb ssh sftp nas share server") {
                    val on = conn.fsId in s.searchIndexNetwork
                    GroupRow(
                        "Index ${conn.name}",
                        conn.type.icon(),
                        conn.type.accent().tone(),
                        subtitle = networkIndexText(on, netStatus[conn.fsId]),
                        onClick = { c.settings.setSearchIndexNetwork(conn.fsId, !on) },
                        trailing = { Switch(checked = on, onCheckedChange = { c.settings.setSearchIndexNetwork(conn.fsId, it) }) },
                    )
                }
            }
            // Google Drive: My Drive, read whole in a few requests. "Shared with me" is still asked of Drive.
            driveAccounts.forEach { a ->
                val title = if (driveAccounts.size > 1) "Index Google Drive (${a.email})" else "Index Google Drive"
                entry("Search", title, "drive cloud google") {
                    val id = DriveFileSystem.idFor(a.email)
                    val on = id in s.searchIndexNetwork
                    GroupRow(
                        title,
                        com.trydent.files.ui.components.BrandIcons.GoogleDrive,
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
            }
            // Dropbox and OneDrive: the whole account read in a few requests, like Drive.
            CloudKind.entries.forEach { k ->
                val list = if (k == CloudKind.Dropbox) dropboxAccounts else onedriveAccounts
                list.forEach { a ->
                    val title = if (list.size > 1) "Index ${k.label} (${a.display})" else "Index ${k.label}"
                    entry("Search", title, "${k.key} cloud") {
                        val id = c.accounts(k).fsId(a.id)
                        val on = id in s.searchIndexNetwork
                        GroupRow(
                            title, k.icon(), k.accent().tone(),
                            subtitle = networkIndexText(
                                on, netStatus[id],
                                off = "Off. Search asks ${k.label} each time, which is slower and only matches whole words",
                                what = "${k.label}: ",
                            ),
                            onClick = { c.settings.setSearchIndexNetwork(id, !on) },
                            trailing = { Switch(checked = on, onCheckedChange = { c.settings.setSearchIndexNetwork(id, it) }) },
                        )
                    }
                }
            }
            entry("Search", "Update index now", "refresh rebuild reindex scan update") {
                GroupRow(
                    "Update index now", Icons.Rounded.Refresh, Accent.Blue.tone(),
                    subtitle = if (netStatus.isNotEmpty())
                        "Every folder, network and Drive ones too. It also updates by itself: when you search, and every few hours"
                    else "It also updates by itself: when you search, and every few hours",
                    onClick = { c.index.refreshAll() },
                )
            }
        }
        entry("Search", "Excluded from search", "exclude exclusions ignore skip hide") {
            GroupRow(
                "Excluded from search", Icons.Rounded.SearchOff, Accent.Slate.tone(),
                subtitle = s.searchExcluded.size.let { n ->
                    if (n == 0) "Nothing. Exclude a file or folder from its ⋮ menu"
                    else if (n == 1) "1 file or folder" else "$n files and folders"
                },
                onClick = { nav.push(Route.SearchExclusions) },
            )
        }
        entry("Search", "Clear recent searches", "history recent searches clear delete") {
            GroupRow(
                "Clear recent searches", Icons.Rounded.History, Accent.Slate.tone(),
                subtitle = if (s.recentSearches.isEmpty()) "None saved" else s.recentSearches.take(3).joinToString(", "),
                onClick = c.settings::clearRecentSearches,
            )
        }

        entry("Access", "All files access", "permission storage manage access allow") {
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
        }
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
        entry("Access", rootTitle, "root su superuser magisk kernelsu apatch grant access") {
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
        }
        entry("Access", "Root manager", "root manager magisk kernelsu apatch link") {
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

        entry(
            "Backup and restore", "Scheduled backups",
            "backup backups nas sync schedule swift scheduled copy cloud automatic Copy your files to a NAS or cloud on a schedule",
        ) {
            GroupRow(
                "Scheduled backups", Icons.Rounded.Backup, Accent.Green.tone(),
                subtitle = "Copy your files to a NAS or cloud on a schedule",
                onClick = { nav.openBackups() },
                trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
            )
        }
        entry(
            "Backup and restore", "Export settings",
            "backup export save transfer Save your settings, categories, default apps and connections to a file. Passwords aren't included",
        ) {
            GroupRow(
                "Export settings", Icons.Rounded.Upload, Accent.Blue.tone(),
                subtitle = "Save your settings, categories, default apps and connections to a file. Passwords aren't included",
                onClick = { exportLauncher.launch(c.backup.fileName()) },
            )
        }
        entry(
            "Backup and restore", "Import settings",
            "restore import backup transfer Restore from an exported file, on this phone or another",
        ) {
            GroupRow(
                "Import settings", Icons.Rounded.Download, Accent.Teal.tone(),
                subtitle = "Restore from an exported file, on this phone or another",
                onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
            )
        }

        entry("Background", "Background activity", "battery background unrestricted optimization optimisation restrictions transfer stopped kill power") {
            val ctx = androidx.compose.ui.platform.LocalContext.current
            var exempt by remember { mutableStateOf(com.trydent.files.core.ops.BatteryExemption.isExempt(ctx)) }
            LifecycleResumeEffect(Unit) {
                exempt = com.trydent.files.core.ops.BatteryExemption.isExempt(ctx)
                onPauseOrDispose { }
            }
            GroupRow(
                "Background activity", Icons.Rounded.Autorenew, Accent.Green.tone(),
                subtitle = if (exempt) "Unrestricted" else "Battery optimized: long transfers may be stopped",
                onClick = {
                    if (exempt) com.trydent.files.core.ops.BatteryExemption.openSettings(ctx)
                    else com.trydent.files.core.ops.BatteryExemption.request(ctx)
                },
                trailing = if (exempt) null else ({
                    androidx.compose.material3.Button(onClick = { com.trydent.files.core.ops.BatteryExemption.request(ctx) }) { Text("Allow") }
                }),
            )
        }

        entry("Background", "Connect Tailscale automatically", "tailscale vpn tailnet away from home backup transfer connect automatic remote nas") {
            val ts by com.trydent.files.core.net.Tailscale.state.collectAsStateWithLifecycle()
            val installed = ts != com.trydent.files.core.net.Tailscale.State.NotInstalled
            GroupRow(
                "Connect Tailscale automatically", Icons.Rounded.VpnKey, Accent.Teal.tone(),
                subtitle = if (!installed) "Tailscale isn't installed"
                else "When a backup or transfer can't reach a server at home, turn Tailscale on, and off again when it's done. Follows each backup's Wi-Fi rule.",
                enabled = installed,
                onClick = { c.settings.setAutoTailscale(!s.autoTailscale) },
                trailing = { Switch(checked = s.autoTailscale, enabled = installed, onCheckedChange = c.settings::setAutoTailscale) },
            )
        }

        entry("About", "Trydent Files", "about version build app info") {
            GroupRow(
                "Trydent Files", Icons.Rounded.Info, Accent.Blue.tone(),
                subtitle = "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            )
        }
        entry("About", "Check for updates", "update upgrade new version release github download install check") {
            val offer = upd.offer
            val phase = upd.install
            val busy = upd.check is CheckPhase.Checking || phase.busy
            GroupRow(
                "Check for updates", Icons.Rounded.SystemUpdate, Accent.Green.tone(),
                subtitle = when {
                    upd.check is CheckPhase.Checking -> "Checking…"
                    phase is InstallPhase.Downloading -> downloadingText(phase.done, phase.total)
                    phase is InstallPhase.Verifying -> "Checking the download…"
                    phase is InstallPhase.Installing -> "Installing…"
                    phase is InstallPhase.AwaitingConfirm -> "Confirm the update in the system dialog"
                    phase is InstallPhase.NeedsPermission -> "Allow Trydent Files to install updates, then try again"
                    phase is InstallPhase.Failed -> phase.message
                    upd.check is CheckPhase.Failed -> (upd.check as CheckPhase.Failed).message
                    offer != null -> "Version ${offer.version} is available"
                    upd.checkedAt > 0 -> "Up to date · checked " + checkedAgo(upd.checkedAt)
                    else -> "Look for a newer version on GitHub"
                },
                enabled = !busy,
                onClick = c.updater::checkNow,
                trailing = {
                    when {
                        phase is InstallPhase.Downloading -> androidx.compose.material3.TextButton(onClick = c.updater::cancel) { Text("Cancel") }
                        phase is InstallPhase.AwaitingConfirm -> Row {
                            androidx.compose.material3.TextButton(onClick = c.updater::cancel) { Text("Cancel") }
                            androidx.compose.material3.Button(onClick = c.updater::showPrompt) { Text("Show prompt") }
                        }
                        phase is InstallPhase.NeedsPermission -> androidx.compose.material3.Button(onClick = c.updater::openInstallPermission) { Text("Allow") }
                        offer != null && !busy -> androidx.compose.material3.Button(onClick = c.updater::install) {
                            Text(if (phase is InstallPhase.Failed) "Try again" else "Update")
                        }
                    }
                },
            )
        }
        entry("About", "Check automatically", "check for updates automatically update upgrade automatic auto startup new version release github Look for a new version when the app starts") {
            GroupRow(
                "Check automatically", Icons.Rounded.Autorenew, Accent.Green.tone(),
                subtitle = "Look for a new version when the app starts",
                onClick = { c.settings.setAutoUpdateCheck(!s.autoUpdateCheck) },
                trailing = { Switch(checked = s.autoUpdateCheck, onCheckedChange = c.settings::setAutoUpdateCheck) },
            )
        }
        entry("About", "Include pre-releases", "update upgrade beta preview prerelease pre-release release github Offer test versions too") {
            GroupRow(
                "Include pre-releases", Icons.Rounded.Science, Accent.Green.tone(),
                subtitle = "Offer test versions too",
                onClick = { c.settings.setUpdatePrereleases(!s.updatePrereleases) },
                trailing = { Switch(checked = s.updatePrereleases, onCheckedChange = c.settings::setUpdatePrereleases) },
            )
        }
        entry(
            "About", "Open source libraries",
            "licenses libraries credits open source gpl Jetpack Compose, Material 3, libsu, Coil, telephoto, smbj, sshj, BouncyCastle, Markdown renderer",
        ) {
            GroupRow(
                "Open source libraries", Icons.Rounded.Contrast, Accent.Slate.tone(),
                subtitle = "Jetpack Compose, Material 3, libsu, Coil, telephoto, smbj, sshj, BouncyCastle, Markdown renderer",
            )
        }
    }

    val words = remember(query) { searchWords(query) }
    val searchingNow = searching && words.isNotEmpty()
    val shown = if (searchingNow) entries.filter { it.matches(words) } else entries.filter { !it.searchOnly }
    // In order of first appearance, so sections keep their usual order.
    val groups = shown.groupBy { it.section }.entries.toList()

    Scaffold(
        // Off while searching, so scrolling results doesn't move the large bar's collapse state.
        modifier = if (searching) Modifier else Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            Crossfade(targetState = searching, animationSpec = tween(150), label = "settingsBar") { inSearch ->
                if (inSearch) {
                    TopAppBar(
                        title = {
                            SearchField(
                                value = field,
                                onValue = { field = it },
                                focus = focus,
                                onSearch = { keyboard?.hide() },
                            )
                        },
                        navigationIcon = { TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Close search", onClick = ::exitSearch) },
                        actions = {
                            if (query.isNotEmpty()) TipIconButton(Icons.Rounded.Close, "Clear", onClick = {
                                field = TextFieldValue("")
                                focus.requestFocus()
                            })
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
                    )
                } else {
                    com.trydent.files.ui.components.TabTopBar(
                        title = { Text("Settings") },
                        actions = { TipIconButton(Icons.Rounded.Search, "Search settings", onClick = { searching = true; focusPending = true }) },
                        scrollBehavior = scroll,
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface,
                            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                        ),
                    )
                }
            }
        },
    ) { pad ->
        CompositionLocalProvider(LocalSearchHighlight provides (if (searchingNow) words else emptyList())) {
            LazyColumn(
                state = if (searching) searchListState else listState,
                modifier = Modifier.fillMaxSize().widthIn(max = 960.dp).then(if (searching) Modifier.imePadding() else Modifier),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 24.dp),
            ) {
                if (searchingNow && groups.isEmpty()) {
                    item(key = "none") {
                        Column(
                            Modifier.fillMaxWidth().padding(top = 96.dp, start = 16.dp, end = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(
                                Icons.Rounded.SearchOff, null, Modifier.size(64.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                "No settings match “${query.trim()}”",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
                groups.forEachIndexed { i, (section, rows) ->
                    // Two items per section (header, card): a section can be scrolled to by name in the normal list.
                    if (!searchingNow) sectionAt[section.lowercase()] = i * 2
                    item(key = "h:$section") { SectionHeader(section, Modifier.animateItem()) }
                    item(key = "g:$section") {
                        GroupCard(Modifier.animateItem()) { rows.forEach { it.content() } }
                    }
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
    if (pickerModeDialog) PickerModeDialog(s.pickerMode, onDismiss = { pickerModeDialog = false }) {
        c.settings.setPickerMode(it); pickerModeDialog = false
    }
    if (afterInstallDialog) AfterInstallDialog(s.afterInstall, onDismiss = { afterInstallDialog = false }) {
        c.settings.setAfterInstall(it); afterInstallDialog = false
    }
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
private fun PickerModeDialog(current: PickerMode, onDismiss: () -> Unit, onPick: (PickerMode) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("When an app asks for a file") },
        text = {
            Column {
                PickerMode.entries.forEach { m ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onPick(m) }.padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = m == current, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(m.label)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun AfterInstallDialog(current: AfterInstall, onDismiss: () -> Unit, onPick: (AfterInstall) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("After installing an APK") },
        text = {
            Column {
                AfterInstall.entries.forEach { a ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onPick(a) }.padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = a == current, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(a.label)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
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
                            if (b != by) desc = b.descendingByDefault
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

/** The query box in the search bar: bare text on the bar, the way search reads in a Material app. */
@Composable
private fun SearchField(value: TextFieldValue, onValue: (TextFieldValue) -> Unit, focus: FocusRequester, onSearch: () -> Unit) {
    BasicTextField(
        value = value,
        onValueChange = onValue,
        singleLine = true,
        textStyle = MaterialTheme.typography.titleLarge.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        modifier = Modifier.fillMaxWidth().focusRequester(focus),
        decorationBox = { inner ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (value.text.isEmpty()) Text(
                    "Search settings",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                inner()
            }
        },
    )
}

/** "just now", "5 minutes ago", "yesterday"... for the update check's last time. */
private fun checkedAgo(at: Long): String {
    val now = System.currentTimeMillis()
    return if (now - at < 60_000) "just now"
    else android.text.format.DateUtils.getRelativeTimeSpanString(at, now, android.text.format.DateUtils.MINUTE_IN_MILLIS).toString().lowercase()
}
