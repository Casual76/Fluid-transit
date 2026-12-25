package dev.antigravity.fluidtransit.ui.map

/**
 * Le sorgenti della mappa e le due modalita' decise: Stradale e Ibrida.
 *
 * Tutto cio' che riguarda "da dove vengono le tile" sta qui, perche' la
 * basemap e' infrastruttura di qualcun altro (OpenFreeMap, a donazioni,
 * senza garanzie): il giorno in cui andasse cambiata dev'essere una modifica
 * in questo file, non una caccia al tesoro nella UI.
 *
 * Discende dal banco di prova di Fase 1; le modalita' Satellite pura, Minima
 * e Scura non esistono piu' come scelte — il tema scuro e' una conseguenza
 * del tema di sistema, non una modalita' di mappa.
 */
object MapCatalog {

    enum class MapMode { STREETS, HYBRID }

    private const val OFM_STYLES = "https://tiles.openfreemap.org/styles"
    const val OFM_TILEJSON = "https://tiles.openfreemap.org/planet"
    const val OFM_GLYPHS = "https://tiles.openfreemap.org/fonts/{fontstack}/{range}.pbf"

    /**
     * Ortofoto della Regione Toscana, WMS GEOscopio. `rt_ofc.10k13` (volo
     * 2013, 1:10.000): l'unica annata a copertura totale — le 20 cm del
     * 2015-2017 sono parziali e su Firenze danno riquadri vuoti.
     */
    private const val RT_ORTOFOTO_TILES =
        "https://www502.regione.toscana.it/wmsraster/com.rt.wms.RTmap/wms" +
            "?map=wmsofc&SERVICE=WMS&VERSION=1.3.0&REQUEST=GetMap" +
            "&LAYERS=rt_ofc.10k13&STYLES=&CRS=EPSG:3857" +
            "&BBOX={bbox-epsg-3857}&WIDTH=512&HEIGHT=512" +
            "&FORMAT=image/jpeg&TRANSPARENT=false"

    /**
     * L'attribuzione e' dichiarata nella sorgente, non solo scritta in una
     * schermata: cosi' il controllo nativo di MapLibre la mostra sempre, ed
     * e' un obbligo di licenza, non una cortesia. OpenFreeMap chiede questo
     * testo esatto per i client non-GL-JS.
     */
    const val ATTR_OSM = "OpenFreeMap © OpenMapTiles Data from OpenStreetMap"

    /**
     * La foto del 2013 e' di AGEA: la Regione la pubblica, e chiede che si veda
     * "solo in abbinamento ai disclaimer dei rispettivi proprietari del dato"
     * (descrizione del servizio, letta il 25/12/2026). Fino alla 1.4.2 qui
     * c'era scritta solo la Regione.
     */
    const val ATTR_RT = "Ortofoto 2013 © AGEA — Regione Toscana, SIPT"

    /**
     * Lo stile della modalita' corrente. La Stradale segue il tema: `liberty`
     * di giorno, `dark` di notte — la modalita' non cambia, cambia lo stile
     * sotto, com'e' stato deciso.
     */
    fun styleUri(mode: MapMode, darkTheme: Boolean): String? = when (mode) {
        MapMode.STREETS -> if (darkTheme) "$OFM_STYLES/dark" else "$OFM_STYLES/liberty"
        MapMode.HYBRID -> null // composto da noi: styleJson
    }

    fun styleJson(mode: MapMode): String = when (mode) {
        MapMode.HYBRID -> HYBRID_STYLE
        else -> error("la modalita' $mode ha uno stile per URL")
    }

