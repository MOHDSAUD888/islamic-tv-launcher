package com.gathin.friendglobe.location.resilient

enum class LocationSource {
    LIVE_PRECISE,
    LIVE_APPROXIMATE,
    CACHED,
    IP_ESTIMATE
}

data class LocationSnapshot(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float?,
    val source: LocationSource,
    val timestampMillis: Long,
    val city: String?,
    val countryCode: String?
)

/**
 * High-level location state exposed by the repository/service layer and mapped to UI state.
 */
sealed interface LocationState {
    data object Loading : LocationState

    data class Available(
        val snapshot: LocationSnapshot,
        val isSystemLocationEnabled: Boolean
    ) : LocationState

    data class Unavailable(
        val isSystemLocationEnabled: Boolean,
        val reason: UnavailableReason
    ) : LocationState
}

enum class UnavailableReason {
    PERMISSION_DENIED,
    LOCATION_DISABLED,
    NO_FIX
}
