package nl.slot17.core

import kotlin.math.abs
import kotlin.math.max
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** Port of ios/Slot17/Core/AlertEngine.swift. Same defaults, same names, same rules. */
@Serializable
data class AlertSettings(
    // As display/app-config.json, which the server sends: without a server these are what counts (27 November 2026:
    // the app chimed from 22 dB there, the server's level being 35).
    val red: Double = 35.0,
    val yellow: Double = 12.0,
    val sound: Boolean = true,
    val urgent: Boolean = true,
    val repeatNeeded: Boolean = false,
    /** Sound for the aircraft channels (1.8.0); off, a helicopter in the air only shows on the meters. */
    val aircraftSound: Boolean = true,
    /** Sound for idle radios (1.11.0): switched on, not talking. Off: they only show, in violet. */
    val standbySound: StandbySound = StandbySound.OFF,
    val antennaWarning: Boolean = true,
    val linkLostTone: Boolean = true,
    val volume: Double = 1.0,
    val beepStyle: BeepStyle = BeepStyle.MIX,
    val keepScreenOn: Boolean = true,
    /** The app's own choice, whatever the phone's: dark unless switched to light. */
    val darkMode: Boolean = true,
    val autoSleepMinutes: Int = 30,
    // Rules the server's settings file can change without an app update.
    val urgentLevel: Double = 50.0,
    val urgentGap: Double = 1.0,
    val anyGap: Double = 6.0,
    val channelGap: Double = 30.0,
    val maxAge: Double = 10.0,
    val quiet: Boolean = false,
    val quietRed: Double = 28.0,
    val quietGap: Double = 30.0,
    /** The soft call tone: a call pattern from this strength up to the chime level. */
    val callLevel: Double = 18.0,
    val callGap: Double = 60.0,     // per channel
    val callAnyGap: Double = 15.0,  // between call tones; never holds back a chime or an urgent beep
    val linkLostAfter: Double = 30.0,
    val receiverQuietWindows: Int = 240,
    val receiverToneRepeat: Double = 300.0,
    val summaryWindow: Double = 120.0,
    val trackEvery: Double = 10.0,
    val recordLocation: Boolean = true,
    /** The ongoing notification (iOS: the Live Activity). */
    val liveActivity: Boolean = true,
    /** The Pi's faults as notifications from this app (only while the app runs). */
    val faultNotices: Boolean = false,
    /** Android only: urgent beeps as a message on the Android Auto screen (CarMessages). */
    val carMessages: Boolean = true,
    /** Settings the operator changed in the app; the server's file leaves these alone. */
    val overrides: Set<String> = emptySet(),
) {
    /** Quiet mode raises the chime level and spaces chimes out. Urgent beeps are never changed by it. */
    val effectiveRed: Double get() = if (quiet) max(red, quietRed) else red
    val effectiveAnyGap: Double get() = if (quiet) max(anyGap, quietGap) else anyGap
    val effectiveChannelGap: Double get() = if (quiet) max(channelGap, quietGap) else channelGap

    /** Back to the app's own rules, again except for anything the operator set in the app. */
    fun restoreBuiltInRules(): AlertSettings {
        val d = AlertSettings()
        fun <T> pick(key: String, mine: T, builtIn: T): T = if (key in overrides) mine else builtIn
        val s = copy(
            red = pick("red", red, d.red), yellow = pick("yellow", yellow, d.yellow),
            urgentLevel = pick("urgentLevel", urgentLevel, d.urgentLevel),
            urgentGap = pick("urgentGap", urgentGap, d.urgentGap), anyGap = pick("anyGap", anyGap, d.anyGap),
            channelGap = pick("channelGap", channelGap, d.channelGap), maxAge = pick("maxAge", maxAge, d.maxAge),
            quietRed = pick("quietRed", quietRed, d.quietRed), quietGap = pick("quietGap", quietGap, d.quietGap),
            callLevel = pick("callLevel", callLevel, d.callLevel), callGap = pick("callGap", callGap, d.callGap),
            callAnyGap = pick("callAnyGap", callAnyGap, d.callAnyGap),
            linkLostAfter = pick("linkLostAfter", linkLostAfter, d.linkLostAfter),
            receiverQuietWindows = pick("receiverQuietWindows", receiverQuietWindows, d.receiverQuietWindows),
            receiverToneRepeat = pick("receiverToneRepeat", receiverToneRepeat, d.receiverToneRepeat),
            summaryWindow = pick("summaryWindow", summaryWindow, d.summaryWindow),
            trackEvery = pick("trackEvery", trackEvery, d.trackEvery),
        )
        return if (s.yellow > s.red) s.copy(yellow = s.red) else s
    }

    /** Takes the server's values, except for anything the operator set in the app. */
    fun apply(config: RemoteConfig): AlertSettings {
        fun <T> take(key: String, mine: T, server: T?): T = if (server != null && key !in overrides) server else mine
        val r = config.rules
        val w = config.warnings
        val s = copy(
            red = take("red", red, r?.redDB), yellow = take("yellow", yellow, r?.yellowDB),
            urgentLevel = take("urgentLevel", urgentLevel, r?.urgentDB),
            urgentGap = take("urgentGap", urgentGap, r?.urgentGapS),
            anyGap = take("anyGap", anyGap, r?.chimeGapAnyS),
            channelGap = take("channelGap", channelGap, r?.chimeGapChannelS),
            maxAge = take("maxAge", maxAge, r?.maxAgeS),
            quietRed = take("quietRed", quietRed, r?.quietRedDB), quietGap = take("quietGap", quietGap, r?.quietGapS),
            callLevel = take("callLevel", callLevel, r?.callDB), callGap = take("callGap", callGap, r?.callGapChannelS),
            callAnyGap = take("callAnyGap", callAnyGap, r?.callGapAnyS),
            linkLostAfter = take("linkLostAfter", linkLostAfter, w?.linkLostAfterS),
            receiverQuietWindows = take("receiverQuietWindows", receiverQuietWindows, w?.receiverQuietWindows),
            receiverToneRepeat = take("receiverToneRepeat", receiverToneRepeat, w?.receiverToneRepeatS),
            summaryWindow = take("summaryWindow", summaryWindow, config.marks?.summaryWindowS),
            trackEvery = take("trackEvery", trackEvery, config.location?.trackEveryS),
        )
        return if (s.yellow > s.red) s.copy(yellow = s.red) else s
    }

    companion object {
        /** What "Use the server settings again" gives back. */
        val LEVELS = setOf("red", "yellow", "quietRed", "quietGap")

        /** The names of settings that differ, used to remember what the operator changed by hand. */
        fun changedKeys(a: AlertSettings, b: AlertSettings): Set<String> = buildSet {
            if (a.red != b.red) add("red")
            if (a.yellow != b.yellow) add("yellow")
            if (a.quietRed != b.quietRed) add("quietRed")
            if (a.quietGap != b.quietGap) add("quietGap")
            if (a.summaryWindow != b.summaryWindow) add("summaryWindow")
        }
    }
}

