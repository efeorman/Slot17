import SwiftUI
import UIKit

struct SettingsPage: View {
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var start: AppStart
    @EnvironmentObject private var router: Router

    var body: some View {
        let s = model.settings
        Page(title: tr("Settings"), root: true) {
            Group17(tr("Alerts")) {
                row("speaker.wave.2", tr("Sounds"), s.sound ? tr("On") + " · \(Int((s.volume * 100).rounded())) %" : tr("Off"), .sounds, "sounds")
                row("slider.horizontal.3", tr("Signal levels"), tr("Chime from {n} dB", ["n": Int(s.red)]), .levels, "levels")
                row("bell", tr("Notifications and faults"), !s.faultNotices ? tr("Off") : model.noticePermission.hasPrefix("Not allowed") ? tr("Not allowed") : tr("Faults on"), .notices, "notices")
            }
            Group17(tr("This phone")) {
                row("sun.max", tr("Screen and battery"), SleepWords.name(s.autoSleepMinutes), .screen, "screen")
                row("lock", tr("Lock Screen and car"), s.liveActivity ? tr("On") : tr("Off"), .lock, "lock")
                row("mappin.and.ellipse", tr("Location"), model.recordsPlaces ? tr("On") : tr("Off"), .location, "location")
                row("globe", tr("Language"), start.choice == nil ? tr("Phone language") : start.language.name, .language, "language")
            }
            Group17(tr("Pi and app")) {
                LinkRow(icon: "antenna.radiowaves.left.and.right", label: tr("Connection to the Pi"), value: model.isLive ? model.routeName : tr("No answer"),
                        id: "page-connection") { router.go(model, .pi, [.connection]) }
                row("play.circle", tr("Demo"), model.demo ? tr("On") : tr("Off"), .demo, "demo")
                row("info.circle", tr("About and updates"), model.appUpdate != nil || model.piUpdate != nil ? tr("Update available") : nil, .about, "about")
            }
        }
    }

    private func row(_ icon: String, _ label: String, _ value: String?, _ page: PageID, _ id: String) -> LinkRow {
        LinkRow(icon: icon, label: label, value: value, id: "page-" + id) { router.push(page, on: .settings) }
    }
}

enum SleepWords {
    static func name(_ minutes: Int) -> String {
        switch minutes {
        case 0: return tr("Never")
        case 120: return tr("After 2 h")
        default: return tr("After {n} min", ["n": minutes])
        }
    }
}

struct SoundsPage: View {
    @EnvironmentObject private var model: AppModel

    private var red: Int { Int(model.settings.effectiveRed) }
    private var urgent: Int { Int(model.settings.urgentLevel) }

