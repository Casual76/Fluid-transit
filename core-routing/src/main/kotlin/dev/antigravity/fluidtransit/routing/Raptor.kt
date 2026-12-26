package dev.antigravity.fluidtransit.routing

import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * RAPTOR sul bundle mmap: il formato `.ftb` E' gia' la rappresentazione
 * route-oriented dell'algoritmo (pattern con corse ordinate per partenza,
 * CSR fermata->pattern, transfer precalcolati), quindi non c'e' alcuna
 * costruzione all'apertura.
 *
 * Scelte del piano rispettate:
 *  - K = 5 round, criteri Pareto DUE (arrivo, cambi);
 *  - boardSlack 45 s, mai zero: produce coincidenze false;
 *  - il realtime entra NEL round come mappa ritardi immutabile (una corsa
 *    in ritardo parte piu' tardi: si puo' prendere piu' tardi, arriva piu'
 *    tardi); le corse cancellate non si salgono;
 *  - i giorni di servizio candidati sono tre, come in nextDepartures: alle
 *    00:30 la corsa giusta e' quasi sempre quella di ieri alle "24:30".
 *
 * Il profilo ("le prossime ~5 soluzioni") e' una scansione di partenze
 * successive: si calcola l'arrivo piu' presto, si sposta la partenza un
 * minuto dopo quella appena usata, si ripete. Non e' l'rRAPTOR canonico ma
 * produce lo stesso elenco per la UI con un decimo della complessita'; se
 * un giorno serviranno finestre da ore, il loop interno e' gia' isolato.
 *
 * NON thread-safe: lo scratch e' preallocato e riusato fra le query, come
 * chiede il piano (niente boxing, niente GC). Una sola query alla volta.
 */
class Raptor(private val reader: BundleReader) {

    class Options(
        val maxRounds: Int = 5,
        /**
         * Quanto si concede fra l'arrivo a una fermata e la partenza del
         * mezzo. Tre quarti di minuto: il tempo di attraversare la strada e
         * di accorgersi che il bus e' quello giusto.
         */
        val boardSlackSeconds: Int = 45,
        /**
         * Quanto si cammina, e quanto si allunga rispetto alla linea d'aria.
         *
         * 1,1 m/s sono quattro chilometri all'ora scarsi: un passo normale
         * con la borsa della spesa, non quello di chi corre. Il fattore 1,35
         * e' il rapporto con cui un percorso su strada supera la linea d'aria
         * in un tessuto urbano a isolati — le distanze fra fermate qui si
         * misurano in linea d'aria, perche' il bundle non porta il grafo
         * pedonale, e senza quel correttivo ogni camminata sarebbe
         * sistematicamente ottimista.
         *
         * Le due cose insieme fanno un'andatura effettiva di 0,81 m/s, cioe'
         * tre chilometri all'ora scarsi in linea d'aria: e' prudente di
         * proposito. Un viaggio che si perde per trenta secondi e' peggio di
         * uno che arriva con trenta secondi di margine.
         */
        val walkSpeedMs: Double = 1.1,
        val walkFactor: Double = 1.35,
        /** Raggio di accesso a piedi da luogo a fermate (e viceversa). */
        val accessRadiusM: Double = 700.0,
        val maxAccessStops: Int = 10,
        /** Oltre questo cammino diretto non proponiamo il "solo a piedi". */
        val maxDirectWalkM: Double = 1500.0,
    )

    class Place(val lat: Double, val lon: Double)

    /** I ritardi live: tripIndex -> secondi. Vuota = solo orari programmati. */
    class Realtime(
        val delayByTrip: Map<Int, Int> = emptyMap(),
        /** Indice di corsa -> origine del giorno di servizio osservato. */
        val canceledTrips: CanceledTrips? = null,
        /**
         * Quando quei ritardi sono stati osservati. 0 = ignoto, e allora si
         * applicano senza guardare l'orologio (com'era prima).
         */
        val observedAtEpoch: Long = 0L,
        /**
         * Le previsioni fermata per fermata, se ci sono.
         *
         * [delayByTrip] porta UN numero per corsa: quello della prima
         * previsione utile. I tabelloni invece usano da tempo la previsione
         * della fermata giusta, e le due cose divergono — misurato sul feed
         * delle 07:30 del 16/09/2026, su 2.346 corse con piu' di una
         * previsione: lo scarto fra la prima e la piu' lontana e' in media
         * **78 secondi**, supera il minuto su un terzo delle corse e arriva
         * a sedici minuti.
         *
         * Vuol dire che il tabellone della fermata e l'itinerario potevano
         * dire due orari diversi per lo stesso bus alla stessa fermata, che
         * e' esattamente il "si comporta in modo diverso ogni volta" da cui
         * e' partito tutto questo lavoro. Qui il motore chiede la stessa
         * cosa che chiede il tabellone.
         */
        val live: LiveTimes? = null,
    ) {
        companion object {
            val NONE = Realtime()
        }
    }

