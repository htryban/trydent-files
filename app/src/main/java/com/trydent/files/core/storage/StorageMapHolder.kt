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

    fun key(volume: Volume, asRoot: Boolean) = "${volume.id}|${if (asRoot) "root" else "app"}"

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
                if (asRoot) {
                    fsId = RootFileSystem.ID
                    // The real folder, not the FUSE view of it: Android/data and obb are plain folders there.
                    if (volume.primary && root.fs().exists("/data/media/0")) scanPath = "/data/media/0"
                }
                var last = 0L
                val top = scanner.scan(scanPath, asRoot, volume.usedBytes) { p ->
                    val now = System.nanoTime()
                    if (now - last > 80_000_000L) { last = now; _progress.value = p }
                }
                results[key] = ScanResult(top, fsId, scanPath, volume.path, volume, asRoot, System.currentTimeMillis())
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
                refreshLock.withLock { scanner.rescanFolder(node, r.realPath(node), r.asRoot) }
                rev++
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
            }
        }
    }

    private fun relOf(r: ScanResult, loc: FsLocation): List<String>? {
        for (prefix in listOf(r.displayPath, r.scanPath)) {
            val p = prefix.trimEnd('/')
            if (loc.path == p) return emptyList()
            if (loc.path.startsWith("$p/")) return loc.path.substring(p.length + 1).split('/').filter { it.isNotEmpty() }
        }
        return null
    }
}
