package nl.slot17.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.slot17.app.AppModel
import nl.slot17.app.DisplayStyle
import nl.slot17.app.Tab
import nl.slot17.app.ago
import nl.slot17.app.clock
import nl.slot17.app.decibel
import nl.slot17.app.idleText
import nl.slot17.app.levelWord
import nl.slot17.app.show
import nl.slot17.app.soundWord
import nl.slot17.core.AlertSettings
import nl.slot17.core.Level
import nl.slot17.core.MeterRow
import nl.slot17.core.Meters
import nl.slot17.core.Sighting
import nl.slot17.core.SoundKind
import nl.slot17.core.k
import nl.slot17.core.tr
import nl.slot17.core.trText

// ---- The meter ----

enum class Tone { WEAK, MEDIUM, STRONG, URGENT, IDLE, OLD }

fun toneOf(strength: Double?, settings: AlertSettings): Tone = when {
    strength == null -> Tone.OLD
    strength >= settings.urgentLevel -> Tone.URGENT
    strength >= settings.effectiveRed -> Tone.STRONG
    strength >= settings.yellow -> Tone.MEDIUM
    else -> Tone.WEAK
}

/** A burst from more than this long ago is drawn grey: it says little about now. */
const val OLD_S = 20.0

fun toneOf(row: MeterRow, settings: AlertSettings): Tone =
    if (row.age > OLD_S) Tone.OLD else if (row.standby) Tone.IDLE else toneOf(row.strength, settings)

private val builtInStyle = DisplayStyle()

/** The colour for a text or a bar; the server's own colours only where it set other ones than the built-in. */
@Composable
fun toneColour(tone: Tone, fill: Boolean): Color {
    val own = LocalModel.current.style
    fun server(value: String, standard: String): Color? = value.takeIf { !it.equals(standard, ignoreCase = true) }
        ?.let { runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull() }
    return when (tone) {
        Tone.WEAK -> server(own.weak, builtInStyle.weak) ?: if (fill) pal.weakFill else pal.weak
        Tone.MEDIUM -> server(own.silent, builtInStyle.silent) ?: if (fill) pal.mediumFill else pal.medium
        Tone.STRONG, Tone.URGENT -> server(own.chime, builtInStyle.chime) ?: if (fill) pal.strongFill else pal.strong
        Tone.IDLE -> if (fill) pal.idleFill else pal.idle
        Tone.OLD -> if (fill) pal.t3 else pal.t2
    }
}

/**
 * Ten segments from weak to strong. Idle radios are hollow, urgent has a bold line round it, so the kinds differ
 * without their colours. The little bell stands at the level from which a chime can sound.
 */
@Composable
fun Meter(strength: Double?, tone: Tone, settings: AlertSettings, modifier: Modifier, mini: Boolean = false, bell: Boolean = false, urgent: Boolean = tone == Tone.URGENT) {
    val lit = if (strength == null) 0 else Meters.level(strength, settings.urgentLevel)
    val fill = toneColour(tone, true)
    val empty = pal.seg
    val outline = LocalModel.current.style.strongOutline.takeIf { !it.equals(builtInStyle.strongOutline, ignoreCase = true) }
        ?.let { runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull() } ?: pal.tx
    val light = !pal.dark && (tone == Tone.MEDIUM)
    Box(modifier.drawBehind {
        val gap = (if (mini) 1.5.dp else 4.dp).toPx()
        val h = (size.height - gap * 9) / 10
        val r = CornerRadius((if (mini) 1.dp else 4.dp).toPx())
        for (i in 0 until 10) {
            val top = size.height - (i + 1) * h - i * gap
            if (i >= lit) { drawRoundRect(empty, Offset(0f, top), Size(size.width, h), r); continue }
            if (tone == Tone.IDLE) {
                val w = (if (mini) 1.dp else 2.dp).toPx()
                drawRoundRect(fill, Offset(w / 2, top + w / 2), Size(size.width - w, h - w), r, Stroke(w))
            } else {
                drawRoundRect(fill, Offset(0f, top), Size(size.width, h), r)
                if (light && !mini) { val w = 1.5.dp.toPx(); drawRoundRect(Color(0xFF8A6500), Offset(w / 2, top + w / 2), Size(size.width - w, h - w), r, Stroke(w)) }
            }
        }
        if (urgent) {
            val w = (if (mini) 1.5.dp else 3.dp).toPx(); val out = (if (mini) 2.dp else 6.dp).toPx()
            drawRoundRect(outline, Offset(-out, -out), Size(size.width + 2 * out, size.height + 2 * out), CornerRadius((if (mini) 3.dp else 10.dp).toPx()), Stroke(w))
        }
    }) {
        if (bell) {
            val part = ((settings.effectiveRed - 6) / (settings.urgentLevel - 6)).coerceIn(0.05, 0.95).toFloat()
            Box(Modifier.fillMaxHeight().offset(x = (-26).dp)) {
                Column(Modifier.fillMaxHeight()) {
                    Spacer(Modifier.weight(1f - part)); Box(Modifier.height(0.dp).wrapContentHeight(unbounded = true)) { Sym("bell", 16.dp, pal.t2) }; Spacer(Modifier.weight(part))
                }
            }
        }
    }
}

