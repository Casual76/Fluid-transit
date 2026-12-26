package dev.antigravity.fluidtransit.ui

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.antigravity.fluidengine.diagnostics.FluidDiagnosticsConsentPrompt
import dev.antigravity.fluidengine.diagnostics.FluidDiagnosticsDataPage
import dev.antigravity.fluidengine.diagnostics.FluidDiagnosticsLabels
import dev.antigravity.fluidengine.diagnostics.FluidDiagnosticsPage
import dev.antigravity.fluidengine.feedback.FluidFeedbackConfig
import dev.antigravity.fluidengine.feedback.FluidFeedbackGitHub
import dev.antigravity.fluidengine.feedback.FluidFeedbackHost
import dev.antigravity.fluidengine.feedback.FluidFeedbackLabels
import dev.antigravity.fluidengine.feedback.rememberFluidFeedbackState
import dev.antigravity.fluidengine.foundation.FluidLanguage
import dev.antigravity.fluidengine.notify.FluidNotify
import dev.antigravity.fluidengine.ui.fluid.FluidFloatingTabBar
import dev.antigravity.fluidengine.ui.fluid.FluidFloatingTabBarDefaults
import dev.antigravity.fluidengine.ui.fluid.FluidFloatingTabBarInlineBehavior
import dev.antigravity.fluidengine.ui.fluid.FluidGlassModalHost
import dev.antigravity.fluidengine.ui.fluid.FluidNotificationHealthPage
import dev.antigravity.fluidengine.ui.fluid.FluidNotificationHost
import dev.antigravity.fluidengine.ui.fluid.FluidNotificationSettingsPage
import dev.antigravity.fluidengine.ui.fluid.FluidScrollToTopBus
import dev.antigravity.fluidengine.ui.fluid.FluidSelectHost
import dev.antigravity.fluidengine.ui.fluid.share.FluidShareLabels
import dev.antigravity.fluidengine.ui.fluid.FluidTabBadge
import dev.antigravity.fluidengine.ui.fluid.FluidTabItem
import dev.antigravity.fluidengine.ui.fluid.FluidUpcomingRemindersPage
import dev.antigravity.fluidengine.ui.fluid.LocalFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.LocalFluidNotificationHostState
import dev.antigravity.fluidengine.ui.fluid.ProvideFluidChrome
import dev.antigravity.fluidengine.ui.fluid.activity.FluidActivityHost
import dev.antigravity.fluidengine.ui.fluid.fluidGlassModalObscured
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Map
import dev.antigravity.fluidengine.ui.fluid.icons.Settings
import dev.antigravity.fluidengine.ui.fluid.icons.Star
import dev.antigravity.fluidengine.ui.fluid.icons.WbSunny
import dev.antigravity.fluidengine.ui.fluid.rememberFluidChromeController
import dev.antigravity.fluidengine.ui.fluid.rememberFluidFloatingTabBarScrollConnection
import dev.antigravity.fluidengine.ui.fluid.rememberFluidGlassModalHostState
import dev.antigravity.fluidengine.ui.fluid.rememberFluidNotificationHostState
import dev.antigravity.fluidengine.ui.fluid.rememberFluidSelectHostState
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.antigravity.fluidengine.ui.fluidphysics.FluidMorphMenuHost
import dev.antigravity.fluidengine.ui.fluidphysics.LocalFluidMorphMenuState
import dev.antigravity.fluidengine.ui.fluidphysics.rememberFluidMorphMenuState
import dev.antigravity.fluidengine.ui.page.FluidBackSwipe
import dev.antigravity.fluidengine.ui.page.FluidPageHost
import dev.antigravity.fluidengine.ui.page.FluidPageTransition
import dev.antigravity.fluidengine.ui.page.FluidTabPages
import dev.antigravity.fluidtransit.FluidTransitApp
import dev.antigravity.fluidtransit.data.bundle.BundleManager.BundleState
import dev.antigravity.fluidtransit.data.notify.TransitNotify
import dev.antigravity.fluidtransit.data.rt.GtfsRtLite
import dev.antigravity.fluidtransit.routing.AlertText
import dev.antigravity.fluidtransit.ui.favorites.FavoritesTab
import dev.antigravity.fluidtransit.ui.map.MapIntent
import dev.antigravity.fluidtransit.ui.map.MapPrefs
import dev.antigravity.fluidtransit.ui.map.MapScreen
import dev.antigravity.fluidtransit.ui.map.directMapIntent
import dev.antigravity.fluidtransit.ui.nav.Deeplink
import dev.antigravity.fluidtransit.ui.nav.NavCardAnnouncements
import dev.antigravity.fluidtransit.ui.settings.DataStatusScreen
import dev.antigravity.fluidtransit.ui.settings.SettingsTab
import dev.antigravity.fluidtransit.ui.today.TodayTab
import dev.antigravity.fluidtransit.ui.welcome.WelcomeScreen
import java.time.Instant
import kotlinx.coroutines.delay

