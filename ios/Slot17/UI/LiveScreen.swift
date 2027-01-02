import SwiftUI
import UIKit

// MARK: The meter

/// Ten segments. An idle radio's are hollow; an urgent signal has a bold outline around them.
struct Meter: View {
    let row: MeterRow?
    var mini = false
    /// Given, not watched: the model changes several times a second, and History has many of these.
    let settings: AlertSettings
    let style: DisplayStyle
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.colorScheme) private var scheme
    @State private var pulse = 0.0
    @State private var lastPulse: [Int: Date] = [:]

    var body: some View {
        let lit = Meters.level(row?.strength, urgent: settings.urgentLevel)
        let fill = row.map { $0.standby ? Theme.idleFill : Theme.fill(Meters.colour($0.strength, settings), style) } ?? Theme.segment
        let hollow = row?.standby == true
        let medium = row.map { !$0.standby && Meters.colour($0.strength, settings) == .yellow } ?? false
        let urgent = row.map { !$0.standby && Meters.isStrong($0.strength, settings) } ?? false
        let corner: CGFloat = mini ? 1.5 : 5
        let outline = Theme.outline(style)
        VStack(spacing: mini ? 1.5 : 4) {
            ForEach((0..<Meters.segments).reversed(), id: \.self) { index in
                let on = index < lit
                RoundedRectangle(cornerRadius: corner)
                    .fill(on && !hollow ? fill : Theme.segment.opacity(on ? 0 : 1))
                    .overlay {
                        if on && hollow { RoundedRectangle(cornerRadius: corner).strokeBorder(fill, lineWidth: mini ? 1 : 2.5) }
                        if on && medium { RoundedRectangle(cornerRadius: corner).strokeBorder(Theme.mediumEdge, lineWidth: mini ? 0.5 : 1.5) }
                    }
            }
        }
        .overlay {
            if urgent {
                RoundedRectangle(cornerRadius: mini ? 4 : 10).stroke(outline, lineWidth: mini ? 2 : 3).padding(mini ? -3 : -6)
                RoundedRectangle(cornerRadius: 12).stroke(outline.opacity(pulse), lineWidth: 6).padding(-9)
            }
        }
        // Dimmer in a dark car: the screen's own brightness is the best sign of one.
        .opacity(!mini && scheme == .dark && UIScreen.main.brightness < 0.3 ? 0.75 : 1)
        .accessibilityHidden(true)
        .onChange(of: freshUrgent(urgent)) { channel in
            guard !mini, let channel, style.pulseOnNewStrong, !reduceMotion else { return }
            let now = Date()
            if let last = lastPulse[channel], now.timeIntervalSince(last) < Meters.pulseEvery { return }
            lastPulse[channel] = now
            pulse = 0.9
            withAnimation(.easeOut(duration: 1)) { pulse = 0 }
        }
    }

    private func freshUrgent(_ urgent: Bool) -> Int? {
        guard urgent, let row, row.age < Meters.pulseFreshAge else { return nil }
        return row.ch
    }
}

/// The bell beside the big meter, at the level from which a signal chimes.
struct ChimeMark: View {
    let level: Double
    let urgent: Double
    var body: some View {
        GeometryReader { place in
            let part = min(0.96, max(0.02, (level - Meters.floorDB) / max(1, urgent - Meters.floorDB)))
            HStack(spacing: 2) {
                Rectangle().fill(Theme.faint).frame(width: 6, height: 1.5)
                Image(systemName: "bell").font(.system(size: 11)).foregroundColor(Theme.faint)
            }
            .position(x: place.size.width / 2, y: place.size.height * (1 - part))
        }
        .frame(width: 22)
        .accessibilityHidden(true)
    }
}

// MARK: Parts of Live, shared with the dashboard

struct StatusRow: View {
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var router: Router

