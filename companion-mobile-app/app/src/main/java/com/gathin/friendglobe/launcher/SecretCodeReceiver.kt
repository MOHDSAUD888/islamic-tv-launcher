package com.gathin.friendglobe.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import com.gathin.friendglobe.MainActivity
import com.gathin.friendglobe.R

/**
 * Handles dialer secret codes for Friend Globe:
 * - `8887552354` (master code): opens `MainActivity` directly while keeping the launcher icon hidden.
 * - `3743634` (T9 digits for `FRIENDG`: F=3 R=7 I=4 E=3 N=6 D=3 G=4): restores the launcher icon.
 * - `46733647263` (legacy spec numeric host): restores the launcher icon.
 */
class SecretCodeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        val safeContext = context ?: return
        if (intent == null) return

        val data = intent.data ?: return
        when (resolveAction(intent.action, data.scheme, data.host)) {
            SecretCodeAction.OPEN_APP -> openAppKeepingIconHidden(safeContext)
            SecretCodeAction.SHOW_ICON -> restoreLauncherIcon(safeContext)
            SecretCodeAction.NONE -> return
        }
    }

    private fun openAppKeepingIconHidden(context: Context) {
        val appCtx = context.applicationContext
        val isHidden = LauncherIconManager.isHidden(appCtx)
        if (isHidden) {
            // Re-post before startActivity because Android 10+ BAL and OEMs (OriginOS/HyperOS)
            // can silently abort background launches without throwing an exception.
            IconVisibilityNotification.show(appCtx)
        }
        val openIntent = Intent(appCtx, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
        }
        try {
            appCtx.startActivity(openIntent)
            Log.i(TAG, "Opened MainActivity via master secret code (icon state unchanged)")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch MainActivity from master secret code", e)
            try {
                Toast.makeText(
                    appCtx,
                    appCtx.getString(R.string.master_code_open_failed),
                    Toast.LENGTH_LONG
                ).show()
            } catch (toastErr: Exception) {
                Log.w(TAG, "Could not display master code failure toast", toastErr)
            }
        }
    }

    private fun restoreLauncherIcon(context: Context) {
        val shown = LauncherIconManager.show(context)
        if (shown) {
            try {
                Toast.makeText(
                    context.applicationContext,
                    context.getString(R.string.icon_restored_toast),
                    Toast.LENGTH_SHORT
                ).show()
            } catch (e: Exception) {
                Log.w(TAG, "Could not display restore toast", e)
            }
        } else {
            Log.e(TAG, "Failed to restore launcher icon from secret code")
        }
    }

    enum class SecretCodeAction {
        NONE,
        OPEN_APP,
        SHOW_ICON
    }

    companion object {
        private const val TAG = "SecretCodeReceiver"

        const val ACTION_SECRET_CODE = "android.provider.Telephony.SECRET_CODE"
        const val SCHEME_SECRET_CODE = "android_secret_code"
        const val HOST_FRIENDG = "3743634"
        const val HOST_LEGACY_SPEC = "46733647263"
        const val HOST_MASTER_OPEN = "8887552354"

        val SHOW_ICON_HOSTS: Set<String> = setOf(HOST_FRIENDG, HOST_LEGACY_SPEC)
        val SUPPORTED_HOSTS: Set<String> = SHOW_ICON_HOSTS + HOST_MASTER_OPEN

        fun resolveAction(action: String?, scheme: String?, host: String?): SecretCodeAction {
            if (action != ACTION_SECRET_CODE) return SecretCodeAction.NONE
            if (scheme != SCHEME_SECRET_CODE) return SecretCodeAction.NONE
            if (host.isNullOrEmpty()) return SecretCodeAction.NONE
            return when (host) {
                HOST_MASTER_OPEN -> SecretCodeAction.OPEN_APP
                in SHOW_ICON_HOSTS -> SecretCodeAction.SHOW_ICON
                else -> SecretCodeAction.NONE
            }
        }

        fun isValidSecretCode(action: String?, scheme: String?, host: String?): Boolean =
            resolveAction(action, scheme, host) != SecretCodeAction.NONE
    }
}
