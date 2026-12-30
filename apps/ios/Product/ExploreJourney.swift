import SwiftUI
import TrailMeshMaps
import TrailMeshReports
import UIKit

extension Place {
    var displayName: String {
        switch id {
        case "way/91744897": "Malyovitsa Hut"
        case "node/274078291": "Malyovitsa Peak"
        default: name
        }
    }
}

struct ExplorePlaceDetails: View {
    private enum Page {
        case place, information, reports, photos
    }

    private struct Photo: Decodable {
        let asset: String
        let caption: String
        let source: URL
        let credit: String
        let license: String
        let licenseURL: URL?

        var image: Image {
            if let file = Bundle.main.url(forResource: asset, withExtension: "jpg", subdirectory: "guides"),
               let photo = UIImage(contentsOfFile: file.path) {
                return Image(uiImage: photo)
            }
            return Image(asset)
        }
    }

    private struct Guide: Decodable {
        let kind: String
        let summary: String
        let article: URL
        let elevation: Int?
        let photos: [Photo]
    }

    private static let guides: [String: Guide] = {
        guard let file = Bundle.main.url(forResource: "places", withExtension: "json", subdirectory: "guides"),
              let data = try? Data(contentsOf: file) else { return [:] }
        return (try? JSONDecoder().decode([String: Guide].self, from: data)) ?? [:]
    }()

    private var guide: Guide? {
        guard let entry = Self.guides[place.id], entry.kind == place.kind else { return nil }
        return entry
    }

    private static let previews: [String: Photo] = {
        guard let file = Bundle.main.url(forResource: "photos", withExtension: "json", subdirectory: "guides"),
              let data = try? Data(contentsOf: file) else { return [:] }
        return (try? JSONDecoder().decode([String: Photo].self, from: data)) ?? [:]
    }()

    private var photos: [Photo] {
        if let guide { return guide.photos }
        if let preview = Self.previews[place.id], preview.source == facts?.image { return [preview] }
        return []
    }

    static let hutID = "way/91744897"
    static let summitID = "node/274078291"
    private static let hutSite = URL(string: "https://www.btsbg.org/hizhi/hizha-malovica")!
    private static let hutArticle = URL(string: "https://bg.wikipedia.org/wiki/Мальовица_(хижа)")!
    private static let hutPhone = URL(string: "tel:+359882966301")!
    private static let elevations: [String: Int] = {
        guard let data = NSDataAsset(name: "PlaceElevations")?.data else { return [:] }
        return (try? JSONDecoder().decode([String: Int].self, from: data)) ?? [:]
    }()

    let place: Place
    let coverage: DownloadedCoverage
    let facts: PlaceFacts?
    let distance: Double?
    let canPlan: Bool
    let reportCount: Int
    let showOnMap: () -> Void
    let receiptRevision: UInt64
    let plan: () -> Void
    let showReportOnMap: (StoredReport) -> Void

    @State private var page: Page = .place
    @State private var photoIndex = 0
    @State private var galleryReturn: Page = .place

