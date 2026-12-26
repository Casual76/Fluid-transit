package dev.antigravity.fluidtransit.data.store

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Scrivere un file piccolo senza poterlo perdere a meta'.
 *
 * I quattro archivi dell'utente — le stelle, le routine, i posti salvati, le
 * ricerche recenti — si salvavano con un `writeText`, che prima **tronca** il
 * file e poi ci scrive dentro. Fra le due cose c'e' una finestra in cui il
 * file esiste ed e' vuoto, o meta'. Se il processo finisce li' dentro — il
 * sistema che chiude un'app in secondo piano e' la normalita', non un
 * incidente — al riavvio il JSON non si legge, il lettore risponde "nessun
 * preferito" perche' e' scritto cosi', e la prima stella toccata dopo
 * riscrive il file: le altre sono sparite per sempre, senza un errore.
 *
 * Nessuno l'ha visto succedere, ed e' proprio il punto: quando succede non
 * lascia tracce, e da fuori sembra che l'app "si sia dimenticata". E' la
 * stessa ragione per cui il bundle notturno passa da `BundleSwap` invece che
 * da una scrittura diretta.
 *
 * Qui si scrive accanto e poi si sposta. Lo spostamento e' atomico: o c'e' il
 * file vecchio, o c'e' quello nuovo, mai un mezzo file. E i byte si forzano
 * su disco PRIMA di spostare, altrimenti lo spostamento puo' arrivare a
 * destinazione mentre il contenuto e' ancora in memoria, e si otterrebbe un
 * file nuovo e vuoto — che e' esattamente il danno da cui si sta scappando.
 */
internal object Durable {

    /**
     * Scrive [text] in [file], o lascia [file] esattamente com'era.
     *
     * Torna false se non c'e' riuscita: chi chiama non deve dire all'utente
     * che ha salvato.
     */
    fun write(file: File, text: String): Boolean = write(file, text.toByteArray(Charsets.UTF_8))

    fun write(file: File, bytes: ByteArray): Boolean {
        val part = File(file.parentFile, file.name + PART_SUFFIX)
        return try {
            file.parentFile?.mkdirs()
            FileOutputStream(part).use { out ->
                out.write(bytes)
                out.flush()
                // I byte sul disco, non solo consegnati al sistema.
                out.fd.sync()
            }
            Files.move(
                part.toPath(),
                file.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
            true
        } catch (e: Exception) {
            // Il file di lavoro non deve restare in giro: al prossimo giro
            // darebbe fastidio e a guardarlo sembrerebbe un salvataggio buono.
            runCatching { part.delete() }
            false
        }
    }

    /** Il suffisso del file di lavoro, riconoscibile e mai confondibile col vero. */
    const val PART_SUFFIX = ".part"
}

/**
 * Una modifica parte da una lettura riuscita. Se il JSON e' guasto, si puo'
 * ripartire dalle voci sane solo dopo aver messo al sicuro i byte originali.
 * Se invece non si e' riusciti a leggere, il file potrebbe essere sanissimo.
 */
internal class JsonArchive<T : Any>(
    private val file: File,
    val empty: T,
    private val decode: Rows.(JSONTokener) -> T,
) {
    private val broken = File(file.path + ".rotto")

    /** Esito dell'ultima lettura, falso anche se parziale: le voci mancanti non sono cancellazioni. */
    @Volatile
    var readable = true
        private set

    class Read<T>(val value: T, val original: ByteArray?)

    /** Per chi vuole svuotare: non c'e' niente da leggere prima, ne' da mettere da parte. */
    val nothing = Read(empty, null)

    class Rows {
        var damaged = false
            private set

        // Su Android getString trasforma anche un null JSON nella stringa "null".
        fun JSONObject.requiredString(key: String) = get(key) as? String ?: throw JSONException(key)

        fun <E : Any> rows(array: JSONArray?, entry: (JSONObject) -> E): List<E> {
            if (array == null) {
                damaged = true
                return emptyList()
            }
            return (0 until array.length()).mapNotNull { i ->
                try {
                    entry(array.getJSONObject(i))
                } catch (_: JSONException) {
                    damaged = true
                    null
                }
            }
        }
    }

    fun read(): Read<T>? {
        val result = runCatching {
            // isFile e' falso anche se non si riesce a guardare. Solo un file
            // davvero assente autorizza a cominciare da zero senza una copia.
            val bytes = try {
                Files.readAllBytes(file.toPath())
            } catch (_: NoSuchFileException) {
                return@runCatching Read(empty, null)
            }
            val text = bytes.decodeToString()
            val rows = Rows()
            try {
                val json = JSONTokener(text)
                val value = rows.decode(json)
                // L'elenco letto vale anche se in coda c'e' altro, o se un byte rovinato costa un
                // carattere a un nome: lo si riconosce perche' riscritto il testo non torna uguale.
                val ended = runCatching { json.nextClean() }.getOrNull() == '\u0000'
                val whole = !rows.damaged && ended && text.toByteArray().contentEquals(bytes)
                Read(value, bytes.takeUnless { whole })
            } catch (_: JSONException) {
                Read(empty, bytes)
            }
        }.getOrNull()
        readable = result != null && result.original == null
        return result
    }

    fun write(before: Read<*>, text: String): Boolean {
        if (before.original != null && !Durable.write(broken, before.original)) return false
        if (!Durable.write(file, text)) return false
        readable = true
        return true
    }

    fun removeCopies(): Boolean {
        // Anche la copia si scrive con Durable, e puo' lasciare un .part.
        val part = remove(File(file.path + Durable.PART_SUFFIX), temporary = true)
        val copyPart = remove(File(broken.path + Durable.PART_SUFFIX), temporary = true)
        val copy = remove(broken)
        return part && copyPart && copy
    }

    fun wipe(): Boolean {
        val removed = remove(file)
        if (removed) readable = true
        return removeCopies() && removed
    }

    private fun remove(target: File, temporary: Boolean = false): Boolean = runCatching {
        val path = target.toPath()
        if (temporary && Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
            // Un percorso di lavoro occupato puo' aver impedito anche la
            // scrittura dell'elenco vuoto. Non seguire collegamenti altrove.
            Files.walk(path).use { paths ->
                paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
            }
        } else {
            Files.deleteIfExists(path)
        }
        Files.notExists(path, LinkOption.NOFOLLOW_LINKS)
    }.getOrDefault(false)
}
