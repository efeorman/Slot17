package nl.slot17.core

import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SupportTest {
    @Test
    fun theCarComputersDrivesAndProgressDecode() {
        val m = ServerMessage.decode("""{"boot":"b","seq":1,"server_mono_s":1,"state":{"snapshot_age_s":0,
            "detector":{"state":"running"},"channels":[],"matches":[],
            "drives":[{"session":"20261119-171847-301483Z_watch_382.5MHz","start":"2026-11-20T18:40:00+00:00",
            "minutes":72.4,"matches":37,"faults":2,"mb":8.1,"recordings":3}],
            "support":{"state":"uploading","sent":3100000,"total":8400000}}}""")
        val d = m?.state?.drives?.single()
        assertEquals("20 Nov 19:40, 72 min, 37 matches, 2 faults", SupportWords.drive(d!!, ZoneId.of("Europe/Amsterdam")))
        assertEquals("Uploading 3.1 MB of 8.4 MB…", SupportWords.progress(m.state?.support))
        assertNull(SupportWords.progress(null))
    }

    @Test
    fun theServersListing() {
        val l = ProtocolJson.decodeFromString(SupportListing.serializer(), """{"packages":[{"name":"support-20261122-120000Z-aaaaaaaa.zip",
            "size":812345,"age_s":12.5,"choice":"quick","phone":["phone/app-log.txt"],"team_code":"S17-7K3Q9X"}]}""")
        val p = l.packages.single()
        assertEquals(("S17-7K3Q9X" to "813 KB"), (p.teamCode to SupportWords.size(p.size)))
        assertEquals("Quick check", SupportWords.choice(p.choice))
    }

    @Test
    fun straightToTheTeam() {
        val r = ProtocolJson.decodeFromString(TeamReservation.serializer(), """{"code":"S17-7K3Q9X","upload_token":"u-token-1234567890123",
            "delete_token":"d-token-1234567890123","expires_utc":"2027-01-20T10:00:00Z","max_bytes":10000000000,"piece_bytes":8388608}""")
        var t = TeamTicket.of(r, 1_797_840_000.0, "everything", false)
        assertEquals("Waiting for the Pi to send it", SupportWords.ticket(t))
        t = t.apply(TeamStatus("uploading", 2_500_000_000, 7_000_000_000))
        assertEquals("Arriving: 2.50 GB of 7.00 GB (35 %)", SupportWords.ticket(t))
        assertTrue(!t.finished)
        t = t.apply(TeamStatus("done", 7_000_000_000, 7_000_000_000))
        assertEquals("With the Slot17 team, 7.00 GB. Deleted on 20 Jan", SupportWords.ticket(t, ZoneId.of("Europe/Amsterdam")))
        assertTrue(t.finished)
        assertTrue(!t.expired(1_797_840_000.0))
        assertTrue(t.expired(1_801_000_000.0))
        assertEquals(t, ProtocolJson.decodeFromString(TeamTicket.serializer(), ProtocolJson.encodeToString(TeamTicket.serializer(), t)))
        assertEquals("Sending to the Slot17 team 8.4 MB of 3.00 GB…",
            SupportWords.progress(SupportProgress("uploading", 8_388_608, 3_000_000_000, "team", "S17-7K3Q9X")))
        assertEquals("The Slot17 team's inbox is checking it…", SupportWords.progress(SupportProgress("checking", to = "team")))
        assertEquals(10_000_000_000L, SupportWords.TEAM_MAX_BYTES)
    }

    @Test
    fun theWindow() {
        assertNull(SupportWords.window(" ", "").getOrThrow())
        assertEquals(listOf(30, 50), SupportWords.window("30", "50").getOrThrow())
        for ((a, b) in listOf("50" to "30", "x" to "5", "0" to "2000", "-1" to "5")) assertTrue(SupportWords.window(a, b).isFailure, "$a-$b")
    }
}
