import SwiftUI

/// History: the sounds, or your own notes with what they say about the sounds.
struct HistoryPage: View {
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var router: Router
    @State private var shown = 50

    var body: some View {
        Page(title: tr("History"), info: router.showsNotes ? noteInfo : soundInfo, root: true) {
            Segments(label: tr("View"), options: [(false, tr("Sounds")), (true, tr("What I saw"))], id: "history", selection: $router.showsNotes)
            if router.showsNotes { notes } else { sounds }
        }
    }

    // MARK: Sounds

    private var soundedOnly: Bool { router.soundedOnly }

    @ViewBuilder private var sounds: some View {
        Segments(label: tr("Filter"), options: [(false, tr("All")), (true, tr("Made a sound"))], id: "filter", selection: $router.soundedOnly)
        if soundedOnly ? !model.alerts.contains(where: { $0.sound != nil }) : model.alerts.isEmpty {
            NoteText(soundedOnly ? tr("No sound yet. Signals that stayed silent are under All.")
                     : tr("No alerts yet. Each signal the Pi recognises appears here, with the sound it made or the reason it stayed silent."))
        }
        AlertDays(alerts: model.alerts, soundedOnly: soundedOnly, shown: shown, settings: model.settings, style: model.style,
                  today: Calendar.current.startOfDay(for: Date()), open: { router.sheet = .alert($0) }, more: { shown += 100 }).equatable()
        if !model.alerts.isEmpty {
            Buttons {
                Button(tr("Clear the sound history")) { askClear() }.buttonStyle(PillStyle(kind: .danger))
                    .accessibilityIdentifier("clear-history")
            }
        }
    }

    private func askClear() {
        router.ask = Ask(title: tr("Clear the sound history?"),
                         text: tr("The list is removed from this phone. Your notes, and the Pi’s own log, stay."),
                         choices: [Ask.cancel(), .init(label: tr("Clear"), role: .destructive, name: "confirm-clear") {
                             let old = model.alerts
                             model.clearAlertHistory()
                             router.say(tr("Sound history cleared.")) { model.restoreAlertHistory(old) }
                         }])
    }

    private var soundInfo: [Explain] {
        [Explain(tr("What a row is"), tr("Each row is one alert: what was received, whether it made a sound, and why."),
                 tr("This phone keeps the newest 1 000 alerts. Idle radios are not listed here."),
                 tr("Clearing this list leaves the Pi’s own log as it is."))]
    }

    // MARK: What I saw

    @ViewBuilder private var notes: some View {
        Buttons {
            Button { router.sheet = .addNote } label: { Label(tr("Add what I saw"), systemImage: "plus") }
                .buttonStyle(PillStyle(kind: .tonal)).accessibilityIdentifier("add-sighting")
        }
        if model.recordingIsOff { NoteText(tr("Recording is off: the note is saved without a recording.")) }
        if model.sightings.isEmpty { NoteText(tr("Nothing noted yet. On Live, tap what you saw right after a sound.")) }
        NoteDays(notes: Array(model.sightings.prefix(shown)), live: model.isLive, minute: Int(Date().timeIntervalSince1970 / 60),
                 today: Calendar.current.startOfDay(for: Date()), state: model.noteState,
                 open: { router.sheet = .note($0) }, remove: { router.askRemove($0, model) }).equatable()
        if model.sightings.count > shown {
            Buttons { Button(tr("Show more")) { shown += 100 }.buttonStyle(PillStyle(kind: .tonal)) }
        }
        summary
    }

    private var summary: some View {
        let s = model.markSummary
        return Group17(tr("Sounds and what I saw"), flat: true) {
            count(tr("Urgent beep"), s.urgent)
            count(tr("Chime"), s.chime)
            InfoRow(tr("Vehicles you noted: {n}", ["n": s.vehiclesMarked]), nil,
                    sub: tr("Without a sound just before: {n}.", ["n": s.vehiclesWithoutSound]))
        }
        .accessibilityElement(children: .contain).accessibilityIdentifier("mark-summary")
    }

