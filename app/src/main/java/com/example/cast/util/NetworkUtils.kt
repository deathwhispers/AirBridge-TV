package com.example.cast.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import com.example.cast.model.NetworkInfo
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.MessageDigest
import java.util.Collections
import java.util.UUID

object NetworkUtils {

    fun inspectLocalNetwork(context: Context): NetworkInfo {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNetwork = cm?.activeNetwork
        val capabilities = activeNetwork?.let { cm.getNetworkCapabilities(it) }

        val isEthernet = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
        val isWifi = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true

        val ipv4 = findBestLanIpv4Address()

        if (ipv4 == null) {
            return NetworkInfo(
                ipAddress = null,
                interfaceLabel = "未连接局域网",
                isConnected = false,
                isHighSpeedLink = false
            )
        }

        val (label, isHighSpeed) = when {
            isEthernet -> "有线高速以太网" to true
            isWifi -> {
                val freqMhz = readWifiFrequencyMhz(context)
                when {
                    freqMhz >= 4900 -> "5GHz 高速 Wi-Fi" to true
                    freqMhz in 2400..2500 -> "2.4GHz Wi-Fi（建议切 5GHz）" to false
                    else -> "Wi-Fi 局域网" to true
                }
            }
            else -> "局域网已连接" to true
        }

        return NetworkInfo(
            ipAddress = ipv4,
            interfaceLabel = label,
            isConnected = true,
            isHighSpeedLink = isHighSpeed
        )
    }

    @Suppress("DEPRECATION")
    private fun readWifiFrequencyMhz(context: Context): Int {
        return try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            wm?.connectionInfo?.frequency ?: -1
        } catch (_: Throwable) {
            -1
        }
    }

    private fun findBestLanIpv4Address(): String? {
        return try {
            val interfaces = Collections.list(NetworkInterface.getNetworkInterfaces())
            val candidates = mutableListOf<Pair<Int, String>>()

            for (iface in interfaces) {
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                val name = iface.name.lowercase()
                if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("tun") || name.startsWith("ppp")) {
                    continue
                }
                val priority = when {
                    name.startsWith("eth") -> 0
                    name.startsWith("wlan") || name.startsWith("wifi") -> 1
                    else -> 2
                }
                for (addr in Collections.list(iface.inetAddresses)) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        val host = addr.hostAddress ?: continue
                        if (host.startsWith("192.168.") || host.startsWith("10.") || host.startsWith("172.")) {
                            candidates.add(priority to host)
                        } else {
                            candidates.add((priority + 5) to host)
                        }
                    }
                }
            }
            candidates.minByOrNull { it.first }?.second
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Generates a stable, privacy-safe 6-byte device identifier formatted like AA:BB:CC:DD:EE:FF
     * for AirPlay mDNS records without accessing restricted hardware MAC APIs.
     */
    fun getStableAirPlayDeviceId(context: Context): String {
        val seed = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            ?: "${Build.BOARD}-${Build.MODEL}-airbridge"
        val digest = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray())
        val bytes = ByteArray(6) { i -> digest[i] }
        // Set locally administered unicast MAC bits
        bytes[0] = ((bytes[0].toInt() and 0xFE) or 0x02).toByte()
        return bytes.joinToString(":") { "%02X".format(it) }
    }

    fun getStableDeviceUuid(context: Context): String {
        val seed = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            ?: "${Build.BOARD}-${Build.MODEL}-airbridge-dlna"
        return UUID.nameUUIDFromBytes("airbridge-tv-$seed".toByteArray()).toString()
    }
}