// ---- One reading in words ----

class Reading(val row: MeterRow, val tone: Tone, val word: String, val outcome: Outcome?, m: AppModel) {
    val channel = "L${row.ch}"
    val level = decibel(row.strength)
    val age = (if (row.age > OLD_S || row.approxTime) tr("about {x}", "x" to ago(row.age)) else ago(row.age))
    val trend = if (row.standby) when (row.trend) { "rising" -> tr("getting stronger"); "falling" -> tr("getting weaker"); else -> "" }
        else if (row.rising) tr("getting stronger") else ""
    val ageLong = if (trend.isEmpty()) age else "$age · $trend"
    val tags: List<Pair<String, String>> = buildList {
        if (row.standby || row.radios > 0) add("pulse" to idleText(row))
        if (row.air) add("plane" to tr("Aircraft channel"))
        if (row.call) add("pulse" to tr("Call")) else if (row.frequent) add("pulse" to show(m.style.frequentText))
    }
    val spoken = (listOf(word, channel) + tags.map { it.second } + listOf(if (row.strength == null) level else "$level ${tr("above noise")}", ageLong, outcome?.text ?: ""))
        .filter { it.isNotEmpty() }.joinToString(", ")
}

fun readingOf(m: AppModel, row: MeterRow): Reading {
    val tone = toneOf(row, m.settings)
    return Reading(row, tone, levelWord(row, m.settings, m.style), outcomeOf(m, row), m)
}

/** Every channel on the screen now, strongest first. */
fun readings(m: AppModel): List<Reading> = if (!m.live || !m.showBars) emptyList() else (m.meters + m.extraMeters).map { readingOf(m, it) }

/** The word in one line, as large as fits. */
@Composable
private fun BigWord(text: String, colour: Color, max: Int = 52) {
    BasicText(text, style = TextStyle(color = colour, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp), maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 18.sp, maxFontSize = max.sp, stepSize = 1.sp))
}

/** The letters of the reading: smaller where the phone lies sideways, so that every line of it stays in view. */
private class HeroSizes(val word: Int = 52, val channel: Int = 28, val level: Int = 20, val age: Int = 16, val tag: Int = 14)
private val SIDEWAYS = HeroSizes(44, 24, 17, 14)
private val SMALL_SIDEWAYS = HeroSizes(40, 20, 15, 13, 13)

