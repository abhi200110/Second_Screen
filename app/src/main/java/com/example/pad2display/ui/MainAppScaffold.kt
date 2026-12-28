package com.example.pad2display.ui

import android.app.Activity
import android.content.pm.ActivityInfo
import android.view.WindowManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pad2display.BuildConfig
import com.example.pad2display.R
import com.example.pad2display.media.DisplayRotationLock
import com.example.pad2display.media.DisplayScaleMode
import com.example.pad2display.media.LatencyProfile
import com.example.pad2display.media.ResolutionPreference
import com.example.pad2display.service.ConnectionState
import com.example.pad2display.service.SecondScreenService
import com.example.pad2display.ui.components.SecondScreenTopBar
import com.example.pad2display.ui.components.dimensionsLabel

/**
 * Main Application Shell matching the Lovable UI Design System with Real Telemetry.
 */
@Composable
fun MainAppScaffold(
    service: SecondScreenService?,
    modifier: Modifier = Modifier,
    isWfdBeaconActive: Boolean = false,
    isP2pDiscoveryActive: Boolean = false,
    onToggleDiscoverable: (Boolean) -> Unit = { service?.setDiscoverable(it) },
    onMakeDiscoverable: () -> Unit = { service?.restartActiveMode(force = true) }
) {
    // Current navigation tab (Lovable 5 tabs: Overview, Session, Mirror, Diagnostics, Settings)
    var currentTab by rememberSaveable { mutableStateOf(NavTab.OVERVIEW) }
    var isFullscreenPlayerOpen by rememberSaveable { mutableStateOf(false) }

    // Display scale mode & UI settings state
    var scaleMode by rememberSaveable { mutableStateOf(DisplayScaleMode.FIT) }
    var rotationLock by rememberSaveable { mutableStateOf(DisplayRotationLock.AUTO) }
    var playerBrightness by rememberSaveable { mutableStateOf<Float?>(null) }
    var keepScreenAwake by rememberSaveable { mutableStateOf(true) }
    var isDeveloperModeEnabled by rememberSaveable { mutableStateOf(BuildConfig.DEBUG) }

    // Service state flows
    val connectionState = service?.connectionState?.collectAsState()?.value ?: ConnectionState.DISCONNECTED
    val connectionMode = service?.connectionMode?.collectAsState()?.value ?: com.example.pad2display.service.MirrorConnectionMode.INFRASTRUCTURE_MICE
    val isDiscoverableSetting = service?.isDiscoverable?.collectAsState()?.value ?: true
    val resolutionPreference = service?.resolutionPreference?.collectAsState()?.value ?: ResolutionPreference.FHD_1080P
    val latencyProfile = service?.latencyProfile?.collectAsState()?.value ?: LatencyProfile.BALANCED
    val rtspState = service?.rtspState?.collectAsState()?.value ?: com.example.pad2display.rtsp.RtspEngineState()
    val rtpStats = service?.rtpStats?.collectAsState()?.value ?: com.example.pad2display.media.RtpReceiverStats()
    val videoFormat = service?.videoFormat?.collectAsState()?.value
    val miceDiscoveryState = service?.miceDiscoveryState?.collectAsState()?.value ?: com.example.pad2display.mice.MiceDiscoveryState()
    val eventLogs = service?.eventLogs?.collectAsState()?.value ?: emptyList()
    val uibcState = service?.uibcManager?.state?.collectAsState()?.value ?: com.example.pad2display.uibc.UibcState()
    val isTouchEnabled = uibcState.isTouchEnabled
    val streamFps = service?.renderFps?.collectAsState()?.value ?: 60
    val isAudioMuted = service?.isAudioMuted?.collectAsState()?.value ?: false
    val audioVolume = service?.audioVolume?.collectAsState()?.value ?: 1.0f
    val audioCodecInfo = service?.audioCodecInfo?.collectAsState()?.value ?: "Inactive"
    val audioPacketsReceived = service?.audioPacketsReceived?.collectAsState()?.value ?: 0L
    val activeVideoCodec = service?.activeVideoCodec?.collectAsState()?.value?.displayName ?: "H.264 / AVC"
    val activeDecoderName = service?.activeDecoderName?.collectAsState()?.value ?: "c2.qti.avc.decoder"
    val networkStatus = service?.networkStatus?.collectAsState()?.value
    val reconnectAttempts = service?.reconnectAttempts?.collectAsState()?.value ?: 0

    val isStreaming = connectionState == ConnectionState.STREAMING

    // Keep tablet screen awake during active streaming when enabled
    val context = LocalContext.current
    DisposableEffect(context, keepScreenAwake, isStreaming) {
        val window = (context as? Activity)?.window
        val shouldKeepOn = keepScreenAwake && isStreaming
        if (shouldKeepOn) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // Automatically transition to Fullscreen Player when stream starts
    var hasAutoTransitioned by remember { mutableStateOf(false) }
    LaunchedEffect(isStreaming) {
        if (isStreaming && !hasAutoTransitioned) {
            isFullscreenPlayerOpen = true
            hasAutoTransitioned = true
        } else if (!isStreaming) {
            hasAutoTransitioned = false
        }
    }

    // Apply rotation lock and window-scoped brightness strictly while Fullscreen Player is active.
    // Keep updates in LaunchedEffect so slider/rotation changes never trigger onDispose mid-drag.
    val isPlayerVisible = isFullscreenPlayerOpen && isStreaming
    LaunchedEffect(context, isPlayerVisible, rotationLock) {
        val activity = context as? Activity ?: return@LaunchedEffect
        val targetOrientation = if (isPlayerVisible) {
            when (rotationLock) {
                DisplayRotationLock.AUTO -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                DisplayRotationLock.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                DisplayRotationLock.REVERSE_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                DisplayRotationLock.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
        } else {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
        if (activity.requestedOrientation != targetOrientation) {
            activity.requestedOrientation = targetOrientation
        }
    }

    LaunchedEffect(context, isPlayerVisible, playerBrightness) {
        val window = (context as? Activity)?.window ?: return@LaunchedEffect
        val lp = window.attributes
        val targetBrightness = if (isPlayerVisible && playerBrightness != null) {
            playerBrightness!!.coerceIn(0.05f, 1.0f)
        } else {
            WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        if (lp.screenBrightness != targetBrightness) {
            lp.screenBrightness = targetBrightness
            window.attributes = lp
        }
    }

    DisposableEffect(context, isPlayerVisible) {
        val activity = context as? Activity
        onDispose {
            if (activity != null) {
                if (activity.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
                    activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
                val lp = activity.window.attributes
                if (lp.screenBrightness != WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE) {
                    lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    activity.window.attributes = lp
                }
            }
        }
    }

    // Fullscreen Player Mode takes over entire display when opened
    if (isFullscreenPlayerOpen && isStreaming) {
        FullscreenPlayerScreen(
            videoFormat = videoFormat,
            rtpStats = rtpStats,
            rtspState = rtspState,
            selectedResolution = resolutionPreference,
            latencyProfile = latencyProfile,
            rotationLock = rotationLock,
            brightness = playerBrightness,
            uibcManager = service?.uibcManager,
            isTouchEnabled = isTouchEnabled,
            isAudioMuted = isAudioMuted,
            onToggleAudioMute = { service?.setAudioMuted(!isAudioMuted) },
            scaleMode = scaleMode,
            streamFps = streamFps,
            is24GhzWifi = networkStatus?.is24Ghz == true,
            wifiFrequencyMhz = networkStatus?.frequencyMhz ?: 0,
            onSelectScaleMode = { scaleMode = it },
            onSelectLatencyProfile = { profile -> service?.setLatencyProfile(profile) },
            onSelectRotationLock = { lock -> rotationLock = lock },
            onBrightnessChanged = { value -> playerBrightness = value },
            onToggleTouch = { service?.setTouchEnabled(!isTouchEnabled) },
            onAttachSurface = { surface -> service?.attachSurface(surface) },
            onDetachSurface = { service?.detachSurface() },
            onResolutionChanged = { res -> service?.setResolutionPreference(res) },
            onRequestKeyframe = { service?.rtspServer?.requestIdrFrame() },
            onBack = { isFullscreenPlayerOpen = false },
            onDisconnect = {
                service?.disconnectSession()
                isFullscreenPlayerOpen = false
            }
        )
        return
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val isTabletLandscape = maxWidth >= 600.dp

        Scaffold(
            topBar = {
                SecondScreenTopBar(
                    connectionState = connectionState,
                    currentTab = currentTab,
                    onTabSelected = { currentTab = it },
                    showTabletNav = isTabletLandscape,
                    showDiagnosticsTab = isDeveloperModeEnabled
                )
            },
            bottomBar = {
                if (!isTabletLandscape) {
                    NavigationBar(
                        containerColor = LovableTheme.colors.panel,
                        contentColor = LovableTheme.colors.muted,
                        tonalElevation = 8.dp
                    ) {
                        NavTab.entries
                            .filter { isDeveloperModeEnabled || it != NavTab.DIAGNOSTICS }
                            .forEach { tab ->
                            val isSelected = currentTab == tab
                            val tabTitle = stringResource(tab.titleRes)
                            NavigationBarItem(
                                selected = isSelected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (isSelected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tabTitle,
                                        modifier = Modifier.size(20.dp)
                                    )
                                },
                                label = {
                                    Text(
                                        text = tabTitle,
                                        fontSize = 10.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = LovableTheme.colors.primary,
                                    selectedTextColor = LovableTheme.colors.primary,
                                    unselectedIconColor = LovableTheme.colors.muted,
                                    unselectedTextColor = LovableTheme.colors.muted,
                                    indicatorColor = LovableTheme.colors.primary.copy(alpha = 0.12f)
                                )
                            )
                        }
                    }
                }
            },
            containerColor = LovableTheme.colors.background,
            contentWindowInsets = ScaffoldDefaults.contentWindowInsets.union(
                WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal)
            ),
            modifier = Modifier.fillMaxSize()
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when (currentTab) {
                    NavTab.OVERVIEW -> {
                        HomeScreen(
                            connectionState = connectionState,
                            connectionMode = connectionMode,
                            isStreaming = isStreaming,
                            sourceHostName = if (rtspState.remoteAddress != "None") rtspState.remoteAddress else "Windows PC",
                            streamFps = streamFps,
                            streamResolution = videoFormat?.dimensionsLabel ?: resolutionPreference.title,
                            isDiscoverable = isDiscoverableSetting,
                            isDiscoveryActive = isDiscoverableSetting && when (connectionMode) {
                                com.example.pad2display.service.MirrorConnectionMode.INFRASTRUCTURE_MICE ->
                                    miceDiscoveryState.isAdvertising && rtspState.isRunning
                                com.example.pad2display.service.MirrorConnectionMode.DIRECT_P2P ->
                                    isP2pDiscoveryActive && rtspState.isRunning
                            },
                            isWfdBeaconActive = isWfdBeaconActive,
                            wifiBandLabel = networkStatus?.bandLabel.orEmpty(),
                            is24GhzWifi = networkStatus?.is24Ghz == true,
                            wifiFrequencyMhz = networkStatus?.frequencyMhz ?: 0,
                            onSelectMode = { mode -> service?.setConnectionMode(mode) },
                            onToggleDiscoverable = onToggleDiscoverable,
                            onNavigateTab = { currentTab = it },
                            onOpenFullscreen = { isFullscreenPlayerOpen = true },
                            onDisconnect = { service?.disconnectSession() },
                            onRestartDiscovery = onMakeDiscoverable
                        )
                    }
                    NavTab.SESSION -> {
                        SessionScreen(
                            connectionState = connectionState,
                            connectionMode = connectionMode,
                            rtspState = rtspState,
                            rtpStats = rtpStats,
                            videoFormat = videoFormat,
                            resolutionPreference = resolutionPreference,
                            scaleMode = scaleMode,
                            isTouchEnabled = isTouchEnabled,
                            isAudioMuted = isAudioMuted,
                            audioCodecInfo = audioCodecInfo,
                            onToggleAudioMute = { service?.setAudioMuted(it) },
                            streamFps = streamFps,
                            keepScreenAwake = keepScreenAwake,
                            onToggleKeepScreenAwake = { keepScreenAwake = it },
                            onSelectScaleMode = { scaleMode = it },
                            onToggleTouch = { service?.setTouchEnabled(!isTouchEnabled) },
                            onOpenFullscreen = { isFullscreenPlayerOpen = true },
                            onDisconnect = { service?.disconnectSession() },
                            onNavigateTab = { currentTab = it }
                        )
                    }
                    NavTab.MIRROR -> {
                        MirrorScreen(
                            connectionState = connectionState,
                            videoFormat = videoFormat,
                            scaleMode = scaleMode,
                            streamFps = streamFps,
                            onAttachSurface = { surface -> service?.attachSurface(surface) },
                            onDetachSurface = { service?.detachSurface() },
                            onSelectScaleMode = { scaleMode = it },
                            onOpenFullscreen = { isFullscreenPlayerOpen = true },
                            onDisconnect = { service?.disconnectSession() },
                            onNavigateTab = { currentTab = it }
                        )
                    }
                    NavTab.DIAGNOSTICS -> {
                        DeveloperScreen(
                            connectionState = connectionState,
                            connectionMode = connectionMode,
                            rtspState = rtspState,
                            rtpStats = rtpStats,
                            videoFormat = videoFormat,
                            miceDiscoveryState = miceDiscoveryState,
                            uibcState = uibcState,
                            audioCodecInfo = audioCodecInfo,
                            audioPacketsReceived = audioPacketsReceived,
                            isAudioMuted = isAudioMuted,
                            audioVolume = audioVolume,
                            activeDecoderName = activeDecoderName,
                            activeVideoCodec = activeVideoCodec,
                            networkIp = networkStatus?.ipAddress,
                            networkLinkSpeed = networkStatus?.linkDownstreamKbps ?: 0,
                            networkFrequencyMhz = networkStatus?.frequencyMhz ?: 0,
                            networkBandLabel = networkStatus?.bandLabel.orEmpty(),
                            networkLinkSpeedMbps = networkStatus?.linkSpeedMbps ?: 0,
                            reconnectAttempts = reconnectAttempts,
                            streamFps = streamFps,
                            isWfdBeaconActive = isWfdBeaconActive,
                            eventLogs = eventLogs,
                            onClearLogs = { service?.clearLogs() },
                            onRequestKeyframe = { service?.rtspServer?.requestIdrFrame() }
                        )
                    }
                    NavTab.SETTINGS -> {
                        SettingsScreen(
                            resolutionPreference = resolutionPreference,
                            latencyProfile = latencyProfile,
                            scaleMode = scaleMode,
                            keepScreenAwake = keepScreenAwake,
                            smartDoubleClick = uibcState.isSmartDoubleClickEnabled,
                            doubleTapStabilizer = uibcState.isDoubleTapStabilizerEnabled,
                            longPressRightClick = uibcState.isLongPressRightClickEnabled,
                            isAudioMuted = isAudioMuted,
                            isDeveloperModeEnabled = isDeveloperModeEnabled,
                            onSelectResolution = { res -> service?.setResolutionPreference(res) },
                            onSelectLatencyProfile = { profile -> service?.setLatencyProfile(profile) },
                            onSelectScaleMode = { scaleMode = it },
                            onToggleKeepScreenAwake = { keepScreenAwake = it },
                            onToggleSmartDoubleClick = { service?.setSmartDoubleClick(it) },
                            onToggleDoubleTapStabilizer = { service?.setDoubleTapStabilizer(it) },
                            onToggleLongPressRightClick = { service?.setLongPressRightClick(it) },
                            onToggleAudioMuted = { service?.setAudioMuted(it) },
                            onToggleDeveloperMode = { enabled ->
                                isDeveloperModeEnabled = enabled
                                if (!enabled && currentTab == NavTab.DIAGNOSTICS) {
                                    currentTab = NavTab.SETTINGS
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}
