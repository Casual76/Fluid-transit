package dev.antigravity.fluidtransit.ui.map

import dev.antigravity.fluidtransit.data.rt.RtDelays
import dev.antigravity.fluidtransit.data.rt.RtVehicles
import dev.antigravity.fluidtransit.routing.CanceledTrips
import dev.antigravity.fluidtransit.routing.BundleReader
import dev.antigravity.fluidtransit.routing.ServiceDays

/**
 * Lo snapshot realtime risolto contro il bundle: hash → indici, indici →
 * colori e categorie. Si calcola su Dispatchers.Default a ogni poll; tutto
 * cio' che la UI e la mappa toccano viene da qui, mai dai byte grezzi.
 */
class ResolvedRt(
    val buses: List<BusRender>,
    /** vehKey → i dettagli che servono al tap e al volo sul bus. */
    val busMetaByKey: Map<Int, BusMeta>,
    /** tripIndex → ritardo in secondi, dal feed trip-updates. */
    val delayByTrip: Map<Int, Int>,
    val canceledTrips: CanceledTrips,
    /** tripIndex → vehKey del bus vivo che sta facendo quella corsa. */
    val vehicleByTrip: Map<Int, Int>,
    /** Percentuale di trip_id del feed riconosciuti nel bundle: diagnostica. */
    val resolvedPercent: Int?,
    /**
     * Il bundle contro cui e' stato risolto. Gli indici di corsa qui sopra
     * valgono solo li': dopo uno scambio, `vehicleByTrip` letto con l'indice
     * di un altro bundle da' il bus di un'altra corsa.
     */
    val buildId: Long = 0L,
)

class BusMeta(
    val vehKey: Int,
    val tripHash: Long,
    val routeHash: Long,
    val tripIndex: Int,
    val routeIndex: Int,
    val lat: Double,
    val lon: Double,
    val fixAgeSec: Int,
)

// Al capolinea il veicolo conserva la chiave e cambia corsa. Se manca
// l'hash, solo un indice risolto nello stesso bundle puo' confermarla.
internal fun ResolvedRt.vehicleFor(ref: TripRef, currentBuild: Long?): BusMeta? {
    if (buildId != currentBuild) return null
    val meta = busMetaByKey[ref.vehKey] ?: return null
    val sameTrip = if (ref.tripHash != 0L && meta.tripHash != 0L) {
        ref.tripHash == meta.tripHash
    } else {
        ref.tripIndex >= 0 && ref.tripIndex == meta.tripIndex
    }
    return meta.takeIf { sameTrip }
}

// Il feed puo' nominare due corse dello stesso bus. Sulla mappa vince
// il rilevamento piu' fresco: solo quella corsa offre il volo sul mezzo.
internal fun ResolvedRt.vehicleForDeparture(trip: Int, currentBuild: Long, canceled: Boolean): BusMeta? {
    if (canceled || trip < 0 || buildId != currentBuild) return null
    val key = vehicleByTrip[trip] ?: return null
    return busMetaByKey[key]?.takeIf { it.tripIndex == trip }
}

/** Il grigio dei bus di cui il bundle non sa niente. */
private const val UNKNOWN_COLOR = 0x8A8A93

/**
 * Oltre questo scarto fra l'orologio del telefono e quello del proxy non si
 * corregge piu': non e' latenza, e' un orologio sbagliato.
 */
private const val MAX_SNAPSHOT_LAG_SEC = 300L

/**
 * La chiave con cui un mezzo resta LO STESSO mezzo fra due snapshot.
 *
 * Il feed non mette `vehicle.id` su tutti i veicoli, e fino alla Fase 8
 * quelli senza finivano tutti sulla chiave 0: un solo marker, che a ogni
 * poll rimbalzava da un capo all'altro della Toscana. Senza id l'identita'
 * migliore che abbiamo e' la corsa che il mezzo sta facendo.
 */