    var body: some View {
        switch page {
        case .place:
            VStack(alignment: .leading, spacing: 0) {
                ScrollView {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(place.displayName).font(.title.bold()).accessibilityAddTraits(.isHeader)
                        if let guide {
                            Text(subtitle).font(.subheadline).foregroundStyle(AtlasStyle.muted)
                            if !photos.isEmpty { photoPreviews.padding(.top, 8) }
                            if let height = guide.elevation ?? facts?.elevation ?? Self.elevations[place.id] {
                                AtlasRow(title: "Elevation", icon: "mountain.2", detail: "\(height.formatted()) m")
                            }
                            Text(guide.summary).font(.subheadline).lineSpacing(3).foregroundStyle(AtlasStyle.muted)
                            if isMalyovitsaHut {
                                phoneLink
                                journeyRow("Hut information", icon: "info.circle") { page = .information }
                            }
                        } else {
                            Text(placeSummary).foregroundStyle(AtlasStyle.muted)
                            if !photos.isEmpty { photoPreviews.padding(.top, 8) }
                            if let summary = facts?.summary {
                                Text(summary).font(.subheadline).lineSpacing(3)
                            }
                        }
                        if let distance {
                            let value = distance < 1000 ? "\(Int(distance)) m" : String(format: "%.1f km", distance / 1000)
                            Text("\(value) away · straight line").font(.subheadline).foregroundStyle(AtlasStyle.muted)
                        }
                        if let attributes = facts?.attributes {
                            ForEach(attributes.keys.sorted(), id: \.self) { key in
                                Text("\(key) · \(attributes[key] ?? "")").font(.subheadline)
                            }
                        }
                        VStack(spacing: 0) {
                            AtlasDivider()
                            journeyRow("Reports here", icon: "text.bubble", detail: "\(reportCount) recent") { page = .reports }
                            AtlasDivider()
                            PlaceWeatherPanel(place: place, elevation: guide?.elevation ?? facts?.elevation ?? Self.elevations[place.id])
                                .id(place.id)
                            AtlasDivider()
                            journeyRow("Show on map", icon: "mappin.circle", action: showOnMap)
                        }
                        placeResources
                    }
                    .measureSheetSection()
                }
                if canPlan {
                    Button(action: plan) {
                        Label("Plan a hike", systemImage: "point.topleft.down.to.point.bottomright.curvepath")
                    }.buttonStyle(AtlasActionStyle()).padding(.top, 8)
                    .measureSheetSection()
                }
            }
            .foregroundStyle(AtlasStyle.ink)
            .padding(.horizontal, 20)
            .padding(.top, 20)
            .padding(.bottom, 8)
            .transformPreference(AtlasSheetHeight.self) { $0 += 28 }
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
            if photos.indices.contains(photoIndex) {
                let photo = photos[photoIndex]
                AtlasSheet(place.kind == "hut" ? "Hut photos" : "Summit photos", back: { page = galleryReturn }) {
                    photo.image
                        .resizable().scaledToFit()
                        .frame(maxWidth: .infinity)
                        .clipShape(RoundedRectangle(cornerRadius: 16))
                        .accessibilityLabel(photo.caption)
                    if photos.count > 1 {
                        HStack {
                            Button { photoIndex -= 1 } label: {
                                Label("Previous photo", systemImage: "chevron.left").labelStyle(.iconOnly)
                                    .frame(width: 44, height: 44)
                            }.disabled(photoIndex == 0)
                            Spacer()
                            Text("\(photoIndex + 1) of \(photos.count)").font(.subheadline)
                            Spacer()
                            Button { photoIndex += 1 } label: {
                                Label("Next photo", systemImage: "chevron.right").labelStyle(.iconOnly)
                                    .frame(width: 44, height: 44)
                            }.disabled(photoIndex == photos.count - 1)
                        }
                    }
                    DisclosureGroup("Source and license") {
                        VStack(alignment: .leading, spacing: 10) {
                            Link("\(photo.credit) · Wikimedia Commons", destination: photo.source)
                            if let license = photo.licenseURL {
                                Link(photo.license, destination: license)
                            } else {
                                Text(photo.license)
                            }
                        }
                        .font(.subheadline)
                    }
                    .frame(minHeight: 44)
                }
            } else {
                Color.clear.onAppear { page = .place }
            }
        case .reports:
            let point = RelevancePoint(latitude: place.latE7, longitude: place.lonE7)
            ExploreScopedReports(title: reportsTitle, coverage: coverage,
                                 context: RelevanceContext(manualArea: RelevanceArea(center: point, radius: 1000)),
                                 receiptRevision: receiptRevision,
                                 back: { page = .place }, onMap: showReportOnMap)
        }
    }

    @ViewBuilder private var placeResources: some View {
        if let landmarks = facts?.nearby, !landmarks.isEmpty {
            DisclosureGroup("Nearby landmarks") {
                VStack(alignment: .leading, spacing: 10) {
                    Text("Straight-line distances").font(.caption).foregroundStyle(AtlasStyle.muted)
                    ForEach(landmarks.indices, id: \.self) { index in
                        let item = landmarks[index]
                        HStack {
                            Text(item.name)
                            Spacer()
                            Text(item.metres < 1000 ? "\(item.metres) m" : String(format: "%.1f km", Double(item.metres) / 1000))
                        }
                    }
                }.font(.subheadline).padding(.vertical, 8)
            }.frame(minHeight: 44)
        }
        if let article = guide?.article ?? facts?.article, article.scheme == "https",
           ["bg.wikipedia.org", "en.wikipedia.org"].contains(article.host ?? "") {
            Link("Read on Wikipedia ↗", destination: article)
                .font(.subheadline).underline().tint(AtlasStyle.accent).frame(minHeight: 44)
            if guide == nil && facts?.excerpt == true {
                Link("Wikipedia contributors · CC BY-SA 4.0", destination: URL(string: "https://creativecommons.org/licenses/by-sa/4.0/")!)
                    .font(.caption).frame(minHeight: 44)
            }
        }
        if photos.isEmpty, let image = facts?.image, image.scheme == "https", image.host == "commons.wikimedia.org" {
            Link("Photo on Wikimedia Commons ↗", destination: image).frame(minHeight: 44)
        }
        if let id = facts?.wikidata, id.range(of: "^Q[1-9][0-9]*$", options: .regularExpression) != nil,
           let url = URL(string: "https://www.wikidata.org/wiki/" + id) {
            Link("Wikidata ↗", destination: url).frame(minHeight: 44)
        }
    }

    private var isMalyovitsaHut: Bool { place.id == Self.hutID }

    private var subtitle: String {
        if isMalyovitsaHut { return "Хижа Мальовица · Rila National Park" }
        if place.id == Self.summitID { return "Връх Мальовица · Rila National Park" }
        return place.kind == "hut" ? "Mountain hut" : "Summit"
    }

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
        default: kind = coverage.name(at: MapPoint(latE7: place.latE7, lonE7: place.lonE7)) ?? "Place"
        }
        let elevation: Int? = switch place.id {
        case Self.hutID: 1976
        case Self.summitID: 2729
        default: facts?.elevation ?? Self.elevations[place.id]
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
        GeometryReader { proxy in
            HStack(spacing: 4) {
                ForEach(photos.indices, id: \.self) { index in
                    let photo = photos[index]
                    let span = max(0, proxy.size.width - 4)
                    let width = photos.count == 1 ? proxy.size.width : span * (index == 0 ? 0.62 : 0.38)
                    Button {
                        photoIndex = index
                        galleryReturn = page
                        page = .photos
                    } label: {
                        photo.image
                            .resizable().scaledToFill()
                            .frame(width: width, height: 178)
                            .clipped()
                            .accessibilityLabel(photo.caption)
                    }
                    .buttonStyle(.plain)
                }
            }
        }
        .frame(height: 178)
        .clipShape(RoundedRectangle(cornerRadius: 16))
    }

    private func journeyRow(_ title: String, icon: String, detail: String? = nil, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack {
                AtlasRow(title: title, icon: icon, detail: detail)
                Image(systemName: "chevron.right").font(.caption).accessibilityHidden(true)
            }
        }
        .buttonStyle(.plain)
        .accessibilityLabel(title)
    }
}

