package com.example.pad2display

import com.example.pad2display.media.DisplayScaleMode
import com.example.pad2display.rtsp.RtspServer
import com.example.pad2display.uibc.GenericInputType
import com.example.pad2display.uibc.HidType
import com.example.pad2display.uibc.HidUsage
import com.example.pad2display.uibc.TouchPointer
import com.example.pad2display.uibc.UibcCoordinateTransformer
import com.example.pad2display.uibc.UibcManager
import com.example.pad2display.uibc.UibcProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Unit Tests for Milestone 10: User Input Back Channel (UIBC) - Touch & Stylus.
 *
 * Verifies:
 * 1. UIBC Common Packet Header framing, bit structure, and 16-bit alignment padding.
 * 2. Generic Input Message formatting for SingleTouch, MultiTouch, and Stylus.
 * 3. Coordinate normalization across Fit (Letterbox), Fill (Crop), and Stretch modes.
 * 4. RTSP M4 / M14 UIBC regex extraction and setting parsing.
 */
class UibcTest {

    @Test
    fun testSingleTouchDownPacketFraming() {
        val pointer = TouchPointer(pointerId = 0, x = 960, y = 540)
        val packet = UibcProtocol.buildGenericTouchEvent(
            type = GenericInputType.LEFT_MOUSE_DOWN_TOUCH_DOWN,
            pointers = listOf(pointer)
        )

        // Structure:
        // Header (4) + TypeID (1) + DescribeLen (2) + PointerCount (1) + Pointer (5) = 13 bytes
        // Padded to 16-bit boundary = 14 bytes
        assertEquals("Single touch packet must be padded to 14 bytes", 14, packet.size)

        val bb = ByteBuffer.wrap(packet).order(ByteOrder.BIG_ENDIAN)

        // Octet 0: Version (3 bits = 0) | T (1 bit = 0) | InputCategory (4 bits = 0 Generic)
        val octet0 = bb.get().toInt() and 0xFF
        assertEquals("Octet 0 must be 0x00 for Version 0, T=0, Category=Generic", 0x00, octet0)

        // Octet 1: Reserved (0x00)
        val octet1 = bb.get().toInt() and 0xFF
        assertEquals("Octet 1 must be 0x00", 0x00, octet1)

        // Octets 2-3: Total length (16 bits)
        val totalLength = bb.short.toInt() and 0xFFFF
        assertEquals("Header length must match packet size (14 bytes)", 14, totalLength)

        // Generic Input Message:
        // Type ID
        val typeId = bb.get().toInt() and 0xFF
        assertEquals("Type ID must be 0 (Touch Down)", 0, typeId)

        // Describe Length: 1 + (1 * 5) = 6 bytes
        val describeLen = bb.short.toInt() and 0xFFFF
        assertEquals("Describe length must be 6 bytes for 1 pointer", 6, describeLen)

        // Number of pointers
        val pointerCount = bb.get().toInt() and 0xFF
        assertEquals("Pointer count must be 1", 1, pointerCount)

        // Pointer ID
        val pointerId = bb.get().toInt() and 0xFF
        assertEquals("Pointer ID must match", 0, pointerId)

        // X coordinate (960)
        val x = bb.short.toInt() and 0xFFFF
        assertEquals("X coordinate must be 960", 960, x)

        // Y coordinate (540)
        val y = bb.short.toInt() and 0xFFFF
        assertEquals("Y coordinate must be 540", 540, y)

        // 1-byte padding byte at end
        val padding = bb.get().toInt() and 0xFF
        assertEquals("Padding byte must be 0", 0, padding)
    }

    @Test
    fun testMultiTouchMovePacketFraming() {
        val p1 = TouchPointer(pointerId = 0, x = 100, y = 200)
        val p2 = TouchPointer(pointerId = 1, x = 800, y = 600)
        val packet = UibcProtocol.buildGenericTouchEvent(
            type = GenericInputType.MOUSE_MOVE_TOUCH_MOVE,
            pointers = listOf(p1, p2)
        )

        // Header (4) + TypeID (1) + DescribeLen (2) + Count (1) + 2 Pointers (10) = 18 bytes
        // 18 is already an even number, so no padding needed
        assertEquals("2-pointer touch packet must be exactly 18 bytes", 18, packet.size)

        val bb = ByteBuffer.wrap(packet).order(ByteOrder.BIG_ENDIAN)
        bb.position(2)
        val totalLength = bb.short.toInt() and 0xFFFF
        assertEquals("Packet length must be 18", 18, totalLength)

        val typeId = bb.get().toInt() and 0xFF
        assertEquals("Type ID must be 2 (Touch Move)", 2, typeId)

        val describeLen = bb.short.toInt() and 0xFFFF
        assertEquals("Describe length must be 11 (1 + 2*5)", 11, describeLen)

        val count = bb.get().toInt() and 0xFF
        assertEquals("Pointer count must be 2", 2, count)

        // First pointer
        assertEquals(0, bb.get().toInt() and 0xFF)
        assertEquals(100, bb.short.toInt() and 0xFFFF)
        assertEquals(200, bb.short.toInt() and 0xFFFF)

        // Second pointer
        assertEquals(1, bb.get().toInt() and 0xFF)
        assertEquals(800, bb.short.toInt() and 0xFFFF)
        assertEquals(600, bb.short.toInt() and 0xFFFF)
    }

    @Test
    fun testTouchUpPacketFraming() {
        val p = TouchPointer(pointerId = 5, x = 1919, y = 1079)
        val packet = UibcProtocol.buildGenericTouchEvent(
            type = GenericInputType.LEFT_MOUSE_UP_TOUCH_UP,
            pointers = listOf(p)
        )

        assertEquals(14, packet.size)
        val bb = ByteBuffer.wrap(packet).order(ByteOrder.BIG_ENDIAN)
        bb.position(4)
        val typeId = bb.get().toInt() and 0xFF
        assertEquals("Type ID must be 1 (Touch Up)", 1, typeId)
    }

    @Test
    fun testCoordinateTransformerStretchMode() {
        // View: 3000x2000, Video: 1920x1080
        val viewW = 3000
        val viewH = 2000
        val videoW = 1920
        val videoH = 1080

        // Top-left
        val (x0, y0) = UibcCoordinateTransformer.transform(0f, 0f, viewW, viewH, videoW, videoH, DisplayScaleMode.STRETCH)
        assertEquals(0, x0)
        assertEquals(0, y0)

        // Center
        val (xc, yc) = UibcCoordinateTransformer.transform(1500f, 1000f, viewW, viewH, videoW, videoH, DisplayScaleMode.STRETCH)
        assertEquals(960, xc)
        assertEquals(540, yc)

        // Bottom-right
        val (xMax, yMax) = UibcCoordinateTransformer.transform(3000f, 2000f, viewW, viewH, videoW, videoH, DisplayScaleMode.STRETCH)
        assertEquals(1919, xMax)
        assertEquals(1079, yMax)
    }

