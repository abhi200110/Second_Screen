package com.example.pad2display.uibc

import android.content.Context
import android.util.Log
import com.example.pad2display.BuildConfig
import com.example.pad2display.service.NetworkMonitor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedOutputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

private const val TAG = "UibcManager"

data class UibcState(
    val isNegotiated: Boolean = false,
    val isConnected: Boolean = false,
    val isTouchEnabled: Boolean = true,
    val isSmartDoubleClickEnabled: Boolean = true,
    val isDoubleTapStabilizerEnabled: Boolean = true,
    val isLongPressRightClickEnabled: Boolean = true,
    val packetsSent: Long = 0L,
    val lastEvent: String = "Idle",
    val isStylusActive: Boolean = false,
    val lastStylusPressure: Float = 0.0f,
    val lastStylusTilt: String = "0°, 0°"
)

/**
 * Manages the User Input Back Channel (UIBC) TCP transport session.
 *
 * Implements low-latency transmission of touch and stylus inputs to the
 * Wi-Fi Display Source (Windows PC).
 *
 * Key Design Principles:
 * 1. Immediate dispatch with Nagle's algorithm disabled (TCP_NODELAY = true).
 * 2. Asynchronous decoupling via non-blocking Channel with DROP_OLDEST backpressure
 *    to prevent touch latency accumulation during rapid dragging.
 * 3. Thread-safe event ingestion from the Android UI thread without blocking rendering.
 */
