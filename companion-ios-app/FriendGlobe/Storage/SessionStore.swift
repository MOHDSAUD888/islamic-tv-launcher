import Foundation

struct StoredAuthSession: Codable, Equatable, Sendable {
    var uid: String
    var idToken: String
    var refreshToken: String
    var expiresAtEpochSec: Int64
}

/// Keychain-backed persistence for the active profile, telemetry, writeToken, and stable identity.
/// Keeping profile and identity in Keychain (`AfterFirstUnlockThisDeviceOnly`) excludes everything
/// from iCloud backups and supports background location relaunches.
final class SessionStore {
    // Session namespace — removed by clear()
    private static let profileKey = "friend_globe_session.profile"
    private static let writeTokenKey = "friend_globe_session.write_token"
    private static let syncedDeviceIdKey = "friend_globe_session.synced_device_id"
    private static let notificationsPromptedKey = "friend_globe_session.notifications_prompted"
    private static let lowPowerAcknowledgedKey = "friend_globe_session.low_power_ack"

    // Identity namespace — preserved across clear() (Sign Out)
    private static let deviceIdKey = "friend_globe_identity.device_id"
    private static let authSessionKey = "friend_globe_identity.auth_session"

    private static let enUSPOSIX = Locale(identifier: "en_US_POSIX")
    private static let validWriteTokenRange = 24...64

    private let storage: SecureStorage
    private let encoder = JSONEncoder()
    private let decoder = JSONDecoder()
    private let lock = NSLock()

    init(storage: SecureStorage = KeychainStore()) {
        self.storage = storage
    }

    func loadProfile() -> UserProfile? {
        lock.lock()
        defer { lock.unlock() }
        return readProfile(creatingTokenIfMissing: true)
    }

    func saveProfile(_ profile: UserProfile) {
        lock.lock()
        defer { lock.unlock() }

        let sanitizedId = PayloadValidator.sanitizeKey(profile.snapUserId)
        let token: String
        if Self.isValidWriteToken(profile.writeToken) {
            token = profile.writeToken
            writeString(token, for: Self.writeTokenKey)
        } else {
            token = readOrCreateWriteToken()
        }

        var next = profile
        next.snapUserId = sanitizedId
        next.writeToken = token

        // Preserve previously recorded telemetry fields when caller saves identity/profile edits
        // with default unknown (-1) values — also fixes Android's saveProfile omission of bt/chg/wifi/cell/gps.
        if let existing = readProfile(creatingTokenIfMissing: false), existing.snapUserId == sanitizedId {
            if next.btConnected < 0 {
                next.btConnected = existing.btConnected
                if next.btName.isEmpty {
                    next.btName = existing.btName
                }
            }
            if next.charging < 0 {
                next.charging = existing.charging
            }
            if next.wifiOn < 0 {
                next.wifiOn = existing.wifiOn
            }
            if next.cellOn < 0 {
                next.cellOn = existing.cellOn
            }
            if next.gpsOn < 0 {
                next.gpsOn = existing.gpsOn
            }
        }

        writeProfile(next)
    }

    func updateTelemetry(
        lat: Double,
        lng: Double,
        speedKmh: Double,
        batteryPct: Int,
        btConnected: Int,
        btName: String,
        charging: Int,
        wifiOn: Int,
        cellOn: Int,
        gpsOn: Int,
        lastUpdated: Int64
    ) {
        lock.lock()
        defer { lock.unlock() }

        guard var profile = readProfile(creatingTokenIfMissing: true) else {
            return
        }
        profile.lat = lat
        profile.lng = lng
        profile.speedKmh = speedKmh
        profile.batteryPct = batteryPct
        profile.btConnected = btConnected
        profile.btName = btName
        profile.charging = charging
        profile.wifiOn = wifiOn
        profile.cellOn = cellOn
        profile.gpsOn = gpsOn
        profile.lastUpdated = lastUpdated
        writeProfile(profile)
    }

    func setSharingEnabled(_ enabled: Bool) {
        lock.lock()
        defer { lock.unlock() }

        guard var profile = readProfile(creatingTokenIfMissing: true) else {
            return
        }
        profile.isSharingLocation = enabled
        writeProfile(profile)
    }

    func getOrCreateWriteToken() -> String {
        lock.lock()
        defer { lock.unlock() }
        return readOrCreateWriteToken()
    }

