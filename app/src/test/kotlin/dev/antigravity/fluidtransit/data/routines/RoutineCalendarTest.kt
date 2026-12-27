package dev.antigravity.fluidtransit.data.routines

import dev.antigravity.fluidtransit.data.routines.RoutineTiming.Alert
import dev.antigravity.fluidtransit.data.routines.RoutineTiming.Notice
import dev.antigravity.fluidtransit.data.routines.Routines.Companion.AdviceState
import dev.antigravity.fluidtransit.routing.BundleReader
import dev.antigravity.fluidtransit.routing.Ftb
import dev.antigravity.fluidtransit.routing.Raptor
import dev.antigravity.fluidtransit.routing.TestBundle
import java.io.File
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutineCalendarTest {
    private val tmp = ArrayList<File>()
    private val routine = Routines.Routine(
        7, "Lavoro", 43.0, 11.0, 43.5, 11.5, "Borgo Delta",
        setOf(3), "depart", 7 * 60 + 50, true,
    )

    @After
    fun cleanup() {
        tmp.forEach { it.delete() }
    }

    private fun timetable(last: LocalDate, holidays: Set<LocalDate> = emptySet()) = BundleReader(
        TestBundle.write(
            tmp, feedStart = last.minusDays(TestBundle.dayCount - 1L), inactive = holidays,
            tripIds = listOf("R1-morning"), dep0s = listOf(8 * 3600), patternStops = listOf(0, 3),
        ),
    )

    private fun calculate(reader: BundleReader, day: LocalDate, now: Instant) =
        RoutineTiming.calculate(routine, day, now, reader, Raptor(reader), Raptor.Realtime.NONE)

    @Test
    fun `il 13 avvisa una volta per gli orari mancanti poi suona al primo consiglio e tace alla rifinitura`() {
        val day = LocalDate.of(2027, 1, 13)
        val now = day.atTime(7, 5).atZone(Ftb.ROME).toInstant()
        val file = File.createTempFile("routine", ".json").also { tmp.add(it) }
        val store = Routines(file)
        timetable(day.minusDays(1)).use { old ->
            val result = calculate(old, day, now)
            assertTrue(result.missing)
            assertTrue(result.notifyMissing(RoutineTiming.COMPUTE, previous = null))
            store.add(result.withoutBus(routine, now.epochSecond))
            val saved = Routines(file).list().single()
            assertFalse(result.notifyMissing(RoutineTiming.COMPUTE, Notice.MISSING))
            assertEquals(AdviceState.NO_TIMETABLE, Routines.adviceState(saved, day, now.epochSecond))
            assertTrue(RoutineText.today(saved, day, now.epochSecond)!!.contains("12 gennaio"))
            assertTrue(RoutineText.assistant(saved, day, now.epochSecond)!!.contains("12 gennaio"))
            assertEquals(RoutineText.ORARI_MANCANTI, RoutineText.widget(saved, day, now.epochSecond, true).title)
        }
        val saved = store.list().single()
        val retry = RoutineTiming.onNewTimetable(saved, now.epochSecond + 600)!!
        assertEquals(day, retry.day)
        assertNull(RoutineTiming.onNewTimetable(saved, Routines.anchorEpoch(day, routine.anchorMinutes)))
        timetable(day.plusDays(1)).use { new ->
            val recovered = calculate(new, retry.day, Instant.ofEpochSecond(retry.atEpoch))
            assertNotNull(recovered.journey)
            assertNull(recovered.warning)
            assertEquals(Alert.SOUND, RoutineTiming.adviceAlert(retry.phase, Notice.MISSING, onScreen = true))
            assertEquals(Alert.SILENT, RoutineTiming.adviceAlert(RoutineTiming.REFINE, Notice.ADVICE, onScreen = true))
            assertEquals(Alert.SKIP, RoutineTiming.adviceAlert(RoutineTiming.REFINE, Notice.ADVICE, onScreen = false))
            assertEquals(Alert.SOUND, RoutineTiming.adviceAlert(RoutineTiming.REFINE, null, onScreen = false))
        }
    }

    @Test
    fun `il bus passato mentre la routine aspettava in coda non viene consigliato`() = runTest {
        val day = LocalDate.of(2027, 1, 13)
        var now = day.atTime(7, 55).atZone(Ftb.ROME).toInstant()
        val dispatcher = StandardTestDispatcher(testScheduler)
        timetable(day.plusDays(1)).use { r ->
            assertNotNull(calculate(r, day, now).journey)
            val queued = async(start = CoroutineStart.UNDISPATCHED) {
                RoutineTiming.calculateInQueue(dispatcher, { now }) { start -> calculate(r, day, start) }
            }
            now = day.atTime(8, 1).atZone(Ftb.ROME).toInstant()
            val (started, result) = queued.await()
            assertEquals(now, started)
            assertNull(result.journey)
        }
    }

    @Test
    fun `la routine del 13 conserva la notturna del 12 e avverte della copertura parziale`() {
        val day = LocalDate.of(2027, 1, 13)
        val now = day.minusDays(1).atTime(23, 30).atZone(Ftb.ROME).toInstant()
        val night = Routines.Routine(
            7, "Rientro", 43.0, 11.0, 43.5, 11.5, "Borgo Delta",
            setOf(3), "arrive", 2 * 60, true,
        )
        val file = TestBundle.write(
            tmp, feedStart = day.minusDays(TestBundle.dayCount.toLong()), patternStops = listOf(0, 3),
        )
        BundleReader(file).use { r ->
            val result = RoutineTiming.calculate(night, day, now, r, Raptor(r), Raptor.Realtime.NONE)
            assertFalse(result.missing)
            assertEquals("Orari disponibili fino al 12 gennaio", result.warning?.title)
            val ride = result.journey!!.legs.filterIsInstance<Raptor.Leg.Ride>().single()
            assertEquals(1, ride.trip)
        }
    }

    @Test
    fun `il 6 gennaio la routine non prende il bus del 7 ma la ricerca manuale lo trova`() {
        val day = LocalDate.of(2027, 1, 6)
        val now = day.atTime(7, 5).atZone(Ftb.ROME).toInstant()
        timetable(day.plusDays(1), setOf(day)).use { r ->
            val result = calculate(r, day, now)
            assertNull(result.journey)
            assertFalse(result.missing)
            val saved = result.withoutBus(routine, now.epochSecond)
            assertEquals(AdviceState.NO_BUS, Routines.adviceState(saved, day, now.epochSecond))
            val manual = Raptor(r).plan(
                Raptor.Place(routine.fromLat, routine.fromLon), Raptor.Place(routine.toLat, routine.toLon),
                Instant.ofEpochSecond(Routines.anchorEpoch(day, routine.anchorMinutes)),
            )
            assertEquals(day.plusDays(1), manual.first().departure.atZone(Ftb.ROME).toLocalDate())
        }
    }
}
