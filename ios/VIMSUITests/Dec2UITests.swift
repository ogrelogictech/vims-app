import XCTest

/// The client's Dec 2 app changes (shared v1.29) on real screens, with answers stored the way 0.41.x saved them (DEBUG
/// `-dec2Seed`): the moisture note under the question and above the box, the recall warning marks inside the panel brand
/// buttons (old "Zinsco" shown selected as "Zinsco/GTE"), and the Attic's Sheathing type / Roof Sheathing Condition (old
/// "Roof sheathing" answer on the condition item). Run on a throwaway simulator with
/// xcodebuild test-without-building … -only-testing:VIMSUITests/Dec2UITests
final class Dec2UITests: XCTestCase {
    override func setUp() { continueAfterFailure = false }

    private func launch(_ args: [String]) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = ["-resetData", "-skipLogin", "-noSplash", "-noVideo", "-dec2Seed"] + args
        app.launch()
        return app
    }

    private func wait(_ e: XCUIElement, _ timeout: TimeInterval = 60, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(e.waitForExistence(timeout: timeout), "missing \(e)", file: file, line: line)
    }

    private func shot(_ name: String) {
        let dir = URL(fileURLWithPath: ProcessInfo.processInfo.environment["DEC2_SHOTS"] ?? NSTemporaryDirectory())
        let device = UIDevice.current.userInterfaceIdiom == .pad ? "ipad" : "iphone"
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: dir.appendingPathComponent("dec2-\(name)-\(device).png"))
    }

    /// Bathroom 1 moisture readings: "14% or less is considered dry." between each question and its box; the old values kept.
    func testMoistureNote() {
        let app = launch(["-screen", "section", "-section", "Bathroom 1", "-scrollToItem", "Wall near Sink"])
        let notes = app.staticTexts.matching(NSPredicate(format: "label == '14% or less is considered dry.'"))
        wait(notes.firstMatch)
        sleep(1)
        XCTAssertGreaterThanOrEqual(notes.count, 3, "one note per wall reading")
        let q = app.staticTexts["Wall near Sink"].firstMatch
        let box = app.textFields.matching(NSPredicate(format: "value == '12'")).firstMatch
        wait(box)
        let note = notes.element(boundBy: 0)
        XCTAssertLessThan(q.frame.maxY, note.frame.minY + 1, "note under the question")
        XCTAssertLessThan(note.frame.maxY, box.frame.minY + 1, "note above the box")
        shot("01-bathroom-moisture")
    }

    /// High Detail "Brand of panel": six options carry the recall mark (VoiceOver "…, Recall warning"); the old "Zinsco"
    /// shows selected as "Zinsco/GTE"; picking Stab-Lok works like any single choice.
    func testPanelBrandWarnings() {
        let app = launch(["-screen", "section", "-section", "Electrical", "-scrollToItem", "Brand of panel"])
        let zinsco = app.buttons["Zinsco/GTE, Recall warning"].firstMatch
        wait(zinsco)
        sleep(1)
        XCTAssertTrue(zinsco.isSelected, "old Zinsco answer shows selected as Zinsco/GTE")
        for o in ["Square D", "Challenger", "Federal Pacific", "Stab-Lok", "Pushmatic"] {
            XCTAssertTrue(app.buttons["\(o), Recall warning"].exists, "\(o) has the mark")
        }
        XCTAssertTrue(app.buttons["Eaton"].exists, "Eaton has no mark")
        XCTAssertFalse(app.buttons["Zinsco"].exists, "no old Zinsco option")
        shot("02-panel-brand-high")
        app.buttons["Stab-Lok, Recall warning"].tap()
        XCTAssertTrue(app.buttons["Stab-Lok, Recall warning"].isSelected)
        XCTAssertFalse(zinsco.isSelected, "single choice")
        shot("03-panel-brand-stab-lok")
    }

    /// Standard "Panel brand": the old "Zinsco ⚠" / "Federal Pacific ⚠" answers show selected under the new options, with
    /// the drawn mark instead of the inline ⚠.
    func testPanelBrandStandard() {
        let app = launch(["-dec2Standard", "-screen", "section", "-section", "Electrical", "-scrollToItem", "Panel brand"])
        let zinsco = app.buttons["Zinsco/GTE, Recall warning"].firstMatch
        wait(zinsco)
        sleep(1)
        XCTAssertTrue(zinsco.isSelected)
        XCTAssertTrue(app.buttons["Federal Pacific, Recall warning"].isSelected)
        XCTAssertTrue(app.buttons["Eaton"].isSelected)
        XCTAssertFalse(app.buttons.matching(NSPredicate(format: "label CONTAINS '⚠'")).firstMatch.exists, "no inline ⚠ left")
        shot("04-panel-brand-standard")
    }

    /// Attic (High Detail): "Roof Sheathing" holds Sheathing type (nothing selected), "Roof Sheathing Condition" holds the old
    /// "Roof sheathing" answer.
    func testAtticSheathing() {
        let app = launch(["-screen", "section", "-section", "Attic", "-scrollToItem", "Sheathing type"])
        let type = app.staticTexts["Sheathing type"].firstMatch
        wait(type)
        sleep(1)
        wait(app.staticTexts["Roof Sheathing Condition"].firstMatch)
        wait(app.staticTexts["Roof sheathing condition"].firstMatch)
        for o in ["Ply-Wood", "OSB", "RBS", "ZIP"] {
            XCTAssertTrue(app.buttons[o].exists, "\(o)")
            XCTAssertFalse(app.buttons[o].isSelected, "Sheathing type starts empty (\(o))")
        }
        // Other Attic items reuse these option names: take the button right under "Roof sheathing condition".
        let cond = app.staticTexts["Roof sheathing condition"].firstMatch
        func option(_ label: String) -> XCUIElement {
            let all = app.buttons.matching(NSPredicate(format: "label == %@", label)).allElementsBoundByIndex
            return all.filter { $0.frame.minY > cond.frame.maxY }.min { $0.frame.minY < $1.frame.minY } ?? app.buttons[label].firstMatch
        }
        XCTAssertTrue(option("Visible Cracks").isSelected, "old answer on the condition item")
        XCTAssertTrue(option("Water Damage").isSelected)
        XCTAssertFalse(option("Intact").isSelected)
        shot("05-attic-sheathing")
    }
}
