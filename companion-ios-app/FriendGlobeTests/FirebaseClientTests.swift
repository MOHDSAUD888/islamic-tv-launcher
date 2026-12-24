import CoreFoundation
import Foundation
import XCTest
@testable import FriendGlobe

final class FirebaseStubURLProtocol: URLProtocol {
    struct StubResponse {
        let statusCode: Int
        let headers: [String: String]
        let chunks: [Data]

        init(
            statusCode: Int,
            headers: [String: String] = ["Content-Type": "application/json"],
            body: Data = Data()
        ) {
            self.statusCode = statusCode
            self.headers = headers
            self.chunks = body.isEmpty ? [] : [body]
        }

        init(
            statusCode: Int,
            headers: [String: String] = ["Content-Type": "text/event-stream"],
            chunks: [Data]
        ) {
            self.statusCode = statusCode
            self.headers = headers
            self.chunks = chunks
        }
    }

    private static let lock = NSLock()
    private static var handler: ((URLRequest, Data?) throws -> StubResponse)?

    static func setHandler(_ handler: @escaping (URLRequest, Data?) throws -> StubResponse) {
        lock.lock()
        self.handler = handler
        lock.unlock()
    }

    static func reset() {
        lock.lock()
        handler = nil
        lock.unlock()
    }

    override class func canInit(with request: URLRequest) -> Bool {
        true
    }

    override class func canonicalRequest(for request: URLRequest) -> URLRequest {
        request
    }

    override func startLoading() {
        Self.lock.lock()
        let activeHandler = Self.handler
        Self.lock.unlock()

        guard let activeHandler else {
            client?.urlProtocol(self, didFailWithError: URLError(.badServerResponse))
            return
        }
        guard let url = request.url else {
            client?.urlProtocol(self, didFailWithError: URLError(.badURL))
            return
        }

        let body = Self.readBody(from: request)
        do {
            let stub = try activeHandler(request, body)
            guard let response = HTTPURLResponse(
                url: url,
                statusCode: stub.statusCode,
                httpVersion: "HTTP/1.1",
                headerFields: stub.headers
            ) else {
                client?.urlProtocol(self, didFailWithError: URLError(.badServerResponse))
                return
            }
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            for chunk in stub.chunks {
                client?.urlProtocol(self, didLoad: chunk)
            }
            client?.urlProtocolDidFinishLoading(self)
        } catch {
            client?.urlProtocol(self, didFailWithError: error)
        }
    }

    override func stopLoading() {}

    private static func readBody(from request: URLRequest) -> Data? {
        if let body = request.httpBody {
            return body
        }
        guard let stream = request.httpBodyStream else {
            return nil
        }
        stream.open()
        defer { stream.close() }
        var data = Data()
        let bufferSize = 4_096
        let buffer = UnsafeMutablePointer<UInt8>.allocate(capacity: bufferSize)
        defer { buffer.deallocate() }
        while stream.hasBytesAvailable {
            let count = stream.read(buffer, maxLength: bufferSize)
            if count <= 0 {
                break
            }
            data.append(buffer, count: count)
        }
        return data
    }
}

private final class LockedList<Element>: @unchecked Sendable {
    private let lock = NSLock()
    private var values: [Element] = []

    func append(_ element: Element) {
        lock.lock()
        values.append(element)
        lock.unlock()
    }

    var snapshot: [Element] {
        lock.lock()
        defer { lock.unlock() }
        return values
    }

    var count: Int {
        lock.lock()
        defer { lock.unlock() }
        return values.count
    }
}

final class FirebaseClientTests: XCTestCase {
    private let testConfig = FirebaseConfig(
        apiKey: "test-api-key",
        databaseURL: "https://example-rtdb.firebaseio.com",
        projectId: "example-project"
    )
    private let validWriteToken = "0123456789abcdef0123456789abcdef0123"

    private func makeStubSession() -> URLSession {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [FirebaseStubURLProtocol.self]
        return URLSession(configuration: configuration)
    }

