package dev.antigravity.fluidtransit.ui.assistant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistPage
import dev.antigravity.fluidengine.diagnostics.FluidPrivacyScrubber
import dev.antigravity.fluidengine.ui.fluid.FluidAlert
import dev.antigravity.fluidengine.ui.fluid.FluidAlertAction
import dev.antigravity.fluidengine.ui.fluid.icons.Description
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidtransit.data.nav.NavPlan
import dev.antigravity.fluidtransit.data.nav.NavState
import dev.antigravity.fluidtransit.routing.Certainty
import dev.antigravity.fluidtransit.routing.DepartureBoard
import dev.antigravity.fluidtransit.routing.DepartureText
import dev.antigravity.fluidtransit.routing.NextDeparture
import dev.antigravity.fluidtransit.routing.Times
import dev.antigravity.fluidtransit.ui.map.Panel
import dev.antigravity.fluidtransit.ui.map.RouteInfo
import dev.antigravity.fluidtransit.ui.map.TripInfo
import dev.antigravity.fluidtransit.ui.map.UiJourney
import dev.antigravity.fluidtransit.ui.nav.Deeplink
import java.util.Locale

private val HEX_HASH = Regex("[0-9a-f]{1,16}")

// Toglie il numero civico in fondo a una via/piazza ("Via Bolognese 42/A", "Via Roma, 12 rosso" ->
// "Via Bolognese", "Via Roma") cosi' la pagina contestuale non espone indirizzi civici personali.
private val STREET_WITH_CIVIC = Regex(
    """(?i)\b((?:via|viale|piazza|piazzale|corso|largo|vicolo|borgo|lungarno|strada|localit[aà])\s+[^,\d]+?)(?:,\s*|\s+)(?:n\.?\s*)?\d+[a-z]?(?:/[0-9a-z]+)?(?:\s*(?:r|rosso|nero|bis|ter|int\.?\s*\d+))?\b""",
)

/**
 * Costruisce il contesto [AiAssistPage] («Cosa vede Aria») a partire da cio' che l'utente sta
 * guardando sulla mappa.
 *
 * Ogni stringa passa da [FluidPrivacyScrubber.scrub], i numeri civici vengono rimossi dalle vie
 * e le etichette personali dei luoghi salvati ([savedPlaceLabels] o `savedId != null`) sono
 * sostituite da «Luogo salvato»: non escono ne' coordinate GPS grezze ne' dati personali.
 * Restituisce `null` sulla mappa nuda (nessuna scheda ne' navigazione attiva).
 */
