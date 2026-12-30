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
