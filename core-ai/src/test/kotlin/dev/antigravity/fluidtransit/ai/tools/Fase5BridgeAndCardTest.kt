package dev.antigravity.fluidtransit.ai.tools

import dev.antigravity.fluidengine.ai.tools.ToolCard
import dev.antigravity.fluidengine.ai.tools.ToolExecution
import dev.antigravity.fluidengine.ai.tools.ToolOutcome
import dev.antigravity.fluidtransit.routing.BundleReader
import dev.antigravity.fluidtransit.routing.Certainty
import dev.antigravity.fluidtransit.routing.DelayModel
import dev.antigravity.fluidtransit.routing.DepartureBoard
import dev.antigravity.fluidtransit.routing.NextDeparture
import dev.antigravity.fluidtransit.routing.PlacesSearch
import dev.antigravity.fluidtransit.routing.Raptor
import dev.antigravity.fluidtransit.routing.SaveText
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Prove JVM della Fase 5 sul lato ospite del ponte PampAI/Aria:
 * - scheda risultati v1 `bus/departures` (F8.124 / F8.124c) e sua validazione `ToolCard.validate()`;
 * - `describe()` senza effetti collaterali su tutti e 9 gli strumenti con conferma;
 * - `execute()` con `ToolOutcome` tipizzato e `ToolOperationRef` (`ToolExecution`, F9.10b / F8.138);
 * - isolamento delle pure letture (`preferiti_elenco`, `routine_elenco`) fuori da `ACTION_TOOLS` (F8.123).
 */
class Fase5BridgeAndCardTest {

    private val now = Instant.parse("2026-09-30T06:00:00Z")
    private val nowEpoch = now.epochSecond
    private val rome = ZoneId.of("Europe/Rome")

    private fun row(
        line: String = "12",
        destination: String = "Stazione SMN",
        deltaSec: Long = 300L,
        delaySec: Int? = 120,
        certainty: Certainty? = Certainty.DECLARED,
        canceled: Boolean = false,
        skipped: Boolean = false,
        colorRgb: Int = 0xE67E22,
        stopName: String = "Soderini",
    ): NextDeparture = NextDeparture(
        tripIndex = 1,
        patternIndex = 0,
        routeIndex = 1,
        stopIndex = 1,
        positionInPattern = 0,
        scheduledEpoch = nowEpoch + deltaSec - (delaySec ?: 0),
        delaySeconds = delaySec,
        certainty = certainty,
        ageSeconds = 12,
        canceled = canceled,
        skipped = skipped,
        monitored = certainty == Certainty.DECLARED,
        line = line,
        destination = destination,
        colorRgb = colorRgb,
        stopName = stopName,
    )

    private class RecordingSink(var outcome: ActionOutcome = ActionOutcome.DONE) : ActionSink {
        val actions = mutableListOf<AssistantAction>()
        override suspend fun perform(action: AssistantAction): ActionOutcome {
            actions += action
            return outcome
        }
    }

