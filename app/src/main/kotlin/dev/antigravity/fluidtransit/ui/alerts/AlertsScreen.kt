package dev.antigravity.fluidtransit.ui.alerts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.antigravity.fluidengine.ui.fluid.FluidAmbient
import dev.antigravity.fluidengine.ui.fluid.FluidButton
import dev.antigravity.fluidengine.ui.fluid.FluidButtonStyle
import dev.antigravity.fluidengine.ui.fluid.FluidColumnsDefaults
import dev.antigravity.fluidengine.ui.fluid.FluidGlassBadge
import dev.antigravity.fluidengine.ui.fluid.FluidGlassTabs
import dev.antigravity.fluidengine.ui.fluid.FluidHeroTone
import dev.antigravity.fluidengine.ui.fluid.FluidPressGrip
import dev.antigravity.fluidengine.ui.fluid.FluidScreen
import dev.antigravity.fluidengine.ui.fluid.FluidSkeletonText
import dev.antigravity.fluidengine.ui.fluid.fluidGridItems
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Refresh
import dev.antigravity.fluidengine.ui.fluid.rememberFluidScreenMetrics
import dev.antigravity.fluidengine.ui.theme.FluidEmptyState
import dev.antigravity.fluidengine.ui.theme.FluidListGroup
import dev.antigravity.fluidengine.ui.theme.FluidSectionTitle
import dev.antigravity.fluidtransit.FluidTransitApp
import dev.antigravity.fluidtransit.data.bundle.BundleManager.BundleState
import dev.antigravity.fluidtransit.data.rt.GtfsRtLite
import dev.antigravity.fluidtransit.routing.AlertText
import dev.antigravity.fluidtransit.ui.common.titoloDiSezione
import dev.antigravity.fluidtransit.ui.map.RoutePill
import java.time.Instant
import kotlinx.coroutines.launch

/** Le viste filtro degli avvisi di servizio, selezionabili con [FluidGlassTabs]. */
internal enum class AlertFilterTab(val label: String) {
    ALL("Tutti"),
    MINE("Tue linee"),
    UPCOMING("Prossimi"),
}

/**
 * Gli avvisi di servizio, per esteso.
 *
 * Erano sei righe in fondo alla scheda Oggi: testata e primi 220 caratteri,
 * filtrate sulle linee preferite, caricate una volta sola all'apertura della
 * scheda. Senza il periodo — e un avviso senza periodo e' quasi inutile,
 * perche' "deviazione in via Nazionale" e' un'altra cosa se dura fino a
 * stasera o fino a marzo — e senza dire quali linee tocca, che era
 * l'informazione piu' importante dopo il testo.
 *
 * Qui ci sono tutti, con le linee scritte e il periodo detto a parole. Quelli
 * che toccano le tue linee stanno in cima, perche' e' per quelli che si apre
 * questa schermata; le schede [FluidGlassTabs] con [FluidGlassBadge] permettono
 * di isolare rapidamente le tue linee o i prossimi giorni, e su tablet
 * (>= 600 dp, D-05) le schede si dispongono in griglia a due colonne.
 */
