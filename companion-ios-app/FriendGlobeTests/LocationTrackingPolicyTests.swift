import Foundation
import XCTest
@testable import FriendGlobe

final class LocationTrackingPolicyTests: XCTestCase {
    private let baseLat = 28.6139
    private let baseLng = 77.2090

    /// Shifts latitude north by approximately `meters` using Earth's mean radius.
    private func shiftedSample(
        metersNorth: Double,
        speedMps: Double = 0,
        bearingDeg: Double = 0,
        accuracyM: Double = 10,
        timestampMs: Int64
    ) -> LocationSample {
        let deltaLat = (metersNorth / 6_371_000.0) * (180.0 / .pi)
        return LocationSample(
            lat: baseLat + deltaLat,
            lng: baseLng,
            speedMps: speedMps,
            bearingDeg: bearingDeg,
            accuracyM: accuracyM,
            timestampMs: timestampMs
        )
    }

    func testConstantsMatchAndroidParity() {
        XCTAssertEqual(LocationTrackingPolicy.movingIntervalMs, 1_000)
        XCTAssertEqual(LocationTrackingPolicy.idleIntervalMs, 30_000)
        XCTAssertEqual(LocationTrackingPolicy.idleHeartbeatMs, 30_000)
        XCTAssertEqual(LocationTrackingPolicy.movingSpeedKmh, 3.0)
        XCTAssertEqual(LocationTrackingPolicy.fastSpeedKmh, 12.0)
        XCTAssertEqual(LocationTrackingPolicy.movingCooldownMs, 90_000)
        XCTAssertEqual(LocationTrackingPolicy.minDistanceMeters, 2.5)
        XCTAssertEqual(LocationTrackingPolicy.reliableAccuracyMeters, 35.0)
        XCTAssertEqual(LocationTrackingPolicy.driftFactor, 0.85)
        XCTAssertEqual(LocationTrackingPolicy.driftMinMeters, 14.0)
        XCTAssertEqual(LocationTrackingPolicy.driftMaxMeters, 40.0)
    }

    func testDistanceMetersKnownVectors() {
        let zero = LocationTrackingPolicy.distanceMeters(
            lat1: baseLat, lon1: baseLng,
            lat2: baseLat, lon2: baseLng
        )
        XCTAssertEqual(zero, 0.0, accuracy: 1e-6)

        let oneDegEquator = LocationTrackingPolicy.distanceMeters(
            lat1: 0.0, lon1: 0.0,
            lat2: 0.0, lon2: 1.0
        )
        XCTAssertEqual(oneDegEquator, 111_194.9266, accuracy: 0.5)

        let delhiStep = LocationTrackingPolicy.distanceMeters(
            lat1: 28.6139, lon1: 77.2090,
            lat2: 28.6239, lon2: 77.2090
        )
        XCTAssertEqual(delhiStep, 1_111.9493, accuracy: 0.5)

        // Antipodal points exercise the [0, 1] clamp before sqrt.
        let antipodal = LocationTrackingPolicy.distanceMeters(
            lat1: 0.0, lon1: 0.0,
            lat2: 0.0, lon2: 180.0
        )
        XCTAssertTrue(antipodal.isFinite)
        XCTAssertEqual(antipodal, .pi * 6_371_000.0, accuracy: 1.0)
    }

