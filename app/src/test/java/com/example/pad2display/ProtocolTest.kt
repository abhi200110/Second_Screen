package com.example.pad2display

import com.example.pad2display.media.AoaMultiplexer
import com.example.pad2display.media.ResolutionPreference
import com.example.pad2display.media.RtpReceiver
import com.example.pad2display.media.TsDemuxer
import com.example.pad2display.media.VideoDecoder
import com.example.pad2display.mice.MICE_CMD_SOURCE_READY
import com.example.pad2display.mice.MiceServer
import com.example.pad2display.mice.TLV_FRIENDLY_NAME
import com.example.pad2display.mice.TLV_RTSP_PORT
import com.example.pad2display.rtsp.RtspServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ProtocolTest {

    @Test
    fun testCSeqSanitization() {
        // CRLF injection attack vector
        val maliciousCSeq = "123\r\nInjected-Header: evil\r\n"
        val sanitized = maliciousCSeq.filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(32).ifEmpty { "1" }
        assertEquals("123Injected-Headerevil", sanitized)
        assertTrue("Sanitized CSeq must not contain newlines", !sanitized.contains("\r") && !sanitized.contains("\n"))

        // Standard CSeq
        val normalCSeq = " 42 \r\n"
        val normalSanitized = normalCSeq.trim().filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(32).ifEmpty { "1" }
        assertEquals("42", normalSanitized)
    }

    @Test
    fun testContentLengthClamp() {
        val oversizedContentLength = 2_000_000
        val clamped = oversizedContentLength.coerceIn(0, 65536)
        assertEquals(65536, clamped)

        val negativeContentLength = -10
        val clampedNegative = negativeContentLength.coerceIn(0, 65536)
        assertEquals(0, clampedNegative)

        val validContentLength = 512
        val clampedValid = validContentLength.coerceIn(0, 65536)
        assertEquals(512, clampedValid)
    }

    @Test
    fun test3kEdidChecksumAndLength() {
        val edidHex = ResolutionPreference.PAD2_3K_NATIVE.edidPayload
        assertNotNull("PAD2_3K_NATIVE EDID payload must not be null", edidHex)
        // 128 bytes = 256 hex characters
        assertEquals("EDID payload must be exactly 256 hex characters (128 bytes)", 256, edidHex!!.length)

        // Validate EDID 1.4 header: 00 FF FF FF FF FF FF 00
        assertTrue("EDID must start with 00ffffffffffff00", edidHex.startsWith("00ffffffffffff00"))

        // Validate checksum: sum of all 128 bytes modulo 256 must equal 0
        var sum = 0
        for (i in 0 until edidHex.length step 2) {
            val byteVal = edidHex.substring(i, i + 2).toInt(16)
            sum = (sum + byteVal) and 0xFF
        }
        assertEquals("EDID checksum modulo 256 must equal 0", 0, sum)
    }

    @Test
    fun testMpegTsDemuxerSyncDetection() {
        var videoUnitsExtracted = 0
        val demuxer = TsDemuxer { data, length, ptsUs ->
            videoUnitsExtracted++
        }

        // Build a mock 188-byte MPEG-TS packet with sync byte 0x47, PID 0x1011, payloadUnitStart = true
        val tsPacket = ByteArray(188)
        tsPacket[0] = 0x47.toByte() // Sync byte
        tsPacket[1] = 0x50.toByte() // payloadUnitStart=1, PID high=0x10
        tsPacket[2] = 0x11.toByte() // PID low=0x11 (PID=0x1011 = 4113)
        tsPacket[3] = 0x10.toByte() // payload only (adaptation_field_control = 01)

        // Mock PES start code prefix: 00 00 01 E0 (video stream)
        tsPacket[4] = 0x00.toByte()
        tsPacket[5] = 0x00.toByte()
        tsPacket[6] = 0x01.toByte()
        tsPacket[7] = 0xE0.toByte() // Video stream ID
        tsPacket[8] = 0x00.toByte() // PES packet length
        tsPacket[9] = 0x00.toByte()
        tsPacket[10] = 0x80.toByte() // flags 1
        tsPacket[11] = 0x00.toByte() // flags 2 (no PTS)
        tsPacket[12] = 0x00.toByte() // PES header data length = 0

        // Mock Annex-B NAL: 00 00 00 01 67 (SPS)
        tsPacket[13] = 0x00.toByte()
        tsPacket[14] = 0x00.toByte()
        tsPacket[15] = 0x00.toByte()
        tsPacket[16] = 0x01.toByte()
        tsPacket[17] = 0x67.toByte()

        // Feed mock TS packet (with 12-byte RTP dummy prefix)
        val rtpPayload = ByteArray(12 + 188)
        System.arraycopy(tsPacket, 0, rtpPayload, 12, 188)

        demuxer.processRtpPayload(rtpPayload, 12, 188)

        // Now send a second frame to flush the first accumulated frame
        demuxer.processRtpPayload(rtpPayload, 12, 188)

        assertTrue("Demuxer should extract video access units on payload unit start", videoUnitsExtracted >= 1)
    }

    @Test
    fun testConnectionStateLifecycle() {
        val states = com.example.pad2display.service.ConnectionState.entries
        assertEquals(7, states.size)

        // Validate STREAMING state properties
        val streaming = com.example.pad2display.service.ConnectionState.STREAMING
        assertTrue("STREAMING must have isStreaming == true", streaming.isStreaming)
        assertTrue("STREAMING must have isConnected == true", streaming.isConnected)

        // Validate DISCONNECTED state properties
        val disconnected = com.example.pad2display.service.ConnectionState.DISCONNECTED
        assertTrue("DISCONNECTED must have isStreaming == false", !disconnected.isStreaming)
        assertTrue("DISCONNECTED must have isConnected == false", !disconnected.isConnected)

        // Validate INTERRUPTED and RECONNECTING recovery states
        val interrupted = com.example.pad2display.service.ConnectionState.INTERRUPTED
        assertTrue("INTERRUPTED must have isStreaming == false", !interrupted.isStreaming)
        assertTrue("INTERRUPTED must have isConnected == false", !interrupted.isConnected)

        val reconnecting = com.example.pad2display.service.ConnectionState.RECONNECTING
        assertEquals("Reconnecting", reconnecting.title)
    }

    @Test
    fun testMirrorConnectionModes() {
        val modes = com.example.pad2display.service.MirrorConnectionMode.entries
        assertEquals(3, modes.size)

        val mice = com.example.pad2display.service.MirrorConnectionMode.INFRASTRUCTURE_MICE
        assertTrue("MICE mode title must contain MS-MICE", mice.title.contains("MS-MICE"))
        assertEquals("RECOMMENDED", mice.badge)

        val p2p = com.example.pad2display.service.MirrorConnectionMode.DIRECT_P2P
        assertTrue("P2P mode title must contain Wi-Fi Direct", p2p.title.contains("Wi-Fi Direct"))
        assertEquals("OFFLINE", p2p.badge)

        val usb = com.example.pad2display.service.MirrorConnectionMode.WIRED_USB
        assertTrue("USB mode title must contain USB", usb.title.contains("USB"))
        assertEquals("WIRED", usb.badge)
    }

    @Test
    fun testWfdIdrRequestFormatting() {
        val url = "rtsp://192.168.0.198/wfd1.0/streamid=0"
        val cseq = 42
        val sessionId = "987654321"
        val body = "wfd_idr_request\r\n"
        val bodyBytes = body.toByteArray(Charsets.UTF_8)

        val req = buildString {
            append("SET_PARAMETER $url RTSP/1.0\r\n")
            append("CSeq: $cseq\r\n")
            append("Session: $sessionId\r\n")
            append("Content-Type: text/parameters\r\n")
            append("Content-Length: ${bodyBytes.size}\r\n")
            append("\r\n")
            append(body)
        }

        assertTrue("Request must start with SET_PARAMETER", req.startsWith("SET_PARAMETER $url RTSP/1.0\r\n"))
        assertTrue("Request must contain CSeq", req.contains("CSeq: 42\r\n"))
        assertTrue("Request must contain Session ID", req.contains("Session: 987654321\r\n"))
        assertTrue("Request must contain Content-Type text/parameters", req.contains("Content-Type: text/parameters\r\n"))
        assertTrue("Request must contain Content-Length: 17", req.contains("Content-Length: 17\r\n"))
        assertTrue("Request must contain wfd_idr_request body", req.endsWith("\r\n\r\nwfd_idr_request\r\n"))
    }

    @Test
    fun testM16KeepAliveResponseWithSession() {
        val cseq = "10"
        val sessionId = "1707142695"
        val response = buildString {
            append("RTSP/1.0 200 OK\r\n")
            append("CSeq: $cseq\r\n")
            if (sessionId.isNotEmpty()) {
                append("Session: $sessionId\r\n")
            }
            append("\r\n")
        }

        assertTrue("Response must start with RTSP/1.0 200 OK", response.startsWith("RTSP/1.0 200 OK\r\n"))
        assertTrue("Response must include CSeq", response.contains("CSeq: 10\r\n"))
        assertTrue("Response must include Session header for active sessions", response.contains("Session: 1707142695\r\n"))
    }

    @Test
    fun testNalUnitExtractionAndNormalization() {
        // Construct Annex-B stream with 4-byte start codes:
        // [00 00 00 01 67 (SPS)] [00 00 00 01 68 (PPS)] [00 00 00 01 65 (IDR)]
        val spsPayload = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x67.toByte(), 0x42, 0x00, 0x1F)
        val ppsPayload = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x68.toByte(), 0xCE.toByte(), 0x38, 0x80.toByte())
        val idrPayload = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x65.toByte(), 0x88.toByte(), 0x84.toByte())

        val stream = ByteArray(spsPayload.size + ppsPayload.size + idrPayload.size)
        System.arraycopy(spsPayload, 0, stream, 0, spsPayload.size)
        System.arraycopy(ppsPayload, 0, stream, spsPayload.size, ppsPayload.size)
        System.arraycopy(idrPayload, 0, stream, spsPayload.size + ppsPayload.size, idrPayload.size)

        // Validate that NAL types 7, 8, 5 are detected
        val nalTypes = mutableListOf<Int>()
        var i = 0
        while (i <= stream.size - 4) {
            if (stream[i] == 0.toByte() && stream[i + 1] == 0.toByte()) {
                val startCodeLen = if (stream[i + 2] == 1.toByte()) 3
                else if (stream[i + 2] == 0.toByte() && i <= stream.size - 5 && stream[i + 3] == 1.toByte()) 4
                else 0

                if (startCodeLen > 0) {
                    val nalType = stream[i + startCodeLen].toInt() and 0x1F
                    nalTypes.add(nalType)
                    i += startCodeLen
                    continue
                }
            }
            i++
        }

        assertEquals(3, nalTypes.size)
        assertEquals(7, nalTypes[0]) // SPS
        assertEquals(8, nalTypes[1]) // PPS
        assertEquals(5, nalTypes[2]) // IDR
    }

    @Test
    fun testRtspServerUtf8OctetLengthValidationAndReconnect() {
        val port = ServerSocket(0).use { it.localPort }
        var uibcTriggered = false
        val server = RtspServer(defaultPort = port)
        server.onUibcNegotiated = { _, _ -> uibcTriggered = true }

        try {
            server.start(port)
            // Wait briefly for server socket bind
            val deadline = System.currentTimeMillis() + 3000
            while (!server.serverState.value.isRunning && System.currentTimeMillis() < deadline) {
                Thread.sleep(25)
            }
            assertTrue("RtspServer must be running", server.serverState.value.isRunning)

            // Session 1: test multi-byte UTF-8 Content-Length, mismatched URL rejection, out-of-range UIBC port
            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 3000
                val out: OutputStream = sock.getOutputStream()
                val input = BufferedInputStream(sock.getInputStream())

                val buf = ByteArray(4096)
                val acc = StringBuilder()
                fun readUntilContains(needle: String): String {
                    val readDeadline = System.currentTimeMillis() + 3000
                    while (!acc.contains(needle) && System.currentTimeMillis() < readDeadline) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        acc.append(String(buf, 0, n, StandardCharsets.UTF_8))
                    }
                    return acc.toString()
                }

                // Send M1 OPTIONS -> server replies with M1 200 OK and M2 OPTIONS *
                out.write("OPTIONS * RTSP/1.0\r\nCSeq: 1\r\nRequire: org.wfa.wfd1.0\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                out.flush()
                val afterM1 = readUntilContains("OPTIONS * RTSP/1.0")
                assertTrue("Expected M1 200 OK", afterM1.contains("RTSP/1.0 200 OK"))

                // Send SET_PARAMETER with multi-byte UTF-8 body, invalid UIBC port 99999, and mismatched presentation URL
                val bodyStr = "wfd_presentation_URL: rtsp://10.99.99.99/evil\r\nwfd_uibc_capability: port=99999\r\n# ütf8-éxtra\r\n"
                val bodyOctets = bodyStr.toByteArray(StandardCharsets.UTF_8)
                val req = "SET_PARAMETER rtsp://127.0.0.1/wfd1.0 RTSP/1.0\r\nCSeq: 2\r\nContent-Length: ${bodyOctets.size}\r\n\r\n"
                out.write(req.toByteArray(StandardCharsets.UTF_8))
                out.write(bodyOctets)
                out.flush()

                val afterCSeq2 = readUntilContains("CSeq: 2")
                assertTrue("Expected SET_PARAMETER 200 OK for CSeq: 2", afterCSeq2.contains("CSeq: 2"))
                assertFalse("Out-of-range UIBC port must not trigger UIBC", uibcTriggered)
                assertFalse(
                    "Mismatched host wfd_presentation_URL must be rejected",
                    server.serverState.value.presentationUrl.contains("10.99.99.99")
                )

                // Follow up immediately on same TCP stream to prove UTF-8 octet framing stayed aligned
                out.write("GET_PARAMETER rtsp://127.0.0.1/wfd1.0 RTSP/1.0\r\nCSeq: 3\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                out.flush()
                val afterCSeq3 = readUntilContains("CSeq: 3")
                assertTrue("Expected Keep-Alive 200 OK for CSeq: 3 after UTF-8 body", afterCSeq3.contains("CSeq: 3"))
            }

            // Wait briefly for server finally block to reset session state
            Thread.sleep(100)

            // Session 2 without calling server.stop(): must still accept and respond cleanly
            Socket("127.0.0.1", port).use { sock2 ->
                sock2.soTimeout = 3000
                val out2 = sock2.getOutputStream()
                val input2 = BufferedInputStream(sock2.getInputStream())
                out2.write("OPTIONS * RTSP/1.0\r\nCSeq: 1\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                out2.flush()

                val buf2 = ByteArray(2048)
                val n = input2.read(buf2)
                assertTrue("Second RTSP session must succeed without server.stop()", String(buf2, 0, n).contains("200 OK"))
            }
        } finally {
            server.release()
        }
    }

    @Test
    fun testMiceServerPortValidation() {
        val port = ServerSocket(0).use { it.localPort }
        var invalidTriggered = false
        val validLatch = CountDownLatch(1)
        var receivedPort = -1
        var receivedName = ""

        val miceServer = MiceServer(
            port = port,
            onSourceReady = { _, rtspPort, friendlyName ->
                if (rtspPort == 0) {
                    invalidTriggered = true
                } else {
                    receivedPort = rtspPort
                    receivedName = friendlyName
                    validLatch.countDown()
                }
            }
        )

        fun buildSourceReadyFrame(name: String, rtspPort: Int): ByteArray {
            val nameBytes = name.toByteArray(StandardCharsets.UTF_16LE)
            val payloadSize = (3 + nameBytes.size) + (3 + 2)
            val totalSize = 4 + payloadSize
            val bb = ByteBuffer.allocate(totalSize).order(ByteOrder.BIG_ENDIAN)
            bb.putShort(totalSize.toShort())
            bb.put(1.toByte())
            bb.put(MICE_CMD_SOURCE_READY.toByte())
            bb.put(TLV_FRIENDLY_NAME.toByte())
            bb.putShort(nameBytes.size.toShort())
            bb.put(nameBytes)
            bb.put(TLV_RTSP_PORT.toByte())
            bb.putShort(2.toShort())
            bb.putShort(rtspPort.toShort())
            return bb.array()
        }

        try {
            miceServer.start()
            val deadline = System.currentTimeMillis() + 3000
            while (!miceServer.serverState.value.isRunning && System.currentTimeMillis() < deadline) {
                Thread.sleep(25)
            }
            assertTrue("MiceServer must be running", miceServer.serverState.value.isRunning)

            Socket("127.0.0.1", port).use { sock ->
                val out = sock.getOutputStream()
                // Invalid port 0 must be rejected
                out.write(buildSourceReadyFrame("BadPC", 0))
                out.flush()
                Thread.sleep(100)
                assertFalse("Invalid port 0 must not invoke onSourceReady", invalidTriggered)
            }

            Socket("127.0.0.1", port).use { sock ->
                val out = sock.getOutputStream()
                out.write(buildSourceReadyFrame("GoodPC", 7236))
                out.flush()
                assertTrue("Valid SOURCE_READY must invoke callback", validLatch.await(3, TimeUnit.SECONDS))
                assertEquals(7236, receivedPort)
                assertEquals("GoodPC", receivedName)
            }
        } finally {
            miceServer.release()
        }
    }

    @Test
    fun testRtspNon200ResponseDoesNotReply200OkAndStopsOn454() {
        val port = ServerSocket(0).use { it.localPort }
        val server = RtspServer(defaultPort = port)
        try {
            server.start(port)
            val deadline = System.currentTimeMillis() + 3000
            while (!server.serverState.value.isRunning && System.currentTimeMillis() < deadline) {
                Thread.sleep(25)
            }
            assertTrue("RtspServer must be running", server.serverState.value.isRunning)

            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 1000
                val out = sock.getOutputStream()
                val input = BufferedInputStream(sock.getInputStream())
                // Simulate Windows replying with 454 Session Not Found error status
                out.write("RTSP/1.0 454 Session Not Found\r\nCSeq: 99\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                out.flush()

                val buf = ByteArray(1024)
                val n = input.read(buf)
                assertEquals("RtspServer must close fatal 454 session without replying 200 OK", -1, n)
            }
        } finally {
            server.release()
        }
    }

    @Test
    fun testRtspMicrosoftVideoCodecParsingAvoids01FalsePositive() {
        val port = ServerSocket(0).use { it.localPort }
        val server = RtspServer(defaultPort = port)
        val selections = mutableListOf<Boolean>()
        val firstLatch = CountDownLatch(1)
        val secondLatch = CountDownLatch(2)
        server.onVideoCodecSelected = { isHevc ->
            selections.add(isHevc)
            firstLatch.countDown()
            secondLatch.countDown()
        }

        try {
            server.start(port)
            val deadline = System.currentTimeMillis() + 3000
            while (!server.serverState.value.isRunning && System.currentTimeMillis() < deadline) {
                Thread.sleep(25)
            }
            assertTrue("RtspServer must be running", server.serverState.value.isRunning)

            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 2000
                val out = sock.getOutputStream()
                // Body has "01" in wfd_video_formats and URL, while microsoft_video_codecs selects 00 (AVC)
                val avcBody = "wfd_presentation_URL: rtsp://127.0.0.1/wfd1.0\r\n" +
                    "wfd_video_formats: 40 00 02 02 00000180 00000000 00000000 00 0000 0000 00 none none\r\n" +
                    "microsoft_video_codecs: 00 00000001\r\n"
                val avcBytes = avcBody.toByteArray(StandardCharsets.UTF_8)
                out.write(("SET_PARAMETER rtsp://127.0.0.1/wfd1.0 RTSP/1.0\r\nCSeq: 1\r\nContent-Length: ${avcBytes.size}\r\n\r\n").toByteArray(StandardCharsets.UTF_8))
                out.write(avcBytes)
                out.flush()
                assertTrue("First codec selection callback expected", firstLatch.await(2, TimeUnit.SECONDS))

                val hevcBody = "microsoft_video_codecs: 01 00000003\r\n"
                val hevcBytes = hevcBody.toByteArray(StandardCharsets.UTF_8)
                out.write(("SET_PARAMETER rtsp://127.0.0.1/wfd1.0 RTSP/1.0\r\nCSeq: 2\r\nContent-Length: ${hevcBytes.size}\r\n\r\n").toByteArray(StandardCharsets.UTF_8))
                out.write(hevcBytes)
                out.flush()
                assertTrue("Second codec selection callback expected", secondLatch.await(2, TimeUnit.SECONDS))
            }

            assertEquals(listOf(false, true), selections)
        } finally {
            server.release()
        }
    }

    @Test
    fun testRtspTruncatedBodyAbortsBeforeApplyingState() {
        val port = ServerSocket(0).use { it.localPort }
        val server = RtspServer(defaultPort = port)
        var uibcTriggered = false
        server.onUibcNegotiated = { _, _ -> uibcTriggered = true }

        try {
            server.start(port)
            val deadline = System.currentTimeMillis() + 3000
            while (!server.serverState.value.isRunning && System.currentTimeMillis() < deadline) {
                Thread.sleep(25)
            }
            Socket("127.0.0.1", port).use { sock ->
                val out = sock.getOutputStream()
                val partial = "wfd_uibc_capability: port=50000\r\n"
                out.write(("SET_PARAMETER rtsp://127.0.0.1/wfd1.0 RTSP/1.0\r\nCSeq: 1\r\nContent-Length: 200\r\n\r\n" + partial).toByteArray(StandardCharsets.UTF_8))
                out.flush()
            }
            Thread.sleep(150)
            assertFalse("Truncated body must be discarded before applying UIBC", uibcTriggered)
        } finally {
            server.release()
        }
    }

    @Test
    fun testRtpReceiverFiltersUnauthorizedSenderIp() {
        val port = DatagramSocket(0).use { it.localPort }
        val receiver = RtpReceiver(port = port)
        val received = mutableListOf<Int>()
        receiver.expectedSenderIp = "10.250.250.250" // Non-matching IP vs 127.0.0.1
        receiver.onDataPacket = { _, _, len -> received.add(len) }

        try {
            receiver.start()
            val deadline = System.currentTimeMillis() + 3000
            while (!receiver.stats.value.isRunning && System.currentTimeMillis() < deadline) {
                Thread.sleep(25)
            }
            assertTrue("RtpReceiver must be running", receiver.stats.value.isRunning)

            DatagramSocket().use { udp ->
                val payload = ByteArray(200)
                payload[0] = 0x80.toByte() // RFC 3550 V=2
                payload[1] = 33.toByte()   // PT=33 (MPEG-TS)
                payload[3] = 1             // Seq=1
                udp.send(DatagramPacket(payload, payload.size, InetAddress.getByName("127.0.0.1"), port))
                Thread.sleep(100)
                assertEquals("Packet from mismatched sender IP must be dropped", 0, received.size)

                receiver.expectedSenderIp = "127.0.0.1"
                udp.send(DatagramPacket(payload, payload.size, InetAddress.getByName("127.0.0.1"), port))
                val rxDeadline = System.currentTimeMillis() + 2000
                while (received.isEmpty() && System.currentTimeMillis() < rxDeadline) {
                    Thread.sleep(25)
                }
                assertEquals("Packet from authorized sender IP must be delivered", 1, received.size)
                assertEquals(188, received[0])
            }
        } finally {
            receiver.release()
        }
    }

    @Test
    fun testVideoDecoderDirectNalAndSessionReset() {
        val decoder = VideoDecoder()
        try {
            val sps = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x67.toByte(), 0x42, 0x00, 0x1F)
            val pps = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x68.toByte(), 0xCE.toByte(), 0x38)
            val idr = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x65.toByte(), 0x88.toByte(), 0x84.toByte())
            val au = sps + pps + idr
            decoder.decodeAccessUnit(au, au.size, 1000L)
            assertNotNull("SPS should be cached after decoding AU", decoder.cachedSps)
            assertNotNull("PPS should be cached after decoding AU", decoder.cachedPps)

            decoder.resetSession()
            assertNull("SPS must be cleared on resetSession()", decoder.cachedSps)
            assertNull("PPS must be cleared on resetSession()", decoder.cachedPps)
        } finally {
            decoder.release()
        }
    }

    @Test
    fun testRtspClientEndpointNormalizationAndDuplicateConnectGuard() {
        assertTrue(
            "Leading slash in socket address must match clean host:port",
            RtspServer.isSameEndpoint("/192.168.137.1:7236", "192.168.137.1", 7236)
        )
        assertTrue(
            "Clean host:port must match",
            RtspServer.isSameEndpoint("192.168.137.1:7236", "192.168.137.1", 7236)
        )
        assertFalse(
            "Different IP must not match",
            RtspServer.isSameEndpoint("/192.168.137.2:7236", "192.168.137.1", 7236)
        )

        val mockSource = ServerSocket(0)
        val client = RtspServer(defaultPort = 0)
        try {
            val acceptedSockets = java.util.Collections.synchronizedList(mutableListOf<java.net.Socket>())
            val acceptThread = Thread {
                try {
                    while (!mockSource.isClosed) {
                        val s = mockSource.accept()
                        acceptedSockets.add(s)
                    }
                } catch (_: Exception) {}
            }
            acceptThread.start()

            client.connectAsClient("127.0.0.1", mockSource.localPort, maxRetries = 5, retryDelayMs = 100)
            val deadline = System.currentTimeMillis() + 3000
            while (!client.serverState.value.isConnected && System.currentTimeMillis() < deadline) {
                Thread.sleep(25)
            }
            assertTrue("RTSP client must connect to loopback source", client.serverState.value.isConnected)
            assertEquals(1, acceptedSockets.size)
            assertFalse(
                "Stored remoteAddress must not start with leading '/'",
                client.serverState.value.remoteAddress.startsWith("/")
            )

            // Duplicate connectAsClient for same endpoint must be ignored without reopening socket
            client.connectAsClient("127.0.0.1", mockSource.localPort, maxRetries = 5, retryDelayMs = 100)
            Thread.sleep(250)
            assertEquals("Duplicate connectAsClient must not drop or reopen active socket", 1, acceptedSockets.size)
            assertTrue("RTSP client must remain connected after duplicate call", client.serverState.value.isConnected)

            acceptedSockets.forEach { try { it.close() } catch (_: Exception) {} }
        } finally {
            client.release()
            try { mockSource.close() } catch (_: Exception) {}
        }
    }

    @Test
    fun testTcpMediaReceiverLoopbackFramingAndValidation() {
        val port = ServerSocket(0).use { it.localPort }
        val receiver = com.example.pad2display.media.TcpMediaReceiver(port = port, bindHost = "127.0.0.1")
        val deliveredLengths = java.util.Collections.synchronizedList(mutableListOf<Int>())
        receiver.onDataPacket = { data, offset, len ->
            if (len >= 1 && data[offset] == 0x47.toByte()) {
                deliveredLengths.add(len)
            }
        }

        try {
            receiver.start()
            val deadline = System.currentTimeMillis() + 3000
            while (!receiver.stats.value.isRunning && System.currentTimeMillis() < deadline) {
                Thread.sleep(25)
            }
            assertTrue("TcpMediaReceiver must start on loopback", receiver.stats.value.isRunning)

            java.net.Socket("127.0.0.1", port).use { sock ->
                sock.tcpNoDelay = true
                val out = sock.getOutputStream()
                val tsChunk = ByteArray(188 * 2).apply {
                    this[0] = 0x47.toByte()
                    this[188] = 0x47.toByte()
                }
                val len = tsChunk.size
                out.write(byteArrayOf(
                    ((len ushr 24) and 0xFF).toByte(),
                    ((len ushr 16) and 0xFF).toByte(),
                    ((len ushr 8) and 0xFF).toByte(),
                    (len and 0xFF).toByte()
                ))
                out.write(tsChunk)
                out.flush()

                val rxDeadline = System.currentTimeMillis() + 2000
                while (deliveredLengths.isEmpty() && System.currentTimeMillis() < rxDeadline) {
                    Thread.sleep(20)
                }
                assertEquals(1, deliveredLengths.size)
                assertEquals(376, deliveredLengths[0])
            }
        } finally {
            receiver.release()
        }
    }

    @Test
    fun testTcpMediaReceiverPeerAdmissionAndFastReconnect() {
        val loopback = java.net.InetAddress.getByName("127.0.0.1")
        val lanPeer = java.net.InetAddress.getByName("192.168.1.50")
        val usbPeer = java.net.InetAddress.getByName("192.168.42.100")

        assertTrue(com.example.pad2display.media.TcpMediaReceiver.isAllowedPeerAddress(loopback, null))
        assertFalse(com.example.pad2display.media.TcpMediaReceiver.isAllowedPeerAddress(lanPeer, null))
        assertFalse(com.example.pad2display.media.TcpMediaReceiver.isAllowedPeerAddress(lanPeer, "192.168.42.100"))
        assertTrue(com.example.pad2display.media.TcpMediaReceiver.isAllowedPeerAddress(usbPeer, "192.168.42.100"))
        assertEquals(
            "fe80::1",
            com.example.pad2display.media.TcpMediaReceiver.normalizeHostAddress("fe80::1%rndis0")
        )

        val port = ServerSocket(0).use { it.localPort }
        val receiver = com.example.pad2display.media.TcpMediaReceiver(port = port, bindHost = "127.0.0.1")
        val delivered = java.util.Collections.synchronizedList(mutableListOf<Int>())
        receiver.onDataPacket = { _, _, len -> delivered.add(len) }

        try {
            receiver.start()
            val deadline = System.currentTimeMillis() + 3000
            while (!receiver.stats.value.isRunning && System.currentTimeMillis() < deadline) {
                Thread.sleep(25)
            }
            assertTrue(receiver.stats.value.isRunning)

            // Silent half-open client 1 holds read loop until resetClient() unblocks accept()
            java.net.Socket("127.0.0.1", port).use { silentClient ->
                assertTrue(silentClient.isConnected)
                Thread.sleep(100)
                receiver.resetClient()
                Thread.sleep(100)

                java.net.Socket("127.0.0.1", port).use { activeClient ->
                    val out = activeClient.getOutputStream()
                    val chunk = ByteArray(188).apply { this[0] = 0x47.toByte() }
                    out.write(byteArrayOf(0, 0, 0, 188.toByte()))
                    out.write(chunk)
                    out.flush()

                    val rxDeadline = System.currentTimeMillis() + 2000
                    while (delivered.isEmpty() && System.currentTimeMillis() < rxDeadline) {
                        Thread.sleep(20)
                    }
                    assertEquals(1, delivered.size)
                    assertEquals(188, delivered[0])
                }
            }
        } finally {
            receiver.release()
        }
    }

    @Test
    fun testNetworkMonitorUsbTetherHelpers() {
        assertTrue(com.example.pad2display.service.NetworkMonitor.isUsbTetherInterfaceName("rndis0"))
        assertTrue(com.example.pad2display.service.NetworkMonitor.isUsbTetherInterfaceName("ncm0"))
        assertTrue(com.example.pad2display.service.NetworkMonitor.isUsbTetherInterfaceName("usb0"))
        assertTrue(com.example.pad2display.service.NetworkMonitor.isUsbTetherInterfaceName("usbp2p0"))

        assertFalse(com.example.pad2display.service.NetworkMonitor.isUsbTetherInterfaceName("rmnet_usb0"))
        assertFalse(com.example.pad2display.service.NetworkMonitor.isUsbTetherInterfaceName("tun0"))
        assertFalse(com.example.pad2display.service.NetworkMonitor.isUsbTetherInterfaceName("tap0"))
        assertFalse(com.example.pad2display.service.NetworkMonitor.isUsbTetherInterfaceName("veth0"))
        assertFalse(com.example.pad2display.service.NetworkMonitor.isUsbTetherInterfaceName("wlan0"))
        assertFalse(com.example.pad2display.service.NetworkMonitor.isUsbTetherInterfaceName("p2p0"))
        assertFalse(com.example.pad2display.service.NetworkMonitor.isUsbTetherInterfaceName("dummy0"))

        assertNull(com.example.pad2display.service.NetworkMonitor.findLocalAddressForDestination("127.0.0.1"))
        assertNull(com.example.pad2display.service.NetworkMonitor.findLocalAddressForDestination("::1"))

        val a = java.net.InetAddress.getByName("192.168.42.129") as java.net.Inet4Address
        val b = java.net.InetAddress.getByName("192.168.42.10") as java.net.Inet4Address
        val c = java.net.InetAddress.getByName("192.168.42.200") as java.net.Inet4Address
        assertTrue(com.example.pad2display.service.NetworkMonitor.isInSameIpv4Subnet(a, b, 24))
        assertFalse(com.example.pad2display.service.NetworkMonitor.isInSameIpv4Subnet(b, c, 25))
        assertTrue(com.example.pad2display.service.NetworkMonitor.isLocalUsbTetherAddress(java.net.InetAddress.getByName("127.0.0.1")))
        assertFalse(com.example.pad2display.service.NetworkMonitor.isLocalUsbTetherAddress(java.net.InetAddress.getByName("198.51.100.42")))
    }

    @Test
    fun testRtspWiredUsbPeerGuardAndPresentationUrlScope() {
        val server = RtspServer(context = null)
        try {
            assertTrue(server.isAllowedWiredUsbPeer(java.net.InetAddress.getByName("127.0.0.1")))
            assertFalse(server.isAllowedWiredUsbPeer(java.net.InetAddress.getByName("198.51.100.42")))
            assertFalse(server.isAllowedWiredUsbPeer(java.net.InetAddress.getByName("192.168.42.100"), java.net.InetAddress.getByName("198.51.100.1")))
            assertFalse(server.isAllowedWiredUsbPeer(null))

            assertFalse(com.example.pad2display.media.TcpMediaReceiver.isAllowedPeerAddress(
                addr = java.net.InetAddress.getByName("192.168.42.100"),
                expectedSenderIp = "192.168.42.100",
                localAddr = java.net.InetAddress.getByName("198.51.100.1")
            ))

            assertTrue(server.isAllowedPresentationUrl("rtsp://127.0.0.1/wfd1.0/streamid=0", "127.0.0.1"))
            assertTrue(server.isAllowedPresentationUrl("rtsp://192.168.42.100/wfd1.0/streamid=0", "192.168.42.100"))
            assertFalse(server.isAllowedPresentationUrl("rtsp://127.0.0.1/wfd1.0/streamid=0", "192.168.42.100"))
            assertFalse(server.isAllowedPresentationUrl("rtsp://localhost/wfd1.0/streamid=0", "192.168.1.50"))
            assertFalse(server.isAllowedPresentationUrl("rtsp://evil.local/wfd1.0/streamid=0", "192.168.42.100"))
        } finally {
            server.release()
        }
    }

    @Test
    fun testRtspCleanTeardownAndUsbSetupTransportAndLargeTcpFrame() {
        var cleanTeardownCount = 0
        var unexpectedStopCount = 0
        var negotiatedTransportLine = ""
        val server = RtspServer(
            defaultPort = 0,
            onStreamStopped = { unexpectedStopCount++ }
        ).apply {
            isWiredUsbMode = true
            onCleanTeardown = { cleanTeardownCount++ }
        }

        val ss = ServerSocket(0)
        try {
            server.start(ss.localPort.also { ss.close() })
            val deadline = System.currentTimeMillis() + 3000
            while (!server.serverState.value.isRunning && System.currentTimeMillis() < deadline) {
                Thread.sleep(20)
            }
            assertTrue(server.serverState.value.isRunning)

            java.net.Socket("127.0.0.1", server.serverState.value.boundPort).use { client ->
                client.soTimeout = 3000
                val out = client.getOutputStream()
                val reader = client.getInputStream().bufferedReader()

                // Send M5 Trigger SETUP so Sink dispatches M6 SETUP with USB TCP transport
                val body = "wfd_trigger_method: SETUP\r\n"
                val m5 = "SET_PARAMETER rtsp://127.0.0.1/wfd1.0 RTSP/1.0\r\nCSeq: 1\r\nContent-Length: ${body.length}\r\n\r\n$body"
                out.write(m5.toByteArray())
                out.flush()

                val deadlineRead = System.currentTimeMillis() + 3000
                while (System.currentTimeMillis() < deadlineRead) {
                    val line = reader.readLine() ?: break
                    if (line.startsWith("Transport:", ignoreCase = true)) {
                        negotiatedTransportLine = line
                        break
                    }
                }
                assertTrue(
                    "Wired USB M6 SETUP must request RTP/AVP/TCP client_port=19001, got: $negotiatedTransportLine",
                    negotiatedTransportLine.contains("RTP/AVP/TCP;unicast;client_port=19001")
                )

                // Send clean TEARDOWN
                out.write("TEARDOWN rtsp://127.0.0.1/wfd1.0 RTSP/1.0\r\nCSeq: 2\r\nSession: 12345\r\n\r\n".toByteArray())
                out.flush()

                val tdDeadline = System.currentTimeMillis() + 2000
                while (cleanTeardownCount == 0 && System.currentTimeMillis() < tdDeadline) {
                    Thread.sleep(25)
                }
                assertEquals("Clean TEARDOWN must fire onCleanTeardown once", 1, cleanTeardownCount)
                assertEquals("Clean TEARDOWN must not trigger unexpected onStreamStopped recovery", 0, unexpectedStopCount)
            }
        } finally {
            server.release()
        }

        // Verify >256 KB USB TCP frame (e.g. 300 KB dense keyframe) succeeds up to 1 MB cap
        val tcpPort = ServerSocket(0).use { it.localPort }
        val rx = com.example.pad2display.media.TcpMediaReceiver(port = tcpPort, bindHost = "127.0.0.1")
        val delivered = java.util.Collections.synchronizedList(mutableListOf<Int>())
        rx.onDataPacket = { _, _, len -> delivered.add(len) }
        try {
            rx.start()
            val deadline = System.currentTimeMillis() + 2000
            while (!rx.stats.value.isRunning && System.currentTimeMillis() < deadline) Thread.sleep(20)
            java.net.Socket("127.0.0.1", tcpPort).use { s ->
                val largeChunk = ByteArray(188 * 1600) { i -> if (i % 188 == 0) 0x47 else 0 } // 300,800 B (>256 KB)
                val len = largeChunk.size
                val out = s.getOutputStream()
                out.write(byteArrayOf(
                    ((len ushr 24) and 0xFF).toByte(),
                    ((len ushr 16) and 0xFF).toByte(),
                    ((len ushr 8) and 0xFF).toByte(),
                    (len and 0xFF).toByte()
                ))
                out.write(largeChunk)
                out.flush()
                val rxDeadline = System.currentTimeMillis() + 2000
                while (delivered.isEmpty() && System.currentTimeMillis() < rxDeadline) Thread.sleep(20)
                assertEquals(listOf(len), delivered)
            }
        } finally {
            rx.release()
        }
    }

    @Test
    fun testAoaMultiplexerRoundTripZlpAndValidation() {
        val baos = java.io.ByteArrayOutputStream()
        val rtspPayload = "OPTIONS * RTSP/1.0\r\nCSeq: 1\r\n\r\n".toByteArray(StandardCharsets.UTF_8)
        val mediaPayload = ByteArray(188 * 400) { i -> if (i % 188 == 0) 0x47 else (i and 0x7F).toByte() }
        val uibcPayload = byteArrayOf(0x00, 0x01, 0x00, 0x0B, 0x00, 0x03, 0x00, 0x00, 0x08, 0x01, 0x02)
        val ctrlPayload = "TEARDOWN".toByteArray(StandardCharsets.UTF_8)

        AoaMultiplexer.writeFrame(baos, AoaMultiplexer.CHANNEL_RTSP, rtspPayload)
        AoaMultiplexer.writeFrame(baos, AoaMultiplexer.CHANNEL_MEDIA, mediaPayload)
        AoaMultiplexer.writeFrame(baos, AoaMultiplexer.CHANNEL_UIBC, uibcPayload)
        AoaMultiplexer.writeFrame(baos, AoaMultiplexer.CHANNEL_CONTROL, ctrlPayload)

        val rawBytes = baos.toByteArray()
        // Custom InputStream simulating chunked USB bulk transfers and USB ZLPs (read returning 0)
        val zlpStream = object : java.io.InputStream() {
            private var pos = 0
            private var injectZero = true
            override fun read(): Int = if (pos < rawBytes.size) rawBytes[pos++].toInt() and 0xFF else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (pos >= rawBytes.size) return -1
                if (injectZero && pos > 12) {
                    injectZero = false
                    return 0
                }
                val chunk = minOf(len, 17, rawBytes.size - pos)
                System.arraycopy(rawBytes, pos, b, off, chunk)
                pos += chunk
                return chunk
            }
        }

        val f1 = AoaMultiplexer.readFrame(zlpStream)
        val f2 = AoaMultiplexer.readFrame(zlpStream)
        val f3 = AoaMultiplexer.readFrame(zlpStream)
        val f4 = AoaMultiplexer.readFrame(zlpStream)
        val fEof = AoaMultiplexer.readFrame(zlpStream)

        assertNotNull(f1)
        assertNotNull(f2)
        assertNotNull(f3)
        assertNotNull(f4)
        assertNull("Clean EOF after frames must return null", fEof)

        assertEquals(AoaMultiplexer.CHANNEL_RTSP, f1!!.channel)
        assertTrue(rtspPayload.contentEquals(f1.payload))
        assertEquals(AoaMultiplexer.CHANNEL_MEDIA, f2!!.channel)
        assertTrue(mediaPayload.contentEquals(f2.payload))
        assertEquals(AoaMultiplexer.CHANNEL_UIBC, f3!!.channel)
        assertTrue(uibcPayload.contentEquals(f3.payload))
        assertEquals(AoaMultiplexer.CHANNEL_CONTROL, f4!!.channel)
        assertTrue(ctrlPayload.contentEquals(f4.payload))

        // Invalid magic rejection
        val badMagic = byteArrayOf(0x00, 0x00, 0x00, 0x00, AoaMultiplexer.CHANNEL_RTSP, 0, 0, 0, 0, 1, 0x41)
        var threwMagic = false
        try {
            AoaMultiplexer.readFrame(java.io.ByteArrayInputStream(badMagic))
        } catch (_: java.io.IOException) {
            threwMagic = true
        }
        assertTrue("Invalid SSU2 magic must be rejected", threwMagic)

        // Per-channel max length cap enforcement (>64KB on CH_RTSP, >4KB on CH_CONTROL)
        val oversizedRtspHeader = byteArrayOf(
            AoaMultiplexer.MAGIC_0, AoaMultiplexer.MAGIC_1, AoaMultiplexer.MAGIC_2, AoaMultiplexer.MAGIC_3,
            AoaMultiplexer.CHANNEL_RTSP, 0x00, 0x00, 0x01, 0x00, 0x01 // 65537 bytes > 64KB cap
        )
        var threwCap = false
        try {
            AoaMultiplexer.readFrame(java.io.ByteArrayInputStream(oversizedRtspHeader))
        } catch (_: java.io.IOException) {
            threwCap = true
        }
        assertTrue("Oversized CH_RTSP frame must be rejected", threwCap)

        // Truncated payload rejection
        val validFrame = AoaMultiplexer.encodeFrame(AoaMultiplexer.CHANNEL_CONTROL, "HELLO".toByteArray())
        val truncated = validFrame.copyOf(validFrame.size - 2)
        var threwTruncated = false
        try {
            AoaMultiplexer.readFrame(java.io.ByteArrayInputStream(truncated))
        } catch (_: java.io.IOException) {
            threwTruncated = true
        }
        assertTrue("Truncated SSU2 payload must throw", threwTruncated)
    }

    @Test
    fun testVideoDecoderDoesNotMisidentifyAvcPFrameAsHevc() {
        val decoder = VideoDecoder()
        try {
            val sps = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x67.toByte(), 0x42, 0x00, 0x1F)
            val pps = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x68.toByte(), 0xCE.toByte(), 0x38)
            val idr = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x65.toByte(), 0x88.toByte())
            val pFrame0x41 = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x41.toByte(), 0x9A.toByte(), 0x22)

            decoder.decodeAccessUnit(sps + pps + idr, sps.size + pps.size + idr.size, 1000L)
            decoder.decodeAccessUnit(pFrame0x41, pFrame0x41.size, 17666L)

            assertEquals(com.example.pad2display.media.VideoCodecType.AVC, decoder.activeCodecType.value)
            assertNotNull("SPS must not be wiped by 0x41 P-frame", decoder.cachedSps)
            assertNotNull("PPS must not be wiped by 0x41 P-frame", decoder.cachedPps)
        } finally {
            decoder.release()
        }
    }

    @Test
    fun testRtpReceiverValidatesRfc3550HeadersAndRestartStability() {
        val port = DatagramSocket(0).use { it.localPort }
        val receiver = RtpReceiver(port = port)
        val delivered = java.util.Collections.synchronizedList(mutableListOf<Int>())
        receiver.expectedSenderIp = "127.0.0.1"
        receiver.onDataPacket = { _, _, len -> delivered.add(len) }

        try {
            // Rapid restart cycle must not clobber the active socket via stale finally cleanup
            receiver.start()
            receiver.stop()
            receiver.start()
            val deadline = System.currentTimeMillis() + 3000
            while (!receiver.stats.value.isRunning && System.currentTimeMillis() < deadline) Thread.sleep(20)
            assertTrue(receiver.stats.value.isRunning)

            DatagramSocket().use { udp ->
                // 1. Invalid version (V=0) must be ignored
                val badVer = ByteArray(200)
                badVer[1] = 33.toByte()
                udp.send(DatagramPacket(badVer, badVer.size, InetAddress.getByName("127.0.0.1"), port))

                // 2. Non-MP2T PT=96 must be ignored
                val badPt = ByteArray(200)
                badPt[0] = 0x80.toByte(); badPt[1] = 96.toByte(); badPt[3] = 2
                udp.send(DatagramPacket(badPt, badPt.size, InetAddress.getByName("127.0.0.1"), port))

                // 3. Valid RTP with CC=1 (16B header), P=1 (4B trailing pad), PT=33, Seq=10 -> 188B TS payload
                val padded = ByteArray(16 + 188 + 4)
                padded[0] = (0x80 or 0x20 or 0x01).toByte() // V=2, P=1, CC=1
                padded[1] = 33.toByte()
                padded[3] = 10
                padded[padded.size - 1] = 4 // pad len
                udp.send(DatagramPacket(padded, padded.size, InetAddress.getByName("127.0.0.1"), port))

                // 4. Duplicate seq=10 must be dropped
                udp.send(DatagramPacket(padded, padded.size, InetAddress.getByName("127.0.0.1"), port))

                // 5. Next seq=11 (12B header + 188B TS) must be delivered
                val nextPkt = ByteArray(12 + 188)
                nextPkt[0] = 0x80.toByte(); nextPkt[1] = 33.toByte(); nextPkt[3] = 11
                udp.send(DatagramPacket(nextPkt, nextPkt.size, InetAddress.getByName("127.0.0.1"), port))

                val rxDeadline = System.currentTimeMillis() + 2500
                while (delivered.size < 2 && System.currentTimeMillis() < rxDeadline) Thread.sleep(20)
                Thread.sleep(80)
                assertEquals(listOf(188, 188), delivered)
            }
        } finally {
            receiver.release()
        }
    }

    @Test
    fun testRtspServer501UnknownMethodAndSetupDisconnectSurvival() {
        val port = ServerSocket(0).use { it.localPort }
        val server = RtspServer(defaultPort = port)
        try {
            server.start(port)
            val deadline = System.currentTimeMillis() + 3000
            while (!server.serverState.value.isRunning && System.currentTimeMillis() < deadline) Thread.sleep(20)

            // 1. Unknown method -> 501 Not Implemented
            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 2000
                val out = sock.getOutputStream()
                val reader = sock.getInputStream().bufferedReader(StandardCharsets.UTF_8)
                out.write("DESCRIBE rtsp://127.0.0.1/wfd1.0 RTSP/1.0\r\nCSeq: 7\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                out.flush()
                val status = reader.readLine()
                assertTrue("Unknown RTSP method must reply 501, got '$status'", status?.contains("501") == true)
            }

            // 2. Disconnect immediately after M5 trigger SETUP must not crash server; subsequent session must connect
            Socket("127.0.0.1", port).use { sock ->
                val body = "wfd_trigger_method: SETUP\r\n"
                val out = sock.getOutputStream()
                out.write(("SET_PARAMETER rtsp://127.0.0.1/wfd1.0 RTSP/1.0\r\nCSeq: 8\r\nContent-Length: ${body.length}\r\n\r\n$body").toByteArray(StandardCharsets.UTF_8))
                out.flush()
            }
            Thread.sleep(150)

            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 2000
                val out = sock.getOutputStream()
                val reader = sock.getInputStream().bufferedReader(StandardCharsets.UTF_8)
                out.write("OPTIONS * RTSP/1.0\r\nCSeq: 9\r\nRequire: org.wfa.wfd1.0\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                out.flush()
                val status = reader.readLine()
                assertTrue("Server must still accept new connections cleanly, got '$status'", status?.contains("200 OK") == true)
            }
        } finally {
            server.release()
        }
    }

    @Test
    fun testReleaseLogSanitizationRedactsSensitiveTokens() {
        val raw = "Connected Source='DESKTOP-MYPC' at 192.168.1.45:7236 / fe80::1a2b:3c4d%wlan0 ID=550e8400-e29b-41d4-a716-446655440000 Session ID: '1707142695'\nLine2"
        val sanitized = com.example.pad2display.service.SecondScreenService.sanitizeLogMessage(raw, isDebug = false)
        assertFalse(sanitized.contains("192.168.1.45"))
        assertFalse(sanitized.contains("fe80::1a2b:3c4d"))
        assertFalse(sanitized.contains("550e8400"))
        assertFalse(sanitized.contains("1707142695"))
        assertFalse(sanitized.contains("Line2"))
    }

    @Test
    fun testResolutionPresetsIncludeLevel42For60Fps() {
        val sixtyFpsPresets = listOf(
            ResolutionPreference.FHD_1080P,
            ResolutionPreference.WUXGA_1200P,
            ResolutionPreference.AUTO_MULTI
        )
        for (preset in sixtyFpsPresets) {
            val tokens = preset.wfdVideoFormats.substringAfter(":").trim().split(" ")
            val levelMask = tokens[3].toInt(16)
            assertTrue("${preset.name} must advertise H.264 Level 4.2 bit (0x10)", (levelMask and 0x10) != 0)
        }
    }

    @Test
    fun testVideoDecoderQueueOverflowAwaitsAndResyncsOnIdr() {
        val decoder = VideoDecoder()
        var keyframeRequests = 0
        decoder.onRequestKeyframe = { keyframeRequests++ }
        try {
            val pFrame = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x41, 0x9A.toByte(), 0x22)
            // Fill queue to cap (24 frames)
            for (i in 0 until 24) {
                decoder.decodeAccessUnit(pFrame, pFrame.size, i * 16_666L)
            }
            assertFalse(decoder.isAwaitingKeyframeForTest)
            assertEquals(24, decoder.queuedFrameCountForTest)

            // 25th P-frame triggers overflow drop, clears stale backlog, requests IDR, and awaits keyframe
            decoder.decodeAccessUnit(pFrame, pFrame.size, 24 * 16_666L)
            assertTrue(decoder.isAwaitingKeyframeForTest)
            assertEquals(0, decoder.queuedFrameCountForTest)
            assertEquals(1, keyframeRequests)

            // Subsequent P-frame while awaiting keyframe is skipped cleanly
            decoder.decodeAccessUnit(pFrame, pFrame.size, 25 * 16_666L)
            assertEquals(0, decoder.queuedFrameCountForTest)

            // IDR frame clears awaitingKeyframe and queues cleanly
            val idrFrame = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x65, 0x88.toByte(), 0x84.toByte())
            decoder.decodeAccessUnit(idrFrame, idrFrame.size, 26 * 16_666L)
            assertFalse(decoder.isAwaitingKeyframeForTest)
            assertEquals(1, decoder.queuedFrameCountForTest)
        } finally {
            decoder.release()
        }
    }

    @Test
    fun testP2pDiagnosticDataListenAndBeaconDefaults() {
        val inspection = com.example.pad2display.diagnostic.WfdFrameworkInspectionData(
            isWifiP2pWfdInfoClassPresent = true,
            wfdInfoClassMethods = emptyList(),
            isSetWfdInfoMethodPresent = true,
            hasConfigureWifiDisplayPermission = false,
            permissionProtectionLevelNote = "signature",
            setWfdInfoTestResult = "probe"
        )
        val data = com.example.pad2display.diagnostic.P2pDiagnosticData(
            hasWifiDirectFeature = true,
            isP2pManagerAvailable = true,
            p2pState = "ENABLED",
            isDiscoveryActive = false,
            thisDeviceName = "OnePlus Pad 2",
            thisDeviceAddress = "02:00:00:00:00:00",
            thisDeviceStatus = "AVAILABLE",
            discoveredPeerCount = 0,
            peers = emptyList(),
            connectionInfoSummary = "Disconnected",
            groupInfoSummary = "No active group",
            wfdFrameworkInspection = inspection
        )
        assertFalse("WFD beacon must default false until verified active", data.isWfdBeaconActive)
        assertFalse("P2P listen must default false until startListening succeeds", data.isListenActive)
        assertTrue(data.isLocationEnabled)
    }

    @Test
    fun testServiceResumeFromShutdownRestoresForegroundWatchdogAndDiscoverable() {
        val afterShutdown = com.example.pad2display.service.SecondScreenService.resolveServiceResume(
            shutdownPending = true,
            watchdogActive = false
        )
        assertTrue(afterShutdown.restoreDiscoverable)
        assertTrue(afterShutdown.restartNotification)
        assertTrue(afterShutdown.restartWatchdog)

        val normalActive = com.example.pad2display.service.SecondScreenService.resolveServiceResume(
            shutdownPending = false,
            watchdogActive = true
        )
        assertFalse(normalActive.restoreDiscoverable)
        assertFalse(normalActive.restartNotification)
        assertFalse(normalActive.restartWatchdog)
    }

    @Test
    fun testWfdFallbackStatusReportsActiveShellBeaconWhenAppDisables() {
        val (okHeld, msgHeld) = com.example.pad2display.diagnostic.P2pDiagnosticsController
            .formatWfdStatusAfterSecurityException(enable = false, realEnabled = true)
        assertTrue(okHeld)
        assertTrue(msgHeld.contains("Shell helper", ignoreCase = true))

        val (okOff, msgOff) = com.example.pad2display.diagnostic.P2pDiagnosticsController
            .formatWfdStatusAfterSecurityException(enable = false, realEnabled = false)
        assertTrue(okOff)
        assertTrue(msgOff.contains("disabled", ignoreCase = true))

        val (okMissing, _) = com.example.pad2display.diagnostic.P2pDiagnosticsController
            .formatWfdStatusAfterSecurityException(enable = true, realEnabled = false)
        assertFalse(okMissing)
    }
}

