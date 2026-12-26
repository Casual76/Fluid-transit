package dev.antigravity.fluidtransit.data.routines

import android.content.Context
import dev.antigravity.fluidtransit.data.store.SaveResult

// Mappa, Oggi e assistente cambiano le sveglie solo dopo aver salvato.
// Rileggere l'elenco non basta: dopo una scrittura fallita contiene ancora
// la vecchia routine e si finirebbe per riarmare proprio quella.
internal fun Routines.saveAndSchedule(context: Context, routine: Routines.Routine): SaveResult {
    val result = add(routine)
    if (result == SaveResult.SAVED && routine.enabled) RoutineScheduler.scheduleNextCompute(context, routine)
    return result
}

internal fun Routines.removeAndCancel(context: Context, id: Long): SaveResult {
    val result = remove(id)
    if (result == SaveResult.SAVED) RoutineScheduler.cancel(context, id)
    return result
}

internal fun Routines.setEnabledAndSchedule(context: Context, id: Long, enabled: Boolean): SaveResult {
    lateinit var changed: Routines.Routine
    val result = update(id) { it.withEnabled(enabled).also { next -> changed = next } }
    if (result == SaveResult.SAVED) {
        if (enabled) RoutineScheduler.scheduleNextCompute(context, changed) else RoutineScheduler.cancel(context, id)
    }
    return result
}
