package dev.antigravity.fluidtransit.ui.assistant

import android.content.Context
import android.content.Intent
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistClient
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistConsentAnswer
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistConsentState
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistEntry
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistError
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistPage
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistProgress
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistReceipt
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistRequest
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistStatus
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistTask
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistTexts
import dev.antigravity.fluidengine.aiui.aria.FluidAriaState
import dev.antigravity.fluidengine.aiui.aria.FluidAskAriaNote
import dev.antigravity.fluidengine.aiui.aria.FluidAskAriaNoteKind
import dev.antigravity.fluidengine.aiui.aria.FluidAskAriaRequest
import dev.antigravity.fluidengine.aiui.aria.FluidAskAriaTurn
import dev.antigravity.fluidengine.aiui.aria.FluidAskAriaUnavailable
import dev.antigravity.fluidengine.aiui.aria.fluidAskAriaState
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Facciata minima su [AiAssistClient]: in produzione delega al ponte Binder verso PampAI;
 * nei test viene sostituita da un doppio in memoria senza processo esterno.
 */
interface TransitAriaBackend {
    suspend fun check(): AiAssistStatus
    fun ask(request: AiAssistRequest): Flow<AiAssistProgress>
    fun consentIntent(page: Boolean): Intent?
    fun installIntent(): Intent?
    fun openIntent(): Intent?
    fun openChatIntent(chatId: String): Intent?
}

private class AiAssistAriaBackend(private val client: AiAssistClient) : TransitAriaBackend {
    override suspend fun check(): AiAssistStatus = client.check()
    override fun ask(request: AiAssistRequest): Flow<AiAssistProgress> = client.ask(request)
    override fun consentIntent(page: Boolean): Intent? = client.consentIntent(page = page)
    override fun installIntent(): Intent? = client.installIntent()
    override fun openIntent(): Intent? = client.openIntent()
    override fun openChatIntent(chatId: String): Intent? = client.openChatIntent(chatId)
}

/**
 * Richiesta di consenso pendente da aprire tramite l'Activity di PampAI (`StartActivityForResult`).
 *
 * [id] identifica univocamente questo lancio cosi' una ricreazione dell'Activity non puo' aprire
 * una seconda finestra di consenso ne' consumare l'esito di una domanda diversa.
 */
data class PendingAriaConsent(
    val id: String = UUID.randomUUID().toString(),
    val request: FluidAskAriaRequest,
    val page: AiAssistPage?,
    val askPage: Boolean,
    val needsApp: Boolean,
)

/**
 * Esito della chiusura del foglio di consenso di PampAI: se [resendText] non e' nullo, la UI
 * aggiorna l'interruttore della pagina (se indicato da [includePageOverride]) e rilancia la domanda
 * con [resendPage] (la stessa pagina dell'invio originale, oppure `null` se l'utente ha scelto
 * «Senza la pagina»).
 */
data class AriaConsentResolution(
    val resendText: String? = null,
    val resendPage: AiAssistPage? = null,
    val includePageOverride: Boolean? = null,
)

/**
 * Coordinatore di «Chiedi ad Aria» su scope [FluidTransitApp]: sopravvive a rotazioni e cambi
 * scheda senza perdere la risposta in corso ne' i passaggi del ragionamento.
 *
 * Tutto il flusso passa da PampAI (`AiAssistClient`, protocollo 3 con pagina contestuale e tutti
 * i 27 strumenti di Fluid Transit abilitati via [AiAssistRequest.ToolsCaller]). La regola F9.11
 * vale ovunque: **PampAI** e' l'app da installare/aggiornare/aprire, **Aria** e' l'assistente.
 */
