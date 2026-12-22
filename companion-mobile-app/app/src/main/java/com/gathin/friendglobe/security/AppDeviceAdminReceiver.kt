package com.gathin.friendglobe.security

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri

class AppDeviceAdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        setProtectionOffBanner(context, false)
    }

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence {
        return DISABLE_WARNING_MESSAGE
    }

    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
    }

    companion object {
        const val DISABLE_WARNING_MESSAGE =
            "Disabling Device Admin removes basic uninstall protection for Friend Globe. Location sharing may stop if the app is removed."

        const val ADD_EXPLANATION_MESSAGE =
            "Friend Globe uses Device Admin only to help prevent accidental uninstall. No device lock, wipe, or Settings blocking policies are requested. You can deactivate it anytime inside the app (with PIN) or in Android Settings after seeing a warning."

        fun componentName(context: Context): ComponentName =
            ComponentName(context.applicationContext, AppDeviceAdminReceiver::class.java)

        fun isAdminActive(context: Context): Boolean = runCatching {
            val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return false
            dpm.isAdminActive(componentName(context))
        }.getOrDefault(false)

        fun removeAdminIfActive(context: Context): Boolean = runCatching {
            val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return false
            val component = componentName(context)
            if (!dpm.isAdminActive(component)) return true
            dpm.removeActiveAdmin(component)
            true
        }.getOrDefault(false)

        fun buildActivationIntent(context: Context): Intent =
            Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
                putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, componentName(context))
                putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, ADD_EXPLANATION_MESSAGE)
            }

        private const val PREFS_NAME = "friend_globe_protection"
        private const val KEY_SHOW_OFF_BANNER = "show_protection_off_banner"

        fun setProtectionOffBanner(context: Context, show: Boolean) {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_SHOW_OFF_BANNER, show)
                .commit()
        }

        fun shouldShowProtectionOffBanner(context: Context): Boolean =
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_SHOW_OFF_BANNER, false)

        fun buildUninstallIntent(context: Context): Intent =
            Intent(Intent.ACTION_DELETE, Uri.parse("package:${context.packageName}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
    }
}
