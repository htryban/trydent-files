package com.trydent.files.core.ops

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.trydent.files.TrydentApp

/**
 * After an update or a reboot: starting the process builds the container, whose operations manager
 * looks for a job that was cut off and posts its notification. Nothing else to do here.
 */
class OpsCheckReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as TrydentApp).container
    }
}
