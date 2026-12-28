package nl.slot17.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import nl.slot17.core.BluetoothFeed
import nl.slot17.core.BluetoothFormat
import nl.slot17.core.BluetoothName
import nl.slot17.core.BluetoothState
import nl.slot17.core.Level
import nl.slot17.core.MatchRow
import nl.slot17.core.OpStatus
import nl.slot17.core.PairingCode
import nl.slot17.core.PiState
import nl.slot17.core.RouteStats
import nl.slot17.core.hexBytes

/** This phone's side of the Bluetooth route, saved between starts. The key is the car computer's frame key; [code]
 *  is the pairing code it was made from, without a server (27 November 2026), shown again for another phone. */
@Serializable
data class PhoneBluetooth(
    val key: String? = null, val keyId: String? = null, val address: String? = null, val use: Boolean = true,
    val code: String? = null,
)

/**
 * The Bluetooth route as the app sees it: the car computer's switch and name (requests through the server, like
 * the Pushover switch), this phone's link to it, the frames it brings and how they compare with the server's.
 * [AppModel] owns one; [deliver] hands new matches to the alert engine with the time they arrived.
 */
class BluetoothRoute(
    private val context: Context,
    private val store: Store,
    private val sendOp: (String, JsonObject, (ActionState) -> Unit) -> Unit,
    private val carState: () -> PiState?,
    private val deliver: (List<MatchRow>, Double) -> Unit,
    private val changed: () -> Unit,
    private val note: (String) -> Unit,
    /** How old [carState] is, in seconds: over 8 it is the server's last report, not the car computer now. */
    private val carStateAge: () -> Double? = { null },
    /** The car computer's answers to operations, from each whole state over Bluetooth (1.6.0). */
    private val answered: (List<OpStatus>) -> Unit = {},
    /** A file the car computer sent over Bluetooth: its log, asked for on the Pi screen (1.6.0). */
    private val fileArrived: (ByteArray) -> Unit = {},
) {
    var phone by mutableStateOf(store.load(FILE, PhoneBluetooth.serializer()) ?: PhoneBluetooth())
        private set
    val feed = BluetoothFeed(phone.key?.let(::hexBytes))
    val stats = RouteStats()
    val link = BluetoothLink(context, ::frame, { changed() }, note)

    /** The car computer's switch and rename requests, and the pairing request. */
    var carAction by mutableStateOf(ActionState())
        private set
    var pairing by mutableStateOf(ActionState())
        private set
    /** The companion chooser to show; the Settings screen launches it and clears this. */
    var chooser by mutableStateOf<IntentSender?>(null)
    /** The chooser is wanted: the Settings screen, which has the Activity Android needs, calls [openChooser]. */
    var wantsChooser by mutableStateOf(false)
        private set
    private val main = Handler(Looper.getMainLooper())
    /** Each search has its own number: an answer to an older one counts no more. */
    var attempt by mutableIntStateOf(0)
        private set
    private var searching = false       // Android looks, and has shown nothing yet
    private var choosing = false        // Android's list is open
    var wanted by mutableStateOf<Boolean?>(null)
        private set
    private var lastRefusalNote = Double.NEGATIVE_INFINITY

    val onCar: BluetoothState? get() = carState()?.bluetooth
    val shownOn: Boolean get() = wanted ?: onCar?.on ?: false
    val paired: Boolean get() = phone.key != null && phone.address != null

    /** Why the car computer's switch cannot be used, or null. */
    val unavailable: String?
        get() {
            val state = carState() ?: return "The car computer has not reported yet"
            if ("bluetooth" !in (state.features ?: emptyList())) return "The car computer needs software 1.4.0 or later for this"
            return null
        }

    // --- the car computer ---------------------------------------------------------------------------

    /** On goes through the server (a link that is off hears nothing); off goes over Bluetooth when it is connected. */
    fun setOnCar(on: Boolean) {
        if (unavailable != null && !overBluetooth) return
        wanted = on
        note("Bluetooth on the car computer ${if (on) "on" else "off"} requested")
        if (!on && control(BluetoothFormat.Action.OFF)) return
        sendOp("bluetooth", JsonObject(mapOf("on" to JsonPrimitive(on)))) { carAction = it }
    }

    /** Renames the car computer as phones show it: over Bluetooth when connected, else through the server.
     *  Returns why not, or null when the request went out. */
    fun rename(name: String): String? {
        val clean = name.trim()
        if (!BluetoothName.valid(clean)) return "Use 1 to ${BluetoothName.MAX} letters, digits, spaces, '.', '-' or '_'"
        note("Bluetooth name \"$clean\" requested")
        if (control(BluetoothFormat.Action.RENAME, clean)) return null
        sendOp("bluetooth", JsonObject(mapOf("name" to JsonPrimitive(clean)))) { carAction = it }
        return null
    }

    /** The link is up and a frame has come from the car computer, so a signed command can go straight to it. */
    val overBluetooth: Boolean get() = link.state == BluetoothLink.State.CONNECTED && feed.heard(mono())

    /** Operations can go over Bluetooth now (a 1.6.0 car computer, connected and heard). */
    val canSendOps: Boolean get() = overBluetooth && "ops" in link.can

    /** The car computer can send files (its log) over Bluetooth now. */
    val canReceiveFiles: Boolean get() = canSendOps && "files" in link.can

    /** An operation over Bluetooth, the same JSON the server would get. False when it could not go. */
    fun send(json: JsonObject): Boolean {
        if (!canSendOps) return false
        val frames = feed.opFrames(json.toString().toByteArray(Charsets.UTF_8)) ?: return false
        return link.write(frames)
    }

    /** The car computer's own report of its Bluetooth is old: the server's last, from before this drive. */
    val onCarIsOld: String?
        get() {
            val age = carStateAge() ?: return null
            if (age <= nl.slot17.core.LinkTracker.CAR_STALE || onCar == null) return null
            return "As the car computer last reported" + if (age.isFinite()) ", ${nl.slot17.core.Format.ago(age)}" else ""
        }

    private fun control(action: BluetoothFormat.Action, name: String = ""): Boolean {
        if (!overBluetooth) return false
        val frame = feed.control(action, name) ?: return false
        if (!link.write(frame)) return false
        carAction = ActionState("bluetooth-${action.name.lowercase()}", "Sent over Bluetooth…", Level.IDLE, true)
        return true
    }

    fun settleWanted() {
        val w = wanted ?: return
        if (carAction.busy) return
        if (onCar?.on == w || carAction.level == Level.BAD) wanted = null
    }

    // --- this phone --------------------------------------------------------------------------------

    /** Why "Set up" cannot be used, or null. With the key already on this phone it needs no server (1.6.0). */
    val setUpUnavailable: String? get() = if (phone.key != null && phone.keyId != null) null else unavailable

    /**
     * Step 1 of setting up: the car computer's key, through the server. Step 2 is the chooser. From 1.6.0 a phone
     * that has the key skips step 1, so setting up again works in a car without internet.
     */
    fun startPairing() {
        endAttempt()
        if (phone.key != null && phone.keyId != null && (link.state != BluetoothLink.State.WRONG_CAR || phone.code != null)) {
            note("Bluetooth set-up started with the key this phone already has")
            if (phone.address != null) {
                save(phone.copy(use = true))
                pairing = ActionState("bluetooth-again", "Set up: connecting to the car computer", Level.OK)
                link.close()
                start()
            } else {
                askForChooser()
            }
            return
        }
        unavailable?.let {
            pairing = ActionState(text = it, level = Level.BAD)
            return
        }
        if (onCar?.on != true) {
            pairing = ActionState(text = "Switch Bluetooth on for the car computer first", level = Level.BAD)
            return
        }
        note("Bluetooth set-up started")
        sendOp("bluetooth", JsonObject(mapOf("pair" to JsonPrimitive(true)))) { pairing = it }
    }

    /** The server's answers for this route's requests. The key in a pairing answer is never shown or logged. */
    fun apply(op: OpStatus) {
        if (op.id == carAction.id) {
            carAction = when (op.state) {
                "done" -> ActionState(op.id, op.detail.ifEmpty { "Saved on the car computer" }, Level.OK)
                "failed", "expired" -> ActionState(op.id, op.detail.ifEmpty { "It did not work" }, Level.BAD)
                else -> ActionState(op.id, "Waiting for the car computer…", Level.IDLE, true)
            }
        } else if (op.id == pairing.id && pairing.busy) {
            when (op.state) {
                "done" -> keyArrived(op.id, op.detail)
                "failed", "expired" -> pairing = ActionState(op.id, op.detail.ifEmpty { "It did not work" }, Level.BAD)
                else -> pairing = ActionState(op.id, "Waiting for the car computer…", Level.IDLE, true)
            }
        }
    }

    private fun keyArrived(id: String, detail: String) {
        val key = detail.removePrefix("key:").takeIf { detail.startsWith("key:") }?.let(::hexBytes)
        if (key == null || key.size != BluetoothFormat.KEY_BYTES) {
            pairing = ActionState(id, "The car computer's answer could not be read", Level.BAD)
            return
        }
        keep(key, code = null)                       // a key from the server comes from no code
        // Already chosen: the new key is all it needed (1.5.1). The chooser again only for a new car computer.
        if (phone.address != null && link.state != BluetoothLink.State.WRONG_CAR) {
            save(phone.copy(use = true))
            pairing = ActionState(id, "Set up: connecting to the car computer", Level.OK)
            start()
            return
        }
        askForChooser()
    }

    // --- Android's chooser --------------------------------------------------------------------------

    /** Its own id, not the server request's: the server repeats a finished request's answer in every message, and
     *  under that id each repeat opened the chooser again. */
    private fun askForChooser() {
        endAttempt()
        pairing = ActionState("bluetooth-choose-$attempt", "Looking for the car computer…", Level.IDLE, true)
        wantsChooser = true
    }

    /** Has Android look for the car computer. Android 12 and lower look for 20 s and say nothing when they find none. */
    fun openChooser(activity: Activity) {
        if (!wantsChooser) return
        wantsChooser = false
        searching = true
        val mine = attempt
        main.postDelayed({ if (mine == attempt && searching) stopped(NOT_FOUND) }, SEARCH_MS)
        link.choose(activity,
            show = {
                if (mine == attempt && searching) {
                    searching = false
                    choosing = true
                    // Not busy any more: Android's list covers the screen, and if its answer is lost, Set up works again.
                    pairing = ActionState(pairing.id, "Choose the car computer in the list Android shows…")
                    chooser = it
                }
            },
            chosen = { if (mine == attempt) chosen(it) },
            failed = { if (mine == attempt) stopped(it) })
    }

    /** The chooser of attempt [of] closed. Android 13 and newer also answer through the association itself; the first counts. */
    fun chooserResult(of: Int, ok: Boolean, data: Intent?) {
        if (of != attempt || !choosing) return
        val address = if (ok) link.chosenFrom(data) else null
        when {
            address != null -> chosen(address)
            !ok || Build.VERSION.SDK_INT < 33 -> stopped("No car computer was chosen")
        }
    }

    fun permissionRefused() {
        endAttempt()
        pairing = ActionState(text = "Allow Nearby devices for Slot17, then tap Set up again", level = Level.BAD)
    }

    private fun stopped(why: String) {
        endAttempt()
        pairing = ActionState(text = why, level = Level.BAD)
        note("Bluetooth set-up stopped: $why")
    }

    private fun endAttempt() {
        attempt++
        searching = false
        choosing = false
        wantsChooser = false
        chooser = null
    }

    // --- without a server (27 November 2026) --------------------------------------------------------

    /** Makes a pairing code and this phone's key from it. The code goes to the car computer (slot17.txt, or the
     *  setup); then Set up finds it, with no server and no internet. */
    fun makeCode() {
        val made = PairingCode.make()
        keep(PairingCode.key(made) ?: return, made)
        if (phone.address != null) { link.close(); start() }             // with the new key
        pairing = ActionState(text = "Code made. Give it to the car computer (slot17.txt, or the setup), start it, then tap Set up.", level = Level.OK)
        note("Bluetooth pairing code made on this phone")
    }

    /** Takes a pairing code the car computer's setup showed: null when it was taken (then Set up, as with a key from
     *  the server), else why not. */
    fun useCode(typed: String): String? {
        val raw = PairingCode.bytes(typed) ?: return "That isn't the code: check it for a typing error"
        val code = PairingCode.format(raw)
        keep(PairingCode.key(code) ?: return "That isn't the code: check it for a typing error", code)
        note("Bluetooth pairing code typed in")
        return null
    }

    private fun keep(key: ByteArray, code: String?) {
        save(phone.copy(key = key.toHex(), keyId = BluetoothFormat.keyId(key), code = code))
        feed.key = key
    }

    private fun chosen(address: String) {
        endAttempt()
        save(phone.copy(address = address, use = true))
        pairing = ActionState(pairing.id, "Set up. It connects whenever the car computer is in range.", Level.OK)
        note("Bluetooth set up with the car computer")
        start()
    }

    fun setUse(use: Boolean) {
        save(phone.copy(use = use))
        if (use) start() else link.close()
    }

    fun remove() {
        endAttempt()
        link.forget(phone.address)
        save(PhoneBluetooth())
        feed.key = null
        pairing = ActionState(text = "Removed from this phone", level = Level.OK)
        note("Bluetooth removed from this phone")
    }

    /** While the app listens: keep the link to the car computer, if one is set up and wanted. */
    fun start() {
        val address = phone.address ?: return
        if (phone.use && phone.key != null) link.connect(address, phone.keyId)
    }

    fun stop() = link.close()

    // --- frames ------------------------------------------------------------------------------------

    private fun frame(bytes: ByteArray) {
        val now = mono()
        when (val got = feed.receive(bytes, now)) {
            is BluetoothFeed.Received.Matches -> {
                got.matches.forEach { stats.arrived(it.key ?: return@forEach, RouteStats.Route.BLUETOOTH, now) }
                deliver(got.matches, now)
            }
            BluetoothFeed.Received.State -> changed()
            is BluetoothFeed.Received.Reply -> {
                carAction = ActionState(carAction.id, got.text, if (got.ok) Level.OK else Level.BAD)
                note("Bluetooth: the car computer answered: ${got.text}")
                changed()
            }
            is BluetoothFeed.Received.Refused -> if (now - lastRefusalNote >= 60) {
                lastRefusalNote = now
                note("PROBLEM Bluetooth frame refused: ${got.why}")
            }
            BluetoothFeed.Received.CarState -> {
                answered(feed.answers)
                changed()
            }
            is BluetoothFeed.Received.File -> fileArrived(got.data)
            BluetoothFeed.Received.Partial -> Unit
        }
    }

    /** The phone side in words, for Settings. */
    val phoneText: String
        get() = when {
            !paired -> "Not set up on this phone"
            !phone.use -> "Set up, switched off on this phone"
            link.state == BluetoothLink.State.NO_PERMISSION -> "Allow Nearby devices for Slot17 in Android's settings"
            link.state == BluetoothLink.State.WRONG_CAR ->
                if (phone.code != null) "The car computer has another key: give it this phone's pairing code, then Set up again"
                else "A different car computer answered: set it up again"
            link.state == BluetoothLink.State.CONNECTED ->
                if (feed.heard(mono())) "Connected, last frame ${"%.0f".format(mono() - feed.lastFrameAt)} s ago" else "Connected"
            link.state == BluetoothLink.State.CONNECTING -> "Waiting for the car computer to be in range"
            else -> "Not connected"
        }

    private fun save(p: PhoneBluetooth) {
        phone = p
        store.save(FILE, PhoneBluetooth.serializer(), p)
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    companion object {
        private const val FILE = "bluetooth.json"
        const val SEARCH_MS = 30_000L
        const val NOT_FOUND = "No car computer found. Check that it is on and nearby with Bluetooth on, and that Location " +
            "is on for this phone, then tap Set up again. Some phones with Android 12 or older also need Bluetooth " +
            "scanning on (Settings, Location)."
    }
}