    sealed class Leg {
        abstract val departure: Instant
        abstract val arrival: Instant

        /** [fromStop]/[toStop] = -1 quando l'estremo e' un luogo, non una fermata. */
        class Walk(
            val fromStop: Int,
            val toStop: Int,
            val fromLat: Double,
            val fromLon: Double,
            val toLat: Double,
            val toLon: Double,
            val seconds: Int,
            override val departure: Instant,
        ) : Leg() {
            override val arrival: Instant get() = departure.plusSeconds(seconds.toLong())
        }

        class Ride(
            val pattern: Int,
            val trip: Int,
            val route: Int,
            val boardStop: Int,
            val alightStop: Int,
            val boardPosition: Int,
            val alightPosition: Int,
            override val departure: Instant,
            override val arrival: Instant,
            val delaySeconds: Int,
            /**
             * Il feed sta seguendo questa corsa?
             *
             * Serve perche' `delaySeconds == 0` vuol dire due cose opposte:
             * "monitorata e puntuale" e "nessun dato". Fino alla Fase 8 la UI
             * le confondeva, quindi una corsa in perfetto orario si
             * presentava come se non ne sapessimo niente.
             */
            val monitored: Boolean = false,
        ) : Leg()
    }

    class Journey(
        val legs: List<Leg>,
        val transfers: Int,
        val walkSeconds: Int,
    ) {
        val departure: Instant get() = legs.first().departure
        val arrival: Instant get() = legs.last().arrival
        val durationSeconds: Long get() = arrival.epochSecond - departure.epochSecond
        val isWalkOnly: Boolean get() = legs.size == 1 && legs[0] is Leg.Walk
    }

    private val options = Options()

    // ------------------------------------------------------------- scratch
    private val n = reader.stopCount
    private val k = options.maxRounds
    // Nascono a INF: uno zero qui significherebbe "gia' raggiunto
    // all'origine dei tempi" e nessuna etichetta migliorerebbe mai.
    private val roundArr = Array(k + 1) { LongArray(n) { INF } }
    private val bestArr = LongArray(n) { INF }
    private val parentKind = Array(k + 1) { ByteArray(n) }
    private val parentTrip = Array(k + 1) { IntArray(n) }
    private val parentBoardPos = Array(k + 1) { IntArray(n) }
    private val parentAlightPos = Array(k + 1) { IntArray(n) }
    private val parentDayStart = Array(k + 1) { LongArray(n) }
    private val parentFromStop = Array(k + 1) { IntArray(n) }
    private val parentWalkSec = Array(k + 1) { IntArray(n) }
    private val marked = IntArray(n)
    private val isMarked = BooleanArray(n)
    private var markedCount = 0
    private val touched = ArrayList<Int>(4096) // celle sporche da ripulire

    private class ServiceDay(val dayIndex: Int, val startEpoch: Long)

    // ------------------------------------------------------------- pubblico

    /**
     * Le prossime soluzioni da [from] a [to] partendo non prima di
     * [departAt]. Ordinate per partenza; non dominate fra loro.
     */
    fun plan(
        from: Place,
        to: Place,
        departAt: Instant,
        realtime: Realtime = Realtime.NONE,
        windowSeconds: Int = ServiceDays.DEPART_WINDOW_SECONDS,
        maxJourneys: Int = 5,
        /** La routine limita la prima salita. A mano interessa anche il primo bus di domani. */
        latestBoard: Instant? = null,
        /**
         * Chiamata dopo ogni scansione con i viaggi trovati FINORA, gia'
         * scremati e ordinati come il risultato finale.
         *
         * Un piano non e' un calcolo solo: sono fino a otto scansioni in
         * fila, ognuna che riparte dopo la partenza trovata da quella
         * prima. Misurato sull'emulatore, da SODERINI a Careggi: piu' di
         * venti secondi di "Cerco i prossimi viaggi..." su una schermata
         * ferma, quando il primo viaggio era pronto molto prima. Chi chiama
         * puo' mostrare quello che c'e' mentre il resto arriva.
         */
        onPartial: ((List<Journey>) -> Unit)? = null,
        /**
         * Chiamata fra una scansione e l'altra, e a ogni giro di una
         * scansione: se risponde vero il calcolo e' stato abbandonato e si
         * esce con una `CancellationException`. Vedi [checkStop].
         */
        shouldStop: () -> Boolean = NEVER_STOP,
    ): List<Journey> {
        checkStop(shouldStop)
        val access = walkableStops(from)
        val egress = walkableStops(to)
        val out = ArrayList<Journey>()

        // Il "solo a piedi", quando ha senso: sotto il chilometro e mezzo la
        // risposta onesta puo' essere che il bus non serve. Si calcola prima
        // del giro, perche' entri anche nei parziali, ma si aggiunge in
        // fondo come sempre: l'ordine con cui `out` si riempie decide le
        // parita' dentro `pareto`.
        val direct = BundleReader.haversine(from.lat, from.lon, to.lat, to.lon)
        val aPiedi = if (direct <= options.maxDirectWalkM) {
            val sec = walkSeconds(direct)
            Journey(
                legs = listOf(
                    Leg.Walk(-1, -1, from.lat, from.lon, to.lat, to.lon, sec, departAt),
                ),
                transfers = 0,
                walkSeconds = sec,
            )
        } else {
            null
        }

        if (access.isNotEmpty() && egress.isNotEmpty()) {
            var t = departAt.epochSecond
            var runs = 0
            val seen = HashSet<Long>()
            while (runs < maxJourneys + 3 && out.size < maxJourneys * 3 &&
                t < departAt.epochSecond + windowSeconds
            ) {
                runs++
                checkStop(shouldStop)
                val found = earliestArrival(from, to, access, egress, t, realtime, latestBoard, shouldStop)
                if (found.isEmpty()) break
                var minDep = Long.MAX_VALUE
                for (j in found) {
                    val key = j.departure.epochSecond * 1_000_003 + j.arrival.epochSecond * 31 + j.transfers
                    if (seen.add(key)) out.add(j)
                    minDep = minOf(minDep, j.departure.epochSecond)
                }
                if (minDep == Long.MAX_VALUE) break
                if (onPartial != null) {
                    val finora = ArrayList<Journey>(out.size + 1)
                    finora.addAll(out)
                    if (aPiedi != null) finora.add(aPiedi)
                    onPartial(pareto(finora).take(maxJourneys))
                }
                // La prossima scansione parte dopo la partenza appena usata.
                t = minDep + 60
            }
        }

        if (aPiedi != null) out.add(aPiedi)

        return pareto(out).take(maxJourneys)
    }

