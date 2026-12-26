package com.example.pad2display.uibc

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Wi-Fi Display (WFD) User Input Back Channel (UIBC) Protocol Definitions.
 *
 * Grounded in:
 * - Wi-Fi Display Technical Specification v1.1.0, Section 4.11 (User Input Back Channel)
 * - Section 4.11.1 (UIBC Data Encapsulation)
 * - Microsoft [MS-WFDPE] (Wi-Fi Display Protocol Extension) UIBC extensions
 */

/**
 * UIBC Input Category (4 bits in Common Packet Header).
 */
/**
 * UIBC Input Category (4 bits in Common Packet Header).
 */
enum class UibcInputCategory(val value: Int) {
    GENERIC(0),
    HIDC(1)
}

/**
 * UIBC HIDC Input Path (1 octet in HIDC Message Header).
 * Grounded in WFD Spec Section 4.11.2, Table 4-6.
 */
enum class HidInputPath(val value: Int) {
    INFRARED(0),
    USB(1),
    BLUETOOTH(2),
    ZIGBEE(3),
    WIFI(4),
    VENDOR_SPECIFIC(255)
}

/**
 * UIBC HIDC HID Type (1 octet in HIDC Message Header).
 * Grounded in WFD Spec Section 4.11.2, Table 4-7.
 */
enum class HidType(val value: Int) {
    KEYBOARD(0),
    MOUSE(1),
    SINGLE_TOUCH(2),
    MULTI_TOUCH(3),
    JOYSTICK(4),
    CAMERA(5),
    GESTURE(6),
    REMOTE_CONTROLLER(7)
}

/**
 * UIBC HIDC Usage (1 octet in HIDC Message Header).
 * Grounded in WFD Spec Section 4.11.2.
 */
enum class HidUsage(val value: Int) {
    INPUT_REPORT(0),
    REPORT_DESCRIPTOR(1)
}

/**
 * UIBC Generic Input Type ID (1 octet in Generic Input message header).
 */
enum class GenericInputType(val value: Int) {
    LEFT_MOUSE_DOWN_TOUCH_DOWN(0),
    LEFT_MOUSE_UP_TOUCH_UP(1),
    MOUSE_MOVE_TOUCH_MOVE(2),
    KEY_DOWN(3),
    KEY_UP(4),
    ZOOM(5),
    VERTICAL_SCROLL(6),
    HORIZONTAL_SCROLL(7),
    ROTATE(8)
}

/**
 * Pointer data for Touch and Mouse events.
 *
 * @param pointerId Tracking ID for the touch contact (0..255)
 * @param x Normalized X coordinate relative to negotiated video stream resolution (0..width-1)
 * @param y Normalized Y coordinate relative to negotiated video stream resolution (0..height-1)
 * @param isStylus True if the input originates from an active stylus/pen
 * @param pressure Normalized pressure from 0.0f to 1.0f (useful for stylus logging)
 */
data class TouchPointer(
    val pointerId: Int,
    val x: Int,
    val y: Int,
    val isStylus: Boolean = false,
    val pressure: Float = 1.0f,
    val tiltXDeg: Float = 0.0f,
    val tiltYDeg: Float = 0.0f,
    val isEraser: Boolean = false,
    val isBarrelSwitch: Boolean = false,
    val inRange: Boolean = true
)

/**
 * Utility functions for constructing UIBC binary packets.
 */
object UibcProtocol {

    /**
     * Windows Absolute Mouse HID Report Descriptor (no Report ID, 5-byte Input Report).
     *
     * Maps 3 buttons + 15-bit X/Y coordinates (0..32767) cleanly through Windows VHF without
     * requiring bidirectional Feature Reports (`GET_FEATURE`) or Scan Time clocks.
     */
    val WINDOWS_MOUSE_REPORT_DESCRIPTOR = byteArrayOf(
        0x05.toByte(), 0x01.toByte(),         // USAGE_PAGE (Generic Desktop)
        0x09.toByte(), 0x02.toByte(),         // USAGE (Mouse)
        0xA1.toByte(), 0x01.toByte(),         // COLLECTION (Application)
        0x09.toByte(), 0x01.toByte(),         //   USAGE (Pointer)
        0xA1.toByte(), 0x00.toByte(),         //   COLLECTION (Physical)
        0x05.toByte(), 0x09.toByte(),         //     USAGE_PAGE (Button)
        0x19.toByte(), 0x01.toByte(),         //     USAGE_MINIMUM (Button 1)
        0x29.toByte(), 0x03.toByte(),         //     USAGE_MAXIMUM (Button 3)
        0x15.toByte(), 0x00.toByte(),         //     LOGICAL_MINIMUM (0)
        0x25.toByte(), 0x01.toByte(),         //     LOGICAL_MAXIMUM (1)
        0x95.toByte(), 0x03.toByte(),         //     REPORT_COUNT (3)
        0x75.toByte(), 0x01.toByte(),         //     REPORT_SIZE (1)
        0x81.toByte(), 0x02.toByte(),         //     INPUT (Data,Var,Abs)
        0x95.toByte(), 0x01.toByte(),         //     REPORT_COUNT (1)
        0x75.toByte(), 0x05.toByte(),         //     REPORT_SIZE (5)
        0x81.toByte(), 0x03.toByte(),         //     INPUT (Cnst,Var,Abs)
        0x05.toByte(), 0x01.toByte(),         //     USAGE_PAGE (Generic Desktop)
        0x09.toByte(), 0x30.toByte(),         //     USAGE (X)
        0x09.toByte(), 0x31.toByte(),         //     USAGE (Y)
        0x15.toByte(), 0x00.toByte(),         //     LOGICAL_MINIMUM (0)
        0x26.toByte(), 0xFF.toByte(), 0x7F.toByte(), // LOGICAL_MAXIMUM (32767)
        0x35.toByte(), 0x00.toByte(),         //     PHYSICAL_MINIMUM (0)
        0x46.toByte(), 0xFF.toByte(), 0x7F.toByte(), // PHYSICAL_MAXIMUM (32767)
        0x75.toByte(), 0x10.toByte(),         //     REPORT_SIZE (16)
        0x95.toByte(), 0x02.toByte(),         //     REPORT_COUNT (2)
        0x81.toByte(), 0x02.toByte(),         //     INPUT (Data,Var,Abs)
        0xC0.toByte(),                        //   END_COLLECTION
        0xC0.toByte()                         // END_COLLECTION
    )

