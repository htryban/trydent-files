package com.trydent.files.ui.storagemap

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import com.trydent.files.ui.components.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trydent.files.LocalAppContainer
import com.trydent.files.ui.components.Tip
import com.trydent.files.ui.components.TipIconButton
import com.trydent.files.core.root.RootState
import com.trydent.files.core.storage.SNode
import com.trydent.files.core.storage.ScanResult
import com.trydent.files.core.storage.StorageMapHolder
import com.trydent.files.core.storage.TypeGroup
import com.trydent.files.core.storage.Volume
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.browser.FileActionsHost
import com.trydent.files.ui.browser.openItem
import com.trydent.files.ui.browser.rememberFileActionsState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun count(n: Long) = "%,d".format(n)

private const val UNCOUNTED_MIN = 1_000_000_000L

/** Size of the partition [path] is on (for internal storage, the whole data partition). */
private fun dataPartitionBytes(path: String): Long = runCatching { android.os.StatFs(path).totalBytes }.getOrDefault(0L)

private fun ago(ms: Long, now: Long): String {
    val s = (now - ms) / 1000
    return when {
        s < 45 -> "just now"
        s < 90 * 60 -> "${(s / 60).coerceAtLeast(1)} min ago"
        s < 36 * 3600 -> "${(s / 3600).coerceAtLeast(1)} h ago"
        else -> Format.date(ms)
    }
}

/** What the scan is looking at now, shortened to its top folder: "Pictures/…". */
private fun shortPath(current: String, base: String): String {
    val rel = current.removePrefix(base).trim('/')
    if (rel.isEmpty()) return "/"
    val first = rel.substringBefore('/')
    return if (rel.contains('/')) "$first/…" else first
}

private class Zoom(val inner: SNode, val outer: SNode, val rect: Rect, val forward: Boolean)

/** Layouts computed once per folder, size and tree change. */
private class LayoutCache {
    private class Hit(val rev: Int, val w: Int, val h: Int, val tiles: List<Tile>)
    private val map = HashMap<SNode, Hit>()

    fun get(node: SNode, rev: Int, w: Int, h: Int, build: () -> List<Tile>): List<Tile> {
        map[node]?.let { if (it.rev == rev && it.w == w && it.h == h) return it.tiles }
        if (map.size > 6) map.clear()
        return build().also { map[node] = Hit(rev, w, h, it) }
    }
}

