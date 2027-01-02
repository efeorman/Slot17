import SwiftUI
import UIKit

// The building blocks every page is made of. Texts arrive here already in the reader's language.

/// One explanation behind a page's info button.
struct Explain: Identifiable {
    let id = UUID()
    var title: String
    var lines: [String]
    init(_ title: String, _ lines: String?...) { self.title = title; self.lines = lines.compactMap { $0 } }
}

struct MainAction {
    var label: String
    var enabled = true
    var note: String?
    var id: String?
    var tap: () -> Void
}

/// A page: the title, one intro line, its blocks, and at most one filled button fixed at the bottom.
struct Page<Content: View>: View {
    var title: String
    var sub: String?
    var info: [Explain] = []
    var main: MainAction?
    /// Pages at the root of a tab keep the tab bar, also with a main button.
    var root = false
    @ViewBuilder var content: Content
    @State private var explaining = false
    @State private var scrolled = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                if !root {
                    Text(title).font(.title.weight(.bold)).foregroundColor(Theme.text)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.horizontal, 16).padding(.top, 4)
                        .accessibilityAddTraits(.isHeader)
                        .background(GeometryReader { place in
                            Color.clear.preference(key: TitleBottom.self, value: place.frame(in: .named("page")).maxY)
                        })
                }
                if let sub {
                    Text(sub).font(.callout).foregroundColor(Theme.dim).fixedSize(horizontal: false, vertical: true)
                        .padding(.horizontal, 16).padding(.top, 4)
                }
                content
            }
            .frame(maxWidth: 620)
            .frame(maxWidth: .infinity)
            .padding(.horizontal, 16).padding(.bottom, 32)
        }
        .coordinateSpace(name: "page")
        .onPreferenceChange(TitleBottom.self) { bottom in
            if (bottom < 4) != scrolled { scrolled = bottom < 4 }
        }
        .background(Theme.background.ignoresSafeArea())
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(root ? .large : .inline)
        .toolbar {
            // The full title stands in the page, where a long one can take two lines; here once it scrolled away.
            ToolbarItem(placement: .principal) {
                if !root { Text(title).font(.headline).lineLimit(1).opacity(scrolled ? 1 : 0).accessibilityHidden(true) }
            }
            ToolbarItem(placement: .navigationBarTrailing) {
                if !info.isEmpty {
                    Button { explaining = true } label: { Image(systemName: "info.circle") }
                        .accessibilityLabel(tr("About: {page}", ["page": title]))
                        .accessibilityIdentifier("page-info")
                }
            }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) { if let main { bar(main) } }
        .toolbar(main != nil && !root ? .hidden : .automatic, for: .tabBar)
        .sheet(isPresented: $explaining) {
            SheetPage(title: title) { ForEach(info) { ExplainBlock(item: $0) } }
        }
    }

    private func bar(_ main: MainAction) -> some View {
        VStack(spacing: 8) {
            if let note = main.note {
                Text(note).font(.footnote).foregroundColor(Theme.dim).multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
            }
            Button(action: main.tap) { Text(main.label) }
                .buttonStyle(PillStyle(kind: .primary))
                .disabled(!main.enabled)
                .accessibilityIdentifier(main.id ?? "main-action")
        }
        .padding(.horizontal, 16).padding(.vertical, 12)
        .frame(maxWidth: 652).frame(maxWidth: .infinity)
        .background(Theme.background.ignoresSafeArea(edges: .bottom))
        .overlay(alignment: .top) { Rectangle().fill(Theme.line).frame(height: 1) }
    }
}

private struct TitleBottom: PreferenceKey {
    static var defaultValue: CGFloat = 100
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = nextValue() }
}

struct ExplainBlock: View {
    let item: Explain
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(item.title).font(.headline).foregroundColor(Theme.text).accessibilityAddTraits(.isHeader)
            ForEach(Array(item.lines.enumerated()), id: \.offset) { _, line in
                Text(line).font(.callout).foregroundColor(Theme.dim).fixedSize(horizontal: false, vertical: true)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 16).padding(.top, 20)
    }
}

