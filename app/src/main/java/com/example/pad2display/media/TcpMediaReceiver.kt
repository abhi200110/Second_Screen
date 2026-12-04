package com.example.pad2display.media

import android.util.Log
import com.example.pad2display.BuildConfig
import com.example.pad2display.service.NetworkMonitor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.EOFException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

private const val TAG = "TcpMediaReceiver"
const val DEFAULT_USB_TCP_PORT = 19001

/**
 * Framed MPEG-TS TCP Receiver for Wired USB (USB Tethering RNDIS/NCM & ADB tunnel) mirroring.
 *
 * Listens on [bindHost]:[port] (default `0.0.0.0:19001`) and enforces strict peer admission:
 * only loopback (`127.0.0.1` via `adb forward tcp:19001 tcp:19001`) or an RTSP-authenticated
 * USB Tethering peer (`expectedSenderIp`) connected via a USB RNDIS/NCM interface may stream.
 *
 * Frame format:
 *   [4-byte big-endian unsigned length (188..262144)] + [length bytes of raw MPEG-TS packets (0x47 sync)]
 */
class TcpMediaReceiver(
    private val port: Int = DEFAULT_USB_TCP_PORT,
    private val bindHost: String = "0.0.0.0",
    private val onLog: (String) -> Unit = {}
) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    @Volatile
    private var serverSocket: ServerSocket? = null
    @Volatile
    private var activeClient: Socket? = null
    private var receiveJob: Job? = null

    @Volatile
    var expectedSenderIp: String? = null

    var onDataPacket: ((data: ByteArray, offset: Int, length: Int) -> Unit)? = null
    var onClientConnected: (() -> Unit)? = null
    var onClientDisconnected: (() -> Unit)? = null

    private val _stats = MutableStateFlow(RtpReceiverStats(boundPort = port))
    val stats: StateFlow<RtpReceiverStats> = _stats.asStateFlow()

    companion object {
        const val MAX_FRAME_BYTES = 256 * 1024 // 256 KB bound per chunk
        const val MIN_FRAME_BYTES = 188

        internal fun normalizeHostAddress(rawHost: String?): String {
            if (rawHost.isNullOrBlank()) return ""
            return rawHost.substringBefore("%").trim().lowercase()
        }

        internal fun isAllowedPeerAddress(
            addr: InetAddress?,
            expectedSenderIp: String?,
            localAddr: InetAddress? = null
        ): Boolean {
            if (addr == null) return false
            if (addr.isLoopbackAddress) return true
            if (localAddr != null && !NetworkMonitor.isLocalUsbTetherAddress(localAddr)) {
                return false
            }
            val expected = normalizeHostAddress(expectedSenderIp)
            if (expected.isEmpty()) return false
            return normalizeHostAddress(addr.hostAddress) == expected
        }
    }

    @Synchronized
    fun start() {
        val currentSs = serverSocket
        if (receiveJob?.isActive == true ||
            (_stats.value.isRunning && currentSs != null && currentSs.isBound && !currentSs.isClosed)
        ) {
            return
        }
        val previousJob = stopInternal(clearExpectedIp = false)

        receiveJob = scope.launch {
            try {
                previousJob?.join()
            } catch (_: Exception) {}
            var totalPackets = 0L
            var totalBytes = 0L
            var ss: ServerSocket? = null

            try {
                val bindAddr = InetAddress.getByName(bindHost)
                var lastErr: Exception? = null
                for (attempt in 1..5) {
                    if (!isActive) break
                    var candidate: ServerSocket? = null
                    try {
                        candidate = ServerSocket()
                        candidate.reuseAddress = true
                        candidate.bind(InetSocketAddress(bindAddr, port))
                        if (!isActive) {
                            candidate.close()
                            break
                        }
                        ss = candidate
                        serverSocket = ss
                        break
                    } catch (e: Exception) {
                        try { candidate?.close() } catch (_: Exception) {}
                        lastErr = e
                        delay(200)
                    }
                }
                if (ss == null) {
                    throw lastErr ?: IllegalStateException("Failed to bind USB TCP media receiver on $bindHost:$port")
                }

                _stats.value = _stats.value.copy(
                    isRunning = true,
                    boundPort = ss.localPort,
                    packetsReceived = 0L,
                    bytesReceived = 0L,
                    bitrateMbps = 0.0
                )
                log("Wired USB TCP receiver listening on $bindHost:${ss.localPort} (ADB loopback or USB RNDIS/NCM stream)")

                val headerBuf = ByteArray(4)
                val frameBuf = ByteArray(MAX_FRAME_BYTES)

                while (isActive && !ss.isClosed) {
                    val client = try {
                        ss.accept()
                    } catch (_: Exception) {
                        break
                    }

                    if (!isAllowedPeerAddress(client.inetAddress, expectedSenderIp, client.localAddress)) {
                        log("Rejected unauthorized USB TCP connection from ${client.inetAddress?.hostAddress} on ${client.localAddress?.hostAddress}")
                        try { client.close() } catch (_: Exception) {}
                        continue
                    }

                    activeClient = client
                    val peer = "${client.inetAddress.hostAddress}:${client.port}"
                    log(">>> Wired USB stream client connected from $peer")
                    _stats.value = _stats.value.copy(lastSender = peer)
                    onClientConnected?.invoke()

                    var windowBytes = 0L
                    var windowTime = System.currentTimeMillis()

                    try {
                        client.tcpNoDelay = true
                        client.receiveBufferSize = 4 * 1024 * 1024
                        client.soTimeout = 30000
                        val input = BufferedInputStream(client.getInputStream(), 64 * 1024)

                        while (isActive && !client.isClosed) {
                            if (!readFully(input, headerBuf, 4)) break
                            val frameLen = ((headerBuf[0].toInt() and 0xFF) shl 24) or
                                ((headerBuf[1].toInt() and 0xFF) shl 16) or
                                ((headerBuf[2].toInt() and 0xFF) shl 8) or
                                (headerBuf[3].toInt() and 0xFF)

                            if (frameLen < MIN_FRAME_BYTES || frameLen > MAX_FRAME_BYTES) {
                                throw IllegalArgumentException("Invalid USB MPEG-TS frame length: $frameLen")
                            }

                            if (!readFully(input, frameBuf, frameLen)) break
                            onDataPacket?.invoke(frameBuf, 0, frameLen)

                            val tsCount = (frameLen / 188).coerceAtLeast(1)
                            totalPackets += tsCount
                            totalBytes += frameLen
                            windowBytes += frameLen

                            val now = System.currentTimeMillis()
                            val elapsed = now - windowTime
                            if (elapsed >= 500) {
                                val mbps = (windowBytes * 8.0) / (elapsed * 1000.0)
                                _stats.value = _stats.value.copy(
                                    packetsReceived = totalPackets,
                                    bytesReceived = totalBytes,
                                    bitrateMbps = (mbps * 100).toLong() / 100.0,
                                    lastSender = peer
                                )
                                windowBytes = 0L
                                windowTime = now
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: EOFException) {
                        log("Wired USB stream client disconnected cleanly: $peer")
                    } catch (e: Exception) {
                        if (isActive && !ss.isClosed) {
                            log("Wired USB stream error ($peer): ${e.message}")
                        }
                    } finally {
                        try { client.close() } catch (_: Exception) {}
                        if (activeClient === client) activeClient = null
                        _stats.value = _stats.value.copy(bitrateMbps = 0.0)
                        onClientDisconnected?.invoke()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isActive) {
                    log("Wired USB TCP receiver error: ${e.message}")
                }
            } finally {
                try { ss?.close() } catch (_: Exception) {}
                if (serverSocket === ss) {
                    serverSocket = null
                    _stats.value = _stats.value.copy(isRunning = false, bitrateMbps = 0.0)
                }
                log("Wired USB TCP receiver stopped")
            }
        }
    }

    private fun readFully(input: BufferedInputStream, dest: ByteArray, length: Int): Boolean {
        var offset = 0
        while (offset < length) {
            val n = input.read(dest, offset, length - offset)
            if (n < 0) return false
            offset += n
        }
        return true
    }

    @Synchronized
    fun resetClient() {
        try { activeClient?.close() } catch (_: Exception) {}
        activeClient = null
    }

    private fun stopInternal(clearExpectedIp: Boolean): Job? {
        if (clearExpectedIp) {
            expectedSenderIp = null
        }
        resetClient()
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        val job = receiveJob
        job?.cancel()
        receiveJob = null
        _stats.value = _stats.value.copy(isRunning = false, bitrateMbps = 0.0)
        return job
    }

    @Synchronized
    fun stop() {
        stopInternal(clearExpectedIp = true)
    }

    fun release() {
        stop()
        scope.coroutineContext[Job]?.cancel()
    }

    private fun log(msg: String) {
        if (BuildConfig.DEBUG) {
            Log.i(TAG, msg)
            println("[UsbMediaReceiver] $msg")
        }
        onLog("[USB] $msg")
    }
}
