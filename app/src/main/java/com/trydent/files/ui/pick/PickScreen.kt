package com.trydent.files.ui.pick

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOff
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.SdCard
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.provide.FilesProvider
import com.trydent.files.core.provide.MimeFilter
import com.trydent.files.core.provide.PickPlace
import com.trydent.files.core.provide.pickPlaces
import com.trydent.files.core.settings.SortBy
import com.trydent.files.core.settings.SortSpec
import com.trydent.files.core.storage.Category
import com.trydent.files.core.storage.CategorySource
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.ui.browser.FileRow
import com.trydent.files.ui.components.AppBottomSheet
import com.trydent.files.ui.components.EmptyState
import com.trydent.files.ui.components.GroupCard
import com.trydent.files.ui.components.GroupRow
import com.trydent.files.ui.components.Scaffold
import com.trydent.files.ui.components.TipIconButton
import com.trydent.files.ui.components.primaryTone
import com.trydent.files.ui.components.sortFiles
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import kotlinx.coroutines.CancellationException

/** What another app asked for. */
class PickRequest(val appName: String?, val filter: MimeFilter, val multiple: Boolean, val localOnly: Boolean)

private sealed interface Listing {
    data object Loading : Listing
    data class Ready(val items: List<FileItem>) : Listing
    data class Failed(val message: String) : Listing
}

