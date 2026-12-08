package dev.antigravity.fluidtransit.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistEntry
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistError
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistStatus
import dev.antigravity.fluidengine.aiui.aria.FluidAriaMark
import dev.antigravity.fluidengine.aiui.aria.FluidAriaState
import dev.antigravity.fluidengine.aiui.aria.FluidAriaStrings
import dev.antigravity.fluidengine.foundation.FluidLanguage
import dev.antigravity.fluidengine.ui.fluid.FluidSectionHeader
import dev.antigravity.fluidengine.ui.theme.FluidInlineMessage
import dev.antigravity.fluidengine.ui.theme.FluidListGroup
import dev.antigravity.fluidengine.ui.theme.FluidListRow
import dev.antigravity.fluidengine.ui.theme.FluidTone
import dev.antigravity.fluidtransit.ui.assistant.TransitAriaController

/**
 * Sezione «Aria» nelle Impostazioni (D-01: solo PampAI / Aria, nessuna chiave API locale).
 *
 * Rispetta F9.11 (**PampAI** e' l'app, **Aria** e' l'assistente) e F9.1b: quando l'app non e'
 * autorizzata (`not_authorized`), [AiAssistEntry.action] e' `null` e la riga non offre azioni
 * ne' installazione di PampAI.
 */
@Composable
internal fun AriaSettingsSection(
    status: AiAssistStatus?,
    onRunAction: (action: String, onMissingStore: (String) -> Unit) -> Unit,
    onOpenPampai: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val entry = remember(status) {
        AiAssistEntry.of(status, language = TransitAriaController.ITALIAN_TAG)
    }
    var missingStoreHint by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(status) {
        if (entry.enabled || entry.action == null) missingStoreHint = null
    }

    val subtitle = when {
        status == null -> "Controllo la disponibilità di Aria…"
        entry.enabled -> "Pronta tramite PampAI: toccando la goccia sulla mappa puoi chiedere di fermate, linee e percorsi."
        else -> entry.note ?: "Aria non è disponibile"
    }
    val actionLabel = when {
        entry.enabled -> "Apri PampAI"
        else -> entry.actionLabel
    }
    val rowClick: (() -> Unit)? = when {
        entry.enabled -> onOpenPampai
        entry.action != null -> {
            val action = entry.action!!
            { onRunAction(action) { hint -> missingStoreHint = hint } }
        }
        else -> null
    }

    val isNotAuthorized = status?.error?.code == AiAssistError.NotAuthorized
    val sectionDetail = if (status == null || isNotAuthorized) {
        "L'assistente delle app Pampa"
    } else {
        "L'assistente delle app Pampa, gestito in PampAI"
    }

    Column(modifier = modifier.fillMaxWidth()) {
        FluidSectionHeader(
            title = "Aria",
            detail = sectionDetail,
        )
        Spacer(Modifier.height(8.dp))
        FluidListGroup(glass = true) {
            FluidListRow(
                title = "Aria",
                subtitle = subtitle,
                meta = actionLabel,
                leadingTile = false,
                disclosure = rowClick != null,
                leading = {
                    FluidAriaMark(
                        state = FluidAriaState.Idle,
                        size = 24.dp,
                        animated = false,
                        announce = false,
                        strings = FluidAriaStrings.of(FluidLanguage.Italian),
                        modifier = Modifier.alpha(if (entry.enabled) 1f else 0.45f),
                    )
                },
                onClick = rowClick,
            )
        }
        val hint = missingStoreHint
        if (hint != null) {
            Spacer(Modifier.height(8.dp))
            FluidInlineMessage(
                message = hint,
                tone = FluidTone.Info,
                onDismiss = { missingStoreHint = null },
                glass = true,
            )
        }
    }
}
