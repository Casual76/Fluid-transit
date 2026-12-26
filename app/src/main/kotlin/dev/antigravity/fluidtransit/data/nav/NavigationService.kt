package dev.antigravity.fluidtransit.data.nav

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import dev.antigravity.fluidengine.foundation.live.FluidLiveOutcome
import dev.antigravity.fluidengine.notify.FluidNotify
import dev.antigravity.fluidtransit.FluidTransitApp
import dev.antigravity.fluidtransit.data.notify.TransitNotify
import dev.antigravity.fluidtransit.routing.Ftb
import dev.antigravity.fluidtransit.routing.JourneyText
import dev.antigravity.fluidtransit.routing.NavArrival
import dev.antigravity.fluidtransit.routing.Times
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * Il foreground service della navigazione (Fase 7).
 *
 * Il tipo di servizio segue il modo viaggio, come impone Android 14+:
 * `location` SOLO in Preciso, `dataSync` negli altri — dichiararli
 * entrambi nel manifest e sceglierne uno all'avvio e' il compromesso
 * previsto dal piano.
 *
 * Il progresso e' orari + ritardi live (il GPS raffina in Preciso, quando
 * si potra' provare sul device). Gli avvisi decisi: PENULTIMA fermata con
 * suono e vibrazione, richiamo alla discesa. A viaggio finito (o perso) —
 * scelta esplicita dell'utente — la sessione in app (`NavigationHolder`) e
 * l'avviso finale in tendina (`nav-alert`) restano finche' non tocchi
 * Termina; la Live Update promossa Android 16 invece si conclude e il
 * servizio esce dal foreground entrando in consumo minimo (niente poll,
 * niente GPS) per rispettare le linee guida sui Live Update e il tetto di
 * Android 15+ sui foreground service `dataSync`.
 */
