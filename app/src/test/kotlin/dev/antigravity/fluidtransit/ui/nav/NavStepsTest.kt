package dev.antigravity.fluidtransit.ui.nav

import dev.antigravity.fluidtransit.data.nav.NavLeg
import dev.antigravity.fluidtransit.data.nav.NavState
import dev.antigravity.fluidtransit.routing.DepartureText
import dev.antigravity.fluidtransit.routing.JourneyText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class NavStepsTest {
    private val ride = NavLeg.Ride(
        trip = 1, pattern = 0, route = 0, boardPosition = 1, alightPosition = 3,
        dayStartEpoch = 0, dep0 = 0, profile = 0, lineName = "23", alightName = "TORRE GALLI",
        stopNames = listOf("DUOMO", "PONTE", "TORRE GALLI"),
    )

    @Test
    fun `se la corsa e' persa l'ultima tappa nota non e' in corso`() {
        assertTrue(isCurrentStep("ride", legIndex = 1, index = 1))
        for (index in 0..2) assertFalse(isCurrentStep("lost", legIndex = 1, index = index))
        assertFalse(isCurrentStep("arrived", legIndex = 1, index = 1))
    }

    @Test
    fun `la tappa in corso dice di scendere prima solo se salta la discesa`() {
        fun skipped(phase: String) = NavState(
            kind = "journey", destName = "Ospedale", phase = phase, legIndex = 1,
            headline = DepartureText.skippedLine("23", "TORRE GALLI"),
            detail = DepartureText.afterSkippedAlight("PONTE", before = true),
            stopsRemaining = 2, totalStops = 2, etaEpoch = 0, skipped = true,
        )
        assertEquals("Scendi prima, a PONTE", alightInstruction(ride, 1, skipped("ride")))
        assertEquals("Scendi a TORRE GALLI · 2 fermate", alightInstruction(ride, 2, skipped("ride")))
        assertEquals("Scendi a TORRE GALLI · 2 fermate", alightInstruction(ride, 1, skipped("wait")))
        assertEquals("in corso", JourneyText.stepState(false, true))
        assertEquals("già fatta", JourneyText.stepState(true, false))
        assertNull(JourneyText.stepState(false, false))
    }
}
