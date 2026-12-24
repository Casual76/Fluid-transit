package dev.antigravity.fluidtransit.data.store

import android.content.Context
import java.io.File
import java.security.KeyStore

/**
 * Quello che l'assistente con le chiavi proprie ha lasciato sul telefono.
 *
 * Fino alla 1.4.2 si incollava qui la chiave di un servizio (OpenRouter, Groq, Gemini). Dalla 2.0.0
 * risponde PampAI, che ha le sue, e la schermata delle chiavi non c'e' piu': chi aggiornava si teneva
 * per sempre una chiave, cifrata, che nessuno usa e che dall'app non si poteva piu' togliere. Finiva
 * anche nel backup di Android. Si cancella tutto al primo avvio; gli altri dati non si toccano.
 */
object AssistantLeftovers {

    /** Da un filo di sottofondo. Dal secondo avvio non trova niente e non apre nemmeno il Keystore. */
    fun clear(context: Context) {
        val left = listOf(
            File(context.filesDir, "datastore/ai_keys.preferences_pb"),
            File(context.filesDir, "datastore/ai.preferences_pb"),
            File(context.filesDir, "ai"),
            File(context.cacheDir, "ai"),
        ).filter { it.exists() }
        if (left.isEmpty()) return
        // Prima la chiave che apre le altre: se il processo muore qui, i file restano illeggibili e
        // il prossimo avvio li ritrova.
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(KEYSTORE_ALIAS) }
        left.forEach { it.deleteRecursively() }
    }

    private const val KEYSTORE_ALIAS = "fluidtransit.ai"
}
