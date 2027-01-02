import XCTest

/// What must never happen: demo records among the real ones, coordinates in a log, one server's drive on another, a
/// command that hangs or reaches another Pi.
final class SafetyTests: XCTestCase {
    private let t0 = Date(timeIntervalSince1970: 1_800_000_000)

    private func alert(_ id: String, _ at: TimeInterval) -> AlertRecord {
        AlertRecord(id: id, at: t0.addingTimeInterval(at), channel: 100, strength: 30, age: 1, sound: nil, reason: "", place: nil)
    }

    private func note(_ id: String, _ at: TimeInterval, _ phase: Sighting.Phase = .saved, text: String = "", detail: String = "") -> Sighting {
        Sighting(id: id, label: .police, note: text, seenAt: t0.addingTimeInterval(at), phase: phase, detail: detail, isRecordingRequest: false, place: nil)
    }

    private func part(from: TimeInterval, now: TimeInterval, link: TimeInterval = -1e6, alerts: [AlertRecord] = [], notes: [Sighting] = [],
                      track: [TrackPoint] = [], maxBytes: Int = DriveExport.maxBytes) throws -> DriveExport.Part {
        try XCTUnwrap(DriveExport.part(app: "1", from: t0.addingTimeInterval(from), now: t0.addingTimeInterval(now), linkSince: t0.addingTimeInterval(link),
                                       settings: AlertSettings(), alerts: alerts, sightings: notes, track: track, maxBytes: maxBytes))
    }

    // MARK: The demo

    func testTheRealListsComeBackAfterAFullDemo() {
        let real = (0..<1000).map { alert("a\($0)", Double($0)) }
        var records = DriveRecords(alerts: real, sightings: [note("n", 0)])
        records.enterDemo()
        XCTAssertTrue(records.alerts.isEmpty && records.sightings.isEmpty)
        records.alerts = (0..<1000).map { alert(Demo.mark + "\($0)", Double($0)) }
        records.sightings = [note(Demo.mark + "n", 1)]
        XCTAssertEqual(records.saved.alerts, real, "a save during the demo writes the real list")
        records.enterDemo()
        records.leaveDemo()
        XCTAssertEqual(records.alerts, real)
        XCTAssertEqual(records.sightings.map(\.id), ["n"])
        records.leaveDemo()
        XCTAssertEqual(records.alerts.count, 1000)
    }

    func testDemoRecordsAnOlderVersionLeftAreDropped() throws {
        let alerts = [alert("demo/1", 1), alert("a", 2)], notes = [note("n", 1, detail: Demo.note), note("m", 2), note("demo/x", 3)]
        let records = DriveRecords(alerts: alerts, sightings: notes)
        XCTAssertEqual(records.alerts.map(\.id), ["a"])
        XCTAssertEqual(records.sightings.map(\.id), ["m"])
        let sent = try part(from: 0, now: 10, alerts: alerts, notes: notes).data
        XCTAssertEqual(sent.alerts.map(\.id), ["a"])
        XCTAssertEqual(sent.sightings.map(\.id), ["m"])
    }

    // MARK: Another private link

    func testNothingFromBeforeTheNewLinkGoesToTheNewServer() throws {
        let sent = try part(from: 0, now: 1000, link: 500, alerts: [alert("old", 400), alert("new", 600)], notes: [note("old", 499), note("new", 501)],
                            track: [TrackPoint(at: t0.addingTimeInterval(499), lat: 1, lon: 1), TrackPoint(at: t0.addingTimeInterval(700), lat: 2, lon: 2)]).data
        XCTAssertEqual(sent.alerts.map(\.id), ["new"])
        XCTAssertEqual(sent.sightings.map(\.id), ["new"])
        XCTAssertEqual(sent.track.map(\.lat), [2])
        // Without a change of link, the notes of the hour before go along again.
        XCTAssertEqual(try part(from: 500, now: 1000, notes: [note("a", 400), note("b", 600)]).data.sightings.map(\.id), ["a", "b"])
    }

    func testNotesOnTheirWayStayBehindAlsoDuringTheDemo() {
        var records = DriveRecords(sightings: [note("a", 1, .sending), note("b", 2)])
        records.enterDemo()
        records.failUnsent("Not sent: the private link changed")
        records.leaveDemo()
        XCTAssertEqual(records.sightings.map(\.phase), [.failed, .saved])
    }

    // MARK: Uploads in parts

