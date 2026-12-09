package dev.antigravity.fluidtransit.data.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import dev.antigravity.fluidengine.foundation.FluidLanguage
import dev.antigravity.fluidengine.foundation.live.FluidLiveAction
import dev.antigravity.fluidengine.foundation.live.FluidLiveKind
import dev.antigravity.fluidengine.foundation.live.FluidLiveOrigin
import dev.antigravity.fluidengine.foundation.live.FluidLiveOutcome
import dev.antigravity.fluidengine.foundation.live.FluidLivePoint
import dev.antigravity.fluidengine.foundation.live.FluidLiveStage
import dev.antigravity.fluidengine.foundation.live.FluidLiveUpdate
import dev.antigravity.fluidengine.notify.FluidNotify
import dev.antigravity.fluidengine.notify.FluidNotifyChannel
import dev.antigravity.fluidengine.notify.FluidNotifyConfig
import dev.antigravity.fluidengine.notify.FluidNotifyImportance
import dev.antigravity.fluidengine.notify.FluidNotifyLabels
import dev.antigravity.fluidengine.notify.FluidNotifyMessage
import dev.antigravity.fluidengine.ui.fluid.activity.FluidActivity
import dev.antigravity.fluidengine.ui.fluid.activity.FluidActivityAction
import dev.antigravity.fluidengine.ui.fluid.activity.FluidActivityKind
import dev.antigravity.fluidengine.ui.fluid.icons.Close
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidtransit.FluidTransitApp
import dev.antigravity.fluidtransit.MainActivity
import dev.antigravity.fluidtransit.data.nav.NavAlerts
import dev.antigravity.fluidtransit.data.nav.NavLeg
import dev.antigravity.fluidtransit.data.nav.NavPlan
import dev.antigravity.fluidtransit.data.nav.NavState
import dev.antigravity.fluidtransit.data.nav.NavigationService
import dev.antigravity.fluidtransit.data.routines.RoutineScheduler
import dev.antigravity.fluidtransit.routing.Times
import dev.antigravity.fluidtransit.ui.icons.DirectionsBus
import dev.antigravity.fluidtransit.ui.nav.Deeplink
import java.time.LocalDate

/**
 * Configurazione centralizzata di `engine-notify` per Fluid Transit (Fase 3, D-06 e D-08).
 *
 * Tutti i canali dell'app sono dichiarati qui con gli stessi ID storici gia' salvati da
 * Android sui telefoni degli utenti (`routine`, `nav-alert`, `navigation`), piu' i canali
 * dell'engine (`fluid.live` per Android 16 Live Updates, `fluid.reminders`, `fluid.digest`).
 * Le funzioni di traduzione verso [FluidLiveUpdate], [FluidActivity] e [FluidNotifyMessage]
 * sono pure e testabili su JVM senza avviare servizi o prendere autobus.
 */
object TransitNotify {

    /** Identita' della Live Update e della pillola in-app per la navigazione in corso. */
    const val LIVE_NAV_ID = "viaggio"

    /** Identita' dell'avviso di viaggio corrente (scendi alla prossima, bus in arrivo, ...). */
    const val NAV_ALERT_MSG_ID = "nav-alert"

    /** Chiave dell'azione «Termina» nella Live Update della navigazione. */
    const val ACTION_NAV_STOP = "nav-stop"

    /** Canale delle routine: suona e compare in alto, mai rimandato nel riepilogo. */
    val ChannelRoutine = FluidNotifyChannel(
        id = RoutineScheduler.CHANNEL_ID,
        name = "Routine: quando uscire",
        description = "Ti dice quando uscire per prendere il bus delle tue routine",
        importance = FluidNotifyImportance.Urgent,
        digestible = false,
        badge = false,
        category = NotificationCompat.CATEGORY_REMINDER,
    )

