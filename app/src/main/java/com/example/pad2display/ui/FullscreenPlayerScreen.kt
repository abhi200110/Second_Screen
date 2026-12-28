package com.example.pad2display.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.provider.Settings
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewTreeObserver
import androidx.activity.compose.BackHandler
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.statusBars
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
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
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
import com.example.pad2display.uibc.FullscreenOverlayGesture
import com.example.pad2display.uibc.GenericInputType
import com.example.pad2display.uibc.StylusPalmAction
import com.example.pad2display.uibc.StylusPalmStateMachine
import com.example.pad2display.uibc.TouchPointer
import com.example.pad2display.uibc.UibcCoordinateTransformer
import com.example.pad2display.uibc.UibcManager
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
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
    is24GhzWifi: Boolean = false,
    wifiFrequencyMhz: Int = 0,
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
    // Overlay pill starts visible briefly on entry, then auto-hides completely.
    // Once hidden, it only reveals again when accessing/pulling down the notification bar.
    var showOverlayPill by remember { mutableStateOf(true) }
    var showControls by remember { mutableStateOf(false) }
    var revealTrigger by remember { mutableIntStateOf(0) }
    var hasWindowFocus by remember { mutableStateOf(true) }
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val topRevealZonePx = remember(density) { with(density) { 48.dp.toPx() } }
    val topRevealMinSwipePx = remember(density) { with(density) { 24.dp.toPx() } }
    val fallbackBrightness = remember(showControls, brightness) {
        brightness ?: readCurrentScreenBrightness(context)
    }
    var showResMenu by remember { mutableStateOf(false) }
    var showLatencyMenu by remember { mutableStateOf(false) }
    var showRotationMenu by remember { mutableStateOf(false) }
    var isAdjustingBrightness by remember { mutableStateOf(false) }

    BackHandler(onBack = onBack)

    // Immersive fullscreen + reveal overlay pill on notification-shade pull-down
    DisposableEffect(context, view) {
        val window = (context as? Activity)?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val wasLightStatusBars = controller?.isAppearanceLightStatusBars ?: false
        val wasLightNavBars = controller?.isAppearanceLightNavigationBars ?: false
        controller?.isAppearanceLightStatusBars = false
        controller?.isAppearanceLightNavigationBars = false
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())

        val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { focused ->
            hasWindowFocus = focused
            if (!focused) {
                // Notification shade / Quick Settings pulled down
                showOverlayPill = true
                revealTrigger++
            } else if (showOverlayPill || showControls) {
                // Restart auto-hide countdown after shade closes
                revealTrigger++
            }
        }
        view.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)

        onDispose {
            if (view.viewTreeObserver.isAlive) {
                view.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
            }
            controller?.isAppearanceLightStatusBars = wasLightStatusBars
            controller?.isAppearanceLightNavigationBars = wasLightNavBars
            controller?.show(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
        }
    }

    // Observe status-bar visibility via Compose WindowInsets (never overwrite AndroidComposeView's listener!)
    val statusBarInsets = WindowInsets.statusBars
    val isStatusBarVisible by remember(statusBarInsets, density) {
        derivedStateOf { statusBarInsets.getTop(density) > 0 }
    }
    var lastStatusBarVisible by remember { mutableStateOf(isStatusBarVisible) }
    LaunchedEffect(isStatusBarVisible) {
        if (isStatusBarVisible && !lastStatusBarVisible) {
            showOverlayPill = true
            revealTrigger++
        }
        lastStatusBarVisible = isStatusBarVisible
    }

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

    // Auto-hide both expanded controls and status pill after 4 seconds of inactivity
    // (pauses while menus, brightness slider, or notification shade are open)
    LaunchedEffect(showOverlayPill, showControls, revealTrigger, hasWindowFocus, showResMenu, showLatencyMenu, showRotationMenu, isAdjustingBrightness) {
        val anyVisible = showOverlayPill || showControls
        val userInteracting = !hasWindowFocus || showResMenu || showLatencyMenu || showRotationMenu || isAdjustingBrightness
        if (anyVisible && !userInteracting) {
            delay(4000)
            showControls = false
            showOverlayPill = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(topRevealZonePx, topRevealMinSwipePx) {
                // Covers the ENTIRE screen including top black letterbox bars in FIT mode.
                // Uses PointerEventPass.Initial without consuming normal events so drawing/touch
                // latency and Windows input are completely unaffected.
                awaitPointerEventScope {
                    var startX = 0f
                    var startY = 0f
                    var trackingTopEdge = false
                    var revealedThisGesture = false
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val changes = event.changes
                        if (changes.size != 1) {
                            trackingTopEdge = false
                            continue
                        }
                        val ch = changes[0]
                        if (ch.type != PointerType.Touch) {
                            trackingTopEdge = false
                            continue
                        }
                        when {
                            ch.pressed && !ch.previousPressed -> {
                                startX = ch.position.x
                                startY = ch.position.y
                                trackingTopEdge = startY <= topRevealZonePx
                                revealedThisGesture = false
                            }
                            ch.pressed && trackingTopEdge && !revealedThisGesture -> {
                                if (FullscreenOverlayGesture.isTopEdgeRevealSwipe(
                                        downX = startX,
                                        downY = startY,
                                        currentX = ch.position.x,
                                        currentY = ch.position.y,
                                        isFinger = true,
                                        topZonePx = topRevealZonePx,
                                        minSwipeDownPx = topRevealMinSwipePx
                                    )
                                ) {
                                    revealedThisGesture = true
                                    ch.consume()
                                    showOverlayPill = true
                                    revealTrigger++
                                }
                            }
                            !ch.pressed -> {
                                trackingTopEdge = false
                                revealedThisGesture = false
                            }
                        }
                    }
                }
            }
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
                        var lastTapTime = 0L
                        var lastTapNx = 0
                        var lastTapNy = 0
                        var longPressJob: kotlinx.coroutines.Job? = null
                        var lastVideoW = 0
                        var lastVideoH = 0
                        var lastVideoMgr: UibcManager? = null
                        var lastHoverSendMs = 0L
                        var revealSwipeActive = false
                        val inputSm = StylusPalmStateMachine()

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
                                inputSm.reset()
                                currentDetachSurface()
                            }
                        })

                        // UIBC Touch & Stylus event listener
                        setOnTouchListener { view, event ->
                            // Track top-edge downward finger swipe to reveal the overlay pill reliably
                            // even if the OS intercepts transient status-bar swipe before WindowInsets fires.
                            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                                downX = event.x
                                downY = event.y
                                revealSwipeActive = false
                            } else if (event.actionMasked == MotionEvent.ACTION_MOVE &&
                                event.pointerCount == 1 &&
                                !revealSwipeActive &&
                                FullscreenOverlayGesture.isTopEdgeRevealSwipe(
                                    downX = downX,
                                    downY = downY,
                                    currentX = event.x,
                                    currentY = event.y,
                                    isFinger = event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER,
                                    topZonePx = topRevealZonePx,
                                    minSwipeDownPx = topRevealMinSwipePx
                                )
                            ) {
                                revealSwipeActive = true
                                longPressJob?.cancel()
                                longPressJob = null
                                showOverlayPill = true
                                revealTrigger++
                                return@setOnTouchListener true
                            }
                            if (revealSwipeActive) {
                                if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                                    revealSwipeActive = false
                                    inputSm.reset()
                                }
                                return@setOnTouchListener true
                            }

                            // Consume 3+ finger touches cleanly without popping the overlay
                            if (event.pointerCount >= 3) {
                                longPressJob?.cancel()
                                longPressJob = null
                                return@setOnTouchListener true
                            }

                            val mgr = currentUibcManager
                            if (!currentIsTouchEnabled || mgr == null || !mgr.isUibcConnected.value) {
                                longPressJob?.cancel()
                                longPressJob = null
                                if (event.action == MotionEvent.ACTION_UP) {
                                    view.performClick()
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

                            val primaryTool = event.getToolType(0)
                            val primaryIsStylus = primaryTool == MotionEvent.TOOL_TYPE_STYLUS || primaryTool == MotionEvent.TOOL_TYPE_ERASER
                            if (primaryIsStylus && event.pointerCount == 1) {
                                val (nx, ny) = UibcCoordinateTransformer.transform(
                                    touchX = event.getX(0),
                                    touchY = event.getY(0),
                                    viewWidth = view.width,
                                    viewHeight = view.height,
                                    videoWidth = videoW,
                                    videoHeight = videoH,
                                    scaleMode = activeScale
                                )
                                val isEraser = primaryTool == MotionEvent.TOOL_TYPE_ERASER
                                val tiltRad = event.getAxisValue(MotionEvent.AXIS_TILT, 0)
                                val orientRad = event.getAxisValue(MotionEvent.AXIS_ORIENTATION, 0)
                                val sinTilt = kotlin.math.sin(tiltRad.toDouble())
                                val tiltXDeg = (kotlin.math.asin((sinTilt * kotlin.math.sin(orientRad.toDouble())).coerceIn(-1.0, 1.0)) * (180.0 / Math.PI)).toFloat()
                                val tiltYDeg = (kotlin.math.asin((sinTilt * (-kotlin.math.cos(orientRad.toDouble()))).coerceIn(-1.0, 1.0)) * (180.0 / Math.PI)).toFloat()
                                val buttonState = event.buttonState
                                val isBarrel = (buttonState and (MotionEvent.BUTTON_SECONDARY or MotionEvent.BUTTON_STYLUS_PRIMARY)) != 0
                                val isEraserBtn = isEraser || (buttonState and (MotionEvent.BUTTON_TERTIARY or MotionEvent.BUTTON_STYLUS_SECONDARY)) != 0
                                val stylusPtr = TouchPointer(
                                    pointerId = event.getPointerId(0),
                                    x = nx,
                                    y = ny,
                                    isStylus = true,
                                    pressure = event.getPressure(0),
                                    tiltXDeg = tiltXDeg,
                                    tiltYDeg = tiltYDeg,
                                    isEraser = isEraserBtn,
                                    isBarrelSwitch = isBarrel,
                                    inRange = true
                                )
                                val action = inputSm.onSingleStylusAction(event.actionMasked, stylusPtr.pointerId)
                                if (inputSm.cancelLongPressPending) {
                                    longPressJob?.cancel()
                                    longPressJob = null
                                }
                                when (action) {
                                    is StylusPalmAction.StylusDown -> {
                                        downTime = System.currentTimeMillis()
                                        downX = event.x
                                        downY = event.y
                                        mgr.sendStylusEvent(stylusPtr, isDown = true, inRange = true)
                                    }
                                    is StylusPalmAction.StylusMove -> {
                                        mgr.sendStylusEvent(stylusPtr, isDown = true, inRange = true)
                                    }
                                    is StylusPalmAction.StylusUp -> {
                                        mgr.sendStylusEvent(stylusPtr, isDown = false, inRange = false)
                                    }
                                    else -> {}
                                }
                                return@setOnTouchListener true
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

                            val actionIdx = event.actionIndex
                            val actionTool = event.getToolType(actionIdx)
                            val actionIsStylus = actionTool == MotionEvent.TOOL_TYPE_STYLUS || actionTool == MotionEvent.TOOL_TYPE_ERASER
                            val actionPtrId = event.getPointerId(actionIdx)
                            val smAction = inputSm.onMultiOrTouchAction(
                                action = event.actionMasked,
                                actionPointerId = actionPtrId,
                                actionIsStylus = actionIsStylus,
                                primaryPointerId = primary.pointerId,
                                primaryIsStylus = primary.isStylus,
                                longPressEnabled = activeUibc.isLongPressRightClickEnabled
                            )
                            if (inputSm.cancelLongPressPending) {
                                longPressJob?.cancel()
                                longPressJob = null
                            }

                            when (smAction) {
                                is StylusPalmAction.StylusDown -> {
                                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                                        downTime = System.currentTimeMillis()
                                        downX = event.x
                                        downY = event.y
                                    }
                                    val ptr = if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
                                        pointers.getOrNull(actionIdx) ?: primary
                                    } else primary
                                    mgr.sendStylusEvent(ptr, isDown = true, inRange = true)
                                }

                                is StylusPalmAction.StylusUp -> {
                                    val ptr = if (event.actionMasked == MotionEvent.ACTION_POINTER_UP) {
                                        pointers.getOrNull(actionIdx) ?: primary
                                    } else primary
                                    mgr.sendStylusEvent(ptr, isDown = false, inRange = false)
                                }

                                is StylusPalmAction.StylusMove -> {
                                    mgr.sendStylusEvent(primary, isDown = true, inRange = true)
                                }

                                StylusPalmAction.ScheduleLongPress -> {
                                    downTime = System.currentTimeMillis()
                                    downX = event.x
                                    downY = event.y
                                    longPressJob = coroutineScope.launch {
                                        delay(550)
                                        if (!inputSm.isDragging && !inputSm.longPressTriggered && currentIsTouchEnabled && mgr.isUibcConnected.value) {
                                            inputSm.onLongPressFired()
                                            try {
                                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                            } catch (_: Exception) {}
                                            mgr.sendRightClick(currentNx, currentNy, primary.pointerId)
                                        }
                                    }
                                }

                                StylusPalmAction.FinishLongPress -> {
                                    // Right-click menu was already dispatched; do not emit a stray left-button release
                                }

                                StylusPalmAction.FinishTouchDrag -> {
                                    mgr.sendTouchEvent(GenericInputType.LEFT_MOUSE_UP_TOUCH_UP, pointers)
                                }

                                StylusPalmAction.FinishTap -> {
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

                                StylusPalmAction.None -> {
                                    if (event.actionMasked == MotionEvent.ACTION_MOVE && !primary.isStylus && !inputSm.longPressTriggered) {
                                        val isPotentialRevealPull = event.pointerCount == 1 &&
                                            downY <= topRevealZonePx &&
                                            event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER &&
                                            (event.y - downY) > 0f &&
                                            (event.y - downY) > kotlin.math.abs(event.x - downX)
                                        if (isPotentialRevealPull) {
                                            longPressJob?.cancel()
                                            longPressJob = null
                                        } else {
                                            val dist = kotlin.math.hypot((event.x - downX).toDouble(), (event.y - downY).toDouble())
                                            if (dist > 18.0) {
                                                val wasDragging = inputSm.isDragging
                                                inputSm.onTouchMovePastSlop()
                                                longPressJob?.cancel()
                                                longPressJob = null
                                                if (!wasDragging) {
                                                    mgr.sendTouchEvent(GenericInputType.LEFT_MOUSE_DOWN_TOUCH_DOWN, pointers)
                                                }
                                                mgr.sendTouchEvent(GenericInputType.MOUSE_MOVE_TOUCH_MOVE, pointers)
                                            }
                                        }
                                    } else if (event.actionMasked == MotionEvent.ACTION_DOWN && !primary.isStylus) {
                                        downTime = System.currentTimeMillis()
                                        downX = event.x
                                        downY = event.y
                                    }
                                }

                                StylusPalmAction.CancelLongPressAndDragMove -> {}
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
                                    if (event.actionMasked == MotionEvent.ACTION_HOVER_MOVE) {
                                        val now = System.currentTimeMillis()
                                        if (now - lastHoverSendMs < 16L) {
                                            return@setOnHoverListener true
                                        }
                                        lastHoverSendMs = now
                                    } else {
                                        lastHoverSendMs = System.currentTimeMillis()
                                    }
                                    val buttonState = event.buttonState
                                    val isBarrel = (buttonState and (MotionEvent.BUTTON_SECONDARY or MotionEvent.BUTTON_STYLUS_PRIMARY)) != 0
                                    val isEraserBtn = (toolType == MotionEvent.TOOL_TYPE_ERASER) ||
                                        (buttonState and (MotionEvent.BUTTON_TERTIARY or MotionEvent.BUTTON_STYLUS_SECONDARY)) != 0
                                    val ptr = TouchPointer(
                                        pointerId = 0,
                                        x = nx,
                                        y = ny,
                                        isStylus = true,
                                        pressure = 0.0f,
                                        tiltXDeg = tiltXDeg,
                                        tiltYDeg = tiltYDeg,
                                        isEraser = isEraserBtn,
                                        isBarrelSwitch = isBarrel,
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

        // Minimal Session Overlay (auto-hides; revealed only via notification bar / top-edge swipe)
        AnimatedVisibility(
            visible = showOverlayPill && !showControls,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            val hasLinkWarning = is24GhzWifi || rtpStats.packetsLost > 0L
            Surface(
                color = Color.Black.copy(alpha = 0.62f),
                shape = RoundedCornerShape(20.dp),
                border = androidx.compose.foundation.BorderStroke(
                    1.dp,
                    if (hasLinkWarning) LovableDarkColors.warn.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.15f)
                ),
                modifier = Modifier
                    .displayCutoutPadding()
                    .padding(top = 16.dp)
                    .clickable {
                        showControls = true
                        revealTrigger++
                    }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (hasLinkWarning) LovableDarkColors.warn else LovableDarkColors.accent)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    val resText = videoFormat?.let { "${it.width}×${it.height}" } ?: selectedResolution.title
                    val tapModeLabel = when {
                        !isTouchEnabled -> "Touch Off"
                        uibcState.isConnected -> if (uibcState.isSmartDoubleClickEnabled) "⚡ Open Apps" else "🖱️ 1x Click"
                        uibcState.isNegotiated -> "Connecting…"
                        else -> "No Link"
                    }
                    val bandSuffix = if (is24GhzWifi) " • 2.4 GHz" else ""
                    val lossSuffix = if (rtpStats.packetsLost > 0L) " • ${rtpStats.packetsLost} lost" else ""
                    Text(
                        text = "Connected • $resText • $streamFps FPS$bandSuffix$lossSuffix • ${latencyProfile.shortLabel} • UIBC: $tapModeLabel",
                        color = Color.White.copy(alpha = 0.92f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // Expanded Floating Controls Bar (Tap visible pill to expand; auto-hides with pill)
        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Surface(
                modifier = Modifier
                    .displayCutoutPadding()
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

                    if (is24GhzWifi || rtpStats.packetsLost > 0L) {
                        val badgeLabel = buildString {
                            if (is24GhzWifi) {
                                append(if (wifiFrequencyMhz > 0) "2.4 GHz (${wifiFrequencyMhz} MHz)" else "2.4 GHz")
                            }
                            if (rtpStats.packetsLost > 0L) {
                                if (isNotEmpty()) append(" • ")
                                append("${rtpStats.packetsLost} lost")
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = LovableDarkColors.warn.copy(alpha = 0.16f),
                            border = androidx.compose.foundation.BorderStroke(1.dp, LovableDarkColors.warn.copy(alpha = 0.45f))
                        ) {
                            Text(
                                text = badgeLabel,
                                color = LovableDarkColors.warn,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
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
