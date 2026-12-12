package com.trydent.files.core.ops

import com.trydent.files.core.util.Format
import com.trydent.files.core.vfs.FsLocation
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

enum class JobKind { Copy, Move, Delete, Compress }

@Serializable
data class JLoc(val fsId: String, val path: String) {
    fun toLocation() = FsLocation(fsId, path)
}

fun FsLocation.toJ() = JLoc(fsId, path)

/**
 * What a job needs to be run again. It is on disk while the job runs; a record found when the
 * process starts means the job never ended (the process was killed).
 */
@Serializable
data class InterruptedJob(
    val kind: JobKind,
    /** "3 items" or “name”, as the title words it. */
    val subject: String,
    /** The destination's name for the title (empty for a delete). */
    val destLabel: String = "",
    val startedAt: Long = 0,
    val sources: List<JLoc> = emptyList(),
    val dest: JLoc? = null,
    /** The top-level names this job chose in [dest], one per source; null where none was chosen yet. */
    val targets: List<String?> = emptyList(),
    /** What the user chose for each source whose name was taken ([ConflictChoice] names), one per source; null for none. */
    val clashes: List<String?> = emptyList(),
    /** A compress job's file name (the one it chose, once chosen). */
    val zipName: String = "",
    val bytesDone: Long = 0,
    val bytesTotal: Long = 0,
    val filesDone: Int = 0,
    val filesTotal: Int = 0,
    /** Path in [dest]'s file system of the file being written right now. */
    val currentTarget: String? = null,
    /** Why the job stopped when it failed in this process (null: the process was killed). */
    val reason: String? = null,
    /** How many times Android's restart of the service continued this job on its own (the limit is 3). */
    val autoContinues: Int = 0,
) {
    val canContinue: Boolean get() = kind != JobKind.Compress
    /**
     * Not for a move: items that finished moving exist only at the destination, and one cut off while its
     * source was being deleted has a complete copy there and a partial source. Continue handles both.
     */
    val canRestart: Boolean get() = kind == JobKind.Copy || kind == JobKind.Compress

    fun heading(): String = when (kind) {
        JobKind.Copy -> "Copying $subject to $destLabel didn't finish"
        JobKind.Move -> "Moving $subject to $destLabel didn't finish"
        JobKind.Delete -> "Deleting $subject didn't finish"
        JobKind.Compress -> "Compressing $subject didn't finish"
    }

    /** How far it got and, when the job failed in this process, why; a killed process isn't guessed at. */
    fun howFar(): String {
        val what = reason ?: "Trydent Files was closed"
        return when {
            bytesTotal > 0 -> "$what at ${Format.size(bytesDone)} of ${Format.size(bytesTotal)}"
            filesTotal > 0 -> "$what at $filesDone of $filesTotal"
            reason != null -> reason
            else -> "$what before it got far"
        }
    }
}

/** The journal file: written atomically, at most every couple of seconds, deleted when the job ends. */
class OpsJournal(dir: File) {
    private val file = File(dir, "ops-journal.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var cur: InterruptedJob? = null
    private var lastWrite = 0L

    /** The record a previous process left behind, if any. */
    fun readLeftover(): InterruptedJob? =
        runCatching { json.decodeFromString<InterruptedJob>(file.readText()) }.getOrNull()

    fun rawText(): String? = runCatching { file.readText() }.getOrNull()

    @Synchronized fun current(): InterruptedJob? = cur

    @Synchronized fun start(r: InterruptedJob) { cur = r; write() }

    /** Changes the record; it reaches the disk when [force] is set or the last write is a couple of seconds old. */
    @Synchronized fun update(force: Boolean = false, edit: (InterruptedJob) -> InterruptedJob) {
        val c = cur ?: return
        cur = edit(c)
        if (force || System.currentTimeMillis() - lastWrite >= 2_000) write()
    }

    /** A job of this process ended: forget it. */
    @Synchronized fun end() {
        if (cur == null) return
        discard()
    }

    /** Removes the file whatever wrote it (acting on a leftover record). */
    @Synchronized fun discard() {
        cur = null
        runCatching { file.delete() }
        runCatching { File(file.path + ".tmp").delete() }
    }

    private fun write() {
        val c = cur ?: return
        lastWrite = System.currentTimeMillis()
        runCatching {
            val tmp = File(file.path + ".tmp")
            tmp.writeText(json.encodeToString(c))
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }
}
