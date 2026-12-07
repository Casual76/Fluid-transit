package dev.antigravity.fluidtransit

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.FluidLanguage
import dev.antigravity.fluidengine.foundation.ThemeMode
import dev.antigravity.fluidengine.foundation.UpdateChannel
import dev.antigravity.fluidengine.ui.fluid.FluidAppearanceStrings
import dev.antigravity.fluidengine.ui.fluid.FluidLabels
import dev.antigravity.fluidengine.ui.fluid.FluidScreen
import dev.antigravity.fluidengine.ui.fluid.FluidUpdateChannelStyle
import dev.antigravity.fluidengine.ui.fluid.FluidUpdateStrings
import dev.antigravity.fluidengine.ui.fluid.FluidUpdateUiState
import dev.antigravity.fluidengine.ui.fluid.LocalFluidLabels
import dev.antigravity.fluidengine.ui.fluid.LocalFluidLanguage
import dev.antigravity.fluidengine.ui.fluid.fluidAppearanceSection
import dev.antigravity.fluidengine.ui.fluid.fluidUpdateSection
import dev.antigravity.fluidengine.ui.theme.fluidAccentPresetsOf
import dev.antigravity.fluidtransit.data.bundle.BundleManager.BundleState
import dev.antigravity.fluidtransit.ui.theme.FluidTransitTheme
import dev.antigravity.fluidtransit.ui.theme.TransitBrand
import dev.antigravity.fluidtransit.ui.welcome.WelcomeScreenContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Verifiche di fondazione Fase 0 (Engine 4.0 R35 + Robolectric Compose UI).
 *
 * I qualifier sono in inglese (`en`) apposta: Fluid Transit resta coerente in
 * italiano (D-06) anche su un telefono impostato in un'altra lingua.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "en-w360dp-h640dp-xhdpi")
class Fase0FoundationTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `il tema dell'app fissa l'italiano dell'engine anche su un dispositivo inglese`() {
        var resolvedLanguage: FluidLanguage? = null
        var resolvedLabels: FluidLabels? = null

        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                resolvedLanguage = LocalFluidLanguage.current
                resolvedLabels = LocalFluidLabels.current
            }
        }
        compose.waitForIdle()

        assertEquals(FluidLanguage.Italian, resolvedLanguage)
        assertEquals("Chiudi", resolvedLabels?.close)
        assertEquals("Indietro", resolvedLabels?.back)
        assertEquals("Cancella", resolvedLabels?.clear)
        assertEquals(
            listOf("Blu", "Arancio", "Verde"),
            fluidAccentPresetsOf(FluidLanguage.Italian).map { it.label },
        )
    }

    @Test
    fun `le sezioni di Impostazioni restano in italiano anche su un dispositivo inglese`() {
        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                FluidScreen(title = "Impostazioni") {
                    fluidAppearanceSection(
                        settings = EngineSettings(),
                        onSettingsChange = {},
                        brand = TransitBrand,
                        presets = emptyList(),
                        strings = FluidAppearanceStrings.of(FluidLanguage.Italian),
                        dynamicAccent = false,
                    )
                    fluidUpdateSection(
                        state = FluidUpdateUiState.Idle,
                        onCheck = {},
                        onInstall = {},
                        currentVersion = "1.4.2",
                        lastCheckedAtMillis = null,
                        channel = UpdateChannel.STABLE,
                        onChannelChange = {},
                        channelStyle = FluidUpdateChannelStyle.BetaToggle,
                        strings = FluidUpdateStrings.of(FluidLanguage.Italian),
                    )
                }
            }
        }

        compose.onNodeWithText("Aspetto", ignoreCase = true).assertIsDisplayed()
        compose.onNodeWithText("Chiaro").assertIsDisplayed()
        compose.onNodeWithText("Scuro").assertIsDisplayed()
        compose.onNodeWithText("Appearance", ignoreCase = true).assertDoesNotExist()
        val list = compose.onNode(hasScrollToNodeAction())
        list.performScrollToNode(hasText("Aggiornamenti", ignoreCase = true))
        compose.onNodeWithText("Aggiornamenti", ignoreCase = true).assertIsDisplayed()
        list.performScrollToNode(hasText("Versione installata"))
        compose.onNodeWithText("Versione installata").assertIsDisplayed()
        list.performScrollToNode(hasText("Controlla ora"))
        compose.onNodeWithText("Controlla ora").assertIsDisplayed()
        compose.onNodeWithText("Updates", ignoreCase = true).assertDoesNotExist()
        compose.onNodeWithText("Check now").assertDoesNotExist()
    }

    @Test
    fun `la schermata di benvenuto mostra avanzamento e titolo in chiaro e scuro`() {
        var themeMode by mutableStateOf(ThemeMode.LIGHT)
        var backgroundLuminance = -1f

        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = themeMode), systemBars = false) {
                backgroundLuminance = MaterialTheme.colorScheme.background.luminance()
                WelcomeScreenContent(
                    state = BundleState.Downloading(progress = 0.45f),
                    onDownloadOnMetered = {},
                    onWaitForWifi = {},
                    onRetry = {},
                )
            }
        }

        compose.onNodeWithText("Fluid Transit").assertIsDisplayed()
        compose.onNodeWithText("45%").assertIsDisplayed()
        assertTrue("sfondo chiaro atteso (> 0.5), trovato $backgroundLuminance", backgroundLuminance > 0.5f)

        compose.runOnIdle { themeMode = ThemeMode.DARK }
        compose.waitForIdle()

        compose.onNodeWithText("Fluid Transit").assertIsDisplayed()
        compose.onNodeWithText("45%").assertIsDisplayed()
        assertTrue("sfondo scuro atteso (< 0.2), trovato $backgroundLuminance", backgroundLuminance < 0.2f)
    }

    @Test
    fun `la schermata di benvenuto su rete mobile resta usabile al 200 percento e in RTL`() {
        var downloadClicks = 0
        var wifiClicks = 0

        compose.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 2f),
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT), systemBars = false) {
                    WelcomeScreenContent(
                        state = BundleState.AskMetered(bytes = 8L * 1024 * 1024),
                        onDownloadOnMetered = { downloadClicks++ },
                        onWaitForWifi = { wifiClicks++ },
                        onRetry = {},
                    )
                }
            }
        }

        compose.onNodeWithText("Scarica ora").performScrollTo().performClick()
        compose.onNodeWithText("Aspetta il Wi-Fi").performScrollTo().performClick()
        compose.waitForIdle()

        assertEquals(1, downloadClicks)
        assertEquals(1, wifiClicks)
    }

    @Test
    fun `la schermata di benvenuto in errore permette di riprovare`() {
        var retried = false

        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.DARK), systemBars = false) {
                WelcomeScreenContent(
                    state = BundleState.Failed(message = "Unable to resolve host"),
                    onDownloadOnMetered = {},
                    onWaitForWifi = {},
                    onRetry = { retried = true },
                )
            }
        }

        compose.onNodeWithText("Riprova").performScrollTo().performClick()
        compose.waitForIdle()
        assertTrue(retried)
    }
}