    func testHasCachedCoordinatesValidation() {
        XCTAssertFalse(LocationTrackingPolicy.hasCachedCoordinates(lat: 0.0, lng: 0.0))
        XCTAssertFalse(LocationTrackingPolicy.hasCachedCoordinates(lat: -0.0, lng: 0.0))
        XCTAssertFalse(LocationTrackingPolicy.hasCachedCoordinates(lat: 90.001, lng: 0.0))
        XCTAssertFalse(LocationTrackingPolicy.hasCachedCoordinates(lat: -90.001, lng: 0.0))
        XCTAssertFalse(LocationTrackingPolicy.hasCachedCoordinates(lat: 0.0, lng: 180.001))
        XCTAssertFalse(LocationTrackingPolicy.hasCachedCoordinates(lat: 0.0, lng: -180.001))
        XCTAssertFalse(LocationTrackingPolicy.hasCachedCoordinates(lat: .nan, lng: 77.2))
        XCTAssertFalse(LocationTrackingPolicy.hasCachedCoordinates(lat: 28.6, lng: .nan))
        XCTAssertFalse(LocationTrackingPolicy.hasCachedCoordinates(lat: .infinity, lng: 77.2))
        XCTAssertFalse(LocationTrackingPolicy.hasCachedCoordinates(lat: -.infinity, lng: 77.2))
        XCTAssertFalse(LocationTrackingPolicy.hasCachedCoordinates(lat: 28.6, lng: .infinity))
        XCTAssertFalse(LocationTrackingPolicy.hasCachedCoordinates(lat: 28.6, lng: -.infinity))

        XCTAssertTrue(LocationTrackingPolicy.hasCachedCoordinates(lat: baseLat, lng: baseLng))
        XCTAssertTrue(LocationTrackingPolicy.hasCachedCoordinates(lat: 0.0, lng: 10.0))
        XCTAssertTrue(LocationTrackingPolicy.hasCachedCoordinates(lat: 10.0, lng: 0.0))
        XCTAssertTrue(LocationTrackingPolicy.hasCachedCoordinates(lat: 90.0, lng: 180.0))
        XCTAssertTrue(LocationTrackingPolicy.hasCachedCoordinates(lat: -90.0, lng: -180.0))
    }

    func testNextHeartbeatDelayMs() {
        // Never pushed
        XCTAssertEqual(LocationTrackingPolicy.nextHeartbeatDelayMs(lastPushMs: 0, nowMs: 50_000, intervalMs: 30_000), 0)
        XCTAssertEqual(LocationTrackingPolicy.nextHeartbeatDelayMs(lastPushMs: -5, nowMs: 50_000, intervalMs: 30_000), 0)

        // Partial remaining
        XCTAssertEqual(LocationTrackingPolicy.nextHeartbeatDelayMs(lastPushMs: 10_000, nowMs: 25_000, intervalMs: 30_000), 15_000)

        // Overdue (exact boundary and past boundary)
        XCTAssertEqual(LocationTrackingPolicy.nextHeartbeatDelayMs(lastPushMs: 10_000, nowMs: 40_000, intervalMs: 30_000), 0)
        XCTAssertEqual(LocationTrackingPolicy.nextHeartbeatDelayMs(lastPushMs: 10_000, nowMs: 60_000, intervalMs: 30_000), 0)

        // Negative clock delta clamps elapsed to 0
        XCTAssertEqual(LocationTrackingPolicy.nextHeartbeatDelayMs(lastPushMs: 50_000, nowMs: 40_000, intervalMs: 30_000), 30_000)

        // Floor at 1_000 ms
        XCTAssertEqual(LocationTrackingPolicy.nextHeartbeatDelayMs(lastPushMs: 10_000, nowMs: 39_600, intervalMs: 30_000), 1_000)
        XCTAssertEqual(LocationTrackingPolicy.nextHeartbeatDelayMs(lastPushMs: 10_000, nowMs: 10_000, intervalMs: 500), 1_000)
    }

    func testEvaluateFirstFixPushesImmediately() {
        let first = shiftedSample(metersNorth: 0, speedMps: 0.4, accuracyM: 12, timestampMs: 1_000_000)
        let decision = LocationTrackingPolicy.evaluate(
            sample: first,
            previousPushed: nil,
            lastPushMs: 0,
            lastMoveMs: 0,
            force: false
        )
        XCTAssertTrue(decision.shouldPush)
        XCTAssertFalse(decision.movingMode)
        XCTAssertEqual(decision.reportedSpeedKmh, 0.0, accuracy: 1e-6)
        XCTAssertEqual(decision.nextLastMoveMs, 0)
    }

    func testEvaluateIndoorJitterSuppressedToZeroAndStaysIdle() {
        let prev = shiftedSample(metersNorth: 0, speedMps: 0, accuracyM: 20, timestampMs: 100_000)
        // driftThreshold = max(14, 20 * 0.85) = 17.0m; move 5m stays inside drift threshold.
        let jitter = shiftedSample(metersNorth: 5, speedMps: 4.5 / 3.6, accuracyM: 20, timestampMs: 105_000)
        let decision = LocationTrackingPolicy.evaluate(
            sample: jitter,
            previousPushed: prev,
            lastPushMs: 100_000,
            lastMoveMs: 0,
            force: false
        )
        XCTAssertFalse(decision.shouldPush)
        XCTAssertFalse(decision.movingMode)
        XCTAssertEqual(decision.reportedSpeedKmh, 0.0, accuracy: 1e-6)
        XCTAssertEqual(decision.nextLastMoveMs, 0)
    }

