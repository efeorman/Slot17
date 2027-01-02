import SwiftUI
import UIKit

/// iPhone's rotation lock would otherwise block the dashboard, so the app can ask for it.
final class OrientationControl: NSObject, UIApplicationDelegate {
    static var allowed: UIInterfaceOrientationMask = .allButUpsideDown

    func application(_ application: UIApplication,
                     supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask {
        Self.allowed
    }

    /// Without telling iOS again, it keeps the old limit and the phone never turns sideways.
    static func release() {
        allowed = .allButUpsideDown
        guard let scene = UIApplication.shared.connectedScenes.first as? UIWindowScene else { return }
        scene.keyWindow?.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
    }

    func applicationWillTerminate(_ application: UIApplication) {
        AppModel.current?.appIsClosing()
    }

    static func request(_ mask: UIInterfaceOrientationMask, refused: @escaping () -> Void = {}) {
        allowed = mask
        guard let scene = UIApplication.shared.connectedScenes.first as? UIWindowScene else { return }
        scene.keyWindow?.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
        scene.requestGeometryUpdate(.iOS(interfaceOrientations: mask)) { _ in DispatchQueue.main.async(execute: refused) }
    }
}

@main
struct Slot17App: App {
    @UIApplicationDelegateAdaptor(OrientationControl.self) private var orientation
    @StateObject private var start: AppStart
    @StateObject private var model: AppModel
    @StateObject private var router = Router()
    @Environment(\.scenePhase) private var phase

    init() {
        // First: whether this is a new install can only be told before the model writes anything.
        let start = AppStart()
        _start = StateObject(wrappedValue: start)
        _model = StateObject(wrappedValue: AppModel())
    }

    /// Dark unless switched to light in Settings, whatever the phone does. The pictures may ask for one of the two.
    private var scheme: ColorScheme {
        #if DEBUG
        if let wanted = router.scheme { return wanted }
        #endif
        return model.settings.darkMode ? .dark : .light
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environmentObject(model)
                .environmentObject(model.bluetooth)
                .environmentObject(model.support)
                .environmentObject(start)
                .environmentObject(router)
                .environment(\.locale, start.locale)
                .environment(\.layoutDirection, start.isRTL ? .rightToLeft : .leftToRight)
                .tint(Theme.accent)
                .preferredColorScheme(scheme)
                .onAppear {
                    start.changed = { [weak model] in model?.languageChanged() }
                    #if DEBUG
                    router.open(ProcessInfo.processInfo.arguments, model)
                    Pictures.listen(router, model, ProcessInfo.processInfo.arguments)
                    #endif
                }
                .onChange(of: phase) { newPhase in
                    switch newPhase {
                    case .active: model.becameActive()
                    case .background: model.movedToBackground()
                    default: break
                    }
                }
        }
    }
}

struct RootView: View {
    @EnvironmentObject private var model: AppModel
    @EnvironmentObject private var bluetooth: BluetoothRoute
    @EnvironmentObject private var start: AppStart
    @EnvironmentObject private var router: Router
    @Environment(\.verticalSizeClass) private var verticalSize

    private var landscape: Bool { verticalSize == .compact }
    private var connected: Bool { model.hasLink || model.demo || bluetooth.paired }
    private var dashboard: Bool { landscape && connected && !start.choosingLanguage && model.tab == .live && (router.paths[.live] ?? []).isEmpty }

    var body: some View {
        content
            // Every text is read again when the language changes; the pages stay open.
            .id(start.code)
            .background(Theme.background.ignoresSafeArea())
            .overlay(alignment: .bottom) { ToastView().padding(.bottom, dashboard ? 12 : 66) }
            .sheet(item: $router.sheet) { sheet in
                AppSheet(sheet: sheet)
                    .asks(router, inSheet: true)
                    .environmentObject(model).environmentObject(bluetooth).environmentObject(model.support)
                    .environmentObject(start).environmentObject(router)
            }
            .asks(router, inSheet: false)
            .onChange(of: dashboard) { shown in
                applyScreenAwake()
                // Left in another way than by its own button, such as the end of the demo: the phone turns freely again.
                if !shown, router.forcedDashboard { closeDashboard() }
            }
            // A question or sheet keeps the words it was made with.
            .onChange(of: start.code) { _ in router.sheet = nil; router.ask = nil; router.dismissToast() }
            .onChange(of: model.settings.keepScreenOn) { _ in applyScreenAwake() }
            .onChange(of: connected) { if !$0 { router.home() } else { router.welcome = [] } }
            .onAppear { applyScreenAwake(); followPages() }
            .onChange(of: router.paths) { _ in followPages() }
            .onChange(of: model.tab) { _ in followPages() }
    }

