package com.trydent.files.core.livelog

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Environment
import androidx.core.content.ContextCompat
import com.topjohnwu.superuser.CallbackList
import com.topjohnwu.superuser.Shell
import com.trydent.files.core.root.RootManager
import com.trydent.files.core.settings.SettingsRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Locale

enum class LogPhase { Idle, Starting, Running }

data class LiveLogState(
    val phase: LogPhase = LogPhase.Idle,
    /** Lines collected since Start. */
    val lines: Long = 0,
    val scopeLabel: String = "",
    val startedAt: Long = 0,
    /** Something worth telling the user: why it couldn't start, or what logcat said instead of lines. */
    val note: String? = null,
)

/** What Start collects. [pkgs] empty = everything. */
data class LiveLogConfig(val pkgs: Set<String>, val buffers: Set<String>, val backlog: Boolean) {
    val myApps: Boolean get() = pkgs.isNotEmpty()
}

/** The newest lines, as one immutable list the UI can diff; [seq] changes with every batch. */
class LogSnapshot(val seq: Long, val lines: List<LogEntry>)

/**
 * Collects logcat as root while the user has it started, stores it, and keeps the newest lines for the live view.
 * Nothing runs until [start]; [stop] (or the service's notification) ends it. See [LiveLogService].
 */
class LiveLogRepository(
    private val context: Context,
    private val root: RootManager,
    private val settings: SettingsRepository,
    private val scope: CoroutineScope,
) {
    val store by lazy { LiveLogStore(context) }
    val apps = LogApps(context)

    private val _state = MutableStateFlow(LiveLogState())
    val state: StateFlow<LiveLogState> = _state

    private val _recent = MutableStateFlow(LogSnapshot(0, emptyList()))
    val recent: StateFlow<LogSnapshot> = _recent

    private val _stats = MutableStateFlow(StoreStats(0, 0, 0, 0))
    val stats: StateFlow<StoreStats> = _stats

    private val _saved = MutableStateFlow<List<SavedLog>>(emptyList())
    val saved: StateFlow<List<SavedLog>> = _saved

    private var job: Job? = null
    private val ring = ArrayDeque<LogEntry>()
    /** Where the last session ended, so a restart with the same scope doesn't store the backlog twice. */
    private var lastEnd = 0L
    private var lastSignature = ""

    fun start(config: LiveLogConfig) {
        if (_state.value.phase != LogPhase.Idle) return
        _state.value = LiveLogState(LogPhase.Starting, scopeLabel = if (config.myApps) "My apps (${config.pkgs.size})" else "Everything")
        ContextCompat.startForegroundService(context, Intent(context, LiveLogService::class.java).setAction(LiveLogService.ACTION_START))
        job = scope.launch(Dispatchers.IO) { collect(config) }
    }

    fun stop() { job?.cancel() }

    // ---- The collector ----

    private suspend fun collect(config: LiveLogConfig) {
        val began = System.currentTimeMillis()
        val scopeLabel = _state.value.scopeLabel
        val buffers = config.buffers.ifEmpty { setOf("main", "system", "crash") }
        val bufArg = buffers.sorted().joinToString(",")
        var shell: Shell? = null
        var pid = 0
        val pending = ArrayList<LogEntry>()
        val lines = Channel<String>(200_000, BufferOverflow.DROP_OLDEST)
        var total = 0L
        var note: String? = null
        try {
            if (!root.isGranted) root.request()
            if (!root.isGranted) { note = "Root access is needed to read the system log"; return }

            // Room for a few minutes of everything (the phone drops back to 64 KiB at every reboot).
            runCatching { root.exec("logcat -b $bufArg -G 16M") }

            val signature = "$bufArg|${config.pkgs.sorted()}"
            val from = if (config.backlog) {
                val back = began - BACKLOG_MS
                if (signature == lastSignature && lastEnd > back) lastEnd + 1 else back
            } else began
            val uidArg = if (config.pkgs.isEmpty()) "" else {
                val uids = config.pkgs.mapNotNull { apps.uidOf(it) }.distinct()
                if (uids.isEmpty()) { note = "None of the chosen apps are installed"; return }
                " --uid=" + uids.joinToString(",")
            }
            // Run in the background so the shell can say logcat's pid first (to kill it on Stop).
            val cmd = "logcat -v threadtime -v uid -v year -b $bufArg -T '${stamp(from)}'$uidArg 2>&1 & echo \$!; wait \$!"

            shell = Shell.Builder.create().build()
            val out = object : CallbackList<String>(Runnable::run, Discard) {
                override fun onAddElement(e: String) { lines.trySend(e) }
            }
            val exited = CompletableDeferred<Unit>()
            shell.newJob().add(cmd).to(out).submit(Dispatchers.IO.asExecutor()) { exited.complete(Unit) }
            _state.value = _state.value.copy(phase = LogPhase.Running, startedAt = began)

            val parser = LogcatParser()
            val reader = scope.launch(Dispatchers.Default) {
                for (line in lines) {
                    if (pid == 0 && line.toIntOrNull() != null) { pid = line.toInt(); continue }
                    val r = parser.parse(line)
                    if (r == null) {
                        if (line.isNotBlank() && !line.startsWith("---------")) note = line.take(200)
                        continue
                    }
                    val e = LogEntry(0, r.time, r.uid, apps.pkgFor(r.uid, r.uidName), r.pid, r.tid, r.level, r.tag, r.msg)
                    synchronized(pending) { pending += e }
                }
            }
            val flusher = scope.launch(Dispatchers.IO) {
                var lastPrune = 0L
                var lastStats = 0L
                while (isActive) {
                    delay(FLUSH_MS)
                    val batch = synchronized(pending) { if (pending.isEmpty()) null else ArrayList(pending).also { pending.clear() } }
                    if (batch != null) {
                        val stored = runCatching { store.insert(batch) }.getOrElse { unsaved(batch) }
                        total += stored.size
                        publish(stored)
                        lastEnd = stored.last().time
                    }
                    val now = System.currentTimeMillis()
                    _state.value = _state.value.copy(lines = total, note = if (total == 0L) note else null)
                    if (now - lastStats > STATS_MS) { lastStats = now; refreshStats() }
                    if (now - lastPrune > PRUNE_MS) { lastPrune = now; prune() }
                }
            }
            try {
                exited.await()
                if (total == 0L && note == null) note = "logcat ended without any lines"
            } finally {
                withContext(NonCancellable) {
                    lastSignature = signature
                    reader.cancel(); flusher.cancel()
                    val rest = synchronized(pending) { ArrayList(pending).also { pending.clear() } }
                    if (rest.isNotEmpty()) {
                        val stored = runCatching { store.insert(rest) }.getOrElse { unsaved(rest) }
                        total += stored.size; publish(stored); lastEnd = stored.last().time
                    }
                }
            }
        } finally {
            withContext(NonCancellable) {
                lines.close()
                if (pid > 0) runCatching { root.exec("kill $pid") }
                runCatching { shell?.close() }
                _state.value = LiveLogState(lines = total, scopeLabel = scopeLabel, note = note.takeIf { total == 0L })
                runCatching { refreshStats() }
            }
        }
    }

    private var fakeId = 0L
    /** The database failed (full disk?): the lines still show live, under ids that can't clash. */
    private fun unsaved(batch: List<LogEntry>) = batch.map { it.copy(id = --fakeId) }

    private fun publish(batch: List<LogEntry>) {
        synchronized(ring) {
            ring.addAll(batch)
            while (ring.size > RING) ring.removeFirst()
            _recent.value = LogSnapshot(_recent.value.seq + 1, ring.toList())
        }
    }

    fun clearRecent() = synchronized(ring) { ring.clear(); _recent.value = LogSnapshot(_recent.value.seq + 1, emptyList()) }

    /** Stored lines, size and span (the status card). */
    fun refreshStats() { _stats.value = store.stats() }

    /** Retention, as set in the screen's settings (also on screen open and when the limits change). */
    fun prune() {
        val s = settings.settings.value
        runCatching { store.prune(s.liveLogMaxMb * 1_048_576L, s.liveLogMaxHours * 3_600_000L) }
        refreshStats()
    }

    fun clearAll() {
        store.clear(); clearRecent(); refreshStats()
    }

    // ---- Saved logs ----

    fun refreshSaved() { _saved.value = store.saved() }

    /** Writes the lines that match [filter] to a .log file under Documents/Trydent Logs and lists it as saved. */
    suspend fun save(name: String, filter: LogFilter): SavedLog = withContext(Dispatchers.IO) {
        val dir = File(Environment.getExternalStorageDirectory(), "Documents/Trydent Logs").apply { mkdirs() }
        val clean = name.trim().replace(Regex("[\\\\/:*?\"<>|\\n\\r]+"), "_").take(60).ifEmpty { "logs" }
        // The default name already carries the date; add one only to a name without any digits.
        val base = if (clean.any { it.isDigit() }) clean else "$clean-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(System.currentTimeMillis())}"
        val file = File(dir, "$base.log").let {
            var f = it; var i = 2
            while (f.exists()) f = File(dir, it.nameWithoutExtension + "-${i++}.log")
            f
        }
        val (from, to) = store.span(filter)
        val n = file.bufferedWriter().use { store.export(filter, it, LogFormat.exporter()) }
        val saved = SavedLog(0, name.trim().ifEmpty { clean }, file.path, System.currentTimeMillis(), from, to, n, file.length())
        store.addSaved(saved)
        refreshSaved()
        saved
    }

    suspend fun deleteSaved(s: SavedLog) = withContext(Dispatchers.IO) {
        runCatching { File(s.path).delete() }
        store.deleteSaved(s.id)
        refreshSaved()
    }

    /** The lines that match [filter] in a file for sharing; null when nothing matches. */
    suspend fun exportTemp(filter: LogFilter): File? = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "shared").apply { mkdirs() }
        val file = File(dir, "logs-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(System.currentTimeMillis())}.log")
        val n = file.bufferedWriter().use { store.export(filter, it, LogFormat.exporter()) }
        if (n == 0) { file.delete(); null } else file
    }

    private object Discard : java.util.AbstractList<String>() {
        override val size get() = 0
        override fun get(index: Int): String = throw IndexOutOfBoundsException()
        override fun add(element: String) = true
        override fun add(index: Int, element: String) {}
    }

    private fun stamp(ms: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(ms)

    companion object {
        const val RING = 10_000
        private const val FLUSH_MS = 250L
        private const val STATS_MS = 3_000L
        private const val PRUNE_MS = 60_000L
        private const val BACKLOG_MS = 10 * 60_000L
    }
}

