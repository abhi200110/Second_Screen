package com.example.pad2display

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.example.pad2display.diagnostic.P2pDiagnosticsController
import com.example.pad2display.service.ConnectionState
import com.example.pad2display.service.MirrorConnectionMode
import com.example.pad2display.service.SecondScreenService
import com.example.pad2display.ui.MainAppScaffold
import com.example.pad2display.ui.SecondScreenTheme
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    private val logTag = "Pad2Display/MainActivity"
    private lateinit var p2pController: P2pDiagnosticsController
    private var isActivityStarted by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        p2pController = P2pDiagnosticsController(this)
        if (BuildConfig.DEBUG) {
            Log.i(logTag, "SecondScreen modern UI activity started.")
        }

        // Start Foreground Service so mirroring session survives activity recreation and backgrounding
        val launchedAccessory = intent?.let {
            IntentCompat.getParcelableExtra(it, UsbManager.EXTRA_ACCESSORY, UsbAccessory::class.java)
        }
        if (launchedAccessory != null) {
            SecondScreenService.startWithAccessory(this, launchedAccessory)
        } else {
            SecondScreenService.start(this)
        }

        setContent {
            SecondScreenTheme {
                val context = LocalContext.current
                val service by SecondScreenService.instance.collectAsState()
                val p2pData by p2pController.p2pStateFlow.collectAsState()
                val activeMode = service?.connectionMode?.collectAsState()?.value
                    ?: MirrorConnectionMode.INFRASTRUCTURE_MICE
                val connectionState = service?.connectionState?.collectAsState()?.value
                    ?: ConnectionState.DISCONNECTED
                val isDiscoverableEnabled = service?.isDiscoverable?.collectAsState()?.value ?: true

                // Bridge Wi-Fi Direct P2P lifecycle to Foreground Service
                DisposableEffect(p2pController, service) {
                    p2pController.onP2pConnected = { isGroupOwner, goAddress ->
                        service?.onP2pConnected(isGroupOwner, goAddress)
                    }
                    p2pController.onP2pDisconnected = {
                        service?.onP2pDisconnected()
                    }
                    onDispose {
                        p2pController.onP2pConnected = null
                        p2pController.onP2pDisconnected = null
                    }
                }

                // Keep passive P2P Listen mode + WFD verification active whenever Direct P2P + Discoverable + DISCOVERING,
                // without churning on screen sleep/wake transitions; stop immediately during CONNECTING / NEGOTIATING / STREAMING.
                LaunchedEffect(activeMode, isDiscoverableEnabled, connectionState, service) {
                    if (isDiscoverableEnabled &&
                        activeMode == MirrorConnectionMode.DIRECT_P2P &&
                        connectionState == ConnectionState.DISCOVERING
                    ) {
                        p2pController.configureWfdSink(true) { _, msg ->
                            service?.addLog("WFD Sink: $msg")
                        }
                        p2pController.startListening { _, msg ->
                            service?.addLog("P2P Listen: $msg")
                        }
                        p2pController.refreshDiagnostics()
                    } else {
                        p2pController.stopListening { _, _ -> }
                        if (!isDiscoverableEnabled || activeMode != MirrorConnectionMode.DIRECT_P2P) {
                            p2pController.configureWfdSink(false) { _, _ -> }
                        }
                    }
                }

                // Run active 40s discoverPeers() scans only while Activity is started to minimize idle radio drain.
                LaunchedEffect(activeMode, isDiscoverableEnabled, connectionState, isActivityStarted, service) {
                    if (isDiscoverableEnabled &&
                        activeMode == MirrorConnectionMode.DIRECT_P2P &&
                        connectionState == ConnectionState.DISCOVERING &&
                        isActivityStarted
                    ) {
                        p2pController.startDiscovery { _, msg ->
                            service?.addLog("P2P Discovery: $msg")
                        }
                        p2pController.refreshDiagnostics()
                        while (true) {
                            delay(40000)
                            p2pController.startDiscovery { success, msg ->
                                if (!success && !msg.contains("BUSY", ignoreCase = true)) {
                                    service?.addLog("P2P Discovery Refresh: $msg")
                                }
                            }
                            p2pController.refreshDiagnostics()
                        }
                    } else {
                        p2pController.stopDiscovery { _, _ -> }
                    }
                }

                // Runtime Permissions Request
                val requiredPermissions = remember {
                    buildList {
                        add(Manifest.permission.ACCESS_WIFI_STATE)
                        add(Manifest.permission.CHANGE_WIFI_STATE)
                        add(Manifest.permission.ACCESS_NETWORK_STATE)
                        add(Manifest.permission.INTERNET)
                        add(Manifest.permission.CHANGE_WIFI_MULTICAST_STATE)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            add(Manifest.permission.NEARBY_WIFI_DEVICES)
                            add(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            add(Manifest.permission.ACCESS_FINE_LOCATION)
                            add(Manifest.permission.ACCESS_COARSE_LOCATION)
                        }
                    }
                }

                val permissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestMultiplePermissions()
                ) { result ->
                    val grantedCount = result.values.count { it }
                    service?.addLog("Permission request completed: $grantedCount/${result.size} granted")
                    p2pController.refreshDiagnostics()
                }

                LaunchedEffect(Unit) {
                    val missing = requiredPermissions.filter {
                        ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
                    }
                    if (missing.isNotEmpty()) {
                        service?.addLog("Requesting ${missing.size} missing runtime permissions...")
                        permissionLauncher.launch(missing.toTypedArray())
                    }
                }

                // Render Modern 5-Tab Visily App Scaffold
                MainAppScaffold(
                    service = service,
                    isWfdBeaconActive = p2pData.isWfdBeaconActive,
                    isP2pDiscoveryActive = p2pData.isDiscoveryActive || p2pData.isListenActive,
                    onToggleDiscoverable = { enabled ->
                        service?.setDiscoverable(enabled)
                        if (enabled) {
                            if (activeMode == MirrorConnectionMode.DIRECT_P2P) {
                                p2pController.configureWfdSink(true) { _, msg ->
                                    service?.addLog("WFD Sink: $msg")
                                }
                                p2pController.forceRestartDiscovery { _, msg ->
                                    service?.addLog("Discoverable ON (P2P): $msg")
                                }
                            }
                        } else {
                            p2pController.stopDiscovery { _, _ -> }
                            p2pController.stopListening { _, _ -> }
                            p2pController.removeP2pGroup { _, _ -> }
                            p2pController.configureWfdSink(false) { _, _ -> }
                        }
                        p2pController.refreshDiagnostics()
                    },
                    onMakeDiscoverable = {
                        service?.setDiscoverable(true)
                        if (activeMode == MirrorConnectionMode.DIRECT_P2P) {
                            p2pController.configureWfdSink(true) { _, msg ->
                                service?.addLog("WFD Sink: $msg")
                            }
                            p2pController.startListening { _, msg ->
                                service?.addLog("P2P Listen: $msg")
                            }
                            p2pController.forceRestartDiscovery { _, msg ->
                                service?.addLog("Make Discoverable (P2P): $msg")
                            }
                        }
                        p2pController.refreshDiagnostics()
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val accessory = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_ACCESSORY, UsbAccessory::class.java)
        if (accessory != null) {
            SecondScreenService.startWithAccessory(this, accessory)
        }
    }

    override fun onStart() {
        super.onStart()
        isActivityStarted = true
    }

    override fun onStop() {
        isActivityStarted = false
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        p2pController.registerReceiver()
        p2pController.refreshDiagnostics()
        SecondScreenService.instance.value?.refreshUsbTetherIp()
        SecondScreenService.instance.value?.aoaTransport?.scanConnectedAccessory()
    }

    override fun onDestroy() {
        super.onDestroy()
        p2pController.stopDiscovery { _, _ -> }
        p2pController.stopListening { _, _ -> }
        p2pController.unregisterReceiver()
    }
}
