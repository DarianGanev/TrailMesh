import XCTest
@testable import TrailMeshMaps

final class ConnectedRouteTests: XCTestCase {
    private func region(_ id: String, _ south: Int64, _ north: Int64) -> RegionManifest {
        RegionManifest(format: 1, id: id, revision: "one", name: id, dataDate: "2026-11-16",
                       boundsE7: [0, south, 100, north], minZoom: 0, maxZoom: 14,
                       engine: "valhalla", attribution: "test", files: [])
    }

    private func point(_ latitude: Int64) -> MapPoint {
        MapPoint(latE7: latitude, lonE7: 50)
    }

    func testConnectedCoverageAndMissingBridge() throws {
        let maps = [region("pirin", 0, 40), region("rila", 30, 70), region("vitosha", 60, 100)]
        let links = ["pirin": [point(35)], "vitosha": [point(65)]]
        let options = try RegionalLeg.options(maps: maps, crossings: links, from: point(90), to: point(10))
        let plan = try XCTUnwrap(options.first)
        XCTAssertEqual(plan.map { $0.id }, ["vitosha", "rila", "pirin"])
        XCTAssertEqual(plan.map { $0.to }, [point(65), point(35), point(10)])
        XCTAssertThrowsError(try RegionalLeg.options(maps: [maps[0], maps[2]], crossings: links,
                                                     from: point(90), to: point(10))) {
            XCTAssertEqual($0 as? MapFailure, .outsideCoverage)
        }
        let direct = try RegionalLeg.options(maps: maps, crossings: links, from: point(35), to: point(65))
        XCTAssertEqual(direct.first?.count, 1)
    }

    func testReportsExcludeGapsUntilTheConnectingMapIsInstalled() {
        let south = region("pirin", 0, 40)
        let north = region("vitosha", 60, 100)
        let separate = DownloadedCoverage(primary: south, neighbors: [north])
        XCTAssertTrue(separate.contains(point(10)))
        XCTAssertTrue(separate.contains(point(90)))
        XCTAssertFalse(separate.contains(point(50)))
        let joined = DownloadedCoverage(primary: south, neighbors: [north, region("rila", 30, 70)])
        XCTAssertTrue(joined.contains(point(50)))
        XCTAssertNotEqual(separate.key, joined.key)
    }

    func testLongReportPathPreservesTheTurnWithoutChangingNavigation() throws {
        let points = (0...6000).map { i -> MapPoint in
            let lat = 420_000_000 + min(i, 3000) * 50
            let lon = 230_000_000 + max(i - 3000, 0) * 50
            return MapPoint(latE7: Int64(lat), lonE7: Int64(lon))
        }
        let route = HikingRoute(points: points, distanceKm: 30, timeSeconds: 30_000)
        let path = try route.relevancePoints()
        XCTAssertLessThanOrEqual(path.count, 2048)
        XCTAssertEqual(path.first, points.first)
        XCTAssertTrue(path.contains(points[3000]))
        XCTAssertEqual(path.last, points.last)
        XCTAssertEqual(route.points, points)

        let zigzag = (0..<3000).map { i -> MapPoint in
            MapPoint(latE7: 420_000_000 + Int64(i) * 10000, lonE7: 230_000_000 + Int64(i % 2) * 10000)
        }
        XCTAssertThrowsError(try HikingRoute(points: zigzag, distanceKm: 3000, timeSeconds: 1).relevancePoints())
    }

    func testSavedRoutesKeepLegacyGPSStartsAndOrderedStops() {
        let old = "|node/2|3"
        let loop = SavedPlan(origin: "node/1", stops: ["node/2", "node/3"], destination: "node/1", grade: 2)
        let reverse = SavedPlan(origin: "node/1", stops: ["node/3", "node/2"], destination: "node/1", grade: 2)
        let both = reverse.toggled(in: loop.toggled(in: old))
        let plans = SavedPlan.read(both)
        XCTAssertEqual(plans.count, 3)
        XCTAssertEqual(plans.first, reverse)
        XCTAssertNil(plans.last?.origin)
        XCTAssertEqual(loop.toggled(in: reverse.toggled(in: both)), old)
        XCTAssertTrue(SavedPlan.read("|node/2||3").isEmpty)
    }

    func testOnlyMatchingEndpointsJoin() throws {
        func leg(_ a: Int64, _ b: Int64) -> HikingRoute {
            HikingRoute(points: [point(a), point(b)], distanceKm: 2, timeSeconds: 1800,
                        maneuvers: [.init(pointIndex: 0, instruction: "Walk"),
                                    .init(pointIndex: 1, instruction: "Arrive", type: 4)])
        }
        XCTAssertNil(HikingRoute.joined([leg(10, 35), leg(36, 90)]))
        let route = try XCTUnwrap(HikingRoute.joined([leg(10, 35), leg(35, 90)]))
        XCTAssertEqual(route.points, [point(10), point(35), point(90)])
        XCTAssertEqual(route.maneuvers.map { $0.pointIndex }, [0, 1, 2])
        XCTAssertEqual(route.timeSeconds, 3600)
        XCTAssertEqual(route.distanceKm, 4)
    }
}
