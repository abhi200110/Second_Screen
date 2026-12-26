package com.example.pad2display.mice

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import androidx.core.content.edit
import com.example.pad2display.BuildConfig
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

private const val TAG = "MiceDiscoveryService"
const val MICE_TCP_PORT = 7250
const val MICE_SERVICE_TYPE_DISPLAY = "_display._tcp"
const val MICE_SERVICE_TYPE_MIRACAST = "_miracast._tcp"

data class MiceDiscoveryState(
    val isAdvertising: Boolean = false,
    val serviceName: String = "OnePlus Pad 2",
    val containerId: String = "",
    val registeredDisplay: Boolean = false,
    val registeredMiracast: Boolean = false,
    val lastError: String? = null
)

/**
 * Implements [MS-MICE] mDNS / DNS-SD service registration according to:
 * - [MS-MICE] Section 3.1.3: Initialization
 * - Service instance name: <instance name>._display._tcp.local
 * - Port: 7250
 * - TXT Record: container_id=<GUID>
 */
class MiceDiscoveryService(
    private val context: Context,
    private val onLog: (String) -> Unit = {}
) {
    private val nsdManager = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private var multicastLock: WifiManager.MulticastLock? = null

    private val prefs = context.getSharedPreferences("mice_prefs", Context.MODE_PRIVATE)
    private val containerUuid: String = prefs.getString("container_id", null) ?: run {
        val newId = UUID.randomUUID().toString()
        prefs.edit { putString("container_id", newId) }
        newId
    }

    private val _discoveryState = MutableStateFlow(
        MiceDiscoveryState(containerId = containerUuid)
    )
    val discoveryState: StateFlow<MiceDiscoveryState> = _discoveryState.asStateFlow()

    private var displayRegistrationListener: NsdManager.RegistrationListener? = null
    private var miracastRegistrationListener: NsdManager.RegistrationListener? = null
    private val pendingUnregisterCount = AtomicInteger(0)
    @Volatile
    private var unregisterCompleted: CompletableDeferred<Unit>? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var restartJob: Job? = null

    /**
     * Forces a fresh mDNS/DNS-SD broadcast by tearing down any stale NsdManager
     * registration and re-advertising _display._tcp and _miracast._tcp once unregistration finishes.
     */
    fun restartAdvertising(deviceName: String = "OnePlus Pad 2") {
        synchronized(this) {
            val waitDeferred = stopAdvertisingInternal()
            restartJob = scope.launch {
                val myJob = coroutineContext[Job]
                if (waitDeferred != null) {
                    withTimeoutOrNull(600) { waitDeferred.await() }
                }
                if (isActive) {
                    startAdvertisingIfCurrent(deviceName, myJob)
                }
            }
        }
    }

    @Synchronized
    private fun startAdvertisingIfCurrent(deviceName: String, callerJob: Job?) {
        if (callerJob == null || restartJob !== callerJob || !callerJob.isActive) {
            log("Skipped mDNS restart because advertising was stopped or superseded")
            return
        }
        restartJob = null
        startAdvertising(deviceName)
    }

    @Synchronized
    fun startAdvertising(deviceName: String = "OnePlus Pad 2") {
        if (_discoveryState.value.isAdvertising || displayRegistrationListener != null || miracastRegistrationListener != null) {
            log("Already advertising MS-MICE services")
            return
        }

        // On API < 33, acquire app-level MulticastLock so NsdManager receives mDNS queries reliably.
        // On API 33+, NsdService manages the multicast lock itself; holding a duplicate lock wastes Wi-Fi battery.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            try {
                multicastLock = wifiManager.createMulticastLock("Pad2MiceMulticastLock").apply {
                    setReferenceCounted(false)
                    acquire()
                }
                log("Acquired Wi-Fi MulticastLock (API < 33)")
            } catch (e: Exception) {
                log("Warning: Failed to acquire MulticastLock: ${e.message}")
            }
        }

        _discoveryState.value = _discoveryState.value.copy(
            serviceName = deviceName,
            containerId = containerUuid,
            lastError = null
        )

        val formattedContainerId = if (containerUuid.startsWith("{") && containerUuid.endsWith("}")) {
            containerUuid
        } else {
            "{$containerUuid}"
        }

        var anyStarted = false

        // 1. Register _display._tcp per [MS-MICE] 3.1.3
        val displayServiceInfo = NsdServiceInfo().apply {
            serviceName = deviceName
            serviceType = MICE_SERVICE_TYPE_DISPLAY
            port = MICE_TCP_PORT
            setAttribute("container_id", formattedContainerId)
            setAttribute("wfd_ctrl_port", "7236")
        }

        val displayListener = createRegistrationListener(MICE_SERVICE_TYPE_DISPLAY) { registered ->
            val current = _discoveryState.value
            _discoveryState.value = current.copy(
                registeredDisplay = registered,
                isAdvertising = registered || current.registeredMiracast
            )
        }
        displayRegistrationListener = displayListener

        try {
            nsdManager.registerService(
                displayServiceInfo,
                NsdManager.PROTOCOL_DNS_SD,
                displayListener
            )
            anyStarted = true
            log("Registered mDNS service $deviceName.$MICE_SERVICE_TYPE_DISPLAY on port $MICE_TCP_PORT")
        } catch (e: Exception) {
            displayRegistrationListener = null
            log("Failed to register $MICE_SERVICE_TYPE_DISPLAY: ${e.message}")
            _discoveryState.value = _discoveryState.value.copy(lastError = e.message)
        }

        // 2. Also register _miracast._tcp for maximum Windows 10/11 compatibility
        val miracastServiceInfo = NsdServiceInfo().apply {
            serviceName = deviceName
            serviceType = MICE_SERVICE_TYPE_MIRACAST
            port = MICE_TCP_PORT
            setAttribute("container_id", formattedContainerId)
            setAttribute("wfd_ctrl_port", "7236")
        }

        val miracastListener = createRegistrationListener(MICE_SERVICE_TYPE_MIRACAST) { registered ->
            val current = _discoveryState.value
            _discoveryState.value = current.copy(
                registeredMiracast = registered,
                isAdvertising = current.registeredDisplay || registered
            )
        }
        miracastRegistrationListener = miracastListener

        try {
            nsdManager.registerService(
                miracastServiceInfo,
                NsdManager.PROTOCOL_DNS_SD,
                miracastListener
            )
            anyStarted = true
            log("Registered mDNS service $deviceName.$MICE_SERVICE_TYPE_MIRACAST on port $MICE_TCP_PORT")
        } catch (e: Exception) {
            miracastRegistrationListener = null
            log("Failed to register $MICE_SERVICE_TYPE_MIRACAST: ${e.message}")
        }

        if (!anyStarted) {
            try {
                if (multicastLock?.isHeld == true) multicastLock?.release()
            } catch (_: Exception) {}
            multicastLock = null
            _discoveryState.value = _discoveryState.value.copy(isAdvertising = false)
        }
    }

    @Synchronized
    fun stopAdvertising() {
        stopAdvertisingInternal()
    }

    @Synchronized
    private fun stopAdvertisingInternal(): CompletableDeferred<Unit>? {
        restartJob?.cancel()
        restartJob = null
        val hasActive = _discoveryState.value.isAdvertising ||
            displayRegistrationListener != null ||
            miracastRegistrationListener != null
        if (!hasActive) return null

        var count = 0
        val deferred = CompletableDeferred<Unit>()
        unregisterCompleted = deferred

        displayRegistrationListener?.let {
            try {
                count++
                nsdManager.unregisterService(it)
                log("Unregistered $MICE_SERVICE_TYPE_DISPLAY")
            } catch (e: Exception) {
                count--
                log("Error unregistering $MICE_SERVICE_TYPE_DISPLAY: ${e.message}")
            }
        }
        displayRegistrationListener = null

        miracastRegistrationListener?.let {
            try {
                count++
                nsdManager.unregisterService(it)
                log("Unregistered $MICE_SERVICE_TYPE_MIRACAST")
            } catch (e: Exception) {
                count--
                log("Error unregistering $MICE_SERVICE_TYPE_MIRACAST: ${e.message}")
            }
        }
        miracastRegistrationListener = null

        pendingUnregisterCount.set(count)
        if (count <= 0) {
            deferred.complete(Unit)
            unregisterCompleted = null
        }

        try {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        } catch (_: Exception) {}
        multicastLock = null

        _discoveryState.value = _discoveryState.value.copy(
            isAdvertising = false,
            registeredDisplay = false,
            registeredMiracast = false
        )
        log("Stopped MS-MICE mDNS advertising")
        return deferred
    }

    fun release() {
        restartJob?.cancel()
        stopAdvertising()
        scope.coroutineContext[Job]?.cancel()
    }

    private fun createRegistrationListener(
        serviceType: String,
        onStatusChanged: (Boolean) -> Unit
    ) = object : NsdManager.RegistrationListener {
        override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
            val port = if (serviceInfo.port > 0) serviceInfo.port else MICE_TCP_PORT
            log("mDNS service registered successfully: ${serviceInfo.serviceName}.$serviceType (port $port)")
            onStatusChanged(true)
        }

        override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
            log("mDNS service registration failed for $serviceType (error code: $errorCode)")
            onStatusChanged(false)
            if (serviceType == MICE_SERVICE_TYPE_DISPLAY) displayRegistrationListener = null
            if (serviceType == MICE_SERVICE_TYPE_MIRACAST) miracastRegistrationListener = null
            _discoveryState.value = _discoveryState.value.copy(lastError = "Registration error: $errorCode")
        }

        override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
            log("mDNS service unregistered: ${serviceInfo.serviceName}.$serviceType")
            onStatusChanged(false)
            val remaining = pendingUnregisterCount.decrementAndGet()
            if (remaining <= 0) {
                if (remaining < 0) pendingUnregisterCount.compareAndSet(remaining, 0)
                unregisterCompleted?.complete(Unit)
                unregisterCompleted = null
            }
        }

        override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
            log("mDNS service unregistration failed for $serviceType (error code: $errorCode)")
            onStatusChanged(false)
            val remaining = pendingUnregisterCount.decrementAndGet()
            if (remaining <= 0) {
                if (remaining < 0) pendingUnregisterCount.compareAndSet(remaining, 0)
                unregisterCompleted?.complete(Unit)
                unregisterCompleted = null
            }
        }
    }

    private fun log(msg: String) {
        if (BuildConfig.DEBUG) {
            Log.i(TAG, msg)
            println("[MS-MICE Discovery] $msg")
        }
        onLog("[MICE Discovery] $msg")
    }
}
