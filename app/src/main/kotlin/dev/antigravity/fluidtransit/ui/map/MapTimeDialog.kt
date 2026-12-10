package dev.antigravity.fluidtransit.ui.map

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.ui.fluid.FluidAlert
import dev.antigravity.fluidengine.ui.fluid.FluidAlertAction
import dev.antigravity.fluidengine.ui.fluid.FluidGlassTabs
import dev.antigravity.fluidengine.ui.fluid.FluidGlassTabsSize
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Schedule
import dev.antigravity.fluidtransit.routing.Ftb
import java.time.Instant
import java.time.ZonedDateTime

/**
 * Il selettore d'orario del pianificatore: "Parti alle / Arriva entro" con
 * `FluidAlert` concentrico R35 (F8.136, con icona), `FluidGlassTabs` e
 * `TimePicker`. Un orario gia' passato si legge come "domani a quest'ora".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MapTimeDialog(
    visible: Boolean,
    journeyTimeMode: String,
    journeyTimeEpoch: Long,
    onNow: () -> Unit,
    onChoose: (mode: String, epochSecond: Long) -> Unit,
    onDismiss: () -> Unit,
) {
    if (!visible) return

    val zone = Ftb.ROME
    val base = if (journeyTimeEpoch > 0) Instant.ofEpochSecond(journeyTimeEpoch) else Instant.now()
    val zdt = ZonedDateTime.ofInstant(base, zone)
    val timeState = rememberTimePickerState(
        initialHour = zdt.hour,
        initialMinute = zdt.minute,
        is24Hour = true,
    )
    var timeMode by remember(journeyTimeMode) {
        mutableIntStateOf(if (journeyTimeMode == "arrive") 1 else 0)
    }

    // L'avviso dell'engine, nell'host dei modali alla radice: il vetro vero al
    // posto del dialogo di Material, con l'icona in testa R35. Il selettore
    // d'orario e' ancora quello di Material (l'engine non ne ha uno), dentro il
    // corpo dell'avviso.
    FluidAlert(
        onDismissRequest = onDismiss,
        title = "Quando?",
        icon = FluidIcons.Schedule,
        actions = listOf(
            FluidAlertAction(
                label = "Adesso",
                onClick = onNow,
            ),
            FluidAlertAction(
                label = "Fatto",
                emphasis = FluidAlertAction.Emphasis.Preferred,
                onClick = {
                    val chosen = ZonedDateTime.now(zone)
                        .withHour(timeState.hour)
                        .withMinute(timeState.minute)
                        .withSecond(0)
                    val instant = if (chosen.toInstant().isBefore(Instant.now().minusSeconds(60))) {
                        chosen.plusDays(1).toInstant()
                    } else {
                        chosen.toInstant()
                    }
                    onChoose(if (timeMode == 1) "arrive" else "depart", instant.epochSecond)
                },
            ),
        ),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(vertical = 8.dp),
        ) {
            FluidGlassTabs(
                options = listOf(0, 1),
                selected = timeMode,
                onSelect = { timeMode = it },
                size = FluidGlassTabsSize.Compact,
                label = { if (it == 0) "Parti alle" else "Arriva entro" },
            )
            Spacer(Modifier.height(14.dp))
            // Il quadrante di Material e' un quadrato da 256 dp e non si adatta: in un
            // avviso piu' stretto diventava un ovale. Misura sua, anche se sborda dal margine
            // del corpo (l'avviso ha il suo, dentro).
            TimePicker(
                state = timeState,
                modifier = Modifier.requiredWidth(256.dp),
            )
        }
    }
}
