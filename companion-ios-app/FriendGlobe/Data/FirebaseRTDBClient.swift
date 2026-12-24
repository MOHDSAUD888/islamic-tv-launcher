import CoreFoundation
import Foundation

/// Pure URLSession client for Firebase Realtime Database REST writes and SSE sync listeners.
actor FirebaseRTDBClient {
    static let initialBackoffSeconds: TimeInterval = 2
    static let maxBackoffSeconds: TimeInterval = 60

    private static let validWriteTokenRange = 24...64
    private static let writeTimeoutSec: TimeInterval = 20
    private static let sseTimeoutSec: TimeInterval = 65
    private static let pathSegmentAllowed: CharacterSet = {
        var allowed = CharacterSet.urlPathAllowed
        allowed.remove(charactersIn: "/;?#%")
        return allowed
    }()

    enum SyncRequestEvent: Equatable, Sendable {
        case timestamp(Int64)
        case nullSnapshot
        case keepAlive
        case authRevoked
        case cancel
        case ignored
    }

    private enum StreamDisposition {
        case ended
        case authRevokedImmediate
        case reconnectWithBackoff
    }

    /// Tracks `/syncRequests/{uid}` freshness across reconnects.
    /// Skips the very first snapshot ever (seeding `0` for `null`, or the stale numeric `ts`),
    /// then fires only when a subsequent numeric `ts > lastTs`.
    struct SyncRequestTracker: Sendable {
        private(set) var initialSeen: Bool = false
        private(set) var lastTs: Int64 = 0

        mutating func recordSnapshot(timestamp: Int64?) -> Bool {
            guard initialSeen else {
                initialSeen = true
                lastTs = timestamp ?? 0
                return false
            }
            guard let ts = timestamp, ts > lastTs else {
                return false
            }
            lastTs = ts
            return true
        }

        mutating func recordPolledSnapshot(timestamp: Int64?, nowMs: Int64, maxAgeMs: Int64) -> Bool {
            guard let ts = timestamp, ts > 0 else {
                if !initialSeen {
                    initialSeen = true
                    lastTs = 0
                }
                return false
            }
            guard initialSeen else {
                initialSeen = true
                lastTs = ts
                return false
            }
            guard ts > lastTs else {
                return false
            }
            lastTs = ts
            return (nowMs - ts) <= maxAgeMs
        }

        mutating func reset() {
            initialSeen = false
            lastTs = 0
        }
    }

    /// Raw-byte SSE line splitter that preserves blank lines (unlike `URLSession.AsyncBytes.lines`),
    /// handles `\r\n` and `\n`, and avoids splitting multi-byte UTF-8 characters.
    struct SSELineBuffer: Sendable {
        static let maxLineBytes = 65_536
        private var bytes: [UInt8] = []
        private var overflowing = false

        mutating func append(_ byte: UInt8) -> String? {
            if byte == 0x0A { // '\n'
                defer {
                    bytes.removeAll(keepingCapacity: true)
                    overflowing = false
                }
                guard !overflowing else {
                    return nil
                }
                if bytes.last == 0x0D { // strip trailing '\r'
                    bytes.removeLast()
                }
                return String(decoding: bytes, as: UTF8.self)
            }
            guard !overflowing else {
                return nil
            }
            if bytes.count >= Self.maxLineBytes {
                bytes.removeAll(keepingCapacity: false)
                overflowing = true
                return nil
            }
            bytes.append(byte)
            return nil
        }
    }

    /// Minimal SSE event framer dispatching on blank lines.
    struct SSEParser: Sendable {
        private var currentEvent = ""
        private var dataLines: [String] = []

        mutating func feedLine(_ line: String) -> (event: String, data: String)? {
            if line.isEmpty {
                guard !dataLines.isEmpty || !currentEvent.isEmpty else {
                    return nil
                }
                let event = currentEvent.isEmpty ? "message" : currentEvent
                let data = dataLines.joined(separator: "\n")
                currentEvent = ""
                dataLines.removeAll(keepingCapacity: true)
                return (event, data)
            }
            if line.hasPrefix(":") {
                return nil
            }
            if let colonIndex = line.firstIndex(of: ":") {
                let field = line[..<colonIndex]
                var value = line[line.index(after: colonIndex)...]
                if value.hasPrefix(" ") {
                    value = value.dropFirst()
                }
                switch field {
                case "event":
                    currentEvent = String(value)
                case "data":
                    dataLines.append(String(value))
                default:
                    break
                }
            }
            return nil
        }
    }

    private let config: FirebaseConfig
    private let authClient: FirebaseAuthClient
    private let session: URLSession

    private var listenerTask: Task<Void, Never>?
    private var activeRunID: UUID?
    private var activeListenerUid: String?
    private var syncTracker = SyncRequestTracker()
    private var currentBackoffSeconds: TimeInterval = FirebaseRTDBClient.initialBackoffSeconds

    init(
        config: FirebaseConfig,
        authClient: FirebaseAuthClient,
        session: URLSession = .shared
    ) {
        self.config = config
        self.authClient = authClient
        self.session = session
    }

    /// Writes `/friendRegistry/{uid}.json?auth={idToken}` with strict allowed keys and server timestamp.
    func upsertRegistryProfile(
        _ profile: UserProfile,
        deviceId: String,
        writeToken: String
    ) async throws -> String {
        let cleanToken = writeToken.trimmingCharacters(in: .whitespacesAndNewlines)
        guard Self.validWriteTokenRange.contains(cleanToken.count) else {
            throw FirebaseError.invalidURL
        }
        let body = try PayloadValidator.buildRegistryJSONData(
            displayName: profile.displayName,
            emoji: profile.emoji,
            vehiclePref: profile.vehiclePref,
            writeToken: cleanToken,
            isSharingLocation: profile.isSharingLocation,
            photoData: profile.photoData,
            deviceId: deviceId
        )
        return try await putWithAuthRetry(
            pathSegments: { uid in ["friendRegistry", uid] },
            body: body
        )
    }

    /// Writes `/owntracks/{uid}/{writeToken}.json?auth={idToken}` with epoch-ms `tst` and strict JSON booleans.
    func pushLocationPing(
        profile: UserProfile,
        writeToken: String,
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
    ) async throws {
        let cleanToken = writeToken.trimmingCharacters(in: .whitespacesAndNewlines)
        guard Self.validWriteTokenRange.contains(cleanToken.count) else {
            throw FirebaseError.invalidURL
        }
        let body = try PayloadValidator.buildLocationPingJSONData(
            displayName: profile.displayName,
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
        _ = try await putWithAuthRetry(
            pathSegments: { uid in ["owntracks", uid, cleanToken] },
            body: body
        )
    }

    func setGhostMode(
        profile: UserProfile,
        deviceId: String,
        writeToken: String,
        isSharingLocation: Bool
    ) async throws -> String {
        var updated = profile
        updated.isSharingLocation = isSharingLocation
        return try await upsertRegistryProfile(
            updated,
            deviceId: deviceId,
            writeToken: writeToken
        )
    }

    /// Starts streaming `/syncRequests/{uid}.json?auth={idToken}` over SSE with automatic reconnect.
    func startSyncRequestListener(onRequested: @escaping @Sendable () -> Void) async {
        stopSyncRequestListenerInternal()
        guard config.isConfigured else { return }

        let runID = UUID()
        activeRunID = runID
        listenerTask = Task { [weak self] in
            guard let self else { return }
            await self.runSyncRequestLoop(runID: runID, onRequested: onRequested)
        }
    }

    /// Cancels the active SSE listener task and resets reconnect/tracking state cleanly.
    func stopSyncRequestListener() async {
        stopSyncRequestListenerInternal()
    }

    /// Reads `/syncRequests/{uid}.json?auth={idToken}` once as a fallback when SSE drops during screen lock.
    func fetchSyncRequestTimestamp() async throws -> Int64? {
        guard config.isConfigured else {
            throw FirebaseError.notConfigured
        }
        var didForceRefresh = false
        while true {
            let credentials = try await authClient.validIdToken(forceRefresh: didForceRefresh)
            guard !credentials.uid.isEmpty else {
                throw FirebaseError.missingToken
            }
            let url = try makeDatabaseURL(
                pathSegments: ["syncRequests", credentials.uid],
                idToken: credentials.idToken
            )
            var request = URLRequest(url: url)
            request.httpMethod = "GET"
            request.cachePolicy = .reloadIgnoringLocalCacheData
            request.timeoutInterval = Self.writeTimeoutSec

            let (data, response) = try await session.data(for: request)
            guard let http = response as? HTTPURLResponse else {
                throw FirebaseError.invalidResponse
            }
            if http.statusCode == 401 && !didForceRefresh {
                didForceRefresh = true
                continue
            }
            guard (200...299).contains(http.statusCode) else {
                throw FirebaseError.httpError(
                    statusCode: http.statusCode,
                    body: String(decoding: data, as: UTF8.self)
                )
            }
            let raw = try? JSONSerialization.jsonObject(with: data, options: [.fragmentsAllowed])
            if raw is NSNull || raw == nil {
                return nil
            }
            return Self.parseNonNegativeInt64(raw)
        }
    }

    /// Polls `/syncRequests/{uid}.json` and fires `onRequested` only for fresh timestamps newer than the last seen ping.
    @discardableResult
    func checkPendingSyncRequest(
        nowMs: Int64,
        maxAgeMs: Int64 = 120_000,
        onRequested: (@Sendable () -> Void)? = nil
    ) async -> Bool {
        guard config.isConfigured else { return false }
        let ts: Int64?
        do {
            ts = try await fetchSyncRequestTimestamp()
        } catch {
            return false
        }
        if syncTracker.recordPolledSnapshot(timestamp: ts, nowMs: nowMs, maxAgeMs: maxAgeMs) {
            onRequested?()
            return true
        }
        return false
    }

    /// Pure parser returning a numeric timestamp for `put`/`patch` events at root `"/"`, or `nil` otherwise.
    static func parseSyncRequestEvent(eventName: String, dataLine: String) -> Int64? {
        switch classifySyncRequestEvent(eventName: eventName, dataLine: dataLine) {
        case .timestamp(let ts):
            return ts
        case .nullSnapshot, .keepAlive, .authRevoked, .cancel, .ignored:
            return nil
        }
    }

    static func classifySyncRequestEvent(eventName: String, dataLine: String) -> SyncRequestEvent {
        let normalizedEvent = eventName
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased()

        switch normalizedEvent {
        case "keep-alive":
            return .keepAlive
        case "auth_revoked":
            return .authRevoked
        case "cancel":
            return .cancel
        case "put", "patch":
            break
        default:
            return .ignored
        }

        let trimmedData = dataLine.trimmingCharacters(in: .whitespacesAndNewlines)
        let jsonString: String
        if trimmedData.hasPrefix("data:") {
            jsonString = String(trimmedData.dropFirst(5)).trimmingCharacters(in: .whitespacesAndNewlines)
        } else {
            jsonString = trimmedData
        }
        guard !jsonString.isEmpty,
              let jsonData = jsonString.data(using: .utf8),
              let object = (try? JSONSerialization.jsonObject(with: jsonData, options: [])) as? [String: Any],
              let path = object["path"] as? String,
              path == "/" else {
            return .ignored
        }

        guard let payload = object["data"] else {
            return .ignored
        }
        if payload is NSNull {
            return .nullSnapshot
        }
        if let ts = parseNonNegativeInt64(payload) {
            return .timestamp(ts)
        }
        return .ignored
    }

    static func nextBackoffDelay(current: TimeInterval) -> TimeInterval {
        min(max(current, initialBackoffSeconds) * 2, maxBackoffSeconds)
    }

    private func stopSyncRequestListenerInternal() {
        listenerTask?.cancel()
        listenerTask = nil
        activeRunID = nil
        activeListenerUid = nil
        syncTracker.reset()
        currentBackoffSeconds = Self.initialBackoffSeconds
    }

    private func runSyncRequestLoop(
        runID: UUID,
        onRequested: @escaping @Sendable () -> Void
    ) async {
        var forceRefreshNext = false
        var consecutiveAuthFailures = 0

        while !Task.isCancelled && activeRunID == runID {
            do {
                let credentials = try await authClient.validIdToken(forceRefresh: forceRefreshNext)
                forceRefreshNext = false
                guard !Task.isCancelled && activeRunID == runID else { return }
                guard !credentials.uid.isEmpty else {
                    throw FirebaseError.missingToken
                }

                if activeListenerUid != credentials.uid {
                    activeListenerUid = credentials.uid
                    syncTracker.reset()
                }

                let url = try makeDatabaseURL(
                    pathSegments: ["syncRequests", credentials.uid],
                    idToken: credentials.idToken
                )
                var request = URLRequest(url: url)
                request.httpMethod = "GET"
                request.setValue("text/event-stream", forHTTPHeaderField: "Accept")
                request.setValue("no-cache", forHTTPHeaderField: "Cache-Control")
                request.cachePolicy = .reloadIgnoringLocalCacheData
                request.timeoutInterval = Self.sseTimeoutSec

                let (bytes, response) = try await session.bytes(for: request)
                guard !Task.isCancelled && activeRunID == runID else { return }
                guard let http = response as? HTTPURLResponse else {
                    throw FirebaseError.invalidResponse
                }
                if http.statusCode == 401 {
                    forceRefreshNext = true
                    consecutiveAuthFailures += 1
                    if consecutiveAuthFailures == 1 {
                        continue
                    }
                    throw FirebaseError.httpError(statusCode: 401, body: "")
                }
                guard (200...299).contains(http.statusCode) else {
                    throw FirebaseError.httpError(statusCode: http.statusCode, body: "")
                }

                var parser = SSEParser()
                var lineBuffer = SSELineBuffer()
                var disposition: StreamDisposition = .ended

                for try await byte in bytes {
                    guard !Task.isCancelled && activeRunID == runID else { return }
                    guard let line = lineBuffer.append(byte) else { continue }
                    guard let event = parser.feedLine(line) else { continue }

                    switch Self.classifySyncRequestEvent(eventName: event.event, dataLine: event.data) {
                    case .timestamp(let ts):
                        currentBackoffSeconds = Self.initialBackoffSeconds
                        consecutiveAuthFailures = 0
                        if syncTracker.recordSnapshot(timestamp: ts) {
                            onRequested()
                        }
                    case .nullSnapshot:
                        currentBackoffSeconds = Self.initialBackoffSeconds
                        consecutiveAuthFailures = 0
                        _ = syncTracker.recordSnapshot(timestamp: nil)
                    case .keepAlive:
                        currentBackoffSeconds = Self.initialBackoffSeconds
                        consecutiveAuthFailures = 0
                    case .authRevoked:
                        forceRefreshNext = true
                        consecutiveAuthFailures += 1
                        disposition = (consecutiveAuthFailures == 1)
                            ? .authRevokedImmediate
                            : .reconnectWithBackoff
                    case .cancel:
                        forceRefreshNext = true
                        disposition = .reconnectWithBackoff
                    case .ignored:
                        break
                    }

                    if disposition != .ended {
                        break
                    }
                }

                if disposition == .authRevokedImmediate {
                    continue
                }
            } catch is CancellationError {
                return
            } catch let error as URLError where error.code == .cancelled {
                if Task.isCancelled || activeRunID != runID {
                    return
                }
            } catch {
                // Fall through to capped exponential backoff below.
            }

            guard !Task.isCancelled && activeRunID == runID else { return }
            let delay = currentBackoffSeconds
            currentBackoffSeconds = Self.nextBackoffDelay(current: delay)
            do {
                try await Task.sleep(nanoseconds: UInt64(delay * 1_000_000_000))
            } catch {
                return
            }
        }
    }

    private func putWithAuthRetry(
        pathSegments: (String) -> [String],
        body: Data
    ) async throws -> String {
        guard config.isConfigured else {
            throw FirebaseError.notConfigured
        }
        var didForceRefresh = false
        while true {
            let credentials = try await authClient.validIdToken(forceRefresh: didForceRefresh)
            guard !credentials.uid.isEmpty else {
                throw FirebaseError.missingToken
            }
            let url = try makeDatabaseURL(
                pathSegments: pathSegments(credentials.uid),
                idToken: credentials.idToken
            )
            var request = URLRequest(url: url)
            request.httpMethod = "PUT"
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = body
            request.timeoutInterval = Self.writeTimeoutSec

            let (data, response) = try await session.data(for: request)
            guard let http = response as? HTTPURLResponse else {
                throw FirebaseError.invalidResponse
            }
            if http.statusCode == 401 && !didForceRefresh {
                didForceRefresh = true
                continue
            }
            guard (200...299).contains(http.statusCode) else {
                throw FirebaseError.httpError(
                    statusCode: http.statusCode,
                    body: String(decoding: data, as: UTF8.self)
                )
            }
            return credentials.uid
        }
    }

    private func makeDatabaseURL(pathSegments: [String], idToken: String?) throws -> URL {
        guard config.isConfigured else {
            throw FirebaseError.notConfigured
        }
        guard var components = URLComponents(string: config.databaseURL) else {
            throw FirebaseError.invalidURL
        }
        var encodedSegments: [String] = []
        encodedSegments.reserveCapacity(pathSegments.count)
        for segment in pathSegments {
            guard !segment.isEmpty,
                  let encoded = segment.addingPercentEncoding(withAllowedCharacters: Self.pathSegmentAllowed) else {
                throw FirebaseError.invalidURL
            }
            encodedSegments.append(encoded)
        }
        let basePath = components.percentEncodedPath.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let leaf = encodedSegments.joined(separator: "/") + ".json"
        components.percentEncodedPath = basePath.isEmpty ? "/\(leaf)" : "/\(basePath)/\(leaf)"

        if let idToken, !idToken.isEmpty {
            var items = components.queryItems ?? []
            items.append(URLQueryItem(name: "auth", value: idToken))
            components.queryItems = items
        }
        guard let url = components.url else {
            throw FirebaseError.invalidURL
        }
        return url
    }

    private static func parseNonNegativeInt64(_ raw: Any?) -> Int64? {
        guard let number = raw as? NSNumber,
              CFGetTypeID(number) != CFBooleanGetTypeID() else {
            return nil
        }
        if CFNumberIsFloatType(number) {
            let value = number.doubleValue
            guard value.isFinite,
                  value >= 0,
                  value < Double(Int64.max),
                  value.rounded(.towardZero) == value else {
                return nil
            }
            return Int64(value)
        }
        let value = number.int64Value
        return value >= 0 ? value : nil
    }
}
