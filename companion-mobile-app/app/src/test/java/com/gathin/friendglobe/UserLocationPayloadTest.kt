package com.gathin.friendglobe

import com.gathin.friendglobe.data.UserPayloadValidator
import org.junit.Assert.assertEquals
import org.junit.Test

class UserLocationPayloadTest {

    @Test
    fun payloadClampsCoordinatesAndSanitizesAvatarUrl() {
        val map = UserPayloadValidator.buildProfileMap(
            displayName = "   Saud   ",
            bitmojiAvatarUrl = "http://insecure.example.com/a.png",
            lat = 123.0,
            lng = -240.0,
            isSharingLocation = true,
            lastUpdatedValue = 1797020000000L
        )
        assertEquals("Saud", map["displayName"])
        assertEquals("", map["bitmojiAvatarUrl"])
        assertEquals(90.0, map["lat"] as Double, 0.0001)
        assertEquals(-180.0, map["lng"] as Double, 0.0001)
        assertEquals(true, map["isSharingLocation"])
        assertEquals(1797020000000L, map["lastUpdated"])
    }

    @Test
    fun payloadKeepsValidHttpsBitmojiUrl() {
        val url = "https://sdk.bitmoji.com/render/panel/avatar.png"
        val map = UserPayloadValidator.buildProfileMap(
            displayName = "",
            bitmojiAvatarUrl = url,
            lat = 26.8467,
            lng = 80.9462,
            isSharingLocation = false,
            lastUpdatedValue = 1L
        )
        assertEquals("Friend", map["displayName"])
        assertEquals(url, map["bitmojiAvatarUrl"])
    }

    @Test
    fun sanitizeKeyRemovesFirebasePathDelimiters() {
        val raw = "CAESIGk+DOKo8Wcxhl+oAwPI7QUH/2A2d0oHL9fRQsN09q0e="
        assertEquals(
            "CAESIGk-DOKo8Wcxhl-oAwPI7QUH_2A2d0oHL9fRQsN09q0e",
            UserPayloadValidator.sanitizeKey(raw)
        )
    }

    @Test
    fun buildRegistryAndPingMatchOwnTracksSchema() {
        val token = UserPayloadValidator.generateWriteToken()
        assertEquals(36, token.length)
        val devHash = UserPayloadValidator.hashDeviceId("A1B2C3D4E5F60708")
        assertEquals(32, devHash.length)
        assertEquals(devHash, UserPayloadValidator.hashDeviceId("  a1b2c3d4e5f60708 "))
        assertEquals("", UserPayloadValidator.hashDeviceId("9774d56d682e549c"))
        val regWithDev = UserPayloadValidator.buildRegistryMap(
            "Saud Khan", "\uD83E\uDD81", "bike", token, true, 100L, deviceId = devHash
        )
        assertEquals(devHash, regWithDev["deviceId"])

        val reg = UserPayloadValidator.buildRegistryMap("Saud Khan", "\uD83E\uDD81", "bike", token, true, 100L)
        assertEquals("Saud Khan", reg["displayName"])
        assertEquals("\uD83E\uDD81", reg["emoji"])
        assertEquals("bike", reg["vehiclePref"])
        assertEquals(true, reg["isSharingLocation"])
        assertEquals(null, reg["deviceId"])

        val ping = UserPayloadValidator.buildLocationPing(
            displayName = "Saud Khan",
            lat = 26.86,
            lng = 80.90,
            speedKmh = 42.5,
            bearingDeg = 180.0,
            accuracyM = 12,
            batteryPct = 88,
            btConnected = true,
            btName = "OnePlus Buds",
            charging = true,
            ringerMode = "silent",
            timestampSec = 1797875238L
        )
        assertEquals("location", ping["_type"])
        assertEquals("android", ping["platform"])
        assertEquals("SK", ping["tid"])
        assertEquals(42, ping["vel"])
        assertEquals(88, ping["batt"])
        assertEquals(true, ping["bt"])
        assertEquals("OnePlus Buds", ping["btName"])
        assertEquals(true, ping["chg"])
        assertEquals("silent", ping["ringer"])
        assertEquals(1797875238L, ping["tst"])
    }
}
