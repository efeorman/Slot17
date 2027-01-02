import XCTest

class Base: XCTestCase {
    static let liveLink = "http://127.0.0.1:5732/?key=e2e-viewer-key-0123456789"
    var app: XCUIApplication!

    override func setUp() {
        continueAfterFailure = false
        XCUIDevice.shared.orientation = .portrait
        // Location access is granted before the tests run; this only catches a prompt if it appears anyway.
        addUIInterruptionMonitor(withDescription: "Location") { alert in
            for title in ["Allow While Using App", "Allow Once", "Allow"] where alert.buttons[title].exists {
                alert.buttons[title].tap()
                return true
            }
            return false
        }
    }

    /// Flips a switch by tapping its knob side; tapping a label does not toggle it.
    func flip(_ identifier: String, file: StaticString = #filePath, line: UInt = #line) {
        let toggle = reveal(any(identifier))
        let before = toggle.value as? String ?? "?"
        print("FLIP \(identifier): \(before), at \(toggle.frame)")
        XCTAssertTrue(["0", "1"].contains(before), "\(identifier) says whether it is on: \(before)", file: file, line: line)
        toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap()
        // The switch may say its new value only after it has moved.
        let changed = expectation(for: NSPredicate(format: "value != %@", before), evaluatedWith: toggle)
        let result = XCTWaiter().wait(for: [changed], timeout: 10)
        if result != .completed {
            shot("failure-\(line)")
            print("SWITCH AT FAILURE:\n\(toggle.debugDescription.prefix(3000))")
            // Another way, so the rest of the drive still says something. The fault stays a fault.
            toggle.tap()
            sleep(3)
            print("AFTER A SECOND TAP: \(toggle.value as? String ?? "?")")
        }
        XCTAssertEqual(result, .completed, "one tap changes \(identifier)", file: file, line: line)
    }

    /// Twice on Codemagic the first launch of a test session ignored its launch arguments (8 November):
    /// once the app came up without --no-audio and hung, once without --fresh, showing the previous test's
    /// data. So each session throws its first launch away. The simulator-wide SLOT17_NO_AUDIO keeps it safe.
    private static var sessionWarmedUp = false

    func launch(_ arguments: [String]) {
        if !Self.warmedUpInThisProcess() {
            let first = XCUIApplication()
            first.launch()
            first.terminate()
        }
        app = XCUIApplication()
        // A Mac with no audio system (Codemagic): everything except the sound itself is still tested.
        let noAudio = ProcessInfo.processInfo.environment["NO_AUDIO"] == "1" && !arguments.contains("--no-audio")
        // --still: the moving receiver on the first pages would keep a test waiting for the screen to come to rest.
        app.launchArguments = arguments + (noAudio ? ["--no-audio"] : []) + ["--still"]
        print("LAUNCH \(app.launchArguments.filter { !$0.contains("key=") }), NO_AUDIO=\(ProcessInfo.processInfo.environment["NO_AUDIO"] ?? "unset")")
        app.launch()
    }

    private static func warmedUpInThisProcess() -> Bool {
        defer { Base.sessionWarmedUp = true }
        return Base.sessionWarmedUp
    }

