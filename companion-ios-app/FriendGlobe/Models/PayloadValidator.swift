import CryptoKit
import Foundation
import Security

enum PayloadValidator {
    static let defaultDisplayName = "Friend"
    static let defaultEmoji = "😎"
    static let defaultVehiclePref = "auto"
    static let maxKeyLength = 128
    static let maxDisplayNameLength = 64
    static let maxEmojiUTF16Length = 16
    static let maxVehiclePrefLength = 16
    static let maxPhotoDataLength = 24_000
    static let maxDeviceIdLength = 64
    static let maxBtNameLength = 24
    static let rejectedEmulatorDeviceId = "9774d56d682e549c"

    private static let enUSPOSIX = Locale(identifier: "en_US_POSIX")
    private static let forbiddenKeyScalars = CharacterSet(charactersIn: ".#$[]=")
    private static let hexDigits: [Character] = Array("0123456789abcdef")

    /// Generates a 36-character lowercase hex token from 18 cryptographically random bytes.
    static func generateWriteToken() -> String {
        var bytes = [UInt8](repeating: 0, count: 18)
        let status = bytes.withUnsafeMutableBytes { buffer -> OSStatus in
            guard let baseAddress = buffer.baseAddress else { return errSecAllocate }
            return SecRandomCopyBytes(kSecRandomDefault, buffer.count, baseAddress)
        }
        if status != errSecSuccess {
            var rng = SystemRandomNumberGenerator()
            for index in bytes.indices {
                bytes[index] = UInt8.random(in: .min ... .max, using: &rng)
            }
        }
        return hexString(bytes)
    }

    /// Converts any raw ID into a safe single-segment Firebase RTDB key.
    static func sanitizeKey(_ rawId: String) -> String {
        let normalized = rawId
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_")
        let cleaned = normalized.unicodeScalars.filter { !forbiddenKeyScalars.contains($0) }
        let result = String(String(String.UnicodeScalarView(cleaned)).prefix(maxKeyLength))
        return result.isEmpty ? "user" : result
    }

    static func initials(_ name: String) -> String {
        let parts = name
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .components(separatedBy: .whitespacesAndNewlines)
            .filter { !$0.isEmpty }
        guard let first = parts.first else { return "FG" }
        if parts.count == 1 {
            return String(first.prefix(2)).uppercased(with: enUSPOSIX)
        }
        return (String(first.prefix(1)) + String(parts[1].prefix(1))).uppercased(with: enUSPOSIX)
    }

    /// Deterministic 32-char lowercase hex SHA-256 prefix matching Android's `"friendglobe:<id>"` digest.
    static func hashDeviceId(_ rawId: String) -> String {
        let clean = rawId
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased(with: enUSPOSIX)
        guard !clean.isEmpty, clean != rejectedEmulatorDeviceId else {
            return ""
        }
        let digest = SHA256.hash(data: Data("friendglobe:\(clean)".utf8))
        return hexString(digest.prefix(16))
    }

    /// Sanitizes an already-hashed or persisted deviceId for RTDB validation (`[a-z0-9_-]`, max 64 chars).
    static func sanitizeDeviceId(_ rawId: String) -> String {
        let clean = rawId
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased(with: enUSPOSIX)
        let allowed = clean.unicodeScalars.filter { scalar in
            let value = scalar.value
            return (0x61...0x7A).contains(value)
                || (0x30...0x39).contains(value)
                || value == 0x5F // '_'
                || value == 0x2D // '-'
        }
        return String(String(String.UnicodeScalarView(allowed)).prefix(maxDeviceIdLength))
    }

    /// Truncates a string to at most `maxUTF16Length` UTF-16 code units without splitting extended grapheme clusters.
    static func truncateUTF16(_ value: String, maxUTF16Length: Int) -> String {
        guard maxUTF16Length > 0, !value.isEmpty else { return "" }
        var result = ""
        var utf16Count = 0
        for character in value {
            let charUTF16Count = character.utf16.count
            if utf16Count + charUTF16Count > maxUTF16Length {
                break
            }
            result.append(character)
            utf16Count += charUTF16Count
        }
        return result
    }

