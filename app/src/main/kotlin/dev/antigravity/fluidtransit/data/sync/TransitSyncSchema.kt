package dev.antigravity.fluidtransit.data.sync

import dev.antigravity.fluidengine.sync.SyncDocument
import dev.antigravity.fluidengine.sync.SyncEditor
import dev.antigravity.fluidengine.sync.SyncSpaceId
import dev.antigravity.fluidtransit.data.favorites.Favorites
import dev.antigravity.fluidtransit.data.places.SavedPlaces
import dev.antigravity.fluidtransit.data.routines.Routines
import java.security.MessageDigest
import java.util.Locale

/**
 * Schema delle quattro raccolte sincronizzate E2E di Fluid Transit (D-03):
 * - `transit.stops`: fermate stellate
 * - `transit.routes`: linee stellate
 * - `transit.places`: posti salvati locali (distinto dalla raccolta `places` riservata a Pampa Store)
 * - `transit.routines`: routine ricorrenti (solo configurazione, mai consigli effimeri locali)
 *
 * Escluse per scelta esplicita (D-03): le ricerche recenti restano solo su questo dispositivo.
 * Nessun nome raccolta o id riga contiene `|` (vincolo R2 di `PampaLabels.recordAad`).
 * Le rimozioni usano `active = false` cifrato invece di tombstones in chiaro di `SyncSpace.delete`,
 * cosi' togliere e rimettere una stella sulla stessa fermata/linea o usare Annulla (F8.106)
 * continua a sincronizzarsi senza rimanere bloccato in modo irreversibile, e il relay puo'
 * rifiutare qualunque tombstone non cifrata (protezione M12).
 *
 * I posti salvati usano una chiave canonica derivata dall'etichetta normalizzata (`place_<sha256>`),
 * coerente con la regola di [SavedPlaces] («un'etichetta esiste una volta sola»): due dispositivi
 * che creano «Casa» offline convergono su un unico record invece di lasciare duplicati che
 * riemergerebbero alla rimozione.
 */
object TransitSyncSchema {
    val SpaceStops = SyncSpaceId("transit.stops")
    val SpaceRoutes = SyncSpaceId("transit.routes")
    val SpacePlaces = SyncSpaceId("transit.places")
    val SpaceRoutines = SyncSpaceId("transit.routines")

    val AllSpaces: List<SyncSpaceId> = listOf(SpaceStops, SpaceRoutes, SpacePlaces, SpaceRoutines)

    private val SAFE_ID = Regex("[A-Za-z0-9._-]{1,128}")

    fun spaceLabelItalian(space: SyncSpaceId): String = when (space) {
        SpaceStops -> "Fermate preferite"
        SpaceRoutes -> "Linee preferite"
        SpacePlaces -> "Posti salvati"
        SpaceRoutines -> "Routine"
        else -> space.value
    }

    fun isSafeRecordId(id: String): Boolean = '|' !in id && SAFE_ID.matches(id)

    fun stopRecordId(idHashHex: String): String? {
        val clean = idHashHex.trim().lowercase(Locale.US)
        return clean.takeIf(::isSafeRecordId)
    }

    fun routeRecordId(idHashHex: String): String? {
        val clean = idHashHex.trim().lowercase(Locale.US)
        return clean.takeIf(::isSafeRecordId)
    }

    fun normalizePlaceLabel(label: String): String =
        label.trim().lowercase(Locale.ITALY)

    /** Identificativo stabile per etichetta normalizzata (16 byte hex di SHA-256, mai PII in chiaro sul relay). */
    fun placeRecordIdForLabel(label: String): String {
        val normalized = normalizePlaceLabel(label).ifEmpty { "posto salvato" }
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        val hex = StringBuilder(32)
        for (i in 0 until 16) {
            val b = digest[i].toInt() and 0xFF
            hex.append(HEX_CHARS[b ushr 4])
            hex.append(HEX_CHARS[b and 0x0F])
        }
        return "place_$hex"
    }

    fun routineRecordId(id: Long): String = "routine_$id"

    private const val HEX_CHARS = "0123456789abcdef"

    fun SyncEditor.writeStop(stop: Favorites.Stop) {
        bool("active", true)
        text("hash", stop.idHashHex.trim().lowercase(Locale.US))
        text("name", stop.name)
    }

    fun SyncEditor.writeInactive() {
        bool("active", false)
    }

    fun SyncEditor.writeRoute(route: Favorites.Route) {
        bool("active", true)
        text("hash", route.idHashHex.trim().lowercase(Locale.US))
        text("shortName", route.shortName)
        integer("colorRgb", route.colorRgb.toLong())
    }

