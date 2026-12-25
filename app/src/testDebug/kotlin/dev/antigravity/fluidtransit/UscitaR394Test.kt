package dev.antigravity.fluidtransit

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dev.antigravity.fluidengine.account.AccountProtocol
import dev.antigravity.fluidengine.account.PampaAccountClient
import dev.antigravity.fluidengine.account.PlacesAccess
import dev.antigravity.fluidengine.account.testing.FakeAccountStore
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.ThemeMode
import dev.antigravity.fluidengine.map.FluidMapLicenses
import dev.antigravity.fluidengine.ui.fluid.FluidGlassModalHost
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.rememberFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.antigravity.fluidengine.ui.page.FluidTabPages
import dev.antigravity.fluidtransit.ui.RouteMap
import dev.antigravity.fluidtransit.ui.RouteSettings
import dev.antigravity.fluidtransit.ui.map.MapCatalog
import dev.antigravity.fluidtransit.ui.map.MapTimeDialog
import dev.antigravity.fluidtransit.ui.map.RoutePill
import dev.antigravity.fluidtransit.ui.map.SearchGlass
import dev.antigravity.fluidtransit.ui.map.Suggestion
import dev.antigravity.fluidtransit.ui.settings.AccountSyncSection
import dev.antigravity.fluidtransit.ui.settings.TransitLicenses
import dev.antigravity.fluidtransit.ui.settings.accountSyncItem
import dev.antigravity.fluidtransit.ui.theme.FluidTransitTheme
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Le correzioni fatte con l'engine R39.4, l'ultimo prima dell'uscita della 2.0.0. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
class UscitaR394Test {

    @get:Rule
    val compose = createComposeRule()

    private fun righe(node: SemanticsNode): List<TextLayoutResult> = buildList {
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(this)
    }

    /**
     * Quanto fondo resta a sinistra e a destra del codice, in dp, letto dai pixel.
     *
     * Il risultato del layout del testo qui non serve: per un `Text` semplice le
     * semantiche lo rifanno da capo senza la larghezza minima della pastiglia.
     */
    private fun margini(vista: View, codice: String): Pair<Float, Float> {
        val r = compose.onNodeWithText(codice).fetchSemanticsNode().boundsInRoot
        val densita = vista.resources.displayMetrics.density
        val foto = compose.runOnIdle {
            Bitmap.createBitmap(vista.width, vista.height, Bitmap.Config.ARGB_8888).also { vista.draw(Canvas(it)) }
        }
        // Solo le righe di mezzo: negli angoli tondi si vede la pagina, che e' chiara come il testo.
        val righe = (r.top + r.height * .3f).toInt()..(r.top + r.height * .7f).toInt()
        val inchiostro = (r.left.toInt() + 2 until r.right.toInt() - 2).filter { x ->
            righe.any { y -> android.graphics.Color.green(foto.getPixel(x, y)) > 160 }
        }
        assertTrue("«$codice» non si vede", inchiostro.isNotEmpty())
        return (inchiostro.first() - r.left) / densita to (r.right - 1 - inchiostro.last()) / densita
    }

