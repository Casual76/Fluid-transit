package dev.antigravity.fluidtransit.ui.map

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidtransit.data.places.PlacesManager
import dev.antigravity.fluidtransit.data.rt.RealtimeClient
import dev.antigravity.fluidengine.foundation.AvailableAppUpdate
import dev.antigravity.fluidtransit.routing.OriginText
import dev.antigravity.fluidtransit.routing.Times
import java.time.Instant

/**
 * Il chrome in alto della mappa: barra di ricerca espandibile (`SearchGlass`
 * su `FluidExpandableSearch`), pianificatore (`PlannerGlass`), filtri
 * categoria (`CategoryChipsRow` su `FluidGlassTabs`) e capsule di stato
 * (`LiveDownCapsule` e `UpdateCapsule`).
 */
@Composable
internal fun MapTopChrome(
    backdrop: GlassBackdropState,
    searchOpen: Boolean,
    plannerOpen: Boolean,
    plannerField: String?,
    navActive: Boolean,
    query: String,
    results: List<Suggestion>,
    searching: Boolean,
    savedSuggestions: List<Suggestion>,
    recentSuggestions: List<Suggestion>,
    nearbySuggestions: List<Suggestion>,
    placesState: PlacesManager.State,
    transitSearch: TransitSearch,
    originRef: PlaceRef?,
    destRef: PlaceRef?,
    locationGranted: Boolean,
    serviceOn: Boolean,
    hasLastLocation: Boolean,
    journeyTimeMode: String,
    journeyTimeEpoch: Long,
    filter: CategoryFilter,
    vehiclesActive: Boolean,
    rtStatus: RealtimeClient.Status,
    online: Boolean,
    update: AvailableAppUpdate?,
    updateHidden: Boolean,
    onCloseSearch: () -> Unit,
    onClosePlanner: () -> Unit,
    onPickFrom: () -> Unit,
    onPickTo: () -> Unit,
    onSwap: () -> Unit,
    onTimeClick: () -> Unit,
    onOpenSearch: () -> Unit,
    onQueryChange: (String) -> Unit,
    onMic: () -> Unit,
    onAsk: (() -> Unit)?,
    onPickSuggestion: (Suggestion) -> Unit,
    onPlanRoute: (() -> Unit)?,
    onPickPoint: (() -> Unit)?,
    onClearRecents: () -> Unit,
    onSelectFilter: (CategoryFilter) -> Unit,
    onOpenDataStatus: () -> Unit,
    onInstallUpdate: () -> Unit,
    onDismissUpdate: () -> Unit,
    ariaHome: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .statusBarsPadding()
            .widthIn(max = PanelMaxWidth)
            .padding(horizontal = 14.dp)
            .padding(top = 8.dp),
    ) {
        if (searchOpen) {
            BackHandler(onBack = onCloseSearch)
        } else if (plannerOpen) {
            BackHandler(onBack = onClosePlanner)
        }

        // In navigazione la testata sparisce.
        //
        // Restavano la scheda del pianificatore — tre righe con partenza,
        // arrivo e orario — e i tre chip delle categorie, sopra una
        // schermata il cui unico scopo e' dire "scendi alla prossima".
        // Sono i comandi con cui si e' arrivati fin li', non quelli che
        // servono adesso: la stessa ragione per cui spariscono anche i
        // comandi in fondo.
        if (plannerOpen && !searchOpen && !navActive) {
            PlannerGlass(
                backdrop = backdrop,
                from = originRef,
                to = destRef,
                defaultFrom = if (locationGranted && hasLastLocation) {
                    OriginText.ROW_HERE
                } else {
                    OriginText.rowMapCenter(locationGranted, serviceOn)
                },
                // Una frase sola per le due righe che la mostrano, e col
                // giorno quando non e' oggi. Il "domani" si decide quando
                // si sceglie l'orario, che e' quando lo si legge.
                timeLabel = remember(journeyTimeMode, journeyTimeEpoch) {
                    Times.journeyTimeLabel(
                        journeyTimeMode, journeyTimeEpoch, Instant.now().epochSecond,
                    )
                },
                onPickFrom = onPickFrom,
                onPickTo = onPickTo,
                onSwap = onSwap,
                onTime = onTimeClick,
                onClose = onClosePlanner,
            )
        } else if (!navActive) {
            val searchContent: @Composable (Modifier) -> Unit = { searchModifier ->
                SearchGlass(
                    backdrop = backdrop,
                    open = searchOpen,
                    query = query,
                    placesReady = placesState is PlacesManager.State.Ready,
                    placesWait = placesWaitOf(placesState),
                    transitSearch = transitSearch,
                    // I civici arrivano dopo, ma entrano nella stessa lista e si
                    // ordinano insieme agli altri: stessa scala di pertinenza.
                    // Riempiendo una riga del pianificatore le linee non si
                    // offrono: non sono posti (vedi `isPlannerPoint`).
                    results = if (plannerField != null) {
                        results.filter { it.isPlannerPoint() }
                    } else {
                        results
                    },
                    searching = searching,
                    saved = savedSuggestions,
                    // Tutto tranne le linee, che hanno la loro fila.
                    //
                    // Il filtro nominava "stop" e "place", quindi i civici — che
                    // si salvavano regolarmente fra i recenti — non si vedevano
                    // MAI: cercare "via Bolognese 12" e ricercarla il giorno dopo
                    // erano due ricerche identiche e complete.
                    recents = recentSuggestions.filter { it.kind != "route" },
                    plannerMode = plannerField != null,
                    nearby = nearbySuggestions,
                    recentLines = if (plannerField != null) {
                        emptyList()
                    } else {
                        recentSuggestions.filter { it.kind == "route" }
                    },
                    onOpen = onOpenSearch,
                    onClose = onCloseSearch,
                    onQueryChange = onQueryChange,
                    onMic = onMic,
                    onAsk = onAsk,
                    onPick = onPickSuggestion,
                    // Mentre si compila una riga del pianificatore, l'ingresso al
                    // pianificatore non ha piu' senso: ci siamo dentro.
                    onPlanRoute = onPlanRoute,
                    onPickPoint = onPickPoint,
                    onClearRecents = onClearRecents,
                    hint = when (plannerField) {
                        "to" -> "Dove vuoi andare?"
                        "from" -> "Da dove parti?"
                        else -> "Fermata, linea o luogo…"
                    },
                    modifier = searchModifier,
                )
            }
            if (!searchOpen && ariaHome != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    searchContent(Modifier.weight(1f))
                    ariaHome()
                }
            } else {
                searchContent(Modifier.fillMaxWidth())
            }
        }

        AnimatedVisibility(visible = !searchOpen && !navActive) {
            Column {
                Spacer(Modifier.height(10.dp))
                if (plannerOpen && ariaHome != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CategoryChipsRow(
                            backdrop = backdrop,
                            selected = filter,
                            onSelect = onSelectFilter,
                            modifier = Modifier.weight(1f),
                        )
                        ariaHome()
                    }
                } else {
                    CategoryChipsRow(
                        backdrop = backdrop,
                        selected = filter,
                        onSelect = onSelectFilter,
                    )
                }
            }
        }

        // Il live degradato: silenzio finche' funziona, capsula discreta
        // quando manca davvero qualcosa — come deciso.
        //
        // Adesso comprende anche la strada diretta, che prima taceva: li'
        // i bus si muovono ma i ritardi non si scaricano, quindi OGNI
        // riga dell'app dice "orario da tabella". Sembrava che i mezzi
        // fossero tutti puntuali; invece non ne sapevamo niente.
        //
        // E non si accusa nessuno prima di aver provato: appena nato, il
        // tempo reale dichiara "solo orari" perche' non ha ancora
        // chiesto niente, e quello stato, mostrato, diventa "non risponde
        // ne' il nostro proxy ne' la Regione" — un'accusa a due servizi
        // che stanno benissimo, scritta mentre la prima richiesta e'
        // ancora in volo. Sull'emulatore non si vede, perche' il primo
        // giro vince la corsa col disegno; basta una rete lenta perche'
        // la vinca il disegno.
        val maiProvato = rtStatus.lastSuccessAt == null && rtStatus.lastError == null
        val liveDegraded = vehiclesActive && !searchOpen && !maiProvato && (
            rtStatus.source != RealtimeClient.Source.PROXY ||
                (rtStatus.feedAgeSeconds ?: 0) > RealtimeClient.STALE_SECONDS
            )
        AnimatedVisibility(visible = liveDegraded) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(10.dp))
                LiveDownCapsule(
                    backdrop = backdrop,
                    status = rtStatus,
                    onOpenDataStatus = onOpenDataStatus,
                    offline = !online,
                )
            }
        }

        // L'aggiornamento disponibile, nella stessa forma dell'avviso del
        // live: e' un'app che non passa da uno store che aggiorna da solo,
        // quindi se non lo dice qui non lo dice nessuno.
        AnimatedVisibility(visible = update != null && !updateHidden) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(10.dp))
                update?.let { u ->
                    UpdateCapsule(
                        backdrop = backdrop,
                        version = u.version,
                        onInstall = onInstallUpdate,
                        onDismiss = onDismissUpdate,
                    )
                }
            }
        }
    }
}
