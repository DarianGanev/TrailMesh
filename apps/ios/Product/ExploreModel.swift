import Foundation
import Observation
import TrailMeshMaps

struct MountainRegion: Decodable, Identifiable, Sendable {
    let id: String
    let name: String
    let revision: String
    let hash: String
    let latitude: Double
    let longitude: Double
    let megabytes: Int
    let rilaCrossings: [MapPoint]

    static let rila = MountainRegion(id: RilaRegion.id, name: "Rila National Park",
                                     revision: RilaRegion.revision, hash: RilaRegion.manifestHash,
                                     latitude: 42.178752, longitude: 23.3689014, megabytes: 64, rilaCrossings: [])
    static let catalog: [MountainRegion] = {
        guard let file = Bundle.main.url(forResource: "regions", withExtension: "json", subdirectory: "guides"),
              let data = try? Data(contentsOf: file),
              let entries = try? JSONDecoder().decode([MountainRegion].self, from: data) else { return [.rila] }
        return entries
    }()

    var directory: URL {
        URL(string: "https://github.com/DarianGanev/TrailMesh/releases/download/maps-\(id)-\(revision)/")!
    }
}

enum RilaRegion {
    static let releaseDirectory = URL(string: "https://github.com/DarianGanev/TrailMesh/releases/download/maps-rila-osm-2026-11-16-v1/")!
    static let manifestHash = "862f354fa7ee81ba88c841767773607efc91f5c875c564e9faedcb196ac2c10f"
    static let id = "rila"
    static let revision = "osm-2026-11-16-v1"
    static let attribution = "© OpenStreetMap contributors, ODbL 1.0. Terrain: Mapzen Terrain Tiles, EU-DEM and USGS."

    static let root = URL.applicationSupportDirectory.appendingPathComponent("OfflineRegions")

    static func makeStore() -> RegionStore {
        return RegionStore(root: root)
    }
}

/// Keeps both the temporary style and the verified files alive for the native map.
final class ExploreMapResources: Sendable {
    let region: InstalledRegion
    let styleURL: URL
    let onlineStyleURL: URL?
    let places: PlaceIndex
    let details: [String: PlaceFacts]
    private let store: RegionStore
    let maps: [InstalledRegion]
    private let leases: [PackLease]

    let coverage: DownloadedCoverage
    var extent: [Int64] { coverage.boundsE7 }

    func contains(_ point: MapPoint) -> Bool { coverage.contains(point) }

    func layerIDs(_ ids: [String]) -> [String] {
        ids + maps.dropFirst().flatMap { map in ids.map { $0 + ":" + map.manifest.id } }
    }

    init(region: InstalledRegion, store: RegionStore, lease: PackLease, neighbors: [(InstalledRegion, PackLease)]) throws {
        let installed = [region] + neighbors.map { $0.0 }
        self.region = region
        self.store = store
        maps = installed
        coverage = DownloadedCoverage(primary: region.manifest, neighbors: neighbors.map { $0.0.manifest })
        leases = [lease] + neighbors.map { $0.1 }
        var facts = [String: PlaceFacts]()
        var styles = [[String: Any]]()
        var indexes = [PlaceIndex]()
        for map in installed {
            let style = try LocalStyle.resolve(
                Data(contentsOf: map.root.appendingPathComponent("style.json")),
                root: map.root, files: Set(map.manifest.files.map(\.path))
            )
            guard let styled = try JSONSerialization.jsonObject(with: Self.exploreStyle(style)) as? [String: Any]
            else { throw MapFailure.corrupt }
            styles.append(styled)
            facts.merge(PlaceFacts.load(region: map)) { first, _ in first }
            indexes.append(try PlaceIndex(data: Data(contentsOf: map.root.appendingPathComponent("places.json"))))
        }
        details = facts
        places = PlaceIndex(combining: indexes)
        styleURL = URL.temporaryDirectory.appendingPathComponent("trailmesh-explore-\(UUID().uuidString).json")
        let data = try Self.connectedStyle(styles, maps: installed)
        try data.write(to: styleURL, options: .atomic)
        onlineStyleURL = try? Self.bulgariaStyle(local: data, maps: installed)
    }