    @Test
    fun `il codice della linea sta al centro della pastiglia`() {
        lateinit var vista: View
        var scala by mutableFloatStateOf(1f)
        val codici = listOf("6", "C1", "23", "301A")
        compose.setContent {
            vista = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scala)) {
                FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                    Column {
                        for (c in codici) RoutePill(text = c, colorRgb = 0xE5006A)
                        // Com'era: serve a sapere che la misura il difetto lo vede.
                        Text(
                            text = "8",
                            color = Color.White,
                            modifier = Modifier
                                .widthIn(min = 44.dp)
                                .background(Color(0xFFE5006A))
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                }
            }
        }
        compose.waitForIdle()
        val (primaSinistra, primaDestra) = margini(vista, "8")
        assertTrue("la misura non vede il difetto: $primaSinistra e $primaDestra", primaDestra - primaSinistra > 8f)
        for (s in listOf(1f, 2f)) {
            compose.runOnIdle { scala = s }
            compose.waitForIdle()
            for (c in codici) {
                val (sinistra, destra) = margini(vista, c)
                assertEquals("«$c» al ${(s * 100).toInt()}%: a sinistra $sinistra dp, a destra $destra dp", sinistra, destra, 2f)
            }
        }
    }

    @Test
    fun `con l'account chiuso la sezione non c'e', e torna quando lo Store riapre`() {
        val store = FakeAccountStore().apply { accountOpen = false }
        val client = PampaAccountClient({ store.host }, store, elapsed = { store.elapsed })
        store.onNotice = { what -> runBlocking { client.onChanged(what) } }
        runBlocking { client.refresh() }

        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                val stato by client.state.collectAsState()
                val visibile by client.accountVisible.collectAsState()
                LazyColumn(Modifier.fillMaxSize()) {
                    accountSyncItem(visibile) {
                        AccountSyncSection(
                            accountState = stato,
                            syncStatus = null,
                            placesAccess = PlacesAccess.NOT_ASKED,
                            sharedPlacesCount = 0,
                            onAccountAction = {},
                            onSyncNow = {},
                            onRequestPlaces = {},
                            onOpenStorePlaces = {},
                        )
                    }
                    item { Text("Aspetto") }
                }
            }
        }

        fun vede(testo: String): Boolean {
            compose.waitForIdle()
            return compose.onAllNodesWithText(testo, substring = true, ignoreCase = true)
                .fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNodeWithText("Aspetto").assertIsDisplayed()
        for (parola in listOf("Account", "Pampa Store", "Luoghi", "Sincronizzazione", "Backup")) {
            assertTrue("«$parola» con l'account chiuso", !vede(parola))
        }

        store.accountOpen = true
        store.notify(AccountProtocol.What.STATE)
        assertTrue(vede("Account e sincronizzazione"))
        assertTrue(vede("Luoghi dell'Account Pampa"))

        // Chi e' gia' dentro non perde niente se lo Store richiude.
        store.accountOpen = false
        store.signIn("acc_1", "Ada Lovelace")
        runBlocking { client.refresh() }
        assertTrue(vede("Ada Lovelace"))
        assertTrue(vede("Sincronizzazione cifrata"))

        store.signOut()
        runBlocking { client.refresh() }
        assertTrue(!vede("Account"))
    }

    /**
     * Dalla R39.4 una scheda nascosta perde il fuoco. La ricerca non deve
     * prenderlo per un'uscita: al ritorno e' ancora aperta, con quello che si
     * stava scrivendo.
     */
    @Test
    fun `cambiando scheda la ricerca resta aperta col suo testo e la tastiera torna al tocco`() {
        var scheda by mutableStateOf(RouteMap)
        var aperta by mutableStateOf(false)
        var testo by mutableStateOf("")
        val trovata = Suggestion("stop", "1a2b", "Piazza Dalmazia", "Fermata", 0, 43.79, 11.24)
        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                FluidTabPages(selected = scheda, modifier = Modifier.fillMaxSize()) { tab ->
                    if (tab == RouteMap) {
                        SearchGlass(
                            backdrop = rememberGlassBackdrop(),
                            open = aperta,
                            query = testo,
                            results = if (testo.isNotEmpty()) listOf(trovata) else emptyList(),
                            saved = emptyList(),
                            recents = emptyList(),
                            nearby = emptyList(),
                            recentLines = emptyList(),
                            onOpen = { aperta = true },
                            onClose = { aperta = false; testo = "" },
                            onQueryChange = { testo = it },
                            onMic = {},
                            onPick = {},
                            hint = "Dove vuoi andare?",
                            plannerMode = true,
                        )
                    } else {
                        Text("Altra scheda")
                    }
                }
            }
        }
        val campo = hasSetTextAction()

        compose.runOnIdle { aperta = true }
        compose.waitForIdle()
        compose.onNode(campo).assertIsFocused().performTextInput("Dal")
        compose.waitForIdle()

        compose.runOnIdle { scheda = RouteSettings }
        compose.waitForIdle()
        compose.onNodeWithText("Altra scheda").assertIsDisplayed()
        compose.runOnIdle { scheda = RouteMap }
        compose.waitForIdle()

        assertTrue("la ricerca si e' chiusa da sola", aperta)
        compose.onNode(campo).assertTextContains("Dal").assertIsNotFocused()
        compose.onNodeWithText("Piazza Dalmazia").assertIsDisplayed()

        compose.onNode(campo).performClick()
        compose.waitForIdle()
        compose.onNode(campo).assertIsFocused().performTextInput("mazia")
        compose.waitForIdle()
        assertEquals("Dalmazia", testo)
    }

    @Test
    @Config(qualifiers = "it-rIT-w360dp-h740dp-xxhdpi")
    fun `a 360 dp la finestra dell'orario non spezza le parole`() {
        var scala by mutableFloatStateOf(1f)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scala)) {
                FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                    val modali = rememberFluidGlassModalHostState()
                    CompositionLocalProvider(LocalFluidGlassModalHostState provides modali) {
                        Box(Modifier.fillMaxSize()) {
                            MapTimeDialog(
                                visible = true,
                                journeyTimeMode = "depart",
                                journeyTimeEpoch = 1_766_650_000L,
                                onNow = {},
                                onChoose = { _, _ -> },
                                onDismiss = {},
                            )
                            FluidGlassModalHost(state = modali, backdrop = rememberGlassBackdrop())
                        }
                    }
                }
            }
        }
        for (s in listOf(1f, 1.3f)) {
            compose.runOnIdle { scala = s }
            compose.waitForIdle()
            val nodi = compose.onAllNodes(
                SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult),
                useUnmergedTree = true,
            ).fetchSemanticsNodes()
            val testi = nodi.flatMap(::righe)
            // Tagliato vuol dire largo meno di quanto il testo chiede su una riga sola.
            val tagliati = nodi.filter { n -> righe(n).any { it.multiParagraph.maxIntrinsicWidth > n.size.width + 1 && it.lineCount == 1 } }
                .flatMap(::righe).map { it.layoutInput.text.text }
            for (atteso in listOf("Parti alle", "Arriva entro", "Adesso", "Fatto")) {
                assertTrue("manca «$atteso»", testi.any { it.layoutInput.text.text == atteso })
                assertTrue("«$atteso» tagliato al ${(s * 100).toInt()}%", atteso !in tagliati)
            }
            val spezzate = testi.filter { r ->
                val t = r.layoutInput.text.text
                (0 until r.lineCount - 1).any { i ->
                    val fine = r.getLineEnd(i)
                    fine in 1 until t.length && t[fine - 1].isLetterOrDigit() && t[fine].isLetterOrDigit()
                }
            }.map { it.layoutInput.text.text }
            assertEquals("parole spezzate al ${(s * 100).toInt()}%", emptyList<String>(), spezzate)
        }
    }

    @Test
    fun `la pagina delle licenze nomina ogni fonte della mappa, foto aerea compresa, e Protocol Buffers`() {
        val pagina = (TransitLicenses + FluidMapLicenses).joinToString("\n") { "${it.name} ${it.author}" }
        for (fonte in listOf(
            "Regione Toscana", "Autolinee Toscane", "AGEA", "OpenStreetMap", "OpenFreeMap", "OpenMapTiles", "MapLibre",
            "Protocol Buffers",
        )) {
            assertTrue("manca $fonte", fonte in pagina)
        }
        assertTrue("manca AGEA nel tasto «i»", "© AGEA" in MapCatalog.styleJson(MapCatalog.MapMode.HYBRID))
    }

    @Test
    fun `la copia di prova non si chiama come l'app vera`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val nome = context.applicationInfo.loadLabel(context.packageManager).toString()
        assertEquals("Fluid Transit prova", nome)
        // Qui dentro si vede solo la build di prova: il nome dell'uscita si legge dal suo file.
        val vera = File("src/main/res/values/strings.xml").readText()
        assertTrue(vera, "<string name=\"app_name\">Fluid Transit</string>" in vera)
    }
}
