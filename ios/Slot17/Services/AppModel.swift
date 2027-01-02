import Combine
import SwiftUI
import UIKit
import WidgetKit

/// A request sent to the Pi and what became of it, for the Pi screen.
struct ActionState: Equatable {
    var id = ""
    var text = ""
    var level: Level = .idle
    var busy = false
}

final class AppModel: ObservableObject {
    enum Tab: String, CaseIterable, Identifiable {
        case live, history, pi, settings
        var id: String { rawValue }
    }

    @Published var tab: Tab = .live
    /// A page that lists the app's log is open; see `refresh`.
    var showsLog = false { didSet { if showsLog != oldValue { refresh() } } }
    /// The diagnostics page is open.
    var showsDiagnostics = false { didSet { if showsDiagnostics != oldValue { refresh() } } }
    @Published private(set) var headline = HeadlineStatus(level: .idle, title: "Starting…", detail: "")
    @Published private(set) var chain: [ChainItem] = []
    @Published private(set) var meters: [MeterRow] = []
    @Published private(set) var moreChannels = 0
    /// Channels in the list without the weak idle radios, for the tile's count of others (1.13.0).
    private var activeChannels = 0
    /// The channels beyond the three meters, most important first.
    @Published private(set) var extraMeters: [MeterRow] = []
    @Published private(set) var showBars = false
    @Published private(set) var receiverQuiet = false
    @Published private(set) var mutedSeconds = 0
    @Published private(set) var soundLine = ""
    @Published private(set) var soundOK = false
    /// The sound stopped after a problem and is being started again.
    @Published private(set) var soundRecovering = false
    /// What became of the last sound test, in words; empty before one.
    @Published private(set) var soundTest = ""
    @Published private(set) var soundTestOK = true
    /// The lists of History. In the demo they are the demo's own and the real ones stand aside.
    @Published private var records = DriveRecords()
    private(set) var sightings: [Sighting] {
        get { records.sightings }
        set { records.sightings = newValue }
    }
    private(set) var alerts: [AlertRecord] {
        get { records.alerts }
        set { records.alerts = newValue }
    }
    @Published private(set) var logLines: [String] = []
    @Published private(set) var serverLogs: [ServerLogEntry] = []
    @Published private(set) var serverLogsNote = ""
    @Published private(set) var logUpload = ActionState()
    @Published private(set) var piLogs = ActionState()
    @Published private(set) var powerOff = ActionState()
    @Published private(set) var stopAction = ActionState()
    /// The Pushover switch on the car computer: what was last asked from this phone.
    @Published private(set) var pushoverAction = ActionState()
    @Published private(set) var recordingAction = ActionState()
    @Published private(set) var doctorAction = ActionState()
    @Published private(set) var noticePermission = "Not asked yet"
    /// What this phone asked for, until the car computer reports the same (or the request fails).
    @Published private(set) var pushoverWanted: Bool?
    @Published private(set) var recordingWanted: Bool?
    @Published private(set) var diagnostics: [(String, String)] = []
    @Published private(set) var hasLink = false
    @Published private(set) var linkHost = ""
    /// The link is https: encrypted all the way (a hosted server), unlike the plain HTTP of an own server.
    @Published private(set) var linkIsHttps = false
    @Published private(set) var banner = ""
    @Published private(set) var style = DisplayStyle()
    @Published private(set) var configStatus = "Built-in settings"
    @Published private(set) var markSummary = MarkSummary()
    @Published private(set) var driveUpload = ActionState()
    @Published private(set) var liveTileStatus = "Off"
    @Published var settings = AlertSettings() {
        didSet {
            guard settings != oldValue else { return }
            // Remember what the operator changed by hand, so the server's file leaves it alone.
            // (Setting a property inside its own didSet does not call didSet again.)
            if !applyingRemote { settings.overrides.formUnion(AlertSettings.changedKeys(oldValue, settings)) }
            if oldValue.sound, !settings.sound {
                engine.clearWaiting()
                cancelSounds("sound is switched off")
            }
            if settings.standbySound != oldValue.standbySound {
                note("sound for radios on standby: \(settings.standbySound.rawValue)")
            }
            JSONStore.save(settings, "settings.json")
            applyAudioSettings()
            location.trackEvery = settings.trackEvery
            if settings.recordLocation != oldValue.recordLocation {
                if settings.recordLocation { location.start(asking: true) } else { location.stop() }
            }
            if settings.summaryWindow != oldValue.summaryWindow { recomputeSummary() }
            if settings.liveActivity && !oldValue.liveActivity { liveTile?.allowImmediateStart() }
            if settings.faultNotices && !oldValue.faultNotices { notices?.ask() }
            refresh()
        }
    }
    @Published var demo = false {
        didSet {
            guard demo != oldValue else { return }
            newSession()
            resetLink()
            demoStart = Mono.now()
            if demo { client.closeStream() }
            applyDemo()
            if !demo {
                connect()
                takePendingMarks()
            }
            refresh()
        }
    }

    let log = EventLog()
    let audio = AudioAlerts()
    let location = LocationService()
    private var applyingRemote = false
    private var remote: RemoteConfig?
    private var remoteVersion: String?
    private var soundRetryNeeded = false
    /// The server's sounds still on their way.
    private var soundsLoading: Set<SoundKind> = []
    private var lastConfigFetch = -Double.infinity
    private var carGoneSince: Double?
    private var driveUploadDoneThisStop = false
    private let client = ServerClient()
    private let tracker = LinkTracker()
    /// The Bluetooth route to the car computer, beside the server (1.4.0).
    let bluetooth = BluetoothRoute()
    /// Support packages from the Pi screen (1.5.0).
    let support = SupportRoute()
    /// The phone's last round trip to the server, in milliseconds.
    var phoneRoundTripMS: Double? { tracker.lastRoundTrip.map { $0 * 1000 } }
    private var engine = AlertEngine()
    private var tickTimer: DispatchSourceTimer?
    private var mutedUntil = -Double.infinity
    private var lastProbeAt = -Double.infinity
    private var probing = false
    private var lastAuthRetry = -Double.infinity
    private var lastTick = Mono.now()
    private var suspensions = 0
    private var messages = 0
    private var lastQuietTone = -Double.infinity
    private var wasLiveAt: Double?
    private var linkToneOutageDone = false
    private var asleep = false
    private var driveRetryAt = -Double.infinity
    /// Bumped whenever the link changes, so a late answer from the previous server is ignored.
    private var linkGeneration = 0
    /// The link, the pairing and the demo, for work that takes a while (`newSession`).
    private let session = Session()
    private var soundLedger = SoundLedger()
    private var lastCarLiveAt = -Double.infinity
    private var tickInterval = 0.25
    private var phoneReports: PhoneReports?
    private var linkWarningRefusalNoted = false
    private var listeningSince = Mono.now()
    private var expectedStop = ExpectedStop()
    private var noDataSince: Double?
    private var demoStart = Mono.now()
    private var demoSeq = 0
    private var demoBeat = 0
    private var standbyTicker = StandbyTicker()
    /// Standby pips played since the app started, and when the log last said so (once a minute at most, 1.12.0).
    private var standbyPips = 0
    private var standbyPipsNoted = -Double.infinity
    private var lastResend = -Double.infinity
    private var lastOpsAt = -Double.infinity
    private var lastHistorySave = Mono.now()
    private var historyDirty = false
    private var pendingActionKinds: [String: String] = [:]
    private var liveTile: LiveTileController?
    /// Set once the tile was ended because the car was gone; it starts again only with a new drive.
    private var liveTileEndedForStop = false
    /// Becomes true the first time the person opens the app, and stays true until the app ends.
    private var listening = false
    private var lastLagNote = -Double.infinity
    /// Which software state the tile last announced, and since when.
    private var softwareKey = ""
    private var interference = InterferenceMeter()
    /// Whole-band interference in about the last minute, as a percent of the detector's windows.
    var interferencePercent: Double? { interference.percent }
    private var softwareSince = -Double.infinity
    private var notices: PhoneNotices?
    private var faultNotices = FaultNotices()

    init() {
        settings = JSONStore.load("settings.json", as: AlertSettings.self) ?? AlertSettings()
        records = DriveRecords(alerts: JSONStore.load("alerts.json", as: [AlertRecord].self) ?? [],
                               sightings: JSONStore.load("sightings.json", as: [Sighting].self) ?? [])
        audio.log = { [weak self] in self?.note($0) }
        audio.onResult = { [weak self] in self?.soundResult($0) }
        audio.onStateChange = { [weak self] in self?.refresh() }
        client.onMessage = { [weak self] in self?.received($0) }
        bluetooth.sendOp = { [weak self] kind, fields, apply in self?.sendOp(kind: kind, fields: fields, update: apply) }
        bluetooth.carState = { [weak self] in self?.carStateNow }
        bluetooth.carStateAge = { [weak self] in self?.carStateAge }
        bluetooth.deliver = { [weak self] matches, at in self?.bluetoothMatches(matches, receivedAt: at) }
        bluetooth.answered = { [weak self] in self?.bluetoothAnswers($0) }
        bluetooth.fileArrived = { [weak self] in self?.bluetoothFile($0) }
        bluetooth.changed = { [weak self] in
            guard let self else { return }
            self.refresh()
            if self.listening { self.updateLiveTile(Mono.now()) }
        }
        bluetooth.note = { [weak self] in self?.note($0) }
        bluetooth.otherPi = { [weak self] in
            guard let self else { return }
            self.newSession()
            self.records.failUnsent(Self.linkChangedDetail)     // kept here, never for the next Pi
            self.saveSightings()
        }
        support.client = client
        support.session = session
        support.sendOp = { [weak self] kind, fields, apply in self?.sendOp(kind: kind, fields: fields, update: apply) }
        support.carState = { [weak self] in self?.demo == true ? nil : self?.carStateNow }
        support.phoneFiles = { [weak self] log, places, then in self?.supportPhoneFiles(log: log, places: places, then: then) }
        support.phoneData = { [weak self] log, places, done in self?.supportPhoneData(log: log, places: places, done: done) }
        support.note = { [weak self] in self?.note($0) }
        client.onStreamEvent = { [weak self] in self?.note($0) }
        client.onUnauthorised = { [weak self] in self?.unauthorised() }
        applyAudioSettings()
        location.log = { [weak self] in self?.note($0) }
        location.onChange = { [weak self] in self?.refresh() }
        location.trackEvery = settings.trackEvery
        let arguments = ProcessInfo.processInfo.arguments
        UIDevice.current.isBatteryMonitoringEnabled = true
        note("app started, version \(Self.version); phone temperature \(Self.thermalText); battery \(Self.batteryText)")
        note(SharedMarks.group.map { "widget sharing on (App Group \($0))" }
             ?? "widget sharing off: this signing kept no App Group, so the widget shows only its buttons")
        for name in [UIDevice.batteryLevelDidChangeNotification, UIDevice.batteryStateDidChangeNotification] {
            NotificationCenter.default.addObserver(forName: name, object: nil, queue: .main) { [weak self] _ in
                self?.note("battery \(Self.batteryText); phone temperature \(Self.thermalText)")
            }
        }
        phoneReports = PhoneReports(note: { [weak self] in self?.note($0) })
        NotificationCenter.default.addObserver(forName: ProcessInfo.thermalStateDidChangeNotification, object: nil, queue: .main) { [weak self] _ in
            self?.note("phone temperature is now \(Self.thermalText)")
        }
        #if DEBUG
        if arguments.contains("--fresh") { freshForTests() }
        if let at = arguments.firstIndex(of: "--link"), at + 1 < arguments.count { _ = Keychain.save(arguments[at + 1]) }
        #endif
        loadLink()
        loadCachedConfig()
        #if DEBUG
        if arguments.contains("--demo") { demo = true; applyDemo() }
        if let at = arguments.firstIndex(of: "--tab"), at + 1 < arguments.count,
           let wanted = Tab(rawValue: arguments[at + 1]) { tab = wanted }
        #endif
        // Not started here. iOS sometimes starts this app in the background by itself, also after it
        // was swiped away (seen in the log on 8 November); only opening the app starts sound and link.
        recomputeSummary()
        loadPhonePiLogs()
        #if DEBUG
        if arguments.contains("--seed-pending-mark") {
            MarkInbox.standard.add(PendingMark(label: .police, seenAt: Date().addingTimeInterval(-60), place: nil))
        }
        #endif
        Self.current = self
        takePendingMarks()
        liveTile = LiveTileController(note: { [weak self] in self?.note($0) })
        notices = PhoneNotices(log: { [weak self] in self?.note($0) })
        notices?.onChange = { [weak self] in
            guard let self, let text = self.notices?.permission, text != self.noticePermission else { return }
            self.noticePermission = text
        }
        refresh()
        closeIfNeverOpened()
        #if DEBUG
        if let at = arguments.firstIndex(of: "--force-sleep-after"), at + 1 < arguments.count, let seconds = Double(arguments[at + 1]) {
            DispatchQueue.main.asyncAfter(deadline: .now() + seconds) { [weak self] in self?.goToSleep("test") }
        }
        if let at = arguments.firstIndex(of: "--simulate-close-after"), at + 1 < arguments.count, let seconds = Double(arguments[at + 1]) {
            DispatchQueue.main.asyncAfter(deadline: .now() + seconds) { OrientationControl().applicationWillTerminate(UIApplication.shared) }
        }
        #endif
    }