    /**
     * "Arriva entro": le soluzioni con l'arrivo entro [arriveBy], preferendo
     * chi parte piu' tardi.
     *
     * Era un solo [plan] in avanti dall'inizio della finestra, tre ore prima,
     * e aveva tre difetti trovati guardando l'app come chi la usa:
     *
     * - [plan] fa al massimo una ventina di scansioni, e su una linea
     *   frequente finivano ben prima della scadenza: le partenze piu' tardi,
     *   cioe' proprio quelle che "arriva entro" deve trovare, non venivano
     *   mai guardate, e l'app diceva di uscire con un'ora di anticipo;
     * - la finestra non si fermava ad adesso, e a un'ora dalla scadenza
     *   proponeva bus partiti due ore fa;
     * - il viaggio a piedi partiva all'inizio della finestra, cioe' tre ore
     *   prima della scadenza.
     *
     * Adesso si cerca a finestre di un'ora all'indietro dalla scadenza, finche'
     * non ci sono abbastanza viaggi o non si arriva a [notBefore]; e il
     * viaggio a piedi parte in modo da arrivare alla scadenza.
     *
     * @param notBefore la partenza piu' presto che ha senso proporre: di
     *   solito adesso. Null per nessun limite (i test, i calcoli nel futuro).
     */
    fun planArriveBy(
        from: Place,
        to: Place,
        arriveBy: Instant,
        realtime: Realtime = Realtime.NONE,
        windowSeconds: Int = ServiceDays.ARRIVE_WINDOW_SECONDS,
        maxJourneys: Int = 5,
        notBefore: Instant? = null,
        /** Come in [plan]: il calcolo abbandonato esce con una `CancellationException`. */
        shouldStop: () -> Boolean = NEVER_STOP,
    ): List<Journey> {
        val scadenza = arriveBy.epochSecond
        val pavimento = maxOf(
            scadenza - windowSeconds,
            notBefore?.epochSecond ?: Long.MIN_VALUE,
        )
        if (pavimento >= scadenza) return emptyList()

        val trovati = LinkedHashMap<Long, Journey>()
        var aPiedi: Journey? = null
        var fine = scadenza
        while (fine > pavimento && trovati.size < maxJourneys) {
            checkStop(shouldStop)
            val inizio = maxOf(pavimento, fine - ARRIVE_BY_STEP_SECONDS)
            val parte = plan(
                from, to,
                departAt = Instant.ofEpochSecond(inizio),
                realtime = realtime,
                windowSeconds = (fine - inizio).toInt(),
                maxJourneys = maxJourneys * 3,
                shouldStop = shouldStop,
            )
            for (j in parte) {
                if (j.isWalkOnly) {
                    aPiedi = j
                    continue
                }
                if (j.arrival.epochSecond > scadenza) continue
                if (j.departure.epochSecond < pavimento) continue
                val key = j.departure.epochSecond * 1_000_003 + j.arrival.epochSecond * 31 + j.transfers
                trovati.putIfAbsent(key, j)
            }
            fine = inizio
        }

        // A piedi si parte per arrivare alla scadenza, non tre ore prima.
        val camminata = aPiedi?.let { w ->
            val partenza = scadenza - w.walkSeconds
            if (partenza < pavimento) {
                null
            } else {
                val leg = w.legs.single() as Leg.Walk
                Journey(
                    legs = listOf(
                        Leg.Walk(
                            leg.fromStop, leg.toStop, leg.fromLat, leg.fromLon,
                            leg.toLat, leg.toLon, leg.seconds, Instant.ofEpochSecond(partenza),
                        ),
                    ),
                    transfers = 0,
                    walkSeconds = w.walkSeconds,
                )
            }
        }

        // Chi parte piu' tardi vince; a parita', meno cambi.
        return (trovati.values + listOfNotNull(camminata))
            .sortedWith(compareByDescending<Journey> { it.departure }.thenBy { it.transfers })
            .take(maxJourneys)
            .sortedBy { it.departure }
    }