internal fun buildTransitAriaPage(
    panel: Panel?,
    navState: NavState? = null,
    navPlan: NavPlan? = null,
    stopBoard: DepartureBoard? = null,
    routeInfo: RouteInfo? = null,
    routeDirection: Int = 0,
    routeHashHex: String? = null,
    tripInfo: TripInfo? = null,
    journeys: List<UiJourney>? = null,
    journeyFrom: String = "",
    journeyFromIsPersonal: Boolean = false,
    navDestIsPersonal: Boolean = false,
    nearbyBoard: DepartureBoard? = null,
    savedPlaceLabels: Set<String> = emptySet(),
    journeyWarning: DepartureText.Empty? = null,
): AiAssistPage? {
    val normalizedSaved = savedPlaceLabels
        .map { it.trim().lowercase(Locale.ITALY) }
        .filter { it.isNotEmpty() }
        .toSet()

    if (panel == null && navState != null) {
        val destPersonal = navDestIsPersonal || navPlan?.destIsPersonal == true
        val effectiveSaved = if (destPersonal) {
            normalizedSaved + setOfNotNull(navState.destName.trim().lowercase(Locale.ITALY).takeIf { it.isNotEmpty() })
        } else {
            normalizedSaved
        }
        val safeDest = sanitizePersonalPlace(
            navState.destName,
            effectiveSaved,
            isSavedPlace = destPersonal,
        ).ifBlank { "destinazione" }
        val lines = buildList {
            if (navState.headline.isNotBlank()) add(sanitizePersonalPlace(navState.headline, effectiveSaved))
            if (navState.detail.isNotBlank()) add(sanitizePersonalPlace(navState.detail, effectiveSaved))
            if (navState.etaEpoch > 0L) add("Arrivo previsto alle ${Times.hhmm(navState.etaEpoch)}")
            if (navState.totalStops > 0) {
                add("Fermate rimanenti in questa tappa: ${navState.stopsRemaining} su ${navState.totalStops}")
            }
            val rideSummary = navPlan?.legs
                ?.mapNotNull { (it as? dev.antigravity.fluidtransit.data.nav.NavLeg.Ride)?.lineName }
                ?.distinct()
                ?.take(4)
                .orEmpty()
            if (rideSummary.isNotEmpty()) {
                add("Linee del viaggio: ${rideSummary.joinToString(", ")}")
            }
        }
        return AiAssistPage(
            title = "Viaggio verso $safeDest",
            lines = lines,
            kind = "navigazione",
            address = Deeplink.nav(),
        )
    }

    return when (panel) {
        // Un punto non ancora scelto non e' una pagina da raccontare: ci sono solo coordinate.
        null, Panel.PickPoint -> null

        is Panel.Stop -> {
            val stopName = scrubText(panel.tap.name.ifBlank { stopBoard?.stopName.orEmpty() })
                .ifBlank { "Fermata" }
            val rows = stopBoard?.rows.orEmpty().filterNot { it.canceled || it.skipped }.take(6)
            val lines = buildList {
                stopBoard?.let { DepartureText.warning(it) }?.let { add(it.title) }
                if (rows.isEmpty() && isEmpty()) add("Nessuna partenza imminente nel tabellone")
                rows.forEach { add(formatDepartureLine(it, stopBoard?.computedAtEpoch ?: 0L)) }
            }
            AiAssistPage(
                title = "Fermata $stopName",
                lines = lines,
                kind = "fermata",
                address = canonicalStopAddress(panel.tap.idHashHex),
            )
        }

        is Panel.RouteMini, is Panel.RouteFull -> {
            val info = routeInfo
            val title = info?.let { "Linea ${scrubText(it.shortName)}" } ?: "Linea"
            val lines = buildList {
                if (info != null) {
                    if (info.longName.isNotBlank()) add(scrubText(info.longName))
                    val meta = listOf(info.category, info.agency)
                        .map(::scrubText)
                        .filter { it.isNotBlank() }
                        .joinToString(" · ")
                    if (meta.isNotEmpty()) add(meta)
                    val dir = info.directions.getOrNull(routeDirection.coerceIn(0, (info.directions.size - 1).coerceAtLeast(0)))
                    if (dir != null) {
                        add("Direzione ${scrubText(dir.headsign)} (${dir.stops.size} fermate, ~${dir.durationMinutes} min)")
                    }
                    val span = listOfNotNull(
                        info.firstDepToday?.let { "prima corsa $it" },
                        info.lastDepToday?.let { "ultima $it" },
                    ).joinToString(" · ")
                    if (span.isNotEmpty()) add("Oggi: $span")
                    info.headwayMinutes?.let { add("Frequenza indicativa: ogni $it min") }
                }
            }
            AiAssistPage(
                title = title,
                lines = lines,
                kind = "linea",
                address = canonicalRouteAddress(routeHashHex),
            )
        }

        is Panel.TripMini, is Panel.TripFull -> {
            val info = tripInfo
            val title = info?.let { "Corsa linea ${scrubText(it.shortName)} verso ${scrubText(it.headsign)}" } ?: "Corsa"
            val lines = buildList {
                if (info != null) {
                    when {
                        info.canceled -> add("Corsa dichiarata cancellata dalla Regione")
                        info.delaySec != null -> add(
                            Times.delayLabel(info.delaySec).replaceFirstChar { it.uppercase(Locale.ITALY) } + " (live)",
                        )
                        else -> add(
                            Times.delayLabel(null).replaceFirstChar { it.uppercase(Locale.ITALY) },
                        )
                    }
                    info.stops.filterNot { it.skipped }.take(5).forEach { stop ->
                        add("${Times.hhmm(stop.effectiveEpoch)} · ${scrubText(stop.name)}")
                    }
                }
            }
            AiAssistPage(
                title = title,
                lines = lines,
                kind = "corsa",
                address = canonicalRouteAddress(routeHashHex),
            )
        }

        is Panel.JourneyDetail -> {
            val selected = panel.journey
            val safeFrom = sanitizePersonalPlace(
                journeyFrom,
                normalizedSaved,
                isSavedPlace = journeyFromIsPersonal,
            )
            val safeTo = sanitizePersonalPlace(
                panel.to.name,
                normalizedSaved,
                isSavedPlace = panel.to.savedId != null || panel.to.isPersonal,
            ).ifBlank { "destinazione" }
            val lines = buildList {
                if (safeFrom.isNotBlank()) add("Partenza: $safeFrom")
                journeyWarning?.let { add(it.title) }
                add("Arrivo: $safeTo")
                if (selected != null) {
                    add("${selected.depTime} → ${selected.arrTime} (${selected.durationLabel})")
                    val pills = selected.pills.map { scrubText(it.first) }.filter { it.isNotBlank() }
                    if (pills.isNotEmpty()) add("Linee: ${pills.joinToString(" → ")}")
                    val transfersText = when (selected.transfers) {
                        0 -> "nessun cambio"
                        1 -> "1 cambio"
                        else -> "${selected.transfers} cambi"
                    }
                    add("$transfersText · ${selected.walkMin} min a piedi")
                }
            }
            AiAssistPage(
                title = "Viaggio per $safeTo",
                lines = lines,
                kind = "viaggio",
            )
        }

        is Panel.Journeys -> {
            val safeFrom = sanitizePersonalPlace(
                journeyFrom,
                normalizedSaved,
                isSavedPlace = journeyFromIsPersonal,
            )
            val safeTo = sanitizePersonalPlace(
                panel.to.name,
                normalizedSaved,
                isSavedPlace = panel.to.savedId != null || panel.to.isPersonal,
            ).ifBlank { "destinazione" }
            val lines = buildList {
                if (safeFrom.isNotBlank()) add("Partenza: $safeFrom")
                journeyWarning?.let { add(it.title) }
                journeys.orEmpty().take(4).forEachIndexed { idx, j ->
                    val pills = j.pills.map { scrubText(it.first) }.filter { it.isNotBlank() }.joinToString(", ")
                    val suffix = if (pills.isNotEmpty()) " · $pills" else " · a piedi"
                    add("Opzione ${idx + 1}: ${j.depTime} → ${j.arrTime} (${j.durationLabel}$suffix)")
                }
            }
            AiAssistPage(
                title = "Percorsi per $safeTo",
                lines = lines,
                kind = "percorso",
            )
        }

        is Panel.Place -> {
            val isSaved = panel.ref.savedId != null ||
                panel.ref.isPersonal ||
                panel.ref.name.trim().lowercase(Locale.ITALY) in normalizedSaved
            val safeTitle = sanitizePersonalPlace(
                panel.ref.name,
                normalizedSaved,
                isSavedPlace = isSaved,
            ).ifBlank { "Luogo sulla mappa" }
            val lines = buildList {
                if (!isSaved && panel.ref.context.isNotBlank()) {
                    val safeContext = sanitizeFreeText(panel.ref.context, normalizedSaved)
                    if (safeContext.isNotBlank()) add(safeContext)
                }
            }
            AiAssistPage(
                title = safeTitle,
                lines = lines,
                kind = "luogo",
            )
        }

        Panel.Nearby -> {
            val rows = nearbyBoard?.rows.orEmpty().filterNot { it.canceled || it.skipped }.take(6)
            val lines = buildList {
                nearbyBoard?.let { DepartureText.warning(it) }?.let { add(it.title) }
                if (rows.isEmpty() && isEmpty()) add("Nessuna partenza imminente qui intorno")
                rows.forEach { row ->
                    val base = formatDepartureLine(row, nearbyBoard?.computedAtEpoch ?: 0L)
                    add(if (row.stopName.isNotBlank()) "${scrubText(row.stopName)}: $base" else base)
                }
            }
            AiAssistPage(
                title = "Partenze qui intorno",
                lines = lines,
                kind = "dintorni",
            )
        }
    }
}

