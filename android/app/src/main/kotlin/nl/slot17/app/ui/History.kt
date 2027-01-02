package nl.slot17.app.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import nl.slot17.app.AppModel
import nl.slot17.app.Lang
import nl.slot17.app.clock
import nl.slot17.app.day
import nl.slot17.app.dayNumber
import nl.slot17.app.decibel
import nl.slot17.app.levelWord
import nl.slot17.app.silentReason
import nl.slot17.app.soundWord
import nl.slot17.core.AlertRecord
import nl.slot17.core.Level
import nl.slot17.core.MarkSummary
import nl.slot17.core.Sighting
import nl.slot17.core.tr

/** One line of the long list: the name of a day, or a row with its place among the rows of that day. */
private class Line<X>(val day: String?, val row: X?, val i: Int, val n: Int)

private fun <X> lines(all: List<X>, now: Long, at: (X) -> Long): List<Line<X>> = buildList {
    for ((_, part) in all.groupBy { dayNumber(at(it)) }) {
        add(Line(day(at(part[0]), now), null, 0, 0))
        part.forEachIndexed { i, x -> add(Line(null, x, i, part.size)) }
    }
}

private fun <X> LazyListScope.dayRows(lines: List<Line<X>>, id: (X) -> String, row: @Composable (X) -> Unit) =
    items(lines.size, { lines[it].row?.let(id) ?: ("day " + lines[it].day) }, { lines[it].row == null }) { at ->
        val line = lines[at]
        if (line.row == null) GroupName(line.day!!, Modifier.padding(top = if (at > 0) 24.dp else 0.dp))
        else Box(Modifier.padding(top = if (line.i > 0) 2.dp else 0.dp).fillMaxWidth().clip(groupShape(line.i, line.n)).background(pal.s1)) { row(line.row) }
    }

@Composable
fun HistoryPage(route: Route) {
    val m = LocalModel.current
    val nav = LocalNav.current
    val notes = nav.historyNotes
    val only = nav.historySounded
    // Sorted into days only when the list, the filter, the day or the language changes, not at every tick.
    val today = dayNumber(m.nowMs)
    val alerts = remember(m.alerts, only, notes, today, Lang.code) { if (notes) emptyList() else lines(if (only) m.alerts.filter { it.sound != null } else m.alerts, m.nowMs) { it.atMs } }
    val mine = remember(m.sightings, notes, today, Lang.code) { if (notes) lines(m.sightings, m.nowMs) { it.seenAtMs } else emptyList() }
    Page(tr("History"), route, root = true, add = if (notes) tr("Add what I saw") to { openAddNote(nav, m) } else null, info = { HistoryInfo(notes) }, rows = {
        if (notes) {
            dayRows(mine, { it.id }) { NoteRow(it, m, nav) }
            item("after") { Column(Modifier.padding(top = 24.dp)) { Summary(m.markSummary) } }
        } else {
            dayRows(alerts, { it.id }) { AlertRow(it, m, nav) }
            if (m.alerts.isNotEmpty()) item("after") { Column(Modifier.padding(top = 24.dp)) { Buttons {
                Btn(tr("Clear the sound history"), kind = Kind.DANGER) {
                    nav.ask(tr("Clear the sound history?"), tr("The list is removed from this phone. Your notes, and the Pi’s own log, stay."), DialogButton(tr("Cancel")),
                        DialogButton(tr("Clear"), danger = true) { val was = m.clearAlertHistory(); nav.say(tr("Sound history cleared.")) { m.restoreAlerts(was) } })
                }
            } } }
        }
    }) {
        Segments(listOf(false to tr("Sounds"), true to tr("What I saw")), notes, Modifier.padding(bottom = 24.dp)) { nav.historyNotes = it }
        if (notes && m.recordingIsOff) Words(tr("Recording is off: the note is saved without a recording."))
        if (notes) { if (mine.isEmpty()) Words(tr("Nothing noted yet. On Live, tap what you saw right after a sound.")) } else {
            if (m.alerts.isNotEmpty()) Segments(listOf(false to tr("All"), true to tr("Made a sound")), only, Modifier.padding(bottom = 24.dp)) { nav.historySounded = it }
            if (alerts.isEmpty()) Words(if (only) tr("No sound yet. Signals that stayed silent are under All.")
                else tr("No alerts yet. Each signal the Pi recognises appears here, with the sound it made or the reason it stayed silent."))
        }
    }
}

