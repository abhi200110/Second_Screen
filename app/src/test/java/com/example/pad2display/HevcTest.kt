package com.example.pad2display

import com.example.pad2display.media.TsDemuxer
import com.example.pad2display.media.VideoCodecType
import com.example.pad2display.media.VideoDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Comprehensive unit test suite for HEVC / H.265 Hardware Video Decoding (Milestone 12).
 * Validates 2-byte NAL parsing, parameter set aggregation (csd-0),
 * MPEG-TS PMT stream type 0x24 detection, and dynamic codec transitions.
 */
class HevcTest {

    @Test
    fun testHevcNalUnitTypeParsing() {
        // In HEVC, NAL unit header is 2 bytes:
        // Byte 0: forbidden_zero_bit(1) | nal_unit_type(6) | nuh_layer_id(1)
        // nal_unit_type = (byte0 ushr 1) and 0x3F

        // VPS: type 32 (0x20) -> (32 << 1) = 0x40
        val vpsHeader = 0x40
        assertEquals(32, (vpsHeader ushr 1) and 0x3F)

        // SPS: type 33 (0x21) -> (33 << 1) = 0x42
        val spsHeader = 0x42
        assertEquals(33, (spsHeader ushr 1) and 0x3F)

        // PPS: type 34 (0x22) -> (34 << 1) = 0x44
        val ppsHeader = 0x44
        assertEquals(34, (ppsHeader ushr 1) and 0x3F)

        // IDR_W_RADL: type 19 (0x13) -> (19 << 1) = 0x26
        val idr19Header = 0x26
        assertEquals(19, (idr19Header ushr 1) and 0x3F)

        // IDR_N_LP: type 20 (0x14) -> (20 << 1) = 0x28
        val idr20Header = 0x28
        assertEquals(20, (idr20Header ushr 1) and 0x3F)

        // CRA_NUT: type 21 (0x15) -> (21 << 1) = 0x2A
        val craHeader = 0x2A
        assertEquals(21, (craHeader ushr 1) and 0x3F)

        // TRAIL_R: type 1 (0x01) -> (1 << 1) = 0x02
        val trailRHeader = 0x02
        assertEquals(1, (trailRHeader ushr 1) and 0x3F)
    }

