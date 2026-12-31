import Foundation
import CoreGraphics
import ImageIO

func hikingSeconds(km: Double, from: Double, to: Double) -> Double {
    let rise = to - from
    let altitude = (from + to) / 2
    let highKm = min(1.25, max(0, (altitude - 1500) / 1000))
    let alpine = min(1, max(0, (altitude - 1900) / 600))

    // Charge only the vertical metres beyond a 15% grade, in either direction.
    let steepMetres = max(0, abs(rise) - 150 * km)
    let walking = 690 * km + max(6 * rise, -3 * rise)
    let terrain = 3 * steepMetres + alpine * (100 * km + abs(rise))
    return (walking + terrain) * (1 + 0.15 * highKm)
}

private func profileSeconds(_ heights: [Double], km: Double, fractionLeft: Double) -> Double {
    let stepKm = km / Double(heights.count - 1)
    let start = (1 - fractionLeft) * Double(heights.count - 1)
    var time = 0.0
    for i in (Int(start) + 1)..<heights.count {
        let seconds = hikingSeconds(km: stepKm, from: heights[i - 1], to: heights[i])
        time += seconds * min(1, Double(i) - start)
    }
    return time
}

extension HikingRoute {
    public func withHikingTime(terrain: URL) -> HikingRoute {
        let heights: [Double]
        if let first = elevationMeters.first, elevationMeters.contains(where: { $0 != first }) {
            heights = elevationMeters
        } else {
            heights = (try? Terrain(terrain).profile(points)) ?? []
        }
        var smooth = heights
        if heights.count > 2 {
            for i in 1..<(heights.count - 1) {
                let a = heights[i - 1], b = heights[i + 1]
                smooth[i] = max(min(a, b), min(max(a, b), heights[i]))
            }
        }
        let time = smooth.count < 2 ? timeSeconds : profileSeconds(smooth, km: distanceKm, fractionLeft: 1)
        return HikingRoute(points: points, distanceKm: distanceKm, timeSeconds: time,
                           maneuvers: maneuvers, elevationMeters: smooth)
    }

    public func remainingSeconds(km: Double) -> Double {
        guard distanceKm > 0, km.isFinite else { return 0 }
        let fraction = min(1, max(0, km / distanceKm))
        guard elevationMeters.count >= 2 else { return timeSeconds * fraction }
        return profileSeconds(elevationMeters, km: distanceKm, fractionLeft: fraction)
    }
}

// The region builder writes a flat PMTiles v3 directory of Terrarium PNGs.
private final class Terrain {
    private let file: FileHandle
    private var tiles: [Int: (UInt64, Int)] = [:]
    private var cache: [Int: [UInt8]] = [:]

    init(_ url: URL) throws {
        file = try FileHandle(forReadingFrom: url)
        guard let header = try file.read(upToCount: 127), header.count == 127,
              Array(header.prefix(8)) == Array("PMTiles".utf8) + [3],
              header[97] == 2, header[98] == 1, header[99] == 2 else { throw MapFailure.corrupt }
        func field(_ index: Int) -> UInt64 {
            (0..<8).reduce(0) { $0 | UInt64(header[index + $1]) << (8 * $1) }
        }
        let root = field(8), size = field(16), data = field(56)
        let limit = try file.seekToEnd()
        guard root >= 127, root < limit, (1...16384).contains(size), field(48) == 0,
              data >= 127, data <= limit else { throw MapFailure.corrupt }
        try file.seek(toOffset: root)
        guard let bytes = try file.read(upToCount: Int(size)), bytes.count == Int(size) else { throw MapFailure.corrupt }
        let directory = try PMTilesMetadata.gunzip(bytes)
        var cursor = 0
        func number() throws -> Int {
            var value = 0
            for shift in stride(from: 0, through: 28, by: 7) {
                guard cursor < directory.count else { throw MapFailure.corrupt }
                let byte = Int(directory[cursor])
                cursor += 1
                guard shift < 28 || byte < 8 else { throw MapFailure.corrupt }
                value |= (byte & 127) << shift
                if byte < 128 { return value }
            }
            throw MapFailure.corrupt
        }
        let count = try number()
        guard (1...16384).contains(count) else { throw MapFailure.corrupt }
        var id = 0
        let ids = try (0..<count).map { _ -> Int in
            id += try number()
            return id
        }
        let runs = try (0..<count).map { _ in try number() }
        let lengths = try (0..<count).map { _ in try number() }
        var end = data
        var total = 0
        for i in ids.indices {
            let offset = try number()
            let start = offset == 0 ? end : data + UInt64(offset - 1)
            end = start + UInt64(lengths[i])
            total += runs[i]
            guard total <= 65536, runs[i] > 0, (1...524288).contains(lengths[i]),
                  end <= limit else { throw MapFailure.corrupt }
            for j in 0..<runs[i] { tiles[ids[i] + j] = (start, lengths[i]) }
        }
    }

