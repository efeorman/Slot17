package nl.slot17.app

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import nl.slot17.core.Fmt
import nl.slot17.core.AlertSettings
import nl.slot17.core.I18n
import nl.slot17.core.MeterRow
import nl.slot17.core.Meters
import nl.slot17.core.SoundKind
import nl.slot17.core.StandbySound
import nl.slot17.core.k
import nl.slot17.core.tr
import nl.slot17.core.trPattern
import nl.slot17.core.trText

/** A figure with its unit stays in its own order inside Arabic and Hebrew sentences. */
fun ltr(text: String): String = if (Lang.current.rtl) "\u2066$text\u2069" else text

/** What the word for a reading is: the server's own name for an urgent one, where it set one. */
fun levelWord(row: MeterRow, settings: AlertSettings, style: DisplayStyle): String =
    if (hasOwnBadge(row, settings, style)) show(style.strongBadge) else levelWord(row, settings)

private val builtInBadge = DisplayStyle().strongBadge

private fun hasOwnBadge(row: MeterRow, settings: AlertSettings, style: DisplayStyle) =
    !row.standby && row.age <= nl.slot17.app.ui.OLD_S && style.strongBadge.isNotEmpty() && style.strongBadge != builtInBadge && Meters.isStrong(row.strength, settings)

/** A length of time, short: "4 s", "3 min", "2 h". The unit signs are the same in every language. */
fun span(seconds: Double): String {
    val n = seconds.coerceAtLeast(0.0).toLong()
    val text = if (n < 60) tr("{n} s", "n" to n) else if (n < 3600) tr("{n} min", "n" to n / 60)
        else if (n < 172_800) tr("{n} h", "n" to n / 3600) else tr("{n} d", "n" to n / 86_400)
    // A Hebrew or Arabic unit belongs to the text around it; only a Latin one is kept together.
    return if (text.any { it in '\u0590'..'\u06FF' }) text else ltr(text)
}

fun ago(seconds: Double): String = tr("{x} ago", "x" to span(seconds))

fun decibel(value: Double?): String = value?.let { ltr(num(it, if (it >= 20) 0 else 1) + " dB") } ?: tr("no dB reading")

/** A number with the decimal mark of the language. */
fun num(value: Double, decimals: Int): String = I18n.number(Fmt.fixed(value, decimals))

private val MINUTES = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
private val SECONDS = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT)

fun clock(ms: Long, seconds: Boolean = false): String =
    (if (seconds) SECONDS else MINUTES).format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

private fun locale(): Locale = Locale.forLanguageTag(I18n.code)

/** Counts the phone's own days, so two times of one day have the same number. */
fun dayNumber(ms: Long): Long = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()

private var datesFor = ""
private var dates: android.icu.text.SimpleDateFormat? = null

/** Android's own ICU: the pattern can hold letters that java.text does not know (Czech and others). Made once per language. */
private fun dates(): android.icu.text.SimpleDateFormat = dates.takeIf { datesFor == I18n.code + ZoneId.systemDefault().id }
    ?: android.icu.text.SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale(), "EEEdMMM"), locale()).also { dates = it; datesFor = I18n.code + ZoneId.systemDefault().id }

/** "Today", "Yesterday", or the date in the language's own words. */
fun day(ms: Long, now: Long = System.currentTimeMillis()): String {
    return when (dayNumber(now) - dayNumber(ms)) {
        0L -> tr("Today")
        1L -> tr("Yesterday")
        else -> dates().format(Date(ms))
    }
}

fun bytes(size: Long): String = ltr(when {
    size < 1_000_000 -> "${maxOf(1, size / 1000)} kB"
    size < 1_000_000_000 -> "${num(size / 1e6, 1)} MB"
    else -> "${num(size / 1e9, 1)} GB"
})

/** The strength of a reading in one word. The strong and urgent levels are the ones the sounds use. */
fun levelWord(row: MeterRow, settings: AlertSettings): String =
    if (row.standby) tr("Idle radio") else levelWord(row.strength, settings)

fun levelWord(strength: Double?, settings: AlertSettings): String = when {
    strength == null -> tr("Strength unknown")
    strength >= settings.urgentLevel -> tr("Urgent")
    strength >= settings.effectiveRed -> tr("Strong")
    strength >= settings.yellow -> tr("Medium")
    else -> tr("Weak")
}

