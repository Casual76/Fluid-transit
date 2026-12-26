package dev.antigravity.fluidtransit.data.account

import android.content.Intent
import dev.antigravity.fluidengine.account.Place
import dev.antigravity.fluidengine.account.PlacesAccess
import dev.antigravity.fluidengine.account.PlacesResult
import dev.antigravity.fluidtransit.data.places.SavedPlaces
import dev.antigravity.fluidtransit.routing.BundleReader
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Un posto salvato mostrato in Preferiti, Ricerca e Aria: puo' venire
 * dall'archivio locale dell'app (`fromAccount = false`) oppure dai luoghi
 * condivisi dell'Account Pampa (`fromAccount = true`, es. Casa, Lavoro, Scuola).
 */
data class MergedSavedPlace(
    val id: Long,
    val label: String,
    val lat: Double,
    val lon: Double,
    val address: String? = null,
    val fromAccount: Boolean = false,
)

/**
 * Unisce i posti locali con quelli condivisi di Pampa Store senza doppioni:
 * stesso nome nello stesso punto e' lo stesso posto, e vince quello locale. I
 * luoghi dell'account compaiono in coda con [MergedSavedPlace.fromAccount] =
 * true e un id negativo deterministico che non collide mai con i timestamp
 * positivi di [SavedPlaces].
 *
 * Fino alla 2.0.1 bastava il nome uguale: la Casa dell'account spariva dalla
 * mappa se qui ce n'era un'altra, anche dall'altra parte della citta', e niente
 * diceva perche'. Due posti diversi si vedono tutti e due (Alessio, 26/12/2026).
 */
fun mergePlacesWithShared(
    local: List<SavedPlaces.Entry>,
    shared: List<Place>,
): List<MergedSavedPlace> {
    val out = ArrayList<MergedSavedPlace>(local.size + shared.size)
    val seen = HashMap<String, MutableList<Pair<Double, Double>>>(local.size + shared.size)
    for (entry in local) {
        seen.getOrPut(labelKey(entry.label)) { ArrayList(2) } += entry.lat to entry.lon
        out += MergedSavedPlace(
            id = entry.id,
            label = entry.label,
            lat = entry.lat,
            lon = entry.lon,
            address = null,
            fromAccount = false,
        )
    }
    for (place in shared) {
        val label = displayLabelForSharedPlace(place)
        if (label.isEmpty()) continue
        if (!place.latitude.isFinite() || !place.longitude.isFinite()) continue
        if (place.latitude == 0.0 && place.longitude == 0.0) continue
        val omonimi = seen.getOrPut(labelKey(label)) { ArrayList(2) }
        if (omonimi.any { (lat, lon) ->
                BundleReader.haversine(lat, lon, place.latitude, place.longitude) <= SAME_ACCOUNT_PLACE_M
            }
        ) {
            continue
        }
        omonimi += place.latitude to place.longitude
        out += MergedSavedPlace(
            id = -((place.id.hashCode().toLong() and 0x7FFF_FFFFL) + 1L),
            label = label,
            lat = place.latitude,
            lon = place.longitude,
            address = place.address?.trim()?.takeIf { it.isNotEmpty() },
            fromAccount = true,
        )
    }
    return out
}

/** Entro qui lo stesso nome e' lo stesso posto: nessuno segna due volte Casa sullo stesso portone. */
private const val SAME_ACCOUNT_PLACE_M = 250.0

private fun labelKey(label: String): String = label.trim().lowercase(Locale.ITALY)

private fun displayLabelForSharedPlace(place: Place): String {
    val trimmed = place.name.trim()
    if (trimmed.isNotEmpty()) return trimmed
    return when (place.kind.lowercase(Locale.US)) {
        Place.HOME -> "Casa"
        Place.WORK -> "Lavoro"
        Place.SCHOOL -> "Scuola"
        else -> ""
    }
}

/** Com'e' andato il salvataggio di un posto fra i luoghi dell'Account Pampa. */
enum class AccountPlaceSave { SAVED, NOT_ALLOWED, NO_STORE }

/**
 * Se ha senso proporre di salvare un posto anche nell'Account Pampa.
 *
 * Con l'account chiuso al pubblico non si nomina, nemmeno a chi in Pampa Store
 * un permesso l'ha gia' dato: i luoghi dello Store funzionano anche senza
 * account (R39.4). Chi e' dentro ha [accountVisible] sempre vero.
 */
fun offersAccountSave(access: PlacesAccess, accountVisible: Boolean): Boolean =
    accountVisible && access != PlacesAccess.NEVER && access != PlacesAccess.NO_STORE

/**
 * Il luogo comune da scrivere per un posto salvato qui.
 *
 * Un nome gia' usato nell'account si sposta e tiene il suo id, come fa
 * [SavedPlaces.add] con quelli locali: con un id nuovo l'utente si troverebbe
 * due Case in tutte le app Pampa.
 */
internal fun accountPlaceFor(
    existing: List<Place>,
    label: String,
    lat: Double,
    lon: Double,
    address: String?,
    newId: () -> String = { UUID.randomUUID().toString() },
): Place {
    val name = label.trim()
    val same = existing.firstOrNull { labelKey(displayLabelForSharedPlace(it)) == labelKey(name) }
    val kind = when (labelKey(name)) {
        "casa" -> Place.HOME
        "lavoro" -> Place.WORK
        "scuola" -> Place.SCHOOL
        else -> same?.kind ?: Place.OTHER
    }
    return Place(
        id = same?.id ?: newId(),
        name = name,
        kind = kind,
        latitude = lat,
        longitude = lon,
        address = address?.trim()?.takeIf { it.isNotEmpty() },
    )
}

