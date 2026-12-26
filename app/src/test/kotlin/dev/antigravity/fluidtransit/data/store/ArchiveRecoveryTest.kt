package dev.antigravity.fluidtransit.data.store

import dev.antigravity.fluidtransit.data.favorites.Favorites
import dev.antigravity.fluidtransit.data.places.SavedPlaces
import dev.antigravity.fluidtransit.data.routines.Routines
import java.io.File
import java.io.IOException
import java.nio.file.Path
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ArchiveRecoveryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val File.rotto get() = File(path + ".rotto")
    private val File.part get() = File(path + Durable.PART_SUFFIX)

    private val stelle = """{"stops":[{"h":"a","n":"Città"}],"routes":[{"h":"b","n":"7"}]}"""
    private val casa = """{"id":1,"label":"Casa","lat":43.7,"lon":11.2}"""
    private val viaggio = """{"id":1,"fromLat":43.7,"fromLon":11,"toLat":43,"toLon":11,"days":[1],"anchorMinutes":480}"""

    @Test
    fun `una stella guasta lascia sia la fermata sia la linea`() {
        val bytes = """{"stops":[{"h":"a","n":"Città"}],"routes":[{"h":null},{"h":"b","n":"7"}]}""".toByteArray()
        val f = tmp.newFile().apply { writeBytes(bytes) }
        val s = Favorites(f)
        assertEquals("Città", s.stops().single().name)
        assertEquals("7", s.routes().single().shortName)
        assertFalse(s.readable)
        assertArrayEquals(bytes, f.readBytes())
        assertFalse(f.rotto.exists())

        s.toggleStop("c", "Duomo")
        assertTrue(s.readable)
        assertEquals(listOf("a", "c"), Favorites(f).stops().map { it.idHashHex })
        assertEquals("b", Favorites(f).routes().single().idHashHex)
        assertArrayEquals(bytes, f.rotto.readBytes())
        s.toggleRoute("d", "8", 0)
        assertArrayEquals(bytes, f.rotto.readBytes())
    }

    @Test
    fun `un posto senza coordinate non cancella quelli prima e dopo`() {
        val bytes = """[$casa,{"id":3,"label":"X"},{"id":2,"label":"Scuola","lat":43,"lon":11}]""".toByteArray()
        val f = tmp.newFile().apply { writeBytes(bytes) }
        val s = SavedPlaces(f)
        assertEquals(listOf(1L, 2L), s.load().map { it.id })
        assertFalse(s.readable)
        assertArrayEquals(bytes, f.readBytes())
        assertFalse(f.rotto.exists())

        s.add("Lavoro", 43.8, 11.3)
        assertEquals(listOf("Casa", "Scuola", "Lavoro"), SavedPlaces(f).load().map { it.label })
        assertArrayEquals(bytes, f.rotto.readBytes())
    }

    @Test
    fun `una routine guasta non impedisce di aggiornare le altre`() {
        val seconda = viaggio.replace("\"id\":1", "\"id\":2")
        val bytes = "[$viaggio, null, $seconda]".toByteArray()
        val f = tmp.newFile().apply { writeBytes(bytes) }
        val s = Routines(f)
        assertEquals(listOf(1L, 2L), s.list().map { it.id })
        assertFalse(s.readable)
        s.update(3) { error("routine assente") }
        assertArrayEquals(bytes, f.readBytes())
        assertFalse(f.rotto.exists())

        s.update(2) { it.withEnabled(false) }
        assertEquals(listOf(true, false), Routines(f).list().map { it.enabled })
        assertArrayEquals(bytes, f.rotto.readBytes())
    }

    @Test
    fun `un carattere rovinato in un nome non porta via l'elenco`() {
        val bytes = stelle.toByteArray().also { it[stelle.indexOf('C')] = 0xff.toByte() }
        val f = tmp.newFile().apply { writeBytes(bytes) }
        val s = Favorites(f)
        assertEquals("a", s.stops().single().idHashHex)
        assertEquals("7", s.routes().single().shortName)
        assertFalse(s.readable)

        s.toggleStop("c", "Duomo")
        val dopo = Favorites(f)
        assertEquals(listOf("a", "c"), dopo.stops().map { it.idHashHex })
        assertTrue(dopo.readable)
        assertArrayEquals(bytes, f.rotto.readBytes())
    }

    @Test
    fun `un carattere di troppo in fondo non porta via l'elenco`() {
        for (coda in listOf("X", "}", "/*")) {
            val bytes = "[$casa]$coda".toByteArray()
            val f = tmp.newFile().apply { writeBytes(bytes) }
            val s = SavedPlaces(f)
            assertEquals("Casa", s.load().single().label)
            assertFalse(s.readable)
            s.add("Lavoro", 43.8, 11.3)
            assertEquals(listOf("Casa", "Lavoro"), SavedPlaces(f).load().map { it.label })
            assertArrayEquals(bytes, f.rotto.readBytes())
        }
    }

    @Test
    fun `svuotare non ha bisogno di leggere ne' di mettere da parte una copia`() {
        val f = tmp.newFile().apply { writeText("non JSON") }
        // Qui la copia non si puo' scrivere: come a disco quasi pieno, dove ci sta solo l'elenco vuoto.
        assertTrue(f.rotto.part.mkdir())
        File(f.rotto.part, "occupato").writeText("x")
        val s = Favorites(f)
        assertTrue(s.clear())
        val dopo = Favorites(f)
        assertTrue(dopo.stops().isEmpty())
        assertTrue(dopo.readable)
        assertFalse(f.rotto.exists() || f.rotto.part.exists())
    }

    @Test
    fun `senza copia integra non si ricomincia nemmeno con un file che non e' JSON`() {
        val bytes = "non JSON".toByteArray() + 0xff.toByte()
        val f = tmp.newFile().apply { writeBytes(bytes) }
        f.rotto.writeText("copia precedente")
        val s = Favorites(f)
        var modifiche = 0
        s.onMutation = { modifiche++ }
        assertTrue(s.stops().isEmpty())
        assertFalse(s.readable)
        assertTrue(f.rotto.part.mkdir())
        s.toggleStop("a", "Prima")
        assertArrayEquals(bytes, f.readBytes())
        assertEquals("copia precedente", f.rotto.readText())
        assertEquals(0, modifiche)

        f.rotto.part.delete()
        s.toggleStop("a", "Prima")
        assertArrayEquals(bytes, f.rotto.readBytes())
        assertEquals("Prima", Favorites(f).stops().single().name)
        assertEquals(1, modifiche)
    }

    // Fallisce solo il primo accesso. Il percorso e la scrittura successiva
    // restano validi, anche quando si esegue la prova come root.
    private class Intermittente(f: File) : File(f.path) {
        var errore: Throwable? = null

        private fun accesso() {
            errore?.let { errore = null; throw it }
        }

        override fun isFile(): Boolean {
            accesso()
            return super.isFile()
        }

        override fun toPath(): Path {
            accesso()
            return super.toPath()
        }
    }

    @Test
    fun `un errore passeggero non diventa una stella nuova su un archivio vuoto`() {
        for (errore in listOf(IOException(), OutOfMemoryError())) {
            val f = tmp.newFile().apply { writeText(stelle) }
            val percorso = Intermittente(f)
            val s = Favorites(percorso)
            var modifiche = 0
            s.onMutation = { modifiche++ }
            percorso.errore = errore
            s.toggleStop("c", "Duomo")
            assertFalse(s.readable)
            assertArrayEquals(stelle.toByteArray(), f.readBytes())
            assertFalse(f.rotto.exists())
            assertEquals(0, modifiche)
            assertEquals("a", s.stops().single().idHashHex)
            assertTrue(s.readable)

            s.toggleStop("c", "Duomo")
            assertEquals(listOf("a", "c"), Favorites(f).stops().map { it.idHashHex })
            assertEquals(1, modifiche)
        }
    }

    @Test
    fun `se la lettura fallisce aggiornare togliere o sostituire non scrive e non avvisa`() {
        val f = tmp.newFile().apply { writeText("[$viaggio]") }
        val copia = "copia precedente".toByteArray()
        f.rotto.writeBytes(copia)
        val percorso = Intermittente(f)
        val s = Routines(percorso)
        var modifiche = 0
        s.onMutation = { modifiche++ }
        percorso.errore = IOException()
        s.update(1) { error("lettura fallita") }
        assertFalse(s.readable)
        percorso.errore = IOException()
        s.remove(1)
        assertFalse(s.readable)
        // Il lavoro a meta' di un altro salvataggio dice se si e' provato a scrivere.
        f.part.writeText("intatto")
        percorso.errore = IOException()
        assertFalse(s.replaceAll(emptyList()))
        assertEquals("intatto", f.part.readText())
        assertArrayEquals("[$viaggio]".toByteArray(), f.readBytes())
        assertArrayEquals(copia, f.rotto.readBytes())
        assertEquals(0, modifiche)
        assertEquals(1L, s.list().single().id)
        assertTrue(s.readable)
        s.update(2) { error("routine assente") }
        assertArrayEquals("[$viaggio]".toByteArray(), f.readBytes())
    }

    @Test
    fun `anche il ripristino a freddo protegge il file e la pulizia toglie tutte le copie`() {
        val f = tmp.newFile().apply { writeText("non JSON") }
        val s = SavedPlaces(f)
        assertTrue(s.replaceAll(emptyList()))
        assertArrayEquals("non JSON".toByteArray(), f.rotto.readBytes())
        f.part.writeText("a metà")
        f.rotto.part.writeText("a metà")
        assertTrue(s.clear())
        assertFalse(f.rotto.exists() || f.part.exists() || f.rotto.part.exists())

        f.rotto.writeText("privato")
        assertTrue(f.part.mkdir())
        File(f.part, "occupato").writeText("x")
        assertTrue(s.wipe())
        assertFalse(f.exists() || f.rotto.exists() || f.part.exists())

        assertTrue(f.rotto.mkdir())
        File(f.rotto, "occupato").writeText("x")
        assertFalse(s.wipe())
    }
}