internal const val RouteMap = "map"
internal const val RouteToday = "today"
internal const val RouteFavorites = "favorites"
internal const val RouteSettings = "settings"

/**
 * Radice delle quattro schede nella pila di [FluidPageHost]: tiene vive tutte le
 * schede tramite [FluidTabPages] mentre le schermate di dettaglio ([RouteDataStatus],
 * [RouteAlerts]) vi si impilano sopra con il back-swipe.
 */
internal const val RouteTabsRoot = "tabs-root"

/**
 * Lo stato dei dati: non e' una scheda, sta sopra a quella che c'e'.
 *
 * Era un `if` dentro Impostazioni, quindi non aveva nome e non si poteva
 * raggiungere da nessun'altra parte — ne' da un deep link, ne' dalla capsula
 * "Bus live non disponibili" che di quello parla.
 */
internal const val RouteDataStatus = "data-status"

/** Gli avvisi di servizio: come lo stato dei dati, sopra la scheda che c'e'. */
internal const val RouteAlerts = "alerts"

/** Le pagine del centro notifiche (`engine-notify` + `engine-ui`), impilate sopra Impostazioni. */
internal const val RouteNotifications = "notifications"
internal const val RouteUpcomingReminders = "notifications-upcoming"
internal const val RouteNotificationHealth = "notifications-health"

/** La vetrina dei widget sulla Home (`engine-widget` 4.0), impilata sopra Impostazioni. */
internal const val RouteWidgets = "widgets"

/** La pagina dei dati di diagnostica sul telefono (`engine-diagnostics`, D-04). */
internal const val RouteDiagnosticsData = "diagnostics-data"

/**
 * Conta solo gli avvisi ATTIVI adesso che toccano almeno una delle linee
 * preferite dell'utente (`mine`): esclude sia gli avvisi futuri sia quelli
 * generici di rete senza linee dichiarate.
 */
internal fun countActivePersonalAlerts(
    alerts: List<GtfsRtLite.RtAlert>,
    mine: Set<Long>,
    nowEpoch: Long,
): Int {
    if (mine.isEmpty() || alerts.isEmpty()) return 0
    return alerts.count { a ->
        a.routeHashes.any { it in mine } && AlertText.active(a.startEpoch, a.endEpoch, nowEpoch)
    }
}

/** Le quattro schede della pillola in basso (sempre in basso, anche su tablet: D-05). */
internal fun shellTabs(todayAlertCount: Int = 0): List<FluidTabItem> = listOf(
    FluidTabItem(
        route = RouteMap,
        label = "Mappa",
        icon = FluidIcons.Map,
        filledIcon = FluidIcons.Filled.Map,
    ),
    FluidTabItem(
        route = RouteToday,
        label = "Oggi",
        icon = FluidIcons.WbSunny,
        filledIcon = FluidIcons.Filled.WbSunny,
        badge = if (todayAlertCount > 0) {
            FluidTabBadge(
                count = todayAlertCount,
                contentDescription = if (todayAlertCount == 1) "1 avviso sulle tue linee" else "$todayAlertCount avvisi sulle tue linee",
            )
        } else {
            null
        },
    ),
    FluidTabItem(
        route = RouteFavorites,
        label = "Preferiti",
        icon = FluidIcons.Star,
        filledIcon = FluidIcons.Filled.Star,
    ),
    FluidTabItem(
        route = RouteSettings,
        label = "Impostazioni",
        icon = FluidIcons.Settings,
        filledIcon = FluidIcons.Filled.Settings,
    ),
)

/** L'ordine delle schede nella barra. */
internal val TabRoutes = listOf(RouteMap, RouteToday, RouteFavorites, RouteSettings)

