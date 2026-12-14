import Foundation
import Observation
import TrailMeshMaps

enum RilaRegion {
    static let releaseDirectory = URL(string: "https://github.com/DarianGanev/TrailMesh/releases/download/maps-rila-osm-2026-11-16-v1/")!
    static let manifestHash = "862f354fa7ee81ba88c841767773607efc91f5c875c564e9faedcb196ac2c10f"
    static let id = "rila"
    static let revision = "osm-2026-11-16-v1"
    static let attribution = "© OpenStreetMap contributors, ODbL 1.0. Terrain: Mapzen Terrain Tiles, EU-DEM and USGS."

    static func makeStore() -> RegionStore {
        let root = URL.applicationSupportDirectory.appendingPathComponent("OfflineRegions")
        return RegionStore(root: root)
    }
}

/// Keeps both the temporary style and the verified files alive for the native map.
final class ExploreMapResources: Sendable {
    let region: InstalledRegion
    let styleURL: URL
    let places: PlaceIndex
    private let store: RegionStore
    private let lease: PackLease

    init(region: InstalledRegion, store: RegionStore, lease: PackLease) throws {
        let style = try LocalStyle.resolve(
            Data(contentsOf: region.root.appendingPathComponent("style.json")),
            root: region.root,
            files: Set(region.manifest.files.map(\.path))
        )
        places = try PlaceIndex(data: Data(contentsOf: region.root.appendingPathComponent("places.json")))
        styleURL = URL.temporaryDirectory.appendingPathComponent("trailmesh-explore-\(UUID().uuidString).json")
        try Self.exploreStyle(style).write(to: styleURL, options: .atomic)
        self.region = region
        self.store = store
        self.lease = lease
    }

    func routingLease() async throws -> PackLease {
        try await store.lease(region)
    }

    // Presentation changes are applied only after resolving the verified local sources.
    private static func exploreStyle(_ resolved: Data) throws -> Data {
        guard var style = try JSONSerialization.jsonObject(with: resolved) as? [String: Any],
              let layers = style["layers"] as? [[String: Any]] else { return resolved }
        style["layers"] = layers.map { source in
            var layer = source
            var paint = layer["paint"] as? [String: Any] ?? [:]
            switch layer["id"] as? String {
            case "paper":
                paint["background-color"] = "#e9e6d6"
            case "mountain-relief":
                paint["hillshade-shadow-color"] = "#586664"
                paint["hillshade-highlight-color"] = "#fffdf5"
                paint["hillshade-exaggeration"] = 0.49
            case "footpaths":
                paint["line-color"] = "#4b5350"
                paint["line-width"] = ["interpolate", ["linear"], ["zoom"], 10, 1.05, 15, 2.1] as [Any]
                paint["line-dasharray"] = [2.1, 1.65]
            case "tracks":
                paint["line-color"] = "#827d63"
            case "trail-names":
                layer["minzoom"] = 13.5
                paint["text-color"] = "#4b5350"
            case "water":
                paint["fill-color"] = "#7aa9bb"
            case "streams":
                paint["line-color"] = "#357f9e"
                paint["line-opacity"] = 0.8
            case "huts", "peaks":
                guard var layout = layer["layout"] as? [String: Any] else { return source }
                if let field = layout["text-field"] as? [Any], field.count == 3,
                   field.first as? String == "concat" {
                    layout["text-field"] = field[2]
                }
                let isHut = (layer["id"] as? String) == "huts"
                layout["icon-image"] = isHut ? "trailmesh-hut" : "trailmesh-peak"
                layout["text-size"] = isHut ? 13 : 12
                layout["icon-padding"] = 6
                layout["text-anchor"] = "left"
                layout["text-offset"] = [0.8, 0]
                layout["text-max-width"] = 12
                layout["text-padding"] = 5
                layout["text-optional"] = true
                paint["text-color"] = "#252c26"
                paint["text-halo-width"] = 1.5
                paint["text-halo-color"] = "#fffdf3"
                layer["layout"] = layout
            default:
                return source
            }
            layer["paint"] = paint
            return layer
        }
        return try JSONSerialization.data(withJSONObject: style, options: [.sortedKeys])
    }

    deinit { try? FileManager.default.removeItem(at: styleURL) }
}

@MainActor
@Observable
final class ExploreModel {
    enum State {
        case checking
        case removing
        case needsDownload
        case downloading
        case ready(ExploreMapResources)
        case needsRepair(String)
        case downloadFailed(String)
        case mapFailed
    }

    private let store: RegionStore
    private let revision: String
    private let manifestHash: String
    private(set) var state: State = .checking
    private(set) var storageNotice: String?
    var hasDownloadedMap: Bool {
        switch state {
        case .ready, .mapFailed: true
        default: false
        }
    }

    var attribution: String {
        if case .ready(let resources) = state { return resources.region.manifest.attribution }
        return RilaRegion.attribution
    }
    @ObservationIgnored private var opening = false
    @ObservationIgnored private var operation: Task<Void, Never>?
    @ObservationIgnored private var cancellation: InstallCancellation?