@Composable
fun AlertsScreen(app: FluidTransitApp, onBack: () -> Unit) {
    val bundleState by app.bundleManager.state.collectAsStateWithLifecycle()
    val reader = (bundleState as? BundleState.Ready)?.reader
    // I nomi e i colori delle linee, per hash, una volta per bundle e fuori
    // dal thread della UI. Ogni scheda li cercava per conto suo con una
    // scansione lineare delle linee — 946 a settembre — per ogni hash di
    // ogni avviso, dentro la composizione.
    val linee by produceState(initialValue = emptyMap<Long, Pair<String, Int>>(), reader) {
        val r = reader ?: return@produceState
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching {
                (0 until r.routeCount).associate { i ->
                    r.routeIdHash(i) to
                        (r.routeShortName(i).ifEmpty { r.routeLongName(i) } to r.routeDisplayColor(i))
                }
            }.getOrDefault(emptyMap())
        }
    }
    val favVersion by app.favorites.version.collectAsStateWithLifecycle()
    // "Le tue linee" comprende quelle che passano dalle tue fermate: la
    // stella sulle linee quasi nessuno la mette, e senza questo la sezione
    // in cima restava vuota proprio per chi ha stellato la fermata sotto
    // casa — cioe' quasi tutti.
    val mine = remember(favVersion, reader) {
        dev.antigravity.fluidtransit.data.favorites.MyRoutes.hashes(
            reader = reader,
            starredRoutes = app.favorites.routes()
                .mapNotNull { it.idHashHex.toULongOrNull(16)?.toLong() }.toSet(),
            starredStops = app.favorites.stops().mapNotNull { s ->
                s.idHashHex.toULongOrNull(16)?.toLong()
                    ?.let { reader?.findStopByIdHash(it) }
                    ?.takeIf { it >= 0 }
            },
        )
    }

    // Tre stati e non due: sto leggendo, non ci sono riuscito, ecco la lista.
    //
    // Prima il fallimento diventava una lista vuota, e una lista vuota qui
    // si legge "Nessun avviso in corso" — cioe' una frase rassicurante.
    // Con la rete giu' durante uno sciopero l'app diceva esattamente il
    // contrario del vero, e lo diceva con sicurezza.
    // Da quando la lista e' vecchia, se l'ultimo download non e' riuscito:
    // la lista si mostra lo stesso, ma dice di quando e'.
    var vecchiDa by remember { mutableStateOf<Long?>(null) }
    var esito by remember { mutableStateOf<Result<List<GtfsRtLite.RtAlert>>?>(null) }
    // Il download e' una funzione e non un `produceState` con un contatore:
    // chi riprova deve poter ASPETTARE la risposta. Col contatore il gesto
    // partiva e lo "sto aggiornando" si spegneva dopo 600 ms qualunque cosa
    // fosse successa, quindi un secondo tentativo fallito non cambiava niente
    // sullo schermo — e per chi usa il lettore di schermo, che non ha altro
    // segnale, era come non averlo fatto.
    //
    // `force` salta la cache di cinque minuti: chi tocca "Riprova" o tira giu'
    // vuole una risposta nuova. L'apertura della schermata no, si accontenta
    // della cache.
    val scarica: suspend (Boolean) -> Unit = { force ->
        val lista = app.realtime.fetchAlertsOrNull(force)
        vecchiDa = app.realtime.alertsStaleSinceEpoch()
        esito = lista
            ?.let { Result.success(it) }
            ?: Result.failure(java.io.IOException("avvisi non scaricati"))
    }
    // Si riscaricano finche' la schermata e' davanti, e subito quando ci si
    // torna: e' la schermata che si apre per sapere se c'e' uno sciopero, e
    // lasciata aperta alle 07:00 alle 07:40 mostrava ancora la lista delle
    // 07:00, senza un'eta' perche' il download era riuscito. La cache di
    // cinque minuti rende il giro leggero.
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    LaunchedEffect(Unit) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                scarica(false)
                kotlinx.coroutines.delay(dev.antigravity.fluidtransit.data.rt.RealtimeClient.ALERTS_POLL_MS)
            }
        }
    }
    val alerts = esito?.getOrNull()

    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    val vista = androidx.compose.ui.platform.LocalView.current

    // Riprovare e' un tasto, e il gesto di tirare giu' fa la stessa cosa.
    //
    // Il fallimento diceva "tira giu' per riprovare", e quel gesto e' un
    // overscroll del dito che il lettore di schermo non produce: con
    // TalkBack acceso e la rete giu' durante uno sciopero il testo chiedeva
    // una cosa che chi lo leggeva non poteva fare, e l'unica uscita era
    // chiudere la schermata e riaprirla senza che nessuno lo dicesse.
    val riprova: () -> Unit = {
        if (!refreshing) {
            refreshing = true
            scope.launch {
                try {
                    // Un fallimento che si ripete deve SI VEDERE: si torna
                    // alle sagome, e poi o arriva la lista o ricompare il
                    // messaggio. La lista che c'e' gia' invece resta dov'e'.
                    if (esito?.getOrNull() == null) esito = null
                    scarica(true)
                    // Com'e' andata, a voce. Col lettore di schermo il tasto
                    // spariva insieme al messaggio, il fuoco cadeva, e un
                    // secondo fallimento non lo diceva nessuno.
                    @Suppress("DEPRECATION")
                    vista.announceForAccessibility(
                        if (esito?.getOrNull() != null) AlertText.RETRY_OK else AlertText.RETRY_FAILED,
                    )
                    // Mezzo secondo di cortesia: un aggiornamento che sparisce
                    // prima di essere visto non e' una risposta.
                    kotlinx.coroutines.delay(600)
                } finally {
                    refreshing = false
                }
            }
        }
    }

    // L'orologio comune, non uno suo: "da oggi alle 10:15" e l'elenco degli
    // avvisi in corso si aggiornano col battito di tutta l'app. Con
    // `Instant.now()` qui dentro restavano fermi finche' qualcos'altro non
    // faceva ricomporre la schermata.
    val battito = remember { dev.antigravity.fluidtransit.data.time.UiClock.ticks() }
    val now by battito.collectAsStateWithLifecycle(initialValue = Instant.now().epochSecond)
    val attivi = (alerts ?: emptyList())
        .filter { AlertText.active(it.startEpoch, it.endEpoch, now) }
        // Le tue linee per prime; poi quelli di rete, che riguardano tutti;
        // poi il resto.
        .sortedBy { a ->
            when {
                a.routeHashes.any { it in mine } -> 0
                a.routeHashes.isEmpty() -> 1
                else -> 2
            }
        }

    // Quelli che devono ancora cominciare.
    //
    // Un avviso attivo lo scopri quando ti tocca; uno sciopero annunciato per
    // giovedi' serve mercoledi'. La schermata li buttava via tutti — il
    // filtro teneva solo cio' che e' gia' cominciato — e cosi' l'unica cosa
    // che un avviso di servizio puo' fare davvero, cioe' farti cambiare
    // programma prima, non la faceva.
    //
    // Due settimane di orizzonte: piu' in la' e' un annuncio, non un avviso,
    // e riempirebbe la schermata di cose che non riguardano questa settimana.
    val futuri = (alerts ?: emptyList())
        .filter { it.startEpoch > now && it.startEpoch < now + PROSSIMI_GIORNI * 24 * 3600 }
        .filter { it.endEpoch == 0L || it.endEpoch > now }
        .sortedBy { it.startEpoch }

    val tuoi = attivi.filter { a -> a.routeHashes.any { it in mine } }
    val altri = attivi - tuoi.toSet()

    val availableTabs = remember(mine.isNotEmpty(), futuri.isNotEmpty()) {
        buildList {
            add(AlertFilterTab.ALL)
            if (mine.isNotEmpty()) add(AlertFilterTab.MINE)
            if (futuri.isNotEmpty()) add(AlertFilterTab.UPCOMING)
        }
    }
    var selectedTab by rememberSaveable { mutableStateOf(AlertFilterTab.ALL) }
    LaunchedEffect(availableTabs) {
        if (selectedTab !in availableTabs) selectedTab = AlertFilterTab.ALL
    }
    val effectiveTab = if (selectedTab in availableTabs) selectedTab else AlertFilterTab.ALL
    val filteredCount = when (effectiveTab) {
        AlertFilterTab.ALL -> attivi.size + futuri.size
        AlertFilterTab.MINE -> tuoi.size
        AlertFilterTab.UPCOMING -> futuri.size
    }

    val metrics = rememberFluidScreenMetrics()
    val columns = metrics.columns(minColumn = 260.dp, maxColumns = 2)
    val ambient = remember { FluidAmbient(tone = FluidHeroTone.Primary) }

    FluidScreen(
        title = "Avvisi",
        subtitle = "Deviazioni, scioperi e lavori dichiarati dal gestore",
        onBack = onBack,
        isRefreshing = refreshing,
        onRefresh = riprova,
        ambient = ambient,
        metrics = metrics,
        contentMaxWidth = FluidColumnsDefaults.WideContentMaxWidth,
        toolbar = {
            button(
                id = "refresh",
                icon = FluidIcons.Refresh,
                label = "Aggiorna avvisi",
                enabled = !refreshing,
                onClick = riprova,
            )
        },
    ) {
        if (esito == null) {
            // Le sagome di quello che sta arrivando, invece di una rotellina
            // in mezzo a una pagina bianca: gli avvisi ci mettono qualche
            // secondo a scaricarsi, e per tutto quel tempo la schermata non
            // diceva nemmeno che forma avra'.
            item(key = "alerts-loading") {
                Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                    FluidSkeletonText(lines = 3)
                    FluidSkeletonText(lines = 2)
                    FluidSkeletonText(lines = 4)
                }
            }
            return@FluidScreen
        }
        if (alerts == null) {
            item(key = "alerts-error") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FluidEmptyState(
                        title = AlertText.UNAVAILABLE_TITLE,
                        detail = AlertText.UNAVAILABLE_DETAIL + ".",
                    )
                    // Il tasto sta DOPO il messaggio, nello stesso elemento:
                    // per chi naviga a swipe l'ordine e' cosa e' successo, poi
                    // cosa si puo' fare. Il testo non dice "il tasto qui
                    // sotto": con il carattere grande la posizione cambia.
                    FluidButton(
                        text = AlertText.RETRY,
                        onClick = riprova,
                        style = FluidButtonStyle.Tinted,
                        loading = refreshing,
                        grip = FluidPressGrip.YieldsToScroll,
                    )
                }
            }
            return@FluidScreen
        }
        vecchiDa?.let { da ->
            item(key = "alerts-stale") {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        // Mentre riprova il testo cambia: e' una regione viva,
                        // quindi il lettore di schermo lo annuncia, e alla
                        // fine annuncia com'e' andata.
                        text = if (refreshing) AlertText.RETRYING else AlertText.stale(da, now),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(horizontal = 4.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    FluidButton(
                        text = AlertText.RETRY,
                        onClick = riprova,
                        style = FluidButtonStyle.Plain,
                        loading = refreshing,
                        grip = FluidPressGrip.YieldsToScroll,
                    )
                }
            }
        }
        if (attivi.isEmpty() && futuri.isEmpty()) {
            item(key = "alerts-empty") {
                FluidEmptyState(
                    title = "Nessun avviso in corso",
                    detail = "Quando il gestore dichiara una deviazione, uno sciopero " +
                        "o dei lavori, compaiono qui.",
                )
            }
            return@FluidScreen
        }

        if (availableTabs.size > 1) {
            item(key = "alerts-filter-tabs") {
                AlertsFilterBar(
                    tabs = availableTabs,
                    selected = effectiveTab,
                    count = filteredCount,
                    onSelect = { selectedTab = it },
                )
            }
        }

        when (effectiveTab) {
            AlertFilterTab.MINE -> {
                if (tuoi.isEmpty()) {
                    item(key = "alerts-mine-empty") {
                        FluidEmptyState(
                            title = "Nessun avviso sulle tue linee",
                            detail = "Le linee dei tuoi preferiti non hanno deviazioni o scioperi in corso.",
                        )
                    }
                } else {
                    item(key = "header-mine-only") {
                        FluidSectionTitle(
                            eyebrow = "Avvisi",
                            title = "Sulle tue linee",
                            modifier = Modifier.titoloDiSezione(),
                        )
                    }
                    alertItems("tuoi", tuoi, linee, now, mine, columns)
                }
            }

            AlertFilterTab.UPCOMING -> {
                item(key = "header-upcoming-only") {
                    FluidSectionTitle(
                        eyebrow = "Avvisi",
                        title = "Nei prossimi giorni",
                        modifier = Modifier.titoloDiSezione(),
                    )
                }
                alertItems("futuri", futuri, linee, now, mine, columns)
            }

            AlertFilterTab.ALL -> {
                if (tuoi.isNotEmpty()) {
                    item(key = "header-tuoi") {
                        FluidSectionTitle(
                            eyebrow = "Avvisi",
                            title = "Sulle tue linee",
                            modifier = Modifier.titoloDiSezione(),
                        )
                    }
                    alertItems("tuoi", tuoi, linee, now, mine, columns)
                }
                if (altri.isNotEmpty()) {
                    item(key = "header-altri") {
                        FluidSectionTitle(
                            eyebrow = "Avvisi",
                            title = if (tuoi.isEmpty()) "In corso" else "Sul resto della rete",
                            modifier = Modifier.titoloDiSezione(),
                        )
                    }
                    alertItems("altri", altri, linee, now, mine, columns)
                }
                if (futuri.isNotEmpty()) {
                    item(key = "header-futuri") {
                        FluidSectionTitle(
                            eyebrow = "Avvisi",
                            title = "Nei prossimi giorni",
                            modifier = Modifier.titoloDiSezione(),
                        )
                    }
                    alertItems("futuri", futuri, linee, now, mine, columns)
                }
            }
        }
    }
}

