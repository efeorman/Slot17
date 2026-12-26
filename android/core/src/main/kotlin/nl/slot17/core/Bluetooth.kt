package nl.slot17.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.Inflater
import kotlin.math.max
import kotlin.random.Random
import kotlinx.serialization.Serializable
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The car computer's Bluetooth link, version 1: the frames `p0/bluetooth_frames.py` sends, decoded and
 * checked. `shared/parity/ble-frames.json` holds frames that this, the iPhone app and the car computer
 * must all read the same way. docs/design/BLUETOOTH.md describes the whole link.
 */
object BluetoothFormat {
    const val SERVICE_UUID = "f9cb0001-aa93-4349-a576-0e70a736266f"
    const val FRAMES_UUID = "f9cb0002-aa93-4349-a576-0e70a736266f"
    const val INFO_UUID = "f9cb0003-aa93-4349-a576-0e70a736266f"
    const val CONTROL_UUID = "f9cb0004-aa93-4349-a576-0e70a736266f"
    const val VERSION = 1
    const val HEADER_BYTES = 10
    const val TAG_BYTES = 8
    const val MAX_FRAME = 180
    const val KEY_BYTES = 32
    private const val STATUS_BYTES = 20
    private const val MATCH_BYTES = 15
    private const val CHANNEL_BYTES = 17
    private const val I16_NONE: Short = Short.MIN_VALUE
    private val DETECTOR_STATES = listOf("stopped", "starting", "running", "degraded", "stale")
    private val RULES = listOf(null, "standard", "weak", "coherent")
    private val ACTIVITIES = listOf(null, "active", "intermittent")
    private const val CONTROL_KIND = 16
    /** 1.6.0: a message too long for one frame goes in pieces: message number, index, count, then a slice. */
    const val PIECE_HEADER = 6
    const val CONTROL_PIECE_BYTES = MAX_FRAME - HEADER_BYTES - 2 - TAG_BYTES - PIECE_HEADER     // 154
    const val MAX_PIECES = 4096
    const val STATE_LIMIT = 256 shl 10
    const val FILE_LIMIT = 4 shl 20

    /**
     * What a phone can ask over the link itself. Switching on needs the server: an off link hears nothing.
     * From 1.6.0 also any operation the app would send the server ([OP]), as its JSON in pieces.
     */
    enum class Action(val code: Int) { OFF(1), RENAME(2), OP(3) }

    /** What comes in pieces (1.6.0): the car computer's whole state, or a file such as its log. */
    enum class PieceKind(val code: Int) { STATE(5), FILE(6) }

    class FrameError(message: String) : Exception(message)

    /** A checked frame. Matches carry the key every route shares, so a match plays once. */
    sealed class Frame {
        abstract val boot: Long
        abstract val counter: Long

        data class Status(override val boot: Long, override val counter: Long, val detector: DetectorState) : Frame()
        data class Matches(override val boot: Long, override val counter: Long, val matches: List<MatchRow>) : Frame()
        data class Channels(override val boot: Long, override val counter: Long, val channels: List<ChannelRow>) : Frame()
        data class Reply(override val boot: Long, override val counter: Long, val action: Action?, val ok: Boolean, val text: String) : Frame()
        class Piece(override val boot: Long, override val counter: Long, val kind: PieceKind, val message: Int, val index: Int,
                    val count: Int, val data: ByteArray) : Frame()
    }

    /**
     * An operation for the car computer (1.6.0): [json], exactly the bytes the server would get, in control frames.
     * [boot] and [counter] are the newest frame's; every piece may name them, since the car computer carries an
     * operation out once by its id. [message] is this phone's own random number for it.
     */
    fun opFrames(key: ByteArray, boot: Long, counter: Long, message: Int, json: ByteArray): List<ByteArray> {
        val count = max(1, (json.size + CONTROL_PIECE_BYTES - 1) / CONTROL_PIECE_BYTES)
        return List(count) { i ->
            val slice = json.copyOfRange(minOf(json.size, i * CONTROL_PIECE_BYTES), minOf(json.size, (i + 1) * CONTROL_PIECE_BYTES))
            val head = ByteBuffer.allocate(HEADER_BYTES + 2 + PIECE_HEADER + slice.size).order(ByteOrder.LITTLE_ENDIAN)
                .put(VERSION.toByte()).put(CONTROL_KIND.toByte()).putInt(boot.toInt()).putInt(counter.toInt())
                .put(Action.OP.code.toByte()).put((PIECE_HEADER + slice.size).toByte())
                .putShort(message.toShort()).putShort(i.toShort()).putShort(count.toShort()).put(slice).array()
            head + hmac(key, head).copyOf(TAG_BYTES)
        }
    }

