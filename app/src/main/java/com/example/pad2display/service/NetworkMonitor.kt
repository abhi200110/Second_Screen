package com.example.pad2display.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import com.example.pad2display.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

private const val TAG = "NetworkMonitor"

data class NetworkStatus(
    val isConnected: Boolean = false,
    val ipAddress: String? = null,
    val linkDownstreamKbps: Int = 0,
    val frequencyMhz: Int = 0,
    val linkSpeedMbps: Int = 0,
    val rssiDbm: Int = 0,
    val isWifi: Boolean = true,
    val lastEvent: String = "Standby"
) {
    val is24Ghz: Boolean
        get() = frequencyMhz in 2400..2499

    val bandLabel: String
        get() = when {
            frequencyMhz in 2400..2499 -> "2.4 GHz"
            frequencyMhz in 4900..5899 -> "5 GHz"
            frequencyMhz >= 5925 -> "6 GHz"
            else -> ""
        }
}

/**
 * Monitors network interface state and Wi-Fi connectivity for auto-recovery (Milestone 14).
 *
 * Implements:
 * 1. ConnectivityManager.NetworkCallback for instantaneous network loss and restore detection.
 * 2. Exponential backoff calculation for connection retry pacing.
 * 3. Dynamic IP resolution for mDNS and RTSP re-binding upon Wi-Fi roaming or reconnection.
 */
