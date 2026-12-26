package dev.antigravity.fluidtransit.routing

/**
 * Le parole che cambiano col numero.
 *
 * "1 fermate rimaste" e "1 cambi" non sono errori gravi, ma sono la prima
 * cosa che si nota e dicono che nessuno ha guardato. Nell'app ce n'erano una
 * mezza dozzina, ognuna scritta a mano dove serviva, e tre su sei sbagliate:
 * il singolare si ricorda quando ci si pensa, e a un certo punto non ci si
 * pensa piu'.
 *
 * Una riga sola, quindi, e il singolare non si dimentica piu'.
 */
object Words {

    /**
     * Il nome di un mese, minuscolo come si scrive dentro una frase.
     *
     * Si chiedeva alla piattaforma (`Month.getDisplayName`), e la piattaforma
     * non e' una sola: sulla JVM dei test "settembre", su un Galaxy S25
     * "Settembre" — Stato dei dati diceva "Validi dal 30 Settembre al 20
     * Ottobre", e nessun test poteva vederlo. Dodici parole scritte qui non
     * cambiano da un telefono all'altro.
     */
    fun month(m: java.time.Month): String = MESI[m.value - 1]

    /** Il nome di un giorno della settimana: stessa ragione di [month]. */
    fun weekday(d: java.time.DayOfWeek): String = GIORNI[d.value - 1]

    private val MESI = listOf(
        "gennaio", "febbraio", "marzo", "aprile", "maggio", "giugno",
        "luglio", "agosto", "settembre", "ottobre", "novembre", "dicembre",
    )
    private val GIORNI = listOf(
        "lunedì", "martedì", "mercoledì", "giovedì", "venerdì", "sabato", "domenica",
    )

    /** `count(1, "fermata", "fermate")` -> "1 fermata"; con 3 -> "3 fermate". */
    fun count(n: Int, one: String, many: String): String =
        if (n == 1) "$n $one" else "$n $many"

    /** La stessa linea puo' passare dalla fermata con piu' percorsi. */
    fun linesAtStop(names: List<String>): String? {
        val lines = names.filter { it.isNotBlank() }.distinct()
        return when (lines.size) {
            0 -> null
            1 -> "Linea ${lines.single()}"
            else -> "Linee ${lines.dropLast(1).joinToString(", ")} e ${lines.last()}"
        }
    }

    /**
     * Una distanza come la direbbe una persona: "350 m", "2,4 km".
     *
     * Sotto il chilometro i metri, che a piedi sono la grana giusta; sopra i
     * chilometri con un decimale, perche' "2437 m" e' un numero da
     * convertire. La virgola e non il punto: si legge in italiano.
     */
    fun distance(meters: Double): String {
        if (meters < 0) return ""
        // Arrotondati alla decina: la distanza e' in linea d'aria, e "a 296
        // m" promette una precisione che quel numero non ha — la strada vera
        // e' sempre piu' lunga, e di quanto non lo sappiamo. Sotto i dieci
        // metri si dice dieci: "a 0 m" non aiuta nessuno.
        if (meters < 1000) return "${(Math.round(meters / 10.0) * 10).coerceAtLeast(10)} m"
        // Il decimale vale finche' aggiunge qualcosa: "2,3 km" dice qualcosa
        // piu' di "2 km", "23,4 km" no — e "9836,2 km", che e' quello che si
        // leggeva aprendo l'app fuori regione, ha cinque cifre significative
        // su una misura in linea d'aria.
        if (meters < 10_000) return "%.1f km".format(meters / 1000).replace('.', ',')
        return "${Math.round(meters / 1000)} km"
    }

    /**
     * La distanza, oppure niente quando e' talmente grande da non dire piu'
     * niente.
     *
     * Serve dove la distanza e' un contesto — "quale delle sei fermate con
     * questo nome?" — e non un dato: a novemila chilometri non aiuta a
     * scegliere, occupa una riga e fa sembrare che l'app non sappia dove si
     * trova. Succede davvero: il riferimento e' il centro della mappa quando
     * la posizione e' spenta, e basta aver lasciato la mappa dall'altra parte
     * del mondo.
     */
    fun distanceNear(meters: Double, maxMeters: Double = 100_000.0): String? =
        if (meters < 0 || meters > maxMeters) null else distance(meters)

    /**
     * L'eta' di un dato: "18s", "6 min", "1 h 12 min".
     *
     * Sotto il minuto i secondi, perche' e' li' che la differenza conta —
     * "18s" vuol dire adesso, "50s" vuol dire quasi adesso. Sopra, i minuti:
     * la scheda di un bus scriveva "aggiornata 342s fa", e trecentoquarantadue
     * secondi sono un numero che si deve dividere prima di capirlo.
     */
    fun age(seconds: Int): String =
        if (seconds < 60) "${seconds.coerceAtLeast(0)}s" else Times.durationLabel(seconds)

    /**
     * La stessa eta', quando chi la porta la tiene in un `Long`.
     *
     * Le eta' dei feed si calcolano in millisecondi e viaggiano in `Long`:
     * senza questa riga ogni chiamante scriveva `.toInt()` per conto suo, e
     * un feed con la marca temporale a zero — che capita, ed e' un'eta' di
     * cinquantasei anni — diventava un numero negativo. Qui si tosa prima.
     */
    fun age(seconds: Long): String =
        age(seconds.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt())

    /**
     * Oltre questa eta' il rilevamento di un bus non e' piu' "live": la mappa
     * il mezzo lo toglie, e la sua scheda non deve dire il contrario.
     *
     * Il tetto vero dell'origine e' ~120 s: tre minuti separano "normale" da
     * "il proxy dormiva". E' lo stesso numero con cui la mappa smette di
     * disegnare i mezzi.
     */
    const val POSITION_STALE_SECONDS = 180

    /**
     * La riga sotto il titolo della scheda di un bus: quanto e' fresca la posizione.
     *
     * [ageSeconds] e' l'eta' di ADESSO del rilevamento: null se il mezzo non e'
     * nello snapshot (non lo vede piu' nessuno), negativa se il feed non dice
     * quando e' stato preso.
     *
     * Con il feed fermo la scheda scriveva "Posizione live - aggiornata 40 s
     * fa" per venti minuti, mentre la mappa i bus li aveva tolti dopo tre.
     * Invecchiare il numero non basta se la parola accanto resta "live": da
     * tre minuti in su si dice "ultima posizione nota", che e' quello che e'.
     */
    fun positionLine(ageSeconds: Int?): String = when {
        ageSeconds == null -> "Posizione non disponibile adesso"
        ageSeconds < 0 -> "Posizione live"
        ageSeconds < POSITION_STALE_SECONDS -> "Posizione live · aggiornata ${age(ageSeconds)} fa"
        else -> "Ultima posizione nota · ${age(ageSeconds)} fa"
    }
}
