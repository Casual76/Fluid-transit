package dev.antigravity.fluidtransit.ai.tools

import dev.antigravity.fluidengine.ai.tools.Args.bool
import dev.antigravity.fluidengine.ai.tools.Args.int
import dev.antigravity.fluidengine.ai.tools.Args.list
import dev.antigravity.fluidengine.ai.tools.Args.str
import dev.antigravity.fluidengine.ai.tools.Schema
import dev.antigravity.fluidengine.ai.tools.ToolText
import dev.antigravity.fluidtransit.routing.DaysText
import dev.antigravity.fluidtransit.routing.SaveText
import dev.antigravity.fluidtransit.routing.Times
import kotlinx.serialization.json.JsonObject

/** Lo stato dell'orario offline, e con `aggiorna` lo riscarica (chiede conferma: consuma rete). */
class DataStatusTool : TransitTool {
  override val name = "stato_dati"
  override val group = ToolGroup.APP
  override val description = "Se l'orario offline è scaricato e aggiornato; con aggiorna=si lo riscarica (chiede conferma). Da usare quando gli orari sembrano vecchi o mancano."
  override val parameters = Schema.obj(mapOf("aggiorna" to Schema.bool("true per riscaricare l'orario")))

  override suspend fun answer(args: JsonObject, ctx: ToolContext): String {
    if (args.bool("aggiorna") != true) {
      return ToolText.build {
        line("orario offline", ctx.transit.dataStatus(ctx.nowEpoch))
        line("dati dal vivo", ctx.transit.realtimeStatus())
      }
    }
    if (!ctx.actionsEnabled) return ACTIONS_OFF
    val outcome = ctx.actions.perform(AssistantAction.RefreshData)
    if (outcome != ActionOutcome.DONE) return outcomeText(outcome, "")
    // DONE conferma l'avvio del controllo. Il risultato arriva solo qui.
    val result = ctx.transit.refreshData(ctx.nowEpoch)
    return if (result.startsWith("aggiornati:") || result.startsWith("già aggiornati")) "fatto: $result" else result
  }
}

/** I preferiti dell'utente: fermate con la stella, linee con la stella, posti salvati. */
class FavouritesTool : TransitTool {
  override val name = "preferiti_elenco"
  override val group = ToolGroup.APP
  override val description = "I preferiti dell'utente: le fermate e le linee con la stella, e i posti salvati con il loro nome."
  override val parameters = Schema.obj(emptyMap())

  override suspend fun answer(args: JsonObject, ctx: ToolContext): String {
    val stops = ctx.transit.starredStops()
    val stopsRead = ctx.transit.favoritesReadable
    val routes = ctx.transit.starredRoutes()
    val starsRead = stopsRead && ctx.transit.favoritesReadable
    val places = ctx.transit.savedPlacesWithId()
    val complete = starsRead && ctx.transit.savedPlacesReadable
    if (stops.isEmpty() && routes.isEmpty() && places.isEmpty()) {
      return if (complete) "non ci sono preferiti: niente stelle e nessun posto salvato" else SaveText.READ_FAILED
    }
    return ToolText.build {
      if (!complete) line(SaveText.READ_PARTIAL)
      if (stops.isNotEmpty()) line("fermate con la stella", stops.joinToString(", ") { it.name })
      if (routes.isNotEmpty()) line("linee con la stella", routes.joinToString(", ") { it.shortName })
      if (places.isNotEmpty()) line("posti salvati", places.joinToString(", ") { it.label })
    }
  }
}

/** Toglie la stella a una fermata o a una linea (con conferma). */
class UnstarTool : TransitTool {
  override val name = "togli_stella"
  override val group = ToolGroup.APP
  override val description = "Toglie la stella a una fermata o a una linea che ce l'ha. Chiede conferma."
  override val parameters = Schema.obj(mapOf("cosa" to Schema.str("il nome della fermata o il numero della linea")), required = listOf("cosa"))

