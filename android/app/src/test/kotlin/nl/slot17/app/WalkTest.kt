package nl.slot17.app

import android.app.LocaleManager
import android.os.Build
import android.os.LocaleList
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import nl.slot17.app.ui.pageIds
import nl.slot17.core.I18n
import nl.slot17.core.StandbySound
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Goes through the app as a person does: every page, every thing that can be tapped on it, and what a tap changes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w393dp-h2400dp-mdpi")
class WalkTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @After fun english() = Lang.useTable("en", emptyMap())

    private val tappable = SemanticsMatcher("can be tapped") { n ->
        n.config.getOrNull(SemanticsActions.OnClick) != null && n.config.getOrNull(SemanticsProperties.Disabled) == null
    }

    private fun tap(text: String) { compose.onAllNodes(hasText(text) and hasClickAction()).onLast().performSemanticsAction(SemanticsActions.OnClick); compose.waitForIdle() }

    private fun tapEverything(app: TestApp, open: (String) -> Unit): Int {
        var taps = 0
        for (id in listOf("live") + pageIds) {
            var i = 0
            while (true) {
                open(id)
                compose.waitForIdle()
                val all = compose.onAllNodes(tappable)
                if (i >= all.fetchSemanticsNodes().size) break
                all[i++].performSemanticsAction(SemanticsActions.OnClick)
                compose.waitForIdle()
                taps++
                app.nav.dialog = null
                app.nav.closeSheet()
            }
            assertTrue("$id has something to tap", i > 0)
        }
        return taps
    }

    @Test
    fun everythingCanBeTapped() {
        val app = TestApp().linked()
        app.report()
        compose.setContent { Shown(app) }
        val taps = tapEverything(app) { id ->
            if (!app.model.hasLink) app.linked()
            if (app.model.demo) app.model.switchDemo(false)
            Lang.useTable("en", emptyMap())
            app.report()
            when (id) { "live" -> { app.nav.go(Tab.LIVE); app.nav.go(Tab.LIVE) }; "history" -> { app.nav.go(Tab.HISTORY); app.nav.go(Tab.HISTORY) }
                else -> app.nav.go(Tab.SETTINGS, id, if (id == "logfile") "recent" else "") }
        }
        assertTrue("$taps taps", taps > 200)
    }

    /** From the first page of each tab, by the words on the rows, and back. */
    @Test
    fun rowsLeadToTheirPages() {
        val app = TestApp().linked()
        app.report()
        compose.setContent { Shown(app) }
        fun way(tab: Tab, vararg steps: Pair<String, String>) {
            app.nav.go(tab); app.nav.go(tab)
            compose.waitForIdle()
            for ((row, page) in steps) { tap(row); assertEquals(row, page, app.nav.top?.id) }
            repeat(steps.size) { compose.activity.onBackPressedDispatcher.onBackPressed(); compose.waitForIdle() }
            assertNull(app.nav.top)
            assertEquals(tab, app.model.tab)
        }
        for (s in listOf("Sounds" to "sounds", "Signal levels" to "levels", "Notifications and faults" to "notif", "Language" to "language", "Screen and battery" to "screen",
            "Notification and car" to "lock", "Location" to "location", "Connection to the Pi" to "conn", "Demo" to "demo", "About and updates" to "about")) way(Tab.SETTINGS, s)
        way(Tab.SETTINGS, "About and updates" to "about", "What Slot17 cannot tell you" to "limits")
        way(Tab.SETTINGS, "About and updates" to "about", "Settings from your server" to "server")
        way(Tab.SETTINGS, "Notification and car" to "lock", "How to set it up" to "carauto")
        way(Tab.SETTINGS, "Notification and car" to "lock", "Examples" to "examples")
        way(Tab.PI, "See all checks" to "checks")
        way(Tab.PI, "Health" to "health")
        way(Tab.PI, "Connection" to "conn", "Bluetooth" to "btdev", "Pair with Bluetooth" to "bt")
        way(Tab.PI, "Connection" to "conn", "Private link" to "link")
        way(Tab.PI, "Connection" to "conn", "Network details" to "net")
        way(Tab.PI, "Logs" to "logs", "Diagnostics" to "diag")
        way(Tab.PI, "Logs" to "logs", "Recent events" to "logfile")
        way(Tab.PI, "Get help" to "help", "Exactly what is in it" to "helpwhat")
    }

    @Test
    fun switchesAndChoicesAreKept() {
        val app = TestApp().linked()
        app.report()
        compose.setContent { Shown(app) }
        app.nav.go(Tab.SETTINGS, "sounds"); compose.waitForIdle()
        val before = app.model.settings
        for (row in listOf("Sound", "Fewer chimes", "Only after two matches", "Aircraft channels", "Connection lost tone")) tap(row)
        app.model.settings.let {
            assertNotEquals(before.sound, it.sound); assertNotEquals(before.quiet, it.quiet); assertNotEquals(before.repeatNeeded, it.repeatNeeded)
            assertNotEquals(before.aircraftSound, it.aircraftSound); assertNotEquals(before.linkLostTone, it.linkLostTone)
            assertEquals("the volume is left alone", before.volume, it.volume, 0.0)
        }
        tap("Idle radios"); tap("Very strong")
        assertEquals(StandbySound.VERY_CLOSE, app.model.settings.standbySound)
        assertNull("the choice closes its sheet", app.nav.sheet)
    }

    @Test
    fun withoutDetailsTheNotificationShowsNoReading() {
        val app = TestApp().linked()
        val row = nl.slot17.core.ChannelRow(154, 383.8625, 55.1, 0.5, 14, false, activity = "active")
        app.report(listOf(row))
        assertTrue(app.model.liveNotice().title, "L154" in app.model.liveNotice().title)
        app.model.updateSettings { it.copy(liveActivity = false) }
        assertEquals("Slot17 is listening", app.model.liveNotice().title)
        assertFalse(app.model.liveNotice().details)
        app.tick(150)
        assertEquals("Slot17 lost the Pi", app.model.liveNotice().title)
    }

    /** Nothing that ends the drive happens at the first tap. */
    @Test
    fun stoppingAsksFirst() {
        val app = TestApp().linked()
        app.report()
        compose.setContent { Shown(app) }
        app.nav.go(Tab.PI); compose.waitForIdle()
        tap("Stop the detector")
        assertFalse(app.model.stopAction.busy)
        assertEquals("Stop the detector?", app.nav.dialog?.title)
        tap("Cancel")
        assertNull(app.nav.dialog)
        assertFalse(app.model.stopAction.busy)
        tap("Power off the Pi"); tap("Cancel")
        assertFalse(app.model.powerOff.busy)
    }

    @Test
    fun firstStartLeadsToTheWelcomePageAndTheDemo() {
        val app = TestApp(FirstStart.Step.LANGUAGE)
        Lang.start(compose.activity)
        compose.setContent { Shown(app) }
        compose.onNodeWithText("Choose your language").assertExists()
        assertEquals("every language is there", 31, Lang.all.size)
        tap("Continue")
        assertEquals(FirstStart.Step.WELCOME, app.model.firstStep)
        tap("Pair with Bluetooth")
        assertEquals("bt", app.nav.top?.id)
        app.nav.back(); compose.waitForIdle()
        tap("Try the demo")
        assertTrue(app.model.demo)
        assertEquals(Tab.LIVE, app.model.tab)
    }

    @Test
    fun aLanguageIsChosenKeptAndLeft() {
        val c = compose.activity
        Lang.start(c)
        assertEquals("en", Lang.code)
        Lang.choose(c, "nl")
        assertEquals("nl", Lang.code); assertEquals("nl", I18n.code); assertEquals("nl", Lang.chosen)
        Lang.update(c)                                                  // as after a change of the phone's settings
        assertEquals("nl", Lang.code)
        // Chosen in Android's own settings for the app, instead of here.
        c.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags("de-AT")
        Lang.update(c)
        assertEquals("de", Lang.code)
        Lang.choose(c, null)
        assertNull(Lang.chosen)
        assertEquals("en", Lang.code)
    }

    @Test @Config(sdk = [28])
    fun beforeAndroid13TheAppKeepsItItself() {
        val c = compose.activity
        Lang.start(c)
        Lang.choose(c, "pl")
        Lang.useTable("en", emptyMap())
        Lang.update(c)
        assertEquals("pl", Lang.code)
        Lang.choose(c, null)
        assertEquals("en", Lang.code)
    }

    @Test
    fun onlyANewInstallIsAFirstStart() {
        val no = emptyList<String>()
        assertEquals(FirstStart.Step.LANGUAGE, FirstStart.decide(null, no, no, 5, 5))
        assertEquals("closed half-way", FirstStart.Step.WELCOME, FirstStart.decide("WELCOME", listOf("app.log"), no, 5, 5))
        assertNull("finished", FirstStart.decide("done", no, no, 5, 5))
        assertNull("updated", FirstStart.decide(null, no, no, 5, 9))
        for (f in FirstStart.USED) assertNull(f, FirstStart.decide(null, listOf(f), no, 5, 5))
        assertNull("a link", FirstStart.decide(null, no, listOf("link"), 5, 5))
    }

    /** Every stored text the pages translate is found again, with its changing parts. */
    @Test
    fun storedTextsAreTranslated() {
        Lang.useTable("de", ShownTexts.patterns.associateWith { "~$it~" })
        assertEquals("~Off~", show("Off"))
        assertEquals("~Could not send: ~no private link~~", show("Could not send: no private link"))
        assertEquals("~Downloading... 40 %~", show("Downloading... 40 %"))
        assertEquals("something the Pi said", show("something the Pi said"))
    }
}
