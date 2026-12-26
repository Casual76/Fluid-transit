package dev.antigravity.fluidtransit.ui.map

import android.annotation.SuppressLint
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.location.LocationComponentActivationOptions
import org.maplibre.android.location.modes.CameraMode
import org.maplibre.android.location.modes.RenderMode
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.VectorSource

/** Cosa disegnare: la selezione dei chip Tutti/Urbani/Extraurbani. */
enum class CategoryFilter { ALL, URBAN, EXTRA }

// I tre pezzi della tratta in navigazione, come li nomina la feature.
private const val NAV_RESTA = "r"
private const val NAV_FATTO = "f"
private const val NAV_AVVICINAMENTO = "a"

/**
 * Quante volte, e a che distanza, si riprova una consegna che ha trovato lo
 * stile non ancora pronto: tre secondi in tutto bastano anche all'emulatore.
 */
private const val PUSH_RETRIES = 20
private const val PUSH_RETRY_MS = 150L

/** Come la camera segue l'utente. */
enum class FollowMode {
    FREE,
    FOLLOW,
    COMPASS,

    /**
     * Il passo d'uomo verso la fermata.
     *
     * La bussola della navigazione e' tarata su chi sta su un autobus:
     * cinquantacinque gradi d'inclinazione e zoom 16.5 mostrano il
     * marciapiede sotto i piedi e nient'altro. A piedi verso una fermata a
     * trecento metri serve il contrario — piatta, un passo indietro, e il
     * traguardo in vista.
     */
    NAV_CAMMINO,
}

class StopTap(val idHashHex: String, val name: String)

/** Il tocco su un bus vivo: le chiavi bastano a risalire a corsa e linea. */
class BusTap(val vehKey: Int, val tripHashHex: String, val routeHashHex: String)

/**
 * Il ponte fra Compose e MapLibre: la vista si crea una volta, il controller
 * riceve i cambi di stato (modalita', filtro, follow) e li applica alla
 * mappa. Lo stile si ricarica solo quando cambia davvero (modalita' o tema):
 * tutto il resto e' proprieta' sui layer gia' montati.
 */
class TransitMapController(private val context: Context) {

    internal var map: MapLibreMap? = null
    private var currentStyleKey: String? = null
    private var overlayUrl: String? = null
    private var filter = CategoryFilter.ALL
    private var darkTheme = false
    private var currentMode = MapCatalog.MapMode.STREETS
    private var locationEnabled = false
    var onStopTap: ((StopTap) -> Unit)? = null
    var onBusTap: ((BusTap) -> Unit)? = null
    var onEmptyTap: (() -> Unit)? = null
    var onGesture: (() -> Unit)? = null

    private val busOverlay = BusOverlay()

    /** A camera ferma: lat, lon, zoom, bearing, tilt. Per sopravvivere alla rotazione. */
    var onCameraIdle: ((DoubleArray) -> Unit)? = null

    /** Il bearing continuo, per l'icona-bussola del tasto posizione. */
    var onBearing: ((Double) -> Unit)? = null

    /** Il centro attuale della camera: per le "fermate vicine" senza GPS. */
    fun cameraCenter(): Pair<Double, Double>? =
        map?.cameraPosition?.target?.let { it.latitude to it.longitude }

    /** Lo zoom di adesso, anche a meta' di un volo. Null senza mappa. */
    fun cameraZoom(): Double? = map?.cameraPosition?.zoom

    /** Ferma un volo o uno scivolo dove si trova. */
    fun stopCamera() {
        pendingCamera = null
        map?.cancelTransitions()
    }

    /** Che punto della mappa c'e' sotto un pixel. Null senza mappa. */
    fun pointAt(xPx: Int, yPx: Int): Pair<Double, Double>? =
        map?.projection?.fromScreenLocation(android.graphics.PointF(xPx.toFloat(), yPx.toFloat()))
            ?.let { it.latitude to it.longitude }

    /**
     * Quanto logo e attribuzione MapLibre devono alzarsi da fondo schermo
     * per non finire sotto la tab bar. In pixel, dalla UI che conosce i dp.
     */
    var chromeBottomPx: Int = 0
        set(value) {
            field = value
            map?.let { applyOrnamentMargins(it) }
        }

    private fun applyOrnamentMargins(m: MapLibreMap) {
        val side = (8 * context.resources.displayMetrics.density).toInt()
        m.uiSettings.setLogoMargins(side, 0, 0, chromeBottomPx)
        m.uiSettings.setAttributionMargins(side * 12, 0, 0, chromeBottomPx)
    }

    /**
     * L'ultimo stato chiesto dalla UI. `getMapAsync` consegna la mappa dopo
     * che il primo `apply` e' gia' passato: senza questa memoria il primo
     * stile non arriverebbe mai e la mappa resterebbe un rettangolo vuoto
     * finche' l'utente non cambia qualcosa — trovato cosi' sul device.
     */
    private class Desired(
        val mode: MapCatalog.MapMode,
        val dark: Boolean,
        val overlayUrl: String?,
        val filter: CategoryFilter,
        val locationEnabled: Boolean,
        val follow: FollowMode,
    )

    private var desired: Desired? = null

    /**
     * L'ultima inquadratura chiesta prima che la mappa esistesse.
     *
     * Stessa storia di [desired], ma per la camera, e si vedeva: si tocca
     * una fermata stellata nei Preferiti, l'app passa alla scheda Mappa, il
     * pannello della fermata si apre — e dietro resta la Toscana intera a
     * zoom 7. `getMapAsync` consegna la mappa DOPO che l'azione e' stata
     * eseguita, e `animateCamera` su un riferimento nullo non fa niente e non
     * lo dice.
     *
     * Quando arriva si applica di colpo e non in volo: la mappa sta
     * comparendo adesso, e un volo da mezza Italia sarebbe un'animazione di
     * un secondo verso un posto che l'utente non ha mai chiesto di lasciare.
     */
    private var pendingCamera: ((MapLibreMap) -> Unit)? = null

    /**
     * La mappa e' stata distrutta: da qui in poi non si tocca piu'. Chi arriva
     * dopo — un tabellone, un giro dei bus, la camera della navigazione — trova
     * null ed esce, invece di chiamare una mappa nativa gia' liberata.
     */
    fun unbind(old: MapLibreMap?) {
        if (old == null || map === old) {
            map = null
            currentStyleKey = null
        }
    }

