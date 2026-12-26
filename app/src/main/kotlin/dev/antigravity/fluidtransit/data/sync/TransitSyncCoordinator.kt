package dev.antigravity.fluidtransit.data.sync

import android.content.Context
import androidx.work.WorkManager
import dev.antigravity.fluidengine.account.AccountState
import dev.antigravity.fluidengine.account.backup.BackupFile
import dev.antigravity.fluidengine.account.backup.PampaBackupSource
import dev.antigravity.fluidengine.diagnostics.FluidLog
import dev.antigravity.fluidengine.diagnostics.FluidLogFailure
import dev.antigravity.fluidengine.foundation.FluidLanguage
import dev.antigravity.fluidengine.foundation.SyncStatus
import dev.antigravity.fluidengine.storage.EngineInstallId
import dev.antigravity.fluidengine.sync.FluidSync
import dev.antigravity.fluidengine.sync.FluidSyncWork
import dev.antigravity.fluidengine.sync.InMemorySyncStore
import dev.antigravity.fluidengine.sync.SqliteSyncStore
import dev.antigravity.fluidengine.sync.SyncConfig
import dev.antigravity.fluidengine.sync.SyncEditor
import dev.antigravity.fluidengine.sync.SyncFailure
import dev.antigravity.fluidengine.sync.SyncOverview
import dev.antigravity.fluidengine.sync.SyncPhrases
import dev.antigravity.fluidengine.sync.SyncPullResult
import dev.antigravity.fluidengine.sync.SyncPushBatch
import dev.antigravity.fluidengine.sync.SyncPushResult
import dev.antigravity.fluidengine.sync.SyncRelay
import dev.antigravity.fluidengine.sync.SyncRelayException
import dev.antigravity.fluidengine.sync.SyncReport
import dev.antigravity.fluidengine.sync.SyncScheduler
import dev.antigravity.fluidengine.sync.SyncSealContext
import dev.antigravity.fluidengine.sync.SyncSealException
import dev.antigravity.fluidengine.sync.SyncSealedPayload
import dev.antigravity.fluidengine.sync.SyncSealer
import dev.antigravity.fluidengine.sync.SyncSnapshotRelay
import dev.antigravity.fluidengine.sync.SyncSpace
import dev.antigravity.fluidengine.sync.SyncSpaceId
import dev.antigravity.fluidengine.sync.SyncStore
import dev.antigravity.fluidengine.sync.toSyncStatus
import dev.antigravity.fluidtransit.data.account.PersonalTraces
import dev.antigravity.fluidtransit.data.account.TransitAccountGateway
import dev.antigravity.fluidtransit.data.favorites.Favorites
import dev.antigravity.fluidtransit.data.places.SavedPlaces
import dev.antigravity.fluidtransit.data.routines.Routines
import dev.antigravity.fluidtransit.data.store.Durable
import dev.antigravity.fluidtransit.data.sync.TransitSyncSchema.SpacePlaces
import dev.antigravity.fluidtransit.data.sync.TransitSyncSchema.SpaceRoutes
import dev.antigravity.fluidtransit.data.sync.TransitSyncSchema.SpaceRoutines
import dev.antigravity.fluidtransit.data.sync.TransitSyncSchema.SpaceStops
import dev.antigravity.fluidtransit.data.sync.TransitSyncSchema.writeInactive
import dev.antigravity.fluidtransit.data.sync.TransitSyncSchema.writePlace
import dev.antigravity.fluidtransit.data.sync.TransitSyncSchema.writeRoute
import dev.antigravity.fluidtransit.data.sync.TransitSyncSchema.writeRoutine
import dev.antigravity.fluidtransit.data.sync.TransitSyncSchema.writeStop
import java.io.Closeable
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Coordina la sincronizzazione cifrata E2E (D-03) fra gli archivi locali di
 * Fluid Transit ([Favorites], [SavedPlaces], [Routines]) e [FluidSync].
 *
 * Garanzie strutturali:
 * - **Isolamento tra account:** il proprietario degli archivi locali e' salvato su disco in
 *   `noBackupFilesDir/fluid_sync_owner.json` insieme allo stato della semina iniziale.
 *   Un passaggio da account A ad account B azzera archivi locali, registro SQLite, coda mutazioni
 *   e pavimenti M12 prima di aprire il registro di B.
 *   Motore, relay e sealer sono legati alla coppia `(accountId, generation)`.
 * - **Mutazioni locali durevoli e prive di race con la riconciliazione:** ogni mutazione su
 *   preferiti, posti o routine viene accodata in modo sincrono e durevole su
 *   `fluid_sync_pending.jsonl` e svuotata in `SyncSpace` PRIMA di ogni proiezione remoto -> locale,
 *   cosi' una modifica fatta durante un giro o un istante prima della morte del processo non viene
 *   mai annullata ne' persa al riavvio. Se la coda non si salva, il segno `localDirty` nel file del
 *   proprietario fa riportare gli archivi locali negli spazi al prossimo avvio, prima di ogni giro.
 * - **Un registro ripartito da zero non svuota gli archivi:** Android cancella da se' un database
 *   rovinato, e quello nuovo e' vuoto. Uno spazio si proietta sui file solo dopo aver finito almeno un
 *   giro, e gli elementi che non conosce entrano nel registro invece di uscire dai file
 *   ([adoptUnknownLocalLocked]). Dagli archivi si toglie solo cio' che risulta tolto. L'eccezione e' un
 *   ripristino rimasto a meta', che si annulla: lo dice il segno `applying` nel file del proprietario.
 * - **Uscita da remoto (`onWiped`) senza deadlock e valida anche a processo freddo:** invalida la
 *   generazione e cancella subito i giri in volo prima di prendere `syncMutex` (spezzando ogni
 *   dipendenza circolare col lock di sessione di `PampaAccountClient`), cancella in modo sincrono
 *   i lavori WorkManager ed elimina i file su disco anche quando il motore non era ancora stato aperto.
 */