/**
 * La pila delle pagine in [FluidPageHost]: la radice [RouteTabsRoot] (che ospita
 * tutte e quattro le schede vive in [FluidTabPages]), e sopra di lei — se ci sono —
 * le schermate di dettaglio (stato dei dati, avvisi, centro notifiche e sottopagine).
 * Le schede non si impilano mai l'una sull'altra: cambiare scheda non tocca la pila e
 * il tasto Indietro non e' una cronologia.
 */
internal fun pageHostStack(above: String?): List<String> = listOfNotNull(RouteTabsRoot, above)

internal fun pageHostStack(details: List<String>): List<String> =
    if (details.isEmpty()) listOf(RouteTabsRoot) else listOf(RouteTabsRoot) + details

/**
 * Nome diagnostico della pagina realmente davanti (F8.24 / JankStats).
 *
 * Vive in un solo punto della shell (`AppShell`) e non dentro le singole schede di
 * [FluidTabPages]: poiche' [FluidTabPages] mantiene composte le schede gia' visitate,
 * chiamare [FluidDiagnosticsPage] dentro ciascuna scheda lascerebbe l'ultima visitata in cima
 * allo stack anche tornando su Mappa. Qui invece [FluidDiagnosticsPage] si aggiorna a ogni
 * cambio di scheda o dettaglio.
 */
internal fun diagnosticsPageFor(route: String, topDetail: String?): String = when (topDetail) {
    RouteDataStatus -> "stato_dati"
    RouteAlerts -> "avvisi"
    RouteNotifications -> "notifiche"
    RouteUpcomingReminders -> "notifiche_in_arrivo"
    RouteNotificationHealth -> "notifiche_salute"
    RouteWidgets -> "widget"
    RouteDiagnosticsData -> "diagnostica"
    else -> when (route) {
        RouteToday -> "oggi"
        RouteFavorites -> "preferiti"
        RouteSettings -> "impostazioni"
        else -> "mappa"
    }
}

/**
 * La radice: benvenuto finche' il bundle non c'e', poi la shell.
 *
 * Il passaggio e' automatico - deciso cosi': appena gli orari sono pronti
 * l'app entra, senza chiedere altro. Il Crossfade evita lo stacco secco.
 */
@Composable
fun AppRoot(app: FluidTransitApp) {
    val bundleState by app.bundleManager.state.collectAsStateWithLifecycle()

    Crossfade(targetState = bundleState is BundleState.Ready, label = "root") { ready ->
        if (ready) FreshAfterWipe { AppShell(app) } else WelcomeScreen(app.bundleManager, bundleState)
    }
}

/**
 * Dopo un'uscita da remoto le schermate aperte ripartono da zero.
 *
 * Cancellare i file non basta: visto sull'emulatore il 26/12/2026, con la mappa davanti la ricerca mostrava
 * ancora l'ultima fermata cercata, che nel file non c'era piu', e la mappa restava su quel punto. Le tiene in
 * memoria la schermata, insieme alla scheda aperta e ai campi del pianificatore.
 *
 * Il numero delle uscite sta sul disco e non in memoria perche' Android conserva lo stato di una schermata
 * anche quando chiude l'app: riaprendola, tornerebbe tutto. Con un numero diverso quello stato non e' piu' suo.
 */
@Composable
internal fun FreshAfterWipe(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { MapPrefs(context) }
    var wipes by remember(prefs) { mutableIntStateOf(prefs.wipes) }
    DisposableEffect(prefs) {
        val listening = prefs.onWiped { wipes = prefs.wipes }
        // Un'uscita arrivata fra la prima lettura e qui.
        wipes = prefs.wipes
        onDispose { listening.close() }
    }
    key(wipes) { content() }
}

/**
 * La shell dell'app: schede vive in [FluidTabPages] + pila delle schermate di
 * dettaglio in [FluidPageHost] + pillola fluttuante sempre in basso (D-05), con
 * tutti gli host Liquid Glass 4.0 (modali, menu morph, select gooey, notifiche)
 * alla radice sullo stesso backdrop attivo.
 */
