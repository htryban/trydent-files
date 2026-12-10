package com.trydent.files.core.ops

import android.app.Activity
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.trydent.files.MainActivity
import com.trydent.files.R
import com.trydent.files.core.util.Format
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/** The progress notification of a running copy, move, delete or compress job, and its result notification. */
object TransferNotifications {
    private const val CHANNEL = "transfer_progress"
    private const val CHANNEL_DONE = "transfer_results"
    const val ID_RUNNING = 4501
    private const val ID_RESULT = 4502
    private const val ID_INTERRUPTED = 4503

    private val started = AtomicInteger(0)
    /** True while any of our activities is on screen (started, not yet stopped). */
    val appVisible: Boolean get() = started.get() > 0

    /**
     * Default importance with no sound or vibration: low-importance ("silent") notifications are left
     * off the lock screen, where a running transfer should show. The first test builds used "transfers".
     */
    @Volatile private var channelsReady = false

    /** Once per process: called for every progress update, and deleting a channel makes the system cancel-scan the app. */
    fun ensureChannel(context: Context) {
        if (channelsReady) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        channelsReady = true
        if (nm.getNotificationChannel("transfers") != null) nm.deleteNotificationChannel("transfers")
        nm.createNotificationChannel(quietChannel(CHANNEL, "Transfers", "Copies, moves and other file jobs while they run"))
        nm.createNotificationChannel(quietChannel(CHANNEL_DONE, "Finished transfers", "When a file job ends while the app isn't open"))
    }

    fun quietChannel(id: String, name: String, about: String) =
        NotificationChannel(id, name, NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = about
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }

    /** Tracks whether the app is on screen, and posts a result notification for jobs that end while it isn't. */
    fun watch(app: Application, ops: OperationsManager, scope: CoroutineScope) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) { started.incrementAndGet() }
            override fun onActivityStopped(activity: Activity) {
                // Leaving the app with a job running: the service has to be up before Android freezes us.
                // Android still allows this for a few seconds after the app was on screen.
                if (started.updateAndGet { (it - 1).coerceAtLeast(0) } == 0) ops.startService()
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
        scope.launch {
            ops.finished.collect { if (!appVisible) result(app, it) }
        }
    }

    private fun openApp(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    fun progress(context: Context, p: OpProgress?, onCancel: PendingIntent, note: String? = null): Notification {
        ensureChannel(context)
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify_app)
            .setContentTitle(p?.notifyTitle?.ifEmpty { null } ?: p?.title ?: "Working")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            // Android 16: a Live Update, pinned to the lock screen and shown as a chip in the status bar.
            .setRequestPromotedOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(openApp(context))
            .addAction(0, "Cancel", onCancel)
        if (p == null) return b.setContentText(note).setProgress(0, 0, true).build()
        val sizes = if (p.bytesTotal > 0) "${Format.size(p.bytesDone)} of ${Format.size(p.bytesTotal)}"
        else if (p.filesTotal > 0) "${p.filesDone} of ${p.filesTotal}" else ""
        val f = p.fraction
        b.setContentText(p.waiting?.let { it.trimEnd('…') + " · Connection lost" } ?: p.currentName.ifEmpty { sizes.ifEmpty { "Starting" } })
        if (p.waiting != null && com.trydent.files.core.net.Tailscale.state.value == com.trydent.files.core.net.Tailscale.State.Off)
            b.addAction(0, "Connect Tailscale", TransferService.tailscaleIntent(context))
        val sub = listOf(sizes.takeIf { p.currentName.isNotEmpty() }, f?.let { "${(it * 100).toInt()}%" }).filterNotNull()
        if (sub.isNotEmpty()) b.setSubText(sub.joinToString(" · "))
        f?.let { b.setShortCriticalText("${(it * 100).toInt()}%") }
        if (f != null) b.setProgress(1000, (f * 1000).toInt(), false) else b.setProgress(0, 0, true)
        return b.build()
    }

    private fun result(context: Context, r: OpResult) {
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) return
        ensureChannel(context)
        val n = NotificationCompat.Builder(context, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_notify_app)
            .setContentTitle(r.text)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp(context))
            .build()
        try {
            nm.notify(ID_RESULT, n)
        } catch (e: SecurityException) { /* notifications were turned off in the meantime */ }
    }

    /** "A job didn't finish": its title and how far it got, with the buttons the app also shows. */
    fun interrupted(context: Context, job: InterruptedJob) {
        val nm = NotificationManagerCompat.from(context)
        if (!nm.areNotificationsEnabled()) return
        ensureChannel(context)
        fun act(code: Int, action: String?) = PendingIntent.getActivity(
            context, 4503 + code,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .apply { if (action != null) putExtra(MainActivity.EXTRA_OPS_RESUME, action) },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = NotificationCompat.Builder(context, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_notify_app)
            .setContentTitle(job.heading())
            .setContentText(job.howFar())
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(act(0, null))
        if (job.kind == JobKind.Delete) b.addAction(0, "Finish deleting", act(1, "continue"))
        else {
            if (job.canContinue) b.addAction(0, "Continue", act(1, "continue"))
            if (job.canRestart) b.addAction(0, "Start over", act(2, "restart"))
        }
        try {
            nm.notify(ID_INTERRUPTED, b.build())
        } catch (e: SecurityException) { /* notifications were turned off in the meantime */ }
    }

    fun cancelInterrupted(context: Context) {
        NotificationManagerCompat.from(context).cancel(ID_INTERRUPTED)
    }
}
