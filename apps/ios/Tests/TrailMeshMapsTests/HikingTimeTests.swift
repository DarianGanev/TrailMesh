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
        XCTAssertEqual(climb.timeSeconds, 8821.996, accuracy: 0.01)
        XCTAssertEqual(climb.remainingSeconds(km: 2), 4156.796, accuracy: 0.01)
        XCTAssertEqual(climb.remainingSeconds(km: 1), 2078.398, accuracy: 0.01)
        XCTAssertEqual(climb.remainingSeconds(km: 0), 0, accuracy: 0.01)
        XCTAssertEqual(estimate([2600, 2300, 1900]).timeSeconds, 6485.746, accuracy: 0.01)
    }

    func testConcentratedClimbCostsMoreThanGradualClimb() {
        let gradual = estimate([500, 700, 900])
        let steep = estimate([500, 500, 900])
        XCTAssertEqual(steep.timeSeconds - gradual.timeSeconds, 300, accuracy: 0.01)
        XCTAssertEqual(steep.remainingSeconds(km: 2), steep.timeSeconds - 1380, accuracy: 0.01)
        XCTAssertEqual(hikingSeconds(km: 2, from: 900, to: 500), 2880, accuracy: 0.01)
    }

    func testAltitudeAdjustmentOnlyAppliesToHighSectionsAndHasACap() {
        XCTAssertEqual(hikingSeconds(km: 1, from: 800, to: 800), 690, accuracy: 0.01)
        XCTAssertEqual(hikingSeconds(km: 1, from: 2500, to: 2500), 908.5, accuracy: 0.01)
        XCTAssertEqual(hikingSeconds(km: 1, from: 3100, to: 3100), 938.125, accuracy: 0.01)
    }

    func testUnavailableTerrainKeepsTheRouterEstimate() {
        let result = estimate([0, 0])
        XCTAssertTrue(result.elevationMeters.isEmpty)
        XCTAssertEqual(result.timeSeconds, 3700, accuracy: 0.01)
        XCTAssertEqual(result.remainingSeconds(km: 2), 1850, accuracy: 0.01)
    }
}