    private class FakeBridge(
        val stops: List<StopHit> = listOf(StopHit("ab12cd", 1, "Soderini", 43.77, 11.24)),
        val routes: List<RouteHit> = listOf(RouteHit(7, "12", "Piazzale Michelangelo")),
        var saved: List<SavedPlaceInfo> = listOf(
            SavedPlaceInfo(10L, "Casa", 43.77, 11.25),
        ),
        var routinesList: List<RoutineInfo> = listOf(
            RoutineInfo(
                id = 42L,
                label = "Lavoro",
                destination = "Careggi",
                days = setOf(1, 2, 3, 4, 5),
                anchor = "arrive",
                anchorMinutes = 8 * 60 + 30,
                enabled = true,
                lastAdvice = "Esci alle 07:55",
            ),
        ),
        val starredStopsList: List<StarredStop> = listOf(StarredStop("ab12cd", "Soderini")),
        val starredRoutesList: List<StarredRoute> = listOf(StarredRoute("ff01", "12")),
        var refreshResponse: String = "aggiornati: versione 20260930",
        override val savedPlacesReadable: Boolean = true,
        override val routinesReadable: Boolean = true,
        override val favoritesReadable: Boolean = true,
    ) : TransitBridge {
        override val reader: BundleReader? = null
        override val places: PlacesSearch? = null
        override val delays: DelayModel? = null
        override val here: Pair<Double, Double> = 43.77 to 11.24
        override val looking: Pair<Double, Double>? = null
        override suspend fun plan(
            fromLat: Double,
            fromLon: Double,
            toLat: Double,
            toLon: Double,
            departAtEpoch: Long?,
            arriveByEpoch: Long?,
        ): List<Raptor.Journey> = emptyList()

        override suspend fun ensureLive(vehicles: Boolean) = Unit
        override fun findStops(query: String, limit: Int): List<StopHit> =
            stops.filter { it.name.contains(query, ignoreCase = true) }.take(limit)

        override fun findRoutes(query: String, limit: Int): List<RouteHit> =
            routes.filter { it.shortName.equals(query, ignoreCase = true) }.take(limit)

        override fun vehiclesOfRoute(routeIndex: Int): List<LiveVehicle>? = null
        override fun savedPlaces(): List<NamedPoint> =
            saved.map { NamedPoint(it.label, "", it.lat, it.lon) }

        override fun savedPlacesWithId(): List<SavedPlaceInfo> = saved
        override fun favouriteStops(): List<NamedPoint> = emptyList()
        override fun favouriteRouteNames(): List<String> = listOf("12")
        override suspend fun alerts(): List<String> = emptyList()
        override fun starredStops(): List<StarredStop> = starredStopsList
        override fun starredRoutes(): List<StarredRoute> = starredRoutesList
        override fun routines(): List<RoutineInfo> = routinesList
        override fun dataStatus(nowEpoch: Long): String = "Orari aggiornati, live attivo (proxy, 15 s fa)"
        override suspend fun refreshData(nowEpoch: Long): String = refreshResponse
    }

    private fun ctx(
        bridge: FakeBridge = FakeBridge(),
        sink: RecordingSink = RecordingSink(),
        nowMillis: Long = now.toEpochMilli(),
    ) =
        ToolContext(
            transit = bridge,
            locale = Locale.ITALY,
            zone = rome,
            nowMillis = nowMillis,
            actionsEnabled = true,
            actions = sink,
        )

    // ------------------------------------------------- ToolCard v1 bus/departures

    @Test
    fun `scheda bus departures valida e canonica per live stimato e programmato`() {
        val board = DepartureBoard(
            stopIndex = 1,
            stopName = "Soderini",
            computedAtEpoch = nowEpoch,
            rows = listOf(
                row(line = "12", destination = "Stazione SMN", deltaSec = 180, delaySec = 120, certainty = Certainty.DECLARED, colorRgb = 0xE67E22),
                row(line = "6", destination = "Novoli", deltaSec = 420, delaySec = 0, certainty = Certainty.ESTIMATED, colorRgb = 0x2980B9),
                row(line = "C3", destination = "Leopolda", deltaSec = 900, delaySec = null, certainty = null, colorRgb = 0x27AE60),
            ),
        )
        val card = TransitToolCards.departures(board, stopHashHex = "AB12CD")
        assertNotNull("La scheda valida deve superare ToolCard.validated()", card)
        card!!
        assertEquals("bus", card.domain)
        assertEquals("departures", card.view)
        assertEquals(1, card.version)
        assertEquals("fluidtransit://stop/ab12cd", card.open)
        assertTrue("validate() deve restituire true", card.validate())

        val deps: JsonArray = card.fields["departures"]!!.jsonArray
        assertEquals(3, deps.size)
        val first = deps[0].jsonObject
        assertEquals("12", first["line"]!!.jsonPrimitive.content)
        assertEquals("Stazione SMN", first["destination"]!!.jsonPrimitive.content)
        assertEquals(3, first["minutes"]!!.jsonPrimitive.int)
        assertEquals("live", first["source"]!!.jsonPrimitive.content)
        assertEquals("#E67E22", first["lineColor"]!!.jsonPrimitive.content)
        assertEquals(2, first["delayMinutes"]!!.jsonPrimitive.int)

        assertEquals("estimated", deps[1].jsonObject["source"]!!.jsonPrimitive.content)
        assertEquals("scheduled", deps[2].jsonObject["source"]!!.jsonPrimitive.content)
        assertNull(deps[2].jsonObject["delayMinutes"])
    }

