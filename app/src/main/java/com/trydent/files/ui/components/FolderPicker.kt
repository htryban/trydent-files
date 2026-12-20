package com.trydent.files.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.ui.unit.IntOffset
import com.trydent.files.ui.NavTransitions
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.SdCard
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import com.trydent.files.ui.components.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.root.RootState
import com.trydent.files.core.storage.Volume
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import com.trydent.files.core.vfs.RootFileSystem
import com.trydent.files.ui.theme.Accent
import com.trydent.files.ui.theme.Tone
import kotlinx.coroutines.CancellationException

/**
 * "Internal storage › DCIM › Camera": a local path under the name of its volume. A root one
 * starts at "Root": "Root › data › local".
 */
fun FsLocation.displayPath(volumes: List<Volume>): String {
    if (fsId == RootFileSystem.ID) return if (path.trim('/').isEmpty()) "Root" else "Root › " + path.trim('/').replace("/", " › ")
    val v = volumes.filter { path == it.path || path.startsWith(it.path + "/") }.maxByOrNull { it.path.length } ?: return path
    val rest = path.removePrefix(v.path).trim('/')
    return if (rest.isEmpty()) v.label else v.label + " › " + rest.replace("/", " › ")
}

/** [a] is [b] or one of its folders, however deep. */
private fun covers(a: FsLocation, b: FsLocation) =
    a.fsId == b.fsId && (a.path == b.path || b.path.startsWith(a.path.trimEnd('/') + "/"))

private sealed interface Listing {
    data object Loading : Listing
    data class Ready(val folders: List<FileItem>) : Listing
    data class Failed(val message: String) : Listing
}