    private func makeProfile() -> UserProfile {
        UserProfile(
            snapUserId: "user-1",
            displayName: "Saud Khan",
            emoji: "🦁",
            vehiclePref: "bike",
            writeToken: validWriteToken,
            isSharingLocation: true
        )
    }

    override func tearDown() {
        FirebaseStubURLProtocol.reset()
        super.tearDown()
    }

    func testAnonymousSignUpPersistsSession() async throws {
        let store = SessionStore(storage: InMemorySecureStorage())
        let now: Int64 = 1_700_000_000
        let captured = LockedList<(URL, String, String, String)>()

        FirebaseStubURLProtocol.setHandler { request, body in
            let url = try XCTUnwrap(request.url)
            let method = request.httpMethod ?? ""
            let contentType = request.value(forHTTPHeaderField: "Content-Type") ?? ""
            let bodyString = String(decoding: body ?? Data(), as: UTF8.self)
            captured.append((url, method, contentType, bodyString))

            let json = """
            {
              "idToken": "anon-id-1",
              "refreshToken": "anon-refresh-1",
              "expiresIn": "3600",
              "localId": "uid-anon-1"
            }
            """
            return .init(statusCode: 200, body: Data(json.utf8))
        }

        let auth = FirebaseAuthClient(
            config: testConfig,
            sessionStore: store,
            session: makeStubSession(),
            nowEpochSec: { now }
        )

        let session = try await auth.ensureSession()
        XCTAssertEqual(session.uid, "uid-anon-1")
        XCTAssertEqual(session.idToken, "anon-id-1")
        XCTAssertEqual(session.refreshToken, "anon-refresh-1")
        XCTAssertEqual(session.expiresAtEpochSec, now + 3_600)
        XCTAssertEqual(store.loadAuthSession(), session)

        let req = try XCTUnwrap(captured.snapshot.first)
        XCTAssertEqual(req.0.host, "identitytoolkit.googleapis.com")
        XCTAssertEqual(req.0.path, "/v1/accounts:signUp")
        let query = URLComponents(url: req.0, resolvingAgainstBaseURL: false)?.queryItems ?? []
        XCTAssertEqual(query.first(where: { $0.name == "key" })?.value, "test-api-key")
        XCTAssertEqual(req.1, "POST")
        XCTAssertEqual(req.2, "application/json")
        let parsedBody = try XCTUnwrap(
            JSONSerialization.jsonObject(with: Data(req.3.utf8), options: []) as? [String: Any]
        )
        XCTAssertEqual(parsedBody["returnSecureToken"] as? Bool, true)
    }