@Composable
private fun Hero(r: Reading, m: AppModel, modifier: Modifier, meterWidth: Dp = 96.dp, sizes: HeroSizes = HeroSizes()) {
    val nav = LocalNav.current
    val large = LocalLargeText.current
    val gap = if (meterWidth < 80.dp) 16.dp else 24.dp
    // The meter is as high as its place, and higher when the lines beside it need more.
    androidx.compose.ui.layout.Layout(modifier = modifier.semantics(mergeDescendants = true) { contentDescription = r.spoken; role = Role.Button }.clickable { openReading(nav, m, r.row.ch) }, content = {
        Meter(r.row.strength, r.tone, m.settings, Modifier, bell = !r.row.standby)
        Column(Modifier.unread(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BigWord(r.word, toneColour(r.tone, false), sizes.word)
            T(r.channel, sizes.channel, weight = 700)
            T(buildAnnotatedString { withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(r.level) }; if (r.row.strength != null) append(" " + tr("above noise")) }, sizes.level)
            T(r.ageLong, sizes.age, color = pal.t2)
            for ((icon, text) in r.tags) Row(verticalAlignment = Alignment.CenterVertically) { Sym(icon, 18.dp, pal.t2); Spacer(Modifier.width(6.dp)); T(text, sizes.tag, color = pal.t2, weight = 500) }
        }
    }) { (meter, words), room ->
        val beside = meterWidth.roundToPx() + gap.roundToPx()
        val text = words.measure(androidx.compose.ui.unit.Constraints(maxWidth = maxOf(0, room.maxWidth - beside)))
        val high = maxOf(room.minHeight, text.height)
        val bars = meter.measure(androidx.compose.ui.unit.Constraints.fixed(meterWidth.roundToPx(), if (large) 200.dp.roundToPx() else high))
        layout(room.maxWidth, maxOf(high, bars.height)) {
            bars.placeRelative(0, (maxOf(high, bars.height) - bars.height) / 2)
            text.placeRelative(beside, (maxOf(high, bars.height) - text.height) / 2)
        }
    }
}

@Composable
fun T(text: androidx.compose.ui.text.AnnotatedString, size: Int, modifier: Modifier = Modifier, color: Color = pal.tx) =
    BasicText(text, modifier, TextStyle(color = color, fontSize = size.sp, lineHeight = (size * 1.35f).sp))

@Composable
private fun NoSignal(m: AppModel, modifier: Modifier, meterWidth: Dp = 96.dp) {
    val last = m.alerts.firstOrNull()?.takeIf { m.nowMs - it.atMs < 12 * 3_600_000L }
    val text = if (last == null) tr("Nothing received on this drive so far.")
        else tr("Last signal: {ch}, {w}, {t}.", "ch" to "L${last.channel}", "w" to levelWord(last.strength, m.settings), "t" to clock(last.atMs))
    Row(modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Meter(null, Tone.OLD, m.settings, Modifier.width(meterWidth).then(if (LocalLargeText.current) Modifier.height(200.dp) else Modifier.fillMaxHeight()))
        Spacer(Modifier.width(24.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BigWord(tr("No signal"), pal.t2, 32)
            T(text, 16)
            T(tr("380 to 385 MHz. Recognises TETRA bursts without decoding calls."), 14, color = pal.t2)
        }
    }
}

@Composable
private fun FaultBlock(f: Fault, modifier: Modifier) {
    val nav = LocalNav.current
    Column(modifier.padding(horizontal = 0.dp), verticalArrangement = Arrangement.Center) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(when (f.level) { Level.BAD -> pal.strongFill; Level.WARN -> pal.mediumFill; else -> pal.s3 }), contentAlignment = Alignment.Center) {
                Sym(f.icon, 28.dp, when (f.level) { Level.BAD -> Color.White; Level.WARN -> Color(0xFF1C1B19); else -> pal.tx })
            }
            Spacer(Modifier.width(12.dp))
            T(f.title, 24, Modifier.weight(1f).semantics { heading(); liveRegion = LiveRegionMode.Polite }, weight = 700)
        }
        T(f.text, 16, Modifier.padding(top = 10.dp))
        if (f.button.isNotEmpty()) Btn(f.button, Modifier.padding(top = 14.dp), Kind.MAIN, enabled = !f.busy) { f.tap(nav) }
    }
}

// ---- The lines round it ----