  override suspend fun answer(args: JsonObject, ctx: ToolContext): String {
    if (!ctx.actionsEnabled) return ACTIONS_OFF
    val query = args.str("cosa")?.lowercase()?.trim() ?: return "errore: dimmi cosa"
    val stops = ctx.transit.starredStops()
    // Dopo un errore le linee riprovano a leggere lo stesso file: quel
    // secondo tentativo non deve far passare per completo il primo.
    val stopsRead = ctx.transit.favoritesReadable
    val routes = ctx.transit.starredRoutes()
    val complete = stopsRead && ctx.transit.favoritesReadable
    // Prima il nome esatto, poi la sottostringa, e se la sottostringa ne prende piu' di una si
    // chiede quale: "togli la stella a Stazione" toglieva la prima fermata che conteneva la
    // parola, e sulla scheda di conferma c'era solo quel nome da leggere.
    val exactStops = stops.filter { it.name.lowercase() == query }
    val exactRoutes = routes.filter { it.shortName.lowercase() == query }
    // Un nome esatto vince anche se altre cose lo contengono.
    val (stopCandidates, routeCandidates) = if (exactStops.isNotEmpty() || exactRoutes.isNotEmpty()) {
      exactStops to exactRoutes
    } else {
      stops.filter { it.name.lowercase().contains(query) } to routes.filter { it.shortName.lowercase().contains(query) }
    }
    if (stopCandidates.size + routeCandidates.size > 1) {
      val names = stopCandidates.map { it.name } + routeCandidates.map { "linea ${it.shortName}" }
      return "\"$query\" può essere più di una cosa con la stella: ${names.joinToString(", ")}. Chiedi all'utente quale"
    }
    stopCandidates.firstOrNull()?.let { stop ->
      return outcomeText(ctx.actions.perform(AssistantAction.UnstarStop(stop.idHashHex, stop.name)), "fatto: stella tolta a ${stop.name}")
    }
    routeCandidates.firstOrNull()?.let { route ->
      return outcomeText(ctx.actions.perform(AssistantAction.UnstarRoute(route.idHashHex, route.shortName)), "fatto: stella tolta alla linea ${route.shortName}")
    }
    if (!complete) return SaveText.READ_FAILED
    val have = stops.map { it.name } + routes.map { it.shortName }
    return if (have.isEmpty()) "non c'è nessuna stella da togliere" else "\"$query\" non ha la stella; ce l'hanno: ${have.joinToString(", ")}"
  }
}

/** Toglie un posto salvato (con conferma). */
class RemoveSavedPlaceTool : TransitTool {
  override val name = "posto_rimuovi"
  override val group = ToolGroup.APP
  override val description = "Toglie un posto salvato dall'elenco (casa, lavoro, un indirizzo). Chiede conferma."
  override val parameters = Schema.obj(mapOf("nome" to Schema.str("il nome del posto salvato")), required = listOf("nome"))

  override suspend fun answer(args: JsonObject, ctx: ToolContext): String {
    if (!ctx.actionsEnabled) return ACTIONS_OFF
    val query = args.str("nome")?.lowercase()?.trim() ?: return "errore: dimmi quale posto"
    val places = ctx.transit.savedPlacesWithId()
    val complete = ctx.transit.savedPlacesReadable
    val byId = query.removePrefix("#").toLongOrNull()?.let { id -> places.filter { it.id == id } }.orEmpty()
    val exact = places.filter { it.label.lowercase() == query }
    val candidates = byId.ifEmpty { exact.ifEmpty { places.filter { it.label.lowercase().contains(query) } } }
    if (candidates.isEmpty() && !complete) return SaveText.READ_FAILED
    if (places.isEmpty()) return "non ci sono posti salvati"
    if (candidates.size > 1) {
      val sameLabels = candidates.map { it.label.lowercase() }.distinct().size < candidates.size
      val list = candidates.joinToString(", ") { if (sameLabels) "#${it.id} ${it.label}" else it.label }
      return "\"$query\" può essere più di un posto salvato: $list. Chiedi all'utente quale"
    }
    val place = candidates.firstOrNull()
      ?: return "\"$query\" non è fra i posti salvati; ci sono: ${places.joinToString(", ") { it.label }}"
    return outcomeText(ctx.actions.perform(AssistantAction.RemoveSavedPlace(place.id, place.label)), "fatto: ${place.label} tolto dai posti salvati")
  }
}

/** Ferma la navigazione in corso. */
class StopNavigationTool : TransitTool {
  override val name = "ferma_navigazione"
  override val group = ToolGroup.APP
  override val description = "Ferma la navigazione passo passo in corso."
  override val parameters = Schema.obj(emptyMap())

  override suspend fun answer(args: JsonObject, ctx: ToolContext): String {
    if (!ctx.actionsEnabled) return ACTIONS_OFF
    val running = ctx.transit.navigationLabel() ?: return "non c'è nessuna navigazione in corso"
    return outcomeText(ctx.actions.perform(AssistantAction.StopNavigation), "fatto: navigazione fermata ($running)")
  }
}

/** Le routine: i viaggi ricorrenti che l'app calcola da sola prima che serva partire. */
class RoutineListTool : TransitTool {
  override val name = "routine_elenco"
  override val group = ToolGroup.ROUTINE
  override val description = "Le routine dell'utente: destinazione, giorni, ora, se sono accese, e l'ultimo consiglio calcolato."
  override val parameters = Schema.obj(emptyMap())

  override suspend fun answer(args: JsonObject, ctx: ToolContext): String {
    val routines = ctx.transit.routines()
    val complete = ctx.transit.routinesReadable
    if (routines.isEmpty()) return if (complete) "non ci sono routine: si creano con crea_routine" else SaveText.READ_FAILED
    return ToolText.build {
      if (!complete) line(SaveText.READ_PARTIAL)
      line("routine", routines.size)
      routines.forEach { r ->
        line(
          "#${r.id} ${r.label} → ${r.destination} · ${DaysText.label(r.days)} · ${if (r.anchor == "arrive") "arrivo" else "partenza"} alle ${Times.clockOfDay(r.anchorMinutes)}" +
            (if (r.enabled) "" else " · spenta") + (r.lastAdvice?.takeIf { it.isNotBlank() }?.let { " · ultimo consiglio: $it" } ?: ""),
        )
      }
    }
  }
}