    /**
     * Quanto e' larga ognuna delle finestre all'indietro di [planArriveBy].
     * Un'ora: una linea ogni cinque minuti ne fa dodici, e [plan] ne scandisce
     * fino a diciotto, quindi ogni finestra si guarda tutta.
     */
    private val ARRIVE_BY_STEP_SECONDS = 3600L

    /**
     * Un calcolo abbandonato deve smettere di consumare la corsia.
     *
     * Chi cambia partenza, orario o destinazione nel pianificatore cancella
     * la coroutine che calcolava, ma il calcolo e' una chiamata bloccante su
     * un thread solo: andava avanti fino in fondo — piu' di venti secondi
     * misurati sull'emulatore, e "arriva entro" ne fa piu' d'uno — e quello
     * nuovo aspettava dietro, insieme all'assistente e alle routine che
     * condividono la corsia. Cambiare tre volte l'origine voleva dire
     * aspettare la somma di tre calcoli morti. La cooperazione e' qui, fra una
     * scansione e l'altra e a ogni giro di scansione: lo scratch si ripulisce
     * all'inizio di ogni scansione, quindi interrompere a meta' non sporca la
     * prossima.
     */
    private fun checkStop(shouldStop: () -> Boolean) {
        if (shouldStop()) throw java.util.concurrent.CancellationException("calcolo abbandonato")
    }

    // -------------------------------------------------------------- il core

    private class Reached(val stop: Int, val walkSec: Int)

    private fun walkableStops(place: Place): List<Reached> {
        val near = reader.stopsNear(place.lat, place.lon, options.accessRadiusM)
        return near
            .map { s ->
                val d = BundleReader.haversine(
                    place.lat, place.lon, reader.stopLat(s), reader.stopLon(s),
                )
                Reached(s, walkSeconds(d))
            }
            .sortedBy { it.walkSec }
            .take(options.maxAccessStops)
    }

    private fun walkSeconds(meters: Double): Int =
        Math.ceil(meters * options.walkFactor / options.walkSpeedMs).toInt()

    /**
     * Il ritardo live da applicare a una corsa che parte, in teoria, a
     * [scheduledEpoch]. Due cautele che prima non c'erano.
     *
     * **Il giorno.** I ritardi descrivono i mezzi in strada ADESSO, ma questo
     * algoritmo guarda tre giorni di servizio (ieri, oggi, domani: alle 00:30
     * la corsa giusta e' quasi sempre quella di ieri alle "24:30"). Senza
     * questo controllo il ritardo osservato oggi finiva pari pari sulla stessa
     * corsa di domani, e l'itinerario per domattina nasceva gia' sbagliato.
     *
     * **L'anticipo.** Un ritardo negativo non si usa MAI per far partire un
     * bus prima: se l'app dice che passa due minuti in anticipo e la persona
     * arriva all'orario scritto, l'ha perso. L'anticipo si ignora e si tiene
     * l'orario di tabella, che e' l'unica cosa su cui si puo' contare.
     */
    private fun liveDelay(
        rt: Realtime,
        trip: Int,
        position: Int,
        stopCount: Int,
        scheduledEpoch: Long,
    ): Int = liveApplied(rt, trip, position, stopCount, scheduledEpoch) ?: 0

