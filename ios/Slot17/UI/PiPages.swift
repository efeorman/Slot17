import SwiftUI
import UIKit

// The Pi tab: what needs attention first, then the tools.

/// What became of a request, under its button.
struct StateLine: View {
    let state: ActionState
    var id: String?
    var body: some View {
        if !state.text.isEmpty {
            HStack(alignment: .top, spacing: 10) {
                if state.busy { ProgressView() } else {
                    Image(systemName: Theme.symbol(state.level)).foregroundColor(Theme.colour(state.level))
                }
                Text(Words.show(state.text)).foregroundColor(Theme.text).fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 0)
            }
            .font(.subheadline).padding(.horizontal, 16).padding(.vertical, 12)
            .accessibilityElement(children: .combine).accessibilityIdentifier(id ?? "")
        }
    }
}

/// Every check of the route from this phone to the receiver, one line each.
struct CheckRows: View {
    @EnvironmentObject private var model: AppModel
    var withFixes = false
    var body: some View {
        ForEach(model.setupRows) { CheckLine(row: $0, fix: withFixes) }
    }
}

struct CheckLine: View {
    let row: CheckRow
    var fix = true
    var body: some View {
        InfoRow(check: row.level, Words.show(row.name), Words.show(row.text),
                sub: fix && row.level != .ok ? row.fix.map { Words.show($0) } : nil, id: "check-\(row.name)")
    }
}

/// Everything that needs attention, each with its one repair button.
struct Issues: View {
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var router: Router

    static func any(_ model: AppModel) -> Bool {
        model.fault != nil || serverDown(model) || !model.settings.sound || model.soundProblem != nil || refused(model)
            || model.carRows.contains { $0.level == .bad || $0.level == .warn }
    }
    private static func serverDown(_ model: AppModel) -> Bool { model.hasLink && model.isLive && !model.demo && model.chain.first?.level != .ok }
    private static func refused(_ model: AppModel) -> Bool { model.settings.faultNotices && model.noticePermission.hasPrefix("Not allowed") }

    var body: some View {
        if let fault = model.fault {
            Notice(tone: fault.level == .bad ? .bad : fault.level == .warn ? .warn : .info, icon: fault.icon, title: fault.title,
                   text: fault.text + (fault.small.isEmpty ? "" : "\n" + fault.small), button: fault.button, id: "issue-fault") { repair(fault, model, router) }
        }
        if Self.serverDown(model) {
            Notice(tone: .warn, icon: "server.rack", title: tr("The server does not answer"),
                   text: tr("Bluetooth keeps the app live. Logs and drive data wait until it is back."), button: tr("Connection")) {
                router.push(.connection, on: .pi)
            }
        }
        if !model.settings.sound {
            Notice(tone: .warn, icon: "speaker.slash", title: tr("Sound off"), text: tr("The Pi is listening, but this phone stays silent."),
                   button: tr("Turn sound on")) { model.settings.sound = true }
        } else if let problem = model.soundProblem {
            Notice(tone: .warn, icon: "exclamationmark.triangle", title: tr("Sound cannot play"), text: Words.show(problem),
                   button: tr("Sounds")) { router.go(model, .settings, [.sounds]) }
        }
        if Self.refused(model) {
            Notice(tone: .warn, icon: "bell.slash", title: tr("Notifications are not allowed"),
                   text: tr("Faults cannot be shown while the app is in the background."), button: tr("Notifications and faults")) {
                router.go(model, .settings, [.notices])
            }
        }
        // The Pi's own check: its first problem; the rest are a tap away.
        if let first = SetupCheck.first(model.carRows) {
            Notice(tone: first.level == .bad ? .bad : .warn, icon: "cpu", title: Words.show(first.name), text: Words.show(first.text),
                   button: tr("See all checks")) { router.push(.checks, on: .pi) }
        }
    }
}

struct PiPage: View {
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var router: Router

