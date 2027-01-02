import Combine
import Foundation
import UIKit

/// The Bluetooth route as the app sees it (1.4.0): the car computer's switch and name (requests through the server,
/// like the Pushover switch), this phone's link to it, the frames it brings and how they compare with the server's.
/// AppModel owns one and hands it a few of its services; `deliver` gives new matches to the alert engine with the
/// time they arrived. The link itself needs iOS 18; on older iOS the route only shows why.
final class BluetoothRoute: ObservableObject {
    @Published private(set) var carAction = ActionState()
    @Published private(set) var pairing = ActionState()
    /// The pairing code this phone's key was made from, without a server: shown for the car computer, or another
    /// phone. Kept in the Keychain with the key.
    @Published private(set) var code = Keychain.load(account: Keychain.bluetoothCodeAccount)
    @Published private(set) var wanted: Bool?
    /// Bluetooth on this phone: kept between starts.
    @Published private(set) var use = UserDefaults.standard.object(forKey: "slot17.bluetooth.use") as? Bool ?? true
    private(set) var feed = BluetoothFeed()
    private(set) var stats = RouteStats()
    private var keyID = UserDefaults.standard.string(forKey: "slot17.bluetooth.keyID")
    private var lastRefusalNote = -Double.infinity
    private var link: AnyObject?
    private var pickerWaiting: NSObjectProtocol?

    var sendOp: (String, [String: Any], @escaping (ActionState) -> Void) -> Void = { _, _, _ in }
    var carState: () -> PiState? = { nil }
    /// How old `carState` is, in seconds: over 8 it is the server's last report, not the car computer now.
    var carStateAge: () -> Double? = { nil }
    var deliver: ([MatchRow], Double) -> Void = { _, _ in }
    /// The car computer's answers to operations, from each whole state over Bluetooth (1.6.0).
    var answered: ([OpStatus]) -> Void = { _ in }
    /// A file the car computer sent over Bluetooth: its log, asked for on the Pi screen (1.6.0).
    var fileArrived: (Data) -> Void = { _ in }
    var changed: () -> Void = {}
    var note: (String) -> Void = { _ in }
    /// This phone now belongs to another car computer, or to none: requests to the old one are void.
    var otherPi: () -> Void = {}
    /// The demo runs: nothing on the Pi can be changed from here.
    var demo = false {
        didSet {
            guard demo != oldValue else { return }
            forgetRequests()
            pairing = ActionState()
            if let pickerWaiting { NotificationCenter.default.removeObserver(pickerWaiting) }
            pickerWaiting = nil
            objectWillChange.send()
        }
    }
    private func forgetRequests() {
        controlSentAt = nil
        carAction = ActionState()
        wanted = nil
    }
    /// When a control frame went out that the car computer has not answered.
    private var controlSentAt: Double?

