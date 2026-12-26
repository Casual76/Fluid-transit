package dev.antigravity.fluidtransit.ui.map

import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import dev.antigravity.fluidengine.ui.fluid.icons.Close
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.MyLocation
import dev.antigravity.fluidengine.ui.fluid.icons.Schedule
import dev.antigravity.fluidtransit.ui.icons.DirectionsWalk
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.antigravity.fluidengine.ui.fluid.FluidButton
import dev.antigravity.fluidengine.ui.fluid.FluidButtonStyle
import dev.antigravity.fluidengine.ui.fluid.FluidCapsuleAction
import dev.antigravity.fluidengine.ui.fluid.FluidCheckbox
import dev.antigravity.fluidengine.ui.fluid.FluidGlassButtonStyle
import dev.antigravity.fluidengine.ui.fluid.FluidGlassTabs
import dev.antigravity.fluidengine.ui.fluid.FluidGlassTabsSize
import dev.antigravity.fluidengine.ui.fluid.FluidHairline
import dev.antigravity.fluidengine.ui.fluid.FluidLiveDot
import dev.antigravity.fluidengine.ui.fluid.FluidSpinner
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidengine.ui.fluid.action.FluidActionState
import dev.antigravity.fluidengine.ui.fluid.action.FluidDropletActionButton
import dev.antigravity.fluidengine.ui.fluid.fluidSweepOrigin
import dev.antigravity.fluidengine.ui.fluid.icons.Check
import dev.antigravity.fluidengine.ui.theme.FluidEmptyState
import dev.antigravity.fluidengine.ui.theme.FluidInlineMessage
import dev.antigravity.fluidengine.ui.theme.FluidTone
import dev.antigravity.fluidtransit.data.routines.Routines
import dev.antigravity.fluidtransit.routing.BundleReader
import dev.antigravity.fluidtransit.routing.DepartureText
import dev.antigravity.fluidtransit.routing.Ftb
import dev.antigravity.fluidtransit.routing.JourneyText
import dev.antigravity.fluidtransit.routing.LiveTimes
import dev.antigravity.fluidtransit.routing.TripProgress
import dev.antigravity.fluidtransit.routing.Raptor
import dev.antigravity.fluidtransit.routing.Times
import dev.antigravity.fluidtransit.routing.Words
import dev.antigravity.fluidtransit.ui.common.toneColor
import java.time.Instant

/** Un viaggio gia' tradotto in stringhe: la UI non tocca il reader. */
class UiJourney(
    val depTime: String,
    val arrTime: String,
    /**
     * La durata gia' detta a parole: "43 min", "4 h", "4 h 3 min".
     *
     * Prima erano minuti e basta, e un viaggio notturno con tre ore di attesa
     * in mezzo si presentava come "240 min" — un numero che si deve
     * convertire in testa prima di sapere se conviene.
     */
    val durationLabel: String,
    val transfers: Int,
    val walkMin: Int,
    val walkOnly: Boolean,
    val hasLive: Boolean,
    val pills: List<Pair<String, Int>>, // (nome linea, colore)
    val legs: List<UiLeg>,
    val raw: Raptor.Journey,
    internal val routineKey: String = "$depTime/$arrTime/$pills",
) {
    /**
     * Il viaggio a voce, per un lettore di schermo: vedi [JourneyText].
     *
     * La riga della lista e' fatta di segni — una freccia fra due orari, un
     * pedone col suo numero, pastiglie, un pallino — e letta a voce diventava
     * "07:12, 07:40, 3, 20, 28 min, 1 cambio". Le camminate si dicono coi
     * secondi veri della tappa e non coi minuti arrotondati della striscia.
     */
    fun spoken(): String = JourneyText.spoken(
        depTime = depTime,
        arrTime = arrTime,
        durationLabel = durationLabel,
        transfers = transfers,
        steps = legs.map { leg ->
            when (leg) {
                is UiLeg.Walk -> JourneyText.Step.Walk(leg.seconds)
                is UiLeg.Ride -> JourneyText.Step.Ride(leg.line, leg.live, leg.delaySeconds)
            }
        },
        walkOnly = walkOnly,
        walkSeconds = raw.walkSeconds,
    )

    companion object {
        fun of(
            reader: BundleReader,
            j: Raptor.Journey,
            /** Le corse che il realtime sta davvero seguendo. */
            liveTrips: Set<Int> = emptySet(),
        ): UiJourney {
            val legs = j.legs.mapIndexed { i, leg ->
                when (leg) {
                    is Raptor.Leg.Walk -> UiLeg.Walk(
                        seconds = leg.seconds,
                        minutes = (leg.seconds + 30) / 60,
                        toName = if (leg.toStop >= 0) reader.stopName(leg.toStop) else "destinazione",
                        depTime = hm(leg.departure),
                    )

                    is Raptor.Leg.Ride -> UiLeg.Ride(
                        waitSeconds = j.legs.getOrNull(i - 1)?.let { prima ->
                            (leg.departure.epochSecond - prima.arrival.epochSecond)
                                .coerceAtLeast(0L).toInt()
                        } ?: 0,
                        line = reader.routeShortName(leg.route)
                            .ifEmpty { reader.routeLongName(leg.route) },
                        colorRgb = reader.routeDisplayColor(leg.route),
                        headsign = reader.patternDestination(leg.pattern),
                        boardName = reader.stopName(leg.boardStop),
                        alightName = reader.stopName(leg.alightStop),
                        depTime = hm(leg.departure),
                        arrTime = hm(leg.arrival),
                        stops = leg.alightPosition - leg.boardPosition,
                        delaySeconds = leg.delaySeconds,
                        // Quello che il motore ha davvero usato, non "la corsa
                        // ha un numero da qualche parte": vedi Leg.Ride.monitored.
                        live = leg.monitored,
                    )
                }
            }
            return UiJourney(
                depTime = hm(j.departure),
                arrTime = hm(j.arrival),
                // Contata fra i due orari scritti, non fra i due istanti:
                // altrimenti "10:26 -> 10:51" si porta accanto "24 min".
                durationLabel = Times.durationBetween(
                    j.departure.epochSecond, j.arrival.epochSecond,
                ),
                transfers = j.transfers,
                walkMin = (j.walkSeconds + 30) / 60,
                walkOnly = j.isWalkOnly,
                hasLive = j.legs.any { it is Raptor.Leg.Ride && it.monitored },
                pills = j.legs.filterIsInstance<Raptor.Leg.Ride>().map { r ->
                    reader.routeShortName(r.route).ifEmpty { reader.routeLongName(r.route) } to
                        reader.routeDisplayColor(r.route)
                },
                legs = legs,
                raw = j,
                // Al ritorno dalla rotazione il viaggio e' ricalcolato. La stessa
                // corsa puo' avere un ritardo nuovo o un altro indice nel bundle.
                routineKey = j.legs.joinToString("/") { leg ->
                    when (leg) {
                        is Raptor.Leg.Walk -> "${leg.fromLat},${leg.fromLon},${leg.toLat},${leg.toLon}"
                        is Raptor.Leg.Ride -> "${reader.tripIdHash(leg.trip)}:${leg.boardPosition}:" +
                            "${leg.alightPosition}:${leg.departure.epochSecond - leg.delaySeconds}"
                    }
                },
            )
        }

        /** L'orologio e' quello del vocabolario, non una copia locale. */
        private fun hm(i: Instant): String = Times.hhmm(i.epochSecond)
    }
}

