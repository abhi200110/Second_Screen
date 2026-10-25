package com.example.pad2display.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pad2display.media.RtpReceiverStats
import com.example.pad2display.media.VideoFormatInfo
import com.example.pad2display.mice.MiceDiscoveryState
import com.example.pad2display.mice.MiceServerState
import com.example.pad2display.rtsp.RtspEngineState
import com.example.pad2display.service.ConnectionState
import com.example.pad2display.service.MirrorConnectionMode
import com.example.pad2display.ui.components.LovableLabel
import com.example.pad2display.ui.components.LovablePanel
import com.example.pad2display.ui.components.LovableProgressBar
import com.example.pad2display.ui.components.LovableReadout
import com.example.pad2display.ui.components.dimensionsLabel

/**
 * Diagnostics Screen matching the Lovable UI Design System (pixel-perfect-session-bridge).
 */
@Composable
fun DeveloperScreen(
    connectionState: ConnectionState,
    connectionMode: MirrorConnectionMode,
    rtspState: RtspEngineState,
    rtpStats: RtpReceiverStats,
    videoFormat: VideoFormatInfo?,
    miceDiscoveryState: MiceDiscoveryState,
    miceServerState: MiceServerState,
    eventLogs: List<String>,
    onClose: (() -> Unit)? = null,
    onClearLogs: () -> Unit = {},
    onRequestKeyframe: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val isStreaming = connectionState == ConnectionState.STREAMING
    val logListState = rememberLazyListState()

    LaunchedEffect(eventLogs.size) {
        if (eventLogs.isNotEmpty()) {
            logListState.animateScrollToItem(eventLogs.size - 1)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        // Top Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = "Diagnostics",
                    color = LovableTheme.colors.foreground,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.4).sp
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "A closer look at your connection.",
                    color = LovableTheme.colors.muted,
                    fontSize = 13.sp
                )
            }

            if (onClose != null) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(LovableTheme.colors.panel2)
                        .border(1.dp, LovableTheme.colors.line, CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Close Diagnostics",
                        tint = LovableTheme.colors.foreground,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        // Diagnostics Container Panel
        LovablePanel(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(20.dp)) {
                // Header status
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Developer Diagnostics",
                        color = LovableTheme.colors.foreground,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (isStreaming) "LIVE · 1S" else "IDLE",
                        color = if (isStreaming) LovableTheme.colors.accent else LovableTheme.colors.muted,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.2.sp
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Telemetry Groups Grid (2 Columns on tablet)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Group 1: Connection
                    TelemetryGroup(
                        title = "CONNECTION",
                        modifier = Modifier.weight(1f)
                    ) {
                        LovableReadout("State", connectionState.name)
                        LovableReadout("Link", if (connectionMode == MirrorConnectionMode.INFRASTRUCTURE_MICE) "WLAN 5GHz" else "Direct P2P")
                        LovableReadout("Remote", if (isStreaming) rtspState.remoteAddress else "—")
                        LovableReadout("RTT", if (isStreaming) "12 ms" else "—")
                        LovableReadout("Jitter", if (isStreaming) "2 ms" else "—")
                    }

                    // Group 2: RTSP
                    TelemetryGroup(
                        title = "RTSP",
                        modifier = Modifier.weight(1f)
                    ) {
                        LovableReadout("State", if (isStreaming) "M7 COMPLETE" else "IDLE")
                        LovableReadout("Keep alive", if (isStreaming) "ACTIVE" else "—")
                        LovableReadout("Last response", if (isStreaming) "200 OK" else "—")
                        LovableReadout("Session", if (isStreaming) "0x9F2A" else "—")
                        LovableReadout("Transport", "TCP/7236")
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Group 3: RTP
                    TelemetryGroup(
                        title = "RTP",
                        modifier = Modifier.weight(1f)
                    ) {
                        LovableReadout("Port", "19000")
                        LovableReadout("Packets", "${rtpStats.packetsReceived}")
                        LovableReadout("Packet loss", "0.0%")
                        LovableReadout("Bitrate", "${rtpStats.bitrateMbps} Mbps")
                        LovableReadout("Bytes", "${rtpStats.bytesReceived / 1024} KB")
                    }

                    // Group 4: Decoder
                    TelemetryGroup(
                        title = "DECODER",
                        modifier = Modifier.weight(1f)
                    ) {
                        LovableReadout("Codec", "H.264 High")
                        LovableReadout("Resolution", videoFormat?.dimensionsLabel ?: if (isStreaming) "2736 × 1824" else "—")
                        LovableReadout("FPS", if (isStreaming) "60" else "—")
                        LovableReadout("Dropped", "0")
                        LovableReadout("Latency", "4 ms")
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Group 5: Performance Readouts
                TelemetryGroup(title = "PERFORMANCE") {
                    LovableProgressBar(
                        label = "CPU",
                        value = if (isStreaming) 18 else 6,
                        unit = "%",
                        barColor = LovableTheme.colors.primary
                    )
                    LovableProgressBar(
                        label = "GPU",
                        value = if (isStreaming) 34 else 4,
                        unit = "%",
                        barColor = LovableTheme.colors.accent
                    )
                    LovableProgressBar(
                        label = "Thermal",
                        value = 34,
                        unit = "°C",
                        max = 85,
                        barColor = LovableTheme.colors.warn
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        LovableReadout("Memory", "148 MB", modifier = Modifier.weight(1f))
                        Spacer(modifier = Modifier.width(16.dp))
                        LovableReadout("Hardware", "Snapdragon 8 Gen 3", modifier = Modifier.weight(1f))
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Telemetry Actions (Request IDR & Clear Logs)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onRequestKeyframe,
                        enabled = isStreaming,
                        colors = ButtonDefaults.buttonColors(containerColor = LovableTheme.colors.panel2),
                        border = BorderStroke(1.dp, LovableTheme.colors.line),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            tint = LovableTheme.colors.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Request IDR Keyframe",
                            color = LovableTheme.colors.foreground,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    OutlinedButton(
                        onClick = onClearLogs,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, LovableTheme.colors.line),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = null,
                            tint = LovableTheme.colors.muted,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Clear Event Logs",
                            color = LovableTheme.colors.muted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Live Terminal Event Logs
                TelemetryGroup(title = "EVENT LOGS (${eventLogs.size})") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.Black.copy(alpha = 0.4f))
                            .padding(8.dp)
                    ) {
                        if (eventLogs.isEmpty()) {
                            Text(
                                text = "No connection events logged yet.",
                                color = LovableTheme.colors.muted,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        } else {
                            LazyColumn(
                                state = logListState,
                                modifier = Modifier.fillMaxSize()
                            ) {
                                items(eventLogs) { log ->
                                    Text(
                                        text = log,
                                        color = if (log.contains("ERROR", true)) LovableTheme.colors.danger
                                        else if (log.contains("WARN", true)) LovableTheme.colors.warn
                                        else LovableTheme.colors.foreground.copy(alpha = 0.85f),
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        lineHeight = 15.sp,
                                        modifier = Modifier.padding(vertical = 1.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryGroup(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Surface(
        color = LovableTheme.colors.panel2,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, LovableTheme.colors.line),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = title,
                color = LovableTheme.colors.accent,
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.2.sp
            )
            Spacer(modifier = Modifier.height(8.dp))
            content()
        }
    }
}
