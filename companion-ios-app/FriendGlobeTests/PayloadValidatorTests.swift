import CoreFoundation
import XCTest
@testable import FriendGlobe

final class PayloadValidatorTests: XCTestCase {

    func testSanitizeKeyRemovesFirebasePathDelimitersAndCapsLength() {
        let raw = "  CAESIGk+DOKo8Wcxhl+oAwPI7QUH/2A2d0oHL9fRQsN09q0e=.#$[]  "
        XCTAssertEqual(
            PayloadValidator.sanitizeKey(raw),
            "CAESIGk-DOKo8Wcxhl-oAwPI7QUH_2A2d0oHL9fRQsN09q0e"
        )
        XCTAssertEqual(PayloadValidator.sanitizeKey("  .#$[]=  "), "user")
        XCTAssertEqual(PayloadValidator.sanitizeKey(""), "user")

        let overlong = String(repeating: "a", count: 200)
        XCTAssertEqual(PayloadValidator.sanitizeKey(overlong).count, 128)
    }

    func testInitialsCoversEmptySingleWordAndMultiWordNames() {
        XCTAssertEqual(PayloadValidator.initials(""), "FG")
        XCTAssertEqual(PayloadValidator.initials("   \t\n  "), "FG")
        XCTAssertEqual(PayloadValidator.initials("a"), "A")
        XCTAssertEqual(PayloadValidator.initials("saud"), "SA")
        XCTAssertEqual(PayloadValidator.initials("  saud   khan  "), "SK")
        XCTAssertEqual(PayloadValidator.initials("saud\tmohd\nkhan"), "SM")
    }

    func testGenerateWriteTokenProducesUnique36CharLowercaseHex() {
        let hexSet = CharacterSet(charactersIn: "0123456789abcdef")
        var seen = Set<String>()
        for _ in 0..<20 {
            let token = PayloadValidator.generateWriteToken()
            XCTAssertEqual(token.count, 36)
            XCTAssertTrue(token.unicodeScalars.allSatisfy { hexSet.contains($0) })
            XCTAssertTrue(seen.insert(token).inserted, "Expected unique write tokens")
        }
    }

    func testHashDeviceIdMatchesAndroidSHA256VectorAndRejectsEmulatorId() {
        let expected = "257ad17193fff45727b9a3d86b706521"
        XCTAssertEqual(PayloadValidator.hashDeviceId("A1B2C3D4E5F60708"), expected)
        XCTAssertEqual(PayloadValidator.hashDeviceId("  a1b2c3d4e5f60708\n"), expected)
        XCTAssertEqual(PayloadValidator.hashDeviceId("hello-ios"), "a75c10ddafe1208ef695b0d47cc723e9")
        XCTAssertEqual(PayloadValidator.hashDeviceId(""), "")
        XCTAssertEqual(PayloadValidator.hashDeviceId("   "), "")
        XCTAssertEqual(PayloadValidator.hashDeviceId("9774d56d682e549c"), "")
        XCTAssertEqual(PayloadValidator.hashDeviceId("  9774D56D682E549C "), "")
    }

    func testSanitizeDeviceIdLowercasesFiltersAndCapsAt64() {
        XCTAssertEqual(PayloadValidator.sanitizeDeviceId("  AB-12_cd!@#é  "), "ab-12_cd")
        let overlong = String(repeating: "Z", count: 80)
        XCTAssertEqual(PayloadValidator.sanitizeDeviceId(overlong), String(repeating: "z", count: 64))
        XCTAssertEqual(PayloadValidator.sanitizeDeviceId("!!!"), "")
    }

    func testSanitizeEmojiEnforcesUTF16CapWithoutSplittingGraphemeClusters() {
        XCTAssertEqual(PayloadValidator.sanitizeEmoji(""), "😎")
        XCTAssertEqual(PayloadValidator.sanitizeEmoji("   \n  "), "😎")
        XCTAssertEqual(PayloadValidator.sanitizeEmoji("  🦁  "), "🦁")

        // Family ZWJ emoji: 11 UTF-16 code units (fits within 16).
        let family = "\u{1F469}\u{200D}\u{1F469}\u{200D}\u{1F467}\u{200D}\u{1F466}"
        XCTAssertEqual(family.utf16.count, 11)
        XCTAssertEqual(PayloadValidator.sanitizeEmoji(family), family)

        // Two family emojis: 22 UTF-16 code units -> keeps only the first intact cluster.
        XCTAssertEqual(PayloadValidator.sanitizeEmoji(family + family), family)

        // Kiss ZWJ with skin tones: 15 UTF-16 code units (fits within 16).
        let kissSkin = "\u{1F469}\u{1F3FD}\u{200D}\u{2764}\u{FE0F}\u{200D}\u{1F48B}\u{200D}\u{1F468}\u{1F3FE}"
        XCTAssertEqual(kissSkin.utf16.count, 15)
        XCTAssertEqual(PayloadValidator.sanitizeEmoji(kissSkin), kissSkin)

        // Family ZWJ with skin tones: 19 UTF-16 code units (> 16) -> falls back cleanly to sunglasses.
        let familySkin = "\u{1F469}\u{1F3FB}\u{200D}\u{1F469}\u{1F3FC}\u{200D}\u{1F467}\u{1F3FD}\u{200D}\u{1F466}\u{1F3FE}"
        XCTAssertEqual(familySkin.utf16.count, 19)
        XCTAssertEqual(PayloadValidator.sanitizeEmoji(familySkin), "😎")

        // Leading short emoji followed by >16 UTF-16 cluster keeps only the short emoji.
        XCTAssertEqual(PayloadValidator.sanitizeEmoji("😎" + familySkin), "😎")
    }

