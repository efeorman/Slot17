package nl.slot17.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.OffsetDateTime
import kotlinx.coroutines.delay
import nl.slot17.app.ago
import nl.slot17.app.bytes
import nl.slot17.app.clock
import nl.slot17.app.day
import nl.slot17.app.show
import nl.slot17.core.DriveRow
import nl.slot17.core.Level
import nl.slot17.core.SupportPackage
import nl.slot17.core.SupportWords
import nl.slot17.core.TeamTicket
import nl.slot17.core.tr

/** The package being put together. Kept while the page is left, except the places: those are off for every new one. */
class HelpDraft {
    var kind by mutableStateOf("quick")
    var session by mutableStateOf<String?>(null)
    var from by mutableStateOf("")
    var to by mutableStateOf("")
    var phoneLog by mutableStateOf(true)
    var places by mutableStateOf(false)
    var recordings by mutableStateOf(false)
    var team by mutableStateOf(true)
}

private fun kindName(k: String) = when (k) { "quick" -> tr("Quick check"); "drive" -> tr("One drive"); "everything" -> tr("Everything"); else -> k.ifEmpty { tr("Package") } }

private fun driveStart(d: DriveRow): String = d.start?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }?.let { day(it) + " " + clock(it) } ?: tr("Start unknown")

private fun driveFacts(d: DriveRow): String = listOfNotNull(d.minutes?.let { tr("{n} min", "n" to it.toInt()) }, tr("Matches: {n}", "n" to (d.matches ?: 0)),
    d.faults?.takeIf { it > 0 }?.let { tr("Faults: {n}", "n" to it) }).joinToString(" · ")

private fun ticketState(t: TeamTicket): String = when (t.state) {
    "reserved" -> tr("Waiting for the Pi to send it")
    "uploading" -> t.total?.takeIf { it > 0 }?.let { tr("Arriving: {a} of {b}", "a" to bytes(t.size), "b" to bytes(it)) } ?: tr("Arriving…")
    "checking" -> tr("Arrived; the inbox is checking it")
    "done" -> tr("With the Slot17 team, {size}", "size" to bytes(t.size))
    else -> tr("Did not arrive: {why}", "why" to show(t.problem ?: "the Pi could not send it"))
}

private fun expiry(iso: String?): String = iso?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }?.let { day(it) } ?: ""

