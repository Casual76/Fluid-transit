package dev.antigravity.fluidtransit.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Nei commenti di questo repo gli accenti finali si scrivono con l'apostrofo (`e'`, `piu'`), e da li'
 * finivano nelle frasi che si leggono: "Il feed della Regione e' fermo", sulla mappa. Nessuna prova
 * le vedeva, perche' ognuna confrontava il testo con se stesso. Questa legge i sorgenti.
 *
 * Guarda solo dentro le stringhe, non nei commenti. Le parole tronche vere ("po'") sono ammesse.
 */
class AccentiNeiTestiTest {

    @Test
    fun `nessun testo dell'app scrive l'accento con l'apostrofo`() {
        // Gradle fa partire i test dalla cartella del modulo.
        val radici = listOf("src/main", "../core-routing/src/main", "../core-ai/src/main").map(::File)
        for (r in radici) assertTrue("non trovo ${r.absolutePath}", r.isDirectory)
        val file = radici.flatMap { r -> r.walk().filter { it.extension == "kt" }.toList() }
        assertTrue("pochi sorgenti: ${file.size}", file.size > 100)

        val trovati = file.flatMap { f ->
            val sorgente = f.readText()
            stringhe(sorgente).flatMap { (da, testo) ->
                sbagliate(testo).map { "${f.name}:${sorgente.take(da).count { it == '\n' } + 1} «$it» in «${testo.trim().take(80)}»" }
            }
        } + File("src/main/res").walk().filter { it.extension == "xml" && it.parentFile.name.startsWith("values") }.flatMap { f ->
            val testo = f.readText().replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "").replace("\\'", "'")
            sbagliate(testo).map { "${f.name} «$it»" }
        }
        assertEquals("Nei testi si scrive è, più, perché:\n" + trovati.joinToString("\n"), 0, trovati.size)
    }

    @Test
    fun `il controllo vede i testi, salta i commenti e lascia stare i troncamenti veri`() {
        fun trova(sorgente: String) = stringhe(sorgente).flatMap { sbagliate(it.second) }

        assertEquals(listOf("e'"), trova("""val a = "il feed e' fermo""""))
        assertEquals(listOf("e'", "piu'"), trova("""val a = "non c'e' piu'" + b"""))
        assertEquals(listOf("E'"), trova("val a = \"\"\"E' qui\"\"\""))
        assertEquals("anche dopo un'espressione", listOf("gia'"), trova("val a = \"\${f(\"x\")} gia' qui\""))
        assertEquals("anche dentro un'espressione", listOf("perche'"), trova("val a = \"\${if (b) \"perche'\" else \"\"}\""))
        assertEquals(emptyList<String>(), trova("// il feed e' fermo\n/* e' /* piu' */ gia' */ val a = 'e'"))
        assertEquals(emptyList<String>(), trova("""val a = "libera un po' di spazio, l'ora d'arrivo, c'è, dov'era""""))
    }

    private val accento = Regex("[A-Za-zÀ-ÿ]*[aeiouAEIOU]'(?![A-Za-zÀ-ÿ0-9])")
    private val vere = setOf("po'", "di'", "fa'", "va'", "da'", "sta'")

    private fun sbagliate(testo: String): List<String> =
        accento.findAll(testo).map { it.value }.filter { it.lowercase() !in vere }.toList()

    /** I pezzi di testo delle stringhe di Kotlin, col punto da cui partono. Le espressioni si leggono come codice. */
    private fun stringhe(s: String): List<Pair<Int, String>> {
        val pezzi = mutableListOf<Pair<Int, String>>()
        val carattere = Regex("'(\\\\u[0-9a-fA-F]{4}|\\\\.|[^'\\\\\\n])'")

        fun codice(da: Int, dentro: Boolean): Int {
            fun stringa(inizio: Int, tripla: Boolean): Int {
                var i = inizio
                var pezzo = inizio
                fun chiudi() {
                    if (i > pezzo) pezzi += pezzo to s.substring(pezzo, i)
                }
                while (i < s.length) {
                    when {
                        tripla && s.startsWith("\"\"\"", i) -> {
                            chiudi()
                            i += 3
                            while (i < s.length && s[i] == '"') i++
                            return i
                        }
                        !tripla && s[i] == '"' -> {
                            chiudi()
                            return i + 1
                        }
                        !tripla && s[i] == '\\' -> i += 2
                        s.startsWith("\${", i) -> {
                            chiudi()
                            i = codice(i + 2, dentro = true)
                            pezzo = i
                        }
                        else -> i++
                    }
                }
                return i
            }

            var i = da
            while (i < s.length) {
                when {
                    dentro && s[i] == '}' -> return i + 1
                    dentro && s[i] == '{' -> i = codice(i + 1, dentro = true)
                    s.startsWith("//", i) -> i = s.indexOf('\n', i).let { if (it < 0) s.length else it }
                    s.startsWith("/*", i) -> {
                        var livello = 1
                        i += 2
                        while (i < s.length && livello > 0) {
                            when {
                                s.startsWith("/*", i) -> { livello++; i += 2 }
                                s.startsWith("*/", i) -> { livello--; i += 2 }
                                else -> i++
                            }
                        }
                    }
                    s[i] == '\'' -> i = carattere.matchAt(s, i)?.range?.last?.plus(1) ?: (i + 1)
                    s.startsWith("\"\"\"", i) -> i = stringa(i + 3, tripla = true)
                    s[i] == '"' -> i = stringa(i + 1, tripla = false)
                    s[i] == '`' -> i = s.indexOf('`', i + 1).let { if (it < 0) s.length else it + 1 }
                    else -> i++
                }
            }
            return i
        }
        codice(0, dentro = false)
        return pezzi
    }
}
