package dev.antigravity.fluidtransit.data.sync

import dev.antigravity.fluidengine.account.backup.BackupFile
import dev.antigravity.fluidengine.account.backup.BackupPackage
import dev.antigravity.fluidengine.account.backup.PampaBackupSource
import dev.antigravity.fluidtransit.data.favorites.Favorites
import dev.antigravity.fluidtransit.data.nav.TravelMode
import dev.antigravity.fluidtransit.data.places.SavedPlaces
import dev.antigravity.fluidtransit.data.routines.Routines
import org.json.JSONArray
import org.json.JSONObject

/** Un archivio locale non si e' salvato: il ripristino non e' avvenuto. */
class LocalStoreWriteException(store: String) : RuntimeException("archivio locale non salvato: $store")

/**
 * Sorgente di backup cifrato dell'app per l'Account Pampa ([PampaBackupSource], D-03).
 *
 * Esporta solo i dati piccoli dell'utente in JSON deterministico (ordinati per chiave,
 * cosi' `PampaBackupFormat.fingerprint` rileva subito se nulla e' cambiato):
 * - fermate e linee preferite (`favorites.json`)
 * - posti salvati (`saved-places.json`)
 * - routine ricorrenti senza i consigli effimeri (`routines.json`)
 * - preferenza del modo viaggio (`preferences.json`)
 *
 * Esclusi per contratto: bundle GTFS, file luoghi.bin, ricerche recenti, token e credenziali.
 */
