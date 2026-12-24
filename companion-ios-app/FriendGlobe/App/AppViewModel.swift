import Combine
import CoreLocation
import Foundation
import SwiftUI
import UIKit

/// Shared dependency container initialized early in `AppDelegate` so headless background
/// `.location` relaunches configure tracking and BGTask registration before launch finishes.
final class AppDependencies {
    static let shared = AppDependencies()

    let sessionStore: SessionStore
    let pinStore: PinStore
    let firebaseConfig: FirebaseConfig
    let authClient: FirebaseAuthClient
    let rtdbClient: FirebaseRTDBClient
    let locationManager: LocationTrackingManager

    init(
        sessionStore: SessionStore = SessionStore(),
        pinStore: PinStore = PinStore(),
        firebaseConfig: FirebaseConfig = FirebaseConfig.load(),
        locationManager: LocationTrackingManager = LocationTrackingManager()
    ) {
        self.sessionStore = sessionStore
        self.pinStore = pinStore
        self.firebaseConfig = firebaseConfig
        let auth = FirebaseAuthClient(config: firebaseConfig, sessionStore: sessionStore)
        let rtdb = FirebaseRTDBClient(config: firebaseConfig, authClient: auth)
        self.authClient = auth
        self.rtdbClient = rtdb
        self.locationManager = locationManager
        self.locationManager.configure(sessionStore: sessionStore, rtdbClient: rtdb)
    }
}

enum PinGateMode: Equatable {
    case setupCreate
    case setupConfirm
    case showRecoveryCode
    case locked
    case recoveryEnterCode
    case recoveryNewPin
    case recoveryConfirmPin
    case unlocked
}

struct PinUIState: Equatable {
    var mode: PinGateMode
    var isBusy: Bool = false
    var errorMessage: String? = nil
    var failedAttempts: Int = 0
    var remainingFreeAttempts: Int = PinLockManager.remainingFreeAttempts(0)
    var lockoutRemainingMs: Int64 = 0
    var pendingRecoveryCode: String? = nil
    var hasRecoveryCode: Bool = false
}

@MainActor
final class AppViewModel: ObservableObject {
    private static let updateCheckCooldownMs: Int64 = 6 * 60 * 60 * 1_000
    private static let lastUpdateCheckKey = "friend_globe.last_update_check_ms"
    private static let posixLocale = Locale(identifier: "en_US_POSIX")

    let sessionStore: SessionStore
    let pinStore: PinStore
    let firebaseConfig: FirebaseConfig
    let authClient: FirebaseAuthClient
    let rtdbClient: FirebaseRTDBClient
    let locationManager: LocationTrackingManager

    @Published private(set) var pinState: PinUIState
    @Published private(set) var profile: UserProfile?
    @Published var editingProfile: Bool = false
    @Published private(set) var isSavingProfile: Bool = false
    @Published private(set) var isTogglingSharing: Bool = false
    @Published private(set) var isSyncingNow: Bool = false
    @Published private(set) var isCheckingUpdate: Bool = false
    @Published var errorMessage: String? = nil
    @Published var statusMessage: String? = nil
    @Published private(set) var availableUpdate: UpdateInfo? = nil
    @Published private(set) var updateCheckMessage: String? = nil
    @Published var pendingLocationPermissionPrompt: Bool = false
    @Published var showSetupGuide: Bool = false

    // Mirrored live system/location flags from LocationTrackingManager
    @Published private(set) var authorizationStatus: CLAuthorizationStatus
    @Published private(set) var accuracyAuthorization: CLAccuracyAuthorization
    @Published private(set) var isLowPowerMode: Bool
    @Published private(set) var notificationsAuthorized: Bool
    @Published private(set) var backgroundRefreshAvailable: Bool
    @Published private(set) var lastTrackingStatus: String?
    @Published private(set) var isTracking: Bool

    private var pinSessionEpoch: Int = 0
    private var sharingToggleEpoch: Int = 0
    private var registryWriteChain: Task<Void, Never>?
    private var registryWriteEpoch: Int = 0
    private var saveProfileEpoch: Int = 0
    private var pendingSetupPin: String? = nil
    private var pendingRecoveryNewPin: String? = nil
    private var pendingNotificationPromptAfterLocation: Bool = false
    private var isSyncingDeviceId: Bool = false
    private var cancellables = Set<AnyCancellable>()

