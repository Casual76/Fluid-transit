package dev.antigravity.fluidtransit.ui.map

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.antigravity.fluidengine.ui.fluid.ContinuousCornerShape
import dev.antigravity.fluidengine.ui.fluid.FluidCapsuleShape
import dev.antigravity.fluidengine.ui.fluid.FluidFloatingTabBarDefaults
import dev.antigravity.fluidengine.ui.fluid.FluidNotification
import dev.antigravity.fluidengine.ui.fluid.FluidNotificationHostState
import dev.antigravity.fluidengine.ui.fluid.FluidNotificationTone
import dev.antigravity.fluidengine.ui.fluid.FluidRadius
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidtransit.FluidTransitApp
import dev.antigravity.fluidtransit.routing.DepartureBoard
import dev.antigravity.fluidtransit.data.nav.NavPlan
import dev.antigravity.fluidtransit.data.routines.Routines
import dev.antigravity.fluidtransit.data.store.SaveResult
import dev.antigravity.fluidtransit.data.time.UiClock
import dev.antigravity.fluidtransit.routing.BundleReader
import dev.antigravity.fluidtransit.routing.Coverage
import dev.antigravity.fluidtransit.routing.DaysText
import dev.antigravity.fluidtransit.routing.NextDeparture
import dev.antigravity.fluidtransit.routing.Times
import dev.antigravity.fluidtransit.ui.common.WhyThisNumberPortal
import dev.antigravity.fluidtransit.ui.common.savedOrWarn
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * L'unico pannello dal basso della mappa: fermata, linea, linea ridotta, corsa,
 * dintorni, luogo, itinerari e dettaglio del viaggio, piu' il pop-up
 * "Perche' questo numero". Il passaggio fra i diversi stati e' un morphing
 * della stessa superficie di vetro (`BottomGlassPanel`); in modalita' linea il
 * pannello prende il posto della tab bar.
 */