/** Barra filtro R35 con [FluidGlassTabs] e contatore [FluidGlassBadge]. */
@Composable
internal fun AlertsFilterBar(
    tabs: List<AlertFilterTab>,
    selected: AlertFilterTab,
    count: Int,
    onSelect: (AlertFilterTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FluidGlassTabs(
            options = tabs,
            selected = selected,
            onSelect = onSelect,
            modifier = Modifier.weight(1f, fill = false),
            label = { it.label },
        )
        FluidGlassBadge(
            count = count,
            contentDescription = if (count == 1) "1 avviso" else "$count avvisi",
        )
    }
}

/** Quanto in la' si guarda per gli avvisi che devono ancora cominciare. */
private const val PROSSIMI_GIORNI = 14

/**
 * Un avviso per elemento della lista (o cella della griglia su tablet), non
 * tutti in uno, e una scheda sua.
 *
 * Stavano tutti dentro un solo elemento, cioe' la lista pigra non era pigra:
 * aprendo la schermata si componevano insieme tutte le schede, un centinaio
 * nei giorni di sciopero, prima di mostrare la prima.
 *
 * Il primo tentativo li aveva tagliati in pezzi di un gruppo solo
 * (`FluidGroupSegment`), ma il pezzo non richiude da se' lo spazio che la lista
 * mette fra un elemento e l'altro: ne uscivano lastre staccate da 14 dp, con gli
 * angoli vivi verso il vuoto e i divisori tagliati via dal bordo aperto. Una
 * scheda per avviso, invece, fa di quello spazio la separazione fra una scheda
 * e l'altra.
 */
