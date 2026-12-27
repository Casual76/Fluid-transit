package dev.antigravity.fluidtransit.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.antigravity.fluidengine.ui.fluid.FluidAmbient
import dev.antigravity.fluidengine.ui.fluid.FluidColumnSection
import dev.antigravity.fluidengine.ui.fluid.FluidColumnsDefaults
import dev.antigravity.fluidengine.ui.fluid.FluidHeroTone
import dev.antigravity.fluidengine.ui.fluid.FluidScreen
import dev.antigravity.fluidengine.ui.fluid.fluidColumns
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Refresh
import dev.antigravity.fluidengine.ui.fluid.rememberFluidScreenMetrics
import dev.antigravity.fluidengine.ui.theme.FluidListDivider
import dev.antigravity.fluidengine.ui.theme.FluidListGroup
import dev.antigravity.fluidengine.ui.theme.FluidListRow
import dev.antigravity.fluidengine.ui.theme.FluidSectionTitle
import dev.antigravity.fluidtransit.FluidTransitApp
import dev.antigravity.fluidtransit.data.bundle.BundleFailure
import dev.antigravity.fluidtransit.data.bundle.BundleManager.BundleState
import dev.antigravity.fluidtransit.data.bundle.BundleManager.UpdateOffer
import dev.antigravity.fluidtransit.data.bundle.BundleRefreshPolicy
import dev.antigravity.fluidtransit.data.places.PlacesManager
import dev.antigravity.fluidtransit.data.time.UiClock
import dev.antigravity.fluidtransit.routing.BundleReader
import dev.antigravity.fluidtransit.routing.Coverage
import dev.antigravity.fluidtransit.routing.DepartureText
import dev.antigravity.fluidtransit.routing.Ftb
import dev.antigravity.fluidtransit.routing.ServiceDays
import dev.antigravity.fluidtransit.routing.Words
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.system.measureNanoTime

/** A mezzanotte puo' restare in strada una notturna, ma manca il totale del nuovo giorno. */
internal class DataStatusDay(reader: BundleReader?, now: Instant) {
    val date = now.atZone(Ftb.ROME).toLocalDate()
    val warning = reader?.let { DepartureText.warning(ServiceDays.coverage(it, now, now)) }

    fun realtimeMeta(status: Coverage.Stato?): String = when {
        warning != null || status == null -> "—"
        else -> status.percento?.let { "${status.seguite} di ${status.inViaggio} · $it%" } ?: "niente in strada"
    }
}

/**
 * Lo stato dei dati, in italiano comprensibile.
 *
 * E' la schermata diagnostica del piano: il trip_id + giorno di servizio e'
 * l'unica chiave condivisa fra bundle, RAPTOR e realtime, e quando si rompe
 * i sintomi appaiono lontano dalla causa. I cinque campi si accendono mano a
 * mano che le fasi arrivano; quelli non ancora attivi lo dicono, invece di
 * mostrare un trattino muto. Su tablet (>= 600 dp, D-05) le cinque sezioni si
 * affiancano su due colonne in vetro sopra il canvas ambientale.
 */
