package com.trydent.files.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.search.SearchExclusions
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.RootFileSystem
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.browser.displayName
import com.trydent.files.ui.theme.Accent
import java.io.File

/** Settings › Search › Excluded from search: the files and folders kept out, each with a button to search it again. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchExclusionsScreen() {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    val list = settings.searchExcluded
    val primary = c.storage.primaryPath
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = { Text("Excluded from search") },
                navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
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
            item(key = "about") {
                Text(
                    if (list.isEmpty()) "Nothing is excluded. To keep a file or folder out of search, open its ⋮ menu and pick Exclude from search."
                    else "Search skips these and everything inside them, and the indexes leave them out. " +
                        "Images, Audio and the other built-in categories leave out the ones on this device; " +
                        "your own categories still show a folder you picked. Searching from inside an excluded folder still searches it.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 16.dp),
                )
            }
            if (list.isEmpty()) item(key = "empty") {
                Box(Modifier.fillMaxWidth().height(320.dp)) {
                    EmptyState(Icons.Rounded.SearchOff, "Everything is searched")
                }
            }
            items(list, key = { SearchExclusions.encode(it) }) { loc ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp).animateItem(),
                ) {
                    ExclusionRow(loc, primary, onInclude = { c.settings.includeInSearch(loc) })
                }
            }
        }
    }
}

@Composable
private fun ExclusionRow(loc: FsLocation, primary: String, onInclude: () -> Unit) {
    val c = LocalAppContainer.current
    val device = SearchExclusions.isDevice(loc.fsId)
    val isFile = remember(loc) { device && File(loc.path).isFile }
    val where = c.fileSystems.find(loc.fsId)?.label
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconTile(
            if (isFile) Icons.AutoMirrored.Rounded.InsertDriveFile else Icons.Rounded.Folder,
            when {
                loc.fsId == RootFileSystem.ID -> Accent.Red.tone()
                !device -> Accent.Teal.tone()
                else -> Accent.Slate.tone()
            },
            size = 40.dp,
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(loc.displayName(primary), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text(
                trail(loc, primary, if (device) null else where ?: "Not connected"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.StartEllipsis,
            )
        }
        IconButton(onClick = onInclude) { Icon(Icons.Rounded.Close, "Search “${loc.name}” again") }
    }
}

/**
 * Where it is: "Internal storage › Android", "RAFT › media" on a network location, or the raw
 * parent path elsewhere on the device.
 */
private fun trail(loc: FsLocation, primary: String, network: String?): String {
    val parent = loc.path.trimEnd('/').substringBeforeLast('/', "").ifEmpty { "/" }
    return when {
        network != null -> (listOf(network) + parent.split('/').filter { it.isNotEmpty() }).joinToString(" › ")
        parent == primary -> "Internal storage"
        parent.startsWith("$primary/") -> "Internal storage › " + parent.removePrefix("$primary/").replace("/", " › ")
        else -> parent
    }
}
