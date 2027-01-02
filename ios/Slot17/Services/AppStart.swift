import Combine
import SwiftUI
import UIKit
import WidgetKit

/// The chosen language, and whether the first-start pages are due. Made before the model, which writes its log at once.
final class AppStart: ObservableObject {
    @Published private(set) var code = I18n.english
    /// The language chosen in the app; nil follows the phone.
    @Published private(set) var choice: String?
    @Published private(set) var choosingLanguage = false
    let languages = AppLanguage.languages()
    /// Told after every change, for the tile and the widget.
    var changed: () -> Void = {}

    init() {
        let arguments = ProcessInfo.processInfo.arguments
        #if DEBUG
        if arguments.contains("--fresh") {
            Self.forget()
            UserDefaults.standard.set(true, forKey: FirstInstall.startedKey)
        }
        if arguments.contains("--first-install") {
            UserDefaults.standard.removeObject(forKey: FirstInstall.startedKey)
            UserDefaults.standard.set(Self.build, forKey: FirstInstall.waitingKey)
        }
        #endif
        choosingLanguage = FirstInstall.showsWelcome(Self.traces())
        if choosingLanguage {
            UserDefaults.standard.set(Self.build, forKey: FirstInstall.waitingKey)
        } else {
            UserDefaults.standard.set(true, forKey: FirstInstall.startedKey)
            UserDefaults.standard.removeObject(forKey: FirstInstall.waitingKey)
        }
        let stored = UserDefaults.standard.string(forKey: AppLanguage.choiceKey)
        choice = AppLanguage.settle(choice: stored, system: Self.ownSystemLanguages,
                                    phone: Self.phoneLanguages, available: codes)
        if choice != stored { UserDefaults.standard.set(choice, forKey: AppLanguage.choiceKey) }
        #if DEBUG
        if let at = arguments.firstIndex(of: "--language"), at + 1 < arguments.count { choice = arguments[at + 1] }
        #endif
        apply()
    }

    private var codes: [String] { languages.map(\.code) }
    var language: I18n.Language { languages.first { $0.code == code } ?? languages[0] }
    var isRTL: Bool { language.isRTL }
    var locale: Locale { Locale(identifier: code) }

    /// What the phone's own list gives, whatever is chosen here.
    var phoneLanguage: I18n.Language {
        let found = I18n.match(Self.phoneLanguages, codes)
        return languages.first { $0.code == found } ?? languages[0]
    }

    func choose(_ new: String?) {
        choice = new
        let defaults = UserDefaults.standard
        defaults.set(new, forKey: AppLanguage.choiceKey)
        // iOS shows its own texts (permission questions) in the app's language from the next start on.
        if let new { defaults.set([new], forKey: AppLanguage.systemKey) } else { defaults.removeObject(forKey: AppLanguage.systemKey) }
        apply()
    }

    /// "Continue" on the first page.
    func languageDone() {
        UserDefaults.standard.set(true, forKey: FirstInstall.startedKey)
        UserDefaults.standard.removeObject(forKey: FirstInstall.waitingKey)
        choosingLanguage = false
    }

    private func apply() {
        let next = AppLanguage.resolve(choice: choice, preferred: Self.phoneLanguages, available: codes)
        AppLanguage.use(next)
        // Bars and system lists read their direction here; the app's own views get it from the environment.
        let rtl = languages.first { $0.code == next }?.isRTL ?? false
        UIView.appearance().semanticContentAttribute = rtl ? .forceRightToLeft : .forceLeftToRight
        if let group = SharedMarks.group { UserDefaults(suiteName: group)?.set(choice, forKey: AppLanguage.choiceKey) }
        WidgetCenter.shared.reloadAllTimelines()
        if #available(iOS 18.0, *) { ControlCenter.shared.reloadAllControls() }
        code = next
        changed()
    }

    private static var ownSystemLanguages: [String]? {
        guard let id = Bundle.main.bundleIdentifier else { return nil }
        if let own = UserDefaults.standard.persistentDomain(forName: id)?[AppLanguage.systemKey] as? [String] { return own }
        // Not listed there, but still in front of the phone's list: the choice made here stands.
        let list = UserDefaults.standard.stringArray(forKey: AppLanguage.systemKey) ?? []
        let chosen = UserDefaults.standard.string(forKey: AppLanguage.choiceKey)
        return list.count == 1 && list.first == chosen ? list : nil
    }

    /// The phone's list without this app's own choice in front of it.
    private static var phoneLanguages: [String] {
        guard ownSystemLanguages != nil else { return Locale.preferredLanguages }
        return UserDefaults.standard.persistentDomain(forName: UserDefaults.globalDomain)?[AppLanguage.systemKey] as? [String]
            ?? Locale.preferredLanguages
    }

    private static var build: String { AppModel.version }

    private static func traces() -> FirstInstall.Traces {
        let defaults = UserDefaults.standard
        let documents = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        return .init(started: defaults.bool(forKey: FirstInstall.startedKey),
                     waiting: defaults.string(forKey: FirstInstall.waitingKey) == build,
                     updated: ![nil, build].contains(defaults.string(forKey: FirstInstall.waitingKey)),
                     files: FirstInstall.files.contains { FileManager.default.fileExists(atPath: documents.appendingPathComponent($0).path) },
                     defaults: FirstInstall.defaults.contains { defaults.object(forKey: $0) != nil },
                     secrets: Keychain.load() != nil || Keychain.load(account: Keychain.bluetoothAccount) != nil)
    }

    #if DEBUG
    private static func forget() {
        for key in [AppLanguage.choiceKey, AppLanguage.systemKey, FirstInstall.waitingKey] { UserDefaults.standard.removeObject(forKey: key) }
    }
    #endif
}
