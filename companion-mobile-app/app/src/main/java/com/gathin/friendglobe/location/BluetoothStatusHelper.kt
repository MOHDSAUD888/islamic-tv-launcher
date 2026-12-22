package com.gathin.friendglobe.location

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat

/** Reads live Bluetooth connection state (connected / disconnected) safely across Android 8–14. */
object BluetoothStatusHelper {

    data class BtState(val connected: Boolean, val deviceName: String)

    fun hasPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @SuppressLint("MissingPermission")
    fun readState(context: Context): BtState? {
        if (!hasPermission(context)) return null
        return runCatching {
            val mgr = context.getSystemService(BluetoothManager::class.java) ?: return null
            val adapter: BluetoothAdapter = mgr.adapter ?: return BtState(false, "Off")
            if (!adapter.isEnabled) return BtState(false, "Off")

            // 1. Check bonded devices via hidden isConnected() for exact connected device name (A2DP/HFP/ACL).
            val bonded = runCatching { adapter.bondedDevices }.getOrNull().orEmpty()
            for (d in bonded) {
                val isConn = runCatching {
                    val m = d.javaClass.getMethod("isConnected")
                    m.invoke(d) as? Boolean == true
                }.getOrDefault(false)
                if (isConn) {
                    val name = runCatching { d.name }.getOrNull()?.trim().orEmpty()
                    return BtState(true, name.ifEmpty { "Connected" }.take(24))
                }
            }

            // 2. Check supported GATT profile via BluetoothManager (only GATT/GATT_SERVER are valid args).
            val gattDevs: List<BluetoothDevice> =
                runCatching { mgr.getConnectedDevices(BluetoothProfile.GATT) }.getOrDefault(emptyList())
            if (gattDevs.isNotEmpty()) {
                val name = runCatching { gattDevs[0].name }.getOrNull()?.trim().orEmpty()
                return BtState(true, name.ifEmpty { "Connected" }.take(24))
            }

            // 3. Fallback: check classic audio profile connection states on BluetoothAdapter.
            val a2dpConn = runCatching {
                adapter.getProfileConnectionState(BluetoothProfile.A2DP) == BluetoothAdapter.STATE_CONNECTED
            }.getOrDefault(false)
            val headsetConn = runCatching {
                adapter.getProfileConnectionState(BluetoothProfile.HEADSET) == BluetoothAdapter.STATE_CONNECTED
            }.getOrDefault(false)
            if (a2dpConn || headsetConn) {
                return BtState(true, "Connected")
            }

            BtState(false, "")
        }.getOrNull()
    }
}
