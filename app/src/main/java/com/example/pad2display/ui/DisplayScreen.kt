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
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ScreenSearchDesktop
import androidx.compose.material.icons.filled.StayCurrentLandscape
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pad2display.media.DisplayScaleMode
import com.example.pad2display.media.ResolutionPreference
import com.example.pad2display.media.VideoFormatInfo
import com.example.pad2display.ui.components.SectionHeader
import com.example.pad2display.ui.components.StatusBadge
import com.example.pad2display.ui.components.VisilyCard

@Composable
fun DisplayScreen(
    videoFormat: VideoFormatInfo?,
    resolutionPreference: ResolutionPreference,
    scaleMode: DisplayScaleMode,
    onSelectScaleMode: (DisplayScaleMode) -> Unit,
    onSelectResolution: (ResolutionPreference) -> Unit,
    onRequestKeyframe: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        // Section Header
        SectionHeader(
            title = "Display Configuration",
            subtitle = "Aspect ratio, scaling & resolution"
        )

        // Active Tablet Display Info Banner
        VisilyCard(
            modifier = Modifier.fillMaxWidth()
        ) {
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
                        .background(VisilyPrimary.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Tv,
                        contentDescription = null,
                        tint = VisilyPrimaryLight,
                        modifier = Modifier.size(24.dp)
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "OnePlus Pad 2 Panel",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "3000 × 2120 • 7:5 Aspect Ratio • Up to 144Hz",
                        color = VisilyTextSecondary,
                        fontSize = 12.sp
                    )
                }

                if (videoFormat != null) {
                    StatusBadge(
                        text = "${videoFormat.width}×${videoFormat.height}",
                        dotColor = VisilySuccess,
                        containerColor = VisilySuccess.copy(alpha = 0.12f)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Scaling Modes (Page 3 in Visily PDF)
        SectionHeader(
            title = "Scaling Mode",
            subtitle = "How video adapts to the tablet's 7:5 screen"
        )

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ScalingModeOption(
                title = "Fit (Letterbox)",
                description = "Preserves exact aspect ratio of Windows PC with black bars if needed.",
                icon = Icons.Default.FitScreen,
                isSelected = scaleMode == DisplayScaleMode.FIT,
                onClick = { onSelectScaleMode(DisplayScaleMode.FIT) }
            )

            ScalingModeOption(
                title = "Fill / Crop (Zero Bars)",
                description = "Crops slight margins to completely fill the tablet's 3000×2120 screen edge-to-edge.",
                icon = Icons.Default.CropFree,
                isSelected = scaleMode == DisplayScaleMode.FILL_CROP,
                onClick = { onSelectScaleMode(DisplayScaleMode.FILL_CROP) }
            )

            ScalingModeOption(
                title = "Stretch",
                description = "Stretches the incoming video to fit the screen without cropping or letterbox.",
                icon = Icons.Default.AspectRatio,
                isSelected = scaleMode == DisplayScaleMode.STRETCH,
                onClick = { onSelectScaleMode(DisplayScaleMode.STRETCH) }
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Target Resolution Preferences (WFD M3 Capability Negotiation)
        SectionHeader(
            title = "Negotiated Resolution",
            subtitle = "Advertised to Windows Miracast Source"
        )

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ResolutionOption(
                preset = ResolutionPreference.PAD2_3K_NATIVE,
                isSelected = resolutionPreference == ResolutionPreference.PAD2_3K_NATIVE,
                onClick = { onSelectResolution(ResolutionPreference.PAD2_3K_NATIVE) }
            )

            ResolutionOption(
                preset = ResolutionPreference.FHD_1080P,
                isSelected = resolutionPreference == ResolutionPreference.FHD_1080P,
                onClick = { onSelectResolution(ResolutionPreference.FHD_1080P) }
            )

            ResolutionOption(
                preset = ResolutionPreference.WUXGA_1200P,
                isSelected = resolutionPreference == ResolutionPreference.WUXGA_1200P,
                onClick = { onSelectResolution(ResolutionPreference.WUXGA_1200P) }
            )

            ResolutionOption(
                preset = ResolutionPreference.HD_720P,
                isSelected = resolutionPreference == ResolutionPreference.HD_720P,
                onClick = { onSelectResolution(ResolutionPreference.HD_720P) }
            )

            ResolutionOption(
                preset = ResolutionPreference.AUTO_MULTI,
                isSelected = resolutionPreference == ResolutionPreference.AUTO_MULTI,
                onClick = { onSelectResolution(ResolutionPreference.AUTO_MULTI) }
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        // Stream Recovery & Diagnostics Action
        SectionHeader(
            title = "Stream Maintenance",
            subtitle = "Video decoder & hardware pipeline"
        )

        VisilyCard(
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Instant Keyframe Refresh (IDR)", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("Requests a fresh I-frame from Windows if stream shows visual artifacts.", color = VisilyTextSecondary, fontSize = 12.sp)
                    }
                    Button(
                        onClick = onRequestKeyframe,
                        colors = ButtonDefaults.buttonColors(containerColor = VisilyPrimary),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Refresh", fontSize = 12.sp)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun ScalingModeOption(
    title: String,
    description: String,
    icon: ImageVector,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    VisilyCard(
        borderColor = if (isSelected) VisilyPrimary else VisilyCardBorder,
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
                    .background(if (isSelected) VisilyPrimary.copy(alpha = 0.2f) else Color.White.copy(alpha = 0.05f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (isSelected) VisilyPrimaryLight else VisilyTextSecondary,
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
                    text = description,
                    color = VisilyTextSecondary,
                    fontSize = 12.sp
                )
            }

            if (isSelected) {
                StatusBadge(text = "ACTIVE", dotColor = VisilySuccess)
            }
        }
    }
}

@Composable
private fun ResolutionOption(
    preset: ResolutionPreference,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    VisilyCard(
        borderColor = if (isSelected) VisilyPrimary else VisilyCardBorder,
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
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = preset.title,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (preset == ResolutionPreference.PAD2_3K_NATIVE) {
                        Spacer(modifier = Modifier.width(8.dp))
                        StatusBadge(text = "RECOMMENDED", dotColor = Color(0xFFA855F7))
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = preset.subtitle,
                    color = VisilyTextSecondary,
                    fontSize = 11.sp
                )
            }

            if (isSelected) {
                StatusBadge(text = "SELECTED", dotColor = VisilySuccess)
            }
        }
    }
}

@androidx.compose.ui.tooling.preview.Preview(
    name = "Display Screen - Tablet Preview",
    showBackground = true,
    widthDp = 1000,
    heightDp = 700
)
@Composable
private fun DisplayScreenPreview() {
    SecondScreenTheme {
        DisplayScreen(
            videoFormat = VideoFormatInfo(2736, 1824),
            resolutionPreference = ResolutionPreference.PAD2_3K_NATIVE,
            scaleMode = DisplayScaleMode.FIT,
            onSelectScaleMode = {},
            onSelectResolution = {},
            onRequestKeyframe = {}
        )
    }
}
