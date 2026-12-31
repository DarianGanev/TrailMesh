import Foundation
import GRDB

public struct ReportPageCursor: Equatable, Sendable {
    public let observedAt: Int64
    public let bundleID: String
    public init(observedAt: Int64, bundleID: String) { self.observedAt = observedAt; self.bundleID = bundleID }
}
public struct ReportPage: Sendable {
    public let reports: [StoredReport]
    public let nextCursor: ReportPageCursor?
    public let hasMore: Bool
    /// Number of raw rows verified, excluding the single unverified lookahead.
    public let inspectedCount: Int
}

/// SQL shared by production paging and its query-plan regression checks.
enum ReportPageQuery: CaseIterable {
    case first, sameObservation, olderObservation
    var sql: String {
        let predicate: String
        switch self {
        case .first: predicate = ""
        case .sameObservation: predicate = "WHERE r.observed_at_ms = ? AND r.bundle_id > ?"
        case .olderObservation: predicate = "WHERE r.observed_at_ms < ?"
        }
        return """
            SELECT \(ReportRepository.storedColumns) FROM reports r
            LEFT JOIN bundles b ON b.bundle_id = r.bundle_id
            LEFT JOIN relay_state s ON s.bundle_id = r.bundle_id
            LEFT JOIN quarantined_ids q ON q.bundle_id = r.bundle_id
            \(predicate) ORDER BY r.observed_at_ms DESC, r.bundle_id ASC LIMIT ?
            """
    }
}

extension ReportRepository {
    /// Pick the 96 newest current reports for the map. Follow the raw cursor even
    /// when every report on a page is outside the map or no longer current.
    public nonisolated func currentMapReports(
        bounds: ReportBounds, clock: @Sendable () -> Int64,
        includes: @Sendable (StoredReport) -> Bool = { _ in true }
    ) async throws -> [StoredReport] {
        let markerLimit = 96
        let pageSize = 32
        var markers: [StoredReport] = []
        var cursor: ReportPageCursor?
        // The repository admits at most 10,000 seen IDs, so this also
        // bounds traversal while other tasks insert or reclaim reports.
        for _ in 0..<313 {
            try Task.checkCancellation()
            let page = try await reportPage(clock: clock, bounds: bounds, after: cursor, limit: pageSize)
            try Task.checkCancellation()
            let now = clock()
            markers.removeAll { $0.effectiveExpiresAt <= now }
            markers += page.reports.filter { $0.effectiveExpiresAt > now && includes($0) }.prefix(markerLimit - markers.count)
            guard markers.count < markerLimit, page.hasMore,
                  let next = page.nextCursor, next != cursor else { break }
            cursor = next
            // The actor is free between verified transactions so exchange
            // can admit reports and service acknowledgements.
            try await Task.sleep(for: .milliseconds(16))
        }
        return markers
    }

    public func reportPage(clock: @Sendable () -> Int64, bounds: ReportBounds, includeExpired: Bool = false,
                           after: ReportPageCursor? = nil, limit: Int = 64) throws -> ReportPage {
        try reportPage(now: clock(), bounds: bounds, includeExpired: includeExpired, after: after, limit: limit)
    }

    /// Keyset page in observation DESC / ID ASC order. A filtered empty page can
    /// have more raw candidates. Each call releases the actor and transaction.
    public func reportPage(now: Int64, bounds: ReportBounds, includeExpired: Bool = false,
                           after: ReportPageCursor? = nil, limit: Int = 64) throws -> ReportPage {
        try Task.checkCancellation()
        guard (1...64).contains(limit) else { throw ReportStoreError.invalidPage }
        guard (0...9_007_199_254_740_991).contains(now) else { throw ReportStoreError.clock }
        guard (-900_000_000...900_000_000).contains(bounds.south),
              (-900_000_000...900_000_000).contains(bounds.north), bounds.south <= bounds.north,
              (-1_800_000_000...1_800_000_000).contains(bounds.west),
              (-1_800_000_000...1_800_000_000).contains(bounds.east) else { throw ReportStoreError.invalidBounds }
        if let after {
            guard (0...9_007_199_254_740_991).contains(after.observedAt) else { throw ReportStoreError.invalidPage }
            _ = try ExchangeWire.idBytes(after.bundleID)
        }
        return try database.write { db in
            try Self.observeClock(db, now: now)
            // LIMIT applies before verification/expiry/bounds filtering. Otherwise
            // an expired or quarantined prefix could hide an unbounded scan.
            func fetch(_ query: ReportPageQuery, _ arguments: StatementArguments) throws -> [Row] {
                try Row.fetchAll(db, sql: query.sql, arguments: arguments)
            }
            let rows: [Row]
            if let after {
                // Separate index seeks avoid rescanning the earlier prefix, even
                // when thousands of reports share the cursor's observation time.
                let equal = try fetch(.sameObservation, [after.observedAt, after.bundleID, limit + 1])
                if equal.count > limit { rows = equal }
                else {
                    rows = equal + (try fetch(.olderObservation, [after.observedAt, limit + 1 - equal.count]))
                }
            } else { rows = try fetch(.first, [limit + 1]) }
            let scanned = rows.prefix(limit)
            var selected: [StoredReport] = []
            var cursor = after
            for row in scanned {
                let report = try Self.verifyStoredRow(row, now: now).report
                cursor = ReportPageCursor(observedAt: report.observedAt, bundleID: report.bundleID)
                let longitude = bounds.west <= bounds.east
                    ? (bounds.west...bounds.east).contains(report.longitude)
                    : report.longitude >= bounds.west || report.longitude <= bounds.east
                guard (bounds.south...bounds.north).contains(report.latitude), longitude,
                      includeExpired || !report.isExpired else { continue }
                selected.append(report)
            }
            return ReportPage(reports: selected, nextCursor: cursor, hasMore: rows.count > limit, inspectedCount: scanned.count)
        }
    }
}

/// Freeze one instance per encounter. Recreate/cancel the encounter when local
/// interests change. Selection filters outgoing inventory/load only; ingress is
/// admitted independently by the repository, even without local configuration.
/// Repository signature, quota, clock, expiry and hop checks and the encounter's
/// frame/byte/transfer budgets remain authoritative. Selection cannot relax them.
public struct SelectedReportExchangeStore: ReportExchangeStore {
    public let repository: ReportRepository
    public let context: RelevanceContext
    private let freshClock: (@Sendable () -> Int64)?
    public init(repository: ReportRepository, context: RelevanceContext, clock: (@Sendable () -> Int64)? = nil) {
        self.repository = repository; self.context = context; self.freshClock = clock
    }
    public func inventoryPage(after: String?, limit: Int, now: Int64) async throws -> ExchangeInventoryPage {
        if let freshClock { return try await repository.selectedInventoryPage(after: after, limit: limit, clock: freshClock, context: context) }
        return try await repository.selectedInventoryPage(after: after, limit: limit, now: now, context: context)
    }
    public func currentIDs(_ ids: [String], now: Int64) async throws -> Set<String> {
        if let freshClock { return try await repository.currentIDs(ids, clock: freshClock) }
        return try await repository.currentIDs(ids, now: now)
    }
    public func loadOutgoing(_ id: String, clock: @Sendable () -> Int64) async throws -> ExchangeOutgoing? {
        try await repository.selectedLoadOutgoing(id, clock: clock, context: context)
    }
    public func ingestTransferred(_ wire: Data, offeredHops: Int, clock: @Sendable () -> Int64) async throws -> ReportStoreOutcome {
        try await repository.ingestTransferred(wire, offeredHops: offeredHops, clock: clock)
    }
}