private fun LazyListScope.alertItems(
    section: String,
    alerts: List<GtfsRtLite.RtAlert>,
    linee: Map<Long, Pair<String, Int>>,
    nowEpoch: Long,
    mine: Set<Long>,
    columns: Int,
) {
    // Chiavi stabili sul contenuto dell'avviso (disambiguate solo per veri duplicati),
    // cosi' espansioni e stato salvabile restano agganciati all'avviso giusto anche
    // quando un altro avviso viene inserito o scade prima in lista — incluse le righe
    // a due colonne su tablet dove una cella puo' scorrere da destra a sinistra.
    val seen = HashMap<String, Int>(alerts.size)
    val keyed = alerts.map { a ->
        val base = "$section-${a.header.hashCode()}-${a.description.hashCode()}-${a.startEpoch}-${a.endEpoch}-${a.routeHashes.hashCode()}"
        val dup = seen.getOrDefault(base, 0)
        seen[base] = dup + 1
        val key = if (dup == 0) base else "$base#$dup"
        key to a
    }
    fluidGridItems(
        items = keyed,
        columns = columns,
        key = { (alertKey, _) -> alertKey },
    ) { (alertKey, alert) ->
        key(alertKey) {
            FluidListGroup {
                AlertCard(alertKey, alert, linee, nowEpoch, mine)
            }
        }
    }
}

