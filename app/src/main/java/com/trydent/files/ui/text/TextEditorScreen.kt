package com.trydent.files.ui.text

import android.media.MediaScannerConnection
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.WrapText
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.trydent.files.AppContainer
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.text.Lang
import com.trydent.files.core.text.Languages
import com.trydent.files.core.text.TextFiles
import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.ui.LocalNavigator
import com.trydent.files.ui.browser.openItem
import com.trydent.files.ui.browser.shareItems
import com.trydent.files.ui.components.EmptyState
import com.trydent.files.ui.components.aboveKeyboard
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/** Longer lines always wrap: laid out in one row they'd be wider than a layout can measure. */
private const val LONGEST_UNWRAPPED = 4000

private fun longestLine(text: CharSequence): Int {
    var longest = 0
    var start = 0
    for (i in text.indices) if (text[i] == '\n') { longest = maxOf(longest, i - start); start = i + 1 }
    return maxOf(longest, text.length - start)
}

class TextEditorViewModel(private val c: AppContainer, val location: FsLocation) : ViewModel() {
    sealed interface Content {
        data object Loading : Content
        data class Failed(val message: String) : Content
        data object Binary : Content
        data class TooLarge(val size: Long) : Content
        /** In a text field: viewing, and editing once asked. */
        data object Field : Content
        /** Too large to edit: line by line, read-only. */
        class Lines(val text: String, val starts: IntArray, val longest: Int) : Content
    }

    private data class Stamp(val modified: Long, val size: Long)

    var content by mutableStateOf<Content>(Content.Loading)
        private set
    val field = TextFieldState()
    /** The text as the file has it now (loaded, or last saved). */
    private var savedText by mutableStateOf("")
    private var stamp = Stamp(0, 0)
    var size by mutableStateOf(0L)
        private set
    var item by mutableStateOf<FileItem?>(null)
        private set
    var encoding by mutableStateOf(TextFiles.Encoding(Charsets.UTF_8, bom = false, crlf = false))
        private set
    var lang by mutableStateOf<Lang?>(null)
        private set
    /** Binary data shown anyway: never saved back. */
    var forced by mutableStateOf(false)
        private set
    var writable by mutableStateOf(true)
        private set
    /** Characters in the longest line, as loaded. */
    var longest by mutableIntStateOf(0)
        private set
    /** A line too long to lay out unwrapped (minified code): wrapping can't be turned off. */
    val mustWrap: Boolean get() = longest > LONGEST_UNWRAPPED
    var editing by mutableStateOf(false)
    var saving by mutableStateOf(false)
        private set
    /** The file changed since it was read; saving waits for the user to say so. */
    var conflict by mutableStateOf(false)
    private var afterConflict: () -> Unit = {}

    val dirty by derivedStateOf { editing && !field.text.contentEquals(savedText) }
    val canEdit: Boolean get() = content == Content.Field && writable && !forced

    private val fs get() = c.fileSystems[location]

    init { load() }

    /** Reads the file again if something else changed it (only while not editing). */
    fun refreshIfChanged() {
        if (editing || forced || saving || (content != Content.Field && content !is Content.Lines)) return
        viewModelScope.launch {
            val now = runCatching { fs.stat(location.path) }.getOrNull() ?: return@launch
            if (!editing && (now.lastModified != stamp.modified || now.size != stamp.size)) load(quiet = true)
        }
    }