    var body: some View {
        let away = model.piState == nil ? tr("Needs a connection to the Pi") : nil
        Page(title: tr("Pi"), root: true) {
            Issues()
            Group17 {
                if Issues.any(model) {
                    LinkRow(label: tr("See all checks"), id: "setup-check") { open(.checks) }
                } else {
                    LinkRow(icon: "checkmark.circle", tone: Theme.ok, label: model.demo ? tr("Demo: all is well") : tr("All is well"),
                            sub: tr("See all checks"), id: "setup-check") { open(.checks) }
                }
            }
            if model.fault?.title == tr("Connection lost") {
                Group17(tr("What to try, in this order"), flat: true) {
                    InfoRow(tr("1. Switch the ignition on."))
                    InfoRow(tr("2. Wait a minute: the Pi needs that to start."))
                    InfoRow(tr("3. Stay within a few metres, with Bluetooth on."))
                }
            }
            Group17(tr("Tools")) {
                LinkRow(icon: "antenna.radiowaves.left.and.right", label: tr("Connection"), value: model.isLive ? model.routeName : tr("No answer"), id: "connection") { open(.connection) }
                LinkRow(icon: "cpu", label: tr("Health"), value: healthValue, id: "health") { open(.health) }
                LinkRow(icon: "doc.text", label: tr("Logs"), id: "logs") { open(.logs) }
                LinkRow(icon: "lifepreserver", label: tr("Get help"), id: "help") { open(.help) }
            }
            recordingGroup
            Buttons(note: away ?? tr("There is no Start button: the detector starts when the Pi gets power.")) {
                // Above the buttons: below them the tab bar covers it.
                StateLine(state: model.stopAction, id: "stop-status")
                StateLine(state: model.powerOff, id: "status-poweroff")
                Button { askStop() } label: { Label(tr("Stop the detector"), systemImage: "stop.circle") }
                    .buttonStyle(PillStyle(kind: .danger)).disabled(away != nil || model.demo || model.stopAction.busy)
                    .accessibilityIdentifier("stop-detector")
                Button { askPowerOff() } label: { Label(tr("Power off the Pi"), systemImage: "power") }
                    .buttonStyle(PillStyle(kind: .danger)).disabled(model.unavailable("poweroff") != nil || model.powerOff.busy)
                    .accessibilityIdentifier("power-off")
                if away == nil, let why = model.unavailable("poweroff") {
                    Text(Words.show(why)).font(.footnote).foregroundColor(Theme.dim).padding(.horizontal, 16)
                }
            }
        }
    }

    private func open(_ page: PageID) { router.push(page, on: .pi) }

    private var healthValue: String {
        if model.piState == nil { return tr("Unknown") }
        return model.piState?.detector.state == "running" && !model.receiverQuiet ? tr("OK") : tr("Look here")
    }

    private var recordingGroup: some View {
        let why = model.recordingUnavailable
        return Group17(tr("Recording"), footer: tr("Matches, notes and faults are always saved. The detector keeps running when you change this.")) {
            SwitchRow(label: tr("Save recordings on the Pi"),
                      sub: why.map { Words.show($0) } ?? (model.recordingWanted != nil ? tr("Waiting for the Pi, up to one day") : tr("Only needed to study signals or find a fault")),
                      enabled: why == nil, busy: model.recordingAction.busy, id: "setting-recording",
                      on: Binding(get: { model.recordingShown }, set: { model.setRecording($0) }))
            StateLine(state: model.recordingAction, id: "status-recording")
            recording
        }
    }

    private var recording: some View {
        let why = model.unavailable("mark") ?? (model.recordingIsOff ? "Recording is off" : nil)
        let last = model.sightings.first { $0.isRecordingRequest && Date().timeIntervalSince($0.seenAt) < 30 }
        let busy = last?.needsSending ?? false
        return ActionRow(icon: "record.circle", label: tr("Save a recording now"),
                         sub: why.map { Words.show($0) } ?? last.map { model.noteState($0).text } ?? tr("3 seconds before and after now"),
                         busy: busy, enabled: why == nil, id: "save-recording") {
            model.mark(.unknown, note: "saved from the Pi screen", recording: true)
            router.say(tr("Recording requested. It is listed under History, What I saw."))
        }
    }

    private func askStop() {
        router.ask = Ask(title: tr("Stop the detector?"),
                         text: tr("The Pi stops listening, and after this the app cannot reach the Pi.") + "\n\n"
                            + tr("It cannot be started from this phone: it starts again when the ignition goes off and on."),
                         choices: [Ask.cancel(), .init(label: tr("Stop the detector"), role: .destructive, name: "confirm-stop") { model.requestStop() }])
    }

    private func askPowerOff() {
        router.ask = Ask(title: tr("Power off the Pi?"),
                         text: tr("The Pi shuts down safely. The connection is lost a few seconds later.") + "\n\n"
                            + tr("It comes back only when the ignition goes off and on again. It cannot be switched on from the phone."),
                         choices: [Ask.cancel(), .init(label: tr("Power off"), role: .destructive, name: "confirm-power-off") { model.requestPowerOff() }])
    }
}

struct ChecksPage: View {
    @EnvironmentObject private var model: AppModel

    var body: some View {
        let why = model.unavailable("doctor")
        Page(title: tr("All checks")) {
            Group17(tr("From this phone to the receiver"), flat: true) { CheckRows(withFixes: true) }
            Group17(tr("The Pi’s own check"), footer: model.piState?.doctor.map { tr("Checked {x}", ["x": Words.ago($0.age)]) }, flat: true) {
                ForEach(model.carRows) { CheckLine(row: $0) }
            }
            Buttons(note: why.map { Words.show($0) }) {
                Button { model.requestDoctor() } label: { Label(tr("Check again"), systemImage: "arrow.clockwise") }
                    .buttonStyle(PillStyle(kind: .tonal)).disabled(why != nil || model.doctorAction.busy).accessibilityIdentifier("check-again")
                StateLine(state: model.doctorAction, id: "status-doctor")
            }
        }
    }
}

// MARK: Connection

struct ConnectionPage: View {
    var open: (PageID) -> Void
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var bluetooth: BluetoothRoute