    /// Saved next to the other results, so the screens themselves can be looked at.
    func shot(_ name: String) {
        guard let folder = ProcessInfo.processInfo.environment["SHOT_DIR"] else { return }
        let url = URL(fileURLWithPath: folder).appendingPathComponent(name + ".png")
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: url)
    }

    /// An element by its identifier, whatever type iOS reports it as.
    func any(_ identifier: String) -> XCUIElement {
        app.descendants(matching: .any).matching(identifier: identifier).firstMatch
    }

    /// By its English name: the tab bar is iOS's own.
    func tab(_ name: String) {
        let button = app.tabBars.buttons[name]
        XCTAssertTrue(button.waitForExistence(timeout: 10), "tab \(name)")
        button.tap()
        // On 1 January the cloud Mac stretched one tap to 6 s and it did nothing; a second one is not a fault of the app.
        for _ in 0..<2 where !button.isSelected {
            sleep(1)
            if !button.isSelected { print("SECOND TAP on tab \(name)"); button.tap() }
        }
        XCTAssertTrue(button.isSelected, "tab \(name) opened")
    }

    func waitFor(_ element: XCUIElement, label: String? = nil, contains: String? = nil, timeout: TimeInterval = 30,
                 file: StaticString = #filePath, line: UInt = #line) {
        var predicate = NSPredicate(format: "exists == true")
        if let label { predicate = NSPredicate(format: "label == %@", label) }
        if let contains { predicate = NSPredicate(format: "label CONTAINS %@", contains) }
        let done = expectation(for: predicate, evaluatedWith: element)
        let result = XCTWaiter().wait(for: [done], timeout: timeout)
        if result != .completed {
            // What was really on the screen, so one failed run says why without another run.
            shot("failure-\(line)")
            print("SCREEN AT FAILURE (line \(line), app state \(app.state.rawValue)):\n\(String(app.debugDescription.prefix(6000)))")
        }
        XCTAssertEqual(result, .completed, "waiting for \(label ?? contains ?? "element"), found: \(element.exists ? element.label : "nothing")", file: file, line: line)
    }

    /// Opens pages one after another, each by its row.
    func open(_ rows: String...) {
        for row in rows { reveal(app.buttons[row].firstMatch).tap(); usleep(700_000) }
    }

    /// The page before this one.
    func back() {
        let named = app.navigationBars.buttons["BackButton"].firstMatch
        (named.exists ? named : app.navigationBars.buttons.firstMatch).tap()
        usleep(500_000)
    }

    /// Pulls a half sheet up to its full height, so all of it can be reached.
    func growSheet() {
        let close = app.buttons["close-sheet"].firstMatch
        XCTAssertTrue(close.waitForExistence(timeout: 5), "a sheet is open")
        usleep(700_000)
        close.coordinate(withNormalizedOffset: CGVector(dx: -2, dy: 0.5))
            .press(forDuration: 0.05, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.08)))
        sleep(1)
    }

    /// Scrolls until the element can be tapped, for buttons below the fold.
    @discardableResult
    func reveal(_ element: XCUIElement, file: StaticString = #filePath, line: UInt = #line) -> XCUIElement {
        // Either direction: a screen keeps its scroll position. Asked again after a moment, because a swipe
        // keeps moving: an element can be tappable mid-scroll and gone a moment later.
        func ready() -> Bool {
            guard element.exists && element.isHittable else { return false }
            usleep(1_000_000)
            return element.exists && element.isHittable
        }
        var tries = 0
        while !ready() && tries < 12 {
            app.swipeUp(velocity: .slow)
            tries += 1
        }
        tries = 0
        while !ready() && tries < 16 {
            app.swipeDown(velocity: .slow)
            tries += 1
        }
        let found = ready()
        if !found {
            shot("failure-\(line)")
            print("SCREEN AT FAILURE (line \(line)):\n\(String(app.debugDescription.prefix(6000)))")
        }
        XCTAssertTrue(found, "could not reach \(element)", file: file, line: line)
        return element
    }
}

/// The quick run: every page as a picture, and the buttons, without the long drive test.
final class QuickDesignTests: Base {
    private static let demo = ["--fresh", "--demo", "--screenshot-values", "--no-audio"]
    /// The names in Router.pages.
    private static let pages = ["checks", "connection", "bluetooth", "pairing", "link", "network", "health", "logs", "diagnostics", "recent",
                                "help", "help-contents", "sounds", "levels", "notices", "screen", "lock", "tile-preview", "carplay",
                                "location", "demo", "about", "reinstall", "limits", "server", "language"]

    private struct Picture {
        var name: String
        /// What a launch of its own would get, such as "--page sounds --light".
        var arguments: String
        var scrolls = false
    }

