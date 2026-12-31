import Foundation

public struct SavedPlan: Equatable, Identifiable, Sendable {
    public let origin: String?
    public let stops: [String]
    public let destination: String
    public let grade: Int

    // A single line without stops is the original savedRoute value.
    public var id: String {
        ([origin ?? ""] + stops + [destination, String(grade)]).joined(separator: "|")
    }

    public init(origin: String?, stops: [String], destination: String, grade: Int) {
        self.origin = origin
        self.stops = stops
        self.destination = destination
        self.grade = grade
    }

    public static func read(_ value: String) -> [SavedPlan] {
        value.split(separator: "\n").compactMap { line in
            let parts = String(line).components(separatedBy: "|")
            guard parts.count >= 3, let grade = Int(parts[parts.count - 1]), (0...6).contains(grade),
                  !parts.dropFirst().dropLast().contains("") else { return nil }
            return SavedPlan(origin: parts[0].isEmpty ? nil : parts[0],
                             stops: Array(parts.dropFirst().dropLast(2)),
                             destination: parts[parts.count - 2], grade: grade)
        }
    }

    public func toggled(in value: String) -> String {
        let plans = Self.read(value)
        let updated = plans.contains(self) ? plans.filter { $0 != self } : [self] + plans
        return updated.map(\.id).joined(separator: "\n")
    }
}