    @Test
    fun testVideoDecoderExtractNalUnitsHevc() {
        val decoder = VideoDecoder()

        // Construct Annex-B stream with HEVC VPS (32), SPS (33), PPS (34), IDR (19)
        val vpsNal = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x40.toByte(), 0x01, 0x0C, 0x01)
        val spsNal = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x42.toByte(), 0x01, 0x01, 0x60.toByte())
        val ppsNal = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x44.toByte(), 0x01, 0xC0.toByte(), 0x80.toByte())
        val idrNal = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x26.toByte(), 0x01, 0xAF.toByte(), 0x05)

        val stream = ByteArray(vpsNal.size + spsNal.size + ppsNal.size + idrNal.size)
        var offset = 0
        System.arraycopy(vpsNal, 0, stream, offset, vpsNal.size); offset += vpsNal.size
        System.arraycopy(spsNal, 0, stream, offset, spsNal.size); offset += spsNal.size
        System.arraycopy(ppsNal, 0, stream, offset, ppsNal.size); offset += ppsNal.size
        System.arraycopy(idrNal, 0, stream, offset, idrNal.size)

        val nals = decoder.extractNalUnits(stream, stream.size, isHevc = true)
        assertEquals("Must extract 4 NAL units for HEVC stream", 4, nals.size)

        assertEquals("First NAL must be VPS (type 32)", 32, nals[0].type)
        assertEquals("Second NAL must be SPS (type 33)", 33, nals[1].type)
        assertEquals("Third NAL must be PPS (type 34)", 34, nals[2].type)
        assertEquals("Fourth NAL must be IDR_W_RADL (type 19)", 19, nals[3].type)
    }

    @Test
    fun testVideoDecoderExtractNalUnitsAvc() {
        val decoder = VideoDecoder()

        // Construct Annex-B stream with AVC SPS (7), PPS (8), IDR (5)
        val spsNal = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x67.toByte(), 0x42, 0x00, 0x1F)
        val ppsNal = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x68.toByte(), 0xCE.toByte(), 0x38)
        val idrNal = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x65.toByte(), 0x88.toByte(), 0x84.toByte())

        val stream = ByteArray(spsNal.size + ppsNal.size + idrNal.size)
        var offset = 0
        System.arraycopy(spsNal, 0, stream, offset, spsNal.size); offset += spsNal.size
        System.arraycopy(ppsNal, 0, stream, offset, ppsNal.size); offset += ppsNal.size
        System.arraycopy(idrNal, 0, stream, offset, idrNal.size)

        val nals = decoder.extractNalUnits(stream, stream.size, isHevc = false)
        assertEquals("Must extract 3 NAL units for AVC stream", 3, nals.size)
        assertEquals(7, nals[0].type) // SPS
        assertEquals(8, nals[1].type) // PPS
        assertEquals(5, nals[2].type) // IDR
    }

    @Test
    fun testBuildHevcCsd0() {
        val decoder = VideoDecoder()

        val vps = byteArrayOf(0x40.toByte(), 0x01, 0x02)
        val sps = byteArrayOf(0x42.toByte(), 0x01, 0x03, 0x04)
        val pps = byteArrayOf(0x44.toByte(), 0x01, 0x05)

        val csd0 = decoder.buildHevcCsd0(vps, sps, pps)
        assertNotNull("csd-0 must not be null", csd0)

        // Verify that csd-0 contains all 3 parameter sets with 4-byte Annex-B start codes (00 00 00 01)
        // 3 start codes of 4 bytes = 12 bytes + 3 + 4 + 3 = 22 bytes total
        val expectedSize = (4 + vps.size) + (4 + sps.size) + (4 + pps.size)
        assertEquals(expectedSize, csd0.size)

        // Verify start codes
        assertEquals(0x00.toByte(), csd0[0])
        assertEquals(0x00.toByte(), csd0[1])
        assertEquals(0x00.toByte(), csd0[2])
        assertEquals(0x01.toByte(), csd0[3])
        assertEquals(0x40.toByte(), csd0[4]) // VPS start

        val spsOffset = 4 + vps.size
        assertEquals(0x00.toByte(), csd0[spsOffset])
        assertEquals(0x00.toByte(), csd0[spsOffset + 1])
        assertEquals(0x00.toByte(), csd0[spsOffset + 2])
        assertEquals(0x01.toByte(), csd0[spsOffset + 3])
        assertEquals(0x42.toByte(), csd0[spsOffset + 4]) // SPS start

        val ppsOffset = spsOffset + 4 + sps.size
        assertEquals(0x00.toByte(), csd0[ppsOffset])
        assertEquals(0x00.toByte(), csd0[ppsOffset + 1])
        assertEquals(0x00.toByte(), csd0[ppsOffset + 2])
        assertEquals(0x01.toByte(), csd0[ppsOffset + 3])
        assertEquals(0x44.toByte(), csd0[ppsOffset + 4]) // PPS start
    }

    @Test
    fun testTsDemuxerPmtHevcStreamDetection() {
        var codecSignaled: Boolean? = null
        val demuxer = TsDemuxer(
            onVideoAccessUnit = { _, _, _ -> },
            onAudioAccessUnit = { _, _, _, _ -> }
        ).apply {
            onVideoCodecChanged = { isHevc ->
                codecSignaled = isHevc
            }
        }

        val pmtPid = 0x0100
        val videoPid = 0x1011

        // 1. Send PAT packet to associate program 1 with PMT PID 0x0100
        val patPacket = ByteArray(188)
        patPacket[0] = 0x47.toByte()
        patPacket[1] = 0x40.toByte() // Unit start + PID 0
        patPacket[2] = 0x00.toByte()
        patPacket[3] = 0x10.toByte() // payload only
        patPacket[4] = 0x00.toByte() // pointer field
        patPacket[5] = 0x00.toByte() // table_id = 0 (PAT)
        patPacket[6] = 0xB0.toByte() // section syntax + section length high
        patPacket[7] = 13.toByte()   // section length = 13
        patPacket[8] = 0x00.toByte() // transport stream id
        patPacket[9] = 0x01.toByte()
        patPacket[10] = 0xC1.toByte() // version 0, current_next 1
        patPacket[11] = 0x00.toByte() // section number
        patPacket[12] = 0x00.toByte() // last section number
        // Program 1 -> PID 0x0100
        patPacket[13] = 0x00.toByte()
        patPacket[14] = 0x01.toByte() // program 1
        patPacket[15] = 0xE1.toByte() // reserved (3) | PID high (0x01)
        patPacket[16] = 0x00.toByte() // PID low (0x00)

        demuxer.processRtpPayload(patPacket, 0, 188)
        assertEquals(pmtPid, demuxer.pmtPid)

        // 2. Send PMT packet specifying stream type 0x24 (HEVC) on videoPid 0x1011
        val pmtPacket = ByteArray(188)
        pmtPacket[0] = 0x47.toByte()
        pmtPacket[1] = (0x40 or ((pmtPid shr 8) and 0x1F)).toByte()
        pmtPacket[2] = (pmtPid and 0xFF).toByte()
        pmtPacket[3] = 0x10.toByte()
        pmtPacket[4] = 0x00.toByte() // pointer field
        pmtPacket[5] = 0x02.toByte() // table_id = 2 (PMT)
        pmtPacket[6] = 0xB0.toByte()
        pmtPacket[7] = 23.toByte()   // section length
        pmtPacket[8] = 0x00.toByte() // program number high
        pmtPacket[9] = 0x01.toByte() // program number low
        pmtPacket[10] = 0xC1.toByte()
        pmtPacket[11] = 0x00.toByte()
        pmtPacket[12] = 0x00.toByte()
        pmtPacket[13] = 0xE1.toByte() // PCR PID high
        pmtPacket[14] = 0x11.toByte() // PCR PID low
        pmtPacket[15] = 0xF0.toByte() // program_info_length high
        pmtPacket[16] = 0x00.toByte() // program_info_length low = 0

        // Elementary Stream 1: Stream Type 0x24 (HEVC) on PID 0x1011
        pmtPacket[17] = 0x24.toByte() // Stream Type = 0x24 (HEVC)
        pmtPacket[18] = (0xE0 or ((videoPid shr 8) and 0x1F)).toByte()
        pmtPacket[19] = (videoPid and 0xFF).toByte()
        pmtPacket[20] = 0xF0.toByte() // ES info length high
        pmtPacket[21] = 0x00.toByte() // ES info length low = 0

        demuxer.processRtpPayload(pmtPacket, 0, 188)

        assertEquals("Video PID must match PMT stream PID", videoPid, demuxer.videoPid)
        assertTrue("TsDemuxer must identify stream as HEVC", demuxer.isVideoHevc)
        assertEquals("onVideoCodecChanged must fire with true for HEVC", true, codecSignaled)
    }

    @Test
    fun testTsDemuxerPmtDynamicSwitchBetweenAvcAndHevc() {
        val codecEvents = mutableListOf<Boolean>()
        val demuxer = TsDemuxer(
            onVideoAccessUnit = { _, _, _ -> },
            onAudioAccessUnit = { _, _, _, _ -> }
        ).apply {
            onVideoCodecChanged = { isHevc ->
                codecEvents.add(isHevc)
            }
        }

        val pmtPid = 0x0100
        val videoPid = 0x1011

        // Send PAT
        val patPacket = ByteArray(188)
        patPacket[0] = 0x47.toByte()
        patPacket[1] = 0x40.toByte()
        patPacket[2] = 0x00.toByte()
        patPacket[3] = 0x10.toByte()
        patPacket[4] = 0x00.toByte()
        patPacket[5] = 0x00.toByte()
        patPacket[6] = 0xB0.toByte()
        patPacket[7] = 13.toByte()
        patPacket[8] = 0x00.toByte(); patPacket[9] = 0x01.toByte()
        patPacket[10] = 0xC1.toByte(); patPacket[11] = 0x00.toByte(); patPacket[12] = 0x00.toByte()
        patPacket[13] = 0x00.toByte(); patPacket[14] = 0x01.toByte()
        patPacket[15] = 0xE1.toByte(); patPacket[16] = 0x00.toByte()
        demuxer.processRtpPayload(patPacket, 0, 188)

        // 1. Send PMT with AVC (0x1B)
        fun createPmt(streamType: Int): ByteArray {
            val pmt = ByteArray(188)
            pmt[0] = 0x47.toByte()
            pmt[1] = (0x40 or ((pmtPid shr 8) and 0x1F)).toByte()
            pmt[2] = (pmtPid and 0xFF).toByte()
            pmt[3] = 0x10.toByte()
            pmt[4] = 0x00.toByte()
            pmt[5] = 0x02.toByte() // PMT
            pmt[6] = 0xB0.toByte()
            pmt[7] = 23.toByte()
            pmt[8] = 0x00.toByte(); pmt[9] = 0x01.toByte()
            pmt[10] = 0xC1.toByte(); pmt[11] = 0x00.toByte(); pmt[12] = 0x00.toByte()
            pmt[13] = 0xE1.toByte(); pmt[14] = 0x11.toByte()
            pmt[15] = 0xF0.toByte(); pmt[16] = 0x00.toByte()
            pmt[17] = streamType.toByte()
            pmt[18] = (0xE0 or ((videoPid shr 8) and 0x1F)).toByte()
            pmt[19] = (videoPid and 0xFF).toByte()
            pmt[20] = 0xF0.toByte(); pmt[21] = 0x00.toByte()
            return pmt
        }

        demuxer.processRtpPayload(createPmt(0x1B), 0, 188)
        assertFalse("Stream should initially be AVC", demuxer.isVideoHevc)
        assertEquals(listOf(false), codecEvents)

        // 2. Switch PMT to HEVC (0x24)
        demuxer.processRtpPayload(createPmt(0x24), 0, 188)
        assertTrue("Stream should switch to HEVC", demuxer.isVideoHevc)
        assertEquals(listOf(false, true), codecEvents)

        // 3. Switch back to AVC (0x1B)
        demuxer.processRtpPayload(createPmt(0x1B), 0, 188)
        assertFalse("Stream should switch back to AVC", demuxer.isVideoHevc)
        assertEquals(listOf(false, true, false), codecEvents)
    }

    @Test
    fun testVideoCodecTypeEnums() {
        assertEquals("video/avc", VideoCodecType.AVC.mimeType)
        assertEquals("video/hevc", VideoCodecType.HEVC.mimeType)
        assertEquals("c2.qti.avc.decoder", VideoCodecType.AVC.defaultDecoderName)
        assertEquals("c2.qti.hevc.decoder", VideoCodecType.HEVC.defaultDecoderName)
    }
}

