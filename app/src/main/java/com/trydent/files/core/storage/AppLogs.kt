package com.trydent.files.core.storage

import android.content.Context
import com.trydent.files.core.root.RootManager
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.RootFileSystem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One app's log files found in its private storage. */
class AppLogApp(
    val pkg: String,
    /** The app's name; the package name when it isn't installed any more. */
    val label: String,
    val installed: Boolean,
    val files: List<FileItem>,
    /** Where each file is, relative to the app's data folder (by path), for the row's detail. */
    val where: Map<String, String>,
) {
    val size: Long = files.sumOf { it.size }
    val newest: Long = files.maxOfOrNull { it.lastModified } ?: 0L
}

data class AppLogsState(
    val scanned: Boolean = false,
    val scanning: Boolean = false,
    val apps: List<AppLogApp> = emptyList(),
    val error: String? = null,
) {
    val fileCount: Int get() = apps.sumOf { it.files.size }
    val totalSize: Long get() = apps.sumOf { it.size }
}

/**
 * The log files apps keep in their own storage (/data/data, Android/data), which only root can read.
 * One root `find` lists them all; the result is kept for the whole process so going back and forth
 * between the screens doesn't scan again.
 */
object AppLogs {
    private const val MAX_AGE_MS = 2 * 60 * 1000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(AppLogsState())
    val state: StateFlow<AppLogsState> = _state.asStateFlow()
    private var job: Job? = null
    @Volatile private var scannedAt = 0L

    private const val DATA = "/data/data/"
    private const val MEDIA = "/data/media/0/Android/data/"

    /** Cache and database folders of big apps hold no logs worth showing (the lead measured this prune). */
    private val SCAN = """
        cd /data/data && find . $MEDIA -mindepth 1 -maxdepth 7 \
        \( -name app_webview -o -name code_cache -o -name GPUCache -o -name 'Code Cache' -o -name IndexedDB \
        -o -name 'Local Storage' -o -name 'Session Storage' -o -name 'Service Worker' -o -name databases \
        -o -name shared_prefs -o -name lib -o -name no_backup -o -name app_textures -o -name leveldb \
        -o -name image_manager_disk_cache -o -name 'Default' -o -name blob_storage -o -name 'ShaderCache' \) -prune \
        -o -type f \( -name '*.log' -o -name '*.log.[0-9]*' -o -path '*/log/*' -o -path '*/logs/*' \) \
        -printf '%s %T@ %p\n' 2>/dev/null
    """.trimIndent().replace("\\\n", " ").replace('\n', ' ')

    /** Scans unless a scan is running, or (without [force]) the last one is under two minutes old. */
    fun refresh(context: Context, root: RootManager, force: Boolean = false) {
        if (!root.isGranted) return
        if (job?.isActive == true) return
        if (!force && _state.value.scanned && System.currentTimeMillis() - scannedAt < MAX_AGE_MS) return
        val app = context.applicationContext
        _state.update { it.copy(scanning = true, error = null) }
        job = scope.launch {
            val result = runCatching { parse(app, root.execIsolated(SCAN)) }
            if (result.isSuccess) scannedAt = System.currentTimeMillis()
            _state.update {
                AppLogsState(
                    scanned = true, scanning = false,
                    apps = result.getOrNull() ?: it.apps,
                    error = result.exceptionOrNull()?.message,
                )
            }
        }
    }

    private suspend fun parse(context: Context, lines: List<String>): List<AppLogApp> = withContext(Dispatchers.Default) {
        val pm = context.packageManager
        val journal = Regex("""^\d{6}\.log$""")
        val byPkg = HashMap<String, MutableList<FileItem>>()
        val where = HashMap<String, MutableMap<String, String>>()
        for (line in lines) {
            val parts = line.split(' ', limit = 3)
            if (parts.size < 3) continue
            val size = parts[0].toLongOrNull() ?: continue
            val mtime = ((parts[1].toDoubleOrNull() ?: continue) * 1000).toLong()
            val raw = parts[2]
            val path = if (raw.startsWith("./")) DATA + raw.removePrefix("./") else raw
            val name = path.substringAfterLast('/')
            // LevelDB and IndexedDB journals are not logs.
            if (journal.matches(name) || name.endsWith(".lck")) continue
            val media = path.startsWith(MEDIA)
            val rest = path.removePrefix(if (media) MEDIA else DATA)
            val pkg = rest.substringBefore('/')
            if (pkg.isEmpty() || !rest.contains('/')) continue
            val folder = rest.substringAfter('/').substringBeforeLast('/', "")
            val place = if (media) (if (folder.isEmpty()) "Android/data" else "Android/data · $folder") else folder
            byPkg.getOrPut(pkg) { ArrayList() } += FileItem(FsLocation(RootFileSystem.ID, path), false, size, mtime)
            where.getOrPut(pkg) { HashMap() }[path] = place
        }
        byPkg.map { (pkg, files) ->
            val info = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull()
            val label = info?.let { runCatching { it.loadLabel(pm).toString() }.getOrNull() }?.takeIf { it.isNotBlank() }
            AppLogApp(pkg, label ?: pkg, info != null, files, where.getValue(pkg))
        }.sortedByDescending { it.newest }
    }
}
