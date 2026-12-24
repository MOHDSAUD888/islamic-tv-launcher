package com.gathin.friendglobe.launcher

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.service.quicksettings.TileService
import android.util.Log

/**
 * Manages visibility of Friend Globe's launcher icon via the `.LauncherAlias` activity-alias.
 *
 * Uses `PackageManager.setComponentEnabledSetting()` with `DONT_KILL_APP` so the process stays
 * alive, `MainActivity` remains enabled, Settings -> Apps remains visible, and uninstall works
 * under normal Android rules.
 */
object LauncherIconManager {

    private const val TAG = "LauncherIconManager"

    const val PREFS = "launcher_icon_prefs"
    const val KEY_HIDDEN = "icon_hidden"

    private const val ALIAS_CLASS_NAME = "com.gathin.friendglobe.LauncherAlias"

    private val toggleLock = Any()

    fun aliasComponent(ctx: Context): ComponentName =
        ComponentName(ctx.applicationContext.packageName, ALIAS_CLASS_NAME)

    internal data class HideResult(
        val success: Boolean,
        val notificationPosted: Boolean
    )

    internal data class ToggleResult(
        val success: Boolean,
        val nowHidden: Boolean,
        val notificationPosted: Boolean
    )

    fun hide(ctx: Context): Boolean = hideWithStatus(ctx).success

    internal fun hideWithStatus(ctx: Context): HideResult = synchronized(toggleLock) {
        hideWithStatusLocked(ctx.applicationContext)
    }

    private fun hideWithStatusLocked(appContext: Context): HideResult {
        val pm = appContext.packageManager
        val alias = aliasComponent(appContext)

        val currentEnabled = readAliasEnabledState(pm, alias)
        if (currentEnabled == false) {
            persistHiddenState(appContext, true)
            val posted = IconVisibilityNotification.show(appContext)
            requestTileRefresh(appContext)
            return HideResult(success = true, notificationPosted = posted)
        }

        val updated = setComponentEnabledSafe(
            pm = pm,
            component = alias,
            newState = PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        )
        if (!updated) return HideResult(success = false, notificationPosted = false)

        persistHiddenState(appContext, true)
        notifyLauncherRefresh(appContext)
        val posted = IconVisibilityNotification.show(appContext)
        requestTileRefresh(appContext)
        return HideResult(success = true, notificationPosted = posted)
    }

    fun show(ctx: Context): Boolean = synchronized(toggleLock) {
        showLocked(ctx.applicationContext)
    }

    private fun showLocked(appContext: Context): Boolean {
        val pm = appContext.packageManager
        val alias = aliasComponent(appContext)

        val currentEnabled = readAliasEnabledState(pm, alias)
        if (currentEnabled == true) {
            persistHiddenState(appContext, false)
            IconVisibilityNotification.cancel(appContext)
            requestTileRefresh(appContext)
            return true
        }

        val updated = setComponentEnabledSafe(
            pm = pm,
            component = alias,
            newState = PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        )
        if (!updated) return false

        persistHiddenState(appContext, false)
        notifyLauncherRefresh(appContext)
        IconVisibilityNotification.cancel(appContext)
        requestTileRefresh(appContext)
        return true
    }

    /**
     * Atomically toggles launcher icon visibility inside [toggleLock] so concurrent callers
     * (e.g., Quick Settings tile + broadcast receiver) cannot observe the same pre-toggle state.
     */
    internal fun toggleWithStatus(ctx: Context): ToggleResult = synchronized(toggleLock) {
        val appContext = ctx.applicationContext
        val pmEnabled = readAliasEnabledState(appContext.packageManager, aliasComponent(appContext))
        val wasHidden = resolveEffectiveHidden(pmEnabled, readPersistedHidden(appContext))
        if (wasHidden) {
            val ok = showLocked(appContext)
            ToggleResult(success = ok, nowHidden = !ok, notificationPosted = false)
        } else {
            val result = hideWithStatusLocked(appContext)
            ToggleResult(
                success = result.success,
                nowHidden = result.success,
                notificationPosted = result.notificationPosted
            )
        }
    }

    fun isHidden(ctx: Context): Boolean {
        val appContext = ctx.applicationContext
        val persistedHidden = readPersistedHidden(appContext)
        val pmEnabled = readAliasEnabledState(appContext.packageManager, aliasComponent(appContext))
        return resolveEffectiveHidden(pmEnabled, persistedHidden)
    }