    /**
     * Raw DEFLATE (RFC 1951), as the car computer packs states and files; null when damaged or over [limit].
     * Inflater(nowrap = true) wants one byte more than the data in this mode, so a zero is added.
     */
    fun inflate(data: ByteArray, limit: Int): ByteArray? {
        if (data.isEmpty()) return null
        val inflater = Inflater(true)
        return try {
            inflater.setInput(data + byteArrayOf(0))
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (!inflater.finished()) {
                val n = inflater.inflate(buffer)
                if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) return null
                out.write(buffer, 0, n)
                if (out.size() > limit) return null
            }
            out.toByteArray()
        } catch (e: java.util.zip.DataFormatException) {
            null
        } finally {
            inflater.end()
        }
    }

    /**
     * A control frame for the car computer: [boot] and [counter] are those of the newest frame from it, and each
     * counter works once, so a recording of the command cannot be played back later.
     */
    fun control(key: ByteArray, boot: Long, counter: Long, action: Action, name: String = ""): ByteArray {
        val words = if (action == Action.RENAME) name.toByteArray(Charsets.US_ASCII) else ByteArray(0)
        val head = ByteBuffer.allocate(HEADER_BYTES + 2 + words.size).order(ByteOrder.LITTLE_ENDIAN)
            .put(VERSION.toByte()).put(CONTROL_KIND.toByte()).putInt(boot.toInt()).putInt(counter.toInt())
            .put(action.code.toByte()).put(words.size.toByte()).put(words).array()
        return head + hmac(key, head).copyOf(TAG_BYTES)
    }

    /** Decodes [frame] after checking its tag with [key]. Throws [FrameError]. */
    fun decode(frame: ByteArray, key: ByteArray): Frame {
        if (frame.size < HEADER_BYTES + TAG_BYTES || frame.size > MAX_FRAME) throw FrameError("wrong length")
        val head = frame.copyOfRange(0, frame.size - TAG_BYTES)
        val tag = frame.copyOfRange(frame.size - TAG_BYTES, frame.size)
        if (!MessageDigest.isEqual(tag, hmac(key, head).copyOf(TAG_BYTES))) throw FrameError("not signed with this key")
        val b = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        val version = b.get().toInt() and 0xFF
        if (version != VERSION) throw FrameError("version $version")
        val kind = b.get().toInt() and 0xFF
        val boot = b.int.toLong() and 0xFFFFFFFFL
        val counter = b.int.toLong() and 0xFFFFFFFFL
        val body = head.size - HEADER_BYTES
        return when (kind) {
            1 -> {
                if (body != STATUS_BYTES) throw FrameError("status length")
                val state = b.get().toInt() and 0xFF
                b.get()
                val windows = b.int.toLong() and 0xFFFFFFFFL
                val hits = b.int.toLong() and 0xFFFFFFFFL
                val quiet = b.u16()
                val alarm = b.u16()
                val whole = b.u16()
                val unchanged = b.u16()
                val floor = b.short
                Frame.Status(boot, counter, DetectorState(
                    state = DETECTOR_STATES.getOrNull(state) ?: "unknown",
                    heartbeatUnchanged = unchanged / 10.0,
                    windows = windows.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                    hits = hits.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                    quietWindows = quiet, quietAlarmWindows = alarm.takeIf { it > 0 },
                    floorDB = tenths(floor), wholeBandWindows = whole,
                ))
            }
            2 -> Frame.Matches(boot, counter, rows(b, body, MATCH_BYTES) {
                val k = ByteArray(8).also { get(it) }.hex()
                val ch = u16()
                val strength = tenths(short)
                val age = u16() / 1000.0
                val rule = get().toInt() and 0xFF
                // The high bit: this match sits in a call pattern (software 1.10.0).
                MatchRow(id = "bt:$k", ch = ch, strength = strength, age = age, call = rule and 0x80 != 0,
                         rule = RULES.getOrNull(rule and 0x7F), key = k)
            })
            3 -> Frame.Channels(boot, counter, rows(b, body, CHANNEL_BYTES) {
                val ch = u16()
                val freq = (int.toLong() and 0xFFFFFFFFL) / 1e4
                val strength = tenths(short)
                val age = u16() / 10.0
                val hits = u16()
                val flags = get().toInt() and 0xFF
                val burst = ByteArray(4).also { get(it) }.hex()
                ChannelRow(ch = ch, freqMHz = freq, strength = strength, age = age, hits60 = hits,
                           approxTime = flags and 4 != 0, activity = ACTIVITIES.getOrNull(flags shr 4),
                           burstID = "bt:$burst", rising = flags and 1 != 0, call = flags and 2 != 0,
                           standby = flags and 8 != 0)
            })
            4 -> {
                if (body < 3) throw FrameError("reply length")
                val action = b.get().toInt() and 0xFF
                val ok = (b.get().toInt() and 0xFF) == 1
                val n = b.get().toInt() and 0xFF
                if (body != 3 + n) throw FrameError("reply length")
                val text = ByteArray(n).also { b.get(it) }.toString(Charsets.UTF_8)
                Frame.Reply(boot, counter, Action.entries.firstOrNull { it.code == action }, ok, text)
            }
            5, 6 -> {
                if (body < PIECE_HEADER) throw FrameError("piece length")
                val message = b.u16()
                val index = b.u16()
                val count = b.u16()
                if (index >= count || count > MAX_PIECES) throw FrameError("piece numbers")
                val data = ByteArray(body - PIECE_HEADER).also { b.get(it) }
                Frame.Piece(boot, counter, if (kind == 5) PieceKind.STATE else PieceKind.FILE, message, index, count, data)
            }
            else -> throw FrameError("kind $kind")
        }
    }

    /** A short public name for a key: the first 8 hex digits of its SHA-256. */
    fun keyId(key: ByteArray): String = sha256(key).copyOf(4).hex()

    private fun <T> rows(b: ByteBuffer, body: Int, size: Int, read: ByteBuffer.() -> T): List<T> {
        if (body < 1) throw FrameError("row count")
        val n = b.get().toInt() and 0xFF
        if (body != 1 + n * size) throw FrameError("row count")
        return List(n) { b.read() }
    }

    private fun ByteBuffer.u16(): Int = short.toInt() and 0xFFFF
    private fun tenths(v: Short): Double? = if (v == I16_NONE) null else v / 10.0
}

