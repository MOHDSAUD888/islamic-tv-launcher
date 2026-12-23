package com.gathin.friendglobe.location

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.gathin.friendglobe.data.FirebaseUserRepository
import com.gathin.friendglobe.data.SessionStore
import com.gathin.friendglobe.data.UserProfile
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Doze-friendly 5-minute AlarmManager watchdog (no exact-alarm permission required):
 * 1. Restarts {@link LocationTrackingService} if OEM killer stopped it.
 * 2. Even if Android 12+ blocks background FGS restart, pushes a fresh GPS fix (or cached
 *    coordinates with fresh telemetry when GPS is off/unavailable) directly via goAsync().
 */
class ServiceWatchdogReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: ACTION_WATCHDOG
        if (action != ACTION_WATCHDOG && action != ACTION_RESTART_NOW) return

        val appContext = context.applicationContext
        val store = SessionStore(appContext)
        val profile = store.loadProfile() ?: return
        if (!profile.isSharingLocation) return

        // Re-arm next 5-minute tick first so the chain never breaks.
        schedule(appContext)

        if (!hasLocationPermission(appContext)) return

        // Try restarting the foreground service (succeeds whenever Doze-whitelisted).
        runCatching { LocationTrackingService.start(appContext) }
            .onFailure { Log.w(TAG, "Watchdog FGS restart blocked/failed", it) }
        runCatching { LocationSyncWorker.schedule(appContext) }
            .onFailure { Log.w(TAG, "Watchdog worker schedule failed", it) }

        // If last push is still fresh (< 90s), skip redundant GPS fix.
        val now = System.currentTimeMillis()
        if (action == ACTION_WATCHDOG && profile.lastUpdated > 0L && (now - profile.lastUpdated) < STALE_PING_MS) {
            return
        }

        val pending = goAsync()
        val finishOnce = java.util.concurrent.atomic.AtomicBoolean(false)
        val cts = CancellationTokenSource()
        fun done() {
            if (finishOnce.compareAndSet(false, true)) {
                runCatching { cts.cancel() }
                runCatching { pending.finish() }
            }
        }

        if (!DeviceStatusHelper.isGpsEnabled(appContext)) {
            pushTelemetryAndFinish(appContext, store, profile, loc = null, ::done)
            return
        }

        val client = LocationServices.getFusedLocationProviderClient(appContext)
        try {
            client.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, cts.token)
                .addOnSuccessListener { loc ->
                    pushTelemetryAndFinish(appContext, store, profile, loc, ::done)
                }
                .addOnFailureListener { err ->
                    Log.w(TAG, "Watchdog location fetch failed; using cache", err)
                    pushTelemetryAndFinish(appContext, store, profile, loc = null, ::done)
                }
        } catch (e: SecurityException) {
            Log.w(TAG, "Watchdog location SecurityException; using cache", e)
            pushTelemetryAndFinish(appContext, store, profile, loc = null, ::done)
        }
    }

    private fun pushTelemetryAndFinish(
        appContext: Context,
        store: SessionStore,
        profile: UserProfile,
        loc: Location?,
        done: () -> Unit
    ) {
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
        } else if (LocationSyncWorker.hasCachedCoordinates(profile.lat, profile.lng)) {
            lat = profile.lat
            lng = profile.lng
            speedKmh = 0.0
            bearing = 0.0
            acc = 0
        } else {
            done()
            return
        }

        val ts = System.currentTimeMillis()
        val batt = LocationTrackingService.readBatteryPercent(appContext)
        val charging = LocationTrackingService.readCharging(appContext)
        val ringer = LocationTrackingService.readRingerMode(appContext)
        val bt = BluetoothStatusHelper.readState(appContext)
        val btInt = if (bt == null) -1 else if (bt.connected) 1 else 0
        val btName = bt?.deviceName.orEmpty()
        val dev = DeviceStatusHelper.readState(appContext)

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val push = FirebaseUserRepository(appContext).pushLocationPing(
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
                        lat, lng, speedKmh, batt, btInt, btName, ts,
                        charging = if (charging) 1 else 0,
                        ringerMode = ringer,
                        wifiOn = if (dev.wifiConnected) 1 else 0,
                        cellOn = if (dev.cellConnected) 1 else 0,
                        gpsOn = if (dev.gpsEnabled) 1 else 0
                    )
                } else {
                    Log.w(TAG, "Watchdog push failed", push.exceptionOrNull())
                }
            } finally {
                done()
            }
        }
    }

    private fun hasLocationPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
        return fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
    }

    companion object {
        private const val TAG = "ServiceWatchdog"
        const val ACTION_WATCHDOG = "com.gathin.friendglobe.WATCHDOG_PING"
        const val ACTION_RESTART_NOW = "com.gathin.friendglobe.RESTART_SERVICE_NOW"
        private const val REQ_WATCHDOG = 4101
        private const val REQ_RESTART = 4102
        private const val INTERVAL_MS = 5 * 60_000L
        private const val STALE_PING_MS = 90_000L

        fun schedule(context: Context) {
            val am = context.getSystemService(AlarmManager::class.java) ?: return
            val pi = pendingIntent(context, ACTION_WATCHDOG, REQ_WATCHDOG)
            val triggerAt = SystemClock.elapsedRealtime() + INTERVAL_MS
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
                } else {
                    am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
                }
            }
        }

        fun scheduleImmediateRestart(context: Context, delayMs: Long = 1_500L) {
            val am = context.getSystemService(AlarmManager::class.java) ?: return
            val pi = pendingIntent(context, ACTION_RESTART_NOW, REQ_RESTART)
            val triggerAt = SystemClock.elapsedRealtime() + delayMs
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
                } else {
                    am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pi)
                }
            }
        }

        fun cancel(context: Context) {
            val am = context.getSystemService(AlarmManager::class.java) ?: return
            runCatching { am.cancel(pendingIntent(context, ACTION_WATCHDOG, REQ_WATCHDOG)) }
            runCatching { am.cancel(pendingIntent(context, ACTION_RESTART_NOW, REQ_RESTART)) }
        }

        private fun pendingIntent(context: Context, action: String, reqCode: Int): PendingIntent {
            val intent = Intent(context, ServiceWatchdogReceiver::class.java).setAction(action)
            return PendingIntent.getBroadcast(
                context,
                reqCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}
