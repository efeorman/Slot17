package nl.slot17.app

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.text.TextLayoutResult
import java.io.File
import nl.slot17.app.ui.openAddNote
import nl.slot17.app.ui.openColours
import nl.slot17.app.ui.openReading
import nl.slot17.app.ui.openStatus
import nl.slot17.app.ui.pageIds
import nl.slot17.app.ui.readings
import nl.slot17.core.ChannelRow
import nl.slot17.core.DetectorState
import nl.slot17.core.MatchRow
import nl.slot17.core.OpStatus
import nl.slot17.core.RecordingSwitch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Draws every page and saves it as a PNG (build/screenshots), so a build shows what changed without a phone. Each run
 * also checks that no text is cut off: with words a third longer, from the right, and at twice the text size.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class ScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>().apply { mainClock.autoAdvance = false }

    private val out = File(System.getProperty("slot17.screens") ?: "build/screenshots").apply { mkdirs() }
    private var dark by mutableStateOf(true)
    private var scale by mutableFloatStateOf(1f)
    private val cut = mutableListOf<String>()

    @After fun english() = Lang.useTable("en", emptyMap())

    private fun settle() {
        repeat(4) { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
    }

    private fun save(name: String) {
        settle()
        val root = compose.onAllNodes(isRoot())[0]
        fun look(n: SemanticsNode) {
            n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.let { ask ->
                val r = mutableListOf<TextLayoutResult>()
                ask(r)
                r.firstOrNull()?.let { if (isCut(it)) cut += "$name: ${it.layoutInput.text}" }
            }
            n.children.forEach(::look)
        }
        look(root.fetchSemanticsNode())
        val view = compose.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888).also { view.draw(android.graphics.Canvas(it)) }
        File(out, "android-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Not [TextLayoutResult.hasVisualOverflow]: that also counts the part of a pixel a width is rounded by. */
    private fun isCut(r: TextLayoutResult): Boolean = r.didOverflowHeight || r.multiParagraph.didExceedMaxLines ||
        (0 until r.lineCount).any { r.isLineEllipsized(it) || r.getLineRight(it) - r.getLineLeft(it) > r.size.width + 2 }

    private fun show(app: TestApp) = compose.setContent { key(dark) { Shown(app, dark, scale) } }

    private fun pages(app: TestApp, tag: String) {
        app.nav.go(Tab.LIVE); save("$tag-live")
        app.nav.go(Tab.HISTORY); save("$tag-history")
        app.nav.go(Tab.PI); save("$tag-pi")
        app.nav.go(Tab.SETTINGS); save("$tag-settings")
        for (id in pageIds.drop(3)) {
            app.nav.go(Tab.SETTINGS, id, if (id == "logfile") "recent" else "")
            save("$tag-$id")
        }
        app.nav.go(Tab.LIVE)
    }

    @Test @Config(qualifiers = "w393dp-h1900dp-xhdpi")
    fun everyPage() {
        val app = TestApp().linked()
        show(app)
        drive(app)
        app.model.updateSettings { it.copy(recordLocation = false) }
        pages(app, "dark")
        dark = false
        pages(app, "light")
        assertEquals(emptyList<String>(), cut)
    }

    @Test @Config(qualifiers = "w393dp-h852dp-xhdpi")
    fun liveInEveryState() {
        val app = TestApp()
        show(app)
        save("state-first")
        app.demo(); save("state-demo")
        dark = false; save("state-demo-light"); dark = true
        app.model.switchDemo(false)
        app.linked(); save("state-connecting")
        drive(app); save("state-strong")
        dark = false; save("state-strong-light"); dark = true
        app.report(listOf(ChannelRow(154, 383.8625, 55.1, 0.5, 14, false, activity = "active")), listOf(MatchRow("m9", 154, 55.1, 0.3))); save("state-urgent")
        app.report(); save("state-quiet")
        app.report(detector = TestApp.running.copy(state = "degraded", reasons = listOf("supply undervoltage"))); save("state-weakpower")
        app.report(detector = TestApp.running.copy(state = "degraded", reasons = listOf("receiver input very low - antenna connection unverified"))); save("state-low")
        app.nav.go(Tab.PI); save("state-low-pi"); app.nav.go(Tab.LIVE)
        app.report(detector = DetectorState("starting")); save("state-starting")
        app.report(detector = TestApp.running.copy(state = "stopped")); save("state-stopped")
        app.report()
        app.tick(150); save("state-lost")
        app.nav.go(Tab.PI); save("state-lost-pi"); app.nav.go(Tab.LIVE)
        val now = app.model
        openStatus(app.nav, now); save("sheet-status")
        openColours(app.nav); save("sheet-colours")
        openAddNote(app.nav, now); save("sheet-note")
        app.nav.closeSheet()
        assertEquals(emptyList<String>(), cut)
    }

    /** Recording off is the Pi's default: every page stays, what you saw is still noted, and the app says it is off. */
    @Test @Config(qualifiers = "w393dp-h852dp-xhdpi")
    fun recordingOff() {
        val app = TestApp().linked()
        app.recording = RecordingSwitch(false)
        show(app)
        drive(app)
        app.answers = app.model.sightings.map { OpStatus(id = it.id, kind = "mark", state = "done", detail = "Saved; no recording (recording is off)") }
        app.report()
        save("rec-off-live")
        app.nav.go(Tab.HISTORY); save("rec-off-sounds")
        app.nav.historyNotes = true; save("rec-off-notes")
        fun shown(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().size
        assertEquals("said once on the page", 1, shown("Recording is off: the note is saved without a recording."))
        assertEquals("and with each note", 2, shown("Saved; no recording (recording is off)"))
        openAddNote(app.nav, app.model); save("rec-off-add")
        app.nav.closeSheet()
        app.nav.go(Tab.PI); save("rec-off-pi")
        app.recording = RecordingSwitch(true)
        app.report()
        app.nav.go(Tab.HISTORY); app.nav.historyNotes = true; settle()
        assertEquals("gone once it is on", 0, shown("Recording is off: the note is saved without a recording."))
        assertEquals(emptyList<String>(), cut)
    }

    @Test @Config(qualifiers = "w852dp-h393dp-land-xhdpi")
    fun sideways() {
        val app = TestApp().linked()
        show(app)
        drive(app); save("side-strong")
        app.report(listOf(ChannelRow(154, 383.8625, 55.1, 0.5, 14, false, activity = "active"))); save("side-urgent")
        dark = false; save("side-urgent-light"); dark = true
        app.report(); save("side-quiet")
        app.nav.go(Tab.SETTINGS); save("side-settings")
        app.nav.go(Tab.LIVE)
        Lang.useTable("de", longWords); drive(app); save("side-long")
        scale = 2f; save("side-large")
        app.tick(150); save("side-lost-large")
        assertEquals(emptyList<String>(), cut)
    }

    @Test @Config(qualifiers = "w360dp-h2600dp-xhdpi")
    fun longWordsEverywhere() {
        val app = TestApp().linked()
        Lang.useTable("de", longWords)
        show(app)
        drive(app)
        pages(app, "long")
        assertEquals(emptyList<String>(), cut)
    }

    @Test @Config(qualifiers = "w360dp-h4200dp-xhdpi")
    fun twiceTheTextSize() {
        val app = TestApp().linked()
        scale = 2f
        show(app)
        drive(app)
        pages(app, "large")
        assertEquals(emptyList<String>(), cut)
    }

    @Test @Config(qualifiers = "w393dp-h1900dp-xhdpi")
    fun fromTheRightEverywhere() {
        val app = TestApp().linked()
        Lang.useTable("ar", fromTheRight)
        show(app)
        drive(app)
        pages(app, "rtl")
        assertEquals(emptyList<String>(), cut)
    }

    /** The smallest phones, where Live has the least room. */
    @Test @Config(qualifiers = "w360dp-h640dp-xhdpi")
    fun smallPhone() {
        val app = TestApp().linked()
        show(app)
        drive(app); save("small-strong")
        scale = 2f; save("small-large")
        scale = 1f; Lang.useTable("de", longWords); save("small-long")
        assertEquals(emptyList<String>(), cut)
    }

    @Test @Config(qualifiers = "w393dp-h852dp-xhdpi")
    fun firstStart() {
        val app = TestApp(FirstStart.Step.LANGUAGE)
        Lang.start(compose.activity)
        show(app)
        save("first-language")
        dark = false; save("first-language-light"); dark = true
        app.model.finishFirstStep(); save("first-welcome")
        dark = false; save("first-welcome-light")
        assertEquals(emptyList<String>(), cut)
    }
}
