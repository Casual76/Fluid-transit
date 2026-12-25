package dev.antigravity.fluidtransit.ui.map

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.ui.fluid.ContinuousCornerShape
import dev.antigravity.fluidengine.ui.fluid.FluidButton
import dev.antigravity.fluidengine.ui.fluid.FluidButtonStyle
import dev.antigravity.fluidengine.ui.fluid.FluidGlassButtonGroup
import dev.antigravity.fluidengine.ui.fluid.FluidGlassButtonGroupItem
import dev.antigravity.fluidengine.ui.fluid.FluidGlassButtonGroupOrientation
import dev.antigravity.fluidengine.ui.fluid.FluidGlassButtonGroupSeparator
import dev.antigravity.fluidengine.ui.fluid.FluidGlassIconButton
import dev.antigravity.fluidengine.ui.fluid.FluidGlassTabs
import dev.antigravity.fluidengine.ui.fluid.FluidGlassTabsSize
import dev.antigravity.fluidengine.ui.fluid.FluidRadius
import dev.antigravity.fluidengine.ui.fluid.GlassBackdropState
import dev.antigravity.fluidengine.ui.fluid.GlassDefaults
import dev.antigravity.fluidengine.ui.fluid.LocalGlassBackdrop
import dev.antigravity.fluidengine.ui.fluid.glassSurface
import dev.antigravity.fluidengine.ui.fluid.icons.CloudOff
import dev.antigravity.fluidengine.ui.fluid.icons.Download
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Layers
import dev.antigravity.fluidengine.ui.fluid.icons.LocationSearching
import dev.antigravity.fluidengine.ui.fluid.icons.MyLocation
import dev.antigravity.fluidtransit.ui.icons.DirectionsBus
import dev.antigravity.fluidtransit.ui.icons.Explore
import dev.antigravity.fluidtransit.ui.icons.Landscape
import dev.antigravity.fluidtransit.ui.icons.LocationCity

// La barra di ricerca vive in SearchGlass.kt: e' la stessa superficie che si
// estende nel pannello, non un componente separato.

@Composable
private fun remember2() = remember { MutableInteractionSource() }

/**
 * I filtri per categoria sotto la barra, con la lente di vetro scorrevole R35
 * ([FluidGlassTabs]).
 *
 * Prima tre chip divisi a quote dovevano perdere l'icona a 1,15x e passare a
 * una riga scorrevole a mano oltre 1,5x per non tagliare "Tutti", "Urbani" ed
 * "Extraurbani" sui telefoni da 320-360 dp. [FluidGlassTabs] misura ciascuna
 * scheda sulla sua larghezza naturale, scorre in sicurezza al 200% e in RTL e
 * porta in vista la scheda scelta al primo fotogramma.
 */
