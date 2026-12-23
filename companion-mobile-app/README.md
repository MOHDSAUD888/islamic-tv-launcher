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

## Resilient Location

The `com.gathin.friendglobe.location.resilient` package provides a standalone, honest fallback location stack surfaced in the **Location status** card on `DashboardScreen`. Existing `LocationTrackingService` and `BootReceiver` remain untouched on this branch; the new `LocationForegroundService` and `BootCompletedReceiver` run only when the user enables **Keep location ready in background**.

### Fallback Tiers

1. **LIVE (`LIVE_PRECISE` / `LIVE_APPROXIMATE`)**: `FusedLocationProviderClient.getCurrentLocation()` with an 8 s timeout when system Location is ON and foreground location permission is granted. Labels follow granted permission rather than guessing GPS vs. network.
2. **CACHED (`CACHED`)**: Freshest valid fix between `fusedClient.lastLocation` (using its real `location.time`) and local `SharedPreferences` cache (`resilient_location_prefs`), max age **10 minutes** (configurable in `LocationResolver`). Skipped if location permission is revoked.
3. **IP_ESTIMATE (`IP_ESTIMATE`)**: City-level estimate from `GET https://api.bigdatacloud.net/data/reverse-geocode-client?localityLanguage=en` (**no coordinates sent**), 5 s timeout, **30-minute** cache, no retry loop, and `accuracyMeters` forced to `null`. Used **only** when the user explicitly turns on **Use approximate IP location** (denying location permission is never treated as consent). Turning consent off purges the IP cache immediately.
4. **Unavailable (`null`)**: Displayed as **Location unavailable** — coordinates are never invented.

### System Location Toggle Limitation

Android does not allow normal apps to bypass or silently turn on the system Location toggle. `LocationRepository.observeLocation()` listens for `LocationManager.PROVIDERS_CHANGED_ACTION` (and `MODE_CHANGED_ACTION` on API 28+) using `LocationManagerCompat.isLocationEnabled()` and unregisters the receiver when collection ends. When Location is OFF, the card shows a warning banner with a shortcut to **Location Settings**.

### Foreground Service & Boot Behaviour

- `LocationForegroundService` is started from a visible Activity with `ServiceCompat.startForeground(..., FOREGROUND_SERVICE_TYPE_LOCATION)` after checking foreground location permission and catching `SecurityException` and API 31+ `ForegroundServiceStartNotAllowedException`.
- **Restart policy**: Returns `START_STICKY` only after opt-in, permission checks, and `startForeground` succeed (sticky `null`-intent restarts re-validate opt-in and permissions). Returns `START_NOT_STICKY` on the notification **Stop** action (which also clears persisted opt-in), missing opt-in/permission, or blocked foreground starts.
- `BootCompletedReceiver` (`android:exported="false"`, `BOOT_COMPLETED` only, **no WorkManager** because workers do not inherit the boot receiver background-start exemption) restarts `LocationForegroundService` directly only when the user opted in **and** holds `ACCESS_BACKGROUND_LOCATION` (API 29+) plus foreground permission. Otherwise (or if direct restart throws), it posts an **Open the app to resume** notification when notifications are allowed.
- **Note on `android:exported="false"` & Android 15/16**: Some OEMs/Lint tooling prefer `exported="true"` for static `BOOT_COMPLETED` filters (protected system broadcast). On Android 15/16 (`targetSdk 35/36`), direct foreground-service starts from `BOOT_COMPLETED` face stricter OS enforcement — test on target devices before relying on direct restart.

### Play Console Declarations & Third-Party Privacy

- **Background Location declaration**: Required on Google Play if distributing with `ACCESS_BACKGROUND_LOCATION`. Explain clearly that it is requested optionally (only after an in-app disclosure dialog) to restart the location-ready service after reboot, and include a demo video in Play Console.
- **Foreground Service declaration**: Declare the `location` foreground service type in Play Console, describing the user-initiated **Keep location ready in background** switch and persistent **Stop** notification.
- **Third-party IP data (Privacy Policy & Data safety)**: When **Use approximate IP location** is enabled, the app calls BigDataCloud (`api.bigdatacloud.net`) with no coordinates attached. BigDataCloud still sees the device's public IP address and returns city-level coordinates under its client-side fair-use policy (excessive/high-volume traffic can trigger blocks such as HTTP 402; use a keyed plan if scaling). Disclose approximate location / IP address transmission to a third party in the Privacy Policy and Play Store Data safety form.

### SDK / Build Note

This branch keeps the repository's existing `minSdk = 26`, `compileSdk = 34`, `targetSdk = 34` (AGP `8.5.2`, Gradle `8.9`). Moving to `compileSdk 36` / `targetSdk 36` requires installing `android-36`, upgrading to **AGP `8.9.1+`** and **Gradle `8.11.1+`**, and adding edge-to-edge inset padding to `OnboardingScreen.kt`. Lowering `minSdk` to `24` also requires guarding existing API 28 `ImageDecoder` calls in `AvatarPhotoEncoder.kt`.

### Manual Test Checklist

- Location ON + permission granted: shows `LIVE · Precise` (or `LIVE · Approximate` for approximate-only) with accuracy.
- Toggle system Location OFF: switches to `CACHED` (with live age), then `Approximate · IP` (only with consent) after 10 min, or `Location unavailable`. No crash. Toggle ON: live resumes.
- Permission revoked: no crash on next launch; IP used only if consent switch is ON; permanent denial offers **Open App Settings**.
- Offline, toggle OFF, expired cache: shows `Location unavailable`.
- Notification permission denied (API 33+): app continues to work without crashing.
- Reboot with and without `ACCESS_BACKGROUND_LOCATION`: service resumes directly when granted (and allowed by OS), otherwise **Open the app to resume** notification appears.
- Unit tests pass: `.\gradlew.bat testDebugUnitTest --no-daemon`.