    /**
     * Standard Windows Multi-Touch Touchscreen HID Report Descriptor (Report ID 1 Input).
     *
     * Grounded in:
     * - Microsoft Learn: "Required HID Top-Level Collection" & "Sample Report Descriptors for Windows Touchscreen Devices"
     * - USB HID Usage Tables for Digitizers (Usage Page 0x0D, Touch Screen 0x04)
     * - Includes Physical cm scaling, Scan Time (0x56, 100µs units), and Contact Count (0x54)
     *   without a Feature Report (0xB1) since WUDFHost/VHF UIBC is unidirectional.
     */
    val WINDOWS_TOUCHSCREEN_REPORT_DESCRIPTOR = byteArrayOf(
        0x05.toByte(), 0x0D.toByte(),         // USAGE_PAGE (Digitizers)
        0x09.toByte(), 0x04.toByte(),         // USAGE (Touch Screen)
        0xA1.toByte(), 0x01.toByte(),         // COLLECTION (Application)
        0x85.toByte(), 0x01.toByte(),         //   REPORT_ID (1)
        0x09.toByte(), 0x22.toByte(),         //   USAGE (Finger)
        0xA1.toByte(), 0x02.toByte(),         //     COLLECTION (Logical)
        0x09.toByte(), 0x42.toByte(),         //       USAGE (Tip Switch)
        0x15.toByte(), 0x00.toByte(),         //       LOGICAL_MINIMUM (0)
        0x25.toByte(), 0x01.toByte(),         //       LOGICAL_MAXIMUM (1)
        0x75.toByte(), 0x01.toByte(),         //       REPORT_SIZE (1)
        0x95.toByte(), 0x01.toByte(),         //       REPORT_COUNT (1)
        0x81.toByte(), 0x02.toByte(),         //       INPUT (Data,Var,Abs)
        0x09.toByte(), 0x32.toByte(),         //       USAGE (In Range)
        0x81.toByte(), 0x02.toByte(),         //       INPUT (Data,Var,Abs)
        0x95.toByte(), 0x06.toByte(),         //       REPORT_COUNT (6) - Padding to 1 byte
        0x81.toByte(), 0x03.toByte(),         //       INPUT (Cnst,Ary,Abs)
        0x75.toByte(), 0x08.toByte(),         //       REPORT_SIZE (8)
        0x09.toByte(), 0x51.toByte(),         //       USAGE (Contact Identifier)
        0x95.toByte(), 0x01.toByte(),         //       REPORT_COUNT (1)
        0x25.toByte(), 0x7F.toByte(),         //       LOGICAL_MAXIMUM (127)
        0x81.toByte(), 0x02.toByte(),         //       INPUT (Data,Var,Abs)
        0x05.toByte(), 0x01.toByte(),         //       USAGE_PAGE (Generic Desktop)
        0x26.toByte(), 0xFF.toByte(), 0x7F.toByte(), // LOGICAL_MAXIMUM (32767)
        0x75.toByte(), 0x10.toByte(),         //       REPORT_SIZE (16)
        0x55.toByte(), 0x0E.toByte(),         //       UNIT_EXPONENT (-2)
        0x65.toByte(), 0x11.toByte(),         //       UNIT (SI Lin:Distance / Centimeter)
        0x09.toByte(), 0x30.toByte(),         //       USAGE (X)
        0x35.toByte(), 0x00.toByte(),         //       PHYSICAL_MINIMUM (0)
        0x46.toByte(), 0x60.toByte(), 0x09.toByte(), // PHYSICAL_MAXIMUM (2400 = 24.00 cm)
        0x81.toByte(), 0x02.toByte(),         //       INPUT (Data,Var,Abs)
        0x09.toByte(), 0x31.toByte(),         //       USAGE (Y)
        0x46.toByte(), 0x78.toByte(), 0x06.toByte(), // PHYSICAL_MAXIMUM (1656 = 16.56 cm)
        0x81.toByte(), 0x02.toByte(),         //       INPUT (Data,Var,Abs)
        0xC0.toByte(),                        //     END_COLLECTION (Logical)
        0x05.toByte(), 0x0D.toByte(),         //   USAGE_PAGE (Digitizers)
        0x55.toByte(), 0x0C.toByte(),         //   UNIT_EXPONENT (-4: 100us ticks)
        0x66.toByte(), 0x01.toByte(), 0x10.toByte(), // UNIT (SI Lin:Time / Seconds)
        0x47.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x00.toByte(), 0x00.toByte(), // PHYSICAL_MAXIMUM (65535)
        0x27.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0x00.toByte(), 0x00.toByte(), // LOGICAL_MAXIMUM (65535)
        0x75.toByte(), 0x10.toByte(),         //   REPORT_SIZE (16)
        0x95.toByte(), 0x01.toByte(),         //   REPORT_COUNT (1)
        0x09.toByte(), 0x56.toByte(),         //   USAGE (Scan Time)
        0x81.toByte(), 0x02.toByte(),         //   INPUT (Data,Var,Abs)
        0x09.toByte(), 0x54.toByte(),         //   USAGE (Contact count)
        0x55.toByte(), 0x00.toByte(),         //   UNIT_EXPONENT (0)
        0x65.toByte(), 0x00.toByte(),         //   UNIT (None)
        0x35.toByte(), 0x00.toByte(),         //   PHYSICAL_MINIMUM (0)
        0x45.toByte(), 0x00.toByte(),         //   PHYSICAL_MAXIMUM (0)
        0x25.toByte(), 0x7F.toByte(),         //   LOGICAL_MAXIMUM (127)
        0x75.toByte(), 0x08.toByte(),         //   REPORT_SIZE (8)
        0x95.toByte(), 0x01.toByte(),         //   REPORT_COUNT (1)
        0x81.toByte(), 0x02.toByte(),         //   INPUT (Data,Var,Abs)
        0xC0.toByte()                         // END_COLLECTION (Application)
    )
    /**
     * Standard Windows Digitizer Pen / Stylus HID Report Descriptor (65 octets, Report ID 2).
     *
     * Grounded in:
     * - Microsoft Hardware Dev Center: "Sample Report Descriptors for Windows Pen Devices"
     * - USB HID Usage Tables for Digitizers (Usage Page 0x0D, Pen 0x02, Stylus 0x20)
     * - Declares Tip Switch, Barrel Switch, Eraser, Invert, In-Range, 15-bit X/Y coordinates (0..32767),
     *   12-bit Tip Pressure (0..4095), and 8-bit X/Y Tilt (-90° to +90°).
     */
    val WINDOWS_PEN_REPORT_DESCRIPTOR = byteArrayOf(
        0x05.toByte(), 0x0D.toByte(),         // USAGE_PAGE (Digitizers)
        0x09.toByte(), 0x02.toByte(),         // USAGE (Pen)
        0xA1.toByte(), 0x01.toByte(),         // COLLECTION (Application)
        0x85.toByte(), 0x02.toByte(),         //   REPORT_ID (2)
        0x09.toByte(), 0x20.toByte(),         //   USAGE (Stylus)
        0xA1.toByte(), 0x00.toByte(),         //   COLLECTION (Physical)
        0x09.toByte(), 0x42.toByte(),         //     USAGE (Tip Switch)
        0x09.toByte(), 0x44.toByte(),         //     USAGE (Barrel Switch)
        0x09.toByte(), 0x45.toByte(),         //     USAGE (Eraser)
        0x09.toByte(), 0x3C.toByte(),         //     USAGE (Invert)
        0x09.toByte(), 0x32.toByte(),         //     USAGE (In Range)
        0x15.toByte(), 0x00.toByte(),         //     LOGICAL_MINIMUM (0)
        0x25.toByte(), 0x01.toByte(),         //     LOGICAL_MAXIMUM (1)
        0x75.toByte(), 0x01.toByte(),         //     REPORT_SIZE (1)
        0x95.toByte(), 0x05.toByte(),         //     REPORT_COUNT (5)
        0x81.toByte(), 0x02.toByte(),         //     INPUT (Data,Var,Abs)
        0x95.toByte(), 0x03.toByte(),         //     REPORT_COUNT (3) - Padding bits to 1 byte
        0x81.toByte(), 0x03.toByte(),         //     INPUT (Cnst,Ary,Abs)
        0x05.toByte(), 0x01.toByte(),         //     USAGE_PAGE (Generic Desktop)
        0x26.toByte(), 0xFF.toByte(), 0x7F.toByte(), // LOGICAL_MAXIMUM (32767)
        0x75.toByte(), 0x10.toByte(),         //     REPORT_SIZE (16)
        0x95.toByte(), 0x01.toByte(),         //     REPORT_COUNT (1)
        0x09.toByte(), 0x30.toByte(),         //     USAGE (X)
        0x81.toByte(), 0x02.toByte(),         //     INPUT (Data,Var,Abs)
        0x09.toByte(), 0x31.toByte(),         //     USAGE (Y)
        0x81.toByte(), 0x02.toByte(),         //     INPUT (Data,Var,Abs)
        0x05.toByte(), 0x0D.toByte(),         //     USAGE_PAGE (Digitizers)
        0x09.toByte(), 0x30.toByte(),         //     USAGE (Tip Pressure)
        0x26.toByte(), 0xFF.toByte(), 0x0F.toByte(), // LOGICAL_MAXIMUM (4095)
        0x75.toByte(), 0x10.toByte(),         //     REPORT_SIZE (16)
        0x95.toByte(), 0x01.toByte(),         //     REPORT_COUNT (1)
        0x81.toByte(), 0x02.toByte(),         //     INPUT (Data,Var,Abs)
        0x09.toByte(), 0x3D.toByte(),         //     USAGE (X Tilt)
        0x15.toByte(), 0xA6.toByte(),         //     LOGICAL_MINIMUM (-90)
        0x25.toByte(), 0x5A.toByte(),         //     LOGICAL_MAXIMUM (90)
        0x75.toByte(), 0x08.toByte(),         //     REPORT_SIZE (8)
        0x95.toByte(), 0x01.toByte(),         //     REPORT_COUNT (1)
        0x81.toByte(), 0x02.toByte(),         //     INPUT (Data,Var,Abs)
        0x09.toByte(), 0x3E.toByte(),         //     USAGE (Y Tilt)
        0x15.toByte(), 0xA6.toByte(),         //     LOGICAL_MINIMUM (-90)
        0x25.toByte(), 0x5A.toByte(),         //     LOGICAL_MAXIMUM (90)
        0x75.toByte(), 0x08.toByte(),         //     REPORT_SIZE (8)
        0x95.toByte(), 0x01.toByte(),         //     REPORT_COUNT (1)
        0x81.toByte(), 0x02.toByte(),         //     INPUT (Data,Var,Abs)
        0xC0.toByte(),                        //   END_COLLECTION (Physical)
        0xC0.toByte()                         // END_COLLECTION (Application)
    )


