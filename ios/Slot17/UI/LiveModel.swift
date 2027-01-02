import SwiftUI

/// What Live shows, worked out from the model's state: the status line, the one fault that takes the reading's place,
/// and for every channel its words. The rules stay where they were (Core); here they only get their words.
struct Fault {
    enum Repair: Equatable { case none, reconnect, page(AppModel.Tab, [PageID]) }
    var level: Level
    var icon: String
    var title: String
    var text: String
    var button: String?
    var repair = Repair.none
    var small = ""
    /// The detector still listens, so readings go on under the warning.
    var alive = false
}

struct Outcome {
    var sounded: Bool
    var text: String
    var icon: String { sounded ? "bell.fill" : "bell.slash" }
}

extension AppModel {
    /// The route in use now, in words.
    var routeName: String {
        if demo { return tr("Demo") }
        if chain.first?.level == .ok && !bluetooth.overBluetooth { return tr("Private link") }
        return bluetooth.overBluetooth || bluetooth.paired ? tr("Bluetooth") : tr("Private link")
    }

    var isLive: Bool { headline.level == .ok || headline.level == .warn }
    private var askedOff: Bool { powerOff.level == .ok && !powerOff.busy && !powerOff.id.isEmpty }
    private var askedStop: Bool { stopAction.level == .ok && !stopAction.busy && !stopAction.id.isEmpty }

    /// "Last contact 14:58." when there ever was one.
    var lastContact: Date? { carStateAge.flatMap { $0.isFinite ? Date().addingTimeInterval(-$0) : nil } }
    private var lastContactText: String { lastContact.map { tr("Last contact {t}.", ["t": Words.clock($0)]) } ?? "" }

    var fault: Fault? {
        let title = headline.title
        let asked = !isLive && ExpectedStop.explains(title)
        if asked && askedOff {
            return Fault(level: .bad, icon: "power", title: tr("The Pi is switched off"),
                         text: tr("Waiting for the ignition to go off and on. The Pi cannot be switched on from the phone."), small: lastContactText)
        }
        if title == "Detector stopped" || (asked && askedStop) {
            return Fault(level: .bad, icon: "stop.circle", title: tr("Detector stopped"),
                         text: tr("Listening resumes after you switch the ignition off and on."), small: lastContactText)
        }
        switch title {
        case "Detector stopped by itself":
            let why = carStateNow?.detector.reasons?.first ?? ""
            return Fault(level: .bad, icon: "stop.circle", title: tr("Detector stopped by itself"),
                         text: tr("Reason: {reason}. It starts again when the Pi next gets power.", ["reason": why.isEmpty ? tr("Unknown") : Words.show(why)]))
        case "Link not accepted":
            return Fault(level: .bad, icon: "link", title: tr("Link not accepted"),
                         text: tr("The server does not know this key. Check your private link."),
                         button: tr("Private link"), repair: .page(.pi, [.connection, .link]))
        case "Connection lost", "No data from the car":
            let route = title == "Connection lost"
            return Fault(level: .bad, icon: "wifi.slash", title: tr("Connection lost"),
                         text: route && bluetooth.paired ? tr("The server does not answer, and this phone has no working Bluetooth route.")
                             : tr("The app gets no data from the Pi. Nothing here is live."),
                         button: tr("Reconnect"), repair: .reconnect, small: lastReading ?? lastContactText)
        case "Waiting for the car", "Waiting for the car computer":
            return Fault(level: .idle, icon: "hourglass", title: tr("Waiting for the Pi"),
                         text: title == "Waiting for the car" ? tr("The server answers, but it has heard nothing from the Pi yet.")
                             : !bluetooth.use ? tr("Bluetooth is off on this phone")
                             : tr("It connects over Bluetooth by itself once the Pi is on and nearby."),
                         button: title == "Waiting for the car" ? nil : bluetooth.use ? tr("Reconnect") : tr("Connection"),
                         repair: title == "Waiting for the car" ? .none : bluetooth.use ? .reconnect : .page(.pi, [.connection]),
                         small: tr("Nothing is shown as live until the Pi reports."))
        case "Checking timing":
            return Fault(level: .idle, icon: "hourglass", title: tr("Checking timing"),
                         text: tr("Waiting for a fresh timing sample, so that old signals are not shown as new."), small: tr("This takes a few seconds."))
        case "Detector starting":
            return Fault(level: .idle, icon: "hourglass", title: tr("Detector starting"), text: tr("Waiting for the first analysis."),
                         small: tr("This takes up to a minute after the Pi gets power."))
        case "Detector not responding":
            return Fault(level: .bad, icon: "exclamationmark.triangle", title: tr("Detector not responding"),
                         text: tr("Its heartbeat has not changed for {x}. Nothing here is live.", ["x": Words.span(piState?.detector.heartbeatUnchanged ?? 0)]),
                         button: tr("Health"), repair: .page(.pi, [.health]),
                         small: tr("If it stays like this, switch the ignition off and on when parked."))
        case "Detector degraded":
            let reasons = piState?.detector.reasons ?? []
            if reasons.contains(where: { $0.contains("undervoltage") }) {
                return Fault(level: .warn, icon: "bolt.trianglebadge.exclamationmark", title: tr("Power supply too weak"),
                             text: tr("The Pi reports too little power. It may miss signals or switch off."),
                             button: tr("What to check"), repair: .page(.pi, [.health]), small: tr("Listening, but signals may be missed."), alive: true)
            }
            if receiverQuiet { return lowSignal }
            return Fault(level: .warn, icon: "exclamationmark.triangle", title: tr("The Pi has a problem"),
                         text: reasons.map { Words.show($0) }.joined(separator: ", ").ifEmpty(tr("See the health page of the Pi.")),
                         button: tr("Health"), repair: .page(.pi, [.health]), small: tr("Listening, but signals may be missed."), alive: true)
        case "Detector running", "Live over Bluetooth", "Demo running":
            return receiverQuiet ? lowSignal : nil
        case "Unknown state":
            return Fault(level: .idle, icon: "questionmark.circle", title: tr("Unknown state"), text: Words.show(headline.detail),
                         button: tr("Health"), repair: .page(.pi, [.health]))
        default:
            return Fault(level: .idle, icon: "hourglass", title: tr("Connecting…"), text: tr("Looking for the server."))
        }
    }

