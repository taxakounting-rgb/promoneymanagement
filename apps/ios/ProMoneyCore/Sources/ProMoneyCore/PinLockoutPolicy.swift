import Foundation

/// App PIN brute-force policy — identical to Android `PinLockoutPolicy`:
/// 5 failures → 30 s lockout (doubling per further failure, max 15 min);
/// 10 failures → the app account on this device is locked: email + password
/// sign-in is required, the device session is revoked and a security alert is sent.
public enum PinLockoutPolicy {
    public static let softLockAt = 5
    public static let hardLockAt = 10
    public static let baseLockout: TimeInterval = 30
    public static let maxLockout: TimeInterval = 15 * 60

    public struct Record: Equatable, Codable, Sendable {
        public var failedAttempts = 0
        public var lockedUntil: Date?
        public init(failedAttempts: Int = 0, lockedUntil: Date? = nil) {
            self.failedAttempts = failedAttempts
            self.lockedUntil = lockedUntil
        }
    }

    public enum Decision: Equatable, Sendable {
        case allowed
        case temporarilyLocked(until: Date)
        case accountLocked
    }

    public static func check(_ r: Record, now: Date) -> Decision {
        if r.failedAttempts >= hardLockAt { return .accountLocked }
        if let until = r.lockedUntil, until > now { return .temporarilyLocked(until: until) }
        return .allowed
    }

    public static func onFailure(_ r: Record, now: Date) -> (Record, Decision) {
        let attempts = r.failedAttempts + 1
        if attempts >= hardLockAt { return (Record(failedAttempts: attempts), .accountLocked) }
        if attempts < softLockAt { return (Record(failedAttempts: attempts), .allowed) }
        let duration = min(baseLockout * pow(2, Double(attempts - softLockAt)), maxLockout)
        let until = now.addingTimeInterval(duration)
        return (Record(failedAttempts: attempts, lockedUntil: until), .temporarilyLocked(until: until))
    }

    public static func onSuccess() -> Record { Record() }
}