private struct PlaceWeatherPanel: View {
    let place: Place
    let elevation: Int?
    @State private var mobile = false
    @State private var loading = false
    @State private var message = ""
    @State private var forecast: PlaceForecast?
    @State private var saved: Date?
    @State private var request: Task<Void, Never>?

    private var key: String {
        "weather.\(place.latE7).\(place.lonE7).\(elevation.map { String($0) } ?? "auto")"
    }

    var body: some View {
        DisclosureGroup("Weather forecast") {
            VStack(alignment: .leading, spacing: 12) {
                TimelineView(.periodic(from: .now, by: 60)) { tick in
                    let hours = forecast?.remaining(at: tick.date) ?? []
                    if let saved, !hours.isEmpty {
                        Text("Saved \(saved.formatted(date: .abbreviated, time: .shortened)) · phone time")
                            .font(.footnote).foregroundStyle(AtlasStyle.muted)
                        ScrollView(.horizontal) {
                            HStack(spacing: 18) {
                                ForEach(hours, id: \.time) { hour in
                                    VStack(alignment: .leading, spacing: 4) {
                                        Text(hour.time, style: .time).foregroundStyle(AtlasStyle.muted)
                                        Text("\(hour.temperature)°C").font(.headline)
                                        Text("Precip. \(hour.precipitation)%")
                                        Text("Wind \(hour.wind) km/h")
                                        Text("Gusts \(hour.gust) km/h")
                                    }.font(.footnote).accessibilityElement(children: .combine)
                                }
                            }.padding(.bottom, 6)
                        }
                    } else {
                        Text("No forecast saved for these hours.").foregroundStyle(AtlasStyle.muted)
                    }
                }
                Text("Mountain forecasts are estimates. Loading sends this place’s coordinates and available elevation to Open-Meteo.")
                    .font(.footnote).foregroundStyle(AtlasStyle.muted)
                Toggle("Allow mobile data for this request", isOn: $mobile).disabled(loading)
                if !message.isEmpty { Text(message).font(.footnote) }
                Button(loading ? "Loading forecast…" : "Load 12-hour forecast") {
                    let allowed = mobile
                    mobile = false
                    loading = true
                    message = ""
                    request = Task { await refresh(allowed) }
                }.buttonStyle(.bordered).disabled(loading)
                Link("Weather by Open-Meteo ↗", destination: URL(string: "https://open-meteo.com/")!)
                    .frame(minHeight: 44)
            }.font(.subheadline).padding(.vertical, 8)
        }
        .frame(minHeight: 44)
        .onAppear {
            let cache = UserDefaults.standard.dictionary(forKey: key)
            saved = cache?["date"] as? Date
            if let data = cache?["data"] as? Data {
                forecast = try? JSONDecoder().decode(PlaceForecast.self, from: data)
            }
        }
        .onDisappear {
            request?.cancel()
            loading = false
        }
    }

