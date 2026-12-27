package dev.antigravity.fluidtransit

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.ThemeMode
import dev.antigravity.fluidengine.map.FluidGeoPoint
import dev.antigravity.fluidengine.map.FluidMapLicenses
import dev.antigravity.fluidengine.map.FluidMapPostcard
import dev.antigravity.fluidengine.map.FluidSketchMapEngine
import dev.antigravity.fluidengine.map.LocalFluidMapEngine
import dev.antigravity.fluidengine.ui.fluid.FluidConfirmationPreset
import dev.antigravity.fluidengine.ui.fluid.FluidEngineLicenses
import dev.antigravity.fluidengine.ui.fluid.FluidFullScreenConfirmation
import dev.antigravity.fluidengine.ui.fluid.FluidGlassModalHost
import dev.antigravity.fluidengine.ui.fluid.FluidSelect
import dev.antigravity.fluidengine.ui.fluid.FluidSelectHost
import dev.antigravity.fluidengine.ui.fluid.FluidSelectOption
import dev.antigravity.fluidengine.ui.fluid.FluidSweepHost
import dev.antigravity.fluidengine.ui.fluid.LocalFluidCanvasIsGlass
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.rememberFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.rememberFluidSelectHostState
import dev.antigravity.fluidengine.ui.fluid.rememberFluidSweepController
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.antigravity.fluidtransit.data.nav.NavPlan
import dev.antigravity.fluidtransit.data.nav.NavigationHolder
import dev.antigravity.fluidtransit.data.nav.TravelMode
import dev.antigravity.fluidtransit.data.notify.TransitNotify
import dev.antigravity.fluidtransit.data.routines.RoutineText
import dev.antigravity.fluidtransit.data.routines.Routines
import dev.antigravity.fluidtransit.data.routines.saveAndSchedule
import dev.antigravity.fluidtransit.data.store.SaveResult
import dev.antigravity.fluidtransit.routing.Raptor
import dev.antigravity.fluidtransit.ui.common.savedOrWarn
import dev.antigravity.fluidtransit.ui.map.AccountSaveOption
import dev.antigravity.fluidtransit.ui.map.BottomGlassPanel
import dev.antigravity.fluidtransit.ui.map.CategoryChipsRow
import dev.antigravity.fluidtransit.ui.map.CategoryFilter
import dev.antigravity.fluidtransit.ui.map.FollowMode
import dev.antigravity.fluidtransit.ui.map.JourneyDetailContent
import dev.antigravity.fluidtransit.ui.map.MapCatalog
import dev.antigravity.fluidtransit.ui.map.MapControlsGroup
import dev.antigravity.fluidtransit.ui.map.MapTimeDialog
import dev.antigravity.fluidtransit.ui.map.PickPointContent
import dev.antigravity.fluidtransit.ui.map.PlacePanelContent
import dev.antigravity.fluidtransit.ui.map.PlaceRef
import dev.antigravity.fluidtransit.ui.map.RoutineForm
import dev.antigravity.fluidtransit.ui.map.SearchGlass
import dev.antigravity.fluidtransit.ui.map.Suggestion
import dev.antigravity.fluidtransit.ui.map.UiJourney
import dev.antigravity.fluidtransit.ui.map.UiLeg
import dev.antigravity.fluidtransit.ui.map.UpdateCapsule
import dev.antigravity.fluidtransit.ui.settings.TransitLicenses
import dev.antigravity.fluidtransit.ui.theme.FluidTransitTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Prove UI Compose su Robolectric della Fase 2:
 * - `:engine-map` (`FluidMapPostcard` + `FluidSketchMapEngine`, `FluidGeoFormat`, `FluidMapLicenses`),
 * - Salto Estetico R35 (`FluidGlassTabs`, `FluidExpandableSearch`, `FluidGlassButtonGroup`,
 *   `FluidTextField` + `FluidInputErrorPill`, `FluidCheckbox`, `FluidSelect`,
 *   `FluidDropletActionButton`, `FluidAlert` con icona, `FluidConfirmationDialog`),
 * - verifica in tema chiaro/scuro, scala caratteri al 200% e layout RTL.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
