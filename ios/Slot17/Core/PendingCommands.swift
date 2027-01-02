import Foundation

/// Requests to the Pi that have no final answer yet.
///
/// One sent over Bluetooth and not heard of for `bluetoothWait` goes through the server of the same link as well; the
/// Pi carries an id out once, whichever route brings it. `giveUpAfter` after the last send without a final answer the
/// button works again and says that nothing is certain. Everything is forgotten when the link, the Pi or the demo changes: a stop confirmed
/// for one Pi must never reach another.
struct PendingCommands {
    static let bluetoothWait = 8.0
    static let giveUpAfter = 25.0
    /// A file over Bluetooth takes longer than an answer.
    static let fileWait = 90.0
    /// The setup check may run 25 s on the Pi, and gathering and uploading its log longer.
    static func limit(_ kind: String) -> Double { ["doctor", "logs"].contains(kind) ? fileWait : giveUpAfter }
    static let noConfirmation = "No confirmation from the Pi. Check its state before you try again."

    enum Step: Equatable { case fallBack(id: String), giveUp(id: String) }

    private struct Entry {
        var sentAt: Double
        var overBluetooth: Bool
        /// A package takes minutes and shows its own progress: only its first answer is waited for.
        var long: Bool
        var limit: Double
    }
    private var entries: [String: Entry] = [:]
    /// Given up on, or answered for good.
    private var closed: Set<String> = []

    var isEmpty: Bool { entries.isEmpty }
    func waits(_ id: String) -> Bool { entries[id] != nil }
    func waitsForBluetooth(_ id: String) -> Bool { entries[id]?.overBluetooth ?? false }

    mutating func sent(_ id: String, overBluetooth: Bool, long: Bool = false, limit: Double = giveUpAfter, now: Double) {
        closed.remove(id)
        entries[id] = Entry(sentAt: now, overBluetooth: overBluetooth, long: long || entries[id]?.long == true,
                            limit: max(limit, entries[id]?.limit ?? 0))
    }

    /// The Pi says "done" of a log as soon as it began sending it over Bluetooth. Only the file itself ends that.
    static func isFinal(_ op: OpStatus) -> Bool {
        if op.kind == "logs", op.state == "done", op.detail.hasPrefix("Sent over Bluetooth") { return false }
        return ["done", "failed", "expired"].contains(op.state)
    }

    /// A word about it, from either route. Not final: no second route is needed, and the wait goes on as it was, however
    /// often the same word comes. False when it must not be shown: "waiting" about a closed request would hold its
    /// button for good.
    @discardableResult
    mutating func heard(_ id: String, final: Bool) -> Bool {
        if final || entries[id]?.long == true { entries[id] = nil } else { entries[id]?.overBluetooth = false }
        if final { closed.insert(id) }
        return final || !closed.contains(id)
    }

    /// Another way takes it over, which this does not follow.
    mutating func forget(_ id: String) { entries[id] = nil }

    mutating func clear() { entries = [:]; closed = [] }

    /// What is due now. A step is given once.
    mutating func due(_ now: Double) -> [Step] {
        var out: [Step] = []
        for (id, entry) in entries.sorted(by: { $0.value.sentAt < $1.value.sentAt }) {
            if now - entry.sentAt >= entry.limit {
                entries[id] = nil
                closed.insert(id)
                out.append(.giveUp(id: id))
            } else if entry.overBluetooth, now - entry.sentAt >= Self.bluetoothWait {
                entries[id]?.overBluetooth = false
                out.append(.fallBack(id: id))
            }
        }
        return out
    }
}

/// A stop through the server has no id of its own. Each one asked for gets a number here, and the server's word about
/// an earlier one is known by its moment (server clock minus its age), which does not change any more.
struct StopAttempt {
    private(set) var number = 0
    private var newest: Double?
    private var before: Double?

    mutating func start() -> Int {
        number += 1
        before = newest
        return number
    }

    /// False for the result of the stop before this one.
    mutating func counts(final: Bool, moment: Double?) -> Bool {
        newest = moment ?? newest
        guard final, let moment, let before else { return true }
        return abs(moment - before) > 0.5
    }

    mutating func clear() { newest = nil; before = nil }
}

/// A package that takes long: the wait ends after ten minutes in which nothing new was heard of it.
struct Stall {
    static let limit = 600.0
    private var seen: Set<String> = []
    private var at: Double?

    mutating func start(_ now: Double) { seen = []; at = now }
    /// True when this was not said before.
    @discardableResult
    mutating func heard(_ text: String, now: Double) -> Bool {
        guard seen.insert(text).inserted else { return false }
        at = now
        return true
    }
    func isOver(_ now: Double) -> Bool { at.map { now - $0 >= Self.limit } ?? false }
}

/// Whether the silence of the Pi was asked for: a stop or a power off from this phone. A fault is announced all the
/// same when the request failed, came to nothing, or the detector itself names another reason.
struct ExpectedStop {
    /// A stop asked for is expected this long while the Pi still runs.
    static let keeps = 60.0
    private(set) var expected = false
    private var askedAt: Double?
    /// Contact went away this long since it was asked for: whatever comes after that is the Pi back again. A shorter
    /// gap is only the connection: a Pi needs longer than this to start.
    static let away = 10.0
    private var goneAt: Double?

    mutating func asked(_ now: Double) { expected = true; askedAt = now; goneAt = nil }
    mutating func failed() { expected = false; askedAt = nil; goneAt = nil }

    /// These name their own reason: a stop asked for does not explain them.
    static func explains(_ headline: String) -> Bool {
        !["Detector stopped by itself", "Link not accepted", "Detector not responding"].contains(headline)
    }

    /// What the Pi says now. `state` nil without fresh data: then nothing changes.
    mutating func step(live: Bool, state: String?, reasons: [String], now: Double) {
        if state == "stopped" {
            expected = reasons.allSatisfy(\.isEmpty)
            askedAt = nil
            goneAt = nil
        } else if state == "stale" {
            failed()                    // it says itself that the detector hangs
        } else if !live, state == nil {
            goneAt = goneAt ?? now
        } else if let since = goneAt, now - since >= Self.away {
            failed()
        } else if live, askedAt.map({ now - $0 >= Self.keeps }) ?? true {
            expected = false
            askedAt = nil
        } else {
            goneAt = nil
        }
    }
}