/**
 * Sotto questa attesa non vale la pena dirlo.
 *
 * Due minuti: e' il margine con cui si arriva a una fermata, non un'attesa.
 * Sopra, invece, cambia cosa fai — se corri o se ti siedi.
 */
private const val WAIT_WORTH_SAYING_S = 120

sealed class UiLeg {
    class Walk(
        val minutes: Int,
        val toName: String,
        val depTime: String,
        /** I secondi veri: le parole li vogliono, il numero nella pastiglia no. */
        val seconds: Int = minutes * 60,
    ) : UiLeg()
    class Ride(
        /**
         * Quanto si aspetta alla fermata prima di salire.
         *
         * Non era scritto da nessuna parte. Un viaggio notturno diceva
         * "Cammina 12 min fino a LEOPOLDA 01:41" e poi "30 ... 05:02
         * LEOPOLDA": in mezzo ci sono tre ore e ventuno di attesa a una
         * pensilina, e per saperlo bisognava fare la sottrazione da soli.
         * Anche i sette minuti di un'attesa normale sono un'informazione che
         * cambia cosa fai — se corri o se prendi un caffe'.
         */
        val waitSeconds: Int,
        val line: String,
        val colorRgb: Int,
        val headsign: String,
        val boardName: String,
        val alightName: String,
        val depTime: String,
        val arrTime: String,
        val stops: Int,
        val delaySeconds: Int,
        /**
         * Il feed sta seguendo QUESTA corsa. Diverso da "ha un ritardo":
         * una corsa monitorata e puntuale ha ritardo zero, e prima veniva
         * mostrata identica a una di cui non si sa niente.
         */
        val live: Boolean = false,
    ) : UiLeg()
}

/**
 * L'uscita da un vicolo cieco: dare all'app la posizione da cui partire.
 *
 * Senza, "Sei gia' li'" e "Nessun viaggio" non avevano un tasto: il mirino
 * e' nascosto dal pannello, e chi non aveva mai dato il permesso non aveva
 * modo di sapere che la posizione era la cura.
 */
@Composable
private fun UseLocationButton(onUseLocation: (() -> Unit)?, backdrop: GlassBackdropState) {
    if (onUseLocation == null) return
    Row(modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
        FluidButton(
            text = dev.antigravity.fluidtransit.routing.OriginText.USE_LOCATION,
            style = FluidButtonStyle.Tinted,
            leading = { Icon(FluidIcons.MyLocation, contentDescription = null) },
            onClick = onUseLocation,
        )
    }
}

/**
 * Le soluzioni di viaggio nel pannello dal basso, come deciso: orari,
 * durata, la sequenza delle pillole colorate, i minuti live. Un tocco apre
 * il dettaglio nella stessa superficie.
 */
