package dev.antigravity.fluidtransit.ui.map

import dev.antigravity.fluidtransit.routing.CanceledTrips
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class TripVehicleTest {
    @Test
    fun `con due corse dello stesso mezzo solo quella attuale offre il volo sul bus`() {
        val bus = BusMeta(7, 42L, 3L, 12, 4, 43.8, 11.2, 20)
        val feed = ResolvedRt(
            emptyList(), mapOf(7 to bus), emptyMap(), CanceledTrips(8L, emptyMap()), mapOf(11 to 7, 12 to 7), 100, 8L,
        )
        assertNull(feed.vehicleForDeparture(11, 8L, canceled = false))
        assertSame(bus, feed.vehicleForDeparture(12, 8L, canceled = false))
        assertNull(feed.vehicleForDeparture(12, 8L, canceled = true))
        assertNull(feed.vehicleForDeparture(12, 9L, canceled = false))
    }

    @Test
    fun `al capolinea la scheda non segue il mezzo sulla corsa successiva`() {
        val bus = BusMeta(7, 42L, 3L, 12, 4, 43.8, 11.2, 20)
        val feed = ResolvedRt(emptyList(), mapOf(7 to bus), emptyMap(), CanceledTrips(8L, emptyMap()), mapOf(12 to 7), 100, 8L)
        val prima = TripRef(7, 41L, 3L, 11, 4)
        val adesso = TripRef(7, 42L, 3L, 12, 4)
        assertNull(feed.vehicleFor(prima, 8L))
        assertSame(bus, feed.vehicleFor(adesso, 8L))
        assertNull(feed.vehicleFor(adesso, 9L))
        assertSame(bus, feed.vehicleFor(TripRef(7, 0L, 3L, 12, 4), 8L))
        assertNull(feed.vehicleFor(TripRef(7, 0L, 3L, -1, 4), 8L))
    }
}
