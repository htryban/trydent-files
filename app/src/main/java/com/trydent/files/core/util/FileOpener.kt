package com.trydent.files.core.util

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.trydent.files.core.open.ViewerEntries
import com.trydent.files.core.vfs.ContentFileSystem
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
    ): Uri = uriOf(context, readableFile(context, fs, item, progress))

    /** A content:// Uri for a file from [readableFile]. */
    fun uriOf(context: Context, file: File): Uri = FileProvider.getUriForFile(context, authority(context), file)

    /**
     * What other apps get when files are dragged out to them: links to the [items] the app can read where
     * they are (folders, network and cloud files left out: there's no time to download mid-gesture), typed
     * so a drop target can tell pictures from documents. Null when none qualify.
     *
     * Files in the media index go as its links (content://media/...): every app can reach that provider,
     * so a drop target that looks a file up before it asks for the drop's read access (Teams does) gets an
     * answer, and the access the drag grants then lets it read. Other files go through the app's own provider.
     */
    fun dragClip(context: Context, fileSystems: FileSystems, items: List<FileItem>): ClipData? {
        val files = items.filter { !it.isDirectory }.distinctBy { it.path }.mapNotNull { item ->
            fileSystems.find(item.location.fsId)?.localPath(item.path)?.let(::File)?.takeIf { it.canRead() }
        }
        return clipOf(context, files)
    }

    /** Links to [files] as one typed clip (see [dragClip] for which links); null when none can be made. */
    fun clipOf(context: Context, files: List<File>, extras: android.os.PersistableBundle? = null): ClipData? {
        if (files.isEmpty()) return null
        val indexed = runCatching { mediaUris(context, files.map { it.path }) }.getOrDefault(emptyMap())
        val uris = files.mapNotNull { f ->
            indexed[f.path] ?: runCatching { FileProvider.getUriForFile(context, authority(context), f) }.getOrNull()
        }.distinct()
        if (uris.isEmpty()) return null
        val types = uris.map { context.contentResolver.getType(it) ?: "application/octet-stream" }.distinct()
        val label = files.joinToString(", ") { it.name }
        val desc = android.content.ClipDescription(label, types.toTypedArray()).apply { if (extras != null) setExtras(extras) }
        return ClipData(desc, ClipData.Item(uris.first())).apply {
            uris.drop(1).forEach { addItem(ClipData.Item(it)) }
        }
    }

    /** The media index's links for [paths] it holds, by path: typed (images, video, audio) where it can be. */
    private fun mediaUris(context: Context, paths: List<String>): Map<String, Uri> {
        // The volume column (needed to build the links) is Android 10's.
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) return emptyMap()
        val out = HashMap<String, Uri>()
        val cols = arrayOf(
            android.provider.MediaStore.MediaColumns._ID, android.provider.MediaStore.MediaColumns.DATA,
            android.provider.MediaStore.MediaColumns.VOLUME_NAME, android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE,
        )
        for (chunk in paths.chunked(200)) {
            val where = "${android.provider.MediaStore.MediaColumns.DATA} IN (${chunk.joinToString { "?" }})"
            context.contentResolver.query(
                android.provider.MediaStore.Files.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL), cols, where, chunk.toTypedArray(), null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val path = c.getString(1) ?: continue
                    val volume = c.getString(2) ?: android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY
                    val collection = when (c.getInt(3)) {
                        android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE -> android.provider.MediaStore.Images.Media.getContentUri(volume)
                        android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> android.provider.MediaStore.Video.Media.getContentUri(volume)
                        android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO -> android.provider.MediaStore.Audio.Media.getContentUri(volume)
                        else -> android.provider.MediaStore.Files.getContentUri(volume)
                    }
                    out[path] = android.content.ContentUris.withAppendedId(collection, id)
                }
            }
        }
        return out
    }

    /** The file itself when the app process can read it, else a copy in the cache (root-only paths, network files). */
    suspend fun readableFile(
        context: Context, fs: FileSystem, item: FileItem, progress: ((Long) -> Unit)? = null,
    ): File = withContext(Dispatchers.IO) {
        fs.localPath(item.path)?.let(::File)?.takeIf { it.canRead() } ?: run {
            // Same file, same version: same folder, so opening a cloud file again reuses the download.
            val key = Integer.toHexString("${item.location}|${item.lastModified}|${item.size}".hashCode())
            val dir = File(context.cacheDir, "shared/$key").apply { mkdirs() }
            val out = File(dir, item.copyName)
            val reuse = (fs.isRemote || fs.id == ContentFileSystem.ID) && out.exists() && (item.size == 0L || out.length() == item.size)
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
        // Never to our own viewer entries (they're for other apps asking us): that would open the file
        // right back here. So the system's own default is used when it's another app, else a chooser without us.
        val others = queryViewers(context, view)
        if (others.isEmpty()) return if (!chooser) open(context, uri, "*/*", chooser = true) else false
        val default = if (chooser) null else resolveViewer(context, view)
        val intent = if (default != null) Intent(view).setComponent(ComponentName(default.packageName, default.name)) else
            Intent.createChooser(view, if (chooser) "Open with" else null)
                .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, ViewerEntries.components(context))
        return try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    /** The activities of other apps that open [view]. */
    private fun queryViewers(context: Context, view: Intent): List<android.content.pm.ActivityInfo> {
        val pm = context.packageManager
        val list = if (android.os.Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(view, android.content.pm.PackageManager.ResolveInfoFlags.of(android.content.pm.PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION") pm.queryIntentActivities(view, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
        }
        return list.mapNotNull { it.activityInfo }.filter { it.packageName != context.packageName }
    }

    /** The app Android would open [view] with by itself (a default the user set); null when it would ask, or when that is us. */
    private fun resolveViewer(context: Context, view: Intent): android.content.pm.ActivityInfo? {
        val pm = context.packageManager
        val r = if (android.os.Build.VERSION.SDK_INT >= 33) {
            pm.resolveActivity(view, android.content.pm.PackageManager.ResolveInfoFlags.of(android.content.pm.PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION") pm.resolveActivity(view, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
        }
        val a = r?.activityInfo ?: return null
        return a.takeIf { it.packageName != context.packageName && it.packageName != "android" && !it.name.endsWith("ResolverActivity") }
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