    fun SyncEditor.writePlace(entry: SavedPlaces.Entry) {
        bool("active", true)
        integer("id", entry.id)
        text("label", entry.label)
        real("lat", entry.lat)
        real("lon", entry.lon)
    }

    fun SyncEditor.writeRoutine(routine: Routines.Routine) {
        bool("active", true)
        integer("id", routine.id)
        text("label", routine.label)
        real("fromLat", routine.fromLat)
        real("fromLon", routine.fromLon)
        real("toLat", routine.toLat)
        real("toLon", routine.toLon)
        text("toName", routine.toName)
        text("days", routine.days.sorted().joinToString(","))
        text("anchor", routine.anchor)
        integer("anchorMinutes", routine.anchorMinutes.toLong())
        bool("enabled", routine.enabled)
    }

    fun readStop(recordId: String, doc: SyncDocument): Favorites.Stop? {
        if (doc.isDeleted || doc.bool("active") != true) return null
        val hash = doc.text("hash")?.trim()?.takeIf { it.isNotEmpty() } ?: recordId
        val name = doc.text("name") ?: ""
        return Favorites.Stop(hash, name)
    }

    fun readRoute(recordId: String, doc: SyncDocument): Favorites.Route? {
        if (doc.isDeleted || doc.bool("active") != true) return null
        val hash = doc.text("hash")?.trim()?.takeIf { it.isNotEmpty() } ?: recordId
        val shortName = doc.text("shortName") ?: ""
        val colorRgb = (doc.integer("colorRgb") ?: 0L).toInt()
        return Favorites.Route(hash, shortName, colorRgb)
    }

    fun readPlace(doc: SyncDocument): SavedPlaces.Entry? {
        if (doc.isDeleted || doc.bool("active") != true) return null
        val id = doc.integer("id") ?: return null
        val label = doc.text("label")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val lat = doc.real("lat") ?: return null
        val lon = doc.real("lon") ?: return null
        if (!lat.isFinite() || !lon.isFinite()) return null
        return SavedPlaces.Entry(id = id, label = label, lat = lat, lon = lon)
    }

    fun readRoutine(
        doc: SyncDocument,
        localById: Map<Long, Routines.Routine>,
    ): Routines.Routine? {
        if (doc.isDeleted || doc.bool("active") != true) return null
        val id = doc.integer("id") ?: return null
        val label = doc.text("label") ?: ""
        val fromLat = doc.real("fromLat") ?: return null
        val fromLon = doc.real("fromLon") ?: return null
        val toLat = doc.real("toLat") ?: return null
        val toLon = doc.real("toLon") ?: return null
        if (!fromLat.isFinite() || !fromLon.isFinite() || !toLat.isFinite() || !toLon.isFinite()) return null
        val toName = doc.text("toName") ?: ""
        val days = doc.text("days")
            ?.split(',')
            ?.mapNotNull { it.trim().toIntOrNull() }
            ?.filter { it in 1..7 }
            ?.toSet()
            ?: emptySet()
        val anchor = doc.text("anchor")?.takeIf { it == "arrive" || it == "depart" } ?: "arrive"
        val anchorMinutes = (doc.integer("anchorMinutes") ?: return null).toInt().coerceIn(0, 24 * 60)
        val enabled = doc.bool("enabled") ?: true
        val existing = localById[id]
        // Conserva l'ultimo consiglio calcolato su questo telefono solo se la definizione
        // strutturale della routine (giorni, ora, percorso, stato) non e' cambiata.
        val keepAdvice = existing != null &&
            existing.fromLat == fromLat &&
            existing.fromLon == fromLon &&
            existing.toLat == toLat &&
            existing.toLon == toLon &&
            existing.days == days &&
            existing.anchor == anchor &&
            existing.anchorMinutes == anchorMinutes &&
            existing.enabled == enabled
        return Routines.Routine(
            id = id,
            label = label,
            fromLat = fromLat,
            fromLon = fromLon,
            toLat = toLat,
            toLon = toLon,
            toName = toName,
            days = days,
            anchor = anchor,
            anchorMinutes = anchorMinutes,
            enabled = enabled,
            lastAdviceEpoch = if (keepAdvice) existing.lastAdviceEpoch else 0L,
            lastAdviceText = if (keepAdvice) existing.lastAdviceText else "",
            lastComputeEpoch = if (keepAdvice) existing.lastComputeEpoch else 0L,
            coverageNote = if (keepAdvice) existing.coverageNote else "",
        )
    }
}
