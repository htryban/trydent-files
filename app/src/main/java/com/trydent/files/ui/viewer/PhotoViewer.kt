package com.trydent.files.ui.viewer

import com.trydent.files.ui.components.TipIconButton
import android.graphics.BitmapFactory
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import com.trydent.files.ui.components.DoneToastHost
import com.trydent.files.ui.components.DoneToastState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Size
import com.trydent.files.BuildConfig
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.image.ImageEditor
import com.trydent.files.core.util.FileOpener
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.ui.browser.openItem
import com.trydent.files.ui.browser.shareItems
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.saket.telephoto.ExperimentalTelephotoApi
import me.saket.telephoto.zoomable.DoubleClickToZoomListener
import me.saket.telephoto.zoomable.ZoomSpec
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import me.saket.telephoto.zoomable.rememberZoomableImageState
import me.saket.telephoto.zoomable.rememberZoomableState
import java.io.File
import kotlin.math.abs

/**
 * The built-in photo viewer, over the whole window while it's open. [snackbar] is the app's, so
 * messages (a delete) show above the picture too. [onShowInFolder] opens the picture's folder in the app, scrolled to it.
 */
@Composable
fun PhotoViewerHost(snackbar: SnackbarHostState, toast: DoneToastState, onShowInFolder: (FsLocation) -> Unit) {
    val c = LocalAppContainer.current
    val session = c.viewer.session
    // The last session stays on screen while the viewer animates away.
    val last = remember { arrayOfNulls<ViewerSession>(1) }
    if (session != null) last[0] = session
    AnimatedVisibility(
        visible = session != null,
        enter = fadeIn(tween(200)) + scaleIn(tween(260), initialScale = 0.92f),
        exit = fadeOut(tween(200)) + scaleOut(tween(220), targetScale = 0.92f),
    ) {
        val shown = session ?: last[0] ?: return@AnimatedVisibility
        key(shown) {
            PhotoViewer(
                session = shown,
                closing = session == null,
                snackbar = snackbar,
                toast = toast,
                onClose = c.viewer::close,
                onShowInFolder = onShowInFolder,
            )
        }
    }
}

