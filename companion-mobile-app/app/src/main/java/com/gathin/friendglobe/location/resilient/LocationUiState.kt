package com.gathin.friendglobe.location.resilient

enum class PermissionFeedback {
    FOREGROUND_DENIED,
    FOREGROUND_PERMANENTLY_DENIED,
    BACKGROUND_DENIED,
    BACKGROUND_PERMANENTLY_DENIED,
    APPROX_ONLY,
    NOTIF_DENIED,
    BG_START_FAILED
}

/**
 * UI state exposed as `StateFlow<LocationUiState>` by `MainViewModel`.
 * UI components never call `LocationManager` directly.
 */
data class LocationUiState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val source: LocationSource? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val accuracyMeters: Float? = null,
    val timestampMillis: Long? = null,
    val city: String? = null,
    val countryCode: String? = null,
    val isSystemLocationEnabled: Boolean = true,
    val unavailableReason: UnavailableReason? = null,
    val hasFinePermission: Boolean = false,
    val hasCoarsePermission: Boolean = false,
    val hasBackgroundPermission: Boolean = false,
    val isBackgroundOptIn: Boolean = false,
    val isIpConsentEnabled: Boolean = false,
    val permissionFeedback: PermissionFeedback? = null,
    val permissionMessage: String? = null,
    val isLocationPermanentlyDenied: Boolean = false,
    val showOpenAppSettingsAction: Boolean = false
)

object LocationUiStateMapper {

    fun map(
        state: LocationState,
        previous: LocationUiState,
        hasFinePermission: Boolean,
        hasCoarsePermission: Boolean,
        hasBackgroundPermission: Boolean,
        isSystemLocationEnabled: Boolean,
        isBackgroundOptIn: Boolean,
        isIpConsentEnabled: Boolean,
        isRefreshing: Boolean = previous.isRefreshing
    ): LocationUiState {
        val hasAnyPerm = hasFinePermission || hasCoarsePermission
        val feedback = resolveFeedback(
            feedback = previous.permissionFeedback,
            hasFinePermission = hasFinePermission,
            hasAnyPermission = hasAnyPerm,
            hasBackgroundPermission = hasBackgroundPermission,
            isBackgroundOptIn = isBackgroundOptIn
        )
        val message = if (feedback == previous.permissionFeedback) previous.permissionMessage else null
        val fgPermanentlyDenied = feedback == PermissionFeedback.FOREGROUND_PERMANENTLY_DENIED
        val showSettings = fgPermanentlyDenied ||
            feedback == PermissionFeedback.BACKGROUND_PERMANENTLY_DENIED

        return when (state) {
            LocationState.Loading -> previous.copy(
                isLoading = true,
                isRefreshing = isRefreshing,
                isSystemLocationEnabled = isSystemLocationEnabled,
                hasFinePermission = hasFinePermission,
                hasCoarsePermission = hasCoarsePermission,
                hasBackgroundPermission = hasBackgroundPermission,
                isBackgroundOptIn = isBackgroundOptIn,
                isIpConsentEnabled = isIpConsentEnabled,
                permissionFeedback = feedback,
                permissionMessage = message,
                isLocationPermanentlyDenied = fgPermanentlyDenied,
                showOpenAppSettingsAction = showSettings
            )

            is LocationState.Available -> {
                val snap = state.snapshot
                val honestAccuracy = if (snap.source == LocationSource.IP_ESTIMATE) null else snap.accuracyMeters
                previous.copy(
                    isLoading = false,
                    isRefreshing = isRefreshing,
                    source = snap.source,
                    latitude = snap.latitude,
                    longitude = snap.longitude,
                    accuracyMeters = honestAccuracy,
                    timestampMillis = snap.timestampMillis,
                    city = snap.city,
                    countryCode = snap.countryCode,
                    isSystemLocationEnabled = state.isSystemLocationEnabled,
                    unavailableReason = null,
                    hasFinePermission = hasFinePermission,
                    hasCoarsePermission = hasCoarsePermission,
                    hasBackgroundPermission = hasBackgroundPermission,
                    isBackgroundOptIn = isBackgroundOptIn,
                    isIpConsentEnabled = isIpConsentEnabled,
                    permissionFeedback = feedback,
                    permissionMessage = message,
                    isLocationPermanentlyDenied = fgPermanentlyDenied,
                    showOpenAppSettingsAction = showSettings
                )
            }

            is LocationState.Unavailable -> previous.copy(
                isLoading = false,
                isRefreshing = isRefreshing,
                source = null,
                latitude = null,
                longitude = null,
                accuracyMeters = null,
                timestampMillis = null,
                city = null,
                countryCode = null,
                isSystemLocationEnabled = state.isSystemLocationEnabled,
                unavailableReason = state.reason,
                hasFinePermission = hasFinePermission,
                hasCoarsePermission = hasCoarsePermission,
                hasBackgroundPermission = hasBackgroundPermission,
                isBackgroundOptIn = isBackgroundOptIn,
                isIpConsentEnabled = isIpConsentEnabled,
                permissionFeedback = feedback,
                permissionMessage = message,
                isLocationPermanentlyDenied = fgPermanentlyDenied,
                showOpenAppSettingsAction = showSettings
            )
        }
    }

    private fun resolveFeedback(
        feedback: PermissionFeedback?,
        hasFinePermission: Boolean,
        hasAnyPermission: Boolean,
        hasBackgroundPermission: Boolean,
        isBackgroundOptIn: Boolean
    ): PermissionFeedback? = when (feedback) {
        PermissionFeedback.FOREGROUND_DENIED,
        PermissionFeedback.FOREGROUND_PERMANENTLY_DENIED -> if (hasAnyPermission) null else feedback
        PermissionFeedback.BACKGROUND_DENIED,
        PermissionFeedback.BACKGROUND_PERMANENTLY_DENIED -> if (hasBackgroundPermission) null else feedback
        PermissionFeedback.APPROX_ONLY -> if (hasFinePermission) null else feedback
        PermissionFeedback.BG_START_FAILED -> if (isBackgroundOptIn) null else feedback
        PermissionFeedback.NOTIF_DENIED, null -> feedback
    }

    fun sourceBadgeLabel(
        source: LocationSource?,
        isLoading: Boolean,
        timestampMillis: Long?,
        nowMillis: Long
    ): String = when {
        isLoading && source == null -> "Checking…"
        source == LocationSource.LIVE_PRECISE -> "Live · Precise"
        source == LocationSource.LIVE_APPROXIMATE -> "Live · Approximate"
        source == LocationSource.CACHED -> {
            if (timestampMillis != null && timestampMillis > 0L) {
                val ageSeconds = ((nowMillis - timestampMillis).coerceAtLeast(0L)) / 1_000L
                "Cached · ${formatAgeSeconds(ageSeconds)}"
            } else {
                "Cached"
            }
        }
        source == LocationSource.IP_ESTIMATE -> "Approximate · IP"
        else -> "Unavailable"
    }

    fun formatAgeSeconds(ageSeconds: Long): String {
        val safe = ageSeconds.coerceAtLeast(0L)
        return when {
            safe < 60L -> "${safe}s ago"
            safe < 3_600L -> "${safe / 60L}m ago"
            else -> "${safe / 3_600L}h ago"
        }
    }
}