    func testReuseValidCachedTokenAndRefreshWithin60SecondsOfExpiry() async throws {
        let store = SessionStore(storage: InMemorySecureStorage())
        var now: Int64 = 1_700_000_000
        store.saveAuthSession(StoredAuthSession(
            uid: "uid-1",
            idToken: "cached-token",
            refreshToken: "rt-1+a=b&c",
            expiresAtEpochSec: now + 61
        ))

        let requests = LockedList<(URL, String, String)>()
        FirebaseStubURLProtocol.setHandler { request, body in
            let url = try XCTUnwrap(request.url)
            let contentType = request.value(forHTTPHeaderField: "Content-Type") ?? ""
            let bodyString = String(decoding: body ?? Data(), as: UTF8.self)
            requests.append((url, contentType, bodyString))

            let json = """
            {
              "id_token": "refreshed-token",
              "refresh_token": "rt-2",
              "expires_in": "3600",
              "user_id": "uid-1"
            }
            """
            return .init(statusCode: 200, body: Data(json.utf8))
        }

        let auth = FirebaseAuthClient(
            config: testConfig,
            sessionStore: store,
            session: makeStubSession(),
            nowEpochSec: { now }
        )

        // 61s left -> reuse cached token without any network call.
        let reused = try await auth.validIdToken()
        XCTAssertEqual(reused.uid, "uid-1")
        XCTAssertEqual(reused.idToken, "cached-token")
        XCTAssertEqual(requests.count, 0)

        // Advance to exactly 60s left -> refresh via securetoken.googleapis.com.
        now += 1
        let refreshed = try await auth.validIdToken()
        XCTAssertEqual(refreshed.uid, "uid-1")
        XCTAssertEqual(refreshed.idToken, "refreshed-token")
        XCTAssertEqual(requests.count, 1)

        let refreshReq = try XCTUnwrap(requests.snapshot.first)
        XCTAssertEqual(refreshReq.0.host, "securetoken.googleapis.com")
        XCTAssertEqual(refreshReq.0.path, "/v1/token")
        let query = URLComponents(url: refreshReq.0, resolvingAgainstBaseURL: false)?.queryItems ?? []
        XCTAssertEqual(query.first(where: { $0.name == "key" })?.value, "test-api-key")
        XCTAssertEqual(refreshReq.1, "application/x-www-form-urlencoded")
        XCTAssertEqual(refreshReq.2, "grant_type=refresh_token&refresh_token=rt-1%2Ba%3Db%26c")

        let persisted = store.loadAuthSession()
        XCTAssertEqual(persisted?.idToken, "refreshed-token")
        XCTAssertEqual(persisted?.refreshToken, "rt-2")
        XCTAssertEqual(persisted?.expiresAtEpochSec, now + 3_600)
    }

    func testRefresh400FallsBackToAnonymousSignUp() async throws {
        let store = SessionStore(storage: InMemorySecureStorage())
        let now: Int64 = 1_700_000_000
        store.saveAuthSession(StoredAuthSession(
            uid: "stale-uid",
            idToken: "stale-token",
            refreshToken: "revoked-rt",
            expiresAtEpochSec: now - 10
        ))

        let paths = LockedList<String>()
        FirebaseStubURLProtocol.setHandler { request, _ in
            let path = request.url?.path ?? ""
            paths.append(path)
            if path == "/v1/token" {
                return .init(statusCode: 400, body: Data("{\"error\":{\"message\":\"INVALID_REFRESH_TOKEN\"}}".utf8))
            }
            let signUpJSON = """
            {
              "idToken": "fresh-anon-token",
              "refreshToken": "fresh-rt",
              "expiresIn": "3600",
              "localId": "new-uid"
            }
            """
            return .init(statusCode: 200, body: Data(signUpJSON.utf8))
        }

        let auth = FirebaseAuthClient(
            config: testConfig,
            sessionStore: store,
            session: makeStubSession(),
            nowEpochSec: { now }
        )
        let session = try await auth.ensureSession()
        XCTAssertEqual(paths.snapshot, ["/v1/token", "/v1/accounts:signUp"])
        XCTAssertEqual(session.uid, "new-uid")
        XCTAssertEqual(session.idToken, "fresh-anon-token")
    }

