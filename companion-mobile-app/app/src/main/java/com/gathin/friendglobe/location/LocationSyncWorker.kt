package com.gathin.friendglobe.location

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.gathin.friendglobe.data.FirebaseUserRepository
import com.gathin.friendglobe.data.SessionStore
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * WorkManager safety watchdog: restarts {@link LocationTrackingService} if the OS stopped it
 * during deep Doze and sends a fresh location/status ping every 15 minutes as backup.
 */
class LocationSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val store = SessionStore(applicationContext)
        val profile = store.loadProfile() ?: return Result.success()
        if (!profile.isSharingLocation) return Result.success()

        val fine = ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (fine != PackageManager.PERMISSION_GRANTED && coarse != PackageManager.PERMISSION_GRANTED) {
            return Result.success()
        }

        runCatching { LocationTrackingService.start(applicationContext) }
            .onFailure { Log.w(TAG, "FGS restart blocked/failed in worker", it) }

        val dev = DeviceStatusHelper.readState(applicationContext)
        val loc = if (dev.gpsEnabled) fetchCurrentLocation() else null
        val lat: Double
        val lng: Double
        val speedKmh: Double
        val bearing: Double
        val acc: Int
        if (loc != null) {
            lat = loc.latitude
            lng = loc.longitude
            speedKmh = if (loc.hasSpeed() && loc.speed >= 0f) loc.speed * 3.6 else 0.0
            bearing = if (loc.hasBearing()) loc.bearing.toDouble() else 0.0
            acc = if (loc.hasAccuracy()) loc.accuracy.toInt() else 0
        } else if (hasCachedCoordinates(profile.lat, profile.lng)) {
            // Fall back to last known coords so TV still receives live gps/chg/batt/network state.
            lat = profile.lat
            lng = profile.lng
            speedKmh = 0.0
            bearing = 0.0
            acc = 0
        } else {
            // Never return Result.retry() on a 15-min PeriodicWorkRequest (exponential backoff stalls backup sync).
            Log.w(TAG, "No live or cached location available in worker")
            return Result.success()
        }

        val now = System.currentTimeMillis()
        val batt = LocationTrackingService.readBatteryPercent(applicationContext)
        val charging = LocationTrackingService.readCharging(applicationContext)
        val ringer = LocationTrackingService.readRingerMode(applicationContext)
        val bt = BluetoothStatusHelper.readState(applicationContext)
        val btInt = if (bt == null) -1 else if (bt.connected) 1 else 0
        val btName = bt?.deviceName.orEmpty()

        val push = FirebaseUserRepository(applicationContext).pushLocationPing(
            profile = profile,
            lat = lat,
            lng = lng,
            speedKmh = speedKmh,
            bearingDeg = bearing,
            accuracyM = acc,
            batteryPct = batt,
            btConnected = bt?.connected,
            btName = btName,
            charging = charging,
            ringerMode = ringer,
            wifiConnected = dev.wifiConnected,
            cellConnected = dev.cellConnected,
            gpsEnabled = dev.gpsEnabled
        )
        if (push.isSuccess) {
            store.updateTelemetry(
                lat, lng, speedKmh, batt, btInt, btName, now,
                charging = if (charging) 1 else 0,
                ringerMode = ringer,
                wifiOn = if (dev.wifiConnected) 1 else 0,
                cellOn = if (dev.cellConnected) 1 else 0,
                gpsOn = if (dev.gpsEnabled) 1 else 0
            )
        } else {
            Log.w(TAG, "Worker push failed", push.exceptionOrNull())
        }
        return Result.success()
    }

    private suspend fun fetchCurrentLocation(): android.location.Location? {
        val client = LocationServices.getFusedLocationProviderClient(applicationContext)
        val cts = CancellationTokenSource()
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { cts.cancel() }
            try {
                client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                    .addOnSuccessListener { cont.resume(it) }
                    .addOnFailureListener { cont.resume(null) }
            } catch (_: SecurityException) {
                cont.resume(null)
            }
        }
    }

    companion object {
        private const val TAG = "LocationSyncWorker"
        private const val WORK_NAME = "friend_globe_periodic_location"

        internal fun hasCachedCoordinates(lat: Double, lng: Double): Boolean =
            lat.isFinite() && lng.isFinite() &&
                lat in -90.0..90.0 && lng in -180.0..180.0 &&
                (lat != 0.0 || lng != 0.0)

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val req = PeriodicWorkRequestBuilder<LocationSyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                req
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
    }
}