    func testEveryPartMovesForwardAndNothingIsSkipped() throws {
        let long = String(repeating: "x", count: 400)
        let notes = (0..<300).map { note("n\($0)", Double($0 - 200), text: long) }
        let alerts = (0..<300).map { alert("a\($0)", Double($0 + 1)) }
        var from = 0.0, seenNotes: Set<String> = [], seenAlerts: [String] = [], parts = 0
        while parts < 50 {
            let p = try part(from: from, now: 1000, alerts: alerts, notes: notes, maxBytes: 20_000)
            XCTAssertLessThanOrEqual(p.body.count, 20_000)
            seenNotes.formUnion(p.data.sightings.map(\.id))
            seenAlerts += p.data.alerts.map(\.id)
            parts += 1
            let until = p.until.timeIntervalSince(t0)
            XCTAssertGreaterThan(until, from)
            from = until
            if !p.partial { break }
        }
        XCTAssertGreaterThan(parts, 1)
        XCTAssertEqual(from, 1000)
        XCTAssertEqual(seenAlerts, alerts.map(\.id), "each once, in order")
        XCTAssertTrue(notes.filter { $0.seenAt > t0 }.allSatisfy { seenNotes.contains($0.id) })
    }

    // MARK: The log

    func testNoCoordinatesLeaveWithTheLog() {
        let old = "2026-12-01T10:00:00.000Z sighting: police at lat=52.123456;lon=5.654321;kmh=77;acc_m=10\n2026-12-01T10:00:01.000Z sound played\n"
        let clean = String(decoding: LogExport.clean(Data(old.utf8)), as: UTF8.self)
        XCTAssertEqual(clean, "2026-12-01T10:00:00.000Z sighting: police place saved\n2026-12-01T10:00:01.000Z sound played\n")
        XCTAssertEqual(LogExport.withoutPlaces("a lat=-1.5;lon=-0.25 b"), "a place saved b")
        XCTAssertFalse(LogExport.withoutPlaces("lon=5.1;kmh=3").contains("5.1"))
        let cut = LogExport.clean(Data("23456;lon=5.654321\n2026-12-01T10:00:01.000Z ok\n".utf8), cut: true)
        XCTAssertEqual(String(decoding: cut, as: UTF8.self), "2026-12-01T10:00:01.000Z ok\n")
    }

    func testLinesFromBeforeTheLinkStayBehind() throws {
        let f = ISO8601DateFormatter()
        let since = try XCTUnwrap(f.date(from: "2026-12-01T10:00:01Z"))
        let log = "2026-12-01T10:00:00.900Z a\n2026-12-01T10:00:01.000Z b\n2026-12-01T10:00:02.000Z c\n"
        XCTAssertEqual(String(decoding: LogExport.clean(Data(log.utf8), since: since), as: UTF8.self),
                       "2026-12-01T10:00:01.000Z b\n2026-12-01T10:00:02.000Z c\n")
        XCTAssertEqual(LogExport.clean(Data(log.utf8), since: since.addingTimeInterval(60)).count, 0)
        XCTAssertEqual(LogExport.clean(Data(log.utf8), since: Date(timeIntervalSince1970: 0)).count, log.utf8.count)
    }

    func testErrorsInTheLogAreEnglishWithoutAddresses() {
        let error = NSError(domain: NSURLErrorDomain, code: -1001, userInfo: [NSLocalizedDescriptionKey: "Tijdslimiet http://host/?key=x"])
        XCTAssertEqual(LogError.words(error), "timed out (-1001)")
        XCTAssertEqual(LogError.words(NSError(domain: "Other", code: 7)), "Other 7")
    }

    // MARK: Commands

    func testTheSetupCheckMayTakeLonger() {
        var p = PendingCommands()
        p.sent("a", overBluetooth: true, limit: PendingCommands.limit("doctor"), now: 0)
        _ = p.due(8)
        p.sent("a", overBluetooth: false, now: 8)
        XCTAssertEqual(p.due(97.9), [], "the longer wait stays after the second route")
        XCTAssertEqual(p.due(98), [.giveUp(id: "a")])
        XCTAssertEqual(PendingCommands.limit("poweroff"), 25)
    }

    func testARequestFallsBackOnceAndThenEnds() {
        var p = PendingCommands()
        p.sent("x", overBluetooth: true, now: 0)
        XCTAssertEqual(p.due(7.9), [])
        XCTAssertEqual(p.due(8), [.fallBack(id: "x")])
        p.sent("x", overBluetooth: false, now: 8)
        XCTAssertEqual(p.due(32.9), [], "25 s from the last send")
        XCTAssertEqual(p.due(33), [.giveUp(id: "x")])
        XCTAssertEqual(p.due(100), [])
        XCTAssertFalse(p.heard("x", final: false), "a late 'waiting' does not hold the button again")
        XCTAssertTrue(p.heard("x", final: true), "how it ended still counts")
    }

