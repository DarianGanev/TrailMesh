import CoreLocation
import Foundation
import Observation
import Network
import SwiftUI
import TrailMeshMaps
import TrailMeshReports

/// The field UI and the developer tools share a protected identity but keep separate report stores.
actor ProductReportStorage {
    static let shared = ProductReportStorage()
    enum Store: String, Sendable {
        case field = "field-reports.sqlite"
        // Preserve the existing development sample store and its acceptance evidence.
        case diagnostics = "reports.sqlite"
    }

    private var opening: [Store: Task<ReportRepository, Error>] = [:]
    private var signing: Task<ReportIdentity, Error>?

    func repository(_ store: Store = .field) async throws -> ReportRepository {
        if let task = opening[store] { return try await task.value }
        let task = Task.detached {
            let directory = try FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                                       appropriateFor: nil, create: true)
                .appendingPathComponent("TrailMeshReports", isDirectory: true)
            try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true,
                attributes: [.protectionKey: FileProtectionType.completeUntilFirstUserAuthentication])
            return try await ReportRepository.open(path: directory.appendingPathComponent(store.rawValue).path)
        }
        opening[store] = task
        do { return try await task.value }
        catch { opening[store] = nil; throw error }
    }

    func identity() async throws -> ReportIdentity {
        if let signing { return try await signing.value }
        let task = Task.detached {
            let keychain = KeychainIdentityStore(service: "org.trailmesh.ios.report-identity.v1", account: "signing")
            let identity: ReportIdentity
            do { identity = try ReportIdentity.load(store: keychain) }
            catch IdentityError.missing {
                guard !UserDefaults.standard.bool(forKey: "reportIdentityEstablished") else { throw IdentityError.missing }
                identity = try ReportIdentity.create(store: keychain)
            }
            UserDefaults.standard.set(true, forKey: "reportIdentityEstablished")
            return identity
        }
        signing = task
        do { return try await task.value }
        catch { signing = nil; throw error }
    }
}

@MainActor
@Observable
final class ExploreReports {
    private(set) var entries: [StoredReport] = []
    private var mapEntries: [StoredReport] = []
    private var markerRegion: String?
    private var markerRequestID: UUID?
    private(set) var hasMore = false
    private(set) var loading = false
    private(set) var error: String?
    private(set) var needsClockRecovery = false
    private(set) var appendFailed = false
    private var cursor: ReportPageCursor?
    private var requestID: UUID?
    private var pageRegion: String?

    func mapReports(in coverage: DownloadedCoverage, at date: Date) -> [StoredReport] {
        guard markerRegion == coverage.key else { return [] }
        return mapEntries.filter { Self.current($0, at: date) }
    }

    func discardExpiredMarkers(at date: Date) -> Bool {
        guard mapEntries.contains(where: { !Self.current($0, at: date) }) else { return false }
        mapEntries.removeAll { !Self.current($0, at: date) }
        return true
    }

    func refreshMapReports(in coverage: DownloadedCoverage) async {
        let id = UUID()
        markerRequestID = id
        if markerRegion != coverage.key {
            markerRegion = coverage.key
            mapEntries = []
        }
        do {
            let repository = try await ProductReportStorage.shared.repository()
            let bounds = Self.reportBounds(in: coverage)
            let markers = try await repository.currentMapReports(bounds: bounds, clock: { Self.now() }) { report in
                coverage.includes(report)
            }
            guard markerRequestID == id, !Task.isCancelled else { return }
            mapEntries = markers
        } catch {
            guard markerRequestID == id, !Task.isCancelled else { return }
            mapEntries = []
        }
    }

    private static func reportBounds(in coverage: DownloadedCoverage) -> ReportBounds {
        let bounds = coverage.boundsE7
        return ReportBounds(south: bounds[1], north: bounds[3], west: bounds[0], east: bounds[2])
    }

