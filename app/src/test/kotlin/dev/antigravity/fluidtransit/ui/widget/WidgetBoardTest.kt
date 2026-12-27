package dev.antigravity.fluidtransit.ui.widget

import dev.antigravity.fluidtransit.routing.BundleReader
import dev.antigravity.fluidtransit.routing.Departures
import dev.antigravity.fluidtransit.routing.Ftb
import dev.antigravity.fluidtransit.routing.StopGroups
import dev.antigravity.fluidtransit.routing.TestBundle
import dev.antigravity.fluidtransit.ui.nav.Deeplink
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetBoardTest {
    private val tmp = ArrayList<File>()

    @After
    fun cleanup() {
        tmp.forEach { it.delete() }
    }

    @Test
    fun `attende le banchine degli orari nuovi e segnala quando serve ridisegnare`() = runTest {
        val day = LocalDate.of(2027, 1, 12)
        val now = day.atTime(7, 55).atZone(Ftb.ROME).toInstant()
        val old = BundleReader(TestBundle.write(tmp, feedStart = day)).use { StopGroups.build(it) }
        val file = TestBundle.write(
            tmp, feedStart = day, patternStops = listOf(1, 2),
            stopNames = listOf("Alfa", "Alfa", "Corso Gamma", "Borgo Delta"),
        )
        BundleReader(file).use { r ->
            val groups = MutableStateFlow<StopGroups?>(old)
            val pending = mutableListOf<Long>()
            suspend fun load() = widgetBoard(r.stopIdHash(0), { r }, groups, { pending += it }) { reader, stop, g ->
                val poles = g?.siblings(stop)?.toList() ?: listOf(stop)
                Departures.merged(reader, poles, now)
            } as StopBoard.Ready

            launch {
                delay(100)
                groups.value = StopGroups.build(r)
            }
            val ready = load()
            assertFalse(ready.partial)
            assertTrue(pending.isEmpty())
            assertEquals(1, ready.board.rows.single().stopIndex)

            groups.value = old
            val partial = load()
            assertEquals(listOf(r.buildId), pending)
            assertTrue(partial.partial)
            assertTrue(partial.board.rows.isEmpty())
            assertEquals("solo una banchina · 07:55", partial.subtitle)
            groups.value = StopGroups.build(r)
            val redrawn = load()
            assertFalse(redrawn.partial)
            assertEquals(1, redrawn.board.rows.single().stopIndex)
        }
    }

    @Test
    fun `sul widget grande il limite degli orari non nasconde le 22 e 10 del calcolo`() {
        val last = LocalDate.of(2027, 1, 12)
        val file = TestBundle.write(tmp, feedStart = last.minusDays(TestBundle.dayCount - 1L))
        BundleReader(file).use { r ->
            val now = last.atTime(22, 10).atZone(Ftb.ROME).toInstant()
            val board = StopBoard.Ready(Departures.build(r, 0, now), emptyList())
            assertEquals("orari incompleti · 22:10", board.subtitle)
        }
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
                val groups = MutableStateFlow<StopGroups?>(StopGroups.build(old))
                val board = widgetBoard(Ftb.hash64("stopA"), { current }, groups, {}) { reader, stop, matching ->
                    assertEquals(reader.buildId, matching?.buildId)
                    stops += stop
                    current = new
                    groups.value = StopGroups.build(new)
                    Departures.build(reader, stop, now)
                } as StopBoard.Ready
                assertEquals(listOf(0, 1), stops)
                assertEquals("Alfa nuova", board.board.stopName)
                assertEquals(1, board.board.rows.single().stopIndex)
                assertEquals(Deeplink.route(java.lang.Long.toHexString(Ftb.hash64("R2"))), board.lineLinks.single())

                var attempts = 0
                val unstable = widgetBoard(Ftb.hash64("stopA"), { current }, groups, {}) { reader, stop, _ ->
                    attempts++
                    current = if (reader === new) old else new
                    groups.value = StopGroups.build(current)
                    Departures.build(reader, stop, now)
                }
                assertSame(StopBoard.NoTimetable, unstable)
                assertEquals(2, attempts)
            }
        }
    }
}