    var body: some View {
        let s = model.settings
        Page(title: tr("Sounds"), info: info) {
            Group17 {
                SwitchRow(label: tr("Sound"), sub: tr("Off: no chimes and no beeps"), id: "setting-sound", on: $model.settings.sound)
                LevelSlider(label: tr("Volume"), unit: "%", range: 10...100, step: 5, button: 10, value: s.volume * 100, id: "volume") {
                    model.settings.volume = $0 / 100
                }
                InfoRow(tr("Plays through"), model.output)
            }
            Group17(tr("Hear a sound"), footer: model.soundTest.isEmpty ? tr("Tests also play while Sound is off.") : nil) {
                play(tr("Chime"), tr("Strong signal, from {n} dB", ["n": red]), .chime, "test-chime")
                play(tr("Urgent beep"), tr("Very strong signal, from {n} dB", ["n": urgent]), .urgent, "test-urgent")
                play(tr("Call tone"), tr("A call from {a} dB, below {b} dB", ["a": Int(s.callLevel), "b": red]), .call, "test-call")
                play(tr("Pip"), tr("A strong new idle radio, from {n} dB", ["n": 25]), .standby, "test-pip")
                play(tr("Double pip"), tr("Idle radio, very strong, from {n} dB", ["n": 50]), .standbyClose, "test-double-pip")
                play(tr("Connection lost tone"), tr("Once, after {n} s without the Pi", ["n": Int(s.linkLostAfter)]), .linkLost, "test-link")
                if !model.soundTest.isEmpty {
                    InfoRow(check: model.soundTestOK ? .ok : .bad, Words.show(model.soundTest), nil, id: "sound-test-result")
                }
            }
            Group17(tr("When it sounds")) {
                SwitchRow(label: tr("Urgent beep"), sub: tr("From {n} dB, louder than a chime", ["n": urgent]), id: "setting-urgent", on: $model.settings.urgent)
                SwitchRow(label: tr("Fewer chimes"), sub: tr("From {a} dB, at most one per {b} s", ["a": Int(max(s.red, s.quietRed)), "b": Int(max(s.anyGap, s.quietGap))]),
                          id: "setting-quiet", on: $model.settings.quiet)
                SwitchRow(label: tr("Only after two matches"), sub: tr("In one minute; holds urgent beeps too"), id: "setting-repeat", on: $model.settings.repeatNeeded)
                SwitchRow(label: tr("Aircraft channels"), sub: tr("L190 to L199; off keeps them visible"), id: "setting-aircraft", on: $model.settings.aircraftSound)
                SwitchRow(label: tr("Connection lost tone"), sub: tr("Once, after {n} s without data", ["n": Int(s.linkLostAfter)]), id: "setting-link-lost", on: $model.settings.linkLostTone)
            }
            Group17 {
                ChoiceRow(label: tr("Idle radios"), options: [
                    .init(value: StandbySound.off, label: tr("Silent"), sub: tr("They only show, in violet")),
                    .init(value: .veryClose, label: tr("Very strong"), sub: tr("A double pip from 50 dB")),
                    .init(value: .strongNew, label: tr("Strong new radio"), sub: tr("Also one pip for a new one from 25 dB"))],
                    footer: tr("A radio that is on but not talking sends a short pulse about every 4 seconds. At most one pip a minute per channel, 12 s apart."),
                    id: "setting-standby-sound", selection: $model.settings.standbySound)
                ChoiceRow(label: tr("With music playing"), options: [
                    .init(value: BeepStyle.mix, label: tr("Over the music"), sub: tr("Nothing is turned down")),
                    .init(value: .duck, label: tr("Lower the music"), sub: tr("The sound comes about half a second later")),
                    .init(value: .prompt, label: tr("Like a navigation voice"), sub: tr("May pause a podcast for a moment"))],
                    id: "setting-style", selection: $model.settings.beepStyle)
            }
        }
    }

    private func play(_ label: String, _ sub: String, _ kind: SoundKind, _ id: String) -> ActionRow {
        ActionRow(icon: "play.fill", label: label, sub: sub, id: id) { model.test(kind) }
    }

    private var info: [Explain] {
        let s = model.settings
        return [
            Explain(tr("What each sound means"),
                    tr("A chime: a signal at or above your chime level. An urgent beep: {u} dB or more; it says nothing about who or how far. A soft call tone: a radio in a call from {c} dB up to your chime level, so a Medium signal can sound. A pip: an idle radio, only if you choose it.",
                       ["u": urgent, "c": Int(s.callLevel)])),
            Explain(tr("How often"),
                    tr("An urgent beep at most once per {u} s. A chime at most once per {c} s on one channel and {a} s apart overall. A call tone once per {t} s per channel and {g} s apart. A match older than {m} s makes no sound.",
                       ["u": Int(s.urgentGap), "c": Int(s.channelGap), "a": Int(s.anyGap), "t": Int(s.callGap), "g": Int(s.callAnyGap), "m": Int(s.maxAge)])),
            Explain(tr("Fewer chimes"),
                    tr("For busy roads: chimes only from {a} dB, or your own level if that is higher, and at most one per {b} s. Colours on the meter follow. Urgent beeps stay exactly the same. It may miss or delay a useful chime.",
                       ["a": Int(s.quietRed), "b": Int(max(s.anyGap, s.quietGap))])),
            Explain(tr("Only after two matches"),
                    tr("A channel must match twice within a minute before anything sounds, urgent beeps included. Fewer sounds, but a radio that transmits once stays silent. It is not a distance test.")),
            Explain(tr("Aircraft channels"),
                    tr("Police and ambulance helicopters in the air use channels of their own, L190 to L199. A helicopter low over the road uses the normal channels.")),
            Explain(tr("When a change applies"), tr("From the next burst on. Alerts already listed keep their outcome.")),
        ]
    }
}

struct LevelsPage: View {
    @EnvironmentObject private var model: AppModel
    @State private var draggedYellow: Double?
    @State private var draggedRed: Double?