/**
 * Osserva i luoghi condivisi dell'Account Pampa (F10.8, scelta B8: permesso
 * chiesto solo esplicitamente tramite [requestIntent] + `StartActivityForResult`,
 * mai ripetuto dopo un rifiuto).
 *
 * Ogni volta che il permesso viene revocato (`DENIED`, `NEVER`, `NO_STORE`,
 * `NOT_ASKED`), la cache in memoria viene svuotata subito: [allowedPlaces]
 * restituisce sempre lista vuota senza permesso attivo.
 */
class TransitSharedPlaces(
    private val gateway: TransitAccountGateway,
    private val scope: CoroutineScope,
) {
    private val _places = MutableStateFlow<List<Place>>(emptyList())
    val places: StateFlow<List<Place>> = _places.asStateFlow()

    private val _access = MutableStateFlow(PlacesAccess.NO_STORE)
    val access: StateFlow<PlacesAccess> = _access.asStateFlow()

    @Volatile
    private var started = false

    /**
     * Quante uscite da remoto ci sono state. Una risposta dello Store chiesta
     * prima dell'uscita e arrivata dopo rimetterebbe permesso e luoghi appena
     * cancellati, e un salvataggio a meta' direbbe «salvato».
     */
    private val wipes = AtomicInteger(0)

    /** Due «Palestra» salvate di fila devono vedersi, o diventano due luoghi. */
    private val saving = Mutex()

    fun hasReadPermission(current: PlacesAccess = _access.value): Boolean =
        current == PlacesAccess.READ || current == PlacesAccess.READ_WRITE

    /** Restituisce i luoghi condivisi SOLO se il permesso corrente e' attivo. */
    fun allowedPlaces(): List<Place> = if (hasReadPermission()) _places.value else emptyList()

    fun start() {
        if (started) return
        started = true
        scope.launch {
            refreshAccess()
        }
        scope.launch {
            gateway.places().collect { result ->
                val before = wipes.get()
                val currentAccess = runCatching { gateway.placesAccess() }.getOrDefault(PlacesAccess.NO_STORE)
                if (before != wipes.get()) return@collect
                _access.value = currentAccess
                _places.value = if (hasReadPermission(currentAccess) && result is PlacesResult.Ok) {
                    result.places
                } else {
                    emptyList()
                }
            }
        }
        scope.launch {
            gateway.state.collect {
                refreshAccess()
            }
        }
    }

    /**
     * Rilegge il permesso corrente dallo Store e svuota immediatamente la cache
     * dei luoghi se il permesso non e' piu' concesso.
     */
    suspend fun refreshAccess(): PlacesAccess {
        val before = wipes.get()
        val current = runCatching { gateway.placesAccess() }.getOrDefault(PlacesAccess.NO_STORE)
        if (before != wipes.get()) return PlacesAccess.NO_STORE
        _access.value = current
        if (!hasReadPermission(current)) {
            _places.value = emptyList()
        }
        return current
    }

    fun refreshAccessAsync() {
        scope.launch { refreshAccess() }
    }

    /**
     * Scrive un posto fra i luoghi dell'Account Pampa.
     *
     * Gira nello scope dell'app: chi salva e ruota il telefono, o cambia
     * scheda, non deve lasciare la scrittura a meta'. Il permesso si rilegge
     * adesso e non si prende da [access]: puo' essere stato tolto in Pampa
     * Store con la scheda aperta.
     */
    suspend fun save(label: String, lat: Double, lon: Double, address: String?): AccountPlaceSave =
        scope.async { saving.withLock { write(label, lat, lon, address) } }.await()

    private suspend fun write(label: String, lat: Double, lon: Double, address: String?): AccountPlaceSave {
        val before = wipes.get()
        when (refreshAccess()) {
            PlacesAccess.READ_WRITE -> Unit
            PlacesAccess.NO_STORE -> return AccountPlaceSave.NO_STORE
            else -> return AccountPlaceSave.NOT_ALLOWED
        }
        // L'elenco si rilegge: con quello in memoria ancora vuoto, una Casa che
        // c'e' gia' sembrerebbe nuova e ne nascerebbe una seconda.
        val existing = when (val now = runCatching { gateway.places().first() }.getOrNull()) {
            is PlacesResult.Ok -> now.places
            PlacesResult.NotAllowed -> return AccountPlaceSave.NOT_ALLOWED
            PlacesResult.NoStore, null -> return AccountPlaceSave.NO_STORE
        }
        if (before != wipes.get()) return AccountPlaceSave.NOT_ALLOWED
        val result = runCatching {
            gateway.putPlace(accountPlaceFor(existing, label, lat, lon, address))
        }.getOrDefault(PlacesResult.NoStore)
        if (before != wipes.get()) return AccountPlaceSave.NOT_ALLOWED
        return when (result) {
            is PlacesResult.Ok -> {
                // Lo Store avvisa anche noi, ma un attimo dopo: senza, il
                // posto appena salvato non sarebbe ancora sulla mappa.
                if (hasReadPermission()) _places.value = result.places
                AccountPlaceSave.SAVED
            }
            PlacesResult.NotAllowed -> AccountPlaceSave.NOT_ALLOWED
            PlacesResult.NoStore -> AccountPlaceSave.NO_STORE
        }
    }

    fun requestIntent(write: Boolean = false): Intent? = gateway.placesRequestIntent(write)

    fun clearOnWipe() {
        wipes.incrementAndGet()
        _places.value = emptyList()
        _access.value = PlacesAccess.NO_STORE
    }
}
