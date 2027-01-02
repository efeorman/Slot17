import Foundation

/// Which language the app shows, and where its tables are. The choice made in the app comes first, then the phone's
/// own list. The widget, its controls and the Live Activity run in another process: they read the App Group, and a
/// tile also carries its language along.
enum AppLanguage {
    static let choiceKey = "slot17.language"
    static let systemKey = "AppleLanguages"
    static let folder = "i18n"

    // MARK: Tables

    static func file(_ name: String, in bundle: Bundle) -> URL? {
        bundle.url(forResource: name, withExtension: "json", subdirectory: folder)
    }

    private static let lock = NSLock()
    private static var read: [URL: [I18n.Language]] = [:]

    /// The list never changes while a process runs, and the widget asks for it with every label.
    static func languages(_ bundle: Bundle = .main) -> [I18n.Language] {
        lock.lock(); defer { lock.unlock() }
        if let known = read[bundle.bundleURL] { return known }
        let list = readLanguages(bundle)
        read[bundle.bundleURL] = list
        return list
    }

    private static func readLanguages(_ bundle: Bundle) -> [I18n.Language] {
        guard let url = file("languages", in: bundle), let data = try? Data(contentsOf: url),
              let list = try? JSONDecoder().decode([I18n.Language].self, from: data), !list.isEmpty else {
            return [I18n.Language(code: I18n.english, name: "English", hello: "Hello", rtl: nil)]
        }
        return list
    }

    static func table(_ code: String, _ bundle: Bundle = .main) -> [String: String] {
        guard code != I18n.english, let url = file(code, in: bundle), let data = try? Data(contentsOf: url) else { return [:] }
        return (try? JSONDecoder().decode([String: String].self, from: data)) ?? [:]
    }

    // MARK: The decision, without any storage, so it is tested

    /// What to show. A choice the app does not have (any more) counts as no choice.
    static func resolve(choice: String?, preferred: [String], available: [String]) -> String {
        if let choice, available.contains(choice) { return choice }
        return I18n.match(preferred, available)
    }

    /// The choice after a start. iPhone Settings has its own language per app; a language picked there after the one
    /// in the app counts as the newer choice. `system` is what iOS keeps for this app; the app writes its own choice
    /// there too, so nothing there means it was taken away in iPhone Settings: back to the phone's language.
    static func settle(choice: String?, system: [String]?, phone: [String], available: [String]) -> String? {
        guard let system, !system.isEmpty else { return nil }
        let theirs = I18n.match(system, available)
        if theirs == choice { return choice }
        // iPhone Settings says what the phone says: following the phone.
        return theirs == I18n.match(phone, available) ? nil : theirs
    }

    // MARK: This app

    static var isRTL: Bool { languages().first { $0.code == I18n.code }?.isRTL ?? false }

    static func use(_ code: String, _ bundle: Bundle = .main) {
        guard I18n.code != code else { return }
        I18n.use(code, table: table(code, bundle))
    }

    /// For the extension: the tile's own language, else the app's choice, else the phone's.
    static func useInExtension(_ tile: String? = nil) {
        if let tile, tile == I18n.code { return }
        let known = languages().map(\.code)
        let chosen = tile ?? SharedMarks.group.flatMap { UserDefaults(suiteName: $0)?.string(forKey: choiceKey) }
        use(resolve(choice: chosen, preferred: Locale.preferredLanguages, available: known))
    }
}
