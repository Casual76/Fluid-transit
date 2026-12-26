package dev.antigravity.fluidtransit.data.bundle

import dev.antigravity.fluidtransit.data.bundle.BundleManager.BundleState
import dev.antigravity.fluidtransit.data.bundle.BundleRefreshPolicy.Network
import java.io.EOFException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FirstDownloadRetryTest {
    @Test
    fun `al ritorno della rete si riprova solo dopo un'interruzione del primo scarico`() {
        for (error in listOf(
            UnknownHostException(), SocketTimeoutException(), EOFException(),
            IOException("Connection reset by peer"), IOException(UnknownHostException()),
        )) {
            val state = BundleState.Failed("", BundleFailure.isNetworkFailure(error))
            assertTrue(canRetryFirstDownload(state, networkReturned = true))
        }
        for (message in listOf("ENOSPC", "sha256 diverso", "HTTP 503", "bundle senza corse")) {
            val state = BundleState.Failed(message, BundleFailure.isNetworkFailure(IOException(message)))
            assertFalse(canRetryFirstDownload(state, networkReturned = true))
            assertTrue(canRetryFirstDownload(state, networkReturned = false))
        }
        for (state in listOf(
            BundleState.Missing, BundleState.AskMetered(42), BundleState.WaitingForWifi,
            BundleState.Downloading(0.5f),
        )) {
            assertFalse(canRetryFirstDownload(state, networkReturned = true))
            assertFalse(canRetryFirstDownload(state, networkReturned = false))
        }
    }

    @Test
    fun `ne' Riprova ne' la rete tornata autorizzano i dati mobili`() {
        val failed = BundleState.Failed("timeout")
        assertTrue(canRetryFirstDownload(failed, networkReturned = false))
        assertTrue(canRetryFirstDownload(failed, networkReturned = true))
        assertEquals(Network.Free, firstDownloadNetwork(failed, metered = false, approved = false))
        assertEquals(Network.AskFirst, firstDownloadNetwork(failed, metered = true, approved = false))
        assertEquals(Network.Skip, firstDownloadNetwork(failed, metered = null, approved = false))
        assertEquals(Network.Free, firstDownloadNetwork(failed, metered = true, approved = true))
    }
}
