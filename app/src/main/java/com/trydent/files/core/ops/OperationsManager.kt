package com.trydent.files.core.ops

import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileSystem
import com.trydent.files.core.vfs.FileSystems
import com.trydent.files.core.vfs.FsException
import com.trydent.files.core.vfs.FsLocation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

data class ClipState(val items: List<FileItem>, val cut: Boolean)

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

    private val _progress = MutableStateFlow<OpProgress?>(null)
    val progress: StateFlow<OpProgress?> = _progress.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    /** Folders whose contents changed; open browsers reload when they see their own location. */
    private val _changes = MutableSharedFlow<FsLocation>(extraBufferCapacity = 32)
    val changes: SharedFlow<FsLocation> = _changes.asSharedFlow()

    private var job: Job? = null
    val busy: Boolean get() = job?.isActive == true

    fun copy(items: List<FileItem>) { _clipboard.value = ClipState(items, cut = false) }
    fun cut(items: List<FileItem>) { _clipboard.value = ClipState(items, cut = true) }
    fun clearClipboard() { _clipboard.value = null }
    fun cancel() { job?.cancel() }
    fun notifyChanged(location: FsLocation) { _changes.tryEmit(location) }
    fun message(text: String) { _messages.tryEmit(text) }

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
                    val target = dest.child(uniqueName(destFs, dest, item.name))
                    val sameFs = srcFs.id == destFs.id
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
                message("${if (clip.cut) "Moved" else "Copied"} ${plural(clip.items.size)}")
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

    fun delete(items: List<FileItem>) {
        if (items.isEmpty()) return
        if (busy) { message("Another operation is still running"); return }
        job = scope.launch(Dispatchers.IO) {
            _progress.value = OpProgress(title = "Deleting ${plural(items.size)}", filesTotal = items.size)
            val touched = mutableSetOf<FsLocation>()
            try {
                items.forEachIndexed { i, item ->
                    coroutineContext.ensureActive()
                    _progress.value = _progress.value?.copy(currentName = item.name, filesDone = i)
                    fss[item.location].delete(item.path)
                    item.location.parent?.let { touched += it }
                }
                message("Deleted ${plural(items.size)}")
            } catch (e: CancellationException) {
                message("Delete stopped")
            } catch (e: Throwable) {
                message(e.message ?: "Couldn't delete")
            } finally {
                _progress.value = null
                touched.forEach { _changes.tryEmit(it) }
            }
        }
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
        if (item.isDirectory && !item.isSymlink) {
            destFs.mkdir(target.path)
            for (child in srcFs.list(item.path)) copyTree(srcFs, child, destFs, target.child(child.name), p)
            return
        }
        p.value = p.value.copy(currentName = item.name)
        srcFs.openInput(item.path).use { input ->
            destFs.openOutput(target.path).use { output ->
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
            }
        }
        p.value = p.value.copy(filesDone = p.value.filesDone + 1)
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