private fun vehicleKey(v: dev.antigravity.fluidtransit.data.rt.RtVehicle): Int {
    if (v.vehKey != 0) return v.vehKey
    var h = v.tripHash
    if (h == 0L) h = v.routeHash * 31 + v.startTimeSec
    val mixed = (h xor (h ushr 32)).toInt()
    return if (mixed == 0) 1 else mixed
}

fun resolveRt(reader: BundleReader, vehicles: RtVehicles, delays: RtDelays?): ResolvedRt {
    // I contatori riguardano SOLO i veicoli, e contano anche i successi del
    // matcher secondario. Prima il denominatore raccoglieva pure i ritardi
    // (resolveTrip e' chiamata anche nel loop qui sotto) e il numeratore
    // ignorava il ripiego: la percentuale non misurava quello che dichiarava,
    // quindi non si poteva usare per capire se un cambio al matcher fosse un
    // miglioramento o un peggioramento.
    var withTripId = 0
    var resolved = 0

    // Quanto e' passato da quando il proxy ha generato questo snapshot.
    //
    // `fixAgeSec` nei record e' l'eta' del rilevamento GPS ALLORA. Fra allora
    // e adesso ci sono il giro di cron, la cache dell'edge e il giro di poll
    // dell'app: decine di secondi, che a 30 km/h sono centinaia di metri. Non
    // sommarli voleva dire disegnare ogni mezzo sistematicamente indietro
    // rispetto a dov'e' davvero — e, peggio, dare al moto sulla strada un
    // bersaglio fermo che poi lo tirava all'indietro.
    //
    // Il clamp c'e' perche' questo e' l'unico punto in cui entra l'orologio
    // del telefono: se e' sbagliato, il danno resta limitato.
    val sinceSnapshot = if (vehicles.generatedAt > 0L) {
        (java.time.Instant.now().epochSecond - vehicles.generatedAt)
            .coerceIn(0L, MAX_SNAPSHOT_LAG_SEC)
            .toInt()
    } else {
        0
    }

    fun resolveTrip(tripHash: Long, routeHash: Long, direction: Int, startTime: Int): Int {
        if (tripHash != 0L) {
            val direct = reader.findTripByIdHash(tripHash)
            if (direct >= 0) return direct
        }
        // Il matcher secondario del piano: le due generazioni di dati non
        // sono sincronizzate e i trip_id orfani sono la normalita', non
        // l'eccezione.
        if (routeHash != 0L && direction >= 0 && startTime >= 0) {
            val matched = reader.findTripByRouteAndDeparture(routeHash, direction, startTime)
            if (matched >= 0) return matched
        }
        return -1
    }

    val buses = ArrayList<BusRender>(vehicles.list.size)
    val metaByKey = HashMap<Int, BusMeta>(vehicles.list.size * 2)
    val vehicleByTrip = HashMap<Int, Int>(vehicles.list.size * 2)

    // Dove sta ogni chiave dentro `buses`, per accorgersi dei doppioni.
    //
    // Due record con lo STESSO mezzo capitano: al cambio di corsa di un
    // blocco il feed puo' pubblicare il veicolo due volte, una per la corsa
    // che finisce e una per quella che comincia, con due posizioni diverse.
    // Piu' in giu' la lista arriva al livello dei marker, che e' indicizzato
    // per chiave: il secondo record sovrascriveva il primo nello stesso
    // istante, il marker riceveva due rilevamenti in conflitto e a ogni giro
    // rimbalzava fra i due punti. E' uno dei modi in cui un bus "si
    // teletrasporta", e non si vede mai in un fotogramma solo.
    val whereByKey = HashMap<Int, Int>(vehicles.list.size * 2)

    /** Quanto vale un rilevamento: piu' basso e' meglio, l'eta' ignota per ultima. */
    fun freschezza(fixAge: Int) = if (fixAge < 0) Int.MAX_VALUE else fixAge

    for (v in vehicles.list) {
        // Igiene misurata sul feed vero: ~300 mezzi su 1100 non hanno ne'
        // corsa ne' linea (depositi, fuori servizio) e ~100 hanno un fix
        // piu' vecchio di 10 minuti. Non sono "bus vivi": via.
        if (v.tripHash == 0L && v.routeHash == 0L) continue
        // L'eta' del rilevamento riportata ad adesso: e' questa che decide se
        // il mezzo e' ancora "vivo", ed e' questa che il moto sulla strada usa
        // per estrapolare in avanti. -1 resta -1: eta' ignota.
        val fixAgeNow = if (v.fixAgeSec < 0) -1 else v.fixAgeSec + sinceSnapshot
        if (fixAgeNow > 600) continue
        if (v.tripHash != 0L) withTripId++
        val tripIndex = resolveTrip(v.tripHash, v.routeHash, v.direction, v.startTimeSec)
        if (v.tripHash != 0L && tripIndex >= 0) resolved++
        val patternIndex = if (tripIndex >= 0) reader.tripPattern(tripIndex) else -1
        val routeIndex = when {
            patternIndex >= 0 -> reader.patternRoute(patternIndex)
            v.routeHash != 0L -> reader.findRouteByIdHash(v.routeHash)
            else -> -1
        }
        val key = vehicleKey(v)
        val color = if (routeIndex >= 0) reader.routeDisplayColor(routeIndex) else UNKNOWN_COLOR
        val cat = if (
            routeIndex >= 0 &&
            reader.routeAgency(routeIndex).contains("extraurbano", ignoreCase = true)
        ) {
            "e"
        } else {
            "u"
        }
        val rhHex = java.lang.Long.toHexString(
            if (routeIndex >= 0) reader.routeIdHash(routeIndex) else v.routeHash,
        )
        // Fra due record dello stesso mezzo vince quello col rilevamento
        // piu' fresco: e' l'unico criterio che non dipende dall'ordine in
        // cui il feed li ha messi in fila.
        val gia = whereByKey[key]
        if (gia != null && freschezza(buses[gia].fixAgeSec) <= freschezza(fixAgeNow)) continue

        val render = BusRender(
            vehKey = key,
            lat = v.lat,
            lon = v.lon,
            bearingDeg = v.bearingDeg,
            colorRgb = color,
            cat = cat,
            routeHashHex = rhHex,
            tripHashHex = java.lang.Long.toHexString(v.tripHash),
            patternIndex = patternIndex,
            speedMs = v.speedMs,
            fixAgeSec = fixAgeNow,
        )
        if (gia != null) {
            buses[gia] = render
        } else {
            whereByKey[key] = buses.size
            buses.add(render)
        }
        metaByKey[key] = BusMeta(
            vehKey = key,
            tripHash = v.tripHash,
            routeHash = v.routeHash,
            tripIndex = tripIndex,
            routeIndex = routeIndex,
            lat = v.lat,
            lon = v.lon,
            fixAgeSec = fixAgeNow,
        )
        if (tripIndex >= 0) vehicleByTrip[tripIndex] = key
    }

    val delayByTrip = HashMap<Int, Int>()
    val canceled = HashMap<Int, Long>()
    if (delays != null) {
        for (d in delays.byTripHash.values) {
            val tripIndex = resolveTrip(d.tripHash, d.routeHash, d.direction, d.startTimeSec)
            if (tripIndex < 0) continue
            if (d.canceled) {
                val observed = delays.feedTimestamp.takeIf { it > 0 } ?: delays.generatedAt
                canceled[tripIndex] = ServiceDays.observedStart(reader, tripIndex, observed)
            } else if (!d.noData) {
                delayByTrip[tripIndex] = d.delaySec
            }
        }
    }

    return ResolvedRt(
        buses = buses,
        busMetaByKey = metaByKey,
        delayByTrip = delayByTrip,
        canceledTrips = CanceledTrips(reader.buildId, canceled),
        vehicleByTrip = vehicleByTrip,
        resolvedPercent = if (withTripId > 0) resolved * 100 / withTripId else null,
        buildId = reader.buildId,
    )
}
