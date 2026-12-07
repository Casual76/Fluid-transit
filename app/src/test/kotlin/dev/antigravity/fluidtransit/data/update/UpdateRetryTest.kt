package dev.antigravity.fluidtransit.data.update

import dev.antigravity.fluidengine.foundation.AvailableAppUpdate
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Comportamento di [UpdateCheckCoordinator] con la tenuta offline di
 * `EngineNetwork.steady` (2,5 s): ritorno rete mentre un controllo e' in volo
 * e micro-cadute piu' corte della tenuta.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UpdateRetryTest {

    @Test
    fun `il ritorno rete durante un controllo in volo fallito rilancia subito alla fine`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val firstAttempt = CompletableDeferred<Result<AvailableAppUpdate?>>()
        var attempts = 0
        var online = false

        val coordinator = UpdateCheckCoordinator(
            scope = this,
            ioDispatcher = dispatcher,
            isOnline = { online },
            performCheck = {
                attempts++
                if (attempts == 1) firstAttempt.await() else Result.success(null)
            },
            nowMs = { testScheduler.currentTime },
        )

        coordinator.check()
        runCurrent()
        assertTrue(coordinator.checking.value)
        assertEquals(1, attempts)

        // La rete torna mentre il primo controllo sta ancora andando in timeout.
        online = true
        coordinator.onNetworkReturned()
        runCurrent()
        assertEquals("non parte in parallelo al primo giro", 1, attempts)

        // Il primo giro fallisce: il segnale salvato deve far ripartire subito il secondo.
        firstAttempt.complete(Result.failure(IOException("timeout")))
        runCurrent()

        assertEquals(2, attempts)
        assertFalse(coordinator.checking.value)
        assertNull(coordinator.lastError.value)
    }

    @Test
    fun `il ritorno rete durante un controllo in volo riuscito non rilancia inutilmente`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val firstAttempt = CompletableDeferred<Result<AvailableAppUpdate?>>()
        var attempts = 0

        val coordinator = UpdateCheckCoordinator(
            scope = this,
            ioDispatcher = dispatcher,
            isOnline = { true },
            performCheck = {
                attempts++
                firstAttempt.await()
            },
            nowMs = { testScheduler.currentTime },
        )

        coordinator.check()
        runCurrent()
        coordinator.onNetworkReturned()
        firstAttempt.complete(Result.success(null))
        runCurrent()

        assertEquals(1, attempts)
        assertNull(coordinator.lastError.value)
    }

    @Test
    fun `una micro-caduta assorbita dalla tenuta offline riprova una sola volta dopo la tenuta`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var attempts = 0

        val coordinator = UpdateCheckCoordinator(
            scope = this,
            ioDispatcher = dispatcher,
            isOnline = { true },
            performCheck = {
                attempts++
                if (attempts == 1) Result.failure(IOException("connection reset")) else Result.success(null)
            },
            nowMs = { testScheduler.currentTime },
        )

        coordinator.check()
        runCurrent()
        assertEquals(1, attempts)
        assertFalse("la UI non resta appesa a checking durante l'attesa del micro-retry", coordinator.checking.value)

        // Prima della scadenza del micro-retry non riprova ancora.
        advanceTimeBy(UpdateCheckCoordinator.MICRO_DROP_RETRY_MS - 500L)
        runCurrent()
        assertEquals(1, attempts)

        // Oltre la finestra di tenuta, con rete ancora su, riprova una volta e riesce.
        advanceTimeBy(500L)
        runCurrent()
        assertEquals(2, attempts)
        assertNull(coordinator.lastError.value)
    }

    @Test
    fun `se la rete cade davvero non parte il micro-retry a vuoto ma riparte al ritorno`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var attempts = 0
        var online = true

        val coordinator = UpdateCheckCoordinator(
            scope = this,
            ioDispatcher = dispatcher,
            isOnline = { online },
            performCheck = {
                attempts++
                if (attempts == 1) Result.failure(IOException("Unable to resolve host")) else Result.success(null)
            },
            nowMs = { testScheduler.currentTime },
        )

        coordinator.check()
        runCurrent()
        assertEquals(1, attempts)

        // La caduta dura oltre la tenuta: online diventa false prima che scatti il micro-retry.
        online = false
        advanceTimeBy(UpdateCheckCoordinator.MICRO_DROP_RETRY_MS + 1_000L)
        runCurrent()
        assertEquals("offline: nessun micro-retry a vuoto", 1, attempts)

        // Quando la rete torna, onNetworkReturned rilancia subito.
        online = true
        coordinator.onNetworkReturned()
        runCurrent()
        assertEquals(2, attempts)
        assertNull(coordinator.lastError.value)
    }

    @Test
    fun `se anche il micro-retry fallisce non parte un terzo tentativo`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        var attempts = 0

        val coordinator = UpdateCheckCoordinator(
            scope = this,
            ioDispatcher = dispatcher,
            isOnline = { true },
            performCheck = {
                attempts++
                Result.failure(IOException("503"))
            },
            nowMs = { testScheduler.currentTime },
        )

        coordinator.check()
        runCurrent()
        assertEquals(1, attempts)

        advanceTimeBy(UpdateCheckCoordinator.MICRO_DROP_RETRY_MS)
        runCurrent()
        assertEquals(2, attempts)

        // Anche lasciando scorrere molto piu' tempo non deve scattare un terzo giro.
        advanceTimeBy(UpdateCheckCoordinator.MICRO_DROP_RETRY_MS * 5)
        runCurrent()
        assertEquals(2, attempts)
    }
}
