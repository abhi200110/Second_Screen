package com.example.pad2display.rtsp

import android.content.Context
import android.util.Log
import com.example.pad2display.BuildConfig
import com.example.pad2display.media.DEFAULT_RTP_PORT
import com.example.pad2display.service.NetworkMonitor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger

private const val TAG = "RtspEngine"
const val DEFAULT_RTSP_PORT = 7236

data class RtspEngineState(
    val isRunning: Boolean = false,
    val isConnected: Boolean = false,
    val isStreaming: Boolean = false,
    val mode: String = "IDLE", // "SERVER" or "CLIENT"
    val boundPort: Int = DEFAULT_RTSP_PORT,
    val remoteAddress: String = "None",
    val sessionId: String = "None",
    val presentationUrl: String = "None",
    val lastReceivedMessage: String = "None"
)

class RtspServer(
    private val context: Context? = null,
    private val defaultPort: Int = DEFAULT_RTSP_PORT,
    private val rtpPort: Int = DEFAULT_RTP_PORT,
    private val onStreamStarted: (remoteIp: String, rtpPort: Int) -> Unit = { _, _ -> },
    private val onStreamStopped: () -> Unit = {},
    private val onLog: (String) -> Unit = {}
) {
    private val scope = CoroutineScope(
        Dispatchers.IO + SupervisorJob() + CoroutineExceptionHandler { _, throwable ->
            if (throwable !is CancellationException) {
                log("Unhandled RTSP scope exception: ${throwable.message}")
            }
        }
    )
    @Volatile
    private var serverSocket: ServerSocket? = null
    private var serverJob: Job? = null
    private var clientJob: Job? = null
    private var sessionJob: Job? = null
    @Volatile
    private var activeSocket: Socket? = null

    private val _engineState = MutableStateFlow(RtspEngineState(boundPort = defaultPort))
    val serverState: StateFlow<RtspEngineState> = _engineState.asStateFlow()

    var resolutionPreference: com.example.pad2display.media.ResolutionPreference =
        com.example.pad2display.media.ResolutionPreference.FHD_1080P
    var latencyProfile: com.example.pad2display.media.LatencyProfile =
        com.example.pad2display.media.LatencyProfile.BALANCED

    @Volatile
    var expectedPeerIp: String? = null

    private val sinkCSeq = AtomicInteger(1)
    @Volatile
    private var lastM6CSeq = -1
    @Volatile
    private var lastM7CSeq = -1
    @Volatile
    private var currentPresentationUrl = ""
    @Volatile
    private var currentSessionId = ""
    @Volatile
    private var activeWriter: OutputStreamWriter? = null
    @Volatile
    private var activeRemoteIp: String = "127.0.0.1"
    private var keepAliveJob: Job? = null
    @Volatile
    private var lastIdrRequestTimeMs: Long = 0L
    @Volatile
    private var negotiatedUibcPort: Int? = null
    @Volatile
    private var uibcSettingEnabled = false
    @Volatile
    private var uibcUseHidc = true
    @Volatile
    private var uibcUseGeneric = false
    @Volatile
    private var teardownReceived = false

    companion object {
        internal fun isSameEndpoint(recordedRemote: String?, ip: String, port: Int): Boolean {
            return recordedRemote?.removePrefix("/") == "$ip:$port"
        }
    }

    /**
     * UIBC callbacks triggered when Source enables or disables the User Input Back Channel.
     */
    var onUibcNegotiated: ((remoteIp: String, port: Int) -> Unit)? = null
    var onUibcCategoriesSelected: ((useHidc: Boolean, useGeneric: Boolean) -> Unit)? = null
    var onUibcDisabled: (() -> Unit)? = null

    /**
     * Video codec callback triggered when Source selects H.264 (false) or H.265/HEVC (true).
     */
    var onVideoCodecSelected: ((isHevc: Boolean) -> Unit)? = null

    /**
     * Early peer authorization hook invoked upon M6 SETUP 200 OK (before M7 PLAY) so
     * media receivers can pre-authorize [remoteIp] with zero race window.
     */
    var onPeerSetupCompleted: ((remoteIp: String) -> Unit)? = null

    /**
     * Triggered when the remote Source terminates the stream cleanly via RTSP TEARDOWN
     * or `wfd_trigger_method: TEARDOWN`, distinguishing clean endings from unexpected drops.
     */
    var onCleanTeardown: (() -> Unit)? = null

    @Synchronized
    fun closeActiveSession() {
        try {
            activeSocket?.close()
        } catch (_: Exception) {}
        activeSocket = null
    }

    var is24GhzNetwork: () -> Boolean = { false }
    var isHevcSupported: () -> Boolean = { true }

    /**
     * Request an immediate IDR Keyframe from Windows Source (wfd_idr_request).
     * Rate-limited to 2000 ms (unless [force] is true) so constrained 2.4 GHz links
     * do not thrash encoder rate control and crush video sharpness.
     */
    @Synchronized
    fun requestIdrFrame(force: Boolean = false) {
        val writer = activeWriter ?: return
        val now = System.currentTimeMillis()
        if (!force && now - lastIdrRequestTimeMs < 2000L) {
            return
        }
        lastIdrRequestTimeMs = now
        val url = resolveStreamUrl(activeRemoteIp)
        val body = "wfd_idr_request\r\n"
        val bodyBytes = body.toByteArray(Charsets.UTF_8)
        scope.launch {
            try {
                val sentCSeq = allocateAndSend(writer) { cseq ->
                    buildString {
                        append("SET_PARAMETER $url RTSP/1.0\r\n")
                        append("CSeq: $cseq\r\n")
                        if (currentSessionId.isNotEmpty()) {
                            append("Session: $currentSessionId\r\n")
                        }
                        append("Content-Type: text/parameters\r\n")
                        append("Content-Length: ${bodyBytes.size}\r\n")
                        append("\r\n")
                        append(body)
                    }
                }
                log(">>> Dispatched IDR Keyframe Request (wfd_idr_request) to Windows Source (CSeq: $sentCSeq)")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("Failed to send IDR request: ${e.message}")
            }
        }
    }

    private fun sendMessage(writer: OutputStreamWriter, payload: String) {
        synchronized(writer) {
            writer.write(payload)
            writer.flush()
        }
    }

    private fun allocateAndSend(writer: OutputStreamWriter, buildPayload: (Int) -> String): Int {
        synchronized(writer) {
            val cseq = sinkCSeq.getAndIncrement()
            val payload = buildPayload(cseq)
            writer.write(payload)
            writer.flush()
            return cseq
        }
    }

    private fun startKeepAlive() {
        keepAliveJob?.cancel()
        keepAliveJob = scope.launch {
            while (isActive && _engineState.value.isStreaming) {
                delay(10000)
                val writer = activeWriter ?: break
                val url = resolveStreamUrl(activeRemoteIp)
                try {
                    val sentCSeq = allocateAndSend(writer) { cseq ->
                        buildString {
                            append("GET_PARAMETER $url RTSP/1.0\r\n")
                            append("CSeq: $cseq\r\n")
                            if (currentSessionId.isNotEmpty()) {
                                append("Session: $currentSessionId\r\n")
                            }
                            append("\r\n")
                        }
                    }
                    log(">>> Dispatched M16 Keep-Alive probe to Windows Source (CSeq: $sentCSeq)")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log("Keep-alive dispatch error: ${e.message}")
                }
            }
        }
    }

    /**
     * Start RTSP Server for Mode 2 (Wi-Fi Direct P2P) or Mode 1 (MS-MICE):
     * Listens on 0.0.0.0:port waiting for Windows Source to connect in.
     */
    @Synchronized
    fun start(port: Int = defaultPort) {
        clientJob?.cancel()
        clientJob = null
        val currentSs = serverSocket
        if ((currentSs != null && currentSs.isBound && !currentSs.isClosed && currentSs.localPort == port) ||
            (serverJob?.isActive == true && (currentSs == null || currentSs.localPort == port))
        ) {
            log("RTSP Server already active on 0.0.0.0:$port")
            return
        }

        val previousJob = serverJob
        previousJob?.cancel()
        try {
            serverSocket?.close()
        } catch (_: Exception) {}
        serverSocket = null

        serverJob = scope.launch {
            try {
                previousJob?.join()
            } catch (_: Exception) {}
            var ss: ServerSocket? = null
            try {
                // Retry bind with backoff in case port was recently released (eliminates EADDRINUSE race)
                var bindSuccess = false
                var lastBindEx: Exception? = null
                for (attempt in 1..5) {
                    if (!isActive) break
                    var candidate: ServerSocket? = null
                    try {
                        candidate = ServerSocket()
                        candidate.reuseAddress = true
                        candidate.bind(InetSocketAddress("0.0.0.0", port))
                        if (!isActive) {
                            candidate.close()
                            break
                        }
                        ss = candidate
                        serverSocket = ss
                        bindSuccess = true
                        break
                    } catch (e: Exception) {
                        try { candidate?.close() } catch (_: Exception) {}
                        lastBindEx = e
                        delay(250)
                    }
                }
                if (!bindSuccess || ss == null) {
                    throw lastBindEx ?: IllegalStateException("Failed to bind RTSP ServerSocket to port $port")
                }

                _engineState.value = _engineState.value.copy(
                    isRunning = true,
                    mode = "SERVER",
                    boundPort = port
                )
                log("RTSP Server listening on 0.0.0.0:$port (Waiting for Windows Source)")

                while (isActive && !ss.isClosed) {
                    val clientSocket = try {
                        ss.accept()
                    } catch (e: Exception) {
                        break
                    }
                    val peerHost = clientSocket.inetAddress?.hostAddress
                    val pinnedPeer = expectedPeerIp
                    if (pinnedPeer != null && peerHost != pinnedPeer) {
                        log("Rejected unauthorized RTSP connection from $peerHost (expected authorized peer $pinnedPeer)")
                        try { clientSocket.close() } catch (_: Exception) {}
                        continue
                    }
                    val currentActive = activeSocket
                    if (currentActive != null && !currentActive.isClosed && peerHost != activeRemoteIp) {
                        log("Rejected preempting RTSP connection from $peerHost while session with $activeRemoteIp is active")
                        try { clientSocket.close() } catch (_: Exception) {}
                        continue
                    }

                    log("Accepted RTSP connection from ${clientSocket.remoteSocketAddress}")
                    val previous = activeSocket
                    val prevSession = sessionJob
                    activeSocket = clientSocket
                    activeRemoteIp = peerHost ?: "127.0.0.1"
                    if (previous != null && previous !== clientSocket) {
                        try {
                            previous.close()
                        } catch (_: Exception) {}
                    }
                    prevSession?.cancel()
                    sessionJob = launch {
                        try {
                            prevSession?.join()
                        } catch (_: Exception) {}
                        try {
                            handleSession(clientSocket, isClient = false)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            log("RTSP Session error: ${e.message}")
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isActive) {
                    log("RTSP Server error: ${e.message}")
                }
            } finally {
                try {
                    ss?.close()
                } catch (_: Exception) {}
                serverSocket = null
                _engineState.value = _engineState.value.copy(
                    isRunning = false,
                    isConnected = false,
                    isStreaming = false
                )
                log("RTSP Server loop ended")
            }
        }
    }

    /**
     * Connect RTSP Client to Windows Source:
     * Connects out to Windows Source on sourceIp:sourceRtspPort.
     * Retries for up to 45 seconds to accommodate Wi-Fi Direct L2 and DHCP lease negotiation.
     * Automatically binds socket to the local P2P interface IP to enforce correct kernel routing.
     */
    @Synchronized
    fun connectAsClient(
        sourceIp: String,
        sourceRtspPort: Int,
        maxRetries: Int = 45,
        retryDelayMs: Long = 1000,
        preferP2p: Boolean = false
    ) {
        val targetAddress = "$sourceIp:$sourceRtspPort"
        if (_engineState.value.mode == "CLIENT" && isSameEndpoint(_engineState.value.remoteAddress, sourceIp, sourceRtspPort)) {
            if (_engineState.value.isConnected && activeSocket?.isConnected == true && activeSocket?.isClosed == false) {
                log("RTSP Client already connected to $targetAddress")
                return
            }
            if (clientJob?.isActive == true) {
                log("RTSP Client connection already in progress to $targetAddress")
                return
            }
        }

        serverJob?.cancel()
        try {
            serverSocket?.close()
        } catch (_: Exception) {}
        serverSocket = null
        clientJob?.cancel()
        try {
            activeSocket?.close()
        } catch (_: Exception) {}
        activeSocket = null

        clientJob = scope.launch {
            _engineState.value = _engineState.value.copy(
                isRunning = true,
                mode = "CLIENT",
                remoteAddress = "$sourceIp:$sourceRtspPort"
            )
            log("Connecting RTSP Client to Windows Source at $sourceIp:$sourceRtspPort...")

            var socket: Socket? = null
            var connected = false

            for (attempt in 1..maxRetries) {
                if (!isActive) break
                val s = Socket()
                try {
                    s.tcpNoDelay = true
                    s.reuseAddress = true

                    // Enforce local interface and Android Network routing (for multi-homed P2P vs wlan0)
                    NetworkMonitor.bindSocketToDestinationNetwork(context, s, sourceIp, preferP2p = preferP2p) { msg ->
                        log(msg)
                    }

                    // Connect with 2000ms timeout
                    s.connect(InetSocketAddress(sourceIp, sourceRtspPort), 2000)
                    socket = s
                    activeSocket = s
                    connected = true
                    log(">>> RTSP Client CONNECTED to Windows Source at $sourceIp:$sourceRtspPort on attempt $attempt!")
                    break
                } catch (e: CancellationException) {
                    try { s.close() } catch (_: Exception) {}
                    throw e
                } catch (e: Exception) {
                    try {
                        s.close()
                    } catch (_: Exception) {}
                    if (attempt % 5 == 0 || attempt == 1) {
                        log("Connect attempt $attempt/$maxRetries to $sourceIp:$sourceRtspPort: ${e.message}")
                    }
                    if (attempt < maxRetries) {
                        delay(retryDelayMs)
                    }
                }
            }

            if (!connected || socket == null) {
                log("Failed to connect RTSP Client to $sourceIp:$sourceRtspPort after $maxRetries attempts")
                _engineState.value = _engineState.value.copy(
                    isConnected = false,
                    isStreaming = false
                )
                return@launch
            }

            _engineState.value = _engineState.value.copy(isConnected = true)
            handleSession(socket, isClient = true)
        }
    }

    @Synchronized
    fun stop() {
        keepAliveJob?.cancel()
        keepAliveJob = null
        activeWriter = null

        try {
            serverSocket?.close()
        } catch (_: Exception) {}
        serverSocket = null

        try {
            activeSocket?.close()
        } catch (_: Exception) {}
        activeSocket = null

        serverJob?.cancel()
        serverJob = null
        clientJob?.cancel()
        clientJob = null

        _engineState.value = _engineState.value.copy(
            isRunning = false,
            isConnected = false,
            isStreaming = false,
            mode = "IDLE",
            sessionId = "None",
            presentationUrl = "None"
        )
        currentSessionId = ""
        currentPresentationUrl = ""
        negotiatedUibcPort = null
        uibcSettingEnabled = false
        uibcUseHidc = true
        uibcUseGeneric = false
        onStreamStopped()
        log("RTSP Engine stopped")
    }

    fun release() {
        stop()
        scope.coroutineContext[Job]?.cancel()
    }

    private fun readRtspLine(input: BufferedInputStream, maxBytes: Int = 2048): String? {
        val lineBuf = ByteArrayOutputStream(128)
        var b = input.read()
        if (b == -1) return null
        while (b != -1) {
            if (b == '\n'.code) {
                break
            }
            if (b != '\r'.code) {
                if (lineBuf.size() >= maxBytes) {
                    throw IllegalArgumentException("RTSP header line exceeded $maxBytes bytes")
                }
                lineBuf.write(b)
            }
            b = input.read()
        }
        return lineBuf.toString(Charsets.UTF_8.name())
    }

    private fun readExactBytes(input: BufferedInputStream, count: Int): ByteArray? {
        val out = ByteArray(count)
        var readTotal = 0
        while (readTotal < count) {
            val n = input.read(out, readTotal, count - readTotal)
            if (n < 0) return null
            readTotal += n
        }
        return out
    }

    private suspend fun handleSession(socket: Socket, isClient: Boolean) = withContext(Dispatchers.IO) {
        val remoteIp = socket.inetAddress.hostAddress ?: "127.0.0.1"
        val remoteAddr = "$remoteIp:${socket.port}"

        // Reset session-scoped state on entry so overlapping reconnects never inherit stale state
        keepAliveJob?.cancel()
        keepAliveJob = null
        currentSessionId = ""
        currentPresentationUrl = ""
        negotiatedUibcPort = null
        uibcSettingEnabled = false
        uibcUseHidc = true
        uibcUseGeneric = false
        teardownReceived = false
        lastM6CSeq = -1
        lastM7CSeq = -1

        var receivedAnyMessage = false
        var fallbackM1Job: Job? = null

        try {
            socket.tcpNoDelay = true
            socket.soTimeout = 45000 // 45-second timeout (4x 10s keep-alive interval) prevents transient Wi-Fi drop outs
            val input = BufferedInputStream(socket.getInputStream())
            val writer = OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8)
            activeWriter = writer
            activeRemoteIp = remoteIp
            _engineState.value = _engineState.value.copy(
                isConnected = true,
                remoteAddress = remoteAddr
            )

            // When connecting to Windows Source, the Source normally initiates M1 (OPTIONS) immediately.
            // If Source does not send M1 within 1.5s, proactively send M1 so neither side stalls.
            if (isClient) {
                fallbackM1Job = scope.launch {
                    delay(1500)
                    if (!receivedAnyMessage && isActive && socket.isConnected && !socket.isClosed && activeWriter === writer) {
                        log("Waiting for Source M1 timed out (1.5s); proactively sending M1 (OPTIONS)...")
                        try {
                            var sentText = ""
                            allocateAndSend(writer) { cseq ->
                                sentText = "OPTIONS * RTSP/1.0\r\nCSeq: $cseq\r\nRequire: org.wfa.wfd1.0\r\n\r\n"
                                sentText
                            }
                            log("Sent proactive M1 (OPTIONS) to Source:\n$sentText")
                        } catch (_: Exception) {}
                    }
                }
            }

            while (isActive && socket.isConnected && !socket.isClosed) {
                val lines = mutableListOf<String>()
                var line: String?

                // Read RTSP header lines with line-count bound (max 64) to prevent header-flood DoS
                while (readRtspLine(input).also { line = it } != null) {
                    if (line!!.isEmpty()) break
                    if (lines.size >= 64) {
                        throw IllegalArgumentException("RTSP header count exceeded 64 lines")
                    }
                    lines.add(line!!)
                }

                if (lines.isEmpty()) {
                    break
                }

                receivedAnyMessage = true
                fallbackM1Job?.cancel()

                val headerText = lines.joinToString("\n")
                log("Received from $remoteAddr:\n$headerText")

                // Check for Content-Length with upper-bound clamp (max 64 KB) to prevent OOM DoS
                val rawContentLength = lines.firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
                    ?.substringAfter(":")?.trim()?.toIntOrNull() ?: 0
                val contentLength = rawContentLength.coerceIn(0, 65536)
                if (rawContentLength > 65536) {
                    log("Warning: Content-Length $rawContentLength exceeded max allowed 65536 bytes; clamped.")
                }

                val body = if (contentLength > 0) {
                    val bodyBytes = readExactBytes(input, contentLength)
                    if (bodyBytes == null) {
                        log("RTSP peer closed connection mid-body (expected $contentLength bytes)")
                        break
                    }
                    String(bodyBytes, Charsets.UTF_8)
                } else ""

                if (body.isNotEmpty()) {
                    log("Received Body ($contentLength bytes):\n$body")
                }

                val firstLine = lines.firstOrNull() ?: continue
                _engineState.value = _engineState.value.copy(
                    lastReceivedMessage = firstLine
                )

                // Dispatch handling: any status line starting with RTSP/ is a response, never a request
                if (firstLine.startsWith("RTSP/", ignoreCase = true)) {
                    val keepSession = handleRtspResponse(lines, writer, remoteIp)
                    if (!keepSession) break
                } else {
                    // Incoming Request from Source (e.g. M1, M3, M4, M5, M16 Keep-Alive, TEARDOWN)
                    val response = handleRtspRequest(lines, body, writer, remoteIp)
                    if (response != null) {
                        sendMessage(writer, response)
                        log("Sent response to $remoteAddr (${response.lineSequence().firstOrNull().orEmpty()})")
                    }
                    if (teardownReceived) {
                        break
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("Session with $remoteAddr error: ${e.message}")
        } finally {
            fallbackM1Job?.cancel()
            try {
                socket.close()
            } catch (_: Exception) {}
            if (activeSocket === socket) {
                keepAliveJob?.cancel()
                keepAliveJob = null
                negotiatedUibcPort = null
                uibcSettingEnabled = false
                uibcUseHidc = true
                uibcUseGeneric = false
                currentSessionId = ""
                currentPresentationUrl = ""
                activeWriter = null
                activeSocket = null
                _engineState.value = _engineState.value.copy(
                    isConnected = false,
                    isStreaming = false,
                    sessionId = "None",
                    presentationUrl = "None"
                )
                if (teardownReceived && onCleanTeardown != null) {
                    onCleanTeardown?.invoke()
                } else {
                    onStreamStopped()
                }
            }
            log("Session disconnected: $remoteAddr")
        }
    }

    private suspend fun handleRtspRequest(
        lines: List<String>,
        body: String,
        writer: OutputStreamWriter,
        remoteIp: String
    ): String? {
        val requestLine = lines.firstOrNull() ?: return null
        val parts = requestLine.split(" ")
        if (parts.size < 3) return null

        val method = parts[0].uppercase()
        val uri = parts[1]
        val rawCSeq = lines.firstOrNull { it.startsWith("CSeq:", ignoreCase = true) }
            ?.substringAfter(":")?.trim() ?: "1"
        // Sanitize CSeq to prevent CRLF injection and response splitting
        val cSeq = rawCSeq.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(32).ifEmpty { "1" }

        // Extract presentation URL if present in request or body (only accept if host matches peer remoteIp)
        if (uri.startsWith("rtsp://", ignoreCase = true) && isAllowedPresentationUrl(uri, remoteIp)) {
            currentPresentationUrl = uri
            _engineState.value = _engineState.value.copy(presentationUrl = uri)
        }
        val urlMatch = Regex("wfd_presentation_URL:\\s*(rtsp://[^\\s]+)").find(body)
        if (urlMatch != null) {
            val candidateUrl = urlMatch.groupValues[1]
            if (isAllowedPresentationUrl(candidateUrl, remoteIp)) {
                currentPresentationUrl = candidateUrl
                _engineState.value = _engineState.value.copy(presentationUrl = currentPresentationUrl)
            } else {
                log("Ignored wfd_presentation_URL with mismatched host: $candidateUrl (expected $remoteIp)")
            }
        }

        return when (method) {
            // Stage 3 / M1: Windows Source sends OPTIONS to Sink
            // Per WFD spec: Sink responds 200 OK, then immediately sends M2 OPTIONS back
            "OPTIONS" -> {
                val m1Response = buildString {
                    append("RTSP/1.0 200 OK\r\n")
                    append("CSeq: $cSeq\r\n")
                    append("Public: org.wfa.wfd1.0, GET_PARAMETER, SET_PARAMETER\r\n")
                    append("Server: Pad2-Miracast-Sink/1.0\r\n")
                    append("\r\n")
                }

                // Send 200 OK response to M1 first
                sendMessage(writer, m1Response)
                log("Sent M1 Response (200 OK) to Source")

                // Stage 4 / M2: Sink sends its own OPTIONS request to Source
                // Source waits for M2 before proceeding to M3!
                var sentM2 = ""
                allocateAndSend(writer) { m2CSeq ->
                    sentM2 = buildString {
                        append("OPTIONS * RTSP/1.0\r\n")
                        append("CSeq: $m2CSeq\r\n")
                        append("Require: org.wfa.wfd1.0\r\n")
                        append("\r\n")
                    }
                    sentM2
                }
                log(">>> Sent M2 (OPTIONS) to Source:\n$sentM2")

                null // Already sent response + M2 directly via writer
            }

            // Stage 5 / M3 or Stage 9 / M16 Keep-Alive:
            "GET_PARAMETER" -> {
                if (body.trim().isEmpty()) {
                    // M16 Keep-Alive probe from Windows Source:
                    // MUST return 200 OK with Session header per WFD specification!
                    log(">>> Received Keep-Alive (M16 GET_PARAMETER) from Source! Sending 200 OK...")
                    buildString {
                        append("RTSP/1.0 200 OK\r\n")
                        append("CSeq: $cSeq\r\n")
                        if (currentSessionId.isNotEmpty()) {
                            append("Session: $currentSessionId\r\n")
                        }
                        append("\r\n")
                    }
                } else {
                    // M3 Capabilities Query:
                    log(">>> Received M3 Capabilities Query from Source. Responding with Sink capabilities...")
                    val capBody = buildCapabilitiesResponse(body)
                    buildString {
                        append("RTSP/1.0 200 OK\r\n")
                        append("CSeq: $cSeq\r\n")
                        append("Content-Type: text/parameters\r\n")
                        append("Content-Length: ${capBody.toByteArray(Charsets.UTF_8).size}\r\n")
                        append("\r\n")
                        append(capBody)
                    }
                }
            }

            // Stage 6 / M4 & M5 or M14: Windows sets format, triggers SETUP, or configures UIBC
            "SET_PARAMETER" -> {
                // Video codec selection signaled by Source (parse codec byte explicitly per MS-WFDPE)
                val codecMatch = Regex("microsoft_video_codecs:\\s*([0-9a-fA-F]{2})\\b", RegexOption.IGNORE_CASE).find(body)
                if (codecMatch != null) {
                    val isHevc = codecMatch.groupValues[1] == "01"
                    log(">>> Windows Source signaled video codec selection via SET_PARAMETER: isHevc=$isHevc")
                    onVideoCodecSelected?.invoke(isHevc)
                }

                // Stage 6 / M4 or M14: User Input Back Channel (UIBC) negotiation
                if (body.contains("wfd_uibc", ignoreCase = true)) {
                    log(">>> Received UIBC parameter in SET_PARAMETER:\n${body.trim()}")
                    val catMatch = Regex("input_category_list=([^;\\r\\n]+)", RegexOption.IGNORE_CASE).find(body)
                    if (catMatch != null) {
                        val rawCat = catMatch.groupValues[1].trim()
                        if (rawCat.equals("none", ignoreCase = true)) {
                            uibcUseHidc = false
                            uibcUseGeneric = false
                        } else {
                            val cats = rawCat
                                .split(",")
                                .map { it.trim().uppercase() }
                                .filter { it.isNotEmpty() && it != "NONE" }
                            if (cats.isNotEmpty()) {
                                uibcUseHidc = "HIDC" in cats
                                uibcUseGeneric = "GENERIC" in cats
                            }
                        }
                    }
                    val genericCapMatch = Regex("generic_cap_list=([^;\\r\\n]+)", RegexOption.IGNORE_CASE).find(body)
                    if (genericCapMatch != null && genericCapMatch.groupValues[1].trim().equals("none", ignoreCase = true)) {
                        uibcUseGeneric = false
                    }
                    val hidcCapMatch = Regex("hidc_cap_list=([^;\\r\\n]+)", RegexOption.IGNORE_CASE).find(body)
                    if (hidcCapMatch != null && hidcCapMatch.groupValues[1].trim().equals("none", ignoreCase = true)) {
                        uibcUseHidc = false
                    }

                    val portMatch = Regex("port=([^;\\r\\n]+)", RegexOption.IGNORE_CASE).find(body)
                    if (portMatch != null) {
                        val rawPort = portMatch.groupValues[1].trim()
                        if (rawPort.equals("none", ignoreCase = true)) {
                            negotiatedUibcPort = null
                        } else {
                            val candidatePort = rawPort.toIntOrNull()
                            if (candidatePort != null && candidatePort in 1..65535) {
                                negotiatedUibcPort = candidatePort
                                log(">>> Detected UIBC port in SET_PARAMETER: $negotiatedUibcPort")
                            } else {
                                log("Ignored out-of-range UIBC port in SET_PARAMETER: $rawPort")
                            }
                        }
                    }

                    val isEnable = Regex("wfd_uibc_setting:\\s*enable", RegexOption.IGNORE_CASE).containsMatchIn(body)
                    val isDisable = Regex("wfd_uibc_setting:\\s*disable", RegexOption.IGNORE_CASE).containsMatchIn(body)
                    if (isEnable) {
                        uibcSettingEnabled = true
                    } else if (isDisable) {
                        uibcSettingEnabled = false
                    }

                    val targetPort = negotiatedUibcPort
                    val hasActiveCategory = uibcUseHidc || uibcUseGeneric
                    if (isDisable) {
                        log(">>> UIBC Disabled by Source")
                        onUibcDisabled?.invoke()
                    } else if (!hasActiveCategory) {
                        log(">>> UIBC has no active input categories (HIDC=false, GENERIC=false); disabling UIBC")
                        onUibcDisabled?.invoke()
                    } else if (uibcSettingEnabled && targetPort != null && targetPort in 1..65535) {
                        log(">>> UIBC Enabled by Source on port $targetPort (HIDC=$uibcUseHidc, GENERIC=$uibcUseGeneric)! Triggering UIBC connection to $remoteIp:$targetPort...")
                        onUibcCategoriesSelected?.invoke(uibcUseHidc, uibcUseGeneric)
                        onUibcNegotiated?.invoke(remoteIp, targetPort)
                    }
                }

                val isTriggerSetup = body.contains("wfd_trigger_method: SETUP", ignoreCase = true) ||
                        body.contains("wfd_trigger_method: play", ignoreCase = true) ||
                        body.contains("wfd_trigger_method: setup", ignoreCase = true)

                val isTriggerTeardown = body.contains("wfd_trigger_method: TEARDOWN", ignoreCase = true)

                // First build 200 OK to acknowledge the SET_PARAMETER
                val okResponse = buildString {
                    append("RTSP/1.0 200 OK\r\n")
                    append("CSeq: $cSeq\r\n")
                    append("\r\n")
                }

                if (isTriggerSetup) {
                    log(">>> Stage 6 Complete: Received wfd_trigger_method: SETUP! Sending 200 OK, then launching M6 (SETUP)...")
                    // Flush 200 OK response first
                    sendMessage(writer, okResponse)

                    // Immediately fire Stage 7: M6 (SETUP) safely with exception handling
                    scope.launch {
                        try {
                            delay(50) // Small yield to let 200 OK reach Windows network stack
                            if (activeWriter === writer) {
                                sendM6Setup(writer, remoteIp)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            log("M6 SETUP dispatch error: ${e.message}")
                        }
                    }
                    return null
                }

                if (isTriggerTeardown) {
                    log(">>> Received wfd_trigger_method: TEARDOWN from Source! Closing stream cleanly...")
                    teardownReceived = true
                    _engineState.value = _engineState.value.copy(isStreaming = false)
                    onUibcDisabled?.invoke()
                    return okResponse
                }

                okResponse
            }

            // Stage 9: TEARDOWN
            "TEARDOWN" -> {
                log(">>> Received TEARDOWN from Source! Stopping media stream cleanly...")
                teardownReceived = true
                _engineState.value = _engineState.value.copy(isStreaming = false)
                onUibcDisabled?.invoke()
                buildString {
                    append("RTSP/1.0 200 OK\r\n")
                    append("CSeq: $cSeq\r\n")
                    append("\r\n")
                }
            }

            else -> {
                log("Unhandled RTSP request method: $method (returning 501 Not Implemented)")
                buildString {
                    append("RTSP/1.0 501 Not Implemented\r\n")
                    append("CSeq: $cSeq\r\n")
                    append("\r\n")
                }
            }
        }
    }

    /**
     * Handle RTSP responses from Windows Source.
     * Returns false if the session must be terminated (e.g. fatal 454 Session Not Found).
     */
    private suspend fun handleRtspResponse(
        lines: List<String>,
        writer: OutputStreamWriter,
        remoteIp: String
    ): Boolean {
        val statusLine = lines.firstOrNull() ?: return true
        val statusCode = Regex("^RTSP/\\d+\\.\\d+\\s+(\\d{3})", RegexOption.IGNORE_CASE)
            .find(statusLine)?.groupValues?.get(1)?.toIntOrNull()
        val respCSeq = lines.firstOrNull { it.startsWith("CSeq:", ignoreCase = true) }
            ?.substringAfter(":")?.trim()?.toIntOrNull()

        if (statusCode != 200) {
            log("Received non-200 RTSP response from Source: $statusLine")
            // Fatal session-state errors tear down cleanly; non-fatal errors (e.g. 501) keep session alive
            return statusCode != 454 && statusCode != 455
        }

        // Check if this is M2 response (200 OK with Public header — Source's capabilities)
        val publicLine = lines.firstOrNull { it.startsWith("Public:", ignoreCase = true) }
        if (publicLine != null && currentSessionId.isEmpty()) {
            log(">>> M2 Response received from Source! Public: ${publicLine.substringAfter(":").trim()}")
            log(">>> Stage 4 Complete: Sink <-> Source OPTIONS exchange done. Waiting for M3 (GET_PARAMETER)...")
            return true
        }

        // Check if this response contains Session AND Transport header (Response to M6 SETUP)
        val sessionLine = lines.firstOrNull { it.startsWith("Session:", ignoreCase = true) }
        val transportLine = lines.firstOrNull { it.startsWith("Transport:", ignoreCase = true) }
        val matchesM6CSeq = lastM6CSeq == -1 || respCSeq == null || respCSeq == lastM6CSeq
        if (sessionLine != null && transportLine != null && currentSessionId.isEmpty() && matchesM6CSeq) {
            val sessionVal = sessionLine.substringAfter(":").trim().substringBefore(";")
            currentSessionId = sessionVal
            _engineState.value = _engineState.value.copy(sessionId = sessionVal)
            onPeerSetupCompleted?.invoke(remoteIp)
            log(">>> Stage 7 Part 1 Complete: Received Session ID: '$sessionVal'! Now sending M7 (PLAY)...")

            // Send Stage 7 Part 2: M7 (PLAY)
            sendM7Play(writer, remoteIp)
            return true
        }

        // Check if this is the response to M7 PLAY (strictly CSeq-correlated when lastM7CSeq was recorded)
        val hasRange = lines.any { it.startsWith("Range:", ignoreCase = true) }
        val matchesM7CSeq = lastM7CSeq == -1 || respCSeq == null || respCSeq == lastM7CSeq
        if (matchesM7CSeq && (hasRange || (currentSessionId.isNotEmpty() && !_engineState.value.isStreaming))) {
            val activePort = rtpPort
            log(">>> Stage 7 & 8 Complete: PLAY acknowledged by Windows Source! Streaming is LIVE on UDP port $activePort!")
            _engineState.value = _engineState.value.copy(isStreaming = true)
            onStreamStarted(remoteIp, activePort)
            startKeepAlive()

            // Post-PLAY: Re-verify and trigger UIBC connection if enabled and port was negotiated
            if (uibcSettingEnabled) {
                negotiatedUibcPort?.let { port ->
                    if (port > 0) {
                        if (uibcUseHidc || uibcUseGeneric) {
                            log(">>> Post-PLAY: Ensuring UIBC connection active to $remoteIp:$port...")
                            onUibcCategoriesSelected?.invoke(uibcUseHidc, uibcUseGeneric)
                            onUibcNegotiated?.invoke(remoteIp, port)
                        } else {
                            log(">>> Post-PLAY: Skipping UIBC connection (HIDC=false, GENERIC=false)")
                            onUibcDisabled?.invoke()
                        }
                    }
                }
            }
            return true
        }
        return true
    }

    /**
     * Stage 7 Part 1: Send M6 SETUP to Windows Source
     */
    private suspend fun sendM6Setup(writer: OutputStreamWriter, remoteIp: String) = withContext(Dispatchers.IO) {
        val setupUrl = resolveStreamUrl(remoteIp)
        val transportHeader = "Transport: RTP/AVP/UDP;unicast;client_port=$rtpPort\r\n"

        var sentM6 = ""
        lastM6CSeq = allocateAndSend(writer) { cseq ->
            sentM6 = buildString {
                append("SETUP $setupUrl RTSP/1.0\r\n")
                append("CSeq: $cseq\r\n")
                append(transportHeader)
                append("\r\n")
            }
            sentM6
        }
        log(">>> Dispatched M6 (SETUP):\n$sentM6")
    }

    /**
     * Stage 7 Part 2: Send M7 PLAY to Windows Source
     */
    private suspend fun sendM7Play(writer: OutputStreamWriter, remoteIp: String) = withContext(Dispatchers.IO) {
        val playUrl = resolveStreamUrl(remoteIp)
        var sentM7 = ""
        lastM7CSeq = allocateAndSend(writer) { cseq ->
            sentM7 = buildString {
                append("PLAY $playUrl RTSP/1.0\r\n")
                append("CSeq: $cseq\r\n")
                append("Session: $currentSessionId\r\n")
                append("\r\n")
            }
            sentM7
        }
        log(">>> Dispatched M7 (PLAY):\n$sentM7")
    }

    private fun isLoopbackHost(host: String): Boolean {
        val normalized = host.substringBefore("%").trim().lowercase()
        return normalized == "localhost" ||
            normalized == "127.0.0.1" ||
            normalized == "::1" ||
            normalized == "0:0:0:0:0:0:0:1"
    }

    internal fun isAllowedPresentationUrl(url: String, remoteIp: String): Boolean {
        return try {
            val host = URI(url).host ?: return false
            if (host.equals(remoteIp, ignoreCase = true)) return true
            isLoopbackHost(remoteIp) && isLoopbackHost(host)
        } catch (_: Exception) {
            false
        }
    }

    private fun resolveStreamUrl(remoteIp: String): String {
        val urlHasLoopback = currentPresentationUrl.contains("localhost", ignoreCase = true) ||
            currentPresentationUrl.contains("127.0.0.1")
        val canUsePresentedUrl = currentPresentationUrl.startsWith("rtsp://", ignoreCase = true) &&
            (!urlHasLoopback || isLoopbackHost(remoteIp))
        return if (canUsePresentedUrl) {
            if (currentPresentationUrl.endsWith("/streamid=0")) {
                currentPresentationUrl
            } else {
                "${currentPresentationUrl.trimEnd('/')}/streamid=0"
            }
        } else {
            "rtsp://$remoteIp/wfd1.0/streamid=0"
        }
    }

    private fun buildCapabilitiesResponse(requestBody: String = ""): String {
        return buildString {
            // Video formats based on active ResolutionPreference (3K Native, 1080p, 1200p, 720p, or Auto)
            append(resolutionPreference.wfdVideoFormats)
            append("wfd_audio_codecs: LPCM 00000003 00, AAC 00000007 00\r\n")
            // Port1 MUST be 0 per AOSP WifiDisplaySource.cpp:800!
            append("wfd_client_rtp_ports: RTP/AVP/UDP;unicast $rtpPort 0 mode=play\r\n")
            append("wfd_content_protection: none\r\n")
            append("wfd_uibc_capability: input_category_list=GENERIC, HIDC;generic_cap_list=Keyboard, Mouse, SingleTouch, MultiTouch;hidc_cap_list=Keyboard/USB, Mouse/USB, SingleTouch/USB, MultiTouch/USB;port=none\r\n")
            append("wfd_connector_type: 05\r\n")
            append("wfd_standby_resume_capability: none\r\n")

            // Extended Display Identification Data (EDID) for 3K 3000x2120 / custom modes
            val edid = resolutionPreference.edidPayload
            if (edid != null) {
                append("wfd_display_edid: 0001 $edid\r\n")
            } else if (requestBody.contains("wfd_display_edid", ignoreCase = true)) {
                append("wfd_display_edid: none\r\n")
            }

            if (requestBody.contains("microsoft", ignoreCase = true)) {
                append("microsoft_format_change_capability: supported\r\n")
                append("microsoft_diagnostics_capability: none\r\n")
                if (requestBody.contains("microsoft_video_codecs", ignoreCase = true) && isHevcSupported()) {
                    // MS-WFDPE 2.2.2.1: Codec 01 = HEVC, mask 00000003 = Main & Main 10 profile
                    append("microsoft_video_codecs: 01 00000003\r\n")
                }
                if (requestBody.contains("microsoft_video_formats", ignoreCase = true)) {
                    append("microsoft_video_formats: 0000001fffff\r\n")
                }
                if (requestBody.contains("microsoft_max_bitrate", ignoreCase = true)) {
                    val maxBitrate = if (is24GhzNetwork()) {
                        minOf(latencyProfile.maxBitrateKbps, 12_000)
                    } else {
                        latencyProfile.maxBitrateKbps
                    }
                    append("microsoft_max_bitrate: $maxBitrate\r\n")
                }
            }
        }
    }

    private fun log(message: String) {
        onLog("[RTSP] $message")
    }
}