    /**
     * Ortofoto piu' il minimo indispensabile di vettoriale sopra: strade
     * principali e nomi. Su una foto aerea le strade minori si vedono gia';
     * le etichette hanno un alone spesso perche' il fondo e' imprevedibile.
     * Niente edifici 3D qui: sopra una foto sono volumi inventati.
     */
    private val HYBRID_STYLE = """
    {
      "version": 8,
      "name": "Fluid Transit — ibrida",
      "glyphs": "$OFM_GLYPHS",
      "sources": {
        "ortofoto": {
          "type": "raster",
          "tiles": ["$RT_ORTOFOTO_TILES"],
          "tileSize": 512,
          "minzoom": 6,
          "maxzoom": 19,
          "attribution": "$ATTR_RT"
        },
        "openmaptiles": {
          "type": "vector",
          "url": "$OFM_TILEJSON",
          "attribution": "$ATTR_OSM"
        }
      },
      "layers": [
        { "id": "sfondo", "type": "background", "paint": { "background-color": "#101014" } },
        { "id": "ortofoto", "type": "raster", "source": "ortofoto" },
        {
          "id": "strade-bordo",
          "type": "line",
          "source": "openmaptiles",
          "source-layer": "transportation",
          "minzoom": 11,
          "filter": ["in", ["get", "class"], ["literal", ["motorway", "trunk", "primary", "secondary"]]],
          "layout": { "line-cap": "round", "line-join": "round" },
          "paint": {
            "line-color": "#1b1b22",
            "line-opacity": 0.55,
            "line-width": ["interpolate", ["linear"], ["zoom"], 11, 3.0, 16, 10.0]
          }
        },
        {
          "id": "strade",
          "type": "line",
          "source": "openmaptiles",
          "source-layer": "transportation",
          "minzoom": 11,
          "filter": ["in", ["get", "class"], ["literal", ["motorway", "trunk", "primary", "secondary"]]],
          "layout": { "line-cap": "round", "line-join": "round" },
          "paint": {
            "line-color": "#f2ead9",
            "line-opacity": 0.75,
            "line-width": ["interpolate", ["linear"], ["zoom"], 11, 1.2, 16, 5.0]
          }
        },
        {
          "id": "etichette-strade",
          "type": "symbol",
          "source": "openmaptiles",
          "source-layer": "transportation_name",
          "minzoom": 14,
          "layout": {
            "symbol-placement": "line",
            "text-field": ["get", "name"],
            "text-font": ["Noto Sans Regular"],
            "text-size": 11,
            "text-max-angle": 30
          },
          "paint": {
            "text-color": "#ffffff",
            "text-halo-color": "#000000",
            "text-halo-width": 1.6,
            "text-halo-blur": 0.4
          }
        },
        {
          "id": "etichette-luoghi",
          "type": "symbol",
          "source": "openmaptiles",
          "source-layer": "place",
          "layout": {
            "text-field": ["get", "name"],
            "text-font": ["Noto Sans Bold"],
            "text-size": ["interpolate", ["linear"], ["zoom"], 6, 11, 14, 17],
            "text-anchor": "center"
          },
          "paint": {
            "text-color": "#ffffff",
            "text-halo-color": "#000000",
            "text-halo-width": 2.0,
            "text-halo-blur": 0.5
          }
        }
      ]
    }
    """.trimIndent()

    // --- overlay della rete (il PMTiles nostro) ----------------------------

    const val OVERLAY_SOURCE = "ft-rete"

    /** Il velo che abbassa la basemap sotto la nostra rete. */
    const val LAYER_VELO = "ft-velo"

    /**
     * Quanto si abbassa. Misurato a occhio sull'emulatore su Firenze:
     * sotto 0,15 non cambia niente, sopra 0,3 la mappa diventa lattiginosa e
     * le strade non si riconoscono piu' — e le strade servono a capire dove
     * si e'.
     */
    const val VELO_OPACITA = 0.22f
    const val LAYER_LINEE_EXTRA = "ft-linee-extra"
    const val LAYER_LINEE_URBANE = "ft-linee-urbane"
    const val LAYER_LINEA_SEL = "ft-linea-selezionata"
    const val LAYER_FERMATE = "ft-fermate"
    const val LAYER_FERMATE_NOMI = "ft-fermate-nomi"

    /** Le fermate della sola linea selezionata: visibili anche da lontano. */
    const val LAYER_FERMATE_LINEA = "ft-fermate-linea"
    const val LAYER_FERMATE_LINEA_NOMI = "ft-fermate-linea-nomi"

    // --- i bus vivi (Fase 4) -----------------------------------------------

    /** Sorgente GeoJSON aggiornata dal tick di interpolazione. */
    const val BUS_SOURCE = "ft-bus"
    const val LAYER_BUS = "ft-bus-layer"

    /** Deciso: i bus compaiono insieme alle tratte extraurbane. */
    const val BUS_MIN_ZOOM = 10.2f

    // --- luoghi e itinerari (Fase 5) ---------------------------------------

    /** Il segnaposto del luogo scelto dalla ricerca o dal tieni-premuto. */
    const val PLACE_SOURCE = "ft-luogo"
    const val LAYER_PLACE = "ft-luogo-layer"