    /// Opened by the person: everything that listens and makes sound starts now.
    private func startListening() {
        listening = true
        listeningSince = Mono.now()
        // The time before the open was not a suspension or a lag.
        lastTick = Mono.now()
        audio.arm()
        if settings.recordLocation { location.start() }
        if !demo { connect() }
        bluetooth.start()
        startTick()
    }

    /// Started by iOS with nobody opening the app: stay silent, and take away a tile left behind by an
    /// earlier run, since nothing is listening. A normal open arrives well within this wait.
    private func closeIfNeverOpened() {
        let task = UIApplication.shared.beginBackgroundTask(expirationHandler: nil)
        let release = { UIApplication.shared.endBackgroundTask(task) }
        DispatchQueue.main.asyncAfter(deadline: .now() + 3) { [weak self] in
            guard let self, !self.listening else { return release() }
            self.note("started by iOS in the background: staying silent until the app is opened")
            guard let tile = self.liveTile, tile.isRunning else { return release() }
            tile.end(final: self.endedTileState(Mono.now()), reason: "the app was not opened", immediately: true, finished: release)
        }
    }

    /// iOS is ending the app, for example because it was swiped away. Not every ending announces itself.
    func appIsClosing() {
        note("the app is being closed")
        log.flush()
        saveHistory()
        location.saveTrack()
        JSONStore.flush()
        liveTile?.endAndWait(final: endedTileState(Mono.now()), reason: "the app was closed")
    }

    /// For a widget button, which runs outside any screen.
    static weak var current: AppModel?

    static var batteryText: String {
        let level = UIDevice.current.batteryLevel
        let percent = level < 0 ? "unknown" : "\(Int((level * 100).rounded()))%"
        switch UIDevice.current.batteryState {
        case .charging: return percent + ", charging"
        case .full: return percent + ", full"
        case .unplugged: return percent + ", not charging"
        default: return percent
        }
    }

    /// iOS's own measure; it slows the phone down at serious and critical.
    static var thermalText: String {
        switch ProcessInfo.processInfo.thermalState {
        case .nominal: return "normal"
        case .fair: return "fair"
        case .serious: return "serious"
        case .critical: return "critical"
        @unknown default: return "unknown"
        }
    }

    static var version: String {
        let info = Bundle.main.infoDictionary
        return "\(info?["CFBundleShortVersionString"] ?? "?") (\(info?["CFBundleVersion"] ?? "?"))"
    }

    #if DEBUG
    private func freshForTests() {
        Keychain.delete()
        log.clear()
        records = DriveRecords()
        for name in ["alerts.json", "sightings.json"] {
            try? FileManager.default.removeItem(at: Self.configCache.deletingLastPathComponent().appendingPathComponent(name))
        }
        MarkInbox.standard.clear()
        LinkBoundary.since = Date(timeIntervalSince1970: 0)
        LinkBoundary.pairedSince = Date(timeIntervalSince1970: 0)
        UserDefaults.standard.removeObject(forKey: Self.driveMoreKey)
        settings = AlertSettings()
        location.clearTrack()
        try? FileManager.default.removeItem(at: Self.configCache)
        UserDefaults.standard.removeObject(forKey: "lastDriveUpload")
    }
    #endif

    // MARK: Connection

    private func loadLink() {
        let link = Keychain.load().flatMap(ServerLink.parse)
        client.configure(link)
        hasLink = link != nil
        linkIsHttps = link?.base.scheme?.lowercased() == "https"
        if let link, let host = link.base.host {
            linkHost = link.base.port.map { "\(host):\($0)" } ?? host
        } else {
            linkHost = ""
        }
    }

    /// Returns a reason if the text is not a private link.
    func setLink(_ text: String) -> String? {
        guard let link = ServerLink.parse(text) else { return "That is not a private link. It looks like http://address:port/?key=..." }
        // Another key can be another account on the same host, so any change counts. The boundary comes before the link:
        // whenever the app ends in between, no older record can reach the new server.
        let other = link != client.link, before = LinkBoundary.since
        if other { LinkBoundary.since = Date() }
        guard Keychain.save(text.trimmingCharacters(in: .whitespacesAndNewlines)) else {
            LinkBoundary.since = before
            return "The phone could not store it."
        }
        if other { newSession() }
        loadLink()
        if other { forgetServerSettings() }
        resetLink()
        connect()
        note("private link changed; server \(linkHost)")
        refresh()
        return nil
    }

    func removeLink() {
        Keychain.delete()
        client.closeStream()
        newSession()
        loadLink()
        resetLink()
        refresh()
    }

    /// Another link, another Pi, or the demo on or off: work under way ends here, and nothing of it shows or sounds.
    private func newSession() {
        cancelSounds("the sound failed: cut off, and the audio was needed for something else")
        soundLedger.clear()
        session.change()
        clearPending()
        stopAttempt.clear()
        // Also what already ended well: an old power off must not explain a new fault.
        powerOff = ActionState()
        stopAction = ActionState()
        forgetServerAnswers()
    }

    /// What the previous server said, and uploads to it that will not be heard of again.
    private func forgetServerAnswers() {
        driveUpload = ActionState()
        logUpload = ActionState()
        serverLogs = []
        serverLogsNote = ""
        driveRetryAt = -Double.infinity
        support.linkChanged()
    }

    /// Another server's rules, words and sounds must not stay in use on this one.
    private func forgetServerSettings() {
        try? FileManager.default.removeItem(at: Self.configCache)
        remote = nil
        remoteVersion = nil
        soundRetryNeeded = false
        UserDefaults.standard.set(Date().timeIntervalSince1970, forKey: "lastDriveUpload")
        UserDefaults.standard.set(false, forKey: Self.driveMoreKey)
        records.failUnsent(Self.linkChangedDetail)
        saveSightings()
        applyingRemote = true
        var updated = settings
        updated.restoreBuiltInRules()
        settings = updated
        applyingRemote = false
        banner = ""
        style = DisplayStyle()
        for kind in [SoundKind.urgent, .chime, .call, .warning, .linkLost] {
            audio.setSound(kind, samples: SoundSynth.render(kind.builtIn))
        }
        configStatus = "Built-in settings"
    }

    static let demoNote = Demo.note
    private static let linkChangedDetail = "Not sent: the private link changed"
    /// Entering: the real lists stand aside and nothing reaches the Pi. Leaving: they come back, the demo's go.
    private func applyDemo() {
        tracker.demo = demo
        bluetooth.demo = demo
        support.demo = demo
        location.setDemo(demo)
        // On disk before the demo begins: the app may be ended at any moment in it.
        if demo { saveHistory(); saveSightings(); JSONStore.flush() }
        if demo { records.enterDemo() } else { records.leaveDemo() }
        serverLogs = []
        serverLogsNote = ""
        saveHistory()
        recomputeSummary()
    }

    private func saveSightings() { JSONStore.save(records.saved.sightings, "sightings.json") }

    private func resetLink() {
        linkGeneration += 1
        // Their answers will be dropped: asked for again with the next settings.
        if !soundsLoading.isEmpty { soundRetryNeeded = true }
        soundsLoading = []
        probing = false
        tracker.reset()
        engine = AlertEngine()
        wasLiveAt = nil
        linkToneOutageDone = false
        expectedStop = ExpectedStop()
        lastProbeAt = -Double.infinity
    }

    private func connect() {
        guard hasLink, !demo else { return }
        client.openStream()
        probe()
        fetchConfig()
    }

    // MARK: Settings from the server

    private static var configCache: URL {
        FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("remote-config.json")
    }

    /// The last good settings stay in use when the server cannot be reached.
    private func loadCachedConfig() {
        guard let data = try? Data(contentsOf: Self.configCache), let decoded = RemoteConfig.decode(data),
              decoded.config.problems.isEmpty else { return }
        applyRemote(version: decoded.version, config: decoded.config, source: "saved copy")
    }

