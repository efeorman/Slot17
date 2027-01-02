package nl.slot17.app

import android.app.LocaleManager
import android.os.LocaleList
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performSemanticsAction
import java.time.Duration
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonPrimitive
import nl.slot17.app.ui.issues
import nl.slot17.app.ui.openAddNote
import nl.slot17.app.ui.openReading
import nl.slot17.app.ui.readings
import nl.slot17.core.AlertRecord
import nl.slot17.core.AlertSettings
import nl.slot17.core.BeepStyle
import nl.slot17.core.ChannelRow
import nl.slot17.core.Demo
import nl.slot17.core.Level
import nl.slot17.core.MatchRow
import nl.slot17.core.PendingCommands
import nl.slot17.core.Sighting
import nl.slot17.core.SoundKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSystemClock

/** What may never mix: the demo with a drive, one server with the next, a button with a Pi that does not answer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class, qualifiers = "w393dp-h1600dp-mdpi")
class ReviewTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context get() = RuntimeEnvironment.getApplication()

    @After fun english() = Lang.useTable("en", emptyMap())

    private fun stored() = Store(context).load("sightings.json", ListSerializer(Sighting.serializer())) ?: emptyList()
    private fun tap(text: String) { compose.onAllNodes(hasText(text) and hasClickAction()).onLast().performSemanticsAction(SemanticsActions.OnClick); compose.waitForIdle() }
    private fun shown(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun theDemoTouchesNothingReal() {
        val app = TestApp().linked()
        drive(app)
        val alerts = app.model.alerts
        val notes = app.model.sightings
        assertTrue(alerts.isNotEmpty() && notes.size == 2)
        app.model.switchDemo(true)
        assertTrue("the demo starts empty", app.model.alerts.isEmpty() && app.model.sightings.isEmpty())
        app.tick(40)
        assertTrue("sample alerts", app.model.alerts.isNotEmpty() && app.model.alerts.all(Demo::isDemo))
        app.model.mark(Sighting.Label.FIRE, "")
        assertTrue(app.model.sightings.single().let(Demo::isDemo))
        app.model.requestStop()
        app.model.requestPowerOff()
        app.model.uploadDriveData()
        app.model.uploadAppLog()
        for (a in listOf(app.model.stopAction, app.model.powerOff, app.model.driveUpload, app.model.logUpload)) assertFalse(a.busy)
        app.model.becameHidden()
        assertEquals("nothing of it is saved", notes.map { it.id }, stored().map { it.id })
        app.model.switchDemo(false)
        assertEquals(alerts.map { it.id }, app.model.alerts.map { it.id })
        assertEquals(notes.map { it.id }, app.model.sightings.map { it.id })
    }

    @Test fun demoRecordsOfAnOlderVersionGoAway() {
        val s = Sighting("a", Sighting.Label.POLICE, "", 1, Sighting.Phase.SAVED, "Saved on the Pi", false)
        Store(context).save("sightings.json", ListSerializer(Sighting.serializer()), listOf(s, s.copy(id = "b", detail = Demo.NOTE)))
        Store(context).save("alerts.json", ListSerializer(AlertRecord.serializer()), listOf(AlertRecord("demo/1", 1, 1, 40.0, 0.1, null, "")))
        val app = TestApp()
        assertEquals(listOf("a"), app.model.sightings.map { it.id })
        assertTrue(app.model.alerts.isEmpty())
    }

    @Test fun anotherServerGetsNothingOfTheOneBefore() {
        val app = TestApp().linked()
        drive(app)
        app.model.requestStop()
        assertTrue(app.model.stopAction != ActionState())
        Thread.sleep(5)
        assertNull(app.model.setLink("http://localhost:9/?key=another-for-this-test"))
        assertFalse("a stop is never finished on another Pi", app.model.stopAction.busy)
        val since = Store(context).prefs.getLong("linkSince", 0)
        assertTrue(app.model.sightings.all { it.seenAtMs <= since })
        val part = DriveData.part("x", 0, System.currentTimeMillis() + 1, since, app.model.settings, app.model.alerts, app.model.sightings, emptyList())
        assertEquals(DriveData.Counts(0, 0, 0), part.counts)
    }

    @Test fun everyPartOfADriveGoesForward() {
        // Many places within one and the same millisecond, and long notes: the halving must still end and lose nothing.
        val track = List(6000) { TrackPoint(1000L + it / 2500, 52.0, 4.0, 90.0) }
        val notes = List(90) { Sighting("n$it", Sighting.Label.POLICE, "x".repeat(200), 1000L + it, Sighting.Phase.SAVED, "", false) }
        var from = 999L
        var places = 0; var seen = 0; var parts = 0
        while (from < 5000L) {
            val p = DriveData.part("x", from, 5000, 0, AlertSettings(), emptyList(), notes, track, maxBytes = 30_000)
            assertTrue("forward from $from", p.untilMs > from)
            places += p.counts.places; seen += p.counts.sightings; from = p.untilMs
            assertEquals(from < 5000L, p.partial)
            check(++parts < 500)
        }
        assertEquals(6000, places)
        assertTrue("every note at least once", seen >= 90)
    }

    @Test fun aNoteSentAgainHasItsRightAge() {
        val app = TestApp()
        val seen = System.currentTimeMillis() / 1000.0 - 8
        val first = JsonObject(mapOf("kind" to JsonPrimitive("mark"), "age_s" to JsonPrimitive(0.0), "phone_utc" to JsonPrimitive(seen)))
        assertEquals(8.0, app.model.resentNow(first)["age_s"]!!.jsonPrimitive.double, 1.0)
        val other = JsonObject(mapOf("kind" to JsonPrimitive("logs")))
        assertEquals(other, app.model.resentNow(other))
    }

    @Test fun noAnswerEndsTheWait() {
        val app = TestApp().linked()
        app.report()
        val waitFor = AppModel::class.java.declaredMethods.first { it.name == "waitFor" }.apply { isAccessible = true }
        var got: ActionState? = null
        waitFor.invoke(app.model, "x1", false, null, { a: ActionState -> got = a })
        app.tick(80)
        assertNull("24 s", got)
        app.tick(6)
        assertEquals(PendingCommands.NO_CONFIRMATION, got?.text)
        assertEquals(Level.BAD, got?.level)
        assertFalse(got!!.busy)
    }

    @Test fun muteCallsOffWhatHasNotBegun() {
        val results = mutableListOf<SoundPlayer.Result>()
        val player = SoundPlayer(context) {}
        player.style = BeepStyle.DUCK
        player.onResult = { results += it }
        assertNull(player.play(SoundKind.CHIME))
        assertNull(player.play(SoundKind.URGENT, test = true))
        player.cancelWaiting("muted by the speaker button")
        assertEquals("the alert only, not the test", listOf(SoundKind.CHIME), results.map { it.kind })
        assertTrue(results[0].cancelled && !results[0].played)
        ShadowLooper.idleMainLooper(5, java.util.concurrent.TimeUnit.SECONDS)
        assertEquals(listOf(SoundKind.CHIME, SoundKind.URGENT), results.map { it.kind })
    }

    @Test fun theWelcomePageEndsWithAWayToThePi() {
        val app = TestApp(FirstStart.Step.WELCOME)
        app.linked()
        assertNull(app.model.firstStep)
        val later = TestApp(FirstStart.Step.LANGUAGE)        // the link is already there from before
        later.model.finishFirstStep()
        assertNull(later.model.firstStep)
    }

    @Test fun anUpdateNeverBringsTheFirstStartBack() {
        val welcome = FirstStart.Step.WELCOME.name
        assertNotNull(FirstStart.decide(welcome, emptyList(), emptyList(), 1, 1, 1))
        assertNull(FirstStart.decide(welcome, emptyList(), emptyList(), 1, 2, 1))
        assertEquals(FirstStart.Step.LANGUAGE, FirstStart.decide(null, emptyList(), listOf("language", "languageHandedOver"), 1, 1))
    }

    @Test fun aLanguageChosenBeforeAndroid13IsHandedOverOnce() {
        Store(context).prefs.edit().putString("language", "nl").commit()
        Lang.start(context)
        assertEquals("nl", Lang.code)
        val manager = context.getSystemService(LocaleManager::class.java)
        assertEquals("nl", manager.applicationLocales.toLanguageTags())
        manager.applicationLocales = LocaleList.getEmptyLocaleList()      // put back in Android's settings: that counts
        Lang.start(context)
        assertNull(Lang.chosen)
    }

    @Test fun theSameNoteTwiceKeepsTheForm() {
        val app = TestApp().linked()
        app.report()
        compose.setContent { Shown(app) }
        for (again in listOf(false, true)) {
            compose.runOnIdle { openAddNote(app.nav, app.model) }
            compose.waitForIdle()
            tap("Police"); tap("Save")
            assertEquals(again, app.nav.sheet != null)
            assertEquals(again, shown("Already noted a moment ago"))
        }
        assertEquals(1, app.model.sightings.size)
    }

    @Test fun aRecordShowsItselfAndAChannelShowsNow() {
        val app = TestApp().linked()
        app.report(listOf(ChannelRow(119, 382.9875, 47.0, 0.3, 1, false)), listOf(MatchRow("m1", 119, 47.0, 0.3)))
        app.report(listOf(ChannelRow(119, 382.9875, 21.0, 0.3, 2, false)))
        compose.setContent { Shown(app) }
        compose.runOnIdle { openReading(app.nav, app.model, 119, app.model.alerts.first().id) }
        compose.waitForIdle()
        assertTrue(shown("Level with your settings") && shown("47 dB") && !shown("Bursts in the last minute"))
        compose.runOnIdle { openReading(app.nav, app.model, 119) }
        compose.waitForIdle()
        assertTrue(shown("Bursts in the last minute") && !shown("Level with your settings"))
        compose.runOnIdle { openReading(app.nav, app.model, 77) }
        compose.waitForIdle()
        assertTrue(shown("No recent signal"))
    }

    @Test fun anotherLanguageClosesWhatLiesOverThePage() {
        val app = TestApp().linked()
        app.report()
        app.nav.go(Tab.HISTORY)
        app.nav.historyNotes = true
        compose.setContent { Shown(app) }
        compose.runOnIdle { openAddNote(app.nav, app.model) }
        compose.waitForIdle()
        compose.runOnIdle { Lang.useTable("nl", emptyMap()) }
        compose.waitForIdle()
        assertNull(app.nav.sheet)
        assertTrue(app.nav.historyNotes && app.model.tab == Tab.HISTORY)
    }

    @Test fun noLevelReachesAboveUrgent() {
        val app = TestApp().linked()
        app.model.updateSettings { it.copy(yellow = 12.0, red = 60.0, urgentLevel = 50.0) }        // as a server may set them
        app.nav.go(Tab.SETTINGS)
        app.nav.push("levels")
        compose.setContent { Shown(app) }
        compose.waitForIdle()
        assertTrue(shown("12 to under 50 dB · no chime"))
        assertFalse(shown("may chime"))
    }

    @Test fun whatTheOldAppSaidIsStillSaid() {
        val app = TestApp().linked()
        app.model.updateSettings { it.copy(quiet = true) }
        val ok = listOf("Receiver", "ok", "found")
        fun report(vararg rows: List<String>) {
            app.report(listOf(ChannelRow(119, 382.9875, 41.0, 0.3, 4, false, radios = 3, sinceS = 130.0)),
                check = nl.slot17.core.DoctorReport(rows.toList(), 9.0))
        }
        report(ok)
        compose.setContent { Shown(app) }
        compose.waitForIdle()
        val banner = "Fewer chimes: from 35 dB. Urgent beeps unchanged."
        assertTrue(shown(banner))
        assertTrue(readings(app.model).first().spoken.contains("3 idle radios"))
        compose.runOnIdle { app.model.setMuted(true) }
        compose.waitForIdle()
        assertTrue(shown(banner))
        compose.runOnIdle { openReading(app.nav, app.model, 119) }
        compose.waitForIdle()
        assertTrue(shown("Idle radio") && shown("Bursts in the last minute"))
        assertTrue(issues(app.model).none { it.icon == "bad" || it.title == "Receiver" })
        report(ok, listOf("Clock", "note", "not set"))
        assertEquals(Level.WARN, issues(app.model).single { it.title == "Clock" }.level)
        report(listOf("Clock", "note", "not set"), listOf("Storage", "PROBLEM", "full"))
        assertEquals(listOf("Storage"), issues(app.model).map { it.title }.filter { it in setOf("Clock", "Storage") })
    }

    @Test fun aFailedSoundTestIsMarkedBad() {
        val app = TestApp().linked()
        context.getSystemService(android.media.AudioManager::class.java).mode = android.media.AudioManager.MODE_IN_CALL
        app.model.test(SoundKind.CHIME)
        assertFalse(app.model.soundTestOK)
        app.nav.go(Tab.SETTINGS, "sounds")
        compose.setContent { Shown(app) }
        compose.waitForIdle()
        assertTrue(shown("Test not played"))
    }

    @Test fun errorsNameNoAddress() {
        assertEquals("server not found", errorWords(java.net.UnknownHostException("Unable to resolve host \"my.server\"")))
        assertEquals("the server answered 503", errorWords(HttpStatus(503)))
        ShadowSystemClock.advanceBy(Duration.ofMillis(1))
    }
}