    var body: some View {
        Page(title: tr("Connection"), info: [Explain(tr("Two ways to reach the Pi"),
            tr("Bluetooth goes straight from the Pi to this phone, also without internet. A private link goes through your server."),
            tr("With both, the app takes whichever answers first. If the server fails but Bluetooth works, the app simply stays live."))]) {
            Group17(tr("In use now"), flat: true) {
                InfoRow(tr("Phone to Pi"), model.isLive ? model.routeName : tr("None"),
                        sub: model.isLive ? nil : model.lastContact.map { tr("Last contact {t}.", ["t": Words.clock($0)]) })
                InfoRow(tr("Pi to the internet"), model.piState?.link.map(NetworkWords.via) ?? tr("Unknown"))
            }
            Group17(tr("Routes")) {
                LinkRow(icon: "antenna.radiowaves.left.and.right", label: tr("Bluetooth"),
                        value: bluetooth.paired ? (bluetooth.overBluetooth ? tr("Connected") : tr("Paired")) : tr("Not paired"), id: "bluetooth") { open(.bluetooth) }
                LinkRow(icon: "link", label: tr("Private link"), value: linkValue, id: "edit-link") { open(.link) }
            }
            Group17 {
                LinkRow(label: tr("Network details"), value: model.phoneRoundTripMS.map { "\(Int($0)) ms" }, id: "network-details") { open(.network) }
            }
            if !model.demo {
                Buttons { Button(tr("Reconnect")) { model.reconnect() }.buttonStyle(PillStyle(kind: .tonal)) }
            }
        }
    }

    private var linkValue: String {
        if !model.hasLink { return tr("Not set up") }
        return model.chain.first?.level == .ok ? tr("Answers") : tr("No answer")
    }
}

struct BluetoothPage: View {
    var open: (PageID) -> Void
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var bluetooth: BluetoothRoute
    @EnvironmentObject private var router: Router
    @State private var name = ""
    @State private var problem: String?

    var body: some View {
        let cannot = (bluetooth.unavailable != nil && !bluetooth.overBluetooth) || bluetooth.carAction.busy
        Page(title: tr("Bluetooth"), info: info) {
            Group17(flat: true) {
                InfoRow(tr("This phone"), Words.show(bluetooth.phoneText), icon: "iphone")
                InfoRow(tr("On the Pi"), Words.show(BluetoothWords.car(bluetooth.onCar)), sub: bluetooth.onCarIsOld.map(old), icon: "cpu")
            }
            Group17 {
                if bluetooth.paired {
                    SwitchRow(label: tr("Use Bluetooth on this phone"), sub: model.demo ? tr("Not in the demo") : tr("Off: only the private link is used"),
                              enabled: !model.demo, id: "bluetooth-phone", on: Binding(get: { bluetooth.use }, set: { bluetooth.setUse($0) }))
                }
                SwitchRow(label: tr("Bluetooth on the Pi"), sub: bluetooth.unavailable.flatMap { cannot ? Words.show($0) : nil } ?? tr("The Pi’s own switch"),
                          enabled: !cannot, busy: bluetooth.carAction.busy, id: "setting-bluetooth-car",
                          on: Binding(get: { bluetooth.shownOn }, set: { setCar($0) }))
                StateLine(state: bluetooth.carAction)
            }
            if bluetooth.onCar?.phonesPair == true {
                Notice(tone: .warn, icon: "exclamationmark.triangle", title: tr("The Pi asks for a code at every connection"),
                       text: tr("Run the Pi’s setup once more with Bluetooth, forget the Pi in the phone’s Bluetooth settings, and pair again here."))
            }
            Group17(tr("Name of the Pi")) {
                InfoRow(tr("Name phones show"), bluetooth.onCar?.name ?? "Slot17")
                FieldRow(label: tr("New name"), mono: true, error: problem, id: "bluetooth-name", text: $name)
                ActionRow(label: tr("Rename"), enabled: !cannot && !name.trimmingCharacters(in: .whitespaces).isEmpty) {
                    problem = bluetooth.rename(name).map { _ in
                        tr("1 to 20 characters: letters, digits, spaces, dot, underscore and dash, starting with a letter or digit.")
                    }
                    if problem == nil { name = "" }
                }
            }
            Group17 { LinkRow(label: bluetooth.paired ? tr("Pairing code, or pair again") : tr("Pair with Bluetooth"), id: "bluetooth-pairing") { open(.pairing) } }
            if bluetooth.paired {
                Buttons(note: model.demo ? tr("Not in the demo") : nil) {
                    Button(tr("Remove this Pi from the phone")) { askRemove() }.buttonStyle(PillStyle(kind: .danger)).disabled(model.demo).accessibilityIdentifier("bluetooth-remove")
                }
            }
        }
        .onChange(of: name) { _ in problem = nil }
    }

    private func old(_ text: String) -> String {
        let age = model.carStateAge ?? .infinity
        return age.isFinite ? tr("As the Pi last reported, {x}", ["x": Words.ago(age)]) : tr("As the Pi last reported")
    }

