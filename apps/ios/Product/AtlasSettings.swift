import CoreBluetooth
import CoreLocation
import SwiftUI
import UIKit

enum AtlasAppearance: String, CaseIterable, Identifiable {
    case system, light, dark, outdoor

    static let preferenceKey = "trailmesh.atlasAppearance"

    var id: Self { self }

    var name: String {
        switch self {
        case .system: "Follow device"
        case .light: "Light"
        case .dark: "Dark"
        case .outdoor: "Outdoor high contrast"
        }
    }

    var scheme: ColorScheme? {
        switch self {
        case .system: nil
        case .light, .outdoor: .light
        case .dark: .dark
        }
    }
}

enum AtlasStyle {
    static let ink = adaptive(0x10293f, 0xedf5f4)
    static let muted = adaptive(0x49627b, 0xb8cbcd)
    static let accent = adaptive(0x164ec7, 0xa9c8ff)
    static let onAccent = adaptive(0xffffff, 0x0b2730)
    static let surface = adaptive(0xffffff, 0x172629)
    static let subtle = adaptive(0xeff3f8, 0x23373b)
    static let rule = adaptive(0xd9e3ef, 0x405356)
    static let mapWash = adaptive(0xeaf3ed, 0x172527)

    private static func adaptive(_ light: UInt32, _ dark: UInt32) -> Color {
        Color(uiColor: UIColor { traits in
            let rgb = traits.userInterfaceStyle == .dark ? dark : light
            return UIColor(red: CGFloat((rgb >> 16) & 0xff) / 255,
                           green: CGFloat((rgb >> 8) & 0xff) / 255,
                           blue: CGFloat(rgb & 0xff) / 255, alpha: 1)
        })
    }
}

struct AtlasSettings: View {
    @Binding var appearance: AtlasAppearance
    let model: ExploreModel
    let location: ExploreLocation
    let openWalkthrough: () -> Void
    let openReports: () -> Void
    let showRegion: () -> Void
    var openDiagnostics: (() -> Void)? = nil
    @State private var page: Page?

    private enum Page { case maps, layers, permissions, appearance, sharing, credits }

    var body: some View {
        switch page {
        case .maps:
            AtlasOfflineMaps(model: model, back: showSettings, showOnMap: showRegion)
        case .layers:
            CairnLayers(back: showSettings)
        case .permissions:
            AtlasPermissions(location: location, back: showSettings)
        case .appearance:
            AtlasSheet("Appearance", back: showSettings) {
                ForEach(AtlasAppearance.allCases) { option in
                    Button { appearance = option } label: {
                        AtlasRow(title: option.name, icon: appearance == option ? "checkmark.circle.fill" : "circle")
                    }
                    .buttonStyle(.plain)
                    .accessibilityAddTraits(appearance == option ? .isSelected : [])
                    AtlasDivider()
                }
            }
        case .sharing:
            AtlasSheet("Sharing and privacy", back: showSettings) {
                Text("Trail reports are public. Nearby can pass your report and its selected location to other hikers while TrailMesh is open.")
                Button(action: openReports) {
                    AtlasRow(title: "Saved reports", subtitle: "View history and remove eligible expired reports", icon: "text.bubble")
                }
                .buttonStyle(.plain)
            }
        case .credits:
            AtlasMapCredits(attribution: model.attribution, back: showSettings)
        case nil:
            AtlasSheet("Settings", grouped: true) {
                group("Maps") {
                    setting("Offline maps and storage", subtitle: model.hasDownloadedMap ? "Rila is downloaded" : nil,
                            icon: "map", page: .maps)
                    AtlasDivider()
                    setting("Map layers", icon: "square.2.layers.3d", page: .layers)
                }
                group("On this phone") {
                    setting("Location and Bluetooth", icon: "location", page: .permissions)
                    AtlasDivider()
                    setting("Appearance", icon: "moon", detail: appearance.name, page: .appearance)
                }
                group("Your data") {
                    setting("Sharing and privacy", icon: "antenna.radiowaves.left.and.right", page: .sharing)
                }
                group("About Cairn") {
                    Button(action: openWalkthrough) {
                        settingsRow("Welcome tour", icon: "mountain.2")
                    }
                    .buttonStyle(.plain)
                    AtlasDivider()
                    setting("Map data and licences", icon: "info.circle", page: .credits)
                    if let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String {
                        AtlasDivider()
                        AtlasRow(title: "App version", icon: "app", detail: version)
                    }
                    if let openDiagnostics {
                        AtlasDivider()
                        Button(action: openDiagnostics) { settingsRow("Developer tools", icon: "ellipsis") }
                            .buttonStyle(.plain)
                    }
                }
            }
        }
    }

