import Combine
import SwiftUI
import UIKit

/// "Get help": one package with the Pi's logs, for whoever helps.
struct HelpPage: View {
    var open: (PageID) -> Void
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var support: SupportRoute
    @EnvironmentObject private var router: Router
    @State private var choice = "quick"
    @State private var session = ""
    @State private var from = ""
    @State private var to = ""
    @State private var recordings = false
    @State private var phoneLog = true
    @State private var places = false
    @State private var toTeam = true
    @State private var ticket: TeamTicket?
    @State private var package: SupportPackage?
    private let tick = Timer.publish(every: 5, on: .main, in: .common).autoconnect()

    private var team: Bool { toTeam || !support.hasServer }
    private var windowBad: Bool { if case .failure = SupportWords.window(from, to) { return true }; return false }
    private var window: [Int]? { if case .success(let w) = SupportWords.window(from, to) { return w }; return nil }

    private var why: String? {
        if model.demo { return tr("Not in the demo") }
        if let reason = team ? support.teamUnavailable : support.unavailable { return Words.show(reason) }
        if choice != "quick" && support.drives.isEmpty { return tr("The Pi has no drives yet. A Quick check still works.") }
        if choice != "quick" && windowBad { return tr("Check the part of the drive.") }
        return nil
    }

    var body: some View {
        Page(title: tr("Get help"), sub: tr("One zip with the Pi’s logs and its own check, for whoever helps you."), info: info,
             main: MainAction(label: tr("Review and send"), enabled: why == nil && !support.request.busy, note: why, id: "support-create", tap: review)) {
            if !support.request.text.isEmpty || support.progress != nil {
                Group17(footer: support.request.busy ? tr("You can leave this page.") : nil, flat: true) {
                    StateLine(state: support.request)
                    if let progress = support.progress, progress != support.request.text { InfoRow(Words.show(progress)) }
                }
            }
            Group17(tr("What goes in it")) {
                ChoiceRow(label: tr("Package"), options: [
                    .init(value: "quick", label: tr("Quick check"), sub: tr("The last day and the Pi’s own check")),
                    .init(value: "drive", label: tr("One drive"), sub: tr("Its matches, faults and logs")),
                    .init(value: "everything", label: tr("Everything"), sub: tr("Full detail of one drive"))], id: "support-choice", selection: $choice)
                if choice != "quick" && !support.drives.isEmpty {
                    ChoiceRow(label: tr("Drive"), options: support.drives.prefix(8).map { .init(value: $0.session, label: Self.day($0), sub: Self.detail($0)) },
                              id: "support-drive", selection: $session)
                    FieldRow(label: tr("From minute"), placeholder: "0", number: true, id: "support-from", text: $from)
                    FieldRow(label: tr("To minute"), error: windowBad ? tr("Give two minutes after the start, the first smaller, up to 1440") : nil,
                             number: true, id: "support-to", text: $to)
                }
                SwitchRow(label: tr("This phone’s log"), id: "support-log", on: $phoneLog)
                SwitchRow(label: tr("Places and phone data"),
                          sub: places ? tr("Where you drove is in this package") : tr("The separate drive-data file is off"),
                          id: "support-places", on: Binding(get: { places }, set: { if $0 { askPlaces() } else { places = false } }))
                if choice == "everything" {
                    SwitchRow(label: tr("Full recordings"), sub: tr("Can be gigabytes; best on Wi-Fi"), id: "support-recordings", on: $recordings)
                }
                LinkRow(label: tr("Exactly what is in it")) { open(.helpContents) }
            }
            Group17(tr("Who gets it")) {
                if support.hasServer {
                    ChoiceRow(label: tr("Send to"), options: [
                        .init(value: true, label: tr("The Slot17 team"), sub: tr("Straight from the Pi, up to 10 GB")),
                        .init(value: false, label: tr("My own server"), sub: tr("Keeps the newest three"))], id: "support-to-whom", selection: $toTeam)
                } else {
                    InfoRow(tr("Send to"), tr("The Slot17 team"), sub: tr("Straight from the Pi, up to 10 GB"))
                }
            }
            if !support.fileAction.text.isEmpty { Group17(flat: true) { StateLine(state: support.fileAction) } }
            if !support.sent.isEmpty {
                Group17(tr("At the Slot17 team")) {
                    ForEach(support.sent) { t in
                        LinkRow(label: t.code, sub: SupportText.choice(t.choice) + " · " + SupportText.ticket(t)) { ticket = t }
                    }
                }
            }
            if !support.packages.isEmpty {
                Group17(tr("On your server")) {
                    ForEach(support.packages) { p in
                        LinkRow(label: SupportText.choice(p.choice), sub: Words.ago(p.ageSeconds), value: Words.bytes(p.size)) { package = p }
                    }
                }
            }
        }
        .onAppear { support.refresh(); support.refreshSent(); pick(support.drives) }
        .onReceive(tick) { _ in if support.sending { support.refreshSent() } }
        .onChange(of: support.drives) { pick($0) }
        .onChange(of: from) { from = Self.digits($0) }
        .onChange(of: to) { to = Self.digits($0) }
        .sheet(item: $ticket) { TicketSheet(code: $0.code) }
        .sheet(item: $package) { PackageSheet(name: $0.name) }
        .sheet(item: Binding(get: { support.share.map(SharedFile.init) }, set: { if $0 == nil { support.share = nil } })) { ShareSheet(items: [$0.url]) }
    }

