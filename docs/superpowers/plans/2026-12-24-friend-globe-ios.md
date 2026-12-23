# Friend Globe iOS Companion App Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the native Swift/SwiftUI iOS companion app (`companion-ios-app/`) with full iOS-portable feature parity with Android `companion-mobile-app` v1.5.3, XcodeGen project definition, XCTest suite, and GitHub Actions macOS CI workflow producing an unsigned `.ipa`.

**Architecture:** Native Swift 5.9+ / SwiftUI (iOS 16.0+) under `companion-ios-app/`, generated cleanly by XcodeGen (`project.yml`) and built/tested on `macos-latest`. Uses a pure `URLSession` Firebase Anonymous Auth + RTDB REST + SSE client (zero heavy SPM deps), `CommonCrypto` PBKDF2, `Security.framework` Keychain (`AfterFirstUnlockThisDeviceOnly`), `CoreLocation` (`Always` + significant-location-change + `BGAppRefreshTask`), `NWPathMonitor`, `AVAudioSession`, `UIDevice` battery, and `CoreGraphics` circular avatar cropper/encoder.

**Tech Stack:** Swift 5.9+, SwiftUI, UIKit interop (AppDelegate/PhotosUI/Haptics), Foundation, Security, CommonCrypto, CoreLocation, Network, AVFoundation, BackgroundTasks, UserNotifications, CoreGraphics, ImageIO, XCTest, XcodeGen, GitHub Actions (`macos-latest`).

**Spec:** `docs/superpowers/specs/2026-12-24-friend-globe-ios-design.md`

## Global Constraints

- Target directory: `companion-ios-app/` + `.github/workflows/ios-build.yml` + minimal `.gitignore` append. NEVER modify `launcher/`, `addons/`, `companion-mobile-app/`, or `firebase/`.
- Deployment target: `iOS 16.0`, Swift `5.9`, bundle ID `com.gathin.friendglobe`, version `1.5.3` (build `16`).
- Zero committed secrets: do NOT copy API keys/app IDs from `google-services.json` or `local.properties` into any tracked file. `FirebaseConfig` reads `GoogleService-Info.plist`, `FirebaseConfig.plist`, or `Info.plist` keys injected by CI secrets.
- Strict `/friendRegistry/{uid}` schema (`$other: false`): keys MUST be only `displayName` (1..64), `emoji` (non-empty, `<= 16` UTF-16 code units), `vehiclePref` (`<= 16`, lowercased), `photoData` (`""` or `data:image/jpeg;base64,...` `<= 24_000` chars), `writeToken` (`24..64`, generated 36 lowercase hex), `isSharingLocation` (JSON Bool), `updatedAt` (`{".sv": "timestamp"}`), and optional `deviceId` (omitted when empty, `<= 64`, `[a-z0-9_-]`).
- Strict `/owntracks/{uid}/{writeToken}` schema: flat JSON object via `PUT`; MUST include `"_type": "location"`, numeric `lat` (`-90...90`), `lon` (`-180...180`), `tst` (Unix epoch **ms** `Int64`), `vel` (Int km/h `0...250`), `cog` (Int `0..<360`), `acc` (Int `>= 0`), string `tid`. Optional numeric `batt` (`0...100`, omitted when unknown). Optional strict JSON Booleans `bt`, `chg`, `wifi`, `cell`, `gps` (omitted when unknown). Optional `btName` (trimmed `<= 24`, only when `bt` is non-nil and name non-empty). `ringer` omitted on iOS.
- PIN crypto exact parity: 4–6 ASCII digits `'0'...'9'` only; `PBKDF2-HMAC-SHA256`, `120_000` iterations, `16`-byte salt, `256`-bit key, standard Base64, constant-time compare. Recovery code `XXXX-XXXX-XXXX` using `"ABCDEFGHJKLMNPQRSTUVWXYZ23456789"`.
- Lockout schedule exact parity: attempts `1..4` -> `0ms`, `5` -> `30s`, `6` -> `60s`, `7` -> `120s`, `8` -> `300s`, `9` -> `900s`, `10+` -> `1800s` (`MAX_LOCKOUT_MS`). Clock-tamper & reboot resistant via wall clock + `mach_continuous_time()` + `kern.boottime`.
- Location state machine exact parity: `movingInterval = 1.0s`, `idleInterval = 30.0s`, `idleHeartbeat = 30.0s`, `movingSpeedKmh = 3.0`, `fastSpeedKmh = 12.0`, `movingCooldown = 90.0s`, `minDistanceMeters = 2.5`, `driftThreshold = clamp(acc * 0.85, 14.0, 40.0)`, `reliableFix = acc <= 35.0`.
- Avatar crop/encode exact parity: EXIF-normalized max `768px`, zoom `1...4`, rotate `90°` step (resets pan), background `#142240`, sizes `[128, 112, 96, 80]` × JPEG qualities `[0.78, 0.66, 0.54, 0.42, 0.32]`, raw bytes `1...16_500`, total data URL `<= 24_000` chars.
- Theme hex colors exact parity: gradient `#02040B → #060B18 → #0A1530`, primary `#FFFC00` (onPrimary `#0A0D14`), secondary `#6BE3FF` (onSecondary `#04121F`), surface `#10192E`, stroke `#233252`, surfaceVariant `#17233F`, muted `#B3C0DC`, mint `#4CE0B3`, errorCoral `#FF8A80`, warn `#FF7A7A`, dotOff `#FF5252`, errorBg `#2B1722`, errorBorder `#6B2B3A`, amber `#FFD54F`, avatarBg `#142240`, cropBg `#0C162B`, cropViewport `#050A14`, cropMask `#A6030712`.
- All Swift code must target Swift 5.9 / iOS 16.0 with explicit imports and no macOS/Windows-incompatible syntax. Because `swift`/`xcodebuild` are unavailable on Windows, each task reports exact static verification performed (file/JSON checks, Python-verified logic checks where applicable) and notes that full `xcodebuild test` runs on GitHub Actions `macos-latest`.

