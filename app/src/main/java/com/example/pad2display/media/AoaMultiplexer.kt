package com.example.pad2display.media

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Framed multiplexer for Android Open Accessory (AOA) bulk endpoints ("SSU2").
 *
 * Frame layout (big-endian):
 * - Bytes 0..3: ASCII magic "SSU2" (0x53 0x53 0x55 0x32)
 * - Byte  4   : Channel ID (0x01=RTSP, 0x02=MEDIA, 0x03=UIBC, 0x04=CONTROL)
 * - Byte  5   : Flags (0x00)
 * - Bytes 6..9: Unsigned 32-bit big-endian payload length
 * - Bytes 10..: Payload bytes
 */
data class AoaFrame(
    val channel: Byte,
    val flags: Byte,
    val payload: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AoaFrame) return false
        return channel == other.channel && flags == other.flags && payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = channel.toInt()
        result = 31 * result + flags.toInt()
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

object AoaMultiplexer {
    const val MAGIC_0: Byte = 0x53 // 'S'
    const val MAGIC_1: Byte = 0x53 // 'S'
    const val MAGIC_2: Byte = 0x55 // 'U'
    const val MAGIC_3: Byte = 0x32 // '2'
    const val HEADER_SIZE = 10

    const val CHANNEL_RTSP: Byte = 0x01
    const val CHANNEL_MEDIA: Byte = 0x02
    const val CHANNEL_UIBC: Byte = 0x03
    const val CHANNEL_CONTROL: Byte = 0x04

    const val MAX_RTSP_BYTES = 64 * 1024
    const val MAX_MEDIA_BYTES = 1024 * 1024
    const val MAX_UIBC_BYTES = 16 * 1024
    const val MAX_CONTROL_BYTES = 4 * 1024

    fun maxPayloadForChannel(channel: Byte): Int = when (channel) {
        CHANNEL_RTSP -> MAX_RTSP_BYTES
        CHANNEL_MEDIA -> MAX_MEDIA_BYTES
        CHANNEL_UIBC -> MAX_UIBC_BYTES
        CHANNEL_CONTROL -> MAX_CONTROL_BYTES
        else -> throw IOException("Unknown AOA channel: 0x${(channel.toInt() and 0xFF).toString(16)}")
    }

    fun encodeFrame(
        channel: Byte,
        payload: ByteArray,
        offset: Int = 0,
        length: Int = payload.size - offset,
        flags: Byte = 0x00
    ): ByteArray {
        require(offset >= 0 && length >= 0 && offset <= payload.size - length) {
            "Invalid slice offset=$offset length=$length size=${payload.size}"
        }
        val maxLen = maxPayloadForChannel(channel)
        if (length > maxLen) {
            throw IOException("AOA channel 0x${channel.toInt() and 0xFF} payload $length exceeds max $maxLen")
        }
        val out = ByteArray(HEADER_SIZE + length)
        out[0] = MAGIC_0
        out[1] = MAGIC_1
        out[2] = MAGIC_2
        out[3] = MAGIC_3
        out[4] = channel
        out[5] = flags
        out[6] = ((length ushr 24) and 0xFF).toByte()
        out[7] = ((length ushr 16) and 0xFF).toByte()
        out[8] = ((length ushr 8) and 0xFF).toByte()
        out[9] = (length and 0xFF).toByte()
        if (length > 0) {
            System.arraycopy(payload, offset, out, HEADER_SIZE, length)
        }
        return out
    }

    fun writeFrame(
        output: OutputStream,
        channel: Byte,
        payload: ByteArray,
        offset: Int = 0,
        length: Int = payload.size - offset,
        flags: Byte = 0x00
    ) {
        val frameBytes = encodeFrame(channel, payload, offset, length, flags)
        output.write(frameBytes)
        output.flush()
    }

    /**
     * Reads one framed SSU2 packet from [input].
     * Returns `null` on clean EOF prior to a header; throws [IOException] on truncated
     * headers/bodies or invalid framing.
     */
    fun readFrame(input: InputStream): AoaFrame? {
        val header = ByteArray(HEADER_SIZE)
        if (!readExactOrCleanEof(input, header, HEADER_SIZE)) {
            return null
        }
        if (header[0] != MAGIC_0 || header[1] != MAGIC_1 || header[2] != MAGIC_2 || header[3] != MAGIC_3) {
            throw IOException(
                String.format(
                    "Invalid AOA magic: %02X %02X %02X %02X",
                    header[0], header[1], header[2], header[3]
                )
            )
        }
        val channel = header[4]
        val flags = header[5]
        val maxLen = maxPayloadForChannel(channel)
        val rawLength = ((header[6].toLong() and 0xFFL) shl 24) or
            ((header[7].toLong() and 0xFFL) shl 16) or
            ((header[8].toLong() and 0xFFL) shl 8) or
            (header[9].toLong() and 0xFFL)
        if (rawLength > maxLen.toLong()) {
            throw IOException("AOA frame length $rawLength exceeds channel cap $maxLen")
        }
        val length = rawLength.toInt()
        val payload = ByteArray(length)
        if (length > 0 && !readExactBytes(input, payload, length)) {
            throw EOFException("Truncated AOA frame payload (expected $length bytes)")
        }
        return AoaFrame(channel = channel, flags = flags, payload = payload)
    }

    private fun readExactOrCleanEof(input: InputStream, dst: ByteArray, count: Int): Boolean {
        var total = 0
        var zeroReads = 0
        while (total < count) {
            val n = input.read(dst, total, count - total)
            if (n < 0) {
                if (total == 0) return false
                throw EOFException("Truncated AOA frame header (read $total/$count bytes)")
            }
            if (n == 0) {
                // USB ZLP (zero-length packet) must NOT be treated as EOF
                zeroReads++
                if (zeroReads > 1000) {
                    Thread.sleep(1)
                }
                continue
            }
            zeroReads = 0
            total += n
        }
        return true
    }

    private fun readExactBytes(input: InputStream, dst: ByteArray, count: Int): Boolean {
        var total = 0
        var zeroReads = 0
        while (total < count) {
            val n = input.read(dst, total, count - total)
            if (n < 0) {
                return false
            }
            if (n == 0) {
                zeroReads++
                if (zeroReads > 1000) {
                    Thread.sleep(1)
                }
                continue
            }
            zeroReads = 0
            total += n
        }
        return true
    }
}
