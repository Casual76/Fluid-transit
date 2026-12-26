package dev.antigravity.fluidtransit.ui.common

import dev.antigravity.fluidengine.ui.fluid.FluidNotification
import dev.antigravity.fluidengine.ui.fluid.FluidNotificationHostState
import dev.antigravity.fluidengine.ui.fluid.FluidNotificationTone
import dev.antigravity.fluidtransit.data.store.SaveResult
import dev.antigravity.fluidtransit.routing.SaveText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal fun SaveResult.savedOrWarn(
    scope: CoroutineScope,
    notifications: FluidNotificationHostState?,
    onSaved: () -> Unit = {},
): Boolean {
    val message = when (this) {
        SaveResult.SAVED -> {
            onSaved()
            return true
        }
        SaveResult.UNCHANGED -> return false
        SaveResult.READ_FAILED -> SaveText.READ_FAILED
        SaveResult.WRITE_FAILED -> SaveText.WRITE_FAILED
    }
    scope.launch {
        notifications?.show(
            FluidNotification(
                id = "non-salvato",
                title = SaveText.TITLE,
                message = message,
                tone = FluidNotificationTone.Warning,
            ),
        )
    }
    return false
}

/** Anche "Annulla" scrive sullo stesso disco e puo' fallire. */
internal fun SaveResult.offerUndo(
    scope: CoroutineScope,
    notifications: FluidNotificationHostState?,
    title: String,
    message: String,
    group: String,
    undo: () -> SaveResult,
) {
    if (!savedOrWarn(scope, notifications)) return
    scope.launch {
        notifications?.show(
            FluidNotification.undo(
                title = title,
                message = message,
                seconds = 5,
                undoLabel = "Annulla",
                group = group,
                onUndo = { undo().savedOrWarn(scope, notifications) },
            ),
        )
    }
}
