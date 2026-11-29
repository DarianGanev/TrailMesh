import XCTest

final class AtlasUITests: XCTestCase {
    @MainActor
    func testExploreAndAtlasSheets() throws {
        let app = try launch(installedMap: true)
        let search = app.buttons["Find a place"]
        let plan = app.buttons["Plan a hike"]
        let reports = app.buttons["Reports"]
        XCTAssertTrue(search.waitForExistence(timeout: 20))
        XCTAssertTrue(plan.waitForExistence(timeout: 20))
        let enabled = XCTNSPredicateExpectation(predicate: NSPredicate(format: "enabled == true"), object: plan)
        XCTAssertEqual(XCTWaiter.wait(for: [enabled], timeout: 20), .completed)
        let settings = app.buttons["Settings"]
        XCTAssertGreaterThan(search.frame.minY, app.frame.midY, "Map tools belong in the lower half")
        XCTAssertLessThanOrEqual(settings.frame.maxY, min(plan.frame.minY, reports.frame.minY),
                                 "The entire tool rail belongs above the bottom actions")
        XCTAssertEqual(plan.frame.midY, reports.frame.midY, accuracy: 8, "Map actions share one row at default text size")
        capture("atlas-explore")

        search.tap()
        let query = app.textFields["Search huts and summits"]
        XCTAssertTrue(query.waitForExistence(timeout: 8))
        query.tap()
        query.typeText("Malyovitsa")
        XCTAssertTrue(app.buttons["Clear search"].waitForExistence(timeout: 8))
        capture("atlas-search")
        try closeSheet(app)

        plan.tap()
        let plannerTitle = app.staticTexts["atlas.sheet.title"]
        XCTAssertTrue(plannerTitle.waitForExistence(timeout: 8))
        XCTAssertEqual(plannerTitle.label, "Plan a hike")
        let findRoute = app.buttons["Find a trail route"]
        XCTAssertTrue(findRoute.exists)
        XCTAssertGreaterThan(findRoute.frame.midY, app.frame.maxY - 100, "The route action stays in the sheet footer")
        XCTAssertLessThan(plannerTitle.frame.midX, app.buttons["Close"].frame.midX)
        XCTAssertGreaterThan(plannerTitle.frame.minY, app.frame.minY + app.frame.height * 0.3,
                             "The compact planner leaves room for the map")
        capture("atlas-plan")
        try closeSheet(app)

        app.buttons["Offline maps"].tap()
        XCTAssertTrue(app.staticTexts["Downloaded maps"].waitForExistence(timeout: 8))
        capture("atlas-offline-maps")
        try closeSheet(app)

        settings.tap()
        let storage = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Offline maps and storage")).firstMatch
        XCTAssertTrue(storage.waitForExistence(timeout: 8))
        capture("atlas-settings")
        try closeSheet(app)

        reports.tap()
        XCTAssertTrue(app.buttons["Leave a report"].waitForExistence(timeout: 8))
        capture("atlas-reports")
        try closeSheet(app)

        app.buttons["Nearby"].tap()
        XCTAssertTrue(app.buttons["Start sharing"].waitForExistence(timeout: 8))
        capture("atlas-nearby")
    }

    @MainActor
    func testEmptyMapOffersRegionCatalog() throws {
        let app = try launch(installedMap: false)
        XCTAssertTrue(app.staticTexts["No maps downloaded"].waitForExistence(timeout: 15))
        XCTAssertTrue(app.buttons["Reports"].exists)
        XCTAssertTrue(app.buttons["Nearby"].exists)
        capture("atlas-no-maps")
        app.buttons["Browse offline maps"].tap()
        XCTAssertTrue(app.staticTexts["Available regions"].waitForExistence(timeout: 8))
        capture("atlas-available-regions")
    }

    @MainActor
    private func launch(installedMap: Bool) throws -> XCUIApplication {
        let environment = ProcessInfo.processInfo.environment
        guard let root = environment["TRAILMESH_ATLAS_TEST_STORE"],
              let hash = environment["TRAILMESH_ATLAS_TEST_HASH"] else {
            throw XCTSkip("Atlas UI checks require a verified regional fixture")
        }
        let app = XCUIApplication()
        app.launchEnvironment["TRAILMESH_ATLAS_TEST_STORE"] = installedMap ? root : root + "-empty"
        app.launchEnvironment["TRAILMESH_ATLAS_TEST_HASH"] = hash
        app.launchArguments += ["-trailmesh.completedWelcome", "YES", "-trailmesh.atlasAppearance", "light"]
        app.launch()
        if app.staticTexts["Follow the trail"].exists { capture("atlas-startup") }
        return app
    }

    @MainActor
    private func closeSheet(_ app: XCUIApplication) throws {
        let close = app.buttons["Close"].firstMatch
        let visibleClose = try XCTUnwrap(close.waitForExistence(timeout: 8) ? close : nil, "The sheet needs a close button")
        visibleClose.tap()
        let gone = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: close)
        XCTAssertEqual(XCTWaiter.wait(for: [gone], timeout: 8), .completed)
    }

    @MainActor
    private func capture(_ name: String) {
        let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}
