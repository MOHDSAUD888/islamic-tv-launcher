package com.gathin.friendglobe.location.resilient

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Owns the fused location client, local cache store, and IP geolocation client.
 *
 * Resolution follows [LocationResolver] strictly:
 * 1. Live fused fix (system Location ON + permission granted, timed out after [LIVE_TIMEOUT_MS]).
 * 2. Fresh cached fix (fused `lastLocation` or local cache, max age 10 min, only when location permission is granted).
 * 3. City-level IP estimate (ONLY when the user explicitly consented in the app; `accuracyMeters = null`).
 * 4. `null` ("Location unavailable").
 */
class LocationRepository(
    context: Context,
    private val store: LocationCacheStore = LocationPreferencesStore(context),
    private val clock: () -> Long = System::currentTimeMillis,
    val resolver: LocationResolver = LocationResolver(clock = clock),
    private val ipClient: IpGeolocationClient = BigDataCloudIpClient(
        cacheRead = store::loadIpCache,
        cacheWrite = store::saveIpCache,
        clock = clock,
        cacheMaxAgeMillis = resolver.maxIpCacheAgeMillis
    ),
    private val fusedClient: FusedLocationProviderClient =
        LocationServices.getFusedLocationProviderClient(context.applicationContext),
    private val publishState: (LocationState) -> Unit = ResilientLocationContainer::publishState,
    private val publishBackgroundOptIn: (Boolean) -> Unit = ResilientLocationContainer::publishBackgroundOptIn,
    private val stateFlow: kotlinx.coroutines.flow.StateFlow<LocationState> = ResilientLocationContainer.locationState
) {
    private val appContext = context.applicationContext

    fun isSystemLocationEnabled(): Boolean {
        val lm = appContext.getSystemService(LocationManager::class.java) ?: return false
        return try {
            LocationManagerCompat.isLocationEnabled(lm)
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException reading system Location toggle", e)
            false
        } catch (e: Exception) {
            Log.w(TAG, "Failed reading system Location toggle", e)
            false
        }
    }

    fun hasFinePermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    fun hasCoarsePermission(): Boolean =
        ContextCompat.checkSelfPermission(appContext, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    fun hasAnyLocationPermission(): Boolean = hasFinePermission() || hasCoarsePermission()

    fun hasBackgroundLocationPermission(): Boolean {
        if (!hasAnyLocationPermission()) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun hasIpConsent(): Boolean = store.hasIpConsent()

    fun setIpConsent(consented: Boolean) {
        store.setIpConsent(consented)
        if (!consented) {
            val current = stateFlow.value
            if (current is LocationState.Available &&
                current.snapshot.source == LocationSource.IP_ESTIMATE
            ) {
                publishState(
                    LocationState.Unavailable(
                        isSystemLocationEnabled = current.isSystemLocationEnabled,
                        reason = unavailableReason(
                            hasAnyPermission = hasAnyLocationPermission(),
                            locationEnabled = current.isSystemLocationEnabled
                        )
                    )
                )
            }
        }
    }

    private fun unavailableReason(hasAnyPermission: Boolean, locationEnabled: Boolean): UnavailableReason =
        when {
            !hasAnyPermission -> UnavailableReason.PERMISSION_DENIED
            !locationEnabled -> UnavailableReason.LOCATION_DISABLED
            else -> UnavailableReason.NO_FIX
        }

    fun isBackgroundOptIn(): Boolean = store.isBackgroundOptIn()

    fun setBackgroundOptIn(enabled: Boolean) {
        store.setBackgroundOptIn(enabled)
        publishBackgroundOptIn(enabled)
    }

    suspend fun getBestLocation(): LocationSnapshot? = resolveState().let { state ->
        (state as? LocationState.Available)?.snapshot
    }

    suspend fun refresh(): LocationState {
        val state = resolveState()
        publishState(state)
        return state
    }

    private suspend fun resolveState(): LocationState = withContext(Dispatchers.IO) {
        val hasFine = hasFinePermission()
        val hasCoarse = hasCoarsePermission()
        val liveSource = LocationResolver.permissionToLiveSource(hasFine, hasCoarse)
        val locationEnabled = isSystemLocationEnabled()
        val hasConsent = store.hasIpConsent()

        val liveSnapshot = if (locationEnabled && liveSource != null) {
            fetchLiveSnapshot(liveSource)
        } else {
            null
        }
        if (liveSnapshot != null) {
            runCatching { store.saveCachedFix(liveSnapshot) }
        }

        // Only serve cached device coordinates while location permission is granted.
        val cachedSnapshot = if (liveSnapshot == null && liveSource != null) {
            val fusedLast = fetchFusedLastLocationSnapshot()
            val localCache = runCatching { store.loadCachedFix() }.getOrNull()
            resolver.pickBestCached(fusedLastLocation = fusedLast, localCache = localCache)
        } else {
            null
        }

        val ipSnapshot = if (liveSnapshot == null && cachedSnapshot == null && hasConsent) {
            try {
                ipClient.fetchEstimate()
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                Log.w(TAG, "IP geolocation fallback failed", e)
                null
            }
        } else {
            null
        }

        val best = resolver.resolve(
            live = liveSnapshot,
            cached = cachedSnapshot,
            ipEstimate = ipSnapshot,
            hasIpConsent = hasConsent
        )

        if (best != null) {
            LocationState.Available(
                snapshot = best,
                isSystemLocationEnabled = locationEnabled
            )
        } else {
            val reason = unavailableReason(
                hasAnyPermission = liveSource != null,
                locationEnabled = locationEnabled
            )
            LocationState.Unavailable(
                isSystemLocationEnabled = locationEnabled,
                reason = reason
            )
        }
    }

    /**
     * Observes location state changes, reacting to system Location toggle changes via
     * `LocationManager.PROVIDERS_CHANGED_ACTION` + `LocationManagerCompat.isLocationEnabled`.
     * Always unregisters the receiver when collection ends.
     */
    fun observeLocation(): Flow<LocationState> = callbackFlow {
        var refreshJob: Job? = null
        var receiverRegistered = false

        fun triggerRefresh() {
            refreshJob?.cancel()
            refreshJob = launch {
                refresh()
            }
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val action = intent?.action ?: return
                if (action == LocationManager.PROVIDERS_CHANGED_ACTION ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && action == LocationManager.MODE_CHANGED_ACTION)
                ) {
                    triggerRefresh()
                }
            }
        }

        val filter = IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                addAction(LocationManager.MODE_CHANGED_ACTION)
            }
        }

        try {
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException registering providers changed receiver", e)
        } catch (e: Exception) {
            Log.w(TAG, "Failed registering providers changed receiver", e)
        }

        stateFlow
            .onEach { trySend(it) }
            .launchIn(this)

        triggerRefresh()

        awaitClose {
            refreshJob?.cancel()
            if (receiverRegistered) {
                try {
                    appContext.unregisterReceiver(receiver)
                } catch (e: IllegalArgumentException) {
                    Log.w(TAG, "Receiver already unregistered", e)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed unregistering providers changed receiver", e)
                }
                receiverRegistered = false
            }
        }
    }

    private suspend fun fetchLiveSnapshot(liveSource: LocationSource): LocationSnapshot? {
        val priority = if (liveSource == LocationSource.LIVE_PRECISE) {
            Priority.PRIORITY_HIGH_ACCURACY
        } else {
            Priority.PRIORITY_BALANCED_POWER_ACCURACY
        }
        val location = withTimeoutOrNull(LIVE_TIMEOUT_MS) {
            requestCurrentLocation(priority)
        } ?: return null

        val now = clock()
        val timestamp = location.time.takeIf { it in 1L..now } ?: now
        return location.toSnapshot(source = liveSource, timestampMillis = timestamp)
    }

    private suspend fun fetchFusedLastLocationSnapshot(): LocationSnapshot? {
        val location = withTimeoutOrNull(LAST_LOCATION_TIMEOUT_MS) {
            requestLastLocation()
        } ?: return null
        if (location.time <= 0L) return null
        return location.toSnapshot(source = LocationSource.CACHED, timestampMillis = location.time)
    }

    private suspend fun requestCurrentLocation(priority: Int): Location? {
        val cts = CancellationTokenSource()
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { cts.cancel() }
            try {
                fusedClient.getCurrentLocation(priority, cts.token)
                    .addOnSuccessListener { loc ->
                        if (cont.isActive) cont.resume(loc)
                    }
                    .addOnFailureListener { e ->
                        Log.w(TAG, "getCurrentLocation failed", e)
                        if (cont.isActive) cont.resume(null)
                    }
                    .addOnCanceledListener {
                        if (cont.isActive) cont.resume(null)
                    }
            } catch (e: SecurityException) {
                Log.w(TAG, "SecurityException in getCurrentLocation", e)
                if (cont.isActive) cont.resume(null)
            } catch (e: Exception) {
                Log.w(TAG, "Unexpected error in getCurrentLocation", e)
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    private suspend fun requestLastLocation(): Location? =
        suspendCancellableCoroutine { cont ->
            try {
                fusedClient.lastLocation
                    .addOnSuccessListener { loc ->
                        if (cont.isActive) cont.resume(loc)
                    }
                    .addOnFailureListener { e ->
                        Log.w(TAG, "lastLocation failed", e)
                        if (cont.isActive) cont.resume(null)
                    }
                    .addOnCanceledListener {
                        if (cont.isActive) cont.resume(null)
                    }
            } catch (e: SecurityException) {
                Log.w(TAG, "SecurityException in lastLocation", e)
                if (cont.isActive) cont.resume(null)
            } catch (e: Exception) {
                Log.w(TAG, "Unexpected error in lastLocation", e)
                if (cont.isActive) cont.resume(null)
            }
        }

    private fun Location.toSnapshot(source: LocationSource, timestampMillis: Long): LocationSnapshot? {
        if (!LocationResolver.hasValidCoordinates(latitude, longitude)) return null
        val accuracyValue = if (hasAccuracy()) {
            accuracy.takeIf { it.isFinite() && it >= 0f }
        } else {
            null
        }
        return LocationSnapshot(
            latitude = latitude,
            longitude = longitude,
            accuracyMeters = accuracyValue,
            source = source,
            timestampMillis = timestampMillis,
            city = null,
            countryCode = null
        )
    }

    companion object {
        private const val TAG = "LocationRepository"
        const val LIVE_TIMEOUT_MS = 8_000L
        const val LAST_LOCATION_TIMEOUT_MS = 2_000L
    }
}
