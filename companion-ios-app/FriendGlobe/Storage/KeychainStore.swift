import Foundation
import Security

protocol SecureStorage {
    func get(_ key: String) -> Data?
    func set(_ data: Data, for key: String) -> Bool
    func delete(_ key: String) -> Bool
}

/// Keychain-backed storage excluded from iCloud backups and readable after first unlock
/// so background location relaunches can access credentials and profile state.
final class KeychainStore: SecureStorage {
    static let defaultService = "com.gathin.friendglobe"

    private let service: String
    private let lock = NSLock()

    init(service: String = KeychainStore.defaultService) {
        self.service = service
    }

    func get(_ key: String) -> Data? {
        lock.lock()
        defer { lock.unlock() }

        var query = baseQuery(for: key)
        query[kSecReturnData as String] = true
        query[kSecMatchLimit as String] = kSecMatchLimitOne

        var result: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &result)
        guard status == errSecSuccess else {
            return nil
        }
        return result as? Data
    }

    func set(_ data: Data, for key: String) -> Bool {
        lock.lock()
        defer { lock.unlock() }

        let query = baseQuery(for: key)
        let attributes: [String: Any] = [
            kSecValueData as String: data,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        ]

        let updateStatus = SecItemUpdate(query as CFDictionary, attributes as CFDictionary)
        if updateStatus == errSecSuccess {
            return true
        }
        guard updateStatus == errSecItemNotFound else {
            return false
        }

        var addQuery = query
        addQuery[kSecValueData as String] = data
        addQuery[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly

        let addStatus = SecItemAdd(addQuery as CFDictionary, nil)
        if addStatus == errSecSuccess {
            return true
        }
        if addStatus == errSecDuplicateItem {
            // Handle concurrent cross-instance insertion without deleting existing data.
            return SecItemUpdate(query as CFDictionary, attributes as CFDictionary) == errSecSuccess
        }
        return false
    }

    func delete(_ key: String) -> Bool {
        lock.lock()
        defer { lock.unlock() }

        let status = SecItemDelete(baseQuery(for: key) as CFDictionary)
        return status == errSecSuccess || status == errSecItemNotFound
    }

    private func baseQuery(for key: String) -> [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key
        ]
    }
}
