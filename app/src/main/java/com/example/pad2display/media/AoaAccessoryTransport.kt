package com.example.pad2display.media

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.example.pad2display.BuildConfig
import com.example.pad2display.rtsp.DEFAULT_RTSP_PORT
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "AoaAccessoryTransport"
private const val ACCESSORY_READ_BUFFER_BYTES = 16384 // Must exceed bulk wMaxPacketSize (512/1024) to avoid USB babble EOVERFLOW
private const val PERMISSION_DENY_COOLDOWN_MS = 15_000L
private const val PENDING_PERMISSION_WINDOW_MS = 10_000L
private const val ACCESSORY_MANUFACTURER = "SecondScreen"
private const val ACCESSORY_MODEL = "SecondScreen Display"

/**
 * Manages USB Accessory (AOA 2.0) I/O and local loopback bridging so Windows can stream
 * Miracast RTSP + MPEG-TS video + UIBC touch over a single USB-C bulk endpoint without ADB or tethering.
 *
 * Keeps the opened [ParcelFileDescriptor] alive across RTSP session teardowns until USB detach
 * so reconnects do not require replugging the cable.
 */
class AoaAccessoryTransport(
    context: Context,
    private val rtspPort: Int = DEFAULT_RTSP_PORT,
    private val onMediaTsData: (ByteArray, Int, Int) -> Unit,
    private val onAccessorySessionActive: (Boolean, String?) -> Unit,
    private val onLog: (String) -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val usbManager = appContext.getSystemService(Context.USB_SERVICE) as? UsbManager
    private val permissionAction = "${appContext.packageName}.ACTION_USB_PERMISSION"

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val writeLock = Any()
    private val rtspBridgeLock = Any()
    private val uibcLock = Any()
    private val lifecycleLock = Any()
    private val receiversRegistered = AtomicBoolean(false)
    private val released = AtomicBoolean(false)

    private val deniedCooldownMap = ConcurrentHashMap<String, Long>()
    private val pendingPermissionMap = ConcurrentHashMap<String, Long>()

    @Volatile
    private var closing = false
    @Volatile
    private var activeAccessory: UsbAccessory? = null
    @Volatile
    private var activePfd: ParcelFileDescriptor? = null
    @Volatile
    private var accessoryIn: BufferedInputStream? = null
    @Volatile
    private var accessoryOut: OutputStream? = null
    @Volatile
    private var readerThread: Thread? = null

    @Volatile
    private var rtspSocket: Socket? = null
    @Volatile
    private var rtspOut: OutputStream? = null
    @Volatile
    private var rtspPumpJob: Job? = null

    @Volatile
    private var uibcBridgeServer: ServerSocket? = null
    @Volatile
    private var activeUibcClient: Socket? = null
    @Volatile
    private var uibcAcceptJob: Job? = null
    @Volatile
    var uibcBridgePort: Int = 0
        private set

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _accessoryDescription = MutableStateFlow<String?>(null)
    val accessoryDescription: StateFlow<String?> = _accessoryDescription.asStateFlow()

    private val _stats = MutableStateFlow(RtpReceiverStats())
    val stats: StateFlow<RtpReceiverStats> = _stats.asStateFlow()

    private val permissionReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != permissionAction) return
            val accessory = IntentCompat.getParcelableExtra(
                intent,
                UsbManager.EXTRA_ACCESSORY,
                UsbAccessory::class.java
            )
            val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
            if (accessory == null || !matchesFilter(accessory)) return

            val key = accessoryKey(accessory)
            pendingPermissionMap.remove(key)

            if (granted) {
                deniedCooldownMap.remove(key)
                onLog("USB Accessory permission granted for ${accessory.model}")
                openAccessory(accessory)
            } else {
                deniedCooldownMap[key] = SystemClock.elapsedRealtime() + PERMISSION_DENY_COOLDOWN_MS
                onLog("USB Accessory permission denied for ${accessory.model}; retry cooled down 15s")
            }
        }
    }

    private val usbSystemReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val accessory = IntentCompat.getParcelableExtra(
                intent,
                UsbManager.EXTRA_ACCESSORY,
                UsbAccessory::class.java
            ) ?: return
            if (!matchesFilter(accessory)) return

            when (action) {
                UsbManager.ACTION_USB_ACCESSORY_ATTACHED -> {
                    onLog("USB Accessory attached broadcast: ${accessory.manufacturer} / ${accessory.model}")
                    handleAccessory(accessory)
                }
                UsbManager.ACTION_USB_ACCESSORY_DETACHED -> {
                    val key = accessoryKey(accessory)
                    pendingPermissionMap.remove(key)
                    deniedCooldownMap.remove(key)
                    if (activeAccessory?.let { accessoryKey(it) == key } == true) {
                        onLog("USB Accessory detached")
                        closeAccessory()
                    }
                }
            }
        }
    }

    fun start() {
        if (released.get()) return
        if (receiversRegistered.compareAndSet(false, true)) {
            ContextCompat.registerReceiver(
                appContext,
                permissionReceiver,
                IntentFilter(permissionAction),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            ContextCompat.registerReceiver(
                appContext,
                usbSystemReceiver,
                IntentFilter().apply {
                    addAction(UsbManager.ACTION_USB_ACCESSORY_ATTACHED)
                    addAction(UsbManager.ACTION_USB_ACCESSORY_DETACHED)
                },
                ContextCompat.RECEIVER_EXPORTED
            )
        }
        scanConnectedAccessory()
    }

    fun scanConnectedAccessory() {
        if (released.get()) return
        val mgr = usbManager ?: return
        val list = try {
            mgr.accessoryList
        } catch (e: Exception) {
            if (BuildConfig.DEBUG) Log.w(TAG, "accessoryList query failed: ${e.message}")
            null
        } ?: return

        val matched = list.firstOrNull { matchesFilter(it) } ?: return
        handleAccessory(matched)
    }

    fun handleAccessory(accessory: UsbAccessory) {
        if (released.get() || !matchesFilter(accessory)) return
        val mgr = usbManager ?: return
        val key = accessoryKey(accessory)

        synchronized(lifecycleLock) {
            if (activePfd != null && activeAccessory?.let { accessoryKey(it) == key } == true) {
                return
            }
        }

        if (mgr.hasPermission(accessory)) {
            pendingPermissionMap.remove(key)
            openAccessory(accessory)
            return
        }

        val now = SystemClock.elapsedRealtime()
        val cooldownUntil = deniedCooldownMap[key] ?: 0L
        val pendingUntil = pendingPermissionMap[key] ?: 0L
        if (now < cooldownUntil || now < pendingUntil) {
            return
        }

        pendingPermissionMap[key] = now + PENDING_PERMISSION_WINDOW_MS
        val permIntent = Intent(permissionAction).apply {
            setPackage(appContext.packageName)
        }
        val flags = PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val pendingIntent = PendingIntent.getBroadcast(appContext, 0, permIntent, flags)
        onLog("Requesting USB Accessory permission for ${accessory.model}...")
        mgr.requestPermission(accessory, pendingIntent)
    }

    /**
     * Resets per-session loopback RTSP/media state without closing the underlying AOA USB file descriptor.
     * Notifies the Windows peer over CONTROL so desktop capture stops cleanly on Android-initiated teardown.
     */
    fun resetSessionOnly(notifyPeerTeardown: Boolean = false) {
        val hasRtsp = synchronized(rtspBridgeLock) { rtspSocket != null }
        closeRtspBridge()
        if (notifyPeerTeardown && hasRtsp && _isConnected.value) {
            scope.launch {
                val payload = "TEARDOWN".toByteArray(StandardCharsets.UTF_8)
                sendAoaFrame(AoaMultiplexer.CHANNEL_CONTROL, payload, 0, payload.size)
            }
        }
        _stats.value = RtpReceiverStats(isRunning = _isConnected.value, lastSender = if (_isConnected.value) "AOA USB" else "None")
    }

    private fun openAccessory(accessory: UsbAccessory) {
        if (released.get()) return
        val mgr = usbManager ?: return

        val openedFd: ParcelFileDescriptor
        val bufferedIn: BufferedInputStream
        synchronized(lifecycleLock) {
            if (activePfd != null && activeAccessory?.let { accessoryKey(it) == accessoryKey(accessory) } == true) {
                return
            }
            closeAccessoryLocked()
            closing = false

            val fd = try {
                mgr.openAccessory(accessory)
            } catch (e: Exception) {
                onLog("openAccessory failed: ${e.message}")
                null
            } ?: return

            if (!startUibcBridge()) {
                try { fd.close() } catch (_: Exception) {}
                onLog("Failed to bind local AOA UIBC loopback bridge")
                return
            }

            openedFd = fd
            bufferedIn = BufferedInputStream(FileInputStream(fd.fileDescriptor), ACCESSORY_READ_BUFFER_BYTES)
            activeAccessory = accessory
            activePfd = fd
            accessoryIn = bufferedIn
            accessoryOut = FileOutputStream(fd.fileDescriptor)
            _accessoryDescription.value = "${accessory.manufacturer} ${accessory.model}".trim()
            _isConnected.value = true
            _stats.value = RtpReceiverStats(isRunning = true, boundPort = 0, lastSender = "AOA USB")
        }

        // Engage Wired USB RTSP mode synchronously BEFORE starting readerThread so M1/M3 cannot hit UDP mode
        onLog("AOA USB Accessory opened: ${accessory.model} (UIBC loopback :$uibcBridgePort)")
        onAccessorySessionActive(true, accessory.model)

        synchronized(lifecycleLock) {
            if (closing || released.get() || activePfd !== openedFd) {
                return
            }
            val thread = Thread({
                runReaderLoop(bufferedIn, openedFd)
            }, "AoaAccessoryReader").apply {
                isDaemon = true
                start()
            }
            readerThread = thread
        }
    }

    private fun runReaderLoop(input: BufferedInputStream, ownerFd: ParcelFileDescriptor) {
        var packetCount = 0L
        var byteCount = 0L
        var windowStartMs = SystemClock.elapsedRealtime()
        var windowBytes = 0L

        try {
            while (!released.get() && !closing && activePfd === ownerFd) {
                val frame = AoaMultiplexer.readFrame(input) ?: break
                when (frame.channel) {
                    AoaMultiplexer.CHANNEL_RTSP -> {
                        if (!forwardRtspToLocalServer(frame.payload)) {
                            onLog("AOA RTSP loopback server :$rtspPort unavailable")
                        }
                    }
                    AoaMultiplexer.CHANNEL_MEDIA -> {
                        packetCount++
                        byteCount += frame.payload.size
                        windowBytes += frame.payload.size

                        val now = SystemClock.elapsedRealtime()
                        val elapsedMs = now - windowStartMs
                        if (elapsedMs >= 500 || packetCount <= 5) {
                            val mbps = if (elapsedMs > 0) {
                                Math.round(((windowBytes * 8.0) / (elapsedMs * 1000.0)) * 10.0) / 10.0
                            } else {
                                _stats.value.bitrateMbps
                            }
                            _stats.value = RtpReceiverStats(
                                packetsReceived = packetCount,
                                bytesReceived = byteCount,
                                bitrateMbps = mbps,
                                isRunning = true,
                                boundPort = 0,
                                lastSender = "AOA USB"
                            )
                            if (elapsedMs >= 500) {
                                windowStartMs = now
                                windowBytes = 0L
                            }
                        }
                        onMediaTsData(frame.payload, 0, frame.payload.size)
                    }
                    AoaMultiplexer.CHANNEL_CONTROL -> {
                        val cmd = frame.payload.toString(StandardCharsets.UTF_8).trim()
                        if (cmd.equals("TEARDOWN", ignoreCase = true) || cmd.equals("RESET", ignoreCase = true)) {
                            onLog("AOA control $cmd received — resetting RTSP session while keeping USB link open")
                            closeRtspBridge()
                            packetCount = 0L
                            byteCount = 0L
                            windowBytes = 0L
                            _stats.value = RtpReceiverStats(isRunning = true, boundPort = 0, lastSender = "AOA USB")
                        }
                    }
                    AoaMultiplexer.CHANNEL_UIBC -> {
                        // Upstream PC->Android UIBC messages are currently unused
                    }
                }
            }
        } catch (e: EOFException) {
            onLog("AOA USB Accessory stream reached EOF")
        } catch (_: InterruptedException) {
            // Normal teardown via closeAccessoryLocked()
        } catch (e: IOException) {
            if (activePfd === ownerFd && !closing && !released.get()) {
                onLog("AOA USB Accessory I/O closed: ${e.message}")
            }
        } finally {
            if (activePfd === ownerFd) {
                closeAccessory()
            }
        }
    }

    private fun forwardRtspToLocalServer(payload: ByteArray): Boolean {
        val out = ensureRtspBridgeConnected() ?: return false
        return try {
            out.write(payload)
            out.flush()
            true
        } catch (e: IOException) {
            onLog("AOA RTSP loopback write error: ${e.message}")
            closeRtspBridge()
            false
        }
    }

    private fun ensureRtspBridgeConnected(): OutputStream? {
        synchronized(rtspBridgeLock) {
            val existing = rtspSocket
            val existingOut = rtspOut
            if (existing != null && !existing.isClosed && existingOut != null) {
                return existingOut
            }
            closeRtspBridgeLocked()
        }

        // Connect outside rtspBridgeLock so lifecycle teardown/detach never stalls waiting on retry sleeps
        var connected: Socket? = null
        for (attempt in 0 until 15) {
            if (released.get() || closing || activePfd == null) break
            try {
                val s = Socket()
                s.tcpNoDelay = true
                s.soTimeout = 0
                s.connect(InetSocketAddress(InetAddress.getByName("127.0.0.1"), rtspPort), 1000)
                connected = s
                break
            } catch (_: IOException) {
                try {
                    Thread.sleep(100)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }
        if (connected == null) return null

        synchronized(rtspBridgeLock) {
            if (released.get() || closing || activePfd == null) {
                try { connected.close() } catch (_: Exception) {}
                return null
            }
            val existing = rtspSocket
            val existingOut = rtspOut
            if (existing != null && !existing.isClosed && existingOut != null) {
                try { connected.close() } catch (_: Exception) {}
                return existingOut
            }

            val socketOut = connected.getOutputStream()
            val socketIn = connected.getInputStream()
            rtspSocket = connected
            rtspOut = socketOut

            rtspPumpJob = scope.launch {
                val buf = ByteArray(8192)
                try {
                    while (isActive && !connected.isClosed) {
                        val n = socketIn.read(buf)
                        if (n <= 0) break
                        sendAoaFrame(AoaMultiplexer.CHANNEL_RTSP, buf, 0, n)
                    }
                } catch (_: IOException) {
                } finally {
                    synchronized(rtspBridgeLock) {
                        if (rtspSocket === connected) {
                            closeRtspBridgeLocked()
                        }
                    }
                }
            }
            return socketOut
        }
    }

    private fun startUibcBridge(): Boolean {
        closeUibcBridge()
        return try {
            val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
            synchronized(uibcLock) {
                uibcBridgeServer = server
                uibcBridgePort = server.localPort
            }
            uibcAcceptJob = scope.launch {
                try {
                    while (isActive && !server.isClosed) {
                        val client = try {
                            server.accept()
                        } catch (_: IOException) {
                            break
                        }

                        var previousClient: Socket? = null
                        var acceptedWhileOpen = false
                        synchronized(uibcLock) {
                            if (uibcBridgeServer === server && !server.isClosed) {
                                previousClient = activeUibcClient
                                activeUibcClient = client
                                acceptedWhileOpen = true
                            }
                        }
                        if (!acceptedWhileOpen) {
                            try { client.close() } catch (_: Exception) {}
                            break
                        }
                        try { previousClient?.close() } catch (_: Exception) {}

                        scope.launch {
                            client.use { sock ->
                                try {
                                    sock.tcpNoDelay = true
                                    val input = sock.getInputStream()
                                    val header = ByteArray(4)
                                    while (isActive && !sock.isClosed) {
                                        if (!readExactLoopback(input, header, 4)) break
                                        val totalLen = ((header[2].toInt() and 0xFF) shl 8) or (header[3].toInt() and 0xFF)
                                        if (totalLen < 4 || totalLen > 4096) {
                                            onLog("AOA UIBC bridge rejected invalid packet length: $totalLen")
                                            break
                                        }
                                        val bodyLen = totalLen - 4
                                        val packet = ByteArray(totalLen)
                                        System.arraycopy(header, 0, packet, 0, 4)
                                        if (bodyLen > 0 && !readExactLoopback(input, packet, bodyLen, dstOffset = 4)) {
                                            break
                                        }
                                        sendAoaFrame(AoaMultiplexer.CHANNEL_UIBC, packet, 0, totalLen)
                                    }
                                } catch (_: IOException) {
                                } finally {
                                    synchronized(uibcLock) {
                                        if (activeUibcClient === sock) {
                                            activeUibcClient = null
                                        }
                                    }
                                }
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }
            true
        } catch (e: IOException) {
            if (BuildConfig.DEBUG) Log.e(TAG, "Failed to start UIBC loopback bridge: ${e.message}")
            closeUibcBridge()
            false
        }
    }

    private fun readExactLoopback(input: InputStream, dst: ByteArray, count: Int, dstOffset: Int = 0): Boolean {
        var read = 0
        while (read < count) {
            val n = input.read(dst, dstOffset + read, count - read)
            if (n < 0) return false
            read += n
        }
        return true
    }

    private fun sendAoaFrame(channel: Byte, payload: ByteArray, offset: Int, length: Int) {
        var writeFailed = false
        synchronized(writeLock) {
            val out = accessoryOut ?: return
            try {
                AoaMultiplexer.writeFrame(out, channel, payload, offset, length)
            } catch (e: IOException) {
                if (BuildConfig.DEBUG) Log.w(TAG, "AOA USB write failed on ch=${channel.toInt()}: ${e.message}")
                writeFailed = true
            }
        }
        // Always release writeLock before acquiring lifecycleLock in closeAccessory() to prevent AB-BA deadlocks
        if (writeFailed) {
            closeAccessory()
        }
    }

    fun closeAccessory() {
        val wasConnected: Boolean
        synchronized(lifecycleLock) {
            wasConnected = _isConnected.value || activePfd != null
            closeAccessoryLocked()
        }
        if (wasConnected) {
            onAccessorySessionActive(false, null)
        }
    }

    private fun closeAccessoryLocked() {
        closing = true
        val pfdToClose = activePfd
        val inToClose = accessoryIn
        activePfd = null
        activeAccessory = null
        accessoryIn = null

        closeRtspBridge()
        closeUibcBridge()
        _isConnected.value = false
        _accessoryDescription.value = null
        _stats.value = RtpReceiverStats()

        synchronized(writeLock) {
            try { accessoryOut?.close() } catch (_: Exception) {}
            accessoryOut = null
        }

        if (pfdToClose != null) {
            try { pfdToClose.close() } catch (_: Exception) {}
        }
        if (inToClose != null) {
            try { inToClose.close() } catch (_: Exception) {}
        }
        readerThread?.interrupt()
        readerThread = null
    }

    private fun closeRtspBridge() {
        synchronized(rtspBridgeLock) {
            closeRtspBridgeLocked()
        }
    }

    private fun closeRtspBridgeLocked() {
        rtspPumpJob?.cancel()
        rtspPumpJob = null
        try { rtspOut?.close() } catch (_: Exception) {}
        rtspOut = null
        try { rtspSocket?.close() } catch (_: Exception) {}
        rtspSocket = null
    }

    private fun closeUibcBridge() {
        uibcAcceptJob?.cancel()
        uibcAcceptJob = null
        synchronized(uibcLock) {
            uibcBridgePort = 0
            try { activeUibcClient?.close() } catch (_: Exception) {}
            activeUibcClient = null
            try { uibcBridgeServer?.close() } catch (_: Exception) {}
            uibcBridgeServer = null
        }
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        closeAccessory()
        if (receiversRegistered.compareAndSet(true, false)) {
            try { appContext.unregisterReceiver(permissionReceiver) } catch (_: Exception) {}
            try { appContext.unregisterReceiver(usbSystemReceiver) } catch (_: Exception) {}
        }
        scope.cancel()
    }

    private fun matchesFilter(accessory: UsbAccessory): Boolean {
        return accessory.manufacturer == ACCESSORY_MANUFACTURER &&
            accessory.model == ACCESSORY_MODEL
    }

    private fun accessoryKey(accessory: UsbAccessory): String {
        return "${accessory.manufacturer}|${accessory.model}|${accessory.serial ?: ""}"
    }
}