/** Writes lines the way the saved .log files have them (logcat's threadtime with the year, the package in place of the uid). */
object LogFormat {
    fun exporter(): (LogEntry) -> String {
        val f = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
        return { e -> "${f.format(e.time)} ${e.pkg} ${e.pid} ${e.tid} ${e.levelChar} ${e.tag}: ${e.msg}" }
    }
}

/** Which app a uid belongs to, and how to show it. */
class LogApps(private val context: Context) {
    private companion object {
        /** Android's fixed system uids (android_filesystem_config.h) that logcat prints as numbers. */
        val AID_NAMES = mapOf(
            1001 to "radio", 1002 to "bluetooth", 1003 to "graphics", 1004 to "input", 1005 to "audio", 1006 to "camera",
            1007 to "log", 1010 to "wifi", 1012 to "install", 1013 to "media", 1016 to "vpn", 1017 to "keystore",
            1019 to "drm", 1020 to "mdnsr", 1021 to "gps", 1023 to "media_rw", 1024 to "mtp", 1026 to "drmrpc",
            1027 to "nfc", 1036 to "logd", 1037 to "shared_relro", 1040 to "mediaex", 1041 to "audioserver",
            1042 to "metrics_coll", 1043 to "metricsd", 1044 to "webserv", 1045 to "debuggerd", 1046 to "mediacodec",
            1047 to "cameraserver", 1048 to "firewall", 1049 to "trunks", 1050 to "nvram", 1051 to "dns",
            1052 to "dns_tether", 1053 to "webview_zygote", 1054 to "vehicle_network", 1055 to "media_audio",
            1056 to "media_video", 1057 to "media_image", 1058 to "tombstoned", 1059 to "media_obb", 1060 to "ese",
            1061 to "ota_update", 1062 to "automotive_evs", 1063 to "lowpan", 1064 to "hsm", 1065 to "reserved_disk",
            1066 to "statsd", 1067 to "incidentd", 1068 to "secure_element", 1069 to "lmkd", 1070 to "llkd",
            1071 to "iorapd", 1072 to "gpu_service", 1073 to "network_stack", 1074 to "gsid", 1075 to "fsverity_cert",
            1076 to "credstore", 1077 to "external_storage", 1078 to "ext_data_rw", 1079 to "ext_obb_rw",
            1080 to "context_hub", 1081 to "virtualizationservice", 1082 to "artd", 1083 to "uwb", 1084 to "thread_network",
            1085 to "diced", 1086 to "dmesgd", 1087 to "jc_weaver", 1088 to "jc_strongbox", 1089 to "jc_identitycred",
            1090 to "sdk_sandbox", 1091 to "security_log_writer", 1092 to "prng_seeder", 1093 to "uprobestats",
            1094 to "cros_ec", 1095 to "mmd", 1096 to "update_engine_log",
            2900 to "oem_2900", 2901 to "oem_2901", 2902 to "oem_2902", 2903 to "oem_2903", 2904 to "oem_2904",
            2905 to "oem_2905", 2906 to "oem_2906", 2907 to "oem_2907", 2908 to "oem_2908", 2909 to "oem_2909",
            9997 to "everybody", 9998 to "misc", 9999 to "nobody",
        )
    }