    private var lowSignal: Fault {
        Fault(level: .warn, icon: "exclamationmark.triangle", title: tr("Very little signal"),
              text: tr("If you receive nothing, check the antenna. A quiet place can look the same."),
              button: tr("What to check"), repair: .page(.pi, [.health]), small: tr("Listening, but signals may be missed."), alive: true)
    }

    private var lastReading: String? {
        alerts.first.map {
            tr("Last reading before the gap: {ch}, {w}, {t}.",
               ["ch": "L\($0.channel)", "w": Words.level($0.strength, settings).lowercased(), "t": Words.clock($0.at)])
        }
    }

    /// The title of the status line, its colour and icon.
    var statusLine: (level: Level, icon: String, title: String) {
        guard let fault else { return (.ok, "antenna.radiowaves.left.and.right", tr("Listening")) }
        if fault.alive { return (.warn, fault.icon, fault.title) }
        return (fault.level, fault.icon, fault.level == .idle ? tr("Not live") : fault.title)
    }

    /// The channels on Live: the three meters and the ones after them, most important first.
    var readings: [MeterRow] { showBars ? meters + extraMeters : [] }

    /// What became of the newest match on this channel: its sound, or why it stayed silent.
    func outcome(_ row: MeterRow, now: Date = Date()) -> Outcome? {
        if row.standby {
            guard let why = Words.idleReason(row, settings.standbySound) else {
                return Outcome(sounded: false, text: tr("A pip at most once a minute per channel"))
            }
            return Outcome(sounded: false, text: tr("Silent · {why}", ["why": why]))
        }
        let recent = alerts.prefix(60).filter { $0.channel == row.ch && now.timeIntervalSince($0.at) <= 90 }
        if let heard = recent.first(where: { $0.sound != nil }), let kind = heard.sound, now.timeIntervalSince(heard.at) <= 60 {
            return Outcome(sounded: true, text: Words.sounded(kind, now.timeIntervalSince(heard.at)))
        }
        return recent.first.map { Outcome(sounded: false, text: tr("Silent · {why}", ["why": Words.silence($0.reason)])) }
    }

