package dev.antigravity.fluidtransit.ui.common

import dev.antigravity.fluidengine.ui.fluid.FluidNotification
import dev.antigravity.fluidengine.ui.fluid.FluidNotificationHostState
import dev.antigravity.fluidengine.ui.fluid.FluidNotificationTone
import dev.antigravity.fluidtransit.data.store.SaveResult
import dev.antigravity.fluidtransit.routing.SaveText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

private const val READ_NOTICE = "non-salvato-lettura"
private const val WRITE_NOTICE = "non-salvato-scrittura"

internal fun SaveResult.savedOrWarn(
    scope: CoroutineScope,
    notifications: FluidNotificationHostState?,
    onSaved: () -> Unit = {},
): Boolean {
    val (id, message) = when (this) {
        SaveResult.SAVED -> {
            notifications?.cancel(READ_NOTICE)
            notifications?.cancel(WRITE_NOTICE)
            onSaved()
            return true
        }
        SaveResult.UNCHANGED -> return false
        SaveResult.READ_FAILED -> READ_NOTICE to SaveText.READ_FAILED
        SaveResult.WRITE_FAILED -> WRITE_NOTICE to SaveText.WRITE_FAILED
    }
    // L'host deduplica per id prima di sostituire il gruppo. Si accoda
    // subito, cosi' anche un secondo tocco nello stesso giro puo' ritirarlo.
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
        notifications?.show(
            FluidNotification(
                id = id,
                replaceGroup = "non-salvato",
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
