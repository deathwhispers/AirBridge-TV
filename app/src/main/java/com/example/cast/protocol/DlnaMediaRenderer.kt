package com.example.cast.protocol

import android.content.Context
import android.util.Log
import com.example.cast.CastSessionCoordinator
import com.example.cast.model.CastCommand
import com.example.cast.model.CastProtocol
import com.example.cast.model.ProtocolStatus
import com.example.cast.util.NetworkUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Pure-Kotlin DLNA / UPnP MediaRenderer (SSDP UDP 239.255.255.250:1900 + SOAP AVTransport/RenderingControl).
 * Allows iOS video apps (Bilibili, iQIYI, Tencent Video, Youku, Infuse, etc.) to push 4K/8K streams directly.
 */
class DlnaMediaRenderer(
    private val scope: CoroutineScope,
    deviceUuid: String
) {
    constructor(context: Context, scope: CoroutineScope) : this(
        scope = scope,
        deviceUuid = NetworkUtils.getStableDeviceUuid(context)
    )

    companion object {
        private const val TAG = "DlnaMediaRenderer"
        private const val SSDP_ADDR = "239.255.255.250"
        private const val SSDP_PORT = 1900
        private const val PREFERRED_HTTP_PORT = 8088
    }

    private val udn: String = "uuid:$deviceUuid"
    private var httpServer: ServerSocket? = null
    private var multicastSocket: MulticastSocket? = null
    private var httpJob: Job? = null
    private var ssdpJob: Job? = null
    private var notifyJob: Job? = null

    @Volatile
    private var currentUri: String = ""

    @Volatile
    private var currentMetadata: String = ""

    @Volatile
    private var currentDeviceName: String = "华为智慧屏 · AirBridge"

    @Volatile
    private var currentIp: String = ""

    @Volatile
    private var activeHttpPort: Int = PREFERRED_HTTP_PORT

    fun start(deviceName: String, localIp: String) {
        stop()
        currentDeviceName = deviceName
        currentIp = localIp
        CastSessionCoordinator.updateDlnaStatus(ProtocolStatus.STARTING)

        httpJob = scope.launch(Dispatchers.IO) {
            try {
                val server = openHttpServer()
                httpServer = server
                activeHttpPort = server.localPort
                CastSessionCoordinator.updateDlnaStatus(ProtocolStatus.READY, activeHttpPort)
                startSsdpResponder()

                while (isActive && !server.isClosed) {
                    val client = try {
                        server.accept()
                    } catch (_: Throwable) {
                        break
                    }
                    launch(Dispatchers.IO) {
                        handleHttpClient(client)
                    }
                }
            } catch (t: Throwable) {
                Log.e(TAG, "DLNA HTTP server error", t)
                CastSessionCoordinator.updateDlnaStatus(ProtocolStatus.ERROR)
            }
        }
    }

    fun stop() {
        notifyJob?.cancel()
        notifyJob = null
        ssdpJob?.cancel()
        ssdpJob = null
        httpJob?.cancel()
        httpJob = null
        try {
            multicastSocket?.close()
        } catch (_: Throwable) {
        }
        multicastSocket = null
        try {
            httpServer?.close()
        } catch (_: Throwable) {
        }
        httpServer = null
    }

    private fun openHttpServer(): ServerSocket {
        return try {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(PREFERRED_HTTP_PORT))
            }
        } catch (_: Throwable) {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(0))
            }
        }
    }

    private fun startSsdpResponder() {
        val group = InetAddress.getByName(SSDP_ADDR)

        ssdpJob = scope.launch(Dispatchers.IO) {
            try {
                val socket = MulticastSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(SSDP_PORT))
                    val lanIface = findLanNetworkInterface()
                    if (lanIface != null) {
                        joinGroup(InetSocketAddress(group, SSDP_PORT), lanIface)
                    } else {
                        @Suppress("DEPRECATION")
                        joinGroup(group)
                    }
                }
                multicastSocket = socket

                val buffer = ByteArray(4096)
                while (isActive && !socket.isClosed) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                    } catch (_: Throwable) {
                        break
                    }
                    val message = String(packet.data, 0, packet.length, StandardCharsets.UTF_8)
                    if (message.startsWith("M-SEARCH", ignoreCase = true)) {
                        val st = extractHeader(message, "ST") ?: continue
                        if (matchesSearchTarget(st)) {
                            sendMSearchResponses(socket, packet.address, packet.port, st)
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "SSDP multicast bind busy or stopped: ${t.message}")
            }
        }

        notifyJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                try {
                    if (currentIp.isNotBlank()) {
                        val existing = multicastSocket
                        if (existing != null && !existing.isClosed) {
                            sendAllAlivePackets(existing, group)
                        } else {
                            // Fallback ephemeral socket if HarmonyOS system service exclusively holds UDP 1900
                            java.net.DatagramSocket().use { fallback ->
                                sendAllAlivePackets(fallback, group)
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
                delay(20_000)
            }
        }
    }

    private fun sendAllAlivePackets(socket: java.net.DatagramSocket, group: InetAddress) {
        for (nt in advertisedTargets()) {
            val notify = buildNotifyPacket(nt)
            val bytes = notify.toByteArray(StandardCharsets.UTF_8)
            socket.send(DatagramPacket(bytes, bytes.size, group, SSDP_PORT))
        }
    }

    private fun findLanNetworkInterface(): java.net.NetworkInterface? {
        return try {
            java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces())
                .firstOrNull { iface ->
                    iface.isUp && !iface.isLoopback && iface.supportsMulticast() &&
                        java.util.Collections.list(iface.inetAddresses).any { it.hostAddress == currentIp }
                }
        } catch (_: Throwable) {
            null
        }
    }

    private fun advertisedTargets(): List<String> = listOf(
        "upnp:rootdevice",
        udn,
        "urn:schemas-upnp-org:device:MediaRenderer:1",
        "urn:schemas-upnp-org:service:AVTransport:1",
        "urn:schemas-upnp-org:service:RenderingControl:1"
    )

    private fun matchesSearchTarget(st: String): Boolean {
        return st.equals("ssdp:all", ignoreCase = true) ||
            advertisedTargets().any { it.equals(st, ignoreCase = true) }
    }

    private fun sendMSearchResponses(
        socket: MulticastSocket,
        address: InetAddress,
        port: Int,
        st: String
    ) {
        val targets = if (st.equals("ssdp:all", ignoreCase = true)) advertisedTargets() else listOf(st)
        for (target in targets) {
            val usn = if (target == udn) udn else "$udn::$target"
            val response = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("CACHE-CONTROL: max-age=1800\r\n")
                append("EXT:\r\n")
                append("LOCATION: http://$currentIp:$activeHttpPort/dlna/device.xml\r\n")
                append("SERVER: Android/14 UPnP/1.1 AirBridgeTV/1.0\r\n")
                append("ST: $target\r\n")
                append("USN: $usn\r\n")
                append("\r\n")
            }
            val data = response.toByteArray(StandardCharsets.UTF_8)
            try {
                socket.send(DatagramPacket(data, data.size, address, port))
            } catch (_: Throwable) {
            }
        }
    }

    private fun buildNotifyPacket(nt: String): String {
        val usn = if (nt == udn) udn else "$udn::$nt"
        return buildString {
            append("NOTIFY * HTTP/1.1\r\n")
            append("HOST: $SSDP_ADDR:$SSDP_PORT\r\n")
            append("CACHE-CONTROL: max-age=1800\r\n")
            append("LOCATION: http://$currentIp:$activeHttpPort/dlna/device.xml\r\n")
            append("NT: $nt\r\n")
            append("NTS: ssdp:alive\r\n")
            append("SERVER: Android/14 UPnP/1.1 AirBridgeTV/1.0\r\n")
            append("USN: $usn\r\n")
            append("\r\n")
        }
    }

    private fun handleHttpClient(socket: Socket) {
        val remoteHost = socket.inetAddress?.hostAddress ?: "DLNA"
        try {
            socket.tcpNoDelay = true
            socket.soTimeout = 15_000
            val input = BufferedInputStream(socket.getInputStream())
            val output = socket.getOutputStream()

            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase(Locale.US)
            val path = parts[1].substringBefore('?')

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
            val body = if (contentLength in 1..(2 * 1024 * 1024)) {
                String(readExactBytes(input, contentLength), StandardCharsets.UTF_8)
            } else {
                ""
            }

            when {
                method == "GET" && path == "/dlna/device.xml" -> {
                    writeXml(output, buildDeviceDescriptionXml())
                }
                method == "GET" && path == "/dlna/avtransport.xml" -> {
                    writeXml(output, AVTRANSPORT_SCPD_XML)
                }
                method == "GET" && path == "/dlna/renderingcontrol.xml" -> {
                    writeXml(output, RENDERING_CONTROL_SCPD_XML)
                }
                method == "POST" && path == "/dlna/avtransport/control" -> {
                    val soapAction = headers["soapaction"]?.trim('"')?.substringAfter('#').orEmpty()
                    val reply = handleAvTransportAction(soapAction, body, remoteHost)
                    writeXml(output, reply)
                }
                method == "POST" && path == "/dlna/renderingcontrol/control" -> {
                    val soapAction = headers["soapaction"]?.trim('"')?.substringAfter('#').orEmpty()
                    val reply = handleRenderingControlAction(soapAction, body)
                    writeXml(output, reply)
                }
                method == "SUBSCRIBE" -> {
                    val resp = "HTTP/1.1 200 OK\r\n" +
                        "SID: uuid:${System.currentTimeMillis()}\r\n" +
                        "TIMEOUT: Second-1800\r\n" +
                        "Content-Length: 0\r\n\r\n"
                    output.write(resp.toByteArray())
                    output.flush()
                }
                else -> {
                    val resp = "HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n"
                    output.write(resp.toByteArray())
                    output.flush()
                }
            }
        } catch (_: Throwable) {
        } finally {
            try {
                socket.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun handleAvTransportAction(action: String, body: String, senderHost: String): String {
        val state = CastSessionCoordinator.playbackState.value
        val ns = "urn:schemas-upnp-org:service:AVTransport:1"
        return when (action) {
            "SetAVTransportURI" -> {
                val uri = unescapeXml(extractTagValue(body, "CurrentURI").orEmpty()).trim()
                val metadata = unescapeXml(extractTagValue(body, "CurrentURIMetaData").orEmpty())
                if (uri.isNotBlank()) {
                    currentUri = uri
                    currentMetadata = metadata
                    val title = extractTagValue(metadata, "dc:title")?.takeIf { it.isNotBlank() }
                        ?: extractTagValue(metadata, "title")?.takeIf { it.isNotBlank() }
                        ?: uri.substringAfterLast('/').substringBefore('?').ifBlank { "DLNA 高清投屏" }
                    val mediaType = CastSessionCoordinator.inferMediaType(uri)
                    CastSessionCoordinator.dispatchCommand(
                        CastCommand.PlayMedia(
                            url = uri,
                            title = title,
                            mediaType = mediaType,
                            protocol = CastProtocol.DLNA,
                            senderName = senderHost
                        )
                    )
                }
                wrapSoap(ns, "SetAVTransportURIResponse", "")
            }

            "Play" -> {
                CastSessionCoordinator.dispatchCommand(CastCommand.Resume)
                wrapSoap(ns, "PlayResponse", "")
            }

            "Pause" -> {
                CastSessionCoordinator.dispatchCommand(CastCommand.Pause)
                wrapSoap(ns, "PauseResponse", "")
            }

            "Stop" -> {
                CastSessionCoordinator.dispatchCommand(CastCommand.Stop)
                wrapSoap(ns, "StopResponse", "")
            }

            "Seek" -> {
                val target = extractTagValue(body, "Target").orEmpty()
                val seekMs = parseUpnpTimeToMs(target)
                if (seekMs != null) {
                    CastSessionCoordinator.dispatchCommand(CastCommand.SeekTo(seekMs))
                }
                wrapSoap(ns, "SeekResponse", "")
            }

            "GetTransportInfo" -> {
                val transportState = when {
                    !state.isActive -> "STOPPED"
                    state.isBuffering -> "TRANSITIONING"
                    state.isPlaying -> "PLAYING"
                    else -> "PAUSED_PLAYBACK"
                }
                wrapSoap(
                    ns,
                    "GetTransportInfoResponse",
                    "<CurrentTransportState>$transportState</CurrentTransportState>" +
                        "<CurrentTransportStatus>OK</CurrentTransportStatus>" +
                        "<CurrentSpeed>1</CurrentSpeed>"
                )
            }

            "GetPositionInfo" -> {
                val durStr = formatMsToUpnpTime(state.durationMs)
                val relStr = formatMsToUpnpTime(state.positionMs)
                wrapSoap(
                    ns,
                    "GetPositionInfoResponse",
                    "<Track>1</Track>" +
                        "<TrackDuration>$durStr</TrackDuration>" +
                        "<TrackMetaData>${escapeXml(currentMetadata)}</TrackMetaData>" +
                        "<TrackURI>${escapeXml(currentUri)}</TrackURI>" +
                        "<RelTime>$relStr</RelTime>" +
                        "<AbsTime>$relStr</AbsTime>" +
                        "<RelCount>2147483647</RelCount>" +
                        "<AbsCount>2147483647</AbsCount>"
                )
            }

            "GetMediaInfo" -> {
                val durStr = formatMsToUpnpTime(state.durationMs)
                wrapSoap(
                    ns,
                    "GetMediaInfoResponse",
                    "<NrTracks>1</NrTracks>" +
                        "<MediaDuration>$durStr</MediaDuration>" +
                        "<CurrentURI>${escapeXml(currentUri)}</CurrentURI>" +
                        "<CurrentURIMetaData>${escapeXml(currentMetadata)}</CurrentURIMetaData>" +
                        "<NextURI></NextURI><NextURIMetaData></NextURIMetaData>" +
                        "<PlayMedium>NETWORK</PlayMedium><RecordMedium>NOT_IMPLEMENTED</RecordMedium>" +
                        "<WriteStatus>NOT_IMPLEMENTED</WriteStatus>"
                )
            }

            else -> wrapSoap(ns, "${action}Response", "")
        }
    }

    private fun handleRenderingControlAction(action: String, body: String): String {
        val state = CastSessionCoordinator.playbackState.value
        val ns = "urn:schemas-upnp-org:service:RenderingControl:1"
        return when (action) {
            "GetVolume" -> wrapSoap(ns, "GetVolumeResponse", "<CurrentVolume>${state.volumePercent}</CurrentVolume>")
            "SetVolume" -> {
                val vol = extractTagValue(body, "DesiredVolume")?.toIntOrNull()?.coerceIn(0, 100)
                if (vol != null) {
                    CastSessionCoordinator.dispatchCommand(CastCommand.SetVolume(vol))
                }
                wrapSoap(ns, "SetVolumeResponse", "")
            }
            "GetMute" -> wrapSoap(ns, "GetMuteResponse", "<CurrentMute>${if (state.isMuted) 1 else 0}</CurrentMute>")
            "SetMute" -> {
                val desired = extractTagValue(body, "DesiredMute")
                val muted = desired == "1" || desired.equals("true", ignoreCase = true)
                CastSessionCoordinator.dispatchCommand(CastCommand.SetMute(muted))
                wrapSoap(ns, "SetMuteResponse", "")
            }
            else -> wrapSoap(ns, "${action}Response", "")
        }
    }

    private fun wrapSoap(namespace: String, responseTag: String, innerXml: String): String {
        return """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body>
    <u:$responseTag xmlns:u="$namespace">$innerXml</u:$responseTag>
  </s:Body>
</s:Envelope>"""
    }

    private fun buildDeviceDescriptionXml(): String {
        val safeName = escapeXml(currentDeviceName)
        return """<?xml version="1.0" encoding="utf-8"?>
<root xmlns="urn:schemas-upnp-org:device-1-0" xmlns:dlna="urn:schemas-dlna-org:device-1-0">
  <specVersion><major>1</major><minor>0</minor></specVersion>
  <device>
    <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
    <friendlyName>$safeName</friendlyName>
    <manufacturer>AirBridge TV</manufacturer>
    <modelName>AirBridge 4K/8K Renderer</modelName>
    <modelNumber>1.0</modelNumber>
    <UDN>$udn</UDN>
    <dlna:X_DLNADOC>DMR-1.50</dlna:X_DLNADOC>
    <serviceList>
      <service>
        <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
        <serviceId>urn:upnp-org:serviceId:AVTransport</serviceId>
        <SCPDURL>/dlna/avtransport.xml</SCPDURL>
        <controlURL>/dlna/avtransport/control</controlURL>
        <eventSubURL>/dlna/avtransport/event</eventSubURL>
      </service>
      <service>
        <serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
        <serviceId>urn:upnp-org:serviceId:RenderingControl</serviceId>
        <SCPDURL>/dlna/renderingcontrol.xml</SCPDURL>
        <controlURL>/dlna/renderingcontrol/control</controlURL>
        <eventSubURL>/dlna/renderingcontrol/event</eventSubURL>
      </service>
    </serviceList>
  </device>
</root>"""
    }

    private fun writeXml(output: OutputStream, xml: String) {
        val bytes = xml.toByteArray(StandardCharsets.UTF_8)
        val header = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: text/xml; charset=\"utf-8\"\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "EXT:\r\n" +
            "Connection: close\r\n\r\n"
        output.write(header.toByteArray(StandardCharsets.UTF_8))
        output.write(bytes)
        output.flush()
    }

    private fun extractHeader(message: String, headerName: String): String? {
        return message.lines()
            .firstOrNull { it.startsWith("$headerName:", ignoreCase = true) }
            ?.substringAfter(':')
            ?.trim()
    }

    private fun extractTagValue(xml: String, tagName: String): String? {
        val pattern = Regex("<(?:[a-zA-Z0-9_-]+:)?${Regex.escape(tagName)}[^>]*>([\\s\\S]*?)</(?:[a-zA-Z0-9_-]+:)?${Regex.escape(tagName)}>")
        return pattern.find(xml)?.groupValues?.getOrNull(1)
    }

    private fun escapeXml(input: String): String {
        return input.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }

    private fun unescapeXml(input: String): String {
        return input.replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
    }

    private fun formatMsToUpnpTime(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L) / 1000L)
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    }

    private fun parseUpnpTimeToMs(timeStr: String): Long? {
        val parts = timeStr.trim().split(":")
        if (parts.size != 3) return null
        val h = parts[0].toLongOrNull() ?: return null
        val m = parts[1].toLongOrNull() ?: return null
        val s = parts[2].substringBefore('.').toLongOrNull() ?: return null
        return ((h * 3600) + (m * 60) + s) * 1000L
    }

    private fun readLine(input: BufferedInputStream): String? {
        val out = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) return if (out.size() == 0) null else out.toString("UTF-8")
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

    private val AVTRANSPORT_SCPD_XML = """<?xml version="1.0" encoding="utf-8"?>
<scpd xmlns="urn:schemas-upnp-org:service-1-0">
  <specVersion><major>1</major><minor>0</minor></specVersion>
  <actionList>
    <action><name>SetAVTransportURI</name></action>
    <action><name>Play</name></action>
    <action><name>Pause</name></action>
    <action><name>Stop</name></action>
    <action><name>Seek</name></action>
    <action><name>GetTransportInfo</name></action>
    <action><name>GetPositionInfo</name></action>
    <action><name>GetMediaInfo</name></action>
  </actionList>
</scpd>"""

    private val RENDERING_CONTROL_SCPD_XML = """<?xml version="1.0" encoding="utf-8"?>
<scpd xmlns="urn:schemas-upnp-org:service-1-0">
  <specVersion><major>1</major><minor>0</minor></specVersion>
  <actionList>
    <action><name>GetVolume</name></action>
    <action><name>SetVolume</name></action>
    <action><name>GetMute</name></action>
    <action><name>SetMute</name></action>
  </actionList>
</scpd>"""
}