@Composable
fun CategoryChipsRow(
    backdrop: GlassBackdropState,
    selected: CategoryFilter,
    onSelect: (CategoryFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    CompositionLocalProvider(LocalGlassBackdrop provides backdrop) {
        Box(
            modifier = modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            FluidGlassTabs(
                options = CategoryFilter.entries,
                selected = selected,
                onSelect = onSelect,
                size = FluidGlassTabsSize.Regular,
                scrollable = true,
                icon = { filter, _ ->
                    Icon(
                        imageVector = when (filter) {
                            CategoryFilter.ALL -> FluidIcons.DirectionsBus
                            CategoryFilter.URBAN -> FluidIcons.LocationCity
                            CategoryFilter.EXTRA -> FluidIcons.Landscape
                        },
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
                label = { filter ->
                    when (filter) {
                        CategoryFilter.ALL -> "Tutti"
                        CategoryFilter.URBAN -> "Urbani"
                        CategoryFilter.EXTRA -> "Extraurbani"
                    }
                },
            )
        }
    }
}

/**
 * I due comandi fissi della mappa (livelli stradale/ibrida e posizione/bussola)
 * riuniti in un solo corpo di vetro verticale [FluidGlassButtonGroup]: una sola
 * cattura del fondale, risposta elastica coesa al tocco e stessa grammatica di
 * Mappe / `:engine-map`.
 */
@Composable
fun MapControlsGroup(
    backdrop: GlassBackdropState,
    mode: MapCatalog.MapMode,
    follow: FollowMode,
    iconRotation: () -> Float,
    onToggleMode: () -> Unit,
    onLocationClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FluidGlassButtonGroup(
        modifier = modifier,
        backdrop = backdrop,
        orientation = FluidGlassButtonGroupOrientation.Vertical,
        label = "Comandi mappa",
    ) {
        FluidGlassButtonGroupItem(
            icon = FluidIcons.Layers,
            contentDescription = if (mode == MapCatalog.MapMode.STREETS) {
                "Passa alla vista ibrida"
            } else {
                "Passa alla vista stradale"
            },
            selected = mode == MapCatalog.MapMode.HYBRID,
            onClick = onToggleMode,
        )
        FluidGlassButtonGroupSeparator()
        FluidGlassButtonGroupItem(
            onClick = onLocationClick,
            selected = follow != FollowMode.FREE,
            contentDescription = when (follow) {
                FollowMode.FREE -> "Centrati sulla mia posizione"
                FollowMode.FOLLOW -> "Passa alla bussola"
                FollowMode.COMPASS, FollowMode.NAV_CAMMINO ->
                    "Torna alla vista normale"
            },
        ) {
            Icon(
                imageVector = when (follow) {
                    FollowMode.FREE -> FluidIcons.LocationSearching
                    FollowMode.FOLLOW -> FluidIcons.MyLocation
                    FollowMode.COMPASS, FollowMode.NAV_CAMMINO -> FluidIcons.Explore
                },
                contentDescription = null,
                modifier = Modifier
                    .size(22.dp)
                    .graphicsLayer { rotationZ = iconRotation() },
            )
        }
    }
}

/** Un tasto tondo in vetro agli angoli della mappa. */
@Composable
fun MapCornerButton(
    icon: ImageVector,
    contentDescription: String,
    backdrop: GlassBackdropState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    /**
     * Rotazione dell'icona in gradi. In modalita' bussola il tasto
     * posizione ruota col nord — e' l'unica bussola dell'app, quella di
     * MapLibre in alto e' spenta.
     */
    iconRotation: () -> Float = { 0f },
) {
    FluidGlassIconButton(
        onClick = onClick,
        backdrop = backdrop,
        selected = selected,
        modifier = modifier,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (selected) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            modifier = Modifier
                .size(22.dp)
                .graphicsLayer { rotationZ = iconRotation() },
        )
    }
}


/**
 * Quando il vivo non c'e', e perche'.
 *
 * Diceva sempre la stessa frase — "Bus live non disponibili" — qualunque
 * fosse successo, e finiva con "Dettagli in Impostazioni → Stato dei dati":
 * istruzioni, dove un tocco avrebbe fatto la stessa cosa. Sono tre guasti
 * diversi, e uno solo dei tre e' nostro:
 *
 *   il feed della Regione e' fermo   noi funzioniamo, non arriva niente
 *   il nostro proxy non risponde     le posizioni si', i ritardi no
 *   non risponde nemmeno la Regione  restano gli orari di tabella
 *
 * Sapere quale dei tre cambia cosa aspettarsi dai numeri, ed e' la
 * differenza fra "l'app e' rotta" e "oggi il dato non c'e'".
 */
@Composable
fun LiveDownCapsule(
    backdrop: GlassBackdropState,
    status: dev.antigravity.fluidtransit.data.rt.RealtimeClient.Status,
    onOpenDataStatus: () -> Unit,
    modifier: Modifier = Modifier,
    /**
     * Il telefono e' scollegato.
     *
     * E' il quarto caso, ed e' l'unico che non e' un guasto di nessuno. Senza
     * distinguerlo l'app diceva "non risponde ne' il nostro proxy ne' la
     * Regione" anche a chi era in metropolitana: leggeva che i nostri server
     * sono giu' e concludeva che l'app e' rotta, invece di guardare la barra
     * in alto. Dare la colpa a se' stessi quando la colpa non c'e' e' un modo
     * lento di far perdere fiducia.
     */
    offline: Boolean = false,
) {
    var expanded by remember {
        androidx.compose.runtime.mutableStateOf(false)
    }
    // "Da 340 min" si leggeva quando la Regione si fermava per ore: l'eta'
    // si dice con le parole di tutte le eta' dell'app.
    val minuti = dev.antigravity.fluidtransit.routing.Times.durationLabel(
        (status.feedAgeSeconds ?: 0L).coerceIn(60L, Int.MAX_VALUE.toLong()).toInt(),
    )
    val titolo = when {
        offline -> "Il telefono non è in rete"
        status.source == dev.antigravity.fluidtransit.data.rt.RealtimeClient.Source.SCHEDULE_ONLY -> "Nessun dato dal vivo"
        status.source == dev.antigravity.fluidtransit.data.rt.RealtimeClient.Source.DIRECT -> "Ritardi non disponibili"
        // Non "orari fermi": quelli di tabella valgono, e i minuti dal bus restano fino a tre quarti d'ora.
        else -> "Dati dal vivo fermi"
    }
    val spiegazione = when {
        offline ->
            "Senza connessione non arrivano né le posizioni dei bus né i " +
                "ritardi. Gli orari di tabella ci sono lo stesso, perché " +
                "sono sul telefono, e le schede lo dicono riga per riga."
        status.source == dev.antigravity.fluidtransit.data.rt.RealtimeClient.Source.SCHEDULE_ONLY ->
            "Non risponde né il nostro servizio né la Regione. Valgono gli " +
                "orari di tabella, e le schede lo dicono riga per riga."
        status.source == dev.antigravity.fluidtransit.data.rt.RealtimeClient.Source.DIRECT ->
            "Il nostro servizio non risponde: le posizioni dei bus arrivano " +
                "direttamente dalla Regione, i ritardi no. I minuti che vedi " +
                "sono quelli di tabella."
        else ->
            "Da $minuti la Regione non manda dati nuovi. I bus sulla mappa sono " +
                "dov'erano allora, e i minuti si basano sugli ultimi dati arrivati: " +
                "dopo tre quarti d'ora tornano gli orari di tabella."
    }
    androidx.compose.foundation.layout.Column(
        modifier = modifier
            .glassSurface(
                state = backdrop,
                tint = GlassDefaults.floatingTint(),
                shape = dev.antigravity.fluidengine.ui.fluid.ContinuousCornerShape(
                    dev.antigravity.fluidengine.ui.fluid.FluidRadius.Card,
                ),
            )
            .clickable(
                interactionSource = remember2(),
                indication = null,
                role = Role.Button,
                onClickLabel = if (expanded) "Chiudi" else "Perché",
                onClick = { expanded = !expanded },
            )
            .animateContentSize()
            .padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = FluidIcons.CloudOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = titolo,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        if (expanded) {
            Text(
                text = spiegazione,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Vedi lo stato dei dati",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clickable(
                        interactionSource = remember2(),
                        indication = null,
                        role = Role.Button,
                        onClick = onOpenDataStatus,
                    )
                    .padding(vertical = 4.dp),
            )
        }
    }
}

/**
 * C'e' una versione nuova.
 *
 * Stessa forma dell'avviso del live, e per lo stesso motivo: e' un'informazione
 * che riguarda l'app e non la mappa, quindi si appoggia sopra senza rubare
 * spazio. Toccandola si apre; dentro, il tasto che installa e quello che la
 * manda via — via per questa sessione soltanto, perche' un'app che si aggiorna
 * da sola non deve poter perdere un aggiornamento per una distrazione.
 */
@Composable
fun UpdateCapsule(
    backdrop: GlassBackdropState,
    version: String,
    onInstall: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { androidx.compose.runtime.mutableStateOf(false) }
    androidx.compose.foundation.layout.Column(
        modifier = modifier
            .glassSurface(
                state = backdrop,
                tint = GlassDefaults.floatingTint(),
                shape = dev.antigravity.fluidengine.ui.fluid.ContinuousCornerShape(
                    dev.antigravity.fluidengine.ui.fluid.FluidRadius.Card,
                ),
            )
            .clickable(
                interactionSource = remember2(),
                indication = null,
                role = Role.Button,
                onClick = { expanded = !expanded },
            )
            .animateContentSize()
            .padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = FluidIcons.Download,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Aggiornamento disponibile: $version",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        if (expanded) {
            // Tasti pieni/plain dentro la capsula di vetro: zero vetro-su-vetro.
            Row(
                modifier = Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FluidButton(
                    text = "Installa",
                    onClick = onInstall,
                    style = FluidButtonStyle.Filled,
                )
                FluidButton(
                    text = "Non ora",
                    onClick = onDismiss,
                    style = FluidButtonStyle.Plain,
                )
            }
        }
    }
}
