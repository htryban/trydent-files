package com.trydent.files.ui.pdf

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.BasicTextField
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.browser.openItem
import com.trydent.files.ui.browser.shareItems
import com.trydent.files.ui.components.EmptyState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Shows a PDF: all its pages in one scrolling, zoomable column. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PdfViewerScreen(location: FsLocation) {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vm = viewModel(key = "pdf:$location") { PdfViewerViewModel(c, location) }
    val state = vm.state
    val ready = state as? PdfViewerViewModel.State.Ready
    val pages = ready?.doc?.pageCount ?: 0
    val list = rememberLazyListState(vm.currentPage)
    val zoom = remember(list) { PdfZoom(list, scope) }
    var menu by remember { mutableStateOf(false) }
    var findOpen by rememberSaveable { mutableStateOf(false) }
    var goTo by remember { mutableStateOf(false) }
    val query = rememberTextFieldState()

    // The page number and scroll bar show while the list moves, then fade.
    var recent by remember { mutableStateOf(false) }
    LaunchedEffect(list) {
        androidx.compose.runtime.snapshotFlow { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }
            .collect { recent = true; delay(1500); recent = false }
    }

    val q = query.text.toString()
    LaunchedEffect(q, findOpen) {
        if (!findOpen) return@LaunchedEffect
        delay(350)
        vm.search(q)
    }
    // Bring the current hit into view.
    LaunchedEffect(vm.currentMatch, vm.matches.isEmpty()) {
        val m = vm.matches.getOrNull(vm.currentMatch) ?: return@LaunchedEffect
        val doc = ready?.doc ?: return@LaunchedEffect
        if (zoom.width == 0) return@LaunchedEffect
        val k = zoom.width / doc.sizes[m.page].width.toFloat()
        val r = m.rects.firstOrNull() ?: return@LaunchedEffect
        list.scrollToItem(m.page, (r.top * k - zoom.height / (3 * zoom.zoom)).roundToInt())
        zoom.showX(r.left * k)
    }

    BackHandler(enabled = findOpen) { findOpen = false; vm.clearSearch() }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                title = {
                    Column(Modifier.clickable(enabled = pages > 1) { goTo = true }) {
                        Text(location.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        if (ready != null) Text(
                            "Page ${vm.currentPage + 1} of $pages",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                },
                actions = {
                    if (ready != null) {
                        if (pdfSearchAvailable) IconButton(onClick = { findOpen = !findOpen; if (!findOpen) vm.clearSearch() }) {
                            Icon(Icons.Rounded.Search, "Search")
                        }
                        vm.item?.let { item ->
                            IconButton(onClick = { scope.launch { shareItems(context, c, listOf(item)) } }) { Icon(Icons.Rounded.Share, "Share") }
                        }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Night mode") },
                                    leadingIcon = { Icon(Icons.Rounded.DarkMode, null) },
                                    trailingIcon = { Checkbox(checked = vm.night, onCheckedChange = null) },
                                    onClick = { vm.night = !vm.night },
                                )
                                if (pdfSearchAvailable) DropdownMenuItem(
                                    text = { Text("Copy page text") },
                                    leadingIcon = { Icon(Icons.Rounded.ContentCopy, null) },
                                    onClick = {
                                        menu = false
                                        scope.launch {
                                            val text = vm.pageText(vm.currentPage)
                                            if (text.isBlank()) c.ops.message("This page has no text to copy")
                                            else {
                                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                cm.setPrimaryClip(ClipData.newPlainText(location.name, text))
                                                c.ops.message("Copied the text of page ${vm.currentPage + 1}")
                                            }
                                        }
                                    },
                                )
                                vm.item?.let { item ->
                                    DropdownMenuItem(
                                        text = { Text("Open with") },
                                        leadingIcon = { Icon(Icons.AutoMirrored.Rounded.OpenInNew, null) },
                                        onClick = { menu = false; scope.launch { openItem(context, c, item, chooser = true) } },
                                    )
                                }
                            }
                        }
                    }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            AnimatedVisibility(findOpen && ready != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                PdfFindBar(
                    query = query,
                    count = vm.matches.size,
                    current = vm.currentMatch,
                    searching = vm.searching,
                    onPrevious = { vm.nextMatch(-1) },
                    onNext = { vm.nextMatch(1) },
                    onClose = { findOpen = false; vm.clearSearch() },
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (state) {
                    is PdfViewerViewModel.State.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (state.progress != null) {
                            LinearProgressIndicator(progress = { state.progress }, Modifier.width(220.dp))
                        } else {
                            LoadingIndicator()
                        }
                    }
                    is PdfViewerViewModel.State.Failed -> EmptyState(
                        Icons.Rounded.ErrorOutline, "Couldn't open “${location.name}”", state.message,
                        action = { OtherAppButton(vm) },
                    )
                    PdfViewerViewModel.State.Protected -> EmptyState(
                        Icons.Rounded.Lock, "This PDF is password-protected",
                        "This version of Android can't open protected PDFs.",
                        action = { OtherAppButton(vm) },
                    )
                    is PdfViewerViewModel.State.Password -> {
                        EmptyState(Icons.Rounded.Lock, "This PDF is password-protected")
                        PasswordDialog(state.wrong, onSubmit = vm::submitPassword, onCancel = { nav.back() })
                    }
                    is PdfViewerViewModel.State.Ready -> {
                        PdfPages(vm, state.doc, list, zoom, Modifier.fillMaxSize())
                        PageThumb(
                            list, pages, recent, Modifier.align(Alignment.CenterEnd),
                        )
                        val pill by animateFloatAsState(if (recent && pages > 1) 1f else 0f, label = "pill")
                        if (pill > 0.01f) Surface(
                            shape = CircleShape, color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.9f),
                            onClick = { goTo = true },
                            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp).alpha(pill),
                        ) {
                            Text(
                                "${vm.currentPage + 1} / $pages",
                                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.inverseOnSurface,
                            )
                        }
                    }
                }
            }
        }
    }

    if (goTo && pages > 0) GoToDialog(
        pages, vm.currentPage + 1,
        onGo = { n -> goTo = false; scope.launch { list.scrollToItem(n - 1) } },
        onCancel = { goTo = false },
    )
}

