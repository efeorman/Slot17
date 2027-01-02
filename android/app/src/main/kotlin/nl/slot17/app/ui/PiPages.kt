package nl.slot17.app.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import nl.slot17.app.AppModel
import nl.slot17.app.DataRoute
import nl.slot17.app.Tab
import nl.slot17.app.ago
import nl.slot17.app.clock
import nl.slot17.app.num
import nl.slot17.app.show
import nl.slot17.app.span
import nl.slot17.core.Fmt
import nl.slot17.core.Format
import nl.slot17.core.Level
import nl.slot17.core.SetupCheck
import nl.slot17.core.Sighting
import nl.slot17.core.SignalWords
import nl.slot17.core.tr

class Check(val name: String, val level: Level, val value: String, val icon: String = iconOf(level), val fix: String = "")

/** The way from this phone to the receiver. */
fun chainChecks(m: AppModel): List<Check> {
    val f = faultOf(m)
    val lost = f != null && !f.alive
    val stopped = f?.id == "stopped"
    val unknown = tr("Unknown")
    fun wait(name: String) = Check(name, Level.IDLE, unknown, "wait")
    return buildList {
        val connected = m.live || m.route != DataRoute.NONE
        add(if (!m.linked) Check(tr("Connection"), Level.IDLE, tr("Not set up")) else if (!connected) Check(tr("Connection"), Level.BAD, tr("No answer"))
            else Check(tr("Connection"), Level.OK, m.routeName()))
        if (m.hasLink && !m.demo) m.chain.firstOrNull { it.id == "server" }?.let {
            add(if (it.level == Level.OK) Check(tr("Server"), Level.OK, tr("Connected"))
                else Check(tr("Server"), if (m.route == DataRoute.BLUETOOTH) Level.WARN else Level.BAD, tr("No answer"), fix = show(SetupCheck.fixFor("server"))))
        }
        add(if (f?.id == "off") Check(tr("Pi"), Level.IDLE, tr("Switched off")) else if (!connected) wait(tr("Pi")).let { Check(it.name, it.level, it.value, it.icon, show(SetupCheck.fixFor("pi"))) }
            else if (m.weakPower) Check(tr("Pi"), Level.WARN, tr("Too little power")) else Check(tr("Pi"), Level.OK, tr("Connected")))
        val detector = m.carStateNow?.detector
        add(if (stopped) Check(tr("Detector"), Level.BAD, tr("Stopped"), fix = show(SetupCheck.fixFor("detector")))
            else if (f?.id == "stale") Check(tr("Detector"), Level.BAD, tr("Not responding"))
            else if (lost && detector?.state != "starting") wait(tr("Detector"))
            else if (detector?.state == "starting") Check(tr("Detector"), Level.IDLE, tr("Starting"), "wait")
            else if (f?.id == "degraded") Check(tr("Detector"), Level.WARN, tr("Has a problem"), fix = f.text)
            else Check(tr("Detector"), Level.OK, tr("Running")))
        add(if (lost) wait(tr("Receiver")) else if (f?.id == "low") Check(tr("Receiver"), Level.WARN, tr("Very little signal"), fix = show(SetupCheck.fixFor("receiver")))
            else Check(tr("Receiver"), Level.OK, tr("No fault")))
    }
}

fun allChecks(m: AppModel): List<Check> = chainChecks(m) + buildList {
    val problem = m.audio.problem
    add(if (!m.settings.sound) Check(tr("Sound"), Level.WARN, tr("Off")) else if (problem != null) Check(tr("Sound"), Level.WARN, tr("Sound cannot play"), fix = show(problem))
        else Check(tr("Sound"), Level.OK, outputName(m)))
    add(if (m.asleep) Check(tr("Listening in the background"), Level.WARN, tr("Asleep")) else if (m.serviceRunning) Check(tr("Listening in the background"), Level.OK, tr("Running"))
        else Check(tr("Listening in the background"), Level.WARN, tr("Stopped")))
    add(if (m.noticeShown) Check(tr("Ongoing notification"), Level.OK, tr("Shown")) else if (m.noticePermission == "Allowed" && m.liveNoticeAllowed) Check(tr("Ongoing notification"), Level.IDLE, tr("Allowed"))
        else Check(tr("Ongoing notification"), Level.WARN, tr("Not allowed")))
    add(if (m.ignoringBatteryOptimisation) Check(tr("Battery"), Level.OK, tr("Not restricted")) else Check(tr("Battery"), Level.WARN, tr("Restricted")))
}

