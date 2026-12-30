import XCTest
@testable import TrailMeshMaps

final class HikingTimeTests: XCTestCase {
    private func estimate(_ heights: [Double]) -> HikingRoute {
        HikingRoute(points: [MapPoint(latE7: 0, lonE7: 0), MapPoint(latE7: 0, lonE7: 100000)],
                    distanceKm: 4, timeSeconds: 3700, elevationMeters: heights)
            .withHikingTime(terrain: URL(fileURLWithPath: "/missing.pmtiles"))
    }

    func testClimbingAndDescendingCostDifferentAmounts() {
        let climb = estimate([1900, 2300, 2600])
        XCTAssertEqual(climb.timeSeconds, 8655, accuracy: 0.01)
        XCTAssertEqual(climb.remainingSeconds(km: 2), 3915, accuracy: 0.01)
        XCTAssertEqual(climb.remainingSeconds(km: 1), 1957.5, accuracy: 0.01)
        XCTAssertEqual(climb.remainingSeconds(km: 0), 0, accuracy: 0.01)
        XCTAssertEqual(estimate([2600, 2300, 1900]).timeSeconds, 6030, accuracy: 0.01)
    }

    func testUnavailableTerrainKeepsTheRouterEstimate() {
        let result = estimate([0, 0])
        XCTAssertTrue(result.elevationMeters.isEmpty)
        XCTAssertEqual(result.timeSeconds, 3700, accuracy: 0.01)
        XCTAssertEqual(result.remainingSeconds(km: 2), 1850, accuracy: 0.01)
    }
}
