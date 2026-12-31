import Foundation
import XCTest
@testable import TrailMeshReports

final class EncounterScheduleTests: XCTestCase {
    let first = Data("first".utf8)
    let other = Data("other".utf8)

    func testIdleLinkYieldsToNewPeer() {
        var schedule = EncounterSchedule()
        schedule.begin(first, at: 0)
        schedule.activity(at: 1)
        schedule.activity(at: 15)
        XCTAssertFalse(schedule.timedOut(at: 21))
        XCTAssertTrue(schedule.timedOut(at: 35))
        schedule.finish(at: 35)
        XCTAssertFalse(schedule.available(first, at: 36))
        XCTAssertTrue(schedule.available(other, at: 36))
        XCTAssertTrue(schedule.available(first, at: 80))
    }

    func testFailedHandshakeCanRetry() {
        var schedule = EncounterSchedule()
        schedule.begin(first, at: 0)
        XCTAssertFalse(schedule.available(other, at: 1))
        XCTAssertTrue(schedule.timedOut(at: 30))
        schedule.finish(at: 30)
        XCTAssertFalse(schedule.timedOut(at: 38))
        XCTAssertTrue(schedule.available(first, at: 38))
    }
}
