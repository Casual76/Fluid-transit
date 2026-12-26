package dev.antigravity.fluidtransit.data.ai

import dev.antigravity.fluidtransit.ai.tools.ActionSink
import dev.antigravity.fluidtransit.ai.tools.JourneyTool
import dev.antigravity.fluidtransit.ai.tools.LiveVehicle
import dev.antigravity.fluidtransit.ai.tools.NamedPoint
import dev.antigravity.fluidtransit.ai.tools.NextBusForTool
import dev.antigravity.fluidtransit.ai.tools.RouteHit
import dev.antigravity.fluidtransit.ai.tools.StopDayScheduleTool
import dev.antigravity.fluidtransit.ai.tools.StopHit
import dev.antigravity.fluidtransit.ai.tools.ToolContext
import dev.antigravity.fluidtransit.ai.tools.TransitBridge
import dev.antigravity.fluidtransit.ai.tools.WhenToLeaveTool
import dev.antigravity.fluidtransit.routing.BundleReader
import dev.antigravity.fluidtransit.routing.Departures
import dev.antigravity.fluidtransit.routing.Ftb
import dev.antigravity.fluidtransit.routing.LiveTimes
import dev.antigravity.fluidtransit.routing.Raptor
import dev.antigravity.fluidtransit.routing.TestBundle
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantValidityTest {
    private val tmp = ArrayList<File>()
    private val last = LocalDate.of(2027, 1, 12)
    private fun reader() = BundleReader(TestBundle.write(tmp, feedStart = last.minusDays(TestBundle.dayCount - 1L)))

    @After
    fun cleanup() {
        tmp.forEach { it.delete() }
    }

    private class Bridge(
        override val reader: BundleReader, val now: Instant, val predictions: LiveTimes? = null,
    ) : TransitBridge {
        override val places = null
        override val delays = null
        override val here = 43.0 to 11.0
        override val looking = null
        override fun live(reader: BundleReader) = predictions
        override suspend fun board(stopIndex: Int, limit: Int, horizonSeconds: Int) =
            Departures.build(reader, stopIndex, now, limit, horizonSeconds, predictions)

        override suspend fun plan(
            fromLat: Double, fromLon: Double, toLat: Double, toLon: Double,
            departAtEpoch: Long?, arriveByEpoch: Long?,
        ) = emptyList<Raptor.Journey>()

        override fun findStops(query: String, limit: Int) =
            if (query == "beta") listOf(StopHit("ab", 1, "Via Beta", 43.001, 11.0)) else emptyList()
        override fun findRoutes(query: String, limit: Int) = emptyList<RouteHit>()
        override fun vehiclesOfRoute(routeIndex: Int) = emptyList<LiveVehicle>()
        override fun savedPlaces() = listOf(NamedPoint("Casa", "", 43.5, 11.5))
        override fun favouriteStops() = emptyList<NamedPoint>()
        override fun favouriteRouteNames() = emptyList<String>()
        override suspend fun alerts() = emptyList<String>()
    }

    @Test
    fun `il prossimo bus deve fermare anche alla discesa intermedia o al capolinea`() = runBlocking {
        val now = last.atTime(7, 55).atZone(Ftb.ROME).toInstant()
        val live = object : LiveTimes {
            override fun at(tripIndex: Int, position: Int, stopCount: Int, nowEpoch: Long): LiveTimes.At? = null
            override fun skipped(tripIndex: Int, position: Int, dayStartEpoch: Long) =
                tripIndex == 0 && position > 0 && dayStartEpoch == Ftb.serviceDayStart(last).epochSecond
        }
        val file = TestBundle.write(tmp, feedStart = last, dep0s = listOf(8 * 3600, 9 * 3600))
        BundleReader(file).use { r ->
            val ctx = ToolContext(
                Bridge(r, now, live), Locale.ITALIAN, Ftb.ROME, now.toEpochMilli(), false, ActionSink.Disabled,
            )
            for (target in listOf("Beta", "Gamma")) {
                val answer = NextBusForTool().answer(buildJsonObject { put("verso", target) }, ctx)
                assertTrue(answer, "09:00" in answer && "08:00" !in answer)
            }
        }
    }

    @Test
    fun `il 13 lo stato e il controllo non danno gli orari per aggiornati`() {
        reader().use { r ->
            val now = last.plusDays(1).atStartOfDay(Ftb.ROME).toEpochSecond()
            assertTrue(timetableStatus(r, now - 1).startsWith("pronto"))
            assertTrue(timetableStatus(r, now).contains("12 gennaio"))
            for (changed in listOf(false, true)) {
                assertTrue(timetableStatus(r, now, changed).startsWith("non aggiornati"))
            }
        }
    }

    @Test
    fun `la fascia prima del cambio trova il bus della notte sia a marzo sia a ottobre`() = runBlocking {
        for (day in listOf(LocalDate.of(2027, 3, 28), LocalDate.of(2027, 10, 31))) {
            BundleReader(TestBundle.write(tmp, feedStart = day.minusDays(1))).use { r ->
                val now = day.atStartOfDay(Ftb.ROME).toInstant()
                val ctx = ToolContext(
                    Bridge(r, now), Locale.ITALIAN, Ftb.ROME, now.toEpochMilli(), false, ActionSink.Disabled,
                )
                val args = buildJsonObject {
                    put("dalle", "01:20")
                    put("alle", "01:40")
                }
                val answer = StopDayScheduleTool().answer(args, ctx)
                assertTrue(answer, "01:30" in answer && "Corso Gamma" in answer)
            }
        }
    }

    @Test
    fun `senza giorno esplicito avverte del 13 e mostra la notturna del 12`() = runBlocking {
        reader().use { r ->
            val now = last.atTime(23, 30).atZone(Ftb.ROME).toInstant()
            val ctx = ToolContext(Bridge(r, now), Locale.ITALIAN, Ftb.ROME, now.toEpochMilli(), false, ActionSink.Disabled)
            val depart = buildJsonObject { put("a", "Casa"); put("parti_alle", "08:00") }
            val arrive = buildJsonObject { put("a", "Casa"); put("entro", "08:00") }
            val unknown = buildJsonObject { put("verso", "Centro") }
            for (answer in listOf(
                JourneyTool().answer(depart, ctx),
                WhenToLeaveTool().answer(arrive, ctx),
                NextBusForTool().answer(unknown, ctx),
            )) {
                assertTrue(answer, answer.startsWith("Orari disponibili fino al 12 gennaio"))
            }
            val night = buildJsonObject { put("verso", "Gamma") }
            val tomorrow = buildJsonObject { put("giorno", "domani") }
            for (answer in listOf(
                NextBusForTool().answer(night, ctx),
                StopDayScheduleTool().answer(tomorrow, ctx),
            )) {
                assertTrue(answer, "01:30" in answer && "12 gennaio" in answer)
            }
        }
    }
}
