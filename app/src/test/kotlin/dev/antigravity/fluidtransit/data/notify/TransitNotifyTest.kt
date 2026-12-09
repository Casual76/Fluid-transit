package dev.antigravity.fluidtransit.data.notify

import dev.antigravity.fluidengine.foundation.live.FluidLiveKind
import dev.antigravity.fluidengine.foundation.live.FluidLiveOrigin
import dev.antigravity.fluidtransit.data.nav.NavAlerts
import dev.antigravity.fluidtransit.data.nav.NavLeg
import dev.antigravity.fluidtransit.data.nav.NavPlan
import dev.antigravity.fluidtransit.data.nav.NavState
import dev.antigravity.fluidtransit.ui.RouteNotificationHealth
import dev.antigravity.fluidtransit.ui.RouteNotifications
import dev.antigravity.fluidtransit.ui.RouteTabsRoot
import dev.antigravity.fluidtransit.ui.nav.Deeplink
import dev.antigravity.fluidtransit.ui.pageHostStack
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Prove JVM pure della Fase 3 (`TransitNotify` + pila pagine centro notifiche):
 * - barra a segmenti e punti (`FluidLiveStage` / `FluidLivePoint`) per Android 16 Live Updates;
 * - avanzamento coerente lungo le tappe del piano;
 * - gettone status bar <= 7 caratteri;
 * - instradamento avvisi forti/silenziosi sui canali storici;
 * - traduzione verso la pillola in-app `FluidActivity`.
 */
class TransitNotifyTest {

    private val multiLegPlan = NavPlan(
        kind = "journey",
        destName = "Santa Maria Novella",
        legs = listOf(
            NavLeg.Walk(seconds = 240, toName = "Fermata A", startEpoch = 1_000L),
            NavLeg.Ride(
                trip = 1, pattern = 1, route = 1,
                boardPosition = 2, alightPosition = 8,
                dayStartEpoch = 0L, dep0 = 0, profile = 0,
                lineName = "17", alightName = "Stazione Cambio",
                stopNames = listOf("A", "B", "C", "D", "E", "F", "Stazione Cambio"),
            ),
            NavLeg.Ride(
                trip = 2, pattern = 2, route = 2,
                boardPosition = 0, alightPosition = 4,
                dayStartEpoch = 0L, dep0 = 0, profile = 0,
                lineName = "T2", alightName = "Santa Maria Novella",
                stopNames = listOf("Stazione Cambio", "X", "Y", "Z", "Santa Maria Novella"),
            ),
        ),
    )

    @Test
    fun `buildLiveStages costruisce tappe con colori distinti e punti di cambio alle giunzioni`() {
        val (stages, points) = TransitNotify.buildLiveStages(multiLegPlan)
        assertEquals(3, stages.size)
        // Walk 240 s -> 4 min; Ride1 8-2=6 fermate; Ride2 4-0=4 fermate.
        assertEquals(listOf(4, 6, 4), stages.map { it.length })
        assertNotEquals("Walk e Ride devono avere colori distinti", stages[0].color, stages[1].color)
        assertNotEquals("Due corse consecutive devono distinguere la coincidenza", stages[1].color, stages[2].color)
        // Due punti: salita dopo la camminata (pos 4) e cambio dopo la prima corsa (pos 10).
        assertEquals(listOf(4, 10), points.map { it.position })
    }

