package dev.antigravity.fluidtransit.bundler

import dev.antigravity.fluidtransit.routing.ByteBuf
import dev.antigravity.fluidtransit.routing.Ftb
import dev.antigravity.fluidtransit.routing.FtbWriter
import dev.antigravity.fluidtransit.routing.StringTable
import java.io.File
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Costruisce il bundle `.ftb` (formato 2) da un feed GTFS.
 *
 * Discende dal builder dello spike 3, validato sull'intera Toscana (2,7 s
 * entro 2 GB di heap), con le differenze del formato 2:
 *
 *  - i `trip_id` non finiscono piu' in chiaro nella tabella stringhe: il
 *    realtime aggancia per hash via TRIP_ID_INDEX;
 *  - fermate e linee portano l'hash del loro id GTFS (STOP_ID_INDEX,
 *    `routeIdHash`): e' l'identita' stabile per preferiti e matcher
 *    secondario;
 *  - le collisioni di hash non sono una statistica ma un errore: il lettore
 *    si fida dell'uguaglianza degli hash proprio perche' qui si garantisce
 *    che sugli id reali non collidono;
 *  - le corse scartate vengono contate e riportate, non perse in silenzio;
 *  - la sezione TRANSFERS: trasferimenti a piedi precalcolati fra fermate
 *    vicine.
 */
