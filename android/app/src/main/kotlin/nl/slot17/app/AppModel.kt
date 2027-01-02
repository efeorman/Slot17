package nl.slot17.app

import android.content.Context
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import nl.slot17.app.ui.toneOf
import nl.slot17.core.AlertDecision
import nl.slot17.core.BluetoothFile
import nl.slot17.core.BluetoothView
import nl.slot17.core.AlertEngine
import nl.slot17.core.AlertRecord
import nl.slot17.core.AlertSettings
import nl.slot17.core.ChainItem
import nl.slot17.core.CommandStatus
import nl.slot17.core.Demo
import nl.slot17.core.ExpectedStop
import nl.slot17.core.FaultNotices
import nl.slot17.core.Fmt
import nl.slot17.core.HeadlineStatus
import nl.slot17.core.InterferenceMeter
import nl.slot17.core.Level
import nl.slot17.core.LinkTracker
import nl.slot17.core.MatchKey
import nl.slot17.core.RouteStats
import nl.slot17.core.MarkSummary
import nl.slot17.core.MeterRow
import nl.slot17.core.Meters
import nl.slot17.core.OpStatus
import nl.slot17.core.PendingCommands
import nl.slot17.core.PiState
import nl.slot17.core.ProtocolJson
import nl.slot17.core.ReleaseInfo
import nl.slot17.core.RemoteConfig
import nl.slot17.core.ServerLink
import nl.slot17.core.ServerLogEntry
import nl.slot17.core.ServerMessage
import nl.slot17.core.Sighting
import nl.slot17.core.CarMessages
import nl.slot17.core.SetupCheck
import nl.slot17.core.CheckRow
import nl.slot17.core.SoundKind
import nl.slot17.core.SoundSynth
import nl.slot17.core.StandbySound
import nl.slot17.core.StandbyTicker
import nl.slot17.core.StatusBuilder
import nl.slot17.core.Updates
import nl.slot17.core.ChannelRow
import nl.slot17.core.DetectorState
import nl.slot17.core.MatchRow
import nl.slot17.core.NotifySwitch
import nl.slot17.core.PiHealth
import nl.slot17.core.Aircraft
import nl.slot17.core.tr
import nl.slot17.app.ui.linked
import nl.slot17.app.ui.live

/** The result of an action on the Pi or the server, as one line under its button. */
data class ActionState(val id: String = "", val text: String = "", val level: Level = Level.IDLE, val busy: Boolean = false)

/** Meter colours and words from the server's settings. Port of DisplayStyle.swift. */
data class DisplayStyle(
    val weak: String = "#6F8BA8",
    val silent: String = "#F5C542",
    val chime: String = "#FF4D4F",
    val strongOutline: String = "#FFFFFF",
    val strongBadge: String = "STRONG",
    val frequentText: String = "Frequent bursts",
    val pulseOnNewStrong: Boolean = true,
    val tileGap: Double = 10.0,
    val floorQuiet: Double? = null,
) {
    companion object {
        fun from(d: RemoteConfig.Display?): DisplayStyle {
            val s = DisplayStyle()
            d ?: return s
            return DisplayStyle(d.weakColour ?: s.weak, d.silentColour ?: s.silent, d.chimeColour ?: s.chime,
                d.strongOutlineColour ?: s.strongOutline, d.strongBadge ?: s.strongBadge, d.frequentText ?: s.frequentText,
                d.pulseOnNewStrong ?: s.pulseOnNewStrong, d.tileGapS ?: s.tileGap, d.floorQuietDB)
        }
    }
}

/** The way the readings on the screen came. */
enum class DataRoute { NONE, BLUETOOTH, SERVER, DEMO }

enum class Tab { LIVE, HISTORY, PI, SETTINGS }

/**
 * Everything the screens show and every rule the app follows. A port of ios/Slot17/Services/AppModel.swift,
 * keeping its order of checks, its words and its timings, so both apps behave the same in the car.
 * All of it runs on the main thread; the network work runs elsewhere and reports back here.
 */
class AppModel(private val context: Context, firstStep: FirstStart.Step? = null) {
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val store = Store(context)
    val log = EventLog(java.io.File(context.filesDir, "app.log"))
    val audio = SoundPlayer(context) { note(it) }
    val location = LocationTracker(context, store) { note(it) }
    val notices = Notices(context)
    private val car = AutoMessages(context)
    private val client = ServerClient(scope, ::received, ::note, ::unauthorised)
    private val tracker = LinkTracker()
    private var engine = AlertEngine()
    private var interference = InterferenceMeter()
    private val faultNotices = FaultNotices()
    /** The Bluetooth route to the Pi, beside the server (1.4.0). */
    val bluetooth = BluetoothRoute(context, store, sendOp = { kind, fields, apply -> sendOp(kind, fields, apply) },
        carState = { carStateNow }, deliver = ::bluetoothMatches, changed = ::refresh, note = ::note,
        carStateAge = { carStateAge }, answered = ::bluetoothAnswers, fileArrived = ::bluetoothFile, demo = { demo },
        waiting = { id, apply -> waitFor(id, overBluetooth = false, apply = apply) }, heard = { heard(it, final = true) }, pairedNow = ::pairedNow,
        pairingChanged = ::pairingChanged, leavingPi = { store.prefs.edit().putLong("pairSince", System.currentTimeMillis()).commit() })
    /** Support packages from the Pi screen (1.5.0). */
    val support = SupportRoute(context, scope, client, sendOp = { kind, fields, apply -> sendOp(kind, fields, apply) },
        carState = { if (demo) null else carStateNow }, phoneFiles = ::supportPhoneFiles, note = ::note,
        phoneData = { withLog, places -> supportPhoneData(withLog, places) }, demo = { demo }, session = { session })

    // What the screens show
    var tab by mutableStateOf(Tab.LIVE)
    /** The page of the first start still to be shown (the language, then the welcome), or null. */
    var firstStep by mutableStateOf(firstStep)
        private set
    /** The open page shows the log or the figures: only then are they made at every step. */
    var wantsDetails = false
        set(value) { field = value; if (value) refresh() }
    var headline by mutableStateOf(HeadlineStatus(Level.IDLE, "Starting…", ""))
        private set
    var chain by mutableStateOf(emptyList<ChainItem>())
        private set
    var meters by mutableStateOf(emptyList<MeterRow>())
        private set
    /** Every channel after the first three, for the list behind "more signals". */
    var extraMeters by mutableStateOf(emptyList<MeterRow>())
        private set
    var showBars by mutableStateOf(false)
        private set
    /** Which way brings the Pi's data now. */
    var route by mutableStateOf(DataRoute.NONE)
        private set
    var receiverQuiet by mutableStateOf(false)
        private set
    var mutedSeconds by mutableStateOf(0)
        private set
    /** What became of the last sound test, in words; empty before one. */
    var soundTest by mutableStateOf("")
        private set
    var soundTestOK by mutableStateOf(true)
        private set
    var soundLine by mutableStateOf("")
        private set
    var soundOK by mutableStateOf(false)
        private set
    var sightings by mutableStateOf(Demo.notes(store.load("sightings.json", ListSerializer(Sighting.serializer())) ?: emptyList()))
        private set
    var alerts by mutableStateOf(Demo.alerts(store.load("alerts.json", ListSerializer(AlertRecord.serializer())) ?: emptyList()))
        private set
    /** The real lists, while the demo shows its own: untouched until it ends. Nothing of the demo is saved. */
    private class Real(val alerts: List<AlertRecord>, val sightings: List<Sighting>)
    private var real: Real? = null
    var logLines by mutableStateOf(emptyList<String>())
        private set
    var serverLogs by mutableStateOf(emptyList<ServerLogEntry>())
        private set
    var serverLogsNote by mutableStateOf("")
        private set
    var logUpload by mutableStateOf(ActionState())
        private set
    var piLogs by mutableStateOf(ActionState())
        private set
    private val powerOffState = mutableStateOf(ActionState())
    private val stopState = mutableStateOf(ActionState())
    /** A stop or power off that failed is no reason to keep quiet about a fault. */
    var powerOff: ActionState
        get() = powerOffState.value
        private set(value) { outageAsked(powerOffState.value, value); powerOffState.value = value }
    var stopAction: ActionState
        get() = stopState.value
        private set(value) { outageAsked(stopState.value, value); stopState.value = value }

    private fun outageAsked(was: ActionState, now: ActionState) {
        if (now.level == Level.BAD) expectedStop.failed()
        else if (now.level == Level.OK && was.level == Level.BAD) expectedStop.asked(mono())       // the answer came after all, only late
    }
    var pushoverAction by mutableStateOf(ActionState())
    var doctorAction by mutableStateOf(ActionState())
        private set
    var recordingAction by mutableStateOf(ActionState())
        private set
    var recordingWanted by mutableStateOf<Boolean?>(null)
        private set
    var pushoverWanted by mutableStateOf<Boolean?>(null)
        private set
    var diagnostics by mutableStateOf(emptyList<Pair<String, String>>())
        private set
    var hasLink by mutableStateOf(false)
        private set
    var linkHost by mutableStateOf("")
        private set
    var linkIsHttps by mutableStateOf(false)
        private set
    var banner by mutableStateOf("")
        private set
    var style by mutableStateOf(DisplayStyle())
        private set
    var configStatus by mutableStateOf("Built-in settings")
        private set
    var markSummary by mutableStateOf(MarkSummary())
        private set
    var driveUpload by mutableStateOf(ActionState())
        private set
    var piState by mutableStateOf<PiState?>(null)
        private set
    /** Pi logs that came over Bluetooth (1.6.0), newest first. Declared before init, which loads them. */
    var phonePiLogs by mutableStateOf(emptyList<PhoneLog>())
        private set
    var lastMessage by mutableStateOf<ServerMessage?>(null)
        private set
    var locationStatus by mutableStateOf("Off")
        private set
    var noticePermission by mutableStateOf(notices.permission)
        private set
    /** Android shows the ongoing notice, as far as its settings go. */
    var liveNoticeAllowed by mutableStateOf(notices.liveAllowed)
        private set
    var serviceRunning by mutableStateOf(false)
    var settings by mutableStateOf(store.load("settings.json", AlertSettings.serializer()) ?: AlertSettings())
        private set
    var demo by mutableStateOf(false)
        private set
    /** The in-app update, as words for the Settings screen; null when none is going on. */
    var updateState by mutableStateOf<String?>(null)
    val updater = AppUpdater(context)
    /** This build has the page on the car's own screen, and its pop-ups. */
    internal var carApp = BuildConfig.FROM_PLAY
    private val popup = CarPopup(context)
    private var lastPopup = Double.NEGATIVE_INFINITY
    /** The wall clock in whole seconds, so "12 s ago" lines move on by themselves. */
    var nowMs by mutableStateOf(System.currentTimeMillis())
        private set
    /** Whole-band interference in about the last minute, as a percent of the detector's windows. */
    var interferencePercent by mutableStateOf<Double?>(null)
        private set