@Composable
private fun AlertRow(a: AlertRecord, m: AppModel, nav: Nav) {
    val tone = toneOf(a.strength, m.settings)
    val word = levelWord(a.strength, m.settings)
    val full = if (a.sound != null) soundWord(a.sound) else tr("Silent · {why}", "why" to silentReason(a.reason))
    val spoken = listOfNotNull("L${a.channel}", word, a.strength?.let { decibel(it) }, if (isAir(a.channel)) tr("Aircraft channel") else null, full, clock(a.atMs, true)).joinToString(", ")
    Row(Modifier.fillMaxWidth().semantics { contentDescription = spoken }.clickable(role = Role.Button) { openReading(nav, m, a.channel, a.id) }.heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Meter(a.strength, tone, m.settings, Modifier.size(18.dp, 40.dp), mini = true)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f).unread()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                T("L${a.channel}", 16, weight = 700); T(word, 16, color = toneColour(tone, false), weight = 700); if (isAir(a.channel)) Sym("plane", 18.dp, pal.t2)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Sym(if (a.sound != null) "bellF" else "bellOff", 16.dp, if (a.sound != null) pal.tx else pal.t2); Spacer(Modifier.width(6.dp))
                T(full, 13, color = if (a.sound != null) pal.tx else pal.t2, weight = if (a.sound != null) 600 else 400)
            }
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.unread(), horizontalAlignment = Alignment.End) {
            if (a.strength != null) T(decibel(a.strength), 14, color = pal.t2, weight = 600)
            T(clock(a.atMs), 13, color = pal.t2)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NoteRow(s: Sighting, m: AppModel, nav: Nav) {
    val title = noteName(s)
    Row(Modifier.fillMaxWidth().combinedClickable(role = Role.Button, onLongClick = { openNote(nav, m, s.id) }) { openNote(nav, m, s.id) }
        .heightIn(min = 72.dp).padding(start = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Sym(noteIcon(s), 24.dp, pal.t2); Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            T(title, 16, weight = 600)
            if (s.note.isNotEmpty()) T(noteText(s), 14)
            T(noteState(s), 13, color = if (noteLevel(s) == Level.WARN) pal.medium else pal.t2)
        }
        T(clock(s.seenAtMs), 13, color = pal.t2)
        IconBtn("moreV", tr("Options for {note}", "note" to title + ", " + clock(s.seenAtMs)), colour = pal.t2) { openNote(nav, m, s.id) }
    }
}

/** What the notes say about the sounds, as plain counts. */
@Composable
private fun Summary(s: MarkSummary) = Group(tr("Sounds and what I saw")) {
    fun row(name: String, r: MarkSummary.Row) = fact(tr("{sound}: {n}", "sound" to name, "n" to r.played),
        "", tr("Followed by a vehicle you noted: {a}. By “Saw nothing”: {b}. By no note: {c}.", "a" to r.vehicleSeen, "b" to r.nothingSeen, "c" to r.unmarked))
    row(tr("Urgent beep"), s.urgent)
    row(tr("Chime"), s.chime)
    fact(tr("Vehicles you noted: {n}", "n" to s.vehiclesMarked), "", tr("Without a sound just before: {n}.", "n" to s.vehiclesWithoutSound))
}

@Composable
private fun HistoryInfo(notes: Boolean) {
    if (!notes) Words(tr("Each row is one alert: what was received, whether it made a sound, and why."),
        tr("This phone keeps the newest 1 000 alerts. Idle radios are not listed here."),
        tr("Clearing this list leaves the Pi’s own log as it is."), head = tr("What a row is"))
    else {
        Words(tr("The phone gives a short vibration when a note is added. A recording can only be saved in about the first 5 seconds; later notes are notes only."),
            tr("With a private link, alerts, notes and any recorded places go to your server after a drive."),
            tr("Long-press a note, or use its ⋮ button, to remove it from this phone."), head = tr("Your notes"))
        Words(tr("A note counts for a sound when it follows within the time set under Sounds. Only Police, Ambulance and Fire count as a vehicle. Timing cannot tell us who transmitted."), head = tr("The count"))
    }
}
