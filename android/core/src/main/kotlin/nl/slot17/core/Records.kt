package nl.slot17.core

/**
 * The demo's sample alerts and notes, kept apart from the real ones: nothing of the demo is saved or sent. Its records
 * carry a mark in their id, so one an older version left behind is recognised and dropped, at the start of the app and
 * once more before anything leaves the phone.
 */
object Demo {
    const val MARK = "demo/"
    const val NOTE = "Demo only, nothing was sent"
    const val UNAVAILABLE = "Not available in demo mode"

    fun isDemo(a: AlertRecord) = a.id.startsWith(MARK)
    fun isDemo(s: Sighting) = s.id.startsWith(MARK) || s.detail == NOTE
    fun alerts(all: List<AlertRecord>) = all.filterNot(::isDemo)
    fun notes(all: List<Sighting>) = all.filterNot(::isDemo)
}

/**
 * What a copy of the phone's log may hold when it leaves the phone: no coordinates, whatever an older version wrote, and
 * for a server nothing from before that server's link was set.
 */
object LogExport {
    private val place = Regex("""(?:\bat )?\blat=-?[0-9.,]+;\s*lon=-?[0-9.,]+(?:;\s*kmh=-?[0-9.,]+)?(?:;\s*acc_m=-?[0-9.,]+)?""")
    private val half = Regex("""\b(?:lat|lon)=-?[0-9.,]+""")
    private val stamp = Regex("""^\d{4}-\d\d-\d\d \d\d:\d\d:\d\d""")

    fun withoutPlaces(text: String): String =
        if ("lat=" !in text && "lon=" !in text) text else half.replace(place.replace(text, "place saved"), "place saved")

    /** [since] is the time at the start of a log line; what comes before the first line that is not older is left out. */
    fun clean(text: String, since: String? = null): String {
        if (since == null) return withoutPlaces(text)
        val lines = text.split('\n')
        val first = lines.indexOfFirst { stamp.containsMatchIn(it) && it.take(since.length) >= since }
        return if (first < 0) "" else withoutPlaces(lines.drop(first).joinToString("\n"))
    }
}

/**
 * Requests to the Pi that have no final answer yet.
 *
 * One sent over Bluetooth and not heard of for [BLUETOOTH_WAIT] goes through the server of the same link as well; the Pi
 * carries an id out once, whichever route brings it. After [GIVE_UP_AFTER] without a word the button works again and says
 * that nothing is certain. Everything is forgotten when the link, the Pi or the demo changes: a stop confirmed for one Pi
 * must never reach another.
 */
class PendingCommands {
    sealed class Step {
        abstract val id: String
        data class FallBack(override val id: String) : Step()
        data class GiveUp(override val id: String) : Step()
    }

    /** [long]: a package takes minutes and shows its own progress, so only its first answer is waited for. */
    private class Entry(val sentAt: Double, var overBluetooth: Boolean, val long: Boolean, val limit: Double = GIVE_UP_AFTER, val file: Boolean = false)
    private val entries = LinkedHashMap<String, Entry>()

    fun waits(id: String) = id in entries
    fun waitsForBluetooth(id: String) = entries[id]?.overBluetooth ?: false

    fun sent(id: String, overBluetooth: Boolean, now: Double, long: Boolean = false, limit: Double = GIVE_UP_AFTER) {
        entries[id] = Entry(now, overBluetooth, long, limit)
    }

    /** It went out once more, by the server: the wait for an answer starts at the last sending. */
    fun resent(id: String, now: Double) {
        entries[id]?.let { entries[id] = Entry(now, false, it.long, it.limit) }
    }

    /** A word about it, from either route. Not final: the server isn't needed, and the wait goes on from the last sending. */
    fun heard(id: String, final: Boolean) {
        val e = entries[id] ?: return
        if (final || e.long) entries.remove(id) else e.overBluetooth = false
    }

    /** Its file is on the way over Bluetooth, which may take longer than an answer. Said again, it changes nothing. */
    fun fileComing(id: String, now: Double) {
        entries[id]?.let { if (!it.file) entries[id] = Entry(now, false, false, FILE_WAIT, file = true) }
    }

    fun clear() = entries.clear()

    /** What is due now. Each step is given once. */
    fun due(now: Double): List<Step> = buildList {
        for ((id, e) in entries.toList().sortedBy { it.second.sentAt }) {
            if (now - e.sentAt >= e.limit) { entries.remove(id); add(Step.GiveUp(id)) }
            else if (e.overBluetooth && now - e.sentAt >= BLUETOOTH_WAIT) { e.overBluetooth = false; add(Step.FallBack(id)) }
        }
    }

    companion object {
        const val BLUETOOTH_WAIT = 8.0
        const val GIVE_UP_AFTER = 25.0
        const val FILE_WAIT = 90.0
        /** The setup check may run 25 s on the Pi, and gathering and uploading its log longer. */
        fun limit(kind: String?) = if (kind == "doctor" || kind == "logs") FILE_WAIT else GIVE_UP_AFTER
        val NO_CONFIRMATION = k("No confirmation from the Pi. Check its state before you try again.")
    }
}

/**
 * Whether the silence of the Pi was asked for: a stop or a power off from this phone. A fault is announced all the same
 * when the request failed, came to nothing, or the detector itself names another reason.
 */
class ExpectedStop {
    var expected = false
        private set
    private var askedAt: Double? = null
    /** Silent since then. After [AWAY] the first word is of a Pi that came back; a shorter gap is only the connection. */
    private var goneAt: Double? = null

    fun asked(now: Double) { expected = true; askedAt = now; goneAt = null }
    fun failed() { expected = false; askedAt = null; goneAt = null }

    /** What the Pi says now. [state] is null without fresh data. */
    fun step(live: Boolean, state: String?, reasons: List<String>, now: Double) {
        val asked = askedAt
        if (state == "stopped") {
            expected = reasons.all { it.isEmpty() }
            askedAt = null
            goneAt = null
        } else if (state == null) { if (expected && goneAt == null) goneAt = now }
        else if (state == "stale" || goneAt.let { it != null && now - it >= AWAY }) failed()
        else if (live && (asked == null || now - asked >= KEEPS)) failed()
        else goneAt = null
    }

    private companion object {
        /** A stop asked for is expected this long while the Pi still runs. */
        const val KEEPS = 60.0
        const val AWAY = 10.0
    }
}

/** The ranges of the two level sliders: 1 dB apart, and always holding the value in use, also one a server set outside them. */
object LevelRange {
    fun medium(s: AlertSettings) = minOf(6.0, s.yellow)..maxOf(s.yellow, minOf(40.0, s.red - 1))
    fun strong(s: AlertSettings) = minOf(s.red, maxOf(10.0, s.yellow + 1))..maxOf(45.0, s.red)
}