@Composable
fun HelpPage(route: Route) {
    val m = LocalModel.current
    val nav = LocalNav.current
    val context = LocalContext.current
    val s = m.support
    val d = nav.help
    val team = d.team || !s.hasServer
    LaunchedEffect(Unit) { s.refresh(); s.refreshSent() }
    LaunchedEffect(s.sending) { while (s.sending) { delay(5_000); s.refreshSent() } }
    s.share?.let { uri -> LaunchedEffect(uri) {
        runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), tr("Share the support package"))) }
        s.share = null
    } }
    val drives = s.drives
    val drive = drives.firstOrNull { it.session == d.session } ?: drives.firstOrNull()
    val window = SupportWords.window(d.from, d.to)
    val why = when {
        m.demo -> tr("Not in the demo")
        (if (team) s.teamUnavailable else s.unavailable) != null -> show((if (team) s.teamUnavailable else s.unavailable)!!)
        d.kind != "quick" && drive == null -> tr("The Pi has no drives yet. A Quick check still works.")
        d.kind != "quick" && window.isFailure -> tr("Check the part of the drive.")
        else -> ""
    }
    val included = listOfNotNull(if (d.phoneLog) tr("This phone’s log") else null, if (d.places) tr("Places and phone data") else null, if (d.kind == "everything" && d.recordings) tr("Full recordings") else null)
    Page(tr("Get help"), route, intro = tr("One zip with the Pi’s logs and its own check, for whoever helps you."),
        main = PageButton(if (s.request.busy) tr("Sending…") else tr("Review and send"), why.isEmpty() && !s.request.busy) {
            nav.ask(if (team) tr("Send to the Slot17 team?") else tr("Send to your server?"),
                listOf(kindName(d.kind) + (if (d.kind != "quick" && drive != null) ": " + driveStart(drive) else ""),
                    if (included.isEmpty()) tr("No extras included.") else tr("Included: {list}.", "list" to included.joinToString(", ")),
                    if (d.places) tr("Whoever gets the package can see where you were.") else "",
                    if (team) tr("It goes straight from the Pi over its own internet to the team’s inbox at support.slot17.cloud. Only the team can read it. It is deleted after 30 days, or sooner when you take it back. You get a code to tell the team.")
                    else tr("Your server keeps the newest three packages; an older one is dropped.")).filter { it.isNotEmpty() }.joinToString("\n\n"),
                DialogButton(tr("Cancel")), DialogButton(if (team) tr("I agree, send it") else tr("Send"), primary = true) {
                    s.create(d.kind, if (d.kind == "quick") null else drive?.session, if (d.kind == "quick") null else window.getOrNull(), d.kind == "everything" && d.recordings, d.phoneLog, d.places, toTeam = team)
                    d.places = false
                })
        }, info = {
            Words(tr("The Pi makes the package, so it must be reachable. To the team it goes straight from the Pi over its own internet, without a server of your own. You can leave the page: an interrupted transfer continues where it stopped."), head = tr("How it is sent"))
            Words(tr("At the team: 30 days, or until you take it back. On your own server: the newest three. Places are off again for every new package."), head = tr("How long it is kept"))
            Words(tr("A package for the team can be 10 GB at most, also when you forward one from your own server. Choose part of a drive or leave the recordings out to make it smaller."), head = tr("Limits"))
        }) {
        ActionLine(s.request)
        s.progress?.let { p -> val sup = m.carStateNow?.support; val total = sup?.total ?: 0
            Card17(Modifier.padding(bottom = 24.dp), padding = 0.dp) { ProgressLine(show(p), if (total > 0) ((sup?.sent ?: 0).toFloat() / total) else 0.03f) } }
        Group(tr("What goes in it"), footer = why) {
            pick(tr("Package"), kindName(d.kind)) {
                openChoice(nav, tr("Package"), listOf(Triple("quick", tr("Quick check"), tr("The last day and the Pi’s own check")), Triple("drive", tr("One drive"), tr("Its matches, faults and logs")),
                    Triple("everything", tr("Everything"), tr("Full detail of one drive"))), chosen = { d.kind }) { d.kind = it; d.recordings = false; d.from = ""; d.to = "" }
            }
            if (d.kind != "quick") {
                pick(tr("Drive"), drive?.let { driveStart(it) } ?: tr("None yet")) {
                    openChoice(nav, tr("Which drive"), drives.take(8).map { Triple(it.session, driveStart(it), driveFacts(it)) }, if (drives.isEmpty()) tr("The Pi lists no drives yet. Drive once, or send a Quick check.") else "",
                        { drive?.session ?: "" }) { d.session = it; d.from = ""; d.to = "" }
                }
                pick(tr("Part of the drive"), if (window.isFailure) tr("Check") else window.getOrNull()?.let { tr("{n} min", "n" to "${it[0]} – ${it[1]}") } ?: tr("All of it")) { openPart(nav, d) }
            }
            switch(tr("This phone’s log"), d.phoneLog) { d.phoneLog = it }
            switch(tr("Places and phone data"), d.places, if (d.places) tr("Where you drove is in this package") else tr("The separate drive-data file is off")) { on ->
                if (!on) d.places = false else nav.ask(tr("Include the last 24 hours of phone drive data?"),
                    tr("This includes settings, alerts, notes and recorded positions with times, even outside the selected drive. Whoever gets the package can see where you were."),
                    DialogButton(tr("Leave it out"), primary = true), DialogButton(tr("Include it")) { d.places = true })
            }
            if (d.kind == "everything") switch(tr("Full recordings"), d.recordings, tr("Can be gigabytes; best on Wi-Fi")) { d.recordings = it }
            nav(tr("Exactly what is in it")) { nav.push("helpwhat") }
        }
        Group(tr("Who gets it")) {
            pick(tr("Send to"), if (team) tr("The Slot17 team") else tr("My own server")) {
                openChoice(nav, tr("Who gets it"), listOf(Triple(true, tr("The Slot17 team"), tr("Straight from the Pi, up to 10 GB")), Triple(false, tr("My own server"), if (s.hasServer) tr("Keeps the newest three") else tr("Needs a private link"))),
                    chosen = { team }) { if (it || s.hasServer) d.team = it else nav.say(tr("Your own server needs a private link.")) }
            }
        }
        if (s.sent.isNotEmpty() && !m.demo) Group(tr("At the Slot17 team")) {
            for (t in s.sent) nav(t.code, sub = kindName(t.choice) + " · " + ticketState(t), icon = when (t.state) { "done" -> "ok"; "failed" -> "warn"; else -> "wait" },
                tone = when (t.state) { "done" -> Level.OK; "failed" -> Level.WARN; else -> Level.IDLE }) { openTicket(nav, m, t.code) }
        }
        if (s.packages.isNotEmpty()) Group(tr("On your server")) {
            for (p in s.packages) nav(kindName(p.choice), sub = listOf(bytes(p.size), ago(p.age)).joinToString(" · ") + (p.teamCode?.let { " · " + tr("also at the team") } ?: ""), icon = "doc") { openPackage(nav, m, p.name) }
        }
        ActionLine(s.fileAction)
    }
}

