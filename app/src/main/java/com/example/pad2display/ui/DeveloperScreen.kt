package com.example.pad2display.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Sensors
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
import com.example.pad2display.ui.components.SectionHeader
import com.example.pad2display.ui.components.StatusBadge
import com.example.pad2display.ui.components.VisilyCard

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
    onClose: () -> Unit,
    onClearLogs: () -> Unit,
    onRequestKeyframe: () -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()

    // Auto-scroll to bottom of logs when new entries arrive
    LaunchedEffect(eventLogs.size) {
        if (eventLogs.isNotEmpty()) {
            listState.animateScrollToItem(eventLogs.size - 1)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(VisilyBg)
            .padding(16.dp)
    ) {
        // Developer Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) {
                Icon(
                    imageVector = Icons.Default.ArrowBack,
                    contentDescription = "Back to App",
                    tint = Color.White
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Developer Diagnostics",
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Real-time protocol & hardware telemetry",
                    color = VisilyTextSecondary,
                    fontSize = 11.sp
                )
            }

            IconButton(onClick = onClearLogs) {
                Icon(
                    imageVector = Icons.Default.Delete,
                    contentDescription = "Clear Logs",
                    tint = VisilyDanger,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        // Diagnostics telemetry & live log feed in a 2-column or stacked layout
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // RTSP & Session Inspector
            item {
                SectionHeader(title = "RTSP Protocol Engine", subtitle = "Port 7236 / Control Channel")
                VisilyCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        DiagRow("Connection State", connectionState.name)
                        DiagRow("RTSP Engine Mode", rtspState.mode)
                        DiagRow("RTSP Bound Port", "${rtspState.boundPort}")
                        DiagRow("Remote Peer Address", rtspState.remoteAddress)
                        DiagRow("Session ID", rtspState.sessionId)
                        DiagRow("Presentation URL", rtspState.presentationUrl)
                        DiagRow("Last RTSP Message", rtspState.lastReceivedMessage.take(40))
                    }
                }
            }

            // RTP Media Receiver & MPEG-TS Demuxer
            item {
                SectionHeader(title = "RTP Transport & Demuxer", subtitle = "UDP Port ${rtpStats.boundPort} / MPEG-TS")
                VisilyCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        DiagRow("RTP Socket State", if (rtpStats.isRunning) "RECEIVING" else "STANDBY")
                        DiagRow("Total Packets Received", "${rtpStats.packetsReceived}")
                        DiagRow("Total Data Received", String.format("%.2f MB", rtpStats.bytesReceived / (1024.0 * 1024.0)))
                        DiagRow("Live Bitrate", String.format("%.2f Mbps", rtpStats.bitrateMbps))
                        DiagRow("Last Sender IP", rtpStats.lastSender)
                    }
                }
            }

            // Qualcomm Hardware Decoder
            item {
                SectionHeader(title = "Hardware Video Decoder", subtitle = "Snapdragon 8 Gen 3 (c2.qti.avc.decoder)")
                VisilyCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        DiagRow("Active Decoded Size", videoFormat?.let { "${it.width} × ${it.height}" } ?: "Awaiting SPS/PPS")
                        DiagRow("Aspect Ratio Label", videoFormat?.ratioLabel ?: "Unknown")
                        DiagRow("Low Latency Flag", "KEY_LOW_LATENCY = 1 (Active)")
                        DiagRow("Codec Status", if (videoFormat != null) "RENDERING TO SURFACE" else "STANDBY")

                        Spacer(modifier = Modifier.height(10.dp))

                        Button(
                            onClick = onRequestKeyframe,
                            colors = ButtonDefaults.buttonColors(containerColor = VisilyPrimary),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Request RTSP IDR Keyframe", fontSize = 12.sp)
                        }
                    }
                }
            }

            // MS-MICE Service Discovery
            if (connectionMode == MirrorConnectionMode.INFRASTRUCTURE_MICE) {
                item {
                    SectionHeader(title = "MS-MICE Discovery & TCP 7250", subtitle = "Miracast over Infrastructure")
                    VisilyCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            DiagRow("mDNS Registered", if (miceDiscoveryState.isAdvertising) "YES (_display._tcp.local)" else "NO")
                            DiagRow("mDNS Service Name", miceDiscoveryState.serviceName)
                            DiagRow("TCP 7250 Server", if (miceServerState.isRunning) "LISTENING (:7250)" else "STOPPED")
                            DiagRow("Connected PC Name", miceServerState.lastFriendlyName ?: "None")
                            DiagRow("Connected PC IP", miceServerState.lastSourceIp ?: "None")
                        }
                    }
                }
            }

            // Real-Time Event Log Stream
            item {
                SectionHeader(title = "Live Event Stream", subtitle = "${eventLogs.size} recorded events")
            }

            items(eventLogs.takeLast(100)) { logEntry ->
                EventLogItem(logEntry)
            }
        }
    }
}

