import SwiftUI
import UIKit

/// The app's colours in light and dark; the setting Dark mode decides which, not the phone.
enum Theme {
    private static func pair(_ light: UInt32, _ dark: UInt32, alpha: (Double, Double) = (1, 1)) -> Color {
        Color(UIColor { $0.userInterfaceStyle == .dark ? ui(dark, alpha.1) : ui(light, alpha.0) })
    }

    private static func ui(_ hex: UInt32, _ alpha: Double) -> UIColor {
        UIColor(red: CGFloat((hex >> 16) & 0xFF) / 255, green: CGFloat((hex >> 8) & 0xFF) / 255,
                blue: CGFloat(hex & 0xFF) / 255, alpha: CGFloat(alpha))
    }

    static let background = pair(0xF3F1EC, 0x0F1012)
    static let card = pair(0xFFFFFF, 0x1A1B1E)
    static let field = pair(0xE9E6DF, 0x25262A)
    static let raised = pair(0xDCD8CF, 0x303136)
    static let line = pair(0x1E190F, 0xFFF8EB, alpha: (0.15, 0.13))
    static let text = pair(0x1C1B19, 0xF4F1EA)
    static let dim = pair(0x55524C, 0xC0BCB3)
    static let faint = pair(0x66625B, 0x9F9B92)
    static let segment = pair(0xDAD6CD, 0x2A2B30)
    static let segmentedOn = pair(0xFFFFFF, 0x5A5B62)

    // Words on the page.
    static let weak = pair(0x456180, 0xA6B9CD)
    static let medium = pair(0x765600, 0xF3C846)
    static let strong = pair(0xBF241B, 0xFF6A61)
    static let idle = pair(0x5F3DCB, 0xBBA3FF)
    static let ok = pair(0x156F3C, 0x62D597)
    // Filled segments.
    static let weakFill = pair(0x6B88A6, 0x8FA6BD)
    static let mediumFill = pair(0xE3B000, 0xF3C846)
    static let strongFill = pair(0xD8352B, 0xFF5147)
    static let idleFill = pair(0x7556DD, 0xBBA3FF)
    /// Yellow on white needs an edge to stay visible.
    static let mediumEdge = pair(0x8A6500, 0x8A6500, alpha: (1, 0))

    static let warnBack = pair(0xF4E4AD, 0x383016)
    static let badBack = pair(0xF8D3CE, 0x421C19)
    static let infoBack = pair(0xDBE7F5, 0x1B2C40)
    static let inverse = pair(0x1C1B19, 0xF4F1EA)
    static let onInverse = pair(0xFFFFFF, 0x141414)
    static let accent = pair(0x0058C7, 0x5AA9FF)
    static let accentFill = pair(0x0062D6, 0x0A6FE0)
    static let glassSolid = pair(0xFBFAF7, 0x2A2A2D)
    static let demo = Color(red: 0.953, green: 0.784, blue: 0.275)

    static func colour(_ level: Level) -> Color {
        switch level {
        case .ok: return ok
        case .warn: return medium
        case .bad: return strong
        case .idle: return faint
        }
    }

    static func symbol(_ level: Level) -> String {
        switch level {
        case .ok: return "checkmark.circle"
        case .warn: return "exclamationmark.triangle"
        case .bad: return "xmark.octagon"
        case .idle: return "circle.dashed"
        }
    }

    static func hex(_ value: String) -> Color? {
        guard let (r, g, b) = HexColour.rgb(value) else { return nil }
        return Color(red: r, green: g, blue: b)
    }

    // A colour from the server's settings replaces the theme's only when somebody changed it there.
    private static let built = DisplayStyle()
    static func fill(_ colour: MeterColour, _ style: DisplayStyle) -> Color {
        switch colour {
        case .weak: return style.weak == built.weak ? weakFill : hex(style.weak) ?? weakFill
        case .yellow: return style.silent == built.silent ? mediumFill : hex(style.silent) ?? mediumFill
        case .red: return style.chime == built.chime ? strongFill : hex(style.chime) ?? strongFill
        case .grey: return faint
        }
    }

    static func word(_ colour: MeterColour) -> Color {
        switch colour {
        case .weak: return weak
        case .yellow: return medium
        case .red: return strong
        case .grey: return dim
        }
    }

    static func outline(_ style: DisplayStyle) -> Color {
        style.strongOutline == built.strongOutline ? text : hex(style.strongOutline) ?? text
    }
}

extension View {
    /// The background of a round or pill button that floats over content. Liquid Glass where iOS has it, and always
    /// only as a picture behind the button: interactive glass swallowed taps in app 1.6.0.
    @ViewBuilder func floating<S: Shape>(_ shape: S) -> some View {
        #if compiler(>=6.2)
        if #available(iOS 26.0, *) {
            background {
                shape.fill(Color.clear).glassEffect(.regular, in: shape).allowsHitTesting(false)
            }
            .contentShape(shape)
        } else {
            solidFloating(shape)
        }
        #else
        solidFloating(shape)
        #endif
    }

    private func solidFloating<S: Shape>(_ shape: S) -> some View {
        background {
            shape.fill(Theme.glassSolid).overlay(shape.stroke(Theme.line, lineWidth: 1)).allowsHitTesting(false)
        }
        .contentShape(shape)
    }
}

/// Every press looks the same: a light tint over the button.
struct PressStyle: ButtonStyle {
    var corner: CGFloat = 0
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .overlay(RoundedRectangle(cornerRadius: corner).fill(Theme.text.opacity(configuration.isPressed ? 0.1 : 0)).allowsHitTesting(false))
    }
}

enum ButtonKind { case primary, tonal, danger, plain }

/// The app's 48-point pill buttons.
struct PillStyle: ButtonStyle {
    var kind = ButtonKind.tonal
    var wide = true
    @Environment(\.isEnabled) private var enabled

    private var front: Color {
        switch kind {
        case .primary: return .white
        case .tonal: return Theme.text
        case .danger: return Theme.strong
        case .plain: return Theme.accent
        }
    }
    private var back: Color {
        switch kind {
        case .primary: return Theme.accentFill
        case .tonal: return Theme.field
        case .danger, .plain: return .clear
        }
    }

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.body.weight(.semibold))
            .multilineTextAlignment(.center)
            .foregroundColor(front)
            .padding(.horizontal, 20).padding(.vertical, 10)
            .frame(maxWidth: wide ? .infinity : nil, minHeight: 48)
            .background(Capsule().fill(back))
            .overlay(Capsule().stroke(kind == .danger ? Theme.strong : .clear, lineWidth: 1.5))
            .overlay(Capsule().fill(Theme.text.opacity(configuration.isPressed ? 0.1 : 0)))
            .contentShape(Capsule())
            .opacity(enabled ? 1 : 0.45)
    }
}