@Composable
private fun OtherAppButton(vm: PdfViewerViewModel) {
    val c = LocalAppContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val item = vm.item
    if (item != null) Button(onClick = { scope.launch { openItem(context, c, item, chooser = true) } }) { Text("Open with another app") }
}

@Composable
private fun PasswordDialog(wrong: Boolean, onSubmit: (String) -> Unit, onCancel: () -> Unit) {
    var password by remember(wrong) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(wrong) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Password needed") },
        text = {
            Column {
                Text("Enter the password to open this PDF.")
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    singleLine = true,
                    isError = wrong,
                    label = { Text("Password") },
                    supportingText = if (wrong) ({ Text("That password isn't right.") }) else null,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (password.isNotEmpty()) onSubmit(password) }),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSubmit(password) }, enabled = password.isNotEmpty()) { Text("Open") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

@Composable
private fun GoToDialog(pages: Int, current: Int, onGo: (Int) -> Unit, onCancel: () -> Unit) {
    var text by remember { mutableStateOf(current.toString()) }
    val n = text.toIntOrNull()?.takeIf { it in 1..pages }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Go to page") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.filter(Char::isDigit).take(6) },
                modifier = Modifier.focusRequester(focus),
                singleLine = true,
                label = { Text("Page (1–$pages)") },
                isError = text.isNotEmpty() && n == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { n?.let(onGo) }),
            )
        },
        confirmButton = { TextButton(onClick = { n?.let(onGo) }, enabled = n != null) { Text("Go") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

/** A handle on the right edge that shows where in the document we are, and can be dragged to jump. */
@Composable
private fun PageThumb(list: androidx.compose.foundation.lazy.LazyListState, pages: Int, recent: Boolean, modifier: Modifier = Modifier) {
    if (pages < 4) return
    var dragging by remember { mutableStateOf(false) }
    val alpha by animateFloatAsState(if (recent || dragging) 1f else 0f, label = "thumb")
    val thumb = 56.dp
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxSize()) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val thumbPx = with(density) { thumb.toPx() }
        val track = (constraints.maxHeight - thumbPx).coerceAtLeast(1f)
        var dragY by remember { mutableStateOf(0f) }
        val progress = run {
            val first = list.layoutInfo.visibleItemsInfo.firstOrNull()
            val frac = if (first != null && first.size > 0) (-first.offset / first.size.toFloat()).coerceIn(0f, 1f) else 0f
            when {
                !list.canScrollForward -> 1f
                else -> ((list.firstVisibleItemIndex + frac) / (pages - 1)).coerceIn(0f, 1f)
            }
        }
        val y = if (dragging) dragY else progress * track
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .offset { IntOffset(0, y.roundToInt()) }
                .alpha(alpha)
                .width(28.dp).height(thumb)
                .then(
                    if (alpha > 0.05f) Modifier.pointerInput(pages, track) {
                        detectVerticalDragGestures(
                            onDragStart = { dragging = true; dragY = progress * track },
                            onDragEnd = { dragging = false },
                            onDragCancel = { dragging = false },
                        ) { change, delta ->
                            change.consume()
                            dragY = (dragY + delta).coerceIn(0f, track)
                            val at = dragY / track * (pages - 1)
                            val i = at.toInt().coerceIn(0, pages - 1)
                            val size = list.layoutInfo.visibleItemsInfo.firstOrNull()?.size ?: 0
                            list.requestScrollToItem(i, ((at - i) * size).roundToInt())
                        }
                    } else Modifier,
                )
                .padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        ) {
            Surface(
                Modifier.fillMaxSize(), shape = RoundedCornerShape(50),
                color = if (dragging) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
            ) {}
        }
    }
}

@Composable
private fun PdfFindBar(
    query: TextFieldState,
    count: Int,
    current: Int,
    searching: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            BasicTextField(
                state = query,
                modifier = Modifier.weight(1f).focusRequester(focus),
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                lineLimits = TextFieldLineLimits.SingleLine,
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
                onKeyboardAction = { onNext() },
                decorator = { inner ->
                    Box {
                        if (query.text.isEmpty()) Text(
                            "Search in PDF",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        inner()
                    }
                },
            )
            if (query.text.isNotEmpty()) Text(
                when {
                    count > 0 -> "${current + 1} of $count${if (searching) "…" else ""}"
                    searching -> "Searching…"
                    else -> "None"
                },
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            IconButton(onClick = onPrevious, enabled = count > 0) { Icon(Icons.Rounded.KeyboardArrowUp, "Previous match") }
            IconButton(onClick = onNext, enabled = count > 0) { Icon(Icons.Rounded.KeyboardArrowDown, "Next match") }
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "Close search") }
        }
    }
}
