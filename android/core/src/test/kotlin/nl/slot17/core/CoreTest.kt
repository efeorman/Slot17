package nl.slot17.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun message(boot: String = "b1", seq: Int, mono: Double, state: String = "running", age: Double? = 0.1) =
    ServerMessage(boot, seq, mono, age,
        PiState(source = "pi", session = "s1", snapshotAge = 0.2, detector = DetectorState(state, windows = 10),
            channels = emptyList(), matches = emptyList()))

class FmtTest {
    @Test fun roundsLikeSwift() {
        assertEquals("0.2", Fmt.fixed(0.25, 1))   // exact tie: to even
        assertEquals("0.3", Fmt.fixed(0.35, 1))   // stored as 0.34999…; Java's String.format would say 0.4
        assertEquals("15.2", Fmt.fixed(15.25, 1)) // exact tie in binary: to even, as printf does
        assertEquals("2", Fmt.fixed(2.5, 0))
        assertEquals("4", Fmt.fixed(3.5, 0))
        assertEquals("-0.0", Fmt.fixed(-0.04, 1))
        assertEquals("22", Fmt.fixed(22.0, 0))
    }

    @Test fun roundAwayFromZero() {
        assertEquals(3.0, Fmt.roundAway(2.5))
        assertEquals(-3.0, Fmt.roundAway(-2.5))
        assertEquals(2.0, Fmt.roundAway(2.4))
    }
}

class SseTest {
    @Test fun splitsAcrossChunks() {
        val p = SseParser()
        assertEquals(emptyList(), p.feed("data: {\"a\":".toByteArray()))
        assertEquals(listOf("{\"a\":1}"), p.feed("1}\n\n: keepalive\n\ndata:x\ndata: y\n\n".toByteArray()).take(1))
        val q = SseParser()
        assertEquals(listOf("x\ny"), q.feed("event: m\ndata:x\ndata: y\n\n".toByteArray()))
    }

    @Test fun skipsInvalidUtf8() {
        val p = SseParser()
        assertEquals(listOf("ok"), p.feed(byteArrayOf(100, 97, 116, 97, 58, -1, 10, 10) + "data: ok\n\n".toByteArray()))
    }
}

class LinkTrackerTest {
    @Test fun ordersAndRefuses() {
        val t = LinkTracker()
        assertEquals(LinkTracker.Acceptance.FRESH_AND_NEW_SCOPE, t.accept(message(seq = 1, mono = 10.0), 100.0))
        assertEquals(LinkTracker.Acceptance.REFUSED, t.accept(message(seq = 0, mono = 11.0), 100.1), "older seq")
        assertEquals(LinkTracker.Acceptance.REPEATED, t.accept(message(seq = 1, mono = 12.0), 100.2), "repeat of the same push")
        assertEquals(LinkTracker.Acceptance.FRESH, t.accept(message(seq = 2, mono = 13.0), 100.3))
        assertEquals(LinkTracker.Acceptance.REFUSED, t.accept(message(boot = "b2", seq = 1, mono = 1.0), 100.4),
            "a new server boot needs a clock sample first")
    }

    @Test fun liveOnlyWithAClockSample() {
        val t = LinkTracker()
        t.accept(message(seq = 1, mono = 10.0), 100.0)
        assertFalse(t.live(100.0), "no timing sample yet")
        assertTrue(t.mayHoldMatches(100.0))
        t.applyProbe(message(seq = 2, mono = 10.5), begin = 100.4, end = 100.5)
        assertTrue(t.live(100.6))
        assertTrue(t.carAge(100.6) < 1.0)
        assertFalse(t.live(100.6 + LinkTracker.LINK_LOST + 1), "nothing received for too long")
    }