    private var applyingRemote = false
    private var remote: RemoteConfig? = null
    private var remoteVersion: String? = null
    private var soundRetryNeeded = false
    private var lastConfigFetch = Double.NEGATIVE_INFINITY
    private var carGoneSince: Double? = null
    private var driveUploadDoneThisStop = false
    private var mutedUntil = Double.NEGATIVE_INFINITY
    private var standbyTicker = StandbyTicker()
    /** Standby pips played since the app started, and when the log last said so (once a minute at most, 1.12.0). */
    private var standbyPips = 0
    private var standbyPipsNoted = Double.NEGATIVE_INFINITY
    private var lastProbeAt = Double.NEGATIVE_INFINITY
    private var probing = false
    private var lastAuthRetry = Double.NEGATIVE_INFINITY
    private var lastTick = mono()
    private var suspensions = 0
    private var messages = 0
    private var lastQuietTone = Double.NEGATIVE_INFINITY
    private var wasLiveAt: Double? = null
    private var linkToneOutageDone = false
    /** Not listening, to spare the phone: no car data for the time set, with the app closed. */
    var asleep by mutableStateOf(false)
        private set
    /** Reconnect was tapped, and nothing came yet. */
    var reconnecting by mutableStateOf(false)
        private set
    private var reconnectUntil = 0.0
    private var driveRetryAt = Double.NEGATIVE_INFINITY
    /**
     * Everything asked of a server, the Pi or the team's inbox runs in here. Another link, another pairing and the demo
     * end it, so nothing prepared for the one is sent to, or shown for, the next.
     */
    private var session = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    /** The sounds of the settings version in use that are still on their way. */
    private var soundLoads: Job = SupervisorJob(session.coroutineContext.job)
    /** Requests to the Pi without a final answer, and what to do when it comes or stays away. */
    private val pending = PendingCommands()
    private val requests = HashMap<String, Request>()
    private var lastCarLiveAt = Double.NEGATIVE_INFINITY
    private var tickInterval = 0.25
    private var linkWarningRefusalNoted = false
    private var listeningSince = mono()
    private val expectedStop = ExpectedStop()
    private var noDataSince: Double? = null
    private var demoStart = mono()
    private var demoSeq = 0
    private var demoBeat = 0
    private var lastResend = Double.NEGATIVE_INFINITY
    private var lastHistorySave = mono()
    private var historyDirty = false
    private var listening = false
    private var visible = false
    private var lastLagNote = Double.NEGATIVE_INFINITY
    private var lastNotice: LiveNotice? = null
    private var lastNoticeAt = Double.NEGATIVE_INFINITY
    private var lastWidgetLine = ""
    private var lastAlertIdShown: String? = null

    private val tickRunnable = object : Runnable {
        override fun run() {
            tick()
            if (listening) main.postDelayed(this, (tickInterval * 1000).toLong())
        }
    }

    init {
        loadPhonePiLogs()
        // Standby pips: a count once a minute at most, not a line each.
        audio.onResult = { r ->
            val name = r.kind.name.lowercase()
            val peak = r.peakDB
            if (r.cancelled) {
                soundFailed(r.token, r.why)
            } else if (r.test) {
                note(if (r.played) "sound test played: $name, peak ${Fmt.fixed(peak, 1)} dBFS, output ${r.output}"
                    else "PROBLEM sound test $name not played: ${r.why}")
                soundTestOK = r.played
                soundTest = when {
                    !r.played -> "Test not played: ${r.why}. Try again."
                    settings.volume < 0.05 -> "Test sent to ${r.output}, but the app's volume is at zero."
                    else -> "Test sent to ${r.output}. Heard nothing? Turn up the media volume there."
                }
            } else if (!r.played) {
                note("PROBLEM sound $name not played: ${r.why}")
                soundFailed(r.token, "the sound failed: ${r.why}")
            } else if (r.kind != SoundKind.STANDBY && r.kind != SoundKind.STANDBY_CLOSE) {
                note("sound played: $name, peak ${Fmt.fixed(peak, 1)} dBFS, output ${r.output}")
            } else {
                standbyPips++
                val now = SystemClock.elapsedRealtime() / 1000.0
                if (now - standbyPipsNoted >= 60) {
                    standbyPipsNoted = now
                    note("standby pips played: $standbyPips since the app started, peak ${Fmt.fixed(peak, 1)} dBFS")
                }
            }
        }
        audio.onStarted = { token -> carLines[token]?.let { it.started = true; tellCar(token) } }
        location.onChange = { locationStatus = location.statusText }
        location.trackEvery = settings.trackEvery
        if (linkSince > 0) location.forget(linkSince, 0)
        applyAudioSettings()
        note("app started, version $version; battery $batteryText")
        loadLink()
        welcomeDone()
        loadCachedConfig()
        recomputeSummary()
        refresh()
    }

    // Opening and closing

    /** Opened by the person: everything that listens and makes sound starts now. */
    fun becameVisible() {
        visible = true
        note("app opened; output ${audio.routeName}")
        opened()
    }

    /** Called after every step while the page on the car's own screen is in front. */
    var carChanged: (() -> Unit)? = null
    private var carShown = false
    private var carPage: Any? = null

    /** Opened on the car's screen, maybe with the phone locked: the same as opening the app. */
    fun carScreenShown(page: Any? = null) {
        carShown = true
        carPage = page
        note("car screen opened; output ${audio.routeName}")
        opened()
    }

    fun carScreenHidden(page: Any? = null) {
        if (carPage !== page) return           // a newer page is there already
        carShown = false
        note("car screen closed or behind another app")
        if (demo && listening && !visible) { stopListening("the demo is closed"); audio.stopPlaying() }
    }

    /** A note from the car's screen; [done] gets the words to show there. */
    fun carNote(label: Sighting.Label, done: (String) -> Unit) {
        val wasDemo = demo
        val added = mark(label, "android auto") { kept ->
            done(if (!kept) show("Not saved") else if (wasDemo) tr("demo, nothing saved") else tr("Marked: {label}", "label" to show(label.title)))
        }
        if (!added) done(tr("Already noted a moment ago"))
    }

    private fun opened() {
        noticePermission = notices.permission
        liveNoticeAllowed = notices.liveAllowed
        asleep = false
        // The first pages need no service, no sound and no place: that begins with a way to a Pi, or the demo.
        if (!linked) { refresh(); return }
        noDataSince = null
        tickInterval = if (visible) 0.25 else 1.0
        if (!listening) {
            listening = true
            listeningSince = mono()
            lastTick = mono()
            demoStart = mono()
            audio.arm()
            if (settings.recordLocation) location.start()
            if (!demo) connect()
            main.post(tickRunnable)
        } else {
            if (!audio.armed) audio.arm()
            if (settings.recordLocation) location.start()
            if (!demo && hasLink && !tracker.authFailed && mono() - tracker.rxAt > LinkTracker.LINK_LOST) connect()
        }
        sendLeftoverDriveRecords()
        LinkService.start(context)
        bluetooth.start()
        refresh()
    }

    fun becameHidden() {
        visible = false
        tickInterval = 1.0
        saveHistory()
        // Nobody sees now that it is only the demo: no sample beeps with the screen off.
        if (demo && listening && !carShown) { stopListening("the demo is closed"); audio.stopPlaying() }
        if (listening) location.saveTrack()
        note("app moved to the background; output ${audio.routeName}")
    }

    // Connection

    private fun loadLink() {
        val link = store.link?.let(ServerLink::parse)
        client.configure(link)
        hasLink = link != null
        linkHost = link?.base?.substringAfter("://") ?: ""
        linkIsHttps = link?.base?.startsWith("https") == true
    }

    /** Returns a reason if the text is not a private link. */
    fun setLink(text: String): String? {
        val link = ServerLink.parse(text) ?: return "That is not a private link. It looks like http://address:port/?key=..."
        if (demo) switchDemo(false, connect = false)
        resetLink()
        // Another key or http instead of https is another link too: the key says whose drives the server keeps.
        if (link != store.link?.let(ServerLink::parse)) {
            val now = System.currentTimeMillis()
            store.changeLink(text.trim(), now)
            location.forget(now)
            forgetServerSettings()
        }
        loadLink()
        welcomeDone()
        if (visible && !listening) becameVisible() else connect()
        note("private link changed; server $linkHost")
        refresh()
        return null
    }

    fun removeLink() {
        resetLink()
        store.link = null
        loadLink()
        serverLogs = emptyList()
        refresh()
    }

    /** The Reconnect button: every way this phone has, at once. */
    fun reconnect() {
        if (reconnecting) return
        note("reconnect asked for")
        reconnecting = true
        reconnectUntil = mono() + 8
        noDataSince = null
        if (!asleep) {
            probing = false
            connect()
            bluetooth.restart()
        } else becameVisible()
        refresh()
    }

    fun finishFirstStep() {
        firstStep = if (firstStep == FirstStart.Step.LANGUAGE) FirstStart.Step.WELCOME else null
        FirstStart.save(context, firstStep)
        welcomeDone()
    }

    /** The welcome page is over once there is a way to a Pi, however the person came to it. */
    private fun welcomeDone() {
        if (firstStep == FirstStart.Step.WELCOME && (hasLink || bluetooth.paired)) { firstStep = null; FirstStart.save(context, null) }
    }

    /** This phone was paired: the listening begins if it had not. */
    private fun pairedNow() {
        welcomeDone()
        if (visible && !listening) becameVisible()
        else if (visible) LinkService.start(context)           // it may say now that it works with a Bluetooth device
        refresh()
    }

    /** Another pairing: notes the Pi before never answered stay on this phone, as [send] does with each. */
    private fun pairingChanged() {
        newSession()
        sightings = sightings.map { if (it.needsSending && it.seenAtMs <= notesSince) it.keptHere() else it }
        saveSightings()
    }

    /** Another language: everything drawn outside the app's own screen is written again. */
    fun languageChanged() {
        notices.makeChannels()
        car.makeChannel()
        lastNotice = null
        lastWidgetLine = ""
        refresh()
        updateNotice(mono())
        refreshTiles(context)
    }

    fun switchDemo(on: Boolean, connect: Boolean = true) {
        if (on == demo) return
        newSession()                               // while the lists are still those its sounds belong to
        location.paused = on
        if (on) car.clear() else audio.stopPlaying()          // no answer to a real beep, no clip of the demo after it
        if (on) {
            saveHistory()
            real = Real(alerts, sightings)
            alerts = emptyList()
            sightings = emptyList()
        }
        demo = on
        real?.takeIf { !on }?.let { alerts = it.alerts; sightings = it.sightings; real = null }
        historyDirty = false
        interference = InterferenceMeter()
        interferencePercent = null
        standbyTicker = StandbyTicker()
        recomputeSummary()
        resetLink()
        demoStart = mono()
        if (on) client.closeStream() else if (connect) {
            connect()
            if (listening) bluetooth.start()
        }
        if (!on && listening && settings.recordLocation) location.start()
        if (on && !listening) becameVisible()
        refresh()
    }

    /** Another server's rules, words and sounds must not stay in use on this one. */
    private fun forgetServerSettings() {
        store.delete(CONFIG_CACHE)
        remote = null
        remoteVersion = null
        soundRetryNeeded = false
        serverLogs = emptyList()
        sightings = sightings.map { if (it.needsSending) it.keptHere() else it }
        saveSightings()
        applyingRemote = true
        setSettingsInternal(settings.restoreBuiltInRules())
        applyingRemote = false
        banner = ""
        style = DisplayStyle()
        for (kind in SOUND_KINDS) audio.setSound(kind, SoundPlayer.Sound(SoundSynth.render(kind.builtIn), 44_100))
        configStatus = "Built-in settings"
    }

    /** For another link, Pi or the demo: nothing under way reaches it. */
    private fun newSession() {
        if (soundLoads.children.any { it.isActive }) soundRetryNeeded = true      // else the same version is never fetched again
        session.cancel()
        session = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        soundLoads = SupervisorJob(session.coroutineContext.job)
        probing = false
        driveUploadDoneThisStop = false
        audio.newSession("sound is not armed")
        carLines.clear()
        popup.clear()
        expectedStop.failed()
        forgetRequests()
    }

    private fun resetLink() {
        newSession()
        tracker.reset()
        tracker.demo = demo
        engine = AlertEngine()
        wasLiveAt = null
        linkToneOutageDone = false
        lastProbeAt = Double.NEGATIVE_INFINITY
    }

    /** What was asked of one Pi or server is never finished on another, and no button keeps waiting for it. */
    private fun forgetRequests() {
        pending.clear()
        requests.clear()
        fun free(a: ActionState) = if (a.busy) ActionState() else a
        // Also a stop that was done: it says nothing about the next Pi.
        stopAction = ActionState(); powerOff = ActionState()
        recordingAction = free(recordingAction); pushoverAction = free(pushoverAction); doctorAction = free(doctorAction)
        piLogs = free(piLogs); logUpload = free(logUpload); driveUpload = free(driveUpload)
        pushoverWanted = null
        recordingWanted = null
        bluetooth.forgetRequests()
        support.forgetRequests()
    }

    private fun connect() {
        if (!hasLink || demo) return
        client.openStream()
        probe()
        fetchConfig()
    }

