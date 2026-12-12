package com.trydent.files.core.autobackup

import com.trydent.files.core.diag.DiagLog
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import com.trydent.files.core.root.RootManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/** Facts about the phone that conditions depend on: Wi-Fi names and the battery exemption. */
class Conditions(private val context: Context, private val root: RootManager) {
    private val packageName get() = context.packageName

    fun isUnrestricted(): Boolean =
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) == true

    /** Exempts the app from battery optimization through the root shell. */
    suspend fun allowWithRoot(): Boolean {
        if (!root.isGranted) return false
        runCatching { root.exec("cmd deviceidle whitelist +$packageName") }
            .onFailure { DiagLog.w(TAG, "whitelist failed: ${it.message}") }
        return isUnrestricted()
    }

    fun allowIntent(): Intent =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))

    /** The Wi-Fi name the phone is on, without quotes; null when not on Wi-Fi or the name is hidden from us. */
    suspend fun currentWifi(): String? {
        if (root.isGranted) {
            val lines = try { root.exec("cmd wifi status") } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            if (lines != null) return parseStatus(lines)
        }
        return currentWifiWithoutRoot()
    }

    /** Wi-Fi networks saved on the phone, each name once, in the order the system lists them. Root only. */
    suspend fun savedWifi(): List<String> {
        if (!root.isGranted) return emptyList()
        val lines = try { root.exec("cmd wifi list-networks") } catch (e: CancellationException) { throw e } catch (e: Exception) { return emptyList() }
        return parseSaved(lines)
    }

    private fun parseStatus(lines: List<String>): String? {
        for (line in lines) {
            CONNECTED.find(line)?.let { return clean(it.groupValues[1]) }
        }
        for (line in lines) {
            SSID.find(line)?.let { return clean(it.groupValues[1]) }
        }
        return null
    }

    private fun parseSaved(lines: List<String>): List<String> {
        val out = LinkedHashSet<String>()
        for (line in lines) {
            if (line.trimStart().startsWith("Network Id", ignoreCase = true)) continue
            val m = ROW.matchEntire(line) ?: continue
            clean(m.groupValues[1])?.let { out += it }
        }
        return out.toList()
    }

    private fun clean(raw: String): String? {
        val s = raw.trim().removeSurrounding("\"")
        return s.takeIf { it.isNotEmpty() && !it.equals("<unknown ssid>", ignoreCase = true) && !it.equals("0x", ignoreCase = true) }
    }

    @Suppress("DEPRECATION")
    private suspend fun currentWifiWithoutRoot(): String? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val fromCallback: String? = if (Build.VERSION.SDK_INT >= 31) {
            var registered: ConnectivityManager.NetworkCallback? = null
            try {
                withTimeoutOrNull(3_000) {
                    suspendCancellableCoroutine { cont ->
                        val cb = object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                                val info = caps.transportInfo as? WifiInfo
                                if (cont.isActive) cont.resume(info?.ssid?.let { clean(it) })
                            }
                            override fun onUnavailable() { if (cont.isActive) cont.resume(null) }
                        }
                        try {
                            cm.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), cb)
                            registered = cb
                        } catch (e: Exception) { if (cont.isActive) cont.resume(null) }
                    }
                }
            } finally {
                // Every lookup registers a callback; Android caps how many an app may hold.
                registered?.let { cb -> runCatching { cm.unregisterNetworkCallback(cb) } }
            }
        } else null
        if (fromCallback != null) return fromCallback
        return runCatching {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            wm.connectionInfo?.ssid?.let { clean(it) }
        }.getOrNull()
    }

    private companion object {
        const val TAG = "TFBackup"
        const val FLAG_INCLUDE_LOCATION_INFO = ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO
        val CONNECTED = Regex("""Wifi is connected to\s+"(.*)"""")
        val SSID = Regex("""SSID:\s*"(.*?)"""")
        /** "<id>  <ssid>  <security>": the name may hold spaces, the last column doesn't. */
        val ROW = Regex("""^\s*\d+\s+(.+?)\s+(\S+)\s*$""")
    }
}
