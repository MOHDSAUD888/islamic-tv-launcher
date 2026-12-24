import Foundation

enum VehicleOption: String, CaseIterable, Identifiable, Codable, Sendable {
    case auto
    case bike
    case scooter
    case car
    case cycle

    var id: String { rawValue }

    var label: String {
        switch self {
        case .auto: return "Auto"
        case .bike: return "🏍 Bike"
        case .scooter: return "🛵 Scooter"
        case .car: return "🚗 Car"
        case .cycle: return "🚲 Cycle"
        }
    }

    var displayName: String {
        switch self {
        case .auto: return "Auto"
        case .bike: return "Bike"
        case .scooter: return "Scooter"
        case .car: return "Car"
        case .cycle: return "Cycle"
        }
    }
}

struct UserProfile: Codable, Equatable, Sendable {
    var snapUserId: String
    var displayName: String
    var emoji: String = "😎"
    var vehiclePref: String = "auto"
    var writeToken: String = ""
    var isSharingLocation: Bool = false
    var lat: Double = 0
    var lng: Double = 0
    var speedKmh: Double = 0
    var batteryPct: Int = -1
    /// -1 unknown, 0 disconnected, 1 connected.
    var btConnected: Int = -1
    var btName: String = ""
    /// -1 unknown, 0 battery, 1 charging.
    var charging: Int = -1
    /// -1 unknown, 0 off/disconnected, 1 connected.
    var wifiOn: Int = -1
    /// -1 unknown, 0 off/disconnected, 1 connected.
    var cellOn: Int = -1
    /// -1 unknown, 0 off, 1 on.
    var gpsOn: Int = -1
    /// Optional compact `data:image/jpeg;base64,...` avatar (<= 24,000 chars).
    var photoData: String = ""
    /// Unix epoch milliseconds.
    var lastUpdated: Int64 = 0
}