    /** [quiet]: keep showing the old text until the new one is in (no loading screen). */
    fun load(force: Boolean = false, quiet: Boolean = false) {
        viewModelScope.launch {
            if (!quiet) content = Content.Loading
            content = try {
                val fs = fs
                val item = fs.stat(location.path)
                this@TextEditorViewModel.item = item
                size = item.size
                when (val r = TextFiles.load(fs, item, force)) {
                    TextFiles.Loaded.Binary -> Content.Binary
                    is TextFiles.Loaded.TooLarge -> Content.TooLarge(r.size)
                    is TextFiles.Loaded.Text -> {
                        forced = force
                        encoding = r.encoding
                        lang = if (force) null else Languages.detect(location.name, r.text)
                        stamp = Stamp(r.modified, r.size)
                        size = r.size
                        writable = withContext(Dispatchers.IO) { fs.localPath(location.path)?.let { File(it).canWrite() } ?: true }
                        longest = longestLine(r.text)
                        if (r.size <= TextFiles.EDIT_LIMIT && !force) {
                            savedText = r.text
                            field.edit {
                                replace(0, length, r.text)
                                placeCursorBeforeCharAt(0)
                            }
                            field.undoState.clearHistory()
                            Content.Field
                        } else {
                            withContext(Dispatchers.Default) { lines(r.text) }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Content.Failed(e.message ?: "Couldn't read the file")
            }
        }
    }

    private fun lines(text: String): Content.Lines {
        // A final line break ends the last line; it doesn't start an empty one.
        val body = if (text.endsWith('\n')) text.dropLast(1) else text
        val starts = lineStarts(body)
        var longest = 0
        for (i in starts.indices) {
            val end = if (i + 1 < starts.size) starts[i + 1] - 1 else body.length
            longest = maxOf(longest, end - starts[i])
        }
        return Content.Lines(body, starts, longest)
    }

    /** Writes the text back. Checks first that nothing else changed the file, unless [overwrite]. */
    fun save(overwrite: Boolean = false, then: () -> Unit = {}) {
        if (saving || !canEdit) return
        val text = field.text.toString()
        saving = true
        viewModelScope.launch {
            try {
                val fs = fs
                val now = if (overwrite) null else runCatching { fs.stat(location.path) }.getOrNull()
                if (now != null && (now.lastModified != stamp.modified || now.size != stamp.size)) {
                    afterConflict = then
                    conflict = true
                    return@launch
                }
                val fits = TextFiles.fits(text, encoding)
                val enc = if (fits) encoding else encoding.copy(charset = Charsets.UTF_8, bom = false)
                val after = TextFiles.save(fs, location.path, TextFiles.encode(text, enc))
                encoding = enc
                savedText = text
                stamp = Stamp(after.lastModified, after.size)
                size = after.size
                item = after
                location.parent?.let(c.ops::notifyChanged)
                fs.localPath(location.path)?.let { MediaScannerConnection.scanFile(c.context, arrayOf(it), null, null) }
                c.ops.message(if (fits) "Saved" else "Saved as UTF-8: the file's old encoding can't hold some of the new characters")
                then()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                c.ops.message("Couldn't save “${location.name}”: ${e.message}")
            } finally {
                saving = false
            }
        }
    }

    fun saveOverConflict() {
        conflict = false
        save(overwrite = true, then = afterConflict)
    }

    /** Back to the text as saved, out of editing. */
    fun discard() {
        field.edit { replace(0, length, savedText) }
        field.undoState.clearHistory()
        editing = false
        refreshIfChanged()
    }
}

private fun lineAndColumn(text: CharSequence, offset: Int): Pair<Int, Int> {
    var line = 1
    var lineStart = 0
    for (i in 0 until offset.coerceAtMost(text.length)) if (text[i] == '\n') { line++; lineStart = i + 1 }
    return line to (offset - lineStart + 1)
}

/** Shows a text file, and edits it if it's small enough and writable. Markdown opens rendered. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TextEditorScreen(location: FsLocation) {
    val c = LocalAppContainer.current
    val nav = LocalNavigator.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by c.settings.settings.collectAsStateWithLifecycle()
    val vm = viewModel(key = "text:$location") { TextEditorViewModel(c, location) }
    val content = vm.content
    val markdown = vm.lang === Languages.markdown
    var preview by rememberSaveable { mutableStateOf(true) }
    val showPreview = markdown && preview && !vm.editing && content == TextEditorViewModel.Content.Field
    var findOpen by rememberSaveable { mutableStateOf(false) }
    val query = rememberTextFieldState()
    var current by remember { mutableIntStateOf(0) }
    val scroll = rememberScrollState()
    val sideways = rememberScrollState()
    val previewScroll = rememberScrollState()
    val listState = rememberLazyListState()
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var confirmLeave by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }

    // Find: matches in the background, so a large file doesn't stall typing.
    val q = query.text.toString()
    val haystack: CharSequence? = when (content) {
        TextEditorViewModel.Content.Field -> vm.field.text
        is TextEditorViewModel.Content.Lines -> content.text
        else -> null
    }
    val matches by produceState(emptyList<Int>(), q, haystack, findOpen) {
        value = if (!findOpen || haystack == null || q.isEmpty()) emptyList()
        else withContext(Dispatchers.Default) { findAll(haystack, q) }
    }
    LaunchedEffect(q) { current = 0 }
    LaunchedEffect(matches) { if (current >= matches.size) current = 0 }
    val currentAt = if (findOpen) matches.getOrNull(current) ?: -1 else -1
    // Bring the current match into view (and select it while editing, so typing replaces it).
    LaunchedEffect(currentAt) {
        if (currentAt < 0) return@LaunchedEffect
        when (content) {
            TextEditorViewModel.Content.Field -> {
                if (vm.editing) vm.field.edit { selection = TextRange(currentAt, (currentAt + q.length).coerceAtMost(length)) }
                val l = layout ?: return@LaunchedEffect
                val line = l.getLineForOffset(currentAt.coerceAtMost(l.layoutInput.text.length))
                val y = l.getLineTop(line).roundToInt() - scroll.viewportSize / 3
                if (!settings.textWrap && !vm.mustWrap) {
                    val x = l.getHorizontalPosition(currentAt.coerceAtMost(l.layoutInput.text.length), true).roundToInt()
                    launch { sideways.animateScrollTo((x - sideways.viewportSize / 3).coerceIn(0, sideways.maxValue)) }
                }
                scroll.animateScrollTo(y.coerceIn(0, scroll.maxValue))
            }
            is TextEditorViewModel.Content.Lines -> listState.animateScrollToItem((lineOf(content.starts, currentAt) - 3).coerceAtLeast(0))
            else -> {}
        }
    }

    fun stopEditing() {
        if (vm.dirty) confirmLeave = true else { vm.editing = false; vm.refreshIfChanged() }
    }

    // Back from another app (that may have changed the file): show what's there now.
    LifecycleResumeEffect(vm) {
        vm.refreshIfChanged()
        onPauseOrDispose { }
    }

    fun startEditing() {
        vm.editing = true
        if (vm.field.text.isEmpty()) scope.launch { focus.requestFocus() }
    }

    // An empty file (just made with New file) has nothing to read: start typing right away. Once only.
    var autoEdited by rememberSaveable { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(vm.canEdit) {
        if (vm.canEdit && !autoEdited && !vm.editing && vm.field.text.isEmpty()) {
            autoEdited = true
            startEditing()
            // The field only takes typing once it has recomposed as editable: focus it then, with the keyboard.
            withFrameNanos { }
            withFrameNanos { }
            runCatching { focus.requestFocus() }
            keyboard?.show()
        }
    }

    BackHandler(enabled = findOpen || vm.editing) {
        if (findOpen) findOpen = false else stopEditing()
    }

    val subtitle = when {
        vm.editing -> {
            val (line, col) = remember(vm.field.text, vm.field.selection) { lineAndColumn(vm.field.text, vm.field.selection.start) }
            "Line $line, column $col" + if (vm.dirty) " · Edited" else ""
        }
        content !is TextEditorViewModel.Content.Field && content !is TextEditorViewModel.Content.Lines ->
            if (vm.item != null) Format.size(vm.size) else ""
        else -> listOfNotNull(
            vm.lang?.label ?: "Plain text",
            Format.size(vm.size),
            vm.encoding.label.takeIf { it != "UTF-8" },
            "CRLF".takeIf { vm.encoding.crlf },
            "Read-only".takeIf { content == TextEditorViewModel.Content.Field && (!vm.writable || vm.forced) },
            "Too large to edit".takeIf { content is TextEditorViewModel.Content.Lines && !vm.forced },
        ).joinToString(" · ")
    }
    val ready = content == TextEditorViewModel.Content.Field || content is TextEditorViewModel.Content.Lines
    val readScroll = if (showPreview) previewScroll else scroll
    val fabVisible = vm.canEdit && !vm.editing && !findOpen && (!readScroll.lastScrolledForward || !readScroll.canScrollForward && readScroll.maxValue == 0)

    Scaffold(
        modifier = Modifier.onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown || !e.isCtrlPressed) return@onPreviewKeyEvent false
            when (e.key) {
                Key.S -> { if (vm.editing && vm.dirty) vm.save(); true }
                Key.F -> { if (ready) { preview = false; findOpen = true }; true }
                else -> false
            }
        },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (vm.editing) IconButton(onClick = ::stopEditing) { Icon(Icons.Rounded.Close, "Stop editing") }
                    else IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                },
                title = {
                    Column {
                        Text(location.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (vm.dirty) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    if (vm.editing) {
                        IconButton(onClick = { vm.field.undoState.undo() }, enabled = vm.field.undoState.canUndo) {
                            Icon(Icons.AutoMirrored.Rounded.Undo, "Undo")
                        }
                        IconButton(onClick = { vm.field.undoState.redo() }, enabled = vm.field.undoState.canRedo) {
                            Icon(Icons.AutoMirrored.Rounded.Redo, "Redo")
                        }
                        IconButton(onClick = { findOpen = !findOpen }) { Icon(Icons.Rounded.Search, "Find") }
                        IconButton(onClick = { vm.save() }, enabled = vm.dirty && !vm.saving) { Icon(Icons.Rounded.Save, "Save") }
                    } else {
                        if (markdown && content == TextEditorViewModel.Content.Field) {
                            IconButton(onClick = { preview = !preview; if (preview) findOpen = false }) {
                                if (preview) Icon(Icons.Rounded.Code, "Show the Markdown source")
                                else Icon(Icons.Rounded.Visibility, "Show it formatted")
                            }
                        }
                        if (ready) IconButton(onClick = { preview = false; findOpen = !findOpen }) { Icon(Icons.Rounded.Search, "Find") }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                if (ready && !showPreview) DropdownMenuItem(
                                    enabled = !vm.mustWrap,
                                    text = { Text(if (vm.mustWrap) "Wrap lines (some are too long not to)" else "Wrap lines") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Rounded.WrapText, null) },
                                    trailingIcon = { Checkbox(checked = settings.textWrap || vm.mustWrap, onCheckedChange = null, enabled = !vm.mustWrap) },
                                    onClick = { c.settings.setTextWrap(!settings.textWrap) },
                                )
                                vm.item?.let { item ->
                                    DropdownMenuItem(
                                        text = { Text("Open with") },
                                        leadingIcon = { Icon(Icons.AutoMirrored.Rounded.OpenInNew, null) },
                                        onClick = { menu = false; scope.launch { openItem(context, c, item, chooser = true) } },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Share") },
                                        leadingIcon = { Icon(Icons.Rounded.Share, null) },
                                        onClick = { menu = false; scope.launch { shareItems(context, c, listOf(item)) } },
                                    )
                                }
                                location.parent?.let { folder ->
                                    DropdownMenuItem(
                                        text = { Text("Show in folder") },
                                        leadingIcon = { Icon(Icons.Rounded.FolderOpen, null) },
                                        onClick = { menu = false; nav.browse(folder) },
                                    )
                                }
                            }
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            AnimatedVisibility(fabVisible, enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
                ExtendedFloatingActionButton(
                    onClick = ::startEditing,
                    icon = { Icon(Icons.Rounded.Edit, null) },
                    text = { Text("Edit") },
                )
            }
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).aboveKeyboard()) {
            AnimatedVisibility(findOpen && ready, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                FindBar(
                    query = query,
                    count = matches.size,
                    current = current,
                    onPrevious = { if (matches.isNotEmpty()) current = (current - 1 + matches.size) % matches.size },
                    onNext = { if (matches.isNotEmpty()) current = (current + 1) % matches.size },
                    onClose = { findOpen = false },
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (content) {
                    TextEditorViewModel.Content.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator() }
                    is TextEditorViewModel.Content.Failed -> EmptyState(
                        Icons.Rounded.ErrorOutline, "Couldn't open “${location.name}”", content.message,
                        action = { Button(onClick = { vm.load() }) { Text("Try again") } },
                    )
                    TextEditorViewModel.Content.Binary -> EmptyState(
                        Icons.Rounded.DataObject, "Not a text file",
                        "“${location.name}” looks like binary data. It can be shown as text, read-only, but most of it won't make sense.",
                        action = {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                vm.item?.let { item ->
                                    OutlinedButton(onClick = { scope.launch { openItem(context, c, item, chooser = true) } }) { Text("Open with") }
                                }
                                Button(onClick = { vm.load(force = true) }) { Text("Show anyway") }
                            }
                        },
                    )
                    is TextEditorViewModel.Content.TooLarge -> EmptyState(
                        Icons.Rounded.DataObject, "Too large to open here",
                        "This file is ${Format.size(content.size)}. Files up to ${Format.size(TextFiles.VIEW_LIMIT)} open here.",
                        action = {
                            vm.item?.let { item ->
                                Button(onClick = { scope.launch { openItem(context, c, item, chooser = true) } }) { Text("Open with") }
                            }
                        },
                    )
                    TextEditorViewModel.Content.Field -> if (showPreview) {
                        val text = remember(vm.field.text) { vm.field.text.toString() }
                        MarkdownPreview(
                            text, previewScroll,
                            onLink = { link -> scope.launch { openLink(context, c, nav, location, link) } },
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        CodeField(
                            state = vm.field,
                            readOnly = !vm.editing,
                            lang = vm.lang,
                            prose = Languages.isProse(vm.lang),
                            wrap = settings.textWrap || vm.mustWrap,
                            query = if (findOpen) q else "",
                            current = currentAt,
                            scroll = scroll,
                            sideways = sideways,
                            layout = layout,
                            onLayout = { layout = it },
                            focus = focus,
                            modifier = Modifier.fillMaxSize().padding(top = 4.dp),
                        )
                    }
                    is TextEditorViewModel.Content.Lines -> LinesView(
                        text = content.text,
                        starts = content.starts,
                        longest = content.longest,
                        lang = vm.lang,
                        wrap = settings.textWrap || vm.mustWrap,
                        query = if (findOpen) q else "",
                        current = currentAt,
                        matches = matches,
                        state = listState,
                        modifier = Modifier.fillMaxSize().padding(top = 4.dp),
                    )
                }
            }
        }
    }

    if (confirmLeave) AlertDialog(
        onDismissRequest = { confirmLeave = false },
        title = { Text("Save changes?") },
        text = { Text("Your changes to “${location.name}” aren't saved yet.") },
        confirmButton = {
            TextButton(onClick = { confirmLeave = false; vm.save(then = { vm.editing = false }) }) { Text("Save") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { confirmLeave = false; vm.discard() }) { Text("Discard") }
                TextButton(onClick = { confirmLeave = false }) { Text("Keep editing") }
            }
        },
    )

    if (vm.conflict) AlertDialog(
        onDismissRequest = { vm.conflict = false },
        title = { Text("“${location.name}” changed") },
        text = { Text("Something else changed this file after you opened it. Saving replaces that version with yours.") },
        confirmButton = { TextButton(onClick = vm::saveOverConflict) { Text("Save anyway") } },
        dismissButton = { TextButton(onClick = { vm.conflict = false }) { Text("Cancel") } },
    )
}

/**
 * A link tapped in Markdown: web and mail links go to other apps; a relative path opens that
 * file or folder next to this one ("docs/setup.md").
 */
private suspend fun openLink(context: android.content.Context, c: AppContainer, nav: com.trydent.files.ui.Navigator, from: FsLocation, link: String) {
    if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(link)) {
        if (!com.trydent.files.core.util.FileOpener.openLink(context, link)) c.ops.message("No app can open this link")
        return
    }
    val path = link.substringBefore('#').substringBefore('?')
    if (path.isEmpty()) return
    val decoded = runCatching { java.net.URLDecoder.decode(path.replace("+", "%2B"), "UTF-8") }.getOrDefault(path)
    val base = from.parent ?: return
    val target = if (decoded.startsWith("/")) base.copy(path = decoded) else {
        val parts = (base.path.trimEnd('/') + "/" + decoded).split('/')
        val out = ArrayList<String>()
        for (p in parts) when (p) {
            "", "." -> {}
            ".." -> if (out.isNotEmpty()) out.removeAt(out.lastIndex)
            else -> out += p
        }
        base.copy(path = "/" + out.joinToString("/"))
    }
    val fs = c.fileSystems.find(target.fsId) ?: return
    val item = try {
        fs.stat(target.path)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        c.ops.message("“$decoded” isn't there")
        return
    }
    if (item.isDirectory) nav.browse(target) else openItem(context, c, item, nav = nav)
}

@Composable
private fun FindBar(
    query: TextFieldState,
    count: Int,
    current: Int,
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
                            "Find in file",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        inner()
                    }
                },
            )
            if (query.text.isNotEmpty()) Text(
                if (count == 0) "None" else "${current + 1} of $count${if (count >= MAX_MATCHES) "+" else ""}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            IconButton(onClick = onPrevious, enabled = count > 0) { Icon(Icons.Rounded.KeyboardArrowUp, "Previous match") }
            IconButton(onClick = onNext, enabled = count > 0) { Icon(Icons.Rounded.KeyboardArrowDown, "Next match") }
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "Close find") }
        }
    }
}