    /** One slow request used to make everything look seconds older, for the next 10 s. */
    @Test fun aSlowTimingSampleDoesNotReplaceABetterOne() {
        val t = LinkTracker()
        t.applyProbe(message(seq = 1, mono = 1000.0), begin = 10.0, end = 10.1)
        val before = t.clock!!.upper
        t.applyProbe(message(seq = 2, mono = 1013.0), begin = 20.0, end = 23.1)        // 3 s to get there
        assertEquals(before + 0.013, t.clock!!.upper, 1e-6)
        assertEquals(23.1, t.clock!!.at, 1e-9, "it still counts as a fresh sample")
        t.applyProbe(message(seq = 3, mono = 1023.0), begin = 33.0, end = 33.05)       // a quicker one tightens it
        assertEquals(990.0, t.clock!!.upper, 1e-6)
        // The phone's clock stood still for 60 s: the old bound would make old data look new.
        t.applyProbe(message(seq = 4, mono = 1093.0), begin = 43.0, end = 43.1)
        assertEquals(1050.0, t.clock!!.upper, 1e-6)
    }

    @Test fun aSilentStreamIsAskedAround() {
        assertFalse(LinkTracker.hedge(silent = 2.2, sinceProbe = 5.0), "the server sends every 2 s")
        assertTrue(LinkTracker.hedge(silent = 2.6, sinceProbe = 5.0))
        assertFalse(LinkTracker.hedge(silent = 8.0, sinceProbe = 1.0), "one at a time")
    }

    @Test fun streamsThatBringNothingAreOpenedLessAndLess() {
        assertFalse(LinkTracker.mayReopen(2.0, 60.0, 0))
        assertTrue(LinkTracker.mayReopen(2.6, 60.0, 0), "it worked until now")
        assertTrue(LinkTracker.mayReopen(2.6, 2.6, 1))
        assertFalse(LinkTracker.mayReopen(4.0, 4.0, 2))
        assertTrue(LinkTracker.mayReopen(5.1, 5.1, 2))
        assertFalse(LinkTracker.mayReopen(19.0, 19.0, 9))
        assertTrue(LinkTracker.mayReopen(20.1, 20.1, 9))
    }

    /** A gap longer than the clock sample lasts: what the stream then brings first waits for a new sample. */
    @Test fun matchesWaitForANewSampleAfterALongGap() {
        val t = LinkTracker()
        t.applyProbe(message(seq = 1, mono = 1000.0), begin = 10.0, end = 10.1)
        assertFalse(t.mayHoldMatches(11.0), "timed")
        assertEquals(LinkTracker.Acceptance.FRESH, t.accept(message(seq = 2, mono = 1040.0), 50.0))
        assertFalse(t.live(50.0))
        assertTrue(t.mayHoldMatches(50.0))
        t.applyProbe(message(seq = 2, mono = 1040.1), begin = 50.05, end = 50.15)
        assertTrue(t.live(50.2))
        assertFalse(t.mayHoldMatches(57.0), "nothing received for too long")
    }

    /** 1.8.0: with both routes fresh, Bluetooth's data comes straight from the car computer and goes first. */
    @Test fun bluetoothGoesFirstWhileItsDataIsFresh() {
        assertTrue(LinkTracker.bluetoothFirst(true, 1.2, serverFresh = true), "both fresh")
        assertTrue(LinkTracker.bluetoothFirst(true, LinkTracker.BLUETOOTH_FIRST_WITHIN, serverFresh = true))
        assertFalse(LinkTracker.bluetoothFirst(true, 6.0, serverFresh = true), "a stalled radio link")
        assertTrue(LinkTracker.bluetoothFirst(true, 6.0, serverFresh = false), "nothing fresher")
        assertFalse(LinkTracker.bluetoothFirst(false, 0.5, serverFresh = true), "no running detector over it")
        assertFalse(LinkTracker.bluetoothFirst(false, 0.5, serverFresh = false))
    }
}

class StatusTest {
    private val s = AlertSettings()

    @Test fun aircraftChannels() {
        // ECC/DEC/(06)05: 384.750-385.000 MHz is channels 190-199 on the grid (1.8.0).
        val air = (0 until 200).filter { ch -> (380.0125 + ch * 0.025).let { it >= 384.75 - 1e-9 && it < 385.0 } }
        assertEquals(air, (0 until 200).filter { Aircraft.isAir(it) })
        assertEquals(190..199, Aircraft.channels)
        assertTrue(MeterRow(190, 384.7625, 30.0, 1.0, 1, false).air)
        assertFalse(MeterRow(189, 384.7375, 30.0, 1.0, 1, false).air)
        assertFalse(Aircraft.isAir(null))
    }

