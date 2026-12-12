package com.trydent.files.core.autobackup

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileReader
import java.io.FileWriter

/** What survives a process death for a plan that is held back: the job, the deadline, why it waits. */
@Serializable
data class PlanState(
    val jobId: Int = 0,
    /** The due time the pending job is for. */
    val due: Long = 0,
    /** Give up waiting for conditions at this time (0 = none yet). */
    val deadline: Long = 0,
    /** Shown as "Waiting for ..." until the next job runs. */
    val waitingReason: String? = null,
    /** When we first saw Swift Backup busy for this due time (0 = not waiting for it). */
    val swiftSince: Long = 0,
    /** When the pending job may start at the earliest (its due time, or a retry's time). */
    val runAt: Long = 0,
    /** startedAt of the history entry counting failed tries for this due time (0 = none). */
    val triesEntry: Long = 0,
    /** A coming due time the user chose to skip (0 = none): the job goes to the one after it. */
    val skipDue: Long = 0,
    /** Times in a row Android stopped a run inside the job ([BackupManager.jobStopped]); it gives up at a few. */
    val inlineStops: Int = 0,
)

/**
 * Where a plan's folders went in its last run (source key -> folder inside the destination, "" for
 * straight into it), so later runs keep them there ([BackupPaths.planLayout]). Only for [dest].
 */
@Serializable
data class FolderLayout(val dest: String = "", val dirs: Map<String, String> = emptyMap())

/**
 * Everything the backups keep on disk, under filesDir/autobackup. The service and the job may run in a
 * process the screens never started, so nothing here relies on being loaded earlier.
 */
class BackupStore(context: Context) {
    private val root = File(context.filesDir, "autobackup")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val plansSer = ListSerializer(BackupPlan.serializer())
    private val runsSer = ListSerializer(BackupRun.serializer())
    private val lock = Any()

    private fun planDir(id: String) = File(root, id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.ifEmpty { "_" })

    fun loadPlans(): List<BackupPlan> = synchronized(lock) {
        val f = File(root, "plans.json")
        runCatching { json.decodeFromString(plansSer, f.readText()) }.getOrDefault(emptyList())
    }

    fun savePlans(plans: List<BackupPlan>) = synchronized(lock) {
        writeAtomic(File(root, "plans.json")) { it.write(json.encodeToString(plansSer, plans)) }
    }

    fun loadRuns(id: String): List<BackupRun> = synchronized(lock) {
        runCatching { json.decodeFromString(runsSer, File(planDir(id), "runs.json").readText()) }.getOrDefault(emptyList())
    }

    fun addRun(id: String, run: BackupRun): List<BackupRun> = synchronized(lock) {
        val all = (listOf(run) + loadRuns(id)).take(BackupRules.MAX_RUNS_KEPT)
        writeAtomic(File(planDir(id), "runs.json")) { it.write(json.encodeToString(runsSer, all)) }
        all
    }

    /** Replaces the run with the same startedAt, or adds it as the newest. */
    fun putRun(id: String, run: BackupRun): List<BackupRun> = synchronized(lock) {
        val old = loadRuns(id)
        val all = if (old.any { it.startedAt == run.startedAt }) old.map { if (it.startedAt == run.startedAt) run else it }
        else (listOf(run) + old).take(BackupRules.MAX_RUNS_KEPT)
        writeAtomic(File(planDir(id), "runs.json")) { it.write(json.encodeToString(runsSer, all)) }
        all
    }

    fun loadState(id: String): PlanState = synchronized(lock) {
        runCatching { json.decodeFromString(PlanState.serializer(), File(planDir(id), "state.json").readText()) }
            .getOrDefault(PlanState())
    }

    fun saveState(id: String, state: PlanState) = synchronized(lock) {
        writeAtomic(File(planDir(id), "state.json")) { it.write(json.encodeToString(PlanState.serializer(), state)) }
    }

    /** Every stored state, by plan id (to keep job ids apart). */
    fun allStates(plans: List<BackupPlan>): Map<String, PlanState> = plans.associate { it.id to loadState(it.id) }

    fun deletePlan(id: String) = synchronized(lock) { planDir(id).deleteRecursively() }

    /** Where the phone setup of a plan is staged (see [PhoneSetup]); removed with the plan. */
    fun setupDir(id: String) = File(planDir(id), "setup")

    fun loadLayout(id: String): FolderLayout? = synchronized(lock) {
        runCatching { json.decodeFromString(FolderLayout.serializer(), File(planDir(id), "layout.json").readText()) }.getOrNull()
    }