    var body: some View {
        let s = model.settings
        let yellow = draggedYellow ?? s.yellow, red = draggedRed ?? s.red
        Page(title: tr("Signal levels"), sub: tr("How far a signal is above the noise of its own channel. Not a distance."), info: info) {
            let bands = Meters.bands(yellow: yellow, red: s.quiet ? max(red, s.quietRed) : red, urgent: s.urgentLevel)
            LevelsPicture(yellow: bands.yellow, red: bands.red, urgent: s.urgentLevel)
            Group17(footer: tr("Urgent is fixed at {n} dB.", ["n": Int(s.urgentLevel)])) {
                LevelSlider(label: tr("Medium starts at"), unit: "dB", range: 6...40, step: 1, button: 1, value: s.yellow, id: "level-yellow",
                            moving: { draggedYellow = $0 }) { new in
                    model.settings.yellow = new
                    if model.settings.red <= new { model.settings.red = new + 1 }
                }
                LevelSlider(label: tr("Strong starts at"), unit: "dB", range: 10...45, step: 1, button: 1, value: s.red, id: "level-red",
                            moving: { draggedRed = $0 }) { new in
                    model.settings.red = new
                    if model.settings.yellow >= new { model.settings.yellow = new - 1 }
                }
            }
            Buttons {
                Button(tr("Back to {a} and {b} dB", ["a": 12, "b": 35])) { model.settings.yellow = 12; model.settings.red = 35 }
                    .buttonStyle(PillStyle(kind: .tonal)).disabled(s.yellow == 12 && s.red == 35).accessibilityIdentifier("reset-levels")
            }
        }
    }

    private var info: [Explain] {
        [Explain(tr("The four levels"), tr("Below Medium a signal is Weak. From Strong on it may chime. Urgent is {n} dB and up: a full bar with a bold outline. Colours show what the app does with a signal, not how far away it is or what kind of vehicle it is.", ["n": Int(model.settings.urgentLevel)])),
         Explain(tr("The meter"), tr("The bar starts at 6 dB and is full only at the urgent level, so 36 dB and 59 dB do not look the same. On Live a small bell beside the meter marks your chime level.")),
         Explain(tr("While you drag"), tr("The picture follows; the new level is stored when you let go and applies from the next burst. The two levels stay at least 1 dB apart."),
                 model.settings.quiet ? tr("Fewer chimes is on, so chimes start at {n} dB for now.", ["n": Int(model.settings.effectiveRed)]) : nil)]
    }
}

/// The meter with its four levels, following the sliders.
private struct LevelsPicture: View {
    let yellow, red, urgent: Double
    @EnvironmentObject private var model: AppModel

    var body: some View {
        HStack(alignment: .top, spacing: 20) {
            VStack(spacing: 4) {
                ForEach((0..<Meters.segments).reversed(), id: \.self) { i in
                    let at = Meters.floorDB + (Double(i) + 0.5) * (urgent - Meters.floorDB) / Double(Meters.segments)
                    let kind: MeterColour = i == Meters.segments - 1 || at >= red ? .red : at >= yellow ? .yellow : .weak
                    RoundedRectangle(cornerRadius: 5).fill(Theme.fill(kind, model.style))
                        .overlay { if kind == .yellow { RoundedRectangle(cornerRadius: 5).strokeBorder(Theme.mediumEdge, lineWidth: 1.5) } }
                }
            }
            .frame(width: 64, height: 210).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 12) {
                band(tr("Urgent"), model.settings.sound && model.settings.urgent ? tr("from {n} dB · full bar, urgent beep", ["n": Int(urgent)])
                     : tr("from {n} dB · full bar", ["n": Int(urgent)]), Theme.strong)
                if red < urgent { band(tr("Strong"), tr("{a} to under {b} dB · may chime", ["a": Int(red), "b": Int(urgent)]), Theme.strong) }
                if yellow < red { band(tr("Medium"), tr("{a} to under {b} dB · no chime; a call may give a soft tone", ["a": Int(yellow), "b": Int(red)]), Theme.medium) }
                band(tr("Weak"), tr("below {n} dB · silent", ["n": Int(yellow)]), Theme.weak)
            }
            Spacer(minLength: 0)
        }
        .padding(16).background(RoundedRectangle(cornerRadius: 20, style: .continuous).fill(Theme.card)).padding(.top, 16)
        .accessibilityElement(children: .combine).accessibilityIdentifier("levels-picture")
    }

    private func band(_ name: String, _ text: String, _ colour: Color) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(name).font(.headline).foregroundColor(colour)
            Text(text).font(.subheadline).foregroundColor(Theme.dim)
        }
        .fixedSize(horizontal: false, vertical: true)
    }
}

