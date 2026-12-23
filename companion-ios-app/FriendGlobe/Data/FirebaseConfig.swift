import Foundation

struct FirebaseConfig: Equatable, Sendable {
    let apiKey: String
    let databaseURL: String
    let projectId: String

    var isConfigured: Bool {
        guard !apiKey.isEmpty, !databaseURL.isEmpty, !projectId.isEmpty else {
            return false
        }
        guard let components = URLComponents(string: databaseURL),
              components.scheme?.lowercased() == "https",
              let host = components.host,
              !host.isEmpty else {
            return false
        }
        return true
    }

    static func load(bundle: Bundle = .main) -> FirebaseConfig {
        let plistSources = ["GoogleService-Info", "FirebaseConfig"]
        for name in plistSources {
            if let dict = loadPlist(named: name, bundle: bundle) {
                let candidate = makeConfig(
                    apiKey: dict["API_KEY"],
                    databaseURL: dict["DATABASE_URL"],
                    projectId: dict["PROJECT_ID"]
                )
                if candidate.isConfigured {
                    return candidate
                }
            }
        }

        if let info = bundle.infoDictionary {
            let candidate = makeConfig(
                apiKey: info["FIREBASE_API_KEY"],
                databaseURL: info["FIREBASE_DATABASE_URL"],
                projectId: info["FIREBASE_PROJECT_ID"]
            )
            if candidate.isConfigured {
                return candidate
            }
        }

        return FirebaseConfig(apiKey: "", databaseURL: "", projectId: "")
    }

    private static func loadPlist(named name: String, bundle: Bundle) -> [String: Any]? {
        guard let url = bundle.url(forResource: name, withExtension: "plist"),
              let data = try? Data(contentsOf: url),
              let plist = try? PropertyListSerialization.propertyList(from: data, options: [], format: nil),
              let dict = plist as? [String: Any] else {
            return nil
        }
        return dict
    }

    private static func makeConfig(apiKey: Any?, databaseURL: Any?, projectId: Any?) -> FirebaseConfig {
        let cleanKey = sanitize(apiKey)
        var cleanURL = sanitize(databaseURL)
        while cleanURL.hasSuffix("/") {
            cleanURL.removeLast()
        }
        let cleanProject = sanitize(projectId)
        return FirebaseConfig(apiKey: cleanKey, databaseURL: cleanURL, projectId: cleanProject)
    }

    private static func sanitize(_ raw: Any?) -> String {
        guard let value = raw as? String else { return "" }
        let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "" }
        if trimmed.contains("$(") || trimmed.contains("${") {
            return ""
        }
        if trimmed.uppercased().contains("<YOUR_") {
            return ""
        }
        if trimmed.hasPrefix("<") && trimmed.hasSuffix(">") {
            return ""
        }
        return trimmed
    }
}