    private func pick(_ drives: [DriveRow]) {
        if !drives.contains(where: { $0.session == session }) { session = drives.first?.session ?? "" }
    }

    private static func digits(_ text: String) -> String { String(text.filter { $0.isASCII && $0.isNumber }.prefix(4)) }

    private static func day(_ d: DriveRow) -> String {
        guard let start = d.start.flatMap(SupportWords.parseStart) else { return tr("Start unknown") }
        return Words.day(start) + " " + Words.clock(start)
    }

    private static func detail(_ d: DriveRow) -> String {
        [d.minutes.map { tr("{n} min", ["n": Int($0)]) }, tr("Matches: {n}", ["n": d.matches ?? 0]), tr("Faults: {n}", ["n": d.faults ?? 0])]
            .compactMap { $0 }.joined(separator: " · ")
    }

    private func askPlaces() {
        router.ask = Ask(title: tr("Include the last 24 hours of phone drive data?"),
                         text: tr("This includes settings, alerts, notes and recorded positions with times, even outside the selected drive.") + "\n\n"
                            + tr("Whoever gets the package can see where you were."),
                         choices: [.init(label: tr("Leave it out"), role: .cancel, name: "places-no"),
                                   .init(label: tr("Include it"), name: "places-yes") { places = true }])
    }

    private func review() {
        let drive = support.drives.first { $0.session == session }.map(Self.day)
        var parts = [SupportText.choice(choice)]
        if choice != "quick", let drive { parts.append(drive) }
        if choice != "quick", let window { parts.append(tr("{n} min", ["n": "\(window[0])–\(window[1])"])) }
        if phoneLog { parts.append(tr("This phone’s log")) }
        if choice == "everything" && recordings { parts.append(tr("Full recordings")) }
        if places { parts.append(tr("Places and phone data")) }
        let sends = team
        var text = [parts.joined(separator: "\n")]
        if places { text.append(tr("Whoever gets the package can see where you were.")) }
        if sends && (phoneLog || places) { text.append(tr("This phone sends its own part itself.")) }
        text.append(sends ? tr("Straight from the Pi over its own internet. Only the team can read it. Deleted after 30 days, or sooner when you take it back. You get a code to tell the team.")
            : tr("Your server keeps the newest three packages; an older one is dropped."))
        router.ask = Ask(title: sends ? tr("Send to the Slot17 team?") : tr("Send to your server?"),
                         text: text.joined(separator: "\n\n"),
                         choices: [Ask.cancel(), .init(label: tr("Send"), name: "confirm-send") {
                             support.create(choice: choice, session: choice == "quick" ? nil : session, window: choice == "quick" ? nil : window,
                                            recordings: choice == "everything" && recordings, phoneLog: phoneLog, places: places, toTeam: sends)
                             places = false      // asked for again with every package
                         }])
    }