/** The ongoing notice stands in Android's list now. */
val AppModel.noticeShown: Boolean get() = serviceRunning && noticePermission == "Allowed" && liveNoticeAllowed && notices.liveShown

/** Everything that needs attention, each with its one repair button. */
fun issues(m: AppModel): List<Fault> = buildList {
    faultOf(m)?.let(::add)
    if (!m.demo && m.hasLink && m.route == DataRoute.BLUETOOTH && m.chain.firstOrNull { it.id == "server" }?.level != Level.OK)
        add(Fault(Level.WARN, "server", tr("The server does not answer"), tr("Bluetooth keeps the app live. Logs and drive data wait until it is back."), button = tr("Connection")) { it.go(Tab.PI, "conn") })
    val problem = m.audio.problem
    if (!m.settings.sound) add(Fault(Level.WARN, "spkOff", tr("Sound off"), tr("The Pi is listening, but this phone stays silent."), button = tr("Turn sound on")) { m.updateSettings { it.copy(sound = true) } })
    else if (problem != null && !m.asleep) add(Fault(Level.WARN, "warn", tr("Sound cannot play"), tr("Reason: {reason}. Signals stay visible, without a sound.", "reason" to show(problem)),
        button = tr("Sounds")) { it.go(Tab.SETTINGS, "sounds") })
    if (m.noticePermission != "Allowed") add(Fault(Level.WARN, "bell", tr("Notifications are not allowed"), tr("Android cannot show that Slot17 listens, and faults stay unseen."),
        button = tr("Notifications and faults")) { it.go(Tab.SETTINGS, "notif") })
    if (!m.ignoringBatteryOptimisation) add(Fault(Level.WARN, "warn", tr("Android may stop Slot17"), tr("Battery use is restricted, so listening can end when the screen goes off."),
        button = tr("Screen and battery")) { it.go(Tab.SETTINGS, "screen") })
    // The Pi's own check: its first problem, else its first warning; the rest are a tap away.
    SetupCheck.first(m.carRows)?.let { row -> add(Fault(row.level, iconOf(row.level), show(row.name), show(row.text), button = tr("See all checks")) { it.push("checks") }) }
}

@Composable
fun Issue(f: Fault) {
    val nav = LocalNav.current
    Notice(f.level, f.icon, f.title, f.text, f.small, f.button, f.busy, Modifier.padding(bottom = 16.dp)) { f.tap(nav) }
}

/** Why a command to the Pi cannot be given now, in the reader's language. */
fun needPi(m: AppModel, feature: String): String = m.unavailable(feature)?.let { show(it) } ?: ""

