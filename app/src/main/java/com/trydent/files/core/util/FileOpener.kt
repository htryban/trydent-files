package com.trydent.files.core.util

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileSystem
import com.trydent.files.core.vfs.FileSystems
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/** Hands files to other apps: open, open with, share. */
object FileOpener {
    private fun authority(context: Context) = "${context.packageName}.files"

    /**
     * A content:// Uri for the item. Files the app process can't read (root-only paths,
     * network files) are first copied into the cache.
     */
    suspend fun uriFor(
        context: Context, fs: FileSystem, item: FileItem, progress: ((Long) -> Unit)? = null,
    ): Uri = FileProvider.getUriForFile(context, authority(context), readableFile(context, fs, item, progress))

    /** The file itself when the app process can read it, else a copy in the cache (root-only paths, network files). */
    suspend fun readableFile(
        context: Context, fs: FileSystem, item: FileItem, progress: ((Long) -> Unit)? = null,
    ): File = withContext(Dispatchers.IO) {
        fs.localPath(item.path)?.let(::File)?.takeIf { it.canRead() } ?: run {
            // Same file, same version: same folder, so opening a cloud file again reuses the download.
            val key = Integer.toHexString("${item.location}|${item.lastModified}|${item.size}".hashCode())
            val dir = File(context.cacheDir, "shared/$key").apply { mkdirs() }
            val out = File(dir, item.copyName)
            val reuse = fs.isRemote && out.exists() && (item.size == 0L || out.length() == item.size)
            if (!reuse) {
                // Its own partial file: the viewer may fetch a picture while it's also being shared.
                val part = File.createTempFile(".part", null, dir)
                fs.openInput(item.path).use { i ->
                    part.outputStream().use { o ->
                        val buf = ByteArray(256 * 1024)
                        var done = 0L
                        while (true) {
                            ensureActive()
                            val n = i.read(buf)
                            if (n < 0) break
                            o.write(buf, 0, n)
                            done += n
                            progress?.invoke(done)
                        }
                    }
                }
                if (!part.renameTo(out)) { part.delete(); throw java.io.IOException("Couldn't save “${item.name}”") }
            }
            out
        }
    }

    /**
     * Zips [folder] into the cache for sharing; returns its Uri and the bytes read.
     */
    suspend fun zipForSharing(
        context: Context, fss: FileSystems, folder: FileItem, progress: (Long) -> Unit,
    ): Pair<Uri, Long> = withContext(Dispatchers.IO) {
        val key = Integer.toHexString("zip|${folder.location}|${folder.lastModified}".hashCode())
        val dir = File(context.cacheDir, "shared/$key").apply { mkdirs() }
        val out = File(dir, folder.name.ifEmpty { "folder" } + ".zip")
        val part = File.createTempFile(".part", null, dir)
        var bytes = 0L
        try {
            part.outputStream().use { o -> Zipper.zip(fss, listOf(folder), o) { bytes = it; progress(it) } }
            if (!part.renameTo(out)) throw java.io.IOException("Couldn't save “${out.name}”")
        } finally {
            part.delete()
        }
        FileProvider.getUriForFile(context, authority(context), out) to bytes
    }

    /** One zip named [name] with all of [items] (files and folders), made in the cache for sharing. */
    suspend fun zipManyForSharing(
        context: Context, fss: FileSystems, items: List<FileItem>, name: String, progress: (Long) -> Unit,
    ): Uri = withContext(Dispatchers.IO) {
        val key = Integer.toHexString(items.joinToString("|") { "${it.location}@${it.lastModified}" }.hashCode())
        val dir = File(context.cacheDir, "shared/many-$key").apply { mkdirs() }
        val out = File(dir, name.replace('/', '_'))
        val part = File.createTempFile(".part", null, dir)
        try {
            part.outputStream().use { o -> Zipper.zip(fss, items, o) { progress(it) } }
            if (!part.renameTo(out)) throw java.io.IOException("Couldn't save “${out.name}”")
        } finally {
            part.delete()
        }
        FileProvider.getUriForFile(context, authority(context), out)
    }

    /** Opens a web link, usually in the app that owns it (a Google Doc in Docs). */
    fun openLink(context: Context, url: String, chooser: Boolean = false): Boolean {
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        val intent = if (chooser) Intent.createChooser(view, "Open with") else view
        return try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    fun shareText(context: Context, text: String) {
        val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Opens [uri] in another app: [component] when given (a default the user picked), else Android's choice. */
    fun open(context: Context, uri: Uri, mime: String, chooser: Boolean = false, component: ComponentName? = null): Boolean {
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        if (component != null && !chooser) {
            try {
                context.startActivity(Intent(view).setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return true
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        val intent = if (chooser) Intent.createChooser(view, "Open with") else view
        return try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
        } catch (_: ActivityNotFoundException) {
            if (!chooser) open(context, uri, "*/*", chooser = true) else false
        }
    }

    fun share(context: Context, uris: List<Uri>, mime: String) {
        val send = if (uris.size == 1) Intent(Intent.ACTION_SEND).apply {
            putExtra(Intent.EXTRA_STREAM, uris[0])
        } else Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        send.type = mime
        send.clipData = ClipData.newRawUri("", uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Clears files copied for earlier shares. */
    fun cleanCache(context: Context) {
        File(context.cacheDir, "shared").deleteRecursively()
    }
}
