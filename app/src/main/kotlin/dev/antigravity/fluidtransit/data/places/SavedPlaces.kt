package dev.antigravity.fluidtransit.data.places

import android.content.Context
import dev.antigravity.fluidtransit.data.store.Durable
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * I posti dell'utente: Casa, Lavoro, Scuola o un nome libero — decisi con
 * lui. Si salvano dal pannello di un luogo o tenendo premuto sulla mappa, e
 * stanno SEMPRE in cima al pannello di ricerca.
 *
 * File JSON come le ricerche recenti: quando in Fase 6 arrivera' il
 * database dei preferiti, trasloca senza cambiare chi lo usa.
 */
class SavedPlaces(private val file: File) {

    /** Quello di tutti i giorni; l'altro prende il file, e si puo' provare. */
    constructor(context: Context) : this(File(context.filesDir, "saved-places.json"))


    class Entry(
        val id: Long,
        val label: String, // "Casa", "Lavoro", "Scuola" o libero
        val lat: Double,
        val lon: Double,
    )

    val version = MutableStateFlow(0)


    fun load(): List<Entry> = runCatching {
        if (!file.isFile) return emptyList()
        val array = JSONArray(file.readText())
        (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            Entry(
                id = o.getLong("id"),
                label = o.getString("label"),
                lat = o.getDouble("lat"),
                lon = o.getDouble("lon"),
            )
        }
    }.getOrElse { emptyList() }

    /** Un'etichetta esiste una volta sola: salvare "Casa" altrove la sposta. */
    fun add(label: String, lat: Double, lon: Double) {
        val cleaned = label.trim().ifEmpty { "Posto salvato" }
        val kept = load().filter { !it.label.equals(cleaned, ignoreCase = true) }
        write(kept + Entry(System.currentTimeMillis(), cleaned, lat, lon))
    }

    fun remove(id: Long) {
        write(load().filter { it.id != id })
    }

    /**
     * Ripristina un posto rimosso mantenendo l'id originale (idempotente, per
     * l'Undo). Se nel frattempo l'utente ha gia' salvato un posto nuovo con la
     * stessa etichetta, preserva il salvataggio piu' recente senza sovrascriverlo.
     */
    fun restore(entry: Entry) {
        val current = load()
        if (current.any { it.id == entry.id || it.label.equals(entry.label, ignoreCase = true) }) return
        write(current + entry)
    }

    private fun write(entries: List<Entry>) {
        runCatching {
            val array = JSONArray()
            for (e in entries) {
                array.put(
                    JSONObject()
                        .put("id", e.id)
                        .put("label", e.label)
                        .put("lat", e.lat)
                        .put("lon", e.lon),
                )
            }
            Durable.write(file, array.toString())
        }
        version.value++
    }
}
