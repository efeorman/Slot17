import SwiftUI
import UIKit

enum PageID: Hashable {
    case checks, connection, bluetooth, pairing, link, network, health, logs, diagnostics, recentEvents
    case serverLog(String), phonePiLog(String)
    case help, helpContents
    case sounds, levels, notices, screen, lock, tilePreview, carplay, location, demo, about, reinstall, limits, server, language
}

enum SheetID: Identifiable, Hashable {
    case status, more, colours, addNote
    case reading(Int)          // a channel on Live
    case alert(String)         // a row of History
    case note(String)
    var id: Self { self }
}

/// A question with its buttons: every step that cannot be undone, and every one that shares places.
struct Ask: Identifiable {
    struct Choice: Identifiable {
        let id = UUID()
        var label: String
        var role: ButtonRole?
        var name = ""
        var tap: () -> Void = {}
    }
    let id = UUID()
    var title: String
    var text: String
    var choices: [Choice]
    static func cancel(_ tap: @escaping () -> Void = {}) -> Choice { .init(label: tr("Cancel"), role: .cancel, name: "cancel", tap: tap) }
}

/// Where the app is: each tab keeps its own pages, and one sheet, question or message at a time.
final class Router: ObservableObject {
    struct Toast: Equatable {
        let id = UUID()
        var text: String
        var undo: (() -> Void)?
        static func == (a: Toast, b: Toast) -> Bool { a.id == b.id }
    }

    @Published var paths: [AppModel.Tab: [PageID]] = [:]
    @Published var welcome: [PageID] = []
    @Published var sheet: SheetID?
    @Published var ask: Ask?
    @Published private(set) var toast: Toast?
    @Published var showsNotes = false
    @Published var forcedDashboard = false
    /// Kept here, because a change of language builds every page anew.
    @Published var soundedOnly = false
    /// Languages picked on the first page; until the first pick the greeting goes through them all.
    @Published var languagePicks = 0

    func path(_ tab: AppModel.Tab) -> Binding<[PageID]> {
        Binding(get: { self.paths[tab] ?? [] }, set: { self.paths[tab] = $0 })
    }

    func push(_ page: PageID, on tab: AppModel.Tab) { paths[tab, default: []].append(page) }

    /// To a page of another tab, with a sheet that may be open closed first.
    func go(_ model: AppModel, _ tab: AppModel.Tab, _ pages: [PageID] = []) {
        sheet = nil
        paths[tab] = pages
        model.tab = tab
    }

    /// Back to where a phone without any connection starts.
    func home() { paths = [:]; welcome = []; sheet = nil }

    func say(_ text: String, undo: (() -> Void)? = nil) {
        let new = Toast(text: text, undo: undo)
        toast = new
        DispatchQueue.main.async { UIAccessibility.post(notification: .announcement, argument: text) }
        DispatchQueue.main.asyncAfter(deadline: .now() + (undo == nil ? 4 : 8)) { [weak self] in
            if self?.toast?.id == new.id { self?.toast = nil }
        }
    }

    func dismissToast() { toast = nil }

    #if DEBUG
    static let pages: [String: (AppModel.Tab, [PageID])] = [
        "checks": (.pi, [.checks]), "connection": (.pi, [.connection]), "bluetooth": (.pi, [.connection, .bluetooth]),
        "pairing": (.pi, [.connection, .pairing]), "link": (.pi, [.connection, .link]), "network": (.pi, [.connection, .network]),
        "health": (.pi, [.health]), "logs": (.pi, [.logs]), "diagnostics": (.pi, [.logs, .diagnostics]),
        "recent": (.pi, [.logs, .recentEvents]), "help": (.pi, [.help]), "help-contents": (.pi, [.help, .helpContents]),
        "sounds": (.settings, [.sounds]), "levels": (.settings, [.levels]), "notices": (.settings, [.notices]),
        "screen": (.settings, [.screen]), "lock": (.settings, [.lock]), "tile-preview": (.settings, [.lock, .tilePreview]),
        "carplay": (.settings, [.lock, .carplay]), "location": (.settings, [.location]), "demo": (.settings, [.demo]),
        "about": (.settings, [.about]), "reinstall": (.settings, [.about, .reinstall]), "limits": (.settings, [.about, .limits]),
        "server": (.settings, [.about, .server]), "language": (.settings, [.language]),
    ]
    static let sheets: [String: SheetID] = ["status": .status, "more": .more, "colours": .colours, "add-note": .addNote, "reading": .reading(154)]

    /// `--dark` or `--light`, whatever the phone says.
    @Published var scheme = Router.scheme(ProcessInfo.processInfo.arguments)

    private static func scheme(_ arguments: [String]) -> ColorScheme? {
        arguments.contains("--dark") ? .dark : arguments.contains("--light") ? .light : nil
    }

    /// For the pictures: `--page sounds`, `--sheet status`, `--notes`, `--dark`.
    func open(_ arguments: [String], _ model: AppModel) {
        if let wanted = Self.scheme(arguments), wanted != scheme { scheme = wanted }
        func value(_ name: String) -> String? {
            guard let at = arguments.firstIndex(of: name), at + 1 < arguments.count else { return nil }
            return arguments[at + 1]
        }
        if arguments.contains("--notes") { showsNotes = true }
        if let name = value("--page"), let (tab, pages) = Self.pages[name] { paths[tab] = pages; model.tab = tab }
        if let name = value("--welcome-page"), let (_, pages) = Self.pages[name] { welcome = Array(pages.suffix(1)) }
        if let name = value("--sheet"), let wanted = Self.sheets[name] {
            DispatchQueue.main.asyncAfter(deadline: .now() + 1.5) { self.sheet = wanted }
        }
    }
    #endif
}

extension View {
    /// Shows the router's question. Attached to the root and to every sheet: iOS shows it only over what is on top.
    func asks(_ router: Router, inSheet: Bool) -> some View {
        alert(router.ask?.title ?? "",
              isPresented: Binding(get: { router.ask != nil && (router.sheet != nil) == inSheet },
                                   set: { if !$0 { router.ask = nil } }),
              presenting: router.ask) { ask in
            ForEach(ask.choices) { choice in
                Button(choice.label, role: choice.role, action: choice.tap).accessibilityIdentifier(choice.name)
            }
        } message: { Text($0.text) }
    }
}
