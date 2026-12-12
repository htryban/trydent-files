package com.trydent.files.core.vfs

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.system.Os
import android.webkit.MimeTypeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Files other apps hand over as a content:// Uri (Photos, a browser download, a FileProvider), read-only.
 * There are no folders: an item is "/<id>/<name>" and [register] says which Uri an id stands for, in
 * memory only. Android's read grant for the Uri lasts as long as the activity that received it, so
 * nothing here may be kept or used later. FsLocation.parent is null for these (no "show in folder").
 */
class ContentFileSystem(private val context: Context) : FileSystem {
    override val id = ID
    override val label = "Opened from another app"
    override val capabilities = emptySet<Capability>()
    private val uris = ConcurrentHashMap<String, Uri>()
    private val resolver: ContentResolver get() = context.contentResolver

    /** Looks [uri] up (name, size, type) and returns its item. [mimeHint] is the type the sender declared. */
    suspend fun register(uri: Uri, mimeHint: String?): FileItem = withContext(Dispatchers.IO) {
        var name: String? = null
        var size = -1L
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { name = c.getString(it) }
                    c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { size = c.getLong(it) }
                }
            }
        } catch (_: Exception) {
            // A provider that doesn't answer queries can still hand out the bytes.
        }
        if (size < 0) size = try {
            resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
        } catch (e: FileNotFoundException) {
            throw FsException("The other app didn't share this file", e)
        } catch (e: SecurityException) {
            throw FsException("The other app didn't allow reading this file", e)
        }
        val mime = (resolver.getType(uri)?.takeIf { it != "application/octet-stream" && it != "*/*" && !it.endsWith("/*") }
            ?: mimeHint?.takeIf { it != "*/*" && !it.endsWith("/*") })
        val shown = displayName(name ?: uri.lastPathSegment, mime)
        val key = Integer.toHexString(uri.toString().hashCode())
        val path = "/$key/$shown"
        uris[path] = uri
        FileItem(FsLocation(ID, path), isDirectory = false, size = size.coerceAtLeast(0), lastModified = 0L, mimeType = mime)
    }

    /** The name with an extension that matches the type: the viewers tell file types apart by it. */
    private fun displayName(raw: String?, mime: String?): String {
        val clean = (raw ?: "file").substringAfterLast('/').ifBlank { "file" }
        val ext = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) } ?: return clean
        val have = clean.substringAfterLast('.', "").lowercase()
        val fits = have.isNotEmpty() && MimeTypeMap.getSingleton().getMimeTypeFromExtension(have).let { it == mime || it == null }
        return if (fits) clean else "$clean.$ext"
    }

    private fun uri(path: String) = uris[path] ?: throw FsException("This file was only shared for a moment: open it from the other app again")

    override suspend fun list(path: String): List<FileItem> = emptyList()
    override suspend fun stat(path: String): FileItem {
        val u = uri(path)
        val size = withContext(Dispatchers.IO) { runCatching { resolver.openAssetFileDescriptor(u, "r")?.use { it.length } }.getOrNull() ?: 0L }
        return FileItem(FsLocation(ID, path), isDirectory = false, size = size.coerceAtLeast(0), lastModified = 0L, mimeType = resolver.getType(u))
    }
    override suspend fun exists(path: String) = uris.containsKey(path)

    private fun readOnly(): Nothing = throw FsException("Files opened from another app can't be changed")
    override suspend fun mkdir(path: String) = readOnly()
    override suspend fun createFile(path: String) = readOnly()
    override suspend fun delete(path: String) = readOnly()
    override suspend fun rename(path: String, newName: String): String = readOnly()
    override suspend fun openOutput(path: String): OutputStream = readOnly()

    override suspend fun openInput(path: String): InputStream = openInput(path, 0)

    override suspend fun openInput(path: String, offset: Long): InputStream = withContext(Dispatchers.IO) {
        val u = uri(path)
        try {
            // A real file behind the descriptor seeks for free; a pipe or a stream provider can't, so it is read through.
            val pfd = resolver.openFileDescriptor(u, "r") ?: throw FsException("Couldn't read the shared file")
            val seekable = runCatching { Os.lseek(pfd.fileDescriptor, 0, android.system.OsConstants.SEEK_CUR) }.isSuccess
            if (seekable) {
                val input = ParcelInput(pfd)
                if (offset > 0) input.channel.position(offset)
                return@withContext input
            }
            pfd.close()
        } catch (e: FileNotFoundException) {
            // Not a file descriptor provider: fall through to a plain stream.
        } catch (e: SecurityException) {
            throw FsException("The other app didn't allow reading this file", e)
        }
        val stream = resolver.openInputStream(u) ?: throw FsException("Couldn't read the shared file")
        var left = offset
        while (left > 0) {
            val n = stream.skip(left)
            if (n <= 0) { if (stream.read() < 0) break else left-- } else left -= n
        }
        stream
    }

    private class ParcelInput(private val pfd: android.os.ParcelFileDescriptor) :
        FilterInputStream(FileInputStream(pfd.fileDescriptor)) {
        val channel get() = (`in` as FileInputStream).channel
        override fun close() { try { super.close() } finally { pfd.close() } }
    }

    companion object {
        const val ID = "content"
    }
}
