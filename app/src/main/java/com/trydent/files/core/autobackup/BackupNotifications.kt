package com.trydent.files.core.autobackup

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.trydent.files.MainActivity
import com.trydent.files.R
import java.text.NumberFormat

/** The progress notification of a running backup, and the result notifications. */
object BackupNotifications {
    private const val CH_RUNNING = "backup_progress"
    private const val CH_RESULTS = "backup_results"
    const val ID_RUNNING = 4301
    private const val ID_RESULT_BASE = 4400

    @Volatile private var channelsReady = false

    /** Once per process (it runs for every progress update). */
    fun ensureChannels(context: Context) {
        if (channelsReady) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        channelsReady = true
        // Quiet but not low importance, so a running backup shows on the lock screen (the first test builds used "backups_running").
        if (nm.getNotificationChannel("backups_running") != null) nm.deleteNotificationChannel("backups_running")
        nm.createNotificationChannel(com.trydent.files.core.ops.TransferNotifications.quietChannel(CH_RUNNING, "Backups running", "Backups and downloads while they run"))
        nm.createNotificationChannel(NotificationChannel(CH_RESULTS, "Backup results", NotificationManager.IMPORTANCE_DEFAULT))
    }

    fun cancelIntent(context: Context, planId: String): PendingIntent =
        PendingIntent.getService(
            context, planId.hashCode(),
            Intent(context, BackupService::class.java).setAction(BackupService.ACTION_CANCEL).putExtra(BackupService.EXTRA_PLAN, planId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private fun openIntent(context: Context, planId: String): PendingIntent =
        PendingIntent.getActivity(
            context, planId.hashCode(),
            Intent(context, MainActivity::class.java)
                .putExtra(BackupRules.EXTRA_OPEN_BACKUP, planId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    fun progress(context: Context, planId: String, name: String, to: String, activity: PlanActivity, download: Boolean = false, others: Int = 0): Notification {
        ensureChannels(context)
        val nf = NumberFormat.getIntegerInstance()
        val b = NotificationCompat.Builder(context, CH_RUNNING)
            .setSmallIcon(R.drawable.ic_notify_app)
            .setContentTitle(name)
            .setSubText((if (download) "From $to" else "To $to") + if (others > 0) " · $others more queued" else "")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setRequestPromotedOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(openIntent(context, planId))
            .addAction(0, "Cancel", cancelIntent(context, planId))
        when (activity) {
            is PlanActivity.Copying -> {
                val size = Formatter.formatFileSize(context, activity.bytesDone) + " of " + Formatter.formatFileSize(context, activity.bytesTotal)
                b.setContentText("${nf.format(activity.filesDone)} of ${nf.format(activity.filesTotal)} files · $size")
                if (activity.bytesTotal > 0) {
                    val permille = (activity.bytesDone * 1000 / activity.bytesTotal).toInt().coerceIn(0, 1000)
                    b.setProgress(1000, permille, false).setShortCriticalText("${permille / 10}%")
                } else if (activity.filesTotal > 0) {
                    b.setProgress(activity.filesTotal, activity.filesDone, false)
                } else b.setProgress(0, 0, true)
            }
            is PlanActivity.Scanning -> {
                b.setContentText(if (activity.filesSeen > 0) "Looking for changes · ${nf.format(activity.filesSeen)} files checked" else "Looking for changes")
                b.setProgress(0, 0, true)
            }
            is PlanActivity.Waiting -> b.setContentText(activity.reason).setProgress(0, 0, true)
            is PlanActivity.Preparing -> b.setContentText(activity.what).setProgress(0, 0, true)
            PlanActivity.Idle -> b.setContentText("Starting").setProgress(0, 0, true)
        }
        return b.build()
    }

    /** Posts the outcome of a run: problems always, success only when the plan asks for it. */
    fun result(context: Context, plan: BackupPlan, run: BackupRun) {
        val dl = plan.direction == PlanDirection.Download
        val noun = if (dl) "Download" else "Backup"
        val text = when (run.result) {
            RunResult.Failed -> "$noun didn't finish: ${run.message ?: "something went wrong"}"
            RunResult.DoneWithErrors -> "$noun finished with ${run.errorCount} problem${if (run.errorCount == 1) "" else "s"}"
            RunResult.Done -> if (plan.options.notifyDone) {
                (if (run.filesCopied == 0) "$noun finished: nothing new"
                else "${if (dl) "Downloaded" else "Backed up"} ${NumberFormat.getIntegerInstance().format(run.filesCopied)} file${if (run.filesCopied == 1) "" else "s"}, " +
                    Formatter.formatFileSize(context, run.bytesCopied)) +
                    (if (run.filesFreed > 0) ". Freed ${Formatter.formatFileSize(context, run.bytesFreed)} on the phone" else "")
            } else null
            RunResult.Retrying -> "$noun hasn't started: ${run.message ?: "the destination didn't answer"}. It keeps trying while its conditions hold."
            RunResult.Cancelled, RunResult.Skipped, RunResult.Retried -> null
        } ?: return
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) return
        ensureChannels(context)
        val n = NotificationCompat.Builder(context, CH_RESULTS)
            .setSmallIcon(R.drawable.ic_notify_app)
            .setContentTitle(plan.name)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(openIntent(context, plan.id))
            .build()
        try {
            nm.notify(ID_RESULT_BASE + (plan.id.hashCode() and 0x3ff), n)
        } catch (e: SecurityException) { /* notifications were turned off in the meantime */ }
    }
}