    // Settings from the server

    private fun loadCachedConfig() {
        val decoded = store.readText(CONFIG_CACHE)?.let(RemoteConfig::decode) ?: return
        if (decoded.second.problems.isEmpty()) applyRemote(decoded.first, decoded.second, "saved copy")
    }

    fun fetchConfig() {
        if (!hasLink || demo) return
        lastConfigFetch = mono()
        session.launch {
            val result = client.fetchConfig()
            result.onSuccess { text ->
                val decoded = RemoteConfig.decode(text)
                if (decoded == null) {
                    configStatus = "Server settings unreadable; keeping the current ones"
                    note("PROBLEM server settings could not be read")
                    return@onSuccess
                }
                val problems = decoded.second.problems
                if (problems.isNotEmpty()) {
                    configStatus = "Server settings refused: ${problems.take(2).joinToString("; ")}"
                    note("PROBLEM server settings refused: ${problems.joinToString("; ")}")
                    return@onSuccess
                }
                if (decoded.first == remoteVersion && !soundRetryNeeded) return@onSuccess
                store.writeText(CONFIG_CACHE, text)
                applyRemote(decoded.first, decoded.second, "server")
            }.onFailure {
                if (ServerClient.status(it) == 404 && remote == null) configStatus = "Built-in settings (none on the server)"
            }
        }
    }

    private fun applyRemote(version: String, config: RemoteConfig, source: String) {
        remote = config
        remoteVersion = version
        applyingRemote = true
        setSettingsInternal(settings.apply(config))
        applyingRemote = false
        banner = config.message ?: ""
        soundRetryNeeded = false
        soundLoads.cancel()                        // those of an older version
        soundLoads = SupervisorJob(session.coroutineContext.job)
        style = DisplayStyle.from(config.display)
        for (kind in SOUND_KINDS) {
            val name = if (kind == SoundKind.LINK_LOST) "link_lost" else kind.name.lowercase()
            val spec = config.sounds?.get(name) ?: kind.builtIn
            val wav = spec.wav
            if (wav != null) loadServerSound(kind, wav) else audio.setSound(kind, SoundPlayer.Sound(SoundSynth.render(spec), 44_100))
        }
        configStatus = if (source == "server") "Server, version $version" else "Saved copy of server version $version"
        note("settings $version applied from the $source" +
            if (settings.overrides.isEmpty()) "" else "; kept your own: ${settings.overrides.sorted().joinToString(", ")}")
    }

    private fun loadServerSound(kind: SoundKind, name: String) {
        session.launch(soundLoads) {
            val result = client.fetchSound(name)
            val sound = result.getOrNull()?.let(SoundPlayer::wav)
            if (sound != null) {
                audio.setSound(kind, sound)
                note("sound ${kind.name.lowercase()} now plays $name from the server")
            } else {
                soundRetryNeeded = true
                note("PROBLEM sound $name could not be used; ${kind.name.lowercase()} keeps its current sound for now")
            }
        }
    }

    /** Drops the operator's own changes to the levels, so the server's (or built-in) values apply again. */
    fun useServerSettings() {
        applyingRemote = true
        val d = AlertSettings()
        var reset = settings.copy(overrides = settings.overrides - AlertSettings.LEVELS, red = d.red, yellow = d.yellow, quietRed = d.quietRed, quietGap = d.quietGap)
        remote?.let { reset = reset.apply(it) }
        setSettingsInternal(reset)
        applyingRemote = false
        note("own level changes cleared; using ${if (remote == null) "built-in" else "server"} settings")
    }

    /** A change from the Settings screen: remembered as the operator's own, so the server leaves it alone. */
    fun updateSettings(change: (AlertSettings) -> AlertSettings) = setSettingsInternal(change(settings))

    private fun setSettingsInternal(new: AlertSettings) {
        val old = settings
        if (new == old) return
        var s = new
        if (!applyingRemote) s = s.copy(overrides = s.overrides + AlertSettings.changedKeys(old, s))
        if (s.standbySound != old.standbySound) note("sound for radios on standby: ${s.standbySound.title}")
        settings = s
        store.save("settings.json", AlertSettings.serializer(), s)
        applyAudioSettings()
        location.trackEvery = s.trackEvery
        if (s.recordLocation != old.recordLocation) { if (s.recordLocation && listening) location.start() else location.stop() }
        if (s.summaryWindow != old.summaryWindow) recomputeSummary()
        if (!s.sound && old.sound) audio.cancelWaiting("sound is switched off")
        refresh()
        if (s.liveActivity != old.liveActivity) { lastNotice = null; lastNoticeAt = 0.0; updateNotice(mono()) }
    }

    // Messages

    private fun probe(hedging: Boolean = false) {
        if (probing || demo || !hasLink) return
        probing = true
        lastProbeAt = mono()
        session.launch {
            val p = if (hedging) client.probe(LinkTracker.HEDGE_TIMEOUT_S) else client.probe()
            probing = false
            p ?: return@launch
            val m = p.message
            if (m != null) {
                // The server answers and the stream still says nothing: that connection is stuck, open another.
                val silent = p.end - client.streamAliveAt
                if (hedging && !asleep && !tracker.authFailed &&
                    LinkTracker.mayReopen(silent, p.end - client.openedAt, client.emptyOpens)) {
                    note("stream silent for %.1f s while the server answers: opened again".format(java.util.Locale.ROOT, silent))
                    client.openStream()
                }
                handleAcceptance(tracker.applyProbe(m, p.begin, p.end), m)
                refresh()
            } else if (ServerClient.status(p.error) == 401) {
                unauthorised()
            }
        }
    }

    private fun unauthorised() {
        if (tracker.authFailed) return
        tracker.authFailed = true
        engine.clearWaiting()
        client.closeStream()
        note("PROBLEM the server refused the private link")
        refresh()
    }

    private fun received(message: ServerMessage) {
        if (demo) return
        handleAcceptance(tracker.accept(message, mono()), message)
        if (message.release != null) announceUpdates()
        if (!tracker.clockReady(mono()) && mono() - lastProbeAt >= 2) probe()
        refresh()
        if (listening) updateNotice(mono())
    }

    private fun handleAcceptance(result: LinkTracker.Acceptance, message: ServerMessage) {
        if (result == LinkTracker.Acceptance.REFUSED) return
        messages++
        if (result == LinkTracker.Acceptance.FRESH_AND_NEW_SCOPE) engine.resetContext()
        if (result == LinkTracker.Acceptance.FRESH || result == LinkTracker.Acceptance.FRESH_AND_NEW_SCOPE) {
            val d = message.state?.detector
            if (d?.windows != null && d.wholeBandWindows != null) {
                interference.add(mono(), d.windows!!, d.wholeBandWindows!!)
                interferencePercent = interference.percent
            }
            serverMatches(message.state?.matches ?: emptyList())
            engine.ingest(message.state?.matches ?: emptyList(), tracker.frame, message.state?.channels ?: emptyList(), tracker.scope)
        }
        flushMatches()
        applyOps(message.ops ?: emptyList(), message.command, message.serverMono)
    }

    /** Matches from the server: counted for the route figures, and an alert first heard over Bluetooth takes the server's id. */
    private fun serverMatches(matches: List<MatchRow>) {
        val now = mono()
        for (m in matches) {
            val key = MatchKey.of(m)
            bluetooth.stats.arrived(key, RouteStats.Route.SERVER, now)
            val i = alerts.indexOfFirst { it.id == "bt:$key" }
            if (i >= 0) {
                alerts = alerts.toMutableList().also { it[i] = it[i].copy(id = m.id) }
                historyDirty = true
            }
        }
    }

    /** Matches over Bluetooth: their age counts from when they arrived, so no server clock is needed. */
    private fun bluetoothMatches(matches: List<MatchRow>, receivedAt: Double) {
        if (demo) return
        engine.ingest(matches, null, bluetooth.feed.channels, tracker.scope, receivedAt)
        flushMatches()
        refresh()
    }

    private fun flushMatches() {
        val now = mono()
        val context = AlertEngine.Context(
            now = now, live = tracker.live(now) || bluetoothLive(now), mayHold = tracker.mayHoldMatches(now), scope = tracker.scope,
            settings = settings, armed = audio.armed, audioProblem = audio.problem, mutedUntil = mutedUntil,
            age = { w ->
                w.receivedAt?.let { w.match.age + (now - it) }
                    ?: w.frame?.let { w.match.age + tracker.elapsed(it, now) } ?: Double.POSITIVE_INFINITY
            },
            play = { audio.play(it, of = engine.token) },
        )
        for (decision in engine.flush(context)) record(decision)
    }

    private fun record(d: AlertDecision) {
        var sound: SoundKind? = null
        var reason = ""
        when (val o = d.outcome) {
            is AlertDecision.Outcome.Played -> {
                sound = o.kind
                note("${o.kind.name.lowercase()} for L${d.channel}, ${db(d.strength)}, ${Fmt.fixed(d.age, 1)} s old")
                // An urgent beep always; a chime only over our own page, so the map is not covered for each one.
                if (settings.carMessages && !demo && (o.kind == SoundKind.URGENT || o.kind == SoundKind.CHIME && carApp && carShown)) {
                    val said = if (d.strength == null) tr("Strong burst on {ch}", "ch" to "L${d.channel}")
                        else tr("Strong burst on {ch}, {db} dB", "ch" to "L${d.channel}", "db" to Fmt.fixed(d.strength!!, 0))
                    // Another app answers whether a car screen is there: the beep must not wait for that.
                    carLines[d.token] = CarLine(said, o.kind, d.channel, d.strength)
                    session.launch {
                        if (withContext(Dispatchers.IO) { car.connected() }) { carLines[d.token]?.inCar = true; tellCar(d.token) }
                        else carLines.remove(d.token)
                    }
                }
            }
            is AlertDecision.Outcome.Silent -> {
                reason = o.reason
                note("silent for L${d.channel}, ${db(d.strength)}: ${o.reason}")
            }
        }
        val record = AlertRecord(d.id, System.currentTimeMillis(), d.channel, d.strength, d.age, sound, reason,
            if (settings.recordLocation && !demo) location.place else null, d.rule, d.token)
        alerts = (listOf(record) + alerts).take(1000)
        historyDirty = true
        if (sound != null) recomputeSummary()
    }

    /** An urgent beep for the car screen: told once it has really begun and a car screen is there. */
    private class CarLine(val text: String, val kind: SoundKind, val channel: Int, val strength: Double?) { val at = mono(); val atMs = System.currentTimeMillis(); var started = false; var inCar = false }
    private val carLines = HashMap<Int, CarLine>()

    private fun tellCar(token: Int) {
        val line = carLines[token]?.takeIf { it.started && it.inCar } ?: return
        carLines.remove(token)
        // The build for Google Play has the pop-up alone: there only real conversations may be messages.
        if (!carApp) { car.post(line.text, mono(), notices.allowed)?.let { note("android auto: not shown, $it") }; return }
        // Meanwhile the page may be gone, or a newer beep was shown: an old one must not look new.
        val left = CarPopup.SHOWN_MS - ((mono() - line.at) * 1000).toLong()
        if (!settings.carMessages || !notices.allowed || left < 2000 || line.at < lastPopup || line.kind == SoundKind.CHIME && !carShown) return
        lastPopup = line.at
        val row = MeterRow(line.channel, 0.0, line.strength, 0.0, 1, false)
        runCatching {
            popup.post("L${line.channel} · " + levelWord(row, settings, style), decibel(line.strength),
                CarPicture.Look(levelWord(row, settings, style), "L${line.channel}", decibel(line.strength), clock(line.atMs, true),
                    line.strength, toneOf(line.strength, settings), settings.urgentLevel, icon = "bellF"), left)
        }.onFailure { note("PROBLEM the pop-up in the car failed: ${errorWords(it)}") }
    }

    /** A beep that started and was never heard: its pauses end, and the list no longer says that it sounded. */
    private fun soundFailed(token: Int, reason: String) {
        if (token == 0) return                     // a pip or a warning: no alert
        carLines.remove(token)
        engine.soundFailed(token)
        val i = alerts.indexOfFirst { it.token == token }
        if (i < 0) return
        alerts = alerts.toMutableList().also { it[i] = it[i].copy(sound = null, reason = reason) }
        historyDirty = true
        recomputeSummary()
    }

