package com.example.cast.model

enum class CastProtocol(val displayName: String) {
    AIRPLAY("AirPlay"),
    DLNA("DLNA"),
    WEB_CAST("极速直传"),
    LOCAL("本机测试")
}

enum class CastMediaType {
    NONE,
    VIDEO,
    AUDIO,
    PHOTO
}

enum class ProtocolStatus {
    STARTING,
    READY,
    ERROR,
    OFFLINE
}

data class NetworkInfo(
    val ipAddress: String? = null,
    val interfaceLabel: String = "未连接局域网",
    val isConnected: Boolean = false,
    val isHighSpeedLink: Boolean = false
)

data class ReceiverState(
    val deviceName: String = "华为智慧屏 · AirBridge",
    val networkInfo: NetworkInfo = NetworkInfo(),
    val airPlayStatus: ProtocolStatus = ProtocolStatus.STARTING,
    val dlnaStatus: ProtocolStatus = ProtocolStatus.STARTING,
    val webCastStatus: ProtocolStatus = ProtocolStatus.STARTING,
    val airPlayPort: Int = 7000,
    val dlnaPort: Int = 8088,
    val webPort: Int = 8080,
    val transferSpeedMBps: Double = 0.0,
    val activeUploadProgress: Int? = null,
    val activeUploadFileName: String? = null,
    val connectedClient: String? = null,
    val mirroringNotice: String? = null
) {
    val webCastUrl: String?
        get() = networkInfo.ipAddress?.let { "http://$it:$webPort" }
}

data class PlaybackState(
    val mediaType: CastMediaType = CastMediaType.NONE,
    val mediaUrl: String? = null,
    val photoPath: String? = null,
    val title: String = "",
    val protocol: CastProtocol = CastProtocol.WEB_CAST,
    val senderName: String = "",
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val videoFrameRate: Float = 0f,
    val volumePercent: Int = 50,
    val isMuted: Boolean = false,
    val errorMessage: String? = null
) {
    val isActive: Boolean
        get() = mediaType != CastMediaType.NONE

    val resolutionBadge: String?
        get() = when {
            videoHeight >= 4000 || videoWidth >= 7000 -> "8K UHD"
            videoHeight >= 2000 || videoWidth >= 3600 -> "4K UHD"
            videoHeight >= 1400 -> "2K QHD"
            videoHeight >= 1000 -> "1080p"
            videoHeight >= 700 -> "720p"
            videoHeight > 0 -> "${videoWidth}×${videoHeight}"
            else -> null
        }
}

sealed interface CastCommand {
    data class PlayMedia(
        val url: String,
        val title: String,
        val mediaType: CastMediaType,
        val protocol: CastProtocol,
        val senderName: String = "",
        val startPositionFraction: Float = 0f,
        val startPositionMs: Long = 0L
    ) : CastCommand

    data class ShowPhoto(
        val filePath: String,
        val title: String,
        val protocol: CastProtocol,
        val senderName: String = ""
    ) : CastCommand

    data object Pause : CastCommand
    data object Resume : CastCommand
    data object Stop : CastCommand
    data class SeekTo(val positionMs: Long) : CastCommand
    data class SeekBy(val deltaMs: Long) : CastCommand
    data class SetVolume(val percent: Int) : CastCommand
    data class SetMute(val muted: Boolean) : CastCommand
}
