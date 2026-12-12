package com.trydent.files.core.storage

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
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
