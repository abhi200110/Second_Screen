package com.example.pad2display.uibc

/**
 * Pure, Android-independent input & overlay-reveal routing logic for FullscreenPlayerScreen.
 * Extracted so stylus/palm transitions and top-edge notification-bar reveal gestures
 * can be verified directly with JVM unit tests.
 */
object FullscreenOverlayGesture {
    /**
     * Returns true when a finger (never a stylus) swipes downward from the top edge
     * of the screen — indicating the user is trying to pull down or access the
     * notification bar.
     */
    fun isTopEdgeRevealSwipe(
        downX: Float,
        downY: Float,
        currentX: Float,
        currentY: Float,
        isFinger: Boolean,
        topZonePx: Float,
        minSwipeDownPx: Float
    ): Boolean {
        if (!isFinger || topZonePx <= 0f || minSwipeDownPx <= 0f) return false
        if (downY > topZonePx) return false
        val dy = currentY - downY
        val dx = kotlin.math.abs(currentX - downX)
        return dy >= minSwipeDownPx && dy > dx * 1.2f
    }
}

sealed interface StylusPalmAction {
    data object None : StylusPalmAction
    data class StylusDown(val pointerId: Int) : StylusPalmAction
    data class StylusMove(val pointerId: Int) : StylusPalmAction
    data class StylusUp(val pointerId: Int) : StylusPalmAction
    data object ScheduleLongPress : StylusPalmAction
    data object CancelLongPressAndDragMove : StylusPalmAction
    data object FinishTouchDrag : StylusPalmAction
    data object FinishLongPress : StylusPalmAction
    data object FinishTap : StylusPalmAction
}

/**
 * Tracks active stylus vs. palm/finger pointers across single- and multi-pointer transitions.
 * Prevents stuck Windows Pen HID Tip Switch (down=1) when a stylus lifts while a palm remains
 * on screen, and cancels any lingering finger long-press job when a stylus engages.
 */
class StylusPalmStateMachine {
    var activeStylusPointerId: Int = -1
        private set
    var isDragging: Boolean = false
        private set
    var longPressTriggered: Boolean = false
        private set
    var cancelLongPressPending: Boolean = false
        private set

    fun reset() {
        activeStylusPointerId = -1
        isDragging = false
        longPressTriggered = false
        cancelLongPressPending = false
    }

    fun onLongPressFired() {
        longPressTriggered = true
    }

    fun onTouchMovePastSlop(): StylusPalmAction {
        if (longPressTriggered) return StylusPalmAction.None
        cancelLongPressPending = true
        isDragging = true
        return StylusPalmAction.CancelLongPressAndDragMove
    }

    fun onSingleStylusAction(action: Int, pointerId: Int): StylusPalmAction {
        cancelLongPressPending = true
        return when (action) {
            ACTION_DOWN -> {
                longPressTriggered = false
                isDragging = true
                activeStylusPointerId = pointerId
                StylusPalmAction.StylusDown(pointerId)
            }
            ACTION_MOVE -> {
                activeStylusPointerId = pointerId
                StylusPalmAction.StylusMove(pointerId)
            }
            ACTION_UP, ACTION_CANCEL -> {
                activeStylusPointerId = -1
                isDragging = false
                StylusPalmAction.StylusUp(pointerId)
            }
            else -> StylusPalmAction.None
        }
    }

    fun onMultiOrTouchAction(
        action: Int,
        actionPointerId: Int,
        actionIsStylus: Boolean,
        primaryPointerId: Int,
        primaryIsStylus: Boolean,
        longPressEnabled: Boolean
    ): StylusPalmAction {
        cancelLongPressPending = false
        return when (action) {
            ACTION_POINTER_DOWN -> {
                cancelLongPressPending = true
                if (actionIsStylus) {
                    activeStylusPointerId = actionPointerId
                    isDragging = true
                    StylusPalmAction.StylusDown(actionPointerId)
                } else {
                    StylusPalmAction.None
                }
            }
            ACTION_POINTER_UP -> {
                cancelLongPressPending = true
                if (actionIsStylus || actionPointerId == activeStylusPointerId) {
                    activeStylusPointerId = -1
                    isDragging = false
                    StylusPalmAction.StylusUp(actionPointerId)
                } else {
                    StylusPalmAction.None
                }
            }
            ACTION_DOWN -> {
                longPressTriggered = false
                if (primaryIsStylus) {
                    cancelLongPressPending = true
                    activeStylusPointerId = primaryPointerId
                    isDragging = true
                    StylusPalmAction.StylusDown(primaryPointerId)
                } else {
                    isDragging = false
                    cancelLongPressPending = true
                    if (longPressEnabled) StylusPalmAction.ScheduleLongPress else StylusPalmAction.None
                }
            }
            ACTION_MOVE -> {
                if (primaryIsStylus) {
                    cancelLongPressPending = true
                    activeStylusPointerId = primaryPointerId
                    StylusPalmAction.StylusMove(primaryPointerId)
                } else {
                    StylusPalmAction.None
                }
            }
            ACTION_UP -> {
                cancelLongPressPending = true
                when {
                    primaryIsStylus || primaryPointerId == activeStylusPointerId -> {
                        activeStylusPointerId = -1
                        isDragging = false
                        StylusPalmAction.StylusUp(primaryPointerId)
                    }
                    longPressTriggered -> {
                        longPressTriggered = false
                        isDragging = false
                        StylusPalmAction.FinishLongPress
                    }
                    isDragging -> {
                        isDragging = false
                        StylusPalmAction.FinishTouchDrag
                    }
                    else -> StylusPalmAction.FinishTap
                }
            }
            ACTION_CANCEL -> {
                cancelLongPressPending = true
                when {
                    primaryIsStylus || primaryPointerId == activeStylusPointerId -> {
                        activeStylusPointerId = -1
                        isDragging = false
                        StylusPalmAction.StylusUp(primaryPointerId)
                    }
                    longPressTriggered -> {
                        longPressTriggered = false
                        isDragging = false
                        StylusPalmAction.FinishLongPress
                    }
                    isDragging -> {
                        isDragging = false
                        StylusPalmAction.FinishTouchDrag
                    }
                    else -> StylusPalmAction.None
                }
            }
            else -> StylusPalmAction.None
        }
    }

    companion object {
        // Mirror android.view.MotionEvent action constants so this class stays JVM-testable
        const val ACTION_DOWN = 0
        const val ACTION_UP = 1
        const val ACTION_MOVE = 2
        const val ACTION_CANCEL = 3
        const val ACTION_POINTER_DOWN = 5
        const val ACTION_POINTER_UP = 6
    }
}