    @Test
    fun `scheda bus departures scarta cancellate saltate oltre 180 minuti e limita a 8 righe`() {
        val rows = buildList {
            add(row(line = "C1", deltaSec = 60, canceled = true))
            add(row(line = "S1", deltaSec = 120, skipped = true))
            add(row(line = "PAST", deltaSec = -120))
            add(row(line = "FAR", deltaSec = 181 * 60L))
            repeat(10) { i -> add(row(line = "${i + 1}", deltaSec = (i + 1) * 60L)) }
        }
        val board = DepartureBoard(1, "Careggi", nowEpoch, rows)
        val card = TransitToolCards.departures(board, stopHashHex = "non-valido?name=x")
        assertNotNull(card)
        assertNull("Un hash malformato non deve produrre un deep link open", card!!.open)
        val deps = card.fields["departures"]!!.jsonArray
        assertEquals(8, deps.size)
        assertEquals("1", deps[0].jsonObject["line"]!!.jsonPrimitive.content)
        assertEquals("8", deps[7].jsonObject["line"]!!.jsonPrimitive.content)
        assertTrue(card.validate())
    }

    @Test
    fun `scheda bus departures nulla se nessuna partenza valida`() {
        val board = DepartureBoard(
            stopIndex = 1,
            stopName = "Soderini",
            computedAtEpoch = nowEpoch,
            rows = listOf(row(canceled = true), row(deltaSec = 200 * 60L)),
        )
        assertNull(TransitToolCards.departures(board, stopHashHex = "ab12"))
    }

    // ------------------------------------------------- Classificazione F8.123 / F8.138

    @Test
    fun `tutti i 27 tool classificati e le letture preferiti e routine restano fuori da ACTION_TOOLS`() {
        val all = AllTools.tools()
        assertEquals(27, all.size)
        assertFalse("preferiti_elenco e' sola lettura (F8.123)", "preferiti_elenco" in TransitToolBridgeSupport.ACTION_TOOLS)
        assertFalse("routine_elenco e' sola lettura (F8.123)", "routine_elenco" in TransitToolBridgeSupport.ACTION_TOOLS)
        assertFalse("preferiti_elenco non chiede conferma", "preferiti_elenco" in TransitToolBridgeSupport.CONFIRMED_TOOLS)
        assertFalse("routine_elenco non chiede conferma", "routine_elenco" in TransitToolBridgeSupport.CONFIRMED_TOOLS)
        assertTrue(TransitToolBridgeSupport.CONFIRMED_TOOLS.all { it in TransitToolBridgeSupport.ACTION_TOOLS })
        assertEquals(9, TransitToolBridgeSupport.CONFIRMED_TOOLS.size)
    }

    // ------------------------------------------------- describe() su tutti e 9 i tool confermati

    @Test
    fun `describe restituisce parole italiane senza mai eseguire azioni reali sui 9 tool confermati`() = runBlocking {
        val byName = AllTools.tools().associateBy { it.name }
        val cases: List<Pair<String, JsonObject>> = listOf(
            "avvia_navigazione" to buildJsonObject { put("a", "Soderini") },
            "salva_posto" to buildJsonObject { put("nome", "Ufficio"); put("dove", "Soderini") },
            "metti_stella" to buildJsonObject { put("cosa", "Soderini") },
            "crea_routine" to buildJsonObject {
                put("a", "Soderini")
                put("giorni", "feriali")
                put("ora", "08:00")
                put("tipo", "arriva")
            },
            "togli_stella" to buildJsonObject { put("cosa", "Soderini") },
            "posto_rimuovi" to buildJsonObject { put("nome", "Casa") },
            "routine_modifica" to buildJsonObject { put("quale", "Lavoro"); put("attiva", false) },
            "routine_rimuovi" to buildJsonObject { put("quale", "Lavoro") },
            "stato_dati" to buildJsonObject { put("aggiorna", true) },
            "stato_dati" to buildJsonObject { put("aggiorna", false) },
        )

        for ((name, args) in cases) {
            val sink = RecordingSink()
            val tool = requireNotNull(byName[name]) { "Tool mancante: $name" }
            val text = TransitToolBridgeSupport.describe(tool, args, ctx(sink = sink))
            assertNotNull("describe() non deve essere null per $name ($args)", text)
            assertTrue("title vuoto per $name", text!!.title.isNotBlank())
            assertTrue("detail vuoto per $name", !text.detail.isNullOrBlank())
            assertTrue(
                "describe() non deve mai produrre effetti collaterali reali su $name",
                sink.actions.isEmpty(),
            )
        }
    }

