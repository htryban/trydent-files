package com.trydent.files.core.search

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.trydent.files.TrydentApp
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

/** Keeps the search index fresh in the background, so the first search after a while is still instant. */
class IndexJobService : JobService() {
    private var job: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val c = (application as TrydentApp).container
        job = c.scope.launch {
            try {
                c.index.refresh(maxAgeMs = 30 * 60_000L)
                // Out of reach (away from home), it keeps the index it has.
                c.index.refreshNetwork(maxAgeMs = FileIndex.NET_SEARCH_AGE).joinAll()
            } finally { jobFinished(params, false) }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        job?.cancel()
        return true
    }

    companion object {
        private const val ID = 4201

        fun schedule(context: Context, on: Boolean) {
            val js = context.getSystemService(JobScheduler::class.java) ?: return
            if (!on) { js.cancel(ID); return }
            if (js.getPendingJob(ID) != null) return
            js.schedule(
                JobInfo.Builder(ID, ComponentName(context, IndexJobService::class.java))
                    .setPeriodic(6 * 60 * 60_000L)
                    .setRequiresBatteryNotLow(true)
                    .build(),
            )
        }
    }
}
