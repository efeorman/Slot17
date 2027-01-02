import SwiftUI

/// The Live Activity in each of its states, drawn by the same views as on the Lock Screen. Example values.
struct TilePreviewPage: View {
    @EnvironmentObject private var model: AppModel
    private func sample(_ phase: LiveTileState.Phase, ch: Int? = nil, db: Int? = nil, level: Int = 0,
                        tone: LiveTileState.Tone = .none, frequent: Bool = false, heard: Double? = nil,
                        alert: LiveTileState.Alert? = nil, beeped: Bool = true) -> LiveTileState {
        var s = LiveTileState.placeholder
        let style = model.style
        s.lang = I18n.code
        s.colours = [style.weak, style.silent, style.chime, style.strongOutline]
        s.badge = style.strongBadge
        s.phase = phase; s.channel = ch; s.strength = db; s.level = level; s.tone = tone; s.frequent = frequent
        s.heardAt = heard.map { Date().addingTimeInterval(-$0) }
        s.lastAlert = alert
        s.beeped = beeped
        return s
    }

    private var markedSample: LiveTileState {
        var s = sample(.signal, ch: 119, db: 47, level: 9, tone: .chime, heard: 4, alert: chimeAlert)
        s.mark = .init(title: "Police", at: Date())
        s.rev = 42
        return s
    }

    private var urgentAlert: LiveTileState.Alert { .init(urgent: true, channel: 154, strength: 55, at: Date().addingTimeInterval(-3)) }
    private var chimeAlert: LiveTileState.Alert { .init(urgent: false, channel: 102, strength: 30, at: Date().addingTimeInterval(-42)) }
    /// An aircraft's channel (1.8.0): the helicopter beside the channel and in place of the bell.
    private var airAlert: LiveTileState.Alert { .init(urgent: false, channel: 194, strength: 38, at: Date().addingTimeInterval(-6)) }
    private var airSample: LiveTileState { sample(.signal, ch: 194, db: 38, level: 7, tone: .chime, heard: 2, alert: airAlert) }
    /// Two idle radios on L184 (1.11.0): switched on, not talking, getting louder.
    private var standbySample: LiveTileState {
        var s = sample(.signal, ch: 184, db: 24, level: 5, tone: .silent, heard: 2, alert: chimeAlert, beeped: false)
        s.standby = true
        s.radios = 2
        s.rising = true
        return s
    }

    var body: some View {
        Page(title: tr("Examples"), sub: tr("How the Lock Screen tile reads in each state.")) {
            section(tr("Lock Screen")) {
                lockTile(sample(.signal, ch: 154, db: 55, level: 10, tone: .strong, frequent: true, heard: 1, alert: urgentAlert))
                lockTile(airSample)
                lockTile(standbySample)
                lockTile(sample(.signal, ch: 60, db: 15, level: 3, tone: .silent, heard: 7, alert: chimeAlert))
                lockTile(sample(.listening, alert: chimeAlert))
                lockTile(sample(.receiverQuiet))
            }
            section(tr("CarPlay Dashboard")) {
                carTile(markedSample)
                carTile(sample(.signal, ch: 154, db: 55, level: 10, tone: .strong, frequent: true, heard: 1, alert: urgentAlert))
                carTile(airSample)
                carTile(standbySample)
                carTile(sample(.signal, ch: 119, db: 41, level: 8, tone: .chime, heard: 2, alert: chimeAlert, beeped: false))
                carTile(sample(.listening, alert: chimeAlert))
                carTile(sample(.linkLost))
            }
            section(tr("When iPhone stops the updates")) {
                lockTile(sample(.signal, ch: 102, db: 30, level: 6, tone: .chime, heard: 50, alert: chimeAlert), stale: true)
            }
        }
        .accessibilityElement(children: .contain).accessibilityIdentifier("live-activity-preview")
    }

    private func section<Content: View>(_ title: String, @ViewBuilder _ content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(title).font(.subheadline.weight(.semibold)).foregroundColor(Theme.dim).padding(.horizontal, 16).accessibilityAddTraits(.isHeader)
            content()
        }
        .padding(.top, 24)
    }

    /// The proportions of the tile in a car.
    private func carTile(_ state: LiveTileState) -> some View {
        LiveTileSmall(state: state)
            .frame(width: 250, height: 88)
            .background(RoundedRectangle(cornerRadius: 16).fill(Color(white: 0.11)))
            .clipShape(RoundedRectangle(cornerRadius: 16))
    }

    private func lockTile(_ state: LiveTileState, stale: Bool = false) -> some View {
        LiveTileLockScreen(state: state, isStale: stale)
            .background(RoundedRectangle(cornerRadius: 22).fill(LiveTilePalette.panel))
            .clipShape(RoundedRectangle(cornerRadius: 22))
    }
}
