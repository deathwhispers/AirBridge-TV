package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.exoplayer.ExoPlayer
import com.example.cast.CastReceiverService
import com.example.cast.CastSessionCoordinator
import com.example.cast.Media3PlayerController
import com.example.cast.model.CastCommand
import com.example.cast.model.CastMediaType
import com.example.cast.model.CastProtocol
import com.example.cast.model.PlaybackState
import com.example.cast.model.ReceiverState
import com.example.cast.util.NetworkUtils
import com.example.data.SettingsRepository
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val settingsRepository = SettingsRepository(application)
    private val playerController = Media3PlayerController(application, viewModelScope)

    val receiverState: StateFlow<ReceiverState> = CastSessionCoordinator.receiverState
    val playbackState: StateFlow<PlaybackState> = CastSessionCoordinator.playbackState
    val exoPlayer: ExoPlayer
        get() = playerController.player

    init {
        val net = NetworkUtils.inspectLocalNetwork(application)
        CastSessionCoordinator.updateNetworkInfo(net)
        viewModelScope.launch {
            settingsRepository.deviceNameFlow.collect { name ->
                CastSessionCoordinator.updateDeviceName(name)
            }
        }
    }

    fun startOrRefreshReceiver() {
        val app = getApplication<Application>()
        CastSessionCoordinator.updateNetworkInfo(NetworkUtils.inspectLocalNetwork(app))
        CastReceiverService.refresh(app)
    }

    fun renameDevice(newName: String) {
        viewModelScope.launch {
            settingsRepository.updateDeviceName(newName)
        }
    }

    fun castDirectUrl(url: String) {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) return
        val title = trimmed.substringAfterLast('/').substringBefore('?').ifBlank { "在线高清测试流" }
        val type = CastSessionCoordinator.inferMediaType(trimmed)
        CastSessionCoordinator.dispatchCommand(
            CastCommand.PlayMedia(
                url = trimmed,
                title = title,
                mediaType = type,
                protocol = CastProtocol.LOCAL,
                senderName = "本机直连"
            )
        )
    }

    fun castLocalMediaUri(uri: Uri) {
        val app = getApplication<Application>()
        val mime = app.contentResolver.getType(uri)
        val type = CastSessionCoordinator.inferMediaType(uri.toString(), mime)
        if (type == CastMediaType.PHOTO) {
            CastSessionCoordinator.dispatchCommand(
                CastCommand.ShowPhoto(
                    filePath = uri.toString(),
                    title = "本地照片预览",
                    protocol = CastProtocol.LOCAL,
                    senderName = "本机相册"
                )
            )
        } else {
            CastSessionCoordinator.dispatchCommand(
                CastCommand.PlayMedia(
                    url = uri.toString(),
                    title = "本地高清视频测试",
                    mediaType = type,
                    protocol = CastProtocol.LOCAL,
                    senderName = "本机相册"
                )
            )
        }
    }

    fun togglePlayPause() {
        val playing = playbackState.value.isPlaying
        CastSessionCoordinator.dispatchCommand(if (playing) CastCommand.Pause else CastCommand.Resume)
    }

    fun seekTo(positionMs: Long) {
        CastSessionCoordinator.dispatchCommand(CastCommand.SeekTo(positionMs))
    }

    fun seekBy(deltaMs: Long) {
        CastSessionCoordinator.dispatchCommand(CastCommand.SeekBy(deltaMs))
    }

    fun adjustVolumeBy(deltaPercent: Int) {
        val target = (playbackState.value.volumePercent + deltaPercent).coerceIn(0, 100)
        CastSessionCoordinator.dispatchCommand(CastCommand.SetVolume(target))
    }

    fun setVolume(percent: Int) {
        CastSessionCoordinator.dispatchCommand(CastCommand.SetVolume(percent))
    }

    fun stopCasting() {
        CastSessionCoordinator.dispatchCommand(CastCommand.Stop)
    }

    fun dismissMirroringNotice() {
        CastSessionCoordinator.dismissMirroringNotice()
    }

    fun syncVolumeFromSystem() {
        playerController.syncSystemVolume()
    }

    override fun onCleared() {
        playerController.release()
        super.onCleared()
    }
}
