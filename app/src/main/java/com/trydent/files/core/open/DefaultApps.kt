package com.trydent.files.core.open

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Build
import android.webkit.MimeTypeMap
import androidx.compose.runtime.Immutable
import com.trydent.files.core.audio.AudioFiles
import com.trydent.files.core.text.TextFiles
import com.trydent.files.core.video.VideoFiles
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileKind
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.ui.viewer.Pictures
import kotlinx.serialization.Serializable

/** The app's own viewers. */
@Serializable
enum class BuiltIn(val label: String) {
    Photos("Trydent Files photo viewer"),
    Pdf("Trydent Files PDF viewer"),
    Text("Trydent Files text editor"),
    Audio("Trydent Files audio player"),
    Video("Trydent Files video player"),
}

/**
 * What opens a file type: one of the app's own viewers, another app's activity, or the system's
 * chooser every time.
 */
@Immutable
@Serializable
data class OpenChoice(
    val builtIn: BuiltIn? = null,
    val pkg: String? = null,
    val activity: String? = null,
    /** The app's name when it was picked (shown if it's uninstalled since). */
    val label: String? = null,
    /** Ask every time, with the system's chooser. */
    val ask: Boolean = false,
) {
    val component: ComponentName? get() = if (pkg != null && activity != null) ComponentName(pkg, activity) else null

    fun describe(context: Context): String = when {
        builtIn != null -> builtIn.label
        ask -> "Ask every time"
        pkg != null -> DefaultApps.appLabel(context, pkg)?.let { app -> if (label != null && label != app) "$app · $label" else app }
            ?: label?.let { "$it (not installed)" } ?: pkg
        else -> "System default"
    }

    companion object {
        val Ask = OpenChoice(ask = true)
        fun of(builtIn: BuiltIn) = OpenChoice(builtIn = builtIn)
        fun of(app: AppTarget) = OpenChoice(pkg = app.pkg, activity = app.activity, label = app.label)
    }
}

/** An activity of another app that can open files. */
@Immutable
data class AppTarget(val pkg: String, val activity: String, val label: String) {
    val component get() = ComponentName(pkg, activity)
}

/** Which apps can open which file types, and the built-in viewers that fit a type. */
object DefaultApps {
    /** Extensions with no type of their own still need one to ask other apps about. */
    fun mimeFor(ext: String): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: when (ext) {
            "md", "markdown", "log", "conf", "cfg", "ini", "prop", "properties", "sh", "kt", "kts", "gradle",
            "toml", "yml", "yaml", "rc", "env" -> "text/plain"
            "apks", "xapk", "apkm" -> "application/octet-stream"
            else -> "application/octet-stream"
        }

    /** "PDF", ".tar.gz" style names, as the user types them, cleaned to a key: "pdf". */
    fun cleanExtension(input: String): String = input.trim().trimStart('*').trimStart('.').lowercase()

    fun validExtension(ext: String) = ext.isNotEmpty() && ext.length <= 16 && ext.none { it.isWhitespace() || it == '/' }

    /** The app's own viewers that can show files ending in [ext]. */
    fun builtInsFor(ext: String): List<BuiltIn> {
        val probe = FileItem(FsLocation("local", "/x.$ext"), isDirectory = false, size = 0, lastModified = 0)
        return buildList {
            if (Pictures.viewable(probe)) add(BuiltIn.Photos)
            if (ext == "pdf") add(BuiltIn.Pdf)
            if (AudioFiles.playable(probe)) add(BuiltIn.Audio)
            if (VideoFiles.playable(probe)) add(BuiltIn.Video)
            // Any file can be read as text, but only offer it for types that are text, or unknown ones.
            if (TextFiles.isText(probe) || FileKind.of(ext) == FileKind.Other && ext !in neverText) add(BuiltIn.Text)
        }
    }

    private val neverText = setOf("bin", "img", "iso", "so", "dex", "exe", "dll", "db", "sqlite", "dat")

    /** The built-in viewer an item opens in when no default app is set and its toggle is on. */
    fun probeUri(context: Context, ext: String): Uri = Uri.parse("content://${context.packageName}.files/probe/file.$ext")

    /** Activities that say they open [mime] files (as a content:// Uri, like the app hands out). */
    fun appsFor(context: Context, ext: String, mime: String = mimeFor(ext)): List<AppTarget> =
        query(context, Intent(Intent.ACTION_VIEW).setDataAndType(probeUri(context, ext), mime))

    /** Every app that opens some kind of file: the "other app" list, for apps that don't list this type. */
    fun allFileApps(context: Context): List<AppTarget> =
        query(context, Intent(Intent.ACTION_VIEW).setDataAndType(probeUri(context, "bin"), "*/*"))

    private fun query(context: Context, intent: Intent): List<AppTarget> {
        val pm = context.packageManager
        val list: List<ResolveInfo> = if (Build.VERSION.SDK_INT >= 33) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION") pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }
        return list.asSequence()
            .mapNotNull { r -> r.activityInfo?.takeIf { it.exported && it.packageName != context.packageName }?.let { r to it } }
            .map { (r, a) -> AppTarget(a.packageName, a.name, r.loadLabel(pm).toString()) }
            .distinctBy { it.pkg to it.activity }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    /** The app Android opens [mime] files with when nobody chooses: null when it would ask. */
    fun systemDefault(context: Context, ext: String, mime: String = mimeFor(ext)): AppTarget? {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(probeUri(context, ext), mime)
        val r = if (Build.VERSION.SDK_INT >= 33) {
            pm.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION") pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        } ?: return null
        val a = r.activityInfo ?: return null
        // The resolver ("Open with") belongs to the system: there's no default.
        if (a.packageName == "android" || a.name.endsWith("ResolverActivity") || a.packageName == context.packageName) return null
        return AppTarget(a.packageName, a.name, r.loadLabel(pm).toString())
    }

    fun appLabel(context: Context, pkg: String): String? = runCatching {
        val pm = context.packageManager
        pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString()
    }.getOrNull()

    fun installed(context: Context, pkg: String): Boolean = appLabel(context, pkg) != null

    /** Common file types, by group, for the settings list (the user can add any other). */
    val common: List<Pair<String, List<String>>> = listOf(
        "Pictures" to listOf("jpg", "png", "gif", "webp", "heic", "avif", "bmp", "svg"),
        "Videos" to listOf("mp4", "mkv", "webm", "mov", "avi", "3gp"),
        "Audio" to listOf("mp3", "m4a", "flac", "ogg", "opus", "wav", "aac"),
        "Documents" to listOf("pdf", "doc", "docx", "odt", "rtf", "epub"),
        "Spreadsheets and slides" to listOf("xls", "xlsx", "ods", "csv", "ppt", "pptx", "odp"),
        "Text and code" to listOf("txt", "md", "log", "json", "xml", "html", "yaml", "sh", "py", "kt", "js"),
        "Archives and apps" to listOf("zip", "7z", "rar", "tar", "gz", "apk", "apks", "xapk", "apkm"),
    )
}
