package dev.antigravity.fluidtransit

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.FluidLanguage
import dev.antigravity.fluidengine.foundation.ThemeMode
import dev.antigravity.fluidengine.foundation.live.FluidLiveOutcome
import dev.antigravity.fluidengine.notify.FluidNotify
import dev.antigravity.fluidengine.notify.FluidNotifyChannel
import dev.antigravity.fluidengine.notify.FluidNotifyConfig
import dev.antigravity.fluidengine.notify.FluidNotifyLabels
import dev.antigravity.fluidengine.notify.FluidNotifyReceiver
import dev.antigravity.fluidengine.notify.testing.FluidNotifyTesting
import dev.antigravity.fluidengine.ui.fluid.FluidGlassModalHost
import dev.antigravity.fluidengine.ui.fluid.FluidNotificationHealthPage
import dev.antigravity.fluidengine.ui.fluid.FluidNotificationSettingsPage
import dev.antigravity.fluidengine.ui.fluid.FluidScreen
import dev.antigravity.fluidengine.ui.fluid.FluidUpcomingRemindersPage
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.activity.FluidActivityHost
import dev.antigravity.fluidengine.ui.fluid.activity.FluidActivityHostState
import dev.antigravity.fluidengine.ui.fluid.rememberFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.antigravity.fluidengine.ui.page.FluidPageHost
import dev.antigravity.fluidtransit.data.nav.NavAlerts
import dev.antigravity.fluidtransit.data.nav.NavLeg
import dev.antigravity.fluidtransit.data.nav.NavPlan
import dev.antigravity.fluidtransit.data.nav.NavState
import dev.antigravity.fluidtransit.data.nav.NavigationHolder
import dev.antigravity.fluidtransit.data.nav.NavigationService
import dev.antigravity.fluidtransit.data.notify.TransitNotify
import dev.antigravity.fluidtransit.data.routines.RoutineScheduler
import dev.antigravity.fluidtransit.data.routines.RoutineTiming
import dev.antigravity.fluidtransit.data.routines.Routines
import dev.antigravity.fluidtransit.routing.DepartureText
import dev.antigravity.fluidtransit.routing.Ftb
import dev.antigravity.fluidtransit.ui.RouteNotificationHealth
import dev.antigravity.fluidtransit.ui.RouteNotifications
import dev.antigravity.fluidtransit.ui.map.NotifMotivo
import dev.antigravity.fluidtransit.ui.nav.NavCardAnnouncements
import dev.antigravity.fluidtransit.ui.pageHostStack
import dev.antigravity.fluidtransit.ui.theme.FluidTransitTheme
import java.io.File
import java.time.Instant
import java.time.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * Prove Robolectric e Compose UI della Fase 3 (`engine-notify` + `FluidActivityHost`):
 * - installazione canali dell'app e dell'engine in italiano (D-06);
 * - Live Update foreground + publish + remove + avvisi di viaggio via `FluidNotify`;
 * - pagine `FluidNotificationSettingsPage`, `FluidUpcomingRemindersPage`,
 *   `FluidNotificationHealthPage` in tema chiaro/scuro, 200% e RTL;
 * - pillola in-app `FluidActivityHost` per il viaggio in corso su schermate fuori dalla Mappa.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
