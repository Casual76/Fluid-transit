package dev.antigravity.fluidtransit.ui.widget

import dev.antigravity.fluidtransit.routing.BundleReader
import dev.antigravity.fluidtransit.routing.Departures
import dev.antigravity.fluidtransit.routing.Ftb
import dev.antigravity.fluidtransit.routing.TestBundle
import dev.antigravity.fluidtransit.ui.nav.Deeplink
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class WidgetBoardTest {
    private val tmp = ArrayList<File>()

    @After
    fun cleanup() {
        tmp.forEach { it.delete() }
    }

    @Test
    fun `allo scambio ritrova la fermata e apre la linea del nuovo tabellone`() = runBlocking {
        val day = LocalDate.of(2027, 1, 12)
        val now = day.atTime(7, 55).atZone(Ftb.ROME).toInstant()
        val second = TestBundle.write(
            tmp, feedStart = day,
            stopIds = listOf("stopB", "stopA", "stopC", "stopD"),
            stopNames = listOf("Via Beta", "Alfa nuova", "Corso Gamma", "Borgo Delta"),
            routeId = "R2",
        )
        BundleReader(TestBundle.write(tmp, feedStart = day)).use { old ->
            BundleReader(second).use { new ->
                var current = old
                val stops = mutableListOf<Int>()
                val board = widgetBoard(Ftb.hash64("stopA"), { current }) { reader, stop ->
                    stops += stop
                    current = new
                    Departures.build(reader, stop, now)
                } as StopBoard.Ready
                assertEquals(listOf(0, 1), stops)
                assertEquals("Alfa nuova", board.board.stopName)
                assertEquals(1, board.board.rows.single().stopIndex)
                assertEquals(Deeplink.route(java.lang.Long.toHexString(Ftb.hash64("R2"))), board.lineLinks.single())

                var attempts = 0
                val unstable = widgetBoard(Ftb.hash64("stopA"), { current }) { reader, stop ->
                    attempts++
                    current = if (reader === new) old else new
                    Departures.build(reader, stop, now)
                }
                assertSame(StopBoard.NoTimetable, unstable)
                assertEquals(2, attempts)
            }
        }
    }
}
