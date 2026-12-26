package dev.antigravity.fluidtransit

import android.app.Application
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.ui.page.FluidPageHost
import dev.antigravity.fluidengine.ui.page.FluidPageTransition
import dev.antigravity.fluidengine.ui.page.FluidTabPages
import dev.antigravity.fluidtransit.data.account.PersonalTraces
import dev.antigravity.fluidtransit.ui.FreshAfterWipe
import dev.antigravity.fluidtransit.ui.RouteAlerts
import dev.antigravity.fluidtransit.ui.RouteMap
import dev.antigravity.fluidtransit.ui.RouteTabsRoot
import dev.antigravity.fluidtransit.ui.RouteToday
import dev.antigravity.fluidtransit.ui.map.MapPrefs
import dev.antigravity.fluidtransit.ui.map.RecentSearches
import dev.antigravity.fluidtransit.ui.theme.FluidTransitTheme
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * L'uscita da remoto con l'app aperta: [UscitaDaRemotoTest] guarda i file, qui si guarda lo schermo.
 *
 * La mappa vera qui non parte, quindi le schede sono finte. Tengono pero' quello che tiene `MapScreen`, nello
 * stesso modo: le ricerche lette una volta sola, e la fermata aperta come la conserva Android.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
class SchermateDopoUscitaTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val apri = HashMap<String, () -> Unit>()
    private var vai: (String) -> Unit = {}
    private var sopra: (String?) -> Unit = {}

    @Before
    fun unaPersonaCheHaCercato() {
        RecentSearches(context).add(RecentSearches.Entry("stop", "9f3c", "Stazione SMN", "", 0, 43.77, 11.24))
        MapPrefs(context).camera = doubleArrayOf(43.77, 11.24, 16.2)
    }

    @Composable
    private fun Scheda(nome: String) {
        val recenti = remember { RecentSearches(context).load() }
        var aperta by rememberSaveable { mutableStateOf("nessuna") }
        apri[nome] = { aperta = "Stazione SMN" }
        Column { BasicText("$nome: recenti ${recenti.size}, aperta $aperta") }
    }

    /** Come la shell: le schede visitate restano vive, e sopra ci puo' stare un'altra pagina. */
    @Composable
    private fun Shell() {
        var scheda by rememberSaveable { mutableStateOf(RouteMap) }
        var pagina by rememberSaveable { mutableStateOf<String?>(null) }
        vai = { scheda = it }
        sopra = { pagina = it }
        FluidPageHost(
            stack = listOfNotNull(RouteTabsRoot, pagina),
            onBack = { pagina = null },
            modifier = Modifier.fillMaxSize(),
            transition = { FluidPageTransition.Slide },
        ) { p ->
            if (p == RouteAlerts) {
                BasicText("Avvisi delle tue linee")
            } else {
                FluidTabPages(selected = scheda, modifier = Modifier.fillMaxSize()) { Scheda(it) }
            }
        }
    }

    private fun mostra(contenuto: @Composable () -> Unit) = compose.setContent {
        FluidTransitTheme(settings = EngineSettings(), systemBars = false, content = contenuto)
    }

    private fun uscita() = assertTrue(runBlocking { PersonalTraces.clear(context) })

    private fun siLegge(testo: String) = compose.onNodeWithText(testo).assertExists()

    /** La fermata aperta sulla mappa e su Oggi, e gli avvisi sopra a tutt'e due. */
    private fun usaLApp() {
        for (scheda in listOf(RouteMap, RouteToday)) {
            compose.runOnIdle { vai(scheda) }
            compose.waitForIdle()
            compose.runOnIdle { apri.getValue(scheda)() }
            siLegge("$scheda: recenti 1, aperta Stazione SMN")
        }
        compose.runOnIdle { sopra(RouteAlerts) }
        siLegge("Avvisi delle tue linee")
    }

    private fun tuttoDaCapo() {
        compose.onNodeWithText("Avvisi delle tue linee").assertDoesNotExist()
        siLegge("$RouteMap: recenti 0, aperta nessuna")
        compose.runOnIdle { vai(RouteToday) }
        siLegge("$RouteToday: recenti 0, aperta nessuna")
        assertNull(MapPrefs(context).camera)
    }

    @Test
    fun `con l'app davanti ripartono da zero la pagina sopra e le schede sotto`() {
        mostra { FreshAfterWipe { Shell() } }
        usaLApp()
        uscita()
        tuttoDaCapo()
    }

    @Test
    fun `con l'app in secondo piano si ritrova tutto da capo al ritorno`() {
        mostra { FreshAfterWipe { Shell() } }
        usaLApp()
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        uscita()
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        tuttoDaCapo()
    }

    @Test
    fun `quello che Android aveva conservato non torna riaprendo l'app`() {
        var registro by mutableStateOf<SaveableStateRegistry?>(SaveableStateRegistry(null) { true })
        mostra {
            registro?.let { r ->
                CompositionLocalProvider(LocalSaveableStateRegistry provides r) { FreshAfterWipe { Shell() } }
            }
        }
        fun chiudiERiapri(inMezzo: () -> Unit) {
            val conservato = compose.runOnIdle { registro!!.performSave() }
            compose.runOnIdle { registro = null }
            compose.waitForIdle()
            inMezzo()
            compose.runOnIdle { registro = SaveableStateRegistry(conservato) { true } }
        }
        usaLApp()

        // Senza uscita lo stato torna, com'e' giusto: e' la prova che qui si conserva davvero.
        chiudiERiapri {}
        siLegge("Avvisi delle tue linee")
        compose.runOnIdle { sopra(null) }
        siLegge("$RouteToday: recenti 1, aperta Stazione SMN")

        chiudiERiapri { uscita() }
        tuttoDaCapo()
    }

    /** Una finestra nuova che se ne dimentica terrebbe i dati sullo schermo, e nessuna prova lo vedrebbe. */
    @Test
    fun `ogni finestra dell'app passa da FreshAfterWipe`() {
        val sorgenti = File("src/main").walk().filter { it.extension == "kt" }.associate { it.name to it.readText() }
        val finestre = sorgenti.filterValues { "setContent {" in it }
        assertEquals(setOf("MainActivity.kt", "StopWidgetConfigActivity.kt"), finestre.keys)
        assertEquals(emptySet<String>(), finestre.filterValues { "FreshAfterWipe {" !in it }.keys)
    }
}
