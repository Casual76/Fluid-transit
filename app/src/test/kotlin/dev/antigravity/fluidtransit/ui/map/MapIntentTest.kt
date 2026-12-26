package dev.antigravity.fluidtransit.ui.map

import dev.antigravity.fluidtransit.ui.nav.Deeplink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class MapIntentTest {
    @Test
    fun `il link della notifica diventa una richiesta di riaprire la carta`() {
        val link = Deeplink.parse(Deeplink.nav())!!
        assertSame(MapIntent.Nav, link.directMapIntent())
    }

    @Test
    fun `i link di fermata e linea conservano i riferimenti`() {
        val stop = Deeplink.Stop("abcd", "PONTE").directMapIntent() as MapIntent.Stop
        assertEquals("abcd", stop.idHashHex)
        assertEquals("PONTE", stop.name)
        assertEquals("123", (Deeplink.Route("123").directMapIntent() as MapIntent.Route).idHashHex)
    }
}
