package com.example.pad2display

import com.example.pad2display.media.AdtsHeader
import com.example.pad2display.media.TsDemuxer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Comprehensive unit test suite for PC Audio Streaming, ADTS Parsing,
 * and MPEG-TS Audio Elementary Stream Demuxing (Milestone 11).
 */
class AudioTest {

    @Test
    fun testAdtsHeaderParsingValid48kHzStereo() {
        // Construct standard 7-byte ADTS header for 48kHz Stereo AAC-LC, length 360 bytes
        val frameLen = 360
        val header = ByteArray(7)
        header[0] = 0xFF.toByte()
        header[1] = 0xF1.toByte() // MPEG-4, Layer 00, No CRC (protection absent = 1)
        // profile=2 (AAC-LC) -> (1 << 6), sampleRateIdx=3 (48kHz) -> (3 << 2), channelConfig=2 (bit 2 = 0)
        header[2] = ((1 shl 6) or (3 shl 2)).toByte() // 0x4C
        // channelConfig bits 1..0 = 2 -> (2 << 6) = 0x80 | frameLen high 2 bits
        header[3] = (0x80 or ((frameLen shr 11) and 0x03)).toByte()
        header[4] = ((frameLen shr 3) and 0xFF).toByte()
        header[5] = (((frameLen and 0x07) shl 5) or 0x1F).toByte()
        header[6] = 0xFC.toByte()

        val parsed = AdtsHeader.parse(header, 0, header.size)
        assertNotNull("ADTS header parsing must succeed for valid header", parsed)
        assertEquals(2, parsed!!.profile)
        assertEquals(48000, parsed.sampleRate)
        assertEquals(2, parsed.channelCount)
        assertEquals(frameLen, parsed.frameLength)
    }

    @Test
    fun testAdtsHeaderParsingValid44kHzMono() {
        val frameLen = 180
        val header = ByteArray(7)
        header[0] = 0xFF.toByte()
        header[1] = 0xF9.toByte() // MPEG-2 AAC, Layer 00, No CRC
        // profile=2 -> (1 << 6), sampleRateIdx=4 (44.1kHz) -> (4 << 2), channelConfig=1 (bit 2 = 0)
        header[2] = ((1 shl 6) or (4 shl 2)).toByte() // 0x50
        // channelConfig=1 -> (1 << 6) = 0x40
        header[3] = (0x40 or ((frameLen shr 11) and 0x03)).toByte()
        header[4] = ((frameLen shr 3) and 0xFF).toByte()
        header[5] = (((frameLen and 0x07) shl 5) or 0x1F).toByte()
        header[6] = 0xFC.toByte()

        val parsed = AdtsHeader.parse(header, 0, header.size)
        assertNotNull(parsed)
        assertEquals(44100, parsed!!.sampleRate)
        assertEquals(1, parsed.channelCount)
        assertEquals(frameLen, parsed.frameLength)
    }

    @Test
    fun testAdtsHeaderParsingCorruptSyncword() {
        val corrupted = byteArrayOf(0x00, 0xF1.toByte(), 0x4C, 0x80.toByte(), 0x10, 0x1F, 0xFC.toByte())
        val parsed = AdtsHeader.parse(corrupted, 0, corrupted.size)
        assertNull("Corrupt syncword must return null", parsed)
    }

    @Test
    fun testAdtsHeaderParsingTruncatedBuffer() {
        val truncated = byteArrayOf(0xFF.toByte(), 0xF1.toByte(), 0x4C)
        val parsed = AdtsHeader.parse(truncated, 0, truncated.size)
        assertNull("Truncated header (< 7 bytes) must return null", parsed)
    }

    @Test
    fun testAudioSpecificConfigGeneration() {
        // profile=2 (AAC-LC, 5 bits: 00010), sampleRate=48000 (idx 3, 4 bits: 0011), channels=2 (4 bits: 0010)
        // Binary: 00010 0011 0010 000 = 0x11, 0x90
        val csd0 = AdtsHeader.buildAudioSpecificConfig(profile = 2, sampleRate = 48000, channelCount = 2)
        assertEquals(2, csd0.size)
        assertEquals(0x11.toByte(), csd0[0])
        assertEquals(0x90.toByte(), csd0[1])

        // 44.1kHz Stereo: sampleRateIdx=4 (0100) -> 00010 0100 0010 000 = 0x12, 0x10
        val csd44k = AdtsHeader.buildAudioSpecificConfig(profile = 2, sampleRate = 44100, channelCount = 2)
        assertEquals(2, csd44k.size)
        assertEquals(0x12.toByte(), csd44k[0])
        assertEquals(0x10.toByte(), csd44k[1])
    }

