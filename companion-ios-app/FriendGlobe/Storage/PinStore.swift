import Foundation

/// Keychain-backed persistence for hashed PIN, recovery code hash, and escalating lockout metadata.
/// Intentionally separate from `SessionStore` so Sign Out never clears the app PIN.
final class PinStore {
    private static let pinHashKey = "friend_globe_security.pin_hash"
    private static let recoveryHashKey = "friend_globe_security.recovery_hash"
    private static let lockoutStateKey = "friend_globe_security.lockout_state"

    private let storage: SecureStorage
    private let nowWallMs: () -> Int64
    private let nowMonotonicMs: () -> Int64
    private let bootTimeSec: () -> Int64
    private let encoder = JSONEncoder()
    private let decoder = JSONDecoder()
    private let lock = NSLock()

    init(
        storage: SecureStorage = KeychainStore(),
        nowWallMs: @escaping () -> Int64 = { Int64(Date().timeIntervalSince1970 * 1000.0) },
        nowMonotonicMs: @escaping () -> Int64 = PinLockManager.currentMonotonicMs,
        bootTimeSec: @escaping () -> Int64 = PinLockManager.currentBootTimeSec
    ) {
        self.storage = storage
        self.nowWallMs = nowWallMs
        self.nowMonotonicMs = nowMonotonicMs
        self.bootTimeSec = bootTimeSec
    }

    var hasPin: Bool {
        loadPinHash() != nil
    }

    var hasRecoveryCode: Bool {
        loadRecoveryHash() != nil
    }

    func loadPinHash() -> HashedSecret? {
        lock.lock()
        defer { lock.unlock() }
        return readHashedSecret(for: Self.pinHashKey)
    }

    func loadRecoveryHash() -> HashedSecret? {
        lock.lock()
        defer { lock.unlock() }
        return readHashedSecret(for: Self.recoveryHashKey)
    }

    func savePinAndRecovery(_ pinHash: HashedSecret, recovery recoveryHash: HashedSecret) -> Bool {
        lock.lock()
        defer { lock.unlock() }

        guard let pinData = try? encoder.encode(pinHash),
              let recoveryData = try? encoder.encode(recoveryHash),
              let resetData = try? encoder.encode(PinLockManager.reset())
        else {
            return false
        }

        let previousPin = storage.get(Self.pinHashKey)
        let previousRecovery = storage.get(Self.recoveryHashKey)

        guard storage.set(pinData, for: Self.pinHashKey) else {
            return false
        }

        guard storage.set(recoveryData, for: Self.recoveryHashKey) else {
            restore(previousPin, for: Self.pinHashKey)
            return false
        }

        guard storage.set(resetData, for: Self.lockoutStateKey) else {
            restore(previousPin, for: Self.pinHashKey)
            restore(previousRecovery, for: Self.recoveryHashKey)
            return false
        }

        return true
    }

    func updatePinAndRecoveryAfterReset(_ pinHash: HashedSecret, recovery recoveryHash: HashedSecret) -> Bool {
        savePinAndRecovery(pinHash, recovery: recoveryHash)
    }

    func loadLockoutState() -> LockoutState {
        lock.lock()
        defer { lock.unlock() }
        return readLockoutState()
    }

    @discardableResult
    func saveLockoutState(_ state: LockoutState) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return writeLockoutState(state)
    }

    func recordFailedAttempt() -> LockoutState {
        lock.lock()
        defer { lock.unlock() }
        let next = PinLockManager.recordFailure(
            readLockoutState(),
            nowWallMs: nowWallMs(),
            nowMonotonicMs: nowMonotonicMs(),
            currentBootTimeSec: bootTimeSec()
        )
        _ = writeLockoutState(next)
        return next
    }

    @discardableResult
    func clearLockout() -> Bool {
        saveLockoutState(PinLockManager.reset())
    }

    func remainingLockoutMs() -> Int64 {
        lock.lock()
        defer { lock.unlock() }
        return PinLockManager.remainingLockoutMs(
            readLockoutState(),
            nowWallMs: nowWallMs(),
            nowMonotonicMs: nowMonotonicMs(),
            currentBootTimeSec: bootTimeSec()
        )
    }

    private func readHashedSecret(for key: String) -> HashedSecret? {
        guard let data = storage.get(key),
              let secret = try? decoder.decode(HashedSecret.self, from: data),
              !secret.hashBase64.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              !secret.saltBase64.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              secret.iterations > 0,
              !secret.algorithm.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        else {
            return nil
        }
        return secret
    }

    private func readLockoutState() -> LockoutState {
        guard let data = storage.get(Self.lockoutStateKey),
              let state = try? decoder.decode(LockoutState.self, from: data)
        else {
            return PinLockManager.reset()
        }
        return state
    }

    private func writeLockoutState(_ state: LockoutState) -> Bool {
        guard let data = try? encoder.encode(state) else {
            return false
        }
        return storage.set(data, for: Self.lockoutStateKey)
    }

    private func restore(_ previous: Data?, for key: String) {
        if let previous {
            _ = storage.set(previous, for: key)
        } else {
            _ = storage.delete(key)
        }
    }
}
