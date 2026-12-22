package com.gathin.friendglobe.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Signature-protected, non-exported receiver that toggles launcher icon visibility.
 *
 * Note: Because `exported="false"` and `permission` has `protectionLevel="signature"`,
 * only callers signed with the same key, `system`, or `root` can send this broadcast.
 * On non-rooted devices, use `pm disable-user --user 0` / `pm enable` as documented in README.
 */
class ToggleIconReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        val safeContext = context ?: return
        if (intent == null) return
        if (!isToggleAction(intent.action)) return

        val result = LauncherIconManager.toggleWithStatus(safeContext)
        if (result.success) {
            Log.i(TAG, "Launcher icon toggled: hidden=${result.nowHidden}")
        } else {
            Log.e(TAG, "Failed to toggle launcher icon (nowHidden=${result.nowHidden})")
        }
    }

    companion object {
        private const val TAG = "ToggleIconReceiver"
        const val ACTION_TOGGLE_ICON = "com.gathin.friendglobe.TOGGLE_ICON"
        const val PERMISSION_TOGGLE_LAUNCHER = "com.gathin.friendglobe.permission.TOGGLE_LAUNCHER"

        fun isToggleAction(action: String?): Boolean = action == ACTION_TOGGLE_ICON
    }
}
