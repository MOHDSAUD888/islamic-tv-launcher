# Friend Globe iOS Companion App — Design Spec

## Intent & Why
Port the Android Friend Globe companion app (`companion-mobile-app/`, `com.gathin.friendglobe` v1.5.3) to native iOS (`companion-ios-app/`, bundle ID `com.gathin.friendglobe`) so iPhone users appear identically on the Friend Globe Android TV map (`launcher/`) using the exact same Firebase Realtime Database schema.

## Architecture & Tech Stack
- **Language / UI:** Native Swift 5.9+ and SwiftUI, deployment target **iOS 16.0+**.
- **Project generation (Windows-friendly):** Declarative **XcodeGen** (`companion-ios-app/project.yml`) generating `FriendGlobe.xcodeproj` on macOS — no hand-authored `.pbxproj` XML.
- **CI / Build:** GitHub Actions workflow `.github/workflows/ios-build.yml` (`macos-latest`, path-filtered to `companion-ios-app/**` and itself, plus `workflow_dispatch`): runs `xcodegen`, executes `FriendGlobeTests` on an iOS Simulator, and packages an **unsigned `.ipa`** (`FriendGlobe-unsigned.ipa`) ready for AltStore / Sideloadly / SideStore (or later TestFlight signing).
- **Backend client:** Pure `URLSession` Firebase REST + SSE client (no `firebase-ios-sdk` / SPM bloat, ~30–45s builds, 100% unit-testable with `URLProtocol`):
  - Anonymous Auth: `POST https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=<API_KEY>`
  - Token Refresh: `POST https://securetoken.googleapis.com/v1/token?key=<API_KEY>`
  - Profile Write: `PUT {dbURL}/friendRegistry/{uid}.json?auth={idToken}`
  - Location Ping: `PUT {dbURL}/owntracks/{uid}/{writeToken}.json` (with `?auth={idToken}` when available; also valid unauthenticated via `writeToken` rule)
  - On-Demand TV Sync Listener: `GET {dbURL}/syncRequests/{uid}.json?auth={idToken}` with `Accept: text/event-stream` (SSE), skipping the initial snapshot and firing when subsequent numeric timestamp `> lastTs`, with automatic token refresh & reconnect backoff.
- **Config / Secrets:** Never commit API keys, database URLs with secrets, or `GoogleService-Info.plist`. Load config at runtime in priority order: (1) `GoogleService-Info.plist` (`API_KEY`, `DATABASE_URL`, `PROJECT_ID`), (2) `FirebaseConfig.plist`, (3) `Info.plist` keys (`FIREBASE_API_KEY`, `FIREBASE_DATABASE_URL`, `FIREBASE_PROJECT_ID`) populated by CI secrets if present.

## Firebase RTDB Contract (Binding with TV Launcher & `database.rules.json`)
1. **`/friendRegistry/{uid}`** (strict `$other: false` — NO extra keys allowed!):
   - `displayName`: String, trimmed, default `"Friend"`, max 64 chars.
   - `emoji`: String, trimmed, default `"😎"`, non-empty, max **16 UTF-16 code units** (safe against ZWJ emojis).
   - `vehiclePref`: String, lowercased (`en_US_POSIX`), one of `"auto"`, `"bike"`, `"scooter"`, `"car"`, `"cycle"`, default `"auto"`, max 16 chars.
   - `photoData`: String, `""` or `data:image/jpeg;base64,...` with total length `<= 24_000` (TV `GlassDevicesCard` ONLY renders `data:image/`, never `https://`).
   - `writeToken`: String, 36 lowercase hex chars (18 bytes `SecRandomCopyBytes`), preserved if length `>= 24 && <= 64`.
   - `deviceId`: String (optional; omitted if empty), sanitized `[a-z0-9_-]`, lowercased, max 64 chars. Generated as 32-char lowercase hex UUID persisted in Keychain (`AfterFirstUnlockThisDeviceOnly`) so TV deduplicates across re-auths.
   - `isSharingLocation`: JSON Boolean.
   - `updatedAt`: `{".sv": "timestamp"}` (numeric epoch ms on server).
