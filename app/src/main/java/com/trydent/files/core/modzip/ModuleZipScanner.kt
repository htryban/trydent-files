package com.trydent.files.core.modzip

import android.content.Context
import com.trydent.files.core.root.ModuleFeature
import com.trydent.files.core.root.ModulesRepository
import com.trydent.files.core.root.ModulesState
import com.trydent.files.core.storage.StorageWalk
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Finds root module zips on the device (Magisk, KernelSU, APatch) and groups them by module id,
 * newest version first, alongside what's installed when root is granted. Zips are read once:
 * results are cached in memory and on disk by path, size and modified time.
 */
class ModuleZipScanner(
    private val context: Context,
    private val scope: CoroutineScope,
    private val modules: ModulesRepository,
) {
    private val readDispatcher = Dispatchers.IO.limitedParallelism(4)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val cacheFile = File(context.cacheDir, "module-zip-scan.json")

    private class Scan(val zips: List<ModuleZip> = emptyList(), val scanned: Boolean = false)

    private val scan = MutableStateFlow(Scan())
    private val _progress = MutableStateFlow(ModuleZipProgress())
    val progress: StateFlow<ModuleZipProgress> = _progress.asStateFlow()

    /** The latest scan, compared with the installed modules. */
    val state: StateFlow<ModuleZipState> = combine(scan, modules.state, ::analyse)
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.Eagerly, ModuleZipState())

    private val lock = Any()
    private var running = false
    private var pendingForce: Boolean? = null

    /** Read zips by "path|size|mtime", modules or not. */
    private val read = HashMap<String, ModuleZip>()
    private var walked: Set<String> = emptySet()
    private var walkedAt = 0L
    private var loaded = false

    /** Starts the first scan unless one has run or is running. */
    fun ensureScanned() {
        if (!scan.value.scanned && !_progress.value.running) refresh()
    }

    /** Scans again; [force] also walks storage again (otherwise the last walk is reused for half an hour). */
    fun refresh(force: Boolean = false) {
        synchronized(lock) {
            if (running) { pendingForce = (pendingForce ?: false) || force; return }
            running = true
        }
        _progress.value = ModuleZipProgress(running = true)
        scope.launch {
            var f = force
            while (true) {
                try { scan(f) } catch (_: Exception) { /* keep what we had */ }
                f = synchronized(lock) {
                    val p = pendingForce
                    pendingForce = null
                    if (p == null) running = false
                    p
                } ?: break
            }
            _progress.value = _progress.value.copy(running = false)
        }
    }

    /** Whether [item] is a root module zip: from the last scan if it saw the file, else by reading it. */
    suspend fun isModuleZip(item: FileItem): Boolean {
        if (item.isDirectory || item.location.fsId != LocalFileSystem.ID || !isZipName(item.name)) return false
        state.value.zipAt(item.location.path)?.let { return it.isModule }
        return withContext(Dispatchers.IO) { runCatching { ModuleProp.read(File(item.location.path)) != null }.getOrDefault(false) }
    }

    private suspend fun scan(force: Boolean) {
        withContext(Dispatchers.IO) { loadCache() }
        val files = withContext(Dispatchers.IO) { listFiles(force) }
        _progress.value = ModuleZipProgress(found = files.size, running = true)
        val done = AtomicInteger()
        val all = coroutineScope {
            files.map { f ->
                async(readDispatcher) {
                    val key = "${f.path}|${f.length()}|${f.lastModified()}"
                    val hit = synchronized(read) { read[key] }
                    val zip = hit ?: readZip(f).also { synchronized(read) { read[key] = it } }
                    _progress.value = _progress.value.copy(read = done.incrementAndGet())
                    zip
                }
            }.awaitAll()
        }
        scan.value = Scan(all.filter { it.isModule }, scanned = true)
        withContext(Dispatchers.IO) { saveCache(all) }
    }

    private fun analyse(s: Scan, m: ModulesState): ModuleZipState {
        val known = m.loaded
        val installed = m.modules.associateBy { it.id }
        val (ok, unknown) = s.zips.partition { !it.isUnknown }
        val order = compareByDescending<ModuleZip> { it.versionCode }
            .thenByDescending { it.lastModified }
            .thenBy { it.name.lowercase() }
        val groups = ok.groupBy { it.id!! }.map { (id, list) ->
            val sorted = list.sortedWith(order)
            val inst = installed[id]
            ModuleZipGroup(
                id = id,
                name = sorted.firstNotNullOfOrNull { it.moduleName } ?: inst?.name ?: id,
                files = sorted,
                installed = inst?.let {
                    InstalledModule(it.version, it.versionCode?.toLongOrNull() ?: 0, it.enabled, it.updatePending, it.removePending)
                },
                installedKnown = known,
            )
        }.sortedWith(compareByDescending<ModuleZipGroup> { it.reclaimableBytes }.thenBy { it.name.lowercase() })
        return ModuleZipState(
            zips = s.zips.sortedWith(order),
            groups = groups,
            unknown = unknown.sortedByDescending { it.lastModified },
            scanned = s.scanned,
            installedKnown = known,
        )
    }

    // ---- finding and reading zips ----

    private fun isZipName(name: String) = name.endsWith(".zip", ignoreCase = true)

    private fun listFiles(force: Boolean): List<File> {
        val paths = LinkedHashSet<String>()
        paths += StorageWalk.mediaStorePaths(context, listOf(".zip"), listOf("application/zip"))
        val now = System.currentTimeMillis()
        if (force || now - walkedAt > WALK_TTL) {
            walked = StorageWalk.walk(context, ::isZipName)
            walkedAt = now
        }
        paths += walked
        return paths.map(::File).filter { it.isFile && isZipName(it.name) && !StorageWalk.isTrashed(it.name) }
    }

    private fun readZip(file: File): ModuleZip {
        val base = ModuleZip(
            location = FsLocation(LocalFileSystem.ID, file.path),
            name = file.name,
            size = file.length(),
            lastModified = file.lastModified(),
        )
        val contents = try { ModuleProp.read(file) } catch (e: Exception) { null } ?: return base
        val p = contents.props
        val id = p?.get("id")?.takeIf { it.isNotBlank() }
        return base.copy(
            isModule = true,
            id = id,
            moduleName = p?.get("name")?.takeIf { it.isNotBlank() },
            version = p?.get("version")?.takeIf { it.isNotBlank() },
            versionCode = p?.get("versionCode")?.trim()?.toLongOrNull() ?: 0,
            author = p?.get("author")?.takeIf { it.isNotBlank() },
            description = p?.get("description")?.takeIf { it.isNotBlank() },
            features = contents.features + listOfNotNull(
                ModuleFeature.Metamodule.takeIf { p?.get("metamodule").let { v -> v == "1" || v.equals("true", true) } },
            ),
            parseError = contents.error ?: if (p != null && id == null) "module.prop has no id" else null,
        )
    }

    // ---- disk cache ----

    @Serializable
    private class Persisted(
        val version: Int = 0,
        val walkedAt: Long = 0,
        val walked: List<String> = emptyList(),
        val zips: List<ModuleZip> = emptyList(),
    )

    private fun loadCache() {
        if (loaded) return
        loaded = true
        runCatching {
            val p = json.decodeFromString(Persisted.serializer(), cacheFile.readText())
            // Zips read by an older version of the reader are read again.
            if (p.version != CACHE_VERSION) return@runCatching
            synchronized(read) { p.zips.forEach { read["${it.path}|${it.size}|${it.lastModified}"] = it } }
            walked = p.walked.toSet()
            walkedAt = p.walkedAt
        }
    }

    private fun saveCache(current: List<ModuleZip>) {
        runCatching {
            val live = current.map { "${it.path}|${it.size}|${it.lastModified}" }.toSet()
            synchronized(read) { read.keys.retainAll(live) }
            val tmp = File(cacheFile.path + ".tmp")
            tmp.writeText(json.encodeToString(Persisted.serializer(), Persisted(CACHE_VERSION, walkedAt, walked.toList(), current)))
            tmp.renameTo(cacheFile)
        }
    }

    private companion object {
        const val WALK_TTL = 30 * 60 * 1000L
        const val CACHE_VERSION = 2
    }
}