class TransitBackupSource(
    private val favorites: Favorites,
    private val savedPlaces: SavedPlaces,
    private val routines: Routines,
    private val readTravelMode: () -> TravelMode,
    private val writeTravelMode: (TravelMode) -> Unit,
    private val onRestored: suspend () -> Unit = {},
) : PampaBackupSource {

    override val schema: Int = SCHEMA_VERSION

    override suspend fun collect(): List<BackupFile> = listOf(
        BackupFile(FILE_FAVORITES, encodeFavorites().toByteArray(Charsets.UTF_8)),
        BackupFile(FILE_PLACES, encodePlaces().toByteArray(Charsets.UTF_8)),
        BackupFile(FILE_ROUTINES, encodeRoutines().toByteArray(Charsets.UTF_8)),
        BackupFile(FILE_PREFERENCES, encodePreferences().toByteArray(Charsets.UTF_8)),
    )

    /**
     * Si ferma alla prima scrittura non riuscita (disco pieno): andare avanti vorrebbe dire dichiarare
     * ripristinato un backup che non c'e', e mandare agli altri telefoni gli archivi rimasti indietro.
     * Rimettere a posto quelli gia' sostituiti tocca a `TransitSyncCoordinator.restoreUnderLock`.
     */
    override suspend fun restore(backup: BackupPackage) {
        restoreStores(backup)
        restorePreferences(backup)
    }

    /** I soli archivi sincronizzati, quelli che un ripristino non riuscito deve poter annullare. */
    internal fun restoreStores(backup: BackupPackage) {
        if (backup.schema < 1) return

        backup.file(FILE_FAVORITES)?.let { file ->
            decodeFavorites(file.bytes.toString(Charsets.UTF_8))?.let { (stops, routes) ->
                if (!favorites.replaceAll(stops, routes)) throw LocalStoreWriteException(FILE_FAVORITES)
            }
        }
        backup.file(FILE_PLACES)?.let { file ->
            decodePlaces(file.bytes.toString(Charsets.UTF_8))?.let { entries ->
                if (!savedPlaces.replaceAll(entries)) throw LocalStoreWriteException(FILE_PLACES)
            }
        }
        backup.file(FILE_ROUTINES)?.let { file ->
            decodeRoutines(file.bytes.toString(Charsets.UTF_8))?.let { list ->
                if (!routines.replaceAll(list)) throw LocalStoreWriteException(FILE_ROUTINES)
            }
        }
    }

    /** Le preferenze, che non passano dalla sincronizzazione: solo a ripristino riuscito. */
    internal suspend fun restorePreferences(backup: BackupPackage) {
        if (backup.schema < 1) return
        backup.file(FILE_PREFERENCES)?.let { file ->
            decodeTravelMode(file.bytes.toString(Charsets.UTF_8))?.let(writeTravelMode)
        }
        onRestored()
    }

    private fun encodeFavorites(): String {
        val stops = favorites.stops().sortedBy { it.idHashHex }
        val routes = favorites.routes().sortedBy { it.idHashHex }
        return JSONObject()
            .put(
                "stops",
                JSONArray().apply {
                    stops.forEach { put(JSONObject().put("h", it.idHashHex).put("n", it.name)) }
                },
            )
            .put(
                "routes",
                JSONArray().apply {
                    routes.forEach {
                        put(JSONObject().put("h", it.idHashHex).put("n", it.shortName).put("c", it.colorRgb))
                    }
                },
            )
            .toString()
    }

    private fun decodeFavorites(text: String): Pair<List<Favorites.Stop>, List<Favorites.Route>>? = runCatching {
        val root = JSONObject(text)
        val stops = root.optJSONArray("stops")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val h = o.optString("h").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                Favorites.Stop(h, o.optString("n"))
            }
        }.orEmpty()
        val routes = root.optJSONArray("routes")?.let { arr ->
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val h = o.optString("h").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                Favorites.Route(h, o.optString("n"), o.optInt("c"))
            }
        }.orEmpty()
        stops to routes
    }.getOrNull()

    private fun encodePlaces(): String {
        val sorted = savedPlaces.load().sortedBy { it.id }
        return JSONArray().apply {
            for (e in sorted) {
                put(
                    JSONObject()
                        .put("id", e.id)
                        .put("label", e.label)
                        .put("lat", e.lat)
                        .put("lon", e.lon),
                )
            }
        }.toString()
    }

    private fun decodePlaces(text: String): List<SavedPlaces.Entry>? = runCatching {
        val arr = JSONArray(text)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val label = o.optString("label").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val lat = o.optDouble("lat", Double.NaN)
            val lon = o.optDouble("lon", Double.NaN)
            if (!lat.isFinite() || !lon.isFinite()) return@mapNotNull null
            SavedPlaces.Entry(id = o.getLong("id"), label = label, lat = lat, lon = lon)
        }
    }.getOrNull()

    private fun encodeRoutines(): String {
        val sorted = routines.list().sortedBy { it.id }
        return JSONArray().apply {
            for (r in sorted) {
                put(
                    JSONObject()
                        .put("id", r.id)
                        .put("label", r.label)
                        .put("fromLat", r.fromLat)
                        .put("fromLon", r.fromLon)
                        .put("toLat", r.toLat)
                        .put("toLon", r.toLon)
                        .put("toName", r.toName)
                        .put("days", JSONArray().apply { r.days.sorted().forEach { put(it) } })
                        .put("anchor", r.anchor)
                        .put("anchorMinutes", r.anchorMinutes)
                        .put("enabled", r.enabled),
                )
            }
        }.toString()
    }

    private fun decodeRoutines(text: String): List<Routines.Routine>? = runCatching {
        val arr = JSONArray(text)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val fromLat = o.optDouble("fromLat", Double.NaN)
            val fromLon = o.optDouble("fromLon", Double.NaN)
            val toLat = o.optDouble("toLat", Double.NaN)
            val toLon = o.optDouble("toLon", Double.NaN)
            if (!fromLat.isFinite() || !fromLon.isFinite() || !toLat.isFinite() || !toLon.isFinite()) {
                return@mapNotNull null
            }
            val days = o.optJSONArray("days")?.let { d ->
                (0 until d.length()).mapNotNull { idx -> d.optInt(idx, -1).takeIf { it in 1..7 } }.toSet()
            }.orEmpty()
            Routines.Routine(
                id = o.getLong("id"),
                label = o.optString("label"),
                fromLat = fromLat,
                fromLon = fromLon,
                toLat = toLat,
                toLon = toLon,
                toName = o.optString("toName"),
                days = days,
                anchor = o.optString("anchor", "arrive").takeIf { it == "arrive" || it == "depart" } ?: "arrive",
                anchorMinutes = o.optInt("anchorMinutes", 0).coerceIn(0, 24 * 60),
                enabled = o.optBoolean("enabled", true),
            )
        }
    }.getOrNull()

    private fun encodePreferences(): String =
        JSONObject().put("travelMode", readTravelMode().name).toString()

    private fun decodeTravelMode(text: String): TravelMode? = runCatching {
        val name = JSONObject(text).optString("travelMode")
        TravelMode.valueOf(name)
    }.getOrNull()

    companion object {
        const val SCHEMA_VERSION = 1
        const val FILE_FAVORITES = "favorites.json"
        const val FILE_PLACES = "saved-places.json"
        const val FILE_ROUTINES = "routines.json"
        const val FILE_PREFERENCES = "preferences.json"
    }
}
