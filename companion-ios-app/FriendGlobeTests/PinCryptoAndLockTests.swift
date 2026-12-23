import Foundation
import XCTest
@testable import FriendGlobe

final class InMemorySecureStorage: SecureStorage {
    private let lock = NSLock()
    private var store: [String: Data] = [:]
    private var failingKeys: Set<String> = []

    func get(_ key: String) -> Data? {
        lock.lock()
        defer { lock.unlock() }
        return store[key]
    }

    func set(_ data: Data, for key: String) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        if failingKeys.contains(key) {
            return false
        }
        store[key] = data
        return true
    }

    func delete(_ key: String) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        if failingKeys.contains(key) {
            return false
        }
        store.removeValue(forKey: key)
        return true
    }

    func setFailure(_ shouldFail: Bool, for key: String) {
        lock.lock()
        defer { lock.unlock() }
        if shouldFail {
            failingKeys.insert(key)
        } else {
            failingKeys.remove(key)
        }
    }
}

final class PinCryptoAndLockTests: XCTestCase {

    // MARK: - PinCrypto (Android parity)

    func testIsValidPinAccepts4To6AsciiDigitsOnly() {
        XCTAssertTrue(PinCrypto.isValidPin("0000"))
        XCTAssertTrue(PinCrypto.isValidPin("1234"))
        XCTAssertTrue(PinCrypto.isValidPin("12345"))
        XCTAssertTrue(PinCrypto.isValidPin("987654"))

        XCTAssertFalse(PinCrypto.isValidPin(""))
        XCTAssertFalse(PinCrypto.isValidPin("123"))
        XCTAssertFalse(PinCrypto.isValidPin("1234567"))
        XCTAssertFalse(PinCrypto.isValidPin("12a4"))
        XCTAssertFalse(PinCrypto.isValidPin("12 4"))
        XCTAssertFalse(PinCrypto.isValidPin(" 1234"))
        XCTAssertFalse(PinCrypto.isValidPin("1234 "))
        XCTAssertFalse(PinCrypto.isValidPin("12-34"))
        // Arabic-Indic and Devanagari Unicode digits must be rejected.
        XCTAssertFalse(PinCrypto.isValidPin("\u{0661}\u{0662}\u{0663}\u{0664}"))
        XCTAssertFalse(PinCrypto.isValidPin("\u{0967}\u{0968}\u{0969}\u{096A}"))
    }

