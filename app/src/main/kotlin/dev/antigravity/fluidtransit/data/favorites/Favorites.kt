package dev.antigravity.fluidtransit.data.favorites

import android.content.Context
import dev.antigravity.fluidtransit.data.store.JsonArchive
import dev.antigravity.fluidtransit.data.store.SaveResult
import dev.antigravity.fluidtransit.data.store.afterWrite
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Le fermate e le linee stellate. Chiavi = hash degli id GTFS, come i
 * preferiti devono essere: stabili fra i bundle, al contrario degli indici
 * che ogni notte cambiano. Il nome si salva accanto come ripiego per quando
 * il bundle non e' pronto (widget, avvii freddi).
 *
 * JSON su file come gli altri archivi utente; [version] scatta a ogni
 * modifica cosi' la UI si ricompone senza rileggere il disco a ogni frame.
 */
class Favorites(file: File) {

    /**
     * Il costruttore di tutti i giorni.
     *
     * Quello sopra prende il file e basta: e' cio' che permette di provare
     * questo archivio senza un telefono. Le stelle sono l'unica cosa in
     * quest'app che l'utente ha creato a mano, e finora non c'era una riga di
     * prova che dicesse che sopravvivono a un giro di scrittura e rilettura.
     */
    constructor(context: Context) : this(File(context.filesDir, "favorites.json"))

    class Stop(val idHashHex: String, val name: String)
    class Route(val idHashHex: String, val shortName: String, val colorRgb: Int)

    /** Mutazione locale emessa solo dopo una scrittura riuscita su disco (ponte verso engine-sync). */
    sealed interface Mutation {
        class StopAdded(val stop: Stop) : Mutation
        class StopRemoved(val idHashHex: String) : Mutation
        class RouteAdded(val route: Route) : Mutation
        class RouteRemoved(val idHashHex: String) : Mutation
    }

    @Volatile
    var onMutation: ((Mutation) -> Unit)? = null

    val version = MutableStateFlow(0)

    /**
     * L'ultimo contenuto letto dal disco.
     *
     * Ogni `stops()`, `routes()` e `isStopFavorite()` apriva il file e ne
     * rifaceva il parse JSON — sul thread della UI, dentro le righe di una
     * lista. Una scheda Oggi con sei fermate stellate lo faceva una decina di
     * volte per composizione, per un contenuto che cambia solo quando sei tu
     * a toccare una stella. Il file resta la verita'; questa e' la sua copia,
     * e si butta a ogni scrittura.
     */
    @Volatile
    private var cache: Pair<List<Stop>, List<Route>>? = null

    fun stops(): List<Stop> = load().first
    fun routes(): List<Route> = load().second

    fun isStopFavorite(idHashHex: String): Boolean = stops().any { it.idHashHex == idHashHex }
    fun isRouteFavorite(idHashHex: String): Boolean = routes().any { it.idHashHex == idHashHex }

    fun toggleStop(idHashHex: String, name: String): SaveResult =
        changeStop(idHashHex, Stop(idHashHex, name))

    fun removeStop(idHashHex: String): SaveResult = changeStop(idHashHex, null)

    @Synchronized
    private fun changeStop(idHashHex: String, candidate: Stop?): SaveResult {
        val before = readFromDisk() ?: return SaveResult.READ_FAILED
        val (s, r) = before.value
        val without = s.filter { it.idHashHex != idHashHex }
        val adding = without.size == s.size
        // Se la voce e' gia' sparita, "Rimuovi" non deve rimetterla.
        val next = if (adding) s + (candidate ?: return SaveResult.UNCHANGED) else without
        return afterWrite(write(before, next, r)) {
            onMutation?.invoke(if (adding) Mutation.StopAdded(next.last()) else Mutation.StopRemoved(idHashHex))
        }
    }

    /**
     * Aggiunge la fermata nella posizione originale (o in fondo) solo se non e'
     * gia' presente: idempotente per l'Undo in-app (F8.106).
     */
    @Synchronized
    fun addStop(stop: Stop, index: Int = Int.MAX_VALUE): SaveResult {
        val before = readFromDisk() ?: return SaveResult.READ_FAILED
        val (s, r) = before.value
        if (s.any { it.idHashHex == stop.idHashHex }) return SaveResult.UNCHANGED
        val at = index.coerceIn(0, s.size)
        val updated = s.toMutableList().apply { add(at, stop) }
        return afterWrite(write(before, updated, r)) {
            onMutation?.invoke(Mutation.StopAdded(stop))
        }
    }

