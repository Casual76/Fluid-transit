package dev.antigravity.fluidtransit.ai.tools

import dev.antigravity.fluidengine.ai.tools.ConfirmationText
import dev.antigravity.fluidtransit.routing.DaysText
import dev.antigravity.fluidtransit.routing.Times

/**
 * Cosa dice la scheda di conferma.
 *
 * Il `when` e' esaustivo e senza `else`, apposta: stava nella schermata con
 * un ramo finale "Confermi?", e sei azioni su undici ci finivano — "togli la
 * stella a Stazione" o "cancella la routine del lavoro" mostravano un
 * "Confermi?" nudo, senza dire cosa stava per sparire. E lo strumento che
 * toglie una stella sceglie la fermata per sottostringa e puo' prendere
 * quella sbagliata: il nome sulla scheda e' l'unico modo di accorgersene.
 * Senza l'`else`, un'azione nuova non compila finche' non ha la sua frase.
 */
object ActionText {

    fun confirm(action: AssistantAction): String = when (action) {
        is AssistantAction.StartNavigation ->
            "Avvio la navigazione verso ${action.to.name}?"

        is AssistantAction.SavePlace -> {
            val sposta = if (action.replaces != null) " Sostituisce quello che c'e' adesso." else ""
            "Salvo ${action.point.name} come \"${action.label}\"?$sposta"
        }

        is AssistantAction.StarStop -> "Metto la stella alla fermata ${action.name}?"
        is AssistantAction.StarRoute -> "Metto la stella alla linea ${action.shortName}?"
        is AssistantAction.CreateRoutine -> {
            // La partenza vuota vuol dire "dove ti trovi quando la crei": lo
            // si dice, perche' e' la parte che nessuno si aspetta.
            val da = action.from?.name?.let { "da $it" } ?: "da dove ti trovi adesso"
            val ancora = if (action.anchor == "depart") "partenza" else "arrivo"
            "Routine per ${action.to.name}: ${DaysText.label(action.days)}, " +
                "$ancora alle ${Times.clockOfDay(action.anchorMinutes)}, $da?"
        }

        is AssistantAction.UnstarStop -> "Tolgo la stella alla fermata ${action.name}?"
        is AssistantAction.UnstarRoute -> "Tolgo la stella alla linea ${action.shortName}?"
        is AssistantAction.RemoveSavedPlace -> "Tolgo ${action.label} dai posti salvati?"
        is AssistantAction.SetRoutineEnabled ->
            (if (action.enabled) "Accendo" else "Spengo") + " la routine ${action.label}?"

        is AssistantAction.RemoveRoutine -> "Elimino la routine ${action.label}?"
        AssistantAction.RefreshData -> "Riscarico gli orari? Serve una connessione a internet."

        // Queste non chiedono conferma e la scheda non le mostra mai: la frase
        // c'e' lo stesso, cosi' il `when` resta senza `else` e chi cambia
        // `needsConfirmation` non trova un "Confermi?" nudo.
        is AssistantAction.ShowPlace -> "Mostro ${action.point.name} sulla mappa?"
        is AssistantAction.ShowStop -> "Mostro la fermata ${action.name}?"
        is AssistantAction.ShowRoute -> "Mostro la linea ${action.shortName}?"
        is AssistantAction.ShowJourneys -> "Mostro gli itinerari verso ${action.to.name}?"
        AssistantAction.StopNavigation -> "Fermo la navigazione?"
    }

    /**
     * Titolo breve e domanda di conferma per il ponte verso PampAI (`AiTool.describe`).
     * Anche qui `when` esaustivo senza `else`: ogni nuova azione deve avere il suo titolo.
     */
    fun confirmationText(action: AssistantAction): ConfirmationText {
        val title = when (action) {
            is AssistantAction.StartNavigation -> "Avvia navigazione"
            is AssistantAction.SavePlace -> "Salva posto"
            is AssistantAction.StarStop -> "Aggiungi fermata ai preferiti"
            is AssistantAction.StarRoute -> "Aggiungi linea ai preferiti"
            is AssistantAction.CreateRoutine -> "Crea routine"
            is AssistantAction.UnstarStop -> "Rimuovi fermata dai preferiti"
            is AssistantAction.UnstarRoute -> "Rimuovi linea dai preferiti"
            is AssistantAction.RemoveSavedPlace -> "Rimuovi posto salvato"
            is AssistantAction.SetRoutineEnabled -> if (action.enabled) "Accendi routine" else "Spegni routine"
            is AssistantAction.RemoveRoutine -> "Elimina routine"
            AssistantAction.RefreshData -> "Aggiorna orari"
            is AssistantAction.ShowPlace -> "Mostra luogo"
            is AssistantAction.ShowStop -> "Mostra fermata"
            is AssistantAction.ShowRoute -> "Mostra linea"
            is AssistantAction.ShowJourneys -> "Mostra itinerari"
            AssistantAction.StopNavigation -> "Ferma navigazione"
        }
        return ConfirmationText(title = title, detail = confirm(action))
    }
}
