package nl.slot17.app

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import nl.slot17.core.Demo
import nl.slot17.core.DriveRow
import nl.slot17.core.Level
import nl.slot17.core.OpStatus
import nl.slot17.core.PendingCommands
import nl.slot17.core.PiState
import nl.slot17.core.ProtocolJson
import nl.slot17.core.SupportPackage
import nl.slot17.core.SupportWords
import nl.slot17.core.TeamTicket
import kotlinx.serialization.builtins.ListSerializer

/**
 * Support packages from the app (1.5.0): the Pi makes one (p0/support.py) and uploads it to the server;
 * here it is listed, shared through Android's share sheet, sent to the Slot17 team with the person's consent, taken
 * back from them, or deleted. [phoneFiles] uploads this phone's log and, only when asked, its drive data with places,
 * before the Pi is asked, so the server can add them to the package.
 *
 * 1.12: or straight to the Slot17 team, with or without a server, over Bluetooth too. The phone asks the team's inbox
 * for a code ([TeamInbox]), sends its own files there, and the Pi sends the package under that code, up to
 * 10 GB in pieces. The phone keeps each code with its tokens ([sent]): it shows how far the package has come, and takes
 * it back.
 */
class SupportRoute(
    private val context: Context,
    private val scope: CoroutineScope,
    private val client: ServerClient,
    private val sendOp: (String, JsonObject, (ActionState) -> Unit) -> Unit,
    private val carState: () -> PiState?,
    private val phoneFiles: (phoneLog: Boolean, places: Boolean, then: (arrived: Boolean) -> Unit) -> Unit,
    private val note: (String) -> Unit,
    /** This phone's log and (only with places) its drive data, as (name in the inbox, bytes). */
    private val phoneData: suspend (phoneLog: Boolean, places: Boolean) -> List<Pair<String, ByteArray>> = { _, _ -> emptyList() },
    private val inbox: TeamInbox = TeamInbox(),
    private val demo: () -> Boolean = { false },
    /** Work for the link, Pi and consent of now: cancelled as soon as one of them changes. */
    private val session: () -> CoroutineScope = { scope },
) {
    var packages by mutableStateOf(emptyList<SupportPackage>())
        private set
    /** Packages sent straight to the team from this phone, newest first. */
    var sent by mutableStateOf(loadSent())
        private set
    /** The code the request under way is for, when it goes to the team. */
    private var teamCode: String? = null
    /** Every file of this phone for the request under way arrived. */
    private var phoneFilesArrived = true

    /** The demo or another link came in between: no answer is waited for any more. */
    fun forgetRequests() {
        if (request.busy) request = ActionState()
        if (fileAction.busy) fileAction = ActionState()
        packages = emptyList()
        share = null
    }

    private val sentFile get() = File(context.filesDir, "support-sent.json")

    private fun loadSent(): List<TeamTicket> = runCatching {
        ProtocolJson.decodeFromString(ListSerializer(TeamTicket.serializer()), sentFile.readText())
    }.getOrDefault(emptyList()).filter { !it.expired(System.currentTimeMillis() / 1000.0) }

    private fun saveSent() {
        val text = ProtocolJson.encodeToString(ListSerializer(TeamTicket.serializer()), sent)
        runCatching { File(context.filesDir, "support-sent.json.partial").apply { writeText(text) }.renameTo(sentFile) }
    }

    val hasServer: Boolean get() = client.link != null
    /** Asking the Pi for a package. */
    var request by mutableStateOf(ActionState())
        private set
    private var answered = ""
    /** Sharing, sending, taking back or deleting one. */
    var fileAction by mutableStateOf(ActionState())
        private set
    /** A downloaded package for the share sheet; the screen shows it and clears this. */
    var share by mutableStateOf<Uri?>(null)

    val drives: List<DriveRow> get() = carState()?.drives.orEmpty()
    val progress: String? get() = SupportWords.progress(carState()?.support)

    val unavailable: String?
        get() {
            if (demo()) return Demo.UNAVAILABLE
            // Made on the Pi and kept on the server: without one (1.8.0) there is nowhere to put it.
            if (client.link == null) return "Support packages go through a server, and none is set up. On the Pi: python3 ~/Slot17/p0/support.py"
            val state = carState() ?: return "The Pi has not reported yet"
            if ("support" !in state.features.orEmpty()) return "The Pi needs software 1.5.0 for this"
            return null
        }

    /** Why a package can't go straight to the team now, or null. No server needed: Bluetooth carries the request. */
    val teamUnavailable: String?
        get() {
            if (demo()) return Demo.UNAVAILABLE
            val state = carState() ?: return "The Pi has not reported yet: connect over Bluetooth, or set up a server"
            if ("support_team" !in state.features.orEmpty()) return "The Pi needs software 1.12 to send a package to the team itself"
            return null
        }

    fun create(choice: String, session: String?, window: List<Int>?, recordings: Boolean, phoneLog: Boolean, places: Boolean,
               toTeam: Boolean = false) {
        if (toTeam) return createForTeam(choice, session, window, recordings, phoneLog, places)
        if (unavailable != null || request.busy) return
        teamCode = null
        val fields = mutableMapOf<String, kotlinx.serialization.json.JsonElement>(
            "choice" to JsonPrimitive(choice), "phone_log" to JsonPrimitive(phoneLog), "places" to JsonPrimitive(places),
        )
        if (choice != "quick" && session != null) fields["session"] = JsonPrimitive(session)
        if (choice != "quick" && window != null) fields["window"] = JsonArray(window.map { JsonPrimitive(it) })
        if (choice == "everything") fields["recordings"] = JsonPrimitive(recordings)
        note("support package requested: ${SupportWords.choice(choice)}${if (places) ", with places" else ""}")
        request = ActionState(text = "Preparing…", busy = true)
        phoneFiles(phoneLog, places) { arrived ->
            phoneFilesArrived = arrived
            // The server adds the newest it has: without this phone's own those would be older ones, or another phone's.
            if (!arrived) for (own in listOf("phone_log", "places")) fields[own] = JsonPrimitive(false)
            sendOp("support", JsonObject(fields)) { request = it }
        }
    }

    /** Straight to the team (1.12): a code from the inbox, this phone's files there, then the Pi is asked. */
    private fun createForTeam(choice: String, session: String?, window: List<Int>?, recordings: Boolean, phoneLog: Boolean, places: Boolean) {
        if (teamUnavailable != null || request.busy) return
        teamCode = null
        note("support package for the Slot17 team requested: ${SupportWords.choice(choice)}${if (places) ", with places" else ""}")
        request = ActionState(text = "Asking the Slot17 team's inbox for a code…", busy = true)
        session().launch {
            val reservation = inbox.reserve().getOrElse {
                request = ActionState(text = "Not sent: ${TeamInbox.why(it)}. This phone needs internet for it.", level = Level.BAD)
                return@launch
            }
            val ticket = TeamTicket.of(reservation, System.currentTimeMillis() / 1000.0, choice, places)
            sent = listOf(ticket) + sent
            saveSent()
            teamCode = ticket.code
            note("support package: the Slot17 team's code is ${ticket.code}")
            request = ActionState(text = "Code ${ticket.code}. Sending this phone's files…", busy = true)
            phoneFilesArrived = true
            for ((name, data) in phoneData(phoneLog, places)) {
                inbox.phoneFile(ticket, name, data).onFailure { phoneFilesArrived = false; note("support package: $name did not reach the Slot17 team: ${TeamInbox.why(it)}") }
            }
            val fields = mutableMapOf<String, kotlinx.serialization.json.JsonElement>(
                "choice" to JsonPrimitive(choice), "phone_log" to JsonPrimitive(false), "places" to JsonPrimitive(false),
                "team" to JsonObject(mapOf("code" to JsonPrimitive(ticket.code), "token" to JsonPrimitive(ticket.uploadToken))),
            )
            if (choice != "quick" && session != null) fields["session"] = JsonPrimitive(session)
            if (choice != "quick" && window != null) fields["window"] = JsonArray(window.map { JsonPrimitive(it) })
            if (choice == "everything") fields["recordings"] = JsonPrimitive(recordings)
            sendOp("support", JsonObject(fields)) { request = it }
        }
    }

    /**
     * How far each package sent to the team has come, from the inbox itself: also when the Pi's answer can't
     * reach this phone (out of Bluetooth range, a request that outlived the server's wait).
     */
    fun refreshSent() {
        val open = sent.filter { !it.finished }
        if (demo()) return
        if (open.isEmpty()) return
        session().launch {
            for (t in open) {
                val result = inbox.status(t)
                val updated = when {
                    result.isSuccess -> t.apply(result.getOrThrow())
                    ServerClient.status(result.exceptionOrNull()) == 404 -> t.copy(state = "failed", problem = "the Slot17 team's inbox no longer has it")
                    else -> continue                                         // no internet now: as it was
                }
                sent = sent.map { if (it.code == t.code) updated else it }
                // The Pi's own answer may never reach this phone: the inbox knows how it ended.
                if (t.code == teamCode && updated.finished && (request.busy || request.text == PendingCommands.NO_CONFIRMATION))
                    request = if (updated.state == "done") teamDone(t.code) else ActionState(request.id, updated.problem ?: "It did not work", Level.BAD)
            }
            saveSent()
        }
    }

    private fun teamDone(code: String): ActionState =
        if (phoneFilesArrived) ActionState(request.id, "Sent. Your code is $code: give it to the Slot17 team. They delete it after 30 days.", Level.OK)
        else ActionState(request.id, "Sent without this phone's files: they did not arrive. Your code is $code.", Level.WARN)

    private val quietS = 600.0
    private var progressSeen = ""
    private var progressAt = 0.0

    /** Nothing new for ten minutes: the button works again. The package is never asked for a second time by itself. */
    fun checkWaiting(now: Double) {
        if (!request.busy) { progressSeen = ""; return }
        val seen = request.id + request.text + carState()?.support + sent.firstOrNull { it.code == teamCode }
        if (seen != progressSeen) { progressSeen = seen; progressAt = now }
        else if (now - progressAt >= quietS) request = ActionState(request.id, PendingCommands.NO_CONFIRMATION, Level.BAD)
    }

    val sending: Boolean get() = sent.any { !it.finished }

    /** Deleted from the team's inbox at once, and from this phone's list. */
    fun takeBack(t: TeamTicket) {
        if (demo()) return
        fileAction = ActionState(text = "Taking it back…", busy = true)
        val now = session()                        // taking back goes on whatever changes; only its word may be too late
        scope.launch {
            inbox.delete(t).onSuccess {
                sent = sent.filter { it.code != t.code }
                saveSent()
                note("support package ${t.code} taken back from the Slot17 team")
                if (now.isActive) fileAction = ActionState(text = "Deleted from the Slot17 team's inbox", level = Level.OK)
            }.onFailure { if (now.isActive) fileAction = ActionState(text = "It did not work: ${TeamInbox.why(it)}", level = Level.BAD) }
        }
    }

    /** Off this phone's list only: for one that never arrived. */
    fun forget(t: TeamTicket) {
        sent = sent.filter { it.code != t.code }
        saveSent()
    }

    /** The server's answer for the request: the Pi's ack, with the package's name when it is ready. */
    fun apply(op: OpStatus) {
        if (op.id != request.id || !request.busy && op.state !in setOf("done", "failed", "expired")) return
        // A final answer stays in the Pi's state for minutes, and came by here every two seconds.
        if (op.state in setOf("done", "failed", "expired")) {
            if (answered == op.id + op.state) return
            answered = op.id + op.state
        }
        val code = teamCode
        if (code != null) {
            request = when (op.state) {
                "done" -> teamDone(code).also { note("support package sent to the Slot17 team as $code"); refreshSent() }
                "failed", "expired" -> ActionState(op.id, op.detail.ifEmpty { "It did not work" }, Level.BAD).also { refreshSent() }
                else -> ActionState(op.id, progress ?: "Waiting for the Pi…", Level.IDLE, true)
            }
            return
        }
        request = when (op.state) {
            "done" -> (if (phoneFilesArrived) ActionState(op.id, "Ready: ${op.detail}", Level.OK)
                else ActionState(op.id, "Ready, but without this phone's files: they did not arrive. Make it again to add them.", Level.WARN)).also { refresh() }
            "failed", "expired" -> ActionState(op.id, op.detail.ifEmpty { "It did not work" }, Level.BAD)
            else -> ActionState(op.id, progress ?: "Waiting for the Pi…", Level.IDLE, true)
        }
    }

    fun refresh() {
        if (client.link == null || demo()) { packages = emptyList(); return }
        session().launch {
            client.listSupport().onSuccess { packages = it }
                .onFailure { fileAction = ActionState(text = "Could not list them: ${errorWords(it)}", level = Level.BAD) }
        }
    }

    /** One of the list shown now: an older page or question may still hold one of another server. */
    private fun listed(p: SupportPackage) = !demo() && packages.any { it.name == p.name }

    fun shareFile(p: SupportPackage) {
        if (!listed(p)) return
        fileAction = ActionState(text = "Downloading ${SupportWords.size(p.size)}…", busy = true)
        session().launch {
            val dest = File(context.cacheDir, "support/${p.name}")
            context.cacheDir.resolve("support").listFiles()?.filter { it.name != p.name }?.forEach { it.delete() }
            client.downloadSupport(p.name, dest).onSuccess {
                share = FileProvider.getUriForFile(context, "${context.packageName}.files", it)
                fileAction = ActionState()
            }.onFailure { fileAction = ActionState(text = "Could not download it: ${errorWords(it)}", level = Level.BAD) }
        }
    }

    fun sendToTeam(p: SupportPackage) = action("send", p, "Sending to the Slot17 team…", consent = true) { body ->
        val code = runCatching { ProtocolJson.parseToJsonElement(body).jsonObject["code"]?.jsonPrimitive?.content }.getOrNull()
        note("support package sent to the Slot17 team as $code")
        "Sent. Your code is $code: give it to the Slot17 team. They delete it after 30 days."
    }

    fun takeBack(p: SupportPackage) = action("unsend", p, "Taking it back…") { "Deleted from the Slot17 team's inbox" }

    fun delete(p: SupportPackage) = action("delete", p, "Deleting…") { body ->
        when (runCatching { ProtocolJson.parseToJsonElement(body).jsonObject["team"]?.jsonPrimitive?.content }.getOrNull()) {
            "deleted" -> "Deleted from your server and from the Slot17 team's inbox"
            "left" -> "Deleted from your server. The Slot17 team's inbox did not answer; their copy goes after its 30 days."
            else -> "Deleted from your server"
        }
    }

    private fun action(kind: String, p: SupportPackage, busy: String, consent: Boolean = false, done: (String) -> String) {
        if (!listed(p)) return
        fileAction = ActionState(text = busy, busy = true)
        val fields = mutableMapOf<String, kotlinx.serialization.json.JsonElement>("name" to JsonPrimitive(p.name))
        if (consent) fields["consent"] = JsonPrimitive(true)
        session().launch {
            client.supportAction(kind, JsonObject(fields)).onSuccess {
                fileAction = ActionState(text = done(it.decodeToString()), level = Level.OK)
                refresh()
            }.onFailure {
                val why = when (ServerClient.status(it)) {
                    400 -> "the server refused it (one older than 1.12 sends at most 50 MB: choose Slot17 team when you make the package)"
                    502 -> "the Slot17 team's inbox did not answer; try again later"
                    else -> errorWords(it)
                }
                fileAction = ActionState(text = "It did not work: $why", level = Level.BAD)
            }
        }
    }
}