    @Test fun meters() {
        assertEquals(0, Meters.level(null))
        assertEquals(1, Meters.level(6.5))
        assertEquals(9, Meters.level(49.9))
        assertEquals(10, Meters.level(50.0))
        assertEquals(MeterColour.RED, Meters.colour(35.0, s))
        assertEquals(MeterColour.YELLOW, Meters.colour(34.9, s), "the chime level is the server's 35 dB by default")
        assertEquals(MeterColour.YELLOW, Meters.colour(12.0, s))
        assertEquals(MeterColour.WEAK, Meters.colour(11.9, s))
        assertEquals(MeterColour.YELLOW, Meters.colour(25.0, s.copy(quiet = true)))
        val rows = listOf(MeterRow(1, 380.0, 40.0, 20.0, 1, false), MeterRow(2, 380.0, 10.0, 5.0, 1, false),
            MeterRow(3, 380.0, 30.0, 3.0, 1, false), MeterRow(4, 380.0, 60.0, 61.0, 1, false))
        assertEquals(listOf(3, 2, 1), Meters.pick(rows).map { it.ch })
    }

    /** 1.13.0: idle radios show from 10 dB, and a weak one never takes a match's place. */
    @Test fun aWeakIdleRadioComesAfterEveryMatch() {
        fun row(ch: Int, db: Double, age: Double, standby: Boolean) = MeterRow(ch, 380.0, db, age, 1, false, standby = standby)
        assertEquals(listOf(3, 4, 2, 1, 5), Meters.pick(listOf(row(1, 24.9, 1.0, true), row(2, 11.0, 50.0, false),
            row(3, 25.0, 2.0, true), row(4, 12.0, 1.0, false), row(5, 14.0, 1.0, true))).map { it.ch })
    }

    @Test fun words() {
        assertEquals("never", Format.ago(Double.POSITIVE_INFINITY))
        assertEquals("now", Format.ago(0.5))
        assertEquals("3 s ago", Format.ago(2.5))
        assertEquals("2 min ago", Format.ago(90.0))
        assertEquals("1 h 5 min", Format.duration(3900.0))
        assertEquals("895fda1; an update installs at the next start", Format.software(UpdateState("staged", "895fda1c0ffee")))
    }

    @Test fun headline() {
        val t = LinkTracker()
        assertEquals("Not set up", StatusBuilder.headline(t, 0.0, null, hasCredentials = false).title)
        assertEquals("Waiting for the car computer", StatusBuilder.headline(t, 0.0, null, hasCredentials = false, bluetoothSetUp = true).title)
        assertEquals("Connecting…", StatusBuilder.headline(t, 0.0, null, true).title)
        t.accept(message(seq = 1, mono = 10.0), 100.0)
        t.applyProbe(message(seq = 2, mono = 10.5), begin = 100.4, end = 100.5)
        val h = StatusBuilder.headline(t, 100.6, 1.23, true)
        assertEquals(Level.OK, h.level)
        assertEquals("Delay up to 1.3 s after the burst", h.detail)
        assertEquals(listOf("Connected", "Connected", "Running", "No fault"), StatusBuilder.chain(t, 100.6, true).map { it.detail })
    }
}

class RemoteConfigTest {
    @Test fun builtInSoundsAreValid() {
        for (kind in SoundKind.entries) assertNull(kind.builtIn.problem, kind.name)
        val samples = SoundSynth.render(SoundKind.CHIME.builtIn)
        assertEquals(0.65f, samples.maxOf { kotlin.math.abs(it) }, 1e-4f)
    }