/// A sheet: grabber, half or full height, a title and a close button.
struct SheetPage<Content: View>: View {
    var title: String
    @ViewBuilder var content: Content
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        VStack(spacing: 0) {
            HStack(alignment: .center, spacing: 12) {
                Text(title).font(.title2.weight(.bold)).foregroundColor(Theme.text)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .accessibilityAddTraits(.isHeader)
                Button { dismiss() } label: {
                    Image(systemName: "xmark").font(.body.weight(.semibold)).foregroundColor(Theme.text)
                        .frame(width: 44, height: 44).background(Circle().fill(Theme.field)).contentShape(Circle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(tr("Close")).accessibilityIdentifier("close-sheet")
            }
            .padding(.leading, 32).padding(.trailing, 16).padding(.top, 22).padding(.bottom, 4)
            ScrollView {
                VStack(alignment: .leading, spacing: 0) { content }
                    .frame(maxWidth: 620).frame(maxWidth: .infinity)
                    .padding(.horizontal, 16).padding(.bottom, 24)
            }
        }
        .background(Theme.background.ignoresSafeArea())
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}

/// A header, a card of rows with lines between them, and a footer. `flat` for a list that only informs.
struct Group17<Content: View>: View {
    var header: String?
    var footer: String?
    var flat: Bool
    let content: Content

    init(_ header: String? = nil, footer: String? = nil, flat: Bool = false, @ViewBuilder content: () -> Content) {
        self.header = header; self.footer = footer; self.flat = flat; self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if let header {
                Text(header).font(.subheadline.weight(.semibold)).foregroundColor(Theme.dim)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.horizontal, 16).accessibilityAddTraits(.isHeader)
            }
            Rows { content }
                .background(flat ? Color.clear : Theme.card)
                .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
            if let footer {
                Text(footer).font(.footnote).foregroundColor(Theme.dim).fixedSize(horizontal: false, vertical: true)
                    .padding(.horizontal, 16)
            }
        }
        .padding(.top, 24)
    }
}

/// Puts a line between its rows, however many there are.
struct Rows<Content: View>: View {
    @ViewBuilder var content: Content
    var body: some View { _VariadicView.Tree(Root()) { content } }

    private struct Root: _VariadicView_MultiViewRoot {
        @ViewBuilder func body(children: _VariadicView.Children) -> some View {
            VStack(spacing: 0) {
                ForEach(children) { child in
                    child
                    if child.id != children.last?.id { Rectangle().fill(Theme.line).frame(height: 1).padding(.leading, 16) }
                }
            }
        }
    }
}

/// The words of a row; the value moves under the label when there is no room beside it.
struct RowText: View {
    var icon: String?
    var tone: Color = Theme.dim
    var label: String
    var sub: String?
    var value: String?
    var labelColour: Color = Theme.text
    var strongValue = false

    var body: some View {
        HStack(spacing: 14) {
            if let icon {
                Image(systemName: icon).font(.system(size: 20, weight: .medium)).foregroundColor(tone).frame(width: 26)
                    .accessibilityHidden(true)
            }
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 12) {
                    words(oneLine: true)
                    Spacer(minLength: 8)
                    if let value { shown(value).lineLimit(1) }
                }
                VStack(alignment: .leading, spacing: 3) {
                    words(oneLine: false)
                    if let value { shown(value).fixedSize(horizontal: false, vertical: true) }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
    }

    /// With a value beside it the label stays on one line, or the row takes its other shape.
    private func words(oneLine: Bool) -> some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(label).font(.body).foregroundColor(labelColour)
                .fixedSize(horizontal: oneLine && value != nil, vertical: true)
            if let sub {
                Text(sub).font(.subheadline).foregroundColor(Theme.dim).fixedSize(horizontal: false, vertical: true)
            }
        }
        .multilineTextAlignment(.leading)
    }

    private func shown(_ value: String) -> some View {
        Text(value).font(strongValue ? .callout.weight(.semibold) : .callout)
            .foregroundColor(strongValue ? Theme.text : Theme.dim).multilineTextAlignment(.leading)
    }
}

/// A row that opens another page.
struct LinkRow: View {
    var icon: String?
    var tone: Color = Theme.dim
    var label: String
    var sub: String?
    var value: String?
    var id: String?
    var tap: () -> Void

    var body: some View {
        Button(action: tap) {
            HStack(spacing: 10) {
                RowText(icon: icon, tone: tone, label: label, sub: sub, value: value)
                Spacer(minLength: 0)
                Image(systemName: "chevron.forward").font(.footnote.weight(.semibold)).foregroundColor(Theme.faint)
                    .accessibilityHidden(true)
            }
            .rowShape()
        }
        .buttonStyle(PressStyle())
        .accessibilityIdentifier(id ?? "")
    }
}