    /// All in one launch: starting the app again for each picture took most of the run. See UI/Pictures.swift.
    private func pictures(_ list: [Picture], _ arguments: [String] = []) {
        let ready = XCTDarwinNotificationExpectation(notificationName: "nl.slot17.app.picture-shown.ready")
        launch(Self.demo + arguments + ["--pictures", list.map(\.arguments).joined(separator: "|")])
        XCTAssertEqual(XCTWaiter().wait(for: [ready], timeout: 30), .completed, "the app is ready for the pictures")
        sleep(1)
        for (number, picture) in list.enumerated() {
            let shown = XCTDarwinNotificationExpectation(notificationName: "nl.slot17.app.picture-shown.\(number)")
            CFNotificationCenterPostNotification(CFNotificationCenterGetDarwinNotifyCenter(),
                                                 CFNotificationName("nl.slot17.app.picture.\(number)" as CFString), nil, nil, true)
            XCTAssertEqual(XCTWaiter().wait(for: [shown], timeout: 15), .completed, picture.name)
            // A sheet opens 1.5 s later, once an earlier one has gone.
            usleep(picture.arguments.contains("--sheet") ? 3_000_000 : 1_500_000)
            shot(picture.name)
            guard picture.scrolls else { continue }
            app.swipeUp()
            sleep(1)
            shot("\(picture.name)-2")
        }
        XCTAssertEqual(app.state, .runningForeground, "the app is still there after the last picture")
    }

    func testEveryPageInTheDark() {
        pictures(Self.pages.enumerated().map { index, page in
            Picture(name: String(format: "p%02d-", index + 1) + page + "-dark", arguments: "--page \(page)", scrolls: page == "sounds")
        }, ["--dark"])
    }

    func testTheTabsAndSheetsInLight() {
        var list = [Picture(name: "t1-live-light", arguments: ""),
                    Picture(name: "t2-history-light", arguments: "--tab history"),
                    Picture(name: "t3-notes-light", arguments: "--tab history --notes"),
                    Picture(name: "t4-pi-light", arguments: "--tab pi", scrolls: true),
                    Picture(name: "t5-settings-light", arguments: "--tab settings")]
        for page in ["sounds", "levels", "health", "bluetooth", "help"] { list.append(Picture(name: "t6-\(page)-light", arguments: "--page \(page)")) }
        for sheet in ["status", "more", "colours", "add-note", "reading"] { list.append(Picture(name: "s-\(sheet)-light", arguments: "--sheet \(sheet)")) }
        pictures(list, ["--light"])
    }

    /// Long words, another alphabet, and a page that reads from the right.
    func testLanguages() {
        for code in ["de", "fi", "el", "ar", "zh-Hant"] {
            var list = [Picture(name: "l-\(code)-live", arguments: "--dark"),
                        Picture(name: "l-\(code)-sounds", arguments: "--light --page sounds")]
            if code == "ar" { list.append(Picture(name: "l-ar-pi", arguments: "--light --tab pi")) }
            if code == "fi" { list.append(Picture(name: "l-fi-settings", arguments: "--light --tab settings")) }
            // A launch for each language: bars take their direction at the start.
            pictures(list, ["--language", code, "--dark"])
        }
    }

    /// A first install: choose a language, then the welcome page. The next start asks nothing.
    func testTheFirstStart() {
        launch(["--fresh", "--first-install", "--no-audio", "--light"])
        let german = app.buttons["language-de"].firstMatch
        XCTAssertTrue(german.waitForExistence(timeout: 20), "the first page is the language")
        sleep(2)
        shot("f1-first-language")
        reveal(german).tap()
        sleep(1)
        shot("f2-german-chosen")
        reveal(app.buttons["language-en"].firstMatch).tap()
        app.buttons["language-continue"].tap()
        XCTAssertTrue(app.buttons["setup-link"].waitForExistence(timeout: 10), "then the welcome page")
        sleep(1)
        shot("f3-welcome")
        app.terminate()
        launch(["--no-audio"])
        XCTAssertTrue(app.buttons["setup-link"].waitForExistence(timeout: 20))
        XCTAssertFalse(any("first-language").exists, "asked once only")
    }

    /// Picked in Settings, the whole app changes at once and stays where it was.
    func testChangingTheLanguageInSettings() {
        launch(Self.demo + ["--page", "language"])
        reveal(app.buttons["language-fr"].firstMatch).tap()
        sleep(2)
        shot("f4-french-chosen")
        XCTAssertTrue(app.buttons["language-fr"].firstMatch.exists, "the page stays open")
        reveal(app.buttons["language-phone"].firstMatch).tap()
        XCTAssertTrue(app.tabBars.buttons["Settings"].waitForExistence(timeout: 5), "back in the phone's English")
    }