    private val pm: PackageManager = context.packageManager
    private val byUid = java.util.concurrent.ConcurrentHashMap<Int, String>()
    private val labels = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** The package (or system name: system, radio, gps...) logcat's [uid] column stands for. */
    fun pkgFor(uid: Int, name: String?): String {
        if (name != null) return name
        // A clone of an app lives under another user: 1010264 is user 10's app 10264.
        val appId = uid % 100_000
        return byUid.getOrPut(appId) {
            when (appId) {
                0 -> "root"
                1000 -> "system"
                2000 -> "shell"
                in AID_NAMES -> AID_NAMES.getValue(appId)
                else -> runCatching { pm.getPackagesForUid(appId)?.firstOrNull() ?: pm.getNameForUid(appId) }.getOrNull() ?: "uid:$appId"
            }
        }
    }

    fun uidOf(pkg: String): Int? = runCatching { pm.getApplicationInfo(pkg, 0).uid }.getOrNull()

    /** The app's name as the launcher shows it; a system user's name as is. */
    fun label(pkg: String): String = labels.getOrPut(pkg) {
        if (!pkg.contains('.')) return@getOrPut pkg.replaceFirstChar { it.uppercase() }
        runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrNull() ?: pkg.substringAfterLast('.')
    }

    /** Installed apps for the picker, user apps first then by name. */
    fun installed(): List<Pair<String, String>> =
        pm.getInstalledApplications(0).map { it.packageName to label(it.packageName) }
            .sortedWith(compareBy({ it.second.lowercase() }))
}
