package dev.antigravity.fluidtransit.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import dev.antigravity.fluidtransit.ui.map.MapPrefs

/**
 * Dopo un'uscita da remoto le schermate aperte ripartono da zero. Ogni finestra dell'app ci passa dentro.
 *
 * Cancellare i file non basta: visto sull'emulatore il 26/12/2026, con la mappa davanti la ricerca mostrava
 * ancora l'ultima fermata cercata, che nel file non c'era piu', e la mappa restava su quel punto. Le tiene in
 * memoria la schermata, insieme alla scheda aperta, al testo nel campo e ai posti del pianificatore. Si rifa'
 * tutto invece di rileggere un elenco alla volta: cosi' vale anche per le pagine sotto e per chi viene dopo.
 *
 * Il numero delle uscite sta sul disco e non in memoria perche' Android conserva lo stato di una schermata
 * anche quando chiude l'app: riaprendola, tornerebbe tutto. Con un numero diverso quello stato non e' piu' suo.
 */
@Composable
internal fun FreshAfterWipe(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val prefs = remember(context) { MapPrefs(context) }
    var wipes by remember(prefs) { mutableIntStateOf(prefs.wipes) }
    DisposableEffect(prefs) {
        val listening = prefs.onWiped { wipes = prefs.wipes }
        // Un'uscita arrivata fra la prima lettura e qui.
        wipes = prefs.wipes
        onDispose { listening.close() }
    }
    key(wipes) { content() }
}
