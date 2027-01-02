import Foundation

/// Whether this is the very first start on this phone. Decided before the app writes anything: someone who updates
/// has settings, alerts, notes, a link or a pairing, and never sees the welcome.
enum FirstInstall {
    static let startedKey = "slot17.started"
    /// The build of a first start in which no language was confirmed yet: in that build the page comes again. Someone
    /// who updated in between is no new user any more.
    static let waitingKey = "slot17.welcome"
    /// Everything an earlier version leaves in the app's documents.
    static let files = ["settings.json", "sightings.json", "alerts.json", "track.json", "support-sent.json", "remote-config.json",
                        "slot17.log", "slot17.older.log", "pi-logs"]
    static let defaults = ["slot17.bluetooth.keyID", "slot17.bluetooth.use", "slot17.announcedUpdate",
                           "slot17.softwareNoteSeen", "lastDriveUpload"]

    struct Traces: Equatable {
        var started = false
        /// The page was open in this very build.
        var waiting = false
        /// The page was open in another build.
        var updated = false
        var files = false
        var defaults = false
        var secrets = false
    }

    static func showsWelcome(_ t: Traces) -> Bool {
        if t.started { return false }
        if t.waiting { return true }
        return !(t.updated || t.files || t.defaults || t.secrets)
    }
}
