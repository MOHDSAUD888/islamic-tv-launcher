import BackgroundTasks
import Combine
import CoreLocation
import Foundation
import UIKit
import UserNotifications

/// Coordinates adaptive CoreLocation tracking, telemetry debouncing, idle heartbeats,
/// BGAppRefresh scheduling, and `/syncRequests` SSE replies.
final class LocationTrackingManager: NSObject, ObservableObject, CLLocationManagerDelegate, UNUserNotificationCenterDelegate {
    static let bgRefreshIdentifier = "com.gathin.friendglobe.refresh"
    static let exitGeofenceIdentifier = "com.gathin.friendglobe.exit_geofence"
    static let gpsOffNotificationId = "friendglobe_gps_off"
    static let tvPingNotificationId = "friendglobe_tv_ping"

    private static let bgRefreshIntervalSeconds: TimeInterval = 15 * 60
    private static let statusDebounceSeconds: TimeInterval = 0.8
    private static let syncFallbackDelaySeconds: TimeInterval = 8.0
    private static let syncPollMinIntervalMs: Int64 = 15_000
    private static let syncPollMaxAgeMs: Int64 = 120_000
    private static let idleDistanceFilterMeters: CLLocationDistance = kCLDistanceFilterNone
    private static let pushBackgroundTaskName = "FriendGlobePush"
    private static let wakeBackgroundTaskName = "FriendGlobeWake"

    private static let registrationLock = NSLock()
    private static var isBgTaskRegistered = false

    @Published private(set) var authorizationStatus: CLAuthorizationStatus
    @Published private(set) var accuracyAuthorization: CLAccuracyAuthorization
    @Published private(set) var isLowPowerMode: Bool
    @Published private(set) var notificationsAuthorized: Bool = false
    @Published private(set) var backgroundRefreshAvailable: Bool
    @Published private(set) var lastStatusMessage: String?
    @Published private(set) var isTracking: Bool = false

    private let locationManager: CLLocationManager
    private let telemetryReader: DeviceTelemetryReader
    private let notificationCenter: UNUserNotificationCenter

    private var sessionStore: SessionStore?
    private var rtdbClient: FirebaseRTDBClient?

    private var observers: [NSObjectProtocol] = []
    private var heartbeatTimer: Timer?
    private var statusDebounceWorkItem: DispatchWorkItem?
    private var syncFallbackWorkItem: DispatchWorkItem?
    private var syncListenerChain: Task<Void, Never>?
    private var syncListenerDesired: Bool = false
    private var syncListenerEpoch: Int = 0
    private var syncListenerActive: Bool = false

    private var previousPushed: LocationSample?
    private var lastKnownSample: LocationSample?
    private var lastReportedSpeedKmh: Double = 0
    private var lastPushMs: Int64 = 0
    private var lastMoveMs: Int64 = 0
    private var lastSyncPollMs: Int64 = 0
    private var currentMovingMode: Bool = false
    private var isUsingBestAccuracy: Bool?
    private var pendingSyncBoostActive: Bool = false
    private var forceNextFix: Bool = false
    private var lastGeofenceCenter: (lat: Double, lng: Double)?
    private var pendingWakeBgTask: BackgroundTaskBox?

    init(
        locationManager: CLLocationManager = CLLocationManager(),
        telemetryReader: DeviceTelemetryReader = DeviceTelemetryReader(),
        notificationCenter: UNUserNotificationCenter = .current()
    ) {
        self.locationManager = locationManager
        self.telemetryReader = telemetryReader
        self.notificationCenter = notificationCenter
        self.authorizationStatus = locationManager.authorizationStatus
        self.accuracyAuthorization = locationManager.accuracyAuthorization
        self.isLowPowerMode = ProcessInfo.processInfo.isLowPowerModeEnabled
        self.backgroundRefreshAvailable = Thread.isMainThread
            ? UIApplication.shared.backgroundRefreshStatus == .available
            : false
        super.init()

        self.locationManager.delegate = self
        if !Thread.isMainThread {
            DispatchQueue.main.async { [weak self] in
                self?.refreshSystemFlags()
            }
        }
        installObservers()
        refreshNotificationAuthorization()
    }

    deinit {
        heartbeatTimer?.invalidate()
        statusDebounceWorkItem?.cancel()
        syncFallbackWorkItem?.cancel()
        pendingWakeBgTask?.end()
        telemetryReader.onStatusChanged = nil
        telemetryReader.stop()
        let center = NotificationCenter.default
        for observer in observers {
            center.removeObserver(observer)
        }
    }

    func configure(sessionStore: SessionStore, rtdbClient: FirebaseRTDBClient) {
        runOnMain { [weak self] in
            guard let self else { return }
            self.sessionStore = sessionStore
            self.rtdbClient = rtdbClient
            self.telemetryReader.onStatusChanged = { [weak self] in
                self?.scheduleDebouncedStatusPush()
            }
            if self.notificationCenter.delegate == nil {
                self.notificationCenter.delegate = self
            }
            self.refreshSystemFlags()
            self.telemetryReader.refreshGpsEnabled()
        }
    }

    /// Must be called before the app finishes launching. Guarded to stay strictly idempotent.
    func registerBackgroundTask() {
        Self.registrationLock.lock()
        guard !Self.isBgTaskRegistered else {
            Self.registrationLock.unlock()
            return
        }
        Self.isBgTaskRegistered = true
        Self.registrationLock.unlock()

        guard Self.hasBGTaskIdentifier else { return }

        let registered = BGTaskScheduler.shared.register(
            forTaskWithIdentifier: Self.bgRefreshIdentifier,
            using: nil
        ) { [weak self] task in
            guard let refreshTask = task as? BGAppRefreshTask else {
                task.setTaskCompleted(success: false)
                return
            }
            guard let self else {
                refreshTask.setTaskCompleted(success: false)
                return
            }
            self.handleBackgroundRefresh(refreshTask)
        }
        if !registered {
            Self.registrationLock.lock()
            Self.isBgTaskRegistered = false
            Self.registrationLock.unlock()
        }
    }