    init(dependencies: AppDependencies = .shared) {
        self.sessionStore = dependencies.sessionStore
        self.pinStore = dependencies.pinStore
        self.firebaseConfig = dependencies.firebaseConfig
        self.authClient = dependencies.authClient
        self.rtdbClient = dependencies.rtdbClient
        self.locationManager = dependencies.locationManager

        self.authorizationStatus = dependencies.locationManager.authorizationStatus
        self.accuracyAuthorization = dependencies.locationManager.accuracyAuthorization
        self.isLowPowerMode = dependencies.locationManager.isLowPowerMode
        self.notificationsAuthorized = dependencies.locationManager.notificationsAuthorized
        self.backgroundRefreshAvailable = dependencies.locationManager.backgroundRefreshAvailable
        self.lastTrackingStatus = dependencies.locationManager.lastStatusMessage
        self.isTracking = dependencies.locationManager.isTracking

        self.profile = dependencies.sessionStore.loadProfile()

        if !dependencies.pinStore.hasPin {
            self.pinState = PinUIState(
                mode: .setupCreate,
                hasRecoveryCode: false
            )
        } else {
            let lockout = dependencies.pinStore.loadLockoutState()
            let remainingMs = dependencies.pinStore.remainingLockoutMs()
            self.pinState = PinUIState(
                mode: .locked,
                failedAttempts: lockout.failedAttempts,
                remainingFreeAttempts: PinLockManager.remainingFreeAttempts(lockout.failedAttempts),
                lockoutRemainingMs: remainingMs,
                hasRecoveryCode: dependencies.pinStore.hasRecoveryCode
            )
        }

        bindLocationManager()
    }

    var isFirebaseConfigured: Bool {
        firebaseConfig.isConfigured
    }

    var versionName: String {
        AppUpdateChecker.localVersionName()
    }

    var buildNumber: Int {
        AppUpdateChecker.localBuildNumber()
    }

    var isLocationAuthorized: Bool {
        authorizationStatus == .authorizedAlways || authorizationStatus == .authorizedWhenInUse
    }

    var isAlwaysLocationAuthorized: Bool {
        authorizationStatus == .authorizedAlways
    }

    var isPreciseLocationEnabled: Bool {
        isLocationAuthorized && accuracyAuthorization == .fullAccuracy
    }

    var isSetupGuideIncomplete: Bool {
        !isAlwaysLocationAuthorized
            || !isPreciseLocationEnabled
            || !backgroundRefreshAvailable
            || !notificationsAuthorized
            || isLowPowerMode
    }

    // MARK: - PIN Lock & Recovery State Machine

    func lockApp() {
        pinSessionEpoch &+= 1
        pendingSetupPin = nil
        pendingRecoveryNewPin = nil
        pinState.isBusy = false
        pinState.errorMessage = nil

        if !pinStore.hasPin {
            pinState.mode = .setupCreate
            pinState.hasRecoveryCode = false
            return
        }

        // Preserve recovery code display while the user switches briefly to save it.
        if pinState.mode == .showRecoveryCode {
            return
        }

        pinState.mode = .locked
        pinState.hasRecoveryCode = pinStore.hasRecoveryCode
        refreshLockout()
    }

    func refreshLockout() {
        let lockout = pinStore.loadLockoutState()
        let remainingMs = pinStore.remainingLockoutMs()
        applyLockout(state: lockout, remainingMs: remainingMs)
        if remainingMs == 0,
           let currentError = pinState.errorMessage,
           currentError.hasPrefix("Too many attempts") {
            pinState.errorMessage = nil
        }
    }

    func submitSetupPin(_ pin: String) {
        guard !pinState.isBusy, pinState.mode == .setupCreate else { return }
        guard PinCrypto.isValidPin(pin) else {
            pinState.errorMessage = "Enter a 4 to 6 digit PIN."
            return
        }
        pendingSetupPin = pin
        pinState.errorMessage = nil
        pinState.mode = .setupConfirm
    }

    func cancelSetupConfirm() {
        guard !pinState.isBusy, pinState.mode == .setupConfirm else { return }
        pendingSetupPin = nil
        pinState.errorMessage = nil
        pinState.mode = .setupCreate
    }