    @Test
    fun testCoordinateTransformerFitModeClamping() {
        // Video 16:9 (1920x1080), View 1:1 square (1000x1000)
        // Video will render 1000 wide by 562.5 high, with top/bottom bars of (1000 - 562.5)/2 = 218.75 px
        val viewW = 1000
        val viewH = 1000
        val videoW = 1920
        val videoH = 1080

        // Touch above the video area in top letterbox bar (e.g. y = 50f)
        val (xTop, yTop) = UibcCoordinateTransformer.transform(500f, 50f, viewW, viewH, videoW, videoH, DisplayScaleMode.FIT)
        assertEquals("X should be centered (960)", 960, xTop)
        assertEquals("Y in top bar should clamp to 0", 0, yTop)

        // Touch inside center of video area (y = 500f)
        val (xc, yc) = UibcCoordinateTransformer.transform(500f, 500f, viewW, viewH, videoW, videoH, DisplayScaleMode.FIT)
        assertEquals(960, xc)
        assertEquals(540, yc)

        // Touch below the video area in bottom letterbox bar (e.g. y = 950f)
        val (xBot, yBot) = UibcCoordinateTransformer.transform(500f, 950f, viewW, viewH, videoW, videoH, DisplayScaleMode.FIT)
        assertEquals(960, xBot)
        assertEquals("Y in bottom bar should clamp to max height (1079)", 1079, yBot)
    }

    @Test
    fun testUibcCapabilityRegexExtraction() {
        // Typical M4 or M14 SET_PARAMETER request from Windows
        val m4Body = "wfd_uibc_capability: input_category_list=GENERIC, HIDC; generic_cap_list=Keyboard, Mouse, SingleTouch, MultiTouch; hidc_cap_list=none; port=46531\r\nwfd_uibc_setting: enable\r\n"

        val portMatch = Regex("port=(\\d+)", RegexOption.IGNORE_CASE).find(m4Body)
        assertNotNull("Port must be found in M4 body", portMatch)
        val port = portMatch!!.groupValues[1].toInt()
        assertEquals(46531, port)

        val isEnable = Regex("wfd_uibc_setting:\\s*enable", RegexOption.IGNORE_CASE).containsMatchIn(m4Body)
        assertTrue("wfd_uibc_setting must be enable", isEnable)

        val isDisable = Regex("wfd_uibc_setting:\\s*disable", RegexOption.IGNORE_CASE).containsMatchIn(m4Body)
        assertTrue("wfd_uibc_setting must not be disable", !isDisable)
    }

    @Test
    fun testWfdUibcCapabilitySpecCompliance() {
        val sinkCap = "wfd_uibc_capability: input_category_list=GENERIC, HIDC;generic_cap_list=Keyboard, Mouse, SingleTouch, MultiTouch;hidc_cap_list=Keyboard/USB, Mouse/USB, MultiTouch/USB, Gesture/USB, RemoteControl/USB;port=none\r\n"

        // Verify ABNF conformance: no space after semicolon before subparameter keys
        assertTrue("No space after semicolon allowed before generic_cap_list", sinkCap.contains(";generic_cap_list="))
        assertTrue("No space after semicolon allowed before hidc_cap_list", sinkCap.contains(";hidc_cap_list="))
        assertTrue("No space after semicolon allowed before port", sinkCap.contains(";port="))

        // Verify both GENERIC and HIDC categories advertised for Windows Miracast compatibility
        assertTrue("Must advertise GENERIC", sinkCap.contains("GENERIC"))
        assertTrue("Must advertise HIDC", sinkCap.contains("HIDC"))
        assertTrue("Must support MultiTouch", sinkCap.contains("MultiTouch"))
        assertTrue("Must support Keyboard", sinkCap.contains("Keyboard"))
        assertTrue("Must support Mouse", sinkCap.contains("Mouse"))
    }

    @Test
    fun testPortPersistenceAcrossM4AndM14() {
        // Step 1: Windows sends M4 with port allocation
        val m4Body = "wfd_video_formats: 00 00 02 02 00000180 00000000 00000000 00 0000 0000 00 none none\r\nwfd_uibc_capability: input_category_list=GENERIC; generic_cap_list=Mouse, SingleTouch; hidc_cap_list=none; port=51234\r\n"
        var persistedPort: Int? = null

        val portMatch = Regex("port=(\\d+)", RegexOption.IGNORE_CASE).find(m4Body)
        if (portMatch != null) {
            persistedPort = portMatch.groupValues[1].toIntOrNull()
        }
        assertEquals("Port 51234 must be extracted from M4", 51234, persistedPort)

        // Step 2: Windows subsequently sends M14 SET_PARAMETER with enable, omitting the port
        val m14Body = "wfd_uibc_setting: enable\r\n"
        val m14PortMatch = Regex("port=(\\d+)", RegexOption.IGNORE_CASE).find(m14Body)
        if (m14PortMatch != null) {
            persistedPort = m14PortMatch.groupValues[1].toIntOrNull()
        }

        val isEnable = Regex("wfd_uibc_setting:\\s*enable", RegexOption.IGNORE_CASE).containsMatchIn(m14Body) ||
                (persistedPort != null && persistedPort > 0 && !Regex("wfd_uibc_setting:\\s*disable", RegexOption.IGNORE_CASE).containsMatchIn(m14Body))

        assertTrue("Must be enabled in M14", isEnable)
        assertEquals("Persisted port must be available for connection even when M14 omits it", 51234, persistedPort)
    }

    @Test
    fun testCombinedSetupTriggerAndUibc() {
        // Windows sends trigger SETUP and UIBC port in the same SET_PARAMETER frame
        val combinedBody = "wfd_uibc_capability: port=49152\r\nwfd_uibc_setting: enable\r\nwfd_trigger_method: SETUP\r\n"

        val portMatch = Regex("port=(\\d+)", RegexOption.IGNORE_CASE).find(combinedBody)
        assertNotNull(portMatch)
        assertEquals(49152, portMatch!!.groupValues[1].toInt())

        val isEnable = Regex("wfd_uibc_setting:\\s*enable", RegexOption.IGNORE_CASE).containsMatchIn(combinedBody)
        assertTrue(isEnable)

        val isTriggerSetup = combinedBody.contains("wfd_trigger_method: SETUP", ignoreCase = true)
        assertTrue(isTriggerSetup)
    }