    /**
     * Reconciles persisted preference and recovery notification with the live PackageManager state
     * (handles external changes such as `adb shell pm enable` or `pm disable-user`).
     */
    fun syncStateFromPM(ctx: Context): Boolean = synchronized(toggleLock) {
        val appContext = ctx.applicationContext
        val persistedHidden = readPersistedHidden(appContext)
        val pmEnabled = readAliasEnabledState(appContext.packageManager, aliasComponent(appContext))
        val hidden = resolveEffectiveHidden(pmEnabled, persistedHidden)
        if (pmEnabled != null && persistedHidden != hidden) {
            persistHiddenState(appContext, hidden)
            requestTileRefresh(appContext)
        }
        hidden
    }

    fun isAliasEnabledInPM(ctx: Context): Boolean {
        val appContext = ctx.applicationContext
        return readAliasEnabledState(appContext.packageManager, aliasComponent(appContext)) ?: true
    }

    /**
     * Returns human-readable warnings when user-accessible automatic unhide paths are missing or blocked.
     * Note: `ToggleIconReceiver` is intentionally excluded because it is non-exported and signature-protected.
     */
    fun unhidePathWarnings(ctx: Context): List<String> {
        val appContext = ctx.applicationContext
        val hasDialer = isReceiverConfigured(appContext, SecretCodeReceiver::class.java)
        val hasNotifAction = isReceiverConfigured(appContext, ShowIconReceiver::class.java)
        val canPostNotifications = IconVisibilityNotification.canPostNotifications(appContext)
        val hasTile = isServiceConfigured(appContext, IconToggleTileService::class.java)
        return buildUnhidePathWarnings(
            hasDialer = hasDialer,
            hasNotifAction = hasNotifAction,
            canPostNotifications = canPostNotifications,
            hasTile = hasTile
        )
    }

    fun hasAnyUnhidePath(ctx: Context): Boolean {
        val appContext = ctx.applicationContext
        val hasDialer = isReceiverConfigured(appContext, SecretCodeReceiver::class.java)
        val hasNotifAction = isReceiverConfigured(appContext, ShowIconReceiver::class.java)
        val canPostNotifications = IconVisibilityNotification.canPostNotifications(appContext)
        val hasTile = isServiceConfigured(appContext, IconToggleTileService::class.java)
        return hasActiveUserUnhidePath(
            hasDialer = hasDialer,
            hasNotifAction = hasNotifAction,
            canPostNotifications = canPostNotifications,
            hasTile = hasTile
        )
    }

    /**
     * Best-effort broadcast nudging OEM launchers to refresh cached entries.
     * Note: ACTION_PACKAGE_CHANGED is a protected broadcast on modern Android, so SecurityException
     * is expected and safely ignored; setComponentEnabledSetting triggers the system broadcast.
     */
    fun notifyLauncherRefresh(ctx: Context) {
        val appContext = ctx.applicationContext
        try {
            val intent = Intent(Intent.ACTION_PACKAGE_CHANGED).apply {
                data = Uri.parse("package:${appContext.packageName}")
                putExtra(Intent.EXTRA_DONT_KILL_APP, true)
                putExtra(
                    Intent.EXTRA_CHANGED_COMPONENT_NAME_LIST,
                    arrayOf(aliasComponent(appContext).className)
                )
            }
            appContext.sendBroadcast(intent)
        } catch (e: SecurityException) {
            Log.w(TAG, "System blocked ACTION_PACKAGE_CHANGED broadcast (expected on Android)", e)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Invalid launcher refresh broadcast", e)
        } catch (e: Exception) {
            Log.w(TAG, "Best-effort launcher refresh broadcast failed", e)
        }
    }

    private fun readAliasEnabledState(pm: PackageManager, alias: ComponentName): Boolean? =
        try {
            val state = pm.getComponentEnabledSetting(alias)
            isComponentStateEnabled(state)
        } catch (e: SecurityException) {
            Log.e(TAG, "SecurityException reading alias state for $alias", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "IllegalArgumentException reading alias state for $alias", e)
            null
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error reading alias state for $alias", e)
            null
        }

    private fun setComponentEnabledSafe(
        pm: PackageManager,
        component: ComponentName,
        newState: Int
    ): Boolean = try {
        pm.setComponentEnabledSetting(
            component,
            newState,
            PackageManager.DONT_KILL_APP
        )
        true
    } catch (e: SecurityException) {
        Log.e(TAG, "SecurityException updating component state for $component to $newState", e)
        false
    } catch (e: IllegalArgumentException) {
        Log.e(TAG, "IllegalArgumentException updating component state for $component to $newState", e)
        false
    } catch (e: Exception) {
        Log.e(TAG, "Unexpected error updating component state for $component to $newState", e)
        false
    }