    func testUpsertRegistryRetriesOnceOn401AndSendsExactAllowedKeys() async throws {
        let store = SessionStore(storage: InMemorySecureStorage())
        let now: Int64 = 1_700_000_000
        store.saveAuthSession(StoredAuthSession(
            uid: "uid-reg",
            idToken: "expired-id-token",
            refreshToken: "rt-reg",
            expiresAtEpochSec: now + 3_600
        ))

        let events = LockedList<(String, String, String?, Data?)>()
        let rtdbAttempts = LockedList<Int>()
        FirebaseStubURLProtocol.setHandler { request, body in
            let url = try XCTUnwrap(request.url)
            let method = request.httpMethod ?? ""
            let authParam = URLComponents(url: url, resolvingAgainstBaseURL: false)?
                .queryItems?.first(where: { $0.name == "auth" })?.value
            events.append((method, url.path, authParam, body))

            if url.host == "securetoken.googleapis.com" {
                let json = """
                {
                  "id_token": "fresh-id-token",
                  "refresh_token": "rt-reg-2",
                  "expires_in": "3600",
                  "user_id": "uid-reg"
                }
                """
                return .init(statusCode: 200, body: Data(json.utf8))
            }

            let attempt = rtdbAttempts.count + 1
            rtdbAttempts.append(attempt)
            if attempt == 1 {
                return .init(statusCode: 401, body: Data("{\"error\":\"Permission denied\"}".utf8))
            }
            return .init(statusCode: 200, body: Data("{}".utf8))
        }

        let session = makeStubSession()
        let auth = FirebaseAuthClient(config: testConfig, sessionStore: store, session: session, nowEpochSec: { now })
        let rtdb = FirebaseRTDBClient(config: testConfig, authClient: auth, session: session)

        let returnedUid = try await rtdb.upsertRegistryProfile(
            makeProfile(),
            deviceId: "abc123def456",
            writeToken: validWriteToken
        )
        XCTAssertEqual(returnedUid, "uid-reg")

        let recorded = events.snapshot
        XCTAssertEqual(recorded.count, 3)
        XCTAssertEqual(recorded[0].0, "PUT")
        XCTAssertEqual(recorded[0].1, "/friendRegistry/uid-reg.json")
        XCTAssertEqual(recorded[0].2, "expired-id-token")
        XCTAssertEqual(recorded[1].0, "POST")
        XCTAssertEqual(recorded[1].1, "/v1/token")
        XCTAssertEqual(recorded[2].0, "PUT")
        XCTAssertEqual(recorded[2].1, "/friendRegistry/uid-reg.json")
        XCTAssertEqual(recorded[2].2, "fresh-id-token")

        let bodyData = try XCTUnwrap(recorded[2].3)
        let json = try XCTUnwrap(JSONSerialization.jsonObject(with: bodyData, options: []) as? [String: Any])
        let expectedKeys: Set<String> = [
            "displayName", "emoji", "vehiclePref", "photoData",
            "writeToken", "isSharingLocation", "updatedAt", "deviceId"
        ]
        XCTAssertEqual(Set(json.keys), expectedKeys)
        XCTAssertEqual(json["updatedAt"] as? [String: String], [".sv": "timestamp"])
        XCTAssertEqual(json["writeToken"] as? String, validWriteToken)
        XCTAssertEqual(json["deviceId"] as? String, "abc123def456")
        assertIsJSONBoolean(json["isSharingLocation"], expected: true)
    }

    func testPushLocationPingSendsEpochMsAndStrictJSONBooleans() async throws {
        let store = SessionStore(storage: InMemorySecureStorage())
        let now: Int64 = 1_700_000_000
        store.saveAuthSession(StoredAuthSession(
            uid: "uid-ping",
            idToken: "id-ping",
            refreshToken: "rt-ping",
            expiresAtEpochSec: now + 3_600
        ))

        let captured = LockedList<(String, String, String?, Data?)>()
        FirebaseStubURLProtocol.setHandler { request, body in
            let url = try XCTUnwrap(request.url)
            let authParam = URLComponents(url: url, resolvingAgainstBaseURL: false)?
                .queryItems?.first(where: { $0.name == "auth" })?.value
            captured.append((request.httpMethod ?? "", url.path, authParam, body))
            return .init(statusCode: 200, body: Data("{}".utf8))
        }

        let session = makeStubSession()
        let auth = FirebaseAuthClient(config: testConfig, sessionStore: store, session: session, nowEpochSec: { now })
        let rtdb = FirebaseRTDBClient(config: testConfig, authClient: auth, session: session)

        let timestampMs: Int64 = 1_797_875_238_456
        try await rtdb.pushLocationPing(
            profile: makeProfile(),
            writeToken: validWriteToken,
            lat: 26.86,
            lng: 80.90,
            speedKmh: 42.5,
            bearingDeg: 180.0,
            accuracyM: 8,
            batteryPct: 87,
            btConnected: true,
            btName: "AirPods Pro",
            charging: false,
            wifiConnected: true,
            cellConnected: false,
            gpsEnabled: true,
            timestampMs: timestampMs
        )

        let req = try XCTUnwrap(captured.snapshot.first)
        XCTAssertEqual(req.0, "PUT")
        XCTAssertEqual(req.1, "/owntracks/uid-ping/\(validWriteToken).json")
        XCTAssertEqual(req.2, "id-ping")

        let json = try XCTUnwrap(
            JSONSerialization.jsonObject(with: try XCTUnwrap(req.3), options: []) as? [String: Any]
        )
        XCTAssertEqual(json["_type"] as? String, "location")
        XCTAssertEqual((json["tst"] as? NSNumber)?.int64Value, timestampMs)
        XCTAssertEqual(json["tid"] as? String, "SK")
        XCTAssertEqual(json["batt"] as? Int, 87)
        assertIsJSONBoolean(json["bt"], expected: true)
        assertIsJSONBoolean(json["chg"], expected: false)
        assertIsJSONBoolean(json["wifi"], expected: true)
        assertIsJSONBoolean(json["cell"], expected: false)
        assertIsJSONBoolean(json["gps"], expected: true)
    }

