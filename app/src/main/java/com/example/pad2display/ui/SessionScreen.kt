package com.example.pad2display.ui

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DisplaySettings
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pad2display.media.DisplayScaleMode
import com.example.pad2display.media.ResolutionPreference
import com.example.pad2display.media.RtpReceiverStats
import com.example.pad2display.media.VideoFormatInfo
import com.example.pad2display.rtsp.RtspEngineState
import com.example.pad2display.service.ConnectionState
import com.example.pad2display.service.MirrorConnectionMode
import com.example.pad2display.ui.components.SectionHeader
import com.example.pad2display.ui.components.StatusBadge
import com.example.pad2display.ui.components.VisilyCard

@Composable
fun SessionScreen(
    connectionState: ConnectionState,
    connectionMode: MirrorConnectionMode,
    rtspState: RtspEngineState,
    rtpStats: RtpReceiverStats,
    videoFormat: VideoFormatInfo?,
    resolutionPreference: ResolutionPreference,
    scaleMode: DisplayScaleMode,
    isTouchEnabled: Boolean,
    isAudioEnabled: Boolean,
    streamFps: Int = 60,
    onOpenFullscreen: () -> Unit,
    onDisconnect: () -> Unit,
    onNavigateTab: (NavTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val isStreaming = connectionState == ConnectionState.STREAMING
    val sourceHost = if (rtspState.remoteAddress != "None") rtspState.remoteAddress else "Windows PC"

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        // Section Title
        SectionHeader(
            title = "Connected Session",
            subtitle = if (isStreaming) "Real-time stream telemetry" else "No active connection"
        )

        // Hero Card: Session Status
        Surface(
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth(),
            color = Color.Transparent
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        if (isStreaming) {
                            Brush.linearGradient(
                                listOf(Color(0xFF065F46), Color(0xFF047857), Color(0xFF0F172A))
                            )
                        } else {
                            Brush.linearGradient(
                                listOf(Color(0xFF1E293B), Color(0xFF0F172A))
                            )
                        }
                    )
                    .padding(20.dp)
            ) {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        StatusBadge(
                            text = if (isStreaming) "LIVE STREAMING" else "IDLE / DISCONNECTED",
                            dotColor = if (isStreaming) VisilySuccess else VisilyTextMuted,
                            containerColor = Color.Black.copy(alpha = 0.3f),
                            borderColor = if (isStreaming) VisilySuccess.copy(alpha = 0.4f) else VisilyCardBorder
                        )

                        Text(
                            text = connectionMode.title,
                            color = Color.White.copy(alpha = 0.8f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isStreaming) VisilySuccess.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.1f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Computer,
                                contentDescription = null,
                                tint = if (isStreaming) VisilySuccess else VisilyTextSecondary,
                                modifier = Modifier.size(24.dp)
                            )
                        }

                        Spacer(modifier = Modifier.width(12.dp))

                        Column {
                            Text(
                                text = if (isStreaming) sourceHost else "Ready to Connect",
                                color = Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (isStreaming) {
                                    val res = videoFormat?.let { "${it.width} × ${it.height}" } ?: resolutionPreference.title
                                    "$res • ${streamFps} FPS • ${String.format("%.1f", rtpStats.bitrateMbps)} Mbps"
                                } else {
                                    "Waiting for Windows Win + K connection"
                                },
                                color = Color.White.copy(alpha = 0.75f),
                                fontSize = 12.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (isStreaming) {
                            Button(
                                onClick = onOpenFullscreen,
                                colors = ButtonDefaults.buttonColors(containerColor = VisilyPrimary),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Fullscreen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Open Fullscreen", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            }

                            Button(
                                onClick = onDisconnect,
                                colors = ButtonDefaults.buttonColors(containerColor = VisilyDanger),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Icon(Icons.Default.LinkOff, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("End", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            }
                        } else {
                            OutlinedButton(
                                onClick = { onNavigateTab(NavTab.HOME) },
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Go to Connection Center", color = Color.White, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Performance & Telemetry Grid (Page 2 & 6 in Visily)
        SectionHeader(
            title = "Performance Metrics",
            subtitle = "Live stream health"
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MetricCard(
                title = "Live Bitrate",
                value = String.format("%.1f", rtpStats.bitrateMbps),
                unit = "Mbps",
                icon = Icons.Default.Speed,
                accentColor = VisilyPrimaryLight,
                modifier = Modifier.weight(1f)
            )

            MetricCard(
                title = "Frame Rate",
                value = "$streamFps",
                unit = "FPS",
                icon = Icons.Default.DisplaySettings,
                accentColor = VisilySuccess,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MetricCard(
                title = "Resolution",
                value = videoFormat?.let { "${it.width}×${it.height}" } ?: resolutionPreference.nominalWidth.toString(),
                unit = videoFormat?.ratioLabel ?: "Auto",
                icon = Icons.Default.AspectRatio,
                accentColor = Color(0xFFA855F7), // Purple
                modifier = Modifier.weight(1f)
            )

            MetricCard(
                title = "Packets Processed",
                value = "${rtpStats.packetsReceived}",
                unit = "pkts",
                icon = Icons.Default.Computer,
                accentColor = VisilyWarning,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Quick Controls Cards (Visily Page 2 bottom section)
        SectionHeader(
            title = "Quick Configuration",
            subtitle = "Tap to tune specific features"
        )

        VisilyCard(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onNavigateTab(NavTab.DISPLAY) }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(VisilyPrimary.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.DisplaySettings, contentDescription = null, tint = VisilyPrimaryLight, modifier = Modifier.size(20.dp))
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Display Scaling", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text("Current mode: ${scaleMode.title}", color = VisilyTextSecondary, fontSize = 12.sp)
                }
                StatusBadge(text = scaleMode.name, dotColor = VisilyPrimaryLight)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        VisilyCard(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onNavigateTab(NavTab.INPUT) }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(VisilySuccess.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.TouchApp, contentDescription = null, tint = VisilySuccess, modifier = Modifier.size(20.dp))
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("UIBC Touchback", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(if (isTouchEnabled) "Touch & Stylus active" else "Input back-channel disabled", color = VisilyTextSecondary, fontSize = 12.sp)
                }
                StatusBadge(
                    text = if (isTouchEnabled) "ENABLED" else "DISABLED",
                    dotColor = if (isTouchEnabled) VisilySuccess else VisilyTextMuted
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        VisilyCard(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onNavigateTab(NavTab.AUDIO) }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFFA855F7).copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.VolumeUp, contentDescription = null, tint = Color(0xFFA855F7), modifier = Modifier.size(20.dp))
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Audio Streaming", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    Text(if (isAudioEnabled) "Tablet Speakers (AAC)" else "Muted / PC Speaker", color = VisilyTextSecondary, fontSize = 12.sp)
                }
                StatusBadge(
                    text = if (isAudioEnabled) "ACTIVE" else "MUTED",
                    dotColor = if (isAudioEnabled) VisilySuccess else VisilyTextMuted
                )
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun MetricCard(
    title: String,
    value: String,
    unit: String,
    icon: ImageVector,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    VisilyCard(
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(text = title, color = VisilyTextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Icon(imageVector = icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(16.dp))
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = value,
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = unit,
                    color = VisilyTextMuted,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(bottom = 2.dp)
                )
            }
        }
    }
}

@androidx.compose.ui.tooling.preview.Preview(
    name = "Session Screen - Tablet Preview",
    showBackground = true,
    widthDp = 1000,
    heightDp = 700
)
@Composable
private fun SessionScreenPreview() {
    SecondScreenTheme {
        SessionScreen(
            connectionState = ConnectionState.STREAMING,
            connectionMode = MirrorConnectionMode.INFRASTRUCTURE_MICE,
            rtspState = com.example.pad2display.rtsp.RtspEngineState(remoteAddress = "192.168.0.105"),
            rtpStats = com.example.pad2display.media.RtpReceiverStats(
                isRunning = true,
                packetsReceived = 15420L,
                bitrateMbps = 42.5
            ),
            videoFormat = VideoFormatInfo(2736, 1824),
            resolutionPreference = ResolutionPreference.PAD2_3K_NATIVE,
            scaleMode = DisplayScaleMode.FIT,
            isTouchEnabled = true,
            isAudioEnabled = true,
            streamFps = 60,
            onOpenFullscreen = {},
            onDisconnect = {},
            onNavigateTab = {}
        )
    }
}