    private static func bulgariaStyle(local: Data, maps: [InstalledRegion]) throws -> URL {
        guard let file = Bundle.main.url(forResource: "bulgaria-style", withExtension: "json", subdirectory: "guides"),
              let extra = try JSONSerialization.jsonObject(with: Data(contentsOf: file)) as? [String: Any],
              let sources = extra["sources"] as? [String: Any],
              let layers = extra["layers"] as? [[String: Any]],
              var style = try JSONSerialization.jsonObject(with: local) as? [String: Any],
              var existing = style["sources"] as? [String: Any],
              var localLayers = style["layers"] as? [[String: Any]], !localLayers.isEmpty else { throw MapFailure.corrupt }
        existing.merge(sources) { original, _ in original }
        let paper = (localLayers[0]["paint"] as? [String: Any])?["background-color"] as? String ?? "#f8fbfb"
        var national = layers
        for map in maps {
            let b = map.manifest.boundsE7.map { Double($0) / 1e7 }
            let ring = [[b[0], b[1]], [b[2], b[1]], [b[2], b[3]], [b[0], b[3]], [b[0], b[1]]]
            let source = "downloaded-" + map.manifest.id
            let polygon: [String: Any] = ["type": "Polygon", "coordinates": [ring]]
            existing[source] = ["type": "geojson", "data": polygon] as [String: Any]
            national.append(["id": source, "type": "fill", "source": source, "paint": ["fill-color": paper]])
        }
        localLayers.insert(contentsOf: national, at: 1)
        style["layers"] = localLayers
        style["sources"] = existing
        let url = URL.temporaryDirectory.appendingPathComponent("trailmesh-bulgaria-\(UUID().uuidString).json")
        try JSONSerialization.data(withJSONObject: style).write(to: url, options: .atomic)
        return url
    }

    private static func connectedStyle(_ styles: [[String: Any]], maps: [InstalledRegion]) throws -> Data {
        var base = styles[0]
        guard var sources = base["sources"] as? [String: Any],
              let original = base["layers"] as? [[String: Any]] else { throw MapFailure.corrupt }
        var layers = [[String: Any]]()
        for layer in original {
            if let source = layer["source"] as? String, ["osm", "terrain"].contains(source),
               let id = layer["id"] as? String {
                for i in styles.indices.dropFirst() {
                    guard let extras = styles[i]["sources"] as? [String: Any], let extra = extras[source] else { continue }
                    let suffix = ":" + maps[i].manifest.id
                    sources[source + suffix] = extra
                    var copy = layer
                    copy["source"] = source + suffix
                    copy["id"] = id + suffix
                    layers.append(copy)
                }
            }
            layers.append(layer)
        }
        base["layers"] = layers
        base["sources"] = sources
        return try JSONSerialization.data(withJSONObject: base)
    }

    func routingLease(for map: InstalledRegion) async throws -> PackLease {
        try await store.lease(map)
    }

