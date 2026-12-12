package com.trydent.files.core.apk

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.LruCache
import androidx.core.graphics.drawable.toBitmap
import com.trydent.files.core.storage.StorageWalk
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipFile

/**
 * Finds the APK files on the device and reads what's inside them: package, label, version.
 * [StorageWalk] finds them.
 * Parsed results are cached in memory and on disk by path, size and modified time, so a second
 * scan only reads what changed.
 */
class ApkScanner(private val context: Context, private val scope: CoroutineScope) {
    private val pm: PackageManager = context.packageManager
    private val parseDispatcher = Dispatchers.IO.limitedParallelism(4)
    private val iconDispatcher = Dispatchers.IO.limitedParallelism(2)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val cacheFile = File(context.cacheDir, "apk-scan.json")
    private val extractDir = File(context.cacheDir, "apk-extract")

    private val _state = MutableStateFlow(ApkScanState())
    val state: StateFlow<ApkScanState> = _state.asStateFlow()
    private val _progress = MutableStateFlow(ApkScanProgress())
    val progress: StateFlow<ApkScanProgress> = _progress.asStateFlow()

    private val lock = Any()
    private var running = false
    private var pendingForce: Boolean? = null

    /** Parsed files by "path|size|mtime". */
    private val parsed = HashMap<String, ApkInfo>()
    private var walked: Set<String> = emptySet()
    private var walkedAt = 0L
    private var loaded = false

    private val icons = LruCache<String, Bitmap>(200)
    private val noIcon = HashSet<String>()

    /** Starts the first scan unless one has run or is running. */
    fun ensureScanned() {
        if (!_state.value.scanned && !_progress.value.running) refresh()
    }

