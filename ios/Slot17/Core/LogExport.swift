import Foundation

/// What a copy of the phone's log may hold when it leaves the phone: no coordinates, whatever an older version wrote,
/// and for a server nothing from before that server's link was set.
enum LogExport {
    private static let place = try? NSRegularExpression(
        pattern: #"(?:\bat )?\blat=-?[0-9.,]+;\s*lon=-?[0-9.,]+(?:;\s*kmh=-?[0-9.,]+)?(?:;\s*acc_m=-?[0-9.,]+)?"#)
    private static let half = try? NSRegularExpression(pattern: #"\b(?:lat|lon)=-?[0-9.,]+"#)

    static func withoutPlaces(_ text: String) -> String {
        guard text.contains("lat=") || text.contains("lon=") else { return text }
        var out = text
        for (pattern, with) in [(place, "place saved"), (half, "place saved")] {
            out = pattern?.stringByReplacingMatches(in: out, range: NSRange(out.startIndex..., in: out), withTemplate: with) ?? ""
        }
        return out
    }

    /// `cut` when the data starts in the middle of the log: its first line may be half a line, and is left out.
    static func clean(_ data: Data, cut: Bool = false, since: Date? = nil) -> Data {
        var data = data
        if cut { data = data.firstIndex(of: 10).map { Data(data[($0 + 1)...]) } ?? Data() }
        var text = String(decoding: data, as: UTF8.self)
        if let since {
            // Every line starts with its time, always as long and in UTC, so the times sort as text.
            let stamp = ISO8601DateFormatter()
            stamp.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
            let first = stamp.string(from: since)
            var from = text.startIndex
            while from < text.endIndex, text[from...].prefix(first.count) < first[...] {
                from = text[from...].firstIndex(of: "\n").map { text.index(after: $0) } ?? text.endIndex
            }
            text = String(text[from...])
        }
        return Data(withoutPlaces(text).utf8)
    }
}

/// An error in the same English words on every phone, for the log. iOS translates its own texts.
enum LogError {
    private static let known: [Int: String] = [
        -999: "cancelled", -1000: "bad address", -1001: "timed out", -1003: "server not found", -1004: "cannot connect",
        -1005: "connection lost", -1006: "name lookup failed", -1009: "no internet", -1017: "answer unreadable",
        -1200: "secure connection failed", -1202: "certificate not trusted",
    ]

    static func words(_ error: Error) -> String {
        if let http = error as? ServerError { return http.words }
        let e = error as NSError
        if e.domain == NSURLErrorDomain, let word = known[e.code] { return "\(word) (\(e.code))" }
        return "\(e.domain) \(e.code)"
    }
}

/// An answer of the server that is an error, in words for the log.
protocol ServerError: Error { var words: String { get } }
