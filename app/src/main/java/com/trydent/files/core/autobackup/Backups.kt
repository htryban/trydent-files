package com.trydent.files.core.autobackup

import android.content.Intent
import kotlinx.coroutines.flow.StateFlow

/**
 * Scheduled backups, as the screens see them. [BackupManager] is the one implementation
 * (AppContainer.backups).
 */
interface Backups {
    /** Every plan, in the order they were made. */
    val plans: StateFlow<List<BackupPlan>>
    /** Live state per plan id: what it's doing, its last run, when it's next due. */
    val status: StateFlow<Map<String, PlanStatus>>
    val environment: StateFlow<BackupEnvironment>

    /** A new, unsaved plan with a fresh id, filled in from [template]. */
    fun newPlan(template: BackupTemplate): BackupPlan

    /** Adds or replaces the plan (by id) and reschedules it. */
    suspend fun save(plan: BackupPlan)

    /** Removes the plan, its schedule, history and change records. The backed-up files stay. */
    suspend fun delete(id: String)

    /** Starts the plan now, ignoring its schedule and conditions. */
    fun runNow(id: String)

    /** Stops a running plan. A waiting one skips this run, like [skip]. */
    fun cancel(id: String)

    /**
     * Skips a run: the one that is due and held back (waiting for its conditions or retrying), else the
     * next one; either way the plan carries on at the run after it.
     */
    fun skip(id: String)

    /** Takes back a [skip] of a coming run. */
    fun unskip(id: String)

    /** The plan's job when its time has come but its conditions don't hold yet, and what it waits for; else null. */
    suspend fun heldBack(id: String): HeldBack?

    /** The plan's past runs, newest first. */
    suspend fun runs(id: String): List<BackupRun>

    /** Reads [environment] again (after the user comes back from a system settings page). */
    fun refreshEnvironment()

    /** With root: exempts the app from battery optimization. False if it couldn't. */
    suspend fun allowBackgroundWithRoot(): Boolean

    /** Without root: the system dialog that asks to exempt the app from battery optimization. */
    fun allowBackgroundIntent(): Intent

    /** Wi-Fi networks saved on the phone (needs root; empty otherwise). */
    suspend fun savedWifi(): List<String>

    /**
     * The Wi-Fi the phone is on now, without quotes, or null. Without root this needs the location
     * permission (Android hides Wi-Fi names otherwise).
     */
    suspend fun currentWifi(): String?

    /** Where [source] goes inside the plan's destination, relative to it (for showing the layout). */
    fun destinationPathFor(source: com.trydent.files.core.vfs.FsLocation): String

    /** Where each of [plan]'s chosen folders goes inside the destination ("" for straight into it), as its next run does. */
    fun folderLayout(plan: BackupPlan): List<String>
}
