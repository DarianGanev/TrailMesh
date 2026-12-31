import Foundation

struct EncounterSchedule {
    private var retryAt: [Data: TimeInterval] = [:]
    private var peer: Data?
    private var deadline: TimeInterval = 0
    private var connected = false

    func available(_ name: Data, at now: TimeInterval) -> Bool {
        peer == nil && now >= (retryAt[name] ?? 0)
    }

    mutating func begin(_ name: Data, at now: TimeInterval) {
        peer = name
        deadline = now + 30
    }

    mutating func activity(at now: TimeInterval) {
        connected = true
        deadline = now + 20
    }

    func timedOut(at now: TimeInterval) -> Bool {
        peer != nil && now >= deadline
    }

    mutating func finish(at now: TimeInterval) {
        retryAt = retryAt.filter { $0.value > now }
        if let peer { retryAt[peer] = now + (connected ? 45 : 8) }
        connected = false
        peer = nil
    }
}