    // ------------------------------------------------- execute() esiti tipizzati + ToolExecution

    @Test
    fun `execute restituisce COMPLETED e ToolOperationRef solo quando ActionOutcome e DONE`() = runBlocking {
        val tool = AllTools.tools().first { it.name == "metti_stella" }
        val args = buildJsonObject { put("cosa", "Soderini") }

        val okSink = RecordingSink(ActionOutcome.DONE)
        val okOut = TransitToolBridgeSupport.execute(
            tool = tool,
            args = args,
            ctx = ctx(sink = okSink),
            execution = ToolExecution("op-star-1"),
        )
        assertEquals(ToolOutcome.COMPLETED, okOut.result?.outcome)
        assertEquals("op-star-1", okOut.result?.operation?.id)
        assertEquals("bus", okOut.result?.operation?.source)
        assertNull(okOut.result?.error)

        val noMapSink = RecordingSink(ActionOutcome.NO_MAP)
        val noMapOut = TransitToolBridgeSupport.execute(
            tool = tool,
            args = args,
            ctx = ctx(sink = noMapSink),
            execution = ToolExecution("op-star-2"),
        )
        assertEquals(ToolOutcome.ERROR, noMapOut.result?.outcome)
        assertEquals("no_map", noMapOut.result?.error?.code)
        assertEquals(true, noMapOut.result?.error?.retryable)
        assertEquals("op-star-2", noMapOut.result?.operation?.id)

        val rejSink = RecordingSink(ActionOutcome.REJECTED)
        val rejOut = TransitToolBridgeSupport.execute(
            tool = tool,
            args = args,
            ctx = ctx(sink = rejSink),
            execution = ToolExecution("op-star-3"),
        )
        assertEquals(ToolOutcome.ERROR, rejOut.result?.outcome)
        assertEquals("rejected", rejOut.result?.error?.code)
        assertEquals(false, rejOut.result?.error?.retryable)
    }

    @Test
    fun `execute su stato_dati in sola lettura restituisce COMPLETED senza passare da ActionSink`() = runBlocking {
        val tool = AllTools.tools().first { it.name == "stato_dati" }
        val sink = RecordingSink()
        val out = TransitToolBridgeSupport.execute(
            tool = tool,
            args = buildJsonObject { put("aggiorna", false) },
            ctx = ctx(sink = sink),
            execution = ToolExecution("op-status-1"),
        )
        assertEquals(ToolOutcome.COMPLETED, out.result?.outcome)
        assertEquals("op-status-1", out.result?.operation?.id)
        assertTrue(sink.actions.isEmpty())
    }

    @Test
    fun `scheda bus departures usa arrotondamento Times coerente con il testo`() {
        val board = DepartureBoard(
            stopIndex = 1,
            stopName = "Soderini",
            computedAtEpoch = nowEpoch,
            rows = listOf(
                // 59 s -> 1 min (Times.minutesUntil), 90 s di ritardo -> +2 min (Times.toMinutes)
                row(line = "12", deltaSec = 59, delaySec = 90, certainty = Certainty.DECLARED),
            ),
        )
        val card = TransitToolCards.departures(board, stopHashHex = "ab12")!!
        val dep = card.fields["departures"]!!.jsonArray[0].jsonObject
        assertEquals(1, dep["minutes"]!!.jsonPrimitive.int)
        assertEquals(2, dep["delayMinutes"]!!.jsonPrimitive.int)
    }