/**
 * Full-screen picker for folders on this device's storage. Each folder has a checkbox; the picks
 * stay while moving around, and Done hands them all back. Picking a folder takes in its subfolders.
 * With [single], one folder at a time (its subfolders aren't taken in). With root access, a toggle shows the whole device (as root) next to the storage volumes.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun FolderPickerDialog(
    initial: List<FsLocation>,
    onDismiss: () -> Unit,
    onDone: (List<FsLocation>) -> Unit,
    /** One folder only: a tap on a checkbox replaces the pick, and Done needs exactly one. */
    single: Boolean = false,
    /** Open here instead of the start of internal storage. */
    start: FsLocation? = null,
) {
    val c = LocalAppContainer.current
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    val root by c.root.state.collectAsStateWithLifecycle()
    val rootGranted = root is RootState.Granted
    val volumes by produceState<List<Volume>>(emptyList()) { value = c.storage.volumes() }
    val primary = FsLocation(LocalFileSystem.ID, c.storage.primaryPath)
    // A category's root folders: open where the first one is, with root shown.
    val rootPick = initial.firstOrNull { it.fsId == RootFileSystem.ID }
    var showRoot by remember { mutableStateOf(rootPick != null || start?.fsId == RootFileSystem.ID) }
    var showHidden by remember {
        mutableStateOf(settings.showHidden || initial.any { f -> f.path.split('/').any { it.startsWith(".") } })
    }
    // Null: the list of places (storage volumes, and Root when shown).
    var at by remember { mutableStateOf(start ?: if (rootPick != null && c.root.isGranted) rootPick.parent else primary) }
    val picked = remember { mutableStateListOf<FsLocation>().apply { addAll(initial) } }
    val rootShown = showRoot && rootGranted
    val volumeRoot = at?.let { loc -> loc.fsId == LocalFileSystem.ID && (loc.path == primary.path || volumes.any { it.path == loc.path }) } == true
    val up: (() -> Unit)? = when {
        at == null -> null
        volumeRoot -> if (volumes.size > 1 || rootShown) ({ at = null }) else null
        else -> ({ at = at?.parent })
    }

    fun setShowRoot(show: Boolean) {
        showRoot = show
        // Straight to the top of the device; hiding it again goes back to storage.
        if (show) at = FsLocation(RootFileSystem.ID, "/")
        else if (at == null || at?.fsId == RootFileSystem.ID) at = primary
    }

    fun toggle(loc: FsLocation) {
        if (single) {
            val was = loc in picked
            picked.clear()
            if (!was) picked += loc
            return
        }
        if (picked.remove(loc)) return
        // A folder takes in its subfolders: drop picks inside it.
        picked.removeAll { covers(loc, it) }
        picked += loc
    }

    Dialog(
        // Back goes up a folder first.
        onDismissRequest = { up?.invoke() ?: onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        DialogSystemBars()
        Scaffold(
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        if (up != null) TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Up", onClick = up)
                        else TipIconButton(Icons.Rounded.Close, "Cancel", onClick = onDismiss)
                    },
                    title = {
                        Column {
                            Text(if (single) "Choose a folder" else "Choose folders")
                            Text(
                                at?.displayPath(volumes) ?: "Storage",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.StartEllipsis,
                            )
                        }
                    },
                )
            },
            bottomBar = {
                Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                    Row(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 24.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            when (picked.size) {
                                0 -> if (single) "No folder chosen" else "No folders chosen"
                                1 -> picked[0].name
                                else -> "${picked.size} folders"
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onDismiss) { Text("Cancel") }
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = { onDone(picked.toList()) }, enabled = !single || picked.size == 1) { Text("Done") }
                    }
                }
            },
        ) { pad ->
            Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding())) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ToggleChip("Hidden folders", showHidden) { showHidden = !showHidden }
                    if (rootGranted) ToggleChip("Root storage", showRoot) { setShowRoot(!showRoot) }
                }
                // Into a folder, its listing slides in from the right; up, the folder above comes in from the left.
                AnimatedContent(
                    targetState = at,
                    modifier = Modifier.weight(1f),
                    transitionSpec = {
                        // The same motion as the app's screens: the deeper page moves the whole width, on top.
                        val spec = tween<IntOffset>(300, easing = NavTransitions.Emphasized)
                        val p = NavTransitions.PARALLAX
                        if (isInside(targetState, initialState)) {
                            slideInHorizontally(spec) { it } togetherWith slideOutHorizontally(spec) { -it / p }
                        } else {
                            (slideInHorizontally(spec) { -it / p } togetherWith slideOutHorizontally(spec) { it })
                                .apply { targetContentZIndex = -1f }
                        }
                    },
                    contentKey = { it?.let { l -> l.fsId + ":" + l.path } ?: "" },
                    label = "folder",
                ) { shown ->
                    val listing = rememberListing(shown, showHidden)
                    // Opaque, so the page underneath doesn't show through while they slide.
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    PickerContent(
                        at = shown,
                        listing = listing,
                        volumes = volumes,
                        rootShown = rootShown,
                        picked = picked,
                        bottom = pad.calculateBottomPadding(),
                        onOpen = { at = it },
                        onToggle = ::toggle,
                        single = single,
                    )
                    }
                }
            }
        }
    }
}

/** Whether [inner] is a folder inside [outer] (null, the list of places, holds everything). */
private fun isInside(inner: FsLocation?, outer: FsLocation?): Boolean {
    if (inner == null) return false
    if (outer == null) return true
    return inner.fsId == outer.fsId && inner.path.trimEnd('/').startsWith(outer.path.trimEnd('/') + "/")
}

/** The folders in [at] (nothing to list for the places). */
@Composable
private fun rememberListing(at: FsLocation?, showHidden: Boolean): Listing {
    val c = LocalAppContainer.current
    val listing by produceState<Listing>(Listing.Loading, at, showHidden) {
        val loc = at ?: return@produceState
        value = Listing.Loading
        value = try {
            Listing.Ready(
                c.fileSystems[loc].list(loc.path)
                    .filter { it.isDirectory && (showHidden || !it.isHidden) }
                    .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Listing.Failed(e.message ?: "Couldn't open this folder")
        }
    }
    return listing
}

@Composable
private fun ToggleChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = if (selected) {
            { Icon(Icons.Rounded.Check, null, Modifier.size(FilterChipDefaults.IconSize)) }
        } else null,
    )
}

