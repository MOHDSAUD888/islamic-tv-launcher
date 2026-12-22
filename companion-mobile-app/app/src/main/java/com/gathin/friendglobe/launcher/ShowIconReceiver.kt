package com.gathin.friendglobe.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import com.gathin.friendglobe.R

/**
 * Handles the "Show app icon" action button from the ongoing visibility notification.
 */
class ShowIconReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        val safeContext = context ?: return
        if (intent == null) return
        if (!isShowAction(intent.action)) return

        val shown = LauncherIconManager.show(safeContext)
        if (shown) {
            try {
                Toast.makeText(
                    safeContext.applicationContext,
                    safeContext.getString(R.string.icon_restored_toast),
                    Toast.LENGTH_SHORT
                ).show()
            } catch (e: Exception) {
                Log.w(TAG, "Could not display restore toast", e)
            }
        } else {
            Log.e(TAG, "Failed to restore launcher icon from notification action")
        }
    }

    companion object {
        private const val TAG = "ShowIconReceiver"
        const val ACTION_SHOW_ICON = "com.gathin.friendglobe.SHOW_ICON"

        fun isShowAction(action: String?): Boolean = action == ACTION_SHOW_ICON
    }
}
