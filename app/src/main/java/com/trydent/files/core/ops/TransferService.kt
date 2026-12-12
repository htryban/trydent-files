package com.trydent.files.core.ops

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.trydent.files.TrydentApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/**
 * Keeps the process in the foreground (type dataSync) while an [OperationsManager] job runs, so
 * Android doesn't freeze it and the server connection stays open, and shows the progress notification.
 * The work stays in [OperationsManager]; this only keeps it alive and the notification current.
 */
class TransferService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var watching: Job? = null
    private var wake: PowerManager.WakeLock? = null

    private fun ops() = (application as TrydentApp).container.ops

    override fun onBind(intent: Intent?): IBinder? = null

    /** Restart after a kill if a journaled job runs (see [OperationsManager.journaledRunning]). */
    private fun stickiness(ops: OperationsManager) = if (ops.journaledRunning) START_STICKY else START_NOT_STICKY

    private fun startForeground(ops: OperationsManager, note: String? = null) {
        ServiceCompat.startForeground(
            this, TransferNotifications.ID_RUNNING,
            TransferNotifications.progress(this, ops.progress.value, cancelIntent(this), note),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val ops = ops()
        if (intent?.action == ACTION_CANCEL) { ops.cancel(); return START_NOT_STICKY }
        if (intent?.action == ACTION_TAILSCALE) { com.trydent.files.core.net.Tailscale.connect(); return stickiness(ops) }
        if (intent == null) {
            // Android restarted the service after the process was killed.
            Log.i(TAG, "restarted by Android with no intent")
            try {
                startForeground(ops, "Continuing after Android stopped the app")
            } catch (e: Exception) {
                // Not allowed from here (the app isn't exempt from battery restrictions): the job stays interrupted
                // and the "didn't finish" notification stays.
                Log.w(TAG, "restart: startForeground refused (${e.message}); leaving the job interrupted")
                stopSelf()
                return START_NOT_STICKY
            }
            scope.launch {
                if (ops.autoContinue()) watch(ops) else { Log.i(TAG, "restart: nothing to continue, stopping"); stopClean() }
            }
            return START_STICKY
        }
        try {
            startForeground(ops)
        } catch (e: Exception) {
            // The system refused: the job still runs while the process lives.
            Log.w(TAG, "startForeground failed: ${e.message}")
        }
        // Started as a foreground service, it must call startForeground even when the job already ended,
        // or Android stops the app; it then stops at once.
        if (!ops.running.value) { stopClean(); return START_NOT_STICKY }
        watch(ops)
        return stickiness(ops)
    }

    @OptIn(FlowPreview::class)
    private fun watch(ops: OperationsManager) {
        acquireWake()
        watching?.cancel()
        watching = scope.launch {
            launch {
                // At most one notification update every 2 s. Tailscale's state counts as a change too: a waiting
                // job's progress stands still, and its "Connect Tailscale" button depends on that state.
                kotlinx.coroutines.flow.combine(ops.progress, com.trydent.files.core.net.Tailscale.state) { p, _ -> p }
                    .sample(2_000).collect { p ->
                    if (p == null) return@collect
                    val n = TransferNotifications.progress(this@TransferService, p, cancelIntent(this@TransferService))
                    runCatching {
                        if (NotificationManagerCompat.from(this@TransferService).areNotificationsEnabled())
                            getSystemService(android.app.NotificationManager::class.java).notify(TransferNotifications.ID_RUNNING, n)
                    }
                }
            }
            ops.running.first { !it }
            stopClean()
        }
    }

    /** Android 15 caps dataSync services at 6 hours a day: stop the job cleanly. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "foreground service time limit reached")
        ops().cancel("Stopped: Android's time limit for background transfers was reached")
        scope.launch { kotlinx.coroutines.withTimeoutOrNull(4_000) { ops().running.first { !it } }; stopClean() }
    }

    override fun onDestroy() {
        scope.cancel()
        releaseWake()
        super.onDestroy()
    }

    private fun acquireWake() {
        if (wake?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java) ?: return
        // The timeout is only a safety net; the lock is released when the job ends.
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TrydentFiles:transfer").apply {
            setReferenceCounted(false)
            acquire(6 * 60 * 60_000L)
        }
    }

    private fun releaseWake() {
        runCatching { wake?.takeIf { it.isHeld }?.release() }
        wake = null
    }

    private fun stopClean() {
        releaseWake()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        private const val TAG = "TFTransfer"
        private const val ACTION_CANCEL = "com.trydent.files.transfer.CANCEL"
        private const val ACTION_TAILSCALE = "com.trydent.files.transfer.TAILSCALE"

        /** The waiting notification's "Connect Tailscale" button; the service is already running then. */
        fun tailscaleIntent(context: Context): PendingIntent =
            PendingIntent.getService(
                context, 1,
                Intent(context, TransferService::class.java).setAction(ACTION_TAILSCALE),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, TransferService::class.java))
        }

        private fun cancelIntent(context: Context): PendingIntent =
            PendingIntent.getService(
                context, 0,
                Intent(context, TransferService::class.java).setAction(ACTION_CANCEL),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
    }
}
