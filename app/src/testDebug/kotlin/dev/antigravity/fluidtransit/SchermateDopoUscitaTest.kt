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
import dev.antigravity.fluidtransit.data.account.TransitAccountGateway
import dev.antigravity.fluidtransit.data.favorites.Favorites
import dev.antigravity.fluidtransit.data.nav.NavState
import dev.antigravity.fluidtransit.data.places.SavedPlaces
import dev.antigravity.fluidtransit.data.routines.Routines
import dev.antigravity.fluidtransit.data.sync.TransitSyncCoordinator
import dev.antigravity.fluidtransit.ui.FreshAfterWipe
import dev.antigravity.fluidtransit.ui.RouteAlerts
import dev.antigravity.fluidtransit.ui.RouteMap
import dev.antigravity.fluidtransit.ui.RouteTabsRoot
import dev.antigravity.fluidtransit.ui.RouteToday
import dev.antigravity.fluidtransit.ui.map.MapPrefs
import dev.antigravity.fluidtransit.ui.map.RecentSearches
import dev.antigravity.fluidtransit.ui.nav.Deeplink
import dev.antigravity.fluidtransit.ui.theme.FluidTransitTheme
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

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
        MapPrefs(context).saveCamera(FIRENZE, seenWipes = 0)
        Favorites(context).toggleStop("9f3c", "Stazione SMN")
    }

    @Composable
    private fun Scheda(nome: String) {
        val recenti = remember { RecentSearches(context).load() + Favorites(context).stops() }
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

    /**
     * Quella vera, col coordinatore dell'app e i suoi thread. L'account non serve: chi la chiede e' l'engine.
     * [pulizia] e' l'ultima cosa che si svuota (posti condivisi, sveglie), e le schermate non devono ripartire prima.
     */
    private fun uscita(pulizia: () -> Unit = {}) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val senzaAccount = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(TransitAccountGateway::class.java)) { _, m, _ ->
            error("l'uscita non deve chiedere ${m.name}")
        } as TransitAccountGateway
        val coordinator = TransitSyncCoordinator.create(
            context, senzaAccount, Favorites(context), SavedPlaces(context), Routines(context), scope,
            onWipedCleanup = pulizia,
        )
        runBlocking { coordinator.handleRemoteWipe() }
        scope.cancel()
    }

    private fun siLegge(testo: String) = compose.onNodeWithText(testo).assertExists()

    /** La fermata aperta sulla mappa e su Oggi, e gli avvisi sopra a tutt'e due. */
    private fun usaLApp() {
        for (scheda in listOf(RouteMap, RouteToday)) {
            compose.runOnIdle { vai(scheda) }
            compose.waitForIdle()
            compose.runOnIdle { apri.getValue(scheda)() }
            siLegge("$scheda: recenti 2, aperta Stazione SMN")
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
        siLegge("$RouteToday: recenti 2, aperta Stazione SMN")

        chiudiERiapri { uscita() }
        tuttoDaCapo()
    }

    @Test
    fun `le schermate ripartono per ultime, a pulizia finita`() {
        var durante = -1
        uscita(pulizia = { durante = MapPrefs(context).wipes })
        assertEquals("non prima della fine", 0, durante)
        assertEquals(1, MapPrefs(context).wipes)
    }

    @Test
    fun `una mappa che si chiude non riscrive il posto appena dimenticato`() {
        val prefs = MapPrefs(context)
        val vecchia = prefs.wipes
        // La mappa aperta si e' mossa fra la cancellazione dei file e la ripartenza.
        uscita(pulizia = { MapPrefs(context).saveCamera(FIRENZE, vecchia) })
        assertNull(prefs.camera)
        prefs.saveCamera(FIRENZE, vecchia)
        assertNull(prefs.camera)
        prefs.saveCamera(FIRENZE, prefs.wipes)
        assertEquals(43.77, prefs.camera!![0], 0.001)
    }

    @Test
    fun `con le schermate se ne va anche quello che vive con l'app`() {
        // L'app vera senza il suo avvio, che qui scaricherebbe gli orari.
        val app = FluidTransitApp()
        ReflectionHelpers.callInstanceMethod<Unit>(
            app, "attachBaseContext", ReflectionHelpers.ClassParameter.from(Context::class.java, context),
        )
        app.pendingLink.value = Deeplink.parse("fluidtransit://stop/9f3c?name=Stazione%20SMN")
        assertNotNull(app.pendingLink.value)
        app.navigation.publish(NavState("ride", "Casa", "ride", "Scendi a Stazione SMN", "", 1, 4, 0L))

        app.forgetPerson()

        assertNull(app.pendingLink.value)
        assertNull(app.navigation.state.value)
    }

    /** Una finestra nuova che se ne dimentica terrebbe i dati sullo schermo, e nessuna prova lo vedrebbe. */
    @Test
    fun `ogni finestra dell'app passa da FreshAfterWipe`() {
        val sorgenti = File("src/main").walk().filter { it.extension == "kt" }.associate { it.name to it.readText() }
        val finestre = sorgenti.filterValues { Regex("""\bsetContent\s*[({]""").containsMatchIn(it) }
        assertEquals(setOf("MainActivity.kt", "StopWidgetConfigActivity.kt"), finestre.keys)
        assertEquals(emptySet<String>(), finestre.filterValues { "FreshAfterWipe {" !in it }.keys)
    }

    private companion object {
        val FIRENZE = doubleArrayOf(43.77, 11.24, 16.2)
    }
}
