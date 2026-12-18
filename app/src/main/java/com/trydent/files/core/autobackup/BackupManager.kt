package com.trydent.files.core.autobackup

import com.trydent.files.core.diag.DiagLog
import com.trydent.files.core.net.Tailscale
import android.content.Context
import android.content.Intent
import android.util.Log
import com.trydent.files.core.ops.OperationsManager
import com.trydent.files.core.root.RootManager
import com.trydent.files.core.root.RootState
import com.trydent.files.core.storage.StorageRepository
import com.trydent.files.core.storage.Volume
import com.trydent.files.core.vfs.FileSystems
import com.trydent.files.core.vfs.FsLocation
import com.trydent.files.core.vfs.LocalFileSystem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Scheduled backups. Plans, history and change records live on disk ([BackupStore]); this keeps them in
 * flows for the screens, decides what a due job does, and runs the engine for the service and the job.
 * One backup runs at a time, across plans.
 */
class BackupManager(
    private val context: Context,
    private val fileSystems: FileSystems,
    private val root: RootManager,
    private val storage: StorageRepository,
    private val ops: OperationsManager,
    val scope: CoroutineScope,
) : Backups {
    private val store = BackupStore(context)
    private val scheduler = BackupScheduler(context, store, fileSystems)
    private val conditions = Conditions(context, root)
    private val swift = SwiftBackup(context, root)

    private val _plans = MutableStateFlow(store.loadPlans())
    override val plans: StateFlow<List<BackupPlan>> = _plans.asStateFlow()
    private val _status = MutableStateFlow<Map<String, PlanStatus>>(emptyMap())
    override val status: StateFlow<Map<String, PlanStatus>> = _status.asStateFlow()
    private val _environment = MutableStateFlow(BackupEnvironment())
    override val environment: StateFlow<BackupEnvironment> = _environment.asStateFlow()

    @Volatile private var volumes: List<Volume> = emptyList()
    private val runLock = Mutex()
    @Volatile private var runningName: String? = null
    private val running = ConcurrentHashMap<String, Job>()
    /** Plans whose run is inside the job itself (the service couldn't be started). */
    private val inline = ConcurrentHashMap.newKeySet<String>()
    private val retrySoon = ConcurrentHashMap.newKeySet<String>()
    private val after = ConcurrentHashMap<String, After>()
    private val lastEmit = ConcurrentHashMap<String, Long>()

    /** What to schedule once a job has finished (scheduling from inside a running job would stop it). */
    private sealed interface After {
        data class Next(val from: Long) : After
        data class Retry(val due: Long, val deadline: Long, val delayMs: Long, val reason: String) : After
        data object Cancel : After
    }

    init {
        scope.launch(Dispatchers.IO) {
            BackupNotifications.ensureChannels(context)
            refreshVolumes()
            loadStatuses()
            runCatching { scheduler.ensureAll(_plans.value) }.onFailure { DiagLog.w(TAG, "ensureAll failed", it) }
            refreshEnvironmentNow()
        }
        scope.launch {
            root.state.map { it is RootState.Granted }.distinctUntilChanged().collect { refreshEnvironmentNow() }
        }
    }

    fun plan(id: String): BackupPlan? = _plans.value.firstOrNull { it.id == id }

    // ---- plans ----

    override fun newPlan(template: BackupTemplate): BackupPlan {
        val id = java.util.UUID.randomUUID().toString().take(8)
        val primary = storage.primaryPath
        val base = BackupPlan(id, "Backup", createdAt = System.currentTimeMillis(), options = BackupOptions())
        fun local(path: String) = FsLocation(LocalFileSystem.ID, path)
        return when (template) {
            BackupTemplate.WholePhone -> base.copy(
                name = "Whole phone",
                sources = BackupSources(wholeDevice = true, appFolders = root.isGranted, skipJunk = true),
            )
            BackupTemplate.Photos -> base.copy(
                name = "Photos and videos",
                sources = BackupSources(
                    folders = listOf("DCIM", "Pictures", "Movies").map { "$primary/$it" }
                        .filter { it.endsWith("DCIM") || it.endsWith("Pictures") || File(it).exists() }.map(::local),
                ),
            )
            BackupTemplate.SwiftBackup -> {
                val swiftDir = SwiftBackup.FOLDER
                val skip = buildList {
                    add(local("$swiftDir/icon_cache"))
                    File(swiftDir, "accounts").listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }
                        ?.forEach { add(local("$swiftDir/accounts/${it.name}/cache")) }
                }
                base.copy(
                    name = "Swift Backup",
                    sources = BackupSources(folders = listOf(local(swiftDir)), excluded = skip),
                    schedule = BackupSchedule(minuteOfDay = 4 * 60),
                    options = BackupOptions(removed = RemovedFiles.Remove, waitForSwiftBackup = true),
                )
            }
            BackupTemplate.Custom -> base
            BackupTemplate.PhoneSetup -> base.copy(
                name = "Phone setup",
                sources = BackupSources(setup = SetupPart.entries.toSet()),
                schedule = BackupSchedule(minuteOfDay = 3 * 60 + 30),
                options = BackupOptions(removed = RemovedFiles.Remove),
            )
            // Both ends are picked by the user; nothing runs until they are.
            BackupTemplate.Download -> base.copy(
                name = "Download",
                direction = PlanDirection.Download,
                sources = BackupSources(skipJunk = false),
                schedule = BackupSchedule(minuteOfDay = 3 * 60),
                conditions = BackupConditions(charging = true, network = NetworkRule.Unmetered),
                options = BackupOptions(removed = RemovedFiles.Keep),
            )
        }
    }

    override suspend fun save(plan: BackupPlan): Unit = withContext(Dispatchers.IO) {
        val list = _plans.value.let { old ->
            if (old.any { it.id == plan.id }) old.map { if (it.id == plan.id) plan else it } else old + plan
        }
        _plans.value = list
        store.savePlans(list)
        if (!plan.enabled || plan.schedule.kind == ScheduleKind.Manual) finishTries(plan, RunResult.Cancelled, "Stopped trying: the backup was turned off")
        if (plan.id !in inline) scheduler.scheduleNext(plan)
        updateStatus(plan.id) { it.copy(nextRun = nextRunOf(plan), activity = if (it.activity is PlanActivity.Waiting && !running.containsKey(plan.id)) PlanActivity.Idle else it.activity) }
        DiagLog.i(TAG, "saved plan ${plan.name} (${plan.id})")
    }

    override suspend fun delete(id: String): Unit = withContext(Dispatchers.IO) {
        cancel(id)
        scheduler.cancel(id)
        val list = _plans.value.filterNot { it.id == id }
        _plans.value = list
        store.savePlans(list)
        store.deletePlan(id)
        _status.update { it - id }
        DiagLog.i(TAG, "deleted plan $id")
    }

    /** Settings import: plans replace the ones with the same id, others are added; every job is set again. */
    suspend fun importPlans(plans: List<BackupPlan>) {
        for (p in plans) save(p)
    }

    // ---- running ----

    override fun runNow(id: String) {
        val plan = plan(id) ?: return
        if (running.containsKey(id)) return
        DiagLog.i(TAG, "${plan.name}: run now")
        try {
            context.startForegroundService(BackupService.intent(context, id, RunTrigger.Manual, null))
        } catch (e: Exception) {
            DiagLog.w(TAG, "${plan.name}: service not started (${e.message}); running without it")
            scope.launch { execute(id, RunTrigger.Manual, null) }
        }
    }

    override fun cancel(id: String) {
        val job = running[id]
        if (job != null) {
            DiagLog.i(TAG, "$id: cancel requested")
            job.cancel(BackupStopped(null))
            return
        }
        // Waiting between checks: skip this run.
        if (_status.value[id]?.activity is PlanActivity.Waiting) skip(id)
    }

    override fun skip(id: String) {
        val plan = plan(id) ?: return
        if (running.containsKey(id)) return
        scope.launch(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            val st = store.loadState(id)
            val held = _status.value[id]?.activity is PlanActivity.Waiting || (scheduler.isPending(id) && st.due in 1..now)
            if (held) {
                DiagLog.i(TAG, "${plan.name}: skipped the run due ${java.util.Date(st.due)}")
                if (!finishTries(plan, RunResult.Skipped, "Skipped by you")) {
                    recordRun(plan, BackupRun(now, now, RunTrigger.Scheduled, RunResult.Skipped, message = "by you"), notify = false)
                }
            } else {
                val next = scheduler.nextDue(plan) ?: return@launch
                DiagLog.i(TAG, "${plan.name}: will skip the run due ${java.util.Date(next)}")
                store.saveState(id, st.copy(skipDue = next))
            }
            scheduler.scheduleNext(plan)
            updateStatus(id) { it.copy(activity = PlanActivity.Idle, nextRun = nextRunOf(plan), skipping = scheduler.skipped(id)) }
        }
    }

    override fun unskip(id: String) {
        val plan = plan(id) ?: return
        scope.launch(Dispatchers.IO) {
            store.saveState(id, store.loadState(id).copy(skipDue = 0))
            DiagLog.i(TAG, "${plan.name}: skip taken back")
            if (!running.containsKey(id)) scheduler.scheduleNext(plan)
            updateStatus(id) { it.copy(nextRun = nextRunOf(plan), skipping = null) }
        }
    }

    override suspend fun heldBack(id: String): HeldBack? = withContext(Dispatchers.IO) {
        plan(id)?.let { p -> runCatching { scheduler.heldBack(p) }.getOrNull() }
    }

    override suspend fun runs(id: String): List<BackupRun> = withContext(Dispatchers.IO) { store.loadRuns(id) }

    /**
     * Runs one plan to its end in the calling coroutine (the service's, or the job's when it runs inline).
     * Only one plan runs at a time; a second waits here.
     */
    suspend fun execute(planId: String, trigger: RunTrigger, due: Long?, inline: Boolean = false) {
        val plan = plan(planId) ?: run { Tailscale.release(holder(planId)); return }
        val me = currentCoroutineContext()[Job] ?: return
        if (running.putIfAbsent(planId, me) != null) { DiagLog.i(TAG, "${plan.name}: already running"); return }
        if (inline) this.inline += planId
        try {
            withContext(Dispatchers.IO) {
                finishTries(plan, RunResult.Retried, null)
                store.loadState(planId).let { if (it.waitingReason != null || it.swiftSince != 0L) store.saveState(planId, it.copy(waitingReason = null, swiftSince = 0)) }
                // The next time is set before the run, so a process that dies mid-run still has its job.
                if (!inline) scheduler.scheduleNext(plan, due ?: 0)
            }
            if (runLock.isLocked) {
                val other = runningName ?: "another backup"
                DiagLog.i(TAG, "${plan.name}: waiting for $other")
                setActivity(planId, PlanActivity.Waiting("Waiting for $other"))
            }
            runLock.withLock {
                runningName = plan.name
                try {
                    if (trigger == RunTrigger.Manual) holdTailscaleIfNeeded(plan)
                    runPlan(plan, trigger, due, inline)
                } finally { runningName = null }
            }
        } finally {
            // Held by the job's probe (scheduled) or above (by hand); the last one out turns Tailscale off.
            Tailscale.release(holder(planId))
            running.remove(planId)
            this.inline -= planId
            lastEmit.remove(planId)
            setActivity(planId, PlanActivity.Idle)
        }
    }

    private suspend fun runPlan(plan: BackupPlan, trigger: RunTrigger, due: Long?, inline: Boolean) {
        val id = plan.id
        awaitRoot()
        refreshVolumes()
        val engine = BackupEngine(fileSystems, BackupPaths(storage.primaryPath, volumes), store.records(id), root.isGranted, { act -> report(id, act) }, PhoneSetup(root, store.setupDir(id)),
            store.loadLayout(id)) { store.saveLayout(id, it) }
        setActivity(id, PlanActivity.Scanning(0, System.currentTimeMillis()))
        val download = plan.direction == PlanDirection.Download
        DiagLog.i(TAG, "${plan.name}: start (${trigger.name}) ${if (download) "from" else "to"} ${destinationLabel(plan)}")
        val run = engine.run(plan, trigger)
        DiagLog.i(TAG, "${plan.name}: ${run.result} checked=${run.filesChecked} copied=${run.filesCopied} bytes=${run.bytesCopied} " +
            "deleted=${run.filesDeleted} freed=${run.filesFreed}/${run.bytesFreed} errors=${run.errorCount}${run.message?.let { " ($it)" } ?: ""}")
        withContext(NonCancellable + Dispatchers.IO) {
            // The run came to its end (not stopped by Android): the count of stops starts again.
            if (run.result != RunResult.Cancelled) store.loadState(id).let { if (it.inlineStops != 0) store.saveState(id, it.copy(inlineStops = 0)) }
            val current = plan(id) ?: plan
            recordRun(current, run)
            plan.destination?.let { ops.notifyChanged(it) }
            if (download || run.filesFreed > 0) runCatching { MediaScan.scan(context, engine.changedPaths) }
            if (!inline) scheduler.scheduleNext(current, due ?: 0)
        }
    }

    private fun recordRun(plan: BackupPlan, run: BackupRun, notify: Boolean = true) {
        store.addRun(plan.id, run)
        updateStatus(plan.id) { it.copy(lastRun = run, nextRun = nextRunOf(plan), skipping = scheduler.skipped(plan.id)) }
        if (notify) BackupNotifications.result(context, plan, run)
    }

    // ---- jobs ----

    /** A plan's job fired: its conditions hold. Decides whether to run, wait or skip, then starts the run. */
    suspend fun jobFired(planId: String, due: Long, deadlineExtra: Long) {
        val plan = plan(planId)
        if (plan == null || !plan.enabled || plan.schedule.kind == ScheduleKind.Manual) {
            DiagLog.i(TAG, "$planId: job fired but the plan is gone, off or manual; dropping it")
            after[planId] = After.Cancel
            return
        }
        val now = System.currentTimeMillis()
        val deadline = if (deadlineExtra > 0) deadlineExtra else BackupScheduler.deadlineFor(plan, due)
        if (running.containsKey(planId)) {
            DiagLog.i(TAG, "${plan.name}: job fired while it runs; next time only")
            after[planId] = After.Next(due)
            return
        }
        if (!plan.schedule.catchUp && now > due + BackupRules.WINDOW_MS) {
            skip(plan, "Conditions weren't met in time", due)
            return
        }
        awaitRoot()
        val remote = if (plan.direction == PlanDirection.Download) plan.sources.folders.any { fileSystems.find(it.fsId)?.isRemote ?: true }
        else fileSystems.find(plan.destination?.fsId.orEmpty())?.isRemote ?: true
        if (remote && plan.conditions.network == NetworkRule.HomeWifi) {
            val ssid = conditions.currentWifi()
            if (ssid == null || ssid !in plan.conditions.homeWifi) {
                DiagLog.i(TAG, "${plan.name}: not on home Wi-Fi (now: $ssid)")
                wait(plan, due, deadline, "Waiting for home Wi-Fi", WIFI_RETRY_MS, "Wasn't on the home Wi-Fi in time", failed = false)
                return
            }
        }
        if (plan.options.waitForSwiftBackup && swift.isBusy()) {
            val st = store.loadState(planId)
            val since = st.swiftSince.takeIf { it > 0 } ?: now
            if (now - since < SWIFT_MAX_WAIT_MS) {
                store.saveState(planId, st.copy(swiftSince = since))
                DiagLog.i(TAG, "${plan.name}: Swift Backup is busy, checking again in 5 min")
                setActivity(planId, PlanActivity.Waiting("Waiting for Swift Backup to finish"))
                after[planId] = After.Retry(due, deadline, SWIFT_RETRY_MS, "Waiting for Swift Backup to finish")
                return
            }
            DiagLog.i(TAG, "${plan.name}: Swift Backup still busy after 3 hours; running anyway")
        }
        var cause: Throwable? = null
        var problem = probe(plan) { cause = it }
        if (problem != null && Tailscale.couldHelp(cause) && tailscaleAllowed(plan, remote)) {
            setActivity(planId, PlanActivity.Waiting("Connecting Tailscale"))
            if (Tailscale.hold(holder(planId))) {
                DiagLog.i(TAG, "${plan.name}: trying again over Tailscale")
                problem = probe(plan) { }
                if (problem != null) Tailscale.release(holder(planId))
            }
        }
        // Reached over Tailscale that another backup turned on: hold it too, so that one ending doesn't cut this off.
        if (problem == null && Tailscale.heldByUs) Tailscale.hold(holder(planId))
        if (problem != null) {
            DiagLog.i(TAG, "${plan.name}: $problem")
            noteTry(plan, System.currentTimeMillis(), problem)
            wait(plan, due, deadline, problem, DEST_RETRY_MS, problem, failed = true)
            return
        }
        store.loadState(planId).let { store.saveState(planId, it.copy(waitingReason = null, swiftSince = 0)) }
        updateStatus(planId) { it.copy(activity = PlanActivity.Idle) }
        after[planId] = After.Next(due)
        try {
            context.startForegroundService(BackupService.intent(context, planId, RunTrigger.Scheduled, due))
            DiagLog.i(TAG, "${plan.name}: service started")
        } catch (e: Exception) {
            DiagLog.w(TAG, "${plan.name}: service not allowed (${e.message}); running inside the job")
            execute(planId, RunTrigger.Scheduled, due, inline = true)
        }
    }

    private suspend fun probe(plan: BackupPlan, failure: (Throwable) -> Unit): String? = try {
        withTimeout(PROBE_TIMEOUT_MS) { BackupEngine.probePlan(fileSystems, plan, failure) }
    } catch (e: TimeoutCancellationException) { "Can't reach ${destinationLabel(plan)} (no answer in 2 min)" }

    private fun holder(planId: String) = "backup:$planId"

    /**
     * Whether a run of [plan] may turn Tailscale on when its server doesn't answer at its own address. The
     * plan's network rule has passed by now (the job's unmetered constraint, the home Wi-Fi check); a plan
     * kept to home Wi-Fi, or a phone on one of the plan's home networks, never needs Tailscale to get home.
     */
    private suspend fun tailscaleAllowed(plan: BackupPlan, remote: Boolean): Boolean {
        if (!remote || !Tailscale.autoAllowed()) return false
        if (plan.conditions.network == NetworkRule.HomeWifi) return false
        val home = plan.conditions.homeWifi
        if (home.isNotEmpty() && conditions.currentWifi() in home) {
            DiagLog.i(TAG, "${plan.name}: on home Wi-Fi; not connecting Tailscale")
            return false
        }
        return true
    }

    /** A run started by hand: Tailscale comes on if the server only answers through it, as for a scheduled run. */
    private suspend fun holdTailscaleIfNeeded(plan: BackupPlan) {
        if (Tailscale.heldByUs) { Tailscale.hold(holder(plan.id)); return }
        if (Tailscale.state.value == Tailscale.State.On) return
        val remote = if (plan.direction == PlanDirection.Download) plan.sources.folders.any { fileSystems.find(it.fsId)?.isRemote ?: true }
        else fileSystems.find(plan.destination?.fsId.orEmpty())?.isRemote ?: true
        if (!remote) return
        var cause: Throwable? = null
        if (probe(plan) { cause = it } == null || !Tailscale.couldHelp(cause) || !tailscaleAllowed(plan, true)) return
        setActivity(plan.id, PlanActivity.Waiting("Connecting Tailscale"))
        if (Tailscale.hold(holder(plan.id))) DiagLog.i(TAG, "${plan.name}: running over Tailscale")
    }

    /** Holds the plan back for [delayMs], or gives up (skipped, or failed for an unreachable destination) at the deadline. */
    private fun wait(plan: BackupPlan, due: Long, deadline: Long, reason: String, delayMs: Long, giveUp: String, failed: Boolean) {
        val now = System.currentTimeMillis()
        if (now + delayMs <= deadline) {
            setActivity(plan.id, PlanActivity.Waiting(reason, now + delayMs))
            after[plan.id] = After.Retry(due, deadline, delayMs, reason)
        } else if (failed) {
            DiagLog.i(TAG, "${plan.name}: giving up: $giveUp")
            if (!finishTries(plan, RunResult.Failed, "Gave up: $giveUp")) {
                recordRun(plan, BackupRun(now, now, RunTrigger.Scheduled, RunResult.Failed, message = giveUp, errorCount = 0))
            }
            setActivity(plan.id, PlanActivity.Idle)
            after[plan.id] = After.Next(due)
        } else skip(plan, giveUp, due)
    }

    /**
     * A try that couldn't start goes into the history: one entry per due time, counting the tries and
     * listing when each failed and why, so a night of failures shows the next morning.
     */
    private fun noteTry(plan: BackupPlan, now: Long, problem: String) {
        val st = store.loadState(plan.id)
        val old = store.loadRuns(plan.id).firstOrNull { it.startedAt == st.triesEntry && it.result == RunResult.Retrying }
        val line = "${timeOf(now)}: $problem"
        val entry = old?.copy(endedAt = now, errorCount = old.errorCount + 1, errors = (old.errors + line).takeLast(BackupRules.MAX_ERRORS_KEPT), message = problem)
            ?: BackupRun(now, now, RunTrigger.Scheduled, RunResult.Retrying, errorCount = 1, errors = listOf(line), message = problem)
        store.putRun(plan.id, entry)
        store.saveState(plan.id, store.loadState(plan.id).copy(triesEntry = entry.startedAt))
        updateStatus(plan.id) { it.copy(lastRun = entry) }
        if (old == null) BackupNotifications.result(context, plan, entry)
    }

    /**
     * Closes the history entry of failed tries, if there is one: [result] Retried (a run follows), Failed
     * (gave up) or Cancelled. True when there was one.
     */
    private fun finishTries(plan: BackupPlan, result: RunResult, note: String?): Boolean {
        val st = store.loadState(plan.id)
        if (st.triesEntry == 0L) return false
        store.saveState(plan.id, st.copy(triesEntry = 0))
        val old = store.loadRuns(plan.id).firstOrNull { it.startedAt == st.triesEntry && it.result == RunResult.Retrying } ?: return false
        val now = System.currentTimeMillis()
        val entry = old.copy(endedAt = now, result = result, errors = old.errors + listOfNotNull(note?.let { "${timeOf(now)}: $it" }))
        store.putRun(plan.id, entry)
        DiagLog.i(TAG, "${plan.name}: ${old.errorCount} failed tries closed as $result")
        if (result == RunResult.Failed) recordRun(plan, entry) else updateStatus(plan.id) { it.copy(lastRun = store.loadRuns(plan.id).firstOrNull()) }
        return true
    }

    private fun timeOf(t: Long): String = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(t))

    private fun skip(plan: BackupPlan, message: String, due: Long) {
        val now = System.currentTimeMillis()
        DiagLog.i(TAG, "${plan.name}: skipped: $message")
        recordRun(plan, BackupRun(now, now, RunTrigger.Scheduled, RunResult.Skipped, message = message), notify = false)
        setActivity(plan.id, PlanActivity.Idle)
        after[plan.id] = After.Next(due)
    }

    /** The job's callback is over: now the next job can be scheduled without stopping this one. */
    fun afterJob(planId: String) {
        val plan = plan(planId)
        val a = after.remove(planId)
        val soon = retrySoon.remove(planId)
        if (plan == null) { scheduler.cancel(planId); return }
        when {
            soon -> {
                // A run that never fits in one job (a file longer than its time) would start over for ever: after a
                // few stops in a row it waits for its next time, when the service may be allowed again.
                val now = System.currentTimeMillis()
                val st = store.loadState(planId)
                val stops = st.inlineStops + 1
                if (stops >= MAX_INLINE_STOPS) {
                    DiagLog.w(TAG, "${plan.name}: stopped inside the job $stops times in a row; waiting for the next time")
                    store.saveState(planId, st.copy(inlineStops = 0))
                    scheduler.scheduleNext(plan, st.due)
                } else {
                    store.saveState(planId, st.copy(inlineStops = stops))
                    scheduler.scheduleRetry(plan, now, BackupScheduler.deadlineFor(plan, now), SOON_MS, null)
                }
            }
            a is After.Next -> scheduler.scheduleNext(plan, a.from)
            a is After.Retry -> scheduler.scheduleRetry(plan, a.due, a.deadline, a.delayMs, a.reason)
            a is After.Cancel -> scheduler.cancel(planId)
            else -> Unit
        }
        updateStatus(planId) { it.copy(nextRun = nextRunOf(plan), skipping = scheduler.skipped(planId)) }
    }

    /** The job threw: look to the next due time rather than leave the plan without a job. */
    fun afterJobFailed(planId: String, due: Long) { after[planId] = After.Next(due) }

    /** The system stopped the job. True when a run was inside it (it is asked to carry on soon). */
    fun jobStopped(planId: String): Boolean {
        val wasInline = planId in inline
        if (wasInline) retrySoon += planId
        return wasInline
    }

    // ---- status ----

    private fun nextRunOf(plan: BackupPlan): Long? =
        if (plan.enabled && plan.schedule.kind != ScheduleKind.Manual) scheduler.nextDue(plan) else null

    private fun updateStatus(id: String, f: (PlanStatus) -> PlanStatus) {
        _status.update { it + (id to f(it[id] ?: PlanStatus())) }
    }

    private fun setActivity(id: String, activity: PlanActivity) {
        updateStatus(id) { if (it.activity == activity) it else it.copy(activity = activity) }
    }

    /** Progress from the engine; the status flow sees it at most four times a second. */
    private fun report(id: String, activity: PlanActivity) {
        val now = System.currentTimeMillis()
        val prev = _status.value[id]?.activity
        val sameKind = prev != null && prev::class == activity::class
        if (sameKind && now - (lastEmit[id] ?: 0) < 250) return
        lastEmit[id] = now
        setActivity(id, activity)
    }

    private fun loadStatuses() {
        for (p in _plans.value) {
            val last = store.loadRuns(p.id).firstOrNull()
            val st = store.loadState(p.id)
            // Older versions put the retry time in the text; it is shown from runAt now.
            val reason = st.waitingReason?.substringBefore(", trying again at")?.takeIf { scheduler.isPending(p.id) }
            updateStatus(p.id) {
                it.copy(
                    lastRun = last, nextRun = nextRunOf(p), skipping = scheduler.skipped(p.id),
                    activity = if (reason != null && it.activity is PlanActivity.Idle) PlanActivity.Waiting(reason, st.runAt) else it.activity,
                )
            }
        }
    }

    // ---- environment ----

    override fun refreshEnvironment() { scope.launch(Dispatchers.IO) { refreshEnvironmentNow() } }

    private suspend fun refreshEnvironmentNow() {
        val swiftInfo = runCatching { swift.info(force = true) }.getOrNull()
        _environment.value = BackupEnvironment(
            unrestricted = conditions.isUnrestricted(),
            rootGranted = root.isGranted,
            swiftBackup = swiftInfo,
            notificationsAllowed = androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled(),
        )
    }

    override suspend fun allowBackgroundWithRoot(): Boolean {
        val ok = conditions.allowWithRoot()
        refreshEnvironmentNow()
        return ok
    }

    override fun allowBackgroundIntent(): Intent = conditions.allowIntent()

    override suspend fun savedWifi(): List<String> = conditions.savedWifi()

    override suspend fun currentWifi(): String? = conditions.currentWifi()

    override fun destinationPathFor(source: FsLocation): String =
        BackupPaths(storage.primaryPath, volumes).relativeFor(source)

    override fun folderLayout(plan: BackupPlan): List<String> =
        BackupPaths(storage.primaryPath, volumes).planLayout(plan, store.loadLayout(plan.id)) { fileSystems.find(it.fsId)?.label ?: "Source" }

    /**
     * What the notification says after "To" (for a download, after "From": the connections and
     * accounts the folders are on): the connection's name, or the folder for this device.
     */
    fun destinationLabel(plan: BackupPlan): String {
        if (plan.direction == PlanDirection.Download) {
            return plan.sources.folders.mapNotNull { fileSystems.find(it.fsId)?.label }.distinct()
                .joinToString(", ").ifEmpty { "the source" }
        }
        val dest = plan.destination ?: return "the destination"
        val fs = fileSystems.find(dest.fsId) ?: return "the destination"
        return if (fs.isRemote) fs.label else dest.path.trimEnd('/').substringAfterLast('/').ifEmpty { fs.label }
    }

    private suspend fun refreshVolumes() {
        volumes = runCatching { storage.volumes() }.getOrDefault(volumes)
    }

    /** Root answers a moment after the process starts; a job that needs it waits briefly. */
    private suspend fun awaitRoot() {
        withTimeoutOrNull(15_000) { root.state.first { it !is RootState.Unknown && it !is RootState.Checking } }
    }

    private companion object {
        const val TAG = "TFBackup"
        const val WIFI_RETRY_MS = 30 * 60_000L
        const val DEST_RETRY_MS = 30 * 60_000L
        const val SWIFT_RETRY_MS = 5 * 60_000L
        const val SWIFT_MAX_WAIT_MS = 3 * 60 * 60_000L
        const val SOON_MS = 2 * 60_000L
        /** Stops of a run inside the job in a row before it waits for the plan's next time. */
        const val MAX_INLINE_STOPS = 3
        /** Above the connection's own limits (30 s per request, then a reconnect), so its error is what shows. */
        const val PROBE_TIMEOUT_MS = 120_000L
    }
}
