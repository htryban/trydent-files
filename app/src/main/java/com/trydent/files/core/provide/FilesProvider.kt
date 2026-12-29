package com.trydent.files.core.provide

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Point
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.system.ErrnoException
import android.system.OsConstants
import android.util.LruCache
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.trydent.files.AppContainer
import com.trydent.files.BuildConfig
import com.trydent.files.R
import com.trydent.files.TrydentApp
import com.trydent.files.core.diag.DiagLog
import com.trydent.files.core.util.FileOpener
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileKind
import com.trydent.files.core.vfs.FileSystem
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.security.MessageDigest

/**
 * This app's storage, servers and cloud accounts as a source in Android's file picker, and what the
 * files picked in PickActivity are handed out through. Read-only, and never root storage.
 * Only the system may browse it (MANAGE_DOCUMENTS); other apps reach just the files they were granted.
 */
class FilesProvider : DocumentsProvider() {
    override fun onCreate() = true

    // Android publishes providers before Application.onCreate has made the container.
    private fun container(): AppContainer = TrydentApp.awaitContainer() ?: throw FileNotFoundException("Trydent Files is still starting")

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val out = MatrixCursor(projection ?: ROOT_COLUMNS)
        val c = container()
        runBlocking {
            if (!c.settings.load().showInPicker) return@runBlocking
            c.pickPlaces().forEach { p ->
                val row = out.newRow()
                row.add(Root.COLUMN_ROOT_ID, idOf(p.location))
                row.add(Root.COLUMN_DOCUMENT_ID, idOf(p.location))
                // The picker's menu sorts by title: this keeps them together.
                row.add(Root.COLUMN_TITLE, "Trydent Files")
                row.add(Root.COLUMN_SUMMARY, p.label)
                row.add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
                row.add(Root.COLUMN_FLAGS, if (p.remote) 0 else Root.FLAG_LOCAL_ONLY)
                p.freeBytes?.let { row.add(Root.COLUMN_AVAILABLE_BYTES, it) }
            }
        }
        return out
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val out = MatrixCursor(projection ?: DOC_COLUMNS)
        val c = container()
        val loc = locationOf(c, documentId)
        val place = runBlocking { c.pickPlaces() }.firstOrNull { it.location == loc }
        // The top of a place is described without connecting to it.
        if (place != null) {
            out.newRow()
                .add(Document.COLUMN_DOCUMENT_ID, documentId)
                .add(Document.COLUMN_DISPLAY_NAME, place.label)
                .add(Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR)
                .add(Document.COLUMN_FLAGS, 0)
            return out
        }
        out.add(c, item(c, loc))
        return out
    }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor {
        val extras = Bundle()
        val out = object : MatrixCursor(projection ?: DOC_COLUMNS) {
            override fun getExtras() = extras
        }
        val c = container()
        val loc = locationOf(c, parentDocumentId)
        try {
            val hidden = runBlocking { c.settings.load() }.showHidden
            val fs = c.fileSystems[loc]
            runBlocking { fs.list(loc.path) }
                .filter { (hidden || !it.isHidden) && pickable(fs, it) }
                .forEach { remember(it); out.add(c, it) }
        } catch (e: Exception) {
            DiagLog.e(TAG, "couldn't list a folder for the picker", e)
            extras.putString(DocumentsContract.EXTRA_ERROR, e.message ?: "Couldn't open this folder")
        }
        return out
    }

    override fun getDocumentType(documentId: String): String =
        container().let { c -> item(c, locationOf(c, documentId)).documentMime() }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Files from Trydent Files are read-only here")
        val c = container()
        val loc = locationOf(c, documentId)
        val fs = fileSystem(c, loc)
        fs.localPath(loc.path)?.let { return ParcelFileDescriptor.open(File(it), ParcelFileDescriptor.MODE_READ_ONLY) }
        return try {
            // Sizes from the listing may be old, and the reader is told exactly where the file ends.
            val item = runBlocking { fs.stat(loc.path) }.also(::remember)
            if (item.exportExtension != null || item.size <= 0) {
                // Converted on the way out (Google Docs), or of unknown length: a whole copy first.
                val copy = runBlocking { FileOpener.readableFile(context!!, fs, item) }
                ParcelFileDescriptor.open(copy, ParcelFileDescriptor.MODE_READ_ONLY)
            } else {
                stream(context!!, fs, item)
            }
        } catch (e: FileNotFoundException) {
            throw e
        } catch (e: Exception) {
            DiagLog.e(TAG, "couldn't open a picked file", e)
            throw FileNotFoundException(e.message ?: "Couldn't open the file")
        }
    }

    override fun openDocumentThumbnail(documentId: String, sizeHint: Point, signal: CancellationSignal?): AssetFileDescriptor {
        val c = container()
        val loc = locationOf(c, documentId)
        val item = item(c, loc)
        val model = item.preview ?: fileSystem(c, loc).localPath(loc.path)?.let(::File) ?: throw FileNotFoundException("No thumbnail")
        val ctx = context!!
        val request = ImageRequest.Builder(ctx).data(model)
            .size(sizeHint.x.coerceIn(64, 1024), sizeHint.y.coerceIn(64, 1024)).allowHardware(false).build()
        val image = (runBlocking { SingletonImageLoader.get(ctx).execute(request) } as? SuccessResult)?.image
            ?: throw FileNotFoundException("No thumbnail")
        val tmp = File.createTempFile("pick-thumb", null, ctx.cacheDir)
        try {
            tmp.outputStream().use { image.toBitmap().compress(Bitmap.CompressFormat.JPEG, 85, it) }
            // The open descriptor keeps the data after the name is gone.
            return AssetFileDescriptor(ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY), 0, AssetFileDescriptor.UNKNOWN_LENGTH)
        } finally {
            tmp.delete()
        }
    }

    private fun MatrixCursor.add(c: AppContainer, item: FileItem) {
        val thumb = (item.kind == FileKind.Image || item.kind == FileKind.Video) &&
            (item.preview != null || c.fileSystems.find(item.location.fsId)?.localPath(item.path) != null)
        val row = newRow()
        row.add(Document.COLUMN_DOCUMENT_ID, idOf(item.location))
        row.add(Document.COLUMN_DISPLAY_NAME, item.copyName)
        row.add(Document.COLUMN_MIME_TYPE, item.documentMime())
        row.add(Document.COLUMN_FLAGS, if (thumb) Document.FLAG_SUPPORTS_THUMBNAIL else 0)
        if (!item.isDirectory && item.exportExtension == null) row.add(Document.COLUMN_SIZE, item.size)
        if (item.lastModified > 0) row.add(Document.COLUMN_LAST_MODIFIED, item.lastModified)
    }

    private fun item(c: AppContainer, loc: FsLocation): FileItem {
        val fs = fileSystem(c, loc)
        if (fs.isRemote) recent.get(loc)?.let { return it }
        return try {
            runBlocking { fs.stat(loc.path) }.also(::remember)
        } catch (e: Exception) {
            throw FileNotFoundException(e.message ?: "File not found")
        }
    }

    private fun fileSystem(c: AppContainer, loc: FsLocation): FileSystem =
        c.fileSystems.find(loc.fsId) ?: throw FileNotFoundException("This location isn't connected any more")

    companion object {
        private const val TAG = "TFProvider"
        const val AUTHORITY = BuildConfig.APPLICATION_ID + ".documents"

        private val ROOT_COLUMNS = arrayOf(
            Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY,
            Root.COLUMN_ICON, Root.COLUMN_FLAGS, Root.COLUMN_AVAILABLE_BYTES,
        )
        private val DOC_COLUMNS = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_FLAGS, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED,
        )

        /** What listings said about files on servers, so an app asking a picked file's name doesn't wait for one. */
        private val recent = LruCache<FsLocation, FileItem>(2000)
        fun remember(item: FileItem) { recent.put(item.location, item) }

        /**
         * The app that's given a file sees its id. Server and account ids can hold an email address, so
         * they go out as a hash; it stays the same, for apps that keep their access.
         */
        fun idOf(loc: FsLocation) = "${token(loc.fsId)}:${loc.path}"

        private fun token(fsId: String): String =
            if (fsId == LocalFileSystem.ID) fsId
            else MessageDigest.getInstance("SHA-256").digest(fsId.toByteArray()).take(8).joinToString("") { "%02x".format(it) }

        fun uriOf(loc: FsLocation) = DocumentsContract.buildDocumentUri(AUTHORITY, idOf(loc))!!

        fun locationOf(c: AppContainer, id: String): FsLocation {
            val at = id.indexOf(":/")
            if (at <= 0) throw FileNotFoundException("Unknown file")
            val fsId = c.fileSystems.all().map { it.id }.firstOrNull { token(it) == id.substring(0, at) }
                ?: throw FileNotFoundException("This location isn't connected any more")
            val loc = FsLocation(fsId, id.substring(at + 1))
            // Root storage and other apps' files are never handed out, nor this app's own private files.
            val ok = when (loc.fsId) {
                "root", "content" -> false
                LocalFileSystem.ID -> File(loc.path).canonicalPath.startsWith("/storage/")
                else -> ".." !in loc.path.split('/')
            }
            if (!ok) throw FileNotFoundException("Unknown file")
            return loc
        }

        /** Google Forms, Sites and the like have no file to hand over. */
        fun pickable(fs: FileSystem, item: FileItem) =
            item.isDirectory || item.exportExtension != null || !fs.opensOnWeb(item)

        private fun FileItem.documentMime(): String =
            if (isDirectory) Document.MIME_TYPE_DIR else resolvedMime.takeIf { it != "*/*" } ?: "application/octet-stream"

        /** The picker lists the sources again (one was added or removed, or the setting changed). */
        fun rootsChanged(context: Context) {
            context.contentResolver.notifyChange(DocumentsContract.buildRootsUri(AUTHORITY), null)
        }

        /** A descriptor that reads from the server as it's read; seeking reopens the file there. */
        private fun stream(context: Context, fs: FileSystem, item: FileItem): ParcelFileDescriptor {
            val thread = HandlerThread("pick-read").apply { start() }
            val callback = object : ProxyFileDescriptorCallback() {
                private var input: InputStream? = null
                private var pos = 0L

                override fun onGetSize() = item.size

                override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
                    try {
                        val want = minOf(size.toLong(), item.size - offset).toInt()
                        if (want <= 0) return 0
                        if (input == null || pos != offset) {
                            runCatching { input?.close() }
                            input = null
                            input = runBlocking { fs.openInput(item.path, offset) }
                            pos = offset
                        }
                        var got = 0
                        while (got < want) {
                            val n = input!!.read(data, got, want - got)
                            if (n < 0) break
                            got += n
                        }
                        pos += got
                        // Shorter than the server said: an error, not a file that quietly ends early.
                        if (got == 0) throw java.io.EOFException("the file ended early")
                        return got
                    } catch (e: Exception) {
                        DiagLog.e(TAG, "reading a picked file failed", e)
                        runCatching { input?.close() }
                        input = null
                        throw ErrnoException("read", OsConstants.EIO)
                    }
                }

                override fun onRelease() {
                    runCatching { input?.close() }
                    input = null
                    thread.quitSafely()
                }
            }
            return try {
                context.getSystemService(StorageManager::class.java)
                    .openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, callback, Handler(thread.looper))
            } catch (e: Exception) {
                thread.quitSafely()
                throw e
            }
        }
    }
}