/// Opens iPhone's own settings page of this app.
func openPhoneSettings() {
    if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
}

struct NoticesPage: View {
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var router: Router

    var body: some View {
        let refused = model.noticePermission.hasPrefix("Not allowed")
        let why = model.pushoverUnavailable
        Page(title: tr("Notifications and faults"), info: info) {
            if refused {
                Notice(tone: .warn, icon: "bell.slash", title: tr("Notifications are not allowed"),
                       text: tr("Slot17 works the same while it is open. It cannot tell you about a fault in the background."), button: tr("Allow in Settings"), tap: openPhoneSettings)
            }
            Group17(tr("From this phone")) {
                SwitchRow(label: tr("Tell me about faults"), sub: tr("Only while the app runs"), id: "setting-fault-notices", on: $model.settings.faultNotices)
                SwitchRow(label: tr("Warn about very little signal"), sub: tr("When the receiver hears almost nothing"), id: "setting-low-signal", on: $model.settings.antennaWarning)
                if model.settings.faultNotices || model.noticePermission != "Not asked yet" {
                    InfoRow(tr("iPhone permission"), refused ? tr("Not allowed") : Words.show(model.noticePermission))
                }
            }
            Group17(tr("From the Pi")) {
                SwitchRow(label: tr("Fault messages by Pushover"), sub: why.map { Words.show($0) } ?? tr("Sent by the Pi itself"),
                          enabled: why == nil, busy: model.pushoverAction.busy, id: "setting-pushover",
                          on: Binding(get: { model.pushoverShown }, set: { model.setPushover($0) }))
                StateLine(state: model.pushoverAction, id: "status-notify")
                InfoRow(tr("On the Pi"), model.pushoverOnCar.map { $0.configured == false ? tr("Not set up") : $0.pushover ? tr("On") : tr("Off") } ?? tr("Unknown"))
            }
            Group17 { LinkRow(label: tr("See what is wrong now")) { router.go(model, .pi) } }
        }
    }

    private var info: [Explain] {
        [Explain(tr("Which faults"), tr("Reception problem, very little signal, detector stopped, and once when all is well again. Never for signals. A closed app sends nothing.")),
         Explain("Pushover", tr("Sent by the Pi itself, also when this phone is off. Off stops every Pushover message from the Pi, faults included. A change made while the Pi is off waits up to a day. If Pushover is not set up on the Pi, the app says so here."))]
    }
}

struct ScreenPage: View {
    @EnvironmentObject private var model: AppModel
    var body: some View {
        Page(title: tr("Screen and battery"), info: [
            Explain(tr("Sleep when parked"), tr("When the app is closed and no Pi data comes in, it stops after the chosen time to save battery. Once asleep, open the app to make sound ready again: iPhone will not let it wake itself.")),
            Explain(tr("On the meter"), tr("When the screen brightness is below 30 %, as in a dark car, the meter is dimmed. A fresh urgent signal may pulse the outline once, at most every 10 s per channel, and not with Reduce Motion."))]) {
            Group17(tr("Screen")) {
                SwitchRow(label: tr("Keep the screen on"), sub: tr("While the Dashboard is open"), id: "setting-awake", on: $model.settings.keepScreenOn)
                SwitchRow(label: tr("Dark mode"), id: "setting-dark", on: $model.settings.darkMode)
            }
            Group17(tr("Battery")) {
                ChoiceRow(label: tr("Sleep when parked"), options: [15, 30, 120, 0].map { .init(value: $0, label: SleepWords.name($0)) },
                          footer: tr("When the app is closed and no Pi data comes in."), id: "setting-sleep", selection: $model.settings.autoSleepMinutes)
            }
        }
    }
}