    func testPushLocationPingRejectsShortWriteToken() async throws {
        let store = SessionStore(storage: InMemorySecureStorage())
        let session = makeStubSession()
        let auth = FirebaseAuthClient(config: testConfig, sessionStore: store, session: session)
        let rtdb = FirebaseRTDBClient(config: testConfig, authClient: auth, session: session)

        do {
            try await rtdb.pushLocationPing(
                profile: makeProfile(),
                writeToken: "short-token",
                lat: 26.86,
                lng: 80.90,
                speedKmh: 0,
                bearingDeg: 0,
                accuracyM: 10,
                batteryPct: 50,
                timestampMs: 1_797_875_238_456
            )
            XCTFail("Expected FirebaseError.invalidURL for short writeToken")
        } catch let error as FirebaseError {
            XCTAssertEqual(error, .invalidURL)
        }
    }

    func testParseSyncRequestEventAndInitialSkipTracking() {
        XCTAssertEqual(
            FirebaseRTDBClient.parseSyncRequestEvent(eventName: "put", dataLine: #"{"path":"/","data":123456}"#),
            123_456
        )
        XCTAssertEqual(
            FirebaseRTDBClient.parseSyncRequestEvent(eventName: "put", dataLine: #"data: {"path":"/","data":1797875238456}"#),
            1_797_875_238_456
        )
        XCTAssertEqual(
            FirebaseRTDBClient.parseSyncRequestEvent(eventName: "patch", dataLine: #"{"path":"/","data":987654}"#),
            987_654
        )
        XCTAssertNil(FirebaseRTDBClient.parseSyncRequestEvent(eventName: "put", dataLine: #"{"path":"/","data":null}"#))
        XCTAssertNil(FirebaseRTDBClient.parseSyncRequestEvent(eventName: "put", dataLine: #"{"path":"/","data":"not-a-number"}"#))
        XCTAssertNil(FirebaseRTDBClient.parseSyncRequestEvent(eventName: "put", dataLine: #"{"path":"/","data":true}"#))
        XCTAssertNil(FirebaseRTDBClient.parseSyncRequestEvent(eventName: "put", dataLine: #"{"path":"/other","data":999}"#))
        XCTAssertNil(FirebaseRTDBClient.parseSyncRequestEvent(eventName: "keep-alive", dataLine: "null"))
        XCTAssertNil(FirebaseRTDBClient.parseSyncRequestEvent(eventName: "auth_revoked", dataLine: "expired"))
        XCTAssertNil(FirebaseRTDBClient.parseSyncRequestEvent(eventName: "cancel", dataLine: "denied"))

        // Initial numeric snapshot is skipped; only strictly newer ts fires.
        var tracker = FirebaseRTDBClient.SyncRequestTracker()
        XCTAssertFalse(tracker.recordSnapshot(timestamp: 500))
        XCTAssertFalse(tracker.recordSnapshot(timestamp: 500))
        XCTAssertFalse(tracker.recordSnapshot(timestamp: 499))
        XCTAssertTrue(tracker.recordSnapshot(timestamp: 600))
        XCTAssertFalse(tracker.recordSnapshot(timestamp: nil))
        XCTAssertTrue(tracker.recordSnapshot(timestamp: 700))

        // Initial null snapshot seeds 0 so the first real numeric ts > 0 fires.
        var nullStart = FirebaseRTDBClient.SyncRequestTracker()
        XCTAssertFalse(nullStart.recordSnapshot(timestamp: nil))
        XCTAssertFalse(nullStart.recordSnapshot(timestamp: 0))
        XCTAssertTrue(nullStart.recordSnapshot(timestamp: 1))

        // Backoff progression: 2 -> 4 -> 8 -> 16 -> 32 -> 60 -> 60.
        var delay = FirebaseRTDBClient.initialBackoffSeconds
        let sequence = (0..<6).map { _ -> TimeInterval in
            delay = FirebaseRTDBClient.nextBackoffDelay(current: delay)
            return delay
        }
        XCTAssertEqual(sequence, [4, 8, 16, 32, 60, 60])
    }

    func testSyncRequestListenerHandlesCRLFAuthRevokedAndFiresOnlyOnNewerTs() async throws {
        let store = SessionStore(storage: InMemorySecureStorage())
        let now: Int64 = 1_700_000_000
        store.saveAuthSession(StoredAuthSession(
            uid: "uid-sse",
            idToken: "old-sse-token",
            refreshToken: "rt-sse",
            expiresAtEpochSec: now + 3_600
        ))

        let sseAuthParams = LockedList<String>()
        FirebaseStubURLProtocol.setHandler { request, _ in
            let url = try XCTUnwrap(request.url)
            if url.host == "securetoken.googleapis.com" {
                let json = """
                {
                  "id_token": "refreshed-sse-token",
                  "refresh_token": "rt-sse-2",
                  "expires_in": "3600",
                  "user_id": "uid-sse"
                }
                """
                return .init(statusCode: 200, body: Data(json.utf8))
            }

            let authParam = URLComponents(url: url, resolvingAgainstBaseURL: false)?
                .queryItems?.first(where: { $0.name == "auth" })?.value ?? ""
            sseAuthParams.append(authParam)

            if sseAuthParams.count == 1 {
                let revoked = "event: auth_revoked\r\ndata: credential is no longer valid\r\n\r\n"
                return .init(statusCode: 200, chunks: [Data(revoked.utf8)])
            }

            let stream = [
                "event: put\r\ndata: {\"path\":\"/\",\"data\":100}\r\n\r\n",
                "event: keep-alive\ndata: null\n\n",
                "event: put\r\ndata: {\"path\":\"/\",\"data\":100}\r\n\r\n",
                "event: put\r\ndata: {\"path\":\"/\",\"data\":250}\r\n\r\n"
            ].map { Data($0.utf8) }
            return .init(statusCode: 200, chunks: stream)
        }

        let session = makeStubSession()
        let auth = FirebaseAuthClient(config: testConfig, sessionStore: store, session: session, nowEpochSec: { now })
        let rtdb = FirebaseRTDBClient(config: testConfig, authClient: auth, session: session)

        let triggered = expectation(description: "sync request fired once for newer ts")
        let triggerCount = LockedList<Int>()
        await rtdb.startSyncRequestListener {
            triggerCount.append(1)
            triggered.fulfill()
        }

        await fulfillment(of: [triggered], timeout: 3.0)
        await rtdb.stopSyncRequestListener()

        XCTAssertEqual(triggerCount.count, 1)
        XCTAssertEqual(sseAuthParams.snapshot, ["old-sse-token", "refreshed-sse-token"])
    }

    func testRecordPolledSyncRequestSnapshotFreshnessAndDedupe() {
        var tracker = FirebaseRTDBClient.SyncRequestTracker()
        let nowMs: Int64 = 1_797_875_300_000

        // Initial null seeds 0 so the very first fresh ping fires.
        XCTAssertFalse(tracker.recordPolledSnapshot(timestamp: nil, nowMs: nowMs, maxAgeMs: 120_000))
        XCTAssertTrue(tracker.recordPolledSnapshot(timestamp: nowMs - 10_000, nowMs: nowMs, maxAgeMs: 120_000))
        // Duplicate timestamp does not fire again.
        XCTAssertFalse(tracker.recordPolledSnapshot(timestamp: nowMs - 10_000, nowMs: nowMs, maxAgeMs: 120_000))
        // Slight future server clock skew fires.
        XCTAssertTrue(tracker.recordPolledSnapshot(timestamp: nowMs + 2_000, nowMs: nowMs, maxAgeMs: 120_000))

        // Initial numeric snapshot seeds without firing.
        var seeded = FirebaseRTDBClient.SyncRequestTracker()
        XCTAssertFalse(seeded.recordPolledSnapshot(timestamp: nowMs - 5_000, nowMs: nowMs, maxAgeMs: 120_000))
        // Stale newer timestamp advances seed without firing.
        XCTAssertFalse(seeded.recordPolledSnapshot(timestamp: nowMs + 50_000, nowMs: nowMs + 200_000, maxAgeMs: 120_000))
        XCTAssertFalse(seeded.recordPolledSnapshot(timestamp: nowMs + 50_000, nowMs: nowMs + 50_000, maxAgeMs: 120_000))
    }

    func testCheckPendingSyncRequestHandlesNull401RetryAndDeduplicates() async throws {
        let store = SessionStore(storage: InMemorySecureStorage())
        let nowSec: Int64 = 1_700_000_000
        let nowMs: Int64 = nowSec * 1_000
        store.saveAuthSession(StoredAuthSession(
            uid: "uid-poll",
            idToken: "expired-poll-token",
            refreshToken: "rt-poll",
            expiresAtEpochSec: nowSec + 3_600
        ))

        let step = LockedList<Int>()
        FirebaseStubURLProtocol.setHandler { request, _ in
            let url = try XCTUnwrap(request.url)
            if url.host == "securetoken.googleapis.com" {
                let json = """
                {
                  "id_token": "fresh-poll-token",
                  "refresh_token": "rt-poll-2",
                  "expires_in": "3600",
                  "user_id": "uid-poll"
                }
                """
                return .init(statusCode: 200, body: Data(json.utf8))
            }

            let idx = step.count
            step.append(idx)
            switch idx {
            case 0:
                return .init(statusCode: 200, body: Data("null".utf8))
            case 1:
                return .init(statusCode: 401, body: Data("{\"error\":\"Permission denied\"}".utf8))
            default:
                return .init(statusCode: 200, body: Data("\(nowMs - 5_000)".utf8))
            }
        }

        let session = makeStubSession()
        let auth = FirebaseAuthClient(config: testConfig, sessionStore: store, session: session, nowEpochSec: { nowSec })
        let rtdb = FirebaseRTDBClient(config: testConfig, authClient: auth, session: session)

        let first = await rtdb.checkPendingSyncRequest(nowMs: nowMs, maxAgeMs: 120_000)
        XCTAssertFalse(first)

        let second = await rtdb.checkPendingSyncRequest(nowMs: nowMs, maxAgeMs: 120_000)
        XCTAssertTrue(second)

        let third = await rtdb.checkPendingSyncRequest(nowMs: nowMs, maxAgeMs: 120_000)
        XCTAssertFalse(third)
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
        XCTAssertEqual(CFGetTypeID(value as AnyObject), CFBooleanGetTypeID(), file: file, line: line)
        XCTAssertEqual(value as? Bool, expected, file: file, line: line)
    }
}
