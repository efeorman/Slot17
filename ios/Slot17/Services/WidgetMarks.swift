import CoreLocation
import Foundation

/// What a widget button does, in the app's process. The tap's own time is the sighting's time, whatever
/// happens after it. With the app running, as on a drive, it is an ordinary sighting.
enum WidgetMarks {
    static func record(kind: String, tappedAt: Date) {
        guard let label = Sighting.Label(rawValue: kind) else { return }
        if let model = AppModel.current {
            model.markFromWidget(label, tappedAt: tappedAt)
            return
        }
        // Without the model the setting is read from its file; unreadable counts as off.
        let wanted = JSONStore.load("settings.json", as: AlertSettings.self)?.recordLocation ?? false
        var place: Place?
        if wanted, let l = CLLocationManager().location { place = LocationService.place(l) }
        guard MarkInbox.standard.add(PendingMark(label: label, seenAt: tappedAt, place: place, id: Sighting.newID())) else { return }
        AppModel.shareMark(label, at: tappedAt)
    }
}