    @Test fun problemsAndApply() {
        val (version, config) = assertNotNull(RemoteConfig.decode(
            """{"version":"v7","config":{"rules":{"red_db":25,"yellow_db":30},"sounds":{"beep":{"wav":"x.wav"}},
               "display":{"chime_colour":"#22CC44"}}}"""))
        assertEquals("v7", version)
        assertTrue("yellow_db above red_db" in config.problems)
        assertTrue("unknown sound beep" in config.problems)
        assertTrue("chime_colour is green, which reads as safe" in config.problems)
        val applied = AlertSettings().apply(config)
        assertEquals(25.0, applied.red)
        assertEquals(25.0, applied.yellow, "yellow never above red")
        val mine = AlertSettings(red = 20.0, overrides = setOf("red")).apply(config)
        assertEquals(20.0, mine.red, "the operator's own value stays")
    }
}

class LinksTest {
    @Test fun parse() {
        assertEquals(ServerLink("http://1.2.3.4:5732", "abcdefgh_-12"), ServerLink.parse("  http://1.2.3.4:5732/?key=abcdefgh_-12 \n"))
        assertEquals(ServerLink("https://k7f2q.slot17.cloud", "abcdefgh"), ServerLink.parse("HTTPS://k7f2q.slot17.cloud?key=abcdefgh"))
        assertNull(ServerLink.parse("http://host/?key=short"))
        assertNull(ServerLink.parse("ftp://host/?key=abcdefghij"))
        assertNull(ServerLink.parse("http://host/?key=abc%20defghij"))
        assertNull(ServerLink.parse("not a link"))
    }

    @Test fun marks() {
        val alerts = listOf(AlertRecord("a", 1_000, 5, 55.0, 1.0, SoundKind.URGENT, ""), AlertRecord("b", 50_000, 6, 30.0, 1.0, SoundKind.CHIME, ""))
        val sightings = listOf(Sighting("s1", Sighting.Label.POLICE, "", 20_000, Sighting.Phase.SAVED, "", false),
            Sighting("s2", Sighting.Label.FIRE, "", 400_000, Sighting.Phase.SAVED, "", false))
        val m = MarkSummary.make(alerts, sightings, 120.0)
        assertEquals(MarkSummary.Row(1, 1, 0), m.urgent)
        assertEquals(MarkSummary.Row(1, 0, 0), m.chime)
        assertEquals(2, m.vehiclesMarked)
        assertEquals(1, m.vehiclesWithoutSound)
        assertTrue(Sighting.isRepeat(Sighting.Label.POLICE, 22_000, sightings))
        assertFalse(Sighting.isRepeat(Sighting.Label.POLICE, 24_000, sightings))
    }
}

class NoticesTest {
    @Test fun versions() {
        assertTrue(Updates.isNewer("1.10.0", "1.9.0"))
        assertFalse(Updates.isNewer("1.2.9", "1.2.9"))
        assertEquals("1.6.2", Updates.newer("1.6.2", "1.6.1"))
        assertNull(Updates.newer("1.6.2", ""))
        assertEquals("app 1.6.2 and car computer software 1.3.0", Updates.announcement("1.6.2", "1.3.0"))
    }

    @Test fun faultEpisode() {
        val f = FaultNotices()
        val degraded = FaultNotices.Input("degraded", listOf("sample loss"))
        assertEquals("Slot17: sample loss", f.step(degraded, 0.0)?.title)
        assertNull(f.step(degraded, 70.0), "same fault: no reminder")
        assertNull(f.step(FaultNotices.Input("starting"), 140.0), "starting neither clears nor reports")
        assertEquals("Slot17: running normally again", f.step(FaultNotices.Input("running"), 200.0)?.title)
        assertNull(f.step(FaultNotices.Input("stopped", expectingSilence = true), 300.0))
        assertNull(f.step(FaultNotices.Input(null, receiverQuiet = true), 400.0), "no fresh data: no notice")
    }
}

/** The standby pip (1.12.0), as StandbyTickerTests in AlertEngineTests.swift. */
class StandbyTickerTest {
    private fun row(ch: Int = 184, age: Double, radios: Int = 1, trend: String? = "steady", standby: Boolean = true) =
        MeterRow(ch, 384.6125, 20.0, age, 1, false, standby = standby, radios = radios, trend = trend)