    func fetchConfig() {
        guard hasLink, !demo else { return }
        lastConfigFetch = Mono.now()
        let generation = linkGeneration
        client.fetchConfig { [weak self] result in
            guard let self, generation == self.linkGeneration else { return }
            switch result {
            case .success(let data):
                guard let decoded = RemoteConfig.decode(data) else {
                    self.configStatus = "Server settings unreadable; keeping the current ones"
                    self.note("PROBLEM server settings could not be read")
                    return
                }
                let problems = decoded.config.problems
                guard problems.isEmpty else {
                    self.configStatus = "Server settings refused: \(problems.prefix(2).joined(separator: "; "))"
                    self.note("PROBLEM server settings refused: \(problems.joined(separator: "; "))")
                    return
                }
                guard decoded.version != self.remoteVersion || self.soundRetryNeeded else { return }
                try? data.write(to: Self.configCache, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
                self.applyRemote(version: decoded.version, config: decoded.config, source: "server")
            case .failure(let error):
                if ServerClient.status(of: error) == 404, self.remote == nil {
                    self.configStatus = "Built-in settings (none on the server)"
                }
            }
        }
    }

    private func applyRemote(version: String, config: RemoteConfig, source: String) {
        remote = config
        remoteVersion = version
        applyingRemote = true
        var updated = settings
        updated.apply(config)
        settings = updated
        applyingRemote = false
        banner = config.message ?? ""
        soundRetryNeeded = false
        soundsLoading = []
        var newStyle = DisplayStyle()
        newStyle.apply(config.display)
        if newStyle != style { style = newStyle }
        for kind in [SoundKind.urgent, .chime, .call, .warning, .linkLost] {
            let name = kind == .linkLost ? "link_lost" : kind.rawValue
            let spec = config.sounds?[name] ?? kind.builtIn
            if let wav = spec.wav {
                loadServerSound(kind, wav)
            } else {
                audio.setSound(kind, samples: SoundSynth.render(spec))
            }
        }
        configStatus = source == "server" ? "Server, version \(version)" : "Saved copy of server version \(version)"
        note("settings \(version) applied from the \(source)\(settings.overrides.isEmpty ? "" : "; kept your own: \(settings.overrides.sorted().joined(separator: ", "))")")
    }

    private func loadServerSound(_ kind: SoundKind, _ name: String) {
        let generation = linkGeneration, version = remoteVersion
        soundsLoading.insert(kind)
        client.fetchSound(name) { [weak self] result in
            guard let self, generation == self.linkGeneration, version == self.remoteVersion else { return }
            self.soundsLoading.remove(kind)
            if case .success(let data) = result, let samples = self.audio.samples(fromWAV: data) {
                self.audio.setSound(kind, samples: samples)
                self.note("sound \(kind.rawValue) now plays \(name) from the server")
            } else {
                self.soundRetryNeeded = true
                self.note("PROBLEM sound \(name) could not be used; \(kind.rawValue) keeps its current sound for now")
            }
        }
    }

    /// Drops the operator's own changes to rules, so the server's (or built-in) values apply again.
    func useServerSettings() {
        applyingRemote = true
        var reset = settings
        let defaults = AlertSettings()
        reset.overrides = []
        reset.red = defaults.red
        reset.yellow = defaults.yellow
        reset.quietRed = defaults.quietRed
        reset.quietGap = defaults.quietGap
        if let remote { reset.apply(remote) }
        settings = reset
        applyingRemote = false
        note("own rule changes cleared; using \(remote == nil ? "built-in" : "server") settings")
    }

    private func probe(newConnection: Bool = false) {
        guard !probing, !demo, hasLink else { return }
        probing = true
        lastProbeAt = Mono.now()
        let generation = linkGeneration
        client.probe(newConnection: newConnection) { [weak self] result, begin, end in
            guard let self, generation == self.linkGeneration else { return }
            self.probing = false
            switch result {
            case .success(let message):
                // The server answers and the stream still says nothing: that connection is stuck, open another.
                let silent = end - self.client.streamAliveAt
                if newConnection, !self.asleep, !self.tracker.authFailed,
                   LinkTracker.mayReopen(silent: silent, sinceOpen: end - self.client.openedAt, emptyOpens: self.client.emptyOpens) {
                    self.note(String(format: "stream silent for %.1f s while the server answers: opened again", silent))
                    self.client.openStream()
                }
                self.handleAcceptance(self.tracker.applyProbe(message, begin: begin, end: end), message)
                self.refresh()
                if self.listening { self.updateLiveTile(Mono.now()) }
            case .failure(let error):
                if ServerClient.status(of: error) == 401 { self.unauthorised() }
            }
        }
    }

    private func unauthorised() {
        guard !tracker.authFailed else { return }
        tracker.authFailed = true
        engine.clearWaiting()
        client.closeStream()
        note("PROBLEM the server refused the private link")
        refresh()
    }

    private func received(_ message: ServerMessage) {
        guard !demo else { return }
        handleAcceptance(tracker.accept(message, now: Mono.now()), message)
        if message.release != nil { announceUpdates() }
        if !tracker.clockReady(Mono.now()), Mono.now() - lastProbeAt >= 2 { probe() }
        refresh()
        if listening { updateLiveTile(Mono.now()) }
    }

    private func handleAcceptance(_ result: LinkTracker.Acceptance, _ message: ServerMessage) {
        if result == .refused { return }
        messages += 1
        if result == .freshAndNewScope { engine.resetContext() }
        if result == .fresh || result == .freshAndNewScope {
            if let detector = message.state?.detector, let windows = detector.windows, let wide = detector.wholeBandWindows {
                interference.add(at: Mono.now(), windows: windows, wide: wide)
            }
            serverMatches(message.state?.matches ?? [])
            engine.ingest(message.state?.matches ?? [], frame: tracker.frame,
                          channels: message.state?.channels ?? [], scope: tracker.scope)
        }
        flushMatches()
        applyOps(message.ops ?? [], command: message.command, at: message.command?.age.map { message.serverMono - $0 })
    }

    /// Matches from the server: counted for the route figures, and an alert first heard over Bluetooth takes the
    /// server's id, so the drive report can find it.
    private func serverMatches(_ matches: [MatchRow]) {
        let now = Mono.now()
        for match in matches {
            let key = MatchKey.of(match)
            bluetooth.serverMatch(key, at: now)
            if let index = alerts.firstIndex(where: { $0.id == "bt:" + key }) {
                soundLedger.renamed(alerts[index].id, match.id)
                alerts[index].id = match.id
                historyDirty = true
            }
        }
    }

    /// Matches over Bluetooth: their age counts from when they arrived, so no server clock is needed.
    private func bluetoothMatches(_ matches: [MatchRow], receivedAt: Double) {
        guard !demo else { return }
        engine.ingest(matches, frame: nil, channels: bluetooth.feed.channels, scope: tracker.scope, receivedAt: receivedAt)
        flushMatches()
        refresh()
        if listening { updateLiveTile(Mono.now()) }
    }

    private func flushMatches() {
        let now = Mono.now()
        var started: [Int] = []
        let context = AlertEngine.Context(
            now: now, live: tracker.live(now) || (!demo && bluetooth.feed.live(now)), mayHold: tracker.mayHoldMatches(now), scope: tracker.scope,
            settings: settings, armed: audio.armed, audioProblem: audio.problem, mutedUntil: mutedUntil,
            age: { [tracker] waiting in
                if let receivedAt = waiting.receivedAt { return waiting.match.age + (now - receivedAt) }
                guard let frame = waiting.frame else { return .infinity }
                return waiting.match.age + tracker.elapsed(frame, now)
            },
            play: { [audio, self] in
                let tag = soundLedger.next()
                let refused = audio.play($0, tag: tag)
                if refused == nil { started.append(tag) }
                return refused
            })
        // One sound for each alert that played, in the same order.
        for decision in engine.flush(context) {
            if case .played = decision.outcome, !started.isEmpty {
                soundLedger.belongs(started.removeFirst(), to: decision.id, sound: decision.sound)
            }
            record(decision)
        }
    }

    private func record(_ d: AlertDecision) {
        var sound: SoundKind?
        var reason = ""
        switch d.outcome {
        case .played(let kind):
            sound = kind
            note(String(format: "%@ for L%d, %@, %.1f s old", kind.rawValue, d.channel, Self.db(d.strength), d.age))
        case .silent(let why):
            reason = why
            note(String(format: "silent for L%d, %@: %@", d.channel, Self.db(d.strength), why))
        }
        alerts.insert(AlertRecord(id: d.id, at: Date(), channel: d.channel, strength: d.strength, age: d.age,
                                  sound: sound, reason: reason, place: settings.recordLocation && !demo ? location.place : nil,
                                  rule: d.rule), at: 0)
        if alerts.count > 1000 { alerts.removeLast(alerts.count - 1000) }
        historyDirty = true
        if sound != nil { recomputeSummary() }
    }

    private func recomputeSummary() {
        markSummary = MarkSummary.make(alerts: alerts, sightings: sightings, window: settings.summaryWindow)
    }

    private static func db(_ value: Double?) -> String {
        value.map { String(format: "%.1f dB", $0) } ?? "no strength"
    }

    private static let mutedReason = "muted by the speaker button"
    private var cancelReason = AppModel.mutedReason

    /// Sounds that have not begun do not begin any more; their alerts say why.
    private func cancelSounds(_ reason: String) {
        cancelReason = reason
        audio.cancelWaiting()
        cancelReason = Self.mutedReason
    }

    /// The alert whose sound was not heard says so. Nothing for the sounds of no alert, or of an earlier session.
    private func notHeard(_ kind: SoundKind, _ tag: Int?, _ reason: String) {
        guard let tag, let alert = soundLedger.take(tag) else { return }
        if let index = alerts.firstIndex(where: { $0.id == alert.id }) {
            alerts[index].sound = nil
            alerts[index].reason = reason
            historyDirty = true
            recomputeSummary()
        }
        engine.soundFailed(kind, sound: alert.sound)
    }

    private func soundResult(_ result: AudioAlerts.Result) {
        switch result {
        case .played(let kind, let peak, true, _):
            // The mixer gave signal for the sound's whole length. Whether a speaker made it, the app cannot know.
            note(String(format: "sound test played: %@, peak %.1f dBFS, output %@", kind.rawValue, peak, audio.routeName))
            soundTestOK = true
            soundTest = settings.volume < 0.05
                ? "Test sent to \(audio.routeName), but the app's volume is at zero."
                : "Test sent to \(audio.routeName). Heard nothing? Turn up the volume there while it plays."
        case .failed(let kind, let why, true, _):
            note("PROBLEM sound test \(kind.rawValue) \(why)")
            soundTestOK = false
            soundTest = "Test not played: \(why). Try again; if it stays silent, close the app and open it again."
        case .played(let kind, let peak, false, let tag):
            if let tag { _ = soundLedger.take(tag) }
            // Standby pips: a count once a minute at most, not a line each.
            if kind == .standby || kind == .standbyClose {
                standbyPips += 1
                let now = Mono.now()
                if now - standbyPipsNoted >= 60 {
                    standbyPipsNoted = now
                    note(String(format: "standby pips played: %d since the app started, peak %.1f dBFS", standbyPips, peak))
                }
                return
            }
            note(String(format: "sound played: %@, peak %.1f dBFS, output %@", kind.rawValue, peak, audio.routeName))
        case .cancelled(let kind, let tag):
            // Muted before it began: the match behind it was silent after all.
            note("\(kind.rawValue) cancelled before it started")
            notHeard(kind, tag, cancelReason)
        case .failed(let kind, let why, false, let tag):
            note("PROBLEM sound \(kind.rawValue) \(why)")
            notHeard(kind, tag, "the sound failed: \(why)")
            refresh()
            if listening, !asleep { updateLiveTile(Mono.now()) }    // it must not go on naming a beep nobody heard
        }
    }

    // MARK: The regular tick

    private func startTick() {
        guard tickTimer == nil else { return }
        let timer = DispatchSource.makeTimerSource(queue: .main)
        timer.schedule(deadline: .now() + tickInterval, repeating: tickInterval, leeway: .milliseconds(50))
        timer.setEventHandler { [weak self] in self?.tick() }
        timer.resume()
        tickTimer = timer
    }

    /// 4 a second on screen, once a second behind it. Sounds and the tile do not wait for this: both act
    /// the moment a message arrives (`received`).
    private func setTickInterval(_ seconds: Double) {
        guard seconds != tickInterval else { return }
        tickInterval = seconds
        tickTimer?.schedule(deadline: .now() + seconds, repeating: seconds, leeway: .milliseconds(seconds >= 1 ? 200 : 50))
    }

    private func tick() {
        let now = Mono.now()
        guard !asleep else {
            lastTick = now
            return
        }
        // A tick much later than due, that is not a suspension, means the app really lagged.
        let late = now - lastTick
        if late > tickInterval + 1, late <= 5, now - lastLagNote >= 60 {
            lastLagNote = now
            note(String(format: "app lagged: %.1f s between ticks; phone temperature %@", late, Self.thermalText))
        }
        if now - lastTick > 5 {
            suspensions += 1
            note(String(format: "PROBLEM iPhone stopped this app for %.0f s", now - lastTick))
        }
        lastTick = now
        if demo {
            let message = demoMessage(now)
            handleAcceptance(tracker.accept(message, now: now), message)
        }
        watchdog(now)
        flushMatches()
        checkEquipmentTones(now)
        checkAutoSleep(now)
        checkDriveEnded(now)
        bluetooth.settle(now)
        support.settle(now)
        checkPending(now)
        updateLocationPower(now)
        resendPending(now)
        checkFaultNotices(now)
        if hasLink, !demo, now - lastConfigFetch >= 300 { fetchConfig() }
        if historyDirty && now - lastHistorySave > 20 { saveHistory() }
        refresh()
        updateLiveTile(now)
    }

    // MARK: The Live Activity (Lock Screen, Dynamic Island, CarPlay Dashboard)

    private func liveTileState(_ now: Double) -> LiveTileState {
        // The same test as the meters: fresh car data, a usable clock, and the key accepted.
        // A server that answers while the Pi's data is old is not "listening".
        let carFresh = tracker.frame != nil && tracker.clockReady(now) && tracker.carAge(now) <= LinkTracker.carStale
            && tracker.sinceRx(now) <= LinkTracker.linkLost && !tracker.authFailed
        let bluetoothLive = !demo && bluetooth.feed.live(now)
        var heardAt: Date?
        var burstID: String?
        let lastBeep = alerts.first { $0.sound == .urgent || $0.sound == .chime }
        if let top = meters.first, top.held, let lastBeep {
            heardAt = lastBeep.at.addingTimeInterval(-lastBeep.age)
            burstID = lastBeep.id
        } else if let top = meters.first, metersOverBluetooth,
           let channel = bluetooth.feed.piState(base: nil, now: now)?.channels.first(where: { $0.ch == top.ch }) {
            heardAt = Date().addingTimeInterval(-channel.age)       // aged since it came over Bluetooth
            burstID = channel.burstID
        } else if let top = meters.first, let frame = tracker.frame,
           let channel = frame.message.state?.channels.first(where: { $0.ch == top.ch }) {
            heardAt = Date().addingTimeInterval(-(channel.age + tracker.elapsed(frame, now)))
            burstID = channel.burstID
        }
        // How late the car's data is, by the fresher route: a slow server never calls Bluetooth's data late.
        var carAge: Double? = tracker.frame != nil ? tracker.carAge(now) : nil
        if bluetoothLive { carAge = min(carAge ?? .infinity, bluetooth.feed.dataAge(now)) }
        var tile = LiveTileBuilder.make(.init(
            linkLost: !carFresh && !bluetoothLive && !demo, detectorRunning: tracker.detectorActive || bluetoothLive || demo,
            receiverQuiet: receiverQuiet, top: meters.first,
            lastAlert: lastBeep,
            lastMark: sightings.first { !$0.isRecordingRequest },
            settings: settings, style: style, demo: demo, now: Date(),
            topHeardAt: heardAt, topBurstID: burstID, previous: liveTile?.lastSent,
            software: softwareNote(now),
            othersActive: max(0, activeChannels - 1),
            carAge: carAge))
        tile.lang = I18n.code
        return tile
    }

    /// The tile's word about the car computer's software, for a few minutes after its state changes: once per
    /// state, also when iOS starts the app anew meanwhile (SoftwareNoteSeen, 1.10.1).
    private func softwareNote(_ now: Double) -> LiveTileState.Software? {
        guard !demo, let update = carStateNow?.update, let made = SoftwareNote.make(update) else { return nil }
        let key = "\(update.state) \(update.seq ?? 0) \(update.detail ?? "")"
        if key != softwareKey {
            softwareKey = key
            softwareSince = now - SoftwareNoteSeen().shownAgo(key, now: Date())
            let detail = update.detail ?? ""
            note("car software: \(made.software.text)\(detail.isEmpty ? "" : " (\(detail))")")
        }
        return now - softwareSince < made.shownFor ? made.software : nil
    }

    /// What the tile shows as it goes: no signal values, only that it ended.
    private func endedTileState(_ now: Double) -> LiveTileState {
        var last = liveTileState(now)
        last.phase = .ended
        last.channel = nil; last.strength = nil; last.level = 0; last.tone = .none
        last.frequent = false; last.heardAt = nil
        return last
    }

    private func updateLiveTile(_ now: Double) {
        guard let liveTile else { return }
        defer { if liveTileStatus != liveTile.status { liveTileStatus = liveTile.status } }
        let wanted = settings.liveActivity && (hasLink || demo || bluetooth.paired) && audio.armed
        guard wanted else {
            if liveTile.isRunning {
                liveTile.end(final: endedTileState(now),
                             reason: settings.liveActivity ? "sound asleep or no link" : "switched off in Settings",
                             immediately: !settings.liveActivity)
            }
            return
        }
        // The drive is over once the car has been gone for 10 minutes: end the tile with a last word.
        if !demo, let gone = carGoneSince, now - gone >= 600 {
            if liveTile.isRunning && !liveTileEndedForStop {
                liveTileEndedForStop = true
                liveTile.end(final: endedTileState(now), reason: "car gone for 10 minutes", immediately: false)
            }
            return
        }
        liveTile.minInterval = style.tileGap
        let state = liveTileState(now)
        if liveTile.isRunning {
            liveTile.update(state)
        } else if UIApplication.shared.applicationState == .active {
            liveTileEndedForStop = false
            liveTile.start(state)
        }
    }

    private func watchdog(_ now: Double) {
        guard hasLink, !demo else { return }
        if tracker.authFailed {
            if now - lastAuthRetry > 15 { lastAuthRetry = now; retryRefusedLink() }
            return
        }
        let silent = tracker.frame != nil ? now - tracker.rxAt : now - client.openedAt
        if silent > LinkTracker.reopenAfter && now - client.openedAt > LinkTracker.reopenAfter {
            client.openStream()
        }
        if tracker.frame?.message.recent != nil,
           LinkTracker.hedge(silent: now - client.streamAliveAt, sinceProbe: now - lastProbeAt) {
            probe(newConnection: true)
        } else if now - lastProbeAt >= LinkTracker.clockRefresh {
            probe()
        }
    }

    /// While the key is refused, ask again in case it starts working, without any stream.
    private func retryRefusedLink() {
        let generation = linkGeneration
        client.probe { [weak self] result, begin, end in
            guard let self, !self.asleep, generation == self.linkGeneration, case .success(let message) = result else { return }
            self.tracker.authFailed = false
            self.handleAcceptance(self.tracker.applyProbe(message, begin: begin, end: end), message)
            self.client.openStream()
            self.note("the server accepts the private link again")
        }
    }

    private func checkEquipmentTones(_ now: Double) {
        guard !demo else { return }
        // Live by either route: with the server gone and Bluetooth live there is nothing to warn about (1.6.0).
        let live = tracker.live(now) || bluetooth.feed.live(now)
        // A stop asked for is expected silence. One by itself (1.6.0 car computers say why) is not: the warning plays.
        // Followed with the sound off or muted too, because the fault notices use it.
        let detectorNow = serverCarFresh(now) ? tracker.frame?.message.state?.detector : bluetooth.feed.currentDetector(now)
        expectedStop.step(live: live, state: detectorNow?.state, reasons: detectorNow?.reasons ?? [], now: now)
        let expectingSilence = expectedStop.expected
        // The Pi goes on, or stopped for a reason of its own: a stop that was done explains nothing any more.
        if !expectingSilence {
            if powerOff.level == .ok, !powerOff.busy { powerOff = ActionState() }
            if stopAction.level == .ok, !stopAction.busy { stopAction = ActionState() }
        }
        guard audio.armed, settings.sound, now >= mutedUntil else { return }
        if live {
            wasLiveAt = now
            linkToneOutageDone = false
        }
        if settings.linkLostTone, let last = wasLiveAt, !live, !expectingSilence, !linkToneOutageDone,
           now - last >= settings.linkLostAfter {
            playLinkWarning(String(format: "link lost for %.0f s: playing the warning, silence no longer means anything", settings.linkLostAfter))
        }
        // Opened in the car, and nothing has ever arrived: as silent as a quiet road, so it must be said.
        // Not away from the car, where an unpowered Pi is normal.
        if settings.linkLostTone, wasLiveAt == nil, !live, !expectingSilence, !linkToneOutageDone, routeIsCarForWarning,
           now - listeningSince >= max(settings.linkLostAfter, 60) {
            playLinkWarning("never connected since the app was opened: playing the warning, silence means nothing")
        }
        if StatusBuilder.receiverQuiet(tracker, settings: settings, now: now, bluetooth: bluetoothView(now)),
           now - lastQuietTone >= settings.receiverToneRepeat {
            lastQuietTone = now
            note("receiver hears nothing: playing the warning")
            audio.play(.warning)
        }
    }

    /// The same faults Pushover sends, as notifications from this app, when switched on in Settings.
    private func checkFaultNotices(_ now: Double) {
        guard settings.faultNotices, !demo, let notices else { return }
        let detector = piState?.detector
        let input = FaultNotices.Input(detectorState: detector?.state, reasons: detector?.reasons ?? [],
                                       receiverQuiet: receiverQuiet, expectingSilence: expectedStop.expected)
        if let notice = faultNotices.step(input, now: now) { notices.post(notice) }
    }

    private var routeIsCarForWarning: Bool {
        #if DEBUG
        if ProcessInfo.processInfo.arguments.contains("--pretend-car-audio") { return true }
        #endif
        return audio.routeIsCar
    }

    /// Counts as done only if the sound really started; otherwise the next tick tries again.
    private func playLinkWarning(_ text: String) {
        if let refused = audio.play(.linkLost) {
            if !linkWarningRefusalNoted {
                linkWarningRefusalNoted = true
                note("PROBLEM the link warning could not play: \(refused)")
            }
        } else {
            linkToneOutageDone = true
            linkWarningRefusalNoted = false
            note(text)
        }
    }

    /// Without this the app would keep the audio loop running all day after parking. Once
    /// asleep it needs opening again, because iOS will not start audio from the background.
    private func checkAutoSleep(_ now: Double) {
        guard settings.autoSleepMinutes > 0, !demo else { return }
        let carLive = tracker.frame != nil && tracker.carAge(now) <= LinkTracker.carStale && tracker.detectorActive
            || bluetooth.feed.live(now)
        if carLive || UIApplication.shared.applicationState == .active {
            noDataSince = nil
            if !audio.armed && UIApplication.shared.applicationState == .active { audio.arm() }
            return
        }
        guard audio.armed else { return }
        let since = noDataSince ?? now
        noDataSince = since
        if now - since >= Double(settings.autoSleepMinutes) * 60 {
            goToSleep("no car data for \(settings.autoSleepMinutes) min with the app closed")
        }
    }

    /// Everything that uses power stops, so iOS can suspend the app. Opening it starts it all again.
    private func goToSleep(_ why: String) {
        asleep = true
        note("going to sleep: \(why)")
        audio.cancelWaiting()
        audio.disarm(why)
        location.stop()
        client.closeStream()
        bluetooth.stop()
        tickTimer?.cancel()
        tickTimer = nil
        if liveTile?.isRunning == true {
            liveTile?.end(final: endedTileState(Mono.now()), reason: "asleep", immediately: false)
        }
        refresh()
    }

    /// GPS is for records only, so with no car data it drops to a coarse, low-power setting, and returns
    /// when data comes back. Not stopped: iOS would not let it start again from the background.
    private func updateLocationPower(_ now: Double) {
        let carLive = tracker.frame != nil && tracker.carAge(now) <= LinkTracker.carStale || bluetooth.feed.live(now)
        if carLive { lastCarLiveAt = now }
        let open = UIApplication.shared.applicationState == .active
        location.setLowPower(!open && !carLive && now - max(lastCarLiveAt, listeningSince) >= 120)
    }

    /// Once the car has been gone for 10 minutes, the drive is probably over: send its data once,
    /// so sightings and alerts can be analysed with their places without anyone remembering to.
    private func checkDriveEnded(_ now: Double) {
        guard !demo else { return }
        let carLive = tracker.frame != nil && tracker.carAge(now) <= LinkTracker.carStale || bluetooth.feed.live(now)
        if carLive {
            carGoneSince = nil
            driveUploadDoneThisStop = false
            return
        }
        // Heard this time by either route; Bluetooth alone without a server (1.8.0), or the Live Activity never ended.
        guard tracker.frame != nil || bluetooth.feed.lastFrameAt.isFinite else { return }
        let since = carGoneSince ?? now
        carGoneSince = since
        guard hasLink, tracker.frame != nil, !driveUploadDoneThisStop else { return }
        // Soon: on 8 November iOS had suspended the app within minutes of parking, so a 10-minute
        // wait never arrived. What this misses is sent the next time the app opens.
        if now - since >= 180, now >= driveRetryAt, !driveUpload.busy, hasNewDriveData {
            driveUploadDoneThisStop = true
            sendDriveRecords()
        }
    }

    private var lastDriveUpload: Date {
        Date(timeIntervalSince1970: UserDefaults.standard.double(forKey: "lastDriveUpload"))
    }

    /// The drive's data and the app's own log, so a drive can be reviewed without asking for them.
    private func sendDriveRecords() {
        uploadDriveData(automatic: true)
        uploadAppLog()
    }

    /// Records of an earlier drive that never got sent, because iOS suspended the app first.
    private func sendLeftoverDriveRecords() {
        guard hasLink, !demo, hasNewDriveData, !driveUpload.busy else { return }
        let newest = [alerts.first?.at, sightings.first?.seenAt].compactMap { $0 }.max() ?? .distantPast
        if Date().timeIntervalSince(newest) >= 600 {
            note("sending the records of the last drive, which were not sent before the app was suspended")
            sendDriveRecords()
        }
    }

    /// The last upload was a part of what there was.
    private static let driveMoreKey = "slot17.driveMore"

    private var hasNewDriveData: Bool {
        DriveExport.pending(more: UserDefaults.standard.bool(forKey: Self.driveMoreKey), sentUntil: lastDriveUpload, alerts: alerts, sightings: sightings)
    }

    /// Alerts, sightings and the location track since the last upload, as one JSON file on the server.
    func uploadDriveData(automatic: Bool = false) {
        guard !demo, !driveUpload.busy else { return }
        driveUpload = .init(text: "Sending…", busy: true)
        // The end before the lists: an alert that comes while they are encoded belongs to the next upload.
        let until = Date(), same = session.token()
        let version = Self.version, from = lastDriveUpload, since = LinkBoundary.since, settings = settings
        let alerts = alerts, sightings = sightings, track = location.track
        // A day's records take a moment to encode: not on the main thread, where the beeps start.
        DispatchQueue.global(qos: .utility).async {
            let part = DriveExport.part(app: version, from: from, now: until, linkSince: since, settings: settings,
                                        alerts: alerts, sightings: sightings, track: track)
            DispatchQueue.main.async { [weak self] in
                guard let self, same() else { return }
                guard let part else { self.driveUpload = ActionState(); return }
                self.upload(part, automatic: automatic)
            }
        }
    }

    private func upload(_ part: DriveExport.Part, automatic: Bool) {
        let partial = part.partial, sentUntil = part.until, sent = part.data, same = session.token()
        client.uploadLog(part.body) { [weak self] result in
            guard let self else { return }
            switch result {
            case .success(let reply):
                let name = (try? JSONSerialization.jsonObject(with: reply) as? [String: Any])?["name"] as? String ?? "on the server"
                // The server has it, whatever changed here meanwhile (another link drops the answer itself).
                UserDefaults.standard.set(sentUntil.timeIntervalSince1970, forKey: "lastDriveUpload")
                UserDefaults.standard.set(partial, forKey: Self.driveMoreKey)
                guard same() else { return }
                if partial { self.driveUploadDoneThisStop = false }   // the next part follows by itself
                self.driveUpload = .init(text: "\(automatic ? "Sent automatically" : "Sent") as \(name)\(partial ? ", more to come" : "")", level: .ok)
                self.note("drive data sent as \(name) (\(sent.alerts.count) alerts, \(sent.sightings.count) sightings, \(sent.track.count) places)\(partial ? ", more to come" : "")")
                self.refreshServerLogs()
            case .failure(let error):
                guard same() else { return }
                self.driveUpload = .init(text: "Could not send: \(error.localizedDescription). It stays on this phone and will be tried again.", level: .bad)
                if automatic {
                    self.driveUploadDoneThisStop = false
                    self.driveRetryAt = Mono.now() + 120
                }
            }
        }
    }

    func becameActive() {
        #if DEBUG
        // Stands in for a background launch, which a test cannot cause: the app is never "opened".
        if ProcessInfo.processInfo.arguments.contains("--simulate-background-launch") { return }
        #endif
        note("app opened; output \(audio.routeName)")
        notices?.readPermission()       // it may have been changed in iPhone Settings meanwhile
        if demo, asleep { demoStart = Mono.now() }
        asleep = false
        noDataSince = nil
        setTickInterval(0.25)
        liveTile?.allowImmediateStart()
        if !listening {
            startListening()
            sendLeftoverDriveRecords()
            refresh()
            return
        }
        sendLeftoverDriveRecords()
        // Sleep ended all of these. The tick starts anew, so the time asleep is not taken for a suspension.
        if tickTimer == nil {
            lastTick = Mono.now()
            startTick()
        }
        bluetooth.start()
        if !audio.armed { audio.arm() }
        if settings.recordLocation { location.start() }
        if !demo, hasLink, !tracker.authFailed, Mono.now() - tracker.rxAt > LinkTracker.linkLost { connect() }
        refresh()
    }

    func movedToBackground() {
        setTickInterval(1)
        saveHistory()
        location.saveTrack()
        JSONStore.flush()
        note("app moved to the background; output \(audio.routeName)")
        // The yellow strip is out of sight: sample signals must not go on sounding like real ones.
        if demo, listening, !asleep { goToSleep("the demo runs only on screen") }
        log.flush()
    }

    private func saveHistory() {
        historyDirty = false
        lastHistorySave = Mono.now()
        JSONStore.save(records.saved.alerts, "alerts.json")
    }

    // MARK: Refresh what the screen shows

    private func refresh() {
        let now = Mono.now()
        defer { bluetooth.showCar() }
        // Every assignment to a @Published value redraws every screen watching the model, even when
        // nothing changed; this runs four times a second, so only real changes are assigned.
        let view = bluetoothView(now)
        let newHeadline = StatusBuilder.headline(tracker, now: now, lastDelay: engine.lastDelay, hasCredentials: hasLink || demo,
                                                 bluetooth: view, bluetoothSetUp: bluetooth.paired)
        if newHeadline != headline { headline = newHeadline }
        let newChain = StatusBuilder.chain(tracker, now: now, hasCredentials: hasLink || demo,
                                           quietWindows: StatusBuilder.quietLimit(view?.detector ?? tracker.frame?.message.state?.detector, settings),
                                           bluetooth: view)
        if newChain != chain { chain = newChain }

        let state = tracker.frame?.message.state
        let carFresh = tracker.frame != nil && tracker.clockReady(now) && tracker.carAge(now) <= LinkTracker.carStale
            && tracker.sinceRx(now) <= LinkTracker.linkLost
        // Bluetooth first while its data is fresh: it comes straight from the car computer (1.8.0).
        let overBluetooth = LinkTracker.bluetoothFirst(live: !demo && bluetooth.feed.live(now),
                                                       age: bluetooth.feed.dataAge(now), serverFresh: carFresh)
        metersOverBluetooth = overBluetooth
        let bars = carFresh && tracker.detectorActive || overBluetooth
        if bars != showBars { showBars = bars }
        var rows: [MeterRow] = []
        if overBluetooth, let state = bluetooth.feed.piState(base: nil, now: now) {
            rows = Meters.pick(state.channels.map {
                let age = ($0.age * 2).rounded(.down) / 2
                return MeterRow(ch: $0.ch, freqMHz: $0.freqMHz, strength: $0.strength, age: age,
                                hits60: $0.hits60, approxTime: $0.approxTime ?? false,
                                frequent: $0.activity == "active" && age < 15,
                                rising: ($0.rising ?? false) && age < 20, call: $0.call ?? false,
                                standby: $0.standby ?? false, radios: $0.radios ?? 0, trend: $0.trend, since: $0.sinceS,
                                pulseAge: $0.pulseAge.map { ($0 * 2).rounded(.down) / 2 },
                                closeAge: $0.closeAge.map { ($0 * 2).rounded(.down) / 2 })
            })
        } else if bars, let frame = tracker.frame, let state {
            let elapsed = tracker.elapsed(frame, now)
            rows = Meters.pick(state.channels.map {
                // Ages in half seconds: the screen shows whole seconds, and finer steps only redraw.
                let age = (($0.age + elapsed) * 2).rounded(.down) / 2
                return MeterRow(ch: $0.ch, freqMHz: $0.freqMHz, strength: $0.strength, age: age,
                                hits60: $0.hits60, approxTime: $0.approxTime ?? false,
                                frequent: $0.activity == "active" && age < 15,
                                rising: ($0.rising ?? false) && age < 20, call: $0.call ?? false,
                                standby: $0.standby ?? false, radios: $0.radios ?? 0, trend: $0.trend, since: $0.sinceS,
                                pulseAge: $0.pulseAge.map { (($0 + elapsed) * 2).rounded(.down) / 2 },
                                closeAge: $0.closeAge.map { (($0 + elapsed) * 2).rounded(.down) / 2 })
            })
        }
        rows = Meters.holdBeep(rows, alerts.first { $0.sound == .urgent || $0.sound == .chime }, now: Date())
        // Idle radios (1.11.0), only if the operator chose a sound for them. Checked at this tick, so behind the
        // screen up to a second late: it is a pip, not an alert.
        // Aircraft channels follow the aircraft sound switch, as matches do, and a chime, urgent beep or call tone
        // in the last second keeps the pip back: it must never blur a sound that means more.
        let heard = settings.aircraftSound ? rows : rows.filter { !$0.air }
        let alertJustNow = alerts.prefix(3).contains { $0.sound != nil && Date().timeIntervalSince($0.at) < 1 }
        let standbyMode = StandbySound.effective(settings.standbySound, software: carStateNow?.software)
        if let pip = standbyTicker.sound(heard, mode: standbyMode, now: now), settings.sound, now >= mutedUntil,
           !alertJustNow {
            if let refused = audio.play(pip) { note("standby pip not played: \(refused)") }
        }
        activeChannels = rows.filter { !$0.weakStandby }.count
        let more = max(0, rows.count - 3)
        if more != moreChannels { moreChannels = more }
        let extra = Array(rows.dropFirst(3))
        if extra != extraMeters { extraMeters = extra }
        let shown = Array(rows.prefix(3))
        if shown != meters { meters = shown }
        let quiet = StatusBuilder.receiverQuiet(tracker, settings: settings, now: now, bluetooth: view)
        if quiet != receiverQuiet { receiverQuiet = quiet }
        settlePushoverWanted()
        settleRecordingWanted()
        bluetooth.settleWanted()
        let muted = now < mutedUntil ? Int((mutedUntil - now).rounded(.up)) : 0
        if muted != mutedSeconds { mutedSeconds = muted }

        var problem: String?
        if !settings.sound {
            problem = "sound is switched off"
        } else {
            problem = audio.problem
        }
        if soundOK != (problem == nil) { soundOK = problem == nil }
        let recovering = audio.recovering
        if soundRecovering != recovering { soundRecovering = recovering }
        let line: String
        if let problem {
            line = "No sound: \(problem)"
        } else if recovering {
            line = "Sound is restarting after a problem. It may be silent for a moment."
        } else if !engine.lastSilenceReason.isEmpty {
            line = "Sound ready. Last match was silent: \(engine.lastSilenceReason)"
        } else {
            line = "Sound ready, output \(audio.routeName)"
        }
        if line != soundLine { soundLine = line }
        // Only while a page shows them: a line comes with every match, and each change here
        // would redraw every screen for a list nobody is looking at.
        if showsLog, log.recent.count != logLines.count || log.recent.last != logLines.last { logLines = log.recent }
        if showsDiagnostics { refreshDiagnostics(now, state) }
    }

    /// The diagnostics as they are now, in English, above every copy of the log that leaves this phone.
    private func diagnosticsHeader() -> String {
        refreshDiagnostics(Mono.now(), tracker.frame?.message.state)
        return (diagnostics.map { "\($0.0): \($0.1)" } + [""]).joined(separator: "\n")
    }

    private func refreshDiagnostics(_ now: Double, _ state: PiState?) {
        let format = { (v: Double) in v.isFinite ? String(format: "%.1f s", v) : "-" }
        let rows: [(String, String)] = [
            ("App version", Self.version),
            ("Server", linkHost.ifEmpty("not set")),
            ("Connections opened", "\(client.streamOpens)"),
            ("Messages received", "\(messages)"),
            ("Last message", format(tracker.sinceRx(now))),
            ("Car data age", format(tracker.carAge(now))),
            ("Timing sample", tracker.clock.map { format(now - $0.at) } ?? "none"),
            ("Burst delay", engine.lastDelay.map(format) ?? "-"),
            ("Sound armed", audio.armed ? "yes" : "no"),
            ("Phone temperature", Self.thermalText),
            ("Battery", Self.batteryText),
            ("Audio engine", audio.engineRunning ? "running" : "stopped"),
            ("Audio output", audio.routeName),
            ("Other audio playing", audio.otherAudioPlaying ? "yes" : "no"),
            ("Sounds played", "\(audio.soundsPlayed)"),
            ("Standby pips played", "\(standbyPips)"),
            ("Sound for radios on standby", settings.standbySound.rawValue),
            ("Last sound peak", audio.lastPeakDB.map { String(format: "%.1f dBFS", $0) } ?? "-"),
            ("Audio recoveries", "\(audio.recoveries)"),
            ("Times iPhone stopped the app", "\(suspensions)"),
            ("Last silence reason", engine.lastSilenceReason.ifEmpty("-")),
            ("Settings", configStatus),
            ("Own rule changes", settings.overrides.isEmpty ? "none" : settings.overrides.sorted().joined(separator: ", ")),
            ("Location", location.statusText),
            ("Places recorded", "\(location.track.count)"),
            ("Session folder (clock may be wrong)", state?.session ?? "-"),
            ("Live Activity", liveTileStatus),
        ]
        if !rows.elementsEqual(diagnostics, by: ==) { diagnostics = rows }
    }

    // MARK: Info for the Pi screen

    /// The server has fresh data from the car computer.
    private func serverCarFresh(_ now: Double) -> Bool {
        tracker.frame != nil && tracker.carAge(now) <= LinkTracker.carStale
    }

    /// Bluetooth's word on the car, for the lights and the line: only when the server has nothing fresh from it.
    private func bluetoothView(_ now: Double) -> BluetoothView? {
        guard !demo, !serverCarFresh(now), bluetooth.feed.heard(now), let detector = bluetooth.feed.currentDetector(now) else { return nil }
        return BluetoothView(detector: detector)
    }

    /// The car computer's state now: the server's while it is fresh, else what Bluetooth brought a moment ago
    /// (from 1.6.0 car computers all of it, from older ones the detector and channels on the server's last), else nil.
    var piState: PiState? {
        let now = Mono.now()
        if let frame = tracker.frame, serverCarFresh(now) { return frame.message.state }
        guard !demo, bluetooth.feed.heard(now) else { return nil }
        return bluetooth.feed.piState(base: tracker.frame?.message.state, now: now)
    }

    /// The newest state there is, whichever route brought it, however old: `carStateAge` says how old.
    var carStateNow: PiState? { piState ?? tracker.frame?.message.state }

    var carStateAge: Double? {
        let now = Mono.now()
        if serverCarFresh(now) { return tracker.carAge(now) }
        if let state = piState { return state.snapshotAge }
        return tracker.frame == nil ? nil : tracker.carAge(now)
    }

    /// The detector runs, by whichever route says so freshly.
    private var detectorActiveNow: Bool {
        let now = Mono.now()
        if serverCarFresh(now) { return tracker.detectorActive }
        return !demo && bluetooth.feed.live(now)
    }

    /// Why this action cannot be used right now, in words, or nil if it can. Only a sighting needs the detector
    /// running; power off, the Pi log and the check work on a car computer whose detector stopped (1.6.0).
    func unavailable(_ feature: String) -> String? {
        if demo { return "Not available in demo mode" }
        guard let state = piState else { return "The Pi is not sending data" }
        if feature == "mark" && !detectorActiveNow { return "The detector is not running, so there is no session to save it in" }
        if !(state.features ?? []).contains(feature) { return "The Pi needs the newer publisher for this" }
        if !serverCarFresh(Mono.now()) && !bluetooth.canSendOps {
            return "Only over the server, or over Bluetooth from car computer software 1.6.0"
        }
        return nil
    }

    /// "Reconnect": both routes from the start, now instead of at the next automatic try.
    func reconnect() {
        guard !demo else { return }
        note("reconnect asked for")
        bluetooth.reconnect()
        if hasLink { connect() }
        refresh()
    }

    /// Where the sounds go, as the phone names it.
    var output: String { audio.routeIsCar ? tr("Car audio") : audio.routeName.ifEmpty("–") }
    /// Why no sound can play apart from the settings, or nil.
    var soundProblem: String? { audio.problem }
    var soundArmed: Bool { audio.armed }

    // MARK: Sound controls

    func test(_ kind: SoundKind) {
        if !audio.armed { audio.arm() }
        note("sound test: \(kind.rawValue)")
        soundTestOK = true
        soundTest = "Testing…"
        if let refused = audio.play(kind, test: true) {
            note("PROBLEM sound test refused: \(refused)")
            soundTestOK = false
            soundTest = "Test not played: \(refused). Try again in a moment."
        }
    }

    func toggleMute() {
        let now = Mono.now()
        mutedUntil = now < mutedUntil ? -Double.infinity : now + 30
        engine.clearWaiting()
        if now < mutedUntil { audio.cancelWaiting() }
        refresh()
    }

    /// The Location switch: on only once iOS has asked, because until then nothing can be recorded.
    var recordsPlaces: Bool { settings.recordLocation && location.asked }

    func recordPlaces(_ on: Bool) {
        // Already on from the start, but never asked: turning the switch on is the moment to ask.
        if on, settings.recordLocation { location.start(asking: true) }
        settings.recordLocation = on
        refresh()
    }

    private func applyAudioSettings() {
        audio.volume = Float(settings.volume)
        audio.style = settings.beepStyle
    }

    // MARK: Sightings

    /// False when it is the same tap again, counted once.
    @discardableResult
    func mark(_ label: Sighting.Label, note text: String = "", secondsAgo: TimeInterval = 0, recording: Bool = false) -> Bool {
        let seenAt = Date().addingTimeInterval(-secondsAgo)
        if !recording, Sighting.isRepeat(label, at: seenAt, among: sightings) {
            note("sighting: \(label.rawValue) again within \(Int(Sighting.repeatWindow)) s, counted once")
            return false
        }
        let sighting = Sighting(id: (demo ? Demo.mark : "") + Sighting.newID(), label: label, note: text, seenAt: seenAt,
                                phase: .sending, detail: "", isRecordingRequest: recording,
                                place: settings.recordLocation && !demo && secondsAgo < 30 ? location.place : nil)
        sightings.insert(sighting, at: 0)
        if sightings.count > 500 { sightings.removeLast(sightings.count - 500) }
        saveSightings()
        recomputeSummary()
        note("sighting: \(label.rawValue)\(recording ? " (recording request)" : "")\(sighting.place == nil ? "" : ", place saved")")
        UINotificationFeedbackGenerator().notificationOccurred(.success)
        send(sighting)
        if !recording, !demo { Self.shareMark(label, at: seenAt) }
        return true
    }

    /// For the widget: the last sighting, through the App Group when this signing kept one.
    static func shareMark(_ label: Sighting.Label, at: Date) {
        guard SharedMarks.group != nil else { return }
        SharedMarks.save(.init(kind: label.rawValue, title: label.title, at: at))
        WidgetCenter.shared.reloadTimelines(ofKind: "Slot17Mark")
    }

    /// A widget button: a normal sighting, plus a short sound and the tile, because the driver is not
    /// looking at the phone and the widget itself cannot know it worked. CarPlay can report one tap two to six
    /// times within a second (15 December 2026), so only the one that counts is answered.
    func markFromWidget(_ label: Sighting.Label, tappedAt: Date) {
        guard mark(label, note: "widget", secondsAgo: max(0, Date().timeIntervalSince(tappedAt))) else { return }
        if let refused = audio.play(.marked) { note("sound for the widget mark not played: \(refused)") }
        // Only while listening: asleep, or started by iOS, this would otherwise end the tile.
        if listening, !asleep { updateLiveTile(Mono.now()) }
        JSONStore.flush()
    }

    /// Taps saved while the app had no model. Kept until they are safely in the sightings file.
    private func takePendingMarks() {
        let pending = MarkInbox.standard.all
        guard !demo, !pending.isEmpty else { return }
        for p in pending {
            // Its id stays with it, so ending the app between these two saves cannot add it twice.
            let id = p.id ?? Sighting.newID()
            if sightings.contains(where: { $0.id == id }) || Sighting.isRepeat(p.label, at: p.seenAt, among: sightings) { continue }
            let sighting = Sighting(id: id, label: p.label, note: "widget, app was closed", seenAt: p.seenAt,
                                    phase: .sending, detail: "", isRecordingRequest: false,
                                    place: settings.recordLocation ? p.place : nil)
            sightings.insert(sighting, at: 0)
            note("sighting: \(p.label.rawValue) from the widget while the app was closed")
            send(sighting)
        }
        sightings.sort { $0.seenAt > $1.seenAt }
        // Cleared only once they are safely in the sightings file; otherwise they wait for next time.
        if JSONStore.saveNow(sightings, "sightings.json") { MarkInbox.standard.clear() }
        recomputeSummary()
    }

    private func send(_ s: Sighting) {
        // For another server than this one: it stays on the phone, whichever way it would go.
        guard demo || LinkBoundary.allows(s, since: LinkBoundary.notes) else {
            update(s.id) { $0.phase = .failed; $0.detail = Self.linkChangedDetail }
            return
        }
        guard !demo else {
            update(s.id) { $0.phase = .saved; $0.detail = Self.demoNote }
            return
        }
        // Without the place: that stays on the phone, and goes to the person's own server with the drive's data.
        let json: [String: Any] = ["kind": "mark", "id": s.id, "label": s.label.rawValue, "note": String(s.note.prefix(500)),
                                   "age_s": max(0, Date().timeIntervalSince(s.seenAt)), "phone_utc": s.seenAt.timeIntervalSince1970]
        // Over Bluetooth first (1.6.0): the car computer answers in its next state; the server is the fallback.
        if sendOverBluetooth(json) {
            update(s.id) { if $0.phase == .sending { $0.phase = .waitingForPi; $0.detail = "Sent over Bluetooth" } }
            return
        }
        guard hasLink else { return }
        client.send(path: "api/op", json: json) { [weak self] result in
            switch result {
            case .success:
                self?.update(s.id) { if $0.phase == .sending { $0.phase = .waitingForPi; $0.detail = "Waiting for the Pi" } }
            case .failure(let error):
                // Anything but a refusal stays queued; resendPending tries again.
                if ServerClient.status(of: error) == 400 {
                    self?.update(s.id) { $0.phase = .failed; $0.detail = "The server refused it" }
                }
            }
        }
    }

    /// Keeps trying until the Pi has answered. Repeats are harmless: both ends ignore a known id.
    private func resendPending(_ now: Double) {
        guard now - lastResend >= 5, !demo, hasLink || bluetooth.canSendOps else { return }
        lastResend = now
        // Listed by either route: the server's queue, or the car computer's answers over Bluetooth.
        let listed = Set((tracker.frame?.message.ops?.map(\.id) ?? []) + bluetooth.feed.answers.map(\.id))
        let waiting = sightings.filter { $0.needsSending && ($0.phase == .sending || !listed.contains($0.id))
            && !pending.waitsForBluetooth($0.id) }
        for s in waiting.prefix(50) { send(s) }
    }

    private func update(_ id: String, _ change: (inout Sighting) -> Void) {
        guard let index = sightings.firstIndex(where: { $0.id == id }) else { return }
        let before = sightings[index]
        change(&sightings[index])
        if sightings[index] != before { saveSightings() }
    }

    func deleteSighting(_ id: String) {
        sightings.removeAll { $0.id == id }
        saveSightings()
        recomputeSummary()
    }

    /// "Undo" after removing a note: back in its place. The Pi kept its own copy all the time.
    func restoreSighting(_ sighting: Sighting) {
        guard !sightings.contains(where: { $0.id == sighting.id }), demo || !Demo.clean([sighting]).isEmpty else { return }
        sightings.append(sighting)
        sightings.sort { $0.seenAt > $1.seenAt }
        saveSightings()
        recomputeSummary()
    }

    /// Everything outside the app's own screens takes the new language: the tile now, notifications from the next on.
    func languageChanged() {
        if listening, !asleep { updateLiveTile(Mono.now()) }
        refresh()
    }

    // MARK: Operations

    /// `at`: the command's own moment on the server's clock.
    private func applyOps(_ ops: [OpStatus], command: CommandStatus?, at moment: Double? = nil) {
        let now = Mono.now()
        for op in ops {
            let final = PendingCommands.isFinal(op)
            // Given up on: only how it ended still counts.
            guard pending.heard(op.id, final: final) else { continue }
            if final { sentOps[op.id] = nil }
            // Also after an earlier "done": the Pi says that before it tries. Once, because Bluetooth repeats it.
            if final, op.state != "done", op.id == powerOff.id && powerOff.level != .bad || op.id == stopAction.id && stopAction.level != .bad {
                expectedStop.failed()
            }
            // Done after all, when the app had given up waiting: the silence that follows was asked for.
            if op.state == "done", op.id == powerOff.id && powerOff.level == .bad || op.id == stopAction.id && stopAction.level == .bad {
                expectedStop.asked(now)
            }
            switch op.kind {
            case "mark":
                update(op.id) { $0.apply(state: op.state, detail: op.detail) }
            case "poweroff":
                if op.id == powerOff.id { powerOff = Self.actionState(op, waiting: "Waiting for the Pi…", done: "Powering off") }
            case "notify":
                if op.id == pushoverAction.id {
                    pushoverAction = Self.actionState(op, waiting: "Waiting for the car computer…",
                                                      done: op.detail.ifEmpty("Saved on the car computer"))
                }
            case "recording":
                if op.id == recordingAction.id {
                    recordingAction = Self.actionState(op, waiting: "Waiting for the Pi…", done: op.detail.ifEmpty("Saved on the Pi"))
                }
            case "bluetooth":
                bluetooth.apply(op)
            case "support":
                support.apply(op)
            case "doctor":
                if op.id == doctorAction.id {
                    doctorAction = Self.actionState(op, waiting: "The car computer is checking itself…", done: op.detail.ifEmpty("Checked"))
                }
            case "logs":
                // Bluetooth repeats an answer in every state for a few minutes: only one that changes something counts.
                if op.id == piLogs.id, !final {
                    piLogs = .init(id: op.id, text: "Waiting for the Pi…", level: .idle, busy: true)
                } else if op.id == piLogs.id, piLogs.busy || op.state == "failed" && piLogs.text != Self.logReceived || piLogs.text == PendingCommands.noConfirmation {
                    let done = op.detail.ifEmpty("Saved on the server")
                    if piLogs.busy && op.state == "done" { refreshServerLogs() }
                    piLogs = Self.actionState(op, waiting: "Waiting for the Pi…", done: done)
                }
            case "stop":
                // Over Bluetooth (1.6.0); through the server a stop is a command, handled below.
                if op.id == stopAction.id {
                    stopAction = Self.actionState(op, waiting: "The Pi has it. It should stop within seconds.",
                                                  done: "Stopped. It starts again when the Pi next powers up.")
                }
            default:
                break
            }
        }
        // A late answer still counts after the app gave up waiting for it.
        let stopFinal = command?.state == "done" || command?.state == "expired"
        let ofThisStop = command == nil || stopAttempt.counts(final: stopFinal, moment: moment)
        let stopOpen = stopAction.id == "stop" && (stopAction.busy || stopAction.text == PendingCommands.noConfirmation)
        if stopOpen, tracker.detectorState == "stopped" {
            pending.heard("stop", final: true)
            sentOps["stop"] = nil
            stopAction = .init(id: "stop", text: "Stopped. It starts again when the Pi next powers up.", level: .ok)
        } else if let command, stopOpen, ofThisStop, pending.heard("stop", final: stopFinal) {
            if stopFinal { sentOps["stop"] = nil }
            if command.state == "expired" { expectedStop.failed() }
            if command.state == "done", stopAction.level == .bad { expectedStop.asked(now) }
            switch command.state {
            case "pending": stopAction = .init(id: "stop", text: "Waiting for the Pi to collect it…", level: .idle, busy: true)
            case "sent": stopAction = .init(id: "stop", text: "The Pi has it. It should stop within seconds.", level: .ok, busy: true)
            case "done": stopAction = .init(id: "stop", text: "Stopped. It starts again when the Pi next powers up.", level: .ok)
            case "expired": stopAction = .init(id: "stop", text: "The Pi did not collect it in time, so it was cancelled.", level: .bad)
            default: break
            }
        }
    }

    private static func actionState(_ op: OpStatus, waiting: String, done: String) -> ActionState {
        switch op.state {
        case "done": return .init(id: op.id, text: done, level: .ok)
        case "failed", "expired": return .init(id: op.id, text: op.detail.ifEmpty("It did not work"), level: .bad)
        default: return .init(id: op.id, text: waiting, level: .idle, busy: true)
        }
    }

    /// What may go over Bluetooth (1.6.0). The Bluetooth switch has its own way (control frames), and its key
    /// only ever comes through the server.
    private static let bluetoothOpKinds: Set<String> = ["mark", "poweroff", "logs", "notify", "recording", "doctor", "support", "stop"]
    /// Requests without a final answer yet, and what each needs to be sent again or ended.
    private var pending = PendingCommands()
    private var stopAttempt = StopAttempt()
    private var sentOps: [String: (json: [String: Any], apply: (ActionState) -> Void)] = [:]
    /// The meters show Bluetooth's data (LinkTracker.bluetoothFirst), so the Live Activity dates its burst by it.
    private var metersOverBluetooth = false

    private func sendOp(kind: String, fields: [String: Any] = [:], update apply: @escaping (ActionState) -> Void) {
        guard !demo else { return apply(.init(text: Demo.unavailable, level: .bad)) }
        let id = Sighting.newID()
        apply(.init(id: id, text: "Sending…", level: .idle, busy: true))
        var json = fields
        json["kind"] = kind
        json["id"] = id
        sentOps[id] = (json, apply)
        if sendOverBluetooth(json) {
            apply(.init(id: id, text: "Sent over Bluetooth…", level: .idle, busy: true))
            return
        }
        pending.sent(id, overBluetooth: false, long: kind == "support", limit: PendingCommands.limit(kind), now: Mono.now())
        client.send(path: "api/op", json: json) { [weak self] result in
            if case .failure(let error) = result { self?.endOp(id, Self.notSent(error)) }
        }
    }

    /// The request came to nothing: its button works again, and a stop is no longer expected.
    private func endOp(_ id: String, _ why: String) {
        pending.heard(id, final: true)
        guard let op = sentOps.removeValue(forKey: id) else { return }
        if id == powerOff.id || id == stopAction.id { expectedStop.failed() }
        op.apply(.init(id: id, text: why, level: .bad))
    }

    /// Another link, another Pi or the demo: nothing asked for before may still be sent, and no button waits for it.
    private func clearPending() {
        pending.clear()
        let ops = sentOps.values
        sentOps = [:]
        for op in ops { op.apply(ActionState()) }
        pushoverWanted = nil
        recordingWanted = nil
        expectedStop.failed()
    }

    /// Why an operation didn't go: without a server (1.8.0) only Bluetooth carries it.
    static func notSent(_ error: Error) -> String {
        if case .noLink? = error as? ServerClient.HTTPError { return "Not sent: Bluetooth isn't connected, and no server is set up" }
        return "Could not reach the server: \(error.localizedDescription)"
    }

    /// Straight to the car computer when Bluetooth can carry it: no server, no internet needed (1.6.0).
    private func sendOverBluetooth(_ json: [String: Any]) -> Bool {
        guard !demo, let kind = json["kind"] as? String, let id = json["id"] as? String,
              Self.bluetoothOpKinds.contains(kind), bluetooth.send(json) else { return false }
        if sentOps[id] == nil { sentOps[id] = (json, { _ in }) }
        pending.sent(id, overBluetooth: true, long: kind == "support",
                     limit: PendingCommands.limit(kind), now: Mono.now())
        note("sent over Bluetooth: \(kind)")
        return true
    }

    /// The car computer's answers in its newest state over Bluetooth: applied like the server's.
    private func bluetoothAnswers(_ ops: [OpStatus]) {
        guard !demo else { return }
        applyOps(ops, command: nil)
    }

    /// No word over Bluetooth in time: the same operation through the server too, when there is one. A Pi log asked
    /// for over Bluetooth then goes to the server instead.
    private func checkPending(_ now: Double) {
        for step in pending.due(now) {
            switch step {
            case .giveUp(let id):
                note("no confirmation from the Pi for \(sentOps[id]?.json["kind"] ?? "?")")
                endOp(id, PendingCommands.noConfirmation)
            case .fallBack(let id):
                guard let sent = sentOps[id] else { continue }
                var json = sent.json
                let kind = json["kind"] as? String ?? "?"
                // A note is sent again by itself until the Pi has it (`resendPending`).
                if kind == "mark" {
                    pending.forget(id)
                    sentOps[id] = nil
                }
                guard hasLink else { continue }
                json.removeValue(forKey: "to")
                // How long ago it was seen, now: with the age of the first try the Pi would record 8 s too late.
                if let seen = json["phone_utc"] as? Double { json["age_s"] = max(0, Date().timeIntervalSince1970 - seen) }
                note("no answer over Bluetooth for \(kind): sending it through the server as well")
                if kind == "stop" {
                    pending.forget(id)
                    sentOps[id] = nil
                    stopAction = .init(id: "stop", text: "No answer over Bluetooth: sent through the server", level: .idle, busy: true)
                    sendStopCommand()
                } else {
                    if kind != "mark" { pending.sent(id, overBluetooth: false, now: now) }
                    client.send(path: "api/op", json: json) { _ in }
                }
            }
        }
    }

    /// A stop through the server is a command of its own, without an id.
    private func sendStopCommand() {
        let attempt = stopAttempt.start()
        sentOps["stop"] = (["kind": "stop"], { [weak self] in self?.stopAction = $0 })
        pending.sent("stop", overBluetooth: false, now: Mono.now())
        client.send(path: "api/command", json: ["action": "stop", "note": "from the iPhone app"]) { [weak self] result in
            guard let self, attempt == self.stopAttempt.number else { return }
            if case .failure(let error) = result { self.endOp("stop", Self.notSent(error)) }
        }
    }

    func requestPowerOff() {
        guard !demo else { return }
        expectedStop.asked(Mono.now())
        note("power off requested")
        sendOp(kind: "poweroff") { [weak self] in self?.powerOff = $0 }
    }

    /// Switches the car computer's Pushover messages on or off. A switch made while the car is off waits
    /// on the server for the next drive (a day at most).
    func setPushover(_ on: Bool) {
        guard pushoverUnavailable == nil else { return }
        pushoverWanted = on
        note("Pushover messages \(on ? "on" : "off") requested")
        sendOp(kind: "notify", fields: ["pushover": on]) { [weak self] in self?.pushoverAction = $0 }
    }

    /// The car computer's own report, or nil when it has not sent one.
    var pushoverOnCar: NotifySwitch? { carStateNow?.notify }

    /// Whether the Pi saves recordings (1.14.0 and later), as it says itself; nil when it has no such switch.
    var recordingOnPi: Bool? { carStateNow?.recording?.on }
    /// The switch as shown: the request on its way, else the Pi's report.
    var recordingShown: Bool { recordingWanted ?? recordingOnPi ?? false }
    /// Only when the Pi says so: one without the switch always records.
    var recordingIsOff: Bool { recordingOnPi == false }

    /// Turns saving recordings on the Pi on or off. Like the Pushover switch it waits on the server for the next
    /// drive, a day at most.
    func setRecording(_ on: Bool) {
        guard recordingUnavailable == nil else { return }
        recordingWanted = on
        note("recording \(on ? "on" : "off") requested")
        sendOp(kind: "recording", fields: ["on": on]) { [weak self] in self?.recordingAction = $0 }
    }

    /// Why the switch cannot be used, or nil.
    var recordingUnavailable: String? {
        if demo { return "Not available in demo mode" }
        if !hasLink && !bluetooth.canSendOps { return "Add the private link first, or connect over Bluetooth" }
        guard let state = carStateNow else { return "The Pi has not reported yet" }
        if state.recording == nil { return "Recording needs newer software on the Pi, and on your own server if you use one" }
        return nil
    }

    private func settleRecordingWanted() {
        guard let wanted = recordingWanted, !recordingAction.busy else { return }
        if recordingOnPi == wanted || recordingAction.level == .bad { recordingWanted = nil }
    }

    // MARK: Updates

    /// The newest published release, as the server last heard from GitHub.
    var release: ReleaseInfo? { tracker.frame?.message.release }
    static var shortVersion: String { Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "" }
    /// A newer app than this one, or nil.
    var appUpdate: String? { Updates.newer(release?.app, than: Self.shortVersion) }
    /// Newer car computer software than it reports running, or nil.
    var piUpdate: String? { Updates.newer(release?.software, than: carStateNow?.software) }

    /// One notification per new version, and only where notifications are already allowed for the
    /// fault messages: the app never asks for permission just for this.
    private func announceUpdates() {
        guard !demo, let notices, noticePermission == "Allowed",
              let text = Updates.announcement(app: appUpdate, software: piUpdate) else { return }
        let key = "slot17.announcedUpdate"
        guard UserDefaults.standard.string(forKey: key) != text else { return }
        UserDefaults.standard.set(text, forKey: key)
        note("update available: \(text)")
        notices.post(.init(title: "Slot17: update available", body: "New: \(text). See Settings, About."))
    }

    /// The switch as shown: the request on its way, else the car's report, else on (the car's default).
    var pushoverShown: Bool { pushoverWanted ?? pushoverOnCar?.pushover ?? true }

    /// Why the switch cannot be used, or nil. The car's last report counts even when it is old: the server
    /// keeps the request until the next drive.
    var pushoverUnavailable: String? {
        if demo { return "Not available in demo mode" }
        if !hasLink && !bluetooth.canSendOps { return "Add the private link first, or connect over Bluetooth" }
        guard let state = carStateNow else { return "The car computer has not reported yet" }
        if !(state.features ?? []).contains("notify") { return "The car computer needs software 1.2.9 or later for this" }
        if state.notify?.configured == false { return "Pushover is not set up on the car computer" }
        return nil
    }

    /// Forgets the request once the car reports it, or once it failed, so the switch shows the truth.
    private func settlePushoverWanted() {
        guard let wanted = pushoverWanted, !pushoverAction.busy else { return }
        if pushoverOnCar?.pushover == wanted || pushoverAction.level == .bad { pushoverWanted = nil }
    }

    /// The Pi screen's setup check: this phone's side, then the car computer's own.
    var setupRows: [CheckRow] {
        SetupCheck.phone(hasLink: hasLink || demo, chain: chain, notifications: noticePermission, armed: audio.armed, sound: settings.sound,
                         bluetooth: bluetooth.paired)
    }
    var carRows: [CheckRow] { SetupCheck.car(piState?.doctor) }

    func requestDoctor() {
        note("setup check requested")
        sendOp(kind: "doctor") { [weak self] in self?.doctorAction = $0 }
    }

    /// Over Bluetooth the log comes straight to this phone (1.6.0) and shows under Logs; otherwise it goes to the server.
    func requestPiLogs() {
        note("Pi log requested")
        sendOp(kind: "logs", fields: bluetooth.canReceiveFiles ? ["to": "phone"] : [:]) { [weak self] in self?.piLogs = $0 }
    }

    func requestStop() {
        guard !demo else { return }
        expectedStop.asked(Mono.now())
        note("detector stop requested")
        let id = Sighting.newID()
        let json: [String: Any] = ["kind": "stop", "id": id, "note": "from the iPhone app, over Bluetooth"]
        if sendOverBluetooth(json) {
            sentOps[id] = (json, { [weak self] in self?.stopAction = $0 })
            stopAction = .init(id: id, text: "Sent over Bluetooth…", level: .idle, busy: true)
            return
        }
        stopAction = .init(id: "stop", text: "Sending…", level: .idle, busy: true)
        sendStopCommand()
    }

    // MARK: Logs

    func uploadAppLog() {
        guard !demo, !logUpload.busy else { return }
        logUpload = .init(text: "Sending…", busy: true)
        note("sending this log to the server")
        let header = diagnosticsHeader(), same = session.token()
        log.tail(maxBytes: 900_000, since: LinkBoundary.since) { [weak self] tail in
            guard let self, same() else { return }
            var body = Data(header.utf8)
            body.append(tail)
            self.sendAppLog(body)
        }
    }

    private func sendAppLog(_ body: Data) {
        let same = session.token()
        client.uploadLog(body) { [weak self] result in
            guard let self, same() else { return }
            switch result {
            case .success(let data):
                let name = (try? JSONSerialization.jsonObject(with: data) as? [String: Any])?["name"] as? String ?? "on the server"
                self.logUpload = .init(text: "Saved as \(name)", level: .ok)
                self.note("log saved on the server as \(name)")
                self.refreshServerLogs()
            case .failure(let error):
                self.logUpload = .init(text: "Could not send: \(error.localizedDescription)", level: .bad)
            }
        }
    }

    /// This phone's log and, only when asked, the last day's drive data with places, as (name in a package, bytes),
    /// for a support package: to the server, or straight to the Slot17 team's inbox (1.12).
    /// `since`: for the server, nothing from before its link was set.
    private func supportPhoneData(log withLog: Bool, places: Bool, since: Date? = nil, done: @escaping ([(String, Data)]) -> Void) {
        let same = session.token()
        let placesStep = { [weak self] (files: [(String, Data)]) in
            guard let self, same() else { return }
            guard places, !self.demo else { return done(files) }
            let until = Date(), from = max(until.addingTimeInterval(-86_400), since ?? .distantPast)
            let places = self.location.track, alerts = self.alerts, sightings = self.sightings
            let settings = self.settings, version = Self.version
            DispatchQueue.global(qos: .utility).async {
                var track = places.filter { $0.at > from }.sorted { $0.at < $1.at }
                let recent = Array(Demo.clean(alerts).filter { $0.at > from }.sorted { $0.at < $1.at }.suffix(2000))
                let marks = Demo.clean(sightings).filter { $0.seenAt > from }
                func encode() -> Data? {
                    DriveExport.encode(DriveData(app: version, from: from, until: until, settings: settings,
                                                 alerts: recent, sightings: marks, track: track))
                }
                var body = encode()
                while let b = body, b.count > DriveExport.maxBytes, track.count > 10 {      // the newest places, when a day is too much
                    track = Array(track.suffix(track.count / 2))
                    body = encode()
                }
                let all = body.map { files + [("drive-data-with-places.json", $0)] } ?? files
                DispatchQueue.main.async { done(all) }
            }
        }
        guard withLog else { return placesStep([]) }
        let header = diagnosticsHeader()
        log.tail(maxBytes: 900_000, since: since) { tail in
            var body = Data(header.utf8)
            body.append(tail)
            placesStep([("app-log.txt", body)])
        }
    }

    /// Before a support package to the server: this phone's files go to the server, which adds the newest of each to
    /// the package. Then `then` asks the car computer; it hears whether every file arrived.
    private func supportPhoneFiles(log withLog: Bool, places: Bool, then: @escaping (Bool) -> Void) {
        let same = session.token()
        supportPhoneData(log: withLog, places: places, since: LinkBoundary.since) { [weak self] files in
            guard let self, same() else { return }
            self.uploadPhoneFiles(files[...], same, complete: files.count == (withLog ? 1 : 0) + (places ? 1 : 0), then: then)
        }
    }

    private func uploadPhoneFiles(_ files: ArraySlice<(String, Data)>, _ same: @escaping () -> Bool, complete: Bool,
                                  then: @escaping (Bool) -> Void) {
        guard same() else { return }
        guard let first = files.first else { return then(complete) }
        client.uploadLog(first.1) { [weak self] result in
            var arrived = true
            if case .failure(let error) = result {
                arrived = false
                let what = first.0 == "app-log.txt" ? "this phone's log" : "the drive data"
                self?.note("support package: \(what) did not reach the server: \(LogError.words(error))")
            }
            self?.uploadPhoneFiles(files.dropFirst(), same, complete: complete && arrived, then: then)
        }
    }

    /// Pi logs that came over Bluetooth (1.6.0), kept on this phone, newest first.
    struct PhoneLog: Identifiable, Equatable {
        let name: String
        let url: URL
        let size: Int
        let at: Date
        var id: String { name }
    }
    @Published private(set) var phonePiLogs: [PhoneLog] = []
    private static let phonePiLogsKept = 10
    private static let logReceived = "Received over Bluetooth: see Logs"

    private static var piLogFolder: URL {
        FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("pi-logs", isDirectory: true)
    }

    func loadPhonePiLogs() {
        let urls = (try? FileManager.default.contentsOfDirectory(at: Self.piLogFolder, includingPropertiesForKeys: [.fileSizeKey, .contentModificationDateKey])) ?? []
        let logs = urls.filter { $0.pathExtension == "log" }.compactMap { url -> PhoneLog? in
            let values = try? url.resourceValues(forKeys: [.fileSizeKey, .contentModificationDateKey])
            return PhoneLog(name: url.lastPathComponent, url: url, size: values?.fileSize ?? 0, at: values?.contentModificationDate ?? .distantPast)
        }.sorted { $0.at > $1.at }
        if logs != phonePiLogs { phonePiLogs = logs }
    }

    /// The car computer's log, straight over Bluetooth: saved on this phone, the newest ten kept.
    private func bluetoothFile(_ data: Data) {
        guard let file = try? JSONDecoder().decode(BluetoothFile.self, from: data), file.kind == "pi-log" else {
            note("PROBLEM a file over Bluetooth could not be read")
            return
        }
        // Only the request this file answers ends with it; a late one is kept all the same.
        let answers = !file.op.isEmpty && file.op == piLogs.id
        if answers {
            pending.heard(file.op, final: true)
            sentOps[file.op] = nil
        }
        let stamp = ISO8601DateFormatter().string(from: Date()).replacingOccurrences(of: ":", with: "")
        let folder = Self.piLogFolder
        let url = folder.appendingPathComponent("pi-\(stamp)-bluetooth.log")
        let same = session.token()
        DispatchQueue.global(qos: .utility).async {
            let result = Result {
                try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
                try Data(file.text.utf8).write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            }
            DispatchQueue.main.async { [weak self] in self?.logSaved(file, result, answers: answers && same() && file.op == self?.piLogs.id) }
        }
    }

    private func logSaved(_ file: BluetoothFile, _ result: Result<Void, Error>, answers: Bool) {
        if case .failure(let error) = result {
            note("PROBLEM the Pi log from Bluetooth could not be saved: \(LogError.words(error))")
            if answers { piLogs = .init(id: file.op, text: "The phone could not store it.", level: .bad) }
            return
        }
        loadPhonePiLogs()
        for old in phonePiLogs.dropFirst(Self.phonePiLogsKept) { try? FileManager.default.removeItem(at: old.url) }
        loadPhonePiLogs()
        note("Pi log received over Bluetooth (\(file.text.utf8.count) bytes)")
        if answers { piLogs = .init(id: file.op, text: Self.logReceived, level: .ok) }
    }

    /// A log to look at, and the whole of it as a file to share.
    enum LoadedLog {
        case loaded(text: String, file: URL, cut: Bool)
        case failed(String)
    }
    private static let shownCharacters = 200_000

    /// A log of the Pi on this phone, or one on the server. Read, cleaned and written off the main thread.
    func loadLog(_ name: String, onServer: Bool, done: @escaping (LoadedLog) -> Void) {
        let prepare = { (read: @escaping () -> String?) in
            DispatchQueue.global(qos: .userInitiated).async {
                let out: LoadedLog
                if let text = read().map(LogExport.withoutPlaces), let file = Self.copyToShare(Data(text.utf8), name: name) {
                    let part = String(text.prefix(Self.shownCharacters))
                    out = .loaded(text: part, file: file, cut: part.utf8.count < text.utf8.count)
                } else {
                    out = .failed("Could not read it")
                }
                DispatchQueue.main.async { done(out) }
            }
        }
        if onServer {
            client.fetchLog(name) { result in
                switch result {
                case .success(let text): prepare { text }
                case .failure(let error): done(.failed("Could not load it: \(error.localizedDescription)"))
                }
            }
        } else {
            let url = Self.piLogFolder.appendingPathComponent((name as NSString).lastPathComponent)
            prepare { try? String(contentsOf: url, encoding: .utf8) }
        }
    }

    /// This phone's log for the share sheet: a copy without coordinates.
    func appLogToShare(_ done: @escaping (URL?) -> Void) {
        log.tail(maxBytes: 4_000_000) { data in
            DispatchQueue.global(qos: .userInitiated).async {
                let file = Self.copyToShare(data, name: "slot17.log")
                DispatchQueue.main.async { done(file) }
            }
        }
    }

    private static func copyToShare(_ data: Data, name: String) -> URL? {
        let folder = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("logs", isDirectory: true)
        let url = folder.appendingPathComponent((name as NSString).lastPathComponent)
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return (try? data.write(to: url, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])) == nil ? nil : url
    }

