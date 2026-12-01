package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Airplay
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.cast.model.ReceiverState
import com.example.cast.util.QrCodeGenerator
import com.example.ui.components.ProtocolStatusCard
import com.example.ui.components.TvFocusableActionButton
import com.example.ui.components.TvFocusableCard
import com.example.ui.theme.AlabasterText
import com.example.ui.theme.AmberGold
import com.example.ui.theme.AmberGoldContainer
import com.example.ui.theme.CoralError
import com.example.ui.theme.EmeraldReady
import com.example.ui.theme.IceCyan
import com.example.ui.theme.IceCyanContainer
import com.example.ui.theme.JetBrainsMonoFont
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.ObsidianDeep
import com.example.ui.theme.SteelMuted
import com.example.ui.theme.SubtleStroke
import com.example.ui.theme.SurfaceCard
import com.example.ui.theme.SurfaceElevated
import java.util.Locale

@Composable
fun StandbyHubScreen(
    receiverState: ReceiverState,
    onRenameDevice: (String) -> Unit,
    onRefreshNetwork: () -> Unit,
    onCastDirectUrl: (String) -> Unit,
    onPickLocalMedia: () -> Unit,
    onDismissMirroringNotice: () -> Unit
) {
    var showRenameDialog by remember { mutableStateOf(false) }
    var showTestCastDialog by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
    ) {
        // Cinema ambient backdrop artwork with deep obsidian scrim
        Image(
            painter = painterResource(id = R.drawable.img_cinema_backdrop_1795694319806),
            contentDescription = stringResource(R.string.cd_cinema_backdrop),
            contentScale = ContentScale.Crop,
            alpha = 0.45f,
            modifier = Modifier.fillMaxSize()
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            ObsidianDeep.copy(alpha = 0.72f),
                            ObsidianBg.copy(alpha = 0.84f),
                            ObsidianDeep.copy(alpha = 0.95f)
                        )
                    )
                )
        )

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 24.dp, vertical = 20.dp)
        ) {
            val isTvOrWide = maxWidth >= 720.dp

            if (isTvOrWide) {
                // Wide / Huawei Smart Screen SE two-column cinema layout
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1.25f)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.Center
                    ) {
                        HeaderAndDeviceCard(
                            receiverState = receiverState,
                            onRenameClick = { showRenameDialog = true }
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        ProtocolStatusSection(receiverState = receiverState)
                        MirroringNoticeBanner(
                            notice = receiverState.mirroringNotice,
                            onDismiss = onDismissMirroringNotice
                        )
                        UploadProgressCard(receiverState = receiverState)
                    }

                    Column(
                        modifier = Modifier
                            .weight(0.9f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        QrInstantCastCard(
                            receiverState = receiverState,
                            onRefreshNetwork = onRefreshNetwork,
                            qrSizeDp = 210
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        ActionControlsRow(
                            onRenameClick = { showRenameDialog = true },
                            onTestCastClick = { showTestCastDialog = true },
                            onRefreshClick = onRefreshNetwork
                        )
                    }
                }
            } else {
                // Compact phone / portrait layout
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 600.dp)
                        .align(Alignment.TopCenter)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    HeaderAndDeviceCard(
                        receiverState = receiverState,
                        onRenameClick = { showRenameDialog = true }
                    )
                    MirroringNoticeBanner(
                        notice = receiverState.mirroringNotice,
                        onDismiss = onDismissMirroringNotice
                    )
                    UploadProgressCard(receiverState = receiverState)
                    QrInstantCastCard(
                        receiverState = receiverState,
                        onRefreshNetwork = onRefreshNetwork,
                        qrSizeDp = 188
                    )
                    ProtocolStatusSection(receiverState = receiverState)
                    ActionControlsRow(
                        onRenameClick = { showRenameDialog = true },
                        onTestCastClick = { showTestCastDialog = true },
                        onRefreshClick = onRefreshNetwork
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
            }
        }
    }

    if (showRenameDialog) {
        RenameDeviceDialog(
            currentName = receiverState.deviceName,
            onDismiss = { showRenameDialog = false },
            onConfirm = { newName ->
                onRenameDevice(newName)
                showRenameDialog = false
            }
        )
    }

    if (showTestCastDialog) {
        DirectCastTestDialog(
            onDismiss = { showTestCastDialog = false },
            onCastUrl = { url ->
                onCastDirectUrl(url)
                showTestCastDialog = false
            },
            onPickLocalMedia = {
                showTestCastDialog = false
                onPickLocalMedia()
            }
        )
    }
}

