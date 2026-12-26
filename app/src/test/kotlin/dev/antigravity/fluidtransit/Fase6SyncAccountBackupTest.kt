package dev.antigravity.fluidtransit

import android.content.Intent
import dev.antigravity.fluidengine.account.AccountProfile
import dev.antigravity.fluidengine.account.AccountState
import dev.antigravity.fluidengine.account.AppKeyResult
import dev.antigravity.fluidengine.account.BackupInfo
import dev.antigravity.fluidengine.account.KeyPurpose
import dev.antigravity.fluidengine.account.Place
import dev.antigravity.fluidengine.account.PlacesAccess
import dev.antigravity.fluidengine.account.PlacesResult
import dev.antigravity.fluidengine.account.TokenResult
import dev.antigravity.fluidengine.account.backup.BackupFile
import dev.antigravity.fluidengine.account.backup.BackupPackage
import dev.antigravity.fluidengine.account.backup.PampaBackupFormat
import dev.antigravity.fluidengine.foundation.SyncState
import dev.antigravity.fluidengine.sync.InMemorySyncStore
import dev.antigravity.fluidengine.sync.MemorySyncRelay
import dev.antigravity.fluidengine.sync.SyncFailure
import dev.antigravity.fluidengine.sync.SyncPullResult
import dev.antigravity.fluidengine.sync.SyncPushBatch
import dev.antigravity.fluidengine.sync.SyncPushChange
import dev.antigravity.fluidengine.sync.SyncPushResult
import dev.antigravity.fluidengine.sync.SyncRelay
import dev.antigravity.fluidengine.sync.SyncRelayException
import dev.antigravity.fluidengine.sync.SyncSealContext
import dev.antigravity.fluidengine.sync.SyncSealException
import dev.antigravity.fluidengine.sync.SyncSealedPayload
import dev.antigravity.fluidengine.sync.SyncSpaceId
import dev.antigravity.fluidengine.sync.SyncStore
import dev.antigravity.fluidengine.sync.SyncStoreTransaction
import dev.antigravity.fluidengine.sync.SyncStoredRecord
import dev.antigravity.fluidengine.sync.testing.FakeSyncRelay
import dev.antigravity.fluidtransit.data.account.AccountPlaceSave
import dev.antigravity.fluidtransit.data.account.TransitAccountGateway
import dev.antigravity.fluidtransit.data.account.TransitSharedPlaces
import dev.antigravity.fluidtransit.data.account.mergePlacesWithShared
import dev.antigravity.fluidtransit.data.account.offersAccountSave
import dev.antigravity.fluidtransit.data.ai.assistantPlaces
import dev.antigravity.fluidtransit.data.diagnostics.TransitDiagnosticSnapshot
import dev.antigravity.fluidtransit.data.diagnostics.buildTransitDiagnosticReport
import dev.antigravity.fluidtransit.data.favorites.Favorites
import dev.antigravity.fluidtransit.data.nav.TravelMode
import dev.antigravity.fluidtransit.data.places.SavedPlaces
import dev.antigravity.fluidtransit.data.routines.Routines
import dev.antigravity.fluidtransit.data.sync.LocalStoreWriteException
import dev.antigravity.fluidtransit.data.sync.PampaAppSyncRelay
import dev.antigravity.fluidtransit.data.sync.PampaAppSyncSealer
import dev.antigravity.fluidtransit.data.sync.TransitBackupManager
import dev.antigravity.fluidtransit.data.sync.TransitBackupSource
import dev.antigravity.fluidtransit.data.sync.TransitSyncCoordinator
import dev.antigravity.fluidtransit.data.sync.TransitSyncSchema
import dev.antigravity.fluidtransit.data.sync.TransitSyncSchema.writePlace
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Prove JVM della Fase 6 (D-03, D-04 e regressioni dei rilievi):
 * - convergenza E2E fra due dispositivi su tutte e 4 le raccolte (fermate, linee, posti, routine),
 *   inclusi ri-stella dopo rimozione e assenza di testo in chiaro sul relay;
 * - isolamento stretto fra account A -> B (anche a cavallo di un riavvio) e session-pinning;
 * - mutazioni locali durante `syncNow()` e log durevole anti-perdita a processo riavviato;
 * - convergenza di posti omonimi ("Casa") creati offline su due dispositivi, rimozione senza
 *   resurrezione e ripristino Undo;
 * - integrita' K4, anti-rollback M12 serializzato, fallimento su errore disco e rifiuto di
 *   tombstone in chiaro (`unexpected_tombstone`);
 * - uscita da remoto `onWiped`: assenza di deadlock AB-BA con `sessionLock` e pulizia disco
 *   anche a processo freddo (`managed == null`);
 * - `TransitBackupManager` + `TransitBackupSource` + `PampaBackupFormat` su `MockWebServer`
 *   con ripristino coordinato sotto `syncMutex`;
 * - fusione luoghi locali + luoghi condivisi `PampaAccount.places` e revoca immediata;
 * - report diagnostico «Stato trasporti» senza dati personali.
 */
class Fase6SyncAccountBackupTest {

    private val profileA = AccountProfile(
        id = "acc_alessio_1",
        displayName = "Alessio",
        initials = "AL",
        recovery = true,
    )

    private val profileB = AccountProfile(
        id = "acc_elena_2",
        displayName = "Elena",
        initials = "EL",
        recovery = true,
    )

    private val appKeyEpoch1 = ByteArray(32) { (it * 13 + 7).toByte() }
    private val appKeyEpoch2 = ByteArray(32) { (it * 17 + 11).toByte() }
    private val appKeyB = ByteArray(32) { (it * 23 + 3).toByte() }
    private val backupKey = ByteArray(32) { (it * 29 + 5).toByte() }

    private class FakeAccountGateway(
        initialState: AccountState = AccountState.NoStore,
        var tokenResult: TokenResult = TokenResult.Ok("tok_sync_test", Long.MAX_VALUE),
        var appKeyResult: AppKeyResult = AppKeyResult.NoStore,
        var access: PlacesAccess = PlacesAccess.NO_STORE,
        var backups: List<BackupInfo> = emptyList(),
        override val packageName: String = "dev.antigravity.fluidtransit",
        var tokenHook: (suspend () -> TokenResult)? = null,
    ) : TransitAccountGateway {
        override val state = MutableStateFlow(initialState)
        override val accountVisible = MutableStateFlow(true)
        val placesFlow = MutableStateFlow<PlacesResult>(PlacesResult.NoStore)
        val wipeHandlers = mutableListOf<suspend () -> Unit>()

        override suspend fun refresh(): AccountState = state.value
        override suspend fun token(audience: String, scopes: Set<String>): TokenResult =
            tokenHook?.invoke() ?: tokenResult
        override suspend fun appKey(purpose: KeyPurpose): AppKeyResult = appKeyResult
        override suspend fun availableBackups(): List<BackupInfo> = backups
        override fun places(): Flow<PlacesResult> = placesFlow
        var accessHook: (suspend () -> Unit)? = null
        override suspend fun placesAccess(): PlacesAccess {
            accessHook?.invoke()
            return access
        }
        val written = mutableListOf<Place>()
        var putHook: ((Place) -> PlacesResult)? = null
        override suspend fun putPlace(place: Place): PlacesResult {
            written += place
            putHook?.let { return it(place) }
            val before = (placesFlow.value as? PlacesResult.Ok)?.places.orEmpty()
            return PlacesResult.Ok(before.filter { it.id != place.id } + place, canWrite = true)
        }
        override fun placesRequestIntent(write: Boolean): Intent? = null
        override fun storeIntent(section: String): Intent? = null
        override fun onWiped(handler: suspend () -> Unit) {
            wipeHandlers += handler
        }
    }

    private fun tempDir(prefix: String): File = Files.createTempDirectory(prefix).toFile()

    private class ObservedSyncStore(
        private val backing: SyncStore,
        private val beforeWrite: (String, SyncStoredRecord) -> Unit,
    ) : SyncStore {
        override fun <T> transaction(block: SyncStoreTransaction.() -> T): T = backing.transaction {
            val tx = this
            val observed = object : SyncStoreTransaction by tx {
                override fun putRecord(space: String, record: SyncStoredRecord) {
                    beforeWrite(space, record)
                    tx.putRecord(space, record)
                }
            }
            observed.block()
        }
    }

    /** Come il database vero: cancellato, del registro non resta niente, nemmeno i nomi degli spazi. */
    private class ErasableStore : SyncStore {
        private var backing: SyncStore = InMemorySyncStore()
        override fun <T> transaction(block: SyncStoreTransaction.() -> T): T = backing.transaction(block)
        fun erase() {
            backing = InMemorySyncStore()
        }
    }

    private class DeviceRig(
        val dir: File,
        val node: String,
        val gateway: FakeAccountGateway,
        val relay: SyncRelay,
        val scope: CoroutineScope,
        val store: SyncStore = InMemorySyncStore(),
        wipeTraces: suspend () -> Boolean = { true },
        restartScreens: () -> Unit = {},
    ) {
        val favorites = Favorites(File(dir, "favorites.json"))
        val savedPlaces = SavedPlaces(File(dir, "saved-places.json"))
        val routines = Routines(File(dir, "routines.json"))
        val versionFile = File(dir, TransitSyncCoordinator.SYNC_VERSIONS_FILE)
        val periodicWorkScheduled = MutableStateFlow(false)
        var lastRemoteSummary: TransitSyncCoordinator.RemoteApplySummary? = null
        var onRemote: () -> Unit = {}
        var wipedCallbackCount = 0

        val coordinator = TransitSyncCoordinator(
            gateway = gateway,
            favorites = favorites,
            savedPlaces = savedPlaces,
            routines = routines,
            scope = scope,
            stateDir = dir,
            engineFactory = { accountId, gen, isSessionValid ->
                val sealer = PampaAppSyncSealer(
                    gateway = gateway,
                    versionStoreFile = versionFile,
                    sessionAccountId = accountId,
                    isSessionValid = isSessionValid,
                )
                val engine = TransitSyncCoordinator.openEngine(
                    store = store,
                    relay = relay,
                    sealer = sealer,
                    node = node,
                    dispatcher = Dispatchers.Unconfined,
                )
                TransitSyncCoordinator.ManagedEngine(
                    accountId = accountId,
                    generation = gen,
                    engine = engine,
                )
            },
            deleteDiskArtifacts = { keepVersionFloors ->
                if (store is ErasableStore) {
                    store.erase()
                } else {
                    store.transaction {
                        for (sp in spaces()) {
                            for (r in records(sp)) removeRecord(sp, r.recordId)
                        }
                    }
                }
                TransitSyncCoordinator.deleteSyncDiskFiles(dir, keepVersionFloors)
            },
            schedulePeriodicWork = { periodicWorkScheduled.value = true },
            cancelBackgroundWorkBlocking = { periodicWorkScheduled.value = false },
            onRemoteApplied = {
                lastRemoteSummary = it
                onRemote()
            },
            onWipedCleanup = { wipedCallbackCount++ },
            wipeTraces = wipeTraces,
            restartScreens = restartScreens,
        )

        fun close(deleteDir: Boolean = true) {
            scope.cancel()
            if (deleteDir) dir.deleteRecursively()
        }
    }

    private fun newRoutine(id: Long, label: String, enabled: Boolean = true) = Routines.Routine(
        id = id,
        label = label,
        fromLat = 43.771,
        fromLon = 11.248,
        toLat = 43.805,
        toLon = 11.247,
        toName = "Careggi",
        days = setOf(1, 2, 3, 4, 5),
        anchor = "arrive",
        anchorMinutes = 8 * 60 + 30,
        enabled = enabled,
    )