    fun saveLayout(id: String, layout: FolderLayout) = synchronized(lock) {
        writeAtomic(File(planDir(id), "layout.json")) { it.write(json.encodeToString(FolderLayout.serializer(), layout)) }
    }

    fun records(id: String) = ChangeRecords(File(planDir(id), "sent.tsv"))

    private fun writeAtomic(target: File, body: (BufferedWriter) -> Unit) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, target.name + ".tmp")
        BufferedWriter(FileWriter(tmp), 64 * 1024).use(body)
        if (!tmp.renameTo(target)) { target.delete(); tmp.renameTo(target) }
    }
}

/**
 * What was sent for each file of one plan: destination-relative path -> size and modified time of the
 * source at that moment. A tab-separated file ("size mtime path", path escaped) loaded into a map; fine
 * for hundreds of thousands of entries.
 */
class ChangeRecords(private val file: File) {
    class Rec(val size: Long, val mtime: Long)

    private val map = HashMap<String, Rec>()
    private var loaded = false
    var dirty = false
        private set

    suspend fun load() = withContext(Dispatchers.IO) {
        if (loaded) return@withContext
        loaded = true
        if (!file.exists()) return@withContext
        runCatching {
            BufferedReader(FileReader(file), 64 * 1024).use { r ->
                while (true) {
                    val line = r.readLine() ?: break
                    val a = line.indexOf('\t')
                    val b = line.indexOf('\t', a + 1)
                    if (a <= 0 || b <= a) continue
                    val size = line.substring(0, a).toLongOrNull() ?: continue
                    val mtime = line.substring(a + 1, b).toLongOrNull() ?: continue
                    map[unescape(line.substring(b + 1))] = Rec(size, mtime)
                }
            }
        }
    }

    operator fun get(path: String): Rec? = map[path]

    fun put(path: String, size: Long, mtime: Long) {
        map[path] = Rec(size, mtime)
        dirty = true
    }

    fun remove(path: String) {
        if (map.remove(path) != null) dirty = true
    }

    /** Forgets a folder's records (the folder was deleted from the backup). */
    fun removeUnder(prefix: String) {
        val p = "$prefix/"
        if (map.keys.removeAll { it.startsWith(p) }) dirty = true
    }

    /** Records under folder [from] now under [to] ("" for the top): the folder was moved in the backup. */
    fun moveUnder(from: String, to: String) {
        val p = "$from/"
        val moved = map.keys.filter { it.startsWith(p) }
        for (k in moved) {
            val rest = k.substring(p.length)
            map[if (to.isEmpty()) rest else "$to/$rest"] = map.remove(k)!!
        }
        if (moved.isNotEmpty()) dirty = true
    }

    /** Whether anything was sent under folder [prefix]. */
    fun hasUnder(prefix: String): Boolean {
        val p = "$prefix/"
        return map.keys.any { it.startsWith(p) }
    }

    /** The names at the top of the destination that hold something this plan sent. */
    fun topNames(): Set<String> = map.keys.mapTo(HashSet()) { it.substringBefore('/') }

    /** The file or folder [from] was moved to [to] in the backup. */
    fun rename(from: String, to: String) {
        map.remove(from)?.let { map[to] = it; dirty = true }
        if (hasUnder(from)) moveUnder(from, to)
    }

    val size: Int get() = map.size

    suspend fun save() = withContext(Dispatchers.IO) {
        if (!dirty) return@withContext
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        BufferedWriter(FileWriter(tmp), 64 * 1024).use { w ->
            for ((path, r) in map) {
                w.write(r.size.toString()); w.write("\t"); w.write(r.mtime.toString()); w.write("\t")
                w.write(escape(path)); w.write("\n")
            }
        }
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        dirty = false
    }

    private fun escape(s: String): String {
        if (s.none { it == '\\' || it == '\t' || it == '\n' || it == '\r' }) return s
        val sb = StringBuilder(s.length + 8)
        for (c in s) when (c) {
            '\\' -> sb.append("\\\\")
            '\t' -> sb.append("\\t")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            else -> sb.append(c)
        }
        return sb.toString()
    }

    private fun unescape(s: String): String {
        if ('\\' !in s) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    't' -> sb.append('\t')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    else -> sb.append(s[i + 1])
                }
                i += 2
            } else { sb.append(c); i++ }
        }
        return sb.toString()
    }
}
