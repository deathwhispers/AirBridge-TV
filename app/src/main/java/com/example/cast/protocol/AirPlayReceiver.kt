package com.example.cast.protocol

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.util.Log
import com.example.cast.CastSessionCoordinator
import com.example.cast.model.CastCommand
import com.example.cast.model.CastProtocol
import com.example.cast.model.ProtocolStatus
import com.example.cast.util.NetworkUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Native AirPlay video/audio/photo receiver + mDNS (_airplay._tcp & _raop._tcp) advertiser.
 * Advertises Screen Mirroring discovery flags so iPhones immediately see the TV in Control Center,
 * handles open AirPlay media push (/play, /scrub, /rate, /stop, /photo, /playback-info),
 * and detects FairPlay DRM mirroring handshakes with a clear user notice.
 */
class AirPlayReceiver(
    private val cacheDir: File,
    private val scope: CoroutineScope,
    private val deviceId: String,
    private val deviceUuid: String,
    private val nsdManager: NsdManager? = null
) {
    constructor(context: Context, scope: CoroutineScope) : this(
        cacheDir = context.cacheDir,
        scope = scope,
        deviceId = NetworkUtils.getStableAirPlayDeviceId(context),
        deviceUuid = NetworkUtils.getStableDeviceUuid(context),
        nsdManager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    )

    companion object {
        private const val TAG = "AirPlayReceiver"
        private const val PREFERRED_PORT = 7000
        private const val SOCKET_BUFFER_BYTES = 2 * 1024 * 1024
    }

    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private var airPlayRegListener: NsdManager.RegistrationListener? = null
    private var raopRegListener: NsdManager.RegistrationListener? = null
    private var activePort: Int = PREFERRED_PORT

    fun start(deviceName: String) {
        stop()
        CastSessionCoordinator.updateAirPlayStatus(ProtocolStatus.STARTING)

        acceptJob = scope.launch(Dispatchers.IO) {
            try {
                val server = openServerSocket()
                serverSocket = server
                activePort = server.localPort
                CastSessionCoordinator.updateAirPlayStatus(ProtocolStatus.READY, activePort)
                registerMdnsServices(deviceName, activePort)

                while (isActive && !server.isClosed) {
                    val client = try {
                        server.accept()
                    } catch (_: Throwable) {
                        break
                    }
                    launch(Dispatchers.IO) {
                        handleClient(client)
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "AirPlay server error", t)
                CastSessionCoordinator.updateAirPlayStatus(ProtocolStatus.ERROR)
            }
        }
    }

    fun stop() {
        unregisterMdnsServices()
        acceptJob?.cancel()
        acceptJob = null
        try {
            serverSocket?.close()
        } catch (_: Throwable) {
        }
        serverSocket = null
    }

    private fun openServerSocket(): ServerSocket {
        return try {
            ServerSocket().apply {
                reuseAddress = true
                receiveBufferSize = SOCKET_BUFFER_BYTES
                bind(InetSocketAddress(PREFERRED_PORT))
            }
        } catch (_: Throwable) {
            ServerSocket().apply {
                reuseAddress = true
                receiveBufferSize = SOCKET_BUFFER_BYTES
                bind(InetSocketAddress(0))
            }
        }
    }

    private fun registerMdnsServices(deviceName: String, port: Int) {
        val manager = nsdManager ?: return
        val compactId = deviceId.replace(":", "")
        val safeServiceName = truncateUtf8(deviceName, 45)

        try {
            val airPlayInfo = NsdServiceInfo().apply {
                serviceName = safeServiceName
                serviceType = "_airplay._tcp."
                this.port = port
                setAttribute("deviceid", deviceId)
                // Advertise video, photo, audio, HLS, and mirroring discovery capability bits
                setAttribute("features", "0x5A7FFFF7,0x1E")
                setAttribute("flags", "0x4")
                setAttribute("model", "AppleTV3,2")
                setAttribute("pi", deviceUuid)
                setAttribute("pk", "99fd4299889422515f380230a186a52046421566039403639186818683938219")
                setAttribute("srcvers", "220.68")
                setAttribute("vv", "2")
                setAttribute("pw", "false")
            }

            val apListener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                    Log.i(TAG, "AirPlay mDNS registered: ${serviceInfo.serviceName} on port $port")
                }

                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    Log.w(TAG, "AirPlay mDNS registration failed: $errorCode")
                }

                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            }
            airPlayRegListener = apListener
            manager.registerService(airPlayInfo, NsdManager.PROTOCOL_DNS_SD, apListener)

            val raopInfo = NsdServiceInfo().apply {
                serviceName = "$compactId@$safeServiceName"
                serviceType = "_raop._tcp."
                this.port = port
                setAttribute("ch", "2")
                setAttribute("cn", "0,1,2,3")
                setAttribute("da", "true")
                setAttribute("et", "0,3,5")
                setAttribute("md", "0,1,2")
                setAttribute("pw", "false")
                setAttribute("sr", "44100")
                setAttribute("ss", "16")
                setAttribute("tp", "UDP")
                setAttribute("vn", "65537")
                setAttribute("vs", "220.68")
                setAttribute("am", "AppleTV3,2")
                setAttribute("sf", "0x4")
                setAttribute("ft", "0x5A7FFFF7,0x1E")
                setAttribute("pk", "99fd4299889422515f380230a186a52046421566039403639186818683938219")
            }

            val rListener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                    Log.i(TAG, "RAOP mDNS registered: ${serviceInfo.serviceName}")
                }

                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    Log.w(TAG, "RAOP mDNS registration failed: $errorCode")
                }

                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
            }
            raopRegListener = rListener
            manager.registerService(raopInfo, NsdManager.PROTOCOL_DNS_SD, rListener)
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to register mDNS services", t)
        }
    }

    private fun unregisterMdnsServices() {
        val manager = nsdManager ?: return
        airPlayRegListener?.let {
            try {
                manager.unregisterService(it)
            } catch (_: Throwable) {
            }
        }
        airPlayRegListener = null
        raopRegListener?.let {
            try {
                manager.unregisterService(it)
            } catch (_: Throwable) {
            }
        }
        raopRegListener = null
    }

    private fun handleClient(socket: Socket) {
        val remoteHost = socket.inetAddress?.hostAddress ?: "iPhone"
        try {
            socket.tcpNoDelay = true
            socket.receiveBufferSize = SOCKET_BUFFER_BYTES
            socket.soTimeout = 30_000

            val input = BufferedInputStream(socket.getInputStream(), 64 * 1024)
            val output = socket.getOutputStream()

            while (!socket.isClosed) {
                val requestLine = readLine(input) ?: break
                if (requestLine.isBlank()) continue

                val parts = requestLine.split(" ")
                if (parts.size < 2) break
                val method = parts[0].uppercase(Locale.US)
                val fullPath = parts[1]
                val protocolVersion = parts.getOrElse(2) { "HTTP/1.1" }
                val path = fullPath.substringBefore('?')
                val queryParams = parseQueryParams(fullPath.substringAfter('?', ""))

                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        headers[line.substring(0, idx).trim().lowercase(Locale.US)] =
                            line.substring(idx + 1).trim()
                    }
                }

                val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
                val bodyBytes = if (contentLength > 0 && contentLength <= 24 * 1024 * 1024) {
                    readExactBytes(input, contentLength)
                } else {
                    ByteArray(0)
                }

                val cseq = headers["cseq"]
                val isRtsp = protocolVersion.startsWith("RTSP", ignoreCase = true)

                when {
                    // Detect iOS Control Center Screen Mirroring FairPlay / HAP encrypted handshake
                    path == "/fp-setup" || path == "/pair-setup" || path == "/pair-verify" ||
                        path == "/stream" || method == "ANNOUNCE" || method == "SETUP" || method == "RECORD" -> {
                        safeLog("Screen Mirroring / FairPlay handshake detected from $remoteHost: $method $path")
                        CastSessionCoordinator.notifyMirroringEncryptedAttempt(remoteHost)
                        if (isRtsp) {
                            writeRtspResponse(output, "501 Not Implemented", cseq)
                        } else {
                            writeHttpResponse(
                                output,
                                "501 Not Implemented",
                                "text/plain",
                                ByteArray(0),
                                closeConnection = true
                            )
                        }
                        break
                    }

                    method == "GET" && (path == "/server-info" || path == "/info") -> {
                        val xml = buildServerInfoPlist()
                        writeHttpResponse(output, "200 OK", "text/x-apple-plist+xml", xml.toByteArray())
                    }

                    method == "POST" && path == "/play" -> {
                        handleAirPlayPlay(bodyBytes, remoteHost)
                        writeHttpResponse(output, "200 OK", "text/plain", ByteArray(0))
                    }

                    method == "POST" && path == "/scrub" -> {
                        val posSeconds = queryParams["position"]?.toDoubleOrNull()
                        if (posSeconds != null && posSeconds >= 0) {
                            CastSessionCoordinator.dispatchCommand(
                                CastCommand.SeekTo((posSeconds * 1000.0).toLong())
                            )
                        }
                        writeHttpResponse(output, "200 OK", "text/plain", ByteArray(0))
                    }

                    method == "GET" && path == "/scrub" -> {
                        val state = CastSessionCoordinator.playbackState.value
                        val dur = state.durationMs / 1000.0
                        val pos = state.positionMs / 1000.0
                        val body = String.format(Locale.US, "duration: %.6f\nposition: %.6f\n", dur, pos)
                        writeHttpResponse(output, "200 OK", "text/parameters", body.toByteArray())
                    }

                    method == "POST" && path == "/rate" -> {
                        val rate = queryParams["value"]?.toDoubleOrNull() ?: 1.0
                        CastSessionCoordinator.dispatchCommand(
                            if (rate <= 0.01) CastCommand.Pause else CastCommand.Resume
                        )
                        writeHttpResponse(output, "200 OK", "text/plain", ByteArray(0))
                    }

                    method == "POST" && path == "/stop" -> {
                        CastSessionCoordinator.dispatchCommand(CastCommand.Stop)
                        writeHttpResponse(output, "200 OK", "text/plain", ByteArray(0))
                    }

                    method == "PUT" && path == "/photo" -> {
                        if (bodyBytes.isNotEmpty()) {
                            val photoFile = savePhotoToCache(bodyBytes)
                            CastSessionCoordinator.dispatchCommand(
                                CastCommand.ShowPhoto(
                                    filePath = photoFile.absolutePath,
                                    title = "iPhone 相册投屏",
                                    protocol = CastProtocol.AIRPLAY,
                                    senderName = remoteHost
                                )
                            )
                        }
                        writeHttpResponse(output, "200 OK", "text/plain", ByteArray(0))
                    }

                    method == "GET" && path == "/playback-info" -> {
                        val plist = buildPlaybackInfoPlist()
                        writeHttpResponse(output, "200 OK", "text/x-apple-plist+xml", plist.toByteArray())
                    }

                    method == "POST" && path == "/reverse" -> {
                        val response = "HTTP/1.1 101 Switching Protocols\r\n" +
                            "Upgrade: PTTH/1.0\r\n" +
                            "Connection: Upgrade\r\n\r\n"
                        output.write(response.toByteArray())
                        output.flush()
                    }

                    method == "OPTIONS" -> {
                        if (isRtsp) {
                            writeRtspResponse(
                                output,
                                "200 OK",
                                cseq,
                                extraHeaders = "Public: ANNOUNCE, SETUP, RECORD, PAUSE, FLUSH, TEARDOWN, OPTIONS, GET_PARAMETER, SET_PARAMETER\r\n"
                            )
                        } else {
                            writeHttpResponse(output, "200 OK", "text/plain", ByteArray(0))
                        }
                    }

                    else -> {
                        if (isRtsp) {
                            writeRtspResponse(output, "200 OK", cseq)
                        } else {
                            writeHttpResponse(output, "200 OK", "text/plain", ByteArray(0))
                        }
                    }
                }

                if (headers["connection"]?.equals("close", ignoreCase = true) == true) {
                    break
                }
            }
        } catch (_: Throwable) {
            // Client closed connection normally
        } finally {
            try {
                socket.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun handleAirPlayPlay(bodyBytes: ByteArray, senderHost: String) {
        val text = String(bodyBytes, StandardCharsets.UTF_8)
        var mediaUrl: String? = null
        var startPosFraction = 0f

        // 1. Parse text/parameters format
        text.lines().forEach { line ->
            val trimmed = line.trim()
            if (trimmed.startsWith("Content-Location:", ignoreCase = true)) {
                mediaUrl = trimmed.substringAfter(':').trim()
            } else if (trimmed.startsWith("Start-Position:", ignoreCase = true)) {
                startPosFraction = trimmed.substringAfter(':').trim().toFloatOrNull() ?: 0f
            }
        }

        // 2. Fallback: XML plist or binary plist (bplist00) clean ASCII URL extraction
        if (mediaUrl.isNullOrBlank()) {
            mediaUrl = extractAsciiHttpUrl(bodyBytes)
        }

        val resolvedUrl = mediaUrl?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
        if (resolvedUrl != null) {
            val title = resolvedUrl.substringAfterLast('/').substringBefore('?')
                .let { raw ->
                    try {
                        URLDecoder.decode(raw, "UTF-8")
                    } catch (_: Throwable) {
                        raw
                    }
                }
                .ifBlank { "AirPlay 影音流" }

            val mediaType = CastSessionCoordinator.inferMediaType(resolvedUrl)
            CastSessionCoordinator.dispatchCommand(
                CastCommand.PlayMedia(
                    url = resolvedUrl,
                    title = title,
                    mediaType = mediaType,
                    protocol = CastProtocol.AIRPLAY,
                    senderName = senderHost,
                    startPositionFraction = startPosFraction
                )
            )
        }
    }

    private fun savePhotoToCache(bytes: ByteArray): File {
        val dir = File(cacheDir, "airplay_photos").apply { mkdirs() }
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(3)?.forEach { it.delete() }
        val file = File(dir, "photo_${System.currentTimeMillis()}.jpg")
        FileOutputStream(file).use { it.write(bytes) }
        return file
    }

    private fun buildServerInfoPlist(): String {
        return """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>deviceid</key>
    <string>$deviceId</string>
    <key>features</key>
    <integer>119</integer>
    <key>model</key>
    <string>AppleTV3,2</string>
    <key>protovers</key>
    <string>1.0</string>
    <key>srcvers</key>
    <string>220.68</string>
    <key>vv</key>
    <integer>2</integer>
</dict>
</plist>
"""
    }

    private fun buildPlaybackInfoPlist(): String {
        val state = CastSessionCoordinator.playbackState.value
        val duration = (state.durationMs / 1000.0).coerceAtLeast(0.0)
        val position = (state.positionMs / 1000.0).coerceAtLeast(0.0)
        val rate = if (state.isPlaying) 1.0 else 0.0
        val ready = if (state.isActive) "<true/>" else "<false/>"
        return String.format(
            Locale.US,
            """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>duration</key>
    <real>%.3f</real>
    <key>loadedTimeRanges</key>
    <array>
        <dict>
            <key>duration</key>
            <real>%.3f</real>
            <key>start</key>
            <real>0.0</real>
        </dict>
    </array>
    <key>playbackBufferEmpty</key>
    <false/>
    <key>playbackBufferFull</key>
    <true/>
    <key>playbackLikelyToKeepUp</key>
    <true/>
    <key>position</key>
    <real>%.3f</real>
    <key>rate</key>
    <real>%.1f</real>
    <key>readyToPlay</key>
    %s
</dict>
</plist>
""",
            duration,
            duration,
            position,
            rate,
            ready
        )
    }

    private fun writeHttpResponse(
        output: OutputStream,
        status: String,
        contentType: String,
        body: ByteArray,
        closeConnection: Boolean = false
    ) {
        val header = buildString {
            append("HTTP/1.1 ").append(status).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append("Server: AirTunes/220.68\r\n")
            if (closeConnection) append("Connection: close\r\n")
            append("\r\n")
        }
        output.write(header.toByteArray(StandardCharsets.UTF_8))
        if (body.isNotEmpty()) output.write(body)
        output.flush()
    }

    private fun safeLog(message: String) {
        try {
            Log.i(TAG, message)
        } catch (_: Throwable) {
        }
    }

    private fun writeRtspResponse(
        output: OutputStream,
        status: String,
        cseq: String?,
        extraHeaders: String = ""
    ) {
        val header = buildString {
            append("RTSP/1.0 ").append(status).append("\r\n")
            if (cseq != null) append("CSeq: ").append(cseq).append("\r\n")
            append("Server: AirTunes/220.68\r\n")
            append(extraHeaders)
            append("\r\n")
        }
        output.write(header.toByteArray(StandardCharsets.UTF_8))
        output.flush()
    }

    private fun readLine(input: BufferedInputStream): String? {
        val out = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (out.size() == 0) null else out.toString("UTF-8")
            }
            if (b == '\n'.code) {
                val bytes = out.toByteArray()
                val len = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, StandardCharsets.UTF_8)
            }
            out.write(b)
            prev = b
        }
    }

    private fun readExactBytes(input: BufferedInputStream, length: Int): ByteArray {
        val result = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(result, offset, length - offset)
            if (read == -1) break
            offset += read
        }
        return if (offset == length) result else result.copyOf(offset)
    }

    private fun extractAsciiHttpUrl(bytes: ByteArray): String? {
        val ascii = StringBuilder(bytes.size)
        for (b in bytes) {
            val code = b.toInt() and 0xFF
            if (code in 0x21..0x7E && code != '<'.code && code != '>'.code &&
                code != '"'.code && code != '\''.code
            ) {
                ascii.append(code.toChar())
            } else {
                ascii.append(' ')
            }
        }
        return Regex("https?://\\S+").find(ascii.toString())?.value
    }

    private fun truncateUtf8(input: String, maxBytes: Int): String {
        val sb = StringBuilder()
        var used = 0
        for (ch in input) {
            val len = ch.toString().toByteArray(StandardCharsets.UTF_8).size
            if (used + len > maxBytes) break
            sb.append(ch)
            used += len
        }
        return sb.toString().ifBlank { "AirBridgeTV" }
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        return query.split("&").mapNotNull { pair ->
            val parts = pair.split("=", limit = 2)
            if (parts.size == 2) parts[0] to parts[1] else null
        }.toMap()
    }
}
