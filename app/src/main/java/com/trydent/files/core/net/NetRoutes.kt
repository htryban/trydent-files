package com.trydent.files.core.net

import com.trydent.files.core.diag.DiagLog
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap

/** Neither address of a connection answered. The message names both. */
class Unreachable(connId: String, message: String, cause: Throwable? = null) : NetProblem(connId, message, cause)

/**
 * Chooses which address a connection uses: its own [NetConnection.host], or the second one
 * ([NetConnection.altHost], e.g. a Tailscale address) when the first can't be reached. The choice is
 * remembered per connection and forgotten when the network or Tailscale changes. Nothing here starts Tailscale.
 */
object NetRoutes {
    private const val TAG = "TFRoutes"
    private const val PRIMARY_TIMEOUT = 2_500
    private const val ALT_TIMEOUT = 5_000

    private val chosen = ConcurrentHashMap<String, String>()
    /** Ids of the connections whose chosen address is their second one. */
    private val altUsers = ConcurrentHashMap.newKeySet<String>()
    private val locks = ConcurrentHashMap<String, Any>()

    private val _via = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    /** True for connections currently using their second address. */
    val via: StateFlow<Map<String, Boolean>> = _via.asStateFlow()

    fun init(context: Context) {
        val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java)
        if (cm != null) runCatching {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = forgetAll("network changed")
                override fun onLost(network: Network) = forgetAll("network lost")
            })
        }.onFailure { DiagLog.w(TAG, "no network callback", it) }
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            Tailscale.state.collect { forgetAll("Tailscale is $it") }
        }
    }

    /** The address to connect to. Blocks while probing: call it where a file system connects (IO). */
    fun hostFor(c: NetConnection): String {
        val alt = c.altHost.trim()
        if (alt.isEmpty()) return c.host
        val lock = locks.getOrPut(c.id) { Any() }
        synchronized(lock) {
            chosen[c.id]?.takeIf { it == c.host || it == alt }?.let { return it }
            val pick = when {
                probe(c.host, c.port, PRIMARY_TIMEOUT) -> c.host
                probe(alt, c.port, ALT_TIMEOUT) -> alt
                else -> throw Unreachable(c.id, "Can't reach ${c.host} or $alt")
            }
            chosen[c.id] = pick
            if (pick == c.host) altUsers.remove(c.id) else altUsers.add(c.id)
            publish()
            return pick
        }
    }

    /** The address in use now, without probing; for messages. */
    fun current(c: NetConnection): String = chosen[c.id]?.takeIf { it == c.host || it == c.altHost.trim() } ?: c.host

    /** Drops the remembered choice, so the next [hostFor] probes again. */
    fun forget(id: String) {
        chosen.remove(id)
        if (altUsers.remove(id)) publish()
    }

    /**
     * Runs [block] with the chosen address. If it fails on a connection that has a second address, the
     * choice is forgotten and [block] runs once more, so a stale choice never costs the user a failure.
     */
    fun <T> connecting(c: NetConnection, block: (String) -> T): T {
        val host = hostFor(c)
        if (c.altHost.isBlank()) return block(host)
        return try {
            block(host)
        } catch (e: Exception) {
            // Only a failure to reach the address is worth another try: a wrong password would just count
            // against the server's lockout, and a host key or certificate problem needs the user.
            if (!reachProblem(e)) throw e
            forget(c.id)
            block(hostFor(c))
        }
    }

    private fun reachProblem(e: Throwable): Boolean = e is Unreachable ||
        generateSequence(e) { it.cause }.take(8).any {
            it is java.net.SocketException || it is java.net.SocketTimeoutException || it is java.net.UnknownHostException
        }

    /** Debug text: the choice for each connection and Tailscale's state. */
    fun describe(connections: List<NetConnection>): String =
        "Tailscale ${Tailscale.state.value}; " + connections.joinToString("; ") {
            "${it.name}: " + if (it.altHost.isBlank()) "no second address" else (chosen[it.id] ?: "not chosen yet")
        }

    private fun forgetAll(why: String) {
        if (chosen.isEmpty()) return
        DiagLog.i(TAG, "forget all: $why")
        chosen.clear()
        altUsers.clear()
        publish()
    }

    private fun publish() {
        _via.value = altUsers.associateWith { true }
    }

    private fun probe(host: String, port: Int, timeoutMs: Int): Boolean {
        val t0 = System.currentTimeMillis()
        val ok = try {
            Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) }
            true
        } catch (e: Exception) {
            false
        }
        DiagLog.i(TAG, "probe $host:$port -> ${if (ok) "ok" else "failed"} in ${System.currentTimeMillis() - t0} ms")
        return ok
    }

    /** A private, link-local or tailnet address or name: something a Tailscale link could make reachable. */
    fun isPrivateHost(host: String): Boolean {
        val h = host.trim().lowercase()
        if (h.endsWith(".ts.net") || h.endsWith(".local")) return true
        val p = h.split('.').mapNotNull { it.toIntOrNull() }
        if (p.size != 4 || h.split('.').size != 4) return false
        return p[0] == 10 || (p[0] == 172 && p[1] in 16..31) || (p[0] == 192 && p[1] == 168) ||
            (p[0] == 100 && p[1] in 64..127)
    }
}
