package com.trydent.files.ui.trash

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.RestoreFromTrash
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import com.trydent.files.ui.components.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.storage.TrashSource
import com.trydent.files.core.storage.TrashedItem
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileSystem
import com.trydent.files.core.vfs.RootFileSystem
import com.trydent.files.ui.modzip.rememberDeviceRooted
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.browser.FileThumb
import com.trydent.files.ui.browser.SheetAction
import com.trydent.files.ui.cleanup.folderLabel
import com.trydent.files.ui.components.AppBottomSheet
import com.trydent.files.ui.components.EmptyState
import com.trydent.files.ui.components.PropRow
import com.trydent.files.ui.components.TipIconButton
import com.trydent.files.ui.components.tone
import com.trydent.files.ui.theme.Accent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private const val DAY_MS = 86_400_000L

/** "Today", "1 day left", "12 days left". */
private fun daysLeft(expiresAt: Long, now: Long): String {
    val d = ((expiresAt - now) / DAY_MS).toInt()
    return when {
        d <= 0 -> "Today"
        d == 1 -> "1 day left"
        else -> "$d days left"
    }
}

/**
 * The trash: what was deleted on this device (by this app or others) from Android's trash, plus what this app
 * deleted as root from /data/trydent-trash, soonest to expire first.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun TrashScreen() {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val primary = c.storage.primaryPath
    val androidChanges by c.trash.changes.collectAsStateWithLifecycle()
    val rootChanges by c.rootTrash.changes.collectAsStateWithLifecycle()
    val changes = androidChanges + rootChanges
    val rooted = rememberDeviceRooted()
    /** Root is set up but its trash couldn't be read (root isn't available right now). */
    var rootHidden by remember { mutableStateOf(false) }

    var items by remember { mutableStateOf<List<TrashedItem>?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    /** Folder sizes, walked in the background (MediaStore has none for a folder). */
    val stats = remember { mutableStateMapOf<String, Pair<Long, Int>>() }
    val selected = remember { mutableStateListOf<String>() }
    var sheet by remember { mutableStateOf<TrashedItem?>(null) }
    var confirmDelete by remember { mutableStateOf<List<TrashedItem>?>(null) }
    var confirmEmpty by remember { mutableStateOf(false) }

    suspend fun load(sweep: Boolean) {
        if (sweep) {
            runCatching { c.trash.sweep() }
            runCatching { c.rootTrash.sweep() }
        }
        val android = runCatching { c.trash.list() }.getOrDefault(emptyList())
        val rootList = runCatching { c.rootTrash.list() }
        rootHidden = rooted && rootList.isFailure
        val list = (android + rootList.getOrDefault(emptyList())).sortedBy { it.expiresAt }
        items = list
        selected.removeAll { key -> list.none { it.key == key } }
        // Root folders carry their size in info.json; only Android's folders are walked.
        for (i in list) if (i.isDirectory && i.source == TrashSource.Android && i.trashedPath !in stats) {
            scope.launch { stats[i.trashedPath] = c.trash.stats(i) }
        }
    }
    LaunchedEffect(changes) { load(sweep = changes == 0) }

    BackHandler(enabled = selected.isNotEmpty()) { selected.clear() }

    val now = remember(items) { System.currentTimeMillis() }
    val list = items.orEmpty()
    val selecting = selected.isNotEmpty()
    fun chosen() = list.filter { it.key in selected }

    fun restore(what: List<TrashedItem>) {
        selected.clear()
        scope.launch {
            val errors = mutableListOf<String>()
            val parents = mutableSetOf<FsLocation>()
            var ok = 0
            for (it in what.filter { it.source == TrashSource.Android }) {
                try {
                    // The folder it came from may be gone since: bring it back too.
                    File(it.path).parentFile?.let { p -> withContext(Dispatchers.IO) { p.mkdirs() }; parents += FsLocation(LocalFileSystem.ID, p.path) }
                    c.trash.restore(listOf(it))
                    ok++
                } catch (e: Exception) {
                    errors += e.message ?: "Couldn't restore “${it.name}”"
                }
            }
            val fromRoot = what.filter { it.source == TrashSource.Root }
            if (fromRoot.isNotEmpty()) {
                // The root trash keeps going past one that can't be restored and reports them together.
                try { c.rootTrash.restore(fromRoot); ok += fromRoot.size } catch (e: Exception) { errors += e.message ?: "Couldn't restore" }
                for (it in fromRoot) File(it.path).parent?.let { p ->
                    parents += FsLocation(RootFileSystem.ID, p)
                    if (p == "/data/media/0" || p.startsWith("/data/media/0/")) parents += FsLocation(LocalFileSystem.ID, primary + p.removePrefix("/data/media/0"))
                }
            }
            parents.forEach { c.ops.notifyChanged(it) }
            if (ok > 0) c.ops.done("Restored")
            if (errors.isNotEmpty()) c.ops.message(errors.first() + if (errors.size > 1) " (${errors.size - 1} more failed)" else "")
        }
    }

    fun deleteForever(what: List<TrashedItem>) {
        selected.clear()
        scope.launch {
            try {
                val android = what.filter { it.source == TrashSource.Android }
                val rootItems = what.filter { it.source == TrashSource.Root }
                if (android.isNotEmpty()) c.trash.deleteForever(android)
                if (rootItems.isNotEmpty()) c.rootTrash.deleteForever(rootItems)
                c.ops.done("Deleted")
            } catch (e: Exception) {
                c.ops.message(e.message ?: "Couldn't delete")
            }
        }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text(if (selecting) "${selected.size} selected" else "Trash") },
                navigationIcon = {
                    if (selecting) TipIconButton(Icons.Rounded.Close, "Clear selection", onClick = { selected.clear() })
                    else TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = { nav.back() })
                },
                actions = {
                    if (selecting) {
                        TipIconButton(Icons.Rounded.RestoreFromTrash, "Restore", onClick = { restore(chosen()) })
                        TipIconButton(Icons.Rounded.DeleteForever, "Delete forever", onClick = { confirmDelete = chosen() })
                        TipIconButton(Icons.Rounded.SelectAll, "Select all", onClick = {
                            selected.clear(); selected.addAll(list.map { it.key })
                        })
                    } else {
                        TipIconButton(Icons.Rounded.DeleteSweep, "Empty trash", onClick = { confirmEmpty = true }, enabled = list.isNotEmpty())
                    }
                },
                scrollBehavior = scroll,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
            )
        },
    ) { pad ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { scope.launch { refreshing = true; load(sweep = true); refreshing = false } },
            modifier = Modifier.fillMaxSize().padding(top = pad.calculateTopPadding()),
        ) {
            when {
                items == null -> {}
                list.isEmpty() -> EmptyState(
                    Icons.Rounded.Delete, "Nothing in the trash",
                    "Files you delete on this device wait here for 30 days." +
                        if (rootHidden) "\nRoot items are hidden until root access is available." else "",
                    Modifier.verticalScroll(rememberScrollState()),
                    tone = Accent.Red.tone(),
                )
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize().widthIn(max = 960.dp),
                    contentPadding = PaddingValues(start = 8.dp, end = 8.dp, bottom = pad.calculateBottomPadding() + 24.dp),
                ) {
                    item(key = "info") {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)
                                .clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerLow).padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Info, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Spacer(Modifier.width(16.dp))
                            Text(
                                "Items stay here for 30 days. Google Files, Photos and other apps share this trash." +
                                    (if (list.any { it.source == TrashSource.Root }) " Root items are kept in /data/trydent-trash." else "") +
                                    (if (rootHidden) "\nRoot items are hidden until root access is available." else ""),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    items(list, key = { it.key }) { t ->
                        val isSel = t.key in selected
                        val size = itemSize(t, stats)
                        TrashRow(
                            t, isSel, size, left = daysLeft(t.expiresAt, now),
                            folder = if (t.source == TrashSource.Root) File(t.path).parent.orEmpty()
                            else FsLocation(LocalFileSystem.ID, t.path).folderLabel(primary),
                            fs = if (t.source == TrashSource.Root) c.rootFs else c.localFs,
                            onClick = { if (selecting) { if (isSel) selected.remove(t.key) else selected.add(t.key) } else sheet = t },
                            onLongClick = { if (!isSel) selected.add(t.key) },
                        )
                    }
                }
            }
        }
    }

    sheet?.let { t ->
        val size = itemSize(t, stats)
        AppBottomSheet(
            onDismissRequest = { sheet = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(Modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
                Row(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FileThumb(t.toThumbItem(), if (t.source == TrashSource.Root) c.rootFs else c.localFs, size = 52.dp)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
                        Text(
                            "${sizeText(t, size)} · ${daysLeft(t.expiresAt, now)}",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp, horizontal = 24.dp))
                SheetAction(Icons.Rounded.RestoreFromTrash, "Restore") { sheet = null; restore(listOf(t)) }
                SheetAction(Icons.Rounded.FolderOpen, "Show folder") {
                    sheet = null
                    val parent = File(t.path).parent
                    if (parent == null) c.ops.message("That folder no longer exists")
                    else if (t.source == TrashSource.Root) scope.launch {
                        if (runCatching { c.rootFs.exists(parent) }.getOrDefault(false)) nav.browse(FsLocation(RootFileSystem.ID, parent))
                        else c.ops.message("That folder no longer exists")
                    }
                    else if (File(parent).exists()) nav.browse(FsLocation(LocalFileSystem.ID, parent))
                    else c.ops.message("That folder no longer exists")
                }
                SheetAction(Icons.Rounded.DeleteForever, "Delete forever", danger = true) { sheet = null; confirmDelete = listOf(t) }
                HorizontalDivider(Modifier.padding(vertical = 8.dp, horizontal = 24.dp))
                Column(Modifier.padding(horizontal = 24.dp)) {
                    PropRow("Original location", t.path)
                    PropRow("Deleted for good on", Format.date(t.expiresAt))
                }
            }
        }
    }

    confirmDelete?.let { what ->
        val noun = if (what.size == 1) "“${what[0].name}”" else "${what.size} items"
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            icon = { Icon(Icons.Rounded.DeleteForever, null) },
            title = { Text("Delete $noun for good?") },
            text = { Text("This can't be undone.") },
            confirmButton = {
                TextButton(onClick = { confirmDelete = null; deleteForever(what) }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }

    if (confirmEmpty) {
        AlertDialog(
            onDismissRequest = { confirmEmpty = false },
            icon = { Icon(Icons.Rounded.DeleteSweep, null) },
            title = { Text("Empty the trash?") },
            text = {
                val nRoot = list.count { it.source == TrashSource.Root }
                val nAndroid = list.size - nRoot
                val what = when {
                    nRoot == 0 -> "${Format.items(nAndroid)} from Android's trash"
                    nAndroid == 0 -> "${nRoot} root ${if (nRoot == 1) "item" else "items"}"
                    else -> "${Format.items(nAndroid)} from Android's trash and $nRoot root ${if (nRoot == 1) "item" else "items"}"
                }
                Text("Delete $what for good? This can't be undone." + if (nAndroid > 0) " Items from other apps in this trash go too." else "")
            },
            confirmButton = {
                TextButton(onClick = { confirmEmpty = false; deleteForever(list) }) { Text("Empty trash", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmEmpty = false }) { Text("Cancel") } },
        )
    }
}

/** Bytes and file count to show: Android's folders are walked ([stats]); a root folder's size is in its info file, with no count. */
private fun itemSize(t: TrashedItem, stats: Map<String, Pair<Long, Int>>): Pair<Long, Int>? = when {
    !t.isDirectory -> t.size to 1
    t.source == TrashSource.Root -> t.size to -1
    else -> stats[t.trashedPath]
}

/** What a thumbnail loads from: the file where it sits now (renamed `.trashed-…`, or in the root trash), not its original path. */
private fun TrashedItem.toThumbItem() = FileItem(
    location = FsLocation(if (source == TrashSource.Root) RootFileSystem.ID else LocalFileSystem.ID, trashedPath),
    isDirectory = isDirectory, size = size, lastModified = 0L, mimeType = mime,
)

private fun sizeText(t: TrashedItem, size: Pair<Long, Int>?): String = when {
    !t.isDirectory -> Format.size(t.size)
    size == null -> "Folder"
    size.second < 0 -> "Folder · ${Format.size(size.first)}"
    else -> "${Format.items(size.second)} · ${Format.size(size.first)}"
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TrashRow(
    t: TrashedItem,
    selected: Boolean,
    size: Pair<Long, Int>?,
    folder: String,
    left: String,
    fs: FileSystem,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 0.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FileThumb(t.toThumbItem(), fs, size = 46.dp, selected = selected)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(t.name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                if (t.source == TrashSource.Root) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Root",
                        Modifier.clip(RoundedCornerShape(6.dp)).background(MaterialTheme.colorScheme.tertiaryContainer).padding(horizontal = 6.dp, vertical = 1.dp),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onTertiaryContainer, maxLines = 1,
                    )
                }
            }
            Text(
                folder.ifEmpty { "Internal storage" },
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
            )
            Text(
                "${sizeText(t, size)} · $left",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
            )
        }
    }
}