/**
 * When idle radios make a sound. They are not radios in use, and a tick on every pulse can come hundreds of times an
 * hour, so it is a choice here, and Off stays the default. From 1.12.0 the Pi decides which pulse earns a pip
 * (a strong radio newly there); "New radio" and "Every pulse" of 1.11.0 are read as Strong new radio. From 1.13.0 a
 * radio very close (a pulse of 50 dB, new or already shown) gets a double pip, with Very close alone or with Strong new
 * radio: a user saw police during 60 dB pulses that 1.12.0 left silent.
 */
@Serializable(with = StandbySoundSerializer::class)
enum class StandbySound(val title: String) {
    OFF("Off"),
    VERY_CLOSE("Very close"),
    STRONG_NEW("Strong new radio");

    companion object {
        /** The first Pi software whose pulse_age_s marks only the pulses that earn a pip. */
        const val SINCE = "1.12.0"

        fun of(value: String): StandbySound = entries.firstOrNull { it.title == value }
            ?: if (value == "New radio" || value == "Every pulse") STRONG_NEW else OFF

        /** The mode to use with this Pi software: Off for an older one (it marks every pulse) or unknown. */
        fun effective(chosen: StandbySound, software: String?): StandbySound =
            if (software.isNullOrEmpty() || Updates.isNewer(SINCE, software)) OFF else chosen
    }
}

