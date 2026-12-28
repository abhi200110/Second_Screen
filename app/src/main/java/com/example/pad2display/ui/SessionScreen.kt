package com.example.pad2display.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.outlined.Home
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pad2display.R
import com.example.pad2display.media.DisplayScaleMode
import com.example.pad2display.media.ResolutionPreference
import com.example.pad2display.media.RtpReceiverStats
import com.example.pad2display.media.VideoFormatInfo
import com.example.pad2display.rtsp.RtspEngineState
import com.example.pad2display.service.ConnectionState
import com.example.pad2display.service.MirrorConnectionMode
import com.example.pad2display.ui.components.LovableBadge
import com.example.pad2display.ui.components.LovableLabel
import com.example.pad2display.ui.components.LovablePanel
import com.example.pad2display.ui.components.LovableSegmentedControl
import com.example.pad2display.ui.components.LovableStatusDot
import com.example.pad2display.ui.components.LovableToggle
import com.example.pad2display.ui.components.dimensionsLabel

/**
 * Session Screen matching the Lovable UI Design System with Real Live Controls.
 */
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
    onOpenFullscreen: () -> Unit,
    onDisconnect: () -> Unit,
    onNavigateTab: (NavTab) -> Unit,
    modifier: Modifier = Modifier,
    isAudioMuted: Boolean = false,
    audioCodecInfo: String = "Inactive",
    onToggleAudioMute: (Boolean) -> Unit = {},
    streamFps: Int = 60,
    keepScreenAwake: Boolean = true,
    onToggleKeepScreenAwake: (Boolean) -> Unit = {},
    onSelectScaleMode: (DisplayScaleMode) -> Unit = {},
    onToggleTouch: () -> Unit = {}
) {
    val isStreaming = connectionState == ConnectionState.STREAMING
    val sourceHost = if (rtspState.remoteAddress != "None") rtspState.remoteAddress else "Windows PC"

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        // Top Header
        Column(modifier = Modifier.padding(bottom = 16.dp)) {
            Text(
                text = stringResource(R.string.nav_session),
                color = LovableTheme.colors.foreground,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.session_subtitle),
                color = LovableTheme.colors.muted,
                fontSize = 13.sp
            )
        }

        if (!isStreaming) {
            // Empty State Panel
            LovablePanel(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(24.dp)) {
                    Text(
                        text = stringResource(R.string.session_empty_title),
                        color = LovableTheme.colors.foreground,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.session_empty_desc),
                        color = LovableTheme.colors.muted,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Spacer(modifier = Modifier.height(18.dp))
                    Button(
                        onClick = { onNavigateTab(NavTab.OVERVIEW) },
                        colors = ButtonDefaults.buttonColors(containerColor = LovableTheme.colors.primary),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Home,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.action_find_pc), color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        } else {
            // Active Session Controls Panel
            LovablePanel(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(20.dp)) {
                    // Device Header & Live Status Badge
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LovableStatusDot(live = true, small = false)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = sourceHost,
                                color = LovableTheme.colors.foreground,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Surface(
                            color = LovableTheme.colors.accentBg,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, LovableTheme.colors.accent.copy(alpha = 0.3f))
                        ) {
                            Text(
                                text = stringResource(R.string.status_connected_upper),
                                color = LovableTheme.colors.accent,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    // 2 Large Metric Cards (Resolution & Frame Rate)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            color = LovableTheme.colors.panel2,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, LovableTheme.colors.line),
                            modifier = Modifier.weight(1f)
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                LovableLabel(text = stringResource(R.string.session_resolution))
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = videoFormat?.dimensionsLabel ?: resolutionPreference.title,
                                    color = LovableTheme.colors.foreground,
                                    fontSize = 20.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        Surface(
                            color = LovableTheme.colors.panel2,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, LovableTheme.colors.line),
                            modifier = Modifier.weight(1f)
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                LovableLabel(text = stringResource(R.string.session_frame_rate))
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(verticalAlignment = Alignment.Bottom) {
                                    Text(
                                        text = "$streamFps",
                                        color = LovableTheme.colors.foreground,
                                        fontSize = 20.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "FPS",
                                        color = LovableTheme.colors.muted,
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                        modifier = Modifier.padding(bottom = 2.dp)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    // Display Scaling Segmented Control
                    val fitLabel = stringResource(R.string.scale_fit)
                    val fillLabel = stringResource(R.string.scale_fill)
                    val stretchLabel = stringResource(R.string.scale_stretch)
                    LovableLabel(text = stringResource(R.string.session_display_scaling))
                    Spacer(modifier = Modifier.height(6.dp))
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

                    // Audio Routing Segmented Control
                    val speakerLabel = stringResource(R.string.audio_speaker)
                    val muteLabel = stringResource(R.string.audio_mute)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LovableLabel(text = stringResource(R.string.session_audio_routing))
                        LovableBadge(text = if (isStreaming) audioCodecInfo else stringResource(R.string.session_audio_ready))
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    LovableSegmentedControl(
                        options = listOf(speakerLabel, muteLabel),
                        selectedOption = if (isAudioMuted) muteLabel else speakerLabel,
                        onOptionSelected = { mode ->
                            onToggleAudioMute(mode == muteLabel)
                        }
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    // Input Mode Segmented Control
                    val touchStylusLabel = stringResource(R.string.session_input_touch_stylus)
                    val viewOnlyLabel = stringResource(R.string.session_input_view_only)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LovableLabel(text = stringResource(R.string.session_input_mode))
                        LovableBadge(text = if (isTouchEnabled) stringResource(R.string.session_input_hidc) else viewOnlyLabel)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    LovableSegmentedControl(
                        options = listOf(touchStylusLabel, viewOnlyLabel),
                        selectedOption = if (isTouchEnabled) touchStylusLabel else viewOnlyLabel,
                        onOptionSelected = { mode ->
                            val wantTouch = mode == touchStylusLabel
                            if (wantTouch != isTouchEnabled) onToggleTouch()
                        }
                    )

                    Spacer(modifier = Modifier.height(18.dp))

                    // Real Action Toggles (Keep Screen Awake & Multi-Touch UIBC)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        LovableToggle(
                            label = stringResource(R.string.session_keep_awake),
                            checked = keepScreenAwake,
                            onCheckedChange = onToggleKeepScreenAwake,
                            modifier = Modifier.weight(1f)
                        )

                        LovableToggle(
                            label = stringResource(R.string.session_multitouch_uibc),
                            checked = isTouchEnabled,
                            onCheckedChange = { onToggleTouch() },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    // Telemetry Readout (Session uptime & bitrate)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "session active · MPEG-TS / H.264",
                            color = LovableTheme.colors.muted,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = if (rtpStats.packetsLost > 0) {
                                "${rtpStats.bitrateMbps} Mbps · ${rtpStats.packetsReceived} pkts · ${rtpStats.packetsLost} lost"
                            } else {
                                "${rtpStats.bitrateMbps} Mbps · ${rtpStats.packetsReceived} pkts"
                            },
                            color = if (rtpStats.packetsLost > 0) LovableTheme.colors.warn else LovableTheme.colors.muted,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    // Primary Actions: Enter Fullscreen & Disconnect
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = onOpenFullscreen,
                            colors = ButtonDefaults.buttonColors(containerColor = LovableTheme.colors.primary),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Fullscreen,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.session_enter_fullscreen),
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        OutlinedButton(
                            onClick = onDisconnect,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, LovableTheme.colors.danger.copy(alpha = 0.5f)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = LovableTheme.colors.danger
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.LinkOff,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.action_disconnect),
                                color = LovableTheme.colors.danger,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}