    /**
     * Constructs a standard WFD UIBC Generic Touch / Mouse event packet.
     *
     * Packet structure:
     * 1. Common Packet Header (4 octets):
     *    - Octet 0:
     *      - Version: 3 bits (0b000)
     *      - T (timestamp flag): 1 bit (0 = no timestamp, 1 = timestamp present)
     *      - Reserved: 4 bits (0x00)
     *    - Octet 1:
     *      - Reserved: 4 bits (0x00)
     *      - Input Category: 4 bits (0 = Generic)
     *    - Octets 2-3:
     *      - Length: 16 bits (big-endian unsigned short). Total payload size in octets,
     *        measured from bit 0 to end of body, including 16-bit alignment padding.
     * 2. Optional Timestamp (2 octets, if T=1).
     * 3. Generic Input Message:
     *    - Generic Input Type ID: 1 octet (0=Down, 1=Up, 2=Move)
     *    - Length of Describe: 2 octets (16-bit big-endian unsigned short = 1 + 5 * N)
     *    - Describe:
     *      - Number of Pointers (N): 1 octet
     *      - For each pointer (5 octets):
     *        - Pointer ID: 1 octet
     *        - X coordinate: 2 octets (16-bit big-endian unsigned short)
     *        - Y coordinate: 2 octets (16-bit big-endian unsigned short)
     * 4. Alignment Padding:
     *    - If total length is odd, 1 octet of 0x00 is appended to align to 16-bit boundary.
     *
     * @param type Generic input type (Touch Down, Touch Up, or Touch Move)
     * @param pointers List of active touch pointers (must not be empty, max 255)
     * @param timestamp Optional 16-bit RTP timestamp (if null, T flag is 0)
     * @return Formatted byte array ready for transmission over UIBC TCP socket
     */
    fun buildGenericTouchEvent(
        type: GenericInputType,
        pointers: List<TouchPointer>,
        timestamp: Int? = null
    ): ByteArray {
        require(pointers.isNotEmpty()) { "Pointers list must not be empty" }
        require(pointers.size <= 255) { "Max 255 pointers supported per UIBC packet" }

        val hasTimestamp = timestamp != null
        val headerSize = if (hasTimestamp) 6 else 4

        // Describe field = 1 byte (pointer count N) + 5 bytes per pointer
        val describeLength = 1 + (pointers.size * 5)

        // Generic Input Message = 1 byte (Type ID) + 2 bytes (Describe Length) + describeLength
        val genericMessageLength = 1 + 2 + describeLength

        val unpaddedTotalLength = headerSize + genericMessageLength
        val paddingNeeded = if (unpaddedTotalLength % 2 != 0) 1 else 0
        val totalLength = unpaddedTotalLength + paddingNeeded

        val buffer = ByteBuffer.allocate(totalLength).apply {
            order(ByteOrder.BIG_ENDIAN)

            // Octet 0: Version (3 bits = 0) | T (1 bit) | Reserved (4 bits = 0)
            val tBit = if (hasTimestamp) 1 else 0
            val octet0 = ((0 and 0x07) shl 5) or ((tBit and 0x01) shl 4)
            put(octet0.toByte())

            // Octet 1: Reserved (4 bits = 0) | Input Category (4 bits = 0 Generic)
            val octet1 = (UibcInputCategory.GENERIC.value and 0x0F)
            put(octet1.toByte())

            // Octets 2-3: Length (16 bits)
            putShort(totalLength.toShort())

            // Optional Timestamp
            if (hasTimestamp) {
                putShort((timestamp!! and 0xFFFF).toShort())
            }

            // Generic Input Message:
            // 1. Generic Input Type ID (1 octet)
            put(type.value.toByte())

            // 2. Length of Describe field (2 octets)
            putShort(describeLength.toShort())

            // 3. Describe field:
            // Number of pointers (1 octet)
            put(pointers.size.toByte())

            // Pointer data (5 octets per pointer)
            for (p in pointers) {
                put((p.pointerId and 0xFF).toByte())
                putShort((p.x and 0xFFFF).toShort())
                putShort((p.y and 0xFFFF).toShort())
            }

            // Alignment padding
            if (paddingNeeded > 0) {
                put(0.toByte())
            }
        }

        return buffer.array()
    }