/** Accende, spegne o sposta l'ora di una routine (con conferma). */
class RoutineUpdateTool : TransitTool {
  override val name = "routine_modifica"
  override val group = ToolGroup.ROUTINE
  override val description = "Accende o spegne una routine. Chiede conferma."
  override val parameters = Schema.obj(
    mapOf(
      "quale" to Schema.str("l'id della routine o parole del suo nome"),
      "attiva" to Schema.bool("true per accenderla, false per spegnerla"),
    ),
    required = listOf("quale", "attiva"),
  )

  override suspend fun answer(args: JsonObject, ctx: ToolContext): String {
    if (!ctx.actionsEnabled) return ACTIONS_OFF
    val query = args.str("quale")
    val routine = when (val match = findRoutine(query, ctx)) {
      is RoutineMatch.Found -> match.routine
      is RoutineMatch.Ambiguous -> return "\"$query\" può essere più di una routine: " +
        match.matches.joinToString(", ") { "#${it.id} ${it.label}" } +
        ". Chiedi all'utente quale (o usa l'id #...)"
      RoutineMatch.Unreadable -> return SaveText.READ_FAILED
      RoutineMatch.NotFound -> return "routine non trovata: guarda routine_elenco"
    }
    val enabled = args.bool("attiva") ?: return "errore: dimmi se accenderla o spegnerla"
    if (routine.enabled == enabled) return "la routine \"${routine.label}\" è già ${if (enabled) "accesa" else "spenta"}"
    return outcomeText(
      ctx.actions.perform(AssistantAction.SetRoutineEnabled(routine.id, routine.label, enabled)),
      "fatto: routine \"${routine.label}\" ${if (enabled) "accesa" else "spenta"}",
    )
  }
}

/** Toglie una routine (con conferma). */
class RoutineRemoveTool : TransitTool {
  override val name = "routine_rimuovi"
  override val group = ToolGroup.ROUTINE
  override val description = "Toglie una routine dall'elenco. Chiede conferma."
  override val parameters = Schema.obj(mapOf("quale" to Schema.str("l'id della routine o parole del suo nome")), required = listOf("quale"))

  override suspend fun answer(args: JsonObject, ctx: ToolContext): String {
    if (!ctx.actionsEnabled) return ACTIONS_OFF
    val query = args.str("quale")
    val routine = when (val match = findRoutine(query, ctx)) {
      is RoutineMatch.Found -> match.routine
      is RoutineMatch.Ambiguous -> return "\"$query\" può essere più di una routine: " +
        match.matches.joinToString(", ") { "#${it.id} ${it.label}" } +
        ". Chiedi all'utente quale (o usa l'id #...)"
      RoutineMatch.Unreadable -> return SaveText.READ_FAILED
      RoutineMatch.NotFound -> return "routine non trovata: guarda routine_elenco"
    }
    return outcomeText(ctx.actions.perform(AssistantAction.RemoveRoutine(routine.id, routine.label)), "fatto: routine \"${routine.label}\" tolta")
  }
}

private sealed interface RoutineMatch {
  class Found(val routine: RoutineInfo) : RoutineMatch
  class Ambiguous(val matches: List<RoutineInfo>) : RoutineMatch
  data object NotFound : RoutineMatch
  data object Unreadable : RoutineMatch
}

/**
 * Una routine come la nomina il modello: per id (#N) o per nome. Come per
 * `UnstarTool`, una corrispondenza parziale su piu' routine non sceglie mai la
 * prima a caso: chiede disambiguazione prima di modificare o rimuovere.
 */
private fun findRoutine(raw: String?, ctx: ToolContext): RoutineMatch {
  val key = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return RoutineMatch.NotFound
  val routines = ctx.transit.routines()
  val complete = ctx.transit.routinesReadable
  key.removePrefix("#").toLongOrNull()?.let { id ->
    routines.firstOrNull { it.id == id }?.let { return RoutineMatch.Found(it) }
  }
  val lower = key.lowercase()
  val exact = routines.filter { it.label.lowercase() == lower }
  val candidates = exact.ifEmpty {
    routines.filter { it.label.lowercase().contains(lower) || it.destination.lowercase().contains(lower) }
  }
  return when (candidates.size) {
    0 -> if (complete) RoutineMatch.NotFound else RoutineMatch.Unreadable
    1 -> RoutineMatch.Found(candidates[0])
    else -> RoutineMatch.Ambiguous(candidates)
  }
}

fun appExtraTools(): List<TransitTool> = listOf(
  DataStatusTool(), FavouritesTool(), UnstarTool(), RemoveSavedPlaceTool(), StopNavigationTool(),
  RoutineListTool(), RoutineUpdateTool(), RoutineRemoveTool(),
)
