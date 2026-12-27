package dev.antigravity.fluidtransit.ui.map

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class PlannerTimeTest {
    private fun epoch(iso: String) = Instant.parse(iso).epochSecond

    @Test
    fun `confermare o cambiare l'ora di venerdi non la sposta a mercoledi`() {
        val now = epoch("2026-12-23T12:00:00Z")
        val friday = epoch("2026-12-25T07:30:00Z")
        assertEquals(friday, plannerTime(friday, 8, 30, now).toEpochSecond())
        assertEquals(friday + 900, plannerTime(friday, 8, 45, now).toEpochSecond())
    }

    @Test
    fun `una data scaduta riparte dalla prossima occorrenza anche se e' oggi`() {
        val now = epoch("2026-12-23T12:00:01Z")
        val old = epoch("2026-12-01T10:00:00Z")
        assertEquals(epoch("2026-12-23T13:00:00Z"), plannerTime(old, 14, 0, now).toEpochSecond())
        assertEquals(epoch("2026-12-24T12:00:00Z"), plannerTime(0L, 13, 0, now).toEpochSecond())
    }

    @Test
    fun `se restano le seconde due e mezzo non serve aspettare domani`() {
        val now = epoch("2026-10-25T00:45:00Z")
        assertEquals(epoch("2026-10-25T01:30:00Z"), plannerTime(0L, 2, 30, now).toEpochSecond())
    }
}
