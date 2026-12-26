package nl.slot17.core

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test

/** One match by the server and by Bluetooth: decided once, on the first copy that can be dated. As on the iPhone. */
class TwoRoutesTest {
    private val engine = AlertEngine()
    private val played = mutableListOf<SoundKind>()

    private fun give(id: String, age: Double, receivedAt: Double? = null) = engine.ingest(listOf(ProtocolJson.decodeFromString(
        MatchRow.serializer(), """{"id":"$id","ch":5,"strength_db":57.0,"age_s":$age}""")), null, emptyList(), "s", receivedAt = receivedAt)

    private fun flush(now: Double, clock: Boolean, live: Boolean = true, mayHold: Boolean = true) =
        engine.flush(AlertEngine.Context(now = now, live = live, mayHold = mayHold, scope = "s", settings = AlertSettings(),
            armed = true, audioProblem = null, mutedUntil = 0.0,
            age = { w -> w.receivedAt?.let { (w.match.age ?: 0.0) + now - it } ?: if (clock) w.match.age ?: Double.POSITIVE_INFINITY else Double.POSITIVE_INFINITY },
            play = { played += it; null }))

    private val urgent = AlertDecision.Outcome.Played(SoundKind.URGENT)

    @Test
    fun aBluetoothCopyDatesAServerCopyThatWaitsForTheClock() {
        give("s/a", 1.0)
        assertTrue(flush(10.0, clock = false).isEmpty())
        give("s/a", 0.5, receivedAt = 10.2)
        val decided = flush(10.3, clock = false).single()
        assertEquals<Any>(urgent, decided.outcome)
        give("s/a", 1.0)
        assertTrue(flush(12.0, clock = true).isEmpty())
        assertEquals(listOf(SoundKind.URGENT), played)
    }

    @Test
    fun aMatchDroppedUndecidedIsNotMarkedAsHandled() {
        give("s/a", 1.0)
        assertTrue(flush(10.0, clock = true, live = false, mayHold = false).isEmpty())
        give("s/a", 1.0, receivedAt = 10.5)
        assertEquals<Any>(urgent, flush(10.5, clock = true).single().outcome)
        give("s/a", 1.0)
        assertTrue(flush(11.0, clock = true).isEmpty(), "decided once")
        give("s/b", 1.0)
        assertTrue(flush(20.0, clock = true, live = false, mayHold = false).isEmpty())
        give("s/b", 1.0, receivedAt = 20.0)
        assertTrue(flush(40.0, clock = true).single().outcome is AlertDecision.Outcome.Silent, "too old by then")
        assertEquals(listOf(SoundKind.URGENT), played)
    }
}