/** The key of a match id: the first 8 bytes of its SHA-256, the same on the car computer and every route. */
object MatchKey {
    fun of(id: String): String = sha256(id.toByteArray(Charsets.UTF_8)).copyOf(8).hex()

    /** The key the alert engine remembers a match by. */
    fun of(match: MatchRow): String = match.key ?: of(match.id)
}

/**
 * Which signed frames to take: within a boot only a higher counter, and never an earlier boot again, so a
 * recording of the link replayed later cannot raise an alert.
 */
class FrameAcceptor(private val remember: Int = 32) {
    private var boot: Long? = null
    private var counter = -1L
    private val old = ArrayDeque<Long>()

    fun accept(boot: Long, counter: Long): Boolean {
        if (boot == this.boot) {
            if (counter <= this.counter) return false
        } else {
            if (boot in old) return false
            this.boot?.let { old.addLast(it); if (old.size > remember) old.removeFirst() }
            this.boot = boot
        }
        this.counter = counter
        return true
    }
}

/**
 * The pieces of a message back together (1.6.0), the same rule as p0/bluetooth_frames.py's Assembler: any order,
 * repeats ignored, at most [keep] messages at a time, so a lost piece costs only its own message.
 */
class PieceAssembler(private val keep: Int = 2, private val limit: Int = BluetoothFormat.FILE_LIMIT) {
    private class Part(val message: Int, val count: Int) {
        val pieces = HashMap<Int, ByteArray>()
        var bytes = 0
    }
    private val parts = ArrayDeque<Part>()

