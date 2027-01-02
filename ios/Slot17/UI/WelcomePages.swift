import SwiftUI

/// The first page of a new install: the language, with Slot17's little receiver saying hello.
struct FirstLanguagePage: View {
    @EnvironmentObject private var start: AppStart
    @EnvironmentObject private var router: Router

    var body: some View {
        NavigationStack {
            Page(title: tr("Choose your language"), sub: tr("You can change it later in Settings."),
                 main: MainAction(label: tr("Continue"), id: "language-continue") { start.languageDone() }) {
                Mascot(hellos: start.languages.map(\.hello), said: router.languagePicks > 0 ? start.language.hello : nil, picks: router.languagePicks)
                    .frame(height: 190).frame(maxWidth: .infinity).padding(.top, 8)
                LanguageList { router.languagePicks += 1 }
            }
        }
        .accessibilityElement(children: .contain).accessibilityIdentifier("first-language")
    }
}

/// Without any connection: the two ways to connect, and the demo.
struct WelcomePage: View {
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var router: Router

    var body: some View {
        Page(title: "Slot17", sub: tr("The Pi detects TETRA signals. Slot17 shows their strength and may play a sound."), info: [
            Explain(tr("Two ways to connect"), tr("Bluetooth goes straight from the Pi to this phone and needs the pairing code. A private link goes through your own server and needs the link from its setup page."),
                    tr("You can add the other way later. Slot17 asks for a permission only at the moment it is needed, and says why."))]) {
            Mascot(hellos: [], said: nil, picks: 0).frame(height: 120).frame(maxWidth: .infinity).padding(.top, 12)
            Group17(tr("Connect to your Pi")) {
                LinkRow(icon: "antenna.radiowaves.left.and.right", label: tr("Pair with Bluetooth"), sub: tr("Straight from the Pi, without internet"), id: "setup-bluetooth") { router.welcome.append(.pairing) }
                LinkRow(icon: "link", label: tr("Use a private link"), sub: tr("Through your own server"), id: "setup-link") { router.welcome.append(.link) }
            }
            Buttons(note: tr("Sample signals. No Pi and no permission needed.")) {
                Button { model.demo = true } label: { Label(tr("Try the demo"), systemImage: "play.circle") }
                    .buttonStyle(PillStyle(kind: .tonal)).accessibilityIdentifier("try-demo")
            }
            Group17 { LinkRow(icon: "globe", label: tr("Language"), id: "setup-language") { router.welcome.append(.language) } }
        }
    }
}

/// Slot17's receiver as a small character, drawn on a grid of 200 by 200. The waves go towards its antenna: it only
/// receives. With Reduce Motion it is a still picture.
struct Mascot: View {
    var hellos: [String]
    var said: String?
    /// Every pick makes it hop and wave once.
    var picks: Int
    @Environment(\.accessibilityReduceMotion) private var phoneReducesMotion
    @State private var began = Date()
    @State private var hopped = Date.distantPast

    private var reduceMotion: Bool {
        #if DEBUG
        // A test waits for the screen to come to rest, which a moving picture never does.
        if ProcessInfo.processInfo.arguments.contains("--still") { return true }
        #endif
        return phoneReducesMotion
    }

    var body: some View {
        TimelineView(.animation(minimumInterval: 1.0 / 30, paused: reduceMotion)) { time in
            // Never negative: the phone's clock may be set back while this runs.
            let t = reduceMotion ? 0.6 : max(0, time.date.timeIntervalSince(began))
            let hop = reduceMotion ? 1 : min(1, max(0, time.date.timeIntervalSince(hopped) / 1.2))
            HStack(spacing: 4) {
                Canvas { context, size in Self.draw(&context, size, t, hop) }.aspectRatio(1, contentMode: .fit)
                if let word = said ?? greeting(t) {
                    Text(word).font(.title2.weight(.bold)).foregroundColor(Theme.text).lineLimit(1).minimumScaleFactor(0.6)
                        .padding(.horizontal, 18).padding(.vertical, 12)
                        .background(RoundedRectangle(cornerRadius: 20, style: .continuous).fill(Theme.card))
                        .overlay(RoundedRectangle(cornerRadius: 20, style: .continuous).stroke(Theme.line, lineWidth: 1))
                        .frame(width: 150, alignment: .leading)
                }
            }
        }
        .onChange(of: picks) { _ in hopped = Date() }
        .accessibilityHidden(true)
    }