    /**
     * Il ritardo dal vivo che si applica davvero, o null se non se ne applica
     * nessuno. La differenza fra null e zero e' quella fra "non ne sappiamo
     * niente" e "e' in orario", ed e' cio' che la tratta porta come
     * [Leg.Ride.monitored]: prima il pannello decideva "dal bus" guardando se
     * la corsa aveva un numero nel pacchetto, anche vecchio di un'ora, mentre
     * gli orari mostrati potevano non usarlo affatto.
     */
    private fun liveApplied(
        rt: Realtime,
        trip: Int,
        position: Int,
        stopCount: Int,
        scheduledEpoch: Long,
    ): Int? {
        if (rt.observedAtEpoch > 0 &&
            Math.abs(scheduledEpoch - rt.observedAtEpoch) > LIVE_WINDOW_SECONDS
        ) {
            return null
        }
        // Prima la previsione della fermata giusta, che e' quella che il
        // tabellone mostra; il numero unico per corsa resta per le corse che
        // le previsioni non coprono. `covers` e' una lettura sola e serve a
        // non pagare una ricerca per ognuna delle migliaia di corse che un
        // calcolo scandisce.
        val live = rt.live
        if (live != null && live.covers(trip)) {
            val now = if (rt.observedAtEpoch > 0) rt.observedAtEpoch else scheduledEpoch
            val at = live.at(trip, position, stopCount, now)
            // Coperta dalle previsioni ma senza risposta: e' troppo vecchia
            // (oltre i tre quarti d'ora del modello). Il tabellone qui dice
            // "orario da tabella", e l'itinerario deve dire lo stesso invece
            // di ripiegare sul numero unico per corsa, che non ha eta'.
            if (at == null) return null
            if (at.certainty != Certainty.SERVED) {
                return at.delaySeconds.coerceAtLeast(0)
            }
        }
        val raw = rt.delayByTrip[trip] ?: return null
        return raw.coerceAtLeast(0)
    }

    private fun serviceDays(aroundEpoch: Long): List<ServiceDay> {
        val date = Instant.ofEpochSecond(aroundEpoch).atZone(Ftb.ROME).toLocalDate()
        val out = ArrayList<ServiceDay>(3)
        for (offset in -1..1) {
            val d = date.plusDays(offset.toLong())
            val dayIndex = ChronoUnit.DAYS.between(reader.feedStart, d).toInt()
            if (dayIndex < 0 || dayIndex >= reader.dayCount) continue
            out.add(ServiceDay(dayIndex, Ftb.serviceDayStart(d).epochSecond))
        }
        return out
    }

    private companion object {
        /**
         * Quanto lontano dall'istante di osservazione un ritardo live ha
         * ancora senso. Due ore: oltre, quella corsa o non e' ancora partita
         * o e' arrivata da un pezzo, e il numero non la riguarda.
         */
        const val LIVE_WINDOW_SECONDS = 2 * 60 * 60

        /** Il valore di `shouldStop` di chi non ha niente da abbandonare. */
        private val NEVER_STOP: () -> Boolean = { false }

        const val INF = Long.MAX_VALUE / 4
        const val KIND_NONE = 0.toByte()
        const val KIND_RIDE = 1.toByte()
        const val KIND_WALK = 2.toByte()
    }

        private fun mark(stop: Int) {
        if (!isMarked[stop]) {
            isMarked[stop] = true
            marked[markedCount++] = stop
        }
    }

