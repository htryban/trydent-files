package com.trydent.files.core.storage

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.trydent.files.core.root.RootManager
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import com.trydent.files.core.vfs.RootFileSystem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The storage map's scans, kept for the whole process: leaving the screen doesn't stop a scan,
 * and coming back shows the last result at once. Deletes and other changes made through the app
 * update the tree without a rescan.
 */
class StorageMapHolder(
    private val storage: StorageRepository,
    private val root: RootManager,
    changes: Flow<FsLocation>,
    private val scope: CoroutineScope,
    /** An app's name from its package, or null. */
    private val appLabel: (String) -> String? = { null },
) {
    private val scanner = StorageScanner(root)

    private val _volumes = MutableStateFlow<List<Volume>>(emptyList())
    val volumes: StateFlow<List<Volume>> = _volumes.asStateFlow()

    /** The volume to show (null = the primary one) and whether to scan it as root. */
    var volumeId by mutableStateOf<String?>(null)
    var asRoot by mutableStateOf(false)

    /** Finished scans by [key]; the latest of each volume and mode. */
    val results = mutableStateMapOf<String, ScanResult>()
    /** The folder each map is showing. */
    val focus = mutableStateMapOf<String, SNode>()
    /** Bumped when a tree changed in place (a delete, a refresh). */
    var rev by mutableIntStateOf(0)
        private set
    /** The key being scanned now, if any. */
    var scanning by mutableStateOf<String?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private val _progress = MutableStateFlow<ScanProgress?>(null)
    val progress: StateFlow<ScanProgress?> = _progress.asStateFlow()

    private var job: Job? = null
    private val refreshLock = Mutex()

    init {
        scope.launch { changes.collect { onChanged(it) } }
    }

    suspend fun refreshVolumes() { _volumes.value = storage.volumes() }

    fun key(volume: Volume, asRoot: Boolean) = "${volume.id}|${if (asRoot || volume.id == SYSTEM_ID) "root" else "app"}"

    /** Everything on the phone's own storage as root sees it: apps, app data, Android's files and yours. */
    fun systemVolume(): Volume? {
        val p = _volumes.value.firstOrNull { it.primary } ?: return null
        return p.copy(id = SYSTEM_ID, label = "System & apps", path = SYSTEM_PATH, primary = false, removable = false)
    }

    fun selectedVolume(): Volume? = _volumes.value.firstOrNull { it.id == volumeId } ?: _volumes.value.firstOrNull { it.primary } ?: _volumes.value.firstOrNull()

    fun start(volume: Volume, asRoot: Boolean) {
        job?.cancel()
        val key = key(volume, asRoot)
        scanning = key
        error = null
        _progress.value = null
        job = scope.launch {
            try {
                var scanPath = volume.path
                var fsId = LocalFileSystem.ID
                var skip = emptySet<String>()
                val system = volume.id == SYSTEM_ID
                if (system) {
                    fsId = RootFileSystem.ID
                    skip = systemSkips()
                } else if (asRoot) {
                    fsId = RootFileSystem.ID
                    // The real folder, not the FUSE view of it: Android/data and obb are plain folders there.
                    if (volume.primary && root.fs().exists("/data/media/0")) scanPath = "/data/media/0"
                }
                var last = 0L
                val top = scanner.scan(scanPath, asRoot || system, volume.usedBytes, skip) { p ->
                    val now = System.nanoTime()
                    if (now - last > 80_000_000L) { last = now; _progress.value = p }
                }
                if (system) {
                    val users = runCatching { SystemLabels.parseUsers(root.exec("pm list users")) }.getOrDefault(emptyMap())
                    SystemLabels.apply(top, appLabel, users)
                }
                results[key] = ScanResult(top, fsId, scanPath, volume.path, volume, asRoot || system, System.currentTimeMillis(), skip)
                focus[key] = top
                rev++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                error = e.message ?: "The scan failed"
            } finally {
                if (scanning == key) { scanning = null; _progress.value = null }
            }
        }
    }

    fun cancel() { job?.cancel() }

    private suspend fun onChanged(loc: FsLocation) {
        if (loc.fsId != LocalFileSystem.ID && loc.fsId != RootFileSystem.ID) return
        for (r in results.values.toList()) {
            val rel = relOf(r, loc) ?: continue
            // Down to the deepest folder the scan knows; a new folder is found by listing its parent.
            var node = r.root
            for (seg in rel) node = node.children.firstOrNull { it.isFolder && it.name == seg } ?: break
            try {
                refreshLock.withLock { scanner.rescanFolder(node, r.realPath(node), r.asRoot, r.skip) }
                rev++
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * Mount points inside /data as the root process sees them (init's view, which it shares): each
     * shows other storage (the chroot's /proc and /sdcard) or the same storage again (/data/user/0,
     * streamed-in apps). Not the app's own view: it lays empty tmpfs over /data/data and /data/user.
     */
    private suspend fun systemSkips(): Set<String> =
        SystemLabels.mountsUnder(SYSTEM_PATH, root.exec("cat /proc/1/mounts"))

    private fun relOf(r: ScanResult, loc: FsLocation): List<String>? {
        for (prefix in listOf(r.displayPath, r.scanPath)) {
            val p = prefix.trimEnd('/')
            if (loc.path == p) return emptyList()
            if (loc.path.startsWith("$p/")) return loc.path.substring(p.length + 1).split('/').filter { it.isNotEmpty() }
        }
        return null
    }

    companion object {
        const val SYSTEM_ID = "system"
        const val SYSTEM_PATH = "/data"
    }
}