    func submitSetupConfirm(_ confirmPin: String) {
        guard !pinState.isBusy, pinState.mode == .setupConfirm else { return }
        guard let firstPin = pendingSetupPin else {
            pinState.mode = .setupCreate
            return
        }
        guard confirmPin == firstPin else {
            pinState.errorMessage = "PINs do not match. Try again."
            return
        }

        let epoch = pinSessionEpoch
        pinState.isBusy = true
        pinState.errorMessage = nil

        Task {
            let generated = await Task.detached(priority: .userInitiated) { () -> (HashedSecret, HashedSecret, String) in
                let pinHash = PinCrypto.hashSecret(firstPin)
                let code = PinCrypto.generateRecoveryCode()
                let codeHash = PinCrypto.hashRecoveryCode(code)
                return (pinHash, codeHash, code)
            }.value

            guard epoch == pinSessionEpoch, pinState.mode == .setupConfirm else { return }

            guard pinStore.savePinAndRecovery(generated.0, recovery: generated.1) else {
                pinState.isBusy = false
                pinState.errorMessage = "Could not save PIN securely. Please try again."
                return
            }

            pendingSetupPin = nil
            applyLockout(state: PinLockManager.reset(), remainingMs: 0)
            pinState.isBusy = false
            pinState.errorMessage = nil
            pinState.hasRecoveryCode = true
            pinState.pendingRecoveryCode = generated.2
            pinState.mode = .showRecoveryCode
        }
    }

    func acknowledgeRecoveryCode() {
        guard pinState.mode == .showRecoveryCode else { return }
        pinState.pendingRecoveryCode = nil
        pinState.errorMessage = nil
        pinState.mode = .unlocked
        refreshFromForeground()
    }

    func submitUnlockPin(_ pin: String) {
        guard !pinState.isBusy, pinState.mode == .locked else { return }
        refreshLockout()
        guard pinState.lockoutRemainingMs == 0 else { return }
        guard PinCrypto.isValidPin(pin) else {
            pinState.errorMessage = "Enter a 4 to 6 digit PIN."
            return
        }
        guard let storedPinHash = pinStore.loadPinHash() else {
            pinState.mode = .setupCreate
            return
        }

        let epoch = pinSessionEpoch
        pinState.isBusy = true
        pinState.errorMessage = nil

        Task {
            let isMatch = await Task.detached(priority: .userInitiated) {
                PinCrypto.verifySecret(pin, stored: storedPinHash)
            }.value

            if !isMatch {
                if pinState.mode != .unlocked {
                    let updated = pinStore.recordFailedAttempt()
                    let remainingMs = pinStore.remainingLockoutMs()
                    applyLockout(state: updated, remainingMs: remainingMs)
                    if epoch == pinSessionEpoch {
                        pinState.isBusy = false
                        pinState.errorMessage = failureMessage(for: updated, remainingMs: remainingMs, prefix: "Incorrect PIN.")
                    }
                }
                return
            }

            guard epoch == pinSessionEpoch, pinState.mode == .locked else { return }

            pinStore.clearLockout()
            applyLockout(state: PinLockManager.reset(), remainingMs: 0)
            pinState.isBusy = false
            pinState.errorMessage = nil
            pinState.mode = .unlocked
            refreshFromForeground()
        }
    }

    func openRecoveryFlow() {
        guard !pinState.isBusy, pinState.mode == .locked else { return }
        guard pinStore.hasRecoveryCode else {
            pinState.errorMessage = "No recovery code is stored on this device."
            return
        }
        refreshLockout()
        guard pinState.lockoutRemainingMs == 0 else { return }
        pinState.errorMessage = nil
        pinState.mode = .recoveryEnterCode
    }

    func cancelRecoveryToLocked() {
        guard !pinState.isBusy else { return }
        switch pinState.mode {
        case .recoveryEnterCode, .recoveryNewPin, .recoveryConfirmPin:
            pendingRecoveryNewPin = nil
            pinState.errorMessage = nil
            pinState.mode = .locked
            refreshLockout()
        default:
            break
        }
    }