    func testTheWaitCountsFromTheLastSend() {
        var p = PendingCommands()
        p.sent("x", overBluetooth: true, now: 0)
        XCTAssertTrue(p.heard("x", final: false))
        XCTAssertEqual(p.due(24.9), [], "heard of: no fallback")
        XCTAssertTrue(p.heard("x", final: false), "the same word in every frame does not prolong it")
        XCTAssertEqual(p.due(25), [.giveUp(id: "x")])
        p.sent("y", overBluetooth: false, now: 40)
        p.heard("y", final: true)
        XCTAssertTrue(p.isEmpty)
        XCTAssertFalse(p.heard("y", final: false), "the other route still says waiting: it was answered")
        XCTAssertTrue(p.heard("y", final: true))
        p.sent("package", overBluetooth: true, long: true, now: 50)
        p.heard("package", final: false)
        XCTAssertEqual(p.due(500), [], "a package takes minutes")
    }

    func testAnotherLinkForgetsEverything() {
        var p = PendingCommands()
        p.sent("stop", overBluetooth: true, now: 0)
        p.clear()
        XCTAssertEqual(p.due(8), [], "never to another server")
        XCTAssertEqual(p.due(60), [])
    }

    func testOnlyAStopAskedForIsExpected() {
        var e = ExpectedStop()
        e.asked(0)
        e.step(live: true, state: "running", reasons: [], now: 1)
        XCTAssertTrue(e.expected, "the Pi still runs for a moment")
        e.step(live: false, state: nil, reasons: [], now: 20)
        XCTAssertTrue(e.expected)
        e.failed()
        XCTAssertFalse(e.expected, "the request failed: a later stop is a fault")
        e.asked(30)
        e.step(live: true, state: "running", reasons: [], now: 91)
        XCTAssertFalse(e.expected, "it never stopped")
        e.asked(100)
        e.step(live: false, state: "stopped", reasons: ["dropped samples"], now: 101)
        XCTAssertFalse(e.expected, "the detector names another reason")
        e.step(live: false, state: "stopped", reasons: [], now: 102)
        XCTAssertTrue(e.expected)
    }

    func testAStopExplainsNoFaultWithItsOwnReason() {
        XCTAssertTrue(ExpectedStop.explains("Connection lost"))
        XCTAssertFalse(ExpectedStop.explains("Detector stopped by itself"))
        XCTAssertFalse(ExpectedStop.explains("Link not accepted"))
        var e = ExpectedStop()
        e.asked(0)
        e.step(live: false, state: nil, reasons: [], now: 30)
        XCTAssertTrue(e.expected, "switched off")
        e.step(live: true, state: "running", reasons: [], now: 300)
        XCTAssertFalse(e.expected, "it is back: a later loss is a fault")
    }

    // MARK: One session

    func testWorkOfAnEarlierSessionIsStale() {
        let session = Session()
        let before = session.token()
        XCTAssertTrue(before())
        session.change()
        XCTAssertFalse(before())
        XCTAssertTrue(session.token()())
        session.change()
        XCTAssertFalse(before(), "back in the demo or on the old link is another session")
    }

    func testASoundChangesItsOwnAlertOnly() {
        var sounds = SoundLedger()
        let a = sounds.next(), b = sounds.next()
        sounds.belongs(a, to: "bt:1")
        sounds.belongs(b, to: "2")
        sounds.renamed("bt:1", "1")
        XCTAssertEqual(sounds.take(a)?.id, "1")
        XCTAssertNil(sounds.take(a), "once")
        sounds.clear()
        XCTAssertNil(sounds.take(b), "from before the demo")
        XCTAssertGreaterThan(sounds.next(), b, "a late result never meets a new number")
    }

