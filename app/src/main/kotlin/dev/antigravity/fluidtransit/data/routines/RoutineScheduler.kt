package dev.antigravity.fluidtransit.data.routines

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.notification.StatusBarNotification
import dev.antigravity.fluidengine.notify.FluidNotify
import dev.antigravity.fluidtransit.FluidTransitApp
import dev.antigravity.fluidtransit.data.bundle.BundleManager
import dev.antigravity.fluidtransit.data.notify.TransitNotify
import dev.antigravity.fluidtransit.data.routines.RoutineTiming.Alert
import dev.antigravity.fluidtransit.data.routines.RoutineTiming.Notice
import dev.antigravity.fluidtransit.data.store.SaveResult
import dev.antigravity.fluidtransit.routing.Ftb
import dev.antigravity.fluidtransit.routing.Raptor
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import androidx.glance.appwidget.updateAll

/**
 * Le sveglie delle routine, come da piano: `setExactAndAllowWhileIdle` (il
 * WorkManager ha un pavimento di 15 minuti, troppo grosso per "esci fra X"),
 * un giro di calcolo ~45 minuti prima dell'ancora e due rifiniture mentre
 * l'uscita si avvicina — coi ritardi live dentro a ogni giro.
 */
object RoutineScheduler {

    const val CHANNEL_ID = "routine"
    private const val ACTION = "dev.antigravity.fluidtransit.ROUTINE_ALARM"

    fun ensureChannel(context: Context) {
        // Il canale `routine` e' dichiarato in TransitNotify e creato da engine-notify
        // insieme agli altri canali dell'app (inclusa la vibrazione su `nav-alert`),
        // cosi' compare nelle pagine del centro notifiche con lo stesso id storico.
        dev.antigravity.fluidtransit.data.notify.TransitNotify.ensureChannels(context)
    }

    /**
     * L'archivio di TUTTA l'app, non una copia: `version` e' un flusso per
     * istanza, e lo scheduler scriveva su un `Routines(app)` suo. La scheda
     * Oggi ascolta quello dell'app, quindi il consiglio calcolato dalla
     * sveglia delle 06:45 finiva sul file ma la riga in Oggi restava com'era
     * (e il widget si ridisegnava solo perche' lo si chiamava a mano).
     * Condiviso, ogni scrittura fa scattare Oggi e il widget.
     */
    private fun storeOf(context: Context): Routines =
        (context.applicationContext as? FluidTransitApp)?.routines ?: Routines(context)

    /**
     * Riarma TUTTO, senza chiedersi se c'e' gia': per il riavvio del
     * telefono, quando di sveglie non ne esiste piu' nessuna.
     */
    fun rescheduleAll(context: Context) = reschedule(context) { current ->
        for (r in current) {
            // Col riavvio la tendina e' vuota: il "gia' avvisato" ricordato
            // sarebbe falso, e la prima rifinitura non ripubblicherebbe.
            runCatching { alarmPrefs(context).edit().remove(notifiedKey(r.id)).remove(missingKey(r.id)).apply() }
            if (r.enabled) scheduleNextCompute(context, r) else cancel(context, r.id)
        }
    }

    /**
     * Riallinea le sveglie dopo che l'archivio e' stato sostituito da fuori (sincronizzazione, backup):
     * riparte da capo solo chi ha cambiato orario, giorni o percorso.
     *
     * Qui si chiamava [rescheduleAll], che e' per il riavvio del telefono e dimentica gli avvisi gia'
     * dati. Bastava che cambiasse UNA routine su un altro telefono e l'avviso tolto a mano di tutte
     * le altre tornava in tendina cinque secondi dopo.
     */
    fun rescheduleChanged(context: Context) = reschedule(context) { current ->
        for (r in current) {
            val armedFor = runCatching { alarmPrefs(context).getString(signatureKey(r.id), null) }.getOrNull()
            if (r.enabled && armedFor != null && armedFor != signature(r)) {
                // L'avviso in tendina parla dell'orario o del percorso di prima.
                cancel(context, r.id)
                scheduleNextCompute(context, r)
            } else {
                rescheduleIfMissing(context, r)
            }
        }
    }

