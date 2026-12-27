package dev.antigravity.fluidtransit.ui.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dev.antigravity.fluidengine.ui.theme.FluidListGroup
import dev.antigravity.fluidengine.ui.theme.FluidListRow
import dev.antigravity.fluidengine.ui.theme.FluidEmptyState
import dev.antigravity.fluidengine.ui.fluid.FluidAmbient
import dev.antigravity.fluidengine.ui.fluid.FluidHeroTone
import dev.antigravity.fluidengine.ui.fluid.FluidScreen
import dev.antigravity.fluidtransit.FluidTransitApp
import dev.antigravity.fluidtransit.data.favorites.Favorites
import dev.antigravity.fluidtransit.routing.BundleReader
import dev.antigravity.fluidtransit.routing.Words
import dev.antigravity.fluidtransit.ui.FreshAfterWipe
import dev.antigravity.fluidtransit.ui.theme.FluidTransitTheme
import kotlinx.coroutines.launch
import androidx.compose.runtime.remember
import androidx.glance.appwidget.updateAll

internal class WidgetStopChoice(val stop: Favorites.Stop, val title: String, val subtitle: String)

internal fun widgetStopChoices(stops: List<Favorites.Stop>, reader: BundleReader?): List<WidgetStopChoice> {
    // Si confrontano i nomi mostrati: quelli salvati con la stella
    // potrebbero essere diversi da quelli degli orari di oggi.
    val resolved = stops.map { stop ->
        val index = stop.idHashHex.toULongOrNull(16)?.toLong()?.let { reader?.findStopByIdHash(it) } ?: -1
        val title = if (index >= 0) reader?.stopName(index) else null
        index to (title?.takeIf { it.isNotEmpty() } ?: stop.name)
    }
    val counts = resolved.groupingBy { it.second.trim().lowercase() }.eachCount()
    return resolved.mapIndexed { i, (index, title) ->
        val duplicate = counts.getValue(title.trim().lowercase()) > 1
        val lines = if (duplicate && reader != null && index >= 0) {
            Words.linesAtStop(
                reader.patternsAtStop(index).map { pattern ->
                    val route = reader.patternRoute(pattern)
                    if (route < 0) "" else reader.routeShortName(route).ifEmpty { reader.routeLongName(route) }
                },
            )
        } else {
            null
        }
        WidgetStopChoice(stops[i], title, lines ?: "Le prossime partenze sulla home")
    }
}

/**
 * La configurazione del widget fermata: scegli una delle tue fermate
 * preferite. Se non ne hai ancora, il widget te lo dice invece di aprire
 * mezza app dentro un dialogo.
 */
class StopWidgetConfigActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FluidTransitApp.pinItalianLocale()
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        val appWidgetId = intent?.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }
        setResult(RESULT_CANCELED)

        val app = application as FluidTransitApp
        setContent {
            val settings by app.settingsStore.settings
                .collectAsStateWithLifecycle(initialValue = null)
            val s = settings ?: return@setContent
            FluidTransitTheme(settings = s) { FreshAfterWipe {
                val stops = app.favorites.stops()
                // Il nome che vale e' quello degli orari, qui come nelle
                // schede e nel widget: quello salvato accanto alla stella e'
                // un ripiego, e resta com'era il giorno in cui si e' messa.
                val bundle by app.bundleManager.state.collectAsStateWithLifecycle()
                val reader = (
                    bundle
                        as? dev.antigravity.fluidtransit.data.bundle.BundleManager.BundleState.Ready
                    )?.reader
                val choices = remember(stops, reader) { widgetStopChoices(stops, reader) }
                val ambient = remember { FluidAmbient(tone = FluidHeroTone.Primary) }
                FluidScreen(title = "Quale fermata?", ambient = ambient) {
                    if (stops.isEmpty()) {
                        item {
                            FluidEmptyState(
                                title = "Nessuna fermata preferita",
                                detail = "Stella una fermata nell'app: il widget " +
                                    "mostra le partenze di una delle tue. Resta sulla " +
                                    "home, e quando l'hai stellata lo tocchi per sceglierla.",
                            )
                        }
                        // Era un vicolo cieco: niente da scegliere e nessun modo
                        // di andare a stellare. Il widget si mette lo stesso,
                        // da configurare — toccarlo riapre questa scelta — e
                        // l'app si apre sulla mappa.
                        item {
                            dev.antigravity.fluidengine.ui.fluid.FluidButton(
                                text = "Apri l'app",
                                onClick = { lasciaDaConfigurare(appWidgetId) },
                                style = dev.antigravity.fluidengine.ui.fluid.FluidButtonStyle.Filled,
                            )
                        }
                    } else {
                        item {
                            FluidListGroup(glass = true) {
                                for (choice in choices) {
                                    FluidListRow(
                                        title = choice.title,
                                        subtitle = choice.subtitle,
                                        onClick = { pick(appWidgetId, choice.stop, choice.title) },
                                    )
                                }
                            }
                        }
                    }
                }
            } }
        }
    }

    private fun lasciaDaConfigurare(appWidgetId: Int) {
        lifecycleScope.launch {
            val manager = GlanceAppWidgetManager(this@StopWidgetConfigActivity)
            runCatching {
                StopWidget().update(this@StopWidgetConfigActivity, manager.getGlanceIdBy(appWidgetId))
            }
            setResult(
                RESULT_OK,
                Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId),
            )
            startActivity(
                Intent(this@StopWidgetConfigActivity, dev.antigravity.fluidtransit.MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            finish()
        }
    }

    private fun pick(
        appWidgetId: Int,
        stop: Favorites.Stop,
        nome: String,
    ) {
        lifecycleScope.launch {
            val manager = GlanceAppWidgetManager(this@StopWidgetConfigActivity)
            val glanceId = manager.getGlanceIdBy(appWidgetId)
            updateAppWidgetState(this@StopWidgetConfigActivity, glanceId) { prefs ->
                prefs[KEY_STOP_HASH] = stop.idHashHex
                // Si salva il nome buono, cosi' anche il ripiego — quello
                // che il widget usa prima che gli orari siano pronti — parte
                // gia' giusto.
                prefs[KEY_STOP_NAME] = nome
            }
            // Il contatore, oltre all'update: se il lanciatore ha appena
            // agganciato il widget c'e' una sessione Glance aperta — quella
            // che ha disegnato "Tocca per configurare" — e per una
            // quarantina di secondi l'update da solo non la fa ricaricare.
            // Il widget legge la fermata dal suo stato dentro la
            // composizione, ma il tabellone lo ricarica solo a contatore
            // mosso. E' il sospetto piu' forte dietro al widget che restava
            // a "Tocca per configurare" pur avendo la fermata salvata.
            WidgetTick.bump()
            StopWidget().update(this@StopWidgetConfigActivity, glanceId)
            setResult(
                RESULT_OK,
                Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId),
            )

            // E ancora, un attimo dopo, con una sveglia.
            //
            // L'aggiornamento qui sopra da solo non basta: misurato
            // sull'emulatore, il widget puo' restare a "Tocca per configurare"
            // pur avendo la fermata gia' scritta nel suo stato. Il lanciatore
            // finisce di agganciarlo DOPO che questa Activity ha chiuso.
            //
            // Una sveglia e non una coroutine con un ritardo: chiuso questo
            // schermo il processo resta senza attivita' ne' servizi, e Android
            // lo puo' chiudere prima che il ritardo scada. Una sveglia
            // sopravvive al processo, e la sua ricevente ha gia' il goAsync
            // che tiene in piedi il giro fino al disegno.
            //
            // Onesta': non ho potuto verificare che questo CHIUDA il problema,
            // solo che e' il meccanismo giusto per provarci. Il difetto resta
            // scritto in APERTO.md con quello che e' stato escluso.
            WidgetRefresher.refreshSoon(applicationContext)
            finish()
        }
    }
}