/** "Ask" mode: which picker to use this time. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AskPickerSheet(request: PickRequest, onTrydent: () -> Unit, onSystem: () -> Unit, onDismiss: () -> Unit) {
    AppBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Text(
                request.appName?.let { "Choose a file for $it with" } ?: "Choose a file with",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(start = 8.dp, bottom = 16.dp),
            )
            GroupCard {
                GroupRow("Trydent Files", Icons.Rounded.Folder, primaryTone(), subtitle = "This device, your servers and clouds", onClick = onTrydent)
                GroupRow("Android's file picker", Icons.Rounded.PhoneAndroid, Accent.Slate.tone(), subtitle = "Also lists other apps that share files", onClick = onSystem)
            }
        }
    }
}

/** A plain browser for choosing one file (a tap) or, where the app takes them, several (hold the first one). */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PickScreen(request: PickRequest, onPick: (List<FileItem>) -> Unit, onSystem: () -> Unit, onClose: () -> Unit) {
    val c = LocalAppContainer.current
    val s by c.settings.settings.collectAsStateWithLifecycle()
    val places by produceState<List<PickPlace>>(emptyList()) {
        value = c.pickPlaces().filter { !(request.localOnly && it.remote) }
    }
    val downloads = remember { Category.Downloads.folder() }
    // Null: the files that arrived lately, from anywhere on the device.
    var at by remember { mutableStateOf<FsLocation?>(null) }
    /** The chip the current folder was reached from; Up stops there. */
    var top by remember { mutableStateOf<FsLocation?>(null) }
    var retry by remember { mutableStateOf(0) }
    var filter by remember { mutableStateOf<String?>(null) }
    val picked = remember { mutableStateListOf<FileItem>() }

    fun go(to: FsLocation?, from: FsLocation? = top) { at = to; top = from; filter = null }

    val sort = if (at == null) SortSpec(SortBy.Added, true) else s.defaultSort
    val listing by produceState<Listing>(Listing.Loading, at, retry, s.showHidden) {
        value = Listing.Loading
        val loc = at
        value = try {
            Listing.Ready(
                if (loc == null) {
                    sortFiles(c.categories.items(CategorySource.Builtin(Category.Recents), s.showHidden), sort, false)
                        .filter { !it.isDirectory && request.filter.accepts(it) }
                } else {
                    val fs = c.fileSystems[loc]
                    sortFiles(
                        fs.list(loc.path).filter { (s.showHidden || !it.isHidden) && FilesProvider.pickable(fs, it) },
                        sort, s.foldersFirst,
                    )
                },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Listing.Failed(e.message ?: "Couldn't open this folder")
        }
    }

    val up: (() -> Unit)? = at?.takeIf { it != top }?.parent?.let { parent -> { go(parent) } }
    BackHandler(enabled = picked.isNotEmpty() || filter != null || up != null) {
        when {
            filter != null -> filter = null
            picked.isNotEmpty() -> picked.clear()
            else -> up?.invoke()
        }
    }

    fun toggle(item: FileItem) {
        if (!picked.removeAll { it.location == item.location }) picked += item
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Scaffold(
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        if (up != null) TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Up", onClick = up)
                        else TipIconButton(Icons.Rounded.Close, "Cancel", onClick = onClose)
                    },
                    title = {
                        Column {
                            Text(
                                (if (request.multiple) "Choose files" else "Choose a file") + (request.appName?.let { " for $it" } ?: ""),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                when {
                                    at != null && at != top -> at!!.name
                                    request.multiple -> "Hold a file to choose several"
                                    else -> "Tap a file to attach it"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                            )
                        }
                    },
                    actions = {
                        TipIconButton(Icons.Rounded.Search, "Find by name in this list", onClick = { filter = if (filter == null) "" else null })
                        TipIconButton(Icons.Rounded.SwapHoriz, "Use Android's file picker", onClick = onSystem)
                    },
                )
            },
            bottomBar = {
                if (picked.isNotEmpty()) Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                    Row(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 24.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (picked.size == 1) picked[0].name else "${picked.size} files",
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { picked.clear() }) { Text("Clear") }
                        Button(onClick = { onPick(picked.toList()) }) { Text("Attach") }
                    }
                }
            },
        ) { pad ->
            Column(Modifier.fillMaxSize().padding(top = pad.calculateTopPadding()).imePadding()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PlaceChip("Recent", Icons.Rounded.History, at == null) { go(null, null) }
                    if (downloads != null) PlaceChip("Downloads", Icons.Rounded.Download, at != null && top == downloads) { go(downloads, downloads) }
                    places.forEach { p ->
                        key(p.location) {
                            PlaceChip(
                                p.label,
                                when (p.kind) {
                                    PickPlace.Kind.Device -> Icons.Rounded.PhoneAndroid
                                    PickPlace.Kind.Card -> Icons.Rounded.SdCard
                                    PickPlace.Kind.Network -> Icons.Rounded.Dns
                                    PickPlace.Kind.Cloud -> Icons.Rounded.Cloud
                                },
                                at != null && top == p.location,
                            ) { go(p.location, p.location) }
                        }
                    }
                }
                filter?.let { text ->
                    val focus = remember { FocusRequester() }
                    LaunchedEffect(Unit) { focus.requestFocus() }
                    OutlinedTextField(
                        value = text, onValueChange = { filter = it }, singleLine = true,
                        placeholder = { Text("Name contains…") },
                        leadingIcon = { Icon(Icons.Rounded.Search, null) },
                        shape = MaterialTheme.shapes.large,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).focusRequester(focus),
                    )
                }
                val bottom = pad.calculateBottomPadding()
                when (val l = listing) {
                    Listing.Loading -> Box(Modifier.fillMaxSize().padding(bottom = bottom), contentAlignment = Alignment.Center) { LoadingIndicator() }
                    is Listing.Failed -> EmptyState(
                        Icons.Rounded.FolderOff, "Can't open this folder", l.message, Modifier.padding(bottom = bottom),
                    ) { Button(onClick = { retry++ }) { Text("Try again") } }
                    is Listing.Ready -> {
                        val shown = filter?.trim()?.takeIf { it.isNotEmpty() }
                            ?.let { q -> l.items.filter { it.name.contains(q, ignoreCase = true) } } ?: l.items
                        if (shown.isEmpty()) EmptyState(
                            Icons.Rounded.SearchOff,
                            if (!filter.isNullOrBlank()) "Nothing by that name here" else if (at == null) "Nothing recent to attach" else "This folder is empty",
                            modifier = Modifier.padding(bottom = bottom),
                        ) else key(at) {
                            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = bottom + 8.dp)) {
                                items(shown, key = { it.location.toString() }) { item ->
                                    val usable = item.isDirectory || request.filter.accepts(item)
                                    FileRow(
                                        item, c.fileSystems.find(item.location.fsId),
                                        selected = picked.any { it.location == item.location },
                                        selecting = true, // no ⋮ button here
                                        showPermissions = false,
                                        onClick = {
                                            when {
                                                item.isDirectory -> go(item.location)
                                                !usable -> {}
                                                picked.isNotEmpty() -> toggle(item)
                                                else -> onPick(listOf(item))
                                            }
                                        },
                                        onLongClick = { if (request.multiple && usable && !item.isDirectory) toggle(item) },
                                        onMore = {},
                                        // Not a type the app takes: shown, so the folder looks like itself, but faded.
                                        modifier = if (usable) Modifier else Modifier.alpha(0.38f),
                                        sortBy = sort.by,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaceChip(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected, onClick = onClick, label = { Text(label) },
        leadingIcon = { Icon(icon, null, Modifier.size(FilterChipDefaults.IconSize)) },
    )
}