    func testHashAndVerifySecretWithFastIterations() {
        let hashed = PinCrypto.hashSecret("2580", iterations: 1_000)
        XCTAssertEqual(hashed.algorithm, PinCrypto.algorithm)
        XCTAssertEqual(hashed.iterations, 1_000)
        XCTAssertFalse(hashed.hashBase64.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
        XCTAssertFalse(hashed.saltBase64.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)

        XCTAssertTrue(PinCrypto.verifySecret("2580", stored: hashed))
        XCTAssertFalse(PinCrypto.verifySecret("2581", stored: hashed))
        XCTAssertFalse(PinCrypto.verifySecret("", stored: hashed))

        let hashedAgain = PinCrypto.hashSecret("2580", iterations: 1_000)
        XCTAssertNotEqual(hashed.saltBase64, hashedAgain.saltBase64)
        XCTAssertNotEqual(hashed.hashBase64, hashedAgain.hashBase64)
        XCTAssertTrue(PinCrypto.verifySecret("2580", stored: hashedAgain))
    }

    func testDefaultIterationsEndToEndWorks() {
        XCTAssertEqual(PinCrypto.defaultIterations, 120_000)
        let hashed = PinCrypto.hashSecret("4826")
        XCTAssertEqual(hashed.iterations, 120_000)
        XCTAssertEqual(hashed.algorithm, PinCrypto.algorithm)
        XCTAssertTrue(PinCrypto.verifySecret("4826", stored: hashed))
        XCTAssertFalse(PinCrypto.verifySecret("4827", stored: hashed))
    }

    func testVerifySecretReturnsFalseOnMalformedStoredHash() {
        let valid = PinCrypto.hashSecret("1234", iterations: 1_000)
        let truncatedHash = Data([1, 2, 3, 4]).base64EncodedString()

        XCTAssertFalse(PinCrypto.verifySecret("1234", stored: HashedSecret(hashBase64: "", saltBase64: valid.saltBase64, iterations: 1_000, algorithm: PinCrypto.algorithm)))
        XCTAssertFalse(PinCrypto.verifySecret("1234", stored: HashedSecret(hashBase64: valid.hashBase64, saltBase64: "", iterations: 1_000, algorithm: PinCrypto.algorithm)))
        XCTAssertFalse(PinCrypto.verifySecret("1234", stored: HashedSecret(hashBase64: "!!!not-base64!!!", saltBase64: valid.saltBase64, iterations: 1_000, algorithm: PinCrypto.algorithm)))
        XCTAssertFalse(PinCrypto.verifySecret("1234", stored: HashedSecret(hashBase64: valid.hashBase64, saltBase64: "!!!not-base64!!!", iterations: 1_000, algorithm: PinCrypto.algorithm)))
        XCTAssertFalse(PinCrypto.verifySecret("1234", stored: HashedSecret(hashBase64: valid.hashBase64, saltBase64: valid.saltBase64, iterations: 0, algorithm: PinCrypto.algorithm)))
        XCTAssertFalse(PinCrypto.verifySecret("1234", stored: HashedSecret(hashBase64: valid.hashBase64, saltBase64: valid.saltBase64, iterations: -5, algorithm: PinCrypto.algorithm)))
        XCTAssertFalse(PinCrypto.verifySecret("1234", stored: HashedSecret(hashBase64: valid.hashBase64, saltBase64: valid.saltBase64, iterations: 1_000, algorithm: "NoSuchAlgorithm")))
        XCTAssertFalse(PinCrypto.verifySecret("1234", stored: HashedSecret(hashBase64: valid.hashBase64, saltBase64: valid.saltBase64, iterations: 1_000, algorithm: "")))
        XCTAssertFalse(PinCrypto.verifySecret("1234", stored: HashedSecret(hashBase64: truncatedHash, saltBase64: valid.saltBase64, iterations: 1_000, algorithm: PinCrypto.algorithm)))
    }

    func testGenerateAndVerifyRecoveryCode() {
        let pattern = "^[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}$"
        let code1 = PinCrypto.generateRecoveryCode()
        let code2 = PinCrypto.generateRecoveryCode()

        XCTAssertNotNil(code1.range(of: pattern, options: .regularExpression), "Expected XXXX-XXXX-XXXX, got \(code1)")
        XCTAssertNotNil(code2.range(of: pattern, options: .regularExpression), "Expected XXXX-XXXX-XXXX, got \(code2)")
        XCTAssertNotEqual(code1, code2)

        let stored = PinCrypto.hashRecoveryCode(code1, iterations: 1_000)
        let noHyphensLower = code1.replacingOccurrences(of: "-", with: "").lowercased()
        let spaced = code1.replacingOccurrences(of: "-", with: "  ") + " "

        XCTAssertTrue(PinCrypto.verifyRecoveryCode(code1, stored: stored))
        XCTAssertTrue(PinCrypto.verifyRecoveryCode(noHyphensLower, stored: stored))
        XCTAssertTrue(PinCrypto.verifyRecoveryCode(spaced, stored: stored))
        XCTAssertFalse(PinCrypto.verifyRecoveryCode(code2, stored: stored))
        XCTAssertFalse(PinCrypto.verifyRecoveryCode("ABCD-EFGH", stored: stored))
        XCTAssertFalse(PinCrypto.verifyRecoveryCode("", stored: stored))
    }

    func testNormalizeRecoveryCodeStripsHyphensAndWhitespace() {
        XCTAssertEqual(PinCrypto.normalizeRecoveryCode(" abcd-efgh jklm\t\n"), "ABCDEFGHJKLM")
        XCTAssertEqual(PinCrypto.normalizeRecoveryCode("ab\u{00A0}cd-ef\u{2003}gh-jk\r\nlm"), "ABCDEFGHJKLM")
    }

    // MARK: - PinLockManager (Android parity)

    func testLockoutDurationMatchesExactSchedule() {
        let expected: [(Int, Int64)] = [
            (0, 0),
            (1, 0),
            (2, 0),
            (3, 0),
            (4, 0),
            (5, 30_000),
            (6, 60_000),
            (7, 120_000),
            (8, 300_000),
            (9, 900_000),
            (10, 1_800_000),
            (11, 1_800_000),
            (12, 1_800_000)
        ]
        for (attempts, durationMs) in expected {
            XCTAssertEqual(PinLockManager.lockoutDurationMs(forFailedAttempts: attempts), durationMs, "attempts=\(attempts)")
        }
        XCTAssertEqual(PinLockManager.freeAttemptsBeforeLockout, 4)
        XCTAssertEqual(PinLockManager.maxLockoutMs, 1_800_000)
    }

    func testRemainingLockoutHandlesClockTamperingAndReboot() {
        let baseWall: Int64 = 1_700_000_000_000
        let baseMono: Int64 = 500_000
        let boot: Int64 = 1_699_999_500

        var state = PinLockManager.reset()
        for _ in 0..<5 {
            state = PinLockManager.recordFailure(
                state,
                nowWallMs: baseWall,
                nowMonotonicMs: baseMono,
                currentBootTimeSec: boot
            )
        }
        XCTAssertEqual(state.failedAttempts, 5)
        XCTAssertEqual(state.lockoutUntilWallMs, baseWall + 30_000)
        XCTAssertEqual(state.lockoutUntilMonotonicMs, baseMono + 30_000)

        // Active delay.
        XCTAssertEqual(
            PinLockManager.remainingLockoutMs(
                state,
                nowWallMs: baseWall + 10_000,
                nowMonotonicMs: baseMono + 10_000,
                currentBootTimeSec: boot
            ),
            20_000
        )

        // Backward wall clock change on same boot does NOT bypass lockout and caps at maxLockoutMs.
        XCTAssertEqual(
            PinLockManager.remainingLockoutMs(
                state,
                nowWallMs: baseWall - 3_600_000,
                nowMonotonicMs: baseMono + 10_000,
                currentBootTimeSec: boot
            ),
            PinLockManager.maxLockoutMs
        )

        // Forward wall clock manipulation does NOT bypass lockout on same boot (uses monotonic clock).
        XCTAssertEqual(
            PinLockManager.remainingLockoutMs(
                state,
                nowWallMs: baseWall + 3_600_000,
                nowMonotonicMs: baseMono + 5_000,
                currentBootTimeSec: boot
            ),
            25_000
        )

        // Reboot detected via lower monotonic uptime -> falls back to remWall capped at maxLockoutMs.
        XCTAssertEqual(
            PinLockManager.remainingLockoutMs(
                state,
                nowWallMs: baseWall + 12_000,
                nowMonotonicMs: 1_000,
                currentBootTimeSec: boot
            ),
            18_000
        )
        XCTAssertEqual(
            PinLockManager.remainingLockoutMs(
                state,
                nowWallMs: baseWall - 99_999_999,
                nowMonotonicMs: 1_000,
                currentBootTimeSec: boot
            ),
            PinLockManager.maxLockoutMs
        )

        // bootTimeSec drift (e.g. NTP adjustment) does NOT trigger reboot fallback or discard remElapsed.
        XCTAssertEqual(
            PinLockManager.remainingLockoutMs(
                state,
                nowWallMs: baseWall + 60_000,
                nowMonotonicMs: baseMono + 15_000,
                currentBootTimeSec: boot + 60
            ),
            15_000
        )

        // Expired delay returns 0.
        XCTAssertEqual(
            PinLockManager.remainingLockoutMs(
                state,
                nowWallMs: baseWall + 30_000,
                nowMonotonicMs: baseMono + 30_000,
                currentBootTimeSec: boot
            ),
            0
        )
        XCTAssertEqual(
            PinLockManager.remainingLockoutMs(
                state,
                nowWallMs: baseWall + 60_000,
                nowMonotonicMs: baseMono + 60_000,
                currentBootTimeSec: boot
            ),
            0
        )
    }

    func testForwardWallClockAndBootTimeShiftDoesNotBypassLockout() {
        let baseWall: Int64 = 1_700_000_000_000
        let baseMono: Int64 = 500_000
        let boot: Int64 = 1_699_999_500

        // 10 failed attempts -> 30-minute (1,800,000 ms) lockout.
        var state = PinLockManager.reset()
        for _ in 0..<10 {
            state = PinLockManager.recordFailure(
                state,
                nowWallMs: baseWall,
                nowMonotonicMs: baseMono,
                currentBootTimeSec: boot
            )
        }
        XCTAssertEqual(state.failedAttempts, 10)
        XCTAssertEqual(state.lockoutUntilWallMs, baseWall + PinLockManager.maxLockoutMs)
        XCTAssertEqual(state.lockoutUntilMonotonicMs, baseMono + PinLockManager.maxLockoutMs)

        // Simulate Settings -> Date & Time forward +1 hour without rebooting:
        // XNU shifts kern.boottime by +3600s alongside the wall clock, while mach_continuous_time advances 5s.
        XCTAssertEqual(
            PinLockManager.remainingLockoutMs(
                state,
                nowWallMs: baseWall + 3_600_000,
                nowMonotonicMs: baseMono + 5_000,
                currentBootTimeSec: boot + 3_600
            ),
            PinLockManager.maxLockoutMs - 5_000
        )

        // Once monotonic uptime actually passes 30 minutes, lockout expires even with shifted boottime.
        XCTAssertEqual(
            PinLockManager.remainingLockoutMs(
                state,
                nowWallMs: baseWall + 3_600_000,
                nowMonotonicMs: baseMono + PinLockManager.maxLockoutMs,
                currentBootTimeSec: boot + 3_600
            ),
            0
        )
    }

    func testRecordFailureIncrementsAndResetClearsState() {
        var state = PinLockManager.reset()
        XCTAssertEqual(PinLockManager.remainingFreeAttempts(state.failedAttempts), 5)

        state = PinLockManager.recordFailure(state, nowWallMs: 1_000, nowMonotonicMs: 100, currentBootTimeSec: 10)
        XCTAssertEqual(state.failedAttempts, 1)
        XCTAssertEqual(state.lockoutUntilWallMs, 0)
        XCTAssertEqual(state.lockoutUntilMonotonicMs, 0)
        XCTAssertEqual(PinLockManager.remainingFreeAttempts(state.failedAttempts), 4)

        state = PinLockManager.recordFailure(state, nowWallMs: 2_000, nowMonotonicMs: 200, currentBootTimeSec: 10)
        state = PinLockManager.recordFailure(state, nowWallMs: 3_000, nowMonotonicMs: 300, currentBootTimeSec: 10)
        state = PinLockManager.recordFailure(state, nowWallMs: 4_000, nowMonotonicMs: 400, currentBootTimeSec: 10)
        XCTAssertEqual(state.failedAttempts, 4)
        XCTAssertEqual(state.lockoutUntilWallMs, 0)
        XCTAssertEqual(PinLockManager.remainingFreeAttempts(state.failedAttempts), 1)

        state = PinLockManager.recordFailure(state, nowWallMs: 5_000, nowMonotonicMs: 500, currentBootTimeSec: 10)
        XCTAssertEqual(state.failedAttempts, 5)
        XCTAssertEqual(state.lockoutUntilWallMs, 35_000)
        XCTAssertEqual(state.lockoutUntilMonotonicMs, 30_500)
        XCTAssertEqual(state.lastMonotonicMs, 500)
        XCTAssertEqual(state.bootTimeSec, 10)
        XCTAssertEqual(PinLockManager.remainingFreeAttempts(state.failedAttempts), 0)

        let cleared = PinLockManager.reset()
        XCTAssertEqual(cleared.failedAttempts, 0)
        XCTAssertEqual(cleared.lockoutUntilWallMs, 0)
        XCTAssertEqual(cleared.lockoutUntilMonotonicMs, 0)
        XCTAssertEqual(cleared.lastMonotonicMs, 0)
        XCTAssertEqual(cleared.bootTimeSec, -1)
        XCTAssertEqual(
            PinLockManager.remainingLockoutMs(cleared, nowWallMs: 0, nowMonotonicMs: 0, currentBootTimeSec: 10),
            0
        )
    }

    func testFormatCountdownUsesCeilingSecondsAsMmSs() {
        XCTAssertEqual(PinLockManager.formatCountdown(0), "00:00")
        XCTAssertEqual(PinLockManager.formatCountdown(-500), "00:00")
        XCTAssertEqual(PinLockManager.formatCountdown(1), "00:01")
        XCTAssertEqual(PinLockManager.formatCountdown(30_000), "00:30")
        XCTAssertEqual(PinLockManager.formatCountdown(61_200), "01:02")
        XCTAssertEqual(PinLockManager.formatCountdown(1_800_000), "30:00")
    }

    // MARK: - Timebase Scaling & Storage Preservation

    func testScaleTicksToMillisecondsIsOverflowSafeAndExact() {
        XCTAssertEqual(PinLockManager.scaleTicksToMilliseconds(ticks: 0, numer: 125, denom: 3), 0)
        XCTAssertEqual(PinLockManager.scaleTicksToMilliseconds(ticks: 24_000, numer: 125, denom: 3), 1)
        XCTAssertEqual(PinLockManager.scaleTicksToMilliseconds(ticks: 1, numer: 2_000_000, denom: 2), 1)
        XCTAssertEqual(PinLockManager.scaleTicksToMilliseconds(ticks: 1_500_000, numer: 1, denom: 1), 1)
        XCTAssertEqual(PinLockManager.scaleTicksToMilliseconds(ticks: 100, numer: 125, denom: 0), 0)
        // High synthetic tick count must saturate cleanly instead of trapping.
        XCTAssertEqual(PinLockManager.scaleTicksToMilliseconds(ticks: .max, numer: .max, denom: 1), .max)
    }

    func testPinStorePersistsLockoutAndRollsBackOnWriteFailure() {
        let storage = InMemorySecureStorage()
        var wallMs: Int64 = 1_700_000_000_000
        var monoMs: Int64 = 100_000
        let bootSec: Int64 = 1_699_999_900

        let pinStore = PinStore(
            storage: storage,
            nowWallMs: { wallMs },
            nowMonotonicMs: { monoMs },
            bootTimeSec: { bootSec }
        )

        XCTAssertFalse(pinStore.hasPin)
        XCTAssertFalse(pinStore.hasRecoveryCode)

        let pin1 = PinCrypto.hashSecret("1234", iterations: 1_000)
        let rec1 = PinCrypto.hashRecoveryCode("ABCD-EFGH-JKLM", iterations: 1_000)
        XCTAssertTrue(pinStore.savePinAndRecovery(pin1, recovery: rec1))
        XCTAssertTrue(pinStore.hasPin)
        XCTAssertTrue(pinStore.hasRecoveryCode)
        XCTAssertEqual(pinStore.loadPinHash(), pin1)
        XCTAssertEqual(pinStore.loadRecoveryHash(), rec1)

        // Rollback when recovery write fails leaves pin1 & rec1 intact.
        let pin2 = PinCrypto.hashSecret("5678", iterations: 1_000)
        let rec2 = PinCrypto.hashRecoveryCode("NPQR-STUV-WXYZ", iterations: 1_000)
        storage.setFailure(true, for: "friend_globe_security.recovery_hash")
        XCTAssertFalse(pinStore.savePinAndRecovery(pin2, recovery: rec2))
        storage.setFailure(false, for: "friend_globe_security.recovery_hash")
        XCTAssertEqual(pinStore.loadPinHash(), pin1)
        XCTAssertEqual(pinStore.loadRecoveryHash(), rec1)

        // Record 5 failed attempts -> 30s lockout.
        for _ in 0..<5 {
            _ = pinStore.recordFailedAttempt()
        }
        XCTAssertEqual(pinStore.remainingLockoutMs(), 30_000)

        wallMs += 10_000
        monoMs += 10_000
        XCTAssertEqual(pinStore.remainingLockoutMs(), 20_000)

        // Reset clears lockout and updates both hashes.
        XCTAssertTrue(pinStore.updatePinAndRecoveryAfterReset(pin2, recovery: rec2))
        XCTAssertEqual(pinStore.loadPinHash(), pin2)
        XCTAssertEqual(pinStore.loadRecoveryHash(), rec2)
        XCTAssertEqual(pinStore.remainingLockoutMs(), 0)
        XCTAssertEqual(pinStore.loadLockoutState(), PinLockManager.reset())
    }

    func testSessionStoreClearPreservesAuthDeviceIdAndPinStore() {
        let storage = InMemorySecureStorage()
        let sessionStore = SessionStore(storage: storage)
        let pinStore = PinStore(storage: storage)

        let pinHash = PinCrypto.hashSecret("2468", iterations: 1_000)
        let recHash = PinCrypto.hashRecoveryCode("ABCD-EFGH-JKLM", iterations: 1_000)
        XCTAssertTrue(pinStore.savePinAndRecovery(pinHash, recovery: recHash))

        let auth = StoredAuthSession(
            uid: "uid-123",
            idToken: "id-token-abc",
            refreshToken: "refresh-token-xyz",
            expiresAtEpochSec: 1_800_000_000
        )
        sessionStore.saveAuthSession(auth)
        let deviceId = sessionStore.getDeviceId()
        XCTAssertEqual(deviceId.count, 32)
        sessionStore.setDeviceIdSynced(deviceId)
        XCTAssertTrue(sessionStore.isDeviceIdSynced(deviceId))
        sessionStore.setNotificationsPrompted(true)
        sessionStore.setLowPowerAcknowledged(true)

        let token = sessionStore.getOrCreateWriteToken()
        XCTAssertGreaterThanOrEqual(token.count, 24)
        XCTAssertLessThanOrEqual(token.count, 64)

        let profile = UserProfile(
            snapUserId: "user-1",
            displayName: "Saud",
            emoji: "🦁",
            vehiclePref: "bike",
            writeToken: token,
            isSharingLocation: true,
            lat: 26.86,
            lng: 80.90,
            speedKmh: 45.0,
            batteryPct: 82,
            btConnected: 1,
            btName: "AirPods",
            charging: 0,
            wifiOn: 1,
            cellOn: 1,
            gpsOn: 1,
            lastUpdated: 1_700_000_000_123
        )
        sessionStore.saveProfile(profile)
        XCTAssertEqual(sessionStore.loadProfile(), profile)

        sessionStore.clear()

        // Session keys cleared.
        XCTAssertNil(sessionStore.loadProfile())
        XCTAssertFalse(sessionStore.isDeviceIdSynced(deviceId))
        XCTAssertFalse(sessionStore.isNotificationsPrompted())
        XCTAssertFalse(sessionStore.isLowPowerAcknowledged())
        XCTAssertNotEqual(sessionStore.getOrCreateWriteToken(), token)

        // Auth session, device ID, and PinStore preserved.
        XCTAssertEqual(sessionStore.loadAuthSession(), auth)
        XCTAssertEqual(sessionStore.getDeviceId(), deviceId)
        XCTAssertEqual(pinStore.loadPinHash(), pinHash)
        XCTAssertEqual(pinStore.loadRecoveryHash(), recHash)
    }

    func testSessionStoreSaveProfilePersistsAndPreservesTelemetryFields() {
        let storage = InMemorySecureStorage()
        let sessionStore = SessionStore(storage: storage)

        let initial = UserProfile(
            snapUserId: "user-2",
            displayName: "Ali",
            writeToken: PayloadValidator.generateWriteToken(),
            btConnected: 1,
            btName: "CarPlay",
            charging: 1,
            wifiOn: 0,
            cellOn: 1,
            gpsOn: 1,
            lastUpdated: 1_700_000_000_000
        )
        sessionStore.saveProfile(initial)

        // Editing profile with default unknown (-1) telemetry preserves previous values.
        let edited = UserProfile(
            snapUserId: "user-2",
            displayName: "Ali Khan",
            emoji: "🚗",
            vehiclePref: "car",
            writeToken: initial.writeToken
        )
        sessionStore.saveProfile(edited)
        let loaded = sessionStore.loadProfile()
        XCTAssertEqual(loaded?.displayName, "Ali Khan")
        XCTAssertEqual(loaded?.btConnected, 1)
        XCTAssertEqual(loaded?.btName, "CarPlay")
        XCTAssertEqual(loaded?.charging, 1)
        XCTAssertEqual(loaded?.wifiOn, 0)
        XCTAssertEqual(loaded?.cellOn, 1)
        XCTAssertEqual(loaded?.gpsOn, 1)

        // updateTelemetry can explicitly set values back to -1.
        sessionStore.updateTelemetry(
            lat: 12.34,
            lng: 56.78,
            speedKmh: 0,
            batteryPct: 50,
            btConnected: -1,
            btName: "",
            charging: -1,
            wifiOn: 1,
            cellOn: -1,
            gpsOn: 1,
            lastUpdated: 1_700_000_005_000
        )
        let afterTelemetry = sessionStore.loadProfile()
        XCTAssertEqual(afterTelemetry?.btConnected, -1)
        XCTAssertEqual(afterTelemetry?.btName, "")
        XCTAssertEqual(afterTelemetry?.charging, -1)
        XCTAssertEqual(afterTelemetry?.wifiOn, 1)
        XCTAssertEqual(afterTelemetry?.cellOn, -1)
        XCTAssertEqual(afterTelemetry?.gpsOn, 1)
        XCTAssertEqual(afterTelemetry?.lastUpdated, 1_700_000_005_000)

        sessionStore.setSharingEnabled(true)
        XCTAssertEqual(sessionStore.loadProfile()?.isSharingLocation, true)
    }
}