    static func forLaunch() -> ExploreModel {
        #if targetEnvironment(simulator) && TRAILMESH_DEVELOPMENT
        let environment = ProcessInfo.processInfo.environment
        if let root = environment["TRAILMESH_ATLAS_TEST_STORE"], root.hasPrefix("/"),
           let revision = environment["TRAILMESH_ATLAS_TEST_REVISION"],
           revision.utf8.count <= 64,
           revision.range(of: "^[a-z0-9]+(?:-[a-z0-9]+)*$", options: .regularExpression) != nil,
           let hash = environment["TRAILMESH_ATLAS_TEST_HASH"],
           hash.range(of: "^[a-f0-9]{64}$", options: .regularExpression) != nil {
            return ExploreModel(
                store: RegionStore(root: URL(fileURLWithPath: root)), revision: revision, manifestHash: hash
            )
        }
        #endif
        return ExploreModel()
    }

    init(
        store: RegionStore = RilaRegion.makeStore(),
        revision: String = RilaRegion.revision,
        manifestHash: String = RilaRegion.manifestHash
    ) {
        self.store = store
        self.revision = revision
        self.manifestHash = manifestHash
    }

    func reopen() async {
        guard operation == nil, !opening else { return }
        opening = true
        defer { opening = false }
        state = .checking
        do {
            let region = try await store.openInstalled(
                id: RilaRegion.id, revision: revision, expectedSHA256: manifestHash
            )
            await prepareMap(region)
        } catch MapFailure.unavailable {
            state = .needsDownload
        } catch MapFailure.corrupt {
            state = .needsRepair("The saved map couldn’t be verified.")
        } catch let error as CocoaError where error.code == .fileNoSuchFile || error.code == .fileReadNoSuchFile {
            state = .needsRepair("Part of the saved map is missing.")
        } catch {
            state = .mapFailed
        }
    }

    func download(replacing: Bool = false) {
        guard operation == nil, !opening else { return }
        storageNotice = nil
        state = .downloading
        let token = InstallCancellation()
        cancellation = token
        operation = Task {
            defer { operation = nil; cancellation = nil }
            var needsReplacement = replacing
            do {
                let manifest = try await HTTPSPackTransport().fetchManifest(from: RilaRegion.releaseDirectory, cancellation: token)
                _ = try RegionManifest.parse(manifest, expectedSHA256: manifestHash)
                try token.check()
                if replacing {
                    do { try await store.remove(id: RilaRegion.id, revision: revision) }
                    catch MapFailure.unavailable {}
                    needsReplacement = false
                }
                let region = try await store.install(
                    manifestData: manifest, expectedSHA256: manifestHash,
                    releaseDirectory: RilaRegion.releaseDirectory, cancellation: token
                )
                await prepareMap(region)
            } catch MapFailure.space {
                downloadDidFail("Free up some storage, then try again.", needsReplacement: needsReplacement)
            } catch MapFailure.corrupt {
                downloadDidFail("The download couldn’t be verified. Try again.", needsReplacement: needsReplacement)
            } catch MapFailure.busy {
                downloadDidFail("Close other views using Rila, then try again.", needsReplacement: needsReplacement)
            } catch {
                if Task.isCancelled || (error as? MapFailure) == .cancelled {
                    state = needsReplacement ? .needsRepair("The saved map couldn’t be verified.") : .needsDownload
                } else {
                    downloadDidFail("Check your connection, then try again.", needsReplacement: needsReplacement)
                }
            }
        }
    }

    func cancel() {
        cancellation?.cancel()
        operation?.cancel()
    }

    func removeDownloadedMap() {
        guard operation == nil, !opening, case .ready = state else { return }
        storageNotice = nil
        state = .removing
        operation = Task {
            // SwiftUI and the route engine release their pack leases as the map leaves the view.
            // A busy store never deletes files that a renderer or another consumer still holds.
            for attempt in 0..<12 {
                do {
                    try await store.remove(id: RilaRegion.id, revision: revision)
                    state = .needsDownload
                    break
                } catch MapFailure.unavailable {
                    state = .needsDownload
                    break
                } catch MapFailure.busy where attempt < 11 {
                    try? await Task.sleep(for: .milliseconds(100))
                } catch {
                    storageNotice = "The map couldn’t be removed. Close any views using it and try again."
                    operation = nil
                    await reopen()
                    return
                }
            }
            operation = nil
        }
    }

    func mapDidFail(_ resources: ExploreMapResources) {
        guard case .ready(let current) = state, current === resources else { return }
        state = .mapFailed
    }

    private func downloadDidFail(_ message: String, needsReplacement: Bool) {
        state = needsReplacement ? .needsRepair(message) : .downloadFailed(message)
    }

    private func prepareMap(_ region: InstalledRegion) async {
        do {
            let lease = try await store.lease(region)
            let resources = try await Task.detached(priority: .userInitiated) { [store] in
                try ExploreMapResources(region: region, store: store, lease: lease)
            }.value
            state = .ready(resources)
        } catch {
            state = .mapFailed
        }
    }
}
