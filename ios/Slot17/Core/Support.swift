import Foundation

/// One drive on the car computer (a session folder) with its corrected start: folder names can be wrong (1.5.0).
struct DriveRow: Decodable, Equatable, Identifiable {
    var session: String
    var start: String?
    var minutes: Double?
    var matches: Int?
    var faults: Int?
    var mb: Double?
    var recordings: Int?
    var id: String { session }
}

/// A support package on its way from the car computer: "building", or "uploading" with how far it got; with `to`
/// "team" (1.12) it goes straight to the Slot17 team's inbox under `code`, and "checking" is the inbox's last step.
struct SupportProgress: Decodable, Equatable {
    var state: String
    var sent: Int64?
    var total: Int64?
    var to: String?
    var code: String?
}

/// The Slot17 team's inbox's answer to a reservation (1.12): the code to quote, the token that adds this phone's files
/// and the car computer's package to it, and the token that takes it back.
struct TeamReservation: Decodable, Equatable {
    var code: String
    var uploadToken: String
    var deleteToken: String
    var expires: String?

    enum CodingKeys: String, CodingKey {
        case code
        case uploadToken = "upload_token"
        case deleteToken = "delete_token"
        case expires = "expires_utc"
    }
}

/// How far a package has come in the team's inbox, as `GET /v2/packages/CODE` says.
struct TeamStatus: Decodable, Equatable {
    var state: String
    var size: Int64?
    var total: Int64?
    var problem: String?
}

/// A package sent straight to the Slot17 team (1.12), kept on this phone: no server needed. The phone holds the
/// tokens, so it can show how far the package has come and take it back.
struct TeamTicket: Codable, Equatable, Identifiable {
    var code: String
    var uploadToken: String
    var deleteToken: String
    var expires: String?
    var at: Date
    var choice: String
    var places: Bool
    /// reserved (waiting for the car computer), uploading, checking, done or failed.
    var state = "reserved"
    var size: Int64 = 0
    var total: Int64?
    var problem: String?
    var id: String { code }

    init(_ r: TeamReservation, at: Date, choice: String, places: Bool) {
        code = r.code
        uploadToken = r.uploadToken
        deleteToken = r.deleteToken
        expires = r.expires
        self.at = at
        self.choice = choice
        self.places = places
    }

    var finished: Bool { state == "done" || state == "failed" }

    mutating func apply(_ s: TeamStatus) {
        state = s.state
        size = s.size ?? size
        total = s.total ?? total
        problem = s.problem
    }

    /// Past its 30 days the inbox has deleted it.
    func expired(now: Date = Date()) -> Bool {
        guard let e = expires, let date = ISO8601DateFormatter().date(from: e) else { return false }
        return now > date
    }
}

/// A support package kept on the server, as `GET /api/support` lists it.
struct SupportPackage: Decodable, Equatable, Identifiable {
    var name: String
    var size: Int64
    var ageSeconds: Double
    var choice: String = ""
    var phone: [String] = []
    var teamCode: String?
    var teamExpires: String?
    var id: String { name }

    enum CodingKeys: String, CodingKey {
        case name, size, choice, phone
        case ageSeconds = "age_s"
        case teamCode = "team_code"
        case teamExpires = "team_expires"
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try c.decode(String.self, forKey: .name)
        size = try c.decode(Int64.self, forKey: .size)
        ageSeconds = try c.decode(Double.self, forKey: .ageSeconds)
        choice = try c.decodeIfPresent(String.self, forKey: .choice) ?? ""
        phone = try c.decodeIfPresent([String].self, forKey: .phone) ?? []
        teamCode = try c.decodeIfPresent(String.self, forKey: .teamCode)
        teamExpires = try c.decodeIfPresent(String.self, forKey: .teamExpires)
    }

    var withPlaces: Bool { phone.contains { $0.contains("places") } }
}

struct SupportListing: Decodable { var packages: [SupportPackage] }

/// The support package's words for the screens, the same on both phones (android core Support.kt).
enum SupportWords {
    static let choices: [(key: String, label: String)] = [("quick", "Quick check"), ("drive", "One drive"),
                                                          ("everything", "Everything from a drive")]
    /// The Slot17 team's inbox takes packages up to this size (1.12; 50 MB in one piece before).
    static let teamMaxBytes: Int64 = 10_000_000_000