    /**
     * Scans again (a scan in progress is followed by another). [force] also walks storage again;
     * otherwise the last walk's finds are reused for half an hour.
     */
    fun refresh(force: Boolean = false) {
        synchronized(lock) {
            if (running) { pendingForce = (pendingForce ?: false) || force; return }
            running = true
        }
        _progress.value = ApkScanProgress(running = true)
        scope.launch {
            var f = force
            while (true) {
                try { scan(f) } catch (e: Exception) { /* keep what we had */ }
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

    /** The version of [pkg] installed on this device, if any. */
    fun installed(pkg: String): InstalledApp? = try {
        @Suppress("DEPRECATION")
        val pi = pm.getPackageInfo(pkg, 0)
        InstalledApp(pi.versionName, if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong())
    } catch (_: PackageManager.NameNotFoundException) {
        null
    } catch (_: Exception) {
        null
    }

    private suspend fun scan(force: Boolean) {
        withContext(Dispatchers.IO) { loadCache() }
        _progress.value = ApkScanProgress(running = true)
        val files = withContext(Dispatchers.IO) { listFiles(force) }
        _progress.value = ApkScanProgress(found = files.size, running = true)

        val done = AtomicInteger()
        val infos = coroutineScope {
            files.map { f ->
                async(parseDispatcher) {
                    val key = "${f.path}|${f.length()}|${f.lastModified()}"
                    val hit = synchronized(parsed) { parsed[key] }
                    val info = hit ?: parse(f).also { synchronized(parsed) { parsed[key] = it } }
                    _progress.value = _progress.value.copy(parsed = done.incrementAndGet())
                    info
                }
            }.awaitAll()
        }
        val result = withContext(Dispatchers.IO) { analyse(infos) }
        _state.value = result
        withContext(Dispatchers.IO) { saveCache(infos) }
    }

    private fun analyse(infos: List<ApkInfo>): ApkScanState {
        val (known, unknown) = infos.partition { !it.isUnknown }
        val byVersion = compareByDescending<ApkInfo> { it.versionCode }
            .thenByDescending { it.lastModified }
            .thenBy { it.name.lowercase() }
        val packages = known.groupBy { it.packageName!! }.map { (pkg, list) ->
            val sorted = list.sortedWith(byVersion)
            val label = sorted.firstNotNullOfOrNull { it.label?.takeIf { l -> l.isNotBlank() } }
                ?: runCatching { pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString() }.getOrNull()
                ?: pkg
            ApkPackage(pkg, label, sorted, installed(pkg))
        }.sortedWith(compareByDescending<ApkPackage> { it.reclaimableBytes }.thenBy { it.label.lowercase() })
        return ApkScanState(
            apks = infos.sortedWith(byVersion),
            packages = packages,
            unknown = unknown.sortedByDescending { it.lastModified },
            scanned = true,
        )
    }

    // ---- finding files ----

    private fun isApkName(name: String): Boolean {
        val n = name.lowercase()
        return n.endsWith(".apk") || n.endsWith(".apks") || n.endsWith(".xapk") || n.endsWith(".apkm")
    }

    private fun listFiles(force: Boolean): List<File> {
        val paths = LinkedHashSet<String>()
        paths += StorageWalk.mediaStorePaths(context, listOf(".apk", ".apks", ".xapk", ".apkm"), listOf("application/vnd.android.package-archive"))
        val now = System.currentTimeMillis()
        if (force || now - walkedAt > WALK_TTL) {
            walked = StorageWalk.walk(context, ::isApkName)
            walkedAt = now
        }
        paths += walked
        return paths.map(::File).filter { it.isFile && isApkName(it.name) && !StorageWalk.isTrashed(it.name) }
    }

    // ---- reading files ----

    private fun parse(file: File): ApkInfo {
        val base = ApkInfo(
            location = FsLocation(LocalFileSystem.ID, file.path),
            name = file.name,
            size = file.length(),
            lastModified = file.lastModified(),
            isBundle = !file.name.endsWith(".apk", ignoreCase = true),
        )
        return try {
            if (base.isBundle) parseBundle(base, file) else parseApk(base, file.path)
        } catch (e: Throwable) {
            base.copy(parseError = e.message ?: e.javaClass.simpleName)
        }
    }

    @Suppress("DEPRECATION")
    private fun archiveInfo(path: String) = pm.getPackageArchiveInfo(path, 0)?.also {
        it.applicationInfo?.let { ai -> ai.sourceDir = path; ai.publicSourceDir = path }
    }

    private fun parseApk(base: ApkInfo, path: String): ApkInfo {
        val pi = archiveInfo(path) ?: throw IOException("Not a readable APK")
        val ai = pi.applicationInfo
        val label = ai?.let { runCatching { it.loadLabel(pm).toString() }.getOrNull() }?.takeIf { it.isNotBlank() }
        return base.copy(
            packageName = pi.packageName,
            label = label ?: pi.packageName,
            versionName = pi.versionName,
            versionCode = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong(),
            minSdk = ai?.minSdkVersion ?: 0,
            targetSdk = ai?.targetSdkVersion ?: 0,
        )
    }

    private fun parseBundle(base: ApkInfo, file: File): ApkInfo = ZipFile(file).use { zip ->
        fun text(name: String) = zip.getEntry(name)?.let { e -> zip.getInputStream(e).bufferedReader().use { it.readText() } }
        val meta: JsonObject? = runCatching {
            val raw = when (base.extension) {
                "xapk" -> text("manifest.json")
                "apkm" -> text("info.json")
                else -> text("meta.sai_v2.json") ?: text("meta.sai_v1.json")
            }
            raw?.let { json.parseToJsonElement(it).jsonObject }
        }.getOrNull()
        fun str(vararg keys: String) =
            keys.firstNotNullOfOrNull { k -> meta?.get(k)?.runCatching { jsonPrimitive.contentOrNull }?.getOrNull()?.takeIf { it.isNotBlank() } }

        val pkg = str("package_name", "pname", "package")
        val code = str("version_code", "versioncode")?.toLongOrNull()
        if (pkg != null && code != null) {
            return@use base.copy(
                packageName = pkg,
                label = str("name", "app_name", "label")?.let(::unescape) ?: pkg,
                versionName = str("version_name", "versionname", "release_version"),
                versionCode = code,
                minSdk = str("min_sdk_version", "min_api")?.toIntOrNull() ?: 0,
                targetSdk = str("target_sdk_version", "target_api")?.toIntOrNull() ?: 0,
            )
        }
        // No usable metadata: read the base APK inside.
        val tmp = extractBase(zip, pkg) ?: throw IOException("No APK inside this bundle")
        try { parseApk(base, tmp.path) } finally { tmp.delete() }
    }

    /** Copies the main APK of a bundle to the cache: base.apk, else `<package>.apk`, else the biggest one. */
    private fun extractBase(zip: ZipFile, pkg: String?): File? {
        val apks = zip.entries().asSequence().filter { !it.isDirectory && it.name.endsWith(".apk", true) }.toList()
        val entry = apks.firstOrNull { it.name.substringAfterLast('/').equals("base.apk", true) }
            ?: pkg?.let { p -> apks.firstOrNull { it.name.substringAfterLast('/').equals("$p.apk", true) } }
            ?: apks.maxByOrNull { it.size } ?: return null
        extractDir.mkdirs()
        val out = File.createTempFile("base", ".apk", extractDir)
        zip.getInputStream(entry).use { i -> out.outputStream().use { o -> i.copyTo(o) } }
        return out
    }

    private fun unescape(s: String) = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&#x27;", "'")

    // ---- icons ----

    fun cachedIcon(info: ApkInfo, px: Int): Bitmap? = synchronized(icons) { icons.get(iconKey(info, px)) }

    private fun iconKey(info: ApkInfo, px: Int) = "${info.path}|${info.size}|${info.lastModified}|$px"

    /** The app icon of [info], at [px] pixels; null if it has none that can be read. */
    suspend fun icon(info: ApkInfo, px: Int): Bitmap? = withContext(iconDispatcher) {
        val key = iconKey(info, px)
        synchronized(icons) { icons.get(key) }?.let { return@withContext it }
        if (synchronized(noIcon) { key in noIcon }) return@withContext null
        val bmp = runCatching { loadIcon(info, px) }.getOrNull()
        if (bmp != null) synchronized(icons) { icons.put(key, bmp) } else synchronized(noIcon) { noIcon += key }
        bmp
    }

    private fun loadIcon(info: ApkInfo, px: Int): Bitmap? {
        if (!info.isBundle) return apkIcon(info.path, px)
        ZipFile(info.path).use { zip ->
            val png = zip.getEntry("icon.png")
            if (png != null) {
                val raw = zip.getInputStream(png).use { BitmapFactory.decodeStream(it) }
                if (raw != null) return if (raw.width > px) Bitmap.createScaledBitmap(raw, px, px, true) else raw
            }
            val tmp = extractBase(zip, info.packageName) ?: return null
            try { return apkIcon(tmp.path, px) } finally { tmp.delete() }
        }
    }

    private fun apkIcon(path: String, px: Int): Bitmap? {
        val ai = archiveInfo(path)?.applicationInfo ?: return null
        return ai.loadIcon(pm).toBitmap(px, px)
    }

    // ---- disk cache ----

    @Serializable
    private class Persisted(val walkedAt: Long = 0, val walked: List<String> = emptyList(), val apks: List<ApkInfo> = emptyList())

    private fun loadCache() {
        if (loaded) return
        loaded = true
        extractDir.deleteRecursively()
        runCatching {
            val p = json.decodeFromString(Persisted.serializer(), cacheFile.readText())
            synchronized(parsed) { p.apks.forEach { parsed["${it.path}|${it.size}|${it.lastModified}"] = it } }
            walked = p.walked.toSet()
            walkedAt = p.walkedAt
        }
    }

    private fun saveCache(current: List<ApkInfo>) {
        runCatching {
            val live = current.map { "${it.path}|${it.size}|${it.lastModified}" }.toSet()
            synchronized(parsed) { parsed.keys.retainAll(live) }
            val tmp = File(cacheFile.path + ".tmp")
            tmp.writeText(json.encodeToString(Persisted.serializer(), Persisted(walkedAt, walked.toList(), current)))
            tmp.renameTo(cacheFile)
        }
    }

    private companion object {
        const val WALK_TTL = 30 * 60 * 1000L
    }
}