    func submitRecoveryCode(_ rawCode: String) {
        guard !pinState.isBusy, pinState.mode == .recoveryEnterCode else { return }
        refreshLockout()
        guard pinState.lockoutRemainingMs == 0 else { return }

        let normalized = PinCrypto.normalizeRecoveryCode(rawCode)
        guard !normalized.isEmpty else {
            pinState.errorMessage = "Enter your recovery code."
            return
        }
        guard normalized.count == PinCrypto.recoveryCodeLength else {
            pinState.errorMessage = "Enter the 12-character recovery code."
            return
        }
        guard let storedRecoveryHash = pinStore.loadRecoveryHash() else {
            pinState.errorMessage = "No recovery code is stored on this device."
            return
        }

        let epoch = pinSessionEpoch
        pinState.isBusy = true
        pinState.errorMessage = nil

        Task {
            let isMatch = await Task.detached(priority: .userInitiated) {
                PinCrypto.verifyRecoveryCode(rawCode, stored: storedRecoveryHash)
            }.value

            if !isMatch {
                if pinState.mode != .unlocked {
                    let updated = pinStore.recordFailedAttempt()
                    let remainingMs = pinStore.remainingLockoutMs()
                    applyLockout(state: updated, remainingMs: remainingMs)
                    if epoch == pinSessionEpoch {
                        pinState.isBusy = false
                        pinState.errorMessage = failureMessage(
                            for: updated,
                            remainingMs: remainingMs,
                            prefix: "Invalid recovery code."
                        )
                    }
                }
                return
            }

            guard epoch == pinSessionEpoch, pinState.mode == .recoveryEnterCode else { return }

            pendingRecoveryNewPin = nil
            pinState.isBusy = false
            pinState.errorMessage = nil
            pinState.mode = .recoveryNewPin
        }
    }

    func submitRecoveryNewPin(_ pin: String) {
        guard !pinState.isBusy, pinState.mode == .recoveryNewPin else { return }
        guard PinCrypto.isValidPin(pin) else {
            pinState.errorMessage = "Enter a 4 to 6 digit PIN."
            return
        }
        pendingRecoveryNewPin = pin
        pinState.errorMessage = nil
        pinState.mode = .recoveryConfirmPin
    }

    func cancelRecoveryConfirmToNewPin() {
        guard !pinState.isBusy, pinState.mode == .recoveryConfirmPin else { return }
        pendingRecoveryNewPin = nil
        pinState.errorMessage = nil
        pinState.mode = .recoveryNewPin
    }

    func submitRecoveryConfirmPin(_ confirmPin: String) {
        guard !pinState.isBusy, pinState.mode == .recoveryConfirmPin else { return }
        guard let firstPin = pendingRecoveryNewPin else {
            pinState.mode = .recoveryNewPin
            return
        }
        guard confirmPin == firstPin else {
            pinState.errorMessage = "PINs do not match. Try again."
            return
        }

        let epoch = pinSessionEpoch
        pinState.isBusy = true
        pinState.errorMessage = nil

        Task {
            let generated = await Task.detached(priority: .userInitiated) { () -> (HashedSecret, HashedSecret, String) in
                let pinHash = PinCrypto.hashSecret(firstPin)
                let code = PinCrypto.generateRecoveryCode()
                let codeHash = PinCrypto.hashRecoveryCode(code)
                return (pinHash, codeHash, code)
            }.value

            guard epoch == pinSessionEpoch, pinState.mode == .recoveryConfirmPin else { return }

            guard pinStore.updatePinAndRecoveryAfterReset(generated.0, recovery: generated.1) else {
                pinState.isBusy = false
                pinState.errorMessage = "Could not update PIN securely. Please try again."
                return
            }

            pendingRecoveryNewPin = nil
            applyLockout(state: PinLockManager.reset(), remainingMs: 0)
            pinState.isBusy = false
            pinState.errorMessage = nil
            pinState.hasRecoveryCode = true
            pinState.pendingRecoveryCode = generated.2
            pinState.mode = .showRecoveryCode
        }
    }

    // MARK: - Profile & Location Controls