    fun bind(map: MapLibreMap) {
        this.map = map
        // Una mappa nuova parte senza padding, qualunque cosa avesse la
        // vecchia. Si rimette PRIMA della camera in attesa: l'inquadratura e
        // il puck devono gia' vedere la card del viaggio.
        appliedBottomPad = -1
        setCameraPadding(wantedBottomPad)
        pendingCamera?.let { it(map) }
        pendingCamera = null
        applyOrnamentMargins(map)
        // Niente bussola di MapLibre in alto: quando serve, e' l'icona del
        // tasto posizione a fare da bussola — deciso guardando la build.
        map.uiSettings.isCompassEnabled = false
        map.addOnCameraMoveListener { onBearing?.invoke(map.cameraPosition.bearing) }
        desired?.let { d ->
            apply(d.mode, d.dark, d.overlayUrl, d.filter, d.locationEnabled, d.follow)
        }
        map.uiSettings.isRotateGesturesEnabled = true
        map.uiSettings.isTiltGesturesEnabled = true
        // Il logo/attribution nativi restano: obbligo di licenza. Margine per
        // non finire sotto la tab bar ci pensa la UI sopra.
        map.addOnMapLongClickListener { point ->
            onMapLongPress?.invoke(point.latitude, point.longitude)
            onMapLongPress != null
        }
        map.addOnCameraMoveStartedListener { reason ->
            if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                onGesture?.invoke()
            }
        }
        map.addOnCameraIdleListener {
            val p = map.cameraPosition
            val t = p.target ?: return@addOnCameraIdleListener
            onCameraIdle?.invoke(
                doubleArrayOf(t.latitude, t.longitude, p.zoom, p.bearing, p.tilt),
            )
        }
        map.addOnMapClickListener { point ->
            val m = this.map ?: return@addOnMapClickListener false
            val screen = m.projection.toScreenLocation(point)
            // La hitbox di un pallino da pochi dp e' impossibile da centrare
            // col dito: si interroga un quadrato da ~44 dp intorno al tocco.
            val pad = 22 * context.resources.displayMetrics.density
            val box = android.graphics.RectF(
                screen.x - pad, screen.y - pad, screen.x + pad, screen.y + pad,
            )
            // I bus hanno la precedenza sulle fermate: sono sopra, si
            // muovono, e il dito cerca loro.
            val busHit = m.queryRenderedFeatures(box, MapCatalog.LAYER_BUS).firstOrNull()
            if (busHit != null) {
                val vk = busHit.getNumberProperty("vk")?.toInt()
                if (vk != null) {
                    onBusTap?.invoke(
                        BusTap(
                            vehKey = vk,
                            tripHashHex = busHit.getStringProperty("th") ?: "0",
                            routeHashHex = busHit.getStringProperty("rh") ?: "0",
                        ),
                    )
                    return@addOnMapClickListener true
                }
            }
            val hits = m.queryRenderedFeatures(
                box,
                MapCatalog.LAYER_FERMATE,
                MapCatalog.LAYER_FERMATE_LINEA,
            )
            val f = hits.firstOrNull()
            val hash = f?.getStringProperty("h")
            if (hash != null) {
                onStopTap?.invoke(StopTap(hash, f.getStringProperty("n") ?: ""))
            } else {
                // Tocco sul vuoto: chi ha pannelli aperti li chiude, come su
                // ogni mappa che si rispetti.
                onEmptyTap?.invoke()
            }
            hash != null
        }
    }

    fun apply(
        mode: MapCatalog.MapMode,
        dark: Boolean,
        overlayUrl: String?,
        filter: CategoryFilter,
        locationEnabled: Boolean,
        follow: FollowMode,
    ) {
        desired = Desired(mode, dark, overlayUrl, filter, locationEnabled, follow)
        val m = map ?: return
        this.overlayUrl = overlayUrl
        this.filter = filter
        this.darkTheme = dark
        this.currentMode = mode
        this.locationEnabled = locationEnabled
        val key = "$mode|$dark"
        if (key != currentStyleKey) {
            currentStyleKey = key
            val builder = MapCatalog.styleUri(mode, dark)
                ?.let { Style.Builder().fromUri(it) }
                ?: Style.Builder().fromJson(MapCatalog.styleJson(mode))
            m.setStyle(builder) { style ->
                hideBasemapTransitPois(style)
                localizeLabels(style)
                enableBuildings3d(style, mode)
                addOverlay(style)
                ensureBusLayer(style)
                ensurePlaceLayers(style)
                ensureSavedLayer(style)
                pushSavedFeatures(style)
                applyFilter(style)
                // Dopo i posti salvati e il viaggio, non prima: la
                // navigazione ne spegne i layer, e spegnere un layer che non
                // c'e' ancora non spegne niente. Ricaricare lo stile mentre
                // si viaggia — basta che faccia buio — rimetteva in scena
                // tutta la rete.
                applyNavMode(style)
                enableLocationIfAllowed(style)
                applyFollow(follow)
            }
        } else {
            m.getStyle { style ->
                // L'overlay puo' arrivare dopo lo stile (l'indice si scarica
                // in sottofondo): l'aggiunta e' idempotente.
                addOverlay(style)
                ensureBusLayer(style)
                ensurePlaceLayers(style)
                ensureSavedLayer(style)
                pushSavedFeatures(style)
                applyFilter(style)
                applyRouteMode(style)
                enableLocationIfAllowed(style)
                applyFollow(follow)
            }
        }
    }

    /**
     * I nomi della basemap in italiano.
     *
     * Gli stili di OpenFreeMap scrivono `coalesce(name_en, name)`: preferiscono
     * l'inglese. Su un telefono in Toscana la mappa diceva "Florence",
     * "TUSCANY" ed "EMILIA-ROMAGNA", accanto a "Reggio nell'Emilia" e a
     * tutto il resto dell'app in italiano. Il nome italiano c'e' nelle tile
     * (`name:it`); dove manca vale il nome locale in caratteri latini, poi
     * quello e basta. Si tocca solo chi leggeva `name_en`: i nostri layer, e
     * i numeri civici o le sigle delle strade, restano come sono.
     */
    private fun localizeLabels(style: Style) {
        val italiano = Expression.coalesce(
            Expression.get("name:it"),
            Expression.get("name:latin"),
            Expression.get("name"),
        )
        for (layer in style.layers) {
            if (layer !is SymbolLayer) continue
            runCatching {
                val attuale = layer.textField.expression ?: return@runCatching
                if (!attuale.toString().contains("name_en")) return@runCatching
                layer.setProperties(PropertyFactory.textField(italiano))
            }
        }
    }

    /**
     * I POI-fermata della basemap si spengono: i nostri pallini sono legati
     * ai dati veri del bundle, i loro sono nodi OSM con id e posizioni
     * diverse — farli convivere significa doppi segnaposti sfalsati.
     * Il filtro si aggiunge a quello esistente del layer; se lo schema dello
     * stile cambiasse, il fallimento e' silenzioso e innocuo.
     */
    private fun hideBasemapTransitPois(style: Style) {
        for (layer in style.layers) {
            if (layer !is SymbolLayer) continue
            runCatching {
                if (layer.sourceLayer != "poi") return@runCatching
                val exclude = Expression.not(
                    Expression.`in`(
                        Expression.get("subclass"),
                        Expression.literal(arrayOf<Any>("bus_stop", "bus_station", "tram_stop")),
                    ),
                )
                val existing = layer.filter
                layer.setFilter(if (existing == null) exclude else Expression.all(existing, exclude))
            }
        }
    }

    /**
     * Gli edifici estrusi della basemap: nello stile Liberty il layer
     * `building-3d` esiste gia' (con le altezze vere di OSM) ma parte
     * spento. In Stradale si accende — visibili anche dall'alto, come
     * chiesto — in Ibrida no: sopra una foto aerea sono volumi inventati,
     * e li' il layer nemmeno esiste.
     */
    private fun enableBuildings3d(style: Style, mode: MapCatalog.MapMode) {
        if (mode != MapCatalog.MapMode.STREETS) return
        runCatching {
            style.getLayer("building-3d")?.setProperties(
                PropertyFactory.visibility("visible"),
            )
        }
    }

    private fun addOverlay(style: Style) {
        val url = overlayUrl ?: return
        if (style.getSource(MapCatalog.OVERLAY_SOURCE) != null) return
        style.addSource(VectorSource(MapCatalog.OVERLAY_SOURCE, "pmtiles://$url"))

        // Le tratte vanno sotto le etichette della basemap: si infilano sotto
        // il primo layer di simboli, cosi' i nomi delle strade restano sopra.
        val firstSymbol = style.layers.firstOrNull { it is SymbolLayer }?.id

        // Due layer di tratte con soglie diverse: le extraurbane — lunghe,
        // da guardare da lontano — entrano in scena prima delle urbane.
        fun lineLayer(id: String, cat: String, minZ: Float, fullAt: Float) =
            LineLayer(id, MapCatalog.OVERLAY_SOURCE).apply {
                sourceLayer = "linee"
                minZoom = minZ
                setFilter(Expression.eq(Expression.get("cat"), Expression.literal(cat)))
                setProperties(
                    PropertyFactory.lineColor(Expression.toColor(Expression.get("c"))),
                    PropertyFactory.lineCap("round"),
                    PropertyFactory.lineJoin("round"),
                    PropertyFactory.lineWidth(
                        Expression.interpolate(
                            Expression.linear(), Expression.zoom(),
                            Expression.stop(minZ, 1.1f),
                            Expression.stop(14f, 2.2f),
                            Expression.stop(16f, 3.6f),
                            Expression.stop(18f, 6f),
                        ),
                    ),
                    // La transizione fluida chiesta: le tratte sfumano dentro.
                    PropertyFactory.lineOpacity(
                        Expression.interpolate(
                            Expression.linear(), Expression.zoom(),
                            Expression.stop(minZ, 0f),
                            Expression.stop(fullAt, 0.85f),
                        ),
                    ),
                )
            }

        // Un velo fra la basemap e la nostra rete.
        //
        // La basemap e' una mappa stradale completa: strade arancioni e
        // gialle, aree verdi, tutto a piena saturazione. Sopra ci mettiamo
        // dodici tinte sature per le linee, i pallini delle fermate e le
        // frecce dei bus vivi: il risultato, a zoom di citta', e' un intrico
        // in cui la nostra roba — che e' il motivo per cui questa mappa
        // esiste — non si distingue da una strada qualsiasi.
        //
        // Il velo abbassa quello che sta sotto e lascia intatto quello che
        // sta sopra: le etichette restano nitide (sono simboli, e noi ci
        // infiliamo sotto di loro) e le nostre tratte guadagnano il contrasto
        // che serve. Solo sulla stradale: sull'ortofoto sbiadire la foto
        // vorrebbe dire buttare via la ragione per cui la si guarda.
        if (currentMode == MapCatalog.MapMode.STREETS) {
            val velo = org.maplibre.android.style.layers.BackgroundLayer(MapCatalog.LAYER_VELO)
                .apply {
                    setProperties(
                        PropertyFactory.backgroundColor(if (darkTheme) "#0B0B10" else "#FFFFFF"),
                        PropertyFactory.backgroundOpacity(MapCatalog.VELO_OPACITA),
                    )
                }
            if (firstSymbol != null) {
                style.addLayerBelow(velo, firstSymbol)
            } else {
                style.addLayer(velo)
            }
        }

        val lineeExtra = lineLayer(
            MapCatalog.LAYER_LINEE_EXTRA, "e",
            MapCatalog.LINEE_EXTRA_MIN_ZOOM, 11.2f,
        )
        val lineeUrbane = lineLayer(
            MapCatalog.LAYER_LINEE_URBANE, "u",
            MapCatalog.LINEE_URBANE_MIN_ZOOM, 13.2f,
        )
        if (firstSymbol != null) {
            style.addLayerBelow(lineeExtra, firstSymbol)
            style.addLayerBelow(lineeUrbane, firstSymbol)
        } else {
            style.addLayer(lineeExtra)
            style.addLayer(lineeUrbane)
        }

        // La tratta selezionata: sopra le linee normali, visibile da lontano.
        val lineaSel = LineLayer(MapCatalog.LAYER_LINEA_SEL, MapCatalog.OVERLAY_SOURCE).apply {
            sourceLayer = "linee"
            minZoom = 6f
            setFilter(Expression.literal(false))
            setProperties(
                PropertyFactory.lineColor(Expression.toColor(Expression.get("c"))),
                PropertyFactory.lineCap("round"),
                PropertyFactory.lineJoin("round"),
                PropertyFactory.lineWidth(
                    Expression.interpolate(
                        Expression.linear(), Expression.zoom(),
                        Expression.stop(7f, 2.6f),
                        Expression.stop(12f, 4f),
                        Expression.stop(16f, 6.5f),
                    ),
                ),
                PropertyFactory.lineOpacity(0.95f),
            )
        }
        if (firstSymbol != null) style.addLayerBelow(lineaSel, firstSymbol) else style.addLayer(lineaSel)

        val fermate = CircleLayer(MapCatalog.LAYER_FERMATE, MapCatalog.OVERLAY_SOURCE).apply {
            sourceLayer = "fermate"
            minZoom = MapCatalog.FERMATE_MIN_ZOOM
            setProperties(
                PropertyFactory.circleColor(if (darkTheme) "#1E1E24" else "#FFFFFF"),
                PropertyFactory.circleStrokeColor(if (darkTheme) "#B9B9C6" else "#4A4A55"),
                PropertyFactory.circleStrokeWidth(1.6f),
                PropertyFactory.circleRadius(
                    Expression.interpolate(
                        Expression.linear(), Expression.zoom(),
                        Expression.stop(MapCatalog.FERMATE_MIN_ZOOM, 2.2f),
                        Expression.stop(16f, 4.6f),
                        Expression.stop(18.5f, 7.5f),
                    ),
                ),
                PropertyFactory.circleOpacity(
                    Expression.interpolate(
                        Expression.linear(), Expression.zoom(),
                        Expression.stop(MapCatalog.FERMATE_MIN_ZOOM, 0f),
                        Expression.stop(14.4f, 1f),
                    ),
                ),
                PropertyFactory.circleStrokeOpacity(
                    Expression.interpolate(
                        Expression.linear(), Expression.zoom(),
                        Expression.stop(MapCatalog.FERMATE_MIN_ZOOM, 0f),
                        Expression.stop(14.4f, 1f),
                    ),
                ),
            )
        }
        style.addLayer(fermate)

        val nomi = SymbolLayer(MapCatalog.LAYER_FERMATE_NOMI, MapCatalog.OVERLAY_SOURCE).apply {
            sourceLayer = "fermate"
            minZoom = MapCatalog.NOMI_MIN_ZOOM
            setProperties(
                PropertyFactory.textField(Expression.get("n")),
                PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                PropertyFactory.textSize(11f),
                PropertyFactory.textOffset(arrayOf(0f, 1.1f)),
                PropertyFactory.textAnchor("top"),
                PropertyFactory.textColor(if (darkTheme) "#E8E8F0" else "#2B2B33"),
                PropertyFactory.textHaloColor(if (darkTheme) "#101014" else "#FFFFFF"),
                PropertyFactory.textHaloWidth(1.4f),
                PropertyFactory.textOptional(true),
            )
        }
        style.addLayer(nomi)

        // Le fermate della linea selezionata: stessi vestiti, ma visibili da
        // qualunque zoom, perche' in modalita' linea si guarda l'intera tratta.
        val fermateLinea = CircleLayer(MapCatalog.LAYER_FERMATE_LINEA, MapCatalog.OVERLAY_SOURCE).apply {
            sourceLayer = "fermate"
            minZoom = 6f
            setFilter(Expression.literal(false))
            setProperties(
                PropertyFactory.circleColor(if (darkTheme) "#1E1E24" else "#FFFFFF"),
                PropertyFactory.circleStrokeColor(if (darkTheme) "#B9B9C6" else "#4A4A55"),
                PropertyFactory.circleStrokeWidth(1.8f),
                PropertyFactory.circleRadius(
                    Expression.interpolate(
                        Expression.linear(), Expression.zoom(),
                        Expression.stop(7f, 2.4f),
                        Expression.stop(12f, 3.6f),
                        Expression.stop(16f, 5.2f),
                    ),
                ),
            )
        }
        style.addLayer(fermateLinea)
        val fermateLineaNomi =
            SymbolLayer(MapCatalog.LAYER_FERMATE_LINEA_NOMI, MapCatalog.OVERLAY_SOURCE).apply {
                sourceLayer = "fermate"
                minZoom = 12.5f
                setFilter(Expression.literal(false))
                setProperties(
                    PropertyFactory.textField(Expression.get("n")),
                    PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                    PropertyFactory.textSize(11f),
                    PropertyFactory.textOffset(arrayOf(0f, 1.1f)),
                    PropertyFactory.textAnchor("top"),
                    PropertyFactory.textColor(if (darkTheme) "#E8E8F0" else "#2B2B33"),
                    PropertyFactory.textHaloColor(if (darkTheme) "#101014" else "#FFFFFF"),
                    PropertyFactory.textHaloWidth(1.4f),
                    PropertyFactory.textOptional(true),
                )
            }
        style.addLayer(fermateLineaNomi)
        applyRouteMode(style)
    }

    private fun applyFilter(style: Style) {
        // In modalita' linea comanda applyRouteMode, in navigazione
        // applyNavMode: i chip riprendono il controllo all'uscita.
        if (highlightedRoute != null || navFocus != null) return
        // I due layer di tratte hanno gia' il filtro di categoria addosso:
        // il chip li accende e spegne per visibilita'.
        val showUrban = filter != CategoryFilter.EXTRA
        val showExtra = filter != CategoryFilter.URBAN
        style.getLayer(MapCatalog.LAYER_LINEE_URBANE)
            ?.setProperties(PropertyFactory.visibility(if (showUrban) "visible" else "none"))
        style.getLayer(MapCatalog.LAYER_LINEE_EXTRA)
            ?.setProperties(PropertyFactory.visibility(if (showExtra) "visible" else "none"))

        val stopExpr = when (filter) {
            CategoryFilter.ALL -> Expression.literal(true)
            CategoryFilter.URBAN -> Expression.`in`(
                Expression.get("cat"),
                Expression.literal(arrayOf<Any>("u", "ue")),
            )
            CategoryFilter.EXTRA -> Expression.`in`(
                Expression.get("cat"),
                Expression.literal(arrayOf<Any>("e", "ue")),
            )
        }
        (style.getLayer(MapCatalog.LAYER_FERMATE) as? CircleLayer)?.setFilter(stopExpr)
        (style.getLayer(MapCatalog.LAYER_FERMATE_NOMI) as? SymbolLayer)?.setFilter(stopExpr)
        applyBusFilter(style)
    }

    // ------------------------------------------------------------- bus vivi

    private fun ensureBusLayer(style: Style) {
        if (style.getSource(MapCatalog.BUS_SOURCE) != null) return
        style.addSource(emptySource(MapCatalog.BUS_SOURCE))
        val layer = SymbolLayer(MapCatalog.LAYER_BUS, MapCatalog.BUS_SOURCE).apply {
            minZoom = MapCatalog.BUS_MIN_ZOOM
            setProperties(
                // L'icona e' "bus-<forma>-<colore>": freccia se il feed da'
                // la direzione, pallino altrimenti, sempre del colore della
                // linea. Le bitmap si registrano al volo in BusIcons.
                PropertyFactory.iconImage(
                    Expression.concat(
                        Expression.literal("bus-"),
                        Expression.get("sh"),
                        Expression.literal("-"),
                        Expression.get("ci"),
                    ),
                ),
                PropertyFactory.iconRotate(Expression.toNumber(Expression.get("b"))),
                PropertyFactory.iconRotationAlignment("map"),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
                // La dimensione: cresce con lo zoom, e il mezzo toccato e'
                // piu' grande degli altri.
                //
                // L'ingrandimento sta DENTRO ogni gradino e non moltiplicato
                // fuori, e non e' una preferenza di stile: `zoom` puo' stare
                // solo come ingresso diretto di un `interpolate` o di uno
                // `step` di primo livello. Messo dentro un prodotto, MapLibre
                // rifiutava l'intera proprieta' — "icon-size \"zoom\"
                // expression may only be used as input to a top-level
                // \"step\" or \"interpolate\" expression", nei log e in
                // nessun altro posto — e i bus restavano tutti alla misura
                // di default a ogni zoom, col mezzo toccato indistinguibile
                // dagli altri.
                PropertyFactory.iconSize(
                    Expression.interpolate(
                        Expression.linear(), Expression.zoom(),
                        Expression.stop(MapCatalog.BUS_MIN_ZOOM, selezionabile(0.6f)),
                        Expression.stop(13f, selezionabile(0.85f)),
                        Expression.stop(16f, selezionabile(1.05f)),
                    ),
                ),
                // Sfumano dentro come le tratte: niente pop-in.
                PropertyFactory.iconOpacity(
                    Expression.interpolate(
                        Expression.linear(), Expression.zoom(),
                        Expression.stop(MapCatalog.BUS_MIN_ZOOM, 0f),
                        Expression.stop(MapCatalog.BUS_MIN_ZOOM + 0.8f, 1f),
                    ),
                ),
            )
        }
        // In cima a tutto: i bus sono l'elemento vivo della mappa.
        style.addLayer(layer)
        applyBusFilter(style)
        pushBusFeatures(style)
    }

    /**
     * Quanto e' piu' grande il mezzo toccato.
     *
     * Un terzo abbondante: abbastanza da trovarlo in mezzo agli altri senza
     * coprire la strada.
     */
    private val selectedBusScale = 1.35f

    /** La misura a questo zoom, ingrandita se il mezzo e' quello toccato. */
    private fun selezionabile(base: Float): Expression = Expression.switchCase(
        Expression.toBool(Expression.get("sel")),
        Expression.literal(base * selectedBusScale),
        Expression.literal(base),
    )

    private fun applyBusFilter(style: Style) {
        val layer = style.getLayer(MapCatalog.LAYER_BUS) as? SymbolLayer ?: return
        val nav = navFocus
        val rh = highlightedRoute
        val expr = when {
            // In navigazione: il mio, piu' quelli delle linee che vanno bene
            // lo stesso. Fuori da questi, un mezzo vivo e' solo un oggetto
            // colorato che si muove e distrae.
            nav != null -> {
                val ammessi = if (nav.showUseful) {
                    nav.usefulRouteHashes
                } else {
                    arrayOf(nav.routeHashHex)
                }
                Expression.`in`(Expression.get("rh"), Expression.literal(ammessi as Array<Any>))
            }
            // In modalita' linea si vedono solo i bus DELLA linea.
            rh != null -> Expression.eq(Expression.get("rh"), Expression.literal(rh))
            filter == CategoryFilter.URBAN ->
                Expression.eq(Expression.get("cat"), Expression.literal("u"))
            filter == CategoryFilter.EXTRA ->
                Expression.eq(Expression.get("cat"), Expression.literal("e"))
            else -> Expression.literal(true)
        }
        layer.setFilter(expr)
        // In modalita' linea i bus DELLA linea si vedono da qualunque zoom,
        // come le sue fermate: la camera che inquadra un'extraurbana intera
        // sta spesso sotto la soglia normale.
        if (nav != null) {
            layer.minZoom = 6f
            // Il mio mezzo pieno, gli altri in trasparenza: e' la sola
            // differenza che deve restare fra "quello che devo prendere" e
            // "quello che potrei prendere".
            layer.setProperties(
                PropertyFactory.iconOpacity(
                    Expression.switchCase(
                        Expression.eq(
                            Expression.get("rh"),
                            Expression.literal(nav.routeHashHex),
                        ),
                        Expression.literal(1f),
                        Expression.literal(MapCatalog.NAV_BUS_ALTRUI_OPACITA),
                    ),
                ),
            )
        } else if (rh != null) {
            layer.minZoom = 6f
            layer.setProperties(PropertyFactory.iconOpacity(1f))
        } else {
            layer.minZoom = MapCatalog.BUS_MIN_ZOOM
            layer.setProperties(
                PropertyFactory.iconOpacity(
                    Expression.interpolate(
                        Expression.linear(), Expression.zoom(),
                        Expression.stop(MapCatalog.BUS_MIN_ZOOM, 0f),
                        Expression.stop(MapCatalog.BUS_MIN_ZOOM + 0.8f, 1f),
                    ),
                ),
            )
        }
    }

    /**
     * La geometria dei pattern: da qui in poi i bus corrono sulla strada
     * vera invece di tagliare gli isolati in linea retta.
     */
    fun setPathCache(cache: PathCache?) {
        busOverlay.paths = cache
    }

    /** Il nuovo snapshot risolto: ogni bus riparte da dov'e' verso la nuova meta. */
    fun setBuses(list: List<BusRender>) {
        busOverlay.setTargets(list, android.os.SystemClock.elapsedRealtime())
        map?.getStyle { pushBusFeatures(it) }
    }

    fun setSelectedBus(vehKey: Int?) {
        busOverlay.selectedKey = vehKey
        map?.getStyle { pushBusFeatures(it) }
    }

    /**
     * Il ritmo giusto per il prossimo fotogramma: da lontano un pixel sono
     * decine di metri e 2 Hz bastano; da vicino il glide vuole 8 Hz.
     */
    fun busTickDelayMs(): Long {
        val zoom = map?.cameraPosition?.zoom ?: return 500L
        return if (zoom >= 13.0) 120L else 500L
    }

    /** Un fotogramma del glide. La UI lo chiama solo quando i bus si vedono. */
    fun tickBuses() {
        val m = map ?: return
        if (busOverlay.isEmpty) return
        if (highlightedRoute == null && navFocus == null &&
            m.cameraPosition.zoom < MapCatalog.BUS_MIN_ZOOM - 0.5
        ) {
            return
        }
        val style = m.style ?: return
        pushBusFeatures(style)
    }

    // --------------------------------------------------- luoghi e itinerari

    var onMapLongPress: ((lat: Double, lon: Double) -> Unit)? = null

    private var placeMarker: org.maplibre.geojson.Feature? = null
    private var journeyFeatures: org.maplibre.geojson.FeatureCollection? = null
    private var navFeatures: org.maplibre.geojson.FeatureCollection? = null

    /**
     * Da forme neutre a FeatureCollection: la traduzione vive qui, che e'
     * l'unico posto che deve sapere cos'e' MapLibre.
     */
    private fun toFeatures(shape: JourneyShape): org.maplibre.geojson.FeatureCollection {
        val out = ArrayList<org.maplibre.geojson.Feature>(shape.lines.size)
        for (line in shape.lines) {
            if (line.size < 2) continue
            val pts = ArrayList<org.maplibre.geojson.Point>(line.size)
            for (i in 0 until line.size) {
                pts.add(org.maplibre.geojson.Point.fromLngLat(line.lon[i], line.lat[i]))
            }
            val f = org.maplibre.geojson.Feature.fromGeometry(
                org.maplibre.geojson.LineString.fromLngLats(pts),
            )
            f.addStringProperty("t", if (line.dashed) "w" else "r")
            if (!line.dashed) {
                f.addStringProperty("c", "#%06x".format(line.colorRgb and 0xFFFFFF))
            }
            out.add(f)
        }
        return org.maplibre.geojson.FeatureCollection.fromFeatures(out)
    }
    private var savedPlaces: List<SavedRender> = emptyList()
    private var savedAccent: Int = 0x7C4DC4

    private fun ensurePlaceLayers(style: Style) {
        if (style.getSource(MapCatalog.PLACE_SOURCE) == null) {
            style.addSource(emptySource(MapCatalog.PLACE_SOURCE))
            // Il segnaposto: un cerchio pieno col bordo bianco, sopra tutto.
            val place = CircleLayer(MapCatalog.LAYER_PLACE, MapCatalog.PLACE_SOURCE).apply {
                setProperties(
                    PropertyFactory.circleColor(Expression.toColor(Expression.get("c"))),
                    PropertyFactory.circleRadius(9f),
                    PropertyFactory.circleStrokeColor("#FFFFFF"),
                    PropertyFactory.circleStrokeWidth(3f),
                )
            }
            style.addLayer(place)
        }
        if (style.getSource(MapCatalog.JOURNEY_SOURCE) == null) {
            style.addSource(emptySource(MapCatalog.JOURNEY_SOURCE))
            val casing = LineLayer(MapCatalog.LAYER_JOURNEY_CASING, MapCatalog.JOURNEY_SOURCE).apply {
                setFilter(Expression.eq(Expression.get("t"), Expression.literal("r")))
                setProperties(
                    PropertyFactory.lineColor("#FFFFFF"),
                    PropertyFactory.lineCap("round"),
                    PropertyFactory.lineJoin("round"),
                    PropertyFactory.lineWidth(9f),
                    PropertyFactory.lineOpacity(0.9f),
                )
            }
            val rides = LineLayer(MapCatalog.LAYER_JOURNEY_RIDE, MapCatalog.JOURNEY_SOURCE).apply {
                setFilter(Expression.eq(Expression.get("t"), Expression.literal("r")))
                setProperties(
                    PropertyFactory.lineColor(Expression.toColor(Expression.get("c"))),
                    PropertyFactory.lineCap("round"),
                    PropertyFactory.lineJoin("round"),
                    PropertyFactory.lineWidth(5.5f),
                )
            }
            val walks = LineLayer(MapCatalog.LAYER_JOURNEY_WALK, MapCatalog.JOURNEY_SOURCE).apply {
                setFilter(Expression.eq(Expression.get("t"), Expression.literal("w")))
                setProperties(
                    PropertyFactory.lineColor(if (darkTheme) "#B9B9C6" else "#5A5A66"),
                    PropertyFactory.lineCap("round"),
                    PropertyFactory.lineWidth(3.5f),
                    PropertyFactory.lineDasharray(arrayOf(0.2f, 1.8f)),
                )
            }
            // Sotto il segnaposto e sotto i bus, sopra il resto.
            style.addLayerBelow(casing, belowBuses(style))
            style.addLayerAbove(rides, MapCatalog.LAYER_JOURNEY_CASING)
            style.addLayerAbove(walks, MapCatalog.LAYER_JOURNEY_RIDE)
        }
        ensureNavLayers(style)
        pushPlaceAndJourney(style)
    }

    /**
     * I quattro layer della tratta in navigazione.
     *
     * Vivono su una sorgente loro e non su quella del viaggio perche' il
     * viaggio si sceglie e la navigazione si fa: i due possono coesistere
     * per un istante al cambio di schermata, e il taglio della scia si
     * riscrive una volta al secondo mentre la geometria del viaggio non si
     * tocca mai.
     */
    private fun ensureNavLayers(style: Style) {
        if (style.getSource(MapCatalog.NAV_SOURCE) != null) return
        // Con una collezione vuota, non senza dati: una sorgente GeoJSON
        // che non ha MAI ricevuto niente non e' vuota, e' invalida — e i
        // layer che ci stanno sopra portano giu' l'intero disegno della
        // mappa, basemap compresa. Si vede come uno schermo color tema.
        style.addSource(emptySource(MapCatalog.NAV_SOURCE))

        fun kind(vararg k: String): Expression =
            Expression.`in`(Expression.get("k"), Expression.literal(arrayOf<Any>(*k)))

        val casing = LineLayer(MapCatalog.LAYER_NAV_CASING, MapCatalog.NAV_SOURCE).apply {
            setFilter(kind(NAV_RESTA, NAV_FATTO))
            setProperties(
                PropertyFactory.lineColor(if (darkTheme) "#101014" else "#FFFFFF"),
                PropertyFactory.lineCap("round"),
                PropertyFactory.lineJoin("round"),
                PropertyFactory.lineWidth(
                    Expression.interpolate(
                        Expression.linear(), Expression.zoom(),
                        Expression.stop(10f, 7f),
                        Expression.stop(16f, 12f),
                    ),
                ),
                PropertyFactory.lineOpacity(0.9f),
            )
        }
        // Quello che il bus ha gia' fatto: c'e', ma e' passato.
        val fatto = LineLayer(MapCatalog.LAYER_NAV_FATTO, MapCatalog.NAV_SOURCE).apply {
            setFilter(kind(NAV_FATTO))
            setProperties(
                PropertyFactory.lineColor(if (darkTheme) "#55555F" else "#B4B4BE"),
                PropertyFactory.lineCap("round"),
                PropertyFactory.lineJoin("round"),
                PropertyFactory.lineWidth(
                    Expression.interpolate(
                        Expression.linear(), Expression.zoom(),
                        Expression.stop(10f, 3.5f),
                        Expression.stop(16f, 7f),
                    ),
                ),
            )
        }
        // Quello che resta: il colore della linea, pieno.
        val resta = LineLayer(MapCatalog.LAYER_NAV_RESTA, MapCatalog.NAV_SOURCE).apply {
            setFilter(kind(NAV_RESTA))
            setProperties(
                PropertyFactory.lineColor(Expression.toColor(Expression.get("c"))),
                PropertyFactory.lineCap("round"),
                PropertyFactory.lineJoin("round"),
                PropertyFactory.lineWidth(
                    Expression.interpolate(
                        Expression.linear(), Expression.zoom(),
                        Expression.stop(10f, 4f),
                        Expression.stop(16f, 8f),
                    ),
                ),
            )
        }
        // Il tratto che il bus deve ancora fare per arrivare da me:
        // tratteggiato, perche' non e' strada che faro' io.
        val avvicinamento =
            LineLayer(MapCatalog.LAYER_NAV_AVVICINAMENTO, MapCatalog.NAV_SOURCE).apply {
                setFilter(kind(NAV_AVVICINAMENTO))
                setProperties(
                    PropertyFactory.lineColor(Expression.toColor(Expression.get("c"))),
                    PropertyFactory.lineCap("round"),
                    PropertyFactory.lineJoin("round"),
                    PropertyFactory.lineWidth(
                        Expression.interpolate(
                            Expression.linear(), Expression.zoom(),
                            Expression.stop(10f, 3f),
                            Expression.stop(16f, 5.5f),
                        ),
                    ),
                    PropertyFactory.lineOpacity(0.85f),
                    PropertyFactory.lineDasharray(arrayOf(1.4f, 1.2f)),
                )
            }

        // Sotto le fermate della tappa e sotto i bus: il mezzo deve restare
        // l'oggetto piu' in alto della mappa, e i cerchi e i nomi delle mie
        // fermate non devono sparire sotto la scia che li unisce. Si
        // ancorava sotto i bus e basta, e la scia copriva le fermate.
        style.addLayerBelow(casing, navAnchor(style))
        style.addLayerAbove(fatto, MapCatalog.LAYER_NAV_CASING)
        style.addLayerAbove(resta, MapCatalog.LAYER_NAV_FATTO)
        style.addLayerAbove(avvicinamento, MapCatalog.LAYER_NAV_RESTA)
    }

    /**
     * La consegna rimasta indietro, se ce n'e' una in attesa.
     *
     * Durante il callback dello stile `isFullyLoaded` puo' essere ancora falso
     * (e' scritto in CLAUDE.md), e qui si usciva e basta: il segnaposto, il
     * viaggio scelto e la tratta di navigazione restavano fuori dalla mappa
     * finche' qualcuno non li rispediva. Dopo un cambio di tema a meta'
     * viaggio la tratta tornava solo quando il bus si spostava di quindici
     * metri — e senza un bus seguito dal vivo non tornava piu'.
     */
    private var pushRetry: Runnable? = null
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * Il layer sotto cui mettere una tratta: quello dei bus, se c'e'.
     *
     * Si ancoravano sotto il segnaposto, che pero' nasce DOPO il layer dei
     * bus e quindi sta sopra: le tratte finivano in mezzo, sopra i mezzi, e
     * a bordo la linea colorata copriva proprio il bus che si stava seguendo.
     */
    /**
     * Una sorgente GeoJSON nasce con una collezione vuota, mai senza dati.
     *
     * `GeoJsonSource(id)` resta senza dati finche' qualcuno non gliene da', e
     * i layer che ci stanno sopra possono portare giu' il disegno dell'intera
     * mappa, basemap compresa (CLAUDE.md). La sorgente della navigazione era
     * gia' fatta cosi'; queste quattro no.
     */
    private fun emptySource(id: String) = org.maplibre.android.style.sources.GeoJsonSource(
        id,
        org.maplibre.geojson.FeatureCollection.fromFeatures(emptyArray()),
    )

    /** Sotto le fermate della linea se ci sono, altrimenti sotto i bus. */
    private fun navAnchor(style: Style): String =
        if (style.getLayer(MapCatalog.LAYER_FERMATE_LINEA) != null) {
            MapCatalog.LAYER_FERMATE_LINEA
        } else {
            belowBuses(style)
        }

    private fun belowBuses(style: Style): String =
        if (style.getLayer(MapCatalog.LAYER_BUS) != null) MapCatalog.LAYER_BUS else MapCatalog.LAYER_PLACE

    private fun pushPlaceAndJourney(style: Style, attempt: Int = 0) {
        if (!style.isFullyLoaded) {
            if (pushRetry == null && attempt < PUSH_RETRIES) {
                val r = Runnable {
                    pushRetry = null
                    map?.getStyle { pushPlaceAndJourney(it, attempt + 1) }
                }
                pushRetry = r
                mainHandler.postDelayed(r, PUSH_RETRY_MS)
            }
            return
        }
        style.getSourceAs<org.maplibre.android.style.sources.GeoJsonSource>(MapCatalog.PLACE_SOURCE)
            ?.setGeoJson(
                placeMarker?.let { org.maplibre.geojson.FeatureCollection.fromFeature(it) }
                    ?: org.maplibre.geojson.FeatureCollection.fromFeatures(emptyArray()),
            )
        style.getSourceAs<org.maplibre.android.style.sources.GeoJsonSource>(MapCatalog.JOURNEY_SOURCE)
            ?.setGeoJson(
                journeyFeatures
                    ?: org.maplibre.geojson.FeatureCollection.fromFeatures(emptyArray()),
            )
        style.getSourceAs<org.maplibre.android.style.sources.GeoJsonSource>(MapCatalog.NAV_SOURCE)
            ?.setGeoJson(
                navFeatures
                    ?: org.maplibre.geojson.FeatureCollection.fromFeatures(emptyArray()),
            )
    }

    /**
     * La tratta in corso, gia' tagliata all'ascissa del mezzo.
     *
     * Si riscrive circa una volta al secondo: e' una sorgente da tre
     * polilinee di un centinaio di vertici, cioe' molto meno di quello che
     * i mezzi vivi fanno a ogni fotogramma.
     */
    fun setNavTrail(trail: NavTrail?) {
        navFeatures = trail?.takeIf { !it.isEmpty }?.let { t ->
            val out = ArrayList<org.maplibre.geojson.Feature>(3)
            // L'ordine conta quanto i layer: il fatto sta sotto al resta,
            // cosi' il giunto non lascia vedere il grigio sopra il colore.
            navFeature(t.done, NAV_FATTO)?.let(out::add)
            navFeature(t.remaining, NAV_RESTA)?.let(out::add)
            navFeature(t.approach, NAV_AVVICINAMENTO)?.let(out::add)
            org.maplibre.geojson.FeatureCollection.fromFeatures(out)
        }
        map?.getStyle { pushPlaceAndJourney(it) }
    }

    private fun navFeature(line: MapLine?, kind: String): org.maplibre.geojson.Feature? {
        if (line == null || line.size < 2) return null
        val pts = ArrayList<org.maplibre.geojson.Point>(line.size)
        for (i in 0 until line.size) {
            pts.add(org.maplibre.geojson.Point.fromLngLat(line.lon[i], line.lat[i]))
        }
        return org.maplibre.geojson.Feature.fromGeometry(
            org.maplibre.geojson.LineString.fromLngLats(pts),
        ).apply {
            addStringProperty("k", kind)
            addStringProperty("c", "#%06x".format(line.colorRgb and 0xFFFFFF))
        }
    }

    /**
     * Dove sta DISEGNATO adesso un mezzo: (lat, lon), o null se non e' in
     * scena. E' da qui che la navigazione taglia la scia.
     */
    fun busPosition(vehKey: Int): DoubleArray? =
        busOverlay.drawnPosition(vehKey, android.os.SystemClock.elapsedRealtime())

    fun showPlaceMarker(lat: Double, lon: Double, colorRgb: Int) {
        val f = org.maplibre.geojson.Feature.fromGeometry(
            org.maplibre.geojson.Point.fromLngLat(lon, lat),
        )
        f.addStringProperty("c", "#%06x".format(colorRgb and 0xFFFFFF))
        placeMarker = f
        map?.getStyle { pushPlaceAndJourney(it) }
    }

    fun clearPlaceMarker() {
        placeMarker = null
        map?.getStyle { pushPlaceAndJourney(it) }
    }

    /**
     * I posti salvati. Si ridisegnano quando cambiano o quando cambia
     * l'accento del tema, perche' le pastiglie sono dipinte con quello.
     */
    fun setSavedPlaces(list: List<SavedRender>, accentRgb: Int) {
        savedPlaces = list
        savedAccent = accentRgb
        map?.getStyle { style ->
            ensureSavedLayer(style)
            pushSavedFeatures(style)
        }
    }

    private fun ensureSavedLayer(style: Style) {
        SavedIcons.ensure(style, savedAccent, context.resources.displayMetrics.density)
        if (style.getSource(MapCatalog.SAVED_SOURCE) != null) return
        style.addSource(emptySource(MapCatalog.SAVED_SOURCE))
        val layer = SymbolLayer(MapCatalog.LAYER_SAVED, MapCatalog.SAVED_SOURCE).apply {
            setProperties(
                PropertyFactory.iconImage(Expression.get("ic")),
                PropertyFactory.iconAllowOverlap(true),
                PropertyFactory.iconIgnorePlacement(true),
                PropertyFactory.iconAnchor("center"),
                PropertyFactory.textField(Expression.get("n")),
                PropertyFactory.textFont(arrayOf("Noto Sans Regular")),
                PropertyFactory.textSize(11f),
                PropertyFactory.textOffset(arrayOf(0f, 1.2f)),
                PropertyFactory.textAnchor("top"),
                PropertyFactory.textColor(if (darkTheme) "#E8E8F0" else "#2B2B33"),
                PropertyFactory.textHaloColor(if (darkTheme) "#101014" else "#FFFFFF"),
                PropertyFactory.textHaloWidth(1.4f),
                PropertyFactory.textOptional(true),
            )
        }
        // Sotto il segnaposto della ricerca, che e' quello che stai
        // guardando adesso, ma sopra fermate e tratte.
        if (style.getLayer(MapCatalog.LAYER_PLACE) != null) {
            style.addLayerBelow(layer, MapCatalog.LAYER_PLACE)
        } else {
            style.addLayer(layer)
        }
    }

    private fun pushSavedFeatures(style: Style) {
        val source = style
            .getSourceAs<org.maplibre.android.style.sources.GeoJsonSource>(MapCatalog.SAVED_SOURCE)
            ?: return
        val features = savedPlaces.map { p ->
            org.maplibre.geojson.Feature.fromGeometry(
                org.maplibre.geojson.Point.fromLngLat(p.lon, p.lat),
            ).apply {
                addStringProperty("ic", SavedIcons.iconName(SavedIcons.glyphFor(p.label), savedAccent))
                addStringProperty("n", p.label)
            }
        }
        source.setGeoJson(org.maplibre.geojson.FeatureCollection.fromFeatures(features))
    }

    fun showJourney(shape: JourneyShape) {
        journeyFeatures = toFeatures(shape)
        map?.getStyle { pushPlaceAndJourney(it) }
    }

    fun clearJourney() {
        journeyFeatures = null
        map?.getStyle { pushPlaceAndJourney(it) }
    }

    /** L'ultima posizione nota del GPS, se il componente e' attivo. */
    @SuppressLint("MissingPermission")
    fun lastLocation(afterElapsedNanos: Long? = null): Pair<Double, Double>? {
        val m = map ?: return null
        if (!locationEnabled) return null
        val c = m.locationComponent
        if (!c.isLocationComponentActivated) return null
        return c.lastKnownLocation?.let {
            locationIfNewer(it.latitude to it.longitude, it.elapsedRealtimeNanos, afterElapsedNanos)
        }
    }

    private fun pushBusFeatures(style: Style) {
        if (!style.isFullyLoaded) return
        val source = style
            .getSourceAs<org.maplibre.android.style.sources.GeoJsonSource>(MapCatalog.BUS_SOURCE)
            ?: return
        source.setGeoJson(
            busFeatures(
                busOverlay.poses(
                    android.os.SystemClock.elapsedRealtime(),
                    viewportWithMargin(),
                ),
                style,
                context.resources.displayMetrics.density,
                busOverlay.selectedKey,
            ),
        )
    }

    /**
     * Il riquadro visibile allargato, per il taglio dei mezzi fuori scena.
     *
     * Senza, ogni fotogramma ricostruiva la scheda di OGNI mezzo vivo della
     * Toscana — a 8 Hz, sul thread della UI — anche quando a schermo ce
     * n'erano dieci. Il margine e' largo di proposito: il taglio si basa
     * sull'ultimo dato vero, che puo' avere due minuti, e un mezzo in due
     * minuti fa qualche chilometro.
     */
    private fun viewportWithMargin(): DoubleArray? {
        val m = map ?: return null
        val b = runCatching { m.projection.visibleRegion.latLngBounds }.getOrNull() ?: return null
        val padLat = (b.latitudeNorth - b.latitudeSouth) * 0.5 + 0.03
        val padLon = (b.longitudeEast - b.longitudeWest) * 0.5 + 0.03
        return doubleArrayOf(
            b.latitudeSouth - padLat,
            b.longitudeWest - padLon,
            b.latitudeNorth + padLat,
            b.longitudeEast + padLon,
        )
    }

    @SuppressLint("MissingPermission") // il chiamante passa locationEnabled solo col permesso
    private fun enableLocationIfAllowed(style: Style) {
        val m = map ?: return
        if (!locationEnabled) return
        val component = m.locationComponent
        // Con la sola posizione approssimativa il motore di serie puo'
        // rifiutarsi: meglio una mappa senza puntino che un'app che si chiude.
        runCatching {
            if (!component.isLocationComponentActivated) {
                component.activateLocationComponent(
                    LocationComponentActivationOptions.builder(context, style)
                        .useDefaultLocationEngine(true)
                        .build(),
                )
            }
            component.isLocationComponentEnabled = true
            component.renderMode = RenderMode.COMPASS
        }
    }

    @SuppressLint("MissingPermission")
    fun applyFollow(follow: FollowMode) {
        val m = map ?: return
        if (!locationEnabled) return
        val component = m.locationComponent
        if (!component.isLocationComponentActivated) return
        // Mai animateCamera mentre un tracking e' attivo: lo annulla, ed e'
        // il motivo per cui la bussola "funzionava" sul puck ma la camera
        // non girava (trovato sul device). Zoom e inclinazione, durante il
        // tracking, passano dalle API dedicate del LocationComponent.
        when (follow) {
            FollowMode.FREE -> component.cameraMode = CameraMode.NONE
            // Vista dall'alto, nord in alto, che segue la posizione; e da
            // lontano si avvicina (vedi FOLLOW_MIN_ZOOM).
            FollowMode.FOLLOW -> track(
                component,
                CameraMode.TRACKING_GPS_NORTH,
                zoom = MapCatalog.FOLLOW_ZOOM.takeIf { m.cameraPosition.zoom < MapCatalog.FOLLOW_MIN_ZOOM },
                tilt = 0.0,
            )
            // Heading-up con inclinazione fissa e zoom ravvicinato.
            FollowMode.COMPASS -> track(
                component,
                CameraMode.TRACKING_COMPASS,
                zoom = maxOf(m.cameraPosition.zoom, MapCatalog.NAV_ZOOM),
                tilt = MapCatalog.NAV_TILT,
            )
            // Heading-up come la bussola, ma piatta e piu' larga: chi
            // cammina deve vedere dove sta andando, non il marciapiede.
            FollowMode.NAV_CAMMINO -> track(
                component,
                CameraMode.TRACKING_COMPASS,
                zoom = MapCatalog.WALK_ZOOM,
                tilt = 0.0,
            )
        }
    }

    /**
     * Entra in un modo di tracking con zoom e inclinazione, o li aggiorna.
     *
     * `zoomWhileTracking` e `tiltWhileTracking` subito dopo aver cambiato
     * `cameraMode` non fanno niente: MapLibre li ignora finche' la camera
     * sta ancora andando verso la posizione ("ignored because the camera
     * mode is transitioning"), e passare da libero a tracking e' proprio
     * quella transizione. Visto su un telefono vero: all'avvio la mappa si
     * centrava su di te e restava allo zoom della Toscana intera. Quando il
     * modo cambia, zoom e inclinazione vanno DENTRO la transizione; quando
     * resta lo stesso, non c'e' transizione e le API "while tracking"
     * funzionano.
     */
    @SuppressLint("MissingPermission")
    private fun track(
        component: org.maplibre.android.location.LocationComponent,
        mode: Int,
        zoom: Double?,
        tilt: Double,
    ) {
        if (component.cameraMode == mode) {
            component.tiltWhileTracking(tilt)
            zoom?.let { component.zoomWhileTracking(it) }
        } else {
            component.setCameraMode(mode, TRACK_TRANSITION_MS, zoom, null, tilt, null)
        }
    }

    /**
     * Quanto spazio, in fondo, e' coperto da qualcos'altro.
     *
     * E' il trucco della navigazione: il `LocationComponent` rispetta il
     * padding della mappa, quindi spostare il puck in basso e mettere in
     * scena la strada davanti si fa cosi' — **senza** `animateCamera`, che
     * annullerebbe il tracking.
     */
    fun setCameraPadding(bottomPx: Int) {
        wantedBottomPad = bottomPx
        val m = map ?: return
        if (appliedBottomPad == bottomPx) return
        appliedBottomPad = bottomPx
        m.setPadding(0, 0, 0, bottomPx)
    }

    /**
     * Il padding che la UI ha chiesto, e quello che la mappa di adesso ha
     * davvero. Sono due numeri e non uno perche' la richiesta puo' arrivare
     * prima della mappa: la card del viaggio si misura appena compare, e se
     * la MapView si stava ancora creando (dopo un cambio di tema, per
     * esempio) il valore si perdeva e il puck restava sotto la card.
     */
    private var wantedBottomPad = 0
    private var appliedBottomPad = -1

    fun flyTo(lat: Double, lon: Double, zoom: Double) {
        val update = CameraUpdateFactory.newCameraPosition(
            CameraPosition.Builder().target(LatLng(lat, lon)).zoom(zoom).build(),
        )
        val m = map
        if (m == null) {
            pendingCamera = { it.moveCamera(update) }
            return
        }
        pendingCamera = null
        m.animateCamera(update, 900)
    }

    /** Inquadra un riquadro geografico con un margine comodo. */
    fun flyToBounds(minLat: Double, minLon: Double, maxLat: Double, maxLon: Double) {
        val bounds = org.maplibre.android.geometry.LatLngBounds.Builder()
            .include(LatLng(minLat, minLon))
            .include(LatLng(maxLat, maxLon))
            .build()
        val pad = (72 * context.resources.displayMetrics.density).toInt()
        val update = CameraUpdateFactory.newLatLngBounds(bounds, pad)
        val m = map
        if (m == null) {
            pendingCamera = { it.moveCamera(update) }
            return
        }
        pendingCamera = null
        m.animateCamera(update, 900)
    }

    private var highlightedRoute: String? = null
    private var routeStopHashes: Array<String>? = null

    /**
     * La modalita' linea: si accende la tratta scelta e la mappa si pulisce —
     * le altre linee spariscono, le fermate normali pure, e al loro posto
     * compaiono le fermate DELLA linea, visibili anche da lontano. E' la
     * stessa meccanica del tap su un bus vivo.
     */
    fun enterRouteMode(routeIdHashHex: String, stopIdHashes: Array<String>) {
        highlightedRoute = routeIdHashHex
        routeStopHashes = stopIdHashes
        map?.getStyle { applyRouteMode(it) }
    }

    fun exitRouteMode() {
        highlightedRoute = null
        routeStopHashes = null
        map?.getStyle { applyRouteMode(it) }
    }

    val inRouteMode: Boolean get() = highlightedRoute != null

    private fun applyRouteMode(style: Style) {
        val rh = highlightedRoute
        val active = rh != null

        (style.getLayer(MapCatalog.LAYER_LINEA_SEL) as? LineLayer)?.setFilter(
            if (rh == null) {
                Expression.literal(false)
            } else {
                Expression.eq(Expression.get("rh"), Expression.literal(rh))
            },
        )

        // In modalita' linea il resto della rete si toglie di mezzo; il
        // filtro dei chip torna a comandare quando si esce.
        if (active) {
            for (id in arrayOf(MapCatalog.LAYER_LINEE_URBANE, MapCatalog.LAYER_LINEE_EXTRA)) {
                style.getLayer(id)?.setProperties(PropertyFactory.visibility("none"))
            }
        }
        for (id in arrayOf(MapCatalog.LAYER_FERMATE, MapCatalog.LAYER_FERMATE_NOMI)) {
            style.getLayer(id)?.setProperties(
                PropertyFactory.visibility(if (active) "none" else "visible"),
            )
        }
        if (!active) applyFilter(style)

        val stopFilter = routeStopHashes?.let { hashes ->
            Expression.`in`(Expression.get("h"), Expression.literal(hashes as Array<Any>))
        } ?: Expression.literal(false)
        (style.getLayer(MapCatalog.LAYER_FERMATE_LINEA) as? CircleLayer)?.setFilter(stopFilter)
        (style.getLayer(MapCatalog.LAYER_FERMATE_LINEA_NOMI) as? SymbolLayer)?.setFilter(stopFilter)
        applyBusFilter(style)
        // La navigazione ha sempre l'ultima parola sui layer, qualunque sia
        // l'ordine in cui le due modalita' vengono accese: e' l'unica che
        // sa cosa serve DAVVERO in questo momento.
        applyNavMode(style)
    }

    // ------------------------------------------------------ la navigazione

    private var navFocus: NavMapFocus? = null

    /**
     * La modalita' navigazione: piu' stretta della modalita' linea.
     *
     * La modalita' linea sa dire "questa linea intera": andata, ritorno,
     * varianti e tutte le loro fermate. Mentre si viaggia e' ancora troppo —
     * il verso opposto non serve a nessuno, e le fermate prima della salita
     * e dopo la discesa sono fermate di qualcun altro.
     */
    fun enterNavMode(focus: NavMapFocus) {
        navFocus = focus
        map?.getStyle {
            ensureNavLayers(it)
            applyNavMode(it)
        }
    }

    fun exitNavMode() {
        if (navFocus == null) return
        navFocus = null
        navFeatures = null
        map?.getStyle { style ->
            applyNavMode(style)
            // Il resto della rete torna a ubbidire a chi comandava prima:
            // i chip, o la modalita' linea se l'utente ne aveva aperta una.
            applyRouteMode(style)
            applyFilter(style)
            pushPlaceAndJourney(style)
        }
    }

    private fun applyNavMode(style: Style) {
        val nav = navFocus
        val attiva = nav != null

        // La rete: via tutta. Non e' un'attenuazione, e' un'assenza — chi
        // sta viaggiando non deve scegliere niente.
        for (id in arrayOf(MapCatalog.LAYER_LINEE_URBANE, MapCatalog.LAYER_LINEE_EXTRA)) {
            if (attiva) style.getLayer(id)?.setProperties(PropertyFactory.visibility("none"))
        }
        for (id in arrayOf(MapCatalog.LAYER_FERMATE, MapCatalog.LAYER_FERMATE_NOMI)) {
            if (attiva) style.getLayer(id)?.setProperties(PropertyFactory.visibility("none"))
        }

        // I posti salvati: Casa e Lavoro sono i punti con cui ci si orienta
        // sulla regione, non mentre si guarda la propria fermata. In
        // modalita' linea restavano accesi, ed e' sempre stato un difetto.
        style.getLayer(MapCatalog.LAYER_SAVED)?.setProperties(
            PropertyFactory.visibility(if (attiva) "none" else "visible"),
        )

        // La camminata del viaggio scelto e' una retta fra due punti che
        // taglia palazzi e fiumi: si puo' guardare mentre si sceglie, non
        // mentre si cammina davvero.
        style.getLayer(MapCatalog.LAYER_JOURNEY_WALK)?.setProperties(
            PropertyFactory.visibility(if (attiva) "none" else "visible"),
        )

        if (nav != null) {
            // Le linee che vanno bene lo stesso prendono il posto della
            // "linea selezionata": presenti, attenuate, e senza fermate
            // proprie — quelle a schermo sono solo le mie.
            // La mia linea NON sta fra quelle sbiadite: e' gia' disegnata dai
            // layer ft-nav-*, a colori pieni e sul solo pezzo che faro'.
            // Ridisegnarla intera sotto voleva dire rimettere in scena
            // andata, ritorno e varianti — cioe' quello che si e' tolto.
            val utili = if (nav.showUseful) {
                nav.usefulRouteHashes.filter { it != nav.routeHashHex }.toTypedArray()
            } else {
                emptyArray()
            }
            (style.getLayer(MapCatalog.LAYER_LINEA_SEL) as? LineLayer)?.apply {
                setFilter(
                    if (utili.isEmpty()) {
                        Expression.literal(false)
                    } else {
                        Expression.`in`(
                            Expression.get("rh"),
                            Expression.literal(utili as Array<Any>),
                        )
                    },
                )
                setProperties(
                    PropertyFactory.visibility("visible"),
                    PropertyFactory.lineOpacity(MapCatalog.NAV_UTILI_OPACITA),
                )
                minZoom = 6f
            }

            val mie = Expression.`in`(
                Expression.get("h"),
                Expression.literal(nav.stopHashes as Array<Any>),
            )
            (style.getLayer(MapCatalog.LAYER_FERMATE_LINEA) as? CircleLayer)?.setFilter(mie)
            (style.getLayer(MapCatalog.LAYER_FERMATE_LINEA_NOMI) as? SymbolLayer)?.setFilter(mie)
        } else {
            // All'uscita l'opacita' piena torna: la linea selezionata e' un
            // protagonista, le utili non lo erano.
            (style.getLayer(MapCatalog.LAYER_LINEA_SEL) as? LineLayer)
                ?.setProperties(PropertyFactory.lineOpacity(0.95f))
        }
        applyBusFilter(style)
    }
}

