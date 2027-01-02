import XCTest

/// The language tables, which language is shown, and who sees the first-start pages.
final class LanguageTests: XCTestCase {
    private let available = ["en", "nl", "de", "pt-PT", "nb", "sr-Latn", "he", "ar", "zh-Hant", "id"]

    override func tearDown() { I18n.use("en", table: [:]) }

    // MARK: Which language

    func testTheChoiceInTheAppComesFirst() {
        XCTAssertEqual(AppLanguage.resolve(choice: "de", preferred: ["nl-NL"], available: available), "de")
        XCTAssertEqual(AppLanguage.resolve(choice: nil, preferred: ["nl-NL", "en"], available: available), "nl")
        XCTAssertEqual(AppLanguage.resolve(choice: "xx", preferred: ["nl-NL"], available: available), "nl", "a language that is gone counts as no choice")
        XCTAssertEqual(AppLanguage.resolve(choice: nil, preferred: ["ja-JP"], available: available), "en")
        XCTAssertEqual(AppLanguage.resolve(choice: nil, preferred: [], available: available), "en")
    }

    func testThePhonesOwnNamesForLanguages() {
        let expected = ["pt-PT": "pt-PT", "nb-NO": "nb", "no": "nb", "sr-Latn-RS": "sr-Latn", "he-IL": "he", "iw": "he",
                        "ar-SA": "ar", "zh-Hant-TW": "zh-Hant", "id-ID": "id", "in": "id", "en-GB": "en", "de-AT": "de"]
        for (phone, ours) in expected { XCTAssertEqual(I18n.match([phone], available), ours, phone) }
    }

    func testALanguagePickedInIPhoneSettingsIsTheNewerChoice() {
        let phone = ["nl-NL"]
        XCTAssertNil(AppLanguage.settle(choice: nil, system: nil, phone: phone, available: available), "still following the phone")
        XCTAssertNil(AppLanguage.settle(choice: nil, system: ["nl-NL"], phone: phone, available: available))
        XCTAssertEqual(AppLanguage.settle(choice: "de", system: ["de"], phone: phone, available: available), "de")
        XCTAssertEqual(AppLanguage.settle(choice: "de", system: ["ar-NL"], phone: phone, available: available), "ar")
        XCTAssertEqual(AppLanguage.settle(choice: nil, system: ["de-DE"], phone: phone, available: available), "de")
        XCTAssertNil(AppLanguage.settle(choice: "de", system: nil, phone: phone, available: available), "taken away in iPhone Settings")
        XCTAssertNil(AppLanguage.settle(choice: "de", system: ["nl-NL"], phone: phone, available: available), "back to the phone's own language")
        XCTAssertEqual(AppLanguage.settle(choice: "nl", system: ["nl"], phone: phone, available: available), "nl", "chosen here, also when the phone has it")
    }

    // MARK: Texts

    func testATextWithoutATranslationStaysEnglish() {
        I18n.use("nl", table: ["Live": "Live", "Signals: {n}": "Signalen: {n}"])
        XCTAssertEqual(tr("Signals: {n}", ["n": 4]), "Signalen: 4")
        XCTAssertEqual(tr("Not in the table"), "Not in the table")
        XCTAssertEqual(trText("Live"), "Live")
    }

    func testStoredTextsAreFoundWithTheirChangingParts() {
        I18n.use("nl", table: ["Silent {0} min ago": "Stil sinds {0} min", "The Pi has not reported yet": "De Pi meldt nog niets",
                               "Not saved on the Pi: {why}": "Niet opgeslagen op de Pi: {why}", "Power": "Voeding"])
        XCTAssertEqual(Words.show("Silent 4 min ago"), "Stil sinds 4 min")
        XCTAssertEqual(Words.show("The car computer has not reported yet"), "De Pi meldt nog niets", "older texts say car computer")
        XCTAssertEqual(Words.show("Not saved on the car computer: disk full"), "Niet opgeslagen op de Pi: disk full")
        XCTAssertEqual(Words.show("Power"), "Voeding")
        XCTAssertEqual(Words.show("something new from the Pi"), "something new from the Pi")
        I18n.use("en", table: [:])
        XCTAssertEqual(Words.show("Waiting for the car computer"), "Waiting for the Pi")
    }