    func testTruncateUTF16PreservesGraphemeClustersWithinCap() {
        XCTAssertEqual(PayloadValidator.truncateUTF16("hello", maxUTF16Length: 0), "")
        XCTAssertEqual(PayloadValidator.truncateUTF16("hello", maxUTF16Length: -4), "")
        XCTAssertEqual(PayloadValidator.truncateUTF16("", maxUTF16Length: 10), "")

        // 40 grinning faces = 80 UTF-16 code units -> truncates to 32 faces (64 UTF-16).
        let emojiName = String(repeating: "😀", count: 40)
        let truncatedName = PayloadValidator.truncateUTF16(emojiName, maxUTF16Length: PayloadValidator.maxDisplayNameLength)
        XCTAssertEqual(truncatedName.utf16.count, PayloadValidator.maxDisplayNameLength)
        XCTAssertEqual(truncatedName.count, 32)
        XCTAssertEqual(truncatedName, String(repeating: "😀", count: 32))

        // Odd UTF-16 boundary must not split a 2-unit surrogate pair.
        XCTAssertEqual(PayloadValidator.truncateUTF16("A😀B", maxUTF16Length: 2), "A")
        XCTAssertEqual(PayloadValidator.truncateUTF16("A😀B", maxUTF16Length: 3), "A😀")

        // Family ZWJ emoji is 11 UTF-16 units; btName cap (24) keeps "A" + two whole clusters (23 UTF-16).
        let family = "\u{1F469}\u{200D}\u{1F469}\u{200D}\u{1F467}\u{200D}\u{1F466}"
        let btInput = "A" + family + family + family
        let truncatedBt = PayloadValidator.truncateUTF16(btInput, maxUTF16Length: PayloadValidator.maxBtNameLength)
        XCTAssertEqual(truncatedBt, "A" + family + family)
        XCTAssertLessThanOrEqual(truncatedBt.utf16.count, PayloadValidator.maxBtNameLength)

        let token = PayloadValidator.generateWriteToken()
        let registry = PayloadValidator.buildRegistryDictionary(
            displayName: "X" + String(repeating: family, count: 7),
            emoji: "😎",
            vehiclePref: String(repeating: "😀", count: 12),
            writeToken: token,
            isSharingLocation: true
        )
        let safeDisplayName = registry["displayName"] as? String ?? ""
        XCTAssertLessThanOrEqual(safeDisplayName.utf16.count, PayloadValidator.maxDisplayNameLength)
        XCTAssertEqual(safeDisplayName, "X" + String(repeating: family, count: 5))
        let safeVehicle = registry["vehiclePref"] as? String ?? ""
        XCTAssertLessThanOrEqual(safeVehicle.utf16.count, PayloadValidator.maxVehiclePrefLength)
        XCTAssertEqual(safeVehicle, String(repeating: "😀", count: 8))

        let ping = PayloadValidator.buildLocationPingDictionary(
            displayName: "Saud",
            lat: 26.86,
            lng: 80.90,
            speedKmh: 0,
            bearingDeg: 0,
            accuracyM: 5,
            batteryPct: 80,
            btConnected: true,
            btName: btInput,
            timestampMs: 1_797_875_238_456
        )
        let safeBt = ping["btName"] as? String ?? ""
        XCTAssertEqual(safeBt, "A" + family + family)
        XCTAssertLessThanOrEqual(safeBt.utf16.count, PayloadValidator.maxBtNameLength)
    }

