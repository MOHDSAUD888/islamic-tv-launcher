package com.gathin.friendglobe

import android.content.Intent
import com.gathin.friendglobe.location.resilient.LocationForegroundService
import com.gathin.friendglobe.location.resilient.LocationSnapshot
import com.gathin.friendglobe.location.resilient.LocationSource
import com.gathin.friendglobe.location.resilient.LocationState
import com.gathin.friendglobe.location.resilient.UnavailableReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResilientLocationServiceLogicTest {

    @Test
    fun canRestartDirectlyOnBootRequiresOptInAndBothPermissions() {
        assertTrue(
            LocationForegroundService.canRestartDirectlyOnBoot(
                optedIn = true,
                hasAnyLocationPermission = true,
                hasBackgroundLocationPermission = true
            )
        )
        assertFalse(
            LocationForegroundService.canRestartDirectlyOnBoot(
                optedIn = false,
                hasAnyLocationPermission = true,
                hasBackgroundLocationPermission = true
            )
        )
        assertFalse(
            LocationForegroundService.canRestartDirectlyOnBoot(
                optedIn = true,
                hasAnyLocationPermission = false,
                hasBackgroundLocationPermission = true
            )
        )
        assertFalse(
            LocationForegroundService.canRestartDirectlyOnBoot(
                optedIn = true,
                hasAnyLocationPermission = true,
                hasBackgroundLocationPermission = false
            )
        )
    }

    @Test
    fun isSupportedBootActionAcceptsBootCompletedOnly() {
        assertTrue(LocationForegroundService.isSupportedBootAction(Intent.ACTION_BOOT_COMPLETED))
        assertFalse(LocationForegroundService.isSupportedBootAction(null))
        assertFalse(LocationForegroundService.isSupportedBootAction(""))
        assertFalse(LocationForegroundService.isSupportedBootAction("android.intent.action.LOCKED_BOOT_COMPLETED"))
        assertFalse(LocationForegroundService.isSupportedBootAction("com.gathin.friendglobe.OTHER"))
    }

    @Test
    fun notificationTextNeverMentionsGpsOrNetworkAndFormatsAllStates() {
        val base = LocationSnapshot(
            latitude = 28.6139,
            longitude = 77.2090,
            accuracyMeters = 10f,
            source = LocationSource.LIVE_PRECISE,
            timestampMillis = 1_700_000_000_000L,
            city = "New Delhi",
            countryCode = "IN"
        )
        val texts = listOf(
            LocationForegroundService.notificationTextForState(LocationState.Loading),
            LocationForegroundService.notificationTextForState(LocationState.Available(base, true)),
            LocationForegroundService.notificationTextForState(
                LocationState.Available(base.copy(source = LocationSource.LIVE_APPROXIMATE), true)
            ),
            LocationForegroundService.notificationTextForState(
                LocationState.Available(base.copy(source = LocationSource.CACHED), false)
            ),
            LocationForegroundService.notificationTextForState(
                LocationState.Available(base.copy(source = LocationSource.IP_ESTIMATE, accuracyMeters = null), false)
            ),
            LocationForegroundService.notificationTextForState(
                LocationState.Unavailable(true, UnavailableReason.PERMISSION_DENIED)
            ),
            LocationForegroundService.notificationTextForState(
                LocationState.Unavailable(false, UnavailableReason.LOCATION_DISABLED)
            ),
            LocationForegroundService.notificationTextForState(
                LocationState.Unavailable(true, UnavailableReason.NO_FIX)
            )
        )

        assertEquals("Live (precise) location ready", texts[1])
        assertEquals("Live (approximate) location ready", texts[2])
        assertEquals("Using recent cached location", texts[3])
        assertEquals("Approximate IP location: New Delhi, IN", texts[4])
        texts.forEach { text ->
            assertFalse("Should not label GPS: $text", text.contains("GPS", ignoreCase = true))
            assertFalse("Should not label network: $text", text.contains("network", ignoreCase = true))
        }
    }
}