/** Suggerimenti brevi in italiano adatti a cio' che l'utente sta guardando sulla mappa. */
internal fun ariaSuggestionsFor(panel: Panel?, navState: NavState?): List<String> = when {
    panel == null && navState != null -> listOf(
        "Il mio bus è in ritardo?",
        "Quali alternative ho se lo perdo?",
        "Ci sono avvisi sul percorso?",
    )
    panel is Panel.Stop -> listOf(
        "Quando passa il prossimo bus qui?",
        "Ci sono ritardi o avvisi?",
        "Come arrivo in centro da qui?",
    )
    panel is Panel.RouteMini || panel is Panel.RouteFull -> listOf(
        "Ci sono avvisi su questa linea?",
        "Qual è l'ultima corsa di oggi?",
        "Dove si trova il prossimo bus?",
    )
    panel is Panel.Journeys || panel is Panel.JourneyDetail -> listOf(
        "A che ora mi conviene uscire?",
        "C'è un'alternativa più veloce?",
        "Ci sono avvisi su queste linee?",
    )
    else -> listOf(
        "Qual è la fermata più vicina?",
        "Ci sono avvisi di servizio oggi?",
        "Mostrami le mie routine",
    )
}

/**
 * Foglio «Cosa vede Aria» in vetro R35 (`FluidAlert`): mostra il testo esatto di [AiAssistPage.preview],
 * il contatore di caratteri su [AiAssistPage.MaxTotalChars] e l'azione per includere o escludere
 * la pagina dalla domanda.
 */
