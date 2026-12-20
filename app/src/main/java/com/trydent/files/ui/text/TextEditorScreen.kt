package com.trydent.files.ui.text

import com.trydent.files.ui.components.Tip
import com.trydent.files.ui.components.TipIconButton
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
import androidx.compose.material.icons.rounded.VerticalAlignBottom
import androidx.compose.material.icons.rounded.VerticalAlignTop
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
import com.trydent.files.ui.components.Scaffold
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
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.trydent.files.AppContainer
import com.trydent.files.LocalAppContainer
import com.trydent.files.core.text.Lang
import com.trydent.files.core.text.Languages
import com.trydent.files.core.text.TextFiles
import com.trydent.files.core.text.textLoadLog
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import androidx.compose.runtime.snapshotFlow
import java.io.File
import kotlin.math.roundToInt

/** Longer lines always wrap: laid out in one row they'd be wider than a layout can measure. */
private const val LONGEST_UNWRAPPED = 4000

/** Read-only, a text longer than this is shown line by line: laying it out in one piece would stall the app. */
private const val LAZY_CHARS = 64 * 1024
private const val LAZY_LINES = 2_000

/** Too big to show in one piece (see [LAZY_CHARS]), even though it may be small enough to edit. */
private fun isBig(text: String): Boolean {
    if (text.length > LAZY_CHARS) return true
    var n = 0
    var i = text.indexOf('\n')
    while (i >= 0) { if (++n > LAZY_LINES) return true; i = text.indexOf('\n', i + 1) }
    return false
}