    func saveProfile(
        displayName: String,
        emoji: String,
        vehiclePref: String,
        photoData: String,
        autoStartSharing: Bool = true
    ) {
        guard !isSavingProfile else { return }

        let trimmedName = displayName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmedName.isEmpty else {
            errorMessage = "Please enter your name"
            return
        }

        isSavingProfile = true
        errorMessage = nil
        statusMessage = nil

        let truncatedName = PayloadValidator.truncateUTF16(trimmedName, maxUTF16Length: PayloadValidator.maxDisplayNameLength)
        let safeName = truncatedName.isEmpty ? PayloadValidator.defaultDisplayName : truncatedName
        let safeEmoji = PayloadValidator.sanitizeEmoji(emoji)
        let rawVehicle = vehiclePref
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased(with: Self.posixLocale)
        let safeVehicle = rawVehicle.isEmpty ? PayloadValidator.defaultVehiclePref : rawVehicle
        let safePhoto = photoData.trimmingCharacters(in: .whitespacesAndNewlines)

        let existing = sessionStore.loadProfile()
        let writeToken: String
        if let existing, existing.writeToken.count >= 24 {
            writeToken = existing.writeToken
        } else {
            writeToken = sessionStore.getOrCreateWriteToken()
        }

        let initialUid: String
        if let existing {
            initialUid = existing.snapUserId
        } else if let cachedAuth = sessionStore.loadAuthSession(), !cachedAuth.uid.isEmpty {
            initialUid = PayloadValidator.sanitizeKey(cachedAuth.uid)
        } else {
            initialUid = PayloadValidator.sanitizeKey(sessionStore.getDeviceId())
        }

        let nextProfile = UserProfile(
            snapUserId: initialUid,
            displayName: safeName,
            emoji: safeEmoji,
            vehiclePref: safeVehicle,
            writeToken: writeToken,
            isSharingLocation: existing?.isSharingLocation ?? autoStartSharing,
            lat: existing?.lat ?? 0,
            lng: existing?.lng ?? 0,
            speedKmh: existing?.speedKmh ?? 0,
            batteryPct: existing?.batteryPct ?? -1,
            btConnected: existing?.btConnected ?? -1,
            btName: existing?.btName ?? "",
            charging: existing?.charging ?? -1,
            wifiOn: existing?.wifiOn ?? -1,
            cellOn: existing?.cellOn ?? -1,
            gpsOn: existing?.gpsOn ?? -1,
            photoData: safePhoto,
            lastUpdated: existing?.lastUpdated ?? 0
        )

        sessionStore.saveProfile(nextProfile)
        profile = sessionStore.loadProfile() ?? nextProfile
        editingProfile = false

        if nextProfile.isSharingLocation {
            if isLocationAuthorized {
                locationManager.startTracking()
            } else {
                pendingLocationPermissionPrompt = true
            }
        }

        let deviceId = sessionStore.getDeviceId()
        saveProfileEpoch &+= 1
        let saveEpoch = saveProfileEpoch
        enqueueRegistryWrite { epoch in
            defer {
                if saveEpoch == self.saveProfileEpoch {
                    self.isSavingProfile = false
                }
            }
            guard epoch == self.registryWriteEpoch, self.sessionStore.loadProfile() != nil else { return }
            do {
                let syncedUid = try await self.rtdbClient.upsertRegistryProfile(
                    nextProfile,
                    deviceId: deviceId,
                    writeToken: writeToken
                )
                guard var latest = self.sessionStore.loadProfile() else { return }
                let cleanUid = PayloadValidator.sanitizeKey(syncedUid)
                if latest.snapUserId != cleanUid {
                    latest.snapUserId = cleanUid
                    self.sessionStore.saveProfile(latest)
                }
                guard epoch == self.registryWriteEpoch else { return }
                self.sessionStore.setDeviceIdSynced(deviceId)
                self.profile = self.sessionStore.loadProfile() ?? latest
                self.statusMessage = "Profile synced to Friend Globe."
            } catch FirebaseError.notConfigured {
                guard epoch == self.registryWriteEpoch, self.sessionStore.loadProfile() != nil else { return }
                self.statusMessage = "Saved locally. Firebase is not configured — add GoogleService-Info.plist or FirebaseConfig.plist."
            } catch {
                guard epoch == self.registryWriteEpoch, self.sessionStore.loadProfile() != nil else { return }
                self.errorMessage = "Saved locally, but sync failed: \(error.localizedDescription)"
            }
        }
    }

    func setLocationSharing(_ enabled: Bool) {
        if enabled {
            enableLocationSharing()
        } else {
            disableGhostModeImmediately()
        }
    }