@Composable
private fun StatusLine(m: AppModel, f: Fault?, tight: Boolean = false) {
    val nav = LocalNav.current
    val title = if (f != null && !f.alive) tr("Not live") else tr("Listening")
    val age = m.carStateAge?.takeIf { it.isFinite() }
    val sub = when {
        f != null && !f.alive && f.waiting -> if (m.hasLink) tr("Private link") else tr("Bluetooth")
        f != null && !f.alive -> age?.let { tr("Last update {x}", "x" to ago(it)) } ?: ""
        age == null || m.demo -> m.routeName()
        else -> m.routeName() + " · " + tr("updated {x}", "x" to ago(age))
    }
    val icon = if (f == null) "ant" else if (f.alive) "warn" else if (f.waiting) "wait" else "lost"
    val tone = if (f == null) pal.ok else if (f.waiting) pal.t2 else pal.of(f.level)
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = tr("Is it working?"), role = Role.Button) { openStatus(nav, m) }
        .padding(horizontal = if (tight) 8.dp else 16.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Sym(icon, 24.dp, tone); Spacer(Modifier.width(if (tight) 8.dp else 12.dp))
        Column(Modifier.weight(1f)) { T(title, if (tight) 17 else 24, weight = 700); if (sub.isNotEmpty()) T(sub, 14, color = pal.t2) }
    }
}

@Composable
private fun SoundLine(m: AppModel) {
    val nav = LocalNav.current
    val s = m.settings
    val problem = m.audio.problem?.takeIf { !m.demo || m.audio.armed }
    val (icon, main, rest) = when {
        !s.sound -> Triple("spkOff", tr("Sound off"), tr("tap to change"))
        problem != null -> Triple("warn", tr("No sound"), "· " + show(problem))
        m.mutedSeconds > 0 -> Triple("spkMute", tr("Muted") + " · ${m.mutedSeconds} s", "")
        else -> Triple("spk", tr("Sound on"), "· " + outputName(m) + if (s.quiet) " · " + tr("fewer chimes") else "")
    }
    val off = !s.sound || problem != null
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { nav.go(Tab.SETTINGS, "sounds") }.padding(horizontal = 16.dp)
        .semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Sym(icon, 20.dp, if (problem != null && s.sound) pal.medium else pal.tx); Spacer(Modifier.width(16.dp))
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            if (off) Box(Modifier.clip(RoundedCornerShape(6.dp)).background(pal.pri).padding(horizontal = 8.dp, vertical = 1.dp)) { T(main, 14, color = pal.onPri, weight = 700) }
            else T(main, 14, weight = 700)
            if (rest.isNotEmpty()) T(rest, 14, color = pal.t2)
        }
    }
}

/** The name of the output in the reader's language; a Bluetooth name stays as it is. */
fun outputName(m: AppModel): String {
    val name = m.audio.routeName
    val own = Regex("""\((.+)\)""").find(name)?.groupValues?.get(1)
    return own ?: if (m.audio.routeIsCar) tr("Car audio") else if (name.startsWith("speaker")) tr("Phone speaker") else show(name.removeSuffix(", car mode"))
}

@Composable
private fun OutcomeLine(hero: Reading?, f: Fault?) {
    val o = hero?.outcome
    Row(Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        if (o != null) {
            Sym(if (o.sounded) "bellF" else "bellOff", 20.dp, if (o.sounded) pal.tx else pal.t2); Spacer(Modifier.width(8.dp))
            T(o.text, 14, color = if (o.sounded) pal.tx else pal.t2, weight = if (o.sounded) 700 else 500, lines = 2)
        } else if (hero == null && f != null && f.small.isNotEmpty()) {
            if (f.alive) { Box(Modifier.size(10.dp).clip(CircleShape).background(pal.ok)); Spacer(Modifier.width(8.dp)) }
            T(f.small, 14, color = pal.t2, weight = 500)
        }
    }
}

@Composable
private fun LastSoundLine(m: AppModel, hero: Reading?) {
    val nav = LocalNav.current
    val last = m.alerts.firstOrNull { it.sound != null && m.nowMs - it.atMs < 12 * 3_600_000L }
    if (last != null && last.id == hero?.outcome?.record?.id) { Spacer(Modifier.heightIn(min = 40.dp)); return }
    val since = last?.let { (m.nowMs - it.atMs) / 1000.0 }
    val text = if (last == null) tr("none yet this drive") else soundWord(last.sound) + " · L${last.channel} · " + if (since!! < 3600) ago(since) else clock(last.atMs)
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { nav.go(Tab.HISTORY) }.padding(horizontal = 16.dp)
        .semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Sym("bell", 18.dp, pal.t2); Spacer(Modifier.width(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) { T(tr("Last sound:"), 13, color = pal.t2); T(text, 13, weight = 700) }
    }
}

