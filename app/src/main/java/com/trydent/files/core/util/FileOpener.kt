package com.trydent.files.core.util

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileSystem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Hands files to other apps: open, open with, share. */
object FileOpener {
    private fun authority(context: Context) = "${context.packageName}.files"

    /**
     * A content:// Uri for the item. Files the app process can't read (root-only paths,
     * network files) are first copied into the cache.
     */
    suspend fun uriFor(context: Context, fs: FileSystem, item: FileItem): Uri = withContext(Dispatchers.IO) {
        val local = fs.localPath(item.path)?.let(::File)?.takeIf { it.canRead() }
        val file = local ?: run {
            val dir = File(context.cacheDir, "shared/${System.nanoTime()}").apply { mkdirs() }
            val out = File(dir, item.name)
            fs.openInput(item.path).use { i -> out.outputStream().use { o -> i.copyTo(o, 256 * 1024) } }
            out
        }
        FileProvider.getUriForFile(context, authority(context), file)
    }

    fun open(context: Context, uri: Uri, mime: String, chooser: Boolean = false): Boolean {
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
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
