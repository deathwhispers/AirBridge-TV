package com.example

import com.example.cast.CastSessionCoordinator
import com.example.cast.model.CastCommand
import com.example.cast.model.CastMediaType
import com.example.cast.model.CastProtocol
import com.example.cast.model.PlaybackState
import com.example.cast.model.ProtocolStatus
import com.example.cast.protocol.AirPlayReceiver
import com.example.cast.protocol.DlnaMediaRenderer
import com.example.cast.protocol.HighSpeedWebCastServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList

class CastProtocolsIntegrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun waitUntil(timeoutMs: Long = 4000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(30)
        }
        assertTrue("Condition timed out after ${timeoutMs}ms", predicate())
    }

    @Test
    fun `infer media types and 4K 8K resolution badges`() {
        assertEquals(CastMediaType.VIDEO, CastSessionCoordinator.inferMediaType("http://192.168.1.5/demo_4k.m3u8"))
        assertEquals(CastMediaType.AUDIO, CastSessionCoordinator.inferMediaType("lossless.flac"))
        assertEquals(CastMediaType.PHOTO, CastSessionCoordinator.inferMediaType("IMG_001.HEIC"))
        assertEquals("4K UHD", PlaybackState(videoWidth = 3840, videoHeight = 2160).resolutionBadge)
        assertEquals("8K UHD", PlaybackState(videoWidth = 7680, videoHeight = 4320).resolutionBadge)
    }

    @Test
    fun `airplay receiver handles server-info binary-plist play photo and fairplay mirroring detection`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val received = CopyOnWriteArrayList<CastCommand>()
        val collector = scope.launch { CastSessionCoordinator.commands.collect { received.add(it) } }

        val receiver = AirPlayReceiver(
            cacheDir = tempFolder.newFolder("ap_cache"),
            scope = scope,
            deviceId = "02:AA:BB:CC:DD:EE",
            deviceUuid = "11111111-2222-3333-4444-555555555555",
            nsdManager = null
        )
        try {
            receiver.start("华为智慧屏测试")
            waitUntil { CastSessionCoordinator.receiverState.value.airPlayStatus == ProtocolStatus.READY }
            val port = CastSessionCoordinator.receiverState.value.airPlayPort

            // 1. GET /server-info
            val infoConn = (URL("http://127.0.0.1:$port/server-info").openConnection() as HttpURLConnection)
            assertEquals(200, infoConn.responseCode)
            val infoBody = infoConn.inputStream.bufferedReader().readText()
            assertTrue(infoBody.contains("AppleTV3,2"))
            infoConn.disconnect()

            // 2. POST /play with simulated binary plist (high-bit marker bytes around ASCII URL)
            val urlStr = "https://cdn.example.com/uhd_4k_demo.m3u8"
            val binaryPayload = byteArrayOf(0x62, 0x70, 0x6C, 0x69, 0x73, 0x74, 0x30, 0x30, 0xD2.toByte(), 0x5F) +
                urlStr.toByteArray(StandardCharsets.US_ASCII) +
                byteArrayOf(0xD4.toByte(), 0xFF.toByte(), 0x00)
            val playConn = (URL("http://127.0.0.1:$port/play").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/x-apple-binary-plist")
                outputStream.use { it.write(binaryPayload) }
            }
            assertEquals(200, playConn.responseCode)
            playConn.disconnect()

            waitUntil { received.any { it is CastCommand.PlayMedia && it.url == urlStr } }
            val playCmd = received.filterIsInstance<CastCommand.PlayMedia>().last()
            assertEquals(CastProtocol.AIRPLAY, playCmd.protocol)
            assertEquals(urlStr, playCmd.url)

            // 3. PUT /photo
            val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4)
            val photoConn = (URL("http://127.0.0.1:$port/photo").openConnection() as HttpURLConnection).apply {
                requestMethod = "PUT"
                doOutput = true
                outputStream.use { it.write(fakeJpeg) }
            }
            assertEquals(200, photoConn.responseCode)
            photoConn.disconnect()
            waitUntil { received.any { it is CastCommand.ShowPhoto } }

            // 4. POST /fp-setup (FairPlay Screen Mirroring detection)
            CastSessionCoordinator.dismissMirroringNotice()
            val fpConn = (URL("http://127.0.0.1:$port/fp-setup").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                outputStream.use { it.write(byteArrayOf(0x46, 0x50, 0x4C, 0x59)) }
            }
            assertEquals(501, fpConn.responseCode)
            fpConn.disconnect()
            waitUntil { !CastSessionCoordinator.receiverState.value.mirroringNotice.isNullOrBlank() }
        } finally {
            collector.cancel()
            receiver.stop()
            scope.cancel()
        }
    }

    @Test
    fun `dlna renderer serves device xml and handles soap SetAVTransportURI`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val received = CopyOnWriteArrayList<CastCommand>()
        val collector = scope.launch { CastSessionCoordinator.commands.collect { received.add(it) } }

        val dlna = DlnaMediaRenderer(
            scope = scope,
            deviceUuid = "11111111-2222-3333-4444-555555555555"
        )
        try {
            dlna.start("华为智慧屏 SE", "127.0.0.1")
            waitUntil { CastSessionCoordinator.receiverState.value.dlnaStatus == ProtocolStatus.READY }
            val port = CastSessionCoordinator.receiverState.value.dlnaPort

            val xmlConn = (URL("http://127.0.0.1:$port/dlna/device.xml").openConnection() as HttpURLConnection)
            assertEquals(200, xmlConn.responseCode)
            val xml = xmlConn.inputStream.bufferedReader().readText()
            assertTrue(xml.contains("华为智慧屏 SE"))
            assertTrue(xml.contains("MediaRenderer:1"))
            xmlConn.disconnect()

            val soapBody = """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/">
  <s:Body>
    <u:SetAVTransportURI xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
      <InstanceID>0</InstanceID>
      <CurrentURI>https://video.example.com/bilibili_4k.mp4</CurrentURI>
      <CurrentURIMetaData>&lt;DIDL-Lite&gt;&lt;item&gt;&lt;dc:title&gt;4K 杜比测试片&lt;/dc:title&gt;&lt;/item&gt;&lt;/DIDL-Lite&gt;</CurrentURIMetaData>
    </u:SetAVTransportURI>
  </s:Body>
</s:Envelope>"""
            val soapConn = (URL("http://127.0.0.1:$port/dlna/avtransport/control").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("SOAPACTION", "\"urn:schemas-upnp-org:service:AVTransport:1#SetAVTransportURI\"")
                outputStream.use { it.write(soapBody.toByteArray(StandardCharsets.UTF_8)) }
            }
            assertEquals(200, soapConn.responseCode)
            soapConn.disconnect()

            waitUntil {
                received.any {
                    it is CastCommand.PlayMedia &&
                        it.protocol == CastProtocol.DLNA &&
                        it.url == "https://video.example.com/bilibili_4k.mp4" &&
                        it.title == "4K 杜比测试片"
                }
            }
        } finally {
            collector.cancel()
            dlna.stop()
            scope.cancel()
        }
    }

    @Test
    fun `high speed web cast handles upload expect-100-continue and byte-exact HTTP 206 Range serving`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val received = CopyOnWriteArrayList<CastCommand>()
        val collector = scope.launch { CastSessionCoordinator.commands.collect { received.add(it) } }

        val webServer = HighSpeedWebCastServer(
            cacheDir = tempFolder.newFolder("web_cache"),
            scope = scope
        )
        try {
            webServer.start("127.0.0.1")
            waitUntil { CastSessionCoordinator.receiverState.value.webCastStatus == ProtocolStatus.READY }
            val port = CastSessionCoordinator.receiverState.value.webPort

            // 1. GET / serves Safari Web App
            val indexConn = (URL("http://127.0.0.1:$port/").openConnection() as HttpURLConnection)
            assertEquals(200, indexConn.responseCode)
            assertTrue(indexConn.inputStream.bufferedReader().readText().contains("AirBridge TV"))
            indexConn.disconnect()

            // 2. Raw socket upload with Expect: 100-continue and 512KB payload
            val payload = ByteArray(512 * 1024) { idx -> ((idx * 31) and 0xFF).toByte() }
            val uploadJson = uploadWithExpectContinue(port, "sample_4k.mp4", payload)
            assertTrue("Expected ok:true, got: $uploadJson", uploadJson.contains("\"ok\":true"))
            val mediaId = Regex("\"id\":\"([^\"]+)\"").find(uploadJson)?.groupValues?.get(1)
            assertNotNull("Expected media id in $uploadJson", mediaId)

            waitUntil {
                received.any {
                    it is CastCommand.PlayMedia &&
                        it.protocol == CastProtocol.WEB_CAST &&
                        it.url.endsWith("/media/$mediaId")
                }
            }

            // 3. Verify HTTP 206 Partial Content byte-exact Range serving
            val rangeConn = (URL("http://127.0.0.1:$port/media/$mediaId").openConnection() as HttpURLConnection).apply {
                setRequestProperty("Range", "bytes=1024-2047")
            }
            assertEquals(206, rangeConn.responseCode)
            assertEquals("bytes 1024-2047/${payload.size}", rangeConn.getHeaderField("Content-Range"))
            val slice = readAllBytes(rangeConn.inputStream)
            rangeConn.disconnect()
            assertArrayEquals(payload.copyOfRange(1024, 2048), slice)

            // 4. Verify POST /api/control (pause + volume)
            val ctrlConn = (URL("http://127.0.0.1:$port/api/control").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                outputStream.use { it.write("""{"action":"volume","percent":75}""".toByteArray()) }
            }
            assertEquals(200, ctrlConn.responseCode)
            ctrlConn.disconnect()
            waitUntil { received.any { it is CastCommand.SetVolume && it.percent == 75 } }
        } finally {
            collector.cancel()
            webServer.stop()
            scope.cancel()
        }
    }

    private fun uploadWithExpectContinue(port: Int, filename: String, payload: ByteArray): String {
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 10_000
            val out = socket.getOutputStream()
            val reqHeader = "POST /api/upload?name=$filename HTTP/1.1\r\n" +
                "Host: 127.0.0.1:$port\r\n" +
                "Content-Type: video/mp4\r\n" +
                "Expect: 100-continue\r\n" +
                "Content-Length: ${payload.size}\r\n\r\n"
            out.write(reqHeader.toByteArray(StandardCharsets.UTF_8))
            out.flush()

            val inp = socket.getInputStream()
            val continueResp = readHttpHeadersText(inp)
            assertTrue("Expected 100 Continue, got: $continueResp", continueResp.startsWith("HTTP/1.1 100"))

            out.write(payload)
            out.flush()

            val finalHeaders = readHttpHeadersText(inp)
            assertTrue("Expected 200 OK, got: $finalHeaders", finalHeaders.startsWith("HTTP/1.1 200"))
            val bodyBytes = readAllBytes(inp)
            return String(bodyBytes, StandardCharsets.UTF_8)
        }
    }

    private fun readHttpHeadersText(input: InputStream): String {
        val baos = ByteArrayOutputStream()
        var matched = 0
        while (true) {
            val b = input.read()
            if (b == -1) break
            baos.write(b)
            matched = when {
                (matched == 0 || matched == 2) && b == '\r'.code -> matched + 1
                (matched == 1 || matched == 3) && b == '\n'.code -> matched + 1
                b == '\r'.code -> 1
                else -> 0
            }
            if (matched == 4) break
        }
        return baos.toString("UTF-8")
    }

    private fun readAllBytes(input: InputStream): ByteArray {
        val baos = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            baos.write(buf, 0, n)
        }
        return baos.toByteArray()
    }
}