    deinit { try? file.close() }

    private func pixels(_ id: Int) throws -> [UInt8] {
        if let cached = cache[id] { return cached }
        guard let (offset, length) = tiles[id] else { throw MapFailure.outsideCoverage }
        try file.seek(toOffset: offset)
        guard let data = try file.read(upToCount: length), data.count == length,
              let source = CGImageSourceCreateWithData(data as CFData, nil),
              let image = CGImageSourceCreateImageAtIndex(source, 0, nil),
              image.width == 256, image.height == 256 else { throw MapFailure.corrupt }
        var rgba = [UInt8](repeating: 0, count: 256 * 256 * 4)
        try rgba.withUnsafeMutableBytes { buffer in
            guard let context = CGContext(data: buffer.baseAddress, width: 256, height: 256,
                bitsPerComponent: 8, bytesPerRow: 1024, space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue)
            else { throw MapFailure.corrupt }
            context.draw(image, in: CGRect(x: 0, y: 0, width: 256, height: 256))
        }
        if cache.count >= 4 { cache.removeAll(keepingCapacity: true) }
        cache[id] = rgba
        return rgba
    }

    private func pixel(_ px: Int, _ py: Int) throws -> Double {
        var x = px >> 8, y = py >> 8
        // Zoom 12 Hilbert index, following the lower zoom levels.
        var id = (4096 * 4096 - 1) / 3
        var s = 2048
        while s > 0 {
            let rx = (x & s) == 0 ? 0 : 1
            let ry = (y & s) == 0 ? 0 : 1
            id += s * s * ((3 * rx) ^ ry)
            if ry == 0 {
                (x, y) = rx == 1 ? (4095 - y, 4095 - x) : (y, x)
            }
            s /= 2
        }
        let rgba = try pixels(id)
        let p = ((py & 255) * 256 + (px & 255)) * 4
        let h = Double(rgba[p]) * 256 + Double(rgba[p + 1]) + Double(rgba[p + 2]) / 256 - 32768
        guard rgba[p + 3] == 255, h > -499, h <= 9000 else { throw MapFailure.corrupt }
        return h
    }

    private func height(_ lat: Double, _ lon: Double) throws -> Double {
        let x = (lon / 360 + 0.5) * 1048576 - 0.5
        let y = (1 - asinh(tan(lat * .pi / 180)) / .pi) * 524288 - 0.5
        let col = Int(floor(x)), row = Int(floor(y))
        let dx = x - Double(col), dy = y - Double(row)
        func line(_ r: Int) throws -> Double {
            try pixel(col, r) * (1 - dx) + pixel(col + 1, r) * dx
        }
        return try line(row) * (1 - dy) + line(row + 1) * dy
    }

    func profile(_ points: [MapPoint]) throws -> [Double] {
        let lengths = zip(points, points.dropFirst()).map { HikingRoute.meters($0.0, $0.1) }
        let total = lengths.reduce(0, +)
        guard total > 0 else { throw MapFailure.corrupt }
        let steps = min(9999, max(1, Int(ceil(total / 30))))
        var segment = 0
        var walked = 0.0
        return try (0...steps).map { i in
            let target = total * Double(i) / Double(steps)
            while segment + 1 < lengths.count && walked + lengths[segment] < target {
                walked += lengths[segment]
                segment += 1
            }
            let a = points[segment], b = points[segment + 1]
            let f = lengths[segment] == 0 ? 0 : min(1, max(0, (target - walked) / lengths[segment]))
            let lat = Double(a.latE7) + f * Double(b.latE7 - a.latE7)
            let lon = Double(a.lonE7) + f * Double(b.lonE7 - a.lonE7)
            return try height(lat / 1e7, lon / 1e7)
        }
    }
}
