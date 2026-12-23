package com.gathin.friendglobe

import com.gathin.friendglobe.location.LocationSyncWorker
import com.gathin.friendglobe.location.LocationTrackingService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationSyncReliabilityTest {

    @Test
    fun hasCachedCoordinatesRejectsZeroOutOfRangeAndNonFinite() {
        assertFalse(LocationSyncWorker.hasCachedCoordinates(0.0, 0.0))
        assertFalse(LocationSyncWorker.hasCachedCoordinates(95.0, 80.0))
        assertFalse(LocationSyncWorker.hasCachedCoordinates(26.0, -181.0))
        assertFalse(LocationSyncWorker.hasCachedCoordinates(Double.NaN, 80.0))
        assertFalse(LocationSyncWorker.hasCachedCoordinates(26.0, Double.POSITIVE_INFINITY))
        assertTrue(LocationSyncWorker.hasCachedCoordinates(26.8467, 80.9462))
        assertTrue(LocationSyncWorker.hasCachedCoordinates(0.0, 80.9462))
    }

    @Test
    fun nextHeartbeatDelayMsSchedulesRemainingTimeInsteadOfSkippingTick() {
        assertEquals(0L, LocationTrackingService.nextHeartbeatDelayMs(0L, 100_000L, 30_000L))
        assertEquals(0L, LocationTrackingService.nextHeartbeatDelayMs(70_000L, 100_000L, 30_000L))
        assertEquals(0L, LocationTrackingService.nextHeartbeatDelayMs(60_000L, 100_000L, 30_000L))
        assertEquals(1_000L, LocationTrackingService.nextHeartbeatDelayMs(70_952L, 100_000L, 30_000L))
        assertEquals(10_000L, LocationTrackingService.nextHeartbeatDelayMs(80_000L, 100_000L, 30_000L))
        assertEquals(30_000L, LocationTrackingService.nextHeartbeatDelayMs(105_000L, 100_000L, 30_000L))
    }
}
