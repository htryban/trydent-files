package com.trydent.files.core.storage

import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.trydent.files.core.root.RootManager
import com.trydent.files.core.vfs.FileKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/** The colour groups of the storage map. */
enum class TypeGroup(val label: String) {
    Images("Images"), Videos("Videos"), Audio("Audio"), Documents("Documents"),
    Archives("Archives"), Apks("APKs"), Code("Code"), Other("Other");

    companion object {
        val all = entries.toList()

        fun of(kind: FileKind): TypeGroup = when (kind) {
            FileKind.Image -> Images
            FileKind.Video -> Videos
            FileKind.Audio -> Audio
            FileKind.Pdf, FileKind.Document, FileKind.Spreadsheet, FileKind.Presentation, FileKind.Text, FileKind.Ebook -> Documents
            FileKind.Archive -> Archives
            FileKind.Apk -> Apks
            FileKind.Code -> Code
            else -> Other
        }

        fun ofName(name: String): TypeGroup = of(FileKind.of(name.substringAfterLast('.', "").lowercase()))
    }
}

/**
 * One node of the scanned tree. A folder knows its totals and size per type; its children are the
 * sub-folders, its largest files, and one "other files" node holding the rest. That keeps ~300k
 * files in a few tens of thousands of nodes.
 */
class SNode(
    var name: String,
    val parent: SNode?,
    val kind: Kind,
    val group: TypeGroup = TypeGroup.Other,
) {
    enum class Kind { Folder, File, Others }

    @Volatile var size = 0L
    /** Files in this node (1 for a file). */
    @Volatile var files = 0
    /** Bytes per [TypeGroup] ordinal; null for a single file (its [group] is all of it). */
    @Volatile var types: LongArray? = null
    @Volatile var children: List<SNode> = emptyList()
    /** A stand-in the map makes for several tiny items; not part of the tree. */
    var virtual = false
    /** A friendlier name to show ("Installed apps" for /data/app); [name] stays the real one. */
    @Volatile var label: String? = null

    val title: String get() = label ?: name

    val isFolder get() = kind == Kind.Folder
    val isFile get() = kind == Kind.File

    fun typeSize(g: TypeGroup): Long = types?.get(g.ordinal) ?: if (g == group) size else 0L

    val dominant: TypeGroup
        get() {
            val t = types ?: return group
            var best = TypeGroup.Other
            var max = -1L
            for (g in TypeGroup.all) if (t[g.ordinal] > max) { max = t[g.ordinal]; best = g }
            return best
        }

    /** The folder this node's path points to: the node itself for folders, its parent for the rest. */
    val containingFolder: SNode get() = if (isFolder) this else parent ?: this

    /** Path inside the scanned volume, relative to the scan root ("" for the root). */
    fun relPath(): String {
        val f = containingFolder
        val names = ArrayList<String>()
        var n: SNode = f
        while (n.parent != null) { names.add(n.name); n = n.parent!! }
        val rel = names.asReversed().joinToString("/")
        return if (isFile) (if (rel.isEmpty()) name else "$rel/$name") else rel
    }

    fun ancestors(): List<SNode> = generateSequence(this) { it.parent }.toList().asReversed()

    fun attached(): Boolean {
        var n: SNode = this
        while (true) {
            val p = n.parent ?: return true
            if (!n.virtual && n !in p.children) return false
            n = p
        }
    }

    /** Sums the children into this node's totals; sorted by size. */
    fun recompute() {
        val t = LongArray(TypeGroup.all.size)
        var s = 0L
        var f = 0
        val kids = children.sortedByDescending { it.size }
        for (k in kids) {
            s += k.size; f += k.files
            val kt = k.types
            if (kt != null) for (i in t.indices) t[i] += kt[i] else t[k.group.ordinal] += k.size
        }
        children = kids
        types = t
        size = s
        files = f
    }
}

/** What a finished scan holds. */
class ScanResult(
    val root: SNode,
    /** The file system the nodes live in (local or root). */
    val fsId: String,
    /** The scanned folder in that file system. */
    val scanPath: String,
    /** The same folder as apps see it (the volume's path), for display and for matching changes. */
    val displayPath: String,
    val volume: Volume,
    val asRoot: Boolean,
    val at: Long,
    /** Folders the scan left out (mount points that show other storage, or the same storage twice). */
    val skip: Set<String> = emptySet(),
) {
    fun realPath(node: SNode): String {
        val rel = node.relPath()
        return if (rel.isEmpty()) scanPath else scanPath.trimEnd('/') + "/" + rel
    }

    fun displayOf(node: SNode): String {
        val rel = node.relPath()
        return if (rel.isEmpty()) displayPath else displayPath.trimEnd('/') + "/" + rel
    }
}

class ScanProgress(val files: Long, val bytes: Long, val current: String, val expectedBytes: Long) {
    val fraction: Float? get() = if (expectedBytes > 0) (bytes.toFloat() / expectedBytes).coerceIn(0f, 0.99f) else null
}

/** Walks a folder tree into [SNode]s. */
class StorageScanner(private val root: RootManager) {
    private class Ent(val name: String, val dir: Boolean, val size: Long)

    private fun interface Lister { fun list(path: String): List<Ent>? }