    @Test
    fun `stato_dati aggiorna distingue completato in corso e fallito e timeout mappa diventa UNCERTAIN`() = runBlocking {
        val statusTool = AllTools.tools().first { it.name == "stato_dati" }
        val args = buildJsonObject { put("aggiorna", true) }

        val bridgeDone = FakeBridge(refreshResponse = "aggiornati: versione 20261208")
        val doneOut = TransitToolBridgeSupport.execute(statusTool, args, ctx(bridgeDone), ToolExecution("op-r1"))
        assertEquals(ToolOutcome.COMPLETED, doneOut.result?.outcome)

        val bridgeRunning = FakeBridge(refreshResponse = "controllo avviato, ancora in corso")
        val runningOut = TransitToolBridgeSupport.execute(statusTool, args, ctx(bridgeRunning), ToolExecution("op-r2"))
        assertEquals(ToolOutcome.ACCEPTED, runningOut.result?.outcome)
        assertEquals(bridgeRunning.refreshResponse, runningOut.text)

        val bridgeFailed = FakeBridge(refreshResponse = "non aggiornati: nessuna rete")
        val failedOut = TransitToolBridgeSupport.execute(statusTool, args, ctx(bridgeFailed), ToolExecution("op-r3"))
        assertEquals(ToolOutcome.ERROR, failedOut.result?.outcome)
        assertEquals("refresh_failed", failedOut.result?.error?.code)
        assertEquals(bridgeFailed.refreshResponse, failedOut.text)

        // Timeout su azione mappa consegnata -> UNCERTAIN non riprovabile
        val navTool = AllTools.tools().first { it.name == "avvia_navigazione" }
        val timeoutSink = RecordingSink(ActionOutcome.TIMEOUT)
        val timeoutOut = TransitToolBridgeSupport.execute(
            tool = navTool,
            args = buildJsonObject { put("a", "Soderini") },
            ctx = ctx(sink = timeoutSink),
            execution = ToolExecution("op-nav-timeout"),
        )
        assertEquals(ToolOutcome.UNCERTAIN, timeoutOut.result?.outcome)
        assertEquals(false, timeoutOut.result?.error?.retryable)
        assertTrue("Il testo timeout deve dire esito incerto", timeoutOut.text.contains("esito incerto"))
        assertFalse("Il testo timeout non deve negare l'esecuzione", timeoutOut.text.contains("non fatto"))
        assertFalse("Il testo timeout non deve mentire sulla conferma", timeoutOut.text.contains("nessuna conferma"))
    }

    @Test
    fun `una lettura fallita non diventa un posto una routine o una stella inesistenti`() = runBlocking {
        val sink = RecordingSink()
        val bridge = FakeBridge(
            saved = emptyList(), routinesList = emptyList(), starredStopsList = emptyList(), starredRoutesList = emptyList(),
            savedPlacesReadable = false, routinesReadable = false, favoritesReadable = false,
        )
        val context = ctx(bridge, sink)
        val casa = buildJsonObject { put("nome", "Casa") }
        val routine = buildJsonObject { put("quale", "Lavoro"); put("attiva", false) }
        val stella = buildJsonObject { put("cosa", "Soderini") }
        assertEquals(SaveText.READ_FAILED, RemoveSavedPlaceTool().answer(casa, context))
        assertEquals(SaveText.READ_FAILED, RoutineRemoveTool().answer(routine, context))
        assertEquals(SaveText.READ_FAILED, RoutineUpdateTool().answer(routine, context))
        assertEquals(SaveText.READ_FAILED, UnstarTool().answer(stella, context))
        assertTrue(sink.actions.isEmpty())
        // Anche gli elenchi: «non ci sono routine» era una risposta falsa.
        val vuoto = buildJsonObject {}
        for (tool in listOf(FavouritesTool(), RoutineListTool(), SavedPlacesTool())) {
            assertEquals(tool.name, SaveText.READ_FAILED, tool.answer(vuoto, context))
        }
    }

    @Test
    fun `la ricerca in un archivio parziale ammette solo le voci che ha trovato`() = runBlocking {
        val sink = RecordingSink()
        val bridge = FakeBridge(savedPlacesReadable = false, routinesReadable = false, favoritesReadable = false)
        val context = ctx(bridge, sink)
        for ((tool, field, target) in listOf(
            Triple(RemoveSavedPlaceTool(), "nome", "Casa"),
            Triple(RoutineRemoveTool(), "quale", "#42"),
            Triple(UnstarTool(), "cosa", "Soderini"),
            Triple(UnstarTool(), "cosa", "12"),
        )) {
            val missing = buildJsonObject { put(field, "Assente") }
            val found = buildJsonObject { put(field, target) }
            val before = sink.actions.size
            assertEquals(SaveText.READ_FAILED, tool.answer(missing, context))
            assertEquals(before, sink.actions.size)
            assertNotNull(TransitToolBridgeSupport.describe(tool, found, context))
            val output = TransitToolBridgeSupport.execute(tool, found, context, execution = null)
            assertEquals(ToolOutcome.COMPLETED, output.result?.outcome)
            assertEquals(before + 1, sink.actions.size)
        }
    }