    /**
     * I posti salvati: Casa, Lavoro, Scuola e gli altri. Visibili a QUALSIASI
     * zoom, per scelta dell'utente — sono i punti fissi con cui ci si
     * orienta sulla regione, non dettagli di quartiere.
     */
    const val SAVED_SOURCE = "ft-posti"
    const val LAYER_SAVED = "ft-posti-layer"

    /** Il percorso del viaggio scelto: corse colorate e camminate a puntini. */
    const val JOURNEY_SOURCE = "ft-viaggio"
    const val LAYER_JOURNEY_CASING = "ft-viaggio-casing"
    const val LAYER_JOURNEY_RIDE = "ft-viaggio-corse"
    const val LAYER_JOURNEY_WALK = "ft-viaggio-piedi"

    // --- la navigazione ----------------------------------------------------

    /**
     * La tratta che si sta viaggiando, tagliata all'ascissa del mezzo.
     *
     * Non passa dalla rete del PMTiles come la modalita' linea: li' una
     * linea e' tutti i suoi pattern insieme, e "da dove salgo a dove
     * scendo" non si puo' dire. Qui e' una polilinea ritagliata, dove
     * andata, ritorno e varianti non esistono per costruzione.
     */
    const val NAV_SOURCE = "ft-nav"
    const val LAYER_NAV_CASING = "ft-nav-casing"

    /** Il pezzo che il bus ha gia' fatto: grigio, dietro. */
    const val LAYER_NAV_FATTO = "ft-nav-fatto"

    /** Il pezzo che resta da fare: il colore della linea. */
    const val LAYER_NAV_RESTA = "ft-nav-resta"

    /** Il pezzo che il bus deve fare per arrivare da me: tratteggiato. */
    const val LAYER_NAV_AVVICINAMENTO = "ft-nav-avvicinamento"

    /**
     * Quanto restano visibili le linee che vanno bene lo stesso.
     *
     * Presenti, non protagoniste: devono bastare a far dire "ah, passa
     * anche quella" senza competere con la tratta che si sta viaggiando.
     */
    const val NAV_UTILI_OPACITA = 0.35f

    /** E i loro mezzi: si vedono, ma non si confondono col mio. */
    const val NAV_BUS_ALTRUI_OPACITA = 0.5f

    /**
     * Gli stadi di zoom decisi: niente sotto, e le tratte extraurbane —
     * lunghe, da guardare da lontano — compaiono prima delle urbane.
     */
    const val LINEE_EXTRA_MIN_ZOOM = 10.2f
    const val LINEE_URBANE_MIN_ZOOM = 12.2f
    const val FERMATE_MIN_ZOOM = 13.8f
    const val NOMI_MIN_ZOOM = 16.2f

    /** L'inclinazione fissa della navigazione/bussola. Non e' una preferenza. */
    const val NAV_TILT = 55.0
    const val NAV_ZOOM = 16.5

    /**
     * Lo zoom di chi cammina verso la fermata.
     *
     * Mezzo grado piu' largo del 16.5 della bussola, e piatto: a 16.5 con
     * cinquantacinque gradi d'inclinazione una fermata a trecento metri sta
     * fuori dallo schermo, e camminare verso qualcosa che non si vede e'
     * esattamente il momento in cui si tira fuori un'altra app.
     */
    const val WALK_ZOOM = 16.0

    /**
     * Lo zoom sotto cui "seguimi" avvicina la camera, e quello a cui la porta.
     *
     * All'avvio, col permesso, la mappa parte in FOLLOW: si centrava su di te
     * ma restava allo zoom della Toscana intera (7,6), cioe' col puntino blu
     * in mezzo a una regione — visto su un telefono vero alla prima apertura.
     * Seguire da cento chilometri non si vede.
     */
    const val FOLLOW_MIN_ZOOM = 12.0
    const val FOLLOW_ZOOM = 15.2

    /** Inquadratura di partenza: la Toscana intera. */
    const val HOME_LAT = 43.35
    const val HOME_LON = 11.0
    const val HOME_ZOOM = 7.6

    /**
     * Sotto questo zoom "qui intorno" non vuol dire niente.
     *
     * Undici e' lo zoom in cui si cominciano a distinguere le strade di una
     * citta': sopra, il centro della mappa e' un posto; sotto, e' una
     * provincia. Al primo avvio, senza il permesso della posizione, la mappa
     * si apre su tutta la Toscana e il centro cade in campagna fra Siena e
     * Colle: la capsula mostrava le partenze di un paese a caso come se
     * fossero le tue.
     */
    const val NEARBY_MIN_ZOOM = 11.0
}