@Composable
private fun PhotoViewer(
    session: ViewerSession,
    closing: Boolean,
    snackbar: SnackbarHostState,
    toast: DoneToastState,
    onClose: () -> Unit,
    onShowInFolder: (FsLocation) -> Unit,
) {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val items = session.items
    val pager = rememberPagerState(initialPage = session.start) { items.size }
    var chrome by rememberSaveable { mutableStateOf(true) }
    // How far the picture on screen is pulled away to close, 0 to 1: the backdrop fades with it.
    var pulled by remember { mutableFloatStateOf(0f) }
    var backProgress by remember { mutableFloatStateOf(0f) }
    val panel = rememberInfoPanelState()
    val panelOpen by remember { derivedStateOf { panel.isOpen } }
    val pulling by remember { derivedStateOf { pulled > 0f } }
    var deleting by remember { mutableStateOf<FileItem?>(null) }
    var editing by remember { mutableStateOf<EditTarget?>(null) }
    // The readable file of each picture that loaded and can be edited (stills only), set by its page.
    val editable = remember { mutableStateMapOf<FsLocation, File>() }
    val current = items.getOrNull(pager.currentPage)

    fun startEdit(item: FileItem) {
        editable[item.location]?.let { editing = EditTarget(item, it) }
    }
    if (BuildConfig.DEBUG) {
        DisposableEffect(pager) {
            EditorDebug.openCurrent = { items.getOrNull(pager.currentPage)?.let(::startEdit) }
            onDispose { EditorDebug.openCurrent = null }
        }
    }

    if (!closing) ViewerSystemBars(visible = chrome)

    PredictiveBackHandler(enabled = !closing && editing == null) { events ->
        try {
            events.collect { backProgress = it.progress }
            onClose()
        } catch (_: CancellationException) {
            backProgress = 0f
        }
    }

    // Back closes the info panel before anything else.
    BackHandler(enabled = panelOpen && !closing && editing == null) { panel.close() }

    LaunchedEffect(items.isEmpty()) { if (items.isEmpty()) onClose() }

    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                val s = 1f - 0.1f * backProgress
                scaleX = s
                scaleY = s
                if (backProgress > 0f) {
                    shape = RoundedCornerShape(32.dp * backProgress)
                    clip = true
                }
            }
            .drawBehind { drawRect(Color.Black.copy(alpha = (1f - pulled * 1.6f).coerceIn(0f, 1f))) },
    ) {
        HorizontalPager(
            state = pager,
            key = { items.getOrNull(it)?.location?.toString() ?: "gone:$it" },
            beyondViewportPageCount = 1,
            pageSpacing = 16.dp,
            // Paging is off while the info panel is up; the picture rides up with the panel.
            userScrollEnabled = !panelOpen,
            modifier = Modifier.fillMaxSize().graphicsLayer { translationY = -panel.lift },
        ) { page ->
            val item = items.getOrNull(page) ?: return@HorizontalPager
            PhotoPage(
                item = item,
                current = page == pager.currentPage,
                onTap = { if (panel.isOpen) panel.close() else chrome = !chrome },
                panel = panel,
                onPull = { pulled = it },
                onDismiss = onClose,
                onOpenWith = { scope.launch { openItem(context, c, item, chooser = true) } },
                onEditable = { file -> if (file != null) editable[item.location] = file else editable.remove(item.location) },
            )
        }

        val showChrome = chrome && !pulling && !closing && current != null
        AnimatedVisibility(showChrome, Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) {
            val item = current ?: return@AnimatedVisibility
            TopChrome(
                item = item,
                position = "${pager.currentPage + 1} of ${items.size} · ${Format.dateTime(item.lastModified)}",
                onClose = onClose,
                onShowInFolder = item.location.takeIf { it.parent != null }?.let { { onShowInFolder(it) } },
            )
        }
        AnimatedVisibility(showChrome && !panelOpen, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
            val item = current ?: return@AnimatedVisibility
            BottomChrome {
                ViewerAction(Icons.Rounded.Share, "Share") { scope.launch { shareItems(context, c, listOf(item)) } }
                // Pictures read from another app can't be changed or deleted (ContentFileSystem is read-only).
                val readOnly = item.location.fsId == com.trydent.files.core.vfs.ContentFileSystem.ID
                if (item.location in editable && !readOnly) ViewerAction(Icons.Rounded.Edit, "Edit") { startEdit(item) }
                ViewerAction(Icons.AutoMirrored.Rounded.OpenInNew, "Open with") {
                    scope.launch { openItem(context, c, item, chooser = true) }
                }
                ViewerAction(Icons.Rounded.Info, "Info") { panel.toggle() }
                if (!readOnly) ViewerAction(Icons.Rounded.Delete, "Delete") { deleting = item }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 88.dp))
        DoneToastHost(toast, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 88.dp))
        InfoPanel(panel) {
            val item = current ?: return@InfoPanel
            PhotoInfoContent(
                item = item,
                onShowInFolder = item.location.takeIf { it.parent != null }?.let { { panel.close(); onShowInFolder(it) } },
            )
        }
        editing?.let { target ->
            PhotoEditor(
                target = target,
                onClose = { editing = null },
                onSaved = { saved, replaced ->
                    editing = null
                    val at = items.indexOfFirst { it.location == target.item.location }
                    if (at >= 0) {
                        // Over the original: same page, new version. A copy: right after it, shown now.
                        if (replaced) items[at] = saved
                        else {
                            items.add(at + 1, saved)
                            scope.launch { pager.scrollToPage(at + 1) }
                        }
                    }
                },
            )
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 16.dp))
            DoneToastHost(toast, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 16.dp))
        }
    }

    deleting?.let { item ->
        val trash = c.fileSystems.find(item.location.fsId)?.deleteGoesToTrash == true
        AlertDialog(
            onDismissRequest = { deleting = null },
            icon = { Icon(Icons.Rounded.Delete, null) },
            title = { Text(if (trash) "Move “${item.name}” to trash?" else "Delete “${item.name}”?") },
            text = {
                Text(if (trash) "It goes to the Google Drive trash, where it stays for 30 days." else "This can't be undone.")
            },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    // The next picture slides into its place; an empty list closes the viewer.
                    if (c.ops.delete(listOf(item))) items.remove(item)
                }) { Text(if (trash) "Move to trash" else "Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

/** Double tap: 2.5× closer than the whole picture, around the finger; zoomed in, back to the whole picture. */
private val ZoomOnDoubleTap = DoubleClickToZoomListener { state, centroid ->
    val shown = state.contentTransformation
    if ((state.zoomFraction ?: 0f) > 0.05f || !shown.isSpecified) state.resetZoom()
    else state.zoomTo(zoomFactor = maxOf(shown.scale.scaleX, shown.scale.scaleY) * 2.5f, centroid = centroid)
}

private sealed interface PageLoad {
    data object Loading : PageLoad
    class Ready(val file: File) : PageLoad
    class Failed(val message: String) : PageLoad
}

@OptIn(ExperimentalTelephotoApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PhotoPage(
    item: FileItem,
    current: Boolean,
    onTap: () -> Unit,
    onPull: (Float) -> Unit,
    panel: InfoPanelState,
    onDismiss: () -> Unit,
    onOpenWith: () -> Unit,
    onEditable: (File?) -> Unit,
) {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    var received by remember(item.location) { mutableLongStateOf(0L) }
    // Root-only and cloud pictures are copied to the cache first; the rest is read in place.
    // Saved over by the editor: a new time or size loads it again.
    val load by produceState<PageLoad>(PageLoad.Loading, item.location, item.lastModified, item.size) {
        value = try {
            val file = FileOpener.readableFile(context, c.fileSystems[item.location], item) { received = it }
            val decodable = withContext(Dispatchers.IO) {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, bounds)
                bounds.outWidth > 0 && bounds.outHeight > 0
            }
            if (decodable) PageLoad.Ready(file) else PageLoad.Failed("This picture can't be shown here")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PageLoad.Failed(e.message ?: "Couldn't load this picture")
        }
    }
    val scope = rememberCoroutineScope()
    // How far the picture is pulled down to close, in pixels.
    var dragY by remember { mutableFloatStateOf(0f) }
    // Pinch up to 4× the picture's own pixels (small pictures: 4× as shown).
    val zoom = rememberZoomableImageState(rememberZoomableState(ZoomSpec(maxZoomFactor = 4f)))
    // Once the full picture has been on screen, the quick preview under it can go.
    var displayed by remember(item.location, item.lastModified, item.size) { mutableStateOf(false) }
    LaunchedEffect(zoom) { snapshotFlow { zoom.isImageDisplayedInFullQuality }.collect { if (it) displayed = true } }
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(400); slow = true }

    // Swiped away: the next visit starts at the whole picture again.
    if (!current) LaunchedEffect(Unit) { zoom.zoomableState.resetZoom(snap()) }

    val ready = load as? PageLoad.Ready
    // Only stills can be edited (an animated GIF or WebP would lose its frames).
    val editFile by produceState<File?>(null, ready?.file, item.lastModified, item.size) {
        value = ready?.file?.takeIf { !withContext(Dispatchers.IO) { ImageEditor.isAnimated(it) } }
    }
    LaunchedEffect(editFile) { onEditable(editFile) }
    Box(
        Modifier
            .fillMaxSize()
            // The zoomable image takes taps once it shows; until then the page does.
            .then(if (ready == null) Modifier.pointerInput(Unit) { detectTapGestures { onTap() } } else Modifier),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationY = dragY
                    val s = 1f - 0.15f * (dragY / size.height).coerceIn(0f, 1f)
                    scaleX = s
                    scaleY = s
                }
                // Up opens the info panel, down closes the viewer; only while the whole picture is
                // shown, otherwise one finger pans it. Horizontal drags stay with the pager.
                .pointerInput(current) {
                    if (!current) return@pointerInput
                    var panelMode = false
                    detectLockedVerticalSwipe(
                        canStart = { (zoom.zoomableState.zoomFraction ?: 0f) < 0.02f },
                        onStart = { dy ->
                            panelMode = panel.isOpen || dy < 0f
                            if (panelMode) panel.dragStart()
                        },
                        onDrag = { dy ->
                            if (panelMode) panel.dragBy(-dy)
                            else {
                                dragY = (dragY + dy).coerceAtLeast(0f)
                                onPull(dragY / size.height)
                            }
                        },
                        onEnd = { v ->
                            if (panelMode) panel.settle(-v)
                            else if (dragY > size.height * 0.1f || v > 1500f) {
                                val h = size.height.toFloat()
                                scope.launch {
                                    animate(dragY, h * 1.1f, v, spring(dampingRatio = 1f, stiffness = 600f)) { x, _ ->
                                        dragY = x
                                        onPull((x / h).coerceAtMost(1f))
                                    }
                                    // The picture has gone on down; now the viewer's own exit.
                                    onDismiss()
                                }
                            } else scope.launch {
                                animate(dragY, 0f, v, spring(dampingRatio = 0.85f, stiffness = 380f)) { x, _ ->
                                    dragY = x
                                    onPull(x / size.height)
                                }
                            }
                        },
                        onCancel = {
                            if (panelMode) panel.settle(0f)
                            else scope.launch {
                                animate(dragY, 0f, 0f, spring(dampingRatio = 0.85f, stiffness = 380f)) { x, _ ->
                                    dragY = x
                                    onPull(x / size.height)
                                }
                            }
                        },
                    )
                },
        ) {
            // A small, quick version while the full picture decodes (cloud: the thumbnail). It
            // usually comes straight from memory, from the grid the picture was opened from.
            val preview = item.preview ?: ready?.file
            if (!displayed && preview != null) {
                AsyncImage(
                    model = ImageRequest.Builder(context).data(preview).size(Size(480, 480))
                        .memoryCacheKey("${item.location}|${item.lastModified}|${item.size}|p").build(),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (ready != null) {
                ZoomableAsyncImage(
                    model = ImageRequest.Builder(context).data(ready.file)
                        .memoryCacheKey("${item.location}|${item.lastModified}|${item.size}").build(),
                    contentDescription = item.name,
                    state = zoom,
                    modifier = Modifier.fillMaxSize(),
                    onClick = { onTap() },
                    onDoubleClick = ZoomOnDoubleTap,
                )
            }
        }
        val waiting = load is PageLoad.Loading || (ready != null && !zoom.isImageDisplayed)
        if (waiting && slow) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                LoadingIndicator(color = Color.White)
                if (load is PageLoad.Loading && received > 0 && item.size > 0) {
                    Text(
                        "${Format.size(received)} of ${Format.size(item.size)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.8f),
                    )
                }
            }
        }
        (load as? PageLoad.Failed)?.let { failed ->
            Column(
                Modifier.align(Alignment.Center).padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(Icons.Rounded.BrokenImage, null, tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(48.dp))
                Spacer(Modifier.height(12.dp))
                Text(failed.message, color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
                Spacer(Modifier.height(16.dp))
                FilledTonalButton(onClick = onOpenWith) { Text("Open with…") }
            }
        }
    }
}