    /**
     * Constructs a standard WFD UIBC Generic Key event packet (KEY_DOWN = 3, KEY_UP = 4).
     *
     * Grounded in WFD Spec Section 4.11.1 (Generic Input Message Format for Key Events):
     * - Common Packet Header: 4 octets
     * - Generic Input Type ID: 1 octet (3 = KEY_DOWN, 4 = KEY_UP)
     * - Length of Describe field: 2 octets (= 5)
     * - Describe:
     *   - Reserved: 1 octet (0x00)
     *   - Key code 1: 2 octets (16-bit big-endian unsigned short)
     *   - Key code 2: 2 octets (16-bit big-endian unsigned short, 0 if single key)
     * Total unpadded length: 4 + 1 + 2 + 5 = 12 octets (16-bit aligned).
     *
     * @param isDown True for KEY_DOWN (3), false for KEY_UP (4)
     * @param keyCode1 Key code (e.g. VK_APPS = 0x5D for Windows context menu)
     * @param keyCode2 Optional second key code
     * @param timestamp Optional 16-bit timestamp
     */
    fun buildGenericKeyEvent(
        isDown: Boolean,
        keyCode1: Int,
        keyCode2: Int = 0,
        timestamp: Int? = null
    ): ByteArray {
        val hasTimestamp = timestamp != null
        val headerSize = if (hasTimestamp) 6 else 4
        val describeLength = 5 // 1 reserved + 2 keycode1 + 2 keycode2
        val genericMessageLength = 1 + 2 + describeLength // 1 type + 2 length + 5 describe = 8
        val unpaddedTotalLength = headerSize + genericMessageLength
        val paddingNeeded = if (unpaddedTotalLength % 2 != 0) 1 else 0
        val totalLength = unpaddedTotalLength + paddingNeeded

        val buffer = ByteBuffer.allocate(totalLength).apply {
            order(ByteOrder.BIG_ENDIAN)

            // Octet 0: Version (3 bits = 0) | T (1 bit) | Reserved (4 bits = 0)
            val tBit = if (hasTimestamp) 1 else 0
            val octet0 = ((0 and 0x07) shl 5) or ((tBit and 0x01) shl 4)
            put(octet0.toByte())

            // Octet 1: Reserved (4 bits = 0) | Input Category (4 bits = 0 Generic)
            val octet1 = (UibcInputCategory.GENERIC.value and 0x0F)
            put(octet1.toByte())

            // Octets 2-3: Length (16 bits)
            putShort(totalLength.toShort())

            if (hasTimestamp) {
                putShort((timestamp!! and 0xFFFF).toShort())
            }

            // Generic Input Type ID (1 octet)
            val typeId = if (isDown) GenericInputType.KEY_DOWN.value else GenericInputType.KEY_UP.value
            put(typeId.toByte())

            // Length of Describe field (2 octets)
            putShort(describeLength.toShort())

            // Describe field:
            // 1. Reserved (1 octet)
            put(0.toByte())
            // 2. Key Code 1 (2 octets)
            putShort((keyCode1 and 0xFFFF).toShort())
            // 3. Key Code 2 (2 octets)
            putShort((keyCode2 and 0xFFFF).toShort())

            if (paddingNeeded > 0) {
                put(0.toByte())
            }
        }

        return buffer.array()
    }