    @Test
    fun testTsDemuxerAudioStreamAutoDetection() {
        var videoFramesCount = 0
        var audioFramesCount = 0
        var lastAudioIsAac = false
        var lastAudioLength = 0

        val demuxer = TsDemuxer(
            onVideoAccessUnit = { _, _, _ ->
                videoFramesCount++
            },
            onAudioAccessUnit = { _, len, _, isAac ->
                audioFramesCount++
                lastAudioIsAac = isAac
                lastAudioLength = len
            }
        )

        val audioPid = 0x1100 // Common Windows Miracast Audio PID
        val tsPacket = ByteArray(188)
        tsPacket[0] = 0x47.toByte() // Sync byte
        // PID 0x1100: high 5 bits = 0x11, low 8 bits = 0x00, payloadUnitStart = 1 (0x40)
        tsPacket[1] = (0x40 or ((audioPid shr 8) and 0x1F)).toByte()
        tsPacket[2] = (audioPid and 0xFF).toByte()
        tsPacket[3] = 0x10.toByte() // adaptationControl = 1 (payload only), continuity = 0

        // Audio PES header: 00 00 01 C0
        tsPacket[4] = 0x00.toByte()
        tsPacket[5] = 0x00.toByte()
        tsPacket[6] = 0x01.toByte()
        tsPacket[7] = 0xC0.toByte() // Stream ID 0xC0 = Audio stream 0
        tsPacket[8] = 0x00.toByte() // PES length
        tsPacket[9] = 50.toByte()
        tsPacket[10] = 0x80.toByte() // flags 1
        tsPacket[11] = 0x00.toByte() // flags 2 (no PTS)
        tsPacket[12] = 0x00.toByte() // pes_header_data_length = 0

        // Fill payload with synthetic ADTS bytes
        for (i in 13 until 188) {
            tsPacket[i] = (i and 0xFF).toByte()
        }

        // Process first packet
        demuxer.processRtpPayload(tsPacket, 0, 188)

        // Verify PID detection
        assertEquals(audioPid, demuxer.audioPid)
        assertTrue(demuxer.isAudioAac)
        assertEquals(0, audioFramesCount) // Not flushed yet

        // Process second packet with payloadUnitStart=1 to trigger frame flush
        tsPacket[3] = 0x11.toByte() // Increment continuity counter
        demuxer.processRtpPayload(tsPacket, 0, 188)

        assertEquals("First audio frame should be flushed on next unit start", 1, audioFramesCount)
        assertTrue(lastAudioIsAac)
        assertEquals(188 - 13, lastAudioLength)
    }

    @Test
    fun testTsDemuxerLpcmDetection() {
        var audioFlushed = false
        var isAacDetected = true

        val demuxer = TsDemuxer(
            onVideoAccessUnit = { _, _, _ -> },
            onAudioAccessUnit = { _, _, _, isAac ->
                audioFlushed = true
                isAacDetected = isAac
            }
        )

        val lpcmPid = 0x1012
        val tsPacket = ByteArray(188)
        tsPacket[0] = 0x47.toByte()
        tsPacket[1] = (0x40 or ((lpcmPid shr 8) and 0x1F)).toByte()
        tsPacket[2] = (lpcmPid and 0xFF).toByte()
        tsPacket[3] = 0x10.toByte()

        // LPCM PES header with Private Stream 1 (0xBD)
        tsPacket[4] = 0x00.toByte()
        tsPacket[5] = 0x00.toByte()
        tsPacket[6] = 0x01.toByte()
        tsPacket[7] = 0xBD.toByte() // Private stream 1 (LPCM)
        tsPacket[8] = 0x00.toByte()
        tsPacket[9] = 40.toByte()
        tsPacket[10] = 0x80.toByte()
        tsPacket[11] = 0x00.toByte()
        tsPacket[12] = 0x00.toByte() // header data len = 0

        demuxer.processRtpPayload(tsPacket, 0, 188)

        assertEquals(lpcmPid, demuxer.audioPid)
        assertFalse("streamId 0xBD should be identified as non-AAC (LPCM)", demuxer.isAudioAac)

        // Flush with next packet
        demuxer.processRtpPayload(tsPacket, 0, 188)
        assertTrue(audioFlushed)
        assertFalse(isAacDetected)
    }

    @Test
    fun testTsDemuxerReset() {
        val demuxer = TsDemuxer(
            onVideoAccessUnit = { _, _, _ -> },
            onAudioAccessUnit = { _, _, _, _ -> }
        )

        val dummyPacket = ByteArray(188)
        dummyPacket[0] = 0x47.toByte()
        dummyPacket[1] = 0x41.toByte() // PID 0x0100
        dummyPacket[2] = 0x00.toByte()
        dummyPacket[3] = 0x10.toByte()
        dummyPacket[4] = 0x00.toByte()
        dummyPacket[5] = 0x00.toByte()
        dummyPacket[6] = 0x01.toByte()
        dummyPacket[7] = 0xC0.toByte() // Audio

        demuxer.processRtpPayload(dummyPacket, 0, 188)
        assertEquals(0x0100, demuxer.audioPid)

        demuxer.reset()
        assertEquals(-1, demuxer.audioPid)
        assertEquals(-1, demuxer.videoPid)
        assertEquals(-1, demuxer.pmtPid)
    }