    private var logListing = 0

    func refreshServerLogs() {
        loadPhonePiLogs()
        guard hasLink, !demo else {      // without a server: the Pi logs that came over Bluetooth, nothing to ask for
            serverLogs = []
            serverLogsNote = ""
            return
        }
        let same = session.token()
        logListing += 1
        let asked = logListing
        client.listLogs { [weak self] result in
            guard same(), asked == self?.logListing else { return }
            switch result {
            case .success(let logs):
                self?.serverLogs = logs
                self?.serverLogsNote = logs.isEmpty ? "Nothing saved on the server yet" : ""
            case .failure(let error):
                self?.serverLogsNote = "Could not list them: \(error.localizedDescription)"
            }
        }
    }

    func clearLocalLog() {
        log.clear()
        note("log cleared")
    }

    /// "Undo" after clearing, with whatever came in since on top.
    func restoreAlertHistory(_ old: [AlertRecord]) {
        let now = Set(alerts.map(\.id)), old = demo ? old : Demo.clean(old)
        alerts = Array((alerts + old.filter { !now.contains($0.id) }).prefix(1000))
        saveHistory()
        recomputeSummary()
    }

    func clearAlertHistory() {
        alerts = []
        saveHistory()
        recomputeSummary()
    }

    private func note(_ text: String) {
        log.write(demo ? "demo: " + text : text)
    }

