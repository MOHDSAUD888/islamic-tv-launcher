# Friend Globe Companion App

Android companion app (`com.gathin.friendglobe`) for live location sharing with the Friend Globe TV map.

## Hide Launcher Icon

Friend Globe lets users hide its home screen and app drawer icon without uninstalling the app or disrupting background functionality.

### Why `<activity-alias>` instead of disabling `MainActivity`

Disabling `MainActivity` directly prevents internal `Intent(context, MainActivity::class.java)` launches (such as notification taps and Quick Settings actions) from starting the app.

Instead, `MainActivity` stays enabled without a `MAIN`/`LAUNCHER` intent-filter, and `.LauncherAlias` carries the `MAIN`/`LAUNCHER` intent-filter (currently declared with `android:enabled="false"` so Android 10+ / ColorOS avoids injecting a synthetic `AppDetailsActivity` icon when hidden). `LauncherIconManager` toggles only `.LauncherAlias` via `PackageManager.setComponentEnabledSetting(..., DONT_KILL_APP)`, so:

- The app disappears from the App Drawer and Home Screen when hidden.
- The running process is never killed (`DONT_KILL_APP`).
- Internal launches to `MainActivity` (notification tap and action) continue to work normally.
- **Settings -> Apps / App Management**, **App Info**, and **Installed Apps** always remain visible (note: Android hides/disables the **Open** button in App Info while `.LauncherAlias` is disabled because `PackageManager.getLaunchIntentForPackage()` returns `null`).
- Uninstall continues to follow normal Android rules with no blocking added by this feature.

### Unhide / Recovery Paths

1. **Dialer secret codes**:
   - **Master Open Code (`*#*#8887552354#*#*`):** Opens `MainActivity` directly while keeping the launcher icon hidden. On MIUI/HyperOS, enable **Other permissions → Display pop-up windows while running in the background** so the receiver can launch `MainActivity` reliably from the dialer.
   - **Restore Icon Code (`*#*#3743634#*#*`):** T9 keypad digits for `FRIENDG` (F=3, R=7, I=4, E=3, N=6, D=3, G=4) — restores the launcher icon.
   - For compatibility with the original specification string, `SecretCodeReceiver` also accepts `*#*#46733647263#*#*` to restore the icon.
   - Note: Some OEM dialers restrict or intercept secret codes, or do not dispatch them if the app was force-stopped or never launched once after a fresh install (`stopped=true`).
2. **Ongoing notification**:
   - While hidden, an `IMPORTANCE_LOW`, silent ongoing notification (`friendglobe_visibility`) provides a **Show app icon** button wired to `ShowIconReceiver`.
   - `BootReceiver` re-posts this notification after reboot (`BOOT_COMPLETED`), unlock (`USER_PRESENT`), or app update (`MY_PACKAGE_REPLACED`) outside Direct Boot; `MainViewModel.refreshFromDisk()` reconciles stale state and cancels the notification if `.LauncherAlias` was re-enabled externally.
   - On Android 13+, notifications require the `POST_NOTIFICATIONS` permission to appear.
   - On Android 14+, users can swipe away non-foreground-service ongoing notifications; reopening Friend Globe (or reboot/update) re-posts it if permitted.
3. **Quick Settings tile**:
   - Add **Hide/Show Friend Globe** (`IconToggleTileService`) from the Quick Settings edit panel to toggle icon visibility in one tap.
4. **ADB / Signature-protected receiver**:
   - Registered receiver: `com.gathin.friendglobe.launcher.ToggleIconReceiver`
   - Action: `com.gathin.friendglobe.TOGGLE_ICON`
   - Protection: `android:exported="false"` and signature-level permission `com.gathin.friendglobe.permission.TOGGLE_LAUNCHER`.
   - Broadcast command (requires same signing key, `system`, or `root` — blocked from non-rooted `adb shell` because `shell` UID 2000 does not hold the app's signature permission and implicit broadcasts do not reach `exported="false"` receivers):
     ```bash
     adb shell am broadcast -n com.gathin.friendglobe/.launcher.ToggleIconReceiver -a com.gathin.friendglobe.TOGGLE_ICON
     ```
   - **Non-rooted Android 12+ note:** `adb shell pm disable-user --user 0 com.gathin.friendglobe/com.gathin.friendglobe.LauncherAlias` is also blocked on non-rooted devices (verified on OPPO CPH2119, Android 12 / ColorOS V12.1: `SecurityException: Shell cannot change component state ... to 3`). Use the in-app toggle, Quick Settings tile, notification action, or dialer secret code on non-rooted devices.

### Caveats

- **OEM launcher caching**: Launchers on MIUI/HyperOS, ColorOS, OxygenOS, Realme UI, and Samsung One UI aggressively cache app lists. `LauncherIconManager.notifyLauncherRefresh()` sends a best-effort `ACTION_PACKAGE_CHANGED` broadcast (which Android protects from non-system apps, so `SecurityException` is caught and ignored); the system broadcast from `setComponentEnabledSetting()` still triggers updates, though the icon may take a few seconds to disappear or reappear.
- **Drawer placement after re-enabling**: When `.LauncherAlias` is re-enabled, many launchers place the restored icon at the end of the app drawer rather than its previous position.
- **Android 10+ synthesized icon (`android:enabled="false"` active)**: On Android 10 (API 29) and higher, `LauncherAppsService` may inject a synthetic `AppDetailsActivity` icon (tapping it opens **App Info**, verified on OPPO CPH2119 / ColorOS V12.1) when `SHOW_HIDDEN_LAUNCHER_ICON_APPS_ENABLED` is active and a non-system app with requested permissions disables a default-enabled launcher alias. `.LauncherAlias` is currently set to `android:enabled="false"` in `AndroidManifest.xml` to avoid that condition, which means a fresh install starts with no launcher icon until enabled via an unhide path (`*#*#3743634#*#*`, Quick Settings tile, or notification action). The matching default-hidden assumptions are updated in `LauncherIconManager.readPersistedHidden()` (default and catch fallback `true`), `LauncherIconManager.isAliasEnabledInPM()` (null fallback `false`), `LauncherIconManager.isComponentStateEnabled()` (`COMPONENT_ENABLED_STATE_DEFAULT` and `else` -> `false`), and `LauncherIconManagerTest.kt`. Test fresh installs on target Android 10+ builds/OEMs before shipping.
- **Settings -> Apps always visible (no Open button while hidden)**: Hiding a launcher icon never hides the package from Android Settings -> Apps, App Info, or Installed Apps (Android provides no official API to hide an installed app from Settings), and never blocks uninstall. However, because `.LauncherAlias` is the only `MAIN`/`LAUNCHER` component, Android hides or disables App Info's **Open** button while the icon is disabled. Keep at least one unhide path (dialer code, notification permission, or Quick Settings tile) available.
- **Play Store policy**: Hiding an app's launcher icon without a clear user-facing purpose, transparent disclosure, and reliable unhide mechanism can violate Google Play's Deceptive Behavior / Malware policies. Keep the confirmation dialog, helper text, and recovery paths prominent if distributing on Play Store.
