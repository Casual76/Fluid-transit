package dev.antigravity.fluidtransit.ui.settings

import dev.antigravity.fluidtransit.routing.BundleReader
import dev.antigravity.fluidtransit.routing.Coverage
import dev.antigravity.fluidtransit.routing.Ftb
import dev.antigravity.fluidtransit.routing.TestBundle
import java.io.File
import java.time.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DataStatusDayTest {
    private val tmp = ArrayList<File>()

    @After
    fun cleanup() {
        tmp.forEach { it.delete() }
    }

    @Test
    fun `a mezzanotte del 13 la copertura lascia posto alla scadenza anche con una corsa in strada`() {
        val day = LocalDate.of(2027, 1, 13)
        val midnight = day.atStartOfDay(Ftb.ROME).toInstant()
        BundleReader(TestBundle.write(tmp, feedStart = day.minusDays(TestBundle.dayCount.toLong()))).use { r ->
            val before = DataStatusDay(r, midnight.minusSeconds(1))
            assertEquals(day.minusDays(1), before.date)
            assertNull(before.warning)
            assertEquals("niente in strada", before.realtimeMeta(Coverage.Stato(0, 0)))
            assertEquals("1 di 2 · 50%", before.realtimeMeta(Coverage.Stato(2, 1)))

            val after = DataStatusDay(r, midnight)
            assertEquals(day, after.date)
            assertEquals("Orari disponibili fino al 12 gennaio", after.warning?.title)
            assertEquals("—", after.realtimeMeta(Coverage.now(r, midnight)))
            val night = Coverage.now(r, midnight.plusSeconds(91 * 60))
            assertEquals(1, night.inViaggio)
            assertEquals("—", after.realtimeMeta(night))
        }
    }
}