    /**
     * Una scansione RAPTOR completa. Ritorna al piu' un viaggio per numero
     * di cambi (il fronte Pareto di questa partenza).
     */
    private fun earliestArrival(
        from: Place,
        to: Place,
        access: List<Reached>,
        egress: List<Reached>,
        departEpoch: Long,
        rt: Realtime,
        latestBoard: Instant?,
        shouldStop: () -> Boolean = NEVER_STOP,
    ): List<Journey> {
        // Lo scratch si ripulisce dalle tracce della query precedente.
        for (i in 0 until markedCount) isMarked[marked[i]] = false
        markedCount = 0
        for (s in touched) {
            bestArr[s] = INF
            for (r in 0..k) {
                roundArr[r][s] = INF
                parentKind[r][s] = KIND_NONE
            }
        }
        touched.clear()

        val days = serviceDays(departEpoch)
        val slack = options.boardSlackSeconds

        for (a in access) {
            val arr = departEpoch + a.walkSec
            touched.add(a.stop)
            roundArr[0][a.stop] = arr
            bestArr[a.stop] = arr
            parentKind[0][a.stop] = KIND_WALK
            parentFromStop[0][a.stop] = -1
            parentWalkSec[0][a.stop] = a.walkSec
            mark(a.stop)
        }

        // La potatura sull'obiettivo: l'arrivo migliore gia' trovato a
        // destinazione taglia i rami che non possono batterlo.
        var bestDest = INF

        val q = HashMap<Int, Int>(256) // pattern -> prima posizione marcata

        for (round in 1..k) {
            checkStop(shouldStop)
            q.clear()
            for (i in 0 until markedCount) {
                val stop = marked[i]
                for (p in reader.patternsAtStop(stop)) {
                    val count = reader.patternStopCount(p)
                    var pos = -1
                    for (j in 0 until count - 1) {
                        if (reader.patternStop(p, j) == stop) {
                            pos = j
                            break
                        }
                    }
                    if (pos < 0) continue
                    val cur = q[p]
                    if (cur == null || pos < cur) q[p] = pos
                }
            }
            for (i in 0 until markedCount) isMarked[marked[i]] = false
            markedCount = 0
            if (q.isEmpty()) break

            // --- la fase in vettura ---------------------------------------
            for ((pattern, startPos) in q) {
                val count = reader.patternStopCount(pattern)
                var curTrip = -1
                var curTripBoardPos = 0
                var curDayStart = 0L
                var curProfile = 0
                var curDep0 = 0
                // L'orario della corsa a bordo alla fermata precedente.
                //
                // Serve perche' il ritardo adesso e' quello della fermata, e
                // due fermate vicine possono averne due diversi: senza questo
                // una previsione piu' bassa della precedente farebbe arrivare
                // il bus a una fermata PRIMA che a quella di prima. La
                // monotonia lungo la corsa e' un vincolo del problema, non
                // una preferenza: RAPTOR ci si appoggia per costruire.
                var curLastEff = 0L
                for (pos in startPos until count) {
                    val stop = reader.patternStop(pattern, pos)
                    var here = Long.MAX_VALUE
                    if (curTrip >= 0) {
                        val sched = curDayStart + curDep0 + reader.profileOffset(curProfile, pos)
                        here = maxOf(
                            sched + liveDelay(rt, curTrip, pos, count, sched),
                            curLastEff,
                        )
                        curLastEff = here
                        var arrival = here
                        var trip = curTrip
                        var dayStart = curDayStart
                        if (rt.live?.skipped(curTrip, pos, curDayStart) == true) {
                            // Si puo' restare a bordo. Per scendere qui, invece,
                            // serve la prima corsa che ferma a entrambi i pali.
                            val boardStop = reader.patternStop(pattern, curTripBoardPos)
                            val next = earliestBoard(
                                pattern, curTripBoardPos, roundArr[round - 1][boardStop] + slack, days, rt,
                                if (round == 1) latestBoard?.epochSecond else null,
                                alight = pos,
                            )
                            arrival = if (next == null) INF else {
                                trip = next.trip
                                dayStart = next.dayStart
                                rideArrival(rt, trip, dayStart, count, curTripBoardPos, pos, next.dep)
                            }
                        }
                        if (arrival < bestArr[stop] && arrival < bestDest) {
                            touched.add(stop)
                            roundArr[round][stop] = arrival
                            bestArr[stop] = arrival
                            parentKind[round][stop] = KIND_RIDE
                            parentTrip[round][stop] = trip
                            parentBoardPos[round][stop] = curTripBoardPos
                            parentAlightPos[round][stop] = pos
                            parentDayStart[round][stop] = dayStart
                            mark(stop)
                        }
                    }
                    // Si puo' salire (o risalire su una corsa migliore)?
                    val label = roundArr[round - 1][stop]
                    if (label < INF && pos < count - 1) {
                        val notBefore = label + slack
                        if (notBefore < here) {
                            val found = earliestBoard(
                                pattern, pos, notBefore, days, rt,
                                if (round == 1) latestBoard?.epochSecond else null,
                            )
                            if (found != null && found.dep < here) {
                                curTrip = found.trip
                                curDayStart = found.dayStart
                                curProfile = reader.tripProfile(found.trip)
                                curDep0 = reader.tripDeparture0(found.trip)
                                curTripBoardPos = pos
                                curLastEff = found.dep
                            }
                        }
                    }
                }
            }

            // --- la fase a piedi: i transfer precalcolati ------------------
            val improvedNow = markedCount
            for (i in 0 until improvedNow) {
                val stop = marked[i]
                val arr = roundArr[round][stop]
                if (arr >= INF) continue
                for (tr in reader.transfersFrom(stop)) {
                    val t2 = arr + tr.seconds
                    if (t2 < bestArr[tr.targetStop] && t2 < bestDest) {
                        touched.add(tr.targetStop)
                        roundArr[round][tr.targetStop] = t2
                        bestArr[tr.targetStop] = t2
                        parentKind[round][tr.targetStop] = KIND_WALK
                        parentFromStop[round][tr.targetStop] = stop
                        parentWalkSec[round][tr.targetStop] = tr.seconds
                        mark(tr.targetStop)
                    }
                }
            }

            // La potatura si aggiorna a fine round.
            for (e in egress) {
                val arr = roundArr[round][e.stop]
                if (arr < INF) bestDest = minOf(bestDest, arr + e.walkSec)
            }
        }

        // --- estrazione: un viaggio per numero di round che migliora -------
        val out = ArrayList<Journey>(3)
        var prevBest = INF
        for (round in 1..k) {
            var best = INF
            var bestStop = -1
            var bestWalk = 0
            for (e in egress) {
                val arr = roundArr[round][e.stop]
                if (arr < INF && arr + e.walkSec < best) {
                    best = arr + e.walkSec
                    bestStop = e.stop
                    bestWalk = e.walkSec
                }
            }
            if (bestStop < 0 || best >= prevBest) continue
            prevBest = best
            reconstruct(from, to, round, bestStop, bestWalk, rt)?.let { out.add(it) }
        }
        return out
    }

    private class Board(val trip: Int, val dep: Long, val dayStart: Long, val delay: Int)

