import Foundation

/// The link, the pairing and the demo together, as one number that changes with any of them. Work that takes a while
/// takes a `token` at its start and asks it before every send and every change to the screen or the records.
final class Session {
    private(set) var number = 0
    func change() { number += 1 }
    /// True as long as nothing changed since now.
    func token() -> () -> Bool {
        let started = number
        return { [self] in number == started }
    }
}

/// When this private link was set. What is older was for another server and never goes to this one.
enum LinkBoundary {
    static var since: Date {
        get { Date(timeIntervalSince1970: UserDefaults.standard.double(forKey: "slot17.linkSince")) }
        set { UserDefaults.standard.set(newValue.timeIntervalSince1970, forKey: "slot17.linkSince") }
    }
    /// When the Pi paired before was removed or replaced. Its unsent notes never go to the next one.
    static var pairedSince: Date {
        get { Date(timeIntervalSince1970: UserDefaults.standard.double(forKey: "slot17.pairedSince")) }
        set { UserDefaults.standard.set(newValue.timeIntervalSince1970, forKey: "slot17.pairedSince") }
    }
    /// For notes and the places in them: they go by either route.
    static var notes: Date { max(since, pairedSince) }

    static func allows(_ note: Sighting, since: Date) -> Bool { note.seenAt >= since }

    /// A position that may go with a record of now: fresh, accurate, and from after the link was set.
    static func allowsPlace(at fix: Date, accuracy: Double, now: Date, since: Date) -> Bool {
        abs(fix.timeIntervalSince(now)) < 30 && accuracy >= 0 && accuracy < 200 && fix >= since
    }
}

/// Whether a position is recorded: never in the demo, and only one from after the recording went on again.
struct TrackGate {
    private(set) var closed = false
    private var ended = false
    private var since = Date.distantPast
    mutating func close() { closed = true }
    mutating func open() { closed = false }
    mutating func stop() { ended = true }
    /// The very first start takes the position iOS already has; a later one could get a position from in between.
    mutating func start(_ now: Date) { if ended { since = now } }
    func takes(_ fix: Date) -> Bool { !closed && fix >= since }
}

/// Which alert each started sound belongs to, so that its result changes that one and no other.
struct SoundLedger {
    private var last = 0
    private var alerts: [Int: (id: String, sound: Int?)] = [:]

    mutating func next() -> Int { last += 1; return last }
    /// `sound`: its number in the alert engine.
    mutating func belongs(_ tag: Int, to alert: String, sound: Int? = nil) { alerts[tag] = (alert, sound) }
    /// The server's id takes the place of Bluetooth's.
    mutating func renamed(_ old: String, _ new: String) {
        for (tag, alert) in alerts where alert.id == old { alerts[tag] = (new, alert.sound) }
    }
    /// The alert, once. Nil: the sound is from before the link, the pairing or the demo changed.
    mutating func take(_ tag: Int) -> (id: String, sound: Int?)? { alerts.removeValue(forKey: tag) }
    mutating func clear() { alerts = [:] }
}
