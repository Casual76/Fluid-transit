package dev.antigravity.fluidtransit

import android.app.Application
import android.content.Context
import dev.antigravity.fluidtransit.data.favorites.Favorites
import dev.antigravity.fluidtransit.data.places.SavedPlaces
import dev.antigravity.fluidtransit.data.routines.RoutineScheduler
import dev.antigravity.fluidtransit.data.routines.Routines
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * L'aggiornamento dalla 2.0.0, coi file scritti dal suo codice (`dati-2.0.0`, come rifarli sta nel suo
 * LEGGIMI). Preferiti, posti e routine adesso si leggono con `JsonArchive`, che un file che non capisce
 * lo mette da parte in `.rotto`: su un file sano della versione di prima non deve succedere mai.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class Aggiornamento200Test {

    private lateinit var context: Context
    private lateinit var attesi: String

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        val dati = File(requireNotNull(javaClass.classLoader!!.getResource("dati-2.0.0")).toURI())
        attesi = File(dati, "attesi.txt").readText()
        for (cartella in listOf("files", "shared_prefs")) {
            File(dati, cartella).copyRecursively(File(context.dataDir, cartella), overwrite = true)
        }
        dimenticaImpostazioniAperte()
    }

    @After
    fun tearDown() = dimenticaImpostazioniAperte()

    @Test
    fun `chi aggiorna dalla 2_0_0 ritrova tutto, e aggiungere non porta via il resto`() {
        assertEquals(attesi, Istantanea142.leggi(context))

        Favorites(context).toggleStop("1111111111111111", "Nuova")
        SavedPlaces(context).add("Palestra", 43.7, 11.3)
        Routines(context).update(1_730_000_000_002L) { it.withEnabled(false) }
        val dopo = Istantanea142.leggi(context).lines().toSet()
        val perse = attesi.lines().filter { it !in dopo }
        assertEquals("Deve cambiare solo la routine messa in pausa: $perse", 1, perse.size)
        assertTrue(perse.single().startsWith("routine.1 = 1730000000002|"))
        val rotti = context.filesDir.listFiles().orEmpty().map { it.name }.filter { it.endsWith(".rotto") }
        assertEquals("Un file sano non si mette da parte", emptyList<String>(), rotti)
    }

    @Test
    fun `le routine della 2_0_0 tornano armate e quella in pausa no`() {
        RoutineScheduler.rescheduleMissing(context)
        val sveglie = context.getSharedPreferences("routine_alarms", Context.MODE_PRIVATE)
        assertNotNull(sveglie.getString("1730000000001", null))
        assertNotNull(sveglie.getString("1730000000002", null))
        assertNull(sveglie.getString("1730000000003", null))
        assertEquals(20_030L, sveglie.getLong("notified:1730000000001", -1L))
    }
}
