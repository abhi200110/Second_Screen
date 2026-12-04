package com.example.pad2display.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pad2display.media.DisplayScaleMode
import com.example.pad2display.media.ResolutionPreference
import com.example.pad2display.service.MirrorConnectionMode
import com.example.pad2display.ui.components.LovableLabel
import com.example.pad2display.ui.components.LovablePanel
import com.example.pad2display.ui.components.LovableSegmentedControl
import com.example.pad2display.ui.components.LovableToggle

/**
 * Settings Screen matching the Lovable UI Design System (pixel-perfect-session-bridge).
 */
@Composable
fun SettingsScreen(
    connectionMode: MirrorConnectionMode,
    resolutionPreference: ResolutionPreference = ResolutionPreference.FHD_1080P,
    scaleMode: DisplayScaleMode = DisplayScaleMode.FIT,
    keepScreenAwake: Boolean = true,
    smartDoubleClick: Boolean = true,
    doubleTapStabilizer: Boolean = true,
    longPressRightClick: Boolean = true,
    isAudioMuted: Boolean = false,
    isDeveloperModeEnabled: Boolean = true,
    onSelectResolution: (ResolutionPreference) -> Unit = {},
    onSelectScaleMode: (DisplayScaleMode) -> Unit = {},
    onToggleKeepScreenAwake: (Boolean) -> Unit = {},
    onToggleSmartDoubleClick: (Boolean) -> Unit = {},
    onToggleDoubleTapStabilizer: (Boolean) -> Unit = {},
    onToggleLongPressRightClick: (Boolean) -> Unit = {},
    onToggleAudioMuted: (Boolean) -> Unit = {},
    onToggleDeveloperMode: (Boolean) -> Unit = {},
    onOpenDeveloperScreen: () -> Unit = {},
    onClearLogs: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val selectedAudioRouting = if (isAudioMuted) "Mute" else "Speaker"

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        // Top Header
        Column(modifier = Modifier.padding(bottom = 16.dp)) {
            Text(
                text = "Settings",
                color = LovableTheme.colors.foreground,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = "Make this workspace yours.",
                color = LovableTheme.colors.muted,
                fontSize = 13.sp
            )
        }

        // Appearance Panel (Theme Mode)
        LovablePanel(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(20.dp)) {
                LovableLabel(text = "Appearance")
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Switch between day and night mode, or follow your device setting.",
                    color = LovableTheme.colors.muted,
                    fontSize = 12.sp
                )
                Spacer(modifier = Modifier.height(10.dp))
                LovableSegmentedControl(
                    options = listOf(AppThemeMode.LIGHT, AppThemeMode.DARK, AppThemeMode.SYSTEM),
                    selectedOption = ThemeState.themeMode,
                    onOptionSelected = { ThemeState.themeMode = it },
                    labelProvider = { mode ->
                        when (mode) {
                            AppThemeMode.LIGHT -> "Light"
                            AppThemeMode.DARK -> "Dark"
                            AppThemeMode.SYSTEM -> "System"
                        }
                    }
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Device Profile Panel
        LovablePanel(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(20.dp)) {
                LovableLabel(text = "Device")
                Spacer(modifier = Modifier.height(10.dp))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DeviceInfoRow(label = "Receiver name", value = "OnePlus Pad 2")
                    DeviceInfoRow(label = "Display panel", value = "11.61″ · 3000 × 2120 @ 144Hz")
                    DeviceInfoRow(label = "Processor", value = "Snapdragon 8 Gen 3")
                    DeviceInfoRow(label = "Hardware Decoder", value = "c2.qti.avc / c2.qti.hevc (Qualcomm)")
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Streaming Preferences Panel
        LovablePanel(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(20.dp)) {
                LovableLabel(text = "Preferred Resolution")
                Spacer(modifier = Modifier.height(10.dp))
                LovableSegmentedControl(
                    options = listOf(
                        ResolutionPreference.PAD2_3K_NATIVE,
                        ResolutionPreference.FHD_1080P,
                        ResolutionPreference.WUXGA_1200P,
                        ResolutionPreference.HD_720P
                    ),
                    selectedOption = resolutionPreference,
                    onOptionSelected = onSelectResolution,
                    labelProvider = { res ->
                        when (res) {
                            ResolutionPreference.PAD2_3K_NATIVE -> "3K Native (7:5)"
                            ResolutionPreference.FHD_1080P -> "1080p (16:9)"
                            ResolutionPreference.WUXGA_1200P -> "1200p (16:10)"
                            ResolutionPreference.HD_720P -> "720p"
                            else -> res.name
                        }
                    }
                )

                Spacer(modifier = Modifier.height(16.dp))

                LovableLabel(text = "Default Scaling")
                Spacer(modifier = Modifier.height(10.dp))
                LovableSegmentedControl(
                    options = listOf(DisplayScaleMode.FIT, DisplayScaleMode.FILL_CROP, DisplayScaleMode.STRETCH),
                    selectedOption = scaleMode,
                    onOptionSelected = onSelectScaleMode,
                    labelProvider = { mode ->
                        when (mode) {
                            DisplayScaleMode.FIT -> "Fit (Aspect)"
                            DisplayScaleMode.FILL_CROP -> "Fill (Zero Bars)"
                            DisplayScaleMode.STRETCH -> "Stretch"
                        }
                    }
                )

                Spacer(modifier = Modifier.height(16.dp))

                LovableLabel(text = "Audio Routing")
                Spacer(modifier = Modifier.height(10.dp))
                LovableSegmentedControl(
                    options = listOf("Speaker", "Mute"),
                    selectedOption = selectedAudioRouting,
                    onOptionSelected = { onToggleAudioMuted(it == "Mute") }
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Behaviour & Touch Ergonomics Panel
        LovablePanel(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(20.dp)) {
                LovableLabel(text = "Behaviour & Ergonomics")
                Spacer(modifier = Modifier.height(10.dp))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LovableToggle(
                        label = "Keep screen awake while streaming",
                        checked = keepScreenAwake,
                        onCheckedChange = onToggleKeepScreenAwake
                    )
                    LovableToggle(
                        label = "Smart Double-Click (Tap to open Windows apps)",
                        checked = smartDoubleClick,
                        onCheckedChange = onToggleSmartDoubleClick
                    )
                    LovableToggle(
                        label = "Coordinate stabilization (Anti-finger-jitter)",
                        checked = doubleTapStabilizer,
                        onCheckedChange = onToggleDoubleTapStabilizer
                    )
                    LovableToggle(
                        label = "Long-Press right click (Windows context menu)",
                        checked = longPressRightClick,
                        onCheckedChange = onToggleLongPressRightClick
                    )
                    LovableToggle(
                        label = "Show developer diagnostics tab",
                        checked = isDeveloperModeEnabled,
                        onCheckedChange = onToggleDeveloperMode
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceInfoRow(label: String, value: String) {
    Surface(
        color = LovableTheme.colors.panel2,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, LovableTheme.colors.line),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                color = LovableTheme.colors.foreground,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = value,
                color = LovableTheme.colors.muted,
                fontSize = 12.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}
