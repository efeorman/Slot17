package nl.slot17.app

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import android.media.AudioManager
import android.os.PowerManager
import java.io.File
import java.time.Duration
import nl.slot17.app.ui.LocalStill
import nl.slot17.app.ui.MainScreen
import nl.slot17.app.ui.Nav
import nl.slot17.app.ui.Slot17Theme
import nl.slot17.core.BluetoothState
import nl.slot17.core.ChannelRow
import nl.slot17.core.DetectorState
import nl.slot17.core.DoctorReport
import nl.slot17.core.DriveRow
import nl.slot17.core.LinkTracker
import nl.slot17.core.MatchRow
import nl.slot17.core.NotifySwitch
import nl.slot17.core.OpStatus
import nl.slot17.core.PiHealth
import nl.slot17.core.PiLink
import nl.slot17.core.PiState
import nl.slot17.core.RecordingSwitch
import nl.slot17.core.ReleaseInfo
import nl.slot17.core.ServerMessage
import nl.slot17.core.Sighting
import nl.slot17.core.UpdateState
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock

/** What the tests of the pages share: the app with its model, and a Pi that reports what the test wants. */
internal class TestApp(first: FirstStart.Step? = null) {
    init {
        // A phone in order: sound turned up, notifications allowed, no battery restriction.
        val app = RuntimeEnvironment.getApplication()
        app.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_MUSIC, 10, 0)
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(app.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, true)
    }
    val model = AppModel(RuntimeEnvironment.getApplication(), first).also { it.stopTickLoop() }
    val nav = Nav(model)
    /** What the Pi says about its recording switch, and its answers to what the phone asked. */
    var recording: RecordingSwitch? = null
    var answers: List<OpStatus>? = null
    private var seq = 0
    private val tracker = AppModel::class.java.getDeclaredField("tracker").apply { isAccessible = true }.get(model) as LinkTracker
    private val received = AppModel::class.java.getDeclaredMethod("received", ServerMessage::class.java).apply { isAccessible = true }

    fun demo() = apply {
        model.screenshotValues = true
        model.switchDemo(true)
        tick(4)
    }

    fun tick(times: Int = 1) = repeat(times) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(300))
        model.tickNow()
    }

    /** A link to nowhere: port 9 of this computer answers nobody. */
    fun linked() = apply { check(model.setLink("http://127.0.0.1:9/?key=only-for-this-test") == null) }

    fun report(channels: List<ChannelRow> = emptyList(), matches: List<MatchRow> = emptyList(), detector: DetectorState = running,
               check: DoctorReport? = null) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(300))
        val now = mono()
        val message = ServerMessage("boot", ++seq, now, 0.1, state(channels, matches, detector).copy(recording = recording).let { if (check == null) it else it.copy(doctor = check) }, ops = answers, release = ReleaseInfo("9.9.9", "9.9.9", "v9.9.9", "https://github.com/efeorman/Slot17/releases", "9.9.9"))
        tracker.applyProbe(message, now, now)
        received.invoke(model, message.copy(seq = ++seq, serverMono = now + 0.001))
        model.tickNow()
    }

    companion object {
        val running = DetectorState("running", windows = 5120, hits = 128, unchecked = 6, partial = 3, quietWindows = 0, inputPeak = 1840.0, floorDB = 21.4)

        fun state(channels: List<ChannelRow>, matches: List<MatchRow>, detector: DetectorState) = PiState(source = "live", session = "s1", snapshotAge = 0.1, detector = detector,
            channels = channels, matches = matches, features = listOf("mark", "logs", "poweroff", "doctor", "notify", "support", "bluetooth", "support_team"),
            pi = PiHealth(1240.0, 52.4, 1.8, 96.2, 6120.0, 1236.0, 0.0), update = UpdateState("current"),
            link = PiLink(via = "4G stick", pushes = 8123.0, failed = 14.0, medianMS = 88.0, slowestMS = 412.0, stick = PiLink.Stick(provider = "Example Mobile", roaming = false, rsrp = -97.0)),
            notify = NotifySwitch(true, true), software = "1.13.3",
            doctor = DoctorReport(listOf(listOf("Receiver", "ok", "Airspy found on USB (not opened)"), listOf("Clock", "note", "not set from the internet yet"), listOf("Storage", "PROBLEM", "0.4 GB free: full")), 90.0),
            bluetooth = BluetoothState(true, "advertising", "Slot17 car", "abcd"),
            drives = listOf(DriveRow("s1", "2026-12-30T14:50:00Z", 21.0, 214, 0, 120.0), DriveRow("s0", "2026-12-29T08:03:00Z", 34.0, 98, 2, 80.0)))
    }
}