fun idleText(row: MeterRow): String {
    val minutes = maxOf(1, ((row.since ?: 0.0) / 60).toInt())
    return if (row.radios == 1) tr("1 idle radio · {m} min", "m" to minutes)
        else tr("{n} idle radios · {m} min", "n" to maxOf(1, row.radios), "m" to minutes)
}

fun soundWord(kind: SoundKind?): String = when (kind) {
    SoundKind.URGENT -> tr("Urgent beep")
    SoundKind.CHIME -> tr("Chime")
    SoundKind.CALL -> tr("Call tone")
    SoundKind.STANDBY -> tr("Pip")
    SoundKind.STANDBY_CLOSE -> tr("Double pip")
    else -> tr("Silent")
}

/**
 * A text the app or the Pi stored in English, shown in the reader's language. Texts with a changing part are found by
 * the patterns in [ShownTexts]; the part itself is looked up too. What is not known is shown as it came.
 */
fun show(stored: String): String {
    if (stored.isEmpty()) return stored
    if (stored == StandbySound.VERY_CLOSE.title) return tr("Very strong")     // the stored name says "close", which dB cannot tell
    val text = stored.replace("the car computer", "the Pi").replace("The car computer", "The Pi")
        .replace("this car computer", "this Pi").replace("car computer", "Pi")
    val whole = trText(text)
    if (whole != text || I18n.code == I18n.ENGLISH) return whole
    for ((pattern, names, regex) in patterns) {
        val m = regex.matchEntire(text) ?: continue
        return trPattern(pattern, names.mapIndexed { i, n -> n to show(m.groupValues[i + 1]) }.toTypedArray())
    }
    return text
}

private val PLACE = Regex("""\{(\w+)\}""")

private val patterns: List<Triple<String, List<String>, Regex>> by lazy {
    ShownTexts.patterns.filter { "{" in it }.sortedByDescending { it.replace(PLACE, "").length }.map { p ->
        val names = PLACE.findAll(p).map { it.groupValues[1] }.toList()
        var last = 0
        val regex = buildString {
            for (m in PLACE.findAll(p)) {
                append(Regex.escape(p.substring(last, m.range.first)))
                append(if (m.groupValues[1].toIntOrNull() != null) """(\d+(?:\.\d+)?)""" else "(.+)")
                last = m.range.last + 1
            }
            append(Regex.escape(p.substring(last)))
        }
        Triple(p, names, Regex(regex, RegexOption.DOT_MATCHES_ALL))
    }
}

/**
 * Why a match was silent, in the words of the design. The reasons are stored in English with the alert and stay so in
 * the log and the drive data.
 */
fun silentReason(stored: String): String = when {
    "below the" in stored && "red level" in stored && "Quiet mode" in stored -> tr("Fewer chimes: below its level")
    "below the" in stored && "red level" in stored -> tr("below your chime level")
    stored == "muted by the speaker button" -> tr("muted")
    stored == "sound is switched off" -> tr("sound is off")
    stored == "an aircraft channel, and sound for aircraft is off" -> tr("aircraft channels are set to silent")
    stored.startsWith("“repeat needed”") -> tr("waiting for a second match this minute")
    stored == "the match had no usable strength" -> tr("the match had no usable strength")
    stored.startsWith("the sound failed") -> tr("the sound could not play")
    stored.startsWith("another urgent beep played") -> tr("an urgent beep just played")
    stored.startsWith("this channel's call tone played") -> tr("this channel had its call tone this minute")
    stored.startsWith("another call tone played") -> tr("a call tone just played")
    stored.startsWith("another sound played") -> tr("another sound just played")
    stored.startsWith("this channel chimed") -> tr("this channel chimed just before")
    stored.startsWith("another chime played") -> tr("another chime just played")
    else -> show(stored)
}

/** The words for a stored alert's outcome in the log keep their figures; [k] marks them for the tables. */
internal val storedReasons = listOf(
    k("the link or the detector was not live"),
    k("sound is not armed"),
    k("it reached the phone {0} s old (limit {1} s)"),
)
