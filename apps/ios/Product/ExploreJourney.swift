import SwiftUI
import TrailMeshMaps
import TrailMeshReports
import UIKit

struct ExplorePlaceDetails: View {
    private enum Page {
        case place, information, reports, photos
    }

    private struct Photo {
        let asset: String
        let caption: String
        let source: URL
        let license: String

        var licenseURL: URL { URL(string: "https://creativecommons.org/licenses/by-sa/\(license)/")! }
    }

    private static let hutID = "way/91744897"
    private static let summitID = "node/274078291"
    private static let hutSite = URL(string: "https://www.btsbg.org/hizhi/hizha-malovica")!
    private static let hutArticle = URL(string: "https://bg.wikipedia.org/wiki/Мальовица_(хижа)")!
    private static let hutPhone = URL(string: "tel:+359882966301")!
    private static let photos = [
        Photo(asset: "HutMalyovitsaWinter", caption: "Malyovitsa hut in snow",
              source: URL(string: "https://commons.wikimedia.org/wiki/File:H_Maliovica_IMG_3256.jpg")!, license: "4.0"),
        Photo(asset: "HutMalyovitsaAutumn", caption: "Malyovitsa hut in autumn",
              source: URL(string: "https://commons.wikimedia.org/wiki/File:Maliovica_hut_IMG_1853.jpg")!, license: "3.0")
    ]
    private static let elevations: [String: Int] = {
        guard let data = NSDataAsset(name: "PlaceElevations")?.data else { return [:] }
        return (try? JSONDecoder().decode([String: Int].self, from: data)) ?? [:]
    }()

    let place: Place
    let manifest: RegionManifest
    let canPlan: Bool
    let receiptRevision: UInt64
    let plan: () -> Void
    let showReportOnMap: (StoredReport) -> Void

    @State private var page: Page = .place
    @State private var photoIndex = 0
    @State private var galleryReturn: Page = .place

    var body: some View {
        switch page {
        case .place:
            AtlasSheet(place.name) {
                Text(placeSummary).foregroundStyle(AtlasStyle.muted)
                if canPlan {
                    Button(action: plan) {
                        Label("Plan a route", systemImage: "point.topleft.down.to.point.bottomright.curvepath")
                    }
                    .buttonStyle(AtlasActionStyle())
                }
                if isMalyovitsaHut { phoneLink }
                journeyRow(reportsTitle, icon: "text.bubble") { page = .reports }
                if isMalyovitsaHut {
                    photoPreviews
                    journeyRow("Hut information", icon: "info.circle") { page = .information }
                }
            }
        case .information:
            AtlasSheet("Hut information", back: { page = .place }) {
                Text("The hut sits in the Malyovitsa River valley in northwestern Rila. It opened as a mountain shelter in 1934 and is a stop on the E4 trail.")
                photoPreviews
                Text("Call the hut for current information about accommodation, food, and water.")
                    .foregroundStyle(AtlasStyle.muted)
                Link("Read more on Wikipedia", destination: Self.hutArticle)
                    .frame(minHeight: 44, alignment: .leading)
                DisclosureGroup("Sources and licenses") {
                    VStack(alignment: .leading, spacing: 10) {
                        Link("Wikipedia article, CC BY-SA 4.0", destination: Self.hutArticle)
                        Link("Contact listed by the Bulgarian Tourist Union", destination: Self.hutSite)
                        Link("CC BY-SA 4.0", destination: URL(string: "https://creativecommons.org/licenses/by-sa/4.0/")!)
                    }
                    .font(.subheadline)
                }
                .frame(minHeight: 44)
                phoneLink
            }
        case .photos:
            let photo = Self.photos[photoIndex]
            AtlasSheet("Hut photos", back: { page = galleryReturn }) {
                Image(photo.asset)
                    .resizable().scaledToFit()
                    .frame(maxWidth: .infinity)
                    .clipShape(RoundedRectangle(cornerRadius: 16))
                    .accessibilityLabel(photo.caption)
                HStack {
                    Button {
                        photoIndex -= 1
                    } label: {
                        Label("Previous photo", systemImage: "chevron.left").labelStyle(.iconOnly)
                            .frame(width: 44, height: 44)
                    }
                    .disabled(photoIndex == 0)
                    Spacer()
                    Text("\(photoIndex + 1) of \(Self.photos.count)").font(.subheadline)
                    Spacer()
                    Button {
                        photoIndex += 1
                    } label: {
                        Label("Next photo", systemImage: "chevron.right").labelStyle(.iconOnly)
                            .frame(width: 44, height: 44)
                    }
                    .disabled(photoIndex == Self.photos.count - 1)
                }
                DisclosureGroup("Source and license") {
                    VStack(alignment: .leading, spacing: 10) {
                        Link("Deyan Vasilev (Dido3), Wikimedia Commons", destination: photo.source)
                        Link("CC BY-SA \(photo.license)", destination: photo.licenseURL)
                    }
                    .font(.subheadline)
                }
                .frame(minHeight: 44)
            }
        case .reports:
            let point = RelevancePoint(latitude: place.latE7, longitude: place.lonE7)
            ExploreScopedReports(title: reportsTitle, manifest: manifest,
                                 context: RelevanceContext(manualArea: RelevanceArea(center: point, radius: 1000)),
                                 receiptRevision: receiptRevision,
                                 back: { page = .place }, onMap: showReportOnMap)
        }
    }

