package dev.antigravity.fluidtransit.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.FluidLanguage
import dev.antigravity.fluidengine.ui.fluid.LocalFluidLanguage
import dev.antigravity.fluidengine.ui.theme.AccentPreset
import dev.antigravity.fluidengine.ui.theme.FluidTheme
import dev.antigravity.fluidengine.ui.theme.fluidAccentPresetsOf

/**
 * L'ametista di Fluid Transit.
 *
 * Due tagli dello stesso colore: piu' profondo sul tema chiaro (il chiaro
 * mangia saturazione), piu' luminoso sullo scuro dove puo' brillare senza
 * urlare. Il valore scuro e' lo stesso provato negli spike della mappa.
 */
val TransitBrand = AccentPreset(
    name = "fluidtransit",
    label = "Fluid Transit",
    light = Color(0xFF7C4DC4),
    dark = Color(0xFF9B6DD6),
)

/**
 * Il tema di Fluid Transit, bloccato in italiano per tutta l'interfaccia.
 *
 * Dal 4.0 (F8.53) i testi di serie dell'engine passano all'inglese sui telefoni
 * non italiani, mentre l'app e' tutta in italiano per il trasporto pubblico
 * toscano: fissare qui sia [LocalFluidLanguage] sia i nomi dei preset evita
 * schermate miste italiano/inglese sui dispositivi impostati in un'altra lingua.
 */
@Composable
fun FluidTransitTheme(
    settings: EngineSettings,
    systemBars: Boolean = true,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalFluidLanguage provides FluidLanguage.Italian) {
        FluidTheme(
            settings = settings,
            brand = TransitBrand,
            presets = fluidAccentPresetsOf(FluidLanguage.Italian),
            systemBars = systemBars,
            content = content,
        )
    }
}