@Composable
fun PiPage(route: Route) {
    val m = LocalModel.current
    val nav = LocalNav.current
    Page(tr("Pi"), route, root = true) {
        val found = issues(m)
        for (f in found) Issue(f)
        Group {
            if (found.isEmpty()) nav(tr("All is well"), sub = tr("See all checks"), icon = "ok", tone = Level.OK) { nav.push("checks") }
            else nav(tr("See all checks")) { nav.push("checks") }
        }
        if (faultOf(m)?.id == "lost") Group(tr("What to try, in this order")) {
            fact(tr("1. Switch the ignition on."), ""); fact(tr("2. Wait a minute: the Pi needs that to start."), ""); fact(tr("3. Stay within a few metres, with Bluetooth on."), "")
        }
        val wait = m.sightings.firstOrNull { it.isRecordingRequest || it.phase == Sighting.Phase.SAVED }?.let { 10 - (m.nowMs - it.seenAtMs) / 1000 }?.takeIf { it in 1..10 }
        val noMark = needPi(m, "mark")
        Group(tr("Tools")) {
            nav(tr("Connection"), if (m.route == DataRoute.NONE) tr("No answer") else m.routeName(), icon = if (m.route == DataRoute.SERVER) "link" else "bt") { nav.push("conn") }
            nav(tr("Health"), when (faultOf(m)?.id) { null -> tr("OK"); "power" -> tr("Too little power"); "low" -> tr("Very little signal"); "degraded" -> tr("Has a problem"); else -> tr("Unknown") },
                icon = "chip") { nav.push("health") }
            nav(tr("Logs"), icon = "doc") { nav.push("logs") }
            nav(tr("Get help"), if (m.support.sending) tr("Sending…") else "", icon = "help") { nav.push("help") }
        }
        val noSwitch = m.recordingUnavailable
        Group(tr("Recording"), footer = tr("Matches, notes and faults are always saved. The detector keeps running when you change this.")) {
            switch(tr("Save recordings on the Pi"), m.recordingShown,
                noSwitch?.let { show(it) } ?: if (m.recordingWanted != null) tr("Waiting for the Pi, up to one day") else tr("Only needed to study signals or find a fault"),
                enabled = noSwitch == null && !m.recordingAction.busy) { m.setRecording(it) }
            act(tr("Save a recording now"), noMark.ifEmpty { if (m.recordingIsOff) tr("Recording is off") else if (wait != null) tr("One per 10 s. Ready in {n} s.", "n" to wait) else tr("3 seconds before and after now") }, "rec",
                enabled = noMark.isEmpty() && !m.recordingIsOff && wait == null) {
                m.mark(Sighting.Label.UNKNOWN, "saved from the Pi screen", recording = true)
                nav.say(tr("Recording requested. It is listed under History, What I saw."))
            }
        }
        ActionLine(m.recordingAction)
        val noStop = if (m.demo) needPi(m, "stop") else if (m.piState == null) tr("The Pi is not sending data") else ""
        val noOff = needPi(m, "poweroff")
        // Above the buttons: below them the tab bar covers it.
        ActionLine(m.stopAction)
        ActionLine(m.powerOff)
        Buttons(listOf(noStop, noOff).firstOrNull { it.isNotEmpty() } ?: tr("There is no Start button: the detector starts when the Pi gets power.")) {
            Btn(tr("Stop the detector"), kind = Kind.DANGER, icon = "stop", enabled = noStop.isEmpty() && !m.stopAction.busy) {
                nav.ask(tr("Stop the detector?"), tr("The Pi stops listening, and after this the app cannot reach the Pi.") + "\n\n" + tr("It cannot be started from this phone: it starts again when the ignition goes off and on."),
                    DialogButton(tr("Cancel")), DialogButton(tr("Stop the detector"), danger = true) { m.requestStop() })
            }
            Btn(tr("Power off the Pi"), kind = Kind.DANGER, icon = "power", enabled = noOff.isEmpty() && !m.powerOff.busy) {
                nav.ask(tr("Power off the Pi?"), tr("The Pi shuts down safely. The connection is lost a few seconds later.") + "\n\n" + tr("It comes back only when the ignition goes off and on again. It cannot be switched on from the phone."),
                    DialogButton(tr("Cancel")), DialogButton(tr("Power off"), danger = true) { m.requestPowerOff() })
            }
        }
    }
}

@Composable
fun ChecksPage(route: Route) {
    val m = LocalModel.current
    Page(tr("All checks"), route) {
        Group(tr("This phone and the way to the Pi")) { for (c in allChecks(m)) check(c.level, c.name, c.value, if (c.level == Level.OK) "" else c.fix, c.icon) }
        val doctor = m.piState?.doctor
        Group(tr("The Pi’s own check"), footer = doctor?.let { tr("Checked {x}.", "x" to ago(it.age)) } ?: "") {
            for (row in m.carRows) check(row.level, show(row.name), "", show(row.text), if (row.level == Level.IDLE) "wait" else iconOf(row.level))
        }
        val why = needPi(m, "doctor")
        Buttons(why) { Btn(if (m.doctorAction.busy) tr("Checking…") else tr("Check again"), icon = "upd", enabled = why.isEmpty() && !m.doctorAction.busy) { m.requestDoctor() } }
        ActionLine(m.doctorAction)
    }
}