    func testANumberInAPatternIsANumber() {
        XCTAssertNotNil(Words.Pattern("Silent {0} s ago").match("Silent 12 s ago"))
        XCTAssertNil(Words.Pattern("Silent {0} s ago").match("Silent since then s ago"))
        XCTAssertEqual(Words.Pattern("Sent as {name}, more to come").match("Sent as app-1.log, more to come")?["name"], "app-1.log")
    }

    func testTheReasonForSilenceInShortWords() {
        XCTAssertEqual(Words.silence("15.0 dB is below the 35 dB red level"), "below your chime level")
        XCTAssertEqual(Words.silence("30.0 dB is below the 35 dB red level (Quiet mode)"), "Fewer chimes: below its level")
        XCTAssertEqual(Words.silence("muted by the speaker button"), "muted")
    }

    // MARK: The first start

    func testOnlyARealFirstInstallSeesTheWelcome() {
        XCTAssertTrue(FirstInstall.showsWelcome(.init()))
        XCTAssertFalse(FirstInstall.showsWelcome(.init(started: true)))
        XCTAssertFalse(FirstInstall.showsWelcome(.init(files: true)), "an update from before the flag has files")
        XCTAssertFalse(FirstInstall.showsWelcome(.init(defaults: true)))
        XCTAssertFalse(FirstInstall.showsWelcome(.init(secrets: true)), "a link or pairing kept from an earlier install")
        XCTAssertTrue(FirstInstall.showsWelcome(.init(waiting: true, files: true)), "closed before a language was confirmed")
        XCTAssertFalse(FirstInstall.showsWelcome(.init(updated: true)), "updated before a language was confirmed")
        XCTAssertFalse(FirstInstall.showsWelcome(.init(started: true, waiting: true)), "done is done")
    }

    // MARK: The tile

    func testAnOlderTileWithoutALanguageStillOpens() throws {
        var state = LiveTileState.placeholder
        state.lang = "zh-Hant"
        let data = try JSONEncoder().encode(state)
        XCTAssertLessThan(data.count, 4096, "ActivityKit's limit")
        var old = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
        XCTAssertEqual(old["lang"] as? String, "zh-Hant")
        old["lang"] = nil
        let decoded = try JSONDecoder().decode(LiveTileState.self, from: JSONSerialization.data(withJSONObject: old))
        XCTAssertNil(decoded.lang)
        XCTAssertEqual(decoded.badge, state.badge)
    }

    func testTheTileSpeaksTheLanguage() {
        I18n.use("nl", table: ["Listening": "Luistert", "Urgent": "Dringend", "Update problem": "Updateprobleem"])
        var state = LiveTileState.placeholder
        state.phase = .listening
        XCTAssertEqual(state.phaseTitle, "Luistert")
        XCTAssertEqual(state.badgeText, "Dringend")
        state.badge = "KRACHTIG"
        XCTAssertEqual(state.badgeText, "KRACHTIG", "the server's own word stays")
        XCTAssertEqual(LiveTileState.Software(text: "Update problem", problem: true).shown, "Updateprobleem")
        XCTAssertEqual(LiveTileState.Software(text: "Updated to a46b01c", problem: false).shown, "Updated to a46b01c")
    }

    #if !os(Windows)
    // MARK: The files in the app

    func testEveryLanguageFileIsInTheBundle() {
        let bundle = Bundle(for: LanguageTests.self)
        let languages = AppLanguage.languages(bundle)
        XCTAssertEqual(languages.count, 31)
        XCTAssertEqual(languages.first?.code, "en")
        for language in languages where language.code != "en" {
            XCTAssertNotNil(AppLanguage.file(language.code, in: bundle), language.code)
        }
        XCTAssertEqual(Set(languages.filter(\.isRTL).map(\.code)), ["ar", "he"])
    }
    #endif
}