@Composable
internal fun MapBottomPanels(
    app: FluidTransitApp,
    backdrop: GlassBackdropState,
    controller: TransitMapController,
    reader: BundleReader?,
    panel: Panel?,
    placeEditing: Boolean,
    routeInfo: RouteInfo?,
    routeDirection: Int,
    routeFailedFor: Int?,
    tripInfo: TripInfo?,
    tripFailedFor: TripRef?,
    resolved: ResolvedRt?,
    resolvedAtSec: Long,
    nearbyBoard: DepartureBoard,
    journeys: List<UiJourney>?,
    journeyWarning: dev.antigravity.fluidtransit.routing.DepartureText.Empty?,
    journeysFailed: Boolean,
    journeysSearching: Boolean,
    journeyOrigin: Pair<Double, Double>?,
    journeyFrom: String,
    partenzaDalCentro: Boolean,
    journeyTimeMode: String,
    journeyTimeEpoch: Long,
    avvisiDiFermata: SheetAlerts.View,
    avvisiDiLinea: SheetAlerts.View,
    avvisiDiCorsa: SheetAlerts.View,
    avvisiDiViaggio: SheetAlerts.View,
    /** La mappa e' abbastanza vicina da indicare un punto preciso. */
    pickCloseEnough: Boolean,
    onPickHere: () -> Unit,
    whyRow: NextDeparture?,
    whyAt: Long,
    whyOrigin: Rect?,
    scope: CoroutineScope,
    notifications: FluidNotificationHostState?,
    onSetPanel: (Panel?) -> Unit,
    onExitRouteMode: () -> Unit,
    onPlaceEditingChange: (Boolean) -> Unit,
    onPanelHeightChanged: (Int) -> Unit,
    onRouteDirectionChange: (Int) -> Unit,
    onRouteRetry: () -> Unit,
    onTripRetry: () -> Unit,
    onShowRoute: (Int) -> Unit,
    onShowTrip: (TripRef, Pair<Double, Double>?) -> Unit,
    onStartFromPlace: (PlaceRef) -> Unit,
    onGoToPlace: (PlaceRef) -> Unit,
    onUseLocation: () -> Unit,
    onOpenTimeDialog: () -> Unit,
    onStartNav: (NavPlan) -> Unit,
    onCreateRoutine: (Routines.Routine, String) -> Boolean,
    onWhyTap: (NextDeparture, Rect?) -> Unit,
    onDismissWhy: () -> Unit,
    onOpenAlerts: () -> Unit,
    onOpenDataStatus: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // --- l'unico pannello dal basso: fermata, linea, o linea ridotta ---
    // Il passaggio fra i tre e' un morphing della stessa superficie di
    // vetro; in modalita' linea il pannello prende il posto della tab bar.
    val inRoutePanel = panel is Panel.RouteMini || panel is Panel.RouteFull ||
        panel is Panel.TripMini || panel is Panel.TripFull
    // In modalita' linea il pannello siede ESATTAMENTE dove sedeva la
    // tab bar: stessi margini, e il mini anche la stessa altezza — cosi'
    // il rimbalzo del congedo si legge come la capsula che ritorna.
    val bottomPad by animateDpAsState(
        targetValue = if (inRoutePanel) {
            FluidFloatingTabBarDefaults.BottomMargin
        } else {
            FluidFloatingTabBarDefaults.ContentInset + 10.dp
        },
        label = "panelBottomPad",
    )

    val accountSave = rememberAccountSave(app, scope, notifications, (panel as? Panel.Place)?.ref)

    // "Perche' questo numero", dichiarato qui e disegnato alla radice: si
    // apre SUL numero toccato, non al centro dello schermo.
    WhyThisNumberPortal(
        link = app.realtime.link(),
        row = whyRow,
        nowEpoch = whyAt,
        origin = { whyOrigin },
        onDismiss = onDismissWhy,
        onOpenDataStatus = onOpenDataStatus,
        coverage = {
            if (reader == null) {
                null
            } else {
                withContext(Dispatchers.Default) {
                    Coverage.now(reader, Instant.now(), app.departureBoards.live(reader))
                }
            }
        },
    )

    AnimatedVisibility(
        visible = panel != null && reader != null,
        enter = slideInVertically(initialOffsetY = { it / 3 }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { it / 3 }) + fadeOut(),
        modifier = modifier
            // Quanto alto arriva il vetro: serve al logo di MapLibre, che
            // altrimenti resta sotto e si legge in trasparenza dentro il
            // pannello. Nella scheda "Qui intorno" finiva esattamente
            // sopra la riga della provenienza: due scritte sovrapposte,
            // una dell'app e una della mappa.
            .onSizeChanged { onPanelHeightChanged(it.height) }
            .navigationBarsPadding(),
    ) {
        val p = panel
        if (p != null && reader != null) {
            BackHandler {
                when (p) {
                    is Panel.RouteFull -> onSetPanel(Panel.RouteMini(p.routeIndex))
                    is Panel.TripFull -> onSetPanel(Panel.TripMini(p.ref))
                    is Panel.JourneyDetail -> onSetPanel(Panel.Journeys(p.to))
                    is Panel.Journeys -> onSetPanel(Panel.Place(p.to))
                    else -> onExitRouteMode()
                }
            }
            val isMini = p is Panel.RouteMini || p is Panel.TripMini
            val imeInsets = WindowInsets.ime
            val navInsets = WindowInsets.navigationBars
            BottomGlassPanel(
                backdrop = backdrop,
                paneTitle = when (p) {
                    is Panel.Stop -> "Fermata ${p.tap.name}"
                    is Panel.RouteMini, is Panel.RouteFull -> "Linea"
                    is Panel.TripMini, is Panel.TripFull -> "Corsa"
                    is Panel.Place -> p.ref.name.ifEmpty { "Luogo" }
                    Panel.Nearby -> "Qui intorno"
                    Panel.PickPoint -> "Scegli il punto"
                    is Panel.Journeys -> "Come arrivare a ${p.to.name}"
                    is Panel.JourneyDetail -> "Il viaggio per ${p.to.name}"
                },
                shape = if (isMini) {
                    FluidCapsuleShape
                } else {
                    ContinuousCornerShape(FluidRadius.Sheet)
                },
                wholeSurfaceDrag = isMini,
                showGrabber = !isMini,
                // L'esteso si RIDUCE nel mini e il mini TORNA tab bar:
                // rimbalzo sul posto piu' trasformazione, mai lo
                // scivola-via-e-riappari segnalato come "roba strana".
                transformOnDismiss = p !is Panel.Stop && p !is Panel.Place && p !is Panel.PickPoint,
                onDragExpand = when (p) {
                    is Panel.RouteMini -> ({ onSetPanel(Panel.RouteFull(p.routeIndex)) })
                    is Panel.TripMini -> ({ onSetPanel(Panel.TripFull(p.ref)) })
                    else -> null
                },
                onDragDismiss = {
                    when (p) {
                        is Panel.RouteFull -> onSetPanel(Panel.RouteMini(p.routeIndex))
                        is Panel.TripFull -> onSetPanel(Panel.TripMini(p.ref))
                        is Panel.JourneyDetail -> onSetPanel(Panel.Journeys(p.to))
                        is Panel.Journeys -> onSetPanel(Panel.Place(p.to))
                        else -> onExitRouteMode()
                    }
                },
                modifier = Modifier
                    .widthIn(max = PanelMaxWidth)
                    .padding(horizontal = FluidFloatingTabBarDefaults.HorizontalMargin)
                    .padding(bottom = bottomPad)
                    // Mentre si scrive il nome di un posto il pannello
                    // sale sopra la tastiera, tutto, senza cambiare le
                    // sue misure: vedi PlacePanelContent.onEditing.
                    .offset {
                        if (p is Panel.Place && placeEditing) {
                            val tastiera = imeInsets.getBottom(this)
                            val barra = navInsets.getBottom(this)
                            val sale = keyboardLift(
                                tastiera.toDp(), barra.toDp(), PLACE_PANEL_RESTING_MARGIN,
                            )
                            IntOffset(0, -sale.roundToPx())
                        } else {
                            IntOffset.Zero
                        }
                    },
            ) {
                AnimatedContent(
                    targetState = p,
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    contentKey = { state ->
                        when (state) {
                            is Panel.Stop -> "stop-${state.tap.idHashHex}"
                            is Panel.RouteMini -> "mini-${state.routeIndex}"
                            is Panel.RouteFull -> "full-${state.routeIndex}"
                            is Panel.TripMini -> "tmini-${state.ref.vehKey}"
                            is Panel.TripFull -> "tfull-${state.ref.vehKey}"
                            is Panel.Place -> "place-${state.ref.lat}-${state.ref.lon}"
                            is Panel.Nearby -> "nearby"
                            is Panel.PickPoint -> "pick"
                            is Panel.Journeys -> "journeys-${state.to.lat}"
                            is Panel.JourneyDetail -> "jdetail-${state.key}"
                        }
                    },
                    label = "panelContent",
                ) { state ->
                    when (state) {
                        is Panel.Stop -> Column {
                            val favVersion by app.favorites.version.collectAsStateWithLifecycle()
                            val isFav = remember(favVersion, state.tap.idHashHex) {
                                app.favorites.isStopFavorite(state.tap.idHashHex)
                            }
                            StopPanelContent(
                                app = app,
                                reader = reader,
                                stopIdHashHex = state.tap.idHashHex,
                                fallbackName = state.tap.name,
                                onStartHere = {
                                    val hash = state.tap.idHashHex.toULongOrNull(16)?.toLong()
                                    val s = hash?.let { reader.findStopByIdHash(it) } ?: -1
                                    if (s >= 0) {
                                        onStartFromPlace(
                                            PlaceRef(
                                                reader.stopName(s), "Fermata",
                                                reader.stopLat(s), reader.stopLon(s),
                                            ),
                                        )
                                    }
                                },
                                onDismiss = { onSetPanel(null) },
                                onRouteTap = onShowRoute,
                                alerts = avvisiDiFermata.rows,
                                alertsNote = avvisiDiFermata.staleNote,
                                onOpenAlerts = onOpenAlerts,
                                onWhyTap = onWhyTap,
                                backdrop = backdrop,
                                isFavorite = isFav,
                                onToggleFavorite = {
                                    app.favorites.toggleStop(state.tap.idHashHex, state.tap.name)
                                        .savedOrWarn(scope, notifications)
                                },
                                resolved = resolved,
                                onFlyToBus = { meta ->
                                    onShowTrip(
                                        TripRef(
                                            meta.vehKey, meta.tripHash, meta.routeHash,
                                            meta.tripIndex, meta.routeIndex,
                                        ),
                                        meta.lat to meta.lon,
                                    )
                                },
                            )
                        }

                        is Panel.RouteMini -> Column(
                            modifier = Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClickLabel = "Espandi la scheda della linea",
                                onClick = { onSetPanel(Panel.RouteFull(state.routeIndex)) },
                            ),
                        ) {
                            val info = routeInfo
                            if (info != null && info.routeIndex == state.routeIndex) {
                                RouteMiniContent(info, routeDirection)
                            } else if (routeFailedFor == state.routeIndex) {
                                PanelFailed("Non sono riuscito a leggere questa linea.", onRouteRetry)
                            } else {
                                PanelLoading("Leggo la linea\u2026", compact = true)
                            }
                        }

                        is Panel.RouteFull -> Column {
                            val info = routeInfo
                            if (info != null && info.routeIndex == state.routeIndex) {
                                val routeHashHex = remember(state.routeIndex) {
                                    java.lang.Long.toHexString(reader.routeIdHash(state.routeIndex))
                                }
                                val favVersion by app.favorites.version.collectAsStateWithLifecycle()
                                val isFav = remember(favVersion, routeHashHex) {
                                    app.favorites.isRouteFavorite(routeHashHex)
                                }
                                RouteFullContent(
                                    info = info,
                                    direction = routeDirection,
                                    onDirectionChange = onRouteDirectionChange,
                                    onStopTap = { stopRef ->
                                        controller.exitRouteMode()
                                        controller.flyTo(stopRef.lat, stopRef.lon, 16.2)
                                        onSetPanel(
                                            Panel.Stop(StopTap(stopRef.idHashHex, stopRef.name)),
                                        )
                                    },
                                    isFavorite = isFav,
                                    onToggleFavorite = {
                                        app.favorites.toggleRoute(
                                            routeHashHex, info.shortName, info.colorRgb,
                                        ).savedOrWarn(scope, notifications)
                                    },
                                    onDismiss = onExitRouteMode,
                                    alerts = avvisiDiLinea.rows,
                                    alertsNote = avvisiDiLinea.staleNote,
                                    onOpenAlerts = onOpenAlerts,
                                )
                            } else if (routeFailedFor == state.routeIndex) {
                                PanelFailed("Non sono riuscito a leggere questa linea.", onRouteRetry)
                            } else {
                                PanelLoading("Leggo la linea\u2026")
                            }
                        }

                        is Panel.TripMini -> Column(
                            modifier = Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClickLabel = "Espandi la scheda della corsa",
                                onClick = { onSetPanel(Panel.TripFull(state.ref)) },
                            ),
                        ) {
                            val info = tripInfo
                            if (info != null && info.ref === state.ref) {
                                TripMiniContent(info)
                            } else if (tripFailedFor === state.ref) {
                                PanelFailed("Non sono riuscito a leggere questa corsa.", onTripRetry)
                            } else {
                                PanelLoading("Leggo la corsa\u2026", compact = true)
                            }
                        }

                        is Panel.TripFull -> Column {
                            val info = tripInfo
                            // Il battito comune, per far invecchiare l'eta'
                            // della posizione fra un poll e l'altro.
                            val battito = remember { UiClock.ticks() }
                            val adesso by battito.collectAsStateWithLifecycle(
                                initialValue = Instant.now().epochSecond,
                            )
                            if (info != null && info.ref === state.ref) {
                                val meta = resolved?.vehicleFor(state.ref, reader.buildId)
                                // La guardia GPS decisa in Fase 2: pulsante solo se la
                                // posizione e' coerente col mezzo; GPS spento = via libera.
                                val guard = if (meta == null || info.ref.tripIndex < 0) {
                                    null
                                } else {
                                    val loc = controller.lastLocation()
                                    when {
                                        loc == null -> "ok"
                                        BundleReader.haversine(
                                            loc.first, loc.second, meta.lat, meta.lon,
                                        ) <= 300.0 -> "ok"

                                        else -> "far"
                                    }
                                }
                                TripFullContent(
                                    info = info,
                                    // L'eta' del rilevamento ADESSO, non
                                    // quella dell'ultimo snapshot: da
                                    // quando e' stato risolto e' passato
                                    // altro tempo, e se il feed si e'
                                    // fermato la scheda diceva "40 s fa"
                                    // per venti minuti. -1 resta ignota.
                                    fixAgeSec = meta?.fixAgeSec
                                        ?.takeIf { it >= 0 }
                                        ?.let { alRisolvere ->
                                            val passati = if (resolvedAtSec > 0L) {
                                                (adesso - resolvedAtSec).coerceAtLeast(0L)
                                            } else {
                                                0L
                                            }
                                            (alRisolvere + passati)
                                                .coerceAtMost(Int.MAX_VALUE.toLong())
                                                .toInt()
                                        } ?: meta?.fixAgeSec,
                                    onStopTap = { stop ->
                                        onExitRouteMode()
                                        controller.flyTo(stop.lat, stop.lon, 16.2)
                                        onSetPanel(
                                            Panel.Stop(StopTap(stop.idHashHex, stop.name)),
                                        )
                                    },
                                    backdrop = backdrop,
                                    boardGuard = guard,
                                    onBoardBus = {
                                        val delay = resolved?.delayByTrip
                                            ?.get(info.ref.tripIndex) ?: 0
                                        val plan = buildBusNavPlan(
                                            reader, info.ref.tripIndex, delay,
                                            app.departureBoards.live(reader),
                                        )
                                        if (plan != null) {
                                            onStartNav(plan)
                                            onSetPanel(null)
                                        } else {
                                            // Il piano non si costruisce quando la
                                            // corsa non ha piu' un "dopo" dove
                                            // scendere. Il tasto pero' c'era lo
                                            // stesso, e il tocco non faceva niente
                                            // — lo stesso difetto del mirino della
                                            // posizione, sullo stesso schermo.
                                            scope.launch {
                                                notifications?.show(
                                                    FluidNotification(
                                                        id = "corsa-finita",
                                                        title = "Questa corsa è finita",
                                                        message = "L'ultima fermata è già " +
                                                            "passata: non c'è più un pezzo " +
                                                            "di viaggio da seguire.",
                                                        tone = FluidNotificationTone.Info,
                                                    ),
                                                )
                                            }
                                        }
                                    },
                                    onDismiss = onExitRouteMode,
                                    alerts = avvisiDiCorsa.rows,
                                    alertsNote = avvisiDiCorsa.staleNote,
                                    onOpenAlerts = onOpenAlerts,
                                )
                            } else if (tripFailedFor === state.ref) {
                                PanelFailed("Non sono riuscito a leggere questa corsa.", onTripRetry)
                            } else {
                                PanelLoading("Leggo la corsa\u2026")
                            }
                        }

                        is Panel.Nearby -> Column {
                            NearbyPanelContent(
                                board = nearbyBoard,
                                onDismiss = { onSetPanel(null) },
                                onRouteTap = onShowRoute,
                                // Da dove si guarda: dov'e' la persona,
                                // o il centro della mappa se il GPS e'
                                // spento. La stessa regola della ricerca.
                                distanceOf = { stop ->
                                    val da = controller.lastLocation()
                                        ?: controller.cameraCenter()
                                    if (da == null || stop < 0) {
                                        null
                                    } else {
                                        BundleReader.haversine(
                                            da.first, da.second,
                                            reader.stopLat(stop), reader.stopLon(stop),
                                        )
                                    }
                                },
                                onWhyTap = onWhyTap,
                                onStopTap = { stopIndex ->
                                    // Dalla riga si va alla fermata: e' la
                                    // continuazione naturale di "cosa passa
                                    // qui intorno" quando una delle risposte
                                    // interessa davvero.
                                    onSetPanel(
                                        Panel.Stop(
                                            StopTap(
                                                java.lang.Long.toHexString(
                                                    reader.stopIdHash(stopIndex),
                                                ),
                                                reader.stopName(stopIndex),
                                            ),
                                        ),
                                    )
                                    controller.flyTo(
                                        reader.stopLat(stopIndex),
                                        reader.stopLon(stopIndex),
                                        16.0,
                                    )
                                },
                            )
                        }

                        is Panel.PickPoint -> PickPointContent(
                            closeEnough = pickCloseEnough,
                            onSaveHere = onPickHere,
                            onDismiss = onExitRouteMode,
                            onMyLocation = controller.lastLocation()?.let { (lat, lon) ->
                                { controller.flyTo(lat, lon, 16.5) }
                            },
                        )

                        is Panel.Place -> Column {
                            PlacePanelContent(
                                ref = state.ref,
                                backdrop = backdrop,
                                startSaving = state.save,
                                accountSave = accountSave?.option,
                                onEditing = onPlaceEditingChange,
                                onDismiss = onExitRouteMode,
                                onGo = { onGoToPlace(state.ref) },
                                onStartHere = {
                                    // Questo punto diventa la partenza:
                                    // dal tieni-premuto, da un posto
                                    // salvato o da un risultato di
                                    // ricerca, indifferentemente.
                                    controller.clearPlaceMarker()
                                    onStartFromPlace(state.ref)
                                },
                                onSave = save@{ label ->
                                    val result = app.savedPlaces.add(label, state.ref.lat, state.ref.lon)
                                    if (!result.savedOrWarn(scope, notifications)) return@save false
                                    accountSave?.saveIfChosen(label, state.ref)
                                    val id = app.savedPlaces.load()
                                        .firstOrNull { it.label.equals(label.trim(), true) }?.id
                                    onSetPanel(
                                        Panel.Place(
                                            PlaceRef(label.trim(), state.ref.name, state.ref.lat, state.ref.lon, id),
                                        ),
                                    )
                                    true
                                },
                                onRemoveSaved = state.ref.savedId?.let { id ->
                                    {
                                        val result = app.savedPlaces.remove(id)
                                        if (result == SaveResult.UNCHANGED || result.savedOrWarn(scope, notifications)) {
                                            onExitRouteMode()
                                        }
                                    }
                                },
                            )
                        }

                        is Panel.Journeys -> Column {
                            JourneysContent(
                                toName = state.to.name,
                                journeys = journeys,
                                warning = journeyWarning,
                                failed = journeysFailed,
                                searching = journeysSearching,
                                samePlace = journeyOrigin?.let { (lat, lon) ->
                                    BundleReader.haversine(lat, lon, state.to.lat, state.to.lon) <
                                        SAME_PLACE_M
                                } ?: false,
                                fromLabel = journeyFrom,
                                fromMapCenter = partenzaDalCentro,
                                onUseLocation = if (partenzaDalCentro) onUseLocation else null,
                                timeLabel = remember(journeyTimeMode, journeyTimeEpoch) {
                                    Times.journeyTimeLabel(
                                        journeyTimeMode, journeyTimeEpoch,
                                        Instant.now().epochSecond,
                                    )
                                },
                                backdrop = backdrop,
                                onTimeTap = onOpenTimeDialog,
                                onPick = { onSetPanel(Panel.JourneyDetail(state.to, it)) },
                                onDismiss = { onSetPanel(Panel.Place(state.to)) },
                            )
                        }

                        is Panel.JourneyDetail -> Column {
                            val j = state.journey
                            if (j != null) {
                                JourneyDetailContent(
                                    j = j,
                                    toName = state.to.name,
                                    onDismiss = { onSetPanel(Panel.Journeys(state.to)) },
                                    backdrop = backdrop,
                                    alerts = avvisiDiViaggio.rows,
                                    alertsNote = avvisiDiViaggio.staleNote,
                                    onOpenAlerts = onOpenAlerts,
                                    onStart = {
                                        val plan = buildNavPlan(
                                            reader,
                                            j.raw,
                                            state.to.name,
                                            destIsPersonal = state.to.isPersonal || state.to.savedId != null,
                                        )
                                        onStartNav(plan)
                                        onSetPanel(null)
                                    },
                                    // Una routine salva la partenza per sempre: il centro
                                    // della mappa, al primo avvio, e' la campagna fra
                                    // Siena e Colle, e la routine "Esci alle 8" partirebbe
                                    // da li'. Senza una partenza vera il modulo non c'e'.
                                    onCreateRoutine = { days: Set<Int>, anchor: String, minutes: Int ->
                                        val from = journeyOrigin
                                        if (from != null) {
                                            val routine = Routines.Routine(
                                                id = System.currentTimeMillis(),
                                                label = "→ ${state.to.name}",
                                                fromLat = from.first,
                                                fromLon = from.second,
                                                toLat = state.to.lat,
                                                toLon = state.to.lon,
                                                toName = state.to.name,
                                                days = days,
                                                anchor = anchor,
                                                anchorMinutes = minutes,
                                                enabled = true,
                                            )
                                            val summary = "${DaysText.short(days)} · " +
                                                (if (anchor == "arrive") "entro le " else "parti alle ") +
                                                Times.clockOfDay(minutes)
                                            if (onCreateRoutine(routine, summary)) routine.id else null
                                        } else null
                                    }.takeIf { !partenzaDalCentro },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
