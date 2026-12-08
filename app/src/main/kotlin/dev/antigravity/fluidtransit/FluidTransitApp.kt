package dev.antigravity.fluidtransit

import android.app.Application
import dev.antigravity.fluidengine.config.EngineConfigSource
import dev.antigravity.fluidengine.config.EngineRemoteConfig
import dev.antigravity.fluidengine.foundation.EngineFlag
import dev.antigravity.fluidengine.net.EngineHttp
import dev.antigravity.fluidengine.storage.EngineConfigCache
import dev.antigravity.fluidengine.storage.EngineSettingsStore
import dev.antigravity.fluidtransit.data.bundle.BundleManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import androidx.glance.appwidget.updateAll

/**
 * I feature flag dell'app, con il valore con cui la build e' stata provata.
 * Si spengono da remoto via manifest.json, senza una release: e' il piano di
 * controllo unico deciso nel piano (EngineRemoteConfig, nessun secondo
 * meccanismo).
 */
object Flags {
    /** Il proxy realtime su Cloudflare. Spento = fallback ai feed diretti. */
    val RtProxy = EngineFlag(key = "rt.proxy.enabled", default = true)

    /** La modalita' ibrida con le ortofoto: l'unica funzione il cui traffico cresce con gli utenti. */
    val Ortofoto = EngineFlag(key = "map.ortofoto.enabled", default = true)

    /** Il rilevatore di bus fantasma (Fase 8): parte spento per contratto. */
    val GhostBus = EngineFlag(key = "rt.ghostbus.enabled", default = false)
}

class FluidTransitApp : Application() {

    /** Vive quanto il processo: niente di quello che parte qui ha qualcosa da cui essere cancellato. */
    /**
     * La rete sotto tutto quello che gira in sottofondo.
     *
     * SupervisorJob impedisce che un figlio caduto porti giu' i fratelli, ma
     * non basta: una coroutine radice che esplode senza gestore finisce sul
     * gestore di default del thread, cioe' termina il PROCESSO. Il giro
     * delle routine ci arrivava per davvero — try/finally senza catch, e un
     * lettore del bundle chiuso sotto i piedi dallo scambio notturno — e
     * l'app si chiudeva da sola senza dire niente a nessuno.
     */
    private val scopeGuard = kotlinx.coroutines.CoroutineExceptionHandler { _, t ->
        android.util.Log.e("FluidTransit", "coroutine di fondo caduta", t)
    }