    @Test
    fun `tripProgress avanza monotonicamente lungo camminata, attesa, corse e arrivo`() {
        val preparing = NavState(
            kind = "journey", destName = "SMN", phase = "wait",
            headline = "Preparo il viaggio…", detail = "SMN",
            stopsRemaining = 0, totalStops = 0, etaEpoch = 0L,
        )
        assertNull("Durante la preparazione la barra deve essere indeterminata", TransitNotify.tripProgress(multiLegPlan, preparing))

        val walk = NavState(
            kind = "journey", destName = "SMN", phase = "walk",
            headline = "Cammina verso Fermata A", detail = "4 min",
            stopsRemaining = 0, totalStops = 0, etaEpoch = 1_700_000_000L, legIndex = 0,
        )
        val rideStart = NavState(
            kind = "journey", destName = "SMN", phase = "ride",
            headline = "Scendi a Stazione Cambio", detail = "6 fermate",
            stopsRemaining = 6, totalStops = 6, etaEpoch = 1_700_000_000L, legIndex = 1,
        )
        val rideHalf = NavState(
            kind = "journey", destName = "SMN", phase = "ride",
            headline = "Scendi a Stazione Cambio", detail = "3 fermate",
            stopsRemaining = 3, totalStops = 6, etaEpoch = 1_700_000_000L, legIndex = 1,
        )
        val ride2Almost = NavState(
            kind = "journey", destName = "SMN", phase = "ride",
            headline = "Scendi alla prossima", detail = "1 fermata",
            stopsRemaining = 1, totalStops = 4, etaEpoch = 1_700_000_000L, legIndex = 2,
        )
        val arrived = NavState(
            kind = "journey", destName = "SMN", phase = "arrived",
            headline = "Arrivato", detail = "SMN",
            stopsRemaining = 0, totalStops = 0, etaEpoch = 1_700_000_000L, legIndex = 2,
        )
        val lost = NavState(
            kind = "journey", destName = "SMN", phase = "lost",
            headline = "Orari aggiornati", detail = "Corsa non piu' trovata",
            stopsRemaining = 0, totalStops = 0, etaEpoch = 0L,
        )

        val pWalk = TransitNotify.tripProgress(multiLegPlan, walk)!!
        val pRideStart = TransitNotify.tripProgress(multiLegPlan, rideStart)!!
        val pRideHalf = TransitNotify.tripProgress(multiLegPlan, rideHalf)!!
        val pRide2 = TransitNotify.tripProgress(multiLegPlan, ride2Almost)!!
        val pArrived = TransitNotify.tripProgress(multiLegPlan, arrived)!!

        assertTrue("walk ($pWalk) < rideStart ($pRideStart)", pWalk < pRideStart)
        assertTrue("rideStart ($pRideStart) < rideHalf ($pRideHalf)", pRideStart < pRideHalf)
        assertTrue("rideHalf ($pRideHalf) < ride2 ($pRide2)", pRideHalf < pRide2)
        assertTrue("ride2 ($pRide2) < arrived ($pArrived)", pRide2 < pArrived)
        assertEquals(1f, pArrived, 0.0001f)
        assertNull("Su stato lost il progresso si ferma", TransitNotify.tripProgress(multiLegPlan, lost))
    }

    @Test
    fun `tripLiveUpdate e' promuovibile su Android 16, ha gettone breve e azione Termina`() {
        val eta = LocalDateTime.of(2026, 12, 8, 8, 15).atZone(ZoneId.of("Europe/Rome")).toEpochSecond()
        val ride = NavState(
            kind = "journey", destName = "SMN", phase = "ride",
            headline = "Scendi a Stazione Cambio", detail = "3 fermate",
            stopsRemaining = 3, totalStops = 6, etaEpoch = eta, legIndex = 1,
        )
        var stopped = false
        val live = TransitNotify.tripLiveUpdate(multiLegPlan, ride, onStop = { stopped = true })

        assertEquals(TransitNotify.LIVE_NAV_ID, live.id)
        assertEquals(FluidLiveKind.Navigation, live.kind)
        assertEquals(FluidLiveOrigin.User, live.origin)
        assertTrue("Deve chiedere la promozione a Live Update Android 16", live.wantsPromotion)
        assertEquals(Deeplink.nav(), live.open)
        assertNotNull(live.chip)
        assertTrue("Il gettone Android 16 deve restare <= 7 caratteri: ${live.chip}", live.chip!!.length <= 7)
        assertEquals(3, live.stages.size)
        assertEquals(2, live.points.size)
        assertEquals(1, live.actions.size)
        assertEquals("Termina", live.actions.first().label)
        assertTrue(live.actions.first().destructive)
        live.actions.first().onClick()
        assertTrue(stopped)

        // Stato arrived: non piu' promossa (regola Android 16), gettone <= 7 caratteri e progresso 100%.
        val arrived = NavState(
            kind = "journey", destName = "SMN", phase = "arrived",
            headline = "Arrivato", detail = "SMN",
            stopsRemaining = 0, totalStops = 0, etaEpoch = eta, legIndex = 2,
        )
        val liveArrived = TransitNotify.tripLiveUpdate(multiLegPlan, arrived, onStop = {})
        assertFalse("Dopo l'arrivo la Live Update non deve piu' chiedere promozione", liveArrived.wantsPromotion)
        assertEquals("Arrivo", liveArrived.chip)
        assertTrue(liveArrived.chip!!.length <= 7)
        assertEquals(100, liveArrived.percent)
        assertTrue("Su arrived l'esito Live e' silenzioso per non duplicare nav-alert", TransitNotify.tripOutcome(arrived).silent)

        // Stato lost: promozione spenta, barra in pausa, esito silenzioso.
        val lost = NavState(
            kind = "journey", destName = "SMN", phase = "lost",
            headline = "Orari aggiornati", detail = "Corsa non piu' trovata",
            stopsRemaining = 0, totalStops = 0, etaEpoch = 0L, legIndex = 1,
        )
        val liveLost = TransitNotify.tripLiveUpdate(multiLegPlan, lost, onStop = {})
        assertFalse("Su stato lost la Live Update non deve restare promossa", liveLost.wantsPromotion)
        assertTrue(liveLost.paused)
        assertTrue(TransitNotify.tripOutcome(lost).silent)
    }

