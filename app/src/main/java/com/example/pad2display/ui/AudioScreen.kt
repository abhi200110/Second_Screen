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
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.VolumeMute
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import com.example.pad2display.rtsp.RtspEngineState
import com.example.pad2display.ui.components.SectionHeader
import com.example.pad2display.ui.components.StatusBadge
import com.example.pad2display.ui.components.VisilyCard

@Composable
fun AudioScreen(
    rtspState: RtspEngineState,
    modifier: Modifier = Modifier
) {
    var isAudioEnabled by remember { mutableStateOf(true) }
    var volume by remember { mutableFloatStateOf(0.85f) }
    var isMuted by remember { mutableStateOf(false) }
    var selectedOutputDevice by remember { mutableStateOf("SPEAKERS") }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        // Section Header
        SectionHeader(
            title = "Audio Configuration",
            subtitle = "PC audio forwarding & volume"
        )

        // Master Audio Forwarding Card
        VisilyCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isAudioEnabled) Color(0xFFA855F7).copy(alpha = 0.15f) else Color.White.copy(alpha = 0.05f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isAudioEnabled) Icons.Default.VolumeUp else Icons.Default.VolumeOff,
                        contentDescription = null,
                        tint = if (isAudioEnabled) Color(0xFFA855F7) else VisilyTextMuted,
                        modifier = Modifier.size(24.dp)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Enable Tablet Audio",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Forward PC system sound to OnePlus Pad 2",
                        color = VisilyTextSecondary,
                        fontSize = 12.sp
                    )
                }

                Switch(
                    checked = isAudioEnabled,
                    onCheckedChange = { isAudioEnabled = it },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = Color(0xFFA855F7)
                    )
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Volume Control Card (Visily Page 4)
        SectionHeader(
            title = "Volume & Levels",
            subtitle = "Active output gain"
        )

        VisilyCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Master Volume",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (isMuted || !isAudioEnabled) "Muted" else "${(volume * 100).toInt()}%",
                        color = if (isMuted || !isAudioEnabled) VisilyDanger else VisilySuccess,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { isMuted = !isMuted },
                        enabled = isAudioEnabled
                    ) {
                        Icon(
                            imageVector = if (isMuted || volume == 0f) Icons.Default.VolumeMute else Icons.Default.VolumeDown,
                            contentDescription = "Mute",
                            tint = if (isAudioEnabled) Color.White else VisilyTextMuted
                        )
                    }

                    Slider(
                        value = if (isMuted) 0f else volume,
                        onValueChange = {
                            volume = it
                            if (isMuted && it > 0f) isMuted = false
                        },
                        enabled = isAudioEnabled,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFFA855F7),
                            activeTrackColor = Color(0xFFA855F7),
                            inactiveTrackColor = VisilyCardBorder
                        ),
                        modifier = Modifier.weight(1f)
                    )

                    IconButton(
                        onClick = {
                            volume = 1f
                            isMuted = false
                        },
                        enabled = isAudioEnabled
                    ) {
                        Icon(
                            imageVector = Icons.Default.VolumeUp,
                            contentDescription = "Max Volume",
                            tint = if (isAudioEnabled) Color.White else VisilyTextMuted
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Output Device Selection
        SectionHeader(
            title = "Audio Output Route",
            subtitle = "Physical speaker target"
        )

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            AudioOutputOption(
                title = "OnePlus Quad Speakers",
                subtitle = "Built-in 6-speaker acoustic matrix (Hi-Res certified)",
                icon = Icons.Default.Speaker,
                isSelected = selectedOutputDevice == "SPEAKERS",
                onClick = { selectedOutputDevice = "SPEAKERS" }
            )

            AudioOutputOption(
                title = "Bluetooth Headphones / Speaker",
                subtitle = "Route through connected Bluetooth audio device",
                icon = Icons.Default.Bluetooth,
                isSelected = selectedOutputDevice == "BT",
                onClick = { selectedOutputDevice = "BT" }
            )

            AudioOutputOption(
                title = "Wired Headset / USB-C DAC",
                subtitle = "High-fidelity lossless playback via USB-C port",
                icon = Icons.Default.Headphones,
                isSelected = selectedOutputDevice == "WIRED",
                onClick = { selectedOutputDevice = "WIRED" }
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Audio Stream Technical Specs (From RTSP / M3 capabilities)
        SectionHeader(
            title = "Stream Specs & Codec",
            subtitle = "Miracast audio elementary stream"
        )

        VisilyCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                AudioSpecRow("Codec", "AAC (Advanced Audio Coding)")
                AudioSpecRow("Sample Rate", "48,000 Hz (48 kHz)")
                AudioSpecRow("Channels", "2.0 Stereo (L + R)")
                AudioSpecRow("Bit Depth", "16-bit Linear PCM Source")
                AudioSpecRow("Buffer Latency", "< 20 ms")
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun AudioOutputOption(
    title: String,
    subtitle: String,
    icon: ImageVector,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    VisilyCard(
        borderColor = if (isSelected) Color(0xFFA855F7) else VisilyCardBorder,
        backgroundColor = if (isSelected) VisilyCardSelected else VisilyCardBg,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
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
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isSelected) Color(0xFFA855F7).copy(alpha = 0.2f) else Color.White.copy(alpha = 0.05f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (isSelected) Color(0xFFA855F7) else VisilyTextSecondary,
                    modifier = Modifier.size(20.dp)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = subtitle,
                    color = VisilyTextSecondary,
                    fontSize = 11.sp
                )
            }

            if (isSelected) {
                StatusBadge(text = "ACTIVE", dotColor = Color(0xFFA855F7))
            }
        }
    }
}

@Composable
private fun AudioSpecRow(label: String, value: String) {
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
    name = "Audio Screen - Tablet Preview",
    showBackground = true,
    widthDp = 1000,
    heightDp = 700
)
@Composable
private fun AudioScreenPreview() {
    SecondScreenTheme {
        AudioScreen(
            rtspState = com.example.pad2display.rtsp.RtspEngineState()
        )
    }
}