    var body: some View {
        let line = model.statusLine
        Button { router.sheet = .status } label: {
            HStack(spacing: 12) {
                Image(systemName: line.icon).font(.system(size: 24, weight: .semibold)).foregroundColor(Theme.colour(line.level)).frame(width: 30)
                VStack(alignment: .leading, spacing: 1) {
                    Text(line.title).font(.title2.weight(.bold)).foregroundColor(Theme.text).lineLimit(2).minimumScaleFactor(0.7)
                    TimelineView(.periodic(from: .now, by: 1)) { _ in
                        Text(sub).font(.subheadline).foregroundColor(Theme.dim).lineLimit(2).minimumScaleFactor(0.8)
                    }
                }
                .multilineTextAlignment(.leading)
                Spacer(minLength: 0)
            }
            .frame(minHeight: 56).contentShape(Rectangle())
        }
        .buttonStyle(PressStyle(corner: 12))
        .accessibilityIdentifier("headline")
    }

    private var sub: String {
        let age = model.carStateAge ?? .infinity
        guard age.isFinite, !model.demo else { return model.routeName }
        let x = Words.ago(age)
        return model.isLive ? model.routeName + " · " + tr("updated {x}", ["x": x]) : tr("Last update {x}", ["x": x])
    }
}

struct SoundRow: View {
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var router: Router

    private var line: (icon: String, main: String, rest: String, bad: Bool) {
        if !model.settings.sound { return ("speaker.slash", tr("Sound off"), tr("tap to change"), true) }
        if let problem = model.soundProblem { return ("exclamationmark.triangle", tr("No sound"), Words.show(problem), true) }
        if model.soundRecovering { return ("exclamationmark.triangle", tr("Sound"), tr("Starting"), true) }
        if model.mutedSeconds > 0 { return ("speaker.slash", tr("Muted"), tr("{n} s", ["n": model.mutedSeconds]), false) }
        return ("speaker.wave.2", tr("Sound on"), model.output, false)
    }

    var body: some View {
        let line = line
        let fewer = model.settings.quiet && model.settings.sound
        let rest: String = " · " + line.rest + (fewer ? " · " + tr("fewer chimes") : "")
        Button { router.go(model, .settings, [.sounds]) } label: {
            HStack(spacing: 10) {
                Image(systemName: line.icon).font(.system(size: 16, weight: .medium)).frame(width: 30)
                    .foregroundColor(line.bad ? Theme.medium : Theme.dim)
                (Text(line.main).fontWeight(.semibold).foregroundColor(Theme.text) + Text(rest).foregroundColor(Theme.dim))
                    .font(.subheadline).lineLimit(2).minimumScaleFactor(0.8).multilineTextAlignment(.leading)
                Spacer(minLength: 0)
            }
            .frame(minHeight: 44).contentShape(Rectangle())
        }
        .buttonStyle(PressStyle(corner: 12))
        .accessibilityIdentifier("sound-line")
    }
}

struct LiveBanners: View {
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var router: Router

    var body: some View {
        VStack(spacing: 8) {
            if model.demo {
                HStack(spacing: 10) {
                    Text(tr("Demo · sample signals, nothing is received")).font(.subheadline.weight(.semibold))
                        .fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
                    Button { leaveDemo(model, router) } label: {
                        Text(tr("Leave demo")).font(.subheadline.weight(.bold)).foregroundColor(.white)
                            .padding(.horizontal, 14).frame(minHeight: 44).background(Capsule().fill(Color.black)).contentShape(Capsule())
                    }
                    .buttonStyle(.plain).accessibilityIdentifier("leave-demo")
                }
                .foregroundColor(Color(red: 0.11, green: 0.08, blue: 0))
                .padding(.leading, 14).padding(.trailing, 6).padding(.vertical, 6)
                .background(RoundedRectangle(cornerRadius: 14).fill(Theme.demo))
            }
            if !model.banner.isEmpty {
                strip("info.circle", Words.show(model.banner), Theme.infoBack, Theme.accent, "server-message")
            }
            if model.settings.quiet && model.settings.sound {
                strip("moon", tr("Fewer chimes: from {n} dB. Urgent beeps unchanged.", ["n": Int(model.settings.effectiveRed)]),
                      Theme.card, Theme.dim, "quiet-indicator")
            }
            if let fault = model.fault, fault.alive, !model.readings.isEmpty {
                strip(fault.icon, fault.title + ". " + fault.small, Theme.warnBack, Theme.medium, "receiver-banner")
            }
        }
    }

