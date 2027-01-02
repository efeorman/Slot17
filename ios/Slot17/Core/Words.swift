import Foundation

/// The words the screens use, in the reader's language. The same rules and texts as Android's Words.kt.
enum Words {
    // MARK: Numbers and times

    /// A length of time, short: "4 s", "3 min", "2 h". The unit signs are the same in every language.
    static func span(_ seconds: Double) -> String {
        guard seconds.isFinite else { return "–" }
        let n = Int(max(0, seconds))
        if n < 60 { return tr("{n} s", ["n": n]) }
        if n < 3600 { return tr("{n} min", ["n": n / 60]) }
        return n < 172_800 ? tr("{n} h", ["n": n / 3600]) : tr("{n} d", ["n": n / 86_400])
    }

    static func ago(_ seconds: Double) -> String { tr("{x} ago", ["x": span(seconds)]) }

    static func number(_ value: Double, _ decimals: Int) -> String { I18n.number(String(format: "%.\(decimals)f", value)) }

    static func decibel(_ value: Double?) -> String {
        value.map { number($0, $0 >= 20 ? 0 : 1) + " dB" } ?? tr("no dB reading")
    }

    static func bytes(_ size: Int64) -> String {
        if size < 1_000_000 { return "\(max(1, size / 1000)) kB" }
        return size < 1_000_000_000 ? number(Double(size) / 1e6, 1) + " MB" : number(Double(size) / 1e9, 1) + " GB"
    }

    /// Making a formatter costs far more than using one, and lists ask for a time per row.
    private static var formatters: [String: DateFormatter] = [:]
    private static let formatting = NSLock()

    private static func format(_ pattern: String, _ date: Date, fixed: Bool) -> String {
        formatting.lock(); defer { formatting.unlock() }
        let locale = fixed ? "en_US_POSIX" : I18n.code, key = locale + pattern
        let f = formatters[key] ?? DateFormatter()
        if formatters[key] == nil {
            f.locale = Locale(identifier: locale)
            if fixed { f.dateFormat = pattern } else { f.setLocalizedDateFormatFromTemplate(pattern) }
            formatters[key] = f
        }
        f.timeZone = .current       // a drive may cross a border
        return f.string(from: date)
    }

    static func clock(_ date: Date, seconds: Bool = false) -> String { format(seconds ? "HH:mm:ss" : "HH:mm", date, fixed: true) }

    /// "Today", "Yesterday", or the date in the language's own words.
    static func day(_ date: Date, now: Date = Date()) -> String {
        let calendar = Calendar.current
        let days = calendar.dateComponents([.day], from: calendar.startOfDay(for: date), to: calendar.startOfDay(for: now)).day ?? 0
        if days == 0 { return tr("Today") }
        if days == 1 { return tr("Yesterday") }
        return format("EEEdMMM", date, fixed: false)
    }

    // MARK: Signals

    static func level(_ row: MeterRow, _ s: AlertSettings) -> String { row.standby ? tr("Idle radio") : level(row.strength, s) }

    static func level(_ strength: Double?, _ s: AlertSettings) -> String {
        guard let db = strength else { return tr("Strength unknown") }
        if db >= s.urgentLevel { return tr("Urgent") }
        if db >= s.effectiveRed { return tr("Strong") }
        return db >= s.yellow ? tr("Medium") : tr("Weak")
    }

    static func idle(_ row: MeterRow) -> String {
        let minutes = max(1, Int((row.since ?? 0) / 60))
        return row.radios == 1 ? tr("1 idle radio · {m} min", ["m": minutes])
            : tr("{n} idle radios · {m} min", ["n": max(1, row.radios), "m": minutes])
    }

    static func sound(_ kind: SoundKind?) -> String {
        switch kind {
        case .urgent?: return tr("Urgent beep")
        case .chime?: return tr("Chime")
        case .call?: return tr("Call tone")
        case .standby?: return tr("Pip")
        case .standbyClose?: return tr("Double pip")
        default: return tr("Silent")
        }
    }

    /// "Chimed 4 s ago".
    static func sounded(_ kind: SoundKind, _ seconds: Double) -> String {
        let x = ago(seconds)
        switch kind {
        case .urgent: return tr("Beeped {x}", ["x": x])
        case .call: return tr("Call tone {x}", ["x": x])
        case .standby: return tr("Pip {x}", ["x": x])
        case .standbyClose: return tr("Double pip {x}", ["x": x])
        default: return tr("Chimed {x}", ["x": x])
        }
    }

    /// Why an idle radio on the meters makes no sound, or nil when it may pip.
    static func idleReason(_ row: MeterRow, _ mode: StandbySound) -> String? {
        let db = row.strength ?? 0
        switch mode {
        case .off: return tr("idle radios are set to silent")
        case .veryClose: return db < 50 ? tr("below the 50 dB pip level") : nil
        case .strongNew: return db < Meters.standbyStrongDB ? tr("below the 25 dB pip level") : nil
        }
    }

