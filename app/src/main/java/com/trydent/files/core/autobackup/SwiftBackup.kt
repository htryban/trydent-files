package com.trydent.files.core.autobackup

import android.content.Context
import com.trydent.files.core.root.RootManager
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Swift Backup can't be started by other apps, so the user schedules it there and a plan copies its
 * local backups folder afterwards. This finds the app and the folder, and tells when it is still writing.
 */
class SwiftBackup(private val context: Context, private val root: RootManager) {
    private var cachedInfo: Pair<Long, SwiftBackupInfo?>? = null

    fun installed(): Boolean = try {
        context.packageManager.getPackageInfo(PACKAGE, 0); true
    } catch (e: Exception) { false }

    /** Null when Swift Backup isn't installed. The newest-change walk is bounded and cached for a minute. */
    suspend fun info(force: Boolean = false): SwiftBackupInfo? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        cachedInfo?.let { (at, v) -> if (!force && now - at < 60_000) return@withContext v }
        val v = if (!installed()) null else {
            val dir = File(FOLDER)
            if (dir.isDirectory) SwiftBackupInfo(FsLocation(LocalFileSystem.ID, FOLDER), newestChange(dir).takeIf { it > 0 })
            else SwiftBackupInfo(null, null)
        }
        cachedInfo = now to v
        v
    }

    /** Swift Backup is writing: its foreground service runs (root), or something in the folder changed in the last 3 minutes. */
    suspend fun isBusy(): Boolean {
        if (root.isGranted) {
            val out = try { root.exec("dumpsys activity services $PACKAGE") } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
            if (out.any { it.contains("isForeground=true") }) return true
        }
        val newest = withContext(Dispatchers.IO) { newestChange(File(FOLDER)) }
        return newest > System.currentTimeMillis() - 3 * 60_000L
    }

    /** The newest modified time of anything under [dir], looking at no more than [LIMIT] entries. */
    private fun newestChange(dir: File): Long {
        var newest = 0L
        var seen = 0
        val stack = ArrayDeque<File>()
        stack.addLast(dir)
        while (stack.isNotEmpty() && seen < LIMIT) {
            val d = stack.removeLast()
            newest = maxOf(newest, d.lastModified())
            val kids = d.listFiles() ?: continue
            for (k in kids) {
                seen++
                newest = maxOf(newest, k.lastModified())
                if (k.isDirectory) stack.addLast(k)
            }
        }
        return newest
    }

    companion object {
        const val PACKAGE = "org.swiftapps.swiftbackup"
        const val FOLDER = "/storage/emulated/0/SwiftBackup"
        private const val LIMIT = 30_000
    }
}