    private func strip(_ icon: String, _ text: String, _ back: Color, _ front: Color, _ id: String) -> some View {
        HStack(spacing: 10) {
            Image(systemName: icon).foregroundColor(front)
            Text(text).foregroundColor(Theme.text).fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
        }
        .font(.subheadline.weight(.semibold)).padding(12)
        .background(RoundedRectangle(cornerRadius: 12).fill(back))
        .accessibilityElement(children: .combine).accessibilityIdentifier(id)
    }
}

func leaveDemo(_ model: AppModel, _ router: Router) {
    router.sheet = nil
    router.paths = [:]
    model.tab = .live
    model.demo = false
    router.say(tr("Demo ended."))
}

/// The reading: always the same height, whatever comes and goes in it.
struct ReadingZone: View {
    var height: CGFloat = 200
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var router: Router
    @Environment(\.dynamicTypeSize) private var size

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if let row = model.readings.first {
                Button { router.sheet = .reading(row.ch) } label: { hero(row) }
                    .buttonStyle(PressStyle(corner: 12))
                    .accessibilityElement(children: .ignore)
                    .accessibilityLabel(model.spoken(row))
                    .accessibilityAddTraits(.isButton)
                    .accessibilityIdentifier(model.isUrgent(row) ? "meter-strong" : row.standby ? "meter-standby" : "meter")
                outcomeLine(row)
            } else if let fault = model.fault {
                FaultHero(fault: fault).frame(minHeight: height + 46, alignment: .topLeading)
            } else {
                calm
                Color.clear.frame(height: 46)
            }
            lastSound
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func hero(_ row: MeterRow) -> some View {
        let large = size.isAccessibilitySize
        let above: String = row.strength == nil ? "" : " " + tr("above noise")
        return HStack(alignment: .top, spacing: 0) {
            Meter(row: row, settings: model.settings, style: model.style).frame(width: large ? 64 : 96, height: height - 14).padding(7)
            if row.standby { Color.clear.frame(width: 22) } else {
                ChimeMark(level: model.settings.effectiveRed, urgent: model.settings.urgentLevel).frame(height: height - 14).padding(.vertical, 7)
            }
            VStack(alignment: .leading, spacing: 3) {
                Text(word(row)).font(.system(size: 46, weight: .heavy)).foregroundColor(model.colour(row).word)
                    .lineLimit(2).minimumScaleFactor(0.45)
                Text(verbatim: "L\(row.ch)").font(.title.weight(.semibold)).foregroundColor(Theme.text)
                (Text(Words.decibel(row.strength)).fontWeight(.bold) + Text(above))
                    .font(.title3).foregroundColor(Theme.text).lineLimit(2).minimumScaleFactor(0.7)
                Text(model.age(row)).font(.callout).foregroundColor(Theme.dim)
                ForEach(model.tags(row).prefix(2), id: \.text) { tag in
                    Label(tag.text, systemImage: tag.icon).font(.footnote.weight(.semibold)).foregroundColor(Theme.dim)
                        .lineLimit(1).minimumScaleFactor(0.7)
                }
            }
            .multilineTextAlignment(.leading)
            .padding(.leading, 4)
            Spacer(minLength: 0)
        }
        .frame(minHeight: height, maxHeight: large ? nil : height, alignment: .topLeading)
        .opacity(row.age > 20 ? 0.6 : 1)
        .contentShape(Rectangle())
    }

    private func word(_ row: MeterRow) -> String {
        // The server may have its own word for the urgent level.
        model.levelWord(row)
    }

    @ViewBuilder private func outcomeLine(_ row: MeterRow) -> some View {
        TimelineView(.periodic(from: .now, by: 1)) { time in
            HStack(spacing: 10) {
                if let outcome = model.outcome(row, now: time.date) {
                    Image(systemName: outcome.icon)
                    Text(outcome.text).lineLimit(2).minimumScaleFactor(0.8).multilineTextAlignment(.leading)
                }
                Spacer(minLength: 0)
            }
            .font(.callout.weight(.semibold))
            .foregroundColor(model.outcome(row, now: time.date)?.sounded == true ? Theme.onInverse : Theme.dim)
            .padding(.horizontal, 14).frame(minHeight: 40)
            .background(RoundedRectangle(cornerRadius: 12).fill(model.outcome(row, now: time.date)?.sounded == true ? Theme.inverse : .clear))
            .accessibilityElement(children: .combine).accessibilityIdentifier("outcome")
        }
        .padding(.top, 6)
    }

