package com.trydent.files.core.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import com.trydent.files.TrydentApp

/** Gets the installer's verdict for an update session (not exported: only our PendingIntent reaches it). */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val updater = (context.applicationContext as? TrydentApp)?.container?.updater ?: return
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                if (confirm != null) {
                    updater.awaitConfirmation(intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1), confirm)
                }
            }
            // The app is replaced and restarted; nothing to do.
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED -> updater.installFailed("The install was cancelled")
            PackageInstaller.STATUS_FAILURE_STORAGE -> updater.installFailed("There isn't enough storage to install the update")
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                updater.installFailed("The system couldn't install the update" + (msg?.let { ": $it" } ?: ""))
            }
        }
    }

    companion object {
        const val ACTION = "com.trydent.files.UPDATE_INSTALL_RESULT"
    }
}