    /// Every kind of custom button answers a tap away from its words, as a finger lands. App 1.6.0 passed
    /// centre taps here, and its buttons did not answer on the operator's iPhone.
    func testButtonsAnswerAwayFromTheirWords() {
        launch(Self.demo)
        waitFor(any("headline"), contains: "Listening")
        func edgeTap(_ element: XCUIElement) {
            XCTAssertTrue(element.waitForExistence(timeout: 10), element.identifier)
            element.coordinate(withNormalizedOffset: CGVector(dx: 0.15, dy: 0.8)).tap()
        }
        edgeTap(reveal(app.buttons["mark-police"]))
        waitFor(any("last-sighting"), contains: "Police", timeout: 10)
        let mute = app.buttons["mute"]
        edgeTap(mute)
        waitFor(mute, contains: "Muted", timeout: 5)
        edgeTap(mute)
        waitFor(mute, contains: "Mute 30 s", timeout: 5)
        // The status line opens its sheet.
        edgeTap(app.buttons["headline"])
        XCTAssertTrue(app.buttons["close-sheet"].waitForExistence(timeout: 5), "the status sheet opens")
        app.buttons["close-sheet"].tap()
        sleep(1)
        // Rows open their pages.
        tab("Pi")
        edgeTap(reveal(app.buttons["connection"]))
        edgeTap(reveal(app.buttons["edit-link"]))
        XCTAssertTrue(any("link-field").waitForExistence(timeout: 5), "the link page opens")
        back()
        tab("Settings")
        edgeTap(reveal(app.buttons["page-sounds"]))
        let aircraft = reveal(any("setting-aircraft"))
        XCTAssertTrue(["1", "On"].contains(aircraft.value as? String ?? "?"), "sound for aircraft is on by default")
        back()
        edgeTap(reveal(app.buttons["page-notices"]))
        let pushover = reveal(any("setting-pushover"))
        XCTAssertFalse(pushover.isEnabled, "the Pi's Pushover cannot be switched in the demo")
        // Leaving the demo without a connection shows the welcome page.
        tab("Live")
        edgeTap(app.buttons["leave-demo"])
        XCTAssertTrue(app.buttons["try-demo"].waitForExistence(timeout: 10))
        shot("16-left-the-demo")
    }

    func testTheLockScreenTileStarts() {
        launch(Self.demo + ["--page", "lock"])
        waitFor(any("live-activity-status"), contains: "Showing", timeout: 20)
    }
}

/// The widget's real button and its real intent, run in the app. CarPlay itself cannot be tested here.
final class WidgetMarkTests: Base {
    func testAWidgetTapBecomesANote() {
        launch(["--fresh", "--demo", "--screenshot-values", "--no-audio", "--real-widget-buttons", "--page", "carplay"])
        let button = app.buttons["widget-mark-noise"]
        XCTAssertTrue(button.waitForExistence(timeout: 20))
        shot("13a-widget")
        reveal(button).tap()
        sleep(1)
        notes()
        waitFor(any("sighting-status"), contains: "demo", timeout: 10)
        shot("13b-widget-marked")
    }

    func testATapWhileTheAppWasClosedIsNotLost() {
        // Not in the demo: a real tap waits until the demo is over.
        launch(["--fresh", "--link", "http://192.0.2.1:9/?key=abcdefgh12345", "--no-audio", "--seed-pending-mark"])
        waitFor(any("headline"), timeout: 20)
        notes()
        waitFor(any("sighting-status"), timeout: 10)
        XCTAssertEqual(app.descendants(matching: .any).matching(identifier: "sighting-status").count, 1)
        // Once only: a real restart must not add it again.
        app.terminate()
        launch(["--no-audio"])
        waitFor(any("headline"), timeout: 20)
        notes()
        waitFor(any("sighting-status"), timeout: 10)
        XCTAssertEqual(app.descendants(matching: .any).matching(identifier: "sighting-status").count, 1)
    }

    private func notes() {
        tab("History")
        app.buttons["history-true"].firstMatch.tap()
    }
}

