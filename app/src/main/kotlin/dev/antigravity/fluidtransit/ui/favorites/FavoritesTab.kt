package dev.antigravity.fluidtransit.ui.favorites

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.antigravity.fluidengine.account.AccountSections
import dev.antigravity.fluidengine.account.PlacesAccess
import dev.antigravity.fluidengine.map.FluidGeoFormat
import dev.antigravity.fluidengine.map.FluidGeoPoint
import dev.antigravity.fluidengine.map.FluidMapPostcard
import dev.antigravity.fluidengine.ui.fluid.FluidAmbient
import dev.antigravity.fluidengine.ui.fluid.FluidButton
import dev.antigravity.fluidengine.ui.fluid.FluidButtonStyle
import dev.antigravity.fluidengine.ui.fluid.FluidColumnSection
import dev.antigravity.fluidengine.ui.fluid.FluidColumnsDefaults
import dev.antigravity.fluidengine.ui.fluid.FluidContextAction
import dev.antigravity.fluidengine.ui.fluid.FluidHeroTone
import dev.antigravity.fluidengine.ui.fluid.FluidPressGrip
import dev.antigravity.fluidengine.ui.fluid.FluidScreen
import dev.antigravity.fluidengine.ui.fluid.LocalFluidNotificationHostState
import dev.antigravity.fluidengine.ui.fluid.fluidColumns
import dev.antigravity.fluidengine.ui.fluid.fluidFormatLocale
import dev.antigravity.fluidengine.ui.fluid.icons.Add
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Home
import dev.antigravity.fluidengine.ui.fluid.icons.LocationOn
import dev.antigravity.fluidengine.ui.fluid.icons.Star
import dev.antigravity.fluidengine.ui.fluid.rememberFluidScreenMetrics
import dev.antigravity.fluidengine.ui.theme.FluidEmptyState
import dev.antigravity.fluidengine.ui.theme.FluidListDivider
import dev.antigravity.fluidengine.ui.theme.FluidListGroup
import dev.antigravity.fluidengine.ui.theme.FluidListRow
import dev.antigravity.fluidengine.ui.theme.FluidSectionTitle
import dev.antigravity.fluidtransit.FluidTransitApp
import dev.antigravity.fluidtransit.data.account.mergePlacesWithShared
import dev.antigravity.fluidtransit.data.bundle.BundleManager
import dev.antigravity.fluidtransit.data.places.SavedPlaces
import dev.antigravity.fluidtransit.routing.DepartureText
import dev.antigravity.fluidtransit.ui.common.DepartureRowUi
import dev.antigravity.fluidtransit.ui.common.offerUndo
import dev.antigravity.fluidtransit.ui.map.MapIntent
import dev.antigravity.fluidtransit.ui.map.RoutePill
import dev.antigravity.fluidtransit.ui.map.routeColorToday
import kotlinx.coroutines.launch

/**
 * I preferiti, a sezioni come deciso: i tuoi posti, le fermate stellate, le
 * linee stellate. Ogni riga porta sulla mappa — e' la' che vive tutto — e
 * la tenuta premuta offre la rimozione con Annulla in basso (F8.106).
 * Su tablet (>= 600 dp, D-05) le sezioni si affiancano in due colonne.
 */
