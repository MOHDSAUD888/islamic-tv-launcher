import Darwin
import Foundation

struct LockoutState: Codable, Equatable, Sendable {
    var failedAttempts: Int = 0
    var lockoutUntilWallMs: Int64 = 0
    var lockoutUntilMonotonicMs: Int64 = 0
    var lastMonotonicMs: Int64 = 0
    var bootTimeSec: Int64 = -1
}

/// Escalating PIN lockout calculator resistant to wall-clock changes and device reboots.
enum PinLockManager {
    static let freeAttemptsBeforeLockout = 4
    static let maxLockoutMs: Int64 = 1_800_000

    private static let enUSPOSIX = Locale(identifier: "en_US_POSIX")

    static func reset() -> LockoutState {
        LockoutState()
    }

    static func lockoutDurationMs(forFailedAttempts failedAttempts: Int) -> Int64 {
        switch failedAttempts {
        case ...freeAttemptsBeforeLockout:
            return 0
        case 5:
            return 30_000
        case 6:
            return 60_000
        case 7:
            return 120_000
        case 8:
            return 300_000
        case 9:
            return 900_000
        default:
            return maxLockoutMs
        }
    }

    static func remainingLockoutMs(
        _ state: LockoutState,
        nowWallMs: Int64,
        nowMonotonicMs: Int64,
        currentBootTimeSec: Int64
    ) -> Int64 {
        if state.lockoutUntilWallMs <= 0 && state.lockoutUntilMonotonicMs <= 0 {
            return 0
        }

        // On XNU/iOS, kern.boottime shifts with settimeofday()/NTP adjustments instead of staying
        // immutable like Android's BOOT_COUNT, so detect reboots solely via monotonic regression.
        // `currentBootTimeSec` is kept in the signature and LockoutState for schema compatibility.
        let rebooted = state.lastMonotonicMs > 0 && nowMonotonicMs < state.lastMonotonicMs

        let remWall = clampedPositiveDelta(until: state.lockoutUntilWallMs, now: nowWallMs)
        if rebooted {
            return remWall
        }

        let remElapsed = clampedPositiveDelta(until: state.lockoutUntilMonotonicMs, now: nowMonotonicMs)
        return max(remWall, remElapsed)
    }

    static func recordFailure(
        _ state: LockoutState,
        nowWallMs: Int64,
        nowMonotonicMs: Int64,
        currentBootTimeSec: Int64
    ) -> LockoutState {
        let nextAttempts = state.failedAttempts < Int.max ? state.failedAttempts + 1 : Int.max
        let duration = lockoutDurationMs(forFailedAttempts: nextAttempts)
        return LockoutState(
            failedAttempts: nextAttempts,
            lockoutUntilWallMs: duration > 0 ? saturatingAdd(nowWallMs, duration) : 0,
            lockoutUntilMonotonicMs: duration > 0 ? saturatingAdd(nowMonotonicMs, duration) : 0,
            lastMonotonicMs: nowMonotonicMs,
            bootTimeSec: currentBootTimeSec
        )
    }

    static func remainingFreeAttempts(_ failedAttempts: Int) -> Int {
        max(0, 5 - failedAttempts)
    }

    static func formatCountdown(_ remainingMs: Int64) -> String {
        let totalSeconds: Int64
        if remainingMs <= 0 {
            totalSeconds = 0
        } else {
            totalSeconds = ((remainingMs - 1) / 1000) + 1
        }
        let minutes = totalSeconds / 60
        let seconds = totalSeconds % 60
        return String(format: "%02lld:%02lld", locale: enUSPOSIX, minutes, seconds)
    }

    /// Monotonic uptime in milliseconds including sleep time, using overflow-safe scaling.
    static func currentMonotonicMs() -> Int64 {
        var info = mach_timebase_info_data_t()
        guard mach_timebase_info(&info) == KERN_SUCCESS, info.denom > 0 else {
            return 0
        }
        let ticks = mach_continuous_time()
        return scaleTicksToMilliseconds(ticks: ticks, numer: info.numer, denom: info.denom)
    }

    /// Converts Mach ticks to integer milliseconds without 128-bit arithmetic or UInt64 overflow.
    static func scaleTicksToMilliseconds(ticks: UInt64, numer: UInt32, denom: UInt32) -> Int64 {
        let divisor = UInt64(denom)
        guard divisor > 0 else {
            return 0
        }
        let multiplier = UInt64(numer)
        let nsPerMs: UInt64 = 1_000_000

        // ticks = q * d + r, with r < d <= UInt32.max, so r * n < 2^64.
        let quotient = ticks / divisor
        let remainder = ticks % divisor
        let remainderNs = (remainder * multiplier) / divisor

        // quotient = qM * 1_000_000 + qRem, with qRem < 1_000_000, so qRem * n + remainderNs < 2^52 << UInt64.max.
        let qMillions = quotient / nsPerMs
        let qRemainder = quotient % nsPerMs
        let lowNs = (qRemainder * multiplier) + remainderNs

        let (highMs, mulOverflow) = qMillions.multipliedReportingOverflow(by: multiplier)
        if mulOverflow {
            return Int64.max
        }
        let (totalMs, addOverflow) = highMs.addingReportingOverflow(lowNs / nsPerMs)
        return addOverflow ? Int64.max : Int64(clamping: totalMs)
    }

    /// Returns the kernel boot timestamp in epoch seconds, or `-1` if unavailable.
    static func currentBootTimeSec() -> Int64 {
        var bootTime = timeval()
        var size = MemoryLayout<timeval>.size
        let result = sysctlbyname("kern.boottime", &bootTime, &size, nil, 0)
        guard result == 0, size == MemoryLayout<timeval>.size else {
            return -1
        }
        return Int64(bootTime.tv_sec)
    }

    private static func clampedPositiveDelta(until: Int64, now: Int64) -> Int64 {
        let (delta, overflow) = until.subtractingReportingOverflow(now)
        if overflow {
            return until > now ? maxLockoutMs : 0
        }
        return min(max(0, delta), maxLockoutMs)
    }

    private static func saturatingAdd(_ lhs: Int64, _ rhs: Int64) -> Int64 {
        let (sum, overflow) = lhs.addingReportingOverflow(rhs)
        if overflow {
            return rhs >= 0 ? Int64.max : Int64.min
        }
        return sum
    }
}