class TransitSyncCoordinator internal constructor(
    private val gateway: TransitAccountGateway,
    private val favorites: Favorites,
    private val savedPlaces: SavedPlaces,
    private val routines: Routines,
    private val scope: CoroutineScope,
    private val stateDir: File,
    private val engineFactory: (accountId: String, generation: Long, isSessionValid: () -> Boolean) -> ManagedEngine,
    private val deleteDiskArtifacts: (keepVersionFloors: Boolean) -> Unit,
    private val schedulePeriodicWork: () -> Unit,
    private val cancelBackgroundWorkBlocking: () -> Unit,
    private val onRemoteApplied: (RemoteApplySummary) -> Unit = {},
    private val onWipedCleanup: () -> Unit = {},
    /** Solo per l'uscita da remoto: il resto che dice della persona. Falso se non se n'e' andato. */
    private val wipeTraces: suspend () -> Boolean = { true },
    /** Solo per l'uscita da remoto, e per ultimo: le schermate aperte ripartono, e trovano gia' tutto vuoto. */
    private val restartScreens: () -> Unit = {},
) {
    /** Pacchetto motore legato a una specifica sessione `(accountId, generation)`. */
    class ManagedEngine(
        val accountId: String,
        val generation: Long,
        val engine: FluidSync,
        val onClose: () -> Unit = {},
    )

    data class RemoteApplySummary(
        val stopsChanged: Boolean = false,
        val routesChanged: Boolean = false,
        val placesChanged: Boolean = false,
        val routinesChanged: Boolean = false,
        /** Falso se un archivio locale non si e' salvato e mostra ancora lo stato di prima. */
        val saved: Boolean = true,
        /** Il registro ha preso dagli archivi elementi che non conosceva: devono ancora partire. */
        val adopted: Boolean = false,
    ) {
        val anyChanged: Boolean get() = stopsChanged || routesChanged || placesChanged || routinesChanged
    }

    private data class PendingMutation(
        val seq: Long,
        val payload: JSONObject,
    )

    /**
     * [localDirty]: la coda su disco puo' non contenere tutte le modifiche locali, perche' un
     * salvataggio di `fluid_sync_pending.jsonl` non e' riuscito mentre erano solo in memoria.
     *
     * [restored]: gli archivi locali sono quelli di un backup, ancora da riversare negli spazi. Non e'
     * la stessa cosa: qui la coda e' intera e porta modifiche che il backup ha tolto dai file.
     *
     * [applying]: un ripristino sta sostituendo gli archivi e non e' ancora deciso. Chi lo trova all'avvio
     * ha i file a meta', e li rimette come dicono gli spazi prima di ogni altra cosa. Senza, la meta'
     * arrivata dal backup sembrerebbe roba dell'utente che il registro non conosce, ed entrerebbe.
     */
    private data class LocalOwner(
        val accountId: String,
        val seedComplete: Boolean,
        val localDirty: Boolean = false,
        val restored: Boolean = false,
        val applying: Boolean = false,
    )

    private val ownerFile = File(stateDir, SYNC_OWNER_FILE)
    private val pendingOpsFile = File(stateDir, SYNC_PENDING_OPS_FILE)
    private val tracesFile = File(stateDir, SYNC_TRACES_FILE)

    private val engineLock = Any()
    private val ownerLock = Any()
    private val pendingLock = Any()
    private val jobLock = Any()
    private val statusLock = Any()
    private val syncMutex = Mutex()
    private val restoreMutex = Mutex()
    private val generation = AtomicLong(1L)
    private val localMutationSeq = AtomicLong(0L)
    private val opsWake = Channel<Unit>(Channel.CONFLATED)

    private val pendingQueue = ArrayDeque<PendingMutation>()
    private var pendingLoaded = false

    /** Sotto [pendingLock]: l'ultimo salvataggio della coda non e' riuscito. */
    private var pendingLogBroken = false

    /**
     * Il processo precedente e' morto con modifiche che stavano solo in memoria: finche' non
     * sono state riportate dagli archivi locali negli spazi, nessun giro deve proiettare gli
     * spazi sui file locali, o le cancellerebbe.
     */
    @Volatile
    private var recoverLocalOnStart = false

    @Volatile
    private var managed: ManagedEngine? = null

    private var cachedOwner: LocalOwner? = null
    private var ownerLoaded = false

    @Volatile
    private var wiping = false

    @Volatile
    private var restoring = false

    @Volatile
    private var started = false

    private val activeSyncJobs = mutableSetOf<Job>()
    private var periodicWorkGeneration: Long? = null
    private var bgReconcileJob: Job? = null
    private var overviewCollector: Job? = null
    private var opsWorkerJob: Job? = null

    private val _overview = MutableStateFlow(SyncOverview())
    val overview: StateFlow<SyncOverview> = _overview.asStateFlow()

    private val _syncStatus = MutableStateFlow<SyncStatus?>(null)
    val syncStatus: StateFlow<SyncStatus?> = _syncStatus.asStateFlow()

    private val inertSync: FluidSync by lazy {
        FluidSync(
            store = InMemorySyncStore(),
            relay = object : SyncSnapshotRelay {
                override suspend fun pull(space: SyncSpaceId, since: Long, limit: Int): SyncPullResult =
                    throw SyncRelayException(SyncFailure.Rejected("signed_out", "nessun account collegato"))
                override suspend fun pullSnapshot(space: SyncSpaceId, since: Long, limit: Int): SyncPullResult =
                    throw SyncRelayException(SyncFailure.Rejected("signed_out", "nessun account collegato"))
                override suspend fun push(space: SyncSpaceId, batch: SyncPushBatch): SyncPushResult =
                    throw SyncRelayException(SyncFailure.Rejected("signed_out", "nessun account collegato"))
            },
            sealer = object : SyncSealer {
                override suspend fun seal(context: SyncSealContext, plaintext: ByteArray): SyncSealedPayload =
                    throw SyncSealException("nessun account collegato")
                override suspend fun open(context: SyncSealContext, payload: SyncSealedPayload): ByteArray =
                    throw SyncSealException("nessun account collegato")
            },
            node = "inert",
            dispatcher = Dispatchers.IO,
        )
    }

    /**
     * Il motore attivo, usato da `FluidSyncHost` per `FluidSyncWorker` in sottofondo.
     * Espone il database reale SOLO se c'e' un account collegato che coincide con il
     * proprietario locale verificato (mai durante un cambio account A -> B o un wipe).
     */
    val fluidSync: FluidSync
        get() {
            if (wiping || restoring) return inertSync
            val activeId = currentSignedInId() ?: return inertSync
            if (!isOwnerReady(activeId)) return inertSync
            return ensureEngineFor(activeId, generation.get()).engine
        }

    private fun currentSignedInId(): String? =
        (gateway.state.value as? AccountState.SignedIn)?.profile?.id

    private fun readOwner(): LocalOwner? = synchronized(ownerLock) {
        if (!ownerLoaded) {
            cachedOwner = runCatching {
                if (!ownerFile.isFile) return@runCatching null
                val json = JSONObject(ownerFile.readText())
                val accountId = json.optString("accountId").takeIf { it.isNotBlank() } ?: return@runCatching null
                // Un file precedente al flag puo' provenire da una semina interrotta.
                LocalOwner(
                    accountId,
                    seedComplete = json.optBoolean("seedComplete"),
                    localDirty = json.optBoolean("localDirty"),
                    restored = json.optBoolean("restored"),
                    applying = json.optBoolean("applying"),
                )
            }.getOrNull()
            ownerLoaded = true
            recoverLocalOnStart = cachedOwner?.let { it.seedComplete && (it.localDirty || it.restored) } == true
        }
        cachedOwner
    }

    private fun isOwnerReady(accountId: String): Boolean =
        readOwner()?.let { it.accountId == accountId && it.seedComplete && !it.applying } == true &&
            !recoverLocalOnStart

    private fun isCurrentSession(holder: ManagedEngine): Boolean =
        !wiping && generation.get() == holder.generation && currentSignedInId() == holder.accountId

    /**
     * L'unico punto che racconta un giro alle schermate. Lo chiamano in due, l'osservatore e la fine
     * del giro, da thread diversi: ognuno scriveva lo stato letto per conto suo, e l'ultimo a
     * scrivere poteva essere il piu' vecchio. Si vedeva «in corso» a giro finito, o lo stato di un
     * account appena uscito.
     */
    private fun publishStatus(holder: ManagedEngine) = synchronized(statusLock) {
        if (isCurrentSession(holder) && holder.accountId.isNotEmpty()) {
            val now = holder.engine.overview.value
            _overview.value = now
            _syncStatus.value = now.toSyncStatus(
                phrases = SyncPhrases.of(FluidLanguage.Italian),
                label = TransitSyncSchema::spaceLabelItalian,
            )
        } else if (currentSignedInId() == null) {
            _syncStatus.value = null
        }
    }

    private fun clearStatus() = synchronized(statusLock) { _syncStatus.value = null }

    private fun writeOwner(
        accountId: String,
        seedComplete: Boolean,
        localDirty: Boolean = false,
        restored: Boolean = false,
        applying: Boolean = false,
    ): Boolean =
        synchronized(ownerLock) {
            val json = JSONObject().put("accountId", accountId).put("seedComplete", seedComplete)
            if (localDirty) json.put("localDirty", true)
            if (restored) json.put("restored", true)
            if (applying) json.put("applying", true)
            if (!Durable.write(ownerFile, json.toString())) {
                FluidLog.warn("sync", "salvataggio del proprietario locale fallito")
                return@synchronized false
            }
            cachedOwner = LocalOwner(accountId, seedComplete, localDirty, restored, applying)
            ownerLoaded = true
            true
        }

    /**
     * Mette o toglie su disco i segni di [LocalOwner], tutti in una scrittura. Servono solo a semina finita:
     * prima, la semina riversa comunque negli spazi tutto quello che c'e' negli archivi locali.
     * Falso se il segno andava cambiato e non si e' salvato.
     */
    private fun markOwner(
        localDirty: Boolean,
        restored: Boolean,
        applying: Boolean = false,
    ): Boolean = synchronized(ownerLock) {
        val owner = readOwner() ?: return true
        if (!owner.seedComplete) return true
        if (owner.localDirty == localDirty && owner.restored == restored && owner.applying == applying) return true
        writeOwner(owner.accountId, seedComplete = true, localDirty = localDirty, restored = restored, applying = applying)
    }

    private fun markLocalDirty(dirty: Boolean): Boolean =
        synchronized(ownerLock) {
            val owner = readOwner()
            markOwner(localDirty = dirty, restored = owner?.restored == true, applying = owner?.applying == true)
        }

    private fun clearOwner() {
        synchronized(ownerLock) {
            cachedOwner = null
            ownerLoaded = true
            recoverLocalOnStart = false
            runCatching { ownerFile.delete() }
        }
    }

    private fun ensureEngineFor(accountId: String, gen: Long): ManagedEngine = synchronized(engineLock) {
        val current = managed
        if (current != null && current.accountId == accountId && current.generation == gen) {
            return current
        }
        closeEngineLocked()
        val created = engineFactory(accountId, gen) {
            !wiping && generation.get() == gen && currentSignedInId() == accountId &&
                readOwner()?.accountId == accountId && accountId.isNotEmpty()
        }
        managed = created
        attachEngineObservers(created)
        created
    }

    private fun closeEngineLocked() {
        overviewCollector?.cancel()
        overviewCollector = null
        managed?.onClose?.invoke()
        managed = null
    }

    private fun attachEngineObservers(holder: ManagedEngine) {
        overviewCollector?.cancel()
        overviewCollector = scope.launch {
            var lastReconciledAt: Long? = null
            holder.engine.overview.collect { ov ->
                if (wiping || generation.get() != holder.generation) return@collect
                publishStatus(holder)
                // Se `FluidSyncWorker` ha completato un giro in sottofondo nello stesso
                // processo, svuota eventuali mutazioni locali in coda e riallinea gli archivi.
                val successAt = ov.lastSuccessMillis
                if (!restoring && !ov.syncing && successAt != null && successAt != lastReconciledAt &&
                    currentSignedInId() == holder.accountId && holder.accountId.isNotEmpty()
                ) {
                    lastReconciledAt = successAt
                    val job = scope.launch(Dispatchers.IO) {
                        syncMutex.withLock {
                            if (restoring || !isCurrentSession(holder) || managed !== holder || !isOwnerReady(holder.accountId)) {
                                return@withLock
                            }
                            val summary = reconcileSpacesToLocalLocked(holder)
                            if (summary.anyChanged) onRemoteApplied(summary)
                        }
                    }
                    synchronized(jobLock) { bgReconcileJob = job }
                }
            }
        }
    }

    fun start() {
        if (started) return
        started = true
        loadPendingOpsIfNeeded()

        favorites.onMutation = { m -> recordPendingOp(encodeFavMutation(m)) }
        savedPlaces.onMutation = { m -> recordPendingOp(encodePlaceMutation(m)) }
        routines.onMutation = { m -> recordPendingOp(encodeRoutineMutation(m)) }
        gateway.onWiped {
            handleRemoteWipe()
        }

        launchOpsWorker()
        if (tracesFile.isFile) scope.launch(Dispatchers.IO) { forgetTraces() }

        // Osserva l'account: gestisce primo accesso, riavvio stesso account e cambio account A -> B.
        scope.launch(Dispatchers.IO) {
            gateway.state.collect { state ->
                when (state) {
                    is AccountState.SignedIn -> {
                        if (wiping) return@collect
                        syncNow()
                    }
                    else -> clearStatus()
                }
            }
        }
    }

    private fun launchOpsWorker() {
        opsWorkerJob?.cancel()
        opsWorkerJob = scope.launch(Dispatchers.IO) {
            for (@Suppress("UNUSED_VARIABLE") tick in opsWake) {
                if (wiping) continue
                val accountId = currentSignedInId() ?: continue
                if (!isOwnerReady(accountId)) continue
                syncMutex.withLock {
                    if (wiping || currentSignedInId() != accountId || !isOwnerReady(accountId)) return@withLock
                    val holder = ensureEngineFor(accountId, generation.get())
                    drainPendingOpsLocked(holder.engine)
                }
            }
        }
    }

    /** Attende che tutte le mutazioni locali durevoli siano state riversate in `SyncSpace`. */
    suspend fun flushLocalMutations() = withContext(Dispatchers.IO) {
        val accountId = currentSignedInId() ?: return@withContext
        syncMutex.withLock {
            if (wiping || currentSignedInId() != accountId) return@withLock
            val holder = prepareAccountSessionLocked(accountId) ?: return@withLock
            drainPendingOpsLocked(holder.engine)
        }
    }

    /** Mentre si leggono i file, il cambio di account e il wipe attendono lo stesso lock. */
    internal suspend fun collectBackupFiles(accountId: String, source: PampaBackupSource): List<BackupFile>? =
        syncMutex.withLock {
            if (restoring) return@withLock null
            val holder = prepareAccountSessionLocked(accountId) ?: return@withLock null
            if (!isCurrentSession(holder) || !isOwnerReady(accountId)) return@withLock null
            // Gli archivi devono dire quello che dicono gli spazi: un ripristino annullato a disco
            // pieno puo' averli lasciati a meta', e un backup fatto adesso lo renderebbe definitivo.
            // Uno spazio che non ha mai finito un giro non ha niente da dire, e resta il file.
            val summary = reconcileSpacesToLocalLocked(holder)
            if (summary.anyChanged) onRemoteApplied(summary)
            if (!summary.saved) return@withLock null
            source.collect().takeIf { isCurrentSession(holder) }
        }

    /**
     * Esegue un giro completo protetto da generazione di sessione e mutazioni durevoli:
     * prepara/verifica il proprietario dell'account, applica le mutazioni locali pendenti,
     * esegue `syncAll()`, riapplica eventuali mutazioni arrivate DURANTE il giro prima di
     * riconciliare gli archivi locali (impedendo sovrascritture) e rilancia un giro breve se
     * sono arrivate modifiche a meta' sincronizzazione.
     */
    suspend fun syncNow(): SyncReport? {
        if (wiping) return null
        val accountId = currentSignedInId() ?: run {
            clearStatus()
            return null
        }
        return runTrackedSync { syncNowInternal(accountId) }
    }

    private suspend fun <T> runTrackedSync(block: suspend () -> T): T? {
        val job = scope.async(Dispatchers.IO, start = CoroutineStart.LAZY) { block() }
        synchronized(jobLock) { activeSyncJobs += job }
        return try {
            job.await()
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            null
        } finally {
            job.cancel()
            synchronized(jobLock) { activeSyncJobs -= job }
        }
    }

    private suspend fun syncNowInternal(accountId: String): SyncReport? {
        return try {
            syncMutex.withLock {
                if (wiping || restoring || currentSignedInId() != accountId) {
                    return@withLock null
                }
                val holder = prepareAccountSessionLocked(accountId) ?: return@withLock null
                val engine = holder.engine
                drainPendingOpsLocked(engine)

                val seqBeforeSync = localMutationSeq.get()
                var report = try {
                    engine.syncAll()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    FluidLog.warn("sync", "giro fallito: ${FluidLogFailure.describe(e)}")
                    return@withLock null
                }

                if (!isCurrentSession(holder)) {
                    return@withLock null
                }

                // Drena eventuali mutazioni locali arrivate DURANTE la chiamata di rete PRIMA
                // di proiettare gli spazi sui file locali: nessuna modifica appena fatta si perde.
                val summary = reconcileSpacesToLocalLocked(holder)
                if (summary.anyChanged) {
                    onRemoteApplied(summary)
                }

                // Se l'utente ha modificato qualcosa mentre il giro era in volo, o il registro ha appena preso
                // dagli archivi cio' che non conosceva, lo spinge subito.
                if ((localMutationSeq.get() > seqBeforeSync || summary.adopted) && report.failure == null &&
                    isCurrentSession(holder)
                ) {
                    val followUp = runCatching { engine.syncAll() }.getOrNull()
                    if (followUp != null) {
                        report = followUp
                        val summary2 = reconcileSpacesToLocalLocked(holder)
                        if (summary2.anyChanged) onRemoteApplied(summary2)
                    }
                }

                publishStatus(holder)
                if (report.failure == null) {
                    FluidLog.event("sync", "sincronizzazione completata")
                } else {
                    FluidLog.warn("sync", "sincronizzazione con esito non completo")
                }
                report
            }
        } catch (_: CancellationException) {
            null
        }
    }

    /**
     * Aggiorna il registro prima di sostituirlo con il backup, cosi' anche i record
     * presenti solo sul relay vengono disattivati. Il giro e' tracciato e `onWiped`
     * puo' cancellarlo prima di attendere `syncMutex`.
     */
    suspend fun restoreUnderLock(
        expectedAccountId: String,
        applyBackup: suspend () -> Unit,
        afterRestore: suspend () -> Unit = {},
    ): Boolean = withContext(Dispatchers.IO) {
        restoreMutex.withLock {
            if (wiping || currentSignedInId() != expectedAccountId) return@withLock false
            restoring = true
            val restoreGeneration = generation.incrementAndGet()
            var unfinished: Exception? = null
            val applied = try {
                cancelInFlightJobs()
                runCatching { cancelBackgroundWorkBlocking() }
                runTrackedSync { restoreBackupLocked(expectedAccountId, restoreGeneration, applyBackup) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Il ripristino era gia' deciso e si e' fermato riversando gli spazi: lo finisce il giro
                // qui sotto. Lasciarlo al prossimo avvio terrebbe ferma la sincronizzazione fino ad allora.
                if (!recoverLocalOnStart) throw e
                unfinished = e
                true
            } finally {
                restoring = false
                schedulePeriodicWorkFor(expectedAccountId, generation.get())
            }
            if (applied != true || wiping || currentSignedInId() != expectedAccountId) return@withLock false
            syncNow()
            if (wiping || currentSignedInId() != expectedAccountId) return@withLock false
            unfinished?.let { if (recoverLocalOnStart) throw it }
            afterRestore()
            true
        }
    }

    private suspend fun restoreBackupLocked(
        accountId: String,
        restoreGeneration: Long,
        applyBackup: suspend () -> Unit,
    ): Boolean = syncMutex.withLock {
        if (generation.get() != restoreGeneration) return@withLock false
        val holder = prepareAccountSessionLocked(accountId) ?: return@withLock false
        val engine = holder.engine
        // Le modifiche non ancora sincronizzate entrano negli spazi: se il ripristino non riesce e'
        // da li' che si torna indietro. Quelle fatte da qui in poi restano in coda, e si
        // riapplicano sopra il backup.
        drainPendingOpsLocked(engine)
        val refresh = engine.syncAll()
        if (!isCurrentSession(holder)) return@withLock false
        refresh.failure?.let { throw SyncRelayException(it) }
        if (refresh.spaces.any { it.unreadable.isNotEmpty() }) {
            throw SyncRelayException(SyncFailure.Rejected("unreadable"))
        }
        // Se il ripristino si annulla, gli archivi tornano come dicono gli spazi: prima devono sapere
        // tutto. Con un registro ripartito da zero, annullare toglierebbe cio' che non era mai partito.
        adoptUnknownLocalLocked(engine, settledSpacesLocked(engine))

        // Un segno rimasto da prima farebbe vincere i file anche a meta' ripristino, e senza [applying]
        // un processo ucciso a meta' non saprebbe di doverlo annullare: se il proprietario o la coda non
        // si salvano non si comincia nemmeno.
        val ready = synchronized(pendingLock) {
            !pendingLogBroken && markOwner(localDirty = false, restored = false, applying = true)
        }
        if (!ready) throw LocalStoreWriteException(SYNC_OWNER_FILE)
        try {
            applyBackup()
            // Da qui il ripristino e' deciso. Fino a questa scrittura gli spazi sono quelli di prima, e
            // un processo ucciso a meta' riparte e li riproietta sui file, cioe' annulla tutto. Dopo,
            // il prossimo avvio riporta i file negli spazi, cioe' lo finisce. I due segni si scambiano
            // in una scrittura sola: fra l'uno e l'altro non c'e' un istante senza.
            recoverLocalOnStart = true
            val marked = synchronized(pendingLock) { markOwner(localDirty = pendingLogBroken, restored = true) }
            if (!marked) throw LocalStoreWriteException(SYNC_OWNER_FILE)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            recoverLocalOnStart = false
            // Se neanche l'annullamento si salva il segno resta, e ci riprova chi apre la sessione dopo;
            // nel frattempo nessun giro e nessun backup parte da archivi a meta'.
            runCatching { undoRestoreLocked(holder) }.onFailure(e::addSuppressed)
            throw e
        }
        writeLocalStateToSpacesLocked(engine, onlyDiverging = false)
        recoverLocalOnStart = false
        synchronized(pendingLock) { markOwner(localDirty = pendingLogBroken, restored = false) }
        true
    }

    /** Rimette gli archivi come dicono gli spazi e toglie il segno. Falso se qualcosa non si e' salvato. */
    private suspend fun undoRestoreLocked(holder: ManagedEngine): Boolean {
        val undone = reconcileSpacesToLocalLocked(holder, adoptUnknown = false)
        if (undone.anyChanged) onRemoteApplied(undone)
        if (!undone.saved || !isCurrentSession(holder)) return false
        return synchronized(pendingLock) { markOwner(localDirty = pendingLogBroken, restored = false) }
    }

    private fun schedulePeriodicWorkFor(accountId: String, gen: Long) {
        synchronized(jobLock) {
            if (restoring || wiping || generation.get() != gen || periodicWorkGeneration == gen ||
                currentSignedInId() != accountId || !isOwnerReady(accountId)
            ) return
            runCatching { schedulePeriodicWork() }.onSuccess { periodicWorkGeneration = gen }
        }
    }

    /**
     * Pulizia completa su uscita da remoto (`PampaAccount.onWiped`):
     * 1. Invalida la generazione e cancella subito ogni giro in volo PRIMA di prendere `syncMutex`
     *    (evita il deadlock AB-BA con `PampaAccountClient.sessionLock`).
     * 2. Ferma i lavori WorkManager in modo sincrono.
     * 3. Cancella preferiti, posti, routine, coda mutazioni, file proprietario e TUTTI i file
     *    su disco (`fluid_sync.db`, `-wal`, `-shm`, `fluid_sync_versions.json`, impronta backup)
     *    anche a processo freddo quando `managed == null`.
     *
     * Lancia se un archivio non si svuota: e' cosi' che l'engine lo sa, tiene l'uscita in sospeso e richiama
     * questa funzione piu' tardi. Tornando in silenzio l'uscita risultava finita, e i dati restavano per
     * sempre sul telefono perso. Per tutto il resto non lancia: vedi [forgetTraces].
     */
    suspend fun handleRemoteWipe() = withContext(Dispatchers.IO) {
        wiping = true
        generation.incrementAndGet()
        cancelInFlightJobs()
        runCatching { cancelBackgroundWorkBlocking() }
        var emptied = false
        try {
            syncMutex.withLock {
                // Il proprietario si dimentica solo a archivi vuoti: senza, il prossimo account
                // prenderebbe per suoi i dati rimasti. Con, li trova intestati a un altro e li svuota.
                emptied = listOf(favorites.wipe(), savedPlaces.wipe(), routines.wipe()).all { it }
                clearPendingOps()
                if (emptied) clearOwner()
                synchronized(engineLock) { closeEngineLocked() }
                deleteDiskArtifacts(false)
                synchronized(statusLock) {
                    _overview.value = SyncOverview()
                    _syncStatus.value = null
                }
                forgetTraces()
            }
        } finally {
            wiping = false
        }
        launchOpsWorker()
        try {
            onWipedCleanup()
        } finally {
            restartScreens()
        }
        if (!emptied) {
            FluidLog.warn("sync", "uscita da remoto non finita: un archivio non si svuota")
            throw LocalStoreWriteException("uscita da remoto")
        }
        FluidLog.event("sync", "archivi svuotati su uscita da remoto")
    }

    /**
     * Le tracce ci riprovano per conto loro, al prossimo avvio, e non tengono in sospeso l'uscita. L'engine,
     * a cui si dice che non e' finita, rifa' la pulizia da capo: per una tessera della mappa che non si
     * cancella se ne andrebbero anche i preferiti messi nel frattempo da chi usa il telefono adesso.
     */
    private suspend fun forgetTraces() {
        // Il segno si mette prima: chi muore a meta' lo ritrova.
        runCatching { tracesFile.createNewFile() }
        if (wipeTraces()) {
            runCatching { tracesFile.delete() }
        } else {
            FluidLog.warn("sync", "uscita da remoto: qualche traccia non si cancella, si riprova al prossimo avvio")
        }
    }

    private fun cancelInFlightJobs() {
        synchronized(jobLock) {
            activeSyncJobs.forEach { it.cancel() }
            activeSyncJobs.clear()
            bgReconcileJob?.cancel()
            bgReconcileJob = null
        }
    }

    /**
     * Garantisce isolamento stretto fra account prima di aprire o usare gli spazi:
     * - proprietario assente (`null`): primo accesso su dati puramente locali -> li adotta e semina;
     * - stesso proprietario: riprende la semina se non era stata completata;
     * - proprietario diverso (`owner != accountId`, cambio A -> B): svuota archivi locali e disco
     *   prima di aprire il motore per B, evitando qualsiasi travaso fra account.
     */
    private suspend fun prepareAccountSessionLocked(accountId: String): ManagedEngine? {
        if (wiping || currentSignedInId() != accountId) return null
        val owner = readOwner()
        val holder = if (owner != null && owner.accountId != accountId) {
            // Cambio account A -> B: azzera i dati locali di A prima di collegare B.
            val nextGen = generation.incrementAndGet()
            runCatching { cancelBackgroundWorkBlocking() }
            synchronized(engineLock) { closeEngineLocked() }
            if (!favorites.clear() || !savedPlaces.clear() || !routines.clear()) {
                FluidLog.warn("sync", "pulizia degli archivi dopo il cambio di account fallita")
                return null
            }
            clearPendingOps()
            // Le versioni gia' viste restano: se A torna su questo telefono, il server non deve
            // potergli ripresentare come nuova una riga vecchia.
            deleteDiskArtifacts(true)
            if (!writeOwner(accountId, seedComplete = true)) return null
            recoverLocalOnStart = false
            onWipedCleanup()
            ensureEngineFor(accountId, nextGen)
        } else {
            if (owner == null && !writeOwner(accountId, seedComplete = false)) return null
            val current = ensureEngineFor(accountId, generation.get())
            if (owner?.seedComplete != true) {
                seedLocalIntoSpacesLocked(current.engine)
                if (!isCurrentSession(current) || !writeOwner(accountId, seedComplete = true)) return null
                // Una modifica arrivata dopo la lettura degli archivi, con la coda rotta, sta solo in
                // memoria: il proprietario appena riscritto nasce senza segno, quindi va rimesso.
                synchronized(pendingLock) { if (pendingLogBroken) markLocalDirty(true) }
            } else if (owner.applying) {
                // Viene prima di ogni altro segno: finche' i file sono a meta' non hanno niente da dire.
                if (!undoRestoreLocked(current)) return null
                recoverLocalOnStart = false
                FluidLog.event("sync", "ripristino interrotto annullato")
            } else if (recoverLocalOnStart && readOwner()?.restored == true) {
                // Un ripristino deciso e non finito. L'ordine e' il contrario di quello qui sotto: la coda
                // e' piu' nuova dei file, perche' porta cio' che l'utente ha fatto mentre il ripristino
                // aspettava la rete, e il backup l'ha tolto dagli archivi. Rigiocata prima, quella stella
                // sarebbe entrata negli spazi e subito spenta, con la coda ormai vuota. Per questo il
                // segno si toglie prima di toccarla: chi riparte da qui la trova ancora intera.
                writeLocalStateToSpacesLocked(current.engine, onlyDiverging = true)
                if (!isCurrentSession(current)) return null
                val cleared = synchronized(pendingLock) { markOwner(localDirty = pendingLogBroken, restored = false) }
                if (!cleared) return null
                recoverLocalOnStart = false
                drainPendingOpsLocked(current.engine)
                FluidLog.event("sync", "ripristino interrotto completato")
            } else if (recoverLocalOnStart) {
                // Le modifiche rimaste fuori dalla coda vivono solo negli archivi locali: prima si
                // rigioca la coda salvata (piu' vecchia), poi gli archivi locali vincono dove
                // divergono dagli spazi. Al contrario, una stella tolta tornerebbe dalla coda.
                // Il limite: senza una base comune fra file locali e registro, una modifica remota
                // scaricata ma non ancora proiettata quando il processo e' morto perde contro i
                // file locali. Serve che le due cose capitino insieme, e si sceglie di non perdere
                // il gesto dell'utente su questo telefono.
                drainPendingOpsLocked(current.engine)
                writeLocalStateToSpacesLocked(current.engine, onlyDiverging = true)
                if (!isCurrentSession(current)) return null
                recoverLocalOnStart = false
                synchronized(pendingLock) { if (!pendingLogBroken) markLocalDirty(false) }
                FluidLog.event("sync", "modifiche locali non accodate riportate negli spazi")
            }
            current
        }
        // `syncAll` scarica solo gli spazi aperti o gia' nel registro. Dopo un cambio di account il
        // registro e' nuovo e non ne ha: il giro diceva "riuscito" senza aver chiesto niente, e i dati
        // del nuovo account arrivavano solo a quello dopo.
        TransitSyncSchema.AllSpaces.forEach { holder.engine.space(it) }
        schedulePeriodicWorkFor(holder.accountId, holder.generation)
        return holder
    }

    // --------------------------------------------------------- Coda durevole mutazioni locali

    private fun shouldRecordLocalMutation(): Boolean =
        !wiping && (currentSignedInId() != null || readOwner() != null)

    private fun loadPendingOpsIfNeeded() {
        synchronized(pendingLock) {
            if (pendingLoaded) return
            pendingLoaded = true
            if (!pendingOpsFile.isFile) return
            val lines = runCatching { pendingOpsFile.readLines(Charsets.UTF_8) }.getOrNull()
            var lost = lines == null
            for (line in lines.orEmpty()) {
                val trimmed = line.trim()
                if (trimmed.isEmpty()) continue
                val obj = runCatching { JSONObject(trimmed) }.getOrNull()
                if (obj == null) {
                    lost = true
                    continue
                }
                val seq = obj.optLong("seq", localMutationSeq.incrementAndGet())
                if (seq > localMutationSeq.get()) localMutationSeq.set(seq)
                pendingQueue.addLast(PendingMutation(seq, obj))
            }
            if (lost) {
                // Il prossimo salvataggio riscrive la coda senza le righe perse: quelle modifiche
                // restano solo negli archivi locali, come dopo una coda non salvata.
                FluidLog.warn("sync", "coda delle modifiche locali in parte illeggibile")
                markLocalDirty(true)
                if (readOwner()?.seedComplete == true) recoverLocalOnStart = true
            }
        }
    }

    private fun recordPendingOp(payload: JSONObject) {
        if (!shouldRecordLocalMutation()) return
        synchronized(pendingLock) {
            loadPendingOpsIfNeeded()
            val seq = localMutationSeq.incrementAndGet()
            payload.put("seq", seq)
            pendingQueue.addLast(PendingMutation(seq, payload))
            persistPendingOpsLocked()
        }
        opsWake.trySend(Unit)
    }

    private fun clearPendingOps() {
        synchronized(pendingLock) {
            pendingQueue.clear()
            pendingLoaded = true
            persistPendingOpsLocked()
        }
    }

    /**
     * Se la coda non arriva su disco (disco pieno), le modifiche restano solo in memoria e negli
     * archivi locali: un processo ucciso prima di riversarle negli spazi le perderebbe alla prima
     * riconciliazione, che proietta sui file locali gli spazi rimasti indietro. Il segno su disco
     * dice al prossimo avvio di riportare prima gli archivi locali negli spazi; si toglie appena
     * la coda torna a salvarsi, perche' a quel punto ogni modifica e' nel file o gia' negli spazi.
     * Se non si scrive nemmeno il segno, `cachedOwner` resta senza e il prossimo tentativo di
     * salvare la coda (nuova modifica o giro del worker) lo riprova.
     */
    private fun persistPendingOpsLocked() {
        val saved = runCatching {
            if (pendingQueue.isEmpty()) {
                pendingOpsFile.delete() || !pendingOpsFile.exists()
            } else {
                stateDir.mkdirs()
                val text = buildString {
                    for (entry in pendingQueue) {
                        append(entry.payload.toString())
                        append('\n')
                    }
                }
                Durable.write(pendingOpsFile, text)
            }
        }.getOrDefault(false)
        if (!saved) {
            if (!pendingLogBroken) FluidLog.warn("sync", "coda delle modifiche locali non salvata su disco")
            pendingLogBroken = true
            markLocalDirty(true)
        } else if (pendingLogBroken) {
            pendingLogBroken = false
            if (!recoverLocalOnStart) markLocalDirty(false)
        }
    }

    private suspend fun drainPendingOpsLocked(engine: FluidSync) {
        loadPendingOpsIfNeeded()
        while (true) {
            val batch = synchronized(pendingLock) {
                // Una coda che non si era salvata ci riprova a ogni giro, anche se e' gia' vuota:
                // e' il salvataggio riuscito a togliere il segno `localDirty`.
                pendingQueue.toList().also { if (it.isEmpty() && pendingLogBroken) persistPendingOpsLocked() }
            }
            if (batch.isEmpty()) return
            for (item in batch) {
                applyPendingOpToSpace(engine, item.payload)
            }
            val lastSeq = batch.last().seq
            synchronized(pendingLock) {
                while (pendingQueue.isNotEmpty() && pendingQueue.first().seq <= lastSeq) {
                    pendingQueue.removeFirst()
                }
                persistPendingOpsLocked()
            }
        }
    }

    private fun encodeFavMutation(m: Favorites.Mutation): JSONObject = when (m) {
        is Favorites.Mutation.StopAdded -> JSONObject()
            .put("op", "stop_add")
            .put("h", m.stop.idHashHex)
            .put("n", m.stop.name)
        is Favorites.Mutation.StopRemoved -> JSONObject()
            .put("op", "stop_remove")
            .put("h", m.idHashHex)
        is Favorites.Mutation.RouteAdded -> JSONObject()
            .put("op", "route_add")
            .put("h", m.route.idHashHex)
            .put("n", m.route.shortName)
            .put("c", m.route.colorRgb)
        is Favorites.Mutation.RouteRemoved -> JSONObject()
            .put("op", "route_remove")
            .put("h", m.idHashHex)
    }

    private fun encodePlaceMutation(m: SavedPlaces.Mutation): JSONObject = when (m) {
        is SavedPlaces.Mutation.Added -> JSONObject()
            .put("op", "place_upsert")
            .put("id", m.entry.id)
            .put("label", m.entry.label)
            .put("lat", m.entry.lat)
            .put("lon", m.entry.lon)
        is SavedPlaces.Mutation.Restored -> JSONObject()
            .put("op", "place_upsert")
            .put("id", m.entry.id)
            .put("label", m.entry.label)
            .put("lat", m.entry.lat)
            .put("lon", m.entry.lon)
        is SavedPlaces.Mutation.Removed -> JSONObject()
            .put("op", "place_remove")
            .put("id", m.entry.id)
            .put("label", m.entry.label)
    }

    private fun encodeRoutineMutation(m: Routines.Mutation): JSONObject = when (m) {
        is Routines.Mutation.Upserted -> JSONObject()
            .put("op", "routine_upsert")
            .put("id", m.routine.id)
            .put("label", m.routine.label)
            .put("fromLat", m.routine.fromLat)
            .put("fromLon", m.routine.fromLon)
            .put("toLat", m.routine.toLat)
            .put("toLon", m.routine.toLon)
            .put("toName", m.routine.toName)
            .put("days", JSONArray().apply { m.routine.days.sorted().forEach { put(it) } })
            .put("anchor", m.routine.anchor)
            .put("anchorMinutes", m.routine.anchorMinutes)
            .put("enabled", m.routine.enabled)
        is Routines.Mutation.Removed -> JSONObject()
            .put("op", "routine_remove")
            .put("id", m.id)
    }

    private suspend fun applyPendingOpToSpace(engine: FluidSync, obj: JSONObject) {
        when (obj.optString("op")) {
            "stop_add" -> {
                val id = TransitSyncSchema.stopRecordId(obj.optString("h")) ?: return
                val stop = Favorites.Stop(obj.optString("h"), obj.optString("n"))
                engine.space(SpaceStops).edit(id) { writeStop(stop) }
            }
            "stop_remove" -> {
                val id = TransitSyncSchema.stopRecordId(obj.optString("h")) ?: return
                engine.space(SpaceStops).edit(id) { writeInactive() }
            }
            "route_add" -> {
                val id = TransitSyncSchema.routeRecordId(obj.optString("h")) ?: return
                val route = Favorites.Route(obj.optString("h"), obj.optString("n"), obj.optInt("c"))
                engine.space(SpaceRoutes).edit(id) { writeRoute(route) }
            }
            "route_remove" -> {
                val id = TransitSyncSchema.routeRecordId(obj.optString("h")) ?: return
                engine.space(SpaceRoutes).edit(id) { writeInactive() }
            }
            "place_upsert" -> {
                val entry = SavedPlaces.Entry(
                    id = obj.optLong("id"),
                    label = obj.optString("label"),
                    lat = obj.optDouble("lat"),
                    lon = obj.optDouble("lon"),
                )
                val recordId = TransitSyncSchema.placeRecordIdForLabel(entry.label)
                engine.space(SpacePlaces).edit(recordId) { writePlace(entry) }
            }
            "place_remove" -> {
                val label = obj.optString("label")
                val space = engine.space(SpacePlaces).also { it.load() }
                val canonicalId = TransitSyncSchema.placeRecordIdForLabel(label)
                space.edit(canonicalId) { writeInactive() }
                // Disattiva anche eventuali record legacy con la stessa etichetta normalizzata.
                val targetNorm = TransitSyncSchema.normalizePlaceLabel(label)
                for ((recId, doc) in space.state.value.records) {
                    if (recId != canonicalId && doc.bool("active") == true) {
                        val recLabel = doc.text("label")?.let(TransitSyncSchema::normalizePlaceLabel)
                        if (recLabel == targetNorm) {
                            space.edit(recId) { writeInactive() }
                        }
                    }
                }
            }
            "routine_upsert" -> {
                val daysArr = obj.optJSONArray("days")
                val days = if (daysArr != null) {
                    (0 until daysArr.length()).mapNotNull { i -> daysArr.optInt(i, -1).takeIf { it in 1..7 } }.toSet()
                } else {
                    emptySet()
                }
                val r = Routines.Routine(
                    id = obj.optLong("id"),
                    label = obj.optString("label"),
                    fromLat = obj.optDouble("fromLat"),
                    fromLon = obj.optDouble("fromLon"),
                    toLat = obj.optDouble("toLat"),
                    toLon = obj.optDouble("toLon"),
                    toName = obj.optString("toName"),
                    days = days,
                    anchor = obj.optString("anchor", "arrive"),
                    anchorMinutes = obj.optInt("anchorMinutes"),
                    enabled = obj.optBoolean("enabled", true),
                )
                engine.space(SpaceRoutines).edit(TransitSyncSchema.routineRecordId(r.id)) { writeRoutine(r) }
            }
            "routine_remove" -> {
                val id = obj.optLong("id")
                engine.space(SpaceRoutines).edit(TransitSyncSchema.routineRecordId(id)) { writeInactive() }
            }
        }
    }

    // --------------------------------------------------------- Semina & Riconciliazione

    /**
     * Semina solo gli elementi locali non ancora presenti nel registro `SyncSpace`
     * durante l'adozione iniziale dell'archivio locale, anche dopo un riavvio.
     */
    private suspend fun seedLocalIntoSpacesLocked(engine: FluidSync) {
        for (id in TransitSyncSchema.AllSpaces) seedLocalIntoSpaceLocked(engine, id)
    }

    /**
     * Scrive in uno spazio gli elementi locali che lo spazio non conosce. Uno spento o cancellato e'
     * conosciuto, e non torna. Vero se ha scritto qualcosa.
     */
    private suspend fun seedLocalIntoSpaceLocked(engine: FluidSync, spaceId: SyncSpaceId): Boolean {
        val space = engine.space(spaceId).also { it.load() }
        var wrote = false
        suspend fun seed(recordId: String, write: SyncEditor.() -> Unit) {
            // Quasi sempre basta la copia in memoria; dal disco si leggono le sole cancellazioni.
            if (recordId in space.state.value.records || space.document(recordId) != null) return
            if (space.edit(recordId, write)) wrote = true
        }
        when (spaceId) {
            SpaceStops -> for (stop in favorites.stops()) {
                TransitSyncSchema.stopRecordId(stop.idHashHex)?.let { seed(it) { writeStop(stop) } }
            }
            SpaceRoutes -> for (route in favorites.routes()) {
                TransitSyncSchema.routeRecordId(route.idHashHex)?.let { seed(it) { writeRoute(route) } }
            }
            SpacePlaces -> {
                // Un'etichetta esiste una volta sola, e un record vecchio puo' averla sotto un altro nome.
                val known = space.state.value.records.values
                    .mapNotNullTo(HashSet()) { it.text("label")?.let(TransitSyncSchema::normalizePlaceLabel) }
                for (place in savedPlaces.load()) {
                    if (TransitSyncSchema.normalizePlaceLabel(place.label) in known) continue
                    seed(TransitSyncSchema.placeRecordIdForLabel(place.label)) { writePlace(place) }
                }
            }
            SpaceRoutines -> for (routine in routines.list()) {
                seed(TransitSyncSchema.routineRecordId(routine.id)) { writeRoutine(routine) }
            }
        }
        return wrote
    }

    /**
     * Gli spazi che possono parlare per gli archivi locali: quelli che hanno finito almeno un giro.
     * Prima, un elemento che manca vuol dire solo che non e' ancora arrivato.
     *
     * Un giro fallito DOPO uno riuscito non toglie la parola allo spazio. Cio' che ha gia' scaricato e'
     * vero, e tenerlo fuori dai file avrebbe un prezzo: se poi la coda non si salva, al riavvio gli
     * archivi vincono ([writeLocalStateToSpacesLocked]) e spegnerebbero ovunque le novita' degli altri
     * telefoni che qui non si erano mai viste.
     */
    private suspend fun settledSpacesLocked(engine: FluidSync): Set<SyncSpaceId> =
        TransitSyncSchema.AllSpaces.filterTo(HashSet()) { id ->
            engine.space(id).also { it.load() }.state.value.lastSuccessMillis != null
        }

    /**
     * Cio' che c'e' negli archivi e uno spazio non conosce entra nello spazio, invece di uscire dai file.
     *
     * Capita quando il registro riparte da zero senza che nessuno lo chieda: rovinato, Android lo cancella
     * e ne apre uno vuoto, mentre il proprietario dice ancora «semina finita». Il server ridava solo cio'
     * che era gia' partito, e il resto usciva dai preferiti in silenzio. Capiterebbe anche se le righe le
     * perdesse il server: l'engine le toglie dal registro senza lasciare traccia.
     *
     * Non fa rinascere niente, perche' togliere qui non cancella mai: spegne (`active = false`), e uno
     * spento lo spazio lo conosce. L'unico modo di avere nei file un estraneo e' un ripristino rimasto a
     * meta', e quello si annulla prima di arrivare qui ([undoRestoreLocked]).
     */
    private suspend fun adoptUnknownLocalLocked(engine: FluidSync, spaces: Set<SyncSpaceId>): Boolean {
        var adopted = false
        for (id in spaces) if (seedLocalIntoSpaceLocked(engine, id)) adopted = true
        if (adopted) FluidLog.event("sync", "elementi locali riportati in un registro che non li conosceva")
        return adopted
    }

    /**
     * Allinea gli spazi agli archivi locali: scrive i record locali e disattiva quelli attivi che
     * in locale non ci sono piu'. Dopo un ripristino ([onlyDiverging] falso) riscrive tutto, cosi'
     * il backup vince anche sulle modifiche remote non ancora scaricate. Dopo una coda persa
     * ([onlyDiverging] vero) tocca solo i record che differiscono: gli altri sono gia' giusti, e
     * un timbro nuovo li farebbe vincere su una modifica fatta nel frattempo su un altro telefono.
     */
    private suspend fun writeLocalStateToSpacesLocked(engine: FluidSync, onlyDiverging: Boolean) {
        val stopsSpace = engine.space(SpaceStops).also { it.load() }
        val stopRecords = stopsSpace.state.value.records
        val localStopIds = favorites.stops().mapNotNull { s ->
            TransitSyncSchema.stopRecordId(s.idHashHex)?.also { id ->
                val synced = stopRecords[id]?.let { TransitSyncSchema.readStop(id, it) }
                if (!onlyDiverging || synced?.name != s.name) stopsSpace.edit(id) { writeStop(s) }
            }
        }.toSet()
        for ((id, doc) in stopRecords) {
            if (id !in localStopIds && doc.bool("active") == true) {
                stopsSpace.edit(id) { writeInactive() }
            }
        }

        val routesSpace = engine.space(SpaceRoutes).also { it.load() }
        val routeRecords = routesSpace.state.value.records
        val localRouteIds = favorites.routes().mapNotNull { r ->
            TransitSyncSchema.routeRecordId(r.idHashHex)?.also { id ->
                val synced = routeRecords[id]?.let { TransitSyncSchema.readRoute(id, it) }
                val same = synced != null && synced.shortName == r.shortName && synced.colorRgb == r.colorRgb
                if (!onlyDiverging || !same) routesSpace.edit(id) { writeRoute(r) }
            }
        }.toSet()
        for ((id, doc) in routeRecords) {
            if (id !in localRouteIds && doc.bool("active") == true) {
                routesSpace.edit(id) { writeInactive() }
            }
        }

        val placesSpace = engine.space(SpacePlaces).also { it.load() }
        val placeRecords = placesSpace.state.value.records
        val localPlaceIds = savedPlaces.load().map { p ->
            TransitSyncSchema.placeRecordIdForLabel(p.label).also { id ->
                val synced = placeRecords[id]?.let { TransitSyncSchema.readPlace(it) }
                if (!onlyDiverging || synced == null || placeSig(synced) != placeSig(p)) {
                    placesSpace.edit(id) { writePlace(p) }
                }
            }
        }.toSet()
        for ((id, doc) in placeRecords) {
            if (id !in localPlaceIds && doc.bool("active") == true) {
                placesSpace.edit(id) { writeInactive() }
            }
        }

        val routinesSpace = engine.space(SpaceRoutines).also { it.load() }
        val routineRecords = routinesSpace.state.value.records
        val localRoutines = routines.list()
        val localById = localRoutines.associateBy { it.id }
        val localRoutineIds = localRoutines.map { r ->
            TransitSyncSchema.routineRecordId(r.id).also { id ->
                val synced = routineRecords[id]?.let { TransitSyncSchema.readRoutine(it, localById) }
                if (!onlyDiverging || synced == null || routineSig(synced) != routineSig(r)) {
                    routinesSpace.edit(id) { writeRoutine(r) }
                }
            }
        }.toSet()
        for ((id, doc) in routineRecords) {
            if (id !in localRoutineIds && doc.bool("active") == true) {
                routinesSpace.edit(id) { writeInactive() }
            }
        }
    }

    /**
     * Porta sui file locali quello che dicono gli spazi, solo per quelli che possono parlare
     * ([settledSpacesLocked]). Con [adoptUnknown] falso gli archivi tornano esattamente come gli spazi:
     * serve ad annullare un ripristino.
     */
    private suspend fun reconcileSpacesToLocalLocked(
        holder: ManagedEngine,
        adoptUnknown: Boolean = true,
    ): RemoteApplySummary {
        val engine = holder.engine
        val settled = settledSpacesLocked(engine)
        var adopted = false

        while (isCurrentSession(holder)) {
            drainPendingOpsLocked(engine)
            if (adoptUnknown && adoptUnknownLocalLocked(engine, settled)) adopted = true
            val syncedPlaces = if (SpacePlaces in settled) readDistinctPlaces(engine.space(SpacePlaces)) else null

            // Le mutazioni accodano l'operazione prima di rilasciare il monitor
            // del proprio archivio. Se ne e' arrivata una, drenala e rileggi gli
            // spazi fuori dai monitor prima di sostituire i file locali.
            synchronized(favorites) {
                synchronized(savedPlaces) {
                    synchronized(routines) {
                        if (!isCurrentSession(holder)) return RemoteApplySummary(adopted = adopted)
                        if (synchronized(pendingLock) { pendingQueue.isEmpty() }) {
                            return applySpaceSnapshots(engine, settled, syncedPlaces).copy(adopted = adopted)
                        }
                    }
                }
            }
        }
        return RemoteApplySummary(adopted = adopted)
    }

    private suspend fun readDistinctPlaces(placesSpace: SyncSpace): List<SavedPlaces.Entry> {
        // Disattiva eventuali duplicati legacy nel registro se esistono due record attivi con la stessa etichetta.
        val activePlaces = placesSpace.state.value.records.entries
            .mapNotNull { (recId, doc) -> TransitSyncSchema.readPlace(doc)?.let { Triple(recId, doc.latestStamp, it) } }
            .sortedByDescending { it.second }
        val seenPlaceLabels = HashSet<String>()
        return buildList {
            for ((recId, _, entry) in activePlaces) {
                val norm = TransitSyncSchema.normalizePlaceLabel(entry.label)
                if (seenPlaceLabels.add(norm)) {
                    add(entry)
                } else {
                    placesSpace.edit(recId) { writeInactive() }
                }
            }
        }.sortedBy { it.id }
    }

    /** Uno spazio fuori da [settled] non cambia il suo archivio; [placesFromSpace] e' `null` per lo stesso motivo. */
    private fun applySpaceSnapshots(
        engine: FluidSync,
        settled: Set<SyncSpaceId>,
        placesFromSpace: List<SavedPlaces.Entry>?,
    ): RemoteApplySummary {
        val currentStops = favorites.stops()
        val currentRoutes = favorites.routes()
        val syncedStops = if (SpaceStops !in settled) currentStops else {
            engine.space(SpaceStops).state.value.records.entries
                .mapNotNull { (id, doc) -> TransitSyncSchema.readStop(id, doc) }
                .sortedBy { it.idHashHex }
        }
        val syncedRoutes = if (SpaceRoutes !in settled) currentRoutes else {
            engine.space(SpaceRoutes).state.value.records.entries
                .mapNotNull { (id, doc) -> TransitSyncSchema.readRoute(id, doc) }
                .sortedBy { it.idHashHex }
        }

        var saved = true
        val stopsChanged = !stopsEqual(currentStops, syncedStops)
        val routesChanged = !routesEqual(currentRoutes, syncedRoutes)
        if (stopsChanged || routesChanged) {
            val orderedStops = preserveOrder(currentStops, syncedStops) { it.idHashHex }
            val orderedRoutes = preserveOrder(currentRoutes, syncedRoutes) { it.idHashHex }
            saved = favorites.replaceAll(orderedStops, orderedRoutes)
        }

        val currentPlaces = savedPlaces.load()
        val syncedPlaces = placesFromSpace ?: currentPlaces
        val placesChanged = !placesEqual(currentPlaces, syncedPlaces)
        if (placesChanged) {
            saved = savedPlaces.replaceAll(syncedPlaces) && saved
        }

        val currentRoutines = routines.list()
        val localById = currentRoutines.associateBy { it.id }
        val syncedRoutines = if (SpaceRoutines !in settled) currentRoutines else {
            engine.space(SpaceRoutines).state.value.records.values
                .mapNotNull { doc -> TransitSyncSchema.readRoutine(doc, localById) }
                .sortedBy { it.id }
        }
        val routinesChanged = !routinesEqual(currentRoutines, syncedRoutines)
        if (routinesChanged) {
            saved = routines.replaceAll(syncedRoutines) && saved
        }

        return RemoteApplySummary(
            stopsChanged = stopsChanged,
            routesChanged = routesChanged,
            placesChanged = placesChanged,
            routinesChanged = routinesChanged,
            saved = saved,
        )
    }

    private fun <T> preserveOrder(existing: List<T>, incoming: List<T>, key: (T) -> String): List<T> {
        val byKey = incoming.associateBy(key)
        val kept = existing.mapNotNull { byKey[key(it)] }
        val seen = kept.mapTo(HashSet(), key)
        return kept + incoming.filter { key(it) !in seen }
    }

    private fun stopsEqual(a: List<Favorites.Stop>, b: List<Favorites.Stop>): Boolean =
        a.associate { it.idHashHex to it.name } == b.associate { it.idHashHex to it.name }

    private fun routesEqual(a: List<Favorites.Route>, b: List<Favorites.Route>): Boolean =
        a.associate { it.idHashHex to (it.shortName to it.colorRgb) } ==
            b.associate { it.idHashHex to (it.shortName to it.colorRgb) }

    private fun placeSig(p: SavedPlaces.Entry) = listOf(p.id, p.label, p.lat, p.lon)

    private fun placesEqual(a: List<SavedPlaces.Entry>, b: List<SavedPlaces.Entry>): Boolean =
        a.associate { it.id to placeSig(it) } == b.associate { it.id to placeSig(it) }

    private fun routineSig(r: Routines.Routine) = listOf(
        r.label, r.fromLat, r.fromLon, r.toLat, r.toLon, r.toName,
        r.days, r.anchor, r.anchorMinutes, r.enabled,
    )

    private fun routinesEqual(a: List<Routines.Routine>, b: List<Routines.Routine>): Boolean =
        a.associate { it.id to routineSig(it) } == b.associate { it.id to routineSig(it) }

    companion object {
        internal const val SYNC_DB_NAME = "fluid_sync.db"
        internal const val SYNC_VERSIONS_FILE = "fluid_sync_versions.json"
        internal const val SYNC_OWNER_FILE = "fluid_sync_owner.json"
        internal const val SYNC_PENDING_OPS_FILE = "fluid_sync_pending.jsonl"
        internal const val BACKUP_FINGERPRINT_FILE = "fluid_backup_fingerprint.txt"

        /** C'e' solo se dopo un'uscita da remoto resta qualche traccia da cancellare. */
        internal const val SYNC_TRACES_FILE = "fluid_traces_pending"

        /**
         * Le modifiche per invio. Il server ne accetta 40 e rifiuta l'invio intero se sono di piu';
         * l'engine di serie ne manda 100. Chi aveva piu' di 40 elementi da spedire in una raccolta
         * rimandava per sempre lo stesso invio rifiutato, e non sincronizzava piu' niente.
         */
        private const val PUSH_BATCH = 40

        /** Dieci invii da 40: un giro porta 400 elementi, quanti ne portava con quattro da 100. */
        private const val PUSH_ROUNDS = 10

        /** Il motore come lo usa l'app. Le prove passano di qui: la misura dell'invio e' quella vera. */
        internal fun openEngine(
            store: SyncStore,
            relay: SyncRelay,
            sealer: SyncSealer,
            node: String,
            dispatcher: CoroutineDispatcher = Dispatchers.IO,
            scheduler: SyncScheduler = SyncScheduler.None,
        ): FluidSync = FluidSync(
            store = store,
            relay = relay,
            sealer = sealer,
            node = node,
            dispatcher = dispatcher,
            config = SyncConfig(pushBatchSize = PUSH_BATCH, maxPushRounds = PUSH_ROUNDS),
            scheduler = scheduler,
        )

        /**
         * Toglie dal disco tutto cio' che la sincronizzazione ci ha scritto. Con [keepVersionFloors]
         * restano solo le versioni gia' viste (`M12`), che sono divise per account: serve al cambio
         * di account, mentre l'uscita da remoto cancella anche quelle. Il proprietario non e' qui:
         * lo toglie o lo riscrive solo chi ha prima svuotato gli archivi.
         */
        fun deleteSyncDiskFiles(dir: File, keepVersionFloors: Boolean = false) {
            val names = listOf(
                SYNC_DB_NAME,
                "$SYNC_DB_NAME-wal",
                "$SYNC_DB_NAME-shm",
                SYNC_PENDING_OPS_FILE,
                BACKUP_FINGERPRINT_FILE,
            )
            for (name in names) {
                runCatching { File(dir, name).delete() }
            }
            if (!keepVersionFloors) {
                runCatching { PampaAppSyncSealer.deleteVersions(File(dir, SYNC_VERSIONS_FILE)) }
            }
        }

        fun create(
            context: Context,
            gateway: TransitAccountGateway,
            favorites: Favorites,
            savedPlaces: SavedPlaces,
            routines: Routines,
            scope: CoroutineScope,
            onRemoteApplied: (RemoteApplySummary) -> Unit = {},
            onWipedCleanup: () -> Unit = {},
        ): TransitSyncCoordinator {
            val app = context.applicationContext
            val dir = app.noBackupFilesDir
            val versionsFile = File(dir, SYNC_VERSIONS_FILE)
            return TransitSyncCoordinator(
                gateway = gateway,
                favorites = favorites,
                savedPlaces = savedPlaces,
                routines = routines,
                scope = scope,
                stateDir = dir,
                engineFactory = { accountId, gen, isSessionValid ->
                    val sealer = PampaAppSyncSealer(
                        gateway = gateway,
                        versionStoreFile = versionsFile,
                        sessionAccountId = accountId,
                        isSessionValid = isSessionValid,
                    )
                    val relay = PampaAppSyncRelay(
                        gateway = gateway,
                        sessionAccountId = accountId,
                        isSessionValid = isSessionValid,
                    )
                    val store = SqliteSyncStore(app, SYNC_DB_NAME)
                    val engine = openEngine(
                        store = store,
                        relay = relay,
                        sealer = sealer,
                        node = EngineInstallId.get(app),
                        scheduler = FluidSyncWork.scheduler(app),
                    )
                    ManagedEngine(
                        accountId = accountId,
                        generation = gen,
                        engine = engine,
                        onClose = {
                            runCatching { (store as Closeable).close() }
                        },
                    )
                },
                deleteDiskArtifacts = { keepVersionFloors -> deleteSyncDiskFiles(dir, keepVersionFloors) },
                schedulePeriodicWork = { FluidSyncWork.schedulePeriodic(app) },
                cancelBackgroundWorkBlocking = {
                    runCatching {
                        val wm = WorkManager.getInstance(app)
                        wm.cancelUniqueWork(FluidSyncWork.UniqueName).result.get(2, TimeUnit.SECONDS)
                        wm.cancelUniqueWork(FluidSyncWork.PeriodicName).result.get(2, TimeUnit.SECONDS)
                    }
                },
                onRemoteApplied = onRemoteApplied,
                onWipedCleanup = onWipedCleanup,
                wipeTraces = { PersonalTraces.clear(app) },
                restartScreens = { PersonalTraces.restartScreens(app) },
            )
        }
    }
}