    func enableLocationSharing() {
        guard var current = sessionStore.loadProfile() ?? profile else { return }
        sharingToggleEpoch &+= 1
        let toggleEpoch = sharingToggleEpoch

        current.isSharingLocation = true
        sessionStore.setSharingEnabled(true)
        profile = sessionStore.loadProfile() ?? current
        errorMessage = nil
        isTogglingSharing = true

        if isLocationAuthorized {
            locationManager.startTracking()
            statusMessage = "Live location enabled."
        } else {
            pendingLocationPermissionPrompt = true
            statusMessage = "Allow location access to go live on TV Map."
        }

        let deviceId = sessionStore.getDeviceId()
        let writeToken = current.writeToken.count >= 24
            ? current.writeToken
            : sessionStore.getOrCreateWriteToken()

        enqueueRegistryWrite { epoch in
            defer {
                if toggleEpoch == self.sharingToggleEpoch {
                    self.isTogglingSharing = false
                }
            }
            guard epoch == self.registryWriteEpoch, self.sessionStore.loadProfile() != nil else { return }
            do {
                _ = try await self.rtdbClient.setGhostMode(
                    profile: current,
                    deviceId: deviceId,
                    writeToken: writeToken,
                    isSharingLocation: true
                )
                guard epoch == self.registryWriteEpoch, self.sessionStore.loadProfile() != nil else { return }
                self.sessionStore.setDeviceIdSynced(deviceId)
            } catch FirebaseError.notConfigured {
                guard epoch == self.registryWriteEpoch, toggleEpoch == self.sharingToggleEpoch else { return }
                self.statusMessage = "Live tracking saved locally. Firebase is not configured yet."
            } catch {
                guard epoch == self.registryWriteEpoch, toggleEpoch == self.sharingToggleEpoch else { return }
                self.errorMessage = "Could not update sharing status on server: \(error.localizedDescription)"
            }
        }
    }

    func disableGhostModeImmediately() {
        guard var current = sessionStore.loadProfile() ?? profile else { return }
        sharingToggleEpoch &+= 1
        let toggleEpoch = sharingToggleEpoch

        current.isSharingLocation = false
        sessionStore.setSharingEnabled(false)
        profile = sessionStore.loadProfile() ?? current
        pendingLocationPermissionPrompt = false
        pendingNotificationPromptAfterLocation = false
        errorMessage = nil
        isTogglingSharing = false
        locationManager.stopTracking()
        statusMessage = "Ghost Mode active — location paused."

        let deviceId = sessionStore.getDeviceId()
        let writeToken = current.writeToken.count >= 24
            ? current.writeToken
            : sessionStore.getOrCreateWriteToken()

        enqueueRegistryWrite { epoch in
            // Intentionally do not bail out when signed out so an earlier in-flight live write
            // is still followed by Ghost Mode false unless a newer write superseded this epoch.
            guard epoch == self.registryWriteEpoch else { return }
            do {
                _ = try await self.rtdbClient.setGhostMode(
                    profile: current,
                    deviceId: deviceId,
                    writeToken: writeToken,
                    isSharingLocation: false
                )
                guard epoch == self.registryWriteEpoch, self.sessionStore.loadProfile() != nil else { return }
                self.sessionStore.setDeviceIdSynced(deviceId)
            } catch FirebaseError.notConfigured {
                // Local Ghost Mode already active; no server to notify yet.
            } catch {
                guard epoch == self.registryWriteEpoch,
                      toggleEpoch == self.sharingToggleEpoch,
                      self.sessionStore.loadProfile() != nil else { return }
                self.errorMessage = "Ghost Mode active locally; server update failed: \(error.localizedDescription)"
            }
        }
    }

    func syncNow() {
        guard !isSyncingNow else { return }
        guard profile?.isSharingLocation == true else {
            statusMessage = "Enable Live Location to sync."
            return
        }
        guard isFirebaseConfigured else {
            statusMessage = "Firebase is not configured — add GoogleService-Info.plist or FirebaseConfig.plist."
            return
        }

        let toggleEpoch = sharingToggleEpoch
        isSyncingNow = true
        errorMessage = nil
        statusMessage = "Requesting fresh location fix..."

        Task {
            defer { isSyncingNow = false }
            await locationManager.syncNow()
            guard sessionStore.loadProfile() != nil else { return }
            reloadProfileFromStore()
            guard toggleEpoch == sharingToggleEpoch,
                  profile?.isSharingLocation == true else {
                return
            }
            statusMessage = locationManager.lastStatusMessage ?? "Sync complete."
        }
    }

    func reloadProfileFromStore() {
        let next = sessionStore.loadProfile()
        if next != profile {
            profile = next
        }
    }

