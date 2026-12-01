package com.example.cast

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.example.cast.model.CastCommand
import com.example.cast.model.CastMediaType
import com.example.cast.model.PlaybackState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Hardware-accelerated 4K/8K Media3 ExoPlayer controller.
 * Configured with 64MB high-bitrate buffer pool, MediaCodec asynchronous buffer queueing,
 * HLS + progressive direct playback, and AudioManager TV volume synchronization.
 */
@OptIn(UnstableApi::class)
class Media3PlayerController(
    context: Context,
    private val scope: CoroutineScope
) {
    companion object {
        private const val TAG = "Media3PlayerController"
        private const val HIGH_BITRATE_BUFFER_BYTES = 64 * 1024 * 1024
    }

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    val player: ExoPlayer = buildHighThroughputPlayer(appContext)

    private var commandJob: Job? = null
    private var progressJob: Job? = null
    private var pendingStartFraction: Float = 0f

    init {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY && pendingStartFraction > 0f) {
                    val dur = player.duration
                    if (dur > 0L) {
                        player.seekTo((dur * pendingStartFraction).toLong())
                    }
                    pendingStartFraction = 0f
                }
                syncPlayerSnapshot()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                syncPlayerSnapshot()
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                val fps = player.videoFormat?.frameRate?.takeIf { it > 0f } ?: 0f
                CastSessionCoordinator.updatePlaybackState {
                    it.copy(
                        videoWidth = videoSize.width,
                        videoHeight = videoSize.height,
                        videoFrameRate = fps
                    )
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.e(TAG, "ExoPlayer error: ${error.errorCodeName}", error)
                val friendly = when (error.errorCode) {
                    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FAILED,
                    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES ->
                        "视频规格超出当前电视芯片硬解上限（如 8K 超高码率或不支持的编码格式），请尝试 4K H.265/H.264 片源。"
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
                    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
                        "无法读取该影音流，请确认 iPhone 与电视在同一 Wi-Fi 且链接有效。"
                    else -> "播放异常：${error.localizedMessage ?: error.errorCodeName}"
                }
                CastSessionCoordinator.updatePlaybackState {
                    it.copy(
                        isPlaying = false,
                        isBuffering = false,
                        errorMessage = friendly
                    )
                }
            }
        })

        startObservingCommands()
        startProgressTicker()
        syncSystemVolume()
    }

    private fun buildHighThroughputPlayer(context: Context): ExoPlayer {
        val renderersFactory = DefaultRenderersFactory(context)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF)
            .setEnableDecoderFallback(true)
            .forceEnableMediaCodecAsynchronousQueueing()

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 15_000,
                /* maxBufferMs = */ 50_000,
                /* bufferForPlaybackMs = */ 1_500,
                /* bufferForPlaybackAfterRebufferMs = */ 3_000
            )
            .setTargetBufferBytes(HIGH_BITRATE_BUFFER_BYTES)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()

        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(15_000)
            .setUserAgent("AirBridgeTV/1.0 (AndroidTV; HuaweiSmartScreenSE)")

        val dataSourceFactory = DefaultDataSource.Factory(context, httpFactory)

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        return ExoPlayer.Builder(context, renderersFactory)
            .setLoadControl(loadControl)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .build()
    }

    private fun startObservingCommands() {
        commandJob = scope.launch(Dispatchers.Main.immediate) {
            CastSessionCoordinator.commands.collect { cmd ->
                handleCommand(cmd)
            }
        }
    }

    private fun startProgressTicker() {
        progressJob = scope.launch(Dispatchers.Main.immediate) {
            while (isActive) {
                val state = CastSessionCoordinator.playbackState.value
                if (state.mediaType == CastMediaType.VIDEO || state.mediaType == CastMediaType.AUDIO) {
                    syncPlayerSnapshot()
                }
                delay(500)
            }
        }
    }

    private fun handleCommand(command: CastCommand) {
        when (command) {
            is CastCommand.PlayMedia -> {
                pendingStartFraction = command.startPositionFraction.coerceIn(0f, 0.99f)
                CastSessionCoordinator.updatePlaybackState {
                    PlaybackState(
                        mediaType = command.mediaType,
                        mediaUrl = command.url,
                        photoPath = null,
                        title = command.title,
                        protocol = command.protocol,
                        senderName = command.senderName,
                        isPlaying = true,
                        isBuffering = true,
                        volumePercent = currentVolumePercent(),
                        isMuted = isSystemMuted(),
                        errorMessage = null
                    )
                }
                val item = MediaItem.fromUri(Uri.parse(command.url))
                player.setMediaItem(item)
                player.prepare()
                if (command.startPositionMs > 0L) {
                    player.seekTo(command.startPositionMs)
                }
                player.playWhenReady = true
            }

            is CastCommand.ShowPhoto -> {
                player.stop()
                player.clearMediaItems()
                CastSessionCoordinator.updatePlaybackState {
                    PlaybackState(
                        mediaType = CastMediaType.PHOTO,
                        mediaUrl = null,
                        photoPath = command.filePath,
                        title = command.title,
                        protocol = command.protocol,
                        senderName = command.senderName,
                        isPlaying = false,
                        isBuffering = false,
                        volumePercent = currentVolumePercent(),
                        isMuted = isSystemMuted(),
                        errorMessage = null
                    )
                }
            }

            CastCommand.Pause -> {
                player.pause()
                syncPlayerSnapshot()
            }

            CastCommand.Resume -> {
                if (player.playbackState == Player.STATE_ENDED) {
                    player.seekTo(0L)
                }
                player.play()
                syncPlayerSnapshot()
            }

            CastCommand.Stop -> {
                player.stop()
                player.clearMediaItems()
                CastSessionCoordinator.updatePlaybackState {
                    PlaybackState(
                        volumePercent = currentVolumePercent(),
                        isMuted = isSystemMuted()
                    )
                }
            }

            is CastCommand.SeekTo -> {
                val dur = player.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                player.seekTo(command.positionMs.coerceIn(0L, dur))
                syncPlayerSnapshot()
            }

            is CastCommand.SeekBy -> {
                val dur = player.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                val target = (player.currentPosition + command.deltaMs).coerceIn(0L, dur)
                player.seekTo(target)
                syncPlayerSnapshot()
            }

            is CastCommand.SetVolume -> {
                setSystemVolumePercent(command.percent)
            }

            is CastCommand.SetMute -> {
                player.volume = if (command.muted) 0f else 1f
                CastSessionCoordinator.updatePlaybackState {
                    it.copy(isMuted = command.muted)
                }
            }
        }
    }

    private fun syncPlayerSnapshot() {
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        val pos = player.currentPosition.coerceAtLeast(0L)
        val buffering = player.playbackState == Player.STATE_BUFFERING
        val fps = player.videoFormat?.frameRate?.takeIf { it > 0f }
        CastSessionCoordinator.updatePlaybackState { state ->
            if (!state.isActive || state.mediaType == CastMediaType.PHOTO) state
            else state.copy(
                isPlaying = player.isPlaying,
                isBuffering = buffering,
                positionMs = pos,
                durationMs = dur,
                videoFrameRate = fps ?: state.videoFrameRate,
                volumePercent = currentVolumePercent()
            )
        }
    }

    private fun currentVolumePercent(): Int {
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        return ((cur * 100f) / max).toInt().coerceIn(0, 100)
    }

    private fun isSystemMuted(): Boolean {
        return audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0 || player.volume == 0f
    }

    private fun setSystemVolumePercent(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val target = ((clamped / 100f) * max).toInt().coerceIn(0, max)
        try {
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        } catch (_: Throwable) {
        }
        player.volume = if (clamped == 0) 0f else 1f
        CastSessionCoordinator.updatePlaybackState {
            it.copy(volumePercent = clamped, isMuted = clamped == 0)
        }
    }

    fun syncSystemVolume() {
        CastSessionCoordinator.updatePlaybackState {
            it.copy(volumePercent = currentVolumePercent(), isMuted = isSystemMuted())
        }
    }

    fun release() {
        commandJob?.cancel()
        progressJob?.cancel()
        player.release()
    }
}