struct LockPage: View {
    var open: (PageID) -> Void
    @EnvironmentObject private var model: AppModel
    var body: some View {
        Page(title: tr("Lock Screen and car"), info: [
            Explain(tr("The tile"), tr("On the Lock Screen, in the Dynamic Island and on the CarPlay Dashboard. It starts when you open the app and ends 10 minutes after the Pi is lost. If iPhone stops its updates the tile says “Not updating” instead of showing old values as new. iPhone slows updates after many in one drive; the tile then shows the latest signal a little later.")),
            Explain(tr("Before you drive"), tr("Open the app, so sound is ready with the phone locked. The tile is only a display: switching it off does not change the sound.")),
            Explain("CarPlay", tr("There is no CarPlay app. Slot17 shows a tile and two buttons, and plays through the car’s speakers when the phone is connected."))]) {
            Group17(tr("Lock Screen")) {
                SwitchRow(label: tr("Live Activity"), sub: tr("Strongest signal and last sound"), id: "setting-live-activity", on: $model.settings.liveActivity)
                InfoRow(tr("State"), Words.show(model.liveTileStatus), id: "live-activity-status")
                LinkRow(label: tr("Examples"), id: "live-activity-preview-button") { open(.tilePreview) }
            }
            Group17(tr("Car")) {
                // The widget needs iOS 18, and CarPlay shows widgets from iOS 26 on.
                if #available(iOS 26.0, *) { LinkRow(label: tr("CarPlay buttons"), id: "page-carplay") { open(.carplay) } }
                InfoRow(tr("Sound in the car"), model.output)
            }
        }
    }
}

struct CarPlayPage: View {
    /// Only a test may press the picture of the widget; for the driver it must not add a note.
    private var buttonsWork: Bool {
        #if DEBUG
        return ProcessInfo.processInfo.arguments.contains("--real-widget-buttons")
        #else
        return false
        #endif
    }

    var body: some View {
        Page(title: tr("CarPlay buttons")) {
            Group17(tr("Set up, once"), footer: tr("Needs iOS 26 or later and a car with a touchscreen."), flat: true) {
                InfoRow(tr("1. On the iPhone: Settings, General, CarPlay, your car."))
                InfoRow(tr("2. Under Widgets, add the small Slot17 widget. In the car it is on the page left of the Dashboard."))
                InfoRow(tr("3. Two buttons appear: Saw police and Saw nothing."))
            }
            if #available(iOS 17.0, *) {
                VStack(spacing: 12) {
                    MarkWidgetContent().padding(8).frame(width: 170, height: 170)
                        .background(RoundedRectangle(cornerRadius: 22).fill(LiveTilePalette.background))
                        .allowsHitTesting(buttonsWork)
                    Text(tr("Each button gives a short blip when the note is added. These buttons here are only a picture."))
                        .font(.footnote).foregroundColor(Theme.dim).multilineTextAlignment(.center)
                }
                .frame(maxWidth: .infinity).padding(.top, 24)
            }
        }
    }
}

struct LocationPage: View {
    @EnvironmentObject private var model: AppModel
    var body: some View {
        let refused = model.location.statusText.hasPrefix("Not allowed")
        Page(title: tr("Location"), info: [
            Explain(tr("What it is for"), tr("Only to look back at a drive: which roads the alerts came with. It never changes when a sound plays.")),
            Explain(tr("Where it goes"), tr("It stays on this phone, and with a private link goes to your own server with alerts and notes after a drive. If needed, the app sends them the next time you open it. Sharing places with support is a separate choice, made per package."))]) {
            if refused && model.settings.recordLocation {
                Notice(tone: .info, icon: "mappin.slash", title: tr("Location is not allowed"),
                       text: tr("That is fine. Slot17 works exactly the same; alerts and notes just have no place."), button: tr("Allow in Settings"), tap: openPhoneSettings)
            }
            Group17 {
                SwitchRow(label: tr("Save where I was"), sub: tr("The route of a drive, and the place of each alert and note"), id: "setting-location",
                          on: Binding(get: { model.recordsPlaces }, set: { model.recordPlaces($0) }))
                InfoRow(tr("State"), model.recordsPlaces ? Words.show(model.location.statusText) : tr("Off"))
            }
            Group17(tr("What is saved"), flat: true) {
                InfoRow(tr("From now on"), model.recordsPlaces && model.location.hasPosition ? tr("Time and place") : tr("Time only"))
                InfoRow(tr("Earlier alerts and notes"), tr("Stay as they are"))
            }
        }
    }
}

