package com.example.pad2display.media

import android.util.Log
import com.example.pad2display.BuildConfig
import java.io.ByteArrayOutputStream

/**
 * High-performance lightweight MPEG-TS demuxer for Wi-Fi Display (Miracast / WFD).
 * Extracts H.264 (AVC) and H.265 (HEVC) elementary stream NAL units,
 * as well as AAC/LPCM audio frames from MPEG-2 Transport Stream packets.
 */
class TsDemuxer(
    private val onVideoAccessUnit: (data: ByteArray, length: Int, ptsUs: Long) -> Unit,
    private val onAudioAccessUnit: (data: ByteArray, length: Int, ptsUs: Long, isAac: Boolean) -> Unit
) {
    constructor(onVideoAccessUnit: (data: ByteArray, length: Int, ptsUs: Long) -> Unit) : this(
        onVideoAccessUnit,
        { _, _, _, _ -> }
    )

    var videoPid: Int = -1
        private set
    var audioPid: Int = -1
        private set
    var pmtPid: Int = -1
        private set
    var isAudioAac: Boolean = true
        private set
    var isVideoHevc: Boolean = false
        private set
    var onVideoCodecChanged: ((isHevc: Boolean) -> Unit)? = null

    private val videoBuffer = ByteArrayOutputStream(256 * 1024)
    private val audioBuffer = ByteArrayOutputStream(8 * 1024)

    companion object {
        const val MAX_VIDEO_FRAME_BYTES = 4 * 1024 * 1024 // 4 MB safety cap per access unit
        const val MAX_AUDIO_FRAME_BYTES = 64 * 1024       // 64 KB safety cap per audio unit
    }

    private var currentVideoPtsUs: Long = 0
    private var currentAudioPtsUs: Long = 0

    @Synchronized
    fun reset() {
        videoPid = -1
        audioPid = -1
        pmtPid = -1
        isAudioAac = true
        isVideoHevc = false
        videoBuffer.reset()
        audioBuffer.reset()
        currentVideoPtsUs = 0
        currentAudioPtsUs = 0
    }

    /**
     * Process an incoming RTP packet payload (starting after the 12-byte RTP header).
     * Usually contains 7 * 188-byte TS packets.
     */
    @Synchronized
    fun processRtpPayload(payload: ByteArray, offset: Int, length: Int) {
        if (offset < 0 || length < 0 || offset + length > payload.size) {
            return
        }
        var pos = offset
        val end = offset + length

        while (pos + 188 <= end) {
            // Find 0x47 sync byte
            if (payload[pos] != 0x47.toByte()) {
                pos++
                continue
            }

            parseTsPacket(payload, pos)
            pos += 188
        }
    }

    private fun parseTsPacket(data: ByteArray, start: Int) {
        val b1 = data[start + 1].toInt() and 0xFF
        val b2 = data[start + 2].toInt() and 0xFF
        val b3 = data[start + 3].toInt() and 0xFF

        val transportError = (b1 and 0x80) != 0
        if (transportError) return

        val payloadUnitStart = (b1 and 0x40) != 0
        val pid = ((b1 and 0x1F) shl 8) or b2

        val adaptationControl = (b3 and 0x30) ushr 4
        if (adaptationControl == 0 || adaptationControl == 2) {
            // No payload
            return
        }

        var payloadStart = start + 4
        if (adaptationControl == 3) {
            val adaptLen = data[start + 4].toInt() and 0xFF
            payloadStart = start + 5 + adaptLen
        }

        val packetEnd = start + 188
        if (payloadStart >= packetEnd) return
        val payloadLen = packetEnd - payloadStart

        // 1. Check for Program Association Table (PAT) on PID 0x0000
        if (pid == 0) {
            parsePat(data, payloadStart, payloadLen, payloadUnitStart)
            return
        }

        // 2. Check for Program Map Table (PMT) on negotiated pmtPid
        if (pid == pmtPid && pmtPid != -1) {
            parsePmt(data, payloadStart, payloadLen, payloadUnitStart)
            return
        }

        // 3. Fallback / Direct Auto-detection from PES Start Codes (00 00 01 <stream_id>):
        if (payloadUnitStart && payloadLen >= 4) {
            val p0 = data[payloadStart].toInt() and 0xFF
            val p1 = data[payloadStart + 1].toInt() and 0xFF
            val p2 = data[payloadStart + 2].toInt() and 0xFF
            val streamId = data[payloadStart + 3].toInt() and 0xFF

            if (p0 == 0x00 && p1 == 0x00 && p2 == 0x01) {
                // Video PES stream IDs: 0xE0..0xEF
                if (streamId in 0xE0..0xEF) {
                    if (videoPid != pid) {
                        videoPid = pid
                        if (BuildConfig.DEBUG) {
                            Log.i("TsDemuxer", "Discovered Video Stream PID: 0x${pid.toString(16).uppercase()} ($pid)")
                        }
                    }
                }
                // Audio PES stream IDs: 0xC0..0xDF (MPEG/AAC) or 0xBD (LPCM / Private Stream 1)
                else if (streamId in 0xC0..0xDF || streamId == 0xBD) {
                    if (audioPid != pid) {
                        audioPid = pid
                        isAudioAac = streamId != 0xBD
                        if (BuildConfig.DEBUG) {
                            Log.i("TsDemuxer", "Discovered Audio Stream PID: 0x${pid.toString(16).uppercase()} ($pid), streamId: 0x${streamId.toString(16).uppercase()}, isAac=$isAudioAac")
                        }
                    }
                }
            }
        }

        // 4. Demux Video Stream
        if (pid == videoPid && videoPid != -1) {
            processVideoPacket(data, payloadStart, payloadLen, packetEnd, payloadUnitStart)
            return
        }

        // 5. Demux Audio Stream
        if (pid == audioPid && audioPid != -1) {
            processAudioPacket(data, payloadStart, payloadLen, packetEnd, payloadUnitStart)
            return
        }
    }

    private fun processVideoPacket(data: ByteArray, payloadStart: Int, payloadLen: Int, packetEnd: Int, payloadUnitStart: Boolean) {
        if (payloadUnitStart) {
            flushVideoFrame()

            // Parse PES header only if valid PES start code prefix (00 00 01) is present
            if (payloadLen >= 9 &&
                data[payloadStart] == 0x00.toByte() &&
                data[payloadStart + 1] == 0x00.toByte() &&
                data[payloadStart + 2] == 0x01.toByte()
            ) {
                val pesHeaderDataLen = data[payloadStart + 8].toInt() and 0xFF
                val pesHeaderTotal = 9 + pesHeaderDataLen

                // Monotonic local timestamp to prevent PTS jitter and clock drift stalls
                currentVideoPtsUs = System.nanoTime() / 1000

                val esStart = payloadStart + pesHeaderTotal
                if (esStart < packetEnd) {
                    val esLen = packetEnd - esStart
                    appendBounded(videoBuffer, data, esStart, esLen, MAX_VIDEO_FRAME_BYTES)
                }
            }
        } else {
            appendBounded(videoBuffer, data, payloadStart, payloadLen, MAX_VIDEO_FRAME_BYTES)
        }
    }

    private fun processAudioPacket(data: ByteArray, payloadStart: Int, payloadLen: Int, packetEnd: Int, payloadUnitStart: Boolean) {
        if (payloadUnitStart) {
            flushAudioFrame()

            if (payloadLen >= 9 &&
                data[payloadStart] == 0x00.toByte() &&
                data[payloadStart + 1] == 0x00.toByte() &&
                data[payloadStart + 2] == 0x01.toByte()
            ) {
                val pesHeaderDataLen = data[payloadStart + 8].toInt() and 0xFF
                val pesHeaderTotal = 9 + pesHeaderDataLen

                currentAudioPtsUs = System.nanoTime() / 1000

                val esStart = payloadStart + pesHeaderTotal
                if (esStart < packetEnd) {
                    val esLen = packetEnd - esStart
                    appendBounded(audioBuffer, data, esStart, esLen, MAX_AUDIO_FRAME_BYTES)
                }
            }
        } else {
            appendBounded(audioBuffer, data, payloadStart, payloadLen, MAX_AUDIO_FRAME_BYTES)
        }
    }

    private fun appendBounded(
        buffer: ByteArrayOutputStream,
        data: ByteArray,
        offset: Int,
        len: Int,
        maxBytes: Int
    ) {
        if (len <= 0) return
        if (buffer.size() + len > maxBytes) {
            if (BuildConfig.DEBUG) {
                Log.w("TsDemuxer", "Access unit exceeded $maxBytes bytes; dropping incomplete frame")
            }
            buffer.reset()
            return
        }
        buffer.write(data, offset, len)
    }

    private fun flushVideoFrame() {
        if (videoBuffer.size() > 0) {
            val bytes = videoBuffer.toByteArray()
            onVideoAccessUnit(bytes, bytes.size, currentVideoPtsUs)
            videoBuffer.reset()
        }
    }

    private fun flushAudioFrame() {
        if (audioBuffer.size() > 0) {
            val bytes = audioBuffer.toByteArray()
            onAudioAccessUnit(bytes, bytes.size, currentAudioPtsUs, isAudioAac)
            audioBuffer.reset()
        }
    }

    /**
     * Parse MPEG-TS Program Association Table (PAT) to locate Program Map Table PID.
     */
    private fun parsePat(data: ByteArray, offset: Int, length: Int, payloadUnitStart: Boolean) {
        var pos = offset
        if (payloadUnitStart && length > 0) {
            val pointerField = data[pos].toInt() and 0xFF
            pos += 1 + pointerField
        }

        if (pos + 8 >= offset + length) return
        val tableId = data[pos].toInt() and 0xFF
        if (tableId != 0x00) return // Table ID must be 0x00 for PAT

        val sectionLength = ((data[pos + 1].toInt() and 0x0F) shl 8) or (data[pos + 2].toInt() and 0xFF)
        val sectionEnd = (pos + 3 + sectionLength).coerceAtMost(offset + length)

        // Skip table_id(1) + flags/section_length(2) + transport_stream_id(2) + version(1) + section_num(1) + last_section_num(1) = 8 bytes
        var ptr = pos + 8
        while (ptr + 4 <= sectionEnd - 4) { // Exclude 4-byte CRC32 at the end
            val programNum = ((data[ptr].toInt() and 0xFF) shl 8) or (data[ptr + 1].toInt() and 0xFF)
            val pid = ((data[ptr + 2].toInt() and 0x1F) shl 8) or (data[ptr + 3].toInt() and 0xFF)
            if (programNum != 0) {
                if (pmtPid != pid) {
                    pmtPid = pid
                    if (BuildConfig.DEBUG) {
                        Log.i("TsDemuxer", "Discovered PMT PID: 0x${pid.toString(16).uppercase()} ($pid) for Program $programNum")
                    }
                }
                break
            }
            ptr += 4
        }
    }

    /**
     * Parse MPEG-TS Program Map Table (PMT) to extract video and audio elementary PIDs.
     */
    private fun parsePmt(data: ByteArray, offset: Int, length: Int, payloadUnitStart: Boolean) {
        var pos = offset
        if (payloadUnitStart && length > 0) {
            val pointerField = data[pos].toInt() and 0xFF
            pos += 1 + pointerField
        }

        if (pos + 12 > offset + length) return
        val tableId = data[pos].toInt() and 0xFF
        if (tableId != 0x02) return // Table ID must be 0x02 for PMT

        val sectionLength = ((data[pos + 1].toInt() and 0x0F) shl 8) or (data[pos + 2].toInt() and 0xFF)
        val sectionEnd = (pos + 3 + sectionLength).coerceAtMost(offset + length)

        val programInfoLength = ((data[pos + 10].toInt() and 0x0F) shl 8) or (data[pos + 11].toInt() and 0xFF)
        var ptr = pos + 12 + programInfoLength

        while (ptr + 5 <= sectionEnd - 4) { // Exclude 4-byte CRC32
            val streamType = data[ptr].toInt() and 0xFF
            val elementaryPid = ((data[ptr + 1].toInt() and 0x1F) shl 8) or (data[ptr + 2].toInt() and 0xFF)
            val esInfoLength = ((data[ptr + 3].toInt() and 0x0F) shl 8) or (data[ptr + 4].toInt() and 0xFF)

            when (streamType) {
                // H.264 / AVC video
                0x1B -> {
                    if (videoPid != elementaryPid || isVideoHevc) {
                        videoPid = elementaryPid
                        isVideoHevc = false
                        if (BuildConfig.DEBUG) {
                            Log.i("TsDemuxer", "PMT: Identified H.264/AVC Video PID 0x${elementaryPid.toString(16).uppercase()}")
                        }
                        onVideoCodecChanged?.invoke(false)
                    }
                }
                // H.265 / HEVC video
                0x24 -> {
                    if (videoPid != elementaryPid || !isVideoHevc) {
                        videoPid = elementaryPid
                        isVideoHevc = true
                        if (BuildConfig.DEBUG) {
                            Log.i("TsDemuxer", "PMT: Identified H.265/HEVC Video PID 0x${elementaryPid.toString(16).uppercase()}")
                        }
                        onVideoCodecChanged?.invoke(true)
                    }
                }
                // AAC Audio (ADTS / LATM)
                0x0F, 0x11 -> {
                    if (audioPid != elementaryPid) {
                        audioPid = elementaryPid
                        isAudioAac = true
                        if (BuildConfig.DEBUG) {
                            Log.i("TsDemuxer", "PMT: Identified AAC Audio PID 0x${elementaryPid.toString(16).uppercase()} (Stream Type: 0x${streamType.toString(16).uppercase()})")
                        }
                    }
                }
                // LPCM Audio (Wi-Fi Display / Blu-ray)
                0x83 -> {
                    if (audioPid != elementaryPid) {
                        audioPid = elementaryPid
                        isAudioAac = false
                        if (BuildConfig.DEBUG) {
                            Log.i("TsDemuxer", "PMT: Identified LPCM Audio PID 0x${elementaryPid.toString(16).uppercase()}")
                        }
                    }
                }
                // MPEG-1/2 Audio or AC3
                0x03, 0x04, 0x81 -> {
                    if (audioPid != elementaryPid) {
                        audioPid = elementaryPid
                        isAudioAac = false
                        if (BuildConfig.DEBUG) {
                            Log.i("TsDemuxer", "PMT: Identified Audio PID 0x${elementaryPid.toString(16).uppercase()} (Stream Type: 0x${streamType.toString(16).uppercase()})")
                        }
                    }
                }
            }
            ptr += 5 + esInfoLength
        }
    }
}