/** Written as its title; an older app's "New radio" or "Every pulse" reads as Strong new radio. */
object StandbySoundSerializer : KSerializer<StandbySound> {
    override val descriptor = PrimitiveSerialDescriptor("StandbySound", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: StandbySound) = encoder.encodeString(value.title)
    override fun deserialize(decoder: Decoder): StandbySound = StandbySound.of(decoder.decodeString())
}

/**
 * Decides, step by step from the meter rows, when an idle radio sounds. Port of StandbyTicker in AlertEngine.swift.
 * The Pi marks each channel's last pulse that earns a pip (pulse_age_s): a strong radio newly in the list,
 * at most once a minute per channel and 12 s apart. A pip when that mark is new. From 1.13.0 a pulse of 50 dB also
 * marks close_age_s; when the new mark is that one, the double pip.
 */
class StandbyTicker {
    /** Each channel's last mark and when it was seen, to age it by the time since. */
    private val lastAge = mutableMapOf<Int, Pair<Double, Double>>()
    private var pipAt = Double.NEGATIVE_INFINITY

    /** True when a pip should play now. Run it at every step, also with the sound off. */
    fun step(rows: List<MeterRow>, mode: StandbySound, now: Double): Boolean = sound(rows, mode, now) != null

    /** The pip to play now: STANDBY_CLOSE for a radio very close (Very close and Strong new radio), STANDBY for a
     * strong new one (Strong new radio), or null. */
    fun sound(rows: List<MeterRow>, mode: StandbySound, now: Double): SoundKind? {
        var due = false
        var close = false
        for (row in rows) {
            val age = row.pulseAge ?: continue
            if (age > PRESENT) continue
            val ch = row.ch
            // A new mark is at least a second younger than the last one aged since it was seen: a late push makes an
            // age look up to a second younger than it is, and after a gap in the connection the next mark still counts.
            val newer = age <= FRESH_AGE && (lastAge[ch]?.let { (last, at) -> age <= last + (now - at) - NEWER_BY } ?: true)
            val veryClose = row.closeAge?.let { abs(it - age) < 0.05 } ?: false
            if (newer && veryClose && mode != StandbySound.OFF) close = true
            else if (newer && mode == StandbySound.STRONG_NEW) due = true
            lastAge[ch] = age to now
        }
        if (!(due || close) || now - pipAt < MIN_GAP) return null
        pipAt = now
        return if (close) SoundKind.STANDBY_CLOSE else SoundKind.STANDBY
    }

    companion object {
        /** Never two pips closer than this. */
        const val MIN_GAP = 0.6
        /** A mark older than this is no news (the Pi's STANDBY_S). */
        const val PRESENT = 13.0
        /** A mark counts as new when its age is at most this, and this much below the age seen before. Over Bluetooth
         * the whole state comes every 2 s, so a mark can be up to 2 s old when it arrives. */
        const val FRESH_AGE = 3.0
        const val NEWER_BY = 1.0
    }
}

enum class BeepStyle(val title: String) {
    @SerialName("Over music") MIX("Over music"),
    @SerialName("Lower music") DUCK("Lower music"),
    @SerialName("Voice prompt") PROMPT("Voice prompt"),
}

@Serializable
enum class SoundKind {
    /** CALL: soft, for a radio in a call below the chime level. */
    @SerialName("urgent") URGENT,
    @SerialName("chime") CHIME,
    @SerialName("call") CALL,
    @SerialName("warning") WARNING,
    @SerialName("linkLost") LINK_LOST,
    /** A short blip: a widget tap was recorded. Not an alert. */
    @SerialName("marked") MARKED,
    /** A soft pip for an idle radio (1.11.0), when the operator chose one. Not an alert, never logged as one. */
    @SerialName("standby") STANDBY,
    /** Two soft rising pips: an idle radio very close, a pulse of 50 dB (1.13.0). Not an alert either. */
    @SerialName("standbyClose") STANDBY_CLOSE;

