public struct DownloadedCoverage: Sendable {
    private let regions: [RegionManifest]
    public let key: String
    public let boundsE7: [Int64]

    public init(primary: RegionManifest, neighbors: [RegionManifest]) {
        let maps = [primary] + neighbors
        regions = maps
        key = maps.map(\.key).joined(separator: "|")
        boundsE7 = neighbors.reduce(primary.boundsE7) { extent, map in
            let b = map.boundsE7
            return [min(extent[0], b[0]), min(extent[1], b[1]), max(extent[2], b[2]), max(extent[3], b[3])]
        }
    }

    public func contains(_ point: MapPoint) -> Bool {
        regions.contains { $0.contains(point) }
    }

    public func name(at point: MapPoint) -> String? {
        regions.first { $0.contains(point) }?.name
    }
}
