package com.trydent.files.core.autobackup

import com.trydent.files.core.diag.DiagLog
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.trydent.files.TrydentApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Runs backups in the foreground (type dataSync), with a progress notification and a Cancel action.
 * The work is [BackupManager.execute]; this only keeps the process alive and the notification current.
 */
class BackupService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val jobs = HashMap<String, Job>()
    private var current: String? = null
    private var observing = false

    private fun manager() = (application as TrydentApp).container.backups as BackupManager

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val planId = intent?.getStringExtra(EXTRA_PLAN)
        val m = manager()
        if (intent?.action == ACTION_CANCEL) {
            if (planId != null) m.cancel(planId)
            // Started only to deliver the cancel: nothing to keep alive if nothing runs here.
            if (synchronized(jobs) { jobs.isEmpty() }) stopSelf(startId)
            return START_NOT_STICKY
        }
        if (planId == null) { stopSelf(startId); return START_NOT_STICKY }
        val plan = m.plan(planId)
        val name = plan?.name ?: "Backup"
        current = planId
        try {
            startAsForeground(planId, name, PlanActivity.Idle)
        } catch (e: Exception) {
            // The system refused (not allowed to start from the background): the run still goes on while the process lives.
            DiagLog.w(TAG, "startForeground failed: ${e.message}")
        }
        val trigger = runCatching { RunTrigger.valueOf(intent.getStringExtra(EXTRA_TRIGGER).orEmpty()) }.getOrDefault(RunTrigger.Manual)
        val due = intent.getLongExtra(EXTRA_DUE, 0).takeIf { it > 0 }
        observe()
        // This plan runs here already: a second start must not take its place (its end would stop the service mid-run).
        if (synchronized(jobs) { jobs[planId]?.isActive == true }) return START_NOT_STICKY
        lateinit var job: Job
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                m.execute(planId, trigger, due)
            } finally {
                val empty = synchronized(jobs) { jobs.remove(planId, job); jobs.isEmpty() }
                if (empty) stopSelfClean()
            }
        }
        synchronized(jobs) { jobs[planId] = job }
        job.start()
        return START_NOT_STICKY
    }

    /** Android 15 caps dataSync services at 6 hours a day: stop the run cleanly, the next one carries on. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        DiagLog.w(TAG, "foreground service time limit reached")
        val running = synchronized(jobs) { jobs.values.toList() }
        running.forEach { it.cancel(BackupStopped("Android's time limit; it carries on next time")) }
        scope.launch {
            withTimeoutOrNull(4_000) { joinAll(*running.toTypedArray()) }
            stopSelfClean()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    @OptIn(FlowPreview::class)
    private fun observe() {
        if (observing) return
        observing = true
        val m = manager()
        scope.launch {
            // At most one notification update a second.
            m.status.sample(1_000).collect { all ->
                // Show the plan doing the work, not one queued behind it ("Waiting for Phone Contents").
                val ids = synchronized(jobs) { jobs.keys.toList() }
                val id = ids.minByOrNull { rank(all[it]?.activity) } ?: current ?: return@collect
                val plan = m.plan(id) ?: return@collect
                val activity = all[id]?.activity ?: PlanActivity.Idle
                val n = BackupNotifications.progress(this@BackupService, id, plan.name, m.destinationLabel(plan), activity,
                    plan.direction == PlanDirection.Download, others = (ids.size - 1).coerceAtLeast(0))
                runCatching {
                    if (NotificationManagerCompat.from(this@BackupService).areNotificationsEnabled())
                        getSystemService(android.app.NotificationManager::class.java).notify(BackupNotifications.ID_RUNNING, n)
                }
            }
        }
    }

    /** Working plans first, then waiting ones, then those not started yet. */
    private fun rank(a: PlanActivity?): Int = when (a) {
        is PlanActivity.Copying, is PlanActivity.Scanning, is PlanActivity.Preparing -> 0
        is PlanActivity.Waiting -> 1
        else -> 2
    }

    private fun startAsForeground(planId: String?, name: String, activity: PlanActivity) {
        val m = manager()
        val plan = planId?.let { m.plan(it) }
        val n = BackupNotifications.progress(this, planId ?: "", name, plan?.let { m.destinationLabel(it) } ?: "the destination", activity, plan?.direction == PlanDirection.Download)
        ServiceCompat.startForeground(this, BackupNotifications.ID_RUNNING, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    private fun stopSelfClean() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        private const val TAG = "TFBackup"
        const val ACTION_CANCEL = "com.trydent.files.backup.CANCEL"
        const val EXTRA_PLAN = "plan"
        const val EXTRA_TRIGGER = "trigger"
        const val EXTRA_DUE = "due"

        fun intent(context: Context, planId: String, trigger: RunTrigger, due: Long?): Intent =
            Intent(context, BackupService::class.java)
                .putExtra(EXTRA_PLAN, planId)
                .putExtra(EXTRA_TRIGGER, trigger.name)
                .putExtra(EXTRA_DUE, due ?: 0L)
    }
}
