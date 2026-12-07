package com.trydent.files.core.ops

import com.trydent.files.core.util.Zipper
import com.trydent.files.core.vfs.Abortable
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileSystem
import com.trydent.files.core.vfs.FileSystems
import com.trydent.files.core.vfs.FsException
import com.trydent.files.core.vfs.FsLocation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

data class ClipState(val items: List<FileItem>, val cut: Boolean)

/** What a clipboard holds, folders' contents included. */
data class ClipSummary(val folders: Int, val files: Int, val bytes: Long)

data class OpProgress(
    val title: String,
    val currentName: String = "",
    val bytesDone: Long = 0,
    val bytesTotal: Long = 0,
    val filesDone: Int = 0,
    val filesTotal: Int = 0,
) {
    /** null while sizing up the job. */
    val fraction: Float?
        get() = when {
            bytesTotal > 0 -> (bytesDone.toFloat() / bytesTotal).coerceIn(0f, 1f)
            filesTotal > 0 -> (filesDone.toFloat() / filesTotal).coerceIn(0f, 1f)
            else -> null
        }
}

/** Clipboard plus copy/move/delete jobs that outlive any one screen. */
class OperationsManager(private val fss: FileSystems, private val scope: CoroutineScope) {
    private val _clipboard = MutableStateFlow<ClipState?>(null)
    val clipboard: StateFlow<ClipState?> = _clipboard.asStateFlow()

    private val _clipSummary = MutableStateFlow<ClipSummary?>(null)
    /** Counted once per clipboard, off the main thread; null while counting (or when it's empty). */
    val clipSummary: StateFlow<ClipSummary?> = _clipSummary.asStateFlow()

    init {
        scope.launch {
            _clipboard.collectLatest { clip ->
                _clipSummary.value = null
                if (clip != null) _clipSummary.value = withContext(Dispatchers.IO) { summarize(clip.items) }
            }
        }
    }

    private suspend fun summarize(items: List<FileItem>): ClipSummary {
        var folders = 0; var files = 0; var bytes = 0L
        suspend fun walk(fs: FileSystem, item: FileItem) {
            coroutineContext.ensureActive()
            if (item.isDirectory && !item.isSymlink) {
                folders++
                for (child in runCatching { fs.list(item.path) }.getOrDefault(emptyList())) walk(fs, child)
            } else { files++; bytes += item.size }
        }
        for (item in items) walk(runCatching { fss[item.location] }.getOrNull() ?: continue, item)
        return ClipSummary(folders, files, bytes)
    }

    private val _progress = MutableStateFlow<OpProgress?>(null)
    val progress: StateFlow<OpProgress?> = _progress.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val _done = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** Short success labels, shown as the quick green toast instead of a snackbar. */
    val done: SharedFlow<String> = _done.asSharedFlow()

    /** Folders whose contents changed; open browsers reload when they see their own location. */
    private val _changes = MutableSharedFlow<FsLocation>(extraBufferCapacity = 32)
    val changes: SharedFlow<FsLocation> = _changes.asSharedFlow()

    private var job: Job? = null
    val busy: Boolean get() = job?.isActive == true

    fun copy(items: List<FileItem>) {
        _clipboard.value = ClipState(items, cut = false)
        done("Copied")
    }
    fun cut(items: List<FileItem>) {
        _clipboard.value = ClipState(items, cut = true)
        done("Cut")
    }
    fun clearClipboard() { _clipboard.value = null }
    fun cancel() { job?.cancel() }
    fun notifyChanged(location: FsLocation) { _changes.tryEmit(location) }
    fun message(text: String) { _messages.tryEmit(text) }
    /** A success the user doesn't need to read: a short label (“Copied”) for the quick green toast. */
    fun done(label: String) { _done.tryEmit(label) }

    fun paste(dest: FsLocation) {
        val clip = _clipboard.value ?: return
        transfer(clip.items, dest, clip.cut, fromClipboard = true)
    }

