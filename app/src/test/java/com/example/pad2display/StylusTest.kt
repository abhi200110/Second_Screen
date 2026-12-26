package com.example.pad2display

import com.example.pad2display.uibc.TouchPointer
import com.example.pad2display.uibc.UibcProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Comprehensive unit test suite for Active Stylus Pressure & Tilt Support (Milestone 13).
 * Validates Windows Pen Digitizer HID Report Descriptor (Report ID 2),
 * 12-bit pressure scaling (0..4095), signed 8-bit tilt angles (-90°..+90°),
 * and hover / in-range status reporting.
 */
class StylusTest {

    @Test
    fun testWindowsPenReportDescriptorIntegrity() {
        val desc = UibcProtocol.WINDOWS_PEN_REPORT_DESCRIPTOR
        assertNotNull("Pen report descriptor must exist", desc)
        assertEquals(92, desc.size)

        // Verify Usage Page (Digitizers = 0x0D)
        assertEquals(0x05.toByte(), desc[0])
        assertEquals(0x0D.toByte(), desc[1])

        // Verify Usage (Pen = 0x02)
        assertEquals(0x09.toByte(), desc[2])
        assertEquals(0x02.toByte(), desc[3])

        // Verify Report ID (2)
        assertEquals(0x85.toByte(), desc[6])
        assertEquals(0x02.toByte(), desc[7])

        // Verify Usage (Stylus = 0x20)
        assertEquals(0x09.toByte(), desc[8])
        assertEquals(0x20.toByte(), desc[9])
    }

    @Test
    fun testBuildHidcPenReportPacketDrawingStroke() {
        val normX = 960
        val normY = 540
        val pressure = 0.5f // 50% pressure
        val tiltX = 30.0f
        val tiltY = -15.0f

        val packet = UibcProtocol.buildHidcPenReportPacket(
            isDown = true,
            inRange = true,
            isBarrel = false,
            isEraser = false,
            normX = normX,
            normY = normY,
            pressure = pressure,
            tiltXDeg = tiltX,
            tiltYDeg = tiltY,
            videoWidth = 1920,
            videoHeight = 1080
        )

        assertNotNull(packet)
        assertTrue(packet.size >= 19)

        // UIBC Header per WFD Spec 4.11.1:
        // Octet 0: Version 0, T=0, Reserved (4 bits) -> 0x00
        assertEquals(0x00.toByte(), packet[0])
        // Octet 1: Reserved (4 bits) | Input Category HIDC (0x01) -> 0x01
        assertEquals(0x01.toByte(), packet[1])

        // HIDC Header starts at index 4 (no timestamp):
        // Path = USB (1)
        assertEquals(0x01.toByte(), packet[4])
        // Type = SingleTouch / Pen (2)
        assertEquals(0x02.toByte(), packet[5])
        // Usage = Input Report (0)
        assertEquals(0x00.toByte(), packet[6])
        // Report Length = 10
        val reportLen = ((packet[7].toInt() and 0xFF) shl 8) or (packet[8].toInt() and 0xFF)
        assertEquals(10, reportLen)

        // Pen Report (starts at index 9):
        val reportOffset = 9
        // Byte 0: Report ID (0x02)
        assertEquals(0x02.toByte(), packet[reportOffset])
        // Byte 1: Status Byte -> Tip Switch (0x01) | In Range (0x10) = 0x11
        assertEquals(0x11.toByte(), packet[reportOffset + 1])

        // Bytes 2-3: X coordinate (16-bit little endian) -> 16383 (0x3FFF)
        val rawX = (packet[reportOffset + 2].toInt() and 0xFF) or ((packet[reportOffset + 3].toInt() and 0xFF) shl 8)
        assertEquals(16383, rawX)

        // Bytes 4-5: Y coordinate (16-bit little endian) -> 16383 (0x3FFF)
        val rawY = (packet[reportOffset + 4].toInt() and 0xFF) or ((packet[reportOffset + 5].toInt() and 0xFF) shl 8)
        assertEquals(16383, rawY)

        // Bytes 6-7: Tip Pressure (16-bit little endian) -> 0.5 * 4095 = 2047
        val rawPressure = (packet[reportOffset + 6].toInt() and 0xFF) or ((packet[reportOffset + 7].toInt() and 0xFF) shl 8)
        assertEquals(2047, rawPressure)

        // Byte 8: X Tilt (signed 8-bit) -> 30
        assertEquals(30.toByte(), packet[reportOffset + 8])

        // Byte 9: Y Tilt (signed 8-bit) -> -15
        assertEquals((-15).toByte(), packet[reportOffset + 9])
    }