## Review Focus

1. **Multi-codepoint ZWJ emoji exceeding Firebase's 16-char UTF-16 limit**: `PayloadValidator.sanitizeEmoji` must enforce `.utf16.count <= 16` (not just `.count <= 16`), falling back cleanly to `"😎"` rather than producing a rejected write or split grapheme. (Pinned in Task 2 tests.)
2. **Sub-second `/syncRequests` ping reply silently ignored by TV**: TV checks `f.lastUpdated > pendingPingPrevUpdated`; `buildLocationPing` must emit `tst` in Unix epoch **milliseconds** (`>= 10_000_000_000`) and `FirebaseRTDBClient` SSE must skip the initial snapshot and only trigger when `ts > lastTs`. (Pinned in Task 2 & Task 4 tests.)
3. **JSON boolean vs integer coercion breaking TV `instanceof Boolean` checks**: `bt`, `chg`, `wifi`, `cell`, `gps` serialized via `JSONSerialization` from Swift `Bool` (bridging to `CFBoolean`), never `Int` `0/1` or `String`. (Pinned in Task 2 tests.)
4. **Backward/forward wall-clock tamper or reboot during PIN lockout**: `PinLockManager.remainingLockoutMs` must use monotonic `mach_continuous_time()` when boot time matches and fall back cleanly to wall clock capped at `MAX_LOCKOUT_MS` after reboot. (Pinned in Task 3 tests.)
5. **Firebase token expiration during long background sessions & SSE reconnect**: `FirebaseAuthClient.validIdToken()` must refresh automatically before expiry (with 60s skew), and `FirebaseRTDBClient` must reconnect SSE with backoff without duplicate callbacks or leaking `refreshToken` on `signOut()`. (Pinned in Task 4 tests.)

---

### Task 1: Project Scaffold, Config, Theme, Assets & CI

**Files:**
- Create: `companion-ios-app/project.yml`
- Create: `companion-ios-app/FriendGlobe/Info.plist`
- Create: `companion-ios-app/Config/FirebaseConfig.example.plist`
- Create: `companion-ios-app/FriendGlobe/Resources/emojis.json` (verbatim copy from `companion-mobile-app/app/src/main/assets/emojis.json`)
- Create: `companion-ios-app/FriendGlobe/App/AppTheme.swift`
- Create: `companion-ios-app/FriendGlobe/Data/FirebaseConfig.swift`
- Create: `companion-ios-app/FriendGlobe/Assets.xcassets/Contents.json`
- Create: `companion-ios-app/FriendGlobe/Assets.xcassets/AccentColor.colorset/Contents.json`
- Create: `companion-ios-app/FriendGlobe/Assets.xcassets/AppIcon.appiconset/Contents.json`
- Create: `companion-ios-app/FriendGlobe/Assets.xcassets/AppIcon.appiconset/AppIcon.png` (1024×1024 generated PNG matching Android `ic_launcher_background` + `ic_launcher_foreground`)
- Create: `.github/workflows/ios-build.yml`
- Create: `companion-ios-app/README.md`
- Modify: `.gitignore`

**Interfaces:**
- Produces:
  - `AppTheme` enum (`snapYellow`, `onPrimary`, `orbitBlue`, `onSecondary`, `deepSpace`, `cardSurface`, `cardStroke`, `surfaceVariant`, `textPrimary`, `textMuted`, `mint`, `errorCoral`, `warningRed`, `dotOffRed`, `errorSurface`, `errorBorder`, `amber`, `avatarBg`, `avatarBgAlt`, `emojiBoxBg`, `cropDialogBg`, `cropViewportBg`, `cropMask`, `cropSliderInactive`, `updateBannerBg`, `elevatedDialog`, `backgroundGradient`, `Color(hex:alpha:)`)
  - `FirebaseConfig` struct (`apiKey: String`, `databaseURL: String`, `projectId: String`, `isConfigured: Bool`, `static func load(bundle: Bundle = .main) -> FirebaseConfig`)
  - XcodeGen target names: `FriendGlobe` (app, iOS 16.0, bundle ID `com.gathin.friendglobe`), `FriendGlobeTests` (unit-test bundle depending on `FriendGlobe`)