/** A final line break ends the last line; it doesn't start an empty one. One pass over the text, for the background. */
private fun buildLines(text: String): TextEditorViewModel.Content.Lines {
    val body = if (text.endsWith('\n')) text.dropLast(1) else text
    var n = 1
    var i = body.indexOf('\n')
    while (i >= 0) { n++; i = body.indexOf('\n', i + 1) }
    val starts = IntArray(n)
    var longest = 0
    var k = 1
    var start = 0
    i = body.indexOf('\n')
    while (i >= 0) {
        longest = maxOf(longest, i - start)
        start = i + 1
        starts[k++] = start
        i = body.indexOf('\n', start)
    }
    longest = maxOf(longest, body.length - start)
    return TextEditorViewModel.Content.Lines(body, starts, longest)
}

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
        /** In a text field: editing, and viewing unless [TextEditorViewModel.lazy]. */
        data object Field : Content
        /** Too large to edit: line by line, read-only. Also what a big file shows while the rest of it loads. */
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
    /** The text is [isBig]: the field only edits it, reading is by [lines]. */
    var lazy by mutableStateOf(false)
        private set
    /**
     * Bigger than [TextFiles.fieldEditLimit]: never put into [field]; read by [lines] and edited through
     * a window of lines ([big]). [savedText] is the only copy of the whole text then.
     */
    var windowed by mutableStateOf(false)
        private set
    /** The document while a [windowed] file is being edited. */
    var big by mutableStateOf<BigDoc?>(null)
        private set
    /** Where the cursor was when a [windowed] edit ended: the list goes there. */
    var leftAtLine by mutableStateOf<Int?>(null)
    /** [savedText] as lines, for reading it while [lazy]; made in the background, so it may lag a save. */
    var lines by mutableStateOf<Content.Lines?>(null)
        private set
    /** The start of a big file is showing; the rest is still being read. */
    var loadingMore by mutableStateOf(false)
        private set
    var editing by mutableStateOf(false)
    var saving by mutableStateOf(false)
        private set
    /** The file changed since it was read; saving waits for the user to say so. */
    var conflict by mutableStateOf(false)
    private var afterConflict: () -> Unit = {}
    private var loadJob: Job? = null

    val dirty by derivedStateOf { editing && (big?.dirty ?: !field.text.contentEquals(savedText)) }
    /** Nothing in the file (a [windowed] one never is). */
    val docEmpty: Boolean get() = if (windowed) false else this.field.text.isEmpty()
    /** The field being edited: the window of a big file, or the whole text. */
    val activeField: TextFieldState get() = big?.field ?: this.field
    val canEdit: Boolean get() = content == Content.Field && writable && !forced && !encoding.lossy

    private val fs get() = c.fileSystems[location]

    init { load() }

    /** Reads the file again if something else changed it (only while not editing). */
    fun refreshIfChanged() {
        if (editing || forced || saving || loadingMore || (content != Content.Field && content !is Content.Lines)) return
        viewModelScope.launch {
            val now = runCatching { fs.stat(location.path) }.getOrNull() ?: return@launch
            if (!editing && (now.lastModified != stamp.modified || now.size != stamp.size)) load(quiet = true)
        }
    }

    /** [quiet]: keep showing the old text until the new one is in (no loading screen). */
    fun load(force: Boolean = false, quiet: Boolean = false) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val t0 = System.nanoTime()
            if (!quiet) content = Content.Loading
            loadingMore = false
            content = try {
                val fs = fs
                val item = fs.stat(location.path)
                this@TextEditorViewModel.item = item
                size = item.size
                // A refresh of a long list on screen waits for the whole file: a short start would move the view.
                val early = !(quiet && (content is Content.Lines || lazy))
                val onHead: (suspend (TextFiles.Loaded.Text) -> Unit)? = if (early) ({ head -> showHead(head, force, t0) }) else null
                val r = TextFiles.load(fs, item, force, onHead)
                when (r) {
                    TextFiles.Loaded.Binary -> Content.Binary
                    is TextFiles.Loaded.TooLarge -> Content.TooLarge(r.size)
                    is TextFiles.Loaded.Text -> {
                        applyMeta(r, force)
                        writable = withContext(Dispatchers.IO) {
                            location.fsId != com.trydent.files.core.vfs.ContentFileSystem.ID && (fs.localPath(location.path)?.let { File(it).canWrite() } ?: true)
                        }
                        val t1 = System.nanoTime()
                        val shown = if (!force) {
                            val win = r.size > TextFiles.fieldEditLimit(Languages.isProse(lang))
                            val big = win || isBig(r.text)
                            val index = if (big) withContext(Dispatchers.Default) { buildLines(r.text) } else null
                            textLoadLog { "lines ${(System.nanoTime() - t1) / 1_000_000} ms" }
                            this@TextEditorViewModel.big = null
                            windowed = win
                            lazy = big
                            lines = index
                            longest = index?.longest ?: longestLine(r.text)
                            savedText = r.text
                            field.edit {
                                // A big file isn't laid out as one text: only its window is, while editing.
                                replace(0, length, if (win) "" else r.text)
                                placeCursorBeforeCharAt(0)
                            }
                            field.undoState.clearHistory()
                            Content.Field
                        } else {
                            val index = withContext(Dispatchers.Default) { buildLines(r.text) }
                            textLoadLog { "lines ${(System.nanoTime() - t1) / 1_000_000} ms" }
                            windowed = false
                            lazy = false
                            lines = null
                            longest = index.longest
                            index
                        }
                        loadingMore = false
                        textLoadLog { "full ready ${(System.nanoTime() - t0) / 1_000_000} ms" }
                        shown
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                loadingMore = false
                Content.Failed(e.message ?: "Couldn't read the file")
            }
        }
    }

    /** What a file's text says about itself: its encoding, language and version. */
    private fun applyMeta(r: TextFiles.Loaded.Text, force: Boolean) {
        forced = force
        encoding = r.encoding
        val t = System.nanoTime()
        // Only the start decides (name, "#!" line).
        lang = if (force) null else Languages.detect(location.name, r.text)
        textLoadLog { "detect ${(System.nanoTime() - t) / 1_000_000} ms" }
        stamp = Stamp(r.modified, r.size)
        size = r.size
    }

    /** The first lines of a big file are in: show them now, the rest is still coming. */
    private suspend fun showHead(head: TextFiles.Loaded.Text, force: Boolean, t0: Long) {
        val index = withContext(Dispatchers.Default) { buildLines(head.text) }
        withContext(Dispatchers.Main.immediate) {
            applyMeta(head, force)
            big = null
            windowed = false
            lazy = false
            lines = null
            longest = index.longest
            loadingMore = true
            content = index
        }
        textLoadLog { "first paint ready ${(System.nanoTime() - t0) / 1_000_000} ms" }
    }

    /** [lazy] and [lines] for [text], the file as it is now (after a save). */
    private fun reindex(text: String) {
        viewModelScope.launch {
            val big = windowed || isBig(text)
            val index = if (big) withContext(Dispatchers.Default) { buildLines(text) } else null
            if (text !== savedText) return@launch // saved again meanwhile
            lazy = big
            lines = index
            if (index != null) longest = index.longest
        }
    }

    /** Writes the text back. Checks first that nothing else changed the file, unless [overwrite]. */
    fun save(overwrite: Boolean = false, then: () -> Unit = {}) {
        if (saving || !canEdit) return
        // A big file's window is written into the document first; that is a copy of the text, quick next to the write.
        val text = big?.fullText() ?: field.text.toString()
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
                // Off the main thread: for a big file this is a lot of text.
                val fits = withContext(Dispatchers.Default) { TextFiles.fits(text, encoding) }
                val enc = if (fits) encoding else encoding.copy(charset = Charsets.UTF_8, bom = false)
                val bytes = withContext(Dispatchers.Default) { TextFiles.encode(text, enc) }
                val after = TextFiles.save(fs, location.path, bytes)
                encoding = enc
                savedText = text
                big?.markSaved(text)
                // Editing goes on in the window; the rows for reading again are rebuilt in the background.
                if (windowed) lines = null
                reindex(text)
                stamp = Stamp(after.lastModified, after.size)
                size = after.size
                item = after
                location.parent?.let(c.ops::notifyChanged)
                fs.localPath(location.path)?.let { MediaScannerConnection.scanFile(c.context, arrayOf(it), null, null) }
                if (fits) c.ops.done("Saved") else c.ops.message("Saved as UTF-8: the file's old encoding can't hold some of the new characters")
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
        if (windowed) {
            leftAtLine = big?.let { it.lineAt(it.field.selection.start) }
            big = null
        } else {
            field.edit { replace(0, length, savedText) }
            field.undoState.clearHistory()
        }
        editing = false
        refreshIfChanged()
    }

    /** Starts editing a [windowed] file with the window around [line] (0-based). */
    fun beginWindowEdit(line: Int): BigDoc? {
        val index = lines ?: return null
        val b = BigDoc(savedText, index.starts, savedText)
        b.open(line)
        big = b
        leftAtLine = null
        editing = true
        return b
    }

    /** Out of editing, with nothing unsaved. */
    fun endEdit() {
        leftAtLine = big?.let { it.lineAt(it.field.selection.start) }
        big = null
        editing = false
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
    val showPreview = markdown && preview && !vm.editing && content == TextEditorViewModel.Content.Field && !vm.windowed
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
    // Reading a long text goes line by line (the field only edits it): the rows shown, if it's that.
    val reading = content == TextEditorViewModel.Content.Field && vm.lazy && !vm.editing
    val rows: TextEditorViewModel.Content.Lines? = when {
        content is TextEditorViewModel.Content.Lines -> content
        reading -> vm.lines
        else -> null
    }
    // A big file being edited: its matches come in three parts (before the window, in it, after it).
    val big = vm.big
    val editingBig = vm.editing && big != null
    val haystack: CharSequence? = when {
        rows != null -> rows.text
        editingBig -> null
        content == TextEditorViewModel.Content.Field -> vm.field.text
        else -> null
    }
    val matches by produceState(emptyList<Int>(), q, haystack, findOpen) {
        value = if (!findOpen || haystack == null || q.isEmpty()) emptyList()
        else withContext(Dispatchers.Default) { findAll(haystack, q) }
    }
    val outside by produceState(
        emptyList<Int>() to emptyList<Int>(),
        q, big?.doc, big?.ws, big?.we, findOpen && editingBig,
    ) {
        val b = big
        if (!findOpen || !editingBig || b == null || q.isEmpty()) { value = emptyList<Int>() to emptyList(); return@produceState }
        val d = b.doc
        val s = b.ws
        val e = b.we
        value = withContext(Dispatchers.Default) { b.outsideMatches(d, s, e, q) }
    }
    val windowText = big?.field?.text
    val inside = if (findOpen && editingBig && q.isNotEmpty() && windowText != null) remember(q, windowText) { findAll(windowText, q) } else emptyList()
    val bigMatches = if (editingBig && findOpen && q.isNotEmpty()) remember(outside, inside) { BigMatches(outside.first, inside, outside.second) } else BigMatches.None
    val matchCount = if (editingBig) bigMatches.size else matches.size
    LaunchedEffect(q) { current = 0 }
    LaunchedEffect(matches, matchCount) { if (current >= matchCount) current = 0 }
    val currentAt = if (findOpen) matches.getOrNull(current) ?: -1 else -1
    // A big file being edited: go to the current match, moving the window if it is outside it. Not when
    // only the window's text changed (typing), so this is keyed on the outside matches, not the inside ones.
    val density = androidx.compose.ui.platform.LocalDensity.current
    LaunchedEffect(current, q, outside, findOpen, editingBig) {
        val b = big
        if (!editingBig || b == null || !findOpen || q.isEmpty()) return@LaunchedEffect
        val m = bigMatches
        val i = current
        if (i !in 0 until m.size) return@LaunchedEffect
        val y = listState.layoutInfo.viewportSize.height / 3
        val nb = m.before.size
        val ni = m.inside.size
        when {
            i >= nb && i < nb + ni -> {
                val at = m.inside[i - nb]
                b.field.edit { selection = TextRange(at, (at + q.length).coerceAtMost(length)) }
                b.reveal(at, y)
            }
            else -> {
                val after = i >= nb + ni
                val at = if (after) m.after[i - nb - ni] else m.before[i]
                val off = b.recentreOnMatch(after, at, q.length)
                b.jumpTo(listState, with(density) { 20.sp.toPx() }, off, y)
            }
        }
    }
    // Bring the current match into view (and select it while editing, so typing replaces it).
    LaunchedEffect(currentAt) {
        if (currentAt < 0) return@LaunchedEffect
        when {
            rows != null -> listState.animateScrollToItem((lineOf(rows.starts, currentAt) - 3).coerceAtLeast(0))
            content == TextEditorViewModel.Content.Field -> {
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
            else -> {}
        }
    }

    // Editing a long text: the field starts at the line that was at the top of the list.
    var editFromLine by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(editFromLine) {
        val line = editFromLine ?: return@LaunchedEffect
        // Not keyed on the layout: moving the cursor lays the field out again, which would cancel this.
        val l = withTimeoutOrNull(5_000) { snapshotFlow { layout }.filterNotNull().first() }
        val starts = vm.lines?.starts
        if (l == null || starts == null) { editFromLine = null; return@LaunchedEffect }
        val at = starts[line.coerceIn(0, starts.size - 1)].coerceAtMost(l.layoutInput.text.length)
        vm.field.edit { selection = TextRange(at) }
        // The field's scroll range follows its layout a frame or so later, and the first layout can be
        // measured at another width (before the line numbers): place the line by the layout in use then.
        withTimeoutOrNull(1_000) { snapshotFlow { scroll.maxValue }.first { it > 0 } }
        withFrameNanos { }
        val now = layout ?: l
        val y = now.getLineTop(now.getLineForOffset(at.coerceAtMost(now.layoutInput.text.length))).roundToInt()
        scroll.scrollTo(y.coerceIn(0, scroll.maxValue))
        editFromLine = null
    }
    // Done editing a long text: the list goes to the line the cursor was on.
    var wasEditing by remember { mutableStateOf(false) }
    LaunchedEffect(vm.editing) {
        if (vm.editing) { wasEditing = true; return@LaunchedEffect }
        if (!wasEditing) return@LaunchedEffect
        wasEditing = false
        if (!vm.lazy) return@LaunchedEffect
        val left = vm.leftAtLine
        val line = if (left != null) {
            // The rows may be rebuilding after a save.
            withTimeoutOrNull(10_000) { snapshotFlow { vm.lines }.filterNotNull().first() }
            left
        } else lineAndColumn(vm.field.text, vm.field.selection.start).first - 1
        listState.scrollToItem(line.coerceIn(0, ((vm.lines?.starts?.size ?: 1) - 1).coerceAtLeast(0)))
    }

    fun stopEditing() {
        if (vm.dirty) confirmLeave = true else { vm.endEdit(); vm.refreshIfChanged() }
    }

    // Back from another app (that may have changed the file): show what's there now.
    LifecycleResumeEffect(vm) {
        vm.refreshIfChanged()
        onPauseOrDispose { }
    }

    fun startEditing() {
        if (reading && vm.lines != null && vm.windowed) {
            // A big file: the window opens around the line at the top, which stays where it is on screen.
            val line = listState.firstVisibleItemIndex
            val b = vm.beginWindowEdit(line)
            if (b != null) {
                b.jumpTo(listState, with(density) { 20.sp.toPx() }, b.field.selection.start, -listState.firstVisibleItemScrollOffset)
                return
            }
        }
        if (reading && vm.lines != null) {
            layout = null
            editFromLine = listState.firstVisibleItemIndex
        }
        vm.editing = true
        if (vm.docEmpty) scope.launch { focus.requestFocus() }
    }

    // An empty file (just made with New file) has nothing to read: start typing right away. Once only.
    var autoEdited by rememberSaveable { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(vm.canEdit) {
        if (vm.canEdit && !autoEdited && !vm.editing && vm.docEmpty) {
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
            val field = vm.activeField
            val (line, col) = remember(field.text, field.selection) { lineAndColumn(field.text, field.selection.start) }
            // In a window, the line is counted from the window's first.
            "Line ${line + (big?.ws ?: 0)}, column $col" + if (vm.dirty) " · Edited" else ""
        }
        content !is TextEditorViewModel.Content.Field && content !is TextEditorViewModel.Content.Lines ->
            if (vm.item != null) Format.size(vm.size) else ""
        else -> listOfNotNull(
            vm.lang?.label ?: "Plain text",
            Format.size(vm.size),
            vm.encoding.label.takeIf { it != "UTF-8" },
            "CRLF".takeIf { vm.encoding.crlf },
            "Read-only".takeIf { (content == TextEditorViewModel.Content.Field || content is TextEditorViewModel.Content.Lines) && (!vm.writable || vm.forced || vm.encoding.lossy) },
            "Loading…".takeIf { vm.loadingMore },
        ).joinToString(" · ")
    }
    val ready = content == TextEditorViewModel.Content.Field || content is TextEditorViewModel.Content.Lines
    val readScroll = if (showPreview) previewScroll else scroll
    val fabVisible = vm.canEdit && !vm.editing && !findOpen && when {
        showPreview || rows == null -> !readScroll.lastScrolledForward || !readScroll.canScrollForward && readScroll.maxValue == 0
        else -> !listState.lastScrolledForward || !listState.canScrollForward && !listState.canScrollBackward
    }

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
                    if (vm.editing) TipIconButton(Icons.Rounded.Close, "Stop editing", onClick = ::stopEditing)
                    else TipIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = { nav.back() })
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
                        TipIconButton(Icons.AutoMirrored.Rounded.Undo, "Undo", onClick = { vm.activeField.undoState.undo() }, enabled = vm.activeField.undoState.canUndo)
                        TipIconButton(Icons.AutoMirrored.Rounded.Redo, "Redo", onClick = { vm.activeField.undoState.redo() }, enabled = vm.activeField.undoState.canRedo)
                        TipIconButton(Icons.Rounded.Search, "Find", onClick = { findOpen = !findOpen })
                        TipIconButton(Icons.Rounded.Save, "Save", onClick = { vm.save() }, enabled = vm.dirty && !vm.saving)
                    } else {
                        if (markdown && content == TextEditorViewModel.Content.Field && !vm.windowed) {
                            Tip(if (preview) "Show the Markdown source" else "Show it formatted") {
                                IconButton(onClick = { preview = !preview; if (preview) findOpen = false }) {
                                    if (preview) Icon(Icons.Rounded.Code, "Show the Markdown source")
                                    else Icon(Icons.Rounded.Visibility, "Show it formatted")
                                }
                            }
                        }
                        if (ready) TipIconButton(Icons.Rounded.Search, "Find", onClick = { preview = false; findOpen = !findOpen })
                        Box {
                            TipIconButton(Icons.Rounded.MoreVert, "More", onClick = { menu = true })
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                if (ready && !showPreview) DropdownMenuItem(
                                    enabled = !vm.mustWrap,
                                    text = { Text(if (vm.mustWrap) "Wrap lines (some are too long not to)" else "Wrap lines") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Rounded.WrapText, null) },
                                    trailingIcon = { Checkbox(checked = settings.textWrap || vm.mustWrap, onCheckedChange = null, enabled = !vm.mustWrap) },
                                    onClick = { c.settings.setTextWrap(!settings.textWrap) },
                                )
                                if (rows != null && !showPreview) {
                                    DropdownMenuItem(
                                        text = { Text("Go to start") },
                                        leadingIcon = { Icon(Icons.Rounded.VerticalAlignTop, null) },
                                        onClick = { menu = false; scope.launch { listState.scrollToItem(0) } },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Go to end") },
                                        leadingIcon = { Icon(Icons.Rounded.VerticalAlignBottom, null) },
                                        onClick = { menu = false; scope.launch { listState.scrollToItem((rows.starts.size - 1).coerceAtLeast(0)) } },
                                    )
                                }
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
                    count = matchCount,
                    current = current,
                    onPrevious = { if (matchCount > 0) current = (current - 1 + matchCount) % matchCount },
                    onNext = { if (matchCount > 0) current = (current + 1) % matchCount },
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
                    TextEditorViewModel.Content.Field -> if (reading && rows == null) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator() }
                    } else if (showPreview) {
                        val text = remember(vm.field.text) { vm.field.text.toString() }
                        MarkdownPreview(
                            text, previewScroll,
                            onLink = { link -> scope.launch { openLink(context, c, nav, location, link) } },
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else if (rows != null) {
                        LinesView(
                            text = rows.text,
                            starts = rows.starts,
                            longest = rows.longest,
                            lang = vm.lang,
                            wrap = settings.textWrap || vm.mustWrap,
                            query = if (findOpen) q else "",
                            current = currentAt,
                            matches = matches,
                            state = listState,
                            modifier = Modifier.fillMaxSize().padding(top = 4.dp),
                        )
                    } else if (editingBig && big != null) {
                        WindowedLines(
                            doc = big,
                            lang = vm.lang,
                            prose = Languages.isProse(vm.lang),
                            query = if (findOpen) q else "",
                            matches = bigMatches,
                            current = current,
                            state = listState,
                            focus = focus,
                            onRowTap = { before, row, col, y ->
                                // The window follows the tap; the tapped line stays where it is on screen.
                                val off = big.recentreOnRow(before, row, col)
                                // The line's start in the window, so the line (not the cursor's row) keeps its place.
                                val lineStart = big.field.text.lastIndexOf('\n', (off - 1).coerceAtLeast(0)).let { if (off == 0) 0 else it + 1 }
                                big.jumpTo(listState, with(density) { 20.sp.toPx() }, lineStart, y, focus = true)
                            },
                            modifier = Modifier.fillMaxSize().padding(top = 4.dp),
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
            TextButton(onClick = { confirmLeave = false; vm.save(then = { vm.endEdit() }) }) { Text("Save") }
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
            TipIconButton(Icons.Rounded.KeyboardArrowUp, "Previous match", onClick = onPrevious, enabled = count > 0)
            TipIconButton(Icons.Rounded.KeyboardArrowDown, "Next match", onClick = onNext, enabled = count > 0)
            TipIconButton(Icons.Rounded.Close, "Close find", onClick = onClose)
        }
    }
}