    private var calm: some View {
        HStack(alignment: .top, spacing: 0) {
            Meter(row: nil, settings: model.settings, style: model.style).frame(width: size.isAccessibilitySize ? 64 : 96, height: height - 14).padding(7)
            VStack(alignment: .leading, spacing: 6) {
                Text(tr("No signal")).font(.system(size: 34, weight: .heavy)).foregroundColor(Theme.text).lineLimit(2).minimumScaleFactor(0.6)
                Text(lastSeen).font(.callout).foregroundColor(Theme.dim).lineLimit(4).minimumScaleFactor(0.8)
            }
            .padding(.leading, 26)
            Spacer(minLength: 0)
        }
        .frame(minHeight: height, alignment: .topLeading)
        .accessibilityElement(children: .combine).accessibilityIdentifier("no-signal")
    }

    private var lastSeen: String {
        guard let last = model.alerts.first, Date().timeIntervalSince(last.at) < 12 * 3600 else { return tr("Nothing received on this drive so far.") }
        return tr("Last signal: {ch}, {w}, {t}.", ["ch": "L\(last.channel)", "w": Words.level(last.strength, model.settings).lowercased(), "t": Words.clock(last.at)])
    }

    private var lastSound: some View {
        Button {
            router.showsNotes = false
            router.go(model, .history)
        } label: {
            HStack(spacing: 10) {
                Image(systemName: "bell").font(.system(size: 14, weight: .medium)).foregroundColor(Theme.dim).frame(width: 22)
                (Text(tr("Last sound:") + " ").foregroundColor(Theme.dim) + Text(lastSoundText).fontWeight(.semibold).foregroundColor(Theme.text))
                    .font(.subheadline).lineLimit(2).minimumScaleFactor(0.8).multilineTextAlignment(.leading)
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 6).frame(minHeight: 44).contentShape(Rectangle())
        }
        .buttonStyle(PressStyle(corner: 12))
        .accessibilityIdentifier("last-alert")
    }

    private var lastSoundText: String {
        guard let last = model.lastSounded else { return tr("none yet this drive") }
        return Words.sound(last.sound) + " · L\(last.channel) · " + Words.clock(last.at, seconds: true)
    }
}

/// A fault that leaves nothing to read takes the reading's place, with its one repair.
struct FaultHero: View {
    let fault: Fault
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var router: Router

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 14) {
                Image(systemName: fault.icon).font(.system(size: 24, weight: .semibold)).foregroundColor(Theme.colour(fault.level)).frame(width: 34)
                Text(fault.title).font(.title.weight(.bold)).foregroundColor(Theme.text).lineLimit(3).minimumScaleFactor(0.7)
            }
            Text(fault.text).font(.callout).foregroundColor(Theme.text).fixedSize(horizontal: false, vertical: true)
            if let button = fault.button {
                Button { repair(fault, model, router) } label: { Text(button) }
                    .buttonStyle(PillStyle(kind: .primary, wide: false)).accessibilityIdentifier("repair")
            }
            if !fault.small.isEmpty {
                HStack(spacing: 8) {
                    if fault.alive { Circle().fill(Theme.ok).frame(width: 9, height: 9) }
                    Text(fault.small).font(.footnote).foregroundColor(Theme.dim).fixedSize(horizontal: false, vertical: true)
                }
            }
        }
        .padding(16).frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 20, style: .continuous)
            .fill(fault.level == .bad ? Theme.badBack : fault.level == .warn ? Theme.warnBack : Theme.infoBack))
        .accessibilityElement(children: .contain).accessibilityIdentifier("fault")
    }
}

