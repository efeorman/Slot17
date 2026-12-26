import UIKit
import XCTest

final class LiveTileBuilderTests: XCTestCase {
    private let now = Date(timeIntervalSince1970: 1_800_000_000)

    private func input(linkLost: Bool = false, running: Bool = true, quiet: Bool = false,
                       db: Double? = nil, age: Double = 2, frequent: Bool = false,
                       alert: AlertRecord? = nil, settings: AlertSettings = AlertSettings(),
                       at: Date? = nil) -> LiveTileBuilder.Input {
        let top = db.map { MeterRow(ch: 154, freqMHz: 383.86, strength: $0, age: age, hits60: 4, approxTime: false, frequent: frequent) }
        return .init(linkLost: linkLost, detectorRunning: running, receiverQuiet: quiet, top: top, lastAlert: alert,
                     settings: settings, style: DisplayStyle(), demo: false, now: at ?? now)
    }

    private func alert(_ sound: SoundKind?, secondsAgo: Double) -> AlertRecord {
        AlertRecord(id: "a", at: now.addingTimeInterval(-secondsAgo), channel: 101, strength: 54.6, age: 1,
                    sound: sound, reason: "")
    }

    func testCallRisingAndOtherChannelsReachTheTile() {
        var i = input(db: 30)
        i.top?.call = true
        i.top?.rising = true
        i.othersActive = 2
        let state = LiveTileBuilder.make(i)
        XCTAssertEqual(state.call, true)
        XCTAssertEqual(state.rising, true)
        XCTAssertEqual(state.others, 2)
        let plain = LiveTileBuilder.make(input(db: 30))
        XCTAssertNil(plain.call)
        XCTAssertNil(plain.others)
        XCTAssertFalse(LiveTilePolicy.isUrgent(plain, state), "a call starting can wait: updates run out on a long drive")
    }

    func testAQuietTileKeepsTheLastChannelHeard() {
        let heard = LiveTileBuilder.make(input(db: 30, age: 2))
        var quiet = input()
        quiet.previous = heard
        let listening = LiveTileBuilder.make(quiet)
        XCTAssertEqual(listening.phase, .listening)
        XCTAssertEqual(listening.lastHeard?.channel, 154)
        XCTAssertEqual(listening.lastHeard?.at, heard.heardAt)
        var later = input(at: now.addingTimeInterval(60))
        later.previous = listening
        XCTAssertEqual(LiveTileBuilder.make(later).lastHeard, listening.lastHeard, "carried on while quiet")
        var muchLater = input(at: now.addingTimeInterval(31 * 60))
        muchLater.previous = listening
        XCTAssertNil(LiveTileBuilder.make(muchLater).lastHeard)
    }

    func testLateCarDataIsSaidAndSentAtOnce() {
        var i = input(db: 30)
        i.carAge = 1
        let fresh = LiveTileBuilder.make(i)
        XCTAssertNil(fresh.slow)
        i.carAge = 3
        XCTAssertNil(LiveTileBuilder.make(i).slow, "a 2 s keepalive plus transit is normal")
        i.carAge = 6
        let late = LiveTileBuilder.make(i)
        XCTAssertEqual(late.slow, true)
        XCTAssertTrue(LiveTilePolicy.isUrgent(fresh, late))
        i.previous = late
        i.carAge = 4
        XCTAssertEqual(LiveTileBuilder.make(i).slow, true, "stays late until clearly fresh again")
        i.carAge = 3
        XCTAssertNil(LiveTileBuilder.make(i).slow)
    }

    func testAMarkNamesTheChannelHeardNearItAndKeepsIt() {
        var i = input(db: 30, age: 12)
        i.lastMark = Sighting(id: "m", label: .police, note: "", seenAt: now, phase: .saved, detail: "",
                              isRecordingRequest: false, place: nil)
        let first = LiveTileBuilder.make(i)
        XCTAssertEqual(first.mark?.context, "L154 12 s before")
        var next = input(db: 40, age: 0, at: now.addingTimeInterval(5))
        next.top?.ch = 60
        next.lastMark = i.lastMark
        next.previous = first
        XCTAssertEqual(LiveTileBuilder.make(next).mark?.context, "L154 12 s before", "a later burst does not change it")
    }

