package com.trydent.files.core.net

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import com.trydent.files.core.diag.DiagLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.net.InetAddress

/**
 * The Tailscale app, driven from here without root: it has an exported receiver (IPNReceiver) that automation
 * apps use to turn its VPN on and off. Tailscale must have been signed in and given its VPN permission once.
 * Tailscale starts on a tap by the user, or through [hold] when a backup or transfer can't reach a connection
 * by its own address and the "Connect Tailscale automatically" setting ([autoAllowed]) is on.
 */
object Tailscale {
    const val PACKAGE = "com.tailscale.ipn"
    private const val RECEIVER = "com.tailscale.ipn.IPNReceiver"
    private const val TAG = "TFTailscale"

    enum class State { NotInstalled, Off, Connecting, On }

    private val _state = MutableStateFlow(State.NotInstalled)
    val state: StateFlow<State> = _state.asStateFlow()

    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var connecting: Job? = null

    /** The "Connect Tailscale automatically" setting; set by the app container. */
    @Volatile var autoAllowed: () -> Boolean = { true }
    /** Backups and transfers holding Tailscale on through [hold]. */
    private val holders = mutableSetOf<String>()
    /**
     * True while Tailscale is on because [hold] turned it on: only then does the last [release] turn it off.
     * Kept in preferences, so a process killed mid-run still turns it off at the next start ([init]).
     */
    private var ours: Boolean
        get() = oursNow
        set(v) {
            if (oursNow == v) return
            oursNow = v
            if (::app.isInitialized) app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_OURS, v).apply()
        }
    @Volatile private var oursNow = false
    private const val PREFS = "tailscale"
    private const val KEY_OURS = "ours"

    /** Tailscale is on because a backup or transfer turned it on (not the user). */
    val heldByUs: Boolean get() = oursNow && state.value == State.On

    /** Called once at app start. */
    fun init(context: Context) {
        app = context.applicationContext
        val cm = app.getSystemService(ConnectivityManager::class.java)
        if (cm != null) runCatching {
            val vpn = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            cm.registerNetworkCallback(vpn, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = refresh()
                override fun onLost(network: Network) = refresh()
                override fun onLinkPropertiesChanged(network: Network, lp: android.net.LinkProperties) = refresh()
            })
        }.onFailure { Log.w(TAG, "no VPN callback", it) }
        oursNow = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_OURS, false)
        refresh()
        // A process that died during a backup or transfer left Tailscale on: nothing holds it now.
        if (oursNow) {
            if (state.value == State.On) { DiagLog.i(TAG, "left on by an earlier run; turning it off"); disconnect() }
            else ours = false
        }
    }

    val installed: Boolean
        get() = runCatching { app.packageManager.getPackageInfo(PACKAGE, 0); true }.getOrDefault(false)

    /** Re-reads whether Tailscale is installed and whether its VPN is up. */
    fun refresh() {
        if (!::app.isInitialized) return
        val next = when {
            !installed -> State.NotInstalled
            tailnetUp() -> State.On
            connecting?.isActive == true -> State.Connecting
            else -> State.Off
        }
        if (next == State.On) connecting?.cancel()
        // Turned off from outside (the Tailscale app, a module) while ours: it's no longer ours to turn off.
        if (_state.value == State.On && next == State.Off && ours) {
            ours = false
            DiagLog.i(TAG, "turned off from outside; no longer ours")
        }
        _state.value = next
    }

    /** Asks Tailscale to connect (the user's tap). [state] goes Connecting, then On, or back to Off after 20 s if it didn't. */
    fun connect() {
        // The user wants it on: a backup finishing later mustn't turn it off.
        ours = false
        startConnect()
    }

    private fun startConnect() {
        if (!::app.isInitialized || !installed) return
        send("com.tailscale.ipn.CONNECT_VPN")
        connecting?.cancel()
        connecting = scope.launch {
            _state.value = State.Connecting
            repeat(40) {
                delay(500)
                if (tailnetUp()) { refresh(); return@launch }
            }
            DiagLog.i(TAG, "Tailscale didn't connect within 20 s")
            connecting = null
            refresh()
        }
    }

    fun disconnect() {
        if (!::app.isInitialized || !installed) return
        ours = false
        connecting?.cancel()
        send("com.tailscale.ipn.DISCONNECT_VPN")
        scope.launch { delay(1_500); refresh() }
    }

    /**
     * For a backup or transfer ([holder], e.g. "backup:<plan id>") that can't reach a connection by its own
     * address: turns Tailscale on when it's off, and waits up to [timeoutMs] for it. True when Tailscale is on
     * and [holder] now holds it; call [release] when done. False (and nothing held) when the setting is off,
     * Tailscale isn't installed, or it didn't come up.
     */
    suspend fun hold(holder: String, timeoutMs: Long = 20_000): Boolean {
        if (!::app.isInitialized || !installed || !autoAllowed()) return false
        synchronized(holders) { holders += holder }
        refresh()
        if (state.value == State.On) { DiagLog.i(TAG, "$holder: Tailscale already on"); return true }
        if (state.value != State.Connecting) {
            DiagLog.i(TAG, "$holder: connecting Tailscale automatically")
            ours = true
            startConnect()
        }
        val up = awaitOn(timeoutMs)
        if (!up) {
            DiagLog.i(TAG, "$holder: Tailscale didn't come up in ${timeoutMs / 1000} s")
            release(holder)
        }
        return up
    }

    /**
     * [holder] is done with Tailscale. The last one out turns it off at once if [hold] turned it on (a timer
     * wouldn't do: Android freezes the app soon after its service ends). Work queued behind a running backup
     * holds Tailscale too ([heldByUs]), so it isn't turned off under it.
     */
    fun release(holder: String) {
        synchronized(holders) {
            if (!holders.remove(holder) || holders.isNotEmpty() || !ours) return
        }
        DiagLog.i(TAG, "backups and transfers done; turning Tailscale off")
        disconnect()
    }

    /** True when [e] (or a cause) is a connection that has a second address and neither answered. */
    fun couldHelp(e: Throwable?): Boolean = generateSequence(e) { it.cause }.take(10).any { it is Unreachable }

    /** Waits for the tailnet to come up; true when it did within [timeoutMs]. */
    suspend fun awaitOn(timeoutMs: Long = 20_000): Boolean =
        withTimeoutOrNull(timeoutMs) { state.first { it == State.On } } != null

    /** Opens the Tailscale app, e.g. when it didn't connect because it needs a sign-in. */
    fun openApp(context: Context) {
        context.packageManager.getLaunchIntentForPackage(PACKAGE)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ?.let { runCatching { context.startActivity(it) } }
    }

    /** A tailnet address: 100.64.0.0/10 (Tailscale's IPv4 range) or fd7a:115c:a1e0::/48. */
    fun isTailnetAddress(a: InetAddress): Boolean {
        val b = a.address
        return if (a is Inet4Address) (b[0].toInt() and 0xff) == 100 && (b[1].toInt() and 0xc0) == 64
        else b.size == 16 && (b[0].toInt() and 0xff) == 0xfd && (b[1].toInt() and 0xff) == 0x7a &&
            (b[2].toInt() and 0xff) == 0x11 && (b[3].toInt() and 0xff) == 0x5c &&
            (b[4].toInt() and 0xff) == 0xa1 && (b[5].toInt() and 0xff) == 0xe0
    }

    /** A host name in a tailnet (MagicDNS), e.g. raft.tail1234.ts.net. */
    fun isTailnetName(host: String): Boolean = host.trim().lowercase().endsWith(".ts.net")

    private fun send(action: String) {
        DiagLog.i(TAG, action)
        runCatching { app.sendBroadcast(Intent(action).setClassName(PACKAGE, RECEIVER)) }
            .onFailure { Log.w(TAG, "couldn't reach Tailscale", it) }
    }

    /** A VPN with a tailnet address is up. */
    @Suppress("DEPRECATION")
    private fun tailnetUp(): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return false
        return runCatching {
            cm.allNetworks.any { n ->
                cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true &&
                    cm.getLinkProperties(n)?.linkAddresses?.any { isTailnetAddress(it.address) } == true
            }
        }.getOrDefault(false)
    }
}