func repair(_ fault: Fault, _ model: AppModel, _ router: Router) {
    switch fault.repair {
    case .none: break
    case .reconnect:
        model.reconnect()
        router.say(tr("Reconnecting…"))
    case .page(let tab, let pages): router.go(model, tab, pages)
    }
}

/// One channel as a row: on Live under the reading, and in "More signals".
struct ReadingRow: View {
    let row: MeterRow
    var tap: () -> Void
    @EnvironmentObject private var model: AppModel

    var body: some View {
        Button(action: tap) {
            HStack(spacing: 14) {
                Meter(row: row, mini: true, settings: model.settings, style: model.style).frame(width: 20, height: 40)
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 8) {
                        Text(verbatim: "L\(row.ch)").font(.headline).foregroundColor(Theme.text)
                        Text(model.levelWord(row)).font(.headline).foregroundColor(model.colour(row).word).lineLimit(1).minimumScaleFactor(0.7)
                        if row.air { Image(systemName: "airplane").font(.footnote).foregroundColor(Theme.dim) }
                    }
                    if let outcome = model.outcome(row) {
                        Label(outcome.text, systemImage: outcome.icon).font(.footnote).foregroundColor(Theme.dim).lineLimit(2).multilineTextAlignment(.leading)
                    }
                }
                Spacer(minLength: 8)
                VStack(alignment: .trailing, spacing: 2) {
                    Text(Words.decibel(row.strength)).font(.subheadline).foregroundColor(Theme.dim)
                    Text(Words.ago(row.age)).font(.footnote).foregroundColor(Theme.dim)
                }
                .lineLimit(1).minimumScaleFactor(0.7)
            }
            .rowShape()
        }
        .buttonStyle(PressStyle())
        .accessibilityElement(children: .ignore).accessibilityLabel(model.spoken(row)).accessibilityAddTraits(.isButton)
        .accessibilityIdentifier("other-reading")
    }
}

struct OtherReadings: View {
    var most = 2
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var router: Router

    private func more(_ n: Int) -> String { n == 1 ? tr("1 more signal") : tr("{n} more signals", ["n": n]) }

    var body: some View {
        let rest = Array(model.readings.dropFirst())
        let shown = Array(rest.prefix(rest.count > most ? most - 1 : most))
        let hidden = max(0, model.moreChannels + 2 - shown.count)
        if !rest.isEmpty {
            Rows {
                ForEach(shown) { row in ReadingRow(row: row) { router.sheet = .reading(row.ch) } }
                if rest.count > shown.count {
                    LinkRow(label: more(max(hidden, rest.count - shown.count)), id: "more-channels") { router.sheet = .more }
                }
            }
            .background(Theme.card).clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
        }
    }
}

/// "What I saw": five buttons, and above them what became of the last tap.
struct SawButtons: View {
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var router: Router
    @Environment(\.dynamicTypeSize) private var size
    @State private var undoneAt = Date.distantPast