@Composable
private fun HeaderAndDeviceCard(
    receiverState: ReceiverState,
    onRenameClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = AmberGoldContainer,
            border = BorderStroke(1.dp, AmberGold.copy(alpha = 0.45f))
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tv,
                    contentDescription = null,
                    tint = AmberGold,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "AirBridge TV · MVP",
                    style = MaterialTheme.typography.labelMedium,
                    color = AmberGold
                )
            }
        }
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = IceCyanContainer,
            border = BorderStroke(1.dp, IceCyan.copy(alpha = 0.35f))
        ) {
            Text(
                text = "4K / 8K 零转码硬解",
                style = MaterialTheme.typography.labelSmall,
                color = IceCyan,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
            )
        }
    }

    Spacer(modifier = Modifier.height(14.dp))

    TvFocusableCard(
        onClick = onRenameClick,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("device_name_card"),
        containerColor = SurfaceCard.copy(alpha = 0.94f)
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "当前电视设备名（iPhone 可直接搜索）",
                    style = MaterialTheme.typography.bodyMedium,
                    color = SteelMuted
                )
                Icon(
                    imageVector = Icons.Rounded.Edit,
                    contentDescription = stringResource(R.string.action_rename),
                    tint = AmberGold,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = receiverState.deviceName,
                style = MaterialTheme.typography.headlineLarge,
                color = AlabasterText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val net = receiverState.networkInfo
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(SurfaceElevated)
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = if (net.isConnected) Icons.Rounded.Wifi else Icons.Rounded.WifiOff,
                        contentDescription = null,
                        tint = if (net.isConnected) EmeraldReady else CoralError,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = net.ipAddress ?: "未获取局域网 IP",
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFont),
                        color = if (net.isConnected) AlabasterText else CoralError
                    )
                }
                Text(
                    text = net.interfaceLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (net.isHighSpeedLink) IceCyan else AmberGold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ProtocolStatusSection(receiverState: ReceiverState) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ProtocolStatusCard(
            title = stringResource(R.string.protocol_airplay),
            subtitle = "iPhone 影音隔空播放 / 相册直推 / 屏幕镜像探测",
            portLabel = ":${receiverState.airPlayPort}",
            status = receiverState.airPlayStatus,
            icon = Icons.Rounded.Airplay
        )
        ProtocolStatusCard(
            title = stringResource(R.string.protocol_dlna),
            subtitle = "B站、爱奇艺、腾讯视频等 iOS App 点 TV 投屏 4K 原流",
            portLabel = ":${receiverState.dlnaPort}",
            status = receiverState.dlnaStatus,
            icon = Icons.Rounded.Cast
        )
        ProtocolStatusCard(
            title = stringResource(R.string.protocol_webcast),
            subtitle = "iPhone 相机扫码直传 4K/8K 原视频与手机无线遥控",
            portLabel = ":${receiverState.webPort}",
            status = receiverState.webCastStatus,
            icon = Icons.Rounded.Speed
        )
    }
}

@Composable
private fun QrInstantCastCard(
    receiverState: ReceiverState,
    onRefreshNetwork: () -> Unit,
    qrSizeDp: Int
) {
    val castUrl = receiverState.webCastUrl
    val qrBitmap = remember(castUrl) {
        castUrl?.let { QrCodeGenerator.generateBitmap(it, 520) }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("qr_cast_card"),
        shape = RoundedCornerShape(22.dp),
        color = SurfaceCard.copy(alpha = 0.96f),
        border = BorderStroke(1.dp, SubtleStroke),
        tonalElevation = 6.dp
    ) {
        Column(
            modifier = Modifier.padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.QrCode2,
                    contentDescription = null,
                    tint = AmberGold,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "iPhone 相机扫码 · 4K/8K 极速直投",
                    style = MaterialTheme.typography.titleMedium,
                    color = AlabasterText
                )
            }
            Spacer(modifier = Modifier.height(14.dp))

            if (qrBitmap != null && castUrl != null) {
                Box(
                    modifier = Modifier
                        .size(qrSizeDp.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color.White)
                        .padding(12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        bitmap = qrBitmap.asImageBitmap(),
                        contentDescription = stringResource(R.string.cd_qr_code),
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Spacer(modifier = Modifier.height(14.dp))
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = ObsidianDeep,
                    border = BorderStroke(1.dp, SubtleStroke)
                ) {
                    Text(
                        text = castUrl,
                        style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFont),
                        color = IceCyan,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "无需在 iPhone 安装任何 App，打开系统相机扫一扫即可满速传原片并遥控电视",
                    style = MaterialTheme.typography.bodyMedium,
                    color = SteelMuted,
                    textAlign = TextAlign.Center
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(qrSizeDp.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(SurfaceElevated),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WifiOff,
                            contentDescription = null,
                            tint = CoralError,
                            modifier = Modifier.size(44.dp)
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "请将华为智慧屏连接至\n与 iPhone 相同的 5GHz Wi-Fi 或网线",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SteelMuted,
                            textAlign = TextAlign.Center
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                TvFocusableActionButton(
                    label = stringResource(R.string.action_retry_network),
                    icon = Icons.Rounded.Refresh,
                    onClick = onRefreshNetwork,
                    testTag = "retry_network_button",
                    primary = true
                )
            }
        }
    }
}

@Composable
private fun ActionControlsRow(
    onRenameClick: () -> Unit,
    onTestCastClick: () -> Unit,
    onRefreshClick: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        TvFocusableActionButton(
            label = "本机试播",
            icon = Icons.Rounded.Link,
            onClick = onTestCastClick,
            testTag = "test_cast_button",
            primary = true,
            modifier = Modifier.weight(1.1f)
        )
        TvFocusableActionButton(
            label = "改名",
            icon = Icons.Rounded.Edit,
            onClick = onRenameClick,
            testTag = "rename_device_button",
            modifier = Modifier.weight(0.85f)
        )
        TvFocusableActionButton(
            label = "刷新",
            icon = Icons.Rounded.Refresh,
            onClick = onRefreshClick,
            testTag = "refresh_network_button",
            modifier = Modifier.weight(0.85f)
        )
    }
}

