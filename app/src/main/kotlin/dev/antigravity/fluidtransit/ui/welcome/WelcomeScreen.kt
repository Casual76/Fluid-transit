package dev.antigravity.fluidtransit.ui.welcome

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.ui.fluid.FluidAmbient
import dev.antigravity.fluidengine.ui.fluid.FluidAmbientCanvas
import dev.antigravity.fluidengine.ui.fluid.FluidButton
import dev.antigravity.fluidengine.ui.fluid.FluidButtonStyle
import dev.antigravity.fluidengine.ui.fluid.FluidHeroTone
import dev.antigravity.fluidengine.ui.fluid.FluidProgressBar
import dev.antigravity.fluidengine.ui.fluid.FluidSpinner
import dev.antigravity.fluidtransit.data.bundle.BundleManager
import dev.antigravity.fluidtransit.data.bundle.BundleManager.BundleState
import dev.antigravity.fluidtransit.data.bundle.BundleRefreshPolicy

/**
 * Il primo avvio: l'app spiega cosa sta scaricando e aspetta gli orari.
 *
 * Decisioni gia' prese e tradotte qui: su Wi-Fi si scarica senza chiedere;
 * su rete a consumo si chiede prima, con "aspetta il Wi-Fi" come
 * alternativa; a download finito si entra da soli (il Crossfade sta in
 * AppRoot). Tono: dare del tu, diretto.
 */
@Composable
fun WelcomeScreen(manager: BundleManager, state: BundleState) {
    WelcomeScreenContent(
        state = state,
        onDownloadOnMetered = manager::downloadOnMetered,
        onWaitForWifi = manager::waitForWifi,
        onRetry = { manager.retryFirstDownload() },
    )
}

@Composable
internal fun WelcomeScreenContent(
    state: BundleState,
    onDownloadOnMetered: () -> Unit,
    onWaitForWifi: () -> Unit,
    onRetry: () -> Unit,
) {
    dev.antigravity.fluidengine.diagnostics.FluidDiagnosticsPage("benvenuto")
    Box(modifier = Modifier.fillMaxSize()) {
        FluidAmbientCanvas(
            ambient = FluidAmbient(tone = FluidHeroTone.Primary),
            modifier = Modifier.fillMaxSize(),
        )
        // Scorre, e al centro quando ci sta. Era una colonna centrata e
        // basta: coi caratteri grandi o col telefono in orizzontale il tasto
        // — "Scarica ora", "Riprova" — finiva sotto il bordo, e dalla prima
        // schermata dell'app non si usciva. L'altezza minima e' quella dello
        // schermo, cosi' quando tutto ci sta resta centrato come prima.
        androidx.compose.foundation.layout.BoxWithConstraints(
            modifier = Modifier.fillMaxSize().safeDrawingPadding(),
        ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(androidx.compose.foundation.rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(horizontal = 32.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = "Fluid Transit",
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Bus, tram e treni di tutta la Toscana",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(48.dp))

            when (state) {
                is BundleState.Missing, is BundleState.Downloading -> {
                    val progress = (state as? BundleState.Downloading)?.progress ?: 0f
                    if (progress > 0f) {
                        FluidProgressBar(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        // A che punto e', in cifre.
                        //
                        // Sono otto megabyte: su una linea lenta la barra si
                        // muove cosi' piano che sembra ferma, e queste sono
                        // le prime dieci parole che l'app dice di se'. Una
                        // percentuale che cambia e' la differenza fra
                        // "sta lavorando" e "si e' piantata".
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "${(progress * 100).toInt()}%",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        FluidSpinner()
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "Sto scaricando gli orari di tutta la regione.\nServe solo la prima volta, poi si aggiornano da soli.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }

                is BundleState.AskMetered -> {
                    Text(
                        // Gli stessi megabyte della domanda sugli orari nuovi
                        // (Stato dei dati): con la divisione intera un indice
                        // piccolo diventava "circa 0 MB".
                        text = "Sei su rete mobile.\nGli orari pesano circa ${BundleRefreshPolicy.megabytes(state.bytes)} MB: scarico ora o aspetto il Wi-Fi?",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(24.dp))
                    FluidButton(
                        text = "Scarica ora",
                        onClick = onDownloadOnMetered,
                        style = FluidButtonStyle.Filled,
                    )
                    Spacer(Modifier.height(12.dp))
                    FluidButton(
                        text = "Aspetta il Wi-Fi",
                        onClick = onWaitForWifi,
                        style = FluidButtonStyle.Plain,
                    )
                }

                is BundleState.WaitingForWifi -> {
                    FluidSpinner()
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "Aspetto una rete Wi-Fi per scaricare gli orari.\nAppena c'è, parto da solo.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(24.dp))
                    FluidButton(
                        text = "Scarica ora sulla rete mobile",
                        onClick = onDownloadOnMetered,
                        style = FluidButtonStyle.Plain,
                    )
                }

                is BundleState.Failed -> {
                    // Il messaggio dell'eccezione non e' una frase: qui c'era
                    // "Unable to resolve host …", in inglese, sopra un tasto
                    // Riprova che in quel caso non serve a niente. Sono le
                    // prime dieci parole che l'app dice di se stessa.
                    val parole = dev.antigravity.fluidtransit.data.bundle.BundleFailure
                        .words(state.message)
                    Text(
                        text = parole.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                    )
                    val tecnico = parole.technical
                    if (tecnico != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = tecnico,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                    Spacer(Modifier.height(24.dp))
                    FluidButton(
                        text = "Riprova",
                        onClick = onRetry,
                        style = FluidButtonStyle.Filled,
                    )
                }

                is BundleState.Ready -> Unit // AppRoot ha gia' cambiato schermata
            }
        }
        }
    }
}