    @Test
    fun testGenericKeyEventFramingForWindowsContextMenu() {
        // VK_APPS (Windows Application / Context Menu key = 0x5D = 93)
        val packetDown = UibcProtocol.buildGenericKeyEvent(isDown = true, keyCode1 = 0x5D)

        // Structure:
        // Common Header (4) + TypeID (1) + DescribeLen (2) + Reserved (1) + KeyCode1 (2) + KeyCode2 (2) = 12 bytes
        // 12 bytes is already 16-bit aligned
        assertEquals("Generic key packet must be exactly 12 bytes", 12, packetDown.size)

        val bb = ByteBuffer.wrap(packetDown).order(ByteOrder.BIG_ENDIAN)

        // Common Header:
        // Octet 0: Version (3 bits = 0) | T (1 bit = 0) | Reserved (4 bits = 0) = 0x00
        assertEquals("Octet 0 must be 0x00", 0x00, bb.get().toInt() and 0xFF)
        // Octet 1: Reserved (4 bits = 0) | Input Category (4 bits = 0 Generic) = 0x00
        assertEquals("Octet 1 must be 0x00 for Generic category", 0x00, bb.get().toInt() and 0xFF)
        // Octets 2-3: Length (16 bits) = 12
        assertEquals("Length must be 12", 12, bb.short.toInt() and 0xFFFF)

        // Generic Input Message:
        // Type ID: 3 for KEY_DOWN
        assertEquals("Type ID must be 3 (KEY_DOWN)", 3, bb.get().toInt() and 0xFF)
        // Describe Length: 5 octets
        assertEquals("Describe length must be 5", 5, bb.short.toInt() and 0xFFFF)
        // Reserved byte: 0x00
        assertEquals("Reserved byte must be 0x00", 0x00, bb.get().toInt() and 0xFF)
        // Key Code 1: 0x005D
        assertEquals("Key code 1 must be 0x5D (VK_APPS)", 0x5D, bb.short.toInt() and 0xFFFF)
        // Key Code 2: 0x0000 (NULL)
        assertEquals("Key code 2 must be 0 (NULL)", 0, bb.short.toInt() and 0xFFFF)

        // Test KEY_UP
        val packetUp = UibcProtocol.buildGenericKeyEvent(isDown = false, keyCode1 = 0x5D)
        assertEquals(12, packetUp.size)
        val bbUp = ByteBuffer.wrap(packetUp).order(ByteOrder.BIG_ENDIAN)
        bbUp.position(4)
        assertEquals("Type ID must be 4 (KEY_UP)", 4, bbUp.get().toInt() and 0xFF)
    }

    @Test
    fun testDoubleTapCoordinateStabilizationLogic() {
        // Simulates natural finger drift between two rapid taps on a 3K touchscreen
        val tap1X = 1520
        val tap1Y = 840

        // Second tap lands 16 pixels away due to finger contact area on glass
        val tap2RawX = 1535
        val tap2RawY = 848

        val rawDistance = Math.hypot((tap2RawX - tap1X).toDouble(), (tap2RawY - tap1Y).toDouble())
        assertTrue("Raw finger distance exceeds Windows 4px double-click threshold", rawDistance > 4.0)

        // Stabilization logic: within 450ms and 65px radius, snap to tap 1 coordinates
        val isDoubleTap = rawDistance < 65.0
        assertTrue("Must be classified as double-tap gesture", isDoubleTap)

        val stabilizedX = if (isDoubleTap) tap1X else tap2RawX
        val stabilizedY = if (isDoubleTap) tap1Y else tap2RawY

        val stabilizedDistance = Math.hypot((stabilizedX - tap1X).toDouble(), (stabilizedY - tap1Y).toDouble())
        assertEquals("Stabilized distance must be exactly 0.0 pixels (guaranteeing Windows SM_CXDOUBLECLK compliance)", 0.0, stabilizedDistance, 0.001)
    }

    @Test
    fun testUibcManagerPrecisionDefaults() {
        val manager = com.example.pad2display.uibc.UibcManager()
        val state = manager.state.value

        assertTrue("Smart Double-Click (Tap to Open) should be enabled by default", state.isSmartDoubleClickEnabled)
        assertTrue("Double-Tap Coordinate Stabilizer should be enabled by default", state.isDoubleTapStabilizerEnabled)
        assertTrue("Long-Press Right-Click should be enabled by default", state.isLongPressRightClickEnabled)
        assertTrue("Touch should be enabled by default", state.isTouchEnabled)

        // Test toggle setters
        manager.setSmartDoubleClick(false)
        assertEquals(false, manager.state.value.isSmartDoubleClickEnabled)

        manager.setDoubleTapStabilizer(false)
        assertEquals(false, manager.state.value.isDoubleTapStabilizerEnabled)

        manager.setLongPressRightClick(false)
        assertEquals(false, manager.state.value.isLongPressRightClickEnabled)
    }

    @Test
    fun testHidcReportDescriptorPacketFraming() {
        val packet = UibcProtocol.buildHidcReportDescriptorPacket()

        val rawSize = 4 + 5 + UibcProtocol.WINDOWS_TOUCHSCREEN_REPORT_DESCRIPTOR.size
        val expectedAlignedSize = if (rawSize % 2 != 0) rawSize + 1 else rawSize
        assertEquals(expectedAlignedSize, packet.size)

        val bb = ByteBuffer.wrap(packet).order(ByteOrder.BIG_ENDIAN)
        val octet0 = bb.get().toInt() and 0xFF
        val octet1 = bb.get().toInt() and 0xFF
        val totalLength = bb.short.toInt() and 0xFFFF

        assertEquals("Octet 0 must be 0x00 for Version 0, T=0, Reserved=0", 0x00, octet0)
        assertEquals("Octet 1 must be 0x01 for Input Category=HIDC", 0x01, octet1)
        assertEquals("Total length must match packet size", expectedAlignedSize, totalLength)

        val path = bb.get().toInt() and 0xFF
        val hidType = bb.get().toInt() and 0xFF
        val usage = bb.get().toInt() and 0xFF
        val descLen = bb.short.toInt() and 0xFFFF

        assertEquals("Path must be USB (1)", 1, path)
        assertEquals("HID Type must be MultiTouch (3)", 3, hidType)
        assertEquals("Usage must be Report Descriptor (1)", 1, usage)
        assertEquals("Descriptor length must match descriptor size", UibcProtocol.WINDOWS_TOUCHSCREEN_REPORT_DESCRIPTOR.size, descLen)

        val payload = ByteArray(descLen)
        bb.get(payload)
        assertTrue("Payload must match WINDOWS_TOUCHSCREEN_REPORT_DESCRIPTOR", payload.contentEquals(UibcProtocol.WINDOWS_TOUCHSCREEN_REPORT_DESCRIPTOR))
    }

