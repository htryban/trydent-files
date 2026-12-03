package com.trydent.files.ui.home

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Search
import androidx.compose.foundation.shape.CircleShape
import com.trydent.files.core.search.SearchOrigin
import androidx.compose.material.icons.rounded.SdCard
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.trydent.files.AppContainer
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.root.ManagerApp
import com.trydent.files.core.root.ManagerKind
import com.trydent.files.core.root.ModulesState
import com.trydent.files.core.root.RootState
import com.trydent.files.core.storage.Category
import com.trydent.files.core.storage.CategoryStats
import com.trydent.files.core.storage.Volume
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.RootFileSystem
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.Route
import com.trydent.files.ui.Tab
import com.trydent.files.ui.components.GroupCard
import com.trydent.files.ui.components.GroupRow
import com.trydent.files.ui.components.IconTile
import com.trydent.files.ui.components.Pill
import com.trydent.files.ui.components.SectionHeader
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import com.trydent.files.ui.theme.Tone
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeState(
    val hasAccess: Boolean = true,
    val volumes: List<Volume> = emptyList(),
    val categories: Map<Category, CategoryStats?> = Category.entries.associateWith { null },
)

class HomeViewModel(private val c: AppContainer) : ViewModel() {
    private val _state = MutableStateFlow(HomeState())
    val state = _state.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            val access = c.storage.hasAllFilesAccess
            _state.update { it.copy(hasAccess = access, volumes = c.storage.volumes()) }
            if (access) Category.entries.forEach { cat ->
                launch {
                    val s = c.categories.stats(cat)
                    _state.update { it.copy(categories = it.categories + (cat to s)) }
                }
            }
        }
    }
}

private val Category.icon: ImageVector
    get() = when (this) {
        Category.Downloads -> Icons.Rounded.Download
        Category.Images -> Icons.Rounded.Image
        Category.Videos -> Icons.Rounded.Movie
        Category.Audio -> Icons.Rounded.MusicNote
        Category.Documents -> Icons.Rounded.Description
        Category.Apps -> Icons.Rounded.Android
    }