class Fase2MapAndR35Test {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `CategoryChipsRow con FluidGlassTabs resta fruibile a 320 dp, 200 percento e in RTL`() {
        var selected by mutableStateOf(CategoryFilter.ALL)

        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(base.density, fontScale = 2f),
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.DARK), systemBars = false) {
                    val backdrop = rememberGlassBackdrop()
                    Box(Modifier.width(320.dp)) {
                        CategoryChipsRow(
                            backdrop = backdrop,
                            selected = selected,
                            onSelect = { selected = it },
                        )
                    }
                }
            }
        }

        compose.onNodeWithText("Tutti").assertIsDisplayed()
        compose.onNodeWithText("Urbani").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(CategoryFilter.URBAN, selected)
        compose.onNodeWithText("Extraurbani").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(CategoryFilter.EXTRA, selected)
    }

    @Test
    fun `SearchGlass su FluidExpandableSearch apre, cerca e conferma la cancellazione dei recenti`() {
        var open by mutableStateOf(false)
        var query by mutableStateOf("")
        var cleared = false
        var picked: Suggestion? = null
        val recent = Suggestion("stop", "1a2b", "Santa Maria Novella", "Fermata", 0, 43.77, 11.25)
        val hit = Suggestion("route", "3c4d", "17", "Cascine - Verga", 0xE5484D, 0.0, 0.0)

        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                val backdrop = rememberGlassBackdrop()
                val modalHost = rememberFluidGlassModalHostState()
                CompositionLocalProvider(LocalFluidGlassModalHostState provides modalHost) {
                    Box(Modifier.fillMaxSize()) {
                        SearchGlass(
                            backdrop = backdrop,
                            open = open,
                            query = query,
                            results = if (query.isNotEmpty()) listOf(hit) else emptyList(),
                            saved = emptyList(),
                            recents = listOf(recent),
                            nearby = emptyList(),
                            recentLines = emptyList(),
                            onOpen = { open = true },
                            onClose = {
                                open = false
                                query = ""
                            },
                            onQueryChange = { query = it },
                            onMic = {},
                            onPick = { picked = it },
                            onClearRecents = { cleared = true },
                        )
                        FluidGlassModalHost(state = modalHost, backdrop = backdrop)
                    }
                }
            }
        }

        compose.onNodeWithText("Cerca fermate, linee e luoghi").assertIsDisplayed()
        compose.onNodeWithContentDescription("Parla").assertIsDisplayed()

        // Apriamo la ricerca e proviamo la conferma distruttiva sui recenti.
        compose.runOnIdle { open = true }
        compose.waitForIdle()
        compose.onNodeWithText("Santa Maria Novella").assertIsDisplayed()
        compose.onNodeWithText("Cancella").performClick()
        compose.waitForIdle()
        assertFalse("Cancella non deve svuotare i recenti prima della conferma", cleared)
        compose.onNodeWithText("Cancellare le ricerche recenti?").assertIsDisplayed()
        compose.onNodeWithText("Annulla").assertIsDisplayed()

        // Confermiamo nel FluidConfirmationDialog.
        compose.onNodeWithText("Svuota recenti").performClick()
        compose.waitForIdle()
        assertTrue(cleared)

        // Digitiamo una ricerca e selezioniamo il risultato.
        compose.runOnIdle { query = "17" }
        compose.waitForIdle()
        compose.onNodeWithText("Cascine - Verga").performClick()
        compose.waitForIdle()
        assertEquals("17", picked?.title)
    }

    @Test
    fun `PlacePanel mostra coordinate FluidGeoFormat, errore su nome vuoto e salva con FluidTextField`() {
        var savedLabel: String? = null
        val ref = PlaceRef(name = "Punto scelto", context = "", lat = 43.77310, lon = 11.25560)

        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                val backdrop = rememberGlassBackdrop()
                Column(Modifier.fillMaxWidth()) {
                    PlacePanelContent(
                        ref = ref,
                        backdrop = backdrop,
                        onDismiss = {},
                        onGo = {},
                        onSave = {
                            savedLabel = it
                            true
                        },
                    )
                }
            }
        }

        // Coordinate formattate in italiano tramite FluidGeoFormat.
        compose.onNodeWithText("43,77310° N, 11,25560° E").assertIsDisplayed()

        // Apriamo il modulo Salva e proviamo a salvare con nome vuoto -> FluidInputErrorPill.
        compose.onNodeWithText("Salva").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Salva").performClick()
        compose.waitForIdle()
        assertEquals(null, savedLabel)
        compose.onNodeWithText("Scrivi un nome per questo posto").assertIsDisplayed()

        // Inseriamo un nome valido e salviamo.
        compose.onNodeWithText("Oppure un nome tuo…").performTextInput("Palestra")
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Salva").performClick()
        compose.waitForIdle()
        assertEquals("Palestra", savedLabel)
    }

    @Test
    fun `Salva qui apre subito il nome, e l'interruttore dell'account sta sopra`() {
        var acceso by mutableStateOf(false)
        val salvati = mutableListOf<Pair<String, Boolean>>()
        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                val backdrop = rememberGlassBackdrop()
                Column(Modifier.fillMaxWidth()) {
                    PlacePanelContent(
                        ref = PlaceRef("Punto sulla mappa", "", 43.77310, 11.25560),
                        backdrop = backdrop,
                        onDismiss = {},
                        onGo = {},
                        startSaving = true,
                        accountSave = AccountSaveOption(acceso, "Pampa Store ti chiede il permesso") { acceso = it },
                        onSave = {
                            salvati += it to acceso
                            true
                        },
                    )
                }
            }
        }
        compose.onNodeWithText("Portami qui").assertDoesNotExist()
        val interruttore = compose.onNodeWithContentDescription("Anche nell'Account Pampa", substring = true)
        interruttore.assertIsOff()
        val nomi = compose.onNodeWithText("Casa").fetchSemanticsNode().boundsInRoot
        assertTrue(interruttore.fetchSemanticsNode().boundsInRoot.bottom <= nomi.top)
        interruttore.performClick()
        interruttore.assertIsOn()
        compose.onNodeWithText("Casa").performClick()
        compose.waitForIdle()
        assertEquals(listOf("Casa" to true), salvati)
        // Salvato, il modulo si chiude.
        compose.onNodeWithText("Portami qui").assertIsDisplayed()
    }

    @Test
    fun `col testo grande su una finestra bassa il modulo scorre fino a Salva`() {
        // Visto disegnandolo: al campo del nome non restava un pixel e l'app si chiudeva
        // (FluidTextField chiede un'altezza minima piu' grande della massima).
        val salvati = mutableListOf<String>()
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 2f)) {
                FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                    val backdrop = rememberGlassBackdrop()
                    Column(Modifier.fillMaxWidth().height(230.dp)) {
                        PlacePanelContent(
                            ref = PlaceRef("Punto sulla mappa", "", 43.77310, 11.25560),
                            backdrop = backdrop,
                            onDismiss = {},
                            onGo = {},
                            startSaving = true,
                            accountSave = AccountSaveOption(false, "Pampa Store ti chiede il permesso") {},
                            onSave = {
                                salvati += it
                                true
                            },
                        )
                    }
                }
            }
        }
        compose.onNodeWithText("Oppure un nome tuo…").performScrollTo().performTextInput("Cancello")
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Salva").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf("Cancello"), salvati)
    }

    @Test
    fun `da lontano un punto non si salva, e il pannello dice perche'`() {
        var vicino by mutableStateOf(false)
        var salvato = 0
        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                PickPointContent(closeEnough = vicino, onSaveHere = { salvato++ }, onDismiss = {})
            }
        }
        compose.onNodeWithText("Avvicina la mappa fino alle strade").assertIsDisplayed()
        compose.onNodeWithText("Salva qui").performClick()
        assertEquals(0, salvato)
        compose.onNodeWithText("Dove sono").assertDoesNotExist()
        compose.runOnIdle { vicino = true }
        compose.onNodeWithText("Salva qui").performClick()
        compose.runOnIdle { assertEquals(1, salvato) }
    }

    private fun viaggio(legs: List<UiLeg> = emptyList(), corsa: String = "17") = UiJourney(
        depTime = "07:45",
        arrTime = "08:13",
        durationLabel = "28 min",
        transfers = 0,
        walkMin = 4,
        walkOnly = false,
        hasLive = true,
        pills = listOf("17" to 0xE5484D),
        legs = legs,
        raw = Raptor.Journey(legs = emptyList(), transfers = 0, walkSeconds = 240),
        routineKey = corsa,
    )

    @Test
    fun `la bozza fuori schermo torna dopo la rotazione solo per lo stesso viaggio`() {
        val restore = StateRestorationTester(compose)
        val legs = List(30) { UiLeg.Walk(1, "Tappa $it", "07:45") }
        var corsa by mutableStateOf("prima")
        var saved: Triple<Set<Int>, String, Int>? = null
        restore.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                Column(Modifier.fillMaxSize()) {
                    JourneyDetailContent(
                        j = viaggio(legs, corsa),
                        toName = "Scuola",
                        onDismiss = {},
                        backdrop = rememberGlassBackdrop(),
                        onCreateRoutine = { days, anchor, minutes ->
                            saved = Triple(days, anchor, minutes)
                            null
                        },
                    )
                }
            }
        }
        fun scorri(index: Int) = compose.onNode(hasScrollToIndexAction()).performScrollToIndex(index)
        scorri(legs.size)
        compose.onNodeWithText("Fanne una routine").performClick()
        scorri(legs.size)
        compose.onNodeWithContentDescription("venerdì").performClick()
        compose.onNodeWithText("Parti alle 07:45").performClick()
        scorri(0)
        compose.onNodeWithContentDescription("Crea la routine").assertDoesNotExist()
        restore.emulateSavedInstanceStateRestore()
        scorri(legs.size)
        compose.onNodeWithContentDescription("Crea la routine").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(Triple(setOf(1, 2, 3, 4), "depart", 465), saved)

        // Stessi orari e stessa destinazione, ma un'altra corsa.
        compose.runOnIdle { corsa = "seconda" }
        scorri(legs.size)
        compose.onNodeWithText("Fanne una routine").assertIsDisplayed()
    }

    @Test
    fun `una scrittura fallita non conferma non arma la sveglia e lascia il modulo compilato`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.filesDir, "routines.json")
        // Il file puo' nascere, ma la scrittura di Durable accanto e' impossibile.
        assertTrue(File(file.path + ".part").mkdir())
        val store = Routines(file)
        val prefs = context.getSharedPreferences("routine_alarms", Context.MODE_PRIVATE)
        val id = 742L
        var confirmed = false
        val attempts = mutableListOf<Triple<Set<Int>, String, Int>>()
        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                val scope = rememberCoroutineScope()
                Column(Modifier.fillMaxWidth()) {
                    RoutineForm(viaggio(), rememberGlassBackdrop(), onCreateRoutine = { days, anchor, minutes ->
                        attempts += Triple(days, anchor, minutes)
                        val r = Routines.Routine(id, "Casa", 43.7, 11.2, 43.8, 11.3, "Casa", days, anchor, minutes, true)
                        val saved = store.saveAndSchedule(context, r).savedOrWarn(scope, null) { confirmed = true }
                        if (saved) id else null
                    })
                }
            }
        }
        compose.onNodeWithText("Fanne una routine").performClick()
        compose.onNodeWithContentDescription("lunedì").performClick()
        compose.onNodeWithText("Parti alle 07:45").performClick()
        compose.onNodeWithContentDescription("Crea la routine").performClick()
        compose.waitForIdle()
        assertFalse(confirmed)
        assertFalse(prefs.contains(id.toString()))
        assertFalse(file.exists())
        compose.onNodeWithText("Routine creata", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Crea la routine").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(List(2) { Triple(setOf(2, 3, 4, 5), "depart", 465) }, attempts)
        assertTrue(confirmed)
        assertTrue(prefs.contains(id.toString()))
    }

    @Test
    fun `la conferma resta se non si legge e sparisce quando Oggi elimina la routine`() {
        val restore = StateRestorationTester(compose)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = Routines(context)
        val file = File(context.filesDir, "routines.json")
        val backup = File(context.filesDir, "temporaneo.json")
        val attempts = mutableListOf<Triple<Set<Int>, String, Int>>()
        restore.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                Column(Modifier.fillMaxWidth()) {
                    RoutineForm(viaggio(), rememberGlassBackdrop(), onCreateRoutine = { days, anchor, minutes ->
                        attempts += Triple(days, anchor, minutes)
                        val r = Routines.Routine(1, "Casa", 43.7, 11.2, 43.8, 11.3, "Casa", days, anchor, minutes, true)
                        if (store.add(r) == SaveResult.SAVED) r.id else null
                    })
                }
            }
        }
        compose.onNodeWithText("Fanne una routine").performClick()
        compose.onNodeWithContentDescription("lunedì").performClick()
        compose.onNodeWithText("Parti alle 07:45").performClick()
        compose.onNodeWithContentDescription("Crea la routine").performClick()
        compose.onNodeWithText("Routine creata", substring = true).assertIsDisplayed()

        // La lettura al ripristino fallisce, ma il file non e' stato cancellato.
        assertTrue(file.renameTo(backup))
        assertTrue(file.mkdir())
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Routine creata", substring = true).assertIsDisplayed()
        assertTrue(file.delete())
        assertTrue(backup.renameTo(file))

        compose.runOnIdle { assertEquals(SaveResult.SAVED, store.remove(1)) }
        compose.onNodeWithText("Routine creata", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Fanne una routine").performClick()
        compose.onNodeWithContentDescription("Crea la routine").performClick()
        compose.waitForIdle()
        assertEquals(Triple(setOf(2, 3, 4, 5), "depart", 465), attempts.first())
        assertEquals(Triple(setOf(1, 2, 3, 4, 5), "arrive", 495), attempts.last())
    }

    @Test
    fun `la routine non promette l'avviso se e' spento solo il suo canale`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val nm = context.getSystemService(NotificationManager::class.java)
        val channel = TransitNotify.ChannelRoutine
        nm.deleteNotificationChannel(channel.id)
        nm.createNotificationChannel(NotificationChannel(channel.id, channel.name, NotificationManager.IMPORTANCE_NONE))
        assertTrue(nm.areNotificationsEnabled())
        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                Column(Modifier.fillMaxWidth()) {
                    RoutineForm(viaggio(), rememberGlassBackdrop(), onCreateRoutine = { days, anchor, minutes ->
                        val r = Routines.Routine(1, "Casa", 43.7, 11.2, 43.8, 11.3, "Casa", days, anchor, minutes, true)
                        if (Routines(context).add(r) == SaveResult.SAVED) r.id else null
                    })
                }
            }
        }
        compose.onNodeWithText("Fanne una routine").performClick()
        compose.onNodeWithContentDescription("Crea la routine").performClick()
        compose.onNodeWithText(RoutineText.created(false)).assertIsDisplayed()
        compose.onNodeWithText(RoutineText.created(true)).assertDoesNotExist()
    }

    @Test
    fun `RoutineForm con FluidCheckbox, FluidGlassTabs e FluidInputErrorPill blocca i giorni vuoti`() {
        var createdDays: Set<Int>? = null
        var createdAnchor: String? = null
        var createdMinutes: Int? = null
        val journey = viaggio()

        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.DARK), systemBars = false) {
                val backdrop = rememberGlassBackdrop()
                Column(Modifier.fillMaxWidth()) {
                    RoutineForm(
                        j = journey,
                        backdrop = backdrop,
                        onCreateRoutine = { days, anchor, minutes ->
                            createdDays = days
                            createdAnchor = anchor
                            createdMinutes = minutes
                            null
                        },
                    )
                }
            }
        }

        compose.onNodeWithText("Fanne una routine").performClick()
        compose.waitForIdle()

        // Deselezioniamo i 5 giorni feriali predefiniti -> appare FluidInputErrorPill.
        for (day in listOf("lunedì", "martedì", "mercoledì", "giovedì", "venerdì")) {
            compose.onNodeWithContentDescription(day).performClick()
        }
        compose.waitForIdle()
        compose.onNodeWithText("Scegli almeno un giorno: la routine vale nei giorni accesi.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Crea la routine").performClick()
        compose.waitForIdle()
        assertEquals(null, createdDays)

        // Riattiviamo lunedi' e creiamo la routine (08:13 arrotondato ai 5 min -> 08:15 = 495).
        compose.onNodeWithContentDescription("lunedì").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Crea la routine").performClick()
        compose.waitForIdle()
        assertEquals(setOf(1), createdDays)
        assertEquals("arrive", createdAnchor)
        assertEquals(495, createdMinutes)
    }

    @Test
    fun `MapControlsGroup e UpdateCapsule rispondono correttamente ai tocchi`() {
        var modeToggled = false
        var locTapped = false
        var installTapped = false

        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                val backdrop = rememberGlassBackdrop()
                Column(Modifier.fillMaxWidth()) {
                    MapControlsGroup(
                        backdrop = backdrop,
                        mode = MapCatalog.MapMode.STREETS,
                        follow = FollowMode.FREE,
                        iconRotation = { 0f },
                        onToggleMode = { modeToggled = true },
                        onLocationClick = { locTapped = true },
                    )
                    UpdateCapsule(
                        backdrop = backdrop,
                        version = "1.5.0",
                        onInstall = { installTapped = true },
                        onDismiss = {},
                    )
                }
            }
        }

        compose.onNodeWithContentDescription("Passa alla vista ibrida").performClick()
        compose.onNodeWithContentDescription("Centrati sulla mia posizione").performClick()
        assertTrue(modeToggled)
        assertTrue(locTapped)

        compose.onNodeWithText("Aggiornamento disponibile: 1.5.0").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Installa").performClick()
        assertTrue(installTapped)
    }

    @Test
    fun `MapTimeDialog usa FluidAlert con icona e FluidGlassTabs`() {
        var nowPicked = false

        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.DARK), systemBars = false) {
                val backdrop = rememberGlassBackdrop()
                val modalHost = rememberFluidGlassModalHostState()
                CompositionLocalProvider(LocalFluidGlassModalHostState provides modalHost) {
                    Box(Modifier.fillMaxSize()) {
                        MapTimeDialog(
                            visible = true,
                            journeyTimeMode = "depart",
                            journeyTimeEpoch = 0L,
                            onNow = { nowPicked = true },
                            onChoose = { _, _ -> },
                            onDismiss = {},
                        )
                        FluidGlassModalHost(state = modalHost, backdrop = backdrop)
                    }
                }
            }
        }

        compose.onNodeWithText("Quando?").assertIsDisplayed()
        compose.onNodeWithText("Parti alle").assertIsDisplayed()
        compose.onNodeWithText("Arriva entro").assertIsDisplayed()
        compose.onNodeWithText("Adesso").performClick()
        compose.waitForIdle()
        assertTrue(nowPicked)
    }

    @Test
    fun `il giorno sotto le schede e' quello confermato da Fatto`() {
        val wednesday = java.time.Instant.parse("2026-12-23T12:00:00Z").toEpochMilli()
        val friday = java.time.Instant.parse("2026-12-25T07:30:00Z").epochSecond
        var chosen: Pair<String, Long>? = null
        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                val host = rememberFluidGlassModalHostState()
                CompositionLocalProvider(LocalFluidGlassModalHostState provides host) {
                    Box(Modifier.fillMaxSize()) {
                        MapTimeDialog(
                            visible = true, journeyTimeMode = "arrive", journeyTimeEpoch = friday,
                            onNow = {}, onChoose = { mode, epoch -> chosen = mode to epoch },
                            onDismiss = {}, nowMillis = { wednesday },
                        )
                        FluidGlassModalHost(state = host, backdrop = rememberGlassBackdrop())
                    }
                }
            }
        }
        compose.onNodeWithText("25 dicembre").assertIsDisplayed()
        compose.onNodeWithText("Fatto").performClick()
        compose.waitForIdle()
        assertEquals("arrive" to friday, chosen)
    }

    @Test
    fun `FluidMapPostcard con FluidSketchMapEngine e FluidMapLicenses funzionano senza duplicati`() {
        var clicked = false
        val allLicenses = TransitLicenses + FluidMapLicenses + FluidEngineLicenses
        val names = allLicenses.map { it.name }
        assertEquals("nessuna licenza duplicata fra TransitLicenses, FluidMapLicenses e FluidEngineLicenses", names.distinct(), names)
        assertTrue(names.any { it.contains("MapLibre", ignoreCase = true) })
        assertTrue(names.any { it.contains("OpenStreetMap", ignoreCase = true) })

        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(
                LocalFluidMapEngine provides FluidSketchMapEngine(),
                LocalDensity provides Density(base.density, fontScale = 2f),
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                    FluidMapPostcard(
                        point = FluidGeoPoint(43.77310, 11.25560),
                        title = "Casa",
                        modifier = Modifier
                            .width(300.dp)
                            .height(108.dp),
                        onClick = { clicked = true },
                    )
                }
            }
        }

        compose.onNodeWithContentDescription("Mappa di Casa").assertIsDisplayed()
        compose.onNodeWithContentDescription("Mappa di Casa").performClick()
        assertTrue(clicked)
    }

    @Test
    fun `FluidSelect per Modo viaggio apre le opzioni e seleziona nel FluidSelectHost`() {
        var selected by mutableStateOf(TravelMode.BILANCIATO)

        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                val selectHost = rememberFluidSelectHostState()
                FluidSelectHost(state = selectHost, modifier = Modifier.fillMaxSize()) {
                    val options = remember {
                        TravelMode.entries.map { m ->
                            FluidSelectOption(value = m, label = m.label)
                        }
                    }
                    FluidSelect(
                        options = options,
                        selected = selected,
                        onSelect = { selected = it },
                        label = "Modo viaggio",
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        compose.onNodeWithText("Bilanciato").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Preciso").performClick()
        compose.waitForIdle()
        assertEquals(TravelMode.PRECISO, selected)
    }

    @Test
    fun `BottomGlassPanel espone LocalFluidCanvasIsGlass true per evitare vetro su vetro`() {
        var sawGlassCanvas = false

        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                val backdrop = rememberGlassBackdrop()
                BottomGlassPanel(
                    backdrop = backdrop,
                    onDragDismiss = {},
                ) {
                    sawGlassCanvas = LocalFluidCanvasIsGlass.current
                }
            }
        }

        compose.waitForIdle()
        assertTrue("BottomGlassPanel deve segnalare LocalFluidCanvasIsGlass = true ai figli", sawGlassCanvas)
    }

    @Test
    fun `SearchGlass a 320 dp e 200 percento con assistente mantiene sia Chiedi sia Chiudi e blocca IME mentre cerca`() {
        var open by mutableStateOf(true)
        var query by mutableStateOf("quando passa il 17")
        var searching by mutableStateOf(true)
        var asked = false
        var closed = false
        var picked: Suggestion? = null
        val staleResult = Suggestion("route", "r17", "17", "Cascine - Verga", 0xE5484D, 0.0, 0.0)

        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(base.density, fontScale = 2f),
            ) {
                FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.DARK), systemBars = false) {
                    val backdrop = rememberGlassBackdrop()
                    Box(Modifier.width(320.dp)) {
                        SearchGlass(
                            backdrop = backdrop,
                            open = open,
                            query = query,
                            results = listOf(staleResult),
                            searching = searching,
                            saved = emptyList(),
                            recents = emptyList(),
                            nearby = emptyList(),
                            recentLines = emptyList(),
                            onOpen = { open = true },
                            onClose = {
                                closed = true
                                open = false
                            },
                            onQueryChange = { query = it },
                            onMic = {},
                            onPick = { picked = it },
                            onAsk = { asked = true },
                        )
                    }
                }
            }
        }

        // Con FlowRow nella fascia chips entrambi i pulsanti restano visibili e
        // toccabili anche su 320 dp al 200% di scala del carattere.
        compose.onNodeWithText("Chiedi ad Aria").assertIsDisplayed().performClick()
        assertTrue("Chiedi ad Aria deve rispondere al tocco", asked)
        compose.onNodeWithText("Chiudi").assertIsDisplayed()

        // Mentre `searching == true`, l'azione IME Cerca non deve aprire il risultato stantio.
        compose.onNodeWithText("quando passa il 17").performImeAction()
        compose.waitForIdle()
        assertEquals("IME Cerca non deve scegliere un risultato vecchio durante la ricerca", null, picked)

        // Quando i risultati sono pronti, IME Cerca apre il primo risultato.
        compose.runOnIdle { searching = false }
        compose.waitForIdle()
        compose.onNodeWithText("quando passa il 17").performImeAction()
        compose.waitForIdle()
        assertEquals("17", picked?.title)

        // Chiudi e' ancora raggiungibile e chiude davvero la ricerca.
        compose.onNodeWithText("Chiudi").performClick()
        compose.waitForIdle()
        assertTrue(closed)
        assertFalse(open)
    }

    @Test
    fun `NavigationHolder consuma la conferma di arrivo una sola volta per sessione anche dopo rotazione`() {
        val holder = NavigationHolder()
        val planA = NavPlan(kind = "journey", destName = "Santa Maria Novella", legs = emptyList())
        val planB = NavPlan(kind = "journey", destName = "Campo di Marte", legs = emptyList())

        holder.publishPlan(planA)
        assertTrue("Il primo arrivo sul piano A deve mostrare la conferma", holder.consumeArrivalConfirmation())
        assertFalse("Alla ricreazione (rotazione) la conferma non deve ripetersi", holder.consumeArrivalConfirmation())
        // Stesso riferimento di piano: non deve resettare il consumo.
        holder.publishPlan(planA)
        assertFalse(holder.consumeArrivalConfirmation())

        // Nuovo viaggio: il flag si riazzera e la conferma potra' scattare al nuovo arrivo.
        holder.publishPlan(planB)
        assertTrue("Un nuovo piano deve riabilitare la conferma di arrivo", holder.consumeArrivalConfirmation())
    }

    @Test
    fun `FluidTransitApp pinItalianLocale fissa Locale predefinita a it anche da telefono inglese`() {
        val previous = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.US)
            assertEquals("en", java.util.Locale.getDefault().language)
            FluidTransitApp.pinItalianLocale()
            assertEquals("it", java.util.Locale.getDefault().language)
        } finally {
            java.util.Locale.setDefault(previous)
        }
    }

    @Test
    fun `FluidFullScreenConfirmation mostra titolo e sottotitolo nel FluidSweepHost`() {
        var visible by mutableStateOf(true)
        compose.mainClock.autoAdvance = false

        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.DARK), systemBars = false) {
                val backdrop = rememberGlassBackdrop()
                val sweep = rememberFluidSweepController()
                FluidSweepHost(controller = sweep, modifier = Modifier.fillMaxSize()) {
                    FluidFullScreenConfirmation(
                        visible = visible,
                        title = "Routine creata",
                        subtitle = "Verso Stazione SMN",
                        preset = FluidConfirmationPreset.Success,
                        onDismiss = { visible = false },
                        sweepController = sweep,
                        backdrop = backdrop,
                    )
                }
            }
        }

        // Fermiamo il clock durante la finestra visibile (prima dell'auto-dismiss)
        // per verificare titolo e sottotitolo, poi lasciamo chiudere da sola.
        compose.mainClock.advanceTimeBy(350L)
        compose.waitForIdle()
        compose.onNodeWithText("Routine creata").assertIsDisplayed()
        compose.onNodeWithText("Verso Stazione SMN").assertIsDisplayed()

        compose.mainClock.advanceTimeBy(5_000L)
        compose.waitForIdle()
        assertFalse("La conferma deve auto-chiudersi alla fine dell'animazione", visible)
    }
}