- [ ] **Step 1:** Copy `companion-mobile-app/app/src/main/assets/emojis.json` verbatim to `companion-ios-app/FriendGlobe/Resources/emojis.json` and verify exact byte count (`33,968`) and 1,006 valid 3-element JSON tuples via Python.
- [ ] **Step 2:** Generate `AppIcon.png` (1024×1024 RGB PNG, no alpha channel — Apple requirement!) using a short Python script matching Android's `#0B1630 → #071024 → #02050D` dark gradient, translucent blue orb, mint ring, `#FFFC00` map pin, and `#4CE0B3` center dot. Verify PNG dimensions and mode (`RGB`, `1024×1024`).
- [ ] **Step 3:** Create `Assets.xcassets` JSON files, `project.yml` (referencing `FriendGlobe`, `FriendGlobeTests`, `Info.plist`, `Resources/emojis.json`, `Assets.xcassets`, `IPHONEOS_DEPLOYMENT_TARGET: "16.0"`, `SWIFT_VERSION: "5.9"`, `GENERATE_INFOPLIST_FILE: NO`, `MARKETING_VERSION: "1.5.3"`, `CURRENT_PROJECT_VERSION: "16"`), `Info.plist` (location/photo permissions descriptions, `UIBackgroundModes: [location, fetch]`, `BGTaskSchedulerPermittedIdentifiers: [com.gathin.friendglobe.refresh]`, `CFBundleURLTypes: [friendglobe]`, optional `${FIREBASE_*}` keys, `ITSAppUsesNonExemptEncryption: false`), and `Config/FirebaseConfig.example.plist`.
- [ ] **Step 4:** Create `AppTheme.swift` and `FirebaseConfig.swift` (priority: `GoogleService-Info.plist` → `FirebaseConfig.plist` → `Info.plist`, ignoring empty or placeholder `$(...)` / `<YOUR_...>` values).
- [ ] **Step 5:** Create `.github/workflows/ios-build.yml` (triggers: `push`/`pull_request` on `companion-ios-app/**` and workflow file, plus `workflow_dispatch`; `macos-latest`; installs `xcodegen`; optionally injects `FIREBASE_API_KEY`, `FIREBASE_DATABASE_URL`, `FIREBASE_PROJECT_ID` secrets into `Info.plist` via `PlistBuddy`; dynamically selects an installed iPhone Simulator; runs `xcodebuild test`; builds unsigned `.ipa` with `CODE_SIGNING_ALLOWED=NO` into `Payload/FriendGlobe.app` → `FriendGlobe-unsigned.ipa` artifact).
- [ ] **Step 6:** Append iOS ignore patterns to `.gitignore` (`companion-ios-app/Config/GoogleService-Info.plist`, `companion-ios-app/Config/FirebaseConfig.plist`, `companion-ios-app/FriendGlobe/GoogleService-Info.plist`, `companion-ios-app/*.xcodeproj/`, `companion-ios-app/build/`, `*.ipa`, `*.mobileprovision`).
- [ ] **Step 7:** Write `companion-ios-app/README.md` covering Windows→GitHub Actions `.ipa` build, AltStore/Sideloadly/SideStore sideloading, TestFlight signing upgrade path, Firebase config setup, and full Android→iOS parity/limitation matrix.
- [ ] **Step 8:** Validate all JSON, YAML, plist (Python `plistlib`), and asset files, commit Task 1.

---

### Task 2: Models, PayloadValidator & EmojiCatalog + Unit Tests

**Files:**
- Create: `companion-ios-app/FriendGlobe/Models/UserProfile.swift`
- Create: `companion-ios-app/FriendGlobe/Models/PayloadValidator.swift`
- Create: `companion-ios-app/FriendGlobe/Models/EmojiCatalog.swift`
- Create: `companion-ios-app/FriendGlobeTests/PayloadValidatorTests.swift`
- Create: `companion-ios-app/FriendGlobeTests/EmojiCatalogTests.swift`