    private var info: [Explain] {
        [Explain(tr("How it is sent"), tr("The Pi makes the package, so it must be reachable. To the team it goes straight from the Pi over its own internet, without a server of your own. You can leave the page: the status is checked every 5 s, and an interrupted transfer continues where it stopped.")),
         Explain(tr("How long it is kept"), tr("At the team: 30 days, or until you take it back. On your own server: the newest three. Places are off again for every new package.")),
         Explain(tr("Limits"), tr("A package for the team can be 10 GB at most, also when you forward one from your own server. Choose part of a drive or leave the recordings out to make it smaller."))]
    }
}

struct SharedFile: Identifiable {
    let url: URL
    var id: String { url.path }
}

enum SupportText {
    static func choice(_ key: String) -> String {
        switch key {
        case "quick": return tr("Quick check")
        case "drive": return tr("One drive")
        case "everything": return tr("Everything")
        default: return key
        }
    }

    static func ticket(_ t: TeamTicket) -> String {
        switch t.state {
        case "reserved": return tr("Waiting for the Pi to send it")
        case "uploading":
            guard let total = t.total, total > 0 else { return tr("Arriving…") }
            let share = Double(t.size) / Double(total)
            let percent = Int(share * 100)
            return tr("Arriving: {done} of {total} ({n} %)", ["done": Words.bytes(t.size), "total": Words.bytes(total), "n": percent])
        case "checking": return tr("Arrived; the inbox is checking it")
        case "done":
            if let end = t.expires.flatMap({ ISO8601DateFormatter().date(from: $0) }) {
                return tr("With the Slot17 team, {size}. Deleted on {day}", ["size": Words.bytes(t.size), "day": Words.day(end)])
            }
            return tr("With the Slot17 team, {size}", ["size": Words.bytes(t.size)])
        default: return tr("Did not arrive: {why}", ["why": Words.show(t.problem ?? "the Pi could not send it")])
        }
    }
}

/// A package sent straight to the team.
private struct TicketSheet: View {
    let code: String
    @EnvironmentObject private var support: SupportRoute
    @Environment(\.dismiss) private var dismiss
    @State private var asking = false
    @State private var copied = false

    var body: some View {
        SheetPage(title: code) {
            if let t = support.sent.first(where: { $0.code == code }) {
                Group17(flat: true) {
                    InfoRow(tr("What"), SupportText.choice(t.choice))
                    InfoRow(tr("State"), SupportText.ticket(t))
                    InfoRow(tr("Places and phone data"), t.places ? tr("Yes") : tr("No"))
                }
                Group17 {
                    ActionRow(icon: "doc.on.doc", label: tr("Copy the code"), value: copied ? tr("Copied") : nil) { UIPasteboard.general.string = code; copied = true }
                }
                Buttons(note: tr("Deleted 30 days after sending, or when you take it back.")) {
                    if t.state == "failed" { Button(tr("Remove from this list")) { support.forget(t); dismiss() }.buttonStyle(PillStyle(kind: .tonal)) }
                    Button(tr("Take it back")) { asking = true }.buttonStyle(PillStyle(kind: .danger)).disabled(support.fileAction.busy)
                }
                .alert(tr("Take it back?"), isPresented: $asking) {
                    Button(tr("Cancel"), role: .cancel) {}
                    Button(tr("Take it back"), role: .destructive) { support.takeBack(t); dismiss() }
                } message: { Text(tr("It is deleted from the Slot17 team’s inbox at once.")) }
            } else {
                NoteText(tr("This package is no longer listed."))
            }
        }
    }
}

/// A package on the person's own server.
private struct PackageSheet: View {
    let name: String
    @EnvironmentObject private var support: SupportRoute
    @Environment(\.dismiss) private var dismiss
    @State private var forwarding = false
    @State private var deleting = false

