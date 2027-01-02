import Foundation

/// The app's words in the reader's language. The English text itself is the key, so a missing translation shows
/// English and never an empty label. The tables are `shared/i18n/<code>.json`, the same files for both apps.
///
/// Only what is shown is translated. The app's log, stored alerts, drive data and support packages stay English, so
/// whoever helps can read them; `trText` translates such a stored text at the moment it is shown.
enum I18n {
    struct Language: Decodable, Equatable, Identifiable {
        var code: String
        var name: String
        var hello: String
        var rtl: Bool?
        var id: String { code }
        var isRTL: Bool { rtl ?? false }
    }

    static let english = "en"

    private static let lock = NSLock()
    private static var current = english
    private static var table: [String: String] = [:]

    static var code: String { lock.lock(); defer { lock.unlock() }; return current }

    static func use(_ code: String, table: [String: String]) {
        lock.lock(); defer { lock.unlock() }
        self.table = table
        current = code
    }

    static func translate(_ text: String) -> String? {
        lock.lock(); defer { lock.unlock() }
        guard let found = table[text], !found.isEmpty else { return nil }
        return found
    }

    /// The decimal mark is a point in these languages; everywhere else in the list it is a comma.
    private static let pointLanguages: Set<String> = ["en", "he", "zh-Hant", "ar"]
    static func number(_ text: String) -> String {
        pointLanguages.contains(code) ? text : text.replacingOccurrences(of: ".", with: ",")
    }

    /// The first language of the phone's own list that the app has, or English.
    static func match(_ preferred: [String], _ available: [String]) -> String {
        for tag in preferred { if let found = candidate(tag, available) { return found } }
        return english
    }

    private static func candidate(_ tag: String, _ available: [String]) -> String? {
        let parts = tag.replacingOccurrences(of: "_", with: "-").split(separator: "-").map { $0.lowercased() }
        guard var language = parts.first else { return nil }
        switch language {
        case "iw": language = "he"
        case "in": language = "id"
        case "no", "nn": language = "nb"
        case "mo": language = "ro"
        case "sh", "bs", "cnr": language = "sr"
        default: break
        }
        let rest = parts.dropFirst()
        switch language {
        case "pt": language = "pt-PT"
        case "sr": language = "sr-Latn"
        case "zh":
            // Simplified Chinese is another script; English is the safer choice there.
            guard !rest.contains("hans"), rest.contains(where: { ["hant", "tw", "hk", "mo"].contains($0) }) else { return nil }
            language = "zh-Hant"
        default: break
        }
        return available.first { $0.lowercased() == language.lowercased() }
    }

    static func fill(_ text: String, _ value: (String) -> String?) -> String {
        guard text.contains("{") else { return text }
        var out = "", rest = Substring(text)
        while let open = rest.firstIndex(of: "{"), let close = rest[open...].firstIndex(of: "}") {
            let name = String(rest[rest.index(after: open)..<close])
            out += rest[..<open]
            out += value(name) ?? "{\(name)}"
            rest = rest[rest.index(after: close)...]
        }
        return out + rest
    }
}

/// Marks an English text for translation where it is only stored; `trText` shows it.
func k(_ english: String) -> String { english }

/// An English text of this app in the chosen language, with its `{name}` places filled in.
func tr(_ english: String, _ values: [String: Any] = [:]) -> String {
    let text = I18n.translate(english) ?? english
    return values.isEmpty ? text : I18n.fill(text) { name in values[name].map { "\($0)" } }
}

/// A text that was stored or received in English. A text with numbers is found by its pattern:
/// "waiting 12 s" by the key "waiting {0} s". An unknown text is shown as it came.
func trText(_ english: String) -> String {
    if let found = I18n.translate(english) { return found }
    var numbers: [String] = [], pattern = ""
    let characters = Array(english)
    func digit(_ i: Int) -> Bool { i < characters.count && characters[i].isASCII && characters[i].isNumber }
    var i = 0
    while i < characters.count {
        guard digit(i) else { pattern.append(characters[i]); i += 1; continue }
        var end = i
        while digit(end) { end += 1 }
        if end < characters.count, characters[end] == ".", digit(end + 1) {
            end += 1
            while digit(end) { end += 1 }
        }
        pattern += "{\(numbers.count)}"
        numbers.append(String(characters[i..<end]))
        i = end
    }
    guard !numbers.isEmpty, let found = I18n.translate(pattern) else { return english }
    return I18n.fill(found) { name in
        guard let n = Int(name), numbers.indices.contains(n) else { return nil }
        return I18n.number(numbers[n])
    }
}