    var body: some View {
        VStack(spacing: 8) {
            TimelineView(.periodic(from: .now, by: 1)) { time in header(time.date) }
            if size.isAccessibilitySize || I18n.code == "ka" {
                LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: 2), spacing: 8) { buttons }
            } else {
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 8) { buttons }
                    LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8), count: 3), spacing: 8) { buttons }
                }
            }
        }
    }

    @ViewBuilder private func header(_ now: Date) -> some View {
        // Every new note, wherever it was made: here, in the widget, by a notification or in the form.
        let last = model.sightings.first { note in
            let age = now.timeIntervalSince(note.seenAt)
            return !note.isRecordingRequest && note.seenAt > undoneAt && age > -1.5 && age < 120
        }
        HStack(spacing: 8) {
            if let last {
                let state = model.noteState(last)
                Image(systemName: state.icon).foregroundColor(state.bad ? Theme.strong : Theme.ok)
                Text(last.name + " · " + Words.clock(last.seenAt) + " · " + state.text).foregroundColor(Theme.text)
                    .lineLimit(2).minimumScaleFactor(0.8).frame(maxWidth: .infinity, alignment: .leading)
                    .accessibilityIdentifier("last-sighting")
                if now.timeIntervalSince(last.seenAt) < 8 {
                    Button(tr("Undo")) { model.deleteSighting(last.id); undoneAt = Date() }
                        .font(.subheadline.weight(.bold)).foregroundColor(Theme.accent).frame(minWidth: 44, minHeight: 44)
                        .accessibilityIdentifier("undo-note")
                }
            } else {
                Text(tr("What I saw")).fontWeight(.semibold).foregroundColor(Theme.dim).accessibilityAddTraits(.isHeader)
                Spacer(minLength: 0)
                Text(tr("Your own note, one tap")).foregroundColor(Theme.faint).lineLimit(1).minimumScaleFactor(0.7)
            }
        }
        .font(.subheadline).padding(.horizontal, 4).frame(minHeight: 44)
    }

    @ViewBuilder private var buttons: some View {
        ForEach(Sighting.Label.allCases) { label in
            let none = label == .nothing
            Button { save(label) } label: {
                VStack(spacing: 4) {
                    Image(systemName: label.symbol).font(.system(size: 21, weight: .medium)).frame(height: 24)
                    Text(label.short).font(.caption.weight(.semibold)).lineLimit(1).minimumScaleFactor(0.6)
                }
                .foregroundColor(Theme.text)
                .padding(.horizontal, 3)
                .frame(minWidth: 58, maxWidth: .infinity, minHeight: 60)
                .background(RoundedRectangle(cornerRadius: 14).fill(none ? Color.clear : Theme.field))
                .overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(none ? Theme.faint : .clear, lineWidth: 1.5))
                .contentShape(RoundedRectangle(cornerRadius: 14))
            }
            .buttonStyle(PressStyle(corner: 14))
            .accessibilityLabel(label.name)
            .accessibilityIdentifier("mark-\(label.rawValue)")
        }
    }

    private func save(_ label: Sighting.Label) {
        guard model.mark(label) else { return router.say(tr("Already noted a moment ago")) }
        guard let new = model.sightings.first else { return }
        UIAccessibility.post(notification: .announcement, argument: new.name + ", " + model.noteState(new).text)
    }
}

/// Mute for half a minute. With the sound off in Settings it is the way back.
struct MuteButton: View {
    @EnvironmentObject private var model: AppModel

    var body: some View {
        let off = !model.settings.sound, left = model.mutedSeconds
        Button { if off { model.settings.sound = true } else { model.toggleMute() } } label: {
            HStack(spacing: 10) {
                Image(systemName: off || left > 0 ? "speaker.slash.fill" : "speaker.zzz").font(.title3.weight(.semibold))
                VStack(spacing: 0) {
                    Text(off ? tr("Sound is off") : left > 0 ? tr("Muted · {n} s", ["n": left]) : tr("Mute 30 s"))
                        .font(.headline).lineLimit(1).minimumScaleFactor(0.7)
                    if off || left > 0 {
                        Text(off ? tr("Tap to turn on") : tr("Tap to undo")).font(.caption).lineLimit(1).minimumScaleFactor(0.7)
                    }
                }
            }
            .foregroundColor(off || left > 0 ? Theme.onInverse : Theme.text)
            .padding(.horizontal, 20).frame(maxWidth: .infinity, minHeight: 56)
            .background(Capsule().fill(off || left > 0 ? Theme.inverse : Theme.raised))
            .overlay(alignment: .bottomLeading) {
                GeometryReader { place in
                    Rectangle().fill(Theme.accentFill).frame(width: place.size.width * CGFloat(left) / 30, height: 4)
                        .frame(maxHeight: .infinity, alignment: .bottom)
                }
            }
            .clipShape(Capsule()).contentShape(Capsule())
        }
        .buttonStyle(PressStyle(corner: 28))
        .accessibilityIdentifier("mute")
    }
}

// MARK: Live

struct LiveView: View {
    var openDashboard: () -> Void
    @Environment(\.dynamicTypeSize) private var size

