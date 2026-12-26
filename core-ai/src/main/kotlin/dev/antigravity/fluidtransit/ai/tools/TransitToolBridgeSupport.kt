package dev.antigravity.fluidtransit.ai.tools

import dev.antigravity.fluidengine.ai.tools.Args.bool
import dev.antigravity.fluidengine.ai.tools.ConfirmationText
import dev.antigravity.fluidengine.ai.tools.ToolError
import dev.antigravity.fluidengine.ai.tools.ToolExecution
import dev.antigravity.fluidengine.ai.tools.ToolOperationRef
import dev.antigravity.fluidengine.ai.tools.ToolOutcome
import dev.antigravity.fluidengine.ai.tools.ToolOutput
import dev.antigravity.fluidengine.ai.tools.ToolResultDetails
import kotlinx.serialization.json.JsonObject

/**
 * Metadati e adattatori comuni fra i 27 strumenti di `:core-ai` e il ponte
 * verso PampAI (`TransitToolHostProvider`), tenuti in `:core-ai` cosi' ogni
 * regola (`describe`, `ToolOutcome`, `ToolExecution`, vincolo sul bersaglio
 * confermato e flag lettura/scrittura) e' coperta da prove JVM senza dipendere
 * da Android.
 */
object TransitToolBridgeSupport {

    /** Gli strumenti che scrivono o costano rete e chiedono conferma su PampAI. */
    val CONFIRMED_TOOLS: Set<String> = setOf(
        "avvia_navigazione",
        "salva_posto",
        "metti_stella",
        "crea_routine",
        "togli_stella",
        "posto_rimuovi",
        "routine_modifica",
        "routine_rimuovi",
        "stato_dati",
    )

    /**
     * Gli strumenti che agiscono nell'app invece di leggere soltanto.
     *
     * `preferiti_elenco` e `routine_elenco` stanno nei gruppi `APP`/`ROUTINE`
     * ma sono pure letture: tenerli fuori da [ACTION_TOOLS] li rende usabili
     * anche nelle domande non fidate (F8.123) ed evita esiti di scrittura
     * (F9.10b / F8.138) su una semplice lettura.
     */
    val ACTION_TOOLS: Set<String> = CONFIRMED_TOOLS + setOf("mostra", "ferma_navigazione")

    private const val PIN_TTL_MS = 5 * 60_000L
    private const val MAX_PINNED = 32

    private data class PinKey(val toolName: String, val args: JsonObject)
    private data class PinnedTarget(val fingerprint: String, val expiresAtMillis: Long)

    private val pinLock = Any()
    private val pinnedTargets = LinkedHashMap<PinKey, PinnedTarget>(MAX_PINNED, 0.75f, true)

    internal fun clearPinnedTargetsForTest() {
        synchronized(pinLock) { pinnedTargets.clear() }
    }

    private fun targetFingerprint(action: AssistantAction): String? = when (action) {
        is AssistantAction.RemoveSavedPlace -> "place:${action.id}"
        is AssistantAction.RemoveRoutine -> "routine:${action.id}"
        is AssistantAction.SetRoutineEnabled -> "routine:${action.id}:${action.enabled}"
        is AssistantAction.UnstarStop -> "stop:${action.idHashHex}"
        is AssistantAction.UnstarRoute -> "route:${action.idHashHex}"
        else -> null
    }

    private fun recordPin(toolName: String, args: JsonObject, action: AssistantAction, nowMillis: Long) {
        val fp = targetFingerprint(action) ?: return
        synchronized(pinLock) {
            pruneExpiredLocked(nowMillis)
            pinnedTargets[PinKey(toolName, args)] = PinnedTarget(fp, nowMillis + PIN_TTL_MS)
            while (pinnedTargets.size > MAX_PINNED) {
                val eldest = pinnedTargets.entries.firstOrNull()?.key ?: break
                pinnedTargets.remove(eldest)
            }
        }
    }

    private fun consumePin(toolName: String, args: JsonObject, nowMillis: Long): String? =
        synchronized(pinLock) {
            pruneExpiredLocked(nowMillis)
            pinnedTargets.remove(PinKey(toolName, args))?.fingerprint
        }