    // MARK: Demo

    /// One channel slowly strengthens, as in the web page's demo. Never sounds like real data
    /// unasked: the screen carries a banner, and the alert rule still applies.
    private func demoMessage(_ now: Double) -> ServerMessage {
        let t = (now - demoStart).truncatingRemainder(dividingBy: 70)
        let strength = (t < 50 ? 8 + t * 0.55 : 35.5 - (t - 50) * 1.2)
        let beat = Int(t / 4)
        var matches: [MatchRow] = []
        if beat != demoBeat { matches = [MatchRow(id: "\(Demo.mark)\(Int(now * 1000))", ch: 154, strength: strength, age: 0.4)] }
        demoBeat = beat
        demoSeq += 1
        let isScreenshot = ProcessInfo.processInfo.arguments.contains("--screenshot-values")
        let first = isScreenshot ? 55.0 : strength
        return ServerMessage(
            boot: "demo", seq: demoSeq, serverMono: now, serverAge: 0,
            state: PiState(
                source: "demo", session: "demo", snapshotAge: 0,
                detector: DetectorState(state: "running", windows: 412, hits: 128, unchecked: 6, partial: 3, quietWindows: 0, inputPeak: 1840),
                channels: [
                    ChannelRow(ch: 154, freqMHz: 383.8625, strength: first, age: 1, hits60: 14, approxTime: false,
                               activity: "active"),
                    ChannelRow(ch: 60, freqMHz: 381.5125, strength: isScreenshot ? 9.8 : 14.2, age: 9, hits60: 3,
                               approxTime: false),
                    ChannelRow(ch: 194, freqMHz: 384.8625, strength: 26, age: 4, hits60: 2, approxTime: false),   // an aircraft's (1.8.0)
                    // Two idle radios (1.11.0): their pulses come every 4.08 s, and they get louder after 10 s.
                    ChannelRow(ch: 184, freqMHz: 384.6125, strength: isScreenshot ? 24.2 : 17 + min(9, max(0, t - 10) * 0.3),
                               age: t.truncatingRemainder(dividingBy: 4.08), hits60: 1, approxTime: false,
                               standby: true, radios: 2, trend: t > 10 && t < 40 ? "rising" : "steady", sinceS: 40 + t,
                               pulses60: 14),
                ],
                matches: isScreenshot ? [] : matches, features: [],
                pi: PiHealth(uptime: 1240, temperature: 52.4, load: 1.8, diskFreeGB: 96.2, memFreeMB: 6120,
                             sessionSeconds: 1236, droppedSamples: 0)),
            command: nil, ops: nil)
    }
}
