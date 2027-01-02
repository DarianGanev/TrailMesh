import CoreBluetooth
import CoreLocation
import SwiftUI
import UIKit
import WebKit
import TrailMeshReports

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
    let hiking: Bool
    var openDiagnostics: (() -> Void)? = nil
    @State private var showContacts = false
    @State private var page: Page?
    @Environment(\.colorScheme) private var scheme
    fileprivate static let thumbnail = NSDataAsset(name: "CairnTerrain").flatMap { UIImage(data: $0.data) }

    @State private var pageHeight: CGFloat = 0
    private enum Page { case maps, layers, permissions, appearance, sharing, credits }

    var body: some View {
        settingsPage
            .sheet(isPresented: $showContacts) {
                PrivateContactsView {
                    ProductNearbyRadio(serviceID: "org.trailmesh.letters.v1")
                }
                .tint(AtlasStyle.accent)
            }
            .presentationCornerRadius(30)
            .presentationBackground(page == nil ? AtlasStyle.subtle : AtlasStyle.surface)
            .presentationBackgroundInteraction(.enabled)
            .presentationDragIndicator(.hidden)
            .onPreferenceChange(AtlasSheetHeight.self) { height in
                pageHeight = height.rounded(.up)
            }
            .presentationDetents([.height(pageHeight > 0 ? min(pageHeight, 620) : 340), .large])
    }

    @ViewBuilder private var settingsPage: some View {
        switch page {
        case .maps:
            AtlasOfflineMaps(model: model, back: showSettings, showOnMap: showRegion, hiking: hiking)
        case .layers:
            CairnLayers(back: showSettings)
        case .permissions:
            AtlasPermissions(location: location, back: showSettings)
        case .appearance:
            AtlasSheet("Appearance", back: showSettings) {
                VStack(spacing: 0) {
                    ForEach(AtlasAppearance.allCases) { option in
                        Button { appearance = option } label: {
                            AtlasRow(title: option.name, icon: appearance == option ? "checkmark.circle.fill" : "circle")
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(appearance == option ? .isSelected : [])
                        AtlasDivider()
                    }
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
                    Button { page = .maps } label: {
                        HStack(spacing: 12) {
                            if let image = Self.thumbnail {
                                Image(uiImage: image).resizable().scaledToFill().frame(width: 44, height: 44)
                                    .clipShape(RoundedRectangle(cornerRadius: 10)).accessibilityHidden(true)
                            }
                            AtlasRow(title: "Offline maps", subtitle: model.hasDownloadedMap ? "\(model.selected.name) · Downloaded" : "Browse regions")
                            Image(systemName: "chevron.right").font(.caption).foregroundStyle(AtlasStyle.muted)
                                .accessibilityHidden(true)
                        }
                        .frame(minHeight: 68)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    AtlasDivider()
                    setting("Map layers", icon: "square.2.layers.3d", page: .layers)
                        .accessibilityIdentifier("atlas.settings.layers")
                }
                group("Appearance") {
                    HStack {
                        Button { page = .appearance } label: {
                            AtlasRow(title: "Dark appearance", icon: "moon")
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Choose appearance mode")
                        Toggle("Dark appearance", isOn: Binding(
                            get: { scheme == .dark },
                            set: { appearance = $0 ? .dark : .light }
                        )).labelsHidden().tint(AtlasStyle.accent)
                    }
                }
                group("About TrailMesh") {
                    Button(action: openWalkthrough) {
                        settingsRow("Welcome tour", icon: "mountain.2")
                    }
                    .buttonStyle(.plain)
                    AtlasDivider()
                    setting("Map and photo credits", subtitle: "OpenStreetMap contributors and other sources", icon: "info.circle", page: .credits)
                }
                group("On this phone") {
                    setting("Location and Bluetooth", icon: "location", page: .permissions)
                    AtlasDivider()
                    Button { showContacts = true } label: {
                        settingsRow("Private contacts", icon: "person.2")
                    }
                    .buttonStyle(.plain)
                    AtlasDivider()
                    setting("Sharing and privacy", icon: "antenna.radiowaves.left.and.right", page: .sharing)
                    AtlasDivider()
                    setting("Appearance options", icon: "sun.max", detail: appearance.name, page: .appearance)
                    if let version = Bundle.main.object(forInfoDictionaryKey: "TrailMeshVersion") as? String {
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
        .frame(minHeight: 64)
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
        .padding(.bottom, 14)
    }
}

struct CairnLayers: View {
    var back: (() -> Void)? = nil
    @AppStorage("showTerrain") private var terrain = true
    @AppStorage("showPeaks") private var peaks = true
    @AppStorage("showReports") private var reports = true

    var body: some View {
        AtlasSheet("Map layers", back: back, largeTitle: true) {
            HStack(spacing: 0) {
                style("Terrain", shaded: true)
                style("Light", shaded: false)
            }
            .padding(4)
            .background(AtlasStyle.subtle, in: Capsule())
            VStack(spacing: 0) {
                AtlasDivider()
                layer("Peak labels", icon: "mountain.2", enabled: $peaks)
                AtlasDivider()
                layer("Trail reports", icon: "exclamationmark.triangle", enabled: $reports)
                AtlasDivider()
                WorldMapButton()
            }
        }
        .tint(AtlasStyle.accent)
    }

    private func style(_ title: String, shaded: Bool) -> some View {
        Button { terrain = shaded } label: {
            Text(title).font(.callout.weight(.medium))
                .foregroundStyle(terrain == shaded ? AtlasStyle.ink : AtlasStyle.muted)
                .frame(maxWidth: .infinity, minHeight: 44)
                .background(terrain == shaded ? AtlasStyle.surface : .clear, in: Capsule())
                .shadow(color: .black.opacity(terrain == shaded ? 0.09 : 0), radius: 3, y: 1)
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(terrain == shaded ? .isSelected : [])
    }

    private func layer(_ title: String, icon: String, enabled: Binding<Bool>) -> some View {
        Button {
            enabled.wrappedValue.toggle()
        } label: {
            HStack {
                AtlasRow(title: title, icon: icon)
                Capsule()
                    .strokeBorder(AtlasStyle.muted, lineWidth: 1.2)
                    .frame(width: 16, height: 10)
                    .overlay(alignment: enabled.wrappedValue ? .trailing : .leading) {
                        Circle().fill(AtlasStyle.muted).frame(width: 4, height: 4)
                            .padding(.horizontal, 3)
                    }
            }
            .frame(minHeight: 64)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityRepresentation {
            Toggle(title, isOn: enabled)
        }
    }
}

private struct WorldMapButton: View {
    @State private var showingMap = false
    @State private var failed = false

    var body: some View {
        Button {
            failed = false
            showingMap = true
        } label: {
            HStack {
                AtlasRow(title: "Online world map", subtitle: "OpenStreetMap · Uses internet data", icon: "globe")
                Image(systemName: "chevron.right").font(.caption).foregroundStyle(AtlasStyle.muted)
            }
            .frame(minHeight: 64)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .fullScreenCover(isPresented: $showingMap) {
            NavigationStack {
                Group {
                    if failed {
                        Button("Map unavailable. Tap to retry") { failed = false }
                    } else {
                        WorldMap(failed: $failed)
                    }
                }
                .navigationTitle("Online world map")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("Done") { showingMap = false }
                    }
                }
            }
        }
    }
}

private struct WorldMap: UIViewRepresentable {
    @Binding var failed: Bool

    func makeCoordinator() -> Coordinator { Coordinator(failed: $failed) }

    func makeUIView(context: Context) -> WKWebView {
        let configuration = WKWebViewConfiguration()
        let viewport = """
        const meta = document.createElement('meta');
        meta.name = 'viewport';
        meta.content = 'width=device-width, initial-scale=1';
        document.head.appendChild(meta);
        """
        configuration.userContentController.addUserScript(
            WKUserScript(source: viewport, injectionTime: .atDocumentEnd, forMainFrameOnly: true)
        )
        let map = WKWebView(frame: .zero, configuration: configuration)
        map.navigationDelegate = context.coordinator
        let url = URL(string: "https://www.openstreetmap.org/export/embed.html?bbox=22.3,41.2,28.8,44.3&layer=mapnik")!
        map.load(URLRequest(url: url))
        return map
    }

    func updateUIView(_ map: WKWebView, context: Context) {}

    final class Coordinator: NSObject, WKNavigationDelegate {
        let failed: Binding<Bool>

        init(failed: Binding<Bool>) { self.failed = failed }

        func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
            failed.wrappedValue = true
        }

        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            failed.wrappedValue = true
        }

        func webView(_ webView: WKWebView, decidePolicyFor response: WKNavigationResponse) async -> WKNavigationResponsePolicy {
            if response.isForMainFrame, let http = response.response as? HTTPURLResponse, http.statusCode >= 400 {
                failed.wrappedValue = true
                return .cancel
            }
            return .allow
        }

        func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction) async -> WKNavigationActionPolicy {
            guard let url = action.request.url, url.scheme == "https" else { return .cancel }
            if action.navigationType == .linkActivated {
                await UIApplication.shared.open(url)
                return .cancel
            }
            return url.host == "www.openstreetmap.org" ? .allow : .cancel
        }
    }
}

struct AtlasOfflineMaps: View {
    let model: ExploreModel
    var back: (() -> Void)? = nil
    let showOnMap: () -> Void
    let hiking: Bool
    @State private var detail = false
    @State private var credits = false
    @State private var downloadChoice: MountainRegion?
    @State private var replacing = false
    @State private var removing = false

    var body: some View {
        Group {
            if credits {
                AtlasMapCredits(attribution: model.attribution, back: { credits = false })
            } else if let region = downloadChoice {
                AtlasSheet(region.name, back: { downloadChoice = nil }) {
                    Text("Download trails, places and offline routing. Your other maps stay on this phone.")
                    Button("Download \(region.name) · \(region.megabytes) MB") {
                        downloadChoice = nil
                        detail = true
                        Task {
                            await model.select(region)
                            if case .needsDownload = model.state, model.selected.id == region.id { model.download() }
                        }
                    }.buttonStyle(AtlasActionStyle())
                }
            } else if detail {
                AtlasSheet(model.selected.name, back: { detail = false }) {
                    switch model.state {
                    case .ready(let resources):
                        Text("Available offline").foregroundStyle(AtlasStyle.muted)
                        Text("Includes trails, huts, and summits in the downloaded region.")
                        LabeledContent("Map storage", value: ByteCountFormatter.string(
                            fromByteCount: resources.region.manifest.files.reduce(0) { $0 + $1.bytes }, countStyle: .file
                        ))
                        Button(action: showOnMap) {
                            Label("Show on map", systemImage: "map").frame(maxWidth: .infinity)
                        }
                        .buttonStyle(CairnSecondaryAction())
                        Button(role: .destructive) { removing = true } label: {
                            Text("Remove downloaded map").frame(maxWidth: .infinity)
                        }
                        .buttonStyle(CairnSecondaryAction(danger: true))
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
                        Button("Download \(model.selected.name)") { model.download() }.buttonStyle(AtlasActionStyle())
                    }
                    if let notice = model.storageNotice { Text(notice).foregroundStyle(AtlasStyle.muted) }
                }
            } else {
                AtlasSheet("Offline maps", back: back) {
                    Text(model.hasDownloadedMap ? "Downloaded maps" : "Available regions")
                        .font(.subheadline.weight(.semibold)).foregroundStyle(AtlasStyle.muted)
                        .accessibilityAddTraits(.isHeader)
                    Button { detail = true } label: {
                        HStack(spacing: 12) {
                            if model.selected.id == "rila", let image = AtlasSettings.thumbnail {
                                Image(uiImage: image).resizable().scaledToFill()
                                    .frame(width: 72, height: 72)
                                    .clipShape(RoundedRectangle(cornerRadius: 16))
                                    .accessibilityHidden(true)
                            }
                            AtlasRow(title: model.selected.name,
                                     subtitle: model.hasDownloadedMap ? "Available offline" : "Trails, huts, and summits")
                            Image(systemName: "chevron.right").font(.caption)
                                .foregroundStyle(AtlasStyle.muted).accessibilityHidden(true)
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    AtlasDivider()
                    if hiking {
                        Text("End your hike before changing regions.").foregroundStyle(AtlasStyle.muted)
                    } else {
                        Text("Other regions").font(.subheadline.weight(.semibold)).foregroundStyle(AtlasStyle.muted)
                        ForEach(MountainRegion.catalog.filter { $0.id != model.selected.id }) { region in
                            Button {
                                guard model.saved(region) else {
                                    downloadChoice = region
                                    return
                                }
                                Task {
                                    await model.select(region)
                                    if case .ready = model.state { showOnMap() }
                                    else { detail = true }
                                }
                            } label: {
                                AtlasRow(title: region.name, subtitle: model.saved(region) ? "Open saved map" : "View download · \(region.megabytes) MB", icon: "map")
                            }.buttonStyle(.plain).disabled(!model.canSwitch)
                            AtlasDivider()
                        }
                    }
                    WorldMapButton()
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
            Text("Photos").font(.headline)
            Link("Malyovitsa Peak · Mishlence, CC BY 3.0", destination: URL(string: "https://commons.wikimedia.org/wiki/File:Мальовица.jpg")!)
            Link("Malyovitsa valley · Preslav", destination: URL(string: "https://commons.wikimedia.org/wiki/File:Malyovitsa.JPG")!)
            Text("Open a hut photo to view its source and licence.").foregroundStyle(AtlasStyle.muted)
            AtlasDivider()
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
