package nl.slot17.app.ui

import nl.slot17.app.AppModel
import nl.slot17.app.DataRoute
import nl.slot17.app.Tab
import nl.slot17.app.ago
import nl.slot17.app.clock
import nl.slot17.app.levelWord
import nl.slot17.app.show
import nl.slot17.app.silentReason
import nl.slot17.app.span
import nl.slot17.core.Aircraft
import nl.slot17.core.AlertRecord
import nl.slot17.core.Level
import nl.slot17.core.MeterRow
import nl.slot17.core.SetupCheck
import nl.slot17.core.Sighting
import nl.slot17.core.SoundKind
import nl.slot17.core.StandbySound
import nl.slot17.core.tr

/** What stands in the way of listening, or makes it less good, with the one thing to do about it. */
class Fault(val level: Level, val icon: String, val title: String, val text: String, val small: String = "",
            val button: String = "", val busy: Boolean = false,
            /** Still listening: the readings stay, with this beside them. */
            val alive: Boolean = false, val waiting: Boolean = false, val id: String = "", val tap: (Nav) -> Unit = {})

val AppModel.linked: Boolean get() = demo || hasLink || bluetooth.paired

fun AppModel.routeName(): String = when (route) {
    DataRoute.BLUETOOTH -> tr("Bluetooth")
    DataRoute.SERVER -> tr("Private link")
    DataRoute.DEMO -> tr("Demo")
    DataRoute.NONE -> tr("None")
}

/** The clock time of the last word from the Pi, or an empty text before the first. */
fun AppModel.lastContact(): String = carStateAge?.takeIf { it.isFinite() }?.let { tr("Last contact {t}.", "t" to clock(nowMs - (it * 1000).toLong(), true)) } ?: ""

val AppModel.reasons: List<String> get() = piState?.detector?.reasons ?: emptyList()
val AppModel.weakPower: Boolean get() = reasons.any { "undervoltage" in it }

/** The phone is not live on the Pi's detector. */
val AppModel.live: Boolean get() = demo || headline.level == Level.OK || headline.level == Level.WARN

/** What the app knows for certain goes before a power off that was asked for. */
private val OTHER_REASONS = setOf("Detector starting", "Detector stopped by itself", "Detector not responding", "Link not accepted", "Not set up")

fun faultOf(m: AppModel): Fault? {
    val h = m.headline
    if (m.asleep) return Fault(Level.WARN, "wait", tr("The app fell asleep"), tr("It closed itself after parking. Open it again to continue listening."),
        button = tr("Open the app again"), busy = m.reconnecting, id = "asleep") { m.reconnect() }
    if (m.live) return when {
        m.demo -> null
        m.weakPower -> Fault(Level.WARN, "bolt", tr("Power supply too weak"), tr("The Pi reports too little power. It may miss signals or switch off."),
            tr("Listening, but signals may be missed."), tr("What to check"), alive = true, id = "power") { it.go(Tab.PI, "health") }
        m.receiverQuiet || m.reasons.any { "receiver input very low" in it } -> Fault(Level.WARN, "warn", tr("Very little signal"),
            if (m.usualQuietLimit) tr("The receiver has heard almost nothing for 10 minutes. When parked, check the antenna and its cable.") else show(SetupCheck.fixFor("receiver")),
            tr("Listening, but signals may be missed."), tr("What to check"), alive = true, id = "low") { it.go(Tab.PI, "health") }
        h.level == Level.WARN -> Fault(Level.WARN, "warn", tr("The Pi has a problem"), m.reasons.joinToString(", ") { show(it) }.ifEmpty { show(h.detail) },
            tr("Listening, but signals may be missed."), tr("What to check"), alive = true, id = "degraded") { it.go(Tab.PI, "health") }
        else -> null
    }
    if (m.powerOff.level == Level.OK && m.powerOff.text.isNotEmpty() && h.title !in OTHER_REASONS) return Fault(Level.BAD, "power",
        tr("The Pi is switched off"), tr("Waiting for the ignition to go off and on. The Pi cannot be switched on from the phone."), m.lastContact(), id = "off")
    fun wait(title: String, text: String, small: String = "") = Fault(Level.IDLE, "wait", title, text, small, waiting = true, id = "wait")
    val reconnect = { _: Nav -> m.reconnect() }
    val button = if (m.reconnecting) tr("Reconnecting…") else tr("Reconnect")
    return when (h.title) {
        "Not set up" -> null
        "Link not accepted" -> Fault(Level.BAD, "link", tr("Link not accepted"), tr("The server does not know this key. Check your private link."),
            button = tr("Private link"), waiting = true, id = "link") { it.go(Tab.PI, "link") }
        "Waiting for the Pi" -> if (!m.bluetooth.phone.use) Fault(Level.IDLE, "wait", tr("Waiting for the Pi"), tr("Bluetooth is off on this phone"),
            button = tr("Connection"), waiting = true, id = "wait") { it.go(Tab.PI, "conn") }
        else wait(tr("Waiting for the Pi"), tr("It connects over Bluetooth by itself once the Pi is on and nearby."),
            tr("Nothing is shown as live until the Pi reports."))
        "Waiting for the car" -> wait(tr("Waiting for the Pi"), tr("The server answers, but it has heard nothing from the Pi yet."),
            tr("Nothing is shown as live until the Pi reports."))
        "Checking timing" -> wait(tr("Checking timing"), tr("Waiting for a fresh timing sample, so that old signals are not shown as new."), tr("This takes a few seconds."))
        "Detector starting" -> wait(tr("Detector starting"), tr("Waiting for the first analysis."), tr("This takes up to a minute after the Pi gets power."))
        "Connecting…", "Starting…" -> wait(tr("Connecting…"), tr("Looking for the server."))
        "Detector not responding" -> Fault(Level.BAD, "warn", tr("Detector not responding"),
            tr("Its heartbeat has not changed for {x}. Nothing here is live.", "x" to span(m.carStateNow?.detector?.heartbeatUnchanged ?: 0.0)),
            tr("If it stays like this, switch the ignition off and on when parked."), tr("Health"), id = "stale") { it.go(Tab.PI, "health") }
        "Detector stopped by itself" -> Fault(Level.BAD, "stop", tr("Detector stopped by itself"),
            tr("Reason: {reason}. It starts again when the Pi next gets power.", "reason" to show(m.carStateNow?.detector?.reasons?.firstOrNull { it.isNotEmpty() } ?: "")),
            m.lastContact(), id = "stopped")
        "Detector stopped" -> Fault(Level.BAD, "stop", tr("Detector stopped"), tr("Listening resumes after you switch the ignition off and on."), m.lastContact(), id = "stopped")
        else -> {
            val last = m.alerts.firstOrNull()
            Fault(Level.BAD, "lost", tr("Connection lost"), tr("The app gets no data from the Pi. Nothing here is live."),
                last?.let { tr("Last reading before the gap: {ch}, {w}, {t}.", "ch" to "L${it.channel}", "w" to levelWord(it.strength, m.settings), "t" to clock(it.atMs, true)) }
                    ?: m.lastContact(), button, m.reconnecting, id = "lost", tap = reconnect)
        }
    }
}

