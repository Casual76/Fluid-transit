package dev.antigravity.fluidtransit

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.glance.state.PreferencesGlanceStateDefinition
import dev.antigravity.fluidengine.storage.EngineConfigCache
import dev.antigravity.fluidengine.storage.EngineSettingsStore
import dev.antigravity.fluidtransit.data.favorites.Favorites
import dev.antigravity.fluidtransit.data.nav.TravelModeStore
import dev.antigravity.fluidtransit.data.places.SavedPlaces
import dev.antigravity.fluidtransit.data.routines.Routines
import dev.antigravity.fluidtransit.data.update.UpdateHolder
import dev.antigravity.fluidtransit.ui.map.MapPrefs
import dev.antigravity.fluidtransit.ui.map.RecentSearches
import dev.antigravity.fluidtransit.ui.widget.KEY_STOP_HASH
import dev.antigravity.fluidtransit.ui.widget.KEY_STOP_NAME
import dev.antigravity.fluidtransit.data.routines.RoutineScheduler
import dev.antigravity.fluidtransit.data.store.AssistantLeftovers
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Tutto quello che la 1.4.2 lascia sul telefono, letto coi lettori veri dell'app e scritto una voce
 * per riga. Lo stesso testo sta nel generatore che gira sul codice della 1.4.2.
 */
internal object Istantanea142 {
    const val WIDGET = "appWidget-12"

    private val aperti = HashMap<String, DataStore<Preferences>>()

    /** Un file DataStore si apre una volta sola per processo, come fa Glance. */
    fun widgetStore(context: Context): DataStore<Preferences> = aperti.getOrPut(context.dataDir.path) {
        runBlocking { PreferencesGlanceStateDefinition.getDataStore(context, WIDGET) }
    }

    fun leggi(context: Context): String = buildString {
        fun riga(chiave: String, valore: Any?) = append(chiave).append(" = ").append(valore).append('\n')
        val stelle = Favorites(context)
        stelle.stops().forEachIndexed { i, s -> riga("fermata.$i", "${s.idHashHex}|${s.name}") }
        stelle.routes().forEachIndexed { i, r -> riga("linea.$i", "${r.idHashHex}|${r.shortName}|${r.colorRgb}") }
        SavedPlaces(context).load().forEachIndexed { i, p ->
            riga("posto.$i", "${p.id}|${p.label}|${p.lat}|${p.lon}")
        }
        Routines(context).list().forEachIndexed { i, r ->
            riga(
                "routine.$i",
                listOf(
                    r.id, r.label, r.fromLat, r.fromLon, r.toLat, r.toLon, r.toName, r.days.sorted(), r.anchor,
                    r.anchorMinutes, r.enabled, r.lastAdviceEpoch, r.lastAdviceText, r.lastComputeEpoch,
                ).joinToString("|"),
            )
        }
        RecentSearches(context).load().forEachIndexed { i, e ->
            riga("ricerca.$i", "${e.kind}|${e.key}|${e.title}|${e.subtitle}|${e.colorRgb}|${e.lat}|${e.lon}")
        }
        val mappa = MapPrefs(context)
        riga("mappa.vista", mappa.mode)
        riga("mappa.filtro", mappa.filter)
        riga("mappa.inquadratura", mappa.camera?.joinToString("|"))
        riga("viaggio", TravelModeStore(context).mode)
        riga("aggiornamenti.beta", aggiornamenti(context).beta)
        val sveglie = context.getSharedPreferences("routine_alarms", Context.MODE_PRIVATE).all
        for (k in sveglie.keys.sorted()) riga("sveglia.$k", sveglie[k])
        runBlocking {
            val s = EngineSettingsStore(context).settings.first()
            riga(
                "aspetto",
                listOf(
                    s.themeMode, s.accentMode, s.customAccentName, s.dynamicColorEnabled, s.amoledEnabled,
                    s.hapticsEnabled,
                ).joinToString("|"),
            )
            val c = EngineConfigCache(context).cached.first()
            riga("manifest", "${c?.fetchedAtEpochMillis}|${c?.raw}")
            val w = widgetStore(context).data.first()
            riga("widget", "${w[KEY_STOP_HASH]}|${w[KEY_STOP_NAME]}")
        }
    }

