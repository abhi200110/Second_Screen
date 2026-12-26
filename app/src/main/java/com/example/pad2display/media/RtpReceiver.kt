package com.example.pad2display.media

import android.os.Process
import android.util.Log
import com.example.pad2display.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

private const val TAG = "RtpReceiver"
const val DEFAULT_RTP_PORT = 19000

data class RtpReceiverStats(
    val isRunning: Boolean = false,
    val boundPort: Int = DEFAULT_RTP_PORT,
    val packetsReceived: Long = 0,
    val bytesReceived: Long = 0,
    val bitrateMbps: Double = 0.0,
    val packetsLost: Long = 0,
    val packetsOutOfOrder: Long = 0,
    val lastSender: String = "None"
)

class RtpReceiver(
    private val port: Int = DEFAULT_RTP_PORT,
    private val onLog: (String) -> Unit = {}
) {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    @Volatile
    private var socket: DatagramSocket? = null
    private var receiveJob: Job? = null

    var onDataPacket: ((data: ByteArray, offset: Int, length: Int) -> Unit)? = null
    var onRtpPacket: ((data: ByteArray, offset: Int, length: Int, markerBit: Boolean) -> Unit)? = null
    @Volatile
    var expectedSenderIp: String? = null

    private val _stats = MutableStateFlow(RtpReceiverStats(boundPort = port))
    val stats: StateFlow<RtpReceiverStats> = _stats.asStateFlow()

    fun start() {
        val prevJob: Job?
        synchronized(this) {
            if (_stats.value.isRunning && socket?.isBound == true && socket?.isClosed == false) {
                return
            }
            prevJob = stopLocked()
        }
        if (prevJob != null) {
            try {
                runBlocking { withTimeoutOrNull(400) { prevJob.cancelAndJoin() } }
            } catch (_: Exception) {}
        }

        val s = DatagramSocket(null)
        try {
            s.reuseAddress = true
            s.soTimeout = 1000
            s.receiveBufferSize = 6 * 1024 * 1024 // 6 MB receive buffer to prevent packet drops on 5 GHz bursts
            try {
                s.trafficClass = 0xB8 // DSCP EF (46) expedited forwarding priority
            } catch (_: Exception) {}
            s.bind(InetSocketAddress("0.0.0.0", port))
        } catch (e: Exception) {
            try { s.close() } catch (_: Exception) {}
            log("RTP Receiver bind error on :$port: ${e.message}")
            return
        }

        synchronized(this) {
            socket = s
            _stats.value = _stats.value.copy(
                isRunning = true,
                boundPort = port
            )
        }

        receiveJob = scope.launch {
            val tid = Process.myTid()
            val previousPriority = try {
                Process.getThreadPriority(tid).also {
                    Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
                }
            } catch (_: Throwable) {
                null
            }
            var totalPackets = 0L
            var totalBytes = 0L
            var windowBytes = 0L
            var windowTime = System.currentTimeMillis()
            var loggedMarkerObserved = false
            val seqTracker = RtpSequenceTracker()

            try {
                log("RTP UDP Receiver listening on 0.0.0.0:$port (buffer=${s.receiveBufferSize / 1024} KB)")

                val buffer = ByteArray(4096) // 4 KB buffer accommodating jumbo frames
                val packet = DatagramPacket(buffer, buffer.size)

                while (isActive && !s.isClosed) {
                    // Reset packet length before each receive to avoid DatagramSocket length truncation
                    packet.length = buffer.size
                    try {
                        s.receive(packet)
                    } catch (_: SocketTimeoutException) {
                        if (_stats.value.bitrateMbps != 0.0 ||
                            _stats.value.packetsReceived != totalPackets ||
                            _stats.value.packetsLost != seqTracker.totalLost ||
                            _stats.value.packetsOutOfOrder != seqTracker.totalOutOfOrder
                        ) {
                            _stats.value = _stats.value.copy(
                                packetsReceived = totalPackets,
                                bytesReceived = totalBytes,
                                bitrateMbps = 0.0,
                                packetsLost = seqTracker.totalLost,
                                packetsOutOfOrder = seqTracker.totalOutOfOrder
                            )
                        }
                        windowBytes = 0L
                        windowTime = System.currentTimeMillis()
                        continue
                    }
                    val len = packet.length
                    val senderIp = packet.address?.hostAddress
                    val sender = packet.socketAddress.toString()

                    // Sender IP authorization: drop unauthorized packets on shared LANs
                    val authorizedIp = expectedSenderIp
                    if (authorizedIp != null && senderIp != authorizedIp) {
                        continue
                    }

                    // Parse & validate RFC 3550 / RFC 2250 RTP header (V=2, PT=33, CSRC, Ext, Padding)
                    if (len < 12) continue
                    val b0 = buffer[0].toInt() and 0xFF
                    val version = (b0 ushr 6) and 0x03
                    if (version != 2) continue
                    val padding = (b0 and 0x20) != 0
                    val extension = (b0 and 0x10) != 0
                    val csrcCount = b0 and 0x0F
                    val b1 = buffer[1].toInt() and 0xFF
                    val markerBit = (b1 and 0x80) != 0
                    val payloadType = b1 and 0x7F
                    if (payloadType != 33) continue
                    if (markerBit && !loggedMarkerObserved) {
                        loggedMarkerObserved = true
                        log("Observed RTP Marker bit (M=1) on PT=33 stream")
                    }

                    var payloadOffset = 12 + (csrcCount * 4)
                    if (extension) {
                        if (payloadOffset + 4 > len) continue
                        val extWords = ((buffer[payloadOffset + 2].toInt() and 0xFF) shl 8) or
                            (buffer[payloadOffset + 3].toInt() and 0xFF)
                        payloadOffset += 4 + (extWords * 4)
                    }
                    var payloadEnd = len
                    if (padding) {
                        val padLen = buffer[len - 1].toInt() and 0xFF
                        if (padLen == 0 || payloadEnd - padLen < payloadOffset) continue
                        payloadEnd -= padLen
                    }
                    if (payloadEnd <= payloadOffset) continue

                    val seq = ((buffer[2].toInt() and 0xFF) shl 8) or (buffer[3].toInt() and 0xFF)
                    if (!seqTracker.record(seq)) {
                        continue
                    }

                    val rtpCb = onRtpPacket
                    if (rtpCb != null) {
                        rtpCb.invoke(buffer, payloadOffset, payloadEnd - payloadOffset, markerBit)
                    } else {
                        onDataPacket?.invoke(buffer, payloadOffset, payloadEnd - payloadOffset)
                    }

                    totalPackets++
                    totalBytes += len
                    windowBytes += len

                    val now = System.currentTimeMillis()
                    val elapsed = now - windowTime
                    if (elapsed >= 1000) {
                        val mbps = (windowBytes * 8.0) / (elapsed * 1000.0)
                        _stats.value = _stats.value.copy(
                            packetsReceived = totalPackets,
                            bytesReceived = totalBytes,
                            bitrateMbps = (mbps * 100).toLong() / 100.0,
                            packetsLost = seqTracker.totalLost,
                            packetsOutOfOrder = seqTracker.totalOutOfOrder,
                            lastSender = sender
                        )
                        windowBytes = 0L
                        windowTime = now
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isActive && socket === s) {
                    log("RTP Receiver exception: ${e.message}")
                }
            } finally {
                if (previousPriority != null) {
                    try {
                        Process.setThreadPriority(tid, previousPriority)
                    } catch (_: Throwable) {}
                }
                synchronized(this@RtpReceiver) {
                    if (socket === s) {
                        try { s.close() } catch (_: Exception) {}
                        socket = null
                        receiveJob = null
                        _stats.value = _stats.value.copy(isRunning = false, bitrateMbps = 0.0)
                        log("RTP Receiver stopped")
                    } else {
                        try { s.close() } catch (_: Exception) {}
                    }
                }
            }
        }
    }

    @Synchronized
    private fun stopLocked(): Job? {
        try {
            socket?.close()
        } catch (_: Exception) {}
        socket = null
        val job = receiveJob
        receiveJob = null
        job?.cancel()
        _stats.value = _stats.value.copy(
            isRunning = false,
            bitrateMbps = 0.0
        )
        return job
    }

    fun stop() {
        val job = synchronized(this) { stopLocked() }
        if (job != null) {
            try {
                runBlocking { withTimeoutOrNull(400) { job.cancelAndJoin() } }
            } catch (_: Exception) {}
        }
        log("RTP Receiver stopped")
    }

    fun release() {
        stop()
        scope.coroutineContext[Job]?.cancel()
    }

    private fun log(msg: String) {
        if (BuildConfig.DEBUG) {
            Log.i(TAG, msg)
            println("[RTP Receiver] $msg")
        }
        onLog("[RTP] $msg")
    }
}

/**
 * Zero-allocation 16-bit RTP sequence tracker with a 64-packet reorder window.
 * Decrements [totalLost] when a late out-of-order packet fills a previously recorded gap
 * and drops duplicate packets already seen inside the window.
 */
internal class RtpSequenceTracker {
    var totalLost: Long = 0L
        private set
    var totalOutOfOrder: Long = 0L
        private set

    private var lastSeq: Int = -1
    // Bit k (for k in 1..63) is 1 iff sequence (lastSeq - k) mod 65536 was skipped and not yet received.
    private var missingMask: Long = 0L

    /** Returns true if the packet should be processed, false if it is a duplicate. */
    fun record(rawSeq: Int): Boolean {
        val seq = rawSeq and 0xFFFF
        if (lastSeq < 0) {
            lastSeq = seq
            missingMask = 0L
            return true
        }
        val delta = (seq - lastSeq) and 0xFFFF
        return when {
            delta == 0 -> false
            delta == 1 -> {
                missingMask = missingMask shl 1
                lastSeq = seq
                true
            }
            delta in 2..32767 -> {
                totalLost += (delta - 1)
                missingMask = if (delta >= 64) {
                    -1L xor 1L // bits 1..63 all marked missing, bit 0 (new lastSeq) present
                } else {
                    val gapBits = ((1L shl (delta - 1)) - 1L) shl 1
                    (missingMask shl delta) or gapBits
                }
                lastSeq = seq
                true
            }
            else -> {
                // Out-of-order packet behind lastSeq
                val back = 65536 - delta
                if (back in 1..63) {
                    val bit = 1L shl back
                    if ((missingMask and bit) != 0L) {
                        missingMask = missingMask and bit.inv()
                        totalOutOfOrder++
                        if (totalLost > 0L) totalLost--
                        true
                    } else {
                        // Already received in window -> duplicate
                        false
                    }
                } else {
                    totalOutOfOrder++
                    true
                }
            }
        }
    }
}
