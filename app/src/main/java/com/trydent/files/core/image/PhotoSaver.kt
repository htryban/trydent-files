package com.trydent.files.core.image

import android.content.Context
import android.media.MediaScannerConnection
import com.trydent.files.core.ops.OperationsManager
import com.trydent.files.core.vfs.Abortable
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileSystem
import com.trydent.files.core.vfs.FsException
import com.trydent.files.core.vfs.FsLocation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Writes an edited picture back through the file system, as a new file next to the original or over it. */
object PhotoSaver {
    /** "<stem>-edited.<ext>", then "<stem>-edited-2.<ext>", ... the first name not taken in the folder. */
    private suspend fun copyName(fs: FileSystem, folder: FsLocation, name: String, extension: String): String {
        val stem = name.substringBeforeLast('.', name).ifEmpty { name }
        var n = 1
        while (true) {
            val candidate = if (n == 1) "$stem-edited.$extension" else "$stem-edited-$n.$extension"
            if (!fs.exists(folder.child(candidate).path)) return candidate
            n++
        }
    }

    /**
     * Renders [spec] from [source] (the readable copy of [item]) and saves it. Returns the new
     * file as the file system now reports it: the copy, or [item] itself after an overwrite.
     */
    suspend fun save(
        context: Context, ops: OperationsManager, fs: FileSystem, item: FileItem, source: File, spec: EditSpec, asCopy: Boolean,
    ): FileItem {
        val plan = ImageEditor.plan(source, item.name)
        val temp = ImageEditor.render(source, spec, plan, context.cacheDir)
        try {
            val target = if (asCopy || !plan.canReplace) {
                val folder = item.location.parent ?: throw EditException("This folder can't hold a copy")
                folder.child(copyName(fs, folder, item.name, plan.extension)).path
            } else item.path
            withContext(Dispatchers.IO) { write(fs, target, temp) }
            val saved = fs.stat(target)
            item.location.parent?.let(ops::notifyChanged)
            fs.localPath(target)?.let { MediaScannerConnection.scanFile(context, arrayOf(it), null, null) }
            return saved
        } finally {
            temp.delete()
        }
    }

    // The temp file is complete before the target is opened, so a failed render never touches the original.
    private suspend fun write(fs: FileSystem, path: String, temp: File) {
        val out = try {
            fs.openOutput(path)
        } catch (e: FsException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw FsException(e.message ?: "Couldn't write the file", e)
        }
        var copied = false
        try {
            temp.inputStream().use { it.copyTo(out) }
            copied = true
        } finally {
            if (!copied) { if (out is Abortable) out.abort() else runCatching { out.close() } }
        }
        out.close()
    }
}
