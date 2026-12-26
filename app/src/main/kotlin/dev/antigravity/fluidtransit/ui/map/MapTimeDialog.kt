package dev.antigravity.fluidtransit.ui.map

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.antigravity.fluidengine.ui.fluid.FluidAlert
import dev.antigravity.fluidengine.ui.fluid.FluidAlertAction
import dev.antigravity.fluidengine.ui.fluid.FluidGlassTabs
import dev.antigravity.fluidengine.ui.fluid.FluidGlassTabsSize
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Schedule
import dev.antigravity.fluidtransit.data.time.UiClock
import dev.antigravity.fluidtransit.routing.Ftb
import dev.antigravity.fluidtransit.routing.Times
import java.time.Instant
import java.time.ZonedDateTime

// Il selettore modifica solo ora e minuti. La data puo' venire da una
// routine, e durante il ritorno all'ora solare le 02:30 passano due volte.
internal fun plannerTime(selectedEpoch: Long, hour: Int, minute: Int, nowEpoch: Long): ZonedDateTime {
    val today = Instant.ofEpochSecond(nowEpoch).atZone(Ftb.ROME).toLocalDate()
    val selected = selectedEpoch.takeIf { it > 0 }?.let { Instant.ofEpochSecond(it).atZone(Ftb.ROME) }
    val date = maxOf(selected?.toLocalDate() ?: today, today)
    val time = date.atTime(hour, minute)
    val preferred = selected?.takeIf { it.toLocalDateTime() == time }?.offset
    val chosen = ZonedDateTime.ofLocal(time, Ftb.ROME, preferred)
    if (chosen.toEpochSecond() >= nowEpoch) return chosen
    val later = chosen.withLaterOffsetAtOverlap()
    if (later.toEpochSecond() >= nowEpoch) return later
    return time.plusDays(1).atZone(Ftb.ROME)
}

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
    nowMillis: () -> Long = System::currentTimeMillis,
) {
    if (!visible) return

    val clock = remember(nowMillis) { UiClock.ticks(nowMillis) }
    val now by clock.collectAsStateWithLifecycle(initialValue = remember(nowMillis) { nowMillis() / 1000 })
    // "Adesso" azzera la scelta anche se resta memorizzata l'ultima ora.
    val selected = if (journeyTimeMode == "now") 0L else journeyTimeEpoch
    val zdt = Instant.ofEpochSecond(selected.takeIf { it > 0 } ?: now).atZone(Ftb.ROME)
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
                    val chosen = plannerTime(selected, timeState.hour, timeState.minute, nowMillis() / 1000)
                    onChoose(if (timeMode == 1) "arrive" else "depart", chosen.toEpochSecond())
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
            val day = plannerTime(selected, timeState.hour, timeState.minute, now).toLocalDate()
            val today = Instant.ofEpochSecond(now).atZone(Ftb.ROME).toLocalDate()
            if (day != today) {
                Text(
                    text = Times.dateLabel(day, today),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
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
