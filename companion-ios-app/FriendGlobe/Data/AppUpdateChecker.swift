import CoreFoundation
import Foundation

struct UpdateInfo: Equatable, Codable, Sendable {
    let versionCode: Int
    let versionName: String
    let apkUrl: String
    let sha256: String
    let notes: String
}

enum AppUpdateError: Error, Equatable, Sendable {
    case invalidURL
    case invalidResponse
    case httpError(statusCode: Int)
}

/// Read-only version check against Firebase Hosting (`/app/ios-version.json`).
/// Never downloads or installs binaries on iOS.
enum AppUpdateChecker {
    /// Dedicated iOS metadata URL so Android APK bumps never trigger false iOS update banners.
    static let versionURL = "https://saud-friend-globe-888.web.app/app/ios-version.json"

    private static let enUSPOSIX = Locale(identifier: "en_US_POSIX")
    private static let requestTimeoutSec: TimeInterval = 30

    static func parseVersionJSON(_ data: Data) -> UpdateInfo? {
        guard let object = (try? JSONSerialization.jsonObject(with: data, options: [])) as? [String: Any] else {
            return nil
        }
        guard let versionCode = parsePositiveInt(object["versionCode"]) else {
            return nil
        }
        guard let rawName = object["versionName"] as? String else {
            return nil
        }
        let versionName = rawName.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !versionName.isEmpty else {
            return nil
        }
        guard let rawURL = object["apkUrl"] as? String else {
            return nil
        }
        let apkUrl = rawURL.trimmingCharacters(in: .whitespacesAndNewlines)
        guard isValidHTTPSURL(apkUrl) else {
            return nil
        }

        let sha256 = (object["sha256"] as? String)?
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased(with: enUSPOSIX) ?? ""
        let notes = (object["notes"] as? String)?
            .trimmingCharacters(in: .whitespacesAndNewlines) ?? ""

        return UpdateInfo(
            versionCode: versionCode,
            versionName: versionName,
            apkUrl: apkUrl,
            sha256: sha256,
            notes: notes
        )
    }

    static func isUpdateAvailable(remote: UpdateInfo, localBuildNumber: Int) -> Bool {
        remote.versionCode > localBuildNumber
    }

    static func localVersionName(bundle: Bundle = .main) -> String {
        if let raw = bundle.infoDictionary?["CFBundleShortVersionString"] as? String {
            let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty {
                return trimmed
            }
        }
        return "0.0.0"
    }

    static func localBuildNumber(bundle: Bundle = .main) -> Int {
        guard let raw = bundle.infoDictionary?["CFBundleVersion"] else {
            return 0
        }
        if let stringValue = raw as? String,
           let parsed = Int(stringValue.trimmingCharacters(in: .whitespacesAndNewlines)) {
            return max(0, parsed)
        }
        if let number = raw as? NSNumber,
           CFGetTypeID(number) != CFBooleanGetTypeID() {
            return max(0, number.intValue)
        }
        return 0
    }

    static func fetchLatest(
        session: URLSession = .shared,
        bundle: Bundle = .main,
        nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)
    ) async throws -> UpdateInfo? {
        guard var components = URLComponents(string: versionURL) else {
            throw AppUpdateError.invalidURL
        }
        components.queryItems = [URLQueryItem(name: "t", value: String(nowMs))]
        guard let url = components.url else {
            throw AppUpdateError.invalidURL
        }

        var request = URLRequest(url: url)
        request.httpMethod = "GET"
        request.cachePolicy = .reloadIgnoringLocalCacheData
        request.timeoutInterval = requestTimeoutSec

        let (data, response) = try await session.data(for: request)
        guard let http = response as? HTTPURLResponse else {
            throw AppUpdateError.invalidResponse
        }
        guard (200...299).contains(http.statusCode) else {
            throw AppUpdateError.httpError(statusCode: http.statusCode)
        }

        guard let remote = parseVersionJSON(data) else {
            return nil
        }
        let localBuild = localBuildNumber(bundle: bundle)
        return isUpdateAvailable(remote: remote, localBuildNumber: localBuild) ? remote : nil
    }

    private static func parsePositiveInt(_ raw: Any?) -> Int? {
        guard let number = raw as? NSNumber,
              CFGetTypeID(number) != CFBooleanGetTypeID() else {
            return nil
        }
        if CFNumberIsFloatType(number) {
            let value = number.doubleValue
            guard value.isFinite,
                  value >= 1,
                  value < Double(Int.max),
                  value.rounded(.towardZero) == value else {
                return nil
            }
            return Int(value)
        }
        let value = number.int64Value
        guard value > 0, value <= Int64(Int.max) else {
            return nil
        }
        return Int(value)
    }

    private static func isValidHTTPSURL(_ raw: String) -> Bool {
        guard raw.lowercased(with: enUSPOSIX).hasPrefix("https://"),
              let components = URLComponents(string: raw),
              components.scheme?.lowercased(with: enUSPOSIX) == "https",
              let host = components.host,
              !host.isEmpty else {
            return false
        }
        return true
    }
}