    /** The sounds the app had before remote settings existed; used until the server says otherwise. */
    val builtIn: SoundSpec
        get() = when (this) {
            URGENT -> SoundSpec("square", 0.7, 0.005, 0.015,
                notes = listOf(listOf(2000.0, 0.0, 0.135), listOf(2000.0, 0.17, 0.135), listOf(2000.0, 0.34, 0.135)))
            CHIME -> SoundSpec("triangle", 0.65, 0.015, 0.25,
                notes = listOf(listOf(988.0, 0.0, 0.45), listOf(1319.0, 0.17, 0.45)))
            // Softer and lower than the chime: two sine notes, under half its level.
            CALL -> SoundSpec("sine", 0.3, 0.04, 0.35, notes = listOf(listOf(523.0, 0.0, 0.45), listOf(659.0, 0.22, 0.45)))
            WARNING -> SoundSpec("sine", 0.5, 0.03, 0.52, notes = listOf(listOf(392.0, 0.0, 0.55), listOf(294.0, 0.26, 0.55)))
            LINK_LOST -> SoundSpec("sine", 0.5, 0.03, 0.47,
                notes = listOf(listOf(523.0, 0.0, 0.5), listOf(392.0, 0.22, 0.5), listOf(294.0, 0.44, 0.5)))
            MARKED -> SoundSpec("sine", 0.5, 0.005, 0.05, notes = listOf(listOf(1175.0, 0.0, 0.08), listOf(1568.0, 0.09, 0.12)))
            // One short, soft pip, below every alert: it may come every 4 seconds.
            STANDBY -> SoundSpec("sine", 0.28, 0.004, 0.04, notes = listOf(listOf(880.0, 0.0, 0.06)))
            // The same pip twice, the second higher: a radio on standby very close. Still below every alert.
            STANDBY_CLOSE -> SoundSpec("sine", 0.28, 0.004, 0.04,
                notes = listOf(listOf(880.0, 0.0, 0.06), listOf(1175.0, 0.13, 0.06)))
        }

    companion object {
        fun fromConfigName(name: String): SoundKind? = when (name) {
            "urgent" -> URGENT
            "chime" -> CHIME
            "call" -> CALL
            "warning" -> WARNING
            "link_lost" -> LINK_LOST
            else -> null
        }
    }
}

/** What happened with one recognised burst, and why. */
data class AlertDecision(
    val id: String,
    val channel: Int,
    val strength: Double?,
    val age: Double,
    val outcome: Outcome,
    val rule: String? = null,
    /** This one playing of a sound, or 0: what becomes of it counts for this alert only. */
    val token: Int = 0,
) {
    sealed interface Outcome {
        data class Played(val kind: SoundKind) : Outcome
        data class Silent(val reason: String) : Outcome
    }
}

/**
 * The web page's sound rule, moved into the app so it can run with the screen locked.
 *
 * Strength alone decides, and it is not a distance or a vehicle test. A new match of at least the
 * urgent level plays the urgent beep with a short gap. A new red match chimes at most once per
 * channel gap and once per overall gap. A sound that cannot play now is dropped, never queued.
 */
class AlertEngine {
    /** A match not yet decided. [receivedAt] is set for one that came over Bluetooth: its age counts from then. */
    class Waiting(
        val match: MatchRow,
        val frame: Frame?,
        val channels: List<ChannelRow>,
        val scope: String?,
        val receivedAt: Double? = null,
    )

    /** Everything the rule depends on at this moment. */
    class Context(
        val now: Double,
        val live: Boolean,
        val mayHold: Boolean,
        val scope: String?,
        val settings: AlertSettings,
        val armed: Boolean,
        val audioProblem: String?,
        val mutedUntil: Double,
        val age: (Waiting) -> Double,
        /** Plays the sound; returns null when it played, otherwise why it could not. */
        val play: (SoundKind) -> String?,
    )

    var lastSilenceReason = ""
        private set
    var lastDelay: Double? = null
        private set
    private val waiting = ArrayDeque<Waiting>()
    private val seen = HashSet<String>()
    private val seenOrder = ArrayDeque<String>()
    private val lastBeep = HashMap<Int, Double>()
    private var lastAny = Double.NEGATIVE_INFINITY
    private var lastUrgent = Double.NEGATIVE_INFINITY
    private val lastCall = HashMap<Int, Double>()
    private var lastCallAny = Double.NEGATIVE_INFINITY

