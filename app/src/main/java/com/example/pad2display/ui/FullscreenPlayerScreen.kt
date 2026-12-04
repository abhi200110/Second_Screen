package com.example.pad2display.ui

import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.pad2display.media.DisplayScaleMode
import com.example.pad2display.media.ResolutionPreference
import com.example.pad2display.media.RtpReceiverStats
import com.example.pad2display.media.VideoFormatInfo
import com.example.pad2display.rtsp.RtspEngineState
import com.example.pad2display.uibc.GenericInputType
import com.example.pad2display.uibc.TouchPointer
import com.example.pad2display.uibc.UibcCoordinateTransformer
import com.example.pad2display.uibc.UibcManager
import com.example.pad2display.ui.components.StatusBadge
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import com.example.pad2display.uibc.UibcState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

@Composable
fun FullscreenPlayerScreen(
    videoFormat: VideoFormatInfo?,
    rtpStats: RtpReceiverStats,
    rtspState: RtspEngineState,
    selectedResolution: ResolutionPreference,
    uibcManager: UibcManager?,
    isTouchEnabled: Boolean,
    isAudioMuted: Boolean = false,
    onToggleAudioMute: () -> Unit = {},
    scaleMode: DisplayScaleMode,
    streamFps: Int = 60,
    onSelectScaleMode: (DisplayScaleMode) -> Unit,
    onToggleTouch: () -> Unit,
    onAttachSurface: (Surface) -> Unit,
    onDetachSurface: () -> Unit,
    onResolutionChanged: (ResolutionPreference) -> Unit,
    onRequestKeyframe: () -> Unit,
    onBack: () -> Unit,
    onDisconnect: () -> Unit
) {
    var showControls by remember { mutableStateOf(false) }
    var showResMenu by remember { mutableStateOf(false) }

    BackHandler(onBack = onBack)

    val coroutineScope = rememberCoroutineScope()
    val uibcState by (uibcManager?.state ?: remember { MutableStateFlow(UibcState()) }).collectAsState()

    // Auto-hide controls overlay after 3.5 seconds of inactivity
    LaunchedEffect(showControls) {
        if (showControls) {
            delay(3500)
            showControls = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            val videoAspect = videoFormat?.aspectRatio
                ?: (selectedResolution.nominalWidth.toFloat() / selectedResolution.nominalHeight.toFloat())
            val screenAspect = maxWidth.value / maxHeight.value

            val surfaceModifier = when (scaleMode) {
                DisplayScaleMode.FIT -> {
                    if (videoAspect > screenAspect) {
                        Modifier.fillMaxWidth().aspectRatio(videoAspect)
                    } else {
                        Modifier.fillMaxHeight().aspectRatio(videoAspect)
                    }
                }
                DisplayScaleMode.FILL_CROP -> {
                    if (videoAspect > screenAspect) {
                        Modifier.wrapContentWidth(unbounded = true).fillMaxHeight().aspectRatio(videoAspect)
                    } else {
                        Modifier.wrapContentWidth(unbounded = true).fillMaxWidth().aspectRatio(videoAspect)
                    }
                }
                DisplayScaleMode.STRETCH -> {
                    Modifier.fillMaxSize()
                }
            }

            AndroidView(
                modifier = surfaceModifier,
                factory = { context ->
                    object : SurfaceView(context) {
                        override fun performClick(): Boolean {
                            super.performClick()
                            return true
                        }
                    }.apply {
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) {
                                onAttachSurface(holder.surface)
                            }

                            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                                if (holder.surface.isValid) {
                                    onAttachSurface(holder.surface)
                                }
                            }

                            override fun surfaceDestroyed(holder: SurfaceHolder) {
                                onDetachSurface()
                            }
                        })

                        // UIBC Gesture & Precision Click State
                        var downTime = 0L
                        var downX = 0f
                        var downY = 0f
                        var isDragging = false
                        var lastTapTime = 0L
                        var lastTapNx = 0
                        var lastTapNy = 0
                        var longPressJob: kotlinx.coroutines.Job? = null

                        // UIBC Touch & Stylus event listener
                        setOnTouchListener { view, event ->
                            // 3-finger tap toggles controls overlay
                            if (event.pointerCount >= 3) {
                                if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN ||
                                    event.actionMasked == MotionEvent.ACTION_DOWN) {
                                    showControls = !showControls
                                }
                                return@setOnTouchListener true
                            }

                            if (!isTouchEnabled || uibcManager == null || !uibcManager.isUibcConnected.value) {
                                if (event.action == MotionEvent.ACTION_UP) {
                                    view.performClick()
                                    showControls = !showControls
                                }
                                return@setOnTouchListener true
                            }

                            val videoW = videoFormat?.width ?: selectedResolution.nominalWidth
                            val videoH = videoFormat?.height ?: selectedResolution.nominalHeight
                            uibcManager.setVideoDimensions(videoW, videoH)

                            val pointerCount = event.pointerCount.coerceIn(1, 10)
                            val pointers = (0 until pointerCount).map { i ->
                                val (nx, ny) = UibcCoordinateTransformer.transform(
                                    touchX = event.getX(i),
                                    touchY = event.getY(i),
                                    viewWidth = view.width,
                                    viewHeight = view.height,
                                    videoWidth = videoW,
                                    videoHeight = videoH,
                                    scaleMode = scaleMode
                                )
                                val toolType = event.getToolType(i)
                                val isStylus = toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER
                                val isEraser = toolType == MotionEvent.TOOL_TYPE_ERASER
                                val tiltRad = event.getAxisValue(MotionEvent.AXIS_TILT, i)
                                val orientRad = event.getAxisValue(MotionEvent.AXIS_ORIENTATION, i)
                                val sinTilt = kotlin.math.sin(tiltRad.toDouble())
                                val tiltXDeg = (kotlin.math.asin((sinTilt * kotlin.math.sin(orientRad.toDouble())).coerceIn(-1.0, 1.0)) * (180.0 / Math.PI)).toFloat()
                                val tiltYDeg = (kotlin.math.asin((sinTilt * (-kotlin.math.cos(orientRad.toDouble()))).coerceIn(-1.0, 1.0)) * (180.0 / Math.PI)).toFloat()
                                val buttonState = event.buttonState
                                val isBarrel = (buttonState and (MotionEvent.BUTTON_SECONDARY or MotionEvent.BUTTON_STYLUS_PRIMARY)) != 0
                                val isEraserBtn = isEraser || (buttonState and (MotionEvent.BUTTON_TERTIARY or MotionEvent.BUTTON_STYLUS_SECONDARY)) != 0

                                TouchPointer(
                                    pointerId = event.getPointerId(i),
                                    x = nx,
                                    y = ny,
                                    isStylus = isStylus,
                                    pressure = event.getPressure(i),
                                    tiltXDeg = tiltXDeg,
                                    tiltYDeg = tiltYDeg,
                                    isEraser = isEraserBtn,
                                    isBarrelSwitch = isBarrel,
                                    inRange = true
                                )
                            }

                            val primary = pointers.firstOrNull() ?: return@setOnTouchListener true
                            val currentNx = primary.x
                            val currentNy = primary.y

                            when (event.actionMasked) {
                                MotionEvent.ACTION_DOWN -> {
                                    downTime = System.currentTimeMillis()
                                    downX = event.x
                                    downY = event.y

                                    if (primary.isStylus) {
                                        // Active stylus: Instant zero-latency stroke initiation with pressure
                                        isDragging = true
                                        uibcManager.sendStylusEvent(primary, isDown = true, inRange = true)
                                    } else {
                                        isDragging = false
                                        // Long-press timer (550ms) for Windows Context Menu / Right-Click
                                        longPressJob?.cancel()
                                        if (uibcState.isLongPressRightClickEnabled) {
                                            longPressJob = coroutineScope.launch {
                                                kotlinx.coroutines.delay(550)
                                                if (!isDragging) {
                                                    try {
                                                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                                    } catch (_: Exception) {}
                                                    uibcManager.sendRightClick(currentNx, currentNy, primary.pointerId)
                                                    isDragging = true // Mark as handled to suppress click on ACTION_UP
                                                }
                                            }
                                        }
                                    }
                                }

                                MotionEvent.ACTION_MOVE -> {
                                    if (primary.isStylus) {
                                        // Active stylus: continuous stroke updates with pressure & tilt
                                        uibcManager.sendStylusEvent(primary, isDown = true, inRange = true)
                                    } else {
                                        val dist = kotlin.math.hypot((event.x - downX).toDouble(), (event.y - downY).toDouble())
                                        if (dist > 18.0) { // Drag slop
                                            longPressJob?.cancel()
                                            if (!isDragging) {
                                                isDragging = true
                                                // Press down to initiate Windows dragging / selection
                                                uibcManager.sendTouchEvent(GenericInputType.LEFT_MOUSE_DOWN_TOUCH_DOWN, pointers)
                                            }
                                            uibcManager.sendTouchEvent(GenericInputType.MOUSE_MOVE_TOUCH_MOVE, pointers)
                                        }
                                    }
                                }

                                MotionEvent.ACTION_UP -> {
                                    longPressJob?.cancel()
                                    if (primary.isStylus) {
                                        uibcManager.sendStylusEvent(primary, isDown = false, inRange = false)
                                        isDragging = false
                                    } else if (isDragging) {
                                        // End dragging
                                        uibcManager.sendTouchEvent(GenericInputType.LEFT_MOUSE_UP_TOUCH_UP, pointers)
                                        isDragging = false
                                    } else {
                                        // Stationary tap!
                                        val tapDuration = System.currentTimeMillis() - downTime
                                        if (tapDuration < 450) {
                                            val now = System.currentTimeMillis()
                                            val timeSinceLastTap = now - lastTapTime
                                            val distFromLastTap = kotlin.math.hypot(
                                                (currentNx - lastTapNx).toDouble(),
                                                (currentNy - lastTapNy).toDouble()
                                            )

                                            val isDoubleTap = timeSinceLastTap < 450 && distFromLastTap < 65.0

                                            if (isDoubleTap && uibcState.isDoubleTapStabilizerEnabled) {
                                                // Double-Tap: Snap coordinate to the previous tap (0px drift!) to beat Windows SM_CXDOUBLECLK
                                                uibcManager.sendClick(lastTapNx, lastTapNy, isDouble = true, pointerId = primary.pointerId)
                                                lastTapTime = 0L
                                            } else if (uibcState.isSmartDoubleClickEnabled) {
                                                // Smart Double-Click: Single tap synthesizes double click to open desktop apps directly!
                                                uibcManager.sendClick(currentNx, currentNy, isDouble = true, pointerId = primary.pointerId)
                                                lastTapTime = now
                                                lastTapNx = currentNx
                                                lastTapNy = currentNy
                                            } else {
                                                // Standard single click
                                                uibcManager.sendClick(currentNx, currentNy, isDouble = false, pointerId = primary.pointerId)
                                                lastTapTime = now
                                                lastTapNx = currentNx
                                                lastTapNy = currentNy
                                            }
                                        }
                                    }
                                }

                                MotionEvent.ACTION_CANCEL -> {
                                    longPressJob?.cancel()
                                    if (isDragging) {
                                        uibcManager.sendTouchEvent(GenericInputType.LEFT_MOUSE_UP_TOUCH_UP, pointers)
                                        isDragging = false
                                    }
                                }
                            }

                            true
                        }

                        setOnHoverListener { hoverView, event ->
                            if (isTouchEnabled && uibcManager != null) {
                                val toolType = event.getToolType(0)
                                if (toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER) {
                                    val videoW = videoFormat?.width ?: selectedResolution.nominalWidth
                                    val videoH = videoFormat?.height ?: selectedResolution.nominalHeight
                                    uibcManager.setVideoDimensions(videoW, videoH)
                                    val (nx, ny) = UibcCoordinateTransformer.transform(
                                        touchX = event.x,
                                        touchY = event.y,
                                        viewWidth = hoverView.width,
                                        viewHeight = hoverView.height,
                                        videoWidth = videoW,
                                        videoHeight = videoH,
                                        scaleMode = scaleMode
                                    )
                                    val tiltRad = event.getAxisValue(MotionEvent.AXIS_TILT, 0)
                                    val orientRad = event.getAxisValue(MotionEvent.AXIS_ORIENTATION, 0)
                                    val sinTilt = kotlin.math.sin(tiltRad.toDouble())
                                    val tiltXDeg = (kotlin.math.asin((sinTilt * kotlin.math.sin(orientRad.toDouble())).coerceIn(-1.0, 1.0)) * (180.0 / Math.PI)).toFloat()
                                    val tiltYDeg = (kotlin.math.asin((sinTilt * (-kotlin.math.cos(orientRad.toDouble()))).coerceIn(-1.0, 1.0)) * (180.0 / Math.PI)).toFloat()
                                    val inRange = event.actionMasked != MotionEvent.ACTION_HOVER_EXIT
                                    val ptr = TouchPointer(
                                        pointerId = 0,
                                        x = nx,
                                        y = ny,
                                        isStylus = true,
                                        pressure = 0.0f,
                                        tiltXDeg = tiltXDeg,
                                        tiltYDeg = tiltYDeg,
                                        isEraser = toolType == MotionEvent.TOOL_TYPE_ERASER,
                                        inRange = inRange
                                    )
                                    uibcManager.sendStylusEvent(ptr, isDown = false, inRange = inRange)
                                    return@setOnHoverListener true
                                }
                            }
                            false
                        }
                    }
                }
            )
        }

        // Minimal Session Overlay (Visily requirement: sleek, unobtrusive floating status pill)
        if (!showControls) {
            Surface(
                color = Color.Black.copy(alpha = 0.55f),
                shape = RoundedCornerShape(20.dp),
                border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.15f)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 16.dp)
                    .clickable { showControls = true }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(VisilySuccess)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    val resText = videoFormat?.let { "${it.width}×${it.height}" } ?: selectedResolution.title
                    val tapModeLabel = if (uibcState.isSmartDoubleClickEnabled) "⚡ Open Apps" else "🖱️ 1x Click"
                    Text(
                        text = "Connected • $resText • $streamFps FPS • UIBC: $tapModeLabel",
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // Expanded Floating Controls Bar (Tap-to-reveal)
        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Surface(
                modifier = Modifier
                    .padding(top = 16.dp, start = 16.dp, end = 16.dp),
                shape = RoundedCornerShape(14.dp),
                color = VisilySurface.copy(alpha = 0.92f),
                border = androidx.compose.foundation.BorderStroke(1.dp, VisilyCardBorder)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Back to Main App
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ArrowBack,
                            contentDescription = "Exit Fullscreen",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    // Scaling Mode Button
                    Box {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = VisilyCardBg,
                            border = androidx.compose.foundation.BorderStroke(1.dp, VisilyCardBorder),
                            modifier = Modifier.clickable {
                                val nextMode = when (scaleMode) {
                                    DisplayScaleMode.FIT -> DisplayScaleMode.FILL_CROP
                                    DisplayScaleMode.FILL_CROP -> DisplayScaleMode.STRETCH
                                    DisplayScaleMode.STRETCH -> DisplayScaleMode.FIT
                                }
                                onSelectScaleMode(nextMode)
                            }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = when (scaleMode) {
                                        DisplayScaleMode.FIT -> Icons.Default.FitScreen
                                        DisplayScaleMode.FILL_CROP -> Icons.Default.CropFree
                                        DisplayScaleMode.STRETCH -> Icons.Default.AspectRatio
                                    },
                                    contentDescription = null,
                                    tint = VisilyPrimaryLight,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = scaleMode.title,
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    // Audio Mute/Unmute Quick Toggle
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (!isAudioMuted) VisilySuccess.copy(alpha = 0.2f) else VisilyCardBg,
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (!isAudioMuted) VisilySuccess.copy(alpha = 0.5f) else VisilyCardBorder
                        ),
                        modifier = Modifier.clickable { onToggleAudioMute() }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (!isAudioMuted) Icons.Default.VolumeUp else Icons.Default.VolumeOff,
                                contentDescription = null,
                                tint = if (!isAudioMuted) VisilySuccess else VisilyTextMuted,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (!isAudioMuted) "Audio On" else "Muted",
                                color = if (!isAudioMuted) Color.White else VisilyTextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    // UIBC Touch Toggle Button
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (isTouchEnabled) VisilySuccess.copy(alpha = 0.2f) else VisilyCardBg,
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (isTouchEnabled) VisilySuccess.copy(alpha = 0.5f) else VisilyCardBorder
                        ),
                        modifier = Modifier.clickable { onToggleTouch() }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.TouchApp,
                                contentDescription = null,
                                tint = if (isTouchEnabled) VisilySuccess else VisilyTextMuted,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (isTouchEnabled) "Touch On" else "Touch Off",
                                color = if (isTouchEnabled) Color.White else VisilyTextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    // Smart Double-Click (Tap to Open Apps) Quick Toggle
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (uibcState.isSmartDoubleClickEnabled) VisilyPrimary.copy(alpha = 0.25f) else VisilyCardBg,
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (uibcState.isSmartDoubleClickEnabled) VisilyPrimaryLight.copy(alpha = 0.6f) else VisilyCardBorder
                        ),
                        modifier = Modifier.clickable {
                            uibcManager?.setSmartDoubleClick(!uibcState.isSmartDoubleClickEnabled)
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Bolt,
                                contentDescription = null,
                                tint = if (uibcState.isSmartDoubleClickEnabled) VisilyPrimaryLight else VisilyTextMuted,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (uibcState.isSmartDoubleClickEnabled) "Tap: Open Apps ⚡" else "Tap: 1x Click 🖱️",
                                color = if (uibcState.isSmartDoubleClickEnabled) Color.White else VisilyTextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    // Request Keyframe (IDR Refresh) Button
                    IconButton(
                        onClick = onRequestKeyframe,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh Keyframe",
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    // Resolution Menu
                    Box {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = VisilyCardBg,
                            border = androidx.compose.foundation.BorderStroke(1.dp, VisilyCardBorder),
                            modifier = Modifier.clickable { showResMenu = true }
                        ) {
                            Text(
                                text = selectedResolution.title,
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }

                        DropdownMenu(
                            expanded = showResMenu,
                            onDismissRequest = { showResMenu = false }
                        ) {
                            ResolutionPreference.entries.forEach { res ->
                                DropdownMenuItem(
                                    text = { Text(res.title, fontSize = 13.sp) },
                                    onClick = {
                                        onResolutionChanged(res)
                                        showResMenu = false
                                    }
                                )
                            }
                        }
                    }

                    // Disconnect Button
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = VisilyDanger.copy(alpha = 0.2f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, VisilyDanger.copy(alpha = 0.5f)),
                        modifier = Modifier.clickable { onDisconnect() }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.LinkOff,
                                contentDescription = null,
                                tint = VisilyDanger,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "End",
                                color = VisilyDanger,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}