    /** Copy or move [items] into [dest] (paste, the other pane, drag and drop). */
    fun transfer(items: List<FileItem>, dest: FsLocation, move: Boolean, fromClipboard: Boolean = false) {
        if (items.isEmpty()) return
        if (busy) { message("Another operation is still running"); return }
        val clip = ClipState(items, cut = move)
        val verb = if (clip.cut) "Moving" else "Copying"
        job = scope.launch(Dispatchers.IO) {
            val destFs = fss[dest]
            val p = MutableStateFlow(OpProgress(title = "$verb ${plural(clip.items.size)}"))
            val forward = launch { p.collect { _progress.value = it } }
            try {
                // Size up the job first so progress is meaningful.
                var bytes = 0L; var files = 0
                for (item in clip.items) {
                    val (b, f) = measure(fss[item.location], item)
                    bytes += b; files += f
                }
                p.value = p.value.copy(bytesTotal = bytes, filesTotal = files)
                for (item in clip.items) {
                    coroutineContext.ensureActive()
                    val srcFs = fss[item.location]
                    if (dest.fsId == item.location.fsId &&
                        (dest.path == item.path || dest.path.startsWith(item.path.trimEnd('/') + "/"))
                    ) throw FsException("Can't put “${item.name}” inside itself")
                    if (clip.cut && item.location.parent == dest) continue // already here
                    val sameFs = srcFs.id == destFs.id
                    val target = dest.child(uniqueName(destFs, dest, if (sameFs) item.name else item.copyName))
                    when {
                        clip.cut && sameFs && srcFs.move(item.path, target.path) -> {
                            val (b, f) = measure(srcFs, item)
                            p.value = p.value.copy(bytesDone = p.value.bytesDone + b, filesDone = p.value.filesDone + f)
                        }
                        !clip.cut && sameFs && srcFs.copyWithin(item.path, target.path) -> {
                            val (b, f) = measure(srcFs, item)
                            p.value = p.value.copy(bytesDone = p.value.bytesDone + b, filesDone = p.value.filesDone + f)
                        }
                        else -> {
                            copyTree(srcFs, item, destFs, target, p)
                            if (clip.cut) srcFs.delete(item.path)
                        }
                    }
                    if (clip.cut) item.location.parent?.let { _changes.tryEmit(it) }
                }
                if (clip.cut && fromClipboard) _clipboard.value = null
                done(if (clip.cut) "Moved" else "Copied")
            } catch (e: CancellationException) {
                message("${verb.removeSuffix("ing")}ing cancelled")
            } catch (e: Throwable) {
                message(e.message ?: "Something went wrong")
            } finally {
                forward.cancel()
                _progress.value = null
                _changes.tryEmit(dest)
            }
        }
    }

    /** Returns false when the delete didn't start (another operation is running). */
    fun delete(items: List<FileItem>): Boolean {
        if (items.isEmpty()) return false
        if (busy) { message("Another operation is still running"); return false }
        val trash = runCatching { fss[items[0].location].deleteGoesToTrash }.getOrDefault(false)
        job = scope.launch(Dispatchers.IO) {
            _progress.value = OpProgress(
                title = if (trash) "Moving ${plural(items.size)} to trash" else "Deleting ${plural(items.size)}",
                filesTotal = items.size,
            )
            val touched = mutableSetOf<FsLocation>()
            try {
                items.forEachIndexed { i, item ->
                    coroutineContext.ensureActive()
                    _progress.value = _progress.value?.copy(currentName = item.name, filesDone = i)
                    fss[item.location].delete(item.path)
                    item.location.parent?.let { touched += it }
                }
                done(if (trash) "Moved to trash" else "Deleted")
            } catch (e: CancellationException) {
                message("Delete stopped")
            } catch (e: Throwable) {
                message(e.message ?: "Couldn't delete")
            } finally {
                _progress.value = null
                touched.forEach { _changes.tryEmit(it) }
            }
        }
        return true
    }

    private suspend fun measure(fs: FileSystem, item: FileItem): Pair<Long, Int> {
        if (!item.isDirectory || item.isSymlink) return item.size to 1
        var bytes = 0L; var files = 0
        for (child in runCatching { fs.list(item.path) }.getOrDefault(emptyList())) {
            coroutineContext.ensureActive()
            val (b, f) = measure(fs, child)
            bytes += b; files += f
        }
        return bytes to files
    }

