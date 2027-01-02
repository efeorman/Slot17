package nl.slot17.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.max
import nl.slot17.app.AppModel
import nl.slot17.app.BuildConfig
import nl.slot17.app.DataRoute
import nl.slot17.app.Lang
import nl.slot17.app.ago
import nl.slot17.app.decibel
import nl.slot17.app.levelWord
import nl.slot17.app.show
import nl.slot17.core.AlertSettings
import nl.slot17.core.BeepStyle
import nl.slot17.core.Fmt
import nl.slot17.core.Level
import nl.slot17.core.LevelRange
import nl.slot17.core.SoundKind
import nl.slot17.core.StandbySound
import nl.slot17.core.tr

const val GITHUB = "https://github.com/efeorman/Slot17"
const val DISCORD = "https://discord.gg/rSFPWSWNfh"
const val WEBSITE = "https://slot17.cloud"

fun open(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

fun whole(v: Double) = Fmt.fixed(v, 0)

private fun sleepName(m: Int) = when (m) { 0 -> tr("Never"); 120 -> tr("After 2 h"); else -> tr("After {n} min", "n" to m) }
private fun idleName(s: StandbySound) = when (s) { StandbySound.OFF -> tr("Silent"); StandbySound.VERY_CLOSE -> tr("Very strong"); StandbySound.STRONG_NEW -> tr("Strong new radio") }
private fun musicName(s: BeepStyle) = when (s) { BeepStyle.MIX -> tr("Over the music"); BeepStyle.DUCK -> tr("Lower the music"); BeepStyle.PROMPT -> tr("Like a navigation voice") }

@Composable
fun SettingsPage(route: Route) {
    val m = LocalModel.current
    val nav = LocalNav.current
    val s = m.settings
    Page(tr("Settings"), route, root = true) {
        Group(tr("Alerts")) {
            nav(tr("Sounds"), if (s.sound) tr("On") + " · ${whole(s.volume * 100)} %" else tr("Off"), icon = "spk") { nav.push("sounds") }
            nav(tr("Signal levels"), tr("Chime from {n} dB", "n" to whole(s.effectiveRed)), icon = "levels") { nav.push("levels") }
            nav(tr("Notifications and faults"), if (s.faultNotices && m.noticePermission == "Allowed") tr("Faults on") else tr("Off"), icon = "bell") { nav.push("notif") }
        }
        Group(tr("This phone")) {
            nav(tr("Language"), Lang.current.name, icon = "note") { nav.push("language") }
            nav(tr("Screen and battery"), sleepName(s.autoSleepMinutes), icon = "sun") { nav.push("screen") }
            nav(tr("Notification and car"), if (m.noticeShown) tr("Shown") else if (m.noticePermission == "Allowed" && m.liveNoticeAllowed) tr("Allowed") else tr("Not allowed"), icon = "car") { nav.push("lock") }
            nav(tr("Location"), if (!s.recordLocation) tr("Off") else if (locationAllowed(LocalContextHolder.context)) tr("On") else tr("Not allowed"), icon = "pin") { nav.push("location") }
        }
        Group(tr("Pi and app")) {
            nav(tr("Connection to the Pi"), if (m.route == DataRoute.NONE) tr("No answer") else m.routeName(), icon = "bt") { nav.push("conn") }
            nav(tr("Demo"), if (m.demo) tr("On") else tr("Off"), icon = "demo") { nav.push("demo") }
            nav(tr("About and updates"), if (m.appUpdate != null) tr("Update available") else AppModel.version, icon = "info") { nav.push("about") }
        }
    }
}

/** The app's context for a row builder, which is not a composable. Set by [MainScreen]. */
object LocalContextHolder { lateinit var context: Context }

fun locationAllowed(context: Context) = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

@Composable
fun LanguagePage(route: Route) {
    Page(tr("Language"), route) { LanguageList(Lang.chosen, withPhone = true) { Lang.choose(LocalContextHolder.context, it) } }
}

@Composable
fun LanguageList(chosen: String?, withPhone: Boolean, pick: (String?) -> Unit) {
    val phone = Lang.phoneLanguage(LocalContext.current)
    if (withPhone) Group(selectable = true) { radio(tr("Phone language"), chosen == null, Lang.all.firstOrNull { it.code == phone }?.name ?: "") { pick(null) } }
    Group(selectable = true) { for (l in Lang.all) radio(l.name, chosen == l.code) { pick(l.code) } }
}

@Composable
fun SoundsPage(route: Route) {
    val m = LocalModel.current
    val nav = LocalNav.current
    val s = m.settings
    val from = whole(s.effectiveRed)
    val urgent = whole(s.urgentLevel)
    val call = whole(s.callLevel)
    val set = { change: (AlertSettings) -> AlertSettings -> m.updateSettings(change) }
    Page(tr("Sounds"), route, info = {
        Words(tr("A chime: a signal at or above your chime level. An urgent beep: {n} dB or more; it says nothing about who or how far. A soft call tone: a radio in a call from {c} dB up to your chime level, so a Medium signal can sound. A pip: an idle radio, only if you choose it.",
            "n" to urgent, "c" to call), head = tr("What each sound means"))
        Words(tr("An urgent beep at most once a second. A chime at most once per {a} s on one channel and {b} s apart overall. A call tone once per {c} s per channel and {d} s apart. A match older than {e} s makes no sound.",
            "a" to whole(s.channelGap), "b" to whole(s.anyGap), "c" to whole(s.callGap), "d" to whole(s.callAnyGap), "e" to whole(s.maxAge)), head = tr("How often"))
        Words(tr("For busy roads: chimes only from {n} dB, or your own level if that is higher, and at most one per {s} s. Colours on the meter follow. Urgent beeps stay exactly the same. It may miss or delay a useful chime.",
            "n" to whole(s.quietRed), "s" to whole(max(s.anyGap, s.quietGap))), head = tr("Fewer chimes"))
        Words(tr("A channel must match twice within a minute before anything sounds, urgent beeps included. Fewer sounds, but a radio that transmits once stays silent. It is not a distance test."), head = tr("Only after two matches"))
        Words(tr("From the next burst on. Alerts already listed keep their outcome."), tr("Sounds use the media volume and follow the phone’s audio to the car, like a navigation app."), head = tr("When a change applies"))
    }) {
        Group {
            switch(tr("Sound"), s.sound, tr("Off: no chimes and no beeps")) { v -> set { it.copy(sound = v) } }
            item { Adjust(tr("Volume"), s.volume, 0.1..1.0, 0.05, text = { whole(it * 100) + " %" }) { v -> set { it.copy(volume = v) } } }
            check(if (m.audio.problem == null) Level.OK else Level.WARN, tr("Plays through"), outputName(m), m.audio.problem?.let { show(it) } ?: "")
        }
        Group(tr("Hear a sound"), footer = if (m.soundTest.isEmpty()) tr("Tests also play while Sound is off.") else "") {
            fun play(name: String, sub: String, kind: SoundKind) = act(name, sub, "play") { m.test(kind) }
            play(tr("Chime"), tr("Strong signal, from {n} dB", "n" to from), SoundKind.CHIME)
            play(tr("Urgent beep"), tr("Very strong signal, from {n} dB", "n" to urgent), SoundKind.URGENT)
            play(tr("Call tone"), tr("A call from {a} dB, below {b} dB", "a" to call, "b" to from), SoundKind.CALL)
            play(tr("Double pip"), tr("Idle radio, very strong, from {n} dB", "n" to 50), SoundKind.STANDBY_CLOSE)
            play(tr("Pip"), tr("A strong new idle radio, from {n} dB", "n" to 25), SoundKind.STANDBY)
            play(tr("Connection lost tone"), tr("Once, after {n} s without the Pi", "n" to whole(s.linkLostAfter)), SoundKind.LINK_LOST)
            if (m.soundTest.isNotEmpty()) check(if (m.soundTestOK) Level.OK else Level.BAD, show(m.soundTest), "")
        }
        Group(tr("When it sounds")) {
            switch(tr("Urgent beep"), s.urgent, tr("From {n} dB, louder than a chime", "n" to urgent)) { v -> set { it.copy(urgent = v) } }
            switch(tr("Fewer chimes"), s.quiet, tr("From {n} dB, at most one per {s} s", "n" to whole(max(s.red, s.quietRed)), "s" to whole(max(s.anyGap, s.quietGap)))) { v -> set { it.copy(quiet = v) } }
            switch(tr("Only after two matches"), s.repeatNeeded, tr("In one minute; holds urgent beeps too")) { v -> set { it.copy(repeatNeeded = v) } }
            switch(tr("Aircraft channels"), s.aircraftSound, tr("L190 to L199; off keeps them visible")) { v -> set { it.copy(aircraftSound = v) } }
            switch(tr("Connection lost tone"), s.linkLostTone, tr("Once, after {n} s without data", "n" to whole(s.linkLostAfter))) { v -> set { it.copy(linkLostTone = v) } }
        }
        Group {
            pick(tr("Idle radios"), idleName(s.standbySound)) {
                openChoice(nav, tr("Idle radios"), listOf(Triple(StandbySound.OFF, tr("Silent"), tr("They only show, in violet")), Triple(StandbySound.VERY_CLOSE, tr("Very strong"), tr("A double pip from 50 dB")),
                    Triple(StandbySound.STRONG_NEW, tr("Strong new radio"), tr("Also one pip for a new one from 25 dB"))),
                    tr("A radio that is on but not talking sends a short pulse about every 4 seconds. At most one pip a minute per channel, 12 s apart."), { m.settings.standbySound }) { v -> set { it.copy(standbySound = v) } }
            }
            pick(tr("With music playing"), musicName(s.beepStyle)) {
                openChoice(nav, tr("With music playing"), listOf(Triple(BeepStyle.MIX, tr("Over the music"), tr("Nothing is turned down")), Triple(BeepStyle.DUCK, tr("Lower the music"), tr("The sound comes about a quarter second later")),
                    Triple(BeepStyle.PROMPT, tr("Like a navigation voice"), tr("May pause a podcast for a moment"))), chosen = { m.settings.beepStyle }) { v -> set { it.copy(beepStyle = v) } }
            }
            pick(tr("Count a note for a sound within"), tr("{n} s", "n" to whole(s.summaryWindow))) {
                openChoice(nav, tr("Count a note for a sound within"), listOf(60.0, 120.0, 300.0).map { Triple(it, tr("{n} s", "n" to whole(it)), "") }, tr("Only for the count under History, What I saw."),
                    { m.settings.summaryWindow }) { v -> set { it.copy(summaryWindow = v) } }
            }
        }
    }
}

@Composable
fun LevelsPage(route: Route) {
    val m = LocalModel.current
    val nav = LocalNav.current
    val s = m.settings
    val built = remember { AlertSettings() }
    Page(tr("Signal levels"), route, intro = tr("How far a signal is above the noise of its own channel. Not a distance."), info = {
        Words(tr("Below Medium a signal is Weak. From Strong on it may chime. Urgent is {n} dB and up: a full bar with a bold outline. Colours show what the app does with a signal, not how far away it is or what kind of vehicle it is.",
            "n" to whole(s.urgentLevel)), head = tr("The four levels"))
        Words(tr("The bar starts at 6 dB and is full only at the urgent level. On Live a small bell beside the meter marks your chime level."), head = tr("The meter"))
        Words(tr("The two levels stay at least 1 dB apart."), if (s.quiet) tr("Fewer chimes is on, so chimes start at {n} dB for now.", "n" to whole(s.effectiveRed)) else "", head = tr("Good to know"))
    }) {
        LevelPicture(s)
        Group(footer = tr("Urgent is fixed at {n} dB.", "n" to whole(s.urgentLevel))) {
            item { Adjust(tr("Medium starts at"), s.yellow, LevelRange.medium(s), 1.0, text = { whole(it) + " dB" }) { v -> m.updateSettings { it.copy(yellow = v) } } }
            item { Adjust(tr("Strong starts at"), s.red, LevelRange.strong(s), 1.0, if (s.quiet) tr("Fewer chimes is on, so chimes start at {n} dB for now.", "n" to whole(s.effectiveRed)) else "",
                text = { whole(it) + " dB" }) { v -> m.updateSettings { it.copy(red = v) } } }
        }
        Buttons {
            Btn(tr("Back to {a} and {b} dB", "a" to whole(built.yellow), "b" to whole(built.red)), enabled = s.yellow != built.yellow || s.red != built.red) { m.updateSettings { it.copy(yellow = built.yellow, red = built.red) } }
            Btn(tr("What the colours mean"), kind = Kind.OUTLINE) { openColours(nav) }
        }
    }
}

/** The whole bar with its levels, and what each does. */
@Composable
private fun LevelPicture(s: AlertSettings) {
    // Urgent goes before the others, as for the sounds: a server may set Strong or Medium above it.
    val red = minOf(s.effectiveRed, s.urgentLevel); val yellow = minOf(s.yellow, red)
    val y = whole(yellow); val r = whole(red); val u = whole(s.urgentLevel)
    Card17(Modifier.padding(bottom = 24.dp)) {
        val rows = listOf(Triple(Tone.URGENT, tr("Urgent"), if (s.sound && s.urgent) tr("from {n} dB · full bar, urgent beep", "n" to u) else tr("from {n} dB · full bar", "n" to u)),
            Triple(Tone.STRONG, tr("Strong"), tr("{a} to under {b} dB · may chime", "a" to r, "b" to u)),
            Triple(Tone.MEDIUM, tr("Medium"), tr("{a} to under {b} dB · no chime; a call may give a soft tone", "a" to y, "b" to r)),
            Triple(Tone.WEAK, tr("Weak"), tr("below {n} dB · silent", "n" to y)))
        val at = listOf(s.urgentLevel, (red + s.urgentLevel) / 2, (yellow + red) / 2, max(6.5, yellow - 2))
        rows.forEachIndexed { i, (tone, word, text) ->
            if (tone == Tone.STRONG && red >= s.urgentLevel || tone == Tone.MEDIUM && yellow >= red) return@forEachIndexed
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                Meter(at[i], tone, s, Modifier.width(22.dp).height(48.dp), mini = true)
                Spacer(Modifier.width(18.dp))
                Column { T(word, 18, color = toneColour(tone, false), weight = 700); T(text, 14, color = pal.t2) }
            }
        }
    }
}