    @Test
    fun offNeverSounds() {
        val t = StandbyTicker()
        for (step in 0 until 168) {
            val now = step * 0.25
            assertFalse(t.step(listOf(row(age = now % 4.08)), StandbySound.OFF, now))
        }
    }

    private fun marked(ch: Int = 184, mark: Double?, standby: Boolean = true) = row(ch, age = 0.2, standby = standby).copy(pulseAge = mark)

    @Test
    fun onePipForEachMarkedPulseAndNoneForTheRest() {
        val t = StandbyTicker()
        val on = StandbySound.STRONG_NEW
        for (step in 0 until 40) assertFalse(t.step(listOf(marked(mark = 999.0)), on, step * 0.25), "no pip-worthy pulse")
        assertTrue(t.step(listOf(marked(mark = 0.4)), on, 10.0), "the car computer marked a pulse")
        assertFalse(t.step(listOf(marked(mark = 0.9)), on, 10.5), "the same mark later")
        assertFalse(t.step(listOf(marked(mark = 4.5)), on, 14.0))
        assertTrue(t.step(listOf(marked(mark = 0.1)), on, 75.0), "a new mark a minute later")
        assertFalse(t.step(listOf(marked(mark = 14.0)), on, 89.0), "too old to be news")
        assertFalse(t.step(listOf(marked(mark = null)), on, 90.0), "no mark at all")
        assertTrue(StandbyTicker().step(listOf(marked(mark = 2.6)), on, 0.0), "over Bluetooth up to 2 s late")
    }

    @Test
    fun aNewMarkAfterAGapInTheConnectionStillPips() {
        val t = StandbyTicker()
        assertTrue(t.step(listOf(marked(mark = 0.5)), StandbySound.STRONG_NEW, 0.0))
        assertFalse(t.step(listOf(marked(mark = 1.3)), StandbySound.STRONG_NEW, 1.0), "the same mark, a push late")
        assertTrue(t.step(listOf(marked(mark = 0.5)), StandbySound.STRONG_NEW, 70.0), "nothing heard for 69 s, then its next mark")
    }

    @Test
    fun switchingTheSoundOnNeverPipsForRadiosAlreadyShown() {
        val t = StandbyTicker()
        assertFalse(t.step(listOf(marked(mark = 0.5)), StandbySound.OFF, 0.0))
        assertFalse(t.step(listOf(marked(mark = 1.5)), StandbySound.STRONG_NEW, 1.0))
    }

    @Test
    fun twoMarksTogetherGiveOnePipAndAnOlderCarComputerNone() {
        val t = StandbyTicker()
        assertTrue(t.step(listOf(marked(60, mark = 0.2)), StandbySound.STRONG_NEW, 1.0))
        assertFalse(t.step(listOf(marked(60, mark = 0.45), marked(61, mark = 0.1)), StandbySound.STRONG_NEW, 1.25), "one pip for both")
        assertTrue(t.step(listOf(marked(61, mark = 0.1, standby = false)), StandbySound.STRONG_NEW, 80.0), "a channel in use counts too")
        assertEquals(StandbySound.OFF, StandbySound.effective(StandbySound.STRONG_NEW, "1.11.0"))
        assertEquals(StandbySound.OFF, StandbySound.effective(StandbySound.STRONG_NEW, null))
        assertEquals(StandbySound.STRONG_NEW, StandbySound.effective(StandbySound.STRONG_NEW, "1.12.0"))
        assertEquals(StandbySound.STRONG_NEW, StandbySound.effective(StandbySound.STRONG_NEW, "1.13.2"))
    }

    private fun close(ch: Int = 184, mark: Double, close: Double?) = marked(ch, mark = mark).copy(closeAge = close)