    private fun pruneExpiredLocked(nowMillis: Long) {
        val it = pinnedTargets.entries.iterator()
        while (it.hasNext()) {
            if (it.next().value.expiresAtMillis <= nowMillis) it.remove()
        }
    }

    /**
     * Genera titolo e dettaglio della scheda di conferma di PampAI (`AiTool.describe`)
     * eseguendo la sola risoluzione a vuoto dello strumento tramite un [ActionSink]
     * che cattura l'[AssistantAction] senza mai applicarla (zero effetti collaterali).
     *
     * Per le azioni distruttive o di modifica per nome/id fissa l'impronta del bersaglio
     * risolto cosi' [execute] non puo' mai rimuovere un elemento diverso se la lista
     * cambia mentre il foglio di conferma e' aperto.
     */
    suspend fun describe(
        tool: TransitTool,
        args: JsonObject,
        ctx: ToolContext,
    ): ConfirmationText? {
        if (tool.name !in CONFIRMED_TOOLS) return null
        if (tool.name == "stato_dati" && args.bool("aggiorna") != true) {
            return ConfirmationText(
                title = "Controlla stato dati",
                detail = "Legge lo stato degli orari offline e del tempo reale.",
            )
        }
        var captured: AssistantAction? = null
        val dryCtx = ToolContext(
            transit = ctx.transit,
            locale = ctx.locale,
            zone = ctx.zone,
            nowMillis = ctx.nowMillis,
            actionsEnabled = true,
            actions = object : ActionSink {
                override suspend fun perform(action: AssistantAction): ActionOutcome {
                    captured = action
                    return ActionOutcome.REJECTED
                }
            },
        )
        runCatching { tool.answer(args, dryCtx) }
        val action = captured ?: return null
        recordPin(tool.name, args, action, ctx.nowMillis)
        return ActionText.confirmationText(action)
    }

