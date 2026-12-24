import Foundation

struct LocationSample: Equatable, Sendable {
    let lat: Double
    let lng: Double
    let speedMps: Double
    let bearingDeg: Double
    let accuracyM: Double
    let timestampMs: Int64

    init(
        lat: Double,
        lng: Double,
        speedMps: Double,
        bearingDeg: Double,
        accuracyM: Double,
        timestampMs: Int64
    ) {
        self.lat = lat
        self.lng = lng
        self.speedMps = speedMps
        self.bearingDeg = bearingDeg
        self.accuracyM = accuracyM
        self.timestampMs = timestampMs
    }
}

struct LocationDecision: Equatable, Sendable {
    let shouldPush: Bool
    let movingMode: Bool
    let reportedSpeedKmh: Double
    let nextLastMoveMs: Int64

    init(
        shouldPush: Bool,
        movingMode: Bool,
        reportedSpeedKmh: Double,
        nextLastMoveMs: Int64
    ) {
        self.shouldPush = shouldPush
        self.movingMode = movingMode
        self.reportedSpeedKmh = reportedSpeedKmh
        self.nextLastMoveMs = nextLastMoveMs
    }
}

/// Pure Foundation port of Android's adaptive location tracking policy.
enum LocationTrackingPolicy {
    static let movingIntervalMs: Int64 = 1_000
    static let idleIntervalMs: Int64 = 30_000
    static let idleHeartbeatMs: Int64 = 30_000
    static let movingSpeedKmh: Double = 3.0
    static let fastSpeedKmh: Double = 12.0
    static let movingCooldownMs: Int64 = 90_000
    static let minDistanceMeters: Double = 2.5
    static let reliableAccuracyMeters: Double = 35.0
    static let driftFactor: Double = 0.85
    static let driftMinMeters: Double = 14.0
    static let driftMaxMeters: Double = 40.0
    static let exitGeofenceRadiusMeters: Double = 150.0
    static let exitGeofenceRecenterMeters: Double = 75.0
    static let exitGeofenceMaxAccuracyMeters: Double = 100.0

    private static let earthRadiusMeters: Double = 6_371_000.0
    private static let fallbackAccuracyMeters: Double = 15.0
    private static let jitterSpeedCutoffKmh: Double = 10.0
    private static let minHeartbeatDelayMs: Int64 = 1_000

    static func distanceMeters(
        lat1: Double,
        lon1: Double,
        lat2: Double,
        lon2: Double
    ) -> Double {
        let dLat = (lat2 - lat1) * .pi / 180.0
        let dLon = (lon2 - lon1) * .pi / 180.0
        let phi1 = lat1 * .pi / 180.0
        let phi2 = lat2 * .pi / 180.0
        let sinDLat = sin(dLat / 2.0)
        let sinDLon = sin(dLon / 2.0)
        let rawA = sinDLat * sinDLat + cos(phi1) * cos(phi2) * sinDLon * sinDLon
        let a = min(1.0, max(0.0, rawA))
        let c = 2.0 * atan2(sqrt(a), sqrt(1.0 - a))
        return earthRadiusMeters * c
    }

    static func hasCachedCoordinates(lat: Double, lng: Double) -> Bool {
        guard lat.isFinite, lng.isFinite else { return false }
        guard (-90.0...90.0).contains(lat), (-180.0...180.0).contains(lng) else { return false }
        return !(lat == 0.0 && lng == 0.0)
    }

    static func nextHeartbeatDelayMs(
        lastPushMs: Int64,
        nowMs: Int64,
        intervalMs: Int64
    ) -> Int64 {
        guard lastPushMs > 0 else { return 0 }
        let elapsed = max(0, nowMs - lastPushMs)
        if elapsed >= intervalMs {
            return 0
        }
        return max(minHeartbeatDelayMs, intervalMs - elapsed)
    }

    static func shouldUpdateExitGeofence(
        centerLat: Double?,
        centerLng: Double?,
        currentLat: Double,
        currentLng: Double,
        accuracyM: Double,
        recenterMeters: Double = exitGeofenceRecenterMeters,
        maxAccuracyMeters: Double = exitGeofenceMaxAccuracyMeters
    ) -> Bool {
        guard hasCachedCoordinates(lat: currentLat, lng: currentLng) else { return false }
        guard let centerLat, let centerLng,
              hasCachedCoordinates(lat: centerLat, lng: centerLng) else {
            return true
        }
        let validAccuracy = accuracyM.isFinite && accuracyM >= 0
        guard validAccuracy, accuracyM <= maxAccuracyMeters else { return false }
        let moved = distanceMeters(
            lat1: centerLat,
            lon1: centerLng,
            lat2: currentLat,
            lon2: currentLng
        )
        return moved >= recenterMeters
    }

    static func clampedGeofenceRadius(
        maxAllowed: Double,
        desired: Double = exitGeofenceRadiusMeters
    ) -> Double? {
        guard desired.isFinite, desired > 0 else { return nil }
        guard maxAllowed.isFinite, maxAllowed > 0 else { return nil }
        return min(maxAllowed, desired)
    }

    static func evaluate(
        sample: LocationSample,
        previousPushed: LocationSample?,
        lastPushMs: Int64,
        lastMoveMs: Int64,
        force: Bool
    ) -> LocationDecision {
        let accuracyM = (sample.accuracyM.isFinite && sample.accuracyM > 0)
            ? sample.accuracyM
            : fallbackAccuracyMeters
        let reliableFix = accuracyM <= reliableAccuracyMeters
        let driftThresholdM = min(driftMaxMeters, max(driftMinMeters, accuracyM * driftFactor))
        let rawSpeedKmh = (sample.speedMps.isFinite && sample.speedMps >= 0)
            ? sample.speedMps * 3.6
            : 0.0
        let movedMeters = previousPushed.map {
            distanceMeters(lat1: $0.lat, lon1: $0.lng, lat2: sample.lat, lon2: sample.lng)
        } ?? Double.greatestFiniteMagnitude
        let realDisplacement = previousPushed != nil && movedMeters >= driftThresholdM
        let movingNow = (reliableFix && rawSpeedKmh >= movingSpeedKmh && realDisplacement)
            || rawSpeedKmh >= fastSpeedKmh
            || realDisplacement
        let reportedSpeedKmh = (!movingNow && !realDisplacement && rawSpeedKmh < jitterSpeedCutoffKmh)
            ? 0.0
            : rawSpeedKmh
        let nextLastMoveMs = movingNow ? sample.timestampMs : lastMoveMs
        let stayInMovingMode = movingNow
            || (nextLastMoveMs > 0 && (sample.timestampMs - nextLastMoveMs) < movingCooldownMs)
        let minPushGap = stayInMovingMode ? movingIntervalMs : idleIntervalMs
        let movedEnough = previousPushed == nil
            || (stayInMovingMode && movedMeters >= minDistanceMeters)
        let elapsedSincePush = sample.timestampMs - lastPushMs
        let fastInterval = movedEnough && (elapsedSincePush >= movingIntervalMs)
        let heartbeatDue = elapsedSincePush >= minPushGap
        let shouldPush = force || fastInterval || heartbeatDue

        return LocationDecision(
            shouldPush: shouldPush,
            movingMode: stayInMovingMode,
            reportedSpeedKmh: reportedSpeedKmh,
            nextLastMoveMs: nextLastMoveMs
        )
    }
}
