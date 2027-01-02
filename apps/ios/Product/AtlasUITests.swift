import CoreLocation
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
        XCTAssertFalse(app.buttons["© OpenStreetMap"].exists)
        let park = app.staticTexts["Rila"]
        let summit = app.staticTexts["Мальовица"]
        XCTAssertTrue(park.exists)
        XCTAssertFalse(app.staticTexts["Malyovitsa"].exists, "Launch must leave the map place unselected")
        let settings = app.buttons["Settings"]
        XCTAssertLessThan(settings.frame.maxY, app.frame.midY)
        XCTAssertEqual(plan.frame.midY, search.frame.midY, accuracy: 8)
        XCTAssertLessThan(plan.frame.maxY, reports.frame.minY)
        XCTAssertTrue(app.buttons["Saved"].isHittable)
        XCTAssertTrue(app.buttons["Map"].isSelected)
        capture("atlas-explore")

        settings.tap()
        let regions = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Offline maps")).firstMatch
        XCTAssertTrue(regions.waitForExistence(timeout: 8))
        regions.tap()
        for mountain in ["Pirin", "Vitosha"] {
            let row = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", mountain)).firstMatch
            XCTAssertTrue(row.waitForExistence(timeout: 5))
        }
        try closeSheet(app)
        search.tap()
        let query = app.textFields["Search huts and summits"]
        XCTAssertTrue(query.waitForExistence(timeout: 8))
        query.tap()
        query.typeText("Malyovitsa")
        XCTAssertTrue(app.buttons["Clear search"].waitForExistence(timeout: 8))
        capture("atlas-search")
        try choosePlace("Мальовица", in: app)
        let showOnMap = app.buttons["Show on map"]
        XCTAssertTrue(showOnMap.waitForExistence(timeout: 8))
        if !showOnMap.isHittable { app.scrollViews.firstMatch.swipeUp() }
        showOnMap.tap()
        XCTAssertTrue(showOnMap.waitForNonExistence(timeout: 8))
        XCTAssertTrue(summit.waitForExistence(timeout: 8))
        XCTAssertLessThan(park.frame.maxY, summit.frame.minY)
        XCTAssertLessThan(park.frame.height, summit.frame.height)
        capture("atlas-selected-place")

        let panStart = app.coordinate(withNormalizedOffset: CGVector(dx: 0.90, dy: 0.34))
        let panEnd = app.coordinate(withNormalizedOffset: CGVector(dx: 0.08, dy: 0.34))
        var summitLeftViewport = false
        for _ in 0..<2 {
            panStart.press(forDuration: 0.1, thenDragTo: panEnd)
            let summitGone = XCTNSPredicateExpectation(predicate: NSPredicate(format: "exists == false"), object: summit)
            if XCTWaiter.wait(for: [summitGone], timeout: 8) == .completed {
                summitLeftViewport = true
                break
            }
        }
        XCTAssertTrue(summitLeftViewport, "The place title should disappear when panning away from the summit")
        XCTAssertTrue(park.exists)

        plan.tap()
        let plannerTitle = app.staticTexts["atlas.sheet.title"]
        XCTAssertTrue(plannerTitle.waitForExistence(timeout: 8))
        XCTAssertEqual(plannerTitle.label, "Plan a hike")
        let gradeLimit = app.buttons["Maximum trail grade"]
        XCTAssertTrue(gradeLimit.isHittable)
        let gradeThree = app.buttons["Grade 3"]
        XCTAssertFalse(gradeThree.exists)
        let findRoute = app.buttons["Preview route"]
        waitForSheet(app, footer: findRoute)
        let bottomGap = app.frame.maxY - findRoute.frame.maxY
        XCTAssertGreaterThanOrEqual(bottomGap, 8)
        XCTAssertLessThanOrEqual(bottomGap, 38, "Avoid doubling the home indicator inset")
        XCTAssertLessThan(plannerTitle.frame.midX, app.buttons["Close"].frame.midX)
        XCTAssertGreaterThan(plannerTitle.frame.minY, app.frame.minY + app.frame.height * 0.3,
                             "The compact planner leaves room for the map")
        capture("atlas-plan")

        app.buttons["Start"].tap()
        try findPlace("Malyovitsa Hut", selecting: "Хижа Мальовица", in: app)
        app.buttons["Destination"].tap()
        try findPlace("Malyovitsa", selecting: "Мальовица", in: app)
        gradeLimit.tap()
        XCTAssertTrue(gradeThree.waitForExistence(timeout: 8))
        gradeThree.tap()
        gradeLimit.tap()
        app.buttons["Automatic grade"].tap()
        XCTAssertTrue(findRoute.isEnabled)
        capture("cairn-plan-ready")
        findRoute.tap()
        let startHike = app.buttons["Start hike"]
        XCTAssertTrue(startHike.waitForExistence(timeout: 30))
        XCTAssertFalse(plannerTitle.exists, "A ready route should go straight to the map")
        for identifier in ["atlas.route.distance", "atlas.route.estimate"] {
            let metric = app.descendants(matching: .any).matching(identifier: identifier).firstMatch
            XCTAssertTrue(metric.exists, "\(identifier) should be exposed to accessibility")
            XCTAssertFalse(metric.frame.isEmpty)
            XCTAssertTrue(app.frame.contains(metric.frame), "\(identifier) should appear without scrolling")
        }
        XCTAssertTrue(app.buttons["Clear route"].isHittable)
        let bookmark = app.buttons["Rename route"].exists ? app.buttons["Rename route"] : app.buttons["Save route"]
        XCTAssertTrue(bookmark.isHittable)
        XCTAssertTrue(app.buttons["Edit route"].isHittable)
        XCTAssertTrue(startHike.isHittable)
        capture("atlas-route-preview")
        let expand = app.buttons["Fullscreen"]
        XCTAssertTrue(expand.waitForExistence(timeout: 5))
        expand.tap()
        let restore = app.buttons["Route details"]
        XCTAssertTrue(restore.waitForExistence(timeout: 5))
        capture("bulgaria-fullscreen")
        restore.tap()
        let elevation = app.buttons["route.elevation.details"]
        XCTAssertTrue(elevation.waitForExistence(timeout: 5))
        elevation.tap()
        XCTAssertTrue(plannerTitle.waitForExistence(timeout: 5))
        XCTAssertEqual(plannerTitle.label, "Elevation")
        waitForSheet(app, footer: plannerTitle)
        capture("bulgaria-elevation")
        try closeSheet(app)
        bookmark.tap()
        XCTAssertTrue(plannerTitle.waitForExistence(timeout: 8))
        XCTAssertEqual(plannerTitle.label, "Name this hike")
        capture("compact-name-route")
        try closeSheet(app)
        let profile = app.descendants(matching: .any)["atlas.route.profile"]
        XCTAssertTrue(profile.waitForExistence(timeout: 8))
        XCTAssertTrue(app.buttons["Fit route"].isHittable)
        let before = profile.value as? String
        profile.coordinate(withNormalizedOffset: CGVector(dx: 0.3, dy: 0.5))
            .press(forDuration: 0.1, thenDragTo: profile.coordinate(withNormalizedOffset: CGVector(dx: 0.72, dy: 0.5)))
        XCTAssertNotEqual(profile.value as? String, before)
        capture("atlas-route-details")
        app.buttons["Edit route"].tap()
        XCTAssertTrue(app.buttons["Show preview"].waitForExistence(timeout: 8))
        XCTAssertTrue(app.buttons["Reverse direction"].isHittable)
        XCTAssertEqual(app.buttons["Start"].value as? String, "Хижа Мальовица")
        XCTAssertEqual(app.buttons["Destination"].value as? String, "Мальовица")
        capture("cairn-edit-before-reverse")
        app.buttons["Reverse direction"].tap()
        XCTAssertEqual(app.buttons["Start"].value as? String, "Мальовица")
        XCTAssertEqual(app.buttons["Destination"].value as? String, "Хижа Мальовица")
        capture("atlas-route-edit")
        let addStop = app.buttons["Add stop"]
        XCTAssertTrue(addStop.isHittable)
        addStop.tap()
        try findPlace("Malyovitsa Hut", selecting: "Хижа Мальовица", in: app)
        let stops = app.buttons["planner.stops"]
        XCTAssertTrue(stops.waitForExistence(timeout: 8))
        capture("compact-planner-stop")
        stops.tap()
        let removeStop = app.buttons["Remove stop"]
        XCTAssertTrue(removeStop.waitForExistence(timeout: 8))
        capture("compact-route-stops")
        removeStop.tap()
        XCTAssertTrue(removeStop.waitForNonExistence(timeout: 8))
        XCTAssertFalse(stops.exists)
        try closeSheet(app)
        XCTAssertTrue(startHike.exists, "Closing edits keeps the previous route")
        let hut = CLLocation(coordinate: CLLocationCoordinate2D(latitude: 42.1887569, longitude: 23.3742538),
                             altitude: 1976, horizontalAccuracy: 5, verticalAccuracy: 5, timestamp: Date())
        XCUIDevice.shared.location = XCUILocation(location: hut)
        defer { XCUIDevice.shared.location = nil }
        startHike.tap()
        let system = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        let allowLocation = system.alerts.buttons["Allow While Using App"]
        if allowLocation.waitForExistence(timeout: 5) { allowLocation.tap() }
        let hideHike = app.buttons["Hide active hike panel"]
        XCTAssertTrue(hideHike.waitForExistence(timeout: 8))
        XCTAssertTrue(app.buttons["Pause centering"].isHittable)
        XCTAssertTrue(app.buttons["End hike"].isHittable)
        XCTAssertTrue(settings.isHittable)
        XCTAssertTrue(app.staticTexts["Active hike"].exists)
        capture("atlas-active-hike")
        app.buttons["Pause centering"].tap()
        XCTAssertTrue(app.buttons["Follow location"].waitForExistence(timeout: 5))
        capture("cairn-paused")
        app.buttons["End hike"].tap()
        XCTAssertTrue(app.buttons["Keep hiking"].waitForExistence(timeout: 5))
        capture("cairn-end")
        app.buttons["Keep hiking"].tap()
        XCTAssertTrue(app.buttons["Keep hiking"].waitForNonExistence(timeout: 5))
        hideHike.tap()
        let reopenHike = app.buttons["Active hike"]
        XCTAssertTrue(reopenHike.waitForExistence(timeout: 8))
        XCTAssertTrue(search.isHittable)
        XCTAssertEqual(search.frame.midY, reopenHike.frame.midY, accuracy: 8)
        XCTAssertTrue(reports.isHittable)
        XCTAssertTrue(app.buttons["Nearby"].isHittable)
        XCTAssertTrue(settings.isHittable)
        capture("atlas-active-hike-map")
        reopenHike.tap()
        XCTAssertTrue(hideHike.waitForExistence(timeout: 8))
        hideHike.tap()

        app.buttons["Map layers"].tap()
        XCTAssertTrue(app.switches["Peak labels"].waitForExistence(timeout: 8))
        XCTAssertTrue(app.buttons["Terrain"].isSelected)
        app.buttons["Light"].tap()
        XCTAssertTrue(app.buttons["Light"].isSelected)
        capture("cairn-light")
        app.buttons["Terrain"].tap()
        capture("cairn-layers")
        try closeSheet(app)
        settings.tap()
        let offline = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Offline maps")).firstMatch
        XCTAssertTrue(offline.waitForExistence(timeout: 8))
        offline.tap()
        XCTAssertTrue(app.staticTexts["Downloaded maps"].waitForExistence(timeout: 8))
        XCTAssertTrue(app.staticTexts["End your hike before changing regions."].waitForExistence(timeout: 5))
        capture("atlas-offline-maps")
        let region = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Rila National Park")).firstMatch
        XCTAssertTrue(region.waitForExistence(timeout: 8))
        region.tap()
        XCTAssertTrue(app.buttons["Remove downloaded map"].waitForExistence(timeout: 8))
        capture("cairn-offline-detail")
        try closeSheet(app)

        settings.tap()
        let storage = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Offline maps")).firstMatch
        XCTAssertTrue(storage.waitForExistence(timeout: 8))
        capture("atlas-settings")
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "More settings")).firstMatch.tap()
        app.buttons["atlas.settings.layers"].tap()
        XCTAssertTrue(app.switches["Peak labels"].waitForExistence(timeout: 8))
        capture("cairn-settings-layers")
        app.buttons["Back"].tap()
        let appearance = app.buttons["Choose appearance mode"]
        XCTAssertTrue(appearance.waitForExistence(timeout: 8))
        appearance.tap()
        XCTAssertTrue(app.buttons["Outdoor high contrast"].waitForExistence(timeout: 8))
        capture("cairn-appearance")
        try closeSheet(app)

        reports.tap()
        XCTAssertTrue(app.buttons["Leave a report"].waitForExistence(timeout: 8))
        capture("atlas-reports")
        try closeSheet(app)

        app.buttons["Nearby"].tap()
        XCTAssertTrue(app.buttons["Start sharing"].waitForExistence(timeout: 8))
        capture("atlas-nearby")
        app.switches.firstMatch.tap()
        let area = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "An area on the map")).firstMatch
        XCTAssertTrue(area.waitForExistence(timeout: 8))
        if !area.isHittable { app.scrollViews.firstMatch.swipeUp() }
        area.tap()
        let center = app.buttons["Use map center"]
        XCTAssertTrue(center.waitForExistence(timeout: 8))
        capture("atlas-nearby-area")
        center.tap()
        let selection = app.descendants(matching: .any)
            .matching(NSPredicate(format: "label CONTAINS %@", "Area selected")).firstMatch
        XCTAssertTrue(selection.waitForExistence(timeout: 8))
        capture("cairn-area-selected")
        try closeSheet(app)
    }

    @MainActor
    private func findPlace(_ query: String, selecting name: String, in app: XCUIApplication) throws {
        let field = app.textFields["Search huts and summits"]
        XCTAssertTrue(field.waitForExistence(timeout: 8))
        field.tap()
        field.typeText(query)
        try choosePlace(name, in: app)
    }

    @MainActor
    private func choosePlace(_ name: String, in app: XCUIApplication) throws {
        let button = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", name)).firstMatch
        try XCTUnwrap(button.waitForExistence(timeout: 8) ? button : nil, "The named place must exist in the offline pack").tap()
    }

    @MainActor
    func testSavedPlacesAndReportDraft() throws {
        let app = try launch(installedMap: true)
        let saved = app.buttons["Saved"]
        XCTAssertTrue(saved.waitForExistence(timeout: 20))
        let ready = XCTNSPredicateExpectation(predicate: NSPredicate(format: "enabled == true"), object: saved)
        XCTAssertEqual(XCTWaiter.wait(for: [ready], timeout: 20), .completed)
        for image in ["hut", "peak"] {
            saved.tap()
            let find = app.buttons["saved.search"]
            XCTAssertTrue(find.waitForExistence(timeout: 8))
            if image == "hut" { capture("cairn-saved") }
            find.tap()
            try choosePlace(image == "hut" ? "Хижа Мальовица" : "Мальовица", in: app)
            let locate = app.buttons["Show on map"]
            XCTAssertTrue(locate.waitForExistence(timeout: 8))
            capture("cairn-" + image)
            let localReports = app.buttons["Reports here"]
            if !localReports.isHittable { app.scrollViews.firstMatch.swipeUp() }
            localReports.tap()
            let back = app.buttons["Back"].firstMatch
            XCTAssertTrue(back.waitForExistence(timeout: 8))
            capture("cairn-" + image + "-reports")
            back.tap()
            XCTAssertTrue(locate.waitForExistence(timeout: 8))
            if !locate.isHittable { app.scrollViews.firstMatch.swipeUp() }
            locate.tap()
            XCTAssertTrue(locate.waitForNonExistence(timeout: 8))
        }
        app.buttons["Reports"].tap()
        let compose = app.buttons["Leave a report"]
        XCTAssertTrue(compose.waitForExistence(timeout: 8))
        let expired = app.buttons["Expired"]
        expired.tap()
        XCTAssertTrue(expired.isSelected)
        XCTAssertTrue(compose.isHittable)
        capture("cairn-expired")
        compose.tap()
        let pin = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Choose a point on the map")).firstMatch
        XCTAssertTrue(pin.waitForExistence(timeout: 8))
        waitForSheet(app, footer: app.buttons["Save report"])
        capture("cairn-compose")
        if !pin.isHittable { app.scrollViews.firstMatch.swipeUp() }
        pin.tap()
        XCTAssertTrue(app.buttons["Use map center"].waitForExistence(timeout: 8))
        capture("cairn-report-pin")
        app.buttons["Back to report"].tap()
        XCTAssertTrue(pin.waitForExistence(timeout: 8))
        if !pin.isHittable { app.scrollViews.firstMatch.swipeUp() }
        pin.tap()
        XCTAssertTrue(app.buttons["Use map center"].waitForExistence(timeout: 8))
        app.buttons["Close"].tap()
        XCTAssertTrue(app.buttons["Reports"].waitForExistence(timeout: 8))
        XCTAssertFalse(pin.exists)
    }

    @MainActor
    func testPathEditorAndInternetSettings() throws {
        let app = try launch(installedMap: true)
        let plan = app.buttons["Plan a hike"]
        XCTAssertTrue(plan.waitForExistence(timeout: 20))
        let ready = XCTNSPredicateExpectation(predicate: NSPredicate(format: "enabled == true"), object: plan)
        XCTAssertEqual(XCTWaiter.wait(for: [ready], timeout: 20), .completed)
        plan.tap()
        let draw = app.buttons["Draw a path"]
        XCTAssertTrue(draw.waitForExistence(timeout: 8))
        draw.tap()
        let undo = app.buttons["Undo"]
        XCTAssertTrue(undo.waitForExistence(timeout: 8))
        capture("bulgaria-draw")
        for point in [CGVector(dx: 0.4, dy: 0.4), CGVector(dx: 0.6, dy: 0.55)] {
            app.coordinate(withNormalizedOffset: point).tap()
        }
        let save = app.buttons["Save path"]
        let enabled = XCTNSPredicateExpectation(predicate: NSPredicate(format: "enabled == true"), object: save)
        XCTAssertEqual(XCTWaiter.wait(for: [enabled], timeout: 8), .completed)
        capture("bulgaria-sketch")
        undo.tap()
        XCTAssertFalse(save.isEnabled)
        app.buttons["Cancel"].tap()
        let settings = app.buttons["Settings"]
        XCTAssertTrue(settings.waitForExistence(timeout: 5))
        settings.tap()
        let access = app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Internet access")).firstMatch
        XCTAssertTrue(access.waitForExistence(timeout: 5))
        access.tap()
        XCTAssertTrue(app.buttons["Wi-Fi only"].waitForExistence(timeout: 5))
        waitForSheet(app, footer: app.buttons["Wi-Fi only"])
        capture("bulgaria-internet")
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
    func testWelcomeScreen() throws {
        let app = try launch(installedMap: false, completedWelcome: false)
        let start = app.buttons["Try a sample hike"]
        XCTAssertTrue(start.waitForExistence(timeout: 20))
        XCTAssertTrue(app.staticTexts["Hike beyond coverage"].exists)
        XCTAssertTrue(app.buttons["Skip tour"].isHittable)
        capture("atlas-welcome")
        start.tap()
        XCTAssertTrue(app.buttons["Malyovitsa Peak"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["Choose Malyovitsa Peak"].isHittable)
        capture("cairn-summit")
        app.buttons["Malyovitsa Peak"].tap()
        XCTAssertTrue(app.buttons["Read the report"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["Hazard"].isHittable)
        capture("cairn-route")
        app.buttons["Hazard"].tap()
        XCTAssertTrue(app.buttons["See how sharing works"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["Loose rocks"].exists)
        capture("cairn-report")
        app.buttons["See how sharing works"].tap()
        XCTAssertTrue(app.buttons["Explore the map"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["Sharing stays off in this demo."].exists)
        capture("cairn-sharing")
        app.buttons["Back"].tap()
        XCTAssertTrue(app.buttons["See how sharing works"].waitForExistence(timeout: 5))
        app.buttons["Back"].tap()
        XCTAssertTrue(app.buttons["Read the report"].waitForExistence(timeout: 5))
        app.buttons["Back"].tap()
        XCTAssertTrue(app.buttons["Choose Malyovitsa Peak"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["Back"].waitForExistence(timeout: 5))
        app.buttons["Back"].tap()
        XCTAssertTrue(start.waitForExistence(timeout: 5))
        app.buttons["Skip tour"].tap()
        XCTAssertTrue(start.waitForNonExistence(timeout: 5))

        let settings = app.buttons["Settings"]
        XCTAssertTrue(settings.waitForExistence(timeout: 8))
        settings.tap()
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "More settings")).firstMatch.tap()
        let replay = app.buttons["Welcome tour"]
        XCTAssertTrue(replay.waitForExistence(timeout: 8))
        if !replay.isHittable { app.scrollViews.firstMatch.swipeUp() }
        replay.tap()
        XCTAssertTrue(start.waitForExistence(timeout: 8))
        app.buttons["Skip tour"].tap()
        XCTAssertTrue(start.waitForNonExistence(timeout: 8))
        XCTAssertTrue(settings.waitForExistence(timeout: 8))
    }

    @MainActor
    private func launch(installedMap: Bool, completedWelcome: Bool = true) throws -> XCUIApplication {
        let environment = ProcessInfo.processInfo.environment
        guard let root = environment["TRAILMESH_ATLAS_TEST_STORE"],
              let revision = environment["TRAILMESH_ATLAS_TEST_REVISION"],
              let hash = environment["TRAILMESH_ATLAS_TEST_HASH"] else {
            throw XCTSkip("Atlas UI checks require a verified regional fixture")
        }
        let app = XCUIApplication()
        app.launchEnvironment["TRAILMESH_ATLAS_TEST_STORE"] = installedMap ? root : root + "-empty"
        app.launchEnvironment["TRAILMESH_ATLAS_TEST_HASH"] = hash
        app.launchEnvironment["TRAILMESH_ATLAS_TEST_REVISION"] = revision
        app.launchArguments += ["-trailmesh.completedWelcome", completedWelcome ? "YES" : "NO",
                                "-trailmesh.atlasAppearance", "light"]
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
    private func waitForSheet(_ app: XCUIApplication, footer: XCUIElement) {
        // A sheet can expose its controls while it is still sliding into place.
        let screen = app.frame
        let deadline = Date().addingTimeInterval(5)
        var previous = CGRect.null
        repeat {
            if footer.exists {
                let frame = footer.frame
                if !frame.isEmpty && screen.contains(frame) && frame == previous { return }
                previous = frame
            } else {
                previous = .null
            }
            RunLoop.current.run(until: Date().addingTimeInterval(0.15))
        } while Date() < deadline
        XCTFail("Sheet footer did not settle on screen: \(footer), last frame \(previous)")
    }

    @MainActor
    private func capture(_ name: String) {
        let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}