@Composable
fun JourneysContent(
    toName: String,
    journeys: List<UiJourney>?,
    /** Il calcolo non e' riuscito: diverso da "non c'e' nessun viaggio". */
    failed: Boolean = false,
    /**
     * Il calcolo sta ancora andando e quello che si vede e' parziale.
     *
     * Un piano sono fino a otto scansioni in fila: la prima da' gia' un
     * viaggio, l'ultima quello che parte fra un'ora. Mostrarli mentre
     * arrivano vuol dire pero' dire anche che ne stanno arrivando altri,
     * altrimenti una lista di due righe sembra la risposta finita.
     */
    searching: Boolean = false,
    warning: dev.antigravity.fluidtransit.routing.DepartureText.Empty? = null,
    /** Partenza e arrivo sono lo stesso posto: non c'e' niente da calcolare. */
    samePlace: Boolean = false,
    /**
     * La partenza e' il centro della mappa perche' non abbiamo una posizione.
     *
     * Cambia cosa dicono "Sei gia' li'" e "Nessun viaggio": il centro della
     * mappa e' spesso il posto appena cercato, o la campagna fra Siena e
     * Colle al primo avvio, e il consiglio giusto non e' cambiare orario.
     */
    fromMapCenter: Boolean = false,
    /**
     * Il tasto "Usa la mia posizione": null quando non c'e' niente da chiedere
     * (la partenza e' gia' una posizione vera, o scelta apposta).
     */
    onUseLocation: (() -> Unit)? = null,
    fromLabel: String,
    timeLabel: String,
    backdrop: GlassBackdropState,
    onTimeTap: () -> Unit,
    onPick: (UiJourney) -> Unit,
    onDismiss: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "→ $toName",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (!journeys.isNullOrEmpty() && !failed && !samePlace && warning != null) {
                    "$fromLabel · ${warning.title}"
                } else fromLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FluidCapsuleAction(
            icon = FluidIcons.Close,
            contentDescription = "Chiudi",
            onClick = onDismiss,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            size = 40.dp,
        )
    }

    Row(modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
        FluidButton(
            text = timeLabel,
            style = FluidButtonStyle.Tinted,
            leading = { Icon(FluidIcons.Schedule, contentDescription = null) },
            onClick = onTimeTap,
        )
    }

    when {
        journeys == null -> {
            Row(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FluidSpinner()
                Text(
                    text = "Cerco i prossimi viaggi…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Un calcolo fallito non e' "nessun viaggio". Il primo dice che non
        // abbiamo saputo rispondere, il secondo che la risposta e' no — ed
        // erano la stessa schermata, che invitava a cambiare orario quando
        // cambiare orario non poteva servire a niente.
        failed -> {
            FluidEmptyState(
                title = "Non sono riuscito a calcolare il viaggio",
                detail = "Non è che non ci sia: è che il calcolo si è " +
                    "interrotto. Riprova fra un momento.",
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            Spacer(Modifier.height(12.dp))
        }

        // "Zero minuti, solo a piedi" e' vero e non serve a niente.
        //
        // Col GPS spento la partenza e' il centro della mappa, e dopo una
        // ricerca il centro della mappa E' il posto cercato: quindi ogni
        // "Portami qui" finiva in un viaggio da qui a qui, "00:55 -> 00:55,
        // 0 min". Nessuno sbaglio nel calcolo — il calcolo ha risposto
        // esattamente alla domanda sbagliata.
        samePlace -> {
            FluidEmptyState(
                title = dev.antigravity.fluidtransit.routing.OriginText.SAME_PLACE_TITLE,
                detail = dev.antigravity.fluidtransit.routing.OriginText.samePlaceDetail(fromMapCenter),
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            UseLocationButton(onUseLocation, backdrop)
            Spacer(Modifier.height(12.dp))
        }

        journeys.isEmpty() -> {
            FluidEmptyState(
                title = warning?.title ?: dev.antigravity.fluidtransit.routing.OriginText.NO_JOURNEY_TITLE,
                detail = dev.antigravity.fluidtransit.routing.OriginText.noJourneyDetail(fromMapCenter, warning),
                modifier = Modifier.padding(horizontal = 20.dp),
            )
            UseLocationButton(onUseLocation, backdrop)
            Spacer(Modifier.height(12.dp))
        }

        else -> {
            // Anche con l'elenco pieno: dal centro della mappa i bus sono
            // quelli di un posto dove forse non sei, e "posizione non
            // concessa" in piccolo sotto il titolo non e' una via d'uscita.
            // Con un tasto in cima chi non ha mai dato il permesso lo vede
            // subito, prima di fidarsi di viaggi calcolati per altri.
            if (fromMapCenter) UseLocationButton(onUseLocation, backdrop)
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = panelListMax(400.dp))
                    .fadeVerticalEdges()
                    .padding(horizontal = 20.dp),
            ) {
                items(journeys.size) { i ->
                    if (i > 0) FluidHairline()
                    JourneyRow(journeys[i]) { onPick(journeys[i]) }
                }
                // Ne stanno ancora arrivando: senza questa riga una lista di
                // due viaggi sembra la risposta finita, e chi la legge se ne
                // va prima che arrivi quello che gli serviva.
                if (searching) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FluidSpinner()
                            Text(
                                text = "Cerco anche i prossimi…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun JourneyRow(j: UiJourney, onClick: () -> Unit) {
    // Una frase sola per tutta la riga, non i suoi pezzi.
    //
    // Con TalkBack la riga si leggeva "07:12, 07:40, 3, 20, ›, 7, 28 min, 1
    // cambio": il 3 sono tre minuti a piedi ma suona come la linea 3, la
    // pastiglia della linea non diceva "linea", e il pallino che pulsa — l'unico
    // segno di "questi orari sono dal vivo" — non diceva niente. E la riga non
    // si annunciava nemmeno come un tasto.
    val parlato = remember(j) { j.spoken() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClickLabel = "Vedi il dettaglio del viaggio",
                onClick = onClick,
            )
            // DOPO il clickable e non prima: clearAndSetSemantics toglie la
            // semantica di quello che gli sta dentro, e il tocco (con ruolo ed
            // etichetta) deve restare fuori, a lui.
            .clearAndSetSemantics { contentDescription = parlato }
            .padding(vertical = 12.dp),
    ) {
        // Durata e cambi in testa, non in una colonna a destra.
        //
        // Quella colonna veniva misurata per prima e prendeva la larghezza che
        // le serviva: con "1 h 05 min" e i caratteri grandi restavano poche
        // decine di dp alla striscia delle tappe, e le ultime pastiglie non
        // si disegnavano. Cosi' la striscia ha tutta la riga, e se la testata
        // non ci sta la durata va a capo invece di schiacciare gli orari.
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(2.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "${j.depTime} → ${j.arrTime}",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
                if (j.hasLive) FluidLiveDot(color = liveGreen())
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = j.durationLabel,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
                Text(
                    text = when {
                        j.walkOnly -> Times.durationOrUnderMinute(j.raw.walkSeconds) + " a piedi"
                        else -> JourneyText.transfersLabel(j.transfers)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        StrisciaTappe(j)
    }
}

/** Il dettaglio tappa per tappa, col percorso gia' acceso sulla mappa. */
@Composable
fun JourneyDetailContent(
    j: UiJourney,
    toName: String,
    onDismiss: () -> Unit,
    backdrop: GlassBackdropState? = null,
    /** Giorni, ancoraggio e minuti dalla mezzanotte. Torna l'id salvato, o null se non si e' salvato. */
    onCreateRoutine: ((Set<Int>, String, Int) -> Long?)? = null,
    onStart: (() -> Unit)? = null,
    /** Gli avvisi in corso sulle linee di QUESTO viaggio, gia' filtrati. */
    alerts: List<String>? = emptyList(),
    /** "Aggiornati alle...": gli avvisi sono quelli di un giro vecchio. */
    alertsNote: String? = null,
    onOpenAlerts: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "${j.depTime} → ${j.arrTime}",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (j.hasLive) FluidLiveDot(color = liveGreen())
            }
            Text(
                // "0 min a piedi" usciva su ogni viaggio senza camminate: la
                // riga si scrive solo se c'e' davvero da camminare.
                text = buildString {
                    append(j.durationLabel)
                    append(" · ")
                    append(JourneyText.transfersLabel(j.transfers))
                    if (j.raw.walkSeconds > dev.antigravity.fluidtransit.routing.Times.NOW_SECONDS) {
                        append(" · ")
                        append(dev.antigravity.fluidtransit.routing.Times.durationLabel(j.raw.walkSeconds))
                        append(" a piedi")
                    }
                    append(" · → ")
                    append(toName)
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        FluidCapsuleAction(
            icon = FluidIcons.Close,
            contentDescription = "Chiudi",
            onClick = onDismiss,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            size = 40.dp,
        )
    }

    // Gli avvisi delle linee di questo viaggio, prima delle tappe.
    //
    // Il motore calcola sul percorso di tabella: se una delle linee oggi e'
    // deviata, il viaggio proposto puo' non esistere come e' scritto. E'
    // l'unica cosa che puo' rendere sbagliato tutto quello che c'e' sotto.
    dev.antigravity.fluidtransit.ui.common.AlertRows(
        alerts, onOpenAlerts, tail = "sulle linee di questo viaggio", staleNote = alertsNote,
    )

    // La riserva di questo pannello: quella della scheda fermata, piu' le
    // righe degli avvisi e la barra di sistema in fondo. Con la sola riserva
    // di serie, su un 360x640 la lista prendeva il suo spazio per prima e il
    // tasto "Avvia il viaggio" usciva tagliato; coi caratteri grandi o la
    // navigazione a tre tasti spariva.
    val density = androidx.compose.ui.platform.LocalDensity.current
    val barraSistema: androidx.compose.ui.unit.Dp = with(density) {
        androidx.compose.foundation.layout.WindowInsets.Companion.navigationBars
            .getBottom(density).toDp()
    }
    val righeAvvisi = when {
        alerts == null -> 1
        alerts.isEmpty() -> 0
        else -> minOf(alerts.size, 3)
    }
    // Quando la riga scorre fuori schermo la lista puo' dimenticarla,
    // anche al momento di salvare lo stato per la rotazione.
    val draft = rememberRoutineDraft(j, toName)
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(
                max = panelListMax(
                    380.dp,
                    reserve = AROUND_THE_LIST + barraSistema + 32.dp * righeAvvisi,
                ),
            )
            .fadeVerticalEdges()
            .padding(horizontal = 20.dp),
    ) {
        items(j.legs.size) { i ->
            val leg0 = j.legs[i]
            // La spina del viaggio.
            //
            // Le tappe erano righe separate da una riga grigia: si leggevano
            // come voci di un elenco invece che come i pezzi di un percorso
            // che continua. Adesso a sinistra corre una barra che cambia
            // colore con la tappa — grigia dove si cammina, del colore della
            // linea dove si e' a bordo — e i separatori se ne vanno, perche'
            // erano proprio loro a spezzare quello che qui deve sembrare
            // continuo.
            val tintaTappa = when (leg0) {
                is UiLeg.Ride -> Color(0xFF000000 or leg0.colorRgb.toLong())
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            val primaTappa = i == 0
            val ultimaTappa = i == j.legs.size - 1
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(androidx.compose.foundation.layout.IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(10.dp)
                        .fillMaxHeight()
                        .drawBehind {
                            val x = size.width / 2f
                            val spessore = 6.dp.toPx()
                            drawLine(
                                color = tintaTappa.copy(alpha = 0.45f),
                                start = Offset(x, if (primaTappa) spessore / 2f else 0f),
                                end = Offset(
                                    x,
                                    if (ultimaTappa) size.height - spessore / 2f else size.height,
                                ),
                                strokeWidth = spessore,
                                cap = androidx.compose.ui.graphics.StrokeCap.Round,
                            )
                        },
                )
            when (val leg = j.legs[i]) {
                is UiLeg.Walk -> Row(
                    modifier = Modifier.padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = FluidIcons.DirectionsWalk,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        // Zero minuti a piedi non e' una camminata: quando la
                        // partenza e' gia' sul marciapiede della fermata
                        // usciva "Cammina 0 min fino a PORTA SAN FREDIANO",
                        // che e' un'istruzione a non fare niente.
                        // Le parole della navigazione: "4 min a piedi fino a",
                        // "Meno di un minuto a piedi fino a". Il dettaglio del
                        // viaggio e la card del viaggio in corso dicevano la
                        // stessa camminata in due modi.
                        text = dev.antigravity.fluidtransit.routing.Times.durationOrUnderMinute(leg.seconds)
                            .replaceFirstChar { it.uppercase() } + " a piedi fino a ${leg.toName}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = leg.depTime,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                is UiLeg.Ride -> Column {
                    if (leg.waitSeconds >= WAIT_WORTH_SAYING_S) {
                        Row(
                            modifier = Modifier.padding(top = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                imageVector = FluidIcons.Schedule,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = "Aspetti ${Times.durationLabel(leg.waitSeconds)}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Row(
                    modifier = Modifier.padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .size(12.dp)
                            .background(
                                color = Color(0xFF000000 or leg.colorRgb.toLong()),
                                shape = CircleShape,
                            ),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            RoutePill(text = leg.line, colorRgb = leg.colorRgb)
                            Text(
                                text = "→ ${leg.headsign}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "${leg.depTime}  ${leg.boardName}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = Words.count(leg.stops, "fermata", "fermate"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 2.dp),
                        )
                        Text(
                            text = "${leg.arrTime}  ${leg.alightName}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        // La provenienza c'e' SEMPRE, come in ogni altro
                        // posto dove l'app scrive un orario.
                        //
                        // Prima: pallino verde e ritardo quando il feed
                        // seguiva la corsa, e assolutamente niente quando non
                        // la seguiva. Il silenzio in un viaggio calcolato si
                        // legge come "questo orario e' sicuro", che e' il
                        // contrario di quello che vuol dire.
                        //
                        // Le parole e il grigio del sottotitolo sono gli
                        // stessi della riga di un tabellone: e' lo stesso
                        // fatto, scritto nello stesso modo.
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.padding(top = 2.dp),
                        ) {
                            // Il pallino prende il tono del numero che accompagna,
                            // come nel tabellone e nella scheda della corsa: un
                            // pallino verde accanto a "+33 min di ritardo" dice
                            // due cose opposte nello stesso centimetro, e a colpo
                            // d'occhio un bus in ritardo di mezz'ora sembrava a
                            // posto. Che il dato sia dal vivo lo dicono gia' il
                            // pulsare e le parole, non il colore.
                            if (leg.live) FluidLiveDot(color = toneColor(DepartureText.toneOf(leg.delaySeconds)))
                            Text(
                                text = if (leg.live) {
                                    "dal bus · " +
                                        dev.antigravity.fluidtransit.routing.Times
                                            .delayLabel(leg.delaySeconds)
                                } else {
                                    "orario da tabella"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    }
                }
            }
            }
        }
        // "Fanne una routine" in fondo alla lista, e non sotto: scorre con
        // lei. Stava fuori, e sotto la lista che prendeva il suo spazio per
        // prima usciva tagliato; aperto, i giorni e "Crea la routine" non si
        // raggiungevano, perche' il pannello non scorre.
        if (backdrop != null && onCreateRoutine != null && !j.walkOnly) {
            item(key = "routine") {
                RoutineForm(j, backdrop, onCreateRoutine, inset = 0.dp, draft = draft)
            }
        }
    }

    // --- "Avvia": la navigazione a bordo (Fase 7) -------------------------
    if (backdrop != null && onStart != null && !j.walkOnly) {
        Row(modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
            FluidDropletActionButton(
                label = "Avvia il viaggio",
                state = FluidActionState.Idle,
                icon = FluidIcons.DirectionsWalk,
                style = FluidGlassButtonStyle.Filled(fill = MaterialTheme.colorScheme.primary),
                backdrop = backdrop,
                onClick = onStart,
                modifier = Modifier
                    .fillMaxWidth()
                    .fluidSweepOrigin(),
            )
        }
    }

    Spacer(Modifier.height(10.dp))
}

internal class RoutineDraft {
    var open by mutableStateOf(false)
    var createdId by mutableStateOf<Long?>(null)
    var days by mutableStateOf(weekdays)
    var anchor by mutableStateOf("arrive")

    fun created(id: Long) {
        open = false
        days = weekdays
        anchor = "arrive"
        createdId = id
    }

    companion object {
        private val weekdays = setOf(1, 2, 3, 4, 5)
        val Saver = listSaver<RoutineDraft, Any>(
            save = { draft ->
                draft.createdId?.let { listOf(it) } ?: listOf(draft.open, draft.days.toIntArray(), draft.anchor)
            },
            restore = { values ->
                RoutineDraft().apply {
                    if (values.size == 1) {
                        createdId = values[0] as Long
                    } else {
                        open = values[0] as Boolean
                        days = (values[1] as IntArray).toSet()
                        anchor = values[2] as String
                    }
                }
            },
        )
    }
}

@Composable
private fun rememberRoutineDraft(j: UiJourney, toName: String = "") = key(toName, j.routineKey) {
    rememberSaveable(saver = RoutineDraft.Saver) { RoutineDraft() }
}

@Composable
internal fun RoutineForm(
    j: UiJourney,
    backdrop: GlassBackdropState,
    onCreateRoutine: (Set<Int>, String, Int) -> Long?,
    /** Il margine ai lati: zero dentro la lista, che ha gia' il suo. */
    inset: androidx.compose.ui.unit.Dp = 20.dp,
    draft: RoutineDraft = rememberRoutineDraft(j),
) {
    val createdId = draft.createdId
    if (createdId != null) {
        // La promessa dipende da Android, non da noi: si fa solo se l'avviso
        // puo' arrivare. Si rilegge a ogni ritorno nell'app, perche' la
        // risposta alla richiesta delle notifiche arriva dopo che questa
        // frase e' gia' comparsa, e chi le accende dalle impostazioni torna
        // e trova la frase giusta invece di quella del rifiuto.
        val context = androidx.compose.ui.platform.LocalContext.current
        // Oggi puo' eliminare la routine mentre la scheda Mappa e' ferma.
        // Come il widget, rileggo anche dopo un cambio fatto da un'altra istanza.
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        var enabled by remember(createdId) { mutableStateOf(true) }
        LaunchedEffect(lifecycle, draft, createdId) {
            val store = Routines(context)
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                Routines.changes.collect {
                    val created = store.list().firstOrNull { it.id == createdId }
                    if (created != null) enabled = created.enabled else if (store.readable) draft.createdId = null
                }
            }
        }
        var alertsOn by remember {
            mutableStateOf(NotifMotivo.ROUTINE.canPost(context))
        }
        androidx.lifecycle.compose.LifecycleEventEffect(
            androidx.lifecycle.Lifecycle.Event.ON_RESUME,
        ) {
            alertsOn = NotifMotivo.ROUTINE.canPost(context)
        }
        Text(
            text = dev.antigravity.fluidtransit.data.routines.RoutineText.created(alertsOn, enabled),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = inset, vertical = 10.dp),
        )
        return
    }

    if (!draft.open) {
        Row(modifier = Modifier.padding(horizontal = inset, vertical = 10.dp)) {
            FluidButton(
                text = "Fanne una routine",
                style = FluidButtonStyle.Tinted,
                leading = { Icon(FluidIcons.Schedule, contentDescription = null) },
                onClick = { draft.open = true },
                fillWidth = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        return
    }

    // I giorni con `FluidCheckbox` in `FlowRow`: bersaglio tattile garantito
    // >= 48 dp, contrasto automatico su chiaro/scuro/accento dinamico e nessun
    // taglio neppure al 200% di scala del testo. Il nome intero resta in
    // `contentDescription` per TalkBack (due "M" di fila altrimenti non
    // distinguono martedi' e mercoledi').
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = inset, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val shortLabels = listOf("Lun", "Mar", "Mer", "Gio", "Ven", "Sab", "Dom")
        val nomi = listOf(
            "lunedì", "martedì", "mercoledì", "giovedì", "venerdì", "sabato", "domenica",
        )
        for (d in 1..7) {
            val on = d in draft.days
            FluidCheckbox(
                checked = on,
                onCheckedChange = { checked ->
                    draft.days = if (checked) draft.days + d else draft.days - d
                },
                label = shortLabels[d - 1],
                contentDescription = nomi[d - 1],
            )
        }
    }

    FluidGlassTabs(
        options = listOf("arrive", "depart"),
        selected = draft.anchor,
        onSelect = { draft.anchor = it },
        size = FluidGlassTabsSize.Compact,
        label = { if (it == "arrive") "Arriva entro ${j.arrTime}" else "Parti alle ${j.depTime}" },
        modifier = Modifier
            .padding(horizontal = inset, vertical = 4.dp),
    )

    if (draft.days.isEmpty()) {
        // Messaggio tonale opaco (`glass = false`) dentro `BottomGlassPanel`:
        // evita di sovrapporre una seconda superficie AGSL rifrattiva al vetro
        // del pannello.
        FluidInlineMessage(
            message = "Scegli almeno un giorno: la routine vale nei giorni accesi.",
            tone = FluidTone.Danger,
            glass = false,
            modifier = Modifier.padding(horizontal = inset, vertical = 4.dp),
        )
    }

    Row(modifier = Modifier.padding(horizontal = inset, vertical = 8.dp)) {
        FluidDropletActionButton(
            label = "Crea la routine",
            successLabel = "Routine creata",
            state = FluidActionState.Idle,
            icon = FluidIcons.Check,
            style = FluidGlassButtonStyle.Filled(fill = MaterialTheme.colorScheme.primary),
            backdrop = backdrop,
            onClick = {
                if (draft.days.isEmpty()) {
                    return@FluidDropletActionButton
                }
                val anchor = draft.anchor
                val time = if (anchor == "arrive") j.arrTime else j.depTime
                val minutes = time.split(':').let { it[0].toInt() * 60 + it[1].toInt() }
                // "Arriva entro" si arrotonda in su ai 5 minuti: un margine
                // onesto, non una promessa al secondo.
                val anchorMinutes = if (anchor == "arrive") ((minutes + 4) / 5) * 5 else minutes
                onCreateRoutine(draft.days, anchor, anchorMinutes)?.let(draft::created)
            },
            modifier = Modifier
                .fillMaxWidth()
                .fluidSweepOrigin(),
        )
    }
}

/**
 * La geometria del viaggio per la mappa: corse ritagliate dalla polilinea
 * del pattern (v4; senza sezione si ripiega sulle fermate), camminate in
 * linea retta tratteggiata. Ritorna anche il riquadro da inquadrare.
 *
 * Il risultato non nomina nessun motore di mappa: prima usciva di qui gia'
 * impacchettato come FeatureCollection di MapLibre, e cambiare mappa avrebbe
 * voluto dire riscrivere anche questa funzione.
 */
fun buildJourneyGeometry(
    reader: BundleReader,
    j: Raptor.Journey,
): Pair<JourneyShape, DoubleArray> {
    var minLat = 90.0
    var maxLat = -90.0
    var minLon = 180.0
    var maxLon = -180.0

    fun grow(lat: Double, lon: Double) {
        if (lat < minLat) minLat = lat
        if (lat > maxLat) maxLat = lat
        if (lon < minLon) minLon = lon
        if (lon > maxLon) maxLon = lon
    }

    val lines = ArrayList<MapLine>(j.legs.size)
    for (leg in j.legs) {
        when (leg) {
            is Raptor.Leg.Walk -> {
                grow(leg.fromLat, leg.fromLon)
                grow(leg.toLat, leg.toLon)
                // Due punti: la retta fra dove sei e la fermata. E' il
                // ripiego, e resta finche' non c'e' un percorso pedonale
                // vero da seguire.
                lines.add(
                    MapLine(
                        lat = doubleArrayOf(leg.fromLat, leg.toLat),
                        lon = doubleArrayOf(leg.fromLon, leg.toLon),
                        dashed = true,
                    ),
                )
            }

            is Raptor.Leg.Ride -> {
                val la = ArrayList<Double>(64)
                val lo = ArrayList<Double>(64)
                val poly = reader.patternPolyline(leg.pattern)
                if (poly != null) {
                    val a = reader.patternStopVertex(leg.pattern, leg.boardPosition)
                        .coerceIn(0, poly.size - 1)
                    val b = reader.patternStopVertex(leg.pattern, leg.alightPosition)
                        .coerceIn(0, poly.size - 1)
                    for (v in minOf(a, b)..maxOf(a, b)) {
                        grow(poly.lat[v], poly.lon[v])
                        la.add(poly.lat[v])
                        lo.add(poly.lon[v])
                    }
                } else {
                    for (pos in leg.boardPosition..leg.alightPosition) {
                        val s = reader.patternStop(leg.pattern, pos)
                        grow(reader.stopLat(s), reader.stopLon(s))
                        la.add(reader.stopLat(s))
                        lo.add(reader.stopLon(s))
                    }
                }
                if (la.size >= 2) {
                    lines.add(
                        MapLine(
                            lat = la.toDoubleArray(),
                            lon = lo.toDoubleArray(),
                            colorRgb = reader.routeDisplayColor(leg.route) and 0xFFFFFF,
                        ),
                    )
                }
            }
        }
    }
    return JourneyShape(lines) to doubleArrayOf(minLat, minLon, maxLat, maxLon)
}

/**
 * Il piano che il servizio di navigazione segue, precalcolato dal viaggio:
 * tappe in numeri puri, cosi' il servizio corregge i tempi coi ritardi
 * senza rifare il calcolo.
 */
fun buildNavPlan(
    reader: BundleReader,
    j: Raptor.Journey,
    destName: String,
    destIsPersonal: Boolean = false,
): dev.antigravity.fluidtransit.data.nav.NavPlan {
    val legs = j.legs.map { leg ->
        when (leg) {
            is Raptor.Leg.Walk -> dev.antigravity.fluidtransit.data.nav.NavLeg.Walk(
                seconds = leg.seconds,
                toName = if (leg.toStop >= 0) reader.stopName(leg.toStop) else destName,
                startEpoch = leg.departure.epochSecond,
                toLat = leg.toLat,
                toLon = leg.toLon,
            )

            is Raptor.Leg.Ride -> {
                val profile = reader.tripProfile(leg.trip)
                val dep0 = reader.tripDeparture0(leg.trip)
                val dayStart = leg.departure.epochSecond - dep0 -
                    reader.profileOffset(profile, leg.boardPosition) - leg.delaySeconds
                dev.antigravity.fluidtransit.data.nav.NavLeg.Ride(
                    trip = leg.trip,
                    pattern = leg.pattern,
                    route = leg.route,
                    boardPosition = leg.boardPosition,
                    alightPosition = leg.alightPosition,
                    dayStartEpoch = dayStart,
                    dep0 = dep0,
                    profile = profile,
                    lineName = reader.routeShortName(leg.route)
                        .ifEmpty { reader.routeLongName(leg.route) },
                    alightName = reader.stopName(leg.alightStop),
                    stopNames = (leg.boardPosition..leg.alightPosition).map {
                        reader.stopName(reader.patternStop(leg.pattern, it))
                    },
                    // Per ritrovare la tappa se gli orari si scambiano a
                    // viaggio in corso: gli indici qui sopra non passano la
                    // notte, gli hash si'.
                    tripHash = reader.tripIdHash(leg.trip),
                    boardStopHash = reader.stopIdHash(
                        reader.patternStop(leg.pattern, leg.boardPosition),
                    ),
                    alightStopHash = reader.stopIdHash(
                        reader.patternStop(leg.pattern, leg.alightPosition),
                    ),
                )
            }
        }
    }
    return dev.antigravity.fluidtransit.data.nav.NavPlan(
        kind = "journey",
        destName = destName,
        legs = legs,
        buildId = reader.buildId,
        destIsPersonal = destIsPersonal,
    )
}

/**
 * Il piano per "sono su questo bus": una sola tappa in vettura, dalla
 * prossima fermata al capolinea.
 *
 * Dove sia arrivato il mezzo lo dice [TripProgress], che e' la stessa regola
 * della lista di fermate mostrata subito sopra: qui si guardava solo
 * l'orologio, col ritardo della corsa intera, e su una corsa in anticipo il
 * viaggio partiva da una fermata che il pannello aveva gia' tolto dalla
 * lista.
 *
 * Ed era anche il posto dove "questa corsa e' finita" non si riconosceva
 * mai: il ciclo cercava la prima fermata futura e, non trovandone, lasciava
 * la posizione a zero — cioe' proponeva di salire al capolinea di partenza
 * di ore prima, e il messaggio scritto apposta per quel caso non e' mai
 * comparso a nessuno.
 */
fun buildBusNavPlan(
    reader: BundleReader,
    tripIndex: Int,
    delaySec: Int,
    live: LiveTimes?,
): dev.antigravity.fluidtransit.data.nav.NavPlan? {
    val pattern = reader.tripPattern(tripIndex)
    val profile = reader.tripProfile(tripIndex)
    val dep0 = reader.tripDeparture0(tripIndex)
    val n = reader.patternStopCount(pattern)
    val now = Instant.now()
    val dayStart = TripProgress.serviceDayStart(reader, tripIndex, now.epochSecond)

    val next = TripProgress.nextPosition(live, tripIndex, n, now.epochSecond, delaySec) { pos ->
        dayStart + dep0 + reader.profileOffset(profile, pos)
    }
    if (next < 0) return null // corsa gia' finita
    // Si sale dalla fermata che il mezzo ha appena lasciato: e' li' che sta
    // la persona che dice "sono su questo bus".
    val boardPos = (next - 1).coerceAtLeast(0)
    if (boardPos >= n - 1) return null

    val route = reader.patternRoute(pattern)
    val destName = reader.patternDestination(pattern)
    return dev.antigravity.fluidtransit.data.nav.NavPlan(
        kind = "bus",
        destName = destName,
        buildId = reader.buildId,
        legs = listOf(
            dev.antigravity.fluidtransit.data.nav.NavLeg.Ride(
                trip = tripIndex,
                pattern = pattern,
                route = route,
                boardPosition = boardPos,
                alightPosition = n - 1,
                dayStartEpoch = dayStart,
                dep0 = dep0,
                profile = profile,
                lineName = reader.routeShortName(route).ifEmpty { reader.routeLongName(route) },
                alightName = destName,
                stopNames = (boardPos until n).map {
                    reader.stopName(reader.patternStop(pattern, it))
                },
                tripHash = reader.tripIdHash(tripIndex),
                boardStopHash = reader.stopIdHash(reader.patternStop(pattern, boardPos)),
                alightStopHash = reader.stopIdHash(reader.patternStop(pattern, n - 1)),
            ),
        ),
    )
}

/**
 * Quando la striscia toglie i minuti delle camminate per fare spazio.
 *
 * Con tre corse la striscia e' lunga a qualunque corpo del testo: l'icona
 * dice gia' che li' si cammina, e quanto lo dice il dettaglio. Due corse con
 * una camminata all'inizio, una in mezzo e una in fondo, invece, dovrebbero
 * stare in una riga a corpo normale — la stima e' sulle larghezze, circa 260
 * dp per i 292 di una riga su uno schermo da 360, e non e' stata ancora
 * misurata su un telefono — e non starci a corpo grande, dove i numeri
 * crescono col testo e le pastiglie no. Toglierli sempre farebbe perdere i
 * minuti anche a chi ha lo spazio per vederli, sul viaggio con un cambio che
 * e' il piu' comune.
 *
 * Non e' questa regola a proteggere le ultime pastiglie: a quello pensa il
 * ritorno a capo della striscia. Serve a tenerla su una riga finche' si puo'.
 */
internal fun stripCompact(rides: Int, walkLegs: Int, fontScale: Float): Boolean =
    rides >= 3 || (rides >= 2 && walkLegs >= 3 && fontScale > STRIP_LARGE_FONT)

/** Da questo corpo del testo in su la striscia con tre camminate si stringe. */
private const val STRIP_LARGE_FONT = 1.15f

/**
 * La forma del viaggio in una riga: si cammina, si sale, si cammina.
 *
 * La carta mostrava un'icona di pedone e poi tutte le pastiglie delle linee,
 * sempre in quest'ordine: l'icona non stava dove sta la camminata, e un
 * viaggio con due cambi si leggeva come "a piedi, e poi tre bus". Qui le
 * tappe sono nell'ordine vero e separate da un segno di passaggio, quindi la
 * striscia si legge come si legge il viaggio.
 *
 * Va a capo, non si taglia. Era una `Row`: ogni figlio riceveva la larghezza
 * che restava, e in fondo restavano zero dp, quindi con i caratteri grandi o
 * una durata lunga le ultime pastiglie non si disegnavano — due opzioni
 * "a piedi > 20 > 7" e "a piedi > 20 > 12" sembravano identiche, e la terza
 * linea di un viaggio con due cambi non c'era proprio. Il segno di passaggio
 * viaggia insieme alla tappa che introduce, cosi' una riga non finisce mai
 * con un "›" da solo.
 */
@Composable
private fun StrisciaTappe(j: UiJourney) {
    if (j.walkOnly) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = FluidIcons.DirectionsWalk,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = "solo a piedi",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    // Con molte tappe la striscia diventa lunga e i minuti delle camminate
    // sono la prima cosa che si puo' togliere: l'icona dice gia' che li' si
    // cammina, e quanto lo dice il dettaglio.
    val compatta = stripCompact(
        rides = j.legs.count { it is UiLeg.Ride },
        walkLegs = j.legs.count { it is UiLeg.Walk },
        fontScale = LocalDensity.current.fontScale,
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        for ((i, leg) in j.legs.withIndex()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (i > 0) {
                    Text(
                        text = "›",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                when (leg) {
                    is UiLeg.Walk -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Icon(
                            imageVector = FluidIcons.DirectionsWalk,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp),
                        )
                        // Zero minuti non si scrivono: sarebbe un'icona con
                        // accanto un numero che non vuol dire niente.
                        if (leg.minutes > 0 && !compatta) {
                            Text(
                                text = "${leg.minutes}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    is UiLeg.Ride -> RoutePill(text = leg.line, colorRgb = leg.colorRgb)
                }
            }
        }
    }
}