    /**
     * Canale degli avvisi urgenti di viaggio (stesso ID storico `nav-alert`).
     *
     * Il nome e' quello che si legge nelle impostazioni di Android: qui passano
     * "Scendi alla prossima", bus in arrivo, corse cancellate e cambi di orario.
     */
    val ChannelNavAlert = FluidNotifyChannel(
        id = NavigationService.ALERT_CHANNEL,
        name = "Avvisi del viaggio",
        description = "Scendi alla prossima, bus in arrivo, corse cancellate e cambi di orario",
        importance = FluidNotifyImportance.Urgent,
        digestible = false,
        badge = false,
        category = NotificationCompat.CATEGORY_NAVIGATION,
    )

    /**
     * Canale dei preavvisi silenziosi di viaggio (stesso ID storico `navigation`,
     * importanza bassa): "Preparati a scendere" e "Stai per arrivare" scivolano
     * nel cassetto senza vibrare e senza finire nel riepilogo.
     */
    val ChannelNavInfo = FluidNotifyChannel(
        id = NavigationService.CHANNEL,
        name = "Preavvisi del viaggio",
        description = "Preavvisi silenziosi lungo il percorso, come prepararsi a scendere",
        importance = FluidNotifyImportance.Quiet,
        digestible = false,
        badge = false,
        category = NotificationCompat.CATEGORY_NAVIGATION,
    )

    /** Tutti i canali propri dell'app nell'ordine esposto da Impostazioni -> Notifiche. */
    val Channels: List<FluidNotifyChannel> = listOf(
        ChannelRoutine,
        ChannelNavAlert,
        ChannelNavInfo,
    )

    /**
     * Genere dell'attivita' di navigazione nella pillola in-app (`FluidActivityHost`).
     * Importanza alta (80): prevale su sync/trasferimenti secondari quando si e' in viaggio.
     */
    val NavActivityKind: FluidActivityKind = FluidActivityKind.custom(
        name = "navigation",
        icon = FluidIcons.DirectionsBus,
        importance = 80,
        ring = true,
        alert = false,
    )

    /**
     * Colore dei tratti a piedi, della corsa principale e delle corse in coincidenza
     * nella barra a segmenti (`Notification.ProgressStyle`) di Android 16.
     */
    private const val WALK_STAGE_COLOR = 0xFF8E8E93.toInt()
    private const val RIDE_PRIMARY_COLOR = 0xFF6750A4.toInt()
    private const val RIDE_TRANSFER_COLOR = 0xFF006A6A.toInt()
    private const val TRANSFER_POINT_COLOR = 0xFF4A4458.toInt()

