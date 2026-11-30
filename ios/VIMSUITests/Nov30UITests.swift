import XCTest

/// Real taps through the client's Nov 30 app changes (shared v1.28): the camera loop (Save & next photo / Done, with the
/// DEBUG stand-in camera, since the simulator has none), the optional Date of walk through on wizard step 1, and changing a
/// flagged photo's category (one Summary entry). Run on a throwaway simulator with
/// xcodebuild test-without-building … -only-testing:VIMSUITests/Nov30UITests
final class Nov30UITests: XCTestCase {
    override func setUp() { continueAfterFailure = false }

    private func launch(_ args: [String], reset: Bool = true) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = (reset ? ["-resetData"] : []) + ["-skipLogin", "-noSplash", "-noVideo"] + args
        app.launch()
        return app
    }

    private func wait(_ e: XCUIElement, _ timeout: TimeInterval = 60, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(e.waitForExistence(timeout: timeout), "missing \(e)", file: file, line: line)
    }

    private func scrollTo(_ e: XCUIElement, in app: XCUIApplication) {
        var tries = 0
        while !(e.exists && e.isHittable), tries < 20 { app.swipeUp(velocity: .slow); tries += 1 }
    }

    private func shot(_ name: String) {
        let dir = URL(fileURLWithPath: ProcessInfo.processInfo.environment["NOV30_SHOTS"] ?? NSTemporaryDirectory())
        let device = UIDevice.current.userInterfaceIdiom == .pad ? "ipad" : "se"
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: dir.appendingPathComponent("nov30-\(name)-\(device).png"))
    }

    /// Photos → Add → Camera → shot → markup → Save & next photo → the camera again → shot → Done → the checklist; then
    /// Cancel on a reopened camera also goes back to the checklist. Both photos are filed in the category picked.
    func testCameraLoop() {
        let app = launch(["-nov30Seed", "-fakeCamera", "-screen", "photos", "-section", "Garage"])
        let add = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Add photo to'")).firstMatch
        wait(add)
        let category = String(add.label.dropFirst("Add photo to ".count))
        add.tap()
        app.buttons["Camera"].firstMatch.tap()
        wait(app.buttons["Take photo"])
        shot("01-camera")
        app.buttons["Take photo"].tap()
        let next = app.buttons["Save & next photo"].firstMatch
        wait(next)
        XCTAssertTrue(app.buttons["Done"].firstMatch.exists, "Done beside Save & next photo")
        XCTAssertFalse(app.buttons["Save & return"].firstMatch.exists, "no Save & return after a camera shot")
        shot("02-markup-after-camera")
        next.tap()
        wait(app.buttons["Take photo"])            // back on the camera, ready for the next photo
        shot("03-camera-again")
        app.buttons["Take photo"].tap()
        wait(next)
        app.buttons["Done"].firstMatch.tap()
        let saveNext = app.buttons["Save & next section"].firstMatch
        wait(saveNext)                              // the Garage checklist
        shot("04-back-on-checklist")

        // Cancel on the reopened camera = done.
        app.buttons["Photos"].firstMatch.tap()
        wait(app.staticTexts["2 photos"])
        add.tap()
        app.buttons["Camera"].firstMatch.tap()
        wait(app.buttons["Take photo"])
        app.buttons["Take photo"].tap()
        wait(next)
        next.tap()
        wait(app.buttons["Cancel"])
        app.buttons["Cancel"].tap()
        wait(saveNext)
        app.buttons["Photos"].firstMatch.tap()
        wait(app.staticTexts["3 photos"])
        XCTAssertTrue(app.buttons["Add photo to \(category)"].exists, "same category")
        shot("05-photos-3")

        // A photo from the library / a first Cancel keeps the old flow: Cancel on the first camera stays on Photos.
        add.tap()
        app.buttons["Camera"].firstMatch.tap()
        wait(app.buttons["Cancel"])
        app.buttons["Cancel"].tap()
        wait(app.staticTexts["3 photos"])
    }

    /// Step 1: "Date of walk through" beside "Time of walk through", blank = "Inspection date"; set, change and clear.
    func testWalkThroughDate() {
        let app = launch(["-screen", "wizard", "-nov5Wizard"])
        let date = app.buttons["Date of walk through"].firstMatch
        wait(date, 90)
        scrollTo(date, in: app)
        XCTAssertEqual(date.value as? String, "Inspection date")
        let time = app.buttons["Time of walk through"].firstMatch
        XCTAssertEqual(abs(date.frame.midY - time.frame.midY) < 4, true, "date and time side by side")
        XCTAssertLessThan(date.frame.maxX, time.frame.minX + 1, "date left of the time")
        shot("06-wizard-walk-date-blank")
        date.tap()
        wait(app.pickerWheels.firstMatch)
        shot("07-wizard-walk-date-wheel")
        let wheels = app.pickerWheels
        // Month, day, year (en_US): move the day to 6.
        wheels.element(boundBy: 1).adjust(toPickerWheelValue: "6")
        app.buttons["Set"].tap()
        XCTAssertEqual(date.value as? String, "Nov 6, 2026")
        shot("08-wizard-walk-date-set")
        app.buttons["Clear Date of walk through"].firstMatch.tap()
        XCTAssertEqual(date.value as? String, "Inspection date")
    }

    /// The seeded photo is Category 1 after the upgrade cleanup; flagging it again opens on Category 1 with "Update finding",
    /// moving it to Category 2 leaves one Summary entry.
    func testReflagPhotoFinding() {
        let app = launch(["-nov30Seed", "-screen", "flag", "-section", "Landscaping"])
        let update = app.buttons["Update finding"].firstMatch
        wait(update)
        XCTAssertTrue(app.buttons["Category 1, Safety"].firstMatch.isSelected, "opens on the photo's current category")
        shot("09-reflag-sheet")
        app.buttons["Category 2, Functional"].firstMatch.tap()
        update.tap()
        XCUIDevice.shared.press(.home)              // backgrounding flushes the debounced save
        sleep(2)
        app.terminate()
        let summary = launch(["-nov30Seed", "-screen", "summary"], reset: false)
        wait(summary.staticTexts["Summary"].firstMatch)
        let entries = summary.staticTexts.matching(NSPredicate(format: "label CONTAINS 'Nov30 cracked step'"))
        wait(entries.firstMatch)
        XCTAssertEqual(entries.count, 1, "listed once")
        shot("10-summary")
    }
}
