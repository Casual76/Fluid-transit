package dev.antigravity.fluidtransit

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import dev.antigravity.fluidengine.account.AccountProfile
import dev.antigravity.fluidengine.account.AccountProtocol
import dev.antigravity.fluidengine.account.AccountState
import dev.antigravity.fluidengine.account.AppKeyResult
import dev.antigravity.fluidengine.account.BackupInfo
import dev.antigravity.fluidengine.account.KeyPurpose
import dev.antigravity.fluidengine.account.PampaAppIcons
import dev.antigravity.fluidengine.account.PlacesAccess
import dev.antigravity.fluidengine.account.PlacesResult
import dev.antigravity.fluidengine.account.TokenResult
import dev.antigravity.fluidengine.account.ui.PampaAccountAction
import dev.antigravity.fluidengine.diagnostics.FluidDiagnostics
import dev.antigravity.fluidengine.diagnostics.FluidDiagnosticsConfig
import dev.antigravity.fluidengine.diagnostics.FluidDiagnosticsConsent
import dev.antigravity.fluidengine.diagnostics.FluidDiagnosticsConsentPrompt
import dev.antigravity.fluidengine.diagnostics.FluidDiagnosticsDataPage
import dev.antigravity.fluidengine.diagnostics.FluidDiagnosticsLabels
import dev.antigravity.fluidengine.diagnostics.FluidDiagnosticsPage
import dev.antigravity.fluidengine.diagnostics.FluidDiagnosticsSettingsGroup
import dev.antigravity.fluidengine.diagnostics.FluidDiagnosticsTags
import dev.antigravity.fluidengine.diagnostics.FluidReportSections
import dev.antigravity.fluidengine.diagnostics.testing.FluidDiagnosticsTesting
import dev.antigravity.fluidengine.feedback.FluidFeedbackConfig
import dev.antigravity.fluidengine.feedback.FluidFeedbackDraft
import dev.antigravity.fluidengine.feedback.FluidFeedbackFile
import dev.antigravity.fluidengine.feedback.FluidFeedbackGitHub
import dev.antigravity.fluidengine.feedback.FluidFeedbackHost
import dev.antigravity.fluidengine.feedback.FluidFeedbackInfo
import dev.antigravity.fluidengine.feedback.FluidFeedbackLabels
import dev.antigravity.fluidengine.feedback.FluidFeedbackModules
import dev.antigravity.fluidengine.feedback.FluidFeedbackRow
import dev.antigravity.fluidengine.feedback.FluidFeedbackTags
import dev.antigravity.fluidengine.feedback.rememberFluidFeedbackState
import dev.antigravity.fluidengine.foundation.EngineAppearanceItem
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.FluidLanguage
import dev.antigravity.fluidengine.foundation.SyncState
import dev.antigravity.fluidengine.foundation.SyncStatus
import dev.antigravity.fluidengine.foundation.ThemeMode
import dev.antigravity.fluidengine.storage.EngineAppearanceLayer
import dev.antigravity.fluidengine.storage.EngineSettingsStore
import dev.antigravity.fluidengine.storage.EngineSharedAppearance
import dev.antigravity.fluidengine.sync.FluidSync
import dev.antigravity.fluidengine.sync.MemorySyncRelay
import dev.antigravity.fluidengine.sync.SqliteSyncStore
import dev.antigravity.fluidengine.ui.fluid.FluidGlassModalHost
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.rememberFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.antigravity.fluidengine.ui.fluid.share.FluidShareLabels
import dev.antigravity.fluidengine.ui.page.FluidTabPages
import dev.antigravity.fluidengine.ui.theme.FluidListGroup
import dev.antigravity.fluidtransit.data.account.TransitAccountGateway
import dev.antigravity.fluidtransit.data.bundle.BundleManager
import dev.antigravity.fluidtransit.data.favorites.Favorites
import dev.antigravity.fluidtransit.data.nav.NavPlan
import dev.antigravity.fluidtransit.data.nav.NavState
import dev.antigravity.fluidtransit.data.places.SavedPlaces
import dev.antigravity.fluidtransit.data.routines.Routines
import dev.antigravity.fluidtransit.data.sync.PampaAppSyncSealer
import dev.antigravity.fluidtransit.data.sync.TransitSyncCoordinator
import dev.antigravity.fluidtransit.ui.RouteFavorites
import dev.antigravity.fluidtransit.ui.RouteMap
import dev.antigravity.fluidtransit.ui.RouteNotifications
import dev.antigravity.fluidtransit.ui.RouteToday
import dev.antigravity.fluidtransit.ui.assistant.buildTransitAriaPage
import dev.antigravity.fluidtransit.ui.diagnosticsPageFor
import dev.antigravity.fluidtransit.ui.map.Panel
import dev.antigravity.fluidtransit.ui.map.PanelSaver
import dev.antigravity.fluidtransit.ui.map.PlaceRef
import dev.antigravity.fluidtransit.ui.settings.AccountSyncSection
import dev.antigravity.fluidtransit.ui.theme.FluidTransitTheme
import dev.antigravity.fluidtransit.ui.welcome.WelcomeScreenContent
import java.io.Closeable
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Prove Robolectric + Compose UI della Fase 6 (D-03, D-04 e regressioni dei rilievi):
 * - 4 alias icone adattive nel manifest (`default`, `tinted`, `dark`, `clear`) con sola `default` accesa;
 * - tema condiviso Pampa Store + eccezione locale per-app F8.78 (`updateFromApp` / `followShared`);
 * - `AccountSyncSection` con sincronizzazione, backup cifrato (creazione + conferma ripristino) e
 *   permessi luoghi a 200%, RTL, chiaro e scuro;
 * - `SqliteSyncStore` reale su disco + `onWiped` a processo freddo che rimuove `fluid_sync.db` e artefatti;
 * - privacy dei luoghi condivisi dopo revoca in «Cosa vede Aria» (`PlaceRef.isPersonal` + `PanelSaver`);
 * - attribuzione JankStats `Mappa -> Oggi -> Mappa` su `FluidTabPages` + `WelcomeScreen("benvenuto")`;
 * - `FluidFeedbackHost` + `FluidFeedbackRow` + sezione `"transit"` nello ZIP (moduli ink & diagnostics presenti);
 * - `FluidDiagnostics` consenso opt-in, coda crash/fotogrammi, pagina dati e cancellazione.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class Fase6AccountFeedbackDiagnosticsUiTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `manifest espone esattamente i 4 activity-alias d icona F10_8 con solo default acceso`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val icons = PampaAppIcons.of(context)
        assertTrue("PampaAppIcons deve trovare gli alias nel manifest", icons.hasAliases)
        assertEquals("default", icons.currentIconSet())

        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA or PackageManager.MATCH_DISABLED_COMPONENTS,
        )
        val iconAliases = info.activities.orEmpty().filter {
            it.targetActivity != null && it.metaData?.getString(AccountProtocol.META_ICON_SET) != null
        }
        val sets = iconAliases.mapNotNull { it.metaData?.getString(AccountProtocol.META_ICON_SET) }.toSet()
        assertEquals(setOf("default", "tinted", "dark", "clear"), sets)
        val enabledInManifest = iconAliases.filter { it.enabled }.map { it.metaData.getString(AccountProtocol.META_ICON_SET) }
        assertEquals(listOf("default"), enabledInManifest)
    }

    @Test
    fun `tema condiviso Pampa Store e override locale F8_78 funzionano su EngineSettingsStore`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sharedLayer = MutableStateFlow<EngineAppearanceLayer?>(
            EngineAppearanceLayer(
                themeMode = ThemeMode.DARK,
                glassPreference = 0.25f,
                followShared = true,
            ),
        )
        val fakeShared = object : EngineSharedAppearance {
            override fun layer(context: Context): Flow<EngineAppearanceLayer?> = sharedLayer
            override suspend fun setException(context: Context, followShared: Boolean, exception: EngineAppearanceLayer?) = Unit
        }
        val store = EngineSettingsStore(context, shared = fakeShared)
        store.followShared()

        val fromStore = store.settings.first()
        assertEquals(ThemeMode.DARK, fromStore.themeMode)
        assertEquals(0.25f, fromStore.glassPreference)
        val originShared = store.appearanceOrigin.first()
        assertNotNull(originShared)
        assertFalse(originShared!!.hasLocal)
        assertTrue(EngineAppearanceItem.Theme in originShared.shared)

        store.updateFromApp(fromStore, fromStore.copy(themeMode = ThemeMode.LIGHT))
        val overridden = store.settings.first { it.themeMode == ThemeMode.LIGHT }
        assertEquals(ThemeMode.LIGHT, overridden.themeMode)
        assertEquals(0.25f, overridden.glassPreference)
        val originLocal = store.appearanceOrigin.first { it?.hasLocal == true }!!
        assertTrue(EngineAppearanceItem.Theme in originLocal.local)
        assertFalse(EngineAppearanceItem.Glass in originLocal.local)

        store.followShared()
        val backToStore = store.settings.first { it.themeMode == ThemeMode.DARK }
        assertEquals(ThemeMode.DARK, backToStore.themeMode)
        assertFalse(store.appearanceOrigin.first { it?.hasLocal == false }!!.hasLocal)
    }

    @Test
    fun `AccountSyncSection rende sync backup e luoghi a 200 percento RTL scuro con conferma ripristino`() {
        var clickedAccountAction: PampaAccountAction? = null
        var syncClicked = false
        var placesRequested = false
        var backupClicked = false
        var restoreClicked = false

        compose.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 2.0f),
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.DARK)) {
                    val modalHost = rememberFluidGlassModalHostState()
                    val backdrop = rememberGlassBackdrop()
                    CompositionLocalProvider(LocalFluidGlassModalHostState provides modalHost) {
                        Box(Modifier.fillMaxSize()) {
                            AccountSyncSection(
                                accountState = AccountState.SignedIn(
                                    AccountProfile("acc_1", "Alessio", "AL", recovery = true),
                                ),
                                syncStatus = SyncStatus(state = SyncState.IDLE, pending = 2),
                                placesAccess = PlacesAccess.NOT_ASKED,
                                sharedPlacesCount = 0,
                                onAccountAction = { clickedAccountAction = it },
                                onSyncNow = { syncClicked = true },
                                onRequestPlaces = { placesRequested = true },
                                onOpenStorePlaces = {},
                                latestBackup = BackupInfo(n = 3L, createdAt = 1_750_000_000_000L, size = 4096L, epoch = 1),
                                onBackupNow = { backupClicked = true },
                                onRestoreLatest = { restoreClicked = true },
                                modifier = Modifier.verticalScroll(rememberScrollState()),
                            )
                            FluidGlassModalHost(state = modalHost, backdrop = backdrop)
                        }
                    }
                }
            }
        }

        compose.onNodeWithText("Account e sincronizzazione", ignoreCase = true).assertIsDisplayed()
        compose.onNodeWithText("Alessio").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(PampaAccountAction.OPEN_ACCOUNT, clickedAccountAction)

        compose.onNodeWithText("Sincronizzazione cifrata").performScrollTo().assertIsDisplayed().performClick()
        assertTrue(syncClicked)
        compose.onNodeWithText("2 modifiche in attesa di invio").performScrollTo().assertIsDisplayed()

        // Riga backup cifrato: apre dialog con Crea e Ripristina + seconda conferma esplicita
        compose.onNodeWithText("Backup cifrato").performScrollTo().assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Crea backup ora").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertTrue(backupClicked)

        compose.onNodeWithText("Backup cifrato").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Ripristina ultimo backup").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Ripristinare l'ultimo backup?").assertIsDisplayed()
        compose.onNodeWithText("Ripristina").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertTrue(restoreClicked)

        compose.onNodeWithText("Luoghi dell'Account Pampa").performScrollTo().assertIsDisplayed().performClick()
        assertTrue(placesRequested)
    }

    @Test
    fun `AccountSyncSection senza Store nasconde sync backup e luoghi e rispetta DENIED`() {
        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT)) {
                AccountSyncSection(
                    accountState = AccountState.NoStore,
                    syncStatus = null,
                    placesAccess = PlacesAccess.DENIED,
                    sharedPlacesCount = 0,
                    onAccountAction = {},
                    onSyncNow = {},
                    onRequestPlaces = {},
                    onOpenStorePlaces = {},
                )
            }
        }

        compose.onNodeWithText("Account Pampa").assertIsDisplayed()
        compose.onNodeWithText("L'Account Pampa si usa con Pampa Store").assertIsDisplayed()
        compose.onNodeWithText("Sincronizzazione cifrata").assertDoesNotExist()
        compose.onNodeWithText("Backup cifrato").assertDoesNotExist()
        compose.onNodeWithText("Luoghi dell'Account Pampa").assertDoesNotExist()
    }

    @Test
    fun `SqliteSyncStore reale persiste su disco e onWiped a processo freddo elimina fluid_sync db`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val noBackup = context.noBackupFilesDir
        TransitSyncCoordinator.deleteSyncDiskFiles(noBackup)
        val key = ByteArray(32) { (it + 11).toByte() }
        val profile = AccountProfile("acc_sqlite", "Alessio", "AL", recovery = true)
        val relay = MemorySyncRelay()

        val gw = object : TransitAccountGateway {
            override val packageName: String = context.packageName
            override val state = MutableStateFlow<AccountState>(AccountState.SignedIn(profile))
            val wipeHandlers = mutableListOf<suspend () -> Unit>()
            override suspend fun refresh(): AccountState = state.value
            override suspend fun token(audience: String, scopes: Set<String>): TokenResult = TokenResult.Ok("tok", Long.MAX_VALUE)
            override suspend fun appKey(purpose: KeyPurpose): AppKeyResult = AppKeyResult.Ok(1, mapOf(1 to key))
            override fun places(): Flow<PlacesResult> = MutableStateFlow(PlacesResult.NoStore)
            override suspend fun placesAccess(): PlacesAccess = PlacesAccess.NO_STORE
            override fun placesRequestIntent(write: Boolean): Intent? = null
            override fun storeIntent(section: String): Intent? = null
            override fun onWiped(handler: suspend () -> Unit) {
                wipeHandlers += handler
            }
        }

        val favFile = File(context.cacheDir, "sqlite-fav.json").apply { delete() }
        val plcFile = File(context.cacheDir, "sqlite-plc.json").apply { delete() }
        val rtnFile = File(context.cacheDir, "sqlite-rtn.json").apply { delete() }
        val favs1 = Favorites(favFile)
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val coord1 = TransitSyncCoordinator(
            gateway = gw,
            favorites = favs1,
            savedPlaces = SavedPlaces(plcFile),
            routines = Routines(rtnFile),
            scope = scope1,
            stateDir = noBackup,
            engineFactory = { accountId, gen, valid ->
                val store = SqliteSyncStore(context, TransitSyncCoordinator.SYNC_DB_NAME)
                val sealer = PampaAppSyncSealer(gw, File(noBackup, TransitSyncCoordinator.SYNC_VERSIONS_FILE), accountId, valid)
                val engine = FluidSync(store, relay, sealer, node = "robo", dispatcher = Dispatchers.Unconfined)
                TransitSyncCoordinator.ManagedEngine(accountId, gen, engine) { runCatching { (store as Closeable).close() } }
            },
            deleteDiskArtifacts = { keep -> TransitSyncCoordinator.deleteSyncDiskFiles(noBackup, keep) },
            schedulePeriodicWork = {},
            cancelBackgroundWorkBlocking = {},
        )
        coord1.start()
        favs1.toggleStop("beef01", "Duomo")
        coord1.syncNow()
        val dbFile = File(noBackup, TransitSyncCoordinator.SYNC_DB_NAME)
        val ownerFile = File(noBackup, TransitSyncCoordinator.SYNC_OWNER_FILE)
        assertTrue("SqliteSyncStore deve creare fluid_sync.db in noBackupFilesDir", dbFile.isFile)
        assertTrue("Il proprietario deve essere salvato su disco", ownerFile.isFile)
        scope1.cancel()

        // Nuovo processo freddo (managed == null): onWiped deve eliminare il vero fluid_sync.db
        gw.wipeHandlers.clear()
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val coord2 = TransitSyncCoordinator(
            gateway = gw,
            favorites = Favorites(favFile),
            savedPlaces = SavedPlaces(plcFile),
            routines = Routines(rtnFile),
            scope = scope2,
            stateDir = noBackup,
            engineFactory = { accountId, gen, valid ->
                val store = SqliteSyncStore(context, TransitSyncCoordinator.SYNC_DB_NAME)
                val sealer = PampaAppSyncSealer(gw, File(noBackup, TransitSyncCoordinator.SYNC_VERSIONS_FILE), accountId, valid)
                val engine = FluidSync(store, relay, sealer, node = "robo2", dispatcher = Dispatchers.Unconfined)
                TransitSyncCoordinator.ManagedEngine(accountId, gen, engine) { runCatching { (store as Closeable).close() } }
            },
            deleteDiskArtifacts = { keep -> TransitSyncCoordinator.deleteSyncDiskFiles(noBackup, keep) },
            schedulePeriodicWork = {},
            cancelBackgroundWorkBlocking = {},
        )
        coord2.start()
        gw.state.value = AccountState.SignedOut
        gw.wipeHandlers.single().invoke()

        assertFalse("fluid_sync.db deve essere cancellato anche a processo freddo", dbFile.exists())
        assertFalse("fluid_sync_owner.json deve essere cancellato", ownerFile.exists())
        assertTrue(Favorites(favFile).stops().isEmpty())
        scope2.cancel()
        favFile.delete()
        plcFile.delete()
        rtnFile.delete()
        Unit
    }

    @Test
    fun `luogo condiviso aperto resta oscurato in Cosa vede Aria dopo revoca e rotazione`() {
        val sharedRef = PlaceRef(
            name = "Casa Segreta",
            context = "Via Bolognese 42/A",
            lat = 43.78,
            lon = 11.26,
            savedId = null,
            isPersonal = true,
        )

        // Round-trip attraverso PanelSaver (simula rotazione schermo / cambio scheda)
        val scope = androidx.compose.runtime.saveable.SaverScope { true }
        val savedPlace = with(PanelSaver) { scope.save(Panel.Place(sharedRef)) }
        val restoredPlace = PanelSaver.restore(savedPlace!!) as Panel.Place
        assertTrue("isPersonal deve sopravvivere a PanelSaver", restoredPlace.ref.isPersonal)

        // Permesso revocato -> savedPlaceLabels e' vuoto, ma la scheda resta oscurata
        val pagePlace = buildTransitAriaPage(panel = restoredPlace, savedPlaceLabels = emptySet())!!
        assertEquals("Luogo salvato", pagePlace.title)
        assertFalse(pagePlace.preview().contains("Casa Segreta"))
        assertFalse(pagePlace.preview().contains("Via Bolognese"))

        // Anche Journeys / JourneyDetail / Navigazione oscurano sia partenza sia arrivo personale
        val pageJourneys = buildTransitAriaPage(
            panel = Panel.Journeys(restoredPlace.ref),
            journeyFrom = "Lavoro Privato",
            journeyFromIsPersonal = true,
            savedPlaceLabels = emptySet(),
        )!!
        assertEquals("Percorsi per Luogo salvato", pageJourneys.title)
        assertTrue(pageJourneys.lines.any { it == "Partenza: Luogo salvato" })
        assertFalse(pageJourneys.preview().contains("Casa Segreta"))
        assertFalse(pageJourneys.preview().contains("Lavoro Privato"))

        val navPlan = NavPlan(kind = "journey", destName = "Casa Segreta", legs = emptyList(), destIsPersonal = true)
        val navState = NavState(
            kind = "journey",
            destName = "Casa Segreta",
            phase = "walk",
            headline = "Cammina verso Casa Segreta",
            detail = "Via Bolognese 42 · Casa Segreta",
            stopsRemaining = 0,
            totalStops = 0,
            etaEpoch = 0L,
        )
        val pageNav = buildTransitAriaPage(
            panel = null,
            navState = navState,
            navPlan = navPlan,
            navDestIsPersonal = navPlan.destIsPersonal,
            savedPlaceLabels = emptySet(),
        )!!
        assertEquals("Viaggio verso Luogo salvato", pageNav.title)
        assertFalse(pageNav.preview().contains("Casa Segreta"))
        assertFalse(pageNav.preview().contains("42"))
    }

    @Test
    fun `cambio scheda Mappa Oggi Mappa e Benvenuto aggiornano la pagina JankStats in primo piano`() {
        assertEquals("mappa", diagnosticsPageFor(RouteMap, null))
        assertEquals("oggi", diagnosticsPageFor(RouteToday, null))
        assertEquals("preferiti", diagnosticsPageFor(RouteFavorites, null))
        assertEquals("notifiche", diagnosticsPageFor(RouteMap, RouteNotifications))

        var currentRoute by mutableStateOf(RouteMap)
        var currentDetail by mutableStateOf<String?>(null)
        var showWelcome by mutableStateOf(true)
        var rootView: android.view.View? = null

        compose.setContent {
            rootView = LocalView.current.rootView
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT)) {
                if (showWelcome) {
                    WelcomeScreenContent(
                        state = BundleManager.BundleState.Missing,
                        onDownloadOnMetered = {},
                        onWaitForWifi = {},
                        onRetry = {},
                    )
                } else {
                    FluidDiagnosticsPage(diagnosticsPageFor(currentRoute, currentDetail))
                    FluidTabPages(selected = currentRoute, modifier = Modifier.fillMaxSize()) { tab ->
                        Text(tab)
                    }
                }
            }
        }

        fun currentJankPage(): String? {
            val view = rootView ?: return null
            val pageStatesClass = Class.forName("dev.antigravity.fluidengine.diagnostics.FluidPageStates")
            val instance = pageStatesClass.getField("INSTANCE").get(null)
            val topMethod = pageStatesClass.declaredMethods.first { it.name.startsWith("top") }
            topMethod.isAccessible = true
            return topMethod.invoke(instance, view) as? String
        }

        // WelcomeScreen registra "benvenuto" finche' gli orari non sono pronti
        compose.waitForIdle()
        assertEquals("benvenuto", currentJankPage())

        // Transizione Welcome -> Mappa -> Oggi -> Mappa -> Notifiche -> Mappa -> Welcome
        compose.runOnIdle { showWelcome = false; currentRoute = RouteMap }
        compose.waitForIdle()
        assertEquals("mappa", currentJankPage())

        compose.runOnIdle { currentRoute = RouteToday }
        compose.waitForIdle()
        assertEquals("oggi", currentJankPage())

        // Tornando su Mappa con FluidTabPages (Oggi resta composto!), la pagina deve tornare "mappa"
        compose.runOnIdle { currentRoute = RouteMap }
        compose.waitForIdle()
        assertEquals("Tornando da Oggi a Mappa i fotogrammi devono tornare su mappa", "mappa", currentJankPage())

        compose.runOnIdle { currentDetail = RouteNotifications }
        compose.waitForIdle()
        assertEquals("notifiche", currentJankPage())

        compose.runOnIdle { currentDetail = null }
        compose.waitForIdle()
        assertEquals("mappa", currentJankPage())

        // Verifica anche che tornare a WelcomeScreen ripristini "benvenuto"
        compose.runOnIdle { showWelcome = true }
        compose.waitForIdle()
        assertEquals("benvenuto", currentJankPage())
    }

    @Test
    fun `FluidFeedback include ink e diagnostics apre foglio italiano e produce ZIP con sezione transit`() = runBlocking {
        assertTrue("engine-diagnostics deve risultare attivo nel build", FluidFeedbackModules.hasDiagnostics)
        assertTrue("engine-ink deve risultare attivo nel build", FluidFeedbackModules.hasInk)

        val context = ApplicationProvider.getApplicationContext<Context>()
        FluidReportSections.add("transit", title = "Transit status", titleItalian = "Stato trasporti") {
            "Orari: pronti\nProxy realtime: attivo\nContatto test@example.com"
        }

        val config = FluidFeedbackConfig(
            appName = "Fluid Transit",
            github = FluidFeedbackGitHub("Casual76", "Fluid-transit"),
        )
        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT)) {
                val modalHost = rememberFluidGlassModalHostState()
                val backdrop = rememberGlassBackdrop()
                val feedback = rememberFluidFeedbackState(config = config)
                CompositionLocalProvider(LocalFluidGlassModalHostState provides modalHost) {
                    FluidFeedbackHost(
                        state = feedback,
                        labels = FluidFeedbackLabels.of(FluidLanguage.Italian),
                        shareLabels = FluidShareLabels.of(FluidLanguage.Italian),
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            FluidListGroup(glass = false) {
                                FluidFeedbackRow(labels = FluidFeedbackLabels.of(FluidLanguage.Italian))
                            }
                            FluidGlassModalHost(state = modalHost, backdrop = backdrop)
                        }
                    }
                }
            }
        }

        compose.onNodeWithTag(FluidFeedbackTags.Row).assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(FluidFeedbackTags.Sheet).assertIsDisplayed()
        compose.onNode(
            hasSetTextAction() and hasAnyAncestor(hasTestTag(FluidFeedbackTags.Description)),
        ).performTextInput("Orari lenti in centro")
        compose.waitForIdle()

        val info = FluidFeedbackInfo.collect(context, config)
        val draft = FluidFeedbackDraft(description = "Orari lenti · email mario@example.com")
        val zipFile: File = FluidFeedbackFile.writeToFile(
            context = context,
            draft = draft,
            info = info,
            labels = FluidFeedbackLabels.of(FluidLanguage.Italian),
        )
        assertTrue(zipFile.isFile)
        ZipFile(zipFile).use { zip ->
            val names = zip.entries().toList().map { it.name }
            assertTrue("LEGGIMI.txt deve essere presente", FluidFeedbackFile.Names.Readme in names)
            assertTrue("segnalazione.json deve essere presente", FluidFeedbackFile.Names.Json in names)
            val sectionEntryName = FluidFeedbackFile.Names.appSection("transit")
            assertTrue("La sezione transit deve entrare nello ZIP", sectionEntryName in names)
            val sectionText = zip.getInputStream(zip.getEntry(sectionEntryName)).bufferedReader().readText()
            assertTrue(sectionText.contains("Orari: pronti"))
            assertFalse("Nessun dato personale nello ZIP", sectionText.contains("test@example.com"))
            val readmeText = zip.getInputStream(zip.getEntry(FluidFeedbackFile.Names.Readme)).bufferedReader().readText()
            assertFalse("La descrizione nello ZIP deve essere ripulita", readmeText.contains("mario@example.com"))
        }
        assertTrue(zipFile.delete())
    }

    @Test
    fun `FluidDiagnostics consenso opt-in registrazione crash e pagina dati a 200 percento RTL scuro`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val diagDir = File(context.cacheDir, "diag-test-f6")
        val diag: FluidDiagnostics = FluidDiagnosticsTesting.create(
            context = context,
            config = FluidDiagnosticsConfig(appName = "Fluid Transit", endpoint = null),
            directory = diagDir,
        )
        assertEquals(FluidDiagnosticsConsent.NotAsked, diag.consent.value)

        FluidDiagnosticsTesting.recordCrash(diag, IllegalStateException("messaggio privato segreto"))
        compose.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 2.0f),
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.DARK)) {
                    val modalHost = rememberFluidGlassModalHostState()
                    val backdrop = rememberGlassBackdrop()
                    CompositionLocalProvider(LocalFluidGlassModalHostState provides modalHost) {
                        Box(Modifier.fillMaxSize()) {
                            FluidDiagnosticsSettingsGroup(
                                diagnostics = diag,
                                onOpenData = {},
                                labels = FluidDiagnosticsLabels.of(FluidLanguage.Italian),
                            )
                            FluidGlassModalHost(state = modalHost, backdrop = backdrop)
                            FluidDiagnosticsConsentPrompt(
                                diagnostics = diag,
                                labels = FluidDiagnosticsLabels.of(FluidLanguage.Italian),
                            )
                        }
                    }
                }
            }
        }

        compose.onNodeWithTag(FluidDiagnosticsTags.Consent).assertIsDisplayed()
        compose.onNodeWithTag(FluidDiagnosticsTags.DontShare).performClick()
        compose.waitForIdle()
        assertEquals(FluidDiagnosticsConsent.Denied, diag.consent.value)
        assertTrue("Il no deve svuotare la coda", diag.queue.records().isEmpty())

        diag.setConsent(true)
        FluidDiagnosticsTesting.recordCrash(diag, IllegalStateException("dato sensibile mai esportato"))
        FluidDiagnosticsTesting.frame(diag, page = "mappa", durationMillis = 36L, overrunMillis = 20L, isJank = true)
        FluidDiagnosticsTesting.flushFrames(diag)
        val records = diag.queue.records()
        assertEquals(2, records.size)
        val allJson = records.joinToString("\n") { it.toJsonString() }
        assertTrue(allJson.contains("IllegalStateException"))
        assertTrue(allJson.contains("\"page\":\"mappa\""))
        assertFalse("Il messaggio dell'eccezione non entra mai nei rapporti", allJson.contains("dato sensibile"))

        diag.clear()
        assertTrue(diag.queue.records().isEmpty())
        diagDir.deleteRecursively()
    }

    @Test
    fun `FluidDiagnosticsDataPage mostra i rapporti in italiano a 200 percento RTL scuro`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val diagDir = File(context.cacheDir, "diag-data-page-f6")
        val diag = FluidDiagnosticsTesting.create(
            context = context,
            config = FluidDiagnosticsConfig(appName = "Fluid Transit", endpoint = null),
            directory = diagDir,
        )
        diag.setConsent(true)
        FluidDiagnosticsTesting.frame(diag, page = "mappa", durationMillis = 40L, overrunMillis = 24L, isJank = true)
        FluidDiagnosticsTesting.flushFrames(diag)

        compose.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 2.0f),
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.DARK)) {
                    val modalHost = rememberFluidGlassModalHostState()
                    val backdrop = rememberGlassBackdrop()
                    CompositionLocalProvider(LocalFluidGlassModalHostState provides modalHost) {
                        Box(Modifier.fillMaxSize()) {
                            FluidDiagnosticsDataPage(
                                diagnostics = diag,
                                onBack = {},
                                labels = FluidDiagnosticsLabels.of(FluidLanguage.Italian),
                            )
                            FluidGlassModalHost(state = modalHost, backdrop = backdrop)
                        }
                    }
                }
            }
        }

        compose.onNodeWithTag(FluidDiagnosticsTags.DataPage).assertIsDisplayed()
        assertTrue(
            "La pagina deve mostrare il titolo italiano Dati di diagnostica",
            compose.onAllNodesWithText("Dati di diagnostica").fetchSemanticsNodes().isNotEmpty(),
        )
        diagDir.deleteRecursively()
    }
}
