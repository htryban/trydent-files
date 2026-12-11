package com.trydent.files.core.autobackup

import com.trydent.files.core.diag.DiagLog
import android.app.job.JobParameters
import android.app.job.JobService
import android.util.Log
import com.trydent.files.TrydentApp
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Runs when a plan is due and its conditions hold; the decisions are in [BackupManager.jobFired]. */
class BackupJobService : JobService() {
    private val running = HashMap<Int, Pair<String, Job>>()

    private fun manager() = (application as TrydentApp).container.backups as BackupManager

    override fun onStartJob(params: JobParameters): Boolean {
        val planId = params.extras.getString(EXTRA_PLAN) ?: return false
        val due = params.extras.getLong(EXTRA_DUE, 0)
        val deadline = params.extras.getLong(EXTRA_DEADLINE, 0)
        val m = manager()
        DiagLog.i(TAG, "job ${params.jobId} started for plan $planId")
        // Started only once it's in [running]: a quick decision would otherwise finish first and never call jobFinished.
        val job = m.scope.launch(start = CoroutineStart.LAZY) {
            try {
                m.jobFired(planId, due, deadline)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                DiagLog.w(TAG, "job ${params.jobId} failed", e)
                m.afterJobFailed(planId, due)
            } finally {
                val stillOurs = synchronized(running) { running.remove(params.jobId) != null }
                if (stillOurs) jobFinished(params, false)
                m.afterJob(planId)
            }
        }
        synchronized(running) { running[params.jobId] = planId to job }
        job.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        val entry = synchronized(running) { running.remove(params.jobId) } ?: return false
        val (planId, job) = entry
        val m = manager()
        DiagLog.i(TAG, "job ${params.jobId} stopped by the system")
        // A run inside the job carries on soon (the change records keep its progress); checks just start over.
        val inline = m.jobStopped(planId)
        job.cancel(BackupStopped("Android stopped the job; it carries on soon"))
        return !inline
    }

    companion object {
        private const val TAG = "TFBackup"
        const val EXTRA_PLAN = "plan"
        const val EXTRA_DUE = "due"
        const val EXTRA_DEADLINE = "deadline"
    }
}