@Composable
internal fun WhatAriaSeesDialog(
    page: AiAssistPage,
    included: Boolean,
    onIncludedChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    FluidAlert(
        onDismissRequest = onDismiss,
        title = "Cosa vede Aria",
        icon = FluidIcons.Description,
        actions = listOf(
            FluidAlertAction(
                label = if (included) "Non mandare la pagina" else "Includi questa pagina",
                onClick = {
                    onIncludedChange(!included)
                    onDismiss()
                },
            ),
            FluidAlertAction(
                label = "Chiudi",
                emphasis = FluidAlertAction.Emphasis.Preferred,
                onClick = onDismiss,
            ),
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "${page.length} caratteri su ${AiAssistPage.MaxTotalChars}" +
                    if (page.truncated) " (ridotto al limite)" else "",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = page.preview(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                text = if (included) {
                    "Queste righe esatte partono ad Aria insieme alla domanda (senza posizione GPS grezza). Puoi escludere la pagina in qualsiasi momento."
                } else {
                    "La pagina è esclusa: Aria riceverà solo la tua domanda."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

internal fun sanitizePersonalPlace(
    raw: String,
    normalizedSavedLabels: Set<String>,
    isSavedPlace: Boolean = false,
): String {
    if (isSavedPlace) return "Luogo salvato"
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    if (trimmed.lowercase(Locale.ITALY) in normalizedSavedLabels) return "Luogo salvato"
    return sanitizeFreeText(trimmed, normalizedSavedLabels)
}

private fun sanitizeFreeText(raw: String, normalizedSavedLabels: Set<String>): String {
    var text = STREET_WITH_CIVIC.replace(raw) { it.groupValues[1].trimEnd() }
    for (label in normalizedSavedLabels.sortedByDescending { it.length }) {
        if (label.length >= 3) {
            val pattern = Regex("(?i)\\b${Regex.escape(label)}\\b")
            text = pattern.replace(text, "Luogo salvato")
        }
    }
    return scrubText(text)
}

private fun scrubText(raw: String): String =
    FluidPrivacyScrubber.scrub(raw).trim()

private fun formatDepartureLine(row: NextDeparture, nowEpoch: Long): String {
    val whenLabel = if (nowEpoch > 0L) {
        val deltaMin = Times.minutesUntil(nowEpoch, row.effectiveEpoch)
        if (deltaMin == 0) "ora" else "tra $deltaMin min"
    } else {
        Times.hhmm(row.effectiveEpoch)
    }
    val sourceLabel = when {
        row.fromFeed -> "live"
        row.certainty == Certainty.ESTIMATED -> "stimato"
        else -> "programmato"
    }
    return "Linea ${scrubText(row.line)} verso ${scrubText(row.destination)} · $whenLabel ($sourceLabel)"
}

private fun canonicalStopAddress(rawHex: String): String? =
    rawHex.trim().lowercase(Locale.US)
        .takeIf { HEX_HASH.matches(it) }
        ?.let { "${Deeplink.SCHEME}://stop/$it" }

private fun canonicalRouteAddress(rawHex: String?): String? =
    rawHex?.trim()?.lowercase(Locale.US)
        ?.takeIf { HEX_HASH.matches(it) }
        ?.let { "${Deeplink.SCHEME}://route/$it" }
