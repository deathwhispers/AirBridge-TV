package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.cast.CastReceiverService
import com.example.ui.MainViewModel
import com.example.ui.screens.CinemaPlayerScreen
import com.example.ui.screens.StandbyHubScreen
import com.example.ui.theme.AirBridgeTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        // Keep TV screen awake while waiting for or playing cast streams
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        setContent {
            AirBridgeTheme {
                val receiverState by viewModel.receiverState.collectAsStateWithLifecycle()
                val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()

                val notificationPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission()
                ) {
                    // Start receiver regardless of notification grant; service degrades gracefully
                    CastReceiverService.start(applicationContext)
                }

                val localMediaPickerLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.PickVisualMedia()
                ) { uri ->
                    if (uri != null) {
                        viewModel.castLocalMediaUri(uri)
                    }
                }

                LaunchedEffect(Unit) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val granted = ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) == PackageManager.PERMISSION_GRANTED
                        if (granted) {
                            CastReceiverService.start(applicationContext)
                        } else {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    } else {
                        CastReceiverService.start(applicationContext)
                    }
                }

                AnimatedContent(
                    targetState = playbackState.isActive,
                    transitionSpec = {
                        fadeIn(tween(240)) togetherWith fadeOut(tween(220))
                    },
                    label = "screenStageTransition"
                ) { isPlayingCast ->
                    if (isPlayingCast) {
                        CinemaPlayerScreen(
                            exoPlayer = viewModel.exoPlayer,
                            playbackState = playbackState,
                            transferSpeedMBps = receiverState.transferSpeedMBps,
                            onTogglePlayPause = viewModel::togglePlayPause,
                            onSeekTo = viewModel::seekTo,
                            onSeekBy = viewModel::seekBy,
                            onAdjustVolume = viewModel::adjustVolumeBy,
                            onStopCast = viewModel::stopCasting
                        )
                    } else {
                        StandbyHubScreen(
                            receiverState = receiverState,
                            onRenameDevice = viewModel::renameDevice,
                            onRefreshNetwork = viewModel::startOrRefreshReceiver,
                            onCastDirectUrl = viewModel::castDirectUrl,
                            onPickLocalMedia = {
                                localMediaPickerLauncher.launch(
                                    PickVisualMediaRequest(
                                        ActivityResultContracts.PickVisualMedia.ImageAndVideo
                                    )
                                )
                            },
                            onDismissMirroringNotice = viewModel::dismissMirroringNotice
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.syncVolumeFromSystem()
    }
}