    // Presentation changes are applied only after resolving the verified local sources.
    private static func exploreStyle(_ resolved: Data) throws -> Data {
        guard var style = try JSONSerialization.jsonObject(with: resolved) as? [String: Any],
              let layers = style["layers"] as? [[String: Any]] else { return resolved }
        var captions: [[String: Any]] = []
        var styled = layers.map { source in
            var layer = source
            var paint = layer["paint"] as? [String: Any] ?? [:]
            switch layer["id"] as? String {
            case "landcover":
                paint["fill-color"] = ["match", ["get", "class"], "wood", "#dcf6ef", "grass", "#edf9f7", "#f8fbfb"] as [Any]
            case "trail-halo":
                paint["line-color"] = "#ffffff"
            case "paper":
                paint["background-color"] = "#f9fcfc"
            case "mountain-relief":
                paint["hillshade-shadow-color"] = "#799293"
                paint["hillshade-highlight-color"] = "#ffffff"
                paint["hillshade-exaggeration"] = 0.32
            case "footpaths":
                paint["line-color"] = "#40585c"
                paint["line-width"] = 2.8
                paint["line-dasharray"] = [1.85, 1.5]
            case "tracks":
                paint["line-color"] = "#677c7b"
            case "trail-names":
                layer["minzoom"] = 13.5
                paint["text-color"] = "#40585c"
            case "water":
                paint["fill-color"] = "#6cb6dd"
            case "streams":
                paint["line-color"] = "#58a6cd"
                paint["line-opacity"] = 0.65
                paint["line-width"] = 1.9
            case "huts", "peaks":
                guard var layout = layer["layout"] as? [String: Any] else { return source }
                let isHut = (layer["id"] as? String) == "huts"
                let localName = isHut ? "Malyovitsa Hut" : "Malyovitsa"
                let local: [Any] = ["==", ["get", "name:en"], localName]
                var label = source
                let identifier = isHut ? "hut-caption" : "peak-caption"
                label["id"] = identifier
                label["paint"] = nil
                label["filter"] = source["filter"].map { ["all", $0, local] as [Any] } ?? local
                label["layout"] = ["icon-image": identifier, "icon-anchor": isHut ? "right" : "bottom-left",
                                   "icon-offset": isHut ? [-16, 0] : [-15, -14],
                                   "icon-ignore-placement": true, "icon-allow-overlap": true] as [String: Any]
                captions.append(label)
                let name: [Any] = ["coalesce", ["get", "name:en"], ["get", "name:bg"], ["get", "name:latin"], ["get", "name"]]
                let elevation: [Any] = ["concat", "\n", ["to-string", ["get", "ele"]] as [Any], " m"]
                let caption: [Any] = ["case", local, "", name]
                let altitude: [Any] = ["case", local, "", ["has", "ele"], elevation, ""]
                layout["text-field"] = ["format", caption, [String: Any](), altitude, ["font-scale": 0.84]] as [Any]
                layout["text-justify"] = isHut ? "right" : "left"
                layout["icon-image"] = isHut ? "trailmesh-hut" : "trailmesh-peak"
                layout["text-size"] = 14
                layout["icon-padding"] = 6
                layout["text-anchor"] = isHut ? "right" : "bottom-left"
                layout["text-offset"] = isHut ? [-1.2, 0] : [-0.8, -1]
                layout["text-max-width"] = 12
                layout["text-padding"] = 5
                layout["text-optional"] = true
                paint["text-color"] = "#10293a"
                paint["text-halo-blur"] = 1.0
                paint["text-halo-width"] = 1.2
                paint["text-halo-color"] = "#ffffff"
                layer["layout"] = layout
            default:
                return source
            }
            layer["paint"] = paint
            return layer
        }
        // The offline water_name layer only includes this point from z14.
        if var sources = style["sources"] as? [String: Any] {
            let geometry: [String: Any] = ["type": "Point", "coordinates": [23.36876214, 42.17213872]]
            let lake: [String: Any] = ["type": "Feature", "properties": ["name": "Elenino Lake"], "geometry": geometry]
            sources["elenino"] = ["type": "geojson", "data": lake] as [String: Any]
            style["sources"] = sources
            let layout: [String: Any] = ["icon-image": "lake-caption", "icon-offset": [0, -49],
                                         "icon-ignore-placement": true]
            styled.append(["id": "elenino-label", "source": "elenino", "type": "symbol",
                           "minzoom": 13.83, "maxzoom": 14, "layout": layout])
        }
        style["layers"] = styled + captions
        return try JSONSerialization.data(withJSONObject: style, options: [.sortedKeys])
    }

    deinit {
        try? FileManager.default.removeItem(at: styleURL)
        if let onlineStyleURL { try? FileManager.default.removeItem(at: onlineStyleURL) }
    }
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
    private(set) var selected: MountainRegion
    private var revision: String { selected.revision }
    private var manifestHash: String { selected.hash }
    private let root: URL
    private let rememberSelection: Bool

    func saved(_ region: MountainRegion) -> Bool {
        let file = root.appendingPathComponent("\(region.id)/\(region.revision)/manifest.json")
        return FileManager.default.fileExists(atPath: file.path)
    }

