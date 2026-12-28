package com.example.pad2display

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
        assertEquals(2, modes.size)

        val mice = com.example.pad2display.service.MirrorConnectionMode.INFRASTRUCTURE_MICE
        assertTrue("MICE mode title must contain MS-MICE", mice.title.contains("MS-MICE"))
        assertEquals("RECOMMENDED", mice.badge)

        val p2p = com.example.pad2display.service.MirrorConnectionMode.DIRECT_P2P
        assertTrue("P2P mode title must contain Wi-Fi Direct", p2p.title.contains("Wi-Fi Direct"))
        assertEquals("OFFLINE", p2p.badge)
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
            while ((!client.serverState.value.isConnected || acceptedSockets.isEmpty()) && System.currentTimeMillis() < deadline) {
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
    fun testNetworkMonitorLoopbackAndSubnetHelpers() {
        assertNull(com.example.pad2display.service.NetworkMonitor.findLocalAddressForDestination("127.0.0.1"))
        assertNull(com.example.pad2display.service.NetworkMonitor.findLocalAddressForDestination("::1"))

        val a = java.net.InetAddress.getByName("192.168.42.129") as java.net.Inet4Address
        val b = java.net.InetAddress.getByName("192.168.42.10") as java.net.Inet4Address
        val c = java.net.InetAddress.getByName("192.168.42.200") as java.net.Inet4Address
        assertTrue(com.example.pad2display.service.NetworkMonitor.isInSameIpv4Subnet(a, b, 24))
        assertFalse(com.example.pad2display.service.NetworkMonitor.isInSameIpv4Subnet(b, c, 25))
    }

    @Test
    fun testRtspPresentationUrlScope() {
        val server = RtspServer(context = null)
        try {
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
    fun testRtspCleanTeardownAndUdpSetupTransport() {
        var cleanTeardownCount = 0
        var unexpectedStopCount = 0
        var negotiatedTransportLine = ""
        val server = RtspServer(
            defaultPort = 0,
            onStreamStopped = { unexpectedStopCount++ }
        ).apply {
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

                // Send M5 Trigger SETUP so Sink dispatches M6 SETUP with standard WFD UDP transport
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
                    "M6 SETUP must request RTP/AVP/UDP client_port=19000, got: $negotiatedTransportLine",
                    negotiatedTransportLine.contains("RTP/AVP/UDP;unicast;client_port=19000")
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
        assertFalse(sanitized.contains("DESKTOP-MYPC"))
        assertFalse(sanitized.contains("192.168.1.45"))
        assertFalse(sanitized.contains("fe80::1a2b:3c4d"))
        assertFalse(sanitized.contains("550e8400"))
        assertFalse(sanitized.contains("1707142695"))
        assertFalse(sanitized.contains("Line2"))

        val unquoted = "SOURCE_READY from MY-LAPTOP (192.168.1.2:7236)"
        val sanitizedUnquoted = com.example.pad2display.service.SecondScreenService.sanitizeLogMessage(unquoted, isDebug = false)
        assertFalse(sanitizedUnquoted.contains("MY-LAPTOP"))
        assertFalse(sanitizedUnquoted.contains("192.168.1.2"))
        assertTrue(sanitizedUnquoted.contains("SOURCE_READY from <redacted>"))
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
            val cap = com.example.pad2display.media.LatencyProfile.BALANCED.maxQueueFrames
            // Fill queue to default Balanced cap (16 frames)
            for (i in 0 until cap) {
                decoder.decodeAccessUnit(pFrame, pFrame.size, i * 16_666L)
            }
            assertFalse(decoder.isAwaitingKeyframeForTest)
            assertEquals(cap, decoder.queuedFrameCountForTest)

            // Next P-frame triggers overflow drop, clears stale backlog, requests IDR, and awaits keyframe
            decoder.decodeAccessUnit(pFrame, pFrame.size, cap * 16_666L)
            assertTrue(decoder.isAwaitingKeyframeForTest)
            assertEquals(0, decoder.queuedFrameCountForTest)
            assertEquals(1, keyframeRequests)

            // Subsequent P-frame while awaiting keyframe is skipped cleanly
            decoder.decodeAccessUnit(pFrame, pFrame.size, (cap + 1) * 16_666L)
            assertEquals(0, decoder.queuedFrameCountForTest)

            // IDR frame clears awaitingKeyframe and queues cleanly
            val idrFrame = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x65, 0x88.toByte(), 0x84.toByte())
            decoder.decodeAccessUnit(idrFrame, idrFrame.size, (cap + 2) * 16_666L)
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

    @Test
    fun testLatencyProfileThresholdsAndLiveQueueTrim() {
        assertEquals(4, com.example.pad2display.media.LatencyProfile.ULTRA_LOW_LATENCY.maxQueueFrames)
        assertEquals(25_000, com.example.pad2display.media.LatencyProfile.ULTRA_LOW_LATENCY.maxBitrateKbps)
        assertEquals(16, com.example.pad2display.media.LatencyProfile.BALANCED.maxQueueFrames)
        assertEquals(36, com.example.pad2display.media.LatencyProfile.QUALITY.maxQueueFrames)
        assertEquals(50_000, com.example.pad2display.media.LatencyProfile.QUALITY.maxBitrateKbps)

        val decoder = VideoDecoder()
        var keyframeRequests = 0
        decoder.onRequestKeyframe = { keyframeRequests++ }
        try {
            val pFrame = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x41, 0x9A.toByte(), 0x22)
            for (i in 0 until 8) {
                decoder.decodeAccessUnit(pFrame, pFrame.size, i * 16_666L)
            }
            assertEquals(8, decoder.queuedFrameCountForTest)

            // Tightening from Balanced (16) -> Ultra-Low Latency (4) while 8 frames buffered trims & requests IDR
            decoder.setLatencyProfile(com.example.pad2display.media.LatencyProfile.ULTRA_LOW_LATENCY)
            assertTrue(decoder.isAwaitingKeyframeForTest)
            assertEquals(0, decoder.queuedFrameCountForTest)
            assertEquals(1, keyframeRequests)
        } finally {
            decoder.release()
        }
    }

    @Test
    fun testRtspMicrosoftMaxBitrateReflectsLatencyProfile() {
        val port = ServerSocket(0).use { it.localPort }
        val server = RtspServer(defaultPort = port).apply {
            latencyProfile = com.example.pad2display.media.LatencyProfile.ULTRA_LOW_LATENCY
        }
        try {
            server.start(port)
            val deadline = System.currentTimeMillis() + 3000
            while (!server.serverState.value.isRunning && System.currentTimeMillis() < deadline) Thread.sleep(20)

            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 3000
                val body = "wfd_video_formats\r\nwfd_client_rtp_ports\r\nmicrosoft_max_bitrate\r\n"
                val out = sock.getOutputStream()
                out.write(
                    ("GET_PARAMETER rtsp://127.0.0.1/wfd1.0 RTSP/1.0\r\nCSeq: 3\r\nContent-Length: ${body.length}\r\n\r\n$body")
                        .toByteArray(StandardCharsets.UTF_8)
                )
                out.flush()

                val reader = sock.getInputStream().bufferedReader(StandardCharsets.UTF_8)
                val full = buildString {
                    while (true) {
                        val line = reader.readLine() ?: break
                        appendLine(line)
                        if (line.contains("microsoft_max_bitrate")) break
                    }
                }
                assertTrue(
                    "Ultra-Low Latency M3 must advertise 25000 kbps, got:\n$full",
                    full.contains("microsoft_max_bitrate: 25000")
                )
            }
        } finally {
            server.release()
        }
    }

    @Test
    fun testDisplayRotationLockEntriesComplete() {
        val locks = com.example.pad2display.media.DisplayRotationLock.entries
        assertEquals(4, locks.size)
        assertTrue(locks.contains(com.example.pad2display.media.DisplayRotationLock.AUTO))
        assertTrue(locks.contains(com.example.pad2display.media.DisplayRotationLock.LANDSCAPE))
        assertTrue(locks.contains(com.example.pad2display.media.DisplayRotationLock.REVERSE_LANDSCAPE))
        assertTrue(locks.contains(com.example.pad2display.media.DisplayRotationLock.PORTRAIT))
    }

    @Test
    fun testLatencyProfileFromNameAndQueueResetAfterIdr() {
        assertEquals(
            com.example.pad2display.media.LatencyProfile.ULTRA_LOW_LATENCY,
            com.example.pad2display.media.LatencyProfile.fromName("ULTRA_LOW_LATENCY")
        )
        assertEquals(
            com.example.pad2display.media.LatencyProfile.QUALITY,
            com.example.pad2display.media.LatencyProfile.fromName("QUALITY")
        )
        assertEquals(
            com.example.pad2display.media.LatencyProfile.BALANCED,
            com.example.pad2display.media.LatencyProfile.fromName(null)
        )
        assertEquals(
            com.example.pad2display.media.LatencyProfile.BALANCED,
            com.example.pad2display.media.LatencyProfile.fromName("INVALID_PROFILE")
        )

        val decoder = VideoDecoder()
        try {
            val pFrame = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x41, 0x9A.toByte(), 0x22)
            val idrFrame = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x65, 0x88.toByte(), 0x84.toByte())

            for (i in 0 until 6) {
                decoder.decodeAccessUnit(pFrame, pFrame.size, i * 16_666L)
            }
            decoder.setLatencyProfile(com.example.pad2display.media.LatencyProfile.ULTRA_LOW_LATENCY)
            assertTrue(decoder.isAwaitingKeyframeForTest)
            assertEquals(0, decoder.queuedFrameCountForTest)

            // Subsequent P-frames stay gated until IDR arrives
            decoder.decodeAccessUnit(pFrame, pFrame.size, 7 * 16_666L)
            assertEquals(0, decoder.queuedFrameCountForTest)

            // Fresh IDR clears awaitingKeyframe and queues cleanly under new profile
            decoder.decodeAccessUnit(idrFrame, idrFrame.size, 8 * 16_666L)
            assertFalse(decoder.isAwaitingKeyframeForTest)
            assertEquals(1, decoder.queuedFrameCountForTest)
        } finally {
            decoder.release()
        }
    }

    @Test
    fun testRtspClearsStaleExpectedPeerIpAllowsNewPeer() {
        val port = ServerSocket(0).use { it.localPort }
        val server = RtspServer(defaultPort = port)
        try {
            server.expectedPeerIp = "10.250.250.1"
            server.start(port)
            val deadline = System.currentTimeMillis() + 3000
            while (!server.serverState.value.isRunning && System.currentTimeMillis() < deadline) Thread.sleep(20)
            assertTrue("RtspServer must be running", server.serverState.value.isRunning)

            // Loopback peer is rejected while pinned to another IP
            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 1500
                sock.getOutputStream().write("OPTIONS * RTSP/1.0\r\nCSeq: 1\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                sock.getOutputStream().flush()
                val n = try {
                    sock.getInputStream().read(ByteArray(256))
                } catch (_: Exception) {
                    -1
                }
                assertEquals("Connection from non-pinned IP must be closed immediately", -1, n)
            }

            // Clearing expectedPeerIp allows loopback peer to connect cleanly
            server.expectedPeerIp = null
            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 2000
                sock.getOutputStream().write("OPTIONS * RTSP/1.0\r\nCSeq: 2\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                sock.getOutputStream().flush()
                val line = sock.getInputStream().bufferedReader(StandardCharsets.UTF_8).readLine()
                assertTrue("Peer must be accepted after expectedPeerIp is cleared, got '$line'", line?.contains("200 OK") == true)
            }
        } finally {
            server.release()
        }
    }

    @Test
    fun testNetworkMonitorLikelyP2pDestination() {
        assertTrue(com.example.pad2display.service.NetworkMonitor.isLikelyP2pDestination("192.168.49.1"))
        assertTrue(com.example.pad2display.service.NetworkMonitor.isLikelyP2pDestination("192.168.137.1"))
        assertFalse(com.example.pad2display.service.NetworkMonitor.isLikelyP2pDestination("192.168.0.10"))
        assertFalse(com.example.pad2display.service.NetworkMonitor.isLikelyP2pDestination("10.0.0.5"))
    }

    @Test
    fun testMiceServerStopImmediatelyClosesIdleClientSocket() {
        val port = ServerSocket(0).use { it.localPort }
        val miceServer = MiceServer(port = port, onSourceReady = { _, _, _ -> })
        try {
            miceServer.start()
            val deadline = System.currentTimeMillis() + 3000
            while (!miceServer.serverState.value.isRunning && System.currentTimeMillis() < deadline) Thread.sleep(20)
            assertTrue("MiceServer must be running", miceServer.serverState.value.isRunning)

            Socket("127.0.0.1", port).use { client ->
                client.soTimeout = 1000
                val connDeadline = System.currentTimeMillis() + 2000
                while (miceServer.serverState.value.connectedClientCount == 0 && System.currentTimeMillis() < connDeadline) {
                    Thread.sleep(15)
                }
                assertEquals(1, miceServer.serverState.value.connectedClientCount)

                val stopStart = System.currentTimeMillis()
                miceServer.stop()

                val readResult = try {
                    client.getInputStream().read()
                } catch (_: java.net.SocketException) {
                    -1
                }
                val elapsedMs = System.currentTimeMillis() - stopStart
                assertEquals("Idle client socket must reach EOF/reset when MiceServer.stop() runs", -1, readResult)
                assertTrue("MiceServer.stop() must close idle client immediately (<500ms), took ${elapsedMs}ms", elapsedMs < 500)
            }
        } finally {
            miceServer.release()
        }
    }

    @Test
    fun testRtspUibcDoesNotNegotiateWhenAllCategoriesCleared() {
        val port = ServerSocket(0).use { it.localPort }
        val server = RtspServer(defaultPort = port)
        var negotiated = false
        val disabledLatch = CountDownLatch(1)
        server.onUibcNegotiated = { _, _ -> negotiated = true }
        server.onUibcDisabled = { disabledLatch.countDown() }

        try {
            server.start(port)
            val deadline = System.currentTimeMillis() + 3000
            while (!server.serverState.value.isRunning && System.currentTimeMillis() < deadline) Thread.sleep(20)
            assertTrue("RtspServer must be running", server.serverState.value.isRunning)

            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 2000
                val body = "wfd_uibc_capability: input_category_list=none;generic_cap_list=none;hidc_cap_list=none;port=50000\r\n" +
                    "wfd_uibc_setting: enable\r\n"
                val bodyBytes = body.toByteArray(StandardCharsets.UTF_8)
                val out = sock.getOutputStream()
                out.write(
                    ("SET_PARAMETER rtsp://127.0.0.1/wfd1.0 RTSP/1.0\r\nCSeq: 1\r\nContent-Length: ${bodyBytes.size}\r\n\r\n")
                        .toByteArray(StandardCharsets.UTF_8)
                )
                out.write(bodyBytes)
                out.flush()

                val status = sock.getInputStream().bufferedReader(StandardCharsets.UTF_8).readLine()
                assertTrue("Expected 200 OK response, got '$status'", status?.contains("200 OK") == true)
                assertTrue("onUibcDisabled must fire when both categories are cleared", disabledLatch.await(2, TimeUnit.SECONDS))
                assertFalse("onUibcNegotiated must NOT fire when both categories are false", negotiated)
            }
        } finally {
            server.release()
        }
    }

    @Test
    fun testRtpReceiverTracksLossOutOfOrderAndRollover() {
        val port = DatagramSocket(0).use { it.localPort }
        val receiver = RtpReceiver(port = port)
        val delivered = java.util.Collections.synchronizedList(mutableListOf<Int>())
        receiver.expectedSenderIp = "127.0.0.1"
        receiver.onDataPacket = { _, _, len -> delivered.add(len) }

        fun sendSeq(udp: DatagramSocket, seq: Int) {
            val pkt = ByteArray(12 + 188)
            pkt[0] = 0x80.toByte()
            pkt[1] = 33.toByte()
            pkt[2] = ((seq ushr 8) and 0xFF).toByte()
            pkt[3] = (seq and 0xFF).toByte()
            udp.send(DatagramPacket(pkt, pkt.size, InetAddress.getByName("127.0.0.1"), port))
        }

        try {
            receiver.start()
            val deadline = System.currentTimeMillis() + 3000
            while (!receiver.stats.value.isRunning && System.currentTimeMillis() < deadline) Thread.sleep(20)

            DatagramSocket().use { udp ->
                sendSeq(udp, 65534)
                sendSeq(udp, 1) // Rollover gap: missed 65535 and 0 -> 2 lost
                sendSeq(udp, 0) // Out-of-order (delta > 32767)
                sendSeq(udp, 1) // Duplicate of highest seq -> dropped
                val rxDeadline = System.currentTimeMillis() + 2000
                while (delivered.size < 3 && System.currentTimeMillis() < rxDeadline) Thread.sleep(20)
                // Wait >1s so next packet triggers the stats window flush
                Thread.sleep(1050)
                sendSeq(udp, 2)
                val statsDeadline = System.currentTimeMillis() + 2000
                while (receiver.stats.value.packetsReceived < 4 && System.currentTimeMillis() < statsDeadline) Thread.sleep(25)
            }

            assertEquals(4, receiver.stats.value.packetsReceived)
            // Seq 0 arrived late (out-of-order) and recovered 1 of the 2 skipped packets; only 65535 remains lost
            assertEquals(1L, receiver.stats.value.packetsLost)
            assertEquals(1L, receiver.stats.value.packetsOutOfOrder)
        } finally {
            receiver.release()
        }
    }

    @Test
    fun testRtpSequenceTrackerRecoveryDuplicatesAndWraparound() {
        val tracker = com.example.pad2display.media.RtpSequenceTracker()
        assertTrue(tracker.record(65533))
        // Jump across 16-bit wraparound: skip 65534, 65535, 0 -> 3 lost
        assertTrue(tracker.record(1))
        assertEquals(3L, tracker.totalLost)
        assertEquals(0L, tracker.totalOutOfOrder)

        // Late arrivals recover loss count accurately
        assertTrue(tracker.record(65535))
        assertEquals(2L, tracker.totalLost)
        assertEquals(1L, tracker.totalOutOfOrder)
        // Duplicate of recovered packet is dropped
        assertFalse(tracker.record(65535))
        assertEquals(2L, tracker.totalLost)
        assertEquals(1L, tracker.totalOutOfOrder)

        assertTrue(tracker.record(0))
        assertEquals(1L, tracker.totalLost)
        assertEquals(2L, tracker.totalOutOfOrder)

        // Duplicate of highest seq is dropped
        assertFalse(tracker.record(1))
        // Large gap (>= 64) records full loss count and resets window safely
        assertTrue(tracker.record(101))
        assertEquals(1L + 99L, tracker.totalLost)
    }

    @Test
    fun testTsDemuxerFlushOnMarkerOptIn() {
        val emitted = mutableListOf<Int>()
        val demuxer = TsDemuxer(onVideoAccessUnit = { _, len, _ -> emitted.add(len) })

        fun buildVideoTsPacket(pid: Int, pusi: Boolean, cc: Int, payload: ByteArray): ByteArray {
            val pkt = ByteArray(188) { 0xFF.toByte() }
            pkt[0] = 0x47
            pkt[1] = (((if (pusi) 1 else 0) shl 6) or ((pid ushr 8) and 0x1F)).toByte()
            pkt[2] = (pid and 0xFF).toByte()
            pkt[3] = (0x10 or (cc and 0x0F)).toByte()
            System.arraycopy(payload, 0, pkt, 4, payload.size.coerceAtMost(184))
            return pkt
        }

        // PES start code + video streamId 0xE0 + 0 hdr data len + 4-byte NAL
        val pes = byteArrayOf(0x00, 0x00, 0x01, 0xE0.toByte(), 0x00, 0x00, 0x80.toByte(), 0x00, 0x00, 0x00, 0x00, 0x00, 0x01, 0x65)
        val ts1 = buildVideoTsPacket(pid = 0x1011, pusi = true, cc = 0, payload = pes)

        // Default flushOnMarker == false waits for next PUSI
        assertFalse(demuxer.flushOnMarker)
        demuxer.processRtpPayload(ts1, 0, ts1.size, markerBit = true)
        assertTrue("Default mode must not flush on RTP marker bit", emitted.isEmpty())

        // Opt-in flushOnMarker == true flushes immediately on markerBit == true
        demuxer.flushOnMarker = true
        val ts2 = buildVideoTsPacket(pid = 0x1011, pusi = true, cc = 1, payload = pes)
        demuxer.processRtpPayload(ts2, 0, ts2.size, markerBit = true)
        assertEquals("Opt-in mode should flush prior frame on PUSI and current frame on M=1", 2, emitted.size)
    }

    @Test
    fun testTsDemuxerMarkerAlignmentProbe() {
        val demuxer = TsDemuxer(onVideoAccessUnit = { _, _, _ -> })
        var result: List<Int>? = null
        demuxer.onMarkerProbeResult = { aligned, misaligned, markers, total ->
            result = listOf(aligned, misaligned, markers, total)
        }

        fun buildVideoTsPacket(pusi: Boolean, cc: Int): ByteArray {
            val pkt = ByteArray(188) { 0xFF.toByte() }
            pkt[0] = 0x47
            pkt[1] = (((if (pusi) 1 else 0) shl 6) or 0x10).toByte()
            pkt[2] = 0x11
            pkt[3] = (0x10 or (cc and 0x0F)).toByte()
            if (pusi) {
                val pes = byteArrayOf(0x00, 0x00, 0x01, 0xE0.toByte(), 0x00, 0x00, 0x80.toByte(), 0x00, 0x00, 0x00, 0x00, 0x00, 0x01, 0x41)
                System.arraycopy(pes, 0, pkt, 4, pes.size)
            }
            return pkt
        }

        // Feed 201 PUSI video RTP packets all marked M=1 (simulating aligned end-of-frame marker)
        for (i in 0..200) {
            val ts = buildVideoTsPacket(pusi = true, cc = i and 0x0F)
            demuxer.processRtpPayload(ts, 0, ts.size, markerBit = true)
        }
        assertNotNull("Probe must fire once after 200 post-marker samples", result)
        assertEquals(200, result!![0]) // aligned
        assertEquals(0, result!![1])   // misaligned
        assertEquals(200, result!![2]) // markersSeen before firing
        assertEquals(201, result!![3]) // totalVideoRtpPackets
    }

    @Test
    fun testTsDemuxerMarkerProbeSkipsDuplicatesAndDiscontinuity() {
        val demuxer = TsDemuxer(onVideoAccessUnit = { _, _, _ -> })
        var result: List<Int>? = null
        var heldLockInCallback = true
        demuxer.onMarkerProbeResult = { aligned, misaligned, markers, total ->
            heldLockInCallback = Thread.holdsLock(demuxer)
            result = listOf(aligned, misaligned, markers, total)
        }

        fun buildVideoTsPacket(pusi: Boolean, cc: Int): ByteArray {
            val pkt = ByteArray(188) { 0xFF.toByte() }
            pkt[0] = 0x47
            pkt[1] = (((if (pusi) 1 else 0) shl 6) or 0x10).toByte()
            pkt[2] = 0x11
            pkt[3] = (0x10 or (cc and 0x0F)).toByte()
            if (pusi) {
                val pes = byteArrayOf(0x00, 0x00, 0x01, 0xE0.toByte(), 0x00, 0x00, 0x80.toByte(), 0x00, 0x00, 0x00, 0x00, 0x00, 0x01, 0x41)
                System.arraycopy(pes, 0, pkt, 4, pes.size)
            }
            return pkt
        }

        // Initial PUSI packet with cc=1 (activates seenNonZeroVideoCc) and M=1
        demuxer.processRtpPayload(buildVideoTsPacket(pusi = true, cc = 1), 0, 188, markerBit = true)
        // Duplicate continuation packet (same cc=1, pusi=false) must be ignored and preserve prevVideoRtpHadMarker=true
        demuxer.processRtpPayload(buildVideoTsPacket(pusi = false, cc = 1), 0, 188, markerBit = false)
        // Next PUSI packet (cc=2, M=1) -> aligned = 1
        demuxer.processRtpPayload(buildVideoTsPacket(pusi = true, cc = 2), 0, 188, markerBit = true)
        // CC discontinuity continuation packet (cc=5, skipped 3..4, pusi=false, M=0) -> must NOT record misaligned, resets prevVideoRtpHadMarker=false
        demuxer.processRtpPayload(buildVideoTsPacket(pusi = false, cc = 5), 0, 188, markerBit = false)
        // Continuation after M=0 (cc=6, pusi=false, M=1) -> prevVideoRtpHadMarker was false, sets prevVideoRtpHadMarker=true
        demuxer.processRtpPayload(buildVideoTsPacket(pusi = false, cc = 6), 0, 188, markerBit = true)

        // Feed 199 more aligned PUSI packets (M=1) to reach 200 samples
        var cc = 7
        for (i in 0 until 199) {
            demuxer.processRtpPayload(buildVideoTsPacket(pusi = true, cc = cc and 0x0F), 0, 188, markerBit = true)
            cc++
        }

        assertNotNull("Probe must fire after 200 valid post-marker samples", result)
        assertFalse("onMarkerProbeResult must be invoked outside synchronized(this)", heldLockInCallback)
        assertEquals(200, result!![0]) // aligned
        assertEquals(0, result!![1])   // misaligned
    }

    @Test
    fun testVideoDecoderOverflowPreservesQueuedIdr() {
        val decoder = VideoDecoder()
        var keyframeRequests = 0
        decoder.onRequestKeyframe = { keyframeRequests++ }
        try {
            decoder.setLatencyProfile(com.example.pad2display.media.LatencyProfile.ULTRA_LOW_LATENCY) // cap = 4
            val pFrame = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x41, 0x9A.toByte(), 0x22)
            val idrFrame = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x65, 0x88.toByte(), 0x84.toByte())

            // Queue IDR followed by 3 P-frames (hits cap = 4)
            decoder.decodeAccessUnit(idrFrame, idrFrame.size, 0L)
            for (i in 1..3) {
                decoder.decodeAccessUnit(pFrame, pFrame.size, i * 16_666L)
            }
            assertEquals(4, decoder.queuedFrameCountForTest)

            // IDR is at index 0 -> Wi-Fi arrival burst absorbs past cap (4) up to burstCap (16)
            // without locking awaitingKeyframe, logging spam, or requesting another IDR!
            decoder.decodeAccessUnit(pFrame, pFrame.size, 4 * 16_666L)
            decoder.decodeAccessUnit(pFrame, pFrame.size, 5 * 16_666L)
            assertFalse("Queued IDR must prevent locking awaitingKeyframe", decoder.isAwaitingKeyframeForTest)
            assertEquals(0, keyframeRequests)
            assertEquals(6, decoder.queuedFrameCountForTest)

            // Queue a fresh IDR (clears old backlog) and verify normal reset
            decoder.decodeAccessUnit(idrFrame, idrFrame.size, 6 * 16_666L)
            assertEquals(1, decoder.queuedFrameCountForTest)
            assertEquals(0, keyframeRequests)
        } finally {
            decoder.release()
        }
    }

    @Test
    fun testRtspHevcCapabilityGatedByHardwareSupport() {
        val port = ServerSocket(0).use { it.localPort }
        val server = RtspServer(defaultPort = port)
        server.isHevcSupported = { false }
        try {
            server.start(port)
            val deadline = System.currentTimeMillis() + 3000
            while (!server.serverState.value.isRunning && System.currentTimeMillis() < deadline) Thread.sleep(20)

            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 2000
                val body = "microsoft_video_codecs\r\nmicrosoft_max_bitrate\r\n"
                val req = "GET_PARAMETER rtsp://127.0.0.1/wfd1.0 RTSP/1.0\r\nCSeq: 3\r\nContent-Length: ${body.length}\r\n\r\n$body"
                sock.getOutputStream().write(req.toByteArray(StandardCharsets.UTF_8))
                sock.getOutputStream().flush()
                val reader = sock.getInputStream().bufferedReader(StandardCharsets.UTF_8)
                val sb = StringBuilder()
                var contentLength = 0
                while (true) {
                    val line = reader.readLine() ?: break
                    sb.append(line).append("\r\n")
                    if (line.isEmpty()) break
                    if (line.startsWith("Content-Length:", ignoreCase = true)) {
                        contentLength = line.substringAfter(":").trim().toIntOrNull() ?: 0
                    }
                }
                if (contentLength > 0) {
                    val buf = CharArray(contentLength)
                    var read = 0
                    while (read < contentLength) {
                        val n = reader.read(buf, read, contentLength - read)
                        if (n <= 0) break
                        read += n
                    }
                    sb.append(buf, 0, read)
                }
                val raw = sb.toString()
                assertFalse("Must not advertise HEVC when hardware decoder unavailable", raw.contains("microsoft_video_codecs:"))
                assertTrue("Other MS-WFDPE fields remain intact", raw.contains("microsoft_max_bitrate:"))
            }
        } finally {
            server.release()
        }
    }

    @Test
    fun test24GhzBitrateCapAndPad2LevelMaskAndCodecKeyGate() {
        // PAD2_3K_NATIVE must advertise H.264 Levels 3.1..4.2 (0x1f) matching FHD/WUXGA
        val tokens3k = ResolutionPreference.PAD2_3K_NATIVE.wfdVideoFormats.substringAfter(":").trim().split(" ")
        assertTrue("PAD2_3K_NATIVE must advertise Level 4.2 bit (0x10)", (tokens3k[3].toInt(16) and 0x10) != 0)

        // NetworkStatus band classification
        assertTrue(com.example.pad2display.service.NetworkStatus(frequencyMhz = 2412).is24Ghz)
        assertEquals("2.4 GHz", com.example.pad2display.service.NetworkStatus(frequencyMhz = 2412).bandLabel)
        assertFalse(com.example.pad2display.service.NetworkStatus(frequencyMhz = 5180).is24Ghz)
        assertEquals("5 GHz", com.example.pad2display.service.NetworkStatus(frequencyMhz = 5180).bandLabel)

        val port = ServerSocket(0).use { it.localPort }
        val server = RtspServer(defaultPort = port).apply {
            latencyProfile = com.example.pad2display.media.LatencyProfile.QUALITY // 50 Mbps on 5 GHz
            is24GhzNetwork = { true } // capped to 12 Mbps on 2.4 GHz
        }
        try {
            server.start(port)
            val deadline = System.currentTimeMillis() + 3000
            while (!server.serverState.value.isRunning && System.currentTimeMillis() < deadline) Thread.sleep(20)

            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 3000
                // Request microsoft_max_bitrate WITHOUT microsoft_video_codecs
                val body = "microsoft_max_bitrate\r\n"
                val out = sock.getOutputStream()
                out.write(
                    ("GET_PARAMETER rtsp://127.0.0.1/wfd1.0 RTSP/1.0\r\nCSeq: 1\r\nContent-Length: ${body.length}\r\n\r\n$body")
                        .toByteArray(StandardCharsets.UTF_8)
                )
                out.flush()
                val reader = sock.getInputStream().bufferedReader(StandardCharsets.UTF_8)
                val full = buildString {
                    while (true) {
                        val line = reader.readLine() ?: break
                        appendLine(line)
                        if (line.contains("microsoft_max_bitrate")) break
                    }
                }
                assertTrue("2.4 GHz must cap max bitrate to 12000 kbps, got:\n$full", full.contains("microsoft_max_bitrate: 12000"))
                assertFalse("Must not emit microsoft_video_codecs when not queried, got:\n$full", full.contains("microsoft_video_codecs"))
            }
        } finally {
            server.release()
        }
    }
}

