package com.gathin.friendglobe.location

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.gathin.friendglobe.MainActivity
import com.gathin.friendglobe.data.FirebaseUserRepository
import com.gathin.friendglobe.data.SessionStore
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Reliable screen-off foreground location engine pushing live GPS, speed (km/h), bearing,
 * accuracy, and battery % directly to Firebase (`/owntracks/{uid}/{writeToken}`).
 */
class LocationTrackingService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var fusedClient: FusedLocationProviderClient
    private lateinit var sessionStore: SessionStore
    private lateinit var repository: FirebaseUserRepository

    private var lastPushedLocation: Location? = null
    private var lastPushMs: Long = 0L
    private var lastMoveMs: Long = 0L
    private var currentMovingMode: Boolean? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var btReceiverRegistered = false
    private var networkCallbackRegistered = false
    private var detachSyncListener: (() -> Unit)? = null

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = scheduleStatusPush()
        override fun onLost(network: Network) = scheduleStatusPush()
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) =
            scheduleStatusPush()
    }

    private fun scheduleStatusPush() {
        mainHandler.removeCallbacks(btPushRunnable)
        mainHandler.postDelayed(btPushRunnable, 800L)
    }

    private val idleHeartbeatRunnable = object : Runnable {
        override fun run() {
            val profile = sessionStore.loadProfile()
            if (profile == null || !profile.isSharingLocation) return
            val delay = nextHeartbeatDelayMs(lastPushMs, System.currentTimeMillis(), IDLE_HEARTBEAT_MS)
            if (delay <= 0L) {
                val prev = lastPushedLocation
                if (prev != null) {
                    handleLocation(prev, force = true)
                } else {
                    triggerImmediateSync()
                }
                mainHandler.postDelayed(this, IDLE_HEARTBEAT_MS)
            } else {
                mainHandler.postDelayed(this, delay)
            }
        }
    }

    private val btPushRunnable = Runnable {
        pushCurrentOrCachedStatus()
    }

    private fun pushCurrentOrCachedStatus() {
        val prev = lastPushedLocation
        if (prev != null) {
            handleLocation(prev, force = true)
            return
        }
        val profile = sessionStore.loadProfile() ?: return
        if (!profile.isSharingLocation) return
        val fallback = Location("cache").apply {
            latitude = profile.lat
            longitude = profile.lng
        }
        if (fallback.latitude != 0.0 || fallback.longitude != 0.0) {
            handleLocation(fallback, force = true)
        }
    }

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            mainHandler.removeCallbacks(btPushRunnable)
            mainHandler.postDelayed(btPushRunnable, 800L)
        }
    }

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val loc = result.lastLocation ?: return
            handleLocation(loc, force = false)
        }
    }

    override fun onCreate() {
        super.onCreate()
        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        sessionStore = SessionStore(this)
        repository = FirebaseUserRepository(this)
        createNotificationChannel()
        registerBtReceiver()
        registerNetworkCallback()
    }

    private fun registerNetworkCallback() {
        if (networkCallbackRegistered) return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        runCatching {
            cm.registerNetworkCallback(NetworkRequest.Builder().build(), networkCallback)
            networkCallbackRegistered = true
        }
    }

    private fun registerBtReceiver() {
        if (btReceiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction(LocationManager.PROVIDERS_CHANGED_ACTION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                addAction(LocationManager.MODE_CHANGED_ACTION)
            }
        }
        runCatching {
            ContextCompat.registerReceiver(this, btReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
            btReceiverRegistered = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val profile = sessionStore.loadProfile()
        if (profile == null || !profile.isSharingLocation || !hasLocationPermission()) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification(profile.emoji, profile.displayName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        ServiceWatchdogReceiver.schedule(this)
        applyLocationMode(moving = currentMovingMode == true, forceRestart = currentMovingMode == null)
        ensureSyncRequestListener()
        mainHandler.removeCallbacks(idleHeartbeatRunnable)
        mainHandler.postDelayed(idleHeartbeatRunnable, IDLE_HEARTBEAT_MS)
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val profile = sessionStore.loadProfile()
        if (profile != null && profile.isSharingLocation) {
            ServiceWatchdogReceiver.scheduleImmediateRestart(applicationContext, 1_500L)
            ServiceWatchdogReceiver.schedule(applicationContext)
        }
        super.onTaskRemoved(rootIntent)
    }

    private fun ensureSyncRequestListener() {
        if (detachSyncListener != null) return
        scope.launch {
            detachSyncListener = repository.attachSyncRequestListener {
                mainHandler.post { triggerImmediateSync() }
            }
        }
    }

    private fun triggerImmediateSync() {
        if (!hasLocationPermission()) return
        if (!DeviceStatusHelper.isGpsEnabled(this)) {
            pushCurrentOrCachedStatus()
            showGpsOffReminder()
            return
        }
        dismissGpsOffReminder()
        showPingReceivedNotice()
        val pm = getSystemService(PowerManager::class.java)
        val wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FriendGlobe:OnDemand")?.apply {
            acquire(8_000L)
        }
        try {
            val cts = CancellationTokenSource()
            fusedClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                .addOnSuccessListener { loc ->
                    val target = loc ?: lastPushedLocation
                    if (target != null) handleLocation(target, force = true)
                    else pushCurrentOrCachedStatus()
                    if (wakeLock?.isHeld == true) runCatching { wakeLock.release() }
                }
                .addOnFailureListener {
                    pushCurrentOrCachedStatus()
                    if (wakeLock?.isHeld == true) runCatching { wakeLock.release() }
                }
        } catch (_: SecurityException) {
            if (wakeLock?.isHeld == true) runCatching { wakeLock.release() }
        }
    }

    private fun showGpsOffReminder() {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        val settingsIntent = PendingIntent.getActivity(
            this,
            GPS_REMINDER_ID,
            Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val noti = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Location (GPS) is OFF")
            .setContentText("Family TV pinged you — tap to turn ON Location.")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setAutoCancel(true)
            .setContentIntent(settingsIntent)
            .build()
        runCatching { mgr.notify(GPS_REMINDER_ID, noti) }
    }

    private fun dismissGpsOffReminder() {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        runCatching { mgr.cancel(GPS_REMINDER_ID) }
    }

    private fun showPingReceivedNotice() {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        val openIntent = PendingIntent.getActivity(
            this,
            PING_NOTICE_ID,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val noti = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Family TV Pinged You")
            .setContentText("Live location & status refreshed just now.")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setAutoCancel(true)
            .setTimeoutAfter(8_000L)
            .setContentIntent(openIntent)
            .build()
        runCatching { mgr.notify(PING_NOTICE_ID, noti) }
    }

    private fun applyLocationMode(moving: Boolean, forceRestart: Boolean) {
        if (!hasLocationPermission()) {
            stopSelf()
            return
        }
        if (!forceRestart && currentMovingMode == moving) return
        currentMovingMode = moving

        val interval = if (moving) MOVING_INTERVAL_MS else IDLE_INTERVAL_MS
        val priority = if (moving) Priority.PRIORITY_HIGH_ACCURACY else Priority.PRIORITY_BALANCED_POWER_ACCURACY
        val request = LocationRequest.Builder(priority, interval)
            .setMinUpdateIntervalMillis(interval)
            .setMinUpdateDistanceMeters(0f)
            .setWaitForAccurateLocation(false)
            .build()

        try {
            runCatching { fusedClient.removeLocationUpdates(locationCallback) }
            if (forceRestart) {
                fusedClient.lastLocation.addOnSuccessListener { loc ->
                    if (loc != null) handleLocation(loc, force = true)
                }
            }
            fusedClient.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
        } catch (_: SecurityException) {
            stopSelf()
        }
    }

    private fun handleLocation(location: Location, force: Boolean) {
        val profile = sessionStore.loadProfile()
        if (profile == null || !profile.isSharingLocation) {
            stopSelf()
            return
        }
        val now = System.currentTimeMillis()
        val prev = lastPushedLocation
        val movedMeters = if (prev != null) prev.distanceTo(location) else Float.MAX_VALUE
        val accuracyM = if (location.hasAccuracy() && location.accuracy > 0f) location.accuracy else 15f
        val reliableFix = accuracyM <= 35f
        val driftThresholdM = (accuracyM * 0.85f).coerceIn(14f, 40f)
        val rawSpeedKmh = if (location.hasSpeed() && location.speed >= 0f) location.speed * 3.6 else 0.0
        val realDisplacement = prev != null && movedMeters >= driftThresholdM
        val movingNow = (reliableFix && rawSpeedKmh >= MOVING_SPEED_KMH && realDisplacement) ||
            rawSpeedKmh >= 12.0 ||
            realDisplacement
        val speedKmh = if (!movingNow && !realDisplacement && rawSpeedKmh < 10.0) 0.0 else rawSpeedKmh
        if (movingNow) {
            lastMoveMs = now
        }
        val stayInMovingMode = movingNow || (lastMoveMs > 0L && (now - lastMoveMs) < MOVING_COOLDOWN_MS)
        applyLocationMode(moving = stayInMovingMode, forceRestart = false)

        val minPushGap = if (stayInMovingMode) MOVING_INTERVAL_MS else IDLE_HEARTBEAT_MS
        val movedEnough = prev == null || (stayInMovingMode && movedMeters >= MIN_DISTANCE_METERS)
        val fastInterval = movedEnough && (now - lastPushMs >= MOVING_INTERVAL_MS)
        val heartbeatDue = now - lastPushMs >= minPushGap
        if (!force && !fastInterval && !heartbeatDue) return

        lastPushedLocation = location
        lastPushMs = now

        val bearing = if (location.hasBearing()) location.bearing.toDouble() else 0.0
        val accuracy = if (location.hasAccuracy()) location.accuracy.toInt() else 0
        val batt = readBatteryPercent(this)
        val charging = readCharging(this)
        val ringer = readRingerMode(this)
        val bt = BluetoothStatusHelper.readState(this)
        val btInt = if (bt == null) -1 else if (bt.connected) 1 else 0
        val btName = bt?.deviceName.orEmpty()
        val dev = DeviceStatusHelper.readState(this)
        if (dev.gpsEnabled) dismissGpsOffReminder()

        val pm = getSystemService(PowerManager::class.java)
        val wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FriendGlobe:Push")?.apply {
            acquire(8_000L)
        }
        scope.launch {
            try {
                val push = repository.pushLocationPing(
                    profile = profile,
                    lat = location.latitude,
                    lng = location.longitude,
                    speedKmh = speedKmh,
                    bearingDeg = bearing,
                    accuracyM = accuracy,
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
                    sessionStore.updateTelemetry(
                        location.latitude, location.longitude, speedKmh, batt, btInt, btName, now,
                        charging = if (charging) 1 else 0,
                        ringerMode = ringer,
                        wifiOn = if (dev.wifiConnected) 1 else 0,
                        cellOn = if (dev.cellConnected) 1 else 0,
                        gpsOn = if (dev.gpsEnabled) 1 else 0
                    )
                } else {
                    Log.w(TAG, "Location push failed", push.exceptionOrNull())
                }
            } finally {
                if (wakeLock?.isHeld == true) runCatching { wakeLock.release() }
            }
        }
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION)
        return fine == PackageManager.PERMISSION_GRANTED || coarse == PackageManager.PERMISSION_GRANTED
    }

    private fun createNotificationChannel() {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Live TV Map Location",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps your live pin updated on the TV map even when screen is off."
            setShowBadge(false)
        }
        mgr.createNotificationChannel(channel)
    }

    private fun buildNotification(emoji: String, displayName: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("$emoji $displayName · Live on TV")
            .setContentText("Adaptive live GPS (1s moving · 30s idle)")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .build()
    }

    override fun onDestroy() {
        detachSyncListener?.invoke()
        detachSyncListener = null
        mainHandler.removeCallbacks(btPushRunnable)
        mainHandler.removeCallbacks(idleHeartbeatRunnable)
        if (btReceiverRegistered) {
            runCatching { unregisterReceiver(btReceiver) }
            btReceiverRegistered = false
        }
        if (networkCallbackRegistered) {
            runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(networkCallback) }
            networkCallbackRegistered = false
        }
        runCatching { fusedClient.removeLocationUpdates(locationCallback) }
        currentMovingMode = null
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "LocationTrackingService"
        private const val CHANNEL_ID = "friend_globe_live_location"
        private const val NOTIFICATION_ID = 4021
        private const val GPS_REMINDER_ID = 4022
        private const val PING_NOTICE_ID = 4023
        private const val MOVING_INTERVAL_MS = 1_000L
        private const val IDLE_INTERVAL_MS = 30_000L
        private const val IDLE_HEARTBEAT_MS = 30_000L
        private const val MOVING_SPEED_KMH = 3.0
        private const val MOVING_DISTANCE_METERS = 8f
        private const val MOVING_COOLDOWN_MS = 90_000L
        private const val MIN_DISTANCE_METERS = 2.5f
        const val ACTION_STOP = "com.gathin.friendglobe.STOP_LOCATION"

        internal fun nextHeartbeatDelayMs(lastPushMs: Long, nowMs: Long, intervalMs: Long): Long {
            if (lastPushMs <= 0L) return 0L
            val elapsed = (nowMs - lastPushMs).coerceAtLeast(0L)
            return if (elapsed >= intervalMs) 0L else (intervalMs - elapsed).coerceAtLeast(1_000L)
        }

        fun readBatteryPercent(context: Context): Int {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                ?: return -1
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            return if (level >= 0 && scale > 0) (level * 100) / scale else -1
        }

        fun readCharging(context: Context): Boolean {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                ?: return false
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
            return plugged != 0 ||
                status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
        }

        fun readRingerMode(context: Context): String {
            val audio = context.getSystemService(AudioManager::class.java) ?: return ""
            return when (audio.ringerMode) {
                AudioManager.RINGER_MODE_SILENT -> "silent"
                AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
                AudioManager.RINGER_MODE_NORMAL -> "normal"
                else -> ""
            }
        }

        fun start(context: Context) {
            val intent = Intent(context, LocationTrackingService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LocationTrackingService::class.java))
        }
    }
}
