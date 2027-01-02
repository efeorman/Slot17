import Foundation

/// The English texts that the app's own parts, the server and the Pi hand over to be shown, marked for the
/// translation tables. `Words.show` finds them there, also the ones with a changing part.
enum ShownTexts {
    static let all: [String] = status + requests + bluetooth + support + phone + faults + checks + answers

    private static let status = [
        k("Waiting for the Pi"), k("The Pi has it"), k("Sending…"), k("Saved on the Pi"), k("Not saved"), k("Not sent: the private link changed"), k("the audio engine is stopped"), k("no server is set up"), k("Sent over Bluetooth"),
        k("Demo only, nothing was sent"), k("The server refused it"), k("Not saved on the Pi: {why}"),
        k("it reached the phone {0} s old (limit {1} s)"), k("the link or the detector was not live"), k("sound is not armed"),
        k("a call or Siri is using the audio"), k("the previous sound is still playing"), k("an urgent beep took its place"),
        k("cut off, and the audio was needed for something else"), k("two sounds are already playing"),
        k("cut off or silent: {0} s, peak {peak} dBFS"),
        k("Testing…"), k("Test not played: {why}. Try again in a moment."),
        k("Test sent to {out}, but the app's volume is at zero."),
        k("Test sent to {out}. Heard nothing? Turn up the volume there while it plays."),
        k("Test not played: {why}. Try again; if it stays silent, close the app and open it again."),
    ]

    private static let requests = [
        k("Sent over Bluetooth…"), k("Waiting for the Pi…"), k("Powering off"), k("Saved on the Pi"), k("It did not work"),
        k("Too old; not powering off"), k("Could not power off: {why}"), k("The Pi refused to stop the detector"),
        k("The Pi has it. It should stop within seconds."), k("Stopped. It starts again when the Pi next powers up."),
        k("Stopping the detector"), k("Waiting for the Pi to collect it…"),
        k("The Pi did not collect it in time, so it was cancelled."), k("No answer over Bluetooth: sent through the server"),
        k("Not sent: Bluetooth isn't connected, and no server is set up"), k("Could not reach the server: {why}"),
        k("The Pi is checking itself…"), k("Checked"), k("Pushover messages on"), k("Pushover messages off"),
        k("Recording is on"), k("Recording is off"), k("Recording settings are not available on this Pi"),
        k("Recording needs newer software on the Pi, and on your own server if you use one"),
        k("Pushover settings are not available on this Pi"), k("Could not save the setting: {why}"),
        k("Saved on the server"), k("Saved as {name}"), k("Could not send: {why}"), k("Could not read it"),
        k("Received over Bluetooth: see Logs"), k("Sent over Bluetooth ({0} KB)"), k("Upload failed: {why}"),
        k("A log is already being sent"), k("No phone is connected over Bluetooth"),
        k("Nothing saved on the server yet"), k("Could not list them: {why}"), k("Could not load it: {why}"),
        k("Sent as {name}"), k("Sent automatically as {name}"),
        k("Sent as {name}, more to come"), k("Sent automatically as {name}, more to come"),
        k("Could not send: {why}. It stays on this phone and will be tried again."),
        // Why a button cannot be used now.
        k("No confirmation from the Pi. Check its state before you try again."),
        k("Not available in demo mode"), k("The Pi is not sending data"),
        k("The detector is not running, so there is no session to save it in"), k("The Pi needs the newer publisher for this"),
        k("Only over the server, or over Bluetooth from Pi software 1.6.0"),
        k("Add the private link first, or connect over Bluetooth"), k("The Pi has not reported yet"),
        k("The Pi needs software {v} or later for this"), k("Pushover is not set up on the Pi"),
        k("That is not a private link. It looks like http://address:port/?key=..."), k("The phone could not store it."),
    ]

    private static let bluetooth = [
        k("Bluetooth to the Pi needs iOS 18 or later"),
        k("Use 1 to {0} letters, digits, spaces, '.', '-' or '_'"),
        k("Switch Bluetooth on for the Pi first"), k("The Pi's answer could not be read"),
        k("Code made. Give it to the Pi (slot17.txt, or the setup), start it, then tap Set up."),
        k("That isn't the code: check it for a typing error"), k("Open Slot17 to choose the Pi"),
        k("Choose the Pi in the list iOS shows…"), k("Set up: connecting to the Pi"), k("This phone is connected"),
        k("Removed from this phone"), k("Not set up on this phone"), k("Set up, switched off on this phone"),
        k("Connected, last frame {0} s ago"), k("Connected"), k("Waiting for the Pi to be in range"),
        k("The Pi has another key: give it this phone's pairing code, then Set up again"),
        k("A different Pi answered: set it up again"), k("Bluetooth is off on this phone"), k("Not connected"),
        k("Bluetooth is not available on this Pi"), k("Bluetooth is switched off on the Pi"),
        k("The Pi has not reported its Bluetooth yet"), k("Off"), k("A phone is connected"), k("On, waiting for a phone"),
        k("Starting"), k("Not available: {why}"), k("Problem: {why}"), k("no Bluetooth adapter"), k("unknown"),
    ]

