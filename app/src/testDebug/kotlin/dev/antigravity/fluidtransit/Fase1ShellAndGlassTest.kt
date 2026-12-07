package dev.antigravity.fluidtransit

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.ThemeMode
import dev.antigravity.fluidengine.ui.fluid.FluidButton
import dev.antigravity.fluidengine.ui.fluid.FluidFloatingTabBar
import dev.antigravity.fluidengine.ui.fluid.FluidFloatingTabBarInlineBehavior
import dev.antigravity.fluidengine.ui.fluid.FluidNotification
import dev.antigravity.fluidengine.ui.fluid.FluidNotificationHost
import dev.antigravity.fluidengine.ui.fluid.LocalFluidNotificationHostState
import dev.antigravity.fluidengine.ui.fluid.fluidContentColumns
import dev.antigravity.fluidengine.ui.fluid.rememberFluidFloatingTabBarScrollConnection
import dev.antigravity.fluidengine.ui.fluid.rememberFluidNotificationHostState
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.antigravity.fluidengine.ui.page.FluidPageHost
import dev.antigravity.fluidengine.ui.page.FluidPageTransition
import dev.antigravity.fluidengine.ui.page.FluidTabPages
import dev.antigravity.fluidtransit.data.rt.GtfsRtLite
import dev.antigravity.fluidtransit.ui.RouteAlerts
import dev.antigravity.fluidtransit.ui.RouteFavorites
import dev.antigravity.fluidtransit.ui.RouteMap
import dev.antigravity.fluidtransit.ui.RouteSettings
import dev.antigravity.fluidtransit.ui.RouteTabsRoot
import dev.antigravity.fluidtransit.ui.RouteToday
import dev.antigravity.fluidtransit.ui.alerts.AlertFilterTab
import dev.antigravity.fluidtransit.ui.alerts.AlertsFilterBar
import dev.antigravity.fluidtransit.ui.countActivePersonalAlerts
import dev.antigravity.fluidtransit.ui.shellTabs
import dev.antigravity.fluidtransit.ui.theme.FluidTransitTheme
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Verifiche UI Fase 1: pillola in basso con icone piene R6 e badge, schede
 * vive [FluidTabPages] senza rimbalzi di ciclo di vita sulla Mappa, filtro
 * avvisi [FluidGlassTabs] + [FluidGlassBadge] al 200% e in RTL, colonne tablet
 * D-05 da 600 dp e notifica Undo in italiano D-06.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "en-w360dp-h640dp-xhdpi")
class Fase1ShellAndGlassTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `le quattro schede hanno icone piene R6 e il badge su Oggi segue gli avvisi`() {
        val quiet = shellTabs(todayAlertCount = 0)
        assertEquals(listOf(RouteMap, RouteToday, RouteFavorites, RouteSettings), quiet.map { it.route })
        for (tab in quiet) {
            assertNotNull("scheda ${tab.route} senza filledIcon", tab.filledIcon)
            assertNull(tab.badge)
        }