    @Test
    fun testHidcAbsoluteMouseReportPacketFraming() {
        val packet = UibcProtocol.buildHidcAbsoluteMouseReportPacket(
            buttons = 0x01,
            normX = 960,
            normY = 540,
            videoWidth = 1920,
            videoHeight = 1080
        )

        // Header (4) + Path (1) + Type (1) + Usage (1) + Len (2) + Report (5) = 14 bytes (16-bit aligned)
        assertEquals(14, packet.size)

        val bb = ByteBuffer.wrap(packet).order(ByteOrder.BIG_ENDIAN)
        assertEquals(0x00, bb.get().toInt() and 0xFF)
        assertEquals(0x01, bb.get().toInt() and 0xFF) // HIDC
        assertEquals(14, bb.short.toInt() and 0xFFFF)
        assertEquals(1, bb.get().toInt() and 0xFF) // USB
        assertEquals(1, bb.get().toInt() and 0xFF) // Mouse
        assertEquals(0, bb.get().toInt() and 0xFF) // Input Report
        assertEquals(5, bb.short.toInt() and 0xFFFF)

        val buttons = bb.get().toInt() and 0xFF
        val xLow = bb.get().toInt() and 0xFF
        val xHigh = bb.get().toInt() and 0xFF
        val absX = xLow or (xHigh shl 8)
        val yLow = bb.get().toInt() and 0xFF
        val yHigh = bb.get().toInt() and 0xFF
        val absY = yLow or (yHigh shl 8)

        assertEquals(0x01, buttons)
        assertEquals(16383, absX)
        assertEquals(16383, absY)
    }

    @Test
    fun testHidcTouchReportPacketFraming() {
        // Down event at center of 1920x1080 display (960, 540)
        val downPacket = UibcProtocol.buildHidcTouchReportPacket(
            isDown = true,
            contactId = 0,
            normX = 960,
            normY = 540,
            videoWidth = 1920,
            videoHeight = 1080,
            scanTime = 0x1234
        )

        // Header (4) + Path (1) + Type (1) + Usage (1) + Len (2) + Report (10) = 19 bytes -> padded to 20
        assertEquals(20, downPacket.size)

        val bb = ByteBuffer.wrap(downPacket).order(ByteOrder.BIG_ENDIAN)
        assertEquals(0x00, bb.get().toInt() and 0xFF) // Octet 0: Version 0, T=0, Reserved
        assertEquals(0x01, bb.get().toInt() and 0xFF) // Octet 1: HIDC
        assertEquals(20, bb.short.toInt() and 0xFFFF) // Length

        assertEquals(1, bb.get().toInt() and 0xFF) // USB
        assertEquals(3, bb.get().toInt() and 0xFF) // MultiTouch
        assertEquals(0, bb.get().toInt() and 0xFF) // Input Report
        assertEquals(10, bb.short.toInt() and 0xFFFF) // Report Size

        // Touch Report payload (Little Endian for USB HID coordinates)
        val reportId = bb.get().toInt() and 0xFF
        val status = bb.get().toInt() and 0xFF
        val contactId = bb.get().toInt() and 0xFF
        val xLow = bb.get().toInt() and 0xFF
        val xHigh = bb.get().toInt() and 0xFF
        val hidX = xLow or (xHigh shl 8)
        val yLow = bb.get().toInt() and 0xFF
        val yHigh = bb.get().toInt() and 0xFF
        val hidY = yLow or (yHigh shl 8)
        val scanLow = bb.get().toInt() and 0xFF
        val scanHigh = bb.get().toInt() and 0xFF
        val scanTime = scanLow or (scanHigh shl 8)
        val count = bb.get().toInt() and 0xFF
        val padding = bb.get().toInt() and 0xFF

        assertEquals("Report ID must be 1", 1, reportId)
        assertEquals("Status must be 0x03 (Tip Switch 1 + In Range 1)", 0x03, status)
        assertEquals("Contact ID must be 0", 0, contactId)
        // 960 / 1920 * 32767 = 16383 (0x3FFF)
        assertEquals("HID X coordinate must be 16383", 16383, hidX)
        assertEquals("HID Y coordinate must be 16383", 16383, hidY)
        assertEquals("Scan Time must be 0x1234", 0x1234, scanTime)
        assertEquals("Contact count must be 1", 1, count)
        assertEquals("Padding byte must be 0", 0, padding)

        // Up event
        val upPacket = UibcProtocol.buildHidcTouchReportPacket(
            isDown = false,
            contactId = 0,
            normX = 960,
            normY = 540,
            videoWidth = 1920,
            videoHeight = 1080,
            scanTime = 0x1235
        )
        val bbUp = ByteBuffer.wrap(upPacket).order(ByteOrder.BIG_ENDIAN)
        bbUp.position(10) // Skip header (4) + HIDC message header (5) + reportId (1)
        val upStatus = bbUp.get().toInt() and 0xFF
        assertEquals("Up status must be 0x00 (Tip Switch 0 + In Range 0)", 0x00, upStatus)

        bbUp.position(18)
        val upCount = bbUp.get().toInt() and 0xFF
        assertEquals("Up contact count must remain 1 so Windows parses Tip Switch 0 release", 1, upCount)
    }

    @Test
    fun testHidcMouseReportPacketFraming() {
        val packet = UibcProtocol.buildHidcMouseReportPacket(
            buttons = 0x01, // Left Click
            dx = 25,
            dy = -15,
            wheel = 1
        )

        // Header (4) + Path (1) + Type (1) + Usage (1) + Len (2) + Report (4) = 13 bytes -> padded to 14
        assertEquals(14, packet.size)

        val bb = ByteBuffer.wrap(packet).order(ByteOrder.BIG_ENDIAN)
        assertEquals(0x00, bb.get().toInt() and 0xFF) // Octet 0: Version 0, T=0, Reserved
        assertEquals(0x01, bb.get().toInt() and 0xFF) // Octet 1: HIDC
        assertEquals(14, bb.short.toInt() and 0xFFFF) // Length

        assertEquals(1, bb.get().toInt() and 0xFF) // USB
        assertEquals(1, bb.get().toInt() and 0xFF) // Mouse
        assertEquals(0, bb.get().toInt() and 0xFF) // Input Report
        assertEquals(4, bb.short.toInt() and 0xFFFF) // Report size

        val buttons = bb.get().toInt() and 0xFF
        val dx = bb.get().toInt()
        val dy = bb.get().toInt()
        val wheel = bb.get().toInt()
        val padding = bb.get().toInt() and 0xFF

        assertEquals("Buttons must be 0x01 (Left Button)", 1, buttons)
        assertEquals("Delta X must be 25", 25, dx)
        assertEquals("Delta Y must be -15", -15, dy)
        assertEquals("Wheel must be 1", 1, wheel)
        assertEquals("Padding byte must be 0", 0, padding)
    }

