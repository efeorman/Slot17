package nl.slot17.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import nl.slot17.app.AppModel
import nl.slot17.app.Tab
import nl.slot17.app.clock
import nl.slot17.app.day
import nl.slot17.app.decibel
import nl.slot17.app.levelWord
import nl.slot17.app.num
import nl.slot17.app.show
import nl.slot17.app.silentReason
import nl.slot17.app.soundWord
import nl.slot17.core.AlertRecord
import nl.slot17.core.Sighting
import nl.slot17.core.SoundKind
import nl.slot17.core.tr
import nl.slot17.core.trText

/** "Is it working?": every check in one list. */
fun openStatus(nav: Nav, m: AppModel) = nav.open(tr("Is it working?")) {
    Group { for (c in allChecks(m)) check(c.level, c.name, c.value, icon = c.icon) }
    Buttons { Btn(tr("Open the Pi tab")) { nav.go(Tab.PI) } }
}

/** A channel as it is now, or one alert of the list. */
fun openReading(nav: Nav, m: AppModel, channel: Int, alert: String? = null) = nav.open(
    m.alerts.firstOrNull { it.id == alert }?.let { "L${it.channel} · ${clock(it.atMs, true)}" } ?: "L$channel") { ReadingSheet(m, channel, alert) }

@Composable
private fun ReadingSheet(m: AppModel, channel: Int, alert: String?) {
    val nav = LocalNav.current
    val a = m.alerts.firstOrNull { it.id == alert }
    // An alert of the list shows that alert alone: what the channel does now is another thing.
    val now = if (alert == null) readings(m).firstOrNull { it.row.ch == channel } else null
    if (a == null && now == null) { Words(if (alert == null) tr("No recent signal") else tr("This alert is no longer in the list.")); return }
    val strength = now?.row?.strength ?: a?.strength
    val tone = now?.tone ?: toneOf(strength, m.settings)
    val word = now?.word ?: levelWord(strength, m.settings)
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 24.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Meter(strength, tone, m.settings, Modifier.width(56.dp).height(132.dp))
        Spacer(Modifier.width(20.dp))
        Column {
            T(word, 28, color = toneColour(tone, false), weight = 700)
            T("L$channel", 20, weight = 700)
            T(if (strength == null) decibel(null) else decibel(strength) + " " + tr("above noise"), 16)
            T(now?.ageLong ?: a?.let { day(it.atMs, m.nowMs) + ", " + clock(it.atMs, true) } ?: "", 14, color = pal.t2)
        }
    }
    val sound = when {
        a?.sound != null -> soundWord(a.sound) + " · " + clock(a.atMs, true)
        a != null -> tr("Silent · {why}", "why" to silentReason(a.reason))
        else -> now?.outcome?.text ?: tr("none")
    }
    Group {
        fact(tr("Sound"), sound, icon = if (a?.sound != null || now?.outcome?.sounded == true) "bellF" else "bellOff")
        if (a != null) fact(tr("Level with your settings"), levelWord(a.strength, m.settings) + (a.strength?.let { " · " + decibel(it) } ?: ""))
        fact(tr("Frequency"), num(megahertz(channel), 4) + " MHz")
        if (a != null) { fact(tr("Time"), clock(a.atMs, true)); fact(tr("Age on arrival"), num(a.age, 1) + " s") }
        now?.row?.let { r ->
            fact(tr("Last burst"), now.age)
            if (!r.standby) fact(tr("Bursts in the last minute"), "${r.hits60}")
            if (r.standby || r.radios > 0) fact(tr("Idle radio"), "${maxOf(1, r.radios)}")
            if (r.call || r.frequent) fact(tr("Pattern"), if (r.call) tr("Call") else show(m.style.frequentText))
            val trend = if (r.standby) r.trend else if (r.rising) "rising" else null
            if (trend != null) fact(tr("Trend"), when (trend) { "rising" -> tr("Getting stronger"); "falling" -> tr("Getting weaker"); else -> tr("Steady") })
        }
        if (isAir(channel)) fact(tr("Aircraft channel"), "L190 – L199")
        a?.rule?.let { fact(tr("Recognised by"), when (it) { "weak" -> tr("Training pattern, weak signal"); "coherent" -> tr("Training pattern, joined pulses"); else -> tr("Training pattern") }) }
        a?.place?.let { fact(tr("Place"), it.noteText) }
    }
    Group {
        nav(tr("What the colours mean")) { openColours(nav) }
        nav(tr("Change the levels")) { nav.go(Tab.SETTINGS, "levels") }
    }
    Words(trText(LIMITS))
}