    /// Off can cut the only route, and then nothing on this phone can switch it on again.
    private func setCar(_ on: Bool) {
        guard !on, bluetooth.overBluetooth, model.chain.first?.level != .ok else { return bluetooth.setOnCar(on) }
        router.ask = Ask(title: tr("Switch Bluetooth on the Pi off?"),
                         text: tr("Bluetooth is the only working route now. Without a server it can only be switched on again at the Pi itself."),
                         choices: [Ask.cancel(), .init(label: tr("Switch off"), role: .destructive) { bluetooth.setOnCar(false) }])
    }

    private func askRemove() {
        router.ask = Ask(title: tr("Remove {name}?", ["name": bluetooth.onCar?.name ?? "Slot17"]),
                         text: tr("This phone forgets the Pi. Other phones stay paired. You need the pairing code to pair again.") + "\n\n"
                            + (model.hasLink ? tr("The private link keeps the app connected.") : tr("This is the only route to the Pi, so the app goes back to the first screen.")),
                         choices: [Ask.cancel(), .init(label: tr("Remove"), role: .destructive, name: "confirm-remove") {
                             bluetooth.remove()
                             router.say(tr("The Pi is removed from this phone."))
                         }])
    }

    private var info: [Explain] {
        [Explain(tr("What goes over Bluetooth"), tr("Readings, notes, logs and Pi commands, also without internet. Switching Bluetooth on the Pi on for the first time goes through the server.")),
         Explain(tr("The name"), tr("1 to 20 characters: letters, digits, spaces, dot, underscore and dash, starting with a letter or digit.")),
         Explain(tr("If pairing keeps asking"), tr("Older Pi software asks to confirm a code at every connection. Run the Pi’s setup once more with Bluetooth, forget the Pi in the phone’s Bluetooth settings, and pair again here."))]
    }
}

struct PairingPage: View {
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var bluetooth: BluetoothRoute
    @EnvironmentObject private var router: Router
    @State private var typed = ""
    @State private var problem: String?
    @State private var copied = false

    var body: some View {
        let empty = typed.trimmingCharacters(in: .whitespaces).isEmpty
        Page(title: tr("Pair with Bluetooth"), info: info,
             main: MainAction(label: bluetooth.pairing.busy ? tr("Pairing…") : tr("Pair"),
                              enabled: !empty && !bluetooth.pairing.busy && bluetooth.phoneUnavailable == nil && !model.demo,
                              note: model.demo ? tr("Not in the demo") : bluetooth.phoneUnavailable.map { Words.show($0) }, id: "bluetooth-use-code", tap: pair)) {
            if !bluetooth.pairing.text.isEmpty { Group17(flat: true) { StateLine(state: bluetooth.pairing, id: "bluetooth-pairing-status") } }
            Group17(tr("Pairing code"), footer: tr("Shown at the end of the Pi’s setup.")) {
                FieldRow(label: tr("Code from the Pi"), placeholder: "XXXX-XXXX-XXXX-…", mono: true, error: problem, id: "bluetooth-typed-code", text: $typed)
            }
            if bluetooth.feed.key != nil || model.hasLink {
                let why = bluetooth.setUpUnavailable
                Group17(tr("Without typing a code")) {
                    ActionRow(icon: bluetooth.feed.key != nil ? "key" : "server.rack",
                              label: bluetooth.paired ? tr("Pair again") : bluetooth.feed.key != nil ? tr("Pair with the code on this phone") : tr("Get the first key through your server"),
                              sub: model.demo ? tr("Not in the demo") : why.map { Words.show($0) }, enabled: why == nil && !bluetooth.pairing.busy, id: "bluetooth-set-up") { bluetooth.startPairing() }
                }
            }
            Group17(tr("No code yet?"), footer: bluetooth.code == nil ? nil : tr("Write it on the Pi, then pair with it here.")) {
                if let code = bluetooth.code {
                    Text(code).font(.title3.monospaced().weight(.semibold)).foregroundColor(Theme.text).textSelection(.enabled)
                        .environment(\.layoutDirection, .leftToRight)
                        .padding(16).frame(maxWidth: .infinity, alignment: .leading).accessibilityIdentifier("bluetooth-code")
                    ActionRow(icon: "doc.on.doc", label: tr("Copy"), value: copied ? tr("Copied") : nil) {
                        UIPasteboard.general.setItems([["public.utf8-plain-text": code]],
                                                      options: [.localOnly: true, .expirationDate: Date().addingTimeInterval(600)])
                        copied = true
                    }
                    ShareLink(item: "bluetooth_code=" + code) {
                        RowText(icon: "square.and.arrow.up", tone: Theme.accent, label: tr("Share…"), labelColour: Theme.accent).rowShape()
                    }
                }
                ActionRow(icon: "plus", label: bluetooth.code == nil ? tr("Make a code on this phone") : tr("Make a new code"),
                          enabled: bluetooth.phoneUnavailable == nil && !bluetooth.pairing.busy && !model.demo, id: "bluetooth-make-code") { make() }
            }
        }
        .onChange(of: typed) { _ in problem = nil }
    }