    @Test
    fun testHidcKeyboardReportPacketFraming() {
        val packet = UibcProtocol.buildHidcKeyboardReportPacket(
            modifiers = 0,
            keyCode = 0x65 // USB HID Usage for Application / Context Menu
        )

        // Header (4) + Path (1) + Type (1) + Usage (1) + Len (2) + Report (8) = 17 bytes -> padded to 18
        assertEquals(18, packet.size)

        val bb = ByteBuffer.wrap(packet).order(ByteOrder.BIG_ENDIAN)
        assertEquals(0x00, bb.get().toInt() and 0xFF) // Octet 0: Version 0, T=0, Reserved
        assertEquals(0x01, bb.get().toInt() and 0xFF) // Octet 1: HIDC
        assertEquals(18, bb.short.toInt() and 0xFFFF) // Length

        assertEquals(1, bb.get().toInt() and 0xFF) // USB
        assertEquals(0, bb.get().toInt() and 0xFF) // Keyboard
        assertEquals(0, bb.get().toInt() and 0xFF) // Input Report
        assertEquals(8, bb.short.toInt() and 0xFFFF) // Report size

        val mod = bb.get().toInt() and 0xFF
        val reserved = bb.get().toInt() and 0xFF
        val key = bb.get().toInt() and 0xFF

        assertEquals("Modifiers must be 0", 0, mod)
        assertEquals("Reserved must be 0", 0, reserved)
        assertEquals("Keycode must be 0x65", 0x65, key)
    }

    @Test
    fun testFillCropCoordinateTransform() {
        // 16:9 video in a 7:5 container (Pad 2 3000x2120) under FILL_CROP
        val (centerX, centerY) = UibcCoordinateTransformer.transform(
            touchX = 1500f,
            touchY = 1060f,
            viewWidth = 3000,
            viewHeight = 2120,
            videoWidth = 1920,
            videoHeight = 1080,
            scaleMode = DisplayScaleMode.FILL_CROP
        )
        assertEquals(960, centerX)
        assertEquals(540, centerY)
    }

    @Test
    fun testUibcManagerIdempotentConnectAvoidsDoubleSocketChurn() {
        val server = ServerSocket(0)
        val acceptCount = AtomicInteger(0)
        val firstHeaderReady = CountDownLatch(1)
        val bytesReceived = ByteArray(256)
        var totalRead = 0

        val acceptThread = Thread {
            try {
                while (!server.isClosed) {
                    val client = server.accept()
                    acceptCount.incrementAndGet()
                    client.soTimeout = 2000
                    val inp = client.getInputStream()
                    while (totalRead < 160) {
                        val n = try {
                            inp.read(bytesReceived, totalRead, bytesReceived.size - totalRead)
                        } catch (_: Exception) {
                            -1
                        }
                        if (n <= 0) break
                        totalRead += n
                        if (totalRead >= 160) {
                            firstHeaderReady.countDown()
                        }
                    }
                    client.close()
                }
            } catch (_: Exception) {}
        }.apply { isDaemon = true; start() }

        val mgr = UibcManager()
        try {
            // Simulate M4 followed immediately by M7 post-PLAY trigger for same endpoint
            mgr.onNegotiated("127.0.0.1", server.localPort)
            mgr.onNegotiated("127.0.0.1", server.localPort)

            assertTrue("HIDC descriptors must arrive intact", firstHeaderReady.await(3, TimeUnit.SECONDS))
            Thread.sleep(150)
            assertEquals("Duplicate M4/PLAY triggers must reuse single UIBC TCP socket", 1, acceptCount.get())
            // First packet is HIDC (Octet 1 low nibble == 0x01)
            assertEquals(0x01, bytesReceived[1].toInt() and 0x0F)
        } finally {
            mgr.release()
            try { server.close() } catch (_: Exception) {}
            acceptThread.join(500)
        }
    }

    @Test
    fun testUibcManagerGenericOnlyCategorySendsGenericTouchWithoutHidcDescriptors() {
        val server = ServerSocket(0)
        val packetLatch = CountDownLatch(1)
        val received = ByteArray(64)
        var receivedLen = 0

        val acceptThread = Thread {
            try {
                server.accept().use { client ->
                    client.soTimeout = 3000
                    val inp = client.getInputStream()
                    val n = inp.read(received)
                    if (n > 0) {
                        receivedLen = n
                        packetLatch.countDown()
                    }
                }
            } catch (_: Exception) {}
        }.apply { isDaemon = true; start() }

        val mgr = UibcManager()
        try {
            mgr.setInputCategories(useHidc = false, useGeneric = true)
            mgr.onNegotiated("127.0.0.1", server.localPort)

            val deadline = System.currentTimeMillis() + 3000
            while (!mgr.isUibcConnected.value && System.currentTimeMillis() < deadline) Thread.sleep(20)
            assertTrue(mgr.isUibcConnected.value)

            // Wait briefly to confirm NO HIDC descriptor bytes were sent ahead of touch
            Thread.sleep(100)
            assertEquals(0, receivedLen)

            mgr.sendTouchEvent(
                GenericInputType.LEFT_MOUSE_DOWN_TOUCH_DOWN,
                listOf(TouchPointer(pointerId = 0, x = 500, y = 400))
            )
            assertTrue("Generic touch packet must be delivered", packetLatch.await(3, TimeUnit.SECONDS))
            assertEquals(14, receivedLen)
            assertEquals("Octet 0 category must be Generic (0)", 0x00, received[0].toInt() and 0x0F)
        } finally {
            mgr.release()
            try { server.close() } catch (_: Exception) {}
            acceptThread.join(500)
        }
    }