    private func refresh(_ allowed: Bool) async {
        defer { if !Task.isCancelled { loading = false } }
        let coordinates = "latitude=\(Double(place.latE7) / 1e7)&longitude=\(Double(place.lonE7) / 1e7)"
        let height = elevation.map { "&elevation=\($0)" } ?? ""
        let fields = "temperature_2m,precipitation_probability,wind_speed_10m,wind_gusts_10m"
        guard let url = URL(string: "https://api.open-meteo.com/v1/forecast?\(coordinates)\(height)&hourly=\(fields)&timeformat=unixtime&forecast_hours=12") else { return }
        let config = URLSessionConfiguration.ephemeral
        config.allowsCellularAccess = allowed
        config.timeoutIntervalForResource = 16
        let session = URLSession(configuration: config)
        defer { session.invalidateAndCancel() }
        do {
            let (data, response) = try await session.data(from: url)
            guard (response as? HTTPURLResponse)?.statusCode == 200, data.count <= 16384 else {
                throw URLError(.badServerResponse)
            }
            let updated = try JSONDecoder().decode(PlaceForecast.self, from: data)
            let date = Date()
            guard !updated.remaining(at: date).isEmpty else { throw URLError(.cannotParseResponse) }
            try Task.checkCancellation()
            UserDefaults.standard.set(["date": date, "data": data] as [String: Any], forKey: key)
            forecast = updated
            saved = date
        } catch {
            if Task.isCancelled { return }
            message = allowed ? "Forecast unavailable. Try again later." : "Forecast unavailable. Check Wi-Fi or allow mobile data."
        }
    }
}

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

struct CairnProfile: View {
    let route: HikingRoute
    let hiking: Bool
    let remaining: Double?
    @State private var selection: Double?

    private var progress: Double? {
        guard hiking, let remaining, route.distanceKm > 0 else { return nil }
        return max(0, min(1, 1 - remaining / route.distanceKm))
    }

    private func metres(_ height: Double) -> String {
        "\(Int(height.rounded()).formatted()) m"
    }

    private var readout: String {
        let samples = route.elevationMeters
        guard let selection, samples.count > 1 else { return "Slide along the trail" }
        let index = Int((selection * Double(samples.count - 1)).rounded())
        return (route.distanceKm * selection).formatted(.number.precision(.fractionLength(1))) + " km · " + metres(samples[index])
    }

    var body: some View {
        let values = route.elevationMeters
        if values.count > 1, let low = values.min(), let high = values.max() {
            if hiking {
                graph(values, low: low, high: high)
                    .frame(height: 37)
                    .accessibilityHidden(true)
            } else {
                profile(values, low: low, high: high)
            }
        } else if !hiking {
            Text("Elevation profile unavailable for this map.").font(.subheadline).foregroundStyle(AtlasStyle.muted)
        }
    }