    func testALouderColourGoesAtOnceAQuieterOneWaits() {
        var weak = LiveTileBuilder.make(input(db: 30))
        weak.tone = .silent
        var louder = weak
        louder.tone = .chime
        XCTAssertTrue(LiveTilePolicy.isUrgent(weak, louder))
        XCTAssertFalse(LiveTilePolicy.isUrgent(louder, weak))
        var weakest = weak
        weakest.tone = .weak
        XCTAssertFalse(LiveTilePolicy.isUrgent(weakest, weak), "yellow makes no sound and can wait")
        var strong = weak
        strong.tone = .strong
        XCTAssertTrue(LiveTilePolicy.isUrgent(louder, strong))
        XCTAssertFalse(LiveTilePolicy.isUrgent(strong, louder), "STRONG going off waits")
    }

    func testTheBellMeansASoundPlayedForThisSignal() {
        func at(_ db: Double, alertCh: Int, secondsAgo: Double, burst: String) -> LiveTileState {
            var i = input(db: db, age: secondsAgo)
            i.topBurstID = burst
            i.lastAlert = AlertRecord(id: "s/beeped", at: now.addingTimeInterval(-secondsAgo), channel: alertCh, strength: 41,
                                      age: 0, sound: .chime, reason: "")
            if burst != "s/beeped" { i.topHeardAt = now.addingTimeInterval(-1) }
            return LiveTileBuilder.make(i)
        }
        XCTAssertEqual(at(41, alertCh: 154, secondsAgo: 2, burst: "s/beeped").actionSymbol, "bell.fill")
        XCTAssertEqual(at(41, alertCh: 154, secondsAgo: 30, burst: "s/beeped").actionSymbol, "bell.fill", "still the burst that beeped")
        XCTAssertEqual(at(41, alertCh: 154, secondsAgo: 30, burst: "s/next").actionSymbol, "speaker.slash.fill",
                       "red, but kept silent by the gap on its channel")
        XCTAssertEqual(at(41, alertCh: 60, secondsAgo: 2, burst: "s/next").actionSymbol, "speaker.slash.fill", "another channel beeped")
    }

    func testSoftwareNewsIsShownOnceAlsoAcrossLaunches() {
        let suite = "slot17.tests.softwareNoteSeen"
        let store = UserDefaults(suiteName: suite)!
        store.removePersistentDomain(forName: suite)
        let start = Date(timeIntervalSince1970: 1_800_000_000)
        XCTAssertEqual(SoftwareNoteSeen(store: store).shownAgo("installed 54 ", now: start), 0)
        XCTAssertEqual(SoftwareNoteSeen(store: store).shownAgo("installed 54 ", now: start.addingTimeInterval(400)), 400,
                       "a new launch knows it was shown 400 s ago, past its 300 s")
        XCTAssertEqual(SoftwareNoteSeen(store: store).shownAgo("installed 56 ", now: start.addingTimeInterval(500)), 0,
                       "the next update is news again")
        XCTAssertEqual(SoftwareNoteSeen(store: store).shownAgo("installed 56 ", now: start.addingTimeInterval(450)), 0,
                       "a clock set back never makes it negative")
        store.removePersistentDomain(forName: suite)
    }

