import Foundation

public struct RegionalLeg: Sendable {
    public let id: String
    public let from: MapPoint
    public let to: MapPoint

    public static func options(maps: [RegionManifest], crossings: [String: [MapPoint]],
                               from: MapPoint, to: MapPoint) throws -> [[RegionalLeg]] {
        let direct = maps.filter { $0.contains(from) && $0.contains(to) }
        if !direct.isEmpty {
            return direct.map { [RegionalLeg(id: $0.id, from: from, to: to)] }
        }
        guard let hub = maps.first(where: { $0.id == "rila" }),
              let start = hub.contains(from) ? hub : maps.first(where: { $0.contains(from) }),
              let end = hub.contains(to) ? hub : maps.first(where: { $0.contains(to) }) else {
            throw MapFailure.outsideCoverage
        }
        func distance(_ point: MapPoint) -> Double {
            HikingRoute.meters(from, point) + HikingRoute.meters(point, to)
        }
        func candidates(_ map: RegionManifest, _ endpoint: MapPoint) -> [MapPoint] {
            if map.id == hub.id { return [endpoint] }
            let valid = (crossings[map.id] ?? []).filter { map.contains($0) && hub.contains($0) }
            return Array(valid.sorted { distance($0) < distance($1) }.prefix(3))
        }
        let left = candidates(start, from)
        let right = candidates(end, to)
        guard !left.isEmpty, !right.isEmpty else { throw MapFailure.outsideCoverage }
        return (0..<max(left.count, right.count)).map { i in
            let a = left[i % left.count]
            let b = right[i % right.count]
            var legs: [RegionalLeg] = []
            if start.id != hub.id { legs.append(RegionalLeg(id: start.id, from: from, to: a)) }
            legs.append(RegionalLeg(id: hub.id, from: a, to: b))
            if end.id != hub.id { legs.append(RegionalLeg(id: end.id, from: b, to: to)) }
            return legs
        }
    }
}

extension HikingRoute {
    public static func joined(_ legs: [HikingRoute]) -> HikingRoute? {
        guard let first = legs.first else { return nil }
        if legs.count == 1 { return first }
        var points: [MapPoint] = []
        var turns: [Maneuver] = []
        var heights: [Double] = []
        for (index, leg) in legs.enumerated() {
            if index > 0 && points.last != leg.points.first { return nil }
            let offset = max(0, points.count - 1)
            points.append(contentsOf: leg.points.dropFirst(index == 0 ? 0 : 1))
            for turn in leg.maneuvers {
                if turn.isArrival && index < legs.count - 1 { continue }
                turns.append(Maneuver(pointIndex: turn.pointIndex + offset, instruction: turn.instruction, type: turn.type))
            }
            heights.append(contentsOf: leg.elevationMeters.dropFirst(index == 0 ? 0 : 1))
        }
        return HikingRoute(points: points, distanceKm: legs.reduce(0) { $0 + $1.distanceKm },
                           timeSeconds: legs.reduce(0) { $0 + $1.timeSeconds }, maneuvers: turns,
                           elevationMeters: legs.contains { $0.elevationMeters.isEmpty } ? [] : heights)
    }
}