    private fun recomputeSummary() {
        markSummary = MarkSummary.make(alerts, sightings, settings.summaryWindow)
    }

    // The regular tick

    private fun tick() {
        val now = mono()
        if (asleep) { lastTick = now; return }
        if (listening && !linked) { stopListening("there is no way to a Pi any more"); refresh(); return }
        val late = now - lastTick
        if (late > tickInterval + 1 && late <= 5 && now - lastLagNote >= 60) {
            lastLagNote = now
            note("app lagged: ${Fmt.fixed(late, 1)} s between ticks")
        }
        if (now - lastTick > 5) {
            suspensions++
            note("PROBLEM Android stopped this app for ${Fmt.fixed(now - lastTick, 0)} s")
        }
        lastTick = now
        if (demo) {
            val message = demoMessage(now)
            handleAcceptance(tracker.accept(message, now), message)
        }
        watchdog(now)
        flushMatches()
        // A stop asked for is expected silence. One by itself (1.6.0 Pis say why) is not: then the warning plays.
        val said = detectorNow(now)
        expectedStop.step(tracker.live(now) || bluetoothLive(now), said?.state, said?.reasons ?: emptyList(), now)
        // It runs again after a stop or power off from here: a later outage has another cause.
        if (!expectedStop.expected && said != null && said.state != "stopped") {
            if (stopAction.level == Level.OK && !stopAction.busy) stopAction = ActionState()
            if (powerOff.level == Level.OK && !powerOff.busy) powerOff = ActionState()
        }
        checkEquipmentTones(now)
        checkAutoSleep(now)
        checkDriveEnded(now)
        bluetooth.stats.settle(now)
        checkPending(now)
        support.checkWaiting(now)
        updateLocationPower(now)
        resendPending(now)
        checkFaultNotices(now)
        if (hasLink && !demo && now - lastConfigFetch >= 300) fetchConfig()
        if (historyDirty && now - lastHistorySave > 20) saveHistory()
        refresh()
        updateNotice(now)
    }

    private fun watchdog(now: Double) {
        if (!hasLink || demo) return
        if (tracker.authFailed) {
            if (now - lastAuthRetry > 15) { lastAuthRetry = now; retryRefusedLink() }
            return
        }
        val silent = if (tracker.frame != null) now - tracker.rxAt else now - client.openedAt
        if (silent > LinkTracker.REOPEN_AFTER && now - client.openedAt > LinkTracker.REOPEN_AFTER) client.openStream()
        if (tracker.frame?.message?.recent != null && LinkTracker.hedge(now - client.streamAliveAt, now - lastProbeAt)) {
            probe(hedging = true)
        } else if (now - lastProbeAt >= LinkTracker.CLOCK_REFRESH) {
            probe()
        }
    }

    /** While the key is refused, ask again in case it starts working, without any stream. */
    private fun retryRefusedLink() {
        session.launch {
            val p = client.probe() ?: return@launch
            val m = p.message ?: return@launch
            if (asleep) return@launch
            tracker.authFailed = false
            handleAcceptance(tracker.applyProbe(m, p.begin, p.end), m)
            client.openStream()
            note("the server accepts the private link again")
        }
    }

    /** What the detector says of itself now, by whichever route is fresh. */
    private fun detectorNow(now: Double): DetectorState? =
        if (serverCarFresh(now)) tracker.frame?.message?.state?.detector else if (demo) null else bluetooth.feed.currentDetector(now)

    private fun checkEquipmentTones(now: Double) {
        if (demo || !audio.armed || !settings.sound || now < mutedUntil) return
        // Live by either route: with the server gone and Bluetooth live there is nothing to warn about (1.6.0).
        val live = tracker.live(now) || bluetoothLive(now)
        if (live) { wasLiveAt = now; linkToneOutageDone = false }
        val last = wasLiveAt
        if (settings.linkLostTone && last != null && !live && !expectedStop.expected && !linkToneOutageDone && now - last >= settings.linkLostAfter) {
            playLinkWarning("link lost for ${Fmt.fixed(settings.linkLostAfter, 0)} s: playing the warning, silence no longer means anything")
        }
        // Opened in the car, and nothing has ever arrived: as silent as a quiet road, so it must be said.
        if (settings.linkLostTone && wasLiveAt == null && !live && !expectedStop.expected && !linkToneOutageDone && audio.routeIsCar &&
            now - listeningSince >= max(settings.linkLostAfter, 60.0)) {
            playLinkWarning("never connected since the app was opened: playing the warning, silence means nothing")
        }
        if (StatusBuilder.receiverQuiet(tracker, settings, now, bluetoothView(now)) && now - lastQuietTone >= settings.receiverToneRepeat) {
            lastQuietTone = now
            note("receiver hears nothing: playing the warning")
            audio.play(SoundKind.WARNING)
        }
    }

    private fun checkFaultNotices(now: Double) {
        if (!settings.faultNotices || demo) return
        val d = piState?.detector
        val input = FaultNotices.Input(d?.state, d?.reasons ?: emptyList(), receiverQuiet, expectedStop.expected)
        faultNotices.step(input, now)?.let { notices.postFault(it) }
    }

    /** Counts as done only if the sound really started; otherwise the next tick tries again. */
    private fun playLinkWarning(text: String) {
        val refused = audio.play(SoundKind.LINK_LOST)
        if (refused != null) {
            if (!linkWarningRefusalNoted) { linkWarningRefusalNoted = true; note("PROBLEM the link warning could not play: $refused") }
        } else {
            linkToneOutageDone = true
            linkWarningRefusalNoted = false
            note(text)
        }
    }

    /** After parking, stop listening so the phone can rest. Opening the app starts it all again. */
    private fun checkAutoSleep(now: Double) {
        if (settings.autoSleepMinutes <= 0 || demo) return
        val carLive = tracker.frame != null && tracker.carAge(now) <= LinkTracker.CAR_STALE && tracker.detectorActive ||
            bluetoothLive(now)
        if (carLive || visible || carShown) {
            noDataSince = null
            if (!audio.armed && (visible || carShown)) audio.arm()
            return
        }
        if (!audio.armed) return
        val since = noDataSince ?: now
        noDataSince = since
        if (now - since >= settings.autoSleepMinutes * 60.0) goToSleep("no car data for ${settings.autoSleepMinutes} min with the app closed")
    }

    private fun goToSleep(why: String) {
        asleep = true
        note("going to sleep: $why")
        stopListening(why)
        refresh()
    }

    /** Everything that costs battery ends, the regular tick too. Opening the app starts it again. */
    private fun stopListening(why: String) {
        listening = false
        main.removeCallbacks(tickRunnable)
        audio.cancelWaiting("sound is not armed")
        audio.disarm(why)
        location.stop()
        client.closeStream()
        saveHistory()
        LinkService.stop(context)
        bluetooth.stop()
    }

    /** Android refused the service that keeps the app listening with the screen off. */
    fun serviceFailed(e: Throwable) {
        serviceRunning = false
        note("PROBLEM listening in the background could not start: ${errorWords(e)}")
    }

    private fun updateLocationPower(now: Double) {
        val carLive = tracker.frame != null && tracker.carAge(now) <= LinkTracker.CAR_STALE || bluetoothLive(now)
        if (carLive) lastCarLiveAt = now
        location.setLowPower(!visible && !carLive && now - max(lastCarLiveAt, listeningSince) >= 120)
    }

    // Drive data

    private fun checkDriveEnded(now: Double) {
        if (!hasLink || demo) return
        val carLive = tracker.frame != null && tracker.carAge(now) <= LinkTracker.CAR_STALE || bluetoothLive(now)
        if (carLive) { carGoneSince = null; driveUploadDoneThisStop = false; return }
        if (tracker.frame == null || driveUploadDoneThisStop) return
        val since = carGoneSince ?: now
        carGoneSince = since
        if (now - since >= 180 && now >= driveRetryAt && !driveUpload.busy && hasNewDriveData) {
            driveUploadDoneThisStop = true
            sendDriveRecords()
        }
    }

    private val lastDriveUpload: Long get() = store.prefs.getLong("lastDriveUpload", 0L)

    private val hasNewDriveData: Boolean
        get() = !demo && (store.prefs.getBoolean(DRIVE_MORE, false) ||
            alerts.any { it.atMs > lastDriveUpload } || sightings.any { it.seenAtMs > lastDriveUpload })

    private fun sendDriveRecords() { uploadDriveData(automatic = true); uploadAppLog() }

    private fun sendLeftoverDriveRecords() {
        if (!hasLink || demo || !hasNewDriveData || driveUpload.busy) return
        val newest = listOfNotNull(alerts.firstOrNull()?.atMs, sightings.firstOrNull()?.seenAtMs).maxOrNull() ?: 0L
        if (System.currentTimeMillis() - newest >= 600_000) {
            note("sending the records of the last drive, which were not sent before")
            sendDriveRecords()
        }
    }

    /** Alerts, sightings and the location track since the last upload, as one JSON file on the server. */
    fun uploadDriveData(automatic: Boolean = false) {
        if (demo || !hasLink || driveUpload.busy) return
        val from = lastDriveUpload
        val now = System.currentTimeMillis()
        val since = linkSince
        // The phone's clock went back: a part that ends before it begins would send everything after it twice.
        if (now <= max(from, since)) { note("PROBLEM drive data not sent: the phone's clock is behind the last upload"); return }
        val (settings, alerts, sightings) = Triple(settings, alerts, sightings)
        val track = location.track.toList()
        driveUpload = ActionState(text = "Sending…", busy = true)
        session.launch {
            val part = withContext(Dispatchers.Default) { DriveData.part(version, from, now, since, settings, alerts, sightings, track) }
            val result = client.uploadLog(part.body)
            result.onSuccess { reply ->
                val name = nameFrom(reply)
                // The rest may be places only, which no alert asks for any more.
                store.prefs.edit().putLong("lastDriveUpload", part.untilMs).putBoolean(DRIVE_MORE, part.partial).apply()
                if (part.partial) driveUploadDoneThisStop = false
                val more = if (part.partial) ", more to come" else ""
                driveUpload = ActionState(text = "${if (automatic) "Sent automatically" else "Sent"} as $name$more", level = Level.OK)
                note("drive data sent as $name (${part.counts.alerts} alerts, ${part.counts.sightings} sightings, ${part.counts.places} places)$more")
                refreshServerLogs()
            }.onFailure {
                driveUpload = ActionState(text = "Could not send: ${errorWords(it)}. It stays on this phone and will be tried again.", level = Level.BAD)
                if (automatic) { driveUploadDoneThisStop = false; driveRetryAt = mono() + 120 }
            }
        }
    }

    private fun saveHistory() {
        if (demo) return
        historyDirty = false
        lastHistorySave = mono()
        store.save("alerts.json", ListSerializer(AlertRecord.serializer()), alerts)
    }

    /** [stored] hears, back on the main thread, whether the phone kept it. */
    private fun saveSightings(stored: ((Boolean) -> Unit)? = null) {
        if (demo) { stored?.invoke(true); return }
        store.save("sightings.json", ListSerializer(Sighting.serializer()), sightings) { ok -> if (stored != null) main.post { stored(ok) } }
    }

    /** The time the server in use was set: nothing recorded before it goes there. */
    private val linkSince: Long get() = store.prefs.getLong("linkSince", 0L)

    /** The same for notes, which also go to the paired Pi itself. */
    private val notesSince: Long get() = max(linkSince, store.prefs.getLong("pairSince", 0L))

    // What the screens show

