package dev.antigravity.fluidtransit.ai.tools

import dev.antigravity.fluidengine.ai.tools.ToolCard
import dev.antigravity.fluidtransit.routing.Certainty
import dev.antigravity.fluidtransit.routing.DepartureBoard
import dev.antigravity.fluidtransit.routing.Times
import java.util.Locale
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Costruttore della scheda risultati v1 `bus/departures` (F8.124 / F8.124c) per PampAI/Aria.
 *
 * Usa gli stessi dati del tabellone (`DepartureBoard`) da cui nasce il testo dello strumento,
 * normalizza i campi ai limiti del contratto `ToolCard` e restituisce sempre il risultato di
 * `validated()`: se mancano dati obbligatori o nessuna partenza rientra nella finestra 0..180
 * minuti, restituisce `null` e PampAI mostra il solo testo.
 */
object TransitToolCards {

    private const val DOMAIN = "bus"
    private const val VIEW = "departures"
    private const val VERSION = 1
    private const val MAX_DEPARTURES = 8
    private const val MAX_STOP_NAME = 120
    private const val MAX_LINE = 24
    private const val MAX_DESTINATION = 120
    private const val MAX_MINUTES = 180
    private const val MAX_DELAY_MINUTES = 1_440

    private val CONTROL_CHARS = Regex("[\\p{Cc}\\p{Cf}]")
    private val STOP_HASH = Regex("[0-9a-f]{1,16}")

    fun departures(
        board: DepartureBoard,
        stopHashHex: String?,
        fallbackStopName: String = "",
    ): ToolCard? {
        val stopName = cleanText(board.stopName.ifBlank { fallbackStopName }, MAX_STOP_NAME)
            ?: return null

        val items = buildJsonArray {
            var count = 0
            for (row in board.rows) {
                if (count >= MAX_DEPARTURES) break
                if (row.canceled || row.skipped) continue
                val line = cleanText(row.line, MAX_LINE) ?: continue
                val destination = cleanText(row.destination, MAX_DESTINATION) ?: continue
                val deltaSec = row.effectiveEpoch - board.computedAtEpoch
                if (deltaSec < -59L) continue
                // Stessa regola di arrotondamento di `Times` usata dal testo dello strumento
                // e dai tabelloni (59 s -> 1 min; 90 s di ritardo -> +2 min).
                val minutes = Times.minutesUntil(board.computedAtEpoch, row.effectiveEpoch)
                if (minutes !in 0..MAX_MINUTES) continue

                val source = when {
                    row.fromFeed -> "live"
                    row.certainty == Certainty.ESTIMATED -> "estimated"
                    else -> "scheduled"
                }
                val lineColor = String.format(Locale.US, "#%06X", row.colorRgb and 0xFFFFFF)
                val delayMinutes = row.delaySeconds
                    ?.let { Times.toMinutes(it) }
                    ?.takeIf { it in -MAX_DELAY_MINUTES..MAX_DELAY_MINUTES }

                add(
                    buildJsonObject {
                        put("line", line)
                        put("destination", destination)
                        put("minutes", minutes)
                        put("source", source)
                        put("lineColor", lineColor)
                        if (delayMinutes != null) put("delayMinutes", delayMinutes)
                    },
                )
                count++
            }
        }
        if (items.isEmpty()) return null

        // Forma canonica F8.12 senza query `?name=...`: ToolCard.validate() accetta
        // esclusivamente `fluidtransit://stop/<hash>` (1..16 cifre hex minuscole).
        val openUri = stopHashHex
            ?.trim()
            ?.lowercase(Locale.US)
            ?.takeIf { STOP_HASH.matches(it) }
            ?.let { "fluidtransit://stop/$it" }

        val card = ToolCard(
            domain = DOMAIN,
            view = VIEW,
            version = VERSION,
            fields = buildJsonObject {
                put("stopName", stopName)
                put("departures", items)
            },
            open = openUri,
        )
        return card.validated()
    }

    private fun cleanText(raw: String, maxChars: Int): String? {
        val cleaned = raw.replace(CONTROL_CHARS, " ").trim().replace(Regex("\\s+"), " ")
        if (cleaned.isEmpty()) return null
        return if (cleaned.length <= maxChars) cleaned else cleaned.take(maxChars).trimEnd().ifEmpty { null }
    }
}
