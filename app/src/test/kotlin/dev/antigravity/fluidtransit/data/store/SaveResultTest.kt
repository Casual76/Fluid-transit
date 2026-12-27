package dev.antigravity.fluidtransit.data.store

import dev.antigravity.fluidtransit.data.favorites.Favorites
import dev.antigravity.fluidtransit.data.places.SavedPlaces
import dev.antigravity.fluidtransit.data.routines.Routines
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SaveResultTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `il motivo del mancato salvataggio viene dalla modifica stessa`() {
        val file = File(tmp.root, "archivio.json")
        val stelle = Favorites(file)
        val posti = SavedPlaces(file)
        val routine = Routines(file)
        val r = Routines.Routine(1, "Scuola", 43.7, 11.2, 43.8, 11.3, "Scuola", setOf(1), "arrive", 480, true)

        // Una cartella al posto del file impedisce la lettura.
        assertTrue(file.mkdir())
        assertEquals(SaveResult.READ_FAILED, stelle.toggleStop("a", "Duomo"))
        assertEquals(SaveResult.READ_FAILED, posti.add("Casa", 43.7, 11.2))
        assertEquals(SaveResult.READ_FAILED, routine.add(r))
        assertTrue(file.delete())

        // Il file e' leggibile, ma non c'e' dove scrivere la nuova versione.
        val part = File(file.path + Durable.PART_SUFFIX)
        assertTrue(part.mkdir())
        File(part, "occupato").writeText("x")
        assertEquals(SaveResult.WRITE_FAILED, stelle.toggleRoute("b", "7", 0))
        assertEquals(SaveResult.WRITE_FAILED, posti.add("Casa", 43.7, 11.2))
        assertEquals(SaveResult.WRITE_FAILED, routine.add(r))
    }

    @Test
    fun `togliere una stella gia' tolta non la rimette e non conferma una seconda rimozione`() {
        val stelle = Favorites(File(tmp.root, "stelle.json"))
        assertEquals(SaveResult.SAVED, stelle.toggleStop("a", "Duomo"))
        assertEquals(SaveResult.SAVED, stelle.removeStop("a"))
        assertEquals(SaveResult.UNCHANGED, stelle.removeStop("a"))
        assertEquals(SaveResult.UNCHANGED, stelle.removeRoute("b"))
        assertTrue(stelle.stops().isEmpty())
        assertTrue(stelle.routes().isEmpty())
    }
}
