package dev.antigravity.fluidtransit.data.routines

import dev.antigravity.fluidengine.sync.SyncDocument
import dev.antigravity.fluidengine.sync.SyncField
import dev.antigravity.fluidengine.sync.SyncHlc
import dev.antigravity.fluidengine.sync.SyncValue
import dev.antigravity.fluidtransit.data.sync.TransitSyncSchema
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Il consiglio e la nota sugli orari sono di questo telefono e non viaggiano:
 * ogni giro di sincronizzazione riscrive la routine intera, e cio' che non si
 * riporta a mano sparisce. La nota si perdeva cosi' senza far cadere niente:
 * la scheda tornava a dire "nessun bus" al posto di "orari scaduti".
 */
class RoutineSyncNoteTest {

    private val locale = Routines.Routine(
        id = 7L, label = "Scuola", fromLat = 43.77, fromLon = 11.24, toLat = 43.80, toLon = 11.25,
        toName = "Careggi", days = setOf(1, 2), anchor = "arrive", anchorMinutes = 510, enabled = true,
        lastAdviceEpoch = 0L, lastAdviceText = "Orari mancanti", lastComputeEpoch = 1_799_800_000L,
        coverageNote = "Orari scaduti",
    )

    private fun ricevuta(anchorMinutes: Long): Routines.Routine {
        val valori = mapOf(
            "active" to SyncValue.Bool(true),
            "id" to SyncValue.Integer(7L),
            "label" to SyncValue.Text("Scuola"),
            "fromLat" to SyncValue.Real(43.77),
            "fromLon" to SyncValue.Real(11.24),
            "toLat" to SyncValue.Real(43.80),
            "toLon" to SyncValue.Real(11.25),
            "toName" to SyncValue.Text("Careggi"),
            "days" to SyncValue.Text("1,2"),
            "anchor" to SyncValue.Text("arrive"),
            "anchorMinutes" to SyncValue.Integer(anchorMinutes),
            "enabled" to SyncValue.Bool(true),
        )
        val documento = SyncDocument(valori.mapValues { SyncField(it.value, SyncHlc(1, 0, "a")) })
        return TransitSyncSchema.readRoutine(documento, mapOf(7L to locale))!!
    }

    @Test
    fun `una routine uguale a quella di qui tiene la nota sugli orari`() {
        val dopo = ricevuta(anchorMinutes = 510)
        assertEquals("Orari scaduti", dopo.coverageNote)
        assertEquals("Orari mancanti", dopo.lastAdviceText)
        assertEquals(1_799_800_000L, dopo.lastComputeEpoch)
    }

    @Test
    fun `se l'altro telefono ha cambiato l'ora la nota vecchia se ne va`() {
        val dopo = ricevuta(anchorMinutes = 540)
        assertEquals("", dopo.coverageNote)
        assertEquals("", dopo.lastAdviceText)
        assertEquals(0L, dopo.lastComputeEpoch)
    }
}
