# Friend Globe iOS Companion App

Native SwiftUI companion app (`com.gathin.friendglobe`, v1.5.3 / build 16) for iOS 16.0+. It mirrors the Android companion app (`companion-mobile-app/`) so iPhone users appear identically on the Friend Globe Android TV map (`launcher/`) using the same Firebase Realtime Database schema.

## Architecture Overview

- **Language & UI:** Swift 5.9+, SwiftUI, dark-only theme, deployment target iOS 16.0+.
- **Project generation:** Declarative [XcodeGen](https://github.com/yonaskolb/XcodeGen) (`companion-ios-app/project.yml`) — no hand-authored `.pbxproj` XML, friendly for Windows-first development.
- **Backend:** Pure `URLSession` Firebase REST + SSE client (Anonymous Auth, token refresh, `/friendRegistry/{uid}`, `/owntracks/{uid}/{writeToken}`, `/syncRequests/{uid}` SSE stream). Zero third-party SPM dependencies.
- **Assets:** `FriendGlobe/Resources/emojis.json` (verbatim copy of Android's 1,006-emoji catalog) and a 1024×1024 RGB `AppIcon.png` matching the Android adaptive icon.

## Firebase Configuration (No Secrets in Git)

Never commit `GoogleService-Info.plist`, `FirebaseConfig.plist`, API keys, or private RTDB URLs.

`FirebaseConfig.load(bundle:)` resolves credentials in priority order and ignores empty values or placeholders (`$(...)`, `${...}`, `<YOUR_...>`, `<...>`):

1. **`GoogleService-Info.plist`** in the app bundle (`API_KEY`, `DATABASE_URL`, `PROJECT_ID`)
2. **`FirebaseConfig.plist`** in the app bundle (`API_KEY`, `DATABASE_URL`, `PROJECT_ID`)
3. **`Info.plist`** keys (`FIREBASE_API_KEY`, `FIREBASE_DATABASE_URL`, `FIREBASE_PROJECT_ID`)

### Local setup (macOS / Xcode)

Copy `Config/FirebaseConfig.example.plist` to `FriendGlobe/FirebaseConfig.plist` (gitignored) and replace the `<YOUR_...>` placeholders, or place your downloaded `GoogleService-Info.plist` inside `FriendGlobe/` (also gitignored) before running `xcodegen generate`.

### CI setup (GitHub Actions secrets)

Add these optional repository secrets under **Settings → Secrets and variables → Actions**:

- `FIREBASE_API_KEY`
- `FIREBASE_DATABASE_URL`
- `FIREBASE_PROJECT_ID`

When set, `.github/workflows/ios-build.yml` injects them into `FriendGlobe/Info.plist` during the build via `/usr/libexec/PlistBuddy` without committing them to git. If omitted, the workflow still builds and tests using placeholder values (you can inject config when re-signing or supply a plist locally).

## Building an Unsigned `.ipa` from Windows via GitHub Actions

This repo can be developed on Windows and compiled, unit-tested, and packaged on macOS in CI:

1. Push changes touching `companion-ios-app/**` or `.github/workflows/ios-build.yml` (or open a pull request), **or** run the **iOS Build & Test** workflow manually via `workflow_dispatch`.
2. The `macos-latest` runner installs `xcodegen`, optionally injects the Firebase secrets, generates `FriendGlobe.xcodeproj`, picks an available iPhone Simulator dynamically, runs `xcodebuild test` (`FriendGlobeTests`), builds a Release `iphoneos` `.app` with `CODE_SIGNING_ALLOWED=NO`, and zips `Payload/FriendGlobe.app` into `FriendGlobe-unsigned.ipa`.
3. Download the **`FriendGlobe-unsigned-ipa`** artifact from the workflow run summary and unzip it to get `FriendGlobe-unsigned.ipa`.

### Local macOS build

```bash
brew install xcodegen
cd companion-ios-app
xcodegen generate
open FriendGlobe.xcodeproj
```

## Sideloading on iPhone

On iOS 16+, first enable **Settings → Privacy & Security → Developer Mode** (required after installing your first sideloaded app).

### AltStore / SideStore
1. Install AltStore (via AltServer on Windows/macOS) or SideStore on your iPhone using your Apple ID.
2. Transfer `FriendGlobe-unsigned.ipa` to your iPhone (iCloud Drive, Files, AirDrop, etc.).
3. Open AltStore/SideStore → **My Apps** → **`+`** → select `FriendGlobe-unsigned.ipa` to sign and install it with your Apple ID.
4. Free Apple IDs expire every **7 days** and allow up to 3 active sideloaded apps; keep AltStore/SideStore refresh active over Wi-Fi (or VPN for SideStore).

### Sideloadly (Windows / macOS)
1. Install Sideloadly and connect your iPhone over USB.
2. Drag `FriendGlobe-unsigned.ipa` into Sideloadly, enter your Apple ID, and click **Start**.
3. Trust your developer certificate under **Settings → General → VPN & Device Management**.
4. Re-install/refresh every 7 days with a free Apple ID (or yearly with a paid Apple Developer account).

## Upgrading to TestFlight / App Store Signing

When ready to move beyond 7-day sideloading:

1. Enroll in the [Apple Developer Program](https://developer.apple.com/programs/).
2. Register App ID `com.gathin.friendglobe`, ensure `UIBackgroundModes` (`location`, `fetch`) remain declared in `Info.plist` (these are app bundle `Info.plist` entries, not Apple Developer portal App ID capability toggles), and create a Distribution certificate + App Store provisioning profile (or use Xcode automatic signing with your `DEVELOPMENT_TEAM`).
3. In App Store Connect, create the **Friend Globe** app record matching bundle ID `com.gathin.friendglobe`.
4. Add your signing secrets (`.p12` cert, password, provisioning profile, App Store Connect API key) to GitHub Actions, replace `CODE_SIGNING_ALLOWED=NO` with `xcodebuild archive` + `xcodebuild -exportArchive` (using an `ExportOptions.plist`), and upload the signed `.ipa` with `xcrun altool --upload-app`, Transporter, or the App Store Connect API for TestFlight distribution.

## Android → iOS Parity & Limitations Matrix

| Feature | Status on iOS | Notes |
| --- | --- | --- |
| Firebase RTDB schema (`/friendRegistry/{uid}`, `/owntracks/{uid}/{writeToken}`, `/syncRequests/{uid}`) | **Exact parity** | Uses `URLSession` REST + SSE; strict `$other: false` fields; epoch-ms `tst`; `data:image/jpeg;base64,...` photos (`<= 24,000` chars). |
| Anonymous auth & token refresh | **Exact parity** | Pure REST (`identitytoolkit` / `securetoken`). |
| PIN lock, PBKDF2-HMAC-SHA256, recovery code & lockout | **Exact parity** | CommonCrypto `120,000` iterations, 12-char `XXXX-XXXX-XXXX` recovery code, escalating lockout with monotonic boot-time tamper protection. |
| Keychain backup hygiene | **Exact parity** | `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly` (excluded from iCloud backups, matching `allowBackup="false"`). |
| Emoji catalog & face photo cropper | **Exact parity** | Verbatim `emojis.json` (1,006 entries), circular mask cropper, JPEG compression loop fitting TV limits. |
| Adaptive location state machine | **Exact parity** | Same 1s/30s intervals, 3 km/h threshold, 90s cooldown, drift clamping, reliable-fix gate. |
| Dark theme & screens (`PinLockView`, `OnboardingView`, `DashboardView`) | **Exact parity** | Verbatim palette from Android Compose UI. |
| Background survival | **Adapted** | `Always` location permission, `allowsBackgroundLocationUpdates`, `pausesLocationUpdatesAutomatically = false`, Significant Location Changes, `BGAppRefreshTask`, `beginBackgroundTask`. |
| Privacy curtain (`FLAG_SECURE` alternative) | **Adapted** | Full-screen App Switcher cover + `UIScreen.isCaptured` blur banner (iOS has no public `FLAG_SECURE`). |
| Bluetooth telemetry | **Adapted** | `AVAudioSession` active audio route outputs (`bluetoothA2DP`, `bluetoothHFP`, `bluetoothLE`, `carAudio`); omitted when inactive so radio state is never falsely reported off. |
| Local notifications | **Adapted** | `UNUserNotificationCenter` for GPS-off reminder and TV ping notice. |
| Update check | **Adapted** | Read-only HTTPS version check showing an informational banner; never downloads/installs binaries. |
| 24×7 Setup Guide | **Adapted** | Replaces OEM Auto-Start/Battery guides with iOS checks: Always Allow, Precise Location, Background App Refresh, Low Power Mode, Notifications. |
| Ringer / mute switch (`ringer`) | **Excluded** | No public iOS API; key omitted from `/owntracks` payloads. |
| Hide app launcher icon (`.LauncherAlias`) | **Excluded** | Forbidden by iOS. |
| Dialer secret codes (`*#*#...#*#*`) | **Excluded** | No iOS Phone app hook. |
| Device Admin uninstall PIN block | **Excluded** | Forbidden by iOS (Screen Time guidance shown instead). |
| Quick Settings hide/show tile & ongoing recovery notification | **Excluded** | Not supported on iOS. |
| In-app APK self-install & classic bonded BT reflection | **Excluded** | Forbidden / unavailable on iOS. |
