package dev.antigravity.fluidtransit.ui.map

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import dev.antigravity.fluidengine.map.icons.Directions
import dev.antigravity.fluidengine.map.icons.NearMe
import dev.antigravity.fluidengine.ui.fluid.FluidAlertAction
import dev.antigravity.fluidengine.ui.fluid.FluidButton
import dev.antigravity.fluidengine.ui.fluid.FluidButtonStyle
import dev.antigravity.fluidengine.ui.fluid.FluidCapsuleAction
import dev.antigravity.fluidengine.ui.fluid.FluidConfirmationDialog
import dev.antigravity.fluidengine.ui.fluid.FluidExpandableSearch
import dev.antigravity.fluidengine.ui.fluid.FluidHairline
import dev.antigravity.fluidengine.ui.fluid.FluidPressGrip
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidengine.ui.fluid.icons.AutoAwesome
import dev.antigravity.fluidengine.ui.fluid.icons.Close
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.History
import dev.antigravity.fluidengine.ui.fluid.icons.Home
import dev.antigravity.fluidengine.ui.fluid.icons.LocationOn
import dev.antigravity.fluidengine.ui.fluid.icons.Mic
import dev.antigravity.fluidengine.ui.fluid.icons.Search
import dev.antigravity.fluidengine.ui.fluid.icons.Star
import dev.antigravity.fluidtransit.data.places.PlacesManager
import dev.antigravity.fluidtransit.ui.icons.DirectionsBus

/** Un suggerimento nel pannello: cosa mostra e dove porta. */
class Suggestion(
    val kind: String, // "stop" | "route" | "place" | "civic" | "saved"
    val key: String,
    val title: String,
    val subtitle: String,
    val colorRgb: Int,
    val lat: Double,
    val lon: Double,
    /**
     * La pertinenza, sulla scala condivisa di `Relevance`: e' cio' che
     * permette di mettere fermate, linee, luoghi e civici in UNA lista sola
     * ordinata per quanto c'entrano, invece di incollare un gruppo dopo
     * l'altro come si faceva fino alla Fase 8.
     */
    val score: Int = 0,
)

/**
 * La barra di ricerca che diventa il proprio pannello.
 *
 * Chiusa e' una capsula di vetro; toccata, **si estende verso il basso**
 * nello stesso pezzo di vetro — niente nuova pagina, niente stacco: la
 * bocciatura della prima versione ("pagina piatta, senza animazione, senza
 * vetro") e' il motivo per cui questo file esiste. Dentro, prima di
 * digitare: ricerche recenti, fermate vicine, linee recenti. Digitando, i
 * risultati.
 */