    private func count(_ name: String, _ row: MarkSummary.Row) -> InfoRow {
        InfoRow(tr("{sound}: {n}", ["sound": name, "n": row.played]), nil,
                sub: tr("Followed by a vehicle you noted: {a}. By “Saw nothing”: {b}. By no note: {c}.",
                        ["a": row.vehicleSeen, "b": row.nothingSeen, "c": row.unmarked]))
    }

    private var noteInfo: [Explain] {
        [Explain(tr("Your notes"),
                 tr("A recording can only be saved in about the first 5 seconds; later notes are notes only."),
                 tr("With a private link, alerts, notes and any recorded places go to your server after a drive."),
                 tr("Touch and hold a note, or use its ⋯ button, to remove it from this phone.")),
         Explain(tr("The count"),
                 tr("A note counts for a sound when it follows within {n} s. Only Police, Ambulance and Fire count as a vehicle. Timing cannot tell us who transmitted.",
                    ["n": Int(model.settings.summaryWindow)]))]
    }
}

/// The sounds by day. Compared before it is drawn: the model changes several times a second while signals come in, and
/// grouping and drawing hundreds of rows for each of those would take the time the beeps need.
private struct AlertDays: View, Equatable {
    let alerts: [AlertRecord]
    let soundedOnly: Bool
    let shown: Int
    let settings: AlertSettings
    let style: DisplayStyle
    /// "Today" becomes "Yesterday" at midnight.
    let today: Date
    var open: (String) -> Void
    var more: () -> Void

    static func == (a: AlertDays, b: AlertDays) -> Bool {
        a.soundedOnly == b.soundedOnly && a.shown == b.shown && a.today == b.today && a.settings == b.settings
            && a.style == b.style && a.alerts == b.alerts
    }

    var body: some View {
        let rows = soundedOnly ? alerts.filter { $0.sound != nil } : alerts
        let days = Dictionary(grouping: rows.prefix(shown)) { Calendar.current.startOfDay(for: $0.at) }
        LazyVStack(alignment: .leading, spacing: 0) {
            ForEach(days.keys.sorted(by: >), id: \.self) { day in
                Group17(Words.day(day)) {
                    ForEach(days[day] ?? []) { alert in AlertRow(alert: alert, settings: settings, style: style) { open(alert.id) } }
                }
            }
        }
        if rows.count > shown {
            Buttons { Button(tr("Show more"), action: more).buttonStyle(PillStyle(kind: .tonal)) }
        }
    }
}

struct AlertRow: View {
    let alert: AlertRecord
    let settings: AlertSettings
    let style: DisplayStyle
    var tap: () -> Void

    var body: some View {
        let row = MeterRow(alert)
        let sounded = alert.sound != nil
        Button(action: tap) {
            HStack(spacing: 14) {
                Meter(row: row, mini: true, settings: settings, style: style).frame(width: 20, height: 40)
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 8) {
                        Text(verbatim: "L\(alert.channel)").font(.headline).foregroundColor(Theme.text)
                        Text(Words.level(row, settings)).font(.headline).foregroundColor(Theme.word(Meters.colour(row.strength, settings))).lineLimit(1).minimumScaleFactor(0.7)
                        if row.air { Image(systemName: "airplane").font(.footnote).foregroundColor(Theme.dim).accessibilityLabel(tr("Aircraft channel")) }
                    }
                    Label(outcome, systemImage: sounded ? "bell.fill" : "bell.slash")
                        .font(sounded ? .subheadline.weight(.semibold) : .subheadline)
                        .foregroundColor(sounded ? Theme.text : Theme.dim).lineLimit(2).multilineTextAlignment(.leading)
                }
                Spacer(minLength: 8)
                VStack(alignment: .trailing, spacing: 2) {
                    Text(Words.clock(alert.at)).font(.subheadline)
                    if alert.strength != nil { Text(Words.decibel(alert.strength)).font(.footnote) }
                }
                .foregroundColor(Theme.dim).lineLimit(1).minimumScaleFactor(0.7)
            }
            .rowShape()
        }
        .buttonStyle(PressStyle())
        .accessibilityElement(children: .combine).accessibilityIdentifier("alert-row")
    }

    private var outcome: String {
        alert.sound != nil ? Words.sound(alert.sound) : tr("Silent · {why}", ["why": Words.silence(alert.reason)])
    }
}