    private fun isReceiverConfigured(ctx: Context, receiverClass: Class<*>): Boolean =
        try {
            val component = ComponentName(ctx.packageName, receiverClass.name)
            val info = ctx.packageManager.getReceiverInfo(component, 0)
            val state = ctx.packageManager.getComponentEnabledSetting(component)
            if (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) info.enabled
            else isComponentStateEnabled(state)
        } catch (e: PackageManager.NameNotFoundException) {
            Log.w(TAG, "Receiver not registered: ${receiverClass.name}", e)
            false
        } catch (e: SecurityException) {
            Log.e(TAG, "SecurityException checking receiver ${receiverClass.name}", e)
            false
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "IllegalArgumentException checking receiver ${receiverClass.name}", e)
            false
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error checking receiver ${receiverClass.name}", e)
            false
        }

    private fun isServiceConfigured(ctx: Context, serviceClass: Class<*>): Boolean =
        try {
            val component = ComponentName(ctx.packageName, serviceClass.name)
            val info = ctx.packageManager.getServiceInfo(component, 0)
            val state = ctx.packageManager.getComponentEnabledSetting(component)
            if (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT) info.enabled
            else isComponentStateEnabled(state)
        } catch (e: PackageManager.NameNotFoundException) {
            Log.w(TAG, "Service not registered: ${serviceClass.name}", e)
            false
        } catch (e: SecurityException) {
            Log.e(TAG, "SecurityException checking service ${serviceClass.name}", e)
            false
        } catch (e: IllegalArgumentException) {
            Log.e(TAG, "IllegalArgumentException checking service ${serviceClass.name}", e)
            false
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error checking service ${serviceClass.name}", e)
            false
        }

    private fun requestTileRefresh(ctx: Context) {
        try {
            TileService.requestListeningState(
                ctx,
                ComponentName(ctx, IconToggleTileService::class.java)
            )
        } catch (e: Exception) {
            Log.w(TAG, "Best-effort Quick Settings tile refresh failed", e)
        }
    }

    private fun readPersistedHidden(ctx: Context): Boolean =
        try {
            prefs(ctx).getBoolean(KEY_HIDDEN, false)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read launcher icon preference", e)
            false
        }

    // Synchronous commit is intentional so icon visibility state is flushed before hide()/show() returns.
    @SuppressLint("ApplySharedPref")
    private fun persistHiddenState(ctx: Context, hidden: Boolean) {
        try {
            val saved = prefs(ctx).edit().putBoolean(KEY_HIDDEN, hidden).commit()
            if (!saved) {
                Log.e(TAG, "SharedPreferences commit returned false for $KEY_HIDDEN=$hidden")
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to persist launcher icon state ($hidden)", e)
        }
    }

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    internal fun hasActiveUserUnhidePath(
        hasDialer: Boolean,
        hasNotifAction: Boolean,
        canPostNotifications: Boolean,
        hasTile: Boolean
    ): Boolean = hasDialer || hasTile || (hasNotifAction && canPostNotifications)

    internal fun buildUnhidePathWarnings(
        hasDialer: Boolean,
        hasNotifAction: Boolean,
        canPostNotifications: Boolean,
        hasTile: Boolean
    ): List<String> {
        if (!hasActiveUserUnhidePath(hasDialer, hasNotifAction, canPostNotifications, hasTile)) {
            return listOf(
                "No active automatic unhide path is available. Settings -> Apps still lists Friend Globe for App Info and Uninstall, but its Open button is hidden while the icon is disabled. Enable notifications or restore via ADB pm enable before hiding."
            )
        }
        if (hasNotifAction && !canPostNotifications) {
            val alternatives = mutableListOf<String>()
            if (hasDialer) alternatives.add("*#*#${SecretCodeReceiver.HOST_FRIENDG}#*#* (FRIENDG)")
            if (hasTile) alternatives.add("the Quick Settings tile")
            val recoveryText = alternatives.joinToString(" or ")
            return listOf(
                "Notifications are disabled, so the recovery notification will not appear. Use $recoveryText to restore the icon. Settings -> Apps stays visible for App Info and Uninstall, but hides the Open button while disabled."
            )
        }
        return emptyList()
    }

    internal fun isComponentStateEnabled(state: Int): Boolean =
        when (state) {
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED -> false
            else -> true
        }

    internal fun resolveEffectiveHidden(pmEnabled: Boolean?, persistedHidden: Boolean): Boolean =
        if (pmEnabled != null) !pmEnabled else persistedHidden
}