    @Test
    fun testBuildHidcPenReportPacketHover() {
        val packet = UibcProtocol.buildHidcPenReportPacket(
            isDown = false,
            inRange = true,
            isBarrel = false,
            isEraser = false,
            normX = 400,
            normY = 300,
            pressure = 0.0f,
            tiltXDeg = 0.0f,
            tiltYDeg = 0.0f
        )

        val reportOffset = 9
        // Status Byte: In Range only (0x10), Tip Switch = 0
        assertEquals(0x10.toByte(), packet[reportOffset + 1])

        // Pressure should be 0 when hovering
        val rawPressure = (packet[reportOffset + 6].toInt() and 0xFF) or ((packet[reportOffset + 7].toInt() and 0xFF) shl 8)
        assertEquals(0, rawPressure)
    }

    @Test
    fun testBuildHidcPenReportPacketBarrelSwitchAndEraser() {
        val packet = UibcProtocol.buildHidcPenReportPacket(
            isDown = true,
            inRange = true,
            isBarrel = true,
            isEraser = true,
            normX = 100,
            normY = 100,
            pressure = 1.0f,
            tiltXDeg = 0.0f,
            tiltYDeg = 0.0f
        )

        val reportOffset = 9
        // Tip Switch (0x01) | Barrel Switch (0x02) | Eraser (0x04) | Invert (0x08) | In Range (0x10) = 0x1F
        assertEquals(0x1F.toByte(), packet[reportOffset + 1])

        // Full pressure (1.0f) = 4095
        val rawPressure = (packet[reportOffset + 6].toInt() and 0xFF) or ((packet[reportOffset + 7].toInt() and 0xFF) shl 8)
        assertEquals(4095, rawPressure)
    }

    @Test
    fun testBuildHidcPenReportPacketLiftoff() {
        val packet = UibcProtocol.buildHidcPenReportPacket(
            isDown = false,
            inRange = false,
            isBarrel = false,
            isEraser = false,
            normX = 500,
            normY = 500,
            pressure = 0.0f,
            tiltXDeg = 0.0f,
            tiltYDeg = 0.0f
        )

        val reportOffset = 9
        // Status Byte: 0x00 when completely lifted off and out of hover range
        assertEquals(0x00.toByte(), packet[reportOffset + 1])
    }

    @Test
    fun testTouchPointerStylusFields() {
        val pointer = TouchPointer(
            pointerId = 1,
            x = 800,
            y = 600,
            isStylus = true,
            pressure = 0.85f,
            tiltXDeg = 45.0f,
            tiltYDeg = -30.0f,
            isEraser = false,
            isBarrelSwitch = true,
            inRange = true
        )

        assertTrue(pointer.isStylus)
        assertEquals(0.85f, pointer.pressure, 0.001f)
        assertEquals(45.0f, pointer.tiltXDeg, 0.001f)
        assertEquals(-30.0f, pointer.tiltYDeg, 0.001f)
        assertTrue(pointer.isBarrelSwitch)
        assertTrue(pointer.inRange)
    }

    @Test
    fun testStylusPalmStateMachineLiftingStylusWithPalmDown() {
        val sm = com.example.pad2display.uibc.StylusPalmStateMachine()

        val down = sm.onSingleStylusAction(com.example.pad2display.uibc.StylusPalmStateMachine.ACTION_DOWN, pointerId = 7)
        assertEquals(com.example.pad2display.uibc.StylusPalmAction.StylusDown(7), down)
        assertEquals(7, sm.activeStylusPointerId)
        assertTrue(sm.isDragging)

        // Palm touches down (pointerId=2) -> must cancel any pending long press without clearing stylus
        val palmDown = sm.onMultiOrTouchAction(
            action = com.example.pad2display.uibc.StylusPalmStateMachine.ACTION_POINTER_DOWN,
            actionPointerId = 2,
            actionIsStylus = false,
            primaryPointerId = 7,
            primaryIsStylus = true,
            longPressEnabled = true
        )
        assertEquals(com.example.pad2display.uibc.StylusPalmAction.None, palmDown)
        assertTrue(sm.cancelLongPressPending)
        assertEquals(7, sm.activeStylusPointerId)

        // Stylus lifts while palm stays on screen -> MUST emit StylusUp(7) and reset activeStylusPointerId
        val stylusUp = sm.onMultiOrTouchAction(
            action = com.example.pad2display.uibc.StylusPalmStateMachine.ACTION_POINTER_UP,
            actionPointerId = 7,
            actionIsStylus = true,
            primaryPointerId = 7,
            primaryIsStylus = true,
            longPressEnabled = true
        )
        assertEquals(com.example.pad2display.uibc.StylusPalmAction.StylusUp(7), stylusUp)
        assertEquals(-1, sm.activeStylusPointerId)
        assertTrue(!sm.isDragging)
    }

