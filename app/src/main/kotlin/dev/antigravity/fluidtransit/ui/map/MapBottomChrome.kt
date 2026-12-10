package dev.antigravity.fluidtransit.ui.map

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.map.icons.NearMe
import dev.antigravity.fluidengine.ui.fluid.FluidFloatingTabBarDefaults
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Info
import dev.antigravity.fluidtransit.routing.DepartureBoard

/**
 * Lo stack in fondo alla mappa: il gruppo comandi di vetro [MapControlsGroup]
 * (livelli + posizione/bussola in un solo `FluidGlassButtonGroup`), gli avvisi
 * contestuali (posizione spenta, fuori Toscana, aggiornamento orari su rete
 * mobile) e la capsula "qui intorno".
 *
 * In una colonna sola, e non piu' liberi di sovrapporsi: i comandi stanno
 * sempre sopra la capsula e misurano insieme l'altezza totale ([onHeightChanged])
 * cosi' logo e attribuzione MapLibre si alzano senza finirci sotto.
 */
@Composable
internal fun MapBottomChrome(
    backdrop: GlassBackdropState,
    comandiVisibili: Boolean,
    fuoriArea: Boolean,
    locationGranted: Boolean,
    serviceOn: Boolean,
    cameraZoom: Double,
    hasReader: Boolean,
    showBundleOffer: Boolean,
    mode: MapCatalog.MapMode,
    follow: FollowMode,
    iconRotation: () -> Float,
    nearbyBoard: DepartureBoard,
    onToggleMode: () -> Unit,
    onLocationClick: () -> Unit,
    onRequestLocationFromNotice: () -> Unit,
    onOpenDataStatus: () -> Unit,
    onOpenNearby: () -> Unit,
    onHeightChanged: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            // Prima di `navigationBarsPadding`, cosi' la misura comprende
            // anche l'inserto di sistema: e' l'altezza vera di cio' che
            // copre la mappa, ed e' quella che serve al logo.
            .onSizeChanged { onHeightChanged(it.height) }
            .navigationBarsPadding(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedVisibility(
                visible = comandiVisibili,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                MapControlsGroup(
                    backdrop = backdrop,
                    mode = mode,
                    follow = follow,
                    iconRotation = iconRotation,
                    onToggleMode = onToggleMode,
                    onLocationClick = onLocationClick,
                    modifier = Modifier.padding(end = 14.dp),
                )
            }
        }

        // Il primo avvio: la posizione spenta e la mappa su tutta la
        // regione. Finche' non si e' abbastanza vicini perche' "qui
        // intorno" voglia dire qualcosa, l'unica cosa utile da dire e'
        // come farglielo sapere.
        //
        // Vale anche col permesso gia' dato e la Posizione di Android
        // spenta: e' lo stesso schermo vuoto, e il mirino da solo non
        // spiegava perche'. Cambia cosa si dice e dove porta il tocco.
        AnimatedVisibility(
            visible = comandiVisibili && !fuoriArea &&
                (!locationGranted || !serviceOn) &&
                cameraZoom < MapCatalog.NEARBY_MIN_ZOOM,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            MapNoticeCapsule(
                icon = FluidIcons.NearMe,
                title = "Vedi cosa passa qui intorno",
                detail = if (!locationGranted) {
                    "Tocca per attivare la posizione"
                } else {
                    "Tocca per accendere la posizione del telefono"
                },
                iconTint = MaterialTheme.colorScheme.primary,
                backdrop = backdrop,
                // Da libero: se nel frattempo la Posizione si e' accesa
                // il tocco comincia a seguire, non cicla oltre.
                onClick = onRequestLocationFromNotice,
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .padding(top = 10.dp)
                    .padding(horizontal = FluidFloatingTabBarDefaults.HorizontalMargin),
            )
        }

        // Fuori dalla Toscana non c'e' niente da dire sui bus.
        //
        // "Qui intorno non passa niente a breve" e' la frase di una notte
        // tranquilla, e la si leggeva identica a mille chilometri dalla
        // zona coperta: succede a chi installa l'app in vacanza, a chi
        // scende dal treno fuori regione, e a chiunque apra l'emulatore,
        // che nasce a Mountain View. Una mappa vuota che dice che non
        // passa niente fa pensare che l'app sia rotta, invece di dire una
        // cosa semplicissima.
        AnimatedVisibility(
            visible = comandiVisibili && fuoriArea,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            MapNoticeCapsule(
                icon = FluidIcons.Info,
                title = "Qui non ci sono i nostri orari",
                detail = "Fluid Transit copre la Toscana",
                backdrop = backdrop,
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .padding(top = 10.dp)
                    .padding(horizontal = FluidFloatingTabBarDefaults.HorizontalMargin),
            )
        }

        // Ci sono orari nuovi e siamo sui dati mobili: l'app chiede prima di
        // scaricarli, e la domanda stava solo in Stato dei dati, dove non
        // la cerca nessuno. Qui la si vede, e toccandola ci si arriva.
        AnimatedVisibility(
            visible = comandiVisibili && showBundleOffer,
            enter = fadeIn(),
            exit = fadeOut(),
        ) {
            MapNoticeCapsule(
                icon = FluidIcons.Info,
                title = "Ci sono orari nuovi da scaricare",
                detail = "Tocca per aggiornarli, anche sui dati mobili",
                backdrop = backdrop,
                onClick = onOpenDataStatus,
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .padding(top = 10.dp)
                    .padding(horizontal = FluidFloatingTabBarDefaults.HorizontalMargin),
            )
        }

        // Cosa passa qui intorno, dove la tab bar lascia spazio: si legge
        // senza toccare niente, e toccandola si apre tutto.
        AnimatedVisibility(
            // Da lontano "qui intorno" non vuol dire niente.
            //
            // Al primo avvio, senza permesso della posizione, la mappa si
            // apre su tutta la Toscana: il centro cade in campagna fra
            // Siena e Colle, e la capsula mostrava le partenze di un paese
            // a caso come se fossero le tue. Sotto lo zoom in cui si
            // distinguono le strade, l'unica risposta onesta e' non
            // rispondere: c'e' il mirino, ed e' li' accanto.
            visible = comandiVisibili && !fuoriArea && hasReader &&
                nearbyBoard.computedAtEpoch != 0L &&
                cameraZoom >= MapCatalog.NEARBY_MIN_ZOOM,
            enter = slideInVertically(initialOffsetY = { it / 3 }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it / 3 }) + fadeOut(),
        ) {
            NearbyCapsule(
                board = nearbyBoard,
                backdrop = backdrop,
                onClick = onOpenNearby,
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .padding(top = 10.dp)
                    .padding(horizontal = FluidFloatingTabBarDefaults.HorizontalMargin),
            )
        }

        Spacer(Modifier.height(FluidFloatingTabBarDefaults.ContentInset + 10.dp))
    }
}
