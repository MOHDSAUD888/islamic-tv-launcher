package com.gathin.friendglobe.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import com.gathin.friendglobe.R

/**
 * Restores the launcher icon when the user dials the recovery secret code.
 *
 * Accepts both:
 * - `3743634` (actual T9 keypad digits for `FRIENDG`: F=3 R=7 I=4 E=3 N=6 D=3 G=4)
 * - `46733647263` (exact numeric host specified in the original task requirement)
 */
class SecretCodeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        val safeContext = context ?: return
        if (intent == null) return

        val data = intent.data ?: return
        if (!isValidSecretCode(intent.action, data.scheme, data.host)) return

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
            Log.e(TAG, "Failed to restore launcher icon from secret code")
        }
    }

    companion object {
        private const val TAG = "SecretCodeReceiver"

        const val ACTION_SECRET_CODE = "android.provider.Telephony.SECRET_CODE"
        const val SCHEME_SECRET_CODE = "android_secret_code"
        const val HOST_FRIENDG = "3743634"
        const val HOST_LEGACY_SPEC = "46733647263"

        val SUPPORTED_HOSTS: Set<String> = setOf(HOST_FRIENDG, HOST_LEGACY_SPEC)

        fun isValidSecretCode(action: String?, scheme: String?, host: String?): Boolean {
            if (action != ACTION_SECRET_CODE) return false
            if (scheme != SCHEME_SECRET_CODE) return false
            if (host.isNullOrEmpty()) return false
            return host in SUPPORTED_HOSTS
        }
    }
}
