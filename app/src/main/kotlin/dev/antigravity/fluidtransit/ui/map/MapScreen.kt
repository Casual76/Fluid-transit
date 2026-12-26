package dev.antigravity.fluidtransit.ui.map

import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsets
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Info
import dev.antigravity.fluidengine.ui.fluid.icons.Layers
import dev.antigravity.fluidengine.ui.fluid.icons.LocationSearching
import dev.antigravity.fluidengine.ui.fluid.icons.MyLocation
import dev.antigravity.fluidtransit.ui.icons.Explore
import dev.antigravity.fluidengine.map.icons.NearMe
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.luminance
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.navigationBarsPadding
import java.time.Instant
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistConsent
import dev.antigravity.fluidengine.aiui.aria.FluidAskAria
import dev.antigravity.fluidengine.aiui.aria.FluidAskAriaHome
import dev.antigravity.fluidengine.aiui.aria.FluidAskAriaStrings
import dev.antigravity.fluidengine.aiui.aria.fluidAskAriaPage
import dev.antigravity.fluidengine.aiui.aria.rememberFluidAskAriaState
import dev.antigravity.fluidengine.aiui.chat.FluidComposerPagePill
import dev.antigravity.fluidengine.aiui.chat.FluidPageContextStrings
import dev.antigravity.fluidengine.aiui.chat.fluidCopyToClipboard
import dev.antigravity.fluidengine.foundation.FluidLanguage
import dev.antigravity.fluidengine.notify.FluidNotify
import dev.antigravity.fluidengine.ui.fluid.FluidConfirmationPreset
import dev.antigravity.fluidengine.ui.fluid.FluidFloatingTabBarDefaults
import dev.antigravity.fluidengine.ui.fluid.FluidFullScreenConfirmation
import dev.antigravity.fluidengine.ui.fluid.FluidNotification
import dev.antigravity.fluidengine.ui.fluid.FluidNotificationTone
import dev.antigravity.fluidengine.ui.fluid.FluidSweepHost
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidengine.ui.fluid.glassBackdropSource
import dev.antigravity.fluidengine.ui.fluid.rememberFluidSweepController
import dev.antigravity.fluidtransit.FluidTransitApp
import dev.antigravity.fluidtransit.data.account.mergePlacesWithShared
import dev.antigravity.fluidtransit.data.notify.TransitNotify
import dev.antigravity.fluidtransit.data.routines.saveAndSchedule
import dev.antigravity.fluidtransit.ui.common.savedOrWarn
import dev.antigravity.fluidtransit.ui.assistant.WhatAriaSeesDialog
import dev.antigravity.fluidtransit.ui.assistant.ariaSuggestionsFor
import dev.antigravity.fluidtransit.ui.assistant.buildTransitAriaPage
import dev.antigravity.fluidtransit.ui.nav.NavOverlay
import dev.antigravity.fluidtransit.data.bundle.BundleManager.BundleState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * La schermata mappa: nessun titolo, mappa a tutto schermo, chrome in vetro
 * sopra — barra di ricerca col microfono, chip dei filtri, cambio livello in
 * basso a sinistra sopra l'attribuzione, tasto posizione in basso a destra.
 * Tutto come da spec decisa con l'utente il 31/08.
 */
/**
 * Oltre questa eta' del feed i bus non si disegnano: meglio una mappa senza
 * mezzi per due secondi che mezzi dove non sono. Il tetto vero dell'origine
 * e' ~120 s, quindi tre minuti separano "normale" da "il proxy dormiva".
 *
 * Il numero e' quello del vocabolario, perche' la scheda di un bus smette di
 * dire "live" allo stesso istante in cui la mappa lo toglie.
 */
private const val STALE_HIDE_SECONDS =
    dev.antigravity.fluidtransit.routing.Words.POSITION_STALE_SECONDS.toLong()

/**
 * Sotto questa distanza partenza e arrivo sono lo stesso posto.
 *
 * Sessanta metri: la larghezza di un incrocio. Chi deve fare sessanta metri
 * li fa a piedi senza chiederlo a un'app, e un viaggio da qui a qui e' la
 * risposta giusta a una domanda che nessuno ha fatto.
 */
internal const val SAME_PLACE_M = 60.0