    fun toggleRoute(idHashHex: String, shortName: String, colorRgb: Int): SaveResult =
        changeRoute(idHashHex, Route(idHashHex, shortName, colorRgb))

    fun removeRoute(idHashHex: String): SaveResult = changeRoute(idHashHex, null)

    @Synchronized
    private fun changeRoute(idHashHex: String, candidate: Route?): SaveResult {
        val before = readFromDisk() ?: return SaveResult.READ_FAILED
        val (s, r) = before.value
        val without = r.filter { it.idHashHex != idHashHex }
        val adding = without.size == r.size
        val next = if (adding) r + (candidate ?: return SaveResult.UNCHANGED) else without
        return afterWrite(write(before, s, next)) {
            onMutation?.invoke(if (adding) Mutation.RouteAdded(next.last()) else Mutation.RouteRemoved(idHashHex))
        }
    }

    /**
     * Aggiunge la linea nella posizione originale (o in fondo) solo se non e'
     * gia' presente: idempotente per l'Undo in-app (F8.106).
     */
    @Synchronized
    fun addRoute(route: Route, index: Int = Int.MAX_VALUE): SaveResult {
        val before = readFromDisk() ?: return SaveResult.READ_FAILED
        val (s, r) = before.value
        if (r.any { it.idHashHex == route.idHashHex }) return SaveResult.UNCHANGED
        val at = index.coerceIn(0, r.size)
        val updated = r.toMutableList().apply { add(at, route) }
        return afterWrite(write(before, s, updated)) {
            onMutation?.invoke(Mutation.RouteAdded(route))
        }
    }

    /**
     * Sostituisce l'intero elenco senza generare mutazioni verso la sincronizzazione
     * (usato per applicare lo stato remoto di engine-sync, ripristinare un backup o
     * pulire le copie locali su uscita da remoto `onWiped`). Falso se non si e' salvato.
     */
    @Synchronized
    fun replaceAll(stops: List<Stop>, routes: List<Route>): Boolean {
        val before = readFromDisk() ?: return false
        return write(before, stops, routes)
    }

    @Synchronized
    fun clear(): Boolean = write(archive.nothing, emptyList(), emptyList()) && archive.removeCopies()

    /**
     * Come [clear], ma se il disco e' pieno e il file vuoto non si scrive toglie il file: cancellare
     * riesce anche li'. Per l'uscita da remoto, che non ha un secondo tentativo.
     */
    @Synchronized
    fun wipe(): Boolean = clear() || archive.wipe().also { cache = null; version.value++ }

    private val archive = JsonArchive(file, emptyList<Stop>() to emptyList<Route>()) { json ->
        val o = JSONObject(json)
        val stops = rows(o.optJSONArray("stops")) { e ->
            Stop(e.requiredString("h"), e.optString("n"))
        }
        val routes = rows(o.optJSONArray("routes")) { e ->
            Route(e.requiredString("h"), e.optString("n"), e.optInt("c"))
        }
        stops to routes
    }

    val readable: Boolean get() = archive.readable

    private fun load(): Pair<List<Stop>, List<Route>> =
        cache ?: synchronized(this) {
            cache ?: readFromDisk()?.value ?: archive.empty
        }

    // La copia serve alla UI. Prima di scrivere si controlla sempre il file
    // che si sta per sostituire, anche se la UI l'aveva gia' letto.
    private fun readFromDisk() = archive.read().also { cache = it?.value }

    private fun write(before: JsonArchive.Read<*>, stops: List<Stop>, routes: List<Route>): Boolean {
        val scritto = runCatching {
            val o = JSONObject()
            o.put("stops", JSONArray().apply {
                stops.forEach { put(JSONObject().put("h", it.idHashHex).put("n", it.name)) }
            })
            o.put("routes", JSONArray().apply {
                routes.forEach {
                    put(JSONObject().put("h", it.idHashHex).put("n", it.shortName).put("c", it.colorRgb))
                }
            })
            archive.write(before, o.toString())
        }.getOrDefault(false)
        // Se non si e' scritto niente, la copia in memoria non deve dire il
        // contrario: la stella tornerebbe indietro al riavvio, e nel
        // frattempo l'app avrebbe fatto finta di aver salvato.
        if (scritto) cache = stops to routes else cache = null
        version.value++
        return scritto
    }
}