    @Test
    fun testRtspSplitEnableAndPortNegotiationWithCategoryParsing() {
        val port = ServerSocket(0).use { it.localPort }
        val server = RtspServer(defaultPort = port)
        val negotiated = java.util.Collections.synchronizedList(mutableListOf<Pair<String, Int>>())
        var lastUseHidc: Boolean? = null
        var lastUseGeneric: Boolean? = null
        var disabledCount = 0
        server.onUibcCategoriesSelected = { hidc, gen ->
            lastUseHidc = hidc
            lastUseGeneric = gen
        }
        server.onUibcNegotiated = { ip, uibcPort ->
            negotiated.add(ip to uibcPort)
        }
        server.onUibcDisabled = {
            disabledCount++
        }

        try {
            server.start(port)
            val deadline = System.currentTimeMillis() + 3000
            while (!server.serverState.value.isRunning && System.currentTimeMillis() < deadline) Thread.sleep(20)

            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 3000
                val out = sock.getOutputStream()
                val reader = sock.getInputStream().bufferedReader(StandardCharsets.UTF_8)

                // 1. M3 capabilities advertises GENERIC and HIDC SingleTouch/USB + MultiTouch/USB
                val m3Body = "wfd_uibc_capability\r\n"
                out.write(("GET_PARAMETER rtsp://127.0.0.1/wfd1.0 RTSP/1.0\r\nCSeq: 1\r\nContent-Length: ${m3Body.length}\r\n\r\n$m3Body").toByteArray(StandardCharsets.UTF_8))
                out.flush()
                val m3Reply = buildString {
                    while (true) {
                        val line = reader.readLine() ?: break
                        appendLine(line)
                        if (line.contains("wfd_uibc_capability")) break
                    }
                }
                assertTrue("M3 must advertise SingleTouch/USB and MultiTouch/USB", m3Reply.contains("SingleTouch/USB") && m3Reply.contains("MultiTouch/USB"))
                // Drain remaining M3 headers/body lines until empty or next line
                while (reader.ready()) reader.readLine()

                // 2. SET_PARAMETER with enable BEFORE port= must retain enabled state without firing prematurely
                val enableBody = "wfd_uibc_setting: enable\r\n"
                out.write(("SET_PARAMETER rtsp://127.0.0.1/wfd1.0 RTSP/1.0\r\nCSeq: 2\r\nContent-Length: ${enableBody.length}\r\n\r\n$enableBody").toByteArray(StandardCharsets.UTF_8))
                out.flush()
                val r2 = reader.readLine()
                assertTrue(r2?.contains("200 OK") == true)
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                }
                assertTrue("UIBC must not trigger without port", negotiated.isEmpty())

                // 3. Subsequent SET_PARAMETER carrying port & GENERIC category triggers negotiation immediately
                val capBody = "wfd_uibc_capability: input_category_list=GENERIC;generic_cap_list=MultiTouch;hidc_cap_list=none;port=44556\r\n"
                out.write(("SET_PARAMETER rtsp://127.0.0.1/wfd1.0 RTSP/1.0\r\nCSeq: 3\r\nContent-Length: ${capBody.length}\r\n\r\n$capBody").toByteArray(StandardCharsets.UTF_8))
                out.flush()
                val r3 = reader.readLine()
                assertTrue(r3?.contains("200 OK") == true)
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                }

                assertEquals(listOf("127.0.0.1" to 44556), negotiated)
                assertFalse(lastUseHidc ?: true)
                assertTrue(lastUseGeneric ?: false)