@Composable
fun ConnectionPage(route: Route) {
    val m = LocalModel.current
    val nav = LocalNav.current
    val link = (m.piState ?: m.lastMessage?.state)?.link
    Page(tr("Connection"), route, info = {
        Words(tr("Bluetooth goes straight from the Pi to this phone, also without internet. A private link goes through your server."),
            tr("With both, the app takes whichever answers first. If the server fails but Bluetooth works, the app simply stays live."), head = tr("Two ways to reach the Pi"))
    }) {
        Group(tr("In use now")) {
            fact(tr("Phone to Pi"), m.routeName(), if (m.route == DataRoute.NONE) m.lastContact() else "")
            if (link != null) fact(tr("Pi to the internet"), show(link.viaText))
        }
        Group(tr("Routes")) {
            val (level, text) = bluetoothState(m)
            nav(tr("Bluetooth"), text, icon = "bt", tone = level.takeIf { it == Level.BAD }) { nav.push("btdev") }
            nav(tr("Private link"), if (!m.hasLink) tr("Not set up") else if (m.demo) tr("Not in the demo") else if (m.chain.firstOrNull()?.level == Level.OK) tr("Answers") else tr("No answer"), icon = "link") { nav.push("link") }
        }
        Group { nav(tr("Network details"), m.phoneRoundTripMS?.let { "${Fmt.fixed(it, 0)} ms" } ?: "") { nav.push("net") } }
    }
}

fun bluetoothState(m: AppModel): Pair<Level, String> {
    val bt = m.bluetooth
    return when {
        !bt.paired -> Level.IDLE to tr("Not paired")
        !bt.phone.use -> Level.IDLE to tr("Not used here")
        bt.overBluetooth -> Level.OK to tr("Connected")
        bt.onCar?.on == false -> Level.IDLE to tr("Off on the Pi")
        else -> Level.BAD to tr("Out of reach")
    }
}

@Composable
fun NetworkPage(route: Route) {
    val m = LocalModel.current
    val link = m.piState?.link ?: m.lastMessage?.state?.link
    Page(tr("Network details"), route, intro = if (m.live) tr("Counted since the app was opened.") else tr("From the last contact. Nothing here is live."), info = {
        Words(tr("With Bluetooth and a private link the app counts which route delivers a reading first."), tr("More figures of the modem are in the Pi’s log."), head = tr("About these figures"))
    }) {
        Group(tr("Routes")) {
            fact(tr("Phone to Pi"), m.routeName())
            fact(tr("Phone to server"), if (!m.hasLink) tr("No private link") else m.phoneRoundTripMS?.let { tr("{n} ms there and back", "n" to Fmt.fixed(it, 0)) } ?: tr("No answer"))
            fact(tr("Pi to server"), link?.let { show(it.viaText) } ?: tr("Unknown"))
        }
        val s = m.bluetooth.stats
        Group(tr("Which route was first")) {
            if (s.bluetoothFirst + s.serverFirst + s.bluetoothOnly == 0) fact(tr("Comparison"), tr("Needs both routes and a match")) else {
                fact(tr("Bluetooth first"), "${s.bluetoothFirst}"); fact(tr("Server first"), "${s.serverFirst}"); fact(tr("Bluetooth only"), "${s.bluetoothOnly}")
                s.medianLead?.let { fact(tr("Typical lead of Bluetooth"), num(it, 2) + " s") }
            }
        }
        if (link != null) Group(tr("The Pi’s internet")) {
            link.medianMS?.let { fact(tr("Uploads, typical"), Fmt.fixed(it, 0) + " ms") }
            link.slowestMS?.let { fact(tr("Uploads, slowest"), Fmt.fixed(it, 0) + " ms") }
            link.failed?.let { f -> fact(tr("Failed uploads"), Fmt.fixed(f, 0) + (link.pushes?.let { " / " + Fmt.fixed(it, 0) } ?: "")) }
            link.wifiDBm?.let { fact(tr("Wi-Fi"), Fmt.fixed(it, 0) + " dBm, " + show(SignalWords.wifi(it))) }
            link.stick?.let { st ->
                st.provider?.let { fact(tr("4G network"), it) }
                st.roaming?.let { fact(tr("Roaming"), if (it) tr("Yes") else tr("No")) }
                st.rsrp?.let { fact(tr("Received power"), Fmt.fixed(it, 0) + " dBm, " + show(SignalWords.rsrp(it))) }
            }
        }
    }
}