class NetworkMonitor(
    private val context: Context,
    private val onLog: (String) -> Unit = {}
) {
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _status = MutableStateFlow(NetworkStatus())
    val status: StateFlow<NetworkStatus> = _status.asStateFlow()

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var isMonitoring = false

    var onNetworkRestored: ((ipAddress: String?) -> Unit)? = null
    var onNetworkLost: (() -> Unit)? = null

    fun startMonitoring() {
        if (isMonitoring || connectivityManager == null) return

        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val ip = resolveLocalWifiIp()
                val caps = connectivityManager.getNetworkCapabilities(network)
                val downstreamKbps = caps?.linkDownstreamBandwidthKbps ?: 0
                val (freqMhz, speedMbps, rssi) = readWifiRadioMetrics(caps)

                log("Wi-Fi network available: IP=${ip ?: "Pending"}, freq=${if (freqMhz > 0) "$freqMhz MHz" else "n/a"}, link=${if (speedMbps > 0) "$speedMbps Mbps" else "${downstreamKbps / 1000} Mbps"}")
                _status.value = NetworkStatus(
                    isConnected = true,
                    ipAddress = ip,
                    linkDownstreamKbps = downstreamKbps,
                    frequencyMhz = freqMhz,
                    linkSpeedMbps = speedMbps,
                    rssiDbm = rssi,
                    isWifi = true,
                    lastEvent = "Wi-Fi Connected (${ip ?: "Active"})"
                )
                onNetworkRestored?.invoke(ip)
            }

            override fun onLost(network: Network) {
                log("Wi-Fi network connection lost!")
                _status.value = _status.value.copy(
                    isConnected = false,
                    lastEvent = "Wi-Fi Interface Lost"
                )
                onNetworkLost?.invoke()
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                val ip = resolveLocalWifiIp()
                if (ip != null && ip != _status.value.ipAddress) {
                    log("Network IP address updated: ${_status.value.ipAddress} -> $ip")
                    _status.value = _status.value.copy(
                        ipAddress = ip,
                        lastEvent = "IP Updated ($ip)"
                    )
                    onNetworkRestored?.invoke(ip)
                }
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                val downstreamKbps = networkCapabilities.linkDownstreamBandwidthKbps
                val (freqMhz, speedMbps, rssi) = readWifiRadioMetrics(networkCapabilities)
                val current = _status.value
                if (downstreamKbps != current.linkDownstreamKbps ||
                    freqMhz != current.frequencyMhz ||
                    speedMbps != current.linkSpeedMbps ||
                    rssi != current.rssiDbm
                ) {
                    _status.value = current.copy(
                        linkDownstreamKbps = downstreamKbps,
                        frequencyMhz = freqMhz,
                        linkSpeedMbps = speedMbps,
                        rssiDbm = rssi
                    )
                }
            }
        }

        try {
            connectivityManager.registerNetworkCallback(request, callback)
            networkCallback = callback
            isMonitoring = true

            // Initialize current status immediately
            val initialIp = resolveLocalWifiIp()
            val activeNet = connectivityManager.activeNetwork
            val initialCaps = activeNet?.let { connectivityManager.getNetworkCapabilities(it) }
            val (initFreq, initSpeed, initRssi) = readWifiRadioMetrics(initialCaps)
            _status.value = NetworkStatus(
                isConnected = activeNet != null && initialIp != null,
                ipAddress = initialIp,
                linkDownstreamKbps = initialCaps?.linkDownstreamBandwidthKbps ?: 0,
                frequencyMhz = initFreq,
                linkSpeedMbps = initSpeed,
                rssiDbm = initRssi,
                isWifi = true,
                lastEvent = if (initialIp != null) "Initial Wi-Fi ($initialIp)" else "Awaiting Wi-Fi"
            )
            log("NetworkMonitor active. Current IP: ${initialIp ?: "None"}${if (initFreq > 0) " ($initFreq MHz)" else ""}")
        } catch (e: Exception) {
            log("Failed to register network callback: ${e.message}")
        }
    }

    fun stopMonitoring() {
        if (!isMonitoring || connectivityManager == null) return
        try {
            networkCallback?.let { connectivityManager.unregisterNetworkCallback(it) }
        } catch (_: Exception) {}
        networkCallback = null
        isMonitoring = false
        log("NetworkMonitor stopped")
    }

    private fun readWifiRadioMetrics(caps: NetworkCapabilities?): Triple<Int, Int, Int> {
        return try {
            val wifiInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                caps?.transportInfo as? WifiInfo
            } else {
                null
            } ?: run {
                val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                @Suppress("DEPRECATION")
                wm?.connectionInfo
            }
            if (wifiInfo != null && wifiInfo.frequency > 0) {
                Triple(wifiInfo.frequency, wifiInfo.linkSpeed.coerceAtLeast(0), wifiInfo.rssi)
            } else {
                Triple(0, 0, 0)
            }
        } catch (_: Exception) {
            Triple(0, 0, 0)
        }
    }

    /**
     * Resolves the current local IPv4 address associated with the primary Wi-Fi interface (wlan0/p2p0).
     */
    fun resolveLocalWifiIp(): String? {
        var ethFallback: String? = null
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.lowercase()
                if (name.startsWith("wlan") || name.startsWith("wifi")) {
                    for (addr in iface.inetAddresses) {
                        if (!addr.isLoopbackAddress && addr is Inet4Address) {
                            return addr.hostAddress
                        }
                    }
                } else if (ethFallback == null && name.startsWith("eth")) {
                    for (addr in iface.inetAddresses) {
                        if (!addr.isLoopbackAddress && addr is Inet4Address) {
                            ethFallback = addr.hostAddress
                            break
                        }
                    }
                }
            }
        } catch (_: Exception) {}
        return ethFallback
    }

    companion object {
        /**
         * Computes exponential backoff delay for reconnect attempts.
         * Paces retries gracefully:
         * - Attempt 0: 1,000 ms (1s)
         * - Attempt 1: 2,000 ms (2s)
         * - Attempt 2: 4,000 ms (4s)
         * - Attempt 3: 8,000 ms (8s)
         * - Attempt 4+: 15,000 ms (15s max cap)
         */
        fun computeBackoffDelayMs(attempt: Int): Long {
            val baseDelay = 1000L
            val shift = attempt.coerceIn(0, 4)
            val computed = baseDelay * (1L shl shift)
            return computed.coerceAtMost(15000L)
        }

        private fun ipv4ToInt(addr: Inet4Address): Int {
            val b = addr.address
            return ((b[0].toInt() and 0xFF) shl 24) or
                ((b[1].toInt() and 0xFF) shl 16) or
                ((b[2].toInt() and 0xFF) shl 8) or
                (b[3].toInt() and 0xFF)
        }

        internal fun isInSameIpv4Subnet(a: Inet4Address, b: Inet4Address, prefixLength: Short): Boolean {
            val prefix = if (prefixLength in 1..32) prefixLength.toInt() else 24
            val mask = if (prefix == 0) 0 else -1 shl (32 - prefix)
            return (ipv4ToInt(a) and mask) == (ipv4ToInt(b) and mask)
        }

        internal fun isLikelyP2pDestination(destIp: String): Boolean {
            val normalized = destIp.trim()
            return normalized.startsWith("192.168.49.") || normalized.startsWith("192.168.137.")
        }

        /**
         * Resolves the local IPv4 address matching [destIp]'s CIDR subnet, or on a p2p interface
         * when [preferP2p] is true or [destIp] looks like a P2P/hotspot address.
         * Returns null immediately for loopback destinations (`127.0.0.1`, `::1`) so loopback/ADB
         * sockets never get pinned to `p2p0` or `wlan0`.
         */
        fun findLocalAddressForDestination(destIp: String, preferP2p: Boolean = false): InetAddress? {
            return resolveLocalEndpointForDestination(destIp, preferP2p)?.first
        }

        private fun resolveLocalEndpointForDestination(
            destIp: String,
            preferP2p: Boolean = false
        ): Pair<InetAddress, String>? {
            try {
                if (isLoopbackTarget(destIp)) {
                    return null
                }
                val destAddr = try {
                    InetAddress.getByName(destIp)
                } catch (_: Exception) {
                    null
                }
                if (destAddr?.isLoopbackAddress == true) {
                    return null
                }

                val ifaces = NetworkInterface.getNetworkInterfaces()?.toList() ?: emptyList()

                if (destAddr is Inet4Address) {
                    for (iface in ifaces) {
                        if (!iface.isUp || iface.isLoopback) continue
                        for (ifAddr in iface.interfaceAddresses) {
                            val addr = ifAddr.address
                            if (addr is Inet4Address && !addr.isLoopbackAddress) {
                                if (isInSameIpv4Subnet(destAddr, addr, ifAddr.networkPrefixLength)) {
                                    return addr to iface.name
                                }
                            }
                        }
                    }
                }

                if (preferP2p || isLikelyP2pDestination(destIp)) {
                    for (iface in ifaces) {
                        if (!iface.isUp || iface.isLoopback) continue
                        if (iface.name.contains("p2p", ignoreCase = true)) {
                            for (addr in iface.inetAddresses) {
                                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                                    return addr to iface.name
                                }
                            }
                        }
                    }
                }
            } catch (_: Exception) {}
            return null
        }

        private fun isLoopbackTarget(host: String): Boolean {
            val normalized = host.substringBefore("%").trim().lowercase()
            return normalized == "127.0.0.1" || normalized == "::1" || normalized == "localhost"
        }

        /**
         * Binds [socket] to the local IPv4 interface matching [destIp] and, when [context] is provided,
         * binds its file descriptor to the corresponding Android [Network] (matching CIDR subnet or `p2p`
         * interface) so multi-homed P2P connections are not misrouted over `wlan0`.
         */
        fun bindSocketToDestinationNetwork(
            context: Context?,
            socket: java.net.Socket,
            destIp: String,
            preferP2p: Boolean = false,
            onLog: (String) -> Unit = {}
        ) {
            if (isLoopbackTarget(destIp)) return
            val destAddr = try {
                InetAddress.getByName(destIp)
            } catch (_: Exception) {
                null
            }
            if (destAddr?.isLoopbackAddress == true) return

            val matchedLocal = resolveLocalEndpointForDestination(destIp, preferP2p)
            if (matchedLocal != null) {
                try {
                    socket.bind(java.net.InetSocketAddress(matchedLocal.first, 0))
                    onLog("Bound socket to local address ${matchedLocal.first.hostAddress} (${matchedLocal.second}) for $destIp")
                } catch (e: Exception) {
                    onLog("Notice: Local interface bind (${matchedLocal.second}): ${e.message}")
                }
            }

            if (context == null) return
            val isLocalP2p = matchedLocal?.second?.contains("p2p", ignoreCase = true) == true ||
                (matchedLocal == null && (preferP2p || isLikelyP2pDestination(destIp)))
            try {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
                @Suppress("DEPRECATION")
                val networks = cm.allNetworks

                // Prefer a Network whose LinkProperties subnet explicitly matches destIp
                if (destAddr is Inet4Address) {
                    for (net in networks) {
                        val lp = cm.getLinkProperties(net) ?: continue
                        val matchesSubnet = lp.linkAddresses.any { linkAddr ->
                            val addr = linkAddr.address
                            addr is Inet4Address && !addr.isLoopbackAddress &&
                                isInSameIpv4Subnet(destAddr, addr, linkAddr.prefixLength.toShort())
                        }
                        if (matchesSubnet) {
                            net.bindSocket(socket)
                            onLog("Bound socket to matching Android network (${lp.interfaceName ?: "net"}) for $destIp")
                            return
                        }
                    }
                }

                // Fallback for P2P when LinkProperties subnet metadata is absent or interface is p2p*
                if (isLocalP2p) {
                    for (net in networks) {
                        val lp = cm.getLinkProperties(net) ?: continue
                        if (lp.interfaceName?.contains("p2p", ignoreCase = true) == true) {
                            net.bindSocket(socket)
                            onLog("Bound socket to P2P network (${lp.interfaceName})")
                            return
                        }
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun log(message: String) {
        if (BuildConfig.DEBUG) {
            Log.i(TAG, message)
        }
        onLog("[NetworkMonitor] $message")
    }
}

