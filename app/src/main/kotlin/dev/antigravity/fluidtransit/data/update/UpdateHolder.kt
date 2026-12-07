package dev.antigravity.fluidtransit.data.update

import android.content.Context
import dev.antigravity.fluidengine.foundation.AppUpdateInstallState
import dev.antigravity.fluidengine.foundation.AvailableAppUpdate
import dev.antigravity.fluidengine.foundation.UpdateChannel
import dev.antigravity.fluidengine.net.EngineHttp
import dev.antigravity.fluidengine.net.EngineNetworkDefaults
import dev.antigravity.fluidengine.update.AndroidAppUpdateInstaller
import dev.antigravity.fluidengine.update.EngineAppUpdater
import dev.antigravity.fluidengine.update.UpdateSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * L'aggiornamento in-app dal Pampa Store.
 *
 * L'app non passa da uno store che aggiorna da solo: se non se lo chiede lei,
 * una versione nuova resta dov'e'. Il controllo parte all'avvio e si ripete
 * al ritorno in primo piano (con un intervallo, vedi [UpdateCheckPolicy]), in
 * sottofondo, e se trova qualcosa lo dice sulla mappa con una capsula —
 * scelta dell'utente, contro il tenerlo nascosto in Impostazioni.
 *
 * Il canale e' stabile per tutti, con la beta a scelta: chi collauda si
 * aggiorna dallo store invece che via cavo.
 */