    private func pair() {
        if let why = bluetooth.useCode(typed) {
            problem = Words.show(why)
        } else {
            typed = ""
        }
    }

    private func make() {
        guard bluetooth.code != nil || bluetooth.paired else { bluetooth.makeCode(); return }
        router.ask = Ask(title: tr("Make a new pairing code?"),
                         text: tr("This phone’s key is replaced, so a current pairing ends. The Pi and any other phone then need the new code too."),
                         choices: [Ask.cancel(), .init(label: tr("Make a new code"), role: .destructive, name: "confirm-new-code") {
                             copied = false
                             bluetooth.makeCode()
                         }])
    }

    private var info: [Explain] {
        [Explain(tr("Where the code comes from"), tr("The Pi’s setup shows the code at the end. It is also the line bluetooth_code= in slot17.txt on the Pi’s card."),
                 tr("A code is 27 letters and digits in groups of four. You can paste the whole line from slot17.txt; spaces and dashes do not matter.")),
         Explain(tr("A code made on this phone"), tr("Making a code replaces this phone’s key, so a current pairing ends. Write the new code in slot17.txt before the Pi’s first start, or type it when the Pi’s setup asks. The code never goes over the air.")),
         Explain(tr("Good to know"), tr("Pairing needs iOS 18 or later, and the Pi switched on and nearby. If you swipe the app away, open it again before you drive."),
                 tr("A copied code stays on this iPhone and is cleared after 10 minutes."))]
    }
}

struct LinkPage: View {
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var bluetooth: BluetoothRoute
    @EnvironmentObject private var router: Router
    @Environment(\.dismiss) private var dismiss
    @State private var text = ""
    @State private var problem: String?

    private var typed: String { text.trimmingCharacters(in: .whitespacesAndNewlines) }

    var body: some View {
        Page(title: tr("Private link"), info: info,
             main: MainAction(label: tr("Save"), enabled: !typed.isEmpty, id: "save-link", tap: save)) {
            if model.hasLink {
                Group17(tr("In use"), flat: true) {
                    InfoRow(tr("Server"), model.linkHost)
                    InfoRow(check: model.chain.first?.level ?? .idle, tr("Answer"), Words.show(model.chain.first?.detail ?? ""))
                    if !model.linkIsHttps { InfoRow(check: .warn, tr("Encryption"), tr("None (plain HTTP)")) }
                }
            }
            Group17(model.hasLink ? tr("New link") : tr("Link from your server"), footer: tr("It holds a key: treat it like a password.")) {
                FieldRow(label: tr("Private link"), placeholder: "https://…/?key=…", mono: true, error: problem, id: "link-field", text: $text)
                ActionRow(icon: "doc.on.clipboard", label: tr("Paste")) { text = UIPasteboard.general.string ?? "" }
                if typed.lowercased().hasPrefix("http://") { InfoRow(check: .warn, tr("Plain HTTP"), tr("Not encrypted")) }
            }
            if model.hasLink {
                Buttons {
                    Button(tr("Remove the link from this phone")) { askRemove() }.buttonStyle(PillStyle(kind: .danger)).accessibilityIdentifier("remove-link")
                }
            }
        }
        .onChange(of: text) { _ in problem = nil }
        .onDisappear { text = "" }
    }

    private func save() {
        let first = !model.hasLink && !bluetooth.paired
        if let why = model.setLink(typed) {
            problem = why.hasPrefix("That is not") ? tr("This is not a private link. It looks like https://your-server/?key=…") : Words.show(why)
            return
        }
        text = ""
        router.say(tr("Private link saved."))
        if first { router.home(); model.tab = .live } else { dismiss() }
    }

    private func askRemove() {
        router.ask = Ask(title: tr("Remove the private link?"),
                         text: tr("It is removed from this phone only. The server and the Pi keep working.") + "\n\n"
                            + (bluetooth.paired ? tr("Bluetooth keeps the app connected.") : tr("This is the only route to the Pi, so the app goes back to the first screen.")),
                         choices: [Ask.cancel(), .init(label: tr("Remove"), role: .destructive, name: "confirm-remove") {
                             model.removeLink()
                             router.say(tr("Private link removed from this phone."))
                         }])
    }

    private var info: [Explain] {
        [Explain(tr("Where to find it"), tr("The link is on your server’s setup page, and it is the address you open the web page with. It looks like https://your-server/?key=… A hosted server and your own give you the same kind of link.")),
         Explain(tr("Where it is kept"), tr("In the Keychain on this iPhone."), tr("With plain HTTP everything sent to the server, power off included, is not encrypted.")),
         Explain(tr("Both together"), tr("You can use Bluetooth and a private link together. The app takes whichever answers first, and stays live when one of them fails."))]
    }
}

enum NetworkWords {
    static func via(_ link: PiLink) -> String {
        switch link.via {
        case "4G stick"?: return "4G"
        case "Wi-Fi"?: return "Wi-Fi"
        case "cable"?: return tr("Network cable")
        case "none"?: return tr("None")
        default: return link.via ?? tr("Unknown")
        }
    }

