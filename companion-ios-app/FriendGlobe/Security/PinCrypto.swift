import CommonCrypto
import Foundation
import Security

struct HashedSecret: Codable, Equatable, Sendable {
    let hashBase64: String
    let saltBase64: String
    let iterations: Int
    let algorithm: String
}

/// PBKDF2-HMAC-SHA256 hashing and verification helpers for app PINs and recovery codes.
enum PinCrypto {
    static let algorithm = "PBKDF2WithHmacSHA256"
    static let defaultIterations = 120_000
    static let saltBytes = 16
    static let keyLengthBits = 256
    static let keyLengthBytes = keyLengthBits / 8
    static let recoveryCodeLength = 12
    /// 32-character unambiguous alphabet (omits I, O, 0, 1). Power-of-two size eliminates modulo bias.
    static let recoveryAlphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    private static let recoveryAlphabetChars = Array(recoveryAlphabet)
    private static let enUSPOSIX = Locale(identifier: "en_US_POSIX")

    /// Accepts 4 to 6 ASCII digits (`'0'...'9'`) only, rejecting Unicode digit scripts.
    static func isValidPin(_ pin: String) -> Bool {
        guard (4...6).contains(pin.count), pin.count == pin.utf8.count else {
            return false
        }
        return pin.utf8.allSatisfy { $0 >= 0x30 && $0 <= 0x39 }
    }

    static func generateSalt(bytes: Int = saltBytes) -> Data {
        precondition(bytes > 0, "Salt length must be positive")
        return randomBytes(count: bytes)
    }

    static func hashSecret(_ secret: String, iterations: Int = defaultIterations) -> HashedSecret {
        precondition(iterations > 0, "Iterations must be positive")
        let salt = generateSalt()
        guard var derived = deriveKey(secret: secret, salt: salt, iterations: iterations, keyLength: keyLengthBytes) else {
            preconditionFailure("CCKeyDerivationPBKDF failed")
        }
        defer {
            if !derived.isEmpty {
                derived.resetBytes(in: 0..<derived.count)
            }
        }
        return HashedSecret(
            hashBase64: derived.base64EncodedString(),
            saltBase64: salt.base64EncodedString(),
            iterations: iterations,
            algorithm: algorithm
        )
    }

    static func verifySecret(_ secret: String, stored: HashedSecret) -> Bool {
        guard !secret.isEmpty,
              !stored.hashBase64.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              !stored.saltBase64.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty,
              stored.algorithm == algorithm,
              stored.iterations > 0,
              let expectedHash = Data(base64Encoded: stored.hashBase64),
              let salt = Data(base64Encoded: stored.saltBase64),
              !expectedHash.isEmpty,
              !salt.isEmpty
        else {
            return false
        }

        guard var derived = deriveKey(
            secret: secret,
            salt: salt,
            iterations: stored.iterations,
            keyLength: keyLengthBytes
        ) else {
            return false
        }
        defer {
            if !derived.isEmpty {
                derived.resetBytes(in: 0..<derived.count)
            }
        }

        guard derived.count == expectedHash.count else {
            return false
        }

        var diff: UInt8 = 0
        for (lhs, rhs) in zip(derived, expectedHash) {
            diff |= lhs ^ rhs
        }
        return diff == 0
    }

    /// Generates a 12-character recovery code formatted as `XXXX-XXXX-XXXX`.
    static func generateRecoveryCode() -> String {
        let bytes = randomBytes(count: recoveryCodeLength)
        var output = String()
        output.reserveCapacity(recoveryCodeLength + 2)
        for index in 0..<recoveryCodeLength {
            if index == 4 || index == 8 {
                output.append("-")
            }
            let charIndex = Int(bytes[index] & 0x1F)
            output.append(recoveryAlphabetChars[charIndex])
        }
        return output
    }

    static func normalizeRecoveryCode(_ raw: String) -> String {
        let filtered = raw.unicodeScalars.filter { scalar in
            scalar != "-" && !CharacterSet.whitespacesAndNewlines.contains(scalar)
        }
        return String(String.UnicodeScalarView(filtered)).uppercased(with: enUSPOSIX)
    }

    static func hashRecoveryCode(_ code: String, iterations: Int = defaultIterations) -> HashedSecret {
        hashSecret(normalizeRecoveryCode(code), iterations: iterations)
    }

    static func verifyRecoveryCode(_ rawCode: String, stored: HashedSecret) -> Bool {
        let normalized = normalizeRecoveryCode(rawCode)
        guard normalized.count == recoveryCodeLength else {
            return false
        }
        return verifySecret(normalized, stored: stored)
    }

    private static func randomBytes(count: Int) -> Data {
        var data = Data(count: count)
        let status = data.withUnsafeMutableBytes { buffer -> OSStatus in
            guard let baseAddress = buffer.baseAddress else {
                return errSecAllocate
            }
            return SecRandomCopyBytes(kSecRandomDefault, buffer.count, baseAddress)
        }
        guard status == errSecSuccess else {
            preconditionFailure("SecRandomCopyBytes failed with OSStatus \(status)")
        }
        return data
    }

    private static func deriveKey(
        secret: String,
        salt: Data,
        iterations: Int,
        keyLength: Int
    ) -> Data? {
        guard !salt.isEmpty,
              keyLength > 0,
              iterations > 0,
              let rounds = UInt32(exactly: iterations)
        else {
            return nil
        }

        var secretData = Data(secret.utf8)
        defer {
            if !secretData.isEmpty {
                secretData.resetBytes(in: 0..<secretData.count)
            }
        }

        var derived = Data(count: keyLength)
        let status: Int32 = secretData.withUnsafeBytes { secretBuffer in
            let passwordPtr = secretBuffer.bindMemory(to: Int8.self).baseAddress
            return salt.withUnsafeBytes { saltBuffer in
                guard let saltPtr = saltBuffer.bindMemory(to: UInt8.self).baseAddress else {
                    return Int32(kCCParamError)
                }
                return derived.withUnsafeMutableBytes { derivedBuffer in
                    guard let derivedPtr = derivedBuffer.bindMemory(to: UInt8.self).baseAddress else {
                        return Int32(kCCParamError)
                    }
                    return CCKeyDerivationPBKDF(
                        CCPBKDFAlgorithm(kCCPBKDF2),
                        passwordPtr,
                        secretBuffer.count,
                        saltPtr,
                        saltBuffer.count,
                        CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA256),
                        rounds,
                        derivedPtr,
                        derivedBuffer.count
                    )
                }
            }
        }

        guard status == Int32(kCCSuccess) else {
            if !derived.isEmpty {
                derived.resetBytes(in: 0..<derived.count)
            }
            return nil
        }
        return derived
    }
}