    /** What each of the newest sounds changed above, so that one that was not heard can give it back. */
    private class Spent(val kind: SoundKind, val channel: Int, val at: Double, val beep: Double?, val call: Double?, val any: Double,
                        val urgent: Double, val callAny: Double)
    private val spent = LinkedHashMap<Int, Spent>()

    /** The sound [Context.play] is asked for now. Never used twice, also not by a later engine. */
    var token = 0
        private set

    private fun spend(kind: SoundKind, channel: Int, now: Double) {
        spent[token] = Spent(kind, channel, now, lastBeep[channel], lastCall[channel], lastAny, lastUrgent, lastCallAny)
        if (spent.size > SPENT_LIMIT) spent.remove(spent.keys.first())
    }

    /**
     * This sound was accepted and was never heard: its pauses end, so the next match can sound.
     * A sound refused at once never used them up; one that failed a moment later must not either. The pauses of a
     * sound that came after it stay.
     */
    fun soundFailed(token: Int) {
        val s = spent.remove(token) ?: return
        val kind = s.kind
        fun back(map: HashMap<Int, Double>, was: Double?) {
            if (map[s.channel] == s.at) { if (was == null) map.remove(s.channel) else map[s.channel] = was }
        }
        if (kind == SoundKind.CALL) {
            back(lastCall, s.call)
            if (lastCallAny == s.at) lastCallAny = s.callAny
            return
        }
        back(lastBeep, s.beep)
        if (lastAny == s.at) lastAny = s.any
        if (kind == SoundKind.URGENT && lastUrgent == s.at) lastUrgent = s.urgent
    }

    val waitingCount: Int get() = waiting.size

    fun resetContext() {
        waiting.clear()
        lastDelay = null
    }

    /** Dropped without a decision: another copy, such as Bluetooth's, may still come in time and be decided. */
    fun clearWaiting() {
        for (w in waiting) MatchKey.of(w.match).let { if (seen.remove(it)) seenOrder.remove(it) }
        waiting.clear()
    }

    /**
     * Takes new matches. Each is remembered by its [MatchKey], so one that comes by both routes plays once. A server
     * copy still waiting for a clock sample takes the age of a Bluetooth copy, which needs none.
     */
    fun ingest(matches: List<MatchRow>, frame: Frame?, channels: List<ChannelRow>, scope: String?, receivedAt: Double? = null) {
        for (match in matches) {
            val key = MatchKey.of(match)
            if (key in seen) {
                val i = if (receivedAt == null) -1 else waiting.indexOfFirst { it.receivedAt == null && MatchKey.of(it.match) == key }
                if (i >= 0) waiting[i] = Waiting(waiting[i].match.copy(age = match.age), null, channels, scope, receivedAt)
                continue
            }
            remember(key)
            waiting.addLast(Waiting(match, frame, channels, scope, receivedAt))
            if (waiting.size > WAITING_LIMIT) waiting.removeFirst()
        }
    }

    private fun remember(id: String) {
        seen.add(id)
        seenOrder.addLast(id)
        if (seenOrder.size > SEEN_LIMIT) seen.remove(seenOrder.removeFirst())
    }

    private fun isUrgent(strength: Double?, s: AlertSettings): Boolean =
        s.urgent && strength != null && strength >= s.urgentLevel

    fun flush(c: Context): List<AlertDecision> {
        if (!c.live) {
            if (!c.mayHold) clearWaiting()
            return emptyList()
        }
        // A server match without a clock sample has no age yet. With Bluetooth live it must not be decided on that.
        val untimed = waiting.filter { !c.age(it).isFinite() }
        waiting.removeAll { !c.age(it).isFinite() }
        // Urgent first: an ordinary chime in the same push must not use up the 1 s gap. Stable sort.
        val batch = waiting.withIndex().sortedWith(compareBy({ !isUrgent(it.value.match.strength, c.settings) }, { it.index }))
            .map { it.value }
        waiting.clear()
        waiting.addAll(untimed)
        if (!c.mayHold) clearWaiting()
        return batch.map { decide(it, c) }
    }