    func testEvaluateReliableSpeedWithRealDisplacementEntersMoving() {
        let prev = shiftedSample(metersNorth: 0, accuracyM: 10, timestampMs: 100_000)
        // accuracyM = 10 <= 35 (reliable), driftThreshold = 14.0m, moved 20m, speed = 3.24 km/h >= 3.0.
        let moving = shiftedSample(metersNorth: 20, speedMps: 0.9, accuracyM: 10, timestampMs: 102_000)
        let decision = LocationTrackingPolicy.evaluate(
            sample: moving,
            previousPushed: prev,
            lastPushMs: 100_000,
            lastMoveMs: 0,
            force: false
        )
        XCTAssertTrue(decision.shouldPush)
        XCTAssertTrue(decision.movingMode)
        XCTAssertEqual(decision.reportedSpeedKmh, 3.24, accuracy: 1e-6)
        XCTAssertEqual(decision.nextLastMoveMs, 102_000)
    }

    func testEvaluateUnreliableSpeedWithoutDisplacementStaysIdle() {
        let prev = shiftedSample(metersNorth: 0, accuracyM: 50, timestampMs: 100_000)
        // accuracyM = 50 > 35 (unreliable), driftThreshold clamped to 40.0m, moved 5m < 40m.
        let sample = shiftedSample(metersNorth: 5, speedMps: 3.5 / 3.6, accuracyM: 50, timestampMs: 105_000)
        let decision = LocationTrackingPolicy.evaluate(
            sample: sample,
            previousPushed: prev,
            lastPushMs: 100_000,
            lastMoveMs: 0,
            force: false
        )
        XCTAssertFalse(decision.shouldPush)
        XCTAssertFalse(decision.movingMode)
        XCTAssertEqual(decision.reportedSpeedKmh, 0.0, accuracy: 1e-6)
        XCTAssertEqual(decision.nextLastMoveMs, 0)
    }

    func testEvaluateFastSpeedEntersMovingWithoutPriorFix() {
        let fast = shiftedSample(metersNorth: 0, speedMps: 12.0 / 3.6, accuracyM: 80, timestampMs: 200_000)
        let decision = LocationTrackingPolicy.evaluate(
            sample: fast,
            previousPushed: nil,
            lastPushMs: 0,
            lastMoveMs: 0,
            force: false
        )
        XCTAssertTrue(decision.shouldPush)
        XCTAssertTrue(decision.movingMode)
        XCTAssertEqual(decision.reportedSpeedKmh, 12.0, accuracy: 1e-6)
        XCTAssertEqual(decision.nextLastMoveMs, 200_000)
    }

    func testEvaluateMovingCooldownWindow() {
        let prev = shiftedSample(metersNorth: 0, accuracyM: 10, timestampMs: 100_000)
        let stillMoving = shiftedSample(metersNorth: 0.5, speedMps: 0, accuracyM: 10, timestampMs: 189_999)
        let withinCooldown = LocationTrackingPolicy.evaluate(
            sample: stillMoving,
            previousPushed: prev,
            lastPushMs: 188_000,
            lastMoveMs: 100_000,
            force: false
        )
        XCTAssertTrue(withinCooldown.movingMode)
        XCTAssertEqual(withinCooldown.nextLastMoveMs, 100_000)

        let expiredSample = shiftedSample(metersNorth: 0.5, speedMps: 0, accuracyM: 10, timestampMs: 190_000)
        let afterCooldown = LocationTrackingPolicy.evaluate(
            sample: expiredSample,
            previousPushed: prev,
            lastPushMs: 188_000,
            lastMoveMs: 100_000,
            force: false
        )
        XCTAssertFalse(afterCooldown.movingMode)
        XCTAssertFalse(afterCooldown.shouldPush)
    }

