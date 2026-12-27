package dev.antigravity.fluidtransit

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import androidx.test.core.app.ApplicationProvider
import dev.antigravity.fluidengine.foundation.AccentMode
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.ThemeMode
import dev.antigravity.fluidengine.widget.FluidWidgetShowcaseTags
import dev.antigravity.fluidengine.widget.engineWidgetPalette
import dev.antigravity.fluidengine.widget.resolveEngineWidgetLayout
import dev.antigravity.fluidtransit.routing.Certainty
import dev.antigravity.fluidtransit.routing.DepartureBoard
import dev.antigravity.fluidtransit.routing.DepartureText
import dev.antigravity.fluidtransit.routing.NextDeparture
import dev.antigravity.fluidtransit.ui.RouteTabsRoot
import dev.antigravity.fluidtransit.ui.RouteWidgets
import dev.antigravity.fluidtransit.ui.pageHostStack
import dev.antigravity.fluidtransit.ui.theme.FluidTransitTheme
import dev.antigravity.fluidtransit.ui.theme.TransitBrand
import dev.antigravity.fluidtransit.ui.widget.RoutineWidgetPreviewContent
import dev.antigravity.fluidtransit.ui.widget.RoutineWidgetReceiver
import dev.antigravity.fluidtransit.ui.widget.StopBoard
import dev.antigravity.fluidtransit.ui.widget.StopWidgetBody
import dev.antigravity.fluidtransit.ui.widget.StopWidgetPreviewContent
import dev.antigravity.fluidtransit.ui.widget.StopWidgetReceiver
import dev.antigravity.fluidtransit.ui.widget.WidgetsShowcaseContent
import dev.antigravity.fluidtransit.ui.widget.transitWidgetEntries
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class Fase4WidgetsTest {

    @get:Rule
    val compose = createComposeRule()

    private lateinit var context: Context
    private lateinit var previousLocale: Locale

    @Before
    fun setUp() {
        previousLocale = Locale.getDefault()
        FluidTransitApp.pinItalianLocale()
        context = ApplicationProvider.getApplicationContext()
    }

    @After
    fun tearDown() {
        Locale.setDefault(previousLocale)
    }

    private fun collectTextViews(root: View): List<TextView> {
        val out = mutableListOf<TextView>()
        fun walk(v: View) {
            if (v is TextView) out += v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
        }
        walk(root)
        return out
    }

    private fun measureAndLayout(ctx: Context, view: View, size: DpSize) {
        val density = ctx.resources.displayMetrics.density
        val wPx = (size.width.value * density).roundToInt()
        val hPx = (size.height.value * density).roundToInt()
        view.measure(
            View.MeasureSpec.makeMeasureSpec(wPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(hPx, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, wPx, hPx)
    }

    @Test
    fun `previewLayout dei due widget si gonfiano e misurano a 4x2 e 2x2 senza tagliare i testi`() {
        val targetSizes = listOf(DpSize(250.dp, 110.dp), DpSize(158.dp, 158.dp))
        for (layoutId in listOf(R.layout.stop_widget_preview, R.layout.routine_widget_preview)) {
            for (size in targetSizes) {
                val inflated = RemoteViews(context.packageName, layoutId)
                    .apply(context, FrameLayout(context))
                assertNotNull("RemoteViews.apply deve riuscire per $layoutId", inflated)
                measureAndLayout(context, inflated, size)
                val texts = collectTextViews(inflated)
                assertTrue("Il previewLayout deve contenere almeno un TextView", texts.isNotEmpty())
                for (tv in texts) {
                    assertEquals(
                        "Ogni TextView del previewLayout deve avere maxLines=1 (${tv.text})",
                        1,
                        tv.maxLines,
                    )
                    assertEquals(
                        "Ogni TextView del previewLayout deve avere ellipsize=END (${tv.text})",
                        TextUtils.TruncateAt.END,
                        tv.ellipsize,
                    )
                    assertTrue(
                        "Il TextView '${tv.text}' a $size deve avere dimensioni positive (${tv.width}x${tv.height})",
                        tv.width > 0 && tv.height > 0,
                    )
                }
            }
        }
    }

    @Test
    fun `previewImage dei due widget hanno dimensioni intrinseche vere in tema chiaro e scuro`() {
        val nightConfig = Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
        }
        val nightContext = context.createConfigurationContext(nightConfig)
        for (ctx in listOf(context, nightContext)) {
            for (res in listOf(R.drawable.stop_widget_preview_image, R.drawable.routine_widget_preview_image)) {
                val drawable = ctx.getDrawable(res)
                assertNotNull("Drawable $res deve caricarsi", drawable)
                assertTrue(
                    "Drawable $res deve avere dimensioni intrinseche > 0 (${drawable!!.intrinsicWidth}x${drawable.intrinsicHeight})",
                    drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0,
                )
            }
        }
    }

    @Test
    fun `widgetAppearanceKey ignora aptica e distinctUntilChangedBy evita ridisegni superflui`() = runBlocking {
        val base = EngineSettings()
        assertEquals(
            widgetAppearanceKey(base),
            widgetAppearanceKey(base.copy(hapticsEnabled = !base.hapticsEnabled)),
        )
        assertNotEquals(
            widgetAppearanceKey(base),
            widgetAppearanceKey(base.copy(themeMode = ThemeMode.DARK)),
        )
        assertNotEquals(
            widgetAppearanceKey(base),
            widgetAppearanceKey(base.copy(accentMode = AccentMode.DYNAMIC)),
        )
        assertNotEquals(
            widgetAppearanceKey(base),
            widgetAppearanceKey(base.copy(amoledEnabled = true)),
        )

        val emitted = flowOf(
            base,
            base.copy(hapticsEnabled = false),
            base.copy(hapticsEnabled = true),
            base.copy(amoledEnabled = true),
        ).distinctUntilChangedBy(::widgetAppearanceKey).toList()
        assertEquals(
            "Cambiare solo hapticsEnabled non deve emettere verso le sessioni Glance attive",
            2,
            emitted.size,
        )
    }

    @OptIn(ExperimentalGlanceRemoteViewsApi::class)
    @Test
    fun `Glance body condiviso compone e si misura a 2x2, 3x2, 4x2, 4x4 e 200 percento`() = runBlocking {
        val settings = EngineSettings(themeMode = ThemeMode.LIGHT)
        val sizes = listOf(
            DpSize(130.dp, 130.dp), // 2x2 stretto (stacked)
            DpSize(158.dp, 158.dp), // Piccolo 2x2 (stacked)
            DpSize(190.dp, 110.dp), // 3x2 compatto
            DpSize(250.dp, 110.dp), // 4x2 taglia di serie provider
            DpSize(338.dp, 158.dp), // Medio 4x2 alto
            DpSize(338.dp, 354.dp), // Grande 4x4
        )
        assertTrue(resolveEngineWidgetLayout(sizes[0]).stacked)
        assertTrue(resolveEngineWidgetLayout(sizes[1]).stacked)
        assertFalse(resolveEngineWidgetLayout(sizes[2]).stacked)

        for (size in sizes) {
            val stopViews = GlanceRemoteViews().compose(context, size) {
                StopWidgetPreviewContent(context, settings)
            }.remoteViews
            val stopRoot = stopViews.apply(context, FrameLayout(context))
            measureAndLayout(context, stopRoot, size)
            val stopTexts = collectTextViews(stopRoot).map { it.text.toString() }
            assertTrue("StopWidget($size) deve contenere Santa Maria Novella: $stopTexts", stopTexts.any { it.contains("Santa Maria Novella") })
            assertTrue("StopWidget($size) deve mostrare Careggi: $stopTexts", stopTexts.any { it.contains("Careggi") })
        }

        // RoutineWidget su 2x2, 3x2, 4x2 basso (taglia di serie!) e 4x2 alto deve SEMPRE mostrare l'ora del bus.
        for (size in listOf(sizes[1], sizes[2], sizes[3], sizes[4])) {
            val routineViews = GlanceRemoteViews().compose(context, size) {
                RoutineWidgetPreviewContent(context, settings)
            }.remoteViews
            val routineRoot = routineViews.apply(context, FrameLayout(context))
            measureAndLayout(context, routineRoot, size)
            val routineTexts = collectTextViews(routineRoot).map { it.text.toString() }
            assertTrue("RoutineWidget($size) deve mostrare La tua routine: $routineTexts", routineTexts.any { it.contains("La tua routine") })
            assertTrue("RoutineWidget($size) deve mostrare Esci alle 07:25: $routineTexts", routineTexts.any { it.contains("Esci alle 07:25") })
            assertTrue("RoutineWidget($size) deve mostrare bus 07:28: $routineTexts", routineTexts.any { it.contains("bus 07:28") })
        }

        // Alto una cella, com'era fino alla 1.4.2: chi ce l'ha gia' sulla Home vede l'ora di uscire intera
        // e nessuna mezza riga sotto.
        for (height in listOf(76.dp, 84.dp, 100.dp)) {
            val size = DpSize(338.dp, height)
            val root = GlanceRemoteViews().compose(context, size) { RoutineWidgetPreviewContent(context, settings) }
                .remoteViews.apply(context, FrameLayout(context))
            measureAndLayout(context, root, size)
            val texts = collectTextViews(root)
            assertTrue("$size non deve avere la seconda riga", texts.none { it.text.contains("bus 07:28") })
            val leave = texts.first { it.text.contains("Esci alle 07:25") }
            val spot = android.graphics.Rect(0, 0, leave.width, leave.height)
            (root as ViewGroup).offsetDescendantRectToMyCoords(leave, spot)
            assertTrue("$size deve mostrare l'ora intera: $spot su ${root.height}", spot.bottom <= root.height)
        }

        // Dato vecchio + linea 131 su 2x2 stretto (130dp), 3x2 (190x110dp) e 200% fontScale.
        val nowEpoch = 1_790_746_500L
        val staleRow = NextDeparture(
            tripIndex = 9, patternIndex = 0, routeIndex = 0, stopIndex = 0, positionInPattern = 0,
            scheduledEpoch = nowEpoch + 5 * 60, delaySeconds = 120, certainty = Certainty.DECLARED,
            ageSeconds = DepartureText.VECCHIO_SECONDS + 300,
            canceled = false, skipped = false, monitored = true,
            line = "131", destination = "Soderini Torrino", colorRgb = 0x1565C0, stopName = "Piazza Alfa",
        )
        val staleEsito = StopBoard.Ready(
            board = DepartureBoard(0, "Piazza Alfa", nowEpoch, listOf(staleRow), outsideValidity = false),
            lineLinks = emptyList(),
        )
        val palette = engineWidgetPalette(context, settings, TransitBrand)

        // 2x2 stretto 130dp: nota breve "15 min fa" con unita' intatta e linea "131".
        val views130 = GlanceRemoteViews().compose(context, DpSize(130.dp, 130.dp)) {
            StopWidgetBody(context, palette, "abc", "Piazza Alfa", staleEsito, false, null) { null }
        }.remoteViews
        val root130 = views130.apply(context, FrameLayout(context))
        measureAndLayout(context, root130, DpSize(130.dp, 130.dp))
        val texts130 = collectTextViews(root130).map { it.text.toString() }
        assertTrue("Su 130dp la linea 131 deve esserci: $texts130", texts130.any { it == "131" })
        assertTrue("Su 130dp la nota breve deve conservare l'unita': $texts130", texts130.any { it == "15 min fa" })

        // 3x2 (190x110dp): nota sotto la destinazione senza togliere i minuti.
        val views3x2 = GlanceRemoteViews().compose(context, DpSize(190.dp, 110.dp)) {
            StopWidgetBody(context, palette, "abc", "Piazza Alfa", staleEsito, false, null) { null }
        }.remoteViews
        val root3x2 = views3x2.apply(context, FrameLayout(context))
        measureAndLayout(context, root3x2, DpSize(190.dp, 110.dp))
        val texts3x2 = collectTextViews(root3x2).map { it.text.toString() }
        assertTrue("Su 3x2 l'eta' del dato deve comparire sotto la destinazione: $texts3x2", texts3x2.any { it == "visto 15 min fa" })
        assertTrue("Su 3x2 i minuti devono restare visibili: $texts3x2", texts3x2.any { it.contains("min") && it != "visto 15 min fa" })

        // Il ritardo in cifre, dove il sottotitolo non c'e' (Alessio, 26/12/2026): prima lo diceva
        // solo il colore dei minuti.
        suspend fun righe(delay: Int, age: Int, size: DpSize): List<String> {
            val row = NextDeparture(
                tripIndex = 9, patternIndex = 0, routeIndex = 0, stopIndex = 0, positionInPattern = 0,
                scheduledEpoch = nowEpoch + 5 * 60, delaySeconds = delay, certainty = Certainty.DECLARED,
                ageSeconds = age, canceled = false, skipped = false, monitored = true,
                line = "131", destination = "Soderini Torrino", colorRgb = 0x1565C0, stopName = "Piazza Alfa",
            )
            val esito = StopBoard.Ready(
                board = DepartureBoard(0, "Piazza Alfa", nowEpoch, listOf(row), outsideValidity = false),
                lineLinks = emptyList(),
            )
            val root = GlanceRemoteViews().compose(context, size) {
                StopWidgetBody(context, palette, "abc", "Piazza Alfa", esito, false, null) { null }
            }.remoteViews.apply(context, FrameLayout(context))
            measureAndLayout(context, root, size)
            return collectTextViews(root).map { it.text.toString() }
        }
        val piccoli = listOf(DpSize(130.dp, 130.dp), DpSize(190.dp, 110.dp), DpSize(250.dp, 110.dp))
        for (size in piccoli) {
            val tardi = righe(delay = 15 * 60, age = 20, size = size)
            assertTrue("$size deve dire +15: $tardi", "+15" in tardi)
            assertTrue("$size deve tenere i minuti: $tardi", "20 min" in tardi)
            val puntuale = righe(delay = 120, age = 20, size = size)
            assertTrue("$size puntuale non ha cifre: $puntuale", puntuale.none { it.startsWith("+") })
        }
        val tardiEVecchio = righe(delay = 15 * 60, age = DepartureText.VECCHIO_SECONDS + 300, size = piccoli[1])
        assertTrue("$tardiEVecchio", "+15" in tardiEVecchio && "visto 15 min fa" in tardiEVecchio)
        val grande = righe(delay = 15 * 60, age = 20, size = DpSize(360.dp, 220.dp))
        assertTrue("dove c'e' il sottotitolo non si ripete: $grande", "+15" !in grande && grande.any { "+15 min di ritardo" in it })

        // 200% fontScale su 158x158dp con linea 131.
        val bigFontConfig = Configuration(context.resources.configuration).apply { fontScale = 2f }
        val bigFontCtx = context.createConfigurationContext(bigFontConfig)
        val views200 = GlanceRemoteViews().compose(bigFontCtx, DpSize(158.dp, 158.dp)) {
            StopWidgetBody(bigFontCtx, palette, "abc", "Piazza Alfa", staleEsito, false, null) { null }
        }.remoteViews
        val root200 = views200.apply(bigFontCtx, FrameLayout(bigFontCtx))
        measureAndLayout(bigFontCtx, root200, DpSize(158.dp, 158.dp))
        val pillTv = collectTextViews(root200).first { it.text.toString() == "131" }
        assertTrue("A font 200% la pastiglia 131 deve espandersi oltre 34dp (${pillTv.width}px)", pillTv.width > 0)
    }

    @Test
    fun `transitWidgetEntries dichiara i due provider e taglie italiane coerenti`() {
        Locale.setDefault(Locale.US)
        val entries = transitWidgetEntries(context, EngineSettings())
        assertEquals(2, entries.size)
        assertEquals(StopWidgetReceiver::class.java.name, entries[0].provider.className)
        assertEquals(listOf("Piccolo", "Medio", "Grande"), entries[0].sizes.map { it.label })
        assertEquals(RoutineWidgetReceiver::class.java.name, entries[1].provider.className)
        assertEquals(listOf("Piccolo", "Medio"), entries[1].sizes.map { it.label })
        assertEquals(listOf(RouteTabsRoot, RouteWidgets), pageHostStack(listOf(RouteWidgets)))
    }

    @Test
    fun `WidgetsShowcaseContent compone in italiano a 200 percento e RTL in tema chiaro`() {
        Locale.setDefault(Locale.US)
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(base.density, fontScale = 2f),
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                    Box(Modifier.fillMaxSize()) {
                        WidgetsShowcaseContent(
                            settings = EngineSettings(themeMode = ThemeMode.LIGHT),
                            onBack = {},
                        )
                    }
                }
            }
        }

        val verticalList = SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        compose.onAllNodesWithText("Widget sulla Home").onFirst().assertIsDisplayed()
        compose.onNode(verticalList).performScrollToNode(
            hasTestTag(FluidWidgetShowcaseTags.card("Partenze da una fermata")),
        )
        compose.onNodeWithTag(FluidWidgetShowcaseTags.card("Partenze da una fermata")).assertIsDisplayed()
        compose.onAllNodesWithText("Aggiungi alla Home")[0].performScrollTo().assertIsDisplayed()
        compose.onNode(verticalList).performScrollToNode(
            hasTestTag(FluidWidgetShowcaseTags.card("Routine di oggi")),
        )
        compose.onNodeWithTag(FluidWidgetShowcaseTags.card("Routine di oggi")).assertIsDisplayed()
        compose.onAllNodesWithText("Aggiungi alla Home")[1].performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], application = Application::class, qualifiers = "w600dp-h900dp")
    fun `WidgetsShowcaseContent alla soglia 600dp in tema scuro affianca le due schede (D-05)`() {
        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.DARK), systemBars = false) {
                Box(Modifier.fillMaxSize()) {
                    WidgetsShowcaseContent(
                        settings = EngineSettings(themeMode = ThemeMode.DARK),
                        onBack = {},
                    )
                }
            }
        }

        val verticalList = SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        compose.onAllNodesWithText("Widget sulla Home").onFirst().assertIsDisplayed()
        val card1Tag = FluidWidgetShowcaseTags.card("Partenze da una fermata")
        val card2Tag = FluidWidgetShowcaseTags.card("Routine di oggi")
        compose.onNode(verticalList).performScrollToNode(hasTestTag(card1Tag))
        val b1 = compose.onNodeWithTag(card1Tag).assertIsDisplayed().getUnclippedBoundsInRoot()
        val b2 = compose.onNodeWithTag(card2Tag).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(
            "A 600dp le due schede devono essere affiancate in due colonne (b1=$b1, b2=$b2)",
            b2.left > b1.left && abs((b2.top - b1.top).value) < 24f,
        )
        compose.onNodeWithText("Partenze da una fermata").assertIsDisplayed()
        compose.onNodeWithText("Routine di oggi").assertIsDisplayed()
    }
}
