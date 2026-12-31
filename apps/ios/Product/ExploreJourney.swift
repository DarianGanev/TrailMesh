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
