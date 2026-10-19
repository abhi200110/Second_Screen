package com.example.pad2display.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pad2display.media.DisplayScaleMode
import com.example.pad2display.media.ResolutionPreference
import com.example.pad2display.service.ConnectionState
import com.example.pad2display.service.SecondScreenService
import com.example.pad2display.uibc.UibcState
import com.example.pad2display.ui.components.SecondScreenTopBar

@Composable
fun MainAppScaffold(
    service: SecondScreenService?,
    modifier: Modifier = Modifier
) {
    // Current navigation tab
    var currentTab by remember { mutableStateOf(NavTab.HOME) }
    var isDeveloperScreenOpen by remember { mutableStateOf(false) }
    var isDeveloperModeEnabled by remember { mutableStateOf(true) }
    var isFullscreenPlayerOpen by remember { mutableStateOf(false) }

    // Display scale mode state (persisted across screens)
    var scaleMode by remember { mutableStateOf(DisplayScaleMode.FIT) }
    var isTouchEnabled by remember { mutableStateOf(true) }

    // Service state flows
    val connectionState = service?.connectionState?.collectAsState()?.value ?: ConnectionState.DISCONNECTED
    val connectionMode = service?.connectionMode?.collectAsState()?.value ?: com.example.pad2display.service.MirrorConnectionMode.INFRASTRUCTURE_MICE
    val resolutionPreference = service?.resolutionPreference?.collectAsState()?.value ?: ResolutionPreference.FHD_1080P
    val rtspState = service?.rtspState?.collectAsState()?.value ?: com.example.pad2display.rtsp.RtspEngineState()
    val rtpStats = service?.rtpStats?.collectAsState()?.value ?: com.example.pad2display.media.RtpReceiverStats()
    val videoFormat = service?.videoFormat?.collectAsState()?.value
    val miceDiscoveryState = service?.miceDiscoveryState?.collectAsState()?.value ?: com.example.pad2display.mice.MiceDiscoveryState()
    val miceServerState = service?.miceServerState?.collectAsState()?.value ?: com.example.pad2display.mice.MiceServerState()
    val eventLogs = service?.eventLogs?.collectAsState()?.value ?: emptyList()
    val uibcState = service?.uibcManager?.state?.collectAsState()?.value ?: com.example.pad2display.uibc.UibcState()
    val streamFps = service?.renderFps?.collectAsState()?.value ?: 60

    val isStreaming = connectionState == ConnectionState.STREAMING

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

    // Fullscreen Player Mode takes over entire display when opened
    if (isFullscreenPlayerOpen && isStreaming) {
        FullscreenPlayerScreen(
            videoFormat = videoFormat,
            rtpStats = rtpStats,
            rtspState = rtspState,
            selectedResolution = resolutionPreference,
            uibcManager = service?.uibcManager,
            isTouchEnabled = isTouchEnabled,
            scaleMode = scaleMode,
            streamFps = streamFps,
            onSelectScaleMode = { scaleMode = it },
            onToggleTouch = { isTouchEnabled = !isTouchEnabled },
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

    // Developer Diagnostics Screen Overlay
    if (isDeveloperScreenOpen) {
        DeveloperScreen(
            connectionState = connectionState,
            connectionMode = connectionMode,
            rtspState = rtspState,
            rtpStats = rtpStats,
            videoFormat = videoFormat,
            miceDiscoveryState = miceDiscoveryState,
            miceServerState = miceServerState,
            eventLogs = eventLogs,
            onClose = { isDeveloperScreenOpen = false },
            onClearLogs = { service?.clearLogs() },
            onRequestKeyframe = { service?.rtspServer?.requestIdrFrame() }
        )
        return
    }

    // Primary 5-Tab Scaffold
    Scaffold(
        topBar = {
            SecondScreenTopBar(
                connectionState = connectionState,
                onOpenDeveloperMode = { isDeveloperScreenOpen = true },
                onOpenSettings = { currentTab = NavTab.SETTINGS }
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = VisilySurface,
                contentColor = VisilyTextSecondary,
                tonalElevation = 8.dp
            ) {
                NavTab.entries.forEach { tab ->
                    val isSelected = currentTab == tab
                    NavigationBarItem(
                        selected = isSelected,
                        onClick = { currentTab = tab },
                        icon = {
                            Icon(
                                imageVector = if (isSelected) tab.selectedIcon else tab.unselectedIcon,
                                contentDescription = tab.title,
                                modifier = Modifier.size(22.dp)
                            )
                        },
                        label = {
                            Text(
                                text = tab.title,
                                fontSize = 11.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = VisilyPrimaryLight,
                            selectedTextColor = VisilyPrimaryLight,
                            unselectedIconColor = VisilyTextSecondary,
                            unselectedTextColor = VisilyTextSecondary,
                            indicatorColor = VisilyPrimary.copy(alpha = 0.15f)
                        )
                    )
                }
            }
        },
        containerColor = VisilyBg,
        modifier = modifier.fillMaxSize()
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (currentTab) {
                NavTab.HOME -> {
                    HomeScreen(
                        connectionState = connectionState,
                        connectionMode = connectionMode,
                        isStreaming = isStreaming,
                        sourceHostName = if (rtspState.remoteAddress != "None") rtspState.remoteAddress else "Windows PC",
                        streamFps = streamFps,
                        streamResolution = videoFormat?.let { "${it.width}×${it.height}" } ?: resolutionPreference.title,
                        onSelectMode = { mode -> service?.setConnectionMode(mode) },
                        onOpenFullscreen = { isFullscreenPlayerOpen = true },
                        onDisconnect = { service?.disconnectSession() },
                        onRestartDiscovery = { service?.restartActiveMode() }
                    )
                }
                NavTab.DISPLAY -> {
                    DisplayScreen(
                        videoFormat = videoFormat,
                        resolutionPreference = resolutionPreference,
                        scaleMode = scaleMode,
                        onSelectScaleMode = { scaleMode = it },
                        onSelectResolution = { res -> service?.setResolutionPreference(res) },
                        onRequestKeyframe = { service?.rtspServer?.requestIdrFrame() }
                    )
                }
                NavTab.AUDIO -> {
                    AudioScreen(
                        rtspState = rtspState
                    )
                }
                NavTab.INPUT -> {
                    InputScreen(
                        uibcState = uibcState,
                        isTouchEnabled = isTouchEnabled,
                        onToggleTouch = { isTouchEnabled = !isTouchEnabled },
                        onToggleSmartDoubleClick = {
                            service?.setSmartDoubleClick(!uibcState.isSmartDoubleClickEnabled)
                        },
                        onToggleDoubleTapStabilizer = {
                            service?.setDoubleTapStabilizer(!uibcState.isDoubleTapStabilizerEnabled)
                        },
                        onToggleLongPressRightClick = {
                            service?.setLongPressRightClick(!uibcState.isLongPressRightClickEnabled)
                        }
                    )
                }
                NavTab.SETTINGS -> {
                    SettingsScreen(
                        connectionMode = connectionMode,
                        isDeveloperModeEnabled = isDeveloperModeEnabled,
                        onToggleDeveloperMode = { isDeveloperModeEnabled = it },
                        onOpenDeveloperScreen = { isDeveloperScreenOpen = true },
                        onClearLogs = { service?.clearLogs() }
                    )
                }
            }
        }
    }
}
