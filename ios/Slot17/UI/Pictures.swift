#if DEBUG
import Foundation

/// Many pictures from one launch, for the tests: `--pictures "--page checks|--tab pi"`. Each part is what a launch of
/// its own would get. The test asks for a part by its number with a Darwin notification, and hears back once it shows.
enum Pictures {
    static let wanted = "nl.slot17.app.picture."
    static let shown = "nl.slot17.app.picture-shown."
    private static var show: (Int) -> Void = { _ in }

    static func listen(_ router: Router, _ model: AppModel, _ arguments: [String]) {
        guard let at = arguments.firstIndex(of: "--pictures"), at + 1 < arguments.count else { return }
        let parts = arguments[at + 1].split(separator: "|", omittingEmptySubsequences: false)
            .map { $0.split(separator: " ").map(String.init) }
        show = { number in
            guard parts.indices.contains(number) else { return }
            let part = parts[number]
            router.home()
            router.showsNotes = false
            model.tab = .live
            if let tab = part.firstIndex(of: "--tab"), tab + 1 < part.count, let wanted = AppModel.Tab(rawValue: part[tab + 1]) { model.tab = wanted }
            router.open(part, model)
            DispatchQueue.main.async { post(shown + "\(number)") }
        }
        for number in parts.indices {
            CFNotificationCenterAddObserver(CFNotificationCenterGetDarwinNotifyCenter(), nil, { _, _, name, _, _ in
                guard let name, let number = Int((name.rawValue as String).dropFirst(Pictures.wanted.count)) else { return }
                DispatchQueue.main.async { Pictures.show(number) }
            }, (wanted + "\(number)") as CFString, nil, .deliverImmediately)
        }
        post(shown + "ready")
    }

    private static func post(_ name: String) {
        CFNotificationCenterPostNotification(CFNotificationCenterGetDarwinNotifyCenter(), CFNotificationName(name as CFString), nil, nil, true)
    }
}
#endif