private fun openPart(nav: Nav, d: HelpDraft) = nav.open(tr("Part of the drive")) {
    val keys = KeyboardOptions(keyboardType = KeyboardType.Number)
    val wrong = SupportWords.window(d.from, d.to).exceptionOrNull()?.let { tr("Give two minutes after the start, the first smaller, up to 1440.") } ?: ""
    Field(tr("From minute"), d.from, hint = "0", keys = keys) { d.from = it.filter(Char::isDigit).take(4) }
    Field(tr("To minute"), d.to, problem = wrong, keys = keys) { d.to = it.filter(Char::isDigit).take(4) }
    Words(tr("Leave both empty for the whole drive."))
    Buttons {
        Btn(tr("Done"), kind = Kind.MAIN, enabled = wrong.isEmpty()) { nav.closeSheet() }
        Btn(tr("Use the whole drive"), kind = Kind.TEXT) { d.from = ""; d.to = ""; nav.closeSheet() }
    }
}

private fun copyCode(context: Context, nav: Nav, code: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Slot17", code))
    nav.say(tr("Code {code} copied.", "code" to code))
}

private fun openTicket(nav: Nav, m: nl.slot17.app.AppModel, code: String) = nav.open(code) {
    val context = LocalContext.current
    val s = m.support
    val t = s.sent.firstOrNull { it.code == code }
    if (t == null) Words(tr("This package is no longer listed.")) else {
        Group {
            fact(tr("What"), kindName(t.choice), if (t.places) tr("Where you drove is in this package") else "")
            fact(tr("State"), ticketState(t))
            expiry(t.expires).takeIf { it.isNotEmpty() }?.let { fact(tr("Deleted on"), it) }
        }
        Group { act(tr("Copy the code"), icon = "copy") { copyCode(context, nav, code) } }
        Buttons {
            if (t.state == "failed") Btn(tr("Remove from this list"), kind = Kind.OUTLINE, enabled = !s.fileAction.busy) { s.forget(t); nav.closeSheet() }
            Btn(tr("Take it back"), kind = Kind.DANGER, icon = "trash", enabled = !s.fileAction.busy) {
                nav.closeSheet()
                nav.ask(tr("Take back {code}?", "code" to code), tr("It is deleted from the Slot17 team’s inbox at once. The copy on the Pi stays."), DialogButton(tr("Cancel")), DialogButton(tr("Take it back"), danger = true) { s.takeBack(t) })
            }
        }
    }
}

