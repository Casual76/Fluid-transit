package dev.antigravity.fluidtransit.ui.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.ui.fluid.FluidButton
import dev.antigravity.fluidengine.ui.fluid.FluidButtonStyle
import dev.antigravity.fluidengine.ui.fluid.FluidCapsuleAction
import dev.antigravity.fluidengine.ui.fluid.icons.Close
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.MyLocation
import dev.antigravity.fluidengine.ui.fluid.icons.Star
import kotlin.math.acos

/**
 * Salvare un punto senza indirizzo.
 *
 * Fino alla 2.0.1 si poteva solo tenendo premuto sulla mappa, e non lo diceva
 * niente: un cancello, un parcheggio, una fermata di campagna senza civico
 * sembravano impossibili da salvare. Qui la mappa si muove e il segno sta fermo,
 * perche' il dito che indica un punto lo copre.
 */

/**
 * Sotto questo zoom non si salva: a 14 un dito sposta la mappa di una decina
 * di metri, a 10 di centinaia, e "Casa" finirebbe nel quartiere accanto.
 */
internal const val PICK_MIN_ZOOM = 14.0

/**
 * A che altezza sta la punta del segno, in pixel dall'alto.
 *
 * Al centro dello schermo, dove l'occhio la cerca. Su una finestra bassa pero'
 * il pannello arriva oltre la meta' e il segno finirebbe sotto il vetro: li' sale
 * appena sopra il pannello, e il punto che si salva sale con lui.
 */
internal fun pickAnchorY(heightPx: Int, coveredBottomPx: Int, marginPx: Int): Int =
    minOf(heightPx / 2, heightPx - coveredBottomPx - marginPx).coerceAtLeast(heightPx / 4)

/** Il segno fermo sopra la mappa. [onAnchor] dice a chi salva il pixel che sta indicando. */
@Composable
internal fun PickPointPin(coveredBottomPx: Int, onAnchor: (x: Int, y: Int) -> Unit) {
    var area by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val y = pickAnchorY(area.height, coveredBottomPx, with(density) { 16.dp.roundToPx() })
    val x = area.width / 2
    // A ogni fotogramma disegnato, non quello dopo: chi tocca "Salva qui" mentre il
    // pannello si assesta deve salvare il punto che sta vedendo.
    SideEffect { if (area != IntSize.Zero) onAnchor(x, y) }
    Box(Modifier.fillMaxSize().onSizeChanged { area = it }) {
        if (area != IntSize.Zero) {
            Pin(
                Modifier
                    .offset { IntOffset(x - PIN_WIDTH.roundToPx() / 2, y - PIN_TIP.roundToPx()) }
                    .size(PIN_WIDTH, PIN_TIP + 2.dp),
            )
        }
    }
}

private val PIN_WIDTH = 40.dp

/** Dal bordo alto alla punta: sotto resta solo mezzo filo bianco. */
private val PIN_TIP = 48.dp

/**
 * Pieno e col bordo bianco, come i bus e le fermate. L'icona a filo si perdeva
 * fra le strade e le linee, ed e' l'unica cosa che qui si deve vedere.
 */
@Composable
private fun Pin(modifier: Modifier) {
    val fill = MaterialTheme.colorScheme.primary
    Canvas(modifier) {
        val r = 16.dp.toPx()
        val cx = size.width / 2f
        val cy = r + 2.dp.toPx()
        val tip = PIN_TIP.toPx()
        // Le due tangenti dalla punta al cerchio.
        val angle = Math.toDegrees(acos((r / (tip - cy)).toDouble())).toFloat()
        val shape = Path().apply {
            arcTo(
                Rect(cx - r, cy - r, cx + r, cy + r),
                startAngleDegrees = 90f + angle,
                sweepAngleDegrees = 360f - 2 * angle,
                forceMoveTo = true,
            )
            lineTo(cx, tip)
            close()
        }
        drawPath(shape, Color.White, style = Stroke(4.dp.toPx(), join = StrokeJoin.Round))
        drawPath(shape, fill)
        drawCircle(Color.White, radius = 5.5.dp.toPx(), center = Offset(cx, cy))
    }
}

/** Il pannello mentre si sceglie il punto. */
@Composable
internal fun PickPointContent(
    /** Falso se la mappa e' troppo lontana per indicare un punto preciso. */
    closeEnough: Boolean,
    onSaveHere: () -> Unit,
    onDismiss: () -> Unit,
    /** Porta la mappa su di te. Null: la posizione non si sa. */
    onMyLocation: (() -> Unit)? = null,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 8.dp, top = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Porta il segno sul punto",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = if (closeEnough) "Sposta la mappa sotto il segno" else "Avvicina la mappa fino alle strade",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FluidCapsuleAction(
                icon = FluidIcons.Close,
                contentDescription = "Chiudi",
                onClick = onDismiss,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                size = 40.dp,
            )
        }
        PanelButtons(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
            main = { m ->
                FluidButton(
                    text = "Salva qui",
                    style = FluidButtonStyle.Filled,
                    leading = { Icon(FluidIcons.Star, contentDescription = null) },
                    enabled = closeEnough,
                    onClick = onSaveHere,
                    fillWidth = true,
                    modifier = m,
                )
            },
            side = onMyLocation?.let { here ->
                { m ->
                    FluidButton(
                        text = "Dove sono",
                        style = FluidButtonStyle.Tinted,
                        leading = { Icon(FluidIcons.MyLocation, contentDescription = null) },
                        onClick = here,
                        modifier = m,
                    )
                }
            },
        )
        Spacer(Modifier.height(6.dp))
    }
}

/**
 * Sopra questa scala i tasti affiancati di un pannello vanno uno sotto l'altro.
 *
 * Al 200% su 360 dp il secondo tasto prendeva quasi tutta la riga: "Salva qui"
 * si scriveva una lettera per riga, "Portami qui" e "Lavoro" si spezzavano a
 * meta' parola.
 */
internal const val STACK_BUTTONS_ABOVE = 1.3f

/** Un tasto principale largo e uno accanto, che col testo grande vanno in colonna. */
@Composable
internal fun PanelButtons(
    modifier: Modifier,
    main: @Composable (Modifier) -> Unit,
    side: (@Composable (Modifier) -> Unit)?,
) {
    if (LocalDensity.current.fontScale > STACK_BUTTONS_ABOVE) {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            main(Modifier.fillMaxWidth())
            side?.invoke(Modifier.fillMaxWidth())
        }
    } else {
        Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            main(Modifier.weight(1f))
            side?.invoke(Modifier)
        }
    }
}
