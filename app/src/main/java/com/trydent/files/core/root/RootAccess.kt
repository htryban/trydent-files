package com.trydent.files.core.root

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.trydent.files.core.ops.OperationsManager
import com.trydent.files.core.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed interface RootDialog {
    /** Root was refused and no manager app could be found. */
    data object ManagerNotFound : RootDialog
    /** Pick the manager by package name. [openAfter]: came from Grant, so open it once linked. */
    data class Link(val openAfter: Boolean) : RootDialog
}

/**
 * The user-facing root flow: request root; if it's refused, open the root manager so the app can
 * be allowed there; if no manager can be found, explain and offer to link one by package name.
 * Linking is optional: allowing the app by hand and coming back works too.
 */
class RootAccess(
    private val context: Context,
    val root: RootManager,
    private val settings: SettingsRepository,
    private val ops: OperationsManager,
    private val scope: CoroutineScope,
) {
    val finder = ManagerFinder(context)

    private val _manager = MutableStateFlow<ManagerApp?>(null)
    /** The root manager app, if found or linked. */
    val manager: StateFlow<ManagerApp?> = _manager.asStateFlow()

    private val _dialog = MutableStateFlow<RootDialog?>(null)
    val dialog: StateFlow<RootDialog?> = _dialog.asStateFlow()

    private val _busy = MutableStateFlow(false)
    /** A grant attempt is running. */
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** The user left to allow the app in their manager: check again when they come back. */
    @Volatile private var recheckOnResume = false
    private val findLock = Mutex()

    fun showDialog(d: RootDialog?) { _dialog.value = d }

    /** Looks for the manager again (linked package first). Scans APKs, so it takes a moment. */
    suspend fun refreshManager(): ManagerApp? = findLock.withLock {
        withContext(Dispatchers.IO) {
            val linked = settings.load().linkedManager
            val found = finder.find(linked)
                ?: root.magiskRequester()?.let { finder.app(it, ManagerSource.Detected) }
            _manager.value = found
            found
        }
    }

    /** Ask for root and remember a grant, so later launches reconnect without asking. */
    suspend fun requestRoot(): RootState = root.request().also {
        settings.setRootEnabled(it is RootState.Granted)
    }

    fun grant(): Job = scope.launch {
        if (_busy.value) return@launch
        _busy.value = true
        try {
            if (requestRoot() is RootState.Granted) {
                ops.message("Root access granted")
                return@launch
            }
            val m = refreshManager()
            // Whatever happens next, the user may go and allow the app by hand.
            recheckOnResume = true
            if (m != null && launch(m)) {
                ops.message("Allow Trydent Files in ${m.label}, then come back")
            } else {
                _dialog.value = RootDialog.ManagerNotFound
            }
        } finally {
            _busy.value = false
        }
    }

    /** Opens the manager, or the link picker if there's none. */
    fun openManager() {
        val m = _manager.value
        if (m == null || !launch(m)) _dialog.value = RootDialog.Link(openAfter = false)
    }

    fun link(pkg: String, openAfter: Boolean) = scope.launch {
        settings.setLinkedManager(pkg)
        val m = refreshManager()
        _dialog.value = null
        if (m == null) return@launch
        ops.message("Linked ${m.label}")
        if (openAfter && root.state.value !is RootState.Granted && launch(m)) recheckOnResume = true
    }

    fun unlink() = scope.launch {
        settings.setLinkedManager(null)
        refreshManager()
        _dialog.value = null
        ops.message("Manager link removed")
    }

    /** Call when the app comes back to the foreground. */
    fun onResume() {
        if (!recheckOnResume) return
        recheckOnResume = false
        scope.launch {
            if (root.state.value is RootState.Granted) return@launch
            if (requestRoot() is RootState.Granted) {
                _dialog.value = null
                ops.message("Root access granted")
            }
        }
    }

    private fun launch(m: ManagerApp): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(m.pkg)
            ?: Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${m.pkg}"))
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { context.startActivity(intent) }.isSuccess
    }
}