    private func showSettings() { page = nil }

    private func setting(_ title: String, subtitle: String? = nil, icon: String, detail: String? = nil, page: Page) -> some View {
        Button { self.page = page } label: {
            settingsRow(title, icon: icon, subtitle: subtitle, detail: detail)
        }
        .buttonStyle(.plain)
    }

    private func settingsRow(_ title: String, icon: String, subtitle: String? = nil, detail: String? = nil) -> some View {
        HStack {
            AtlasRow(title: title, subtitle: subtitle, icon: icon, detail: detail)
            Image(systemName: "chevron.right")
                .font(.caption.weight(.medium))
                .foregroundStyle(AtlasStyle.muted)
                .accessibilityHidden(true)
        }
        .contentShape(Rectangle())
    }

    private func group<Content: View>(_ title: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).font(.subheadline.weight(.medium)).foregroundStyle(AtlasStyle.muted)
                .padding(.leading, 12)
                .accessibilityAddTraits(.isHeader)
            VStack(spacing: 0, content: content)
                .padding(.horizontal, 14)
                .background(AtlasStyle.surface, in: RoundedRectangle(cornerRadius: 20))
        }
        .padding(.bottom, 10)
    }
}

struct CairnLayers: View {
    var back: (() -> Void)? = nil
    @AppStorage("showTerrain") private var terrain = true
    @AppStorage("showPeaks") private var peaks = true
    @AppStorage("showReports") private var reports = true

    var body: some View {
        AtlasSheet("Map layers", back: back) {
            Picker("Map style", selection: $terrain) {
                Text("Terrain").tag(true)
                Text("Light").tag(false)
            }.pickerStyle(.segmented)
            Toggle("Peak labels", isOn: $peaks).frame(minHeight: 48)
            AtlasDivider()
            Toggle("Trail reports", isOn: $reports).frame(minHeight: 48)
        }.tint(AtlasStyle.accent)
    }
}

struct AtlasOfflineMaps: View {
    let model: ExploreModel
    var back: (() -> Void)? = nil
    let showOnMap: () -> Void
    @State private var detail = false
    @State private var credits = false
    @State private var replacing = false
    @State private var removing = false