private fun openPackage(nav: Nav, m: nl.slot17.app.AppModel, name: String) = nav.open(tr("Package")) {
    val context = LocalContext.current
    val s = m.support
    val p: SupportPackage? = s.packages.firstOrNull { it.name == name }
    if (p == null) Words(tr("This package is no longer listed.")) else {
        val big = p.size > SupportWords.TEAM_MAX_BYTES
        val busy = s.fileAction.busy
        val places = p.phone.any { it.contains("places") }
        Group {
            fact(tr("What"), kindName(p.choice)); fact(tr("Size"), bytes(p.size)); fact(tr("Made"), ago(p.age)); fact(tr("File"), p.name)
            if (p.phone.isNotEmpty()) fact(tr("Included"), p.phone.joinToString(", ") { if (it.contains("places")) tr("Places and phone data") else tr("This phone’s log") })
            p.teamCode?.let { fact(tr("Also at the team"), it, expiry(p.teamExpires).takeIf { e -> e.isNotEmpty() }?.let { e -> tr("Deleted on {date}", "date" to e) } ?: "") }
        }
        Group {
            act(tr("Save or share…"), icon = "share", enabled = !busy) { s.shareFile(p) }
            if (p.teamCode == null) act(tr("Forward to the Slot17 team"), if (big) tr("Over the team’s 10 GB limit") else "", "share", enabled = !big && !busy) {
                nav.closeSheet()
                nav.ask(tr("Forward it to the Slot17 team?"), tr("The team gets its own copy, deleted after 30 days. Only the team can read it. The copy on your server stays.") + if (places) " " + tr("Where you drove is in this package") + "." else "",
                    DialogButton(tr("Cancel")), DialogButton(tr("I agree, send it"), primary = true) { s.sendToTeam(p) })
            } else {
                act(tr("Copy the code"), icon = "copy") { copyCode(context, nav, p.teamCode!!) }
                act(tr("Take back the team’s copy"), icon = "undo", danger = true, enabled = !busy) {
                    nav.closeSheet()
                    nav.ask(tr("Take back {code}?", "code" to p.teamCode), tr("The copy at the Slot17 team is deleted at once. The copy on your server stays."), DialogButton(tr("Cancel")), DialogButton(tr("Take it back"), danger = true) { s.takeBack(p) })
                }
            }
        }
        Buttons { Btn(tr("Delete"), kind = Kind.DANGER, icon = "trash", enabled = !busy) {
            nav.closeSheet()
            nav.ask(tr("Delete this package?"), (if (p.teamCode != null) tr("It is deleted from your server and from the Slot17 team’s inbox.") else tr("It is deleted from your server.")) + " " + tr("The copy on the Pi stays."),
                DialogButton(tr("Cancel")), DialogButton(tr("Delete"), danger = true) { s.delete(p) })
        } }
        ActionLine(s.fileAction)
    }
}

@Composable
fun HelpContentsPage(route: Route) = Page(tr("Exactly what is in it"), route, info = {
    Words(tr("Each copy of the zip is made without keys, also the one that stays on the Pi. A package you already sent never changes when you change these choices."), head = tr("Copies"))
}) {
    Group(tr("Always")) {
        fact(tr("The Pi’s own check"), tr("Yes")); fact(tr("What went wrong"), tr("Fault list")); fact(tr("The Pi’s logs"), tr("Last day, or the drive")); fact(tr("Matches of the drive"), tr("Channel, strength, time"))
    }
    Group(tr("Only if you switch it on")) {
        fact(tr("This phone’s log"), tr("On by default"))
        fact(tr("Places and phone data"), tr("Off by default"), tr("The last 24 hours of this phone: settings, alerts, notes and recorded positions with times, also outside the chosen drive."))
        fact(tr("Full recordings"), tr("Off by default"), tr("Only with Everything. Can be gigabytes."))
    }
    Group(tr("Never")) { fact(tr("Keys and passwords"), tr("Left out")); fact(tr("Your private link"), tr("Left out")); fact(tr("The pairing code"), tr("Left out")) }
}