    private static let support = [
        k("The Pi needs software {v} for this"), k("The Pi has not reported yet: connect over Bluetooth, or set up a server"),
        k("The Pi needs software 1.12 to send a package to the team itself"),
        k("Support packages go through a server, and none is set up. On the Pi: python3 ~/Slot17/p0/support.py"),
        k("Preparing…"), k("Asking the Slot17 team's inbox for a code…"), k("Not sent: {why}. This phone needs internet for it."),
        k("Code {code}. Sending this phone's files…"), k("the Slot17 team's inbox no longer has it"), k("Taking it back…"),
        k("Deleted from the Slot17 team's inbox"), k("It did not work: {why}"),
        k("Sent. Your code is {code}: give it to the Slot17 team. They delete it after 30 days."), k("Ready: {what}"),
        k("Sent without this phone's files: they did not arrive. Your code is {code}."),
        k("Ready, but without this phone's files: they did not arrive. Make it again to add them."),
        k("Downloading {size}…"), k("Could not download it: {why}"), k("Sending to the Slot17 team…"), k("Deleting…"),
        k("Deleted from your server and from the Slot17 team's inbox"), k("Deleted from your server"),
        k("Deleted from your server. The Slot17 team's inbox did not answer; their copy goes after its 30 days."),
        k("the server refused it (one older than 1.12 sends at most 50 MB: choose Slot17 team when you make the package)"),
        k("the Slot17 team's inbox did not answer; try again later"), k("the Slot17 team's inbox refused it"),
        k("it is over 10 GB"), k("too many packages today; try again tomorrow"),
        k("the Slot17 team's inbox is full; try again later"), k("the code's token is not right"), k("A package is already being made"),
        k("The Pi is making the package…"), k("The Slot17 team's inbox is checking it…"),
        k("Uploading {done} of {total}…"), k("Uploading…"), k("Sending to the Slot17 team {done} of {total}…"),
        k("Waiting for the Pi to send it"), k("Arriving…"), k("Arriving: {done} of {total} ({0} %)"),
        k("Arrived; the inbox is checking it"), k("With the Slot17 team, {size}. Deleted on {day}"),
        k("With the Slot17 team, {size}"), k("Did not arrive: {why}"), k("the Pi could not send it"),
    ]

    private static let phone = [
        k("Allowed"), k("Not asked yet"), k("Not allowed: switch it on in iPhone Settings, Notifications, Slot17"),
        k("Not allowed (Settings > Privacy & Security > Location Services)"), k("Restricted on this phone"), k("Allowed, not recording"),
        k("Waiting for a position"), k("Recording, accurate to {0} m"), k("Unknown"),
        k("Showing"), k("Needs iOS 18 or later"), k("Switched off in iPhone Settings › Slot17 › Live Activities"),
        k("Could not start: {why}"), k("Dismissed; starts again when you open the app"),
        k("Ended by iOS; starts again when you open the app"), k("Built-in settings"),
        k("Built-in settings (none on the server)"), k("Server settings unreadable; keeping the current ones"),
        k("Server settings refused: {why}"), k("Server, version {v}"), k("Saved copy of server version {v}"),
        // Notifications: the app posts these itself.
        k("Slot17: running normally again"), k("The fault has cleared."), k("Slot17: {fault}"), k("fault"),
        k("Detector degraded"), k("Detector stopped"), k("Very little signal"),
        k("If you receive nothing, check the antenna. A quiet place can look the same."),
        k("It starts again only when the Pi next powers up."), k("See the Pi screen in the app for details."),
        k("Slot17: update available"), k("New: {what}. See Settings, About."), k("app {v}"), k("Pi software {v}"),
        k("app {v} and Pi software {other}"),
    ]

