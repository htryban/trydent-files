package com.trydent.files.core.apk

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.AtomicFile
import android.util.Log
import com.trydent.files.core.ops.OperationsManager
import com.trydent.files.core.settings.AfterInstall
import com.trydent.files.core.settings.SettingsRepository
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileSystems
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import com.trydent.files.core.vfs.RootFileSystem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/** An APK handed to an installer, and what the package looked like just before. */
@Serializable
data class OpenedApk(
    val fsId: String,
    val path: String,
    val size: Long,
    val modified: Long,
    val pkg: String,
    val versionCode: Long,
    val label: String,
    /** The installed app's last update time when the file was opened; 0 when it wasn't installed. */
    val updatedBefore: Long,
    val openedAt: Long,
)

/** An installed APK whose file could go: [toTrash] says whether deleting it can be undone. */
data class LeftoverApk(val opened: OpenedApk, val item: FileItem, val toTrash: Boolean)

/**
 * Notices when an APK opened from the app got installed, and offers to delete the file (or deletes it,
 * see [AfterInstall]). The installer is another app and reports nothing back, so the package itself is
 * compared: updated since the file was opened, and at the file's version. Opened APKs are kept on disk,
 * because installing a new Trydent Files ends this process. Only files on this device count: one on a
 * network share or in a cloud is likely kept there on purpose.
 */
class InstalledApkWatch(
    private val context: Context,
    private val fss: FileSystems,
    private val settings: SettingsRepository,
    private val ops: OperationsManager,
) {
    private val pm = context.packageManager
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(OpenedApk.serializer())
    private val store = AtomicFile(File(context.filesDir, "opened-apks.json"))
    private val lock = Mutex()

    private val _ask = MutableStateFlow<LeftoverApk?>(null)
    /** The installed APK to ask about, if any. */
    val ask: StateFlow<LeftoverApk?> = _ask.asStateFlow()

    /** Reads [file], the readable copy of [item], before it is opened; null when it's not an APK to watch. */
    suspend fun describe(item: FileItem, file: File): OpenedApk? = withContext(Dispatchers.IO) {
        if (item.extension != "apk" || settings.settings.value.afterInstall == AfterInstall.Keep) return@withContext null
        if (item.location.fsId != LocalFileSystem.ID && item.location.fsId != RootFileSystem.ID) return@withContext null
        val info = runCatching { pm.getPackageArchiveInfo(file.path, 0) }.getOrNull() ?: return@withContext null
        val label = info.applicationInfo?.let { ai ->
            ai.sourceDir = file.path
            ai.publicSourceDir = file.path
            runCatching { ai.loadLabel(pm).toString() }.getOrNull()
        }
        OpenedApk(
            item.location.fsId, item.path, item.size, item.lastModified, info.packageName, info.version(),
            label?.takeIf { it.isNotBlank() } ?: info.packageName,
            updatedBefore = installed(info.packageName)?.lastUpdateTime ?: 0L,
            openedAt = System.currentTimeMillis(),
        )
    }

    /** [apk] is now open in an installer. */
    suspend fun opened(apk: OpenedApk) = lock.withLock {
        save(load().filterNot { it.same(apk) } + apk)
    }

    /** Looks for finished installs. Called while the app is on screen. */
    suspend fun check() = lock.withLock {
        val all = load()
        if (all.isEmpty()) return@withLock
        val now = System.currentTimeMillis()
        val mode = settings.settings.value.afterInstall
        // Nothing lingers: an install abandoned today must not delete a file weeks later.
        var left = if (mode == AfterInstall.Keep) emptyList() else all.filter { now - it.openedAt in 0..MAX_AGE_MS }
        val ready = mutableListOf<LeftoverApk>()
        for (apk in left) {
            val pi = installed(apk.pkg) ?: continue
            if (pi.lastUpdateTime == apk.updatedBefore || pi.version() != apk.versionCode) continue
            val item = try {
                fss.find(apk.fsId)?.stat(apk.path)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            // Gone, or another file by now.
            if (item == null || item.size != apk.size || item.lastModified != apk.modified) { left = left - apk; continue }
            ready += LeftoverApk(apk, item, runCatching { fss[item.location].deletesToTrash(item.path) }.getOrDefault(false))
        }
        when {
            ready.isEmpty() -> _ask.value = null
            mode == AfterInstall.Delete -> {
                // Another operation running: they stay on the list for the next look.
                if (!ops.busy && ops.delete(ready.map { it.item })) left = left - ready.map { it.opened }.toSet()
            }
            // The one being asked about stays, so a second look doesn't swap the dialog's file.
            _ask.value.let { cur -> cur == null || ready.none { it.opened == cur.opened } } -> _ask.value = ready.first()
        }
        if (left != all) save(left)
    }

    /** The user's answer for [apk]: [delete] the file or leave it, and do so from now on if [always]. */
    suspend fun answer(apk: LeftoverApk, delete: Boolean, always: Boolean) {
        if (always) settings.setAfterInstall(if (delete) AfterInstall.Delete else AfterInstall.Keep)
        // Couldn't start (it says why): the question stays.
        if (delete && !ops.delete(listOf(apk.item))) return
        lock.withLock {
            save(load().filterNot { it.same(apk.opened) })
            _ask.value = null
        }
        // Several installed in a row: the next one, once this delete is out of the way.
        if (!always && !delete) check()
    }

    private fun OpenedApk.same(o: OpenedApk) = fsId == o.fsId && path == o.path

    private fun installed(pkg: String): PackageInfo? = try {
        pm.getPackageInfo(pkg, 0)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    @Suppress("DEPRECATION")
    private fun PackageInfo.version() = if (Build.VERSION.SDK_INT >= 28) longVersionCode else versionCode.toLong()

    private suspend fun load(): List<OpenedApk> = withContext(Dispatchers.IO) {
        if (!store.baseFile.exists()) emptyList()
        else runCatching { json.decodeFromString(serializer, store.readFully().decodeToString()) }.getOrDefault(emptyList())
    }

    private suspend fun save(list: List<OpenedApk>) = withContext(Dispatchers.IO) {
        if (list.isEmpty()) { store.delete(); return@withContext }
        try {
            val out = store.startWrite()
            try {
                out.write(json.encodeToString(serializer, list).toByteArray())
                store.finishWrite(out)
            } catch (e: java.io.IOException) {
                store.failWrite(out)
                throw e
            }
        } catch (e: java.io.IOException) {
            Log.w("InstalledApkWatch", "couldn't save", e)
        }
    }

    private companion object {
        const val MAX_AGE_MS = 24 * 60 * 60 * 1000L
    }
}