class TransitAriaController(
    private val backend: TransitAriaBackend,
    private val scope: CoroutineScope,
) {
    constructor(context: Context, scope: CoroutineScope) : this(
        backend = AiAssistAriaBackend(AiAssistClient(context.applicationContext)),
        scope = scope,
    )

    private val _status = MutableStateFlow<AiAssistStatus?>(null)
    val status: StateFlow<AiAssistStatus?> = _status.asStateFlow()

    private val _turn = MutableStateFlow<FluidAskAriaTurn?>(null)
    val turn: StateFlow<FluidAskAriaTurn?> = _turn.asStateFlow()

    private val _pendingConsent = MutableStateFlow<PendingAriaConsent?>(null)
    val pendingConsent: StateFlow<PendingAriaConsent?> = _pendingConsent.asStateFlow()

    private val _lastChatId = MutableStateFlow<String?>(null)
    val lastChatId: StateFlow<String?> = _lastChatId.asStateFlow()

    private val refreshingStatus = AtomicBoolean(false)
    private val consentLock = Any()
    private var launchedConsentId: String? = null

    /** Quante domande dimenticate, sotto [consentLock]: vedi [ifNotForgotten]. */
    private var forgotten = 0

    // L'uscita da remoto dimentica da un altro thread.
    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var lastRequest: Pair<FluidAskAriaRequest, AiAssistPage?>? = null

    /** Rilegge lo stato di PampAI (`check()`) senza accavallare due verifiche contemporanee. */
    fun refreshStatus() {
        if (!refreshingStatus.compareAndSet(false, true)) return
        scope.launch {
            try {
                _status.value = runCatching { backend.check() }.getOrElse {
                    AiAssistStatus(ready = false, error = AiAssistError(AiAssistError.NotInstalled))
                }
            } finally {
                refreshingStatus.set(false)
            }
        }
    }

    /** Invia una domanda ad Aria con l'eventuale [page] contestuale scelta dall'utente. */
    fun ask(request: FluidAskAriaRequest, page: AiAssistPage?) {
        val text = request.text.trim()
        if (text.isEmpty()) return
        activeJob?.cancel()
        val previousTurn = _turn.value
        val before = synchronized(consentLock) {
            _pendingConsent.value = null
            launchedConsentId = null
            forgotten
        }
        _lastChatId.value = null
        lastRequest = request to page

        val assistRequest = AiAssistRequest(
            task = AiAssistTask.answer(text),
            page = page,
            tools = AiAssistRequest.ToolsCaller,
            language = ITALIAN_TAG,
        )
        activeJob = scope.launch {
            // Vero appena PampAI ha ammesso la domanda (prima emissione senza errore): una revoca
            // successiva del consenso (`AiAssistHost.setPageConsent`) arriva con `admitted == true`
            // o con ricevute/testo gia' emessi e NON deve mai scartare ricevute ne' reinviare
            // automaticamente una scrittura (regola R3).
            var admitted = false
            var last = AiAssistProgress()
            try {
                backend.ask(assistRequest).collect { progress -> ifNotForgotten(before) {
                    last = progress
                    val err = progress.error
                    if (err == null) {
                        admitted = true
                    }
                    if (err?.code == AiAssistError.ConsentRequired) {
                        val preAdmission = !admitted &&
                            progress.text.isEmpty() &&
                            progress.steps.isEmpty() &&
                            progress.receipts.isEmpty() &&
                            progress.retryable
                        if (preAdmission) {
                            // La domanda non e' mai partita: ripristina il turno precedente cosi'
                            // `FluidAskAriaState.release(request.id)` rimette il testo nel campo.
                            _turn.value = previousTurn
                            synchronized(consentLock) {
                                launchedConsentId = null
                                _pendingConsent.value = PendingAriaConsent(
                                    request = request,
                                    page = page,
                                    askPage = AiAssistError.NeedsPage in err.needs || page != null,
                                    needsApp = AiAssistError.NeedsApp in err.needs,
                                )
                            }
                            return@collect
                        }
                        // Revoca a domanda gia' ammessa: conserva ricevute, testo e `progress.retryable`
                        // (falso se un tool ha gia' scritto) senza mai avviare un reinvio automatico.
                        _turn.value = progress.toAskAriaTurn(request)
                        refreshStatus()
                        return@collect
                    }
                    // Il primo stato vuoto del ponte prima di qualsiasi progresso reale viene
                    // coperto dall'invio pendente di `FluidAskAriaState`.
                    if (isEmptyPlaceholder(progress)) return@collect
                    if (progress.chatId != null) _lastChatId.value = progress.chatId
                    _turn.value = progress.toAskAriaTurn(request)
                    if (err != null && err.code in STATUS_REFRESH_ERRORS) {
                        refreshStatus()
                    }
                } }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // L'errore si aggiunge a quello che era arrivato, non lo sostituisce: le ricevute dicono
                // cosa Aria ha gia' fatto, e buttarle riaccendeva «Riprova» su una scrittura avvenuta,
                // cioe' una seconda routine uguale (regola R3).
                ifNotForgotten(before) {
                    _turn.value = last.copy(
                        done = false,
                        status = null,
                        awaitingConfirmation = false,
                        error = last.error ?: AiAssistError(AiAssistError.Failed),
                    ).toAskAriaTurn(request)
                }
            }
        }
    }

    /** Ferma la domanda in corso (tasto «Ferma» o avvio di una nuova chat). */
    fun stop() {
        activeJob?.cancel()
        activeJob = null
        // Tutto insieme: fra leggere e riscrivere, un'uscita da remoto poteva averla gia' dimenticata.
        synchronized(consentLock) {
            _pendingConsent.value = null
            launchedConsentId = null
            val current = _turn.value ?: return
            if (current.finished) return
            _turn.value = if (current.answer.isNotBlank()) {
                current.copy(
                    state = FluidAriaState.Done,
                    status = null,
                    retryable = false,
                )
            } else {
                current.copy(
                    state = FluidAriaState.Error,
                    status = null,
                    error = AiAssistError(AiAssistError.Cancelled).message(ITALIAN_TAG),
                    retryable = false,
                )
            }
        }
    }

    /** Dimentica la domanda corrente (tasto X o «Nuova chat»). */
    fun forget() {
        activeJob?.cancel()
        activeJob = null
        synchronized(consentLock) {
            forgotten++
            _turn.value = null
            _pendingConsent.value = null
            launchedConsentId = null
            _lastChatId.value = null
            lastRequest = null
        }
    }

    /**
     * Annullare un lavoro non ferma cio' che sta gia' scrivendo: una risposta in arrivo in quell'istante
     * rimetteva sullo schermo la domanda appena dimenticata.
     */
    private inline fun ifNotForgotten(before: Int, write: () -> Unit) = synchronized(consentLock) {
        if (forgotten == before) write()
    }

    /**
     * Riprova l'ultima domanda solo quando `turn.retryable` e' vero (regola R3: mai dopo una
     * ricevuta di scrittura fatta o incerta).
     *
     * Rispetta sempre la scelta corrente del chip «Questa pagina» ([includePage]): se l'utente
     * ha escluso la pagina dopo l'errore, questa non parte nemmeno nel «Riprova».
     */
    fun retry(includePage: Boolean = true, fallbackPage: AiAssistPage? = null) {
        val current = _turn.value ?: return
        if (!current.retryable) return
        val prev = lastRequest ?: return
        val pageToSend = if (includePage) (prev.second ?: fallbackPage) else null
        val fresh = FluidAskAriaRequest(id = UUID.randomUUID().toString(), text = prev.first.text)
        ask(fresh, pageToSend)
    }

    /**
     * Prenota in modo idempotente l'apertura dell'Activity di consenso per [consentId].
     *
     * Restituisce l'[Intent] una sola volta per lo stesso [consentId]: se la mappa viene ricreata
     * mentre il foglio di PampAI e' gia' davanti, restituisce `null` e non apre una seconda Activity.
     */
    fun claimConsentLaunch(consentId: String): Intent? {
        val pending = synchronized(consentLock) {
            val current = _pendingConsent.value ?: return null
            if (current.id != consentId || launchedConsentId == consentId) return null
            launchedConsentId = consentId
            current
        }
        val intent = backend.consentIntent(page = pending.askPage)
        if (intent == null) {
            clearPendingConsent(consentId)
        }
        return intent
    }

    /** Annulla la richiesta di consenso pendente senza reinviare. */
    fun clearPendingConsent(consentId: String? = null) {
        synchronized(consentLock) {
            val current = _pendingConsent.value ?: return
            if (consentId == null || current.id == consentId) {
                _pendingConsent.value = null
                launchedConsentId = null
            }
        }
    }

    /**
     * Traduce la scelta restituita da [dev.antigravity.fluidengine.ai.bridge.assist.AiAssistConsent.resultOf]
     * per lo specifico [consentId] lanciato e riallinea lo stato di PampAI.
     */
    fun handleConsentAnswer(
        consentId: String?,
        answer: AiAssistConsentAnswer?,
    ): AriaConsentResolution {
        val pending = synchronized(consentLock) {
            val current = _pendingConsent.value
            if (current == null || (consentId != null && current.id != consentId)) {
                null
            } else {
                _pendingConsent.value = null
                launchedConsentId = null
                current
            }
        }
        refreshStatus()
        if (pending == null || answer == null) return AriaConsentResolution()
        if (answer.app == AiAssistConsentState.Denied) return AriaConsentResolution()
        val appAllowed = answer.app == AiAssistConsentState.Allowed || !pending.needsApp
        if (!appAllowed) return AriaConsentResolution()
        val pageOverride = when {
            !pending.askPage -> null
            answer.page == AiAssistConsentState.Allowed -> true
            answer.page == AiAssistConsentState.Denied -> false
            else -> null
        }
        val resendPage = if (pageOverride == false) null else pending.page
        return AriaConsentResolution(
            resendText = pending.request.text,
            resendPage = resendPage,
            includePageOverride = pageOverride,
        )
    }

    /** Descrive la voce di ingresso in italiano fisso (D-06, F9.11). */
    fun entryFor(status: AiAssistStatus?): AiAssistEntry =
        AiAssistEntry.of(status, language = ITALIAN_TAG)

    /**
     * Stato della goccia spenta ([FluidAskAriaUnavailable]) quando Aria non puo' essere chiamata.
     *
     * Rispetta F9.1b / F9.11b: con `not_authorized` [AiAssistEntry.action] e' sempre `null` e
     * non viene proposta alcuna azione ne' installazione di PampAI.
     */
    fun unavailableFor(
        status: AiAssistStatus?,
        onStartActivity: (Intent) -> Boolean,
        onMissingStore: (String) -> Unit,
    ): FluidAskAriaUnavailable? {
        if (status == null) {
            return FluidAskAriaUnavailable(note = "Controllo Aria…")
        }
        val entry = entryFor(status)
        if (entry.enabled) return null
        val note = entry.note ?: "Aria non è disponibile"
        val action = entry.action
        val onAction = if (action != null && entry.actionLabel != null) {
            {
                runEntryAction(action, onStartActivity, onMissingStore)
                Unit
            }
        } else {
            null
        }
        return FluidAskAriaUnavailable(
            note = note,
            actionLabel = entry.actionLabel.takeIf { onAction != null },
            onAction = onAction,
        )
    }

    /** Esegue l'azione di [AiAssistEntry] (`install`, `update`, `open`). */
    fun runEntryAction(
        action: String,
        onStartActivity: (Intent) -> Boolean,
        onMissingStore: (String) -> Unit,
    ): Boolean = when (action) {
        AiAssistEntry.ActionInstall, AiAssistEntry.ActionUpdate -> {
            val intent = backend.installIntent()
            val opened = intent != null && onStartActivity(intent)
            if (!opened) onMissingStore(AiAssistTexts.installHint(ITALIAN_TAG))
            opened
        }
        AiAssistEntry.ActionOpen -> openPampai(onStartActivity)
        else -> false
    }

    /** Apre PampAI (per aggiungere una chiave o cambiare le impostazioni di Aria). */
    fun openPampai(onStartActivity: (Intent) -> Boolean): Boolean =
        backend.openIntent()?.let(onStartActivity) == true

    /**
     * Vero solo se PampAI ha restituito un `chatId` riprendibile con `openChatIntent`.
     * Su protocollo 3 (`ask()`) `chatId` e' `null`: «Continua in PampAI» non viene mostrato
     * per non portare l'utente sulla home di PampAI senza la conversazione.
     */
    fun canContinue(): Boolean = _lastChatId.value != null

    /** Apre la chat specifica in PampAI tramite `openChatIntent` (`StartActivityForResult`). */
    fun openContinue(onStartActivityForResult: (Intent) -> Boolean): Boolean {
        val chatId = _lastChatId.value ?: return false
        return backend.openChatIntent(chatId)?.let(onStartActivityForResult) == true
    }

    companion object {
        const val ITALIAN_TAG = "it"

        private val STATUS_REFRESH_ERRORS = setOf(
            AiAssistError.NotInstalled,
            AiAssistError.NeedsUpdate,
            AiAssistError.NotAuthorized,
            AiAssistError.NotReady,
        )

        private fun isEmptyPlaceholder(progress: AiAssistProgress): Boolean =
            !progress.finished &&
                progress.text.isEmpty() &&
                progress.status == null &&
                progress.steps.isEmpty() &&
                progress.receipts.isEmpty() &&
                !progress.awaitingConfirmation
    }
}

