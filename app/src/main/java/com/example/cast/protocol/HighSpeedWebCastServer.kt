package com.example.cast.protocol

import android.content.Context
import android.util.Log
import com.example.cast.CastSessionCoordinator
import com.example.cast.model.CastCommand
import com.example.cast.model.CastMediaType
import com.example.cast.model.CastProtocol
import com.example.cast.model.ProtocolStatus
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
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * High-speed zero-transcode HTTP/1.1 server for 4K/8K iPhone Safari direct casting & remote control.
 * Tuned with 2MB TCP socket buffers, TCP_NODELAY, 256KB streaming I/O chunks, live MB/s metering,
 * and full HTTP Range (206 Partial Content) byte-serving for instant 4K/8K scrubbing.
 */
class HighSpeedWebCastServer(
    private val cacheDir: File,
    private val scope: CoroutineScope
) {
    constructor(context: Context, scope: CoroutineScope) : this(
        cacheDir = context.cacheDir,
        scope = scope
    )
    companion object {
        private const val TAG = "HighSpeedWebCast"
        private const val PREFERRED_PORT = 8080
        private const val SOCKET_BUFFER_BYTES = 2 * 1024 * 1024
        private const val STREAM_CHUNK_BYTES = 256 * 1024
    }

    private val mediaRegistry = ConcurrentHashMap<String, CachedMedia>()
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    @Volatile
    private var activePort: Int = PREFERRED_PORT

    @Volatile
    private var localIp: String = ""

    data class CachedMedia(
        val id: String,
        val file: File,
        val displayName: String,
        val mimeType: String
    )

    fun start(ipAddress: String) {
        stop()
        localIp = ipAddress
        CastSessionCoordinator.updateWebCastStatus(ProtocolStatus.STARTING)

        acceptJob = scope.launch(Dispatchers.IO) {
            try {
                val server = openServerSocket()
                serverSocket = server
                activePort = server.localPort
                CastSessionCoordinator.updateWebCastStatus(ProtocolStatus.READY, activePort)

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
                Log.e(TAG, "WebCast server error", t)
                CastSessionCoordinator.updateWebCastStatus(ProtocolStatus.ERROR)
            }
        }
    }

    fun stop() {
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

    private fun handleClient(socket: Socket) {
        val remoteHost = socket.inetAddress?.hostAddress ?: "iPhone"
        try {
            socket.tcpNoDelay = true
            socket.receiveBufferSize = SOCKET_BUFFER_BYTES
            socket.sendBufferSize = SOCKET_BUFFER_BYTES
            socket.soTimeout = 120_000

            val input = BufferedInputStream(socket.getInputStream(), STREAM_CHUNK_BYTES)
            val output = socket.getOutputStream()

            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase(Locale.US)
            val fullTarget = parts[1]
            val path = fullTarget.substringBefore('?')
            val query = parseQuery(fullTarget.substringAfter('?', ""))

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

            if (headers["expect"]?.equals("100-continue", ignoreCase = true) == true) {
                output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(StandardCharsets.UTF_8))
                output.flush()
            }

            when {
                method == "GET" && (path == "/" || path == "/index.html") -> {
                    val html = buildSafariWebAppHtml()
                    writeResponse(output, "200 OK", "text/html; charset=utf-8", html.toByteArray())
                }

                method == "GET" && path == "/api/status" -> {
                    val json = buildStatusJson()
                    writeResponse(output, "200 OK", "application/json; charset=utf-8", json.toByteArray())
                }

                method == "POST" && path == "/api/upload" -> {
                    handleHighSpeedUpload(input, output, headers, query, remoteHost)
                }

                method == "POST" && path == "/api/cast-url" -> {
                    val len = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 128 * 1024) ?: 0
                    val body = String(readExactBytes(input, len), StandardCharsets.UTF_8)
                    handleCastUrl(body, output, remoteHost)
                }

                method == "POST" && path == "/api/control" -> {
                    val len = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 64 * 1024) ?: 0
                    val body = String(readExactBytes(input, len), StandardCharsets.UTF_8)
                    handleRemoteControl(body, output)
                }

                (method == "GET" || method == "HEAD") && path.startsWith("/media/") -> {
                    val id = path.removePrefix("/media/")
                    serveMediaWithRange(id, headers["range"], method == "HEAD", output)
                }

                else -> {
                    writeResponse(output, "404 Not Found", "text/plain", "Not Found".toByteArray())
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

    private fun handleHighSpeedUpload(
        input: BufferedInputStream,
        output: OutputStream,
        headers: Map<String, String>,
        query: Map<String, String>,
        remoteHost: String
    ) {
        val contentLength = headers["content-length"]?.toLongOrNull() ?: -1L
        val rawName = query["name"]?.let {
            try {
                URLDecoder.decode(it, "UTF-8")
            } catch (_: Throwable) {
                it
            }
        }?.ifBlank { "iPhone_4K_Media.mp4" } ?: "iPhone_4K_Media.mp4"

        val mimeType = headers["content-type"]?.substringBefore(';')?.trim()
            ?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
            ?: guessMimeType(rawName)

        if (contentLength <= 0L) {
            writeResponse(output, "400 Bad Request", "application/json", """{"ok":false,"error":"Empty file"}""".toByteArray())
            return
        }

        val mediaCacheDir = File(cacheDir, "webcast_media").apply { mkdirs() }
        // Keep only the most recent upload to preserve TV flash storage for large 4K/8K files
        mediaCacheDir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(1)?.forEach { old ->
            old.delete()
        }

        val availableBytes = mediaCacheDir.usableSpace
        if (availableBytes in 1 until (contentLength + 16L * 1024L * 1024L)) {
            val freeMb = availableBytes / (1024 * 1024)
            writeResponse(
                output,
                "507 Insufficient Storage",
                "application/json; charset=utf-8",
                """{"ok":false,"error":"电视剩余缓存空间不足（当前可用 ${freeMb}MB），请改用在线链接或先清理电视存储"}""".toByteArray()
            )
            return
        }

        val mediaId = "m_${System.currentTimeMillis()}"
        val ext = rawName.substringAfterLast('.', "mp4").take(8).filter { it.isLetterOrDigit() }
        val targetFile = File(mediaCacheDir, "$mediaId.$ext")

        val buffer = ByteArray(STREAM_CHUNK_BYTES)
        var totalRead = 0L
        val startNs = System.nanoTime()
        var lastReportNs = startNs
        var bytesSinceLastReport = 0L

        CastSessionCoordinator.updateTransferMetrics(0.0, 0, rawName)

        FileOutputStream(targetFile).use { fos ->
            while (totalRead < contentLength) {
                val toRead = minOf(buffer.size.toLong(), contentLength - totalRead).toInt()
                val n = input.read(buffer, 0, toRead)
                if (n <= 0) break
                fos.write(buffer, 0, n)
                totalRead += n
                bytesSinceLastReport += n

                val nowNs = System.nanoTime()
                val elapsedSec = (nowNs - lastReportNs) / 1_000_000_000.0
                if (elapsedSec >= 0.35) {
                    val mbps = (bytesSinceLastReport / (1024.0 * 1024.0)) / elapsedSec
                    val pct = ((totalRead * 100L) / contentLength).toInt().coerceIn(0, 100)
                    CastSessionCoordinator.updateTransferMetrics(mbps, pct, rawName)
                    lastReportNs = nowNs
                    bytesSinceLastReport = 0L
                }
            }
            fos.flush()
        }

        val totalSec = ((System.nanoTime() - startNs) / 1_000_000_000.0).coerceAtLeast(0.05)
        val avgMBps = (totalRead / (1024.0 * 1024.0)) / totalSec
        CastSessionCoordinator.updateTransferMetrics(avgMBps, null, null)

        val cached = CachedMedia(mediaId, targetFile, rawName, mimeType)
        mediaRegistry[mediaId] = cached

        val mediaType = CastSessionCoordinator.inferMediaType(rawName, mimeType)
        if (mediaType == CastMediaType.PHOTO) {
            CastSessionCoordinator.dispatchCommand(
                CastCommand.ShowPhoto(
                    filePath = targetFile.absolutePath,
                    title = rawName,
                    protocol = CastProtocol.WEB_CAST,
                    senderName = remoteHost
                )
            )
        } else {
            val streamUrl = "http://127.0.0.1:$activePort/media/$mediaId"
            CastSessionCoordinator.dispatchCommand(
                CastCommand.PlayMedia(
                    url = streamUrl,
                    title = rawName,
                    mediaType = mediaType,
                    protocol = CastProtocol.WEB_CAST,
                    senderName = remoteHost
                )
            )
        }

        val speedStr = String.format(Locale.US, "%.1f", avgMBps)
        val respJson = """{"ok":true,"id":"${escapeJson(mediaId)}","speedMBps":"$speedStr"}"""
        writeResponse(output, "200 OK", "application/json; charset=utf-8", respJson.toByteArray())
    }

    private fun handleCastUrl(body: String, output: OutputStream, remoteHost: String) {
        try {
            val url = extractJsonString(body, "url").trim()
            val title = extractJsonString(body, "title").trim().ifBlank {
                url.substringAfterLast('/').substringBefore('?').ifBlank { "在线高清流" }
            }
            if (!url.startsWith("http://") && !url.startsWith("https://")) {
                writeResponse(output, "400 Bad Request", "application/json", """{"ok":false,"error":"请输入有效的 http/https 链接"}""".toByteArray())
                return
            }
            val mediaType = CastSessionCoordinator.inferMediaType(url)
            CastSessionCoordinator.dispatchCommand(
                CastCommand.PlayMedia(
                    url = url,
                    title = title,
                    mediaType = mediaType,
                    protocol = CastProtocol.WEB_CAST,
                    senderName = remoteHost
                )
            )
            writeResponse(output, "200 OK", "application/json", """{"ok":true}""".toByteArray())
        } catch (_: Throwable) {
            writeResponse(output, "400 Bad Request", "application/json", """{"ok":false,"error":"Invalid JSON"}""".toByteArray())
        }
    }

    private fun handleRemoteControl(body: String, output: OutputStream) {
        try {
            when (extractJsonString(body, "action")) {
                "play" -> CastSessionCoordinator.dispatchCommand(CastCommand.Resume)
                "pause" -> CastSessionCoordinator.dispatchCommand(CastCommand.Pause)
                "stop" -> CastSessionCoordinator.dispatchCommand(CastCommand.Stop)
                "seek" -> {
                    val posMs = extractJsonLong(body, "positionMs") ?: -1L
                    if (posMs >= 0L) CastSessionCoordinator.dispatchCommand(CastCommand.SeekTo(posMs))
                }
                "seekBy" -> {
                    val deltaMs = extractJsonLong(body, "deltaMs") ?: 0L
                    CastSessionCoordinator.dispatchCommand(CastCommand.SeekBy(deltaMs))
                }
                "volume" -> {
                    val pct = (extractJsonLong(body, "percent")?.toInt() ?: 50).coerceIn(0, 100)
                    CastSessionCoordinator.dispatchCommand(CastCommand.SetVolume(pct))
                }
                "mute" -> {
                    val muted = extractJsonBoolean(body, "muted") ?: false
                    CastSessionCoordinator.dispatchCommand(CastCommand.SetMute(muted))
                }
            }
            writeResponse(output, "200 OK", "application/json", """{"ok":true}""".toByteArray())
        } catch (_: Throwable) {
            writeResponse(output, "400 Bad Request", "application/json", """{"ok":false}""".toByteArray())
        }
    }

    private fun serveMediaWithRange(
        id: String,
        rangeHeader: String?,
        headOnly: Boolean,
        output: OutputStream
    ) {
        val cached = mediaRegistry[id]
        if (cached == null || !cached.file.exists()) {
            writeResponse(output, "404 Not Found", "text/plain", "Media expired".toByteArray())
            return
        }
        val fileLength = cached.file.length()
        var start = 0L
        var end = fileLength - 1L
        var isPartial = false

        if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
            val spec = rangeHeader.removePrefix("bytes=").substringBefore(',').trim()
            val dash = spec.indexOf('-')
            if (dash >= 0) {
                val startStr = spec.substring(0, dash).trim()
                val endStr = spec.substring(dash + 1).trim()
                start = startStr.toLongOrNull() ?: 0L
                end = endStr.toLongOrNull()?.coerceAtMost(fileLength - 1L) ?: (fileLength - 1L)
                if (start <= end && start < fileLength) {
                    isPartial = true
                }
            }
        }

        val contentLength = (end - start + 1L).coerceAtLeast(0L)
        val statusLine = if (isPartial) "HTTP/1.1 206 Partial Content" else "HTTP/1.1 200 OK"
        val headers = buildString {
            append(statusLine).append("\r\n")
            append("Content-Type: ").append(cached.mimeType).append("\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Content-Length: ").append(contentLength).append("\r\n")
            if (isPartial) {
                append("Content-Range: bytes ").append(start).append("-").append(end)
                    .append("/").append(fileLength).append("\r\n")
            }
            append("Connection: close\r\n\r\n")
        }
        output.write(headers.toByteArray(StandardCharsets.UTF_8))
        if (headOnly) {
            output.flush()
            return
        }

        RandomAccessFile(cached.file, "r").use { raf ->
            raf.seek(start)
            val buffer = ByteArray(STREAM_CHUNK_BYTES)
            var remaining = contentLength
            while (remaining > 0L) {
                val readSize = minOf(buffer.size.toLong(), remaining).toInt()
                val n = raf.read(buffer, 0, readSize)
                if (n <= 0) break
                output.write(buffer, 0, n)
                remaining -= n
            }
        }
        output.flush()
    }

    private fun buildStatusJson(): String {
        val receiver = CastSessionCoordinator.receiverState.value
        val playback = CastSessionCoordinator.playbackState.value
        val speedStr = String.format(Locale.US, "%.1f", receiver.transferSpeedMBps)
        return buildString {
            append("{")
            append("\"deviceName\":\"").append(escapeJson(receiver.deviceName)).append("\",")
            append("\"active\":").append(playback.isActive).append(",")
            append("\"mediaType\":\"").append(playback.mediaType.name).append("\",")
            append("\"title\":\"").append(escapeJson(playback.title)).append("\",")
            append("\"protocol\":\"").append(escapeJson(playback.protocol.displayName)).append("\",")
            append("\"isPlaying\":").append(playback.isPlaying).append(",")
            append("\"isBuffering\":").append(playback.isBuffering).append(",")
            append("\"positionMs\":").append(playback.positionMs).append(",")
            append("\"durationMs\":").append(playback.durationMs).append(",")
            append("\"resolution\":\"").append(escapeJson(playback.resolutionBadge ?: "")).append("\",")
            append("\"volumePercent\":").append(playback.volumePercent).append(",")
            append("\"isMuted\":").append(playback.isMuted).append(",")
            append("\"speedMBps\":\"").append(speedStr).append("\"")
            append("}")
        }
    }

    private fun escapeJson(value: String): String {
        return value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
    }

    private fun extractJsonString(json: String, key: String): String {
        val regex = Regex("\"${Regex.escape(key)}\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
        val raw = regex.find(json)?.groupValues?.getOrNull(1) ?: return ""
        return raw.replace("\\/", "/").replace("\\\"", "\"").replace("\\\\", "\\")
    }

    private fun extractJsonLong(json: String, key: String): Long? {
        val regex = Regex("\"${Regex.escape(key)}\"\\s*:\\s*(-?\\d+)")
        return regex.find(json)?.groupValues?.getOrNull(1)?.toLongOrNull()
    }

    private fun extractJsonBoolean(json: String, key: String): Boolean? {
        val regex = Regex("\"${Regex.escape(key)}\"\\s*:\\s*(true|false)", RegexOption.IGNORE_CASE)
        return regex.find(json)?.groupValues?.getOrNull(1)?.toBooleanStrictOrNull()
    }

    private fun guessMimeType(name: String): String {
        val lower = name.lowercase(Locale.US)
        return when {
            lower.endsWith(".mp4") || lower.endsWith(".m4v") -> "video/mp4"
            lower.endsWith(".mov") -> "video/quicktime"
            lower.endsWith(".mkv") -> "video/x-matroska"
            lower.endsWith(".m3u8") -> "application/vnd.apple.mpegurl"
            lower.endsWith(".ts") -> "video/mp2t"
            lower.endsWith(".mp3") -> "audio/mpeg"
            lower.endsWith(".flac") -> "audio/flac"
            lower.endsWith(".m4a") || lower.endsWith(".aac") -> "audio/mp4"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".webp") -> "image/webp"
            else -> "video/mp4"
        }
    }

    private fun writeResponse(output: OutputStream, status: String, contentType: String, body: ByteArray) {
        val header = "HTTP/1.1 $status\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Cache-Control: no-store\r\n" +
            "Connection: close\r\n\r\n"
        output.write(header.toByteArray(StandardCharsets.UTF_8))
        if (body.isNotEmpty()) output.write(body)
        output.flush()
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
            val n = input.read(result, offset, length - offset)
            if (n <= 0) break
            offset += n
        }
        return if (offset == length) result else result.copyOf(offset)
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        return query.split("&").mapNotNull { pair ->
            val p = pair.split("=", limit = 2)
            if (p.size == 2) p[0] to p[1] else null
        }.toMap()
    }

    private fun buildSafariWebAppHtml(): String {
        val tvName = CastSessionCoordinator.receiverState.value.deviceName
        return """<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no"/>
<title>AirBridge TV · 极速 4K/8K 投屏</title>
<style>
  :root{--bg:#090C11;--card:#131923;--line:#263142;--amber:#F5A623;--cyan:#38BDF8;--ok:#34D399;--txt:#F4F6FA;--mut:#94A3B8;}
  *{box-sizing:border-box;font-family:-apple-system,BlinkMacSystemFont,"SF Pro Display","PingFang SC",sans-serif;}
  body{margin:0;background:var(--bg);color:var(--txt);padding:18px 16px 40px;}
  .wrap{max-width:520px;margin:0 auto;}
  .hdr{display:flex;align-items:center;justify-content:space-between;margin-bottom:18px;}
  .brand{font-size:20px;font-weight:700;letter-spacing:-0.3px;}
  .pill{font-size:12px;color:var(--ok);background:#0B2E23;border:1px solid #165B43;padding:4px 10px;border-radius:999px;}
  .card{background:var(--card);border:1px solid var(--line);border-radius:18px;padding:16px;margin-bottom:14px;}
  .title{font-size:14px;font-weight:600;color:var(--mut);margin:0 0 12px;text-transform:uppercase;letter-spacing:0.6px;}
  .drop{display:block;width:100%;text-align:center;padding:24px 14px;border:1.5px dashed var(--amber);border-radius:14px;background:rgba(245,166,35,0.08);color:var(--txt);font-weight:600;cursor:pointer;}
  .drop small{display:block;color:var(--mut);font-weight:400;margin-top:6px;font-size:12px;}
  input[type=file]{display:none;}
  .row{display:flex;gap:8px;}
  .inp{flex:1;background:#0D121B;border:1px solid var(--line);color:var(--txt);border-radius:12px;padding:12px;font-size:14px;outline:none;}
  .inp:focus{border-color:var(--amber);}
  .btn{background:var(--amber);color:#090C11;border:none;border-radius:12px;padding:12px 16px;font-weight:700;font-size:14px;cursor:pointer;}
  .btn2{background:#1B2332;color:var(--txt);border:1px solid var(--line);border-radius:12px;padding:11px 14px;font-weight:600;font-size:14px;cursor:pointer;flex:1;}
  .btnStop{background:#3B1217;color:#F87171;border:1px solid #6E232B;}
  .barWrap{height:8px;background:#1B2332;border-radius:999px;overflow:hidden;margin-top:12px;display:none;}
  .bar{height:100%;width:0;background:linear-gradient(90deg,var(--amber),var(--cyan));transition:width .15s;}
  .stat{font-size:12px;color:var(--cyan);margin-top:8px;font-family:ui-monospace,SFMono-Regular,monospace;}
  .nowTitle{font-size:16px;font-weight:600;margin-bottom:4px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;}
  .meta{font-size:12px;color:var(--mut);margin-bottom:12px;font-family:ui-monospace,SFMono-Regular,monospace;}
  input[type=range]{width:100%;accent-color:var(--amber);margin:10px 0;}
</style>
</head>
<body>
<div class="wrap">
  <div class="hdr">
    <div>
      <div class="brand">AirBridge TV</div>
      <div style="font-size:12px;color:var(--mut);margin-top:2px;">已连接：$tvName</div>
    </div>
    <span class="pill">4K / 8K 零转码</span>
  </div>

  <div class="card">
    <div class="title">1 · 极速直传 iPhone 原画视频 / 音乐 / 照片</div>
    <label class="drop" for="fileInp">
      点击选择 iPhone 相册或文件（支持 4K / 8K 原片）
      <small>局域网高速直传至华为智慧屏硬解播放，不压缩画质</small>
    </label>
    <input id="fileInp" type="file" accept="video/*,audio/*,image/*"/>
    <div id="barWrap" class="barWrap"><div id="bar" class="bar"></div></div>
    <div id="upStat" class="stat"></div>
  </div>

  <div class="card">
    <div class="title">2 · 粘贴在线影音链接直投 (HLS / MP4 / FLAC)</div>
    <div class="row">
      <input id="urlInp" class="inp" type="url" placeholder="https://.../video.m3u8 或 .mp4"/>
      <button class="btn" onclick="castUrl()">投屏</button>
    </div>
    <div id="urlStat" class="stat"></div>
  </div>

  <div class="card">
    <div class="title">3 · 电视实时遥控器</div>
    <div id="nowTitle" class="nowTitle">当前待机中</div>
    <div id="nowMeta" class="meta">00:00 / 00:00</div>
    <input id="seekRange" type="range" min="0" max="1000" value="0" onchange="onSeek(this.value)"/>
    <div class="row" style="margin-top:6px;">
      <button class="btn2" onclick="ctrl('seekBy',{deltaMs:-15000})">-15秒</button>
      <button id="playBtn" class="btn" style="flex:1.4;" onclick="togglePlay()">播放 / 暂停</button>
      <button class="btn2" onclick="ctrl('seekBy',{deltaMs:15000})">+15秒</button>
    </div>
    <div class="row" style="margin-top:10px;align-items:center;">
      <span style="font-size:12px;color:var(--mut);width:48px;">音量</span>
      <input id="volRange" type="range" min="0" max="100" value="50" onchange="ctrl('volume',{percent:Number(this.value)})"/>
      <button class="btn2 btnStop" style="flex:0.6;" onclick="ctrl('stop',{})">停止</button>
    </div>
  </div>
</div>
<script>
let lastStatus = { isPlaying: false, durationMs: 0 };
function fmt(ms){
  const s = Math.max(0, Math.floor(ms/1000));
  const m = Math.floor(s/60), r = s%60;
  return String(m).padStart(2,'0')+':'+String(r).padStart(2,'0');
}
document.getElementById('fileInp').addEventListener('change', function(e){
  const file = e.target.files[0];
  if(!file) return;
  const barWrap = document.getElementById('barWrap');
  const bar = document.getElementById('bar');
  const stat = document.getElementById('upStat');
  barWrap.style.display = 'block';
  bar.style.width = '0%';
  const start = performance.now();
  const xhr = new XMLHttpRequest();
  xhr.open('POST', '/api/upload?name=' + encodeURIComponent(file.name));
  xhr.setRequestHeader('Content-Type', file.type || 'application/octet-stream');
  xhr.upload.onprogress = function(ev){
    if(ev.lengthComputable){
      const pct = Math.round(ev.loaded / ev.total * 100);
      const sec = Math.max(0.1, (performance.now() - start) / 1000);
      const mbps = (ev.loaded / (1024*1024) / sec).toFixed(1);
      bar.style.width = pct + '%';
      stat.textContent = '高速直传中 ' + pct + '% · ' + mbps + ' MB/s';
    }
  };
  xhr.onload = function(){
    if(xhr.status === 200){
      const d = JSON.parse(xhr.responseText);
      bar.style.width = '100%';
      stat.textContent = '已开始播放 · 平均速度 ' + d.speedMBps + ' MB/s';
      refreshStatus();
    } else {
      stat.textContent = '传输失败 (' + xhr.status + ')';
    }
  };
  xhr.onerror = function(){ stat.textContent = '网络连接中断，请检查同一 Wi-Fi'; };
  xhr.send(file);
});
async function castUrl(){
  const url = document.getElementById('urlInp').value.trim();
  const stat = document.getElementById('urlStat');
  if(!url){ stat.textContent = '请先粘贴链接'; return; }
  stat.textContent = '正在推送至电视...';
  const r = await fetch('/api/cast-url', {method:'POST', headers:{'Content-Type':'application/json'}, body:JSON.stringify({url})});
  const d = await r.json();
  stat.textContent = d.ok ? '推送成功，电视已开始硬解播放' : (d.error || '推送失败');
  refreshStatus();
}
async function ctrl(action, extra){
  await fetch('/api/control', {method:'POST', headers:{'Content-Type':'application/json'}, body:JSON.stringify(Object.assign({action}, extra))});
  setTimeout(refreshStatus, 250);
}
function togglePlay(){ ctrl(lastStatus.isPlaying ? 'pause' : 'play', {}); }
function onSeek(v){
  if(lastStatus.durationMs > 0){
    const pos = Math.round((Number(v)/1000) * lastStatus.durationMs);
    ctrl('seek', {positionMs: pos});
  }
}
async function refreshStatus(){
  try{
    const r = await fetch('/api/status');
    const s = await r.json();
    lastStatus = s;
    document.getElementById('nowTitle').textContent = s.active ? s.title : '当前待机中 · 等待投屏';
    const res = s.resolution ? (' · ' + s.resolution) : '';
    document.getElementById('nowMeta').textContent = fmt(s.positionMs) + ' / ' + fmt(s.durationMs) + res + (s.protocol ? (' · ' + s.protocol) : '');
    document.getElementById('playBtn').textContent = s.isPlaying ? '暂停' : '播放';
    if(s.durationMs > 0){
      document.getElementById('seekRange').value = Math.round((s.positionMs / s.durationMs) * 1000);
    }
    document.getElementById('volRange').value = s.volumePercent;
  }catch(_){}
}
refreshStatus();
setInterval(refreshStatus, 1500);
</script>
</body>
</html>"""
    }
}
