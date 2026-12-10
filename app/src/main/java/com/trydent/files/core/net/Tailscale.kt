package com.trydent.files.core.net

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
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
 * Nothing here starts Tailscale on its own; only a tap by the user does.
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
        refresh()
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
        _state.value = next
    }

    /** Asks Tailscale to connect. [state] goes Connecting, then On, or back to Off after 20 s if it didn't. */
    fun connect() {
        if (!::app.isInitialized || !installed) return
        send("com.tailscale.ipn.CONNECT_VPN")
        connecting?.cancel()
        connecting = scope.launch {
            _state.value = State.Connecting
            repeat(40) {
                delay(500)
                if (tailnetUp()) { refresh(); return@launch }
            }
            Log.i(TAG, "Tailscale didn't connect within 20 s")
            connecting = null
            refresh()
        }
    }

    fun disconnect() {
        if (!::app.isInitialized || !installed) return
        connecting?.cancel()
        send("com.tailscale.ipn.DISCONNECT_VPN")
        scope.launch { delay(1_500); refresh() }
    }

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
        Log.i(TAG, action)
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
