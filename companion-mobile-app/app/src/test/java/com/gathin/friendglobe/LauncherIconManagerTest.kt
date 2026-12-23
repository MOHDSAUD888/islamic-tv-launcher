package com.gathin.friendglobe

import android.content.pm.PackageManager
import com.gathin.friendglobe.launcher.LauncherIconManager
import com.gathin.friendglobe.launcher.SecretCodeReceiver
import com.gathin.friendglobe.launcher.ShowIconReceiver
import com.gathin.friendglobe.launcher.ToggleIconReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherIconManagerTest {

    @Test
    fun componentStateEnabledMapsAllAndroidComponentStates() {
        assertFalse(LauncherIconManager.isComponentStateEnabled(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT))
        assertTrue(LauncherIconManager.isComponentStateEnabled(PackageManager.COMPONENT_ENABLED_STATE_ENABLED))
        assertFalse(LauncherIconManager.isComponentStateEnabled(PackageManager.COMPONENT_ENABLED_STATE_DISABLED))
        assertFalse(LauncherIconManager.isComponentStateEnabled(PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER))
        assertFalse(LauncherIconManager.isComponentStateEnabled(PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED))
        // Unknown state falls back to hidden (manifest default enabled="false")
        assertFalse(LauncherIconManager.isComponentStateEnabled(-99))
    }

    @Test
    fun resolveEffectiveHiddenPrefersPackageManagerAndFallsBackToPrefs() {
        assertFalse(LauncherIconManager.resolveEffectiveHidden(pmEnabled = true, persistedHidden = false))
        assertFalse(LauncherIconManager.resolveEffectiveHidden(pmEnabled = true, persistedHidden = true))
        assertTrue(LauncherIconManager.resolveEffectiveHidden(pmEnabled = false, persistedHidden = false))
        assertTrue(LauncherIconManager.resolveEffectiveHidden(pmEnabled = false, persistedHidden = true))

        assertFalse(LauncherIconManager.resolveEffectiveHidden(pmEnabled = null, persistedHidden = false))
        assertTrue(LauncherIconManager.resolveEffectiveHidden(pmEnabled = null, persistedHidden = true))
    }

    @Test
    fun secretCodeValidationAcceptsFriendgAndLegacySpecHostOnly() {
        assertTrue(
            SecretCodeReceiver.isValidSecretCode(
                action = SecretCodeReceiver.ACTION_SECRET_CODE,
                scheme = SecretCodeReceiver.SCHEME_SECRET_CODE,
                host = "3743634"
            )
        )
        assertTrue(
            SecretCodeReceiver.isValidSecretCode(
                action = SecretCodeReceiver.ACTION_SECRET_CODE,
                scheme = SecretCodeReceiver.SCHEME_SECRET_CODE,
                host = "46733647263"
            )
        )

        assertTrue(
            SecretCodeReceiver.isValidSecretCode(
                action = SecretCodeReceiver.ACTION_SECRET_CODE,
                scheme = SecretCodeReceiver.SCHEME_SECRET_CODE,
                host = "8887552354"
            )
        )
        assertEquals(
            SecretCodeReceiver.SecretCodeAction.OPEN_APP,
            SecretCodeReceiver.resolveAction(
                action = SecretCodeReceiver.ACTION_SECRET_CODE,
                scheme = SecretCodeReceiver.SCHEME_SECRET_CODE,
                host = "8887552354"
            )
        )
        assertEquals(
            SecretCodeReceiver.SecretCodeAction.SHOW_ICON,
            SecretCodeReceiver.resolveAction(
                action = SecretCodeReceiver.ACTION_SECRET_CODE,
                scheme = SecretCodeReceiver.SCHEME_SECRET_CODE,
                host = "3743634"
            )
        )
        assertEquals(
            SecretCodeReceiver.SecretCodeAction.SHOW_ICON,
            SecretCodeReceiver.resolveAction(
                action = SecretCodeReceiver.ACTION_SECRET_CODE,
                scheme = SecretCodeReceiver.SCHEME_SECRET_CODE,
                host = "46733647263"
            )
        )
        assertEquals(
            SecretCodeReceiver.SecretCodeAction.NONE,
            SecretCodeReceiver.resolveAction(
                action = SecretCodeReceiver.ACTION_SECRET_CODE,
                scheme = SecretCodeReceiver.SCHEME_SECRET_CODE,
                host = "FRIENDG"
            )
        )

        assertFalse(SecretCodeReceiver.isValidSecretCode(null, "android_secret_code", "3743634"))
        assertFalse(SecretCodeReceiver.isValidSecretCode("other.action", "android_secret_code", "3743634"))
        assertFalse(SecretCodeReceiver.isValidSecretCode(SecretCodeReceiver.ACTION_SECRET_CODE, null, "3743634"))
        assertFalse(SecretCodeReceiver.isValidSecretCode(SecretCodeReceiver.ACTION_SECRET_CODE, "http", "3743634"))
        assertFalse(SecretCodeReceiver.isValidSecretCode(SecretCodeReceiver.ACTION_SECRET_CODE, "android_secret_code", null))
        assertFalse(SecretCodeReceiver.isValidSecretCode(SecretCodeReceiver.ACTION_SECRET_CODE, "android_secret_code", ""))
        assertFalse(SecretCodeReceiver.isValidSecretCode(SecretCodeReceiver.ACTION_SECRET_CODE, "android_secret_code", "4636"))
        assertFalse(SecretCodeReceiver.isValidSecretCode(SecretCodeReceiver.ACTION_SECRET_CODE, "android_secret_code", "FRIENDG"))
    }

    @Test
    fun receiverActionMatchersRejectNullAndUnexpectedActions() {
        assertTrue(ShowIconReceiver.isShowAction("com.gathin.friendglobe.SHOW_ICON"))
        assertFalse(ShowIconReceiver.isShowAction(null))
        assertFalse(ShowIconReceiver.isShowAction(""))
        assertFalse(ShowIconReceiver.isShowAction("com.friendglobe.app.SHOW_ICON"))
        assertFalse(ShowIconReceiver.isShowAction("com.gathin.friendglobe.TOGGLE_ICON"))

        assertTrue(ToggleIconReceiver.isToggleAction("com.gathin.friendglobe.TOGGLE_ICON"))
        assertFalse(ToggleIconReceiver.isToggleAction(null))
        assertFalse(ToggleIconReceiver.isToggleAction(""))
        assertFalse(ToggleIconReceiver.isToggleAction("com.friendglobe.app.TOGGLE_ICON"))
        assertFalse(ToggleIconReceiver.isToggleAction("com.gathin.friendglobe.SHOW_ICON"))
    }

    @Test
    fun constantsMatchAppPackageAndPreferencesSpec() {
        assertEquals("launcher_icon_prefs", LauncherIconManager.PREFS)
        assertEquals("icon_hidden", LauncherIconManager.KEY_HIDDEN)
        assertEquals("com.gathin.friendglobe.permission.TOGGLE_LAUNCHER", ToggleIconReceiver.PERMISSION_TOGGLE_LAUNCHER)
    }

    @Test
    fun unhidePathWarningsReflectOnlyUserAccessiblePathsAndAccurateSettingsBehavior() {
        assertTrue(
            LauncherIconManager.hasActiveUserUnhidePath(
                hasDialer = true,
                hasNotifAction = true,
                canPostNotifications = true,
                hasTile = true
            )
        )
        assertTrue(
            LauncherIconManager.buildUnhidePathWarnings(
                hasDialer = true,
                hasNotifAction = true,
                canPostNotifications = true,
                hasTile = true
            ).isEmpty()
        )

        // All user paths missing (even if signature-only ToggleIconReceiver exists)
        assertFalse(
            LauncherIconManager.hasActiveUserUnhidePath(
                hasDialer = false,
                hasNotifAction = false,
                canPostNotifications = true,
                hasTile = false
            )
        )
        val noPathWarnings = LauncherIconManager.buildUnhidePathWarnings(
            hasDialer = false,
            hasNotifAction = true,
            canPostNotifications = false,
            hasTile = false
        )
        assertEquals(1, noPathWarnings.size)
        assertTrue(noPathWarnings[0].contains("No active automatic unhide path"))
        assertTrue(noPathWarnings[0].contains("Open button is hidden"))

        // Notifications denied, dialer + tile still available
        val notifOffBothWarnings = LauncherIconManager.buildUnhidePathWarnings(
            hasDialer = true,
            hasNotifAction = true,
            canPostNotifications = false,
            hasTile = true
        )
        assertEquals(1, notifOffBothWarnings.size)
        assertTrue(notifOffBothWarnings[0].contains("3743634"))
        assertTrue(notifOffBothWarnings[0].contains("Quick Settings tile"))
        assertTrue(notifOffBothWarnings[0].contains("hides the Open button"))

        // Notifications denied, only tile available (must not promise disabled dialer)
        val notifOffTileOnlyWarnings = LauncherIconManager.buildUnhidePathWarnings(
            hasDialer = false,
            hasNotifAction = true,
            canPostNotifications = false,
            hasTile = true
        )
        assertEquals(1, notifOffTileOnlyWarnings.size)
        assertFalse(notifOffTileOnlyWarnings[0].contains("3743634"))
        assertTrue(notifOffTileOnlyWarnings[0].contains("Quick Settings tile"))
    }
}
