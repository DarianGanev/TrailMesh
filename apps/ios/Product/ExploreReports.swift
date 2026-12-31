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

    func save(_ draft: ReportDraft) async throws {
        let repository = try await ProductReportStorage.shared.repository()
        let identity = try await ProductReportStorage.shared.identity()
        do {
            let outcome = try await repository.author(draft, identity: identity, clock: { Self.now() })
            needsClockRecovery = false
            switch outcome {
            case .stored: break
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

@MainActor
@Observable
final class ExploreReportDraft {
    struct Position {
        let point: MapPoint
        let accuracy: Int64
        let isGPS: Bool
    }

    var category: ReportCategory = .trail {
        didSet { if category != oldValue { status = category.statuses[0] } }
    }
    var status = ReportCategory.trail.statuses[0]
    var note = ""
    var position: Position?
    var publicConsent = false

    var canSave: Bool {
        position != nil && publicConsent && note.unicodeScalars.count <= 500 && note.utf8.count <= 2048
    }

    func submission() -> (draft: ReportDraft, point: MapPoint)? {
        guard canSave, let position else { return nil }
        let timestamp = ExploreReports.now()
        return (ReportDraft(category: category.rawValue, status: status,
            observedAt: timestamp, latitude: position.point.latE7, longitude: position.point.lonE7,
            accuracy: position.accuracy, note: note, expiresAt: timestamp + 24 * 60 * 60 * 1_000, maxHops: 4),
            position.point)
    }
}

enum ReportCategory: String, CaseIterable, Identifiable {
    case water, obstruction, trail, weather, campsite, hut, crowding, note
    var id: Self { self }
    var title: String {
        switch self {
        case .water: "Water"
        case .obstruction: "Obstruction"
        case .trail: "Trail condition"
        case .weather: "Weather"
        case .campsite: "Campsite"
        case .hut: "Hut"
        case .crowding: "Crowding"
        case .note: "Trail note"
        }
    }
    var statuses: [String] {
        switch self {
        case .water: ["flowing", "low", "dry", "unknown"]
        case .obstruction: ["clear", "partial", "blocked", "unknown"]
        case .trail: ["good", "muddy", "icy", "damaged", "blocked", "unknown"]
        case .weather: ["clear", "rain", "snow", "storm", "fog", "unknown"]
        case .campsite: ["available", "occupied", "closed", "unknown"]
        case .hut: ["open", "closed", "unknown"]
        case .crowding: ["quiet", "moderate", "busy", "unknown"]
        case .note: ["observed", "unknown"]
        }
    }

    var icon: String {
        switch self {
        case .water: "drop"
        case .obstruction: "exclamationmark.octagon"
        case .trail: "point.topleft.down.to.point.bottomright.curvepath"
        case .weather: "cloud"
        case .campsite: "tent"
        case .hut: "house"
        case .crowding: "person.2"
        case .note: "text.bubble"
        }
    }

    static func title(for report: StoredReport) -> String {
        ReportCategory(rawValue: report.category)?.title ?? "Trail report"
    }
}

struct ExploreReportsList: View {
    let entries: ExploreReports
    let coverage: DownloadedCoverage?
    let compose: (() -> Void)?
    let onMap: ((StoredReport) -> Void)?
    let refreshMarkers: () -> Void

    @State private var expired = false
    @State private var selectedReport: StoredReport?

    var body: some View {
        ZStack {
            AtlasSheet(title: coverage == nil ? "Saved reports" : "Trail reports") {
                TimelineView(.periodic(from: .now, by: 30)) { context in
                    reportList(at: context.date)
                }
            } footer: {
                if let compose {
                    AtlasFooter {
                        Button(action: compose) {
                            Label("Leave a report", systemImage: "square.and.pencil")
                        }.buttonStyle(AtlasActionStyle())
                    }
                }
            }
            .refreshable { await entries.page(in: coverage) }
            .opacity(selectedReport == nil ? 1 : 0)
            .transformPreference(AtlasSheetHeight.self) { [hidden = selectedReport != nil] height in
                if hidden { height = 0 }
            }
            .allowsHitTesting(selectedReport == nil)
            .accessibilityHidden(selectedReport != nil)

            if let selectedReport {
                ExploreReportDetails(report: selectedReport,
                                     onMap: onMap.map { action in { action(selectedReport) } },
                                     back: { self.selectedReport = nil })
            }
        }
        .task(id: coverage?.key) { await entries.page(in: coverage) }
    }

    private func reportList(at date: Date) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 0) {
                ForEach([false, true], id: \.self) { past in
                    Button { expired = past } label: {
                        Text(past ? "Expired" : "Recent")
                            .font(.subheadline.weight(expired == past ? .semibold : .regular))
                            .frame(maxWidth: .infinity, minHeight: 44)
                            .background(expired == past ? AtlasStyle.surface : Color.clear, in: Capsule())
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(expired == past ? .isSelected : [])
                }
            }
            .padding(4).background(AtlasStyle.subtle, in: Capsule())
            let matching = entries.entries.filter { ExploreReports.current($0, at: date) != expired }
            if let error = entries.error {
                Text(error).foregroundStyle(AtlasStyle.muted)
                Button("Try again") { Task { await entries.page(in: coverage, more: entries.appendFailed) } }
                    .frame(minHeight: 44)
            } else if matching.isEmpty, !entries.loading {
                Text(entries.hasMore ? "More reports are available to check."
                     : (expired ? "No expired reports." : "No recent reports here yet."))
                if !expired, !entries.hasMore, coverage != nil {
                    Text("Share trail or water conditions when you have something to add.")
                        .font(.subheadline).foregroundStyle(AtlasStyle.muted)
                }
            }
            if coverage != nil {
                reportRows(matching)
            } else {
                let months = Dictionary(grouping: matching) { report in
                    let observed = ExploreReportDetails.date(report.observedAt)
                    return Calendar.current.dateInterval(of: .month, for: observed)?.start ?? observed
                }
                ForEach(months.keys.sorted(by: >), id: \.self) { month in
                    Text(month.formatted(.dateTime.month(.wide).year()))
                        .font(.subheadline.weight(.semibold)).accessibilityAddTraits(.isHeader)
                    reportRows(months[month] ?? [])
                }
            }
            if entries.loading { ProgressView("Loading reports…") }
            if entries.hasMore, !entries.loading, !entries.appendFailed {
                Button("Load more reports") { Task { await entries.page(in: coverage, more: true) } }
                    .frame(minHeight: 44)
            }
            AtlasDivider()
            DisclosureGroup("Online reports") {
                OnlineReports(refresh: {
                    refreshMarkers()
                    await entries.page(in: coverage)
                })
            }
            .frame(minHeight: 44)
            DisclosureGroup("Report storage") {
                ExploreReportStorageActions(reports: entries) {
                    refreshMarkers()
                    await entries.page(in: coverage)
                }
            }
            .frame(minHeight: 44)
        }
    }

    private func reportRows(_ reports: [StoredReport]) -> some View {
        VStack(spacing: 4) {
            ForEach(reports, id: \.bundleID) { report in
                if report.bundleID != reports.first?.bundleID { AtlasDivider() }
                reportRow(report)
            }
        }
    }

    private func reportRow(_ report: StoredReport) -> some View {
        Button { selectedReport = report } label: {
            HStack(spacing: 12) {
                AtlasRow(title: ReportCategory.title(for: report), subtitle: report.status.capitalized,
                         icon: ReportCategory(rawValue: report.category)?.icon ?? "text.bubble")
                Text(ExploreReportDetails.date(report.observedAt).formatted(.relative(presentation: .named, unitsStyle: .abbreviated)))
                    .font(.caption).foregroundStyle(AtlasStyle.muted)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

private struct ExploreReportStorageActions: View {
    let reports: ExploreReports
    let didChange: () async -> Void
    @State private var action: ExploreReports.Maintenance?
    @State private var showingConfirmation = false
    @State private var working = false
    @State private var notice: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if reports.needsClockRecovery {
                Button { confirm(.recoverClock) } label: {
                    Label("Recover after a clock change", systemImage: "clock.arrow.circlepath")
                }
                .buttonStyle(.borderedProminent)
                .disabled(working)
            }
            Button { confirm(.removeExpired) } label: {
                Label("Remove expired reports", systemImage: "trash")
            }
            .buttonStyle(.bordered)
            .disabled(working || reports.needsClockRecovery)
            if working { ProgressView("Updating report storage…") }
            if let notice { Text(notice).foregroundStyle(AtlasStyle.muted) }
        }
        .controlSize(.large)
        .confirmationDialog(action?.title ?? "Report storage", isPresented: $showingConfirmation,
                            titleVisibility: .visible, presenting: action) { selected in
            Button("Confirm", role: .destructive) {
                working = true
                notice = nil
                Task {
                    defer { working = false }
                    do {
                        let count = try await reports.performConfirmedMaintenance(selected)
                        await didChange()
                        notice = selected.outcome(count)
                    } catch ReportStoreError.clock {
                        await didChange()
                        notice = reports.needsClockRecovery
                            ? "Set the correct date and time on this phone, then try again."
                            : "The report clock is up to date. No reports were changed."
                    } catch {
                        notice = selected.failure
                    }
                }
            }
        } message: { selected in
            Text(selected.confirmation)
        }
    }

    private func confirm(_ selected: ExploreReports.Maintenance) {
        action = selected
        showingConfirmation = true
    }
}

struct ExploreReportDetails: View {
    @State private var localID: String?
    let report: StoredReport
    var onMap: (() -> Void)?

    var back: (() -> Void)? = nil

    var body: some View {
        AtlasSheet(ReportCategory.title(for: report), back: back) {
            Text(report.status.capitalized).font(.title3.weight(.semibold))
            if !report.note.isEmpty { Text(report.note) }
            if report.isQuarantined {
                Text("Archived after a phone clock correction.").foregroundStyle(AtlasStyle.muted)
            } else {
                Text("Observed \(Self.date(report.observedAt).formatted(.relative(presentation: .named, unitsStyle: .wide)))")
                    .font(.subheadline).foregroundStyle(AtlasStyle.muted)
                if ExploreReports.current(report) {
                    Text("Expires \(Self.date(report.effectiveExpiresAt).formatted(.relative(presentation: .named, unitsStyle: .wide)))")
                        .font(.subheadline).foregroundStyle(AtlasStyle.muted)
                } else {
                    Text("Expired report").foregroundStyle(AtlasStyle.muted)
                }
            }
            AtlasDivider()
            DisclosureGroup("Report details") {
                VStack(alignment: .leading, spacing: 8) {
                    LabeledContent("Observed", value: Self.date(report.observedAt).formatted(date: .abbreviated, time: .shortened))
                    LabeledContent("Saved here", value: Self.date(report.admittedAt).formatted(date: .abbreviated, time: .shortened))
                    LabeledContent("Expires", value: Self.date(report.effectiveExpiresAt).formatted(date: .abbreviated, time: .shortened))
                    if report.effectiveExpiresAt != report.expiresAt {
                        LabeledContent("Signed expiry", value: Self.date(report.expiresAt).formatted(date: .abbreviated, time: .shortened))
                    }
                    LabeledContent("Location accuracy", value: "About \(report.accuracy.formatted()) m")
                    Text("Signature checked. Trail conditions come from the reporter.").font(.caption)
                }
                .font(.subheadline).foregroundStyle(AtlasStyle.muted)
                .padding(.top, 8)
            }
            .frame(minHeight: 44)
            if localID == report.bundleID && ExploreReports.current(report) {
                DisclosureGroup("Publish online") {
                    OnlineReports(publishID: report.bundleID)
                }.frame(minHeight: 44)
            }
            if let onMap {
                Button(action: onMap) { Label("Show on map", systemImage: "mappin.circle") }
                    .buttonStyle(AtlasActionStyle())
            }
        }
        .task(id: report.bundleID) {
            guard let db = try? await ProductReportStorage.shared.repository() else { return }
            if (try? await db.isLocalReport(report.bundleID)) == true { localID = report.bundleID }
        }
    }

    static func date(_ ms: Int64) -> Date {
        Date(timeIntervalSince1970: Double(ms) / 1_000)
    }
}

struct ExploreReportComposer: View {
    @Bindable var form: ExploreReportDraft
    let reports: ExploreReports
    let location: ExploreLocation
    let coverage: DownloadedCoverage
    let pickPin: () -> Void
    let saved: (MapPoint) -> Void
    let refreshMarkers: () -> Void

    @State private var waitingForLocation = false
    @State private var saving = false
    @State private var storageNeedsAttention = false
    @State private var error: String?

    var body: some View {
        AtlasSheet(title: "Leave a report", canClose: !saving) {
            Text("Report type").font(.subheadline.weight(.semibold))
            Picker("Report type", selection: $form.category) {
                ForEach(ReportCategory.allCases) { category in
                    Text(category.title).tag(category)
                }
            }
            .pickerStyle(.menu)
            .frame(maxWidth: .infinity, minHeight: 50, alignment: .leading)
            .padding(.horizontal, 12)
            .background(AtlasStyle.subtle, in: RoundedRectangle(cornerRadius: 14))
            .tint(AtlasStyle.ink)
            Text("Condition").font(.subheadline.weight(.semibold))
            Picker("Condition", selection: $form.status) {
                ForEach(form.category.statuses, id: \.self) { Text($0.capitalized) }
            }
            .pickerStyle(.menu)
            .frame(maxWidth: .infinity, minHeight: 50, alignment: .leading)
            .padding(.horizontal, 12)
            .background(AtlasStyle.subtle, in: RoundedRectangle(cornerRadius: 14))
            .tint(AtlasStyle.ink)
            Text("Report location").font(.subheadline.weight(.semibold)).accessibilityAddTraits(.isHeader)
            VStack(spacing: 0) {
                Button(action: pickPin) {
                    AtlasRow(title: "Choose a point on the map", subtitle: positionDetail(isGPS: false), icon: "mappin")
                }
                .buttonStyle(.plain)
                AtlasDivider()
                Button(action: requestLocation) {
                    AtlasRow(title: "Use current location", subtitle: positionDetail(isGPS: true), icon: "location")
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 12)
            .background(AtlasStyle.subtle, in: RoundedRectangle(cornerRadius: 14))
            if waitingForLocation { ProgressView("Getting your location…") }
            if let error { Text(error).foregroundStyle(AtlasStyle.muted) }
            VStack(alignment: .leading, spacing: 4) {
                Text("Note").font(.subheadline.weight(.semibold))
                TextField("Describe what you saw", text: $form.note, axis: .vertical)
                    .lineLimit(2...5)
                    .padding(10)
                    .background(AtlasStyle.subtle, in: RoundedRectangle(cornerRadius: 12))
            }
            if form.note.unicodeScalars.count > 500 || form.note.utf8.count > 2048 {
                Text("Shorten the note to 500 characters or fewer. Some characters use more space.")
                    .font(.subheadline).foregroundStyle(AtlasStyle.muted)
            }
            Toggle("I understand this is a public report", isOn: $form.publicConsent)
            Text("Other hikers may receive this report and its location. It expires after 24 hours.")
                .font(.subheadline).foregroundStyle(AtlasStyle.muted)
            if storageNeedsAttention {
                ExploreReportStorageActions(reports: reports) {
                    if reports.needsClockRecovery { await reports.page(in: coverage) }
                    if !reports.needsClockRecovery { error = nil }
                    refreshMarkers()
                }
            }
        } footer: {
            AtlasFooter {
                Button(saving ? "Saving…" : "Save report", action: save)
                    .buttonStyle(AtlasActionStyle())
                    .disabled(saving || waitingForLocation || !form.canSave)
            }
        }
        .disabled(saving)
        .interactiveDismissDisabled(saving)
        .onDisappear { location.cancelFix(for: .composer) }
        .onChange(of: location.fix) { _, _ in
            if waitingForLocation, !saving, location.recentFix != nil { applyLocation() }
        }
        .onChange(of: location.issue) { _, issue in
            if waitingForLocation, let issue {
                waitingForLocation = false
                error = issue == .denied ? "Location access is off. Choose a point on the map." : "Couldn’t get a precise location. Try again or choose on the map."
            }
        }
    }

    private func positionDetail(isGPS: Bool) -> String? {
        guard let position = form.position, position.isGPS == isGPS else { return nil }
        return "Selected, about \(position.accuracy) m accuracy"
    }

    private func requestLocation() {
        error = nil
        if location.recentFix != nil { applyLocation() }
        else {
            waitingForLocation = true
            location.requestFix(for: .composer)
            if let issue = location.issue {
                waitingForLocation = false
                error = issue == .denied ? "Location access is off. Choose a point on the map." : "Couldn’t get your location."
            }
        }
    }

    private func applyLocation() {
        waitingForLocation = false
        guard let fix = location.recentFix, let point = MapPoint(coordinate: fix.coordinate) else {
            error = "Couldn’t get a precise location. Choose a point on the map."
            return
        }
        guard coverage.contains(point) else {
            error = "Your location is outside the downloaded map."
            return
        }
        form.position = .init(point: point, accuracy: Int64(ceil(fix.horizontalAccuracy)), isGPS: true)
    }

    private func save() {
        guard !saving, !waitingForLocation, let submission = form.submission() else { return }
        saving = true
        error = nil
        Task {
            defer { saving = false }
            do {
                try await reports.save(submission.draft)
                saved(submission.point)
            } catch ExploreReports.SaveFailure.storageLimit {
                storageNeedsAttention = true
                error = "Report storage is full. This report hasn’t been saved."
            } catch ReportStoreError.clock {
                storageNeedsAttention = true
                error = "Check your device date and time, then recover the report clock below."
            } catch {
                self.error = "The report couldn’t be saved. Check your device clock and try again."
            }
        }
    }
}

// Keep publication tied to the server the hiker chose.
private final class ReportRedirectPolicy: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask,
                    willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest,
                    completionHandler: @escaping @Sendable (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

private struct OnlineReports: View {
    var publishID: String? = nil
    var refresh: () async -> Void = {}
    @AppStorage("reportNetwork") private var mode = "OFF"
    @AppStorage("reportServer") private var server = ""
    @State private var busy = false
    @State private var status = ""

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Picker("Connection", selection: $mode) {
                Text("Offline only").tag("OFF")
                Text("Wi-Fi only").tag("WIFI")
                Text("Wi-Fi and mobile data").tag("ANY")
            }
            .pickerStyle(.menu)
            .disabled(busy)
            TextField("https://your-server", text: $server)
                .textInputAutocapitalization(.never).autocorrectionDisabled()
                .keyboardType(.URL).textFieldStyle(.roundedBorder)
                .disabled(busy || mode == "OFF")
            Text(publishID == nil ? "Fetch up to 32 public reports. Nothing is uploaded." :
                "Anyone can read the location, time, note and signing key on this report. Only publish to a server you trust.")
                .font(.subheadline).foregroundStyle(AtlasStyle.muted)
            Button(publishID == nil ? "Download recent reports" : "Publish this report") {
                Task { await transfer() }
            }
            .buttonStyle(AtlasActionStyle())
            .disabled(busy || mode == "OFF")
            if !status.isEmpty { Text(status).font(.subheadline) }
        }.padding(.vertical, 8)
    }

    private func wifiAvailable() async -> Bool {
        let monitor = NWPathMonitor()
        defer { monitor.cancel() }
        let paths = AsyncStream<Bool> { stream in
            monitor.pathUpdateHandler = { path in
                stream.yield(path.status == .satisfied && path.usesInterfaceType(.wifi) && !path.usesInterfaceType(.cellular))
                stream.finish()
            }
            monitor.start(queue: DispatchQueue(label: "TrailMesh.reportNetwork"))
        }
        for await available in paths { return available }
        return false
    }

    @MainActor private func transfer() async {
        let network = mode
        guard !busy, network == "WIFI" || network == "ANY" else { return }
        guard let origin = URLComponents(string: server.trimmingCharacters(in: .whitespacesAndNewlines)),
              origin.scheme == "https", !(origin.host ?? "").isEmpty,
              origin.user == nil, origin.password == nil, origin.query == nil, origin.fragment == nil,
              origin.path.isEmpty || origin.path == "/", let base = origin.url else {
            status = "Enter the HTTPS address of a TrailMesh server."
            return
        }
        busy = true
        defer { busy = false }
        status = "Connecting…"
        if network == "WIFI", !(await wifiAvailable()) {
            status = "Connect to Wi-Fi to continue."
            return
        }
        let config = URLSessionConfiguration.ephemeral
        config.allowsCellularAccess = network == "ANY"
        config.timeoutIntervalForRequest = 15
        config.timeoutIntervalForResource = 30
        config.urlCredentialStorage = nil
        config.httpCookieStorage = nil
        let session = URLSession(configuration: config, delegate: ReportRedirectPolicy(), delegateQueue: nil)
        defer { session.invalidateAndCancel() }
        do {
            let db = try await ProductReportStorage.shared.repository()
            var request = URLRequest(url: base.appendingPathComponent("v1/reports"))
            if let publishID {
                guard try await db.isLocalReport(publishID),
                      let report = try await db.loadOutgoing(publishID, now: ExploreReports.now()) else {
                    status = "This report is no longer available."
                    return
                }
                request.httpMethod = "POST"
                request.httpBody = report.wire
                request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            }
            guard mode == network else { status = "Network settings changed. Try again."; return }
            let (bytes, response) = try await session.bytes(for: request)
            guard let http = response as? HTTPURLResponse,
                  http.value(forHTTPHeaderField: "TrailMesh-Feed") == "1" else {
                throw URLError(.badServerResponse)
            }
            let code = http.statusCode
            if publishID != nil {
                status = code == 200 || code == 201 ? "Published." : "Server declined the report."
                return
            }
            guard code == 200 else { throw URLError(.badServerResponse) }
            var body = Data()
            for try await byte in bytes {
                guard body.count < 350_000 else { throw URLError(.dataLengthExceedsMaximum) }
                body.append(byte)
            }
            let lines = [UInt8](body).split(separator: 10, maxSplits: 32)
            guard lines.count <= 32 else { throw URLError(.badServerResponse) }
            var saved = 0, rejected = 0
            for line in lines {
                guard let wire = Data(base64Encoded: Data(line)), (1...8192).contains(wire.count) else {
                    rejected += 1
                    continue
                }
                switch try await db.ingestOnline(wire, now: ExploreReports.now()) {
                case .stored: saved += 1
                case .duplicate: break
                case .rejected: rejected += 1
                }
            }
            status = "New reports saved: \(saved). Rejected: \(rejected)."
        } catch {
            status = publishID == nil ? "Download interrupted. Check the server and try again." :
                "Publication unconfirmed. Retry to check."
        }
        if publishID == nil { await refresh() }
    }
}


extension DownloadedCoverage {
    nonisolated func includes(_ report: StoredReport) -> Bool {
        contains(MapPoint(latE7: report.latitude, lonE7: report.longitude))
    }
}