    /**
     * Crea con vibrazione abilitata il canale storico `nav-alert` alla prima
     * installazione: `FluidNotify.ensureChannels()` crea i canali con la
     * vibrazione al default di Android (spenta), quindi su installazione pulita
     * gli avvisi di discesa ("Scendi alla prossima", "Scendi qui") perderebbero
     * il richiamo tattile. Se il canale esiste gia', non tocca le scelte utente.
     */
    private fun ensureNavAlertVibrationChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(ChannelNavAlert.id) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    ChannelNavAlert.id,
                    ChannelNavAlert.name,
                    ChannelNavAlert.importance.androidImportance,
                ).apply {
                    description = ChannelNavAlert.description
                    setShowBadge(ChannelNavAlert.badge)
                    enableVibration(true)
                },
            )
        }
    }

    /**
     * Assicura l'esistenza di tutti i canali dell'app (inclusa la vibrazione
     * predefinita su `nav-alert`) e dei canali dell'engine.
     */
    fun ensureChannels(context: Context) {
        ensureNavAlertVibrationChannel(context)
        FluidNotify.get(context).ensureChannels()
    }

    /**
     * Installa `engine-notify` per il processo con parole fissate in italiano (D-06).
     * Chiamato da `FluidTransitApp.onCreate()` subito dopo `pinItalianLocale()`.
     */
    fun install(app: FluidTransitApp) {
        ensureNavAlertVibrationChannel(app)
        FluidNotify.install(
            context = app,
            config = FluidNotifyConfig(
                channels = Channels,
                smallIcon = android.R.drawable.ic_menu_directions,
                labels = FluidNotifyLabels.of(FluidLanguage.Italian),
                launchActivity = MainActivity::class.java,
            ),
        )
    }

    /**
     * Costruisce i segmenti (`FluidLiveStage`) e i punti di salita/cambio (`FluidLivePoint`)
     * dal piano di navigazione per `Notification.ProgressStyle` su Android 16.
     */
    fun buildLiveStages(plan: NavPlan?): Pair<List<FluidLiveStage>, List<FluidLivePoint>> {
        val legs = plan?.legs.orEmpty()
        if (legs.isEmpty()) return emptyList<FluidLiveStage>() to emptyList()
        val stages = ArrayList<FluidLiveStage>(legs.size)
        val points = ArrayList<FluidLivePoint>()
        var offset = 0
        var rideOrdinal = 0
        for ((index, leg) in legs.withIndex()) {
            val len = legStageLength(leg)
            val color = when (leg) {
                is NavLeg.Walk -> WALK_STAGE_COLOR
                is NavLeg.Ride -> {
                    val c = if (rideOrdinal % 2 == 0) RIDE_PRIMARY_COLOR else RIDE_TRANSFER_COLOR
                    rideOrdinal++
                    c
                }
            }
            if (index > 0) {
                points.add(FluidLivePoint(position = offset, color = TRANSFER_POINT_COLOR))
            }
            stages.add(FluidLiveStage(length = len, color = color))
            offset += len
        }
        return stages to points
    }

    private fun legStageLength(leg: NavLeg): Int = when (leg) {
        is NavLeg.Walk -> ((leg.seconds + 59) / 60).coerceIn(1, 30)
        is NavLeg.Ride -> (leg.alightPosition - leg.boardPosition).coerceAtLeast(1)
    }

    private fun isPreparing(state: NavState?): Boolean =
        state == null ||
            state.phase == "preparing" ||
            (state.phase == "wait" && state.etaEpoch == 0L && state.headline.startsWith("Preparo"))

    /**
     * Avanzamento `0f..1f` coerente con le unita' di [buildLiveStages], o `null`
     * durante la preparazione o lo stato perso (dove la barra gira o si ferma).
     */
    fun tripProgress(plan: NavPlan?, state: NavState?): Float? {
        if (isPreparing(state) || state == null || state.phase == "lost") return null
        if (state.phase == "arrived") return 1f

        val legs = plan?.legs.orEmpty()
        if (legs.isNotEmpty()) {
            val lengths = legs.map(::legStageLength)
            val total = lengths.sum()
            if (total > 0) {
                val idx = state.legIndex.coerceIn(0, legs.lastIndex)
                var done = 0f
                for (i in 0 until idx) done += lengths[i]
                val currentLen = lengths[idx].toFloat()
                done += when {
                    state.phase == "ride" && state.totalStops > 0 -> {
                        val passed = (state.totalStops - state.stopsRemaining)
                            .coerceIn(0, state.totalStops)
                        currentLen * (passed.toFloat() / state.totalStops.toFloat())
                    }
                    state.phase == "walk" -> currentLen * 0.5f
                    else -> 0f
                }
                return (done / total.toFloat()).coerceIn(0f, 1f)
            }
        }
        return if (state.journeyStops > 0) {
            (state.journeyDone.toFloat() / state.journeyStops.toFloat()).coerceIn(0f, 1f)
        } else {
            null
        }
    }

    /** Riga secondaria coerente fra notifica Live Update e pillola in-app. */
    fun buildNavSubtext(state: NavState?): String {
        if (state == null) return "Preparo il viaggio…"
        val detail = state.detail
        return if (state.etaEpoch > 0 && state.phase != "arrived" && state.phase != "lost") {
            val eta = Times.hhmm(state.etaEpoch)
            if (detail.isBlank()) "Arrivo $eta" else "$detail · arrivo $eta"
        } else {
            detail.ifBlank { state.destName }
        }
    }

    /**
     * Testo breve per il gettone nella barra di stato di Android 16 (`setShortCriticalText`).
     * Le linee guida Android 16 chiedono <= 7 caratteri per mostrarlo intero senza taglio:
     * l'orario `HH:mm` e' lungo 5 caratteri e «Arrivo» 6.
     */
    fun buildNavChip(state: NavState?): String? = when {
        isPreparing(state) || state == null -> null
        state.phase == "arrived" -> "Arrivo"
        state.phase == "lost" -> null
        state.etaEpoch > 0 -> Times.hhmm(state.etaEpoch)
        else -> null
    }

    /**
     * Descrive lo stato corrente del viaggio come [FluidLiveUpdate] per `FluidNotify.liveUpdates`:
     * su Android 16 diventa una Live Update promossa con `ProgressStyle`, tappe colorate, punti
     * di cambio e gettone orario; su Android 12–15 degrada a notifica continua con barra di avanzamento.
     */
    fun tripLiveUpdate(
        plan: NavPlan?,
        state: NavState?,
        onStop: () -> Unit,
    ): FluidLiveUpdate {
        val (stages, points) = if (isPreparing(state) || state?.phase == "lost") {
            emptyList<FluidLiveStage>() to emptyList()
        } else {
            buildLiveStages(plan)
        }
        val ended = state?.phase == "arrived" || state?.phase == "lost"
        return FluidLiveUpdate(
            id = LIVE_NAV_ID,
            kind = FluidLiveKind.Navigation,
            title = state?.headline?.takeIf { it.isNotBlank() } ?: "Navigazione",
            text = buildNavSubtext(state),
            progress = tripProgress(plan, state),
            stages = stages,
            points = points,
            chip = buildNavChip(state),
            paused = state?.phase == "lost",
            actions = listOf(
                FluidLiveAction(
                    label = "Termina",
                    onClick = onStop,
                    destructive = true,
                    key = ACTION_NAV_STOP,
                ),
            ),
            open = Deeplink.nav(),
            // Rete di sicurezza difensiva: in produzione `arrived`/`lost` chiudono
            // la Live Update tramite `liveUpdates.finish(...)`, ma anche una
            // traduzione diretta con `tripLiveUpdate` non chiede mai promozione
            // a viaggio finito o perso (regola Android 16).
            promote = if (ended) false else null,
            origin = FluidLiveOrigin.User,
        )
    }

    /**
     * Esito di chiusura della Live Update per [FluidLiveUpdates.finish] al termine
     * o alla perdita del viaggio: silenzioso ([FluidLiveOutcome.Silent]) perche'
     * l'esito finale vibrante ("Scendi qui", "Sei arrivato" o "Orari aggiornati")
     * arriva gia' sul canale `nav-alert` via [navAlertMessage] e sopravvive alla
     * chiusura del servizio in background, evitando doppie notifiche in tendina.
     */
    fun tripOutcome(@Suppress("UNUSED_PARAMETER") state: NavState): FluidLiveOutcome =
        FluidLiveOutcome.Silent

    /**
     * Descrive lo stesso viaggio per la pillola in-app (`FluidActivityHost`) quando l'utente
     * sta guardando un'altra scheda o pagina fuori dalla Mappa.
     */
    fun tripActivity(
        plan: NavPlan?,
        state: NavState,
        onOpen: () -> Unit,
        onStop: () -> Unit,
    ): FluidActivity {
        val progress = tripProgress(plan, state)
        return FluidActivity(
            id = LIVE_NAV_ID,
            kind = NavActivityKind,
            progress = progress?.let { p -> { p } },
            title = state.headline.ifBlank { "Navigazione" },
            detail = buildNavSubtext(state),
            paused = state.phase == "lost",
            onOpen = onOpen,
            actions = listOf(
                FluidActivityAction(
                    label = "Termina",
                    onClick = onStop,
                    icon = FluidIcons.Close,
                    destructive = true,
                ),
            ),
        )
    }

    /** Traduce un [NavAlerts.Avviso] nel messaggio per `FluidNotify.post(...)`. */
    fun navAlertMessage(avviso: NavAlerts.Avviso): FluidNotifyMessage = FluidNotifyMessage(
        id = NAV_ALERT_MSG_ID,
        channel = if (avviso.forte) ChannelNavAlert.id else ChannelNavInfo.id,
        title = avviso.titolo.ifBlank { "Avviso di viaggio" },
        text = avviso.testo,
        open = Deeplink.nav(),
        urgent = avviso.forte,
    )

    /**
     * L'identita' dell'avviso di una routine in `FluidNotify`: una sola notifica
     * per routine, che la rifinitura a -12 e -2 min aggiorna sul posto.
     */
    fun routineMessageId(routineId: Long): String = "routine-$routineId"

    /**
     * L'avviso di una routine ("Esci tra 12 min", "Il bus non c'e' piu'") per
     * `FluidNotify.post(...)`. Il giorno viaggia nell'indirizzo per lo stesso
     * motivo di [Deeplink.journey]: la rifinitura delle 07:27 di una "parti
     * alle 07:25" deve aprire il bus di oggi, non quello di domani.
     *
     * [onlyAlertOnce] e' vero per le rifiniture: aggiornano il testo senza
     * suonare di nuovo. Fino alla R35 `FluidNotifyMessage` non lo esponeva, e
     * questo avviso era l'ultimo pubblicato a mano con `NotificationCompat`
     * (richiesta FT-01, chiusa nella R36).
     */
    fun routineMessage(
        routineId: Long,
        day: LocalDate,
        title: String,
        text: String,
        onlyAlertOnce: Boolean,
    ): FluidNotifyMessage = FluidNotifyMessage(
        id = routineMessageId(routineId),
        channel = ChannelRoutine.id,
        title = title,
        text = text,
        open = Deeplink.journey(routineId, day.toEpochDay()),
        urgent = true,
        onlyAlertOnce = onlyAlertOnce,
    )

    /**
     * Vero se l'avviso della routine e' ancora in tendina: quello di
     * `FluidNotify` o quello pubblicato a mano fino alla 2.0.0, con l'id
     * numerico della routine e senza tag.
     *
     * `FluidNotify` non dice se un suo messaggio e' a schermo, e la notifica
     * la riconosce dal tag, che finisce con `/` + l'id del messaggio. Su quel
     * dettaglio interno si regge la regola "una rifinitura non resuscita
     * l'avviso tolto dall'utente": se l'engine lo cambiasse, questa funzione
     * direbbe "non c'e'" e le rifiniture smetterebbero di aggiornare. Per
     * questo `Fase3NotifyAndActivityTest` la prova contro una notifica
     * pubblicata davvero da `FluidNotify`.
     */
    fun routineOnScreen(active: Iterable<StatusBarNotification>, routineId: Long): Boolean {
        val suffix = "/" + routineMessageId(routineId)
        return active.any { sbn ->
            sbn.notification?.channelId == ChannelRoutine.id &&
                (sbn.tag?.endsWith(suffix) == true || isLegacyRoutine(sbn, routineId))
        }
    }

    /**
     * Toglie l'avviso della routine rimasto dalla 2.0.0 (id numerico, senza
     * tag) dopo che quello di `FluidNotify` e' partito: chi aggiorna l'app con
     * un "Esci tra 25 min" in tendina non deve ritrovarsene due.
     */
    fun cancelLegacyRoutine(
        nm: NotificationManager,
        active: Iterable<StatusBarNotification>?,
        routineId: Long,
    ) {
        if (active?.any { isLegacyRoutine(it, routineId) } == true) {
            runCatching { nm.cancel(routineId.toInt()) }
        }
    }

    private fun isLegacyRoutine(sbn: StatusBarNotification, routineId: Long): Boolean =
        sbn.tag == null && sbn.id == routineId.toInt() &&
            sbn.notification?.channelId == ChannelRoutine.id
}