    private fun refresh() {
        val now = mono()
        nowMs = System.currentTimeMillis() / 1000 * 1000
        val view = bluetoothView(now)
        headline = StatusBuilder.headline(tracker, now, engine.lastDelay, hasLink || demo, view, bluetoothSetUp = bluetooth.paired)
        chain = StatusBuilder.chain(tracker, now, hasLink || demo,
            StatusBuilder.quietLimit(view?.detector ?: tracker.frame?.message?.state?.detector, settings), view)
        val frame = tracker.frame
        val state = frame?.message?.state
        lastMessage = frame?.message
        val serverFresh = serverCarFresh(now)
        // Without the server, the Pi's own state over Bluetooth: from 1.6.0 Pis all of it, from
        // older ones the detector and channels on top of the server's last report.
        // Bluetooth first while its data is fresh: it comes straight from the Pi (1.8.0).
        val overBluetooth = LinkTracker.bluetoothFirst(bluetoothLive(now), bluetooth.feed.dataAge(now), serverFresh)
        piState = if (serverFresh) state else if (!demo && bluetooth.feed.heard(now)) bluetooth.feed.piState(state, now) else null
        route = when {
            demo -> DataRoute.DEMO
            overBluetooth || view != null -> DataRoute.BLUETOOTH
            serverFresh && tracker.sinceRx(now) <= LinkTracker.LINK_LOST -> DataRoute.SERVER
            else -> DataRoute.NONE
        }
        val carFresh = frame != null && tracker.clockReady(now) && tracker.carAge(now) <= LinkTracker.CAR_STALE &&
            tracker.sinceRx(now) <= LinkTracker.LINK_LOST
        val bars = carFresh && tracker.detectorActive
        showBars = bars || overBluetooth
        var rows = emptyList<MeterRow>()
        if (bars && !overBluetooth && state != null) {
            val elapsed = tracker.elapsed(frame, now)
            rows = Meters.pick(state.channels.map {
                // Ages in half seconds: the screen shows whole seconds, and finer steps only redraw.
                val age = floor((it.age + elapsed) * 2) / 2
                MeterRow(it.ch, it.freqMHz, it.strength, age, it.hits60, it.approxTime ?: false,
                    frequent = it.activity == "active" && age < 15, rising = (it.rising ?: false) && age < 20, call = it.call ?: false,
                    standby = it.standby ?: false, radios = it.radios ?: 0, trend = it.trend, since = it.sinceS,
                    pulseAge = it.pulseAge?.let { p -> floor((p + elapsed) * 2) / 2 },
                    closeAge = it.closeAge?.let { p -> floor((p + elapsed) * 2) / 2 })
            })
        } else if (overBluetooth) {
            rows = Meters.pick((bluetooth.feed.piState(state, now)?.channels ?: emptyList()).map {
                val age = floor(it.age * 2) / 2
                MeterRow(it.ch, it.freqMHz, it.strength, age, it.hits60, it.approxTime ?: false,
                    frequent = it.activity == "active" && age < 15, rising = (it.rising ?: false) && age < 20, call = it.call ?: false,
                    standby = it.standby ?: false, radios = it.radios ?: 0, trend = it.trend, since = it.sinceS,
                    pulseAge = it.pulseAge?.let { p -> floor(p * 2) / 2 },
                    closeAge = it.closeAge?.let { p -> floor(p * 2) / 2 })
            })
        }
        rows = Meters.holdBeep(rows, alerts.firstOrNull { it.sound == SoundKind.URGENT || it.sound == SoundKind.CHIME },
            System.currentTimeMillis())
        // Idle radios (1.11.0), only if the operator chose a sound for them. Checked at this step: a pip, not an alert.
        // Aircraft channels follow the aircraft sound switch, as matches do, and a chime, urgent beep or call tone in
        // the last second keeps the pip back: it must never blur a sound that means more.
        val heard = if (settings.aircraftSound) rows else rows.filter { !it.air }
        val alertJustNow = alerts.take(3).any { it.sound != null && System.currentTimeMillis() - it.atMs < 1000 }
        val standbyMode = StandbySound.effective(settings.standbySound, carStateNow?.software)
        val pip = standbyTicker.sound(heard, standbyMode, now)
        if (pip != null && settings.sound && now >= mutedUntil && !alertJustNow) {
            audio.play(pip)?.let { note("standby pip not played: $it") }
        }
        extraMeters = rows.drop(3)
        meters = rows.take(3)
        receiverQuiet = StatusBuilder.receiverQuiet(tracker, settings, now, view)
        settlePushoverWanted()
        settleRecordingWanted()
        bluetooth.settleWanted()
        mutedSeconds = if (now < mutedUntil) ceil(mutedUntil - now).toInt() else 0
        val problem = if (!settings.sound) "sound is switched off" else audio.problem
        soundOK = problem == null
        soundLine = when {
            problem != null -> "No sound: $problem"
            engine.lastSilenceReason.isNotEmpty() -> "Sound ready. Last match was silent: ${engine.lastSilenceReason}"
            else -> "Sound ready, output ${audio.routeName}"
        }
        if (reconnecting && (now >= reconnectUntil || headline.level == Level.OK || headline.level == Level.WARN)) reconnecting = false
        if (wantsDetails) { logLines = log.recent; refreshDiagnostics(now, state) }
        val line = widgetLine()
        if (line != lastWidgetLine) { lastWidgetLine = line; MarkWidget.refresh(context, line) }
        carChanged?.invoke()
    }

    private fun refreshDiagnostics(now: Double, state: PiState?) {
        fun s(v: Double) = if (v.isFinite()) "${Fmt.fixed(v, 1)} s" else "-"
        diagnostics = listOf(
            "App version" to version,
            "Server" to linkHost.ifEmpty { "not set" },
            "Connections opened" to "${client.streamOpens}",
            "Messages received" to "$messages",
            "Last message" to s(tracker.sinceRx(now)),
            "Car data age" to s(tracker.carAge(now)),
            "Timing sample" to (tracker.clock?.let { s(now - it.at) } ?: "none"),
            "Burst delay" to (engine.lastDelay?.let { s(it) } ?: "-"),
            "Sound armed" to if (audio.armed) "yes" else "no",
            "Battery" to batteryText,
            "Audio output" to audio.routeName,
            "Other audio playing" to if (audio.otherAudioPlaying) "yes" else "no",
            "Sounds played" to "${audio.soundsPlayed}",
            "Standby pips played" to "$standbyPips",
            "Sound for radios on standby" to settings.standbySound.title,
            "Last sound peak" to (audio.lastPeakDB?.let { "${Fmt.fixed(it, 1)} dBFS" } ?: "-"),
            "Times Android stopped the app" to "$suspensions",
            "Last silence reason" to engine.lastSilenceReason.ifEmpty { "-" },
            "Settings" to configStatus,
            "Own rule changes" to if (settings.overrides.isEmpty()) "none" else settings.overrides.sorted().joinToString(", "),
            "Location" to location.statusText,
            "Places recorded" to "${location.track.size}",
            "Session folder (clock may be wrong)" to (state?.session ?: "-"),
            "Background service" to if (serviceRunning) "running" else "stopped",
            "Battery optimisation" to if (ignoringBatteryOptimisation) "off for Slot17" else "on (Android may pause Slot17)",
        )
    }