    /// Preserves whole extended grapheme clusters up to Firebase's 16 UTF-16 code unit limit.
    static func sanitizeEmoji(_ emoji: String) -> String {
        let trimmed = emoji.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return defaultEmoji }
        let truncated = truncateUTF16(trimmed, maxUTF16Length: maxEmojiUTF16Length)
        return truncated.isEmpty ? defaultEmoji : truncated
    }

    /// Builds the strict `/friendRegistry/{uid}` payload (`$other: false`).
    static func buildRegistryDictionary(
        displayName: String,
        emoji: String,
        vehiclePref: String,
        writeToken: String,
        isSharingLocation: Bool,
        photoData: String = "",
        deviceId: String = "",
        updatedAt: Any = [".sv": "timestamp"]
    ) -> [String: Any] {
        let trimmedName = displayName.trimmingCharacters(in: .whitespacesAndNewlines)
        let truncatedName = truncateUTF16(trimmedName, maxUTF16Length: maxDisplayNameLength)
        let safeName = truncatedName.isEmpty ? defaultDisplayName : truncatedName

        let safeEmoji = sanitizeEmoji(emoji)

        let trimmedVehicle = vehiclePref
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased(with: enUSPOSIX)
        let truncatedVehicle = truncateUTF16(trimmedVehicle, maxUTF16Length: maxVehiclePrefLength)
        let safeVehicle = truncatedVehicle.isEmpty ? defaultVehiclePref : truncatedVehicle

        let trimmedPhoto = photoData.trimmingCharacters(in: .whitespacesAndNewlines)
        let safePhoto = (trimmedPhoto.hasPrefix("data:image/") && trimmedPhoto.utf16.count <= maxPhotoDataLength)
            ? trimmedPhoto
            : ""

        let safeDeviceId = sanitizeDeviceId(deviceId)

        var dict: [String: Any] = [
            "displayName": safeName,
            "emoji": safeEmoji,
            "vehiclePref": safeVehicle,
            "photoData": safePhoto,
            "writeToken": writeToken,
            "isSharingLocation": NSNumber(value: isSharingLocation),
            "updatedAt": updatedAt
        ]
        if !safeDeviceId.isEmpty {
            dict["deviceId"] = safeDeviceId
        }
        return dict
    }

    static func buildRegistryJSONData(
        displayName: String,
        emoji: String,
        vehiclePref: String,
        writeToken: String,
        isSharingLocation: Bool,
        photoData: String = "",
        deviceId: String = "",
        updatedAt: Any = [".sv": "timestamp"]
    ) throws -> Data {
        let dict = buildRegistryDictionary(
            displayName: displayName,
            emoji: emoji,
            vehiclePref: vehiclePref,
            writeToken: writeToken,
            isSharingLocation: isSharingLocation,
            photoData: photoData,
            deviceId: deviceId,
            updatedAt: updatedAt
        )
        return try JSONSerialization.data(withJSONObject: dict, options: [])
    }

    /// Builds the flat `/owntracks/{uid}/{writeToken}` location ping with epoch-millisecond `tst`.
    /// Note: Android's legacy helper named its parameter `timestampSec`; iOS emits epoch ms
    /// (`>= 10_000_000_000`) so sub-second `/syncRequests` replies satisfy TV freshness checks.
    static func buildLocationPingDictionary(
        displayName: String,
        lat: Double,
        lng: Double,
        speedKmh: Double,
        bearingDeg: Double,
        accuracyM: Int,
        batteryPct: Int,
        btConnected: Bool? = nil,
        btName: String = "",
        charging: Bool? = nil,
        wifiConnected: Bool? = nil,
        cellConnected: Bool? = nil,
        gpsEnabled: Bool? = nil,
        timestampMs: Int64
    ) -> [String: Any] {
        let safeLat = lat.isFinite ? min(max(lat, -90.0), 90.0) : 0.0
        let safeLng = lng.isFinite ? min(max(lng, -180.0), 180.0) : 0.0
        let clampedSpeed = speedKmh.isFinite ? min(max(speedKmh, 0.0), 250.0) : 0.0
        let safeVel = Int(clampedSpeed)

        let safeCog: Int
        if bearingDeg.isFinite {
            let wrapped = (bearingDeg.truncatingRemainder(dividingBy: 360.0) + 360.0)
                .truncatingRemainder(dividingBy: 360.0)
            let truncated = Int(wrapped)
            safeCog = truncated >= 360 ? 0 : max(0, truncated)
        } else {
            safeCog = 0
        }

        let safeAcc = max(0, accuracyM)

        var dict: [String: Any] = [
            "_type": "location",
            "platform": "ios",
            "lat": safeLat,
            "lon": safeLng,
            "tst": timestampMs,
            "vel": safeVel,
            "cog": safeCog,
            "acc": safeAcc,
            "tid": initials(displayName)
        ]
        if (0...100).contains(batteryPct) {
            dict["batt"] = batteryPct
        }
        if let btConnected {
            dict["bt"] = NSNumber(value: btConnected)
            let cleanBtName = truncateUTF16(
                btName.trimmingCharacters(in: .whitespacesAndNewlines),
                maxUTF16Length: maxBtNameLength
            )
            if !cleanBtName.isEmpty {
                dict["btName"] = cleanBtName
            }
        }
        if let charging {
            dict["chg"] = NSNumber(value: charging)
        }
        if let wifiConnected {
            dict["wifi"] = NSNumber(value: wifiConnected)
        }
        if let cellConnected {
            dict["cell"] = NSNumber(value: cellConnected)
        }
        if let gpsEnabled {
            dict["gps"] = NSNumber(value: gpsEnabled)
        }
        return dict
    }

    static func buildLocationPingJSONData(
        displayName: String,
        lat: Double,
        lng: Double,
        speedKmh: Double,
        bearingDeg: Double,
        accuracyM: Int,
        batteryPct: Int,
        btConnected: Bool? = nil,
        btName: String = "",
        charging: Bool? = nil,
        wifiConnected: Bool? = nil,
        cellConnected: Bool? = nil,
        gpsEnabled: Bool? = nil,
        timestampMs: Int64
    ) throws -> Data {
        let dict = buildLocationPingDictionary(
            displayName: displayName,
            lat: lat,
            lng: lng,
            speedKmh: speedKmh,
            bearingDeg: bearingDeg,
            accuracyM: accuracyM,
            batteryPct: batteryPct,
            btConnected: btConnected,
            btName: btName,
            charging: charging,
            wifiConnected: wifiConnected,
            cellConnected: cellConnected,
            gpsEnabled: gpsEnabled,
            timestampMs: timestampMs
        )
        return try JSONSerialization.data(withJSONObject: dict, options: [])
    }

    private static func hexString<S: Sequence>(_ bytes: S) -> String where S.Element == UInt8 {
        var output = String()
        output.reserveCapacity(36)
        for byte in bytes {
            output.append(hexDigits[Int(byte >> 4)])
            output.append(hexDigits[Int(byte & 0x0F)])
        }
        return output
    }
}