    fun aggiornamenti(context: Context): UpdateHolder {
        val fermo = CoroutineScope(Job().apply { cancel() })
        return UpdateHolder(context, fermo, "https://example.invalid/m.json", "app", "1.4.2", "prova")
    }
}

/**
 * L'aggiornamento dalla versione pubblicata. I file in `dati-1.4.2` non sono scritti a mano: li ha
 * prodotti il codice della 1.4.2 (tag `stable-fluid-transit-v1.4.2`), e `attesi.txt` e' quello che lei
 * stessa ci rileggeva. Come rifarli sta in `dati-1.4.2/LEGGIMI.md`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class Aggiornamento142Test {

    private lateinit var context: Context
    private lateinit var attesi: String

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        val dati = File(requireNotNull(javaClass.classLoader!!.getResource("dati-1.4.2")).toURI())
        attesi = File(dati, "attesi.txt").readText()
        for (cartella in dati.listFiles { f -> f.isDirectory }!!) {
            cartella.copyRecursively(File(context.dataDir, cartella.name), overwrite = true)
        }
        dimenticaImpostazioniAperte()
    }

    @After
    fun tearDown() = dimenticaImpostazioniAperte()

    /** Il file delle impostazioni si apre una volta per processo: senza, si leggerebbe quello di un altro test. */
    private fun dimenticaImpostazioniAperte() {
        val campo = Class.forName("dev.antigravity.fluidengine.storage.EngineStoreKt")
            .getDeclaredField("fluidEngineStore\$delegate").apply { isAccessible = true }
        val delegato = campo.get(null)
        delegato.javaClass.getDeclaredField("INSTANCE").apply { isAccessible = true }.set(delegato, null)
    }

    @Test
    fun `chi aggiorna dalla 1_4_2 ritrova tutto, voce per voce`() {
        assertEquals(attesi, Istantanea142.leggi(context))

        // E quello che si aggiunge dopo non porta via il resto.
        Favorites(context).toggleStop("1111111111111111", "Nuova")
        SavedPlaces(context).add("Palestra", 43.7, 11.3)
        Routines(context).update(1_730_000_000_002L) { it.withEnabled(false) }
        val dopo = Istantanea142.leggi(context).lines().toSet()
        val perse = attesi.lines().filter { it !in dopo }
        assertEquals("Deve cambiare solo la routine messa in pausa: $perse", 1, perse.size)
        assertTrue(perse.single().startsWith("routine.1 = 1730000000002|"))
    }

    /**
     * Il launcher ricorda l'icona col nome del componente. Se cambia (un alias, un'activity rinominata),
     * su qualche telefono l'aggiornamento la toglie dalla Home.
     */
    @Test
    fun `l'icona sulla Home resta quella della 1_4_2`() {
        val apri = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(context.packageName)
        val icone = context.packageManager.queryIntentActivities(apri, PackageManager.MATCH_DISABLED_COMPONENTS)
        assertEquals(
            listOf("dev.antigravity.fluidtransit.MainActivity"),
            icone.map { it.activityInfo.name },
        )
        assertTrue(icone.single().activityInfo.enabled)
    }

    @Test
    fun `le routine della 1_4_2 tornano armate e quella in pausa no`() {
        RoutineScheduler.rescheduleMissing(context)
        val sveglie = context.getSharedPreferences("routine_alarms", Context.MODE_PRIVATE)
        assertNotNull(sveglie.getString("1730000000001", null))
        assertNotNull(sveglie.getString("1730000000002", null))
        assertNull(sveglie.getString("1730000000003", null))
        assertEquals(20_030L, sveglie.getLong("notified:1730000000001", -1L))
    }

    @Test
    fun `le chiavi dell'assistente di prima si cancellano e il resto no`() {
        val chiavi = File(context.filesDir, "datastore/ai_keys.preferences_pb")
        assertTrue("I dati di prova devono avere le chiavi vecchie", chiavi.isFile)
        repeat(2) { AssistantLeftovers.clear(context) }
        assertFalse(chiavi.exists())
        assertFalse(File(context.filesDir, "datastore/ai.preferences_pb").exists())
        assertFalse(File(context.filesDir, "ai").exists())
        assertEquals(attesi, Istantanea142.leggi(context))
    }
}