    /** The whole message once its last piece is in, else null. */
    fun add(message: Int, index: Int, count: Int, data: ByteArray): ByteArray? {
        if (count <= 0 || count > BluetoothFormat.MAX_PIECES || index < 0 || index >= count) return null
        var part = parts.firstOrNull { it.message == message && it.count == count }
        if (part == null) {
            parts.removeAll { it.message == message }
            part = Part(message, count)
            parts.addLast(part)
            while (parts.size > keep) parts.removeFirst()
        }
        if (index !in part.pieces) {
            part.bytes += data.size
            if (part.bytes > limit) {
                parts.remove(part)
                return null
            }
            part.pieces[index] = data
        }
        if (part.pieces.size < count) return null
        parts.remove(part)
        return (0 until count).fold(ByteArray(0)) { acc, i -> acc + (part.pieces[i] ?: ByteArray(0)) }
    }

    fun reset() = parts.clear()
}

/** The car computer's whole state over Bluetooth (1.6.0): what the server gets, and the answers to operations. */
@Serializable
data class BluetoothMessage(val state: PiState, val ops: List<OpStatus>? = null)

/** A file the car computer sent over Bluetooth (1.6.0): for now its log. */
@Serializable
data class BluetoothFile(val op: String, val kind: String, val text: String)

/**
 * Which route brought each match first, and by how much: the measured answer to "is Bluetooth faster here".
 * Each key is counted once, when its second route delivers it.
 */
class RouteStats(private val limit: Int = 400) {
    enum class Route { BLUETOOTH, SERVER }

    private val first = LinkedHashMap<String, Pair<Route, Double>>()
    private val leads = ArrayDeque<Double>()
    var bluetoothFirst = 0
        private set
    var serverFirst = 0
        private set
    var bluetoothOnly = 0
        private set

    fun arrived(key: String, route: Route, at: Double) {
        val seen = first[key]
        if (seen == null) {
            first[key] = route to at
            if (first.size > limit) first.remove(first.keys.first())
            return
        }
        if (seen.first == route) return
        first.remove(key)
        if (seen.first == Route.BLUETOOTH) {
            bluetoothFirst++
            leads.addLast(at - seen.second)
            if (leads.size > 200) leads.removeFirst()
        } else {
            serverFirst++
        }
    }

    /** Matches heard over Bluetooth that the server had not delivered after [wait] seconds. */
    fun settle(now: Double, wait: Double = 60.0) {
        val gone = first.filterValues { (route, at) -> route == Route.BLUETOOTH && now - at > wait }.keys
        bluetoothOnly += gone.size
        gone.forEach { first.remove(it) }
        first.entries.removeAll { (_, v) -> v.first == Route.SERVER && now - v.second > wait }
    }

    /** The median time Bluetooth was ahead of the server, in seconds, or null before any comparison. */
    val medianLead: Double?
        get() = leads.sorted().let { if (it.isEmpty()) null else it[it.size / 2] }
}

/**
 * What came over Bluetooth, for the app: the key frames are checked with, the newest detector state and channel
 * rows, and when they arrived. The app's Bluetooth service hands it the bytes; nothing here touches Bluetooth.
 */
class BluetoothFeed(key: ByteArray? = null) {
    sealed class Received {
        /** New matches, to go to the alert engine with the time they arrived. */
        data class Matches(val matches: List<MatchRow>) : Received()
        /** A detector state or channel rows; the screens can show them. */
        data object State : Received()
        /** The car computer's answer to a control frame from this phone. */
        data class Reply(val action: BluetoothFormat.Action?, val ok: Boolean, val text: String) : Received()
        data class Refused(val why: String) : Received()
        /** A whole state came in (1.6.0): [carState] and [answers] are new. */
        data object CarState : Received()
        /** A file asked for (its inflated JSON). */
        class File(val data: ByteArray) : Received()
        /** One piece of a message, more to come. */
        data object Partial : Received()
    }