/// A row that does something at once.
struct ActionRow: View {
    var icon: String?
    var label: String
    var sub: String?
    var value: String?
    var busy = false
    var enabled = true
    var danger = false
    var id: String?
    var tap: () -> Void

    var body: some View {
        Button(action: tap) {
            HStack(spacing: 10) {
                RowText(icon: icon, tone: danger ? Theme.strong : Theme.accent, label: label, sub: sub, value: value,
                        labelColour: danger ? Theme.strong : Theme.accent)
                Spacer(minLength: 0)
                if busy { ProgressView() }
            }
            .rowShape()
        }
        .buttonStyle(PressStyle())
        .disabled(!enabled || busy)
        .opacity(enabled ? 1 : 0.55)
        .accessibilityIdentifier(id ?? "")
    }
}

/// A line that only informs: a label and its value.
struct InfoRow: View {
    var icon: String?
    var tone: Color = Theme.dim
    var label: String
    var value: String?
    var sub: String?
    var id: String?

    init(_ label: String, _ value: String? = nil, sub: String? = nil, icon: String? = nil, tone: Color = Theme.dim, id: String? = nil) {
        self.label = label; self.value = value; self.sub = sub; self.icon = icon; self.tone = tone; self.id = id
    }

    var body: some View {
        RowText(icon: icon, tone: tone, label: label, sub: sub, value: value,
                labelColour: value == nil ? Theme.text : Theme.dim, strongValue: true)
            .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
            .padding(.horizontal, 16).padding(.vertical, 6)
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier(id ?? "")
    }
}

extension InfoRow {
    /// A check: its icon says how it stands.
    init(check level: Level, _ label: String, _ value: String?, sub: String? = nil, id: String? = nil) {
        self.init(label, value, sub: sub, icon: Theme.symbol(level), tone: Theme.colour(level), id: id)
    }
}

struct SwitchRow: View {
    var label: String
    var sub: String?
    var enabled = true
    var busy = false
    var id: String
    @Binding var on: Bool

    var body: some View {
        Toggle(isOn: $on) {
            HStack(spacing: 10) {
                RowText(label: label, sub: sub)
                if busy { ProgressView() }
            }
        }
        .toggleStyle(RowSwitchStyle())
        .tint(Theme.accentFill)
        .disabled(!enabled || busy)
        .accessibilityIdentifier(id)
    }
}

/// The whole row is a button and iOS's switch in it only shows the state. A tap on the switch itself got lost
/// on iOS 26 after coming back to the tab (drive tests of 1 January, twice out of twice); the cause inside iOS is not known.
struct RowSwitchStyle: ToggleStyle {
    func makeBody(configuration: Configuration) -> some View {
        Button { configuration.isOn.toggle() } label: {
            HStack(spacing: 12) {
                configuration.label.frame(maxWidth: .infinity, alignment: .leading)
                Toggle(isOn: .constant(configuration.isOn)) { EmptyView() }
                    .toggleStyle(.switch).labelsHidden()
                    .allowsHitTesting(false).accessibilityHidden(true)
            }
            .padding(.horizontal, 16).padding(.vertical, 10).frame(minHeight: 56)
            .contentShape(Rectangle())
        }
        .buttonStyle(PressStyle())
        // For VoiceOver it stays a switch that says on or off, not a button.
        .accessibilityRepresentation { Toggle(isOn: configuration.$isOn) { configuration.label }.toggleStyle(.switch) }
    }
}

/// A row with one value out of a few; the choices open in a sheet, each with its explanation.
struct ChoiceRow<Value: Hashable>: View {
    struct Option: Identifiable {
        var value: Value
        var label: String
        var sub: String?
        var id: Value { value }
    }
    var label: String
    var options: [Option]
    var footer: String?
    var id: String
    @Binding var selection: Value
    @State private var open = false

