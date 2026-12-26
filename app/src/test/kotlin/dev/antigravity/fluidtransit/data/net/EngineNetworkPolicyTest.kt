package dev.antigravity.fluidtransit.data.net

import dev.antigravity.fluidengine.foundation.FluidConditions
import dev.antigravity.fluidengine.foundation.FluidDeviceConditions
import dev.antigravity.fluidengine.foundation.FluidWork
import dev.antigravity.fluidengine.net.EngineNetwork
import dev.antigravity.fluidengine.net.EngineNetworkDefaults
import dev.antigravity.fluidengine.net.EngineNetworkState
import dev.antigravity.fluidtransit.collectOnlineTransitions
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regole di rete dell'engine (F8.20) e collegamento in FluidTransitApp:
 * tenuta anti-lampeggio sul passaggio online -> offline, stato iniziale
 * neutrale di FluidDeviceConditions e segnale di ritorno rete.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class EngineNetworkPolicyTest {

    @After
    fun tearDown() {
        FluidDeviceConditions.reset()
    }

    @Test
    fun `una caduta piu' corta della tenuta non fa lampeggiare offline`() = runTest {
        val raw = MutableSharedFlow<EngineNetworkState>(extraBufferCapacity = 8)
        val seen = mutableListOf<EngineNetworkState>()
        val collector = launch {
            EngineNetwork.steady(
                raw = raw,
                graceMillis = EngineNetworkDefaults.OfflineGraceMillis,
                now = { testScheduler.currentTime },
            ).collect { seen += it }
        }
        runCurrent()

        val online = EngineNetworkState.of(hasInternet = true, validated = true, notMetered = true)
        raw.tryEmit(online)
        runCurrent()
        assertEquals(listOf(online), seen)

        raw.tryEmit(EngineNetworkState.Offline)
        advanceTimeBy(EngineNetworkDefaults.OfflineGraceMillis - 500L)
        runCurrent()
        assertEquals("sotto la soglia di tenuta resta online", listOf(online), seen)

        raw.tryEmit(online)
        advanceTimeBy(EngineNetworkDefaults.OfflineGraceMillis)
        runCurrent()
        assertEquals("il rientro annulla la caduta", listOf(online), seen)

        collector.cancel()
    }

    @Test
    fun `una caduta oltre la tenuta diventa offline e il ritorno e' immediato`() = runTest {
        val raw = MutableSharedFlow<EngineNetworkState>(extraBufferCapacity = 8)
        val seen = mutableListOf<EngineNetworkState>()
        val collector = launch {
            EngineNetwork.steady(
                raw = raw,
                graceMillis = EngineNetworkDefaults.OfflineGraceMillis,
                now = { testScheduler.currentTime },
            ).collect { seen += it }
        }
        runCurrent()

        val online = EngineNetworkState.of(hasInternet = true, validated = true, notMetered = true)
        raw.tryEmit(online)
        runCurrent()

        raw.tryEmit(EngineNetworkState.Offline)
        advanceTimeBy(EngineNetworkDefaults.OfflineGraceMillis)
        runCurrent()
        assertEquals(listOf(online, EngineNetworkState.Offline), seen)

        raw.tryEmit(online)
        runCurrent()
        assertEquals(listOf(online, EngineNetworkState.Offline, online), seen)

        collector.cancel()
    }

    @Test
    fun `FluidDeviceConditions parte sconosciuto senza bloccare e aggiorna online e offline`() {
        FluidDeviceConditions.reset()
        assertFalse(FluidDeviceConditions.current.known)
        assertTrue(FluidDeviceConditions.allows(FluidWork.Sync).allowed)

        FluidDeviceConditions.publish(FluidConditions.Offline)
        assertTrue(FluidDeviceConditions.current.known)
        assertFalse(FluidDeviceConditions.current.online)
        assertTrue(FluidDeviceConditions.allows(FluidWork.Sync).waiting)

        FluidDeviceConditions.publish(FluidConditions(online = true, connected = true, known = true))
        assertTrue(FluidDeviceConditions.current.online)
        assertTrue(FluidDeviceConditions.allows(FluidWork.Sync).allowed)
    }

    @Test
    fun `dal Wi-Fi ai dati senza caduta si avvisa una volta sola il primo scarico`() = runTest {
        val wifi = FluidConditions(online = true, metered = false)
        val mobile = wifi.copy(metered = true)
        var changes = 0
        var returns = 0
        collectOnlineTransitions(
            states = flowOf(FluidConditions.Unknown, wifi, mobile, mobile.copy(charging = true)),
            onOnlineChange = { assertTrue(it) },
            onNetworkReturned = { returns++ },
            onNetworkChanged = { changes++ },
        )
        assertEquals(1, changes)
        assertEquals(0, returns)
    }

    @Test
    fun `collectOnlineTransitions ignora Unknown e avvisa il ritorno rete dopo una caduta`() = runTest {
        val states = MutableStateFlow(FluidConditions.Unknown)
        val online = MutableStateFlow(true)
        var returns = 0
        var onlineAtReturn = false

        val job = launch {
            collectOnlineTransitions(
                states = states,
                onOnlineChange = { online.value = it },
                onNetworkReturned = {
                    onlineAtReturn = online.value
                    returns++
                },
            )
        }
        runCurrent()

        // Stato iniziale Unknown: online resta true e nessun falso ritorno rete.
        assertTrue(online.value)
        assertEquals(0, returns)

        // Prima lettura nota online: nessun ritorno rete.
        states.value = FluidConditions(online = true, connected = true, known = true)
        runCurrent()
        assertTrue(online.value)
        assertEquals(0, returns)

        // Cambio di altra condizione mentre resta online (es. carica): nessun ritorno rete.
        states.value = FluidConditions(online = true, connected = true, charging = true, known = true)
        runCurrent()
        assertEquals(0, returns)

        // Caduta rete: online diventa false.
        states.value = FluidConditions.Offline
        runCurrent()
        assertFalse(online.value)
        assertEquals(0, returns)

        // Ritorno rete: online torna true prima di invocare onNetworkReturned.
        states.value = FluidConditions(online = true, connected = true, known = true)
        runCurrent()
        assertTrue(online.value)
        assertTrue(onlineAtReturn)
        assertEquals(1, returns)

        job.cancel()
    }
}
