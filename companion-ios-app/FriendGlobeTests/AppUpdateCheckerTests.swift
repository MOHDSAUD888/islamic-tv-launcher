import Foundation
import XCTest
@testable import FriendGlobe

final class UpdateStubURLProtocol: URLProtocol {
    private static let lock = NSLock()
    private static var handler: ((URLRequest) throws -> (Int, Data))?

    static func setHandler(_ handler: @escaping (URLRequest) throws -> (Int, Data)) {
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

        guard let activeHandler, let url = request.url else {
            client?.urlProtocol(self, didFailWithError: URLError(.badServerResponse))
            return
        }

        do {
            let (statusCode, data) = try activeHandler(request)
            guard let response = HTTPURLResponse(
                url: url,
                statusCode: statusCode,
                httpVersion: "HTTP/1.1",
                headerFields: ["Content-Type": "application/json"]
            ) else {
                client?.urlProtocol(self, didFailWithError: URLError(.badServerResponse))
                return
            }
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            if !data.isEmpty {
                client?.urlProtocol(self, didLoad: data)
            }
            client?.urlProtocolDidFinishLoading(self)
        } catch {
            client?.urlProtocol(self, didFailWithError: error)
        }
    }

    override func stopLoading() {}
}

final class AppUpdateCheckerTests: XCTestCase {
    override func tearDown() {
        UpdateStubURLProtocol.reset()
        super.tearDown()
    }

    func testParseVersionJSONLowercasesSHA256AndComparesBuildNumbers() {
        let validJSON = """
        {
          "versionCode": 17,
          "versionName": " 1.5.4 ",
          "apkUrl": "https://saud-friend-globe-888.web.app/app/friend-globe-latest.apk",
          "sha256": "ABCDEF0123456789",
          "notes": " Live status + reliability fixes "
        }
        """
        let info = AppUpdateChecker.parseVersionJSON(Data(validJSON.utf8))
        XCTAssertEqual(
            info,
            UpdateInfo(
                versionCode: 17,
                versionName: "1.5.4",
                apkUrl: "https://saud-friend-globe-888.web.app/app/friend-globe-latest.apk",
                sha256: "abcdef0123456789",
                notes: "Live status + reliability fixes"
            )
        )

        if let info {
            XCTAssertTrue(AppUpdateChecker.isUpdateAvailable(remote: info, localBuildNumber: 16))
            XCTAssertFalse(AppUpdateChecker.isUpdateAvailable(remote: info, localBuildNumber: 17))
            XCTAssertFalse(AppUpdateChecker.isUpdateAvailable(remote: info, localBuildNumber: 18))
        }
    }

    func testParseVersionJSONRejectsInsecureOrMalformedPayloads() {
        let cases = [
            #"{"versionCode": 3, "versionName": "1.2.0", "apkUrl": "http://example.com/app.apk"}"#,
            #"{"versionCode": 3, "versionName": "1.2.0", "apkUrl": "https://"}"#,
            #"{"versionCode": 0, "versionName": "1.2.0", "apkUrl": "https://example.com/app.apk"}"#,
            #"{"versionCode": -5, "versionName": "1.2.0", "apkUrl": "https://example.com/app.apk"}"#,
            #"{"versionCode": 3.5, "versionName": "1.2.0", "apkUrl": "https://example.com/app.apk"}"#,
            #"{"versionCode": true, "versionName": "1.2.0", "apkUrl": "https://example.com/app.apk"}"#,
            #"{"versionCode": 3, "versionName": "   ", "apkUrl": "https://example.com/app.apk"}"#,
            #"not-json-at-all"#,
            #"[]"#,
            #""#
        ]
        for raw in cases {
            XCTAssertNil(AppUpdateChecker.parseVersionJSON(Data(raw.utf8)), "Expected nil for: \(raw)")
        }
    }

    func testFetchLatestAppendsTimestampAndRespectsLocalBuildNumber() async throws {
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = [UpdateStubURLProtocol.self]
        let session = URLSession(configuration: config)

        let remoteJSON = """
        {
          "versionCode": 999,
          "versionName": "9.9.9",
          "apkUrl": "https://saud-friend-globe-888.web.app/app/friend-globe-latest.apk",
          "sha256": "DEADBEEF",
          "notes": "Update test"
        }
        """

        let lock = NSLock()
        var capturedURL: URL?
        UpdateStubURLProtocol.setHandler { request in
            lock.lock()
            capturedURL = request.url
            lock.unlock()
            return (200, Data(remoteJSON.utf8))
        }

        let result = try await AppUpdateChecker.fetchLatest(
            session: session,
            bundle: .main,
            nowMs: 1_797_875_238_456
        )
        XCTAssertEqual(result?.versionCode, 999)
        XCTAssertEqual(result?.sha256, "deadbeef")
        lock.lock()
        let recordedURL = capturedURL
        lock.unlock()
        let query = URLComponents(url: try XCTUnwrap(recordedURL), resolvingAgainstBaseURL: false)?.queryItems ?? []
        XCTAssertEqual(query.first(where: { $0.name == "t" })?.value, "1797875238456")
        XCTAssertEqual(recordedURL?.host, "saud-friend-globe-888.web.app")
        XCTAssertEqual(recordedURL?.path, "/app/version.json")

        let currentBuild = AppUpdateChecker.localBuildNumber(bundle: .main)
        let sameVersionJSON = """
        {
          "versionCode": \(max(1, currentBuild)),
          "versionName": "1.5.3",
          "apkUrl": "https://saud-friend-globe-888.web.app/app/friend-globe-latest.apk",
          "sha256": "001122",
          "notes": "Up to date"
        }
        """
        UpdateStubURLProtocol.setHandler { _ in
            (200, Data(sameVersionJSON.utf8))
        }
        let upToDate = try await AppUpdateChecker.fetchLatest(session: session, bundle: .main, nowMs: 1_797_875_238_457)
        if currentBuild >= 1 {
            XCTAssertNil(upToDate)
        } else {
            XCTAssertEqual(upToDate?.versionCode, 1)
        }

        UpdateStubURLProtocol.setHandler { _ in
            (500, Data())
        }
        do {
            _ = try await AppUpdateChecker.fetchLatest(session: session, bundle: .main, nowMs: 1_797_875_238_458)
            XCTFail("Expected AppUpdateError.httpError(statusCode: 500)")
        } catch let error as AppUpdateError {
            XCTAssertEqual(error, .httpError(statusCode: 500))
        }
    }
}
