package com.gathin.friendglobe.location.resilient

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Handles `BOOT_COMPLETED` for [LocationForegroundService] without using WorkManager
 * (workers do not inherit the boot receiver's foreground-service start exemption).
 *
 * Restarts directly only when the user opted in AND holds `ACCESS_BACKGROUND_LOCATION`
 * (API 29+) plus foreground location permission. Otherwise posts an "Open the app to resume"
 * notification when notifications are permitted.
 */
class BootCompletedReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        val safeContext = context ?: return
        if (!LocationForegroundService.isSupportedBootAction(intent?.action)) return

        val appContext = safeContext.applicationContext
        val repository = ResilientLocationContainer.getRepository(appContext)
        if (!repository.isBackgroundOptIn()) return

        val canRestart = LocationForegroundService.canRestartDirectlyOnBoot(
            optedIn = true,
            hasAnyLocationPermission = repository.hasAnyLocationPermission(),
            hasBackgroundLocationPermission = repository.hasBackgroundLocationPermission()
        )
        if (canRestart) {
            val restarted = LocationForegroundService.startFromBoot(appContext)
            if (!restarted) {
                Log.w(TAG, "Direct boot FGS restart failed; showing resume notification")
                LocationForegroundService.showResumeNotification(appContext)
            }
        } else {
            LocationForegroundService.showResumeNotification(appContext)
        }
    }

    companion object {
        private const val TAG = "BootCompletedReceiver"
    }
}
