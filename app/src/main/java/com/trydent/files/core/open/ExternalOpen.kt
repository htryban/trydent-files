package com.trydent.files.core.open

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.trydent.files.AppContainer
import com.trydent.files.core.settings.AppSettings
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.settings.SortSpec
import com.trydent.files.ui.components.sortFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** What another app asked us to open: the file, and its neighbours when it lives in a real folder. */
class ExternalTarget(
    val item: FileItem,
    /** The folder's files, for swiping on; just [item] when the file has no folder (content from another app). */
    val siblings: List<FileItem>,
    /** The file is on the phone's storage (so show in folder, delete and the like work). */
    val local: Boolean,
)

/**
 * Turns the Uri of an ACTION_VIEW into a file the viewers can open. A Uri that maps to a readable path
 * on shared storage (file://, the media index, the storage and downloads providers) opens as a local
 * file; anything else is read through [com.trydent.files.core.vfs.ContentFileSystem] while the
 * activity's read grant lasts.
 */
object ExternalOpen {
    private val storageRoots = listOf("/storage/", "/sdcard/", "/mnt/sdcard/")

    fun uriOf(intent: Intent): Uri? = intent.data
        ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
        ?: intent.getParcelableExtraCompat(Intent.EXTRA_STREAM)

    @Suppress("DEPRECATION")
    private fun Intent.getParcelableExtraCompat(key: String): Uri? =
        if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(key, Uri::class.java) else getParcelableExtra(key) as? Uri

    suspend fun resolve(context: Context, c: AppContainer, uri: Uri, mimeHint: String?): ExternalTarget = withContext(Dispatchers.IO) {
        val path = localPath(context, uri)
        if (path != null) {
            val item = c.localFs.stat(path)
            val folder = File(path).parent
            val siblings = runCatching {
                // Same order as the folder shows by default (name), so a swipe goes where the user expects.
                sortFiles(c.localFs.list(folder!!), SortSpec.DEFAULT, foldersFirst = false)
            }.getOrDefault(emptyList())
            return@withContext ExternalTarget(item, siblings.ifEmpty { listOf(item) }, local = true)
        }
        if (uri.scheme != "content") throw java.io.IOException("Can't read this file")
        val item = c.contentFs.register(uri, mimeHint)
        ExternalTarget(item, listOf(item), local = false)
    }

    /** A path on shared storage that [uri] stands for and this app can read; null for anything that isn't one. */
    private fun localPath(context: Context, uri: Uri): String? {
        val path = when (uri.scheme) {
            "file" -> uri.path
            "content" -> when (uri.authority) {
                MediaStore.AUTHORITY -> mediaPath(context, uri)
                "com.android.externalstorage.documents" -> documentPath(uri)
                "com.android.providers.media.documents" -> DocumentsContract.getDocumentId(uri).let { id ->
                    val (kind, n) = id.substringBefore(':') to id.substringAfter(':').toLongOrNull()
                    val base = when (kind) {
                        "image" -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                        "video" -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                        "audio" -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                        else -> null
                    }
                    if (base == null || n == null) null else mediaPath(context, android.content.ContentUris.withAppendedId(base, n))
                }
                "com.android.providers.downloads.documents" -> DocumentsContract.getDocumentId(uri).takeIf { it.startsWith("raw:") }?.removePrefix("raw:")
                else -> null
            }
            else -> null
        } ?: return null
        // Only shared storage: a provider or a file:// Uri must not make the app open its own or another app's private files.
        val file = File(path).canonicalFile
        if (storageRoots.none { file.path.startsWith(it) } || !file.isFile || !file.canRead()) return null
        return file.path
    }

    private fun mediaPath(context: Context, uri: Uri): String? = try {
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (_: Exception) {
        null
    }

    /** "primary:DCIM/a.jpg" is /storage/emulated/0/DCIM/a.jpg; "1234-ABCD:a.jpg" is /storage/1234-ABCD/a.jpg. */
    private fun documentPath(uri: Uri): String? {
        val id = runCatching { DocumentsContract.getDocumentId(uri) }.getOrNull() ?: return null
        val volume = id.substringBefore(':')
        val rest = id.substringAfter(':', "")
        if (rest.isEmpty() || ".." in rest.split('/')) return null
        return if (volume == "primary") "/storage/emulated/0/$rest" else "/storage/$volume/$rest"
    }
}

/**
 * The entries Trydent Files adds to other apps' "Open with" lists: one alias of ViewerActivity per kind
 * of file, each with its own name, switched off while Settings › Opening files turns that viewer off.
 */
object ViewerEntries {
    private val aliases = listOf("ViewerPhotos", "ViewerVideo", "ViewerAudio", "ViewerPdf", "ViewerText")

    fun components(context: Context): ArrayList<ComponentName> =
        aliases.mapTo(ArrayList()) { ComponentName(context.packageName, "com.trydent.files.$it") }

    /** Enables the entry of every viewer that is on, disables the rest. */
    fun sync(context: Context, s: AppSettings) {
        val on = mapOf(
            "ViewerPhotos" to s.builtInViewer, "ViewerVideo" to s.videoPlayer, "ViewerAudio" to s.audioPlayer,
            "ViewerPdf" to s.pdfViewer, "ViewerText" to s.textEditor,
        )
        val pm = context.packageManager
        for ((alias, enabled) in on) {
            val name = ComponentName(context.packageName, "com.trydent.files.$alias")
            val state = if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            if (pm.getComponentEnabledSetting(name) != state) pm.setComponentEnabledSetting(name, state, PackageManager.DONT_KILL_APP)
        }
    }
}