@Composable
fun OtherRow(r: Reading, m: AppModel) {
    val nav = LocalNav.current
    val tone = toneColour(r.tone, false)
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(12.dp)).semantics { contentDescription = r.spoken }
        .clickable(role = Role.Button) { openReading(nav, m, r.row.ch) }.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Meter(r.row.strength, r.tone, m.settings, Modifier.size(18.dp, 40.dp), mini = true)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f).unread()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                T(r.channel, 16, weight = 700); T(r.word, 16, color = tone, weight = 700); if (r.row.air) Sym("plane", 18.dp, pal.t2)
            }
            r.outcome?.let { o -> Row(verticalAlignment = Alignment.CenterVertically) {
                Sym(if (o.sounded) "bellF" else "bellOff", 16.dp, pal.t2); Spacer(Modifier.width(6.dp)); T(o.short, 13, color = pal.t2, lines = 2) } }
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.unread(), horizontalAlignment = Alignment.End) { T(r.level, 14, color = pal.t2, weight = 600); T(r.age, 13, color = pal.t2) }
    }
}

@Composable
private fun MoreRow(m: AppModel, all: List<Reading>, from: Int) {
    val nav = LocalNav.current
    val n = all.size - from
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) {
        nav.open(tr("More signals")) {
            Card17(padding = 0.dp) { readings(m).drop(from).forEach { OtherRow(it, m) } }
            Words(trText(LIMITS))
        }
    }.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        T(if (n == 1) tr("1 more signal") else tr("{n} more signals", "n" to n), 14, Modifier.weight(1f), weight = 600); Sym("chevR", 20.dp, pal.t3)
    }
}

val LIMITS = k("Strength is dB above the channel’s own noise. It is not a distance and not a specific vehicle.")

/** Also while muted: it goes on after that. */
private fun fewerChimes(m: AppModel) = m.settings.quiet && m.settings.sound

@Composable
private fun Banners(m: AppModel, beside: Fault?) {
    val nav = LocalNav.current
    @Composable fun line(back: Color, icon: String, text: String, button: String = "", tap: (() -> Unit)? = null) =
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(12.dp)).background(back)
            .then(if (tap != null && button.isEmpty()) Modifier.clickable(role = Role.Button, onClick = tap) else Modifier).padding(start = 14.dp, end = 6.dp).heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Sym(icon, 20.dp); Spacer(Modifier.width(10.dp)); T(text, 13, Modifier.weight(1f).padding(vertical = 8.dp), weight = 600)
            if (button.isNotEmpty() && tap != null) Btn(button, kind = Kind.TEXT, tap = tap)
        }
    if (m.demo) line(pal.sec, "demo", tr("Demo · sample signals, nothing is received"), tr("Leave demo")) { leaveDemo(nav, m) }
    if (m.banner.isNotEmpty()) line(pal.infoBg, "info", tr("From your server: {message}", "message" to show(m.banner)))
    if (fewerChimes(m)) line(pal.s3, "bell", tr("Fewer chimes: from {n} dB. Urgent beeps unchanged.", "n" to whole(m.settings.effectiveRed)))
    if (beside != null) line(pal.warnBg, beside.icon, beside.title + ". " + beside.small) { beside.tap(nav) }
}

fun leaveDemo(nav: Nav, m: AppModel) {
    m.switchDemo(false)
    nav.stacks.clear()
    nav.hideToast()
    m.selectTab(Tab.LIVE)
    nav.say(tr("Demo ended."))
}

// ---- What I saw, and Mute ----