/** The places ([at] null) or the folders in [at], each with its checkbox. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PickerContent(
    at: FsLocation?,
    listing: Listing,
    volumes: List<Volume>,
    rootShown: Boolean,
    picked: List<FsLocation>,
    bottom: Dp,
    onOpen: (FsLocation) -> Unit,
    onToggle: (FsLocation) -> Unit,
    single: Boolean,
) {
    val loc = at
    if (loc == null) {
        LazyColumn(contentPadding = PaddingValues(bottom = bottom)) {
            items(volumes, key = { it.path }) { v ->
                PickerRow(
                    icon = when {
                        v.primary -> Icons.Rounded.PhoneAndroid
                        v.label.contains("USB", true) -> Icons.Rounded.Usb
                        else -> Icons.Rounded.SdCard
                    },
                    title = v.label,
                    subtitle = "${Format.size(v.freeBytes)} free of ${Format.size(v.totalBytes)}",
                    onOpen = { onOpen(v.location) },
                )
            }
            if (rootShown) item(key = "\u0000root") {
                PickerRow(
                    icon = Icons.Rounded.Security,
                    title = "Root",
                    subtitle = "The whole device, as root",
                    tone = Accent.Red.tone(),
                    onOpen = { onOpen(FsLocation(RootFileSystem.ID, "/")) },
                )
            }
        }
        return
    }
    when (val l = listing) {
        Listing.Loading -> Box(Modifier.fillMaxSize().padding(bottom = bottom), contentAlignment = Alignment.Center) { LoadingIndicator() }
        is Listing.Failed -> EmptyState(Icons.Rounded.FolderOff, "Can't open this folder", l.message, Modifier.padding(bottom = bottom))
        is Listing.Ready -> LazyColumn(contentPadding = PaddingValues(bottom = bottom + 8.dp)) {
            item(key = "\u0000this") {
                val inherited = !single && picked.any { it != loc && covers(it, loc) }
                PickerRow(
                    icon = Icons.Rounded.Folder,
                    title = "This folder",
                    subtitle = if (inherited) "Included: a folder above it is chosen" else loc.displayPath(volumes).substringAfterLast(" › "),
                    checked = inherited || loc in picked,
                    checkEnabled = !inherited,
                    onCheck = { onToggle(loc) },
                    highlight = true,
                )
                HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }
            if (l.folders.isEmpty()) item(key = "\u0000empty") {
                Text(
                    "No folders inside",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp),
                )
            }
            items(l.folders, key = { it.path }) { f ->
                val inherited = !single && picked.any { covers(it, loc) }
                PickerRow(
                    icon = Icons.Rounded.Folder,
                    title = f.name,
                    subtitle = f.childCount?.let(Format::items),
                    checked = inherited || f.location in picked,
                    checkEnabled = !inherited,
                    onCheck = { onToggle(f.location) },
                    onOpen = { onOpen(f.location) },
                )
            }
        }
    }
}

@Composable
private fun PickerRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    checked: Boolean? = null,
    checkEnabled: Boolean = true,
    onCheck: (() -> Unit)? = null,
    onOpen: (() -> Unit)? = null,
    highlight: Boolean = false,
    tone: Tone? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = onOpen != null || checkEnabled) { (onOpen ?: onCheck)?.invoke() }
            .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(icon, tone ?: if (highlight) primaryTone() else Accent.Blue.tone(), size = 40.dp)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            if (subtitle != null) Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (checked != null) {
            Checkbox(checked = checked, enabled = checkEnabled, onCheckedChange = { onCheck?.invoke() })
        }
        if (onOpen != null) {
            Icon(
                Icons.AutoMirrored.Rounded.KeyboardArrowRight, null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 8.dp),
            )
        }
    }
}