/// A look at the phone's own widget list: does Slot17 appear there, on a clean simulator? Pictures and a
/// screen dump only, without passing or failing the run, since those screens change with each iOS.
final class WidgetListLook: Base {
    func testLookForSlot17InTheWidgetList() {
        launch(["--fresh", "--demo", "--no-audio"])
        sleep(3)
        XCUIDevice.shared.press(.home)
        let home = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        sleep(2)
        home.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.55)).press(forDuration: 2)
        sleep(1)
        shot("40-home-held")
        for label in ["Edit Home Screen", "Edit"] where home.buttons[label].exists { home.buttons[label].tap(); break }
        sleep(1)
        shot("41-home-edit")
        for label in ["Add Widget", "Add Widgets"] where home.buttons[label].exists { home.buttons[label].tap(); break }
        sleep(2)
        shot("42-widget-list")
        let search = home.searchFields.firstMatch
        if search.waitForExistence(timeout: 5) {
            search.tap()
            search.typeText("Slot17")
            sleep(3)
            shot("43-widget-search")
        }
        let dump = String(home.debugDescription.prefix(12000))
        print("WIDGET LIST DUMP, Slot17 found: \(dump.contains("Slot17"))\n\(dump)")
    }
}

/// Every tab, upright and sideways, on demo data. These pictures are for a person to judge.
final class ScreenshotTests: Base {
    func testEveryScreenInBothOrientations() {
        launch(["--fresh", "--demo", "--screenshot-values"])
        waitFor(any("headline"), contains: "Listening")
        XCTAssertTrue(app.buttons["leave-demo"].exists, "the demo must always say so")
        sleep(1)
        shot("01-live-portrait")

        XCUIDevice.shared.orientation = .landscapeLeft
        sleep(3)
        shot("02-dashboard-landscape")
        XCTAssertGreaterThan(app.windows.firstMatch.frame.width, app.windows.firstMatch.frame.height)
        // A real tap where the button is, then the result, not just whether iOS calls it hittable.
        app.buttons["mark-police"].coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap()
        waitFor(any("last-sighting"), contains: "Police", timeout: 5)
        shot("02b-dashboard-marked")
        XCUIDevice.shared.orientation = .portrait
        sleep(2)

        // The button must work with iPhone's rotation lock on, where turning the phone would not.
        app.buttons["open-dashboard"].tap()
        sleep(3)
        XCTAssertGreaterThan(app.windows.firstMatch.frame.width, app.windows.firstMatch.frame.height, "dashboard button")
        app.buttons["close-dashboard"].tap()
        sleep(3)
        XCTAssertLessThan(app.windows.firstMatch.frame.width, app.windows.firstMatch.frame.height, "closing the dashboard")

        for (index, name) in ["History", "Pi", "Settings"].enumerated() {
            tab(name)
            sleep(1)
            shot("0\(index + 3)-\(name.lowercased())-portrait")
            XCUIDevice.shared.orientation = .landscapeLeft
            sleep(2)
            shot("0\(index + 3)-\(name.lowercased())-landscape")
            XCTAssertGreaterThan(app.windows.firstMatch.frame.width, app.windows.firstMatch.frame.height,
                                 "\(name) must turn sideways, also after the dashboard button was used")
            XCTAssertTrue(app.tabBars.buttons["Live"].exists, "\(name) sideways keeps the tabs")
            XCUIDevice.shared.orientation = .portrait
            sleep(2)
        }

        // The Live Activity's designs, drawn by the same views the widget extension uses.
        open("page-lock", "live-activity-preview-button")
        for part in 1...3 {
            sleep(1)
            shot("13-live-activity-\(part)")
            app.swipeUp()
        }
    }

    func testFirstRunAsksForTheLinkAndRefusesNonsense() {
        launch(["--fresh"])
        XCTAssertTrue(app.buttons["setup-link"].waitForExistence(timeout: 20))
        shot("11-first-run")
        app.buttons["setup-link"].tap()
        let field = any("link-field")
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        field.tap()
        field.typeText("not a link")
        app.buttons["save-link"].tap()
        waitFor(any("link-field-problem"), contains: "not a private link")
        shot("12-link-refused")
        XCTAssertTrue(field.exists, "the page stays open")
    }

    func testThePrivateLinkSurvivesARestart() {
        launch(["--fresh", "--link", "http://192.0.2.1:9/?key=abcdefgh12345", "--page", "link"])
        XCTAssertTrue(app.buttons["remove-link"].waitForExistence(timeout: 10))
        app.terminate()
        launch(["--page", "link"])
        XCTAssertTrue(app.buttons["remove-link"].waitForExistence(timeout: 10))
    }
}