@androidx.compose.runtime.Composable
@kotlin.OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
fun MapScreen(
    app: FluidTransitApp,
    backdrop: GlassBackdropState,
    onTabBarHidden: (Boolean) -> Unit = {},
    intent: MapIntent? = null,
    onIntentConsumed: () -> Unit = {},
    onOpenDataStatus: () -> Unit = {},
    onOpenAlerts: () -> Unit = {},
) {
    val context = LocalContext.current
    // Lo scuro della mappa segue il tema DELL'APP, non quello di sistema:
    // chi forza "Scuro" dalle Impostazioni deve vedere anche la mappa scura.
    // La luminanza dello sfondo Material e' la verita' gia' risolta da
    // FluidTheme, qualunque sia la combinazione di impostazioni.
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val bundleState by app.bundleManager.state.collectAsStateWithLifecycle()
    val ready = bundleState as? BundleState.Ready

    // Le scelte fatte sulla mappa si ritrovano.
    //
    // La vista e il filtro stavano solo nello stato salvabile: sopravvivevano
    // a una rotazione e non alla chiusura dell'app. Chi metteva il filtro su
    // "Urbani" o passava al satellite li ritrovava come prima il giorno dopo.
    // Sono piccole, ma sono della stessa famiglia del "si comporta in modo
    // diverso ogni volta": una scelta fatta apposta che sparisce da sola. E
    // ricordarle non nasconde niente, perche' i chip e il tasto dicono sempre
    // in che stato sono.
    val mapPrefs = remember(context) { MapPrefs(context) }
    var mode by rememberSaveable { mutableStateOf(mapPrefs.mode) }
    var filter by rememberSaveable { mutableStateOf(mapPrefs.filter) }
    var follow by rememberSaveable { mutableStateOf(FollowMode.FREE) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var panel by rememberSaveable(stateSaver = PanelSaver) {
        mutableStateOf<Panel?>(null)
    }
    var routeDirection by rememberSaveable { mutableStateOf(0) }

    /**
     * Il bundle con cui e' stato aperto il pannello. Il guardiano che lo
     * confronta sta piu' sotto, dopo `exitRouteMode`, perche' quando butta un
     * pannello deve rimettere a posto anche la mappa.
     */
    var panelBuild by rememberSaveable { mutableStateOf(0L) }

    // Lo zoom corrente (a camera ferma): decide se i bus vivi si scaricano.
    //
    // Salvabile, non solo `remember`: e' proprio questo valore che riaccende
    // il polling, e tornandoci sopra da un'altra scheda ripartiva da
    // HOME_ZOOM (7.6), sotto la soglia. Si tornava sulla mappa e il live era
    // spento finche' non si zoomava di nuovo a mano.
    var cameraZoom by rememberSaveable { mutableStateOf(MapCatalog.HOME_ZOOM) }

    // La modalita' linea (e la scheda corsa, che vive nello stesso posto)
    // prende il posto della tab bar: la shell lo sa da qui.
    var navActive by remember { mutableStateOf(false) }

    /** In navigazione: l'utente ha spanato la mappa e adesso comanda lui. */
    var navManuale by remember { mutableStateOf(false) }

    /** Quanto e' alta la card del viaggio: la camera ci lascia lo spazio. */
    var navCardHeight by remember { mutableStateOf(0) }


    // Precisa O approssimativa. Da Android 12 chi apre la finestra del
    // permesso puo' scegliere "approssimativa", che concede solo COARSE: qui
    // si guardava soltanto FINE, e per l'app era come aver detto di no —
    // niente "qui intorno", niente mirino, e il tasto che richiedeva un
    // permesso gia' dato. Per le fermate vicine l'approssimativa basta.
    fun posizioneConcessa() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    var locationGranted by remember { mutableStateOf(posizioneConcessa()) }
    // Il permesso dell'app e la Posizione di Android sono DUE interruttori.
    //
    // Il secondo si spegne dal pannello rapido, ed e' il caso comune: con il
    // permesso concesso e la Posizione spenta il mirino cambiava icona e la
    // mappa restava ferma, senza un rilevamento in arrivo e senza una parola
    // che dicesse perche'. Si tiene qui per poterlo dire, e per non far finta
    // di seguire una posizione che non c'e'.
    var serviceOn by remember { mutableStateOf(posizioneDiSistemaAccesa(context)) }
    // La mappa e' in attesa di una posizione: o non si e' potuta seguire
    // all'avvio, o si e' mandata la persona ad accenderla. Quando torna
    // accesa si segue, ma solo se nel frattempo non ha preso in mano la
    // mappa — un gesto la butta a FREE e toglie l'attesa.
    var attendiPosizione by remember { mutableStateOf(false) }
    /** Cosa dire al ritorno dalle impostazioni di Android: vedi `avvisa`. */
    var ritornoDaImpostazioni by rememberSaveable { mutableStateOf<RitornoDaImpostazioni?>(null) }
    // E si riguarda a ogni ritorno nell'app: chi va nelle Impostazioni di
    // Android e accende la posizione da li', tornando trovava l'app
    // convinta del contrario finche' non la chiudeva.
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        val adesso = posizioneConcessa()
        if (adesso != locationGranted) locationGranted = adesso
        val acceso = posizioneDiSistemaAccesa(context)
        if (acceso != serviceOn) serviceOn = acceso
        app.ariaController.refreshStatus()
    }

    val controller = remember { TransitMapController(context) }
    val scope = rememberCoroutineScope()

    val notifications = dev.antigravity.fluidengine.ui.fluid.LocalFluidNotificationHostState.current

    // L'Activity dietro il Context: in Compose puo' essere un ContextWrapper.
    fun activityCorrente(): Activity? =
        generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>()
            .firstOrNull()

    // Il permesso negato per sempre non deve diventare un tasto morto.
    //
    // Toccando il mirino, se il permesso e' stato negato due volte, Android
    // non mostra piu' nessuna finestra: la richiesta torna indietro negata
    // all'istante e il tasto non faceva niente. Un tasto che non fa niente
    // e' peggio di un tasto che manca, perche' insegna a non fidarsi anche
    // degli altri — e questo e' il tasto con cui si chiede "dove sono".
    //
    // Dopo la finestra, negato piu' "non mostrare la spiegazione" vuol dire
    // esattamente questo, ed e' l'unico momento in cui quella combinazione
    // non e' ambigua: prima della prima richiesta e' falsa anche per chi non
    // ha mai deciso niente. Vale per ogni permesso, non solo per la posizione.
    fun negatoPerSempre(vararg permessi: String): Boolean {
        val activity = activityCorrente() ?: return false
        return permessi.none {
            androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(activity, it)
        }
    }

    // Il modo di dire "questo non parte, e questo e' il perche'".
    //
    // Sta qui e non in ogni sito di chiamata perche' erano gia' due, e
    // le due copie sarebbero divergenti al primo ritocco: il permesso della
    // posizione e quello delle notifiche negano allo stesso modo — la
    // richiesta torna indietro all'istante e il tasto sembra morto — e si
    // rimediano allo stesso modo, con una parola e con l'interruttore.
    fun mostra(id: String, titolo: String, messaggio: String) {
        scope.launch {
            notifications?.show(
                FluidNotification(
                    id = id,
                    title = titolo,
                    message = messaggio,
                    tone = FluidNotificationTone.Warning,
                ),
            )
        }
    }

    /**
     * Quando si porta la persona nelle impostazioni di Android, la parola si
     * dice al ritorno, e solo se e' ancora vera.
     *
     * Messa in coda prima di partire, la notizia non faceva in tempo a
     * comparire — il pannello aspetta che l'app sia davanti — e compariva al
     * ritorno: la persona aveva appena acceso la posizione, la mappa
     * cominciava a seguirla, e un banner giallo diceva "La posizione del
     * telefono e' spenta... Ti porto dov'e' l'interruttore".
     */
    fun avvisa(
        id: String,
        titolo: String,
        messaggio: String,
        impostazioni: Intent? = null,
        motivo: NotifMotivo? = null,
    ) {
        if (impostazioni == null) {
            mostra(id, titolo, messaggio)
            return
        }
        val aperta = runCatching { activityCorrente()?.startActivity(impostazioni) }.isSuccess
        if (aperta) {
            ritornoDaImpostazioni = RitornoDaImpostazioni(id, titolo, messaggio, motivo)
        } else {
            mostra(id, titolo, messaggio)
        }
    }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        val r = ritornoDaImpostazioni ?: return@LifecycleEventEffect
        ritornoDaImpostazioni = null
        // Si salva il motivo, non una lambda che trattiene la vecchia Activity.
        val ancoraVero = when {
            r.motivo != null -> !r.motivo.canPost(context)
            r.id == "posizione-spenta" -> !posizioneDiSistemaAccesa(context)
            r.id == "posizione-negata" -> !posizioneConcessa()
            else -> true
        }
        if (ancoraVero) mostra(r.id, r.titolo, r.messaggio)
    }

    // La Posizione di Android spenta, col permesso dell'app gia' concesso.
    fun posizioneSpenta(apri: Boolean) {
        serviceOn = false
        attendiPosizione = true
        avvisa(
            id = "posizione-spenta",
            titolo = "La posizione del telefono è spenta",
            messaggio = "Accendila dalle impostazioni di Android: è così che la " +
                "mappa ti trova.",
            impostazioni = if (apri) {
                Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)
            } else {
                null
            },
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { risposte ->
        val granted = risposte.values.any { it } || posizioneConcessa()
        locationGranted = granted
        if (granted) {
            // Il permesso non basta: con la Posizione di Android spenta non
            // arriva nessun rilevamento, e segnare "seguo" sarebbe dire una
            // cosa che non sta succedendo.
            if (posizioneDiSistemaAccesa(context)) {
                follow = FollowMode.FOLLOW
            } else {
                posizioneSpenta(apri = false)
            }
        } else if (
            negatoPerSempre(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            )
        ) {
            avvisa(
                id = "posizione-negata",
                titolo = "Il permesso di posizione è negato",
                messaggio = "Android non lo chiede più: si accende dalle impostazioni " +
                    "dell'app. Senza, la mappa usa il centro di quello che stai guardando.",
                impostazioni = Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.fromParts("package", context.packageName, null),
                ),
            )
        }
    }

    // Il tocco sul mirino, e sulla capsula "qui intorno" che fa la stessa cosa.
    //
    // La Posizione di Android si rilegge ADESSO e non dallo stato: chi la
    // accende o la spegne dal pannello rapido con la mappa aperta non fa
    // scattare nessun ritorno nell'app, e il tasto deciderebbe su un dato
    // vecchio. La decisione a tre rami sta in `mirinoAction`, con il suo test.
    fun toccaPosizione(followAttuale: FollowMode) {
        val acceso = posizioneDiSistemaAccesa(context)
        serviceOn = acceso
        when (val azione = mirinoAction(locationGranted, acceso, followAttuale)) {
            MirinoAction.ChiediPermesso -> permissionLauncher.launch(POSIZIONE)
            MirinoAction.ApriImpostazioni -> posizioneSpenta(apri = true)
            is MirinoAction.Segui -> {
                attendiPosizione = false
                follow = azione.modo
            }
        }
    }

    // «Chiedi ad Aria» tramite PampAI (D-01): la goccia vive sulla mappa e la risposta
    // resta in `app.ariaController` (scope Application) cosi' rotazioni e cambi scheda
    // non la perdono mai.
    val ariaState = rememberFluidAskAriaState()
    val ariaStatus by app.ariaController.status.collectAsStateWithLifecycle()
    val ariaTurn by app.ariaController.turn.collectAsStateWithLifecycle()
    val ariaPendingConsent by app.ariaController.pendingConsent.collectAsStateWithLifecycle()
    val ariaLastChatId by app.ariaController.lastChatId.collectAsStateWithLifecycle()
    var includeAriaPage by rememberSaveable { mutableStateOf(true) }
    var showWhatAriaSees by remember { mutableStateOf(false) }
    var activeConsentId by rememberSaveable { mutableStateOf<String?>(null) }
    var hasConsentResendPage by remember { mutableStateOf(false) }
    var consentResendPage by remember { mutableStateOf<dev.antigravity.fluidengine.ai.bridge.assist.AiAssistPage?>(null) }
    val ariaUnavailable = remember(ariaStatus) {
        app.ariaController.unavailableFor(
            status = ariaStatus,
            onStartActivity = { intent -> runCatching { context.startActivity(intent) }.isSuccess },
            onMissingStore = { hint ->
                mostra(
                    id = "aria-store-assente",
                    titolo = "Pampa Store non c'è",
                    messaggio = hint,
                )
            },
        )
    }

    var micForAria by remember { mutableStateOf(false) }
    val micLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val perAria = micForAria
        micForAria = false
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
            if (!spoken.isNullOrBlank()) {
                if (perAria && ariaUnavailable == null) {
                    ariaState.openField()
                    ariaState.draft = spoken
                    ariaState.submit()
                } else {
                    query = spoken
                    searchOpen = true
                }
            }
        }
    }

    // Il mic di sistema: funziona sia per la barra di ricerca sia per dettare una
    // domanda ad Aria, senza richiedere il permesso RECORD_AUDIO all'app (F8.40).
    fun launchSystemMic(forAria: Boolean = false) {
        micForAria = forAria
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "it-IT")
            putExtra(
                RecognizerIntent.EXTRA_PROMPT,
                if (forAria) "Chiedi ad Aria…" else "Che fermata, linea o posto cerchi?",
            )
        }
        // Un telefono senza un servizio di riconoscimento vocale — senza
        // Google, LineageOS, certi Huawei: proprio quelli a cui l'app pensa
        // quando evita i Play Services — non ha nessuno che risponda a questo
        // intent, e il lancio lancia ActivityNotFoundException. Il runCatching
        // di prima la inghiottiva: il tasto piu' vistoso della barra non
        // faceva niente, ne' una tastiera ne' una parola.
        //
        // Niente resolveActivity ne' isRecognitionAvailable: il manifest non
        // ha <queries>, e da Android 11 direbbero "no" anche a un telefono
        // che il riconoscimento ce l'ha. Si prova, e si cade in piedi.
        fun senzaRiconoscimentoVocale() {
            micForAria = false
            if (forAria && ariaUnavailable == null) {
                ariaState.openField()
            } else {
                // Si apre la barra: la tastiera sale da sola e si scrive a mano.
                searchOpen = true
            }
            avvisa(
                id = "mic-assente",
                titolo = "Il riconoscimento vocale non c'è su questo telefono",
                messaggio = if (forAria) {
                    "Scrivi la domanda nel campo di Aria."
                } else {
                    "Scrivi il nome della fermata, della linea o del posto nella barra."
                },
            )
        }
        try {
            micLauncher.launch(intent)
        } catch (_: ActivityNotFoundException) {
            senzaRiconoscimentoVocale()
        } catch (_: SecurityException) {
            // Un servizio che c'e' ma non si lascia avviare: per chi tocca
            // il tasto e' la stessa cosa che non averlo.
            senzaRiconoscimentoVocale()
        }
    }

    val ariaConsentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val launchedId = activeConsentId
        activeConsentId = null
        val resolution = app.ariaController.handleConsentAnswer(
            consentId = launchedId,
            answer = AiAssistConsent.resultOf(result.resultCode, result.data),
        )
        resolution.includePageOverride?.let { includeAriaPage = it }
        val resend = resolution.resendText
        if (resend != null) {
            // Il reinvio usa esattamente la pagina catturata nell'invio originale (o null se
            // l'utente ha scelto «Senza la pagina»), non una pagina cambiata nel frattempo.
            consentResendPage = resolution.resendPage
            hasConsentResendPage = true
            ariaState.openField()
            ariaState.draft = resend
            if (ariaState.submit() == null) {
                hasConsentResendPage = false
                consentResendPage = null
            }
        }
    }

    val ariaChatLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { }

    LaunchedEffect(ariaPendingConsent?.id) {
        val pending = ariaPendingConsent ?: return@LaunchedEffect
        ariaState.release(pending.request.id, restoreDraft = true)
        if (ariaState.draft.isEmpty()) ariaState.draft = pending.request.text
        // Idempotente su `pending.id`: una ricreazione dell'Activity mentre il foglio di PampAI
        // e' gia' aperto non rilancia mai una seconda Activity.
        val intent = app.ariaController.claimConsentLaunch(pending.id) ?: return@LaunchedEffect
        activeConsentId = pending.id
        runCatching { ariaConsentLauncher.launch(intent) }.onFailure {
            activeConsentId = null
            app.ariaController.clearPendingConsent(pending.id)
            mostra(
                id = "aria-consenso-errore",
                titolo = "Impossibile aprire PampAI",
                messaggio = "Apri PampAI per consentire le domande da Fluid Transit.",
            )
        }
    }

    /** Si sta scrivendo il nome di un posto: il pannello sale sopra la tastiera. */
    var placeEditing by remember { mutableStateOf(false) }
    // Stato della conferma a tutto schermo R35 (creazione routine e arrivo
    // navigazione): tenuto prima del controllo della tab bar cosi' questa si
    // nasconde finche' la conferma e' davanti.
    var confirmationTitle by remember { mutableStateOf<String?>(null) }
    var confirmationSubtitle by remember { mutableStateOf<String?>(null) }
    // La tab bar si toglie di mezzo anche per Aria (campo aperto o avviso della
    // goccia spenta). Si apre nello stesso posto in fondo, e la barra — disegnata
    // dopo, sopra — le coprirebbe la riga di scrittura e i tasti.
    LaunchedEffect(panel, navActive, ariaState.isOpen, ariaState.showsWhy, confirmationTitle) {
        onTabBarHidden(
            navActive || ariaState.isOpen || ariaState.showsWhy || confirmationTitle != null ||
                panel is Panel.RouteMini || panel is Panel.RouteFull ||
                panel is Panel.TripMini || panel is Panel.TripFull,
        )
    }

    // Il permesso notifiche (Android 13+): si chiede quando nasce la prima
    // routine, cioe' quando la notifica ha un motivo di esistere.
    //
    // Il perche' si e' chiesto decide cosa si perde se la risposta e' no: la
    // routine vive di quell'avviso ("Esci alle 8:12"), il viaggio ha la sua
    // scheda dentro l'app e perde solo l'avviso a schermo spento.
    var notifMotivo by rememberSaveable { mutableStateOf(NotifMotivo.ROUTINE) }

    // L'interruttore dell'app puo' essere acceso e il solo avviso di
    // discesa spento. Anche al ritorno conta il canale di quel viaggio.
    fun notificheSpente(motivo: NotifMotivo, perSempre: Boolean) {
        avvisa(
            id = "notifiche-spente",
            titolo = "Le notifiche sono spente",
            messaggio = when (motivo) {
                // La frase di cosa si perde e' quella del pannello della routine:
                // stanno in `RoutineText` perche' non dicano due cose diverse.
                NotifMotivo.ROUTINE ->
                    "La routine è salvata. " +
                        dev.antigravity.fluidtransit.data.routines.RoutineText.ALERTS_OFF

                NotifMotivo.VIAGGIO ->
                    "Il viaggio lo segui restando nell'app: fuori dall'app non ti " +
                        "avviso quando scendere."
            },
            impostazioni = motivo.impostazioni(context, perSempre),
            motivo = motivo,
        )
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (!notifMotivo.canPost(context)) {
            notificheSpente(
                notifMotivo,
                perSempre = !granted && negatoPerSempre(Manifest.permission.POST_NOTIFICATIONS),
            )
        }
    }

    fun chiediNotifiche(motivo: NotifMotivo) {
        if (motivo.canPost(context)) return
        notifMotivo = motivo
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            !FluidNotify.get(context).notificationsAllowed() &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            // Il permesso c'e' (o non esiste) e le notifiche sono spente lo
            // stesso: non c'e' una finestra da mostrare, c'e' l'interruttore.
            notificheSpente(motivo, perSempre = true)
        }
    }

    // Un posto solo per far partire la navigazione.
    //
    // Il permesso notifiche lo chiedeva solo il tasto "Avvia" del dettaglio
    // viaggio; "Sono su questo bus" e "avvia la navigazione" dell'assistente
    // partivano senza. Su un'installazione nuova, chi saliva sul bus e
    // bloccava il telefono non vedeva ne' la notifica del servizio ne'
    // "Scendi alla prossima" — proprio il caso in cui l'avviso serve di piu',
    // e nessuno gli diceva che non sarebbe arrivato. Tre siti di chiamata
    // che devono fare la stessa cosa divergono: per questo e' una funzione.
    fun avviaNavigazione(plan: dev.antigravity.fluidtransit.data.nav.NavPlan) {
        app.navigation.start(context, plan)
        chiediNotifiche(NotifMotivo.VIAGGIO)
    }

    // L'indice di ricerca si costruisce una volta per bundle, fuori dal main.
    // Aspetta i gruppi di banchine: senza, uscirebbero le righe doppie che
    // l'indice esiste per evitare.
    val stopGroups by app.stopGroups.collectAsStateWithLifecycle()

    // L'indice lo costruisce l'Application: qui si guarda e basta. Prima lo
    // costruiva questa schermata e lo prestava all'assistente, che quindi
    // senza mappa aperta cercava dentro il niente.
    val searchIndex by app.searchIndex.collectAsStateWithLifecycle()
    val searchIndexFailed by app.searchIndexFailed.collectAsStateWithLifecycle()

    // La geometria delle tratte, decodificata pigramente: e' quella che fa
    // correre i bus sulla strada invece di attraversare gli isolati.
    val pathCache = remember(ready?.buildId) {
        ready?.reader?.let { PathCache(it, app.applicationScope) }
    }
    LaunchedEffect(pathCache) { controller.setPathCache(pathCache) }

    // Quello che l'assistente non puo' sapere da solo: dove sei e dove stai
    // guardando. Il resto adesso se lo prende da se'.
    LaunchedEffect(Unit) {
        app.assistantBridge.location = { controller.lastLocation() }
        app.assistantBridge.camera = { controller.cameraCenter() }
    }

    fun exitRouteMode() {
        controller.exitRouteMode()
        controller.setSelectedBus(null)
        controller.clearPlaceMarker()
        controller.clearJourney()
        panel = null
    }

    /**
     * Il guardiano del bundle.
     *
     * Un pannello porta a volte degli indici, e gli indici valgono solo nel
     * bundle che li ha prodotti: dopo lo scambio notturno puntano a un'altra
     * linea. Era scritto per l'app sfrattata dalla memoria e ripresa dopo la
     * notte, e buttava ogni pannello — ma gira anche con l'app in uso, quando
     * il nuovo bundle arriva 5-15 s dopo che si e' aperta una fermata: il
     * pannello spariva senza ragione, e con una linea o un bus aperti la mappa
     * restava ridotta a quello, con la tab bar tornata e nessuna uscita
     * visibile. Adesso ogni pannello ha il suo destino (`panelAfterSwap`), e
     * quando se ne butta uno si rimette a posto anche la mappa.
     */
    LaunchedEffect(ready?.buildId) {
        val id = ready?.buildId ?: return@LaunchedEffect
        val reader = ready?.reader
        if (panelBuild != 0L && panelBuild != id && reader != null) {
            val fate = panelAfterSwap(
                panel,
                findTrip = { runCatching { reader.findTripByIdHash(it) }.getOrDefault(-1) },
                findRoute = { runCatching { reader.findRouteByIdHash(it) }.getOrDefault(-1) },
            )
            when (fate) {
                PanelFate.Keep -> Unit
                PanelFate.Drop -> exitRouteMode()
                is PanelFate.Replace -> {
                    // L'evidenza di un viaggio scelto apparteneva al bundle
                    // vecchio: l'elenco lo riaccende quando ne viene scelto un
                    // altro.
                    if (panel is Panel.JourneyDetail) controller.clearJourney()
                    panel = fate.panel
                }
            }
        }
        panelBuild = id
    }

    // Il colore d'accento per il segnaposto: lo stesso ametista del tema.
    val accentArgb = MaterialTheme.colorScheme.primary.let {
        android.graphics.Color.argb(255, (it.red * 255).toInt(), (it.green * 255).toInt(), (it.blue * 255).toInt())
    }

    // Il pannello del luogo: dalla ricerca, da un posto salvato o dal
    // tieni-premuto sulla mappa. Marker + volo + pannello, come deciso.
    fun showPlace(ref: PlaceRef, fly: Boolean = true, save: Boolean = false) {
        controller.exitRouteMode()
        controller.setSelectedBus(null)
        controller.clearJourney()
        follow = FollowMode.FREE
        controller.showPlaceMarker(ref.lat, ref.lon, accentArgb)
        if (fly) controller.flyTo(ref.lat, ref.lon, maxOf(15.2, cameraZoom))
        panel = Panel.Place(ref, save)
    }

    // "Salva un punto sulla mappa": il segno sta fermo e la mappa si muove.
    // Da lontano si parte da dove sei, se si sa: dalla Toscana intera un
    // punto non lo indica nessuno.
    var pickAnchor by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    fun startPickPoint() {
        searchOpen = false
        query = ""
        exitRouteMode()
        follow = FollowMode.FREE
        attendiPosizione = false
        pickAnchor = null
        // Lo stato sa solo l'ultima sosta: appena aperta, la mappa e' gia' sulla
        // camera di ieri e lui dice ancora "tutta la Toscana".
        cameraZoom = controller.cameraZoom() ?: mapPrefs.camera?.getOrNull(2) ?: cameraZoom
        if (cameraZoom < PICK_MIN_ZOOM) {
            controller.lastLocation()?.let { (lat, lon) -> controller.flyTo(lat, lon, 16.5) }
        }
        panel = Panel.PickPoint
    }
    fun savePickedPoint() {
        // In volo, o pizzicata fuori un attimo fa: si ferma dov'e' e si guarda lo
        // zoom vero, non quello dell'ultima sosta.
        controller.stopCamera()
        controller.cameraZoom()?.let { cameraZoom = it }
        if (cameraZoom < PICK_MIN_ZOOM) return
        val (lat, lon) = pickAnchor?.let { (x, y) -> controller.pointAt(x, y) } ?: return
        showPlace(PlaceRef("Punto sulla mappa", "", lat, lon), fly = false, save = true)
    }

    // Mentre si sceglie un punto i tocchi non aprono niente: la mappa si
    // trascina, e un dito che parte da una fermata portava via la scelta.
    controller.onStopTap = { tap ->
        if (panel != Panel.PickPoint) {
            // Aprire una fermata chiude la modalita' linea: il pannello torna scheda fermata.
            controller.exitRouteMode()
            controller.setSelectedBus(null)
            panel = Panel.Stop(tap)
        }
    }
    controller.onEmptyTap = {
        // Il tocco a vuoto e' una delle tre uscite decise.
        if (panel != Panel.PickPoint) exitRouteMode()
    }
    controller.onMapLongPress = { lat, lon ->
        // Tieni premuto = un posto senza nome OSM, pronto da salvare.
        searchOpen = false
        showPlace(
            PlaceRef("Punto sulla mappa", "", lat, lon),
            fly = false,
            save = panel == Panel.PickPoint,
        )
    }
    controller.onGesture = {
        // In navigazione spanare la mappa non e' un incidente: e' il modo in
        // cui si guarda avanti sul percorso. Prima il tracking riprendeva
        // subito il sopravvento e non c'era nessun tasto per uscirne, quindi
        // l'unico modo di guardare dove si stava andando era terminare il
        // viaggio.
        // Scegliere un punto non e' guardare avanti sul percorso: finito, si torna a seguire.
        if (navActive && panel != Panel.PickPoint) navManuale = true
        if (follow != FollowMode.FREE) follow = FollowMode.FREE
        // Chi prende in mano la mappa non sta piu' aspettando la posizione:
        // accenderla dopo non deve strapparla da dove l'ha portata.
        attendiPosizione = false
    }

    // Accende una linea sulla mappa: la tratta e le SUE fermate, il resto
    // della rete si toglie di mezzo. Restituisce il riquadro che la contiene
    // (minLat, minLon, maxLat, maxLon), o null se il bundle non le conosce
    // nessuna fermata — e allora non si accende niente: una rete spenta per
    // evidenziare il vuoto e' peggio di una rete accesa.
    //
    // Sta a se' perche' la chiamano in due: chi apre una linea o un bus, e chi
    // RITROVA un pannello. Il pannello sopravvive a una ricreazione
    // dell'Activity e a un giro in Avvisi o in Oggi, il controller no, e
    // accendere la linea la faceva solo chi apriva il pannello: tornando
    // c'era la scheda della linea 23 sopra la rete intera.
    //
    // La lettura del bundle e' fuori dal main, e in un runCatching perche' il
    // reader puo' chiudersi sotto: lo scambio notturno succede a app aperta.
    suspend fun highlightRoute(routeIndex: Int): DoubleArray? {
        val reader = ready?.reader ?: return null
        val letto = withContext(Dispatchers.Default) {
            runCatching {
                var minLat = 90.0
                var maxLat = -90.0
                var minLon = 180.0
                var maxLon = -180.0
                val hashes = LinkedHashSet<String>()
                for (p in reader.patternsOfRoute(routeIndex)) {
                    val n = reader.patternStopCount(p)
                    for (i in 0 until n) {
                        val s = reader.patternStop(p, i)
                        hashes.add(java.lang.Long.toHexString(reader.stopIdHash(s)))
                        val lat = reader.stopLat(s)
                        val lon = reader.stopLon(s)
                        if (lat < minLat) minLat = lat
                        if (lat > maxLat) maxLat = lat
                        if (lon < minLon) minLon = lon
                        if (lon > maxLon) maxLon = lon
                    }
                }
                if (minLat > maxLat) {
                    null
                } else {
                    Triple(
                        java.lang.Long.toHexString(reader.routeIdHash(routeIndex)),
                        hashes.toTypedArray(),
                        doubleArrayOf(minLat, minLon, maxLat, maxLon),
                    )
                }
            }.getOrNull()
        } ?: return null
        controller.enterRouteMode(letto.first, letto.second)
        return letto.third
    }

    // Il tap sulla pillola di una linea: la mappa si pulisce (resta la
    // tratta accesa e le SUE fermate), la camera inquadra tutto, e il
    // pannello si trasforma nello stato mini della scheda linea.
    // La stessa meccanica risponde al tap su un bus vivo.
    fun showRoute(routeIndex: Int) {
        if (ready?.reader == null) return
        follow = FollowMode.FREE
        routeDirection = 0
        panel = Panel.RouteMini(routeIndex)
        scope.launch {
            val riquadro = highlightRoute(routeIndex) ?: return@launch
            controller.flyToBounds(riquadro[0], riquadro[1], riquadro[2], riquadro[3])
        }
    }

    // --- la navigazione a bordo (Fase 7) -----------------------------------
    val navState by app.navigation.state.collectAsStateWithLifecycle()
    LaunchedEffect(navState) { navActive = navState != null }
    // La card del viaggio aperta o ridotta. Sta qui e non nella card, che
    // esce di scena quando si apre un pannello; e si riapre a ogni viaggio
    // nuovo, perche' chi ha appena premuto Parti vuole vedere cosa fare.
    var navEsteso by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(navState == null) { if (navState == null) navEsteso = true }
    // La mano dell'utente batte l'inseguimento finche' non tocca il tasto
    // per tornare a seguire. Si riarma a ogni cambio di fase: dopo essere
    // saliti sul bus, il punto di vista che serve e' un altro.
    LaunchedEffect(navState?.phase, navState != null) { navManuale = false }
    // A viaggio finito le inquadrature della navigazione si spengono tutte e
    // due. Si spegneva solo la bussola: finendo il viaggio a piedi restava
    // la camera della camminata — piatta, girata, a zoom 16 — senza piu' una
    // card che spiegasse perche'.
    LaunchedEffect(navState == null) {
        if (navState == null && (follow == FollowMode.COMPASS || follow == FollowMode.NAV_CAMMINO)) {
            follow = FollowMode.FOLLOW
        }
    }

    // --- il tempo reale ---------------------------------------------------
    val rt = app.realtime
    val rtVehicles by rt.vehicles.collectAsStateWithLifecycle()
    val rtDelays by rt.delays.collectAsStateWithLifecycle()
    val rtStatus by rt.status.collectAsStateWithLifecycle()
    val online by app.online.collectAsStateWithLifecycle()

    // Quando (orologio del telefono) e' stato risolto lo snapshot qui sotto.
    //
    // L'eta' del rilevamento dentro `BusMeta` e' quella ALL'ARRIVO, e poi
    // resta li': se il feed della Regione si ferma o la copertura cade, il
    // proxy risponde 304, lo snapshot non cambia e la scheda della corsa
    // continuava a scrivere "aggiornata 40 s fa" per venti minuti, mentre la
    // mappa i bus li aveva gia' tolti dopo tre. Con questo istante l'eta'
    // mostrata cresce col tempo. Telefono contro telefono: lo scarto degli
    // orologi si annulla.
    var resolvedAtSec by remember { mutableStateOf(0L) }

    // Lo snapshot risolto contro il bundle: hash → indici → colori. Fuori
    // dal main, a ogni poll.
    val resolved by produceState<ResolvedRt?>(
        initialValue = null,
        rtVehicles, rtDelays, ready?.buildId,
    ) {
        val reader = ready?.reader
        val v = rtVehicles
        if (reader == null || v == null) {
            value = null
            return@produceState
        }
        val nuovo = withContext(Dispatchers.Default) { resolveRt(reader, v, rtDelays) }
        // Prima l'istante, poi il valore: chi legge il secondo trova il primo
        // gia' aggiornato.
        resolvedAtSec = Instant.now().epochSecond
        value = nuovo
        nuovo.resolvedPercent?.let { rt.resolvedPercent.value = it }
    }

    // Il tocco su un bus: modalita' linea + scheda corsa, come deciso. La
    // tratta si accende, la mappa si pulisce, il bus resta evidenziato.
    fun showTrip(ref: TripRef, focus: Pair<Double, Double>?) {
        if (ready?.reader == null) return
        follow = FollowMode.FREE
        panel = Panel.TripMini(ref)
        if (ref.routeIndex >= 0) {
            scope.launch {
                highlightRoute(ref.routeIndex)
                focus?.let { (la, lo) -> controller.flyTo(la, lo, maxOf(14.0, cameraZoom)) }
            }
        } else {
            // Linea sconosciuta al bundle: niente da accendere, ma la
            // posizione live e la scheda minima ci sono lo stesso.
            controller.exitRouteMode()
            focus?.let { (la, lo) -> controller.flyTo(la, lo, maxOf(14.0, cameraZoom)) }
        }
    }

    controller.onBusTap = bus@{ tap ->
        if (panel == Panel.PickPoint) return@bus
        val meta = resolved?.busMetaByKey?.get(tap.vehKey)
        val ref = if (meta != null) {
            TripRef(meta.vehKey, meta.tripHash, meta.routeHash, meta.tripIndex, meta.routeIndex)
        } else {
            TripRef(
                vehKey = tap.vehKey,
                tripHash = tap.tripHashHex.toULongOrNull(16)?.toLong() ?: 0L,
                routeHash = tap.routeHashHex.toULongOrNull(16)?.toLong() ?: 0L,
                tripIndex = -1,
                routeIndex = -1,
            )
        }
        // Niente volo: il bus e' gia' sotto il dito.
        showTrip(ref, focus = null)
    }

    // La mappa ritrova quello che il pannello ritrovato le chiede.
    //
    // `panel` e' salvabile, `controller` no: cambiando il tema di sistema al
    // tramonto, ruotando il telefono, o passando da Avvisi e da Oggi, il
    // pannello della linea 23 tornava al suo posto e la mappa era la rete
    // intera — tratta spenta, fermate assenti, tutti i bus, quello seguito
    // non ingrandito, e un luogo cercato senza il suo segnaposto. Le tre
    // cose le accendevano solo showRoute, showTrip e showPlace, cioe' chi
    // APRE un pannello; qui si riaccendono per chi lo ritrova.
    //
    // Le chiavi sono quello che il pannello implica sulla mappa, non il
    // pannello: passare da mini a esteso non deve rifare niente. Nel flusso
    // normale l'effetto riparte dopo showRoute e showTrip e ripete quello che
    // hanno appena fatto, ed e' innocuo: la mappa e' gia' li'.
    //
    // Solo in positivo: quando il pannello non chiede niente non si spegne
    // niente. Chi cambia pannello — una fermata, un tocco a vuoto — spegne da
    // se', e un effetto che spegnesse a sua volta litigherebbe con loro.
    val suMappa = PanelOnMap.of(panel)
    LaunchedEffect(
        controller, ready?.buildId, suMappa.routeIndex, suMappa.vehKey,
        suMappa.place?.lat, suMappa.place?.lon,
    ) {
        val pronto = ready ?: return@LaunchedEffect
        // Un pannello di un altro bundle non si accende: i suoi indici
        // puntano a un'altra linea.
        if (panelBuild != pronto.buildId) return@LaunchedEffect
        // Il pannello si rilegge ADESSO e non dalle chiavi con cui l'effetto
        // e' partito: il guardiano del bundle, qui sopra, gira prima di
        // questo nella stessa passata e puo' averlo appena buttato via.
        val ora = PanelOnMap.of(panel)
        if (ora.routeIndex >= 0) highlightRoute(ora.routeIndex)
        ora.place?.let { controller.showPlaceMarker(it.lat, it.lon, accentArgb) }
    }

    // I dati della scheda linea, calcolati quando serve.
    val currentRouteIndex = when (val p = panel) {
        is Panel.RouteMini -> p.routeIndex
        is Panel.RouteFull -> p.routeIndex
        else -> null
    }
    // Quale linea non si e' riusciti a calcolare, e il tasto per riprovare.
    // Distinguono "sto leggendo" da "non e' riuscito": prima erano lo stesso
    // null, e il pannello restava sullo spinner per sempre.
    var routeFailedFor by remember { mutableStateOf<Int?>(null) }
    var routeRetry by remember { mutableStateOf(0) }
    // Il battito della scheda linea: l'orologio comune, a grana di mezzo
    // minuto. La scheda porta cose che dipendono dall'ora — "Stanotte: ultima
    // corsa alle 00:40", le fermate gia' servite, l'eta' di un ritardo — e si
    // ricostruiva solo quando cambiavano i ritardi: con l'origine ferma o
    // senza rete, alle 00:55 diceva ancora "ultima corsa alle 00:40". Il
    // battito da dieci secondi rifarebbe la scansione delle corse ogni dieci
    // secondi; mezzo minuto basta, e solo mentre la scheda e' aperta.
    val battitoLinea by remember(currentRouteIndex != null) {
        if (currentRouteIndex == null) {
            kotlinx.coroutines.flow.flowOf(0L)
        } else {
            dev.antigravity.fluidtransit.data.time.UiClock.ticks()
                .map { it / 30 }
                .distinctUntilChanged()
        }
    }.collectAsStateWithLifecycle(initialValue = 0L)
    val routeInfo by produceState<RouteInfo?>(
        initialValue = null,
        currentRouteIndex, ready?.buildId,
        // Anche i ritardi: gli orari accanto alle fermate devono restare veri.
        rtDelays?.generatedAt,
        routeRetry,
        battitoLinea,
    ) {
        val reader = ready?.reader
        val idx = currentRouteIndex
        if (reader == null || idx == null) {
            value = null
            return@produceState
        }
        // Il reader puo' chiudersi sotto: lo scambio notturno del bundle
        // succede mentre l'app e' aperta, e questo calcolo gira fuori dal
        // thread della UI. Un'eccezione qui dentro portava giu' l'app; adesso
        // resta lo scheletro, e la chiave del produceState (il buildId) fa
        // ripartire il calcolo col bundle nuovo.
        val built = withContext(Dispatchers.Default) {
            runCatching {
                RouteInfo.build(reader, idx, Instant.now(), app.departureBoards.live(reader))
            }.getOrNull()
        }
        // Un ricalcolo fallito non butta la scheda che c'era: e' la stessa
        // linea con i minuti di prima, meglio di un errore. L'errore si dice
        // solo quando non c'e' niente da mostrare.
        if (built != null) {
            routeFailedFor = null
            value = built
        } else if (value?.routeIndex != idx) {
            routeFailedFor = idx
            value = null
        }
    }

    // Gli avvisi delle linee che passano dalla fermata aperta.
    //
    // Il feed della Regione non nomina mai le fermate negli avvisi —
    // contati sul feed vero: 746 riferimenti, tutti a linee, zero a
    // fermate — quindi "questa fermata e' spostata" non si puo' sapere. Le
    // linee si', ed e' quello che serve a chi sta li' ad aspettare.
    val currentStopHash = (panel as? Panel.Stop)?.tap?.idHashHex

    // Gli avvisi delle quattro schede (fermata, linea, corsa, viaggio) si
    // scaricano da un giro solo, che continua finche' una di loro e' aperta.
    //
    // Prima ognuna li scaricava UNA volta all'apertura: chi aspettava il bus
    // alla fermata dalle 07:00 non vedeva lo sciopero annunciato alle 07:20, e
    // un download fallito in galleria lasciava "Avvisi non arrivati" anche a
    // rete tornata. Le schede sono mutuamente esclusive, quindi un giro solo
    // basta; le righe si ricavano da qui a ogni battito.
    val avvisiFeed by rememberSheetAlertsFeed(
        app,
        active = panel is Panel.Stop || panel is Panel.RouteMini || panel is Panel.RouteFull ||
            panel is Panel.TripMini || panel is Panel.TripFull || panel is Panel.JourneyDetail,
    )
    val avvisiDiFermata by produceState(
        initialValue = SheetAlerts.View.EMPTY,
        currentStopHash, ready?.buildId, avvisiFeed,
    ) {
        val reader = ready?.reader
        val hex = currentStopHash
        if (reader == null || hex == null) {
            value = SheetAlerts.View.EMPTY
            return@produceState
        }
        val stop = hex.toULongOrNull(16)?.toLong()?.let { reader.findStopByIdHash(it) } ?: -1
        if (stop < 0) {
            value = SheetAlerts.View.EMPTY
            return@produceState
        }
        val linee = HashMap<Long, String>()
        for (pattern in reader.patternsAtStop(stop)) {
            val route = reader.patternRoute(pattern)
            if (route >= 0) {
                linee[reader.routeIdHash(route)] = reader.routeShortName(route)
                    .ifEmpty { reader.routeLongName(route) }
            }
        }
        // Null = non scaricati, e si dice: una lista vuota sarebbe "nessun
        // avviso", un'affermazione sulla rete mentre il guasto e' nostro. Il
        // primo giro non e' ancora finito: si tiene quello che c'e'.
        val feed = avvisiFeed ?: return@produceState
        // In corso E annunciati, non solo quelli gia' cominciati.
        //
        // Il filtro teneva solo cio' che era partito: alle 07:40 uno sciopero
        // delle 08:30 non compariva sulla fermata, mentre Oggi e la schermata
        // degli Avvisi lo dicevano — "oggi alle 08:30". Chi aspetta un bus ha
        // bisogno dello sciopero PRIMA, non dopo. L'ordine (i "in corso" per
        // primi, poi gli annunciati) e il perche' stanno in `SheetAlerts`.
        //
        // Col battito comune: "oggi alle 08:30" smette di essere annunciato e
        // diventa un avviso in corso quando e' ora, non alla prossima
        // ricomposizione che capita. Si scarica una volta e si rifiltra a ogni
        // battito, che costa una scansione di una lista corta.
        dev.antigravity.fluidtransit.data.time.UiClock.ticks().collect { adesso ->
            value = SheetAlerts.view(
                feed, linee, adesso, withLineNames = true, maxBodyChars = 80,
            )
        }
    }

    // Gli avvisi della corsa aperta: sono quelli della sua linea.
    //
    // Chi ha in mano la scheda di un bus vivo o ci e' sopra o lo aspetta, e
    // in tutt'e due i casi una deviazione in corso e' la cosa che cambia i
    // suoi piani. La scheda gliela nascondeva.
    val currentTripRoute = (panel as? Panel.TripMini)?.ref?.routeHash
        ?: (panel as? Panel.TripFull)?.ref?.routeHash
    val avvisiDiCorsa by produceState(
        initialValue = SheetAlerts.View.EMPTY,
        currentTripRoute, avvisiFeed,
    ) {
        val hash = currentTripRoute
        if (hash == null || hash == 0L) {
            value = SheetAlerts.View.EMPTY
            return@produceState
        }
        // Null = non scaricati, e si dice: vedi la fermata.
        val feed = avvisiFeed ?: return@produceState
        // In corso e annunciati, come sulla fermata: vedi `SheetAlerts`.
        dev.antigravity.fluidtransit.data.time.UiClock.ticks().collect { adesso ->
            value = SheetAlerts.view(
                feed, mapOf(hash to ""), adesso, withLineNames = false, maxBodyChars = 90,
            )
        }
    }

    // Gli avvisi di servizio della linea aperta.
    //
    // L'app li aveva e non li diceva dove servono: aprendo la 12 mentre e'
    // deviata, il pannello raccontava orari e fermate come se niente fosse.
    // Un avviso di servizio e' l'unica cosa che puo' rendere sbagliato tutto
    // il resto di quel pannello, e saperlo dopo non serve.
    //
    // Si chiedono solo quando una scheda linea e' davvero aperta, e il
    // recupero ha cinque minuti di cache: aprirne una seconda non ricarica
    // niente.
    val avvisiDiLinea by produceState(
        initialValue = SheetAlerts.View.EMPTY,
        currentRouteIndex, ready?.buildId, avvisiFeed,
    ) {
        val reader = ready?.reader
        val idx = currentRouteIndex
        if (reader == null || idx == null) {
            value = SheetAlerts.View.EMPTY
            return@produceState
        }
        val hash = runCatching { reader.routeIdHash(idx) }.getOrNull()
        // Null = non scaricati, e si dice: vedi la fermata.
        val feed = avvisiFeed ?: return@produceState
        // In corso e annunciati, come sulla fermata: vedi `SheetAlerts`. Se
        // l'hash non si legge non c'e' nessuna linea da cui cominciare, e la
        // lista resta vuota come prima.
        val linee: Map<Long, String> = if (hash != null) mapOf(hash to "") else emptyMap()
        dev.antigravity.fluidtransit.data.time.UiClock.ticks().collect { adesso ->
            value = SheetAlerts.view(
                feed, linee, adesso, withLineNames = false, maxBodyChars = 90,
            )
        }
    }

    // I dati della scheda corsa: si ricalcolano anche quando arriva un
    // ritardo nuovo, cosi' i minuti delle fermate restano veri.
    val currentTripRef = when (val p = panel) {
        is Panel.TripMini -> p.ref
        is Panel.TripFull -> p.ref
        else -> null
    }
    val selectedBus = currentTripRef?.let { resolved?.vehicleFor(it, ready?.buildId)?.vehKey }
    LaunchedEffect(controller, currentTripRef, selectedBus) {
        if (currentTripRef != null) controller.setSelectedBus(selectedBus)
    }
    // Il battito della scheda corsa: senza, le "prossime fermate" restavano
    // quelle del momento in cui si era aperta.
    var tripTick by remember { mutableStateOf(0) }
    LaunchedEffect(currentTripRef) {
        while (currentTripRef != null) {
            kotlinx.coroutines.delay(15_000)
            tripTick++
        }
    }
    var tripFailedFor by remember { mutableStateOf<TripRef?>(null) }
    var tripRetry by remember { mutableStateOf(0) }
    val tripInfo by produceState<TripInfo?>(
        initialValue = null,
        currentTripRef, rtDelays, ready?.buildId, tripTick, tripRetry,
    ) {
        val reader = ready?.reader
        val ref = currentTripRef
        if (reader == null || ref == null) {
            value = null
            return@produceState
        }
        // Il ritardo dell'intestazione vale finche' e' buono, non per sempre.
        //
        // Senza rete o con l'origine ferma il pacchetto dei ritardi resta
        // quello di prima, e l'intestazione continuava a dire "+3 min di
        // ritardo" con il pallino acceso un'ora dopo — mentre le righe della
        // stessa fermata, che invecchiano da sole, erano tornate a "orario da
        // tabella". Oltre i tre quarti d'ora un numero non entra piu' in
        // nessun calcolo (delaysFresh), e il battito di questa scheda
        // (`tripTick`) lo rivaluta ogni quindici secondi.
        val d = rtDelays?.byTripHash?.get(ref.tripHash)
            ?.takeIf { app.realtime.delaysFresh() }
        // Come la scheda linea: il bundle puo' cambiare mentre si calcola.
        val built = withContext(Dispatchers.Default) {
            runCatching {
                TripInfo.build(
                    reader = reader,
                    ref = ref,
                    now = Instant.now(),
                    freshUpdate = d,
                    live = app.departureBoards.live(reader),
                )
            }.getOrNull()
        }
        if (built != null) {
            tripFailedFor = null
            value = built
        } else if (value?.ref !== ref) {
            tripFailedFor = ref
            value = null
        }
    }

    // --- itinerari: origine, orario, calcolo -------------------------------
    val placesState by app.placesManager.state.collectAsStateWithLifecycle()
    val placesStoreVersion by app.savedPlaces.version.collectAsStateWithLifecycle()
    val sharedAccountPlaces by app.sharedPlaces.places.collectAsStateWithLifecycle()
    var assistantSavedTick by remember { mutableStateOf(0) }
    val savedVersion = placesStoreVersion + assistantSavedTick
    val mergedSavedPlaces = remember(savedVersion, sharedAccountPlaces) {
        mergePlacesWithShared(app.savedPlaces.load(), sharedAccountPlaces)
    }
    val savedSuggestions = remember(mergedSavedPlaces) {
        mergedSavedPlaces.map {
            Suggestion(
                kind = "saved",
                key = it.id.toString(),
                title = it.label,
                subtitle = if (it.fromAccount) "Da Account Pampa" else "Il tuo posto",
                colorRgb = 0,
                lat = it.lat,
                lon = it.lon,
            )
        }
    }

    // I posti salvati sulla mappa, con l'icona che dice cosa sono. Fino alla
    // Fase 8 si salvavano e sparivano: restavano nella lista dei Preferiti,
    // ma sulla mappa non c'era proprio niente.
    LaunchedEffect(mergedSavedPlaces, accentArgb) {
        controller.setSavedPlaces(
            mergedSavedPlaces.map { SavedRender(it.id, it.label, it.lat, it.lon) },
            accentArgb and 0xFFFFFF,
        )
    }

    // Da dove parte il viaggio, in coordinate. Salvabile come il pannello:
    // senza, un pannello dei viaggi ripristinato non aveva piu' una partenza
    // e restava a "Cerco i prossimi viaggi..." per sempre.
    var journeyOrigin by rememberSaveable(stateSaver = LatLonSaver) {
        mutableStateOf<Pair<Double, Double>?>(null)
    }

    /**
     * Da dove parte il viaggio, detto a parole.
     *
     * Erano due soli casi, un booleano: la tua posizione oppure il centro
     * della mappa. Ma una partenza scelta — dal pianificatore, dall'assistente,
     * dalla notifica di una routine — non e' ne' l'una ne' l'altro, e finiva
     * etichettata "Dal centro della mappa (GPS spento)" mentre il calcolo
     * partiva, correttamente, dal punto scelto. Il numero era giusto e la
     * frase era falsa, che e' il modo peggiore di sbagliare.
     */
    var journeyFrom by rememberSaveable {
        mutableStateOf(dev.antigravity.fluidtransit.routing.OriginText.HERE)
    }
    var journeyTimeMode by rememberSaveable { mutableStateOf("now") } // now | depart | arrive
    var journeyTimeEpoch by rememberSaveable { mutableStateOf(0L) }
    var showTimeDialog by remember { mutableStateOf(false) }

    // Il pianificatore Da/A. `originRef` nullo vuol dire "da dove sei":
    // resta il caso normale, ma smette di essere l'unico possibile.
    var plannerOpen by rememberSaveable { mutableStateOf(false) }
    var originRef by rememberSaveable(stateSaver = PlaceRefSaver) {
        mutableStateOf<PlaceRef?>(null)
    }
    var destRef by rememberSaveable(stateSaver = PlaceRefSaver) {
        mutableStateOf<PlaceRef?>(null)
    }

    /** Quale delle due righe sta compilando la ricerca: "from", "to", o niente. */
    var plannerField by rememberSaveable { mutableStateOf<String?>(null) }

    // "Perche' questo numero": la riga toccata e il rettangolo da cui il
    // pop-up nasce. Non e' salvabile di proposito — e' una risposta a un
    // tocco, non uno stato in cui si resta.
    var whyRow by remember {
        mutableStateOf<dev.antigravity.fluidtransit.routing.NextDeparture?>(null)
    }
    var whyOrigin by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var whyAt by remember { mutableStateOf(0L) }

    /** Calcola, quando c'e' abbastanza per calcolare. */
    fun runPlanner() {
        val to = destRef ?: return
        val from = originRef
        if (from != null) {
            journeyFrom = "Da ${from.name}"
            journeyOrigin = from.lat to from.lon
        } else {
            // Dalla posizione GPS se c'e', dal centro mappa se no — e la
            // differenza si dichiara nel pannello, non si nasconde.
            val loc = controller.lastLocation()
            // Le ragioni per cui manca sono tre (permesso, Posizione di
            // Android, primo rilevamento) e si rimediano in tre modi: "GPS
            // spento" era falso per chi non aveva mai dato il permesso.
            journeyFrom = if (loc != null) {
                dev.antigravity.fluidtransit.routing.OriginText.HERE
            } else {
                dev.antigravity.fluidtransit.routing.OriginText.fromMapCenter(
                    locationGranted, serviceOn,
                )
            }
            journeyOrigin = loc ?: controller.cameraCenter()
        }
        panel = Panel.Journeys(to)
    }

    /** Il viaggio parte dal centro della mappa perche' non c'e' una posizione. */
    val partenzaDalCentro = originRef == null &&
        journeyFrom != dev.antigravity.fluidtransit.routing.OriginText.HERE

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            // MapLibre puo' ripartire con l'ultimo rilevamento di prima della
            // pausa. Aspettiamo quello nuovo come al primo avvio, una volta
            // per rientro e solo sull'elenco che era gia' aperto.
            val resumedAtNanos = android.os.SystemClock.elapsedRealtimeNanos()
            val aperto = panel as? Panel.Journeys ?: return@repeatOnLifecycle
            if (originRef != null || journeyFrom != dev.antigravity.fluidtransit.routing.OriginText.HERE) {
                return@repeatOnLifecycle
            }
            repeat(30) {
                if (panel !== aperto || !locationGranted || !serviceOn) return@repeatOnLifecycle
                val loc = controller.lastLocation(afterElapsedNanos = resumedAtNanos)
                if (movedSincePlanning(panel, originRef, journeyFrom, journeyOrigin, loc)) {
                    journeyOrigin = loc
                    return@repeatOnLifecycle
                }
                kotlinx.coroutines.delay(1_000)
            }
        }
    }

    // Il primo viaggio di chi non ha ancora dato la posizione parte dal
    // centro della mappa, e quando la posizione arriva — il permesso dato dal
    // tasto "Usa la mia posizione", o la Posizione di Android accesa — il
    // viaggio si ricalcola da li'. Senza, l'elenco restava quello calcolato
    // dalla campagna fra Siena e Colle, con l'etichetta che non diceva piu' il
    // vero. Si aspetta il primo rilevamento fino a mezzo minuto.
    LaunchedEffect(panel is Panel.Journeys, partenzaDalCentro, locationGranted, serviceOn) {
        if (panel !is Panel.Journeys || !partenzaDalCentro) return@LaunchedEffect
        if (!locationGranted || !serviceOn) return@LaunchedEffect
        repeat(30) {
            if (controller.lastLocation() != null) {
                runPlanner()
                return@LaunchedEffect
            }
            kotlinx.coroutines.delay(1_000)
        }
    }

    /** "Portami qui" da un luogo: destinazione quella, partenza da dove sei. */
    fun goToPlace(ref: PlaceRef) {
        originRef = null
        destRef = ref
        journeyTimeMode = "now"
        plannerOpen = true
        runPlanner()
    }

    /**
     * Il pianificatore, aperto sulla domanda che si stava per fare.
     *
     * Apriva due righe vuote, e per cominciare a scrivere ne serviva una
     * terza di tocchi: barra, "calcola un percorso", riga "A". Ma chi apre il
     * pianificatore sa gia' dove vuole andare — e' il "da dove" che quasi
     * sempre e' scontato, perche' e' dove sei. Quindi si va dritti a scegliere
     * la destinazione, con la tastiera gia' su; la riga "Da" resta li' sotto
     * per quando non e' scontata.
     */
    fun openPlanner() {
        if (panel == Panel.PickPoint) panel = null
        query = ""
        plannerOpen = true
        plannerField = "to"
        searchOpen = true
    }

    fun resetPlanner() {
        plannerOpen = false
        plannerField = null
        destRef = null
        originRef = null
    }

    // Le richieste da fuori: da un'altra scheda (Preferiti, Oggi) o da fuori
    // dall'app (un widget, una notifica, un deep link). Si consumano appena
    // bundle e mappa ci sono — chi arriva da una notifica con l'app spenta
    // aspetta qui il caricamento degli orari, invece di trovare la mappa
    // generica e doversi cercare la fermata a mano.
    LaunchedEffect(intent, ready?.buildId) {
        val reader = ready?.reader
        val i = intent ?: return@LaunchedEffect
        // La carta legge il servizio e puo' riaprirsi anche senza orari.
        if (reader == null && i != MapIntent.Nav) return@LaunchedEffect
        when (i) {
            MapIntent.Home -> Unit
            MapIntent.Nav -> {
                // Il pop-up vive sopra i pannelli e puo' sopravvivere
                // alla fermata che lo ha aperto.
                whyRow = null
                showTimeDialog = false
                showWhatAriaSees = false
                ariaState.onPageInteraction()
                searchOpen = false
                query = ""
                resetPlanner()
                exitRouteMode()
                navEsteso = true
            }

            MapIntent.PickPoint -> {
                resetPlanner()
                startPickPoint()
            }

            is MapIntent.Stop -> {
                reader ?: return@LaunchedEffect
                controller.exitRouteMode()
                controller.setSelectedBus(null)
                val hash = i.idHashHex.toULongOrNull(16)?.toLong()
                val stop = hash?.let { reader.findStopByIdHash(it) } ?: -1
                if (stop >= 0) controller.flyTo(reader.stopLat(stop), reader.stopLon(stop), 16.2)
                // I deep link canonici F8.12 / Tool Card (`fluidtransit://stop/<hash>`)
                // non portano `?name=`: risolviamo sempre il nome reale dal bundle.
                val resolvedName = i.name.ifBlank { if (stop >= 0) reader.stopName(stop) else "" }
                panel = Panel.Stop(StopTap(i.idHashHex, resolvedName))
            }

            is MapIntent.Route -> {
                reader ?: return@LaunchedEffect
                val hash = i.idHashHex.toULongOrNull(16)?.toLong()
                val idx = hash?.let { reader.findRouteByIdHash(it) } ?: -1
                if (idx >= 0) showRoute(idx)
            }

            is MapIntent.Place -> {
                showPlace(
                    PlaceRef(
                        name = i.name,
                        context = "",
                        lat = i.lat,
                        lon = i.lon,
                        savedId = i.savedId,
                        isPersonal = i.isPersonal || i.savedId != null,
                    ),
                )
            }

            is MapIntent.Journey -> {
                originRef = if (i.fromLat != null && i.fromLon != null) {
                    // La routine tiene le coordinate della partenza ma non il
                    // suo nome: meglio dire cos'e' che inventarle un posto.
                    PlaceRef("partenza abituale", "", i.fromLat, i.fromLon)
                } else {
                    null
                }
                destRef = PlaceRef(i.toName, "", i.toLat, i.toLon)
                journeyTimeMode = i.timeMode
                if (i.timeMode != "now") journeyTimeEpoch = i.timeEpoch
                plannerOpen = true
                runPlanner()
            }
        }
        onIntentConsumed()
    }

    // Le azioni dell'assistente le esegue la mappa, perche' e' l'unica che
    // puo': il modulo dell'assistente non sa niente di pannelli e di camera.
    // Il corpo si rilegge a ogni composizione, il collector no.
    //
    // `LaunchedEffect(Unit)` non riparte mai — e deve restare cosi', o
    // riavviare il collector perderebbe le azioni in coda — ma per questo si
    // portava dietro per sempre lo stato della PRIMA composizione: il bundle
    // di allora, e le funzioni locali che lo usano. Dopo lo scambio notturno
    // quel reader e' chiuso, e le azioni dell'assistente ci lavoravano sopra.
    //
    // rememberUpdatedState tiene ferma la sottoscrizione e fresco il corpo.
    val handleAction by rememberUpdatedState<
        suspend (dev.antigravity.fluidtransit.ai.tools.AssistantAction) ->
        dev.antigravity.fluidtransit.ai.tools.ActionOutcome,
        > { action ->
        val reader = ready?.reader
        // Ogni ramo torna com'e' andata: prima il corpo era un `Unit` e l'assistente
        // diceva "fatto" appena l'azione era in coda, anche quando qui non partiva niente.
        when (action) {
            is dev.antigravity.fluidtransit.ai.tools.AssistantAction.ShowPlace -> {
                ariaState.onPageInteraction()
                val personal = action.point.context == "Da Account Pampa" || action.point.context == "Il tuo posto"
                showPlace(
                    PlaceRef(
                        name = action.point.name,
                        context = action.point.context,
                        lat = action.point.lat,
                        lon = action.point.lon,
                        isPersonal = personal,
                    ),
                )
                dev.antigravity.fluidtransit.ai.tools.ActionOutcome.DONE
            }

            is dev.antigravity.fluidtransit.ai.tools.AssistantAction.ShowStop -> {
                ariaState.onPageInteraction()
                panel = Panel.Stop(StopTap(action.idHashHex, action.name))
                val hash = action.idHashHex.toULongOrNull(16)?.toLong()
                val s = if (reader != null && hash != null) reader.findStopByIdHash(hash) else -1
                if (reader != null && s >= 0) {
                    controller.flyTo(reader.stopLat(s), reader.stopLon(s), 16.0)
                }
                dev.antigravity.fluidtransit.ai.tools.ActionOutcome.DONE
            }

            is dev.antigravity.fluidtransit.ai.tools.AssistantAction.ShowRoute -> {
                ariaState.onPageInteraction()
                showRoute(action.routeIndex)
                dev.antigravity.fluidtransit.ai.tools.ActionOutcome.DONE
            }

            is dev.antigravity.fluidtransit.ai.tools.AssistantAction.ShowJourneys -> {
                ariaState.onPageInteraction()
                originRef = action.from?.let {
                    PlaceRef(
                        name = it.name,
                        context = it.context,
                        lat = it.lat,
                        lon = it.lon,
                        isPersonal = it.context == "Da Account Pampa" || it.context == "Il tuo posto",
                    )
                }
                destRef = PlaceRef(
                    name = action.to.name,
                    context = action.to.context,
                    lat = action.to.lat,
                    lon = action.to.lon,
                    isPersonal = action.to.context == "Da Account Pampa" || action.to.context == "Il tuo posto",
                )
                journeyTimeMode = when {
                    action.arriveByEpoch != null -> "arrive"
                    action.departAtEpoch != null -> "depart"
                    else -> "now"
                }
                journeyTimeEpoch = action.arriveByEpoch ?: action.departAtEpoch ?: 0L
                plannerOpen = true
                runPlanner()
                dev.antigravity.fluidtransit.ai.tools.ActionOutcome.DONE
            }

            is dev.antigravity.fluidtransit.ai.tools.AssistantAction.StartNavigation -> {
                // Solo dove sei: il centro della mappa e' un posto che nessuno ha scelto, e con la
                // mappa portata su un'altra citta' la guida partiva da li' mentre l'assistente
                // diceva "navigazione avviata". Senza posizione il fallimento e' NO_ORIGIN.
                val origin = controller.lastLocation()
                when {
                    reader == null -> dev.antigravity.fluidtransit.ai.tools.ActionOutcome.NO_DATA
                    origin == null -> dev.antigravity.fluidtransit.ai.tools.ActionOutcome.NO_ORIGIN
                    else -> {
                        val js = app.assistantBridge.plan(
                            origin.first, origin.second,
                            action.to.lat, action.to.lon, null, null,
                        )
                        val j = js.firstOrNull()
                        if (j == null) {
                            // Di notte, o verso un posto che non si raggiunge coi mezzi: nessuna
                            // navigazione parte, e il "navigazione avviata" non si deve dire.
                            dev.antigravity.fluidtransit.ai.tools.ActionOutcome.NO_ITINERARY
                        } else {
                            ariaState.onPageInteraction()
                            val personal = action.to.context == "Da Account Pampa" || action.to.context == "Il tuo posto"
                            avviaNavigazione(buildNavPlan(reader, j, action.to.name, destIsPersonal = personal))
                            dev.antigravity.fluidtransit.ai.tools.ActionOutcome.DONE
                        }
                    }
                }
            }

            // Posti salvati, stelle, routine, fermare la navigazione, aggiornare i dati: non
            // hanno bisogno della mappa e le esegue il ponte da se', anche quando a chiedere e'
            // un assistente esterno e questa schermata non esiste. Qui non ci dovrebbero arrivare.
            else -> dev.antigravity.fluidtransit.ai.tools.ActionOutcome.UNAVAILABLE
        }
    }
    LaunchedEffect(Unit) {
        app.assistantBridge.requests.collect { request ->
            // Se chi chiamava ha gia' superato il timeout, non eseguire tardi l'azione
            // (per esempio avviare la navigazione dopo che il chiamante ha chiuso per timeout).
            if (request.cancelled.get()) {
                request.result.complete(dev.antigravity.fluidtransit.ai.tools.ActionOutcome.TIMEOUT)
                return@collect
            }
            // La risposta va sempre data, anche se l'azione si rompe o la mappa esce di scena a
            // meta': chi aspetta non deve restare appeso fino al timeout.
            val outcome = try {
                handleAction(request.action)
            } catch (e: kotlinx.coroutines.CancellationException) {
                request.result.complete(dev.antigravity.fluidtransit.ai.tools.ActionOutcome.NO_MAP)
                throw e
            } catch (e: Exception) {
                dev.antigravity.fluidtransit.ai.tools.ActionOutcome.FAILED
            }
            request.result.complete(outcome)
        }
    }
    // Quello che il ponte scrive da solo (routine, posti, stelle) arriva alla mappa come notizia.
    LaunchedEffect(Unit) {
        app.assistantBridge.routineCreated.collect {
            // Anche una routine creata a voce vive dell'avviso: la strada manuale chiedeva le
            // notifiche, questa no, e chi la dettava trovava la routine "attiva" in Oggi con la
            // notifica che non sarebbe mai arrivata.
            chiediNotifiche(NotifMotivo.ROUTINE)
        }
    }
    LaunchedEffect(Unit) {
        app.assistantBridge.dataChanged.collect { assistantSavedTick++ }
    }

    val journeysTarget = when (val p = panel) {
        is Panel.Journeys -> p.to
        is Panel.JourneyDetail -> p.to
        else -> null
    }
    var journeyWarning by remember { mutableStateOf<dev.antigravity.fluidtransit.routing.DepartureText.Empty?>(null) }
    // Il calcolo e' fallito, che e' diverso da "non c'e' niente".
    var journeysFailed by remember { mutableStateOf(false) }
    /** Il calcolo sta ancora andando: la lista che si vede e' parziale. */
    var journeysSearching by remember { mutableStateOf(false) }
    // "Parti ora" invecchia. Il calcolo aveva fra le chiavi tutto tranne
    // l'orologio, e a pannello aperto il primo viaggio restava in cima anche
    // dopo la sua partenza: si leggeva un bus gia' andato come il prossimo.
    // Si ricalcola quando il primo parte, e solo con l'elenco aperto: col
    // dettaglio di un viaggio aperto, un elenco nuovo gli cambierebbe sotto
    // il viaggio che si sta guardando.
    var nowRefresh by remember { mutableStateOf(0) }

    // Il tempo reale nuovo rifa' i viaggi (vedi `JourneyLiveRefresh`).
    //
    // `liveRefresh` e' il contatore che riavvia il calcolo; `journeysCalcAtMs`
    // e `journeysHadLive` dicono quando e' partito l'ultimo e se aveva gia'
    // dei ritardi; `journeysSig` e `journeysLiveSig` permettono di rifare
    // l'elenco senza farlo sparire sotto gli occhi (vedi sotto).
    var liveRefresh by remember { mutableStateOf(0) }
    var journeysCalcAtMs by remember { mutableStateOf(0L) }
    var journeysHadLive by remember { mutableStateOf(true) }
    var journeysSig by remember { mutableStateOf<List<Any?>?>(null) }
    val rtPredictions by rt.predictions.collectAsStateWithLifecycle()
    var journeysLiveSig by remember { mutableStateOf<Pair<Any?, Any?>?>(null) }
    // Allo scambio degli orari la risoluzione dei mezzi resta quella di prima finche' la nuova non e'
    // pronta. I suoi indici, letti nel bundle nuovo, darebbero il ritardo di un'altra corsa: il calcolo
    // la salta, e questa firma lo fa rifare quando arriva quella giusta.
    fun liveSig(build: Long?): Pair<Any?, Any?> =
        (rtDelays?.generatedAt to resolved?.buildId?.takeIf { it != build }) to rtPredictions
    val journeys by produceState<List<UiJourney>?>(
        initialValue = null,
        // La PARTENZA fra le chiavi, che e' dove mancava.
        //
        // Il calcolo la leggeva ma non ci si riavviava sopra: si cambiava la
        // riga "Da" nel pianificatore, l'intestazione diceva il posto nuovo —
        // quella si aggiorna da un'altra parte — e sotto restavano i viaggi
        // calcolati dal posto vecchio. Anche il tasto che scambia partenza e
        // arrivo non cambiava niente. Un pianificatore che risponde alla
        // domanda di prima e sembra aver risposto a quella nuova e' il modo
        // piu' diretto di far perdere fiducia a chi lo usa.
        journeysTarget, journeyOrigin, journeyTimeMode, journeyTimeEpoch, ready?.buildId,
        nowRefresh, liveRefresh,
    ) {
        val reader = ready?.reader
        val to = journeysTarget
        val from = journeyOrigin
        if (reader == null || to == null || from == null) {
            value = null
            // Un calcolo abbandonato (pannello chiuso, partenza cambiata) non
            // arriva piu' in fondo a spegnere "sto cercando": lo si fa qui.
            journeysSearching = false
            journeysCalcAtMs = 0L
            journeysSig = null
            return@produceState
        }
        // Un ricalcolo per dati live nuovi non fa sparire l'elenco: la stessa
        // domanda, con ritardi piu' freschi, sostituisce i viaggi UNA volta
        // sola, a calcolo finito. Non se ne mostrano i parziali: sono
        // cumulativi dalla prima scansione, quindi la prima consegna ha uno o
        // due viaggi e la lista di cinque che si stava leggendo crollava e
        // risaliva ogni minuto, con "Cerco anche i prossimi..." in fondo
        // (misurato fino a venti secondi sull'emulatore). Se il ricalcolo
        // fallisce si tiene la lista buona di prima. Una domanda diversa
        // (partenza, orario, bundle) azzera come prima.
        val firma = listOf(to.lat, to.lon, from, journeyTimeMode, journeyTimeEpoch, ready?.buildId, nowRefresh)
        val stessaDomanda = firma == journeysSig && value != null
        journeysSig = firma
        journeysCalcAtMs = System.currentTimeMillis()
        val now = Instant.ofEpochMilli(journeysCalcAtMs)
        val requested = Instant.ofEpochSecond(journeyTimeEpoch)
        journeyWarning = dev.antigravity.fluidtransit.routing.DepartureText.warning(
            dev.antigravity.fluidtransit.routing.ServiceDays.journeyCoverage(
                reader, now,
                departAt = requested.takeIf { journeyTimeMode == "depart" },
                arriveBy = requested.takeIf { journeyTimeMode == "arrive" },
            ),
        )
        journeysHadLive = rtDelays != null || rtPredictions != null
        journeysLiveSig = liveSig(reader.buildId)
        if (!stessaDomanda) value = null
        // Il realtime entra nel calcolo: ritardi e cancellazioni di ADESSO.
        val rtNow = resolved?.takeIf { it.buildId == reader.buildId }
        val fresco = app.realtime.delaysFresh()
        // Il tempo reale si costruisce SEMPRE, non solo quando lo snapshot dei
        // mezzi e' gia' risolto. Toccando la notifica "Esci tra 12 min" con
        // l'app chiusa il calcolo parte appena il bundle e' pronto, prima del
        // primo giro dei veicoli: `resolved` era ancora nullo, il motore
        // partiva con `Realtime.NONE` anche se le previsioni e il modello dei
        // ritardi c'erano, e il dettaglio mostrava orari di tabella senza
        // pallino live — mentre la notifica aveva calcolato l'uscita coi
        // ritardi. Le previsioni stanno in `live()`, che non dipende dai mezzi.
        val liveData = dev.antigravity.fluidtransit.routing.Raptor.Realtime(
            // Il ritardo scade in minuti, la cancellazione vale per
            // tutta l'occorrenza della corsa.
            if (fresco) rtNow?.delayByTrip ?: emptyMap() else emptyMap(),
            rtNow?.canceledTrips ?: app.canceledTrips.value,
            now.epochSecond,
            // Le stesse previsioni che usa il tabellone della fermata.
            //
            // Senza, il motore applicava a tutta la corsa il primo
            // ritardo dichiarato, e il tabellone la previsione della
            // fermata giusta: sul feed delle 07:30 le due cose
            // divergevano in media di 78 secondi, oltre il minuto su un
            // terzo delle corse. Stesso bus, stessa fermata, due orari.
            live = app.departureBoards.live(reader),
        )
        journeysFailed = false
        journeysSearching = !stessaDomanda
        // I viaggi si mostrano mentre arrivano.
        //
        // Un piano sono fino a otto scansioni in fila, e sull'emulatore da
        // SODERINI a Careggi ci mettevano piu' di venti secondi: per tutto
        // quel tempo il pannello diceva "Cerco i prossimi viaggi..." e
        // basta, anche se il primo viaggio era pronto molto prima. Ogni
        // scansione che finisce consegna quello che ha trovato, e la lista
        // si riempie sotto gli occhi invece di comparire tutta insieme alla
        // fine.
        val parziali = kotlinx.coroutines.channels.Channel<
            List<dev.antigravity.fluidtransit.routing.Raptor.Journey>,
            >(kotlinx.coroutines.channels.Channel.CONFLATED)
        val mostraParziali = launch {
            // Ricalcolo per soli dati live: niente parziali, vedi sopra.
            if (stessaDomanda) return@launch
            for (p in parziali) {
                val ui = withContext(Dispatchers.Default) {
                    val liveTrips = rtNow?.delayByTrip?.keys.orEmpty()
                    runCatching { p.map { UiJourney.of(reader, it, liveTrips) } }.getOrNull()
                }
                if (ui != null && ui.isNotEmpty()) value = ui
            }
        }
        val raw = withContext(app.routingDispatcher) {
            val raptor = app.raptorFor(reader)
            val fromPlace = dev.antigravity.fluidtransit.routing.Raptor.Place(from.first, from.second)
            val toPlace = dev.antigravity.fluidtransit.routing.Raptor.Place(to.lat, to.lon)
            // Il calcolo e' una chiamata bloccante su una corsia sola: se
            // questa coroutine viene cancellata (partenza, orario o
            // destinazione cambiati, pannello chiuso) deve fermarsi fra una
            // scansione e l'altra, non finire per intero mentre quello nuovo
            // aspetta dietro. Misurato: piu' di venti secondi a calcolo, e tre
            // cambi di partenza di fila ne accodavano tre.
            val abbandonato = { !isActive }
            runCatching {
            when (journeyTimeMode) {
                // "Arriva entro" no: quello scandisce all'indietro e i
                // parziali sarebbero i viaggi piu' lontani dall'ora chiesta,
                // cioe' la lista si riempirebbe dalla parte sbagliata.
                "arrive" -> raptor.planArriveBy(
                    fromPlace, toPlace, requested, liveData,
                    // Mai un bus gia' partito.
                    notBefore = now,
                    shouldStop = abbandonato,
                )

                "depart" -> raptor.plan(
                    fromPlace, toPlace, requested, liveData,
                    onPartial = if (stessaDomanda) null else { { parziali.trySend(it) } },
                    shouldStop = abbandonato,
                )

                else -> raptor.plan(
                    fromPlace, toPlace, now, liveData,
                    onPartial = if (stessaDomanda) null else { { parziali.trySend(it) } },
                    shouldStop = abbandonato,
                )
            }
            }.getOrElse {
                // Un calcolo abbandonato non e' un calcolo fallito: la
                // cancellazione risale, non diventa "non sono riuscito".
                if (it is kotlinx.coroutines.CancellationException) throw it
                null
            }
        }
        // Un calcolo fallito non e' "nessun viaggio": il primo dice che non
        // abbiamo saputo rispondere, il secondo che la risposta e' no. Erano
        // la stessa schermata — "Nessun viaggio trovato, prova a cambiare
        // orario" — e cambiare orario non serviva a niente.
        parziali.close()
        mostraParziali.join()
        if (raw == null) {
            journeysSearching = false
            // Un ricalcolo che non riesce non butta la lista buona: i ritardi
            // restano quelli di un minuto fa, che e' meglio di "non sono
            // riuscito" su viaggi che c'erano.
            if (stessaDomanda) return@produceState
            journeysFailed = true
            value = emptyList()
            return@produceState
        }
        val nuovi = withContext(Dispatchers.Default) {
            // Le corse davvero seguite dal feed: serve per distinguere
            // "monitorata e puntuale" da "non se ne sa niente".
            val liveTrips = rtNow?.delayByTrip?.keys.orEmpty()
            runCatching { raw.map { UiJourney.of(reader, it, liveTrips) } }.getOrNull()
        }
        journeysSearching = false
        if (nuovi == null) {
            if (!stessaDomanda) {
                journeysFailed = true
                value = emptyList()
            }
            return@produceState
        }
        value = nuovi
    }

    LaunchedEffect(panel, journeys, journeysSearching) {
        val detail = panel as? Panel.JourneyDetail ?: return@LaunchedEffect
        panel = detail.updated(journeys, journeysSearching)
    }

    // I ritardi nuovi rifanno l'elenco, al massimo una volta al minuto e solo
    // con l'elenco aperto (non col dettaglio di un viaggio, che non deve
    // cambiare sotto gli occhi). Vale anche per i viaggi "parti alle" e
    // "arriva entro", cioe' quelli di una routine, che il giro di "Parti ora"
    // qui sotto non ricalcola mai: restavano con i ritardi di quando si erano
    // aperti.
    LaunchedEffect(rtDelays?.generatedAt, rtPredictions, resolved?.buildId, panel is Panel.Journeys) {
        val sig = liveSig(ready?.buildId)
        if (sig == journeysLiveSig) return@LaunchedEffect
        val attesa = JourneyLiveRefresh.waitMs(
            listOpen = panel is Panel.Journeys,
            lastCalcAtMs = journeysCalcAtMs,
            nowMs = System.currentTimeMillis(),
            hadLive = journeysHadLive,
        ) ?: return@LaunchedEffect
        kotlinx.coroutines.delay(attesa)
        // Un calcolo ancora in corso non si interrompe per rifarlo: si
        // aspetta che finisca (al massimo un minuto) e si rifa' con i dati
        // che nel frattempo sono arrivati.
        var giri = 0
        while (journeysSearching && giri++ < 30) kotlinx.coroutines.delay(2_000)
        if (panel is Panel.Journeys && !journeysSearching) liveRefresh++
    }

    // Gli avvisi delle linee del viaggio aperto.
    //
    // Il motore calcola sul percorso di tabella: se una delle linee oggi e'
    // deviata, il viaggio proposto puo' non esistere come e' scritto.
    val currentJourneyRoutes = (panel as? Panel.JourneyDetail)
        ?.journey
        ?.raw?.legs
        ?.filterIsInstance<dev.antigravity.fluidtransit.routing.Raptor.Leg.Ride>()
        ?.map { it.route }
        ?.distinct()
    val avvisiDiViaggio by produceState(
        initialValue = SheetAlerts.View.EMPTY,
        currentJourneyRoutes, ready?.buildId, avvisiFeed,
    ) {
        val reader = ready?.reader
        val routes = currentJourneyRoutes
        if (reader == null || routes.isNullOrEmpty()) {
            value = SheetAlerts.View.EMPTY
            return@produceState
        }
        val linee = routes.associate { r ->
            reader.routeIdHash(r) to reader.routeShortName(r).ifEmpty { reader.routeLongName(r) }
        }
        // Null = non scaricati, e si dice: vedi la fermata.
        val feed = avvisiFeed ?: return@produceState
        // In corso e annunciati, come sulla fermata: vedi `SheetAlerts`. Un
        // viaggio si sceglie spesso la sera per la mattina dopo, ed e' allora
        // che uno sciopero annunciato serve.
        dev.antigravity.fluidtransit.data.time.UiClock.ticks().collect { adesso ->
            value = SheetAlerts.view(
                feed, linee, adesso, withLineNames = true, maxBodyChars = 80,
            )
        }
    }

    // Il viaggio scelto si accende sulla mappa mentre lo stai SCEGLIENDO, e
    // la camera lo inquadra.
    //
    // Mentre lo stai facendo, no: durante la navigazione il percorso non si
    // disegna. La camminata era una retta tratteggiata fra due punti — che
    // taglia palazzi, fiumi e ferrovie — e mostrarla mentre uno cammina
    // davvero e' peggio che non mostrare niente: si vede dove sei, e basta.
    // Il percorso del bus arriva dopo, quando sali, dalla modalita' linea.
    // Il giro di "Parti ora": si aspetta la partenza del primo viaggio in
    // elenco, piu' mezzo minuto, e si ricalcola. Nessun battito da dieci
    // secondi qui: farebbe ricomporre l'intera schermata per niente.
    LaunchedEffect(journeys, journeyTimeMode, panel is Panel.Journeys) {
        if (journeyTimeMode == "depart" || journeyTimeMode == "arrive") return@LaunchedEffect
        if (panel !is Panel.Journeys) return@LaunchedEffect
        // Un viaggio tutto a piedi parte "adesso" per definizione: ricalcolare
        // dopo la sua partenza vorrebbe dire ricalcolare ogni mezzo minuto.
        val primo = journeys?.firstOrNull { !it.raw.isWalkOnly }?.raw?.departure?.epochSecond
            ?: return@LaunchedEffect
        val attesa = (primo + 30) * 1000 - System.currentTimeMillis()
        if (attesa > 0) kotlinx.coroutines.delay(attesa)
        nowRefresh++
    }
    val frame = journeyFrameKey(panel, ready?.buildId?.takeIf { it == panelBuild })
    LaunchedEffect(frame) {
        val j = (panel as? Panel.JourneyDetail)?.journey
        val r2 = ready?.reader
        if (frame != null && j != null && r2 != null) {
            val (shape, bbox) = withContext(Dispatchers.Default) {
                buildJourneyGeometry(r2, j.raw)
            }
            controller.showJourney(shape)
            if (bbox[0] <= bbox[2]) controller.flyToBounds(bbox[0], bbox[1], bbox[2], bbox[3])
        } else {
            controller.clearJourney()
        }
    }

    // La navigazione si prende la mappa da sola.
    //
    // Prima qui si accendeva la "modalita' linea" — la stessa del tocco su
    // un bus — e solo a bordo: durante la camminata e l'attesa restava in
    // scena l'intera rete toscana, e a bordo si accendeva la linea INTERA,
    // andata e ritorno, con tutte le fermate di tutti i suoi pattern. Il
    // fuoco sa cose che la modalita' linea non puo' sapere: da dove salgo a
    // dove scendo, e quali altre linee ci arrivano lo stesso.
    val navFocus by app.navigation.focus.collectAsStateWithLifecycle()
    // Solo se il fuoco e lo snapshot risolto parlano dello stesso bundle: fra
    // lo scambio degli orari e il giro dopo del servizio, l'indice di corsa
    // del fuoco letto nella risoluzione nuova dava il bus di un'altra corsa,
    // e la scia si tagliava su di lui.
    val navVehKey = navFocus
        ?.takeIf { f -> resolved?.buildId == f.buildId }
        ?.let { f -> resolved?.vehicleByTrip?.get(f.trip) }
    // La tappa a fuoco e' gia' fatta: l'ultima camminata dopo l'ultimo bus.
    val navFocusFinished = navFocus != null && navState != null &&
        (navState?.phase == "arrived" || (navState?.legIndex ?: -1) > (navFocus?.legIndex ?: -1))
    dev.antigravity.fluidtransit.ui.nav.NavMapBinding(
        controller = controller,
        focus = navFocus,
        phase = navState?.phase,
        myVehKey = navVehKey,
        finished = navFocusFinished,
    )
    dev.antigravity.fluidtransit.ui.nav.NavCamera(
        controller = controller,
        state = navState,
        focus = navFocus,
        myVehKey = navVehKey,
        locationGranted = locationGranted,
        // Un pannello aperto e' una mano sulla mappa anche senza un gesto:
        // chi tocca una fermata durante il viaggio vuole guardare quella, e
        // la camera del viaggio gliela strappava al giro dopo. Chiuso il
        // pannello, l'inseguimento riprende da solo.
        manuale = navManuale || panel != null,
        onFollow = { follow = it },
        finished = navFocusFinished,
    )
    // Il puck si sposta in basso di quanto e' alta la card, e davanti entra
    // in scena la strada. E' il padding della mappa, non una camera nuova:
    // il LocationComponent lo rispetta, e cosi' non serve nessun
    // `animateCamera` che annullerebbe il tracking.
    //
    // Solo quando la card si vede: con un pannello aperto la card lascia il
    // posto al pannello, e il padding restava — il puck finiva spinto in alto
    // da una card che non c'era.
    val navCardVisible = navState != null && panel == null
    LaunchedEffect(navCardHeight, navCardVisible) {
        controller.setCameraPadding(if (navCardVisible) navCardHeight else 0)
    }

    // Un primo giro appena il bundle e' pronto, senza aspettare lo zoom.
    //
    // Il polling CONTINUO resta legato allo zoom, che e' giusto: i mezzi si
    // disegnano da 10.2 in su e tenerli aggiornati sotto sarebbe traffico
    // buttato. Ma il PRIMO dato deve esistere lo stesso — lo leggono la
    // scheda Oggi, i Preferiti, il widget e l'assistente, che non zoomano
    // niente — e quando poi si zooma i bus sono gia' in scena invece di
    // comparire mezzo minuto dopo. E' la meta' dell'impressione che il live
    // "si accenda solo dopo l'apertura".
    LaunchedEffect(ready?.buildId) {
        if (ready == null) return@LaunchedEffect
        runCatching { rt.refreshVehicles() }
        // E i ritardi, subito: sono l'unica cosa che distingue un tabellone
        // vero da uno di tabella, e finora partivano solo quando si apriva un
        // pannello. Chi apriva l'app, toccava una fermata e leggeva il primo
        // fotogramma vedeva "orario da tabella" per un paio di secondi, cioe'
        // esattamente il momento in cui si fa l'idea che il live non ci sia.
        runCatching { rt.refreshDelays() }
        runCatching { rt.refreshPredictions() }
    }

    // --- i cicli del realtime: vivono col ciclo di vita della schermata ----
    // Bus: solo quando lo zoom li rende visibili (o una scheda corsa e'
    // aperta). Il ritmo lo decide lo stato del client: 30 s dal proxy,
    // 3 min in diretta. Il tick a ~8 Hz fa scivolare i marker.
    //
    // Derivato e non letto dritto: `cameraZoom` cambia a ogni pizzicata, e
    // leggerlo qui dentro voleva dire ricomporre una schermata da duemila
    // righe ogni volta che la mappa si ferma. Quello che interessa e' il
    // BOOLEANO, che cambia una volta ogni tanto; derivedStateOf lascia
    // passare solo quello.
    val vehiclesActive by remember {
        androidx.compose.runtime.derivedStateOf {
            ready != null &&
                (
                    cameraZoom >= MapCatalog.BUS_MIN_ZOOM - 0.6 ||
                        panel is Panel.TripMini || panel is Panel.TripFull ||
                        // In modalita' linea i bus della tratta si vedono da
                        // qualunque zoom: il polling deve accompagnarli.
                        panel is Panel.RouteMini || panel is Panel.RouteFull ||
                        // In navigazione il mio mezzo si disegna da zoom 6:
                        // senza il battito, l'inquadratura larga dell'attesa
                        // lo lasciava fermo dov'era al primo dato.
                        navFocus != null
                    )
        }
    }
    LaunchedEffect(vehiclesActive) {
        if (!vehiclesActive) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            launch {
                while (true) {
                    rt.refreshVehicles()
                    kotlinx.coroutines.delay(rt.vehiclesIntervalMs())
                }
            }
            launch {
                while (true) {
                    controller.tickBuses()
                    kotlinx.coroutines.delay(controller.busTickDelayMs())
                }
            }
        }
    }

    // Ritardi: solo con un pannello aperto — sono i pannelli a mostrarli.
    val delaysActive = ready != null && panel != null
    LaunchedEffect(delaysActive) {
        if (!delaysActive) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                // Il giro dei tabelloni (`DepartureBoards.startPump`) e' lo
                // stesso giro, a 30 s: quando c'e' lo si lascia fare. Due
                // giri sfasati facevano circa dieci richieste al minuto
                // invece di sei, e la radio non tornava mai a riposo. Questo
                // resta solo per un pannello senza nessun tabellone, come la
                // scheda di una corsa lontana da ogni fermata.
                if (!app.departureBoards.isPumping) {
                    rt.refreshDelays()
                    rt.refreshPredictions()
                }
                kotlinx.coroutines.delay(30_000)
            }
        }
    }

    // Ogni snapshot risolto scende nella mappa: da li' parte il moto.
    //
    // Con una riserva, decisa con l'utente: se il proxy ha in pancia
    // posizioni troppo vecchie — apertura dopo qualche ora, misurate
    // ventisei minuti il 03/09 — NON si disegnano bus dove non sono. Si
    // aspetta il giro fresco, che arriva in un paio di secondi.
    LaunchedEffect(resolved, rtStatus) {
        val age = rtStatus.feedAgeSeconds
        val fresh = age == null || age <= STALE_HIDE_SECONDS
        controller.setBuses(if (fresh) resolved?.buses ?: emptyList() else emptyList())
    }

    // Cosa passa qui intorno. Il come sta in NearbyPanel.kt, insieme al
    // pannello che lo mostra: la schermata chiede il tabellone e basta.
    val nearbyBoard = rememberNearbyBoard(
        app = app,
        reader = ready?.reader,
        buildId = ready?.buildId,
        stopGroups = stopGroups,
        follow = follow,
        here = { controller.lastLocation() ?: controller.cameraCenter() },
    )

    // Le ricerche recenti e i suggerimenti del pannello.
    //
    // Da dove si misura: dove sei, e se non lo sappiamo il centro della
    // mappa. E' lo stesso riferimento della ricerca e di "qui intorno":
    // tre elenchi che si vedono insieme non possono misurare da tre posti.
    val dovePerLaDistanza = dev.antigravity.fluidtransit.routing.Reference.point(
        controller.lastLocation(), controller.cameraCenter(),
    )
    val recentStore = remember { RecentSearches(context) }
    var recentsVersion by remember { mutableStateOf(0) }
    val recents = remember(recentsVersion) { recentStore.load() }
    // I recenti come suggerimenti, col colore delle linee di OGGI.
    //
    // La voce si porta dietro la tinta del giorno in cui e' stata cercata, e
    // il bundler sposta ancora qualche linea quando ne prende una vicina
    // nuova: la pastiglia fra i recenti restava di un colore e la stessa
    // linea nel risultato di ricerca, sulla mappa e nella scheda di un altro.
    // Si rifa' solo quando cambiano i recenti, il bundle o il riferimento —
    // la ricerca di una linea per hash scandisce la tabella — e non a ogni
    // ricomposizione.
    val recentSuggestions = remember(recents, ready?.buildId, dovePerLaDistanza) {
        recents.map { it.toSuggestion(dovePerLaDistanza, ready?.reader) }
    }
    val nearby by produceState(
        initialValue = emptyList<Suggestion>(),
        searchOpen, ready?.buildId, stopGroups,
    ) {
        val reader = ready?.reader
        if (!searchOpen || reader == null) {
            value = emptyList()
            return@produceState
        }
        val center = dev.antigravity.fluidtransit.routing.Reference.point(
            controller.lastLocation(), controller.cameraCenter(),
        ) ?: return@produceState
        value = withContext(Dispatchers.Default) {
            // `stopsNear` esce gia' dalla piu' vicina: le prime fermate vere
            // sono le piu' vicine. Una riga per fermata, non per banchina
            // (vedi `nearbyStops`): titolo, chiave e coordinate sono quelli
            // del rappresentante, come nella ricerca; la distanza e' quella
            // della banchina piu' vicina, che e' quella che si raggiunge.
            nearbyStops(reader.stopsNear(center.first, center.second, 700.0), stopGroups, 5)
                .map { n ->
                    val rep = n.representative
                    Suggestion(
                        kind = "stop",
                        key = java.lang.Long.toHexString(reader.stopIdHash(rep)),
                        title = reader.stopName(rep),
                        // Con la distanza, come i recenti e i risultati: e'
                        // l'unico elenco dei tre che non ce l'aveva, ed e'
                        // quello ordinato PER distanza — quindi l'unica cosa
                        // che diceva sul suo ordine bisognava indovinarla.
                        subtitle = "Fermata · a " +
                            dev.antigravity.fluidtransit.routing.Words.distance(
                                dev.antigravity.fluidtransit.routing.BundleReader.haversine(
                                    center.first, center.second,
                                    reader.stopLat(n.nearest), reader.stopLon(n.nearest),
                                ),
                            ),
                        colorRgb = 0,
                        lat = reader.stopLat(rep),
                        lon = reader.stopLon(rep),
                    )
                }
        }
    }

    fun pick(s: Suggestion) {
        searchOpen = false
        query = ""
        follow = FollowMode.FREE
        // I posti salvati non finiscono nei recenti: sono gia' sempre in cima.
        if (s.kind != "saved") {
            recentStore.add(
                RecentSearches.Entry(s.kind, s.key, s.title, s.subtitle, s.colorRgb, s.lat, s.lon),
            )
            recentsVersion++
        }
        // Dove porta un suggerimento sta in `SuggestionTarget`, con il
        // perche' e il suo test: la riserva e' il luogo, non la linea.
        when (targetOf(s.kind)) {
            SuggestionTarget.STOP -> {
                controller.exitRouteMode()
                controller.flyTo(s.lat, s.lon, 16.2)
                panel = Panel.Stop(StopTap(s.key, s.title))
            }

            SuggestionTarget.ROUTE -> {
                // La chiave e' l'hash del route_id: stabile fra i bundle, al
                // contrario dell'indice che ogni notte cambia.
                val reader = ready?.reader
                val hash = s.key.toULongOrNull(16)?.toLong()
                if (reader != null && hash != null) {
                    val idx = reader.findRouteByIdHash(hash)
                    if (idx >= 0) showRoute(idx)
                }
            }

            SuggestionTarget.PLACE -> showPlace(
                PlaceRef(
                    name = s.title,
                    context = s.subtitle
                        .takeIf { it != "Luogo" && it != "Il tuo posto" && it != "Indirizzo" }
                        ?: "",
                    lat = s.lat,
                    lon = s.lon,
                    // Solo i posti locali (id > 0) sono rimovibili dall'app; quelli dell'Account Pampa
                    // hanno id negativo ma restano marcati `isPersonal = true` cosi' restano oscurati
                    // in «Cosa vede Aria» anche se il permesso Luoghi viene revocato a scheda aperta.
                    savedId = if (s.kind == "saved") s.key.toLongOrNull()?.takeIf { it > 0L } else null,
                    isPersonal = s.kind == "saved",
                ),
            )
        }
    }

    // Ogni cambio di stato scende nella mappa da un punto solo.
    LaunchedEffect(mode, dark, ready?.overlayUrl, filter, locationGranted, follow) {
        controller.apply(
            mode = mode,
            dark = dark,
            overlayUrl = ready?.overlayUrl,
            filter = filter,
            locationEnabled = locationGranted,
            follow = follow,
        )
    }

    // All'avvio, col permesso gia' in tasca, la mappa parte su di te: e' il
    // comportamento da app di navigazione che la spec chiede.
    //
    // Non durante un viaggio: la schermata si ricompone da capo anche a
    // viaggio in corso (basta un cambio di tema), e questo effetto scriveva
    // FOLLOW sopra la bussola o la camminata che la navigazione aveva appena
    // deciso. E' NavCamera l'unica a scegliere, finche' si viaggia.
    //
    // Solo se la Posizione di Android e' accesa: con il permesso e la
    // Posizione spenta non arriva nessun rilevamento, e FOLLOW faceva
    // mostrare l'icona "passa alla bussola" su una mappa ferma. Se e' spenta
    // si resta liberi e si aspetta: appena si accende, sotto, si segue.
    LaunchedEffect(Unit) {
        // Non se si arriva qui per scegliere un punto: seguirebbe te, via dal segno.
        if (locationGranted && navState == null && panel != Panel.PickPoint) {
            if (serviceOn) {
                follow = FollowMode.FOLLOW
            } else {
                attendiPosizione = true
            }
        }
    }
    // La Posizione si accende mentre la mappa la aspettava: si segue, come
    // se fosse stata accesa da prima. Ha senso solo se nessuno ha toccato la
    // mappa nel frattempo (`attendiPosizione` cade al primo gesto) e non si
    // sta viaggiando: in navigazione sceglie NavCamera.
    LaunchedEffect(serviceOn, locationGranted) {
        if (serviceOn && locationGranted && attendiPosizione && navState == null) {
            attendiPosizione = false
            follow = FollowMode.FOLLOW
        }
    }

    // Logo e attribuzione MapLibre sopra tutto quello che c'e' in fondo.
    //
    // Non e' decorazione: la licenza dei dati chiede che si vedano. Il
    // margine era fisso all'altezza della tab bar, e da quando sopra la tab
    // bar c'e' anche la capsula "qui intorno" il logo finiva sotto il suo
    // vetro, tagliato a meta'. Ora lo dice lo stack stesso quanto e' alto:
    // quando la capsula non c'e', il logo torna giu' da solo.
    val density = androidx.compose.ui.platform.LocalDensity.current
    var altezzaFondo by remember { mutableStateOf(0) }
    var altezzaPannello by remember { mutableStateOf(0) }
    val copertoSotto = maxOf(altezzaFondo, if (panel != null) altezzaPannello else 0)
    LaunchedEffect(copertoSotto) {
        controller.chromeBottomPx = if (copertoSotto > 0) {
            copertoSotto + with(density) { 6.dp.toPx() }.toInt()
        } else {
            with(density) { (FluidFloatingTabBarDefaults.ContentInset + 6.dp).toPx() }.toInt()
        }
    }

    // Il selettore d'orario: "Parti alle / Arriva entro" col TimePicker
    // dentro FluidAlert concentrico R35 con icona e FluidGlassTabs.
    fun chooseTime(mode: String, epoch: Long) {
        panel = panelAfterTimeChoice(panel, journeyTimeMode, journeyTimeEpoch, mode, epoch)
        journeyTimeMode = mode
        journeyTimeEpoch = epoch
        showTimeDialog = false
    }
    MapTimeDialog(
        visible = showTimeDialog,
        journeyTimeMode = journeyTimeMode,
        journeyTimeEpoch = journeyTimeEpoch,
        onNow = { chooseTime("now", 0L) },
        onChoose = ::chooseTime,
        onDismiss = { showTimeDialog = false },
    )

    // Conferma a tutto schermo R35 (FluidSweepHost + FluidFullScreenConfirmation)
    // su creazione routine e arrivo a destinazione in navigazione. Il consumo
    // dell'evento di arrivo vive in NavigationHolder (non in remember) per non
    // ri-scattare alla rotazione o al cambio di scheda finche' il viaggio resta
    // fermo su "arrived".
    val sweepController = rememberFluidSweepController()
    LaunchedEffect(navState?.phase) {
        if (navState?.phase == "arrived" && app.navigation.consumeArrivalConfirmation()) {
            confirmationTitle = "Sei arrivato"
            confirmationSubtitle = app.navigation.plan.value?.destName
        }
    }

    // Contesto «Cosa vede Aria» (`AiAssistPage`): il tabellone della fermata
    // corrente viene raccolto dallo stesso flusso condiviso solo mentre Aria e'
    // aperta o l'utente sta guardando il foglio «Cosa vede Aria».
    val navPlan by app.navigation.plan.collectAsStateWithLifecycle()
    val stopPanelForAria = panel as? Panel.Stop
    val stopBoardForAria = if (stopPanelForAria != null && ready != null && (ariaState.isOpen || showWhatAriaSees)) {
        val stopIdx = remember(stopPanelForAria.tap.idHashHex, ready.buildId) {
            stopPanelForAria.tap.idHashHex.toULongOrNull(16)?.toLong()
                ?.let { ready.reader.findStopByIdHash(it) } ?: -1
        }
        if (stopIdx >= 0) {
            app.departureBoards.board(stopIdx, limit = 10).collectAsStateWithLifecycle().value
        } else {
            null
        }
    } else {
        null
    }
    val routeHashHexForAria = remember(panel, ready?.buildId) {
        val r = ready?.reader ?: return@remember null
        val routeIdx = when (val p = panel) {
            is Panel.RouteMini -> p.routeIndex
            is Panel.RouteFull -> p.routeIndex
            is Panel.TripMini -> p.ref.routeIndex
            is Panel.TripFull -> p.ref.routeIndex
            else -> -1
        }
        if (routeIdx in 0 until r.routeCount) {
            java.lang.Long.toHexString(r.routeIdHash(routeIdx))
        } else {
            null
        }
    }
    val savedPlaceLabelsForAria = remember(savedSuggestions) {
        savedSuggestions.map { it.title }.toSet()
    }
    val ariaPage = remember(
        panel,
        navState,
        navPlan,
        stopBoardForAria,
        routeInfo,
        routeDirection,
        routeHashHexForAria,
        tripInfo,
        journeys,
        journeyWarning,
        journeyFrom,
        originRef?.isPersonal,
        nearbyBoard,
        savedPlaceLabelsForAria,
    ) {
        buildTransitAriaPage(
            panel = panel,
            navState = navState,
            navPlan = navPlan,
            stopBoard = stopBoardForAria,
            routeInfo = routeInfo,
            routeDirection = routeDirection,
            routeHashHex = routeHashHexForAria,
            tripInfo = tripInfo?.takeIf { it.ref === currentTripRef },
            journeys = journeys,
            journeyFrom = journeyFrom,
            journeyFromIsPersonal = originRef?.isPersonal == true,
            navDestIsPersonal = navPlan?.destIsPersonal == true,
            nearbyBoard = nearbyBoard,
            savedPlaceLabels = savedPlaceLabelsForAria,
            journeyWarning = journeyWarning,
        )
    }
    val currentAriaPage by rememberUpdatedState(ariaPage)
    val ariaStrings = remember { FluidAskAriaStrings.of(FluidLanguage.Italian) }
    val pageContextStrings = remember { FluidPageContextStrings.of(FluidLanguage.Italian) }
    val ariaSuggestions = remember(panel, navState?.phase) { ariaSuggestionsFor(panel, navState) }

    if (showWhatAriaSees) {
        val page = ariaPage
        if (page != null) {
            WhatAriaSeesDialog(
                page = page,
                included = includeAriaPage,
                onIncludedChange = { includeAriaPage = it },
                onDismiss = { showWhatAriaSees = false },
            )
        } else {
            showWhatAriaSees = false
        }
    }

    FluidSweepHost(
        controller = sweepController,
        modifier = Modifier.fillMaxSize(),
    ) {
        // La mappa e' la sorgente del vetro: tutto il chrome la rifrange.
        // La camera sopravvive a rotazione e ritorno dall'ultima schermata.
        val savedCamera = rememberSaveable { mutableStateOf<DoubleArray?>(null) }
        val usciteAllApertura = remember { mapPrefs.wipes }
        controller.onCameraIdle = {
            savedCamera.value = it
            cameraZoom = it[2]
            // Anche sul disco, per la prossima apertura: senza posizione la
            // mappa ripartiva dalla Toscana intera, che e' una vista da cui
            // non si fa niente. Non dopo un'uscita da remoto: questa mappa si
            // sta chiudendo, e riscriverebbe il posto appena dimenticato.
            if (mapPrefs.wipes == usciteAllApertura) mapPrefs.camera = it
        }
        // Letta SENZA osservarla.
        //
        // Serve una volta sola, per dire alla mappa da dove partire. Ma un
        // `DoubleArray` nuovo a ogni fermata della camera non e' mai uguale
        // al precedente, quindi ogni pan — anche senza cambiare zoom —
        // ricomponeva tutto quello che l'aveva letta, cioe' questa schermata
        // intera. Leggerla fuori dall'osservazione la rende quello che e':
        // un valore iniziale, non uno stato.
        val cameraDiPartenza = androidx.compose.runtime.snapshots.Snapshot
            .withoutReadObservation { savedCamera.value }
            ?: remember { mapPrefs.camera }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .glassBackdropSource(backdrop)
                // Tocco sulla mappa rimpicciolisce Aria; scorrimento/pan no (F9.16d).
                .fluidAskAriaPage(ariaState),
        ) {
            TransitMap(
                controller = controller,
                modifier = Modifier.fillMaxSize(),
                initialCamera = cameraDiPartenza,
            )
        }

        // Fuori dalla sorgente del vetro: e' un segno sopra la mappa, non la
        // mappa, e sotto la barra di ricerca si vedrebbe sfocato.
        // Senza orari il pannello non c'e', e il segno da solo non avrebbe un'uscita.
        if (panel == Panel.PickPoint && ready != null && !searchOpen && !ariaState.isOpen) {
            PickPointPin(
                coveredBottomPx = altezzaPannello,
                onAnchor = { x, y -> pickAnchor = x to y },
            )
        }

        // --- chrome in alto: barra espandibile, pianificatore, filtri, capsule ---
        val risultati = rememberSearchResults(
            query = query,
            searchIndex = searchIndex,
            places = placesState,
            reader = ready?.reader,
            // Da dove si pesa la vicinanza: la regola sta in `Reference`, ed e'
            // la stessa dei recenti, delle fermate vicine e dell'assistente.
            reference = {
                dev.antigravity.fluidtransit.routing.Reference.point(
                    controller.lastLocation(), controller.cameraCenter(),
                )
            },
        )
        val update by app.updates.available.collectAsStateWithLifecycle()
        val updateHidden by app.updates.capsuleDismissed.collectAsStateWithLifecycle()
        MapTopChrome(
            backdrop = backdrop,
            searchOpen = searchOpen,
            plannerOpen = plannerOpen,
            plannerField = plannerField,
            navActive = navActive,
            query = query,
            results = risultati.items,
            searching = risultati.searching,
            savedSuggestions = savedSuggestions,
            recentSuggestions = recentSuggestions,
            nearbySuggestions = nearby,
            placesState = placesState,
            transitSearch = when {
                searchIndex != null -> TransitSearch.READY
                searchIndexFailed -> TransitSearch.FAILED
                else -> TransitSearch.BUILDING
            },
            originRef = originRef,
            destRef = destRef,
            locationGranted = locationGranted,
            serviceOn = serviceOn,
            hasLastLocation = controller.lastLocation() != null,
            journeyTimeMode = journeyTimeMode,
            journeyTimeEpoch = journeyTimeEpoch,
            filter = filter,
            vehiclesActive = vehiclesActive,
            rtStatus = rtStatus,
            online = online,
            update = update,
            updateHidden = updateHidden,
            onCloseSearch = {
                searchOpen = false
                query = ""
                // Chiudere la ricerca mentre si compilava una riga del
                // pianificatore torna al pianificatore, non lo abbandona.
                plannerField = null
            },
            onClosePlanner = {
                resetPlanner()
                panel = null
                controller.clearJourney()
                controller.clearPlaceMarker()
            },
            onPickFrom = {
                plannerField = "from"
                query = ""
                searchOpen = true
            },
            onPickTo = {
                plannerField = "to"
                query = ""
                searchOpen = true
            },
            onSwap = swap@{
                val here = swappedDestination(
                    originRef, partenzaDalCentro && destRef != null,
                    journeyOrigin.takeIf { destRef != null },
                    controller.lastLocation(), controller.cameraCenter(),
                ) ?: return@swap
                originRef = destRef
                destRef = here
                runPlanner()
            },
            onTimeClick = { showTimeDialog = true },
            onOpenSearch = { searchOpen = true },
            onQueryChange = { query = it },
            onMic = { launchSystemMic(forAria = false) },
            onAsk = {
                val typed = query.trim()
                searchOpen = false
                query = ""
                if (ariaUnavailable != null) {
                    if (!ariaState.showsWhy) ariaState.onHome()
                } else if (typed.isNotEmpty()) {
                    ariaState.openField()
                    ariaState.draft = typed
                    ariaState.submit()
                }
            },
            onPickSuggestion = { s ->
                val field = plannerField
                if (field == null) {
                    pick(s)
                } else if (s.isPlannerPoint()) {
                    // La ricerca sta compilando una riga del pianificatore,
                    // non portando da qualche parte. Il posto scelto entra lo
                    // stesso nei recenti: era l'unico modo di sceglierne uno
                    // senza che l'app se lo ricordasse.
                    if (s.kind != "saved") {
                        recentStore.add(
                            RecentSearches.Entry(
                                s.kind, s.key, s.title, s.subtitle,
                                s.colorRgb, s.lat, s.lon,
                            ),
                        )
                        recentsVersion++
                    }
                    val ref = PlaceRef(
                        name = s.title,
                        context = s.subtitle,
                        lat = s.lat,
                        lon = s.lon,
                        savedId = if (s.kind == "saved") s.key.toLongOrNull()?.takeIf { it > 0L } else null,
                        isPersonal = s.kind == "saved",
                    )
                    if (field == "from") originRef = ref else destRef = ref
                    plannerField = null
                    searchOpen = false
                    query = ""
                    plannerOpen = true
                    runPlanner()
                }
            },
            onPlanRoute = if (plannerField == null) ({ openPlanner() }) else null,
            onPickPoint = if (plannerField == null && !plannerOpen && ready != null) ::startPickPoint else null,
            onClearRecents = {
                recentStore.clear()
                recentsVersion++
            },
            onSelectFilter = {
                filter = it
                mapPrefs.filter = it
            },
            onOpenDataStatus = onOpenDataStatus,
            onInstallUpdate = { app.updates.install() },
            onDismissUpdate = { app.updates.dismissCapsule() },
            ariaHome = if (!navActive && !searchOpen) {
                {
                    FluidAskAriaHome(
                        state = ariaState,
                        backdrop = backdrop,
                        strings = ariaStrings,
                        unavailable = ariaUnavailable,
                    )
                }
            } else {
                null
            },
            modifier = Modifier.align(Alignment.TopCenter),
        )

        // --- lo stack in fondo: gruppo comandi di vetro + avvisi + "qui intorno" ---
        val reader = ready?.reader
        // I comandi della mappa servono quando si guarda la MAPPA.
        //
        // Sparivano gia' sotto i pannelli grandi, perche' si vedevano in
        // trasparenza dentro il vetro; ma la stessa cosa succedeva con la
        // capsula di una linea, con la ricerca aperta, in navigazione e con
        // Aria aperta — e in nessuno di quei momenti si cambia vista satellite.
        val comandiVisibili = panel == null && !searchOpen && !plannerOpen && !navActive &&
            !ariaState.isOpen && !ariaState.showsWhy
        // Dove si sta guardando, dentro o fuori dalla zona coperta.
        //
        // Cinque chilometri di perdono: il confine di una regione non e' un
        // rettangolo, e chi sta appena oltre merita la risposta normale — che
        // per una fermata a due passi dal confine e' anche quella giusta.
        val fuoriArea by produceState(false, reader, lifecycleOwner) {
            val r = reader
            if (r == null) {
                value = false
                return@produceState
            }
            lifecycleOwner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                while (true) {
                    val p = dev.antigravity.fluidtransit.routing.Reference.point(
                        controller.lastLocation(), controller.cameraCenter(),
                    )
                    value = p != null && !r.bounds.contains(p.first, p.second, 5_000.0)
                    kotlinx.coroutines.delay(2_000)
                }
            }
        }
        // In bussola l'icona del tasto GIRA col nord: e' l'unica bussola
        // dell'app (quella di MapLibre in alto e' spenta). La scrittura di
        // stato avviene SOLO in bussola: fuori, aggiornare a ogni frame di
        // pan era lavoro regalato al garbage collector.
        var bearing by remember { mutableStateOf(0f) }
        controller.onBearing = if (follow == FollowMode.COMPASS) {
            { bearing = it.toFloat() }
        } else {
            null
        }
        val offertaOrari by app.bundleManager.updateOffer.collectAsStateWithLifecycle()
        MapBottomChrome(
            backdrop = backdrop,
            comandiVisibili = comandiVisibili,
            fuoriArea = fuoriArea,
            locationGranted = locationGranted,
            serviceOn = serviceOn,
            cameraZoom = cameraZoom,
            hasReader = reader != null,
            showBundleOffer = panel == null &&
                offertaOrari is dev.antigravity.fluidtransit.data.bundle.BundleManager.UpdateOffer.Offered,
            mode = mode,
            follow = follow,
            iconRotation = { if (follow == FollowMode.COMPASS) -bearing else 0f },
            nearbyBoard = nearbyBoard,
            onToggleMode = {
                mode = if (mode == MapCatalog.MapMode.STREETS) {
                    MapCatalog.MapMode.HYBRID
                } else {
                    MapCatalog.MapMode.STREETS
                }
                mapPrefs.mode = mode
            },
            // Tre rami, non due: il permesso dell'app, la Posizione di Android,
            // e solo se ci sono tutt'e due il giro delle inquadrature.
            onLocationClick = { toccaPosizione(follow) },
            onRequestLocationFromNotice = { toccaPosizione(FollowMode.FREE) },
            onOpenDataStatus = onOpenDataStatus,
            onOpenNearby = { panel = Panel.Nearby },
            onHeightChanged = { altezzaFondo = it },
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        // --- l'unico pannello dal basso e il pop-up "Perche' questo numero" ---
        MapBottomPanels(
            app = app,
            backdrop = backdrop,
            controller = controller,
            reader = reader,
            panel = panel,
            placeEditing = placeEditing,
            routeInfo = routeInfo,
            routeDirection = routeDirection,
            routeFailedFor = routeFailedFor,
            tripInfo = tripInfo,
            tripFailedFor = tripFailedFor,
            resolved = resolved,
            resolvedAtSec = resolvedAtSec,
            nearbyBoard = nearbyBoard,
            journeys = journeys,
            journeyWarning = journeyWarning,
            journeysFailed = journeysFailed,
            journeysSearching = journeysSearching,
            journeyOrigin = journeyOrigin,
            journeyFrom = journeyFrom,
            partenzaDalCentro = partenzaDalCentro,
            journeyTimeMode = journeyTimeMode,
            journeyTimeEpoch = journeyTimeEpoch,
            avvisiDiFermata = avvisiDiFermata,
            avvisiDiLinea = avvisiDiLinea,
            avvisiDiCorsa = avvisiDiCorsa,
            avvisiDiViaggio = avvisiDiViaggio,
            pickCloseEnough = cameraZoom >= PICK_MIN_ZOOM,
            onPickHere = ::savePickedPoint,
            whyRow = whyRow,
            whyAt = whyAt,
            whyOrigin = whyOrigin,
            scope = scope,
            notifications = notifications,
            onSetPanel = { panel = it },
            onExitRouteMode = ::exitRouteMode,
            onPlaceEditingChange = { placeEditing = it },
            onPanelHeightChanged = { altezzaPannello = it },
            onRouteDirectionChange = { routeDirection = it },
            onRouteRetry = { routeRetry++ },
            onTripRetry = { tripRetry++ },
            onShowRoute = ::showRoute,
            onShowTrip = ::showTrip,
            onStartFromPlace = { ref ->
                originRef = ref
                openPlanner()
                if (destRef != null) runPlanner()
            },
            onGoToPlace = ::goToPlace,
            onUseLocation = { toccaPosizione(FollowMode.FREE) },
            onOpenTimeDialog = { showTimeDialog = true },
            onStartNav = ::avviaNavigazione,
            onCreateRoutine = { routine, summary ->
                app.routines.saveAndSchedule(context, routine).savedOrWarn(scope, notifications) {
                    chiediNotifiche(NotifMotivo.ROUTINE)
                    confirmationTitle = "Routine creata"
                    confirmationSubtitle = summary
                }
            },
            onWhyTap = { r, rect ->
                whyRow = r
                whyOrigin = rect
                whyAt = Instant.now().epochSecond
            },
            onDismissWhy = { whyRow = null },
            onOpenAlerts = onOpenAlerts,
            onOpenDataStatus = onOpenDataStatus,
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        // --- la navigazione: si prende lo schermo mentre viaggi ------------
        //
        // Prima era una riga sola al posto della tab bar, e i numeri che il
        // servizio calcolava — fermate che mancano, avanzamento, l'ora di
        // arrivo — non li leggeva nessun composable: finivano solo nella
        // notifica. Adesso la card nasce aperta e si riduce a capsula
        // quando si vuole guardare la mappa.
        if (panel == null) {
            NavOverlay(
                state = navState,
                plan = navPlan,
                focus = navFocus,
                backdrop = backdrop,
                // Il colore di una linea si chiede al bundle con l'indice del
                // piano: se i due non sono lo stesso bundle — fase "lost", o
                // l'istante dopo uno scambio — l'indice e' di un'altra linea,
                // o fuori tabella. Grigio neutro, e mai un'eccezione in
                // composizione.
                colorOf = { route ->
                    val r = ready?.reader
                    val altro = navPlan?.let { it.buildId != 0L && it.buildId != r?.buildId } == true
                    if (r == null || altro || route !in 0 until r.routeCount) {
                        0x8A8A93
                    } else {
                        r.routeDisplayColor(route) and 0xFFFFFF
                    }
                },
                esteso = navEsteso,
                onEsteso = { navEsteso = it },
                onStop = { app.navigation.stop(context) },
                onHeight = { navCardHeight = it },
            )
        }

        // In navigazione la testata di ricerca sparisce: la goccia di Aria e
        // il tasto «Torna a seguire il viaggio» siedono insieme in alto a destra.
        //
        // In navigazione il mirino sparisce insieme al resto dei comandi, e
        // finche' non c'e' stato questo tasto l'unico modo di guardare
        // avanti sul percorso era terminare il viaggio: la mappa si poteva
        // spanare, ma il tracking se la riprendeva subito.
        if (navActive) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.animation.AnimatedVisibility(
                    // Solo mentre c'e' qualcosa da seguire: arrivati, o persi, il
                    // tasto compariva e non faceva niente.
                    visible = navManuale &&
                        navState?.phase.let { it == "walk" || it == "wait" || it == "ride" },
                    enter = androidx.compose.animation.fadeIn(),
                    exit = androidx.compose.animation.fadeOut(),
                ) {
                    MapCornerButton(
                        icon = FluidIcons.Explore,
                        contentDescription = "Torna a seguire il viaggio",
                        backdrop = backdrop,
                        onClick = { navManuale = false },
                    )
                }
                FluidAskAriaHome(
                    state = ariaState,
                    backdrop = backdrop,
                    strings = ariaStrings,
                    unavailable = ariaUnavailable,
                )
            }
        }

        // --- «Chiedi ad Aria» (FluidAskAria, sempre montata anche a goccia spenta
        // cosi' puo' disegnare la riga del perche' e il tasto di PampAI). La mappa
        // resta viva sopra e sotto mentre Aria consulta gli strumenti di Fluid Transit.
        FluidAskAria(
            state = ariaState,
            turn = ariaTurn,
            backdrop = backdrop,
            onSend = { request ->
                val pageToSend = if (hasConsentResendPage) {
                    val preserved = consentResendPage
                    hasConsentResendPage = false
                    consentResendPage = null
                    preserved
                } else {
                    currentAriaPage.takeIf { includeAriaPage }
                }
                app.ariaController.ask(
                    request = request,
                    page = pageToSend,
                )
            },
            onStop = { app.ariaController.stop() },
            onRetry = if (ariaTurn?.retryable == true) {
                {
                    app.ariaController.retry(
                        includePage = includeAriaPage,
                        fallbackPage = currentAriaPage,
                    )
                }
            } else {
                null
            },
            onClose = { app.ariaController.forget() },
            onNewChat = { app.ariaController.forget() },
            suggestions = ariaSuggestions,
            onAdd = ariaPage?.let { { showWhatAriaSees = true } },
            onVoice = { launchSystemMic(forAria = true) },
            tray = ariaPage?.let { page ->
                {
                    FluidComposerPagePill(
                        title = page.title,
                        included = includeAriaPage,
                        onIncludedChange = { includeAriaPage = it },
                        onShowContents = { showWhatAriaSees = true },
                        strings = pageContextStrings,
                    )
                }
            },
            onCopy = ariaTurn?.answer?.takeIf { it.isNotBlank() }?.let { answer ->
                {
                    fluidCopyToClipboard(
                        context = context,
                        text = answer,
                        label = "Aria",
                        confirmation = "Risposta copiata",
                    )
                }
            },
            onContinue = if (ariaLastChatId != null && ariaTurn?.finished == true && ariaTurn?.error == null) {
                {
                    app.ariaController.openContinue(
                        onStartActivityForResult = { intent ->
                            runCatching { ariaChatLauncher.launch(intent) }.isSuccess
                        },
                    )
                }
            } else {
                null
            },
            strings = ariaStrings,
        )

        // Conferma a tutto schermo R35 sopra la mappa (ultimo figlio del FluidSweepHost).
        FluidFullScreenConfirmation(
            visible = confirmationTitle != null,
            title = confirmationTitle.orEmpty(),
            subtitle = confirmationSubtitle,
            preset = FluidConfirmationPreset.Success,
            onDismiss = {
                confirmationTitle = null
                confirmationSubtitle = null
            },
            sweepController = sweepController,
            backdrop = backdrop,
        )
    }
}