    func testSoftwareNewsIsShownBrieflyAndNeverInsteadOfAFreshBeep() {
        let installed = SoftwareNote.make(UpdateState(state: "installed", commit: "a46b01c9d8e7", seq: 4, detail: ""))
        XCTAssertEqual(installed?.software, .init(text: "Updated to a46b01c", problem: false))
        XCTAssertEqual(SoftwareNote.make(UpdateState(state: "rejected", commit: "a46b01c", seq: 4, detail: "x"))?.software.problem, true)
        XCTAssertEqual(SoftwareNote.make(UpdateState(state: "staged", commit: nil, seq: nil, detail: nil))?.software.problem, false)
        XCTAssertNil(SoftwareNote.make(UpdateState(state: "current", commit: "a46b01c", seq: 4, detail: "")))
        XCTAssertNil(SoftwareNote.make(UpdateState(state: "off", commit: nil, seq: nil, detail: nil)))
        XCTAssertNil(SoftwareNote.make(nil))

        var i = input()
        i.software = installed?.software
        XCTAssertEqual(LiveTileBuilder.make(i).software?.text, "Updated to a46b01c")
        i.lastAlert = alert(.chime, secondsAgo: 20)
        XCTAssertNil(LiveTileBuilder.make(i).software, "a beep 20 s ago keeps its line")
        i.lastAlert = alert(.chime, secondsAgo: 90)
        XCTAssertNotNil(LiveTileBuilder.make(i).software)

        var plain = LiveTileBuilder.make(input())
        var withNews = plain
        withNews.software = installed?.software
        XCTAssertTrue(LiveTilePolicy.isUrgent(plain, withNews), "news is sent at once")
        plain.software = installed?.software
        XCTAssertFalse(LiveTilePolicy.isUrgent(plain, withNews))
    }

    func testAnOlderPublisherWithoutUpdateStateStillDecodes() throws {
        let json = #"{"snapshot_age_s":0.1,"detector":{"state":"running"},"channels":[],"matches":[]}"#
        XCTAssertNil(try JSONDecoder().decode(PiState.self, from: Data(json.utf8)).update)
        let newer = #"{"snapshot_age_s":0.1,"detector":{"state":"running"},"channels":[],"matches":[],"update":{"state":"installed","commit":"a46b01c","seq":4,"detail":""}}"#
        XCTAssertEqual(try JSONDecoder().decode(PiState.self, from: Data(newer.utf8)).update,
                       UpdateState(state: "installed", commit: "a46b01c", seq: 4, detail: ""))
    }

