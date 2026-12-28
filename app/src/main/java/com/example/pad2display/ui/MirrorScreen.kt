package com.example.pad2display.ui

import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.pad2display.R
import com.example.pad2display.media.DisplayScaleMode
import com.example.pad2display.media.VideoFormatInfo
import com.example.pad2display.service.ConnectionState
import com.example.pad2display.ui.components.LovablePanel
import com.example.pad2display.ui.components.LovableStatusDot
import com.example.pad2display.ui.components.dimensionsLabel
import kotlinx.coroutines.delay

/**
 * Dedicated Mirror Tab Screen matching the Lovable UI Design System (pixel-perfect-session-bridge).
 */
@Composable
fun MirrorScreen(
    connectionState: ConnectionState,
    videoFormat: VideoFormatInfo?,
    scaleMode: DisplayScaleMode,
    modifier: Modifier = Modifier,
    streamFps: Int = 60,
    onAttachSurface: (Surface) -> Unit = {},
    onDetachSurface: () -> Unit = {},
    onSelectScaleMode: (DisplayScaleMode) -> Unit = {},
    onOpenFullscreen: () -> Unit = {},
    onDisconnect: () -> Unit = {},
    onNavigateTab: (NavTab) -> Unit = {}
) {
    val isStreaming = connectionState == ConnectionState.STREAMING
    var showControls by remember { mutableStateOf(false) }

    // Auto-hide controls overlay after 4 seconds of inactivity
    LaunchedEffect(showControls) {
        if (showControls) {
            delay(4000)
            showControls = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp)
    ) {
        // Top Header
        Column(modifier = Modifier.padding(bottom = 16.dp)) {
            Text(
                text = stringResource(R.string.nav_mirror),
                color = LovableTheme.colors.foreground,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.mirror_subtitle),
                color = LovableTheme.colors.muted,
                fontSize = 13.sp
            )
        }

        if (!isStreaming) {
            // Empty State
            LovablePanel(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(24.dp)) {
                    Text(
                        text = stringResource(R.string.mirror_empty_title),
                        color = LovableTheme.colors.foreground,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.mirror_empty_desc),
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
            val currentAttachSurface by rememberUpdatedState(onAttachSurface)
            val currentDetachSurface by rememberUpdatedState(onDetachSurface)

            // Live Mirrored Display Container honoring active DisplayScaleMode
            BoxWithConstraints(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 10f)
                    .clip(RoundedCornerShape(10.dp))
                    .clipToBounds()
                    .background(Color.Black)
                    .border(1.dp, LovableTheme.colors.line, RoundedCornerShape(10.dp))
                    .clickable { showControls = !showControls }
            ) {
                val videoAspect = videoFormat?.aspectRatio ?: (16f / 9f)
                val containerAspect = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else 1.6f
                val previewModifier = when (scaleMode) {
                    DisplayScaleMode.FIT -> {
                        if (videoAspect > containerAspect) {
                            Modifier.fillMaxWidth().aspectRatio(videoAspect)
                        } else {
                            Modifier.fillMaxHeight().aspectRatio(videoAspect)
                        }
                    }
                    DisplayScaleMode.FILL_CROP -> {
                        if (videoAspect > containerAspect) {
                            Modifier.wrapContentWidth(unbounded = true).fillMaxHeight().aspectRatio(videoAspect)
                        } else {
                            Modifier.wrapContentHeight(unbounded = true).fillMaxWidth().aspectRatio(videoAspect)
                        }
                    }
                    DisplayScaleMode.STRETCH -> Modifier.fillMaxSize()
                }

                // Live Video Surface View
                AndroidView(
                    factory = { ctx ->
                        SurfaceView(ctx).apply {
                            holder.addCallback(object : SurfaceHolder.Callback {
                                override fun surfaceCreated(holder: SurfaceHolder) {
                                    currentAttachSurface(holder.surface)
                                }
                                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                                    if (holder.surface.isValid) {
                                        currentAttachSurface(holder.surface)
                                    }
                                }
                                override fun surfaceDestroyed(holder: SurfaceHolder) {
                                    currentDetachSurface()
                                }
                            })
                        }
                    },
                    modifier = previewModifier
                )

                // Top Persistent Telemetry Bar
                Surface(
                    color = Color.Black.copy(alpha = 0.75f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LovableStatusDot(live = true, small = true)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.mirror_badge_mirroring),
                                color = LovableTheme.colors.primary,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.2.sp
                            )
                        }

                        Text(
                            text = "${videoFormat?.dimensionsLabel ?: stringResource(R.string.mirror_waiting_video)} · $streamFps FPS",
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }

                // Bottom Tap-to-Reveal Floating Controls Overlay
                if (showControls) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.85f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Scale Mode Pill (Click to cycle)
                            Surface(
                                color = LovableTheme.colors.panel2,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, LovableTheme.colors.line),
                                modifier = Modifier.clickable {
                                    val next = when (scaleMode) {
                                        DisplayScaleMode.FIT -> DisplayScaleMode.FILL_CROP
                                        DisplayScaleMode.FILL_CROP -> DisplayScaleMode.STRETCH
                                        DisplayScaleMode.STRETCH -> DisplayScaleMode.FIT
                                    }
                                    onSelectScaleMode(next)
                                }
                            ) {
                                Text(
                                    text = scaleMode.name,
                                    color = LovableTheme.colors.foreground,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            // Controls (Go to Session)
                            Surface(
                                color = LovableTheme.colors.panel2,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, LovableTheme.colors.line),
                                modifier = Modifier.clickable { onNavigateTab(NavTab.SESSION) }
                            ) {
                                Text(
                                    text = stringResource(R.string.mirror_btn_controls),
                                    color = LovableTheme.colors.foreground,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            // Diagnostics
                            Surface(
                                color = LovableTheme.colors.panel2,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, LovableTheme.colors.line),
                                modifier = Modifier.clickable { onNavigateTab(NavTab.DIAGNOSTICS) }
                            ) {
                                Text(
                                    text = stringResource(R.string.mirror_btn_diagnostics),
                                    color = LovableTheme.colors.foreground,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            // Fullscreen Button
                            Surface(
                                color = LovableTheme.colors.primary,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.clickable { onOpenFullscreen() }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Fullscreen,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = stringResource(R.string.mirror_btn_fullscreen),
                                        color = Color.White,
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            // Disconnect
                            Surface(
                                color = LovableTheme.colors.dangerBg,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, LovableTheme.colors.danger.copy(alpha = 0.4f)),
                                modifier = Modifier.clickable { onDisconnect() }
                            ) {
                                Text(
                                    text = stringResource(R.string.mirror_btn_disconnect),
                                    color = LovableTheme.colors.danger,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