    init() {
        if let hex = Keychain.load(account: Keychain.bluetoothAccount) { feed.key = hexData(hex) }
        if #available(iOS 18.0, *) {
            let link = BluetoothLink()
            link.expectedKeyID = keyID
            link.onFrame = { [weak self] in self?.frame($0) }
            link.onChange = { [weak self] in
                guard let self else { return }
                self.objectWillChange.send()
                if (self.link as? BluetoothLink)?.state == .connected, let text = BluetoothWords.afterConnecting(self.pairing.text) {
                    self.pairing = .init(id: self.pairing.id, text: text, level: .ok)
                }
                self.changed()
            }
            link.note = { [weak self] in self?.note($0) }
            link.onRemoved = { [weak self] in
                LinkBoundary.pairedSince = Date()
                self?.forgetRequests()
                self?.otherPi()
            }
            link.onPickerClosed = { [weak self] chosen in
                guard let self, self.pairing.busy, self.pairing.text == BluetoothWords.choose else { return }
                // Chosen, the car computer may still be out of range or off: the button must work meanwhile.
                self.pairing = chosen ? .init(id: self.pairing.id, text: BluetoothWords.connecting, level: .ok) : ActionState()
            }
            self.link = link
        }
    }

    var onCar: BluetoothState? { carState()?.bluetooth }
    private var shownCar = ""
    /// Draws the card again when the car computer's own report changed, whichever route brought it.
    func showCar() {
        let now = BluetoothWords.shown(onCar, old: onCarIsOld)
        if now != shownCar { shownCar = now; objectWillChange.send() }
    }
    var shownOn: Bool { wanted ?? onCar?.on ?? false }

    /// Why the car computer's switch cannot be used, or nil.
    var unavailable: String? {
        if demo { return Demo.unavailable }
        guard let state = carState() else { return "The car computer has not reported yet" }
        if !(state.features ?? []).contains("bluetooth") { return "The car computer needs software 1.4.0 or later for this" }
        return nil
    }

    /// Why this phone cannot use Bluetooth, or nil.
    var phoneUnavailable: String? {
        if #available(iOS 18.0, *) { return nil }
        return "Bluetooth to the car computer needs iOS 18 or later"
    }

    // MARK: The car computer

    /// On goes through the server (a link that is off hears nothing); off goes over Bluetooth when it is connected.
    func setOnCar(_ on: Bool) {
        guard !demo, unavailable == nil || overBluetooth else { return }
        wanted = on
        note("Bluetooth on the car computer \(on ? "on" : "off") requested")
        if !on, control(.off) { return }
        sendOp("bluetooth", ["on": on]) { [weak self] in self?.carAction = $0 }
    }

    /// Renames the car computer as phones show it: over Bluetooth when connected, else through the server.
    /// Returns why not, or nil when the request went out.
    func rename(_ name: String) -> String? {
        if demo { return Demo.unavailable }
        let clean = name.trimmingCharacters(in: .whitespaces)
        guard BluetoothName.valid(clean) else {
            return "Use 1 to \(BluetoothName.maxLength) letters, digits, spaces, '.', '-' or '_'"
        }
        note("Bluetooth name \"\(clean)\" requested")
        if control(.rename, name: clean) { return nil }
        sendOp("bluetooth", ["name": clean]) { [weak self] in self?.carAction = $0 }
        return nil
    }

    /// The link is up and a frame has come from the car computer, so a signed command can go straight to it.
    var overBluetooth: Bool {
        guard !demo, #available(iOS 18.0, *), let link = link as? BluetoothLink else { return false }
        return link.state == .connected && feed.heard(Mono.now())
    }

    /// Operations can go over Bluetooth now (a 1.6.0 car computer, connected and heard).
    var canSendOps: Bool {
        guard overBluetooth, #available(iOS 18.0, *), let link = link as? BluetoothLink else { return false }
        return link.can.contains("ops")
    }

    /// The car computer can send files (its log) over Bluetooth now.
    var canReceiveFiles: Bool {
        guard canSendOps, #available(iOS 18.0, *), let link = link as? BluetoothLink else { return false }
        return link.can.contains("files")
    }

    /// An operation over Bluetooth, the same JSON the server would get. False when it could not go.
    func send(_ json: [String: Any]) -> Bool {
        guard canSendOps, let data = try? JSONSerialization.data(withJSONObject: json), let frames = feed.opFrames(data),
              #available(iOS 18.0, *), let link = link as? BluetoothLink else { return false }
        return link.write(frames)
    }

    private func control(_ action: BluetoothFormat.Action, name: String = "") -> Bool {
        guard overBluetooth, let frame = feed.control(action, name: name),
              #available(iOS 18.0, *), let link = link as? BluetoothLink, link.write(frame) else { return false }
        carAction = .init(id: "bluetooth-\(action.rawValue)", text: "Sent over Bluetooth…", level: .idle, busy: true)
        controlSentAt = Mono.now()
        return true
    }

    func settleWanted() {
        guard let wanted, !carAction.busy else { return }
        if onCar?.on == wanted || carAction.level == .bad { self.wanted = nil }
    }

    // MARK: This phone

    /// Why "Set up" cannot be used, or nil. With the key already on this phone it needs no server (1.6.0).
    var setUpUnavailable: String? {
        if let phoneUnavailable { return phoneUnavailable }
        if demo { return Demo.unavailable }
        if feed.key != nil && keyID != nil { return nil }
        return unavailable
    }

    /// Step 1 of setting up: the car computer's key, through the server. Step 2 is the system picker.
    /// From 1.6.0 a phone that has the key skips step 1, so setting up again works in a car without internet:
    /// on 23 November two set-ups in the car waited on the server until the car computer was home again.
    func startPairing() {
        guard !demo, phoneUnavailable == nil else { return }
        if #available(iOS 18.0, *), feed.key != nil, keyID != nil, let link = link as? BluetoothLink,
           link.state != .wrongCar || code != nil {
            note("Bluetooth set-up started with the key this phone already has")
            setUse(true)
            if link.isSetUp {
                pairing = .init(text: BluetoothWords.connecting, level: .ok)
                link.reconnect()
            } else {
                showPickerInForeground("bluetooth-picker", link)
            }
            return
        }
        if let unavailable {
            pairing = .init(text: unavailable, level: .bad)
            return
        }
        guard onCar?.on == true else {
            pairing = .init(text: "Switch Bluetooth on for the car computer first", level: .bad)
            return
        }
        note("Bluetooth set-up started")
        sendOp("bluetooth", ["pair": true]) { [weak self] in self?.pairing = $0 }
    }

    /// The car computer's own report of its Bluetooth is old: the server's last, from before this drive.
    var onCarIsOld: String? {
        guard let age = carStateAge(), age > LinkTracker.carStale, onCar != nil else { return nil }
        return "As the car computer last reported" + (age.isFinite ? ", \(Format.ago(age))" : "")
    }

    /// The server's answers for this route's requests. The key in a pairing answer is never shown or logged.
    func apply(_ op: OpStatus) {
        if op.id == carAction.id {
            switch op.state {
            case "done": carAction = .init(id: op.id, text: op.detail.isEmpty ? "Saved on the car computer" : op.detail, level: .ok)
            case "failed", "expired": carAction = .init(id: op.id, text: op.detail.isEmpty ? "It did not work" : op.detail, level: .bad)
            default: carAction = .init(id: op.id, text: "Waiting for the car computer…", level: .idle, busy: true)
            }
        } else if op.id == pairing.id, pairing.busy {
            switch op.state {
            case "done": keyArrived(op.id, op.detail)
            case "failed", "expired": pairing = .init(id: op.id, text: op.detail.isEmpty ? "It did not work" : op.detail, level: .bad)
            default: pairing = .init(id: op.id, text: "Waiting for the car computer…", level: .idle, busy: true)
            }
        }
    }

    private func keyArrived(_ id: String, _ detail: String) {
        guard detail.hasPrefix("key:"), let key = hexData(String(detail.dropFirst(4))), key.count == BluetoothFormat.keyBytes else {
            pairing = .init(id: id, text: "The car computer's answer could not be read", level: .bad)
            return
        }
        guard keep(key) else {                                      // a key from the server comes from no code
            pairing = .init(id: id, text: Self.notStored, level: .bad)
            return
        }
        connectOrPick(id)
    }

    // MARK: Without a server (27 November 2026)

    /// Makes a pairing code and this phone's key from it. The code goes to the car computer (slot17.txt, or the
    /// setup); then Set up finds the car computer, with no server and no internet.
    func makeCode() {
        guard !demo else { return }
        let made = PairingCode.make()
        guard let key = PairingCode.key(made) else { return }
        guard keep(key, code: made) else {
            pairing = .init(text: Self.notStored, level: .bad)
            return
        }
        if #available(iOS 18.0, *), let link = link as? BluetoothLink, link.isSetUp { link.reconnect() }   // with the new key
        pairing = .init(text: "Code made. Give it to the car computer (slot17.txt, or the setup), start it, then tap Set up.", level: .ok)
        note("Bluetooth pairing code made on this phone")
    }

    /// Takes a pairing code the car computer's setup showed. Returns why not, or nil when it was taken.
    func useCode(_ typed: String) -> String? {
        guard phoneUnavailable == nil else { return phoneUnavailable }
        if demo { return Demo.unavailable }
        guard let key = PairingCode.key(typed), let raw = PairingCode.bytes(typed) else {
            return "That isn't the code: check it for a typing error"
        }
        guard keep(key, code: PairingCode.format(raw)) else { return Self.notStored }
        note("Bluetooth pairing code typed in")
        connectOrPick("bluetooth-code")
        return nil
    }

    private static let notStored = "The phone could not store it."

    /// The key and its code are kept together or not at all: with only one of them stored, the pairing in use now
    /// would work until the next start and then be gone.
    private func keep(_ key: Data, code made: String? = nil) -> Bool {
        let before = Keychain.load(account: Keychain.bluetoothAccount)
        // The boundary first: whenever the app ends in between, no older note can reach another Pi.
        let other = feed.key != nil && feed.key != key, since = LinkBoundary.pairedSince
        if other { LinkBoundary.pairedSince = Date() }
        guard Keychain.save(BluetoothFormat.hex(key), account: Keychain.bluetoothAccount) else {
            LinkBoundary.pairedSince = since
            return false
        }
        if let made {
            guard Keychain.save(made, account: Keychain.bluetoothCodeAccount) else {
                if let before { _ = Keychain.save(before, account: Keychain.bluetoothAccount) } else { Keychain.delete(account: Keychain.bluetoothAccount) }
                LinkBoundary.pairedSince = since
                return false
            }
        } else {
            Keychain.delete(account: Keychain.bluetoothCodeAccount)
        }
        code = made
        if other {
            forgetRequests()
            otherPi()
        }
        keyID = BluetoothFormat.keyID(key)
        UserDefaults.standard.set(keyID, forKey: "slot17.bluetooth.keyID")
        feed.key = key
        objectWillChange.send()
        if #available(iOS 18.0, *), let link = link as? BluetoothLink { link.expectedKeyID = keyID }
        return true
    }

    private func connectOrPick(_ id: String) {
        guard #available(iOS 18.0, *), let link = link as? BluetoothLink else { return }
        setUse(true)
        // Already chosen in the picker: the new key is all it needed (1.5.1). The picker again only for a new car;
        // with a pairing code, the car computer chosen before is the one it was given to.
        if link.isSetUp && (link.state != .wrongCar || code != nil) {
            pairing = .init(id: id, text: BluetoothWords.connecting, level: .ok)
            link.reconnect()
            return
        }
        showPickerInForeground(id, link)
    }

    /// iOS shows the picker only to the app on screen: asked while the app was in the background, or while a
    /// system alert covered it, it failed with "Application is not in the foreground". Now it waits for the app.
    @available(iOS 18.0, *)
    private func showPickerInForeground(_ id: String, _ link: BluetoothLink) {
        if let pickerWaiting { NotificationCenter.default.removeObserver(pickerWaiting) }
        pickerWaiting = nil
        guard UIApplication.shared.applicationState == .active else {
            pairing = .init(id: id, text: "Open Slot17 to choose the car computer", level: .idle, busy: true)
            pickerWaiting = NotificationCenter.default.addObserver(forName: UIApplication.didBecomeActiveNotification,
                                                                   object: nil, queue: .main) { [weak self] _ in
                self?.showPickerInForeground(id, link)
            }
            return
        }
        pairing = .init(id: id, text: BluetoothWords.choose, level: .idle, busy: true)
        link.showPicker { [weak self] why in self?.pairing = .init(id: id, text: why, level: .bad) }
    }

    /// Asked for by hand: look for the Pi again now.
    func reconnect() {
        guard use, paired, !overBluetooth else { return }
        if #available(iOS 18.0, *), let link = link as? BluetoothLink { link.reconnect() }
    }

    func setUse(_ on: Bool) {
        guard !demo else { return }
        use = on
        UserDefaults.standard.set(on, forKey: "slot17.bluetooth.use")
        if on { start() } else { stop() }
    }

    func remove() {
        guard !demo else { return }
        LinkBoundary.pairedSince = Date()
        if #available(iOS 18.0, *), let link = link as? BluetoothLink { link.forget() }
        Keychain.delete(account: Keychain.bluetoothAccount)
        Keychain.delete(account: Keychain.bluetoothCodeAccount)
        UserDefaults.standard.removeObject(forKey: "slot17.bluetooth.keyID")
        keyID = nil
        code = nil
        feed.key = nil
        forgetRequests()
        otherPi()
        pairing = .init(text: "Removed from this phone", level: .ok)
        note("Bluetooth removed from this phone")
    }

    /// While the app listens: keep the link to the car computer, if one is set up and wanted.
    func start() {
        guard use, feed.key != nil else { return }
        if #available(iOS 18.0, *), let link = link as? BluetoothLink { link.start() }
    }

    func stop() {
        if #available(iOS 18.0, *), let link = link as? BluetoothLink { link.stop() }
    }

    // MARK: Frames

    private func frame(_ bytes: Data) {
        let now = Mono.now()
        let received = feed.receive(bytes, now: now)        // always, or the frames after the demo would not fit
        guard !demo else { return }
        switch received {
        case .matches(let keys):
            for key in keys { stats.arrived(key, .bluetooth, at: now) }
            deliver(feed.matches, now)
        case .state:
            changed()
        case .reply(let ok, let text):
            controlSentAt = nil
            carAction = .init(id: carAction.id, text: text, level: ok ? .ok : .bad)
            note("Bluetooth: the car computer answered: \(text)")
            changed()
        case .refused(let why):
            if now - lastRefusalNote >= 60 {
                lastRefusalNote = now
                note("PROBLEM Bluetooth frame refused: \(why)")
            }
        case .carState:
            answered(feed.answers)
            changed()
        case .file(let data):
            fileArrived(data)
        case .partial:
            break
        }
    }

    /// A match from the server, for the route figures.
    func serverMatch(_ key: String, at now: Double) { stats.arrived(key, .server, at: now) }

    func settle(_ now: Double) {
        stats.settle(now: now)
        if let sent = controlSentAt, now - sent >= PendingCommands.giveUpAfter {
            controlSentAt = nil
            if carAction.busy { carAction = .init(id: carAction.id, text: PendingCommands.noConfirmation, level: .bad) }
        }
    }

    var paired: Bool {
        guard feed.key != nil else { return false }
        if #available(iOS 18.0, *), let link = link as? BluetoothLink { return link.isSetUp }
        return false
    }

    /// This phone's side, in words, for Settings.
    var phoneText: String {
        if let phoneUnavailable { return phoneUnavailable }
        guard #available(iOS 18.0, *), let link = link as? BluetoothLink, paired else { return "Not set up on this phone" }
        if !use { return "Set up, switched off on this phone" }
        let now = Mono.now()
        switch link.state {
        case .connected:
            return feed.heard(now) ? String(format: "Connected, last frame %.0f s ago", now - feed.lastFrameAt) : "Connected"
        case .connecting: return "Waiting for the car computer to be in range"
        case .wrongCar:
            return code != nil ? "The car computer has another key: give it this phone's pairing code, then Set up again"
                               : "A different car computer answered: set it up again"
        case .bluetoothOff: return "Bluetooth is off on this phone"
        case .notSetUp: return "Not set up on this phone"
        case .off: return "Not connected"
        }
    }
}