    /**
     * Constructs a WFD UIBC HIDC Report Descriptor packet (Usage = 0x01).
     *
     * Grounded in WFD Spec Section 4.11.2 (HIDC Message Format):
     * - Common Packet Header: 4 octets (Input Category = 1 HIDC)
     * - HIDC Message:
     *   - HID Input Path: 1 octet (1 = USB)
     *   - HID Type: 1 octet (3 = MultiTouch, 1 = Mouse, 0 = Keyboard)
     *   - Usage: 1 octet (1 = Report Descriptor)
     *   - Length of HIDC: 2 octets (16-bit big-endian unsigned short = descriptor.size)
     *   - HIDC Value: descriptor.size octets
     * - Alignment Padding: 0 or 1 octet to align to 16 bits.
     */
    fun buildHidcReportDescriptorPacket(
        inputPath: Int = HidInputPath.USB.value,
        hidType: Int = HidType.MULTI_TOUCH.value,
        descriptor: ByteArray = WINDOWS_TOUCHSCREEN_REPORT_DESCRIPTOR,
        timestamp: Int? = null
    ): ByteArray {
        val hasTimestamp = timestamp != null
        val headerSize = if (hasTimestamp) 6 else 4
        val hidcMessageLength = 1 + 1 + 1 + 2 + descriptor.size
        val unpaddedTotalLength = headerSize + hidcMessageLength
        val paddingNeeded = if (unpaddedTotalLength % 2 != 0) 1 else 0
        val totalLength = unpaddedTotalLength + paddingNeeded

        val buffer = ByteBuffer.allocate(totalLength).apply {
            order(ByteOrder.BIG_ENDIAN)

            // Octet 0: Version (3 bits = 0) | T (1 bit) | Reserved (4 bits = 0)
            val tBit = if (hasTimestamp) 1 else 0
            val octet0 = ((0 and 0x07) shl 5) or ((tBit and 0x01) shl 4)
            put(octet0.toByte())

            // Octet 1: Reserved (4 bits = 0) | Input Category (4 bits = 1 HIDC)
            val octet1 = (UibcInputCategory.HIDC.value and 0x0F)
            put(octet1.toByte())

            // Octets 2-3: Length (16 bits)
            putShort(totalLength.toShort())

            if (hasTimestamp) {
                putShort((timestamp!! and 0xFFFF).toShort())
            }

            // HIDC Message:
            // 1. HID Input Path (1 octet)
            put((inputPath and 0xFF).toByte())
            // 2. HID Type (1 octet)
            put((hidType and 0xFF).toByte())
            // 3. Usage (1 octet: 0x01 = Report Descriptor)
            put(HidUsage.REPORT_DESCRIPTOR.value.toByte())
            // 4. Length of HIDC (2 octets)
            putShort((descriptor.size and 0xFFFF).toShort())
            // 5. HIDC Value (Descriptor bytes)
            put(descriptor)

            if (paddingNeeded > 0) {
                put(0.toByte())
            }
        }

        return buffer.array()
    }

