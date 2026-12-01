package com.example.ui.screens

import android.net.Uri
import android.view.KeyEvent
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.VolumeDown
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.example.R
import com.example.cast.model.CastMediaType
import com.example.cast.model.PlaybackState
import com.example.ui.components.TvFocusableActionButton
import com.example.ui.theme.AlabasterText
import com.example.ui.theme.AmberGold
import com.example.ui.theme.AmberGoldContainer
import com.example.ui.theme.CoralContainer
import com.example.ui.theme.CoralError
import com.example.ui.theme.IceCyan
import com.example.ui.theme.IceCyanContainer
import com.example.ui.theme.JetBrainsMonoFont
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianDeep
import com.example.ui.theme.SteelMuted
import com.example.ui.theme.SubtleStroke
import com.example.ui.theme.SurfaceCard
import kotlinx.coroutines.delay
import java.io.File
import java.util.Locale

@OptIn(UnstableApi::class)
@Composable
fun CinemaPlayerScreen(
    exoPlayer: ExoPlayer,
    playbackState: PlaybackState,
    transferSpeedMBps: Double,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onAdjustVolume: (Int) -> Unit,
    onStopCast: () -> Unit
) {
    BackHandler {
        onStopCast()
    }

    var osdVisible by remember { mutableStateOf(true) }
    var lastInteractionMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    fun wakeOsd() {
        osdVisible = true
        lastInteractionMs = System.currentTimeMillis()
    }

    // Auto-hide OSD during active video playback after 3.8 seconds
    LaunchedEffect(osdVisible, lastInteractionMs, playbackState.isPlaying, playbackState.mediaType) {
        if (osdVisible && playbackState.mediaType == CastMediaType.VIDEO &&
            playbackState.isPlaying && playbackState.errorMessage == null
        ) {
            delay(3800)
            osdVisible = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianDeep)
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) {
                    wakeOsd()
                    when (keyEvent.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                        KeyEvent.KEYCODE_SPACE -> {
                            if (playbackState.mediaType != CastMediaType.PHOTO) {
                                onTogglePlayPause()
                                return@onPreviewKeyEvent true
                            }
                        }
                        KeyEvent.KEYCODE_DPAD_CENTER,
                        KeyEvent.KEYCODE_ENTER -> {
                            if (!osdVisible && playbackState.mediaType == CastMediaType.VIDEO) {
                                onTogglePlayPause()
                                return@onPreviewKeyEvent true
                            }
                        }
                        KeyEvent.KEYCODE_DPAD_LEFT,
                        KeyEvent.KEYCODE_MEDIA_REWIND -> {
                            if (!osdVisible && playbackState.mediaType != CastMediaType.PHOTO) {
                                onSeekBy(-15_000L)
                                return@onPreviewKeyEvent true
                            }
                        }
                        KeyEvent.KEYCODE_DPAD_RIGHT,
                        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                            if (!osdVisible && playbackState.mediaType != CastMediaType.PHOTO) {
                                onSeekBy(15_000L)
                                return@onPreviewKeyEvent true
                            }
                        }
                        KeyEvent.KEYCODE_MEDIA_STOP -> {
                            onStopCast()
                            return@onPreviewKeyEvent true
                        }
                    }
                }
                false
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                osdVisible = !osdVisible
                if (osdVisible) lastInteractionMs = System.currentTimeMillis()
            }
    ) {
        // 1. Primary Media Stage
        when (playbackState.mediaType) {
            CastMediaType.VIDEO -> {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            useController = false
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            keepScreenOn = true
                            player = exoPlayer
                        }
                    },
                    update = { view ->
                        if (view.player !== exoPlayer) view.player = exoPlayer
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("cinema_video_surface")
                )
            }

            CastMediaType.PHOTO -> {
                val model: Any? = playbackState.photoPath?.let { path ->
                    if (path.startsWith("content://") || path.startsWith("http")) Uri.parse(path)
                    else File(path)
                }
                AsyncImage(
                    model = model,
                    contentDescription = stringResource(R.string.cd_cast_photo),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp)
                        .testTag("cinema_photo_view")
                )
            }

            CastMediaType.AUDIO -> {
                MinimalAudioStage(playbackState = playbackState)
            }

            CastMediaType.NONE -> Unit
        }

        // 2. Center Buffering Spinner
        if (playbackState.isBuffering && playbackState.errorMessage == null) {
            Surface(
                modifier = Modifier.align(Alignment.Center),
                shape = RoundedCornerShape(18.dp),
                color = ObsidianDeep.copy(alpha = 0.85f),
                border = BorderStroke(1.dp, SubtleStroke)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        color = AmberGold,
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(26.dp)
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    Text(
                        text = "高速缓冲硬解中...",
                        style = MaterialTheme.typography.titleMedium,
                        color = AlabasterText
                    )
                }
            }
        }

        // 3. Error Overlay Card (e.g., 8K decoder limit or broken stream)
        if (playbackState.errorMessage != null) {
            Surface(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp)
                    .testTag("playback_error_card"),
                shape = RoundedCornerShape(20.dp),
                color = CoralContainer.copy(alpha = 0.96f),
                border = BorderStroke(1.5.dp, CoralError)
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = CoralError,
                        modifier = Modifier.size(40.dp)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = playbackState.errorMessage,
                        style = MaterialTheme.typography.bodyLarge,
                        color = AlabasterText,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    TvFocusableActionButton(
                        label = "返回待机大厅",
                        icon = Icons.Rounded.Close,
                        onClick = onStopCast,
                        testTag = "error_return_button",
                        primary = true
                    )
                }
            }
        }

        // 4. Auto-Hiding Cinema OSD Overlay
        val shouldShowOsd = osdVisible ||
            playbackState.mediaType == CastMediaType.AUDIO ||
            playbackState.errorMessage != null

        AnimatedVisibility(
            visible = shouldShowOsd,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(260)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to ObsidianDeep.copy(alpha = 0.85f),
                            0.25f to Color.Transparent,
                            0.72f to Color.Transparent,
                            1f to ObsidianDeep.copy(alpha = 0.92f)
                        )
                    )
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(horizontal = 24.dp, vertical = 18.dp)
            ) {
                // Top Info HUD
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = AmberGoldContainer,
                            border = BorderStroke(1.dp, AmberGold.copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = playbackState.protocol.displayName,
                                style = MaterialTheme.typography.labelMedium,
                                color = AmberGold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                        Text(
                            text = playbackState.title.ifBlank { "正在投屏播放" },
                            style = MaterialTheme.typography.titleLarge,
                            color = AlabasterText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        playbackState.resolutionBadge?.let { res ->
                            val fpsStr = if (playbackState.videoFrameRate >= 20f) {
                                " · ${playbackState.videoFrameRate.toInt()}fps"
                            } else ""
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = IceCyanContainer,
                                border = BorderStroke(1.dp, IceCyan.copy(alpha = 0.45f))
                            ) {
                                Text(
                                    text = "$res$fpsStr",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFont),
                                    color = IceCyan,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                        if (transferSpeedMBps > 0.1) {
                            Text(
                                text = String.format(Locale.US, "%.1f MB/s", transferSpeedMBps),
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFont),
                                color = IceCyan
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    TvFocusableActionButton(
                        label = stringResource(R.string.action_stop_cast),
                        icon = Icons.Rounded.Close,
                        onClick = onStopCast,
                        testTag = "stop_cast_button",
                        danger = true
                    )
                }

                // Bottom Transport & Volume Controls (for Video & Audio)
                if (playbackState.mediaType == CastMediaType.VIDEO || playbackState.mediaType == CastMediaType.AUDIO) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                    ) {
                        val duration = playbackState.durationMs.coerceAtLeast(1L)
                        val progressFraction = (playbackState.positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)

                        Slider(
                            value = progressFraction,
                            onValueChange = { frac ->
                                wakeOsd()
                                if (playbackState.durationMs > 0L) {
                                    onSeekTo((frac * playbackState.durationMs).toLong())
                                }
                            },
                            colors = SliderDefaults.colors(
                                thumbColor = AmberGold,
                                activeTrackColor = AmberGold,
                                inactiveTrackColor = SubtleStroke
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("playback_seek_slider")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = formatDuration(playbackState.positionMs),
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFont),
                                color = AlabasterText
                            )
                            Text(
                                text = "遥控器：确认 播放/暂停 · 左右 快进退 · 返回 退出投屏",
                                style = MaterialTheme.typography.bodyMedium,
                                color = SteelMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = formatDuration(playbackState.durationMs),
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFont),
                                color = SteelMuted
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                TvFocusableActionButton(
                                    label = "-15s",
                                    icon = Icons.Rounded.Replay10,
                                    onClick = {
                                        wakeOsd()
                                        onSeekBy(-15_000L)
                                    },
                                    testTag = "seek_back_button"
                                )
                                TvFocusableActionButton(
                                    label = if (playbackState.isPlaying) "暂停" else "播放",
                                    icon = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    onClick = {
                                        wakeOsd()
                                        onTogglePlayPause()
                                    },
                                    testTag = "play_pause_button",
                                    primary = true
                                )
                                TvFocusableActionButton(
                                    label = "+15s",
                                    icon = Icons.Rounded.Forward10,
                                    onClick = {
                                        wakeOsd()
                                        onSeekBy(15_000L)
                                    },
                                    testTag = "seek_forward_button"
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                TvFocusableActionButton(
                                    label = "音量-",
                                    icon = Icons.Rounded.VolumeDown,
                                    onClick = {
                                        wakeOsd()
                                        onAdjustVolume(-10)
                                    },
                                    testTag = "volume_down_button"
                                )
                                Text(
                                    text = "${playbackState.volumePercent}%",
                                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFont),
                                    color = AlabasterText,
                                    modifier = Modifier.width(46.dp),
                                    textAlign = TextAlign.Center
                                )
                                TvFocusableActionButton(
                                    label = "音量+",
                                    icon = Icons.Rounded.VolumeUp,
                                    onClick = {
                                        wakeOsd()
                                        onAdjustVolume(10)
                                    },
                                    testTag = "volume_up_button"
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MinimalAudioStage(playbackState: PlaybackState) {
    val infinite = rememberInfiniteTransition(label = "audioGlow")
    val glowScale by infinite.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(
            animation = tween(1800),
            repeatMode = RepeatMode.Reverse
        ),
        label = "audioPulse"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        AmberGold.copy(alpha = 0.16f),
                        ObsidianBg,
                        ObsidianDeep
                    )
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(160.dp)
                    .scale(if (playbackState.isPlaying) glowScale else 1f)
                    .clip(CircleShape)
                    .background(SurfaceCard),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = CircleShape,
                    color = AmberGoldContainer,
                    border = BorderStroke(2.dp, AmberGold),
                    modifier = Modifier.size(116.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.MusicNote,
                            contentDescription = stringResource(R.string.cd_audio_disc),
                            tint = AmberGold,
                            modifier = Modifier.size(54.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(22.dp))
            Text(
                text = playbackState.title.ifBlank { "无损音频投屏中" },
                style = MaterialTheme.typography.headlineMedium,
                color = AlabasterText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "${playbackState.protocol.displayName} · 局域网无损音频流",
                style = MaterialTheme.typography.bodyMedium,
                color = SteelMuted
            )
        }
    }
}

private fun formatDuration(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1000L)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%02d:%02d", m, s)
    }
}