class UpdateHolder(
    private val context: Context,
    private val scope: CoroutineScope,
    private val manifestUrl: String,
    private val applicationId: String,
    private val currentVersion: String,
    private val userAgent: String,
    private val isOnline: () -> Boolean = { true },
) {
    private val prefs = context.getSharedPreferences("aggiornamenti", Context.MODE_PRIVATE)

    private val updater = EngineAppUpdater(
        http = EngineHttp(userAgent = userAgent),
        source = UpdateSource(manifestUrl = manifestUrl, applicationId = applicationId),
        installer = AndroidAppUpdateInstaller(context, EngineHttp(userAgent = userAgent)),
    )

    private val coordinator = UpdateCheckCoordinator(
        scope = scope,
        ioDispatcher = Dispatchers.IO,
        isOnline = isOnline,
        channelProvider = { if (beta) UpdateChannel.BETA else UpdateChannel.STABLE },
        awaitNetwork = ::awaitNetwork,
        performCheck = { channel -> updater.check(currentVersion, channel, "") },
    )

    val available: StateFlow<AvailableAppUpdate?> get() = coordinator.available

    private val _install = MutableStateFlow<AppUpdateInstallState?>(null)
    val install: StateFlow<AppUpdateInstallState?> = _install

    val checking: StateFlow<Boolean> get() = coordinator.checking

    /** L'ultimo controllo e' fallito? Serve solo a non mentire in Impostazioni. */
    val lastError: StateFlow<String?> get() = coordinator.lastError

    /** Segui anche le versioni di prova. */
    var beta: Boolean
        get() = prefs.getBoolean("beta", false)
        set(value) {
            prefs.edit().putBoolean("beta", value).apply()
            // Cambiare canale senza ricontrollare lascerebbe a schermo la
            // risposta della domanda precedente.
            check()
        }

    /**
     * La capsula sulla mappa e' stata scacciata. Solo per questa sessione, e
     * non persistita apposta: un'app che si aggiorna da sola non deve poter
     * perdere per sempre un aggiornamento perche' un giorno hai sfiorato
     * "non ora". In Impostazioni resta comunque.
     */
    val capsuleDismissed: StateFlow<Boolean> get() = coordinator.capsuleDismissed

    /** Quando e' finito l'ultimo controllo di questo processo, o null se non ce n'e' ancora stato uno. */
    val lastCheckedAtMillis: Long? get() = coordinator.lastCheckedAtMillis

    /**
     * Ricontrolla solo se e' ora (vedi [UpdateCheckPolicy]): e' quello che si
     * chiama dal ritorno in primo piano e dal ritorno della rete, dove
     * chiamare [check] a ogni occasione sarebbe una richiesta a ogni apertura.
     */
    fun checkIfDue(reteTornata: Boolean = false) {
        if (reteTornata) {
            coordinator.onNetworkReturned(clearInstallError = ::clearInstallError)
        } else {
            coordinator.checkIfDue(clearInstallError = ::clearInstallError)
        }
    }

    fun check() {
        coordinator.check(clearInstallError = ::clearInstallError)
    }

    private fun clearInstallError() {
        // Un'installazione fallita non deve restare scritta sopra un controllo
        // nuovo: la riga in Impostazioni la mostra come "in corso" e nasconde il resto.
        if (_install.value is AppUpdateInstallState.Error) _install.value = null
    }

    /**
     * All'avvio la rete non c'e' ancora: nell'`onCreate` il processo non e' in
     * primo piano e il sistema gliela tiene chiusa per una frazione di
     * secondo. Il controllo partiva li' dentro e moriva su "Unable to
     * resolve host", poi non si ripeteva mai. Si aspetta come fa il download
     * degli orari, con la stessa domanda (`Metered`) e non con le callback
     * di rete, che arrivano anche per una rete ancora bloccata.
     */
    private suspend fun awaitNetwork() {
        val cm = runCatching {
            context.getSystemService(android.net.ConnectivityManager::class.java)
        }.getOrNull() ?: return
        runCatching { dev.antigravity.fluidtransit.data.net.Metered.await(cm) }
    }

    private var installJob: Job? = null

    fun install() {
        val update = available.value ?: return
        // Un'installazione alla volta: il tasto sta sia in Impostazioni sia
        // nella capsula, e due flussi sullo stesso APK si pestano.
        if (installJob?.isActive == true) return
        installJob = scope.launch(Dispatchers.IO) {
            try {
                updater.install(update).collect { _install.value = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Un'eccezione dal flusso dell'installazione lasciava la
                // riga ferma a "Aggiornamento in corso": la si trasforma
                // nell'errore che la riga sa mostrare, col suo "Riprova".
                _install.value = AppUpdateInstallState.Error(e.message.orEmpty())
            }
        }
    }

    /** "Non ora": la capsula sparisce, la voce in Impostazioni resta. */
    fun dismissCapsule() {
        coordinator.dismissCapsule()
    }
}

/**
 * La macchina a stati dei controlli di aggiornamento, pura e testabile sulla JVM.
 *
 * Risolve due casi reali della tenuta offline (2,5 s in `EngineNetwork.steady`):
 * 1. Se la rete ritorna mentre un controllo e' ancora in volo, il segnale viene
 *    memorizzato in `retryPending` sotto [stateLock] e rilanciato appena il
 *    volo fallito termina invece di essere scartato dal guard atomico.
 * 2. Se una micro-caduta piu' corta della tenuta fa fallire la richiesta senza
 *    che `online` scenda mai a `false`, dopo [microDropRetryMs] (appena oltre
 *    la tenuta) si esegue un solo nuovo tentativo se la rete risulta ancora su.
 */
internal class UpdateCheckCoordinator(
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val isOnline: () -> Boolean = { true },
    private val channelProvider: () -> UpdateChannel = { UpdateChannel.STABLE },
    private val awaitNetwork: suspend () -> Unit = {},
    private val performCheck: suspend (UpdateChannel) -> Result<AvailableAppUpdate?>,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val microDropRetryMs: Long = MICRO_DROP_RETRY_MS,
) {
    private val _available = MutableStateFlow<AvailableAppUpdate?>(null)
    val available: StateFlow<AvailableAppUpdate?> = _available

    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError

    private val _capsuleDismissed = MutableStateFlow(false)
    val capsuleDismissed: StateFlow<Boolean> = _capsuleDismissed

    @Volatile
    private var lastCheckAtMs: Long? = null

    @Volatile
    private var lastCheckOk = false

    val lastCheckedAtMillis: Long? get() = lastCheckAtMs

    private val stateLock = Any()
    private var inFlight = false
    private var retryPending = false
    private var microRetryJob: Job? = null

    fun checkIfDue(clearInstallError: () -> Unit = {}) {
        if (UpdateCheckPolicy.due(lastCheckAtMs, lastCheckOk, nowMs())) {
            check(allowMicroRetry = true, clearInstallError = clearInstallError)
        }
    }

    fun onNetworkReturned(clearInstallError: () -> Unit = {}) {
        val shouldStartNow: Boolean
        val allowMicro: Boolean
        synchronized(stateLock) {
            microRetryJob?.cancel()
            microRetryJob = null
            // Se un controllo e' gia' in volo, salviamo il segnale sotto lo
            // stesso lock del `finally`: nessuna finestra aperta tra fine di un
            // giro e inizio di uno nuovo.
            if (inFlight) {
                retryPending = true
                return
            }
            when {
                !lastCheckOk && lastCheckAtMs != null -> {
                    shouldStartNow = true
                    allowMicro = false
                }
                UpdateCheckPolicy.due(lastCheckAtMs, lastCheckOk, nowMs()) -> {
                    shouldStartNow = true
                    allowMicro = true
                }
                else -> {
                    shouldStartNow = false
                    allowMicro = false
                }
            }
            if (shouldStartNow) {
                inFlight = true
                retryPending = false
                _checking.value = true
            }
        }
        if (shouldStartNow) launchCheckLoop(initialAllowMicroRetry = allowMicro, clearInstallError = clearInstallError)
    }

    fun check(
        allowMicroRetry: Boolean = true,
        clearInstallError: () -> Unit = {},
    ) {
        synchronized(stateLock) {
            microRetryJob?.cancel()
            microRetryJob = null
            if (inFlight) return
            inFlight = true
            retryPending = false
            _checking.value = true
        }
        launchCheckLoop(initialAllowMicroRetry = allowMicroRetry, clearInstallError = clearInstallError)
    }

    private fun launchCheckLoop(
        initialAllowMicroRetry: Boolean,
        clearInstallError: () -> Unit,
    ) {
        scope.launch(ioDispatcher) {
            var allowMicro = initialAllowMicroRetry
            while (true) {
                var failed = false
                try {
                    clearInstallError()
                    awaitNetwork()
                    val channel = channelProvider()
                    performCheck(channel)
                        .onSuccess {
                            if (it?.version != _available.value?.version) {
                                _capsuleDismissed.value = false
                            }
                            _available.value = it
                            _lastError.value = null
                            lastCheckOk = true
                        }
                        .onFailure {
                            _lastError.value = it.message.orEmpty()
                            lastCheckOk = false
                            failed = true
                        }
                    lastCheckAtMs = nowMs()
                } catch (e: CancellationException) {
                    synchronized(stateLock) {
                        inFlight = false
                        retryPending = false
                        _checking.value = false
                    }
                    throw e
                } catch (t: Throwable) {
                    _lastError.value = t.message.orEmpty()
                    lastCheckOk = false
                    failed = true
                    lastCheckAtMs = nowMs()
                }
                val continueRetry = synchronized(stateLock) {
                    val pending = retryPending
                    retryPending = false
                    if (pending && failed) {
                        true
                    } else {
                        inFlight = false
                        _checking.value = false
                        if (failed && allowMicro && isOnline()) {
                            scheduleMicroRetryLocked(clearInstallError)
                        }
                        false
                    }
                }
                if (!continueRetry) return@launch
                allowMicro = false
            }
        }
    }

    private fun scheduleMicroRetryLocked(clearInstallError: () -> Unit) {
        microRetryJob?.cancel()
        microRetryJob = scope.launch(ioDispatcher) {
            delay(microDropRetryMs)
            // Se la rete e' ancora su dopo la finestra di tenuta, si trattava
            // di una micro-caduta assorbita da EngineNetwork.steady: riproviamo
            // una sola volta senza aspettare i due minuti di UpdateCheckPolicy.
            if (!lastCheckOk && isOnline()) {
                check(allowMicroRetry = false, clearInstallError = clearInstallError)
            }
        }
    }

    fun dismissCapsule() {
        _capsuleDismissed.value = true
    }

    companion object {
        /** Appena oltre la tenuta di `EngineNetwork.steady` (2,5 s). */
        const val MICRO_DROP_RETRY_MS: Long = EngineNetworkDefaults.OfflineGraceMillis + 500L
    }
}
