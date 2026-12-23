import AVFoundation
import CoreLocation
import Foundation
import Network
import UIKit

struct DeviceTelemetry: Equatable, Sendable {
    let batteryPct: Int
    let charging: Bool?
    let wifiConnected: Bool?
    let cellConnected: Bool?
    let gpsEnabled: Bool
    let btConnected: Bool?
    let btName: String

    init(
        batteryPct: Int = -1,
        charging: Bool? = nil,
        wifiConnected: Bool? = nil,
        cellConnected: Bool? = nil,
        gpsEnabled: Bool = false,
        btConnected: Bool? = nil,
        btName: String = ""
    ) {
        self.batteryPct = batteryPct
        self.charging = charging
        self.wifiConnected = wifiConnected
        self.cellConnected = cellConnected
        self.gpsEnabled = gpsEnabled
        self.btConnected = btConnected
        self.btName = btName
    }
}

/// Observes device battery, connectivity, active BT/CarPlay audio route, and background-checked GPS status.
final class DeviceTelemetryReader {
    private static let bluetoothOutputTypes: Set<AVAudioSession.Port> = [
        .bluetoothA2DP,
        .bluetoothHFP,
        .bluetoothLE,
        .carAudio
    ]

    private struct State {
        var batteryPct: Int = -1
        var charging: Bool?
        var wifiConnected: Bool?
        var cellConnected: Bool?
        var gpsEnabled: Bool = false
        var btConnected: Bool?
        var btName: String = ""
    }

    private let lock = NSLock()
    private let pathQueue = DispatchQueue(label: "com.gathin.friendglobe.telemetry.path", qos: .utility)
    private let gpsQueue = DispatchQueue(label: "com.gathin.friendglobe.telemetry.gps", qos: .utility)

    private var state = State()
    private var isStarted = false
    private var savedBatteryMonitoringEnabled: Bool?
    private var pathMonitor: NWPathMonitor?
    private var observers: [NSObjectProtocol] = []
    private var statusChangedHandler: (() -> Void)?

    var onStatusChanged: (() -> Void)? {
        get {
            lock.lock()
            defer { lock.unlock() }
            return statusChangedHandler
        }
        set {
            lock.lock()
            statusChangedHandler = newValue
            lock.unlock()
        }
    }

    deinit {
        stop()
    }

    func start() {
        let shouldStart: Bool = {
            lock.lock()
            defer { lock.unlock() }
            guard !isStarted else { return false }
            isStarted = true
            return true
        }()
        guard shouldStart else { return }

        let center = NotificationCenter.default
        let newObservers: [NSObjectProtocol] = [
            center.addObserver(
                forName: UIDevice.batteryLevelDidChangeNotification,
                object: nil,
                queue: .main
            ) { [weak self] _ in
                self?.refreshBatteryOnMain()
            },
            center.addObserver(
                forName: UIDevice.batteryStateDidChangeNotification,
                object: nil,
                queue: .main
            ) { [weak self] _ in
                self?.refreshBatteryOnMain()
            },
            center.addObserver(
                forName: AVAudioSession.routeChangeNotification,
                object: nil,
                queue: nil
            ) { [weak self] _ in
                self?.refreshAudioRoute()
            },
            center.addObserver(
                forName: UIApplication.willEnterForegroundNotification,
                object: nil,
                queue: nil
            ) { [weak self] _ in
                self?.refreshGpsEnabled()
                self?.refreshAudioRoute()
            }
        ]

        let monitor = NWPathMonitor()
        monitor.pathUpdateHandler = { [weak self] path in
            self?.handlePathUpdate(path)
        }

        lock.lock()
        guard isStarted else {
            lock.unlock()
            for observer in newObservers {
                center.removeObserver(observer)
            }
            return
        }
        observers = newObservers
        pathMonitor = monitor
        lock.unlock()

        monitor.start(queue: pathQueue)

        runOnMain { [weak self] in
            guard let self else { return }
            let previousEnabled = UIDevice.current.isBatteryMonitoringEnabled
            self.lock.lock()
            guard self.isStarted else {
                self.lock.unlock()
                return
            }
            if self.savedBatteryMonitoringEnabled == nil {
                self.savedBatteryMonitoringEnabled = previousEnabled
            }
            self.lock.unlock()
            UIDevice.current.isBatteryMonitoringEnabled = true
            self.refreshBatteryOnMain()
        }

        refreshAudioRoute()
        refreshGpsEnabled()
    }