    @Test
    fun testTsDemuxerBoundsAndBufferCap() {
        var videoUnits = 0
        val demuxer = TsDemuxer(
            onVideoAccessUnit = { _, _, _ -> videoUnits++ },
            onAudioAccessUnit = { _, _, _, _ -> }
        )

        val small = ByteArray(188)
        // Out-of-bounds offset/length must safely no-op without throwing
        demuxer.processRtpPayload(small, -1, 188)
        demuxer.processRtpPayload(small, 10, 188)
        assertEquals(0, videoUnits)

        // Identify video PID 0x1011 via initial PUST packet
        val pid = 0x1011
        val initPkt = ByteArray(188)
        initPkt[0] = 0x47
        initPkt[1] = (0x40 or ((pid shr 8) and 0x1F)).toByte()
        initPkt[2] = (pid and 0xFF).toByte()
        initPkt[3] = 0x10
        initPkt[4] = 0x00; initPkt[5] = 0x00; initPkt[6] = 0x01; initPkt[7] = 0xE0.toByte()
        demuxer.processRtpPayload(initPkt, 0, 188)

        // Feed > MAX_VIDEO_FRAME_BYTES of continuation packets (PUST=0) without a flush
        val contPkt = ByteArray(188)
        contPkt[0] = 0x47
        contPkt[1] = ((pid shr 8) and 0x1F).toByte() // PUST=0
        contPkt[2] = (pid and 0xFF).toByte()
        contPkt[3] = 0x10
        val packetsNeeded = (TsDemuxer.MAX_VIDEO_FRAME_BYTES / 184) + 5
        for (i in 0 until packetsNeeded) {
            demuxer.processRtpPayload(contPkt, 0, 188)
        }

        // Next PUST=1 flushes only what remained after the safety cap reset (well below MAX_VIDEO_FRAME_BYTES)
        var lastUnitLen = -1
        val capDemuxer = TsDemuxer(
            onVideoAccessUnit = { _, len, _ -> lastUnitLen = len },
            onAudioAccessUnit = { _, _, _, _ -> }
        )
        capDemuxer.processRtpPayload(initPkt, 0, 188)
        for (i in 0 until packetsNeeded) {
            capDemuxer.processRtpPayload(contPkt, 0, 188)
        }
        capDemuxer.processRtpPayload(initPkt, 0, 188)
        assertEquals("Oversized frame must be discarded until next PUSI without leaking truncated tail", -1, lastUnitLen)

        // Verify valid frame immediately following an oversized drop still flushes cleanly
        val smallPkt = initPkt.copyOf()
        smallPkt[13] = 0x00; smallPkt[14] = 0x00; smallPkt[15] = 0x01; smallPkt[16] = 0x67
        capDemuxer.processRtpPayload(smallPkt, 0, 188)
        capDemuxer.processRtpPayload(initPkt, 0, 188)
        assertTrue("Valid frame after oversized drop must flush cleanly", lastUnitLen in 1..188)

        // Verify 9-byte CRC ADTS header parsing sets protectionAbsent = false
        val adtsCrc = AdtsHeader.parse(byteArrayOf(0xFF.toByte(), 0xF0.toByte(), 0x4C, 0x80.toByte(), 0x01, 0x40.toByte(), 0xFC.toByte()), 0, 7)
        assertNotNull(adtsCrc)
        assertFalse("ADTS bit0=0 must set protectionAbsent=false (9-byte header)", adtsCrc!!.protectionAbsent)
    }

    @Test
    fun testAudioPlayerStartStopLifecycleSafe() {
        val player = com.example.pad2display.media.AudioPlayer()
        player.start()
        player.feedAudioData(byteArrayOf(0xFF.toByte(), 0xF1.toByte(), 0x4C, 0x80.toByte(), 0x01, 0x1F, 0xFC.toByte()), 7, 1000L, true)
        player.stop()
        player.release()
    }

    @Test
    fun testAudioPlayerAlternatingSampleRateAdtsLifecycleSafe() {
        fun makeAdtsFrame(sampleRateIdx: Int, frameLen: Int = 16): ByteArray {
            val frame = ByteArray(frameLen)
            frame[0] = 0xFF.toByte()
            frame[1] = 0xF1.toByte()
            frame[2] = ((1 shl 6) or (sampleRateIdx shl 2)).toByte()
            frame[3] = (0x80 or ((frameLen shr 11) and 0x03)).toByte()
            frame[4] = ((frameLen shr 3) and 0xFF).toByte()
            frame[5] = (((frameLen and 0x07) shl 5) or 0x1F).toByte()
            frame[6] = 0xFC.toByte()
            return frame
        }

        val adts48k = makeAdtsFrame(sampleRateIdx = 3) // 48000 Hz stereo
        val adts44k = makeAdtsFrame(sampleRateIdx = 4) // 44100 Hz stereo

        val player = com.example.pad2display.media.AudioPlayer()
        player.start()
        for (i in 0 until 6) {
            val frame = if (i % 2 == 0) adts48k else adts44k
            player.feedAudioData(frame, frame.size, i * 20_000L, true)
        }
        Thread.sleep(80)
        player.stop()
        player.release()
    }
}
