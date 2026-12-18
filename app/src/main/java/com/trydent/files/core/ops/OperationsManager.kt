package com.trydent.files.core.ops

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.SystemClock
import android.util.Log
import com.trydent.files.BuildConfig
import com.trydent.files.core.net.Tailscale
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import com.trydent.files.core.net.NetProblem
import com.trydent.files.core.util.FileOpener
import com.trydent.files.core.util.Zipper
import java.io.File
import com.trydent.files.core.vfs.Abortable
import com.trydent.files.core.vfs.FileItem
import com.trydent.files.core.vfs.FileSystem
import com.trydent.files.core.vfs.FileSystems
import com.trydent.files.core.vfs.FsException
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

data class ClipState(val items: List<FileItem>, val cut: Boolean)

/** What a clipboard holds, folders' contents included. */
data class ClipSummary(val folders: Int, val files: Int, val bytes: Long)

data class OpProgress(
    val title: String,
    val currentName: String = "",
    val bytesDone: Long = 0,
    val bytesTotal: Long = 0,
    val filesDone: Int = 0,
    val filesTotal: Int = 0,
    /** The notification's title when it says more than the card does ("Copying “Photos” to RAFT"). */
    val notifyTitle: String = "",
    /** Set while the connection is down and the job waits to carry on ("Waiting for RAFT…"). */
    val waiting: String? = null,
    /** The file being copied now: its full path, its size, and [bytesDone] when it started. */
    val currentPath: String = "",
    val currentSize: Long = 0,
    val currentStart: Long = 0,
    /** What the job reads from and where it writes, for the progress page's links. */
    val sources: List<FsLocation> = emptyList(),
    val dest: FsLocation? = null,
) {
    /** null while sizing up the job. */
    val fraction: Float?
        get() = when {
            bytesTotal > 0 -> (bytesDone.toFloat() / bytesTotal).coerceIn(0f, 1f)
            filesTotal > 0 -> (filesDone.toFloat() / filesTotal).coerceIn(0f, 1f)
            else -> null
        }
}

/** How fast the running job moves data: bytes in each of the last seconds (oldest first), and when it started. */
data class OpSpeed(val startedAt: Long, val perSecond: List<Long>) {
    companion object { const val SECONDS = 120 }
}

/** How a job ended, for the result notification: [text] is the whole sentence. */
data class OpResult(val text: String, val ok: Boolean)