    /** 1.13.0: a pulse of 50 dB marks close_age_s with pulse_age_s, new radio or not. */
    @Test
    fun aVeryCloseRadioGivesTheDoublePipAndVeryCloseOnlyThat() {
        val t = StandbyTicker()
        assertNull(t.sound(listOf(close(mark = 0.5, close = 999.0)), StandbySound.VERY_CLOSE, 0.0), "a strong new radio: silent")
        assertEquals(SoundKind.STANDBY_CLOSE, t.sound(listOf(close(mark = 0.5, close = 0.5)), StandbySound.VERY_CLOSE, 8.0))
        assertNull(t.sound(listOf(close(mark = 1.0, close = 1.0)), StandbySound.VERY_CLOSE, 8.5), "the same mark later")
        val s = StandbyTicker()
        assertEquals(SoundKind.STANDBY, s.sound(listOf(close(mark = 0.5, close = 999.0)), StandbySound.STRONG_NEW, 0.0))
        assertEquals(SoundKind.STANDBY_CLOSE, s.sound(listOf(close(mark = 0.5, close = 0.5)), StandbySound.STRONG_NEW, 8.0))
        assertEquals(SoundKind.STANDBY, s.sound(listOf(close(mark = 0.5, close = 8.5)), StandbySound.STRONG_NEW, 70.0),
            "a new radio after a very close one: the plain pip")
        assertNull(StandbyTicker().sound(listOf(close(mark = 0.5, close = 0.5)), StandbySound.OFF, 0.0))
        assertEquals(StandbySound.VERY_CLOSE, ProtocolJson.decodeFromString(AlertSettings.serializer(),
            "{\"standbySound\": \"Very close\"}").standbySound)
        assertNull(SoundKind.STANDBY_CLOSE.builtIn.problem)
        assertTrue(SoundKind.STANDBY_CLOSE.builtIn.peak < SoundKind.CALL.builtIn.peak, "softer than every alert")
    }

    @Test
    fun settingsSavedBeforeItHaveNoStandbySoundAndThePipIsSoft() {
        assertEquals(StandbySound.OFF, ProtocolJson.decodeFromString(AlertSettings.serializer(), "{}").standbySound)
        for (old in listOf("New radio", "Every pulse")) {
            val chosen = ProtocolJson.decodeFromString(AlertSettings.serializer(), "{\"standbySound\": \"$old\"}")
            assertEquals(StandbySound.STRONG_NEW, chosen.standbySound, old)
        }
        assertEquals(StandbySound.OFF, ProtocolJson.decodeFromString(AlertSettings.serializer(), "{\"standbySound\": \"Loud\"}").standbySound)
        assertTrue(ProtocolJson.encodeToString(AlertSettings.serializer(), AlertSettings(standbySound = StandbySound.STRONG_NEW))
            .contains("\"standbySound\":\"Strong new radio\""))
        assertNull(SoundKind.STANDBY.builtIn.problem)
        assertTrue(SoundKind.STANDBY.builtIn.peak < SoundKind.CALL.builtIn.peak, "softer than every alert")
    }

    @Test
    fun theCompactFramesStandbyKeepsTheRadiosFromTheWholeState() {
        val compact = listOf(ChannelRow(184, 384.6125, 21.4, 0.2, 1, false, standby = true),
            ChannelRow(60, 381.5125, 30.0, 0.1, 4, false, standby = false))
        val whole = listOf(ChannelRow(184, 384.6125, 19.0, 2.0, 1, false, standby = true, radios = 2, trend = "rising",
            sinceS = 75.0, pulses60 = 12, pulseAge = 2.0),
            ChannelRow(60, 381.5125, 30.0, 1.0, 4, false, standby = false, radios = 1, pulseAge = 1.5))
        val merged = BluetoothFeed.withStandby(compact, whole, 0.5)
        assertEquals(2.5, merged[0].pulseAge, "only the whole state's mark, aged to the frame (1.12.0)")
        assertEquals(2.0, merged[1].pulseAge, "in use: the whole state's, aged to the frame")
        assertEquals(2, merged[0].radios)
        assertEquals("rising", merged[0].trend)
        assertEquals(21.4, merged[0].strength)
        assertNull(BluetoothFeed.withStandby(compact, emptyList())[0].radios)
    }
}