    var body: some View {
        Button { open = true } label: {
            HStack(spacing: 10) {
                RowText(label: label, value: options.first { $0.value == selection }?.label ?? "")
                Spacer(minLength: 0)
                Image(systemName: "chevron.up.chevron.down").font(.footnote.weight(.semibold)).foregroundColor(Theme.faint)
                    .accessibilityHidden(true)
            }
            .rowShape()
        }
        .buttonStyle(PressStyle())
        .accessibilityIdentifier(id)
        .sheet(isPresented: $open) {
            SheetPage(title: label) {
                Group17(footer: footer) {
                    ForEach(options) { option in
                        CheckRow17(label: option.label, sub: option.sub, on: option.value == selection) {
                            selection = option.value
                            open = false
                        }
                        .accessibilityIdentifier("\(id)-\(option.value)")
                    }
                }
            }
        }
    }
}

struct CheckRow17: View {
    var label: String
    var sub: String?
    var on: Bool
    var tap: () -> Void
    var body: some View {
        Button(action: tap) {
            HStack(spacing: 10) {
                RowText(label: label, sub: sub)
                Spacer(minLength: 0)
                Image(systemName: "checkmark").font(.body.weight(.semibold)).foregroundColor(Theme.accent).opacity(on ? 1 : 0)
                    .accessibilityHidden(true)
            }
            .rowShape()
        }
        .buttonStyle(PressStyle())
        .accessibilityAddTraits(on ? [.isSelected] : [])
    }
}

/// A slider with − and + for exact steps. The new value is handed over when the finger lifts.
struct LevelSlider: View {
    var label: String
    var unit: String
    var range: ClosedRange<Double>
    var step: Double
    var button: Double
    var value: Double
    var id: String
    /// Every movement, for a picture that follows.
    var moving: (Double?) -> Void = { _ in }
    var commit: (Double) -> Void
    @State private var dragged: Double?

    /// The server may set a level outside the usual range: that real value is shown, never a nearer one.
    private var limits: ClosedRange<Double> { min(range.lowerBound, value)...max(range.upperBound, value) }
    private var shown: Double { min(limits.upperBound, max(limits.lowerBound, dragged ?? value)) }
    private var text: String { "\(Int(shown.rounded())) \(unit)" }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            RowText(label: label, value: text, strongValue: true)
            HStack(spacing: 8) {
                nudge("minus", -button, id: id + "-less").disabled(shown <= limits.lowerBound)
                Slider(value: Binding(get: { shown }, set: { dragged = $0; moving($0) }), in: limits, step: step) { editing in
                    guard !editing, let new = dragged else { return }
                    dragged = nil
                    moving(nil)
                    commit(new)
                }
                .tint(Theme.accentFill)
                .accessibilityLabel(label).accessibilityValue(text).accessibilityIdentifier(id)
                nudge("plus", button, id: id + "-more").disabled(shown >= limits.upperBound)
            }
            .environment(\.layoutDirection, .leftToRight)
        }
        .padding(.horizontal, 16).padding(.vertical, 12)
    }

    private func nudge(_ symbol: String, _ by: Double, id: String) -> some View {
        Button { commit(min(limits.upperBound, max(limits.lowerBound, shown + by))) } label: {
            Image(systemName: symbol).font(.body.weight(.semibold)).foregroundColor(Theme.text)
                .frame(width: 44, height: 44).background(Circle().fill(Theme.field)).contentShape(Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(by < 0 ? tr("{name}: less", ["name": label]) : tr("{name}: more", ["name": label]))
        .accessibilityIdentifier(id)
    }
}

/// A text field in a card, with the reason under it when the text is refused.
struct FieldRow: View {
    var label: String
    var placeholder = ""
    var mono = false
    var error: String?
    var number = false
    var id: String
    @Binding var text: String

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(label).font(.subheadline.weight(.semibold)).foregroundColor(Theme.dim)
            TextField(placeholder, text: $text)
                .font(mono ? .body.monospaced() : .body).foregroundColor(Theme.text)
                .keyboardType(number ? .numberPad : mono ? .asciiCapable : .default)
                .autocorrectionDisabled(mono || number).textInputAutocapitalization(mono ? .never : .sentences)
                .padding(.horizontal, 14).frame(minHeight: 48)
                .background(RoundedRectangle(cornerRadius: 12).fill(Theme.field))
                .overlay(RoundedRectangle(cornerRadius: 12).stroke(error == nil ? Color.clear : Theme.strong, lineWidth: 1.5))
                .accessibilityLabel(label).accessibilityIdentifier(id)
            if let error {
                Label(error, systemImage: "exclamationmark.triangle").font(.subheadline).foregroundColor(Theme.strong)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityElement(children: .combine).accessibilityIdentifier(id + "-problem")
            }
        }
        .padding(16)
    }
}

