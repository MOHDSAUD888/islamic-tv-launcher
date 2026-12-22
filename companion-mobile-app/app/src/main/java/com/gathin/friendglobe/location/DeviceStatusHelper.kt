package com.gathin.friendglobe.location

import android.content.Context
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build

/** Zero-permission reader for Wi-Fi, Mobile Data, and system Location/GPS toggle state. */
data class DeviceStatus(
    val wifiConnected: Boolean,
    val cellConnected: Boolean,
    val gpsEnabled: Boolean
)

object DeviceStatusHelper {

    fun readState(context: Context): DeviceStatus {
        var wifi = false
        var cell = false
        val cm = context.getSystemService(ConnectivityManager::class.java)
        if (cm != null) {
            runCatching {
                @Suppress("DEPRECATION")
                val networks = cm.allNetworks
                for (net in networks) {
                    val caps = cm.getNetworkCapabilities(net) ?: continue
                    val hasNet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    if (!hasNet) continue
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) wifi = true
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) cell = true
                }
            }
        }
        return DeviceStatus(
            wifiConnected = wifi,
            cellConnected = cell,
            gpsEnabled = isGpsEnabled(context)
        )
    }

    fun isGpsEnabled(context: Context): Boolean {
        val lm = context.getSystemService(LocationManager::class.java) ?: return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                lm.isLocationEnabled
            } else {
                lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                    lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
            }
        }.getOrDefault(false)
    }
}
