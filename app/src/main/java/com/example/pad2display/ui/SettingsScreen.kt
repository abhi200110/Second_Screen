package com.example.pad2display.ui

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pad2display.R
import com.example.pad2display.media.DisplayScaleMode
import com.example.pad2display.media.LatencyProfile
import com.example.pad2display.media.ResolutionPreference
import com.example.pad2display.ui.components.LovableLabel
import com.example.pad2display.ui.components.LovablePanel
import com.example.pad2display.ui.components.LovableSegmentedControl
import com.example.pad2display.ui.components.LovableToggle

/**
 * Settings Screen matching the Lovable UI Design System (pixel-perfect-session-bridge).
 */
@Composable
fun SettingsScreen(
    modifier: Modifier = Modifier,
    resolutionPreference: ResolutionPreference = ResolutionPreference.FHD_1080P,
    latencyProfile: LatencyProfile = LatencyProfile.BALANCED,
    scaleMode: DisplayScaleMode = DisplayScaleMode.FIT,
    keepScreenAwake: Boolean = true,
    smartDoubleClick: Boolean = true,
    doubleTapStabilizer: Boolean = true,
    longPressRightClick: Boolean = true,
    isAudioMuted: Boolean = false,
    isDeveloperModeEnabled: Boolean = true,
    onSelectResolution: (ResolutionPreference) -> Unit = {},
    onSelectLatencyProfile: (LatencyProfile) -> Unit = {},
    onSelectScaleMode: (DisplayScaleMode) -> Unit = {},
    onToggleKeepScreenAwake: (Boolean) -> Unit = {},
    onToggleSmartDoubleClick: (Boolean) -> Unit = {},
    onToggleDoubleTapStabilizer: (Boolean) -> Unit = {},
    onToggleLongPressRightClick: (Boolean) -> Unit = {},
    onToggleAudioMuted: (Boolean) -> Unit = {},
    onToggleDeveloperMode: (Boolean) -> Unit = {}
) {
    val speakerLabel = stringResource(R.string.audio_speaker)
    val muteLabel = stringResource(R.string.audio_mute)
    val selectedAudioRouting = if (isAudioMuted) muteLabel else speakerLabel

    BoxWithConstraints(
        modifier = modifier.fillMaxSize()
    ) {
        val isWide = maxWidth >= 700.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp)
        ) {
            // Top Header
            Column(modifier = Modifier.padding(bottom = 16.dp)) {
                Text(
                    text = stringResource(R.string.nav_settings),
                    color = LovableTheme.colors.foreground,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.4).sp
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.settings_subtitle),
                    color = LovableTheme.colors.muted,
                    fontSize = 13.sp
                )
            }

            if (isWide) {
                // Row 1: Appearance + Device (2-column grid matching .mockup md:grid-cols-2)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    SettingsAppearancePanel(modifier = Modifier.weight(1f))
                    SettingsDevicePanel(modifier = Modifier.weight(1f))
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Row 2: Streaming Preferences + Behaviour & Ergonomics
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    SettingsStreamingPanel(
                        resolutionPreference = resolutionPreference,
                        latencyProfile = latencyProfile,
                        scaleMode = scaleMode,
                        selectedAudioRouting = selectedAudioRouting,
                        onSelectResolution = onSelectResolution,
                        onSelectLatencyProfile = onSelectLatencyProfile,
                        onSelectScaleMode = onSelectScaleMode,
                        onToggleAudioMuted = onToggleAudioMuted,
                        modifier = Modifier.weight(1f)
                    )
                    SettingsBehaviourPanel(
                        keepScreenAwake = keepScreenAwake,
                        smartDoubleClick = smartDoubleClick,
                        doubleTapStabilizer = doubleTapStabilizer,
                        longPressRightClick = longPressRightClick,
                        isDeveloperModeEnabled = isDeveloperModeEnabled,
                        onToggleKeepScreenAwake = onToggleKeepScreenAwake,
                        onToggleSmartDoubleClick = onToggleSmartDoubleClick,
                        onToggleDoubleTapStabilizer = onToggleDoubleTapStabilizer,
                        onToggleLongPressRightClick = onToggleLongPressRightClick,
                        onToggleDeveloperMode = onToggleDeveloperMode,
                        modifier = Modifier.weight(1f)
                    )
                }
            } else {
                SettingsAppearancePanel(modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(14.dp))
                SettingsDevicePanel(modifier = Modifier.fillMaxWidth())
                Spacer(modifier = Modifier.height(14.dp))
                SettingsStreamingPanel(
                    resolutionPreference = resolutionPreference,
                    latencyProfile = latencyProfile,
                    scaleMode = scaleMode,
                    selectedAudioRouting = selectedAudioRouting,
                    onSelectResolution = onSelectResolution,
                    onSelectLatencyProfile = onSelectLatencyProfile,
                    onSelectScaleMode = onSelectScaleMode,
                    onToggleAudioMuted = onToggleAudioMuted,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(14.dp))
                SettingsBehaviourPanel(
                    keepScreenAwake = keepScreenAwake,
                    smartDoubleClick = smartDoubleClick,
                    doubleTapStabilizer = doubleTapStabilizer,
                    longPressRightClick = longPressRightClick,
                    isDeveloperModeEnabled = isDeveloperModeEnabled,
                    onToggleKeepScreenAwake = onToggleKeepScreenAwake,
                    onToggleSmartDoubleClick = onToggleSmartDoubleClick,
                    onToggleDoubleTapStabilizer = onToggleDoubleTapStabilizer,
                    onToggleLongPressRightClick = onToggleLongPressRightClick,
                    onToggleDeveloperMode = onToggleDeveloperMode,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun SettingsAppearancePanel(modifier: Modifier = Modifier) {
    LovablePanel(modifier = modifier) {
        Column(modifier = Modifier.padding(20.dp)) {
            LovableLabel(text = stringResource(R.string.settings_appearance_title))
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.settings_appearance_desc),
                color = LovableTheme.colors.muted,
                fontSize = 12.sp
            )
            Spacer(modifier = Modifier.height(10.dp))
            val context = LocalContext.current
            val lightLabel = stringResource(R.string.settings_theme_light)
            val darkLabel = stringResource(R.string.settings_theme_dark)
            val systemLabel = stringResource(R.string.settings_theme_system)
            LovableSegmentedControl(
                options = listOf(AppThemeMode.LIGHT, AppThemeMode.DARK, AppThemeMode.SYSTEM),
                selectedOption = ThemeState.themeMode,
                onOptionSelected = { ThemeState.updateThemeMode(it, context) },
                labelProvider = { mode ->
                    when (mode) {
                        AppThemeMode.LIGHT -> lightLabel
                        AppThemeMode.DARK -> darkLabel
                        AppThemeMode.SYSTEM -> systemLabel
                    }
                }
            )
        }
    }
}