class Fase3NotifyAndActivityTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        FluidNotifyTesting.reset()
        context = ApplicationProvider.getApplicationContext()
        TransitNotify.ensureChannels(context)
        FluidNotify.install(
            context = context,
            config = FluidNotifyConfig(
                channels = TransitNotify.Channels,
                smallIcon = android.R.drawable.ic_menu_directions,
                labels = FluidNotifyLabels.of(FluidLanguage.Italian),
                launchActivity = MainActivity::class.java,
            ),
        )
    }

    @After
    fun tearDown() {
        FluidNotifyTesting.reset()
    }

    @Test
    fun `la regione viva della carta riceve solo il testo dell'avviso bloccato`() {
        val holder = NavigationHolder()
        val state = NavState(
            kind = "journey", destName = "SMN", phase = "ride",
            headline = "Scendi a SMN", detail = "1 fermata",
            stopsRemaining = 1, totalStops = 5, etaEpoch = 0L, legIndex = 0,
        )
        val alert = NavAlerts().next(state, 1_000L)!!
        val text = "Scendi alla prossima. Scendi a SMN"
        var current by mutableStateOf<NavState?>(state)
        compose.setContent { NavCardAnnouncements(holder, current, mapVisible = true) }
        compose.runOnIdle { holder.announceIfBlocked(state, alert, canPost = true) }
        compose.onNodeWithContentDescription(text).assertDoesNotExist()
        compose.runOnIdle { holder.announceIfBlocked(state, alert, canPost = false) }
        val node = compose.onNodeWithContentDescription(text).fetchSemanticsNode()
        assertEquals(LiveRegionMode.Assertive, node.config[SemanticsProperties.LiveRegion])
        compose.runOnIdle { current = null }
        compose.onNodeWithContentDescription(text).assertDoesNotExist()
    }

    @Test
    fun `la carta lascia l'arrivo alla conferma solo quando la mappa e' davanti`() {
        val holder = NavigationHolder()
        val state = NavState(
            kind = "journey", destName = "SMN", phase = "arrived",
            headline = "Arrivato", detail = "SMN", arrivedOnFoot = true,
            stopsRemaining = 0, totalStops = 0, etaEpoch = 0L,
        )
        val alert = NavAlerts().next(state, 1_000L)!!
        var mapVisible by mutableStateOf(true)
        compose.setContent { NavCardAnnouncements(holder, state, mapVisible) }
        compose.runOnIdle { holder.announceIfBlocked(state, alert, canPost = false) }
        compose.onNodeWithContentDescription("Sei arrivato. SMN").assertDoesNotExist()
        compose.runOnIdle { mapVisible = false }
        compose.onNodeWithContentDescription("Sei arrivato. SMN").assertDoesNotExist()
        compose.runOnIdle { holder.announceIfBlocked(state, alert, canPost = false) }
        compose.onNodeWithContentDescription("Sei arrivato. SMN").assertExists()
    }

    @Test
    fun `FluidNotify crea tutti i canali storici dell app e quelli dell engine`() {
        val nm = context.getSystemService(NotificationManager::class.java)
        val ids = nm.notificationChannels.map { it.id }.toSet()

        assertTrue("Manca il canale routine", TransitNotify.ChannelRoutine.id in ids)
        assertTrue("Manca il canale nav-alert", TransitNotify.ChannelNavAlert.id in ids)
        assertTrue("Manca il canale navigation", TransitNotify.ChannelNavInfo.id in ids)
        assertTrue("Manca il canale Live Updates dell'engine", FluidNotifyChannel.LiveId in ids)
        assertTrue("Manca il canale promemoria dell'engine", FluidNotifyChannel.RemindersId in ids)
        assertTrue("Manca il canale riepilogo dell'engine", FluidNotifyChannel.DigestId in ids)
        assertEquals("Routine: quando uscire", nm.getNotificationChannel(TransitNotify.ChannelRoutine.id)?.name)
        assertEquals("Avvisi del viaggio", nm.getNotificationChannel(TransitNotify.ChannelNavAlert.id)?.name)
        assertTrue(
            "Su installazione pulita nav-alert deve avere la vibrazione abilitata",
            nm.getNotificationChannel(TransitNotify.ChannelNavAlert.id)?.shouldVibrate() == true,
        )
    }

    @Test
    fun `un canale spento apre le sue impostazioni e non spegne gli altri avvisi`() {
        val nm = context.getSystemService(NotificationManager::class.java)
        Shadows.shadowOf(nm).setNotificationsEnabled(true)
        for ((motivo, channel) in listOf(
            NotifMotivo.ROUTINE to TransitNotify.ChannelRoutine,
            NotifMotivo.VIAGGIO to TransitNotify.ChannelNavAlert,
        )) {
            // Robolectric 4.17 recupera il canale cancellato e alla ricreazione
            // accetta solo un'importanza piu' bassa. Qui e' l'utente a cambiarla.
            val systemChannel = requireNotNull(nm.getNotificationChannel(channel.id))
            val original = systemChannel.importance
            systemChannel.importance = NotificationManager.IMPORTANCE_NONE
            assertTrue(nm.areNotificationsEnabled())
            assertFalse(motivo.canPost(context))
            assertTrue(NotifMotivo.entries.single { it != motivo }.canPost(context))
            val intent = requireNotNull(motivo.impostazioni(context, perSempre = false))
            assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, intent.action)
            assertEquals(context.packageName, intent.getStringExtra(Settings.EXTRA_APP_PACKAGE))
            assertEquals(channel.id, intent.getStringExtra(Settings.EXTRA_CHANNEL_ID))

            systemChannel.importance = original
            assertTrue(motivo.canPost(context))
            assertNull(motivo.impostazioni(context, perSempre = true))
        }

        Shadows.shadowOf(nm).setNotificationsEnabled(false)
        assertFalse(NotifMotivo.ROUTINE.canPost(context))
        assertEquals(
            Settings.ACTION_APP_NOTIFICATION_SETTINGS,
            NotifMotivo.ROUTINE.impostazioni(context, perSempre = true)?.action,
        )
        assertNull(NotifMotivo.ROUTINE.impostazioni(context, perSempre = false))
        assertNull(NotifMotivo.VIAGGIO.impostazioni(context, perSempre = true))
    }

    @Test
    fun `Live Update foreground, publish aggiorna titolo, secondo viaggio isola Termina e finish pulisce`() {
        val notify = FluidNotify.get(context)
        val nm = context.getSystemService(NotificationManager::class.java)
        val shadowNm = Shadows.shadowOf(nm)
        val plan = NavPlan(
            kind = "journey",
            destName = "Santa Maria Novella",
            legs = listOf(
                NavLeg.Ride(
                    trip = 1, pattern = 1, route = 1,
                    boardPosition = 0, alightPosition = 5,
                    dayStartEpoch = 0L, dep0 = 0, profile = 0,
                    lineName = "17", alightName = "Santa Maria Novella",
                    stopNames = listOf("A", "B", "C", "D", "E", "Santa Maria Novella"),
                ),
            ),
        )
        val ride = NavState(
            kind = "journey", destName = "Santa Maria Novella", phase = "ride",
            headline = "Scendi a Santa Maria Novella", detail = "2 fermate",
            stopsRemaining = 2, totalStops = 5, etaEpoch = 0L, legIndex = 0,
        )

        var stoppedA = false
        val fgA = notify.liveUpdates.foreground(
            TransitNotify.tripLiveUpdate(plan, ride, onStop = { stoppedA = true }),
            notificationId = 100,
        )
        assertEquals(FluidNotifyChannel.LiveId, fgA.channelId)
        val stopActionA = fgA.actions?.firstOrNull { it.title == "Termina" }
        assertNotNull(stopActionA)

        // Pubblica aggiornamento e verifica che il titolo sulla notifica Live cambi davvero.
        val nextStop = NavState(
            kind = "journey", destName = "Santa Maria Novella", phase = "ride",
            headline = "Scendi alla prossima", detail = "1 fermata",
            stopsRemaining = 1, totalStops = 5, etaEpoch = 0L, legIndex = 0,
        )
        notify.liveUpdates.publish(TransitNotify.tripLiveUpdate(plan, nextStop, onStop = { stoppedA = true }))
        notify.post(
            TransitNotify.navAlertMessage(
                NavAlerts.Avviso("alight", "Scendi alla prossima", "Santa Maria Novella", forte = true),
            ),
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        val liveNotif = shadowNm.allNotifications.firstOrNull { it.channelId == FluidNotifyChannel.LiveId }
        assertNotNull("publish() deve pubblicare l'aggiornamento sul canale fluid.live", liveNotif)
        assertEquals("Scendi alla prossima", liveNotif!!.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertTrue(
            "Deve esserci l'avviso su nav-alert",
            shadowNm.allNotifications.any { it.channelId == TransitNotify.ChannelNavAlert.id },
        )

        // Simuliamo l'avvio di un secondo viaggio B: prima remove() su main, poi nuovo foreground().
        notify.liveUpdates.remove(TransitNotify.LIVE_NAV_ID)
        var stoppedB = false
        val fgB = notify.liveUpdates.foreground(
            TransitNotify.tripLiveUpdate(plan, ride, onStop = { stoppedB = true }),
            notificationId = 100,
        )
        val stopActionB = fgB.actions?.firstOrNull { it.title == "Termina" }
        assertNotNull(stopActionB)

        // Un click ritardato sul PendingIntent "Termina" di A non deve fermare B (epoch diverso).
        val receiver = FluidNotifyReceiver()
        val intentA = Shadows.shadowOf(stopActionA!!.actionIntent).savedIntent
        receiver.onReceive(context, intentA)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse("Un Termina ritardato del viaggio A non deve fermare A dopo remove", stoppedA)
        assertFalse("Un Termina ritardato del viaggio A non deve fermare il viaggio B", stoppedB)

        // Un click sul PendingIntent "Termina" di B invece ferma davvero B.
        val intentB = Shadows.shadowOf(stopActionB!!.actionIntent).savedIntent
        receiver.onReceive(context, intentB)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Il Termina del viaggio B deve invocare il callback di B", stoppedB)

        // Pubblichiamo un aggiornamento anche per B cosi' entra nello ShadowNotificationManager,
        // poi verifichiamo che `finish(Silent)` lo rimuova davvero (non per costruzione).
        notify.liveUpdates.publish(TransitNotify.tripLiveUpdate(plan, nextStop, onStop = { stoppedB = true }))
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue(
            "Prima di finish(Silent) la notifica Live di B deve essere presente",
            shadowNm.allNotifications.any { it.channelId == FluidNotifyChannel.LiveId },
        )

        notify.liveUpdates.finish(TransitNotify.LIVE_NAV_ID, FluidLiveOutcome.Silent)
        notify.cancel(TransitNotify.NAV_ALERT_MSG_ID)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertTrue(
            "Dopo finish/cancel non devono restare notifiche di viaggio attive",
            shadowNm.allNotifications.none {
                it.channelId == TransitNotify.ChannelNavAlert.id || it.channelId == FluidNotifyChannel.LiveId
            },
        )
    }

    @Test
    fun `shouldPreserveAfterEnd e NavigationHolder stop preservano avviso finale e lo puliscono solo su Termina`() {
        assertTrue(NavigationService.shouldPreserveAfterEnd(terminatedByUser = false, lastPhase = "arrived"))
        assertTrue(NavigationService.shouldPreserveAfterEnd(terminatedByUser = false, lastPhase = "lost"))
        assertFalse(NavigationService.shouldPreserveAfterEnd(terminatedByUser = false, lastPhase = "ride"))
        assertFalse(NavigationService.shouldPreserveAfterEnd(terminatedByUser = true, lastPhase = "arrived"))
        assertFalse(NavigationService.shouldPreserveAfterEnd(terminatedByUser = true, lastPhase = "lost"))

        // Anche dopo che il Service e' stato riciclato in background su arrived/lost,
        // `NavigationHolder.stop(context)` deve azzerare lo stato e rimuovere `nav-alert`.
        val notify = FluidNotify.get(context)
        val nm = context.getSystemService(NotificationManager::class.java)
        val shadowNm = Shadows.shadowOf(nm)
        val holder = NavigationHolder()
        val plan = NavPlan(
            kind = "journey",
            destName = "Santa Maria Novella",
            legs = listOf(
                NavLeg.Ride(
                    trip = 1, pattern = 1, route = 1,
                    boardPosition = 0, alightPosition = 5,
                    dayStartEpoch = 0L, dep0 = 0, profile = 0,
                    lineName = "17", alightName = "Santa Maria Novella",
                    stopNames = listOf("A", "B", "C", "D", "E", "Santa Maria Novella"),
                ),
            ),
        )
        val ride = NavState(
            kind = "journey", destName = "Santa Maria Novella", phase = "ride",
            headline = "Scendi a Santa Maria Novella", detail = "2 fermate",
            stopsRemaining = 2, totalStops = 5, etaEpoch = 0L, legIndex = 0,
        )
        val arrived = NavState(
            kind = "journey", destName = "Santa Maria Novella", phase = "arrived",
            headline = "Arrivato", detail = "Santa Maria Novella",
            stopsRemaining = 0, totalStops = 0, etaEpoch = 0L,
        )
        holder.publish(arrived)
        val liveUpdate = TransitNotify.tripLiveUpdate(plan = plan, state = ride, onStop = {})
        val liveUpdateNext = TransitNotify.tripLiveUpdate(
            plan = plan,
            state = NavState(
                kind = "journey", destName = "Santa Maria Novella", phase = "ride",
                headline = "Scendi alla prossima", detail = "1 fermata",
                stopsRemaining = 1, totalStops = 5, etaEpoch = 0L, legIndex = 0,
            ),
            onStop = {},
        )
        notify.liveUpdates.foreground(liveUpdate, notificationId = NavigationService.NOTIFICATION_ID)
        notify.liveUpdates.publish(liveUpdateNext)
        notify.post(
            TransitNotify.navAlertMessage(
                NavAlerts.Avviso("arrived", "Scendi qui", "Sei a Santa Maria Novella", forte = true),
            ),
        )
        nm.notify(
            NavigationService.ALERT_ID,
            androidx.core.app.NotificationCompat.Builder(context, TransitNotify.ChannelNavAlert.id)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Legacy")
                .build(),
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue(shadowNm.allNotifications.any { it.channelId == TransitNotify.ChannelNavAlert.id })
        assertTrue(shadowNm.allNotifications.any { it.channelId == FluidNotifyChannel.LiveId })
        assertTrue(shadowNm.getNotification(NavigationService.ALERT_ID) != null)

        holder.stop(context)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue("stop() deve marcare stopRequested per onDestroy", holder.stopRequested)
        assertEquals(null, holder.state.value)
        assertTrue(
            "NavigationHolder.stop deve rimuovere la Live Update",
            shadowNm.allNotifications.none { it.channelId == FluidNotifyChannel.LiveId },
        )
        assertEquals(null, shadowNm.getNotification(NavigationService.ALERT_ID))
        assertTrue(
            "NavigationHolder.stop deve rimuovere l'avviso finale da nav-alert",
            shadowNm.allNotifications.none { it.channelId == TransitNotify.ChannelNavAlert.id },
        )
    }

    @Test
    fun `FluidNotificationSettingsPage mostra canali italiani a 200 percento e RTL e apre sottopagine`() {
        var openedUpcoming = false
        var openedHealth = false
        val center = FluidNotify.get(context).center

        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(base.density, fontScale = 2f),
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                    val backdrop = rememberGlassBackdrop()
                    val modalHost = rememberFluidGlassModalHostState()
                    CompositionLocalProvider(LocalFluidGlassModalHostState provides modalHost) {
                        Box(Modifier.fillMaxSize()) {
                            FluidNotificationSettingsPage(
                                center = center,
                                onBack = {},
                                onOpenUpcoming = { openedUpcoming = true },
                                onOpenHealth = { openedHealth = true },
                            )
                            FluidGlassModalHost(state = modalHost, backdrop = backdrop)
                        }
                    }
                }
            }
        }

        compose.onAllNodesWithText("Notifiche").onFirst().assertIsDisplayed()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Routine: quando uscire"))
        compose.onNodeWithText("Routine: quando uscire").assertIsDisplayed()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Avvisi del viaggio"))
        compose.onNodeWithText("Avvisi del viaggio").assertIsDisplayed()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Cosa succederà"))
        compose.onNodeWithText("Cosa succederà").performClick()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("Le notifiche non arrivano?"))
        compose.onNodeWithText("Le notifiche non arrivano?").performClick()
        assertTrue(openedUpcoming)
        assertTrue(openedHealth)
    }

    @Test
    fun `FluidUpcomingRemindersPage e FluidNotificationHealthPage si compongono in italiano in tema scuro`() {
        val center = FluidNotify.get(context).center

        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.DARK), systemBars = false) {
                val backdrop = rememberGlassBackdrop()
                val modalHost = rememberFluidGlassModalHostState()
                CompositionLocalProvider(LocalFluidGlassModalHostState provides modalHost) {
                    Box(Modifier.fillMaxSize()) {
                        FluidNotificationHealthPage(center = center, onBack = {})
                        FluidGlassModalHost(state = modalHost, backdrop = backdrop)
                    }
                }
            }
        }

        compose.onAllNodesWithText("Le notifiche non arrivano?").onFirst().assertIsDisplayed()
    }

    @Test
    fun `FluidUpcomingRemindersPage mostra la schermata italiana vuota senza crash`() {
        val center = FluidNotify.get(context).center

        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.DARK), systemBars = false) {
                FluidUpcomingRemindersPage(center = center, onBack = {})
            }
        }

        compose.onAllNodesWithText("Cosa succederà").onFirst().assertIsDisplayed()
    }

    @Test
    fun `FluidActivityHost mostra la pillola del viaggio in corso e apre la card con Apri e Termina`() {
        val activities = FluidActivityHostState()
        var openedMap = false
        var stoppedNav = false
        val state = NavState(
            kind = "journey", destName = "Santa Maria Novella", phase = "ride",
            headline = "Scendi a SMN", detail = "2 fermate",
            stopsRemaining = 2, totalStops = 5, etaEpoch = 0L, legIndex = 0,
        )
        activities.publish(
            TransitNotify.tripActivity(
                plan = null,
                state = state,
                onOpen = { openedMap = true },
                onStop = { stoppedNav = true },
            ),
        )

        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                val backdrop = rememberGlassBackdrop()
                val modalHost = rememberFluidGlassModalHostState()
                CompositionLocalProvider(LocalFluidGlassModalHostState provides modalHost) {
                    FluidActivityHost(state = activities) {
                        Box(Modifier.fillMaxSize()) {
                            FluidScreen(title = "Oggi", toolbar = {}) {
                                item { Text("Contenuto della scheda Oggi") }
                            }
                            FluidGlassModalHost(state = modalHost, backdrop = backdrop)
                        }
                    }
                }
            }
        }

        compose.onNodeWithContentDescription("Scendi a SMN", substring = true).assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Termina").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertTrue("Termina nella card della pillola deve invocare onStop", stoppedNav)
        compose.onNodeWithText("Apri").performClick()
        compose.waitForIdle()
        assertTrue("Apri nella card della pillola deve riportare sulla mappa", openedMap)
    }

    @Test
    fun `FluidPageHost con pila multi-livello torna da Salute a Notifiche prima che alla radice`() {
        val center = FluidNotify.get(context).center
        var detailPath by mutableStateOf("$RouteNotifications|$RouteNotificationHealth")

        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                val stack = remember(detailPath) {
                    val details = if (detailPath.isEmpty()) emptyList() else detailPath.split('|')
                    pageHostStack(details)
                }
                fun pop() {
                    val details = if (detailPath.isEmpty()) emptyList() else detailPath.split('|')
                    detailPath = details.dropLast(1).joinToString("|")
                }
                FluidPageHost(
                    stack = stack,
                    onBack = ::pop,
                    modifier = Modifier.fillMaxSize(),
                ) { page ->
                    when (page) {
                        RouteNotificationHealth -> FluidNotificationHealthPage(center = center, onBack = ::pop)
                        RouteNotifications -> FluidNotificationSettingsPage(center = center, onBack = ::pop)
                        else -> Text("Radice schede")
                    }
                }
            }
        }

        // Siamo su Salute -> un passo indietro riporta a Notifiche (non direttamente alla radice).
        compose.onAllNodesWithText("Le notifiche non arrivano?").onFirst().assertIsDisplayed()
        compose.onNodeWithContentDescription("Indietro").performClick()
        compose.waitForIdle()
        assertEquals(RouteNotifications, detailPath)
        compose.onAllNodesWithText("Notifiche").onFirst().assertIsDisplayed()

        // Secondo passo indietro riporta alla radice delle schede.
        compose.onNodeWithContentDescription("Indietro").performClick()
        compose.waitForIdle()
        assertEquals("", detailPath)
        compose.onNodeWithText("Radice schede").assertIsDisplayed()
    }

    private fun morning(minutes: Int = 480) = Routines.Routine(
        id = 707L, label = "Scuola", fromLat = 43.7, fromLon = 11.2, toLat = 43.8, toLon = 11.3,
        toName = "Careggi", days = (1..7).toSet(), anchor = "depart", anchorMinutes = minutes, enabled = true,
    )

    private val missing = RoutineTiming.Calculation(null, DepartureText.Empty("Orari incompleti", "Riprova.", "Incompleti"))

    @Test
    fun `il calcolo in volo non ricrea avvisi sveglie e coordinate dopo lo svuotamento`() {
        val store = Routines(context)
        val r = morning()
        val day = LocalDate.now(Ftb.ROME).plusDays(1)
        store.add(r)
        RoutineScheduler.rescheduleAll(context)
        val prefs = context.getSharedPreferences("routine_alarms", Context.MODE_PRIVATE)
        assertTrue(prefs.contains("signature:707"))
        assertTrue(store.wipe())
        RoutineScheduler.cancelAll(context)
        RoutineScheduler.finishCalculation(context, store, r, RoutineTiming.COMPUTE, day, Instant.now(), missing)
        RoutineScheduler.markFired(context, r.id, RoutineTiming.COMPUTE, day)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue(prefs.all.isEmpty())
        assertTrue(store.list().isEmpty())
        assertFalse(FluidNotify.get(context).isShowing(TransitNotify.routineMessageId(r.id)))
    }

    @Test
    fun `la risposta in ritardo non vale per una routine rimossa in pausa o con un altro orario`() {
        val store = Routines(context)
        val r = morning()
        val day = LocalDate.now(Ftb.ROME).plusDays(1)
        val prefs = context.getSharedPreferences("routine_alarms", Context.MODE_PRIVATE)
        for (replacement in listOf(null, r.withEnabled(false), morning(540))) {
            store.add(r)
            if (replacement == null) store.remove(r.id) else store.add(replacement)
            RoutineScheduler.rescheduleChanged(context)
            val before = prefs.all.toMap()
            RoutineScheduler.finishCalculation(context, store, r, RoutineTiming.COMPUTE, day, Instant.now(), missing)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(before, prefs.all)
            assertFalse(FluidNotify.get(context).isShowing(TransitNotify.routineMessageId(r.id)))
            assertTrue(store.list().none { it.lastComputeEpoch != 0L })
        }
    }

    @Test
    fun `orari mancanti a disco pieno si riprovano prima della partenza senza ridare l'avviso`() {
        val store = Routines(context)
        val r = morning()
        val day = LocalDate.now(Ftb.ROME).plusDays(1)
        val now = Instant.now()
        store.add(r)
        val prefs = context.getSharedPreferences("routine_alarms", Context.MODE_PRIVATE)
        val part = File(context.filesDir, "routines.json.part").apply { mkdir() }
        File(part, "occupato").writeText("x")
        val notify = FluidNotify.get(context)
        val id = TransitNotify.routineMessageId(r.id)
        try {
            RoutineScheduler.finishCalculation(context, store, r, RoutineTiming.COMPUTE, day, now, missing)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertTrue(notify.isShowing(id))
            assertFalse(store.list().single().waitingForTimetable)
            RoutineScheduler.onNewTimetable(context, now.epochSecond)
            val retry = requireNotNull(RoutineTiming.Armed.parse(prefs.getString("707", null)))
            assertEquals(day, retry.day)
            assertTrue(retry.atEpoch in (now.epochSecond + 60)..(Instant.now().epochSecond + 60))
            notify.cancel(id)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        } finally {
            part.deleteRecursively()
        }
        RoutineScheduler.finishCalculation(context, store, r, RoutineTiming.COMPUTE, day, now.plusSeconds(60), missing)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue(store.list().single().waitingForTimetable)
        assertFalse(notify.isShowing(id))
    }

    @Test
    fun `a disco pieno la pianificazione arriva lo stesso all'avviso`() {
        val store = Routines(context)
        val r = morning()
        val day = LocalDate.now(Ftb.ROME).plusDays(1)
        store.add(r)
        val part = File(context.filesDir, "routines.json.part").apply { mkdir() }
        File(part, "occupato").writeText("x")
        try {
            RoutineScheduler.finishCalculation(context, store, r, RoutineTiming.PLAN, day, Instant.now(), missing)
        } finally {
            part.deleteRecursively()
        }
        val prefs = context.getSharedPreferences("routine_alarms", Context.MODE_PRIVATE)
        val armed = requireNotNull(RoutineTiming.Armed.parse(prefs.getString("707", null)))
        assertEquals(RoutineTiming.COMPUTE, armed.phase)
        assertEquals(Routines.anchorEpoch(day, r.anchorMinutes) - RoutineTiming.COMPUTE_LEAD_SECONDS, armed.atEpoch)
    }

    @Test
    fun `una routine rovinata nel file non sveglia il telefono ogni minuto`() {
        val store = Routines(context)
        store.add(morning())
        RoutineScheduler.rescheduleAll(context)
        val prefs = context.getSharedPreferences("routine_alarms", Context.MODE_PRIVATE)
        val first = requireNotNull(RoutineTiming.Armed.parse(prefs.getString("707", null)))
        val day = requireNotNull(first.day)
        for (broken in listOf("non JSON", """[{"id":707}]""")) {
            File(context.filesDir, "routines.json").writeText(broken)
            RoutineScheduler.markFired(context, 707L, first.phase, day)
            val fired = prefs.getString("707", null)
            assertNull(RoutineScheduler.readForAlarm(context, store, 707L, first.phase, day))
            assertEquals("Nessun nuovo tentativo", fired, prefs.getString("707", null))
        }
    }

    @Test
    fun `la lettura fallita o parziale non disarma le routine e lo scatto si riprova`() {
        val store = Routines(context)
        val r = morning()
        store.add(r)
        RoutineScheduler.rescheduleAll(context)
        val file = File(context.filesDir, "routines.json")
        val bytes = file.readBytes()
        val prefs = context.getSharedPreferences("routine_alarms", Context.MODE_PRIVATE)
        val first = requireNotNull(RoutineTiming.Armed.parse(prefs.getString("707", null)))
        file.writeText("[{}]")
        RoutineScheduler.rescheduleChanged(context)
        assertEquals(first.format(), prefs.getString("707", null))
        assertTrue(file.delete())
        assertTrue(file.mkdir())
        try {
            RoutineScheduler.rescheduleAll(context)
            assertEquals(first.format(), prefs.getString("707", null))
            val day = requireNotNull(first.day)
            val now = Instant.now().epochSecond
            RoutineScheduler.markFired(context, r.id, first.phase, day)
            assertNull(RoutineScheduler.readForAlarm(context, store, r.id, first.phase, day))
            val retry = requireNotNull(RoutineTiming.Armed.parse(prefs.getString("707", null)))
            assertEquals(0L, retry.firedEpoch)
            assertEquals(first.phase, retry.phase)
            assertTrue(retry.atEpoch in (now + 60)..(Instant.now().epochSecond + 60))
        } finally {
            file.delete()
            file.writeBytes(bytes)
        }
        assertNotNull(RoutineScheduler.readForAlarm(context, store, r.id, first.phase, requireNotNull(first.day)))
        store.remove(r.id)
        RoutineScheduler.rescheduleChanged(context)
        assertFalse(prefs.contains("707"))
    }

    @Test
    fun `una routine cambiata da un altro telefono non fa tornare gli avvisi gia' tolti delle altre`() {
        fun routine(id: Long, label: String, minutes: Int) = Routines.Routine(
            id = id, label = label, fromLat = 43.7, fromLon = 11.2, toLat = 43.8, toLon = 11.3, toName = "Careggi",
            days = setOf(1, 2, 3, 4, 5, 6, 7), anchor = "depart", anchorMinutes = minutes, enabled = true,
        )
        val store = Routines(context)
        val prefs = context.getSharedPreferences("routine_alarms", Context.MODE_PRIVATE)
        store.replaceAll(listOf(routine(1, "Scuola", 480), routine(2, "Lavoro", 540), routine(3, "Sport", 600)))
        RoutineScheduler.rescheduleAll(context)
        for (id in 1L..3L) prefs.edit().putLong("notified:$id", 20_000L).commit()
        val armed = (1L..3L).associateWith { prefs.getString(it.toString(), null) }
        assertTrue(armed.values.all { it != null })

        // Da remoto: la 1 cambia solo nome, la 2 cambia ora, la 3 sparisce, la 4 e' nuova.
        store.replaceAll(listOf(routine(1, "Universita'", 480), routine(2, "Lavoro", 555), routine(4, "Nonna", 660)))
        RoutineScheduler.rescheduleChanged(context)

        assertEquals("L'avviso gia' dato resta ricordato", 20_000L, prefs.getLong("notified:1", -1L))
        assertEquals("La sveglia gia' armata non si tocca", armed[1L], prefs.getString("1", null))
        assertFalse("Con un'ora nuova l'avviso va ridato", prefs.contains("notified:2"))
        // Si guarda la firma e non la sveglia: fra le 8:30 e le 8:59 le nove e le nove e un quarto
        // danno tutt'e due "fra cinque secondi", cioe' la stessa.
        assertNotNull(prefs.getString("2", null))
        assertTrue(prefs.getString("signature:2", null)!!.startsWith("depart|555|"))
        assertFalse(prefs.contains("3"))
        assertFalse(prefs.contains("notified:3"))
        assertNotNull(prefs.getString("4", null))
        RoutineScheduler.cancelAll(context)
    }

    /**
     * L'avviso della routine passa da `FluidNotify` (R36, FT-01): la rifinitura
     * non risuona (`onlyAlertOnce`) e la regola "non resuscitare l'avviso tolto"
     * chiede all'engine se e' ancora in tendina (R37, FT-03).
     */
    @Test
    fun `avviso routine pubblicato da FluidNotify si riconosce in tendina e non risuona alla rifinitura`() {
        val notify = FluidNotify.get(context)
        val nm = context.getSystemService(NotificationManager::class.java)
        val routineId = 1_733_650_000_012L
        val day = java.time.LocalDate.of(2026, 12, 8)

        assertFalse(TransitNotify.routineOnScreen(FluidNotify.get(context), nm.activeNotifications.toList(), routineId))

        assertTrue(
            notify.post(TransitNotify.routineMessage(routineId, day, "Esci tra 12 min — Lavoro", "Esci alle 07:13", onlyAlertOnce = true))
                .posted,
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        val active = nm.activeNotifications.toList()
        assertTrue("L'avviso di FluidNotify deve risultare in tendina", TransitNotify.routineOnScreen(FluidNotify.get(context), active, routineId))
        val sbn = active.single { it.notification.channelId == TransitNotify.ChannelRoutine.id }
        assertTrue(
            "La rifinitura deve aggiornare senza suonare di nuovo",
            sbn.notification.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0,
        )
        val open = Shadows.shadowOf(sbn.notification.contentIntent).savedIntent
        assertEquals(
            "Il tocco apre il viaggio di quel giorno",
            dev.antigravity.fluidtransit.ui.nav.Deeplink.journey(routineId, day.toEpochDay()),
            open.dataString,
        )
        // Un'altra routine il cui id finisce con le stesse cifre non si confonde.
        assertFalse(TransitNotify.routineOnScreen(FluidNotify.get(context), active, 12L))

        // La cancellazione della routine (pausa, eliminazione) la toglie davvero.
        notify.cancel(TransitNotify.routineMessageId(routineId))
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(TransitNotify.routineOnScreen(FluidNotify.get(context), nm.activeNotifications.toList(), routineId))
    }

    @Test
    fun `avviso routine della 2_0_0 si riconosce e si toglie, un altro canale con lo stesso id no`() {
        val nm = context.getSystemService(NotificationManager::class.java)
        val routineId = 4_242L
        fun legacy(channel: String) = androidx.core.app.NotificationCompat.Builder(context, channel)
            .setSmallIcon(android.R.drawable.ic_menu_directions)
            .setContentTitle("Esci tra 25 min — Scuola")
            .build()

        nm.notify(routineId.toInt(), legacy(TransitNotify.ChannelNavInfo.id))
        assertFalse(
            "Una notifica di un altro canale con lo stesso numero non e' l'avviso della routine",
            TransitNotify.routineOnScreen(FluidNotify.get(context), nm.activeNotifications.toList(), routineId),
        )
        TransitNotify.cancelLegacyRoutine(nm, nm.activeNotifications.toList(), routineId)
        assertNotNull("E non va tolta", Shadows.shadowOf(nm).getNotification(routineId.toInt()))

        nm.notify(routineId.toInt(), legacy(TransitNotify.ChannelRoutine.id))
        assertTrue(TransitNotify.routineOnScreen(FluidNotify.get(context), nm.activeNotifications.toList(), routineId))
        TransitNotify.cancelLegacyRoutine(nm, nm.activeNotifications.toList(), routineId)
        assertFalse(TransitNotify.routineOnScreen(FluidNotify.get(context), nm.activeNotifications.toList(), routineId))
    }
}