@Composable
private fun SawTray(m: AppModel, columns: Int, modifier: Modifier = Modifier, brief: Boolean = false, tight: Boolean = false) {
    val haptic = LocalHapticFeedback.current
    val nav = LocalNav.current
    var undone by remember { mutableStateOf("") }
    val last = m.sightings.firstOrNull { !it.isRecordingRequest }?.takeIf { m.nowMs - it.seenAtMs in -1500..120_000 && it.id != undone }
    val fresh = last != null && m.nowMs - last.seenAtMs < 8_000
    Column(modifier.fillMaxWidth().padding(horizontal = if (tight) 8.dp else 16.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = if (tight) 4.dp else 16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (last == null) T(tr("What I saw"), 14, Modifier.weight(1f).semantics { heading() }, pal.t2, 600)
            else {
                if (!tight) { Sym(if (noteLevel(last) == Level.IDLE) "note" else iconOf(noteLevel(last)), 18.dp, if (noteLevel(last) == Level.WARN) pal.medium else pal.t2); Spacer(Modifier.width(8.dp)) }
                val words = noteName(last) + " · " + if (brief) clock(last.seenAtMs) else noteState(last)
                T(words, 13, Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }, pal.t2, 600, height = 16.sp)
                val undo = { m.deleteSighting(last.id); undone = last.id }
                if (fresh && tight) IconBtn("undo", tr("Undo")) { undo() }
                else if (fresh) Box(Modifier.heightIn(min = 36.dp).clip(CircleShape).clickable(role = Role.Button) { undo() }.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                    T(tr("Undo"), 14, weight = 700)
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (line in noteKinds().chunked(columns)) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (k in line) {
                    val nothing = k.label == Sighting.Label.NOTHING
                    val on = last?.label == k.label && m.nowMs - last.seenAtMs < 3_000
                    Column(Modifier.weight(1f).fillMaxHeight().heightIn(min = 56.dp).clip(RoundedCornerShape(16.dp))
                        .background(if (on) pal.pri else if (nothing) Color.Transparent else pal.s3)
                        .then(if (nothing) Modifier.border(1.dp, pal.outline, RoundedCornerShape(16.dp)) else Modifier)
                        .clickable(role = Role.Button) {
                            if (m.mark(k.label)) haptic.performHapticFeedback(HapticFeedbackType.LongPress) else nav.say(tr("Already noted a moment ago"))
                        }
                        .semantics { contentDescription = k.long }.padding(horizontal = 2.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Sym(k.icon, 22.dp, if (on) pal.onPri else pal.tx)
                        Capped { BasicText(k.short, Modifier.padding(top = 2.dp).unread(), TextStyle(color = if (on) pal.onPri else pal.tx, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center),
                            maxLines = 1, autoSize = TextAutoSize.StepBased(7.sp, 12.sp, 0.5.sp)) }
                    }
                }
                repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun MuteButton(m: AppModel, modifier: Modifier = Modifier) {
    val off = !m.settings.sound
    val muted = m.mutedSeconds > 0
    val (icon, label, small) = when {
        off -> Triple("spkOff", tr("Sound is off"), tr("Tap to turn on"))
        muted -> Triple("spkMute", tr("Muted · {n} s", "n" to m.mutedSeconds), tr("Tap to undo"))
        else -> Triple("spkMute", tr("Mute 30 s"), "")
    }
    val shape = RoundedCornerShape(28.dp)
    val front = if (muted) pal.onPri else if (off) pal.tx else pal.onSec
    val part = m.mutedSeconds / 30f
    val bar = pal.outline.copy(alpha = 0.45f)
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp).clip(shape).background(if (off) Color.Transparent else if (muted) pal.pri else if (m.live) pal.sec else pal.s3)
        .drawBehind { if (muted) drawRect(bar, size = Size(size.width * part, size.height)) }
        .then(if (off) Modifier.border(1.5.dp, pal.outline, shape) else Modifier)
        .clickable(role = Role.Button) { if (off) m.updateSettings { it.copy(sound = true) } else m.toggleMute() }
        .semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        Sym(icon, 22.dp, front); Spacer(Modifier.width(12.dp))
        FlowRow(Modifier.weight(1f, fill = false), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), itemVerticalAlignment = Alignment.CenterVertically) {
            T(label, 16, color = front, weight = 700, align = TextAlign.Center)
            if (small.isNotEmpty()) T(small, 13, color = front, align = TextAlign.Center)
        }
    }
}

// ---- The two layouts ----

@Composable
fun LivePage(m: AppModel) {
    val large = LocalLargeText.current
    val narrow = LocalConfiguration.current.screenWidthDp < 350
    val columns = if (large || narrow) 3 else 5
    val f = faultOf(m)
    val all = readings(m)
    val hero = all.firstOrNull()
    val beside = f?.takeIf { hero != null }
    val banners = m.demo || m.banner.isNotEmpty() || fewerChimes(m) || beside != null
    // A banner on a small phone takes its room from the meter, so the whole reading stays in view.
    val low = banners && LocalConfiguration.current.screenHeightDp < 700
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).padding(top = 8.dp)) {
        val upper = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
        Column(upper) {
            StatusLine(m, f); SoundLine(m); Banners(m, beside)
            val zone = Modifier.fillMaxWidth().then(if (large) Modifier.heightIn(min = 244.dp) else if (hero == null) Modifier.height(264.dp) else Modifier.heightIn(min = if (low) 200.dp else 264.dp)).padding(start = 32.dp, end = 16.dp, top = 10.dp, bottom = 10.dp)
            if (hero != null) Hero(hero, m, zone) else if (f != null) FaultBlock(f, zone) else NoSignal(m, zone)
            Column(Modifier.padding(start = 16.dp)) { OutcomeLine(hero, f); LastSoundLine(m, hero) }
            val cap = if (banners && !large) 1 else 2
            Column(Modifier.padding(horizontal = 16.dp)) { Others(m, all, cap) }
            if (large) { SawTray(m, columns, Modifier.padding(top = 16.dp)); Spacer(Modifier.height(16.dp)) }
        }
        if (!large) SawTray(m, columns)
        MuteButton(m, Modifier.padding(start = 16.dp, end = 16.dp, top = if (large) 8.dp else 16.dp, bottom = 8.dp))
    }
}

