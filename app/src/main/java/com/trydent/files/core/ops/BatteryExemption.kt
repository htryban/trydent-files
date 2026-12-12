package com.trydent.files.core.ops

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

/**
 * Battery optimisation: some phones' battery managers (Motorola's BatteryCare, for one) stop apps whose
 * foreground services drain a lot, unless the app is on the "Unrestricted" list. This asks for that.
 */
object BatteryExemption {
    private const val PREFS = "battery_prompt"
    private const val KEY_DECLINES = "battery_prompt_declines"
    private const val MAX_DECLINES = 2

    fun isExempt(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true

    /** Android's one-tap dialog. */
    fun request(context: Context) {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure { openSettings(context) }
    }

    /** The battery optimisation list, or this app's details page when the list can't be opened. */
    fun openSettings(context: Context) {
        val tries = listOf(
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
        )
        for (i in tries) if (runCatching { context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    }

    fun declines(context: Context): Int = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_DECLINES, 0)

    fun addDecline(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_DECLINES, declines(context) + 1).apply()
    }

    /** Ask only when not exempt and the user hasn't said "Not now" twice. */
    fun shouldAsk(context: Context): Boolean = !isExempt(context) && declines(context) < MAX_DECLINES
}