@Composable
fun SearchGlass(
    backdrop: GlassBackdropState,
    open: Boolean,
    query: String,
    results: List<Suggestion>,
    /**
     * I [results] non sono ancora quelli di [query].
     *
     * Una lista vuota mentre la ricerca lavora non e' "niente con questo
     * nome": e' "non ho ancora finito". Col primo carattere, o con una
     * query che arriva intera dal microfono, il messaggio negativo compariva
     * subito e restava per tutta la digitazione.
     */
    searching: Boolean = false,
    saved: List<Suggestion>,
    recents: List<Suggestion>,
    nearby: List<Suggestion>,
    recentLines: List<Suggestion>,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    onQueryChange: (String) -> Unit,
    onMic: () -> Unit,
    onPick: (Suggestion) -> Unit,
    /** Se c'e', in cima al pannello compare "Calcola un percorso". */
    onPlanRoute: (() -> Unit)? = null,
    /** Se c'e', subito sotto compare "Salva un punto sulla mappa". */
    onPickPoint: (() -> Unit)? = null,
    /** Se c'e', accanto a RECENTI compare "Cancella". */
    onClearRecents: (() -> Unit)? = null,
    /**
     * L'indice degli indirizzi e' pronto.
     *
     * Al primo avvio arriva dopo il resto — sono undici megabyte — e finche'
     * non c'e' gli indirizzi semplicemente non si trovano. Dire "Niente con
     * questo nome" in quel momento e' falso: il nome c'e', e' l'app che non
     * ha ancora finito di scaricare dove guardare.
     */
    placesReady: Boolean = true,
    /**
     * Perche' gli indirizzi non ci sono, quando [placesReady] e' falso.
     *
     * "Si stanno ancora scaricando" e' vero solo se il file sta arrivando. Con
     * la rete a consumo non parte, dopo un errore si riprova da solo fra
     * qualche minuto, e se l'ultimo aggiornamento notturno non li comprende non
     * arriva niente: dirlo sempre prometteva un download che non c'era.
     */
    placesWait: PlacesWait = PlacesWait.DOWNLOADING,
    /**
     * Dove sta la ricerca di fermate e linee: pronta, ancora da costruire
     * (si fa dopo l'apertura degli orari, qualche secondo al primo avvio), o
     * fallita. "Niente con questo nome" si dice solo nel primo caso.
     */
    transitSearch: TransitSearch = TransitSearch.READY,
    /**
     * Cosa si sta cercando, quando non e' "qualcosa".
     *
     * La stessa barra serve a trovare un posto sulla mappa e a compilare una
     * riga del pianificatore, e nel secondo caso continuava a dire "Fermata,
     * linea o luogo…": la domanda giusta e "dove vuoi andare", e chiederla
     * e' meta' della risposta.
     */
    hint: String = "Fermata, linea o luogo…",
    /**
     * Si sta compilando una riga del pianificatore: i risultati non contengono
     * le linee (non sono posti), e le frasi di "niente trovato" non le nominano
     * come inesistenti.
     */
    plannerMode: Boolean = false,
    /** Se c'e', con la barra piena compare il chip "Chiedi ad Aria". */
    onAsk: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val focusManager = LocalFocusManager.current
    var confirmClearRecents by remember { mutableStateOf(false) }
    var hadFocus by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }

    // Prima blocca la riapertura da rimbalzo di focus (`closing = true`), poi
    // toglie il focus e chiude: quando l'unico nodo focalizzabile nella finestra
    // e' la barra di ricerca, `clearFocus` o lo smontaggio della fascia `chips`
    // puo' far rimbalzare il focus sul campo nello stesso frame e riaprirla.
    val closeSearch = {
        closing = true
        focusManager.clearFocus(force = true)
        onClose()
    }

    LaunchedEffect(open) {
        if (!open) {
            closing = true
            focusManager.clearFocus(force = true)
            androidx.compose.runtime.withFrameNanos { }
            closing = false
        } else {
            closing = false
        }
    }

    // Il tasto cambia mestiere con quello che stai facendo: a barra
    // vuota e' il microfono, appena scrivi compare "Chiedi ad Aria" —
    // perche' una frase scritta e' quasi sempre una domanda, non un
    // nome di fermata. Deciso cosi' con l'utente.
    val asking = onAsk != null && query.isNotBlank()
    // La tastiera si sottrae UNA volta sola.
    //
    // `panelListMax` la toglie gia' dall'altezza disponibile: l'elenco parte
    // sotto la barra di ricerca e puo' arrivare fin dove comincia la tastiera.
    // Sotto c'era anche un `imePadding()`, che la toglieva una seconda volta —
    // ma dall'INTERNO della stessa scatola. Misurato su questo telefono: 800 dp
    // di schermo meno 265 di tastiera meno 110 di riserva fanno 425 dp di
    // elenco, e i 265 di spaziatura interna ne lasciavano visibili 160. Due
    // righe e mezza, con sotto un pannello di vetro vuoto alto quanto la
    // tastiera.
    val listMax = panelListMax(480.dp, reserve = AROUND_THE_SEARCH)

    // Un solo corpo di vetro liquido AGSL R35 (`FluidExpandableSearch` su
    // `GlassBody8`): chiusa e' una capsula; al tocco/focus si espande verso
    // il basso nello stesso vetro con separatore `FluidHairline` e goccia `x`
    // esterna quando si digita, senza vetro-su-vetro.
    FluidExpandableSearch(
        query = query,
        onQueryChange = { next ->
            if (!open) onOpen()
            onQueryChange(next)
        },
        expanded = open,
        modifier = modifier.onFocusChanged { state ->
            val nowHasFocus = state.hasFocus
            if (nowHasFocus && !hadFocus && !open && !closing) onOpen()
            hadFocus = nowHasFocus
        },
        backdrop = backdrop,
        placeholder = if (open) hint else "Cerca fermate, linee e luoghi",
        // "Cerca" sulla tastiera apre il primo risultato, che e' il piu'
        // pertinente: prima non faceva niente. Ignorato finche' i risultati
        // della nuova query stanno ancora arrivando, cosi' non apre una riga
        // stantia della ricerca precedente.
        onSearch = { if (!searching) results.firstOrNull()?.let(onPick) },
        autoFocus = open,
        maxResultsHeight = listMax,
        leadingIcon = FluidIcons.Search,
        clearDroplet = true,
        trailing = if (query.isEmpty()) {
            {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    FluidCapsuleAction(
                        icon = FluidIcons.Mic,
                        contentDescription = "Parla",
                        onClick = onMic,
                        tint = MaterialTheme.colorScheme.primary,
                        size = 38.dp,
                    )
                    if (open) {
                        FluidCapsuleAction(
                            icon = FluidIcons.Close,
                            contentDescription = "Chiudi la ricerca",
                            onClick = closeSearch,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            size = 38.dp,
                        )
                    }
                }
            }
        } else {
            // Quando l'utente digita, trailing = null lascia alla barra la
            // goccia `x` in vetro liquido esterna R35; le azioni secondarie
            // ("Chiedi all'assistente" e "Chiudi") vivono nella fascia `chips`.
            null
        },
        chips = if (open && query.isNotEmpty()) {
            {
                // FlowRow invece di Row: su 320 dp o al 200% di scala, dopo lo
                // stacco della goccia `x`, "Chiedi all'assistente" e "Chiudi"
                // vanno a capo puliti invece di schiacciare "Chiudi" fuori schermo.
                FlowRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (asking) {
                        FluidButton(
                            text = "Chiedi ad Aria",
                            onClick = { onAsk?.invoke() },
                            style = FluidButtonStyle.Tinted,
                            leading = {
                                Icon(
                                    imageVector = FluidIcons.AutoAwesome,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            grip = FluidPressGrip.YieldsToScroll,
                        )
                    }
                    FluidButton(
                        text = "Chiudi",
                        onClick = closeSearch,
                        style = FluidButtonStyle.Plain,
                        grip = FluidPressGrip.YieldsToScroll,
                    )
                }
            }
        } else {
            null
        },
    ) {
        // --- il pannello che scende ---------------------------------------
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = listMax)
                .padding(bottom = 10.dp),
        ) {
            // Un carattere e' gia' una domanda: le linee a una cifra
            // sono fra le piu' usate, e "6" e' come si chiamano. Sotto
            // c'era il minimo di due, e chi scriveva 6 vedeva i recenti
            // e le fermate vicine — la risposta a una domanda che non
            // aveva fatto.
            if (query.isNotEmpty()) {
                if (results.isEmpty()) {
                    // Lo stato "in costruzione" o "fallita" della ricerca
                    // di fermate e linee si dice comunque: e' un fatto
                    // nostro, non un'attesa della scansione.
                    if (searching && transitSearch == TransitSearch.READY) return@LazyColumn
                    item {
                        Text(
                            text = if (transitSearch == TransitSearch.BUILDING) {
                                "Sto preparando la ricerca di fermate e linee: " +
                                    "un attimo e riprova."
                            } else if (transitSearch == TransitSearch.FAILED) {
                                "La ricerca di fermate e linee non è riuscita a " +
                                    "partire con gli orari di oggi. Riapri l'app; se " +
                                    "succede ancora, Stato dei dati in Impostazioni " +
                                    "dice cosa non va."
                            } else if (plannerMode && query.length == 1) {
                                // Le linee qui sono filtrate via: dire che
                                // nessuna si chiama cosi' sarebbe falso.
                                dev.antigravity.fluidtransit.routing.SearchText.PLANNER_ONE_CHAR
                            } else if (plannerMode && placesReady) {
                                dev.antigravity.fluidtransit.routing.SearchText.PLANNER_NONE
                            } else if (query.length == 1) {
                                // "Prova con meno lettere" con una lettera
                                // sola non vuol dire niente, e con un
                                // carattere si cercano solo le sigle.
                                "Nessuna linea si chiama così. Per le fermate " +
                                    "e i luoghi servono almeno due lettere."
                            } else if (placesReady) {
                                "Niente con questo nome. Prova con meno lettere."
                            } else {
                                (
                                    if (plannerMode) {
                                        dev.antigravity.fluidtransit.routing.SearchText
                                            .PLANNER_STOPS_ONLY
                                    } else {
                                        "Fermate e linee non ne hanno. "
                                    }
                                    ) + when (placesWait) {
                                    PlacesWait.DOWNLOADING ->
                                        "Gli indirizzi e i luoghi si stanno ancora " +
                                            "scaricando: ci vuole qualche minuto, la " +
                                            "prima volta."

                                    PlacesWait.WIFI ->
                                        "Gli indirizzi e i luoghi arrivano da soli col " +
                                            "Wi-Fi: per ora non sono sul telefono."

                                    PlacesWait.FAILED ->
                                        "Gli indirizzi e i luoghi non si sono scaricati: " +
                                            "riprovo da solo fra qualche minuto."

                                    PlacesWait.ABSENT ->
                                        "Gli indirizzi e i luoghi non sono ancora sul " +
                                            "telefono."
                                }
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                        )
                    }
                } else {
                    val chiavi = dev.antigravity.fluidtransit.ui.common.uniqueKeys(
                        results.map { "${it.kind}:${it.key}" },
                    )
                    items(results.size, key = { chiavi[it] }) { i ->
                        SuggestionRow(results[i], onPick, divider = i > 0)
                    }
                }
            } else {
                // L'ingresso al pianificatore, come deciso: qui e non
                // con un tasto in piu' sulla mappa. Prima un percorso si
                // poteva calcolare solo trovando prima la destinazione, e
                // sempre partendo da dove sei.
                if (onPlanRoute != null) {
                    item {
                        SearchEntryRow(
                            icon = FluidIcons.Directions,
                            title = "Calcola un percorso",
                            subtitle = "Da un punto qualsiasi a un altro",
                            onClick = onPlanRoute,
                        )
                    }
                }
                // Il tieni-premuto c'e' sempre stato, ma non lo diceva niente:
                // chi cerca un posto senza indirizzo lo cerca qui, e non lo
                // trova perche' un nome da scrivere non c'e'.
                if (onPickPoint != null) {
                    item {
                        SearchEntryRow(
                            icon = FluidIcons.LocationOn,
                            title = "Salva un punto sulla mappa",
                            subtitle = "Anche dove non c'è un indirizzo",
                            onClick = onPickPoint,
                        )
                    }
                }
                if (saved.isNotEmpty()) {
                    item { SectionLabel("I tuoi posti", FluidIcons.Star) }
                    items(saved.size) { i -> SuggestionRow(saved[i], onPick, divider = i > 0) }
                }
                if (recents.isNotEmpty()) {
                    item {
                        // Lo storico si poteva riempire e non svuotare.
                        // Un elenco di posti dove si e' stati e' una cosa
                        // personale: doversi disinstallare l'app per
                        // toglierlo e' una risposta che non va data.
                        SectionLabel(
                            "Recenti",
                            FluidIcons.History,
                            action = if (onClearRecents != null) "Cancella" else null,
                            onAction = if (onClearRecents != null) ({ confirmClearRecents = true }) else null,
                        )
                    }
                    items(recents.size) { i -> SuggestionRow(recents[i], onPick, divider = i > 0) }
                }
                if (nearby.isNotEmpty()) {
                    item { SectionLabel("Fermate vicine", FluidIcons.NearMe) }
                    items(nearby.size) { i -> SuggestionRow(nearby[i], onPick, divider = i > 0) }
                }
                if (recentLines.isNotEmpty()) {
                    item { SectionLabel("Linee recenti", FluidIcons.History) }
                    items(recentLines.size) { i ->
                        SuggestionRow(recentLines[i], onPick, divider = i > 0)
                    }
                }
                if (recents.isEmpty() && nearby.isEmpty() && recentLines.isEmpty()) {
                    item {
                        Text(
                            text = "Scrivi il nome di una fermata o il numero di una linea.\nQuello che cerchi resterà qui per la prossima volta.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                        )
                    }
                }
            }
        }
    }

    if (onClearRecents != null) {
        FluidConfirmationDialog(
            visible = confirmClearRecents,
            onDismissRequest = { confirmClearRecents = false },
            title = "Cancellare le ricerche recenti?",
            actions = listOf(
                FluidAlertAction(
                    label = "Svuota recenti",
                    emphasis = FluidAlertAction.Emphasis.Destructive,
                    onClick = onClearRecents,
                ),
            ),
        )
    }
}

