package nl.slot17.core

import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import org.junit.Test

/** A beep the phone accepted and then never made heard: its pauses must not silence the next one. As on the iPhone. */
class SoundFailedTest {
    private val engine = AlertEngine()
    private val newest = HashMap<SoundKind, Int>()
    private fun failed(kind: SoundKind) = engine.soundFailed(newest[kind] ?: 0)

    private fun step(id: String, now: Double, db: Double, ch: Int = 1, call: Boolean = false): AlertDecision.Outcome {
        val match = ProtocolJson.decodeFromString(MatchRow.serializer(),
            """{"id":"$id","ch":$ch,"strength_db":$db,"age_s":1.0,"call":$call}""")
        engine.ingest(listOf(match), null, emptyList(), "s")
        return engine.flush(AlertEngine.Context(now = now, live = true, mayHold = false, scope = "s", settings = AlertSettings(),
            armed = true, audioProblem = null, mutedUntil = 0.0, age = { it.match.age }, play = { newest[it] = engine.token; null })).single().outcome
    }

    private val chime = AlertDecision.Outcome.Played(SoundKind.CHIME)
    private val urgent = AlertDecision.Outcome.Played(SoundKind.URGENT)
    private val callTone = AlertDecision.Outcome.Played(SoundKind.CALL)

    @Test
    fun anUnheardBeepGivesItsPausesBack() {
        assertEquals(chime, step("a", 100.0, 40.0))
        failed(SoundKind.CHIME)
        assertEquals(chime, step("b", 101.0, 40.0), "not 30 s later")
        assertNotEquals<Any>(chime, step("c", 102.0, 40.0), "this one was heard")
        assertEquals(urgent, step("d", 200.0, 57.0))
        failed(SoundKind.URGENT)
        assertEquals(urgent, step("e", 200.5, 57.0))
        assertEquals(callTone, step("f", 300.0, 20.0, ch = 7, call = true))
        failed(SoundKind.CALL)
        assertEquals(callTone, step("g", 301.0, 20.0, ch = 7, call = true))
    }

    @Test
    fun earlierPausesAndOtherKindsStay() {
        assertEquals(chime, step("a", 100.0, 40.0, ch = 1))
        assertEquals(urgent, step("b", 101.0, 57.0, ch = 2))
        failed(SoundKind.URGENT)
        assertNotEquals<Any>(chime, step("c", 103.0, 40.0, ch = 3), "the chime of 100 was heard")
        assertEquals(chime, step("d", 107.0, 40.0, ch = 3))
        failed(SoundKind.CALL)
        assertNotEquals<Any>(chime, step("e", 108.0, 40.0, ch = 3))
    }

    @Test
    fun aLateFailureLeavesTheSoundAfterIt() {
        assertEquals(urgent, step("a", 100.0, 57.0))
        val first = newest.getValue(SoundKind.URGENT)
        assertEquals(urgent, step("b", 101.1, 57.0))
        engine.soundFailed(first)
        assertNotEquals<Any>(urgent, step("c", 101.5, 57.0), "the second was heard")
        failed(SoundKind.URGENT)
        assertEquals(urgent, step("d", 101.6, 57.0))
    }
}
