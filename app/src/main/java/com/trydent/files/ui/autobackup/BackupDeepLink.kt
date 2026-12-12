package com.trydent.files.ui.autobackup

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A backup notification was tapped: MainActivity sets the plan id, AppRoot opens Backups and that
 * plan's history, then clears it. Not debug-only, notifications use it in release builds.
 */
object BackupDeepLink {
    val planId = MutableStateFlow<String?>(null)
}