    var key: ByteArray? = key
        set(value) {
            field = value
            reset()
        }
    private var acceptor = FrameAcceptor()
    var detector: DetectorState? = null
        private set
    var channels: List<ChannelRow> = emptyList()
        private set
    private var statusAt = Double.NEGATIVE_INFINITY
    private var channelsAt = Double.NEGATIVE_INFINITY
    var lastFrameAt = Double.NEGATIVE_INFINITY
        private set
    var frames = 0
        private set
    var refused = 0
        private set
    var lastRefusal: String? = null
        private set
    private var lastBoot: Long? = null
    private var lastCounter = 0L
    /** The car computer's whole state, as the server would have it, and when it came (1.6.0 car computers). */
    var carState: PiState? = null
        private set
    var carStateAt = Double.NEGATIVE_INFINITY
        private set
    /** The car computer's answers to operations, from its newest state. */
    var answers: List<OpStatus> = emptyList()
        private set
    private val stateParts = PieceAssembler(2, BluetoothFormat.STATE_LIMIT)
    private val fileParts = PieceAssembler(1, BluetoothFormat.FILE_LIMIT)

    fun receive(bytes: ByteArray, now: Double): Received {
        val k = key ?: return refuse("no key for this car computer yet")
        val frame = try {
            BluetoothFormat.decode(bytes, k)
        } catch (e: BluetoothFormat.FrameError) {
            return refuse(e.message ?: "unreadable frame")
        }
        if (!acceptor.accept(frame.boot, frame.counter)) return refuse("a frame it had already sent")
        frames++
        lastFrameAt = now
        lastBoot = frame.boot
        lastCounter = frame.counter
        return when (frame) {
            is BluetoothFormat.Frame.Reply -> Received.Reply(frame.action, frame.ok, frame.text)
            is BluetoothFormat.Frame.Status -> {
                detector = frame.detector
                statusAt = now
                Received.State
            }
            is BluetoothFormat.Frame.Channels -> {
                channels = frame.channels
                channelsAt = now
                Received.State
            }
            is BluetoothFormat.Frame.Matches -> Received.Matches(frame.matches)
            is BluetoothFormat.Frame.Piece -> piece(frame, now)
        }
    }

    private fun piece(frame: BluetoothFormat.Frame.Piece, now: Double): Received {
        val state = frame.kind == BluetoothFormat.PieceKind.STATE
        val whole = (if (state) stateParts else fileParts).add(frame.message, frame.index, frame.count, frame.data)
            ?: return Received.Partial
        val raw = BluetoothFormat.inflate(whole, if (state) BluetoothFormat.STATE_LIMIT else BluetoothFormat.FILE_LIMIT)
            ?: return refuse("a message that does not inflate")
        if (!state) return Received.File(raw)
        val doc = runCatching { ProtocolJson.decodeFromString(BluetoothMessage.serializer(), raw.toString(Charsets.UTF_8)) }
            .getOrNull() ?: return refuse("a state that does not read")
        // A state too long for the car computer's pipe leaves these out: keep the last ones it had.
        carState = doc.state.copy(drives = doc.state.drives ?: carState?.drives, doctor = doc.state.doctor ?: carState?.doctor)
        carStateAt = now
        answers = doc.ops ?: emptyList()
        return Received.CarState
    }

    private fun refuse(why: String): Received {
        refused++
        lastRefusal = why
        return Received.Refused(why)
    }

    /** The whole state while it is fresh, by LinkTracker's rule for the server's. */
    fun fullState(now: Double): PiState? = if (now - carStateAt <= LinkTracker.CAR_STALE) carState else null

    /**
     * The detector as Bluetooth last told it: from the whole state (it has the reasons, such as why it stopped),
     * overlaid by any newer status frame, else from the status frames of a car computer before 1.6.0.
     */
    fun currentDetector(now: Double): DetectorState? {
        fullState(now)?.let { s ->
            val d = detector
            if (statusAt > carStateAt && d != null) {
                return if (d.state == s.detector.state) d.copy(reasons = s.detector.reasons) else d
            }
            return s.detector
        }
        return detector.takeIf { now - statusAt <= LinkTracker.CAR_STALE }
    }

    /** The car is live over Bluetooth: a fresh state that says the detector runs, by LinkTracker's rule. */
    fun live(now: Double): Boolean = currentDetector(now)?.state.let { it == "running" || it == "degraded" }

    /** Any checked frame lately, whatever the detector says: the car computer is there. */
    fun heard(now: Double): Boolean = now - lastFrameAt <= LinkTracker.CAR_STALE

    /** Seconds since Bluetooth last brought the car's own data: a whole state, the status or the channels. */
    fun dataAge(now: Double): Double = now - maxOf(carStateAt, statusAt, channelsAt)