    var hasOtherMaps: Bool {
        MountainRegion.catalog.contains { $0.id != selected.id && saved($0) }
    }

    var canSwitch: Bool {
        switch state {
        case .checking, .downloading, .removing: false
        default: true
        }
    }

    func select(_ region: MountainRegion) async {
        guard canSwitch, operation == nil, !opening, region.id != selected.id else { return }
        storageNotice = nil
        selected = region
        await reopen()
    }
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
        root = RilaRegion.root
        let production = revision == RilaRegion.revision && manifestHash == RilaRegion.manifestHash
        rememberSelection = production
        if production {
            let previous = UserDefaults.standard.string(forKey: "offline.region")
            selected = MountainRegion.catalog.first { $0.id == previous } ?? .rila
        } else {
            selected = MountainRegion(id: "rila", name: "Rila National Park", revision: revision,
                                      hash: manifestHash, latitude: 42.178752, longitude: 23.3689014, megabytes: 64, rilaCrossings: [])
        }
    }

    func reopen() async {
        guard operation == nil, !opening else { return }
        opening = true
        defer { opening = false }
        state = .checking
        do {
            let region = try await store.openInstalled(
                id: selected.id, revision: revision, expectedSHA256: manifestHash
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
                let manifest = try await HTTPSPackTransport().fetchManifest(from: selected.directory, cancellation: token)
                let parsed = try RegionManifest.parse(manifest, expectedSHA256: manifestHash)
                guard parsed.id == selected.id, parsed.revision == revision else { throw MapFailure.corrupt }
                try token.check()
                if replacing {
                    do { try await store.remove(id: selected.id, revision: revision) }
                    catch MapFailure.unavailable {}
                    needsReplacement = false
                }
                let region = try await store.install(
                    manifestData: manifest, expectedSHA256: manifestHash,
                    releaseDirectory: selected.directory, cancellation: token
                )
                await prepareMap(region)
            } catch MapFailure.space {
                downloadDidFail("Free up some storage, then try again.", needsReplacement: needsReplacement)
            } catch MapFailure.corrupt {
                downloadDidFail("The download couldn’t be verified. Try again.", needsReplacement: needsReplacement)
            } catch MapFailure.busy {
                downloadDidFail("Close other views using this map, then try again.", needsReplacement: needsReplacement)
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
                    try await store.remove(id: selected.id, revision: revision)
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
            let catalog = MountainRegion.catalog
            let resources = try await Task.detached(priority: .userInitiated) { [store] in
                var neighbors: [(InstalledRegion, PackLease)] = []
                for item in catalog where item.id != region.manifest.id {
                    guard let neighbor = try? await store.openInstalled(id: item.id, revision: item.revision, expectedSHA256: item.hash),
                          let extra = try? await store.lease(neighbor) else { continue }
                    neighbors.append((neighbor, extra))
                }
                return try ExploreMapResources(region: region, store: store, lease: lease, neighbors: neighbors)
            }.value
            if rememberSelection { UserDefaults.standard.set(selected.id, forKey: "offline.region") }
            state = .ready(resources)
        } catch {
            state = .mapFailed
        }
    }
}


struct PlaceFacts: Decodable, Sendable {
    struct Landmark: Decodable, Sendable {
        let name: String
        let metres: Int
    }

    let kind: String
    let elevation: Int?
    let summary: String?
    let attributes: [String: String]?
    let nearby: [Landmark]?
    let article: URL?
    let image: URL?
    let wikidata: String?
    let excerpt: Bool?

    static func load(region: InstalledRegion) -> [String: PlaceFacts] {
        let source: URL?
        if let file = region.manifest.files.first(where: { $0.path == "details.json" }) {
            guard file.bytes <= 8 * 1024 * 1024 else { return [:] }
            source = region.root.appendingPathComponent(file.path)
        } else {
            source = Bundle.main.url(forResource: "details", withExtension: "json", subdirectory: "guides")
        }
        guard let source, let data = try? Data(contentsOf: source) else { return [:] }
        return (try? JSONDecoder().decode([String: PlaceFacts].self, from: data)) ?? [:]
    }
}