class UibcManager(
    private val context: Context? = null,
    private val onLog: (String) -> Unit = {}
) {
    private val managerScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val connectLock = Any()
    private var connectionJob: Job? = null
    private var gestureJob: Job? = null
    @Volatile
    private var activeTargetEndpoint: String? = null
    @Volatile
    private var activeHidcConfigured: Boolean? = null
    @Volatile
    private var activeSocket: Socket? = null
    @Volatile
    private var useHidcInput: Boolean = true
    @Volatile
    private var useGenericInput: Boolean = false

    // Event queue for outgoing binary UIBC frames
    private val eventChannel = Channel<ByteArray>(
        capacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    private val _isUibcNegotiated = MutableStateFlow(false)
    val isUibcNegotiated: StateFlow<Boolean> = _isUibcNegotiated.asStateFlow()

    private val _isUibcConnected = MutableStateFlow(false)
    val isUibcConnected: StateFlow<Boolean> = _isUibcConnected.asStateFlow()

    private val _isTouchEnabled = MutableStateFlow(true)
    val isTouchEnabled: StateFlow<Boolean> = _isTouchEnabled.asStateFlow()

    private val _isSmartDoubleClickEnabled = MutableStateFlow(true)
    val isSmartDoubleClickEnabled: StateFlow<Boolean> = _isSmartDoubleClickEnabled.asStateFlow()

    private val _isDoubleTapStabilizerEnabled = MutableStateFlow(true)
    val isDoubleTapStabilizerEnabled: StateFlow<Boolean> = _isDoubleTapStabilizerEnabled.asStateFlow()

    private val _isLongPressRightClickEnabled = MutableStateFlow(true)
    val isLongPressRightClickEnabled: StateFlow<Boolean> = _isLongPressRightClickEnabled.asStateFlow()

    private val _packetsSent = MutableStateFlow(0L)
    val packetsSent: StateFlow<Long> = _packetsSent.asStateFlow()

    private val _lastEventInfo = MutableStateFlow("Idle")
    val lastEventInfo: StateFlow<String> = _lastEventInfo.asStateFlow()

    private val _state = MutableStateFlow(UibcState())
    val state: StateFlow<UibcState> = _state.asStateFlow()

    private fun updateState() {
        _state.update {
            it.copy(
                isNegotiated = _isUibcNegotiated.value,
                isConnected = _isUibcConnected.value,
                isTouchEnabled = _isTouchEnabled.value,
                isSmartDoubleClickEnabled = _isSmartDoubleClickEnabled.value,
                isDoubleTapStabilizerEnabled = _isDoubleTapStabilizerEnabled.value,
                isLongPressRightClickEnabled = _isLongPressRightClickEnabled.value,
                packetsSent = _packetsSent.value,
                lastEvent = _lastEventInfo.value
            )
        }
    }

    private val packetCounter = AtomicLong(0)
    @Volatile
    private var lastUiEventUpdateMs = 0L
    @Volatile
    private var lastStylusDown = false

    private fun shouldPublishUiEvent(nowMs: Long = System.currentTimeMillis()): Boolean {
        val last = lastUiEventUpdateMs
        if (nowMs - last < 80L) return false
        lastUiEventUpdateMs = nowMs
        return true
    }

    /**
     * Toggles whether touchscreen input is dispatched over UIBC.
     */
    fun setTouchEnabled(enabled: Boolean) {
        _isTouchEnabled.value = enabled
        updateState()
        log("Touch input ${if (enabled) "ENABLED" else "DISABLED"} by user")
    }

    /**
     * Enables or disables Smart Double-Click (Single tap synthesizes double click to open apps directly).
     */
    fun setSmartDoubleClick(enabled: Boolean) {
        _isSmartDoubleClickEnabled.value = enabled
        updateState()
        log("Smart Double-Click (Tap to Open) ${if (enabled) "ENABLED" else "DISABLED"}")
    }

    /**
     * Enables or disables Double-Tap Coordinate Stabilization (snapping tap 2 to tap 1).
     */
    fun setDoubleTapStabilizer(enabled: Boolean) {
        _isDoubleTapStabilizerEnabled.value = enabled
        updateState()
        log("Double-Tap Stabilizer ${if (enabled) "ENABLED" else "DISABLED"}")
    }

    /**
     * Enables or disables Long-Press Context Menu (Right Click).
     */
    fun setLongPressRightClick(enabled: Boolean) {
        _isLongPressRightClickEnabled.value = enabled
        updateState()
        log("Long-Press Right Click ${if (enabled) "ENABLED" else "DISABLED"}")
    }

    /**
     * Configures active UIBC input categories selected by the Source in M4/M14 SET_PARAMETER.
     */
    fun setInputCategories(useHidc: Boolean, useGeneric: Boolean) {
        useHidcInput = useHidc
        useGenericInput = useGeneric
        log("UIBC input categories configured: HIDC=$useHidc, GENERIC=$useGeneric")
    }

    /**
     * Called when WFD Source negotiates UIBC in M4 / M14 SET_PARAMETER.
     */
    fun onNegotiated(remoteIp: String, port: Int) {
        log("UIBC negotiated by Source: $remoteIp:$port")
        _isUibcNegotiated.value = true
        updateState()
        connect(remoteIp, port)
    }

    /**
     * Called when WFD Source disables UIBC (wfd_uibc_setting: disable) or RTSP tears down.
     */
    fun onDisabled() {
        log("UIBC disabled or session ended")
        _isUibcNegotiated.value = false
        updateState()
        disconnect()
    }

    /**
     * Connects to the Source's UIBC TCP port with automatic retry.
     * Idempotent when a connection or connect worker is already active for [remoteIp]:[port].
     */
    fun connect(remoteIp: String, port: Int) {
        val endpointKey = "$remoteIp:$port"
        val wantHidc = useHidcInput
        synchronized(connectLock) {
            val modeMatches = activeHidcConfigured == wantHidc
            val alreadyConnected = activeTargetEndpoint == endpointKey &&
                modeMatches &&
                _isUibcConnected.value &&
                activeSocket?.isConnected == true &&
                activeSocket?.isClosed == false
            val connectInProgress = activeTargetEndpoint == endpointKey &&
                modeMatches &&
                connectionJob?.isActive == true
            if (alreadyConnected || connectInProgress) {
                log("UIBC already active/in-progress for $endpointKey")
                return
            }

            disconnectLocked()
            activeTargetEndpoint = endpointKey
            activeHidcConfigured = wantHidc
            connectionJob = managerScope.launch {
                log("Starting UIBC connection worker for $remoteIp:$port...")
                var connectedSocket: Socket? = null
                var outStream: OutputStream? = null

                // Windows UIBC TCP listener may take 1-3 seconds to become active after M4/M7 negotiation.
                // Retry for up to 30 attempts (30 seconds) to ensure reliable handshake.
                for (attempt in 1..30) {
                    if (!isActive) break
                    val s = Socket()
                    try {
                        s.tcpNoDelay = true
                        s.reuseAddress = true
                        s.soTimeout = 15000
                        try {
                            s.trafficClass = 0xB8 // DSCP EF low-latency WMM priority
                        } catch (_: Exception) {}

                        NetworkMonitor.bindSocketToDestinationNetwork(context, s, remoteIp) { msg ->
                            log(msg)
                        }

                        s.connect(InetSocketAddress(remoteIp, port), 2000)
                        synchronized(connectLock) {
                            if (!isActive || activeTargetEndpoint != endpointKey) {
                                try { s.close() } catch (_: Exception) {}
                                return@launch
                            }
                            activeSocket = s
                        }
                        val stream = BufferedOutputStream(s.getOutputStream(), 1024)

                        // Immediately transmit Windows Absolute Mouse, Touchscreen, and Pen HID Report Descriptors over HIDC (Usage = 0x01)
                        // Grounded in WFD Spec Section 4.11.2 and Windows Virtual HID Framework (VHF) requirements
                        if (wantHidc) {
                            val mouseDescPacket = UibcProtocol.buildHidcReportDescriptorPacket(
                                inputPath = HidInputPath.USB.value,
                                hidType = HidType.MOUSE.value,
                                descriptor = UibcProtocol.WINDOWS_MOUSE_REPORT_DESCRIPTOR
                            )
                            stream.write(mouseDescPacket)
                            val touchDescPacket = UibcProtocol.buildHidcReportDescriptorPacket(
                                inputPath = HidInputPath.USB.value,
                                hidType = HidType.MULTI_TOUCH.value,
                                descriptor = UibcProtocol.WINDOWS_TOUCHSCREEN_REPORT_DESCRIPTOR
                            )
                            stream.write(touchDescPacket)
                            val penDescPacket = UibcProtocol.buildHidcReportDescriptorPacket(
                                inputPath = HidInputPath.USB.value,
                                hidType = HidType.SINGLE_TOUCH.value,
                                descriptor = UibcProtocol.WINDOWS_PEN_REPORT_DESCRIPTOR
                            )
                            stream.write(penDescPacket)
                            stream.flush()
                            log(">>> Dispatched HIDC Mouse, Touchscreen & Pen Report Descriptors to Windows VHF!")
                        } else {
                            log(">>> UIBC operating in GENERIC input mode (skipping HIDC descriptors)")
                        }

                        synchronized(connectLock) {
                            if (!isActive || activeTargetEndpoint != endpointKey) {
                                try { s.close() } catch (_: Exception) {}
                                return@launch
                            }
                            connectedSocket = s
                            outStream = stream
                            while (eventChannel.tryReceive().isSuccess) {}
                            _isUibcConnected.value = true
                            updateState()
                        }
                        log(">>> UIBC TCP channel successfully CONNECTED to $remoteIp:$port on attempt $attempt! (TCP_NODELAY=true)")
                        break
                    } catch (e: CancellationException) {
                        synchronized(connectLock) {
                            if (activeSocket === s) activeSocket = null
                        }
                        try { s.close() } catch (_: Exception) {}
                        throw e
                    } catch (e: Exception) {
                        synchronized(connectLock) {
                            if (activeSocket === s) activeSocket = null
                        }
                        try {
                            s.close()
                        } catch (_: Exception) {}
                        if (attempt == 1 || attempt % 5 == 0) {
                            log("UIBC connect attempt $attempt/30 to $remoteIp:$port: ${e.message}")
                        }
                        if (!isActive || activeTargetEndpoint != endpointKey) {
                            break
                        }
                        if (attempt < 30) {
                            delay(1000)
                        }
                    }
                }

                if (connectedSocket == null || outStream == null || !isActive) {
                    log("UIBC failed to connect to $remoteIp:$port after 30 attempts")
                    val currentJob = coroutineContext[Job]
                    synchronized(connectLock) {
                        if (connectionJob === currentJob) {
                            connectionJob = null
                            if (activeTargetEndpoint == endpointKey) {
                                activeTargetEndpoint = null
                            }
                            _isUibcConnected.value = false
                            updateState()
                        }
                    }
                    return@launch
                }

                try {
                    var lastCounterPublishMs = 0L
                    while (isActive && connectedSocket!!.isConnected && !connectedSocket!!.isClosed) {
                        var packet: ByteArray? = eventChannel.receive()
                        try {
                            var sentInBurst = 0
                            var lastCount = 0L
                            var drainedChannel = false
                            while (packet != null && sentInBurst < 8) {
                                outStream!!.write(packet)
                                sentInBurst++
                                lastCount = packetCounter.incrementAndGet()
                                if (sentInBurst < 8) {
                                    val next = eventChannel.tryReceive().getOrNull()
                                    if (next == null) drainedChannel = true
                                    packet = next
                                } else {
                                    packet = null
                                }
                            }
                            outStream!!.flush()
                            val now = System.currentTimeMillis()
                            if (lastCount > 0L && (drainedChannel || now - lastCounterPublishMs >= 80L)) {
                                lastCounterPublishMs = now
                                _packetsSent.value = lastCount
                                updateState()
                            }
                        } catch (e: Exception) {
                            log("Error transmitting UIBC packet: ${e.message}")
                            break
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log("UIBC channel error: ${e.message}")
                } finally {
                    try {
                        connectedSocket?.close()
                    } catch (_: Exception) {}
                    val currentJob = coroutineContext[Job]
                    synchronized(connectLock) {
                        if (activeSocket === connectedSocket) {
                            activeSocket = null
                            _isUibcConnected.value = false
                            updateState()
                        }
                        if (connectionJob === currentJob) {
                            connectionJob = null
                            if (activeTargetEndpoint == endpointKey) {
                                activeTargetEndpoint = null
                            }
                        }
                    }
                    log("UIBC TCP channel closed")
                }
            }
        }
    }

    private var videoWidth: Int = 1920
    private var videoHeight: Int = 1080
    @Volatile
    private var isPrimaryButtonDown: Boolean = false

    /**
     * Updates active video stream resolution for accurate 15-bit HID coordinate normalization.
     */
    fun setVideoDimensions(width: Int, height: Int) {
        if (width > 0 && height > 0) {
            videoWidth = width
            videoHeight = height
        }
    }

    /**
     * Enqueues a touch or stylus event for transmission to the Windows PC.
     * Dispatches both HIDC (Windows Virtual HID Framework) and Generic (WFD standard) packets.
     */
    /**
     * Dispatches high-precision active stylus/pen event with pressure and tilt over UIBC.
     */
    fun sendStylusEvent(pointer: TouchPointer, isDown: Boolean, inRange: Boolean = true) {
        if (!_isTouchEnabled.value || !_isUibcConnected.value) return

        try {
            if (!useHidcInput) {
                if (useGenericInput) {
                    val genericType = when {
                        isDown -> GenericInputType.LEFT_MOUSE_DOWN_TOUCH_DOWN
                        !inRange -> GenericInputType.LEFT_MOUSE_UP_TOUCH_UP
                        else -> return // Skip hover in Generic-only mode to avoid phantom clicks
                    }
                    val genericPacket = UibcProtocol.buildGenericTouchEvent(
                        type = genericType,
                        pointers = listOf(pointer)
                    )
                    if (eventChannel.trySend(genericPacket).isSuccess) {
                        val mode = if (isDown) "DOWN" else "UP"
                        val info = "Stylus $mode (${pointer.x}, ${pointer.y})"
                        _lastEventInfo.value = info
                        _state.update {
                            it.copy(
                                isStylusActive = true,
                                lastStylusPressure = if (isDown) pointer.pressure else 0.0f,
                                lastStylusTilt = "${pointer.tiltXDeg.toInt()}°, ${pointer.tiltYDeg.toInt()}°",
                                lastEvent = info
                            )
                        }
                    }
                }
                return
            }

            val penPacket = UibcProtocol.buildHidcPenReportPacket(
                isDown = isDown,
                inRange = inRange,
                isBarrel = pointer.isBarrelSwitch,
                isEraser = pointer.isEraser,
                normX = pointer.x,
                normY = pointer.y,
                pressure = if (isDown) pointer.pressure else 0.0f,
                tiltXDeg = pointer.tiltXDeg,
                tiltYDeg = pointer.tiltYDeg,
                videoWidth = videoWidth,
                videoHeight = videoHeight
            )
            val success = eventChannel.trySend(penPacket).isSuccess
            if (success) {
                val mode = if (isDown) "DOWN" else if (inRange) "HOVER" else "UP"
                val clampedPressure = pointer.pressure.coerceIn(0.0f, 1.0f)
                val wasDown = lastStylusDown
                val wasActive = _state.value.isStylusActive
                lastStylusDown = isDown && inRange
                val isDiscreteTransition = (isDown != wasDown) || (inRange != wasActive)
                if (isDiscreteTransition || shouldPublishUiEvent()) {
                    val pressPct = (clampedPressure * 100).toInt()
                    val info = "Stylus $mode (${pointer.x}, ${pointer.y}) P:$pressPct% T:(${pointer.tiltXDeg.toInt()}°,${pointer.tiltYDeg.toInt()}°)"
                    _lastEventInfo.value = info
                    _state.update {
                        it.copy(
                            isStylusActive = inRange,
                            lastStylusPressure = if (isDown) clampedPressure else 0.0f,
                            lastStylusTilt = "${pointer.tiltXDeg.toInt()}°, ${pointer.tiltYDeg.toInt()}°",
                            lastEvent = info
                        )
                    }
                }
            }
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) {
                Log.e(TAG, "Failed to build stylus UIBC packet: ${e.message}", e)
            }
        }
    }

    fun sendTouchEvent(type: GenericInputType, pointers: List<TouchPointer>) {
        if (!_isTouchEnabled.value || !_isUibcConnected.value) {
            return
        }

        try {
            val primary = pointers.firstOrNull() ?: return
            val isDown = (type == GenericInputType.LEFT_MOUSE_DOWN_TOUCH_DOWN || type == GenericInputType.MOUSE_MOVE_TOUCH_MOVE)

            // Route active stylus directly to Windows Pen digitizer when HIDC is active
            if (primary.isStylus && useHidcInput) {
                sendStylusEvent(primary, isDown = isDown, inRange = primary.inRange)
                return
            }

            val packet = if (useHidcInput) {
                val buttons = when (type) {
                    GenericInputType.LEFT_MOUSE_DOWN_TOUCH_DOWN -> {
                        isPrimaryButtonDown = true
                        0x01
                    }
                    GenericInputType.LEFT_MOUSE_UP_TOUCH_UP -> {
                        isPrimaryButtonDown = false
                        0x00
                    }
                    GenericInputType.MOUSE_MOVE_TOUCH_MOVE -> if (isPrimaryButtonDown) 0x01 else 0x00
                    else -> 0x00
                }
                // Dispatch Absolute HIDC Mouse report so Windows VHF moves & clicks without Feature Report GET_FEATURE
                UibcProtocol.buildHidcAbsoluteMouseReportPacket(
                    buttons = buttons,
                    normX = primary.x,
                    normY = primary.y,
                    videoWidth = videoWidth,
                    videoHeight = videoHeight
                )
            } else if (useGenericInput) {
                // Fallback to WFD Generic Touch Input when Source negotiates GENERIC without HIDC
                UibcProtocol.buildGenericTouchEvent(type = type, pointers = pointers)
            } else {
                return
            }

            val success = eventChannel.trySend(packet).isSuccess
            if (success) {
                val toolType = if (primary.isStylus) "Stylus" else "Touch"
                val actionLabel = when (type) {
                    GenericInputType.LEFT_MOUSE_DOWN_TOUCH_DOWN -> "DOWN"
                    GenericInputType.LEFT_MOUSE_UP_TOUCH_UP -> "UP"
                    GenericInputType.MOUSE_MOVE_TOUCH_MOVE -> if (isPrimaryButtonDown || !useHidcInput) "MOVE" else "HOVER"
                    else -> type.name
                }
                if (type != GenericInputType.MOUSE_MOVE_TOUCH_MOVE || shouldPublishUiEvent()) {
                    _lastEventInfo.value = "$actionLabel $toolType (${primary.x}, ${primary.y})"
                    if (BuildConfig.DEBUG) {
                        Log.d(TAG, "UIBC touch event sent: ${_lastEventInfo.value}")
                    }
                    updateState()
                }
            }
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) {
                Log.e(TAG, "Failed to build UIBC packet: ${e.message}", e)
            }
        }
    }

    /**
     * Synthesizes a high-precision touch click sequence at the specified coordinates.
     *
     * Grounded in Windows User-Mode Driver Framework (WUDF) behavior:
     * 1. Holds Touch Down for 40ms to satisfy Windows message queue debouncing.
     * 2. Delivers Touch Up for complete lift-off detection.
     * 3. For double clicks: executes second click at the EXACT same pixel coordinate (0px drift),
     *    satisfying Windows SM_CXDOUBLECLK (4px threshold) and opening desktop apps immediately.
     */
    fun sendClick(x: Int, y: Int, isDouble: Boolean = false, pointerId: Int = 0) {
        if (!_isTouchEnabled.value || !_isUibcConnected.value) return

        gestureJob?.cancel()
        gestureJob = managerScope.launch {
            val ptr = listOf(TouchPointer(pointerId, x, y))

            if (useHidcInput || useGenericInput) {
                sendTouchEvent(GenericInputType.MOUSE_MOVE_TOUCH_MOVE, ptr)
                delay(15)
                if (!isActive || !_isTouchEnabled.value || !_isUibcConnected.value) return@launch
            }

            // Click 1: Touch Down
            sendTouchEvent(GenericInputType.LEFT_MOUSE_DOWN_TOUCH_DOWN, ptr)
            delay(40) // 40ms press hold for debouncing
            if (!isActive || !_isTouchEnabled.value || !_isUibcConnected.value) return@launch
            // Click 1: Touch Up
            sendTouchEvent(GenericInputType.LEFT_MOUSE_UP_TOUCH_UP, ptr)

            if (isDouble) {
                delay(60) // Inter-tap interval for Windows double-tap app launch
                if (!isActive || !_isTouchEnabled.value || !_isUibcConnected.value) return@launch
                if (useHidcInput || useGenericInput) {
                    sendTouchEvent(GenericInputType.MOUSE_MOVE_TOUCH_MOVE, ptr)
                    delay(10)
                    if (!isActive || !_isTouchEnabled.value || !_isUibcConnected.value) return@launch
                }
                // Click 2: Touch Down at exact same coordinate (0 pixel drift!)
                sendTouchEvent(GenericInputType.LEFT_MOUSE_DOWN_TOUCH_DOWN, ptr)
                delay(40)
                if (!isActive || !_isTouchEnabled.value || !_isUibcConnected.value) return@launch
                // Click 2: Touch Up
                sendTouchEvent(GenericInputType.LEFT_MOUSE_UP_TOUCH_UP, ptr)
                _lastEventInfo.value = "OPEN_APP ($x, $y) [2x]"
                updateState()
            } else {
                _lastEventInfo.value = "CLICK ($x, $y) [1x]"
                updateState()
            }
        }
    }

    /**
     * Sends keyboard event over UIBC via both HIDC and Generic formats.
     */
    fun sendKeyEvent(keyCode: Int, isDown: Boolean) {
        if (!_isTouchEnabled.value || !_isUibcConnected.value) return
        if (!useHidcInput && !useGenericInput) return
        try {
            if (useHidcInput) {
                // 1. HIDC Keyboard Report (USB HID Usage Table: 0x65 for Application/Context Menu)
                val usbKeyCode = if (keyCode == 0x5D) 0x65 else keyCode
                val hidcKeyPacket = UibcProtocol.buildHidcKeyboardReportPacket(
                    modifiers = 0,
                    keyCode = if (isDown) usbKeyCode else 0x00
                )
                eventChannel.trySend(hidcKeyPacket)
            }

            if (useGenericInput) {
                // 2. Generic Keyboard Report
                val packet = UibcProtocol.buildGenericKeyEvent(isDown = isDown, keyCode1 = keyCode)
                eventChannel.trySend(packet)
            }

            val action = if (isDown) "KEY_DOWN" else "KEY_UP"
            _lastEventInfo.value = "$action 0x${keyCode.toString(16).uppercase()}"
            updateState()
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) {
                Log.e(TAG, "Failed to build UIBC key packet: ${e.message}", e)
            }
        }
    }

    /**
     * Synthesizes a Windows Right-Click / Context Menu invocation at (x, y).
     *
     * Dispatches HIDC Mouse Right Click (Button 2) and Windows Application Menu Key (0x65 / 0x5D).
     */
    fun sendRightClick(x: Int, y: Int, pointerId: Int = 0) {
        if (!_isTouchEnabled.value || !_isUibcConnected.value) return
        gestureJob?.cancel()
        gestureJob = managerScope.launch {
            val ptr = listOf(TouchPointer(pointerId, x, y))
            sendTouchEvent(GenericInputType.MOUSE_MOVE_TOUCH_MOVE, ptr)
            delay(20)
            if (!isActive || !_isTouchEnabled.value || !_isUibcConnected.value) return@launch

            if (useHidcInput) {
                // HIDC Absolute Mouse Right Click Down/Up (Button 2 = 0x02) at exact (x, y)
                val rightDown = UibcProtocol.buildHidcAbsoluteMouseReportPacket(
                    buttons = 0x02,
                    normX = x,
                    normY = y,
                    videoWidth = videoWidth,
                    videoHeight = videoHeight
                )
                eventChannel.trySend(rightDown)
                delay(40)
                if (!isActive || !_isTouchEnabled.value || !_isUibcConnected.value) return@launch
                val rightUp = UibcProtocol.buildHidcAbsoluteMouseReportPacket(
                    buttons = 0x00,
                    normX = x,
                    normY = y,
                    videoWidth = videoWidth,
                    videoHeight = videoHeight
                )
                eventChannel.trySend(rightUp)
            } else if (useGenericInput) {
                // Generic Category 0: focus item then dispatch VK_APPS context menu key (0x5D)
                sendTouchEvent(GenericInputType.LEFT_MOUSE_DOWN_TOUCH_DOWN, ptr)
                delay(30)
                if (!isActive || !_isTouchEnabled.value || !_isUibcConnected.value) return@launch
                sendTouchEvent(GenericInputType.LEFT_MOUSE_UP_TOUCH_UP, ptr)
                delay(30)
                if (!isActive || !_isTouchEnabled.value || !_isUibcConnected.value) return@launch
                val downKey = UibcProtocol.buildGenericKeyEvent(isDown = true, keyCode1 = 0x5D)
                eventChannel.trySend(downKey)
                delay(40)
                if (!isActive || !_isTouchEnabled.value || !_isUibcConnected.value) return@launch
                val upKey = UibcProtocol.buildGenericKeyEvent(isDown = false, keyCode1 = 0x5D)
                eventChannel.trySend(upKey)
            }

            _lastEventInfo.value = "RIGHT_CLICK ($x, $y)"
            updateState()
        }
    }

    /**
     * Disconnects the UIBC TCP session.
     */
    fun disconnect() {
        synchronized(connectLock) {
            disconnectLocked()
        }
    }

    private fun disconnectLocked() {
        gestureJob?.cancel()
        gestureJob = null
        connectionJob?.cancel()
        connectionJob = null
        activeTargetEndpoint = null
        activeHidcConfigured = null
        try {
            activeSocket?.close()
        } catch (_: Exception) {}
        activeSocket = null
        isPrimaryButtonDown = false
        lastStylusDown = false
        while (eventChannel.tryReceive().isSuccess) {}
        _isUibcConnected.value = false
        updateState()
    }

    fun release() {
        disconnect()
        managerScope.coroutineContext[Job]?.cancel()
    }

    private fun log(message: String) {
        onLog("[UIBC] $message")
    }
}