private val Category.accent: Accent
    get() = when (this) {
        Category.Downloads -> Accent.Blue
        Category.Images -> Accent.Green
        Category.Videos -> Accent.Red
        Category.Audio -> Accent.Orange
        Category.Documents -> Accent.Purple
        Category.Apps -> Accent.Teal
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen() {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val vm = viewModel { HomeViewModel(c) }
    val state by vm.state.collectAsStateWithLifecycle()
    val root by c.root.state.collectAsStateWithLifecycle()
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    val manager by c.rootAccess.manager.collectAsStateWithLifecycle()
    val modules by c.modules.state.collectAsStateWithLifecycle()
    val busy by c.rootAccess.busy.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    LifecycleResumeEffect(Unit) {
        vm.refresh()
        // Module counts on the root card: modules may have changed in the manager meanwhile.
        if (c.root.isGranted) scope.launch { c.modules.refresh() }
        onPauseOrDispose { }
    }

    val legacyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.refresh()
    }
    val requestAccess = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
            runCatching { context.startActivity(intent) }
                .onFailure { context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
        } else {
            legacyPermission.launch(
                arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE, android.Manifest.permission.WRITE_EXTERNAL_STORAGE),
            )
        }
        Unit
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text("Files") },
                scrollBehavior = scroll,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
    ) { pad ->
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val columns = if (maxWidth > 600.dp) 3 else 2
            LazyColumn(
                modifier = Modifier.widthIn(max = 960.dp).fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp, end = 16.dp,
                    top = pad.calculateTopPadding(), bottom = pad.calculateBottomPadding() + 96.dp,
                ),
            ) {
                // One always-present item for everything above Categories: LazyColumn anchors its
                // scroll position to the first item, so content arriving late must not insert above it.
                item(key = "top") {
                    Column {
                        SearchPill(onClick = { nav.search(SearchOrigin()) })
                        if (!state.hasAccess) AccessCard(onAllow = requestAccess)
                        val primary = state.volumes.firstOrNull { it.primary }
                        if (primary != null) StorageHero(primary, onClick = { nav.browse(primary.location) })
                        else Spacer(Modifier.height(212.dp))
                        if (!settings.rootCardHidden || root is RootState.Granted) RootCard(
                            state = root,
                            manager = manager,
                            modules = modules,
                            busy = busy,
                            onHide = { c.settings.setRootCardHidden(true) },
                            onGrant = { c.rootAccess.grant() },
                            onOpenManager = c.rootAccess::openManager,
                            onModules = { nav.push(Route.RootModules) },
                            onLsposed = { nav.push(Route.Lsposed) },
                        )
                    }
                }

                item(key = "cat-h") { SectionHeader("Categories") }
                item(key = "cats") {
                    CategoryGrid(state.categories, columns) { nav.push(Route.CategoryList(it)) }
                }

                item(key = "storage-h") { SectionHeader("Storage") }
                item(key = "storage") {
                    GroupCard {
                        state.volumes.forEach { v ->
                            GroupRow(
                                title = v.label,
                                subtitle = "${Format.size(v.freeBytes)} free of ${Format.size(v.totalBytes)}",
                                icon = when {
                                    v.primary -> Icons.Rounded.PhoneAndroid
                                    v.label.contains("USB", true) -> Icons.Rounded.Usb
                                    else -> Icons.Rounded.SdCard
                                },
                                tone = if (v.primary) Accent.Blue.tone() else Accent.Amber.tone(),
                                onClick = { nav.browse(v.location) },
                                trailing = { Chevron() },
                            )
                        }
                        val granted = root is RootState.Granted
                        RootShortcut("Root directory", "/", Icons.Rounded.Security, Accent.Red.tone(), granted) {
                            if (granted) nav.browse(FsLocation(RootFileSystem.ID, "/"))
                            else c.rootAccess.grant()
                        }
                        if (granted) {
                            RootShortcut("App data", "/data/data", Icons.Rounded.FolderSpecial, Accent.Purple.tone(), true) {
                                nav.browse(FsLocation(RootFileSystem.ID, "/data/data"))
                            }
                            RootShortcut("System", "/system", Icons.Rounded.Memory, Accent.Slate.tone(), true) {
                                nav.browse(FsLocation(RootFileSystem.ID, "/system"))
                            }
                        }
                    }
                }

                item(key = "net-h") { SectionHeader("Network & cloud") }
                item(key = "net") {
                    GroupCard {
                        val soon = { nav.selectTab(Tab.Network) }
                        GroupRow("Google Drive", Icons.Rounded.Cloud, Accent.Blue.tone(), subtitle = "Cloud storage",
                            onClick = soon, trailing = { Pill("Soon", Accent.Blue.tone()) })
                        GroupRow("Network share", Icons.Rounded.Lan, Accent.Teal.tone(), subtitle = "SMB · NAS and PCs on your network",
                            onClick = soon, trailing = { Pill("Soon", Accent.Teal.tone()) })
                        GroupRow("SFTP", Icons.Rounded.Terminal, Accent.Purple.tone(), subtitle = "Files over SSH",
                            onClick = soon, trailing = { Pill("Soon", Accent.Purple.tone()) })
                        GroupRow("WebDAV & FTP", Icons.Rounded.Public, Accent.Orange.tone(), subtitle = "Nextcloud, servers",
                            onClick = soon, trailing = { Pill("Soon", Accent.Orange.tone()) })
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchPill(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp).height(56.dp),
    ) {
        Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(16.dp))
            Text("Search files", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Chevron() = Icon(
    Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null,
    tint = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
private fun RootShortcut(title: String, path: String, icon: ImageVector, tone: Tone, granted: Boolean, onClick: () -> Unit) {
    GroupRow(
        title = title,
        subtitle = path,
        icon = if (granted) icon else Icons.Rounded.Lock,
        tone = tone,
        onClick = onClick,
        trailing = { Pill("ROOT", Accent.Red.tone()) },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StorageHero(v: Volume, onClick: () -> Unit) {
    val (num, unit) = Format.sizeParts(v.usedBytes)
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconTile(
                    Icons.Rounded.PhoneAndroid,
                    Tone(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary),
                    size = 44.dp,
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(v.label, style = MaterialTheme.typography.titleMedium)
                    Text("${(v.usedFraction * 100).toInt()}% used", style = MaterialTheme.typography.bodyMedium)
                }
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null)
            }
            Spacer(Modifier.height(20.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(num, style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.SemiBold)
                Text(" $unit used", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 8.dp))
                Spacer(Modifier.weight(1f))
                Text(
                    "of ${Format.size(v.totalBytes)}",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            LinearWavyProgressIndicator(
                progress = { v.usedFraction },
                modifier = Modifier.fillMaxWidth().height(14.dp),
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f),
            )
            Spacer(Modifier.height(10.dp))
            Text("${Format.size(v.freeBytes)} free", style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun RootCard(
    state: RootState,
    manager: ManagerApp?,
    modules: ModulesState,
    busy: Boolean,
    onHide: () -> Unit,
    onGrant: () -> Unit,
    onOpenManager: () -> Unit,
    onModules: () -> Unit,
    onLsposed: () -> Unit,
) {
    val granted = state as? RootState.Granted
    val checking = state is RootState.Checking || busy
    val (title, subtitle, tone) = when {
        granted != null -> Triple(
            "Root access", "Granted · ${granted.provider}${granted.version?.let { " $it" } ?: ""}", Accent.Green.tone(),
        )
        checking -> Triple("Root access", "Checking…", Accent.Slate.tone())
        state is RootState.NotGranted -> when {
            manager?.kind == ManagerKind.Magisk -> Triple(
                "Root access available", "Tap Grant, then allow the request from ${manager.label}.", Accent.Amber.tone(),
            )
            manager != null -> Triple(
                "Root access available",
                "${manager.label} found. Tap Grant, then allow Trydent Files there.",
                Accent.Amber.tone(),
            )
            state.suPresent -> Triple("Root access available", "Tap Grant to ask for root access.", Accent.Amber.tone())
            // KernelSU and APatch hide su from apps they haven't allowed, so "nothing found" proves little.
            else -> Triple(
                "Root access",
                "If this device is rooted, tap Grant: Trydent Files opens your root manager so you can allow it.",
                Accent.Slate.tone(),
            )
        }
        else -> return
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = if (granted != null) 16.dp else 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (checking) {
                    CircularProgressIndicator(Modifier.size(40.dp).padding(8.dp), strokeWidth = 3.dp)
                } else {
                    IconTile(if (granted != null) Icons.Rounded.VerifiedUser else Icons.Rounded.Security, tone, size = 40.dp)
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (granted != null) {
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RootTile(
                        Icons.Rounded.Extension, "Modules",
                        if (modules.loaded) "${modules.modules.size} installed" else "…",
                        Accent.Purple.tone(), onModules,
                    )
                    modules.lsposed?.let { lsp ->
                        RootTile(Icons.Rounded.Layers, "LSPosed", "${lsp.modules.size} modules", Accent.Teal.tone(), onLsposed)
                    }
                    RootTile(
                        Icons.Rounded.AdminPanelSettings, manager?.label ?: "Manager",
                        if (manager != null) "Open" else "Link app",
                        Accent.Amber.tone(), onOpenManager,
                    )
                }
            } else if (!checking) {
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    if (manager != null) {
                        TextButton(onClick = onOpenManager) { Text("Open ${manager.label}", maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    } else if (state is RootState.NotGranted && !state.suPresent) {
                        TextButton(onClick = onHide) { Text("Hide") }
                    }
                    Button(onClick = onGrant) { Text("Grant") }
                }
            }
        }
    }
}

@Composable
private fun RowScope.RootTile(icon: ImageVector, title: String, subtitle: String, tone: Tone, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.weight(1f),
    ) {
        Column(Modifier.padding(14.dp)) {
            IconTile(icon, tone, size = 36.dp)
            Spacer(Modifier.height(10.dp))
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AccessCard(onAllow: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
    ) {
        Column(Modifier.padding(20.dp)) {
            Text("Allow access to your files", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(6.dp))
            Text(
                "Trydent Files needs “All files access” to browse and manage everything on your storage.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(14.dp))
            Button(onClick = onAllow) { Text("Allow") }
        }
    }
}

@Composable
private fun CategoryGrid(stats: Map<Category, CategoryStats?>, columns: Int, onClick: (Category) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Category.entries.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { cat ->
                    val s = stats[cat]
                    Surface(
                        onClick = { onClick(cat) },
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier.weight(1f),
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            IconTile(cat.icon, cat.accent.tone(), size = 44.dp)
                            Spacer(Modifier.height(14.dp))
                            Text(cat.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (s == null) "…" else if (s.count == 0) "Empty" else "${Format.items(s.count)} · ${Format.size(s.bytes)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