    val applicationScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Default + scopeGuard)

    val settingsStore by lazy { EngineSettingsStore(this) }

    val remoteConfig by lazy {
        EngineRemoteConfig(
            http = EngineHttp(userAgent = BundleManager.USER_AGENT),
            cache = EngineConfigCache(this),
            source = EngineConfigSource(
                manifestUrl = MANIFEST_URL,
                applicationId = BuildConfig.APPLICATION_ID,
            ),
        )
    }

    val bundleManager by lazy { BundleManager(this, applicationScope) }

    /**
     * Il client realtime a tre stati. Il kill switch remoto del proxy passa
     * dal manifest dell'engine: spento = si va diretti all'origine.
     */
    val realtime by lazy {
        dev.antigravity.fluidtransit.data.rt.RealtimeClient(
            proxyAllowed = { remoteConfig.current().isEnabled(Flags.RtProxy) },
            online = { online.value },
        )
    }

    /**
     * Come il ritardo di ogni corsa evolve lungo il percorso.
     *
     * Vive qui e non in una schermata perche' ha bisogno di vedere TUTTI i
     * giri di trip-updates per leggere un andamento: se lo alimentasse la
     * mappa, passare alla scheda Oggi azzererebbe la memoria del modello
     * proprio mentre serve.
     */
    val delayModel by lazy { dev.antigravity.fluidtransit.routing.DelayModel() }

    /**
     * Le corse che il feed dichiara cancellate, gia' risolte in indici del
     * bundle. Popolato dallo stesso collettore dei ritardi.
     */
    val canceledTrips = kotlinx.coroutines.flow.MutableStateFlow<Set<Int>>(emptySet())

    /**
     * Le corse per cui c'e' un mezzo vivo nel feed.
     *
     * Serve a distinguere "seguita e puntuale" da "non ne sappiamo niente",
     * che a schermo sono due frasi diverse. Prima lo sapeva solo la mappa, che
     * lo depositava nel ponte dell'assistente: chi non apriva la mappa non lo
     * sapeva mai.
     */
    val tripsWithVehicle = kotlinx.coroutines.flow.MutableStateFlow<Set<Int>>(emptySet())

    /**
     * Cambia a ogni giro di tempo reale gia' assorbito.
     *
     * E' il segnale su cui i tabelloni si ricalcolano. Non ci si puo'
     * agganciare direttamente a `realtime.delays` perche' il modello dei
     * ritardi lo alimenta un collettore, e due collettori sullo stesso flusso
     * non hanno un ordine garantito: si ricalcolerebbe a volte prima che i
     * dati nuovi siano dentro.
     */
    val liveVersion = kotlinx.coroutines.flow.MutableStateFlow(0)

    /**
     * C'e' rete?
     *
     * Serve per dire la verita' quando il vivo non c'e'. L'app diceva "non
     * risponde ne' il nostro proxy ne' la Regione" anche quando il telefono
     * era semplicemente scollegato: una persona in metropolitana leggeva che
     * i nostri server sono giu' e concludeva che l'app e' rotta, invece di
     * guardare la barra in alto.
     */
    val online = kotlinx.coroutines.flow.MutableStateFlow(true)

    /**
     * Le previsioni per fermata gia' risolte contro il bundle.
     *
     * Null finche' non arrivano — proxy vecchio, o primo giro non ancora
     * fatto — e in quel caso vale il modello dei ritardi. Si ricostruisce a
     * ogni snapshot perche' dentro ci sono indici del bundle e scarti di
     * sequenza verificati: entrambi valgono per QUEL giro e per quel bundle.
     */
    val livePredictions = kotlinx.coroutines.flow.MutableStateFlow<
        dev.antigravity.fluidtransit.data.departures.LiveFromPredictions?,
        >(null)

    /**
     * Le banchine della stessa fermata, riunite.
     *
     * Si ricostruisce a ogni bundle — dentro ci sono indici — e costa 133 ms
     * misurati sulla Toscana intera, quindi fuori dal thread della UI.
     */
    val stopGroups = kotlinx.coroutines.flow.MutableStateFlow<
        dev.antigravity.fluidtransit.routing.StopGroups?,
        >(null)

    /**
     * L'indice di fermate e linee, per chi deve cercare.
     *
     * Lo costruiva la schermata mappa e lo depositava nel ponte
     * dell'assistente: chi parlava con Aria senza aver mai aperto la mappa —
     * da un'altra app, con gli strumenti federati — cercava dentro il niente
     * e si sentiva rispondere "non trovo nessuna fermata". Vive qui perche'
     * dipende solo dal bundle e dai gruppi di banchine, non da una schermata.
     */
    val searchIndex = kotlinx.coroutines.flow.MutableStateFlow<
        dev.antigravity.fluidtransit.ui.map.SearchIndex?,
        >(null)

    /**
     * La costruzione dell'indice di ricerca e' fallita su questo bundle.
     *
     * Senza, un indice che non arriva mai e uno che sta arrivando erano lo
     * stesso null, e la ricerca rispondeva "Niente con questo nome" a
     * qualunque parola: un'affermazione sulla rete dei trasporti, mentre il
     * guasto era nostro.
     */
    val searchIndexFailed = kotlinx.coroutines.flow.MutableStateFlow(false)

    /**
     * L'indirizzo con cui l'app e' stata aperta, finche' non lo si e' aperto.
     *
     * Sta sull'Application e non sull'Activity per due motivi. Uno: quando
     * l'app si apre da fredda, il bundle non c'e' ancora e al posto della
     * shell c'e' la schermata di benvenuto — l'indirizzo deve sopravvivere
     * a quell'attesa, o toccare una notifica con l'app spenta continuerebbe
     * a portare alla mappa generica. Due: sopravvive alla rotazione senza
     * riaprirsi due volte, che e' l'altro modo classico di sbagliarlo.
     */
    val pendingLink = kotlinx.coroutines.flow.MutableStateFlow<
        dev.antigravity.fluidtransit.ui.nav.Deeplink?,
        >(null)

    /**
     * L'unica fonte delle prossime partenze.
     *
     * Vive qui per la stessa ragione del modello dei ritardi: due schermate
     * che guardano la stessa fermata devono vedere lo stesso identico numero,
     * e l'unico modo di garantirlo e' che sia lo stesso identico flusso.
     */
    val departureBoards by lazy {
        dev.antigravity.fluidtransit.data.departures.DepartureBoards(this)
    }


    /**
     * L'assistente. Vive qui, nello scope dell'Application, perche' una
     * domanda deve poter sopravvivere a un cambio di scheda o a un minuto in
     * cui l'app resta in secondo piano: se stesse in un composable morirebbe
     * con lui, proprio mentre il modello sta finendo di rispondere.
     */
    val assistantBridge by lazy { dev.antigravity.fluidtransit.data.ai.AssistantBridge(this) }

    val assistant by lazy {
        dev.antigravity.fluidtransit.ai.AiAssistant(
            context = this,
            scope = applicationScope,
            transit = assistantBridge,
            status = ::assistantStatus,
            executor = assistantBridge,
            userAgent = dev.antigravity.fluidtransit.data.bundle.BundleManager.USER_AGENT,
        )
    }

    /** Quello che il prompt racconta al modello dello stato dell'app, adesso. */
    private fun assistantStatus(): dev.antigravity.fluidtransit.ai.orchestrator.AppStatusInfo {
        val ready = bundleManager.state.value as?
            dev.antigravity.fluidtransit.data.bundle.BundleManager.BundleState.Ready
        val rt = realtime.status.value
        val here = assistantBridge.here
        // Niente reverse geocoding: la fermata piu' vicina e' un modo di dire
        // "dove sei" che l'utente riconosce, e costa una scansione della
        // griglia invece di una chiamata di rete.
        val label = if (ready != null && here != null) {
            val r = ready.reader
            r.stopsNear(here.first, here.second, 700.0)
                .firstOrNull()
                ?.let { "vicino alla fermata ${r.stopName(it)}" }
        } else {
            null
        }
        return dev.antigravity.fluidtransit.ai.orchestrator.AppStatusInfo(
            placeLabel = label,
            bundleReady = ready != null,
            placesReady = placesManager.state.value is
                dev.antigravity.fluidtransit.data.places.PlacesManager.State.Ready,
            realtimeState = when {
                // In un processo appena nato il realtime e' a SCHEDULE_ONLY perche' nessuno ha
                // ancora chiesto, non perche' non ci sia: lo dicevamo al modello come "non
                // disponibili", e lui lo riferiva all'utente prima ancora che uno strumento
                // provasse a scaricare i feed.
                rt.source == dev.antigravity.fluidtransit.data.rt.RealtimeClient.Source.SCHEDULE_ONLY &&
                    rt.lastSuccessAt == null && rt.lastError == null ->
                    "non ancora controllate in questa sessione: gli strumenti le chiedono quando servono"
                rt.source == dev.antigravity.fluidtransit.data.rt.RealtimeClient.Source.SCHEDULE_ONLY ->
                    "non disponibili: solo orari programmati"
                else -> "disponibili"
            },
            // L'eta' di ADESSO, non quella dell'ultimo giro: chi scarica e' la
            // mappa, e con la mappa chiusa il numero grezzo resta fermo a
            // "40 s" mentre lo snapshot invecchia.
            feedAgeSeconds = rt.ageAt(java.time.Instant.now())?.toInt(),
        )
    }

    /**
     * L'aggiornamento in-app. L'app non passa da uno store che aggiorna da
     * solo: se non se lo chiede lei, una versione nuova resta dov'e'.
     */
    val updates by lazy {
        dev.antigravity.fluidtransit.data.update.UpdateHolder(
            context = this,
            scope = applicationScope,
            manifestUrl = MANIFEST_URL,
            applicationId = BuildConfig.APPLICATION_ID,
            currentVersion = BuildConfig.VERSION_NAME,
            userAgent = BundleManager.USER_AGENT,
            isOnline = { online.value },
        )
    }

    /** Il geocoding offline (luoghi.bin) e i posti dell'utente. */
    val placesManager by lazy { dev.antigravity.fluidtransit.data.places.PlacesManager(this, applicationScope) }
    val savedPlaces by lazy { dev.antigravity.fluidtransit.data.places.SavedPlaces(this) }
    val favorites by lazy { dev.antigravity.fluidtransit.data.favorites.Favorites(this) }
    val routines by lazy { dev.antigravity.fluidtransit.data.routines.Routines(this) }
    val navigation by lazy { dev.antigravity.fluidtransit.data.nav.NavigationHolder() }
    val travelMode by lazy { dev.antigravity.fluidtransit.data.nav.TravelModeStore(this) }

    /**
     * Stato della pillola di attivita' in-app (`FluidActivityHost` di engine-ui):
     * mostra il viaggio in corso nella barra di vetro delle altre schede (Oggi,
     * Preferiti, Impostazioni, Avvisi, Stato dei dati) quando la Mappa non e' davanti.
     */
    val activities by lazy { dev.antigravity.fluidengine.ui.fluid.activity.FluidActivityHostState() }

    /**
     * RAPTOR vuole un solo thread (lo scratch e' riusato, per scelta): tutte
     * le query passano da questo dispatcher, e il motore si ricrea solo
     * quando cambia il bundle.
     */
    val routingDispatcher: kotlinx.coroutines.CoroutineDispatcher =
        kotlinx.coroutines.Dispatchers.Default.limitedParallelism(1)

    private var raptorCache: Pair<Long, dev.antigravity.fluidtransit.routing.Raptor>? = null

    fun raptorFor(reader: dev.antigravity.fluidtransit.routing.BundleReader): dev.antigravity.fluidtransit.routing.Raptor {
        raptorCache?.let { (id, r) -> if (id == reader.buildId) return r }
        val fresh = dev.antigravity.fluidtransit.routing.Raptor(reader)
        raptorCache = reader.buildId to fresh
        return fresh
    }

    override fun onCreate() {
        super.onCreate()
        // D-06: l'app e' integralmente in italiano anche su telefoni impostati
        // in un'altra lingua. Fissare la Locale di processo assicura che anche
        // i componenti fuori da Compose (es. toponimi e chiave cache delle
        // cartoline MapLibre di :engine-map, notifiche e widget) usino `it`.
        pinItalianLocale()
        // Installazione unica di engine-notify: crea i canali dell'app e quelli
        // dell'engine (Live Update Android 16, promemoria, riepilogo) in italiano.
        dev.antigravity.fluidtransit.data.notify.TransitNotify.install(this)
        // Le due trappole di MapLibre trovate in Fase 1, nell'ordine giusto:
        // getInstance a tre argomenti con chiave nulla, e il client OkHttp
        // registrato DOPO — invertendole si ottiene la stessa eccezione della
        // prima, che punta al posto sbagliato.
        org.maplibre.android.MapLibre.getInstance(
            this,
            null,
            org.maplibre.android.WellKnownTileServer.MapLibre,
        )
        org.maplibre.android.module.http.HttpRequestUtil.setOkHttpClient(
            dev.antigravity.fluidtransit.ui.map.MapHttp.client(this),
        )

        bundleManager.start()
        placesManager.start()
        // Un giro di controllo all'avvio, in sottofondo: se c'e' una versione
        // nuova lo dice la capsula sulla mappa, come deciso.
        updates.check()
        // La rete e le condizioni del telefono, guardate una volta sola per
        // tutta l'app tramite EngineConditions (tenuta offline 2,5 s,
        // validazione reale, VPN e portali captive, risparmio dati ed
        // energetico, calore). Metered.kt resta per il controllo sincrono
        // a freddo dei download del bundle su Galaxy S25.
        dev.antigravity.fluidengine.net.EngineConditions.install(this)
        applicationScope.launch {
            collectOnlineTransitions(
                states = dev.antigravity.fluidengine.foundation.FluidDeviceConditions.state,
                onOnlineChange = { online.value = it },
                onNetworkReturned = { updates.checkIfDue(reteTornata = true) },
            )
        }

        // Quando l'app torna davanti, si ricontrolla se stanotte e' uscito un
        // bundle nuovo. Senza, un processo vivo per giorni continua a servire
        // gli orari del giorno in cui l'app e' stata aperta.
        //
        // Si conta quante activity sono davanti invece di guardare la
        // singola: una rotazione ne distrugge una e ne crea un'altra, e senza
        // il conteggio sembrerebbe un ritorno dallo sfondo ogni volta che si
        // gira il telefono.
        registerActivityLifecycleCallbacks(
            object : android.app.Application.ActivityLifecycleCallbacks {
                private var davanti = 0

                override fun onActivityStarted(activity: android.app.Activity) {
                    if (davanti++ == 0) {
                        bundleManager.refreshOnForeground()
                        // Anche i luoghi si riprovano al ritorno: il file si
                        // tentava una volta per processo, e un telefono che
                        // tiene l'app in memoria per giorni — il caso normale
                        // — non lo rivedeva piu' dopo un primo avvio sui dati
                        // mobili. Costa un confronto se e' troppo presto.
                        placesManager.refreshIfNeeded()
                        // E anche il manifest remoto e l'avviso di versione
                        // nuova. Giravano solo nell'onCreate, cioe' una volta
                        // per processo: un telefono che tiene l'app in
                        // memoria per giorni non rivedeva mai il kill switch
                        // del proxy (spegnere un proxy rotto "senza una
                        // release" non raggiungeva chi non riavviava l'app) e
                        // non vedeva mai la capsula "Aggiornamento
                        // disponibile". Tutti e due si limitano da soli: il
                        // manifest a sei ore dall'ultima copia in cache,
                        // l'aggiornamento con `UpdateCheckPolicy`.
                        refreshRemoteConfig()
                        updates.checkIfDue()
                    }
                }

                override fun onActivityStopped(activity: android.app.Activity) {
                    if (davanti > 0) davanti--
                }

                override fun onActivityCreated(
                    activity: android.app.Activity,
                    savedInstanceState: android.os.Bundle?,
                ) = Unit
                override fun onActivityResumed(activity: android.app.Activity) = Unit
                override fun onActivityPaused(activity: android.app.Activity) = Unit
                override fun onActivitySaveInstanceState(
                    activity: android.app.Activity,
                    outState: android.os.Bundle,
                ) = Unit
                override fun onActivityDestroyed(activity: android.app.Activity) = Unit
            },
        )

        // Le routine: canale di notifica pronto e sveglie riarmate (dopo un
        // aggiornamento dell'app le sveglie vecchie non esistono piu'). Solo
        // quelle che mancano: se e' stata una sveglia a far nascere il
        // processo, riarmarla davanti al suo stesso giro la faceva suonare
        // due volte.
        dev.antigravity.fluidtransit.data.routines.RoutineScheduler.ensureChannel(this)
        applicationScope.launch {
            dev.antigravity.fluidtransit.data.routines.RoutineScheduler.rescheduleMissing(this@FluidTransitApp)
        }
        // La trappola nota dei widget: si ridisegnano quando cambiano i DATI,
        // non quando cambia l'ASPETTO. Il collegamento tema->updateAll e'
        // esplicito, o cambiare accento non si vede sulla home. E un
        // updateAll all'avvio rinfresca gli orari mostrati.
        applicationScope.launch {
            // Ma non SUBITO: l'avvio dell'app e' il momento peggiore.
            //
            // Ridisegnare un widget vuol dire ricostruirgli il tabellone —
            // aspettare il bundle, chiedere i ritardi — e poi consegnare i
            // RemoteViews, che arrivano a destinazione sul thread principale.
            // All'avvio quel thread sta gia' componendo la prima schermata,
            // e sull'emulatore si e' visto il conto: tre "Fluid Transit isn't
            // responding" di fila, tutti con motivo "No response to
            // onStartJob", cioe' un lavoro di sistema che non riusciva a
            // partire. Il widget sta sulla home da cui si e' appena usciti:
            // quattro secondi piu' tardi non se ne accorge nessuno.
            kotlinx.coroutines.delay(AVVIO_WIDGET_MS)
            runCatching {
                dev.antigravity.fluidtransit.ui.widget.StopWidget().updateAll(this@FluidTransitApp)
                dev.antigravity.fluidtransit.ui.widget.RoutineWidget().updateAll(this@FluidTransitApp)
            }
            runCatching {
                dev.antigravity.fluidtransit.ui.widget.WidgetRefresher
                    .scheduleNext(this@FluidTransitApp)
            }
            // Filtra solo le chiavi di aspetto che entrano in engineWidgetPalette:
            // cosi' cambiare l'aptica o altri flag di EngineSettings non ridisegna
            // i widget (ne' rifa' il giro di rete dei ritardi) senza motivo.
            settingsStore.settings
                .map(::widgetAppearanceKey)
                .distinctUntilChanged()
                .drop(1)
                .collect {
                    runCatching {
                        dev.antigravity.fluidtransit.ui.widget.StopWidget().updateAll(this@FluidTransitApp)
                        dev.antigravity.fluidtransit.ui.widget.RoutineWidget().updateAll(this@FluidTransitApp)
                    }
                }
        }
        // E quando cambiano le ROUTINE, che e' l'altro dato di quel widget.
        //
        // Si creano dal dettaglio di un viaggio, si mettono in pausa e si
        // cancellano dalla scheda Oggi e dall'assistente, e il widget non ne
        // sapeva niente fino al giro seguente: cancellata una routine, sulla
        // home restava scritta com'era — visto oggi, "Per oggi e' andata" su
        // una routine che non esisteva piu'.
        applicationScope.launch {
            routines.version.drop(1).collect {
                runCatching {
                    dev.antigravity.fluidtransit.ui.widget.RoutineWidget()
                        .updateAll(this@FluidTransitApp)
                }
            }
        }
        // Un bundle nuovo azzera i ritardi. Gli indici di corsa cambiano a
        // ogni build, quindi tenersi le osservazioni vecchie vuol dire
        // attribuirle a corse a caso.
        applicationScope.launch {
            var lastBuild: Long? = null
            bundleManager.state.collect { s ->
                val id = (s as? BundleManager.BundleState.Ready)?.buildId ?: return@collect
                val prev = lastBuild
                if (prev != null && prev != id) {
                    // Non basta azzerare il modello dei ritardi. Le cancellate,
                    // i mezzi vivi e le previsioni risolte hanno dentro indici
                    // di corsa del bundle di ieri, e si ricostruivano solo
                    // quando il proxy pubblicava uno snapshot nuovo: fino a
                    // due minuti dopo, perche' le risposte 304 non emettono
                    // niente. In quella finestra Oggi, Preferiti e i
                    // tabelloni appiccicavano i ritardi di una corsa a
                    // un'altra, e la navigazione poteva annunciare "cancellata"
                    // un bus sano. Si svuota subito (nessuna informazione
                    // batte quella sbagliata) e si risolve di nuovo contro il
                    // lettore nuovo con gli ultimi snapshot che si hanno.
                    //
                    // Sotto il lucchetto delle risoluzioni: un giro che stava
                    // risolvendo col lettore di ieri su un altro thread (lo
                    // scope e' Default) finisce PRIMA dello svuotamento, non
                    // in mezzo, e uno che parte dopo trova gia' il lettore
                    // nuovo. Ogni risoluzione e' in un runCatching: se una
                    // lancia, il collettore deve restare vivo, altrimenti
                    // da quel momento nessuno scambio svuoterebbe piu' niente
                    // e tornerebbe la finestra degli indici vecchi.
                    synchronized(risoluzioneLock) {
                        delayModel.clear()
                        canceledTrips.value = emptySet()
                        tripsWithVehicle.value = emptySet()
                        livePredictions.value = null
                        runCatching { resolveDelays(realtime.delays.value) }
                        runCatching { resolveVehicles(realtime.vehicles.value) }
                        runCatching { resolvePredictions(realtime.predictions.value) }
                    }
                    liveVersion.value += 1
                }
                lastBuild = id
            }
        }
        // Ogni giro di trip-updates entra nel modello dei ritardi, da qui e
        // una volta sola, qualunque schermata sia aperta.
        applicationScope.launch {
            realtime.delays.collect { snapshot ->
                resolveDelays(snapshot)
                // Per ultimo, quando tutto e' dentro: e' il segnale su cui i
                // tabelloni si ricalcolano.
                liveVersion.value += 1
            }
        }

        // I gruppi di banchine, appena il bundle e' pronto.
        applicationScope.launch {
            bundleManager.state.collect { state ->
                val reader = (state as? BundleManager.BundleState.Ready)?.reader
                stopGroups.value = if (reader == null) {
                    null
                } else {
                    searchIndexFailed.value = false
                    runCatching {
                        dev.antigravity.fluidtransit.routing.StopGroups.build(reader)
                    }.getOrNull().also { gruppi ->
                        // Senza gruppi l'indice di ricerca non si costruisce,
                        // e chi lo aspetta deve saperlo: prima restava null
                        // col fallimento spento, e la barra diceva "Sto
                        // preparando la ricerca" per tutta la sessione.
                        if (gruppi == null) searchIndexFailed.value = true
                    }
                }
            }
        }

        // E subito dopo l'indice di ricerca, che dai gruppi dipende: senza,
        // uscirebbero le righe doppie che l'indice esiste per evitare.
        applicationScope.launch {
            stopGroups.collect { groups ->
                val reader =
                    (bundleManager.state.value as? BundleManager.BundleState.Ready)?.reader
                if (reader == null || groups == null) {
                    searchIndex.value = null
                    // Il fallimento dei gruppi lo segna chi li costruisce;
                    // qui si spegne solo quando gli orari non ci sono.
                    if (reader == null) searchIndexFailed.value = false
                } else {
                    val built = kotlinx.coroutines.withContext(Dispatchers.Default) {
                        runCatching {
                            dev.antigravity.fluidtransit.ui.map.SearchIndex.build(reader, groups)
                        }.getOrNull()
                    }
                    searchIndex.value = built
                    searchIndexFailed.value = built == null
                }
            }
        }

        // Le previsioni per fermata, risolte contro il bundle una volta per
        // snapshot: la corsa in indice, e lo scarto fra lo stop_sequence del
        // feed e la posizione nel pattern verificato contro le due ancore.
        applicationScope.launch {
            realtime.predictions.collect { set ->
                resolvePredictions(set)
                liveVersion.value += 1
            }
        }

        // I mezzi vivi, risolti in indici di corsa. Stessa ragione del
        // collettore qui sopra: deve succedere una volta sola e senza che
        // dipenda da quale schermata e' aperta.
        applicationScope.launch {
            realtime.vehicles.collect { snapshot ->
                resolveVehicles(snapshot)
                liveVersion.value += 1
            }
        }
        // Il manifest remoto, se la copia in cache e' vecchia. Non blocca
        // niente: finche' non arriva l'app usa l'ultima risposta valida.
        refreshRemoteConfig()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // Android puo' ripristinare Locale.getDefault() dalla configurazione
        // di sistema al cambio orientamento o impostazioni: lo rifissiamo a it.
        pinItalianLocale()
    }

    /**
     * Rilegge il manifest remoto se la copia in cache e' piu' vecchia
     * dell'intervallo (sei ore, lo decide l'engine).
     *
     * Con un solo volo alla volta: all'avvio la chiamano l'onCreate e il primo
     * ritorno in primo piano a pochi millisecondi uno dall'altro, e
     * `refreshIfStale` legge la cache prima di scrivere, quindi due chiamate
     * vicine scaricavano due volte lo stesso file.
     */
    private fun refreshRemoteConfig() {
        if (!remoteRefreshing.compareAndSet(false, true)) return
        applicationScope.launch {
            try {
                runCatching { remoteConfig.refreshIfStale() }
            } finally {
                remoteRefreshing.set(false)
            }
        }
    }

    private val remoteRefreshing = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Un giro di trip-updates, risolto contro il bundle di adesso: entra nel
     * modello dei ritardi e fissa l'insieme delle cancellate.
     *
     * Sta in una funzione perche' lo chiamano in due: il collettore che
     * riceve gli snapshot e lo scambio del bundle, che deve ricostruire tutto
     * subito invece di aspettare il giro seguente.
     */
    private fun resolveDelays(snapshot: dev.antigravity.fluidtransit.data.rt.RtDelays?) =
        synchronized(risoluzioneLock) { resolveDelaysLocked(snapshot) }

    private fun resolveDelaysLocked(snapshot: dev.antigravity.fluidtransit.data.rt.RtDelays?) {
        // Le cancellate viaggiano insieme ai ritardi: chi le vuole
        // (la navigazione) altrimenti doveva ricostruire l'intero
        // snapshot risolto — ottocento oggetti e tre mappe — solo per
        // leggerne un insieme di interi.
        val ready = bundleManager.state.value as? BundleManager.BundleState.Ready
        val reader = ready?.reader
        if (reader == null || snapshot == null) {
            // Senza orari o senza snapshot non si sa piu' niente di
            // cosa sia cancellato: meglio nessuna informazione che
            // una vecchia.
            canceledTrips.value = emptySet()
            return
        }
        val at = snapshot.feedTimestamp.takeIf { it > 0 }
            ?: (System.currentTimeMillis() / 1000)
        for (d in snapshot.byTripHash.values) {
            if (d.canceled || d.noData) continue
            // Lo scambio del bundle non prende il lucchetto mentre pubblica
            // il lettore nuovo: se succede a meta' di questo ciclo (centinaia
            // di risoluzioni), gli indici che restano sono di ieri e
            // scriverli nel modello gia' svuotato li appiccicherebbe a corse
            // sbagliate fino a forgetBefore, cioe' mezz'ora.
            if (!ancoraCorrente(reader)) return
            val trip = reader.findTripByIdHash(d.tripHash).takeIf { it >= 0 }
                ?: reader.findTripByRouteAndDeparture(
                    d.routeHash,
                    d.direction,
                    d.startTimeSec,
                ).takeIf { it >= 0 }
                ?: continue
            delayModel.observe(trip, d.delaySec, d.nextStopSeq, at)
        }
        // Si costruisce e poi si assegna, in un colpo solo. Prima
        // l'insieme si svuotava all'inizio del giro e si riempiva
        // alla fine: fra le due cose ci sono novecento risoluzioni
        // contro il bundle, e per tutta quella finestra — ogni trenta
        // secondi — nessuna corsa risultava cancellata. Un tabellone
        // che si ricalcolava li' in mezzo mostrava un bus che non
        // viene come se venisse.
        val cancellate = snapshot.byTripHash.values
            .asSequence()
            .filter { it.canceled }
            .mapNotNull { d ->
                reader.findTripByIdHash(d.tripHash).takeIf { it >= 0 }
                    ?: reader.findTripByRouteAndDeparture(
                        d.routeHash,
                        d.direction,
                        d.startTimeSec,
                    ).takeIf { it >= 0 }
            }
            .toSet()
        // Se nel frattempo il bundle e' stato scambiato, questi indici sono
        // gia' vecchi: lo scambio ricostruisce per conto suo, e scrivere qui
        // li rimetterebbe sopra quelli giusti.
        if (!ancoraCorrente(reader)) return
        canceledTrips.value = cancellate
        // Le corse di cui non si sente parlare da mezz'ora sono
        // finite: la memoria non deve crescere per sempre.
        delayModel.forgetBefore(at - 30 * 60)
    }

    /** Le previsioni per fermata, risolte contro il bundle di adesso. */
    private fun resolvePredictions(set: dev.antigravity.fluidtransit.data.rt.RtPredictionSet?) =
        synchronized(risoluzioneLock) { resolvePredictionsLocked(set) }

    private fun resolvePredictionsLocked(set: dev.antigravity.fluidtransit.data.rt.RtPredictionSet?) {
        val ready = bundleManager.state.value as? BundleManager.BundleState.Ready
        val reader = ready?.reader
        if (set == null || reader == null) {
            livePredictions.value = null
            return
        }
        // Come in DepartureBoards.risolvi: un feed anomalo non deve uccidere
        // chi chiama. Senza previsioni risolte si ripiega sul modello.
        val risolte = runCatching {
            dev.antigravity.fluidtransit.data.departures
            .LiveFromPredictions.resolve(
                reader = reader,
                set = set,
                fallback = dev.antigravity.fluidtransit.data.departures.LiveFromFeed(
                    delays = delayModel,
                    canceled = canceledTrips.value,
                    withVehicle = tripsWithVehicle.value,
                    vehiclesFeedTimestamp = realtime.vehicles.value?.feedTimestamp ?: 0L,
                ),
                canceledTrips = canceledTrips.value,
                withVehicle = tripsWithVehicle.value,
            )
        }.getOrNull()
        if (ancoraCorrente(reader)) livePredictions.value = risolte
    }

    /** I mezzi vivi, risolti in indici di corsa contro il bundle di adesso. */
    private fun resolveVehicles(snapshot: dev.antigravity.fluidtransit.data.rt.RtVehicles?) =
        synchronized(risoluzioneLock) { resolveVehiclesLocked(snapshot) }

    private fun resolveVehiclesLocked(snapshot: dev.antigravity.fluidtransit.data.rt.RtVehicles?) {
        val ready = bundleManager.state.value as? BundleManager.BundleState.Ready
        val reader = ready?.reader
        if (snapshot == null || reader == null) {
            tripsWithVehicle.value = emptySet()
            return
        }
        snapshot.list
            .asSequence()
            .mapNotNull { v ->
                reader.findTripByIdHash(v.tripHash).takeIf { it >= 0 }
                    ?: reader.findTripByRouteAndDeparture(
                        v.routeHash,
                        v.direction,
                        v.startTimeSec,
                    ).takeIf { it >= 0 }
            }
            .toSet()
            .let { if (ancoraCorrente(reader)) tripsWithVehicle.value = it }
    }

    /**
     * Serializza le risoluzioni contro il bundle (ritardi, mezzi, previsioni)
     * e il blocco dello scambio che svuota tutto. Lo scope dell'Application e'
     * Default, quindi i collettori girano in parallelo: senza, un giro iniziato
     * col lettore di ieri poteva scrivere sopra lo svuotamento dello scambio.
     */
    internal val risoluzioneLock = Any()

    /** Il lettore con cui si e' risolto e' ancora quello in uso? */
    internal fun ancoraCorrente(reader: dev.antigravity.fluidtransit.routing.BundleReader): Boolean =
        (bundleManager.state.value as? BundleManager.BundleState.Ready)?.reader === reader

    companion object {
        /** Quanto si aspetta, all'avvio, prima di toccare i widget. */
        private const val AVVIO_WIDGET_MS = 4_000L

        const val MANIFEST_URL =
            "https://raw.githubusercontent.com/Casual76/Fluid-transit/main/manifest.json"

        /** Fissa la Locale di processo all'italiano (decisione D-06). */
        internal fun pinItalianLocale() {
            java.util.Locale.setDefault(java.util.Locale.ITALY)
        }
    }
}