    func scheduleBackgroundRefresh() {
        guard Self.hasBGTaskIdentifier else { return }
        guard sessionStore?.loadProfile()?.isSharingLocation == true else { return }

        runOnMain {
            guard UIApplication.shared.backgroundRefreshStatus == .available else { return }
            let request = BGAppRefreshTaskRequest(identifier: Self.bgRefreshIdentifier)
            request.earliestBeginDate = Date(timeIntervalSinceNow: Self.bgRefreshIntervalSeconds)
            do {
                try BGTaskScheduler.shared.submit(request)
            } catch {
                // Simulator and restricted devices return BGTaskSchedulerErrorDomain errors; ignore non-fatally.
            }
        }
    }

    func requestForegroundLocation() {
        runOnMain { [weak self] in
            guard let self else { return }
            let status = self.locationManager.authorizationStatus
            if status == .notDetermined {
                self.locationManager.requestWhenInUseAuthorization()
            } else if status == .denied || status == .restricted {
                self.lastStatusMessage = "Location permission is disabled. Open Settings to enable access."
            }
        }
    }

    func requestAlwaysLocation() {
        runOnMain { [weak self] in
            guard let self else { return }
            switch self.locationManager.authorizationStatus {
            case .notDetermined:
                self.locationManager.requestWhenInUseAuthorization()
                self.lastStatusMessage = "Allow While Using first, then upgrade to Always for background updates."
            case .authorizedWhenInUse:
                self.locationManager.requestAlwaysAuthorization()
            case .authorizedAlways:
                self.lastStatusMessage = "Always location access is enabled."
            case .denied, .restricted:
                self.lastStatusMessage = "Location permission is disabled. Open Settings to enable Always access."
            @unknown default:
                self.locationManager.requestWhenInUseAuthorization()
            }
        }
    }

    func requestNotificationPermission() {
        notificationCenter.requestAuthorization(options: [.alert, .sound, .badge]) { [weak self] granted, _ in
            guard let self else { return }
            self.sessionStore?.setNotificationsPrompted(true)
            DispatchQueue.main.async {
                self.notificationsAuthorized = granted
                if !granted {
                    self.lastStatusMessage = "Notifications are off — enable them to see TV ping alerts."
                }
            }
        }
    }

    func handleAppLaunchFromLocation() {
        runOnMain { [weak self] in
            guard let self else { return }
            guard let profile = self.sessionStore?.loadProfile(), profile.isSharingLocation else { return }
            let status = self.locationManager.authorizationStatus
            guard Self.isAuthorized(status) else { return }
            self.startTracking()
        }
    }

    func startTracking(registerGeofenceFromCache: Bool = true) {
        runOnMain { [weak self] in
            guard let self else { return }
            let status = self.locationManager.authorizationStatus
            self.authorizationStatus = status
            self.accuracyAuthorization = self.locationManager.accuracyAuthorization
            guard Self.isAuthorized(status) else {
                self.lastStatusMessage = "Grant location permission to start live sharing."
                return
            }

            if self.isTracking {
                self.ensureRuntimeComponentsActive(registerGeofenceFromCache: registerGeofenceFromCache)
                return
            }

            self.isTracking = true
            self.previousPushed = nil
            self.lastPushMs = 0
            self.lastMoveMs = 0
            self.lastSyncPollMs = 0
            self.currentMovingMode = false
            self.isUsingBestAccuracy = nil
            self.pendingSyncBoostActive = false
            self.forceNextFix = false

            self.configureLocationManagerForBackground()
            self.applyAccuracyMode(moving: false, forceBest: false)
            self.telemetryReader.start()
            self.telemetryReader.refreshGpsEnabled()

            self.locationManager.startUpdatingLocation()
            if CLLocationManager.significantLocationChangeMonitoringAvailable() {
                self.locationManager.startMonitoringSignificantLocationChanges()
            }
            self.configureBackgroundRecoveryMonitors(registerGeofenceFromCache: registerGeofenceFromCache)

            self.startSyncListener()
            self.scheduleHeartbeatTimer()
            self.scheduleBackgroundRefresh()
            self.refreshNotificationAuthorization()
            self.refreshSystemFlags()

            if status == .authorizedAlways {
                self.lastStatusMessage = "Live tracking active"
            } else {
                self.lastStatusMessage = "While In Use active — allow Always for reliable background sync"
            }
        }
    }