    @Test
    fun testStylusPalmStateMachineCancelsFingerLongPressOnStylus() {
        val sm = com.example.pad2display.uibc.StylusPalmStateMachine()

        // Finger rests first -> schedules long press
        val fingerDown = sm.onMultiOrTouchAction(
            action = com.example.pad2display.uibc.StylusPalmStateMachine.ACTION_DOWN,
            actionPointerId = 1,
            actionIsStylus = false,
            primaryPointerId = 1,
            primaryIsStylus = false,
            longPressEnabled = true
        )
        assertEquals(com.example.pad2display.uibc.StylusPalmAction.ScheduleLongPress, fingerDown)

        // Stylus touches down -> cancels long press & emits StylusDown
        val stylusDown = sm.onMultiOrTouchAction(
            action = com.example.pad2display.uibc.StylusPalmStateMachine.ACTION_POINTER_DOWN,
            actionPointerId = 9,
            actionIsStylus = true,
            primaryPointerId = 1,
            primaryIsStylus = false,
            longPressEnabled = true
        )
        assertEquals(com.example.pad2display.uibc.StylusPalmAction.StylusDown(9), stylusDown)
        assertTrue(sm.cancelLongPressPending)
        assertEquals(9, sm.activeStylusPointerId)

        // Palm lifts -> must NOT emit StylusUp
        val palmUp = sm.onMultiOrTouchAction(
            action = com.example.pad2display.uibc.StylusPalmStateMachine.ACTION_POINTER_UP,
            actionPointerId = 1,
            actionIsStylus = false,
            primaryPointerId = 1,
            primaryIsStylus = false,
            longPressEnabled = true
        )
        assertEquals(com.example.pad2display.uibc.StylusPalmAction.None, palmUp)
        assertEquals(9, sm.activeStylusPointerId)

        // Stylus lifts -> emits StylusUp(9)
        val stylusUp = sm.onSingleStylusAction(com.example.pad2display.uibc.StylusPalmStateMachine.ACTION_UP, pointerId = 9)
        assertEquals(com.example.pad2display.uibc.StylusPalmAction.StylusUp(9), stylusUp)
        assertEquals(-1, sm.activeStylusPointerId)
    }

    @Test
    fun testTopEdgeRevealSwipeDetection() {
        val topZone = 120f
        val minSwipe = 60f

        // Valid downward finger swipe from top edge reveals overlay pill
        assertTrue(
            com.example.pad2display.uibc.FullscreenOverlayGesture.isTopEdgeRevealSwipe(
                downX = 1000f, downY = 20f, currentX = 1008f, currentY = 120f,
                isFinger = true, topZonePx = topZone, minSwipeDownPx = minSwipe
            )
        )
        // Stylus swipe from top edge must NOT reveal overlay pill
        assertTrue(
            !com.example.pad2display.uibc.FullscreenOverlayGesture.isTopEdgeRevealSwipe(
                downX = 1000f, downY = 20f, currentX = 1000f, currentY = 150f,
                isFinger = false, topZonePx = topZone, minSwipeDownPx = minSwipe
            )
        )
        // Mid-screen finger swipe down must NOT reveal overlay pill
        assertTrue(
            !com.example.pad2display.uibc.FullscreenOverlayGesture.isTopEdgeRevealSwipe(
                downX = 1000f, downY = 300f, currentX = 1000f, currentY = 460f,
                isFinger = true, topZonePx = topZone, minSwipeDownPx = minSwipe
            )
        )
        // Horizontal drag along top edge (e.g., Windows title bar) must NOT reveal overlay pill
        assertTrue(
            !com.example.pad2display.uibc.FullscreenOverlayGesture.isTopEdgeRevealSwipe(
                downX = 500f, downY = 20f, currentX = 700f, currentY = 90f,
                isFinger = true, topZonePx = topZone, minSwipeDownPx = minSwipe
            )
        )
    }
}