    func getDeviceId() -> String {
        lock.lock()
        defer { lock.unlock() }

        if let raw = readString(for: Self.deviceIdKey) {
            let sanitized = PayloadValidator.sanitizeDeviceId(raw)
            if !sanitized.isEmpty {
                return sanitized
            }
        }
        let created = UUID().uuidString
            .replacingOccurrences(of: "-", with: "")
            .lowercased(with: Self.enUSPOSIX)
        writeString(created, for: Self.deviceIdKey)
        return created
    }

    func isDeviceIdSynced(_ deviceId: String) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return !deviceId.isEmpty && readString(for: Self.syncedDeviceIdKey) == deviceId
    }

    func setDeviceIdSynced(_ deviceId: String) {
        lock.lock()
        defer { lock.unlock() }
        if deviceId.isEmpty {
            _ = storage.delete(Self.syncedDeviceIdKey)
        } else {
            writeString(deviceId, for: Self.syncedDeviceIdKey)
        }
    }

    func loadAuthSession() -> StoredAuthSession? {
        lock.lock()
        defer { lock.unlock() }
        guard let data = storage.get(Self.authSessionKey),
              let session = try? decoder.decode(StoredAuthSession.self, from: data)
        else {
            return nil
        }
        return session
    }

    func saveAuthSession(_ session: StoredAuthSession) {
        lock.lock()
        defer { lock.unlock() }
        guard let data = try? encoder.encode(session) else {
            return
        }
        _ = storage.set(data, for: Self.authSessionKey)
    }

    func isNotificationsPrompted() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return readBool(for: Self.notificationsPromptedKey)
    }

    func setNotificationsPrompted(_ done: Bool) {
        lock.lock()
        defer { lock.unlock() }
        writeBool(done, for: Self.notificationsPromptedKey)
    }

    func isLowPowerAcknowledged() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return readBool(for: Self.lowPowerAcknowledgedKey)
    }

    func setLowPowerAcknowledged(_ done: Bool) {
        lock.lock()
        defer { lock.unlock() }
        writeBool(done, for: Self.lowPowerAcknowledgedKey)
    }

    /// Clears profile, write token, synced device flag, and setup checklist flags ONLY.
    /// Preserves `authSession`, `deviceId`, and `PinStore` entries across Sign Out.
    func clear() {
        lock.lock()
        defer { lock.unlock() }
        _ = storage.delete(Self.profileKey)
        _ = storage.delete(Self.writeTokenKey)
        _ = storage.delete(Self.syncedDeviceIdKey)
        _ = storage.delete(Self.notificationsPromptedKey)
        _ = storage.delete(Self.lowPowerAcknowledgedKey)
    }

    private func readProfile(creatingTokenIfMissing: Bool) -> UserProfile? {
        guard let data = storage.get(Self.profileKey),
              var profile = try? decoder.decode(UserProfile.self, from: data),
              !profile.snapUserId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        else {
            return nil
        }
        profile.snapUserId = PayloadValidator.sanitizeKey(profile.snapUserId)

        if let storedToken = readString(for: Self.writeTokenKey), Self.isValidWriteToken(storedToken) {
            profile.writeToken = storedToken
        } else if Self.isValidWriteToken(profile.writeToken) {
            if creatingTokenIfMissing {
                writeString(profile.writeToken, for: Self.writeTokenKey)
            }
        } else if creatingTokenIfMissing {
            profile.writeToken = readOrCreateWriteToken()
        }
        return profile
    }

    private func writeProfile(_ profile: UserProfile) {
        guard let data = try? encoder.encode(profile) else {
            return
        }
        _ = storage.set(data, for: Self.profileKey)
    }

    private func readOrCreateWriteToken() -> String {
        if let existing = readString(for: Self.writeTokenKey), Self.isValidWriteToken(existing) {
            return existing
        }
        let created = PayloadValidator.generateWriteToken()
        writeString(created, for: Self.writeTokenKey)
        return created
    }

    private func readString(for key: String) -> String? {
        guard let data = storage.get(key) else {
            return nil
        }
        return String(data: data, encoding: .utf8)
    }

    private func writeString(_ value: String, for key: String) {
        _ = storage.set(Data(value.utf8), for: key)
    }

    private func readBool(for key: String) -> Bool {
        readString(for: key) == "1"
    }

    private func writeBool(_ value: Bool, for key: String) {
        writeString(value ? "1" : "0", for: key)
    }

    private static func isValidWriteToken(_ token: String) -> Bool {
        validWriteTokenRange.contains(token.count)
    }
}