    private func greeting(_ t: Double) -> String? {
        hellos.isEmpty ? nil : hellos[Int(t / 2.2) % hellos.count]
    }

    private static func draw(_ c: inout GraphicsContext, _ size: CGSize, _ t: Double, _ hop: Double) {
        let scale = min(size.width, size.height) / 200
        c.scaleBy(x: scale, y: scale)
        let jump = hop < 1 ? sin(hop * .pi) * 16 : 0
        let bob = sin(t * 2) * 3
        func line(_ points: [CGPoint], _ colour: Color, _ width: CGFloat) {
            var path = Path(); path.addLines(points)
            c.stroke(path, with: .color(colour), style: StrokeStyle(lineWidth: width, lineCap: .round, lineJoin: .round))
        }
        func round(_ x: CGFloat, _ y: CGFloat, _ w: CGFloat, _ h: CGFloat, _ r: CGFloat, _ colour: Color) {
            c.fill(Path(roundedRect: CGRect(x: x, y: y, width: w, height: h), cornerRadius: r), with: .color(colour))
        }
        let accent = Theme.accentFill, dark = Color(red: 0.05, green: 0.07, blue: 0.10)
        // The shadow stays on the ground.
        c.fill(Path(ellipseIn: CGRect(x: 62 + jump / 2, y: 186, width: 76 - jump, height: 8)), with: .color(.black.opacity(0.15)))
        c.translateBy(x: 0, y: -jump + bob)

        // Antenna, and waves that shrink towards its ball.
        let sway = sin(t * 1.6) * 3
        let ball = CGPoint(x: 138 + sway, y: 38)
        line([CGPoint(x: 122, y: 80), ball], accent, 5)
        for i in 0..<3 {
            let part = (t / 1.8 + Double(i) / 3).truncatingRemainder(dividingBy: 1)
            var arc = Path()
            arc.addArc(center: ball, radius: 38 - 27 * part, startAngle: .degrees(-75), endAngle: .degrees(15), clockwise: false)
            c.stroke(arc, with: .color(Theme.accent.opacity(0.75 * sin(part * .pi))), style: StrokeStyle(lineWidth: 3, lineCap: .round))
        }
        c.fill(Path(ellipseIn: CGRect(x: ball.x - 7, y: ball.y - 7, width: 14, height: 14)), with: .color(Theme.strongFill))

        // Feet and arms; the right arm waves while it hops.
        round(68, 166, 22, 12, 6, accent)
        round(110, 166, 22, 12, 6, accent)
        line([CGPoint(x: 52, y: 128), CGPoint(x: 36, y: 142)], accent, 8)
        let wave = hop < 1 ? sin(hop * .pi * 5) * 8 : 0
        line([CGPoint(x: 148, y: 128), hop < 1 ? CGPoint(x: 172 + wave, y: 102) : CGPoint(x: 164, y: 142)], accent, 8)

        // Body, screen and face.
        round(50, 78, 100, 92, 26, accent)
        round(62, 92, 76, 44, 14, dark)
        let blink = t.truncatingRemainder(dividingBy: 3.4)
        let open: CGFloat = blink < 0.14 && t > 1 ? 2 : 14
        for x in [84.0, 116.0] { round(x - 4.5, 112 - open / 2 - 3, 9, open, min(4.5, open / 2), .white) }
        var smile = Path()
        smile.addArc(center: CGPoint(x: 100, y: 118), radius: 8, startAngle: .degrees(25), endAngle: .degrees(155), clockwise: false)
        c.stroke(smile, with: .color(.white), style: StrokeStyle(lineWidth: 3, lineCap: .round))

        // A small meter, from weak to strong.
        let lit = Int((t * 2.2).truncatingRemainder(dividingBy: 6))
        let colours = [Theme.weakFill, Theme.weakFill, Theme.mediumFill, Theme.mediumFill, Theme.strongFill]
        for i in 0..<5 { round(66 + CGFloat(i) * 14, 146, 11, 11, 3, i < lit ? colours[i] : dark.opacity(0.45)) }
    }
}
