package com.trydent.files.core.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.trydent.files.BuildConfig
import com.trydent.files.core.ops.OperationsManager
import com.trydent.files.core.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * In-app updates from GitHub Releases. One per process, so a download goes on while the user
 * is on other screens; Home's banner and Settings › About both just show [state].
 */
class Updater(
    context: Context,
    private val settings: SettingsRepository,
    private val ops: OperationsManager,
    private val scope: CoroutineScope,
    /** Whether a backup is running now (installing would cut it off too). */
    private val backupRunning: () -> Boolean = { false },
) {
    private val context = context.applicationContext
    private val store = UpdateStore(context)
    private val installer = UpdateInstaller(context)
    private val _state = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private var source: String? = null
    private var work: Job? = null
    private var checking: Job? = null

    /** On cold start: load what was stored, confirm a finished update, and check a few seconds later if it's due. */
    fun start() {
        scope.launch {
            val saved = store.load()
            source = saved.source.takeIf { BuildConfig.DEBUG }
            val current = BuildConfig.VERSION_NAME
            // A newer version had been offered and we're now running it (or later): say so once.
            val offer = saved.offer
            val justUpdated = saved.lastRun != null && offer != null &&
                Version.parse(saved.lastRun) < Version.parse(current) && Version.parse(offer.version) <= Version.parse(current)
            val stillNewer = offer?.takeIf { Version.parse(it.version) > Version.parse(current) }
            // After an update the stored offer stays until the notice has been shown.
            if (offer != null && stillNewer == null && !justUpdated) store.clearOffer()
            store.setLastRun(current)
            _state.update { it.copy(offer = stillNewer, skippedTag = saved.skippedTag, checkedAt = saved.checkedAt, loaded = true, justUpdated = current.takeIf { justUpdated }) }
            // Not at once: the first screen comes first.
            delay(3_000)
            val s = settings.load()
            if (s.autoUpdateCheck && System.currentTimeMillis() - saved.checkedAt >= CHECK_EVERY_MS) check(manual = false)
        }
    }

    /**
     * Home calls this when it's on screen: shows "Updated to X" once (the process may have started
     * in the background after a self-update, with no UI to catch it) and clears the stored offer.
     */
    fun consumeJustUpdated() {
        val v = _state.value.justUpdated ?: return
        _state.update { it.copy(justUpdated = null) }
        scope.launch {
            delay(600) // the done pill's collector starts with the first composition
            store.clearOffer()
            ops.done("Updated to $v")
        }
    }

    /** "Check for updates": always asks, and shows failures. */
    fun checkNow() = check(manual = true)

    private fun check(manual: Boolean) {
        if (checking?.isActive == true || _state.value.install.busy) return
        checking = scope.launch {
            if (manual) _state.update { it.copy(check = CheckPhase.Checking) }
            val prereleases = settings.load().updatePrereleases
            runCatching { withContext(Dispatchers.IO) { UpdateChecker.newest(source, prereleases) } }
                .onSuccess { offer ->
                    val now = System.currentTimeMillis()
                    store.saveCheck(offer, now)
                    _state.update { it.copy(offer = offer, checkedAt = now, check = CheckPhase.Idle) }
                }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    _state.update { it.copy(check = if (manual) CheckPhase.Failed(friendly(e)) else CheckPhase.Idle) }
                }
        }
    }

    private fun friendly(e: Throwable) = when (e) {
        is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException -> "Couldn't reach GitHub. Check your connection"
        else -> e.message ?: "The check failed"
    }

    fun skip() {
        val tag = _state.value.offer?.tag ?: return
        _state.update { it.copy(skippedTag = tag, install = InstallPhase.Idle) }
        scope.launch { store.setSkipped(tag) }
    }

    /** Downloads, verifies and installs the offered version. */
    fun install() {
        val offer = _state.value.offer ?: return
        // Installing restarts the app and would cut a running transfer or backup off.
        blocker()?.let { ops.message(it); return }
        // Checked and marked busy before the coroutine starts, so a double tap (or a resume racing a tap)
        // can't start a second download and install session for the same APK.
        if (_state.value.install.busy || work?.isActive == true) return
        _state.update { it.copy(install = InstallPhase.Downloading(0, offer.size)) }
        work = scope.launch { run(offer) }
    }

    private suspend fun run(offer: UpdateOffer) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            _state.update { it.copy(install = InstallPhase.NeedsPermission) }
            return
        }
        try {
            _state.update { it.copy(install = InstallPhase.Downloading(0, offer.size)) }
            val apk = installer.download(offer) { done, total ->
                _state.update { s -> if (s.install is InstallPhase.Downloading) s.copy(install = InstallPhase.Downloading(done, total)) else s }
            }
            _state.update { it.copy(install = InstallPhase.Verifying) }
            installer.verify(apk)
            // Something may have started while the APK downloaded.
            blocker()?.let { installFailed(it); return }
            _state.update { it.copy(install = InstallPhase.Installing) }
            installer.commit(apk)
        } catch (e: CancellationException) {
            _state.update { it.copy(install = InstallPhase.Idle) }
            throw e
        } catch (e: UpdateException) {
            installFailed(e.message ?: "The update failed")
        } catch (e: Exception) {
            installFailed("Couldn't install the update: ${friendly(e)}")
        }
    }

    /** Stops a download, or dismisses the permission explanation or an error. */
    fun cancel() {
        (_state.value.install as? InstallPhase.AwaitingConfirm)?.let { a ->
            runCatching { context.packageManager.packageInstaller.abandonSession(a.sessionId) }
            confirmIntent = null
        }
        work?.cancel()
        _state.update { it.copy(install = InstallPhase.Idle) }
    }

    private var confirmIntent: Intent? = null

    /** The installer wants the user's OK: show its dialog, and keep the intent so it can be shown again. */
    fun awaitConfirmation(sessionId: Int, intent: Intent) {
        confirmIntent = intent
        _state.update { it.copy(install = InstallPhase.AwaitingConfirm(sessionId)) }
        showPrompt()
    }

    /** Starts the system's confirm dialog again (it can get lost, e.g. behind the lock screen). */
    fun showPrompt() {
        val i = confirmIntent ?: return
        runCatching { context.startActivity(Intent(i).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { installFailed("Couldn't open the installer: ${it.message}") }
    }

    /** Why the update can't be installed right now, or null. */
    private fun blocker(): String? = when {
        ops.running.value -> "Finish or cancel the transfer first, then update"
        backupRunning() -> "Wait for the backup to finish, or stop it, then update"
        else -> null
    }

    fun installFailed(message: String) = _state.update { it.copy(install = InstallPhase.Failed(message)) }

    /** Opens the system page where this app can be allowed to install apps. */
    fun openInstallPermission() {
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /** Screens call this when they come back to the front: continues once the install permission was granted. */
    fun onResume() {
        val phase = _state.value.install
        if (phase is InstallPhase.NeedsPermission && context.packageManager.canRequestPackageInstalls()) install()
        // The session is gone (cancelled or killed elsewhere): back to the offer.
        if (phase is InstallPhase.AwaitingConfirm && context.packageManager.packageInstaller.getSessionInfo(phase.sessionId) == null) {
            confirmIntent = null
            _state.update { it.copy(install = InstallPhase.Idle) }
        }
    }

    /** Debug hook: use [url] instead of the GitHub API (null or empty: back to GitHub). */
    fun setDebugSource(url: String?) {
        if (!BuildConfig.DEBUG) return
        source = url?.takeIf { it.isNotBlank() }
        scope.launch { store.setSource(source) }
    }

    private companion object {
        const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L
    }
}