/** Storage map: what takes up the space, as a treemap of the current folder, or as a plain list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StorageMapScreen() {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val holder = c.storageMap
    val realVolumes by holder.volumes.collectAsStateWithLifecycle()
    val rootState by c.root.state.collectAsStateWithLifecycle()
    val progress by holder.progress.collectAsStateWithLifecycle()
    val rooted = rootState is RootState.Granted
    val volumes = remember(realVolumes, rooted) { realVolumes + listOfNotNull(holder.systemVolume()?.takeIf { rooted }) }
    val colors = rememberGroupColors()
    val actions = rememberFileActionsState()
    var mapMode by rememberSaveable { mutableStateOf(true) }
    var highlight by remember { mutableStateOf<TypeGroup?>(null) }
    var selected by remember { mutableStateOf<SNode?>(null) }

    LaunchedEffect(Unit) { holder.refreshVolumes() }
    val useRoot = holder.asRoot && rooted
    val volume = volumes.firstOrNull { it.id == holder.volumeId } ?: volumes.firstOrNull { it.primary } ?: volumes.firstOrNull()
    val key = volume?.let { holder.key(it, useRoot) }
    val result = key?.let { holder.results[it] }
    val scanning = key != null && holder.scanning == key
    val rev = holder.rev
    // A scan starts by itself the first time a volume is opened; after that the last result shows.
    LaunchedEffect(key) {
        selected = null; highlight = null
        if (volume != null && key != null && holder.results[key] == null && holder.scanning != key && holder.error == null) {
            holder.start(volume, useRoot)
        }
    }

    val focus: SNode? = result?.let { r -> holder.focus[key]?.takeIf { it.attached() } ?: r.root }
    LaunchedEffect(rev) {
        if (selected?.attached() == false) selected = null
        if (key != null && holder.focus[key]?.attached() == false) result?.let { holder.focus[key] = it.root }
    }

    fun drill(n: SNode) {
        if (!n.isFolder || key == null) return
        selected = null; highlight = null
        holder.focus[key] = n
    }
    fun up() {
        val p = focus?.parent ?: return
        selected = null
        if (key != null) holder.focus[key] = p
    }
    fun tap(n: SNode) {
        if (selected != null && sameNode(selected, n) && n.isFolder) drill(n) else selected = n
    }
    BackHandler(enabled = focus?.parent != null) { up() }

    fun withItem(r: ScanResult, node: SNode, then: suspend (com.trydent.files.core.vfs.FileItem) -> Unit) {
        scope.launch {
            try {
                val loc = FsLocation(r.fsId, r.realPath(node))
                then(c.fileSystems[loc].stat(loc.path))
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                c.ops.message("Couldn't read ${node.name}")
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Storage map") },
                navigationIcon = { TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = { nav.back() }) },
                actions = {
                    if (result != null) Tip(if (mapMode) "Show as list" else "Show as map") {
                        IconButton(onClick = { mapMode = !mapMode }) {
                            if (mapMode) Icon(Icons.AutoMirrored.Rounded.ViewList, "Show as list")
                            else Icon(Icons.Rounded.Dashboard, "Show as map")
                        }
                    }
                    TipIconButton(Icons.Rounded.Refresh, "Scan again", onClick = { volume?.let { holder.start(it, useRoot) } }, enabled = volume != null)
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
    ) { pad ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(pad)) {
            val wide = maxWidth >= 700.dp
            Column(Modifier.fillMaxSize()) {
                if (volume != null) SourceRow(
                    volumes = volumes, volume = volume, rooted = rooted, useRoot = useRoot,
                    onVolume = { holder.volumeId = it.id },
                    onRoot = { holder.asRoot = it },
                )
                if (scanning && result != null) LinearProgressIndicator(
                    progress = { progress?.fraction ?: 0f }, modifier = Modifier.fillMaxWidth(),
                )
                if (result == null || focus == null) {
                    ScanState(
                        volume = volume, scanning = scanning, error = holder.error,
                        files = progress?.files ?: 0, current = progress?.current, fraction = progress?.fraction,
                        base = if (useRoot && volume?.primary == true) "/data/media/0" else volume?.path.orEmpty(),
                        system = volume?.id == StorageMapHolder.SYSTEM_ID,
                        onCancel = { holder.cancel() },
                        onRetry = { volume?.let { holder.start(it, useRoot) } },
                    )
                } else {
                    StatusLine(
                        result, scanning, progress?.files, progress?.current, rooted,
                        onSystem = { holder.volumeId = StorageMapHolder.SYSTEM_ID },
                    )
                    Breadcrumbs(focus, result, onGo = { n -> selected = null; holder.focus[key!!] = n })
                    Legend(focus, colors, highlight, onToggle = { highlight = if (highlight == it) null else it })
                    val panel: @Composable () -> Unit = {
                        val sel = selected
                        if (sel == null) HintPanel(focus, wide) else sel.let { sel ->
                            SelectionPanel(
                                node = sel, focus = focus, result = result, colors = colors, wide = wide,
                                onClose = { selected = null },
                                onOpenFolder = { drill(sel) },
                                onShow = { nav.browse(FsLocation(result.fsId, result.realPath(sel.containingFolder))) },
                                onOpenFile = { withItem(result, sel) { openItem(context, c, it, nav = nav) } },
                                onMore = { withItem(result, sel) { actions.sheet = it } },
                                canEdit = result.volume.id != StorageMapHolder.SYSTEM_ID,
                            )
                        }
                    }
                    val content: @Composable () -> Unit = {
                        if (mapMode) MapArea(
                            focus = focus, rev = rev, colors = colors, selected = selected, highlight = highlight,
                            onTap = { t -> if (t == null) selected = null else tap(t.node) },
                            onDoubleTap = { t -> if (t.node.isFolder) drill(t.node) else selected = t.node },
                        ) else ListArea(focus, colors, selected, highlight, onTap = ::tap, onDrill = ::drill)
                    }
                    if (wide) Row(Modifier.weight(1f).fillMaxWidth()) {
                        Box(Modifier.weight(1f).fillMaxHeight()) { content() }
                        // The panel's room is always reserved, so opening it never moves the tiles.
                        Box(Modifier.width(340.dp).fillMaxHeight()) { panel() }
                    } else {
                        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
                        Box(Modifier.fillMaxWidth().height(236.dp)) { panel() }
                    }
                }
            }
        }
    }
    FileActionsHost(actions, onChanged = {})
}

@Composable
private fun SourceRow(
    volumes: List<Volume>,
    volume: Volume,
    rooted: Boolean,
    useRoot: Boolean,
    onVolume: (Volume) -> Unit,
    onRoot: (Boolean) -> Unit,
) {
    if (volumes.size < 2 && !rooted) return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (volumes.size > 1) for (v in volumes) FilterChip(
            selected = v.id == volume.id, onClick = { onVolume(v) }, label = { Text(v.label) },
        )
        // System & apps is always scanned as root.
        if (rooted && volume.id != StorageMapHolder.SYSTEM_ID) FilterChip(selected = useRoot, onClick = { onRoot(!useRoot) }, label = { Text("Scan as root") })
    }
}

@Composable
private fun StatusLine(result: ScanResult, scanning: Boolean, files: Long?, current: String?, rooted: Boolean, onSystem: () -> Unit) {
    val now by produceState(System.currentTimeMillis()) {
        while (true) { delay(20_000); value = System.currentTimeMillis() }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(
            if (scanning) "Scanning · ${count(files ?: 0)} files" + (current?.let { " · " + shortPath(it, result.scanPath) } ?: "")
            else "Scanned ${ago(result.at, now)} · ${count(result.root.files.toLong())} files · ${Format.size(result.root.size)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (!result.asRoot && result.volume.primary) Text(
            "Android/data and Android/obb need root and aren't counted.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
        )
        // Internal storage is one part of the phone's storage; say where the rest of "used" went.
        val rest = result.volume.usedBytes - result.root.size
        if (!scanning && rest > UNCOUNTED_MIN) {
            val system = result.volume.id == StorageMapHolder.SYSTEM_ID
            val text = when {
                system -> {
                    // The phone's size counts Android's own partitions; the data partition is the rest.
                    val os = (result.volume.totalBytes - dataPartitionBytes(result.volume.path)).coerceIn(0, rest)
                    "Android counts ${Format.size(result.volume.usedBytes)} used: ${Format.size(os)} is Android itself, " +
                        "and ${Format.size(rest - os)} is file system overhead."
                }
                !result.volume.primary -> null
                rooted -> "Apps, app data and Android's own files use another ${Format.size(rest)}. See them in System & apps."
                else -> "Apps, app data and Android's own files use another ${Format.size(rest)}. Seeing them needs root."
            }
            if (text != null) Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = if (rooted && !system) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                modifier = if (rooted && !system) Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClick = onSystem).padding(vertical = 2.dp) else Modifier,
            )
        }
    }
}

@Composable
private fun ScanState(
    volume: Volume?,
    scanning: Boolean,
    error: String?,
    files: Long,
    current: String?,
    fraction: Float?,
    base: String,
    system: Boolean,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
) {
    Box(Modifier.fillMaxSize().padding(24.dp), Alignment.Center) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            shape = MaterialTheme.shapes.extraLarge,
            modifier = Modifier.widthIn(max = 480.dp),
        ) {
            Column(Modifier.padding(24.dp)) {
                when {
                    scanning -> {
                        Text("Scanning ${volume?.label.orEmpty()}…", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "${count(files)} files" + (current?.let { " · " + shortPath(it, base) } ?: ""),
                            style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (system) Text(
                            "Apps, app data, Android's files and yours, as root sees them. This can take a few minutes.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(16.dp))
                        if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onCancel) { Text("Cancel") }
                    }
                    error != null -> {
                        Text("The scan stopped", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(4.dp))
                        Text(error, style = MaterialTheme.typography.bodyMedium)
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = onRetry) { Text("Try again") }
                    }
                    else -> {
                        Text("Nothing scanned yet", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = onRetry, enabled = volume != null) { Text("Scan") }
                    }
                }
            }
        }
    }
}

@Composable
private fun Breadcrumbs(focus: SNode, result: ScanResult, onGo: (SNode) -> Unit) {
    val scroll = rememberScrollState()
    LaunchedEffect(focus) { scroll.animateScrollTo(scroll.maxValue) }
    val trail = focus.ancestors()
    Row(
        Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for ((i, n) in trail.withIndex()) {
            if (i > 0) Icon(Icons.Rounded.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            val last = n === focus
            Text(
                if (n.parent == null) result.volume.label else n.title,
                style = MaterialTheme.typography.labelLarge,
                color = if (last) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary,
                maxLines = 1,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = !last) { onGo(n) }.padding(horizontal = 6.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun Legend(focus: SNode, colors: List<GroupColors>, highlight: TypeGroup?, onToggle: (TypeGroup) -> Unit) {
    val groups = TypeGroup.all.filter { focus.typeSize(it) > 0 }.sortedByDescending { focus.typeSize(it) }
    if (groups.isEmpty()) return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (g in groups) FilterChip(
            selected = highlight == g,
            onClick = { onToggle(g) },
            leadingIcon = { Box(Modifier.size(12.dp).clip(CircleShape).background(colors[g.colorIndex].fill)) },
            label = { Text("${g.label} ${Format.size(focus.typeSize(g))}") },
        )
    }
}

/** The treemap, with the zoom between a folder and what it holds. */
@Composable
private fun MapArea(
    focus: SNode,
    rev: Int,
    colors: List<GroupColors>,
    selected: SNode?,
    highlight: TypeGroup?,
    onTap: (Tile?) -> Unit,
    onDoubleTap: (Tile) -> Unit,
) {
    val density = LocalDensity.current.density
    val measurer = rememberTextMeasurer()
    val typo = MaterialTheme.typography
    val titleStyle = typo.labelMedium
    val subStyle = typo.labelSmall
    val cache = remember { LayoutCache() }
    val last = remember { arrayOf(focus) }
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 12.dp).padding(bottom = 8.dp)) {
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        fun layout(n: SNode) = cache.get(n, rev, w, h) {
            layoutTreemap(n, w.toFloat(), h.toFloat(), density, measurer, titleStyle, subStyle)
        }
        // One zoom per change of folder, worked out while composing so the first frame is already right.
        val zoom = remember(focus) {
            val prev = last[0]
            last[0] = focus
            if (prev === focus || w == 0 || h == 0) return@remember null
            when {
                prev in focus.ancestors() -> layout(prev).rectFor(focus)?.let { Zoom(focus, prev, it, true) }
                focus in prev.ancestors() -> layout(focus).rectFor(prev)?.let { Zoom(prev, focus, it, false) }
                else -> null
            }
        }
        val anim = remember(zoom) { Animatable(if (zoom == null || zoom.forward) 0f else 1f) }
        var done by remember(zoom) { mutableStateOf(zoom == null) }
        LaunchedEffect(zoom) {
            if (zoom != null) {
                anim.animateTo(if (zoom.forward) 1f else 0f, tween(340, easing = FastOutSlowInEasing))
                done = true
            }
        }
        if (zoom == null || done) {
            TreemapCanvas(layout(focus), colors, selected, highlight, Modifier, onTap, onDoubleTap)
        } else {
            TreemapCanvas(layout(zoom.outer), colors, null, highlight, Modifier.graphicsLayer { alpha = 1f - 0.5f * anim.value })
            TreemapCanvas(
                layout(zoom.inner), colors, null, highlight,
                Modifier.graphicsLayer {
                    val p = anim.value
                    transformOrigin = TransformOrigin(0f, 0f)
                    scaleX = lerp(zoom.rect.width / w, 1f, p)
                    scaleY = lerp(zoom.rect.height / h, 1f, p)
                    translationX = lerp(zoom.rect.left, 0f, p)
                    translationY = lerp(zoom.rect.top, 0f, p)
                    alpha = (p * 2.5f).coerceIn(0f, 1f)
                },
            )
        }
    }
}