    /** Una lettura parziale permette di riarmare le routine sane. Non dice quali sono sparite. */
    private fun reschedule(context: Context, arm: (List<Routines.Routine>) -> Unit) {
        val store = storeOf(context)
        synchronized(store) {
            val read = store.readForAlarms() ?: return
            if (read.original == null) cancelGone(context, read.value)
            arm(read.value)
        }
    }

    /** Disarma le sveglie delle routine che nell'archivio non ci sono piu'. */
    private fun cancelGone(context: Context, current: List<Routines.Routine>) {
        val currentIds = current.mapTo(HashSet()) { it.id }
        for (knownId in knownAlarmIds(context)) {
            if (knownId !in currentIds) cancel(context, knownId)
        }
    }

    private fun signatureKey(id: Long) = "signature:$id"

    /** Cio' da cui dipendono sveglie e consiglio. Il nome no: cambiarlo non e' una routine nuova. */
    private fun signature(r: Routines.Routine): String =
        listOf(r.anchor, r.anchorMinutes, r.days.sorted(), r.fromLat, r.fromLon, r.toLat, r.toLon).joinToString("|")

    private fun rememberSignature(context: Context, r: Routines.Routine) {
        runCatching { alarmPrefs(context).edit().putString(signatureKey(r.id), signature(r)).apply() }
    }

    /**
     * Disarma tutte le sveglie e cancella le notifiche delle routine conosciute
     * (usato su uscita da remoto `PampaAccount.onWiped`).
     */
    fun cancelAll(context: Context) {
        val ids = HashSet<Long>()
        ids += storeOf(context).list().map { it.id }
        ids += knownAlarmIds(context)
        for (id in ids) cancel(context, id)
        // Sul disco subito: la firma di una routine porta le coordinate di partenza e di arrivo.
        runCatching { alarmPrefs(context).edit().clear().commit() }
    }

    private fun knownAlarmIds(context: Context): Set<Long> = runCatching {
        alarmPrefs(context).all.keys.mapNotNull { key ->
            key.removePrefix("notified:").removePrefix("missing:").toLongOrNull()
        }.toSet()
    }.getOrDefault(emptySet())

    /**
     * Riarma solo cio' che serve: per l'avvio del processo.
     *
     * Prima `onCreate` riarmava tutto senza guardare, e quando era proprio la
     * sveglia a far nascere il processo — alle 07:15, "parti alle 08:00" —
     * `RoutineTiming.next` vedeva "dentro la finestra, niente consiglio
     * ancora" e ne armava un'altra a cinque secondi. Il giro vero era ancora
     * a meta' fra bundle, rete e RAPTOR: la seconda partenza rifaceva tutto e
     * "Esci tra 45 min" suonava due volte. Per un "arriva entro" la stessa
     * sveglia in piu' era una rifinitura, che ripubblica la notifica anche
     * dopo che l'avevi tolta. Vedi [RoutineTiming.atStart].
     */
    fun rescheduleMissing(context: Context) {
        val store = storeOf(context)
        // Una alla volta: la sveglia che ha fatto nascere il processo aspetta qui per segnare il suo scatto,
        // e tenerla ferma per tutto l'elenco farebbe riarmare anche la sua.
        for (id in store.list().map { it.id }) {
            synchronized(store) {
                store.list().firstOrNull { it.id == id }?.let { rescheduleIfMissing(context, it) }
            }
        }
    }

    private fun rescheduleIfMissing(context: Context, r: Routines.Routine) {
        if (!r.enabled) {
            cancel(context, r.id)
            return
        }
        // Le sveglie armate da una versione precedente non hanno la firma: la prendono qui.
        rememberSignature(context, r)
        val now = Instant.now().epochSecond
        val armed = armedOf(context, r.id)
        when (RoutineTiming.atStart(armed, now)) {
            RoutineTiming.StartAction.LEAVE -> Unit
            RoutineTiming.StartAction.REARM_NEXT -> scheduleNextCompute(context, r)
            RoutineTiming.StartAction.REARM_SAME ->
                setAlarm(
                    context, r.id, armed!!.phase,
                    RoutineTiming.rearmAt(armed, now) * 1000, armed.day!!,
                )
        }
    }