    val ignoringBatteryOptimisation: Boolean
        get() = (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(context.packageName)

    /** The server has fresh data from the Pi. */
    private fun serverCarFresh(now: Double): Boolean = tracker.frame != null && tracker.carAge(now) <= LinkTracker.CAR_STALE

    /** The limit for "receiver hears nothing" is the one the texts name. */
    val usualQuietLimit: Boolean get() = StatusBuilder.usualQuietLimit(carStateNow?.detector, settings)

    /** Live over Bluetooth. Not in the demo, which shows nothing real. */
    private fun bluetoothLive(now: Double): Boolean = !demo && bluetooth.feed.live(now)

    /** Bluetooth's word on the car, for the lights and the line: only when the server has nothing fresh from it. */
    private fun bluetoothView(now: Double): BluetoothView? {
        if (demo || serverCarFresh(now) || !bluetooth.feed.heard(now)) return null
        return bluetooth.feed.currentDetector(now)?.let { BluetoothView(it) }
    }

    /** The newest state there is, whichever route brought it, however old: [carStateAge] says how old. */
    val carStateNow: PiState? get() = piState ?: lastMessage?.state

    val carStateAge: Double?
        get() {
            val now = mono()
            if (serverCarFresh(now)) return tracker.carAge(now)
            piState?.let { return it.snapshotAge }
            return if (tracker.frame == null) null else tracker.carAge(now)
        }

    /** The detector runs, by whichever route says so freshly. */
    private val detectorActiveNow: Boolean
        get() {
            val now = mono()
            return if (serverCarFresh(now)) tracker.detectorActive else bluetoothLive(now)
        }

    /**
     * Why this action cannot be used right now, in words, or null if it can. Only a sighting needs the detector
     * running; power off, the Pi log and the check work on a Pi whose detector stopped (1.6.0).
     */
    fun unavailable(feature: String): String? {
        if (demo) return Demo.UNAVAILABLE
        val state = piState ?: return "The Pi is not sending data"
        if (feature == "mark" && !detectorActiveNow) return "The detector is not running, so there is no session to save it in"
        if (feature !in (state.features ?: emptyList())) return "The Pi needs the newer publisher for this"
        if (!serverCarFresh(mono()) && !bluetooth.canSendOps) return "Only over the server, or over Bluetooth from Pi software 1.6.0"
        return null
    }

    val phoneRoundTripMS: Double? get() = tracker.lastRoundTrip?.let { it * 1000 }

    // The ongoing notice (iPhone: the Live Activity) and the widget

    fun liveNotice(): LiveNotice {
        val top = meters.firstOrNull()?.takeIf { showBars }
        val lastSound = alerts.firstOrNull { it.sound == SoundKind.URGENT || it.sound == SoundKind.CHIME }
        val state = show(headline.title)
        // "Show details" off: only whether Slot17 listens. It still follows the state, so no old reading stays behind.
        if (!settings.liveActivity && !demo) return LiveNotice(when {
            live -> tr("Slot17 is listening")
            headline.title == "Connection lost" || headline.title == "No data from the car" -> tr("Slot17 lost the Pi")
            else -> state
        }, "", mutedSeconds > 0, headline.level == Level.BAD, details = false)
        val title = when {
            demo -> tr("Slot17 demo: sample signals")
            top != null -> listOfNotNull("L${top.ch}", levelWord(top, settings, style), decibel(top.strength)).joinToString(" · ")
            else -> state
        }
        val parts = mutableListOf<String>()
        if (top != null) {
            if (top.air) parts.add(tr("Aircraft channel"))
            // A radio switched on and not talking: how many, and for how long.
            if (top.standby) parts.add(idleText(top))
            if (top.standby && top.trend == "rising") parts.add(tr("Getting stronger"))
            parts.add(state)
        }
        if (receiverQuiet) parts.add(tr("Very little signal"))
        if (lastSound != null) parts.add(soundWord(lastSound.sound) + " · L${lastSound.channel} · " + ago((System.currentTimeMillis() - lastSound.atMs) / 1000.0))
        if (parts.isEmpty()) parts.add(show(headline.detail))
        val important = (lastSound != null && lastSound.id != lastAlertIdShown) || receiverQuiet || headline.level == Level.BAD ||
            (top?.standby == false && Meters.isStrong(top.strength, settings))
        return LiveNotice(title, parts.joinToString(" · "), mutedSeconds > 0, important)
    }

    private fun updateNotice(now: Double) {
        if (!serviceRunning) return
        val n = liveNotice()
        val last = lastNotice
        if (n.copy(important = false) == last?.copy(important = false)) return
        // The mute button, a new language and a permission (then there is no last one) show at once.
        if (last != null && n.muted == last.muted && !n.important && now - lastNoticeAt < style.tileGap) return
        lastNotice = n
        lastNoticeAt = now
        lastAlertIdShown = alerts.firstOrNull { it.sound != null }?.id
        context.getSystemService(android.app.NotificationManager::class.java)
            .notify(Notices.LIVE_ID, LiveNotification.build(context, n))
    }

    fun widgetLine(): String {
        val last = sightings.firstOrNull { !it.isRecordingRequest } ?: return show(headline.title)
        return "${show(last.label.title)} · ${clock(last.seenAtMs)} · ${show(last.statusText)}"
    }

    // Sound controls

    fun test(kind: SoundKind) {
        if (!audio.armed) audio.arm()
        note("sound test: ${kind.name.lowercase()}")
        soundTestOK = true
        soundTest = "Testing…"
        audio.play(kind, test = true)?.let {
            note("PROBLEM sound test refused: $it")
            soundTestOK = false
            soundTest = "Test not played: $it."
        }
    }

    fun toggleMute() = setMuted(mono() >= mutedUntil)

    fun setMuted(on: Boolean) {
        val now = mono()
        mutedUntil = if (on) now + 30 else Double.NEGATIVE_INFINITY
        if (on) audio.cancelWaiting("muted by the speaker button")
        engine.clearWaiting()
        refresh()
        updateNotice(now)
    }

    private fun applyAudioSettings() {
        audio.volume = settings.volume.toFloat()
        audio.style = settings.beepStyle
    }

    // Sightings

    /** False when it is the same tap again, counted once. */
    fun mark(label: Sighting.Label, text: String = "", secondsAgo: Double = 0.0, recording: Boolean = false, stored: ((Boolean) -> Unit)? = null): Boolean {
        val seenAt = System.currentTimeMillis() - (secondsAgo * 1000).toLong()
        if (!recording && Sighting.isRepeat(label, seenAt, sightings)) {
            note("sighting: ${label.wire} again within ${Sighting.REPEAT_WINDOW_S.toInt()} s, counted once")
            return false
        }
        val s = Sighting(if (demo) Demo.MARK + Sighting.newId() else Sighting.newId(), label, text, seenAt, Sighting.Phase.SENDING, "", recording,
            if (settings.recordLocation && !demo && secondsAgo < 30) location.place else null)
        sightings = (listOf(s) + sightings).take(500)
        saveSightings(stored)
        recomputeSummary()
        note("sighting: ${label.wire}${if (recording) " (recording request)" else ""}${if (s.place != null) ", place saved" else ""}")
        send(s)
        refresh()
        return true
    }

    /** A spoken reply in Android Auto: "police", "nothing"... The reply's own words are not logged. */
    fun carReply(text: String, done: () -> Unit = {}) {
        val label = CarMessages.label(text)
        note("android auto reply: ${label?.wire ?: "not understood"}")
        fun answer(words: String) { car.answered(words); done() }
        if (demo) answer(tr("demo, nothing saved"))
        else if (label == null) answer(show(CarMessages.answer(null)))
        else if (!mark(label, "android auto") { kept -> answer(if (kept) tr("Marked: {label}", "label" to show(label.title)) else show("Not saved")) })
            answer(tr("Already noted a moment ago"))
    }

    fun carRead() = car.clear()

    /** A notice, widget or tile button: a normal sighting plus a short sound, because the driver is not looking.
     * Android may end the app right after such a tap, so [done] comes once the phone has kept the note, with the words
     * for the button. */
    fun markFromWidget(label: Sighting.Label, tappedAtMs: Long, done: (String) -> Unit = {}) {
        val added = mark(label, "widget", max(0.0, (System.currentTimeMillis() - tappedAtMs) / 1000.0)) { kept ->
            if (kept) audio.play(SoundKind.MARKED)?.let { note("sound for the widget mark not played: $it") }
            else note("PROBLEM the note could not be saved on this phone")
            if (listening && !asleep) updateNotice(mono())
            done(if (!kept) show("Not saved") else if (demo) tr("demo, nothing saved") else tr("Saved"))
        }
        if (!added) done(tr("Already noted a moment ago"))
    }

    private fun Sighting.keptHere() = copy(phase = Sighting.Phase.FAILED, detail = "Not sent: the private link changed")

    private fun send(s: Sighting) {
        if (demo) { update(s.id) { it.copy(phase = Sighting.Phase.SAVED, detail = Demo.NOTE) }; return }
        // Seen before this link was set or the paired Pi was replaced, also when it is added or tried again only now: it stays on this phone.
        if (s.seenAtMs <= notesSince) { update(s.id) { it.keptHere() }; return }
        // Without the place: that stays on the phone, and goes to the person's own server with the drive's data.
        val json = buildJsonObject {
            put("kind", "mark"); put("id", s.id); put("label", s.label.wire); put("note", s.note.take(500))
            put("age_s", max(0.0, (System.currentTimeMillis() - s.seenAtMs) / 1000.0)); put("phone_utc", s.seenAtMs / 1000.0)
        }
        // Over Bluetooth first (1.6.0): the Pi answers in its next state; the server is the fallback.
        if (sendOverBluetooth(json)) {
            update(s.id) { if (it.phase == Sighting.Phase.SENDING) it.copy(phase = Sighting.Phase.WAITING_FOR_PI, detail = "Sent over Bluetooth") else it }
            return
        }
        if (!hasLink) return
        session.launch {
            client.send("api/op", json).onSuccess {
                update(s.id) { if (it.phase == Sighting.Phase.SENDING) it.copy(phase = Sighting.Phase.WAITING_FOR_PI, detail = "Waiting for the Pi") else it }
            }.onFailure {
                // Anything but a refusal stays queued; resendPending tries again.
                if (ServerClient.status(it) == 400) update(s.id) { x -> x.copy(phase = Sighting.Phase.FAILED, detail = "The server refused it") }
            }
        }
    }

    /** Keeps trying until the Pi has answered. Repeats are harmless: both ends ignore a known id. */
    private fun resendPending(now: Double) {
        if (now - lastResend < 5 || demo || !(hasLink || bluetooth.canSendOps)) return
        lastResend = now
        // Listed by either route: the server's queue, or the Pi's answers over Bluetooth.
        val listed = (tracker.frame?.message?.ops?.map { it.id } ?: emptyList()).toSet() + bluetooth.feed.answers.map { it.id }
        sightings.filter { it.needsSending && (it.phase == Sighting.Phase.SENDING || it.id !in listed) && !pending.waitsForBluetooth(it.id) }
            .take(50).forEach(::send)
    }

    private fun update(id: String, change: (Sighting) -> Sighting) {
        val i = sightings.indexOfFirst { it.id == id }
        if (i < 0) return
        val changed = change(sightings[i])
        if (changed == sightings[i]) return
        sightings = sightings.toMutableList().also { it[i] = changed }
        saveSightings()
        refresh()
    }

    /** Undo of [deleteSighting]. */
    fun restoreSighting(s: Sighting) {
        if (sightings.any { it.id == s.id } || Demo.isDemo(s) != demo) return
        sightings = (sightings + s).sortedByDescending { it.seenAtMs }.take(500)
        saveSightings()
        recomputeSummary()
    }

    fun deleteSighting(id: String) {
        sightings = sightings.filter { it.id != id }
        saveSightings()
        recomputeSummary()
    }

    // Operations

    private fun applyOps(ops: List<OpStatus>, command: CommandStatus?, serverMono: Double = 0.0) {
        /** The Pi has given a log to its Bluetooth link: that it arrived is only sure once it is stored here. */
        fun fileComing(op: OpStatus) = op.kind == "logs" && op.state == "done" && op.detail.startsWith("Sent over Bluetooth")
        for (op in ops) if (fileComing(op)) pending.fileComing(op.id, mono()) else heard(op.id, final = op.state in FINAL)
        // "Waiting" about a request the app gave up on would hold its button for good; its end is still worth showing.
        fun counts(op: OpStatus, a: ActionState) = op.id == a.id && (a.busy || op.state in FINAL)
        for (op in ops) when (op.kind) {
            "mark" -> update(op.id) { it.apply(op.state, op.detail) }
            "poweroff" -> if (counts(op, powerOff)) powerOff = actionState(op, "Waiting for the Pi…", "Powering off")
            "notify" -> if (counts(op, pushoverAction)) pushoverAction = actionState(op, "Waiting for the Pi…",
                op.detail.ifEmpty { "Saved on the Pi" })
            "recording" -> if (counts(op, recordingAction)) recordingAction = actionState(op, "Waiting for the Pi…",
                op.detail.ifEmpty { "Saved on the Pi" })
            "bluetooth" -> bluetooth.apply(op)
            "support" -> support.apply(op)
            "doctor" -> if (counts(op, doctorAction)) doctorAction = actionState(op, "The Pi is checking itself…",
                op.detail.ifEmpty { "Checked" })
            // Bluetooth repeats an answer in every state for a few minutes: only one that changes something counts.
            "logs" -> if (!fileComing(op) && counts(op, piLogs) && (piLogs.busy || op.state == "failed" || piLogs.text == PendingCommands.NO_CONFIRMATION)) {
                if (piLogs.busy && op.state == "done") refreshServerLogs()
                piLogs = actionState(op, "Waiting for the Pi…", op.detail.ifEmpty { "Saved on the server" })
            }
            // Over Bluetooth (1.6.0); through the server a stop is a command, handled below.
            "stop" -> if (counts(op, stopAction)) stopAction = actionState(op, "The Pi has it. It should stop within seconds.",
                "Stopped. It starts again when the Pi next powers up.")
        }
        // The server names the last stop for good: the end of one before this request says nothing about it.
        val before = command != null && command.state in FINAL && stopBefore != null && command.age != null &&
            abs(serverMono - command.age!! - stopBefore!!) < 1
        val command = if (before) null else command
        if (command != null) heard("stop", final = command.state in FINAL)
        val late = stopAction.text == PendingCommands.NO_CONFIRMATION && command?.state in FINAL
        if (stopAction.id == "stop" && stopAction.busy && tracker.detectorState == "stopped") {
            heard("stop", final = true)
            stopAction = ActionState("stop", "Stopped. It starts again when the Pi next powers up.", Level.OK)
        } else if (command != null && stopAction.id == "stop" && (stopAction.busy || late)) {
            when (command.state) {
                "pending" -> stopAction = ActionState("stop", "Waiting for the Pi to collect it…", Level.IDLE, true)
                "sent" -> stopAction = ActionState("stop", "The Pi has it. It should stop within seconds.", Level.OK, true)
                "done" -> stopAction = ActionState("stop", "Stopped. It starts again when the Pi next powers up.", Level.OK)
                "expired" -> stopAction = ActionState("stop", "The Pi did not collect it in time, so it was cancelled.", Level.BAD)
            }
        }
    }

    private fun actionState(op: OpStatus, waiting: String, done: String): ActionState = when (op.state) {
        "done" -> ActionState(op.id, done, Level.OK)
        "failed", "expired" -> ActionState(op.id, op.detail.ifEmpty { "It did not work" }, Level.BAD)
        else -> ActionState(op.id, waiting, Level.IDLE, true)
    }

    private fun sendOp(kind: String, fields: JsonObject = JsonObject(emptyMap()), apply: (ActionState) -> Unit) {
        if (demo) { apply(ActionState(text = Demo.UNAVAILABLE, level = Level.BAD)); return }
        val id = Sighting.newId()
        apply(ActionState(id, "Sending…", Level.IDLE, true))
        val json = JsonObject(fields + mapOf("kind" to JsonPrimitive(kind), "id" to JsonPrimitive(id)))
        if (sendOverBluetooth(json, apply)) {
            apply(ActionState(id, "Sent over Bluetooth…", Level.IDLE, true))
            return
        }
        waitFor(id, overBluetooth = false, json, apply)
        session.launch {
            client.send("api/op", json).onFailure {
                if (!pending.waits(id)) return@onFailure              // the demo or another link came in between
                heard(id, final = true)
                apply(ActionState(id, "Could not reach the server: ${errorWords(it)}", Level.BAD))
            }
        }
    }

    private class Request(val json: JsonObject?, val apply: ((ActionState) -> Unit)?)

    /** Starts the time an answer may take. [json] is what goes through the server when Bluetooth brings none. */
    private fun waitFor(id: String, overBluetooth: Boolean, json: JsonObject? = null, apply: ((ActionState) -> Unit)? = null) {
        requests[id] = Request(json, apply)
        val kind = json?.get("kind")?.jsonPrimitive?.content
        pending.sent(id, overBluetooth, mono(), long = kind == "support", limit = PendingCommands.limit(kind))
    }

    private fun heard(id: String, final: Boolean) {
        pending.heard(id, final)
        if (!pending.waits(id)) requests.remove(id)
    }

    /**
     * Straight to the Pi when Bluetooth can carry it: no server, no internet needed (1.6.0). The Bluetooth
     * switch has its own way (control frames), and its key only ever comes through the server.
     */
    private fun sendOverBluetooth(json: JsonObject, apply: ((ActionState) -> Unit)? = null): Boolean {
        val kind = json["kind"]?.jsonPrimitive?.content ?: return false
        val id = json["id"]?.jsonPrimitive?.content ?: return false
        if (demo || kind !in BLUETOOTH_OP_KINDS || !bluetooth.send(json)) return false
        waitFor(id, overBluetooth = true, json, apply)
        note("sent over Bluetooth: $kind")
        return true
    }

    /** The Pi's answers in its newest state over Bluetooth: applied like the server's. */
    private fun bluetoothAnswers(ops: List<OpStatus>) = applyOps(ops, null)

    /** How long ago a note was seen, now: with the age of the first try the Pi would record 8 s too late. */
    internal fun resentNow(json: JsonObject): JsonObject {
        val seen = json["phone_utc"]?.jsonPrimitive?.doubleOrNull ?: return json
        return JsonObject(json + ("age_s" to JsonPrimitive(max(0.0, System.currentTimeMillis() / 1000.0 - seen))))
    }

    /**
     * No word over Bluetooth in time: the same operation through the server too, when there is one; the Pi
     * carries an id out once, whichever route brings it. A Pi log asked for over Bluetooth then goes to the server.
     * And no word at all: the button works again, and says that nothing is certain.
     */
    private fun checkPending(now: Double) {
        for (step in pending.due(now)) {
            val request = requests[step.id] ?: continue
            when (step) {
                is PendingCommands.Step.FallBack -> {
                    val json = request.json?.let { resentNow(JsonObject(it - "to")) } ?: continue
                    if (!hasLink) continue
                    val kind = json["kind"]?.jsonPrimitive?.content
                    note("no answer over Bluetooth for $kind: sending it through the server as well")
                    if (kind == "stop") {
                        heard(step.id, final = true)
                        stopAction = ActionState("stop", "No answer over Bluetooth: sent through the server", Level.IDLE, true)
                        stopThroughServer()
                    } else {
                        pending.resent(step.id, now)
                        session.launch { client.send("api/op", json) }
                    }
                }
                is PendingCommands.Step.GiveUp -> {
                    requests.remove(step.id)
                    // A note is sent again by itself; every button says that the Pi never answered.
                    val apply = request.apply ?: continue
                    note("no answer to ${request.json?.get("kind")?.jsonPrimitive?.content ?: step.id}")
                    apply(ActionState(step.id, PendingCommands.NO_CONFIRMATION, Level.BAD))
                }
            }
        }
    }

    fun requestPowerOff() {
        if (demo) return
        expectedStop.asked(mono())
        note("power off requested")
        sendOp("poweroff") { powerOff = it }
    }

    fun setPushover(on: Boolean) {
        if (pushoverUnavailable != null) return
        pushoverWanted = on
        note("Pushover messages ${if (on) "on" else "off"} requested")
        sendOp("notify", JsonObject(mapOf("pushover" to JsonPrimitive(on)))) { pushoverAction = it }
    }

    val pushoverOnCar: NotifySwitch? get() = carStateNow?.notify
    val pushoverShown: Boolean get() = pushoverWanted ?: pushoverOnCar?.pushover ?: true

    val pushoverUnavailable: String?
        get() {
            if (demo) return Demo.UNAVAILABLE
            if (!hasLink && !bluetooth.canSendOps) return "Add the private link first, or connect over Bluetooth"
            val state = carStateNow ?: return "The Pi has not reported yet"
            if ("notify" !in (state.features ?: emptyList())) return "The Pi needs software 1.2.9 or later for this"
            if (state.notify?.configured == false) return "Pushover is not set up on the Pi"
            return null
        }

    private fun settlePushoverWanted() {
        val wanted = pushoverWanted ?: return
        if (pushoverAction.busy) return
        if (pushoverOnCar?.pushover == wanted || pushoverAction.level == Level.BAD) pushoverWanted = null
    }

    /** Whether the Pi saves recordings (1.14.0 and later), as it says itself; null when it has no such switch. */
    val recordingOnPi: Boolean? get() = carStateNow?.recording?.on
    /** The switch as shown: the request on its way, else the Pi's report. */
    val recordingShown: Boolean get() = recordingWanted ?: recordingOnPi ?: false
    /** Only when the Pi says so: one without the switch always records. */
    val recordingIsOff: Boolean get() = recordingOnPi == false

    /** Like the Pushover switch it waits on the server for the next drive, a day at most. */
    fun setRecording(on: Boolean) {
        if (recordingUnavailable != null) return
        recordingWanted = on
        note("recording ${if (on) "on" else "off"} requested")
        sendOp("recording", JsonObject(mapOf("on" to JsonPrimitive(on)))) { recordingAction = it }
    }

    val recordingUnavailable: String?
        get() {
            if (demo) return Demo.UNAVAILABLE
            if (!hasLink && !bluetooth.canSendOps) return "Add the private link first, or connect over Bluetooth"
            val state = carStateNow ?: return "The Pi has not reported yet"
            return if (state.recording == null) "Recording needs newer software on the Pi, and on your own server if you use one" else null
        }

    private fun settleRecordingWanted() {
        val wanted = recordingWanted ?: return
        if (recordingAction.busy) return
        if (recordingOnPi == wanted || recordingAction.level == Level.BAD) recordingWanted = null
    }

    /** The Pi screen's setup check: this phone's side, then the Pi's own. */
    val setupRows: List<CheckRow> get() = SetupCheck.phone(hasLink || demo, chain, notices.allowed, ignoringBatteryOptimisation, settings.sound,
        bluetooth = bluetooth.paired)
    val carRows: List<CheckRow> get() = SetupCheck.car(piState?.doctor)

    fun requestDoctor() { note("setup check requested"); sendOp("doctor") { doctorAction = it } }

    /** Over Bluetooth the log comes straight to this phone (1.6.0) and shows under Logs; otherwise it goes to the server. */
    fun requestPiLogs() {
        note("Pi log requested")
        val fields = if (bluetooth.canReceiveFiles) JsonObject(mapOf("to" to JsonPrimitive("phone"))) else JsonObject(emptyMap())
        sendOp("logs", fields) { piLogs = it }
    }

    fun requestStop() {
        if (demo) return
        expectedStop.asked(mono())
        note("detector stop requested")
        val id = Sighting.newId()
        if (sendOverBluetooth(buildJsonObject { put("kind", "stop"); put("id", id); put("note", "from the Android app, over Bluetooth") }, { stopAction = it })) {
            stopAction = ActionState(id, "Sent over Bluetooth…", Level.IDLE, true)
            return
        }
        stopAction = ActionState("stop", "Sending…", Level.IDLE, true)
        stopThroughServer()
    }

    /** When the last stop the server knew of was asked, by its own clock, if it had ended before the newest request. */
    private var stopBefore: Double? = null
    private var stopAttempt = 0

    private fun stopThroughServer() {
        stopBefore = tracker.frame?.message?.command?.takeIf { it.state in FINAL }?.age?.let { tracker.frame!!.message.serverMono - it }
        val attempt = ++stopAttempt
        waitFor("stop", overBluetooth = false) { stopAction = it }
        session.launch {
            client.send("api/command", buildJsonObject { put("action", "stop"); put("note", "from the Android app") }).onFailure {
                if (attempt != stopAttempt || !pending.waits("stop")) return@onFailure
                heard("stop", final = true)
                stopAction = ActionState("stop", "Could not reach the server: ${errorWords(it)}", Level.BAD)
            }
        }
    }

    // Updates

    val release: ReleaseInfo? get() = lastMessage?.release
    /** Google Play updates its own build; that one may not do it itself. */
    val appUpdate: String? get() = if (BuildConfig.FROM_PLAY) null else Updates.newer(release?.android, version)
    val piUpdate: String? get() = Updates.newer(release?.software, carStateNow?.software)

    /** Settings > About: download the newer APK and let Android install it over this one. */
    fun installUpdate() {
        if (BuildConfig.FROM_PLAY) return
        val tag = release?.tag ?: return
        if (!updater.allowed) {
            updateState = "Allow Slot17 to install apps, then tap again"
            updater.askPermission()
            return
        }
        updateState = "Downloading..."
        scope.launch {
            runCatching { updater.install(tag) { pct -> scope.launch { updateState = "Downloading... $pct %" } } }
                .onSuccess { note("app update: $tag handed to Android's installer") }
                .onFailure { updateState = "Not downloaded: ${errorWords(it)}"; note("app update failed: ${errorWords(it)}") }
        }
    }

    private fun announceUpdates() {
        if (demo || notices.permission != "Allowed") return
        val text = Updates.announcement(appUpdate, piUpdate) ?: return
        if (store.prefs.getString("announcedUpdate", null) == text) return
        store.prefs.edit().putString("announcedUpdate", text).apply()
        note("update available: $text")
        notices.postUpdate(text)
    }

    // Logs

    fun uploadAppLog() {
        if (demo || !hasLink) return
        logUpload = ActionState(text = "Sending…", busy = true)
        note("sending this log to the server")
        refreshDiagnostics(mono(), tracker.frame?.message?.state)
        val header = diagnostics.joinToString("\n") { "${it.first}: ${it.second}" } + "\n\n"
        val since = linkSince
        session.launch {
            val body = withContext(Dispatchers.IO) { header.encodeToByteArray() + log.tail(900_000, since) }
            val result = client.uploadLog(body)
            result.onSuccess {
                val name = nameFrom(it)
                logUpload = ActionState(text = "Saved as $name", level = Level.OK)
                note("log saved on the server as $name")
                refreshServerLogs()
            }.onFailure { logUpload = ActionState(text = "Could not send: ${errorWords(it)}", level = Level.BAD) }
        }
    }

    /**
     * This phone's log and, only when asked, the last day's drive data with places, as (name in a package, bytes), for a
     * support package: to the server, or straight to the Slot17 team's inbox (1.12). Nothing from before [since].
     */
    private suspend fun supportPhoneData(phoneLog: Boolean, places: Boolean, since: Long = 0): List<Pair<String, ByteArray>> {
        refreshDiagnostics(mono(), tracker.frame?.message?.state)
        val header = diagnostics.joinToString("\n") { "${it.first}: ${it.second}" } + "\n\n"
        val alerts = Demo.alerts(alerts)
        val sightings = Demo.notes(sightings)
        val settings = settings
        val places17 = location.track.toList()
        return withContext(Dispatchers.IO) {
        val files = mutableListOf<Pair<String, ByteArray>>()
        if (phoneLog) files.add("app-log.txt" to header.encodeToByteArray() + log.tail(900_000, since))
        if (places) {
            val until = System.currentTimeMillis()
            val from = max(until - 86_400_000L, since)
            var track = places17.filter { it.atMs > from }.sortedBy { it.atMs }
            val recent = alerts.filter { it.atMs > from }.sortedBy { it.atMs }.takeLast(2000)
            val marks = sightings.filter { it.seenAtMs > from }
            var body = DriveData.encode(version, from, until, settings, recent, marks, track)
            while (body.size > 950_000 && track.size > 10) {           // the newest places, when a day is too much
                track = track.takeLast(track.size / 2)
                body = DriveData.encode(version, from, until, settings, recent, marks, track)
            }
            files.add("drive-data-with-places.json" to body)
        }
        files
        }
    }

    /** Before a support package to the server: this phone's files go to the server, which adds the newest of each. */
    private fun supportPhoneFiles(phoneLog: Boolean, places: Boolean, then: (arrived: Boolean) -> Unit) {
        session.launch {
            var arrived = true
            for ((name, body) in supportPhoneData(phoneLog, places, linkSince)) {
                val what = if (name == "app-log.txt") "this phone's log" else "the drive data"
                client.uploadLog(body).onFailure { arrived = false; note("support package: $what did not reach the server: ${errorWords(it)}") }
            }
            then(arrived)
        }
    }

    /** A Pi log that came over Bluetooth (1.6.0), kept on this phone. */
    data class PhoneLog(val name: String, val file: java.io.File, val size: Long, val atMs: Long)

    private val piLogFolder: java.io.File get() = java.io.File(context.filesDir, "pi-logs")

    fun loadPhonePiLogs() {
        phonePiLogs = (piLogFolder.listFiles { f -> f.name.endsWith(".log") } ?: emptyArray())
            .map { PhoneLog(it.name, it, it.length(), it.lastModified()) }.sortedByDescending { it.atMs }
    }

    /** The Pi's log, straight over Bluetooth: saved on this phone, the newest ten kept. */
    private fun bluetoothFile(data: ByteArray) {
        val file = runCatching { ProtocolJson.decodeFromString(BluetoothFile.serializer(), data.toString(Charsets.UTF_8)) }.getOrNull()
        if (file == null || file.kind != "pi-log") {
            note("PROBLEM a file over Bluetooth could not be read")
            return
        }
        // One that comes late, for a request before this one, is kept all the same but ends nothing.
        val mine = file.op == piLogs.id
        if (mine) heard(file.op, final = true)
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.UK).format(java.util.Date())
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    piLogFolder.mkdirs()
                    val target = generateSequence(1) { it + 1 }.map { java.io.File(piLogFolder, "pi-$stamp${if (it > 1) "-$it" else ""}-bluetooth.log") }.first { !it.exists() }
                    val tmp = java.io.File(piLogFolder, target.name + ".tmp")
                    tmp.writeText(file.text)
                    check(tmp.renameTo(target))
                }
            }
            if (mine && file.op == piLogs.id) {
                piLogs = if (saved.isSuccess) ActionState(piLogs.id, "Received over Bluetooth: see Logs", Level.OK) else ActionState(piLogs.id, "Not saved", Level.BAD)
            }
            saved.onFailure { note("PROBLEM the Pi log from Bluetooth could not be saved: ${errorWords(it)}"); return@launch }
            loadPhonePiLogs()
            phonePiLogs.drop(PHONE_PI_LOGS_KEPT).forEach { it.file.delete() }
            loadPhonePiLogs()
            note("Pi log received over Bluetooth (${file.text.length} characters)")
        }
    }

    suspend fun readPhonePiLog(log: PhoneLog): String = withContext(Dispatchers.IO) { runCatching { log.file.readText() }.getOrElse { "Could not read it" } }

    fun refreshServerLogs() {
        loadPhonePiLogs()
        if (!hasLink || demo) {          // without a server: the Pi logs that came over Bluetooth, nothing to ask for
            serverLogs = emptyList()
            serverLogsNote = ""
            return
        }
        session.launch {
            val result = client.listLogs()
            result.onSuccess {
                serverLogs = it
                serverLogsNote = if (it.isEmpty()) "Nothing saved on the server yet" else ""
            }.onFailure { serverLogsNote = "Could not list them: ${errorWords(it)}" }
        }
    }

    fun fetchServerLog(name: String, done: (String) -> Unit) {
        session.launch { done(client.fetchLog(name).getOrElse { "Could not load it: ${errorWords(it)}" }) }
    }

    fun clearLocalLog() { log.clear(); note("log cleared"); logLines = log.recent }

    /** Returns what was removed, for Undo. */
    fun clearAlertHistory(): List<AlertRecord> {
        val was = alerts
        alerts = emptyList()
        saveHistory()
        recomputeSummary()
        note("sound history cleared (${was.size} records)")
        return was
    }

    fun restoreAlerts(was: List<AlertRecord>) {
        alerts = (alerts + was.filter { Demo.isDemo(it) == demo }).distinctBy { it.id }.sortedByDescending { it.atMs }.take(1000)
        saveHistory()
        recomputeSummary()
        note("sound history restored")
    }

    fun selectTab(t: Tab) { tab = t; refresh() }

    fun noticePermissionChanged() {
        noticePermission = notices.permission
        liveNoticeAllowed = notices.liveAllowed
        lastNotice = null
        updateNotice(mono())
    }

    /** What the demo does never reads as a real drive. */
    private fun note(text: String) = log.write(if (demo) "demo: $text" else text)

    private fun nameFrom(reply: ByteArray): String = runCatching {
        ProtocolJson.parseToJsonElement(reply.decodeToString()).jsonObject["name"]?.jsonPrimitive?.content
    }.getOrNull() ?: "on the server"

    // Demo

    /** One channel slowly strengthens, as in the web page's demo. The screen carries a banner. */
    private fun demoMessage(now: Double): ServerMessage {
        val t = (now - demoStart) % 70
        val strength = if (t < 50) 8 + t * 0.55 else 35.5 - (t - 50) * 1.2
        val beat = (t / 4).toInt()
        val matches = if (beat != demoBeat) listOf(MatchRow("${Demo.MARK}${(now * 1000).toLong()}", 154, strength, 0.4)) else emptyList()
        demoBeat = beat
        demoSeq++
        val first = if (screenshotValues) 55.0 else strength
        return ServerMessage("demo", demoSeq, now, 0.0, PiState(
            source = "demo", session = "demo", snapshotAge = 0.0,
            detector = DetectorState("running", windows = 412, hits = 128, unchecked = 6, partial = 3, quietWindows = 0, inputPeak = 1840.0),
            channels = listOf(
                ChannelRow(154, 383.8625, first, 1.0, 14, false, activity = "active"),
                ChannelRow(60, 381.5125, if (screenshotValues) 9.8 else 14.2, 9.0, 3, false),
                ChannelRow(194, 384.8625, 26.0, 4.0, 2, false),   // an aircraft's channel (1.8.0)
                // Two idle radios (1.11.0): their pulses come every 4.08 s, and they get louder after 10 s.
                ChannelRow(184, 384.6125, if (screenshotValues) 24.2 else 17 + minOf(9.0, maxOf(0.0, t - 10) * 0.3),
                    t % 4.08, 1, false, standby = true, radios = 2, trend = if (t > 10 && t < 40) "rising" else "steady",
                    sinceS = 40 + t, pulses60 = 14),
            ),
            matches = if (screenshotValues) emptyList() else matches, features = emptyList(),
            pi = PiHealth(1240.0, 52.4, 1.8, 96.2, 6120.0, 1236.0, 0.0)))
    }

    /** For the screenshot tests: fixed values instead of a moving demo. */
    var screenshotValues = false

    /** For the screenshot tests: run the tick by hand, with the regular one stopped. */
    fun tickNow() = tick()
    fun stopTickLoop() = main.removeCallbacks(tickRunnable)

    companion object {
        /** What may go over Bluetooth (1.6.0); the Bluetooth switch and its key do not. */
        private val BLUETOOTH_OP_KINDS = setOf("mark", "poweroff", "logs", "notify", "recording", "doctor", "support", "stop")
        /** The states of an operation after which no other comes. */
        private val FINAL = setOf("done", "failed", "expired")
        private const val PHONE_PI_LOGS_KEPT = 10
        private const val CONFIG_CACHE = "remote-config.json"
        private val SOUND_KINDS = listOf(SoundKind.URGENT, SoundKind.CHIME, SoundKind.CALL, SoundKind.WARNING, SoundKind.LINK_LOST)
        const val version = BuildConfig.VERSION_NAME

        fun db(value: Double?): String = value?.let { "${Fmt.fixed(it, 1)} dB" } ?: "no strength"
    }

    private val batteryText: String
        get() {
            val b = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val percent = b.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            return "${if (percent in 0..100) "$percent%" else "unknown"}${if (b.isCharging) ", charging" else ""}"
        }
}