    func testRegistryDictionaryExactKeysAndPhotoValidation() {
        let token = PayloadValidator.generateWriteToken()
        let baseKeys: Set<String> = [
            "displayName",
            "emoji",
            "vehiclePref",
            "photoData",
            "writeToken",
            "isSharingLocation",
            "updatedAt"
        ]

        let withoutDevice = PayloadValidator.buildRegistryDictionary(
            displayName: "   ",
            emoji: "",
            vehiclePref: "  BIKE  ",
            writeToken: token,
            isSharingLocation: true,
            photoData: "https://example.com/avatar.jpg",
            deviceId: "   !!!"
        )
        XCTAssertEqual(Set(withoutDevice.keys), baseKeys)
        XCTAssertEqual(withoutDevice["displayName"] as? String, "Friend")
        XCTAssertEqual(withoutDevice["emoji"] as? String, "😎")
        XCTAssertEqual(withoutDevice["vehiclePref"] as? String, "bike")
        XCTAssertEqual(withoutDevice["photoData"] as? String, "")
        XCTAssertEqual(withoutDevice["writeToken"] as? String, token)
        XCTAssertNil(withoutDevice["deviceId"])
        XCTAssertEqual(withoutDevice["updatedAt"] as? [String: String], [".sv": "timestamp"])

        let validPrefix = "data:image/jpeg;base64,"
        let exactLimitPhoto = validPrefix + String(repeating: "A", count: 24_000 - validPrefix.count)
        let overLimitPhoto = exactLimitPhoto + "A"
        let devHash = PayloadValidator.hashDeviceId("A1B2C3D4E5F60708")

        let withValidPhoto = PayloadValidator.buildRegistryDictionary(
            displayName: String(repeating: "N", count: 80),
            emoji: "🦁",
            vehiclePref: String(repeating: "C", count: 24),
            writeToken: token,
            isSharingLocation: false,
            photoData: exactLimitPhoto,
            deviceId: devHash
        )
        XCTAssertEqual(Set(withValidPhoto.keys), baseKeys.union(["deviceId"]))
        XCTAssertEqual((withValidPhoto["displayName"] as? String)?.count, 64)
        XCTAssertEqual((withValidPhoto["vehiclePref"] as? String)?.count, 16)
        XCTAssertEqual(withValidPhoto["photoData"] as? String, exactLimitPhoto)
        XCTAssertEqual(withValidPhoto["deviceId"] as? String, devHash)

        let withOverlongPhoto = PayloadValidator.buildRegistryDictionary(
            displayName: "Saud",
            emoji: "🦁",
            vehiclePref: "",
            writeToken: token,
            isSharingLocation: true,
            photoData: overLimitPhoto
        )
        XCTAssertEqual(withOverlongPhoto["vehiclePref"] as? String, "auto")
        XCTAssertEqual(withOverlongPhoto["photoData"] as? String, "")
    }

    func testLocationPingClampingOptionalFieldsAndEpochMs() {
        let nowMs: Int64 = 1_797_875_238_456
        XCTAssertGreaterThanOrEqual(nowMs, 10_000_000_000)

        let clamped = PayloadValidator.buildLocationPingDictionary(
            displayName: "Saud Khan",
            lat: 123.0,
            lng: -240.0,
            speedKmh: 999.9,
            bearingDeg: -1.0,
            accuracyM: -20,
            batteryPct: 101,
            btConnected: nil,
            btName: "AirPods Pro",
            charging: nil,
            wifiConnected: nil,
            cellConnected: nil,
            gpsEnabled: nil,
            timestampMs: nowMs
        )
        XCTAssertEqual(clamped["_type"] as? String, "location")
        XCTAssertEqual(clamped["platform"] as? String, "ios")
        XCTAssertEqual(clamped["tid"] as? String, "SK")
        XCTAssertEqual(clamped["lat"] as? Double ?? -1, 90.0, accuracy: 0.0001)
        XCTAssertEqual(clamped["lon"] as? Double ?? 1, -180.0, accuracy: 0.0001)
        XCTAssertNil(clamped["lng"])
        XCTAssertEqual(clamped["vel"] as? Int, 250)
        XCTAssertEqual(clamped["cog"] as? Int, 359)
        XCTAssertEqual(clamped["acc"] as? Int, 0)
        XCTAssertEqual((clamped["tst"] as? NSNumber)?.int64Value, nowMs)
        XCTAssertNil(clamped["batt"])
        XCTAssertNil(clamped["bt"])
        XCTAssertNil(clamped["btName"])
        XCTAssertNil(clamped["chg"])
        XCTAssertNil(clamped["wifi"])
        XCTAssertNil(clamped["cell"])
        XCTAssertNil(clamped["gps"])
        XCTAssertNil(clamped["ringer"])

        let nonFinite = PayloadValidator.buildLocationPingDictionary(
            displayName: "Ali",
            lat: .nan,
            lng: .infinity,
            speedKmh: -.infinity,
            bearingDeg: .nan,
            accuracyM: 12,
            batteryPct: -1,
            btConnected: true,
            btName: "   ",
            timestampMs: nowMs
        )
        XCTAssertEqual(nonFinite["lat"] as? Double, 0.0)
        XCTAssertEqual(nonFinite["lon"] as? Double, 0.0)
        XCTAssertEqual(nonFinite["vel"] as? Int, 0)
        XCTAssertEqual(nonFinite["cog"] as? Int, 0)
        XCTAssertNil(nonFinite["batt"])
        XCTAssertNil(nonFinite["btName"])

        let wrapCases: [(Double, Int)] = [
            (-360.0, 0),
            (360.0, 0),
            (725.9, 5),
            (-0.0001, 359),
            (-1e-16, 0)
        ]
        for (input, expectedCog) in wrapCases {
            let ping = PayloadValidator.buildLocationPingDictionary(
                displayName: "Test",
                lat: 26.86,
                lng: 80.90,
                speedKmh: 42.5,
                bearingDeg: input,
                accuracyM: 5,
                batteryPct: 0,
                btConnected: false,
                btName: "  123456789012345678901234567890  ",
                timestampMs: nowMs
            )
            XCTAssertEqual(ping["cog"] as? Int, expectedCog, "Bearing \(input) should wrap to \(expectedCog)")
            XCTAssertEqual(ping["batt"] as? Int, 0)
            XCTAssertEqual(ping["btName"] as? String, "123456789012345678901234")
        }
    }

