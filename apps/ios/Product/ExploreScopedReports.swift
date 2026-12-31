import SwiftUI
import TrailMeshMaps
import TrailMeshReports
import UIKit

struct ExploreScopedReports: View {
    let title: String
    let coverage: DownloadedCoverage
    let context: RelevanceContext?
    let receiptRevision: UInt64
    var back: (() -> Void)? = nil
    let onMap: (StoredReport) -> Void

    @State private var entries: [StoredReport] = []
    @State private var selected: StoredReport?
    @State private var cursor: ReportPageCursor?
    @State private var hasMore = true
    @State private var loading = false
    @State private var failed = false
    @State private var loadRequest = UUID()

    var body: some View {
        let request = loadRequest
        ZStack {
            AtlasSheet(title, back: back) {
                if context != nil {
                    TimelineView(.periodic(from: .now, by: 30)) { tick in
                        reportList(at: tick.date)
                    }
                } else {
                    Text("Reports along this route are unavailable.")
                        .foregroundStyle(AtlasStyle.muted)
                }
            }
            .opacity(selected == nil ? 1 : 0)
            .transformPreference(AtlasSheetHeight.self) { [hidden = selected != nil] height in
                if hidden { height = 0 }
            }
            .allowsHitTesting(selected == nil)
            .accessibilityHidden(selected != nil)

            if let selected {
                ExploreReportDetails(report: selected, onMap: { onMap(selected) }, back: { self.selected = nil })
            }
        }
        .task(id: request) { await loadPage(for: request) }
        .onChange(of: receiptRevision) { _, _ in
            entries = []
            cursor = nil
            hasMore = true
            loadRequest = UUID()
        }
    }

    @ViewBuilder
    private func reportList(at date: Date) -> some View {
        let current = entries.filter { ExploreReports.current($0, at: date) }
        if !current.isEmpty {
            Text("Current reports").font(.subheadline).foregroundStyle(AtlasStyle.muted)
        } else if !loading && !failed && !hasMore {
            Text("No current reports here.").foregroundStyle(AtlasStyle.muted)
        }
        ForEach(current, id: \.bundleID) { report in
            Button { selected = report } label: {
                HStack {
                    AtlasRow(title: ReportCategory.title(for: report),
                             subtitle: report.status.capitalized,
                             icon: ReportCategory(rawValue: report.category)?.icon ?? "text.bubble",
                             detail: ExploreReportDetails.date(report.observedAt)
                                .formatted(.relative(presentation: .named, unitsStyle: .abbreviated)))
                    Image(systemName: "chevron.right").font(.caption).accessibilityHidden(true)
                }
            }
            .buttonStyle(.plain)
            if report.bundleID != current.last?.bundleID { AtlasDivider() }
        }
        if loading {
            ProgressView("Loading reports…")
        } else if failed {
            Text("Couldn’t load reports from this phone.").foregroundStyle(AtlasStyle.muted)
            Button("Try again") { loadRequest = UUID() }.frame(minHeight: 44)
        } else if hasMore {
            Button("Load more reports") { loadRequest = UUID() }.frame(minHeight: 44)
        }
    }

    private func loadPage(for request: UUID) async {
        guard let context, request == loadRequest, hasMore else { return }
        loading = true
        failed = false
        defer { if request == loadRequest { loading = false } }
        let bounds = coverage.boundsE7
        let reportBounds = ReportBounds(south: bounds[1], north: bounds[3], west: bounds[0], east: bounds[2])
        do {
            let repository = try await ProductReportStorage.shared.repository()
            // Scan several bounded pages so a recent report elsewhere does not hide a local report.
            for _ in 0..<8 {
                try Task.checkCancellation()
                let now = ExploreReports.now()
                let page = try await repository.reportPage(now: now, bounds: reportBounds, after: cursor, limit: 32)
                try Task.checkCancellation()
                guard request == loadRequest else { return }
                let matching = page.reports.filter { report in
                    guard coverage.includes(report) else { return false }
                    let candidate = RelevanceReport(id: report.bundleID, observedAt: report.observedAt,
                        expiresAt: report.effectiveExpiresAt, latitude: report.latitude, longitude: report.longitude)
                    return RelevancePolicy.evaluate(candidate, context: context, now: now) == .eligible
                }
                entries.append(contentsOf: matching)
                hasMore = page.hasMore && page.nextCursor != nil && page.nextCursor != cursor
                cursor = page.nextCursor
                if !hasMore || !matching.isEmpty { break }
                try await Task.sleep(for: .milliseconds(16))
            }
        } catch {
            guard !Task.isCancelled, request == loadRequest else { return }
            failed = true
        }
    }
}

struct CairnRouteReports: View {
    let route: HikingRoute
    let reports: [StoredReport]
    let hiking: Bool
    let open: () -> Void
    @State private var recent: [StoredReport] = []

    var body: some View {
        Button(action: open) {
            HStack(spacing: 12) {
                let latest = recent.first
                let hazard = latest?.category == "obstruction"
                Image(systemName: hazard ? "exclamationmark.triangle" : "message")
                    .foregroundStyle(hazard ? Color.orange : AtlasStyle.accent)
                    .frame(width: 24).accessibilityHidden(true)
                if let latest {
                    VStack(alignment: .leading, spacing: 3) {
                        Text(hiking ? "\(recent.count) trail report\(recent.count == 1 ? "" : "s")" : latest.status.capitalized)
                        HStack(spacing: 4) {
                            Text(hiking ? latest.status.capitalized : ReportCategory.title(for: latest))
                            Text("·")
                            Text(ExploreReportDetails.date(latest.observedAt), style: .relative)
                        }.font(.footnote).foregroundStyle(AtlasStyle.muted)
                    }
                    Spacer()
                    if !hiking {
                        Text("\(recent.count) report\(recent.count == 1 ? "" : "s")")
                            .font(.footnote.weight(.medium)).foregroundStyle(AtlasStyle.accent)
                    }
                } else {
                    Text("Reports along the route")
                    Spacer()
                }
                Image(systemName: "chevron.right").font(.caption).foregroundStyle(AtlasStyle.muted)
            }
            .font(.callout.weight(.medium))
            .frame(minHeight: 58)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .task(id: reports.map(\.bundleID)) {
            let matches = await Self.matching(reports, route: route)
            if !Task.isCancelled { recent = matches }
        }
    }

    private nonisolated static func matching(_ reports: [StoredReport], route: HikingRoute) async -> [StoredReport] {
        guard !reports.isEmpty, let path = try? route.reportRelevance() else { return [] }
        let context = RelevanceContext(route: path)
        let now = Int64(Date.now.timeIntervalSince1970 * 1000)
        return reports.filter { report in
            let candidate = RelevanceReport(id: report.bundleID, observedAt: report.observedAt,
                expiresAt: report.effectiveExpiresAt, latitude: report.latitude, longitude: report.longitude)
            return RelevancePolicy.evaluate(candidate, context: context, now: now) == .eligible
        }.sorted { $0.observedAt > $1.observedAt }
    }
}