/// A coloured card that needs attention, with its one repair button.
struct Notice: View {
    enum Tone { case ok, warn, bad, info }
    var tone: Tone
    var icon: String
    var title: String
    var text: String?
    var button: String?
    var enabled = true
    var id: String?
    var tap: () -> Void = {}

    private var back: Color {
        switch tone { case .ok: return Theme.card; case .warn: return Theme.warnBack; case .bad: return Theme.badBack; case .info: return Theme.infoBack }
    }
    private var front: Color {
        switch tone { case .ok: return Theme.ok; case .warn: return Theme.medium; case .bad: return Theme.strong; case .info: return Theme.accent }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .top, spacing: 12) {
                Image(systemName: icon).font(.title2.weight(.semibold)).foregroundColor(front).accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 4) {
                    Text(title).font(.title3.weight(.bold)).foregroundColor(Theme.text).accessibilityAddTraits(.isHeader)
                    if let text { Text(text).font(.callout).foregroundColor(Theme.text) }
                }
                .fixedSize(horizontal: false, vertical: true)
            }
            if let button {
                Button(action: tap) { Text(button) }
                    .buttonStyle(PillStyle(kind: .tonal, wide: false)).disabled(!enabled)
            }
        }
        .padding(16)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(RoundedRectangle(cornerRadius: 20, style: .continuous).fill(back))
        .padding(.top, 16)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(id ?? "")
    }
}

struct NoteText: View {
    var text: String
    init(_ text: String) { self.text = text }
    var body: some View {
        Text(text).font(.subheadline).foregroundColor(Theme.dim).fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 16).padding(.top, 16)
    }
}

/// Buttons under each other, with an optional line under them.
struct Buttons<Content: View>: View {
    var note: String?
    @ViewBuilder var content: Content
    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            content
            if let note {
                Text(note).font(.footnote).foregroundColor(Theme.dim).fixedSize(horizontal: false, vertical: true)
                    .padding(.horizontal, 16)
            }
        }
        .padding(.top, 24)
    }
}

/// Two or more choices beside each other; under each other when the words are long or the text is large.
struct Segments<Value: Hashable>: View {
    var label: String
    var options: [(Value, String)]
    var columns = 0
    var id: String
    @Binding var selection: Value
    @Environment(\.dynamicTypeSize) private var size

    var body: some View {
        let across = size.isAccessibilitySize ? 1 : (columns > 0 ? columns : options.count)
        LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 4), count: across), spacing: 4) {
            ForEach(options, id: \.0) { value, name in
                let on = value == selection
                Button { selection = value } label: {
                    Text(name).font(.subheadline.weight(.semibold)).foregroundColor(on ? Theme.text : Theme.dim)
                        .multilineTextAlignment(.center).lineLimit(2).minimumScaleFactor(0.75)
                        .frame(maxWidth: .infinity, minHeight: 44).padding(.horizontal, 4)
                        .background(RoundedRectangle(cornerRadius: 9).fill(on ? Theme.segmentedOn : .clear))
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(on ? [.isSelected] : [])
                .accessibilityIdentifier("\(id)-\((value as? Sighting.Label)?.rawValue ?? "\(value)")")
            }
        }
        .padding(4)
        .background(RoundedRectangle(cornerRadius: 12).fill(Theme.field))
        .padding(.top, 16)
        .accessibilityElement(children: .contain).accessibilityLabel(label)
    }
}

struct LogText: View {
    var text: String
    var id = "log-text"
    var body: some View {
        // iOS lays out one very long text slowly; the newest part is what is read.
        Text(text).font(.footnote.monospaced()).foregroundColor(Theme.text).textSelection(.enabled)
            .frame(maxWidth: .infinity, alignment: .leading).padding(16)
            .environment(\.layoutDirection, .leftToRight)
            .accessibilityIdentifier(id)
    }
}

extension View {
    func rowShape() -> some View {
        frame(maxWidth: .infinity, minHeight: 56, alignment: .leading)
            .padding(.horizontal, 16).padding(.vertical, 6)
            .contentShape(Rectangle())
    }
}

struct ShareSheet: UIViewControllerRepresentable {
    let items: [Any]
    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: items, applicationActivities: nil)
    }
    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}