@Composable
private fun AppShell(app: FluidTransitApp) {
    var route by rememberSaveable { mutableStateOf(RouteMap) }

    /** Pila delle schermate sopra le schede (stato dei dati, avvisi, centro notifiche). */
    var detailPath by rememberSaveable { mutableStateOf("") }
    val detailStack = remember(detailPath) {
        if (detailPath.isEmpty()) emptyList() else detailPath.split('|')
    }
    val activeDiagnosticsPage = remember(route, detailStack) {
        diagnosticsPageFor(route, detailStack.lastOrNull())
    }
    FluidDiagnosticsPage(activeDiagnosticsPage)
    fun setSingleDetail(target: String?) {
        detailPath = target.orEmpty()
    }
    fun pushDetail(target: String) {
        if (detailStack.lastOrNull() != target) {
            detailPath = (detailStack + target).joinToString("|")
        }
    }
    fun popDetail() {
        detailPath = detailStack.dropLast(1).joinToString("|")
    }

    // Avvisi attivi sulle linee preferite, calcolati alla radice della shell:
    // cosi' il badge su Oggi e' subito aggiornato anche prima di aprire la scheda
    // Oggi e non si congela quando si resta su Mappa, Preferiti o Impostazioni.
    val bundleState by app.bundleManager.state.collectAsStateWithLifecycle()
    val ready = bundleState as? BundleState.Ready
    val favVersion by app.favorites.version.collectAsStateWithLifecycle()
    val mine = remember(favVersion, ready?.buildId) {
        val reader = ready?.reader
        val stopIndexes = if (reader == null) {
            emptyList()
        } else {
            app.favorites.stops().mapNotNull { fav ->
                fav.idHashHex.toULongOrNull(16)?.toLong()
                    ?.let { reader.findStopByIdHash(it) }
                    ?.takeIf { it >= 0 }
            }
        }
        dev.antigravity.fluidtransit.data.favorites.MyRoutes.hashes(
            reader = reader,
            starredRoutes = app.favorites.routes()
                .mapNotNull { it.idHashHex.toULongOrNull(16)?.toLong() }
                .toSet(),
            starredStops = stopIndexes,
        )
    }
    var rawAlerts by remember { mutableStateOf<List<GtfsRtLite.RtAlert>>(emptyList()) }
    val shellLifecycle = LocalLifecycleOwner.current
    LaunchedEffect(mine.isNotEmpty()) {
        if (mine.isEmpty()) {
            rawAlerts = emptyList()
            return@LaunchedEffect
        }
        shellLifecycle.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                app.realtime.fetchAlertsOrNull(force = false)?.let { rawAlerts = it }
                delay(dev.antigravity.fluidtransit.data.rt.RealtimeClient.ALERTS_POLL_MS)
            }
        }
    }
    val clock = remember { dev.antigravity.fluidtransit.data.time.UiClock.ticks() }
    val nowEpoch by clock.collectAsStateWithLifecycle(initialValue = Instant.now().epochSecond)
    val todayAlertCount = remember(rawAlerts, mine, nowEpoch) {
        countActivePersonalAlerts(rawAlerts, mine, nowEpoch)
    }

    // Pillola di attivita' in-app (`FluidActivityHost`): quando c'e' un viaggio
    // in corso e la Mappa non e' davanti, il viaggio vive nella barra di vetro
    // delle altre schede/pagine con tocco per tornare subito sulla Mappa o Termina.
    val navState by app.navigation.state.collectAsStateWithLifecycle()
    val navPlan by app.navigation.plan.collectAsStateWithLifecycle()
    LaunchedEffect(navState, navPlan, route, detailStack) {
        val currentNav = navState
        if (currentNav != null && (route != RouteMap || detailStack.isNotEmpty())) {
            app.activities.publish(
                TransitNotify.tripActivity(
                    plan = navPlan,
                    state = currentNav,
                    onOpen = {
                        setSingleDetail(null)
                        route = RouteMap
                    },
                    onStop = { app.navigation.stop(app) },
                ),
            )
        } else {
            app.activities.remove(TransitNotify.LIVE_NAV_ID)
        }
    }

    // La modalita' linea della mappa prende il posto della tab bar: quando
    // il suo pannello ridotto e' giu', la barra si sfila con lui.
    var mapHidesTabBar by remember { mutableStateOf(false) }

    // Le richieste alla mappa dalle altre schede: si cambia scheda e la
    // mappa consuma l'intento appena pronta.
    var mapIntent by remember {
        mutableStateOf<MapIntent?>(null)
    }
    val openOnMap: (MapIntent) -> Unit = {
        mapIntent = it
        setSingleDetail(null)
        route = RouteMap
    }

    // L'indirizzo con cui l'app e' stata aperta, tradotto in una schermata.
    // Si consuma qui e non in MainActivity perche' e' qui che si sa cosa
    // c'e' — le schede, la mappa, il pianificatore.
    val pendingLink by app.pendingLink.collectAsStateWithLifecycle()
    LaunchedEffect(pendingLink) {
        when (val link = pendingLink) {
            null -> return@LaunchedEffect
            is Deeplink.Journey -> {
                // Il viaggio di una routine: la notifica dice "esci alle
                // 8:12", e toccarla deve mostrare *quel* viaggio, non la
                // mappa da cui ricostruirlo a mano.
                val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    app.routines.list().firstOrNull { it.id == link.routineId }
                }
                if (r != null) {
                    openOnMap(
                        dev.antigravity.fluidtransit.data.routines.Routines
                            .journeyIntent(
                                r,
                                Instant.now().epochSecond,
                                link.epochDay?.let { runCatching { java.time.LocalDate.ofEpochDay(it) }.getOrNull() },
                            ),
                    )
                }
            }
            Deeplink.Today -> {
                setSingleDetail(null)
                route = RouteToday
            }
            Deeplink.DataStatus -> {
                setSingleDetail(RouteDataStatus)
            }
            Deeplink.Alerts -> {
                setSingleDetail(RouteAlerts)
            }
            else -> link.directMapIntent()?.let(openOnMap)
        }
        app.pendingLink.value = null
    }

    /**
     * Indietro: una regola sola, sempre la stessa.
     *
     * Chiude cio' che sta sopra le schede; se non c'e' niente sopra, torna
     * alla Mappa; dalla Mappa esce. Prima usciva e basta — da Oggi, da
     * Preferiti, da Impostazioni: il tasto Indietro chiudeva l'app, e per
     * tornare alla mappa bisognava riaprirla.
     *
     * Non e' una cronologia delle schede visitate, ed e' deliberato: una
     * cronologia fa cose diverse a seconda di come sei arrivato, ed e'
     * esattamente il genere di cosa che si impara a non fidarsi. Qui la
     * frase e' una: Indietro riporta alla mappa, e dalla mappa si esce.
     *
     * La prima meta' ("chiude cio' che sta sopra") e' dell'host delle pagine:
     * il suo back, dal dito o dal sistema, accorcia la pila e chiama `onBack`.
     * Resta qui la seconda: da una scheda si torna alla Mappa, che non e' una
     * pagina sopra ma la scheda principale di [FluidTabPages].
     *
     * I pannelli della mappa, la ricerca e il pianificatore registrano i
     * loro BackHandler piu' internamente e quindi vincono su questo finche'
     * sono aperti: Indietro li chiude uno alla volta, e solo quando non c'e'
     * piu' niente da chiudere arriva qui.
     */
    androidx.activity.compose.BackHandler(enabled = detailStack.isEmpty() && route != RouteMap) {
        route = RouteMap
    }

    val chromeController = rememberFluidChromeController()
    val scrollToTop = remember { FluidScrollToTopBus() }
    val modalHost = rememberFluidGlassModalHostState()
    val morphMenu = rememberFluidMorphMenuState()
    val notificationHost = rememberFluidNotificationHostState()
    val selectHost = rememberFluidSelectHostState()
    val fallbackBackdrop = rememberGlassBackdrop()
    // La barra non si ripiega scorrendo, come la barra di sempre: la connessione c'e' (la barra la
    // vuole) ma non e' collegata a nessuno scorrimento, e `Never` lo dice. Ripiegarsi e' una scelta
    // d'aspetto, e non e' stata fatta.
    val tabBarScroll = rememberFluidFloatingTabBarScrollConnection(
        inlineBehavior = FluidFloatingTabBarInlineBehavior.Never,
    )

    // La mappa e' un AndroidView (TextureView) e non passa dal registro dei
    // FluidScreen: il suo backdrop si crea qui e si consegna sia alla schermata
    // (che lo riempie) sia alla tab bar (che lo rifrange) quando la Mappa e' davanti.
    val mapBackdrop = rememberGlassBackdrop()
    val backdrop = if (detailStack.isEmpty() && route == RouteMap) {
        mapBackdrop
    } else {
        chromeController.activeBackdrop.value ?: fallbackBackdrop
    }

    val tabs = remember(todayAlertCount) { shellTabs(todayAlertCount) }
    val pageStack = remember(detailStack) { pageHostStack(detailStack) }
    val feedbackState = rememberFluidFeedbackState(
        config = FluidFeedbackConfig(
            appName = "Fluid Transit",
            github = FluidFeedbackGitHub(owner = "Casual76", repo = "Fluid-transit"),
        ),
    )

    CompositionLocalProvider(
        LocalFluidGlassModalHostState provides modalHost,
        LocalFluidMorphMenuState provides morphMenu,
        LocalFluidNotificationHostState provides notificationHost,
    ) {
        FluidFeedbackHost(
            state = feedbackState,
            labels = FluidFeedbackLabels.of(FluidLanguage.Italian),
            shareLabels = FluidShareLabels.of(FluidLanguage.Italian),
        ) {
            FluidActivityHost(state = app.activities) {
                FluidSelectHost(
                    state = selectHost,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        ProvideFluidChrome(
                            controller = chromeController,
                            bottomInset = FluidFloatingTabBarDefaults.ContentInset,
                            scrollToTop = scrollToTop,
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .fluidGlassModalObscured(),
                            ) {
                                // Le pagine dell'engine: opache, da destra, con il back che segue il dito.
                                // La radice [RouteTabsRoot] tiene vive tutte le schede in [FluidTabPages]
                                // (quelle nascoste col ciclo di vita fermo a CREATED); lo stato dei dati,
                                // gli avvisi e il centro notifiche si aprono sopra e si chiudono col dito.
                                FluidPageHost(
                                    stack = pageStack,
                                    onBack = ::popDetail,
                                    modifier = Modifier.fillMaxSize(),
                                    transition = { FluidPageTransition.Slide },
                                    // La mappa ha il pan orizzontale e la vetrina widget ha il pager
                                    // orizzontale delle taglie: su entrambe il back parte solo dal bordo,
                                    // cosi' sfogliare le taglie o spostare la mappa non chiude la pagina.
                                    backSwipe = { page ->
                                        if ((page == RouteTabsRoot && route == RouteMap) || page == RouteWidgets) {
                                            FluidBackSwipe.EdgeOnly
                                        } else {
                                            FluidBackSwipe.Anywhere
                                        }
                                    },
                                ) { page ->
                                    when (page) {
                                        RouteDataStatus -> DataStatusScreen(app, onBack = ::popDetail)

                                        RouteAlerts ->
                                            dev.antigravity.fluidtransit.ui.alerts.AlertsScreen(
                                                app,
                                                onBack = ::popDetail,
                                            )

                                        RouteNotifications -> {
                                            FluidNotificationSettingsPage(
                                                center = FluidNotify.get(app).center,
                                                onBack = ::popDetail,
                                                onOpenUpcoming = { pushDetail(RouteUpcomingReminders) },
                                                onOpenHealth = { pushDetail(RouteNotificationHealth) },
                                            )
                                        }

                                        RouteUpcomingReminders -> {
                                            FluidUpcomingRemindersPage(
                                                center = FluidNotify.get(app).center,
                                                onBack = ::popDetail,
                                            )
                                        }

                                        RouteNotificationHealth -> {
                                            FluidNotificationHealthPage(
                                                center = FluidNotify.get(app).center,
                                                onBack = ::popDetail,
                                            )
                                        }

                                        RouteWidgets -> dev.antigravity.fluidtransit.ui.widget.WidgetsShowcaseScreen(
                                            app = app,
                                            onBack = ::popDetail,
                                        )

                                        RouteDiagnosticsData -> {
                                            val diag = app.diagnostics
                                            if (diag != null) {
                                                FluidDiagnosticsDataPage(
                                                    diagnostics = diag,
                                                    onBack = ::popDetail,
                                                    labels = FluidDiagnosticsLabels.of(FluidLanguage.Italian),
                                                )
                                            } else {
                                                LaunchedEffect(Unit) { popDetail() }
                                            }
                                        }

                                        // Cambio in un fotogramma (comportamento di serie F8.58, senza
                                        // `step` laterale): la Mappa passa direttamente Shown -> Handover
                                        // -> Hidden restando sempre sospesa a CREATED una volta ceduta la
                                        // scheda, senza rimbalzi PAUSE/STOP -> START/RESUME sulla MapView.
                                        else -> FluidTabPages(
                                            selected = route,
                                            modifier = Modifier.fillMaxSize(),
                                        ) { tab ->
                                            when (tab) {
                                                RouteToday -> TodayTab(
                                                    app = app,
                                                    onOpenOnMap = openOnMap,
                                                    onOpenAlerts = { setSingleDetail(RouteAlerts) },
                                                    onOpenDataStatus = { setSingleDetail(RouteDataStatus) },
                                                )

                                                RouteFavorites -> FavoritesTab(app, onOpenOnMap = openOnMap)

                                                RouteSettings -> SettingsTab(
                                                    app = app,
                                                    onOpenDataStatus = { setSingleDetail(RouteDataStatus) },
                                                    onOpenNotifications = { setSingleDetail(RouteNotifications) },
                                                    onOpenWidgets = { setSingleDetail(RouteWidgets) },
                                                    onOpenDiagnosticsData = { setSingleDetail(RouteDiagnosticsData) },
                                                )

                                                else -> MapScreen(
                                                    app = app,
                                                    backdrop = mapBackdrop,
                                                    onTabBarHidden = { mapHidesTabBar = it },
                                                    intent = mapIntent,
                                                    onIntentConsumed = { mapIntent = null },
                                                    onOpenDataStatus = { setSingleDetail(RouteDataStatus) },
                                                    onOpenAlerts = { setSingleDetail(RouteAlerts) },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Piccolo scarto e dissolvenza, non lo scivolone intero: il mini
                        // della linea siede nello stesso posto con la stessa altezza, e
                        // questo incrocio morbido e' cio' che fa leggere il ritorno della
                        // barra come una trasformazione della stessa capsula.
                        // Pillola fluttuante sempre in basso, anche su tablet >= 600 dp (D-05).
                        androidx.compose.animation.AnimatedVisibility(
                            visible = detailStack.isEmpty() && !(route == RouteMap && mapHidesTabBar),
                            enter = androidx.compose.animation.slideInVertically(initialOffsetY = { it / 3 }) +
                                androidx.compose.animation.fadeIn(),
                            exit = androidx.compose.animation.slideOutVertically(targetOffsetY = { it / 3 }) +
                                androidx.compose.animation.fadeOut(),
                            modifier = Modifier.align(Alignment.BottomCenter),
                        ) {
                            Box(
                                modifier = Modifier
                                    .navigationBarsPadding()
                                    .padding(
                                        horizontal = FluidFloatingTabBarDefaults.HorizontalMargin,
                                        vertical = FluidFloatingTabBarDefaults.BottomMargin,
                                    ),
                            ) {
                                FluidFloatingTabBar(
                                    items = tabs,
                                    selectedRoute = route,
                                    onSelect = {
                                        setSingleDetail(null)
                                        route = it.route
                                    },
                                    onReselect = { scrollToTop.request() },
                                    scrollConnection = tabBarScroll,
                                    backdrop = backdrop,
                                )
                            }
                        }

                        // Sopra la tab bar, alla radice: un pop-up su cui la capsula di
                        // navigazione puo' galleggiare non e' un modale. Qui vivono modali,
                        // menu morph e notifiche (con Undo in basso F8.106).
                        FluidGlassModalHost(state = modalHost, backdrop = backdrop)
                        FluidMorphMenuHost(state = morphMenu, backdrop = backdrop)
                        NavCardAnnouncements(
                            app.navigation, navState,
                            mapVisible = route == RouteMap && detailStack.isEmpty(),
                            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding(),
                        )
                        FluidNotificationHost(
                            state = notificationHost,
                            backdrop = backdrop,
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                    }
                }
            }
        }
        // Foglio del consenso diagnostica: chiesto una volta sola, dopo la benvenuta (D-04).
        app.diagnostics?.let { diag ->
            FluidDiagnosticsConsentPrompt(
                diagnostics = diag,
                labels = FluidDiagnosticsLabels.of(FluidLanguage.Italian),
            )
        }
    }
}