/** The drive's records in the shape the iPhone app sends, which the server's drive report reads. */
object DriveData {
    data class Counts(val alerts: Int, val sightings: Int, val places: Int)

    /** One upload. [untilMs] becomes the new "sent until" once the server has it; [partial]: there is more. */
    class Part(val body: ByteArray, val counts: Counts, val untilMs: Long, val partial: Boolean)

    /** The server takes at most 1 MB. */
    private const val MAX_BYTES = 950_000

    /**
     * The next part after [fromMs], oldest first, so no record is ever skipped. Notes of the hour before go along again,
     * because the Pi's answer to them may have come later, but nothing from before [linkSince]: that belongs to the server
     * used until then. [Part.untilMs] always lies after the start, so every part brings the upload forward.
     */
    fun part(app: String, fromMs: Long, nowMs: Long, linkSince: Long, settings: AlertSettings, alerts: List<AlertRecord>,
             sightings: List<Sighting>, track: List<TrackPoint>, maxBytes: Int = MAX_BYTES): Part {
        val from = max(fromMs, linkSince)
        val a = Demo.alerts(alerts).filter { it.atMs in from + 1..nowMs }.sortedBy { it.atMs }
        val t = track.filter { it.atMs in from + 1..nowMs }.sortedBy { it.atMs }
        val notes = Demo.notes(sightings).sortedBy { it.seenAtMs }
        val new = notes.filter { it.seenAtMs in from + 1..nowMs }
        val again = notes.filter { it.seenAtMs in max(from - 3_600_000, linkSince) + 1..from }
        fun make(until: Long, marks: List<Sighting>): Part {
            val a1 = a.filter { it.atMs <= until }; val s1 = marks.filter { it.seenAtMs <= until }; val t1 = t.filter { it.atMs <= until }
            return Part(encode(app, from, until, settings, a1, s1, t1), Counts(a1.size, s1.size, t1.size), until, until < nowMs)
        }
        var part = make(nowMs, again + new)
        var limit = 800
        while (part.body.size > maxBytes && limit >= 1) {
            part = make(listOfNotNull(a.getOrNull(limit - 1)?.atMs?.takeIf { a.size > limit }, new.getOrNull(limit - 1)?.seenAtMs?.takeIf { new.size > limit },
                t.getOrNull(limit * 5 - 1)?.atMs?.takeIf { t.size > limit * 5 }).minOrNull() ?: nowMs, new)
            limit /= 2
        }
        return part
    }

