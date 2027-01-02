package nl.slot17.app

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import java.io.File
import nl.slot17.app.ui.HelpDraft
import nl.slot17.app.ui.LocalStill
import nl.slot17.app.ui.LocalMeasured
import nl.slot17.app.ui.MainScreen
import nl.slot17.app.ui.Slot17Theme
import nl.slot17.app.ui.openAddNote
import nl.slot17.app.ui.openColours
import nl.slot17.app.ui.openNote
import nl.slot17.app.ui.openReading
import nl.slot17.app.ui.openStatus
import nl.slot17.app.ui.pageIds
import nl.slot17.core.tr
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Lays out the whole app in every language it has, on a normal and a small phone and sideways, and measures: no text
 * cut off, none over another, none beside the screen, and no word broken in the middle. The languages are shared over
 * a few classes, so that Gradle can run them beside each other.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w900dp-h900dp-xhdpi")
abstract class LanguageTest(private val share: Int) {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>().apply { mainClock.autoAdvance = false }

    private val out = File(System.getProperty("slot17.screens") ?: "build/screenshots").apply { mkdirs() }
    private var phone by mutableStateOf(NORMAL)
    private var app by mutableStateOf<TestApp?>(null)
    private val faults = sortedSetOf<String>()

    @After fun english() = Lang.useTable("en", emptyMap())

    private fun settle() { repeat(3) { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() } }

    private class Line(val text: String, val box: Rect, val group: Int)

    /** Letters on both sides of a line's end and no hyphen: the word did not fit. Chinese breaks where it likes. */
    private fun broken(r: TextLayoutResult): String? {
        val t = r.layoutInput.text.text
        for (i in 0 until r.lineCount - 1) {
            val e = r.getLineEnd(i)
            if (e in 1 until t.length && t[e - 1].isLetter() && t[e].isLetter() && !Character.isIdeographic(t[e].code) && !Character.isIdeographic(t[e - 1].code))
                return t.substring(0, e) + "|" + t.substring(e)
        }
        return null
    }

    private fun judge(where: String, r: TextLayoutResult) {
        val t = r.layoutInput.text.text
        if (r.didOverflowHeight || r.multiParagraph.didExceedMaxLines ||
            (0 until r.lineCount).any { r.isLineEllipsized(it) || r.getLineRight(it) - r.getLineLeft(it) > r.size.width + 2 }) faults += "$where: cut off: $t"
        broken(r)?.let { faults += "$where: broken word: $it" }
    }

    private fun measure(where: String) {
        settle()
        val lines = mutableListOf<Line>()
        val d = compose.density.density
        val root = compose.onAllNodes(isRoot(), useUnmergedTree = true)[0].fetchSemanticsNode()
        val middle = root.boundsInRoot.center
        val screen = Rect(middle.x - phone.width.value * d / 2, middle.y - phone.height.value * d / 2, middle.x + phone.width.value * d / 2, middle.y + phone.height.value * d / 2)
        // [view] is what the nearest scrolling part shows: text may leave it there, and nowhere else.
        fun look(n: SemanticsNode, group: Int, view: Rect) {
            if (n.config.isClearingSemantics) return                    // the page under a sheet, and what the watch sees
            n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.let { ask ->
                val got = mutableListOf<TextLayoutResult>()
                ask(got)
                got.firstOrNull()?.let {
                    judge(where, it)
                    val box = Rect(n.positionInRoot, androidx.compose.ui.geometry.Size(n.size.width.toFloat(), n.size.height.toFloat()))
                    lines += Line(it.layoutInput.text.text, box, group)
                    val due = box.intersect(view); val seen = n.boundsInRoot
                    if (due.width > 2 && due.height > 2 && (seen.height < due.height - 2 || seen.width < due.width - 2)) faults += "$where: hidden in part: ${it.layoutInput.text.text}"
                }
            }
            val scrolls = n.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null
            n.children.forEach { look(it, if (scrolls) n.id else group, if (scrolls) n.boundsInRoot else view) }
        }
        look(root, 0, screen)
        for (l in lines) if (l.box.left < screen.left - 1 || l.box.right > screen.right + 1) faults += "$where: beside the screen: ${l.text}"
        for ((_, of) in lines.groupBy { it.group }) for (i in of.indices) for (j in i + 1 until of.size) {
            val o = of[i].box.intersect(of[j].box)
            if (o.width > 3 && o.height > 3 && of[i].text.isNotBlank() && of[j].text.isNotBlank() && of[i].text != of[j].text) faults += "$where: over each other: ${of[i].text} / ${of[j].text}"
        }
    }