@Composable
private fun AlertCard(
    alertKey: String,
    alert: GtfsRtLite.RtAlert,
    /** hash della linea -> (nome, colore), costruita una volta fuori dalla UI. */
    nomiLinee: Map<Long, Pair<String, Int>>,
    nowEpoch: Long,
    mine: Set<Long>,
) {
    // Le linee toccate, coi loro nomi e i loro colori: l'avviso arriva con
    // gli hash, che da soli non dicono niente a nessuno.
    val linee = remember(alert, nomiLinee, mine) {
        alert.routeHashes
            // Le tue davanti.
            //
            // Un avviso in cima a "Sulle tue linee" nomina anche sei linee, e
            // solo due sono tue: sapere quale delle sei ti riguarda voleva
            // dire ricordarsi a memoria cosa passa dalla fermata che hai
            // stellato. L'ordine non lo dice a parole, ma mette al primo
            // posto quella per cui la scheda si e' aperta.
            .sortedByDescending { it in mine }
            .mapNotNull { h -> nomiLinee[h] }
            .distinct()
    }
    val periodo = AlertText.period(alert.startEpoch, alert.endEpoch, nowEpoch)

    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(
            text = alert.header.ifEmpty { "Avviso di servizio" },
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (periodo != null) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = periodo,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        val corpo = AlertText.body(alert.description)
        if (corpo.isNotEmpty() && corpo != alert.header) {
            // Ripiegata, con la porta per aprirla.
            //
            // Gli avvisi veri contengono l'elenco completo del percorso nuovo,
            // fermata per fermata, in due direzioni: uno solo riempie tre
            // schermate. Mostrarli tutti per intero rende l'elenco illeggibile
            // e nasconde gli altri; tagliarli a 220 caratteri, com'era prima,
            // toglie proprio il pezzo che serve. Quindi: sei righe, e chi
            // vuole legge il resto.
            //
            // Salvato, non solo ricordato, e legato ad [alertKey]: da quando
            // ogni avviso e' un elemento suo della lista (o cella di griglia su
            // tablet), uscendo dallo schermo la scheda si scompone, e tornandoci
            // l'avviso aperto si era richiuso sotto il dito.
            var aperto by rememberSaveable(alertKey, key = "$alertKey:aperto") { mutableStateOf(false) }
            // "Leggi tutto" compare se il testo e' stato DAVVERO tagliato.
            //
            // Prima la porta si apriva sopra i 240 caratteri, ma il taglio e'
            // a sei righe: due misure diverse per la stessa cosa. Un avviso
            // di duecento caratteri che su uno schermo stretto occupa sette
            // righe finiva con i puntini e nessun modo di aprirlo — visto
            // sull'emulatore, "Fermata spostata per lavori" tagliato a
            // meta' di "a causa di lav...".
            var troncato by rememberSaveable(alertKey, key = "$alertKey:troncato") { mutableStateOf(false) }
            Spacer(Modifier.height(6.dp))
            Text(
                text = corpo,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (aperto) Int.MAX_VALUE else 6,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                onTextLayout = { if (!aperto) troncato = it.hasVisualOverflow },
            )
            if (troncato || aperto) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (aperto) "Mostra meno" else "Leggi tutto",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .clickable { aperto = !aperto }
                        .padding(vertical = 4.dp),
                )
            }
        }
        if (linee.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for ((nome, colore) in linee.take(12)) {
                    RoutePill(text = nome, colorRgb = colore)
                }
                if (linee.size > 12) {
                    Text(
                        text = "+${linee.size - 12}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else if (alert.routeHashes.isEmpty()) {
            // Non "riguarda tutta la rete": non lo sappiamo.
            //
            // Nel feed vero un avviso intitolato "Nuovo percorso linea 17"
            // arriva senza nessuna linea dichiarata. La regola di GTFS-RT
            // direbbe che senza entita' informate vale per tutti, ma dirlo
            // qui sarebbe una nostra interpretazione spacciata per un fatto.
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Il gestore non dichiara quali linee tocca",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