    func testEvaluateMovingIntervalAndDistanceGating() {
        let prev = shiftedSample(metersNorth: 0, accuracyM: 10, timestampMs: 100_000)

        // Too soon (999 ms) even with >= 2.5m movement
        let tooSoon = shiftedSample(metersNorth: 3.0, speedMps: 0, accuracyM: 10, timestampMs: 100_999)
        XCTAssertFalse(
            LocationTrackingPolicy.evaluate(
                sample: tooSoon,
                previousPushed: prev,
                lastPushMs: 100_000,
                lastMoveMs: 100_000,
                force: false
            ).shouldPush
        )

        // Enough distance (3.0m) and interval (1_000ms)
        let pushReady = shiftedSample(metersNorth: 3.0, speedMps: 0, accuracyM: 10, timestampMs: 101_000)
        let pushDecision = LocationTrackingPolicy.evaluate(
            sample: pushReady,
            previousPushed: prev,
            lastPushMs: 100_000,
            lastMoveMs: 100_000,
            force: false
        )
        XCTAssertTrue(pushDecision.shouldPush)
        XCTAssertTrue(pushDecision.movingMode)

        // Enough interval (1_000ms) with < 2.5m movement still pushes via moving-mode minPushGap heartbeat (1_000ms).
        let tooClose = shiftedSample(metersNorth: 2.0, speedMps: 0, accuracyM: 10, timestampMs: 101_000)
        let movingHeartbeat = LocationTrackingPolicy.evaluate(
            sample: tooClose,
            previousPushed: prev,
            lastPushMs: 100_000,
            lastMoveMs: 100_000,
            force: false
        )
        XCTAssertTrue(movingHeartbeat.shouldPush)
        XCTAssertTrue(movingHeartbeat.movingMode)
    }

    func testEvaluateIdleGatingAndForceBypass() {
        let prev = shiftedSample(metersNorth: 0, accuracyM: 10, timestampMs: 100_000)

        let beforeHeartbeat = shiftedSample(metersNorth: 1.0, speedMps: 0, accuracyM: 10, timestampMs: 129_999)
        XCTAssertFalse(
            LocationTrackingPolicy.evaluate(
                sample: beforeHeartbeat,
                previousPushed: prev,
                lastPushMs: 100_000,
                lastMoveMs: 0,
                force: false
            ).shouldPush
        )

        let atHeartbeat = shiftedSample(metersNorth: 1.0, speedMps: 0, accuracyM: 10, timestampMs: 130_000)
        XCTAssertTrue(
            LocationTrackingPolicy.evaluate(
                sample: atHeartbeat,
                previousPushed: prev,
                lastPushMs: 100_000,
                lastMoveMs: 0,
                force: false
            ).shouldPush
        )

        let forced = shiftedSample(metersNorth: 0.2, speedMps: 0, accuracyM: 10, timestampMs: 100_500)
        XCTAssertTrue(
            LocationTrackingPolicy.evaluate(
                sample: forced,
                previousPushed: prev,
                lastPushMs: 100_000,
                lastMoveMs: 0,
                force: true
            ).shouldPush
        )
    }

    func testEvaluateFallbackAccuracyAndDriftClamping() {
        let prev = shiftedSample(metersNorth: 0, accuracyM: 10, timestampMs: 100_000)

        // Invalid accuracy falls back to 15.0 (reliable, driftThreshold = max(14.0, 12.75) = 14.0m).
        let badAccSmallMove = shiftedSample(metersNorth: 13.0, speedMps: .nan, accuracyM: -1.0, timestampMs: 102_000)
        let smallDecision = LocationTrackingPolicy.evaluate(
            sample: badAccSmallMove,
            previousPushed: prev,
            lastPushMs: 100_000,
            lastMoveMs: 0,
            force: false
        )
        XCTAssertFalse(smallDecision.movingMode)
        XCTAssertEqual(smallDecision.reportedSpeedKmh, 0.0, accuracy: 1e-6)

        // High accuracy (30m -> driftThreshold = 25.5m) suppresses 25m and accepts 26m.
        let drift25 = shiftedSample(metersNorth: 25.0, speedMps: 0, accuracyM: 30.0, timestampMs: 102_000)
        XCTAssertFalse(
            LocationTrackingPolicy.evaluate(
                sample: drift25,
                previousPushed: prev,
                lastPushMs: 100_000,
                lastMoveMs: 0,
                force: false
            ).movingMode
        )

        let drift26 = shiftedSample(metersNorth: 26.0, speedMps: 0, accuracyM: 30.0, timestampMs: 102_000)
        XCTAssertTrue(
            LocationTrackingPolicy.evaluate(
                sample: drift26,
                previousPushed: prev,
                lastPushMs: 100_000,
                lastMoveMs: 0,
                force: false
            ).movingMode
        )

        // Non-zero speed >= 10 km/h is preserved even when movingNow and realDisplacement are false.
        let midSpeedUnreliable = shiftedSample(metersNorth: 2.0, speedMps: 10.5 / 3.6, accuracyM: 50.0, timestampMs: 102_000)
        let preserved = LocationTrackingPolicy.evaluate(
            sample: midSpeedUnreliable,
            previousPushed: prev,
            lastPushMs: 100_000,
            lastMoveMs: 0,
            force: false
        )
        XCTAssertFalse(preserved.movingMode)
        XCTAssertEqual(preserved.reportedSpeedKmh, 10.5, accuracy: 1e-6)
    }

