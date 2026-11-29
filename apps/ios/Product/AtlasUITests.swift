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
        let park = app.staticTexts["Rila National Park"]
        let summit = app.staticTexts["Malyovitsa"]
        XCTAssertTrue(summit.waitForExistence(timeout: 8))
        XCTAssertTrue(park.exists)
        XCTAssertLessThan(park.frame.maxY, summit.frame.minY)
        XCTAssertLessThan(park.frame.height, summit.frame.height)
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
        XCTAssertTrue(app.staticTexts["Maximum trail grade"].exists)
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
        try closeSheet(app)

        let panStart = app.coordinate(withNormalizedOffset: CGVector(dx: 0.78, dy: 0.34))
        let panEnd = app.coordinate(withNormalizedOffset: CGVector(dx: 0.15, dy: 0.34))
        panStart.press(forDuration: 0.05, thenDragTo: panEnd)
        let summitGone = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: summit)
        XCTAssertEqual(XCTWaiter.wait(for: [summitGone], timeout: 8), .completed)
        XCTAssertTrue(park.exists)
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
