package dev.antigravity.fluidtransit

import android.app.AlarmManager
import android.app.Application
import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import dev.antigravity.fluidtransit.data.favorites.Favorites
import dev.antigravity.fluidtransit.data.nav.TravelMode
import dev.antigravity.fluidtransit.data.nav.TravelModeStore
import dev.antigravity.fluidtransit.data.places.SavedPlaces
import dev.antigravity.fluidtransit.data.routines.RoutineScheduler
import dev.antigravity.fluidtransit.data.routines.Routines
import dev.antigravity.fluidtransit.data.store.AssistantLeftovers
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

/**
 * Che cosa passa al telefono nuovo, col backup di Google o col trasferimento via cavo.
 *
 * Le regole le legge `FullBackup.BackupScheme`, la classe con cui Android decide davvero, dal manifest
 * dell'app: non una nostra lettura dell'XML, che potrebbe perdonare un errore che lui non perdona.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PassaggioDiTelefonoTest {

    private lateinit var context: Context

    /** I dati della persona. Tutto il resto resta sul telefono vecchio. */
    private val passano = setOf(
        "files/favorites.json",
        "files/saved-places.json",
        "files/routines.json",
        "files/datastore/fluid_engine.preferences_pb",
        "shared_prefs/travel-mode.xml",
        "shared_prefs/map.xml",
        "shared_prefs/aggiornamenti.xml",
    )

    /** Quello che nella 2.0 si aggiunge ai file della 1.4.2, coi nomi veri dell'app e dell'engine. */
    private val restano = listOf(
        "files/bundles/active.ftb",
        "files/bundles/active.meta.json",
        "files/luoghi.bin",
        "files/luoghi.meta.json",
        "files/mbgl-offline.db",
        "files/datastore/pampa_account.preferences_pb",
        "files/datastore/GlanceAppWidgetManager.preferences_pb",
        "shared_prefs/pampa_account_hint.xml",
        "shared_prefs/fluid_engine_first_frame.xml",
        "shared_prefs/fluid_engine_settings_hint.xml",
        "shared_prefs/fluid-share-recents.xml",
        "no_backup/fluid_sync.db",
        "no_backup/fluid_sync_owner.json",
        "databases/altro.db",
    )

    @Before
    fun telefonoVecchio() {
        context = ApplicationProvider.getApplicationContext()
        val dati = File(requireNotNull(javaClass.classLoader!!.getResource("dati-1.4.2")).toURI())
        for (cartella in dati.listFiles { f -> f.isDirectory }!!) {
            cartella.copyRecursively(File(context.dataDir, cartella.name), overwrite = true)
        }
        for (nome in restano) {
            File(context.dataDir, nome).apply { parentFile!!.mkdirs() }.writeBytes(ByteArray(64) { (it * 37 + 11).toByte() })
        }
    }

    /**
     * I file che Android copierebbe adesso, come percorsi dentro la cartella dell'app. [garanzie] e' quello
     * che offre chi copia: una riga vale solo se le ha tutte quelle che chiede.
     */
    private fun copiati(destinazione: Int, garanzie: Int): Set<String> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.applicationInfo.javaClass.getField("dataExtractionRulesRes").setInt(context.applicationInfo, regoleDelManifest())
        }
        val classe = Class.forName("android.app.backup.FullBackup\$BackupScheme")
        // Fino ad Android 11 le regole erano una sola, e il costruttore non chiedeva la destinazione.
        val costruttore = classe.declaredConstructors.single { it.parameterCount in 1..2 }.apply { isAccessible = true }
        val regole = if (costruttore.parameterCount == 1) costruttore.newInstance(context) else costruttore.newInstance(context, destinazione)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Da Android 12 la condizione vale per tutto l'elenco, e non riga per riga.
            val permesso = classe.getDeclaredMethod("isFullBackupEnabled", Int::class.javaPrimitiveType).apply { isAccessible = true }
            if (permesso.invoke(regole, garanzie) != true) return emptySet()
        }
        fun leggi(voce: Any, nome: String): Any? = voce.javaClass.getDeclaredMethod(nome).apply { isAccessible = true }.invoke(voce)
        // Android guarda nella cartella protetta dal blocco schermo, che sul telefono e' quella dell'app. In
        // queste prove e' un'altra: si traducono i percorsi.
        val radice = context.dataDir.canonicalFile
        val protetta = (Context::class.java.getMethod("createCredentialProtectedStorageContext").invoke(context) as Context)
            .dataDir.canonicalFile
        fun percorsi(voci: Iterable<*>): List<File> =
            voci.map { voce -> File(radice, File(leggi(voce!!, "getPath") as String).relativeTo(protetta).path) }
        fun chiama(nome: String): Any? = classe.getDeclaredMethod(nome).apply { isAccessible = true }.invoke(regole)
        val righe = (chiama("maybeParseAndGetCanonicalIncludePaths") as Map<*, *>).values.flatMap { it as Set<*> }
        assertTrue("Senza un elenco Android copia tutto", righe.isNotEmpty())
        val inclusi = percorsi(righe.filter { val chieste = leggi(it!!, "getRequiredFlags") as Int; chieste and garanzie == chieste })
        val esclusi = percorsi(chiama("maybeParseAndGetCanonicalExcludePaths") as Set<*>)
        return radice.walkTopDown().filter { it.isFile }
            .filter { file -> inclusi.any { file.startsWith(it) } && esclusi.none { file.startsWith(it) } }
            .map { it.relativeTo(radice).invariantSeparatorsPath }
            .toSet()
    }

    /**
     * L'id delle regole scritto nel manifest compilato dell'app, zero se non c'e'. Chi legge i manifest in
     * queste prove non conosce ancora questa voce, e la lascerebbe vuota.
     */
    private fun regoleDelManifest(): Int {
        context.assets.openXmlResourceParser("AndroidManifest.xml").use { manifest ->
            while (manifest.next() != XmlPullParser.END_DOCUMENT) {
                if (manifest.eventType == XmlPullParser.START_TAG && manifest.name == "application") {
                    return manifest.getAttributeResourceValue("http://schemas.android.com/apk/res/android", "dataExtractionRules", 0)
                }
            }
        }
        return 0
    }

    @Test
    fun `passano i dati della persona e niente altro, dal cavo e da Google`() {
        assertEquals(passano, copiati(CAVO, VIA_CAVO))
        assertEquals(passano, copiati(GOOGLE, CIFRATO))
    }

    /** Senza blocco schermo Android non ha una chiave, e a Google salirebbero leggibili Casa e il lavoro. */
    @Test
    fun `senza blocco schermo a Google non va niente`() {
        assertEquals(emptySet<String>(), copiati(GOOGLE, 0))
    }

    @Test
    @Config(sdk = [30])
    fun `su Android 11 passano le stesse cose`() {
        assertEquals(passano, copiati(GOOGLE, CIFRATO))
        assertEquals(passano, copiati(GOOGLE, VIA_CAVO))
        assertEquals(emptySet<String>(), copiati(GOOGLE, 0))
    }

    /**
     * Il telefono nuovo apre l'app con quello che e' arrivato: i dati ci sono, l'account no, e le sveglie
     * delle routine si armano qui invece di credersi gia' armate di la'.
     */
    @Test
    fun `sul telefono nuovo i dati ci sono, l'account no e le sveglie si armano da capo`() {
        val arrivati = copiati(CAVO, VIA_CAVO)
        context.dataDir.walkBottomUp().filter { it.isFile }
            .filter { it.relativeTo(context.dataDir).invariantSeparatorsPath !in arrivati }
            .forEach { assertTrue(it.delete()) }

        assertEquals(3, Favorites(context).stops().size)
        assertEquals(2, Favorites(context).routes().size)
        assertEquals(2, SavedPlaces(context).load().size)
        assertEquals(TravelMode.PRECISO, TravelModeStore(context).mode)
        assertFalse(context.getSharedPreferences("pampa_account_hint", Context.MODE_PRIVATE).contains("inside"))

        val sveglie = context.getSharedPreferences("routine_alarms", Context.MODE_PRIVATE)
        assertTrue(sveglie.all.isEmpty())
        AssistantLeftovers.clear(context)
        RoutineScheduler.rescheduleMissing(context)
        val accese = Routines(context).list().filter { it.enabled }
        assertTrue(accese.isNotEmpty())
        for (r in accese) assertTrue("La routine ${r.id} non ha una sveglia", sveglie.contains(r.id.toString()))
        assertTrue(shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms.isNotEmpty())
    }

    /**
     * Chi ha cambiato telefono con una versione senza regole ha gia' ricevuto le chiavi dell'assistente
     * vecchio, cifrate con una chiave rimasta di la'. L'avvio le toglie senza provare ad aprirle.
     */
    @Test
    fun `un file cifrato su un altro telefono non ferma l'avvio e se ne va`() {
        val chiavi = File(context.filesDir, "datastore/ai_keys.preferences_pb")
        for (contenuto in listOf(chiavi.readBytes(), ByteArray(512) { (it * 91 + 5).toByte() })) {
            chiavi.writeBytes(contenuto)
            assertNull(runCatching { AssistantLeftovers.clear(context) }.exceptionOrNull())
            assertFalse(chiavi.exists())
        }
        assertEquals(3, Favorites(context).stops().size)
    }

    private companion object {
        // BackupAnnotations.BackupDestination, nascosta alle app.
        const val GOOGLE = 0
        const val CAVO = 1

        // BackupAgent.FLAG_CLIENT_SIDE_ENCRYPTION_ENABLED e FLAG_DEVICE_TO_DEVICE_TRANSFER.
        const val CIFRATO = 1
        const val VIA_CAVO = 2
    }
}
