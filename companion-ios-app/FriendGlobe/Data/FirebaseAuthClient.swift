import CoreFoundation
import Foundation

enum FirebaseError: Error, Equatable, Sendable, LocalizedError {
    case notConfigured
    case invalidURL
    case httpError(statusCode: Int, body: String)
    case invalidResponse
    case missingToken

    var errorDescription: String? {
        switch self {
        case .notConfigured:
            return "Firebase is not configured. Add GoogleService-Info.plist or FirebaseConfig.plist."
        case .invalidURL:
            return "Invalid Firebase endpoint URL."
        case .httpError(let statusCode, _):
            return "Firebase request failed (HTTP \(statusCode))."
        case .invalidResponse:
            return "Invalid response received from Firebase."
        case .missingToken:
            return "Missing Firebase authentication token."
        }
    }
}

/// Pure URLSession client for Firebase Anonymous Auth (`identitytoolkit` + `securetoken`).
actor FirebaseAuthClient {
    private static let signUpEndpoint = "https://identitytoolkit.googleapis.com/v1/accounts:signUp"
    private static let refreshEndpoint = "https://securetoken.googleapis.com/v1/token"
    private static let expirySafetyBufferSec: Int64 = 60
    private static let defaultExpiresInSec: Int64 = 3_600
    private static let requestTimeoutSec: TimeInterval = 20
    private static let formUnreserved = CharacterSet(
        charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
    )

    private let config: FirebaseConfig
    private let sessionStore: SessionStore
    private let session: URLSession
    private let nowEpochSec: () -> Int64
    private var inFlight: (id: UUID, task: Task<StoredAuthSession, Error>)?

    init(
        config: FirebaseConfig,
        sessionStore: SessionStore,
        session: URLSession = .shared,
        nowEpochSec: @escaping () -> Int64 = { Int64(Date().timeIntervalSince1970) }
    ) {
        self.config = config
        self.sessionStore = sessionStore
        self.session = session
        self.nowEpochSec = nowEpochSec
    }

    nonisolated var isConfigured: Bool {
        config.isConfigured
    }

    /// Returns a cached session when strictly more than 60s remain before expiry;
    /// otherwise refreshes via `securetoken.googleapis.com` or signs up anonymously.
    func ensureSession() async throws -> StoredAuthSession {
        try await resolveSession(forceRefresh: false)
    }

    func ensureAuthUid() async throws -> String {
        try await ensureSession().uid
    }

    func validIdToken(forceRefresh: Bool = false) async throws -> (uid: String, idToken: String) {
        let authSession = try await resolveSession(forceRefresh: forceRefresh)
        return (uid: authSession.uid, idToken: authSession.idToken)
    }

    private func resolveSession(forceRefresh: Bool) async throws -> StoredAuthSession {
        guard config.isConfigured else {
            throw FirebaseError.notConfigured
        }

        let cached = sessionStore.loadAuthSession()
        let now = nowEpochSec()
        if !forceRefresh,
           let cached,
           !cached.uid.isEmpty,
           !cached.idToken.isEmpty,
           cached.expiresAtEpochSec - Self.expirySafetyBufferSec > now {
            return cached
        }

        if let existing = inFlight {
            return try await existing.task.value
        }

        let id = UUID()
        let task = Task { [weak self] () throws -> StoredAuthSession in
            guard let self else { throw CancellationError() }
            return try await self.performRefreshOrSignUp(id: id, cached: cached)
        }
        inFlight = (id: id, task: task)
        return try await task.value
    }

    private func performRefreshOrSignUp(
        id: UUID,
        cached: StoredAuthSession?
    ) async throws -> StoredAuthSession {
        defer {
            if inFlight?.id == id {
                inFlight = nil
            }
        }

        let resolved: StoredAuthSession
        if let cached, !cached.refreshToken.isEmpty {
            do {
                resolved = try await refreshSession(
                    refreshToken: cached.refreshToken,
                    fallbackUid: cached.uid
                )
            } catch let FirebaseError.httpError(statusCode, _) where [400, 401, 403].contains(statusCode) {
                // Revoked/invalid refresh token -> recover by minting a fresh anonymous session.
                resolved = try await signUpAnonymously()
            }
        } else {
            resolved = try await signUpAnonymously()
        }

        sessionStore.saveAuthSession(resolved)
        return resolved
    }

    private func signUpAnonymously() async throws -> StoredAuthSession {
        let url = try makeEndpointURL(base: Self.signUpEndpoint)
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = Data("{\"returnSecureToken\":true}".utf8)
        request.timeoutInterval = Self.requestTimeoutSec

        let json = try await executeJSONRequest(request)
        guard let uid = Self.nonEmptyString(json["localId"]),
              let idToken = Self.nonEmptyString(json["idToken"]),
              let refreshToken = Self.nonEmptyString(json["refreshToken"]) else {
            throw FirebaseError.missingToken
        }
        let expiresIn = Self.parseExpiresIn(json["expiresIn"])
        return StoredAuthSession(
            uid: uid,
            idToken: idToken,
            refreshToken: refreshToken,
            expiresAtEpochSec: nowEpochSec() + expiresIn
        )
    }

    private func refreshSession(
        refreshToken: String,
        fallbackUid: String
    ) async throws -> StoredAuthSession {
        let url = try makeEndpointURL(base: Self.refreshEndpoint)
        var request = URLRequest(url: url)
        request.httpMethod = "POST"
        request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        let encodedRefresh = Self.formEncode(refreshToken)
        let formBody = "grant_type=refresh_token&refresh_token=\(encodedRefresh)"
        request.httpBody = Data(formBody.utf8)
        request.timeoutInterval = Self.requestTimeoutSec

        let json = try await executeJSONRequest(request)
        guard let idToken = Self.nonEmptyString(json["id_token"]) else {
            throw FirebaseError.missingToken
        }
        let uid = Self.nonEmptyString(json["user_id"]) ?? fallbackUid
        guard !uid.isEmpty else {
            throw FirebaseError.missingToken
        }
        let nextRefreshToken = Self.nonEmptyString(json["refresh_token"]) ?? refreshToken
        let expiresIn = Self.parseExpiresIn(json["expires_in"])
        return StoredAuthSession(
            uid: uid,
            idToken: idToken,
            refreshToken: nextRefreshToken,
            expiresAtEpochSec: nowEpochSec() + expiresIn
        )
    }

    private func makeEndpointURL(base: String) throws -> URL {
        guard var components = URLComponents(string: base) else {
            throw FirebaseError.invalidURL
        }
        components.queryItems = [URLQueryItem(name: "key", value: config.apiKey)]
        guard let url = components.url else {
            throw FirebaseError.invalidURL
        }
        return url
    }

    private func executeJSONRequest(_ request: URLRequest) async throws -> [String: Any] {
        let (data, response) = try await session.data(for: request)
        guard let http = response as? HTTPURLResponse else {
            throw FirebaseError.invalidResponse
        }
        guard (200...299).contains(http.statusCode) else {
            throw FirebaseError.httpError(
                statusCode: http.statusCode,
                body: String(decoding: data, as: UTF8.self)
            )
        }
        guard let json = (try? JSONSerialization.jsonObject(with: data, options: [])) as? [String: Any] else {
            throw FirebaseError.invalidResponse
        }
        return json
    }

    private static func nonEmptyString(_ raw: Any?) -> String? {
        guard let value = raw as? String else { return nil }
        let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : trimmed
    }

    private static func parseExpiresIn(_ raw: Any?) -> Int64 {
        if let stringValue = raw as? String,
           let parsed = Int64(stringValue.trimmingCharacters(in: .whitespacesAndNewlines)),
           parsed > 0 {
            return parsed
        }
        if let number = raw as? NSNumber,
           CFGetTypeID(number) != CFBooleanGetTypeID(),
           number.int64Value > 0 {
            return number.int64Value
        }
        return defaultExpiresInSec
    }

    private static func formEncode(_ value: String) -> String {
        value.addingPercentEncoding(withAllowedCharacters: formUnreserved) ?? value
    }
}
