package dev.antigravity.fluidtransit.ui.widget

import dev.antigravity.fluidtransit.data.favorites.Favorites
import dev.antigravity.fluidtransit.routing.BundleReader
import dev.antigravity.fluidtransit.routing.Ftb
import dev.antigravity.fluidtransit.routing.TestBundle
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class WidgetStopChoicesTest {
    private val tmp = ArrayList<File>()
    private val fallback = "Le prossime partenze sulla home"

    @After
    fun pulisci() {
        tmp.forEach { it.delete() }
    }

    @Test
    fun `solo le omonime nel widget mostrano le linee della propria fermata`() {
        val stops = TestBundle.stopIds.mapIndexed { i, id ->
            Favorites.Stop(java.lang.Long.toHexString(Ftb.hash64(id)), "Salvata $i")
        }
        val names = listOf("PONTE", "CENTRO", "PIAZZA", "PONTE")
        BundleReader(TestBundle.write(tmp, stopNames = names)).use { reader ->
            val rows = widgetStopChoices(stops, reader)
            assertEquals(names, rows.map { it.title })
            assertEquals("Linea 1", rows.first().subtitle)
            assertEquals(fallback, rows[1].subtitle)
            // Borgo Delta e' omonima ma non e' servita da quella linea.
            assertEquals(fallback, rows.last().subtitle)
            assertSame(stops.last(), rows.last().stop)
        }
        val saved = listOf(Favorites.Stop("a", "PONTE"), Favorites.Stop("b", "PONTE"))
        assertEquals(listOf(fallback, fallback), widgetStopChoices(saved, null).map { it.subtitle })
    }
}