    func page(in coverage: DownloadedCoverage?, more: Bool = false) async {
        if more, loading || !hasMore || pageRegion != coverage?.key { return }
        if pageRegion != coverage?.key {
            pageRegion = coverage?.key
            entries = []
            cursor = nil
            hasMore = false
        }
        let id = UUID()
        requestID = id
        loading = true
        error = nil
        appendFailed = false
        defer { if requestID == id { loading = false } }
        do {
            let repository = try await ProductReportStorage.shared.repository()
            // With no downloaded map, show all verified history kept on this phone.
            let queryBounds = coverage.map { Self.reportBounds(in: $0) } ?? ReportBounds(
                south: -900_000_000, north: 900_000_000, west: -1_800_000_000, east: 1_800_000_000
            )
            var next = more ? cursor : nil
            var batch: [StoredReport] = []
            var remaining = false
            // Scan only a few independently verified transactions per request.
            for _ in 0..<4 {
                try Task.checkCancellation()
                guard requestID == id else { return }
                let page = try await repository.reportPage(clock: { Self.now() }, bounds: queryBounds,
                                                           includeExpired: true, after: next, limit: 32)
                next = page.nextCursor
                remaining = page.hasMore
                batch += page.reports.filter { coverage?.includes($0) ?? true }
                if !remaining || (more ? !batch.isEmpty : batch.contains(where: { Self.current($0) })) { break }
            }
            try Task.checkCancellation()
            guard requestID == id else { return }
            needsClockRecovery = false
            cursor = next
            hasMore = remaining
            if more {
                let knownIDs = Set(entries.map(\.bundleID))
                entries += batch.filter { !knownIDs.contains($0.bundleID) }
            } else {
                entries = batch
            }
        } catch is CancellationError {
            return
        } catch {
            guard requestID == id else { return }
            appendFailed = more
            if case .clock? = error as? ReportStoreError {
                needsClockRecovery = true
                self.error = "Reports are paused because this phone’s clock moved backward. Check Date & Time, then open Report storage."
            } else {
                self.error = more ? "Couldn’t load more reports." : "Couldn’t open saved reports."
            }
            if !more {
                entries = []
                cursor = nil
                hasMore = false
            }
        }
    }

    func save(_ draft: ReportDraft) async throws -> String {
        let repository = try await ProductReportStorage.shared.repository()
        let identity = try await ProductReportStorage.shared.identity()
        do {
            let outcome = try await repository.author(draft, identity: identity, clock: { Self.now() })
            needsClockRecovery = false
            switch outcome {
            case .stored(let id): return id
            case .rejected(.quota): throw SaveFailure.storageLimit
            default: throw SaveFailure.invalid
            }
        } catch ReportStoreError.clock {
            needsClockRecovery = true
            throw ReportStoreError.clock
        }
    }

    enum SaveFailure: Error { case invalid, storageLimit }

    enum Maintenance {
        case recoverClock, removeExpired

        var title: String {
            switch self {
            case .recoverClock: "Recover after a clock change"
            case .removeExpired: "Remove expired reports"
            }
        }

        var confirmation: String {
            switch self {
            case .recoverClock:
                "Check that your phone shows the correct date and time. Recovery keeps saved reports in history and stops sharing them or showing them as current."
            case .removeExpired:
                "Confirm your device date and time are correct. This permanently removes expired report history that is eligible for cleanup."
            }
        }

        var failure: String {
            switch self {
            case .recoverClock:
                "Couldn’t update saved reports. Try again."
            case .removeExpired:
                "Cleanup couldn’t finish. Check the device clock and try again."
            }
        }

        func outcome(_ count: Int) -> String {
            switch self {
            case .recoverClock: "Clock recovered. Earlier reports are in archived history."
            case .removeExpired: count == 0 ? "No expired reports were removed." : "Expired report history removed."
            }
        }
    }

    func performConfirmedMaintenance(_ action: Maintenance) async throws -> Int {
        let repository = try await ProductReportStorage.shared.repository()
        let count: Int
        switch action {
        case .recoverClock:
            count = try await repository.recoverClockAfterUserConfirmation(clock: { Self.now() })
        case .removeExpired:
            count = try await repository.reclaimExpiredReportsAfterUserConfirmation(clock: { Self.now() })
        }
        needsClockRecovery = false
        requestID = nil
        markerRequestID = nil
        loading = false
        mapEntries = []
        entries = []
        cursor = nil
        hasMore = false
        appendFailed = false
        error = nil
        return count
    }

    nonisolated static func now() -> Int64 {
        Int64(Date().timeIntervalSince1970 * 1_000)
    }

    nonisolated static func current(_ report: StoredReport, at date: Date = .now) -> Bool {
        !report.isExpired && !report.isQuarantined && report.effectiveExpiresAt > Int64(date.timeIntervalSince1970 * 1_000)
    }
}

extension DownloadedCoverage {
    nonisolated func includes(_ report: StoredReport) -> Bool {
        contains(MapPoint(latE7: report.latitude, lonE7: report.longitude))
    }
}