/**
 * Chiave dei soli campi di [EngineSettings] che cambiano la tavolozza dei widget
 * (`engineWidgetPalette`). Separata dal flusso completo cosi' cambiare aptica o
 * altri flag non forza un `updateAll()` di tutti i widget sulla Home.
 */
internal fun widgetAppearanceKey(
    settings: dev.antigravity.fluidengine.foundation.EngineSettings,
): List<Any> = listOf(
    settings.themeMode,
    settings.accentMode,
    settings.customAccentName,
    settings.dynamicColorEnabled,
    settings.amoledEnabled,
)

/**
 * Collega le condizioni dell'engine (`FluidDeviceConditions.state`) allo stato
 * [onOnlineChange] dell'app e al segnale [onNetworkReturned] di rientro in rete.
 *
 * Finche' le condizioni sono sconosciute (`known == false`, avvio a freddo prima
 * della prima lettura), non pubblica nulla cosi' lo stato iniziale `online = true`
 * non lampeggia offline; al passaggio da offline a online aggiorna prima
 * [onOnlineChange] e poi invoca [onNetworkReturned].
 */
internal suspend fun collectOnlineTransitions(
    states: kotlinx.coroutines.flow.Flow<dev.antigravity.fluidengine.foundation.FluidConditions>,
    onOnlineChange: (Boolean) -> Unit,
    onNetworkReturned: () -> Unit,
) {
    var eraGiu = false
    states.collect { c ->
        if (!c.known) return@collect
        onOnlineChange(c.online)
        if (c.online && eraGiu) onNetworkReturned()
        eraGiu = !c.online
    }
}