    private fun picture(name: String) {
        settle()
        val v = compose.activity.window.decorView
        val d = compose.density.density
        val w = (phone.width.value * d).toInt(); val h = (phone.height.value * d).toInt()
        val all = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(android.graphics.Canvas(it)) }
        Bitmap.createBitmap(all, (v.width - w) / 2, (v.height - h) / 2, w, h).compress(Bitmap.CompressFormat.PNG, 100, File(out, "lang-$name.png").outputStream())
    }

    @Test
    fun everythingFits() {
        Lang.start(compose.activity)
        val mine = Lang.all.map { it.code }.filterIndexed { i, _ -> i % SHARES == share }
        val a = TestApp().linked()
        val first = TestApp(FirstStart.Step.LANGUAGE)
        app = a
        compose.setContent {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val c = Configuration(LocalConfiguration.current).apply { screenWidthDp = phone.width.value.toInt(); screenHeightDp = phone.height.value.toInt() }
                CompositionLocalProvider(LocalConfiguration provides c, LocalStill provides true, LocalMeasured provides true) {
                    Box(Modifier.requiredSize(phone)) { app?.let { key(it) { Slot17Theme(true) { MainScreen(it.model, it.nav) } } } }
                }
            }
        }
        drive(a)
        for (code in mine) {
            Lang.choose(compose.activity, code)
            drive(a)
            for (size in listOf(NORMAL, SMALL)) {
                phone = size
                val at = "$code ${size.width.value.toInt()}"
                a.nav.go(Tab.LIVE); drive(a); measure("$at live")
                val shot = size == NORMAL && code in PICTURES
                if (shot) picture("$code-live")
                for (id in pageIds) {
                    val tab = when (id) { "history" -> Tab.HISTORY; "pi" -> Tab.PI; "settings" -> Tab.SETTINGS; else -> null }
                    if (tab != null) { a.nav.go(tab); a.nav.go(tab) } else a.nav.go(Tab.SETTINGS, id, if (id == "logfile") "recent" else "")
                    if (id == "help") { a.nav.help.kind = "everything"; a.nav.help.places = true }
                    measure("$at $id")
                    if (shot && id in setOf("sounds", "pi", "settings")) picture("$code-$id")
                }
                a.nav.go(Tab.LIVE); a.tick(120); measure("$at lost"); drive(a)
            }
            // What opens over a page: on the small phone, where there is the least room.
            fun over(name: String, open: () -> Unit) { open(); measure("$code 360 $name"); a.nav.closeSheet(); a.nav.dialog = null }
            over("sheet status") { openStatus(a.nav, a.model) }
            over("sheet reading") { openReading(a.nav, a.model, 119) }
            over("sheet colours") { openColours(a.nav) }
            over("sheet add") { openAddNote(a.nav, a.model) }
            over("sheet note") { openNote(a.nav, a.model, a.model.sightings.first().id) }
            for (id in pageIds) {
                a.nav.go(Tab.SETTINGS, id, if (id == "logfile") "recent" else "")
                settle()
                if (tap { it.startsWith(tr("About: {page}").substringBefore("{")) && it.length > 3 }) over("info $id") {}
            }
            for ((id, label) in listOf("pi" to tr("Stop the detector"), "pi" to tr("Power off the Pi"), "help" to tr("Review and send"), "help" to tr("Package"), "help" to tr("Part of the drive"),
                "help" to tr("Send to"), "sounds" to tr("Idle radios"), "sounds" to tr("With music playing"), "screen" to tr("Sleep when parked"), "link" to tr("Remove the link from this phone"))) {
                a.nav.go(Tab.SETTINGS, id)
                settle()
                if (!tap { it == label }) faults += "$code: nothing to tap called $label on $id"
                over("$id > $label") {}
            }
            a.nav.go(Tab.LIVE)
            // The most that can stand on Live and on the first page of the Pi at once.
            fun full() {
                a.report(listOf(nl.slot17.core.ChannelRow(194, 384.8625, 52.0, 1.0, 14, false, radios = 12, sinceS = 1500.0, call = true, rising = true)),
                    check = nl.slot17.core.DoctorReport(listOf(listOf("Clock", "note", "not set from the internet yet")), 9.0))
            }
            a.model.updateSettings { it.copy(quiet = true) }
            for (size in listOf(SMALL, SMALL_SIDEWAYS)) {
                phone = size
                val at = "$code ${size.width.value.toInt()} fewer chimes"
                full(); measure("$at live")
                if (code in PICTURES) picture("$code-${size.width.value.toInt()}-fewer")
                drive(a); measure("$at drive")
                if (code in PICTURES) picture("$code-${size.width.value.toInt()}-usual")
                a.model.setMuted(true); full(); measure("$at muted"); a.model.setMuted(false)
                a.nav.go(Tab.PI); measure("$at pi"); a.nav.go(Tab.LIVE)
            }
            a.model.updateSettings { it.copy(quiet = false) }
            for (size in listOf(SIDEWAYS, SMALL_SIDEWAYS)) {
                phone = size
                val at = "$code sideways ${size.width.value.toInt()}"
                drive(a); measure("$at live")
                if (code in PICTURES && size == SMALL_SIDEWAYS) picture("$code-sideways")
                a.tick(120); measure("$at lost")
                a.nav.go(Tab.PI); measure("$at pi")
                a.nav.go(Tab.SETTINGS, "sounds"); measure("$at sounds")
                a.nav.go(Tab.LIVE)
            }
            app = first
            for (size in listOf(NORMAL, SMALL)) {
                phone = size
                measure("$code ${size.width.value.toInt()} first language")
            }
            app = a
        }
        // The rest of the first start: every language again, as the step cannot be taken back.
        first.model.finishFirstStep()
        app = first
        for (code in mine) {
            Lang.choose(compose.activity, code)
            for (size in listOf(NORMAL, SMALL)) { phone = size; measure("$code ${size.width.value.toInt()} first welcome") }
        }
        File(out, "lang-faults-$share.txt").writeText(faults.joinToString("") { it + "\n" })
        assertEquals("", faults.joinToString("\n"))
    }

    /** Taps the thing with this name; false when there is none. */
    private fun tap(name: (String) -> Boolean): Boolean {
        fun words(n: SemanticsNode): List<String> = (n.config.getOrNull(SemanticsProperties.ContentDescription) ?: emptyList()) + (n.config.getOrNull(SemanticsProperties.Text)?.map { it.text } ?: emptyList())
        fun find(n: SemanticsNode): SemanticsNode? {
            for (c in n.children) find(c)?.let { return it }
            return n.takeIf { it.config.getOrNull(SemanticsActions.OnClick) != null && words(it).any(name) }
        }
        val node = compose.onAllNodes(isRoot())[0].fetchSemanticsNode().let(::find) ?: return false
        node.config[SemanticsActions.OnClick].action?.invoke()
        settle()
        return true
    }

    private companion object {
        const val SHARES = 4
        val NORMAL = DpSize(412.dp, 892.dp)
        val SMALL = DpSize(360.dp, 640.dp)
        val SIDEWAYS = DpSize(892.dp, 412.dp)
        val SMALL_SIDEWAYS = DpSize(640.dp, 360.dp)
        val PICTURES = setOf("en", "de", "fi", "el", "hu", "ar", "ru", "zh-Hant", "nl")
    }
}

class LanguagesATest : LanguageTest(0)
class LanguagesBTest : LanguageTest(1)
class LanguagesCTest : LanguageTest(2)
class LanguagesDTest : LanguageTest(3)