/**
 * La MapView dentro Compose, con il ciclo di vita completo — compresi
 * onLowMemory e onSaveInstanceState, che allo spike mancavano.
 *
 * `textureMode` e' acceso: una SurfaceView vive fuori dalla gerarchia che il
 * vetro dell'engine registra, e il glass sopra la mappa campionerebbe il
 * nulla. La TextureView costa qualcosa in piu' e ripaga con il backdrop vero.
 */
@Composable
fun TransitMap(
    controller: TransitMapController,
    modifier: Modifier = Modifier,
    initialCamera: DoubleArray? = null,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val currentController = rememberUpdatedState(controller)
    val holder = remember { arrayOfNulls<MapView>(1) }
    // Il colore che la mappa mostra finche' lo stile non e' arrivato. Quello
    // di MapLibre e' un crema chiaro (#F0E9E1), e col tema scuro l'app si
    // apriva con un lampo chiaro a tutto schermo — di notte, a letto, con lo
    // stile che a rete lenta ci mette qualche secondo. Si prende lo sfondo
    // del tema: il vuoto prima della mappa e' del colore dell'app.
    val sfondo = androidx.compose.material3.MaterialTheme.colorScheme.background
    val sfondoArgb = android.graphics.Color.argb(
        255,
        (sfondo.red * 255).toInt(),
        (sfondo.green * 255).toInt(),
        (sfondo.blue * 255).toInt(),
    )

    AndroidView(
        modifier = modifier,
        factory = { context ->
            val start = initialCamera?.takeIf { it.size >= 5 }
            val options = MapLibreMapOptions.createFromAttributes(context)
                .textureMode(true)
                .foregroundLoadColor(sfondoArgb)
                .camera(
                    CameraPosition.Builder()
                        .target(
                            LatLng(
                                start?.get(0) ?: MapCatalog.HOME_LAT,
                                start?.get(1) ?: MapCatalog.HOME_LON,
                            ),
                        )
                        .zoom(start?.get(2) ?: MapCatalog.HOME_ZOOM)
                        .bearing(start?.get(3) ?: 0.0)
                        .tilt(start?.get(4) ?: 0.0)
                        .build(),
                )
            MapView(context, options).apply {
                holder[0] = this
                // In TextureView MapLibre non aspetta il vsync dello schermo: su
                // schermi a 120 Hz (Tab S9) disegnava >220 fps sprecando CPU. Il
                // limite al refresh massimo dello schermo (F8.26c) allinea il filo
                // di MapLibre allo schermo senza toccare la fluidita' percepita.
                val maxFps = dev.antigravity.fluidengine.map.FluidMapLibreEngine.screenMaximumFps(context)
                if (maxFps > 0) setMaximumFps(maxFps)
                onCreate(null)
                getMapAsync { map -> currentController.value.bind(map) }
            }
        },
    )

    DisposableEffect(lifecycleOwner, appContext) {
        val observer = LifecycleEventObserver { _, event ->
            val view = holder[0] ?: return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_START -> view.onStart()
                Lifecycle.Event.ON_RESUME -> view.onResume()
                Lifecycle.Event.ON_PAUSE -> view.onPause()
                Lifecycle.Event.ON_STOP -> view.onStop()
                Lifecycle.Event.ON_DESTROY -> view.onDestroy()
                else -> Unit
            }
        }
        val memoryCallbacks = object : android.content.ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: android.content.res.Configuration) = Unit
            override fun onLowMemory() {
                holder[0]?.onLowMemory()
            }

            override fun onTrimMemory(level: Int) {
                if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
                    holder[0]?.onLowMemory()
                }
            }
        }
        appContext.registerComponentCallbacks(memoryCallbacks)
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            appContext.unregisterComponentCallbacks(memoryCallbacks)
            // La chiusura completa, non solo onDestroy. La mappa esce di scena
            // anche con l'attivita' ancora viva — basta passare a Oggi — e
            // MapLibre ferma il componente della posizione in onStop: saltarlo
            // lasciava il motore della posizione a consegnare aggiornamenti a
            // una mappa distrutta, e al primo che animava la camera (in
            // "seguimi") l'app si chiudeva con un NullPointerException dentro
            // LocationAnimatorCoordinator. Visto su un Galaxy S25, tre minuti
            // dopo essere passati alle Impostazioni.
            currentController.value.unbind(null)
            holder[0]?.let { vista ->
                val stato = lifecycleOwner.lifecycle.currentState
                if (stato.isAtLeast(Lifecycle.State.RESUMED)) vista.onPause()
                if (stato.isAtLeast(Lifecycle.State.STARTED)) vista.onStop()
                vista.onDestroy()
            }
            holder[0] = null
        }
    }
}

/** La durata della transizione verso la posizione: quella di MapLibre di serie. */
private const val TRACK_TRANSITION_MS = 750L
