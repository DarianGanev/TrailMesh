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
    static let accent = Color(uiColor: UIColor { traits in
        if traits.userInterfaceStyle == .dark {
            return UIColor(red: 145 / 255, green: 203 / 255, blue: 211 / 255, alpha: 1)
        }
        return UIColor(red: 22 / 255, green: 75 / 255, blue: 86 / 255, alpha: 1)
    })
    static let surface = Color(uiColor: UIColor { traits in
        if traits.userInterfaceStyle == .dark { return .systemBackground }
        return UIColor(red: 246 / 255, green: 248 / 255, blue: 247 / 255, alpha: 1)
    })
}

struct AtlasSettings: View {
    @Binding var appearance: AtlasAppearance
    let model: ExploreModel
    let location: ExploreLocation
    let openWalkthrough: () -> Void
    let openReports: () -> Void

    var body: some View {
        List {
            Section("On this phone") {
                NavigationLink {
                    AtlasOfflineMaps(model: model)
                } label: {
                    Label("Offline maps and storage", systemImage: "square.3.layers.3d")
                }
                NavigationLink {
                    AtlasPermissions(location: location)
                } label: {
                    Label("Location and Bluetooth", systemImage: "location")
                }
                Picker("Appearance", selection: $appearance) {
                    ForEach(AtlasAppearance.allCases) { option in
                        Text(option.name).tag(option)
                    }
                }
                .pickerStyle(.navigationLink)
            }
            Section("Your data") {
                NavigationLink {
                    List {
                        Section("Nearby sharing") {
                            Text("Nearby exchanges public reports while TrailMesh is open and you have started a sharing session.")
                        }
                        Section("Report storage") {
                            Text("Reports are saved on this phone. You can clear eligible expired history from Trail reports.")
                            Button("Open saved reports", action: openReports)
                        }
                    }
                    .navigationTitle("Sharing and privacy")
                    .navigationBarTitleDisplayMode(.inline)
                } label: {
                    Label("Sharing and privacy", systemImage: "antenna.radiowaves.left.and.right")
                }
            }
            Section("About TrailMesh") {
                Button(action: openWalkthrough) {
                    Label("How TrailMesh works", systemImage: "questionmark.circle")
                }
                NavigationLink {
                    AtlasMapCredits(attribution: model.attribution)
                } label: {
                    Label("Map data and licences", systemImage: "info.circle")
                }
                if let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String {
                    LabeledContent("App version", value: version)
                }
            }
        }
        .navigationTitle("Settings")
        .navigationBarTitleDisplayMode(.inline)
    }
}

struct AtlasOfflineMaps: View {
    let model: ExploreModel
    @State private var replacing = false
    @State private var removing = false

    var body: some View {
        List {
            switch model.state {
            case .ready(let resources):
                Section("Downloaded") {
                    regionRow(resources.region.manifest.name)
                    LabeledContent("Map storage", value: ByteCountFormatter.string(
                        fromByteCount: resources.region.manifest.files.reduce(0) { $0 + $1.bytes },
                        countStyle: .file
                    ))
                    Button("Remove downloaded map", role: .destructive) { removing = true }
                }
            case .checking:
                ProgressView("Checking saved maps…")
            case .removing:
                ProgressView("Removing map…")
            case .downloading:
                Section("Available regions") {
                    regionRow("Rila National Park")
                    ProgressView("Downloading and checking map files…")
                    Button("Cancel download", role: .cancel) { model.cancel() }
                }
            case .needsDownload, .downloadFailed, .needsRepair, .mapFailed:
                Section("Available regions") {
                    regionRow("Rila National Park")
                    switch model.state {
                    case .downloadFailed(let message):
                        Text(message).foregroundStyle(.secondary)
                        Button("Try again") { model.download() }
                    case .needsRepair(let message):
                        Text(message).foregroundStyle(.secondary)
                        Button("Replace download") { replacing = true }
                    case .mapFailed:
                        Text("TrailMesh couldn’t open the saved map.").foregroundStyle(.secondary)
                        Button("Reopen map") { Task { await model.reopen() } }
                    default:
                        Button("Download map") { model.download() }
                    }
                }
            }
            if let notice = model.storageNotice {
                Section { Text(notice).foregroundStyle(.secondary) }
            }
            Section {
                NavigationLink("Map data and licences") { AtlasMapCredits(attribution: model.attribution) }
            }
        }
        .navigationTitle("Offline maps")
        .navigationBarTitleDisplayMode(.inline)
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

    private func regionRow(_ name: String) -> some View {
        LabeledContent {
            Text("Bulgaria")
        } label: {
            Label(name, systemImage: "map")
        }
    }
}

struct AtlasMapCredits: View {
    let attribution: String

    var body: some View {
        List {
            Section("Map data") {
                Text(attribution)
                Link("OpenStreetMap licence", destination: URL(string: "https://www.openstreetmap.org/copyright")!)
                Link("Terrain credits", destination: URL(string: "https://github.com/tilezen/joerd/blob/master/docs/attribution.md")!)
            }
        }
        .navigationTitle("Map data and licences")
        .navigationBarTitleDisplayMode(.inline)
    }
}

private struct AtlasPermissions: View {
    @Environment(\.openURL) private var openURL
    @Environment(\.scenePhase) private var scenePhase
    @State private var bluetooth = CBManager.authorization
    let location: ExploreLocation

    var body: some View {
        List {
            Section {
                LabeledContent("Location", value: locationStatus)
                Text("Location shows where you are on the map and can pin a report when you choose.")
                    .foregroundStyle(.secondary)
                LabeledContent("Bluetooth access", value: bluetoothStatus)
                Text("TrailMesh requests Bluetooth access when you start Nearby.")
                    .foregroundStyle(.secondary)
            }
            Section {
                Button("Open iPhone Settings") {
                    guard let url = URL(string: UIApplication.openSettingsURLString) else { return }
                    openURL(url)
                }
            }
        }
        .navigationTitle("Location and Bluetooth")
        .navigationBarTitleDisplayMode(.inline)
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