extension MeterRow {
    /// A stored alert, for the same small meter as on Live.
    init(_ alert: AlertRecord) {
        self.init(ch: alert.channel, freqMHz: 0, strength: alert.strength, age: 0, hits60: 0, approxTime: false)
    }
}

/// The notes by day, compared before they are drawn, like the sounds.
private struct NoteDays: View, Equatable {
    let notes: [Sighting]
    /// What a note on its way says depends on the connection and its age.
    let live: Bool
    let minute: Int
    let today: Date
    var state: (Sighting) -> (text: String, icon: String, bad: Bool)
    var open: (String) -> Void
    var remove: (Sighting) -> Void

    static func == (a: NoteDays, b: NoteDays) -> Bool {
        a.live == b.live && a.minute == b.minute && a.today == b.today && a.notes == b.notes
    }

    var body: some View {
        let days = Dictionary(grouping: notes) { Calendar.current.startOfDay(for: $0.seenAt) }
        VStack(alignment: .leading, spacing: 0) {
            ForEach(days.keys.sorted(by: >), id: \.self) { day in
                Group17(Words.day(day)) {
                    ForEach(days[day] ?? []) { note in NoteRow(note: note, state: state(note), open: { open(note.id) }, remove: { remove(note) }) }
                }
            }
        }
    }
}

struct NoteRow: View {
    let note: Sighting
    let state: (text: String, icon: String, bad: Bool)
    var open: () -> Void
    var remove: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: note.symbol).font(.system(size: 21, weight: .medium)).foregroundColor(Theme.dim).frame(width: 28).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                Text(note.name).font(.headline).foregroundColor(Theme.text)
                if !note.note.isEmpty { Text(Words.note(note.note)).font(.subheadline).foregroundColor(Theme.text) }
                Label(state.text, systemImage: state.icon).font(.subheadline).foregroundColor(state.bad ? Theme.strong : Theme.dim)
                    .accessibilityElement(children: .combine).accessibilityIdentifier("sighting-status")
            }
            .fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 4)
            Text(Words.clock(note.seenAt)).font(.subheadline).foregroundColor(Theme.dim)
            Button(action: open) {
                Image(systemName: "ellipsis").foregroundColor(Theme.dim).frame(width: 44, height: 44).contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(tr("Options for {note}", ["note": note.name + ", " + Words.clock(note.seenAt)]))
            .accessibilityIdentifier("note-options")
        }
        .padding(.leading, 16).padding(.trailing, 4).padding(.vertical, 8).frame(minHeight: 56)
        .contentShape(Rectangle())
        .contextMenu {
            Button(role: .destructive, action: remove) { Label(tr("Remove from this phone"), systemImage: "trash") }
        }
    }
}

extension Router {
    func askRemove(_ note: Sighting, _ model: AppModel) {
        ask = Ask(title: tr("Remove this note?"), text: tr("It is removed from this phone only. What the Pi saved stays there."),
                  choices: [Ask.cancel(), .init(label: tr("Remove"), role: .destructive, name: "confirm-remove") { [weak self] in
                      self?.sheet = nil
                      model.deleteSighting(note.id)
                      self?.say(tr("Note removed from this phone")) { model.restoreSighting(note) }
                  }])
    }
}

// MARK: Sheets

struct AppSheet: View {
    let sheet: SheetID
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var router: Router

    var body: some View {
        switch sheet {
        case .status:
            SheetPage(title: tr("Is it working?")) {
                Group17(flat: true) { CheckRows() }
                Buttons { Button(tr("Open the Pi tab")) { router.go(model, .pi) }.buttonStyle(PillStyle(kind: .tonal)) }
            }
        case .more:
            SheetPage(title: tr("More signals")) {
                Group17 { ForEach(model.readings) { row in ReadingRow(row: row) { router.sheet = .reading(row.ch) } } }
                NoteText(limitsText)
            }
        case .colours: ColoursSheet()
        case .addNote: AddNoteSheet()
        case .reading(let channel): ReadingSheet(channel: channel)
        case .alert(let id): AlertSheet(id: id)
        case .note(let id): NoteSheet(id: id)
        }
    }
}

var limitsText: String { tr("Strength is dB above the channel’s own noise. It is not a distance and not a specific vehicle.") }