class BundleBuilder(
    private val gtfsDir: File,
    private val areaFilter: String?,
) {

    // --- risultati misurati, riportati a fine build -----------------------
    class Stats {
        var stopsTotal = 0
        var stopsKept = 0
        var routesKept = 0
        var tripsTotal = 0
        var tripsKept = 0
        var stopTimeRowsTotal = 0L
        var stopTimeRowsKept = 0L
        var patterns = 0
        var patternStopEntries = 0
        var profiles = 0
        var profileValues = 0
        var dwellEntries = 0L
        var maxTripSpanSeconds = 0

        /** dep0 + ultimo scostamento: quanto tardi arriva la corsa piu' notturna. */
        var maxTripEndSeconds = 0
        var servicesKept = 0

        // Le perdite, contate una per una. Un builder che scarta in silenzio
        // e' un bundle che mente: questi numeri finiscono nel report del gate
        // notturno, e un salto anomalo e' un feed cambiato sotto i piedi.
        var droppedSingleStop = 0
        var droppedNegativeDep0 = 0
        var droppedOffsetOverflow = 0

        var transferEdges = 0
        var transferCapped = 0
        var patternsWithShape = 0
        var patternPolyFallback = 0
        val sectionBytes = LinkedHashMap<String, Int>()
        var buildMillis = 0L

        /**
         * Corse attive in ogni giorno della finestra. E' il dato del gate
         * "feed valido ma lunedi' ha zero corse" (`tools/gate`), che confronta
         * la stessa DATA nei due build. Erano solo i primi sette giorni, e per
         * quelli fuori dalla finestra vecchia restava lo stesso giorno della
         * settimana prima: cosi' Natale 2026, accanto a un venerdi' di scuola,
         * e' sembrato un feed rotto.
         */
        var tripsActivePerDay = IntArray(0)
        var feedStartDate = ""
        var feedEndDate = ""
    }

    val stats = Stats()

    // --- chiavi per la deduplica -----------------------------------------

    /** IntArray usabile come chiave di HashMap, con hash memorizzato. */
    private class IntKey(val a: IntArray) {
        private val h = a.contentHashCode()
        override fun hashCode() = h
        override fun equals(other: Any?) = other is IntKey && a.contentEquals(other.a)
    }

    /**
     * Profilo di percorrenza: gli scostamenti dalla partenza della corsa piu'
     * le soste. Due corse dello stesso pattern in fasce orarie diverse hanno
     * quasi sempre gli stessi tempi relativi e differiscono solo per l'orario
     * di partenza: e' questa la ragione per cui la deduplica rende (misurato:
     * fattore 25,1x su questo feed).
     */
    private class ProfileKey(val offsets: IntArray, val dwell: IntArray) {
        private val h = 31 * offsets.contentHashCode() + dwell.contentHashCode()
        override fun hashCode() = h
        override fun equals(other: Any?) =
            other is ProfileKey && offsets.contentEquals(other.offsets) && dwell.contentEquals(other.dwell)
    }

    fun build(out: File) {
        val t0 = System.currentTimeMillis()

        val feed = readFeedInfo()
        val stops = readStops()
        val routes = readRoutes()
        val services = readServices(feed.start, feed.end)
        val trips = readTrips(routes.idToIndex, services.idToIndex)

        val collected = collectPatterns(stops, trips)
        val polylines = buildPolylines(stops, trips, collected)

        writeBundle(out, feed, stops, routes, services, trips, collected, polylines)

        // Corse attive per ciascun giorno della finestra: il dato del gate
        // giornaliero del workflow notturno.
        val days = feed.dayCount
        val perDay = IntArray(days)
        for (t in collected.tripIndex.indices) {
            val service = trips.service[collected.tripIndex[t]]
            val bitmap = services.bitmaps[service]
            for (d in 0 until days) {
                if ((bitmap[d / 8].toInt() shr (d % 8)) and 1 == 1) perDay[d]++
            }
        }
        stats.tripsActivePerDay = perDay
        stats.feedStartDate = feed.start.toString()
        stats.feedEndDate = feed.end.toString()

        stats.buildMillis = System.currentTimeMillis() - t0
    }

    // ------------------------------------------------------------------ feed

    private class Feed(val start: LocalDate, val end: LocalDate, val dayCount: Int)

    private fun readFeedInfo(): Feed {
        val file = File(gtfsDir, "feed_info.txt")
        var start: LocalDate? = null
        var end: LocalDate? = null
        if (file.exists()) {
            CsvCursor.open(file) { csv ->
                val cs = csv.column("feed_start_date")
                val ce = csv.column("feed_end_date")
                if (csv.nextRow()) {
                    if (!csv.isEmpty(cs)) start = Ftb.parseGtfsDate(csv.int(cs))
                    if (!csv.isEmpty(ce)) end = Ftb.parseGtfsDate(csv.int(ce))
                }
            }
        }
        val s = start ?: error("feed_info.txt senza feed_start_date: finestra di validita' ignota")
        val e = end ?: error("feed_info.txt senza feed_end_date: finestra di validita' ignota")
        val days = ChronoUnit.DAYS.between(s, e).toInt() + 1
        require(days in 1..400) { "finestra di validita' implausibile: $days giorni" }
        return Feed(s, e, days)
    }

    // ----------------------------------------------------------------- stops

    class Stops {
        val idToIndex = HashMap<String, Int>()
        val ids = ArrayList<String>()
        val lat = ArrayList<Int>()
        val lon = ArrayList<Int>()
        val name = ArrayList<String>()
        val code = ArrayList<String>()
        val parent = ArrayList<String>()
        val area = ArrayList<String>()
        val size: Int get() = ids.size
    }

    /**
     * Il nome di una fermata, ripulito dalle code che nessuno voleva.
     *
     * Misurato sul feed del 16/09/2026, su 33.930 fermate: 212 nomi hanno
     * uno spazio doppio — quasi tutte all'Elba, nella forma "San Piero,  Via
     * San Francesco" — e 17 finiscono con un trattino o un trattino basso,
     * tipo "ANTELLA_". Sono lo 0,7% delle fermate, ma si vedono: uno spazio
     * doppio in mezzo a un nome e un trattino basso in fondo si leggono come
     * un difetto dell'app, non della fonte, perche' l'app e' l'unica cosa
     * che la persona vede.
     *
     * Si pulisce QUI e non nel lettore per due ragioni. La prima e' che il
     * dato sbagliato e' il dato, non il modo di leggerlo, e il lettore deve
     * restare una mappatura di byte senza opinioni. La seconda e' che
     * `stopName` sta dentro le liste che si ridisegnano: farlo li' vorrebbe
     * dire una stringa nuova per ogni riga, ogni volta.
     *
     * Il punto finale NON si tocca: 125 nomi finiscono con un punto, e sono
     * abbreviazioni vere — "Monsummano T.", "Serravalle P.se" — dove
     * togliere il punto cambierebbe la parola.
     */
    internal fun pulisciNome(raw: String): String {
        var s = raw.trim()
        while (s.isNotEmpty() && (s.last() == '_' || s.last() == '-')) {
            s = s.substring(0, s.length - 1).trimEnd()
        }
        if (!s.contains("  ")) return s
        val sb = StringBuilder(s.length)
        var spazio = false
        for (c in s) {
            val e = c == ' ' || c == '	'
            if (e && spazio) continue
            sb.append(if (e) ' ' else c)
            spazio = e
        }
        return sb.toString().trim()
    }

    private fun readStops(): Stops {
        val s = Stops()
        CsvCursor.open(File(gtfsDir, "stops.txt")) { csv ->
            val cId = csv.requireColumn("stop_id")
            val cName = csv.requireColumn("stop_name")
            val cLat = csv.requireColumn("stop_lat")
            val cLon = csv.requireColumn("stop_lon")
            val cCode = csv.column("stop_code")
            val cParent = csv.column("parent_station")
            val cArea = csv.column("area_id")
            while (csv.nextRow()) {
                val lat = csv.double(cLat)
                val lon = csv.double(cLon)
                if (lat.isNaN() || lon.isNaN()) continue
                val id = csv.string(cId)
                s.idToIndex[id] = s.ids.size
                s.ids.add(id)
                s.lat.add(Math.round(lat * Ftb.COORD_SCALE).toInt())
                s.lon.add(Math.round(lon * Ftb.COORD_SCALE).toInt())
                s.name.add(pulisciNome(csv.string(cName)))
                s.code.add(csv.string(cCode))
                s.parent.add(csv.string(cParent))
                s.area.add(csv.string(cArea))
            }
        }
        stats.stopsTotal = s.size
        return s
    }

    // ---------------------------------------------------------------- routes

    class Routes {
        val idToIndex = HashMap<String, Int>()
        val ids = ArrayList<String>()
        val shortName = ArrayList<String>()
        val longName = ArrayList<String>()
        val agency = ArrayList<String>()
        val type = ArrayList<Int>()
        val color = ArrayList<Int>()
        val size: Int get() = shortName.size
    }

    private fun readRoutes(): Routes {
        // Il nome leggibile dell'azienda ("at - Firenze urbano"), non il suo
        // codice ("UFI"): e' quello che la scheda linea mostra, e la
        // categoria urbano/extraurbano si legge da li'. Trovato sul device:
        // la scheda diceva "Urbano · UFI" e le extraurbane risultavano
        // urbane, perche' agency.txt non veniva mai letto.
        val agencyNames = HashMap<String, String>()
        val agencyFile = File(gtfsDir, "agency.txt")
        if (agencyFile.exists()) {
            CsvCursor.open(agencyFile) { csv ->
                val cId = csv.column("agency_id")
                val cName = csv.requireColumn("agency_name")
                while (csv.nextRow()) {
                    agencyNames[csv.string(cId)] = csv.string(cName)
                }
            }
        }

        val r = Routes()
        CsvCursor.open(File(gtfsDir, "routes.txt")) { csv ->
            val cId = csv.requireColumn("route_id")
            val cShort = csv.column("route_short_name")
            val cLong = csv.column("route_long_name")
            val cAgency = csv.column("agency_id")
            val cType = csv.column("route_type")
            val cColor = csv.column("route_color")
            while (csv.nextRow()) {
                val id = csv.string(cId)
                r.idToIndex[id] = r.size
                r.ids.add(id)
                // Contati sul feed del 16/09/2026: 208 nomi di linea su
                // 1.892 hanno uno spazio in coda. Invisibile da solo, ma
                // apre un buco davanti al puntino che separa i pezzi di una
                // riga — "12 - CENTRO  - ogni 20 min" — e rompe l'ordine
                // alfabetico fra due nomi identici.
                r.shortName.add(pulisciNome(csv.string(cShort)))
                r.longName.add(pulisciNome(csv.string(cLong)))
                val agencyId = csv.string(cAgency)
                r.agency.add(agencyNames[agencyId] ?: agencyId)
                r.type.add(csv.int(cType, 3))
                r.color.add(csv.string(cColor).toIntOrNull(16) ?: 0)
            }
        }
        return r
    }

    // -------------------------------------------------------------- services

    class Services(val dayCount: Int) {
        val idToIndex = HashMap<String, Int>()
        val ids = ArrayList<String>()

        /** Un bit per giorno della finestra di validita'. */
        val bitmaps = ArrayList<ByteArray>()

        fun indexOf(id: String): Int = idToIndex.getOrPut(id) {
            ids.add(id)
            bitmaps.add(ByteArray((dayCount + 7) / 8))
            ids.size - 1
        }

        fun set(index: Int, day: Int, active: Boolean) {
            if (day < 0 || day >= dayCount) return
            val b = bitmaps[index]
            val mask = (1 shl (day % 8))
            if (active) b[day / 8] = (b[day / 8].toInt() or mask).toByte()
            else b[day / 8] = (b[day / 8].toInt() and mask.inv()).toByte()
        }
    }

    private fun readServices(start: LocalDate, end: LocalDate): Services {
        val dayCount = ChronoUnit.DAYS.between(start, end).toInt() + 1
        val s = Services(dayCount)

        // calendar.txt: la regola settimanale, valida in un intervallo.
        val calendar = File(gtfsDir, "calendar.txt")
        if (calendar.exists()) {
            CsvCursor.open(calendar) { csv ->
                val cId = csv.requireColumn("service_id")
                val cDays = intArrayOf(
                    csv.requireColumn("monday"), csv.requireColumn("tuesday"),
                    csv.requireColumn("wednesday"), csv.requireColumn("thursday"),
                    csv.requireColumn("friday"), csv.requireColumn("saturday"),
                    csv.requireColumn("sunday"),
                )
                val cStart = csv.requireColumn("start_date")
                val cEnd = csv.requireColumn("end_date")
                while (csv.nextRow()) {
                    val idx = s.indexOf(csv.string(cId))
                    val from = Ftb.parseGtfsDate(csv.int(cStart))
                    val to = Ftb.parseGtfsDate(csv.int(cEnd))
                    val weekly = BooleanArray(7) { csv.int(cDays[it], 0) == 1 }
                    var d = if (from.isBefore(start)) start else from
                    val last = if (to.isAfter(end)) end else to
                    while (!d.isAfter(last)) {
                        // DayOfWeek.value: lunedi' = 1. L'array parte da lunedi'.
                        if (weekly[d.dayOfWeek.value - 1]) {
                            s.set(idx, ChronoUnit.DAYS.between(start, d).toInt(), true)
                        }
                        d = d.plusDays(1)
                    }
                }
            }
        }

        // calendar_dates.txt: le eccezioni, che vincono sempre sulla regola.
        val dates = File(gtfsDir, "calendar_dates.txt")
        if (dates.exists()) {
            CsvCursor.open(dates) { csv ->
                val cId = csv.requireColumn("service_id")
                val cDate = csv.requireColumn("date")
                val cType = csv.requireColumn("exception_type")
                while (csv.nextRow()) {
                    val idx = s.indexOf(csv.string(cId))
                    val date = Ftb.parseGtfsDate(csv.int(cDate))
                    if (date.isBefore(start) || date.isAfter(end)) continue
                    val day = ChronoUnit.DAYS.between(start, date).toInt()
                    s.set(idx, day, csv.int(cType) == 1)
                }
            }
        }
        return s
    }

    // ------------------------------------------------------------------ trips

    class Trips {
        val idToIndex = HashMap<String, Int>()
        val ids = ArrayList<String>()
        val route = ArrayList<Int>()
        val service = ArrayList<Int>()
        val direction = ArrayList<Int>()
        val shapeId = ArrayList<String>()
        val size: Int get() = ids.size
    }

    private fun readTrips(routeIndex: Map<String, Int>, serviceIndex: Map<String, Int>): Trips {
        val t = Trips()
        CsvCursor.open(File(gtfsDir, "trips.txt")) { csv ->
            val cTrip = csv.requireColumn("trip_id")
            val cRoute = csv.requireColumn("route_id")
            val cService = csv.requireColumn("service_id")
            val cDir = csv.column("direction_id")
            val cShape = csv.column("shape_id")
            while (csv.nextRow()) {
                val r = routeIndex[csv.string(cRoute)] ?: continue
                val sv = serviceIndex[csv.string(cService)] ?: continue
                t.idToIndex[csv.string(cTrip)] = t.size
                t.ids.add(csv.string(cTrip))
                t.route.add(r)
                t.service.add(sv)
                t.direction.add(csv.int(cDir, 0).coerceIn(0, 1))
                t.shapeId.add(csv.string(cShape))
            }
        }
        stats.tripsTotal = t.size
        return t
    }

    // ------------------------------------------------------- pattern collapse

    class Collected {
        /** Per pattern: sequenza di indici di fermata (indici globali di Stops). */
        val patternStops = ArrayList<IntArray>()
        val patternRoute = ArrayList<Int>()
        val patternDirection = ArrayList<Int>()

        /** Per profilo: scostamenti in secondi dalla partenza, e soste sparse. */
        val profileOffsets = ArrayList<IntArray>()
        val profileDwell = ArrayList<IntArray>()

        /** Per corsa selezionata. */
        val tripIndex = ArrayList<Int>()
        val tripPattern = ArrayList<Int>()
        val tripProfile = ArrayList<Int>()
        val tripDep0 = ArrayList<Int>()

        val usedStops = HashSet<Int>()
        val usedServices = HashSet<Int>()
        val usedRoutes = HashSet<Int>()
    }

    /**
     * Unico passaggio su `stop_times.txt`.
     *
     * Il file e' raggruppato per corsa: si accumulano le righe della corsa in
     * corso e si decide al cambio. Cosi' la memoria resta quella di una corsa
     * sola - una trentina di righe - invece dei 282 MB del file. Se il feed
     * smettesse di essere raggruppato, il controllo sotto lo direbbe subito
     * invece di produrre in silenzio un bundle con corse spezzate.
     */
    private fun collectPatterns(stops: Stops, trips: Trips): Collected {
        val c = Collected()
        val patternIndex = HashMap<IntKey, Int>()
        val profileIndex = HashMap<ProfileKey, Int>()
        val seenTrips = HashSet<String>()

        var currentTrip = ""
        var currentTripIdx = -1
        val seq = ArrayList<Int>() // stop_sequence
        val stopIdx = ArrayList<Int>()
        val arrival = ArrayList<Int>()
        val departure = ArrayList<Int>()

        fun flush() {
            if (currentTripIdx < 0 || stopIdx.isEmpty()) return
            stats.stopTimeRowsTotal += stopIdx.size

            // Le righe vanno ordinate per stop_sequence: il feed le ha gia'
            // in ordine, ma un bundle costruito su un'assunzione non
            // verificata e' un bug che si manifesta a Firenze alle 8 del
            // mattino, non in CI.
            val order = (0 until stopIdx.size).sortedBy { seq[it] }

            val keep = areaFilter == null || order.any { stops.area[stopIdx[it]] == areaFilter }
            if (!keep) return

            val n = order.size
            if (n < 2) {
                stats.droppedSingleStop++
                return
            }

            val stopsArr = IntArray(n) { stopIdx[order[it]] }
            val depArr = IntArray(n) { departure[order[it]] }
            val arrArr = IntArray(n) { arrival[order[it]] }

            // La prima partenza e' l'origine dei tempi della corsa; tutto il
            // resto e' uno scostamento u16 da questa.
            val dep0 = depArr[0]
            if (dep0 < 0) {
                stats.droppedNegativeDep0++
                return
            }
            val offsets = IntArray(n) { depArr[it] - dep0 }
            if (offsets.any { it < 0 || it > 65535 }) {
                stats.droppedOffsetOverflow++
                return
            }
            stats.maxTripSpanSeconds = maxOf(stats.maxTripSpanSeconds, offsets[n - 1])
            stats.maxTripEndSeconds = maxOf(stats.maxTripEndSeconds, dep0 + offsets[n - 1])

            // Le soste: solo dove arrivo e partenza differiscono davvero.
            val dwell = ArrayList<Int>()
            for (i in 0 until n) {
                val d = depArr[i] - arrArr[i]
                if (arrArr[i] >= 0 && d > 0) {
                    dwell.add(i)
                    dwell.add(minOf(d, 65535))
                }
            }
            val dwellArr = dwell.toIntArray()

            val routeIdx = trips.route[currentTripIdx]
            val dir = trips.direction[currentTripIdx]
            // La chiave del pattern e' linea + verso + sequenza esatta delle
            // fermate: e' la definizione che rende i pattern riusabili come
            // rappresentazione route-oriented per RAPTOR.
            val patternKey = IntKey(intArrayOf(routeIdx, dir, *stopsArr))
            val patternIdx = patternIndex.getOrPut(patternKey) {
                c.patternStops.add(stopsArr)
                c.patternRoute.add(routeIdx)
                c.patternDirection.add(dir)
                c.patternStops.size - 1
            }

            val profileIdx = profileIndex.getOrPut(ProfileKey(offsets, dwellArr)) {
                c.profileOffsets.add(offsets)
                c.profileDwell.add(dwellArr)
                c.profileOffsets.size - 1
            }

            c.tripIndex.add(currentTripIdx)
            c.tripPattern.add(patternIdx)
            c.tripProfile.add(profileIdx)
            c.tripDep0.add(dep0)
            c.usedStops.addAll(stopsArr.toList())
            c.usedServices.add(trips.service[currentTripIdx])
            c.usedRoutes.add(routeIdx)
            stats.stopTimeRowsKept += n
        }

        CsvCursor.open(File(gtfsDir, "stop_times.txt")) { csv ->
            val cTrip = csv.requireColumn("trip_id")
            val cStop = csv.requireColumn("stop_id")
            val cSeq = csv.requireColumn("stop_sequence")
            val cArr = csv.requireColumn("arrival_time")
            val cDep = csv.requireColumn("departure_time")
            var tripBytes = ByteArray(0)

            while (csv.nextRow()) {
                if (!csv.fieldEquals(cTrip, tripBytes)) {
                    flush()
                    seq.clear(); stopIdx.clear(); arrival.clear(); departure.clear()
                    tripBytes = csv.bytes(cTrip)
                    currentTrip = csv.string(cTrip)
                    require(seenTrips.add(currentTrip)) {
                        "stop_times.txt non e' raggruppato per corsa: '$currentTrip' ricompare"
                    }
                    currentTripIdx = trips.idToIndex[currentTrip] ?: -1
                }
                if (currentTripIdx < 0) continue
                val si = stops.idToIndex[csv.string(cStop)] ?: continue
                seq.add(csv.int(cSeq, 0))
                stopIdx.add(si)
                val dep = csv.gtfsTime(cDep)
                val arr = csv.gtfsTime(cArr, dep)
                arrival.add(arr)
                departure.add(if (dep >= 0) dep else arr)
            }
            flush()
        }

        stats.tripsKept = c.tripIndex.size
        stats.patterns = c.patternStops.size
        stats.profiles = c.profileOffsets.size
        stats.patternStopEntries = c.patternStops.sumOf { it.size }
        stats.profileValues = c.profileOffsets.sumOf { it.size }
        stats.dwellEntries = c.profileDwell.sumOf { (it.size / 2).toLong() }
        stats.stopsKept = c.usedStops.size
        stats.routesKept = c.usedRoutes.size
        stats.servicesKept = c.usedServices.size
        return c
    }

    // ---------------------------------------------------------------- hashes

    /**
     * Le collisioni di hash sugli id reali fermano il build.
     *
     * Il lettore risolve gli id per solo hash - le stringhe non sono piu' nel
     * bundle - quindi una collisione aggancerebbe il veicolo alla corsa
     * sbagliata o il preferito alla fermata sbagliata. Misurato: zero
     * collisioni su 213.583 trip_id; la probabilita' di comparsa e' ~10^-11
     * l'anno, ma se compare il gate notturno deve dirlo, non tirare avanti.
     */
    private fun hashAllUnique(kind: String, ids: List<String>): LongArray {
        val hashes = LongArray(ids.size) { Ftb.hash64(ids[it]) }
        val seen = HashMap<Long, Int>(ids.size * 2)
        for (i in hashes.indices) {
            val prev = seen.put(hashes[i], i)
            if (prev != null) {
                error("collisione di hash fra $kind '${ids[prev]}' e '${ids[i]}': build fermato")
            }
        }
        return hashes
    }

    // ---------------------------------------------------------------- writing

    // -------------------------------------------------------------- polilinee

    class Polylines(
        /** Per pattern: coordinate della geometria, gia' semplificate. */
        val lat: List<DoubleArray>,
        val lon: List<DoubleArray>,
        /** Per pattern: per ogni fermata, l'indice del vertice piu' vicino. */
        val stopVertex: List<IntArray>,
    )

    /**
     * La geometria di ogni pattern per l'anteprima itinerari (sezione
     * POLYLINES, v4). La shape rappresentativa e' quella della maggioranza
     * delle corse del pattern (pareggio: la piu' piccola per id, per il
     * determinismo); un pattern senza shape — o con una shape che passa a
     * piu' di 500 m da una sua fermata — ricade sulla spezzata delle fermate.
     */
    private fun buildPolylines(stops: Stops, trips: Trips, c: Collected): Polylines {
        val patternCount = c.patternStops.size

        // La shape scelta per ciascun pattern.
        val counts = HashMap<Long, Int>() // (pattern shl 32 | shapeIdx interno)
        val shapeIds = ArrayList<String>()
        val shapeIdToIdx = HashMap<String, Int>()
        for (t in c.tripIndex.indices) {
            val shape = trips.shapeId[c.tripIndex[t]]
            if (shape.isEmpty()) continue
            val si = shapeIdToIdx.getOrPut(shape) { shapeIds.add(shape); shapeIds.size - 1 }
            val key = (c.tripPattern[t].toLong() shl 32) or si.toLong()
            counts[key] = (counts[key] ?: 0) + 1
        }
        val chosen = arrayOfNulls<String>(patternCount)
        val best = HashMap<Int, Pair<Int, String>>() // pattern -> (conteggio, shapeId)
        for ((key, n) in counts) {
            val p = (key ushr 32).toInt()
            val id = shapeIds[(key and 0xffffffffL).toInt()]
            val cur = best[p]
            if (cur == null || n > cur.first || (n == cur.first && id < cur.second)) {
                best[p] = n to id
            }
        }
        for ((p, v) in best) chosen[p] = v.second
        val wanted = best.values.mapTo(HashSet()) { it.second }

        // Le shape volute, ordinate, pulite e semplificate.
        //
        // Se il passo di map matching ha lasciato il suo sidecar si legge
        // quello: da quando i bus vivi CORRONO su questa geometria, una
        // traccia GPS non basta piu' — taglia gli isolati e attraversa i
        // palazzi. Con la strada vera si puo' anche stringere la tolleranza,
        // perche' non c'e' piu' rumore da mascherare; sulla traccia grezza
        // resta larga, che stringerla vorrebbe dire incidere il rumore.
        val shapeLat = HashMap<String, DoubleArray>(wanted.size * 2)
        val shapeLon = HashMap<String, DoubleArray>(wanted.size * 2)
        val matchedFile = File(gtfsDir, "shapes-matched.txt")
        val useMatched = matchedFile.isFile && matchedFile.length() > 0
        val startTolerance =
            if (useMatched) POLYLINE_TOLERANCE_MATCHED_M else POLYLINE_TOLERANCE_M
        if (useMatched) println("  polilinee: geometria aderente alla strada (${matchedFile.name})")
        val shapesFile = if (useMatched) matchedFile else File(gtfsDir, "shapes.txt")
        if (shapesFile.exists() && wanted.isNotEmpty()) {
            CsvCursor.open(shapesFile) { csv ->
                val cShape = csv.requireColumn("shape_id")
                val cLat = csv.requireColumn("shape_pt_lat")
                val cLon = csv.requireColumn("shape_pt_lon")
                val cSeq = csv.requireColumn("shape_pt_sequence")
                var shapeBytes = ByteArray(0)
                var shapeId = ""
                val seq = ArrayList<Int>()
                val lats = ArrayList<Double>()
                val lons = ArrayList<Double>()

                fun flush() {
                    if (shapeId !in wanted || lats.size < 2) return
                    val order = (0 until lats.size).sortedBy { seq[it] }
                    val la = ArrayList<Double>(order.size)
                    val lo = ArrayList<Double>(order.size)
                    for (i in order) {
                        if (la.isEmpty() ||
                            metersApart(la.last(), lo.last(), lats[i], lons[i]) >= 1.0
                        ) {
                            la.add(lats[i])
                            lo.add(lons[i])
                        }
                    }
                    if (la.size < 2) return
                    var laArr = la.toDoubleArray()
                    var loArr = lo.toDoubleArray()
                    var tolerance = startTolerance
                    while (true) {
                        val idx = simplify(laArr, loArr, tolerance)
                        if (idx.size <= 65535) {
                            shapeLat[shapeId] = DoubleArray(idx.size) { laArr[idx[it]] }
                            shapeLon[shapeId] = DoubleArray(idx.size) { loArr[idx[it]] }
                            return
                        }
                        tolerance *= 2 // u16 nel formato: si semplifica finche' ci sta
                    }
                }

                while (csv.nextRow()) {
                    if (!csv.fieldEquals(cShape, shapeBytes)) {
                        flush()
                        seq.clear(); lats.clear(); lons.clear()
                        shapeBytes = csv.bytes(cShape)
                        shapeId = csv.string(cShape)
                    }
                    val lat = csv.double(cLat)
                    val lon = csv.double(cLon)
                    if (lat.isNaN() || lon.isNaN()) continue
                    seq.add(csv.int(cSeq, seq.size))
                    lats.add(lat)
                    lons.add(lon)
                }
                flush()
            }
        }

        val outLat = ArrayList<DoubleArray>(patternCount)
        val outLon = ArrayList<DoubleArray>(patternCount)
        val outVertex = ArrayList<IntArray>(patternCount)
        for (p in 0 until patternCount) {
            val patStops = c.patternStops[p]
            val sLat = DoubleArray(patStops.size) { stops.lat[patStops[it]] / Ftb.COORD_SCALE }
            val sLon = DoubleArray(patStops.size) { stops.lon[patStops[it]] / Ftb.COORD_SCALE }

            val id = chosen[p]
            val la = id?.let { shapeLat[it] }
            val lo = id?.let { shapeLon[it] }
            var vertex: IntArray? = null
            if (la != null && lo != null) {
                // Aggancio monotono fermata -> vertice piu' vicino: la
                // fermata successiva non puo' agganciarsi PRIMA della
                // precedente, o il ritaglio della tappa andrebbe all'indietro.
                val v = IntArray(patStops.size)
                var from = 0
                var ok = true
                for (k in patStops.indices) {
                    var bestI = -1
                    var bestD = Double.MAX_VALUE
                    for (i in from until la.size) {
                        val d = metersApart(sLat[k], sLon[k], la[i], lo[i])
                        if (d < bestD) {
                            bestD = d
                            bestI = i
                        }
                    }
                    if (bestI < 0 || bestD > 500.0) {
                        ok = false
                        break
                    }
                    v[k] = bestI
                    from = bestI
                }
                if (ok) vertex = v
            }

            if (vertex != null && la != null && lo != null) {
                stats.patternsWithShape++
                outLat.add(la)
                outLon.add(lo)
                outVertex.add(vertex)
            } else {
                stats.patternPolyFallback++
                outLat.add(sLat)
                outLon.add(sLon)
                outVertex.add(IntArray(patStops.size) { it })
            }
        }
        return Polylines(outLat, outLon, outVertex)
    }

    private fun writeBundle(
        out: File,
        feed: Feed,
        stops: Stops,
        routes: Routes,
        services: Services,
        trips: Trips,
        c: Collected,
        polylines: Polylines,
    ) {
        val strings = StringTable()
        val writer = FtbWriter()

        // --- STOPS, riordinate lungo la curva di Hilbert -------------------
        val kept = c.usedStops.toIntArray()
        // Ordine deterministico prima dell'ordinamento spaziale: due build
        // devono produrre lo stesso file, e l'iterazione di un HashSet no.
        kept.sort()
        val minLat = kept.minOf { stops.lat[it] }
        val minLon = kept.minOf { stops.lon[it] }
        val maxLat = kept.maxOf { stops.lat[it] }
        val maxLon = kept.maxOf { stops.lon[it] }
        val spanLat = maxOf(1, maxLat - minLat)
        val spanLon = maxOf(1, maxLon - minLon)
        val hilbert = LongArray(kept.size) { i ->
            val s = kept[i]
            val x = (((stops.lon[s] - minLon).toLong() * 65535) / spanLon).toInt()
            val y = (((stops.lat[s] - minLat).toLong() * 65535) / spanLat).toInt()
            Ftb.hilbertD(x, y)
        }
        val order = (kept.indices).sortedWith(compareBy({ hilbert[it] }, { kept[it] }))
        val newIndexOf = HashMap<Int, Int>(kept.size * 2)
        order.forEachIndexed { newIdx, oldPos -> newIndexOf[kept[oldPos]] = newIdx }

        val keptStopIds = order.map { stops.ids[kept[it]] }
        val stopHashes = hashAllUnique("stop_id", keptStopIds)

        val stopsBuf = ByteBuf(kept.size * Ftb.STOP_RECORD + 8)
        stopsBuf.i32(kept.size)
        stopsBuf.i32(0)
        for ((newIdx, oldPos) in order.withIndex()) {
            val s = kept[oldPos]
            stopsBuf.i32(stops.lat[s])
            stopsBuf.i32(stops.lon[s])
            stopsBuf.i32(strings.intern(stops.name[s]))
            stopsBuf.i32(strings.intern(stops.code[s]))
            // Il parent puo' essere una fermata non selezionata: in quel caso
            // -1, mai un indice che punta fuori.
            val parentNew = stops.idToIndex[stops.parent[s]]?.let { newIndexOf[it] } ?: -1
            stopsBuf.i32(parentNew)
            stopsBuf.i64(stopHashes[newIdx])
        }

        // --- STOP_ID_INDEX: hash ordinati -> indice odierno ----------------
        val stopHashOrder = stopHashes.indices.sortedBy { stopHashes[it] }
        val stopIdIndexBuf = ByteBuf(kept.size * 12 + 8)
        stopIdIndexBuf.i32(kept.size)
        stopIdIndexBuf.i32(0)
        for (i in stopHashOrder) stopIdIndexBuf.i64(stopHashes[i])
        for (i in stopHashOrder) stopIdIndexBuf.i32(i)

        // --- STOP_GRID: celle da 0,01 gradi, CSR ---------------------------
        val cellOf = LongArray(kept.size)
        for (newIdx in kept.indices) {
            val s = kept[order[newIdx]]
            val latCell = Math.floorDiv(stops.lat[s], (Ftb.GRID_DEGREES * Ftb.COORD_SCALE).toInt())
            val lonCell = Math.floorDiv(stops.lon[s], (Ftb.GRID_DEGREES * Ftb.COORD_SCALE).toInt())
            cellOf[newIdx] = (latCell.toLong() shl 32) or (lonCell.toLong() and 0xffffffffL)
        }
        val byCell = kept.indices.sortedWith(compareBy({ cellOf[it] }, { it }))
        val gridBuf = ByteBuf()
        val cellKeys = ArrayList<Long>()
        val cellStart = ArrayList<Int>()
        var prev = Long.MIN_VALUE
        byCell.forEachIndexed { pos, newIdx ->
            if (cellOf[newIdx] != prev) {
                cellKeys.add(cellOf[newIdx])
                cellStart.add(pos)
                prev = cellOf[newIdx]
            }
        }
        gridBuf.i32(cellKeys.size)
        gridBuf.i32(byCell.size)
        for (k in cellKeys) gridBuf.i64(k)
        for (o in cellStart) gridBuf.i32(o)
        gridBuf.i32(byCell.size) // sentinella: fine dell'ultima cella
        for (i in byCell) gridBuf.i32(i)

        // --- TRANSFERS: trasferimenti a piedi fra fermate vicine -----------
        val transfersBuf = buildTransfers(kept, order, stops)

        // --- ROUTES --------------------------------------------------------
        val routeRemap = HashMap<Int, Int>()
        val keptRoutes = c.usedRoutes.toIntArray().also { it.sort() }
        keptRoutes.forEachIndexed { newIdx, r -> routeRemap[r] = newIdx }
        val keptRouteIds = keptRoutes.map { routes.ids[it] }
        val routeHashes = hashAllUnique("route_id", keptRouteIds)

        // Il colore di visualizzazione: colorazione del grafo di
        // sovrapposizione, la stessa che l'overlay scrive nelle tile.
        val routesAtStopForColor = Array(kept.size) { HashSet<Int>() }
        for (p in c.patternStops.indices) {
            val newRoute = routeRemap.getValue(c.patternRoute[p])
            for (s in c.patternStops[p]) {
                routesAtStopForColor[newIndexOf.getValue(s)].add(newRoute)
            }
        }
        val paletteIdx = RouteColoring.assign(
            keptRouteIds,
            routesAtStopForColor.asIterable(),
            RouteColoring.previousFromEnv(),
        )

        val routesBuf = ByteBuf(keptRoutes.size * Ftb.ROUTE_RECORD + 8)
        routesBuf.i32(keptRoutes.size)
        routesBuf.i32(0)
        keptRoutes.forEachIndexed { newIdx, r ->
            routesBuf.i32(strings.intern(routes.shortName[r]))
            routesBuf.i32(strings.intern(routes.longName[r]))
            routesBuf.i32(strings.intern(routes.agency[r]))
            routesBuf.i32(routes.type[r])
            routesBuf.i32(routes.color[r])
            routesBuf.i32(RouteColoring.PALETTE[paletteIdx[newIdx]])
            routesBuf.i64(routeHashes[newIdx])
        }

        // --- SERVICES ------------------------------------------------------
        val serviceRemap = HashMap<Int, Int>()
        val keptServices = c.usedServices.toIntArray().also { it.sort() }
        val bitmapBytes = (feed.dayCount + 7) / 8
        val servicesBuf = ByteBuf(keptServices.size * bitmapBytes + 12)
        servicesBuf.i32(keptServices.size)
        servicesBuf.i32(feed.dayCount)
        servicesBuf.i32(bitmapBytes)
        keptServices.forEachIndexed { newIdx, s ->
            serviceRemap[s] = newIdx
            servicesBuf.bytes(services.bitmaps[s])
        }

        // --- corse ordinate per (pattern, partenza) ------------------------
        // E' l'ordine che RAPTOR richiede: le corse di un pattern contigue e
        // crescenti nel tempo, cosi' che "la prima corsa utile" sia una
        // ricerca binaria dentro un intervallo.
        val tripOrder = c.tripIndex.indices.sortedWith(
            compareBy({ c.tripPattern[it] }, { c.tripDep0[it] }, { trips.ids[c.tripIndex[it]] })
        )
        val patternFirstTrip = IntArray(c.patternStops.size) { -1 }
        val patternTripCount = IntArray(c.patternStops.size)
        tripOrder.forEachIndexed { pos, t ->
            val p = c.tripPattern[t]
            if (patternFirstTrip[p] < 0) patternFirstTrip[p] = pos
            patternTripCount[p]++
        }

        // --- PATTERNS + PATTERN_STOPS --------------------------------------
        val patternStopsBuf = ByteBuf(stats.patternStopEntries * 4 + 8)
        patternStopsBuf.i32(stats.patternStopEntries)
        patternStopsBuf.i32(0)
        val patternFirstStop = IntArray(c.patternStops.size)
        var cursor = 0
        for (p in c.patternStops.indices) {
            patternFirstStop[p] = cursor
            for (s in c.patternStops[p]) {
                patternStopsBuf.i32(newIndexOf.getValue(s))
                cursor++
            }
        }
        val patternsBuf = ByteBuf(c.patternStops.size * Ftb.PATTERN_RECORD + 8)
        patternsBuf.i32(c.patternStops.size)
        patternsBuf.i32(0)
        for (p in c.patternStops.indices) {
            patternsBuf.i32(routeRemap.getValue(c.patternRoute[p]))
            patternsBuf.i32(patternFirstStop[p])
            patternsBuf.u16(c.patternStops[p].size)
            patternsBuf.u8(c.patternDirection[p])
            patternsBuf.u8(0)
            patternsBuf.i32(patternFirstTrip[p])
            patternsBuf.i32(patternTripCount[p])
        }

        // --- PROFILES + DWELL ----------------------------------------------
        val profilesBuf = ByteBuf(stats.profileValues * 2 + c.profileOffsets.size * 4 + 8)
        profilesBuf.i32(c.profileOffsets.size)
        profilesBuf.i32(stats.profileValues)
        var off = 0
        for (p in c.profileOffsets) {
            profilesBuf.i32(off)
            off += p.size
        }
        profilesBuf.i32(off)
        for (p in c.profileOffsets) for (v in p) profilesBuf.u16(v)

        val dwellBuf = ByteBuf()
        dwellBuf.i32(c.profileDwell.size)
        dwellBuf.i32(stats.dwellEntries.toInt())
        var dOff = 0
        for (d in c.profileDwell) {
            dwellBuf.i32(dOff)
            dOff += d.size / 2
        }
        dwellBuf.i32(dOff)
        for (d in c.profileDwell) {
            var i = 0
            while (i < d.size) {
                dwellBuf.u16(d[i])
                dwellBuf.u16(d[i + 1])
                i += 2
            }
        }

        // --- TRIPS (16 B: il trip_id in chiaro non esiste piu') -------------
        val tripsBuf = ByteBuf(tripOrder.size * Ftb.TRIP_RECORD + 8)
        tripsBuf.i32(tripOrder.size)
        tripsBuf.i32(0)
        for (t in tripOrder) {
            val gt = c.tripIndex[t]
            tripsBuf.i32(c.tripPattern[t])
            tripsBuf.u16(serviceRemap.getValue(trips.service[gt]))
            tripsBuf.u16(0)
            tripsBuf.i32(c.tripDep0[t])
            tripsBuf.i32(c.tripProfile[t])
        }

        // --- TRIP_ID_INDEX: l'aggancio al realtime --------------------------
        // Il `trip_id` piu' il giorno di servizio e' l'unica chiave condivisa
        // fra bundle, RAPTOR e feed realtime. Qui diventa un hash a 64 bit
        // ordinato: la ricerca e' binaria e non tocca la tabella stringhe.
        val tripHashes = hashAllUnique("trip_id", tripOrder.map { trips.ids[c.tripIndex[it]] })
        val hashOrder = tripHashes.indices.sortedBy { tripHashes[it] }
        val indexBuf = ByteBuf(tripOrder.size * 12 + 8)
        indexBuf.i32(tripOrder.size)
        indexBuf.i32(0)
        for (i in hashOrder) indexBuf.i64(tripHashes[i])
        for (i in hashOrder) indexBuf.i32(i)

        // --- STOP_PATTERNS: CSR fermata -> pattern che la servono -----------
        //
        // Un pattern per fermata, anche quando ci passa due volte.
        //
        // Una linea ad anello tocca la stessa fermata all'andata e al
        // ritorno, e questo indice ne scriveva una voce per passaggio. Ma chi
        // legge le partenze scandisce da se' tutte le posizioni in cui la
        // fermata compare nel pattern: una voce in piu' significa OGNI
        // partenza contata due volte. Il cancello notturno del 16/09 l'ha
        // visto al RISTORANTE LA BIANCA — la stessa corsa due volte di fila
        // alle 12:00, e la quinta partenza vera fuori dalla lista — e da
        // allora il lettore sa difendersi, ma un bundle che non ha il
        // doppione lo aggiusta anche per le versioni gia' installate.
        // Le fermate distinte di ogni pattern, nell'ordine in cui compaiono.
        val fermateDelPattern = c.patternStops.map { stops ->
            val visti = LinkedHashSet<Int>(stops.size * 2)
            for (s in stops) visti.add(newIndexOf.getValue(s))
            visti
        }
        val degree = IntArray(kept.size)
        for (p in fermateDelPattern.indices) {
            for (ns in fermateDelPattern[p]) degree[ns]++
        }
        val spStart = IntArray(kept.size + 1)
        for (i in kept.indices) spStart[i + 1] = spStart[i] + degree[i]
        val fill = spStart.copyOf()
        val spValues = IntArray(spStart[kept.size])
        for (p in fermateDelPattern.indices) {
            for (ns in fermateDelPattern[p]) spValues[fill[ns]++] = p
        }
        val stopPatternsBuf = ByteBuf(spValues.size * 4 + kept.size * 4 + 8)
        stopPatternsBuf.i32(kept.size)
        stopPatternsBuf.i32(spValues.size)
        for (v in spStart) stopPatternsBuf.i32(v)
        for (v in spValues) stopPatternsBuf.i32(v)

        // --- POLYLINES (v4): la geometria per pattern ----------------------
        // Delta zigzag sui milionesimi di grado: un vertice tipico costa
        // 3-4 byte invece di 8. Il layout e' documentato in Ftb.S_POLYLINES.
        val totalPatternStops = c.patternStops.sumOf { it.size }
        val polyBlobs = ArrayList<ByteBuf>(polylines.lat.size)
        for (p in polylines.lat.indices) {
            val la = polylines.lat[p]
            val lo = polylines.lon[p]
            val b = ByteBuf(la.size * 6 + 8)
            var prevLat = 0
            var prevLon = 0
            for (i in la.indices) {
                val ilat = Math.round(la[i] * Ftb.COORD_SCALE).toInt()
                val ilon = Math.round(lo[i] * Ftb.COORD_SCALE).toInt()
                b.varintZigzag(ilat - prevLat)
                b.varintZigzag(ilon - prevLon)
                prevLat = ilat
                prevLon = ilon
            }
            polyBlobs.add(b)
        }
        val polyBuf = ByteBuf(1 shl 20)
        polyBuf.i32(polylines.lat.size)
        polyBuf.i32(totalPatternStops)
        var polyOff = 0
        for (b in polyBlobs) {
            polyBuf.i32(polyOff)
            polyOff += b.size
        }
        polyBuf.i32(polyOff)
        for (v in polylines.stopVertex) for (x in v) polyBuf.u16(x)
        polyBuf.padTo(4)
        for (b in polyBlobs) polyBuf.bytes(b.array.copyOf(b.size))

        // --- STRINGS va per ultima: la riempiono tutte le altre ------------
        val stringsBuf = strings.build()

        writer.section(Ftb.S_POLYLINES, polyBuf)
        writer.section(Ftb.S_STRINGS, stringsBuf)
        writer.section(Ftb.S_STOPS, stopsBuf)
        writer.section(Ftb.S_STOP_GRID, gridBuf)
        writer.section(Ftb.S_ROUTES, routesBuf)
        writer.section(Ftb.S_PATTERNS, patternsBuf)
        writer.section(Ftb.S_PATTERN_STOPS, patternStopsBuf)
        writer.section(Ftb.S_TRIPS, tripsBuf)
        writer.section(Ftb.S_PROFILES, profilesBuf)
        writer.section(Ftb.S_DWELL, dwellBuf)
        writer.section(Ftb.S_TRIP_ID_INDEX, indexBuf)
        writer.section(Ftb.S_STOP_PATTERNS, stopPatternsBuf)
        writer.section(Ftb.S_SERVICES, servicesBuf)
        writer.section(Ftb.S_TRANSFERS, transfersBuf)
        writer.section(Ftb.S_STOP_ID_INDEX, stopIdIndexBuf)

        for (id in Ftb.SECTION_NAMES.keys.sorted()) {
            val size = writer.sizeOf(id)
            if (size > 0) stats.sectionBytes[Ftb.SECTION_NAMES.getValue(id)] = size
        }

        writer.write(out, feed.start, feed.end, feed.dayCount, stats.maxTripEndSeconds)
    }

    // -------------------------------------------------------------- transfers

    /**
     * I trasferimenti a piedi: per ogni fermata, le vicine entro
     * [WALK_RADIUS_M] con il tempo di camminata in linea d'aria per
     * [WALK_FACTOR] a [WALK_SPEED_MS].
     *
     * Il grado uscente e' limitato a [MAX_DEGREE] tenendo le piu' vicine: in
     * centro a Firenze 200 fermate si vedono l'una con l'altra e senza tetto
     * il CSR esploderebbe. Dopo il taglio la simmetria viene ripristinata
     * (se a vede b, b vede a), quindi il grado effettivo puo' superare di
     * poco il tetto: e' voluto, un arco a senso unico produrrebbe itinerari
     * diversi fra "parto alle" e "arrivo entro".
     *
     * La garanzia minima, verificata dal gate CI: ogni fermata che ha almeno
     * una vicina entro il raggio conserva almeno la piu' vicina.
     *
     * Non ancora qui, e annotato nel piano: la chiusura transitiva fra
     * stazioni e le polilinee-barriera da OSM (Arno, ferrovia, A1) arrivano
     * con RAPTOR, in Fase 5.
     */
    private fun buildTransfers(kept: IntArray, order: List<Int>, stops: Stops): ByteBuf {
        val n = kept.size
        val lat = DoubleArray(n)
        val lon = DoubleArray(n)
        for (newIdx in 0 until n) {
            val s = kept[order[newIdx]]
            lat[newIdx] = stops.lat[s] / Ftb.COORD_SCALE
            lon[newIdx] = stops.lon[s] / Ftb.COORD_SCALE
        }

        // Griglia temporanea per il vicinato: le fermate sono gia' ordinate
        // per Hilbert, ma la query per raggio vuole celle. Celle da 0,01
        // gradi: 400 m stanno sempre dentro le adiacenti.
        fun cellOf(v: Double): Long = Math.floor(v / Ftb.GRID_DEGREES).toLong()
        fun key(la: Long, lo: Long): Long = (la shl 32) or (lo and 0xffffffffL)
        val grid = HashMap<Long, ArrayList<Int>>()
        for (i in 0 until n) {
            grid.getOrPut(key(cellOf(lat[i]), cellOf(lon[i]))) { ArrayList() }.add(i)
        }

        val neighbors = Array(n) { i ->
            val found = ArrayList<Pair<Int, Double>>()
            for (dLat in -1L..1L) {
                for (dLon in -1L..1L) {
                    grid[key(cellOf(lat[i]) + dLat, cellOf(lon[i]) + dLon)]?.forEach { j ->
                        if (j == i) return@forEach
                        val d = haversine(lat[i], lon[i], lat[j], lon[j])
                        if (d <= WALK_RADIUS_M) found.add(j to d)
                    }
                }
            }
            found.sortWith(compareBy({ it.second }, { it.first }))
            if (found.size > MAX_DEGREE) {
                stats.transferCapped++
                found.subList(MAX_DEGREE, found.size).clear()
            }
            found
        }

        // Simmetrizzazione: l'unione dei due versi.
        val edges = Array(n) { HashMap<Int, Int>() } // target -> secondi
        for (i in 0 until n) {
            for ((j, d) in neighbors[i]) {
                val seconds = maxOf(MIN_TRANSFER_S, Math.ceil(d * WALK_FACTOR / WALK_SPEED_MS).toInt())
                edges[i][j] = seconds
                edges[j][i] = seconds
            }
        }

        var total = 0
        for (i in 0 until n) total += edges[i].size
        stats.transferEdges = total

        val buf = ByteBuf(total * Ftb.TRANSFER_RECORD + (n + 1) * 4 + 8)
        buf.i32(n)
        buf.i32(total)
        var acc = 0
        val sortedTargets = Array(n) { i -> edges[i].keys.sorted() }
        for (i in 0 until n) {
            buf.i32(acc)
            acc += edges[i].size
        }
        buf.i32(acc)
        for (i in 0 until n) {
            for (j in sortedTargets[i]) {
                buf.i32(j)
                buf.u16(minOf(edges[i].getValue(j), 65535))
                buf.u16(0)
            }
        }
        return buf
    }

    companion object {
        /**
         * DP sulla traccia GPS grezza: 20 m mascherano il rumore del
         * registratore, e a un'anteprima disegnata sopra la mappa bastano.
         */
        const val POLYLINE_TOLERANCE_M = 20.0

        /**
         * DP sulla geometria aderente alla strada. Piu' fine, perche' qui
         * sopra ci corrono i bus vivi e le curve sono curve vere e non
         * rumore; ma non fine come i 3 m dell'overlay, che triplicherebbero
         * la sezione senza che nessuno veda la differenza su un marker da
         * ventisei punti.
         */
        const val POLYLINE_TOLERANCE_MATCHED_M = 8.0

        const val WALK_RADIUS_M = 400.0
        const val WALK_FACTOR = 1.35
        const val WALK_SPEED_MS = 1.1
        const val MIN_TRANSFER_S = 60
        const val MAX_DEGREE = 16

        fun haversine(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
                Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
                Math.sin(dLon / 2) * Math.sin(dLon / 2)
            return 2 * 6_371_000.0 * Math.asin(Math.min(1.0, Math.sqrt(a)))
        }
    }
}
