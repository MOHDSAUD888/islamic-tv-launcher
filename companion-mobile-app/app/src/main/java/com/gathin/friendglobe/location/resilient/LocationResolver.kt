package com.gathin.friendglobe.location.resilient

/**
 * Pure Kotlin fallback resolver selecting the best honest location snapshot using an injected clock.
 *
 * Resolution order:
 * 1. Live fused fix (`LIVE_PRECISE` or `LIVE_APPROXIMATE`).
 * 2. Fresh cached fix (`CACHED`), no older than [maxCacheAgeMillis].
 * 3. City-level IP estimate (`IP_ESTIMATE`), only when [hasIpConsent] is true and age <= [maxIpCacheAgeMillis].
 * 4. `null` ("Location unavailable").
 */
class LocationResolver(
    private val clock: () -> Long = System::currentTimeMillis,
    val maxCacheAgeMillis: Long = DEFAULT_MAX_CACHE_AGE_MS,
    val maxIpCacheAgeMillis: Long = DEFAULT_MAX_IP_AGE_MS
) {
    init {
        require(maxCacheAgeMillis >= 0L) { "maxCacheAgeMillis must be >= 0" }
        require(maxIpCacheAgeMillis >= 0L) { "maxIpCacheAgeMillis must be >= 0" }
    }

    fun resolve(
        live: LocationSnapshot?,
        cached: LocationSnapshot?,
        ipEstimate: LocationSnapshot?,
        hasIpConsent: Boolean
    ): LocationSnapshot? {
        val nowMillis = clock()

        validLive(live)?.let { return it }
        validCached(cached, nowMillis)?.let { return it }

        if (hasIpConsent) {
            validIpEstimate(ipEstimate, nowMillis)?.let { return it }
        }

        return null
    }

    fun pickBestCached(
        fusedLastLocation: LocationSnapshot?,
        localCache: LocationSnapshot?
    ): LocationSnapshot? {
        val nowMillis = clock()
        val first = validCached(fusedLastLocation, nowMillis)
        val second = validCached(localCache, nowMillis)
        return when {
            first == null -> second
            second == null -> first
            first.timestampMillis >= second.timestampMillis -> first
            else -> second
        }
    }

    fun ageMillis(snapshot: LocationSnapshot): Long =
        (clock() - snapshot.timestampMillis).coerceAtLeast(0L)

    private fun validLive(candidate: LocationSnapshot?): LocationSnapshot? {
        if (candidate == null) return null
        if (candidate.source != LocationSource.LIVE_PRECISE &&
            candidate.source != LocationSource.LIVE_APPROXIMATE
        ) {
            return null
        }
        if (!hasValidCoordinates(candidate.latitude, candidate.longitude)) return null
        return candidate.copy(accuracyMeters = sanitizeAccuracy(candidate.accuracyMeters))
    }

    private fun validCached(candidate: LocationSnapshot?, nowMillis: Long): LocationSnapshot? {
        if (candidate == null) return null
        if (candidate.source == LocationSource.IP_ESTIMATE) return null
        if (!hasValidCoordinates(candidate.latitude, candidate.longitude)) return null
        if (!isFresh(candidate.timestampMillis, nowMillis, maxCacheAgeMillis)) return null
        return candidate.copy(
            source = LocationSource.CACHED,
            accuracyMeters = sanitizeAccuracy(candidate.accuracyMeters)
        )
    }

    private fun validIpEstimate(candidate: LocationSnapshot?, nowMillis: Long): LocationSnapshot? {
        if (candidate == null) return null
        if (!hasValidCoordinates(candidate.latitude, candidate.longitude)) return null
        if (!isFresh(candidate.timestampMillis, nowMillis, maxIpCacheAgeMillis)) return null
        return candidate.copy(
            source = LocationSource.IP_ESTIMATE,
            accuracyMeters = null
        )
    }

    private fun isFresh(timestampMillis: Long, nowMillis: Long, maxAgeMillis: Long): Boolean {
        if (timestampMillis <= 0L) return false
        val ageMillis = nowMillis - timestampMillis
        return ageMillis in 0L..maxAgeMillis
    }

    private fun sanitizeAccuracy(accuracyMeters: Float?): Float? =
        accuracyMeters?.takeIf { it.isFinite() && it >= 0f }

    companion object {
        const val DEFAULT_MAX_CACHE_AGE_MS: Long = 10L * 60L * 1_000L
        const val DEFAULT_MAX_IP_AGE_MS: Long = 30L * 60L * 1_000L

        fun hasValidCoordinates(latitude: Double, longitude: Double): Boolean =
            latitude.isFinite() &&
                longitude.isFinite() &&
                latitude in -90.0..90.0 &&
                longitude in -180.0..180.0

        fun permissionToLiveSource(
            hasFineLocation: Boolean,
            hasCoarseLocation: Boolean
        ): LocationSource? = when {
            hasFineLocation -> LocationSource.LIVE_PRECISE
            hasCoarseLocation -> LocationSource.LIVE_APPROXIMATE
            else -> null
        }
    }
}