@Composable
fun HealthPage(route: Route) {
    val m = LocalModel.current
    val nav = LocalNav.current
    val state = m.carStateNow
    val f = faultOf(m)
    val intro = if (state == null) "" else if (m.live) state.pi?.sessionSeconds?.let { tr("Listening for about {x} on this drive.", "x" to span(it)) } ?: "" else tr("From the last contact. Nothing here is live.") + " " + m.lastContact()
    Page(tr("Health"), route, intro = intro, info = {
        Words(tr("The peak level cannot tell you whether the antenna is connected, and a low noise floor alone does not prove a loose antenna."),
            tr("“Listening for” is estimated from the pieces analysed. Load is the Pi’s 1-minute load average."), head = tr("Reading these figures"))
        Words(tr("An older Pi sends fewer figures: what it does not send is left out here."), head = tr("Older Pi software"))
    }) {
        if (f != null && f.id in setOf("power", "low", "degraded", "stopped", "stale")) Notice(f.level, f.icon, f.title, when (f.id) {
            "power" -> tr("When parked, check the charger and its cable.")
            "low" -> if (m.usualQuietLimit) tr("Almost nothing heard for 10 minutes. When parked, check the antenna and its cable.") else f.text
            else -> f.text
        }, modifier = Modifier.padding(bottom = 16.dp))
        m.piUpdate?.let { Notice(Level.IDLE, "upd", tr("Pi software {version} is available", "version" to it),
            tr("Run the installer again to update the Pi. Signed updates from your own server install by themselves."), modifier = Modifier.padding(bottom = 16.dp)) }
        if (state == null) { Words(tr("No data from the Pi yet.")); return@Page }
        val d = state.detector
        val pi = state.pi
        Group(tr("Faults")) {
            fact(tr("Now"), d.reasons?.filter { it.isNotEmpty() }?.takeIf { it.isNotEmpty() }?.joinToString(", ") { show(it) } ?: tr("None"))
            fact(tr("Detector"), when (d.state) { "running" -> tr("Running"); "degraded" -> tr("Has a problem"); "starting" -> tr("Starting"); "stale" -> tr("Not responding"); "stopped" -> tr("Stopped"); else -> d.state })
        }
        Group(tr("This drive")) {
            pi?.sessionSeconds?.let { fact(tr("Listening for"), tr("about {x}", "x" to span(it))) }
            d.windows?.let { fact(tr("Pieces analysed"), "$it") }
            d.hits?.let { fact(tr("Possible signals"), "$it") }
            d.unchecked?.let { fact(tr("Not checked"), "$it") }
            d.partial?.let { fact(tr("Partly checked"), "$it") }
            pi?.droppedSamples?.let { fact(tr("Dropped samples"), Fmt.fixed(it, 0)) }
        }
        Group(tr("Receiver")) {
            d.inputPeak?.let { fact(tr("Peak level"), tr("{n} counts", "n" to Fmt.fixed(it, 0))) }
            d.floorDB?.let { floor ->
                val quiet = m.style.floorQuiet
                fact(tr("Noise floor"), num(floor, 1) + " dB", if (quiet == null) "" else tr("{n} dB above the receiver alone", "n" to num(maxOf(0.0, floor - quiet), 1)))
            }
            m.interferencePercent?.let { fact(tr("Interference, last minute"), Fmt.fixed(it, 0) + " %") }
        }
        if (pi != null) Group(tr("The Pi")) {
            pi.temperature?.let { fact(tr("Temperature"), num(it, 1) + " °C") }
            pi.load?.let { fact(tr("Load, 1 min average"), num(it, 2)) }
            pi.diskFreeGB?.let { fact(tr("Free disk"), num(it, 1) + " GB") }
            pi.memFreeMB?.let { fact(tr("Free memory"), Fmt.fixed(it, 0) + " MB") }
            pi.uptime?.let { fact(tr("Switched on for"), span(it)) }
            fact(tr("Power supply"), if (m.weakPower) tr("Too weak") else tr("No fault"))
        }
        Group(tr("Software")) {
            fact(tr("Pi software"), state.software ?: tr("Unknown"))
            state.update?.takeIf { it.state != "off" }?.let { fact(tr("Update state"), show(Format.software(it))) }
        }
        Group { nav(tr("All checks")) { nav.push("checks") } }
    }
}