    func refreshFromForeground() {
        reloadProfileFromStore()
        authorizationStatus = locationManager.authorizationStatus
        accuracyAuthorization = locationManager.accuracyAuthorization
        isLowPowerMode = ProcessInfo.processInfo.isLowPowerModeEnabled
        backgroundRefreshAvailable = UIApplication.shared.backgroundRefreshStatus == .available
        notificationsAuthorized = locationManager.notificationsAuthorized
        isTracking = locationManager.isTracking
        lastTrackingStatus = locationManager.lastStatusMessage

        if pendingNotificationPromptAfterLocation,
           authorizationStatus != .notDetermined,
           pinState.mode == .unlocked {
            pendingNotificationPromptAfterLocation = false
            if !notificationsAuthorized && !sessionStore.isNotificationsPrompted() {
                locationManager.requestNotificationPermission()
            }
        }

        if let current = profile {
            let deviceId = sessionStore.getDeviceId()
            if isFirebaseConfigured && !isSyncingDeviceId && !isSavingProfile && !sessionStore.isDeviceIdSynced(deviceId) {
                syncDeviceIdIfNeeded(deviceId: deviceId)
            }
            if current.isSharingLocation && isLocationAuthorized && !locationManager.isTracking {
                locationManager.startTracking()
            }
        }

        let nowMs = Self.nowEpochMs()
        let lastCheckMs = Int64(UserDefaults.standard.double(forKey: Self.lastUpdateCheckKey))
        if availableUpdate == nil && (nowMs - lastCheckMs >= Self.updateCheckCooldownMs) {
            checkForUpdate(manual: false)
        }
    }

    func checkForUpdate(manual: Bool) {
        guard !isCheckingUpdate else { return }
        isCheckingUpdate = true
        if manual {
            updateCheckMessage = nil
        }

        Task {
            defer { isCheckingUpdate = false }
            UserDefaults.standard.set(Double(Self.nowEpochMs()), forKey: Self.lastUpdateCheckKey)
            do {
                if let update = try await AppUpdateChecker.fetchLatest() {
                    availableUpdate = update
                    if manual {
                        updateCheckMessage = "Version \(update.versionName) is available."
                    }
                } else {
                    availableUpdate = nil
                    if manual {
                        updateCheckMessage = "You're up to date (v\(versionName))."
                    }
                }
            } catch {
                if manual {
                    updateCheckMessage = "Could not check for updates right now."
                }
            }
        }
    }

    func signOut() {
        sharingToggleEpoch &+= 1
        let existingProfile = sessionStore.loadProfile() ?? profile
        let shouldSendGhost = (existingProfile?.isSharingLocation == true) && isFirebaseConfigured
        let deviceId = sessionStore.getDeviceId()
        let writeToken: String? = existingProfile.map { prof in
            prof.writeToken.count >= 24 ? prof.writeToken : sessionStore.getOrCreateWriteToken()
        }

        locationManager.stopTracking()
        sessionStore.clear()

        if shouldSendGhost, let existingProfile, let writeToken {
            enqueueRegistryWrite { epoch in
                guard epoch == self.registryWriteEpoch, self.sessionStore.loadProfile() == nil else { return }
                _ = try? await self.rtdbClient.setGhostMode(
                    profile: existingProfile,
                    deviceId: deviceId,
                    writeToken: writeToken,
                    isSharingLocation: false
                )
            }
        }

        profile = nil
        editingProfile = false
        pendingLocationPermissionPrompt = false
        pendingNotificationPromptAfterLocation = false
        showSetupGuide = false
        isTogglingSharing = false
        isSyncingNow = false
        isSavingProfile = false
        errorMessage = nil
        statusMessage = nil
    }

    // MARK: - Permissions & Settings Helpers

    func beginLocationPermissionPrompt() {
        pendingLocationPermissionPrompt = false
        if !sessionStore.isNotificationsPrompted() {
            pendingNotificationPromptAfterLocation = true
        }
        locationManager.requestAlwaysLocation()
    }

    func dismissLocationPermissionPrompt() {
        pendingLocationPermissionPrompt = false
    }

    func requestAlwaysLocation() {
        locationManager.requestAlwaysLocation()
    }

    func requestNotificationPermission() {
        locationManager.requestNotificationPermission()
    }

    func openAppSettings() {
        guard let url = URL(string: UIApplication.openSettingsURLString),
              UIApplication.shared.canOpenURL(url) else {
            return
        }
        UIApplication.shared.open(url)
    }

    // MARK: - Private Helpers