    func testExitGeofenceConstantsAndRecenterLogic() {
        XCTAssertEqual(LocationTrackingPolicy.exitGeofenceRadiusMeters, 150.0)
        XCTAssertEqual(LocationTrackingPolicy.exitGeofenceRecenterMeters, 75.0)
        XCTAssertEqual(LocationTrackingPolicy.exitGeofenceMaxAccuracyMeters, 100.0)

        // Invalid current coordinates never register a region.
        XCTAssertFalse(
            LocationTrackingPolicy.shouldUpdateExitGeofence(
                centerLat: nil,
                centerLng: nil,
                currentLat: 0.0,
                currentLng: 0.0,
                accuracyM: 10
            )
        )
        XCTAssertFalse(
            LocationTrackingPolicy.shouldUpdateExitGeofence(
                centerLat: baseLat,
                centerLng: baseLng,
                currentLat: .nan,
                currentLng: baseLng,
                accuracyM: 10
            )
        )

        // No existing center -> register immediately even with coarse initial fix.
        XCTAssertTrue(
            LocationTrackingPolicy.shouldUpdateExitGeofence(
                centerLat: nil,
                centerLng: nil,
                currentLat: baseLat,
                currentLng: baseLng,
                accuracyM: 250
            )
        )

        let moved40 = shiftedSample(metersNorth: 40, timestampMs: 1_000)
        XCTAssertFalse(
            LocationTrackingPolicy.shouldUpdateExitGeofence(
                centerLat: baseLat,
                centerLng: baseLng,
                currentLat: moved40.lat,
                currentLng: moved40.lng,
                accuracyM: 15
            )
        )

        let moved74 = shiftedSample(metersNorth: 74, timestampMs: 2_000)
        XCTAssertFalse(
            LocationTrackingPolicy.shouldUpdateExitGeofence(
                centerLat: baseLat,
                centerLng: baseLng,
                currentLat: moved74.lat,
                currentLng: moved74.lng,
                accuracyM: 15
            )
        )

        let moved76 = shiftedSample(metersNorth: 76, timestampMs: 2_500)
        XCTAssertTrue(
            LocationTrackingPolicy.shouldUpdateExitGeofence(
                centerLat: baseLat,
                centerLng: baseLng,
                currentLat: moved76.lat,
                currentLng: moved76.lng,
                accuracyM: 15
            )
        )

        // Coarse fixes do not replace an established geofence center.
        let moved200 = shiftedSample(metersNorth: 200, timestampMs: 3_000)
        XCTAssertFalse(
            LocationTrackingPolicy.shouldUpdateExitGeofence(
                centerLat: baseLat,
                centerLng: baseLng,
                currentLat: moved200.lat,
                currentLng: moved200.lng,
                accuracyM: 120
            )
        )
    }

    func testClampedGeofenceRadius() {
        XCTAssertEqual(LocationTrackingPolicy.clampedGeofenceRadius(maxAllowed: 100_000, desired: 150), 150)
        XCTAssertEqual(LocationTrackingPolicy.clampedGeofenceRadius(maxAllowed: 80, desired: 150), 80)
        XCTAssertNil(LocationTrackingPolicy.clampedGeofenceRadius(maxAllowed: -1, desired: 150))
        XCTAssertNil(LocationTrackingPolicy.clampedGeofenceRadius(maxAllowed: 0, desired: 150))
        XCTAssertNil(LocationTrackingPolicy.clampedGeofenceRadius(maxAllowed: .nan, desired: 150))
        XCTAssertNil(LocationTrackingPolicy.clampedGeofenceRadius(maxAllowed: .infinity, desired: 150))
        XCTAssertNil(LocationTrackingPolicy.clampedGeofenceRadius(maxAllowed: 1_000, desired: 0))
    }
}
