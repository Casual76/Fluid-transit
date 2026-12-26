package dev.antigravity.fluidtransit.data.account

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import dev.antigravity.fluidtransit.FluidTransitApp
import dev.antigravity.fluidtransit.ui.map.MapHttp
import dev.antigravity.fluidtransit.ui.map.MapPrefs
import dev.antigravity.fluidtransit.ui.map.RecentSearches
import dev.antigravity.fluidtransit.ui.widget.KEY_STOP_HASH
import dev.antigravity.fluidtransit.ui.widget.KEY_STOP_NAME
import dev.antigravity.fluidtransit.ui.widget.StopWidgetReceiver
import java.io.File
import kotlinx.coroutines.CancellationException

/**
 * Quello che dice della persona e che la sincronizzazione non conosce, perche' vale solo su questo
 * telefono: le ricerche recenti con le coordinate, l'ultima inquadratura, la fermata dei widget, e le
 * tessere della mappa, che col loro indirizzo dicono dove si e' guardato.
 *
 * Fino alla 2.0.0 l'uscita da remoto, quella del telefono perso, toglieva i preferiti e lasciava
 * questo. Che non resti altro lo controlla `UscitaDaRemotoTest`, guardando tutti i file dell'app.
 */
object PersonalTraces {

    /** Falso se qualcosa e' rimasto, e bisogna riprovare. */
    suspend fun clear(context: Context): Boolean {
        val searches = RecentSearches(context).clear()
        val view = MapPrefs(context).forgetCamera()
        val map = forgetMap(context)
        // I widget non decidono l'esito: su un telefono dove non rispondono mai, l'uscita non finirebbe mai.
        try {
            forgetWidgetStops(context)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
        return searches && view && map
    }

    /**
     * Le schermate aperte ripartono da zero, e con loro quello che vive con l'app. E' l'ultimo passo
     * dell'uscita: chi riparte rilegge tutto, e deve trovarlo gia' vuoto.
     *
     * Sta fuori da [clear] perche' quella ci riprova da sola al prossimo avvio, e li' fermerebbe il viaggio di
     * chi usa il telefono adesso e gli rifarebbe la mappa davanti agli occhi.
     */
    fun restartScreens(context: Context) {
        (context.applicationContext as? FluidTransitApp)?.forgetPerson()
        MapPrefs(context).countWipe()
    }

    /**
     * La mappa ha due memorie: quella che MapLibre tiene per conto suo fra i file dell'app, e le nostre
     * tile. A mappa aperta il file di MapLibre si puo' togliere lo stesso: chi lo sta usando finisce su
     * un file che non ha piu' un nome, e alla prossima apertura ne nasce uno vuoto.
     *
     * Il resto della cache va via intero invece che per nome. Ci stanno le cartoline delle fermate, i
     * viaggi condivisi e gli screenshot delle segnalazioni, e quello che ci mettera' chi viene dopo: e'
     * tutta roba che si rifa' da sola. Resta solo l'APK di un aggiornamento: e' uguale per tutti, e
     * toglierlo a meta' farebbe fallire l'installazione.
     */
    private fun forgetMap(context: Context): Boolean {
        val archive = context.filesDir.listFiles { file -> file.name.startsWith(MAPLIBRE_ARCHIVE) }.orEmpty()
        val others = context.cacheDir.listFiles { file -> file.name != MapHttp.FOLDER && file.name != UPDATES }.orEmpty()
        val tiles = MapHttp.forget(context)
        // Prima si prova con tutti, poi si guarda com'e' andata: uno che resiste non salva gli altri.
        return (archive.toList() + others).map(::remove).all { it } && tiles
    }

    private fun remove(file: File): Boolean = file.deleteRecursively() || !file.exists()

    /** Il nome che gli da' MapLibre; accanto ci sono i file di SQLite (`-wal`, `-shm`, `-journal`). */
    private const val MAPLIBRE_ARCHIVE = "mbgl-offline.db"

    /** La cartella in cui `engine-update` scarica l'APK. */
    private const val UPDATES = "engine_updates"

    /** Il widget torna a «Tocca per configurare». */
    private suspend fun forgetWidgetStops(context: Context) {
        val installed = AppWidgetManager.getInstance(context) ?: return
        val glance = GlanceAppWidgetManager(context)
        for (id in installed.getAppWidgetIds(ComponentName(context, StopWidgetReceiver::class.java))) {
            updateAppWidgetState(context, glance.getGlanceIdBy(id)) { prefs ->
                prefs.remove(KEY_STOP_HASH)
                prefs.remove(KEY_STOP_NAME)
            }
        }
    }
}