    static func strength(_ english: String) -> String {
        switch english {
        case "good": return tr("good")
        case "fair": return tr("fair")
        case "weak": return tr("weak")
        default: return tr("very weak")
        }
    }
}

struct NetworkPage: View {
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var bluetooth: BluetoothRoute

    var body: some View {
        let link = model.piState?.link
        Page(title: tr("Network details"), sub: model.isLive ? nil : tr("Nothing here is live."),
             info: [Explain(tr("About these figures"), tr("With Bluetooth and a private link the app counts which route delivers a reading first."))]) {
            Group17(tr("Routes"), flat: true) {
                InfoRow(tr("Phone to Pi"), model.isLive ? model.routeName : tr("None"))
                InfoRow(tr("Phone to server"), !model.hasLink ? tr("No private link") : model.phoneRoundTripMS.map { tr("{n} ms there and back", ["n": Int($0)]) } ?? tr("No answer"))
                if let link { InfoRow(tr("Pi to server"), [NetworkWords.via(link), link.device].compactMap { $0 }.joined(separator: " · ")) }
            }
            Group17(tr("Which route was first"), flat: true) {
                if bluetooth.stats.compared {
                    InfoRow(tr("Bluetooth first"), "\(bluetooth.stats.bluetoothFirst)")
                    InfoRow(tr("Server first"), "\(bluetooth.stats.serverFirst)")
                    InfoRow(tr("Bluetooth only"), "\(bluetooth.stats.bluetoothOnly)")
                    if let lead = bluetooth.stats.medianLead { InfoRow(tr("Typical lead of Bluetooth"), Words.number(lead, 2) + " s") }
                } else {
                    InfoRow(tr("Comparison"), tr("Needs both routes"))
                }
            }
            if let link {
                Group17(tr("The Pi’s internet"), flat: true) {
                    if let ms = link.medianMS { InfoRow(tr("Uploads, typical"), "\(Int(ms)) ms") }
                    if let ms = link.slowestMS { InfoRow(tr("Uploads, slowest"), "\(Int(ms)) ms") }
                    if let sent = link.pushes {
                        InfoRow(tr("Sent / failed"), "\(Int(sent)) / \(Int(link.failed ?? 0))")
                        InfoRow(tr("Over another network"), "\(Int(link.failovers ?? 0))")
                    }
                    let others = (link.networks ?? []).dropFirst()
                    InfoRow(tr("Fallback route"), others.isEmpty ? tr("None") : others.joined(separator: ", "))
                    if let dbm = link.wifiDBm { InfoRow("Wi-Fi", "\(Int(dbm)) dBm, " + NetworkWords.strength(SignalWords.wifi(dbm))) }
                    if let synced = link.clockSynced { InfoRow(tr("Clock"), synced ? tr("Set from the network") : tr("Not set yet")) }
                }
                if let stick = link.stick { Group17(tr("4G stick"), flat: true) { modem(stick) } }
            } else {
                NoteText(model.piState == nil ? tr("No data from the Pi right now.") : tr("This Pi’s software does not send connection details."))
            }
        }
    }

    @ViewBuilder private func modem(_ s: PiLink.Stick) -> some View {
        if s.connected == false {
            InfoRow(tr("Network"), tr("No data session"), sub: s.downS.map { tr("For {x}", ["x": Words.span($0)]) })
        } else {
            InfoRow(tr("Network"), [s.network, s.provider].compactMap { $0 }.joined(separator: " · ").ifEmpty(tr("Connected")))
        }
        if let bars = s.bars { InfoRow(tr("Signal"), "\(Int(bars))", icon: "cellularbars") }
        if let rsrp = s.rsrp { InfoRow(tr("Received power"), "\(Int(rsrp)) dBm, " + NetworkWords.strength(SignalWords.rsrp(rsrp))) }
        if let rsrq = s.rsrq, let snr = s.snr { InfoRow(tr("Signal quality"), "RSRQ \(Int(rsrq)) dB, SNR " + Words.number(snr, 1) + " dB") }
        if let ping = s.pingMS {
            InfoRow(tr("Ping, typical / worst"), "\(Int(ping)) ms / " + (s.pingWorstMS.map { "\(Int($0)) ms" } ?? "–"))
            InfoRow(tr("Lost pings"), "\(Int(s.pingLost ?? 0))")
        }
        if let roaming = s.roaming { InfoRow(tr("Roaming"), roaming ? tr("Yes") : tr("No")) }
        if let cell = s.cell { InfoRow(tr("Cell"), cell) }
    }
}

// MARK: Health

struct HealthPage: View {
    @EnvironmentObject private var model: AppModel

    var body: some View {
        Page(title: tr("Health"), sub: model.piState == nil && model.carStateNow != nil ? model.lastContact.map { tr("From {t}, the last contact. Nothing here is live.", ["t": Words.clock($0)]) } : nil,
             info: [Explain(tr("Reading these figures"),
                            tr("The peak level cannot tell you whether the antenna is connected, and a low noise floor alone does not prove a loose antenna."),
                            tr("“Listening for” is estimated from the pieces analysed. Load is the Pi’s 1-minute load average."))]) {
            if let state = model.piState ?? model.carStateNow {
                notices(state.detector)
                figures(state)
            } else {
                NoteText(tr("No data from the Pi right now."))
                    .accessibilityIdentifier("no-pi-data")
            }
        }
    }

