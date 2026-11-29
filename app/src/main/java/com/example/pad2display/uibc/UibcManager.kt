package com.example.pad2display.uibc

import android.util.Log
import com.example.pad2display.BuildConfig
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.atomic.AtomicLong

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
    private val onLog: (String) -> Unit = {}
) {
    private val managerScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var connectionJob: Job? = null
    @Volatile
    private var activeSocket: Socket? = null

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
        _state.value = _state.value.copy(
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

    private val packetCounter = AtomicLong(0)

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
     */
    fun connect(remoteIp: String, port: Int) {
        if (_isUibcConnected.value && activeSocket?.isConnected == true && activeSocket?.isClosed == false) {
            log("UIBC already connected to $remoteIp:$port")
            return
        }

        disconnect()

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

                    val localAddr = findLocalAddressForDestination(remoteIp)
                    if (localAddr != null) {
                        try {
                            s.bind(InetSocketAddress(localAddr, 0))
                            log("UIBC socket bound to local IP ${localAddr.hostAddress} for destination $remoteIp")
                        } catch (e: Exception) {
                            log("Notice: UIBC socket local bind: ${e.message}")
                        }
                    }

                    s.connect(InetSocketAddress(remoteIp, port), 2000)
                    connectedSocket = s
                    activeSocket = s
                    outStream = s.getOutputStream()
                    _isUibcConnected.value = true
                    updateState()
                    log(">>> UIBC TCP channel successfully CONNECTED to $remoteIp:$port on attempt $attempt! (TCP_NODELAY=true)")

                    // Immediately transmit Windows Touchscreen and Pen Digitizer HID Report Descriptors over HIDC (Usage = 0x01)
                    // Grounded in WFD Spec Section 4.11.2 and Windows Virtual HID Framework (VHF) requirements
                    try {
                        // Immediately transmit Windows Touchscreen HID Report Descriptor over HIDC (Usage = 0x01)
                        // Grounded in WFD Spec Section 4.11.2 and Windows Virtual HID Framework (VHF) requirements
                        val touchDescPacket = UibcProtocol.buildHidcReportDescriptorPacket(
                            inputPath = HidInputPath.USB.value,
                            hidType = HidType.MULTI_TOUCH.value,
                            descriptor = UibcProtocol.WINDOWS_TOUCHSCREEN_REPORT_DESCRIPTOR
                        )
                        outStream.write(touchDescPacket)
                        outStream.flush()
                        log(">>> Dispatched HIDC Touchscreen Report Descriptor (${UibcProtocol.WINDOWS_TOUCHSCREEN_REPORT_DESCRIPTOR.size} bytes, Usage=0x01, Type=MultiTouch) to Windows VHF!")
                    } catch (e: Exception) {
                        log("Notice: Error sending HID descriptor: ${e.message}")
                    }
                    break
                } catch (e: Exception) {
                    try {
                        s.close()
                    } catch (_: Exception) {}
                    if (attempt == 1 || attempt % 5 == 0) {
                        log("UIBC connect attempt $attempt/30 to $remoteIp:$port: ${e.message}")
                    }
                    if (attempt < 30) {
                        delay(1000)
                    }
                }
            }

            if (connectedSocket == null || outStream == null || !isActive) {
                log("UIBC failed to connect to $remoteIp:$port after 30 attempts")
                _isUibcConnected.value = false
                updateState()
                return@launch
            }

            try {
                while (isActive && connectedSocket.isConnected && !connectedSocket.isClosed) {
                    val packet = eventChannel.receive()
                    try {
                        outStream.write(packet)
                        outStream.flush()
                        val count = packetCounter.incrementAndGet()
                        _packetsSent.value = count
                        updateState()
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
                _isUibcConnected.value = false
                updateState()
                try {
                    connectedSocket.close()
                } catch (_: Exception) {}
                activeSocket = null
                log("UIBC TCP channel closed")
            }
        }
    }

    private var videoWidth: Int = 1920
    private var videoHeight: Int = 1080
    private var lastCursorX: Int = 0
    private var lastCursorY: Int = 0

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
                val pressPct = (pointer.pressure * 100).toInt()
                _lastEventInfo.value = "Stylus $mode (${pointer.x}, ${pointer.y}) P:$pressPct% T:(${pointer.tiltXDeg.toInt()}°,${pointer.tiltYDeg.toInt()}°)"
                _state.value = _state.value.copy(
                    isStylusActive = true,
                    lastStylusPressure = if (isDown) pointer.pressure else 0.0f,
                    lastStylusTilt = "${pointer.tiltXDeg.toInt()}°, ${pointer.tiltYDeg.toInt()}°",
                    lastEvent = _lastEventInfo.value
                )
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

            // Route active stylus directly to Windows Pen digitizer
            if (primary.isStylus) {
                sendStylusEvent(primary, isDown = isDown, inRange = primary.inRange)
                return
            }

            // Dispatch HIDC Touch Report directly to Windows Virtual HID Framework (VHF) Touchscreen
            val hidcTouchPacket = UibcProtocol.buildHidcTouchReportPacket(
                isDown = isDown,
                contactId = primary.pointerId,
                normX = primary.x,
                normY = primary.y,
                videoWidth = videoWidth,
                videoHeight = videoHeight
            )
            val success = eventChannel.trySend(hidcTouchPacket).isSuccess
            if (success) {
                val toolType = if (primary.isStylus) "Stylus" else "Touch"
                val state = if (isDown) "DOWN" else "UP"
                _lastEventInfo.value = "$state $toolType (${primary.x}, ${primary.y})"
                if (BuildConfig.DEBUG) {
                    Log.d(TAG, "UIBC touch event sent: $_lastEventInfo.value")
                }
                updateState()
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
     * 2. Delivers Touch Up with Contact Count = 1 for complete lift-off detection.
     * 3. For double clicks: executes second click at the EXACT same pixel coordinate (0px drift),
     *    satisfying Windows SM_CXDOUBLECLK (4px threshold) and opening desktop apps immediately.
     */
    fun sendClick(x: Int, y: Int, isDouble: Boolean = false, pointerId: Int = 0) {
        if (!_isTouchEnabled.value || !_isUibcConnected.value) return

        managerScope.launch {
            val ptr = listOf(TouchPointer(pointerId, x, y))

            // Click 1: Touch Down
            sendTouchEvent(GenericInputType.LEFT_MOUSE_DOWN_TOUCH_DOWN, ptr)
            delay(40) // 40ms press hold for debouncing
            // Click 1: Touch Up
            sendTouchEvent(GenericInputType.LEFT_MOUSE_UP_TOUCH_UP, ptr)

            if (isDouble) {
                delay(60) // Inter-tap interval for Windows double-tap app launch
                // Click 2: Touch Down at exact same coordinate (0 pixel drift!)
                sendTouchEvent(GenericInputType.LEFT_MOUSE_DOWN_TOUCH_DOWN, ptr)
                delay(40)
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
        try {
            // 1. HIDC Keyboard Report (USB HID Usage Table: 0x65 for Application/Context Menu)
            val usbKeyCode = if (keyCode == 0x5D) 0x65 else keyCode
            val hidcKeyPacket = UibcProtocol.buildHidcKeyboardReportPacket(
                modifiers = 0,
                keyCode = if (isDown) usbKeyCode else 0x00
            )
            eventChannel.trySend(hidcKeyPacket)

            // 2. Generic Keyboard Report
            val packet = UibcProtocol.buildGenericKeyEvent(isDown = isDown, keyCode1 = keyCode)
            eventChannel.trySend(packet)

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
        managerScope.launch {
            val ptr = listOf(TouchPointer(pointerId, x, y))
            sendTouchEvent(GenericInputType.MOUSE_MOVE_TOUCH_MOVE, ptr)
            delay(20)

            // 1. HIDC Mouse Right Click Down (Button 2 = 0x02)
            val rightDown = UibcProtocol.buildHidcMouseReportPacket(buttons = 0x02, dx = 0, dy = 0)
            eventChannel.trySend(rightDown)
            delay(40)
            val rightUp = UibcProtocol.buildHidcMouseReportPacket(buttons = 0x00, dx = 0, dy = 0)
            eventChannel.trySend(rightUp)

            // 2. Windows VK_APPS / USB HID Application Menu key (0x5D / 0x65)
            sendKeyEvent(0x5D, isDown = true)
            delay(40)
            sendKeyEvent(0x5D, isDown = false)

            _lastEventInfo.value = "RIGHT_CLICK ($x, $y)"
            updateState()
        }
    }

    /**
     * Disconnects the UIBC TCP session.
     */
    fun disconnect() {
        connectionJob?.cancel()
        connectionJob = null
        try {
            activeSocket?.close()
        } catch (_: Exception) {}
        activeSocket = null
        _isUibcConnected.value = false
        updateState()
    }

    /**
     * Finds local network interface IP sharing the subnet with destIp (essential for Wi-Fi Direct p2p0 routing).
     */
    private fun findLocalAddressForDestination(destIp: String): InetAddress? {
        try {
            val destParts = destIp.split(".").mapNotNull { it.toIntOrNull() }
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList() ?: return null

            // 1. Check for exact /24 subnet match (e.g. 192.168.137.x or 192.168.0.x)
            for (intf in interfaces) {
                if (!intf.isUp || intf.isLoopback) continue
                for (addr in intf.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val localParts = addr.hostAddress?.split(".")?.mapNotNull { it.toIntOrNull() } ?: emptyList()
                        if (localParts.size >= 3 && destParts.size >= 3 &&
                            localParts[0] == destParts[0] &&
                            localParts[1] == destParts[1] &&
                            localParts[2] == destParts[2]
                        ) {
                            return addr
                        }
                    }
                }
            }

            // 2. Check for any interface whose name contains "p2p"
            for (intf in interfaces) {
                if (!intf.isUp || intf.isLoopback) continue
                if (intf.name.contains("p2p", ignoreCase = true)) {
                    for (addr in intf.inetAddresses) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            return addr
                        }
                    }
                }
            }
        } catch (_: Exception) {}
        return null
    }

    fun release() {
        disconnect()
        managerScope.coroutineContext[Job]?.cancel()
    }

    private fun log(message: String) {
        if (BuildConfig.DEBUG) {
            Log.w(TAG, message)
        }
        onLog("[UIBC] $message")
    }
}
