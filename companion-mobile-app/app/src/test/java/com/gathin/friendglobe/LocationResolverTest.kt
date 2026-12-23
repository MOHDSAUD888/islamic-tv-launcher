package com.gathin.friendglobe

import com.gathin.friendglobe.location.resilient.LocationResolver
import com.gathin.friendglobe.location.resilient.LocationSnapshot
import com.gathin.friendglobe.location.resilient.LocationSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationResolverTest {

    private var nowMillis: Long = 1_700_000_000_000L
    private val resolver = LocationResolver(
        clock = { nowMillis },
        maxCacheAgeMillis = 10L * 60L * 1_000L,
        maxIpCacheAgeMillis = 30L * 60L * 1_000L
    )

    private fun snapshot(
        lat: Double = 28.6139,
        lng: Double = 77.2090,
        accuracy: Float? = 12.5f,
        source: LocationSource = LocationSource.LIVE_PRECISE,
        timestampMillis: Long = nowMillis,
        city: String? = null,
        countryCode: String? = null
    ) = LocationSnapshot(
        latitude = lat,
        longitude = lng,
        accuracyMeters = accuracy,
        source = source,
        timestampMillis = timestampMillis,
        city = city,
        countryCode = countryCode
    )

    @Test
    fun liveBeatsCachedAndIpEvenWithConsent() {
        val live = snapshot(lat = 28.6, lng = 77.2, accuracy = 8f, source = LocationSource.LIVE_PRECISE, timestampMillis = nowMillis - 5_000L)
        val cached = snapshot(lat = 19.0, lng = 72.8, accuracy = 25f, source = LocationSource.CACHED, timestampMillis = nowMillis)
        val ip = snapshot(lat = 12.9, lng = 77.5, accuracy = null, source = LocationSource.IP_ESTIMATE, timestampMillis = nowMillis, city = "Bengaluru", countryCode = "IN")

        val result = resolver.resolve(live = live, cached = cached, ipEstimate = ip, hasIpConsent = true)

        assertEquals(live, result)
    }

    @Test
    fun liveApproximatePreservedAndBeatsCache() {
        val liveApprox = snapshot(lat = 28.6, lng = 77.2, accuracy = 1500f, source = LocationSource.LIVE_APPROXIMATE)
        val cached = snapshot(lat = 19.0, lng = 72.8, accuracy = 10f, source = LocationSource.CACHED)

        val result = resolver.resolve(live = liveApprox, cached = cached, ipEstimate = null, hasIpConsent = false)

        assertEquals(LocationSource.LIVE_APPROXIMATE, result?.source)
        assertEquals(1500f, result?.accuracyMeters)
    }

    @Test
    fun invalidLiveFallsBackToValidCached() {
        val nanLive = snapshot(lat = Double.NaN, lng = 77.2, source = LocationSource.LIVE_PRECISE)
        val wrongSourceLive = snapshot(lat = 28.6, lng = 77.2, source = LocationSource.CACHED)
        val cached = snapshot(lat = 19.0, lng = 72.8, accuracy = 30f, source = LocationSource.LIVE_PRECISE, timestampMillis = nowMillis - 60_000L)

        val fromNan = resolver.resolve(live = nanLive, cached = cached, ipEstimate = null, hasIpConsent = false)
        val fromWrongSource = resolver.resolve(live = wrongSourceLive, cached = cached, ipEstimate = null, hasIpConsent = false)

        assertEquals(LocationSource.CACHED, fromNan?.source)
        assertEquals(19.0, fromNan?.latitude ?: 0.0, 0.0)
        assertEquals(LocationSource.CACHED, fromWrongSource?.source)
    }

    @Test
    fun expiredCacheIsIgnoredAndExactBoundaryIsAccepted() {
        val atBoundary = snapshot(source = LocationSource.CACHED, timestampMillis = nowMillis - resolver.maxCacheAgeMillis)
        val expired = snapshot(source = LocationSource.CACHED, timestampMillis = nowMillis - resolver.maxCacheAgeMillis - 1L)
        val futureDated = snapshot(source = LocationSource.CACHED, timestampMillis = nowMillis + 1L)
        val zeroTimestamp = snapshot(source = LocationSource.CACHED, timestampMillis = 0L)

        assertEquals(LocationSource.CACHED, resolver.resolve(null, atBoundary, null, false)?.source)
        assertNull(resolver.resolve(null, expired, null, false))
        assertNull(resolver.resolve(null, futureDated, null, false))
        assertNull(resolver.resolve(null, zeroTimestamp, null, false))
    }

    @Test
    fun ipEstimateUsedOnlyLastAndOnlyWithConsent() {
        val cached = snapshot(lat = 19.0, lng = 72.8, source = LocationSource.CACHED, timestampMillis = nowMillis - 120_000L)
        val ip = snapshot(lat = 12.97, lng = 77.59, accuracy = 999f, source = LocationSource.IP_ESTIMATE, timestampMillis = nowMillis, city = "Bengaluru", countryCode = "IN")

        val withFreshCache = resolver.resolve(live = null, cached = cached, ipEstimate = ip, hasIpConsent = true)
        assertEquals(LocationSource.CACHED, withFreshCache?.source)

        val expiredCache = cached.copy(timestampMillis = nowMillis - resolver.maxCacheAgeMillis - 1L)
        val withoutConsent = resolver.resolve(live = null, cached = expiredCache, ipEstimate = ip, hasIpConsent = false)
        assertNull(withoutConsent)

        val withConsent = resolver.resolve(live = null, cached = expiredCache, ipEstimate = ip, hasIpConsent = true)
        assertEquals(LocationSource.IP_ESTIMATE, withConsent?.source)
        assertNull(withConsent?.accuracyMeters)
        assertEquals("Bengaluru", withConsent?.city)
        assertEquals("IN", withConsent?.countryCode)
    }

    @Test
    fun expiredOrInvalidIpEstimateIsIgnoredEvenWithConsent() {
        val expiredIp = snapshot(source = LocationSource.IP_ESTIMATE, timestampMillis = nowMillis - resolver.maxIpCacheAgeMillis - 1L)
        val outOfRangeIp = snapshot(lat = 95.0, lng = 10.0, source = LocationSource.IP_ESTIMATE, timestampMillis = nowMillis)
        val futureIp = snapshot(source = LocationSource.IP_ESTIMATE, timestampMillis = nowMillis + 100L)

        assertNull(resolver.resolve(null, null, expiredIp, hasIpConsent = true))
        assertNull(resolver.resolve(null, null, outOfRangeIp, hasIpConsent = true))
        assertNull(resolver.resolve(null, null, futureIp, hasIpConsent = true))
    }

    @Test
    fun ipSnapshotCannotBePromotedThroughCachedSlot() {
        val ipInCacheSlot = snapshot(source = LocationSource.IP_ESTIMATE, timestampMillis = nowMillis, accuracy = null)

        val result = resolver.resolve(live = null, cached = ipInCacheSlot, ipEstimate = null, hasIpConsent = false)

        assertNull(result)
    }

    @Test
    fun allEmptyReturnsNull() {
        assertNull(resolver.resolve(live = null, cached = null, ipEstimate = null, hasIpConsent = false))
        assertNull(resolver.resolve(live = null, cached = null, ipEstimate = null, hasIpConsent = true))
    }

    @Test
    fun pickBestCachedChoosesNewestFreshNonIpCandidate() {
        val olderFused = snapshot(lat = 10.0, lng = 20.0, source = LocationSource.LIVE_PRECISE, timestampMillis = nowMillis - 180_000L)
        val newerLocal = snapshot(lat = 11.0, lng = 21.0, source = LocationSource.CACHED, timestampMillis = nowMillis - 60_000L)
        val expiredNewer = snapshot(lat = 12.0, lng = 22.0, source = LocationSource.CACHED, timestampMillis = nowMillis - resolver.maxCacheAgeMillis - 1L)

        val best = resolver.pickBestCached(olderFused, newerLocal)
        assertEquals(11.0, best?.latitude ?: 0.0, 0.0)
        assertEquals(LocationSource.CACHED, best?.source)

        val fallbackToFused = resolver.pickBestCached(olderFused, expiredNewer)
        assertEquals(10.0, fallbackToFused?.latitude ?: 0.0, 0.0)
        assertEquals(LocationSource.CACHED, fallbackToFused?.source)
    }

    @Test
    fun sanitizeAccuracyDropsNegativeAndNonFiniteValues() {
        val negative = snapshot(accuracy = -3f, source = LocationSource.LIVE_PRECISE)
        val infinite = snapshot(accuracy = Float.POSITIVE_INFINITY, source = LocationSource.LIVE_PRECISE)
        val nan = snapshot(accuracy = Float.NaN, source = LocationSource.CACHED)
        val zero = snapshot(accuracy = 0f, source = LocationSource.LIVE_PRECISE)

        assertNull(resolver.resolve(negative, null, null, false)?.accuracyMeters)
        assertNull(resolver.resolve(infinite, null, null, false)?.accuracyMeters)
        assertNull(resolver.resolve(null, nan, null, false)?.accuracyMeters)
        assertEquals(0f, resolver.resolve(zero, null, null, false)?.accuracyMeters)
    }

    @Test
    fun permissionToLiveSourceFollowsGrantedPermission() {
        assertEquals(LocationSource.LIVE_PRECISE, LocationResolver.permissionToLiveSource(true, true))
        assertEquals(LocationSource.LIVE_PRECISE, LocationResolver.permissionToLiveSource(true, false))
        assertEquals(LocationSource.LIVE_APPROXIMATE, LocationResolver.permissionToLiveSource(false, true))
        assertNull(LocationResolver.permissionToLiveSource(false, false))
    }

    @Test
    fun ageMillisReflectsInjectedClockAndNeverGoesNegative() {
        val past = snapshot(timestampMillis = nowMillis - 45_000L)
        val future = snapshot(timestampMillis = nowMillis + 5_000L)

        assertEquals(45_000L, resolver.ageMillis(past))
        assertEquals(0L, resolver.ageMillis(future))
    }

    @Test
    fun constructorRejectsNegativeMaxAges() {
        val badCache = runCatching { LocationResolver(maxCacheAgeMillis = -1L) }.isFailure
        val badIp = runCatching { LocationResolver(maxIpCacheAgeMillis = -1L) }.isFailure
        assertTrue(badCache)
        assertTrue(badIp)
    }
}