    /**
     * Il ricevitore segna lo scatto PRIMA di avviare il giro: da qui si
     * misura se un giro e' "ancora in corso". L'ora programmata non basta,
     * perche' una sveglia in ritardo (Doze, inesatta su Android 12 senza
     * permesso) nasce quando quell'ora e' gia' lontana.
     */
    internal fun markFired(context: Context, id: Long, phase: String, day: LocalDate) {
        val store = storeOf(context)
        synchronized(store) {
            // Una consegna gia' in viaggio quando si disarma non deve ricreare la voce.
            val now = Instant.now().epochSecond
            runCatching {
                val armed = armedOf(context, id)
                val whole = store.readForAlarms()?.takeIf { it.original == null }?.value
                if (armed == null && whole?.none { it.id == id && it.enabled } == true) return
                val at = armed?.takeIf { it.phase == phase }?.atEpoch ?: now
                alarmPrefs(context).edit()
                    .putString(id.toString(), RoutineTiming.Armed(phase, at, day, now).format())
                    .apply()
            }
        }
    }

    private fun notifiedKey(id: Long) = "notified:$id"

    private fun missingKey(id: Long) = "missing:$id"

    private fun lastNotice(context: Context, id: Long, day: LocalDate): Notice? = runCatching {
        val prefs = alarmPrefs(context)
        when {
            prefs.getLong(notifiedKey(id), Long.MIN_VALUE) != day.toEpochDay() -> null
            prefs.getBoolean(missingKey(id), false) -> Notice.MISSING
            else -> Notice.ADVICE
        }
    }.getOrNull()

    private fun markNotified(context: Context, id: Long, day: LocalDate, notice: Notice) {
        runCatching {
            alarmPrefs(context).edit().putLong(notifiedKey(id), day.toEpochDay())
                .putBoolean(missingKey(id), notice == Notice.MISSING).apply()
        }
    }

    /**
     * Pausa e riattivazione, per Oggi e per l'assistente. Stava in Oggi, e
     * l'assistente cambiava solo il flag: l'avviso restava in tendina, la
     * sveglia gia' armata suonava a vuoto senza riarmarsi, e "riattivala" non
     * armava niente.
     */
    fun setEnabled(context: Context, id: Long, enabled: Boolean) {
        val store = storeOf(context)
        store.update(id) { it.withEnabled(enabled) }
        val updated = store.list().firstOrNull { it.id == id } ?: return
        if (updated.enabled) scheduleNextCompute(context, updated) else cancel(context, id)
    }

    fun onNewTimetable(context: Context, nowEpoch: Long) {
        val store = storeOf(context)
        synchronized(store) {
            for (r in store.list()) {
                val alarm = RoutineTiming.onNewTimetable(r, nowEpoch) ?: continue
                setAlarm(context, r.id, alarm.phase, alarm.atEpoch * 1000, alarm.day)
            }
        }
    }

    private fun alarmPrefs(context: Context) =
        context.getSharedPreferences("routine_alarms", Context.MODE_PRIVATE)

    private fun armedOf(context: Context, id: Long): RoutineTiming.Armed? =
        runCatching { RoutineTiming.Armed.parse(alarmPrefs(context).getString(id.toString(), null)) }
            .getOrNull()

    /**
     * La prossima sveglia, decisa da [RoutineTiming.next].
     *
     * @param doneDay il giorno appena chiuso, che non si riprende.
     */
    fun scheduleNextCompute(context: Context, r: Routines.Routine, doneDay: LocalDate? = null) {
        rememberSignature(context, r)
        val alarm = RoutineTiming.next(r, Instant.now().epochSecond, doneDay)
        if (alarm == null) {
            runCatching { alarmPrefs(context).edit().remove(r.id.toString()).apply() }
            return
        }
        setAlarm(context, r.id, alarm.phase, alarm.atEpoch * 1000, alarm.day)
    }