struct DemoPage: View {
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var router: Router
    var body: some View {
        Page(title: tr("Demo"), info: [Explain(tr("What the demo does"),
            tr("It shows sample signals so you can see how the app behaves. Nothing is received. A yellow strip on Live says so for as long as the demo is on, and notes you make in the demo disappear when you leave it."))]) {
            Group17 {
                SwitchRow(label: tr("Demo"), sub: tr("Sample signals; nothing is saved"), id: "setting-demo",
                          on: Binding(get: { model.demo }, set: { on in
                              if on { model.demo = true; router.say(tr("Demo is on. Live now shows sample signals.")) } else { leaveDemo(model, router) }
                          }))
            }
        }
    }
}

struct AboutPage: View {
    var open: (PageID) -> Void
    @EnvironmentObject private var model: AppModel
    @Environment(\.openURL) private var openURL

    private static let project = "https://github.com/efeorman/Slot17"

    var body: some View {
        Page(title: tr("About and updates"), info: [
            Explain(tr("Updates"), tr("The iPhone app is installed from a file. A new file replaces the old app; your settings and your private link stay.")),
            Explain(tr("Update notices"), tr("A new app or Pi software version is announced once per version, not at every start."))]) {
            if let newer = model.appUpdate {
                Notice(tone: .info, icon: "arrow.down.circle", title: tr("App {version} is available", ["version": newer]),
                       text: tr("Your settings and your private link stay."), button: tr("How to reinstall the app"), id: "app-update") { open(.reinstall) }
            }
            Group17(tr("Versions"), flat: true) {
                InfoRow(tr("App"), AppModel.version)
                InfoRow(tr("Pi software"), model.carStateNow?.software ?? tr("Unknown"))
                if let release = model.release {
                    InfoRow(tr("Newest release"), tr("App {app}, Pi {software}", ["app": release.app ?? "–", "software": release.software]))
                }
            }
            Group17(tr("Update")) {
                LinkRow(label: tr("How to reinstall the app"), id: "page-reinstall") { open(.reinstall) }
                ActionRow(icon: "safari", label: tr("Open the release on GitHub"), id: "open-release") { go(model.release?.url ?? Self.project + "/releases/latest") }
            }
            Group17(tr("Good to know")) {
                LinkRow(label: tr("What Slot17 cannot tell you"), id: "page-limits") { open(.limits) }
                LinkRow(label: tr("Settings from your server"),
                        value: model.settings.overrides.isEmpty ? nil : tr("Changed here: {n}", ["n": model.settings.overrides.count]), id: "page-server") { open(.server) }
            }
            Group17(tr("More")) {
                ActionRow(icon: "safari", label: tr("Website")) { go("https://slot17.cloud") }
                ActionRow(icon: "hand.raised", label: tr("Privacy policy")) { go("https://slot17.cloud/privacy.html") }
                ActionRow(icon: "chevron.left.forwardslash.chevron.right", label: "GitHub") { go(Self.project) }
                ActionRow(icon: "bubble.left.and.bubble.right", label: "Discord") { go("https://discord.gg/rSFPWSWNfh") }
            }
        }
    }

    private func go(_ text: String) { if let url = URL(string: text) { openURL(url) } }
}

struct ReinstallPage: View {
    var body: some View {
        Page(title: tr("Reinstall the app")) {
            Group17(footer: tr("Your private link and your settings stay."), flat: true) {
                InfoRow(tr("1. Download Slot17.ipa from the release, on the computer."))
                InfoRow(tr("2. Install it over the old app, with the same tool as before."))
                InfoRow(tr("3. Open the app once before you drive."))
            }
        }
    }
}

