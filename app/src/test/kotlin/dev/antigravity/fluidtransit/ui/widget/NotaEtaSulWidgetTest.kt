package dev.antigravity.fluidtransit.ui.widget

import androidx.compose.ui.unit.dp
import dev.antigravity.fluidtransit.routing.Certainty
import dev.antigravity.fluidtransit.routing.DepartureText
import dev.antigravity.fluidtransit.routing.NextDeparture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * "visto 15 min fa" sulla riga compatta del widget.
 *
 * E' a larghezza fissa fra la destinazione e i minuti: in un 3x2 (190 dp, 146
 * utili) la riga ne chiedeva circa 180 e a uscire dal bordo erano i minuti,
 * cioe' il numero che serve. Sotto la soglia si tace la nota.
 */
class NotaEtaSulWidgetTest {

    private fun riga(age: Int) = NextDeparture(
        tripIndex = 1, patternIndex = 0, routeIndex = 0, stopIndex = 0, positionInPattern = 0,
        scheduledEpoch = 1_000_300L, delaySeconds = 120, certainty = Certainty.DECLARED,
        ageSeconds = age, canceled = false, skipped = false, monitored = true,
        line = "23", destination = "Careggi", colorRgb = 0x112233, stopName = "Piazza Alfa",
    )

    private val vecchio = riga(DepartureText.VECCHIO_SECONDS + 300)

    @Test
    fun `sul widget stretto la nota non c'e', per non tagliare i minuti`() {
        assertNull(notaEtaSulWidget(vecchio, mostraSottotitolo = false, larghezza = 190.dp))
        assertNull(notaEtaSulWidget(vecchio, mostraSottotitolo = false, larghezza = 239.dp))
    }

    @Test
    fun `sul compatto largo la nota c'e'`() {
        assertEquals(
            "visto 15 min fa",
            notaEtaSulWidget(vecchio, mostraSottotitolo = false, larghezza = 300.dp),
        )
    }

    @Test
    fun `dove il sottotitolo si disegna la nota non si ripete`() {
        assertNull(notaEtaSulWidget(vecchio, mostraSottotitolo = true, larghezza = 320.dp))
    }

    @Test
    fun `un numero fresco non ha nota`() {
        assertNull(notaEtaSulWidget(riga(60), mostraSottotitolo = false, larghezza = 320.dp))
    }

    @Test
    fun `sul formato impilato 2x2 la nota riappare in forma breve sulla seconda riga`() {
        assertEquals(
            "15 min fa",
            notaEtaSulWidget(vecchio, mostraSottotitolo = false, larghezza = 130.dp, stacked = true),
        )
        assertNull(
            notaEtaSulWidget(riga(60), mostraSottotitolo = false, larghezza = 158.dp, stacked = true),
        )
    }

    private fun tardi(age: Int = 20) = NextDeparture(
        tripIndex = 1, patternIndex = 0, routeIndex = 0, stopIndex = 0, positionInPattern = 0,
        scheduledEpoch = 1_000_300L, delaySeconds = 15 * 60, certainty = Certainty.DECLARED,
        ageSeconds = age, canceled = false, skipped = false, monitored = true,
        line = "23", destination = "Careggi", colorRgb = 0x112233, stopName = "Piazza Alfa",
    )

    @Test
    fun `sul 2x2 il ritardo c'e' solo se ci sta intero`() {
        fun su(larghezza: Int, testo: Float = 1f, age: Int = 20) =
            ritardoSulWidget(tardi(age), mostraSottotitolo = false, stacked = true, larghezza = larghezza.dp, fontScale = testo)
        assertEquals("+15", su(130))
        // Tagliato a "+1" sarebbe un altro ritardo.
        assertNull(su(130, testo = 1.3f))
        assertEquals("+15", su(158, testo = 1.3f))
        assertNull(su(158, testo = 2f))
        // Con l'eta' accanto non ci sta, e l'eta' non la direbbe piu' niente.
        assertNull(su(158, age = DepartureText.VECCHIO_SECONDS + 300))
        assertNull(ritardoSulWidget(tardi(), mostraSottotitolo = true, stacked = false, larghezza = 360.dp, fontScale = 1f))
    }

    @Test
    fun `una partenza a due righe ne toglie una intera, non ne taglia una a meta'`() {
        assertEquals(3, righeIntere(limite = 3, doppie = listOf(false, false, false, false), fontScale = 1f))
        assertEquals(2, righeIntere(limite = 3, doppie = listOf(true, true, true), fontScale = 1f))
        assertEquals(2, righeIntere(limite = 3, doppie = listOf(false, true, false), fontScale = 1f))
        // Una si disegna sempre: un widget vuoto non dice niente.
        assertEquals(1, righeIntere(limite = 1, doppie = listOf(true), fontScale = 1f))
        assertEquals(0, righeIntere(limite = 1, doppie = emptyList(), fontScale = 1f))
    }

    @Test
    fun `sul 4x2 il ritardo sta accanto ai minuti e non costa una partenza`() {
        assertEquals(true, ritardoAccantoAiMinuti(250.dp, 1f))
        assertEquals(false, ritardoAccantoAiMinuti(190.dp, 1f))
        assertEquals(false, ritardoAccantoAiMinuti(250.dp, 1.5f))
    }
}