fun openColours(nav: Nav) = nav.open(tr("What the colours mean")) {
    Group {
        fact(tr("Weak"), tr("Grey-blue")); fact(tr("Medium"), tr("Yellow, silent")); fact(tr("Strong"), tr("Red, may chime"))
        fact(tr("Urgent"), tr("Red, full bar, bold outline")); fact(tr("Idle radio"), tr("Violet, hollow bars")); fact(tr("Strength unknown"), tr("Grey, empty bar"))
    }
    Words(trText(LIMITS))
}

/** One of your notes: how it went, and removing it. */
fun openNote(nav: Nav, m: AppModel, id: String) {
    val first = m.sightings.firstOrNull { it.id == id } ?: return
    nav.open(noteName(first) + " · " + clock(first.seenAtMs, true)) {
        val s = m.sightings.firstOrNull { it.id == id }
        if (s == null) Words(tr("This note is no longer in the list.")) else {
            Group {
                fact(tr("State"), noteState(s), if (s.phase == Sighting.Phase.FAILED) tr("It stays on this phone.") else "", noteIcon(s))
                fact(tr("Day"), day(s.seenAtMs, m.nowMs))
                if (s.note.isNotEmpty()) fact(tr("Note"), noteText(s))
                s.place?.let { fact(tr("Place"), it.noteText) }
            }
            Buttons {
                Btn(tr("Remove from this phone"), kind = Kind.DANGER, icon = "trash") {
                    nav.closeSheet()
                    nav.ask(tr("Remove this note?"), tr("It is removed from this phone only. What the Pi saved stays there."), DialogButton(tr("Cancel")),
                        DialogButton(tr("Remove"), danger = true) { m.deleteSighting(s.id); nav.say(tr("Note removed from this phone")) { m.restoreSighting(s) } })
                }
            }
        }
    }
}

/** Notes made outside the app say where they came from. */
fun noteText(s: Sighting): String = when (s.note) {
    "widget" -> tr("From the widget, a tile or the notification")
    "android auto" -> tr("From Android Auto")
    else -> s.note
}

/** Add a note, also for a few minutes ago. */
fun openAddNote(nav: Nav, m: AppModel) = nav.open(tr("Add what I saw")) {
    var what by remember { mutableStateOf<Sighting.Label?>(null) }
    var ago by remember { mutableStateOf(0) }
    var text by remember { mutableStateOf("") }
    var again by remember { mutableStateOf(false) }
    Section(tr("What")) {
        Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)) {
            val names = noteKinds().map { it.label to if (it.label == Sighting.Label.NOTHING) tr("Saw nothing") else it.short }
            for (part in names.chunked(3)) Segments(part, what) { what = it; again = false }
        }
    }
    Section(tr("When"), footer = if (ago > 0) tr("Earlier than about 5 seconds ago: a note, without a recording.")
        else if (m.demo) tr("Demo: nothing is saved.") else if (m.unavailable("mark") == null && m.recordingIsOff) tr("Recording is off: the note is saved without a recording.")
        else if (m.unavailable("mark") == null) tr("Now: the Pi also saves a recording.")
        else tr("No connection to the Pi: a note on this phone, without a recording.")) {
        Segments(listOf(0, 1, 5, 10, 30).map { it to if (it == 0) tr("Now") else tr("{n} min", "n" to it) }, ago) { ago = it; again = false }
    }
    Field(tr("Note (optional)"), text, hint = tr("For example: driving towards me")) { text = it.take(200) }
    Buttons(if (what == null) tr("Choose what you saw first.") else if (again) tr("Already noted a moment ago") else "") {
        Btn(tr("Save"), kind = Kind.MAIN, enabled = what != null) {
            again = what?.let { !m.mark(it, text.trim(), ago * 60.0) } ?: false
            if (!again) { nav.closeSheet(); nav.say(tr("Note added.")) }
        }
        Btn(tr("Cancel"), kind = Kind.TEXT) { nav.closeSheet() }
    }
}

/** A choice from a few, in a sheet that closes itself. */
fun <X> openChoice(nav: Nav, title: String, options: List<Triple<X, String, String>>, foot: String = "", chosen: () -> X, pick: (X) -> Unit) = nav.open(title) {
    val now = chosen()
    Group(selectable = true) { for ((value, label, sub) in options) radio(label, value == now, sub) { pick(value); nav.closeSheet() } }
    if (foot.isNotEmpty()) Words(foot)
}
