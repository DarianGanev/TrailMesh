import Foundation

extension HikingRoute {
    static func reportPath(_ points: [MapPoint]) -> [MapPoint]? {
        guard points.count >= 2 else { return nil }
        if points.count <= 2048 { return points }
        guard points.contains(where: { $0 != points[0] }) else { return nil }

        // Match Android's Earth-centered chord distances, including across the date line.
        let path: [SIMD3<Double>] = points.map { point in
            let lat = Double(point.latE7) / 1e7 * .pi / 180
            let lon = Double(point.lonE7) / 1e7 * .pi / 180
            return SIMD3(cos(lat) * cos(lon), cos(lat) * sin(lon), sin(lat)) * 6_371_000.0
        }
        for tolerance in [10.0, 20.0] {
            var kept = [points[0]]
            var pending = [points.count - 1]
            var start = 0
            while let end = pending.last, kept.count < 2048 {
                let chord = path[end] - path[start]
                let length2 = (chord * chord).sum()
                var worst = tolerance * tolerance
                var split: Int?
                for i in (start + 1)..<end {
                    let relative = path[i] - path[start]
                    let t = length2 == 0 ? 0 : min(1, max(0, (relative * chord).sum() / length2))
                    let delta = relative - chord * t
                    let error = (delta * delta).sum()
                    if error > worst {
                        worst = error
                        split = i
                    }
                }
                if let split {
                    let margin = (end - start) / 8
                    pending.append(min(end - margin, max(start + margin, split)))
                } else {
                    kept.append(points[end])
                    start = pending.removeLast()
                }
            }
            if pending.isEmpty { return kept }
        }
        return nil
    }
}
