package com.trydent.files.ui.settings

import android.content.Intent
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
import com.trydent.files.ui.components.ExclusionsDialog
import com.trydent.files.ui.components.GroupCard
import com.trydent.files.ui.components.GroupRow
import com.trydent.files.ui.components.SectionHeader
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Bolt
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
    var exclusionsDialog by remember { mutableStateOf(false) }
    val folderOrders by c.folderSort.orders.collectAsStateWithLifecycle()
    val indexStatus by c.index.status.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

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
            modifier = Modifier.fillMaxSize().widthIn(max = 960.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding(), bottom = 96.dp),
        ) {
            item { SectionHeader("Appearance") }
            item {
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
                }
            }

            item { SectionHeader("Browsing") }
            item {
                GroupCard {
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

            item { SectionHeader("Search") }
            item {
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
                        GroupRow(
                            "Update index now", Icons.Rounded.Refresh, Accent.Blue.tone(),
                            subtitle = "It also updates by itself: when you search, and every few hours",
                            onClick = { scope.launch { c.index.refresh() } },
                        )
                    }
                    GroupRow(
                        "Excluded from search", Icons.Rounded.SearchOff, Accent.Slate.tone(),
                        subtitle = s.searchExcluded.let { ex ->
                            if (ex.isEmpty()) "Nothing. Exclude a file or folder from its ⋮ menu"
                            else "${ex.size} · " + ex.take(3).joinToString(", ") { it.name } + if (ex.size > 3) "…" else ""
                        },
                        onClick = { exclusionsDialog = true },
                    )
                    GroupRow(
                        "Clear recent searches", Icons.Rounded.History, Accent.Slate.tone(),
                        subtitle = if (s.recentSearches.isEmpty()) "None saved" else s.recentSearches.take(3).joinToString(", "),
                        onClick = c.settings::clearRecentSearches,
                    )
                }
            }

            item { SectionHeader("Access") }
            item {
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

            item { SectionHeader("About") }
            item {
                GroupCard {
                    GroupRow(
                        "Trydent Files", Icons.Rounded.Info, Accent.Blue.tone(),
                        subtitle = "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    )
                    GroupRow(
                        "Open source libraries", Icons.Rounded.Contrast, Accent.Slate.tone(),
                        subtitle = "Jetpack Compose, Material 3, libsu, Coil",
                    )
                }
            }
        }
    }

    if (exclusionsDialog) ExclusionsDialog(onDismiss = { exclusionsDialog = false })
    if (sortDialog) DefaultSortDialog(s.defaultSort, onDismiss = { sortDialog = false }) {
        c.settings.setDefaultSort(it); sortDialog = false
    }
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

