package dev.antigravity.fluidtransit.data.account

import android.content.Intent
import dev.antigravity.fluidengine.account.Place
import dev.antigravity.fluidengine.account.PlacesAccess
import dev.antigravity.fluidengine.account.PlacesResult
import dev.antigravity.fluidtransit.data.places.SavedPlaces
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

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
 * un'etichetta gia' salvata localmente in Fluid Transit vince su quella
 * condivisa, mentre i luoghi dell'account con etichetta distinta compaiono in
 * coda con [MergedSavedPlace.fromAccount] = true e un id negativo deterministico
 * che non collide mai con i timestamp positivi di [SavedPlaces].
 */
fun mergePlacesWithShared(
    local: List<SavedPlaces.Entry>,
    shared: List<Place>,
): List<MergedSavedPlace> {
    val out = ArrayList<MergedSavedPlace>(local.size + shared.size)
    val seenLabels = HashSet<String>(local.size + shared.size)
    for (entry in local) {
        val norm = entry.label.trim().lowercase(Locale.ITALY)
        seenLabels += norm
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
        val norm = label.lowercase(Locale.ITALY)
        if (!seenLabels.add(norm)) continue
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
                val currentAccess = runCatching { gateway.placesAccess() }.getOrDefault(PlacesAccess.NO_STORE)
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
        val current = runCatching { gateway.placesAccess() }.getOrDefault(PlacesAccess.NO_STORE)
        _access.value = current
        if (!hasReadPermission(current)) {
            _places.value = emptyList()
        }
        return current
    }

    fun refreshAccessAsync() {
        scope.launch { refreshAccess() }
    }

    fun requestIntent(write: Boolean = false): Intent? = gateway.placesRequestIntent(write)

    fun clearOnWipe() {
        _places.value = emptyList()
        _access.value = PlacesAccess.NO_STORE
    }
}