@Composable
fun DataStatusScreen(app: FluidTransitApp, onBack: () -> Unit) {
    val state by app.bundleManager.state.collectAsStateWithLifecycle()
    val ready = state as? BundleState.Ready
    val battito = remember { UiClock.ticks() }
    val adesso by battito.collectAsStateWithLifecycle(initialValue = remember { Instant.now().epochSecond })
    val now = Instant.ofEpochSecond(adesso)
    val day = DataStatusDay(ready?.reader, now)

    // Le spiegazioni lunghe si aprono, non stanno sempre aperte.
    //
    // Ogni riga di questa schermata portava sotto il titolo un paragrafo di
    // tre o quattro righe: messe in fila facevano un muro di testo, e una
    // schermata fatta di muri sembra un file di log anche quando dice cose
    // giuste. Il paragrafo non e' sparito — serve, ed e' il motivo per cui
    // questa schermata esiste — ma adesso lo si chiede toccando la riga.
    var aperta by remember { mutableStateOf<String?>(null) }

    // Questa schermata e' quella che dice se il tempo reale e' vivo, quindi
    // non puo' limitarsi a rileggere l'ultimo giro di qualcun altro. Quando si
    // entra qui la mappa, che e' chi scarica, resta ferma a CREATED sotto la
    // pila: il numero restava quello di quando si era lasciata la mappa
    // ("40 s") per quanto si restasse qui, e un proxy morto nel frattempo non
    // si poteva vedere. Si interroga all'apertura e poi al ritmo della mappa,
    // solo finche' la schermata e' visibile.
    val rt = app.realtime
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(Unit) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                // Un errore di rete non deve fermare il giro: e' proprio
                // quello che la schermata sta cercando di mostrare, e lo
                // mostra lo stato del client, non un'eccezione qui.
                runCatching { rt.refreshVehicles() }
                runCatching { rt.refreshDelays() }
                runCatching { rt.refreshPredictions() }
                delay(rt.vehiclesIntervalMs())
            }
        }
    }

    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    val refreshNow: () -> Unit = {
        if (!refreshing) {
            refreshing = true
            scope.launch {
                runCatching { rt.refreshVehicles() }
                runCatching { rt.refreshDelays() }
                runCatching { rt.refreshPredictions() }
                app.bundleManager.refreshOnForeground()
                delay(500)
                refreshing = false
            }
        }
    }

    val metrics = rememberFluidScreenMetrics()
    val columns = metrics.columns(minColumn = 260.dp, maxColumns = 2)
    val ambient = remember { FluidAmbient(tone = FluidHeroTone.Primary) }

    FluidScreen(
        title = "Stato dei dati",
        onBack = onBack,
        isRefreshing = refreshing,
        onRefresh = refreshNow,
        ambient = ambient,
        metrics = metrics,
        contentMaxWidth = FluidColumnsDefaults.WideContentMaxWidth,
        toolbar = {
            button(
                id = "refresh",
                icon = FluidIcons.Refresh,
                label = "Aggiorna stato dei dati",
                enabled = !refreshing,
                onClick = refreshNow,
            )
        },
    ) {
        val sections = listOf(
            FluidColumnSection(key = "ds-bundle") {
                Column {
                    FluidSectionTitle(eyebrow = "Orari", title = "Il bundle")
                    Spacer(Modifier.height(10.dp))
                    FluidListGroup(glass = true) {
                        when (val s = state) {
                            is BundleState.Ready -> {
                                val r = s.reader
                                // Quanto manca alla fine della validita'. Oltre quella
                                // data l'app rispondeva "nessun passaggio" a
                                // qualunque domanda, senza mai dire che il motivo era
                                // che gli orari erano finiti: sembrava un guasto.
                                val today = day.date
                                val daysLeft = java.time.temporal.ChronoUnit.DAYS
                                    .between(today, r.feedEnd)
                                // Le date a parole: qui c'era `LocalDate.toString()`,
                                // cioe' "Validi dal 2026-09-15 al 2026-10-05". Si
                                // capisce, ma e' la data di un file di log, e per
                                // sapere se scadono presto bisogna contare sulle dita.
                                // Dentro "dal … al …" i nomi dei giorni vicini non
                                // stanno: "Validi dal ieri al 5 ottobre".
                                val dal = dev.antigravity.fluidtransit.routing.Times
                                    .dateLabel(r.feedStart, today, relative = false)
                                val al = dev.antigravity.fluidtransit.routing.Times
                                    .dateLabel(r.feedEnd, today, relative = false)
                                FluidListRow(
                                    title = "Orari caricati",
                                    subtitle = when {
                                        daysLeft < 0 ->
                                            "SCADUTI il $al. Gli orari non coprono più oggi: " +
                                                "finché non arriva un bundle nuovo, molte ricerche " +
                                                "non troveranno passaggi."
                                        daysLeft <= 3 ->
                                            "Validi dal $dal al $al — in scadenza"
                                        else -> "Validi dal $dal al $al"
                                    },
                                    meta = when {
                                        daysLeft < 0 -> "scaduti"
                                        // "2 g" era un'abbreviazione che non usa nessuno.
                                        daysLeft <= 3 -> Words.count(daysLeft.toInt(), "giorno", "giorni")
                                        else -> "ok"
                                    },
                                )
                                // Gli orari nuovi che aspettano una decisione.
                                //
                                // Con gli orari in scadenza e la rete a consumo l'app non
                                // scarica da sola: chiede. La domanda sta qui, sotto la
                                // riga che dice che gli orari stanno finendo, e non sulla
                                // schermata di benvenuto: l'app gli orari li ha gia', e
                                // mentre si decide deve restare in piedi com'e'.
                                val offerta by app.bundleManager.updateOffer.collectAsStateWithLifecycle()
                                val motivo = if (daysLeft < 0) {
                                    "Gli orari in tasca sono scaduti."
                                } else {
                                    "Gli orari in tasca stanno per scadere."
                                }
                                when (val o = offerta) {
                                    null -> Unit

                                    is UpdateOffer.Offered -> {
                                        FluidListDivider()
                                        FluidListRow(
                                            title = "Aggiorna gli orari, circa ${BundleRefreshPolicy.megabytes(o.bytes)} MB su rete mobile",
                                            // "L'ultimo controllo" e non "sei": la rete puo'
                                            // essere cambiata da quando la domanda e' stata
                                            // fatta, e la riga non si ricalcola da sola.
                                            subtitle = "$motivo L'ultimo controllo l'ho fatto su rete mobile, " +
                                                "e lì non scarico senza chiedere.",
                                            onClick = app.bundleManager::acceptUpdateOnMetered,
                                        )
                                        FluidListDivider()
                                        FluidListRow(
                                            title = "Aspetta il Wi-Fi",
                                            subtitle = "Gli orari nuovi arrivano da soli appena c'è un Wi-Fi",
                                            onClick = app.bundleManager::waitForWifiToUpdate,
                                        )
                                    }

                                    is UpdateOffer.WaitingForWifi -> {
                                        FluidListDivider()
                                        FluidListRow(
                                            title = "Aspetto il Wi-Fi per aggiornare gli orari",
                                            subtitle = "$motivo Appena c'è una rete non a consumo, parto da solo.",
                                            meta = "in attesa",
                                        )
                                        FluidListDivider()
                                        FluidListRow(
                                            title = "Aggiorna ora, circa ${BundleRefreshPolicy.megabytes(o.bytes)} MB su rete mobile",
                                            subtitle = "Non aspetto più: scarico con la rete che c'è",
                                            onClick = app.bundleManager::acceptUpdateOnMetered,
                                        )
                                    }

                                    is UpdateOffer.Downloading -> {
                                        FluidListDivider()
                                        FluidListRow(
                                            title = "Sto scaricando gli orari nuovi",
                                            subtitle = "Puoi continuare a usare l'app: a scaricamento finito gli orari si sostituiscono da soli",
                                            meta = "${(o.progress * 100).toInt()}%",
                                        )
                                    }

                                    is UpdateOffer.Failed -> {
                                        FluidListDivider()
                                        FluidListRow(
                                            title = "Aggiornamento degli orari non riuscito",
                                            // La stessa frase della schermata di
                                            // benvenuto, col testo tecnico appresso.
                                            subtitle = BundleFailure.words(o.message)
                                                .let { p -> p.title + (p.technical?.let { "\n$it" } ?: "") },
                                            meta = "errore",
                                        )
                                        FluidListDivider()
                                        FluidListRow(
                                            title = "Riprova ora",
                                            subtitle = "Usa la rete che c'è, anche se è mobile",
                                            onClick = app.bundleManager::acceptUpdateOnMetered,
                                        )
                                    }
                                }
                                FluidListDivider()
                                FluidListRow(
                                    title = "Versione dei dati",
                                    subtitle = "L'impronta del bundle: cambia a ogni aggiornamento notturno",
                                    meta = java.lang.Long.toHexString(s.buildId).takeLast(8),
                                )
                                FluidListDivider()
                                FluidListRow(
                                    title = "Contenuto",
                                    subtitle = "%,d fermate · %,d linee · %,d corse"
                                        .format(r.stopCount, r.routeCount, r.tripCount).replace(',', '.'),
                                )
                                val queryMicros = remember(s.buildId) {
                                    var result = 0L
                                    val nanos = measureNanoTime {
                                        result = r.nextDepartures(stop = 0, now = now, limit = 5).size.toLong()
                                    }
                                    nanos / 1000 + (result * 0) // il risultato tiene viva la query
                                }
                                // La ricerca per nome ha un indice suo, costruito dopo
                                // gli orari: la barra, quando non c'e', rimanda qui, e
                                // qui non c'era niente che ne parlasse.
                                val indice by app.searchIndex.collectAsStateWithLifecycle()
                                val indiceFallito by app.searchIndexFailed.collectAsStateWithLifecycle()
                                FluidListDivider()
                                FluidListRow(
                                    title = "Ricerca di fermate e linee",
                                    subtitle = when {
                                        indice != null -> "Trova fermate e linee per nome"
                                        indiceFallito -> "Non siamo riusciti a prepararla: riapri l'app. " +
                                            "Gli orari e la mappa funzionano lo stesso"
                                        else -> "Si prepara dopo gli orari, in qualche secondo"
                                    },
                                    meta = when {
                                        indice != null -> "pronta"
                                        indiceFallito -> "non riuscita"
                                        else -> "in preparazione"
                                    },
                                )
                                FluidListDivider()
                                FluidListRow(
                                    title = "Velocità di ricerca",
                                    subtitle = "Quanto ci ha messo l'ultima ricerca di passaggi",
                                    // Microsecondi in faccia a chi apre le impostazioni non
                                    // dicono niente: si dice se e' veloce, e quanto.
                                    meta = if (queryMicros < 1000) "istantanea" else "${queryMicros / 1000} ms",
                                )
                            }

                            is BundleState.Failed -> FluidListRow(
                                title = "Orari non scaricati",
                                // La stessa frase della schermata di benvenuto, e
                                // col testo tecnico appresso: qui c'era il
                                // messaggio dell'eccezione nudo.
                                subtitle = BundleFailure
                                    .words(s.message)
                                    .let { p -> p.title + (p.technical?.let { "\n$it" } ?: "") },
                                meta = "errore",
                            )

                            else -> FluidListRow(
                                title = "Download in corso",
                                subtitle = "Gli orari stanno arrivando",
                            )
                        }
                    }
                }
            },
            FluidColumnSection(key = "ds-realtime") {
                Column {
                    FluidSectionTitle(eyebrow = "Tempo reale", title = "I bus vivi")
                    Spacer(Modifier.height(10.dp))
                    val rtStatus by app.realtime.status.collectAsStateWithLifecycle()
                    val resolvedPct by app.realtime.resolvedPercent.collectAsStateWithLifecycle()
                    FluidListGroup(glass = true) {
                        FluidListRow(
                            title = "Collegamento",
                            subtitle = when (rtStatus.source) {
                                dev.antigravity.fluidtransit.data.rt.RealtimeClient.Source.PROXY ->
                                    "Dal nostro proxy: la strada normale"
                                dev.antigravity.fluidtransit.data.rt.RealtimeClient.Source.DIRECT ->
                                    "Direttamente dalla Regione: il proxy non rispondeva"
                                dev.antigravity.fluidtransit.data.rt.RealtimeClient.Source.SCHEDULE_ONLY ->
                                    "Niente dati live: valgono gli orari programmati"
                            } + (rtStatus.lastError?.let { " · ultimo errore: $it" } ?: ""),
                            meta = when (rtStatus.source) {
                                dev.antigravity.fluidtransit.data.rt.RealtimeClient.Source.PROXY -> "proxy"
                                dev.antigravity.fluidtransit.data.rt.RealtimeClient.Source.DIRECT -> "diretto"
                                dev.antigravity.fluidtransit.data.rt.RealtimeClient.Source.SCHEDULE_ONLY -> "orari"
                            },
                        )
                        // L'eta' cresce col battito comune: il numero dell'ultimo giro
                        // e' "quanto era vecchio allora", e scriverlo fermo dava
                        // "40 s" anche dieci minuti dopo.
                        val etaAdesso = rtStatus.ageAt(now)
                        val controllato = rtStatus.polledAt?.let {
                            "controllato alle " + dev.antigravity.fluidtransit.routing.Times.hhmm(it.epochSecond)
                        }
                        FluidListDivider()
                        FluidListRow(
                            title = "Età del dato",
                            subtitle = if (aperta == "Età del dato") {
                                "Quanto è vecchia l'ultima posizione, rispetto all'origine. L'origine si rigenera ogni ~2 minuti: sotto i cinque minuti è normale." +
                                    (controllato?.let { " Ultimo giro: $it." } ?: "")
                            } else {
                                "Quanto è vecchia l'ultima posizione" + (controllato?.let { " · $it" } ?: "")
                            },
                            meta = etaAdesso?.let { Words.age(it) } ?: "—",
                            onClick = { aperta = if (aperta == "Età del dato") null else "Età del dato" },
                        )
                        FluidListDivider()
                        FluidListRow(
                            title = "Veicoli e ritardi",
                            subtitle = if (aperta == "Veicoli e ritardi") {
                                "Quanti bus vivi e quante corse con un ritardo dichiarato nell'ultimo aggiornamento. Si rinnovano finché questa schermata è aperta."
                            } else {
                                "Bus vivi e ritardi dell'ultimo giro"
                            },
                            meta = "${rtStatus.vehicleCount} · ${rtStatus.delayCount}",
                            onClick = { aperta = if (aperta == "Veicoli e ritardi") null else "Veicoli e ritardi" },
                        )
                        // `liveVersion` non si legge per il suo valore: si legge perche'
                        // cambia a ogni giro di tempo reale assorbito, e senza di lui
                        // questa riga resterebbe ferma al primo numero letto.
                        val liveVersion by app.liveVersion.collectAsStateWithLifecycle()
                        val withVehicle by app.tripsWithVehicle.collectAsStateWithLifecycle()
                        val tracked = remember(liveVersion) { app.delayModel.size }
                        // Quanta della rete che sta viaggiando adesso e' seguita.
                        //
                        // "Corse seguite adesso: 1650" non vuol dire niente da solo:
                        // e' tutto se le corse in strada sono milleseicento ed e' un
                        // terzo se sono cinquemila. La scansione degli orari costa
                        // qualche decina di millisecondi, quindi sta fuori dal filo
                        // del disegno e si rifa' a ogni giro di tempo reale: aprendo
                        // questa schermata a processo appena nato il primo conto cadeva
                        // prima che i ritardi fossero risolti, e la riga restava a
                        // "0 di 1274" per due minuti proprio mentre sopra si contavano
                        // duemila ritardi scaricati.
                        val copertura by produceState<Coverage.Stato?>(null, ready, liveVersion, day.date) {
                            val r = ready?.reader
                            value = if (r == null || day.warning != null) {
                                null
                            } else {
                                withContext(Dispatchers.Default) {
                                    runCatching {
                                        Coverage.now(r, now, app.departureBoards.live(r))
                                    }.getOrNull()
                                }
                            }
                        }
                        FluidListDivider()
                        FluidListRow(
                            title = "Copertura del tempo reale",
                            subtitle = if (day.warning != null) {
                                if (aperta == "Copertura del tempo reale") day.warning.message else day.warning.title
                            } else if (aperta == "Copertura del tempo reale") {
                                "Quante delle corse che gli ORARI dicono in strada in questo momento hanno qualcosa dal vivo. È la risposta alla domanda che viene guardando un tabellone dove metà delle righe dicono \"orario da tabella\": non è un aggancio fallito, sono corse di cui il feed non parla."
                            } else {
                                "Quanta parte dei bus in strada è seguita"
                            },
                            meta = day.realtimeMeta(copertura),
                            onClick = { aperta = if (aperta == "Copertura del tempo reale") null else "Copertura del tempo reale" },
                        )
                        FluidListDivider()
                        FluidListRow(
                            title = "Corse seguite adesso",
                            subtitle = if (aperta == "Corse seguite adesso") {
                                "Quante corse hanno un ritardo in memoria, e quante hanno un mezzo vivo. È da queste che escono i minuti veri nei tabelloni: se la prima è zero mentre i ritardi scaricati sono tanti, il feed e gli orari non si stanno agganciando. Comprende le corse che devono ancora partire, quindi può essere più grande del numero di corse in strada."
                            } else {
                                "Corse con un ritardo in memoria"
                            },
                            meta = "$tracked · ${withVehicle.size} coi mezzi",
                            onClick = { aperta = if (aperta == "Corse seguite adesso") null else "Corse seguite adesso" },
                        )
                        val predictions by app.realtime.predictions.collectAsStateWithLifecycle()
                        FluidListDivider()
                        FluidListRow(
                            title = "Previsioni fermata per fermata",
                            subtitle = if (aperta == "Previsioni fermata per fermata") {
                                "Quante corse arrivano col ritardo dichiarato a OGNI fermata, e non con un numero solo da propagare a mano. È quello che fa combaciare i minuti con quelli ufficiali: dove non arrivano, i numeri restano una nostra stima e l'app lo dice."
                            } else {
                                "Corse col ritardo dichiarato a ogni fermata"
                            },
                            meta = predictions?.let { set ->
                                val punti = set.byTripHash.values.sumOf { it.points.size }
                                Words.count(set.byTripHash.size, "corsa", "corse") + " · " +
                                    Words.count(punti, "punto", "punti") +
                                    if (set.truncated) " · ridotte" else ""
                            } ?: "—",
                            onClick = { aperta = if (aperta == "Previsioni fermata per fermata") null else "Previsioni fermata per fermata" },
                        )
                        val agganciate by app.livePredictions.collectAsStateWithLifecycle()
                        FluidListDivider()
                        FluidListRow(
                            title = "Previsioni agganciate",
                            subtitle = if (aperta == "Previsioni agganciate") {
                                "Una previsione serve solo se si sa a quale corsa e a quale fermata appartiene: la corsa si riconosce dall'identificatore, la fermata confrontando le due estremità della sequenza con quelle degli orari. Quelle che non si agganciano tornano a essere una nostra stima, e finché questo numero non c'era la cosa non si vedeva da nessuna parte."
                            } else {
                                "Quante si attaccano alla corsa e alla fermata giuste"
                            },
                            meta = agganciate?.let { p ->
                                val dal = predictions?.byTripHash?.size ?: p.risolte
                                "${p.agganciate} di $dal"
                            } ?: "—",
                            onClick = { aperta = if (aperta == "Previsioni agganciate") null else "Previsioni agganciate" },
                        )
                        FluidListDivider()
                        FluidListRow(
                            title = "Corse riconosciute",
                            subtitle = if (aperta == "Corse riconosciute") {
                                "Quanti bus del feed live combaciano con gli orari del bundle. Le due generazioni di dati non sono mai sincronizzate del tutto."
                            } else {
                                "Bus del feed che combaciano con gli orari"
                            },
                            meta = resolvedPct?.let { "$it%" } ?: "—",
                            onClick = { aperta = if (aperta == "Corse riconosciute") null else "Corse riconosciute" },
                        )
                    }
                }
            },
            // --- il confronto con la fonte ------------------------------------
            //
            // Tutto quello che c'e' sopra l'app lo sa di se stessa: quanti mezzi
            // ha scaricato, quante corse ha agganciato, quanto e' vecchio il
            // dato. Nessuna di quelle righe puo' rispondere a "e questi numeri
            // sono giusti?", perche' per rispondere bisogna guardare da fuori.
            //
            // Due volte al giorno un banco fa proprio questo: scarica il feed
            // grezzo della Regione e la sezione che il proxy serve all'app, e
            // confronta i ritardi uno per uno. Il verdetto viveva nei log di un
            // workflow; adesso arriva qui.
            FluidColumnSection(key = "ds-fidelity") {
                Column {
                    FluidSectionTitle(eyebrow = "Fonte", title = "I numeri, confrontati")
                    Spacer(Modifier.height(10.dp))
                    val nowEpoch = remember { System.currentTimeMillis() / 1000 }
                    val esito by produceState<dev.antigravity.fluidtransit.data.fidelity.FidelityCheck.Esito?>(
                        initialValue = null,
                    ) {
                        value = dev.antigravity.fluidtransit.data.fidelity.FidelityCheck.fetch()
                    }
                    // Finche' non e' arrivata risposta la riga dice "sto chiedendo",
                    // non "non ancora": erano due stati raccontati come uno.
                    val parole = dev.antigravity.fluidtransit.routing.FidelityText.words(
                        esito?.verdict,
                        nowEpoch,
                        reachable = esito?.reachable ?: true,
                    )
                    FluidListGroup(glass = true) {
                        FluidListRow(
                            title = parole.title,
                            subtitle = parole.detail,
                        )
                    }
                }
            },
            FluidColumnSection(key = "ds-places") {
                Column {
                    FluidSectionTitle(eyebrow = "Luoghi", title = "Il geocoding offline")
                    Spacer(Modifier.height(10.dp))
                    val placesState by app.placesManager.state.collectAsStateWithLifecycle()
                    FluidListGroup(glass = true) {
                        when (val p = placesState) {
                            is PlacesManager.State.Ready -> FluidListRow(
                                title = "Luoghi caricati",
                                subtitle = "%,d fra POI e località · %,d vie con civici · %,d numeri"
                                    .format(p.reader.fastCount, p.reader.streetCount, p.reader.civiciCount)
                                    .replace(',', '.'),
                                meta = "ok",
                            )

                            is PlacesManager.State.Downloading -> FluidListRow(
                                title = "Luoghi in arrivo",
                                subtitle = "L'indice dei posti della Toscana si sta scaricando",
                            )

                            // Ognuna delle cose che non sono "in arrivo" ha la sua
                            // frase. C'era una frase sola, "Arrivano da soli col
                            // Wi-Fi", e non era vera: il file si provava una volta
                            // per processo e poi mai piu', quindi un Wi-Fi arrivato
                            // a app aperta non scaricava niente, e un errore di rete
                            // lasciava la stessa promessa a chi non aveva mai avuto
                            // una rete a consumo.
                            is PlacesManager.State.WaitingForWifi -> FluidListRow(
                                title = "Luoghi in attesa del Wi-Fi",
                                subtitle = "Sono un file grosso: li scarico da solo appena c'è un Wi-Fi. " +
                                    "Fino ad allora la ricerca trova fermate e linee",
                                meta = "in attesa",
                            )

                            is PlacesManager.State.Failed -> FluidListRow(
                                title = "Luoghi non scaricati",
                                subtitle = "Il download non è riuscito: riprovo da solo fra qualche minuto " +
                                    "e a ogni riapertura. Fino ad allora la ricerca trova fermate e linee" +
                                    (BundleFailure.words(p.message).technical?.let { "\n$it" } ?: ""),
                                meta = "errore",
                            )

                            // Non ancora provato, o l'ultimo aggiornamento notturno
                            // non li comprende: in nessuno dei due casi c'e' da
                            // promettere qualcosa.
                            else -> FluidListRow(
                                title = "Luoghi non ancora scaricati",
                                subtitle = "Per ora la ricerca trova fermate e linee",
                                meta = "—",
                            )
                        }
                    }
                }
            },
            FluidColumnSection(key = "ds-network") {
                Column {
                    FluidSectionTitle(eyebrow = "Rete", title = "La mappa")
                    Spacer(Modifier.height(10.dp))
                    FluidListGroup(glass = true) {
                        val asked = dev.antigravity.fluidtransit.ui.map.MapNetworkStats
                            .pmtilesHeadRequests.get()
                        val fetched = dev.antigravity.fluidtransit.ui.map.MapNetworkStats
                            .pmtilesHeadDownloads.get()
                        FluidListRow(
                            title = "Riletture PMTiles evitate",
                            subtitle = "MapLibre rilegge la testa dell'archivio delle tratte a ogni " +
                                "tile; da questa sessione le serviamo noi dalla memoria",
                            meta = if (asked > 0) "${asked - fetched} su $asked" else "—",
                        )
                    }
                }
            },
        )

        fluidColumns(
            key = "data-status-columns",
            columns = columns,
            sections = sections,
        )
    }
}