    func testThePisOwnQuietLimitIsUsedWhenItSendsOne() throws {
        var settings = AlertSettings()
        settings.receiverQuietWindows = 40
        let old = try JSONDecoder().decode(DetectorState.self, from: Data(#"{"state":"running","quiet_windows":50}"#.utf8))
        XCTAssertEqual(StatusBuilder.quietLimit(old, settings), 40, "an older detector: the setting")
        let short = try JSONDecoder().decode(DetectorState.self, from: Data(#"{"state":"running","quiet_windows":50,"quiet_alarm_windows":120}"#.utf8))
        XCTAssertEqual(StatusBuilder.quietLimit(short, settings), 120, "0.5 s windows: 120 of them make a minute")
        XCTAssertEqual(StatusBuilder.quietLimit(nil, settings), 40)
    }

    func testTheNoiseFloorIsShownAgainstTheReceiverAlone() throws {
        XCTAssertEqual(Format.floor(85.2, quiet: 81.7), "85.2 dB, 3.5 above the receiver alone")
        XCTAssertEqual(Format.floor(81.0, quiet: 81.7), "81.0 dB, 0.0 above the receiver alone")
        XCTAssertEqual(Format.floor(85.2, quiet: nil), "85.2 dB")
        let detector = try JSONDecoder().decode(DetectorState.self, from: Data(#"{"state":"running","floor_db":85.2,"whole_band_windows":7,"windows":300}"#.utf8))
        XCTAssertEqual(detector.floorDB, 85.2)
        XCTAssertEqual(detector.wholeBandWindows, 7)
        var display = RemoteConfig.Display()
        display.floorQuietDB = 81.7
        XCTAssertTrue(display.problems.isEmpty)
        var style = DisplayStyle()
        XCTAssertNil(style.floorQuiet)
        style.apply(display)
        XCTAssertEqual(style.floorQuiet, 81.7)
    }

    func testInterferenceIsCountedOverAboutTheLastMinute() {
        var meter = InterferenceMeter()
        XCTAssertNil(meter.percent)
        meter.add(at: 0, windows: 100, wide: 10)
        meter.add(at: 5, windows: 110, wide: 12)
        XCTAssertNil(meter.percent, "too few windows yet")
        meter.add(at: 30, windows: 160, wide: 16)
        XCTAssertEqual(meter.percent ?? -1, 10, accuracy: 0.01)
        meter.add(at: 70, windows: 240, wide: 16)
        meter.add(at: 100, windows: 300, wide: 16)
        XCTAssertEqual(meter.percent ?? -1, 0, accuracy: 0.01, "the bursts of more than a minute ago no longer count")
        meter.add(at: 105, windows: 4, wide: 0)
        XCTAssertNil(meter.percent, "a new session starts again")
    }

    func testTheMostImportantProblemWins() {
        XCTAssertEqual(LiveTileBuilder.make(input(linkLost: true, running: false, quiet: true, db: 55)).phase, .linkLost)
        XCTAssertEqual(LiveTileBuilder.make(input(running: false, quiet: true, db: 55)).phase, .stopped)
        XCTAssertEqual(LiveTileBuilder.make(input(quiet: true, db: 55)).phase, .receiverQuiet)
        XCTAssertEqual(LiveTileBuilder.make(input()).phase, .listening)
        XCTAssertEqual(LiveTileBuilder.make(input(db: 30)).phase, .signal)
    }

    func testToneAndLevelMeanWhatTheMetersMean() {
        // Written for a chime from 22 dB; the default is 35 since 27 November 2026, as the server's.
        var from22 = AlertSettings()
        from22.red = 22
        let cases: [(Double, LiveTileState.Tone, Int)] = [(55, .strong, 10), (30, .chime, 6), (15, .silent, 3), (9, .weak, 1)]
        XCTAssertEqual(LiveTileBuilder.make(input(db: 30)).tone, .silent, "30 dB is below the default 35")
        for (db, tone, level) in cases {
            let s = LiveTileBuilder.make(input(db: db, settings: from22))
            XCTAssertEqual(s.tone, tone, "\(db) dB")
            XCTAssertEqual(s.level, level, "\(db) dB")
            XCTAssertEqual(s.strength, Int(db))
            XCTAssertEqual(s.channel, 154)
        }
        var quiet = AlertSettings()
        quiet.quiet = true
        XCTAssertEqual(LiveTileBuilder.make(input(db: 25, settings: quiet)).tone, .silent, "Quiet mode: 25 dB does not chime")
    }

    func testTheSameBurstKeepsTheSameTimeSoNothingIsResent() {
        let first = LiveTileBuilder.make(input(db: 30, age: 2.2))
        let later = LiveTileBuilder.make(input(db: 30, age: 5.2, at: now.addingTimeInterval(3)))
        XCTAssertEqual(first.heardAt, later.heardAt)
        XCTAssertEqual(first, later, "time passing alone changes nothing; the tile's clock counts by itself")
    }

    func testClockJitterAroundASecondBoundaryKeepsTheShownTime() {
        var i = input(db: 30, age: 2)
        i.topHeardAt = now.addingTimeInterval(-2.49)
        let first = LiveTileBuilder.make(i)
        i.topHeardAt = now.addingTimeInterval(-2.51)
        i.previous = first
        XCTAssertEqual(LiveTileBuilder.make(i).heardAt, first.heardAt, "the same burst, a hair later: no update")
        i.topHeardAt = now.addingTimeInterval(-0.2)
        XCTAssertNotEqual(LiveTileBuilder.make(i).heardAt, first.heardAt, "a new burst seconds later does move it")
    }

    func testANewBurstASecondLaterGetsItsOwnTime() {
        var i = input(db: 30, age: 2)
        i.topHeardAt = now.addingTimeInterval(-1)
        i.topBurstID = "s/w1-ch154"
        let first = LiveTileBuilder.make(i)
        i.previous = first
        i.topHeardAt = now.addingTimeInterval(-1.4)
        XCTAssertEqual(LiveTileBuilder.make(i).heardAt, first.heardAt, "same burst id: jitter ignored")
        i.topHeardAt = now.addingTimeInterval(0.2)
        i.topBurstID = "s/w2-ch154"
        XCTAssertNotEqual(LiveTileBuilder.make(i).heardAt, first.heardAt, "another burst id: its own time")
    }

    func testAMarkShowsBrieflyAndRecordingRequestsAreNotPassedIn() {
        func sighting(_ secondsAgo: Double) -> Sighting {
            Sighting(id: "s", label: .nothing, note: "", seenAt: now.addingTimeInterval(-secondsAgo), phase: .sending,
                     detail: "", isRecordingRequest: false, place: nil)
        }
        var i = input()
        i.lastMark = sighting(5)
        XCTAssertEqual(LiveTileBuilder.make(i).mark?.title, "Saw nothing")
        i.lastMark = sighting(31)
        XCTAssertNil(LiveTileBuilder.make(i).mark)
    }

    func testOnlyRecentSoundsAreShownAsTheLastBeep() {
        XCTAssertEqual(LiveTileBuilder.make(input(alert: alert(.urgent, secondsAgo: 30))).lastAlert?.urgent, true)
        XCTAssertEqual(LiveTileBuilder.make(input(alert: alert(.urgent, secondsAgo: 30))).lastAlert?.strength, 55)
        XCTAssertEqual(LiveTileBuilder.make(input(alert: alert(.chime, secondsAgo: 30))).lastAlert?.urgent, false)
        XCTAssertNil(LiveTileBuilder.make(input(alert: alert(.urgent, secondsAgo: 16 * 60))).lastAlert)
        XCTAssertNil(LiveTileBuilder.make(input(alert: alert(nil, secondsAgo: 5))).lastAlert, "a silent match is no beep")
        XCTAssertNil(LiveTileBuilder.make(input(alert: alert(.warning, secondsAgo: 5))).lastAlert)
    }

    func testAnIdleRadioIsShownInItsOwnColourAndNeverAsABeep() {
        var i = input(db: 55)
        i.top?.standby = true
        i.top?.radios = 2
        i.top?.trend = "rising"
        let state = LiveTileBuilder.make(i)
        XCTAssertEqual(state.standby, true)
        XCTAssertEqual(state.radios, 2)
        XCTAssertEqual(state.rising, true)
        XCTAssertEqual(state.tone, .silent, "no sound, so neither the red of a beep nor STRONG")
        XCTAssertEqual(state.actionSymbol, "antenna.radiowaves.left.and.right")
        i.top?.radios = 1
        i.top?.trend = "falling"
        let one = LiveTileBuilder.make(i)
        XCTAssertNil(one.radios, "one radio needs no count")
        XCTAssertNil(one.rising)
        XCTAssertNil(LiveTileBuilder.make(input(db: 55)).standby)
    }

    func testTheStateStaysFarBelowTheFourKilobyteLimit() throws {
        var s = LiveTileBuilder.make(input(db: 55, frequent: true, alert: alert(.urgent, secondsAgo: 3)))
        s.badge = String(repeating: "W", count: 10)
        let size = try JSONEncoder().encode(s).count + JSONEncoder().encode(SlotActivityAttributes(startedAt: now)).count
        XCTAssertLessThan(size, 1024, "Apple allows 4 KB for attributes and state together")
    }
}

final class LiveTileIconTests: XCTestCase {
    /// A misspelt or too-new symbol draws nothing and raises no error, so check each one exists.
    func testEveryIconExistsOnTheOldestSupportedSystem() {
        var state = LiveTileState.placeholder
        state.beeped = true
        var names = ["clock", "bell.fill", "waveform", "clock.badge.exclamationmark"]
        for phase in [LiveTileState.Phase.listening, .linkLost, .stopped, .receiverQuiet, .ended] {
            state.phase = phase
            names.append(state.actionSymbol)
        }
        state.phase = .signal
        for tone in [LiveTileState.Tone.none, .weak, .silent, .chime, .strong] {
            state.tone = tone
            names.append(state.actionSymbol)
        }
        for name in names {
            XCTAssertNotNil(UIImage(systemName: name), name)
        }
    }

    func testEachActionHasItsOwnIcon() {
        var state = LiveTileState.placeholder
        state.phase = .signal
        state.beeped = true
        let icons = [LiveTileState.Tone.weak, .silent, .chime, .strong].map { tone -> String in
            state.tone = tone
            return state.actionSymbol
        }
        XCTAssertEqual(Set(icons).count, 4)
    }
}

final class LiveTilePolicyTests: XCTestCase {
    private func state(_ phase: LiveTileState.Phase = .signal, db: Int? = 30, tone: LiveTileState.Tone = .chime,
                       alertAt: Double? = nil) -> LiveTileState {
        var s = LiveTileState.placeholder
        s.phase = phase
        s.channel = 102
        s.strength = db
        s.tone = tone
        s.lastAlert = alertAt.map { .init(urgent: false, channel: 102, strength: 30, at: Date(timeIntervalSince1970: $0)) }
        return s
    }

    func testTheFirstStateIsSentAtOnce() {
        XCTAssertTrue(LiveTilePolicy().shouldSend(state(), now: 0))
    }

    /// 24 December 2026: "Urgent L119" stood on the tile for 20 s for a beep that was never heard.
    func testABeepTakenBackIsCorrectedAtOnceButAnExpiredOneWaits() {
        var p = LiveTilePolicy()
        let now = Date().timeIntervalSince1970
        p.didSend(state(alertAt: now - 2), now: 100)
        XCTAssertTrue(p.shouldSend(state(), now: 101))
        XCTAssertTrue(p.shouldSend(state(alertAt: now - 90), now: 101), "back to the beep before it")
        p.didSend(state(alertAt: now - 900), now: 200)
        XCTAssertFalse(p.shouldSend(state(), now: 201), "it only grew too old to show")
    }

    func testNothingNewMeansOnlyAKeepAlive() {
        var p = LiveTilePolicy()
        p.didSend(state(), now: 100)
        XCTAssertFalse(p.shouldSend(state(), now: 101))
        XCTAssertFalse(p.shouldSend(state(), now: 159))
        XCTAssertTrue(p.shouldSend(state(), now: 160), "moves the stale date on")
    }

    func testOrdinaryChangesWaitTwentySeconds() {
        var p = LiveTilePolicy()
        p.didSend(state(db: 30), now: 100)
        XCTAssertFalse(p.shouldSend(state(db: 33), now: 119.9))
        XCTAssertTrue(p.shouldSend(state(db: 33), now: 120))
    }

    func testADbOrTwoWaitsForTheKeepAlive() {
        var p = LiveTilePolicy()
        p.didSend(state(db: 30), now: 100)
        XCTAssertFalse(p.shouldSend(state(db: 32), now: 130), "nobody reads 2 dB while driving")
        XCTAssertTrue(p.shouldSend(state(db: 32), now: 160))
    }

    func testANewerBurstOnTheSameChannelWaitsUntilTheShownOneIsFifteenSecondsOld() {
        var p = LiveTilePolicy()
        let shown = Date(timeIntervalSince1970: 1_800_000_000)
        var first = state()
        first.heardAt = shown
        p.didSend(first, now: 100)
        var newer = first
        newer.heardAt = shown.addingTimeInterval(5)
        XCTAssertFalse(p.shouldSend(newer, now: 130), "the tile's clock counts on by itself")
        newer.heardAt = shown.addingTimeInterval(16)
        XCTAssertTrue(p.shouldSend(newer, now: 120))
    }

    func testANewChannelGoesAtOnceButOneShownThisMinuteWaits() {
        var p = LiveTilePolicy()
        p.didSend(state(), now: 100)
        var other = state()
        other.channel = 60
        XCTAssertTrue(p.shouldSend(other, now: 101), "a radio new to the tile is what the driver looks for")
        p.didSend(other, now: 101)
        XCTAssertFalse(p.shouldSend(state(), now: 110), "102 was on the tile until a moment ago")
        XCTAssertTrue(p.shouldSend(state(), now: 121))
        var third = state()
        third.channel = 33
        XCTAssertTrue(p.shouldSend(third, now: 110))
        var later = LiveTilePolicy()
        later.didSend(state(), now: 100)
        later.didSend(other, now: 101)
        XCTAssertTrue(later.shouldSend(state(), now: 162), "off the tile for a minute counts as new again")
    }

    func testTheServerCanOnlyMakeTheSpacingLonger() {
        var p = LiveTilePolicy()
        p.minInterval = 3
        XCTAssertEqual(p.minInterval, 20, "3 s used up what iOS allows in half an hour")
        p.minInterval = 30
        p.didSend(state(db: 30), now: 100)
        XCTAssertFalse(p.shouldSend(state(db: 34), now: 120))
        XCTAssertTrue(p.shouldSend(state(db: 34), now: 130))
    }

    func testTheFirstSignalAProblemAndItsEndGoAtOnce() {
        XCTAssertTrue(LiveTilePolicy.isUrgent(state(.listening), state(.signal, tone: .weak)),
                      "the first radio after a quiet spell: replayed, it cost one update in 3.6 hours")
        XCTAssertFalse(LiveTilePolicy.isUrgent(state(.signal), state(.listening)))
        XCTAssertTrue(LiveTilePolicy.isUrgent(state(.signal), state(.stopped)))
        XCTAssertTrue(LiveTilePolicy.isUrgent(state(.linkLost), state(.stopped)))
        XCTAssertTrue(LiveTilePolicy.isUrgent(state(.linkLost), state(.listening)))
        XCTAssertFalse(LiveTilePolicy.isUrgent(state(alertAt: 1_800_000_000), state()), "the last beep's line running out")
    }

    func testANewSightingGoesAtOnceButItsExpiryWaits() {
        var p = LiveTilePolicy()
        var marked = state()
        marked.mark = .init(title: "Police", at: Date(timeIntervalSince1970: 1_800_000_000))
        p.didSend(state(), now: 100)
        XCTAssertTrue(p.shouldSend(marked, now: 100.1))
        p.didSend(marked, now: 100.1)
        XCTAssertFalse(p.shouldSend(state(), now: 101))
    }

    func testTheUpdateNumberIsNotAChange() {
        XCTAssertNil(state().rev, "the builder and policy never set it; only sending does")
    }

    func testWhatMattersGoesAtOnce() {
        var p = LiveTilePolicy()
        p.didSend(state(), now: 100)
        XCTAssertTrue(p.shouldSend(state(alertAt: 1_800_000_000), now: 100.1), "a new beep")
        XCTAssertTrue(p.shouldSend(state(.linkLost), now: 100.1), "the link is lost")
        XCTAssertTrue(p.shouldSend(state(db: 55, tone: .strong), now: 100.1), "STRONG")
    }

    func testTheTileSaysNotUpdatingBeforeItCouldMislead() {
        XCTAssertGreaterThan(LiveTilePolicy.staleAfter, LiveTilePolicy.keepAlive * 2,
                             "two missed keep-alives before the tile calls itself stale")
        XCTAssertLessThanOrEqual(LiveTilePolicy.staleAfter, 150)
    }
}

/// 1.13.0: a weak idle radio on the tile costs no update a beep may need.
final class WeakStandbyTileTests: XCTestCase {
    private func tile(_ ch: Int?, _ db: Int = 14, standby: Bool = false) -> LiveTileState {
        var s = LiveTileState.placeholder
        s.phase = ch == nil ? .listening : .signal
        s.channel = ch
        s.strength = ch == nil ? nil : db
        s.tone = ch == nil ? .none : .silent
        s.standby = standby ? true : nil
        return s
    }

    func testAWeakIdleRadioWaitsAMinuteAndAMatchDoesNot() {
        var p = LiveTilePolicy()
        p.didSend(tile(nil), now: 0)
        XCTAssertFalse(p.shouldSend(tile(60, standby: true), now: 59))
        XCTAssertTrue(p.shouldSend(tile(60, standby: true), now: 60))
        XCTAssertTrue(p.shouldSend(tile(61, 30, standby: true), now: 1), "a strong one at once, as before")
        p.didSend(tile(60, standby: true), now: 60)
        XCTAssertFalse(p.shouldSend(tile(nil), now: 90))
        XCTAssertTrue(p.shouldSend(tile(60, 14), now: 61), "a match on the same channel at once")
        XCTAssertTrue(p.shouldSend(tile(70, 12), now: 61))
    }
}

/// The same cases as MetersTest.kt and test_display_browser.py.
final class HoldBeepTests: XCTestCase {
    private let now = Date(timeIntervalSince1970: 1_800_000_000)

    private func row(_ ch: Int, _ db: Double?, age: Double = 1) -> MeterRow {
        MeterRow(ch: ch, freqMHz: 384, strength: db, age: age, hits60: 3, approxTime: false)
    }

    private func beep(_ ch: Int = 183, _ db: Double = 55, secondsAgo: Double = 4, sound: SoundKind? = .urgent) -> AlertRecord {
        AlertRecord(id: "a", at: now.addingTimeInterval(-secondsAgo), channel: ch, strength: db, age: 0.5, sound: sound, reason: "")
    }

    func testTheBeepsReadingStaysWhenAWeakerBurstFollows() {
        let rows = Meters.holdBeep([row(60, 48), row(183, 14.8)], beep(), now: now)
        XCTAssertEqual(rows.map(\.ch), [183, 60], "first, also before a channel that is louder now")
        XCTAssertEqual(rows[0].strength, 55)
        XCTAssertEqual(rows[0].age, 4.5, "the age of the burst that beeped, not of the weak one")
        XCTAssertTrue(rows[0].held)
        XCTAssertFalse(rows[1].held)
    }

    func testALouderBurstReplacesItAtOnce() {
        let rows = Meters.holdBeep([row(183, 58, age: 0)], beep(), now: now)
        XCTAssertEqual(rows[0].strength, 58)
        XCTAssertFalse(rows[0].held)
    }

    func testItEndsAfterTenSecondsAndOnlyASoundHolds() {
        let rows = [row(60, 48), row(183, 14.8)]
        XCTAssertEqual(Meters.holdBeep(rows, beep(secondsAgo: 9.9), now: now)[0].ch, 183)
        XCTAssertEqual(Meters.holdBeep(rows, beep(secondsAgo: 10), now: now), rows)
        XCTAssertEqual(Meters.holdBeep(rows, beep(secondsAgo: -5), now: now), rows, "the phone's clock was set back")
        XCTAssertEqual(Meters.holdBeep(rows, beep(sound: nil), now: now), rows, "a silent match")
        XCTAssertEqual(Meters.holdBeep(rows, beep(sound: .call), now: now), rows)
        XCTAssertEqual(Meters.holdBeep(rows, beep(99), now: now), rows, "a channel no longer in the car's data")
        XCTAssertEqual(Meters.holdBeep(rows, nil, now: now), rows)
    }
}