@Composable
fun FavoritesTab(
    app: FluidTransitApp,
    onOpenOnMap: (MapIntent) -> Unit,
) {
    val context = LocalContext.current
    val favVersion by app.favorites.version.collectAsStateWithLifecycle()
    val placesVersion by app.savedPlaces.version.collectAsStateWithLifecycle()
    val sharedPlaces by app.sharedPlaces.places.collectAsStateWithLifecycle()
    val placesAccess by app.sharedPlaces.access.collectAsStateWithLifecycle()
    val showAccount by app.accountGateway.accountVisible.collectAsStateWithLifecycle()
    val placesConsent = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { app.sharedPlaces.refreshAccessAsync() }
    val syncStatus by app.syncCoordinator.syncStatus.collectAsStateWithLifecycle()
    val places = remember(placesVersion, sharedPlaces) {
        mergePlacesWithShared(app.savedPlaces.load(), sharedPlaces)
    }
    val stops = remember(favVersion) { app.favorites.stops() }
    val routes = remember(favVersion) { app.favorites.routes() }
    val notifications = LocalFluidNotificationHostState.current

    // I prossimi passaggi delle fermate stellate. Chi mette la stella a una
    // fermata si aspetta di vederci gli orari: fino alla Fase 8 qui c'era
    // scritto solo "Prossimi passaggi sulla mappa", cioe' un rimando.
    //
    // E fino alla Fase 9 c'era un calcolo tutto suo, con un battito da trenta
    // secondi che pero' non chiedeva mai i ritardi al proxy: ricalcolava
    // all'infinito sugli stessi dati fermi. Adesso e' lo stesso tabellone di
    // tutte le altre schermate, quindi gli stessi numeri nello stesso istante.
    val bundleState by app.bundleManager.state.collectAsStateWithLifecycle()
    val reader = (bundleState as? BundleManager.BundleState.Ready)?.reader
    // Fermata stellata -> indice nel bundle, per HASH e non per posizione.
    //
    // Prima erano due liste parallele costruite con `mapNotNull`, che pero'
    // salta: bastava una fermata stellata sparita dal feed — succede a ogni
    // cambio d'orario — perche' la seconda lista si accorciasse e ogni riga
    // successiva si prendesse gli orari della fermata dopo. Una fermata che
    // mostra i passaggi di un'altra e' il peggior modo di sbagliare, perche'
    // sembra funzionare.
    val indexByHash = remember(favVersion, reader) {
        val r = reader ?: return@remember emptyMap<String, Int>()
        stops.mapNotNull { s ->
            s.idHashHex.toULongOrNull(16)?.toLong()
                ?.let { r.findStopByIdHash(it) }
                ?.takeIf { it >= 0 }
                ?.let { s.idHashHex to it }
        }.toMap()
    }
    val boards = indexByHash.values.map { idx ->
        idx to app.departureBoards.board(idx, limit = 3).collectAsStateWithLifecycle()
    }
    val byStop = boards.associate { (idx, state) -> idx to state.value }

    // Tira giu' per aggiornare.
    //
    // I numeri si rinfrescano da soli ogni trenta secondi, quindi questo
    // gesto quasi non cambia niente — ed e' proprio per questo che serve. Una
    // lista di orari che non si lascia tirare sembra ferma, e uno resta li' a
    // chiedersi se stia guardando dati vivi. Qui la risposta e' un gesto.
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    val refresh: () -> Unit = {
        if (!refreshing) {
            refreshing = true
            scope.launch {
                runCatching { app.realtime.refreshVehicles() }
                runCatching { app.realtime.refreshDelays() }
                runCatching { app.realtime.refreshPredictions() }
                app.bundleManager.refreshOnForeground()
                app.syncNow()
                // Mezzo secondo di cortesia: un aggiornamento che sparisce
                // prima di essere visto non e' una risposta.
                kotlinx.coroutines.delay(500)
                refreshing = false
            }
        }
    }

    val metrics = rememberFluidScreenMetrics()
    val columns = metrics.columns(minColumn = 260.dp, maxColumns = 2)
    val ambient = remember { FluidAmbient(tone = FluidHeroTone.Primary) }

    FluidScreen(
        title = "Preferiti",
        isRefreshing = refreshing,
        onRefresh = refresh,
        ambient = ambient,
        metrics = metrics,
        contentMaxWidth = FluidColumnsDefaults.WideContentMaxWidth,
        // Dichiarazione barra in alto cosi' la pillola del viaggio in corso
        // (`FluidActivityHost`) compare anche quando ci si sposta sui Preferiti.
        // Quando l'account e' collegato ospita anche l'indicatore di sincronizzazione.
        toolbar = {
            syncStatus?.let { status ->
                sync(status = status, onRetry = { app.syncNow() })
            }
        },
    ) {
        if (places.isEmpty() && stops.isEmpty() && routes.isEmpty()) {
            item(key = "favorites-empty") {
                FluidEmptyState(
                    title = "Niente di salvato, per ora",
                    detail = "La stella nelle schede di fermate e linee, e il tasto " +
                        "Salva su un luogo, portano tutto qui.",
                )
                Spacer(Modifier.height(12.dp))
                FluidButton(
                    text = "Apri la mappa",
                    onClick = { onOpenOnMap(MapIntent.Home) },
                    style = FluidButtonStyle.Filled,
                    grip = FluidPressGrip.YieldsToScroll,
                )
                Spacer(Modifier.height(10.dp))
                FluidButton(
                    text = "Aggiungi un posto",
                    onClick = { onOpenOnMap(MapIntent.PickPoint) },
                    style = FluidButtonStyle.Tinted,
                    grip = FluidPressGrip.YieldsToScroll,
                )
            }
            return@FluidScreen
        }

        val sections = buildList {
            // Sempre, anche senza posti: e' qui che si cerca come aggiungerne uno.
            add(
                FluidColumnSection(key = "places") {
                    val formatLocale = fluidFormatLocale()
                    Column {
                        FluidSectionTitle(eyebrow = "Posti", title = "I tuoi posti")
                        Spacer(Modifier.height(10.dp))
                        FluidListGroup(glass = true) {
                            for ((i, p) in places.withIndex()) {
                                if (i > 0) FluidListDivider()
                                val point = remember(p.lat, p.lon) {
                                    runCatching { FluidGeoPoint(p.lat, p.lon) }.getOrNull()
                                }
                                val coords = remember(point, formatLocale) {
                                    point?.let { FluidGeoFormat.display(it, formatLocale) }
                                }
                                val rowSubtitle = if (p.fromAccount) {
                                    listOfNotNull(p.address ?: coords, "Da Account Pampa").joinToString(" · ")
                                } else {
                                    coords ?: "Portami qui dalla mappa"
                                }
                                val openPlaceIntent = MapIntent.Place(
                                    name = p.label,
                                    lat = p.lat,
                                    lon = p.lon,
                                    savedId = if (p.fromAccount) null else p.id,
                                    isPersonal = true,
                                )
                                FluidListRow(
                                    title = p.label,
                                    subtitle = rowSubtitle,
                                    leading = {
                                        Icon(
                                            imageVector = FluidIcons.LocationOn,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                    },
                                    onClick = { onOpenOnMap(openPlaceIntent) },
                                    contextActions = {
                                        if (p.fromAccount) {
                                            listOf(
                                                FluidContextAction(
                                                    label = "Gestisci in Pampa Store",
                                                    onClick = {
                                                        app.accountGateway.storeIntent(AccountSections.PLACES)
                                                            ?.let { runCatching { context.startActivity(it) } }
                                                    },
                                                ),
                                            )
                                        } else {
                                            val localEntry = SavedPlaces.Entry(p.id, p.label, p.lat, p.lon)
                                            listOf(
                                                FluidContextAction(
                                                    label = "Rimuovi",
                                                    destructive = true,
                                                    onClick = {
                                                        app.savedPlaces.remove(p.id).offerUndo(
                                                            scope, notifications,
                                                            title = "Posto rimosso",
                                                            message = p.label,
                                                            group = "favorites-undo",
                                                        ) { app.savedPlaces.restore(localEntry) }
                                                    },
                                                ),
                                            )
                                        }
                                    },
                                )
                                // Cartolina statica (:engine-map): fotografia ferma su cache disco e
                                // memoria, zero MapView viva nello scorrimento dei Preferiti (D-02).
                                if (point != null) {
                                    FluidMapPostcard(
                                        point = point,
                                        title = p.label,
                                        zoom = 15.0,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                                            .height(108.dp),
                                        onClick = { onOpenOnMap(openPlaceIntent) },
                                    )
                                }
                            }
                            if (places.isNotEmpty()) FluidListDivider()
                            FluidListRow(
                                title = "Aggiungi un posto",
                                subtitle = "Un punto sulla mappa, anche senza indirizzo",
                                leading = { Icon(FluidIcons.Add, contentDescription = null) },
                                onClick = { onOpenOnMap(MapIntent.PickPoint) },
                            )
                            if (showAccount && placesAccess == PlacesAccess.NOT_ASKED) {
                                FluidListDivider()
                                FluidListRow(
                                    title = "Mostra i luoghi dell'Account Pampa",
                                    subtitle = "Qui, nella ricerca e sulla mappa",
                                    leading = { Icon(FluidIcons.Home, contentDescription = null) },
                                    onClick = {
                                        app.sharedPlaces.requestIntent()
                                            ?.let { runCatching { placesConsent.launch(it) } }
                                    },
                                )
                            }
                        }
                    }
                },
            )

            if (stops.isNotEmpty()) {
                add(
                    FluidColumnSection(key = "stops") {
                        Column {
                            FluidSectionTitle(eyebrow = "Fermate", title = "Le tue fermate")
                            Spacer(Modifier.height(10.dp))
                            FluidListGroup(glass = true) {
                                for ((i, s) in stops.withIndex()) {
                                    if (i > 0) FluidListDivider()
                                    val idx = indexByHash[s.idHashHex]
                                    val board = idx?.let { byStop[it] }
                                    // Il nome che vale e' quello del bundle: quello
                                    // salvato accanto alla stella e' un ripiego per
                                    // quando gli orari non ci sono ancora, e puo'
                                    // essere piu' vecchio. Misurato su questo
                                    // telefono: la stella diceva "SODERINI" e la
                                    // fermata si chiama "SODERINI TORRINO SANTA
                                    // ROSA". Due nomi per la stessa cosa, a seconda
                                    // di dove la guardi.
                                    val stopTitle = idx?.let { reader?.stopName(it) }?.ifEmpty { null } ?: s.name
                                    val stopPos = i
                                    FluidListRow(
                                        title = stopTitle,
                                        // Tre stati distinti, e prima ce n'erano due: la
                                        // riga partiva da "Nessun passaggio" e lo diceva
                                        // per il primo fotogramma anche quando il bus
                                        // stava arrivando. Dire una cosa falsa mentre si
                                        // carica e' peggio che non dire niente.
                                        subtitle = when {
                                            // Una stella che punta a una fermata sparita
                                            // dagli orari di oggi restava a "Leggo gli
                                            // orari…" per sempre: il caso c'e' — succede
                                            // a ogni cambio d'orario — ma la riga non lo
                                            // sapeva distinguere dall'attesa vera.
                                            reader != null && idx == null ->
                                                DepartureText.empty(
                                                    DepartureText.Trouble.FERMATA_SCONOSCIUTA,
                                                ).short
                                            board == null || board.computedAtEpoch == 0L -> "Leggo gli orari…"
                                            board.rows.isEmpty() ->
                                                DepartureText.empty(board)
                                                    .let { "${it.title} · ${it.short}" }
                                            // I passaggi veri stanno nelle righe qui
                                            // sotto, con la pastiglia della linea, i
                                            // minuti grandi e la loro provenienza: qui
                                            // sopra non serve ripeterla una seconda
                                            // volta per tutta la fermata.
                                            else -> DepartureText.warning(board)?.title.orEmpty()
                                        },
                                        leading = {
                                            Icon(
                                                imageVector = FluidIcons.Filled.Star,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        },
                                        onClick = { onOpenOnMap(MapIntent.Stop(s.idHashHex, s.name)) },
                                        contextActions = {
                                            listOf(
                                                FluidContextAction(
                                                    label = "Togli dai preferiti",
                                                    destructive = true,
                                                    onClick = {
                                                        app.favorites.removeStop(s.idHashHex).offerUndo(
                                                            scope, notifications,
                                                            title = "Fermata rimossa",
                                                            message = stopTitle,
                                                            group = "favorites-undo",
                                                        ) { app.favorites.addStop(s, index = stopPos) }
                                                    },
                                                ),
                                            )
                                        },
                                    )
                                    // I passaggi, con la stessa riga di tutta l'app.
                                    //
                                    // Erano una stringa sola dentro il sottotitolo — "6
                                    // fra 1 min  ·  C4 fra 2 min" — su una scheda che per
                                    // il resto restava vuota: la linea non aveva la sua
                                    // pastiglia, i minuti non avevano il loro posto, e la
                                    // differenza fra un numero che viene dal bus e uno di
                                    // tabella si leggeva una volta sola per tutta la
                                    // fermata invece che riga per riga.
                                    if (board != null && board.rows.isNotEmpty()) {
                                        for (d in board.rows) {
                                            FluidListDivider()
                                            DepartureRowUi(
                                                row = d,
                                                nowEpoch = board.computedAtEpoch,
                                                modifier = Modifier
                                                    .clickable(
                                                        interactionSource = remember {
                                                            MutableInteractionSource()
                                                        },
                                                        indication = null,
                                                        role = androidx.compose.ui.semantics.Role.Button,
                                                        onClickLabel = "Apri la fermata ${s.name}",
                                                        onClick = {
                                                            onOpenOnMap(MapIntent.Stop(s.idHashHex, s.name))
                                                        },
                                                    )
                                                    .padding(horizontal = 16.dp),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    },
                )
            }

            if (routes.isNotEmpty()) {
                add(
                    FluidColumnSection(key = "routes") {
                        Column {
                            FluidSectionTitle(eyebrow = "Linee", title = "Le tue linee")
                            Spacer(Modifier.height(10.dp))
                            FluidListGroup(glass = true) {
                                for ((i, r) in routes.withIndex()) {
                                    if (i > 0) FluidListDivider()
                                    // Il nome della linea, non il suo numero ripetuto.
                                    //
                                    // La riga diceva "Linea 17" con accanto un pallino
                                    // colorato muto: il colore senza il numero e il
                                    // numero senza il colore. Adesso il numero sta nella
                                    // sua pastiglia — come in tutto il resto dell'app — e
                                    // il titolo puo' dire dove va quella linea, che e'
                                    // l'unica cosa che uno non sa gia' guardando la
                                    // pastiglia.
                                    val nomeLungo = remember(r.idHashHex, reader) {
                                        val h = r.idHashHex.toULongOrNull(16)?.toLong()
                                        val idx = h?.let { reader?.findRouteByIdHash(it) } ?: -1
                                        if (idx >= 0) reader?.routeLongName(idx)?.ifEmpty { null } else null
                                    }
                                    // Il colore di OGGI, non quello della stella.
                                    //
                                    // La stella si porta dietro la tinta della notte in cui
                                    // e' stata messa, e il bundler sposta ancora qualche
                                    // linea quando ne prende una vicina nuova: la pastiglia
                                    // qui restava di un colore e la stessa linea sulla
                                    // mappa, nel tabellone e nella scheda di un altro. Il
                                    // salvato serve solo se gli orari non ci sono ancora o
                                    // la linea non c'e' piu'.
                                    val colore = remember(r.idHashHex, r.colorRgb, reader) {
                                        routeColorToday(reader, r.idHashHex, r.colorRgb)
                                    }
                                    val routeTitle = nomeLungo ?: "Linea ${r.shortName}"
                                    val routePos = i
                                    FluidListRow(
                                        title = routeTitle,
                                        subtitle = "La tratta sulla mappa",
                                        leading = {
                                            RoutePill(
                                                text = r.shortName,
                                                colorRgb = colore,
                                            )
                                        },
                                        onClick = { onOpenOnMap(MapIntent.Route(r.idHashHex)) },
                                        contextActions = {
                                            listOf(
                                                FluidContextAction(
                                                    label = "Togli dai preferiti",
                                                    destructive = true,
                                                    onClick = {
                                                        app.favorites.removeRoute(r.idHashHex).offerUndo(
                                                            scope, notifications,
                                                            title = "Linea rimossa",
                                                            message = routeTitle,
                                                            group = "favorites-undo",
                                                        ) { app.favorites.addRoute(r, index = routePos) }
                                                    },
                                                ),
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    },
                )
            }

            // Cosa manca, e come si aggiunge.
            //
            // Con una sola fermata stellata questa scheda era per tre quarti
            // vuota: le sezioni "Posti" e "Linee" semplicemente non comparivano,
            // e niente diceva che esistessero. Lo spiegone completo c'e' solo
            // quando non c'e' NIENTE, cioe' l'unico momento in cui non serve
            // piu': chi ha gia' salvato qualcosa ha capito il meccanismo, ma non
            // per forza sa che vale anche per i luoghi e per le linee.
            val mancanti = buildList {
                if (places.isEmpty()) {
                    add("Un posto" to "Cercalo e usa Salva: casa, lavoro, la palestra")
                }
                if (stops.isEmpty()) {
                    add("Una fermata" to "La stella nella scheda della fermata")
                }
                if (routes.isEmpty()) {
                    add("Una linea" to "La stella nella scheda della linea")
                }
            }
            if (mancanti.isNotEmpty()) {
                add(
                    FluidColumnSection(key = "missing-hints") {
                        Column {
                            FluidSectionTitle(eyebrow = "Altro", title = "Puoi salvare anche")
                            Spacer(Modifier.height(10.dp))
                            FluidListGroup(glass = true) {
                                for ((i, m) in mancanti.withIndex()) {
                                    if (i > 0) FluidListDivider()
                                    FluidListRow(title = m.first, subtitle = m.second)
                                }
                            }
                        }
                    },
                )
            }
        }

        fluidColumns(
            key = "favorites-columns",
            columns = columns,
            sections = sections,
        )
    }
}
