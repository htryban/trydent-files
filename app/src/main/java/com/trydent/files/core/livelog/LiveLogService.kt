package com.trydent.files.core.livelog

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.trydent.files.MainActivity
import com.trydent.files.R
import com.trydent.files.TrydentApp
import com.trydent.files.core.ops.TransferNotifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import java.text.NumberFormat

/**
 * Keeps the process alive while logs are being collected (foreground type specialUse: dataSync has a daily
 * time limit and this can run for days), with an ongoing notification that has a Stop button.
 * The collecting itself is [LiveLogRepository]; this only follows its state.
 */
class LiveLogService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching = false

    private fun repo() = (application as TrydentApp).container.liveLogs

    override fun onBind(intent: Intent?): IBinder? = null

    @OptIn(FlowPreview::class)
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val repo = repo()
        if (intent?.action == ACTION_STOP) {
            repo.stop()
            if (repo.state.value.phase == LogPhase.Idle) stopSelf(startId)
            return START_NOT_STICKY
        }
        // Started with nothing to collect (the process was recreated): nothing to keep alive.
        if (repo.state.value.phase == LogPhase.Idle) { stopSelf(startId); return START_NOT_STICKY }
        try {
            ServiceCompat.startForeground(this, ID, notification(this, repo.state.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } catch (e: Exception) {
            com.trydent.files.core.diag.DiagLog.w(TAG, "startForeground failed: ${e.message}")
        }
        if (!watching) {
            watching = true
            scope.launch {
                repo.state.sample(1000).collect { s ->
                    if (s.phase == LogPhase.Idle) { ServiceCompat.stopForeground(this@LiveLogService, ServiceCompat.STOP_FOREGROUND_REMOVE); stopSelf(); return@collect }
                    runCatching { getSystemService(NotificationManager::class.java).notify(ID, notification(this@LiveLogService, s)) }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "LiveLogService"
        const val ACTION_START = "com.trydent.files.livelog.START"
        const val ACTION_STOP = "com.trydent.files.livelog.STOP"
        const val EXTRA_OPEN = "open_live_logs"
        private const val CHANNEL = "live_logs"
        private const val ID = 4701

        private fun notification(context: Context, s: LiveLogState): android.app.Notification {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(TransferNotifications.quietChannel(CHANNEL, "Live logs", "While logs are being collected"))
            }
            val open = PendingIntent.getActivity(
                context, 0,
                Intent(context, MainActivity::class.java).putExtra(EXTRA_OPEN, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val stop = PendingIntent.getService(
                context, 1, Intent(context, LiveLogService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val scopeText = s.scopeLabel.ifEmpty { "Everything" }
            return NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notify_app)
                .setContentTitle("Collecting logs · ${NumberFormat.getIntegerInstance().format(s.lines)} lines · $scopeText")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setContentIntent(open)
                .addAction(0, "Stop", stop)
                .build()
        }
    }
}
