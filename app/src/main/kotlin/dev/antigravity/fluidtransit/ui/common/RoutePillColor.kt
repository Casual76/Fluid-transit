package dev.antigravity.fluidtransit.ui.common

import kotlin.math.pow

/**
 * Colore della pastiglia di linea per UI e widget, garantito WCAG AA (>= 4,5:1)
 * con testo bianco (D-07).
 *
 * La palette a 12 tinte del bundler (`RouteColoring.PALETTE`) resta invariata
 * sulle tratte della mappa, dove le linee poggiano sul basemap chiaro e scuro.
 * Sulle pastiglie con testo bianco invece 9 tinte su 12 cadevano sotto 4,5:1
 * (fino a 2,97:1 sull'arancio): questa funzione scala i canali RGB in modo
 * uniforme — preservando la tinta — solo quanto basta per raggiungere il
 * contrasto minimo, lasciando intatti i colori gia' accessibili.
 */
object RoutePillColor {

    /** Leggero margine sopra 4,5:1 per assorbire l'arrotondamento a 8 bit. */
    private const val TARGET_CONTRAST = 4.55

    /** Restituisce `0xRRGGBB` con contrasto >= 4,5:1 contro il bianco. */
    fun forWhiteText(colorRgb: Int): Int {
        val rgb = colorRgb and 0xFFFFFF
        if (contrastWithWhite(rgb) >= TARGET_CONTRAST) return rgb
        val r = (rgb shr 16) and 0xFF
        val g = (rgb shr 8) and 0xFF
        val b = rgb and 0xFF
        var lo = 0.0
        var hi = 1.0
        repeat(24) {
            val mid = (lo + hi) * 0.5
            val candidate = pack((r * mid).toInt(), (g * mid).toInt(), (b * mid).toInt())
            if (contrastWithWhite(candidate) >= TARGET_CONTRAST) lo = mid else hi = mid
        }
        return pack((r * lo).toInt(), (g * lo).toInt(), (b * lo).toInt())
    }

    /** Rapporto di contrasto WCAG 2.1 fra `0xRRGGBB` e bianco (`#FFFFFF`). */
    fun contrastWithWhite(colorRgb: Int): Double = 1.05 / (relativeLuminance(colorRgb and 0xFFFFFF) + 0.05)

    private fun relativeLuminance(rgb: Int): Double {
        val r = linearize((rgb shr 16) and 0xFF)
        val g = linearize((rgb shr 8) and 0xFF)
        val b = linearize(rgb and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun linearize(channel: Int): Double {
        val s = channel / 255.0
        return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
    }

    private fun pack(r: Int, g: Int, b: Int): Int =
        ((r.coerceIn(0, 255)) shl 16) or ((g.coerceIn(0, 255)) shl 8) or b.coerceIn(0, 255)
}