**Interfaces:**
- Produces:
  - `VehicleOption` enum (`auto`, `bike`, `scooter`, `car`, `cycle`; `rawValue`, `label`, `displayName`)
  - `UserProfile` struct (`Codable`, `Equatable`): `snapUserId`, `displayName`, `emoji`, `vehiclePref`, `writeToken`, `isSharingLocation`, `lat`, `lng`, `speedKmh`, `batteryPct`, `btConnected`, `btName`, `charging`, `wifiOn`, `cellOn`, `gpsOn`, `photoData`, `lastUpdated` (Int64 ms)
  - `PayloadValidator` enum:
    - `static func generateWriteToken() -> String` (36 lowercase hex)
    - `static func sanitizeKey(_ rawId: String) -> String`
    - `static func initials(_ name: String) -> String`
    - `static func hashDeviceId(_ rawId: String) -> String` (`SHA-256("friendglobe:" + trimmedLower)`, first 16 bytes = 32 hex; rejects empty & `"9774d56d682e549c"`)
    - `static func sanitizeDeviceId(_ rawId: String) -> String` (`[a-z0-9_-]`, lowercased, max 64)
    - `static func sanitizeEmoji(_ emoji: String) -> String` (keeps grapheme clusters up to `utf16.count <= 16`; fallback `"😎"`)
    - `static func buildRegistryDictionary(displayName: String, emoji: String, vehiclePref: String, writeToken: String, isSharingLocation: Bool, photoData: String = "", deviceId: String = "", updatedAt: Any = [".sv": "timestamp"]) -> [String: Any]`
    - `static func buildRegistryJSONData(...) throws -> Data`
    - `static func buildLocationPingDictionary(displayName: String, lat: Double, lng: Double, speedKmh: Double, bearingDeg: Double, accuracyM: Int, batteryPct: Int, btConnected: Bool? = nil, btName: String = "", charging: Bool? = nil, wifiConnected: Bool? = nil, cellConnected: Bool? = nil, gpsEnabled: Bool? = nil, timestampMs: Int64) -> [String: Any]`
    - `static func buildLocationPingJSONData(...) throws -> Data`
  - `EmojiEntry` struct (`Identifiable`, `Equatable`, `Hashable`: `id: String` unique per index/entry so duplicate `⚽` doesn't collide in `ForEach`/`LazyVGrid`, `glyph: String`, `name: String`, `category: String`)
  - `EmojiCatalog` enum (`categories`, `fallbackEntries`, `load(bundle: Bundle = .main) -> [EmojiEntry]`, `filter(_ entries: [EmojiEntry], category: String, query: String) -> [EmojiEntry]`)

- [ ] **Step 1:** Write `PayloadValidatorTests.swift` covering: key sanitization, initials (empty, 1 word, 2+ words), 36-char hex token generation & uniqueness, deviceId SHA-256 + emulator rejection + empty omission, **ZWJ emoji UTF-16 <= 16 cap**, registry dictionary exact keys (no extra keys, `updatedAt` server timestamp, `photoData` rejecting `https://` and `> 24_000`), location ping clamping (`lat`, `lon`, `vel` `0...250`, `cog` wrapped `0..<360`, `acc >= 0`, `batt` omitted outside `0...100`), **epoch-ms `tst >= 10_000_000_000`**, `btName` omitted when `bt` is nil or blank, `ringer` absent, and **JSON round-trip asserting `CFGetTypeID` confirms `bt`/`chg`/`wifi`/`cell`/`gps`/`isSharingLocation` are JSON booleans, NOT numbers**.
- [ ] **Step 2:** Write `EmojiCatalogTests.swift` covering: loading bundled `emojis.json` (`1006` entries), all 8 categories present in exact order, unique `id` values despite duplicate `⚽`, search by glyph & case-insensitive name, category filtering, fallback when file missing.
- [ ] **Step 3:** Implement `UserProfile.swift`, `PayloadValidator.swift` (using `CryptoKit.SHA256`, `SecRandomCopyBytes`, `JSONSerialization`, strict `NSNumber(value: bool)` / `CFBoolean`), and `EmojiCatalog.swift`.
- [ ] **Step 4:** Statically review imports, Swift 5.9 types, and run Python parity check verifying `emojis.json` counts + SHA-256 vector matches Android's `"friendglobe:..."` digest logic.
- [ ] **Step 5:** Commit Task 2.

---

### Task 3: Keychain, Session/PIN Storage, PIN Crypto, Lockout & Privacy Overlay + Unit Tests

**Files:**
- Create: `companion-ios-app/FriendGlobe/Storage/KeychainStore.swift`
- Create: `companion-ios-app/FriendGlobe/Storage/SessionStore.swift`
- Create: `companion-ios-app/FriendGlobe/Storage/PinStore.swift`
- Create: `companion-ios-app/FriendGlobe/Security/PinCrypto.swift`
- Create: `companion-ios-app/FriendGlobe/Security/PinLockManager.swift`
- Create: `companion-ios-app/FriendGlobe/Security/PrivacyOverlay.swift`
- Create: `companion-ios-app/FriendGlobeTests/PinCryptoAndLockTests.swift`

**Interfaces:**
- Produces:
  - `SecureStorage` protocol (`get(_ key: String) -> Data?`, `set(_ data: Data, for key: String) -> Bool`, `delete(_ key: String) -> Bool`)
  - `KeychainStore: SecureStorage` (uses `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`, service `"com.gathin.friendglobe"`)
  - `InMemorySecureStorage: SecureStorage` (Wait — put test helper inside `PinCryptoAndLockTests.swift` or small `#if DEBUG`? Better: inside test files so prod stays clean!)
  - `HashedSecret` struct (`Codable`, `Equatable`: `hashBase64`, `saltBase64`, `iterations`, `algorithm`)
  - `PinCrypto` enum (`algorithm = "PBKDF2WithHmacSHA256"`, `defaultIterations = 120_000`, `saltBytes = 16`, `keyLengthBits = 256`, `recoveryAlphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"`, `isValidPin(_ pin: String) -> Bool`, `hashSecret(_ secret: String, iterations: Int = defaultIterations) -> HashedSecret`, `verifySecret(_ secret: String, stored: HashedSecret) -> Bool`, `generateRecoveryCode() -> String`, `normalizeRecoveryCode(_ raw: String) -> String`, `hashRecoveryCode(_ code: String, iterations: Int = defaultIterations) -> HashedSecret`, `verifyRecoveryCode(_ rawCode: String, stored: HashedSecret) -> Bool`)
  - `LockoutState` struct (`Codable`, `Equatable`: `failedAttempts: Int`, `lockoutUntilWallMs: Int64`, `lockoutUntilMonotonicMs: Int64`, `lastMonotonicMs: Int64`, `bootTimeSec: Int64`)
  - `PinLockManager` enum (`freeAttemptsBeforeLockout = 4`, `maxLockoutMs = 1_800_000`, `lockoutDurationMs(forFailedAttempts:) -> Int64`, `recordFailure(_ state: LockoutState, nowWallMs: Int64, nowMonotonicMs: Int64, currentBootTimeSec: Int64) -> LockoutState`, `remainingLockoutMs(_ state: LockoutState, nowWallMs: Int64, nowMonotonicMs: Int64, currentBootTimeSec: Int64) -> Int64`, `remainingFreeAttempts(_ failedAttempts: Int) -> Int`, `formatCountdown(_ remainingMs: Int64) -> String`, `currentMonotonicMs() -> Int64`, `currentBootTimeSec() -> Int64`)
  - `PinStore` class (`loadPinHash()`, `loadRecoveryHash()`, `savePinAndRecovery(_:recovery:) -> Bool`, `updatePinAndRecoveryAfterReset(_:recovery:) -> Bool`, `loadLockoutState()`, `recordFailedAttempt() -> LockoutState`, `clearLockout()`, `remainingLockoutMs() -> Int64`) — injectable `SecureStorage` + clock closures; NOT cleared by `SessionStore.clear()`.
  - `SessionStore` class (`loadProfile()`, `saveProfile(_:)`, `updateTelemetry(...)`, `setSharingEnabled(_:)`, `getOrCreateWriteToken() -> String`, `getDeviceId() -> String`, `isDeviceIdSynced(_:) -> Bool`, `setDeviceIdSynced(_:)`, `loadAuthSession() -> StoredAuthSession?`, `saveAuthSession(_:)`, `clear()` — clears profile/sharing/setup flags ONLY, preserves `authSession`, `deviceId`, `writeToken`? Wait: check Android `SessionStore.clear()`! Android `SessionStore.clear()` clears `friend_globe_session`, which clears `write_token` and `fallback_device_id` while keeping `FirebaseAuth` UID and `PinStore`! On iOS, preserve `authSession` + `deviceId` in a separate Keychain namespace so TV deduplicates & `auth.uid` persists across Sign Out! Also track iOS setup checklist booleans `lowPowerAcknowledged` / `notificationsPrompted` if needed.)
  - `StoredAuthSession` struct (`Codable`, `Equatable`: `uid: String`, `idToken: String`, `refreshToken: String`, `expiresAtEpochSec: Int64`)
  - `PrivacyOverlay` SwiftUI `ViewModifier` (covers app with dark lock curtain when `scenePhase != .active`, plus blurred screen-capture banner when `UIScreen.isCaptured` changes via notification).

- [ ] **Step 1:** Write `PinCryptoAndLockTests.swift` covering ALL 10 Android test cases plus Keychain-backed `PinStore` + `SessionStore.clear()` preservation test (verifying `authSession`, `deviceId`, and `PinStore` survive `SessionStore.clear()`).
- [ ] **Step 2:** Implement `KeychainStore.swift`, `PinCrypto.swift` (using `CommonCrypto` `CCKeyDerivationPBKDF`, constant-time XOR comparison, zeroing secret byte buffers via `resetBytes`), `PinLockManager.swift` (using `mach_continuous_time()` scaled with `mach_timebase_info` and `sysctlbyname("kern.boottime", ...)`), `PinStore.swift`, `SessionStore.swift` (including preserving `bt`/`chg`/`wifi`/`cell`/`gps` across `saveProfile()` — fixing Android's quirk!), and `PrivacyOverlay.swift`.
- [ ] **Step 3:** Carefully verify `CommonCrypto` import, pointer lifetimes, `UnsafeMutableRawBufferPointer` safety, `sysctlbyname` struct handling, and `timebase_info` integer overflow safety (`UInt128`/double or safe scaling). Note: avoid `128-bit` Swift types unavailable in Swift 5.9 stdlib — use `mach_timebase_info` carefully (`ticks / denom * numer` split cleanly or `Double` / `UInt64` quotient+remainder helper!).
- [ ] **Step 4:** Commit Task 3.

---

### Task 4: Pure URLSession Firebase Auth, RTDB REST/SSE & AppUpdateChecker + Unit Tests

**Files:**
- Create: `companion-ios-app/FriendGlobe/Data/FirebaseAuthClient.swift`
- Create: `companion-ios-app/FriendGlobe/Data/FirebaseRTDBClient.swift`
- Create: `companion-ios-app/FriendGlobe/Data/AppUpdateChecker.swift`
- Create: `companion-ios-app/FriendGlobeTests/FirebaseClientTests.swift`
- Create: `companion-ios-app/FriendGlobeTests/AppUpdateCheckerTests.swift`

**Interfaces:**
- Consumes: `FirebaseConfig` (Task 1), `UserProfile`, `PayloadValidator` (Task 2), `SessionStore`, `StoredAuthSession` (Task 3).
- Produces:
  - `FirebaseError` enum (`notConfigured`, `invalidURL`, `httpError(statusCode: Int, body: String)`, `invalidResponse`, `missingToken`)
  - `FirebaseAuthClient` actor (init with `config: FirebaseConfig`, `sessionStore: SessionStore`, `session: URLSession = .shared`, `nowEpochSec: () -> Int64`):
    - `var isConfigured: Bool`
    - `func ensureSession() async throws -> StoredAuthSession` (returns cached if `expiresAtEpochSec - 60 > now`, else refreshes via `securetoken.googleapis.com`, else signs up anonymously via `identitytoolkit.googleapis.com`, persists in `SessionStore`)
    - `func ensureAuthUid() async throws -> String`
    - `func validIdToken(forceRefresh: Bool = false) async throws -> (uid: String, idToken: String)`
  - `FirebaseRTDBClient` actor (init with `config: FirebaseConfig`, `authClient: FirebaseAuthClient`, `session: URLSession = .shared`):
    - `func upsertRegistryProfile(_ profile: UserProfile, deviceId: String, writeToken: String) async throws -> String` (returns `uid`)
    - `func pushLocationPing(profile: UserProfile, writeToken: String, lat: Double, lng: Double, speedKmh: Double, bearingDeg: Double, accuracyM: Int, batteryPct: Int, btConnected: Bool?, btName: String, charging: Bool?, wifiConnected: Bool?, cellConnected: Bool?, gpsEnabled: Bool?, timestampMs: Int64) async throws`
    - `func setGhostMode(profile: UserProfile, deviceId: String, writeToken: String, isSharingLocation: Bool) async throws -> String`
    - `func startSyncRequestListener(onRequested: @escaping @Sendable () -> Void) async` (SSE stream on `/syncRequests/{uid}.json?auth={idToken}`, skips initial event, triggers only when numeric `ts > lastTs`, handles `event: put`/`patch`/`auth_revoked`/`cancel`, reconnects with capped exponential backoff 2s..60s)
    - `func stopSyncRequestListener() async`
    - `static func parseSyncRequestEvent(eventName: String, dataLine: String) -> Int64?` (pure helper for unit tests!)
  - `UpdateInfo` struct (`Equatable`, `Codable`: `versionCode: Int`, `versionName: String`, `apkUrl: String`, `sha256: String`, `notes: String`)
  - `AppUpdateChecker` enum:
    - `static let versionURL = "https://saud-friend-globe-888.web.app/app/version.json"`
    - `static func parseVersionJSON(_ data: Data) -> UpdateInfo?` (uses `JSONSerialization` — cleaner & safer than Android's regex!; rejects `versionCode <= 0`, blank `versionName`, non-`https://` URL)
    - `static func isUpdateAvailable(remote: UpdateInfo, localBuildNumber: Int) -> Bool`
    - `static func localVersionName(bundle: Bundle = .main) -> String`
    - `static func localBuildNumber(bundle: Bundle = .main) -> Int`
    - `static func fetchLatest(session: URLSession = .shared, bundle: Bundle = .main, nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) async throws -> UpdateInfo?` (read-only! NEVER downloads or installs binaries)

- [ ] **Step 1:** Write `FirebaseClientTests.swift` using custom `URLProtocol` stubbing:
  - Anonymous signUp persists `uid`, `idToken`, `refreshToken`, `expiresAtEpochSec`.
  - Reuse cached token when valid; refresh token when within 60s of expiry; retry once on `401` with `forceRefresh: true`.
  - `upsertRegistryProfile` sends `PUT /friendRegistry/{uid}.json?auth=...` with exact allowed keys (`$other: false`) and `{".sv":"timestamp"}`.
  - `pushLocationPing` sends `PUT /owntracks/{uid}/{writeToken}.json` with `_type: "location"`, epoch-ms `tst`, strict JSON booleans.
  - `parseSyncRequestEvent` handles `put` with number, `null`, non-numeric, `keep-alive`, `patch`; initial-skip state tracking fires only on subsequent `ts > lastTs`.
- [ ] **Step 2:** Write `AppUpdateCheckerTests.swift` covering valid JSON (lowercasing `sha256`), `isUpdateAvailable` comparison, rejecting `http://`, rejecting `versionCode <= 0`, rejecting malformed JSON.
- [ ] **Step 3:** Implement `FirebaseAuthClient.swift`, `FirebaseRTDBClient.swift` (using `URLSession.bytes(for:)` on iOS 16+ for native async SSE line streaming + clean task cancellation + `401` token refresh retry), and `AppUpdateChecker.swift`.
- [ ] **Step 4:** Verify actor isolation, `Sendable` conformance, zero data races, exact REST endpoints, and SSE edge cases (`\r\n` vs `\n` lines, `data: ` prefix, `{"path":"/","data":123456}`).
- [ ] **Step 5:** Commit Task 4.

---

### Task 5: Avatar Photo Encoder & Circular Crop Sheet + Unit Tests

**Files:**
- Create: `companion-ios-app/FriendGlobe/Util/AvatarPhotoEncoder.swift`
- Create: `companion-ios-app/FriendGlobe/Views/AvatarCropSheet.swift`
- Create: `companion-ios-app/FriendGlobeTests/AvatarPhotoEncoderTests.swift`

**Interfaces:**
- Produces:
  - `AvatarPhotoEncoder` enum:
    - `static let dataURLPrefix = "data:image/jpeg;base64,"`
    - `static let previewMaxPx: CGFloat = 768`
    - `static let maxRawBytes = 16_500`
    - `static let maxDataURLLength = 24_000`
    - `static let targetSizes = [128, 112, 96, 80]`
    - `static let jpegQualities: [CGFloat] = [0.78, 0.66, 0.54, 0.42, 0.32]`
    - `static func loadNormalizedImage(from data: Data) -> UIImage?` (EXIF orientation baked into upright `CGImage`, downscaled to max `768px`)
    - `static func maxOffsetNorm(imageSize: CGSize, rotationDeg: CGFloat, zoom: CGFloat) -> CGSize` (shared pan-clamp math used by BOTH `AvatarCropSheet` and `cropAndEncode`!)
    - `static func clampOffset(offset: CGSize, imageSize: CGSize, rotationDeg: CGFloat, zoom: CGFloat) -> CGSize`
    - `static func cropAndEncode(image: UIImage, rotationDeg: CGFloat, zoom: CGFloat, offsetXNorm: CGFloat, offsetYNorm: CGFloat) -> String?` (bg `#142240`, tries sizes × qualities until `1...16_500` raw bytes & `<= 24_000` chars)
    - `static func decodeDataURL(_ dataURL: String) -> UIImage?`
  - `AvatarCropSheet` SwiftUI `View` (`source: UIImage`, `onCancel: () -> Void`, `onConfirm: (_ rotationDeg: CGFloat, _ zoom: CGFloat, _ offsetXNorm: CGFloat, _ offsetYNorm: CGFloat) -> Void`)

- [ ] **Step 1:** Write `AvatarPhotoEncoderTests.swift` covering: load & downscale oversized image to `<= 768px`, `maxOffsetNorm` & `clampOffset` math (square, wide, tall, rotated 90°), `cropAndEncode` produces valid `data:image/jpeg;base64,...` within `<= 24_000` chars & raw bytes `<= 16_500`, `decodeDataURL` round-trips encoded image and rejects invalid prefixes/corrupt base64.
- [ ] **Step 2:** Implement `AvatarPhotoEncoder.swift` using `ImageIO`/`UIKit`/`CoreGraphics` (handles HEIC/WebP/PNG/JPEG, upright normalization via `UIGraphicsImageRendererFormat` scale `1.0`, exact `#142240` fill, rotation about center, scale `max(1/w, 1/h) * zoom`, clamped normalized offsets).
- [ ] **Step 3:** Implement `AvatarCropSheet.swift` matching Android `AvatarCropDialog`: dark `#0C162B` card (`24pt` corner, `#233252` stroke), `248pt` square viewport (`#050A14`), even-odd circular dim cutout (`#A6030712`), `#FFFC00` `3px` stroke ring, simultaneous `MagnificationGesture` + `DragGesture` (properly handling incremental vs cumulative state!), zoom readout `"Zoom %.1f×"`, slider `1...4`, Rotate (`+90°` mod 360, resets pan, keeps zoom), Reset, Cancel / Use Photo.
- [ ] **Step 4:** Double-check SwiftUI gesture state delta handling (`@State` anchor vs live gesture value) and aspect ratio math so visual crop matches encoded JPEG 1:1.
- [ ] **Step 5:** Commit Task 5.

---

### Task 6: Adaptive Location Policy, Telemetry Reader & Background Tracking Manager + Unit Tests

**Files:**
- Create: `companion-ios-app/FriendGlobe/Location/LocationTrackingPolicy.swift`
- Create: `companion-ios-app/FriendGlobe/Location/DeviceTelemetryReader.swift`
- Create: `companion-ios-app/FriendGlobe/Location/LocationTrackingManager.swift`
- Create: `companion-ios-app/FriendGlobeTests/LocationTrackingPolicyTests.swift`

**Interfaces:**
- Consumes: `UserProfile` (Task 2), `SessionStore` (Task 3), `FirebaseRTDBClient` (Task 4).
- Produces:
  - `LocationSample` struct (`Equatable`: `lat: Double`, `lng: Double`, `speedMps: Double`, `bearingDeg: Double`, `accuracyM: Double`, `timestampMs: Int64`)
  - `LocationDecision` struct (`Equatable`: `shouldPush: Bool`, `movingMode: Bool`, `reportedSpeedKmh: Double`, `nextLastMoveMs: Int64`)
  - `LocationTrackingPolicy` enum (pure Swift, zero CoreLocation dependency for testability!):
    - Exact constants: `movingIntervalMs = 1_000`, `idleIntervalMs = 30_000`, `idleHeartbeatMs = 30_000`, `movingSpeedKmh = 3.0`, `fastSpeedKmh = 12.0`, `movingCooldownMs = 90_000`, `minDistanceMeters = 2.5`, `reliableAccuracyMeters = 35.0`, `driftFactor = 0.85`, `driftMinMeters = 14.0`, `driftMaxMeters = 40.0`
    - `static func distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double) -> Double` (Haversine)
    - `static func hasCachedCoordinates(lat: Double, lng: Double) -> Bool`
    - `static func nextHeartbeatDelayMs(lastPushMs: Int64, nowMs: Int64, intervalMs: Int64) -> Int64`
    - `static func evaluate(sample: LocationSample, previousPushed: LocationSample?, lastPushMs: Int64, lastMoveMs: Int64, force: Bool) -> LocationDecision`
  - `DeviceTelemetry` struct (`Equatable`: `batteryPct: Int`, `charging: Bool?`, `wifiConnected: Bool?`, `cellConnected: Bool?`, `gpsEnabled: Bool`, `btConnected: Bool?`, `btName: String`)
  - `DeviceTelemetryReader` class (monitors `UIDevice` battery/charging notifications, `NWPathMonitor` for Wi-Fi/cellular, `AVAudioSession` route changes for active BT/CarPlay outputs — omits `bt` when none connected, `CLLocationManager.locationServicesEnabled()` + authorization check; exposes `onStatusChanged: (() -> Void)?`, `read() -> DeviceTelemetry`, `start()`, `stop()`)
  - `LocationTrackingManager` class (`NSObject`, `ObservableObject`, `CLLocationManagerDelegate`):
    - Published diagnostic flags for UI: `authorizationStatus`, `accuracyAuthorization`, `isLowPowerMode`, `notificationsAuthorized`, `lastStatusMessage`
    - `static let bgRefreshIdentifier = "com.gathin.friendglobe.refresh"`
    - `configure(sessionStore: SessionStore, rtdbClient: FirebaseRTDBClient)`
    - `requestForegroundLocation()`, `requestAlwaysLocation()`, `requestNotificationPermission()`
    - `startTracking()`, `stopTracking()`, `syncNow() async`, `handleAppLaunchFromLocation()`, `registerBackgroundTask()`, `scheduleBackgroundRefresh()`
    - Uses `allowsBackgroundLocationUpdates = true` (ONLY set after checking `UIBackgroundModes` contains `location` so Simulator/misconfigured builds never crash!), `pausesLocationUpdatesAutomatically = false`, switches `desiredAccuracy` (`kCLLocationAccuracyBest` vs `kCLLocationAccuracyHundredMeters`) and `distanceFilter` (`kCLDistanceFilterNone` vs `10`), `startMonitoringSignificantLocationChanges()`, `beginBackgroundTask(withName:expirationHandler:)` around Firebase pushes, 800ms debounced status pushes, 30s idle heartbeat timer, `/syncRequests` SSE hook with local notifications (`friendglobe_gps_off` opening Settings URL, `friendglobe_tv_ping`).

- [ ] **Step 1:** Write `LocationTrackingPolicyTests.swift` covering: `hasCachedCoordinates` (0,0 / out-of-range / NaN / inf / valid), `nextHeartbeatDelayMs` (never pushed, partial remaining, overdue, negative clock delta, floor 1000ms), `evaluate` (first fix pushes immediately, indoor jitter suppressed to 0 km/h, `>= 3.0` + reliable + real displacement enters moving, `>= 12.0` enters moving immediately, 90s cooldown keeps moving mode, 1s/2.5m gating while moving, 30s gating while idle, `force = true` bypasses gate).
- [ ] **Step 2:** Implement `LocationTrackingPolicy.swift`, `DeviceTelemetryReader.swift`, and `LocationTrackingManager.swift`.
- [ ] **Step 3:** Audit CoreLocation background crash pitfalls (`allowsBackgroundLocationUpdates` guard, `locationServicesEnabled()` called off-main-thread? Note Apple warns `CLLocationManager.locationServicesEnabled()` can block main thread — call on background queue or cache safely in `DeviceTelemetryReader`!). Also verify `UNUserNotificationCenter` notification identifiers and `BGTaskScheduler` registration timing.
- [ ] **Step 4:** Commit Task 6.

---

### Task 7: AppViewModel, SwiftUI Screens & App Entry Point Wiring

**Files:**
- Create: `companion-ios-app/FriendGlobe/App/AppViewModel.swift`
- Create: `companion-ios-app/FriendGlobe/App/FriendGlobeApp.swift`
- Create: `companion-ios-app/FriendGlobe/Views/RootView.swift`
- Create: `companion-ios-app/FriendGlobe/Views/PinLockView.swift`
- Create: `companion-ios-app/FriendGlobe/Views/OnboardingView.swift`
- Create: `companion-ios-app/FriendGlobe/Views/DashboardView.swift`

**Interfaces:**
- Consumes: All modules from Tasks 1–6.
- Produces: Complete runnable SwiftUI application matching Android Friend Globe v1.5.3 screens, dark palette, flows, and state machine.

- [ ] **Step 1:** Implement `AppViewModel.swift` (`@MainActor ObservableObject`):
  - Exact `PinGateMode` state machine (`setupCreate`, `setupConfirm`, `showRecoveryCode`, `locked`, `recoveryEnterCode`, `recoveryNewPin`, `recoveryConfirmPin`, `unlocked` — no `confirmUninstall` since iOS forbids blocking uninstall).
  - `pinSessionEpoch` incrementing on `lockApp()` to discard stale background PBKDF2 results (still recording failed attempt if wrong and not unlocked).
  - Profile create/edit/save (syncing `/friendRegistry/{uid}`, starting location tracking if `isSharingLocation` & authorized, preserving existing telemetry!).
  - `enableLocationSharing()`, `disableGhostModeImmediately()`, `syncNow()`, `refreshFromForeground()` (re-syncs `deviceId` if unsynced, restarts tracking if live, refreshes permission/low-power flags, auto-checks updates with 6h cooldown unless `availableUpdate != nil`).
  - `checkForUpdate(manual:)` (read-only informational banner).
  - `signOut()` (sends Ghost Mode `false` best-effort, stops tracking, clears `SessionStore` profile while preserving `authSession`, `deviceId`, and `PinStore`).
- [ ] **Step 2:** Implement `PinLockView.swift` (all modes, `64pt` circular keys, `UIImpactFeedbackGenerator` haptics, 6 dot slots, 4–6 digit rule, backspace + check button, recovery code display with required checkbox `"I have saved my recovery code"`, recovery code entry with uppercase ASCII & max 20 chars & no autocorrect, 1s lockout countdown ticker, `ScrollView` fallback for small screens / Dynamic Type).
- [ ] **Step 3:** Implement `OnboardingView.swift` (`PhotosPicker` image loading on background task → `AvatarCropSheet`, `"Add Face Photo"` / `"Change Photo"` / `"Use Emoji"`, Name field max 64, horizontal vehicle chips, search input `"Search \(allEmojis.count) emoji faces…"`, horizontal 8 category chips, 7-column `LazyVGrid`, error hints, `"Save & Start Sharing"` / `"Save Changes"` 54pt pill button, Cancel when editing).
- [ ] **Step 4:** Implement `DashboardView.swift`:
  - Header: `66pt` circular avatar (`OrbitBlue` border when live else `CardStroke`), name, `"Live on TV Map"` / `"Ghost Mode Active"`, edit button.
  - Conditional read-only update banner (`availableUpdate != nil`).
  - `"24×7 Live Location (Screen Off)"` toggle switch.
  - Conditional **iOS 24×7 Setup Guide** (expandable; shows live status for Location `Always`, Precise Location ON, Background App Refresh ON, Notifications ON, Low Power Mode warning, plus `"Open iOS Settings"` button).
  - Live Telemetry card (auto-ticks relative timestamp every 5s: `<10s` `"Just now"`, `<60s` `"Xs ago"`, `<60m` `"Xm ago"`, `<24h` `"Xh ago"`, else `"Xd ago"`; Speed, Vehicle, Battery % + ⚡, Charging/On Battery, Wi-Fi/Data/GPS dot chips, Bluetooth status/name when available, note that iOS cannot read hardware ringer switch, GPS coords `%.5f, %.5f` when live & non-zero, `statusMessage`).
  - Conditional `"Sync Location Now"` button.
  - **iOS Privacy & Controls card** (concise honest guidance: iOS Screen Time `"Deleting Apps → Don't Allow"` for uninstall protection, iOS 18 Face ID Lock/Hide app control, App Switcher curtain active).
  - Footer: `"v1.5.3 (16)"`, `"Setup Guide"`, `"Check for Update"`, `"Reset / Sign Out"` outlined button with confirmation dialog.
- [ ] **Step 5:** Implement `RootView.swift` (routes `PinLockView` / `OnboardingView` / `DashboardView`, attaches `PrivacyOverlay`, handles `scenePhase` lock on `.background` & refresh on `.active`, triggers location/notification permission flow after onboarding).
- [ ] **Step 6:** Implement `FriendGlobeApp.swift` (`@main`, `UIApplicationDelegateAdaptor` handling `UIApplication.LaunchOptionsKey.location` relaunches + `BGTaskScheduler` registration).
- [ ] **Step 7:** Full cross-file static consistency check across ALL Swift files in `companion-ios-app/` (Python script verifying: zero unresolved local types, matching method signatures between ViewModel/Views/Managers/Clients, matching `project.yml` & `Info.plist` keys, zero accidental committed secrets, all imports valid on iOS 16+, balanced braces/parens).
- [ ] **Step 8:** Commit Task 7.

---

### Post-Tasks Final Review
After Task 7 completes, run whole-branch review (per SDD `references/final-review.md`) on `ec272479..HEAD` to catch any subtle Swift compiler errors, iOS runtime bugs, schema mismatches, or security gaps before handing back to the user (and asking before pushing to `islamic` to trigger `macos-latest` CI build & unsigned `.ipa`!).