@Composable
private fun SectionLabel(
    text: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    /** Una parola in coda, quando la sezione ha qualcosa da offrire. */
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(top = 14.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = text.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (action != null && onAction != null) {
            Text(
                text = action,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                // Una parola con due dp di margine era tutto il bersaglio: il
                // tocco per cancellare i recenti finiva spesso sulla riga sotto.
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clickable(
                        interactionSource = androidx.compose.runtime.remember {
                            androidx.compose.foundation.interaction.MutableInteractionSource()
                        },
                        indication = null,
                        role = androidx.compose.ui.semantics.Role.Button,
                        onClick = onAction,
                    )
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun SuggestionRow(s: Suggestion, onPick: (Suggestion) -> Unit, divider: Boolean) {
    if (divider) FluidHairline(modifier = Modifier.padding(horizontal = 20.dp))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onPick(s) }
            .padding(horizontal = 20.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (s.kind == "route") {
            RoutePill(
                text = s.title,
                colorRgb = s.colorRgb,
            )
            Text(
                text = s.subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        } else {
            // I risultati sono mescolati per pertinenza, quindi l'icona non
            // e' decorazione: e' l'unica cosa che dice se quella riga e' una
            // fermata, un posto, un indirizzo o un tuo salvataggio.
            Icon(
                imageVector = when (s.kind) {
                    "stop" -> FluidIcons.DirectionsBus
                    "civic" -> FluidIcons.Home
                    "saved" -> FluidIcons.Star
                    else -> FluidIcons.LocationOn
                },
                // Detta anche a chi non la vede: con un lettore di schermo la
                // riga si leggeva col solo nome, e "Piazza Dalmazia" fermata e
                // "Piazza Dalmazia" piazza erano la stessa cosa.
                contentDescription = when (s.kind) {
                    "stop" -> "Fermata"
                    "civic" -> "Indirizzo"
                    "saved" -> "Posto salvato"
                    else -> "Luogo"
                },
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = s.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (s.subtitle.isNotEmpty()) {
                    Text(
                        text = s.subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** Lo stato della ricerca di fermate e linee, per le parole del "niente". */
enum class TransitSearch { READY, BUILDING, FAILED }

/** Perche' gli indirizzi e i luoghi non ci sono, per le parole del "niente". */
enum class PlacesWait { DOWNLOADING, WIFI, FAILED, ABSENT }

/**
 * Dallo stato di chi scarica i luoghi a cosa dire nella barra.
 *
 * Con `Missing` non si promette niente: e' lo stato di prima del primo
 * tentativo e anche quello di un aggiornamento senza luoghi, e in nessuno dei
 * due c'e' un download di cui parlare.
 */
internal fun placesWaitOf(state: PlacesManager.State): PlacesWait = when (state) {
    is PlacesManager.State.Downloading -> PlacesWait.DOWNLOADING
    is PlacesManager.State.WaitingForWifi -> PlacesWait.WIFI
    is PlacesManager.State.Failed -> PlacesWait.FAILED
    is PlacesManager.State.Missing, is PlacesManager.State.Ready -> PlacesWait.ABSENT
}

/** Un ingresso in cima al pannello di ricerca: porta altrove, non cerca. */
@Composable
private fun SearchEntryRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Column {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