/**
 * Un recente, con la distanza di ADESSO.
 *
 * Il sottotitolo si salva insieme alla ricerca, e per le fermate contiene la
 * distanza: quindi restava quella di quando l'avevi cercata. Sul telefono,
 * nello stesso istante: "STAZIONE PIAZZA ADUA · Fermata · a 0 m" fra i
 * recenti — misurata mesi fa con la mappa centrata li' sopra — e la stessa
 * fermata a un chilometro e mezzo nell'elenco sotto. La distanza e' l'unica
 * cosa che un recente non puo' ricordare, perche' e' l'unica che dipende da
 * dove sei adesso.
 */
private fun RecentSearches.Entry.toSuggestion(
    riferimento: Pair<Double, Double>?,
    reader: dev.antigravity.fluidtransit.routing.BundleReader?,
): Suggestion {
    val sub = if (kind == "stop") {
        riferimento?.let { (la, lo) ->
            dev.antigravity.fluidtransit.routing.Words.distanceNear(
                dev.antigravity.fluidtransit.routing.BundleReader.haversine(la, lo, lat, lon),
            )?.let { "Fermata · a $it" }
        } ?: "Fermata"
    } else {
        subtitle
    }
    // Lo stesso vale per il colore, e per lo stesso motivo: il salvato e' un
    // ripiego, il bundle di oggi e' la fonte.
    val colore = if (kind == "route") routeColorToday(reader, key, colorRgb) else colorRgb
    return Suggestion(kind, key, title, sub, colore, lat, lon)
}