/** What the sound did for a channel on the screen: the time it sounded, or why it was silent. */
class Outcome(val sounded: Boolean, val text: String, val short: String, val record: AlertRecord? = null)

private val WAITS = listOf("another ", "this channel chimed", "this channel's call tone", "“repeat needed”")

fun outcomeOf(m: AppModel, row: MeterRow): Outcome? {
    if (row.standby) {
        val software = m.carStateNow?.software
        val mode = if (m.demo) m.settings.standbySound else StandbySound.effective(m.settings.standbySound, software)
        return when {
            mode == StandbySound.OFF -> Outcome(false, tr("Silent · {why}", "why" to tr("idle radios are set to silent")), tr("idle radio, silent"))
            !m.settings.sound -> Outcome(false, tr("Silent · {why}", "why" to tr("sound is off")), tr("sound off"))
            else -> null
        }
    }
    val own = m.alerts.asSequence().take(200).filter { it.channel == row.ch && m.nowMs - it.atMs < 120_000 }.toList()
    val newest = own.firstOrNull() ?: return null
    val sounded = own.firstOrNull { it.sound != null }
    if (newest.sound != null || (sounded != null && WAITS.any { newest.reason.startsWith(it) })) {
        val r = newest.takeIf { it.sound != null } ?: sounded!!
        val text = soundedAgo(r.sound, (m.nowMs - r.atMs) / 1000.0)
        return Outcome(true, text, text, r)
    }
    val why = silentReason(newest.reason)
    return Outcome(false, tr("Silent · {why}", "why" to why), why, newest)
}

fun soundedAgo(kind: SoundKind?, seconds: Double): String = when (kind) {
    SoundKind.URGENT -> tr("Beeped {x}", "x" to ago(seconds))
    SoundKind.CALL -> tr("Call tone {x}", "x" to ago(seconds))
    else -> tr("Chimed {x}", "x" to ago(seconds))
}

fun isAir(channel: Int) = Aircraft.isAir(channel)
fun megahertz(channel: Int): Double = 380.0125 + 0.025 * channel

// ---- Notes ----

class NoteKind(val label: Sighting.Label, val icon: String, val short: String, val long: String)

fun noteKinds(): List<NoteKind> = listOf(
    NoteKind(Sighting.Label.POLICE, "shield", tr("Police"), tr("Police")),
    NoteKind(Sighting.Label.AMBULANCE, "cross", tr("Ambulance"), tr("Ambulance")),
    NoteKind(Sighting.Label.FIRE, "flame", tr("Fire"), tr("Fire")),
    NoteKind(Sighting.Label.UNKNOWN, "quest", tr("Other"), tr("Other")),
    NoteKind(Sighting.Label.NOTHING, "none", tr("Nothing"), tr("Saw nothing after the beep")))

fun noteName(s: Sighting): String = when {
    s.isRecordingRequest -> tr("Recording request")
    s.label == Sighting.Label.NOTHING -> tr("Saw nothing")
    else -> noteKinds().first { it.label == s.label }.short
}

fun noteIcon(s: Sighting): String = if (s.isRecordingRequest) "rec" else noteKinds().first { it.label == s.label }.icon

fun noteState(s: Sighting): String = when {
    s.phase == Sighting.Phase.SENDING -> tr("note saved on this phone; the Pi gets it when it is connected")
    s.phase == Sighting.Phase.WAITING_FOR_PI -> tr("sending to the Pi…")
    s.detail.startsWith("Demo only") -> tr("demo, nothing saved")
    s.detail == "Saved on the Pi" -> tr("saved on the Pi")
    s.detail == "Not sent: the private link changed" -> tr("not sent: the private link changed")
    else -> show(s.detail)
}

fun noteLevel(s: Sighting): Level = when (s.phase) {
    Sighting.Phase.SAVED -> Level.OK
    Sighting.Phase.FAILED -> Level.WARN
    else -> Level.IDLE
}