    fun encode(app: String, fromMs: Long, untilMs: Long, settings: AlertSettings, alerts: List<AlertRecord>,
               sightings: List<Sighting>, track: List<TrackPoint>): ByteArray {
        fun place(p: nl.slot17.core.Place?) = p?.let {
            buildJsonObject { put("lat", it.lat); put("lon", it.lon); it.speedKmh?.let { v -> put("speedKmh", v) }; it.accuracyM?.let { v -> put("accuracyM", v) } }
        }
        val json = buildJsonObject {
            put("kind", "slot17-drive-data")
            put("app", "$app (Android)")
            put("from", isoTime(fromMs))
            put("until", isoTime(untilMs))
            put("settings", ProtocolJson.encodeToJsonElement(AlertSettings.serializer(), settings))
            put("alerts", JsonArray(alerts.map { a ->
                buildJsonObject {
                    put("id", a.id); put("at", isoTime(a.atMs)); put("channel", a.channel)
                    a.strength?.let { put("strength", it) }; put("age", a.age)
                    a.sound?.let { put("sound", ProtocolJson.encodeToJsonElement(SoundKind.serializer(), it)) }
                    put("reason", a.reason); place(a.place)?.let { put("place", it) }; a.rule?.let { put("rule", it) }
                }
            }))
            put("sightings", JsonArray(sightings.map { s ->
                buildJsonObject {
                    put("id", s.id); put("label", s.label.wire); put("note", s.note); put("seenAt", isoTime(s.seenAtMs))
                    put("phase", ProtocolJson.encodeToJsonElement(Sighting.Phase.serializer(), s.phase))
                    put("detail", s.detail); put("isRecordingRequest", s.isRecordingRequest); place(s.place)?.let { put("place", it) }
                }
            }))
            put("track", JsonArray(track.map { t ->
                buildJsonObject { put("at", isoTime(t.atMs)); put("lat", t.lat); put("lon", t.lon); t.speedKmh?.let { put("speedKmh", it) } }
            }))
        }
        return json.toString().encodeToByteArray()
    }
}
