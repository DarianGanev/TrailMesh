enum ReportPriority {
    static let reserveBytes: Int64 = 16 * 1024
    static let warningWindow: Int64 = 900_000

    static func warning(_ category: String, _ status: String) -> Bool {
        switch (category, status) {
        case ("weather", "storm"), ("trail", "blocked"), ("trail", "icy"), ("obstruction", "blocked"):
            return true
        default:
            return false
        }
    }

    // One hop permits terminal saves only. Each additional level doubles the carrier budget.
    static func offer(_ hops: Int) -> Int { min(hops, 4) }
    static func retain(_ offered: Int) -> Int { max(1, offered - 1) }

    static func rank(_ report: StoredReport, context: RelevanceContext?, now: Int64) -> Int64 {
        let age = max(0, now - report.observedAt)
        if age < warningWindow && warning(report.category, report.status) { return age + 2_700_000 }
        guard let context, context.prioritizeNear else { return age }
        let inner = RelevanceContext(
            manualArea: context.manualArea.map { RelevanceArea(center: $0.center, radius: max(100, $0.radius / 4)) },
            route: context.route.map { RelevanceRoute(points: $0.points, corridor: max(100, $0.corridor / 4)) }
        )
        return RelevancePolicy.evaluate(RelevanceReport(report), context: inner, now: now) == .eligible
            ? age + 120_000 : age
    }
}