    /**
     * Constructs a WFD UIBC HIDC Touch Input Report packet (Usage = 0x00).
     *
     * Maps normalized video coordinates to 15-bit subpixel coordinates (0..32767)
     * adhering to the WINDOWS_TOUCHSCREEN_REPORT_DESCRIPTOR.
     *
     * @param isDown True if contact is touching the screen (Tip Switch = 1), false on release
     * @param contactId Tracking ID of the finger contact (0..127)
     * @param normX Normalized X relative to negotiated video stream resolution
     * @param normY Normalized Y relative to negotiated video stream resolution
     * @param videoWidth Negotiated video width (e.g. 1920, 3000)
     * @param videoHeight Negotiated video height (e.g. 1080, 2120)
     * @param timestamp Optional 16-bit RTP timestamp
     * @param scanTime 16-bit digitizer scan time in 100us units
     */
    fun buildHidcTouchReportPacket(
        isDown: Boolean,
        contactId: Int,
        normX: Int,
        normY: Int,
        videoWidth: Int,
        videoHeight: Int,
        timestamp: Int? = null,
        scanTime: Int = ((System.nanoTime() / 100_000L) and 0xFFFFL).toInt()
    ): ByteArray {
        val hasTimestamp = timestamp != null
        val headerSize = if (hasTimestamp) 6 else 4

        val hidX = ((normX.toDouble() / videoWidth.coerceAtLeast(1)) * 32767.0).toInt().coerceIn(0, 32767)
        val hidY = ((normY.toDouble() / videoHeight.coerceAtLeast(1)) * 32767.0).toInt().coerceIn(0, 32767)

        val reportSize = 10 // 1 ReportID + 1 Tip/Range + 1 ContactID + 2 X + 2 Y + 2 ScanTime + 1 ContactCount
        val hidcMessageLength = 1 + 1 + 1 + 2 + reportSize // 15 bytes
        val unpaddedTotalLength = headerSize + hidcMessageLength
        val paddingNeeded = if (unpaddedTotalLength % 2 != 0) 1 else 0
        val totalLength = unpaddedTotalLength + paddingNeeded

        val buffer = ByteBuffer.allocate(totalLength).apply {
            order(ByteOrder.BIG_ENDIAN)

            // Octet 0: Version (3 bits = 0) | T (1 bit) | Reserved (4 bits = 0)
            val tBit = if (hasTimestamp) 1 else 0
            val octet0 = ((0 and 0x07) shl 5) or ((tBit and 0x01) shl 4)
            put(octet0.toByte())

            // Octet 1: Reserved (4 bits = 0) | Input Category (4 bits = 1 HIDC)
            val octet1 = (UibcInputCategory.HIDC.value and 0x0F)
            put(octet1.toByte())

            // Octets 2-3: Total Length
            putShort(totalLength.toShort())

            if (hasTimestamp) {
                putShort((timestamp!! and 0xFFFF).toShort())
            }

            // HIDC Message:
            // 1. HID Input Path (1 octet: USB = 1)
            put(HidInputPath.USB.value.toByte())
            // 2. HID Type (1 octet: MultiTouch = 3)
            put(HidType.MULTI_TOUCH.value.toByte())
            // 3. Usage (1 octet: Input Report = 0)
            put(HidUsage.INPUT_REPORT.value.toByte())
            // 4. Length of HIDC (2 octets: 10)
            putShort(reportSize.toShort())

            // 5. Touch Report (10 octets, Little Endian for HID values per USB HID specification)
            // Byte 0: Report ID (0x01)
            put(0x01.toByte())
            // Byte 1: Tip Switch (bit 0) | In Range (bit 1) -> 0x03 when down, 0x00 when lifted
            val status = if (isDown) 0x03 else 0x00
            put(status.toByte())
            // Byte 2: Contact Identifier
            put((contactId and 0x7F).toByte())
            // Bytes 3-4: X coordinate (16-bit little endian)
            put((hidX and 0xFF).toByte())
            put(((hidX shr 8) and 0xFF).toByte())
            // Bytes 5-6: Y coordinate (16-bit little endian)
            put((hidY and 0xFF).toByte())
            put(((hidY shr 8) and 0xFF).toByte())
            // Bytes 7-8: Scan Time (16-bit little endian, 100us units)
            put((scanTime and 0xFF).toByte())
            put(((scanTime shr 8) and 0xFF).toByte())
            // Byte 9: Contact count = 1 for both touch down and lift-off reports so Windows parses Tip Switch 1 -> 0
            put(1.toByte())

            if (paddingNeeded > 0) {
                put(0.toByte())
            }
        }

        return buffer.array()
    }

    /**
     * Constructs a WFD UIBC HIDC Absolute Mouse Input Report packet matching [WINDOWS_MOUSE_REPORT_DESCRIPTOR].
     * Maps normalized video coordinates to 15-bit absolute pointer coordinates (0..32767) without requiring
     * Windows Touchscreen Feature Reports or Scan Time clocks.
     */
    fun buildHidcAbsoluteMouseReportPacket(
        buttons: Int,
        normX: Int,
        normY: Int,
        videoWidth: Int,
        videoHeight: Int,
        timestamp: Int? = null
    ): ByteArray {
        val hasTimestamp = timestamp != null
        val headerSize = if (hasTimestamp) 6 else 4

        val absX = ((normX.toDouble() / videoWidth.coerceAtLeast(1)) * 32767.0).toInt().coerceIn(0, 32767)
        val absY = ((normY.toDouble() / videoHeight.coerceAtLeast(1)) * 32767.0).toInt().coerceIn(0, 32767)

        val reportSize = 5 // 1 buttons + 2 absX + 2 absY
        val hidcMessageLength = 1 + 1 + 1 + 2 + reportSize // 10 bytes
        val unpaddedTotalLength = headerSize + hidcMessageLength
        val paddingNeeded = if (unpaddedTotalLength % 2 != 0) 1 else 0
        val totalLength = unpaddedTotalLength + paddingNeeded

        val buffer = ByteBuffer.allocate(totalLength).apply {
            order(ByteOrder.BIG_ENDIAN)

            val tBit = if (hasTimestamp) 1 else 0
            val octet0 = ((0 and 0x07) shl 5) or ((tBit and 0x01) shl 4)
            put(octet0.toByte())

            val octet1 = (UibcInputCategory.HIDC.value and 0x0F)
            put(octet1.toByte())

            putShort(totalLength.toShort())

            if (hasTimestamp) {
                putShort((timestamp!! and 0xFFFF).toShort())
            }

            put(HidInputPath.USB.value.toByte())
            put(HidType.MOUSE.value.toByte())
            put(HidUsage.INPUT_REPORT.value.toByte())
            putShort(reportSize.toShort())

            // Byte 0: Buttons (bit 0 = Left, bit 1 = Right, bit 2 = Middle)
            put((buttons and 0x07).toByte())
            // Bytes 1-2: Absolute X (16-bit LE, 0..32767)
            put((absX and 0xFF).toByte())
            put(((absX shr 8) and 0xFF).toByte())
            // Bytes 3-4: Absolute Y (16-bit LE, 0..32767)
            put((absY and 0xFF).toByte())
            put(((absY shr 8) and 0xFF).toByte())

            if (paddingNeeded > 0) {
                put(0.toByte())
            }
        }

        return buffer.array()
    }

