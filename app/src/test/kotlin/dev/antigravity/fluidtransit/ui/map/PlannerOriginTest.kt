package dev.antigravity.fluidtransit.ui.map

import dev.antigravity.fluidtransit.routing.OriginText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PlannerOriginTest {
    private val start = 43.77 to 11.25
    private val moved = 43.773 to 11.25
    private val place = PlaceRef("Fiesole", "", 43.81, 11.3)

    @Test
    fun `senza GPS lo scambio porta al centro usato per il calcolo`() {
        val dest = swappedDestination(null, true, start, null, moved)!!
        assertEquals("Centro della mappa", dest.name)
        assertEquals(start, dest.lat to dest.lon)
        assertSame(place, swappedDestination(place, false, start, null, moved))
        assertEquals(OriginText.ROW_HERE, swappedDestination(null, false, start, moved, null)?.name)
    }

    @Test
    fun `al rientro si aggiorna solo un elenco dalla propria posizione oltre duecento metri`() {
        val list = Panel.Journeys(place)
        assertTrue(movedSincePlanning(list, null, OriginText.HERE, start, moved))
        assertFalse(movedSincePlanning(list, null, OriginText.HERE, start, 43.771 to 11.25))
        assertFalse(movedSincePlanning(list, null, OriginText.HERE, start, null))
        assertFalse(movedSincePlanning(list, place, OriginText.HERE, start, moved))
        assertFalse(movedSincePlanning(list, null, OriginText.fromMapCenter(false, false), start, moved))
        assertFalse(movedSincePlanning(Panel.JourneyDetail(place, ""), null, OriginText.HERE, start, moved))
    }
}
