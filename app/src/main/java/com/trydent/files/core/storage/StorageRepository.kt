package com.trydent.files.core.storage

import android.app.usage.StorageStatsManager
import android.content.ContentResolver
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.provider.MediaStore
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class Volume(
    val id: String,
    val label: String,
    val path: String,
    val primary: Boolean,
    val removable: Boolean,
    val totalBytes: Long,
    val freeBytes: Long,
) {
    val usedBytes: Long get() = (totalBytes - freeBytes).coerceAtLeast(0)
    val usedFraction: Float get() = if (totalBytes > 0) usedBytes.toFloat() / totalBytes else 0f
    val location: FsLocation get() = FsLocation(LocalFileSystem.ID, path)
}

class StorageRepository(private val context: Context) {
    private val sm = context.getSystemService(StorageManager::class.java)

    val hasAllFilesAccess: Boolean
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Environment.isExternalStorageManager()
        else context.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED

    val primaryPath: String get() = Environment.getExternalStorageDirectory().path

    suspend fun volumes(): List<Volume> = withContext(Dispatchers.IO) {
        sm.storageVolumes
            .filter { it.state == Environment.MEDIA_MOUNTED || it.state == Environment.MEDIA_MOUNTED_READ_ONLY }
            .mapNotNull { v ->
                val dir = v.dir() ?: return@mapNotNull null
                val (total, free) = if (v.isPrimary) primaryStats(dir) else statFs(dir)
                Volume(
                    id = v.uuid ?: "primary",
                    label = if (v.isPrimary) "Internal storage" else v.getDescription(context),
                    path = dir.path,
                    primary = v.isPrimary,
                    removable = v.isRemovable,
                    totalBytes = total,
                    freeBytes = free,
                )
            }
    }

    /** Whole-device numbers, like Settings shows (rounded total, e.g. 512 GB). */
    private fun primaryStats(dir: File): Pair<Long, Long> = runCatching {
        val ssm = context.getSystemService(StorageStatsManager::class.java)
        ssm.getTotalBytes(StorageManager.UUID_DEFAULT) to ssm.getFreeBytes(StorageManager.UUID_DEFAULT)
    }.getOrElse { statFs(dir) }

    private fun statFs(dir: File): Pair<Long, Long> = runCatching {
        val s = StatFs(dir.path); s.totalBytes to s.availableBytes
    }.getOrDefault(0L to 0L)

    private fun StorageVolume.dir(): File? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) directory
        else runCatching { javaClass.getMethod("getPathFile").invoke(this) as File }.getOrNull()
}

enum class Category { Downloads, Images, Videos, Audio, Documents, Apps }

data class CategoryStats(val count: Int, val bytes: Long)

/** Google-Files-style categories, from MediaStore (sees everything with "All files access"). */
class CategoryRepository(private val context: Context) {
    private val resolver: ContentResolver get() = context.contentResolver
    private val filesUri = MediaStore.Files.getContentUri("external")

    @Suppress("DEPRECATION")
    private val dataCol = MediaStore.MediaColumns.DATA

    private val docMimes = listOf(
        "application/pdf", "application/msword", "application/rtf", "text/plain", "text/csv",
        "application/epub+zip", "application/vnd.ms-excel", "application/vnd.ms-powerpoint",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "application/vnd.oasis.opendocument.text", "application/vnd.oasis.opendocument.spreadsheet",
        "application/vnd.oasis.opendocument.presentation",
    )

    private fun selection(c: Category): Pair<String, Array<String>> = when (c) {
        Category.Images -> "${MediaStore.Files.FileColumns.MEDIA_TYPE}=?" to arrayOf("${MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE}")
        Category.Videos -> "${MediaStore.Files.FileColumns.MEDIA_TYPE}=?" to arrayOf("${MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO}")
        Category.Audio -> "${MediaStore.Files.FileColumns.MEDIA_TYPE}=?" to arrayOf("${MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO}")
        Category.Documents ->
            "${MediaStore.MediaColumns.MIME_TYPE} IN (${docMimes.joinToString { "?" }})" to docMimes.toTypedArray()
        Category.Apps -> "(${MediaStore.MediaColumns.MIME_TYPE}=? OR $dataCol LIKE ?)" to
            arrayOf("application/vnd.android.package-archive", "%.apk")
        Category.Downloads -> "$dataCol LIKE ?" to arrayOf(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).path + "/%",
        )
    }

    suspend fun stats(c: Category): CategoryStats = withContext(Dispatchers.IO) {
        val (sel, args) = selection(c)
        runCatching {
            resolver.query(filesUri, arrayOf(MediaStore.MediaColumns.SIZE), sel, args, null)?.use { cur ->
                var bytes = 0L
                while (cur.moveToNext()) bytes += cur.getLong(0)
                CategoryStats(cur.count, bytes)
            }
        }.getOrNull() ?: CategoryStats(0, 0)
    }

    suspend fun items(c: Category): List<FileItem> = withContext(Dispatchers.IO) {
        val (sel, args) = selection(c)
        val projection = arrayOf(
            dataCol, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.MIME_TYPE,
        )
        val out = ArrayList<FileItem>()
        resolver.query(filesUri, projection, sel, args, "${MediaStore.MediaColumns.DATE_MODIFIED} DESC")?.use { cur ->
            while (cur.moveToNext()) {
                val path = cur.getString(0) ?: continue
                out += FileItem(
                    location = FsLocation(LocalFileSystem.ID, path),
                    isDirectory = false,
                    size = cur.getLong(1),
                    lastModified = cur.getLong(2) * 1000L,
                    mimeType = cur.getString(3),
                )
            }
        }
        out
    }
}