    /**
     * What the screens show when Bluetooth brings data. From a 1.6.0 car computer its whole state overlaid with
     * any newer immediate status/channels frames (sent on every match, while the whole state goes every 2 s);
     * from an older one the last server state with Bluetooth's detector and channels on top.
     */
    fun piState(base: PiState?, now: Double): PiState? {
        fullState(now)?.let { s ->
            val newest = maxOf(carStateAt, statusAt, channelsAt)
            val det = if (statusAt > carStateAt && detector != null) {
                val d = detector!!
                if (d.state == s.detector.state) d.copy(reasons = s.detector.reasons) else d
            } else {
                s.detector
            }
            val rows = if (channelsAt > carStateAt) {
                val channelAge = max(0.0, now - channelsAt)
                withStandby(channels, s.channels, channelsAt - carStateAt)
                    .map { it.copy(age = it.age + channelAge, pulseAge = it.pulseAge?.plus(channelAge),
                        closeAge = it.closeAge?.plus(channelAge)) }
            } else {
                val stateAge = max(0.0, now - carStateAt)
                s.channels.map { it.copy(age = it.age + stateAge, pulseAge = it.pulseAge?.plus(stateAge),
                    closeAge = it.closeAge?.plus(stateAge)) }
            }
            return s.copy(snapshotAge = max(0.0, now - newest), detector = det, channels = rows, matches = emptyList())
        }
        val d = detector ?: return null
        val aged = channels.map { it.copy(age = it.age + max(0.0, now - channelsAt)) }
        val start = base ?: PiState(snapshotAge = 0.0, detector = d, channels = emptyList(), matches = emptyList())
        return start.copy(snapshotAge = max(0.0, now - maxOf(statusAt, channelsAt)), detector = d, channels = aged, matches = emptyList())
    }

    companion object {
        /**
         * The compact channels frame says only whether a channel is on standby (1.11.0); how many idle radios, their
         * trend and how long come with the whole state every 2 s, and are kept from it by channel. The last pulse that
         * earned a pip (1.12.0) comes only with the whole state, [older] seconds older than the frame.
         */
        fun withStandby(compact: List<ChannelRow>, whole: List<ChannelRow>, older: Double = 0.0): List<ChannelRow> {
            val known = whole.associateBy { it.ch }
            return compact.map { row ->
                val full = known[row.ch]
                if (full == null) row else row.copy(radios = full.radios, trend = full.trend,
                    sinceS = full.sinceS, pulses60 = full.pulses60, pulseAge = full.pulseAge?.plus(max(0.0, older)),
                    closeAge = full.closeAge?.plus(max(0.0, older)))
            }
        }
    }

    /** A signed control frame for the car computer, or null before any frame came from it. */
    fun control(action: BluetoothFormat.Action, name: String = ""): ByteArray? {
        val k = key ?: return null
        val boot = lastBoot ?: return null
        return BluetoothFormat.control(k, boot, lastCounter, action, name)
    }

    /** Control frames for an operation (1.6.0), or null before any frame came from the car computer. */
    fun opFrames(json: ByteArray, message: Int = Random.nextInt(0, 0x10000)): List<ByteArray>? {
        val k = key ?: return null
        val boot = lastBoot ?: return null
        return BluetoothFormat.opFrames(k, boot, lastCounter, message, json)
    }

    fun reset() {
        lastBoot = null
        acceptor = FrameAcceptor()
        detector = null
        channels = emptyList()
        statusAt = Double.NEGATIVE_INFINITY
        channelsAt = Double.NEGATIVE_INFINITY
        carState = null
        carStateAt = Double.NEGATIVE_INFINITY
        answers = emptyList()
        stateParts.reset()
        fileParts.reset()
    }
}

/** The name phones show for a car computer: the rule p0/bluetooth_config.py and the server use. */
object BluetoothName {
    const val DEFAULT = "Slot17"
    const val MAX = 20
    private val pattern = Regex("[A-Za-z0-9][A-Za-z0-9 ._-]*")

    fun valid(name: String): Boolean = name.length in 1..MAX && name == name.trim() && pattern.matches(name)
}

