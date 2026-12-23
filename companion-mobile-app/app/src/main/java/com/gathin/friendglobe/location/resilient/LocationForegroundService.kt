package com.gathin.friendglobe.location.resilient

import android.Manifest
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.gathin.friendglobe.MainActivity
import com.gathin.friendglobe.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Thin foreground service wrapper around [LocationRepository] and [ResilientLocationContainer].
 *
 * Restart behaviour:
 * - Returns [START_STICKY] only after opt-in and fine/coarse permission checks succeed and
 *   [ServiceCompat.startForeground] completes, so the OS can restart the service after memory
 *   pressure. On a sticky restart (`intent == null`), `onStartCommand` re-validates both opt-in
 *   and permissions before calling `startForeground`, stopping cleanly if either is missing or if
 *   background start restrictions block it.
 * - Returns [START_NOT_STICKY] on [ACTION_STOP], missing opt-in, missing permission, or when
 *   starting in the foreground throws [SecurityException] or [ForegroundServiceStartNotAllowedException].
 * - Tapping the notification "Stop" action stops the service AND clears the persisted opt-in.
 */
class LocationForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observeJob: Job? = null
    private lateinit var repository: LocationRepository

    override fun onCreate() {
        super.onCreate()
        repository = ResilientLocationContainer.getRepository(this)
        createNotificationChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            repository.setBackgroundOptIn(false)
            observeJob?.cancel()
            observeJob = null
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        if (!repository.isBackgroundOptIn() || !repository.hasAnyLocationPermission()) {
            Log.w(TAG, "Refusing to run without opt-in and location permission")
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildServiceNotification(this, ResilientLocationContainer.locationState.value)
        val startedForeground = startForegroundSafely(notification)
        if (!startedForeground) {
            stopSelf()
            return START_NOT_STICKY
        }

        cancelResumeNotification(this)

        if (observeJob?.isActive != true) {
            observeJob = serviceScope.launch {
                ResilientLocationContainer.observeSharedLocation(this@LocationForegroundService)
                    .collect { state ->
                        updateServiceNotification(state)
                    }
            }
        } else if (intent?.action == ACTION_REFRESH) {
            serviceScope.launch {
                repository.refresh()
            }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        observeJob?.cancel()
        observeJob = null
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundSafely(notification: Notification): Boolean {
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        } else {
            0
        }
        return try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
            true
        } catch (e: SecurityException) {
            Log.e(TAG, "SecurityException starting location foreground service", e)
            false
        } catch (e: IllegalStateException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is ForegroundServiceStartNotAllowedException
            ) {
                Log.e(TAG, "ForegroundServiceStartNotAllowedException starting service", e)
            } else {
                Log.e(TAG, "IllegalStateException starting location foreground service", e)
            }
            false
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error starting location foreground service", e)
            false
        }
    }

    private fun updateServiceNotification(state: LocationState) {
        if (!canPostNotifications(this)) return
        try {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            nm.notify(NOTIFICATION_ID, buildServiceNotification(this, state))
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException updating foreground notification", e)
        } catch (e: Exception) {
            Log.w(TAG, "Failed updating foreground notification", e)
        }
    }

    companion object {
        private const val TAG = "ResilientLocService"

        const val CHANNEL_ID = "resilient_location_channel"
        const val NOTIFICATION_ID = 4201
        const val RESUME_NOTIFICATION_ID = 4202
        private const val REQ_OPEN_APP = 4203
        private const val REQ_STOP_SERVICE = 4204
        private const val REQ_RESUME_APP = 4205

        const val ACTION_START = "com.gathin.friendglobe.resilient.START"
        const val ACTION_STOP = "com.gathin.friendglobe.resilient.STOP"
        const val ACTION_REFRESH = "com.gathin.friendglobe.resilient.REFRESH"

        /**
         * Starts the foreground service from a visible Activity after the user enables the switch.
         * Persists opt-in only if permission is held and starting does not fail.
         */
        fun startFromUi(context: Context): Boolean {
            val appContext = context.applicationContext
            val repository = ResilientLocationContainer.getRepository(appContext)
            if (!repository.hasAnyLocationPermission()) {
                return false
            }
            repository.setBackgroundOptIn(true)
            val started = startForegroundServiceSafely(context, ACTION_START)
            if (!started) {
                repository.setBackgroundOptIn(false)
            }
            return started
        }

        /**
         * Attempts direct restart from [BootCompletedReceiver]. Caller must already verify opt-in
         * and `ACCESS_BACKGROUND_LOCATION` (API 29+). Does not clear opt-in on transient failure.
         */
        internal fun startFromBoot(context: Context): Boolean {
            val appContext = context.applicationContext
            val repository = ResilientLocationContainer.getRepository(appContext)
            if (!canRestartDirectlyOnBoot(
                    optedIn = repository.isBackgroundOptIn(),
                    hasAnyLocationPermission = repository.hasAnyLocationPermission(),
                    hasBackgroundLocationPermission = repository.hasBackgroundLocationPermission()
                )
            ) {
                return false
            }
            return startForegroundServiceSafely(appContext, ACTION_START)
        }

        fun stop(context: Context) {
            val appContext = context.applicationContext
            val repository = ResilientLocationContainer.getRepository(appContext)
            repository.setBackgroundOptIn(false)
            try {
                appContext.stopService(Intent(appContext, LocationForegroundService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "Failed stopping LocationForegroundService", e)
            }
        }

        private fun startForegroundServiceSafely(context: Context, action: String): Boolean {
            val intent = Intent(context, LocationForegroundService::class.java).setAction(action)
            return try {
                ContextCompat.startForegroundService(context, intent)
                true
            } catch (e: SecurityException) {
                Log.e(TAG, "SecurityException calling startForegroundService($action)", e)
                false
            } catch (e: IllegalStateException) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    e is ForegroundServiceStartNotAllowedException
                ) {
                    Log.e(TAG, "ForegroundServiceStartNotAllowedException calling startForegroundService($action)", e)
                } else {
                    Log.e(TAG, "IllegalStateException calling startForegroundService($action)", e)
                }
                false
            } catch (e: Exception) {
                Log.e(TAG, "Unexpected error calling startForegroundService($action)", e)
                false
            }
        }

        fun createNotificationChannel(context: Context) {
            val appContext = context.applicationContext
            val nm = appContext.getSystemService(NotificationManager::class.java) ?: return
            try {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    appContext.getString(R.string.resilient_loc_channel_name),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = appContext.getString(R.string.resilient_loc_channel_description)
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(false)
                }
                nm.createNotificationChannel(channel)
            } catch (e: Exception) {
                Log.w(TAG, "Failed creating resilient location notification channel", e)
            }
        }

        fun showResumeNotification(context: Context): Boolean {
            val appContext = context.applicationContext
            createNotificationChannel(appContext)
            if (!canPostNotifications(appContext)) return false
            val nm = appContext.getSystemService(NotificationManager::class.java) ?: return false
            return try {
                val openIntent = PendingIntent.getActivity(
                    appContext,
                    REQ_RESUME_APP,
                    Intent(appContext, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    },
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                    .setContentTitle(appContext.getString(R.string.resilient_loc_resume_title))
                    .setContentText(appContext.getString(R.string.resilient_loc_resume_body))
                    .setAutoCancel(true)
                    .setSilent(true)
                    .setPriority(NotificationCompat.PRIORITY_LOW)
                    .setContentIntent(openIntent)
                    .build()
                nm.notify(RESUME_NOTIFICATION_ID, notification)
                true
            } catch (e: SecurityException) {
                Log.w(TAG, "SecurityException posting resume notification", e)
                false
            } catch (e: Exception) {
                Log.w(TAG, "Failed posting resume notification", e)
                false
            }
        }

        fun cancelResumeNotification(context: Context) {
            val appContext = context.applicationContext
            try {
                appContext.getSystemService(NotificationManager::class.java)
                    ?.cancel(RESUME_NOTIFICATION_ID)
            } catch (e: Exception) {
                Log.w(TAG, "Failed cancelling resume notification", e)
            }
        }

        private fun canPostNotifications(context: Context): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) return false
            }
            return try {
                NotificationManagerCompat.from(context).areNotificationsEnabled()
            } catch (e: Exception) {
                Log.w(TAG, "Could not verify notification permission", e)
                false
            }
        }

        private fun buildServiceNotification(context: Context, state: LocationState): Notification {
            val openIntent = PendingIntent.getActivity(
                context,
                REQ_OPEN_APP,
                Intent(context, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val stopIntent = PendingIntent.getService(
                context,
                REQ_STOP_SERVICE,
                Intent(context, LocationForegroundService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val statusText = notificationTextForState(state)
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle(context.getString(R.string.resilient_loc_notif_title))
                .setContentText(statusText)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(openIntent)
                .addAction(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    context.getString(R.string.resilient_loc_notif_stop),
                    stopIntent
                )
                .build()
        }

        internal fun canRestartDirectlyOnBoot(
            optedIn: Boolean,
            hasAnyLocationPermission: Boolean,
            hasBackgroundLocationPermission: Boolean
        ): Boolean = optedIn && hasAnyLocationPermission && hasBackgroundLocationPermission

        internal fun isSupportedBootAction(action: String?): Boolean =
            action == Intent.ACTION_BOOT_COMPLETED

        internal fun notificationTextForState(state: LocationState): String = when (state) {
            LocationState.Loading -> "Checking location availability"
            is LocationState.Available -> when (state.snapshot.source) {
                LocationSource.LIVE_PRECISE -> "Live (precise) location ready"
                LocationSource.LIVE_APPROXIMATE -> "Live (approximate) location ready"
                LocationSource.CACHED -> "Using recent cached location"
                LocationSource.IP_ESTIMATE -> {
                    val place = listOfNotNull(state.snapshot.city, state.snapshot.countryCode)
                        .joinToString(", ")
                    if (place.isNotEmpty()) "Approximate IP location: $place"
                    else "Approximate IP location active"
                }
            }
            is LocationState.Unavailable -> when (state.reason) {
                UnavailableReason.PERMISSION_DENIED -> "Location unavailable (permission needed)"
                UnavailableReason.LOCATION_DISABLED -> "Location unavailable (system toggle is off)"
                UnavailableReason.NO_FIX -> "Location unavailable"
            }
        }
    }
}
