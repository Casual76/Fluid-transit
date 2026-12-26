package dev.antigravity.fluidtransit

import android.app.Application
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import dev.antigravity.fluidengine.account.AccountCache
import dev.antigravity.fluidengine.account.AccountState
import dev.antigravity.fluidengine.account.AppKeyResult
import dev.antigravity.fluidengine.account.KeyPurpose
import dev.antigravity.fluidengine.account.PampaAccountClient
import dev.antigravity.fluidengine.account.PlacesAccess
import dev.antigravity.fluidengine.account.PlacesResult
import dev.antigravity.fluidengine.account.RemoteWipeSyncResult
import dev.antigravity.fluidengine.account.TokenResult
import dev.antigravity.fluidengine.account.testing.FakeAccountStore
import dev.antigravity.fluidtransit.data.account.TransitAccountGateway
import dev.antigravity.fluidtransit.data.favorites.Favorites
import dev.antigravity.fluidtransit.data.places.SavedPlaces
import dev.antigravity.fluidtransit.data.routines.RoutineScheduler
import dev.antigravity.fluidtransit.data.routines.Routines
import dev.antigravity.fluidtransit.data.store.AssistantLeftovers
import dev.antigravity.fluidtransit.data.sync.TransitSyncCoordinator
import dev.antigravity.fluidtransit.ui.map.MapHttp
import dev.antigravity.fluidtransit.ui.widget.StopWidgetReceiver
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Il telefono perso: qualcuno chiede l'uscita da un altro dispositivo, e qui non deve restare niente.
 *
 * L'account e' quello vero dell'engine ([PampaAccountClient]) davanti a uno Store finto, e il coordinatore
 * e' quello che crea l'app: e' l'engine a decidere se l'uscita e' finita o va riprovata.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class UscitaDaRemotoTest {

    private lateinit var context: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store = FakeAccountStore(appPackage = "dev.antigravity.fluidtransit")
    private val client = PampaAccountClient({ store.host }, store, cache = MemoryCache(), elapsed = { store.elapsed })

    private class MemoryCache : AccountCache {
        private val values = ConcurrentHashMap<String, String>()
        override suspend fun read(key: String): String? = values[key]
        override suspend fun write(key: String, value: String?) {
            if (value == null) values.remove(key) else values[key] = value
        }
    }

    private inner class Gateway : TransitAccountGateway {
        override val packageName = "dev.antigravity.fluidtransit"
        override val state: StateFlow<AccountState> get() = client.state
        override val accountVisible: StateFlow<Boolean> = MutableStateFlow(true)
        override suspend fun refresh(): AccountState = client.refresh()
        override suspend fun token(audience: String, scopes: Set<String>): TokenResult = TokenResult.Offline
        override suspend fun appKey(purpose: KeyPurpose): AppKeyResult = AppKeyResult.Ok(1, mapOf(1 to ByteArray(32) { it.toByte() }))
        override fun places(): Flow<PlacesResult> = MutableStateFlow(PlacesResult.NoStore)
        override suspend fun placesAccess(): PlacesAccess = PlacesAccess.NO_STORE
        override fun placesRequestIntent(write: Boolean): Intent? = null
        override fun storeIntent(section: String): Intent? = null
        override fun onWiped(handler: suspend () -> Unit) = client.onWiped(handler)
    }

    /** Il telefono di una persona: i file della 1.4.2, l'account collegato, un registro e un widget. */
    @Before
    fun telefonoDiUnaPersona() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        // L'app lo avvia da se' perche' e' un `Configuration.Provider`; qui l'Application e' quella nuda.
        if (!WorkManager.isInitialized()) WorkManager.initialize(context, Configuration.Builder().build())
        val dati = File(requireNotNull(javaClass.classLoader!!.getResource("dati-1.4.2")).toURI())
        for (cartella in dati.listFiles { f -> f.isDirectory }!!) {
            cartella.copyRecursively(File(context.dataDir, cartella.name), overwrite = true)
        }
        AssistantLeftovers.clear(context)
        // Un numero solo di questa prova: Glance tiene aperto il file di ogni widget per tutto il processo.
        val widget = File(context.filesDir, "datastore/appWidget-12.preferences_pb")
        assertTrue(widget.renameTo(File(context.filesDir, "datastore/appWidget-$WIDGET.preferences_pb")))
        shadowOf(AppWidgetManager.getInstance(context)).addBoundWidget(
            WIDGET,
            AppWidgetProviderInfo().apply { provider = ComponentName(context, StopWidgetReceiver::class.java) },
        )

        // Qui la mappa vera non parte, e questi file non nascerebbero: si mettono per nome.
        for (nome in DELLA_MAPPA) {
            File(context.dataDir, nome).apply { parentFile!!.mkdirs() }.writeText("GetMap&BBOX=11.24,43.77,11.25,43.78")
        }
        // La copia di un archivio rovinato e un salvataggio a meta': gli stessi dati, sotto un altro nome.
        File(context.filesDir, "favorites.json.rotto").writeText("Stazione SMN")
        File(context.filesDir, "saved-places.json.part").writeText("Casa 43.77")
        File(context.cacheDir, "engine_updates/app.apk").apply { parentFile!!.mkdirs() }.writeText("uguale per tutti")
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Cache-Control", "max-age=86400").setBody("tessera"))
            val tessera = Request.Builder().url(server.url("/GetMap?BBOX=11.24,43.77,11.25,43.78")).build()
            MapHttp.client(context).newCall(tessera).execute().use { it.body!!.string() }
        }
        assertTrue("La tessera deve essere in cache, prima", MapHttp.client(context).cache!!.urls().hasNext())

        store.onNotice = { what -> runBlocking { client.onChanged(what) } }
        store.signIn("acc_1", "Ada")
        val coordinator = TransitSyncCoordinator.create(
            context = context,
            gateway = Gateway(),
            favorites = Favorites(context),
            savedPlaces = SavedPlaces(context),
            routines = Routines(context),
            scope = scope,
            onWipedCleanup = { RoutineScheduler.cancelAll(context) },
        )
        coordinator.start()
        coordinator.syncNow()
        File(context.noBackupFilesDir, TransitSyncCoordinator.BACKUP_FINGERPRINT_FILE).writeText("impronta")
        assertTrue(File(context.noBackupFilesDir, TransitSyncCoordinator.SYNC_DB_NAME).isFile)
        assertTrue("Le tracce ci devono essere, prima", TRACCE.all { traccia -> file().any { traccia in testo(it) } })
    }

    @After
    fun chiudi() {
        context.filesDir.setWritable(true)
        scope.cancel()
        client.close()
    }

    private fun file(): List<File> = context.dataDir.walkTopDown().filter { it.isFile }.toList()

    private fun testo(file: File): String = file.readBytes().toString(Charsets.UTF_8)

    /**
     * Tutti i file dell'app, uno per uno. Se qui ne compare uno nuovo la domanda e' una sola: dice qualcosa
     * della persona? Se si', va tolto in `handleRemoteWipe` o in `PersonalTraces`; se no, si aggiunge qui.
     */
    @Test
    fun `dopo l'uscita da remoto non resta niente della persona`() {
        store.remoteExit()

        assertTrue("Un aggiornamento a meta' non si tocca", File(context.cacheDir, "engine_updates/app.apk").isFile)
        val radice = context.dataDir
        val restano = file().map { it.relativeTo(radice).invariantSeparatorsPath }.toSortedSet()
        val imprevisti = restano.filterNot { nome -> nome in PREVISTI || PREVISTI_DA.any { nome.startsWith(it) } }
        assertEquals("File rimasti che nessuno ha previsto", emptyList<String>(), imprevisti)
        for (f in file()) for (traccia in TRACCE) {
            assertFalse("«$traccia» e' ancora in ${f.relativeTo(radice)}", traccia in testo(f))
        }
        // La cache delle tile e' una per processo e puo' stare nella cartella di un'altra prova: si chiede a lei.
        assertFalse(MapHttp.client(context).cache!!.urls().hasNext())
        assertEquals(RemoteWipeSyncResult.Confirmed(AccountState.SignedOut), runBlocking { client.syncRemoteWipe() })
    }

    /** Tornando in silenzio l'uscita risultava finita, e nessuno ci riprovava piu'. */
    @Test
    fun `se un archivio non si cancella l'uscita resta in sospeso e poi riprova`() {
        assertTrue(context.filesDir.setWritable(false))
        assumeFalse("Qui i permessi non fermano nessuno", runCatching { File(context.filesDir, "x").createNewFile() }.getOrDefault(false))
        store.remoteExit()
        assertTrue("Stazione SMN" in testo(File(context.filesDir, "favorites.json")))
        assertEquals(RemoteWipeSyncResult.PendingWipe, runBlocking { client.syncRemoteWipe() })

        assertTrue(context.filesDir.setWritable(true))
        store.elapsed += 120_000
        runBlocking { client.refresh() }
        assertTrue(Favorites(context).stops().isEmpty())
        assertTrue(SavedPlaces(context).load().isEmpty())
        assertTrue(Routines(context).list().isEmpty())
        assertFalse(File(context.filesDir, "recent-searches.json").exists())
        assertFalse(File(context.filesDir, "mbgl-offline.db").exists())
        assertEquals(RemoteWipeSyncResult.Confirmed(AccountState.SignedOut), runBlocking { client.syncRemoteWipe() })
    }

    private companion object {
        const val WIDGET = 4312

        /** Nomi, codici e coordinate che i file di partenza contengono. */
        val TRACCE = listOf("Stazione SMN", "9f3c1a7be2d40561", "Casa", "Scuola", "43.77", "11.24")

        /** L'archivio di MapLibre, le cartoline dell'engine, un viaggio condiviso, uno screenshot. */
        val DELLA_MAPPA = listOf(
            "files/mbgl-offline.db",
            "files/mbgl-offline.db-wal",
            "files/mbgl-offline.db-shm",
            "files/mbgl-offline.db-journal",
            "cache/fluid-map/cartolina.png",
            "cache/fluid-share/viaggio.png",
            "cache/fluid-feedback/schermata.png",
        )

        val PREVISTI = setOf(
            // Gli archivi restano, vuoti.
            "files/favorites.json",
            "files/saved-places.json",
            "files/routines.json",
            // Aspetto e scelte dell'app: non dicono dove va una persona.
            "files/datastore/fluid_engine.preferences_pb",
            "files/datastore/appWidget-$WIDGET.preferences_pb",
            "shared_prefs/aggiornamenti.xml",
            "shared_prefs/travel-mode.xml",
            "shared_prefs/map.xml",
            "shared_prefs/routine_alarms.xml",
            // Dell'engine: il nome a caso dell'installazione e le notifiche in programma.
            "no_backup/fluid_engine_install_id",
            "no_backup/fluid_notify.json",
            "no_backup/fluid_notify_open_key",
            // L'indice della cache delle tile: nomi in cifra, non indirizzi.
            "cache/tiles/journal",
            // Un aggiornamento che si sta scaricando: l'APK e' lo stesso per tutti.
            "cache/engine_updates/app.apk",
        )

        /** Il registro dei lavori di Android. */
        val PREVISTI_DA = listOf("no_backup/androidx.work.workdb")
    }
}