/** While a page with the log or the figures is open, the model keeps them up to date. */
@Composable
fun NeedsDetails() {
    val m = LocalModel.current
    DisposableEffect(m) { m.wantsDetails = true; onDispose { m.wantsDetails = false } }
}

@Composable
fun LogsPage(route: Route) {
    val m = LocalModel.current
    val nav = LocalNav.current
    NeedsDetails()
    androidx.compose.runtime.LaunchedEffect(Unit) { m.refreshServerLogs() }
    Page(tr("Logs"), route, info = {
        Words(tr("Alerts are under History, Sounds. With a private link, alerts, notes and any recorded places go to your server automatically after a drive."), head = tr("Where things are"))
        Words(tr("App start and version, connection changes, sound output and problems, each alert with its sound or the reason for silence, notes, commands to the Pi and their answers. The log is in English, so whoever helps you can read it."),
            head = tr("What the phone log holds"))
    }) {
        Group(tr("Right now")) {
            fact(tr("Phone"), if (m.route == DataRoute.NONE) tr("No connection to the Pi") else tr("Connected over {route}", "route" to m.routeName()))
            fact(tr("Last reading"), m.alerts.firstOrNull()?.let { ago((m.nowMs - it.atMs) / 1000.0) } ?: tr("None"))
        }
        val noServer = if (m.demo) tr("Not in the demo") else if (!m.hasLink) tr("Needs a private link") else ""
        Group(tr("This phone")) {
            nav(tr("Diagnostics"), icon = "chip") { nav.push("diag") }
            nav(tr("Recent events"), "${minOf(80, m.logLines.size)}", icon = "doc") { nav.push("logfile", "recent") }
            act(tr("Send the app log"), noServer.ifEmpty { show(m.logUpload.text) }, "share", enabled = noServer.isEmpty() && !m.logUpload.busy) { m.uploadAppLog() }
            act(tr("Send drive data"), noServer.ifEmpty { m.driveUpload.text.let { if (it.isEmpty()) tr("Alerts, notes and places") else show(it) } }, "share", enabled = noServer.isEmpty() && !m.driveUpload.busy) { m.uploadDriveData() }
        }
        val noLogs = needPi(m, "logs")
        Group(tr("The Pi")) {
            act(if (m.phonePiLogs.isEmpty()) tr("Collect the Pi’s logs") else tr("Collect again"),
                noLogs.ifEmpty { m.piLogs.text.let { if (it.isEmpty()) (if (m.bluetooth.canReceiveFiles) tr("Over Bluetooth, to this phone") else tr("To your server")) else show(it) } },
                "upd", enabled = noLogs.isEmpty() && !m.piLogs.busy) { m.requestPiLogs() }
            for (log in m.phonePiLogs) nav(tr("From the Pi, over Bluetooth"), nl.slot17.app.bytes(log.size) + " · " + ago((m.nowMs - log.atMs) / 1000.0), icon = "doc") { nav.push("logfile", "phone:" + log.name) }
        }
        Group(tr("Your server"), footer = if (noServer.isEmpty()) show(m.serverLogsNote) else "") {
            if (m.demo) note(noServer) else if (!m.hasLink) fact(tr("No server"), tr("Add a private link")) else {
                act(tr("Refresh the list"), icon = "upd") { m.refreshServerLogs() }
                for (e in m.serverLogs) nav(e.name, nl.slot17.app.bytes(e.size.toLong()) + " · " + ago(e.ageSeconds), icon = "doc") { nav.push("logfile", "server:" + e.name) }
            }
        }
        Buttons { Btn(tr("Clear the phone log"), kind = Kind.DANGER) {
            nav.ask(tr("Clear the phone log?"), tr("The log is removed from this phone. Copies already sent to your server or the team stay there."), DialogButton(tr("Cancel")),
                DialogButton(tr("Clear"), danger = true) { m.clearLocalLog(); nav.say(tr("Phone log cleared.")) })
        } }
    }
}
