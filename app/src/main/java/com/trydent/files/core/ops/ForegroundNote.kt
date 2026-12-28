package com.trydent.files.core.ops

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat

/**
 * The progress notification of a foreground service. Updates come from another thread than the stop, and one
 * posted just after the service left the foreground would stay in the shade with nothing behind it. So updates
 * and the stop take turns here, and an update after the stop is dropped.
 */
class ForegroundNote(private val service: Service, private val id: Int) {
    private var showing = false

    /** Puts the service in the foreground; throws if the system refuses (updates still show then). */
    fun start(n: Notification, type: Int) = synchronized(this) {
        showing = true
        ServiceCompat.startForeground(service, id, n, type)
    }

    fun update(n: Notification) = synchronized(this) {
        if (!showing) return@synchronized
        runCatching {
            if (NotificationManagerCompat.from(service).areNotificationsEnabled())
                service.getSystemService(NotificationManager::class.java).notify(id, n)
        }
        Unit
    }

    fun stop() = synchronized(this) {
        showing = false
        ServiceCompat.stopForeground(service, ServiceCompat.STOP_FOREGROUND_REMOVE)
        // Also when it was never (or is no longer) tied to the foreground state, which the line above leaves alone.
        NotificationManagerCompat.from(service).cancel(id)
    }
}
