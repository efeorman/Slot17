import CoreLocation
import Foundation

/// The phone's position, recorded with alerts and sightings so later analysis knows the road type,
/// the speed and how far apart events were. It stays on the phone unless sent with drive data or a
/// sighting. It never affects whether a sound plays.
final class LocationService: NSObject, CLLocationManagerDelegate {
    var log: (String) -> Void = { _ in }
    var onChange: () -> Void = {}
    private let manager = CLLocationManager()
    private(set) var latest: CLLocation?
    private(set) var running = false
    private var lastTrackPoint = Date.distantPast
    var trackEvery: TimeInterval = 10
    private(set) var track: [TrackPoint] = []

    override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
        // A place every 30 m is plenty for records taken every 10 s, and wakes the app a third as often.
        manager.distanceFilter = 30
        manager.pausesLocationUpdatesAutomatically = false
        manager.activityType = .automotiveNavigation
        track = JSONStore.load("track.json", as: [TrackPoint].self) ?? []
    }

    var statusText: String {
        switch manager.authorizationStatus {
        case .notDetermined: return "Not asked yet"
        case .denied: return "Not allowed (Settings > Privacy & Security > Location Services)"
        case .restricted: return "Restricted on this phone"
        case .authorizedWhenInUse, .authorizedAlways:
            guard running else { return "Allowed, not recording" }
            guard let latest, place != nil else { return "Waiting for a position" }
            return String(format: "Recording, accurate to %.0f m", latest.horizontalAccuracy)
        @unknown default: return "Unknown"
        }
    }

    private var lowPower = false

    /// Coarse and rare while nothing needs a precise place; the setting takes effect without restarting.
    func setLowPower(_ on: Bool) {
        guard on != lowPower else { return }
        lowPower = on
        manager.desiredAccuracy = on ? kCLLocationAccuracyThreeKilometers : kCLLocationAccuracyNearestTenMeters
        manager.distanceFilter = on ? 1000 : 30
        log(on ? "location on low power: no car data" : "location back to full accuracy")
    }

    /// Set by start(), cleared by stop().
    private var wanted = false

    /// iOS has asked the person once; until then nothing is recorded, whatever the switch in the settings says.
    var asked: Bool { manager.authorizationStatus != .notDetermined }
    /// A record made now gets a place.
    var hasPosition: Bool { running && place != nil }

    private var gate = TrackGate()

    /// The demo: what was recorded is saved, and nothing is added until it ends. Then only if still wanted, and with a
    /// position from after it.
    func setDemo(_ on: Bool) {
        guard on != gate.closed else { return }
        if on {
            gate.close()
            pause("demo")
        } else {
            gate.open()
            if wanted { start() }
        }
    }

    /// Keeps going in the background while the app runs its audio session. iOS's question comes only when the person
    /// just turned the switch on (`asking`), never at a start.
    func start(asking: Bool = false) {
        wanted = true
        guard !running else { return }
        switch manager.authorizationStatus {
        case .notDetermined:
            if asking { manager.requestWhenInUseAuthorization() }
            return
        case .denied, .restricted:
            return
        default:
            break
        }
        guard !gate.closed else { return }
        gate.start(Date())
        manager.allowsBackgroundLocationUpdates = true
        manager.showsBackgroundLocationIndicator = true
        manager.startUpdatingLocation()
        running = true
        log("location recording started")
        onChange()
    }

    func stop() {
        wanted = false
        pause(nil)
    }

    private func pause(_ why: String?) {
        guard running else { return }
        manager.stopUpdatingLocation()
        running = false
        gate.stop()
        latest = nil
        log("location recording stopped" + (why.map { ": \($0)" } ?? ""))
        saveTrack()
        onChange()
    }

    /// The current place, if a reasonably fresh and accurate fix exists, from after the private link was set.
    var place: Place? { latest.flatMap(Self.place) }

    static func place(_ l: CLLocation) -> Place? {
        guard LinkBoundary.allowsPlace(at: l.timestamp, accuracy: l.horizontalAccuracy, now: Date(), since: LinkBoundary.notes) else { return nil }
        return Place(lat: l.coordinate.latitude, lon: l.coordinate.longitude,
                     speedKmh: l.speed >= 0 ? l.speed * 3.6 : nil, accuracyM: l.horizontalAccuracy)
    }

    func saveTrack() {
        if track.count > 20_000 { track.removeFirst(track.count - 20_000) }
        JSONStore.save(track, "track.json")
    }

    func clearTrack() {
        track.removeAll()
        saveTrack()
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        DispatchQueue.main.async {
            switch manager.authorizationStatus {
            // iOS calls this after every launch too, so it may only continue what was asked for.
            case .authorizedWhenInUse, .authorizedAlways:
                if self.wanted { self.start() } else { self.onChange() }
            default:
                self.pause("no longer allowed")       // `wanted` stays: allowed again, it goes on
                self.onChange()
            }
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        // Negative accuracy means the fix is invalid.
        guard let location = locations.last, location.horizontalAccuracy >= 0,
              CLLocationCoordinate2DIsValid(location.coordinate) else { return }
        DispatchQueue.main.async {
            // Late, or kept by iOS from before: not wanted any more.
            guard self.running, self.gate.takes(location.timestamp) else { return }
            self.latest = location
            if location.timestamp.timeIntervalSince(self.lastTrackPoint) >= self.trackEvery, location.horizontalAccuracy < 200 {
                self.lastTrackPoint = location.timestamp
                self.track.append(TrackPoint(at: location.timestamp, lat: location.coordinate.latitude,
                                             lon: location.coordinate.longitude,
                                             speedKmh: location.speed >= 0 ? location.speed * 3.6 : nil))
                if self.track.count % 30 == 0 { self.saveTrack() }
            }
        }
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        DispatchQueue.main.async { self.log("location problem: \(LogError.words(error))") }
    }
}
