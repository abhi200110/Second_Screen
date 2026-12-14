package com.example.pad2display.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.net.wifi.WifiManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.view.Surface
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import com.example.pad2display.BuildConfig
import com.example.pad2display.MainActivity
import com.example.pad2display.R
import com.example.pad2display.media.AoaAccessoryTransport
import com.example.pad2display.media.AudioPlayer
import com.example.pad2display.media.DEFAULT_RTP_PORT
import com.example.pad2display.media.DEFAULT_USB_TCP_PORT
import com.example.pad2display.media.ResolutionPreference
import com.example.pad2display.media.RtpReceiver
import com.example.pad2display.media.RtpReceiverStats
import com.example.pad2display.media.TcpMediaReceiver
import com.example.pad2display.media.TsDemuxer
import com.example.pad2display.media.VideoDecoder
import com.example.pad2display.media.VideoFormatInfo
import com.example.pad2display.mice.MICE_TCP_PORT
import com.example.pad2display.mice.MiceDiscoveryService
import com.example.pad2display.mice.MiceDiscoveryState
import com.example.pad2display.mice.MiceServer
import com.example.pad2display.mice.MiceServerState
import com.example.pad2display.rtsp.DEFAULT_RTSP_PORT
import com.example.pad2display.rtsp.RtspEngineState
import com.example.pad2display.rtsp.RtspServer
import com.example.pad2display.uibc.UibcManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private const val TAG = "SecondScreenService"

/**
 * Foreground Service maintaining the entire Miracast / MS-MICE pipeline.
 *
 * Implements Milestone 9 (Foreground Service Architecture) and Milestone 9.5
 * (Connection Recovery & Long-Session Stability).
 *
 * Runs independently of the UI lifecycle:
 * - Streaming continues uninterrupted during activity recreation, rotation, or app backgrounding.
 * - Hardware decoder dynamically switches surfaces via MediaCodec.setOutputSurface.
 * - Auto-recovery monitors connection health and re-arms discovery on unexpected disconnects.
 */
class SecondScreenService : Service() {

    inner class LocalBinder : Binder() {
        val service: SecondScreenService
            get() = this@SecondScreenService
    }