    /**
     * Esegue [tool] preservando eventuali [ToolResultDetails] gia' emessi dallo
     * strumento (es. `ToolCard` v1 `bus/departures`) e riempiendo sempre l'esito
     * tipizzato (`ToolOutcome`) e l'identita' dell'operazione ([ToolExecution])
     * secondo F9.10b / F8.138.
     */
    suspend fun execute(
        tool: TransitTool,
        args: JsonObject,
        ctx: ToolContext,
        execution: ToolExecution?,
    ): ToolOutput {
        val isWriteTool = tool.name in ACTION_TOOLS || tool.name in CONFIRMED_TOOLS
        val expectedTarget = if (isWriteTool) consumePin(tool.name, args, ctx.nowMillis) else null
        var lastOutcome: ActionOutcome? = null
        var targetMismatch = false
        val recordingCtx = ToolContext(
            transit = ctx.transit,
            locale = ctx.locale,
            zone = ctx.zone,
            nowMillis = ctx.nowMillis,
            actionsEnabled = ctx.actionsEnabled,
            actions = object : ActionSink {
                override suspend fun perform(action: AssistantAction): ActionOutcome {
                    if (targetFingerprint(action) != expectedTarget) {
                        targetMismatch = true
                        lastOutcome = ActionOutcome.NOT_FOUND
                        return ActionOutcome.NOT_FOUND
                    }
                    val outcome = ctx.actions.perform(action)
                    lastOutcome = outcome
                    return outcome
                }
            },
        )
        val raw = tool.run(args, recordingCtx)
        val opRef = execution?.let { ToolOperationRef(id = it.operationId, source = "bus") }
        if (targetMismatch) {
            val message = if (expectedTarget == null) {
                "la conferma del bersaglio non è più valida: ripeti la richiesta"
            } else {
                "l'elemento confermato non corrisponde più: ripeti la richiesta"
            }
            return ToolOutput(
                text = "errore: $message",
                parts = raw.parts,
                escalate = raw.escalate,
                result = ToolResultDetails(
                    outcome = ToolOutcome.ERROR,
                    operation = opRef,
                    error = ToolError("target_changed", message, retryable = false),
                ),
            )
        }
        if (raw.text.trimStart().startsWith("errore")) {
            val msg = raw.text.trimStart().removePrefix("errore:").removePrefix("errore").trim()
                .ifEmpty { raw.text }
            return ToolOutput(
                text = raw.text,
                parts = raw.parts,
                escalate = raw.escalate,
                result = ToolResultDetails(
                    outcome = ToolOutcome.ERROR,
                    operation = opRef,
                    error = ToolError("tool_error", msg, retryable = false),
                ),
            )
        }
        if (raw.result != null) {
            return if (opRef != null && raw.result!!.operation == null) {
                raw.copy(result = raw.result!!.copy(operation = opRef))
            } else {
                raw
            }
        }
        if (!isWriteTool) {
            return raw.copy(
                result = ToolResultDetails(
                    outcome = ToolOutcome.COMPLETED,
                    operation = opRef,
                ),
            )
        }
        // `stato_dati` senza `aggiorna = true` legge soltanto e non passa da `ActionSink`.
        if (tool.name == "stato_dati" && args.bool("aggiorna") != true) {
            return raw.copy(
                result = ToolResultDetails(
                    outcome = ToolOutcome.COMPLETED,
                    operation = opRef,
                ),
            )
        }
        // Per `stato_dati(aggiorna = true)`, `ActionOutcome.DONE` dice solo che il controllo e'
        // partito: l'esito reale sta nella risposta di `refreshData()` (completato, ancora in
        // corso/scaricamento, o fallito). Mai dichiarare COMPLETED su un download ancora in corso
        // o fallito (F9.10b).
        if (tool.name == "stato_dati" && args.bool("aggiorna") == true && lastOutcome == ActionOutcome.DONE) {
            return raw.copy(result = refreshOutcomeDetails(raw.text, opRef))
        }
        val outcome = lastOutcome
        val details = when (outcome) {
            ActionOutcome.DONE -> ToolResultDetails(
                outcome = ToolOutcome.COMPLETED,
                operation = opRef,
            )
            ActionOutcome.NO_MAP -> ToolResultDetails(
                outcome = ToolOutcome.ERROR,
                operation = opRef,
                error = ToolError("no_map", raw.text, retryable = true),
            )
            ActionOutcome.TIMEOUT -> ToolResultDetails(
                // La richiesta era gia' consegnata al flusso della mappa: l'effetto e' incerto
                // e non va mai riprovato automaticamente dal chiamante.
                outcome = ToolOutcome.UNCERTAIN,
                operation = opRef,
                error = ToolError("timeout", raw.text, retryable = false),
            )
            ActionOutcome.FAILED,
            ActionOutcome.READ_FAILED,
            ActionOutcome.WRITE_FAILED,
            ActionOutcome.REJECTED,
            ActionOutcome.UNAVAILABLE,
            ActionOutcome.NO_ITINERARY,
            ActionOutcome.NO_ORIGIN,
            ActionOutcome.NO_DATA,
            ActionOutcome.NOT_FOUND,
            -> ToolResultDetails(
                outcome = ToolOutcome.ERROR,
                operation = opRef,
                error = ToolError(outcome.name.lowercase(), raw.text, retryable = false),
            )
            null -> ToolResultDetails(
                outcome = ToolOutcome.ERROR,
                operation = opRef,
                error = ToolError("not_performed", raw.text, retryable = false),
            )
        }
        return raw.copy(result = details)
    }

    private fun refreshOutcomeDetails(text: String, opRef: ToolOperationRef?): ToolResultDetails {
        val body = text.lowercase()
        return when {
            "non aggiornati" in body || "non scaricato" in body || "non disponibile" in body ->
                ToolResultDetails(
                    outcome = ToolOutcome.ERROR,
                    operation = opRef,
                    error = ToolError("refresh_failed", text, retryable = true),
                )
            "in scaricamento" in body || "ancora in corso" in body ->
                ToolResultDetails(
                    outcome = ToolOutcome.ACCEPTED,
                    operation = opRef,
                )
            "aggiornati:" in body || "già aggiornati" in body ->
                ToolResultDetails(
                    outcome = ToolOutcome.COMPLETED,
                    operation = opRef,
                )
            else ->
                ToolResultDetails(
                    outcome = ToolOutcome.UNCERTAIN,
                    operation = opRef,
                    error = ToolError("refresh_uncertain", text, retryable = false),
                )
        }
    }
}