2. **`/owntracks/{uid}/{writeToken}`** (flat single object via `PUT`):
   - `_type`: `"location"` (required by rules).
   - `lat`: JSON Number, clamped `-90.0...90.0`.
   - `lon`: JSON Number, clamped `-180.0...180.0` (preferred over `lng`).
   - `tst`: JSON Number, **Unix epoch milliseconds** (`Int64`, always `>= 10_000_000_000` so TV recognizes ms and sub-second `/syncRequests` replies satisfy `f.lastUpdated > pendingPingPrevUpdated`).
   - `vel`: JSON Number (Int), km/h clamped `0...250`.
   - `cog`: JSON Number (Int), bearing normalized `0..<360`.
   - `acc`: JSON Number (Int), horizontal accuracy meters `>= 0`.
   - `tid`: String, initials from `displayName` (`"FG"` if empty, first 2 chars if 1 word, first char of first 2 words if 2+, uppercased `en_US_POSIX`).
   - `batt`: JSON Number (Int `0...100`) — **omitted** if unknown (`-1` / simulator).
   - `bt`: strict JSON Boolean — **omitted** if unavailable.
   - `btName`: String (trimmed, max 24 chars) — **only included when `bt` is present and name is non-empty**.
   - `chg`: strict JSON Boolean — **omitted** if unknown.
   - `wifi`: strict JSON Boolean — **omitted** if unknown.
   - `cell`: strict JSON Boolean — **omitted** if unknown.
   - `gps`: strict JSON Boolean — **omitted** if unknown.
   - `ringer`: **omitted** on iOS (no public API for hardware mute switch).
3. **`/syncRequests/{uid}`**: numeric ms timestamp written by TV. Skip initial SSE snapshot; on subsequent `ts > lastTs`, trigger immediate high-accuracy fix and push ping with fresh epoch-ms `tst`.
4. Never write to legacy `/users/{id}`.

## Full Feature Parity Scope

### 100% Exact Parity
- **PIN Lock & Recovery:** 4–6 ASCII-only digits (`'0'...'9'`); `PBKDF2-HMAC-SHA256` via CommonCrypto (`120_000` iterations, 16-byte random salt, 256-bit derived key, standard Base64, constant-time compare); 12-char recovery code `XXXX-XXXX-XXXX` using 32-char alphabet `"ABCDEFGHJKLMNPQRSTUVWXYZ23456789"`; saved-code checkbox gate; rotates both PIN & recovery code on reset; escalating lockout (`1–4` free, `5→30s`, `6→60s`, `7→120s`, `8→300s`, `9→900s`, `10+→1800s` cap) with dual wall-clock + `mach_continuous_time()` + `kern.boottime` reboot/clock-tamper resistance; `MM:SS` ceiling countdown; immediate lock on `scenePhase == .background` / `willResignActive`; `pinSessionEpoch` discarding stale async PBKDF2 results (still recording wrong attempt if not unlocked).
- **Storage & Backup Hygiene:** All secrets/tokens/PIN/recovery/lockout/deviceId/writeToken stored in iOS Keychain with `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly` (excluded from iCloud backups, matching Android `allowBackup="false"`). `signOut()` clears profile/session fields but **preserves** Firebase `auth.uid` / `refreshToken`, `deviceId`, and PIN/recovery/lockout state.
- **Profile, Emojis & Face Photo Cropper:** Verbatim bundled `emojis.json` (1,006 entries across `All`, `Smileys`, `People`, `Animals`, `Sports`, `Vehicles`, `Food`, `Fun`, search by glyph or name, fallback 3 emojis); `PhotosPicker` image selection → EXIF-normalized bitmap downscaled to max `768px` → `AvatarCropSheet` (`248pt` square viewport, circular dim mask `#A6030712`, `#FFFC00` ring, pinch `1...4x` + drag pan clamped, zoom slider `1...4x`, Rotate `90°` resetting pan, Reset, Cancel/Use Photo) → aspect-fill `#142240`, tries sizes `[128, 112, 96, 80]` × JPEG qualities `[0.78, 0.66, 0.54, 0.42, 0.32]` until raw bytes `<= 16_500` and total `data:image/jpeg;base64,...` length `<= 24_000`.
- **Adaptive Location State Machine:** Exact thresholds from Android `LocationTrackingService`: `MOVING_INTERVAL_MS = 1_000`, `IDLE_INTERVAL_MS = 30_000`, `IDLE_HEARTBEAT_MS = 30_000`, `MOVING_SPEED_KMH = 3.0`, fast speed `12.0`, `MOVING_COOLDOWN_MS = 90_000`, `MIN_DISTANCE_METERS = 2.5`, `driftThreshold = clamp(acc * 0.85, 14, 40)`, `reliableFix = acc <= 35`, `speedKmh = 0` when `!movingNow && !realDisplacement && rawSpeedKmh < 10.0`, `nextHeartbeatDelayMs`, `hasCachedCoordinates`.
- **UI & Theme:** Exact dark-only palette (`#02040B → #060B18 → #0A1530`, `#FFFC00`, `#6BE3FF`, `#10192E`, `#233252`, `#17233F`, `#B3C0DC`, `#4CE0B3`, `#FF8A80`, `#FF7A7A`, `#FF5252`, `#FFD54F`, `#142240`, `#0C162B`, `#050A14`, `#A6030712`), `PinLockView` (64pt circular pad, haptics, 6 dot slots), `OnboardingView` (avatar tap, photo actions, name max 64, vehicle chips, search, category chips, 7-col grid), `DashboardView` (header, optional read-only update banner, Live Location switch, iOS 24×7 Setup Guide, Live Telemetry card with 5s ticker, Sync Location Now button, iOS Privacy & Controls card, footer with version/Check Update/Reset & Sign Out).