private fun hhmm(epochSecond: Long): String {
    // Lo zero non e' mezzanotte: e' "non lo so". Per il resto l'orologio e'
    // quello del vocabolario, non una copia locale.
    if (epochSecond <= 0) return "—"
    return dev.antigravity.fluidtransit.routing.Times.hhmm(epochSecond)
}

/**
 * Perche' si chiedono le notifiche: cambia cosa si dice se la risposta e' no.
 */
internal enum class NotifMotivo(private val channelId: String) {
    ROUTINE(TransitNotify.ChannelRoutine.id),
    VIAGGIO(TransitNotify.ChannelNavAlert.id);

    fun canPost(context: Context): Boolean = FluidNotify.get(context).canPost(channelId)

    fun impostazioni(context: Context, perSempre: Boolean): Intent? {
        val notify = FluidNotify.get(context)
        if (notify.notificationsAllowed()) {
            if (notify.canPost(channelId)) return null
            return Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                .putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
        }
        // Per un rifiuto generale non si porta via dall'app chi ha appena
        // avviato il viaggio. La routine, invece, vive del suo avviso.
        if (!perSempre || this != ROUTINE) return null
        return Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    }
}

/**
 * La Posizione di Android e' accesa?
 *
 * E' un interruttore diverso dal permesso dell'app, e si guarda a parte. Se
 * il sistema non risponde si presume acceso: meglio un mirino che prova che
 * un mirino che rifiuta a torto.
 */
private fun posizioneDiSistemaAccesa(context: android.content.Context): Boolean =
    runCatching {
        context.getSystemService(android.location.LocationManager::class.java)?.isLocationEnabled
    }.getOrNull() ?: true

/**
 * I due permessi di posizione, chiesti insieme: e' cosi' che Android 12 mostra
 * la scelta fra precisa e approssimativa. Chiedendo solo FINE, chi voleva
 * l'approssimativa non aveva modo di darla.
 */
private val POSIZIONE = arrayOf(
    Manifest.permission.ACCESS_FINE_LOCATION,
    Manifest.permission.ACCESS_COARSE_LOCATION,
)

/** Una parola da dire al ritorno dalle impostazioni di Android, se e' ancora vera. */
private class RitornoDaImpostazioni(
    val id: String,
    val titolo: String,
    val messaggio: String,
    val motivo: NotifMotivo?,
) : java.io.Serializable
