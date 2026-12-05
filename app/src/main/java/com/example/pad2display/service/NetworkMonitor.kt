package com.example.pad2display.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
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
    val isWifi: Boolean = true,
    val lastEvent: String = "Standby"
)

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

                log("Wi-Fi network available: IP=${ip ?: "Pending"}, downstream=${downstreamKbps / 1000} Mbps")
                _status.value = NetworkStatus(
                    isConnected = true,
                    ipAddress = ip,
                    linkDownstreamKbps = downstreamKbps,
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
                if (downstreamKbps != _status.value.linkDownstreamKbps) {
                    _status.value = _status.value.copy(
                        linkDownstreamKbps = downstreamKbps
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
            val hasActiveWifi = connectivityManager.activeNetwork != null
            _status.value = NetworkStatus(
                isConnected = hasActiveWifi && initialIp != null,
                ipAddress = initialIp,
                isWifi = true,
                lastEvent = if (initialIp != null) "Initial Wi-Fi ($initialIp)" else "Awaiting Wi-Fi"
            )
            log("NetworkMonitor active. Current IP: ${initialIp ?: "None"}")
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

        /**
         * Returns true if [name] identifies a physical USB Tethering interface (RNDIS / CDC-NCM / USB),
         * excluding cellular modems (`rmnet*`), VPN tunnels (`tun*`, `tap*`, `veth*`), or Wi-Fi/P2P NICs.
         */
        fun isUsbTetherInterfaceName(name: String): Boolean {
            val lower = name.lowercase()
            if (lower.startsWith("rmnet") ||
                lower.startsWith("tun") ||
                lower.startsWith("tap") ||
                lower.startsWith("veth") ||
                lower.startsWith("dummy") ||
                lower.startsWith("wlan") ||
                lower.startsWith("p2p") ||
                lower.startsWith("wifi")
            ) {
                return false
            }
            return lower.startsWith("rndis") || lower.startsWith("ncm") || lower.startsWith("usb")
        }

        /**
         * Resolves the active non-link-local IPv4 address on the tablet's USB Tethering interface, if enabled.
         */
        fun resolveUsbTetherIp(): String? {
            try {
                val interfaces = NetworkInterface.getNetworkInterfaces() ?: return null
                for (iface in interfaces) {
                    if (!iface.isUp || iface.isLoopback || !isUsbTetherInterfaceName(iface.name)) continue
                    for (addr in iface.inetAddresses) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                            return addr.hostAddress
                        }
                    }
                }
            } catch (_: Exception) {}
            return null
        }

        /**
         * Returns true when [localAddr] belongs to loopback or an active USB Tethering interface.
         */
        fun isLocalUsbTetherAddress(localAddr: InetAddress?): Boolean {
            if (localAddr == null) return false
            if (localAddr.isLoopbackAddress) return true
            return try {
                val iface = NetworkInterface.getByInetAddress(localAddr) ?: return false
                iface.isUp && !iface.isLoopback && isUsbTetherInterfaceName(iface.name)
            } catch (_: Exception) {
                false
            }
        }

        /**
         * Returns true when [peerAddress] belongs to an active USB Tethering interface subnet.
         */
        fun isUsbTetherPeer(peerAddress: InetAddress): Boolean {
            if (peerAddress !is Inet4Address || peerAddress.isLoopbackAddress) return false
            try {
                val interfaces = NetworkInterface.getNetworkInterfaces() ?: return false
                for (iface in interfaces) {
                    if (!iface.isUp || iface.isLoopback || !isUsbTetherInterfaceName(iface.name)) continue
                    for (ifAddr in iface.interfaceAddresses) {
                        val localAddr = ifAddr.address
                        if (localAddr is Inet4Address && !localAddr.isLoopbackAddress && !localAddr.isLinkLocalAddress) {
                            if (isInSameIpv4Subnet(peerAddress, localAddr, ifAddr.networkPrefixLength)) {
                                return true
                            }
                        }
                    }
                }
            } catch (_: Exception) {}
            return false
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

        /**
         * Resolves the local IPv4 address matching [destIp]'s CIDR subnet, or on a p2p interface.
         * Returns null immediately for loopback destinations (`127.0.0.1`, `::1`) so loopback/ADB
         * sockets never get pinned to `p2p0` or `wlan0`.
         */
        fun findLocalAddressForDestination(destIp: String): InetAddress? {
            try {
                if (destIp == "127.0.0.1" || destIp == "::1" || destIp.equals("localhost", ignoreCase = true)) {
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
                                    return addr
                                }
                            }
                        }
                    }
                }

                for (iface in ifaces) {
                    if (!iface.isUp || iface.isLoopback) continue
                    if (iface.name.contains("p2p", ignoreCase = true)) {
                        for (addr in iface.inetAddresses) {
                            if (addr is Inet4Address && !addr.isLoopbackAddress) {
                                return addr
                            }
                        }
                    }
                }
            } catch (_: Exception) {}
            return null
        }
    }

    private fun log(message: String) {
        if (BuildConfig.DEBUG) {
            Log.i(TAG, message)
        }
        onLog("[NetworkMonitor] $message")
    }
}