    /**
     * Un giro che non e' riuscito si riprova fra un minuto, finche' l'ora
     * della routine non e' passata. Prima si richiamava la pianificazione,
     * che dentro la finestra rispondeva "fra cinque secondi": con gli orari
     * non ancora pronti, o un'eccezione che si ripeteva, erano cinque
     * secondi di attesa e un giro, all'infinito.
     */
    private fun retryLater(context: Context, r: Routines.Routine, phase: String, day: LocalDate) {
        val anchor = Routines.anchorEpoch(day, r.anchorMinutes)
        val now = Instant.now().epochSecond
        if (now + RETRY_SECONDS < anchor) {
            setAlarm(context, r.id, phase, (now + RETRY_SECONDS) * 1000, day)
        } else {
            scheduleNextCompute(context, r, doneDay = day)
        }
    }

    private const val RETRY_SECONDS = 60L

    fun cancel(context: Context, id: Long) {
        val am = context.getSystemService(AlarmManager::class.java)
        am.cancel(pending(context, id, RoutineTiming.COMPUTE))
        am.cancel(pending(context, id, RoutineTiming.REFINE))
        runCatching {
            alarmPrefs(context).edit().remove(id.toString()).remove(notifiedKey(id))
                .remove(missingKey(id)).remove(signatureKey(id)).apply()
        }
        // Anche l'avviso gia' in tendina: una routine messa in pausa o
        // eliminata lasciava "Esci tra 25 min" sullo schermo, e toccarlo
        // (per una routine cancellata) non faceva niente.
        runCatching { FluidNotify.get(context).cancel(TransitNotify.routineMessageId(id)) }
        // E quello pubblicato a mano fino alla 2.0.0, che puo' essere ancora
        // in tendina dopo l'aggiornamento.
        runCatching {
            context.getSystemService(NotificationManager::class.java).cancel(id.toInt())
        }
    }

