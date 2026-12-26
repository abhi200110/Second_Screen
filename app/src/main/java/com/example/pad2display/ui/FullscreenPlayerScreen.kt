package com.example.pad2display.ui

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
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
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.CropFree
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.pad2display.media.DisplayRotationLock
import com.example.pad2display.media.DisplayScaleMode
import com.example.pad2display.media.LatencyProfile
import com.example.pad2display.media.ResolutionPreference
import com.example.pad2display.media.RtpReceiverStats
import com.example.pad2display.media.VideoFormatInfo
import com.example.pad2display.rtsp.RtspEngineState
import com.example.pad2display.uibc.GenericInputType
import com.example.pad2display.uibc.TouchPointer
import com.example.pad2display.uibc.UibcCoordinateTransformer
import com.example.pad2display.uibc.UibcManager
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import com.example.pad2display.uibc.UibcState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

@SuppressLint("ClickableViewAccessibility")
@Composable
fun FullscreenPlayerScreen(
    videoFormat: VideoFormatInfo?,
    rtpStats: RtpReceiverStats,
    rtspState: RtspEngineState,
    selectedResolution: ResolutionPreference,
    latencyProfile: LatencyProfile = LatencyProfile.BALANCED,
    rotationLock: DisplayRotationLock = DisplayRotationLock.AUTO,
    brightness: Float? = null,
    uibcManager: UibcManager?,
    isTouchEnabled: Boolean,
    isAudioMuted: Boolean = false,
    onToggleAudioMute: () -> Unit = {},
    scaleMode: DisplayScaleMode,
    streamFps: Int = 60,
    onSelectScaleMode: (DisplayScaleMode) -> Unit,
    onSelectLatencyProfile: (LatencyProfile) -> Unit = {},
    onSelectRotationLock: (DisplayRotationLock) -> Unit = {},
    onBrightnessChanged: (Float?) -> Unit = {},
    onToggleTouch: () -> Unit,
    onAttachSurface: (Surface) -> Unit,
    onDetachSurface: () -> Unit,
    onResolutionChanged: (ResolutionPreference) -> Unit,
    onRequestKeyframe: () -> Unit,
    onBack: () -> Unit,
    onDisconnect: () -> Unit
) {
    var showControls by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val fallbackBrightness = remember(showControls, brightness) {
        brightness ?: readCurrentScreenBrightness(context)
    }
    var showResMenu by remember { mutableStateOf(false) }
    var showLatencyMenu by remember { mutableStateOf(false) }
    var showRotationMenu by remember { mutableStateOf(false) }
    var isAdjustingBrightness by remember { mutableStateOf(false) }

    BackHandler(onBack = onBack)

    val coroutineScope = rememberCoroutineScope()
    val uibcState by (uibcManager?.state ?: remember { MutableStateFlow(UibcState()) }).collectAsState()

    val currentIsTouchEnabled by rememberUpdatedState(isTouchEnabled)
    val currentUibcManager by rememberUpdatedState(uibcManager)
    val currentVideoFormat by rememberUpdatedState(videoFormat)
    val currentSelectedResolution by rememberUpdatedState(selectedResolution)
    val currentScaleMode by rememberUpdatedState(scaleMode)
    val currentUibcState by rememberUpdatedState(uibcState)
    val currentAttachSurface by rememberUpdatedState(onAttachSurface)
    val currentDetachSurface by rememberUpdatedState(onDetachSurface)

    // Auto-hide controls overlay after 4 seconds of inactivity (pauses while menus or slider are active)
    LaunchedEffect(showControls, showResMenu, showLatencyMenu, showRotationMenu, isAdjustingBrightness) {
        if (showControls && !showResMenu && !showLatencyMenu && !showRotationMenu && !isAdjustingBrightness) {
            delay(4000)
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
                        Modifier.wrapContentHeight(unbounded = true).fillMaxWidth().aspectRatio(videoAspect)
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
                        // UIBC Gesture & Precision Click State
                        var downTime = 0L
                        var downX = 0f
                        var downY = 0f
                        var isDragging = false
                        var longPressTriggered = false
                        var lastTapTime = 0L
                        var lastTapNx = 0
                        var lastTapNy = 0
                        var longPressJob: kotlinx.coroutines.Job? = null
                        var lastVideoW = 0
                        var lastVideoH = 0
                        var lastVideoMgr: UibcManager? = null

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
                                longPressJob?.cancel()
                                longPressJob = null
                                currentDetachSurface()
                            }
                        })

                        // UIBC Touch & Stylus event listener
                        setOnTouchListener { view, event ->
                            // 3-finger tap toggles controls overlay once per gesture
                            if (event.pointerCount >= 3) {
                                longPressJob?.cancel()
                                longPressJob = null
                                if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN &&
                                    event.pointerCount == 3) {
                                    showControls = !showControls
                                }
                                return@setOnTouchListener true
                            }

                            val mgr = currentUibcManager
                            if (!currentIsTouchEnabled || mgr == null || !mgr.isUibcConnected.value) {
                                longPressJob?.cancel()
                                longPressJob = null
                                if (event.action == MotionEvent.ACTION_UP) {
                                    view.performClick()
                                    showControls = !showControls
                                }
                                return@setOnTouchListener true
                            }

                            val activeFmt = currentVideoFormat
                            val activeRes = currentSelectedResolution
                            val videoW = activeFmt?.width ?: activeRes.nominalWidth
                            val videoH = activeFmt?.height ?: activeRes.nominalHeight
                            val activeScale = currentScaleMode
                            val activeUibc = currentUibcState
                            if (mgr !== lastVideoMgr || videoW != lastVideoW || videoH != lastVideoH) {
                                mgr.setVideoDimensions(videoW, videoH)
                                lastVideoMgr = mgr
                                lastVideoW = videoW
                                lastVideoH = videoH
                            }

                            val pointerCount = event.pointerCount.coerceIn(1, 10)
                            val pointers = (0 until pointerCount).map { i ->
                                val (nx, ny) = UibcCoordinateTransformer.transform(
                                    touchX = event.getX(i),
                                    touchY = event.getY(i),
                                    viewWidth = view.width,
                                    viewHeight = view.height,
                                    videoWidth = videoW,
                                    videoHeight = videoH,
                                    scaleMode = activeScale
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
                                    longPressTriggered = false

                                    if (primary.isStylus) {
                                        isDragging = true
                                        mgr.sendStylusEvent(primary, isDown = true, inRange = true)
                                    } else {
                                        isDragging = false
                                        longPressJob?.cancel()
                                        if (activeUibc.isLongPressRightClickEnabled) {
                                            longPressJob = coroutineScope.launch {
                                                delay(550)
                                                if (!isDragging && !longPressTriggered && currentIsTouchEnabled && mgr.isUibcConnected.value) {
                                                    longPressTriggered = true
                                                    try {
                                                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                                    } catch (_: Exception) {}
                                                    mgr.sendRightClick(currentNx, currentNy, primary.pointerId)
                                                }
                                            }
                                        }
                                    }
                                }

                                MotionEvent.ACTION_MOVE -> {
                                    if (primary.isStylus) {
                                        mgr.sendStylusEvent(primary, isDown = true, inRange = true)
                                    } else if (!longPressTriggered) {
                                        val dist = kotlin.math.hypot((event.x - downX).toDouble(), (event.y - downY).toDouble())
                                        if (dist > 18.0) {
                                            longPressJob?.cancel()
                                            if (!isDragging) {
                                                isDragging = true
                                                mgr.sendTouchEvent(GenericInputType.LEFT_MOUSE_DOWN_TOUCH_DOWN, pointers)
                                            }
                                            mgr.sendTouchEvent(GenericInputType.MOUSE_MOVE_TOUCH_MOVE, pointers)
                                        }
                                    }
                                }

                                MotionEvent.ACTION_UP -> {
                                    longPressJob?.cancel()
                                    if (primary.isStylus) {
                                        mgr.sendStylusEvent(primary, isDown = false, inRange = false)
                                        isDragging = false
                                    } else if (longPressTriggered) {
                                        // Right-click menu was already dispatched; do not emit a stray left-button release
                                        longPressTriggered = false
                                        isDragging = false
                                    } else if (isDragging) {
                                        mgr.sendTouchEvent(GenericInputType.LEFT_MOUSE_UP_TOUCH_UP, pointers)
                                        isDragging = false
                                    } else {
                                        val tapDuration = System.currentTimeMillis() - downTime
                                        if (tapDuration < 450) {
                                            view.performClick()
                                            val now = System.currentTimeMillis()
                                            val timeSinceLastTap = now - lastTapTime
                                            val distFromLastTap = kotlin.math.hypot(
                                                (currentNx - lastTapNx).toDouble(),
                                                (currentNy - lastTapNy).toDouble()
                                            )

                                            val isDoubleTap = timeSinceLastTap < 450 && distFromLastTap < 65.0

                                            if (isDoubleTap && activeUibc.isDoubleTapStabilizerEnabled) {
                                                mgr.sendClick(lastTapNx, lastTapNy, isDouble = true, pointerId = primary.pointerId)
                                                lastTapTime = 0L
                                            } else if (activeUibc.isSmartDoubleClickEnabled) {
                                                mgr.sendClick(currentNx, currentNy, isDouble = true, pointerId = primary.pointerId)
                                                lastTapTime = now
                                                lastTapNx = currentNx
                                                lastTapNy = currentNy
                                            } else {
                                                mgr.sendClick(currentNx, currentNy, isDouble = false, pointerId = primary.pointerId)
                                                lastTapTime = now
                                                lastTapNx = currentNx
                                                lastTapNy = currentNy
                                            }
                                        }
                                    }
                                }

                                MotionEvent.ACTION_CANCEL -> {
                                    longPressJob?.cancel()
                                    longPressJob = null
                                    if (primary.isStylus) {
                                        mgr.sendStylusEvent(primary, isDown = false, inRange = false)
                                        isDragging = false
                                    } else if (longPressTriggered) {
                                        longPressTriggered = false
                                        isDragging = false
                                    } else if (isDragging) {
                                        mgr.sendTouchEvent(GenericInputType.LEFT_MOUSE_UP_TOUCH_UP, pointers)
                                        isDragging = false
                                    }
                                }
                            }

                            true
                        }

                        setOnHoverListener { hoverView, event ->
                            val mgr = currentUibcManager
                            if (currentIsTouchEnabled && mgr != null) {
                                val toolType = event.getToolType(0)
                                if (toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER) {
                                    val activeFmt = currentVideoFormat
                                    val activeRes = currentSelectedResolution
                                    val videoW = activeFmt?.width ?: activeRes.nominalWidth
                                    val videoH = activeFmt?.height ?: activeRes.nominalHeight
                                    if (mgr !== lastVideoMgr || videoW != lastVideoW || videoH != lastVideoH) {
                                        mgr.setVideoDimensions(videoW, videoH)
                                        lastVideoMgr = mgr
                                        lastVideoW = videoW
                                        lastVideoH = videoH
                                    }
                                    val (nx, ny) = UibcCoordinateTransformer.transform(
                                        touchX = event.x,
                                        touchY = event.y,
                                        viewWidth = hoverView.width,
                                        viewHeight = hoverView.height,
                                        videoWidth = videoW,
                                        videoHeight = videoH,
                                        scaleMode = currentScaleMode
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
                                    mgr.sendStylusEvent(ptr, isDown = false, inRange = inRange)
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
                            .background(LovableDarkColors.accent)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    val resText = videoFormat?.let { "${it.width}×${it.height}" } ?: selectedResolution.title
                    val tapModeLabel = when {
                        !isTouchEnabled -> "Touch Off"
                        uibcState.isConnected -> if (uibcState.isSmartDoubleClickEnabled) "⚡ Open Apps" else "🖱️ 1x Click"
                        uibcState.isNegotiated -> "Connecting…"
                        else -> "No Link"
                    }
                    Text(
                        text = "Connected • $resText • $streamFps FPS • ${latencyProfile.shortLabel} • UIBC: $tapModeLabel",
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
                color = LovableDarkColors.panel.copy(alpha = 0.92f),
                border = androidx.compose.foundation.BorderStroke(1.dp, LovableDarkColors.line)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Back to Main App
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Exit Fullscreen",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    // Scaling Mode Button
                    Box {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = LovableDarkColors.panel2,
                            border = androidx.compose.foundation.BorderStroke(1.dp, LovableDarkColors.line),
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
                                    tint = LovableDarkColors.primaryLight,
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
                        color = if (!isAudioMuted) LovableDarkColors.accent.copy(alpha = 0.2f) else LovableDarkColors.panel2,
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (!isAudioMuted) LovableDarkColors.accent.copy(alpha = 0.5f) else LovableDarkColors.line
                        ),
                        modifier = Modifier.clickable { onToggleAudioMute() }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (!isAudioMuted) Icons.AutoMirrored.Filled.VolumeUp else Icons.AutoMirrored.Filled.VolumeOff,
                                contentDescription = null,
                                tint = if (!isAudioMuted) LovableDarkColors.accent else LovableDarkColors.muted,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (!isAudioMuted) "Audio On" else "Muted",
                                color = if (!isAudioMuted) Color.White else LovableDarkColors.muted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    // UIBC Touch Toggle Button
                    val touchActive = isTouchEnabled && uibcState.isConnected
                    val touchButtonText = when {
                        !isTouchEnabled -> "Touch Off"
                        !uibcState.isConnected -> "Touch: No Link"
                        else -> "Touch On"
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (touchActive) LovableDarkColors.accent.copy(alpha = 0.2f) else LovableDarkColors.panel2,
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (touchActive) LovableDarkColors.accent.copy(alpha = 0.5f) else LovableDarkColors.line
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
                                tint = if (touchActive) LovableDarkColors.accent else LovableDarkColors.muted,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = touchButtonText,
                                color = if (touchActive) Color.White else LovableDarkColors.muted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    // Smart Double-Click (Tap to Open Apps) Quick Toggle
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (uibcState.isSmartDoubleClickEnabled) LovableDarkColors.primary.copy(alpha = 0.25f) else LovableDarkColors.panel2,
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (uibcState.isSmartDoubleClickEnabled) LovableDarkColors.primaryLight.copy(alpha = 0.6f) else LovableDarkColors.line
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
                                tint = if (uibcState.isSmartDoubleClickEnabled) LovableDarkColors.primaryLight else LovableDarkColors.muted,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (uibcState.isSmartDoubleClickEnabled) "Tap: Open Apps ⚡" else "Tap: 1x Click 🖱️",
                                color = if (uibcState.isSmartDoubleClickEnabled) Color.White else LovableDarkColors.muted,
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
                            color = LovableDarkColors.panel2,
                            border = androidx.compose.foundation.BorderStroke(1.dp, LovableDarkColors.line),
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
                        color = LovableDarkColors.danger.copy(alpha = 0.2f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, LovableDarkColors.danger.copy(alpha = 0.5f)),
                        modifier = Modifier.clickable { onDisconnect() }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.LinkOff,
                                contentDescription = null,
                                tint = LovableDarkColors.danger,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "End",
                                color = LovableDarkColors.danger,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                // Row 2: Milestone 13–14 Display (Rotation Lock & Brightness) + Latency Profile Controls
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Latency Profile Dropdown
                    Box {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (latencyProfile == LatencyProfile.ULTRA_LOW_LATENCY) LovableDarkColors.primary.copy(alpha = 0.25f) else LovableDarkColors.panel2,
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                if (latencyProfile == LatencyProfile.ULTRA_LOW_LATENCY) LovableDarkColors.primaryLight.copy(alpha = 0.6f) else LovableDarkColors.line
                            ),
                            modifier = Modifier.clickable { showLatencyMenu = true }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Speed,
                                    contentDescription = null,
                                    tint = LovableDarkColors.primaryLight,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = latencyProfile.shortLabel,
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = showLatencyMenu,
                            onDismissRequest = { showLatencyMenu = false }
                        ) {
                            LatencyProfile.entries.forEach { profile ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(profile.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                            Text(profile.description, fontSize = 11.sp, color = LovableDarkColors.muted)
                                        }
                                    },
                                    onClick = {
                                        onSelectLatencyProfile(profile)
                                        showLatencyMenu = false
                                    }
                                )
                            }
                            Text(
                                text = "Queue applies live • Bitrate applies on reconnect",
                                fontSize = 10.sp,
                                color = LovableDarkColors.muted,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }

                    // Rotation Lock Dropdown
                    Box {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (rotationLock != DisplayRotationLock.AUTO) LovableDarkColors.primary.copy(alpha = 0.25f) else LovableDarkColors.panel2,
                            border = androidx.compose.foundation.BorderStroke(
                                1.dp,
                                if (rotationLock != DisplayRotationLock.AUTO) LovableDarkColors.primaryLight.copy(alpha = 0.6f) else LovableDarkColors.line
                            ),
                            modifier = Modifier.clickable { showRotationMenu = true }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ScreenRotation,
                                    contentDescription = null,
                                    tint = LovableDarkColors.primaryLight,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Rot: ${rotationLock.shortLabel}",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = showRotationMenu,
                            onDismissRequest = { showRotationMenu = false }
                        ) {
                            DisplayRotationLock.entries.forEach { lock ->
                                DropdownMenuItem(
                                    text = { Text(lock.title, fontSize = 13.sp) },
                                    onClick = {
                                        onSelectRotationLock(lock)
                                        showRotationMenu = false
                                    }
                                )
                            }
                        }
                    }

                    // Brightness Slider + Auto Reset
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = LovableDarkColors.panel2,
                        border = androidx.compose.foundation.BorderStroke(1.dp, LovableDarkColors.line)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Brightness6,
                                contentDescription = "Brightness",
                                tint = LovableDarkColors.primaryLight,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Slider(
                                value = brightness ?: fallbackBrightness,
                                onValueChange = { valClamped ->
                                    isAdjustingBrightness = true
                                    onBrightnessChanged(valClamped.coerceIn(0.05f, 1.0f))
                                },
                                onValueChangeFinished = {
                                    isAdjustingBrightness = false
                                },
                                valueRange = 0.05f..1.0f,
                                colors = SliderDefaults.colors(
                                    thumbColor = Color.White,
                                    activeTrackColor = LovableDarkColors.primaryLight,
                                    inactiveTrackColor = LovableDarkColors.line
                                ),
                                modifier = Modifier
                                    .width(140.dp)
                                    .height(36.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            val pctText = brightness?.let { "${(it * 100).toInt()}%" } ?: "Auto"
                            Text(
                                text = pctText,
                                color = if (brightness != null) Color.White else LovableDarkColors.muted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .clickable {
                                        onBrightnessChanged(
                                            if (brightness != null) null else readCurrentScreenBrightness(context)
                                        )
                                    }
                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                }
            }
        }
    }
}

private fun readCurrentScreenBrightness(context: Context): Float {
    return try {
        val raw = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
        (raw / 255f).coerceIn(0.05f, 1.0f)
    } catch (_: Exception) {
        0.5f
    }
}