### Adapted for iOS Platform Constraints
- **Background survival:** `Always` location authorization + `allowsBackgroundLocationUpdates = true` + `pausesLocationUpdatesAutomatically = false` + `desiredAccuracy` switching (`kCLLocationAccuracyBest` vs `kCLLocationAccuracyHundredMeters`) + `startMonitoringSignificantLocationChanges()` (survives termination & reboot) + `BGAppRefreshTask` (`com.gathin.friendglobe.refresh`) + `beginBackgroundTask(withName:expirationHandler:)` around network pushes.
- **Privacy curtain:** Full-screen cover in App Switcher (`willResignActive` / inactive `scenePhase`) + `UIScreen.isCaptured` blur banner (since iOS has no public `FLAG_SECURE`).
- **Bluetooth telemetry:** `AVAudioSession.sharedInstance().currentRoute.outputs` checks active Bluetooth/CarPlay audio routes (`bluetoothA2DP`, `bluetoothHFP`, `bluetoothLE`, `carAudio`) — reports `bt = true` + `btName` when connected, **omits** `bt`/`btName` when no route is active (never falsely reports radio off).
- **Local notifications:** GPS-off reminder (`friendglobe_gps_off`) and TV ping notice (`friendglobe_tv_ping`), using `UNUserNotificationCenter`.
- **Update check:** Read-only check against `https://saud-friend-globe-888.web.app/app/version.json?t=<ms>` (validates HTTPS + `versionCode > localVersionCode`) showing informational banner only — never downloads or installs binaries.
- **iOS 24×7 Setup Guide:** Replaces Android OEM Auto-Start / Battery Unrestricted / Lock in Recents with actionable iOS checks: Location `Always Allow`, Precise Location ON, Background App Refresh ON, Low Power Mode awareness, Notifications ON.

### Android-Only / Intentionally Excluded (Documented in UI & README)
- Hide app launcher icon (`.LauncherAlias` + `setComponentEnabledSetting`) — forbidden by iOS.
- Dialer secret codes (`*#*#8887552354#*#*`, `*#*#3743634#*#*`, `*#*#46733647263#*#*`) — no iOS Phone hook.
- Device Admin uninstall PIN block — forbidden by iOS (Screen Time guide shown in `DashboardView` instead).
- Ongoing non-dismissible icon-recovery notification, Quick Settings hide/show tile, signature-protected `ToggleIconReceiver`.
- In-app APK self-install, classic bonded BT device reflection, `AudioManager.ringerMode` (`ringer` omitted).

## Verification Constraints (Windows Dev Host)
- This workstation runs Windows without `swift`/`xcodebuild`. Every Swift file must be written strictly for **Swift 5.9 / iOS 16.0+** with clean imports and verified by careful task-scoped code review + static consistency checks (symbol names, types, JSON schema, `project.yml`, `Info.plist`).
- **Full compiler + XCTest verification + unsigned `.ipa` build** runs on GitHub Actions `macos-latest` via `.github/workflows/ios-build.yml` once the user approves pushing the branch to `MOHDSAUD888/islamic-tv-launcher`.

## Non-Goals
- Modifying Android `launcher/`, `companion-mobile-app/`, or `firebase/` code/rules.
- Pushing to a remote branch or adding secrets without explicit user approval.
