package com.trydent.files.core.autobackup

import com.trydent.files.core.diag.DiagLog
import android.os.Build
import android.util.Log
import com.trydent.files.BuildConfig
import com.trydent.files.core.vfs.Abortable
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileSystem
import com.trydent.files.core.vfs.FileSystems
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import com.trydent.files.core.vfs.RootFileSystem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.OutputStream

/** Cancels a run with a reason that ends up in its history ("Android's time limit; ..."). */
class BackupStopped(message: String?) : CancellationException(message)

/** The run can't go on at all. */
private class RunFailed(message: String) : Exception(message)

/** Reading the source failed (as opposed to writing the destination). */
private class SourceReadFailure(cause: Throwable) : Exception(cause.message ?: cause.javaClass.simpleName, cause)

/**
 * One run of one plan: walks the sources, copies what is new or changed to the destination, and (when
 * the plan mirrors) removes what is gone from the phone. Progress goes to [onActivity]; what was sent
 * is kept in [records], so a run that was stopped carries on where it left off.
 */
class BackupEngine(
    private val fileSystems: FileSystems,
    private val paths: BackupPaths,
    private val records: ChangeRecords,
    private val rootGranted: Boolean,
    private val onActivity: (PlanActivity) -> Unit,
    /** Saves the phone's setup before the scan (upload plans with setup parts, root only). */
    private val setup: PhoneSetup? = null,
    /** Where the folders went in the plan's last run, and how to keep this run's ([BackupPaths.planLayout]). */
    private val savedLayout: FolderLayout? = null,
    private val saveLayout: (FolderLayout) -> Unit = {},
) {
    private class Src(val fs: FileSystem, val loc: FsLocation, val canon: String, val rel: String, val skip: List<String>)

    private class DirJob(
        val fs: FileSystem,
        val path: String,
        val canon: String,
        val destPath: String,
        val rel: String,
        val isRoot: Boolean,
        val skip: List<String>,
        /** The parent's listing showed there is no such folder at the destination. */
        val destMissing: Boolean,
    )

    private class Todo(
        val fs: FileSystem,
        val srcPath: String,
        val destDir: String,
        val name: String,
        val rel: String,
        val size: Long,
        val mtime: Long,
        /** The file already at the destination (its path as the server lists it), replaced by this copy. */
        val destExisting: String?,
        /** Old enough to be deleted from the phone once it is copied ([BackupOptions.keepOnPhoneDays]). */
        val freeAfter: Boolean = false,
    )

    /** A file on the phone that is in the backup and old enough to go ([BackupOptions.keepOnPhoneDays]). */
    private class Freeable(val fs: FileSystem, val srcPath: String, val destPath: String, val size: Long, val mtime: Long)

    private class Removal(val destPath: String, val rel: String, val isDir: Boolean)

    private class DestListing(val items: Map<String, FileItem>, val ok: Boolean, private val looseOk: Boolean = false) {
        /** Entries by [looseName], for servers that change a name they can't store (case, a trailing space or dot). */
        private val loose: Map<String, List<FileItem>> by lazy { items.values.groupBy { looseName(it.name) } }

        /**
         * The entry for a source [name]: the exact one, or else (on a server, where [looseOk]) the only one the
         * server could have made of it. Not on the phone: there "foo" and "Foo" can be two different files.
         */
        fun find(name: String): FileItem? = items[name]
            ?: if (!looseOk || looseName(name).isEmpty()) null else loose[looseName(name)]?.singleOrNull()

        /** Whether [name] could be the server's version of one of the [kept] source names. */
        fun matchesAny(name: String, kept: Set<String>): Boolean = looseName(name) in kept

        companion object {
            fun looseName(name: String) = name.trimEnd(' ', '.').lowercase()
        }
    }

    private lateinit var plan: BackupPlan
    private lateinit var destFs: FileSystem
    private lateinit var destRoot: String
    private var destCanon: String? = null
    private var excluded: List<String> = emptyList()
    /** Each of the plan's folders' place inside the destination ([BackupPaths.planLayout]). */
    private var layout: List<String> = emptyList()
    private var label = "the destination"
    private val download get() = plan.direction == PlanDirection.Download
    private var destFsId = ""
    private val touched = LinkedHashSet<String>()

    private val todos = ArrayList<Todo>()
    private val removals = ArrayList<Removal>()
    private val freeable = ArrayList<Freeable>()
    /** Files last changed before this may be deleted from the phone; 0 = the plan doesn't free up space. */
    private var freeBefore = 0L
    private var filesFreed = 0
    private var bytesFreed = 0L
    private val knownDirs = HashSet<String>()
    private val errors = ArrayList<String>()
    private var errorCount = 0
    private var filesSeen = 0
    private var filesCopied = 0
    private var bytesCopied = 0L
    private var filesDeleted = 0
    private var filesDone = 0
    private var bytesDone = 0L
    private var bytesTotal = 0L
    private var lossStreak = 0
    private var lastReport = 0L
    private var lastSave = 0L
    private var sinceSave = 0
    private var setupSaved = false
    private var runStarted = 0L
    private var copyStarted = 0L
    /** The file being copied, and [bytesDone] when it began. */
    private var curSize = 0L
    private var curStartBytes = 0L
    /** Throughput per second while copying, for the live view ([PlanActivity.Copying.perSecond]). */
    private val perSecond = ArrayDeque<Long>()
    private var sampleAt = 0L
    private var sampleBytes = 0L

    /** Phone paths of files this run added, changed or removed: by a download, or freed up (for the media store). */
    val changedPaths: List<String> get() = touched.toList()

    suspend fun run(plan: BackupPlan, trigger: RunTrigger): BackupRun {
        this.plan = plan
        val started = System.currentTimeMillis()
        runStarted = started
        freeBefore = if (plan.offloads) started - plan.options.keepOnPhoneDays * DAY_MS else 0L
        var result = RunResult.Done
        var message: String? = null
        try {
            prepare()
            saveSetup()
            settleLayout()
            scan()
            DiagLog.i(TAG, "${plan.name}: scanned $filesSeen files, ${todos.size} to copy (${fmtBytes(bytesTotal)}), ${removals.size} to remove")
            copyAll()
            removeGone()
            freeUp()
            if (!download) writeMarker()
            if (errorCount > 0) result = RunResult.DoneWithErrors
        } catch (e: RunFailed) {
            result = RunResult.Failed; message = e.message
        } catch (e: CancellationException) {
            result = RunResult.Cancelled; message = e.message?.takeIf { e is BackupStopped }
        } catch (e: Exception) {
            DiagLog.w(TAG, "${plan.name}: run failed", e)
            result = RunResult.Failed; message = e.message ?: e.javaClass.simpleName
        }
        withContext(NonCancellable) { runCatching { records.save() } }
        return BackupRun(
            startedAt = started,
            endedAt = System.currentTimeMillis(),
            trigger = trigger,
            result = result,
            filesChecked = filesSeen,
            filesCopied = filesCopied,
            bytesCopied = bytesCopied,
            filesDeleted = filesDeleted,
            filesFreed = filesFreed,
            bytesFreed = bytesFreed,
            errorCount = errorCount,
            errors = errors.toList(),
            message = message,
        )
    }

    // ---- setup ----

    private suspend fun prepare() {
        layout = paths.planLayout(plan, savedLayout) { fileSystems.find(it.fsId)?.label ?: "Source" }
        if (download) { prepareDownload(); return }
        val dest = plan.destination ?: throw RunFailed("No destination is set")
        destFs = fileSystems.find(dest.fsId) ?: throw RunFailed("Can't reach the destination: it isn't connected any more")
        label = destFs.label
        destRoot = BackupPaths.clean(dest.path)
        if (dest.fsId == LocalFileSystem.ID || dest.fsId == RootFileSystem.ID) destCanon = paths.canon(dest)
        excluded = plan.sources.excluded.map { paths.canon(it) }
        // A folder mirrored straight into the top of a connection, a share or a storage would clean out the rest of it.
        if (plan.mirrors && !plan.sources.wholeDevice && "" in layout) {
            val segs = dest.path.trim('/').split('/').filter { it.isNotEmpty() }.size
            if (segs == 0 || (dest.fsId.startsWith("smb:") && segs == 1) || (destCanon != null && paths.isStorageRoot(dest))) {
                throw RunFailed("Deleting what's gone from the phone would clean out the top of $label. Pick a folder inside it.")
            }
        }
        records.load()
        try {
            ensureDir(destRoot)
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            DiagLog.w(TAG, "${plan.name}: destination check failed", e)
            throw RunFailed(if (isLoss(e) || e !is com.trydent.files.core.vfs.FsException) "Can't reach $label" else "Can't use the destination folder on $label: ${e.message}")
        }
    }

    /** A download: the sources must answer, and the phone folder must be usable (and not the top of storage when mirroring). */
    private suspend fun prepareDownload() {
        val dest = plan.destination ?: throw RunFailed("No folder on the phone is set")
        if (plan.sources.folders.isEmpty()) throw RunFailed("No folders to download are set")
        destFs = fileSystems.find(dest.fsId) ?: throw RunFailed("Can't use the phone folder: it isn't available")
        destFsId = dest.fsId
        label = destFs.label
        destRoot = BackupPaths.clean(dest.path)
        destCanon = paths.canon(dest)
        if (plan.options.removed == RemovedFiles.Remove && paths.isStorageRoot(dest)) {
            throw RunFailed("Deleting what's gone from the source would clean out the top of the storage. Pick a folder inside it.")
        }
        for (loc in plan.sources.folders) {
            val fs = fileSystems.find(loc.fsId) ?: throw RunFailed("Can't reach the source: it isn't connected any more")
            try {
                fs.exists(loc.path)
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                DiagLog.w(TAG, "${plan.name}: source check failed", e)
                throw RunFailed("Can't reach ${fs.label}")
            }
        }
        records.load()
        try {
            ensureDir(destRoot)
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            DiagLog.w(TAG, "${plan.name}: phone folder check failed", e)
            throw RunFailed("Can't use the folder on the phone: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun downloadSources(): List<Src> {
        val locs = plan.sources.folders
        val rels = layout
        val out = ArrayList<Src>()
        locs.forEachIndexed { i, loc ->
            val fs = fileSystems.find(loc.fsId) ?: run { addError(loc.path, "isn't available"); return@forEachIndexed }
            // Remote paths get their own prefix, so they never look like a folder on the phone.
            val local = loc.fsId == LocalFileSystem.ID || loc.fsId == RootFileSystem.ID
            val canon = if (local) paths.canon(loc) else "${loc.fsId}:${BackupPaths.clean(loc.path)}"
            out += Src(fs, loc, canon, rels[i], emptyList())
        }
        return out
    }

    /** Saves the phone's setup into its staging folder; that folder then joins the sources. */
    private suspend fun saveSetup() {
        val parts = plan.sources.setup
        if (setup == null || parts.isEmpty() || plan.direction != PlanDirection.Upload) return
        if (!rootGranted) { addError(BackupRules.SETUP_FOLDER, "needs root"); return }
        setup.capture(parts) { onActivity(PlanActivity.Preparing(it, runStarted)) }.forEach { addError(BackupRules.SETUP_FOLDER, it) }
        setupSaved = true
    }

    /**
     * Puts what earlier runs sent where this run's [layout] wants it, then remembers the layout. The
     * first run with a saved layout moves backups of the older whole-path layout ([moveOldLayout]); later
     * ones only move a folder that went straight into the destination into its own subfolder, once
     * another folder joins the plan. Only what this plan sent ([records]) is moved.
     */
    private suspend fun settleLayout() {
        if (!download && plan.sources.wholeDevice) return
        val keys = plan.sources.folders.map { paths.sourceKey(it) }
        val destKey = paths.destKey(plan.destination)
        val old = savedLayout?.takeIf { it.dest == destKey }?.dirs
        if (old == null) {
            if (!download) moveOldLayout()
        } else {
            keys.forEachIndexed { i, k -> if (old[k] == "" && layout[i].isNotEmpty()) moveTopInto(layout[i]) }
        }
        records.save()
        val now = FolderLayout(destKey, keys.zip(layout).toMap())
        if (now != savedLayout) runCatching { saveLayout(now) }.onFailure { DiagLog.w(TAG, "${plan.name}: couldn't save the folder layout", it) }
    }

    /** What this plan sent straight into the destination goes into its subfolder [rel]. */
    private suspend fun moveTopInto(rel: String) {
        val ours = records.topNames()
        val to = child(destRoot, rel)
        try {
            onActivity(PlanActivity.Preparing("Moving the earlier backup into place", runStarted))
            ensureDir(to)
            val there = destFs.list(to).mapTo(HashSet()) { it.name }
            var moved = 0
            var left = 0
            for (item in destFs.list(destRoot)) {
                val name = item.name
                if (name == "." || name == ".." || name == MARKER || name == rel || name !in ours) continue
                currentCoroutineContext().ensureActive()
                if (name in there || !destFs.move(item.path, child(to, name))) { left++; continue }
                records.rename(name, "$rel/$name")
                moved++
            }
            DiagLog.i(TAG, "${plan.name}: moved $moved items into $rel, $left left")
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            DiagLog.w(TAG, "${plan.name}: couldn't move the backup into $rel; it's copied anew", e)
        }
    }

    /**
     * Backups made before a chosen folder's contents went straight into the destination kept the
     * phone's whole path (Internal storage/Videos/…/Normal). Moves what's there into the new place
     * on the server, so nothing is copied again, and takes away the folders that leaves empty.
     * Whatever can't be moved is copied anew by the scan.
     */
    private suspend fun moveOldLayout() {
        if (download || plan.sources.wholeDevice) return
        val rels = layout
        plan.sources.folders.forEachIndexed { i, loc ->
            val oldRel = paths.relativeFor(loc)
            val newRel = rels[i]
            // Only a folder this plan sent; another plan may use the same destination.
            if (oldRel == newRel || !records.hasUnder(oldRel)) return@forEachIndexed
            val from = child(destRoot, oldRel)
            val to = if (newRel.isEmpty()) destRoot else child(destRoot, newRel)
            try {
                if (!destFs.exists(from)) return@forEachIndexed
                onActivity(PlanActivity.Preparing("Moving the earlier backup into place", runStarted))
                ensureDir(to)
                val there = destFs.list(to).mapTo(HashSet()) { it.name }
                var moved = 0
                var left = 0
                for (item in destFs.list(from)) {
                    if (item.name == "." || item.name == "..") continue
                    currentCoroutineContext().ensureActive()
                    if (item.name in there || !destFs.move(item.path, child(to, item.name))) { left++; continue }
                    moved++
                }
                if (moved > 0) records.moveUnder(oldRel, newRel)
                var rel = oldRel
                while (left == 0 && rel.isNotEmpty() && rel != newRel) {
                    val p = child(destRoot, rel)
                    if (destFs.list(p).any { it.name != "." && it.name != ".." }) break
                    destFs.delete(p)
                    rel = rel.substringBeforeLast('/', "")
                }
                DiagLog.i(TAG, "${plan.name}: moved $moved items from $oldRel to ${newRel.ifEmpty { "the top" }}, $left left")
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                DiagLog.w(TAG, "${plan.name}: couldn't move $oldRel into place; it's copied anew", e)
            }
        }
    }

    private fun sources(): List<Src> {
        if (download) return downloadSources()
        val s = plan.sources
        val out = ArrayList<Src>()
        fun add(loc: FsLocation, skip: List<String> = emptyList(), rel: String = paths.relativeFor(loc)) {
            val fs = fileSystems.find(loc.fsId) ?: run { addError(loc.path, "isn't available"); return }
            out += Src(fs, loc, paths.canon(loc), rel, skip)
        }
        val primary = paths.canon(FsLocation(LocalFileSystem.ID, "/storage/emulated/0"))
        if (s.wholeDevice) {
            val appDirs = listOf("$primary/Android/data", "$primary/Android/obb")
            add(FsLocation(LocalFileSystem.ID, primary), appDirs)
            if (s.appFolders && rootGranted) {
                add(FsLocation(RootFileSystem.ID, "/data/media/0/Android/data"))
                add(FsLocation(RootFileSystem.ID, "/data/media/0/Android/obb"))
            }
        }
        val rels = layout
        s.folders.forEachIndexed { i, loc -> add(loc, rel = rels[i]) }
        // The staged phone setup goes to "Phone setup" in the destination, whatever its path here.
        if (setupSaved && setup != null) {
            val loc = FsLocation(LocalFileSystem.ID, setup.stage.path)
            fileSystems.find(LocalFileSystem.ID)?.let { out += Src(it, loc, paths.canon(loc), BackupRules.SETUP_FOLDER, emptyList()) }
        }
        // A source inside another one is walked once (inside the other), unless that one skips it on purpose.
        val kept = ArrayList<Src>()
        for (c in out.sortedBy { it.canon.length }) {
            val covered = kept.any { k ->
                (c.canon == k.canon || c.canon.startsWith(k.canon.trimEnd('/') + "/")) &&
                    k.skip.none { sk -> c.canon == sk || c.canon.startsWith("$sk/") }
            }
            if (!covered) kept += c
        }
        return kept
    }

    // ---- scan ----

    private suspend fun scan() {
        for (src in sources()) {
            currentCoroutineContext().ensureActive()
            if (isExcluded(src.canon) || isDestination(src.canon)) continue
            val item = try { src.fs.stat(src.loc.path) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                addError(src.loc.path, e.message ?: "can't be read"); continue
            }
            if (item.isSymlink) continue
            val destDir = if (src.rel.isEmpty()) destRoot else child(destRoot, src.rel)
            if (item.isDirectory) {
                scanTree(DirJob(src.fs, src.loc.path, src.canon, destDir, src.rel, true, src.skip, false))
            } else {
                val parentRel = src.rel.substringBeforeLast('/', "")
                val parentDest = if (parentRel.isEmpty()) destRoot else child(destRoot, parentRel)
                val listing = listDest(parentDest, false)
                considerFile(listing, src.fs, item, parentDest, parentRel, src.loc.name)
            }
        }
    }

    private suspend fun scanTree(first: DirJob) {
        val stack = ArrayDeque<DirJob>()
        stack.addLast(first)
        val mirror = plan.mirrors
        while (stack.isNotEmpty()) {
            val job = stack.removeLast()
            currentCoroutineContext().ensureActive()
            val items = try { job.fs.list(job.path) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if (download && job.fs.isRemote && isLoss(e) && !answers(job.fs, first.path)) throw RunFailed("Lost the connection to ${job.fs.label}")
                addError(job.path, e.message ?: "can't be listed")
                // The destination side is left alone: nothing is removed there.
                continue
            }
            val dest = listDest(job.destPath, job.destMissing)
            val keep = HashSet<String>()
            // A folder backed up straight into the destination shares it with the marker.
            if (job.destPath == destRoot) keep += MARKER
            for (item in items) {
                val name = item.name
                if (item.isSymlink) continue
                if (!item.isDirectory && name.endsWith(BackupRules.PART_SUFFIX)) continue
                if (plan.sources.skipJunk && (name in BackupRules.junkNames || BackupRules.junkPrefixes.any { name.startsWith(it) })) continue
                val canon = job.canon.trimEnd('/') + "/" + name
                if (isExcluded(canon) || isDestination(canon)) continue
                keep += name
                // Skipped on purpose (Android/data and obb: another source covers them, or they can't be
                // read without root). Kept above, so a mirror doesn't remove their backup.
                if (job.skip.any { it == canon }) continue
                val existing = dest.find(name)
                if (item.isDirectory) {
                    if (existing != null && !existing.isDirectory) {
                        addError(item.path, "a file with that name is in the way at the destination"); continue
                    }
                    stack.addLast(DirJob(
                        // A loose match is the server's own name for this folder: keep using it.
                        job.fs, item.path, canon, existing?.path ?: child(job.destPath, name), join(job.rel, name), false, job.skip,
                        destMissing = dest.ok && existing == null,
                    ))
                } else {
                    considerFile(dest, job.fs, item, job.destPath, job.rel, name)
                }
            }
            for (old in dest.items.values) {
                if (old.name.endsWith(BackupRules.PART_SUFFIX)) runCatching { destFs.delete(old.path) }
            }
            if (mirror && dest.ok) {
                // An entry that only loosely matches a kept name is that file as the server stored it: never remove it.
                val keepLoose = keep.mapTo(HashSet()) { DestListing.looseName(it) }
                val extra = dest.items.values.filter {
                    it.name !in keep && !dest.matchesAny(it.name, keepLoose) && !it.name.endsWith(BackupRules.PART_SUFFIX)
                }
                // A source that lists as empty while its backup isn't (storage not mounted yet, a folder
                // swapped for an empty one): don't trust it. Folders count too: a whole-phone backup's
                // top level is nearly all folders.
                val suspicious = job.isRoot && items.isEmpty() && dest.items.isNotEmpty()
                if (suspicious) {
                    addError(job.path, "looked empty; nothing was removed")
                } else {
                    extra.forEach { removals += Removal(it.path, join(job.rel, it.name), it.isDirectory) }
                }
            }
        }
    }

    private suspend fun considerFile(dest: DestListing, fs: FileSystem, item: FileItem, destDir: String, rel: String, name: String) {
        filesSeen++
        if (filesSeen % 50 == 0) reportScan()
        val relPath = join(rel, name)
        val existing = dest.find(name)
        if (existing != null && existing.isDirectory) {
            addError(item.path, "a folder with that name is in the way at the destination"); return
        }
        val rec = records[relPath]
        val need = when {
            existing == null -> true
            existing.size != item.size -> true
            rec != null -> rec.size != item.size || rec.mtime != item.lastModified
            existing.lastModified >= item.lastModified -> { records.put(relPath, item.size, item.lastModified); false }
            else -> true
        }
        val old = freeBefore > 0 && item.lastModified in 1 until freeBefore && !looksUnfinished(name)
        if (need) {
            todos += Todo(fs, item.path, destDir, name, relPath, item.size, item.lastModified, existing?.path, freeAfter = old)
            bytesTotal += item.size
        } else if (old && existing != null && existing.size == item.size) {
            freeable += Freeable(fs, item.path, existing.path, item.size, item.lastModified)
        }
    }

    /** A file another app is still writing ("clip.MP4.part"): never deleted from the phone. */
    private fun looksUnfinished(name: String): Boolean {
        val n = name.lowercase()
        return UNFINISHED.any { n.endsWith(it) }
    }

    /** The destination folder's entries by name; empty when it isn't there. */
    private suspend fun listDest(path: String, knownMissing: Boolean): DestListing {
        if (knownMissing) return DestListing(emptyMap(), true)
        return try {
            val items = destFs.list(path).filter { it.name != "." && it.name != ".." }
            knownDirs += path
            DestListing(items.associateBy { it.name }, true, looseOk = destFs.isRemote)
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            val missing = try { !destFs.exists(path) } catch (e2: CancellationException) { throw e2 } catch (e2: Exception) {
                throw RunFailed(if (isLoss(e2)) "Lost the connection to $label" else "Can't open the backup folder on $label: ${e2.message ?: e.message}")
            }
            if (missing) DestListing(emptyMap(), true)
            else {
                if (destFs.isRemote && isLoss(e)) throw RunFailed("Lost the connection to $label")
                // The top folder itself can't be opened: say why, instead of carrying on into nothing.
                if (path == destRoot) throw RunFailed("Can't open the backup folder on $label: ${e.message ?: "it can't be listed"}")
                addError(path, e.message ?: "can't be listed")
                DestListing(emptyMap(), false)
            }
        }
    }

    private fun isExcluded(canon: String) = excluded.any { canon == it || canon.startsWith(it.trimEnd('/') + "/") }

    /** The destination folder itself (when it is on this phone) is never a source. */
    private fun isDestination(canon: String) = destCanon?.let { canon == it } == true

    // ---- copy ----

    private suspend fun copyAll() {
        if (todos.isEmpty()) return
        lastSave = System.currentTimeMillis()
        copyStarted = lastSave
        for (t in todos) {
            currentCoroutineContext().ensureActive()
            curSize = t.size
            curStartBytes = bytesDone
            reportCopy(t.rel, force = true)
            try {
                val copied = copyFile(t)
                if (t.freeAfter) freeable += Freeable(t.fs, t.srcPath, copied, t.size, t.mtime)
                lossStreak = 0
                filesCopied++
                bytesCopied += t.size
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                addError(t.srcPath, e.message ?: e.javaClass.simpleName)
                DiagLog.w(TAG, "${plan.name}: ${t.srcPath} failed: ${e.message}")
                if (download && e.message?.contains("No space left", ignoreCase = true) == true) throw RunFailed("The phone is out of space")
                // Uploads lose the destination; downloads lose the source.
                val lost = if (download) e is SourceReadFailure && t.fs.isRemote && isLoss(e)
                else e !is SourceReadFailure && destFs.isRemote && isLoss(e)
                if (lost) {
                    if (++lossStreak >= 3) throw RunFailed("Lost the connection to ${if (download) t.fs.label else label}")
                } else lossStreak = 0
            }
            filesDone++
            sinceSave++
            if (sinceSave >= 200 || System.currentTimeMillis() - lastSave >= 20_000) {
                records.save(); sinceSave = 0; lastSave = System.currentTimeMillis()
            }
        }
    }

    /** Copies one file; returns its path at the destination. */
    private suspend fun copyFile(t: Todo): String {
        ensureDir(t.destDir)
        val final = child(t.destDir, t.name)
        val part = final + BackupRules.PART_SUFFIX
        val before = bytesDone
        var failure: Exception? = null
        for (attempt in 1..2) {
            bytesDone = before
            try {
                transfer(t, part)
                failure = null
                break
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                failure = e
                // A download retries a failed read once: the connection may have just dropped.
                if (e is SourceReadFailure && !download) break
            }
        }
        failure?.let { bytesDone = before + t.size; throw it }
        val newPath = try {
            if (t.destExisting != null) destFs.delete(t.destExisting)
            destFs.rename(part, t.name).also { newPath ->
                runCatching { destFs.setModified(newPath, t.mtime) }
                if (download) touched += paths.canon(FsLocation(destFsId, newPath))
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            runCatching { destFs.delete(part) }
            throw e
        }
        records.put(t.rel, t.size, t.mtime)
        // Reads that ended short (the file shrank) don't leave the bar behind.
        bytesDone = before + t.size
        return newPath
    }

    private suspend fun transfer(t: Todo, part: String) {
        val input = try { t.fs.openInput(t.srcPath) } catch (e: CancellationException) { throw e } catch (e: Exception) { throw SourceReadFailure(e) }
        var out: OutputStream? = null
        try {
            out = destFs.openOutput(part)
            val o = out
            withContext(Dispatchers.IO) {
                val buf = ByteArray(BUFFER)
                while (true) {
                    ensureActive()
                    val n = try { input.read(buf) } catch (e: IOException) { throw SourceReadFailure(e) }
                    if (n < 0) break
                    o.write(buf, 0, n)
                    bytesDone += n
                    reportCopy(t.rel, force = false)
                }
            }
            o.close()
        } catch (e: Throwable) {
            withContext(NonCancellable) {
                val o = out
                if (o is Abortable) runCatching { o.abort() } else if (o != null) runCatching { o.close() }
                if (o != null) runCatching { if (destFs.exists(part)) destFs.delete(part) }
            }
            throw e
        } finally {
            runCatching { input.close() }
        }
    }

    private suspend fun ensureDir(path: String) {
        if (path in knownDirs) return
        val parent = path.substringBeforeLast('/', "")
        if (parent.isNotEmpty() && parent != path) ensureDir(parent)
        if (!destFs.exists(path)) {
            try { destFs.mkdir(path) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if (!destFs.exists(path)) throw e
            }
        }
        knownDirs += path
    }

    // ---- removal and marker ----

    private suspend fun removeGone() {
        if (removals.isEmpty()) return
        for (r in removals) {
            currentCoroutineContext().ensureActive()
            try {
                if (download) noteRemoved(r)
                destFs.delete(r.destPath)
                records.remove(r.rel)
                records.removeUnder(r.rel)
                filesDeleted++
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                addError(r.destPath, "couldn't remove: ${e.message}")
            }
        }
    }

    /**
     * Deletes from the phone the files that are old enough and safely in the backup. Each one is checked right
     * before: the backup's copy is there with the same size, and the phone's file hasn't changed since the scan.
     * Losing the destination stops it: nothing is deleted that couldn't be checked.
     */
    private suspend fun freeUp() {
        if (freeable.isEmpty()) return
        DiagLog.i(TAG, "${plan.name}: freeing up ${freeable.size} files older than ${plan.options.keepOnPhoneDays} days")
        for (f in freeable) {
            currentCoroutineContext().ensureActive()
            val there = try { destFs.stat(f.destPath) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                if (destFs.isRemote && isLoss(e)) {
                    addError(f.srcPath, "kept on the phone: lost the connection to $label"); return
                }
                addError(f.srcPath, "kept on the phone: its backup can't be checked (${e.message})"); continue
            }
            if (there.isDirectory || there.size != f.size) {
                addError(f.srcPath, "kept on the phone: its backup isn't the same size"); continue
            }
            try {
                val now = f.fs.stat(f.srcPath)
                // Changed since the scan: it gets backed up again next time first.
                if (now.size != f.size || now.lastModified != f.mtime) continue
                f.fs.delete(f.srcPath)
                filesFreed++
                bytesFreed += f.size
                touched += paths.canon(FsLocation(f.fs.id, f.srcPath))
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                addError(f.srcPath, "couldn't be deleted from the phone: ${e.message}")
            }
        }
        DiagLog.i(TAG, "${plan.name}: freed $filesFreed files, ${fmtBytes(bytesFreed)}")
    }

    /** Remembers what a removal takes away, so the media store drops those files too. */
    private suspend fun noteRemoved(r: Removal) {
        if (!r.isDir) { touched += paths.canon(FsLocation(destFsId, r.destPath)); return }
        val stack = ArrayDeque<String>()
        stack.addLast(r.destPath)
        var seen = 0
        while (stack.isNotEmpty() && seen < MAX_NOTED) {
            val dir = stack.removeLast()
            val items = try { destFs.list(dir) } catch (e: CancellationException) { throw e } catch (e: Exception) { continue }
            for (f in items) {
                if (f.isDirectory) stack.addLast(f.path) else { touched += paths.canon(FsLocation(destFsId, f.path)); seen++ }
            }
        }
    }

    private suspend fun writeMarker() {
        val path = child(destRoot, MARKER)
        val text = buildString {
            append("{\n")
            append("  \"app\": \"Trydent Files\",\n")
            append("  \"planId\": ").append(q(plan.id)).append(",\n")
            append("  \"planName\": ").append(q(plan.name)).append(",\n")
            append("  \"device\": ").append(q(Build.MODEL)).append(",\n")
            append("  \"appVersion\": ").append(q(BuildConfig.VERSION_NAME)).append(",\n")
            append("  \"lastRun\": ").append(q(java.time.Instant.now().toString())).append("\n")
            append("}\n")
        }
        try {
            if (destFs.exists(path)) destFs.delete(path)
            destFs.openOutput(path).use { it.write(text.toByteArray()) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            DiagLog.i(TAG, "${plan.name}: marker not written: ${e.message}")
        }
    }

    private fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\""

    // ---- bookkeeping ----

    private fun addError(path: String, message: String) {
        errorCount++
        if (errors.size < BackupRules.MAX_ERRORS_KEPT) errors += "$path: $message"
    }

    /** A dropped or unreachable connection. A server's refusal (no such share, wrong password) is a NetProblem without a cause: not a loss. */
    private fun isLoss(e: Throwable): Boolean =
        generateSequence(e) { it.cause }.take(8).any {
            it is IOException || it is com.trydent.files.core.net.Unreachable ||
                (it is com.trydent.files.core.net.NetProblem && it.cause != null)
        }

    private fun reportScan() {
        val now = System.currentTimeMillis()
        if (now - lastReport < 150) return
        lastReport = now
        onActivity(PlanActivity.Scanning(filesSeen, runStarted))
    }

    private fun reportCopy(current: String?, force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastReport < 150) return
        lastReport = now
        if (sampleAt == 0L) { sampleAt = now; sampleBytes = bytesDone }
        // A second (or more, after a stall) has passed: one value per whole second.
        while (now - sampleAt >= 1000) {
            val secs = (now - sampleAt) / 1000
            val per = (bytesDone - sampleBytes).coerceAtLeast(0) / secs
            repeat(secs.toInt().coerceAtMost(BackupRules.SPEED_SECONDS)) { perSecond.addLast(per) }
            while (perSecond.size > BackupRules.SPEED_SECONDS) perSecond.removeFirst()
            sampleAt += secs * 1000
            sampleBytes = bytesDone
        }
        onActivity(PlanActivity.Copying(
            filesDone, todos.size, bytesDone, bytesTotal, current,
            startedAt = runStarted, copyStartedAt = copyStarted,
            currentSize = curSize, currentDone = (bytesDone - curStartBytes).coerceIn(0, curSize.coerceAtLeast(0)),
            filesChecked = filesSeen, errorCount = errorCount,
            perSecond = perSecond.toList(),
        ))
    }

    private fun join(rel: String, name: String) = if (rel.isEmpty()) name else "$rel/$name"

    /** Whether [path] on [fs] can still be asked about: told apart from one folder that won't list. */
    private suspend fun answers(fs: FileSystem, path: String): Boolean =
        try { fs.exists(path); true } catch (e: CancellationException) { throw e } catch (e: Exception) { false }

    private fun child(parent: String, name: String) = if (parent.endsWith("/")) parent + name else "$parent/$name"

    private fun fmtBytes(b: Long) = "${b / (1024 * 1024)} MB"

    companion object {
        private const val TAG = "TFBackup"
        private const val MARKER = ".trydent-backup.json"
        private const val DAY_MS = 24L * 60 * 60 * 1000
        /** Names of files still being written by other apps. */
        private val UNFINISHED = listOf(".part", ".partial", ".crdownload", ".download", ".tmp", ".tfpart")
        private const val BUFFER = 256 * 1024
        private const val MAX_NOTED = 5000

        /** [probe] for the plan's direction: a download looks at its sources, a backup at its destination. */
        suspend fun probePlan(fileSystems: FileSystems, plan: BackupPlan, failure: (Throwable) -> Unit = {}): String? {
            if (plan.direction != PlanDirection.Download) return probe(fileSystems, plan.destination, failure)
            if (plan.sources.folders.isEmpty()) return "No folders to download are set"
            if (plan.destination == null) return "No folder on the phone is set"
            for (loc in plan.sources.folders) {
                val fs = fileSystems.find(loc.fsId) ?: return "Can't reach the source"
                try {
                    fs.exists(loc.path)
                } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    DiagLog.w(TAG, "probe ${fs.label} ${loc.path} failed", e)
                    failure(e)
                    return "Can't reach ${fs.label} (${why(e)})"
                }
            }
            return null
        }

        /** A quick look at the destination: null when it answers, else why not. Used before a scheduled run. */
        suspend fun probe(fileSystems: FileSystems, dest: FsLocation?, failure: (Throwable) -> Unit = {}): String? {
            if (dest == null) return "No destination is set"
            val fs = fileSystems.find(dest.fsId) ?: return "Can't reach the destination"
            return try {
                fs.exists(dest.path)
                null
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                DiagLog.w(TAG, "probe ${fs.label} ${dest.path} failed", e)
                failure(e)
                "Can't reach ${fs.label} (${why(e)})"
            }
        }

        /**
         * A few words on why a connection failed, for the plan's status and history: the innermost message
         * that says something ("connect timed out", "STATUS_LOGON_FAILURE"...), else the error's kind.
         */
        fun why(e: Throwable): String {
            val chain = generateSequence(e) { it.cause }.take(8).toList()
            val msg = chain.asReversed().firstNotNullOfOrNull { t -> t.message?.trim()?.takeIf { it.isNotEmpty() } }
            val text = msg ?: chain.last().javaClass.simpleName
            return text.lineSequence().first().take(160)
        }
    }
}
