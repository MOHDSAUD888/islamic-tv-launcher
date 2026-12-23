package com.gathin.friendglobe.data

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import java.util.UUID

/** Local persistence for profile, emoji, vehicle, writeToken, and live tracking telemetry. */
class SessionStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadProfile(): UserProfile? {
        val rawId = prefs.getString(KEY_ID, null)?.takeIf { it.isNotBlank() } ?: return null
        val token = prefs.getString(KEY_TOKEN, null)?.takeIf { it.length >= 24 }
            ?: UserPayloadValidator.generateWriteToken().also {
                prefs.edit().putString(KEY_TOKEN, it).apply()
            }
        return UserProfile(
            snapUserId = UserPayloadValidator.sanitizeKey(rawId),
            displayName = prefs.getString(KEY_NAME, "Friend") ?: "Friend",
            bitmojiAvatarUrl = prefs.getString(KEY_AVATAR, "") ?: "",
            emoji = prefs.getString(KEY_EMOJI, "\uD83D\uDE0E") ?: "\uD83D\uDE0E",
            vehiclePref = prefs.getString(KEY_VEHICLE, "auto") ?: "auto",
            writeToken = token,
            isSharingLocation = prefs.getBoolean(KEY_SHARING, false),
            lat = java.lang.Double.longBitsToDouble(prefs.getLong(KEY_LAT, java.lang.Double.doubleToRawLongBits(0.0))),
            lng = java.lang.Double.longBitsToDouble(prefs.getLong(KEY_LNG, java.lang.Double.doubleToRawLongBits(0.0))),
            speedKmh = java.lang.Double.longBitsToDouble(prefs.getLong(KEY_SPEED, java.lang.Double.doubleToRawLongBits(0.0))),
            batteryPct = prefs.getInt(KEY_BATT, -1),
            btConnected = prefs.getInt(KEY_BT, -1),
            btName = prefs.getString(KEY_BT_NAME, "") ?: "",
            charging = prefs.getInt(KEY_CHARGING, -1),
            ringerMode = prefs.getString(KEY_RINGER, "") ?: "",
            wifiOn = prefs.getInt(KEY_WIFI, -1),
            cellOn = prefs.getInt(KEY_CELL, -1),
            gpsOn = prefs.getInt(KEY_GPS, -1),
            photoData = prefs.getString(KEY_PHOTO, "") ?: "",
            lastUpdated = prefs.getLong(KEY_UPDATED, 0L)
        )
    }

    fun getOrCreateWriteToken(): String {
        val existing = prefs.getString(KEY_TOKEN, null)
        if (!existing.isNullOrBlank() && existing.length >= 24) return existing
        val created = UserPayloadValidator.generateWriteToken()
        prefs.edit().putString(KEY_TOKEN, created).apply()
        return created
    }

    fun saveProfile(profile: UserProfile) {
        val token = profile.writeToken.takeIf { it.length >= 24 } ?: getOrCreateWriteToken()
        prefs.edit()
            .putString(KEY_ID, UserPayloadValidator.sanitizeKey(profile.snapUserId))
            .putString(KEY_NAME, profile.displayName)
            .putString(KEY_AVATAR, profile.bitmojiAvatarUrl)
            .putString(KEY_EMOJI, profile.emoji)
            .putString(KEY_VEHICLE, profile.vehiclePref)
            .putString(KEY_TOKEN, token)
            .putBoolean(KEY_SHARING, profile.isSharingLocation)
            .putLong(KEY_LAT, java.lang.Double.doubleToRawLongBits(profile.lat))
            .putLong(KEY_LNG, java.lang.Double.doubleToRawLongBits(profile.lng))
            .putLong(KEY_SPEED, java.lang.Double.doubleToRawLongBits(profile.speedKmh))
            .putInt(KEY_BATT, profile.batteryPct)
            .putString(KEY_PHOTO, profile.photoData)
            .putLong(KEY_UPDATED, profile.lastUpdated)
            .apply()
    }

    fun setSharingEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHARING, enabled).apply()
    }

    @SuppressLint("HardwareIds")
    fun getDeviceId(): String {
        val androidId = runCatching {
            Settings.Secure.getString(appContext.contentResolver, Settings.Secure.ANDROID_ID).orEmpty()
        }.getOrDefault("")
        val hashed = UserPayloadValidator.hashDeviceId(androidId)
        if (hashed.isNotEmpty()) return hashed
        val existing = prefs.getString(KEY_FALLBACK_DEVICE_ID, null)?.let(UserPayloadValidator::sanitizeDeviceId)
        if (!existing.isNullOrEmpty()) return existing
        val created = UUID.randomUUID().toString().replace("-", "").take(32)
        prefs.edit().putString(KEY_FALLBACK_DEVICE_ID, created).apply()
        return created
    }

    fun isDeviceIdSynced(deviceId: String): Boolean =
        deviceId.isNotEmpty() && prefs.getString(KEY_SYNCED_DEVICE_ID, null) == deviceId

    fun setDeviceIdSynced(deviceId: String) {
        prefs.edit().putString(KEY_SYNCED_DEVICE_ID, deviceId).apply()
    }

    fun isAutoStartDone(): Boolean = prefs.getBoolean(KEY_AUTOSTART_DONE, false)

    fun setAutoStartDone(done: Boolean) {
        prefs.edit().putBoolean(KEY_AUTOSTART_DONE, done).apply()
    }

    fun isRecentsLockDone(): Boolean = prefs.getBoolean(KEY_RECENTS_LOCK_DONE, false)

    fun setRecentsLockDone(done: Boolean) {
        prefs.edit().putBoolean(KEY_RECENTS_LOCK_DONE, done).apply()
    }

    fun updateTelemetry(
        lat: Double,
        lng: Double,
        speedKmh: Double,
        batteryPct: Int,
        btConnected: Int,
        btName: String,
        updatedAt: Long,
        charging: Int = -1,
        ringerMode: String = "",
        wifiOn: Int = -1,
        cellOn: Int = -1,
        gpsOn: Int = -1
    ) {
        prefs.edit()
            .putLong(KEY_LAT, java.lang.Double.doubleToRawLongBits(lat))
            .putLong(KEY_LNG, java.lang.Double.doubleToRawLongBits(lng))
            .putLong(KEY_SPEED, java.lang.Double.doubleToRawLongBits(speedKmh))
            .putInt(KEY_BATT, batteryPct)
            .putInt(KEY_BT, btConnected)
            .putString(KEY_BT_NAME, btName)
            .putInt(KEY_CHARGING, charging)
            .putString(KEY_RINGER, ringerMode)
            .putInt(KEY_WIFI, wifiOn)
            .putInt(KEY_CELL, cellOn)
            .putInt(KEY_GPS, gpsOn)
            .putLong(KEY_UPDATED, updatedAt)
            .apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }

    private companion object {
        const val PREFS_NAME = "friend_globe_session"
        const val KEY_ID = "snap_user_id"
        const val KEY_NAME = "display_name"
        const val KEY_AVATAR = "bitmoji_url"
        const val KEY_EMOJI = "emoji"
        const val KEY_VEHICLE = "vehicle_pref"
        const val KEY_TOKEN = "write_token"
        const val KEY_SHARING = "is_sharing_location"
        const val KEY_LAT = "lat_bits"
        const val KEY_LNG = "lng_bits"
        const val KEY_SPEED = "speed_bits"
        const val KEY_BATT = "battery_pct"
        const val KEY_BT = "bt_connected"
        const val KEY_BT_NAME = "bt_name"
        const val KEY_CHARGING = "charging_state"
        const val KEY_RINGER = "ringer_mode"
        const val KEY_WIFI = "wifi_on"
        const val KEY_CELL = "cell_on"
        const val KEY_GPS = "gps_on"
        const val KEY_PHOTO = "photo_data"
        const val KEY_UPDATED = "last_updated"
        const val KEY_AUTOSTART_DONE = "autostart_done"
        const val KEY_RECENTS_LOCK_DONE = "recents_lock_done"
        const val KEY_FALLBACK_DEVICE_ID = "fallback_device_id"
        const val KEY_SYNCED_DEVICE_ID = "synced_device_id"
    }
}