/** Every text of the app and its core, as the language tables have them: read from the sources, as scripts/i18n.py does. */
internal val sourceTexts: Set<String> by lazy {
    val call = Regex("""\b(?:tr|k)\(\s*"((?:[^"\\]|\\.)*)"""")
    val roots = listOf(File("src/main/kotlin"), File("../core/src/main/kotlin")).onEach { check(it.isDirectory) { "no $it" } }
    roots.flatMap { it.walk() }.filter { it.extension == "kt" && it.name != "I18n.kt" }.flatMap { f -> call.findAll(f.readText()).map { it.groupValues[1] } }
        .map { it.replace("\\\"", "\"").replace("\\$", "$").replace("\\\\", "\\") }.toSet()
}

private val PLACE = Regex("""\{\w+\}""")

private fun words(text: String, change: (String) -> String): String {
    var last = 0
    return buildString {
        for (m in PLACE.findAll(text)) { append(change(text.substring(last, m.range.first))); append(m.value); last = m.range.last + 1 }
        append(change(text.substring(last)))
    }
}

/** English a good third longer, as Finnish, German or Greek can be: it shows what a translation would break. */
internal val longWords: Map<String, String> by lazy { sourceTexts.associateWith { t -> words(t) { p -> p.replace(Regex("[aeou]")) { it.value + it.value } } + if (t.length > 6) "xx" else "" } }

/** Arabic letters without a meaning: for the direction and the joins, not to be read. */
internal val fromTheRight: Map<String, String> by lazy {
    val letters = "ابتثجحخدذرزسشصضطظعغفقكلمنهوي"
    sourceTexts.associateWith { t -> words(t) { p -> p.map { c -> if (c.isLetter() && c.code < 0x250) letters[(c.lowercaseChar().code) % letters.length] else c }.joinToString("") } }
}

/** The app as on a phone with these choices; [scale] is the phone's text size. */
@Composable
internal fun Shown(app: TestApp, dark: Boolean = true, scale: Float = 1f) {
    val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
    CompositionLocalProvider(LocalConfiguration provides c, LocalDensity provides Density(LocalDensity.current.density, scale), LocalStill provides true) {
        Slot17Theme(dark) { MainScreen(app.model, app.nav) }
    }
}

/** Some minutes of a drive: signals of every kind, their alerts, and two notes. */
internal fun drive(app: TestApp) {
    val rows = listOf(ChannelRow(119, 382.9875, 41.2, 1.0, 14, false, activity = "active"), ChannelRow(102, 382.5625, 15.0, 3.0, 4, false),
        ChannelRow(60, 381.5125, 9.8, 9.0, 3, false), ChannelRow(184, 384.6125, 24.2, 1.0, 1, false, standby = true, radios = 2, trend = "steady", sinceS = 40.0, pulses60 = 14))
    app.report(rows)
    app.report(rows, listOf(MatchRow("m1", 119, 47.0, 0.3)))
    app.report(rows, listOf(MatchRow("m2", 154, 55.1, 0.3)))
    app.report(rows, listOf(MatchRow("m3", 194, 38.0, 0.3)))
    app.report(rows, listOf(MatchRow("m4", 102, 15.0, 0.3)))
    app.model.mark(Sighting.Label.POLICE, "")
    app.model.mark(Sighting.Label.NOTHING, "")
    app.report(rows)
}
