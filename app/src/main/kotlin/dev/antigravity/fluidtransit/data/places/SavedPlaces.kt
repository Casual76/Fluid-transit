package dev.antigravity.fluidtransit.data.places

import android.content.Context
import dev.antigravity.fluidtransit.data.store.JsonArchive
import dev.antigravity.fluidtransit.data.store.SaveResult
import dev.antigravity.fluidtransit.data.store.afterWrite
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
class SavedPlaces(file: File) {

    /** Quello di tutti i giorni; l'altro prende il file, e si puo' provare. */
    constructor(context: Context) : this(File(context.filesDir, "saved-places.json"))


    class Entry(
        val id: Long,
        val label: String, // "Casa", "Lavoro", "Scuola" o libero
        val lat: Double,
        val lon: Double,
    )

    sealed interface Mutation {
        class Added(val entry: Entry, val replacedIds: List<Long>) : Mutation
        class Removed(val entry: Entry) : Mutation
        class Restored(val entry: Entry) : Mutation
    }

    @Volatile
    var onMutation: ((Mutation) -> Unit)? = null

    val version = MutableStateFlow(0)

    private val archive = JsonArchive(file, emptyList<Entry>()) { json ->
        rows(JSONArray(json)) { o ->
            Entry(
                id = o.getLong("id"),
                label = o.requiredString("label"),
                lat = o.getDouble("lat"),
                lon = o.getDouble("lon"),
            )
        }
    }

    val readable: Boolean get() = archive.readable

    fun load(): List<Entry> = archive.read()?.value.orEmpty()

    /** Un'etichetta esiste una volta sola: salvare "Casa" altrove la sposta. */
    @Synchronized
    fun add(label: String, lat: Double, lon: Double): SaveResult {
        val cleaned = label.trim().ifEmpty { "Posto salvato" }
        val before = archive.read() ?: return SaveResult.READ_FAILED
        val current = before.value
        val replacedIds = current.filter { it.label.equals(cleaned, ignoreCase = true) }.map { it.id }
        val kept = current.filter { !it.label.equals(cleaned, ignoreCase = true) }
        var id = System.currentTimeMillis()
        while (current.any { it.id == id }) id++
        val entry = Entry(id, cleaned, lat, lon)
        return afterWrite(write(before, kept + entry)) {
            onMutation?.invoke(Mutation.Added(entry, replacedIds))
        }
    }

    @Synchronized
    fun remove(id: Long): SaveResult {
        val before = archive.read() ?: return SaveResult.READ_FAILED
        val current = before.value
        val removed = current.firstOrNull { it.id == id } ?: return SaveResult.UNCHANGED
        val next = current.filter { it.id != id }
        return afterWrite(write(before, next)) {
            onMutation?.invoke(Mutation.Removed(removed))
        }
    }

    /**
     * Ripristina un posto rimosso mantenendo l'id originale (idempotente, per
     * l'Undo). Se nel frattempo l'utente ha gia' salvato un posto nuovo con la
     * stessa etichetta, preserva il salvataggio piu' recente senza sovrascriverlo.
     */
    @Synchronized
    fun restore(entry: Entry): SaveResult {
        val before = archive.read() ?: return SaveResult.READ_FAILED
        val current = before.value
        if (current.any { it.id == entry.id || it.label.equals(entry.label, ignoreCase = true) }) return SaveResult.UNCHANGED
        return afterWrite(write(before, current + entry)) {
            onMutation?.invoke(Mutation.Restored(entry))
        }
    }

    /** Sostituisce tutti i posti locali senza emettere mutazioni verso engine-sync. Falso se non si e' salvato. */
    @Synchronized
    fun replaceAll(entries: List<Entry>): Boolean {
        val before = archive.read() ?: return false
        return write(before, entries)
    }

    @Synchronized
    fun clear(): Boolean = write(archive.nothing, emptyList()) && archive.removeCopies()

    /**
     * Come [clear], ma se il disco e' pieno e il file vuoto non si scrive toglie il file: cancellare
     * riesce anche li'. Per l'uscita da remoto, che non ha un secondo tentativo.
     */
    @Synchronized
    fun wipe(): Boolean = clear() || archive.wipe().also { version.value++ }

    private fun write(before: JsonArchive.Read<*>, entries: List<Entry>): Boolean {
        val scritto = runCatching {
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
            archive.write(before, array.toString())
        }.getOrDefault(false)
        version.value++
        return scritto
    }
}