    private suspend fun copyTree(
        srcFs: FileSystem, item: FileItem, destFs: FileSystem, target: FsLocation, p: MutableStateFlow<OpProgress>,
    ) {
        coroutineContext.ensureActive()
        val sameFs = srcFs.id == destFs.id
        if (item.isDirectory && !item.isSymlink) {
            destFs.mkdir(target.path)
            for (child in srcFs.list(item.path)) {
                copyTree(srcFs, child, destFs, target.child(if (sameFs) child.name else child.copyName), p)
            }
            return
        }
        p.value = p.value.copy(currentName = item.name)
        // Cloud storage copies a file on the server, without downloading it.
        if (sameFs && srcFs.copyWithin(item.path, target.path)) {
            p.value = p.value.copy(bytesDone = p.value.bytesDone + item.size, filesDone = p.value.filesDone + 1)
            return
        }
        srcFs.openInput(item.path).use { input ->
            val output = destFs.openOutput(target.path)
            try {
                val buf = ByteArray(256 * 1024)
                var lastEmit = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    output.write(buf, 0, n)
                    lastEmit += n
                    if (lastEmit >= 1 shl 20) {
                        p.value = p.value.copy(bytesDone = p.value.bytesDone + lastEmit); lastEmit = 0
                    }
                }
                p.value = p.value.copy(bytesDone = p.value.bytesDone + lastEmit)
                output.close()
            } catch (t: Throwable) {
                // Leave no half-copied file behind: drop an upload, or delete what was written.
                if (output is Abortable) output.abort()
                else {
                    runCatching { output.close() }
                    withContext(NonCancellable) { runCatching { destFs.delete(target.path) } }
                }
                throw t
            }
        }
        p.value = p.value.copy(filesDone = p.value.filesDone + 1)
    }

    /**
     * Runs [block] under the progress card, with its cancel button: downloading a cloud file to
     * open or share it. [block] reports bytes done through its argument.
     */
    fun fetch(
        title: String, total: Long, cancelled: String = "Download cancelled", failed: String = "Couldn't download",
        block: suspend (progress: (Long) -> Unit) -> Unit,
    ) {
        if (busy) { message("Another operation is still running"); return }
        job = scope.launch(Dispatchers.IO) {
            _progress.value = OpProgress(title = title, bytesTotal = total)
            try {
                block { done -> _progress.value = _progress.value?.copy(bytesDone = done) }
            } catch (e: CancellationException) {
                message(cancelled)
            } catch (e: Throwable) {
                message(e.message?.let { "$failed: $it" } ?: failed)
            } finally {
                _progress.value = null
            }
        }
    }

    /** Puts the progress card's total in place once it's known (after measuring what a [fetch] does). */
    fun setProgressTotal(total: Long) { _progress.value = _progress.value?.copy(bytesTotal = total) }

    /** Zips [items] into a new file [name] in [dest] (renamed if taken), under the progress card. */
    fun compress(items: List<FileItem>, dest: FsLocation, name: String) {
        if (items.isEmpty()) return
        if (busy) { message("Another operation is still running"); return }
        job = scope.launch(Dispatchers.IO) {
            _progress.value = OpProgress(title = "Compressing ${plural(items.size)}")
            val destFs = fss[dest]
            var target: FsLocation? = null
            var written = false
            try {
                val total = Zipper.measure(fss, items)
                _progress.value = _progress.value?.copy(bytesTotal = total)
                target = dest.child(uniqueName(destFs, dest, name))
                val out = destFs.openOutput(target.path)
                try {
                    Zipper.zip(fss, items, NonClosing(out)) { done -> _progress.value = _progress.value?.copy(bytesDone = done) }
                    out.close()
                    written = true
                } finally {
                    if (!written) { if (out is Abortable) out.abort() else runCatching { out.close() } }
                }
                done("Compressed")
            } catch (e: CancellationException) {
                message("Compress cancelled")
            } catch (e: Throwable) {
                message(e.message?.let { "Couldn't compress: $it" } ?: "Couldn't compress")
            } finally {
                if (!written) target?.let { t -> withContext(NonCancellable) { runCatching { if (destFs.exists(t.path)) destFs.delete(t.path) } } }
                _progress.value = null
                _changes.tryEmit(dest)
            }
        }
    }

    /** Lets a zip close its own buffers without closing (committing) the file under it. */
    private class NonClosing(private val out: java.io.OutputStream) : java.io.OutputStream() {
        override fun write(b: Int) = out.write(b)
        override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
        override fun flush() = out.flush()
        override fun close() = out.flush()
    }

    /** "name.ext" -> "name (1).ext" when taken. */
    private suspend fun uniqueName(fs: FileSystem, dir: FsLocation, name: String): String {
        if (!fs.exists(dir.child(name).path)) return name
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        val stem = name.substring(0, dot); val ext = name.substring(dot)
        var i = 1
        while (fs.exists(dir.child("$stem ($i)$ext").path)) i++
        return "$stem ($i)$ext"
    }

    private fun plural(n: Int) = if (n == 1) "1 item" else "$n items"
}