private struct ReadingLinks: View {
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var router: Router
    var body: some View {
        Group17 {
            LinkRow(label: tr("What the colours mean")) { router.sheet = .colours }
            LinkRow(label: tr("Change the levels")) { router.go(model, .settings, [.levels]) }
        }
        NoteText(limitsText)
    }
}

private func frequency(_ channel: Int) -> String { Words.number(380.0125 + Double(channel) * 0.025, 4) + " MHz" }

/// A channel on Live, as it is now.
private struct ReadingSheet: View {
    let channel: Int
    @EnvironmentObject private var model: AppModel

    var body: some View {
        SheetPage(title: "L\(channel)") {
            if let row = model.readings.first(where: { $0.ch == channel }) {
                Group17(flat: true) {
                    InfoRow(tr("Level"), Words.level(row, model.settings))
                    InfoRow(tr("Strength"), Words.decibel(row.strength))
                    if let outcome = model.outcome(row) { InfoRow(tr("Sound"), outcome.text, icon: outcome.icon) }
                    InfoRow(tr("Last burst"), model.age(row))
                    if !row.standby { InfoRow(tr("Bursts in the last minute"), "\(row.hits60)") }
                    if row.standby || row.radios > 0 { InfoRow(tr("Idle radio"), Words.idle(row)) }
                    if row.call { InfoRow(tr("Pattern"), tr("Call")) } else if row.frequent { InfoRow(tr("Pattern"), tr("Frequent bursts")) }
                    if row.rising || row.trend == "rising" { InfoRow(tr("Trend"), tr("Getting stronger")) }
                    else if row.trend == "falling" { InfoRow(tr("Trend"), tr("Getting weaker")) }
                    InfoRow(tr("Frequency"), frequency(channel))
                    if row.air { InfoRow(tr("Aircraft channel"), "L190 – L199", icon: "airplane") }
                }
            } else {
                NoteText(tr("This signal is over. It is listed under History."))
            }
            ReadingLinks()
        }
    }
}

/// A row of History.
private struct AlertSheet: View {
    let id: String
    @EnvironmentObject private var model: AppModel

    var body: some View {
        if let alert = model.alerts.first(where: { $0.id == id }) {
            SheetPage(title: "L\(alert.channel) · " + Words.clock(alert.at, seconds: true)) {
                Group17(flat: true) {
                    InfoRow(tr("Sound"), alert.sound != nil ? Words.sound(alert.sound) : tr("Silent · {why}", ["why": Words.silence(alert.reason)]),
                            icon: alert.sound != nil ? "bell.fill" : "bell.slash")
                    InfoRow(tr("Level with your settings"), Words.level(MeterRow(alert), model.settings))
                    InfoRow(tr("Strength"), Words.decibel(alert.strength))
                    InfoRow(tr("Day"), Words.day(alert.at))
                    InfoRow(tr("Age on arrival"), Words.number(alert.age, 1) + " s")
                    InfoRow(tr("Frequency"), frequency(alert.channel))
                    if Aircraft.isAir(alert.channel) { InfoRow(tr("Aircraft channel"), "L190 – L199", icon: "airplane") }
                    // How it was found, not how close or who.
                    if let rule = alert.rule { InfoRow(tr("Recognised by"), Words.rule(rule), id: "alert-rule") }
                    if let place = alert.place { InfoRow(tr("Place"), Words.place(place)) }
                }
                ReadingLinks()
            }
        } else {
            SheetPage(title: tr("Alert")) { NoteText(tr("This alert is no longer in the list.")) }
        }
    }
}

private struct NoteSheet: View {
    let id: String
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var router: Router

    var body: some View {
        if let note = model.sightings.first(where: { $0.id == id }) {
            let state = model.noteState(note)
            SheetPage(title: note.name + " · " + Words.clock(note.seenAt)) {
                Group17(flat: true) {
                    InfoRow(tr("State"), state.text, sub: state.bad ? tr("It stays on this phone.") : nil, icon: state.icon)
                    InfoRow(tr("Day"), Words.day(note.seenAt))
                    if !note.note.isEmpty { InfoRow(tr("Note"), Words.note(note.note)) }
                    if let place = note.place { InfoRow(tr("Place"), Words.place(place)) }
                }
                Buttons {
                    Button { router.askRemove(note, model) } label: { Label(tr("Remove from this phone"), systemImage: "trash") }
                        .buttonStyle(PillStyle(kind: .danger)).accessibilityIdentifier("remove-note")
                }
            }
        } else {
            SheetPage(title: tr("Note")) { NoteText(tr("This note is no longer in the list.")) }
        }
    }
}