/** At most [cap] lines: the last one says how many more there are when they do not all fit. */
@Composable
private fun ColumnScope.Others(m: AppModel, all: List<Reading>, cap: Int) {
    val rest = all.drop(1)
    val shown = if (rest.size <= cap) rest.size else cap - 1
    for (i in 0 until shown) { if (i > 0) Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(1.dp).background(pal.line)); OtherRow(rest[i], m) }
    if (rest.size > shown) MoreRow(m, all, 1 + shown)
}

/** Sideways in a holder: the state, the reading and the buttons beside each other. */
@Composable
fun Dashboard(m: AppModel) {
    val large = LocalLargeText.current
    val f = faultOf(m)
    val all = readings(m)
    val hero = all.firstOrNull()
    val beside = f?.takeIf { hero != null }
    // A small phone sideways: the outer columns are under 200 dp wide.
    val tight = LocalConfiguration.current.screenWidthDp < 720
    Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
            StatusLine(m, f, tight); SoundLine(m); Banners(m, beside)
            Column(Modifier.padding(horizontal = if (tight) 8.dp else 16.dp, vertical = 8.dp)) { CompositionLocalProvider(LocalRowRoom provides if (tight) 0 else 14) { Group { for (c in chainChecks(m)) check(c.level, c.name, c.value, icon = c.icon) } } }
        }
        Column(Modifier.weight(1.3f).fillMaxHeight().verticalScroll(rememberScrollState())) {
            val zone = Modifier.fillMaxWidth().then(if (large || hero == null && f != null) Modifier.heightIn(min = 180.dp) else if (hero == null) Modifier.height(210.dp) else Modifier.heightIn(min = 210.dp)).padding(start = 32.dp, top = 8.dp, bottom = 8.dp)
            if (hero != null) Hero(hero, m, zone, if (tight) 56.dp else 80.dp, if (tight) SMALL_SIDEWAYS else SIDEWAYS) else if (f != null) FaultBlock(f, zone) else NoSignal(m, zone, if (tight) 56.dp else 80.dp)
            OutcomeLine(hero, f); Others(m, all, 1); LastSoundLine(m, hero)
        }
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) {
            SawTray(m, 3, brief = true, tight = tight)
            MuteButton(m, Modifier.padding(if (tight) 8.dp else 16.dp))
        }
    }
}
