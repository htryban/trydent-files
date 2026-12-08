package com.trydent.files.core.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.Executors

/** A machine on the local network that offers file sharing. */
data class DiscoveredServer(
    val ip: String,
    val name: String,
    val services: Map<NetType, Int>,
    /** Model or kind, when the server says (mDNS device-info). */
    val hint: String? = null,
    /** The WebDAV service found is HTTPS (_webdavs._tcp). */
    val davHttps: Boolean = false,
    /** The WebDAV root path the server announced (mDNS "path"), if any. */
    val davPath: String = "",
) {
    val hasName get() = name != ip
}

/** What the machine looks like so far: facts arrive from several sources, in any order. */
private class Facts(val ip: String) {
    var mdns: String? = null
    var netbios: String? = null
    var dns: String? = null
    var hint: String? = null
    var davHttps = false
    var davPath = ""
    val services = HashMap<NetType, Int>()

    fun toServer() = DiscoveredServer(ip, mdns ?: netbios ?: dns ?: ip, services.toMap(), hint, davHttps, davPath)
}

/**
 * Finds SMB, SSH, WebDAV and FTP servers on the Wi-Fi or Ethernet network: mDNS (NsdManager), NetBIOS name
 * queries, and a TCP sweep of the local subnet. Runs between [start] and [stop]; results are merged per IP.
 */
class Discovery(context: Context) {
    private val app = context.applicationContext
    private val cm = app.getSystemService(ConnectivityManager::class.java)
    private val nsd = app.getSystemService(NsdManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _servers = MutableStateFlow<List<DiscoveredServer>>(emptyList())
    val servers: StateFlow<List<DiscoveredServer>> = _servers.asStateFlow()
    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning.asStateFlow()
    /** The phone is on Wi-Fi or Ethernet, so there is a local network to look at. */
    private val _onLan = MutableStateFlow(true)
    val onLan: StateFlow<Boolean> = _onLan.asStateFlow()

    private val facts = HashMap<String, Facts>()
    private var job: Job? = null
    private var started = false
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var listeners = emptyList<NsdManager.DiscoveryListener>()

    fun start() {
        if (started) return
        started = true
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { if (started) refresh() }
            override fun onLost(network: Network) { if (started) refresh() }
        }
        callback = cb
        runCatching {
            cm.registerNetworkCallback(
                android.net.NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                    .build(),
                cb,
            )
        }
        refresh()
    }

    fun stop() {
        started = false
        callback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        callback = null
        job?.cancel()
        stopMdns()
        _scanning.value = false
    }

    /** Looks again from scratch. */
    fun refresh() {
        job?.cancel()
        stopMdns()
        job = scope.launch { scan() }
    }

    // ---- the scan ----

    private suspend fun scan() {
        synchronized(facts) { facts.clear() }
        _servers.value = emptyList()
        val lan = lan()
        _onLan.value = lan != null
        if (lan == null) { _scanning.value = false; return }
        _scanning.value = true
        try {
            coroutineScope {
                launch { startMdns(lan.network) }
                launch(Dispatchers.IO) { netbiosBroadcast(lan) }
                launch { sweepAndName(lan) }
                // mDNS keeps running after the sweep, but the spinner only waits a few seconds.
                delay(SCAN_MS)
            }
        } finally {
            _scanning.value = false
        }
    }

    private class Lan(val network: Network, val ip: Inet4Address, val prefix: Int)

