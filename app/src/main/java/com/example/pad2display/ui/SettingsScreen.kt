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
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.ScreenLockPortrait
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pad2display.service.MirrorConnectionMode
import com.example.pad2display.ui.components.SectionHeader
import com.example.pad2display.ui.components.StatusBadge
import com.example.pad2display.ui.components.VisilyCard

@Composable
fun SettingsScreen(
    connectionMode: MirrorConnectionMode,
    isDeveloperModeEnabled: Boolean,
    onToggleDeveloperMode: (Boolean) -> Unit,
    onOpenDeveloperScreen: () -> Unit,
    onClearLogs: () -> Unit,
    modifier: Modifier = Modifier
) {
    var keepScreenAwake by remember { mutableStateOf(true) }
    var autoReconnect by remember { mutableStateOf(true) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        // Section Header
        SectionHeader(
            title = "Device Profile",
            subtitle = "Hardware specifications"
        )

        // Device Profile Card (Page 7 in Visily)
        VisilyCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(VisilyPrimary.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Smartphone,
                            contentDescription = null,
                            tint = VisilyPrimaryLight,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text("OnePlus Pad 2", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text("Snapdragon 8 Gen 3 • Android 16 / OxygenOS 16", color = VisilyTextSecondary, fontSize = 12.sp)
                    }

                    StatusBadge(text = "OPTIMIZED", dotColor = VisilySuccess)
                }

                Spacer(modifier = Modifier.height(14.dp))

                SettingsDetailRow("Physical Display", "3000 × 2120 (7:5) 144Hz IPS LCD")
                SettingsDetailRow("Video Decoder", "Qualcomm c2.qti.avc.decoder (Hardware)")
                SettingsDetailRow("Max Decode Capability", "4K 60FPS / 3K Native Low Latency")
                SettingsDetailRow("Active Mode", connectionMode.title)
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Connection Preferences
        SectionHeader(
            title = "Preferences",
            subtitle = "Playback & connection behavior"
        )

        VisilyCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Auto-Reconnect", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("Automatically recover stream if Wi-Fi fluctuates", color = VisilyTextSecondary, fontSize = 12.sp)
                    }
                    Switch(
                        checked = autoReconnect,
                        onCheckedChange = { autoReconnect = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = VisilyPrimary)
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Keep Screen Awake", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("Prevent tablet screen from sleeping during mirror", color = VisilyTextSecondary, fontSize = 12.sp)
                    }
                    Switch(
                        checked = keepScreenAwake,
                        onCheckedChange = { keepScreenAwake = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = VisilyPrimary)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Developer Options & Diagnostics Section
        SectionHeader(
            title = "Developer Mode",
            subtitle = "Technical telemetry & protocol diagnostics"
        )

        VisilyCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Developer Mode Diagnostics", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("Expose full RTSP, RTP, socket & decoder logs", color = VisilyTextSecondary, fontSize = 12.sp)
                    }
                    Switch(
                        checked = isDeveloperModeEnabled,
                        onCheckedChange = { onToggleDeveloperMode(it) },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = VisilySuccess)
                    )
                }

                if (isDeveloperModeEnabled) {
                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onOpenDeveloperScreen,
                            colors = ButtonDefaults.buttonColors(containerColor = VisilyPrimary),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Analytics, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Open Diagnostics Console", fontSize = 12.sp)
                        }

                        OutlinedButton(
                            onClick = onClearLogs,
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = null, tint = VisilyDanger, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Clear Logs", color = VisilyDanger, fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // About & Version Card
        SectionHeader(
            title = "About",
            subtitle = "Version & architecture"
        )

        VisilyCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                SettingsDetailRow("App Version", "v1.0.0 (Release Candidate)")
                SettingsDetailRow("Protocols", "Wi-Fi Display v1.1.0 • MS-MICE • MS-WFDPE")
                SettingsDetailRow("Media Engine", "Foreground Service • Zero-Copy TS Demuxer")
                SettingsDetailRow("Target Platform", "Snapdragon 8 Gen 3 / OxygenOS 16")
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun SettingsDetailRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = label, color = VisilyTextSecondary, fontSize = 12.sp)
        Text(text = value, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@androidx.compose.ui.tooling.preview.Preview(
    name = "Settings Screen - Tablet Preview",
    showBackground = true,
    widthDp = 1000,
    heightDp = 700
)
@Composable
private fun SettingsScreenPreview() {
    SecondScreenTheme {
        SettingsScreen(
            connectionMode = com.example.pad2display.service.MirrorConnectionMode.INFRASTRUCTURE_MICE,
            isDeveloperModeEnabled = true,
            onToggleDeveloperMode = {},
            onOpenDeveloperScreen = {},
            onClearLogs = {}
        )
    }
}
