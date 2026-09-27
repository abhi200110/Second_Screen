package com.example.pad2display.ui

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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.WifiTethering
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pad2display.service.ConnectionState
import com.example.pad2display.service.MirrorConnectionMode
import com.example.pad2display.ui.components.SectionHeader
import com.example.pad2display.ui.components.StatusBadge
import com.example.pad2display.ui.components.VisilyCard

@Composable
fun HomeScreen(
    connectionState: ConnectionState,
    connectionMode: MirrorConnectionMode,
    isStreaming: Boolean,
    sourceHostName: String,
    streamFps: Int,
    streamResolution: String,
    onSelectMode: (MirrorConnectionMode) -> Unit,
    onOpenFullscreen: () -> Unit,
    onDisconnect: () -> Unit,
    onRestartDiscovery: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showGuideDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        // If actively streaming, show the Live Session Banner first
        if (isStreaming) {
            VisilyCard(
                borderColor = Color(0xFF10B981).copy(alpha = 0.5f),
                backgroundColor = Color(0xFF064E3B).copy(alpha = 0.3f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        StatusBadge(
                            text = "LIVE STREAMING",
                            dotColor = Color(0xFF10B981),
                            containerColor = Color(0xFF10B981).copy(alpha = 0.15f)
                        )
                        Text(
                            text = "$streamResolution • ${streamFps} FPS",
                            color = Color(0xFF10B981),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = "Connected to $sourceHostName",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Windows screen is actively mirroring to this tablet.",
                        color = Color(0xFF94A3B8),
                        fontSize = 12.sp
                    )

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onOpenFullscreen,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Fullscreen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Open Fullscreen", fontSize = 13.sp)
                        }

                        Button(
                            onClick = onDisconnect,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444)),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("Disconnect", fontSize = 13.sp)
                        }
                    }
                }
            }
        }

        // Hero Card: "Mirror your screen to this device" (Page 1 in PDF)
        Surface(
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth(),
            color = Color.Transparent
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFF2563EB), Color(0xFF1D4ED8), Color(0xFF0F172A))
                        )
                    )
                    .padding(20.dp)
            ) {
                Column {
                    StatusBadge(
                        text = if (connectionState == ConnectionState.STREAMING) "MIRRORING ACTIVE" else "READY FOR CONNECTION",
                        dotColor = Color(0xFF67E8F9),
                        containerColor = Color.Black.copy(alpha = 0.2f),
                        borderColor = Color(0xFF67E8F9).copy(alpha = 0.4f)
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = "Mirror your screen to\nthis device",
                        color = Color.White,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 28.sp
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = "Open Cast settings on your Windows PC (Win + K) and select OnePlus Pad 2.",
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    Button(
                        onClick = { showGuideDialog = true },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color.White,
                            contentColor = Color(0xFF0F172A)
                        ),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text("Connection Guide", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(Icons.Default.ArrowForward, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Connection Mode Selector (MICE vs P2P)
        SectionHeader(title = "Connection Mode")

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Wi-Fi Router Mode (MS-MICE)
            val isMice = connectionMode == MirrorConnectionMode.INFRASTRUCTURE_MICE
            VisilyCard(
                borderColor = if (isMice) Color(0xFF2563EB) else Color(0xFF2B3548),
                backgroundColor = if (isMice) Color(0xFF1E293B) else Color(0xFF1D2433),
                modifier = Modifier
                    .weight(1f)
                    .clickable { onSelectMode(MirrorConnectionMode.INFRASTRUCTURE_MICE) }
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Icon(
                            Icons.Default.Wifi,
                            contentDescription = null,
                            tint = if (isMice) Color(0xFF60A5FA) else Color(0xFF94A3B8),
                            modifier = Modifier.size(20.dp)
                        )
                        if (isMice) {
                            StatusBadge(text = "ACTIVE", dotColor = Color(0xFF10B981))
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Wi-Fi Router",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Full LAN speed & Internet stays active",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp
                    )
                }
            }

            // Direct P2P Mode (Wi-Fi Direct)
            val isP2p = connectionMode == MirrorConnectionMode.DIRECT_P2P
            VisilyCard(
                borderColor = if (isP2p) Color(0xFF2563EB) else Color(0xFF2B3548),
                backgroundColor = if (isP2p) Color(0xFF1E293B) else Color(0xFF1D2433),
                modifier = Modifier
                    .weight(1f)
                    .clickable { onSelectMode(MirrorConnectionMode.DIRECT_P2P) }
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Icon(
                            Icons.Default.WifiTethering,
                            contentDescription = null,
                            tint = if (isP2p) Color(0xFF60A5FA) else Color(0xFF94A3B8),
                            modifier = Modifier.size(20.dp)
                        )
                        if (isP2p) {
                            StatusBadge(text = "ACTIVE", dotColor = Color(0xFF10B981))
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Direct P2P",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Direct peer-to-peer (No router needed)",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Shortcuts Row
        SectionHeader(title = "Shortcuts")

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            VisilyCard(
                modifier = Modifier.weight(1f)
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF2563EB).copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.TouchApp, contentDescription = null, tint = Color(0xFF60A5FA), modifier = Modifier.size(18.dp))
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text("Touch / Pen", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text("UIBC inputback", color = Color(0xFF94A3B8), fontSize = 10.sp)
                    }
                }
            }

            VisilyCard(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onRestartDiscovery() }
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF10B981).copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, tint = Color(0xFF34D399), modifier = Modifier.size(18.dp))
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text("Refresh", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text("Re-scan beacons", color = Color(0xFF94A3B8), fontSize = 10.sp)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Recent PCs / Host Section
        SectionHeader(title = "Recent PCs", subtitle = "DEVICES PREVIOUSLY CONNECTED TO")

        VisilyCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF334155)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Computer, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = sourceHostName.ifEmpty { "Windows PC" },
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        StatusBadge(
                            text = if (isStreaming) "CONNECTED" else "READY",
                            dotColor = Color(0xFF10B981)
                        )
                    }
                    Text(
                        text = if (isStreaming) "Active Miracast stream ($streamResolution)" else "Cast ready • Press Win + K to connect",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp
                    )
                }

                if (isStreaming) {
                    Button(
                        onClick = onOpenFullscreen,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text("View", fontSize = 12.sp)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Hint Banner at bottom
        VisilyCard(
            borderColor = Color(0xFF334155),
            backgroundColor = Color(0xFF161C27)
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    Icons.Default.Info,
                    contentDescription = null,
                    tint = Color(0xFF60A5FA),
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "Ensure both devices are on the same Wi-Fi network for the best streaming performance and lowest latency.",
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
        }
    }

    if (showGuideDialog) {
        AlertDialog(
            onDismissRequest = { showGuideDialog = false },
            title = { Text("How to Connect from Windows", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("1. On your Windows PC, press Win + K on the keyboard.", color = Color(0xFFF8FAFC), fontSize = 13.sp)
                    Text("2. Click 'OnePlus Pad 2' in the Cast flyout list.", color = Color(0xFFF8FAFC), fontSize = 13.sp)
                    Text("3. Crucial: Check the box 'Allow mouse, keyboard, touch, and pen input' to enable touchscreen control.", color = Color(0xFF60A5FA), fontSize = 13.sp)
                    Text("4. Your Windows screen will appear on this tablet instantly!", color = Color(0xFF10B981), fontSize = 13.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = { showGuideDialog = false }) {
                    Text("Got it")
                }
            }
        )
    }
}

@androidx.compose.ui.tooling.preview.Preview(
    name = "Home Screen - Tablet Preview",
    showBackground = true,
    widthDp = 1000,
    heightDp = 700
)
@Composable
private fun HomeScreenPreview() {
    SecondScreenTheme {
        HomeScreen(
            connectionState = ConnectionState.DISCOVERING,
            connectionMode = MirrorConnectionMode.INFRASTRUCTURE_MICE,
            isStreaming = false,
            sourceHostName = "DESKTOP-WIN11",
            streamFps = 60,
            streamResolution = "2736×1824",
            onSelectMode = {},
            onOpenFullscreen = {},
            onDisconnect = {},
            onRestartDiscovery = {}
        )
    }
}
