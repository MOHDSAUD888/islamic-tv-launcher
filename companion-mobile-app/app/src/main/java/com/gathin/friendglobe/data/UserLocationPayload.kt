package com.gathin.friendglobe.data

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

/**
 * Local + Firebase profile for the dedicated Friend Globe tracker app.
 * Syncs directly to `/friendRegistry/{uid}` and `/owntracks/{uid}/{writeToken}` so the TV launcher
 * renders Android dedicated app users and iPhone OwnTracks users identically.
 */
data class UserProfile(
    val snapUserId: String,
    val displayName: String,
    val bitmojiAvatarUrl: String = "",
    val emoji: String = "\uD83D\uDE0E",
    val vehiclePref: String = "auto",
    val writeToken: String = "",
    val isSharingLocation: Boolean = false,
    val lat: Double = 0.0,
    val lng: Double = 0.0,
    val speedKmh: Double = 0.0,
    val batteryPct: Int = -1,
    val btConnected: Int = -1, // -1 unknown, 0 disconnected, 1 connected
    val btName: String = "",
    val charging: Int = -1, // -1 unknown, 0 battery, 1 charging
    val ringerMode: String = "", // "", "silent", "vibrate", "normal"
    val wifiOn: Int = -1, // -1 unknown, 0 off/disconnected, 1 connected
    val cellOn: Int = -1, // -1 unknown, 0 off/disconnected, 1 connected
    val gpsOn: Int = -1, // -1 unknown, 0 off, 1 on
    val photoData: String = "", // optional compact data:image/jpeg;base64,... avatar
    val lastUpdated: Long = 0L
)

object UserPayloadValidator {
    private val rng = SecureRandom()

    fun generateWriteToken(): String {
        val bytes = ByteArray(18)
        rng.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /** Converts any raw ID into a safe single-segment Firebase RTDB key. */
    fun sanitizeKey(rawId: String): String =
        rawId.trim()
            .replace('+', '-')
            .replace('/', '_')
            .replace(Regex("[.#$\\[\\]=]"), "")
            .take(128)
            .ifEmpty { "user" }

    fun initials(name: String): String {
        val parts = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return "FG"
        if (parts.size == 1) return parts[0].take(2).uppercase(Locale.US)
        return (parts[0].take(1) + parts[1].take(1)).uppercase(Locale.US)
    }

    fun buildProfileMap(
        displayName: String,
        bitmojiAvatarUrl: String,
        lat: Double,
        lng: Double,
        isSharingLocation: Boolean,
        lastUpdatedValue: Any
    ): Map<String, Any> {
        val safeName = displayName.trim().ifEmpty { "Friend" }.take(64)
        val safeUrl = bitmojiAvatarUrl.trim().takeIf { it.startsWith("https://") }?.take(512).orEmpty()
        return mapOf(
            "displayName" to safeName,
            "bitmojiAvatarUrl" to safeUrl,
            "lat" to lat.coerceIn(-90.0, 90.0),
            "lng" to lng.coerceIn(-180.0, 180.0),
            "isSharingLocation" to isSharingLocation,
            "lastUpdated" to lastUpdatedValue
        )
    }

    /** Produces a deterministic 32-char lowercase hex hash so raw ANDROID_ID never leaves the device. */
    fun hashDeviceId(rawId: String): String {
        val clean = rawId.trim().lowercase(Locale.US)
        if (clean.isEmpty() || clean == "9774d56d682e549c") return ""
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("friendglobe:$clean".toByteArray(Charsets.UTF_8))
        return digest.take(16).joinToString("") { "%02x".format(it) }
    }

    /** Sanitizes an already-hashed or persisted deviceId for RTDB validation (<= 64 chars). */
    fun sanitizeDeviceId(rawId: String): String =
        rawId.trim().lowercase(Locale.US).replace(Regex("[^a-z0-9_-]"), "").take(64)

    fun buildRegistryMap(
        displayName: String,
        emoji: String,
        vehiclePref: String,
        writeToken: String,
        isSharingLocation: Boolean,
        updatedAtValue: Any,
        photoData: String = "",
        deviceId: String = ""
    ): Map<String, Any> {
        val safeName = displayName.trim().ifEmpty { "Friend" }.take(64)
        val safeEmoji = emoji.trim().ifEmpty { "\uD83D\uDE0E" }.take(16)
        val safeVehicle = vehiclePref.trim().lowercase(Locale.US).ifEmpty { "auto" }.take(16)
        val safePhoto = photoData.trim().takeIf {
            it.startsWith("data:image/") && it.length <= 24_000
        }.orEmpty()
        val safeDeviceId = sanitizeDeviceId(deviceId)
        val map = mutableMapOf<String, Any>(
            "displayName" to safeName,
            "emoji" to safeEmoji,
            "vehiclePref" to safeVehicle,
            "photoData" to safePhoto,
            "writeToken" to writeToken,
            "isSharingLocation" to isSharingLocation,
            "updatedAt" to updatedAtValue
        )
        if (safeDeviceId.isNotEmpty()) map["deviceId"] = safeDeviceId
        return map
    }

    fun buildLocationPing(
        displayName: String,
        lat: Double,
        lng: Double,
        speedKmh: Double,
        bearingDeg: Double,
        accuracyM: Int,
        batteryPct: Int,
        btConnected: Boolean? = null,
        btName: String = "",
        charging: Boolean? = null,
        ringerMode: String = "",
        wifiConnected: Boolean? = null,
        cellConnected: Boolean? = null,
        gpsEnabled: Boolean? = null,
        timestampSec: Long
    ): Map<String, Any> {
        val map = mutableMapOf<String, Any>(
            "_type" to "location",
            "platform" to "android",
            "lat" to lat.coerceIn(-90.0, 90.0),
            "lon" to lng.coerceIn(-180.0, 180.0),
            "tst" to timestampSec,
            "vel" to speedKmh.coerceIn(0.0, 250.0).toInt(),
            "cog" to ((bearingDeg % 360.0 + 360.0) % 360.0).toInt(),
            "acc" to accuracyM.coerceAtLeast(0),
            "tid" to initials(displayName)
        )
        if (batteryPct in 0..100) map["batt"] = batteryPct
        if (btConnected != null) {
            map["bt"] = btConnected
            if (btName.isNotBlank()) map["btName"] = btName.trim().take(24)
        }
        if (charging != null) map["chg"] = charging
        if (wifiConnected != null) map["wifi"] = wifiConnected
        if (cellConnected != null) map["cell"] = cellConnected
        if (gpsEnabled != null) map["gps"] = gpsEnabled
        val safeRinger = ringerMode.trim().lowercase(Locale.US)
        if (safeRinger == "silent" || safeRinger == "vibrate" || safeRinger == "normal") {
            map["ringer"] = safeRinger
        }
        return map
    }
}