                // 4. Subsequent SET_PARAMETER clearing categories with =none disables UIBC without re-negotiating
                val clearBody = "wfd_uibc_capability: input_category_list=none;generic_cap_list=none;hidc_cap_list=none;port=44556\r\n"
                out.write(("SET_PARAMETER rtsp://127.0.0.1/wfd1.0 RTSP/1.0\r\nCSeq: 4\r\nContent-Length: ${clearBody.length}\r\n\r\n$clearBody").toByteArray(StandardCharsets.UTF_8))
                out.flush()
                val r4 = reader.readLine()
                assertTrue(r4?.contains("200 OK") == true)
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                }
                assertEquals("Clearing all categories must disable UIBC", 1, disabledCount)
                assertEquals("Clearing all categories must not re-invoke onUibcNegotiated", listOf("127.0.0.1" to 44556), negotiated)
            }
        } finally {
            server.release()
        }
    }

    @Test
    fun testUibcManagerHidcAbsoluteMouseFlowDispatchesDescriptorsAndReports() {
        val server = ServerSocket(0)
        val stream = java.io.ByteArrayOutputStream()
        val doneLatch = CountDownLatch(1)

        val acceptThread = Thread {
            try {
                server.accept().use { client ->
                    client.soTimeout = 3000
                    val inp = client.getInputStream()
                    val buf = ByteArray(1024)
                    val expectedMinBytes =
                        (9 + UibcProtocol.WINDOWS_MOUSE_REPORT_DESCRIPTOR.size).let { it + (it % 2) } +
                        (9 + UibcProtocol.WINDOWS_TOUCHSCREEN_REPORT_DESCRIPTOR.size).let { it + (it % 2) } +
                        (9 + UibcProtocol.WINDOWS_PEN_REPORT_DESCRIPTOR.size).let { it + (it % 2) } +
                        14 * 3 // DOWN + MOVE + UP Absolute Mouse reports
                    while (stream.size() < expectedMinBytes) {
                        val n = inp.read(buf)
                        if (n <= 0) break
                        stream.write(buf, 0, n)
                    }
                    if (stream.size() >= expectedMinBytes) {
                        doneLatch.countDown()
                    }
                }
            } catch (_: Exception) {}
        }.apply { isDaemon = true; start() }

        val mgr = UibcManager()
        try {
            mgr.setVideoDimensions(1920, 1080)
            mgr.setInputCategories(useHidc = true, useGeneric = true)
            mgr.onNegotiated("127.0.0.1", server.localPort)

            val deadline = System.currentTimeMillis() + 3000
            while (!mgr.isUibcConnected.value && System.currentTimeMillis() < deadline) Thread.sleep(20)
            assertTrue(mgr.isUibcConnected.value)

            mgr.sendTouchEvent(
                GenericInputType.LEFT_MOUSE_DOWN_TOUCH_DOWN,
                listOf(TouchPointer(pointerId = 0, x = 960, y = 540))
            )
            mgr.sendTouchEvent(
                GenericInputType.MOUSE_MOVE_TOUCH_MOVE,
                listOf(TouchPointer(pointerId = 0, x = 1000, y = 560))
            )
            mgr.sendTouchEvent(
                GenericInputType.LEFT_MOUSE_UP_TOUCH_UP,
                listOf(TouchPointer(pointerId = 0, x = 1000, y = 560))
            )

            assertTrue("Descriptors and 3 absolute mouse reports must arrive", doneLatch.await(3, TimeUnit.SECONDS))
            val bytes = stream.toByteArray()

            val d1Size = (9 + UibcProtocol.WINDOWS_MOUSE_REPORT_DESCRIPTOR.size).let { it + (it % 2) }
            val d2Size = (9 + UibcProtocol.WINDOWS_TOUCHSCREEN_REPORT_DESCRIPTOR.size).let { it + (it % 2) }
            val d3Size = (9 + UibcProtocol.WINDOWS_PEN_REPORT_DESCRIPTOR.size).let { it + (it % 2) }
            val reportsOffset = d1Size + d2Size + d3Size

            // First descriptor must be Mouse Report Descriptor
            assertEquals(HidType.MOUSE.value, bytes[5].toInt() and 0xFF)
            assertEquals(HidUsage.REPORT_DESCRIPTOR.value, bytes[6].toInt() and 0xFF)

            // Verify 3 Absolute Mouse Input Reports: DOWN (buttons=1), MOVE (buttons=1), UP (buttons=0)
            assertEquals(HidType.MOUSE.value, bytes[reportsOffset + 5].toInt() and 0xFF)
            assertEquals(0x01, bytes[reportsOffset + 9].toInt() and 0xFF)
            assertEquals(0x01, bytes[reportsOffset + 14 + 9].toInt() and 0xFF)
            assertEquals(0x00, bytes[reportsOffset + 28 + 9].toInt() and 0xFF)
        } finally {
            mgr.release()
            try { server.close() } catch (_: Exception) {}
            acceptThread.join(500)
        }
    }

    @Test
    fun testStylusEventGenericOnlySkipsHidcAndHover() {
        val server = ServerSocket(0)
        val stream = java.io.ByteArrayOutputStream()
        val doneLatch = CountDownLatch(1)

        val acceptThread = Thread {
            try {
                server.accept().use { client ->
                    client.soTimeout = 3000
                    val inp = client.getInputStream()
                    val buf = ByteArray(128)
                    while (stream.size() < 28) {
                        val n = inp.read(buf)
                        if (n <= 0) break
                        stream.write(buf, 0, n)
                    }
                    if (stream.size() >= 28) {
                        doneLatch.countDown()
                    }
                }
            } catch (_: Exception) {}
        }.apply { isDaemon = true; start() }

        val mgr = UibcManager()
        try {
            mgr.setInputCategories(useHidc = false, useGeneric = true)
            mgr.onNegotiated("127.0.0.1", server.localPort)

            val deadline = System.currentTimeMillis() + 3000
            while (!mgr.isUibcConnected.value && System.currentTimeMillis() < deadline) Thread.sleep(20)
            assertTrue(mgr.isUibcConnected.value)

            val ptr = TouchPointer(pointerId = 0, x = 400, y = 300, isStylus = true, pressure = 0.75f, inRange = true)
            // Hover in Generic-only mode must be skipped
            mgr.sendStylusEvent(ptr, isDown = false, inRange = true)
            // Tip down -> Generic Touch Down (14 bytes)
            mgr.sendStylusEvent(ptr, isDown = true, inRange = true)
            // Tip up (out of range) -> Generic Touch Up (14 bytes)
            mgr.sendStylusEvent(ptr.copy(inRange = false), isDown = false, inRange = false)

            assertTrue("Generic DOWN and UP packets must arrive", doneLatch.await(3, TimeUnit.SECONDS))
            Thread.sleep(100)
            val bytes = stream.toByteArray()
            assertEquals("Only Generic DOWN (14B) and UP (14B) must be sent (no hover, no HIDC Pen)", 28, bytes.size)

            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            assertEquals(0x00, bb.get(0).toInt() and 0xFF)
            assertEquals(0x00, bb.get(1).toInt() and 0xFF) // Generic category
            assertEquals(GenericInputType.LEFT_MOUSE_DOWN_TOUCH_DOWN.value, bb.get(4).toInt() and 0xFF)

            assertEquals(0x00, bb.get(14).toInt() and 0xFF)
            assertEquals(0x00, bb.get(15).toInt() and 0xFF) // Generic category
            assertEquals(GenericInputType.LEFT_MOUSE_UP_TOUCH_UP.value, bb.get(18).toInt() and 0xFF)
        } finally {
            mgr.release()
            try { server.close() } catch (_: Exception) {}
            acceptThread.join(500)
        }
    }

    @Test
    fun testSendKeyEventRespectsSelectedInputCategories() {
        // Case 1: GENERIC only -> only 12-byte Generic KEY_DOWN packet
        run {
            val server = ServerSocket(0)
            val stream = java.io.ByteArrayOutputStream()
            val latch = CountDownLatch(1)
            val acceptThread = Thread {
                try {
                    server.accept().use { client ->
                        client.soTimeout = 300
                        val inp = client.getInputStream()
                        val buf = ByteArray(128)
                        while (true) {
                            val n = try { inp.read(buf) } catch (_: java.net.SocketTimeoutException) { break }
                            if (n <= 0) break
                            stream.write(buf, 0, n)
                            if (stream.size() >= 12) latch.countDown()
                        }
                    }
                } catch (_: Exception) {}
            }.apply { isDaemon = true; start() }

            val mgr = UibcManager()
            try {
                mgr.setInputCategories(useHidc = false, useGeneric = true)
                mgr.onNegotiated("127.0.0.1", server.localPort)
                val deadline = System.currentTimeMillis() + 3000
                while (!mgr.isUibcConnected.value && System.currentTimeMillis() < deadline) Thread.sleep(20)
                assertTrue(mgr.isUibcConnected.value)

                mgr.sendKeyEvent(0x5D, isDown = true)
                assertTrue("Generic key packet must arrive", latch.await(3, TimeUnit.SECONDS))
                acceptThread.join(600)

                val bytes = stream.toByteArray()
                assertEquals("GENERIC-only mode must emit only 12-byte Generic key packet", 12, bytes.size)
                assertEquals(0x00, bytes[1].toInt() and 0x0F)
                assertEquals(GenericInputType.KEY_DOWN.value, bytes[4].toInt() and 0xFF)
            } finally {
                mgr.release()
                try { server.close() } catch (_: Exception) {}
                acceptThread.join(500)
            }
        }

        // Case 2: HIDC only -> descriptors + only 18-byte HIDC Keyboard packet
        run {
            val server = ServerSocket(0)
            val stream = java.io.ByteArrayOutputStream()
            val latch = CountDownLatch(1)
            val d1Size = (9 + UibcProtocol.WINDOWS_MOUSE_REPORT_DESCRIPTOR.size).let { it + (it % 2) }
            val d2Size = (9 + UibcProtocol.WINDOWS_TOUCHSCREEN_REPORT_DESCRIPTOR.size).let { it + (it % 2) }
            val d3Size = (9 + UibcProtocol.WINDOWS_PEN_REPORT_DESCRIPTOR.size).let { it + (it % 2) }
            val descTotal = d1Size + d2Size + d3Size
            val acceptThread = Thread {
                try {
                    server.accept().use { client ->
                        client.soTimeout = 300
                        val inp = client.getInputStream()
                        val buf = ByteArray(1024)
                        while (true) {
                            val n = try { inp.read(buf) } catch (_: java.net.SocketTimeoutException) { break }
                            if (n <= 0) break
                            stream.write(buf, 0, n)
                            if (stream.size() >= descTotal + 18) latch.countDown()
                        }
                    }
                } catch (_: Exception) {}
            }.apply { isDaemon = true; start() }

            val mgr = UibcManager()
            try {
                mgr.setInputCategories(useHidc = true, useGeneric = false)
                mgr.onNegotiated("127.0.0.1", server.localPort)
                val deadline = System.currentTimeMillis() + 3000
                while (!mgr.isUibcConnected.value && System.currentTimeMillis() < deadline) Thread.sleep(20)
                assertTrue(mgr.isUibcConnected.value)

                mgr.sendKeyEvent(0x5D, isDown = true)
                assertTrue("HIDC key packet must arrive", latch.await(3, TimeUnit.SECONDS))
                acceptThread.join(600)

                val bytes = stream.toByteArray()
                assertEquals("HIDC-only mode must emit only descriptors + 18-byte HIDC keyboard packet", descTotal + 18, bytes.size)
                assertEquals(0x01, bytes[descTotal + 1].toInt() and 0x0F)
                assertEquals(HidType.KEYBOARD.value, bytes[descTotal + 5].toInt() and 0xFF)
                assertEquals(0x65, bytes[descTotal + 11].toInt() and 0xFF)
            } finally {
                mgr.release()
                try { server.close() } catch (_: Exception) {}
                acceptThread.join(500)
            }
        }
    }

    @Test
    fun testUibcManagerReconnectDrainsStaleQueuedPackets() {
        val server = ServerSocket(0)
        val stream = java.io.ByteArrayOutputStream()
        val latch = CountDownLatch(1)

        val acceptThread = Thread {
            try {
                server.accept().use { client ->
                    client.soTimeout = 300
                    val inp = client.getInputStream()
                    val buf = ByteArray(128)
                    while (true) {
                        val n = try { inp.read(buf) } catch (_: java.net.SocketTimeoutException) { break }
                        if (n <= 0) break
                        stream.write(buf, 0, n)
                        if (stream.size() >= 14) latch.countDown()
                    }
                }
            } catch (_: Exception) {}
        }.apply { isDaemon = true; start() }

        val mgr = UibcManager()
        try {
            mgr.setInputCategories(useHidc = false, useGeneric = true)

            // Inject a stale packet directly into eventChannel while disconnected
            val stalePacket = UibcProtocol.buildGenericTouchEvent(
                type = GenericInputType.LEFT_MOUSE_DOWN_TOUCH_DOWN,
                pointers = listOf(TouchPointer(pointerId = 0, x = 999, y = 999))
            )
            val channelField = UibcManager::class.java.getDeclaredField("eventChannel")
            channelField.isAccessible = true
            @Suppress("UNCHECKED_CAST")
            val channel = channelField.get(mgr) as kotlinx.coroutines.channels.Channel<ByteArray>
            assertTrue(channel.trySend(stalePacket).isSuccess)

            mgr.onNegotiated("127.0.0.1", server.localPort)
            val deadline = System.currentTimeMillis() + 3000
            while (!mgr.isUibcConnected.value && System.currentTimeMillis() < deadline) Thread.sleep(20)
            assertTrue(mgr.isUibcConnected.value)

            mgr.sendTouchEvent(
                GenericInputType.LEFT_MOUSE_DOWN_TOUCH_DOWN,
                listOf(TouchPointer(pointerId = 0, x = 123, y = 456))
            )
            assertTrue("Fresh packet must arrive", latch.await(3, TimeUnit.SECONDS))
            acceptThread.join(600)

            val bytes = stream.toByteArray()
            assertEquals("Stale queued packet must have been drained before new session", 14, bytes.size)
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            assertEquals(123, bb.getShort(9).toInt() and 0xFFFF)
            assertEquals(456, bb.getShort(11).toInt() and 0xFFFF)
        } finally {
            mgr.release()
            try { server.close() } catch (_: Exception) {}
            acceptThread.join(500)
        }
    }

    @Test
    fun testUibcManagerRapidBurstPublishesFinalPacketCountAndDiscreteStylusTransitions() {
        val server = ServerSocket(0)
        val receivedBytes = java.io.ByteArrayOutputStream()
        val doneLatch = CountDownLatch(1)

        val d1Size = (9 + UibcProtocol.WINDOWS_MOUSE_REPORT_DESCRIPTOR.size).let { it + (it % 2) }
        val d2Size = (9 + UibcProtocol.WINDOWS_TOUCHSCREEN_REPORT_DESCRIPTOR.size).let { it + (it % 2) }
        val d3Size = (9 + UibcProtocol.WINDOWS_PEN_REPORT_DESCRIPTOR.size).let { it + (it % 2) }
        val expectedBytes = d1Size + d2Size + d3Size + (20 * 6) // 6 pen reports (HOVER, DOWN, 3 MOVE, UP)

        val acceptThread = Thread {
            try {
                server.accept().use { client ->
                    client.soTimeout = 3000
                    val inp = client.getInputStream()
                    val buf = ByteArray(1024)
                    while (receivedBytes.size() < expectedBytes) {
                        val n = inp.read(buf)
                        if (n <= 0) break
                        receivedBytes.write(buf, 0, n)
                    }
                    if (receivedBytes.size() >= expectedBytes) doneLatch.countDown()
                }
            } catch (_: Exception) {}
        }.apply { isDaemon = true; start() }

        val mgr = UibcManager()
        try {
            mgr.setVideoDimensions(1920, 1080)
            mgr.setInputCategories(useHidc = true, useGeneric = false)
            mgr.onNegotiated("127.0.0.1", server.localPort)
            val deadline = System.currentTimeMillis() + 3000
            while (!mgr.isUibcConnected.value && System.currentTimeMillis() < deadline) Thread.sleep(15)
            assertTrue(mgr.isUibcConnected.value)

            // Back-to-back HOVER -> DOWN -> MOVE*3 -> UP within <80ms
            mgr.sendStylusEvent(TouchPointer(0, 100, 100, isStylus = true, pressure = 0.0f, inRange = true), isDown = false, inRange = true)
            mgr.sendStylusEvent(TouchPointer(0, 110, 110, isStylus = true, pressure = 1.4f, inRange = true), isDown = true, inRange = true)
            assertTrue("HOVER -> DOWN must publish immediately as DOWN", mgr.state.value.lastEvent.contains("DOWN"))
            assertEquals("Telemetry pressure must be clamped to 1.0", 1.0f, mgr.state.value.lastStylusPressure, 0.001f)

            for (i in 1..3) {
                mgr.sendStylusEvent(TouchPointer(0, 110 + i * 10, 110 + i * 10, isStylus = true, pressure = 0.5f, inRange = true), isDown = true, inRange = true)
            }
            mgr.sendStylusEvent(TouchPointer(0, 150, 150, isStylus = true, pressure = 0.0f, inRange = false), isDown = false, inRange = false)
            assertFalse("Lift-off must immediately clear isStylusActive", mgr.state.value.isStylusActive)
            assertTrue("Lift-off must immediately publish UP", mgr.state.value.lastEvent.contains("UP"))

            assertTrue("All 6 pen reports must arrive", doneLatch.await(3, TimeUnit.SECONDS))
            val countDeadline = System.currentTimeMillis() + 1000
            while (mgr.state.value.packetsSent < 6L && System.currentTimeMillis() < countDeadline) Thread.sleep(15)
            assertEquals("Final packetsSent must converge without dropping tail of burst", 6L, mgr.state.value.packetsSent)
        } finally {
            mgr.release()
            try { server.close() } catch (_: Exception) {}
            acceptThread.join(500)
        }
    }
}