    @ViewBuilder private var content: some View {
        if start.choosingLanguage {
            FirstLanguagePage()
        } else if !connected {
            NavigationStack(path: $router.welcome) {
                WelcomePage().navigationDestination(for: PageID.self) { PageView(page: $0, tab: nil) }
            }
        } else if dashboard {
            DashboardView(close: router.forcedDashboard ? closeDashboard : nil)
        } else {
            tabs
        }
    }

    private var tabs: some View {
        TabView(selection: $model.tab) {
            tab(.live, tr("Live"), "dot.radiowaves.left.and.right") { LiveView(openDashboard: openDashboard) }
            tab(.history, tr("History"), "clock.fill") { HistoryPage() }
            tab(.pi, tr("Pi"), "cpu.fill") { PiPage() }
            tab(.settings, tr("Settings"), "gearshape.fill") { SettingsPage() }
        }
    }

    private func tab<Content: View>(_ tab: AppModel.Tab, _ name: String, _ symbol: String,
                                    @ViewBuilder _ content: () -> Content) -> some View {
        NavigationStack(path: router.path(tab)) {
            content().navigationDestination(for: PageID.self) { PageView(page: $0, tab: tab) }
        }
        .tabItem { Label(name, systemImage: symbol).accessibilityIdentifier("tab-\(tab.rawValue)") }
        .tag(tab)
    }

    private func openDashboard() {
        router.forcedDashboard = true
        OrientationControl.request(.landscapeRight) {
            router.forcedDashboard = false
            OrientationControl.release()
        }
    }

    private func closeDashboard() {
        router.forcedDashboard = false
        OrientationControl.request(.portrait)
        // Hand rotation back to the phone once it has turned.
        DispatchQueue.main.asyncAfter(deadline: .now() + 1) { OrientationControl.release() }
    }

    /// The log lists change with every match, so the model fills them only while a page shows them.
    private func followPages() {
        let page = router.paths[model.tab]?.last
        model.showsLog = page == .recentEvents || page == .logs
        model.showsDiagnostics = page == .diagnostics
    }

    private func applyScreenAwake() {
        UIApplication.shared.isIdleTimerDisabled = dashboard && model.settings.keepScreenOn
    }
}

struct ToastView: View {
    @EnvironmentObject private var router: Router
    var body: some View {
        if let toast = router.toast {
            HStack(spacing: 12) {
                Text(toast.text).font(.subheadline.weight(.medium)).foregroundColor(Theme.text)
                    .fixedSize(horizontal: false, vertical: true)
                if let undo = toast.undo {
                    Button(tr("Undo")) { undo(); router.dismissToast() }
                        .font(.subheadline.weight(.bold)).foregroundColor(Theme.accent).frame(minWidth: 44, minHeight: 44)
                        .accessibilityIdentifier("undo")
                }
            }
            .padding(.horizontal, 18).padding(.vertical, toast.undo == nil ? 12 : 2)
            .floating(RoundedRectangle(cornerRadius: 22, style: .continuous))
            .padding(.horizontal, 16)
            .accessibilityElement(children: .contain).accessibilityIdentifier("toast")
        }
    }
}

/// Every page that is pushed, by its name.
struct PageView: View {
    let page: PageID
    /// Nil in the first-start pages, which have no tabs.
    let tab: AppModel.Tab?
    @EnvironmentObject private var router: Router

    private func open(_ page: PageID) {
        if let tab { router.push(page, on: tab) } else { router.welcome.append(page) }
    }

    var body: some View {
        switch page {
        case .checks: ChecksPage()
        case .connection: ConnectionPage(open: open)
        case .bluetooth: BluetoothPage(open: open)
        case .pairing: PairingPage()
        case .link: LinkPage()
        case .network: NetworkPage()
        case .health: HealthPage()
        case .logs: LogsPage(open: open)
        case .diagnostics: DiagnosticsPage()
        case .recentEvents: RecentEventsPage()
        case .serverLog(let name): LogFilePage(name: name, onServer: true)
        case .phonePiLog(let name): LogFilePage(name: name, onServer: false)
        case .help: HelpPage(open: open)
        case .helpContents: HelpContentsPage()
        case .sounds: SoundsPage()
        case .levels: LevelsPage()
        case .notices: NoticesPage()
        case .screen: ScreenPage()
        case .lock: LockPage(open: open)
        case .tilePreview: TilePreviewPage()
        case .carplay: CarPlayPage()
        case .location: LocationPage()
        case .demo: DemoPage()
        case .about: AboutPage(open: open)
        case .reinstall: ReinstallPage()
        case .limits: LimitsPage()
        case .server: ServerSettingsPage()
        case .language: LanguagePage()
        }
    }
}