@Composable
private fun TopChrome(item: FileItem, position: String, onClose: () -> Unit, onShowInFolder: (() -> Unit)?) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent)))
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 28.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Close", onClick = onClose, tint = Color.White)
        Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
            Text(
                item.name,
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
            )
            Text(position, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.75f), maxLines = 1)
        }
        if (onShowInFolder != null) {
            TipIconButton(Icons.Rounded.FolderOpen, "Show in folder", onClick = onShowInFolder, tint = Color.White)
        }
    }
}

@Composable
private fun BottomChrome(content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))))
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(top = 28.dp, bottom = 8.dp),
    ) {
        Row(
            Modifier.align(Alignment.Center).widthIn(max = 520.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) { content() }
    }
}

@Composable
private fun ViewerAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .widthIn(min = 72.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White)
        Spacer(Modifier.height(4.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = Color.White)
    }
}

/**
 * Light icons on the black backdrop while the viewer is open; with the controls hidden the
 * system bars hide too (a swipe from the edge brings them back for a moment).
 */
@Composable
private fun ViewerSystemBars(visible: Boolean) {
    val activity = LocalActivity.current ?: return
    val view = LocalView.current
    val controller = remember(activity) { WindowCompat.getInsetsController(activity.window, view) }
    DisposableEffect(controller) {
        val lightStatus = controller.isAppearanceLightStatusBars
        val lightNav = controller.isAppearanceLightNavigationBars
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
            controller.isAppearanceLightStatusBars = lightStatus
            controller.isAppearanceLightNavigationBars = lightNav
        }
    }
    LaunchedEffect(controller, visible) {
        if (visible) controller.show(WindowInsetsCompat.Type.systemBars())
        else controller.hide(WindowInsetsCompat.Type.systemBars())
    }
}