    @Test
    fun `posto_rimuovi e routine_rimuovi rifiutano ambiguita e bloccano bersaglio cambiato tra describe ed execute`() = runBlocking {
        TransitToolBridgeSupport.clearPinnedTargetsForTest()
        val rmPlace = AllTools.tools().first { it.name == "posto_rimuovi" }
        val rmRoutine = AllTools.tools().first { it.name == "routine_rimuovi" }

        // Ambiguita': due posti che contengono "Lavoro" -> nessuna eliminazione silenziosa
        val ambiguousBridge = FakeBridge(
            saved = listOf(
                SavedPlaceInfo(1L, "Lavoro centro", 43.77, 11.25),
                SavedPlaceInfo(2L, "Lavoro nord", 43.80, 11.24),
            ),
            routinesList = listOf(
                RoutineInfo(10L, "Lavoro mattina", "Careggi", setOf(1), "arrive", 480, true, null),
                RoutineInfo(20L, "Lavoro sera", "Novoli", setOf(1), "arrive", 1080, true, null),
            ),
        )
        val sinkAmb = RecordingSink()
        val placeAmb = rmPlace.answer(buildJsonObject { put("nome", "Lavoro") }, ctx(ambiguousBridge, sinkAmb))
        assertTrue(placeAmb.contains("più di un posto"))
        val routineAmb = rmRoutine.answer(buildJsonObject { put("quale", "Lavoro") }, ctx(ambiguousBridge, sinkAmb))
        assertTrue(routineAmb.contains("più di una routine"))
        assertTrue(sinkAmb.actions.isEmpty())

        // TOCTOU: describe() risolve #42, poi #42 sparisce e #99 diventa l'unico match prima di execute()
        val shiftingBridge = FakeBridge(
            routinesList = listOf(
                RoutineInfo(42L, "Lavoro mattina", "Careggi", setOf(1), "arrive", 480, true, null),
            ),
        )
        val shiftArgs = buildJsonObject { put("quale", "Lavoro") }
        val described = TransitToolBridgeSupport.describe(rmRoutine, shiftArgs, ctx(shiftingBridge))
        assertNotNull(described)

        shiftingBridge.routinesList = listOf(
            RoutineInfo(99L, "Lavoro sera", "Novoli", setOf(1), "arrive", 1080, true, null),
        )
        val realSink = RecordingSink(ActionOutcome.DONE)
        val execOut = TransitToolBridgeSupport.execute(
            tool = rmRoutine,
            args = shiftArgs,
            ctx = ctx(shiftingBridge, realSink),
            execution = ToolExecution("op-toctou"),
        )
        assertEquals(ToolOutcome.ERROR, execOut.result?.outcome)
        assertEquals("target_changed", execOut.result?.error?.code)
        assertTrue("Non deve mai rimuovere la routine sbagliata (#99)", realSink.actions.isEmpty())
    }

    @Test
    fun `routine_rimuovi richiede una conferma valida e la usa una volta sola`() = runBlocking {
        TransitToolBridgeSupport.clearPinnedTargetsForTest()
        val tool = AllTools.tools().first { it.name == "routine_rimuovi" }
        val args = buildJsonObject { put("quale", "Lavoro") }
        val bridge = FakeBridge()
        val sink = RecordingSink()
        assertNotNull(TransitToolBridgeSupport.describe(tool, args, ctx(bridge)))
        bridge.routinesList = listOf(RoutineInfo(99L, "Lavoro", "Novoli", setOf(1), "arrive", 480, true, null))
        val expiredCtx = ctx(bridge, sink, nowMillis = now.plusSeconds(5 * 60L).toEpochMilli())

        val expired = TransitToolBridgeSupport.execute(tool, args, expiredCtx, ToolExecution("op-expired"))
        assertEquals("target_changed", expired.result?.error?.code)
        assertTrue(sink.actions.isEmpty())

        assertNotNull(TransitToolBridgeSupport.describe(tool, args, expiredCtx))
        val completed = TransitToolBridgeSupport.execute(tool, args, expiredCtx, ToolExecution("op-fresh"))
        assertEquals(ToolOutcome.COMPLETED, completed.result?.outcome)
        assertEquals(99L, (sink.actions.single() as AssistantAction.RemoveRoutine).id)

        val replay = TransitToolBridgeSupport.execute(tool, args, expiredCtx, ToolExecution("op-replay"))
        assertEquals("target_changed", replay.result?.error?.code)
        assertEquals(1, sink.actions.size)
    }
}