    /**
     * Constructs a WFD UIBC HIDC Mouse Input Report packet (Usage = 0x00).
     *
     * Grounded in WFD Spec Appendix E.10 (Default USB Mouse Report):
     * - Byte 0: Button bitmask (Bit 0: Left, Bit 1: Right, Bit 2: Middle)
     * - Byte 1: Signed 8-bit X relative displacement (-127..127)
     * - Byte 2: Signed 8-bit Y relative displacement (-127..127)
     * - Byte 3: Signed 8-bit Wheel displacement (-127..127)
     */
    fun buildHidcMouseReportPacket(
        buttons: Int,
        dx: Int,
        dy: Int,
        wheel: Int = 0,
        timestamp: Int? = null
    ): ByteArray {
        val hasTimestamp = timestamp != null
        val headerSize = if (hasTimestamp) 6 else 4

        val reportSize = 4 // 1 buttons + 1 dx + 1 dy + 1 wheel
        val hidcMessageLength = 1 + 1 + 1 + 2 + reportSize // 9 bytes
        val unpaddedTotalLength = headerSize + hidcMessageLength
        val paddingNeeded = if (unpaddedTotalLength % 2 != 0) 1 else 0
        val totalLength = unpaddedTotalLength + paddingNeeded

        val buffer = ByteBuffer.allocate(totalLength).apply {
            order(ByteOrder.BIG_ENDIAN)

            // Octet 0: Version (3 bits = 0) | T (1 bit) | Reserved (4 bits = 0)
            val tBit = if (hasTimestamp) 1 else 0
            val octet0 = ((0 and 0x07) shl 5) or ((tBit and 0x01) shl 4)
            put(octet0.toByte())

            // Octet 1: Reserved (4 bits = 0) | Input Category (4 bits = 1 HIDC)
            val octet1 = (UibcInputCategory.HIDC.value and 0x0F)
            put(octet1.toByte())

            // Octets 2-3: Total Length
            putShort(totalLength.toShort())

            if (hasTimestamp) {
                putShort((timestamp!! and 0xFFFF).toShort())
            }

            // HIDC Message:
            // 1. HID Input Path (1 octet: USB = 1)
            put(HidInputPath.USB.value.toByte())
            // 2. HID Type (1 octet: Mouse = 1)
            put(HidType.MOUSE.value.toByte())
            // 3. Usage (1 octet: Input Report = 0)
            put(HidUsage.INPUT_REPORT.value.toByte())
            // 4. Length of HIDC (2 octets: 4)
            putShort(reportSize.toShort())

            // 5. Mouse Report (4 octets)
            // Byte 0: Buttons (bit 0 = Left, bit 1 = Right, bit 2 = Middle)
            put((buttons and 0x07).toByte())
            // Byte 1: X displacement (signed 8-bit: -127..127)
            put(dx.coerceIn(-127, 127).toByte())
            // Byte 2: Y displacement (signed 8-bit: -127..127)
            put(dy.coerceIn(-127, 127).toByte())
            // Byte 3: Wheel (signed 8-bit: -127..127)
            put(wheel.coerceIn(-127, 127).toByte())

            if (paddingNeeded > 0) {
                put(0.toByte())
            }
        }

        return buffer.array()
    }