    func testJSONRoundTripPreservesStrictCFBooleansAndEpochMs() throws {
        let token = PayloadValidator.generateWriteToken()
        let regData = try PayloadValidator.buildRegistryJSONData(
            displayName: "Saud Khan",
            emoji: "🦁",
            vehiclePref: "bike",
            writeToken: token,
            isSharingLocation: true
        )
        let regObject = try XCTUnwrap(
            JSONSerialization.jsonObject(with: regData, options: []) as? [String: Any]
        )
        assertIsJSONBoolean(regObject["isSharingLocation"], expected: true)
        XCTAssertEqual(regObject["updatedAt"] as? [String: String], [".sv": "timestamp"])

        let regFalseData = try PayloadValidator.buildRegistryJSONData(
            displayName: "Saud Khan",
            emoji: "🦁",
            vehiclePref: "bike",
            writeToken: token,
            isSharingLocation: false
        )
        let regFalseObject = try XCTUnwrap(
            JSONSerialization.jsonObject(with: regFalseData, options: []) as? [String: Any]
        )
        assertIsJSONBoolean(regFalseObject["isSharingLocation"], expected: false)

        let timestampMs: Int64 = 1_797_875_238_789
        let pingData = try PayloadValidator.buildLocationPingJSONData(
            displayName: "Saud Khan",
            lat: 26.86,
            lng: 80.90,
            speedKmh: 42.5,
            bearingDeg: 180.0,
            accuracyM: 12,
            batteryPct: 100,
            btConnected: true,
            btName: "OnePlus Buds",
            charging: false,
            wifiConnected: true,
            cellConnected: false,
            gpsEnabled: true,
            timestampMs: timestampMs
        )
        let pingObject = try XCTUnwrap(
            JSONSerialization.jsonObject(with: pingData, options: []) as? [String: Any]
        )

        assertIsJSONBoolean(pingObject["bt"], expected: true)
        assertIsJSONBoolean(pingObject["chg"], expected: false)
        assertIsJSONBoolean(pingObject["wifi"], expected: true)
        assertIsJSONBoolean(pingObject["cell"], expected: false)
        assertIsJSONBoolean(pingObject["gps"], expected: true)
        XCTAssertEqual(pingObject["btName"] as? String, "OnePlus Buds")
        XCTAssertEqual(pingObject["batt"] as? Int, 100)
        XCTAssertNil(pingObject["ringer"])

        let tstRaw = try XCTUnwrap(pingObject["tst"])
        XCTAssertEqual(CFGetTypeID(tstRaw as AnyObject), CFNumberGetTypeID())
        XCTAssertNotEqual(CFGetTypeID(tstRaw as AnyObject), CFBooleanGetTypeID())
        let parsedTst = (tstRaw as? NSNumber)?.int64Value ?? 0
        XCTAssertEqual(parsedTst, timestampMs)
        XCTAssertGreaterThanOrEqual(parsedTst, 10_000_000_000)
    }

    private func assertIsJSONBoolean(
        _ value: Any?,
        expected: Bool,
        file: StaticString = #filePath,
        line: UInt = #line
    ) {
        guard let value else {
            XCTFail("Expected JSON boolean (\(expected)), found nil", file: file, line: line)
            return
        }
        let typeID = CFGetTypeID(value as AnyObject)
        XCTAssertEqual(typeID, CFBooleanGetTypeID(), "Expected CFBoolean, not number/string", file: file, line: line)
        XCTAssertNotEqual(typeID, CFNumberGetTypeID(), "Boolean must not serialize as CFNumber", file: file, line: line)
        XCTAssertEqual(value as? Bool, expected, file: file, line: line)
    }
}
