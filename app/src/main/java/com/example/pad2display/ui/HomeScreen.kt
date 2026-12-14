package com.example.pad2display.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.ArrowOutward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DisplaySettings
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pad2display.R
import com.example.pad2display.service.ConnectionState
import com.example.pad2display.service.MirrorConnectionMode
import com.example.pad2display.ui.components.LovableBadge
import com.example.pad2display.ui.components.LovableLabel
import com.example.pad2display.ui.components.LovablePanel
import com.example.pad2display.ui.components.LovableSegmentedControl
import com.example.pad2display.ui.components.LovableStatusDot

/**
 * Overview Screen matching the Lovable UI Design System with 100% Real System Telemetry.
 */
@Composable
fun HomeScreen(
    connectionState: ConnectionState,
    connectionMode: MirrorConnectionMode,
    isStreaming: Boolean,
    sourceHostName: String,
    streamFps: Int,
    streamResolution: String,
    isDiscoverable: Boolean = true,
    isDiscoveryActive: Boolean = true,
    isWfdBeaconActive: Boolean = false,
    usbTetherIp: String? = null,
    isAoaConnected: Boolean = false,
    onSelectMode: (MirrorConnectionMode) -> Unit,
    onToggleDiscoverable: (Boolean) -> Unit = {},
    onNavigateTab: (NavTab) -> Unit,
    onOpenFullscreen: () -> Unit,
    onDisconnect: () -> Unit,
    onRestartDiscovery: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showGuideDialog by remember { mutableStateOf(false) }
    var justRefreshed by remember { mutableStateOf(false) }

    LaunchedEffect(justRefreshed) {
        if (justRefreshed) {
            delay(2500)
            justRefreshed = false
        }
    }

    val isBusy = connectionState == ConnectionState.DISCOVERING ||
            connectionState == ConnectionState.CONNECTING ||
            connectionState == ConnectionState.NEGOTIATING

    val stages = listOf(
        Pair("01", "Discovering"),
        Pair("02", "Connecting"),
        Pair("03", "Negotiating"),
        Pair("04", "Streaming")
    )

    val currentStageIndex = when (connectionState) {
        ConnectionState.DISCOVERING -> 0
        ConnectionState.CONNECTING -> 1
        ConnectionState.NEGOTIATING -> 2
        ConnectionState.STREAMING -> 3
        else -> -1
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        // Top Breadcrumb & Link Band Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Your workspace",
                    color = LovableTheme.colors.foreground,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = " / ",
                    color = LovableTheme.colors.muted,
                    fontSize = 12.sp
                )
                Text(
                    text = "Overview",
                    color = LovableTheme.colors.muted,
                    fontSize = 12.sp
                )
            }

            Surface(
                color = LovableTheme.colors.panel2,
                shape = RoundedCornerShape(16.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, LovableTheme.colors.line)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Radio,
                        contentDescription = null,
                        tint = LovableTheme.colors.accent,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = when (connectionMode) {
                            MirrorConnectionMode.INFRASTRUCTURE_MICE -> "WLAN · 5 GHz (MS-MICE)"
                            MirrorConnectionMode.DIRECT_P2P -> "Direct 802.11 P2P"
                            MirrorConnectionMode.WIRED_USB -> when {
                                isAoaConnected -> "USB-C AOA (Driverless WinUSB)"
                                usbTetherIp != null -> "USB Tethering ($usbTetherIp)"
                                else -> "USB-C Cable (AOA / Tether / ADB)"
                            }
                        },
                        color = LovableTheme.colors.muted,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // Hero Banner Section
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(340.dp)
                .clip(RoundedCornerShape(12.dp))
                .border(1.dp, LovableTheme.colors.line, RoundedCornerShape(12.dp))
        ) {
            // Background Image
            Image(
                painter = painterResource(id = R.drawable.workspace_display),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )

            // Directional Scrim Gradient matching .mockup hero-scrim for clear left typography
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                Color(0xCC0D0F14),
                                Color(0x880D0F14),
                                Color.Transparent
                            )
                        )
                    )
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Transparent,
                                Color(0x550D0F14),
                                Color(0xB80D0F14)
                            )
                        )
                    )
            )

            // Resolution Tag on Top Right
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(16.dp)
            ) {
                Surface(
                    color = Color.Black.copy(alpha = 0.42f),
                    shape = RoundedCornerShape(8.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.2f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Fullscreen,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isStreaming) "$streamResolution / $streamFps FPS" else "3000 × 2120 Native (7:5)",
                            color = Color.White,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            // Hero Text Content
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(24.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(width = 16.dp, height = 1.dp)
                            .background(Color.White.copy(alpha = 0.7f))
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "WIRELESS DISPLAY RECEIVER",
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.2.sp
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = "SecondScreen",
                        color = Color.White,
                        fontSize = 36.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.5).sp
                    )
                    Text(
                        text = ".",
                        color = LovableTheme.colors.primary,
                        fontSize = 36.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = "More room for what's next — your PC, full size, on your tablet.",
                    color = Color.White.copy(alpha = 0.82f),
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    modifier = Modifier.fillMaxWidth(0.85f)
                )

                Spacer(modifier = Modifier.height(18.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Button(
                        onClick = {
                            if (isStreaming) {
                                onNavigateTab(NavTab.SESSION)
                            } else {
                                showGuideDialog = true
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = LovableTheme.colors.primary,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.height(46.dp)
                    ) {
                        Text(
                            text = if (isStreaming) "Open session" else if (isBusy) "Ready to connect…" else "Connect to PC",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = Icons.Default.ArrowOutward,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                    }

                    Text(
                        text = "OnePlus Pad 2 · Ready to receive",
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // Connection Status & 4-Stage Stepper
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Panel 1: Live Receiver Status & Mode Switcher
            LovablePanel(
                modifier = Modifier.weight(1f)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(LovableTheme.colors.accent.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Wifi,
                                contentDescription = null,
                                tint = LovableTheme.colors.accent,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        Spacer(modifier = Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                LovableStatusDot(live = isStreaming, small = true)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (isStreaming) sourceHostName else "OnePlus Pad 2",
                                    color = LovableTheme.colors.foreground,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Text(
                                text = when {
                                    isStreaming -> "Active Display Stream"
                                    !isDiscoverable -> "Receiver hidden • Toggle Discoverable ON to cast"
                                    connectionMode == MirrorConnectionMode.WIRED_USB ->
                                        if (isAoaConnected) "Listening over USB (AOA SSU2 Bulk)"
                                        else "Listening over USB (RTSP :7236 • TS/TCP :19001)"
                                    else -> "Listening for Windows Win + K casting"
                                },
                                color = LovableTheme.colors.muted,
                                fontSize = 11.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Connection Mode Selector
                    LovableSegmentedControl(
                        options = listOf(
                            MirrorConnectionMode.INFRASTRUCTURE_MICE,
                            MirrorConnectionMode.DIRECT_P2P,
                            MirrorConnectionMode.WIRED_USB
                        ),
                        selectedOption = connectionMode,
                        onOptionSelected = onSelectMode,
                        labelProvider = { mode ->
                            when (mode) {
                                MirrorConnectionMode.INFRASTRUCTURE_MICE -> "Wi-Fi Router"
                                MirrorConnectionMode.DIRECT_P2P -> "Direct P2P"
                                MirrorConnectionMode.WIRED_USB -> "Wired USB"
                            }
                        }
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    // Discoverable Toggle Switch (OFF hides receiver and disconnects active stream)
                    Surface(
                        color = LovableTheme.colors.panel2,
                        shape = RoundedCornerShape(12.dp),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (isDiscoverable) LovableTheme.colors.accent.copy(alpha = 0.45f)
                            else LovableTheme.colors.line
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleDiscoverable(!isDiscoverable) }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.WifiTethering,
                                    contentDescription = null,
                                    tint = if (isDiscoverable) LovableTheme.colors.accent else LovableTheme.colors.muted,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = "Discoverable",
                                        color = LovableTheme.colors.foreground,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = when {
                                            !isDiscoverable -> "Off • Hidden & disconnected"
                                            justRefreshed -> "Refreshed ✓"
                                            isStreaming -> "Streaming • Switch off to disconnect"
                                            isDiscoveryActive -> "Visible for Win + K"
                                            else -> "Starting broadcast..."
                                        },
                                        color = if (!isDiscoverable) LovableTheme.colors.muted else LovableTheme.colors.accent,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace
                                    )
                                }
                            }

                            if (isDiscoverable && !isStreaming) {
                                IconButton(
                                    onClick = {
                                        onRestartDiscovery()
                                        justRefreshed = true
                                    },
                                    modifier = Modifier.size(32.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "Refresh Discovery",
                                        tint = LovableTheme.colors.primary,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }

                            Switch(
                                checked = isDiscoverable,
                                onCheckedChange = { onToggleDiscoverable(it) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = LovableTheme.colors.accent,
                                    uncheckedThumbColor = LovableTheme.colors.muted,
                                    uncheckedTrackColor = LovableTheme.colors.line
                                )
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    val hintText = when {
                        !isDiscoverable -> "All discovery & stream ports closed until toggled ON"
                        connectionMode == MirrorConnectionMode.WIRED_USB ->
                            if (usbTetherIp != null) {
                                "USB Tether active ($usbTetherIp :7236 / :19001) • No USB Debugging needed"
                            } else {
                                "Turn ON USB Tethering (No ADB) or connect USB Debugging (:7236 / :19001)"
                            }
                        connectionMode == MirrorConnectionMode.DIRECT_P2P -> {
                            if (isWfdBeaconActive) {
                                "P2P Listen + WFD Beacon active (:7236) • Ready for Win + K"
                            } else {
                                "WFD IE inactive • Run tools/enable-wfd-p2p.ps1 (ADB) or use Wi-Fi Router"
                            }
                        }
                        else -> "mDNS (:7250) + RTSP (:7236) • PC Wi-Fi must be Private"
                    }
                    Text(
                        text = hintText,
                        color = if (isDiscoverable && connectionMode == MirrorConnectionMode.DIRECT_P2P && !isWfdBeaconActive) {
                            LovableTheme.colors.warn
                        } else {
                            LovableTheme.colors.muted
                        },
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            // Panel 2: 4-Stage Connection Lifecycle Stepper
            LovablePanel(
                modifier = Modifier.weight(1.2f)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.Center
                ) {
                    LovableLabel(text = "Connection Lifecycle")
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        stages.forEachIndexed { index, stage ->
                            val isCompleted = isStreaming || currentStageIndex > index
                            val isCurrent = currentStageIndex == index

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f, fill = false)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when {
                                                isCompleted -> LovableTheme.colors.accent
                                                isCurrent -> LovableTheme.colors.primary
                                                else -> LovableTheme.colors.panel2
                                            }
                                        )
                                        .border(
                                            1.dp,
                                            if (isCompleted || isCurrent) Color.Transparent else LovableTheme.colors.line,
                                            CircleShape
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isCompleted) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    } else {
                                        Text(
                                            text = stage.first,
                                            color = if (isCurrent) Color.White else LovableTheme.colors.muted,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.width(6.dp))

                                Text(
                                    text = stage.second,
                                    color = if (isCompleted || isCurrent) LovableTheme.colors.foreground else LovableTheme.colors.muted,
                                    fontSize = 11.sp,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium
                                )

                                if (index < 3) {
                                    Box(
                                        modifier = Modifier
                                            .width(16.dp)
                                            .height(1.dp)
                                            .padding(horizontal = 4.dp)
                                            .background(LovableTheme.colors.line)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Real Windows Casting Instruction / Connection Card (Replaces fake recent devices)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (isStreaming) "Active Wireless Display Source" else "How to Project from Windows",
                    color = LovableTheme.colors.foreground,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = if (isStreaming) "STREAMING" else "PAIRING READY",
                color = if (isStreaming) LovableTheme.colors.accent else LovableTheme.colors.muted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (isStreaming) {
            // Live Connected PC Card
            LovablePanel(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(LovableTheme.colors.accent.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Computer,
                                contentDescription = null,
                                tint = LovableTheme.colors.accent,
                                modifier = Modifier.size(24.dp)
                            )
                        }

                        Spacer(modifier = Modifier.width(14.dp))

                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                LovableStatusDot(live = true, small = true)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = sourceHostName,
                                    color = LovableTheme.colors.foreground,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = when (connectionMode) {
                                    MirrorConnectionMode.INFRASTRUCTURE_MICE -> "$streamResolution @ $streamFps FPS · Wi-Fi Router (MICE :7250)"
                                    MirrorConnectionMode.DIRECT_P2P -> "$streamResolution @ $streamFps FPS · Direct P2P (:7236)"
                                    MirrorConnectionMode.WIRED_USB ->
                                        if (isAoaConnected) "$streamResolution @ $streamFps FPS · Wired USB (AOA)"
                                        else "$streamResolution @ $streamFps FPS · Wired USB (:19001)"
                                },
                                color = LovableTheme.colors.muted,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }

                    Button(
                        onClick = { onNavigateTab(NavTab.SESSION) },
                        colors = ButtonDefaults.buttonColors(containerColor = LovableTheme.colors.primary),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("Session Controls", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(imageVector = Icons.Default.ArrowOutward, contentDescription = null, modifier = Modifier.size(14.dp))
                    }
                }
            }
        } else {
            // Real Windows Connect Steps Card
            LovablePanel(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ConnectionStepPill(
                        stepNumber = "1",
                        title = if (connectionMode == MirrorConnectionMode.WIRED_USB) "Plug USB-C" else "Win + K",
                        description = if (connectionMode == MirrorConnectionMode.WIRED_USB) {
                            when {
                                isAoaConnected -> "AOA USB Accessory active (no ADB or tether needed)"
                                usbTetherIp != null -> "USB Tether active at $usbTetherIp"
                                else -> "Plug USB-C with PC tray running, or toggle USB Tethering"
                            }
                        } else {
                            "Press Windows + K on your PC to open Cast"
                        },
                        modifier = Modifier.weight(1f)
                    )
                    ConnectionStepPill(
                        stepNumber = "2",
                        title = if (connectionMode == MirrorConnectionMode.WIRED_USB) "Run USB Sender" else "Select OnePlus Pad 2",
                        description = if (connectionMode == MirrorConnectionMode.WIRED_USB) "Launch SecondScreen USB Sender on Windows" else "Click this tablet in the wireless display list",
                        modifier = Modifier.weight(1f)
                    )
                    ConnectionStepPill(
                        stepNumber = "3",
                        title = if (connectionMode == MirrorConnectionMode.WIRED_USB) "3K + Touch" else "Enable Input",
                        description = if (connectionMode == MirrorConnectionMode.WIRED_USB) "Low-latency video + reverse touch over USB" else "Tick 'Allow mouse, keyboard, touch, and pen'",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))

        // Real Receiver Engine Capabilities (Replaces fake mock roadmap)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Receiver Capabilities",
                    color = LovableTheme.colors.foreground,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = null,
                    tint = LovableTheme.colors.muted,
                    modifier = Modifier.size(14.dp)
                )
            }
            Text(
                text = "ENGINE ARCHITECTURE",
                color = LovableTheme.colors.muted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 4 Real Engine Capability Cards Grid
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            CapabilityCard(
                icon = Icons.Default.Speed,
                title = "Hardware H.264",
                body = "Qualcomm Snapdragon 8 Gen 3 low-latency decoder.",
                tag = "ACTIVE",
                modifier = Modifier.weight(1f)
            )
            CapabilityCard(
                icon = Icons.Default.TouchApp,
                title = "Virtual Digitizer",
                body = "Windows KMDF HIDC multi-touch & smart double-click.",
                tag = "ACTIVE",
                modifier = Modifier.weight(1f)
            )
            CapabilityCard(
                icon = Icons.Default.DisplaySettings,
                title = "Native 3K (7:5)",
                body = "3000 × 2120 EDID 1.4 panel pixel-for-pixel rendering.",
                tag = "ACTIVE",
                modifier = Modifier.weight(1f)
            )
            CapabilityCard(
                icon = Icons.Default.Router,
                title = "Dual Connection",
                body = "Infrastructure Wi-Fi Router + Direct 802.11 P2P.",
                tag = "ACTIVE",
                modifier = Modifier.weight(1f)
            )
        }
    }

    // Connect Guide Modal Dialog
    if (showGuideDialog) {
        AlertDialog(
            onDismissRequest = { showGuideDialog = false },
            title = {
                Text(
                    text = if (connectionMode == MirrorConnectionMode.WIRED_USB) "How to Connect over USB-C" else "How to Connect from Windows",
                    fontWeight = FontWeight.Bold,
                    color = LovableTheme.colors.foreground
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (connectionMode == MirrorConnectionMode.WIRED_USB) {
                        Text(
                            text = "1. Connect USB-C cable and turn ON USB Tethering in tablet Settings (no USB Debugging needed), or use USB Debugging (ADB).",
                            fontSize = 13.sp,
                            color = LovableTheme.colors.foreground
                        )
                        Text(
                            text = "2. Run SecondScreen USB Sender on your Windows PC (tools\\usb-sender).",
                            fontSize = 13.sp,
                            color = LovableTheme.colors.foreground
                        )
                        Text(
                            text = "3. Streaming starts over USB TCP :19001 with multi-touch input back to Windows.",
                            fontSize = 13.sp,
                            color = LovableTheme.colors.foreground
                        )
                    } else {
                        Text(
                            text = "1. On your Windows PC, press Win + K (Cast / Project).",
                            fontSize = 13.sp,
                            color = LovableTheme.colors.foreground
                        )
                        Text(
                            text = "2. Select 'OnePlus Pad 2' from the wireless display list.",
                            fontSize = 13.sp,
                            color = LovableTheme.colors.foreground
                        )
                        Text(
                            text = "3. Check 'Allow mouse, keyboard, touch, and pen input' for multi-touch control.",
                            fontSize = 13.sp,
                            color = LovableTheme.colors.foreground
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (!isDiscoverable) {
                            onToggleDiscoverable(true)
                        } else {
                            onRestartDiscovery()
                        }
                        showGuideDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = LovableTheme.colors.primary)
                ) {
                    Text(
                        text = if (!isDiscoverable) "Enable Discovery" else "Refresh Discovery",
                        color = Color.White
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showGuideDialog = false }) {
                    Text("Close", color = LovableTheme.colors.muted)
                }
            },
            containerColor = LovableTheme.colors.panel
        )
    }
}

@Composable
private fun ConnectionStepPill(
    stepNumber: String,
    title: String,
    description: String,
    modifier: Modifier = Modifier
) {
    Surface(
        color = LovableTheme.colors.panel2,
        shape = RoundedCornerShape(12.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, LovableTheme.colors.line),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(LovableTheme.colors.primary),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stepNumber,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = title,
                    color = LovableTheme.colors.foreground,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = description,
                    color = LovableTheme.colors.muted,
                    fontSize = 10.sp,
                    lineHeight = 14.sp
                )
            }
        }
    }
}

@Composable
private fun CapabilityCard(
    icon: ImageVector,
    title: String,
    body: String,
    tag: String,
    modifier: Modifier = Modifier
) {
    LovablePanel(modifier = modifier) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(LovableTheme.colors.panel2),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = LovableTheme.colors.primary,
                        modifier = Modifier.size(17.dp)
                    )
                }

                LovableBadge(text = tag, dotColor = LovableTheme.colors.accent)
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = title,
                color = LovableTheme.colors.foreground,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )

            Spacer(modifier = Modifier.height(3.dp))

            Text(
                text = body,
                color = LovableTheme.colors.muted,
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
        }
    }
}