@Composable
private fun SettingsDevicePanel(modifier: Modifier = Modifier) {
    LovablePanel(modifier = modifier) {
        Column(modifier = Modifier.padding(20.dp)) {
            LovableLabel(text = stringResource(R.string.settings_device_title))
            Spacer(modifier = Modifier.height(10.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DeviceInfoRow(label = stringResource(R.string.settings_device_model), value = "${Build.MANUFACTURER} ${Build.MODEL}")
                DeviceInfoRow(label = stringResource(R.string.settings_device_os), value = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                DeviceInfoRow(label = stringResource(R.string.settings_device_decoder), value = stringResource(R.string.settings_device_decoder_value))
            }
        }
    }
}

@Composable
private fun SettingsStreamingPanel(
    resolutionPreference: ResolutionPreference,
    latencyProfile: LatencyProfile,
    scaleMode: DisplayScaleMode,
    selectedAudioRouting: String,
    onSelectResolution: (ResolutionPreference) -> Unit,
    onSelectLatencyProfile: (LatencyProfile) -> Unit,
    onSelectScaleMode: (DisplayScaleMode) -> Unit,
    onToggleAudioMuted: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    LovablePanel(modifier = modifier) {
        Column(modifier = Modifier.padding(20.dp)) {
            LovableLabel(text = stringResource(R.string.settings_resolution_title))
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

            LovableLabel(text = stringResource(R.string.settings_latency_title))
            Spacer(modifier = Modifier.height(10.dp))
            LovableSegmentedControl(
                options = listOf(
                    LatencyProfile.ULTRA_LOW_LATENCY,
                    LatencyProfile.BALANCED,
                    LatencyProfile.QUALITY
                ),
                selectedOption = latencyProfile,
                onOptionSelected = onSelectLatencyProfile,
                labelProvider = { it.shortLabel }
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = latencyProfile.description,
                color = LovableTheme.colors.muted,
                fontSize = 11.sp
            )

            Spacer(modifier = Modifier.height(16.dp))

            val fitLabel = stringResource(R.string.scale_fit)
            val fillLabel = stringResource(R.string.scale_fill)
            val stretchLabel = stringResource(R.string.scale_stretch)
            val speakerLabel = stringResource(R.string.audio_speaker)
            val muteLabel = stringResource(R.string.audio_mute)
            LovableLabel(text = stringResource(R.string.settings_scaling_title))
            Spacer(modifier = Modifier.height(10.dp))
            LovableSegmentedControl(
                options = listOf(DisplayScaleMode.FIT, DisplayScaleMode.FILL_CROP, DisplayScaleMode.STRETCH),
                selectedOption = scaleMode,
                onOptionSelected = onSelectScaleMode,
                labelProvider = { mode ->
                    when (mode) {
                        DisplayScaleMode.FIT -> fitLabel
                        DisplayScaleMode.FILL_CROP -> fillLabel
                        DisplayScaleMode.STRETCH -> stretchLabel
                    }
                }
            )

            Spacer(modifier = Modifier.height(16.dp))

            LovableLabel(text = stringResource(R.string.session_audio_routing))
            Spacer(modifier = Modifier.height(10.dp))
            LovableSegmentedControl(
                options = listOf(speakerLabel, muteLabel),
                selectedOption = selectedAudioRouting,
                onOptionSelected = { onToggleAudioMuted(it == muteLabel) }
            )
        }
    }
}

@Composable
private fun SettingsBehaviourPanel(
    keepScreenAwake: Boolean,
    smartDoubleClick: Boolean,
    doubleTapStabilizer: Boolean,
    longPressRightClick: Boolean,
    isDeveloperModeEnabled: Boolean,
    onToggleKeepScreenAwake: (Boolean) -> Unit,
    onToggleSmartDoubleClick: (Boolean) -> Unit,
    onToggleDoubleTapStabilizer: (Boolean) -> Unit,
    onToggleLongPressRightClick: (Boolean) -> Unit,
    onToggleDeveloperMode: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    LovablePanel(modifier = modifier) {
        Column(modifier = Modifier.padding(20.dp)) {
            LovableLabel(text = stringResource(R.string.settings_behaviour_title))
            Spacer(modifier = Modifier.height(10.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LovableToggle(
                    label = stringResource(R.string.settings_toggle_awake),
                    checked = keepScreenAwake,
                    onCheckedChange = onToggleKeepScreenAwake
                )
                LovableToggle(
                    label = stringResource(R.string.settings_toggle_smart_double),
                    checked = smartDoubleClick,
                    onCheckedChange = onToggleSmartDoubleClick
                )
                LovableToggle(
                    label = stringResource(R.string.settings_toggle_stabilizer),
                    checked = doubleTapStabilizer,
                    onCheckedChange = onToggleDoubleTapStabilizer
                )
                LovableToggle(
                    label = stringResource(R.string.settings_toggle_long_press),
                    checked = longPressRightClick,
                    onCheckedChange = onToggleLongPressRightClick
                )
                LovableToggle(
                    label = stringResource(R.string.settings_toggle_developer),
                    checked = isDeveloperModeEnabled,
                    onCheckedChange = onToggleDeveloperMode
                )
            }
        }
    }
}

@Composable
private fun DeviceInfoRow(label: String, value: String) {
    Surface(
        color = LovableTheme.colors.panel2,
        shape = RoundedCornerShape(8.dp),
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
