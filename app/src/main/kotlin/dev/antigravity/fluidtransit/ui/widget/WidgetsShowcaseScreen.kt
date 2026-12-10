package dev.antigravity.fluidtransit.ui.widget

import android.content.ComponentName
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.FluidLanguage
import dev.antigravity.fluidengine.ui.fluid.FluidAmbient
import dev.antigravity.fluidengine.ui.fluid.FluidColumnSection
import dev.antigravity.fluidengine.ui.fluid.FluidColumnsDefaults
import dev.antigravity.fluidengine.ui.fluid.FluidHeroTone
import dev.antigravity.fluidengine.ui.fluid.FluidScreen
import dev.antigravity.fluidengine.ui.fluid.FluidSectionFootnote
import dev.antigravity.fluidengine.ui.fluid.fluidColumns
import dev.antigravity.fluidengine.ui.fluid.rememberFluidScreenMetrics
import dev.antigravity.fluidengine.widget.FluidWidgetEntry
import dev.antigravity.fluidengine.widget.FluidWidgetPreview
import dev.antigravity.fluidengine.widget.FluidWidgetShowcase
import dev.antigravity.fluidengine.widget.FluidWidgetShowcaseCard
import dev.antigravity.fluidengine.widget.FluidWidgetShowcaseStrings
import dev.antigravity.fluidengine.widget.FluidWidgetSize
import dev.antigravity.fluidtransit.FluidTransitApp
import dev.antigravity.fluidtransit.widgetAppearanceKey

private const val AppDisplayName = "Fluid Transit"

/**
 * Le voci della vetrina dei widget di Fluid Transit, tutte in italiano (D-06):
 * le anteprime usano il vero contenuto Glance dei due widget con le impostazioni
 * tema/accento correnti dell'app.
 */
internal fun transitWidgetEntries(
    context: Context,
    settings: EngineSettings,
): List<FluidWidgetEntry> {
    val appContext = context.applicationContext ?: context
    val italianSizes = FluidWidgetSize.all(FluidLanguage.Italian)
    return listOf(
        FluidWidgetEntry(
            provider = ComponentName(appContext, StopWidgetReceiver::class.java),
            title = "Partenze da una fermata",
            description = "Le prossime partenze con ritardi live e pastiglie di linea.",
            preview = FluidWidgetPreview.Glance { StopWidgetPreviewContent(appContext, settings) },
            sizes = italianSizes,
        ),
        FluidWidgetEntry(
            provider = ComponentName(appContext, RoutineWidgetReceiver::class.java),
            title = "Routine di oggi",
            description = "Quando uscire di casa e a che ora passa il tuo bus.",
            preview = FluidWidgetPreview.Glance { RoutineWidgetPreviewContent(appContext, settings) },
            // Il widget routine mostra una sola voce (il consiglio del giorno):
            // 2x2 e 4x2 bastano, il 4x4 lascerebbe mezzo spazio vuoto.
            sizes = listOf(italianSizes[0], italianSizes[1]),
        ),
    )
}

/**
 * La vetrina dei widget di Fluid Transit (`FluidWidgetShowcase`): permette di
 * sfogliare le taglie reali dei widget Fermata e Routine e aggiungerli alla
 * Home direttamente dall'app.
 */
@Composable
fun WidgetsShowcaseScreen(
    app: FluidTransitApp,
    onBack: () -> Unit,
) {
    val settings by app.settingsStore.settings
        .collectAsStateWithLifecycle(initialValue = EngineSettings())
    WidgetsShowcaseContent(settings = settings, onBack = onBack)
}

@Composable
internal fun WidgetsShowcaseContent(
    settings: EngineSettings,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val appearanceKey = remember(settings) { widgetAppearanceKey(settings) }
    val entries = remember(context, appearanceKey) { transitWidgetEntries(context, settings) }
    val strings = remember { FluidWidgetShowcaseStrings.of(FluidLanguage.Italian) }
    val ambient = remember { FluidAmbient(tone = FluidHeroTone.Primary) }
    val metrics = rememberFluidScreenMetrics()
    val columns = metrics.columns(minColumn = 260.dp, maxColumns = 2)

    FluidScreen(
        title = "Widget sulla Home",
        subtitle = "Partenze e routine a colpo d'occhio",
        onBack = onBack,
        ambient = ambient,
        metrics = metrics,
        contentMaxWidth = FluidColumnsDefaults.WideContentMaxWidth,
        // Barra dichiarata cosi' la pillola del viaggio attivo resta visibile.
        toolbar = {},
    ) {
        if (columns > 1) {
            fluidColumns(
                key = "widgets-showcase-columns",
                columns = columns,
                sections = entries.map { entry ->
                    FluidColumnSection(key = entry.provider.className) {
                        FluidWidgetShowcaseCard(
                            entry = entry,
                            appName = AppDisplayName,
                            strings = strings,
                        )
                    }
                },
            )
        } else {
            item(key = "widgets-showcase") {
                FluidWidgetShowcase(
                    entries = entries,
                    appName = AppDisplayName,
                    strings = strings,
                )
            }
        }
        item(key = "widgets-footnote") {
            FluidSectionFootnote(
                text = "Una volta aggiunto «Partenze da una fermata» alla Home, toccalo per " +
                    "scegliere quale fermata preferita seguire. Sulla Home puoi tenere premuto " +
                    "un widget e trascinare i bordi per passare da 2×2 a 4×2 o 4×4 in qualsiasi momento.",
            )
        }
    }
}