    @Test
    fun `navAlertMessage separa canale urgente e canale silenzioso con deeplink nav`() {
        val forte = TransitNotify.navAlertMessage(
            NavAlerts.Avviso("alight", "Scendi alla prossima", "Stazione SMN", forte = true),
        )
        assertEquals(TransitNotify.ChannelNavAlert.id, forte.channel)
        assertEquals(true, forte.urgent)
        assertEquals(Deeplink.nav(), forte.open)

        val silenzioso = TransitNotify.navAlertMessage(
            NavAlerts.Avviso("prepare", "Preparati a scendere", "Fra due fermate", forte = false),
        )
        assertEquals(TransitNotify.ChannelNavInfo.id, silenzioso.channel)
        assertEquals(false, silenzioso.urgent)
        assertEquals(Deeplink.nav(), silenzioso.open)
    }

    @Test
    fun `tripActivity espone progresso, apertura sulla mappa e azione Termina per FluidActivityHost`() {
        val state = NavState(
            kind = "journey", destName = "SMN", phase = "ride",
            headline = "Linea 17", detail = "3 fermate",
            stopsRemaining = 3, totalStops = 6, etaEpoch = 0L, legIndex = 1,
        )
        var opened = false
        var stopped = false
        val activity = TransitNotify.tripActivity(
            plan = multiLegPlan,
            state = state,
            onOpen = { opened = true },
            onStop = { stopped = true },
        )

        assertEquals(TransitNotify.LIVE_NAV_ID, activity.id)
        assertEquals(TransitNotify.NavActivityKind, activity.kind)
        assertNotNull(activity.progress)
        assertTrue(activity.progress!!.invoke() in 0.1f..0.9f)
        assertFalse(activity.paused)
        activity.onOpen!!.invoke()
        assertTrue(opened)
        activity.actions.single().onClick()
        assertTrue(stopped)
    }

    @Test
    fun `pageHostStack multi-livello impila centro notifiche e sottopagine sopra la radice`() {
        assertEquals(listOf(RouteTabsRoot), pageHostStack(emptyList()))
        assertEquals(
            listOf(RouteTabsRoot, RouteNotifications),
            pageHostStack(listOf(RouteNotifications)),
        )
        assertEquals(
            listOf(RouteTabsRoot, RouteNotifications, RouteNotificationHealth),
            pageHostStack(listOf(RouteNotifications, RouteNotificationHealth)),
        )
    }

    @Test
    fun `routineMessage sta sul canale routine, apre il viaggio del giorno e tace solo nelle rifiniture`() {
        val day = java.time.LocalDate.of(2026, 12, 8)
        val refine = TransitNotify.routineMessage(77L, day, "Esci tra 2 min — Lavoro", "Esci alle 07:23", onlyAlertOnce = true)
        assertEquals("routine-77", refine.id)
        assertEquals(TransitNotify.routineMessageId(77L), refine.id)
        assertEquals(TransitNotify.ChannelRoutine.id, refine.channel)
        assertEquals("fluidtransit://journey/77?day=${day.toEpochDay()}", refine.open)
        assertEquals(true, refine.urgent)
        assertTrue(refine.onlyAlertOnce)
        assertNull("Un avviso di routine non si raccoglie in un filo", refine.thread)

        val gone = TransitNotify.routineMessage(77L, day, "Il bus non c'e' piu'", "Era alle 07:23", onlyAlertOnce = false)
        assertEquals("Stessa identita': sostituisce l'Esci tra invece di aggiungersi", refine.id, gone.id)
        assertFalse(gone.onlyAlertOnce)
    }
}