@Composable
private fun AskNotifications(): () -> Unit {
    val m = LocalModel.current
    val context = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> m.noticePermissionChanged(); if (!ok) openNoticeSettings(context) }
    return { if (Build.VERSION.SDK_INT >= 33 && !m.notices.allowed) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else openNoticeSettings(context) }
}

fun openNoticeSettings(context: Context) {
    runCatching { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

@Composable
fun NoticesPage(route: Route) {
    val m = LocalModel.current
    val nav = LocalNav.current
    val s = m.settings
    val allow = AskNotifications()
    val allowed = m.noticePermission == "Allowed"
    Page(tr("Notifications and faults"), route, info = {
        Words(tr("Reception problem, receiver hears very little, detector stopped, and once when all is well again. Never for signals. A closed app sends nothing."), head = tr("Which faults"))
        Words("Slot17: " + show("Detector stopped"), show("Slot17: running normally again"), head = tr("What a message looks like"))
        Words(tr("Sent by the Pi itself, also when this phone is off. Off stops every Pushover message from the Pi, faults included. A change made while the Pi is off waits up to a day. If Pushover is not set up on the Pi, the app says so here."), head = tr("Pushover"))
    }) {
        if (!allowed) Notice(Level.WARN, "warn", tr("Notifications are not allowed"), tr("Slot17 works the same while it is open. It cannot tell you about a fault in the background."),
            button = tr("Allow in Android settings"), modifier = Modifier.padding(bottom = 24.dp), tap = allow)
        Group(tr("From this phone")) {
            switch(tr("Tell me about faults"), s.faultNotices, tr("Only while the app runs")) { v -> m.updateSettings { it.copy(faultNotices = v) }; if (v && !allowed) allow() }
            switch(tr("Warn about very little signal"), s.antennaWarning, if (m.usualQuietLimit) tr("After 10 minutes of almost nothing") else "") { v -> m.updateSettings { it.copy(antennaWarning = v) } }
            check(if (allowed) Level.OK else Level.WARN, tr("Android permission"), if (allowed) tr("Allowed") else tr("Not allowed"))
        }
        val why = m.pushoverUnavailable
        Group(tr("From the Pi"), footer = why?.let { show(it) } ?: "") {
            switch(tr("Fault messages by Pushover"), m.pushoverShown, if (m.pushoverWanted != null) tr("Waiting for the Pi, up to one day") else tr("Sent by the Pi itself"), enabled = why == null && !m.pushoverAction.busy) { m.setPushover(it) }
            m.pushoverOnCar?.let { fact(tr("On the Pi"), if (it.configured == false) tr("Not set up") else if (it.pushover) tr("On") else tr("Off")) }
        }
        ActionLine(m.pushoverAction)
        Group { nav(tr("See what is wrong now")) { nav.go(nl.slot17.app.Tab.PI) } }
    }
}

@SuppressLint("BatteryLife")
fun askBatteryExemption(context: Context) {
    runCatching {
        context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
}

@Composable
fun ScreenPage(route: Route) {
    val m = LocalModel.current
    val nav = LocalNav.current
    val context = LocalContext.current
    val s = m.settings
    m.nowMs                                         // Android's answer shows as soon as the person is back
    val free = m.ignoringBatteryOptimisation
    Page(tr("Screen and battery"), route, info = {
        Words(tr("When the app is closed and no Pi data comes in, it stops after the chosen time to save battery. Open the app again to continue."), head = tr("Sleep when parked"))
        Words(tr("Unrestricted battery use lets Android keep Slot17 listening with the screen off. Listening can still stop if the phone runs very low."),
            tr("Some phones (Samsung, Xiaomi, Huawei) also have a battery setting of their own for each app."), head = tr("Battery use"))
    }) {
        if (!free) Notice(Level.WARN, "warn", tr("Battery use is restricted"), tr("Android may stop Slot17 when the screen is off."), button = tr("Allow unrestricted use"),
            modifier = Modifier.padding(bottom = 24.dp)) { askBatteryExemption(context) }
        Group(tr("Screen")) {
            switch(tr("Keep the screen on"), s.keepScreenOn, tr("While the Dashboard is open: Live, with the phone sideways")) { v -> m.updateSettings { it.copy(keepScreenOn = v) } }
            switch(tr("Dark mode"), s.darkMode) { v -> m.updateSettings { it.copy(darkMode = v) } }
        }
        Group(tr("Battery")) {
            pick(tr("Sleep when parked"), sleepName(s.autoSleepMinutes)) {
                openChoice(nav, tr("Sleep when parked"), listOf(15, 30, 120, 0).map { Triple(it, sleepName(it), "") }, tr("When the app is closed and no Pi data comes in."), { m.settings.autoSleepMinutes }) { v -> m.updateSettings { it.copy(autoSleepMinutes = v) } }
            }
            check(if (free) Level.OK else Level.WARN, tr("Battery use"), if (free) tr("Not restricted") else tr("Restricted"))
        }
    }
}

/** Messages on a car screen need Android 9. */
private val carMessagesPossible = Build.VERSION.SDK_INT >= 28

@Composable
fun CarPage(route: Route) {
    val m = LocalModel.current
    val nav = LocalNav.current
    val s = m.settings
    val allow = AskNotifications()
    Page(tr("Notification and car"), route, info = {
        Words(tr("A service keeps listening while the Pi sends data. The ongoing notification shows that it does; it cannot keep the service alive by itself. Battery use decides whether Android may stop it. Each has its own fix."), head = tr("Three separate things"))
        Words(tr("With details: strongest signal and last sound, with Mute, Saw police and Saw nothing, also on the lock screen. On phones that support it Android may show it as a Live Update."), head = tr("The notification"))
        if (carMessagesPossible && !BuildConfig.FROM_PLAY) Words(tr("An urgent beep becomes a message from Slot17, which Android Auto shows and reads out, at most one every 30 seconds. Reply police, ambulance, fire or nothing to note what you saw."), head = tr("Android Auto"))
    }) {
        if (m.noticePermission != "Allowed") Notice(Level.WARN, "warn", tr("Notifications are not allowed"), tr("Android cannot show that Slot17 is listening."), button = tr("Allow in Android settings"),
            modifier = Modifier.padding(bottom = 24.dp), tap = allow)
        Group(tr("With the screen off")) { for (c in allChecks(m).takeLast(3)) check(c.level, c.name, c.value, icon = c.icon) }
        Group(tr("Notification")) {
            switch(tr("Show details"), s.liveActivity, tr("Signal, last sound and three buttons")) { v -> m.updateSettings { it.copy(liveActivity = v) } }
            nav(tr("Examples"), if (s.liveActivity) tr("With details") else tr("Short")) { nav.push("examples") }
            nav(tr("Android’s notification settings")) { openNoticeSettings(LocalContextHolder.context) }
        }
        Group(tr("Buttons outside the app")) {
            fact(tr("On the home screen"), "", tr("Touch and hold an empty place, Widgets, Slot17: the last note, Saw police and Saw nothing."))
            fact(tr("In the quick settings"), "", tr("Swipe down twice, edit the tiles, and add Saw police and Saw nothing."))
        }
        if (carMessagesPossible) Group(tr("Android Auto · experimental")) {
            switch(tr("Urgent messages in the car"), s.carMessages, if (BuildConfig.FROM_PLAY) "" else tr("Read out at most every 30 s")) { v -> m.updateSettings { it.copy(carMessages = v) } }
            if (!BuildConfig.FROM_PLAY) nav(tr("How to set it up")) { nav.push("carauto") }
        }
    }
}

/** How the ongoing notification reads, made with the same words as the real one. */
@Composable
fun ExamplesPage(route: Route) {
    val s = LocalModel.current.settings
    val listening = show("Detector running")
    Page(tr("Examples"), route, intro = tr("How the notification reads in each state.")) {
        Group {
            if (s.liveActivity) {
                fun row(icon: String, channel: Int, db: Double, more: String, idle: Boolean = false) =
                    fact("L$channel · " + (if (idle) tr("Idle radio") else levelWord(db, s)) + " · " + decibel(db), "", more, icon)
                val ago = ago(4.0)
                row("bellF", 154, 55.0, listening + " · " + tr("Urgent beep") + " · L154 · " + ago)
                row("bellF", 119, 47.0, listening + " · " + tr("Chime") + " · L119 · " + ago)
                row("plane", 194, 38.0, tr("Aircraft channel") + " · " + listening)
                row("bellOff", 60, 9.8, listening)
                row("ant", 184, 24.0, tr("1 idle radio · {m} min", "m" to 3) + " · " + listening, idle = true)
                fact(listening, "", tr("No recent signal"), "ok", Level.OK)
                fact(listening, "", tr("Very little signal"), "warn", Level.WARN)
                fact(show("Connection lost"), "", tr("Shown as old, never as live"), "bad", Level.BAD)
            } else {
                fact(tr("Slot17 is listening"), "", "", "ok", Level.OK)
                fact(tr("Slot17 lost the Pi"), "", "", "bad", Level.BAD)
            }
        }
    }
}

@Composable
fun AndroidAutoPage(route: Route) = Page(tr("Android Auto"), route, intro = tr("Experimental."), info = {
    Words(tr("Android Auto only shows message apps it knows. An app installed from the download needs unknown sources switched on there."), head = tr("Why not from the Play Store"))
}) {
    Group(tr("Set up, once")) {
        fact(tr("1. Install Slot17 from the download, not from the Play Store."), "")
        fact(tr("2. In the Android Auto settings on the phone, tap Version 10 times. Open Developer settings from the menu and switch on Unknown sources."), "")
        fact(tr("3. Switch on urgent messages on the previous page."), "")
    }
}

@Composable
fun LocationPage(route: Route) {
    val m = LocalModel.current
    val context = LocalContext.current
    val s = m.settings
    m.nowMs
    val allowed = locationAllowed(context)
    var refused by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { got ->
        if (got[Manifest.permission.ACCESS_FINE_LOCATION] == true) { m.updateSettings { it.copy(recordLocation = true) }; m.location.start() }
        else refused = true
    }
    fun allow() = ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    val on = s.recordLocation && allowed
    Page(tr("Location"), route, info = {
        Words(tr("Only to look back at a drive: which roads the alerts came with. It never changes when a sound plays."), head = tr("What it is for"))
        Words(tr("It stays on this phone, and with a private link goes to your own server with alerts and notes after a drive. Sharing places with support is a separate choice, made per package."), head = tr("Where it goes"))
    }) {
        if ((s.recordLocation || refused) && !allowed) Notice(Level.WARN, "warn", tr("Location is not allowed"), tr("That is fine. Slot17 works exactly the same; alerts and notes just have no place."), button = if (refused) tr("Allow in Android settings") else tr("Allow"),
            modifier = Modifier.padding(bottom = 24.dp)) { if (refused) openAppSettings(context) else allow() }
        Group {
            switch(tr("Save where I was"), on, tr("The route of a drive, and the place of each alert and note")) { v -> if (v && !allowed) allow() else m.updateSettings { it.copy(recordLocation = v) } }
            fact(tr("State"), if (on) show(m.locationStatus) else tr("Off"))
        }
        Group(tr("What is saved")) {
            fact(tr("From now on"), if (on && m.location.place != null) tr("Time and place") else tr("Time only"))
            fact(tr("Earlier alerts and notes"), tr("Stay as they are"))
        }
    }
}

@Composable
fun DemoPage(route: Route) {
    val m = LocalModel.current
    val nav = LocalNav.current
    Page(tr("Demo"), route, info = {
        Words(tr("It shows sample signals so you can see how the app behaves. Nothing is received. A strip on Live says so for as long as the demo is on."), head = tr("What the demo does"))
    }) {
        Group { switch(tr("Demo"), m.demo, tr("Sample signals; nothing is sent to the Pi")) { if (it) { startDemo(nav, m); nav.say(tr("Demo is on. Live now shows sample signals.")) } else leaveDemo(nav, m) } }
    }
}

@Composable
fun AboutPage(route: Route) {
    val m = LocalModel.current
    val nav = LocalNav.current
    val context = LocalContext.current
    val r = m.release
    val newer = m.appUpdate
    Page(tr("About and updates"), route, info = {
        if (!BuildConfig.FROM_PLAY) Words(tr("The app downloads the newest release itself. The first time, Android asks once whether Slot17 may install apps; then it asks you to confirm each install. Your settings stay."), head = tr("Updates"))
        Words(tr("A new app or Pi software version is announced once per version, not at every start."), head = tr("Update notices"))
    }) {
        Group(tr("Versions")) {
            fact(tr("App"), AppModel.version)
            fact(tr("Pi software"), m.carStateNow?.software ?: tr("Unknown"))
            if (r != null) fact(tr("Newest release"), tr("App {a}, Pi {b}", "a" to (r.android ?: "–"), "b" to (r.software ?: "–")))
        }
        if (!BuildConfig.FROM_PLAY) Group(tr("Update"), footer = m.updateState?.let { show(it) } ?: "") {
            if (newer != null) act(tr("Download and install {v}", "v" to newer), icon = "upd", enabled = !m.demo) {
                nav.ask(tr("Download and install {v}?", "v" to newer), tr("The app downloads the newest release. Android then asks you to confirm the install. Your settings stay."), DialogButton(tr("Cancel")),
                    DialogButton(tr("Download"), primary = true) { m.installUpdate() })
            } else fact(tr("App"), if (r?.android != null) tr("Up to date") else tr("Known when the server or the Pi reports"))
            act(tr("Open the release on GitHub"), icon = "link") { open(context, r?.url ?: "$GITHUB/releases/latest") }
        }
        Group(tr("Good to know")) {
            nav(tr("What Slot17 cannot tell you")) { nav.push("limits") }
            nav(tr("Settings from your server"), if (m.settings.overrides.isEmpty()) "" else tr("Changed here: {n}", "n" to m.settings.overrides.size)) { nav.push("server") }
        }
        Group(tr("More")) {
            act(tr("Website"), icon = "link") { open(context, WEBSITE) }
            act(tr("Privacy policy"), icon = "link") { open(context, "$WEBSITE/privacy.html") }
            act("GitHub", icon = "link") { open(context, GITHUB) }
            act("Discord", icon = "link") { open(context, DISCORD) }
        }
    }
}

@Composable
fun LimitsPage(route: Route) = Page(tr("What Slot17 cannot tell you"), route, intro = tr("Only signals the Pi recognises are shown. Silence tells you nothing about traffic.")) {
    Group(tr("It cannot tell you")) {
        fact(tr("Who is transmitting"), "", tr("It recognises the pattern of a TETRA radio. It does not decode calls, so it knows no service and no vehicle."))
        fact(tr("How far away a radio is"), "", tr("A strong signal can come from far away, and a weak one from close by."))
        fact(tr("Where a radio is"), "", tr("One antenna receives from all sides, so there is no direction."))
        fact(tr("Whether the road is clear"), "", tr("A radio that is switched off sends nothing, and radios that talk directly to each other are not received."))
    }
    Group(tr("It does tell you")) {
        fact(tr("That a TETRA signal was received"), "", tr("On one of the channels between 380 and 385 MHz. It only receives."))
        fact(tr("How strong it was"), "", tr("In dB above the noise of that channel."))
        fact(tr("Whether it made a sound"), "", tr("And if not, why not."))
    }
    Group(tr("Idle radios")) {
        fact(tr("A short pulse about every 4 seconds"), "", tr("A radio that is on but not in a call. Shown from 10 dB, listed after active signals, kept for 13 seconds, never shown as urgent and not listed in History."))
        fact(tr("Aircraft channels L190 to L199"), "", tr("Used by police and ambulance helicopters in the air. They stay visible when their sound is off. A helicopter low over the road uses the normal channels."))
    }
}

/** The names of the rules a person can have changed, as the pages call them. */
private fun ruleName(key: String): String = when (key) {
    "red" -> tr("Strong starts at"); "yellow" -> tr("Medium starts at"); "quiet" -> tr("Fewer chimes"); "urgent" -> tr("Urgent beep"); "repeatNeeded" -> tr("Only after two matches")
    "aircraftSound" -> tr("Aircraft channels"); "standbySound" -> tr("Idle radios"); "linkLostTone" -> tr("Connection lost tone"); "summaryWindow" -> tr("Count a note for a sound within"); "antennaWarning" -> tr("Warn about very little signal"); else -> show(key)
}

@Composable
fun ServerSettingsPage(route: Route) {
    val m = LocalModel.current
    val nav = LocalNav.current
    val changed = m.settings.overrides.sorted()
    Page(tr("Settings from your server"), route, info = {
        Words(tr("Levels, timings, messages and the words can be changed on the server without a new app. Anything you change here stays yours."), head = tr("What the server can change"))
        Words(tr("Only your own level changes are cleared. It never switches the sound on or off and never changes the volume."), head = tr("Using the server settings again"))
    }) {
        Group(tr("In use")) { fact(tr("Rules"), show(m.configStatus)) }
        Group(tr("Your own changes")) { if (changed.isEmpty()) fact(tr("None"), "") else for (k in changed) fact(ruleName(k), when (k) { "red" -> whole(m.settings.red) + " dB"; "yellow" -> whole(m.settings.yellow) + " dB"; else -> "" }) }
        Buttons(if (m.demo) tr("Not in the demo.") else if (!m.hasLink) tr("Checking for new settings needs a private link.") else "") {
            Btn(tr("Check for new settings"), icon = "upd", enabled = m.hasLink && !m.demo) { m.fetchConfig(); nav.say(tr("Asked the server for its settings.")) }
            Btn(tr("Use the server settings again"), enabled = changed.any { it in AlertSettings.LEVELS }) {
                nav.ask(tr("Use the server’s levels again?"), tr("Only your own level changes are cleared. It never switches the sound on or off and never changes the volume."), DialogButton(tr("Cancel")),
                    DialogButton(tr("Use them"), primary = true) { m.useServerSettings(); nav.say(tr("The server’s levels are in use again.")) })
            }
        }
    }
}