    var body: some View {
        GeometryReader { place in
            let short = place.size.height < 620
            if size.isAccessibilitySize {
                // Large text: the page scrolls as a whole and Mute stays in reach.
                ScrollView { VStack(spacing: 12) { top(200); OtherReadings(); SawButtons() }.padding(16) }
                    .safeAreaInset(edge: .bottom) { MuteButton().padding(.horizontal, 16).padding(.vertical, 8).background(Theme.background) }
            } else {
                VStack(spacing: 0) {
                    ScrollView {
                        VStack(alignment: .leading, spacing: 8) { top(short ? 152 : 200); OtherReadings() }
                            .padding(.horizontal, 16).padding(.top, 4).padding(.bottom, 8)
                    }
                    .clipped()
                    VStack(spacing: 14) { SawButtons(); MuteButton() }
                        .padding(.horizontal, 16).padding(.bottom, 12)
                }
            }
        }
        .frame(maxWidth: 620).frame(maxWidth: .infinity)
        .background(Theme.background.ignoresSafeArea())
        .toolbar(.hidden, for: .navigationBar)
    }

    @ViewBuilder private func top(_ zone: CGFloat) -> some View {
        HStack(alignment: .top, spacing: 8) {
            StatusRow()
            Button(action: openDashboard) {
                Image(systemName: "rectangle.landscape.rotate").font(.system(size: 18, weight: .medium)).foregroundColor(Theme.text)
                    .frame(width: 44, height: 44).floating(Circle())
            }
            .buttonStyle(PressStyle(corner: 22))
            .padding(.top, 6)
            .accessibilityLabel(tr("Open the Dashboard sideways")).accessibilityIdentifier("open-dashboard")
        }
        SoundRow()
        LiveBanners()
        ReadingZone(height: zone)
    }
}

// MARK: The dashboard

/// Live sideways: the state, the signals and the buttons beside each other, in the same order as upright.
struct DashboardView: View {
    /// Set when the app turned the phone itself, so there is a way back.
    var close: (() -> Void)?
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var router: Router

    var body: some View {
        GeometryReader { place in
            let zone = min(220, max(130, place.size.height - 110))
            HStack(alignment: .top, spacing: 20) {
                ScrollView {
                    VStack(alignment: .leading, spacing: 6) {
                        HStack(spacing: 8) {
                            if let close { round("xmark", tr("Close"), "close-dashboard", close) }
                            round("gearshape", tr("Settings"), "dashboard-settings") {
                                close?()
                                OrientationControl.request(.portrait)
                                DispatchQueue.main.asyncAfter(deadline: .now() + 1) { OrientationControl.release() }
                                router.go(model, .settings)
                            }
                        }
                        StatusRow()
                        SoundRow()
                        ForEach(model.chain) { item in
                            HStack(spacing: 10) {
                                Image(systemName: Theme.symbol(item.level)).foregroundColor(Theme.colour(item.level)).frame(width: 22)
                                Text(Words.show(item.name)).foregroundColor(Theme.dim)
                                Spacer(minLength: 4)
                                Text(Words.show(item.detail)).foregroundColor(Theme.text).multilineTextAlignment(.trailing)
                            }
                            .font(.footnote).accessibilityElement(children: .combine).accessibilityIdentifier("chain-\(item.id)")
                        }
                    }
                }
                .frame(width: place.size.width * 0.29)
                ScrollView { VStack(spacing: 8) { LiveBanners(); ReadingZone(height: zone); OtherReadings(most: 1) } }
                    .frame(maxWidth: .infinity)
                VStack(spacing: 10) {
                    ScrollView { SawColumn() }
                    MuteButton()
                }
                .frame(width: place.size.width * 0.27)
            }
        }
        .padding(.vertical, 8).padding(.horizontal, 12)
        .background(Theme.background.ignoresSafeArea())
    }

    private func round(_ symbol: String, _ name: String, _ id: String, _ tap: @escaping () -> Void) -> some View {
        Button(action: tap) {
            Image(systemName: symbol).font(.system(size: 17, weight: .semibold)).foregroundColor(Theme.text)
                .frame(width: 44, height: 44).floating(Circle())
        }
        .buttonStyle(PressStyle(corner: 22)).accessibilityLabel(name).accessibilityIdentifier(id)
    }
}

/// The note buttons for a narrow column.
private struct SawColumn: View {
    var body: some View { SawButtons().frame(maxWidth: .infinity) }
}