    /**
     * La prima corsa del [pattern] che si puo' prendere alla posizione
     * [pos] non prima di [notBefore], sui giorni di servizio candidati.
     * Ricalca collectFromPattern: ricerca binaria su dep0 col margine dei
     * 65.535 s, poi scansione in avanti finche' una partenza minore resta
     * possibile.
     */
    private fun earliestBoard(
        pattern: Int,
        pos: Int,
        notBefore: Long,
        days: List<ServiceDay>,
        rt: Realtime,
        notAfter: Long?,
        alight: Int? = null,
    ): Board? {
        val first = reader.patternFirstTrip(pattern)
        val count = reader.patternTripCount(pattern)
        if (first < 0 || count == 0) return null
        val canceled = rt.canceledTrips?.forBuild(reader.buildId)
        var best: Board? = null
        for (day in days) {
            val target = notBefore - day.startEpoch
            if (target > reader.maxTripEndSeconds) continue
            val lowerBound = target - 65_535
            var lo = 0
            var hi = count - 1
            var start = count
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (reader.tripDeparture0(first + mid) >= lowerBound) {
                    start = mid
                    hi = mid - 1
                } else {
                    lo = mid + 1
                }
            }
            for (kk in start until count) {
                val trip = first + kk
                val dep0 = reader.tripDeparture0(trip)
                // Le corse sono ordinate per dep0. Nessuno scostamento
                // di fermata o ritardo applicato puo' anticipare la salita.
                if (notAfter != null && day.startEpoch + dep0 > notAfter) break
                val bestSoFar = best
                // Oltre questo dep0 nessuna corsa puo' battere la migliore.
                if (bestSoFar != null && day.startEpoch + dep0 > bestSoFar.dep) break
                if (!reader.serviceActive(reader.tripService(trip), day.dayIndex)) continue
                if (canceled?.get(trip) == day.startEpoch ||
                    rt.live?.canceled(trip, day.startEpoch) == true ||
                    rt.live?.skipped(trip, pos, day.startEpoch) == true ||
                    (alight != null && rt.live?.skipped(trip, alight, day.startEpoch) == true)
                ) continue
                val scheduled = day.startEpoch + dep0 +
                    reader.profileOffset(reader.tripProfile(trip), pos)
                val delay = liveDelay(rt, trip, pos, count, scheduled)
                val dep = scheduled + delay
                if (dep < notBefore || (notAfter != null && dep > notAfter)) continue
                if (bestSoFar == null || dep < bestSoFar.dep) {
                    best = Board(trip, dep, day.startEpoch, delay)
                }
            }
        }
        return best
    }

    private fun rideArrival(
        rt: Realtime, trip: Int, dayStart: Long, stopCount: Int, boardPos: Int, alightPos: Int, boardEpoch: Long,
    ): Long {
        val start = dayStart + reader.tripDeparture0(trip)
        val profile = reader.tripProfile(trip)
        var eff = boardEpoch
        for (p in (boardPos + 1)..alightPos) {
            val sched = start + reader.profileOffset(profile, p)
            eff = maxOf(sched + liveDelay(rt, trip, p, stopCount, sched), eff)
        }
        return eff
    }

    private fun reconstruct(
        from: Place,
        to: Place,
        roundIn: Int,
        egressStop: Int,
        egressWalkSec: Int,
        rt: Realtime,
    ): Journey? {
        val legs = ArrayList<Leg>(roundIn * 2 + 2)
        var walkTotal = egressWalkSec
        var cur = egressStop
        var round = roundIn

        legs.add(
            Leg.Walk(
                fromStop = egressStop,
                toStop = -1,
                fromLat = reader.stopLat(egressStop),
                fromLon = reader.stopLon(egressStop),
                toLat = to.lat,
                toLon = to.lon,
                seconds = egressWalkSec,
                departure = Instant.ofEpochSecond(roundArr[roundIn][egressStop]),
            ),
        )

        var rides = 0
        while (round > 0) {
            when (parentKind[round][cur]) {
                KIND_WALK -> {
                    val fromStop = parentFromStop[round][cur]
                    if (fromStop < 0) return null // accesso: non dovrebbe stare qui
                    val sec = parentWalkSec[round][cur]
                    legs.add(
                        Leg.Walk(
                            fromStop = fromStop,
                            toStop = cur,
                            fromLat = reader.stopLat(fromStop),
                            fromLon = reader.stopLon(fromStop),
                            toLat = reader.stopLat(cur),
                            toLon = reader.stopLon(cur),
                            seconds = sec,
                            departure = Instant.ofEpochSecond(roundArr[round][cur] - sec),
                        ),
                    )
                    walkTotal += sec
                    cur = fromStop
                }

                KIND_RIDE -> {
                    val trip = parentTrip[round][cur]
                    val boardPos = parentBoardPos[round][cur]
                    val alightPos = parentAlightPos[round][cur]
                    val dayStart = parentDayStart[round][cur]
                    val pattern = reader.tripPattern(trip)
                    val profile = reader.tripProfile(trip)
                    val dep0 = reader.tripDeparture0(trip)
                    // Lo STESSO ritardo che ha deciso il percorso, non quello
                    // grezzo: altrimenti la tratta mostrata all'utente porta
                    // un orario diverso da quello con cui l'itinerario e'
                    // stato costruito.
                    val stopCount = reader.patternStopCount(pattern)
                    val schedBoard = dayStart + dep0 + reader.profileOffset(profile, boardPos)
                    val applied = liveApplied(rt, trip, boardPos, stopCount, schedBoard)
                    val delay = applied ?: 0
                    // Alla discesa il ritardo puo' essere un altro: le
                    // previsioni sono fermata per fermata, e su un terzo
                    // delle corse cambiano di piu' di un minuto lungo il
                    // percorso.
                    //
                    // Si ripercorre la tratta fermata per fermata invece di
                    // guardare solo quella di discesa, per due ragioni che
                    // sono la stessa: la monotonia lungo la corsa e' un
                    // vincolo — non si puo' arrivare prima di partire — e il
                    // numero mostrato deve essere lo STESSO con cui
                    // l'itinerario e' stato costruito, che nel giro di
                    // ricerca si porta avanti di fermata in fermata. Con una
                    // fermata intermedia piu' in ritardo delle due estreme,
                    // guardare solo la discesa avrebbe mostrato un arrivo
                    // piu' presto del vero, e una coincidenza stretta come
                    // comoda.
                    val arrivoEff = rideArrival(rt, trip, dayStart, stopCount, boardPos, alightPos, schedBoard + delay)
                    val boardStop = reader.patternStop(pattern, boardPos)
                    legs.add(
                        Leg.Ride(
                            pattern = pattern,
                            trip = trip,
                            route = reader.patternRoute(pattern),
                            boardStop = boardStop,
                            alightStop = cur,
                            boardPosition = boardPos,
                            alightPosition = alightPos,
                            departure = Instant.ofEpochSecond(
                                dayStart + dep0 + reader.profileOffset(profile, boardPos) + delay,
                            ),
                            arrival = Instant.ofEpochSecond(arrivoEff),
                            delaySeconds = delay,
                            monitored = applied != null,
                        ),
                    )
                    rides++
                    cur = boardStop
                    round--
                }

                else -> return null // etichetta orfana: non ricostruibile
            }
        }

        // L'accesso a piedi dal luogo di partenza.
        if (parentKind[0][cur] != KIND_WALK || parentFromStop[0][cur] != -1) return null
        val accessSec = parentWalkSec[0][cur]
        walkTotal += accessSec
        // La camminata parte giusto in tempo per la prima salita: partire
        // prima significherebbe solo aspettare alla fermata.
        val firstRideDep = legs.last().let { (it as? Leg.Ride)?.departure }
        val accessDep = firstRideDep?.minusSeconds(accessSec.toLong() + options.boardSlackSeconds)
            ?: Instant.ofEpochSecond(roundArr[0][cur] - accessSec)
        legs.add(
            Leg.Walk(
                fromStop = -1,
                toStop = cur,
                fromLat = from.lat,
                fromLon = from.lon,
                toLat = reader.stopLat(cur),
                toLon = reader.stopLon(cur),
                seconds = accessSec,
                departure = accessDep,
            ),
        )

        legs.reverse()

        // Camminate consecutive (transfer + uscita, o accesso + transfer) si
        // fondono in una: "8 min a piedi" e' leggibile, "8 min + 0 min" no.
        val merged = ArrayList<Leg>(legs.size)
        for (leg in legs) {
            val prev = merged.lastOrNull()
            if (leg is Leg.Walk && prev is Leg.Walk) {
                merged[merged.size - 1] = Leg.Walk(
                    fromStop = prev.fromStop,
                    toStop = leg.toStop,
                    fromLat = prev.fromLat,
                    fromLon = prev.fromLon,
                    toLat = leg.toLat,
                    toLon = leg.toLon,
                    seconds = prev.seconds + leg.seconds,
                    departure = prev.departure,
                )
            } else {
                merged.add(leg)
            }
        }
        return Journey(legs = merged, transfers = rides - 1, walkSeconds = walkTotal)
    }

    /** Filtra i dominati: parte prima, arriva dopo, con piu' cambi = fuori. */
    private fun pareto(journeys: List<Journey>): List<Journey> {
        val sorted = journeys.sortedWith(
            compareBy({ it.departure }, { it.arrival }, { it.transfers }),
        )
        val out = ArrayList<Journey>(sorted.size)
        for (j in sorted) {
            val dominated = sorted.any { o ->
                o !== j &&
                    o.departure >= j.departure &&
                    o.arrival <= j.arrival &&
                    o.transfers <= j.transfers &&
                    (o.departure > j.departure || o.arrival < j.arrival || o.transfers < j.transfers)
            }
            if (!dominated) out.add(j)
        }
        return out
    }
}
