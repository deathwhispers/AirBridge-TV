package com.example.cast

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.cast.protocol.AirPlayReceiver
import com.example.cast.protocol.DlnaMediaRenderer
import com.example.cast.protocol.HighSpeedWebCastServer
import com.example.cast.util.NetworkUtils
import com.example.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Foreground mediaPlayback service keeping AirPlay mDNS, DLNA SSDP/SOAP,
 * and High-Speed Web Cast servers continuously reachable on Huawei Smart Screen SE & Android TV.
 */
class CastReceiverService : Service() {

    companion object {
        const val ACTION_START = "com.example.cast.ACTION_START"
        const val ACTION_REFRESH = "com.example.cast.ACTION_REFRESH"
        const val ACTION_STOP = "com.example.cast.ACTION_STOP"
        private const val CHANNEL_ID = "airbridge_cast_receiver"
        private const val NOTIFICATION_ID = 7001

        fun start(context: Context) {
            val intent = Intent(context, CastReceiverService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun refresh(context: Context) {
            val intent = Intent(context, CastReceiverService::class.java).apply {
                action = ACTION_REFRESH
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var airPlayReceiver: AirPlayReceiver
    private lateinit var dlnaMediaRenderer: DlnaMediaRenderer
    private lateinit var webCastServer: HighSpeedWebCastServer

    private var multicastLock: WifiManager.MulticastLock? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var currentDeviceName: String = SettingsRepository.DEFAULT_DEVICE_NAME

    override fun onCreate() {
        super.onCreate()
        settingsRepository = SettingsRepository(applicationContext)
        airPlayReceiver = AirPlayReceiver(applicationContext, serviceScope)
        dlnaMediaRenderer = DlnaMediaRenderer(applicationContext, serviceScope)
        webCastServer = HighSpeedWebCastServer(applicationContext, serviceScope)

        acquireLocks()
        promoteToForeground()

        serviceScope.launch {
            settingsRepository.deviceNameFlow
                .distinctUntilChanged()
                .collect { name ->
                    currentDeviceName = name
                    CastSessionCoordinator.updateDeviceName(name)
                    restartProtocols()
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopAllProtocols()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_REFRESH -> {
                promoteToForeground()
                serviceScope.launch { restartProtocols() }
            }
            else -> {
                promoteToForeground()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopAllProtocols()
        releaseLocks()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun restartProtocols() {
        val networkInfo = NetworkUtils.inspectLocalNetwork(applicationContext)
        CastSessionCoordinator.updateNetworkInfo(networkInfo)
        val ip = networkInfo.ipAddress
        if (!networkInfo.isConnected || ip.isNullOrBlank()) {
            stopAllProtocols()
            return
        }
        airPlayReceiver.start(currentDeviceName)
        dlnaMediaRenderer.start(currentDeviceName, ip)
        webCastServer.start(ip)
    }

    private fun stopAllProtocols() {
        airPlayReceiver.stop()
        dlnaMediaRenderer.stop()
        webCastServer.stop()
    }

    private fun acquireLocks() {
        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            multicastLock = wm?.createMulticastLock("AirBridgeMulticastLock")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Throwable) {
        }
        try {
            val pm = applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AirBridgeTV::CastReceiverLock")?.apply {
                setReferenceCounted(false)
                acquire(6 * 60 * 60 * 1000L)
            }
        } catch (_: Throwable) {
        }
    }

    private fun releaseLocks() {
        try {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        } catch (_: Throwable) {
        }
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Throwable) {
        }
    }

    private fun promoteToForeground() {
        createNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "AirBridge TV 投屏接收服务",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "保持 AirPlay、DLNA 与局域网 4K/8K 投屏服务在线"
            }
            manager?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.app_name))
            .setContentText("正在等待 iPhone 投屏（AirPlay / DLNA / 扫码直传）")
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }
}