        val withAlerts = shellTabs(todayAlertCount = 3)
        val todayTab = withAlerts.first { it.route == RouteToday }
        assertEquals(3, todayTab.badge?.count)
        assertTrue(todayTab.badge?.contentDescription?.contains("3") == true)
    }

    @Test
    fun `countActivePersonalAlerts conta solo avvisi attivi sulle linee preferite`() {
        val now = 1_790_000_000L
        val mine = setOf(10L, 20L)
        val alerts = listOf(
            // Attivo su linea preferita -> conta
            GtfsRtLite.RtAlert(setOf(10L), "Deviazione 17", "", now - 600, now + 3600),
            // Futuro su linea preferita -> non conta nel badge attivo
            GtfsRtLite.RtAlert(setOf(20L), "Sciopero domani", "", now + 3600, now + 7200),
            // Generico di rete (nessuna linea) -> non conta nel badge personale
            GtfsRtLite.RtAlert(emptySet(), "Avviso rete", "", now - 600, now + 3600),
            // Attivo su altra linea -> non conta
            GtfsRtLite.RtAlert(setOf(99L), "Altra linea", "", now - 600, now + 3600),
            // Scaduto su linea preferita -> non conta
            GtfsRtLite.RtAlert(setOf(10L), "Finito", "", now - 7200, now - 60),
        )

        assertEquals(1, countActivePersonalAlerts(alerts, mine, now))
        assertEquals(0, countActivePersonalAlerts(alerts, emptySet(), now))
    }

    @Test
    fun `FluidPageHost e FluidTabPages sospendono la Mappa senza rimbalzi e preservano lo stato`() {
        var selected by mutableStateOf(RouteMap)
        var above by mutableStateOf<String?>(null)
        var themeMode by mutableStateOf(ThemeMode.LIGHT)
        val mapEvents = mutableListOf<Lifecycle.Event>()
        var latestMapState: Lifecycle.State = Lifecycle.State.INITIALIZED

        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = themeMode), systemBars = false) {
                val backdrop = rememberGlassBackdrop()
                val scroll = rememberFluidFloatingTabBarScrollConnection(
                    inlineBehavior = FluidFloatingTabBarInlineBehavior.Never,
                )
                Box(Modifier.fillMaxSize()) {
                    FluidPageHost(
                        stack = listOfNotNull(RouteTabsRoot, above),
                        onBack = { above = null },
                        modifier = Modifier.fillMaxSize(),
                        transition = { FluidPageTransition.Slide },
                    ) { page ->
                        if (page == RouteAlerts) {
                            Column {
                                Text("Schermata avvisi")
                                FluidButton(text = "Torna indietro", onClick = { above = null })
                            }
                        } else {
                            FluidTabPages(
                                selected = selected,
                                modifier = Modifier.fillMaxSize(),
                            ) { tab ->
                                if (tab == RouteMap) {
                                    val owner = LocalLifecycleOwner.current
                                    DisposableEffect(owner) {
                                        val obs = LifecycleEventObserver { _, ev ->
                                            mapEvents += ev
                                            latestMapState = owner.lifecycle.currentState
                                        }
                                        owner.lifecycle.addObserver(obs)
                                        onDispose { owner.lifecycle.removeObserver(obs) }
                                    }
                                }
                                var visits by remember { mutableIntStateOf(0) }
                                Column {
                                    Text("Contenuto $tab")
                                    Text("Contatore $tab: $visits")
                                    FluidButton(
                                        text = "Incrementa $tab",
                                        onClick = { visits++ },
                                    )
                                    FluidButton(
                                        text = "Apri avvisi $tab",
                                        onClick = { above = RouteAlerts },
                                    )
                                }
                            }
                        }
                    }
                    if (above == null) {
                        FluidFloatingTabBar(
                            items = shellTabs(todayAlertCount = 2),
                            selectedRoute = selected,
                            onSelect = { selected = it.route },
                            onReselect = {},
                            scrollConnection = scroll,
                            backdrop = backdrop,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }

        compose.onNodeWithText("Incrementa map").performClick()
        compose.onNodeWithText("Contatore map: 1").assertIsDisplayed()
        compose.waitForIdle()
        mapEvents.clear()

        // Cambio scheda via pillola in basso: la Mappa deve scendere a CREATED senza rimbalzi ON_RESUME.
        compose.onNodeWithText("Oggi").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Contenuto today").assertIsDisplayed()
        assertEquals(Lifecycle.State.CREATED, latestMapState)
        assertTrue(
            "la Mappa non deve mai ricevere ON_START o ON_RESUME durante l'uscita: $mapEvents",
            Lifecycle.Event.ON_START !in mapEvents && Lifecycle.Event.ON_RESUME !in mapEvents,
        )

        // Apertura di una schermata dettaglio sopra Oggi e ritorno: poi ritorno sulla Mappa.
        compose.onNodeWithText("Apri avvisi today").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Schermata avvisi").assertIsDisplayed()
        compose.onNodeWithText("Torna indietro").performClick()
        compose.waitForIdle()

        compose.runOnIdle { themeMode = ThemeMode.DARK }
        compose.onNodeWithText("Mappa").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Contatore map: 1").assertIsDisplayed()
        assertEquals(Lifecycle.State.RESUMED, latestMapState)
    }

    @Test
    fun `AlertsFilterBar con FluidGlassTabs e FluidGlassBadge funziona al 200 percento e in RTL`() {
        var selected by mutableStateOf(AlertFilterTab.ALL)
        var count by mutableIntStateOf(7)

        compose.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 2f),
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.DARK), systemBars = false) {
                    Box(Modifier.width(360.dp)) {
                        AlertsFilterBar(
                            tabs = AlertFilterTab.entries,
                            selected = selected,
                            count = count,
                            onSelect = {
                                selected = it
                                count = if (it == AlertFilterTab.MINE) 2 else 7
                            },
                        )
                    }
                }
            }
        }

        compose.onNodeWithText("Tutti").assertIsDisplayed()
        compose.onNodeWithContentDescription("7 avvisi").assertIsDisplayed()

        compose.onNodeWithText("Tue linee").performClick()
        compose.waitForIdle()
        assertEquals(AlertFilterTab.MINE, selected)
        compose.onNodeWithContentDescription("2 avvisi").assertIsDisplayed()
    }

    @Test
    fun `le colonne tablet D-05 si attivano gia' a 600 dp e tornano a una colonna al 200 percento`() {
        val minCol = 260.dp
        // Telefono 360 dp (contenuto ~328 dp) -> 1 colonna
        assertEquals(1, fluidContentColumns(available = 328.dp, minColumn = minCol, maxColumns = 2))
        // Tablet compatto 600 dp (contenuto ~560 dp) -> 2 colonne (D-05)
        assertEquals(2, fluidContentColumns(available = 560.dp, minColumn = minCol, maxColumns = 2))
        // Tablet 840 dp -> 2 colonne
        assertEquals(2, fluidContentColumns(available = 800.dp, minColumn = minCol, maxColumns = 2))
        // Tablet 840 dp al 200% di fontScale -> torna a 1 colonna leggibile
        assertEquals(1, fluidContentColumns(available = 800.dp, minColumn = minCol * 2f, maxColumns = 2))
    }

    @Test
    fun `la notifica Undo resta in italiano e ripristina al tocco anche su dispositivo inglese`() {
        var undone = false

        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                val host = rememberFluidNotificationHostState()
                val backdrop = rememberGlassBackdrop()
                val scope = rememberCoroutineScope()
                CompositionLocalProvider(LocalFluidNotificationHostState provides host) {
                    Box(Modifier.fillMaxSize()) {
                        FluidButton(
                            text = "Rimuovi fermata",
                            onClick = {
                                scope.launch {
                                    host.show(
                                        FluidNotification.undo(
                                            title = "Fermata rimossa",
                                            message = "Santa Maria Novella",
                                            seconds = 5,
                                            undoLabel = "Annulla",
                                            group = "favorites-undo",
                                            onUndo = { undone = true },
                                        ),
                                    )
                                }
                            },
                        )
                        FluidNotificationHost(
                            state = host,
                            backdrop = backdrop,
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                    }
                }
            }
        }

        compose.onNodeWithText("Rimuovi fermata").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Annulla").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertTrue(undone)
    }
}