    func stop() {
        let teardown: (observers: [NSObjectProtocol], monitor: NWPathMonitor?, restoreBattery: Bool?) = {
            lock.lock()
            defer { lock.unlock() }
            let activeObservers = observers
            let activeMonitor = pathMonitor
            let restoreBattery = savedBatteryMonitoringEnabled
            observers = []
            pathMonitor = nil
            savedBatteryMonitoringEnabled = nil
            isStarted = false
            return (activeObservers, activeMonitor, restoreBattery)
        }()

        let center = NotificationCenter.default
        for observer in teardown.observers {
            center.removeObserver(observer)
        }
        teardown.monitor?.cancel()

        if let restoreBattery = teardown.restoreBattery {
            if Thread.isMainThread {
                UIDevice.current.isBatteryMonitoringEnabled = restoreBattery
            } else {
                DispatchQueue.main.async {
                    UIDevice.current.isBatteryMonitoringEnabled = restoreBattery
                }
            }
        }
    }

    func read() -> DeviceTelemetry {
        lock.lock()
        defer { lock.unlock() }
        return DeviceTelemetry(
            batteryPct: state.batteryPct,
            charging: state.charging,
            wifiConnected: state.wifiConnected,
            cellConnected: state.cellConnected,
            gpsEnabled: state.gpsEnabled,
            btConnected: state.btConnected,
            btName: state.btName
        )
    }

    /// Calls `CLLocationManager.locationServicesEnabled()` off the main thread to avoid iOS 16+ runtime warnings.
    func refreshGpsEnabled(completion: (@Sendable (Bool) -> Void)? = nil) {
        gpsQueue.async { [weak self] in
            let enabled = CLLocationManager.locationServicesEnabled()
            guard let self else {
                completion?(enabled)
                return
            }
            let changed = self.updateState { state in
                let didChange = state.gpsEnabled != enabled
                state.gpsEnabled = enabled
                return didChange
            }
            if changed {
                self.notifyStatusChanged()
            }
            completion?(enabled)
        }
    }

    private func refreshBatteryOnMain() {
        guard Thread.isMainThread else {
            DispatchQueue.main.async { [weak self] in
                self?.refreshBatteryOnMain()
            }
            return
        }

        let level = UIDevice.current.batteryLevel
        let batteryPct: Int
        if level.isFinite && level >= 0 {
            batteryPct = min(100, max(0, Int((level * 100.0).rounded())))
        } else {
            batteryPct = -1
        }

        let charging: Bool?
        switch UIDevice.current.batteryState {
        case .charging, .full:
            charging = true
        case .unplugged:
            charging = false
        case .unknown:
            charging = nil
        @unknown default:
            charging = nil
        }

        let changed = updateState { state in
            let didChange = state.batteryPct != batteryPct || state.charging != charging
            state.batteryPct = batteryPct
            state.charging = charging
            return didChange
        }
        if changed {
            notifyStatusChanged()
        }
    }

    private func handlePathUpdate(_ path: NWPath) {
        let satisfied = (path.status == .satisfied)
        let wifi = satisfied && path.usesInterfaceType(.wifi)
        let cell = satisfied && path.usesInterfaceType(.cellular)

        let changed = updateState { state in
            let didChange = state.wifiConnected != wifi || state.cellConnected != cell
            state.wifiConnected = wifi
            state.cellConnected = cell
            return didChange
        }
        if changed {
            notifyStatusChanged()
        }
    }

    private func refreshAudioRoute() {
        let outputs = AVAudioSession.sharedInstance().currentRoute.outputs
        let matched = outputs.first { Self.bluetoothOutputTypes.contains($0.portType) }

        let nextConnected: Bool?
        let nextName: String
        if let port = matched {
            nextConnected = true
            let trimmed = port.portName.trimmingCharacters(in: .whitespacesAndNewlines)
            let truncated = PayloadValidator.truncateUTF16(trimmed, maxUTF16Length: PayloadValidator.maxBtNameLength)
            nextName = truncated.isEmpty ? "Connected" : truncated
        } else {
            // Never report classic BT radio as off; iOS does not expose that state.
            nextConnected = nil
            nextName = ""
        }

        let changed = updateState { state in
            let didChange = state.btConnected != nextConnected || state.btName != nextName
            state.btConnected = nextConnected
            state.btName = nextName
            return didChange
        }
        if changed {
            notifyStatusChanged()
        }
    }

    private func updateState(_ mutate: (inout State) -> Bool) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return mutate(&state)
    }

    private func notifyStatusChanged() {
        lock.lock()
        let handler = isStarted ? statusChangedHandler : nil
        lock.unlock()
        handler?()
    }

    private func runOnMain(_ block: @escaping () -> Void) {
        if Thread.isMainThread {
            block()
        } else {
            DispatchQueue.main.async(execute: block)
        }
    }
}
