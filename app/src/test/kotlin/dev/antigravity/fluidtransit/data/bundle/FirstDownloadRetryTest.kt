package dev.antigravity.fluidtransit.data.bundle

import dev.antigravity.fluidtransit.data.bundle.BundleManager.BundleState
import dev.antigravity.fluidtransit.data.bundle.BundleRefreshPolicy.Network
import dev.antigravity.fluidtransit.data.net.Metered
import java.io.EOFException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstDownloadRetryTest {
    @Test
    fun `se Metered non risponde il rientro puo' ancora riprovare sulla rete disponibile`() = runTest {
        val state = MutableStateFlow<BundleState>(BundleState.Failed("timeout"))
        val retry = FirstDownloadRetry(Mutex())
        val choices = mutableListOf<Network>()
        suspend fun trigger(network: Metered.Connection?) {
            retry.run(state, automatic = true, awaitNetwork = { network }) { metered ->
                choices += firstDownloadNetwork(state.value, metered, approved = false)
            }
        }
        trigger(null)
        assertTrue(choices.isEmpty())
        trigger(Metered.Connection(7L, metered = false))
        trigger(Metered.Connection(7L, metered = false))
        assertEquals(listOf(Network.Free), choices)
        trigger(Metered.Connection(8L, metered = true))
        assertEquals(listOf(Network.Free, Network.AskFirst), choices)
    }

    @Test
    fun `se Internet torna sullo stesso Wi-Fi si riprova`() = runTest {
        val state = MutableStateFlow<BundleState>(BundleState.Failed("timeout"))
        val retry = FirstDownloadRetry(Mutex())
        var attempts = 0
        suspend fun trigger(returned: Boolean) =
            retry.run(state, automatic = true, networkReturned = returned, awaitNetwork = { Metered.Connection(7L, false) }) {
                attempts++
            }
        trigger(returned = false)
        trigger(returned = false)
        assertEquals("Tornare nell'app non basta", 1, attempts)
        trigger(returned = true)
        assertEquals(2, attempts)
    }

    @Test
    fun `Internet tornato con Metered muto lascia riprovare il rientro sullo stesso Wi-Fi`() = runTest {
        val state = MutableStateFlow<BundleState>(BundleState.Failed("timeout"))
        val retry = FirstDownloadRetry(Mutex())
        var attempts = 0
        suspend fun trigger(network: Metered.Connection?, returned: Boolean) =
            retry.run(state, automatic = true, networkReturned = returned, awaitNetwork = { network }) { attempts++ }
        trigger(Metered.Connection(7L, false), returned = false)
        trigger(null, returned = true)
        assertEquals(1, attempts)
        trigger(Metered.Connection(7L, false), returned = false)
        assertEquals(2, attempts)
    }

    @Test
    fun `due rientri insieme fanno un solo scarico anche se fallisce di nuovo`() = runTest {
        val state = MutableStateFlow<BundleState>(BundleState.Failed("timeout"))
        val retry = FirstDownloadRetry(Mutex())
        val finish = CompletableDeferred<Unit>()
        var attempts = 0
        fun trigger() = launch(start = CoroutineStart.UNDISPATCHED) {
            retry.run(state, automatic = true, awaitNetwork = { Metered.Connection(7L, false) }) {
                attempts++
                state.value = BundleState.Downloading(0f)
                finish.await()
                state.value = BundleState.Failed("Connection reset")
            }
        }
        val foreground = trigger()
        val again = trigger()
        assertEquals(1, attempts)
        finish.complete(Unit)
        foreground.join()
        again.join()
        assertEquals(1, attempts)

        // La rete cambia davvero, anche se il secondo Wi-Fi ha lo stesso costo.
        retry.run(state, automatic = true, awaitNetwork = { Metered.Connection(8L, false) }) { attempts++ }
        assertEquals(2, attempts)
        retry.run(state, automatic = false, awaitNetwork = { Metered.Connection(8L, false) }) { attempts++ }
        assertEquals("Riprova resta disponibile", 3, attempts)
    }

    @Test
    fun `al ritorno della rete si riprova solo dopo un'interruzione del primo scarico`() {
        for (error in listOf(
            UnknownHostException(), SocketTimeoutException(), EOFException(),
            IOException("Connection reset by peer"), IOException(UnknownHostException()),
        )) {
            val state = BundleState.Failed("", BundleFailure.isNetworkFailure(error))
            assertTrue(canRetryFirstDownload(state, automatic = true))
        }
        for (message in listOf("ENOSPC", "sha256 diverso", "HTTP 503", "bundle senza corse")) {
            val state = BundleState.Failed(message, BundleFailure.isNetworkFailure(IOException(message)))
            assertFalse(canRetryFirstDownload(state, automatic = true))
            assertTrue(canRetryFirstDownload(state, automatic = false))
        }
        for (state in listOf(
            BundleState.Missing, BundleState.AskMetered(42), BundleState.WaitingForWifi,
            BundleState.Downloading(0.5f),
        )) {
            assertFalse(canRetryFirstDownload(state, automatic = true))
            assertFalse(canRetryFirstDownload(state, automatic = false))
        }
    }

    @Test
    fun `ne' Riprova ne' la rete tornata autorizzano i dati mobili`() {
        val failed = BundleState.Failed("timeout")
        assertTrue(canRetryFirstDownload(failed, automatic = false))
        assertTrue(canRetryFirstDownload(failed, automatic = true))
        assertEquals(Network.Free, firstDownloadNetwork(failed, metered = false, approved = false))
        assertEquals(Network.AskFirst, firstDownloadNetwork(failed, metered = true, approved = false))
        assertEquals(Network.Skip, firstDownloadNetwork(failed, metered = null, approved = false))
        assertEquals(Network.Free, firstDownloadNetwork(failed, metered = true, approved = true))
    }
}
