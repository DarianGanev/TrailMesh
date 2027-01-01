import CoreLocation
import Foundation
import Observation
import Network
import SwiftUI
import TrailMeshMaps
import TrailMeshReports

extension ExploreView {
    enum ReportDestination: Identifiable {
        case list, compose, details(StoredReport), routeReports
        var id: String {
            switch self {
            case .list: "reports"
            case .compose: "compose"
            case .routeReports: "route-reports"
            case .details(let report): report.bundleID
            }
        }
    }

    func openReports() {
        reportNotice = nil
        reportDestination = .list
    }

    @ViewBuilder
    func reportSheet(_ destination: ReportDestination) -> some View {
        switch destination {
        case .list:
            let coverage = reportCoverage
            let compose: (() -> Void)? = coverage.map { _ in
                {
                    reportDraft = ExploreReportDraft()
                    reportDestination = .compose
                }
            }
            let showOnMap: ((StoredReport) -> Void)? = coverage.map { _ in
                { report in showReportOnMap(report) }
            }
            ExploreReportsList(entries: reports, coverage: coverage, compose: compose, onMap: showOnMap) {
                markerRevision = UUID()
            }
            .atlasPresentation(0.56)
        case .compose:
            if let coverage = reportCoverage {
                ExploreReportComposer(form: reportDraft, reports: reports, location: location, coverage: coverage) {
                    reportDestination = nil
                    pickerNotice = nil
                    pickingReportLocation = true
                } saved: { point in
                    reportDestination = nil
                    reportNotice = "Report saved on this phone."
                    centerMap(on: point)
                    markerRevision = UUID()
                } refreshMarkers: {
                    markerRevision = UUID()
                }
                .atlasPresentation(0.74, fit: false)
            }
        case .details(let report):
            ExploreReportDetails(report: report).atlasPresentation(0.53)
        case .routeReports:
            if let coverage = reportCoverage, let result = route.result {
                ExploreScopedReports(
                    title: "Reports along the route", coverage: coverage,
                    context: (try? result.reportRelevance()).map { RelevanceContext(route: $0) },
                    receiptRevision: nearby.receiptRevision,
                    onMap: showReportOnMap
                )
                .atlasPresentation(0.53)
            }
        }
    }

    func showReportOnMap(_ report: StoredReport) {
        reportDestination = nil
        showingPlaceDetails = false
        if route.navigating { followsHikePosition = false }
        let point = MapPoint(latE7: report.latitude, lonE7: report.longitude)
        centerMap(on: point)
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
                         icon: ReportCategory.icon(for: report))
                Text(ExploreReportDetails.observedTime(for: report))
                    .font(.caption).foregroundStyle(AtlasStyle.muted)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

struct ExploreReportStorageActions: View {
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

    static func observedTime(for report: StoredReport) -> String {
        date(report.observedAt).formatted(.relative(presentation: .named, unitsStyle: .abbreviated))
    }

    static func date(_ ms: Int64) -> Date {
        Date(timeIntervalSince1970: Double(ms) / 1_000)
    }
}