    var body: some View {
        Group {
            if credits {
                AtlasMapCredits(attribution: model.attribution, back: { credits = false })
            } else if detail {
                AtlasSheet("Rila National Park", back: { detail = false }) {
                    switch model.state {
                    case .ready(let resources):
                        Text("Available offline").foregroundStyle(AtlasStyle.muted)
                        Text("Includes trails, huts, and summits in the downloaded region.")
                        LabeledContent("Map storage", value: ByteCountFormatter.string(
                            fromByteCount: resources.region.manifest.files.reduce(0) { $0 + $1.bytes }, countStyle: .file
                        ))
                        Button("Show on map", action: showOnMap).frame(minHeight: 44)
                        Button("Remove downloaded map", role: .destructive) { removing = true }
                            .buttonStyle(AtlasActionStyle(destructive: true))
                    case .checking:
                        ProgressView("Checking saved maps…")
                    case .removing:
                        ProgressView("Removing map…")
                    case .downloading:
                        ProgressView("Downloading and checking map files…")
                        Button("Cancel download", role: .cancel) { model.cancel() }
                            .frame(minHeight: 44)
                    case .downloadFailed(let message):
                        Text(message).foregroundStyle(AtlasStyle.muted)
                        Button("Try again") { model.download() }.buttonStyle(AtlasActionStyle())
                    case .needsRepair(let message):
                        Text(message).foregroundStyle(AtlasStyle.muted)
                        Button("Replace download") { replacing = true }.buttonStyle(AtlasActionStyle())
                    case .mapFailed:
                        Text("TrailMesh couldn’t open the saved map.")
                        Button("Reopen map") { Task { await model.reopen() } }.buttonStyle(AtlasActionStyle())
                    case .needsDownload:
                        Text("Download the trails, huts, and summits in this region to use them offline.")
                        Button("Download Rila") { model.download() }.buttonStyle(AtlasActionStyle())
                    }
                    if let notice = model.storageNotice { Text(notice).foregroundStyle(AtlasStyle.muted) }
                }
            } else {
                AtlasSheet("Offline maps", back: back) {
                    Text(model.hasDownloadedMap ? "Downloaded maps" : "Available regions")
                        .font(.subheadline.weight(.semibold)).foregroundStyle(AtlasStyle.muted)
                        .accessibilityAddTraits(.isHeader)
                    Button { detail = true } label: {
                        AtlasRow(title: "Rila National Park",
                                 subtitle: model.hasDownloadedMap ? "Available offline" : "Trails, huts, and summits",
                                 icon: "square.3.layers.3d")
                    }
                    .buttonStyle(.plain)
                    AtlasDivider()
                    Button("Map data and licences") { credits = true }
                        .frame(minHeight: 44)
                }
            }
        }
        .confirmationDialog("Replace the saved map?", isPresented: $replacing, titleVisibility: .visible) {
            Button("Replace and download", role: .destructive) { model.download(replacing: true) }
        } message: {
            Text("TrailMesh will remove the saved copy before downloading a replacement.")
        }
        .confirmationDialog("Remove the downloaded map?", isPresented: $removing, titleVisibility: .visible) {
            Button("Remove map", role: .destructive) { model.removeDownloadedMap() }
        } message: {
            Text("You’ll need to download it again to use trails, search and routes in this region.")
        }
    }
}

struct AtlasMapCredits: View {
    let attribution: String
    var back: (() -> Void)? = nil

    var body: some View {
        AtlasSheet("Map data and licences", back: back) {
            Text(attribution)
            Link("OpenStreetMap licence", destination: URL(string: "https://www.openstreetmap.org/copyright")!)
                .frame(minHeight: 44)
            AtlasDivider()
            Link("Terrain credits", destination: URL(string: "https://github.com/tilezen/joerd/blob/master/docs/attribution.md")!)
                .frame(minHeight: 44)
        }
    }
}

private struct AtlasPermissions: View {
    @Environment(\.openURL) private var openURL
    @Environment(\.scenePhase) private var scenePhase
    @State private var bluetooth = CBManager.authorization
    let location: ExploreLocation
    let back: () -> Void

    var body: some View {
        AtlasSheet("Location and Bluetooth", back: back) {
            VStack(alignment: .leading, spacing: 12) {
                LabeledContent("Location", value: locationStatus)
                Text("Location shows where you are on the map and can pin a report when you choose.")
                    .foregroundStyle(.secondary)
                LabeledContent("Bluetooth access", value: bluetoothStatus)
                Text("TrailMesh requests Bluetooth access when you start Nearby.")
                    .foregroundStyle(.secondary)
            }
            Button("Open iPhone Settings") {
                guard let url = URL(string: UIApplication.openSettingsURLString) else { return }
                openURL(url)
            }
            .buttonStyle(AtlasActionStyle())
        }
        .onChange(of: scenePhase, initial: true) { _, phase in
            if phase == .active { bluetooth = CBManager.authorization }
        }
    }

    private var locationStatus: String {
        switch location.authorization {
        case .notDetermined: "Ask when needed"
        case .authorizedWhenInUse, .authorizedAlways: "Allowed"
        case .denied: "Off"
        case .restricted: "Restricted"
        @unknown default: "Unavailable"
        }
    }

    private var bluetoothStatus: String {
        switch bluetooth {
        case .notDetermined: "Ask when needed"
        case .allowedAlways: "Allowed"
        case .denied: "Off"
        case .restricted: "Restricted"
        @unknown default: "Unavailable"
        }
    }
}
