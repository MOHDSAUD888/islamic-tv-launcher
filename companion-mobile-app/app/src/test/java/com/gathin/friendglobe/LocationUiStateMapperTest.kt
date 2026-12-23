package com.gathin.friendglobe

import com.gathin.friendglobe.location.resilient.LocationSnapshot
import com.gathin.friendglobe.location.resilient.LocationSource
import com.gathin.friendglobe.location.resilient.LocationState
import com.gathin.friendglobe.location.resilient.LocationUiState
import com.gathin.friendglobe.location.resilient.LocationUiStateMapper
import com.gathin.friendglobe.location.resilient.PermissionFeedback
import com.gathin.friendglobe.location.resilient.UnavailableReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationUiStateMapperTest {

    @Test
    fun mapsAvailableIpEstimateWithNullAccuracyAndPlace() {
        val snap = LocationSnapshot(
            latitude = 12.9716,
            longitude = 77.5946,
            accuracyMeters = 500f,
            source = LocationSource.IP_ESTIMATE,
            timestampMillis = 1_700_000_000_000L,
            city = "Bengaluru",
            countryCode = "IN"
        )

        val mapped = LocationUiStateMapper.map(
            state = LocationState.Available(snap, isSystemLocationEnabled = false),
            previous = LocationUiState(
                permissionFeedback = PermissionFeedback.FOREGROUND_PERMANENTLY_DENIED,
                permissionMessage = "Location permission is blocked."
            ),
            hasFinePermission = false,
            hasCoarsePermission = false,
            hasBackgroundPermission = false,
            isSystemLocationEnabled = false,
            isBackgroundOptIn = false,
            isIpConsentEnabled = true
        )

        assertFalse(mapped.isLoading)
        assertEquals(LocationSource.IP_ESTIMATE, mapped.source)
        assertNull(mapped.accuracyMeters)
        assertEquals("Bengaluru", mapped.city)
        assertEquals("IN", mapped.countryCode)
        assertFalse(mapped.isSystemLocationEnabled)
        assertTrue(mapped.isLocationPermanentlyDenied)
        assertTrue(mapped.showOpenAppSettingsAction)
        assertEquals("Location permission is blocked.", mapped.permissionMessage)
    }

    @Test
    fun clearsPermanentDenialAndStaleMessageWhenAnyLocationPermissionIsGranted() {
        val snap = LocationSnapshot(
            latitude = 28.6139,
            longitude = 77.2090,
            accuracyMeters = 1200f,
            source = LocationSource.LIVE_APPROXIMATE,
            timestampMillis = 1_700_000_000_000L,
            city = null,
            countryCode = null
        )

        val mapped = LocationUiStateMapper.map(
            state = LocationState.Available(snap, isSystemLocationEnabled = true),
            previous = LocationUiState(
                permissionFeedback = PermissionFeedback.FOREGROUND_PERMANENTLY_DENIED,
                permissionMessage = "Location permission is blocked."
            ),
            hasFinePermission = false,
            hasCoarsePermission = true,
            hasBackgroundPermission = false,
            isSystemLocationEnabled = true,
            isBackgroundOptIn = true,
            isIpConsentEnabled = false
        )

        assertFalse(mapped.isLocationPermanentlyDenied)
        assertFalse(mapped.showOpenAppSettingsAction)
        assertNull(mapped.permissionFeedback)
        assertNull(mapped.permissionMessage)
        assertEquals(1200f, mapped.accuracyMeters)
    }

    @Test
    fun backgroundPermanentDenialShowsSettingsWithoutFlaggingForegroundBlocked() {
        val snap = LocationSnapshot(
            latitude = 28.6139,
            longitude = 77.2090,
            accuracyMeters = 12f,
            source = LocationSource.LIVE_PRECISE,
            timestampMillis = 1_700_000_000_000L,
            city = null,
            countryCode = null
        )

        val denied = LocationUiStateMapper.map(
            state = LocationState.Available(snap, isSystemLocationEnabled = true),
            previous = LocationUiState(
                permissionFeedback = PermissionFeedback.BACKGROUND_PERMANENTLY_DENIED,
                permissionMessage = "Allow all the time is blocked."
            ),
            hasFinePermission = true,
            hasCoarsePermission = true,
            hasBackgroundPermission = false,
            isSystemLocationEnabled = true,
            isBackgroundOptIn = true,
            isIpConsentEnabled = false
        )
        assertFalse(denied.isLocationPermanentlyDenied)
        assertTrue(denied.showOpenAppSettingsAction)
        assertEquals("Allow all the time is blocked.", denied.permissionMessage)

        val granted = LocationUiStateMapper.map(
            state = LocationState.Available(snap, isSystemLocationEnabled = true),
            previous = denied,
            hasFinePermission = true,
            hasCoarsePermission = true,
            hasBackgroundPermission = true,
            isSystemLocationEnabled = true,
            isBackgroundOptIn = true,
            isIpConsentEnabled = false
        )
        assertFalse(granted.showOpenAppSettingsAction)
        assertNull(granted.permissionFeedback)
        assertNull(granted.permissionMessage)
    }

    @Test
    fun unavailableClearsCoordinatesAndAccuracy() {
        val prev = LocationUiState(
            isLoading = false,
            source = LocationSource.CACHED,
            latitude = 28.6,
            longitude = 77.2,
            accuracyMeters = 20f,
            timestampMillis = 1_700_000_000_000L
        )

        val mapped = LocationUiStateMapper.map(
            state = LocationState.Unavailable(isSystemLocationEnabled = false, reason = UnavailableReason.LOCATION_DISABLED),
            previous = prev,
            hasFinePermission = true,
            hasCoarsePermission = true,
            hasBackgroundPermission = false,
            isSystemLocationEnabled = false,
            isBackgroundOptIn = false,
            isIpConsentEnabled = false
        )

        assertFalse(mapped.isLoading)
        assertNull(mapped.source)
        assertNull(mapped.latitude)
        assertNull(mapped.longitude)
        assertNull(mapped.accuracyMeters)
        assertEquals(UnavailableReason.LOCATION_DISABLED, mapped.unavailableReason)
    }

    @Test
    fun badgeLabelsAndAgeFormattingAvoidGpsOrNetworkLabels() {
        val now = 1_700_000_180_000L
        val labels = listOf(
            LocationUiStateMapper.sourceBadgeLabel(null, true, null, now),
            LocationUiStateMapper.sourceBadgeLabel(LocationSource.LIVE_PRECISE, false, now, now),
            LocationUiStateMapper.sourceBadgeLabel(LocationSource.LIVE_APPROXIMATE, false, now, now),
            LocationUiStateMapper.sourceBadgeLabel(LocationSource.CACHED, false, now - 180_000L, now),
            LocationUiStateMapper.sourceBadgeLabel(LocationSource.IP_ESTIMATE, false, now, now),
            LocationUiStateMapper.sourceBadgeLabel(null, false, null, now)
        )

        assertEquals("Checking…", labels[0])
        assertEquals("Live · Precise", labels[1])
        assertEquals("Live · Approximate", labels[2])
        assertEquals("Cached · 3m ago", labels[3])
        assertEquals("Approximate · IP", labels[4])
        assertEquals("Unavailable", labels[5])
        labels.forEach { label ->
            assertFalse(label.contains("GPS", ignoreCase = true))
            assertFalse(label.contains("network", ignoreCase = true))
        }

        assertEquals("0s ago", LocationUiStateMapper.formatAgeSeconds(-5L))
        assertEquals("59s ago", LocationUiStateMapper.formatAgeSeconds(59L))
        assertEquals("1m ago", LocationUiStateMapper.formatAgeSeconds(60L))
        assertEquals("59m ago", LocationUiStateMapper.formatAgeSeconds(3_599L))
        assertEquals("1h ago", LocationUiStateMapper.formatAgeSeconds(3_600L))
    }
}