/** The car computer's Bluetooth state in plain words. */
object BluetoothWords {
    fun car(b: BluetoothState?): String = when {
        b == null -> "The car computer has not reported its Bluetooth yet"
        !b.on -> "Off"
        b.state == "connected" -> "A phone is connected"
        b.state == "advertising" -> "On, waiting for a phone"
        b.state == "starting" -> "Starting"
        b.state == "unavailable" -> "Not available: ${b.error ?: "no Bluetooth adapter"}"
        b.state == "error" -> "Problem: ${b.error ?: "unknown"}"
        else -> b.state
    }
}

internal fun hmac(key: ByteArray, data: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

internal fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

/**
 * The pairing code for Bluetooth without any server (27 November 2026): 16 random bytes in Crockford's base32 (no
 * I, L, O or U), one check character, in groups of four. Made on one side, typed on the other: never sent over the
 * air. The key is the SHA-256 of a fixed label and the 16 bytes. The same as p0/bluetooth_frames.py, and
 * shared/parity/ble-frames.json holds examples the car computer and both apps check.
 */
object PairingCode {
    private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    const val BYTES = 16
    private const val DATA = 26
    private val LABEL = "slot17-bluetooth-code-v1".toByteArray()
    private val CHECK = "slot17-bluetooth-code-check-v1".toByteArray()

    /** A new code, from the system's secure random numbers. */
    fun make(): String = format(ByteArray(BYTES).also { java.security.SecureRandom().nextBytes(it) })

    fun format(raw: ByteArray): String {
        require(raw.size == BYTES) { "a pairing code holds 16 bytes" }
        val text = StringBuilder()
        for (i in 0 until DATA) {                    // 130 bits: the 128, then two zeros
            var v = 0
            for (b in 0 until 5) {
                val bit = 5 * i + b
                v = (v shl 1) or (if (bit < 128) (raw[bit / 8].toInt() shr (7 - bit % 8)) and 1 else 0)
            }
            text.append(ALPHABET[v])
        }
        text.append(check(raw))
        return text.chunked(4).joinToString("-")
    }

    private fun check(raw: ByteArray): Char = ALPHABET[(sha256(CHECK + raw)[0].toInt() and 0xFF) shr 3]

    /** The 16 bytes of a code as typed (any case, spaces and dashes left out, O read as 0, I and L as 1), or null
     *  when it isn't one or has a typing error. */
    fun bytes(typed: String): ByteArray? {
        var text = typed.trimStart { it.isWhitespace() || Character.isSpaceChar(it) }
        if (text.startsWith("bluetooth_code", ignoreCase = true)) {            // a line copied from slot17.txt
            val rest = text.substring("bluetooth_code".length).trimStart { it.isWhitespace() || Character.isSpaceChar(it) }
            if (rest.startsWith("=") || rest.startsWith(":")) text = rest.substring(1)
        }
        val clean = text.uppercase().filter { !it.isWhitespace() && !Character.isSpaceChar(it) && it != '-' }
            .map { when (it) { 'O' -> '0'; 'I', 'L' -> '1'; else -> it } }
        if (clean.size != DATA + 1) return null
        val bits = IntArray(5 * DATA)
        for ((i, c) in clean.take(DATA).withIndex()) {
            val v = ALPHABET.indexOf(c)
            if (v < 0) return null
            for (b in 0 until 5) bits[5 * i + b] = (v shr (4 - b)) and 1
        }
        if (bits[128] != 0 || bits[129] != 0) return null
        val raw = ByteArray(BYTES)
        for (i in 0 until 128) if (bits[i] == 1) raw[i / 8] = (raw[i / 8].toInt() or (1 shl (7 - i % 8))).toByte()
        return if (check(raw) == clean.last()) raw else null
    }

    /** The link's key made from a code, or null. */
    fun key(typed: String): ByteArray? = bytes(typed)?.let { sha256(LABEL + it) }
}

internal fun ByteArray.hex(): String = joinToString("") { "%02x".format(it.toInt() and 0xFF) }

/** Bytes from hex digits, or null when they are not hex. */
fun hexBytes(text: String): ByteArray? {
    if (text.length % 2 != 0) return null
    return runCatching { ByteArray(text.length / 2) { text.substring(2 * it, 2 * it + 2).toInt(16).toByte() } }.getOrNull()
}
