package com.gathin.friendglobe.location

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.gathin.friendglobe.data.SessionStore

/** Automatically resumes 24x7 live tracking after reboot, update, or unlock when sharing is ON. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_LOCKED_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            action != Intent.ACTION_USER_PRESENT &&
            action != "android.intent.action.QUICKBOOT_POWERON"
        ) return
        val profile = SessionStore(context).loadProfile() ?: return
        if (!profile.isSharingLocation) return
        runCatching {
            LocationTrackingService.start(context)
            LocationSyncWorker.schedule(context)
            ServiceWatchdogReceiver.schedule(context)
        }
    }
}
