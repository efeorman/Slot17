import Foundation

/// The demo's sample alerts and notes, kept apart from the real ones.
///
/// While the demo runs the real lists stand aside untouched, and nothing of the demo is saved or sent. Its records
/// carry a mark in their id, so one an older version left behind is recognised and dropped, at the start of the app
/// and once more before anything leaves the phone.
enum Demo {
    static let mark = "demo/"
    static let note = "Demo only, nothing was sent"
    static let unavailable = "Not available in demo mode"

    static func clean(_ alerts: [AlertRecord]) -> [AlertRecord] { alerts.filter { !$0.id.hasPrefix(mark) } }
    static func clean(_ notes: [Sighting]) -> [Sighting] { notes.filter { !$0.id.hasPrefix(mark) && $0.detail != note } }
}

/// The two lists of History, and the real ones while the demo shows its own.
struct DriveRecords {
    var alerts: [AlertRecord] = []
    var sightings: [Sighting] = []
    private var real: [(alerts: [AlertRecord], sightings: [Sighting])] = []

    init(alerts: [AlertRecord] = [], sightings: [Sighting] = []) {
        self.alerts = Demo.clean(alerts)
        self.sightings = Demo.clean(sightings)
    }

    var inDemo: Bool { !real.isEmpty }

    /// What is kept on the phone: always the real lists.
    var saved: (alerts: [AlertRecord], sightings: [Sighting]) { real.first ?? (alerts, sightings) }

    /// Notes still on their way when the private link changes: the new server never gets them.
    mutating func failUnsent(_ why: String) {
        func fail(_ notes: inout [Sighting]) {
            for i in notes.indices where notes[i].needsSending {
                notes[i].phase = .failed
                notes[i].detail = why
            }
        }
        if inDemo { fail(&real[0].sightings) } else { fail(&sightings) }
    }

    mutating func enterDemo() {
        guard !inDemo else { return }
        real = [(alerts, sightings)]
        alerts = []
        sightings = []
    }

    mutating func leaveDemo() {
        guard let kept = real.first else { return }
        alerts = kept.alerts
        sightings = kept.sightings
        real = []
    }
}

/// What a drive leaves behind, as the server and a support package get it.
struct DriveData: Encodable {
    let kind = "slot17-drive-data"
    let app: String
    let from: Date
    let until: Date
    let settings: AlertSettings
    let alerts: [AlertRecord]
    let sightings: [Sighting]
    let track: [TrackPoint]
}

/// A place of the drive's track.
struct TrackPoint: Codable, Equatable {
    var at: Date
    var lat: Double
    var lon: Double
    var speedKmh: Double?
}

/// Cuts a drive into uploads the server takes.
enum DriveExport {
    /// The server takes at most 1 MB.
    static let maxBytes = 950_000

    struct Part {
        let data: DriveData
        let body: Data
        /// Stored as the new "sent until" once the server has this part.
        let until: Date
        let partial: Bool
    }

    /// Anything for the next upload: the rest of a drive sent in part, which can be places only, or something newer.
    static func pending(more: Bool, sentUntil: Date, alerts: [AlertRecord], sightings: [Sighting]) -> Bool {
        more || alerts.contains { $0.at > sentUntil } || sightings.contains { $0.seenAt > sentUntil }
    }

    static func encode(_ data: DriveData) -> Data? {
        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .iso8601
        return try? encoder.encode(data)
    }

    /// The next part after `from`, oldest first. Notes of the hour before go along again, because the Pi's answer to
    /// them may have come later, but nothing from before `linkSince`: that belongs to the server used until then.
    /// `until` always lies after `from`, so every stored part brings the upload forward.
    static func part(app: String, from sentUntil: Date, now: Date, linkSince: Date, settings: AlertSettings,
                     alerts: [AlertRecord], sightings: [Sighting], track: [TrackPoint], maxBytes: Int = maxBytes) -> Part? {
        let from = max(sentUntil, linkSince)
        guard now > from else { return nil }        // the phone's clock went back
        let alerts = Demo.clean(alerts).filter { $0.at > from && $0.at <= now }.sorted { $0.at < $1.at }
        let track = track.filter { $0.at > from && $0.at <= now }.sorted { $0.at < $1.at }
        let notes = Demo.clean(sightings).sorted { $0.seenAt < $1.seenAt }
        let new = notes.filter { $0.seenAt > from && $0.seenAt <= now }
        let again = notes.filter { $0.seenAt <= from && $0.seenAt > max(from.addingTimeInterval(-3600), linkSince) }

        func make(_ until: Date, _ notes: [Sighting]) -> Part? {
            let data = DriveData(app: app, from: from, until: until, settings: settings, alerts: alerts.filter { $0.at <= until },
                                 sightings: notes.filter { $0.seenAt <= until }, track: track.filter { $0.at <= until })
            return encode(data).map { Part(data: data, body: $0, until: until, partial: until < now) }
        }
        guard var part = make(now, again + new) else { return nil }
        var limit = 800
        while part.body.count > maxBytes, limit >= 1 {
            let ends = [alerts.count > limit ? alerts[limit - 1].at : nil, new.count > limit ? new[limit - 1].seenAt : nil,
                        track.count > limit * 5 ? track[limit * 5 - 1].at : nil].compactMap { $0 }
            guard let smaller = make(ends.min() ?? now, new) else { return nil }
            part = smaller
            limit /= 2
        }
        return part
    }
}