    /// Why a match was silent, in short words. The reasons are stored in English with the alert and stay so in the
    /// log and the drive data.
    static func silence(_ stored: String) -> String {
        if stored.contains("red level") {
            return stored.contains("Quiet mode") ? tr("Fewer chimes: below its level") : tr("below your chime level")
        }
        let known: [(String, String)] = [
            ("muted by the speaker button", k("muted")),
            ("sound is switched off", k("sound is off")),
            ("an aircraft channel, and sound", k("aircraft channels are set to silent")),
            ("“repeat needed”", k("waiting for a second match this minute")),
            ("the match had no usable strength", k("the match had no usable strength")),
            ("the sound failed", k("the sound could not play")),
            ("another urgent beep played", k("an urgent beep just played")),
            ("this channel's call tone played", k("this channel had its call tone this minute")),
            ("another call tone played", k("a call tone just played")),
            ("another sound played", k("another sound just played")),
            ("this channel chimed", k("this channel chimed just before")),
            ("another chime played", k("another chime just played")),
        ]
        if let found = known.first(where: { stored.hasPrefix($0.0) }) { return trText(found.1) }
        return show(stored)
    }

    /// How a match was recognised: not how close it was, nor who sent it.
    static func rule(_ stored: String) -> String {
        switch stored {
        case "weak": return tr("Training pattern, weak signal")
        case "coherent": return tr("Training pattern, joined pulses")
        default: return tr("Training pattern")
        }
    }

    static func place(_ place: Place) -> String {
        String(format: "%.5f, %.5f", place.lat, place.lon) + (place.speedKmh.map { String(format: " · %.0f km/h", $0) } ?? "")
    }

    /// The text of a note: your own as you wrote it, the app's in your language.
    static func note(_ stored: String) -> String {
        switch stored {
        case "widget, app was closed", "widget": return tr("From the widget, a tile or the notification")
        case "saved from the Pi screen": return tr("Asked for on the Pi tab")
        default: return stored
        }
    }

    // MARK: Stored texts

    /// A text the app or the Pi made in English, in the reader's language. A text with a changing part is found by
    /// the patterns in `ShownTexts`; the part itself is looked up too. An unknown text is shown as it came.
    static func show(_ stored: String) -> String {
        guard !stored.isEmpty else { return stored }
        let text = plain(stored)
        let whole = trText(text)
        if whole != text || I18n.code == I18n.english { return whole }
        for pattern in patterns {
            guard let parts = pattern.match(text) else { continue }
            let template = I18n.translate(pattern.text) ?? pattern.text
            return I18n.fill(template) { name in parts[name].map { show($0) } }
        }
        return text
    }

    /// The app calls it "the Pi" everywhere; older texts, also those from the Pi itself, say car computer.
    static func plain(_ text: String) -> String {
        text.replacingOccurrences(of: "the car computer", with: "the Pi")
            .replacingOccurrences(of: "The car computer", with: "The Pi")
            .replacingOccurrences(of: "Car computer", with: "Pi")
            .replacingOccurrences(of: "car computer", with: "Pi")
    }

    struct Pattern {
        let text: String
        private let fixed: [String]
        private let names: [String]

        init(_ text: String) {
            self.text = text
            var fixed: [String] = [""], names: [String] = [], rest = Substring(text)
            while let open = rest.firstIndex(of: "{"), let close = rest[open...].firstIndex(of: "}") {
                fixed[fixed.count - 1] += String(rest[..<open])
                names.append(String(rest[rest.index(after: open)..<close]))
                fixed.append("")
                rest = rest[rest.index(after: close)...]
            }
            fixed[fixed.count - 1] += String(rest)
            self.fixed = fixed
            self.names = names
        }

        var length: Int { fixed.reduce(0) { $0 + $1.count } }

        /// The changing parts by name, or nil when the text is another one. Numbered parts must be numbers.
        func match(_ whole: String) -> [String: String]? {
            guard !names.isEmpty, whole.hasPrefix(fixed[0]) else { return nil }
            var rest = whole.dropFirst(fixed[0].count), out: [String: String] = [:]
            for (i, name) in names.enumerated() {
                let next = fixed[i + 1], part: Substring
                if i == names.count - 1 {
                    guard rest.hasSuffix(next), rest.count > next.count else { return nil }
                    part = rest.dropLast(next.count)
                    rest = ""
                } else {
                    guard !next.isEmpty, let at = rest.range(of: next), at.lowerBound > rest.startIndex else { return nil }
                    part = rest[..<at.lowerBound]
                    rest = rest[at.upperBound...]
                }
                if Int(name) != nil, Double(part) == nil { return nil }
                out[name] = String(part)
            }
            return out
        }
    }

    private static let patterns: [Pattern] = ShownTexts.all.filter { $0.contains("{") }.map(Pattern.init).sorted { $0.length > $1.length }
}