    func testNotesAndPlacesFromBeforeTheLinkStayOnThePhone() {
        XCTAssertFalse(LinkBoundary.allows(note("ten minutes ago", 0, .sending), since: t0.addingTimeInterval(600)))
        XCTAssertTrue(LinkBoundary.allows(note("new", 600, .sending), since: t0.addingTimeInterval(600)))
        func place(_ fix: TimeInterval, _ accuracy: Double = 10) -> Bool {
            LinkBoundary.allowsPlace(at: t0.addingTimeInterval(fix), accuracy: accuracy, now: t0.addingTimeInterval(20), since: t0.addingTimeInterval(10))
        }
        XCTAssertFalse(place(9), "fresh, but from before the link")
        XCTAssertTrue(place(10))
        XCTAssertFalse(place(15, 200))
        XCTAssertFalse(place(15, -1))
        XCTAssertFalse(LinkBoundary.allowsPlace(at: t0, accuracy: 10, now: t0.addingTimeInterval(30), since: .distantPast), "too old")
    }

    func testTheDemoLeavesNoTrack() {
        var gate = TrackGate()
        XCTAssertTrue(gate.takes(t0))
        gate.close()
        XCTAssertFalse(gate.takes(t0.addingTimeInterval(5)))
        gate.stop()
        gate.start(t0.addingTimeInterval(10))
        XCTAssertFalse(gate.takes(t0.addingTimeInterval(12)), "still in the demo")
        gate.open()
        XCTAssertFalse(gate.takes(t0.addingTimeInterval(9)), "a fix kept from during the demo")
        XCTAssertTrue(gate.takes(t0.addingTimeInterval(10)))
    }

    /// The lists and the end are taken together; encoding comes later.
    func testAnAlertDuringTheEncodingGoesWithTheNextPart() throws {
        var alerts = [alert("a", 10)]
        let taken = alerts
        alerts.append(alert("b", 20.5))
        let first = try part(from: 0, now: 20, alerts: taken)
        XCTAssertFalse(first.partial)
        XCTAssertEqual(first.data.alerts.map(\.id), ["a"])
        let next = try part(from: first.until.timeIntervalSince(t0), now: 30, alerts: alerts)
        XCTAssertEqual(next.data.alerts.map(\.id), ["b"])
    }

    func testTheRestOfALongTrackIsNotForgotten() throws {
        let track = (1...400).map { TrackPoint(at: t0.addingTimeInterval(Double($0)), lat: 1, lon: 1) }
        var from = 0.0, places = 0, parts = 0, more = true
        while more, parts < 50 {
            let p = try part(from: from, now: 1000, alerts: [alert("a", 1)], track: track, maxBytes: 9000)
            places += p.data.track.count
            parts += 1
            from = p.until.timeIntervalSince(t0)
            more = p.partial
            XCTAssertEqual(DriveExport.pending(more: more, sentUntil: p.until, alerts: [alert("a", 1)], sightings: []), more, "places alone keep it going")
        }
        XCTAssertGreaterThan(parts, 1)
        XCTAssertEqual(places, 400)
    }

    func testNoPartWhenTheClockWentBack() {
        XCTAssertNil(DriveExport.part(app: "1", from: t0, now: t0, linkSince: .distantPast, settings: AlertSettings(), alerts: [], sightings: [], track: []))
        XCTAssertNil(DriveExport.part(app: "1", from: t0, now: t0.addingTimeInterval(-60), linkSince: .distantPast, settings: AlertSettings(), alerts: [], sightings: [], track: []))
    }

    // MARK: The last round

    func testAStopDoneBeforeIsNoAnswerToANewOne() {
        var stop = StopAttempt()
        XCTAssertTrue(stop.counts(final: true, moment: 100))
        let first = stop.start()
        XCTAssertFalse(stop.counts(final: true, moment: 100.1), "the earlier one, in a frame already on its way")
        XCTAssertTrue(stop.counts(final: false, moment: 100), "still waiting to be collected: the server joins the two")
        XCTAssertTrue(stop.counts(final: false, moment: 130))
        XCTAssertTrue(stop.counts(final: true, moment: 131))
        XCTAssertNotEqual(stop.start(), first, "a late refusal of the first does not end the second")
        XCTAssertFalse(stop.counts(final: true, moment: 131))
    }

    func testThePiBackAgainIsNoLongerExpectedToBeSilent() {
        var e = ExpectedStop()
        e.asked(0)
        e.step(live: true, state: "running", reasons: [], now: 2)
        XCTAssertTrue(e.expected, "frames from before the shutdown")
        e.step(live: false, state: nil, reasons: [], now: 4)
        e.step(live: true, state: "running", reasons: [], now: 5)
        XCTAssertTrue(e.expected, "a moment without contact is not a restart")
        e.step(live: false, state: nil, reasons: [], now: 15)
        XCTAssertTrue(e.expected)
        e.step(live: true, state: "running", reasons: [], now: 40)
        XCTAssertFalse(e.expected, "within the minute, but it was away")
        e.asked(100)
        e.step(live: false, state: "stale", reasons: [], now: 110)
        XCTAssertFalse(e.expected, "the detector hangs, and the Pi says so")
        XCTAssertFalse(ExpectedStop.explains("Detector not responding"))
        e.asked(200)
        e.failed()
        e.step(live: false, state: nil, reasons: [], now: 210)
        XCTAssertFalse(e.expected, "refused after all: the next silence is a fault")
    }