    /**
     * Constructs a WFD UIBC HIDC Keyboard Input Report packet (Usage = 0x00).
     *
     * Grounded in WFD Spec Appendix E.6 (Default USB Keyboard Report):
     * - Byte 0: Modifier bitmask (Ctrl, Shift, Alt, GUI)
     * - Byte 1: Reserved (0x00)
     * - Byte 2: Keycode (USB HID usage code, e.g. 0x65 for Context Menu/Application key)
     * - Bytes 3-7: Up to 5 additional keycodes (0x00 if single key)
     */
    fun buildHidcKeyboardReportPacket(
        modifiers: Int,
        keyCode: Int,
        timestamp: Int? = null
    ): ByteArray {
        val hasTimestamp = timestamp != null
        val headerSize = if (hasTimestamp) 6 else 4

        val reportSize = 8 // 1 modifiers + 1 reserved + 6 keycodes
        val hidcMessageLength = 1 + 1 + 1 + 2 + reportSize // 13 bytes
        val unpaddedTotalLength = headerSize + hidcMessageLength
        val paddingNeeded = if (unpaddedTotalLength % 2 != 0) 1 else 0
        val totalLength = unpaddedTotalLength + paddingNeeded

        val buffer = ByteBuffer.allocate(totalLength).apply {
            order(ByteOrder.BIG_ENDIAN)

            // Octet 0: Version (3 bits = 0) | T (1 bit) | Reserved (4 bits = 0)
            val tBit = if (hasTimestamp) 1 else 0
            val octet0 = ((0 and 0x07) shl 5) or ((tBit and 0x01) shl 4)
            put(octet0.toByte())

            // Octet 1: Reserved (4 bits = 0) | Input Category (4 bits = 1 HIDC)
            val octet1 = (UibcInputCategory.HIDC.value and 0x0F)
            put(octet1.toByte())

            // Octets 2-3: Total Length
            putShort(totalLength.toShort())

            if (hasTimestamp) {
                putShort((timestamp!! and 0xFFFF).toShort())
            }

            // HIDC Message:
            // 1. HID Input Path (1 octet: USB = 1)
            put(HidInputPath.USB.value.toByte())
            // 2. HID Type (1 octet: Keyboard = 0)
            put(HidType.KEYBOARD.value.toByte())
            // 3. Usage (1 octet: Input Report = 0)
            put(HidUsage.INPUT_REPORT.value.toByte())
            // 4. Length of HIDC (2 octets: 8)
            putShort(reportSize.toShort())

            // 5. Keyboard Report (8 octets)
            // Byte 0: Modifiers (bit 0 = LCtrl, bit 1 = LShift, bit 2 = LAlt, bit 3 = LGUI...)
            put((modifiers and 0xFF).toByte())
            // Byte 1: Reserved
            put(0.toByte())
            // Byte 2: Keycode (USB HID usage)
            put((keyCode and 0xFF).toByte())
            // Bytes 3-7: Unused key slots
            put(0.toByte())
            put(0.toByte())
            put(0.toByte())
            put(0.toByte())
            put(0.toByte())

            if (paddingNeeded > 0) {
                put(0.toByte())
            }
        }

        return buffer.array()
    }
    /**
     * Constructs a WFD UIBC HIDC Pen / Stylus Input Report packet (Report ID 2).
     *
     * Conforms to Microsoft Pen Input Specifications:
     * - 10-byte report payload:
     *   - Byte 0: Report ID (0x02)
     *   - Byte 1: Status byte:
     *       bit 0: Tip Switch (1 when pen tip is touching, 0 when hovering)
     *       bit 1: Barrel Switch (1 when stylus side button is pressed)
     *       bit 2: Eraser (1 when eraser button is active)
     *       bit 3: Invert (1 when inverted stylus tip)
     *       bit 4: In Range (1 when stylus is in hover proximity or touching)
     *       bits 5..7: Reserved (0)
     *   - Bytes 2-3: X coordinate (16-bit unsigned little endian, 0..32767)
     *   - Bytes 4-5: Y coordinate (16-bit unsigned little endian, 0..32767)
     *   - Bytes 6-7: Tip Pressure (16-bit unsigned little endian, 0..4095)
     *   - Byte 8: X Tilt (signed 8-bit, -90°..+90°)
     *   - Byte 9: Y Tilt (signed 8-bit, -90°..+90°)
     */
    fun buildHidcPenReportPacket(
        isDown: Boolean,
        inRange: Boolean,
        isBarrel: Boolean,
        isEraser: Boolean,
        normX: Int,
        normY: Int,
        pressure: Float,
        tiltXDeg: Float,
        tiltYDeg: Float,
        videoWidth: Int = 1920,
        videoHeight: Int = 1080,
        timestamp: Int? = null
    ): ByteArray {
        val hasTimestamp = timestamp != null
        val headerSize = if (hasTimestamp) 6 else 4

        val hidX = if (videoWidth > 0) {
            ((normX.toLong() * 32767L) / videoWidth).toInt().coerceIn(0, 32767)
        } else 0
        val hidY = if (videoHeight > 0) {
            ((normY.toLong() * 32767L) / videoHeight).toInt().coerceIn(0, 32767)
        } else 0

        val pressureVal = (pressure.coerceIn(0.0f, 1.0f) * 4095.0f).toInt().coerceIn(0, 4095)
        val tiltXVal = tiltXDeg.toInt().coerceIn(-90, 90)
        val tiltYVal = tiltYDeg.toInt().coerceIn(-90, 90)

        val reportSize = 10 // 1 ID + 1 status + 2 X + 2 Y + 2 Pressure + 1 TiltX + 1 TiltY
        val hidcMessageLength = 1 + 1 + 1 + 2 + reportSize // 15 bytes
        val unpaddedTotalLength = headerSize + hidcMessageLength
        val paddingNeeded = if (unpaddedTotalLength % 2 != 0) 1 else 0
        val totalLength = unpaddedTotalLength + paddingNeeded

        val buffer = ByteBuffer.allocate(totalLength).apply {
            order(ByteOrder.BIG_ENDIAN)

            // Octet 0: Version (3 bits = 0) | T (1 bit) | Reserved (4 bits = 0)
            val tBit = if (hasTimestamp) 1 else 0
            val octet0 = ((0 and 0x07) shl 5) or ((tBit and 0x01) shl 4)
            put(octet0.toByte())

            // Octet 1: Reserved (4 bits = 0) | Input Category (4 bits = 1 HIDC)
            val octet1 = (UibcInputCategory.HIDC.value and 0x0F)
            put(octet1.toByte())

            // Octets 2-3: Total Length
            putShort(totalLength.toShort())

            if (hasTimestamp) {
                putShort((timestamp!! and 0xFFFF).toShort())
            }

            // HIDC Message:
            // 1. HID Input Path (1 octet: USB = 1)
            put(HidInputPath.USB.value.toByte())
            // 2. HID Type (1 octet: SingleTouch / Pen Digitizer = 2)
            put(HidType.SINGLE_TOUCH.value.toByte())
            // 3. Usage (1 octet: Input Report = 0)
            put(HidUsage.INPUT_REPORT.value.toByte())
            // 4. Length of HIDC (2 octets: 10)
            putShort(reportSize.toShort())

            // 5. Pen Report (10 octets, Little Endian for HID values)
            // Byte 0: Report ID (0x02)
            put(0x02.toByte())
            // Byte 1: Status Byte
            var status = 0
            if (isDown) status = status or 0x01 // Tip Switch
            if (isBarrel) status = status or 0x02 // Barrel Switch
            if (isEraser) status = status or 0x04 // Eraser
            if (isEraser) status = status or 0x08 // Invert
            if (inRange) status = status or 0x10 // In Range
            put(status.toByte())

            // Bytes 2-3: X coordinate (16-bit little endian)
            put((hidX and 0xFF).toByte())
            put(((hidX shr 8) and 0xFF).toByte())

            // Bytes 4-5: Y coordinate (16-bit little endian)
            put((hidY and 0xFF).toByte())
            put(((hidY shr 8) and 0xFF).toByte())

            // Bytes 6-7: Tip Pressure (16-bit little endian)
            put((pressureVal and 0xFF).toByte())
            put(((pressureVal shr 8) and 0xFF).toByte())

            // Byte 8: X Tilt (signed 8-bit: -90..90)
            put(tiltXVal.toByte())

            // Byte 9: Y Tilt (signed 8-bit: -90..90)
            put(tiltYVal.toByte())

            if (paddingNeeded > 0) {
                put(0.toByte())
            }
        }

        return buffer.array()
    }

}
