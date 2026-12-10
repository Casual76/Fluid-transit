package dev.antigravity.fluidtransit.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contrasto WCAG AA (>= 4,5:1 con testo bianco) delle pastiglie linea in UI e
 * widget (D-07), verificato sulle 12 tinte della palette di Fluid Transit e su
 * casi limite.
 */
class RoutePillContrastTest {

    // Le 12 tinte esatte di `RouteColoring.PALETTE` nel bundler.
    private val palette = intArrayOf(
        0xE5484D, // rosso
        0x2E90FA, // azzurro
        0x12A594, // verde acqua
        0xF76B15, // arancio
        0x8E4EC6, // viola
        0x5B9E31, // verde foglia
        0xE5006A, // magenta
        0x0B6BCB, // blu
        0xB8860B, // ocra
        0x00A2C7, // ciano
        0xD6409F, // rosa acceso
        0x7C66DC, // indaco
    )

    @Test
    fun `tutte le dodici tinte raggiungono almeno 4,5 a 1 con testo bianco`() {
        for (rgb in palette) {
            val pill = RoutePillColor.forWhiteText(rgb)
            val cr = RoutePillColor.contrastWithWhite(pill)
            assertTrue(
                "tinta #%06X -> #%06X ha contrasto %.2f < 4.5".format(rgb, pill, cr),
                cr >= 4.5,
            )
        }
    }

    @Test
    fun `le dodici tinte restano tutte distinte dopo lo scurimento`() {
        val adapted = palette.map { RoutePillColor.forWhiteText(it) }.toSet()
        assertEquals(palette.size, adapted.size)
    }

    @Test
    fun `le tinte gia' accessibili restano identiche`() {
        for (alreadyAccessible in listOf(0x8E4EC6, 0xE5006A, 0x0B6BCB)) {
            assertEquals(alreadyAccessible, RoutePillColor.forWhiteText(alreadyAccessible))
        }
    }

    @Test
    fun `anche colori chiarissimi come bianco o giallo raggiungono 4,5 a 1`() {
        for (extreme in listOf(0xFFFFFF, 0xFFF200, 0xCCCCCC)) {
            val pill = RoutePillColor.forWhiteText(extreme)
            assertTrue(RoutePillColor.contrastWithWhite(pill) >= 4.5)
        }
    }
}