    func testALogOverBluetoothEndsWithItsFile() {
        func op(_ kind: String, _ state: String, _ detail: String) -> OpStatus {
            let json = #"{"id":"x","kind":"\#(kind)","state":"\#(state)","detail":"\#(detail)"}"#
            return try! JSONDecoder().decode(OpStatus.self, from: Data(json.utf8))
        }
        XCTAssertFalse(PendingCommands.isFinal(op("logs", "done", "Sent over Bluetooth (12 KB)")))
        XCTAssertTrue(PendingCommands.isFinal(op("logs", "done", "Saved as pi-1.log")))
        XCTAssertTrue(PendingCommands.isFinal(op("logs", "failed", "Not sent: OSError")))
        XCTAssertTrue(PendingCommands.isFinal(op("poweroff", "done", "")))
        var p = PendingCommands()
        p.sent("x", overBluetooth: true, limit: PendingCommands.fileWait, now: 0)
        p.heard("x", final: false)
        XCTAssertEqual(p.due(89), [])
        XCTAssertEqual(p.due(90), [.giveUp(id: "x")])
    }

    func testAPackageWithoutNewsFreesItsButton() {
        var s = Stall()
        XCTAssertFalse(s.isOver(1e9), "nothing under way")
        s.start(0)
        XCTAssertTrue(s.heard("10 of 90 MB", now: 500))
        XCTAssertFalse(s.heard("10 of 90 MB", now: 900))
        XCTAssertFalse(s.isOver(1099))
        XCTAssertTrue(s.isOver(1100))
    }

    func testAPackageWithoutThisPhonesFilesDoesNotAskForThem() {
        let fields: [String: Any] = ["choice": "drive", "phone_log": true, "places": true]
        let less = SupportWords.asking(fields, complete: false)
        XCTAssertEqual(less["phone_log"] as? Bool, false)
        XCTAssertEqual(less["places"] as? Bool, false)
        XCTAssertEqual(less["choice"] as? String, "drive")
        XCTAssertEqual(SupportWords.asking(fields, complete: true)["places"] as? Bool, true)
    }

    func testAnotherPiHoldsNotesBackButNotTheDrive() {
        let link = LinkBoundary.since, paired = LinkBoundary.pairedSince
        defer { LinkBoundary.since = link; LinkBoundary.pairedSince = paired }
        LinkBoundary.since = t0
        LinkBoundary.pairedSince = t0.addingTimeInterval(50)
        XCTAssertFalse(LinkBoundary.allows(note("for the old Pi", 40, .sending), since: LinkBoundary.notes))
        XCTAssertTrue(LinkBoundary.allows(note("for the new Pi", 60, .sending), since: LinkBoundary.notes))
        XCTAssertEqual(LinkBoundary.since.timeIntervalSince(t0), 0, accuracy: 0.001, "the same server still gets the drive")
    }

    // MARK: Levels

    func testNothingIsMediumAndUrgentAtOnce() {
        var s = AlertSettings()
        s.quiet = false
        s.yellow = 12
        s.red = 60
        s.urgentLevel = 50
        XCTAssertEqual(Meters.colour(55, s), .red)
        XCTAssertEqual(Meters.colour(49, s), .yellow)
        let odd = Meters.bands(yellow: 12, red: 60, urgent: 50)
        XCTAssertEqual(odd.yellow, 12)
        XCTAssertEqual(odd.red, 50, "no Strong band")
        let usual = Meters.bands(yellow: 12, red: 35, urgent: 50)
        XCTAssertEqual(usual.yellow, 12)
        XCTAssertEqual(usual.red, 35)
        XCTAssertEqual(Meters.bands(yellow: 55, red: 60, urgent: 50).yellow, 50, "no Medium band")
    }

    // MARK: The tile

    func testAnotherLanguageGoesToTheTileAtOnce() {
        var old = LiveTileState.placeholder, new = old
        old.lang = "nl"
        new.lang = "ar"
        XCTAssertTrue(LiveTilePolicy.isUrgent(old, new))
    }
}