    static func choice(_ key: String) -> String { choices.first { $0.key == key }?.label ?? key }

    /// "20 Nov 19:40, 72 min, 37 matches, 2 faults" in this phone's time zone.
    static func drive(_ d: DriveRow, zone: TimeZone = .current) -> String {
        var parts: [String] = []
        if let s = d.start, let date = parseStart(s) {
            let f = DateFormatter()
            f.locale = Locale(identifier: "en_GB")
            f.timeZone = zone
            f.dateFormat = "d MMM HH:mm"
            parts.append(f.string(from: date))
        } else {
            parts.append("start unknown")
        }
        if let m = d.minutes { parts.append("\(Int(m)) min") }
        parts.append("\(d.matches ?? 0) matches")
        if let faults = d.faults, faults > 0 { parts.append("\(faults) fault\(faults == 1 ? "" : "s")") }
        return parts.joined(separator: ", ")
    }

    static func parseStart(_ s: String) -> Date? {
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let d = f.date(from: s) { return d }
        f.formatOptions = [.withInternetDateTime]
        return f.date(from: s)
    }

    static func size(_ bytes: Int64) -> String {
        if bytes >= 1_000_000_000 { return String(format: "%.2f GB", Double(bytes) / 1e9) }
        return bytes >= 1_000_000 ? String(format: "%.1f MB", Double(bytes) / 1e6) : "\((bytes + 999) / 1000) KB"
    }

    /// What the car computer is doing with a package, or nil when nothing is on its way.
    static func progress(_ p: SupportProgress?) -> String? {
        let verb = p?.to == "team" ? "Sending to the Slot17 team" : "Uploading"
        switch p?.state {
        case "building": return "The car computer is making the package…"
        case "uploading":
            let total = p?.total ?? 0
            return total > 0 ? "\(verb) \(size(p?.sent ?? 0)) of \(size(total))…" : "\(verb)…"
        case "checking": return "The Slot17 team's inbox is checking it…"
        default: return nil
        }
    }

    /// When this phone's own files did not all arrive, the package is asked for without them: the server would add the
    /// newest it has, which can be an earlier drive's or another phone's.
    static func asking(_ fields: [String: Any], complete: Bool) -> [String: Any] {
        complete ? fields : fields.merging(["phone_log": false, "places": false]) { _, off in off }
    }

    /// A package sent straight to the team, for its row: how far it has come.
    static func ticket(_ t: TeamTicket, zone: TimeZone = .current) -> String {
        switch t.state {
        case "reserved": return "Waiting for the car computer to send it"
        case "uploading":
            guard let total = t.total, total > 0 else { return "Arriving…" }
            return "Arriving: \(size(t.size)) of \(size(total)) (\(Int(Double(t.size) / Double(total) * 100)) %)"
        case "checking": return "Arrived; the inbox is checking it"
        case "done":
            var text = "With the Slot17 team, \(size(t.size))"
            if let e = t.expires, let date = ISO8601DateFormatter().date(from: e) {
                let f = DateFormatter()
                f.locale = Locale(identifier: "en_GB")
                f.timeZone = zone
                f.dateFormat = "d MMM"
                text += ". Deleted on \(f.string(from: date))"
            }
            return text
        default: return "Did not arrive: \(t.problem ?? "the car computer could not send it")"
        }
    }

    enum WindowProblem: Error, Equatable { case invalid }

    /// A window in minutes after the drive's start, from two fields; nil for the whole drive.
    static func window(_ from: String, _ to: String) -> Result<[Int]?, WindowProblem> {
        let a = from.trimmingCharacters(in: .whitespaces), b = to.trimmingCharacters(in: .whitespaces)
        if a.isEmpty && b.isEmpty { return .success(nil) }
        guard let x = Int(a), let y = Int(b), x >= 0, y <= 1440, x < y else { return .failure(.invalid) }
        return .success([x, y])
    }

    static let windowHint = "Give two minutes after the start, the first smaller, up to 1440"
}