class NavigationService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /**
     * Coda sul thread principale usata per serializzare tutte le chiamate a
     * `FluidNotify` (`foreground`, `publish`, `finish`, `remove`, `post`, `cancel`)
     * contro [activeSessionId]: cosi' una pubblicazione accodata da un giro di
     * sfondo non puo' mai girare dopo `terminate()`, `onDestroy()` o l'avvio di
     * un secondo viaggio e ricreare una notifica orfana.
     */
    private val mainHandler = Handler(Looper.getMainLooper())
    private var nextSessionId = 0L

    @Volatile
    private var activeSessionId = 0L

    /**
     * Vero se la chiusura arriva da [terminate] (Termina dalla notifica o timeout FGS).
     * Il Termina dentro l'app passa invece da `NavigationHolder.stop` e imposta
     * `navigation.stopRequested`, anch'esso controllato in [onDestroy].
     */
    @Volatile
    private var terminatedByUser = false

    // Questi quattro li scrive il thread principale — `onStartCommand`, il
    // listener della posizione — e li legge il giro di calcolo, che gira sul
    // pool di sfondo. Senza `@Volatile` non c'e' barriera fra le due parti:
    // il giro puo' vedere un piano ancora a meta', o una posizione con le
    // coordinate di prima. Una posizione sbagliata qui non e' un dettaglio:
    // e' il numero da cui esce "Scendi alla prossima".
    @Volatile
    private var plan: NavPlan? = null

    /**
     * Chi decide quando vibrare. Si riazzera con un piano nuovo, e da sola
     * al cambio di tappa.
     */
    @Volatile
    private var alerts = NavAlerts(ALIGHT_RADIUS_M)

    /**
     * Per quale (bundle, tappa) il fuoco e' gia' stato calcolato.
     *
     * Il fuoco costa la decodifica della polilinea del pattern — qualche
     * migliaio di varint — e non cambia finche' non cambia la tappa. A ogni
     * giro sarebbe quattro volte al minuto per niente.
     */
    @Volatile
    private var focusKey: Pair<Long, Int>? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Compatibilita' con eventuali intent storici ACTION_STOP (dalla Fase 3
        // l'azione Termina passa dal ricevitore con epoch di FluidNotify).
        if (intent?.action == ACTION_STOP) {
            terminate()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_TICK) {
            // La sveglia del giro (vedi [aspettaIlGiro]). Senza piano il
            // processo e' rinato dopo essere stato ucciso e non c'e' piu'
            // niente da seguire: il piano sta solo in memoria.
            if (plan == null) {
                stopSelf()
                return START_NOT_STICKY
            }
            // Il blocco va preso QUI, sul thread principale, prima che la
            // sveglia rilasci il suo: il giro riparte su un altro thread, e
            // in quel passaggio la CPU puo' riaddormentarsi.
            acquireLap()
            ticks.trySend(Unit)
            return START_NOT_STICKY
        }
        val app = application as FluidTransitApp
        val incoming = app.navigation.pendingPlan
        if (incoming == null && plan == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        var newTripStarted = false
        if (incoming != null) {
            // Il giro del viaggio di prima si ferma PRIMA di cambiare piano.
            // Se era a meta' della sua attesa di rete, finiva il lavoro e
            // pubblicava lo stato, il fuoco e gli avvisi del viaggio vecchio
            // sopra quelli del nuovo.
            loopJob?.cancel()
            loopJob = null
            cancelAlarm()
            rideEnds.clear()
            // Nuova sessione di notifica: svuota la coda di pubblicazioni del
            // viaggio precedente e chiude la sua voce Live Update PRIMA del
            // nuovo `foreground()`, cosi' `FluidLiveUpdates` assegna un nuovo
            // `epoch` e un vecchio "Termina" o `deleteIntent` di A non puo'
            // fermare ne' sopprimere il viaggio B.
            mainHandler.removeCallbacksAndMessages(null)
            terminatedByUser = false
            activeSessionId = ++nextSessionId
            newTripStarted = true
            runCatching { FluidNotify.get(this).liveUpdates.remove(TransitNotify.LIVE_NAV_ID) }
            runCatching { FluidNotify.get(this).cancel(TransitNotify.NAV_ALERT_MSG_ID) }
            plan = incoming
            app.navigation.pendingPlan = null
            alerts = NavAlerts(ALIGHT_RADIUS_M)
            focusKey = null
            // L'ultimo stato e' quello del viaggio di PRIMA: se il primo giro
            // del nuovo trovava il bundle a meta' scambio, ripeteva le frasi
            // del viaggio precedente; e lo scambio degli orari lo usa per
            // sapere quale tappa e' in corso.
            lastState = null
            // Piano, fuoco e stato cambiano insieme: prima la card restava
            // sulle frasi del viaggio precedente finche' il primo giro del
            // nuovo non finiva di aspettare la rete.
            app.navigation.publish(preparing(incoming))
            app.navigation.publishFocus(null)
            app.navigation.publishPlan(incoming)
        } else if (activeSessionId == 0L) {
            activeSessionId = ++nextSessionId
        }
        val sessionId = activeSessionId

        ensureChannels()
        val mode = TravelModeStore(this).mode
        if (newTripStarted || lastState?.phase !in setOf("arrived", "lost")) {
            startInForeground(mode, sessionId)
        }
        startLocation(mode)
        loop(app, mode, sessionId)
        // Non sticky: il piano sta solo in memoria. Un riavvio del sistema
        // arrivava con intent nullo e senza piano, e l'unica cosa che poteva
        // fare era fermarsi senza aver mai chiamato startForeground — il
        // viaggio perso in silenzio, o una RemoteServiceException.
        return START_NOT_STICKY
    }

    /** Fine del viaggio decisa da fuori: Termina, o il sistema. */
    private fun terminate() {
        val app = application as FluidTransitApp
        terminatedByUser = true
        activeSessionId = 0L
        mainHandler.removeCallbacksAndMessages(null)
        loopJob?.cancel()
        loopJob = null
        cancelAlarm()
        releaseLap()
        runCatching { FluidNotify.get(this).liveUpdates.remove(TransitNotify.LIVE_NAV_ID) }
        runCatching { FluidNotify.get(this).cancel(TransitNotify.NAV_ALERT_MSG_ID) }
        runCatching { getSystemService(NotificationManager::class.java).cancel(ALERT_ID) }
        app.navigation.publish(null)
        app.navigation.publishFocus(null)
        app.navigation.publishPlan(null)
        stopSelf()
    }

    /** Termina solo se il tasto appartiene ancora alla sessione di viaggio corrente. */
    private fun terminateIfSession(sessionId: Long) {
        if (activeSessionId == sessionId) terminate()
    }

    /**
     * Android 15+ da' a un foreground service `dataSync` sei ore ogni
     * ventiquattro, poi chiama questo e, se il servizio non si ferma da se',
     * manda l'app in crash con ForegroundServiceDidNotStopInTimeException.
     * Anche su viaggi molto lunghi (prima che scatti l'uscita dal foreground
     * all'arrivo) il timeout chiude la sessione in modo ordinato invece di
     * andare in crash in background.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        terminate()
    }

    /** La stessa cosa, per il sistema che chiama la forma a un argomento. */
    override fun onTimeout(startId: Int) {
        terminate()
    }

    private fun startInForeground(mode: TravelMode, sessionId: Long) {
        // Il tipo segue il PERMESSO EFFETTIVO, non il modo scelto.
        //
        // Da Android 14 dichiarare un foreground service di tipo `location`
        // senza avere il permesso di posizione e' una SecurityException:
        // bastava scegliere il modo Preciso in Impostazioni e negare il
        // permesso perche' l'app morisse all'avvio del viaggio. E il tipo
        // `location` era comunque una dichiarazione a vuoto, visto che il
        // servizio la posizione non la legge.
        val granted = android.content.pm.PackageManager.PERMISSION_GRANTED
        val hasLocation =
            checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == granted ||
                checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == granted
        val type = if (mode.usesGps && hasLocation) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        }
        val liveNotif = FluidNotify.get(this).liveUpdates.foreground(
            update = TransitNotify.tripLiveUpdate(
                plan = plan,
                state = lastState,
                onStop = { terminateIfSession(sessionId) },
            ),
            notificationId = NOTIFICATION_ID,
        )
        runCatching {
            startForeground(NOTIFICATION_ID, liveNotif, type)
        }.onFailure {
            // Ultima rete: senza foreground il sistema ferma il servizio, ma
            // portarsi dietro l'app in un crash sarebbe peggio.
            runCatching {
                startForeground(
                    NOTIFICATION_ID,
                    liveNotif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            }
        }
    }

    /**
     * Il giro in corso. Un Job, non un flag.
     *
     * Il ciclo esce da se' quando il viaggio finisce, e il servizio resta
     * vivo per scelta esplicita: con un flag che nessuno riazzerava, il
     * SECONDO viaggio della sessione non ripartiva piu'. `onStartCommand`
     * arrivava sulla stessa istanza, trovava il flag alzato, non rilanciava
     * niente — e la notifica restava ferma sull'ultima frase del viaggio
     * precedente, senza che niente lo facesse capire.
     */
    private var loopJob: kotlinx.coroutines.Job? = null

    /** Il giro di rete in corso, se c'e': vedi il ciclo. */
    private var netJob: kotlinx.coroutines.Job? = null

    // --- dove sei ---------------------------------------------------------
    //
    // Il modo Preciso prometteva il GPS dal giorno in cui e' nato — il tipo
    // di foreground service lo dichiarava perfino al sistema — ma nessuna
    // riga leggeva la posizione: la navigazione decideva ogni cosa
    // dall'orologio. "Cammina verso TORRE GALLI" senza mai dire quanto
    // manca, e la discesa annunciata su una tabella oraria invece che su
    // dove sei davvero.
    //
    // Qui si usa LocationManager e non FusedLocationProvider: quest'ultimo
    // arriva con Play Services, che l'app non ha, e per "quanti metri mancano
    // a quella fermata" il provider di sistema basta e avanza.

    @Volatile
    private var here: android.location.Location? = null

    private var locationListener: android.location.LocationListener? = null

    /**
     * Quando e' finita ogni corsa del piano, per tappa: il piu' tardo fra
     * l'orario di discesa e il giro in cui ce ne siamo accorti. Da li'
     * decorre la camminata che segue ([NavArrival.walkStart]).
     */
    private val rideEnds = ConcurrentHashMap<Int, Long>()

    @Synchronized
    private fun startLocation(mode: TravelMode) {
        if (!mode.usesGps || locationListener != null) return
        val granted = android.content.pm.PackageManager.PERMISSION_GRANTED
        val fine = checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) == granted
        val coarse =
            checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) == granted
        if (!fine && !coarse) return
        val lm = getSystemService(android.location.LocationManager::class.java) ?: return
        val provider = when {
            fine && runCatching {
                lm.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER)
            }.getOrDefault(false) -> android.location.LocationManager.GPS_PROVIDER

            runCatching {
                lm.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER)
            }.getOrDefault(false) -> android.location.LocationManager.NETWORK_PROVIDER

            else -> return
        }
        val listener = android.location.LocationListener { loc -> here = loc }
        runCatching {
            lm.requestLocationUpdates(
                provider,
                LOCATION_INTERVAL_MS,
                LOCATION_METERS,
                listener,
                android.os.Looper.getMainLooper(),
            )
            // Il primo dato senza aspettare il primo fix: se c'e' qualcosa di
            // recente in cassa, vale gia'.
            here = lm.getLastKnownLocation(provider)
            locationListener = listener
        }
    }

    @Synchronized
    private fun stopLocation() {
        val l = locationListener ?: return
        locationListener = null
        here = null
        runCatching {
            getSystemService(android.location.LocationManager::class.java)?.removeUpdates(l)
        }
    }

    /**
     * Metri fra dove siamo e un punto, -1 se non si sa.
     *
     * Un fix vecchio non dice piu' dove sei: meglio non dire niente che dire
     * una distanza presa da dove eri dieci minuti fa. E lo stesso vale per
     * uno impreciso: con la sola posizione approssimativa il punto e' sfumato
     * a qualche chilometro, e i metri che ne uscivano erano inventati — a
     * bordo bastavano a far scattare "Stai per arrivare" a molte fermate
     * dalla discesa. Vedi [NavFix].
     */
    private fun metersTo(lat: Double, lon: Double): Int {
        if (lat == 0.0 && lon == 0.0) return -1
        val p = here ?: return -1
        val ageNanos = android.os.SystemClock.elapsedRealtimeNanos() - p.elapsedRealtimeNanos
        if (!NavFix.usable(ageNanos, p.hasAccuracy(), p.accuracy)) return -1
        return dev.antigravity.fluidtransit.routing.BundleReader
            .haversine(p.latitude, p.longitude, lat, lon)
            .toInt()
    }

    private fun loop(app: FluidTransitApp, mode: TravelMode, sessionId: Long) {
        loopJob?.cancel()
        loopJob = scope.launch {
            while (true) {
                // La CPU resta sveglia per la durata del giro, non fra un
                // giro e l'altro: vedi [aspettaIlGiro].
                acquireLap()
                val p0 = plan ?: break
                // Prima la rete, poi tutto il resto su UNA fotografia del
                // bundle. Lo scambio degli orari puo' arrivare proprio mentre
                // si aspetta la rete — basta aprire l'app sul bus — e
                // rileggere il bundle dopo voleva dire usare gli indici del
                // piano vecchio sul file nuovo: fermate di un'altra corsa, e
                // un "Scendi qui" in mezzo al viaggio.
                //
                // Tutto il corpo e' sotto rete, perche' lo scope non ha un
                // gestore di eccezioni e una qualunque eccezione portava giu'
                // il processo. Ma la cancellazione passa: `runCatching` la
                // inghiottiva, e un giro superato da un viaggio nuovo finiva
                // il suo lavoro e lo pubblicava sopra quello nuovo.
                // La rete in un giro suo, aspettato al massimo [NET_WAIT_MS].
                //
                // Le due chiamate hanno trenta secondi di timeout ciascuna, e
                // con la rete appesa — una galleria, una zona morta — il
                // ciclo restava fermo fino a un minuto: niente posizione
                // ricalcolata, niente "scendi qui", la card congelata proprio
                // mentre si viaggia. Un timeout attorno non basta, perche'
                // la chiamata bloccante non si interrompe e withContext ne
                // aspetta comunque la fine: il giro continua per conto suo,
                // e il ciclo va avanti con quello che c'e'. Uno solo per
                // volta: finche' il precedente e' in corso, si aspetta quello.
                val giro = netJob?.takeIf { it.isActive } ?: scope.launch {
                    try {
                        app.realtime.refreshVehicles()
                        app.realtime.refreshDelays()
                        // Le previsioni per fermata, che il servizio deve
                        // rinfrescare da se'. Il conto alla rovescia, "La 20 e'
                        // a 2 fermate" e "scendi" vengono da
                        // `departureBoards.live()`, dove le previsioni hanno la
                        // precedenza sul modello dei ritardi fino a 45 minuti
                        // di eta': se nessuno le rinfresca restano quelle
                        // dell'ultima volta che una schermata le ha chieste.
                        // E nessun altro lo fa qui: la pompa dei tabelloni si
                        // ferma cinque secondi dopo l'ultimo tabellone
                        // osservato, il giro della mappa gira solo con un
                        // pannello aperto ("Avvia" lo chiude) e a telefono
                        // bloccato il ciclo di vita ferma tutto. Con +1 min
                        // alla partenza e +6 otto minuti dopo, la card
                        // continuava a contare su +1: bus in arrivo dichiarato
                        // con il mezzo lontano, "Scendi" in anticipo di tutto
                        // il ritardo accumulato. E' condizionale (ETag, 304) e
                        // non fa niente fuori dal proxy; sta sotto lo stesso
                        // try e la stessa attesa dei ritardi.
                        app.realtime.refreshPredictions()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Senza rete si calcola con quello che c'e'.
                    }
                }.also { netJob = it }
                kotlinx.coroutines.withTimeoutOrNull(NET_WAIT_MS) { giro.join() }
                ensureActive()
                if (plan !== p0) break
                val bundle = readerOrNull(app)
                // Gli orari si sono scambiati sotto i piedi? Il piano si
                // rilegge sul bundle nuovo, o — se la corsa non c'e' piu' — la
                // navigazione si ferma e lo dice.
                val p = try {
                    followSwap(app, p0, bundle)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    p0
                }
                if (p == null) {
                    val perso = lostState(p0)
                    lastState = perso
                    app.navigation.publish(perso)
                    app.navigation.publishFocus(null)
                    finishLive(sessionId, TransitNotify.tripOutcome(perso))
                    maybeAlert(sessionId, perso)
                    endOfTrip(p0)
                    break
                }
                val state = try {
                    computeState(app, p, bundle)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (state != null) {
                    ensureActive()
                    lastState = state
                    app.navigation.publish(state)
                    if (state.phase == "arrived") {
                        // La Live Update promossa si conclude (regola Android 16:
                        // mai lasciare promossa una notifica a viaggio finito) e
                        // il servizio esce dal foreground. Se Android lo ferma
                        // dopo un minuto in background, `onDestroy` preserva lo
                        // stato in app (`NavigationHolder`) e l'avviso finale in
                        // tendina (`nav-alert`) finche' l'utente non tocca Termina.
                        finishLive(sessionId, TransitNotify.tripOutcome(state))
                        maybeAlert(sessionId, state)
                        endOfTrip(p)
                        break
                    } else {
                        publishLive(sessionId, p, state)
                        maybeAlert(sessionId, state)
                    }
                }
                releaseLap()
                aspettaIlGiro(mode.pollSeconds * 1000L)
            }
        }.also { job ->
            // Il ciclo esce da piu' parti (arrivo, orari persi, nuovo piano,
            // Termina): il blocco si libera in un punto solo.
            //
            // Solo se il giro e' ancora quello corrente: un piano nuovo
            // annulla il vecchio e lancia subito il suo, e l'handler del
            // vecchio scatta dopo l'acquireLap del nuovo. Il blocco e' uno
            // solo e non contato, quindi liberava quello del giro nuovo e la
            // CPU poteva riaddormentarsi a meta' della sua prima chiamata di
            // rete.
            job.invokeOnCompletion { if (loopJob === job) releaseLap() }
        }
    }

    // --- il telefono in tasca ---------------------------------------------
    //
    // Il ciclo aspettava con `delay`, che misura sul timer monotonico: a
    // schermo spento la CPU si addormenta e quel timer si ferma con lei. Il
    // foreground service tiene vivo il processo, non sveglia la CPU, e il
    // manifest non aveva ne' WAKE_LOCK ne' sveglie per la navigazione. Nel
    // modo Bilanciato (il default, niente GPS a svegliarla) trenta secondi di
    // attesa potevano durare molti minuti veri: "Preparati a scendere" e
    // "Scendi alla prossima" arrivavano dopo la fermata. Sull'emulatore, che
    // non va mai in sospensione, non si vede.
    //
    // Fra le due strade — un wake lock parziale tenuto per tutto il viaggio, o
    // una sveglia a ogni giro — si sceglie la sveglia: la CPU dorme fra un
    // giro e l'altro e si alza per il tempo di un giro (un secondo o due di
    // rete), invece di restare accesa per tutto il viaggio. Il blocco c'e'
    // solo durante il giro, con un timeout che lo libera da solo. E' la stessa
    // famiglia di sveglie delle routine (USE_EXACT_ALARM e' gia' dichiarato);
    // dove l'esatta non si puo' (Android 12 senza il permesso) si ripiega
    // sulla non esatta, meglio in ritardo di un minuto che fermi.

    /** Le sveglie consegnate dal sistema, conflate: un giro basta. */
    private val ticks = Channel<Unit>(Channel.CONFLATED)

    private val wakeLock: PowerManager.WakeLock? by lazy {
        getSystemService(PowerManager::class.java)
            ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fluidtransit:nav")
            ?.apply { setReferenceCounted(false) }
    }

    private fun acquireLap() {
        runCatching { wakeLock?.acquire(LAP_WAKE_MS) }
    }

    private fun releaseLap() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
    }

    private fun tickIntent(): PendingIntent = PendingIntent.getService(
        this, 3,
        Intent(this, NavigationService::class.java).setAction(ACTION_TICK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun armAlarm(afterMs: Long) {
        val am = getSystemService(AlarmManager::class.java) ?: return
        val at = SystemClock.elapsedRealtime() + afterMs
        val pi = tickIntent()
        runCatching {
            am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
        }.onFailure {
            runCatching {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
            }
        }
    }

    private fun cancelAlarm() {
        runCatching { getSystemService(AlarmManager::class.java)?.cancel(tickIntent()) }
    }

    /**
     * Aspetta il giro dopo: il timer del coroutine a schermo acceso, la
     * sveglia a telefono addormentato — quella dei due che arriva prima.
     */
    private suspend fun aspettaIlGiro(ms: Long) {
        // Una sveglia scappata nella corsa fra il timer e cancelAlarm del giro
        // prima non deve diventare un giro in piu'.
        ticks.tryReceive()
        armAlarm(ms)
        kotlinx.coroutines.withTimeoutOrNull(ms) { ticks.receive() }
        cancelAlarm()
    }

    /**
     * A viaggio finito, o perso, il GPS si spegne.
     *
     * Il commento in testa alla classe lo prometteva ("niente poll, niente
     * GPS") e il ciclo si fermava, ma l'ascoltatore della posizione restava
     * registrato fino a Termina. Solo se nel frattempo non e' partito un altro
     * viaggio: quello ha appena acceso il suo.
     */
    private fun endOfTrip(p: NavPlan) {
        synchronized(this) {
            if (plan === p) stopLocation()
        }
    }

    /** Cosa dire fra la scelta del viaggio e il primo giro. */
    private fun preparing(p: NavPlan): NavState = NavState(
        kind = p.kind,
        destName = p.destName,
        phase = "wait",
        headline = "Preparo il viaggio…",
        detail = p.destName,
        stopsRemaining = 0,
        totalStops = 0,
        etaEpoch = 0,
    )

    /** L'ultimo stato buono: si ripropone quando per un giro manca il bundle. */
    @Volatile
    private var lastState: NavState? = null

    /**
     * Il piano, riletto sul bundle di adesso se gli orari si sono scambiati.
     *
     * Le tappe sono indici dentro un file, e il file si scambia di notte —
     * cioe', con i ritardi di GitHub, verso mezzogiorno. Seguire gli indici
     * vecchi nel bundle nuovo voleva dire annunciare le fermate di un'altra
     * corsa. Null quando la tappa in corso, o una delle prossime, negli
     * orari nuovi non si ritrova.
     */
    private fun followSwap(
        app: FluidTransitApp,
        p: NavPlan,
        r: dev.antigravity.fluidtransit.routing.BundleReader?,
    ): NavPlan? {
        if (r == null) return p
        if (p.buildId == 0L || p.buildId == r.buildId) return p
        val current = lastState?.legIndex?.coerceAtLeast(0) ?: 0
        val nuovo = p.reboundTo(r, current) ?: return null
        // Solo se nel frattempo non e' arrivato un altro viaggio: quello
        // nuovo ha il suo ciclo, e non va sovrascritto con questo.
        if (plan === p) {
            plan = nuovo
            focusKey = null
            app.navigation.publishPlan(nuovo)
        }
        return nuovo
    }

    /** Quando la corsa che seguivi negli orari nuovi non c'e' piu'. */
    private fun lostState(p: NavPlan): NavState = NavState(
        kind = p.kind,
        destName = p.destName,
        phase = "lost",
        headline = "Gli orari sono cambiati",
        detail = "la corsa che seguivi non c'è più negli orari nuovi: cerca di nuovo il percorso",
        stopsRemaining = 0,
        totalStops = 0,
        etaEpoch = 0,
        legIndex = lastState?.legIndex ?: -1,
    )

    /**
     * Il fuoco della tappa [legIndex], se non e' gia' quello pubblicato.
     *
     * [legIndex] negativo non azzera niente: capita nell'ultima camminata,
     * dopo essere scesi, e spegnere il fuoco li' farebbe riapparire l'intera
     * rete addosso a chi sta facendo gli ultimi duecento metri.
     */
    private fun ensureFocus(
        app: FluidTransitApp,
        reader: dev.antigravity.fluidtransit.routing.BundleReader,
        p: NavPlan,
        legIndex: Int,
    ) {
        if (legIndex < 0) return
        val key = reader.buildId to legIndex
        if (focusKey == key) return
        focusKey = key
        app.navigation.publishFocus(buildNavFocus(reader, p, legIndex, app.stopGroups.value))
    }

    /** La prima tappa in vettura da [from] in poi, o -1 se non ce n'e' piu'. */
    private fun nextRide(p: NavPlan, from: Int): Int {
        for (i in from until p.legs.size) if (p.legs[i] is NavLeg.Ride) return i
        return -1
    }

    /** Perche' una corsa non si prende piu', gia' in parole. */
    private class Persa(
        val headline: String,
        val detail: String,
        val canceled: Boolean,
        /** Il bus passa ma da questa fermata non carica: vedi [NavState.skipped]. */
        val skipped: Boolean = false,
    )

    /**
     * Il feed parla delle corse che viaggiano oggi, per indice. Un viaggio
     * pianificato per domani ha lo stesso indice di una corsa di oggi, e
     * leggerne il feed voleva dire "La 20 e' gia' passata" alle 08:10 per il
     * bus di domattina alle 07:40, o cancellata domani perche' oggi c'e'
     * sciopero.
     */
    private fun stessoGiorno(
        reader: dev.antigravity.fluidtransit.routing.BundleReader,
        leg: NavLeg.Ride,
        now: Long,
    ): Boolean = leg.dayStartEpoch ==
        dev.antigravity.fluidtransit.routing.TripProgress.serviceDayStart(reader, leg.trip, now)

    /**
     * La corsa [leg] si prende ancora? Null se si'. Cancellata o gia'
     * passata, secondo il feed: senza feed non si sa, e si tace.
     *
     * @param earliest da quando si puo' prendere la prossima: l'arrivo alla
     *   fermata per chi ci sta camminando.
     */
    private fun corsaPersa(
        app: FluidTransitApp,
        reader: dev.antigravity.fluidtransit.routing.BundleReader,
        leg: NavLeg.Ride,
        now: Long,
        earliest: Long,
    ): Persa? {
        val live = app.departureBoards.live(reader)
        val cancellata = live.canceled(leg.trip, leg.dayStartEpoch)
        val oggi = stessoGiorno(reader, leg, now)
        val passata = !cancellata && oggi && dev.antigravity.fluidtransit.routing.NavApproach.passed(
            live = live,
            trip = leg.trip,
            stopCount = reader.patternStopCount(leg.pattern),
            position = leg.boardPosition,
            nowEpoch = now,
        )
        // Il feed dichiara SALTATA la fermata di salita: il bus passa, ma di
        // li' non carica. Non guardarlo voleva dire camminare verso la fermata
        // e sentirsi dire "e' alla tua fermata" per un mezzo che tirava dritto.
        val saltata = !cancellata && !passata && live.skipped(leg.trip, leg.boardPosition, leg.dayStartEpoch)
        if (!cancellata && !passata && !saltata) return null
        return Persa(
            headline = when {
                cancellata ->
                    dev.antigravity.fluidtransit.routing.DepartureText.canceledLine(leg.lineName)

                saltata -> dev.antigravity.fluidtransit.routing.DepartureText.skippedLine(
                    leg.lineName,
                    reader.stopName(reader.patternStop(leg.pattern, leg.boardPosition)),
                )

                else -> dev.antigravity.fluidtransit.routing.DepartureText.passedLine(leg.lineName)
            },
            detail = dev.antigravity.fluidtransit.routing.DepartureText
                .afterMissed(prossimaUguale(reader, leg, live, now, earliest)),
            canceled = cancellata,
            skipped = saltata,
        )
    }

    /**
     * Quando passa davvero la prossima corsa uguale a [leg], dalla stessa
     * fermata, non prima di [earliest]. Null se nelle prossime due ore non
     * ce n'e'.
     *
     * Il tabellone si chiede intero, senza tetto: il filtro sulla corsa
     * uguale viene dopo, e con un tetto di quaranta righe a una fermata del
     * centro la 20 di fra mezz'ora cadeva fuori — e "non e' nelle prime
     * quaranta" diventava "cerca un altro percorso".
     *
     * Lo stesso pattern e la stessa posizione, non solo la stessa linea: una
     * corsa limitata, o quella del verso opposto, non porta alla mia
     * discesa. E dal tabellone, cioe' con gli stessi minuti che la fermata
     * mostra: una seconda regola per "quando passa" sarebbe un secondo orario
     * per lo stesso bus.
     */
    private fun prossimaUguale(
        reader: dev.antigravity.fluidtransit.routing.BundleReader,
        leg: NavLeg.Ride,
        live: dev.antigravity.fluidtransit.routing.LiveTimes,
        now: Long,
        earliest: Long,
    ): Long? {
        val stop = reader.patternStop(leg.pattern, leg.boardPosition)
        val board = dev.antigravity.fluidtransit.routing.Departures.build(
            reader,
            stop,
            Instant.ofEpochSecond(now),
            limit = Int.MAX_VALUE,
            live = live,
        )
        return board.rows.asSequence()
            .filter { it.tripIndex != leg.trip && it.patternIndex == leg.pattern }
            .filter { it.positionInPattern == leg.boardPosition }
            .filter { !it.canceled && !it.skipped && it.effectiveEpoch >= maxOf(now, earliest) }
            .filter { it.canAlight(leg.alightPosition, live) }
            .minOfOrNull { it.effectiveEpoch }
    }

    /** Il bundle, se c'e' adesso. Durante lo scambio notturno non c'e'. */
    private fun readerOrNull(app: FluidTransitApp): dev.antigravity.fluidtransit.routing.BundleReader? =
        (
            app.bundleManager.state.value
                as? dev.antigravity.fluidtransit.data.bundle.BundleManager.BundleState.Ready
            )?.reader

    /**
     * Lo stato di adesso, calcolato su [bundle] — la stessa fotografia con cui
     * il piano e' stato riletto. Null = questo giro non pubblica niente.
     */
    private fun computeState(
        app: FluidTransitApp,
        p: NavPlan,
        bundle: dev.antigravity.fluidtransit.routing.BundleReader?,
    ): NavState? {
        // Un piano di un altro bundle non si calcola: i suoi indici sarebbero
        // di un'altra corsa. Il giro dopo `followSwap` lo rilegge.
        if (bundle != null && p.buildId != 0L && bundle.buildId != p.buildId) return null
        val now = Instant.now().epochSecond
        // I ritardi arrivano dal modello dell'applicazione, gia' alimentato
        // una volta sola da FluidTransitApp.
        //
        // Prima qui si ricostruiva l'INTERO snapshot risolto — ottocento
        // BusRender e tre mappe, ogni quindici secondi — per estrarne due
        // campi. E, cosa peggiore, si usava un ritardo piatto: la navigazione
        // annunciava un orario e la scheda della stessa corsa ne mostrava un
        // altro, perche' i pannelli passano da DelayModel e sanno che il
        // ritardo si consuma strada facendo.

        // Due conti diversi, e servono tutti e due. La barra conta sul viaggio
        // intero — con un cambio ripartiva da capo a meta' viaggio — mentre
        // "scendi alla prossima" e "preparati" contano sulla tappa. Prima
        // c'era un totale solo, del viaggio, diviso per le fermate mancanti
        // della tappa: al via di un viaggio a due tappe la barra segnava 25%.
        val primaDi = IntArray(p.legs.size)
        var journeyStops = 0
        for ((i, leg) in p.legs.withIndex()) {
            primaDi[i] = journeyStops
            if (leg is NavLeg.Ride) journeyStops += leg.alightPosition - leg.boardPosition
        }
        fun stopsOf(leg: NavLeg?): Int =
            if (leg is NavLeg.Ride) leg.alightPosition - leg.boardPosition else 0

        for ((legIndex, leg) in p.legs.withIndex()) {
            when (leg) {
                is NavLeg.Walk -> {
                    // La camminata dopo una corsa parte quando si e' SCESI, non
                    // quando il piano faceva scendere: le epoche del piano sono
                    // fisse, e con un bus in ritardo di quanto dura la camminata
                    // questa risultava gia' finita nell'istante in cui si
                    // scendeva ("Sei arrivato" con seicento metri da fare), o
                    // la camminata fra due fermate saltava e si passava dritti
                    // ad "Aspetta la 7" senza dire di camminare.
                    val inizio = NavArrival.walkStart(
                        leg.startEpoch,
                        if (legIndex > 0 && p.legs[legIndex - 1] is NavLeg.Ride) {
                            rideEnds[legIndex - 1] ?: 0L
                        } else {
                            0L
                        },
                    )
                    if (now < inizio + leg.seconds) {
                        // Chi cammina verso la fermata vuole gia' vedere
                        // dove passa il bus: il fuoco punta alla prossima
                        // tappa in vettura, non a quella in corso.
                        val poi = nextRide(p, legIndex)
                        val r = bundle
                        if (r != null) ensureFocus(app, r, p, poi)
                        // Quale bus si andra' a prendere: la card lo dice gia'
                        // mentre si cammina, e la pastiglia colorata e' il
                        // modo in cui un bus si presenta dappertutto nell'app.
                        val corsa = p.legs.getOrNull(poi) as? NavLeg.Ride
                        val coloreCorsa = if (corsa != null && r != null) {
                            r.routeDisplayColor(corsa.route) and 0xFFFFFF
                        } else {
                            0
                        }
                        val meters = metersTo(leg.toLat, leg.toLon)
                        val quanto = if (meters >= 0) {
                            dev.antigravity.fluidtransit.routing.Words.distance(meters.toDouble()) + " · "
                        } else {
                            ""
                        }
                        val tappa = stopsOf(corsa)

                        // Il bus che si va a prendere si puo' perdere mentre
                        // si cammina: cancellato, o passato in anticipo.
                        // Visto sull'emulatore il 30/09: alle 13:58 il mezzo
                        // della 20 delle 14:00 era un chilometro oltre Piazza
                        // Dalmazia, la scia grigia lo mostrava, e la card
                        // diceva ancora "Cammina verso PIAZZA DALMAZIA".
                        // L'attesa se ne accorgeva; la camminata non guardava.
                        if (corsa != null && !corsa.orphaned && r != null) {
                            // La prossima uguale deve essere una che si fa in
                            // tempo a prendere: da quando si arriva alla
                            // fermata, non da adesso.
                            val arrivo = inizio + leg.seconds
                            val persa = corsaPersa(app, r, corsa, now, arrivo)
                            if (persa != null) {
                                return NavState(
                                    kind = p.kind,
                                    destName = p.destName,
                                    phase = "walk",
                                    headline = persa.headline,
                                    // La fermata resta dove andare, se la
                                    // prossima e' uguale: quanto manca serve.
                                    detail = quanto + persa.detail,
                                    stopsRemaining = tappa,
                                    totalStops = tappa,
                                    etaEpoch = 0,
                                    journeyDone = primaDi[legIndex],
                                    journeyStops = journeyStops,
                                    metersToGo = meters,
                                    legIndex = legIndex,
                                    lineName = corsa.lineName,
                                    lineColorRgb = coloreCorsa,
                                    alightName = corsa.alightName,
                                    canceled = persa.canceled,
                                    missed = !persa.canceled && !persa.skipped,
                                    skipped = persa.skipped,
                                )
                            }
                        }

                        // Camminare adesso e camminare fra tre ore sono due
                        // cose diverse, e si dicevano con le stesse parole.
                        //
                        // Il conto era "quanto manca alla fine della
                        // camminata", che mentre cammini e' giusto — sono i
                        // minuti che ti restano — ma prima di partire e' il
                        // tempo che manca alla partenza, e usciva etichettato
                        // "a piedi". Avviando alle 02:21 un viaggio che parte
                        // alle 05:27 si leggeva "190 min a piedi" per una
                        // camminata di quattro minuti.
                        if (now < inizio) {
                            // "fra 0 min" e' la stessa frase vuota tolta
                            // dagli itinerari e dalla notifica dell'attesa:
                            // sotto il mezzo minuto la risposta e' "adesso".
                            // Anche la camminata puo' essere di pochi passi:
                            // "poi 0 min a piedi" e' la stessa frase vuota.
                            val cammino = Times.durationOrUnderMinute(leg.seconds)
                            val dettaglio = { t: Long ->
                                val mancano = (inizio - t).toInt()
                                val fra = if (mancano <= Times.NOW_SECONDS) {
                                    "adesso"
                                } else {
                                    "fra " + Times.durationLabel(mancano)
                                }
                                // `quanto` finisce gia' col suo puntino e lo
                                // spazio, o e' vuoto: uno spazio in piu' qui
                                // dava " fra 9 min" senza GPS e "350 m .
                                // fra 9 min" con — visto sull'emulatore.
                                quanto + "$fra, poi $cammino a piedi fino a ${leg.toName}"
                            }
                            return NavState(
                                kind = p.kind,
                                destName = p.destName,
                                phase = "walk",
                                headline = "Parti alle ${Times.hhmm(inizio)}",
                                detail = dettaglio(now),
                                detailAt = dettaglio,
                                stopsRemaining = tappa,
                                totalStops = tappa,
                                etaEpoch = 0,
                                journeyDone = primaDi[legIndex],
                                journeyStops = journeyStops,
                                metersToGo = meters,
                                legIndex = legIndex,
                                lineName = corsa?.lineName ?: "",
                                lineColorRgb = coloreCorsa,
                                alightName = corsa?.alightName ?: "",
                            )
                        }

                        val dettaglio = { t: Long ->
                            val restano = Times.durationOrUnderMinute(
                                (inizio + leg.seconds - t).toInt(),
                            )
                            "$quanto$restano a piedi"
                        }
                        return NavState(
                            kind = p.kind,
                            destName = p.destName,
                            phase = "walk",
                            headline = "Cammina verso ${leg.toName}",
                            // Con la posizione si dice quanto manca DAVVERO,
                            // non quanto mancherebbe secondo il piano fatto
                            // dieci minuti fa.
                            detail = dettaglio(now),
                            detailAt = dettaglio,
                            stopsRemaining = tappa,
                            totalStops = tappa,
                            etaEpoch = 0,
                            journeyDone = primaDi[legIndex],
                            journeyStops = journeyStops,
                            metersToGo = meters,
                            legIndex = legIndex,
                            lineName = corsa?.lineName ?: "",
                            lineColorRgb = coloreCorsa,
                            alightName = corsa?.alightName ?: "",
                        )
                    }
                }

                is NavLeg.Ride -> {
                    // Una tappa gia' percorsa che negli orari nuovi non si
                    // ritrova: e' fatta, e i suoi indici non valgono piu'.
                    if (leg.orphaned) continue
                    val tappa = stopsOf(leg)
                    // Il bundle puo' mancare per un istante: lo swap
                    // notturno lo sostituisce sotto i piedi. Un `continue`
                    // qui saltava TUTTE le tratte e si finiva in fondo alla
                    // funzione, cioe' su "Arrivato": la navigazione
                    // annunciava l'arrivo e faceva vibrare "Scendi qui" nel
                    // mezzo del viaggio, poi il ciclo si chiudeva per sempre.
                    // Meglio tacere per un giro e riprovare dopo: ripubblicare
                    // l'ultimo stato rifaceva passare i suoi avvisi, e il
                    // "bus in arrivo" si confermava da solo.
                    val reader = bundle ?: return if (lastState != null) null else NavState(
                        kind = p.kind,
                        destName = p.destName,
                        phase = "wait",
                        headline = "Un momento…",
                        detail = "sto rileggendo gli orari",
                        stopsRemaining = tappa,
                        totalStops = tappa,
                        etaEpoch = 0,
                        journeyDone = primaDi[legIndex],
                        journeyStops = journeyStops,
                    )
                    ensureFocus(app, reader, p, legIndex)
                    // Lo stesso modello che usano le schede: il ritardo alla
                    // salita e quello alla discesa non sono lo stesso numero,
                    // perche' fra le due fermate il bus ne recupera un pezzo.
                    val stops = reader.patternStopCount(leg.pattern)
                    // La stessa fonte delle schede: prima qui c'era il solo
                    // modello dei ritardi, quindi la navigazione non vedeva
                    // le previsioni per fermata che il feed pubblica. Il bus
                    // che stai aspettando poteva dire due minuti diversi a
                    // seconda che guardassi la capsula o la sua fermata.
                    val live = app.departureBoards.live(reader)
                    val boardAt = live.at(leg.trip, leg.boardPosition, stops, now)
                    val boardDelay = boardAt?.delaySeconds ?: 0
                    val alightAt = live.at(leg.trip, leg.alightPosition, stops, now)
                    val alightDelay = alightAt?.delaySeconds ?: 0
                    val boardTime = leg.dayStartEpoch + leg.dep0 +
                        reader.profileOffset(leg.profile, leg.boardPosition) + boardDelay
                    val alightTime = leg.dayStartEpoch + leg.dep0 +
                        reader.profileOffset(leg.profile, leg.alightPosition) + alightDelay
                    val colore = reader.routeDisplayColor(leg.route) and 0xFFFFFF
                    // Il feed parla della corsa di oggi: per un viaggio di
                    // domani, lo stesso indice oggi e' un altro bus.
                    val oggi = stessoGiorno(reader, leg, now)
                    // Chi ha detto "sono su questo bus" e' gia' a bordo, anche
                    // se il mezzo e' ancora fermo al capolinea o l'orario
                    // della fermata da cui parte il piano e' nel futuro di un
                    // minuto (il ritardo della fermata dopo, per un mezzo che
                    // ne accumula). Passando dall'attesa gli si diceva "La 20
                    // e' alla tua fermata" e, dopo due giri, "Il tuo bus sta
                    // arrivando" forte; o "e' gia' passata" se il feed
                    // elencava il mezzo dalla fermata uno. La salita di un
                    // piano "bus" e' per definizione avvenuta.
                    if (p.kind != "bus" && now < boardTime) {
                        // Una corsa cancellata non arriva: aspettarla in
                        // silenzio e' la cosa peggiore che l'app possa fare.
                        // `canceledTrips` era gia' calcolato e non lo leggeva
                        // nessuno.
                        if (live.canceled(leg.trip, leg.dayStartEpoch)) {
                            return NavState(
                                kind = p.kind,
                                destName = p.destName,
                                phase = "wait",
                                headline = dev.antigravity.fluidtransit.routing.DepartureText
                                    .canceledLine(leg.lineName),
                                detail = dev.antigravity.fluidtransit.routing.DepartureText
                                    .afterMissed(prossimaUguale(reader, leg, live, now, now)),
                                stopsRemaining = tappa,
                                totalStops = tappa,
                                etaEpoch = 0,
                                journeyDone = primaDi[legIndex],
                                journeyStops = journeyStops,
                                legIndex = legIndex,
                                lineName = leg.lineName,
                                lineColorRgb = colore,
                                alightName = leg.alightName,
                                canceled = true,
                            )
                        }
                        // Il feed dichiara SALTATA la fermata dove salgo: il bus
                        // passa e tira dritto. `live.at` la vede come una
                        // fermata qualunque (dichiarata, o propagata), quindi
                        // senza questo la card diceva "La 20 e' a 2 fermate" e
                        // partiva "Il tuo bus sta arrivando" per un mezzo che
                        // non si sarebbe fermato.
                        if (live.skipped(leg.trip, leg.boardPosition, leg.dayStartEpoch)) {
                            return NavState(
                                kind = p.kind,
                                destName = p.destName,
                                phase = "wait",
                                headline = dev.antigravity.fluidtransit.routing.DepartureText
                                    .skippedLine(
                                        leg.lineName,
                                        reader.stopName(
                                            reader.patternStop(leg.pattern, leg.boardPosition),
                                        ),
                                    ),
                                detail = dev.antigravity.fluidtransit.routing.DepartureText
                                    .afterMissed(prossimaUguale(reader, leg, live, now, now)),
                                stopsRemaining = tappa,
                                totalStops = tappa,
                                etaEpoch = 0,
                                journeyDone = primaDi[legIndex],
                                journeyStops = journeyStops,
                                legIndex = legIndex,
                                lineName = leg.lineName,
                                lineColorRgb = colore,
                                alightName = leg.alightName,
                                skipped = true,
                            )
                        }
                        // Dov'e' il mezzo che sto aspettando, in fermate.
                        //
                        // "Parte tra 4 minuti" e' un numero che non si puo'
                        // controllare; "e' a tre fermate" si controlla
                        // guardando fuori. Quando il feed non segue la corsa
                        // restano le parole di prima: meglio dire meno che
                        // annunciare un autobus che potrebbe non essere mai
                        // partito.
                        val avvicinamento = dev.antigravity.fluidtransit.routing.NavApproach
                            .between(
                                live = if (oggi) live else null,
                                trip = leg.trip,
                                stopCount = stops,
                                toPosition = leg.boardPosition,
                                nowEpoch = now,
                                name = {
                                    reader.stopName(reader.patternStop(leg.pattern, it))
                                },
                                scheduledAt = { pos ->
                                    leg.dayStartEpoch + leg.dep0 +
                                        reader.profileOffset(leg.profile, pos)
                                },
                            )
                        // Il feed dice che se n'e' gia' andato: in anticipo, o
                        // assegnato male, ma da qui non passa piu'. Il conto
                        // delle fermate qui dava zero, cioe' "e' alla tua
                        // fermata", e l'avviso "il tuo bus sta arrivando" per
                        // un bus che era gia' oltre.
                        if (avvicinamento.passed) {
                            return NavState(
                                kind = p.kind,
                                destName = p.destName,
                                phase = "wait",
                                headline = dev.antigravity.fluidtransit.routing.DepartureText
                                    .passedLine(leg.lineName),
                                detail = dev.antigravity.fluidtransit.routing.DepartureText
                                    .afterMissed(prossimaUguale(reader, leg, live, now, now)),
                                stopsRemaining = tappa,
                                totalStops = tappa,
                                etaEpoch = 0,
                                journeyDone = primaDi[legIndex],
                                journeyStops = journeyStops,
                                legIndex = legIndex,
                                lineName = leg.lineName,
                                lineColorRgb = colore,
                                alightName = leg.alightName,
                                missed = true,
                            )
                        }
                        // Le parole del tabellone anche qui: "ritardo live"
                        // non voleva dire niente altrove.
                        val fonte = dev.antigravity.fluidtransit.routing.DepartureText
                            .source(boardAt?.certainty)?.let { " · $it" } ?: ""
                        // Arrotondato e non troncato-per-eccesso, e con un
                        // nome per lo zero: con il bus in arrivo fra pochi
                        // secondi qui usciva "parte tra 1 min", e con il bus
                        // gia' partito da un minuto "parte tra 0 min" — che e'
                        // la stessa frase vuota che gli itinerari avevano e
                        // che e' stata tolta li'.
                        val dettaglio = { t: Long -> attesa(boardTime - t) + fonte }
                        return NavState(
                            kind = p.kind,
                            destName = p.destName,
                            phase = "wait",
                            headline = if (avvicinamento.known) {
                                "La ${leg.lineName} ${dove(avvicinamento.stopsAway)}"
                            } else {
                                "Aspetta la ${leg.lineName}"
                            },
                            detail = dettaglio(now),
                            detailAt = dettaglio,
                            stopsRemaining = tappa,
                            totalStops = tappa,
                            etaEpoch = alightTime,
                            journeyDone = primaDi[legIndex],
                            journeyStops = journeyStops,
                            legIndex = legIndex,
                            lineName = leg.lineName,
                            lineColorRgb = colore,
                            alightName = leg.alightName,
                            busStopsAway = avvicinamento.stopsAway,
                            busEtaEpoch = if (avvicinamento.known) boardTime else 0L,
                            approach = avvicinamento.stops,
                            approachHidden = avvicinamento.hidden,
                            busCertainty = avvicinamento.certainty ?: boardAt?.certainty,
                        )
                    }
                    val alightStop = reader.patternStop(leg.pattern, leg.alightPosition)
                    val metersToAlight = metersTo(
                        reader.stopLat(alightStop),
                        reader.stopLon(alightStop),
                    )
                    // Il feed dichiara SALTATA la fermata dove devo scendere.
                    val discesaSaltata = live.skipped(leg.trip, leg.alightPosition, leg.dayStartEpoch)
                    // L'orario di discesa e' una previsione, non un fatto:
                    // passato quello si resta a bordo finche' c'e' motivo di
                    // dubitare, invece di dichiarare l'arrivo (e fermare
                    // ciclo e GPS) sull'orologio. Vedi [NavArrival].
                    val tenere = now >= alightTime && NavArrival.holdRide(
                        lateSeconds = now - alightTime,
                        // Solo la previsione DICHIARATA per questa fermata
                        // conta come "seguita": un ritardo propagato da una
                        // fermata prima o una nostra proiezione e' il numero
                        // che puo' sbagliare, e con lui la tolleranza serve.
                        followed = alightAt?.certainty ==
                            dev.antigravity.fluidtransit.routing.Certainty.DECLARED,
                        alightPassed = alightAt?.certainty ==
                            dev.antigravity.fluidtransit.routing.Certainty.SERVED,
                        alightSkipped = discesaSaltata,
                        metersToAlight = metersToAlight,
                    )
                    if (now < alightTime || tenere) {
                        // A bordo: la prossima fermata la dice la stessa regola
                        // della scheda della corsa. Qui si guardava solo
                        // l'orologio, e il feed che dichiarava servita una
                        // fermata non veniva ascoltato: su una corsa in
                        // anticipo la notifica annunciava una fermata che il
                        // bus si era gia' lasciato indietro, e contava una
                        // fermata di troppo da qui alla discesa.
                        val trovata = dev.antigravity.fluidtransit.routing.TripProgress
                            .nextPosition(live, leg.trip, stops, now) { pos ->
                                leg.dayStartEpoch + leg.dep0 +
                                    reader.profileOffset(leg.profile, pos)
                            }
                        val nextPos = if (trovata < 0) {
                            leg.alightPosition
                        } else {
                            minOf(maxOf(trovata, leg.boardPosition + 1), leg.alightPosition)
                        }
                        val remaining = leg.alightPosition - nextPos + 1
                        val restanti = dev.antigravity.fluidtransit.routing.NavApproach.between(
                            live = live,
                            trip = leg.trip,
                            stopCount = stops,
                            toPosition = leg.alightPosition,
                            nowEpoch = now,
                            requireVehicle = false,
                            name = { reader.stopName(reader.patternStop(leg.pattern, it)) },
                            scheduledAt = { pos ->
                                leg.dayStartEpoch + leg.dep0 +
                                    reader.profileOffset(leg.profile, pos)
                            },
                        )
                        // La discesa e' saltata: si dice, e si dice dove
                        // scendere. Prima la card restava su "Scendi a X" e
                        // "Scendi alla prossima" per una fermata dove il bus
                        // non si ferma, e nessuno diceva di scendere prima.
                        val alternativa = if (discesaSaltata) {
                            NavArrival.alternativeStop(
                                skipped = { pos -> live.skipped(leg.trip, pos, leg.dayStartEpoch) },
                                from = maxOf(nextPos, leg.boardPosition + 1),
                                alight = leg.alightPosition,
                                stopCount = stops,
                            )
                        } else {
                            null
                        }
                        val dettaglio = { t: Long ->
                            if (discesaSaltata) {
                                dev.antigravity.fluidtransit.routing.DepartureText
                                    .afterSkippedAlight(
                                        alternativa?.let {
                                            reader.stopName(reader.patternStop(leg.pattern, it.position))
                                        },
                                        alternativa?.before ?: true,
                                    )
                            } else if (tenere) {
                                NavArrival.overdueLine()
                            } else buildString {
                                append(
                                    if (remaining == 1) {
                                        "alla PROSSIMA fermata"
                                    } else {
                                        dev.antigravity.fluidtransit.routing.Words
                                            .count(remaining, "fermata", "fermate") +
                                            " · " + Times.durationOrUnderMinute((alightTime - t).toInt())
                                    },
                                )
                                // Sotto il chilometro la distanza vera dice
                                // piu' del conteggio delle fermate: e' il
                                // momento in cui uno inizia a guardare fuori.
                                if (metersToAlight in 0..999) {
                                    append(" · ")
                                    append(
                                        dev.antigravity.fluidtransit.routing.Words
                                            .distance(metersToAlight.toDouble()),
                                    )
                                }
                            }
                        }
                        return NavState(
                            kind = p.kind,
                            destName = p.destName,
                            phase = "ride",
                            headline = if (discesaSaltata) {
                                dev.antigravity.fluidtransit.routing.DepartureText
                                    .skippedLine(leg.lineName, leg.alightName)
                            } else {
                                JourneyText.alightAt(leg.alightName)
                            },
                            detail = dettaglio(now),
                            detailAt = dettaglio,
                            stopsRemaining = remaining,
                            totalStops = tappa,
                            // Un orario di arrivo gia' passato nella notifica
                            // ("arrivo 14:02" alle 14:06) e' peggio di niente.
                            etaEpoch = if (tenere) 0L else alightTime,
                            skipped = discesaSaltata,
                            journeyDone = primaDi[legIndex] + (tappa - remaining).coerceAtLeast(0),
                            journeyStops = journeyStops,
                            metersToGo = metersToAlight,
                            rideRoute = leg.route,
                            legIndex = legIndex,
                            lineName = leg.lineName,
                            lineColorRgb = colore,
                            alightName = leg.alightName,
                            // A bordo il mezzo e' sotto i piedi: le fermate
                            // che mancano le sa l'orologio, e non serve un
                            // feed per contarle. E' la stessa regola con cui
                            // la scheda della corsa elenca le sue.
                            approach = restanti.stops,
                            approachHidden = restanti.hidden,
                            busEtaEpoch = if (tenere) 0L else alightTime,
                            busCertainty = restanti.certainty,
                        )
                    }
                    // Sceso davvero: da qui decorre l'eventuale camminata.
                    rideEnds.putIfAbsent(legIndex, maxOf(alightTime, now))
                }
            }
        }
        return NavState(
            kind = p.kind,
            destName = p.destName,
            phase = "arrived",
            headline = "Arrivato",
            detail = p.destName,
            // Una camminata di pochi secondi in fondo al piano e' la
            // fermata stessa: li' "Scendi qui" resta la frase giusta.
            arrivedOnFoot = (p.legs.lastOrNull() as? NavLeg.Walk)
                ?.let { it.seconds > Times.NOW_SECONDS } == true,
            stopsRemaining = 0,
            totalStops = 0,
            etaEpoch = now,
            journeyDone = journeyStops,
            journeyStops = journeyStops,
        )
    }

    /**
     * La regola sta in [NavAlerts]: la carta e il cassetto ricevono lo stesso
     * avviso, senza un secondo conteggio delle fermate.
     *
     * `<= 1` e non `== 1` per la discesa: col poll a sessanta secondi del
     * modo Risparmio, e un bus che fa due fermate in quel minuto, il momento
     * esatto in cui ne resta una non veniva mai campionato — e l'avviso non
     * arrivava proprio. Quella regola, e tutte le altre, adesso vivono in
     * una classe che si puo' interrogare senza prendere un autobus.
     */
    private fun maybeAlert(sessionId: Long, s: NavState) {
        val avviso = alerts.next(s, Instant.now().epochSecond) ?: return
        val message = TransitNotify.navAlertMessage(avviso)
        mainHandler.post {
            if (activeSessionId != sessionId) return@post
            val app = application as FluidTransitApp
            val notify = runCatching { FluidNotify.get(this) }.getOrNull()
            // Il canale urgente nav-alert per le discese, quello silenzioso
            // per il preavviso: Android puo' averne spento solo uno.
            val canPost = runCatching { notify?.canPost(message.channel) == true }.getOrDefault(false)
            app.navigation.announceIfBlocked(s, avviso, canPost)
            runCatching { notify?.post(message) }
        }
    }

    /**
     * Aggiorna la notifica continua del viaggio via `engine-notify`: su Android 16
     * diventa una Live Update promossa con barra a tappe `ProgressStyle`, punti di
     * salita/cambio e gettone orario; su Android 12–15 resta una notifica ongoing
     * con avanzamento e tasto Termina. Il tocco riapre sempre `Deeplink.nav()`,
     * non la scheda in cui ci si trovava prima di bloccare lo schermo.
     *
     * Il controllo di [activeSessionId] sul thread principale garantisce che una
     * pubblicazione partita dal giro di sfondo non possa mai ricreare la notifica
     * dopo `terminate()`, `onDestroy()` o l'avvio di un nuovo viaggio.
     */
    private fun publishLive(sessionId: Long, planNow: NavPlan?, state: NavState?) {
        val update = TransitNotify.tripLiveUpdate(
            plan = planNow,
            state = state,
            onStop = { terminateIfSession(sessionId) },
        )
        mainHandler.post {
            if (activeSessionId != sessionId) return@post
            runCatching { FluidNotify.get(this).liveUpdates.publish(update) }
        }
    }

    /**
     * Conclude la Live Update promossa all'arrivo o alla perdita del viaggio:
     * chiama `liveUpdates.finish(...)` (notifica di esito non promossa) e poi
     * `stopForeground(STOP_FOREGROUND_REMOVE)`, come richiesto dalle linee guida
     * Android 16 e dal contratto di `FluidLiveUpdates.foreground`.
     */
    private fun finishLive(sessionId: Long, outcome: FluidLiveOutcome) {
        mainHandler.post {
            if (activeSessionId != sessionId) return@post
            runCatching {
                FluidNotify.get(this).liveUpdates.finish(TransitNotify.LIVE_NAV_ID, outcome)
            }
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        }
    }

    private fun ensureChannels() {
        // I canali (`nav-alert` con vibrazione, `navigation` e `fluid.live`
        // dell'engine) sono dichiarati in TransitNotify con gli stessi ID
        // storici: "Avvisi del viaggio" (non "Scendi qui", perche' sullo stesso
        // canale passano anche bus in arrivo, corsa cancellata e orari cambiati).
        TransitNotify.ensureChannels(this)
    }

    override fun onDestroy() {
        activeSessionId = 0L
        mainHandler.removeCallbacksAndMessages(null)
        cancelAlarm()
        releaseLap()
        stopLocation()
        val app = application as FluidTransitApp
        val preserveFinalState = shouldPreserveAfterEnd(
            terminatedByUser || app.navigation.stopRequested,
            lastState?.phase,
        )
        // La Live Update promossa se ne va sempre alla distruzione del servizio.
        runCatching { FluidNotify.get(this).liveUpdates.remove(TransitNotify.LIVE_NAV_ID) }
        if (!preserveFinalState) {
            app.navigation.publish(null)
            app.navigation.publishFocus(null)
            app.navigation.publishPlan(null)
            // L'avviso di discesa e' una notifica a parte, e restava nel cassetto
            // a viaggio interrotto: niente "Scendi qui" fermo li' il giorno dopo.
            // Se invece il servizio e' stato riciclato da Android in background
            // dopo `arrived`/`lost`, l'avviso finale e lo stato in app restano
            // finche' l'utente non tocca Termina (`NavigationHolder.stop`).
            runCatching { FluidNotify.get(this).cancel(TransitNotify.NAV_ALERT_MSG_ID) }
            runCatching { getSystemService(NotificationManager::class.java).cancel(ALERT_ID) }
        }
        loopJob = null
        scope.cancel()
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // L'app scacciata dalle recenti non ferma il viaggio: e' il punto
        // del foreground service.
        super.onTaskRemoved(rootIntent)
    }

    companion object {
        const val CHANNEL = "navigation"
        const val ALERT_CHANNEL = "nav-alert"
        const val NOTIFICATION_ID = 100
        const val ALERT_ID = 101
        const val ACTION_STOP = "dev.antigravity.fluidtransit.NAV_STOP"

        /** La sveglia che riporta il servizio al giro dopo. */
        const val ACTION_TICK = "dev.antigravity.fluidtransit.NAV_TICK"

        /**
         * Vero quando Android ferma il servizio in background dopo l'uscita dal
         * foreground su `arrived`/`lost`: in quel caso l'avviso finale su
         * `nav-alert` e lo stato in app (`NavigationHolder`) vanno preservati
         * finche' l'utente non tocca davvero Termina (`NavigationHolder.stop`).
         */
        internal fun shouldPreserveAfterEnd(
            terminatedByUser: Boolean,
            lastPhase: String?,
        ): Boolean = !terminatedByUser && (lastPhase == "arrived" || lastPhase == "lost")

        /**
         * Quanto la CPU resta tenuta sveglia per un giro: i sei secondi
         * d'attesa della rete piu' il calcolo, con margine. E' anche il
         * timeout del blocco, che si libera da solo se il giro si pianta.
         */
        const val LAP_WAKE_MS = 15_000L

        /**
         * Quanto il ciclo aspetta la rete prima di ricalcolare con quello che
         * ha. Un giro buono sono qualche centinaio di millisecondi; sei
         * secondi lasciano passare la rete lenta senza fermare la card.
         */
        const val NET_WAIT_MS = 6_000L

        /** Ogni quanto e ogni quanti metri si chiede una posizione nuova. */
        const val LOCATION_INTERVAL_MS = 5_000L
        const val LOCATION_METERS = 10f

        /** Entro questo raggio dalla fermata di discesa, e' ora di alzarsi. */
        const val ALIGHT_RADIUS_M = 300

        /**
         * Dov'e' il mezzo, in parole.
         *
         * "A una fermata" e' tecnicamente giusto e non lo dice nessuno: chi
         * aspetta dice "e' alla fermata prima". E zero non e' "a 0 fermate":
         * e' il momento di alzarsi.
         */
        internal fun dove(stopsAway: Int): String = when {
            stopsAway <= 0 -> "è alla tua fermata"
            stopsAway == 1 -> "è alla fermata prima"
            else -> "è a " + dev.antigravity.fluidtransit.routing.Words
                .count(stopsAway, "fermata", "fermate")
        }

        /**
         * "parte ora" / "parte tra 4 min" / "e' gia' partita".
         *
         * Il conto era `secondi / 60 + 1`, cioe' troncato e poi alzato di
         * uno: con il bus in arrivo fra dieci secondi diceva "parte tra 1
         * min", e con il bus partito da un minuto "parte tra 0 min" — la
         * stessa frase vuota che gli itinerari avevano e che li' e' gia'
         * stata tolta. Qui si arrotonda come ovunque nell'app, e i due
         * estremi hanno un nome invece di un numero.
         */
        internal fun attesa(seconds: Long): String = when {
            seconds < -dev.antigravity.fluidtransit.routing.Times.NOW_SECONDS ->
                "è già partita"
            seconds <= dev.antigravity.fluidtransit.routing.Times.NOW_SECONDS -> "parte ora"
            else -> "parte tra " +
                dev.antigravity.fluidtransit.routing.Times.durationLabel(seconds.toInt())
        }
    }
}
