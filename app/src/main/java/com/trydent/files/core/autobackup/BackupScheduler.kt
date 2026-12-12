package com.trydent.files.core.autobackup

import com.trydent.files.core.diag.DiagLog
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.util.Log
import com.trydent.files.core.vfs.FileSystems

/**
 * One JobScheduler job per enabled plan that has a schedule. The job id is kept with the plan's state so it
 * stays the same; the job carries the plan id and the due time, and the plan's conditions as constraints.
 */
class BackupScheduler(
    private val context: Context,
    private val store: BackupStore,
    private val fileSystems: FileSystems,
) {
    private val js: JobScheduler? get() = context.getSystemService(JobScheduler::class.java)

    /** The plan's job id: stable, from its id, moved on only if another plan already holds it. */
    @Synchronized
    fun jobId(planId: String): Int {
        val state = store.loadState(planId)
        if (state.jobId != 0) return state.jobId
        val taken = store.loadPlans().filter { it.id != planId }.map { store.loadState(it.id).jobId }.toSet()
        var id = BASE + ((planId.hashCode() and 0x7fffffff) % RANGE)
        while (id in taken) id = BASE + ((id - BASE + 1) % RANGE)
        store.saveState(planId, state.copy(jobId = id))
        return id
    }

    fun isPending(planId: String): Boolean = js?.getPendingJob(jobId(planId)) != null

    /** Schedules the run after [from] (or after now, if later). Returns the due time, or null when nothing is due. */
    fun scheduleNext(plan: BackupPlan, from: Long = 0): Long? {
        if (!plan.enabled || plan.schedule.kind == ScheduleKind.Manual) {
            cancel(plan.id)
            DiagLog.i(TAG, "${plan.name}: no schedule, job ${jobId(plan.id)} cancelled")
            return null
        }
        // From now, not from [from]: a run that started before its due time (forced from the shell) would
        // otherwise skip that slot. A late run lands after its due time anyway, so missed cycles run once.
        val due = nextDue(plan) ?: run { cancel(plan.id); return null }
        schedule(plan, due, deadlineFor(plan, due), null)
        return due
    }

    /** The next due time after now, past the one the user skipped; a skip that has gone by is forgotten. */
    fun nextDue(plan: BackupPlan): Long? {
        val now = System.currentTimeMillis()
        val due = plan.schedule.nextAfter(now) ?: return null
        val st = store.loadState(plan.id)
        if (st.skipDue == 0L) return due
        if (st.skipDue <= now) { store.saveState(plan.id, st.copy(skipDue = 0)); return due }
        return if (due == st.skipDue) plan.schedule.nextAfter(due) else due
    }

    /** The coming due time the user skipped, if it is still ahead. */
    fun skipped(planId: String): Long? = store.loadState(planId).skipDue.takeIf { it > System.currentTimeMillis() }

    /** Looks again in [delayMs]: same due time and deadline, with [reason] shown as the plan's status. */
    fun scheduleRetry(plan: BackupPlan, due: Long, deadline: Long, delayMs: Long, reason: String?) {
        schedule(plan, due, deadline, reason, System.currentTimeMillis() + delayMs)
    }

    /**
     * The plan's pending job, once its time has come, with what it still waits for; null when no job is
     * pending or its time hasn't come. Android 15+ says which constraints hold it; before that we look ourselves.
     */
    fun heldBack(plan: BackupPlan): HeldBack? {
        val scheduler = js ?: return null
        val id = jobId(plan.id)
        if (scheduler.getPendingJob(id) == null) return null
        val st = store.loadState(plan.id)
        val runAt = st.runAt.takeIf { it > 0 } ?: st.due
        if (runAt <= 0 || runAt > System.currentTimeMillis()) return null
        val unmetered = plan.conditions.network != NetworkRule.Any
        val missing = if (Build.VERSION.SDK_INT >= 36) {
            runCatching { scheduler.getPendingJobReasons(id).toList() }.getOrNull()?.let { words(it, unmetered) }
        } else if (Build.VERSION.SDK_INT >= 35) {
            runCatching { listOf(scheduler.getPendingJobReason(id)) }.getOrNull()?.let { words(it, unmetered) }
        } else null
        return HeldBack(st.due, runAt, missing ?: guessMissing(plan))
    }

    private fun words(reasons: List<Int>, unmetered: Boolean): List<String> = reasons.mapNotNull {
        when (it) {
            JobScheduler.PENDING_JOB_REASON_CONSTRAINT_CHARGING -> "charging"
            JobScheduler.PENDING_JOB_REASON_CONSTRAINT_DEVICE_IDLE -> "phone not in use"
            JobScheduler.PENDING_JOB_REASON_CONSTRAINT_CONNECTIVITY -> if (unmetered) "Wi-Fi" else "a network"
            JobScheduler.PENDING_JOB_REASON_CONSTRAINT_BATTERY_NOT_LOW -> "battery not low"
            JobScheduler.PENDING_JOB_REASON_CONSTRAINT_STORAGE_NOT_LOW -> "storage not low"
            JobScheduler.PENDING_JOB_REASON_BACKGROUND_RESTRICTION -> "background use allowed"
            JobScheduler.PENDING_JOB_REASON_APP_STANDBY, JobScheduler.PENDING_JOB_REASON_QUOTA,
            JobScheduler.PENDING_JOB_REASON_JOB_SCHEDULER_OPTIMIZATION, JobScheduler.PENDING_JOB_REASON_DEVICE_STATE -> "Android to allow it"
            else -> null
        }
    }.distinct()

    /** Before Android 15: the plan's conditions that don't hold right now, as far as we can tell. */
    private fun guessMissing(plan: BackupPlan): List<String> = buildList {
        val c = plan.conditions
        if (c.charging && context.getSystemService(android.os.BatteryManager::class.java)?.isCharging != true) add("charging")
        if (c.idle && context.getSystemService(android.os.PowerManager::class.java)?.isInteractive == true) add("phone not in use")
    }

    fun cancel(planId: String) {
        val id = jobId(planId)
        js?.cancel(id)
        store.loadState(planId).let { if (it.waitingReason != null || it.swiftSince != 0L) store.saveState(planId, it.copy(waitingReason = null, swiftSince = 0)) }
    }

    /** Makes sure every plan that should have a job has one (the job list can be lost on a reinstall or by hand). */
    fun ensureAll(plans: List<BackupPlan>) {
        val scheduler = js ?: return
        for (p in plans) {
            val wanted = p.enabled && p.schedule.kind != ScheduleKind.Manual
            val id = jobId(p.id)
            val pending = scheduler.getPendingJob(id) != null
            if (!wanted && pending) cancel(p.id)
            else if (wanted && !pending) scheduleNext(p)
            else if (wanted) DiagLog.i(TAG, "${p.name}: job $id already pending")
        }
    }

    private fun schedule(plan: BackupPlan, due: Long, deadline: Long, reason: String?, runAt: Long = due) {
        val scheduler = js ?: return
        val id = jobId(plan.id)
        val c = plan.conditions
        // A download's far side is its sources; its destination is the phone.
        val remote = if (plan.direction == PlanDirection.Download) plan.sources.folders.any { fileSystems.find(it.fsId)?.isRemote ?: true }
        else fileSystems.find(plan.destination?.fsId.orEmpty())?.isRemote ?: true
        val b = JobInfo.Builder(id, ComponentName(context, BackupJobService::class.java))
            .setMinimumLatency((runAt - System.currentTimeMillis()).coerceAtLeast(0))
            .setPersisted(true)
            .setExtras(PersistableBundle().apply {
                putString(BackupJobService.EXTRA_PLAN, plan.id)
                putLong(BackupJobService.EXTRA_DUE, due)
                putLong(BackupJobService.EXTRA_DEADLINE, deadline)
            })
        if (c.charging) b.setRequiresCharging(true)
        if (c.batteryNotLow) b.setRequiresBatteryNotLow(true)
        if (c.idle) b.setRequiresDeviceIdle(true)
        b.setRequiredNetworkType(
            when {
                !remote -> JobInfo.NETWORK_TYPE_NONE
                c.network == NetworkRule.Any -> JobInfo.NETWORK_TYPE_ANY
                else -> JobInfo.NETWORK_TYPE_UNMETERED
            },
        )
        val result = try { scheduler.schedule(b.build()) } catch (e: Exception) { DiagLog.w(TAG, "schedule failed", e); JobScheduler.RESULT_FAILURE }
        store.loadState(plan.id).let { store.saveState(plan.id, it.copy(jobId = id, due = due, deadline = deadline, waitingReason = reason, swiftSince = if (reason == null) 0 else it.swiftSince, runAt = runAt)) }
        DiagLog.i(TAG, "${plan.name}: job $id ${if (result == JobScheduler.RESULT_SUCCESS) "scheduled" else "NOT scheduled"} " +
            "for ${java.util.Date(runAt)} (due ${java.util.Date(due)}${reason?.let { ", $it" } ?: ""})")
    }

    companion object {
        private const val TAG = "TFBackup"
        /** IndexJobService uses 4201; backups take 5000 up. */
        private const val BASE = 5000
        private const val RANGE = 20000

        /** When waiting for conditions ends: the next due time with catch-up, else the window after the due time. */
        fun deadlineFor(plan: BackupPlan, due: Long): Long =
            if (plan.schedule.catchUp) plan.schedule.nextAfter(due) ?: (due + 24 * 60 * 60_000L)
            else due + BackupRules.WINDOW_MS
    }
}