@Composable
private fun DiagRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, color = VisilyTextSecondary, fontSize = 12.sp)
        Text(
            text = value,
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun EventLogItem(logEntry: String) {
    val isError = logEntry.contains("error", ignoreCase = true) || logEntry.contains("fail", ignoreCase = true)
    val isSuccess = logEntry.contains("connected", ignoreCase = true) || logEntry.contains("success", ignoreCase = true) || logEntry.contains("triggered", ignoreCase = true)

    Surface(
        color = VisilyCardBg,
        shape = RoundedCornerShape(6.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(
                        if (isError) VisilyDanger
                        else if (isSuccess) VisilySuccess
                        else VisilyPrimaryLight
                    )
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = logEntry,
                color = if (isError) VisilyDanger else VisilyTextPrimary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = 15.sp
            )
        }
    }
}

@androidx.compose.ui.tooling.preview.Preview(
    name = "Developer Screen - Tablet Preview",
    showBackground = true,
    widthDp = 1000,
    heightDp = 700
)
@Composable
private fun DeveloperScreenPreview() {
    SecondScreenTheme {
        DeveloperScreen(
            connectionState = ConnectionState.STREAMING,
            connectionMode = MirrorConnectionMode.INFRASTRUCTURE_MICE,
            rtspState = com.example.pad2display.rtsp.RtspEngineState(
                remoteAddress = "192.168.0.105",
                sessionId = "1707142695",
                mode = "CLIENT"
            ),
            rtpStats = com.example.pad2display.media.RtpReceiverStats(
                isRunning = true,
                packetsReceived = 24890L,
                bitrateMbps = 41.2
            ),
            videoFormat = VideoFormatInfo(2736, 1824),
            miceDiscoveryState = com.example.pad2display.mice.MiceDiscoveryState(
                isAdvertising = true,
                serviceName = "OnePlus Pad 2"
            ),
            miceServerState = com.example.pad2display.mice.MiceServerState(
                isRunning = true,
                lastFriendlyName = "DESKTOP-WIN11",
                lastSourceIp = "192.168.0.105"
            ),
            eventLogs = listOf(
                "[19:15:02] MS-MICE TCP 7250 client connected from 192.168.0.105",
                "[19:15:03] RTSP M1 OPTIONS received from Windows PC",
                "[19:15:03] RTSP M2 OPTIONS dispatched with org.wfa.wfd1.0",
                "[19:15:04] RTSP M3 capabilities exchange complete",
                "[19:15:05] RTSP M6 SETUP complete (client_port=19000)",
                "[19:15:05] RTSP M7 PLAY complete. Session ID: 1707142695",
                "[19:15:05] Qualcomm c2.qti.avc.decoder locked onto 2736x1824 stream",
                "[19:15:06] UIBC TCP channel connected to 192.168.0.105:7236"
            ),
            onClose = {},
            onClearLogs = {},
            onRequestKeyframe = {}
        )
    }
}
