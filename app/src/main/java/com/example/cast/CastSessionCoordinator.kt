package com.example.cast

import com.example.cast.model.CastCommand
import com.example.cast.model.CastMediaType
import com.example.cast.model.CastProtocol
import com.example.cast.model.NetworkInfo
import com.example.cast.model.PlaybackState
import com.example.cast.model.ProtocolStatus
import com.example.cast.model.ReceiverState
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Unified thread-safe session coordinator bridging network protocol engines
 * (AirPlay, DLNA, High-Speed Web Cast), the Media3 4K/8K player, and the Compose TV UI.
 */
object CastSessionCoordinator {

    private val _receiverState = MutableStateFlow(ReceiverState())
    val receiverState: StateFlow<ReceiverState> = _receiverState.asStateFlow()

    private val _playbackState = MutableStateFlow(PlaybackState())
    val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private val _commands = MutableSharedFlow<CastCommand>(extraBufferCapacity = 32)
    val commands: SharedFlow<CastCommand> = _commands.asSharedFlow()

    fun updateDeviceName(name: String) {
        _receiverState.update { it.copy(deviceName = name) }
    }

    fun updateNetworkInfo(info: NetworkInfo) {
        _receiverState.update { state ->
            if (!info.isConnected) {
                state.copy(
                    networkInfo = info,
                    airPlayStatus = ProtocolStatus.OFFLINE,
                    dlnaStatus = ProtocolStatus.OFFLINE,
                    webCastStatus = ProtocolStatus.OFFLINE
                )
            } else {
                state.copy(networkInfo = info)
            }
        }
    }

    fun updateAirPlayStatus(status: ProtocolStatus, port: Int? = null) {
        _receiverState.update {
            it.copy(airPlayStatus = status, airPlayPort = port ?: it.airPlayPort)
        }
    }

    fun updateDlnaStatus(status: ProtocolStatus, port: Int? = null) {
        _receiverState.update {
            it.copy(dlnaStatus = status, dlnaPort = port ?: it.dlnaPort)
        }
    }

    fun updateWebCastStatus(status: ProtocolStatus, port: Int? = null) {
        _receiverState.update {
            it.copy(webCastStatus = status, webPort = port ?: it.webPort)
        }
    }

    fun updateTransferMetrics(speedMBps: Double, uploadProgress: Int? = null, fileName: String? = null) {
        _receiverState.update {
            it.copy(
                transferSpeedMBps = speedMBps,
                activeUploadProgress = uploadProgress,
                activeUploadFileName = fileName
            )
        }
    }

    fun updateConnectedClient(client: String?) {
        _receiverState.update { it.copy(connectedClient = client) }
    }

    fun notifyMirroringEncryptedAttempt(senderHost: String) {
        _receiverState.update {
            it.copy(
                connectedClient = senderHost,
                mirroringNotice = "检测到 iPhone ($senderHost) 发起加密「屏幕镜像」握手：iOS 16+ 镜像采用苹果私有 FairPlay 加密，建议直接使用视频 App 内的「AirPlay / TV 投屏」或右侧「扫码极速直传」，不仅零加密限制且可满速硬解 4K/8K 原画。"
            )
        }
    }

    fun dismissMirroringNotice() {
        _receiverState.update { it.copy(mirroringNotice = null) }
    }

    fun updatePlaybackState(transform: (PlaybackState) -> PlaybackState) {
        _playbackState.update(transform)
    }

    fun dispatchCommand(command: CastCommand) {
        when (command) {
            is CastCommand.PlayMedia -> {
                _receiverState.update {
                    it.copy(
                        connectedClient = command.senderName.ifBlank { command.protocol.displayName },
                        mirroringNotice = null
                    )
                }
            }
            is CastCommand.ShowPhoto -> {
                _receiverState.update {
                    it.copy(
                        connectedClient = command.senderName.ifBlank { command.protocol.displayName },
                        mirroringNotice = null
                    )
                }
            }
            CastCommand.Stop -> {
                _receiverState.update {
                    it.copy(transferSpeedMBps = 0.0, activeUploadProgress = null, activeUploadFileName = null)
                }
            }
            else -> Unit
        }
        _commands.tryEmit(command)
    }

    fun inferMediaType(urlOrName: String, contentType: String? = null): CastMediaType {
        val mime = contentType?.lowercase().orEmpty()
        if (mime.startsWith("image/")) return CastMediaType.PHOTO
        if (mime.startsWith("audio/")) return CastMediaType.AUDIO
        if (mime.startsWith("video/")) return CastMediaType.VIDEO

        val lower = urlOrName.substringBefore('?').lowercase()
        return when {
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") ||
                lower.endsWith(".webp") || lower.endsWith(".heic") || lower.endsWith(".gif") -> CastMediaType.PHOTO
            lower.endsWith(".mp3") || lower.endsWith(".flac") || lower.endsWith(".aac") ||
                lower.endsWith(".m4a") || lower.endsWith(".wav") || lower.endsWith(".ogg") ||
                lower.endsWith(".alac") -> CastMediaType.AUDIO
            else -> CastMediaType.VIDEO
        }
    }
}