    @ViewBuilder private func notices(_ d: DetectorState) -> some View {
        if (d.reasons ?? []).contains(where: { $0.contains("undervoltage") }) {
            Notice(tone: .warn, icon: "bolt.trianglebadge.exclamationmark", title: tr("Power supply too weak"),
                   text: tr("When parked, check the charger and its cable."))
        }
        if model.receiverQuiet {
            Notice(tone: .warn, icon: "exclamationmark.triangle", title: tr("Very little signal"),
                   text: tr("If you receive nothing, check the antenna and its cable when parked. A quiet place can look the same."))
        }
        if let newer = model.piUpdate {
            Notice(tone: .info, icon: "arrow.down.circle", title: tr("Pi software {v} is available", ["v": newer]),
                   text: tr("Run the installer again to update the Pi. Signed updates from your own server install by themselves."), id: "pi-update")
        }
    }

    @ViewBuilder private func figures(_ state: PiState) -> some View {
        let d = state.detector, pi = state.pi
        Group17(tr("Faults"), flat: true) {
            InfoRow(tr("Now"), (d.reasons ?? []).filter { !$0.isEmpty }.map { Words.show($0) }.joined(separator: ", ").ifEmpty(tr("None")))
            InfoRow(tr("Detector"), Words.show(model.chain.first { $0.id == "detector" }?.detail ?? tr("Unknown")))
        }
        Group17(tr("This drive"), flat: true) {
            if let s = pi?.sessionSeconds { InfoRow(tr("Listening for"), tr("about {x}", ["x": Words.span(s)])) }
            if let n = d.windows { InfoRow(tr("Pieces analysed"), "\(n)") }
            if let n = d.hits { InfoRow(tr("Possible signals"), "\(n)") }
            if let n = d.unchecked { InfoRow(tr("Not checked"), "\(n)") }
            if let n = d.partial { InfoRow(tr("Partly checked"), "\(n)") }
            if let n = pi?.droppedSamples { InfoRow(tr("Dropped samples"), String(format: "%.0f", n)) }
        }
        Group17(tr("Receiver"), flat: true) {
            if let peak = d.inputPeak { InfoRow(tr("Peak level"), tr("{n} counts", ["n": Int(peak)])) }
            if let floor = d.floorDB {
                InfoRow(tr("Noise floor"), Words.number(floor, 1) + " dB",
                        sub: model.style.floorQuiet.map { tr("{n} dB above the receiver alone", ["n": Words.number(max(0, floor - $0), 1)]) })
            }
            if let percent = model.interferencePercent { InfoRow(tr("Interference, last minute"), "\(Int(percent.rounded())) %") }
        }
        if let pi {
            Group17(tr("The Pi"), flat: true) {
                if let v = pi.temperature { InfoRow(tr("Temperature"), Words.number(v, 1) + " °C") }
                if let v = pi.load { InfoRow(tr("Load, 1 min average"), Words.number(v, 2)) }
                if let v = pi.diskFreeGB { InfoRow(tr("Free disk"), Words.number(v, 1) + " GB") }
                if let v = pi.memFreeMB { InfoRow(tr("Free memory"), Words.number(v / 1000, 1) + " GB") }
                if let v = pi.uptime { InfoRow(tr("Switched on for"), Words.span(v)) }
            }
        } else {
            NoteText(tr("This Pi has older software, so it sends less detail."))
        }
        Group17(tr("Software"), flat: true) {
            InfoRow(tr("Pi software"), state.software ?? "–")
            if let update = state.update, update.state != "off" { InfoRow(tr("Update state"), Words.show(Format.software(update))) }
        }
    }
}

// MARK: Logs

struct LogsPage: View {
    var open: (PageID) -> Void
    @State private var sharing: SharedFile?
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var router: Router