/**
 * Converte uno stato [AiAssistProgress] del ponte in un [FluidAskAriaTurn] immutabile per
 * `FluidAskAria`, fissando le parole degli errori in italiano (D-06) e preservando la regola
 * R3 su `retryable` e sugli esiti delle ricevute (`Done` / `Uncertain` / `Failed`).
 */
internal fun AiAssistProgress.toAskAriaTurn(request: FluidAskAriaRequest): FluidAskAriaTurn {
    val statusLine = if (awaitingConfirmation) {
        "Aspetto la tua conferma"
    } else {
        status?.line
    }
    val thinking = awaitingConfirmation || (status?.thinking != false)
    return FluidAskAriaTurn(
        id = request.id,
        question = request.text,
        state = fluidAskAriaState(
            finished = finished,
            failed = error != null,
            hasText = text.isNotEmpty(),
            thinking = thinking,
        ),
        status = statusLine,
        answer = text,
        steps = steps,
        workMillis = workMillis,
        notes = receipts.map { receipt ->
            FluidAskAriaNote(
                text = receipt.line,
                kind = when (receipt.outcome) {
                    AiAssistReceipt.OutcomeUncertain -> FluidAskAriaNoteKind.Uncertain
                    AiAssistReceipt.OutcomeFailed -> FluidAskAriaNoteKind.Failed
                    else -> FluidAskAriaNoteKind.Done
                },
            )
        },
        error = error?.message(TransitAriaController.ITALIAN_TAG),
        retryable = retryable,
    )
}