    private fun localLister() = Lister { dir ->
        val names = File(dir).list() ?: return@Lister null
        val base = if (dir.endsWith("/")) dir else "$dir/"
        val out = ArrayList<Ent>(names.size)
        for (n in names) {
            // Android's trash (renamed `.trashed-…` files and folders) isn't part of the files.
            if (n.startsWith(".trashed-")) continue
            val st = try { Os.lstat(base + n) } catch (_: ErrnoException) { continue }
            val mode = st.st_mode
            when {
                OsConstants.S_ISDIR(mode) -> out.add(Ent(n, true, 0))
                OsConstants.S_ISREG(mode) -> out.add(Ent(n, false, st.st_size))
            }
        }
        out
    }

    private suspend fun rootLister(): Lister {
        val client = root.fs()
        return Lister { dir ->
            try {
                client.list(dir).mapNotNull { e ->
                    when {
                        // The root trash isn't part of the files.
                        dir.trimEnd('/') + "/" + e.name == RootTrash.DIR -> null
                        e.isLink -> null
                        e.isDir -> Ent(e.name, true, 0)
                        OsConstants.S_ISREG(e.mode) -> Ent(e.name, false, e.size)
                        else -> null
                    }
                }
            } catch (_: Exception) { null }
        }
    }

    private class Counters {
        val files = AtomicLong()
        val bytes = AtomicLong()
        @Volatile var current = ""
    }

    private class Run(val lister: Lister, val counters: Counters, val skip: Set<String> = emptySet(), val onProgress: () -> Unit) {
        val permits = Semaphore(PARALLEL)
    }

    /** Scans [path]; [onProgress] is called often, from worker threads. */
    suspend fun scan(
        path: String,
        asRoot: Boolean,
        expectedBytes: Long,
        skip: Set<String> = emptySet(),
        onProgress: (ScanProgress) -> Unit,
    ): SNode = withContext(Dispatchers.IO) {
        val counters = Counters()
        val run = Run(if (asRoot) rootLister() else localLister(), counters, skip) {
            onProgress(ScanProgress(counters.files.get(), counters.bytes.get(), counters.current, expectedBytes))
        }
        val top = SNode(path, null, SNode.Kind.Folder)
        walk(run, top, path, 0, null)
        top
    }

    /** Re-reads one folder after a change: sub-folders that are still there keep their scan. */
    suspend fun rescanFolder(node: SNode, path: String, asRoot: Boolean, skip: Set<String> = emptySet()) = withContext(Dispatchers.IO) {
        val run = Run(if (asRoot) rootLister() else localLister(), Counters(), skip) {}
        val reuse = node.children.filter { it.isFolder }.associateBy { it.name }
        walk(run, node, path, PARALLEL_DEPTH, reuse)
        var up = node.parent
        while (up != null) { up.recompute(); up = up.parent }
    }

    private suspend fun walk(run: Run, node: SNode, path: String, depth: Int, reuse: Map<String, SNode>?) {
        currentCoroutineContext().ensureActive()
        val ents = run.permits.withPermit { run.lister.list(path) } ?: emptyList()
        run.counters.current = path
        val base = if (path.endsWith("/")) path else "$path/"
        val kept = ArrayList<SNode>()
        val others = LongArray(TypeGroup.all.size)
        var otherCount = 0
        var otherBytes = 0L
        val subs = ArrayList<SNode>()
        val newSubs = ArrayList<SNode>()
        val subPaths = ArrayList<String>()
        var fileCount = 0L
        var byteCount = 0L

        fun fold(n: SNode) {
            others[n.group.ordinal] += n.size; otherBytes += n.size; otherCount++
        }

        for (e in ents) {
            if (e.dir) {
                if (run.skip.isNotEmpty() && (base + e.name) in run.skip) continue
                val old = reuse?.get(e.name)
                if (old != null) { subs.add(old); continue }
                val n = SNode(e.name, node, SNode.Kind.Folder)
                subs.add(n); newSubs.add(n); subPaths.add(base + e.name)
                continue
            }
            fileCount++; byteCount += e.size
            val f = SNode(e.name, node, SNode.Kind.File, TypeGroup.ofName(e.name)).also { it.size = e.size; it.files = 1 }
            if (e.size < KEEP_MIN) { fold(f); continue }
            // Keep the largest few files of the folder; whoever is pushed out joins the rest.
            var i = kept.size
            while (i > 0 && kept[i - 1].size < f.size) i--
            if (i < KEEP_FILES) {
                kept.add(i, f)
                if (kept.size > KEEP_FILES) fold(kept.removeAt(kept.lastIndex))
            } else fold(f)
        }
        run.counters.files.addAndGet(fileCount)
        run.counters.bytes.addAndGet(byteCount)
        run.onProgress()

        if (depth < PARALLEL_DEPTH) coroutineScope {
            newSubs.mapIndexed { i, s -> async { walk(run, s, subPaths[i], depth + 1, null) } }.awaitAll()
        } else for ((i, s) in newSubs.withIndex()) walk(run, s, subPaths[i], depth + 1, null)

        val kids = ArrayList<SNode>(subs.size + kept.size + 1)
        for (s in subs) if (s.files > 0) kids.add(s)
        kids.addAll(kept)
        if (otherCount > 0) {
            val o = SNode(if (otherCount == 1) "1 other file" else "$otherCount other files", node, SNode.Kind.Others)
            o.size = otherBytes; o.files = otherCount; o.types = others
            kids.add(o)
        }
        node.children = kids
        node.recompute()
    }

    companion object {
        private const val PARALLEL = 4
        private const val PARALLEL_DEPTH = 3
        private const val KEEP_FILES = 8
        private const val KEEP_MIN = 128L * 1024
    }
}
