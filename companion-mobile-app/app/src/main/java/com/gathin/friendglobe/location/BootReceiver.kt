package com.gathin.friendglobe.location

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.gathin.friendglobe.data.SessionStore
import com.gathin.friendglobe.launcher.IconVisibilityNotification
import com.gathin.friendglobe.launcher.LauncherIconManager

/** Automatically resumes 24x7 live tracking and restores icon-hidden notification after reboot, update, or unlock. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        val safeContext = context ?: return
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_LOCKED_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            action != Intent.ACTION_USER_PRESENT &&
            action != "android.intent.action.QUICKBOOT_POWERON"
        ) return
        if (action != Intent.ACTION_LOCKED_BOOT_COMPLETED) {
            runCatching {
                if (LauncherIconManager.syncStateFromPM(safeContext)) {
                    IconVisibilityNotification.show(safeContext)
                } else {
                    IconVisibilityNotification.cancel(safeContext)
                }
            }
        }
        val profile = SessionStore(safeContext).loadProfile() ?: return
        if (!profile.isSharingLocation) return
        runCatching {
            LocationTrackingService.start(safeContext)
            LocationSyncWorker.schedule(safeContext)
            ServiceWatchdogReceiver.schedule(safeContext)
        }
    }
}