    internal fun setAlarm(context: Context, id: Long, phase: String, atMillis: Long, day: LocalDate) {
        val am = context.getSystemService(AlarmManager::class.java)
        // Ricordare cosa si e' armato e per quando: senza, all'avvio del
        // processo non si distingue "sveglia che sta per suonare" da "sveglia
        // appena suonata che ha fatto nascere il processo".
        runCatching {
            alarmPrefs(context).edit()
                .putString(id.toString(), RoutineTiming.Armed(phase, atMillis / 1000, day).format())
                .apply()
        }
        // Da Android 12 la sveglia esatta e' un permesso che puo' mancare:
        // si chiede PRIMA, invece di aspettare la SecurityException. Il
        // manifest dichiara SCHEDULE_EXACT_ALARM fino ad Android 12L (che li'
        // e' concesso di base) e USE_EXACT_ALARM dal 13.
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        val exact = canExact && runCatching {
            am.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP, atMillis, pending(context, id, phase, day),
            )
        }.isSuccess
        if (!exact) {
            // Senza il permesso delle sveglie esatte: meglio in ritardo che mai.
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pending(context, id, phase, day))
        }
    }

    private fun pending(context: Context, id: Long, phase: String, day: LocalDate? = null): PendingIntent {
        val intent = Intent(context, RoutineReceiver::class.java)
            .setAction(ACTION)
            .putExtra("id", id)
            .putExtra("phase", phase)
        // Il giorno della routine viaggia con la sveglia: quella delle 23:35
        // e' della routine di domani alle 00:20, e il giro deve saperlo.
        if (day != null) intent.putExtra("day", day.toEpochDay())
        // requestCode per (routine, posto): la pianificazione e l'avviso
        // stanno nello stesso posto — la prima arma il secondo — e le
        // rifiniture nel loro. Gli stessi numeri di prima, cosi' le sveglie
        // gia' armate da una versione vecchia si possono ancora cancellare.
        val code = (id * 2 + if (phase == RoutineTiming.REFINE) 1 else 0).toInt()
        return PendingIntent.getBroadcast(
            context, code, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /**
     * Il giro di calcolo: bundle + ritardi live + RAPTOR, poi la notifica
     * "esci alle" e le rifiniture man mano che l'uscita si avvicina.
     */
    fun runComputation(context: Context, id: Long, phase: String, day: LocalDate, whenDone: () -> Unit) {
        val app = context.applicationContext as FluidTransitApp
        app.applicationScope.launch(Dispatchers.IO) {
            val store = storeOf(app)
            var started: Routines.Routine? = null
            try {
                val r = readForAlarm(app, store, id, phase, day) ?: return@launch
                started = r
                computeAndNotify(app, r, phase, day, Instant::now)
            } catch (_: Exception) {
                // Il lettore degli orari puo' essere cambiato durante il calcolo.
                // Anche il nuovo tentativo appartiene solo alla routine di partenza.
                runCatching {
                    val r = started ?: return@runCatching
                    synchronized(store) {
                        if (stillCurrent(app, store, r, phase, day)) retryLater(app, r, phase, day)
                    }
                }
            } finally {
                whenDone()
            }
        }
    }

    /**
     * La routine da calcolare. Se il file non si legge lo scatto si ripete, ma solo per il suo giorno. Una
     * voce rovinata invece resta rovinata: riprovarci vorrebbe dire svegliare il telefono ogni minuto, per
     * sempre. Dopo la pulizia non c'e' piu' uno scatto da ripetere.
     */
    internal fun readForAlarm(
        context: Context, store: Routines, id: Long, phase: String, day: LocalDate,
    ): Routines.Routine? = synchronized(store) {
        val read = store.readForAlarms()
        if (read == null && !day.isBefore(LocalDate.now(Ftb.ROME))) {
            val armed = armedOf(context, id)
            if (armed != null && armed.phase == phase && (armed.day == null || armed.day == day)) {
                setAlarm(context, id, phase, (Instant.now().epochSecond + RETRY_SECONDS) * 1000, day)
            }
        }
        read?.value?.firstOrNull { it.id == id }?.takeIf { it.enabled }
    }

    /** Il nome non conta: chi lo cambia non riarma la sveglia, e fermarsi qui la spegnerebbe. */
    private fun stillCurrent(
        context: Context, store: Routines, r: Routines.Routine, phase: String, day: LocalDate,
    ): Boolean = readForAlarm(context, store, r.id, phase, day)?.let { signature(it) == signature(r) } == true

    private suspend fun computeAndNotify(
        app: FluidTransitApp, r: Routines.Routine, phase: String, day: LocalDate, clock: () -> Instant,
    ) {
        val store = storeOf(app)
        val anchorEpoch = Routines.anchorEpoch(day, r.anchorMinutes)
        if (r.waitingForTimetable && RoutineTiming.adviceBelongsTo(r.lastComputeEpoch, anchorEpoch) &&
            clock().epochSecond >= anchorEpoch
        ) {
            synchronized(store) {
                if (stillCurrent(app, store, r, phase, day)) scheduleNextCompute(app, r, doneDay = day)
            }
            return
        }

        // L'attesa e' corta di proposito: questo giro nasce da un
        // BroadcastReceiver, che il sistema non lascia lavorare a lungo.
        // Trenta secondi erano una richiesta di essere uccisi.
        val ready = withTimeoutOrNull(BUNDLE_WAIT_MS) {
            app.bundleManager.state.filterIsInstance<BundleManager.BundleState.Ready>().first()
        } ?: run {
            // E soprattutto: si RIARMA. Prima si usciva e basta, e quella
            // routine non si sarebbe piu' fatta viva — nessun errore, nessun
            // avviso, semplicemente non suonava mai piu'.
            synchronized(store) {
                if (stillCurrent(app, store, r, phase, day)) retryLater(app, r, phase, day)
            }
            return
        }
        val reader = ready.reader

        // I ritardi di ADESSO: un giro di realtime prima del calcolo.
        runCatching {
            app.realtime.refreshVehicles()
            app.realtime.refreshDelays()
            app.realtime.refreshPredictions()
        }
        val resolvedDelays = runCatching {
            val v = app.realtime.vehicles.value
            if (v != null) {
                dev.antigravity.fluidtransit.ui.map.resolveRt(reader, v, app.realtime.delays.value)
            } else {
                null
            }
        }.getOrNull()
        val (now, result) = RoutineTiming.calculateInQueue(app.routingDispatcher, clock) { start ->
            val live = Raptor.Realtime(
                if (app.realtime.delaysFresh(start.epochSecond)) resolvedDelays?.delayByTrip.orEmpty() else emptyMap(),
                resolvedDelays?.canceledTrips ?: app.canceledTrips.value,
                start.epochSecond,
                live = app.departureBoards.live(reader),
            )
            RoutineTiming.calculate(r, day, start, reader, app.raptorFor(reader), live)
        }
        val advice = result.journey?.let { journey ->
            val firstRide = journey.legs.filterIsInstance<Raptor.Leg.Ride>().firstOrNull()
            RoutineText.advice(
                leaveHm = hm(journey.departure),
                line = firstRide?.let { reader.routeShortName(it.route).ifEmpty { reader.routeLongName(it.route) } },
                busHm = firstRide?.let { hm(it.departure) },
                boardStop = firstRide?.let { reader.stopName(it.boardStop) },
            )
        }
        finishCalculation(app, store, r, phase, day, now, result, advice, clock) { app.ancoraCorrente(reader) }
        runCatching { dev.antigravity.fluidtransit.ui.widget.RoutineWidget().updateAll(app) }
    }

    /** Fra l'ultima lettura, la scrittura, l'avviso e la sveglia non deve passare
     * una pausa o una cancellazione. Rete, ricerca e widget restano fuori dal monitor. */
    internal fun finishCalculation(
        app: Context, store: Routines, r: Routines.Routine, phase: String, day: LocalDate,
        now: Instant, result: RoutineTiming.Calculation, advice: String? = null,
        clock: () -> Instant = Instant::now, sameTimetable: () -> Boolean = { true },
    ): Unit = synchronized(store) {
        if (!stillCurrent(app, store, r, phase, day)) return@synchronized
        val id = r.id
        val anchorEpoch = Routines.anchorEpoch(day, r.anchorMinutes)
        val previous = lastNotice(app, id, day)
        val journey = result.journey
        val nm = app.getSystemService(NotificationManager::class.java)
        // Se non sta per arrivare un consiglio a sostituirlo, l'avviso
        // degli orari mancanti resterebbe in tendina anche dopo il recupero.
        if (result.warning == null && previous == Notice.MISSING &&
            (journey == null || phase == RoutineTiming.PLAN)
        ) {
            runCatching { FluidNotify.get(app).cancel(TransitNotify.routineMessageId(id)) }
        }
        if (journey == null) {
            // Il consiglio che c'era, se c'era: lo si legge PRIMA di
            // azzerarlo. Appartiene a questa occorrenza e non e' gia' quello
            // di ieri (l'uscita cade nelle ore attorno all'ancora).
            val consigliatoPrima = r.lastAdviceEpoch.takeIf {
                RoutineTiming.adviceBelongsTo(it, anchorEpoch)
            }
            val saved = store.update(id) { result.withoutBus(it, now.epochSecond) }
            if (saved == SaveResult.UNCHANGED) return@synchronized
            if (saved == SaveResult.READ_FAILED) {
                retryLater(app, r, phase, day)
                return@synchronized
            }
            if (result.missing) {
                // PLAN resta silenziosa. Senza orari non si rifanno tre giri
                // di rete ogni minuto: l'arrivo del bundle anticipa la sveglia.
                if (result.notifyMissing(phase, previous)) {
                    val posted = postAdvice(
                        app, nm, id, day,
                        title = RoutineText.missingTitle(r.label.ifEmpty { r.toName }),
                        text = requireNotNull(result.warning).message,
                        onlyAlertOnce = true,
                        active = activeNotifications(nm),
                    )
                    if (posted) markNotified(app, id, day, Notice.MISSING)
                }
                // Senza il consiglio sul disco onNewTimetable non sa di doverci
                // richiamare. L'avviso gia' dato resta segnato a parte. La pianificazione
                // invece passa comunque all'avviso: ripeterla vorrebbe dire tacere fino in fondo.
                if (saved == SaveResult.WRITE_FAILED && phase != RoutineTiming.PLAN) {
                    retryLater(app, r, phase, day)
                    return@synchronized
                }
                val next = if (phase == RoutineTiming.PLAN && previous == null) {
                    maxOf(anchorEpoch - RoutineTiming.COMPUTE_LEAD_SECONDS, now.epochSecond + RoutineTiming.NOW_DELAY_SECONDS)
                } else anchorEpoch
                if (now.epochSecond < anchorEpoch) {
                    setAlarm(app, id, RoutineTiming.COMPUTE, next * 1000, day)
                    // Se lo scambio e' avvenuto durante il calcolo, il
                    // collettore puo' aver letto ancora il consiglio vecchio.
                    if (!sameTimetable()) onNewTimetable(app, now.epochSecond)
                } else {
                    scheduleNextCompute(app, r, doneDay = day)
                }
                return@synchronized
            }
            // Il bus di cui la notifica parlava non c'e' piu': lo si DICE.
            // Prima il giro finiva in silenzio e l'"Esci tra 25 min" restava
            // in tendina per un bus cancellato. Dalla PLAN niente: non
            // aveva notificato niente, e non c'e' nulla da ritrattare.
            if (consigliatoPrima != null && phase != RoutineTiming.PLAN) {
                // Suona anche se sostituisce un "Esci tra": e' una notizia
                // nuova, non un aggiornamento dello stesso consiglio.
                postAdvice(
                    app, nm, id, day,
                    title = RoutineText.busGoneTitle(r.label.ifEmpty { r.toName }),
                    text = RoutineText.busGone(consigliatoPrima),
                    onlyAlertOnce = false,
                    active = activeNotifications(nm),
                )
            }
            scheduleNextCompute(app, r, doneDay = day)
            return@synchronized
        }

        val leave = journey.departure
        val secondsToLeave = (leave.epochSecond - clock().epochSecond).toInt()
        val minutes = dev.antigravity.fluidtransit.routing.Times.toMinutes(secondsToLeave)
        requireNotNull(advice)
        val saved = store.update(id) {
            Routines.Routine(
                it.id, it.label, it.fromLat, it.fromLon, it.toLat, it.toLon, it.toName,
                it.days, it.anchor, it.anchorMinutes, it.enabled,
                lastAdviceEpoch = leave.epochSecond,
                lastAdviceText = advice,
                lastComputeEpoch = now.epochSecond,
                coverageNote = result.warning?.title.orEmpty(),
            )
        }

        if (saved == SaveResult.UNCHANGED) return@synchronized
        if (saved == SaveResult.READ_FAILED) {
            retryLater(app, r, phase, day)
            return@synchronized
        }

        // La pianificazione di un "arriva entro": l'ora di uscita adesso si
        // sa, e l'avviso si arma tre quarti d'ora prima. Niente notifica: e'
        // presto, e il consiglio lo mostrano gia' Oggi e il widget.
        if (phase == RoutineTiming.PLAN) {
            val alertAt = maxOf(
                leave.epochSecond - RoutineTiming.COMPUTE_LEAD_SECONDS,
                clock().epochSecond + RoutineTiming.NOW_DELAY_SECONDS,
            )
            setAlarm(app, id, RoutineTiming.COMPUTE, alertAt * 1000, day)
            return@synchronized
        }

        val title = when {
            minutes <= 1 -> "Esci ora — ${r.label.ifEmpty { r.toName }}"
            // Con le parole delle durate del resto dell'app: il primo giro
            // parte quarantacinque minuti prima, e piu' in la' di un'ora
            // "Esci tra 72 min" e' un numero da dividere.
            else -> "Esci tra " +
                dev.antigravity.fluidtransit.routing.Times.durationLabel(secondsToLeave) +
                " — ${r.label.ifEmpty { r.toName }}"
        }
        // Una rifinitura aggiorna l'avviso che c'e', non lo resuscita: chi
        // l'ha tolto dalla tendina ha detto che non lo vuole, e ripubblicarlo
        // "solo per aggiornarlo" lo faceva risuonare (`onlyAlertOnce` non vale
        // per una notifica che non esiste piu').
        val active = activeNotifications(nm)
        val ancoraInTendina = active?.let { TransitNotify.routineOnScreen(FluidNotify.get(app), it, id) } ?: true
        // ...ma solo se l'ha tolto qualcuno. Se la tendina e' vuota perche' il
        // telefono si e' riavviato, o il processo e' morto fra il salvataggio
        // e la notifica, l'avviso di questa occorrenza non e' mai stato
        // pubblicato e la rifinitura e' l'unica che puo' farlo.
        val alert = RoutineTiming.adviceAlert(phase, previous, ancoraInTendina)
        if (alert != Alert.SKIP) {
            val posted = postAdvice(
                app, nm, id, day,
                title = title,
                text = result.warning?.let { "$advice · ${it.title}" } ?: advice,
                onlyAlertOnce = alert == Alert.SILENT,
                active = active,
            )
            if (posted) markNotified(app, id, day, Notice.ADVICE)
        }

        // Le rifiniture: si ricalcola avvicinandosi all'uscita, coi ritardi
        // freschi. Dopo l'ultima, si arma il prossimo giorno buono.
        val nowMs = clock().toEpochMilli()
        val refineAt = listOf(
            leave.toEpochMilli() - 12 * 60_000,
            leave.toEpochMilli() - 2 * 60_000,
        ).firstOrNull { it > nowMs + 30_000 }
        if (refineAt != null) {
            setAlarm(app, id, RoutineTiming.REFINE, refineAt, day)
        } else {
            // Oggi e' fatta: il prossimo giorno buono, non "fra cinque
            // secondi" perche' l'ora della routine non e' ancora passata.
            scheduleNextCompute(app, r, doneDay = day)
        }
    }

    /**
     * Pubblica l'avviso della routine con `FluidNotify` e, se e' partito,
     * toglie quello rimasto dalla 2.0.0. Toccarlo apre *quel* viaggio (fino
     * alla 1.x non apriva niente, e quel nulla sembrava un'app rotta):
     * l'indirizzo lo scrive [TransitNotify.routineMessage], col giorno dentro.
     *
     * Vero solo se Android l'ha accettato: con le notifiche spente o il canale
     * `routine` tolto `FluidNotify` lo registra per "Le notifiche non
     * arrivano?" e qui non si segna come avvisato, cosi' la rifinitura ci
     * riprova.
     */
    private fun postAdvice(
        app: Context,
        nm: NotificationManager,
        id: Long,
        day: LocalDate,
        title: String,
        text: String,
        onlyAlertOnce: Boolean,
        active: List<StatusBarNotification>?,
    ): Boolean {
        val result = runCatching {
            FluidNotify.get(app).post(TransitNotify.routineMessage(id, day, title, text, onlyAlertOnce))
        }.getOrNull()
        if (result?.posted != true) return false
        TransitNotify.cancelLegacyRoutine(nm, active, id)
        return true
    }

    /** La tendina dell'app, o null se Android non la da' (si presume piena). */
    private fun activeNotifications(nm: NotificationManager): List<StatusBarNotification>? =
        runCatching { nm.activeNotifications.toList() }.getOrNull()

    /** Quanto si aspetta il bundle dentro il giro di una sveglia. */
    private const val BUNDLE_WAIT_MS = 8_000L

    /** L'orologio e' quello di tutta l'app: qui era riscritto in casa. */
    private fun hm(i: Instant): String =
        dev.antigravity.fluidtransit.routing.Times.hhmm(i.epochSecond)
}

/** La sveglia di una routine: calcola e notifica, poi riarma. */
class RoutineReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra("id", -1)
        if (id < 0) return
        val phase = intent.getStringExtra("phase") ?: RoutineTiming.COMPUTE
        // Le sveglie armate da una versione vecchia non hanno il giorno:
        // per quelle vale oggi, com'era.
        val day = if (intent.hasExtra("day")) {
            LocalDate.ofEpochDay(intent.getLongExtra("day", 0))
        } else {
            LocalDate.now(Ftb.ROME)
        }
        RoutineScheduler.markFired(context, id, phase, day)
        val pending = goAsync()
        RoutineScheduler.runComputation(context, id, phase, day) { pending.finish() }
    }
}

/** Al riavvio le sveglie non esistono piu': si riarmano tutte. */
class RoutineBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            RoutineScheduler.rescheduleAll(context)
        }
    }
}