struct ColoursSheet: View {
    @EnvironmentObject private var model: AppModel
    var body: some View {
        SheetPage(title: tr("What the colours mean")) {
            Group17(flat: true) {
                row(tr("Weak"), tr("Grey-blue"), 10)
                row(tr("Medium"), tr("Yellow, silent"), model.settings.yellow + 0.1)
                row(tr("Strong"), tr("Red, may chime"), model.settings.effectiveRed + 0.1)
                row(tr("Urgent"), tr("Red, full bar, bold outline"), model.settings.urgentLevel + 1)
                row(tr("Idle radio"), tr("Violet, hollow bars"), 24, idle: true)
                row(tr("Strength unknown"), tr("Grey, empty bar"), nil)
                InfoRow(model.frequentWord, sub: tr("Many bursts close together on one channel"), icon: "waveform")
            }
            NoteText(limitsText)
        }
        .accessibilityElement(children: .contain).accessibilityIdentifier("meter-legend")
    }

    private func row(_ name: String, _ text: String, _ db: Double?, idle: Bool = false) -> some View {
        var sample = MeterRow(ch: 0, freqMHz: 0, strength: db, age: 0, hits60: 0, approxTime: false)
        sample.standby = idle
        return HStack(spacing: 14) {
            Meter(row: sample, mini: true, settings: model.settings, style: model.style).frame(width: 20, height: 40)
            RowText(label: name, value: text, strongValue: true)
        }
        .padding(.horizontal, 16).padding(.vertical, 8)
        .accessibilityElement(children: .combine)
    }
}

/// "Add what I saw": later, with a note.
private struct AddNoteSheet: View {
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var router: Router
    @State private var label: Sighting.Label?
    @State private var minutes = 0
    @State private var note = ""
    @State private var duplicate = false

    var body: some View {
        SheetPage(title: tr("Add what I saw")) {
            Segments(label: tr("What"), options: Sighting.Label.allCases.map { (Optional($0), $0.name) }, columns: 3, id: "add", selection: $label)
            Segments(label: tr("When"), options: [0, 1, 2, 5, 10, 30].map { ($0, $0 == 0 ? tr("Now") : tr("{n} min", ["n": $0])) }, columns: 3, id: "when", selection: $minutes)
            Group17(footer: hint) {
                FieldRow(label: tr("Note (optional)"), placeholder: tr("For example: driving towards me"), id: "sighting-note", text: $note)
            }
            Buttons(note: label == nil ? tr("Choose what you saw first.") : duplicate ? tr("Already noted a moment ago") : nil) {
                Button(tr("Save")) { save() }.buttonStyle(PillStyle(kind: .primary)).disabled(label == nil).accessibilityIdentifier("save-sighting")
            }
        }
        .onChange(of: label) { _ in duplicate = false }
        .onChange(of: minutes) { _ in duplicate = false }
    }

    private var hint: String {
        if model.demo { return tr("Demo: nothing is saved.") }
        if minutes > 0 { return tr("Earlier than about 5 seconds ago: a note, without a recording.") }
        if model.unavailable("mark") == nil && model.recordingIsOff { return tr("Recording is off: the note is saved without a recording.") }
        return model.unavailable("mark") == nil ? tr("Now: the Pi also saves a recording.")
            : tr("No connection to the Pi: a note on this phone, without a recording.")
    }

    private func save() {
        guard let label else { return }
        guard model.mark(label, note: note.trimmingCharacters(in: .whitespacesAndNewlines), secondsAgo: TimeInterval(minutes * 60)) else {
            duplicate = true
            UIAccessibility.post(notification: .announcement, argument: tr("Already noted a moment ago"))
            return
        }
        router.showsNotes = true
        router.sheet = nil
        router.say(tr("Note added."))
    }
}