    var body: some View {
        if let p = support.packages.first(where: { $0.name == name }) {
            let big = p.size > SupportWords.teamMaxBytes
            SheetPage(title: SupportText.choice(p.choice)) {
                Group17(flat: true) {
                    InfoRow(tr("Size"), Words.bytes(p.size))
                    InfoRow(tr("Made"), Words.ago(p.ageSeconds))
                    InfoRow(tr("This phone’s log"), p.phone.contains { !$0.contains("places") } ? tr("Yes") : tr("No"))
                    InfoRow(tr("Places and phone data"), p.withPlaces ? tr("Yes") : tr("No"))
                    if let code = p.teamCode { InfoRow(tr("Also at the team"), code) }
                }
                StateLine(state: support.fileAction)
                Group17 {
                    // The system's own share sheet comes over the page, so this one closes first.
                    ActionRow(icon: "square.and.arrow.up", label: tr("Share or save…"), enabled: !support.fileAction.busy) { dismiss(); support.shareFile(p) }
                    if p.teamCode == nil {
                        ActionRow(icon: "paperplane", label: tr("Forward to the Slot17 team"), sub: big ? tr("Over the team’s 10 GB limit") : nil,
                                  enabled: !big && !support.fileAction.busy) { forwarding = true }
                    }
                }
                .alert(tr("Send to the Slot17 team?"), isPresented: $forwarding) {
                    Button(tr("Cancel"), role: .cancel) {}
                    Button(tr("Forward")) { support.sendToTeam(p); dismiss() }
                } message: {
                    Text(tr("The team gets its own copy, deleted after 30 days. The copy on your server stays.")
                         + (p.withPlaces ? "\n\n" + tr("Whoever gets the package can see where you were.") : ""))
                }
                Buttons(note: tr("Kept while it is one of the newest three.")) {
                    if p.teamCode != nil {
                        Button(tr("Take back the team’s copy")) { support.takeBack(p); dismiss() }.buttonStyle(PillStyle(kind: .danger)).disabled(support.fileAction.busy)
                    }
                    Button(tr("Delete")) { deleting = true }.buttonStyle(PillStyle(kind: .danger)).disabled(support.fileAction.busy)
                }
                .alert(tr("Delete this package?"), isPresented: $deleting) {
                    Button(tr("Cancel"), role: .cancel) {}
                    Button(tr("Delete"), role: .destructive) { support.delete(p); dismiss() }
                } message: {
                    Text(p.teamCode != nil ? tr("It is deleted from your server and from the Slot17 team’s inbox.") : tr("It is deleted from your server."))
                }
            }
        } else {
            SheetPage(title: tr("Package")) { NoteText(tr("This package is no longer listed.")) }
        }
    }
}

struct HelpContentsPage: View {
    var body: some View {
        Page(title: tr("Exactly what is in it"),
             info: [Explain(tr("Copies"), tr("Each copy of the zip is made without keys, also the one that stays on the Pi. A package you already sent never changes when you change these choices."))]) {
            Group17(tr("Always"), flat: true) {
                InfoRow(tr("The Pi’s own check"), tr("Yes"))
                InfoRow(tr("What went wrong"), tr("Fault list"))
                InfoRow(tr("The Pi’s logs"), tr("Last day, or the drive"))
                InfoRow(tr("Matches of the drive"), tr("Channel, strength, time"))
            }
            Group17(tr("Only if you switch it on"), flat: true) {
                InfoRow(tr("This phone’s log"), tr("On by default"))
                InfoRow(tr("Places and phone data"), tr("Off by default"),
                        sub: tr("The last 24 hours of this phone: settings, alerts, notes and recorded positions with times, also outside the chosen drive."))
                InfoRow(tr("Full recordings"), tr("Off"), sub: tr("Only with Everything. Can be gigabytes."))
            }
            Group17(tr("Never"), flat: true) {
                InfoRow(tr("Keys and passwords"), tr("Left out"))
                InfoRow(tr("Your private link"), tr("Left out"))
                InfoRow(tr("The pairing code"), tr("Left out"))
            }
        }
    }
}