    func stopTracking() {
        runOnMain { [weak self] in
            guard let self else { return }
            self.isTracking = false
            self.heartbeatTimer?.invalidate()
            self.heartbeatTimer = nil
            self.statusDebounceWorkItem?.cancel()
            self.statusDebounceWorkItem = nil
            self.syncFallbackWorkItem?.cancel()
            self.syncFallbackWorkItem = nil

            self.previousPushed = nil
            self.lastPushMs = 0
            self.lastMoveMs = 0
            self.lastSyncPollMs = 0
            self.currentMovingMode = false
            self.isUsingBestAccuracy = nil
            self.pendingSyncBoostActive = false
            self.forceNextFix = false
            self.endPendingWakeBackgroundTask()

            self.locationManager.stopUpdatingLocation()
            self.locationManager.stopMonitoringSignificantLocationChanges()
            self.stopBackgroundRecoveryMonitors()
            self.telemetryReader.stop()

            if Self.hasBGTaskIdentifier {
                BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: Self.bgRefreshIdentifier)
            }

            self.stopSyncListener()
            self.lastStatusMessage = "Location sharing paused"
        }
    }

    func syncNow() async {
        _ = await syncNowWithResult()
    }

    func handleNotificationResponse(_ response: UNNotificationResponse) {
        handleNotificationTap(
            identifier: response.notification.request.identifier,
            userInfo: response.notification.request.content.userInfo
        )
    }

    func handleNotificationTap(identifier: String, userInfo: [AnyHashable: Any]) {
        guard identifier == Self.gpsOffNotificationId || (userInfo["kind"] as? String) == "gps_off" else {
            return
        }
        runOnMain {
            let rawURL = (userInfo["actionURL"] as? String) ?? UIApplication.openSettingsURLString
            guard let url = URL(string: rawURL), UIApplication.shared.canOpenURL(url) else {
                return
            }
            UIApplication.shared.open(url)
        }
    }

    // MARK: - CLLocationManagerDelegate

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        let status = manager.authorizationStatus
        let accuracy = manager.accuracyAuthorization
        telemetryReader.refreshGpsEnabled()

        runOnMain { [weak self] in
            guard let self else { return }
            self.authorizationStatus = status
            self.accuracyAuthorization = accuracy

            if !Self.isAuthorized(status), self.isTracking {
                self.stopTracking()
                self.lastStatusMessage = "Location access revoked — sharing paused."
            } else if status == .authorizedAlways, self.isTracking {
                self.configureBackgroundRecoveryMonitors(registerGeofenceFromCache: true)
                self.lastStatusMessage = "Live tracking active"
            } else if status == .authorizedWhenInUse, self.isTracking {
                self.stopBackgroundRecoveryMonitors()
            } else if Self.isAuthorized(status),
                      !self.isTracking,
                      self.sessionStore?.loadProfile()?.isSharingLocation == true {
                self.startTracking()
            }
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let location = locations.last(where: { $0.horizontalAccuracy >= 0 }) else { return }
        let lat = location.coordinate.latitude
        let lng = location.coordinate.longitude
        guard LocationTrackingPolicy.hasCachedCoordinates(lat: lat, lng: lng) else { return }

        runOnMain { [weak self] in
            guard let self else { return }
            guard let profile = self.sessionStore?.loadProfile(), profile.isSharingLocation else {
                if self.isTracking {
                    self.stopTracking()
                }
                return
            }

            let nowMs = Self.nowEpochMs()
            let sample = LocationSample(
                lat: lat,
                lng: lng,
                speedMps: (location.speed.isFinite && location.speed >= 0) ? location.speed : 0,
                bearingDeg: (location.course.isFinite && location.course >= 0) ? location.course : 0,
                accuracyM: location.horizontalAccuracy,
                timestampMs: nowMs
            )

            let force = self.forceNextFix
            var consumedWakeTask: BackgroundTaskBox?
            if force {
                self.forceNextFix = false
                self.pendingSyncBoostActive = false
                self.syncFallbackWorkItem?.cancel()
                self.syncFallbackWorkItem = nil
                consumedWakeTask = self.takePendingWakeBackgroundTask()
            }

            let decision = LocationTrackingPolicy.evaluate(
                sample: sample,
                previousPushed: self.previousPushed,
                lastPushMs: self.lastPushMs,
                lastMoveMs: self.lastMoveMs,
                force: force
            )

            self.lastMoveMs = decision.nextLastMoveMs
            self.lastKnownSample = sample
            self.lastReportedSpeedKmh = decision.reportedSpeedKmh
            self.updateExitGeofenceIfNeeded(lat: lat, lng: lng, accuracyM: location.horizontalAccuracy)
            self.pollSyncRequestIfNeeded(nowMs: nowMs)

            if decision.movingMode != self.currentMovingMode || force {
                self.currentMovingMode = decision.movingMode
                self.applyAccuracyMode(moving: decision.movingMode, forceBest: self.pendingSyncBoostActive)
            }

            guard decision.shouldPush else {
                consumedWakeTask?.end()
                return
            }

            let rawTelemetry = self.telemetryReader.read()
            // A valid CoreLocation fix proves Location Services are currently on even before gpsQueue finishes on cold relaunch.
            let telemetry = DeviceTelemetry(
                batteryPct: rawTelemetry.batteryPct,
                charging: rawTelemetry.charging,
                wifiConnected: rawTelemetry.wifiConnected,
                cellConnected: rawTelemetry.cellConnected,
                gpsEnabled: true,
                btConnected: rawTelemetry.btConnected,
                btName: rawTelemetry.btName
            )
            self.previousPushed = sample
            self.lastPushMs = nowMs
            self.persistTelemetry(
                sample: sample,
                speedKmh: decision.reportedSpeedKmh,
                telemetry: telemetry,
                timestampMs: nowMs
            )
            self.scheduleHeartbeatTimer()

            let pushBgTask = BackgroundTaskBox(name: Self.pushBackgroundTaskName)
            pushBgTask.beginIfOnMain()
            Task { [weak self] in
                defer {
                    pushBgTask.end()
                    consumedWakeTask?.end()
                }
                guard let self else { return }
                let ok = await self.pushSnapshot(
                    profile: profile,
                    sample: sample,
                    speedKmh: decision.reportedSpeedKmh,
                    telemetry: telemetry,
                    timestampMs: nowMs,
                    existingBgTask: pushBgTask
                )
                if ok {
                    self.runOnMain { [weak self] in
                        guard let self, self.isTracking else { return }
                        self.lastStatusMessage = decision.movingMode
                            ? "Live tracking active (moving)"
                            : "Live tracking active (idle)"
                    }
                }
            }
        }
    }

    func locationManager(_ manager: CLLocationManager, didExitRegion region: CLRegion) {
        guard region.identifier == Self.exitGeofenceIdentifier else { return }
        runOnMain { [weak self] in
            guard let self else { return }
            guard self.sessionStore?.loadProfile()?.isSharingLocation == true,
                  Self.isAuthorized(self.locationManager.authorizationStatus) else {
                return
            }
            self.beginWakeBackgroundTask()
            self.lastGeofenceCenter = nil
            self.startTracking(registerGeofenceFromCache: false)
            self.scheduleSyncBoostWithFallback(restartUpdatesIfTracking: true)
        }
    }

    func locationManager(_ manager: CLLocationManager, didVisit visit: CLVisit) {
        let lat = visit.coordinate.latitude
        let lng = visit.coordinate.longitude
        guard LocationTrackingPolicy.hasCachedCoordinates(lat: lat, lng: lng) else { return }

        runOnMain { [weak self] in
            guard let self else { return }
            guard let profile = self.sessionStore?.loadProfile(),
                  profile.isSharingLocation,
                  Self.isAuthorized(self.locationManager.authorizationStatus) else {
                return
            }
            let acc = (visit.horizontalAccuracy.isFinite && visit.horizontalAccuracy >= 0)
                ? visit.horizontalAccuracy
                : 50.0
            let nowMs = Self.nowEpochMs()
            let visitSample = LocationSample(
                lat: lat,
                lng: lng,
                speedMps: 0,
                bearingDeg: 0,
                accuracyM: acc,
                timestampMs: nowMs
            )

            self.beginWakeBackgroundTask()
            self.startTracking(registerGeofenceFromCache: false)
            self.updateExitGeofenceIfNeeded(lat: lat, lng: lng, accuracyM: acc)
            self.scheduleSyncBoostWithFallback(restartUpdatesIfTracking: true)

            if self.lastPushMs <= 0 || nowMs - self.lastPushMs >= LocationTrackingPolicy.idleIntervalMs {
                let rawTelemetry = self.telemetryReader.read()
                let telemetry = DeviceTelemetry(
                    batteryPct: rawTelemetry.batteryPct,
                    charging: rawTelemetry.charging,
                    wifiConnected: rawTelemetry.wifiConnected,
                    cellConnected: rawTelemetry.cellConnected,
                    gpsEnabled: true,
                    btConnected: rawTelemetry.btConnected,
                    btName: rawTelemetry.btName
                )
                self.lastKnownSample = visitSample
                self.previousPushed = visitSample
                self.lastPushMs = nowMs
                self.persistTelemetry(
                    sample: visitSample,
                    speedKmh: 0,
                    telemetry: telemetry,
                    timestampMs: nowMs
                )
                let visitBgTask = BackgroundTaskBox(name: Self.pushBackgroundTaskName)
                visitBgTask.beginIfOnMain()
                Task { [weak self] in
                    defer { visitBgTask.end() }
                    guard let self else { return }
                    _ = await self.pushSnapshot(
                        profile: profile,
                        sample: visitSample,
                        speedKmh: 0,
                        telemetry: telemetry,
                        timestampMs: nowMs,
                        existingBgTask: visitBgTask
                    )
                }
            }
        }
    }

    func locationManager(_ manager: CLLocationManager, monitoringDidFailFor region: CLRegion?, withError error: Error) {
        guard region?.identifier == Self.exitGeofenceIdentifier else { return }
        runOnMain { [weak self] in
            self?.lastGeofenceCenter = nil
        }
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        if let clError = error as? CLError {
            if clError.code == .locationUnknown {
                return
            }
            if clError.code == .denied {
                runOnMain { [weak self] in
                    guard let self else { return }
                    self.stopTracking()
                    self.lastStatusMessage = "Location access denied. Check Settings."
                }
                return
            }
        }
        runOnMain { [weak self] in
            self?.lastStatusMessage = "Waiting for GPS signal..."
        }
    }

    // MARK: - UNUserNotificationCenterDelegate

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        let id = notification.request.identifier
        if id == Self.gpsOffNotificationId || id == Self.tvPingNotificationId {
            completionHandler([.banner, .sound])
        } else {
            completionHandler([])
        }
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        handleNotificationResponse(response)
        completionHandler()
    }

    // MARK: - Private helpers

    private func configureLocationManagerForBackground() {
        // Setting allowsBackgroundLocationUpdates without UIBackgroundModes=location throws NSInternalInconsistencyException.
        if Self.hasLocationBackgroundMode {
            locationManager.allowsBackgroundLocationUpdates = true
            // Keep false so Always-authorized tracking does not show a persistent blue pill in Dynamic Island.
            locationManager.showsBackgroundLocationIndicator = false
        }
        locationManager.pausesLocationUpdatesAutomatically = false
        locationManager.activityType = .other
    }

    private func ensureRuntimeComponentsActive(registerGeofenceFromCache: Bool = true) {
        configureLocationManagerForBackground()
        configureBackgroundRecoveryMonitors(registerGeofenceFromCache: registerGeofenceFromCache)
        telemetryReader.start()
        telemetryReader.refreshGpsEnabled()
        startSyncListener()
        scheduleHeartbeatTimer()
        scheduleBackgroundRefresh()
    }

    private func configureBackgroundRecoveryMonitors(registerGeofenceFromCache: Bool) {
        guard locationManager.authorizationStatus == .authorizedAlways else {
            stopBackgroundRecoveryMonitors()
            return
        }
        locationManager.startMonitoringVisits()
        if registerGeofenceFromCache {
            ensureExitGeofenceFromCache()
        }
    }

    private func stopBackgroundRecoveryMonitors() {
        locationManager.stopMonitoringVisits()
        for region in locationManager.monitoredRegions where region.identifier == Self.exitGeofenceIdentifier {
            locationManager.stopMonitoring(for: region)
        }
        lastGeofenceCenter = nil
    }

    private func ensureExitGeofenceFromCache() {
        if let last = lastKnownSample {
            updateExitGeofenceIfNeeded(lat: last.lat, lng: last.lng, accuracyM: last.accuracyM)
            return
        }
        if let profile = sessionStore?.loadProfile(),
           LocationTrackingPolicy.hasCachedCoordinates(lat: profile.lat, lng: profile.lng) {
            updateExitGeofenceIfNeeded(lat: profile.lat, lng: profile.lng, accuracyM: 50.0)
        }
    }

    private func updateExitGeofenceIfNeeded(lat: Double, lng: Double, accuracyM: Double) {
        guard locationManager.authorizationStatus == .authorizedAlways,
              CLLocationManager.isMonitoringAvailable(for: CLCircularRegion.self) else {
            return
        }
        guard LocationTrackingPolicy.shouldUpdateExitGeofence(
            centerLat: lastGeofenceCenter?.lat,
            centerLng: lastGeofenceCenter?.lng,
            currentLat: lat,
            currentLng: lng,
            accuracyM: accuracyM
        ) else {
            return
        }
        guard let radius = LocationTrackingPolicy.clampedGeofenceRadius(
            maxAllowed: locationManager.maximumRegionMonitoringDistance,
            desired: LocationTrackingPolicy.exitGeofenceRadiusMeters
        ) else {
            return
        }
        let region = CLCircularRegion(
            center: CLLocationCoordinate2D(latitude: lat, longitude: lng),
            radius: radius,
            identifier: Self.exitGeofenceIdentifier
        )
        region.notifyOnEntry = false
        region.notifyOnExit = true
        lastGeofenceCenter = (lat: lat, lng: lng)
        locationManager.startMonitoring(for: region)
    }

    private func beginWakeBackgroundTask() {
        pendingWakeBgTask?.end()
        let task = BackgroundTaskBox(name: Self.wakeBackgroundTaskName)
        task.beginIfOnMain()
        pendingWakeBgTask = task
    }

    private func takePendingWakeBackgroundTask() -> BackgroundTaskBox? {
        let task = pendingWakeBgTask
        pendingWakeBgTask = nil
        return task
    }

    private func endPendingWakeBackgroundTask() {
        pendingWakeBgTask?.end()
        pendingWakeBgTask = nil
    }

    private func applyAccuracyMode(moving: Bool, forceBest: Bool) {
        let useBest = moving || forceBest
        guard isUsingBestAccuracy != useBest else { return }
        isUsingBestAccuracy = useBest

        if useBest {
            locationManager.desiredAccuracy = kCLLocationAccuracyBest
            locationManager.distanceFilter = kCLDistanceFilterNone
        } else {
            locationManager.desiredAccuracy = kCLLocationAccuracyHundredMeters
            locationManager.distanceFilter = Self.idleDistanceFilterMeters
        }
    }

    private func startSyncListener() {
        runOnMain { [weak self] in
            guard let self, let rtdbClient = self.rtdbClient else { return }
            if self.syncListenerActive && self.syncListenerDesired {
                return
            }
            self.syncListenerDesired = true
            self.syncListenerEpoch &+= 1
            let epoch = self.syncListenerEpoch
            let previous = self.syncListenerChain
            self.syncListenerChain = Task { @MainActor [weak self] in
                if let previous {
                    await previous.value
                }
                guard let self,
                      self.syncListenerEpoch == epoch,
                      self.syncListenerDesired else {
                    return
                }
                self.syncListenerActive = true
                await rtdbClient.startSyncRequestListener { [weak self] in
                    Task { [weak self] in
                        await self?.handleSyncRequest()
                    }
                }
                if self.syncListenerEpoch != epoch || !self.syncListenerDesired {
                    await rtdbClient.stopSyncRequestListener()
                    if self.syncListenerEpoch == epoch {
                        self.syncListenerActive = false
                    }
                }
            }
        }
    }

    private func stopSyncListener() {
        runOnMain { [weak self] in
            guard let self else { return }
            self.syncListenerDesired = false
            self.syncListenerEpoch &+= 1
            let previous = self.syncListenerChain
            let rtdbClient = self.rtdbClient
            self.syncListenerChain = Task { @MainActor [weak self] in
                if let previous {
                    await previous.value
                }
                guard let rtdbClient else {
                    self?.syncListenerActive = false
                    return
                }
                await rtdbClient.stopSyncRequestListener()
                self?.syncListenerActive = false
            }
        }
    }

    private func handleSyncRequest() async {
        guard let profile = sessionStore?.loadProfile(), profile.isSharingLocation else { return }

        await MainActor.run {
            self.beginWakeBackgroundTask()
        }

        let gpsEnabled = await refreshGpsEnabledAsync()
        let authStatus = await currentAuthorizationStatusAsync()

        if !gpsEnabled || authStatus == .denied || authStatus == .restricted {
            let settingsURLString = await MainActor.run { UIApplication.openSettingsURLString }
            await postLocalNotification(
                identifier: Self.gpsOffNotificationId,
                title: "Friend Globe: GPS is off",
                body: "Turn on Location Services so your TV can update your live pin.",
                userInfo: [
                    "kind": "gps_off",
                    "actionURL": settingsURLString
                ]
            )
            _ = await pushCachedStatusAsync(forceGpsOff: true)
            runOnMain { [weak self] in
                guard let self else { return }
                self.lastStatusMessage = "TV requested location, but GPS is off."
                self.endPendingWakeBackgroundTask()
            }
            return
        }

        await postLocalNotification(
            identifier: Self.tvPingNotificationId,
            title: "Friend Globe TV requested your location",
            body: "Sending a fresh location update now.",
            userInfo: ["kind": "tv_ping"]
        )

        runOnMain { [weak self] in
            guard let self else { return }
            self.lastStatusMessage = "TV ping received — fetching live fix"
            self.scheduleSyncBoostWithFallback(restartUpdatesIfTracking: true)
        }
    }

    private func pollSyncRequestIfNeeded(nowMs: Int64) {
        guard isTracking, let rtdbClient else { return }
        guard nowMs - lastSyncPollMs >= Self.syncPollMinIntervalMs else { return }
        lastSyncPollMs = nowMs
        let pollBgTask = BackgroundTaskBox(name: Self.wakeBackgroundTaskName)
        pollBgTask.beginIfOnMain()
        Task { [weak self] in
            defer { pollBgTask.end() }
            guard let self else { return }
            let fired = await rtdbClient.checkPendingSyncRequest(
                nowMs: nowMs,
                maxAgeMs: Self.syncPollMaxAgeMs
            )
            if fired {
                await self.handleSyncRequest()
            }
        }
    }

    private func syncNowWithResult() async -> Bool {
        guard sessionStore?.loadProfile()?.isSharingLocation == true else { return false }

        let gpsEnabled = await refreshGpsEnabledAsync()
        let authStatus = await currentAuthorizationStatusAsync()
        if gpsEnabled && Self.isAuthorized(authStatus) {
            runOnMain { [weak self] in
                guard let self, self.isTracking else { return }
                self.scheduleSyncBoostWithFallback(restartUpdatesIfTracking: false)
            }
        }
        return await pushCachedStatusAsync(forceGpsOff: !gpsEnabled || authStatus == .denied || authStatus == .restricted)
    }

    private func scheduleSyncBoostWithFallback(restartUpdatesIfTracking: Bool) {
        syncFallbackWorkItem?.cancel()
        pendingSyncBoostActive = true
        forceNextFix = true
        applyAccuracyMode(moving: currentMovingMode, forceBest: true)
        if restartUpdatesIfTracking && isTracking {
            locationManager.startUpdatingLocation()
        }

        let fallback = DispatchWorkItem { [weak self] in
            guard let self, self.forceNextFix else { return }
            self.forceNextFix = false
            self.pendingSyncBoostActive = false
            self.syncFallbackWorkItem = nil
            self.applyAccuracyMode(moving: self.currentMovingMode, forceBest: false)
            if self.lastGeofenceCenter == nil {
                self.ensureExitGeofenceFromCache()
            }
            let wakeTask = self.takePendingWakeBackgroundTask()
            Task { [weak self] in
                defer { wakeTask?.end() }
                _ = await self?.pushCachedStatusAsync(forceGpsOff: false)
            }
        }
        syncFallbackWorkItem = fallback
        DispatchQueue.main.asyncAfter(deadline: .now() + Self.syncFallbackDelaySeconds, execute: fallback)
    }

    private func handleBackgroundRefresh(_ task: BGAppRefreshTask) {
        scheduleBackgroundRefresh()

        guard sessionStore?.loadProfile()?.isSharingLocation == true else {
            task.setTaskCompleted(success: true)
            return
        }

        let completionBox = OneShotCompletion { [weak task] success in
            guard let task else { return }
            task.setTaskCompleted(success: success)
            task.expirationHandler = nil
        }
        let workTask = Task { [weak self] in
            guard let self else {
                completionBox.complete(success: false)
                return
            }
            let ok = await self.syncNowWithResult()
            completionBox.complete(success: ok)
        }
        task.expirationHandler = {
            workTask.cancel()
            completionBox.complete(success: false)
        }
    }

    private func scheduleDebouncedStatusPush() {
        runOnMain { [weak self] in
            guard let self, self.isTracking else { return }
            guard self.sessionStore?.loadProfile()?.isSharingLocation == true else { return }
            self.statusDebounceWorkItem?.cancel()
            let workItem = DispatchWorkItem { [weak self] in
                guard let self, self.isTracking else { return }
                Task { [weak self] in
                    _ = await self?.pushCachedStatusAsync(forceGpsOff: false)
                }
            }
            self.statusDebounceWorkItem = workItem
            DispatchQueue.main.asyncAfter(deadline: .now() + Self.statusDebounceSeconds, execute: workItem)
        }
    }

    private func scheduleHeartbeatTimer(minimumDelayMs: Int64? = nil) {
        runOnMain { [weak self] in
            guard let self, self.isTracking else { return }
            self.heartbeatTimer?.invalidate()
            let delayMs: Int64
            if let minimumDelayMs {
                delayMs = max(1_000, minimumDelayMs)
            } else if self.lastPushMs <= 0 {
                delayMs = LocationTrackingPolicy.idleHeartbeatMs
            } else {
                let remaining = LocationTrackingPolicy.nextHeartbeatDelayMs(
                    lastPushMs: self.lastPushMs,
                    nowMs: Self.nowEpochMs(),
                    intervalMs: LocationTrackingPolicy.idleHeartbeatMs
                )
                delayMs = max(1_000, remaining)
            }
            let delaySeconds = TimeInterval(delayMs) / 1000.0
            self.heartbeatTimer = Timer.scheduledTimer(withTimeInterval: delaySeconds, repeats: false) { [weak self] _ in
                guard let self, self.isTracking else { return }
                let nowMs = Self.nowEpochMs()
                let due = (self.lastPushMs <= 0) || (
                    LocationTrackingPolicy.nextHeartbeatDelayMs(
                        lastPushMs: self.lastPushMs,
                        nowMs: nowMs,
                        intervalMs: LocationTrackingPolicy.idleHeartbeatMs
                    ) == 0
                )
                if due {
                    Task { [weak self] in
                        _ = await self?.pushCachedStatusAsync(forceGpsOff: false)
                    }
                    self.pollSyncRequestIfNeeded(nowMs: nowMs)
                    self.scheduleHeartbeatTimer(minimumDelayMs: LocationTrackingPolicy.idleHeartbeatMs)
                } else {
                    self.scheduleHeartbeatTimer()
                }
            }
        }
    }

    private func pushCachedStatusAsync(forceGpsOff: Bool) async -> Bool {
        guard let profile = sessionStore?.loadProfile(), profile.isSharingLocation else { return false }

        let fallbackSample: LocationSample? = await MainActor.run {
            if let last = self.lastKnownSample,
               LocationTrackingPolicy.hasCachedCoordinates(lat: last.lat, lng: last.lng) {
                return last
            }
            if LocationTrackingPolicy.hasCachedCoordinates(lat: profile.lat, lng: profile.lng) {
                return LocationSample(
                    lat: profile.lat,
                    lng: profile.lng,
                    speedMps: max(0, profile.speedKmh / 3.6),
                    bearingDeg: 0,
                    accuracyM: 25,
                    timestampMs: Self.nowEpochMs()
                )
            }
            return nil
        }
        guard let sample = fallbackSample else { return false }

        let rawTelemetry = telemetryReader.read()
        let telemetry = forceGpsOff
            ? DeviceTelemetry(
                batteryPct: rawTelemetry.batteryPct,
                charging: rawTelemetry.charging,
                wifiConnected: rawTelemetry.wifiConnected,
                cellConnected: rawTelemetry.cellConnected,
                gpsEnabled: false,
                btConnected: rawTelemetry.btConnected,
                btName: rawTelemetry.btName
            )
            : rawTelemetry

        let nowMs = Self.nowEpochMs()
        let speedKmh: Double = await MainActor.run {
            let speed = self.currentMovingMode ? self.lastReportedSpeedKmh : 0.0
            self.lastPushMs = nowMs
            self.persistTelemetry(
                sample: sample,
                speedKmh: speed,
                telemetry: telemetry,
                timestampMs: nowMs
            )
            return speed
        }

        return await pushSnapshot(
            profile: profile,
            sample: sample,
            speedKmh: speedKmh,
            telemetry: telemetry,
            timestampMs: nowMs
        )
    }

    private func pushSnapshot(
        profile: UserProfile,
        sample: LocationSample,
        speedKmh: Double,
        telemetry: DeviceTelemetry,
        timestampMs: Int64,
        existingBgTask: BackgroundTaskBox? = nil
    ) async -> Bool {
        guard let rtdbClient, let sessionStore else { return false }
        let writeToken = profile.writeToken.count >= 24
            ? profile.writeToken
            : sessionStore.getOrCreateWriteToken()
        let safeAccuracyM = (sample.accuracyM.isFinite && sample.accuracyM >= 0)
            ? Int(sample.accuracyM.rounded())
            : 0

        let ownedBgTask: BackgroundTaskBox?
        if existingBgTask == nil {
            let bgTask = BackgroundTaskBox(name: Self.pushBackgroundTaskName)
            await bgTask.begin()
            ownedBgTask = bgTask
        } else {
            ownedBgTask = nil
        }
        defer { ownedBgTask?.end() }

        do {
            try await rtdbClient.pushLocationPing(
                profile: profile,
                writeToken: writeToken,
                lat: sample.lat,
                lng: sample.lng,
                speedKmh: speedKmh,
                bearingDeg: sample.bearingDeg,
                accuracyM: safeAccuracyM,
                batteryPct: telemetry.batteryPct,
                btConnected: telemetry.btConnected,
                btName: telemetry.btName,
                charging: telemetry.charging,
                wifiConnected: telemetry.wifiConnected,
                cellConnected: telemetry.cellConnected,
                gpsEnabled: telemetry.gpsEnabled,
                timestampMs: timestampMs
            )
            return true
        } catch {
            return false
        }
    }

    private func persistTelemetry(
        sample: LocationSample,
        speedKmh: Double,
        telemetry: DeviceTelemetry,
        timestampMs: Int64
    ) {
        sessionStore?.updateTelemetry(
            lat: sample.lat,
            lng: sample.lng,
            speedKmh: speedKmh,
            batteryPct: telemetry.batteryPct,
            btConnected: Self.triState(telemetry.btConnected),
            btName: telemetry.btName,
            charging: Self.triState(telemetry.charging),
            wifiOn: Self.triState(telemetry.wifiConnected),
            cellOn: Self.triState(telemetry.cellConnected),
            gpsOn: telemetry.gpsEnabled ? 1 : 0,
            lastUpdated: timestampMs
        )
    }

    private func postLocalNotification(
        identifier: String,
        title: String,
        body: String,
        userInfo: [AnyHashable: Any]
    ) async {
        let settings = await notificationSettingsAsync()
        let allowed: Bool
        switch settings.authorizationStatus {
        case .authorized, .provisional, .ephemeral:
            allowed = true
        case .notDetermined, .denied:
            allowed = false
        @unknown default:
            allowed = false
        }
        guard allowed else { return }

        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.sound = .default
        content.userInfo = userInfo

        let request = UNNotificationRequest(identifier: identifier, content: content, trigger: nil)
        notificationCenter.add(request, withCompletionHandler: nil)
    }

    private func installObservers() {
        let center = NotificationCenter.default
        observers = [
            center.addObserver(
                forName: .NSProcessInfoPowerStateDidChange,
                object: nil,
                queue: .main
            ) { [weak self] _ in
                self?.isLowPowerMode = ProcessInfo.processInfo.isLowPowerModeEnabled
            },
            center.addObserver(
                forName: UIApplication.backgroundRefreshStatusDidChangeNotification,
                object: nil,
                queue: .main
            ) { [weak self] _ in
                self?.backgroundRefreshAvailable = (UIApplication.shared.backgroundRefreshStatus == .available)
            },
            center.addObserver(
                forName: UIApplication.didBecomeActiveNotification,
                object: nil,
                queue: .main
            ) { [weak self] _ in
                self?.refreshSystemFlags()
                self?.refreshNotificationAuthorization()
                self?.telemetryReader.refreshGpsEnabled()
            }
        ]
    }

    private func refreshSystemFlags() {
        isLowPowerMode = ProcessInfo.processInfo.isLowPowerModeEnabled
        backgroundRefreshAvailable = (UIApplication.shared.backgroundRefreshStatus == .available)
        authorizationStatus = locationManager.authorizationStatus
        accuracyAuthorization = locationManager.accuracyAuthorization
    }

    private func refreshNotificationAuthorization() {
        notificationCenter.getNotificationSettings { [weak self] settings in
            let authorized: Bool
            switch settings.authorizationStatus {
            case .authorized, .provisional, .ephemeral:
                authorized = true
            case .notDetermined, .denied:
                authorized = false
            @unknown default:
                authorized = false
            }
            DispatchQueue.main.async {
                self?.notificationsAuthorized = authorized
            }
        }
    }

    private func refreshGpsEnabledAsync() async -> Bool {
        await withCheckedContinuation { continuation in
            telemetryReader.refreshGpsEnabled { enabled in
                continuation.resume(returning: enabled)
            }
        }
    }

    private func currentAuthorizationStatusAsync() async -> CLAuthorizationStatus {
        await MainActor.run {
            self.locationManager.authorizationStatus
        }
    }

    private func notificationSettingsAsync() async -> UNNotificationSettings {
        await withCheckedContinuation { continuation in
            notificationCenter.getNotificationSettings { settings in
                continuation.resume(returning: settings)
            }
        }
    }

    private func runOnMain(_ block: @escaping () -> Void) {
        if Thread.isMainThread {
            block()
        } else {
            DispatchQueue.main.async(execute: block)
        }
    }

    private static var hasLocationBackgroundMode: Bool {
        let modes = Bundle.main.object(forInfoDictionaryKey: "UIBackgroundModes") as? [String] ?? []
        return modes.contains("location")
    }

    private static var hasBGTaskIdentifier: Bool {
        let ids = Bundle.main.object(forInfoDictionaryKey: "BGTaskSchedulerPermittedIdentifiers") as? [String] ?? []
        return ids.contains(bgRefreshIdentifier)
    }

    private static func isAuthorized(_ status: CLAuthorizationStatus) -> Bool {
        status == .authorizedAlways || status == .authorizedWhenInUse
    }

    private static func triState(_ value: Bool?) -> Int {
        guard let value else { return -1 }
        return value ? 1 : 0
    }

    private static func nowEpochMs() -> Int64 {
        Int64(Date().timeIntervalSince1970 * 1000.0)
    }
}

