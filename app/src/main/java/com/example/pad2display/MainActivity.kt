package com.example.pad2display

import android.Manifest
import android.content.pm.PackageManager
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
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.example.pad2display.diagnostic.P2pDiagnosticsController
import com.example.pad2display.service.SecondScreenService
import com.example.pad2display.ui.MainAppScaffold
import com.example.pad2display.ui.SecondScreenTheme
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    private val logTag = "Pad2Display/MainActivity"
    private lateinit var p2pController: P2pDiagnosticsController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        p2pController = P2pDiagnosticsController(this)
        if (BuildConfig.DEBUG) {
            Log.i(logTag, "SecondScreen modern UI activity started.")
        }

        // Start Foreground Service so mirroring session survives activity recreation and backgrounding
        SecondScreenService.start(this)

        setContent {
            SecondScreenTheme {
                val context = LocalContext.current
                val service by SecondScreenService.instance.collectAsState()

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

                // Continuous P2P discovery in background so Windows Win+K finds the tablet
                LaunchedEffect(Unit) {
                    p2pController.configureWfdSink(true) { success, msg ->
                        service?.addLog("WFD Sink: $msg")
                    }
                    p2pController.startDiscovery { success, msg ->
                        service?.addLog("P2P Discovery: $msg")
                    }
                    while (true) {
                        delay(40000)
                        p2pController.startDiscovery { success, msg ->
                            if (!success && !msg.contains("BUSY", ignoreCase = true)) {
                                service?.addLog("P2P Discovery Refresh: $msg")
                            }
                        }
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
                MainAppScaffold(service = service)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        p2pController.registerReceiver()
        p2pController.refreshDiagnostics()
    }

    override fun onDestroy() {
        super.onDestroy()
        p2pController.unregisterReceiver()
    }
}