    var body: some View {
        let why = model.demo ? tr("Not in the demo") : model.hasLink ? nil : tr("Needs a private link")
        let collect = model.unavailable("logs")
        Page(title: tr("Logs"), info: [
            Explain(tr("Where things are"), tr("Alerts are under History, Sounds. With a private link, alerts, notes and any recorded places go to your server automatically after a drive. If needed, the app sends them the next time you open it.")),
            Explain(tr("What the phone log holds"), tr("App start and version, connection changes, sound output and problems, each alert with its sound or the reason for silence, notes, commands to the Pi and their answers. Logs are always in English."))]) {
            Group17(tr("This phone")) {
                LinkRow(icon: "list.bullet.rectangle", label: tr("Diagnostics"), id: "diagnostics") { open(.diagnostics) }
                LinkRow(icon: "doc.text", label: tr("Recent events"), id: "recent-events") { open(.recentEvents) }
                ActionRow(icon: "paperplane", label: tr("Send the app log"), sub: why, busy: model.logUpload.busy, enabled: why == nil, id: "send-app-log") { model.uploadAppLog() }
                StateLine(state: model.logUpload, id: "log-upload-status")
                ActionRow(icon: "map", label: tr("Send drive data"), sub: why ?? tr("Alerts, notes and places"), busy: model.driveUpload.busy, enabled: why == nil, id: "send-drive-data") { model.uploadDriveData() }
                StateLine(state: model.driveUpload, id: "drive-upload-status")
                ActionRow(icon: "square.and.arrow.up", label: tr("Share the app log…"), id: "share-app-log") {
                    model.appLogToShare { sharing = $0.map(SharedFile.init) }
                }
            }
            Group17(tr("The Pi")) {
                ActionRow(icon: "tray.and.arrow.down", label: tr("Collect the Pi’s logs"),
                          sub: collect.map { Words.show($0) } ?? (model.bluetooth.canReceiveFiles ? tr("Over Bluetooth, to this phone") : tr("To your server")),
                          busy: model.piLogs.busy, enabled: collect == nil, id: "collect-pi-logs") { model.requestPiLogs() }
                StateLine(state: model.piLogs, id: "status-logs")
                ForEach(model.phonePiLogs) { log in
                    LinkRow(icon: "doc.text", label: tr("From the Pi, over Bluetooth"),
                            value: Words.bytes(Int64(log.size)) + " · " + Words.ago(Date().timeIntervalSince(log.at)), id: "phone-pi-log-row") { open(.phonePiLog(log.name)) }
                }
            }
            Group17(tr("Your server")) {
                if model.hasLink {
                    ActionRow(icon: "arrow.clockwise", label: tr("Refresh the list"), id: "refresh-server-logs") { model.refreshServerLogs() }
                    if !model.serverLogsNote.isEmpty { InfoRow(Words.show(model.serverLogsNote)) }
                    ForEach(model.serverLogs) { entry in
                        LinkRow(icon: entry.name.hasPrefix("pi-") ? "cpu" : "iphone",
                                label: entry.name.hasPrefix("pi-") ? tr("From the Pi") : tr("From this app"),
                                value: Words.bytes(Int64(entry.size)) + " · " + Words.ago(entry.ageSeconds), id: "server-log:" + entry.name) { open(.serverLog(entry.name)) }
                    }
                } else {
                    InfoRow(tr("No server"), tr("Add a private link"))
                }
            }
            Buttons {
                Button(tr("Clear the phone log")) { askClear() }.buttonStyle(PillStyle(kind: .danger)).accessibilityIdentifier("clear-log")
            }
        }
        .onAppear { model.refreshServerLogs() }
        .sheet(item: $sharing) { ShareSheet(items: [$0.url]) }
    }

    private func askClear() {
        router.ask = Ask(title: tr("Clear the phone log?"), text: tr("It is removed from this phone. Copies already sent to your server or the team stay there."),
                         choices: [Ask.cancel(), .init(label: tr("Clear"), role: .destructive, name: "confirm-clear") {
                             model.clearLocalLog()
                             router.say(tr("Phone log cleared."))
                         }])
    }
}

struct DiagnosticsPage: View {
    @EnvironmentObject private var model: AppModel
    var body: some View {
        Page(title: tr("Diagnostics"), sub: tr("What the app knows right now."),
             info: [Explain(tr("What this is for"), tr("These lines go into the phone log and into a support package, so whoever helps you sees the same. They stay in English."))]) {
            Group17(flat: true) {
                ForEach(Array(model.diagnostics.enumerated()), id: \.offset) { _, row in InfoRow(row.0, row.1) }
            }
            .environment(\.layoutDirection, .leftToRight)
        }
    }
}

struct RecentEventsPage: View {
    @EnvironmentObject private var model: AppModel
    var body: some View {
        Page(title: tr("Recent events"), sub: tr("This phone, newest first.")) {
            Group17 { LogText(text: model.logLines.suffix(60).reversed().joined(separator: "\n").ifEmpty("–")) }
        }
    }
}

struct LogFilePage: View {
    let name: String
    let onServer: Bool
    @EnvironmentObject private var model: AppModel
    @State private var log: AppModel.LoadedLog?

    var body: some View {
        Page(title: onServer && !name.hasPrefix("pi-") ? tr("From this app") : tr("From the Pi"), sub: name) {
            switch log {
            case .loaded(let text, let file, let cut)?:
                if cut { NoteText(tr("Only the first part is shown here. Share sends the whole log.")) }
                Group17 { LogText(text: text, id: "server-log-text") }
                Buttons {
                    ShareLink(item: file) { Label(tr("Share…"), systemImage: "square.and.arrow.up") }.buttonStyle(PillStyle(kind: .tonal))
                }
            case .failed(let why)?: NoteText(Words.show(why))
            case nil: NoteText(tr("Loading…"))
            }
        }
        .onAppear { if log == nil { model.loadLog(name, onServer: onServer) { log = $0 } } }
    }
}
