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
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.ArrowOutward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Laptop
import androidx.compose.material.icons.filled.Monitor
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Fullscreen
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
 * Overview Screen matching the Lovable UI Design System (pixel-perfect-session-bridge).
 */
@Composable
fun HomeScreen(
    connectionState: ConnectionState,
    connectionMode: MirrorConnectionMode,
    isStreaming: Boolean,
    sourceHostName: String,
    streamFps: Int,
    streamResolution: String,
    onSelectMode: (MirrorConnectionMode) -> Unit,
    onNavigateTab: (NavTab) -> Unit,
    onOpenFullscreen: () -> Unit,
    onDisconnect: () -> Unit,
    onRestartDiscovery: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showGuideDialog by remember { mutableStateOf(false) }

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
                        text = if (connectionMode == MirrorConnectionMode.INFRASTRUCTURE_MICE) "WLAN · 5 GHz" else "Direct · P2P",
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
                .clip(RoundedCornerShape(24.dp))
                .border(1.dp, LovableTheme.colors.line, RoundedCornerShape(24.dp))
        ) {
            // Background Image
            Image(
                painter = painterResource(id = R.drawable.workspace_display),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )

            // Multi-stop Gradient Overlay for Rich Contrast
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Black.copy(alpha = 0.25f),
                                Color.Black.copy(alpha = 0.65f),
                                Color.Black.copy(alpha = 0.88f)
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
                    color = Color.Black.copy(alpha = 0.45f),
                    shape = RoundedCornerShape(20.dp),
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
                            text = "2736 × 1824 / Wireless display",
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
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.height(46.dp)
                    ) {
                        Text(
                            text = if (isStreaming) "Open session" else if (isBusy) "Connecting…" else "Connect to PC",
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

        // Connection Status & 4-Stage Stepper (Row on tablet landscape, column on phone)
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
                                text = if (isStreaming) "Your wireless display is connected" else "Available for Windows Win + K casting",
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
                            MirrorConnectionMode.DIRECT_P2P
                        ),
                        selectedOption = connectionMode,
                        onOptionSelected = onSelectMode,
                        labelProvider = { mode ->
                            if (mode == MirrorConnectionMode.INFRASTRUCTURE_MICE) "Wi-Fi Router (MICE)" else "Direct P2P"
                        }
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

        // Recent Connections Section
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Recent connections",
                    color = LovableTheme.colors.foreground,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "03",
                    color = LovableTheme.colors.muted,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium
                )
            }
            Text(
                text = "Your devices",
                color = LovableTheme.colors.muted,
                fontSize = 11.sp
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 3 Recent PC Cards
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            RecentDeviceCard(
                name = "Studio Desktop",
                status = "Available",
                resolution = "2736×1824",
                icon = Icons.Default.Monitor,
                isOnline = true,
                onClick = { showGuideDialog = true },
                modifier = Modifier.weight(1f)
            )
            RecentDeviceCard(
                name = "Workstation 04",
                status = "1h ago",
                resolution = "1920×1080",
                icon = Icons.Default.Monitor,
                isOnline = false,
                onClick = { showGuideDialog = true },
                modifier = Modifier.weight(1f)
            )
            RecentDeviceCard(
                name = "Lab Notebook",
                status = "3d ago",
                resolution = "2560×1440",
                icon = Icons.Default.Laptop,
                isOnline = false,
                onClick = { showGuideDialog = true },
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(24.dp))

        // "On the horizon" Roadmap Section
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "On the horizon",
                    color = LovableTheme.colors.foreground,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Default.ArrowForward,
                    contentDescription = null,
                    tint = LovableTheme.colors.muted,
                    modifier = Modifier.size(14.dp)
                )
            }
            Text(
                text = "WHAT'S NEXT",
                color = LovableTheme.colors.muted,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 4 Roadmap Cards Grid
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            RoadmapCard(
                icon = Icons.Default.VolumeUp,
                title = "Audio passthrough",
                body = "Sound that follows your screen.",
                tag = "Coming soon",
                modifier = Modifier.weight(1f)
            )
            RoadmapCard(
                icon = Icons.Default.TouchApp,
                title = "Touch & stylus",
                body = "A more hands-on workspace.",
                tag = "Active / Beta",
                modifier = Modifier.weight(1f)
            )
            RoadmapCard(
                icon = Icons.Default.Refresh,
                title = "Auto-reconnect",
                body = "Pick up where you left off.",
                tag = "Coming soon",
                modifier = Modifier.weight(1f)
            )
            RoadmapCard(
                icon = Icons.Default.Smartphone,
                title = "Background streaming",
                body = "Keep your connection moving.",
                tag = "Active",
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
                    text = "How to Connect from Windows",
                    fontWeight = FontWeight.Bold,
                    color = LovableTheme.colors.foreground
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRestartDiscovery()
                        showGuideDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = LovableTheme.colors.primary)
                ) {
                    Text("Refresh Discovery", color = Color.White)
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
private fun RecentDeviceCard(
    name: String,
    status: String,
    resolution: String,
    icon: ImageVector,
    isOnline: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    LovablePanel(
        modifier = modifier.clickable { onClick() }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(LovableTheme.colors.panel2),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = LovableTheme.colors.primary,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = name,
                    color = LovableTheme.colors.foreground,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(if (isOnline) LovableTheme.colors.accent else LovableTheme.colors.line)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "$status · $resolution",
                        color = LovableTheme.colors.muted,
                        fontSize = 10.sp
                    )
                }
            }

            Icon(
                imageVector = Icons.Default.ArrowOutward,
                contentDescription = null,
                tint = LovableTheme.colors.muted,
                modifier = Modifier.size(15.dp)
            )
        }
    }
}

@Composable
private fun RoadmapCard(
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

                LovableBadge(text = tag)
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