    private func bindLocationManager() {
        locationManager.$authorizationStatus
            .dropFirst()
            .receive(on: DispatchQueue.main)
            .sink { [weak self] status in
                guard let self else { return }
                self.authorizationStatus = status
                if self.pendingNotificationPromptAfterLocation,
                   status != .notDetermined,
                   self.pinState.mode == .unlocked {
                    self.pendingNotificationPromptAfterLocation = false
                    if !self.notificationsAuthorized && !self.sessionStore.isNotificationsPrompted() {
                        self.locationManager.requestNotificationPermission()
                    }
                }
            }
            .store(in: &cancellables)

        locationManager.$accuracyAuthorization
            .dropFirst()
            .receive(on: DispatchQueue.main)
            .sink { [weak self] accuracy in
                self?.accuracyAuthorization = accuracy
            }
            .store(in: &cancellables)

        locationManager.$isLowPowerMode
            .dropFirst()
            .receive(on: DispatchQueue.main)
            .sink { [weak self] enabled in
                self?.isLowPowerMode = enabled
            }
            .store(in: &cancellables)

        locationManager.$notificationsAuthorized
            .dropFirst()
            .receive(on: DispatchQueue.main)
            .sink { [weak self] authorized in
                self?.notificationsAuthorized = authorized
            }
            .store(in: &cancellables)

        locationManager.$backgroundRefreshAvailable
            .dropFirst()
            .receive(on: DispatchQueue.main)
            .sink { [weak self] available in
                self?.backgroundRefreshAvailable = available
            }
            .store(in: &cancellables)

        locationManager.$lastStatusMessage
            .dropFirst()
            .receive(on: DispatchQueue.main)
            .sink { [weak self] message in
                guard let self else { return }
                self.lastTrackingStatus = message
                self.reloadProfileFromStore()
            }
            .store(in: &cancellables)

        locationManager.$isTracking
            .dropFirst()
            .receive(on: DispatchQueue.main)
            .sink { [weak self] tracking in
                self?.isTracking = tracking
            }
            .store(in: &cancellables)
    }

    private func enqueueRegistryWrite(_ operation: @escaping @MainActor (_ epoch: Int) async -> Void) {
        registryWriteEpoch &+= 1
        let epoch = registryWriteEpoch
        let previous = registryWriteChain
        registryWriteChain = Task { @MainActor in
            if let previous {
                await previous.value
            }
            await operation(epoch)
        }
    }

    private func syncDeviceIdIfNeeded(deviceId: String) {
        isSyncingDeviceId = true

        enqueueRegistryWrite { epoch in
            defer { self.isSyncingDeviceId = false }
            guard epoch == self.registryWriteEpoch,
                  let latest = self.sessionStore.loadProfile(),
                  !self.sessionStore.isDeviceIdSynced(deviceId) else {
                return
            }
            let writeToken = latest.writeToken.count >= 24
                ? latest.writeToken
                : self.sessionStore.getOrCreateWriteToken()
            do {
                let syncedUid = try await self.rtdbClient.upsertRegistryProfile(
                    latest,
                    deviceId: deviceId,
                    writeToken: writeToken
                )
                guard var refreshed = self.sessionStore.loadProfile() else { return }
                let cleanUid = PayloadValidator.sanitizeKey(syncedUid)
                if refreshed.snapUserId != cleanUid {
                    refreshed.snapUserId = cleanUid
                    self.sessionStore.saveProfile(refreshed)
                }
                guard epoch == self.registryWriteEpoch else { return }
                self.sessionStore.setDeviceIdSynced(deviceId)
                self.profile = self.sessionStore.loadProfile() ?? refreshed
            } catch {
                // Retry on next foreground transition.
            }
        }
    }

    private func applyLockout(state: LockoutState, remainingMs: Int64) {
        pinState.failedAttempts = state.failedAttempts
        pinState.remainingFreeAttempts = PinLockManager.remainingFreeAttempts(state.failedAttempts)
        pinState.lockoutRemainingMs = remainingMs
    }

    private func failureMessage(for state: LockoutState, remainingMs: Int64, prefix: String) -> String {
        if remainingMs > 0 {
            return "Too many attempts. Try again in \(PinLockManager.formatCountdown(remainingMs))."
        }
        let left = PinLockManager.remainingFreeAttempts(state.failedAttempts)
        let attemptWord = left == 1 ? "attempt" : "attempts"
        return "\(prefix) \(left) \(attemptWord) left before lockout."
    }

    private static func nowEpochMs() -> Int64 {
        Int64(Date().timeIntervalSince1970 * 1000.0)
    }
}