    /// The last chime, beep or call tone of the past hours, for the line under the reading.
    var lastSounded: AlertRecord? {
        alerts.first { $0.sound != nil }.flatMap { Date().timeIntervalSince($0.at) < 12 * 3600 ? $0 : nil }
    }

    func colour(_ row: MeterRow) -> (word: Color, fill: Color) {
        if row.standby { return (Theme.idle, Theme.idleFill) }
        let kind = Meters.colour(row.strength, settings)
        return (Theme.word(kind), Theme.fill(kind, style))
    }

    func isUrgent(_ row: MeterRow) -> Bool { !row.standby && Meters.isStrong(row.strength, settings) }

    func age(_ row: MeterRow) -> String {
        row.approxTime ? tr("about {x}", ["x": Words.ago(row.age)]) : Words.ago(row.age)
    }

    /// What VoiceOver says of a reading.
    /// The word beside a meter: the server's own word for the urgent level when somebody set one there.
    func levelWord(_ row: MeterRow) -> String {
        if isUrgent(row), style.strongBadge != DisplayStyle().strongBadge { return trText(style.strongBadge) }
        return Words.level(row, settings)
    }

    func spoken(_ row: MeterRow) -> String {
        var parts = [levelWord(row), "L\(row.ch)"]
        if row.air { parts.append(tr("Aircraft channel")) }
        parts.append(Words.decibel(row.strength) + (row.strength == nil ? "" : " " + tr("above noise")))
        parts.append(age(row))
        parts += tags(row).map(\.text)
        if let outcome = outcome(row) { parts.append(outcome.text) }
        return parts.joined(separator: ", ")
    }

    /// The server may have its own words for this too.
    var frequentWord: String { style.frequentText == DisplayStyle().frequentText ? tr("Frequent bursts") : trText(style.frequentText) }

    func tags(_ row: MeterRow) -> [(icon: String, text: String)] {
        var out: [(icon: String, text: String)] = []
        if row.standby || row.radios > 0 { out.append(("waveform.path.ecg", Words.idle(row))) }
        if row.air { out.append(("airplane", tr("Aircraft channel"))) }
        if row.call { out.append(("phone.and.waveform", tr("Call"))) } else if row.frequent {
            out.append(("waveform", frequentWord))
        }
        if row.rising || row.trend == "rising" { out.append(("arrow.up.right", tr("Getting stronger"))) }
        else if row.trend == "falling" { out.append(("arrow.down.right", tr("Getting weaker"))) }
        return out
    }

    /// What a note's delivery came to. `quick`: the reason in a few words, for the line above the buttons.
    func noteState(_ s: Sighting) -> (text: String, icon: String, bad: Bool) {
        switch s.phase {
        case .sending, .waitingForPi:
            if Date().timeIntervalSince(s.seenAt) > 60 && !isLive { return (tr("note saved on this phone; the Pi gets it when it is connected"), "clock", false) }
            return (tr("sending to the Pi…"), "clock", false)
        case .saved:
            if s.detail == Self.demoNote { return (tr("demo, nothing saved"), "note.text", false) }
            return (s.detail == "Saved on the Pi" || s.detail.isEmpty ? tr("saved on the Pi") : Words.show(s.detail), "checkmark.circle", false)
        case .failed: return (Words.show(s.detail), "exclamationmark.triangle", true)
        }
    }
}

extension Sighting.Label {
    /// The name in the reader's language; `title` stays English for the widget's store and the log.
    var name: String {
        switch self {
        case .police: return tr("Police")
        case .ambulance: return tr("Ambulance")
        case .fire: return tr("Fire")
        case .unknown: return tr("Other")
        case .nothing: return tr("Saw nothing")
        }
    }
    var short: String { self == .nothing ? tr("Nothing") : name }
    var symbol: String {
        switch self {
        case .police: return "shield"
        case .ambulance: return "cross"
        case .fire: return "flame"
        case .unknown: return "questionmark.circle"
        case .nothing: return "eye.slash"
        }
    }
}

extension Sighting {
    var name: String { isRecordingRequest ? tr("Recording request") : label.name }
    var symbol: String { isRecordingRequest ? "record.circle" : label.symbol }
}