    private val binder = LocalBinder()
    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val logTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)

    @Volatile
    private var activePeerIp: String? = null
    private var reconnectJob: Job? = null

    // ------------------------------------------------------------------------
    // Pipeline Components
    // ------------------------------------------------------------------------
    lateinit var audioPlayer: AudioPlayer
        private set
    lateinit var videoDecoder: VideoDecoder
        private set
    lateinit var tsDemuxer: TsDemuxer
        private set
    lateinit var rtpReceiver: RtpReceiver
        private set
    lateinit var tcpMediaReceiver: TcpMediaReceiver
        private set
    lateinit var aoaTransport: AoaAccessoryTransport
        private set
    lateinit var rtspServer: RtspServer
        private set
    lateinit var miceDiscovery: MiceDiscoveryService
        private set
    lateinit var miceServer: MiceServer
        private set
    lateinit var uibcManager: UibcManager
        private set

    // ------------------------------------------------------------------------
    // State Flows
    // ------------------------------------------------------------------------
    private val _connectionState = MutableStateFlow(ConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _connectionMode = MutableStateFlow(MirrorConnectionMode.INFRASTRUCTURE_MICE)
    val connectionMode: StateFlow<MirrorConnectionMode> = _connectionMode.asStateFlow()

    private val _isDiscoverable = MutableStateFlow(true)
    val isDiscoverable: StateFlow<Boolean> = _isDiscoverable.asStateFlow()

    private val _resolutionPreference = MutableStateFlow(ResolutionPreference.FHD_1080P)
    val resolutionPreference: StateFlow<ResolutionPreference> = _resolutionPreference.asStateFlow()

    private val _eventLogs = MutableStateFlow<List<String>>(emptyList())
    val eventLogs: StateFlow<List<String>> = _eventLogs.asStateFlow()

    private val _renderFps = MutableStateFlow(60)
    val renderFps: StateFlow<Int> = _renderFps.asStateFlow()

    private val _usbTetherIp = MutableStateFlow(NetworkMonitor.resolveUsbTetherIp())
    val usbTetherIp: StateFlow<String?> = _usbTetherIp.asStateFlow()

    // Pass-through flows for UI consumption
    val rtspState: StateFlow<RtspEngineState>
        get() = rtspServer.serverState
    private val _activeStreamStats = MutableStateFlow(RtpReceiverStats())
    val rtpStats: StateFlow<RtpReceiverStats> = _activeStreamStats.asStateFlow()
    val tcpMediaStats: StateFlow<RtpReceiverStats>
        get() = tcpMediaReceiver.stats
    val isAoaConnected: StateFlow<Boolean>
        get() = aoaTransport.isConnected
    val videoFormat: StateFlow<VideoFormatInfo?>
        get() = videoDecoder.activeFormat
    val miceDiscoveryState: StateFlow<MiceDiscoveryState>
        get() = miceDiscovery.discoveryState
    val miceServerState: StateFlow<MiceServerState>
        get() = miceServer.serverState
    val uibcState: StateFlow<com.example.pad2display.uibc.UibcState>
        get() = uibcManager.state
    val isAudioMuted: StateFlow<Boolean>
        get() = audioPlayer.isMuted
    val audioVolume: StateFlow<Float>
        get() = audioPlayer.volume
    val audioCodecInfo: StateFlow<String>
        get() = audioPlayer.audioCodecInfo
    val audioPacketsReceived: StateFlow<Long>
        get() = audioPlayer.audioPacketsReceived
    val activeVideoCodec: StateFlow<com.example.pad2display.media.VideoCodecType>
        get() = videoDecoder.activeCodecType
    val activeDecoderName: StateFlow<String>
        get() = videoDecoder.decoderName
    lateinit var networkMonitor: NetworkMonitor
        private set
    private val _reconnectAttempts = MutableStateFlow(0)
    val reconnectAttempts: StateFlow<Int> = _reconnectAttempts.asStateFlow()
    val networkStatus: StateFlow<NetworkStatus>
        get() = networkMonitor.status

    fun setAudioMuted(muted: Boolean) {
        audioPlayer.setMuted(muted)
    }

    fun setAudioVolume(volume: Float) {
        audioPlayer.setVolume(volume)
    }

    fun refreshUsbTetherIp() {
        val detected = NetworkMonitor.resolveUsbTetherIp()
        if (detected != _usbTetherIp.value) {
            _usbTetherIp.value = detected
            addLog(
                if (detected != null) "USB Tethering interface active: $detected"
                else "USB Tethering interface inactive"
            )
        }
    }

    private var lastRenderSurface: Surface? = null
    @Volatile
    private var audioStartedForSession = false
    @Volatile
    private var shutdownRequested = false
    private var watchdogJob: Job? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var lastPacketsReceived = 0L
    private var lastFramesRendered = 0L
    private var stallCheckSeconds = 0
    private var decoderStallSeconds = 0
    private var lastNotificationUpdateMs = 0L

    // ------------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------------
    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            Log.i(TAG, "SecondScreenService onCreate: initializing core pipeline...")
        }
        _instance.value = this
        shutdownRequested = false
        _resolutionPreference.value = loadSavedResolutionPreference()

        createNotificationChannel()
        initPipeline()
        startForegroundServiceNotification()

        startStateObservers()
        startWatchdog()

        // Start in default mode (MS-MICE Wi-Fi router mode)
        setConnectionMode(_connectionMode.value)
        addLog("SecondScreenService foreground engine initialized")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (BuildConfig.DEBUG) {
            Log.i(TAG, "onStartCommand received action: $action")
        }
        when (action) {
            ACTION_START -> {
                resumeFromShutdownIfNeeded()
                if (_isDiscoverable.value && _connectionState.value == ConnectionState.DISCONNECTED) {
                    restartActiveMode()
                }
                aoaTransport.scanConnectedAccessory()
            }
            ACTION_USB_ACCESSORY_ATTACHED -> {
                resumeFromShutdownIfNeeded()
                val accessory = intent?.let {
                    IntentCompat.getParcelableExtra(it, UsbManager.EXTRA_ACCESSORY, UsbAccessory::class.java)
                }
                if (accessory != null) {
                    aoaTransport.handleAccessory(accessory)
                } else {
                    aoaTransport.scanConnectedAccessory()
                }
            }
            ACTION_DISCONNECT -> {
                addLog("Disconnect requested via notification or UI action")
                disconnectSession()
            }
            ACTION_STOP -> {
                addLog("Stop service requested — shutting down SecondScreen")
                shutdownService()
            }
        }
        return START_NOT_STICKY
    }

    /**
     * Re-arms foreground notification, discoverability, and watchdog when Android delivers a new
     * start command to an existing Service instance before asynchronous stopSelf() finishes teardown.
     */
    private fun resumeFromShutdownIfNeeded() {
        val decision = resolveServiceResume(
            shutdownPending = shutdownRequested,
            watchdogActive = watchdogJob?.isActive == true
        )
        shutdownRequested = false
        if (decision.restoreDiscoverable) {
            _isDiscoverable.value = true
        }
        if (decision.restartNotification) {
            startForegroundServiceNotification()
        }
        if (decision.restartWatchdog) {
            startWatchdog()
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        addLog("App closed by user — stopping SecondScreen service and releasing radios")
        shutdownService()
        super.onTaskRemoved(rootIntent)
    }

    /**
     * Cleanly shuts down all listeners, sockets, Wi-Fi locks, decoders, and stops the foreground service
     * so closing/swiping the app stops all background battery usage immediately.
     */
    @Synchronized
    fun shutdownService() {
        if (shutdownRequested) return
        shutdownRequested = true
        _isDiscoverable.value = false
        _connectionState.value = ConnectionState.DISCONNECTED
        reconnectJob?.cancel()
        reconnectJob = null
        watchdogJob?.cancel()
        watchdogJob = null
        updateWifiLock(false)
        try { miceDiscovery.stopAdvertising() } catch (_: Exception) {}
        try { miceServer.stop() } catch (_: Exception) {}
        resetActiveMediaPipeline(stopRtspServer = true)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        if (BuildConfig.DEBUG) {
            Log.i(TAG, "SecondScreenService onDestroy: cleaning up resources...")
        }
        shutdownRequested = true
        _instance.value = null
        _connectionState.value = ConnectionState.DISCONNECTED
        watchdogJob?.cancel()
        watchdogJob = null
        updateWifiLock(false)

        try {
            miceDiscovery.release()
        } catch (_: Exception) {}
        try {
            miceServer.release()
        } catch (_: Exception) {}
        try {
            rtspServer.release()
        } catch (_: Exception) {}
        try {
            rtpReceiver.release()
        } catch (_: Exception) {}
        try {
            tcpMediaReceiver.release()
        } catch (_: Exception) {}
        try {
            aoaTransport.release()
        } catch (_: Exception) {}
        try {
            videoDecoder.release()
        } catch (_: Exception) {}
        try {
            uibcManager.release()
        } catch (_: Exception) {}
        try {
            audioPlayer.release()
        } catch (_: Exception) {}
        try {
            networkMonitor.stopMonitoring()
        } catch (_: Exception) {}

        serviceScope.coroutineContext[Job]?.cancel()
        super.onDestroy()
    }

    // ------------------------------------------------------------------------
    // Pipeline Initialization
    // ------------------------------------------------------------------------
    private fun initPipeline() {
        // Network resilience & Wi-Fi monitor
        networkMonitor = NetworkMonitor(this) { logMsg ->
            addLog(logMsg)
        }.apply {
            onNetworkLost = {
                if (_connectionMode.value == MirrorConnectionMode.WIRED_USB) {
                    addLog("Wi-Fi lost — ignored while Wired USB mode is active")
                } else {
                    addLog("Wi-Fi network connection lost! Marking session INTERRUPTED...")
                    updateWifiLock(false)
                    if (_connectionState.value == ConnectionState.STREAMING) {
                        _connectionState.value = ConnectionState.INTERRUPTED
                        try { uibcManager.disconnect() } catch (_: Exception) {}
                        try { audioPlayer.stop() } catch (_: Exception) {}
                        rtspServer.stop()
                        rtpReceiver.stop()
                        videoDecoder.releaseCodec()
                    } else if (_connectionState.value != ConnectionState.DISCONNECTED) {
                        _connectionState.value = ConnectionState.INTERRUPTED
                    }
                    updateNotification(force = true)
                }
            }

            onNetworkRestored = { newIp ->
                addLog("Wi-Fi restored (${newIp ?: "Active"}). Checking recovery state...")
                if (!shutdownRequested && (_connectionState.value == ConnectionState.INTERRUPTED || _connectionState.value == ConnectionState.RECONNECTING)) {
                    reconnectJob?.cancel()
                    reconnectJob = serviceScope.launch {
                        delay(500)
                        _reconnectAttempts.value = 0
                        restartActiveMode()
                    }
                }
            }
        }
        networkMonitor.startMonitoring()

        // User Input Back Channel (UIBC) Manager
        uibcManager = UibcManager { logMsg ->
            addLog(logMsg)
        }

        // Video Decoder
        videoDecoder = VideoDecoder { logMsg ->
            addLog(logMsg)
        }.apply {
            onRequestKeyframe = {
                rtspServer.requestIdrFrame()
            }
        }

        // MPEG-TS Demuxer
        audioPlayer = AudioPlayer { logMsg ->
            addLog(logMsg)
        }

        tsDemuxer = TsDemuxer(
            onVideoAccessUnit = { data, length, ptsUs ->
                videoDecoder.decodeAccessUnit(data, length, ptsUs)
            },
            onAudioAccessUnit = { data, length, ptsUs, isAac ->
                if (!audioStartedForSession) {
                    audioStartedForSession = true
                    audioPlayer.start()
                }
                audioPlayer.feedAudioData(data, length, ptsUs, isAac)
            }
        ).apply {
            onVideoCodecChanged = { isHevc ->
                val targetCodec = if (isHevc) com.example.pad2display.media.VideoCodecType.HEVC else com.example.pad2display.media.VideoCodecType.AVC
                addLog("PMT signaled video stream: ${targetCodec.displayName}")
                videoDecoder.setCodecType(targetCodec)
            }
        }

        // RTP Media Receiver (UDP port 19000)
        rtpReceiver = RtpReceiver(port = DEFAULT_RTP_PORT) { logMsg ->
            addLog(logMsg)
        }.apply {
            onDataPacket = { data, offset, len ->
                tsDemuxer.processRtpPayload(data, offset, len)
            }
        }

        // Wired USB TCP Media Receiver (loopback TCP port 19001 via ADB forward)
        tcpMediaReceiver = TcpMediaReceiver(port = DEFAULT_USB_TCP_PORT) { logMsg ->
            addLog(logMsg)
        }.apply {
            onDataPacket = { data, offset, len ->
                tsDemuxer.processRtpPayload(data, offset, len)
            }
        }

        // Driverless Wired USB Accessory (AOA 2.0 + WinUSB) Transport
        aoaTransport = AoaAccessoryTransport(
            context = this,
            rtspPort = DEFAULT_RTSP_PORT,
            onMediaTsData = { data, offset, len ->
                val state = _connectionState.value
                if (state == ConnectionState.STREAMING || state == ConnectionState.NEGOTIATING) {
                    tsDemuxer.processRtpPayload(data, offset, len)
                }
            },
            onAccessorySessionActive = { connected, model ->
                if (connected) {
                    addLog("AOA USB Accessory active (${model ?: "USB Display"}) — engaging Wired USB mode")
                    _isDiscoverable.value = true
                    if (_connectionMode.value != MirrorConnectionMode.WIRED_USB) {
                        setConnectionMode(MirrorConnectionMode.WIRED_USB)
                    } else {
                        restartActiveMode()
                    }
                } else {
                    addLog("AOA USB Accessory disconnected")
                    if (_connectionMode.value == MirrorConnectionMode.WIRED_USB && _connectionState.value == ConnectionState.STREAMING) {
                        disconnectSession()
                    } else {
                        updateNotification()
                    }
                }
            },
            onLog = { logMsg ->
                addLog(logMsg)
            }
        ).apply {
            start()
        }

        // RTSP Server (Port 7236)
        rtspServer = RtspServer(
            context = this,
            defaultPort = DEFAULT_RTSP_PORT,
            rtpPort = DEFAULT_RTP_PORT,
            onStreamStarted = { remoteIp, port ->
                val isUsb = _connectionMode.value == MirrorConnectionMode.WIRED_USB
                val isAoa = isUsb && aoaTransport.isConnected.value
                addLog(
                    when {
                        isAoa -> ">>> AOA WinUSB media pipeline triggered! Receiving MPEG-TS over USB bulk endpoint..."
                        isUsb -> ">>> Wired USB media pipeline triggered from $remoteIp! Listening on TCP/$DEFAULT_USB_TCP_PORT..."
                        else -> ">>> Media pipeline triggered from $remoteIp! Starting RTP receiver on port $port..."
                    }
                )
                reconnectJob?.cancel()
                reconnectJob = null
                activePeerIp = remoteIp
                _reconnectAttempts.value = 0
                tsDemuxer.reset()
                audioStartedForSession = !isUsb
                if (isAoa) {
                    rtpReceiver.stop()
                    tcpMediaReceiver.stop()
                    audioPlayer.stop()
                } else if (isUsb) {
                    rtpReceiver.stop()
                    if (tcpMediaReceiver.expectedSenderIp != remoteIp) {
                        tcpMediaReceiver.resetClient()
                        tcpMediaReceiver.expectedSenderIp = remoteIp
                    }
                    tcpMediaReceiver.start()
                    audioPlayer.stop()
                } else {
                    // Wireless mode: acquire low-latency Wi-Fi lock and pause idle mDNS advertising to maximize RTP airtime & save battery
                    tcpMediaReceiver.stop()
                    try { miceDiscovery.stopAdvertising() } catch (_: Exception) {}
                    updateWifiLock(true)
                    rtpReceiver.expectedSenderIp = remoteIp
                    rtpReceiver.start()
                    audioPlayer.start()
                }
                _connectionState.value = ConnectionState.STREAMING
                updateNotification(force = true)

                // Request initial IDR keyframe after short delay so SurfaceView can finish attaching
                serviceScope.launch {
                    delay(250)
                    rtspServer.requestIdrFrame()
                }
            },
            onStreamStopped = {
                addLog("Media stream stopped. Resetting media receiver and decoder...")
                updateWifiLock(false)
                resetActiveMediaPipeline(stopRtspServer = false)

                if (shutdownRequested) {
                    _connectionState.value = ConnectionState.DISCONNECTED
                } else {
                    // Milestone 14: Network drop & auto-recovery with exponential backoff
                    if (_connectionState.value == ConnectionState.STREAMING || _connectionState.value == ConnectionState.INTERRUPTED) {
                        _connectionState.value = ConnectionState.INTERRUPTED
                        if (_connectionMode.value != MirrorConnectionMode.WIRED_USB && !networkMonitor.status.value.isConnected) {
                            addLog("Wi-Fi offline; awaiting network restoration before auto-recovery...")
                            reconnectJob?.cancel()
                            reconnectJob = null
                        } else {
                            val attempt = _reconnectAttempts.value
                            val delayMs = NetworkMonitor.computeBackoffDelayMs(attempt)
                            _reconnectAttempts.value = attempt + 1
                            addLog("Stream interrupted unexpectedly. Triggering auto-recovery in ${delayMs / 1000}s (Attempt ${_reconnectAttempts.value})...")
                            reconnectJob?.cancel()
                            reconnectJob = serviceScope.launch {
                                delay(delayMs)
                                _connectionState.value = ConnectionState.RECONNECTING
                                delay(500)
                                restartActiveMode()
                            }
                        }
                    } else if (_connectionState.value != ConnectionState.DISCONNECTED) {
                        _connectionState.value = ConnectionState.DISCOVERING
                    }
                    updateNotification(force = true)
                }
            },
            onLog = { logMsg ->
                addLog(logMsg)
            }
        ).apply {
            resolutionPreference = _resolutionPreference.value
            onUibcNegotiated = { remoteIp, port ->
                val isAoa = _connectionMode.value == MirrorConnectionMode.WIRED_USB && aoaTransport.isConnected.value
                val bridgePort = aoaTransport.uibcBridgePort
                if (isAoa && bridgePort > 0) {
                    uibcManager.onNegotiated("127.0.0.1", bridgePort)
                } else {
                    uibcManager.onNegotiated(remoteIp, port)
                }
            }
            onUibcDisabled = {
                uibcManager.onDisabled()
            }
            onVideoCodecSelected = { isHevc ->
                val targetCodec = if (isHevc) com.example.pad2display.media.VideoCodecType.HEVC else com.example.pad2display.media.VideoCodecType.AVC
                addLog("RTSP signaled video codec: ${targetCodec.displayName}")
                videoDecoder.setCodecType(targetCodec)
            }
            onPeerSetupCompleted = { remoteIp ->
                if (_connectionMode.value == MirrorConnectionMode.WIRED_USB) {
                    tcpMediaReceiver.resetClient()
                    tcpMediaReceiver.expectedSenderIp = remoteIp
                    addLog("Pre-authorized USB peer $remoteIp for TCP/$DEFAULT_USB_TCP_PORT media stream")
                }
            }
            onCleanTeardown = {
                addLog("Media stream ended cleanly (RTSP TEARDOWN). Returning to standby...")
                updateWifiLock(false)
                reconnectJob?.cancel()
                reconnectJob = null
                _reconnectAttempts.value = 0
                resetActiveMediaPipeline(stopRtspServer = false)
                if (shutdownRequested) {
                    _connectionState.value = ConnectionState.DISCONNECTED
                } else {
                    _connectionState.value = if (_isDiscoverable.value) ConnectionState.DISCOVERING else ConnectionState.DISCONNECTED
                    if (_isDiscoverable.value) {
                        restartActiveMode()
                    } else {
                        updateNotification(force = true)
                    }
                }
            }
        }

        // MS-MICE Discovery
        miceDiscovery = MiceDiscoveryService(this) { logMsg ->
            addLog(logMsg)
        }

        // MS-MICE Port 7250 Server
        miceServer = MiceServer(
            port = MICE_TCP_PORT,
            onSourceReady = { sourceIp, sourceRtspPort, friendlyName ->
                val currentPeer = activePeerIp
                val currentState = _connectionState.value
                if (currentPeer != null && currentPeer != sourceIp &&
                    (currentState == ConnectionState.CONNECTING ||
                        currentState == ConnectionState.NEGOTIATING ||
                        currentState == ConnectionState.STREAMING)
                ) {
                    addLog("Ignored SOURCE_READY from $sourceIp while active session exists with $currentPeer")
                } else {
                    addLog(">>> [MS-MICE] Source Ready received from '$friendlyName' ($sourceIp:$sourceRtspPort)! Connecting RTSP Client...")
                    activePeerIp = sourceIp
                    rtspServer.expectedPeerIp = sourceIp
                    _connectionState.value = ConnectionState.CONNECTING
                    updateNotification()
                    rtspServer.connectAsClient(sourceIp, sourceRtspPort)
                }
            },
            onStopProjection = { sourceIp ->
                val currentPeer = activePeerIp
                if (currentPeer != null && currentPeer != sourceIp) {
                    addLog("Ignored STOP_PROJECTION from $sourceIp (active peer is $currentPeer)")
                } else {
                    addLog(">>> [MS-MICE] STOP_PROJECTION received from Source! Stopping stream...")
                    disconnectSession()
                }
            },
            onLog = { logMsg ->
                addLog(logMsg)
            }
        )
    }

    private fun startStateObservers() {
        // Keep unified stream stats flow synchronized with active transport (UDP RTP vs USB TCP)
        serviceScope.launch {
            rtpReceiver.stats.collect { s ->
                if (_connectionMode.value != MirrorConnectionMode.WIRED_USB) {
                    _activeStreamStats.value = s
                }
            }
        }
        serviceScope.launch {
            tcpMediaReceiver.stats.collect { s ->
                if (_connectionMode.value == MirrorConnectionMode.WIRED_USB && !aoaTransport.isConnected.value) {
                    _activeStreamStats.value = s
                }
            }
        }
        serviceScope.launch {
            aoaTransport.stats.collect { s ->
                if (_connectionMode.value == MirrorConnectionMode.WIRED_USB && aoaTransport.isConnected.value) {
                    _activeStreamStats.value = s
                }
            }
        }
        // Track RTSP handshake state transitions
        serviceScope.launch {
            rtspServer.serverState.collect { rState ->
                val cur = _connectionState.value
                if (cur == ConnectionState.DISCONNECTED || cur == ConnectionState.INTERRUPTED) {
                    return@collect
                }
                if (rState.isStreaming) {
                    if (cur != ConnectionState.STREAMING) {
                        _connectionState.value = ConnectionState.STREAMING
                        updateNotification()
                    }
                } else if (rState.isConnected) {
                    if (cur != ConnectionState.NEGOTIATING) {
                        _connectionState.value = ConnectionState.NEGOTIATING
                        updateNotification()
                    }
                }
            }
        }
    }

    /**
     * Long-session stability watchdog (Milestone 9.5):
     * - Adaptive pacing: 2s while actively streaming or checking USB tether, 5s when idle/standby
     * - Detects stalled RTP packet flow and initiates recovery
     * - Throttles notification refreshes to once every 10s to minimize SystemUI wakeups
     */
    private fun startWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = serviceScope.launch {
            while (isActive && !shutdownRequested) {
                val isStreamingNow = _connectionState.value == ConnectionState.STREAMING
                val pollDelayMs = when {
                    isStreamingNow -> 2000L
                    _connectionMode.value == MirrorConnectionMode.WIRED_USB && _isDiscoverable.value -> 2500L
                    else -> 5000L
                }
                delay(pollDelayMs)

                if (_connectionMode.value == MirrorConnectionMode.WIRED_USB && _isDiscoverable.value) {
                    refreshUsbTetherIp()
                }
                if (_connectionState.value == ConnectionState.STREAMING) {
                    val currentPackets = _activeStreamStats.value.packetsReceived
                    val currentBitrate = _activeStreamStats.value.bitrateMbps
                    val currentRendered = videoDecoder.framesRenderedCount

                    // 1. Packet flow stall detection
                    if (currentPackets == lastPacketsReceived && currentPackets > 0) {
                        stallCheckSeconds += 2
                        if (stallCheckSeconds >= 10 && stallCheckSeconds % 10 == 0) {
                            addLog("Warning: Streaming packet flow idle for ${stallCheckSeconds}s")
                        }
                        if (stallCheckSeconds >= 25) {
                            addLog("Network stall detected (>25s no packets). Recovering session...")
                            disconnectSession()
                        }
                    } else {
                        stallCheckSeconds = 0
                    }

                    // 2. Decoder freeze detection: packets arriving but no new frames rendered
                    if (currentBitrate > 0.5 && currentRendered == lastFramesRendered && currentRendered > 0) {
                        decoderStallSeconds += 2
                        if (decoderStallSeconds >= 2) {
                            addLog("Video freeze detected: RTP active (${currentBitrate} Mbps) but no frames rendered for ${decoderStallSeconds}s. Requesting IDR keyframe...")
                            rtspServer.requestIdrFrame()
                            decoderStallSeconds = 0
                        }
                    } else {
                        decoderStallSeconds = 0
                    }

                    val fps = ((currentRendered - lastFramesRendered) / 2f).roundToInt().coerceAtLeast(0)
                    _renderFps.value = fps

                    lastPacketsReceived = currentPackets
                    lastFramesRendered = currentRendered
                    updateNotification(force = false)
                } else {
                    stallCheckSeconds = 0
                    decoderStallSeconds = 0
                    lastPacketsReceived = 0L
                    lastFramesRendered = 0L
                }
            }
        }
    }

    // ------------------------------------------------------------------------
    // Public Commands & Surface Management
    // ------------------------------------------------------------------------

    /**
     * Attach a new rendering surface from SurfaceView.
     * MediaCodec.setOutputSurface dynamically binds without dropping the session!
     */
    fun attachSurface(surface: Surface) {
        if (lastRenderSurface === surface && surface.isValid && videoDecoder.isSurfaceAttached(surface)) {
            return
        }
        lastRenderSurface = surface
        videoDecoder.setSurface(surface)
        addLog("Surface attached to VideoDecoder (${surface.isValid})")
    }

    /**
     * Detach surface when activity goes to background or is destroyed.
     * Codec state is preserved so rotation or app switching is seamless!
     */
    fun detachSurface() {
        videoDecoder.setSurface(null)
        lastRenderSurface = null
        addLog("Surface detached from VideoDecoder (holding decoder state)")
    }

    /**
     * Toggle receiver discoverability ON/OFF.
     * When turned OFF, stops mDNS/RTSP/MICE discovery and immediately disconnects any active session.
     */
    fun setDiscoverable(enabled: Boolean) {
        _isDiscoverable.value = enabled
        if (!enabled) {
            addLog("Discoverability OFF — hiding receiver and disconnecting any active session...")
            reconnectJob?.cancel()
            reconnectJob = null
            // Set DISCONNECTED BEFORE stopping rtspServer so onStreamStopped() will not auto-reconnect
            _connectionState.value = ConnectionState.DISCONNECTED
            try { miceDiscovery.stopAdvertising() } catch (_: Exception) {}
            try { miceServer.stop() } catch (_: Exception) {}
            resetActiveMediaPipeline(stopRtspServer = true)
            updateNotification()
        } else {
            addLog("Discoverability ON — starting receiver listeners...")
            restartActiveMode(force = true)
        }
    }

    /**
     * Select active connection mode (MS-MICE Wi-Fi Router vs Direct P2P)
     */
    fun setConnectionMode(mode: MirrorConnectionMode) {
        val modeChanged = _connectionMode.value != mode
        _connectionMode.value = mode
        addLog("Connection mode set to: ${mode.title}")
        if (modeChanged &&
            (_connectionState.value == ConnectionState.STREAMING ||
                _connectionState.value == ConnectionState.NEGOTIATING ||
                _connectionState.value == ConnectionState.CONNECTING)
        ) {
            disconnectSession()
            return
        }
        if (modeChanged && mode == MirrorConnectionMode.WIRED_USB) {
            rtspServer.closeActiveSession()
        }
        if (_isDiscoverable.value) {
            restartActiveMode()
        } else {
            updateNotification()
        }
    }

    /**
     * Update target resolution preference for RTSP capability exchange and persist across restarts.
     */
    fun setResolutionPreference(res: ResolutionPreference) {
        _resolutionPreference.value = res
        rtspServer.resolutionPreference = res
        getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putString(KEY_RESOLUTION_PREF, res.name)
        }
        addLog("Resolution preference set to: ${res.title}")
    }

    private fun loadSavedResolutionPreference(): ResolutionPreference {
        val savedName = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_RESOLUTION_PREF, null)
        return ResolutionPreference.entries.firstOrNull { it.name == savedName }
            ?: ResolutionPreference.FHD_1080P
    }

    @Synchronized
    private fun updateWifiLock(active: Boolean) {
        if (active) {
            if (wifiLock?.isHeld == true) return
            try {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(mode, "SecondScreen:WirelessStreamLock").apply {
                    setReferenceCounted(false)
                    acquire()
                }
                addLog("Acquired Wi-Fi Low-Latency lock for wireless streaming")
            } catch (e: Exception) {
                addLog("Notice: Could not acquire Wi-Fi lock: ${e.message}")
            }
        } else {
            try {
                if (wifiLock?.isHeld == true) {
                    wifiLock?.release()
                    addLog("Released Wi-Fi Low-Latency lock")
                }
            } catch (_: Exception) {}
            wifiLock = null
        }
    }

    /**
     * Restart current connection mode listeners.
     * When [force] is true, forces a fresh mDNS re-advertisement and RTSP check.
     */
    fun restartActiveMode(force: Boolean = false) {
        if (!_isDiscoverable.value) {
            _connectionState.value = ConnectionState.DISCONNECTED
            updateNotification()
            return
        }
        when (_connectionMode.value) {
            MirrorConnectionMode.INFRASTRUCTURE_MICE -> {
                addLog(if (force) "Refreshing MS-MICE discoverability (mDNS + TCP 7250 + RTSP 7236)..." else "Starting MS-MICE listeners (mDNS + TCP 7250 + RTSP 7236)...")
                _connectionState.value = ConnectionState.DISCOVERING
                rtspServer.isWiredUsbMode = false
                tcpMediaReceiver.stop()
                if (force) {
                    miceDiscovery.restartAdvertising("OnePlus Pad 2")
                } else {
                    miceDiscovery.startAdvertising("OnePlus Pad 2")
                }
                miceServer.start()
                rtspServer.start(DEFAULT_RTSP_PORT)
            }
            MirrorConnectionMode.DIRECT_P2P -> {
                addLog(if (force) "Refreshing Direct P2P listener (RTSP 7236)..." else "Starting Direct P2P listener (RTSP 7236)...")
                _connectionState.value = ConnectionState.DISCOVERING
                rtspServer.isWiredUsbMode = false
                tcpMediaReceiver.stop()
                miceDiscovery.stopAdvertising()
                miceServer.stop()
                rtspServer.start(DEFAULT_RTSP_PORT)
            }
            MirrorConnectionMode.WIRED_USB -> {
                aoaTransport.scanConnectedAccessory()
                refreshUsbTetherIp()
                val tetherIp = _usbTetherIp.value
                val aoaActive = aoaTransport.isConnected.value
                addLog(
                    when {
                        aoaActive -> "Starting Wired USB Mode (AOA WinUSB accessory active · RTSP :7236)..."
                        tetherIp != null -> "Starting Wired USB Mode (USB Tether $tetherIp / AOA / ADB :7236 / :$DEFAULT_USB_TCP_PORT)..."
                        else -> "Starting Wired USB Mode (AOA / Tether / ADB · RTSP :7236 + TCP :$DEFAULT_USB_TCP_PORT)..."
                    }
                )
                _connectionState.value = ConnectionState.DISCOVERING
                miceDiscovery.stopAdvertising()
                miceServer.stop()
                rtpReceiver.stop()
                rtspServer.isWiredUsbMode = true
                rtspServer.start(DEFAULT_RTSP_PORT)
                if (aoaActive) {
                    tcpMediaReceiver.stop()
                } else {
                    tcpMediaReceiver.start()
                }
            }
        }
        updateNotification()
    }

    private fun resetActiveMediaPipeline(stopRtspServer: Boolean) {
        activePeerIp = null
        audioStartedForSession = false
        try { uibcManager.disconnect() } catch (_: Exception) {}
        try { audioPlayer.stop() } catch (_: Exception) {}
        if (stopRtspServer) {
            rtspServer.stop()
        }
        rtpReceiver.expectedSenderIp = null
        rtpReceiver.stop()
        tcpMediaReceiver.stop()
        aoaTransport.resetSessionOnly(notifyPeerTeardown = stopRtspServer)
        videoDecoder.resetSession()
    }

    /**
     * Disconnect active streaming session and return to discovery standby
     */
    fun disconnectSession() {
        if (_connectionState.value == ConnectionState.DISCONNECTED ||
            (_connectionState.value == ConnectionState.DISCOVERING && _isDiscoverable.value)
        ) {
            return
        }
        addLog("Disconnecting streaming session...")
        reconnectJob?.cancel()
        reconnectJob = null
        // Transition out of STREAMING/INTERRUPTED BEFORE stopping rtspServer so onStreamStopped() does not trigger auto-reconnect
        _connectionState.value = if (_isDiscoverable.value) ConnectionState.DISCOVERING else ConnectionState.DISCONNECTED
        resetActiveMediaPipeline(stopRtspServer = true)
        if (_isDiscoverable.value) {
            restartActiveMode()
        } else {
            updateNotification()
        }
    }

    /**
     * Forward P2P group status events from P2pDiagnosticsController
     */
    fun onP2pConnected(isGroupOwner: Boolean, goAddress: String) {
        if (!_isDiscoverable.value) {
            addLog("Ignored P2P group connection while Discoverable is OFF")
            return
        }
        val currentState = _connectionState.value
        val rtspState = rtspServer.serverState.value
        if (!isGroupOwner) {
            val samePeerActive = (currentState == ConnectionState.STREAMING ||
                currentState == ConnectionState.NEGOTIATING ||
                currentState == ConnectionState.CONNECTING) &&
                rtspState.mode == "CLIENT" &&
                rtspState.remoteAddress?.removePrefix("/")?.startsWith("$goAddress:") == true &&
                (rtspState.isConnected || rtspState.isRunning)
            if (samePeerActive) {
                addLog("[Wi-Fi Direct] Ignored duplicate P2P group notification for active peer $goAddress")
                return
            }
            addLog(">>> [Wi-Fi Direct] Group established! Windows is GO at $goAddress. Connecting RTSP Client...")
            _connectionState.value = ConnectionState.CONNECTING
            updateNotification()
            rtspServer.connectAsClient(goAddress, DEFAULT_RTSP_PORT)
        } else {
            if (currentState == ConnectionState.STREAMING || currentState == ConnectionState.NEGOTIATING) {
                addLog("[Wi-Fi Direct] Ignored duplicate P2P GO notification during active session")
                return
            }
            addLog(">>> [Wi-Fi Direct] Group established! Tablet is GO. RTSP Server listening on $DEFAULT_RTSP_PORT...")
            _connectionState.value = ConnectionState.DISCOVERING
            rtspServer.start(DEFAULT_RTSP_PORT)
            updateNotification()
        }
    }

    fun onP2pDisconnected() {
        if (_connectionState.value != ConnectionState.DISCONNECTED && _connectionState.value != ConnectionState.DISCOVERING) {
            addLog("[Wi-Fi Direct] Group removed. Resetting RTSP Server...")
            disconnectSession()
        }
    }

    fun addLog(msg: String) {
        val time = LocalTime.now().format(logTimeFormatter)
        val safeMsg = sanitizeLogMessage(msg, BuildConfig.DEBUG)
        val entry = "[$time] $safeMsg"
        _eventLogs.update { current -> listOf(entry) + current.take(49) }
        if (BuildConfig.DEBUG) {
            Log.w(TAG, msg)
        }
    }

    fun clearLogs() {
        _eventLogs.value = emptyList()
    }

    fun setTouchEnabled(enabled: Boolean) {
        uibcManager.setTouchEnabled(enabled)
    }

    fun setSmartDoubleClick(enabled: Boolean) {
        uibcManager.setSmartDoubleClick(enabled)
    }

    fun setDoubleTapStabilizer(enabled: Boolean) {
        uibcManager.setDoubleTapStabilizer(enabled)
    }

    fun setLongPressRightClick(enabled: Boolean) {
        uibcManager.setLongPressRightClick(enabled)
    }

    // ------------------------------------------------------------------------
    // Notifications & Foreground Service
    // ------------------------------------------------------------------------
    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "SecondScreen Wireless Display",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps wireless display connection and video decoding active"
            setShowBadge(false)
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm?.createNotificationChannel(channel)
    }

    private fun startForegroundServiceNotification() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification(force: Boolean = true) {
        if (shutdownRequested) return
        val now = System.currentTimeMillis()
        if (!force && now - lastNotificationUpdateMs < 10_000L) {
            return
        }
        lastNotificationUpdateMs = now
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val state = _connectionState.value
        val format = if (::videoDecoder.isInitialized) videoDecoder.activeFormat.value else null
        val stats = _activeStreamStats.value

        val title = when (state) {
            ConnectionState.STREAMING -> "Wireless Display Active"
            ConnectionState.CONNECTING -> "Connecting to Windows PC..."
            ConnectionState.NEGOTIATING -> "Negotiating Display Session..."
            ConnectionState.INTERRUPTED -> "Stream Interrupted — Reconnecting..."
            ConnectionState.RECONNECTING -> "Reconnecting to Windows..."
            ConnectionState.DISCOVERING -> "SecondScreen Ready (Win + K)"
            ConnectionState.DISCONNECTED -> "SecondScreen Offline"
        }

        val text = when (state) {
            ConnectionState.STREAMING -> {
                val res = format?.displayString ?: _resolutionPreference.value.title.substringBefore(" ")
                val mbps = stats.bitrateMbps
                val pkts = stats.packetsReceived
                "$res • $mbps Mbps • $pkts pkts"
            }
            ConnectionState.DISCOVERING -> {
                "Listening on ${_connectionMode.value.title.substringBefore(" ")} • Ready for Win + K"
            }
            else -> state.description
        }

        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val disconnectIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, SecondScreenService::class.java).apply {
                action = ACTION_DISCONNECT
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, SecondScreenService::class.java).apply {
                action = ACTION_STOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_notification_cast)
            .setColor(ContextCompat.getColor(this, android.R.color.holo_green_dark))
            .setContentIntent(contentIntent)
            .setOngoing(state == ConnectionState.STREAMING || state == ConnectionState.DISCOVERING)
            .setOnlyAlertOnce(true)

        if (state == ConnectionState.STREAMING) {
            builder.addAction(R.drawable.ic_notification_cast, "Disconnect", disconnectIntent)
        }
        builder.addAction(R.drawable.ic_notification_cast, "Exit", stopIntent)

        return builder.build()
    }

    companion object {
        const val NOTIFICATION_ID = 1001
        const val CHANNEL_ID = "channel_second_screen_service"
        private const val PREFS_NAME = "secondscreen_prefs"
        private const val KEY_RESOLUTION_PREF = "resolution_preference"

        const val ACTION_START = "com.example.pad2display.action.START"
        const val ACTION_USB_ACCESSORY_ATTACHED = "com.example.pad2display.action.USB_ACCESSORY_ATTACHED"
        const val ACTION_DISCONNECT = "com.example.pad2display.action.DISCONNECT"
        const val ACTION_STOP = "com.example.pad2display.action.STOP"

        private val _instance = MutableStateFlow<SecondScreenService?>(null)
        val instance: StateFlow<SecondScreenService?> = _instance.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, SecondScreenService::class.java).apply {
                action = ACTION_START
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startWithAccessory(context: Context, accessory: UsbAccessory) {
            val intent = Intent(context, SecondScreenService::class.java).apply {
                action = ACTION_USB_ACCESSORY_ATTACHED
                putExtra(UsbManager.EXTRA_ACCESSORY, accessory)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, SecondScreenService::class.java).apply {
                action = ACTION_STOP
            }
            context.stopService(intent)
        }

        internal data class ServiceResumeDecision(
            val restoreDiscoverable: Boolean,
            val restartNotification: Boolean,
            val restartWatchdog: Boolean
        )

        internal fun resolveServiceResume(shutdownPending: Boolean, watchdogActive: Boolean): ServiceResumeDecision {
            return ServiceResumeDecision(
                restoreDiscoverable = shutdownPending,
                restartNotification = shutdownPending,
                restartWatchdog = !watchdogActive
            )
        }

        internal fun sanitizeLogMessage(msg: String, isDebug: Boolean): String {
            if (isDebug) return msg
            return msg.lineSequence().firstOrNull().orEmpty()
                .replace(Regex("\\b(?:\\d{1,3}\\.){3}\\d{1,3}(?::\\d+)?\\b"), "<peer>")
                .replace(Regex("\\b[0-9a-fA-F]{0,4}:[0-9a-fA-F:]+(?:%[\\w.-]+)?\\b"), "<peer>")
                .replace(Regex("\\b[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\b", RegexOption.IGNORE_CASE), "<uuid>")
                .replace(Regex("Session(?:\\s+ID)?:\\s*'[^']*'", RegexOption.IGNORE_CASE), "Session: '<redacted>'")
                .replace(Regex("from\\s+'[^']*'", RegexOption.IGNORE_CASE), "from '<redacted>'")
                .take(120)
        }
    }
}