    @Test
    fun `due dispositivi convergono cifrati E2E su tutte e 4 le raccolte e supportano ri-stella`() = runBlocking {
        val relay = MemorySyncRelay()
        val gwA = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileA),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
        )
        val gwB = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileA),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
        )
        val netA = FakeSyncRelay(relay)
        val netB = FakeSyncRelay(relay)
        val devA = DeviceRig(tempDir("ft-sync-a"), "disp_a", gwA, netA, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val devB = DeviceRig(tempDir("ft-sync-b"), "disp_b", gwB, netB, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))

        try {
            devA.coordinator.start()
            devB.coordinator.start()

            devA.favorites.toggleStop("ab12cd", "Soderini")
            devA.favorites.toggleRoute("ff0012", "12", 0xE67E22)
            devA.savedPlaces.add("Casa Segreta", 43.775, 11.255)
            devA.routines.add(newRoutine(101L, "Mattina Careggi"))

            val repA = devA.coordinator.syncNow()
            assertNotNull(repA)
            assertNull(repA!!.failure)

            val allWireText = netA.payloadBytes.joinToString("\n") { it.toString(Charsets.ISO_8859_1) }
            assertFalse("Il nome della fermata non deve viaggiare in chiaro", allWireText.contains("Soderini"))
            assertFalse("Il nome del posto salvato non deve viaggiare in chiaro", allWireText.contains("Casa Segreta"))
            assertFalse("Il nome della routine non deve viaggiare in chiaro", allWireText.contains("Mattina Careggi"))

            val repB = devB.coordinator.syncNow()
            assertNotNull(repB)
            assertNull(repB!!.failure)
            assertEquals(listOf("ab12cd"), devB.favorites.stops().map { it.idHashHex })
            assertEquals(listOf("Soderini"), devB.favorites.stops().map { it.name })
            assertEquals(listOf("ff0012"), devB.favorites.routes().map { it.idHashHex })
            assertEquals(listOf("Casa Segreta"), devB.savedPlaces.load().map { it.label })
            assertEquals(listOf("Mattina Careggi"), devB.routines.list().map { it.label })
            assertTrue(devB.lastRemoteSummary!!.anyChanged)

            val pushesBefore = netB.pushes.size
            devB.routines.update(101L) { r ->
                Routines.Routine(
                    r.id, r.label, r.fromLat, r.fromLon, r.toLat, r.toLon, r.toName,
                    r.days, r.anchor, r.anchorMinutes, r.enabled,
                    lastAdviceEpoch = 1_700_000_000L, lastAdviceText = "Esci alle 07:55", lastComputeEpoch = 1_700_000_000L,
                )
            }
            devB.coordinator.syncNow()
            assertEquals("Aggiornare lastAdvice locale non deve generare un push sul relay", pushesBefore, netB.pushes.size)

            devB.favorites.toggleStop("ab12cd", "Soderini")
            devB.routines.update(101L) { it.withEnabled(false) }
            assertNull(devB.coordinator.syncNow()!!.failure)
            assertNull(devA.coordinator.syncNow()!!.failure)
            assertTrue(devA.favorites.stops().isEmpty())
            assertFalse(devA.routines.list().single().enabled)

            devA.favorites.toggleStop("ab12cd", "Soderini")
            assertNull(devA.coordinator.syncNow()!!.failure)
            assertNull(devB.coordinator.syncNow()!!.failure)
            assertEquals(listOf("ab12cd"), devB.favorites.stops().map { it.idHashHex })
        } finally {
            devA.close()
            devB.close()
        }
    }

    @Test
    fun `cambio account A verso B anche dopo riavvio azzera i dati di A e non li carica su B`() = runBlocking {
        val dir = tempDir("ft-switch-ab")
        val relayA = MemorySyncRelay()
        val relayB = MemorySyncRelay()
        val netA = FakeSyncRelay(relayA)
        val netB = FakeSyncRelay(relayB)
        val sharedStore = InMemorySyncStore()

        val gwA = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileA),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
        )
        val run1 = DeviceRig(dir, "phone", gwA, netA, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), store = sharedStore)
        try {
            run1.coordinator.start()
            run1.favorites.toggleStop("aaaa01", "Fermata di Alessio")
            run1.savedPlaces.add("Casa Alessio", 43.77, 11.25)
            run1.routines.add(newRoutine(10L, "Routine Alessio"))
            assertNull(run1.coordinator.syncNow()!!.failure)
            assertFalse(relayA.rows(TransitSyncSchema.SpaceStops).isEmpty())
        } finally {
            run1.close(deleteDir = false)
        }

        // Simula riavvio del processo sullo STESSO dispositivo ma con Account B collegato
        val gwB = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileB),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyB)),
        )
        val run2 = DeviceRig(dir, "phone", gwB, netB, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), store = sharedStore)
        try {
            // Prima del syncNow(), fluidSync non deve esporre il database ancora intestato ad A:
            // lo spazio restituito e' inerte (vuoto) e qualsiasi sincronizzazione viene rifiutata.
            val inertEngine = run2.coordinator.fluidSync
            val inertSpace = inertEngine.space(TransitSyncSchema.SpaceStops).also { it.load() }
            assertTrue("Lo store di A non deve essere esposto via fluidSync", inertSpace.state.value.records.isEmpty())
            val beforePrep = inertEngine.syncAll()
            assertNotNull("Finche' il proprietario locale e' A, fluidSync deve rifiutare", beforePrep.failure)
            assertTrue("Nessun push verso B prima della pulizia", netB.pushes.isEmpty())

            // Ora parte il coordinatore di B: deve svuotare i dati locali di A e NON caricarli su B
            run2.coordinator.start()
            withTimeout(5_000L) { run2.coordinator.syncStatus.first { it != null } }
            val repB = run2.coordinator.syncNow()
            assertNotNull(repB)
            assertNull(repB!!.failure)
            assertTrue(run2.periodicWorkScheduled.value)

            assertTrue("Le fermate di A non devono restare in B", run2.favorites.stops().isEmpty())
            assertTrue("I posti di A non devono restare in B", run2.savedPlaces.load().isEmpty())
            assertTrue("Le routine di A non devono restare in B", run2.routines.list().isEmpty())
            assertTrue("Il relay di B non deve ricevere alcun dato di A", relayB.rows(TransitSyncSchema.SpaceStops).isEmpty())
            assertTrue(relayB.rows(TransitSyncSchema.SpacePlaces).isEmpty())
            assertTrue(relayB.rows(TransitSyncSchema.SpaceRoutines).isEmpty())

            // B aggiunge i propri dati e sincronizza normalmente
            run2.favorites.toggleStop("bbbb02", "Fermata di Elena")
            assertNull(run2.coordinator.syncNow()!!.failure)
            assertEquals(1, relayB.rows(TransitSyncSchema.SpaceStops).size)
        } finally {
            run2.close(deleteDir = true)
        }
    }

    /**
     * Dopo il cambio il registro e' nuovo e non sa quali raccolte esistono: il primo giro non ne
     * scaricava nessuna, diceva "riuscito" e i dati di B arrivavano solo al giro dopo.
     */
    @Test
    fun `passando ad un account che ha gia' dei dati arrivano tutti al primo giro`() = runBlocking {
        val relayB = MemorySyncRelay()
        fun gatewayB() = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileB),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyB)),
        )
        val tablet = DeviceRig(tempDir("ft-switch-tablet"), "tablet", gatewayB(), FakeSyncRelay(relayB), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        try {
            tablet.coordinator.start()
            tablet.favorites.toggleStop("bbbb02", "Fermata di Elena")
            tablet.favorites.toggleRoute("ff0012", "12", 0xE67E22)
            tablet.savedPlaces.add("Casa Elena", 43.78, 11.26)
            tablet.routines.add(newRoutine(20L, "Routine Elena"))
            assertNull(tablet.coordinator.syncNow()!!.failure)
        } finally {
            tablet.close()
        }

        val dir = tempDir("ft-switch-pieno")
        val store = ErasableStore()
        val gwA = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileA),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
        )
        val conA = DeviceRig(dir, "phone", gwA, FakeSyncRelay(MemorySyncRelay()), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), store = store)
        try {
            conA.coordinator.start()
            conA.favorites.toggleStop("aaaa01", "Fermata di Alessio")
            assertNull(conA.coordinator.syncNow()!!.failure)
        } finally {
            conA.close(deleteDir = false)
        }

        val conB = DeviceRig(dir, "phone", gatewayB(), FakeSyncRelay(relayB), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), store = store)
        try {
            assertNull(conB.coordinator.syncNow()!!.failure)
            assertEquals(listOf("bbbb02"), conB.favorites.stops().map { it.idHashHex })
            assertEquals(listOf("ff0012"), conB.favorites.routes().map { it.idHashHex })
            assertEquals(listOf("Casa Elena"), conB.savedPlaces.load().map { it.label })
            assertEquals(listOf("Routine Elena"), conB.routines.list().map { it.label })
        } finally {
            conB.close()
        }
    }

    @Test
    fun `cambio account A verso B e ritorno ad A non fa riaprire una riga vecchia di A`() = runBlocking {
        val dir = tempDir("ft-switch-aba")
        val gw = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileA),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
        )
        val dev = DeviceRig(dir, "phone", gw, MemorySyncRelay(), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val oldRow = SyncSealContext(TransitSyncSchema.SpaceStops, "ab12", version = 1L)
        val newRow = SyncSealContext(TransitSyncSchema.SpaceStops, "ab12", version = 2L)
        fun signIn(profile: AccountProfile, key: ByteArray) {
            gw.appKeyResult = AppKeyResult.Ok(1, mapOf(1 to key))
            gw.state.value = AccountState.SignedIn(profile)
        }
        suspend fun assertRejected(message: String, accountId: String, row: SyncSealContext, payload: SyncSealedPayload) {
            val opened = runCatching { PampaAppSyncSealer(gw, dev.versionFile, accountId).open(row, payload) }
            assertTrue(message, opened.exceptionOrNull() is SyncSealException)
        }
        try {
            assertNull(dev.coordinator.syncNow()!!.failure)
            val sealerA = PampaAppSyncSealer(gw, dev.versionFile, profileA.id)
            val oldOfA = sealerA.seal(oldRow, "vecchia di A".toByteArray())
            val newOfA = sealerA.seal(newRow, "nuova di A".toByteArray())
            sealerA.open(newRow, newOfA)

            signIn(profileB, appKeyB)
            assertNull(dev.coordinator.syncNow()!!.failure)
            val sealerB = PampaAppSyncSealer(gw, dev.versionFile, profileB.id)
            val oldOfB = sealerB.seal(oldRow, "vecchia di B".toByteArray())
            // Le versioni di A non valgono per B, che sulla stessa riga parte da capo.
            assertEquals("vecchia di B", sealerB.open(oldRow, oldOfB).decodeToString())
            sealerB.open(newRow, sealerB.seal(newRow, "nuova di B".toByteArray()))

            signIn(profileA, appKeyEpoch1)
            assertNull(dev.coordinator.syncNow()!!.failure)
            assertRejected("Tornati ad A, la sua riga vecchia va rifiutata", profileA.id, oldRow, oldOfA)
            assertEquals(
                "nuova di A",
                PampaAppSyncSealer(gw, dev.versionFile, profileA.id).open(newRow, newOfA).decodeToString(),
            )

            signIn(profileB, appKeyB)
            assertNull(dev.coordinator.syncNow()!!.failure)
            assertRejected("Anche il pavimento di B deve restare", profileB.id, oldRow, oldOfB)

            gw.state.value = AccountState.SignedOut
            dev.coordinator.handleRemoteWipe()
            assertFalse("L'uscita da remoto cancella le versioni di tutti gli account", dev.versionFile.exists())
        } finally {
            dev.close()
        }
    }

    @Test
    fun `il pavimento salvato da una versione precedente dell'app vale ancora dopo un altro account`() = runBlocking {
        val dir = tempDir("ft-legacy-floor")
        val versionFile = File(dir, TransitSyncCoordinator.SYNC_VERSIONS_FILE)
        val key = "${TransitSyncSchema.SpaceStops.value}|ab12"
        versionFile.writeText(
            JSONObject().put("accountId", profileA.id).put("versions", JSONObject().put(key, 2L)).toString(),
        )
        val gw = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileB),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyB)),
        )
        val oldRow = SyncSealContext(TransitSyncSchema.SpaceStops, "ab12", version = 1L)
        try {
            val sealerB = PampaAppSyncSealer(gw, versionFile, profileB.id)
            sealerB.open(oldRow, sealerB.seal(oldRow, "di B".toByteArray()))

            gw.appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1))
            gw.state.value = AccountState.SignedIn(profileA)
            val sealerA = PampaAppSyncSealer(gw, versionFile, profileA.id)
            val opened = runCatching { sealerA.open(oldRow, sealerA.seal(oldRow, "vecchia di A".toByteArray())) }
            assertTrue(opened.exceptionOrNull() is SyncSealException)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `una riga aperta mentre parte l'uscita da remoto non fa rinascere le versioni`() = runBlocking {
        val dir = tempDir("ft-wipe-open")
        val versionFile = File(dir, TransitSyncCoordinator.SYNC_VERSIONS_FILE)
        val gw = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileA),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
        )
        val valid = java.util.concurrent.atomic.AtomicBoolean(true)
        val checks = java.util.concurrent.atomic.AtomicInteger()
        val row = SyncSealContext(TransitSyncSchema.SpaceStops, "ab12", version = 1L)
        try {
            val payload = PampaAppSyncSealer(gw, versionFile, profileA.id).seal(row, "riga".toByteArray())
            val opening = java.util.concurrent.CountDownLatch(1)
            val wiping = java.util.concurrent.CountDownLatch(1)
            val sealer = PampaAppSyncSealer(gw, versionFile, profileA.id, isSessionValid = {
                val now = valid.get()
                // Il terzo controllo e' quello appena prima di aprire: la sessione e' ancora buona,
                // e l'uscita da remoto comincia esattamente adesso.
                if (checks.incrementAndGet() == 3) {
                    opening.countDown()
                    wiping.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    Thread.sleep(100)
                }
                now
            })
            val job = async(Dispatchers.IO) { runCatching { sealer.open(row, payload) } }
            assertTrue(opening.await(5, java.util.concurrent.TimeUnit.SECONDS))
            valid.set(false)
            wiping.countDown()
            TransitSyncCoordinator.deleteSyncDiskFiles(dir)
            job.await()
            assertEquals(3, checks.get())
            assertFalse("Il file cancellato non deve rinascere", versionFile.exists())

            val half = File(versionFile.path + ".part").apply { writeText("meta'") }
            TransitSyncCoordinator.deleteSyncDiskFiles(dir)
            assertFalse("Nemmeno una scrittura interrotta deve restare", half.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `un primo accesso interrotto riprende la semina al riavvio`() = runBlocking {
        val dir = tempDir("ft-interrupted-seed")
        val gw = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileA),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
        )
        val relay = FakeSyncRelay()
        val backing = InMemorySyncStore()
        val failure = IllegalStateException("semina interrotta")
        val interruptedStore = ObservedSyncStore(backing) { space, _ ->
            if (space == TransitSyncSchema.SpacePlaces.value) throw failure
        }
        val first = DeviceRig(dir, "seed", gw, relay, CoroutineScope(SupervisorJob()), interruptedStore)
        val restarted = DeviceRig(dir, "seed", gw, relay, CoroutineScope(SupervisorJob()), backing)
        val ownerFile = File(dir, TransitSyncCoordinator.SYNC_OWNER_FILE)
        try {
            first.favorites.toggleStop("ab12", "Soderini")
            first.favorites.toggleRoute("de34", "1", 0x008822)
            first.savedPlaces.add("Casa", 43.1, 11.1)
            first.routines.add(newRoutine(101, "Mattina"))

            assertEquals(failure.message, runCatching { first.coordinator.flushLocalMutations() }.exceptionOrNull()?.message)
            assertTrue(backing.transaction { records(TransitSyncSchema.SpaceStops.value).isNotEmpty() })
            assertFalse(JSONObject(ownerFile.readText()).optBoolean("seedComplete"))

            assertNull(restarted.coordinator.syncNow()!!.failure)
            assertEquals("Soderini", restarted.favorites.stops().single().name)
            assertEquals("1", restarted.favorites.routes().single().shortName)
            assertEquals("Casa", restarted.savedPlaces.load().single().label)
            assertEquals("Mattina", restarted.routines.list().single().label)
            for (space in TransitSyncSchema.AllSpaces) {
                assertEquals(1, backing.transaction { records(space.value).size })
            }
            assertTrue(JSONObject(ownerFile.readText()).getBoolean("seedComplete"))
        } finally {
            first.close(deleteDir = false)
            restarted.close()
        }
    }

    @Test
    fun `un posto salvato dopo lo svuotamento della coda sopravvive alla riconciliazione offline`() = runBlocking {
        val relay = FakeSyncRelay()
        val deactivatingDuplicate = CompletableDeferred<Unit>()
        val releaseWrite = CompletableDeferred<Unit>()
        val blockDeactivation = AtomicBoolean(true)
        val store = ObservedSyncStore(InMemorySyncStore()) { space, record ->
            if (space == TransitSyncSchema.SpacePlaces.value && record.recordId == "legacy_home" &&
                record.local.bool("active") == false && blockDeactivation.compareAndSet(true, false)
            ) {
                deactivatingDuplicate.complete(Unit)
                runBlocking { withTimeout(5_000L) { releaseWrite.await() } }
            }
        }
        val gw = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileA),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
        )
        val dev = DeviceRig(tempDir("ft-mid-reconcile"), "reconcile", gw, relay, CoroutineScope(SupervisorJob()), store)
        try {
            // Uno spazio parla per i file solo dopo un giro riuscito: poi la rete se ne va.
            assertNull(dev.coordinator.syncNow()!!.failure)
            relay.online = false
            dev.coordinator.start()

            val places = dev.coordinator.fluidSync.space(TransitSyncSchema.SpacePlaces)
            places.edit("legacy_home") { writePlace(SavedPlaces.Entry(1, "Casa", 43.1, 11.1)) }
            places.edit(TransitSyncSchema.placeRecordIdForLabel("Casa")) {
                writePlace(SavedPlaces.Entry(2, "Casa", 43.2, 11.2))
            }

            val sync = async { dev.coordinator.syncNow() }
            withTimeout(5_000L) { deactivatingDuplicate.await() }
            dev.savedPlaces.add("Lavoro", 43.3, 11.3)
            releaseWrite.complete(Unit)

            assertEquals(SyncFailure.Offline, withTimeout(5_000L) { sync.await() }?.failure)
            assertEquals(setOf("Casa", "Lavoro"), dev.savedPlaces.load().map { it.label }.toSet())
        } finally {
            releaseWrite.complete(Unit)
            dev.close()
        }
    }

    @Test
    fun `mutazione locale durante syncNow non viene sovrascritta e sopravvive a riavvio a freddo`() = runBlocking {
        val dir = tempDir("ft-mid-sync")
        val backing = MemorySyncRelay()
        val pullStarted = CompletableDeferred<Unit>()
        val releasePull = CompletableDeferred<Unit>()
        var blockNextPull = false

        val gatedRelay = object : SyncRelay {
            override suspend fun pull(space: SyncSpaceId, since: Long, limit: Int): SyncPullResult {
                if (blockNextPull && space == TransitSyncSchema.SpaceStops) {
                    blockNextPull = false
                    pullStarted.complete(Unit)
                    releasePull.await()
                }
                return backing.pull(space, since, limit)
            }

            override suspend fun push(space: SyncSpaceId, batch: SyncPushBatch): SyncPushResult =
                backing.push(space, batch)
        }

        val gw = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileA),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
        )
        val dev = DeviceRig(dir, "disp_mid", gw, gatedRelay, CoroutineScope(SupervisorJob() + Dispatchers.IO))
        try {
            dev.coordinator.start()
            dev.favorites.toggleStop("ab12", "Soderini")
            assertNull(dev.coordinator.syncNow()!!.failure)

            // Blocca il prossimo syncNow() durante il pull e rimuove "ab12" a meta' chiamata di rete
            blockNextPull = true
            val inFlight = async(Dispatchers.IO) { dev.coordinator.syncNow() }
            withTimeout(5_000L) { pullStarted.await() }

            // L'utente toglie la stella mentre syncNow() e' in volo
            dev.favorites.toggleStop("ab12", "Soderini")
            assertTrue(dev.favorites.stops().isEmpty())

            releasePull.complete(Unit)
            val rep = withTimeout(5_000L) { inFlight.await() }
            assertNotNull(rep)
            assertNull(rep!!.failure)

            // La rimozione fatta durante il giro non deve essere stata sovrascritta dal reconcile!
            assertTrue("La fermata rimossa durante syncNow non deve riapparire", dev.favorites.stops().isEmpty())

            // Anche un secondo dispositivo vede la rimozione spinta dal giro di follow-up
            val gw2 = FakeAccountGateway(
                initialState = AccountState.SignedIn(profileA),
                appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
            )
            val dev2 = DeviceRig(tempDir("ft-mid-b"), "disp_mid_b", gw2, FakeSyncRelay(backing), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
            try {
                dev2.coordinator.start()
                assertNull(dev2.coordinator.syncNow()!!.failure)
                assertTrue(dev2.favorites.stops().isEmpty())
            } finally {
                dev2.close()
            }
        } finally {
            dev.close(deleteDir = false)
        }

        // Ora verifica la coda durevole su disco a processo riavviato: aggiunge e poi rimuove offline
        val dirCrash = tempDir("ft-pending-restart")
        val relayCrash = MemorySyncRelay()
        val storeCrash = InMemorySyncStore()
        val gwCrash = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileA),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
        )
        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val firstRun = DeviceRig(dirCrash, "disp_crash", gwCrash, FakeSyncRelay(relayCrash), scope1, store = storeCrash)
        try {
            firstRun.coordinator.start()
            firstRun.favorites.toggleStop("99aa", "Liberta")
            assertNull(firstRun.coordinator.syncNow()!!.failure)
        } finally {
            firstRun.close(deleteDir = false)
        }

        // Simula mutazione mentre il worker non fa in tempo a riversare (scope cancellato subito dopo)
        val deadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).apply { cancel() }
        val crashedRun = DeviceRig(dirCrash, "disp_crash", gwCrash, FakeSyncRelay(relayCrash), deadScope, store = storeCrash)
        crashedRun.coordinator.start()
        crashedRun.favorites.toggleStop("99aa", "Liberta")
        assertTrue(File(dirCrash, TransitSyncCoordinator.SYNC_PENDING_OPS_FILE).isFile)

        // Riavvio pulito del processo: carica la coda durevole da disco e non fa risorgere "99aa"
        val restartRun = DeviceRig(dirCrash, "disp_crash", gwCrash, FakeSyncRelay(relayCrash), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), store = storeCrash)
        try {
            restartRun.coordinator.start()
            assertNull(restartRun.coordinator.syncNow()!!.failure)
            assertTrue("La mutazione salvata su log durevole non deve perdersi al riavvio", restartRun.favorites.stops().isEmpty())
        } finally {
            restartRun.close(deleteDir = true)
            dir.deleteRecursively()
        }
    }

    @Test
    fun `una modifica rimasta fuori dalla coda non salvata non si perde al riavvio`() = runBlocking {
        val dir = tempDir("ft-pending-broken")
        val relay = MemorySyncRelay()
        val store = InMemorySyncStore()
        val gw = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileA),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
        )
        val ownerFile = File(dir, TransitSyncCoordinator.SYNC_OWNER_FILE)
        val pendingFile = File(dir, TransitSyncCoordinator.SYNC_PENDING_OPS_FILE)
        // Spazio su disco esaurito, simulato: il file di lavoro di `Durable.write` non si puo'
        // creare, e la coda gia' scritta resta com'era.
        val pendingPart = File(dir, TransitSyncCoordinator.SYNC_PENDING_OPS_FILE + ".part")
        fun routeRecord() = store.transaction { records(TransitSyncSchema.SpaceRoutes.value) }.single().local

        val firstRun = DeviceRig(dir, "disp_full", gw, FakeSyncRelay(relay), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), store = store)
        try {
            firstRun.coordinator.start()
            firstRun.favorites.toggleStop("99aa", "Liberta")
            firstRun.favorites.toggleRoute("de34", "1", 0x008822)
            assertNull(firstRun.coordinator.syncNow()!!.failure)
        } finally {
            firstRun.close(deleteDir = false)
        }
        val routeBefore = routeRecord()

        // Il processo muore prima che il worker riversi le modifiche negli spazi.
        val deadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).apply { cancel() }
        val crashedRun = DeviceRig(dir, "disp_full", gw, FakeSyncRelay(relay), deadScope, store = store)
        try {
            crashedRun.coordinator.start()
            // Questa entra nella coda su disco...
            crashedRun.favorites.toggleStop("55cc", "Rifredi")
            assertTrue(pendingFile.isFile)

            pendingPart.mkdirs()
            File(pendingPart, "occupato").writeText("x")
            // ...queste no: la stella data sopra viene tolta, e la coda su disco dice ancora "aggiunta".
            crashedRun.favorites.toggleStop("55cc", "Rifredi")
            crashedRun.favorites.toggleStop("99aa", "Liberta")
            crashedRun.favorites.toggleStop("77bb", "Novoli")
            crashedRun.savedPlaces.add("Casa", 43.1, 11.1)
            crashedRun.routines.add(newRoutine(101, "Mattina"))
            assertTrue(JSONObject(ownerFile.readText()).optBoolean("localDirty"))
        } finally {
            crashedRun.close(deleteDir = false)
        }

        pendingPart.deleteRecursively()
        val restartRun = DeviceRig(dir, "disp_full", gw, FakeSyncRelay(relay), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), store = store)
        try {
            restartRun.coordinator.start()
            assertNull(restartRun.coordinator.syncNow()!!.failure)
            assertEquals(
                "le stelle tolte non tornano, nemmeno quella che la coda su disco dava per aggiunta",
                listOf("77bb"),
                restartRun.favorites.stops().map { it.idHashHex },
            )
            assertEquals("1", restartRun.favorites.routes().single().shortName)
            assertEquals("Casa", restartRun.savedPlaces.load().single().label)
            assertEquals("Mattina", restartRun.routines.list().single().label)
            assertEquals("un record che non diverge non riceve un timbro nuovo", routeBefore, routeRecord())
            assertFalse(JSONObject(ownerFile.readText()).optBoolean("localDirty"))
            assertTrue(restartRun.periodicWorkScheduled.value)

            val gw2 = FakeAccountGateway(
                initialState = AccountState.SignedIn(profileA),
                appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
            )
            val other = DeviceRig(tempDir("ft-pending-broken-b"), "disp_full_b", gw2, FakeSyncRelay(relay), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
            try {
                other.coordinator.start()
                assertNull(other.coordinator.syncNow()!!.failure)
                assertEquals(listOf("77bb"), other.favorites.stops().map { it.idHashHex })
                assertEquals("1", other.favorites.routes().single().shortName)
                assertEquals("Casa", other.savedPlaces.load().single().label)
                assertEquals("Mattina", other.routines.list().single().label)
            } finally {
                other.close()
            }
        } finally {
            restartRun.close()
        }
    }

    @Test
    fun `una coda in parte illeggibile all'avvio non perde le modifiche delle righe rovinate`() = runBlocking {
        val dir = tempDir("ft-pending-garbled")
        val relay = MemorySyncRelay()
        val store = InMemorySyncStore()
        val gw = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileA),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
        )
        val pendingFile = File(dir, TransitSyncCoordinator.SYNC_PENDING_OPS_FILE)

        val firstRun = DeviceRig(dir, "disp_garbled", gw, FakeSyncRelay(relay), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), store = store)
        try {
            firstRun.coordinator.start()
            firstRun.favorites.toggleStop("99aa", "Liberta")
            assertNull(firstRun.coordinator.syncNow()!!.failure)
        } finally {
            firstRun.close(deleteDir = false)
        }

        val deadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO).apply { cancel() }
        val crashedRun = DeviceRig(dir, "disp_garbled", gw, FakeSyncRelay(relay), deadScope, store = store)
        try {
            crashedRun.coordinator.start()
            crashedRun.favorites.toggleStop("99aa", "Liberta")
            crashedRun.favorites.toggleStop("77bb", "Novoli")
        } finally {
            crashedRun.close(deleteDir = false)
        }
        // La riga della stella tolta si rovina; quella dopo resta leggibile.
        val lines = pendingFile.readLines()
        assertEquals(2, lines.size)
        pendingFile.writeText("{rovinata\n" + lines[1] + "\n")

        val restartRun = DeviceRig(dir, "disp_garbled", gw, FakeSyncRelay(relay), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), store = store)
        try {
            restartRun.coordinator.start()
            assertNull(restartRun.coordinator.syncNow()!!.failure)
            assertEquals(listOf("77bb"), restartRun.favorites.stops().map { it.idHashHex })
        } finally {
            restartRun.close()
        }
    }

    @Test
    fun `la coda che torna a salvarsi toglie il segno senza aspettare un riavvio`() = runBlocking {
        val dir = tempDir("ft-pending-healed")
        val gw = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileA),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
        )
        val ownerFile = File(dir, TransitSyncCoordinator.SYNC_OWNER_FILE)
        val pendingPath = File(dir, TransitSyncCoordinator.SYNC_PENDING_OPS_FILE)
        val dev = DeviceRig(dir, "disp_heal", gw, FakeSyncRelay(MemorySyncRelay()), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        try {
            dev.coordinator.start()
            dev.favorites.toggleStop("99aa", "Liberta")
            assertNull(dev.coordinator.syncNow()!!.failure)

            pendingPath.mkdirs()
            File(pendingPath, "occupato").writeText("x")
            dev.favorites.toggleStop("77bb", "Novoli")
            assertTrue(JSONObject(ownerFile.readText()).optBoolean("localDirty"))

            pendingPath.deleteRecursively()
            assertNull(dev.coordinator.syncNow()!!.failure)
            assertFalse(JSONObject(ownerFile.readText()).optBoolean("localDirty"))
            assertEquals(setOf("99aa", "77bb"), dev.favorites.stops().map { it.idHashHex }.toSet())
        } finally {
            dev.close()
        }
    }

    @Test
    fun `due dispositivi che creano Casa offline convergono senza duplicati ne resurrezione e supportano Undo`() = runBlocking {
        val relay = MemorySyncRelay()
        val gwA = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileA),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
        )
        val gwB = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileA),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
        )
        val netA = FakeSyncRelay(relay).apply { online = false }
        val netB = FakeSyncRelay(relay).apply { online = false }
        val devA = DeviceRig(tempDir("ft-casa-a"), "disp_a", gwA, netA, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val devB = DeviceRig(tempDir("ft-casa-b"), "disp_b", gwB, netB, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))

        try {
            devA.coordinator.start()
            devB.coordinator.start()

            // Entrambi i dispositivi creano "Casa" offline (con id timestamp diversi)
            devA.savedPlaces.add("Casa", 43.770, 11.250)
            devB.savedPlaces.add("  casa ", 43.771, 11.251)

            // Tornano online e convergono su una sola riga canonica `place_<sha256>`
            netA.online = true
            netB.online = true
            assertNull(devA.coordinator.syncNow()!!.failure)
            assertNull(devB.coordinator.syncNow()!!.failure)
            assertNull(devA.coordinator.syncNow()!!.failure)

            assertEquals(1, relay.rows(TransitSyncSchema.SpacePlaces).size)
            assertEquals(1, devA.savedPlaces.load().size)
            assertEquals(1, devB.savedPlaces.load().size)

            // Device A rimuove "Casa": non deve risorgere nessuna copia fantasma
            val removed = devA.savedPlaces.load().single()
            devA.savedPlaces.remove(removed.id)
            assertNull(devA.coordinator.syncNow()!!.failure)
            assertNull(devB.coordinator.syncNow()!!.failure)
            assertNull(devA.coordinator.syncNow()!!.failure)
            assertTrue("Casa rimossa non deve risorgere su A", devA.savedPlaces.load().isEmpty())
            assertTrue("Casa rimossa non deve risorgere su B", devB.savedPlaces.load().isEmpty())

            // Undo (`restore`) riattiva la stessa riga canonica su entrambi i dispositivi
            devA.savedPlaces.restore(removed)
            assertNull(devA.coordinator.syncNow()!!.failure)
            assertNull(devB.coordinator.syncNow()!!.failure)
            assertEquals(1, devA.savedPlaces.load().size)
            assertEquals(1, devB.savedPlaces.load().size)
        } finally {
            devA.close()
            devB.close()
        }
    }

    @Test
    fun `offline poi online sincronizza le modifiche in attesa e senza account non fa rete`() = runBlocking {
        val relay = MemorySyncRelay()
        val gwOffline = FakeAccountGateway(initialState = AccountState.NoStore)
        val net = FakeSyncRelay(relay)
        val dev = DeviceRig(tempDir("ft-sync-off"), "disp_off", gwOffline, net, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))

        try {
            dev.coordinator.start()
            dev.favorites.toggleStop("112233", "Stazione SMN")
            assertNull(dev.coordinator.syncNow())
            assertNull(dev.coordinator.syncStatus.value)
            assertTrue(net.pushes.isEmpty())
            assertEquals(1, dev.favorites.stops().size)

            net.online = false
            gwOffline.appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1))
            gwOffline.state.value = AccountState.SignedIn(profileA)
            val offReport = dev.coordinator.syncNow()
            assertNotNull(offReport)
            assertEquals(SyncFailure.Offline, offReport!!.failure)
            // Il collegamento dell'account fa partire da se' un altro giro: finche' corre lo stato dice
            // «in corso», ed e' giusto. Qui conta dove si ferma.
            withTimeout(5_000L) { dev.coordinator.syncStatus.first { it?.state == SyncState.OFFLINE } }

            net.online = true
            val onReport = dev.coordinator.syncNow()
            assertNotNull(onReport)
            assertNull(onReport!!.failure)
            withTimeout(5_000L) { dev.coordinator.syncStatus.first { it?.state == SyncState.IDLE } }
            assertFalse(relay.rows(TransitSyncSchema.SpaceStops).isEmpty())
        } finally {
            dev.close()
        }
    }

    @Test
    fun `chi esce dall'account a giro quasi finito non si vede lo stato dell'account di prima`() = runBlocking {
        val relay = MemorySyncRelay()
        fun gateway() = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileA),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
        )
        val other = DeviceRig(tempDir("ft-exit-b"), "exit_b", gateway(), relay, CoroutineScope(SupervisorJob()))
        val gw = gateway()
        val dev = DeviceRig(tempDir("ft-exit-a"), "exit_a", gw, relay, CoroutineScope(SupervisorJob()))
        try {
            other.favorites.toggleStop("112233", "Stazione SMN")
            assertNull(other.coordinator.syncNow()!!.failure)

            // L'uscita cade dopo la rete e prima che il giro racconti com'e' andata.
            dev.onRemote = { gw.state.value = AccountState.SignedOut }
            dev.coordinator.syncNow()
            assertEquals("Il giro deve essere arrivato fin li'", 1, dev.favorites.stops().size)
            assertNull(dev.coordinator.syncStatus.value)
        } finally {
            other.close()
            dev.close()
        }
    }

    @Test
    fun `sealer verifica K4 AAD M12 concorrente errore disco e session pinning`() = runBlocking {
        val dir = tempDir("ft-sealer")
        val versionFile = File(dir, "versions.json")
        val gw = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileA),
            appKeyResult = AppKeyResult.Ok(2, mapOf(1 to appKeyEpoch1, 2 to appKeyEpoch2)),
        )
        try {
            val sealer = PampaAppSyncSealer(gw, versionFile, sessionAccountId = profileA.id)
            val ctxV1 = SyncSealContext(TransitSyncSchema.SpaceStops, "ab12", version = 1L)
            val ctxV2 = SyncSealContext(TransitSyncSchema.SpaceStops, "ab12", version = 2L)
            val sealedV1 = sealer.seal(ctxV1, "prima".toByteArray())
            val sealedV2 = sealer.seal(ctxV2, "seconda".toByteArray())

            assertEquals("seconda", sealer.open(ctxV2, sealedV2).decodeToString())

            // Spostamento su altro recordId (K4)
            try {
                sealer.open(SyncSealContext(TransitSyncSchema.SpaceStops, "cd34", 2L), sealedV2)
                fail("Una riga spostata su altro recordId non deve aprirsi")
            } catch (_: SyncSealException) {
            }

            // Rollback a v1 dopo v2 (M12) anche dopo riavvio
            val reopened = PampaAppSyncSealer(gw, versionFile, sessionAccountId = profileA.id)
            try {
                reopened.open(ctxV1, sealedV1)
                fail("Un rollback a versione 1 dopo versione 2 deve essere rifiutato (M12)")
            } catch (_: SyncSealException) {
            }

            // Anche un sigillo nato prima, che aveva gia' caricato le sue versioni, vede quelle nuove
            val ctxOldV1 = SyncSealContext(TransitSyncSchema.SpaceStops, "ef56", version = 1L)
            val ctxOldV2 = SyncSealContext(TransitSyncSchema.SpaceStops, "ef56", version = 2L)
            reopened.open(ctxOldV2, sealer.seal(ctxOldV2, "nuova".toByteArray()))
            try {
                sealer.open(ctxOldV1, sealer.seal(ctxOldV1, "vecchia".toByteArray()))
                fail("Il pavimento alzato da un altro sigillo dello stesso account deve valere")
            } catch (_: SyncSealException) {
            }

            // Aperture concorrenti su piu' record preservano tutti i pavimenti M12 senza lost updates
            val items = (1..8).map { i ->
                val ctx = SyncSealContext(TransitSyncSchema.SpaceRoutes, "r$i", version = 3L)
                ctx to sealer.seal(ctx, "linea_$i".toByteArray())
            }
            items.map { (ctx, payload) ->
                async(Dispatchers.IO) { sealer.open(ctx, payload) }
            }.awaitAll()
            val afterConcurrent = PampaAppSyncSealer(gw, versionFile, sessionAccountId = profileA.id)
            for (i in 1..8) {
                val older = SyncSealContext(TransitSyncSchema.SpaceRoutes, "r$i", version = 2L)
                val olderPayload = sealer.seal(older, "vecchia".toByteArray())
                try {
                    afterConcurrent.open(older, olderPayload)
                    fail("Il pavimento concorrente per r$i deve sopravvivere al riavvio")
                } catch (_: SyncSealException) {
                }
            }

            // Se la scrittura su disco fallisce (es. percorso e' una directory), open() deve fallire
            val badPath = File(dir, "dir_as_file").apply { mkdirs() }
            val failingSealer = PampaAppSyncSealer(gw, badPath, sessionAccountId = profileA.id)
            try {
                failingSealer.open(ctxV2, sealedV2)
                fail("Un fallimento di persistenza M12 deve far fallire open()")
            } catch (_: SyncSealException) {
            }

            // Session pinning: se l'account cambia in volo, il sealer legato ad A rifiuta
            gw.state.value = AccountState.SignedIn(profileB)
            try {
                sealer.seal(ctxV2, "x".toByteArray())
                fail("Un sealer legato ad A non deve operare dopo il cambio su B")
            } catch (_: SyncSealException) {
            }

            // Separatore `|` rifiutato (R2)
            gw.state.value = AccountState.SignedIn(profileA)
            try {
                sealer.seal(SyncSealContext(SyncSpaceId("bad|space"), "ab12", 1L), "x".toByteArray())
                fail("Una raccolta con | deve fallire")
            } catch (_: SyncSealException) {
            }

            // NoE2e
            gw.appKeyResult = AppKeyResult.NoE2e
            try {
                sealer.seal(ctxV2, "x".toByteArray())
                fail("Con NoE2e il sigillo deve lanciare SyncSealException")
            } catch (_: SyncSealException) {
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `PampaAppSyncRelay parla HTTP v1 gestisce cursorExpired 429 e rifiuta tombstone in chiaro`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val gw = FakeAccountGateway(
                initialState = AccountState.SignedIn(profileA),
                tokenResult = TokenResult.Ok("bearer_xyz", Long.MAX_VALUE),
                appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
            )
            val relay = PampaAppSyncRelay(gw, baseUrl = server.url("/").toString(), sessionAccountId = profileA.id)

            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"cursorExpired":true}"""))
            val expired = relay.pull(TransitSyncSchema.SpaceStops, since = 5L, limit = 50)
            assertTrue(expired is SyncPullResult.CursorExpired)
            val req1 = server.takeRequest()
            assertEquals("/v1/sync/transit.stops?since=5&limit=50", req1.path)
            assertEquals("Bearer bearer_xyz", req1.getHeader("Authorization"))

            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"records":[],"checkpoint":12}"""))
            val snap = relay.pullSnapshot(TransitSyncSchema.SpaceStops, since = 0L, limit = 50) as SyncPullResult.Rows
            assertEquals(12L, snap.next)
            assertFalse(snap.hasMore)
            assertEquals("/v1/sync/transit.stops?since=0&limit=50&rescan=1", server.takeRequest().path)

            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setBody("""{"seq":15,"accepted":[{"recordId":"ab12","version":1}],"conflicts":[]}"""),
            )
            val pushRes = relay.push(
                TransitSyncSchema.SpaceStops,
                SyncPushBatch(
                    idempotencyKey = "idem-123",
                    changes = listOf(SyncPushChange("ab12", 0L, false, SyncSealedPayload("abc".toByteArray(), 1))),
                ),
            )
            assertEquals(1, pushRes.accepted.size)
            assertEquals(15L, pushRes.accepted[0].seq)
            val pushReq = server.takeRequest()
            assertEquals("POST", pushReq.method)
            assertEquals("idem-123", pushReq.getHeader("Idempotency-Key"))

            // M12 bypass guard: tombstone in chiaro dal server (`deleted: true`) deve essere rifiutata
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setBody("""{"records":[{"recordId":"ab12","version":2,"seq":16,"keyVersion":1,"deleted":true,"ciphertext":null}],"checkpoint":16}"""),
            )
            try {
                relay.pull(TransitSyncSchema.SpaceStops, since = 15L, limit = 50)
                fail("Una tombstone in chiaro dal server deve essere rifiutata (unexpected_tombstone)")
            } catch (e: SyncRelayException) {
                val rej = e.failure as? SyncFailure.Rejected
                assertNotNull(rej)
                assertEquals("unexpected_tombstone", rej!!.code)
            }
            server.takeRequest()

            // Anche una riga senza ciphertext (`deleted: false, ciphertext: null`) restituisce unexpected_tombstone
            server.enqueue(
                MockResponse().setResponseCode(200)
                    .setBody("""{"records":[{"recordId":"ab12","version":2,"seq":17,"keyVersion":1,"deleted":false,"ciphertext":null}],"checkpoint":17}"""),
            )
            try {
                relay.pull(TransitSyncSchema.SpaceStops, since = 16L, limit = 50)
                fail("Una riga priva di ciphertext deve essere rifiutata con unexpected_tombstone")
            } catch (e: SyncRelayException) {
                assertEquals("unexpected_tombstone", (e.failure as SyncFailure.Rejected).code)
            }
            server.takeRequest()

            // Anche un push con deleted=true locale viene rifiutato
            try {
                relay.push(
                    TransitSyncSchema.SpaceStops,
                    SyncPushBatch("idem-del", listOf(SyncPushChange("ab12", 1L, deleted = true, payload = null))),
                )
                fail("Un push con tombstone in chiaro non e' ammesso nelle raccolte Transit")
            } catch (e: SyncRelayException) {
                assertEquals("unexpected_tombstone", (e.failure as SyncFailure.Rejected).code)
            }

            // 429 -> RetryLater
            server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":"rate_limited","retryAfter":30}"""))
            try {
                relay.pull(TransitSyncSchema.SpaceStops, 0L, 10)
                fail("429 deve tradursi in RetryLater")
            } catch (e: SyncRelayException) {
                assertEquals(SyncFailure.RetryLater(30_000L), e.failure)
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `onWiped non va in deadlock AB-BA con sessionLock e pulisce il disco anche a processo freddo`() = runBlocking {
        // Parte 1: test deterministico anti-deadlock AB-BA (simula PampaAccountClient.sessionLock)
        val dir = tempDir("ft-wipe-deadlock")
        val sessionLock = Mutex()
        val tokenEntered = CompletableDeferred<Unit>()
        val wipeHoldingSessionLock = CompletableDeferred<Unit>()
        val armTokenHook = java.util.concurrent.atomic.AtomicBoolean(false)
        val server = MockWebServer()
        server.start()
        try {
            val gw = FakeAccountGateway(
                initialState = AccountState.SignedIn(profileA),
                appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
            )
            gw.tokenHook = {
                if (armTokenHook.get()) {
                    tokenEntered.complete(Unit)
                    // Attende che il wipe abbia preso `sessionLock`, forzando la reale inversione AB-BA
                    wipeHoldingSessionLock.await()
                    sessionLock.withLock {
                        TokenResult.SignedOut
                    }
                } else {
                    TokenResult.Offline
                }
            }
            val relay = PampaAppSyncRelay(gw, baseUrl = server.url("/").toString(), sessionAccountId = profileA.id)
            val dev = DeviceRig(dir, "disp_dl", gw, relay, CoroutineScope(SupervisorJob() + Dispatchers.IO))
            try {
                dev.coordinator.start()
                dev.favorites.toggleStop("ab12", "Soderini")
                dev.savedPlaces.add("Casa", 43.77, 11.25)
                dev.routines.add(newRoutine(55L, "Scuola"))

                // Arma l'interleaving AB-BA e lancia syncNow() che acquisisce `syncMutex` prima di `token()`
                armTokenHook.set(true)
                val syncJob = launch(Dispatchers.IO) { dev.coordinator.syncNow() }
                withTimeout(5_000L) { tokenEntered.await() }

                // Simula `PampaAccountClient.wipeIfConfirmed()` che tiene `sessionLock` e chiama `onWiped`
                withTimeout(5_000L) {
                    sessionLock.withLock {
                        wipeHoldingSessionLock.complete(Unit)
                        gw.state.value = AccountState.SignedOut
                        gw.wipeHandlers.single().invoke()
                    }
                }
                syncJob.join()

                assertTrue(dev.favorites.stops().isEmpty())
                assertTrue(dev.savedPlaces.load().isEmpty())
                assertTrue(dev.routines.list().isEmpty())
                assertNull(dev.coordinator.syncStatus.value)
                assertEquals(1, dev.wipedCallbackCount)
            } finally {
                dev.close()
            }
        } finally {
            server.shutdown()
        }

        // Parte 2: wipe a processo freddo (`managed == null`, mai chiamato `syncNow()`)
        val coldDir = tempDir("ft-wipe-cold")
        try {
            val diskFiles = listOf(
                TransitSyncCoordinator.SYNC_DB_NAME,
                "${TransitSyncCoordinator.SYNC_DB_NAME}-wal",
                "${TransitSyncCoordinator.SYNC_DB_NAME}-shm",
                TransitSyncCoordinator.SYNC_VERSIONS_FILE,
                TransitSyncCoordinator.SYNC_OWNER_FILE,
                TransitSyncCoordinator.SYNC_PENDING_OPS_FILE,
                TransitSyncCoordinator.BACKUP_FINGERPRINT_FILE,
            ).map { name -> File(coldDir, name).apply { writeText("dati_residui") } }

            val gwCold = FakeAccountGateway(initialState = AccountState.SignedOut)
            val coldDev = DeviceRig(coldDir, "disp_cold", gwCold, MemorySyncRelay(), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
            try {
                coldDev.favorites.toggleStop("cc33", "Residuo")
                coldDev.coordinator.start()
                // `managed` e' null perche' non e' mai partito `syncNow()`
                gwCold.wipeHandlers.single().invoke()

                assertTrue(coldDev.favorites.stops().isEmpty())
                for (f in diskFiles) {
                    assertFalse("Il file ${f.name} deve essere eliminato anche a processo freddo", f.exists())
                }
            } finally {
                coldDev.close(deleteDir = false)
            }
        } finally {
            coldDir.deleteRecursively()
        }
    }

    @Test
    fun `il ripristino riattiva la sincronizzazione periodica annullata`() = runBlocking {
        val gw = FakeAccountGateway(initialState = AccountState.SignedIn(profileA))
        val dev = DeviceRig(tempDir("ft-restore-periodic"), "restore_periodic", gw, FakeSyncRelay(), CoroutineScope(SupervisorJob()))
        try {
            dev.coordinator.start()
            withTimeout(5_000L) { dev.periodicWorkScheduled.first { it } }
            assertTrue(dev.coordinator.restoreUnderLock(
                expectedAccountId = profileA.id,
                applyBackup = { assertFalse(dev.periodicWorkScheduled.value) },
            ))
            assertTrue(dev.periodicWorkScheduled.value)
        } finally {
            dev.close()
        }
    }

    /** Il processo che muore: un `Error` non lo raccoglie nessuno dei rimedi del coordinatore. */
    private class ProcessDeath : Error("processo ucciso")

    private fun backupWith(stopName: String, placeLabel: String): BackupPackage = BackupPackage(
        app = "dev.antigravity.fluidtransit",
        appVersion = "2.0.0",
        schema = TransitBackupSource.SCHEMA_VERSION,
        createdAt = 1_700_000_000_000L,
        files = listOf(
            BackupFile(
                TransitBackupSource.FILE_FAVORITES,
                """{"stops":[{"h":"bb02","n":"$stopName"}],"routes":[]}""".toByteArray(),
            ),
            BackupFile(
                TransitBackupSource.FILE_PLACES,
                """[{"id":7,"label":"$placeLabel","lat":43.1,"lon":11.1}]""".toByteArray(),
            ),
        ),
    )

    private fun sourceOf(dev: DeviceRig) = TransitBackupSource(
        favorites = dev.favorites,
        savedPlaces = dev.savedPlaces,
        routines = dev.routines,
        readTravelMode = { TravelMode.BILANCIATO },
        writeTravelMode = {},
    )

    @Test
    fun `un ripristino che non si salva fallisce e lascia tutto come prima`() = runBlocking {
        val dir = tempDir("ft-restore-full")
        val relay = MemorySyncRelay()
        val store = InMemorySyncStore()
        val gw = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileA),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
        )
        val ownerFile = File(dir, TransitSyncCoordinator.SYNC_OWNER_FILE)
        val dev = DeviceRig(dir, "full", gw, FakeSyncRelay(relay), CoroutineScope(SupervisorJob() + Dispatchers.IO), store)
        try {
            dev.favorites.toggleStop("aa01", "Prima")
            dev.savedPlaces.add("Casa", 43.7, 11.2)
            assertNull(dev.coordinator.syncNow()!!.failure)

            // Coi posti bloccati i preferiti si sono gia' salvati; senza il segno non si comincia nemmeno.
            for (blockedName in listOf("saved-places.json", TransitSyncCoordinator.SYNC_OWNER_FILE)) {
                val blocked = File(dir, "$blockedName.part").apply { mkdir() }
                File(blocked, "occupato").writeText("x")
                var afterRestore = false
                val result = runCatching {
                    dev.coordinator.restoreUnderLock(
                        expectedAccountId = profileA.id,
                        applyBackup = { sourceOf(dev).restore(backupWith("Dal backup", "Nonna")) },
                        afterRestore = { afterRestore = true },
                    )
                }
                assertTrue("$blockedName: ${result.exceptionOrNull()}", result.exceptionOrNull() is LocalStoreWriteException)
                assertFalse(afterRestore)
                assertEquals("annullato subito, non al giro dopo", listOf("Prima"), dev.favorites.stops().map { it.name })
                assertEquals(listOf("Casa"), dev.savedPlaces.load().map { it.label })
                assertTrue(blocked.deleteRecursively())
                assertFalse(JSONObject(ownerFile.readText()).optBoolean("localDirty"))

                assertNull(dev.coordinator.syncNow()!!.failure)
                assertEquals(listOf("Prima"), dev.favorites.stops().map { it.name })
                assertEquals(listOf("Casa"), dev.savedPlaces.load().map { it.label })
                assertEquals(1, relay.rows(TransitSyncSchema.SpaceStops).size)
            }

            assertTrue(
                dev.coordinator.restoreUnderLock(
                    expectedAccountId = profileA.id,
                    applyBackup = { sourceOf(dev).restore(backupWith("Dal backup", "Nonna")) },
                ),
            )
            assertEquals(listOf("Dal backup"), dev.favorites.stops().map { it.name })
            assertEquals(listOf("Nonna"), dev.savedPlaces.load().map { it.label })
            assertFalse(JSONObject(ownerFile.readText()).optBoolean("localDirty"))
        } finally {
            dev.close()
        }
    }

    @Test
    fun `una stella data mentre il ripristino aspetta la rete resta, e un errore passeggero non lo ferma`() = runBlocking {
        val relay = MemorySyncRelay()
        val gw = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileA),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
        )
        val failOnce = java.util.concurrent.atomic.AtomicBoolean(false)
        val store = ObservedSyncStore(InMemorySyncStore()) { space, _ ->
            if (space == TransitSyncSchema.SpacePlaces.value && failOnce.compareAndSet(true, false)) {
                throw IllegalStateException("registro occupato")
            }
        }
        val dir = tempDir("ft-restore-concurrent")
        val onPull = java.util.concurrent.atomic.AtomicReference<(() -> Unit)?>(null)
        val net = FakeSyncRelay(relay)
        val hooked = object : SyncRelay by net {
            override suspend fun pull(space: SyncSpaceId, since: Long, limit: Int): SyncPullResult {
                onPull.getAndSet(null)?.invoke()
                return net.pull(space, since, limit)
            }
        }
        val dev = DeviceRig(dir, "concurrent", gw, hooked, CoroutineScope(SupervisorJob() + Dispatchers.IO), store)
        try {
            dev.coordinator.start()
            dev.favorites.toggleStop("aa01", "Prima")
            assertNull(dev.coordinator.syncNow()!!.failure)

            onPull.set { dev.favorites.toggleStop("cc03", "Durante") }
            assertTrue(
                dev.coordinator.restoreUnderLock(
                    expectedAccountId = profileA.id,
                    applyBackup = { sourceOf(dev).restore(backupWith("Dal backup", "Nonna")) },
                ),
            )
            assertNull("La stella va data durante lo scarico", onPull.get())
            assertEquals(setOf("Dal backup", "Durante"), dev.favorites.stops().map { it.name }.toSet())
            assertEquals(listOf("Nonna"), dev.savedPlaces.load().map { it.label })

            onPull.set { dev.favorites.toggleStop("dd04", "Durante il secondo") }
            val restored = dev.coordinator.restoreUnderLock(
                expectedAccountId = profileA.id,
                applyBackup = {
                    sourceOf(dev).restore(backupWith("Altro backup", "Zia"))
                    failOnce.set(true)
                },
            )
            assertTrue("Il ripristino deciso si completa col giro dopo", restored)
            assertFalse(failOnce.get())
            assertNull(onPull.get())
            assertEquals(
                "Anche se il ripristino finisce al secondo tentativo, la stella resta",
                setOf("Altro backup", "Durante il secondo"),
                dev.favorites.stops().map { it.name }.toSet(),
            )
            assertEquals(listOf("Zia"), dev.savedPlaces.load().map { it.label })
            val owner = JSONObject(File(dir, TransitSyncCoordinator.SYNC_OWNER_FILE).readText())
            assertFalse(owner.optBoolean("localDirty"))
            assertFalse(owner.optBoolean("restored"))
        } finally {
            dev.close()
        }
    }

    /** Quello che c'e' negli archivi di [dev], in una forma che si confronta e si legge nel log. */
    private fun archivesOf(dev: DeviceRig): List<Set<String>> = listOf(
        dev.favorites.stops().map { it.name }.toSet(),
        dev.favorites.routes().map { it.shortName }.toSet(),
        dev.savedPlaces.load().map { it.label }.toSet(),
        dev.routines.list().map { it.label }.toSet(),
    )

    private val sentAndUnsent = listOf(
        setOf("Partita", "Mai partita"),
        setOf("1", "2"),
        setOf("Casa", "Lavoro"),
        setOf("Mattina", "Sera"),
    )

    private fun signedInA() = FakeAccountGateway(
        initialState = AccountState.SignedIn(profileA),
        appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
    )

    /**
     * Un telefono con due elementi per raccolta, uno arrivato al server e uno no, a cui Android ha
     * cancellato il registro rovinato: il proprietario dice ancora «semina finita», il registro e' vuoto.
     */
    private suspend fun phoneWithLostRegistry(dir: File, store: ErasableStore, relay: MemorySyncRelay) {
        val net = FakeSyncRelay(relay)
        val before = DeviceRig(dir, "perso", signedInA(), net, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), store)
        try {
            before.coordinator.start()
            before.favorites.toggleStop("aa01", "Partita")
            before.favorites.toggleRoute("bb01", "1", 0x008822)
            before.savedPlaces.add("Casa", 43.1, 11.1)
            before.routines.add(newRoutine(1L, "Mattina"))
            assertNull(before.coordinator.syncNow()!!.failure)
            net.online = false
            before.favorites.toggleStop("aa02", "Mai partita")
            before.favorites.toggleRoute("bb02", "2", 0x226688)
            before.savedPlaces.add("Lavoro", 43.2, 11.2)
            before.routines.add(newRoutine(2L, "Sera"))
            assertEquals(SyncFailure.Offline, before.coordinator.syncNow()!!.failure)
            assertEquals(sentAndUnsent, archivesOf(before))
        } finally {
            // Nessun giro in volo deve scrivere nel registro nuovo.
            before.scope.coroutineContext.job.cancelAndJoin()
            before.close(deleteDir = false)
        }
        assertTrue(JSONObject(File(dir, TransitSyncCoordinator.SYNC_OWNER_FILE).readText()).getBoolean("seedComplete"))
        store.erase()
    }

    /**
     * Il registro vuoto veniva copiato sugli archivi anche dopo un giro fallito: senza rete sparivano
     * fermate, linee, posti e routine, e un backup fatto in quel momento era vuoto.
     */
    @Test
    fun `un registro ripartito vuoto senza rete non svuota gli archivi ne' il backup`() = runBlocking {
        val relay = MemorySyncRelay()
        val store = ErasableStore()
        val dir = tempDir("ft-lost-offline")
        phoneWithLostRegistry(dir, store, relay)

        val net = FakeSyncRelay(relay).apply { online = false }
        val dev = DeviceRig(dir, "perso", signedInA(), net, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), store)
        try {
            // Il backup da solo, prima di ogni giro: la sua copia e' un'altra strada.
            val files = requireNotNull(dev.coordinator.collectBackupFiles(profileA.id, sourceOf(dev)))
            fun json(name: String) = files.single { it.name == name }.bytes.decodeToString()
            assertEquals(2, JSONObject(json(TransitBackupSource.FILE_FAVORITES)).getJSONArray("stops").length())
            assertEquals(2, JSONObject(json(TransitBackupSource.FILE_FAVORITES)).getJSONArray("routes").length())
            assertEquals(2, JSONArray(json(TransitBackupSource.FILE_PLACES)).length())
            assertEquals(2, JSONArray(json(TransitBackupSource.FILE_ROUTINES)).length())
            assertEquals(sentAndUnsent, archivesOf(dev))

            dev.coordinator.start()
            assertEquals(SyncFailure.Offline, dev.coordinator.syncNow()!!.failure)
            assertEquals(sentAndUnsent, archivesOf(dev))
            // Prima del primo giro riuscito non si sa cosa un altro telefono ha tolto: il registro aspetta.
            for (id in TransitSyncSchema.AllSpaces) {
                val space = dev.coordinator.fluidSync.space(id).also { it.load() }
                assertTrue("${id.value} ha preso gli archivi troppo presto", space.state.value.records.isEmpty())
            }

            // E quando la rete torna, sullo stesso registro: un giro fallito e poi uno riuscito.
            net.online = true
            assertNull(dev.coordinator.syncNow()!!.failure)
            assertEquals(sentAndUnsent, archivesOf(dev))
            for (space in TransitSyncSchema.AllSpaces) assertEquals(space.value, 2, relay.rows(space).size)
        } finally {
            dev.close()
        }
    }

    /**
     * Quello che si sa di A non vale per B. «Ha gia' finito un giro» sta nel registro, che al cambio di
     * account si cancella; `applying` sta nel file del proprietario, che si riscrive. Se uno dei due
     * restasse, il registro nuovo di B svuoterebbe cio' che B aggiunge prima del suo primo giro.
     */
    @Test
    fun `i segni dell'account A non valgono per B, nemmeno con un ripristino di A a meta'`() = runBlocking {
        val dir = tempDir("ft-signs-ab")
        val store = ErasableStore()
        val relayB = MemorySyncRelay()
        val ownerFile = File(dir, TransitSyncCoordinator.SYNC_OWNER_FILE)
        fun signedInB() = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileB),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyB)),
        )
        val tablet = DeviceRig(tempDir("ft-signs-tablet"), "tablet", signedInB(), FakeSyncRelay(relayB), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        try {
            tablet.favorites.toggleStop("bbbb01", "Dal tablet di B")
            assertNull(tablet.coordinator.syncNow()!!.failure)
        } finally {
            tablet.close()
        }

        val withA = DeviceRig(dir, "phone", signedInA(), FakeSyncRelay(MemorySyncRelay()), CoroutineScope(SupervisorJob() + Dispatchers.IO), store)
        try {
            withA.favorites.toggleStop("aaaa01", "Di A")
            assertNull(withA.coordinator.syncNow()!!.failure)
            val death = runCatching {
                withA.coordinator.restoreUnderLock(
                    expectedAccountId = profileA.id,
                    applyBackup = {
                        withA.favorites.replaceAll(listOf(Favorites.Stop("aaaa02", "Dal backup di A")), emptyList())
                        throw ProcessDeath()
                    },
                )
            }.exceptionOrNull()
            assertTrue("$death", death is ProcessDeath || death?.cause is ProcessDeath)
            assertTrue(JSONObject(ownerFile.readText()).optBoolean("applying"))
        } finally {
            withA.scope.coroutineContext.job.cancelAndJoin()
            withA.close(deleteDir = false)
        }

        val netB = FakeSyncRelay(relayB).apply { online = false }
        val withB = DeviceRig(dir, "phone", signedInB(), netB, CoroutineScope(SupervisorJob() + Dispatchers.IO), store)
        try {
            withB.coordinator.start()
            assertEquals(SyncFailure.Offline, withB.coordinator.syncNow()!!.failure)
            assertTrue("Niente di A resta a B", withB.favorites.stops().isEmpty())
            val owner = JSONObject(ownerFile.readText())
            assertEquals(profileB.id, owner.getString("accountId"))
            assertFalse(owner.optBoolean("applying"))
            for (id in TransitSyncSchema.AllSpaces) {
                val space = withB.coordinator.fluidSync.space(id).also { it.load() }
                assertNull("${id.value} non ha ancora finito un giro con B", space.state.value.lastSuccessMillis)
            }

            withB.favorites.toggleStop("bbbb02", "Aggiunta da B")
            assertEquals(SyncFailure.Offline, withB.coordinator.syncNow()!!.failure)
            assertEquals(listOf("Aggiunta da B"), withB.favorites.stops().map { it.name })

            netB.online = true
            assertNull(withB.coordinator.syncNow()!!.failure)
            assertEquals(setOf("Dal tablet di B", "Aggiunta da B"), withB.favorites.stops().map { it.name }.toSet())
            assertEquals(2, relayB.rows(TransitSyncSchema.SpaceStops).size)
        } finally {
            withB.close()
        }
    }

    /**
     * Con la rete il giro riesce, e il server ridava solo cio' che era gia' partito: il resto usciva dai
     * preferiti lo stesso. Quello che un altro telefono ha tolto, invece, deve sparire.
     */
    @Test
    fun `un registro ripartito vuoto con la rete tiene cio' che non era mai partito e toglie cio' che e' stato tolto`() = runBlocking {
        // Il primo giro del registro nuovo lo fa il coordinatore, oppure il lavoro in sottofondo, che gli
        // archivi non li guarda: allora il coordinatore trova uno spazio che sembra uno come gli altri. A
        // freddo il lavoro non trova nemmeno gli spazi, e dice «riuscito» senza aver chiesto niente.
        for (first in listOf("coordinatore", "lavoro", "lavoro a freddo")) {
            val relay = MemorySyncRelay()
            val store = ErasableStore()
            val dir = tempDir("ft-lost-online")
            phoneWithLostRegistry(dir, store, relay)

            val other = DeviceRig(tempDir("ft-lost-other"), "altro", signedInA(), FakeSyncRelay(relay), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
            val dev = DeviceRig(dir, "perso", signedInA(), FakeSyncRelay(relay), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), store)
            try {
                other.coordinator.start()
                assertNull(other.coordinator.syncNow()!!.failure)
                assertEquals(setOf("Partita"), archivesOf(other)[0])
                other.favorites.toggleRoute("bb01", "1", 0x008822)
                assertNull(other.coordinator.syncNow()!!.failure)

                if (first != "coordinatore") {
                    val worker = dev.coordinator.fluidSync
                    if (first == "lavoro") TransitSyncSchema.AllSpaces.forEach { worker.space(it) }
                    assertNull(worker.syncAll().failure)
                }
                assertNull(dev.coordinator.syncNow()!!.failure)
                val expected = sentAndUnsent.toMutableList().also { it[1] = setOf("2") }
                assertEquals("Il primo giro lo fa: $first", expected, archivesOf(dev))

                assertNull(other.coordinator.syncNow()!!.failure)
                assertEquals("Cio' che non era mai partito parte nello stesso giro", expected, archivesOf(other))

                // Svuotare una raccolta da un altro telefono la svuota anche qui.
                other.favorites.stops().forEach { other.favorites.toggleStop(it.idHashHex, it.name) }
                assertNull(other.coordinator.syncNow()!!.failure)
                assertNull(dev.coordinator.syncNow()!!.failure)
                assertTrue(dev.favorites.stops().isEmpty())
                assertEquals(expected.drop(1), archivesOf(dev).drop(1))
            } finally {
                other.close()
                dev.close()
            }
        }
    }

    /**
     * Chi non ha fermate ripristina un backup che ne ha, e il ripristino si ferma dopo le fermate: il
     * registro non le conosce, e senza il segno `applying` sembrerebbero dell'utente. Mezzo backup mai
     * confermato resterebbe, e arriverebbe agli altri telefoni.
     */
    @Test
    fun `mezzo ripristino su una raccolta vuota si annulla, col processo morto o col disco pieno`() = runBlocking {
        for (death in listOf(true, false)) {
            val dir = tempDir("ft-restore-half")
            val relay = MemorySyncRelay()
            val store = InMemorySyncStore()
            val ownerFile = File(dir, TransitSyncCoordinator.SYNC_OWNER_FILE)
            val blocked = listOf("favorites.json", "saved-places.json").map { File(dir, "$it.part") }
            val first = DeviceRig(dir, "half", signedInA(), FakeSyncRelay(relay), CoroutineScope(SupervisorJob() + Dispatchers.IO), store)
            try {
                first.savedPlaces.add("Casa", 43.7, 11.2)
                assertNull(first.coordinator.syncNow()!!.failure)
                val error = runCatching {
                    first.coordinator.restoreUnderLock(
                        expectedAccountId = profileA.id,
                        applyBackup = {
                            assertTrue(first.favorites.replaceAll(listOf(Favorites.Stop("bb02", "Dal backup")), emptyList()))
                            if (death) throw ProcessDeath()
                            // Da qui non si scrive piu' niente, nemmeno l'annullamento.
                            blocked.forEach { it.mkdir(); File(it, "occupato").writeText("x") }
                            throw LocalStoreWriteException("saved-places.json")
                        },
                    )
                }.exceptionOrNull()
                assertTrue("$error", if (death) error is ProcessDeath || error?.cause is ProcessDeath else error is LocalStoreWriteException)
                assertTrue(JSONObject(ownerFile.readText()).optBoolean("applying"))
                if (!death) {
                    assertNull("A meta' non si sincronizza", first.coordinator.syncNow())
                    assertNull("e non si fa un backup", first.coordinator.collectBackupFiles(profileA.id, sourceOf(first)))
                    blocked.forEach { assertTrue(it.deleteRecursively()) }
                }
            } finally {
                first.close(deleteDir = false)
            }

            val restarted = DeviceRig(dir, "half", signedInA(), FakeSyncRelay(relay), CoroutineScope(SupervisorJob() + Dispatchers.IO), store)
            try {
                assertNull(restarted.coordinator.syncNow()!!.failure)
                assertTrue("death=$death", restarted.favorites.stops().isEmpty())
                assertEquals(listOf("Casa"), restarted.savedPlaces.load().map { it.label })
                assertTrue(relay.rows(TransitSyncSchema.SpaceStops).isEmpty())
                assertFalse(JSONObject(ownerFile.readText()).optBoolean("applying"))
            } finally {
                restarted.close()
            }
        }
    }

    /** Annullare un ripristino rimette gli archivi come dice il registro: prima, il registro deve sapere tutto. */
    @Test
    fun `annullare un ripristino con il registro ripartito vuoto non toglie cio' che non era mai partito`() = runBlocking {
        val relay = MemorySyncRelay()
        val store = ErasableStore()
        val dir = tempDir("ft-lost-restore")
        phoneWithLostRegistry(dir, store, relay)

        val dev = DeviceRig(dir, "perso", signedInA(), FakeSyncRelay(relay), CoroutineScope(SupervisorJob() + Dispatchers.IO), store)
        try {
            val blocked = File(dir, "saved-places.json.part").apply { mkdir() }
            File(blocked, "occupato").writeText("x")
            val result = runCatching {
                dev.coordinator.restoreUnderLock(
                    expectedAccountId = profileA.id,
                    applyBackup = { sourceOf(dev).restore(backupWith("Dal backup", "Nonna")) },
                )
            }
            assertTrue("${result.exceptionOrNull()}", result.exceptionOrNull() is LocalStoreWriteException)
            assertEquals(sentAndUnsent, archivesOf(dev))
        } finally {
            dev.close()
        }
    }

    /**
     * Il server rifiuta un invio con piu' di 40 modifiche (`FakePampaServer`: `changes.size !in 1..40`).
     * Con la misura di serie dell'engine, 100, chi aveva 41 fermate restava fermo per sempre.
     */
    @Test
    fun `novanta fermate partono a pezzi che il server accetta`() = runBlocking {
        val relay = MemorySyncRelay()
        val sizes = mutableListOf<Int>()
        val strict = object : SyncRelay by relay {
            override suspend fun push(space: SyncSpaceId, batch: SyncPushBatch): SyncPushResult {
                sizes += batch.changes.size
                if (batch.changes.size !in 1..40) throw SyncRelayException(SyncFailure.Rejected("bad_request"))
                return relay.push(space, batch)
            }
        }
        val dev = DeviceRig(tempDir("ft-novanta"), "novanta", signedInA(), strict, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        try {
            val stops = (1..90).map { Favorites.Stop("%04x".format(it), "Fermata $it") }
            assertTrue(dev.favorites.replaceAll(stops, emptyList()))
            assertNull(dev.coordinator.syncNow()!!.failure)
            assertEquals(listOf(40, 40, 10), sizes)
            assertEquals(90, relay.rows(TransitSyncSchema.SpaceStops).size)
            assertEquals(90, dev.favorites.stops().size)
        } finally {
            dev.close()
        }
    }

    @Test
    fun `l'uscita da remoto svuota gli archivi anche a disco pieno`() = runBlocking {
        val dir = tempDir("ft-wipe-full")
        val gw = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileA),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
        )
        val dev = DeviceRig(dir, "wipe_full", gw, MemorySyncRelay(), CoroutineScope(SupervisorJob() + Dispatchers.IO))
        try {
            dev.favorites.toggleStop("aa01", "Di A")
            dev.savedPlaces.add("Casa di A", 43.7, 11.2)
            dev.routines.add(newRoutine(5L, "Routine di A"))
            assertNull(dev.coordinator.syncNow()!!.failure)
            for (name in listOf("favorites.json", "saved-places.json", "routines.json")) {
                File(File(dir, "$name.part").apply { mkdir() }, "occupato").writeText("x")
            }
            gw.state.value = AccountState.SignedOut
            dev.coordinator.handleRemoteWipe()

            assertTrue(dev.favorites.stops().isEmpty())
            assertTrue(dev.savedPlaces.load().isEmpty())
            assertTrue(dev.routines.list().isEmpty())
            assertFalse(File(dir, "favorites.json").exists())
            assertFalse(File(dir, TransitSyncCoordinator.SYNC_OWNER_FILE).exists())
        } finally {
            dev.close()
        }
    }

    /**
     * L'engine, a cui si dice che l'uscita non e' finita, rifa' la pulizia da capo: per un file della mappa
     * rimasto se ne andavano anche i preferiti messi dopo l'uscita.
     */
    @Test
    fun `una traccia che non si cancella ci riprova al prossimo avvio e non tocca cio' che e' nato dopo`() = runBlocking {
        val dir = tempDir("ft-wipe-traces")
        val gw = signedInA()
        val store = ErasableStore()
        val marker = File(dir, TransitSyncCoordinator.SYNC_TRACES_FILE)
        val attempts = java.util.concurrent.atomic.AtomicInteger(0)
        val restarts = java.util.concurrent.atomic.AtomicInteger(0)
        fun phone() = DeviceRig(
            dir, "tracce", gw, FakeSyncRelay(MemorySyncRelay()), CoroutineScope(SupervisorJob() + Dispatchers.IO), store,
            wipeTraces = { attempts.incrementAndGet() > 1 },
            restartScreens = { restarts.incrementAndGet() },
        )
        val lost = phone()
        try {
            lost.favorites.toggleStop("aa01", "Di A")
            assertNull(lost.coordinator.syncNow()!!.failure)
            gw.state.value = AccountState.SignedOut
            // Non lancia: per l'engine l'uscita e' finita, e non la rifa'.
            lost.coordinator.handleRemoteWipe()
            assertTrue(lost.favorites.stops().isEmpty())
            assertTrue("Il segno deve restare", marker.isFile)
            lost.favorites.toggleStop("bb02", "Di chi lo usa adesso")
        } finally {
            lost.scope.coroutineContext.job.cancelAndJoin()
            lost.close(deleteDir = false)
        }

        val restarted = phone()
        try {
            restarted.coordinator.start()
            withTimeout(5_000L) { while (marker.exists()) delay(10) }
            assertEquals(2, attempts.get())
            assertEquals("Le schermate di chi lo usa adesso non ripartono", 1, restarts.get())
            assertEquals(listOf("Di chi lo usa adesso"), restarted.favorites.stops().map { it.name })
        } finally {
            restarted.close()
        }
    }

    @Test
    fun `un ripristino interrotto dalla morte del processo o si annulla intero o si completa`() = runBlocking {
        // Morte fra un archivio e l'altro: il ripristino non era deciso e si torna a prima.
        // Morte mentre si riversano gli spazi: i file sono gia' tutti nuovi e il riavvio finisce.
        for (duringSpaces in listOf(false, true)) {
            val dir = tempDir("ft-restore-death")
            val relay = MemorySyncRelay()
            val backing = InMemorySyncStore()
            val gw = FakeAccountGateway(
                initialState = AccountState.SignedIn(profileA),
                appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
            )
            val armed = java.util.concurrent.atomic.AtomicBoolean(false)
            val dyingStore = ObservedSyncStore(backing) { space, _ ->
                // I preferiti entrano, i posti no: il registro resta a meta'.
                if (armed.get() && space == TransitSyncSchema.SpacePlaces.value) throw ProcessDeath()
            }
            val ownerFile = File(dir, TransitSyncCoordinator.SYNC_OWNER_FILE)
            val first = DeviceRig(dir, "death", gw, FakeSyncRelay(relay), CoroutineScope(SupervisorJob() + Dispatchers.IO), dyingStore)
            try {
                first.favorites.toggleStop("aa01", "Prima")
                first.savedPlaces.add("Casa", 43.7, 11.2)
                assertNull(first.coordinator.syncNow()!!.failure)
                val death = runCatching {
                    first.coordinator.restoreUnderLock(
                        expectedAccountId = profileA.id,
                        applyBackup = {
                            // Data mentre il ripristino aspettava la rete: sta nella coda su disco, e il
                            // backup sta per toglierla dagli archivi.
                            File(dir, TransitSyncCoordinator.SYNC_PENDING_OPS_FILE)
                                .writeText("{\"op\":\"stop_add\",\"h\":\"cc03\",\"n\":\"Durante\",\"seq\":99}\n")
                            if (duringSpaces) {
                                sourceOf(first).restore(backupWith("Dal backup", "Nonna"))
                                armed.set(true)
                            } else {
                                first.favorites.replaceAll(listOf(Favorites.Stop("bb02", "Dal backup")), emptyList())
                                throw ProcessDeath()
                            }
                        },
                    )
                }.exceptionOrNull()
                assertTrue("Atteso il processo morto, ottenuto $death", death is ProcessDeath || death?.cause is ProcessDeath)
                assertEquals(duringSpaces, JSONObject(ownerFile.readText()).optBoolean("restored"))
            } finally {
                first.close(deleteDir = false)
            }

            val restarted = DeviceRig(dir, "death", gw, FakeSyncRelay(relay), CoroutineScope(SupervisorJob() + Dispatchers.IO), backing)
            try {
                assertNull(restarted.coordinator.syncNow()!!.failure)
                val stop = if (duringSpaces) "Dal backup" else "Prima"
                val place = if (duringSpaces) "Nonna" else "Casa"
                assertEquals(setOf(stop, "Durante"), restarted.favorites.stops().map { it.name }.toSet())
                assertEquals(listOf(place), restarted.savedPlaces.load().map { it.label })
                assertFalse(JSONObject(ownerFile.readText()).optBoolean("restored"))
            } finally {
                restarted.close()
            }
        }
    }

    @Test
    fun `onWiped durante la lettura degli spazi per il ripristino non va in deadlock con sessionLock`() = runBlocking {
        val dir = tempDir("ft-wipe-restore-deadlock")
        val sessionLock = Mutex()
        val tokenEntered = CompletableDeferred<Unit>()
        val wipeHoldingSessionLock = CompletableDeferred<Unit>()
        val server = MockWebServer()
        server.start()
        try {
            val gw = FakeAccountGateway(
                initialState = AccountState.SignedIn(profileA),
                appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
            )
            gw.tokenHook = {
                tokenEntered.complete(Unit)
                // Attende che il wipe abbia preso `sessionLock`, forzando l'inversione AB-BA.
                wipeHoldingSessionLock.await()
                sessionLock.withLock {
                    TokenResult.SignedOut
                }
            }
            val relay = PampaAppSyncRelay(gw, baseUrl = server.url("/").toString(), sessionAccountId = profileA.id)
            val dev = DeviceRig(dir, "disp_restore_dl", gw, relay, CoroutineScope(SupervisorJob() + Dispatchers.IO))
            try {
                dev.favorites.toggleStop("ee99", "Fermata locale")
                var backupApplied = false
                var afterRestoreCalled = false
                val restoreDeferred = async(Dispatchers.IO) {
                    dev.coordinator.restoreUnderLock(
                        expectedAccountId = profileA.id,
                        applyBackup = { backupApplied = true },
                        afterRestore = { afterRestoreCalled = true },
                    )
                }
                withTimeout(5_000L) { tokenEntered.await() }

                // `wipeIfConfirmed()` tiene `sessionLock` e lancia `onWiped`: nessun deadlock
                withTimeout(5_000L) {
                    sessionLock.withLock {
                        wipeHoldingSessionLock.complete(Unit)
                        gw.state.value = AccountState.SignedOut
                        dev.coordinator.handleRemoteWipe()
                    }
                }
                val restoreResult = withTimeout(5_000L) { restoreDeferred.await() }

                assertFalse("Un ripristino interrotto da wipe non deve dichiararsi riuscito", restoreResult)
                assertFalse(backupApplied)
                assertFalse("afterRestore non deve girare dopo un wipe", afterRestoreCalled)
                assertTrue(dev.favorites.stops().isEmpty())
                assertFalse(dev.periodicWorkScheduled.value)
                assertNull(dev.coordinator.syncStatus.value)
                assertEquals(1, dev.wipedCallbackCount)
            } finally {
                dev.close()
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `lo spazio pieno dell'account non si racconta come mancanza di rete`() = runBlocking {
        val gw = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileA),
            tokenResult = TokenResult.Ok("tok", Long.MAX_VALUE),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
        )
        val server = MockWebServer()
        server.start()
        val dev = DeviceRig(tempDir("ft-quota"), "quota", gw, FakeSyncRelay(), CoroutineScope(SupervisorJob()))
        try {
            val base = server.url("/").toString()
            val relay = PampaAppSyncRelay(gw, baseUrl = base, sessionAccountId = profileA.id)
            suspend fun failureOf(status: Int, body: String): SyncFailure {
                server.enqueue(MockResponse().setResponseCode(status).setBody(body))
                return try {
                    relay.pull(SyncSpaceId("transit.stops"), 0L, 10)
                    error("doveva fallire")
                } catch (e: SyncRelayException) {
                    e.failure
                }
            }
            assertEquals(
                SyncFailure.QuotaExceeded,
                (failureOf(507, "{\"error\":\"quota_exceeded\"}") as SyncFailure.Rejected).code,
            )
            assertEquals(SyncFailure.RetryLater(900_000L), failureOf(507, "{\"error\":\"storage_full\"}"))
            assertEquals(
                SyncFailure.RetryLater(30_000L),
                failureOf(507, "{\"error\":\"storage_full\",\"retryAfter\":30}"),
            )
            assertEquals(SyncFailure.Offline, failureOf(503, "{}"))

            val manager = TransitBackupManager(
                gateway = gw,
                source = TransitBackupSource(
                    favorites = dev.favorites,
                    savedPlaces = dev.savedPlaces,
                    routines = dev.routines,
                    readTravelMode = { TravelMode.BILANCIATO },
                    writeTravelMode = {},
                ),
                syncCoordinator = dev.coordinator,
                appVersion = "2.0.0",
                fingerprintFile = File(dev.dir, TransitSyncCoordinator.BACKUP_FINGERPRINT_FILE),
                baseUrl = base,
            )
            for ((status, body, expected) in listOf(
                Triple(507, "{\"error\":\"quota_exceeded\"}", TransitBackupManager.BackupOutcome.Failed("spazio_pieno")),
                Triple(507, "{\"error\":\"storage_full\"}", TransitBackupManager.BackupOutcome.Failed("storage_full")),
                Triple(503, "{}", TransitBackupManager.BackupOutcome.Offline),
            )) {
                server.enqueue(MockResponse().setBody("{\"backups\":[]}"))
                server.enqueue(MockResponse().setResponseCode(status).setBody(body))
                assertEquals(expected, manager.backupNow())
            }
        } finally {
            dev.close()
            server.shutdown()
        }
    }

    @Test
    fun `il backup di B esclude gli archivi ancora intestati ad A`() = runBlocking {
        val gw = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileA),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
        )
        val dev = DeviceRig(tempDir("ft-backup-switch"), "backup_switch", gw, FakeSyncRelay(), CoroutineScope(SupervisorJob()))
        val server = MockWebServer()
        server.start()
        try {
            dev.favorites.toggleStop("aa11", "Fermata di A")
            dev.favorites.toggleRoute("bb22", "Linea di A", 0x336699)
            dev.savedPlaces.add("Casa di A", 43.76, 11.24)
            dev.routines.add(newRoutine(77L, "Routine di A"))
            dev.coordinator.flushLocalMutations()

            // Il gateway vede gia' B, mentre il coordinatore ha ancora gli archivi di A.
            gw.state.value = AccountState.SignedIn(profileB)
            gw.appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyB))
            val source = TransitBackupSource(
                favorites = dev.favorites,
                savedPlaces = dev.savedPlaces,
                routines = dev.routines,
                readTravelMode = { TravelMode.BILANCIATO },
                writeTravelMode = {},
            )
            val manager = TransitBackupManager(
                gateway = gw,
                source = source,
                syncCoordinator = dev.coordinator,
                appVersion = "2.0.0",
                fingerprintFile = File(dev.dir, TransitSyncCoordinator.BACKUP_FINGERPRINT_FILE),
                baseUrl = server.url("/").toString(),
            )
            server.enqueue(MockResponse().setBody("""{"backups":[]}"""))
            server.enqueue(MockResponse().setBody("{}"))

            // Una scrittura fallita non deve cambiare il proprietario o avviare l'upload.
            val blocked = File(dev.dir, "favorites.json.part").apply { mkdir() }
            File(blocked, "keep").writeText("occupied")
            assertEquals(TransitBackupManager.BackupOutcome.Failed("archivi_non_disponibili"), manager.backupNow())
            assertEquals(0, server.requestCount)
            val owner = JSONObject(File(dev.dir, TransitSyncCoordinator.SYNC_OWNER_FILE).readText())
            assertEquals(profileA.id, owner.getString("accountId"))
            assertTrue(blocked.deleteRecursively())

            val outcome = manager.backupNow()
            assertTrue("Atteso Uploaded, ottenuto $outcome", outcome is TransitBackupManager.BackupOutcome.Uploaded)
            assertEquals("/v1/backups", server.takeRequest().path)
            val upload = server.takeRequest()
            assertEquals("PUT", upload.method)
            val backup = PampaBackupFormat.open(
                blob = upload.body.readByteArray(),
                keyFor = { appKeyB },
                accountId = profileB.id,
                app = gw.packageName,
                n = 1,
            )
            fun contents(name: String) = requireNotNull(backup.file(name)).bytes.decodeToString()
            val favorites = JSONObject(contents(TransitBackupSource.FILE_FAVORITES))
            assertEquals(0, favorites.getJSONArray("stops").length())
            assertEquals(0, favorites.getJSONArray("routes").length())
            assertEquals(0, JSONArray(contents(TransitBackupSource.FILE_PLACES)).length())
            assertEquals(0, JSONArray(contents(TransitBackupSource.FILE_ROUTINES)).length())
        } finally {
            dev.close()
            server.shutdown()
        }
    }

    @Test
    fun `TransitBackupManager carica backup cifrato evita duplicati gestisce 500 e ripristina sotto syncMutex`() = runBlocking {
        val server = MockWebServer()
        server.start()
        val srcDir = tempDir("ft-bakmgr-src")
        val dstDir = tempDir("ft-bakmgr-dst")
        val relay = MemorySyncRelay()

        try {
            val gwSrc = FakeAccountGateway(
                initialState = AccountState.SignedIn(profileA),
                tokenResult = TokenResult.Ok("tok_bak", Long.MAX_VALUE),
                appKeyResult = AppKeyResult.Ok(1, mapOf(1 to backupKey)),
            )
            val devSrc = DeviceRig(srcDir, "disp_src", gwSrc, FakeSyncRelay(relay), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
            var srcMode = TravelMode.PRECISO
            val srcBackupSource = TransitBackupSource(
                favorites = devSrc.favorites,
                savedPlaces = devSrc.savedPlaces,
                routines = devSrc.routines,
                readTravelMode = { srcMode },
                writeTravelMode = { srcMode = it },
            )
            val mgrSrc = TransitBackupManager(
                gateway = gwSrc,
                source = srcBackupSource,
                syncCoordinator = devSrc.coordinator,
                appVersion = "1.4.2",
                fingerprintFile = File(srcDir, TransitSyncCoordinator.BACKUP_FINGERPRINT_FILE),
                baseUrl = server.url("/").toString(),
                nowMillis = { 1_750_000_000_000L },
            )

            try {
                devSrc.favorites.toggleStop("aa11", "Soderini")
                devSrc.favorites.toggleRoute("bb22", "6", 0x336699)
                devSrc.savedPlaces.add("Lavoro", 43.78, 11.26)
                devSrc.routines.add(newRoutine(77L, "Ufficio"))

                // 1. Primo backup: GET /v1/backups (vuoto) + PUT /v1/backups/1
                server.enqueue(MockResponse().setResponseCode(200).setBody("""{"backups":[]}"""))
                server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
                val up1 = mgrSrc.backupNow()
                assertTrue("Atteso Uploaded, ottenuto $up1", up1 is TransitBackupManager.BackupOutcome.Uploaded)
                assertEquals(1L, (up1 as TransitBackupManager.BackupOutcome.Uploaded).n)

                val listReq = server.takeRequest()
                assertEquals("/v1/backups", listReq.path)
                val putReq = server.takeRequest()
                assertEquals("PUT", putReq.method)
                assertEquals("/v1/backups/1", putReq.path)
                assertEquals("1", putReq.getHeader("pampa-backup-epoch"))
                val uploadedBlob = putReq.body.readByteArray()
                assertTrue(uploadedBlob.isNotEmpty())

                // 2. Secondo backup invariato: Unchanged senza alcuna chiamata HTTP
                val up2 = mgrSrc.backupNow()
                assertEquals(TransitBackupManager.BackupOutcome.Unchanged, up2)
                assertEquals(2, server.requestCount)

                // 3. Se GET /v1/backups risponde 500 o 200 malformato dopo una modifica, NON deve sovrascrivere lo slot 1
                devSrc.coordinator.start()
                devSrc.favorites.toggleStop("cc33", "Novoli")
                server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":"boom"}"""))
                val upErr = mgrSrc.backupNow()
                assertEquals(TransitBackupManager.BackupOutcome.Offline, upErr)
                assertEquals("/v1/backups", server.takeRequest().path)
                assertEquals(3, server.requestCount)

                server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
                val upMalformed = mgrSrc.backupNow()
                assertEquals(TransitBackupManager.BackupOutcome.Failed("elenco_illeggibile"), upMalformed)
                assertEquals("/v1/backups", server.takeRequest().path)
                assertEquals(4, server.requestCount)

                server.enqueue(MockResponse().setResponseCode(200).setBody("""{"backups":[{}]}"""))
                val upMalformedItem = mgrSrc.backupNow()
                assertEquals(TransitBackupManager.BackupOutcome.Failed("elenco_illeggibile"), upMalformedItem)
                assertEquals("/v1/backups", server.takeRequest().path)
                assertEquals(5, server.requestCount)

                // Tutte e quattro le raccolte sul relay contengono elementi assenti dal backup.
                devSrc.favorites.toggleRoute("dd44", "7", 0x116622)
                devSrc.savedPlaces.add("Casa", 43.76, 11.24)
                devSrc.routines.add(newRoutine(78L, "Scuola"))
                assertNull(devSrc.coordinator.syncNow()!!.failure)
                TransitSyncSchema.AllSpaces.forEach { assertEquals(2, relay.rows(it).size) }

                // 4. Ripristino su dispositivo pulito B: scarica blob, apre con K_bak e coordina sotto syncMutex
                val gwDst = FakeAccountGateway(
                    initialState = AccountState.SignedIn(profileA),
                    tokenResult = TokenResult.Ok("tok_bak", Long.MAX_VALUE),
                    appKeyResult = AppKeyResult.Ok(1, mapOf(1 to backupKey)),
                    backups = listOf(BackupInfo(n = 1L, createdAt = 1_750_000_000_000L, size = uploadedBlob.size.toLong(), epoch = 1)),
                )
                val dstRelay = FakeSyncRelay(relay)
                val devDst = DeviceRig(dstDir, "disp_dst", gwDst, dstRelay, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
                var dstMode = TravelMode.BILANCIATO
                var afterRestoreCalled = false
                val dstBackupSource = TransitBackupSource(
                    favorites = devDst.favorites,
                    savedPlaces = devDst.savedPlaces,
                    routines = devDst.routines,
                    readTravelMode = { dstMode },
                    writeTravelMode = { dstMode = it },
                )
                val mgrDst = TransitBackupManager(
                    gateway = gwDst,
                    source = dstBackupSource,
                    syncCoordinator = devDst.coordinator,
                    appVersion = "1.4.2",
                    fingerprintFile = File(dstDir, TransitSyncCoordinator.BACKUP_FINGERPRINT_FILE),
                    baseUrl = server.url("/").toString(),
                    afterRestore = { afterRestoreCalled = true },
                )
                try {
                    server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(uploadedBlob)))
                    val res = mgrDst.restoreLatest()
                    assertTrue("Atteso Restored, ottenuto $res", res is TransitBackupManager.RestoreOutcome.Restored)
                    assertEquals("/v1/backups/1", server.takeRequest().path)

                    assertTrue(afterRestoreCalled)
                    assertEquals(listOf("aa11"), devDst.favorites.stops().map { it.idHashHex })
                    assertEquals(listOf("bb22"), devDst.favorites.routes().map { it.idHashHex })
                    assertEquals(listOf("Lavoro"), devDst.savedPlaces.load().map { it.label })
                    assertEquals(listOf("Ufficio"), devDst.routines.list().map { it.label })
                    assertEquals(TravelMode.PRECISO, dstMode)
                    assertNull(devSrc.coordinator.syncNow()!!.failure)
                    assertEquals(listOf("aa11"), devSrc.favorites.stops().map { it.idHashHex })
                    assertEquals(listOf("bb22"), devSrc.favorites.routes().map { it.idHashHex })
                    assertEquals(listOf("Lavoro"), devSrc.savedPlaces.load().map { it.label })
                    assertEquals(listOf("Ufficio"), devSrc.routines.list().map { it.label })

                    // Il blob si puo' scaricare anche quando il relay degli spazi e' irraggiungibile.
                    dstRelay.online = false
                    devDst.favorites.toggleStop("ee55", "Fermata locale")
                    afterRestoreCalled = false
                    server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(uploadedBlob)))
                    assertEquals(TransitBackupManager.RestoreOutcome.Offline, mgrDst.restoreLatest())
                    assertEquals("/v1/backups/1", server.takeRequest().path)
                    assertTrue(devDst.favorites.isStopFavorite("ee55"))
                    assertFalse(afterRestoreCalled)
                    assertTrue(devDst.periodicWorkScheduled.value)
                    devDst.favorites.toggleStop("ee55", "Fermata locale")
                    dstRelay.online = true

                    // Se lo Store non ha cache e il server risponde 500, restoreLatest() riporta Offline (mai NoneAvailable)
                    gwDst.backups = emptyList()
                    server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":"down"}"""))
                    assertEquals(TransitBackupManager.RestoreOutcome.Offline, mgrDst.restoreLatest())
                    assertEquals("/v1/backups", server.takeRequest().path)

                    // HTTP 200 con voce malformata `{"backups":[{}]}` riporta Failed("elenco_illeggibile"), mai NoneAvailable
                    server.enqueue(MockResponse().setResponseCode(200).setBody("""{"backups":[{}]}"""))
                    assertEquals(
                        TransitBackupManager.RestoreOutcome.Failed("elenco_illeggibile"),
                        mgrDst.restoreLatest(),
                    )
                    assertEquals("/v1/backups", server.takeRequest().path)

                    // HTTP 200 con elenco davvero vuoto `{"backups":[]}` riporta NoneAvailable
                    server.enqueue(MockResponse().setResponseCode(200).setBody("""{"backups":[]}"""))
                    assertEquals(TransitBackupManager.RestoreOutcome.NoneAvailable, mgrDst.restoreLatest())
                    assertEquals("/v1/backups", server.takeRequest().path)

                    // Cambio account A -> B mentre restoreLatest() riceve la risposta HTTP di GET /v1/backups:
                    // interrompe con SignedOut senza pubblicare `_available` ne' scaricare il backup di B
                    val switchHttp = okhttp3.OkHttpClient.Builder()
                        .addInterceptor { chain ->
                            val resp = chain.proceed(chain.request())
                            if (chain.request().url.encodedPath == "/v1/backups") {
                                gwDst.state.value = AccountState.SignedIn(profileB)
                            }
                            resp
                        }
                        .build()
                    val mgrSwitch = TransitBackupManager(
                        gateway = gwDst,
                        source = dstBackupSource,
                        syncCoordinator = devDst.coordinator,
                        appVersion = "1.4.2",
                        fingerprintFile = File(dstDir, "switch_fp.txt"),
                        baseUrl = server.url("/").toString(),
                        http = switchHttp,
                    )
                    gwDst.state.value = AccountState.SignedIn(profileA)
                    gwDst.backups = emptyList()
                    server.enqueue(
                        MockResponse().setResponseCode(200)
                            .setBody("""{"backups":[{"n":1,"createdAt":1750000000000,"size":${uploadedBlob.size},"epoch":1}]}"""),
                    )
                    val reqCountBeforeHttpSwitch = server.requestCount
                    assertEquals(TransitBackupManager.RestoreOutcome.SignedOut, mgrSwitch.restoreLatest())
                    assertEquals("/v1/backups", server.takeRequest().path)
                    assertEquals(reqCountBeforeHttpSwitch + 1, server.requestCount)
                    assertNull("`_available` non deve ricevere l'elenco di A dopo il passaggio a B", mgrSwitch.available.value)
                    assertEquals(listOf("aa11"), devDst.favorites.stops().map { it.idHashHex })

                    // Anche durante `backupNow()` un cambio A -> B mentre arriva GET /v1/backups blocca il PUT
                    gwDst.state.value = AccountState.SignedIn(profileA)
                    server.enqueue(MockResponse().setResponseCode(200).setBody("""{"backups":[]}"""))
                    val reqCountBeforeBakSwitch = server.requestCount
                    assertEquals(TransitBackupManager.BackupOutcome.SignedOut, mgrSwitch.backupNow())
                    assertEquals("/v1/backups", server.takeRequest().path)
                    assertEquals(reqCountBeforeBakSwitch + 1, server.requestCount)
                    assertNull(mgrSwitch.available.value)

                    // refreshAvailable(): un errore del server espone null (mai lista vuota che finge assenza di backup)
                    gwDst.state.value = AccountState.SignedIn(profileA)
                    gwDst.backups = emptyList()
                    server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":"down"}"""))
                    assertNull(mgrDst.refreshAvailable())
                    assertEquals("/v1/backups", server.takeRequest().path)
                    assertNull("Su errore HTTP available deve restare null, non emptyList", mgrDst.available.value)
                    assertTrue(
                        dev.antigravity.fluidtransit.ui.settings.backupSubtitle(null, busy = false, listAvailable = false)
                            .contains("non disponibile"),
                    )

                    server.enqueue(MockResponse().setResponseCode(200).setBody("""{"backups":[]}"""))
                    assertEquals(emptyList<BackupInfo>(), mgrDst.refreshAvailable())
                    assertEquals("/v1/backups", server.takeRequest().path)
                    assertEquals(emptyList<BackupInfo>(), mgrDst.available.value)
                    assertTrue(
                        dev.antigravity.fluidtransit.ui.settings.backupSubtitle(null, busy = false, listAvailable = true)
                            .contains("Nessun backup"),
                    )

                    // Anche passando esplicitamente expectedAccountId di A mentre e' connesso B: SignedOut senza HTTP
                    gwDst.state.value = AccountState.SignedIn(profileB)
                    gwDst.tokenHook = null
                    val reqCountAfterSwitch = server.requestCount
                    assertEquals(
                        TransitBackupManager.RestoreOutcome.SignedOut,
                        mgrDst.restoreBackup(
                            BackupInfo(n = 1L, createdAt = 1_750_000_000_000L, size = uploadedBlob.size.toLong(), epoch = 1),
                            expectedAccountId = profileA.id,
                        ),
                    )
                    assertEquals(reqCountAfterSwitch, server.requestCount)

                    // Cambio account A -> B durante `afterRestore`: non scrive l'impronta di A e torna SignedOut
                    val afterSwitchFp = File(dstDir, "after_restore_switch_fp.txt")
                    val mgrAfterSwitch = TransitBackupManager(
                        gateway = gwDst,
                        source = dstBackupSource,
                        syncCoordinator = devDst.coordinator,
                        appVersion = "1.4.2",
                        fingerprintFile = afterSwitchFp,
                        baseUrl = server.url("/").toString(),
                        afterRestore = { gwDst.state.value = AccountState.SignedIn(profileB) },
                    )
                    gwDst.state.value = AccountState.SignedIn(profileA)
                    server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(uploadedBlob)))
                    assertEquals(
                        TransitBackupManager.RestoreOutcome.SignedOut,
                        mgrAfterSwitch.restoreBackup(
                            BackupInfo(n = 1L, createdAt = 1_750_000_000_000L, size = uploadedBlob.size.toLong(), epoch = 1),
                            expectedAccountId = profileA.id,
                        ),
                    )
                    assertEquals("/v1/backups/1", server.takeRequest().path)
                    assertFalse("Non deve lasciare su disco l'impronta di A dopo cambio account in afterRestore", afterSwitchFp.exists())

                    // Se durante `afterRestore` B ha gia' scritto la propria impronta, A torna SignedOut senza toccarla
                    val fpOfB = "${profileB.id}|1|impronta_b"
                    val mgrAfterSwitchWithB = TransitBackupManager(
                        gateway = gwDst,
                        source = dstBackupSource,
                        syncCoordinator = devDst.coordinator,
                        appVersion = "1.4.2",
                        fingerprintFile = afterSwitchFp,
                        baseUrl = server.url("/").toString(),
                        afterRestore = {
                            gwDst.state.value = AccountState.SignedIn(profileB)
                            afterSwitchFp.writeText(fpOfB)
                        },
                    )
                    gwDst.state.value = AccountState.SignedIn(profileA)
                    server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(uploadedBlob)))
                    assertEquals(
                        TransitBackupManager.RestoreOutcome.SignedOut,
                        mgrAfterSwitchWithB.restoreBackup(
                            BackupInfo(n = 1L, createdAt = 1_750_000_000_000L, size = uploadedBlob.size.toLong(), epoch = 1),
                            expectedAccountId = profileA.id,
                        ),
                    )
                    assertEquals("/v1/backups/1", server.takeRequest().path)
                    assertEquals("L'impronta gia' scritta da B deve restare intatta", fpOfB, afterSwitchFp.readText())
                } finally {
                    devDst.close(deleteDir = false)
                }
            } finally {
                devSrc.close(deleteDir = false)
            }
        } finally {
            server.shutdown()
            srcDir.deleteRecursively()
            dstDir.deleteRecursively()
        }
    }

    @Test
    fun `un luogo dell'account con lo stesso nome altrove si vede anche lui`() {
        val casa = SavedPlaces.Entry(10L, "Casa", 43.770, 11.250)
        // Pisa: la Casa dei genitori, salvata in Pampa Store.
        val altrove = Place("p1", "Casa", Place.HOME, 43.716, 10.402)
        val merged = mergePlacesWithShared(listOf(casa), listOf(altrove, altrove.copy(id = "p2")))
        assertEquals(listOf(false, true), merged.map { it.fromAccount })
        assertEquals(43.716, merged[1].lat, 0.0)
    }

    @Test
    fun `salvare un posto anche nell'account - permesso, spostamento e risposta vera`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val gw = FakeAccountGateway(access = PlacesAccess.READ)
            val ctrl = TransitSharedPlaces(gw, scope)
            ctrl.start()
            val casa = Place("p1", "casa", Place.HOME, 43.716, 10.402)
            gw.placesFlow.value = PlacesResult.Ok(listOf(casa), canWrite = false)

            // Col solo permesso di lettura non si scrive.
            assertEquals(AccountPlaceSave.NOT_ALLOWED, ctrl.save("Casa", 43.77, 11.25, null))
            assertTrue(gw.written.isEmpty())

            // «Casa» c'e' gia': si sposta quella, non ne nasce una seconda.
            gw.access = PlacesAccess.READ_WRITE
            assertEquals(AccountPlaceSave.SAVED, ctrl.save(" Casa ", 43.77, 11.25, " Via Roma 1 "))
            assertEquals(Place("p1", "Casa", Place.HOME, 43.77, 11.25, "Via Roma 1"), gw.written.single())
            assertEquals("la mappa lo vede subito", listOf(43.77), ctrl.places.value.map { it.latitude })

            // Un nome nuovo e' un luogo nuovo.
            assertEquals(AccountPlaceSave.SAVED, ctrl.save("Palestra", 43.78, 11.26, null))
            val palestra = gw.written.last()
            assertEquals(Place.OTHER, palestra.kind)
            assertNull(palestra.address)
            assertNotEquals("p1", palestra.id)

            // Store muto o permesso tolto a meta': non si dice «salvato».
            gw.putHook = { PlacesResult.NoStore }
            assertEquals(AccountPlaceSave.NO_STORE, ctrl.save("Bar", 43.7, 11.2, null))
            gw.putHook = { PlacesResult.NotAllowed }
            assertEquals(AccountPlaceSave.NOT_ALLOWED, ctrl.save("Bar", 43.7, 11.2, null))
            gw.putHook = { error("provider morto") }
            assertEquals(AccountPlaceSave.NO_STORE, ctrl.save("Bar", 43.7, 11.2, null))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `un'uscita da remoto a meta' salvataggio non lascia scritto niente e non dice salvato`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val gw = FakeAccountGateway(access = PlacesAccess.READ_WRITE)
            val ctrl = TransitSharedPlaces(gw, scope)
            gw.placesFlow.value = PlacesResult.Ok(emptyList(), canWrite = true)

            // L'uscita arriva mentre lo Store sta scrivendo.
            gw.putHook = {
                ctrl.clearOnWipe()
                PlacesResult.Ok(listOf(it), canWrite = true)
            }
            assertEquals(AccountPlaceSave.NOT_ALLOWED, ctrl.save("Casa", 43.77, 11.25, null))
            assertTrue(ctrl.places.value.isEmpty())
            assertEquals(PlacesAccess.NO_STORE, ctrl.access.value)

            // E mentre si chiede il permesso: non si scrive affatto.
            gw.written.clear()
            gw.accessHook = { ctrl.clearOnWipe() }
            assertEquals(AccountPlaceSave.NO_STORE, ctrl.save("Casa", 43.77, 11.25, null))
            assertTrue(gw.written.isEmpty())
            assertEquals(PlacesAccess.NO_STORE, ctrl.access.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `due salvataggi insieme dello stesso nome fanno un luogo solo`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val gw = FakeAccountGateway(access = PlacesAccess.READ_WRITE)
            val ctrl = TransitSharedPlaces(gw, scope)
            gw.placesFlow.value = PlacesResult.Ok(emptyList(), canWrite = true)
            gw.accessHook = { delay(30) }
            gw.putHook = { p ->
                val before = (gw.placesFlow.value as PlacesResult.Ok).places
                PlacesResult.Ok(before.filter { it.id != p.id } + p, canWrite = true).also { gw.placesFlow.value = it }
            }
            listOf(async { ctrl.save("Palestra", 43.1, 11.1, null) }, async { ctrl.save("palestra", 43.2, 11.2, null) }).awaitAll()
            assertEquals(1, (gw.placesFlow.value as PlacesResult.Ok).places.size)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `l'assistente distingue due posti con lo stesso nome`() {
        val merged = mergePlacesWithShared(
            listOf(SavedPlaces.Entry(1L, "Casa", 43.770, 11.250)),
            listOf(Place("p1", "casa", Place.HOME, 43.716, 10.402), Place("p2", "Scuola", Place.SCHOOL, 43.7, 11.2)),
        )
        assertEquals(listOf("Casa", "casa (Account Pampa)", "Scuola"), assistantPlaces(merged).map { it.name })
    }

    @Test
    fun `con l'account chiuso al pubblico non si propone di salvare nell'account`() {
        assertFalse(offersAccountSave(PlacesAccess.NOT_ASKED, accountVisible = false))
        assertFalse(offersAccountSave(PlacesAccess.DENIED, accountVisible = false))
        assertTrue(offersAccountSave(PlacesAccess.NOT_ASKED, accountVisible = true))
        // Nemmeno a chi in Pampa Store il permesso l'ha dato da fuori: funziona anche senza account.
        assertFalse(offersAccountSave(PlacesAccess.READ_WRITE, accountVisible = false))
        assertTrue(offersAccountSave(PlacesAccess.READ_WRITE, accountVisible = true))
        assertFalse(offersAccountSave(PlacesAccess.NO_STORE, accountVisible = true))
        assertFalse(offersAccountSave(PlacesAccess.NEVER, accountVisible = true))
    }

    @Test
    fun `luoghi condivisi si svuotano subito su revoca permesso e il report diagnostico non espone PII`() = runBlocking {
        val local = listOf(SavedPlaces.Entry(10L, "Casa", 43.770, 11.250))
        val shared = listOf(
            Place("p1", "casa", Place.HOME, 43.771, 11.251, "Via Roma 10"),
            Place("p2", "", Place.SCHOOL, 43.790, 11.260, "Viale Morgagni"),
            Place("p3", "Zero", Place.OTHER, 0.0, 0.0),
        )
        val merged = mergePlacesWithShared(local, shared)
        assertEquals(2, merged.size)
        assertEquals("Casa", merged[0].label)
        assertFalse(merged[0].fromAccount)
        assertEquals("Scuola", merged[1].label)
        assertTrue(merged[1].fromAccount)
        assertTrue(merged[1].id < 0L)

        // Revoca permesso Pampa Places: `refreshAccess()` svuota immediatamente `places` e `allowedPlaces()`
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val gw = FakeAccountGateway(access = PlacesAccess.READ)
            val ctrl = TransitSharedPlaces(gw, scope)
            ctrl.start()
            gw.placesFlow.value = PlacesResult.Ok(shared, canWrite = false)
            assertEquals(3, ctrl.allowedPlaces().size)

            gw.access = PlacesAccess.DENIED
            ctrl.refreshAccess()
            assertEquals(PlacesAccess.DENIED, ctrl.access.value)
            assertTrue("Dopo revoca la cache luoghi deve svuotarsi subito", ctrl.places.value.isEmpty())
            assertTrue("allowedPlaces deve tornare vuoto senza permesso", ctrl.allowedPlaces().isEmpty())
        } finally {
            scope.cancel()
        }

        // Report diagnostico «Stato trasporti»: solo dati tecnici italiani + filtro PII
        val report = buildTransitDiagnosticReport(
            TransitDiagnosticSnapshot(
                bundleState = "pronti",
                bundleBuildDate = "2026-12-08 04:00",
                bundleStops = 32000,
                bundleRoutes = 950,
                bundleTrips = 120000,
                placesIndexState = "pronto",
                online = true,
                rtProxyEnabled = true,
                rtSource = "proxy",
                vehiclesCount = 412,
                delaysCount = 380,
                feedAgeSeconds = 18L,
                predictionsActive = true,
                canceledTripsCount = 3,
                favoriteStopsCount = 4,
                favoriteRoutesCount = 2,
                savedPlacesCount = 1,
                sharedPlacesCount = 0,
                activeRoutinesCount = 2,
                navigationActive = false,
                travelMode = "bilanciato",
                accountConnected = true,
                syncPendingCount = 0,
                syncLastFailureCode = "alessio@example.com",
            ),
        )
        assertTrue(report.contains("32000 fermate"))
        assertTrue(report.contains("412 mezzi"))
        assertFalse("Il filtro PII deve rimuovere eventuali email", report.contains("alessio@example.com"))
    }

    /**
     * I file sono quelli che la 2.0.0 lascia a chi e' dentro con l'account (`dati-2.0.0/conto`). Il
     * registro qui e' vuoto, il caso peggiore: il proprietario dice «semina finita» e nessuno sa piu' di
     * chi siano le voci.
     */
    @Test
    fun `chi aggiorna dalla 2_0_0 con l'account dentro tiene le sue cose e l'altro telefono le riceve`() = runBlocking {
        val dati = File(requireNotNull(javaClass.classLoader!!.getResource("dati-2.0.0/conto")).toURI())
        val dir = tempDir("ft-da-200")
        dati.copyRecursively(dir, overwrite = true)
        val prima = JSONObject(File(dir, TransitSyncCoordinator.SYNC_OWNER_FILE).readText())
        assertEquals(profileA.id, prima.getString("accountId"))
        assertTrue(prima.getBoolean("seedComplete"))
        val relay = MemorySyncRelay()
        fun gateway() = FakeAccountGateway(
            initialState = AccountState.SignedIn(profileA),
            appKeyResult = AppKeyResult.Ok(1, mapOf(1 to appKeyEpoch1)),
        )
        val aggiornato = DeviceRig(dir, "genera", gateway(), FakeSyncRelay(relay), CoroutineScope(SupervisorJob()))
        val altro = DeviceRig(tempDir("ft-altro"), "altro", gateway(), FakeSyncRelay(relay), CoroutineScope(SupervisorJob()))
        try {
            assertNull(aggiornato.coordinator.syncNow()!!.failure)
            assertNull(altro.coordinator.syncNow()!!.failure)
            for (dev in listOf(aggiornato, altro)) {
                assertEquals(listOf("ab12cd"), dev.favorites.stops().map { it.idHashHex })
                assertEquals(listOf("ff0012"), dev.favorites.routes().map { it.idHashHex })
                assertEquals(listOf("Casa"), dev.savedPlaces.load().map { it.label })
                assertEquals(listOf("Mattina"), dev.routines.list().map { it.label })
            }
            assertEquals(0, aggiornato.wipedCallbackCount)
        } finally {
            aggiornato.close()
            altro.close()
        }
    }
}
