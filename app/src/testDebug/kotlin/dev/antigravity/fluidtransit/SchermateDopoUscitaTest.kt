package dev.antigravity.fluidtransit

import android.app.Application
import android.content.Context
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import dev.antigravity.fluidtransit.data.account.PersonalTraces
import dev.antigravity.fluidtransit.ui.FreshAfterWipe
import dev.antigravity.fluidtransit.ui.map.MapPrefs
import dev.antigravity.fluidtransit.ui.map.RecentSearches
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * L'uscita da remoto con l'app aperta: [UscitaDaRemotoTest] guarda i file, qui si guarda lo schermo.
 *
 * La mappa vera qui non parte, quindi la schermata e' finta; tiene pero' le ricerche come le tiene
 * `MapScreen`, lette una volta sola, e la fermata aperta come la salva Android.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SchermateDopoUscitaTest {
    @get:Rule
    val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private var tocca: () -> Unit = {}

    @Before
    fun unaPersonaCheHaCercato() {
        RecentSearches(context).add(RecentSearches.Entry("stop", "9f3c", "Stazione SMN", "", 0, 43.77, 11.24))
        MapPrefs(context).camera = doubleArrayOf(43.77, 11.24, 16.2)
    }

    @Composable
    private fun Schermata() {
        val recenti = remember { RecentSearches(context).load() }
        var aperta by rememberSaveable { mutableStateOf("nessuna") }
        tocca = { aperta = "Stazione SMN" }
        BasicText("recenti ${recenti.size}, aperta $aperta")
    }

    private fun siLegge(testo: String) = compose.onNodeWithText(testo).assertExists()

    @Test
    fun `le schermate aperte ripartono da zero`() {
        compose.setContent { FreshAfterWipe { Schermata() } }
        compose.runOnIdle { tocca() }
        siLegge("recenti 1, aperta Stazione SMN")

        assertTrue(runBlocking { PersonalTraces.clear(context) })

        siLegge("recenti 0, aperta nessuna")
        assertNull(MapPrefs(context).camera)
    }

    @Test
    fun `quello che Android aveva conservato non torna riaprendo l'app`() {
        var registro by mutableStateOf<SaveableStateRegistry?>(SaveableStateRegistry(null) { true })
        compose.setContent {
            registro?.let { r ->
                CompositionLocalProvider(LocalSaveableStateRegistry provides r) { FreshAfterWipe { Schermata() } }
            }
        }
        fun chiudiERiapri(inMezzo: () -> Unit) {
            val conservato = compose.runOnIdle { registro!!.performSave() }
            compose.runOnIdle { registro = null }
            compose.waitForIdle()
            inMezzo()
            compose.runOnIdle { registro = SaveableStateRegistry(conservato) { true } }
        }
        compose.runOnIdle { tocca() }

        // Senza uscita lo stato torna, com'e' giusto: e' la prova che qui si conserva davvero.
        chiudiERiapri {}
        siLegge("recenti 1, aperta Stazione SMN")

        chiudiERiapri { assertTrue(runBlocking { PersonalTraces.clear(context) }) }
        siLegge("recenti 0, aperta nessuna")
    }
}