struct LimitsPage: View {
    var body: some View {
        Page(title: tr("What Slot17 cannot tell you"), sub: tr("Only signals the Pi recognises are shown. Silence tells you nothing about traffic.")) {
            Group17(tr("It cannot tell you"), flat: true) {
                InfoRow(tr("Who is transmitting"), sub: tr("It recognises the pattern of a TETRA radio. It does not decode calls, so it knows no service and no vehicle."))
                InfoRow(tr("How far away a radio is"), sub: tr("A strong signal can come from far away, and a weak one from close by."))
                InfoRow(tr("Where a radio is"), sub: tr("One antenna receives from all sides, so there is no direction."))
                InfoRow(tr("Whether the road is clear"), sub: tr("A radio that is switched off sends nothing, and radios that talk directly to each other are not received."))
            }
            Group17(tr("It does tell you"), flat: true) {
                InfoRow(tr("That a TETRA signal was received"), sub: tr("On one of the channels between 380 and 385 MHz. It only receives."))
                InfoRow(tr("How strong it was"), sub: tr("In dB above the noise of that channel."))
                InfoRow(tr("Whether it made a sound"), sub: tr("And if not, why not."))
            }
            Group17(tr("Idle radios"), flat: true) {
                InfoRow(tr("A short pulse about every 4 seconds"), sub: tr("A radio that is on but not in a call. Shown from 10 dB, listed after active signals, kept for 13 seconds, never shown as urgent and not listed in History."))
                InfoRow(tr("Aircraft channels L190 to L199"), sub: tr("Stay visible when their sound is off."))
            }
        }
    }
}

struct ServerSettingsPage: View {
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var router: Router

    private static let names: [String: String] = [
        "red": k("Strong starts at"), "yellow": k("Medium starts at"), "volume": k("Volume"), "sound": k("Sound"),
        "urgent": k("Urgent beep"), "quiet": k("Fewer chimes"), "repeatNeeded": k("Only after two matches"),
        "aircraftSound": k("Aircraft channels"), "standbySound": k("Idle radios"), "beepStyle": k("With music playing"),
        "linkLostTone": k("Connection lost tone"), "antennaWarning": k("Warn about very little signal"),
    ]

    var body: some View {
        let own = model.settings.overrides.sorted()
        let levels = own.contains { ["red", "yellow", "quietRed", "quietGap"].contains($0) }
        Page(title: tr("Settings from your server"), info: [
            Explain(tr("What the server can change"), tr("Levels, timings, messages and the words can be changed on the server without a new app. Anything you change here stays yours.")),
            Explain(tr("Using the server settings again"), tr("Only your own level changes are cleared. It never switches the sound on or off and never changes the volume."))]) {
            Group17(tr("In use"), flat: true) { InfoRow(tr("Rules"), Words.show(model.configStatus), id: "config-status") }
            Group17(tr("Your own changes"), flat: true) {
                if own.isEmpty { InfoRow(tr("None")) }
                ForEach(own, id: \.self) { key in
                    InfoRow(Self.names[key].map { trText($0) } ?? key, key == "red" ? "\(Int(model.settings.red)) dB" : key == "yellow" ? "\(Int(model.settings.yellow)) dB" : nil)
                }
            }
            Buttons(note: model.demo ? tr("Not in the demo") : model.hasLink ? nil : tr("Checking for new settings needs a private link.")) {
                Button(tr("Check for new settings")) { model.fetchConfig(); router.say(tr("Asking the server…")) }
                    .buttonStyle(PillStyle(kind: .tonal)).disabled(!model.hasLink || model.demo)
                Button(tr("Use the server settings again")) { ask() }
                    .buttonStyle(PillStyle(kind: .tonal)).disabled(!levels).accessibilityIdentifier("use-server-settings")
            }
        }
    }

    private func ask() {
        router.ask = Ask(title: tr("Use the server’s levels again?"),
                         text: tr("Nothing else changes: sound, volume and your other choices stay as they are."),
                         choices: [Ask.cancel(), .init(label: tr("Use them"), name: "confirm-server-settings") {
                             model.useServerSettings()
                             router.say(tr("The server’s levels are in use again."))
                         }])
    }
}

/// The languages by their own names, with "Phone language" first.
struct LanguageList: View {
    @EnvironmentObject private var start: AppStart
    var picked: () -> Void = {}

    var body: some View {
        Group17 {
            CheckRow17(label: tr("Phone language"), sub: start.phoneLanguage.name, on: start.choice == nil) { start.choose(nil); picked() }
                .accessibilityIdentifier("language-phone")
            ForEach(start.languages) { language in
                CheckRow17(label: language.name, on: start.choice == language.code) { start.choose(language.code); picked() }
                    .accessibilityIdentifier("language-\(language.code)")
            }
        }
    }
}

struct LanguagePage: View {
    var body: some View { Page(title: tr("Language")) { LanguageList() } }
}
