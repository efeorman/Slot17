package nl.slot17.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecordsTest {
    @Test fun demoRecordsAreDropped() {
        val a = AlertRecord("m1", 1, 119, 40.0, 0.3, null, "")
        assertEquals(listOf(a), Demo.alerts(listOf(a.copy(id = "demo/7"), a)))
        val n = Sighting("n1", Sighting.Label.POLICE, "", 1, Sighting.Phase.SAVED, "Saved on the Pi", false)
        assertEquals(listOf(n), Demo.notes(listOf(n.copy(id = "demo/8"), n.copy(id = "old", detail = Demo.NOTE), n)))
    }

    @Test fun aLogLeavesWithoutPlaces() {
        val place = Place(52.370216, -4.895168, 97.0, 5.0).noteText
        assertEquals("sighting: police place saved", LogExport.withoutPlaces("sighting: police at $place"))
        assertEquals("x place saved", LogExport.withoutPlaces("x lon=4.895168"))
        assertEquals("nothing here", LogExport.withoutPlaces("nothing here"))
    }

    @Test fun aNewServerGetsNothingFromBeforeItsLink() {
        val log = "2027-01-01 10:00:00.000Z old\nmore of old\n2027-01-01 11:00:00.000Z new\nzz lat=1.0;lon=2.0\n"
        assertEquals("2027-01-01 11:00:00.000Z new\nzz place saved\n", LogExport.clean(log, "2027-01-01 10:30:00.000Z"))
        assertEquals("", LogExport.clean(log, "2027-01-01 12:00:00.000Z"))
    }

    @Test fun aCommandWithoutAnAnswerEnds() {
        val p = PendingCommands()
        p.sent("a", true, 0.0)
        assertTrue(p.waitsForBluetooth("a"))
        assertEquals(emptyList(), p.due(7.9))
        assertEquals(listOf<PendingCommands.Step>(PendingCommands.Step.FallBack("a")), p.due(8.0))
        assertEquals(emptyList(), p.due(9.0))
        p.heard("a", false)                           // a word, not the last one
        assertEquals(emptyList(), p.due(24.0))
        assertEquals(listOf<PendingCommands.Step>(PendingCommands.Step.GiveUp("a")), p.due(25.0))
        assertFalse(p.waits("a"))
        p.sent("b", false, 0.0, long = true); p.heard("b", false)
        assertFalse(p.waits("b"), "a package shows its own progress")
        p.sent("c", true, 0.0); p.clear()
        assertEquals(emptyList(), p.due(100.0))
    }

    @Test fun noWordMakesTheWaitLonger() {
        val p = PendingCommands()
        p.sent("a", true, 0.0)
        p.heard("a", false); p.heard("a", false)       // pending, then sent
        assertEquals(emptyList(), p.due(24.9), "no second sending either")
        assertEquals(listOf<PendingCommands.Step>(PendingCommands.Step.GiveUp("a")), p.due(25.0))
    }

    @Test fun theSetupCheckMayTakeLonger() {
        val p = PendingCommands()
        p.sent("a", true, 0.0, limit = PendingCommands.limit("doctor"))
        p.due(8.0); p.resent("a", 8.0)
        assertEquals(emptyList(), p.due(97.9), "the longer wait stays after the second route")
        assertEquals(listOf<PendingCommands.Step>(PendingCommands.Step.GiveUp("a")), p.due(98.0))
        assertEquals(25.0, PendingCommands.limit("poweroff"))
    }

    @Test fun aFileMayTakeLonger() {
        val p = PendingCommands()
        p.sent("a", true, 0.0)
        for (t in 5..80) p.fileComing("a", t.toDouble())     // said again in every state
        p.heard("a", false)
        assertEquals(emptyList(), p.due(94.9))
        assertEquals(1, p.due(95.0).size)
        p.fileComing("a", 96.0); assertFalse(p.waits("a"))
    }

    @Test fun aPiThatCameBackIsNotSwitchedOff() {
        val e = ExpectedStop()
        e.asked(0.0)
        e.step(true, "running", emptyList(), 5.0); assertTrue(e.expected, "not gone yet")
        e.step(false, null, emptyList(), 6.0); e.step(true, "running", emptyList(), 8.0); assertTrue(e.expected, "only a gap in the connection")
        e.step(false, null, emptyList(), 20.0); assertTrue(e.expected)
        e.step(true, "running", emptyList(), 40.0); assertFalse(e.expected)
        e.asked(100.0); e.step(false, "stale", emptyList(), 110.0); assertFalse(e.expected, "stalled, not stopped")
        e.asked(200.0); e.step(false, null, emptyList(), 220.0); e.step(false, "stopped", emptyList(), 230.0); assertTrue(e.expected)
    }

    @Test fun theWaitStartsAgainWithTheServer() {
        val p = PendingCommands()
        p.sent("a", true, 0.0, long = true)
        assertEquals(1, p.due(8.0).size)
        p.resent("a", 8.0)
        assertEquals(emptyList(), p.due(32.9))
        assertFalse(p.waitsForBluetooth("a"))
        p.heard("a", false)
        assertFalse(p.waits("a"), "still a package")
        p.resent("gone", 1.0); assertFalse(p.waits("gone"))
    }

    @Test fun onlyAStopThatWasAskedForIsExpected() {
        val e = ExpectedStop()
        e.asked(0.0)
        e.step(true, "running", emptyList(), 5.0); assertTrue(e.expected)
        e.step(false, null, emptyList(), 30.0); assertTrue(e.expected, "gone as asked")
        e.step(true, "running", emptyList(), 61.0); assertFalse(e.expected, "it runs on: nothing came of it")
        e.asked(100.0); e.failed(); assertFalse(e.expected)
        e.asked(200.0); e.step(true, "stopped", listOf("sample loss"), 205.0); assertFalse(e.expected, "another reason")
        e.step(true, "stopped", emptyList(), 206.0); assertTrue(e.expected)
    }

    @Test fun aStopWithAReasonIsAnnounced() {
        assertNull(FaultNotices().step(FaultNotices.Input("stopped", expectingSilence = true), 100.0))
        assertNotNull(FaultNotices().step(FaultNotices.Input("stopped", listOf("sample loss"), expectingSilence = true), 100.0))
    }

    @Test fun theSlidersHoldEveryLevelAServerMaySet() {
        for (y in 0..80) for (r in maxOf(5, y)..80) {
            val s = AlertSettings(yellow = y.toDouble(), red = r.toDouble())
            assertTrue(s.yellow in LevelRange.medium(s), "medium $y $r")
            assertTrue(s.red in LevelRange.strong(s), "strong $y $r")
        }
    }

    @Test fun theNoteWindowIsAChangeOfOnesOwn() {
        assertEquals(setOf("summaryWindow"), AlertSettings.changedKeys(AlertSettings(), AlertSettings(summaryWindow = 60.0)))
    }
}