private final class BackgroundTaskBox: @unchecked Sendable {
    private let name: String
    private let lock = NSLock()
    private var identifier: UIBackgroundTaskIdentifier = .invalid
    private var ended = false

    init(name: String) {
        self.name = name
    }

    @MainActor
    func begin() {
        beginLocked()
    }

    func beginIfOnMain() {
        if Thread.isMainThread {
            beginLocked()
        } else {
            DispatchQueue.main.async { [weak self] in
                self?.beginLocked()
            }
        }
    }

    private func beginLocked() {
        lock.lock()
        let alreadyEnded = ended
        lock.unlock()
        guard !alreadyEnded else { return }

        let taskId = UIApplication.shared.beginBackgroundTask(withName: name) { [weak self] in
            self?.end()
        }
        var shouldEndImmediately = false
        lock.lock()
        if ended {
            shouldEndImmediately = (taskId != .invalid)
        } else {
            identifier = taskId
        }
        lock.unlock()

        if shouldEndImmediately {
            UIApplication.shared.endBackgroundTask(taskId)
        }
    }

    func end() {
        let idToEnd: UIBackgroundTaskIdentifier? = {
            lock.lock()
            defer { lock.unlock() }
            guard !ended else { return nil }
            ended = true
            guard identifier != .invalid else { return nil }
            let current = identifier
            identifier = .invalid
            return current
        }()
        guard let idToEnd else { return }

        if Thread.isMainThread {
            UIApplication.shared.endBackgroundTask(idToEnd)
        } else {
            DispatchQueue.main.async {
                UIApplication.shared.endBackgroundTask(idToEnd)
            }
        }
    }
}

private final class OneShotCompletion: @unchecked Sendable {
    private let lock = NSLock()
    private var finished = false
    private let handler: (Bool) -> Void

    init(handler: @escaping (Bool) -> Void) {
        self.handler = handler
    }

    func complete(success: Bool) {
        lock.lock()
        guard !finished else {
            lock.unlock()
            return
        }
        finished = true
        lock.unlock()
        handler(success)
    }
}