@Composable
private fun MirroringNoticeBanner(
    notice: String?,
    onDismiss: () -> Unit
) {
    AnimatedVisibility(visible = !notice.isNullOrBlank()) {
        if (!notice.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(12.dp))
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("mirroring_notice_banner"),
                shape = RoundedCornerShape(14.dp),
                color = AmberGoldContainer,
                border = BorderStroke(1.dp, AmberGold.copy(alpha = 0.7f))
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = null,
                        tint = AmberGold,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodyMedium,
                        color = AlabasterText,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("dismiss_mirroring_notice")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.action_dismiss),
                            tint = AmberGold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UploadProgressCard(receiverState: ReceiverState) {
    val progress = receiverState.activeUploadProgress
    AnimatedVisibility(visible = progress != null) {
        if (progress != null) {
            Spacer(modifier = Modifier.height(12.dp))
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("upload_progress_card"),
                shape = RoundedCornerShape(14.dp),
                color = IceCyanContainer,
                border = BorderStroke(1.dp, IceCyan.copy(alpha = 0.5f))
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "高速接收中：${receiverState.activeUploadFileName.orEmpty()}",
                            style = MaterialTheme.typography.labelLarge,
                            color = AlabasterText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = String.format(
                                Locale.US,
                                "%d%% · %.1f MB/s",
                                progress,
                                receiverState.transferSpeedMBps
                            ),
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFont),
                            color = IceCyan
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { (progress / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        color = AmberGold,
                        trackColor = ObsidianDeep
                    )
                }
            }
        }
    }
}

@Composable
private fun RenameDeviceDialog(
    currentName: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var input by remember(currentName) { mutableStateOf(currentName) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceCard,
        titleContentColor = AlabasterText,
        textContentColor = SteelMuted,
        title = {
            Text(
                text = "修改电视投屏名称",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column {
                Text(
                    text = "修改后将实时更新 iPhone AirPlay 与 DLNA 列表中显示的设备名。",
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(modifier = Modifier.height(12.dp))
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it.take(28) },
                    singleLine = true,
                    label = { Text("设备名称") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("rename_device_input"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AmberGold,
                        unfocusedBorderColor = SubtleStroke,
                        focusedLabelColor = AmberGold,
                        focusedTextColor = AlabasterText,
                        unfocusedTextColor = AlabasterText
                    )
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(input) },
                modifier = Modifier.testTag("rename_confirm_button")
            ) {
                Text("保存并广播", color = AmberGold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = SteelMuted)
            }
        }
    )
}

@Composable
private fun DirectCastTestDialog(
    onDismiss: () -> Unit,
    onCastUrl: (String) -> Unit,
    onPickLocalMedia: () -> Unit
) {
    var urlInput by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SurfaceCard,
        titleContentColor = AlabasterText,
        textContentColor = SteelMuted,
        title = {
            Text(
                text = "本机 4K/8K 硬解试播",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "输入任意 HLS (.m3u8) / MP4 / FLAC 链接，或直接从本机相册选取视频测试硬件解码播放：",
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    singleLine = true,
                    placeholder = { Text("https://.../stream.m3u8 或 .mp4") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("direct_url_input"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = AmberGold,
                        unfocusedBorderColor = SubtleStroke,
                        focusedTextColor = AlabasterText,
                        unfocusedTextColor = AlabasterText
                    )
                )
                TvFocusableActionButton(
                    label = "从本机相册选择视频 / 照片",
                    icon = Icons.Rounded.PhotoLibrary,
                    onClick = onPickLocalMedia,
                    testTag = "pick_local_media_button",
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (urlInput.isNotBlank()) onCastUrl(urlInput) },
                enabled = urlInput.trim().startsWith("http://") || urlInput.trim().startsWith("https://"),
                modifier = Modifier.testTag("cast_url_confirm_button")
            ) {
                Text("立即播放", color = AmberGold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = SteelMuted)
            }
        }
    )
}