    private fun decide(p: Waiting, c: Context): AlertDecision {
        val s = c.settings
        val age = c.age(p)
        lastDelay = age
        fun finish(outcome: AlertDecision.Outcome): AlertDecision {
            lastSilenceReason = (outcome as? AlertDecision.Outcome.Silent)?.reason ?: ""
            return AlertDecision(p.match.id, p.match.ch, p.match.strength, age, outcome, p.match.rule,
                if (outcome is AlertDecision.Outcome.Played) token else 0)
        }
        fun silent(why: String) = finish(AlertDecision.Outcome.Silent(why))

        if (p.scope != c.scope) return silent("the link or the detector was not live")
        if (s.repeatNeeded) {
            val row = p.channels.firstOrNull { it.ch == p.match.ch }
            if ((row?.hits60 ?: 0) < 2) return silent("“repeat needed” is on and this channel matched once")
        }
        val db = p.match.strength ?: return silent("the match had no usable strength")
        val urgent = isUrgent(db, s)
        // A radio in a call below the chime level gets the soft call tone instead of silence.
        val callTier = !urgent && p.match.call == true && db >= s.callLevel && db < s.effectiveRed
        // The red level and Quiet mode govern chimes only; an urgent beep is never held back by them.
        if (!urgent && !callTier && db < s.effectiveRed) {
            return silent("${Fmt.fixed(db, 1)} dB is below the ${Fmt.fixed(s.effectiveRed, 0)} dB red level" +
                if (s.quiet) " (Quiet mode)" else "")
        }
        if (age > s.maxAge) return silent("it reached the phone ${Fmt.fixed(age, 1)} s old (limit ${Fmt.fixed(s.maxAge, 0)} s)")
        c.audioProblem?.let { return silent(it) }
        if (c.now < c.mutedUntil) return silent("muted by the speaker button")
        if (!s.sound) return silent("sound is switched off")
        if (!s.aircraftSound && Aircraft.isAir(p.match.ch)) return silent("an aircraft channel, and sound for aircraft is off")
        if (!c.armed) return silent("sound is not armed")

        val kind: SoundKind
        if (urgent) {
            // Only another urgent beep holds this back (8 November: a weak chime 14 ms earlier silenced 51 dB).
            if (c.now - lastUrgent < s.urgentGap) {
                return silent("another urgent beep played under ${Fmt.fixed(s.urgentGap, 0)} s ago")
            }
            kind = SoundKind.URGENT
        } else if (callTier) {
            if (c.now - (lastCall[p.match.ch] ?: Double.NEGATIVE_INFINITY) < s.callGap) {
                return silent("this channel's call tone played under ${Fmt.fixed(s.callGap, 0)} s ago")
            }
            if (c.now - lastCallAny < s.callAnyGap) {
                return silent("another call tone played under ${Fmt.fixed(s.callAnyGap, 0)} s ago")
            }
            if (c.now - lastAny < 1) return silent("another sound played under 1 s ago")
            token = ++tokens
            c.play(SoundKind.CALL)?.let { return silent(it) }
            spend(SoundKind.CALL, p.match.ch, c.now)
            lastCall[p.match.ch] = c.now
            lastCallAny = c.now
            return finish(AlertDecision.Outcome.Played(SoundKind.CALL))
        } else {
            if (c.now - (lastBeep[p.match.ch] ?: Double.NEGATIVE_INFINITY) < s.effectiveChannelGap) {
                return silent("this channel chimed under ${Fmt.fixed(s.effectiveChannelGap, 0)} s ago")
            }
            if (c.now - lastAny < s.effectiveAnyGap) {
                return silent("another chime played under ${Fmt.fixed(s.effectiveAnyGap, 0)} s ago")
            }
            kind = SoundKind.CHIME
        }
        token = ++tokens
        c.play(kind)?.let { return silent(it) }
        spend(kind, p.match.ch, c.now)
        lastBeep[p.match.ch] = c.now
        lastAny = c.now
        if (urgent) lastUrgent = c.now
        return finish(AlertDecision.Outcome.Played(kind))
    }

    companion object {
        private var tokens = 0
        private const val SPENT_LIMIT = 20
        private const val SEEN_LIMIT = 400
        private const val WAITING_LIMIT = 120     // as many as the server keeps for a phone that missed some
    }
}