    private static let faults = [
        k("supply undervoltage"), k("CPU frequency capped"), k("thermal throttling"), k("soft temperature limit reached"),
        k("status file errors"), k("dropped samples"), k("overflow windows"), k("callback errors"), k("window errors"),
        k("event errors"), k("confirmation errors"), k("telemetry errors"), k("heartbeat errors"),
        k("recording events dropped"), k("recording data errors"), k("recording event errors"), k("recorder stopped"),
        k("receiver input very low - antenna connection unverified"),
        k("share of the time analysed on this slower computer, percent"),
        k("up to date when last checked"), k("as installed by hand"), k("{v}, up to date when last checked"),
        k("{v}, updated at this start"), k("{v}; an update installs at the next start"),
        k("{v}; an update failed its checks: {why}"), k("{v}; an update failed its checks"),
        k("{v}; update problem: {why}"), k("{v}; update problem"),
    ]

    private static let checks = [
        k("Private link"), k("Not added"), k("Added"), k("None: Bluetooth only"), k("Server"), k("Pi"), k("Detector"), k("Receiver"),
        k("Sound"), k("On"), k("Sound with the phone locked"), k("Armed"), k("Not armed yet"), k("Notifications"),
        k("Not reachable; Bluetooth instead"), k("Not set up; Bluetooth instead"), k("Over Bluetooth"), k("Not reachable"),
        k("Not set up"), k("Link refused"), k("Never heard"), k("Checking"), k("Silent {0} s ago"), k("Silent {0} min ago"),
        k("Silent {0} h ago"), k("Running"), k("Degraded"), k("Not responding"), k("Stopped by itself"), k("Stopped"), k("Closed"),
        k("Hears nothing"), k("No fault"), k("Not checked yet"), k("Settings, Sound."),
        k("Settings, Add your private link. You get it from /server create in the Slot17 Discord, or from your own server's setup. Without a server: Settings, Bluetooth to the Pi, Without a server."),
        k("Open the app once before you drive, then lock the phone. iOS doesn't let an app start sound from the background."),
        k("Only needed for fault messages from the app: iPhone Settings, Slot17, Notifications."),
        k("Check that this phone is online. With your own server: is it running, and is port 5732 open in its firewall?"),
        k("Is the Pi powered? With a server: is it on your phone's hotspot, and do its server address and key match your server? Over Bluetooth: is it nearby, with Bluetooth on?"),
        k("If it was stopped, it starts again at the next power-up. If it has a fault, the Pi's own check below says which."),
        k("Check the receiver's USB cable and the antenna cable. Unplugging the receiver for a moment can help when it hangs."),
        k("See the Pi's own check below."),
        k("It checks itself about a minute and a half after it starts (Pi software 1.3.1 and later)."),
        // The parts of the Pi's own check; what it says about them comes from the Pi.
        k("Bias-T"), k("Bluetooth"), k("Calibration"), k("Clock"), k("Detector service"), k("Display server"), k("Internet"),
        k("Power"), k("Pushover"), k("Python"), k("RTL-SDR driver"), k("SDRplay API"), k("Server answers"), k("Server service"),
        k("Signed updates"), k("Speed"), k("Start-up checks"), k("Starts at power-up"), k("Storage"), k("Television driver"),
        k("USB ports"), k("USB power"),
    ]

    /// What the Pi answers to a note or a command.
    private static let answers = [
        k("Saved with recording ({state})"), k("Saved; no recording (too old, or another was just taken)"),
        k("Saved; no recording (recording is off)"), k("Saved; no recording (the storage is nearly full)"),
        k("Saved; no recording (the recorder was busy)"), k("Saved; the detector stopped before the recording ended"),
        k("Saved; the recording was overwritten"), k("The detector could not read it"),
        k("Not enough room on the Pi's card for this package (about {0} GB): choose part of the drive in minutes, or leave the recordings out"),
        k("No display server on this Pi"), k("No display server on this Pi: make one over SSH with python3 ~/Slot17/p0/support.py"),
        k("No display server on this Pi: get the log over Bluetooth on the Pi screen"),
        k("Unknown package choice"), k("The code for the Slot17 team is not right"), k("Support packages need Pi software 1.5.0"),
        k("Bluetooth on"), k("Bluetooth off"), k("Bluetooth name: {name}"), k("Unknown Bluetooth request"),
        k("The Pi refused (rc={0}): {why}"), k("Not something the Pi does over Bluetooth"),
        k("The key only comes through the server"), k("The note is too long"), k("not available"), k("Not sent: {why}"),
    ]
}