    private func profile(_ values: [Double], low: Double, high: Double) -> some View {
        VStack(spacing: 8) {
            HStack {
                Text("Elevation").font(.subheadline.weight(.semibold))
                Spacer()
                Text(readout).font(.footnote).foregroundStyle(AtlasStyle.muted)
            }
            HStack(alignment: .top, spacing: 8) {
                VStack(spacing: 4) {
                    interactiveGraph(values, low: low, high: high)
                    distanceLabels
                }
                VStack(alignment: .leading) {
                    Text(metres(high))
                    Spacer()
                    Text(metres(low))
                }.frame(height: 74)
            }
            .font(.caption2)
            .foregroundStyle(AtlasStyle.muted)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Elevation profile")
        .accessibilityValue(readout + ", " + metres(low) + " to " + metres(high))
        .accessibilityIdentifier("atlas.route.profile")
        .accessibilityAdjustableAction { direction in
            let step: Double = direction == .increment ? 0.05 : -0.05
            let next = (selection ?? 0) + step
            selection = max(0, min(1, next))
        }
    }

    private func interactiveGraph(_ values: [Double], low: Double, high: Double) -> some View {
        GeometryReader { proxy in
            let width = max(proxy.size.width, 1)
            graph(values, low: low, high: high)
                .contentShape(Rectangle())
                .gesture(DragGesture(minimumDistance: 0).onChanged { event in
                    let fraction = Double(event.location.x / width)
                    selection = min(1, max(0, fraction))
                })
        }
        .frame(height: 74)
    }

    private var distanceLabels: some View {
        HStack(spacing: 0) {
            ForEach(0..<4) { tick in
                let distance = route.distanceKm * Double(tick) / 4.0
                Text(distance.formatted(.number.precision(.fractionLength(0...1))))
                Spacer(minLength: 0)
            }
            Text(route.distanceKm.formatted(.number.precision(.fractionLength(1))) + " km")
        }
    }

    private func graph(_ values: [Double], low: Double, high: Double) -> some View {
        Canvas { ctx, size in
            let span = max(high - low, 1)
            let points = values.enumerated().map { index, value in
                CGPoint(x: size.width * CGFloat(index) / CGFloat(values.count - 1),
                        y: 3 + (size.height - (hiking ? 12 : 8)) * CGFloat((high - value) / span))
            }
            if !hiking {
                for fraction: CGFloat in [0.05, 0.5, 0.95] {
                    var rule = Path()
                    rule.move(to: CGPoint(x: 0, y: size.height * fraction))
                    rule.addLine(to: CGPoint(x: size.width, y: size.height * fraction))
                    ctx.stroke(rule, with: .color(AtlasStyle.rule), style: StrokeStyle(lineWidth: 1, dash: [3, 3]))
                }
            }
            var line = Path()
            line.addLines(points)
            var fill = line
            let baselineY = hiking ? size.height - 9 : size.height
            fill.addLine(to: CGPoint(x: size.width, y: baselineY))
            fill.addLine(to: CGPoint(x: 0, y: baselineY))
            fill.closeSubpath()
            let gradient = Gradient(colors: [AtlasStyle.accent.opacity(0.32), AtlasStyle.accent.opacity(0.05)])
            ctx.fill(fill, with: .linearGradient(gradient, startPoint: .zero, endPoint: CGPoint(x: 0, y: baselineY)))
            ctx.stroke(line, with: .color(AtlasStyle.accent), lineWidth: 1.8)
            if let fraction = hiking ? progress : selection {
                let p = points[Int((fraction * Double(points.count - 1)).rounded())]
                let x = hiking ? 8 + CGFloat(fraction) * max(0, size.width - 16) : p.x
                let y = hiking ? baselineY : p.y
                if hiking {
                    var baseline = Path()
                    baseline.move(to: CGPoint(x: 0, y: y))
                    baseline.addLine(to: CGPoint(x: size.width, y: y))
                    ctx.stroke(baseline, with: .color(AtlasStyle.muted.opacity(0.25)), lineWidth: 4)
                }
                var track = Path()
                track.move(to: CGPoint(x: hiking ? 0 : x, y: hiking ? y : 0))
                track.addLine(to: CGPoint(x: x, y: hiking ? y : size.height))
                ctx.stroke(track, with: .color(AtlasStyle.accent), lineWidth: hiking ? 4 : 1)
                let dot = Path(ellipseIn: CGRect(x: x - 7, y: y - 7, width: 14, height: 14))
                ctx.fill(dot, with: .color(AtlasStyle.accent))
                ctx.stroke(dot, with: .color(.white), lineWidth: 3)
            }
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