    /** The Wi-Fi or Ethernet network and our IPv4 address on it (a VPN on top doesn't matter). */
    private fun lan(): Lan? {
        for (n in cm.allNetworks) {
            val caps = cm.getNetworkCapabilities(n) ?: continue
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) continue
            val la = cm.getLinkProperties(n)?.linkAddresses?.firstOrNull { it.address is Inet4Address } ?: continue
            return Lan(n, la.address as Inet4Address, la.prefixLength)
        }
        return null
    }

    private fun update(ip: String, change: Facts.() -> Unit) {
        synchronized(facts) {
            facts.getOrPut(ip) { Facts(ip) }.change()
            _servers.value = facts.values.filter { it.services.isNotEmpty() }.map { it.toServer() }
                .sortedWith(compareBy({ !it.hasName }, { it.name.lowercase() }, { ipKey(it.ip) }))
        }
    }

    private fun ipKey(ip: String) = ip.split('.').joinToString(".") { it.padStart(3, '0') }

    private fun hostRange(lan: Lan): List<Inet4Address> {
        val me = lan.ip.address.fold(0L) { a, b -> (a shl 8) or (b.toLong() and 0xFF) }
        val prefix = maxOf(lan.prefix, 22)
        if (prefix >= 31) return emptyList()
        val mask = (0xFFFFFFFFL shl (32 - prefix)) and 0xFFFFFFFFL
        val base = me and mask
        val count = 1L shl (32 - prefix)
        return (1 until count - 1).map { base + it }.filter { it != me }.map { v ->
            InetAddress.getByAddress(byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte())) as Inet4Address
        }
    }

    private suspend fun sweepAndName(lan: Lan) {
        val pool = Dispatchers.IO.limitedParallelism(PARALLEL)
        val gate = Semaphore(PARALLEL)
        val hosts = hostRange(lan)
        withContext(pool) {
            coroutineScope {
                for (host in hosts) for ((type, port) in SWEEP) launch {
                    gate.withPermit {
                        if (open(lan.network, host, port)) update(host.hostAddress!!) { services.putIfAbsent(type, port) }
                    }
                }
            }
        }
        // Names for the ones that have none yet: NetBIOS unicast, then reverse DNS.
        val nameless = synchronized(facts) { facts.values.filter { it.services.isNotEmpty() && it.mdns == null && it.netbios == null }.map { it.ip } }
        if (nameless.isNotEmpty()) {
            withContext(Dispatchers.IO) { netbiosUnicast(lan, nameless) }
            val still = synchronized(facts) { facts.values.filter { it.services.isNotEmpty() && it.mdns == null && it.netbios == null && it.dns == null }.map { it.ip } }
            coroutineScope {
                still.map { ip ->
                    async(Dispatchers.IO) {
                        val n = withTimeoutOrNull(1500) { runCatching { InetAddress.getByName(ip).canonicalHostName }.getOrNull() }
                        if (n != null && n != ip) update(ip) { dns = n.substringBefore('.').ifEmpty { null } }
                    }
                }.awaitAll()
            }
        }
    }

    private fun open(network: Network, host: InetAddress, port: Int): Boolean = try {
        Socket().use { s ->
            runCatching { network.bindSocket(s) }
            s.connect(InetSocketAddress(host, port), CONNECT_MS)
            true
        }
    } catch (_: Exception) {
        false
    }

    // ---- NetBIOS ----

    /** A node status request for "*": every machine that speaks NetBIOS answers with its names. */
    private val nbQuery: ByteArray = run {
        val b = ArrayList<Byte>()
        fun w(vararg v: Int) = v.forEach { b.add(it.toByte()) }
        w(0x4E, 0x42, 0x00, 0x00, 0x00, 0x01, 0, 0, 0, 0, 0, 0)
        w(0x20, 'C'.code, 'K'.code); repeat(30) { w('A'.code) }; w(0)
        w(0x00, 0x21, 0x00, 0x01)
        b.toByteArray()
    }

    private fun netbiosBroadcast(lan: Lan) {
        val mask = if (lan.prefix == 0) 0 else (-1 shl (32 - lan.prefix))
        val ipInt = lan.ip.address.fold(0) { a, b -> (a shl 8) or (b.toInt() and 0xFF) }
        val bc = ipInt or mask.inv()
        val addr = InetAddress.getByAddress(byteArrayOf((bc shr 24).toByte(), (bc shr 16).toByte(), (bc shr 8).toByte(), bc.toByte()))
        nbExchange(lan, listOf(addr), SCAN_MS - 500)
    }

    private fun netbiosUnicast(lan: Lan, ips: List<String>) {
        nbExchange(lan, ips.map { InetAddress.getByName(it) }, 1500)
    }

    private fun nbExchange(lan: Lan, targets: List<InetAddress>, listenMs: Long) {
        try {
            DatagramSocket(null).use { sock ->
                sock.broadcast = true
                runCatching { lan.network.bindSocket(sock) }
                sock.bind(null)
                sock.soTimeout = 300
                for (t in targets) runCatching { sock.send(DatagramPacket(nbQuery, nbQuery.size, t, 137)) }
                val end = System.currentTimeMillis() + listenMs
                val buf = ByteArray(1024)
                while (System.currentTimeMillis() < end && scope.isActive) {
                    val p = DatagramPacket(buf, buf.size)
                    try { sock.receive(p) } catch (_: SocketTimeoutException) { continue }
                    val name = parseNodeStatus(buf, p.length) ?: continue
                    val ip = p.address.hostAddress ?: continue
                    update(ip) { netbios = name }
                }
            }
        } catch (_: Exception) {
        }
    }

    /** The machine's own name from a node status reply: the first unique name with suffix 0x00 or 0x20. */
    private fun parseNodeStatus(d: ByteArray, len: Int): String? {
        if (len < 57) return null
        var i = 12
        if ((d[i].toInt() and 0xC0) == 0xC0) i += 2
        else {
            while (i < len && d[i].toInt() != 0) i += (d[i].toInt() and 0xFF) + 1
            i += 1
        }
        i += 10 // type, class, ttl, data length
        if (i >= len) return null
        val n = d[i].toInt() and 0xFF
        i++
        var fallback: String? = null
        repeat(n) {
            if (i + 18 > len) return fallback
            val name = String(d, i, 15, Charsets.ISO_8859_1).trim()
            val suffix = d[i + 15].toInt() and 0xFF
            val group = (d[i + 16].toInt() and 0x80) != 0
            if (!group && (suffix == 0x20 || suffix == 0x00)) {
                if (suffix == 0x20) return name
                if (fallback == null) fallback = name
            }
            i += 18
        }
        return fallback
    }

    // ---- mDNS ----

    private val resolver = Executors.newSingleThreadExecutor()
    private val resolving = java.util.concurrent.LinkedBlockingQueue<Pair<NsdServiceInfo, String>>()
    @Volatile private var resolveBusy = false

    private fun startMdns(network: Network) {
        val found = MDNS.map { (type, kind) ->
            object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String) {}
                override fun onDiscoveryStopped(serviceType: String) {}
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
                override fun onServiceLost(info: NsdServiceInfo) {}
                override fun onServiceFound(info: NsdServiceInfo) = resolve(info, kind)
            }.also { l ->
                runCatching {
                    if (Build.VERSION.SDK_INT >= 31) nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, network, resolver, l)
                    else nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, l)
                }
            }
        }
        listeners = found
    }

    private fun stopMdns() {
        listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }
        listeners = emptyList()
        resolving.clear()
    }

    private fun resolve(info: NsdServiceInfo, kind: String) {
        if (Build.VERSION.SDK_INT >= 34) {
            val cb = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {}
                override fun onServiceUpdated(i: NsdServiceInfo) { record(i, kind) }
                override fun onServiceLost() {}
                override fun onServiceInfoCallbackUnregistered() {}
            }
            runCatching { nsd.registerServiceInfoCallback(info, resolver, cb) }
            // Updates arrive for as long as it's registered; one is enough.
            scope.launch { delay(6000); runCatching { nsd.unregisterServiceInfoCallback(cb) } }
        } else {
            @Suppress("DEPRECATION")
            synchronized(resolving) {
                resolving.add(info to kind)
                if (!resolveBusy) next()
            }
        }
    }

    /** Below API 34 only one resolve may run at a time. */
    @Suppress("DEPRECATION")
    private fun next() {
        val (info, kind) = resolving.poll() ?: run { resolveBusy = false; return }
        resolveBusy = true
        val done = object : NsdManager.ResolveListener {
            override fun onResolveFailed(i: NsdServiceInfo, errorCode: Int) { synchronized(resolving) { next() } }
            override fun onServiceResolved(i: NsdServiceInfo) { record(i, kind); synchronized(resolving) { next() } }
        }
        runCatching { nsd.resolveService(info, done) }.onFailure { synchronized(resolving) { next() } }
    }

    private fun record(i: NsdServiceInfo, kind: String) {
        @Suppress("DEPRECATION")
        val addrs: List<InetAddress> = if (Build.VERSION.SDK_INT >= 34) i.hostAddresses else listOfNotNull(i.host)
        val ip = addrs.filterIsInstance<Inet4Address>().firstOrNull()?.hostAddress ?: return
        val name = i.serviceName?.takeIf { it.isNotBlank() }
        when (kind) {
            "hint" -> update(ip) {
                hint = i.attributes?.get("model")?.let { String(it) }?.takeIf { it.isNotBlank() }
            }
            else -> {
                val type = when (kind) {
                    "smb" -> NetType.Smb
                    "webdav", "webdavs" -> NetType.WebDav
                    "ftp" -> NetType.Ftp
                    else -> NetType.Sftp
                }
                val path = i.attributes?.get("path")?.let { String(it) }.orEmpty()
                update(ip) {
                    if (kind == "smb" || mdns == null) mdns = name?.substringBefore('(')?.trim()
                    // An HTTPS WebDAV announcement wins over a plain one on the same machine.
                    if (type == NetType.WebDav && (kind == "webdavs" || NetType.WebDav !in services)) {
                        davHttps = kind == "webdavs"
                        davPath = path
                        services[type] = i.port.takeIf { it > 0 } ?: if (kind == "webdavs") 443 else 80
                    } else if (type != NetType.WebDav) {
                        services[type] = i.port.takeIf { it > 0 } ?: type.defaultPort
                    }
                }
            }
        }
    }

    private companion object {
        const val SCAN_MS = 4500L
        const val CONNECT_MS = 300
        const val PARALLEL = 64
        val SWEEP = listOf(NetType.Smb to 445, NetType.Sftp to 22, NetType.Ftp to 21)
        val MDNS = listOf("_smb._tcp" to "smb", "_sftp-ssh._tcp" to "sftp", "_ssh._tcp" to "sftp",
        "_webdav._tcp" to "webdav", "_webdavs._tcp" to "webdavs", "_ftp._tcp" to "ftp", "_device-info._tcp" to "hint")
    }
}