@Composable
private fun ListArea(
    focus: SNode,
    colors: List<GroupColors>,
    selected: SNode?,
    highlight: TypeGroup?,
    onTap: (SNode) -> Unit,
    onDrill: (SNode) -> Unit,
) {
    val items = focus.children
    LazyColumn(Modifier.fillMaxSize()) {
        itemsIndexed(items) { _, n ->
            val frac = if (focus.size > 0) n.size.toFloat() / focus.size else 0f
            Row(
                Modifier.fillMaxWidth()
                    .background(if (selected === n) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                    .clickable { onTap(n) }
                    .padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
                    .alpha(dimFor(n, highlight).coerceAtLeast(0.35f)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(12.dp).clip(CircleShape).background(colors[n.dominant.colorIndex].fill))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row {
                        Text(n.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        Spacer(Modifier.width(8.dp))
                        Text(Format.size(n.size), style = MaterialTheme.typography.labelLarge)
                    }
                    Text(
                        (if (n.isFile) "" else "${count(n.files.toLong())} ${if (n.files == 1) "file" else "files"} · ") + "%.1f%% of this folder".format(frac * 100),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    Box(Modifier.fillMaxWidth(frac.coerceIn(0.01f, 1f))) { TypeBar(n, colors, 6.dp) }
                }
                if (n.isFolder) TipIconButton(Icons.Rounded.ChevronRight, "Open ${n.title}", onClick = { onDrill(n) })
                else Spacer(Modifier.width(16.dp))
            }
        }
    }
}

/** A bar split by file type. */
@Composable
private fun TypeBar(node: SNode, colors: List<GroupColors>, height: androidx.compose.ui.unit.Dp) {
    val parts = TypeGroup.all.filter { node.typeSize(it) > 0 }.sortedByDescending { node.typeSize(it) }
    Row(Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(50))) {
        for (g in parts) Box(Modifier.weight(node.typeSize(g).toFloat()).fillMaxHeight().background(colors[g.colorIndex].fill))
    }
}

@Composable
private fun HintPanel(focus: SNode, wide: Boolean) {
    val shape = if (wide) RoundedCornerShape(24.dp) else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = shape,
        modifier = Modifier.fillMaxSize().then(if (wide) Modifier.padding(end = 12.dp, bottom = 8.dp) else Modifier),
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.Center) {
            Text("Tap a tile for details", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                "${if (focus.parent == null) "Everything scanned" else focus.title}: ${Format.size(focus.size)} in ${count(focus.files.toLong())} files",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SelectionPanel(
    node: SNode,
    focus: SNode,
    result: ScanResult,
    colors: List<GroupColors>,
    wide: Boolean,
    onClose: () -> Unit,
    onOpenFolder: () -> Unit,
    onShow: () -> Unit,
    onOpenFile: () -> Unit,
    onMore: () -> Unit,
    canEdit: Boolean,
) {
    val ofFolder = if (focus.size > 0) node.size * 100.0 / focus.size else 0.0
    val ofScan = if (result.root.size > 0) node.size * 100.0 / result.root.size else 0.0
    val shape = if (wide) RoundedCornerShape(24.dp) else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = shape,
        modifier = Modifier.fillMaxSize().then(if (wide) Modifier.padding(end = 12.dp, bottom = 8.dp) else Modifier),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(14.dp).clip(CircleShape).background(colors[node.dominant.colorIndex].fill))
                Spacer(Modifier.width(10.dp))
                Text(node.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                TipIconButton(Icons.Rounded.Close, "Close", onClick = onClose)
            }
            Column(Modifier.padding(end = 8.dp)) {
                Text(
                    result.displayOf(node),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    Format.size(node.size) + (if (node.isFile) "" else " · ${count(node.files.toLong())} files"),
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    "%.1f%% of this folder · %.1f%% of the scan".format(ofFolder, ofScan),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!node.isFile) {
                    Spacer(Modifier.height(10.dp))
                    TypeBar(node, colors, 10.dp)
                    Spacer(Modifier.height(4.dp))
                    val top = TypeGroup.all.filter { node.typeSize(it) > 0 }.sortedByDescending { node.typeSize(it) }.take(4)
                    Text(
                        top.joinToString(" · ") { "${it.label} ${Format.size(node.typeSize(it))}" },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        node.isFolder -> {
                            FilledTonalButton(onClick = onOpenFolder, modifier = Modifier.weight(1f)) { Text("Open") }
                            OutlinedButton(onClick = onShow, modifier = Modifier.weight(1f)) { Text("Show in Files") }
                        }
                        node.isFile -> {
                            FilledTonalButton(onClick = onOpenFile, modifier = Modifier.weight(1f)) { Text("Open") }
                            // Not in System & apps: deleting there can break apps or Android.
                            if (canEdit) OutlinedButton(onClick = onMore, modifier = Modifier.weight(1f)) { Text("More") }
                        }
                        else -> OutlinedButton(onClick = onShow, modifier = Modifier.weight(1f)) { Text("Show folder in Files") }
                    }
                }
            }
        }
    }
}