    private var isMalyovitsaHut: Bool { place.id == Self.hutID }

    private var reportsTitle: String {
        switch place.kind {
        case "hut": "Reports near the hut"
        case "peak": "Reports near the summit"
        default: "Reports near this place"
        }
    }

    private var placeSummary: String {
        let kind: String
        switch place.kind {
        case "hut": kind = "Mountain hut"
        case "peak": kind = "Summit"
        case "shelter": kind = "Shelter"
        case "trailhead": kind = "Trailhead"
        case "water": kind = "Water"
        default: kind = manifest.name
        }
        let elevation: Int? = switch place.id {
        case Self.hutID: 1976
        case Self.summitID: 2729
        default: Self.elevations[place.id]
        }
        guard let elevation else { return kind }
        return "\(kind) · \(elevation.formatted()) m"
    }

    private var phoneLink: some View {
        Link(destination: Self.hutPhone) {
            Label("Call the hut", systemImage: "phone")
                .frame(maxWidth: .infinity, minHeight: 44)
        }
        .buttonStyle(.bordered)
    }

    private var photoPreviews: some View {
        HStack(spacing: 10) {
            ForEach(Self.photos.indices, id: \.self) { index in
                let photo = Self.photos[index]
                Button {
                    photoIndex = index
                    galleryReturn = page
                    page = .photos
                } label: {
                    Image(photo.asset)
                        .resizable().scaledToFill()
                        .frame(maxWidth: .infinity)
                        .frame(height: 102)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                        .accessibilityLabel(photo.caption)
                }
                .buttonStyle(.plain)
            }
        }
    }

    private func journeyRow(_ title: String, icon: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack {
                AtlasRow(title: title, icon: icon)
                Image(systemName: "chevron.right").font(.caption).accessibilityHidden(true)
            }
        }
        .buttonStyle(.plain)
    }
}

struct ExploreScopedReports: View {
    let title: String
    let manifest: RegionManifest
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
        let bounds = manifest.boundsE7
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

struct ExploreRouteDetails: View {
    let route: HikingRoute
    let title: String
    let origin: String
    let edit: () -> Void
    let reports: () -> Void
    let start: () -> Void

    var body: some View {
        AtlasSheet(title: title) {
            Text("From " + origin).foregroundStyle(AtlasStyle.muted)
            LabeledContent("Distance", value: "\(route.distanceKm.formatted(.number.precision(.fractionLength(1)))) km")
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier("atlas.route.details.distance")
            LabeledContent("Estimated time", value: Duration.seconds(route.timeSeconds)
                .formatted(.units(allowed: [.hours, .minutes], width: .abbreviated)))
            AtlasDivider()
            if let gain = route.elevationGainMeters, let loss = route.elevationLossMeters {
                Text("Elevation profile").font(.headline)
                profile
                LabeledContent("Ascent", value: "\(gain.formatted()) m")
                LabeledContent("Descent", value: "\(loss.formatted()) m")
            } else {
                Text("Elevation profile unavailable for this map.").foregroundStyle(AtlasStyle.muted)
            }
            AtlasDivider()
            Button(action: reports) {
                AtlasRow(title: "Reports along the route", icon: "text.bubble")
            }
            .buttonStyle(.plain)
            Button("Edit route", action: edit).frame(minHeight: 44)
        } footer: {
            AtlasFooter {
                Button("Start hike", action: start).buttonStyle(AtlasActionStyle())
            }
        }
    }

    private var profile: some View {
        VStack {
            Canvas { graphics, size in
                let samples = route.elevationMeters
                guard samples.count >= 2, let low = samples.min(), let high = samples.max() else { return }
                let span = max(high - low, 1)
                let points = samples.enumerated().map { index, sample in
                    CGPoint(x: size.width * CGFloat(index) / CGFloat(samples.count - 1),
                            y: 4 + (size.height - 8) * (1 - CGFloat((sample - low) / span)))
                }
                guard let first = points.first, let last = points.last else { return }
                var line = Path()
                line.addLines(points)
                var area = line
                area.addLine(to: CGPoint(x: last.x, y: size.height))
                area.addLine(to: CGPoint(x: first.x, y: size.height))
                area.closeSubpath()
                graphics.fill(area, with: .color(AtlasStyle.accent.opacity(0.13)))
                graphics.stroke(line, with: .color(AtlasStyle.accent), lineWidth: 2)
            }
            .frame(height: 120)
            HStack { Text("Start"); Spacer(); Text("Finish") }
                .font(.caption).foregroundStyle(AtlasStyle.muted)
        }
        .accessibilityHidden(true)
    }
}