/** Clipboard plus copy/move/delete jobs that outlive any one screen. */
class OperationsManager(private val fss: FileSystems, private val scope: CoroutineScope, private val context: Context? = null,
    /** Whether Copy also fills the system clipboard (the user's setting). */
    private val exportEnabled: () -> Boolean = { false },
    /** Whether exported clips carry [CLIP_QUIET] (the user's setting; only matters with the LSPosed hook). */
    private val quietEnabled: () -> Boolean = { false },
    /** Android's trash, for the Undo offered after a delete moved things there. */
    private val trash: com.trydent.files.core.storage.SystemTrash? = null,
    /** The root trash, for the Undo of what went there. */
    private val rootTrash: com.trydent.files.core.storage.RootTrash? = null,
) {
    private val _clipboard = MutableStateFlow<ClipState?>(null)
    val clipboard: StateFlow<ClipState?> = _clipboard.asStateFlow()

    private val _clipSummary = MutableStateFlow<ClipSummary?>(null)
    /** Counted once per clipboard, off the main thread; null while counting (or when it's empty). */
    val clipSummary: StateFlow<ClipSummary?> = _clipSummary.asStateFlow()

    init {
        scope.launch {
            _clipboard.collectLatest { clip ->
                _clipSummary.value = null
                if (clip != null) _clipSummary.value = withContext(Dispatchers.IO) { summarize(clip.items) }
            }
        }
    }

    private suspend fun summarize(items: List<FileItem>): ClipSummary {
        var folders = 0; var files = 0; var bytes = 0L
        suspend fun walk(fs: FileSystem, item: FileItem) {
            coroutineContext.ensureActive()
            if (item.isDirectory && !item.isSymlink) {
                folders++
                for (child in runCatching { fs.list(item.path) }.getOrDefault(emptyList())) walk(fs, child)
            } else { files++; bytes += item.size }
        }
        for (item in items) walk(runCatching { fss[item.location] }.getOrNull() ?: continue, item)
        return ClipSummary(folders, files, bytes)
    }

    private val _progress = MutableStateFlow<OpProgress?>(null)
    val progress: StateFlow<OpProgress?> = _progress.asStateFlow()

    private val _speed = MutableStateFlow<OpSpeed?>(null)
    /**
     * Sampled here, once a second while a job runs, so the transfer screen has the whole history
     * however late it opens.
     */
    val speed: StateFlow<OpSpeed?> = _speed.asStateFlow()

    init {
        scope.launch {
            _progress.map { it != null }.distinctUntilChanged().collectLatest { active ->
                if (!active) { _speed.value = null; return@collectLatest }
                val started = System.currentTimeMillis()
                val samples = ArrayDeque<Long>()
                var last = _progress.value?.bytesDone ?: 0L
                _speed.value = OpSpeed(started, emptyList())
                while (true) {
                    delay(1000)
                    val now = _progress.value?.bytesDone ?: break
                    // A retried file goes back to its start: that's no negative speed.
                    samples.addLast((now - last).coerceAtLeast(0))
                    last = now
                    while (samples.size > OpSpeed.SECONDS) samples.removeFirst()
                    _speed.value = OpSpeed(started, samples.toList())
                }
            }
        }
    }

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val _done = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** Short success labels, shown as the quick green toast instead of a snackbar. */
    val done: SharedFlow<String> = _done.asSharedFlow()

    private val _undo = MutableSharedFlow<UndoOffer>(extraBufferCapacity = 8)
    /** A message with an Undo button (shown as a snackbar), e.g. after a move to the trash. */
    val undo: SharedFlow<UndoOffer> = _undo.asSharedFlow()

    /** Folders whose contents changed; open browsers reload when they see their own location. */
    private val _changes = MutableSharedFlow<FsLocation>(extraBufferCapacity = 32)
    val changes: SharedFlow<FsLocation> = _changes.asSharedFlow()

    private val _finished = MutableSharedFlow<OpResult>(extraBufferCapacity = 8)
    /** One event when a job ends (not for a cancel the user asked for); the app shows it as a notification when it's in the background. */
    val finished: SharedFlow<OpResult> = _finished.asSharedFlow()

    private val _running = MutableStateFlow(false)
    /** True from the moment a job is accepted until it has fully ended; the foreground service follows it. */
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private val journal = OpsJournal(context?.filesDir ?: java.io.File("/dev/null"))

    private val _interrupted = MutableStateFlow<InterruptedJob?>(null)
    /** A job the last process never finished (it was killed), until the user acts on it or starts another job. */
    val interrupted: StateFlow<InterruptedJob?> = _interrupted.asStateFlow()

    /** Reads what the last process left behind. [resume] waits for it: a tap on the notification may start the process. */
    private val leftoverCheck: Job = scope.launch(Dispatchers.IO) {
        if (context != null) {
            val left = journal.readLeftover() ?: return@launch
            Log.i(TAG, "found an interrupted job: ${journal.rawText()}")
            _interrupted.value = left
            // Android may restart the service and continue the job on its own in a moment, and an open app shows
            // the card: the notification is only for a job still waiting with nobody looking.
            scope.launch {
                delay(3_000)
                if (_interrupted.value === left && !TransferNotifications.appVisible) TransferNotifications.interrupted(context, left)
            }
        }
    }

    private val _batteryAsk = MutableStateFlow(false)
    /** True when the app should ask to be let off the battery restrictions (see [BatteryExemption]). */
    val batteryAsk: StateFlow<Boolean> = _batteryAsk.asStateFlow()

    /** Called when something long-running is set up (a big network copy, a backup plan). */
    fun maybeAskBattery() {
        if (context != null && BatteryExemption.shouldAsk(context)) _batteryAsk.value = true
    }

    fun answerBattery(allow: Boolean) {
        _batteryAsk.value = false
        if (context == null) return
        if (allow) BatteryExemption.request(context) else BatteryExemption.addDecline(context)
    }

    fun debugBattery(): String = "exempt=${context?.let { BatteryExemption.isExempt(it) }}, declines=${context?.let { BatteryExemption.declines(it) }}"

    private var nextAuto = 0
    @Volatile private var journaledNow = false
    /** True while a job with a journal runs: the service asks Android to restart it if the process is killed. */
    val journaledRunning: Boolean get() = journaledNow

    private fun startJournal(r: InterruptedJob) { journal.start(r.copy(autoContinues = nextAuto)); nextAuto = 0 }

    /**
     * The service was restarted by Android after the process was killed: continue the cut-off job on our
     * own, at most 3 times in a row. True when a job is running again.
     */
    suspend fun autoContinue(): Boolean {
        leftoverCheck.join()
        val r = _interrupted.value
        when {
            r == null -> Log.i(TAG, "restart: no interrupted job")
            !r.canContinue || r.kind == JobKind.Compress -> Log.i(TAG, "restart: ${r.kind} can't be continued, left as it is")
            r.autoContinues >= 3 -> Log.i(TAG, "restart: already continued ${r.autoContinues} times, left for the user")
            busy -> Log.i(TAG, "restart: a job is already running")
            else -> {
                Log.i(TAG, "restart: continuing ${r.kind} on its own, number ${r.autoContinues + 1}")
                nextAuto = r.autoContinues + 1
                resumeNow("continue")
                return _running.value
            }
        }
        return false
    }

    private fun clearInterrupted() {
        _interrupted.value = null
        context?.let { TransferNotifications.cancelInterrupted(it) }
    }

    /** The journal's JSON as it is on disk, for the debug route. */
    fun debugJournal(): String? = journal.rawText()

    private var job: Job? = null
    private var cancelReason: String? = null
    val busy: Boolean get() = job?.isActive == true

    private fun finish(text: String, ok: Boolean) { _finished.tryEmit(OpResult(text, ok)) }

    /** The end of a cancelled job: only a stop the user didn't ask for (the system's time limit) is reported. */
    private fun cancelled() {
        // The system's time limit isn't the user's choice: the job stays resumable.
        cancelReason?.let { message(it); failReason = "Android's time limit" }
    }

    /** Set when a job ends in an error: its journal is kept and it becomes the interrupted job (see [launchJob]). */
    private var failReason: String? = null

    private fun failed(e: Throwable, fallback: String) { failReason = e.message ?: fallback }

    /** Keeps the failed job's record and offers Continue / Start over, as after a restart. */
    private fun keepFailed(reason: String) {
        Log.i(TAG, "keeping the journal: $reason")
        journal.update(force = true) { it.copy(reason = reason) }
        val rec = journal.current() ?: return
        _interrupted.value = rec
        if (context != null && !TransferNotifications.appVisible) TransferNotifications.interrupted(context, rec)
    }

    /** Wakes a waiting job when the default network or Tailscale changes. */
    private val netSignal = Channel<Unit>(Channel.CONFLATED)

    init {
        if (context != null) {
            runCatching {
                context?.getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) { netSignal.trySend(Unit) }
                    override fun onLost(network: Network) { netSignal.trySend(Unit) }
                })
            }
            scope.launch { Tailscale.state.collect { netSignal.trySend(Unit) } }
        }
    }

    @Volatile private var debugDropUntil = 0L
    /** Debug builds: every remote read and write of a copy fails as a lost connection for [seconds]. */
    fun debugNetDrop(seconds: Int) { if (BuildConfig.DEBUG) debugDropUntil = SystemClock.elapsedRealtime() + seconds * 1000L }
    private fun debugDrop(a: FileSystem, b: FileSystem) {
        if (BuildConfig.DEBUG && SystemClock.elapsedRealtime() < debugDropUntil && (a.isRemote || b.isRemote))
            throw java.io.IOException("Lost the connection to ${(if (b.isRemote) b else a).label}")
    }

    /**
     * Runs [block] and, when the connection drops, waits and runs it again (after 5, 10, 20, then every 30 s,
     * or at once when the network or Tailscale changes) for up to 10 minutes per outage. [block] is told when it
     * is a retry. Other errors, and a cancel, pass through.
     */
    private val TAILSCALE_HOLDER = "transfer"

    private suspend fun <T> awaitNet(p: MutableStateFlow<OpProgress>, a: FileSystem, b: FileSystem, what: String, block: suspend (retry: Boolean) -> T): T {
        var outageStart = 0L; var tries = 0
        while (true) {
            try {
                val r = block(tries > 0)
                if (tries > 0) Log.i(TAG, "retry $tries of $what worked")
                if (p.value.waiting != null) p.value = p.value.copy(waiting = null)
                return r
            } catch (e: Throwable) {
                if (e is CancellationException || !lostConnection(e, a, b)) {
                    if (p.value.waiting != null) p.value = p.value.copy(waiting = null)
                    throw e
                }
                val now = SystemClock.elapsedRealtime()
                if (outageStart == 0L) { outageStart = now; Log.i(TAG, "waiting: $what lost the connection (${e.message})") }
                else Log.i(TAG, "retry $tries of $what failed again (${e.message})")
                if (now - outageStart >= 10 * 60_000L) {
                    Log.i(TAG, "giving up on $what after 10 minutes without a connection")
                    p.value = p.value.copy(waiting = null)
                    throw e
                }
                p.value = p.value.copy(waiting = "Waiting for ${(if (b.isRemote) b else a).label}…")
                // Neither address answered: turn Tailscale on (the setting allowing) and try again at once.
                if (Tailscale.couldHelp(e) && Tailscale.state.value != Tailscale.State.On) {
                    p.value = p.value.copy(waiting = "Connecting Tailscale…")
                    if (Tailscale.hold(TAILSCALE_HOLDER)) { Log.i(TAG, "$what: Tailscale on, trying again"); tries++; continue }
                    p.value = p.value.copy(waiting = "Waiting for ${(if (b.isRemote) b else a).label}…")
                }
                val wait = when (tries) { 0 -> 5; 1 -> 10; 2 -> 20; else -> 30 } * 1000L
                tries++
                withTimeoutOrNull(wait) { netSignal.receive() }
            }
        }
    }

    /**
     * Runs a job on IO. One that lasts more than a moment gets the foreground service (and its
     * notification); quick ones, like deleting a few local files, don't flash one. Leaving the app
     * starts it at once ([TransferNotifications.watch]).
     */
    private fun launchJob(journaled: Boolean = true, block: suspend CoroutineScope.() -> Unit) {
        cancelReason = null
        failReason = null
        _running.value = true
        journaledNow = journaled
        // A new job takes the journal over: the old leftover can't be resumed after this.
        if (journaled && _interrupted.value != null) clearInterrupted()
        val j = scope.launch(Dispatchers.IO) {
            try {
                // Started while a backup has Tailscale on: hold it too, so the backup ending doesn't cut this off.
                if (Tailscale.heldByUs) Tailscale.hold(TAILSCALE_HOLDER)
                block()
            } finally {
                Tailscale.release(TAILSCALE_HOLDER)
                val reason = failReason; failReason = null
                if (journaled) { if (reason != null) keepFailed(reason) else journal.end() }
                journaledNow = false
                _running.value = false
            }
        }
        job = j
        scope.launch {
            delay(1_500)
            if (j.isActive) startService()
        }
    }

    /** Keeps the process in the foreground while a job runs (see [TransferService]). */
    fun startService() {
        if (!_running.value) return
        context?.let { c -> runCatching { TransferService.start(c) } }
    }

    /** The name the user knows a folder by: the connection for a network or cloud location, else the folder. */
    private fun place(loc: FsLocation): String {
        val fs = fss.find(loc.fsId) ?: return loc.name
        return if (fs.isRemote || loc.path == "/") fs.label else loc.name.ifEmpty { fs.label }
    }

    fun copy(items: List<FileItem>) {
        _clipboard.value = ClipState(items, cut = false)
        exportToSystem(items)
        done("Copied")
    }
    fun cut(items: List<FileItem>) {
        // A move inside the app: nothing for other apps, and an earlier copy of ours would now be stale.
        _clipboard.value = ClipState(items, cut = true)
        exportJob?.cancel()
        clearSystemClip()
        done("Cut")
    }
    fun clearClipboard() {
        _clipboard.value = null
        exportJob?.cancel()
        clearSystemClip()
    }

    private var exportJob: Job? = null

    /**
     * Puts the copied files on the system clipboard as content links so other apps can paste them. Files only;
     * local files the app can read go as they are, network and cloud files only when small enough to fetch
     * quietly now ([EXPORT_FETCH_LIMIT]). Root-only paths are left out: no provider of ours can open them.
     */
    private fun exportToSystem(items: List<FileItem>) {
        exportJob?.cancel()
        val ctx = context ?: return
        if (!exportEnabled()) return
        val files = items.filter { !it.isDirectory }.distinctBy { it.location }
        if (files.isEmpty()) return   // folders only: leave whatever is there
        exportJob = scope.launch {
            val clip = withContext(Dispatchers.IO) {
                val local = ArrayList<java.io.File>()
                val remote = ArrayList<Pair<FileSystem, FileItem>>()
                for (item in files) {
                    val fs = fss.find(item.location.fsId) ?: continue
                    val f = fs.localPath(item.path)?.let(::File)
                    if (f != null && f.canRead()) local += f else if (fs.isRemote) remote += fs to item
                }
                // Unknown sizes count as over the limit: better no export than a surprise download.
                val fetchable = remote.isNotEmpty() && remote.all { it.second.size > 0 } &&
                    remote.sumOf { it.second.size } <= EXPORT_FETCH_LIMIT
                if (fetchable) for ((fs, item) in remote) {
                    runCatching { local += FileOpener.readableFile(ctx, fs, item) }.onFailure { if (it is CancellationException) throw it }
                }
                FileOpener.clipOf(ctx, local, android.os.PersistableBundle().apply {
                    putBoolean(CLIP_MARK, true)
                    putBoolean(EXTRA_IS_SENSITIVE, false)
                    if (quietEnabled()) putBoolean(CLIP_QUIET, true)
                })
            }
            val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
            // Only while this is still the clipboard's content (a Cut or newer Copy cancels this job).
            if (clip != null) runCatching { cm.setPrimaryClip(clip) } else clearSystemClip()
        }
    }

    /** Clears the system clipboard when it still holds a clip we put there (not something the user copied since). */
    private fun clearSystemClip() {
        val ctx = context ?: return
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.P) return
        runCatching {
            val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
            // Reading the description doesn't trigger the "pasted from" toast the content would.
            if (cm.primaryClipDescription?.extras?.getBoolean(CLIP_MARK) == true) cm.clearPrimaryClip()
        }
    }
    fun cancel(reason: String? = null) { cancelReason = reason; job?.cancel() }
    fun notifyChanged(location: FsLocation) { _changes.tryEmit(location) }
    fun message(text: String) { _messages.tryEmit(text) }
    /** A success the user doesn't need to read: a short label (“Copied”) for the quick green toast. */
    fun done(label: String) { _done.tryEmit(label) }

    fun paste(dest: FsLocation) {
        val clip = _clipboard.value ?: return
        transfer(clip.items, dest, clip.cut, fromClipboard = true)
    }

    /** Copy or move [items] into [dest] (paste, the other pane, drag and drop). */
    fun transfer(items: List<FileItem>, dest: FsLocation, move: Boolean, fromClipboard: Boolean = false) {
        if (items.isEmpty()) return
        if (busy || preparing) { message("Another operation is still running"); return }
        if (_conflict.value != null) return
        // Until this paste has started (or was called off), another one waits: both would share the job and journal.
        preparing = true
        var held = false
        var started = false
        scope.launch { try {
            // Names already taken in the destination: ask whether to replace them, keep both or skip.
            // A server that only answers through Tailscale: turn it on first (the setting allowing), so the check counts.
            val found = runCatching { conflicts(items, dest, move) }.getOrElse { e ->
                if (Tailscale.couldHelp(e) && Tailscale.hold(TAILSCALE_HOLDER)) {
                    held = true
                    runCatching { conflicts(items, dest, move) }.getOrElse { emptyMap() }
                } else emptyMap()
            }
            if (found.isEmpty()) {
                if (busy) { message("Another operation is still running"); return@launch }
                started = true
                runTransfer(items, dest, move, fromClipboard, null)
                return@launch
            }
            val answer = CompletableDeferred<ConflictChoice?>()
            conflictAnswer = answer
            _conflict.value = TransferConflict(
                names = found.values.map { it.name },
                replaceable = found.values.count { it.replaceable },
                where = place(dest),
            )
            val choice = answer.await()
            if (choice == null) return@launch
            if (busy) { message("Another operation is still running"); return@launch }
            started = true
            runTransfer(items, dest, move, fromClipboard, null, found.mapValues { (_, c) ->
                if (choice == ConflictChoice.Replace && !c.replaceable) ConflictChoice.KeepBoth else choice
            })
        } finally {
            preparing = false
            // Called off before it began: the job's own end (launchJob) won't release Tailscale.
            if (held && !started) Tailscale.release(TAILSCALE_HOLDER)
        } }
    }

    /** A paste is checking names or waiting on the conflict prompt ([transfer]). */
    @Volatile private var preparing = false

    /** A name in the destination that an item of a paste would take. */
    private class Clash(val name: String, val replaceable: Boolean)

    /**
     * The items of a transfer whose name is already taken in [dest], by index. Copying into the folder the item is in
     * isn't one: the copy simply gets a new name. Only a file over a file can be replaced; folders are kept side by side.
     */
    private suspend fun conflicts(items: List<FileItem>, dest: FsLocation, move: Boolean): Map<Int, Clash> = withContext(Dispatchers.IO) {
        val destFs = fss[dest]
        val out = LinkedHashMap<Int, Clash>()
        for ((i, item) in items.withIndex()) {
            if (item.location.parent == dest) continue
            val name = if (fss[item.location].id == destFs.id) item.name else item.copyName
            val path = dest.child(name).path
            if (!destFs.exists(path)) continue
            val there = runCatching { destFs.stat(path) }.getOrNull()
            out[i] = Clash(name, !item.isDirectory && there?.isDirectory == false)
        }
        out
    }

    private val _conflict = MutableStateFlow<TransferConflict?>(null)
    /** A paste waiting for the user to say what to do with names already taken (see [answerConflict]). */
    val conflict: StateFlow<TransferConflict?> = _conflict.asStateFlow()
    private var conflictAnswer: CompletableDeferred<ConflictChoice?>? = null

    /** Null cancels the paste. */
    fun answerConflict(choice: ConflictChoice?) {
        _conflict.value = null
        conflictAnswer?.complete(choice)
        conflictAnswer = null
    }

    /** What a continue or a start over of an interrupted copy or move carries into [runTransfer]. */
    private class Resume(
        val targets: List<String?>,
        /** Continue: keep finished files. Not set: the targets were deleted and everything is copied again. */
        val keep: Boolean,
        val partial: String?,
        val skipped: Int,
        /** Start over: the top-level names this job created before, deleted first. */
        val purge: List<String> = emptyList(),
    )

    private fun runTransfer(
        items: List<FileItem>, dest: FsLocation, move: Boolean, fromClipboard: Boolean, resume: Resume?,
        clashes: Map<Int, ConflictChoice> = emptyMap(),
    ) {
        val verb = if (move) "Moving" else "Copying"
        launchJob {
            val destFs = fss[dest]
            val where = place(dest)
            val subject = if (items.size == 1) "“${items[0].name}”" else "${items.size} items"
            val targets = MutableList(items.size) { resume?.targets?.getOrNull(it) }
            startJournal(InterruptedJob(
                kind = if (move) JobKind.Move else JobKind.Copy, subject = subject, destLabel = where,
                startedAt = System.currentTimeMillis(), sources = items.map { it.location.toJ() }, dest = dest.toJ(), targets = targets.toList(),
                clashes = items.indices.map { clashes[it]?.name },
            ))
            val p = MutableStateFlow(OpProgress(
                title = "$verb ${plural(items.size)}", notifyTitle = "$verb $subject to $where",
                sources = items.map { it.location }, dest = dest,
            ))
            val forward = launch {
                p.collect { v ->
                    _progress.value = v
                    journal.update { it.copy(bytesDone = v.bytesDone, bytesTotal = v.bytesTotal, filesDone = v.filesDone, filesTotal = v.filesTotal) }
                }
            }
            var skippedClashes = 0
            try {
                // The server answers before anything starts; if it doesn't, wait (and try Tailscale) as for a drop.
                fss.find(items[0].location.fsId)?.let { firstSrc ->
                    if (destFs.isRemote || firstSrc.isRemote) awaitNet(p, firstSrc, destFs, "reaching $where") {
                        if (destFs.isRemote) destFs.exists(dest.path)
                        for (item in items) fss.find(item.location.fsId)?.takeIf { it.isRemote }?.exists(item.path)
                    }
                }
                // Start over: what this job created goes first, only those names.
                for (t in resume?.purge.orEmpty()) {
                    val path = dest.child(t).path
                    if (destFs.exists(path)) { Log.i(TAG, "start over: deleting $path"); destFs.delete(path) }
                }
                // Size up the job first so progress is meaningful.
                var bytes = 0L; var files = 0
                for ((i, item) in items.withIndex()) {
                    if (clashes[i] == ConflictChoice.Skip) continue
                    val (b, f) = measure(fss[item.location], item)
                    bytes += b; files += f
                }
                p.value = p.value.copy(bytesTotal = bytes, filesTotal = files)
                // A long copy over the network is what the battery manager stops: ask to be let off.
                if (bytes >= 2_000_000_000L && (destFs.isRemote || items.any { fss.find(it.location.fsId)?.isRemote == true })) maybeAskBattery()
                for ((i, item) in items.withIndex()) {
                    coroutineContext.ensureActive()
                    val srcFs = fss[item.location]
                    if (dest.fsId == item.location.fsId &&
                        (dest.path == item.path || dest.path.startsWith(item.path.trimEnd('/') + "/"))
                    ) throw FsException("Can't put “${item.name}” inside itself")
                    if (move && item.location.parent == dest) continue // already here
                    val clash = clashes[i]
                    if (clash == ConflictChoice.Skip) { skippedClashes++; continue }
                    val sameFs = srcFs.id == destFs.id
                    // Replace: the copy goes under a free name first and takes the old one's place only once it's
                    // complete, so a failed or cancelled copy never costs the file it was replacing.
                    val replacing = if (clash == ConflictChoice.Replace) (if (sameFs) item.name else item.copyName) else null
                    val chosen = targets[i]
                    val target = dest.child(chosen ?: uniqueName(destFs, dest, if (sameFs) item.name else item.copyName))
                    if (chosen == null) {
                        targets[i] = target.name
                        journal.update(force = true) { it.copy(targets = targets.toList()) }
                    }
                    val continuing = chosen != null && resume?.keep == true
                    // A server-side copy can't be told finished from half done: do it again from nothing.
                    if (continuing && !move && sameFs && destFs.isRemote && destFs.exists(target.path)) {
                        Log.i(TAG, "continue: ${target.path} redone (server-side copy)")
                        destFs.delete(target.path)
                    }
                    when {
                        move && sameFs && srcFs.move(item.path, target.path) -> {
                            val (b, f) = measure(srcFs, item)
                            p.value = p.value.copy(bytesDone = p.value.bytesDone + b, filesDone = p.value.filesDone + f)
                        }
                        !move && sameFs && srcFs.copyWithin(item.path, target.path) -> {
                            val (b, f) = measure(srcFs, item)
                            p.value = p.value.copy(bytesDone = p.value.bytesDone + b, filesDone = p.value.filesDone + f)
                        }
                        else -> {
                            copyTree(srcFs, item, destFs, target, p, if (continuing) ResumeCtx(resume?.partial) else null)
                            if (move) srcFs.delete(item.path)
                        }
                    }
                    if (replacing != null && target.name != replacing) {
                        // A continue may find the old one gone already (cut off between these two steps).
                        if (destFs.exists(dest.child(replacing).path)) destFs.delete(dest.child(replacing).path)
                        destFs.rename(target.path, replacing)
                        targets[i] = replacing
                        journal.update(force = true) { it.copy(targets = targets.toList()) }
                    }
                    if (move) item.location.parent?.let { _changes.tryEmit(it) }
                }
                if (move && fromClipboard) _clipboard.value = null
                done(if (move) "Moved" else "Copied")
                finish("${if (move) "Moved" else "Copied"} $subject to $where", true)
                if (resume != null && resume.skipped > 0) message("${plural(resume.skipped)} no longer there: skipped")
                if (skippedClashes > 0) message("${plural(skippedClashes)} already there: skipped")
            } catch (e: CancellationException) {
                message("${verb.removeSuffix("ing")}ing cancelled")
                cancelled()
            } catch (e: Throwable) {
                message(e.message ?: "Something went wrong")
                failed(e, "Something went wrong")
            } finally {
                forward.cancel()
                _progress.value = null
                _changes.tryEmit(dest)
            }
        }
    }

    /** Set while a continue walks the tree: [partial] is the file that was being written when the job was cut off. */
    private class ResumeCtx(val partial: String?)

    /**
     * Acts on the interrupted job: "continue", "restart" or "dismiss". The app is on screen
     * when this runs, so the foreground service may start.
     */
    fun resume(action: String) {
        scope.launch {
            leftoverCheck.join()
            resumeNow(action)
        }
    }

    private suspend fun resumeNow(action: String) {
        val r = _interrupted.value ?: return
        if (busy) { message("Another operation is still running"); return }
        clearInterrupted()
        withContext(Dispatchers.IO) {
            Log.i(TAG, "resume ${r.kind} $action")
            val dest = r.dest?.toLocation()
            if (action == "dismiss") {
                // The half-written file goes; everything else stays.
                if (dest != null && r.currentTarget != null) runCatching {
                    val fs = fss[dest]
                    if (fs.exists(r.currentTarget)) { Log.i(TAG, "dismiss: deleting partial ${r.currentTarget}"); fs.delete(r.currentTarget) }
                    _changes.tryEmit(dest)
                }
                journal.discard()
                return@withContext
            }
            // A move is only ever continued (see InterruptedJob.canRestart).
            val keep = (action == "continue" || !r.canRestart) && r.canContinue
            // Sources that are still there; for a move, one that's gone was moved already.
            val found = ArrayList<FileItem>(); val targets = ArrayList<String?>()
            // The answers to the conflict prompt hold for the rest of the job: a skipped item stays skipped.
            val clashes = HashMap<Int, ConflictChoice>()
            var skipped = 0
            r.sources.forEachIndexed { i, src ->
                val loc = src.toLocation()
                val item = runCatching { fss[loc].stat(loc.path) }.getOrNull()
                if (item != null) {
                    r.clashes.getOrNull(i)?.let { c -> runCatching { ConflictChoice.valueOf(c) }.getOrNull() }?.let { clashes[found.size] = it }
                    found += item; targets += r.targets.getOrNull(i)
                }
                else if (r.kind == JobKind.Move) Log.i(TAG, "continue: ${loc.path} is gone, moved already")
                else { skipped++; Log.i(TAG, "resume: source ${loc.path} no longer exists") }
            }
            when (r.kind) {
                JobKind.Copy, JobKind.Move -> {
                    if (dest == null) { journal.discard(); return@withContext }
                    if (found.isEmpty()) { message("Nothing left to ${if (keep) "continue" else "copy"}"); journal.discard(); return@withContext }
                    runTransfer(found, dest, r.kind == JobKind.Move, false, Resume(targets, keep, r.currentTarget, skipped,
                        // Start over deletes only targets whose source is still there: with the source gone, the
                        // target is the only copy left.
                        if (keep) emptyList() else targets.filterNotNull()), clashes)
                }
                JobKind.Delete -> {
                    if (found.isEmpty()) { done("Deleted"); journal.discard(); return@withContext }
                    delete(found)
                    if (skipped > 0) message("${plural(skipped)} no longer there: skipped")
                }
                JobKind.Compress -> {
                    if (dest == null || found.isEmpty()) { journal.discard(); return@withContext }
                    r.currentTarget?.let { t -> runCatching { if (fss[dest].exists(t)) { Log.i(TAG, "start over: deleting partial zip $t"); fss[dest].delete(t) } } }
                    compress(found, dest, r.zipName.ifEmpty { "Archive.zip" })
                    if (skipped > 0) message("${plural(skipped)} no longer there: skipped")
                }
            }
        }
    }

    /** Returns false when the delete didn't start (another operation is running). */
    fun delete(items: List<FileItem>): Boolean {
        if (items.isEmpty()) return false
        if (busy) { message("Another operation is still running"); return false }
        // Per item: cloud storage and eligible local files go to a trash; the rest (Android/data, root) is deleted for good.
        val toTrash = items.filter { runCatching { fss[it.location].deletesToTrash(it.path) }.getOrDefault(false) }.toSet()
        val allTrash = toTrash.size == items.size
        val anyTrash = toTrash.isNotEmpty()
        launchJob {
            startJournal(InterruptedJob(
                kind = JobKind.Delete, subject = plural(items.size), startedAt = System.currentTimeMillis(),
                sources = items.map { it.location.toJ() }, filesTotal = items.size,
            ))
            _progress.value = OpProgress(
                title = if (allTrash) "Moving ${plural(items.size)} to trash" else "Deleting ${plural(items.size)}",
                filesTotal = items.size,
            )
            val touched = mutableSetOf<FsLocation>()
            // Items now in Android's trash and in the root trash, for Undo (each restored from the trash it went to).
            val trashedPaths = mutableListOf<String>()
            val rootTrashed = mutableListOf<FsLocation>()
            try {
                items.forEachIndexed { i, item ->
                    coroutineContext.ensureActive()
                    _progress.value = _progress.value?.copy(currentName = item.name, filesDone = i)
                    journal.update { it.copy(filesDone = i) }
                    // A failed move to the trash throws and stops here: it never turns into a permanent delete.
                    val toRoot = item in toTrash && fss[item.location].trashesToRoot(item.path)
                    fss[item.location].trashOrDelete(item.path)
                    if (toRoot) rootTrashed += item.location
                    else if (item in toTrash && item.location.fsId == LocalFileSystem.ID) trashedPaths += item.path
                    item.location.parent?.let { touched += it }
                }
                val nTrash = toTrash.size
                val text = when {
                    allTrash -> "Moved ${plural(items.size)} to trash"
                    anyTrash -> "Moved ${plural(nTrash)} to trash, deleted ${plural(items.size - nTrash)}"
                    else -> "Deleted ${plural(items.size)}"
                }
                if ((trashedPaths.isNotEmpty() && trash != null) || (rootTrashed.isNotEmpty() && rootTrash != null)) {
                    _undo.tryEmit(UndoOffer(text, "Undo") { undoTrash(trashedPaths, rootTrashed) })
                } else done(if (allTrash) "Moved to trash" else if (anyTrash) "Done" else "Deleted")
                finish(text, true)
            } catch (e: CancellationException) {
                message("Delete stopped")
                cancelled()
            } catch (e: Throwable) {
                message(e.message ?: "Couldn't delete")
                failed(e, "Couldn't delete")
            } finally {
                _progress.value = null
                touched.forEach { _changes.tryEmit(it) }
            }
        }
        return true
    }

    /** Takes what [delete] just moved to the trash (by original path) back out: [paths] from Android's, [rootItems] from the root trash. */
    private fun undoTrash(paths: List<String>, rootItems: List<FsLocation>) {
        scope.launch {
            val errors = mutableListOf<String>()
            val parents = mutableSetOf<FsLocation>()
            val t = trash
            if (paths.isNotEmpty() && t != null) try {
                val wanted = paths.map { t.canonical(it) }.toSet()
                t.restore(t.list().filter { it.path in wanted })
                paths.mapNotNullTo(parents) { java.io.File(it).parent?.let { p -> FsLocation(LocalFileSystem.ID, p) } }
            } catch (e: Exception) {
                errors += e.message ?: "Couldn't restore"
            }
            val rt = rootTrash
            if (rootItems.isNotEmpty() && rt != null) try {
                val wanted = rootItems.mapNotNull { com.trydent.files.core.storage.RootTrash.canonical(it.path) }.toSet()
                // Whatever of them was put back before an error still shows up in its folder.
                try {
                    // An older trashing of the same path stays where it is: only the newest goes back.
                    rt.restore(rt.list().filter { it.path in wanted }.groupBy { it.path }.map { (_, v) -> v.maxBy { it.expiresAt } })
                } finally {
                    rootItems.mapNotNullTo(parents) { it.parent }
                }
            } catch (e: Exception) {
                errors += e.message ?: "Couldn't restore"
            }
            if (errors.isEmpty()) done("Restored") else message(errors.first())
            parents.forEach { _changes.tryEmit(it) }
        }
    }

    private suspend fun measure(fs: FileSystem, item: FileItem): Pair<Long, Int> {
        if (!item.isDirectory || item.isSymlink) return item.size to 1
        var bytes = 0L; var files = 0
        for (child in runCatching { fs.list(item.path) }.getOrDefault(emptyList())) {
            coroutineContext.ensureActive()
            val (b, f) = measure(fs, child)
            bytes += b; files += f
        }
        return bytes to files
    }

    private suspend fun copyTree(
        srcFs: FileSystem, item: FileItem, destFs: FileSystem, target: FsLocation, p: MutableStateFlow<OpProgress>,
        rc: ResumeCtx? = null,
    ) {
        coroutineContext.ensureActive()
        val sameFs = srcFs.id == destFs.id
        if (item.isDirectory && !item.isSymlink) {
            awaitNet(p, srcFs, destFs, "creating ${target.path}") {
                debugDrop(srcFs, destFs)
                if (rc == null || !destFs.exists(target.path)) destFs.mkdir(target.path)
            }
            for (child in awaitNet(p, srcFs, destFs, "listing ${item.path}") { debugDrop(srcFs, destFs); srcFs.list(item.path) }) {
                copyTree(srcFs, child, destFs, target.child(if (sameFs) child.name else child.copyName), p, rc)
            }
            return
        }
        p.value = p.value.copy(currentName = item.name, currentPath = item.path, currentSize = item.size, currentStart = p.value.bytesDone)
        if (rc != null && destFs.exists(target.path)) {
            val have = runCatching { destFs.stat(target.path).size }.getOrDefault(-1L)
            if (have == item.size && target.path != rc.partial) {
                Log.i(TAG, "continue: skipped ${target.path} (${item.size} bytes already there)")
                p.value = p.value.copy(bytesDone = p.value.bytesDone + item.size, filesDone = p.value.filesDone + 1)
                return
            }
            // Never write over it: on Drive, Dropbox and OneDrive that can make a second file with the same name.
            Log.i(TAG, "continue: re-copying ${target.path} (has $have bytes, source ${item.size}${if (target.path == rc.partial) ", was being written" else ""})")
            destFs.delete(target.path)
        }
        journal.update(force = true) { it.copy(currentTarget = target.path) }
        // Cloud storage copies a file on the server, without downloading it.
        if (sameFs && srcFs.copyWithin(item.path, target.path)) {
            p.value = p.value.copy(bytesDone = p.value.bytesDone + item.size, filesDone = p.value.filesDone + 1)
            return
        }
        val startBytes = p.value.bytesDone
        // A dropped connection waits and starts this file over: the file systems reconnect on the next call.
        awaitNet(p, srcFs, destFs, "copying ${item.name}") { retry ->
            if (retry) {
                p.value = p.value.copy(bytesDone = startBytes, currentStart = startBytes)
                // Never write over a partial file: on Drive, Dropbox and OneDrive that can make a duplicate.
                if (destFs.exists(target.path)) destFs.delete(target.path)
            }
            copyFile(srcFs, item, destFs, target, p)
        }
        p.value = p.value.copy(filesDone = p.value.filesDone + 1)
        journal.update { it.copy(currentTarget = null) }
    }

    /** A network drop (not a refusal, a full disk or a missing file) on a copy that touches a remote side. */
    private fun lostConnection(e: Throwable, a: FileSystem, b: FileSystem): Boolean {
        if (!a.isRemote && !b.isRemote) return false
        val chain = generateSequence(e) { it.cause }.take(8).toList()
        if (chain.any { it.message?.contains("space", ignoreCase = true) == true }) return false
        // Unreachable: neither of a connection's addresses answered when it reconnected (see NetRoutes).
        return chain.any { it is java.io.IOException || it is com.trydent.files.core.net.Unreachable || (it is NetProblem && it.cause != null) }
    }

    private suspend fun copyFile(srcFs: FileSystem, item: FileItem, destFs: FileSystem, target: FsLocation, p: MutableStateFlow<OpProgress>) {
        debugDrop(srcFs, destFs)
        srcFs.openInput(item.path).use { input ->
            val output = destFs.openOutput(target.path)
            try {
                val buf = ByteArray(256 * 1024)
                var lastEmit = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    debugDrop(srcFs, destFs)
                    val n = input.read(buf)
                    if (n < 0) break
                    output.write(buf, 0, n)
                    lastEmit += n
                    if (lastEmit >= 1 shl 20) {
                        p.value = p.value.copy(bytesDone = p.value.bytesDone + lastEmit); lastEmit = 0
                    }
                }
                p.value = p.value.copy(bytesDone = p.value.bytesDone + lastEmit)
                output.close()
            } catch (t: Throwable) {
                // Leave no half-copied file behind: drop an upload, or delete what was written.
                if (output is Abortable) output.abort()
                else {
                    runCatching { output.close() }
                    withContext(NonCancellable) { runCatching { destFs.delete(target.path) } }
                }
                throw t
            }
        }
    }

    /**
     * Runs [block] under the progress card, with its cancel button: downloading a cloud file to
     * open or share it. [block] reports bytes done through its argument.
     */
    fun fetch(
        title: String, total: Long, cancelled: String = "Download cancelled", failed: String = "Couldn't download",
        block: suspend (progress: (Long) -> Unit) -> Unit,
    ) {
        if (busy) { message("Another operation is still running"); return }
        launchJob(journaled = false) {
            _progress.value = OpProgress(title = title, bytesTotal = total)
            try {
                block { done -> _progress.value = _progress.value?.copy(bytesDone = done) }
            } catch (e: CancellationException) {
                message(cancelled)
                cancelled()
            } catch (e: Throwable) {
                val text = e.message?.let { "$failed: $it" } ?: failed
                message(text)
                finish(text, false)
            } finally {
                _progress.value = null
            }
        }
    }

    /** Puts the progress card's total in place once it's known (after measuring what a [fetch] does). */
    fun setProgressTotal(total: Long) { _progress.value = _progress.value?.copy(bytesTotal = total) }

    /** Zips [items] into a new file [name] in [dest] (renamed if taken), under the progress card. */
    fun compress(items: List<FileItem>, dest: FsLocation, name: String) {
        if (items.isEmpty()) return
        if (busy) { message("Another operation is still running"); return }
        launchJob {
            startJournal(InterruptedJob(
                kind = JobKind.Compress, subject = plural(items.size), destLabel = place(dest), startedAt = System.currentTimeMillis(),
                sources = items.map { it.location.toJ() }, dest = dest.toJ(), zipName = name,
            ))
            _progress.value = OpProgress(title = "Compressing ${plural(items.size)}", sources = items.map { it.location }, dest = dest)
            val destFs = fss[dest]
            var target: FsLocation? = null
            var written = false
            try {
                val total = Zipper.measure(fss, items)
                _progress.value = _progress.value?.copy(bytesTotal = total)
                target = dest.child(uniqueName(destFs, dest, name))
                journal.update(force = true) { it.copy(zipName = target.name, currentTarget = target.path) }
                val out = destFs.openOutput(target.path)
                try {
                    Zipper.zip(fss, items, NonClosing(out)) { done ->
                        _progress.value = _progress.value?.copy(bytesDone = done)
                        journal.update { it.copy(bytesDone = done, bytesTotal = total) }
                    }
                    out.close()
                    written = true
                } finally {
                    if (!written) { if (out is Abortable) out.abort() else runCatching { out.close() } }
                }
                done("Compressed")
                finish("Compressed ${plural(items.size)} to ${place(dest)}", true)
            } catch (e: CancellationException) {
                message("Compress cancelled")
                cancelled()
            } catch (e: Throwable) {
                val text = e.message?.let { "Couldn't compress: $it" } ?: "Couldn't compress"
                message(text)
                failed(e, "Couldn't compress")
            } finally {
                if (!written) target?.let { t -> withContext(NonCancellable) { runCatching { if (destFs.exists(t.path)) destFs.delete(t.path) } } }
                _progress.value = null
                _changes.tryEmit(dest)
            }
        }
    }

    /** Lets a zip close its own buffers without closing (committing) the file under it. */
    private class NonClosing(private val out: java.io.OutputStream) : java.io.OutputStream() {
        override fun write(b: Int) = out.write(b)
        override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
        override fun flush() = out.flush()
        override fun close() = out.flush()
    }

    /** "name.ext" -> "name (1).ext" when taken. */
    private suspend fun uniqueName(fs: FileSystem, dir: FsLocation, name: String): String {
        if (!fs.exists(dir.child(name).path)) return name
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        val stem = name.substring(0, dot); val ext = name.substring(dot)
        var i = 1
        while (fs.exists(dir.child("$stem ($i)$ext").path)) i++
        return "$stem ($i)$ext"
    }

    private companion object {
        const val TAG = "TFTransfer"
        /** Network and cloud files are fetched for the system clipboard on Copy only up to this many bytes in all. */
        const val EXPORT_FETCH_LIMIT = 50L * 1024 * 1024
        /** Marks the system clip as ours, so it's only cleared when it still is. */
        const val CLIP_MARK = "com.trydent.files.CLIP"
        /** Read by xposed/ClipboardHook in System UI: no "Copied" popup for this clip. */
        const val CLIP_QUIET = "com.trydent.files.QUIET"
        /** ClipDescription.EXTRA_IS_SENSITIVE (Android 13): keeps the keyboard's clipboard preview unmasked. */
        const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"
    }

    private fun plural(n: Int) = if (n == 1) "1 item" else "$n items"
}

/** A snackbar message with an action ([label]) that runs [run] when tapped. */
class UndoOffer(val text: String, val label: String, val run: () -> Unit)

/** What to do with a name a paste would take that's already in the destination. */
enum class ConflictChoice { Replace, KeepBoth, Skip }

/** A paste waiting on [OperationsManager.answerConflict]: [replaceable] of the [names] are files over files. */
data class TransferConflict(val names: List<String>, val replaceable: Int, val where: String)
