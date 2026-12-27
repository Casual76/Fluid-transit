package dev.antigravity.fluidtransit

import android.app.AlarmManager
import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.ui.fluid.FluidNotification
import dev.antigravity.fluidengine.ui.fluid.FluidNotificationHost
import dev.antigravity.fluidengine.ui.fluid.FluidNotificationHostState
import dev.antigravity.fluidengine.ui.fluid.rememberFluidNotificationHostState
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.antigravity.fluidtransit.data.routines.RoutineReceiver
import dev.antigravity.fluidtransit.data.routines.Routines
import dev.antigravity.fluidtransit.data.routines.saveAndSchedule
import dev.antigravity.fluidtransit.data.store.SaveResult
import dev.antigravity.fluidtransit.routing.SaveText
import dev.antigravity.fluidtransit.ui.common.savedOrWarn
import dev.antigravity.fluidtransit.ui.theme.FluidTransitTheme
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "it-rIT-w411dp-h891dp-xxhdpi")
class SaveNoticeTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var scope: CoroutineScope
    private lateinit var host: FluidNotificationHostState

    @Before
    fun preparaAvvisi() {
        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(), systemBars = false) {
                scope = rememberCoroutineScope()
                host = rememberFluidNotificationHostState()
                Box(Modifier.fillMaxSize()) {
                    FluidNotificationHost(state = host, backdrop = rememberGlassBackdrop())
                }
            }
        }
    }

    @Test
    fun `il secondo tentativo salva una routine arma una sveglia e ritira l'errore in coda`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val file = File(context.filesDir, "prova.json")
        val store = Routines(file)
        val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
        fun sveglie() = alarms.scheduledAlarms.mapNotNull { alarm ->
            val intent = shadowOf(alarm.operation ?: return@mapNotNull null).savedIntent
            if (intent.component?.className == RoutineReceiver::class.java.name) intent.getLongExtra("id", -1) else null
        }
        fun salva(id: Long): Boolean {
            val r = Routines.Routine(id, "Casa", 43.7, 11.2, 43.8, 11.3, "Casa", setOf(1), "depart", 465, true)
            return store.saveAndSchedule(context, r).savedOrWarn(scope, host)
        }

        compose.runOnIdle {
            scope.launch { host.show(FluidNotification("prima", "Prima", "Attendi", durationMillis = 60_000L)) }
        }
        compose.onNodeWithText("Prima").assertIsDisplayed()
        assertTrue(File(file.path + ".part").mkdir())
        compose.runOnIdle { assertFalse(salva(1)) }
        assertTrue(sveglie().isEmpty())
        compose.runOnIdle {
            assertTrue(salva(2))
            assertTrue(host.cancel("prima"))
            scope.launch { host.show(FluidNotification("dopo", "Dopo", "Finito")) }
        }
        assertEquals(listOf(2L), store.list().map { it.id })
        assertEquals(listOf(2L), sveglie())
        // La scheda seguente deve comparire subito, senza passare dall'errore.
        compose.onNodeWithText("Dopo").assertIsDisplayed()
        compose.onNodeWithText(SaveText.TITLE).assertDoesNotExist()
    }

    @Test
    fun `se cambia la causa si legge solo il rimedio attuale`() {
        compose.runOnIdle { SaveResult.WRITE_FAILED.savedOrWarn(scope, host) }
        compose.onNodeWithText(SaveText.WRITE_FAILED).assertIsDisplayed()
        compose.runOnIdle { SaveResult.READ_FAILED.savedOrWarn(scope, host) }
        compose.onNodeWithText(SaveText.READ_FAILED).assertIsDisplayed()
        compose.onNodeWithText(SaveText.WRITE_FAILED).assertDoesNotExist()
    }
}