/// The real app against the real server and publisher. See scripts/e2e_harness.py.
final class EndToEndTests: Base {
    func testTheWholeDrive() {
        // One run must show every fault, not only the first.
        continueAfterFailure = true
        launch(["--fresh", "--link", Self.liveLink])
        let headline = any("headline")

        // Connected, with the checks showing each link.
        waitFor(headline, contains: "Listening", timeout: 40)
        shot("20-e2e-live")
        tab("Pi")
        open("setup-check")
        waitFor(any("check-Pi"), contains: "Connected")
        waitFor(any("check-Receiver"), contains: "No fault")
        shot("20a-e2e-checks")
        back()

        // Real matches arrive and are sorted into urgent, chime and silent.
        tab("History")
        waitFor(any("alert-row"), timeout: 30)
        sleep(10)
        shot("21-e2e-alerts")

        // Without a position the checks on places further on could only fail. This line says the same as what is saved.
        tab("Settings")
        open("page-location")
        let recording = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS 'Recording, accurate'")).firstMatch
        XCTAssertTrue(recording.waitForExistence(timeout: 30), "the simulator gives a position")
        back()
        tab("Live")

        // A sighting travels to the Pi and comes back with what the detector did.
        app.buttons["mark-police"].tap()
        waitFor(any("last-sighting"), contains: "Police", timeout: 30)
        shot("22-e2e-sighting")
        tab("History")
        app.buttons["history-true"].firstMatch.tap()
        waitFor(any("sighting-status"), contains: "Saved with recording", timeout: 30)

        // The server's settings: its message shows on the Live screen, and the app says what it uses.
        tab("Live")
        waitFor(any("server-message"), contains: "Test settings", timeout: 30)

        // The urgent-level channel (55 dB) is marked STRONG, with the server's words, and its
        // dense bursts are labelled; the 15 and 30 dB meters are not marked strong.
        waitFor(any("meter-strong"), contains: "KRACHTIG", timeout: 30)
        waitFor(any("meter-strong"), contains: "Veel bursts", timeout: 30)
        XCTAssertEqual(app.descendants(matching: .any).matching(identifier: "meter-strong").count, 1)
        shot("22a-e2e-strong-meter")
        // The Live Activity started with the drive (in the simulator, without CarPlay).
        tab("Settings")
        open("page-lock")
        waitFor(any("live-activity-status"), contains: "Showing", timeout: 20)
        back()
        tab("Live")

        // Saw nothing, the new button, travels to the Pi like any sighting, with the phone's location.
        app.buttons["mark-noise"].tap()
        waitFor(any("last-sighting"), contains: "nothing", timeout: 30)
        shot("22b-e2e-saw-nothing")

        // Quiet mode: on for a while (the server set its level to 35 dB, so 30 dB chimes go silent), then off.
        tab("Settings")
        open("page-sounds")
        flip("setting-quiet")
        // Each tap must count, also while readings come in and the page is drawn again.
        for _ in 0..<6 { flip("setting-quiet") }
        tab("Live")
        waitFor(any("quiet-indicator"), timeout: 10)
        shot("22c-e2e-quiet-on")
        sleep(22)
        tab("Settings")
        flip("setting-quiet")
        back()
        open("page-about", "page-server")
        waitFor(any("config-status"), contains: "Server, version")
        shot("22d-e2e-server-settings")
        back()
        back()
        tab("History")
        waitFor(any("mark-summary"), timeout: 10)
        shot("22e-e2e-mark-summary")

        // A sighting with a note, from the form.
        reveal(app.buttons["add-sighting"]).tap()
        let note = any("sighting-note")
        XCTAssertTrue(note.waitForExistence(timeout: 5))
        growSheet()
        app.buttons["add-police"].firstMatch.tap()
        note.tap()
        // Return puts the keyboard away, which may cover the button.
        note.typeText("blue lights\n")
        sleep(1)
        app.buttons["save-sighting"].tap()
        let closed = expectation(for: NSPredicate(format: "exists == false"), evaluatedWith: app.buttons["save-sighting"].firstMatch)
        XCTAssertEqual(XCTWaiter().wait(for: [closed], timeout: 10), .completed, "the form closes once saved")

        // Save a recording, then the Pi's logs, from the Pi screen.
        tab("Pi")
        // Recording is off unless someone turns it on, and the button waits for that.
        reveal(any("setting-recording")).tap()
        let on = expectation(for: NSPredicate(format: "enabled == true"), evaluatedWith: app.buttons["save-recording"].firstMatch)
        XCTAssertEqual(XCTWaiter().wait(for: [on], timeout: 30), .completed, "the Pi turned recording on")
        reveal(app.buttons["save-recording"]).tap()
        shot("23-e2e-pi")
        open("logs")
        reveal(app.buttons["collect-pi-logs"]).tap()
        waitFor(any("status-logs"), contains: "Saved as pi-", timeout: 40)

        // The app's own log goes to the server, and both can be read back.
        reveal(app.buttons["send-drive-data"]).tap()
        waitFor(any("drive-upload-status"), contains: "Sent as app-", timeout: 30)
        reveal(app.buttons["send-app-log"]).tap()
        waitFor(any("log-upload-status"), contains: "Saved as app-", timeout: 30)
        shot("24-e2e-log-sent")
        // Exactly this file: the drive data is listed as one from the app too.
        let saved = any("log-upload-status").label
        let name = saved.components(separatedBy: .whitespaces).first { $0.hasPrefix("app-") } ?? "?"
        reveal(app.buttons["refresh-server-logs"]).tap()
        let row = app.buttons["server-log:" + name].firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: 15), "the log just sent is listed: \(name) from \(saved)")
        reveal(row)
        shot("25-e2e-server-logs")
        row.tap()
        waitFor(any("server-log-text"), contains: "App version", timeout: 20)
        shot("26-e2e-log-text")
        back()
        back()

        // With the app in the background, beeps must keep coming. A simulator does not enforce
        // iPhone's background rules, so this tests the logic, not whether iPhone allows it.
        XCUIDevice.shared.press(.home)
        sleep(20)
        app.activate()
        tab("Live")
        waitFor(headline, contains: "Listening", timeout: 20)

        // The harness cuts the car off when it sees a Fire sighting: the phone must say so, and
        // warn once, then recover by itself.
        app.buttons["mark-fire"].tap()
        waitFor(headline, contains: "Connection lost", timeout: 30)
        shot("27-e2e-car-lost")
        waitFor(headline, contains: "Listening", timeout: 45)

        // Stop reaches the Pi, the phone shows it, and the harness then restarts as a power-up would.
        tab("Pi")
        let stop = reveal(app.buttons["stop-detector"])
        stop.tap()
        cancel(thenNothingSent: "stops")
        reveal(stop).tap()
        confirm("Stop the detector")
        tab("Live")
        waitFor(headline, contains: "Detector stopped", timeout: 30)
        shot("28-e2e-stopped")
        waitFor(headline, contains: "Listening", timeout: 45)

        // Power off needs a confirmation: cancelling must send nothing.
        tab("Pi")
        let power = reveal(app.buttons["power-off"])
        power.tap()
        shot("29-e2e-power-off-confirm")
        cancel(thenNothingSent: "poweroffs")
        reveal(power).tap()
        confirm("Power off")
        waitFor(any("status-poweroff"), contains: "Powering off", timeout: 30)
        shot("30-e2e-powering-off")
        tab("Live")
        waitFor(headline, contains: "The Pi is switched off", timeout: 30)
    }

    /// The question's own button, never the one on the page that opened it, which may have the same words.
    private func confirm(_ title: String, file: StaticString = #filePath, line: UInt = #line) {
        let button = app.alerts.buttons[title].firstMatch
        XCTAssertTrue(button.waitForExistence(timeout: 5), "the question with \(title)", file: file, line: line)
        button.tap()
    }

    /// "Cancel", and then the pretend car must not have got anything.
    private func cancel(thenNothingSent what: String, file: StaticString = #filePath, line: UInt = #line) {
        confirm("Cancel", file: file, line: line)
        sleep(4)
        guard let folder = ProcessInfo.processInfo.environment["SHOT_DIR"] else { return }
        let url = URL(fileURLWithPath: folder).deletingLastPathComponent().appendingPathComponent("e2e/e2e-report.json")
        let report = (try? JSONSerialization.jsonObject(with: Data(contentsOf: url))) as? [String: Any]
        XCTAssertEqual(report?[what] as? Int, 0, "cancelled: \(what) in \(url.path)", file: file, line: line)
    }
}
