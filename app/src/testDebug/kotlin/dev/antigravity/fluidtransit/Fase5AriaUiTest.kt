package dev.antigravity.fluidtransit

import android.app.Application
import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistConsent
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistConsentAnswer
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistConsentState
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistError
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistExecutor
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistHost
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistPolicy
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistProgress
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistReceipt
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistRequest
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistStatus
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistStatusLine
import dev.antigravity.fluidengine.ai.bridge.assist.AiAssistTexts
import dev.antigravity.fluidengine.ai.bridge.assist.InMemoryAiAssistConsentStore
import dev.antigravity.fluidengine.ai.tools.AiStatusPhrases
import dev.antigravity.fluidengine.ai.tools.AiStatusStep
import dev.antigravity.fluidengine.aiui.aria.FluidAriaState
import dev.antigravity.fluidengine.aiui.aria.FluidAskAria
import dev.antigravity.fluidengine.aiui.aria.FluidAskAriaHome
import dev.antigravity.fluidengine.aiui.aria.FluidAskAriaNoteKind
import dev.antigravity.fluidengine.aiui.aria.FluidAskAriaRequest
import dev.antigravity.fluidengine.aiui.aria.FluidAskAriaState
import dev.antigravity.fluidengine.aiui.aria.FluidAskAriaStrings
import dev.antigravity.fluidengine.aiui.aria.FluidAskAriaTags
import dev.antigravity.fluidengine.aiui.chat.FluidComposerPagePill
import dev.antigravity.fluidengine.aiui.chat.FluidPageContextStrings
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.FluidLanguage
import dev.antigravity.fluidengine.foundation.ThemeMode
import dev.antigravity.fluidengine.ui.fluid.rememberGlassBackdrop
import dev.antigravity.fluidtransit.data.nav.NavLeg
import dev.antigravity.fluidtransit.data.nav.NavPlan
import dev.antigravity.fluidtransit.data.nav.NavState
import dev.antigravity.fluidtransit.routing.Certainty
import dev.antigravity.fluidtransit.routing.DepartureBoard
import dev.antigravity.fluidtransit.routing.NextDeparture
import dev.antigravity.fluidtransit.ui.assistant.TransitAriaBackend
import dev.antigravity.fluidtransit.ui.assistant.TransitAriaController
import dev.antigravity.fluidtransit.ui.assistant.WhatAriaSeesDialog
import dev.antigravity.fluidtransit.ui.assistant.buildTransitAriaPage
import dev.antigravity.fluidtransit.ui.map.Panel
import dev.antigravity.fluidtransit.ui.map.PlaceRef
import dev.antigravity.fluidtransit.ui.map.RouteInfo
import dev.antigravity.fluidtransit.ui.map.StopTap
import dev.antigravity.fluidtransit.ui.nav.Deeplink
import dev.antigravity.fluidtransit.ui.settings.AriaSettingsSection
import dev.antigravity.fluidtransit.ui.theme.FluidTransitTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Prove Robolectric + Compose UI della Fase 5 («Chiedi ad Aria» tramite PampAI, D-01):
 * - controller (`TransitAriaController`): streaming, ragionamento, ricevute, regola R3 su `retryable`,
 *   consenso `ConsentRequired` (con pagina / senza pagina / negato), stati `AiAssistEntry` / `NotAuthorized`;
 * - `buildTransitAriaPage` (contesto PII-free + indirizzi canonici F8.12 `fluidtransit://...`);
 * - `Deeplink.parse("fluidtransit://stop/<hex>")` senza `?name=` (Tool Card v1);
 * - `FluidAskAriaHome` + `FluidAskAria` (goccia spenta, pronta, `FluidComposerPagePill`, `WhatAriaSeesDialog`)
 *   e `AriaSettingsSection` in chiaro/scuro, `fontScale = 2.0f` e RTL.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class Fase5AriaUiTest {

    @get:Rule
    val compose = createComposeRule()

    private class FakeBackend(
        var statusToReturn: AiAssistStatus = AiAssistStatus(ready = true),
        var askHandler: (AiAssistRequest) -> Flow<AiAssistProgress> = { flow {} },
        var installIntentValue: Intent? = Intent("dev.pampa.account.OPEN"),
        var openIntentValue: Intent? = Intent("dev.pampa.pampai.OPEN"),
        var consentIntentValue: Intent? = Intent("dev.pampa.pampai.CONSENT"),
        var openChatIntentValue: Intent? = Intent("dev.pampa.pampai.CHAT"),
    ) : TransitAriaBackend {
        val requests = mutableListOf<AiAssistRequest>()
        override suspend fun check(): AiAssistStatus = statusToReturn
        override fun ask(request: AiAssistRequest): Flow<AiAssistProgress> {
            requests += request
            return askHandler(request)
        }

        override fun consentIntent(page: Boolean): Intent? = consentIntentValue
        override fun installIntent(): Intent? = installIntentValue
        override fun openIntent(): Intent? = openIntentValue
        override fun openChatIntent(chatId: String): Intent? = openChatIntentValue
    }

    // --------------------------------------------------- TransitAriaController

    @Test
    fun `una risposta che arriva mentre si dimentica non torna sullo schermo`() = runTest {
        val arriva = CompletableDeferred<Unit>()
        // Il lavoro e' gia' annullato ma sta ancora scrivendo: e' la gara che `cancel` da solo non vince.
        val lenta = object : Flow<AiAssistProgress> {
            override suspend fun collect(collector: FlowCollector<AiAssistProgress>) {
                withContext(NonCancellable) { arriva.await() }
                collector.emit(AiAssistProgress(text = "Per casa prendi il 14", chatId = "chat-1"))
            }
        }
        val controller = TransitAriaController(FakeBackend(askHandler = { lenta }), TestScope(StandardTestDispatcher(testScheduler)))
        controller.ask(FluidAskAriaRequest("req-1", "Come torno a casa?"), page = null)
        advanceUntilIdle()

        controller.forget()
        arriva.complete(Unit)
        advanceUntilIdle()

        assertNull(controller.turn.value)
        assertNull(controller.lastChatId.value)
    }

    @Test
    fun `controller segue streaming passi ragionamento conferma e ricevute tipizzate`() = runTest {
        val stream = MutableSharedFlow<AiAssistProgress>(extraBufferCapacity = 8)
        val backend = FakeBackend(askHandler = { stream })
        val controller = TransitAriaController(backend, TestScope(StandardTestDispatcher(testScheduler)))

        val req = FluidAskAriaRequest("req-1", "Quando passa il 12?")
        controller.ask(req, page = null)
        advanceUntilIdle()

        // Il placeholder iniziale vuoto non deve sostituire `pending` prima di progressi reali.
        stream.tryEmit(AiAssistProgress())
        advanceUntilIdle()
        assertNull(controller.turn.value)

        // Passo strumento -> UsingTools
        val toolStep = AiStatusStep(AiStatusPhrases.KindTool, "Leggo le partenze", app = "dev.antigravity.fluidtransit")
        stream.tryEmit(
            AiAssistProgress(
                status = AiAssistStatusLine("Leggo le partenze", app = "dev.antigravity.fluidtransit", kind = AiStatusPhrases.KindTool),
                steps = listOf(toolStep),
            ),
        )
        advanceUntilIdle()
        assertEquals(FluidAriaState.UsingTools, controller.turn.value?.state)
        assertEquals("Leggo le partenze", controller.turn.value?.status)
        assertEquals(1, controller.turn.value?.steps?.size)

        // Attesa conferma strumento -> frase italiana dedicata
        stream.tryEmit(AiAssistProgress(awaitingConfirmation = true, steps = listOf(toolStep)))
        advanceUntilIdle()
        assertEquals("Aspetto la tua conferma", controller.turn.value?.status)

        // Testo in arrivo + completamento con ricevute di tutti e tre gli esiti
        stream.tryEmit(
            AiAssistProgress(
                text = "Il 12 passa tra 3 minuti.",
                done = true,
                steps = listOf(toolStep),
                workMillis = 2_400L,
                receipts = listOf(
                    AiAssistReceipt("Fermata messa nei preferiti", outcome = AiAssistReceipt.OutcomeDone),
                    AiAssistReceipt("Routine da verificare", outcome = AiAssistReceipt.OutcomeUncertain),
                    AiAssistReceipt("Aggiornamento non riuscito", outcome = AiAssistReceipt.OutcomeFailed),
                ),
            ),
        )
        advanceUntilIdle()
        val finalTurn = controller.turn.value
        assertNotNull(finalTurn)
        assertEquals(FluidAriaState.Done, finalTurn!!.state)
        assertEquals("Il 12 passa tra 3 minuti.", finalTurn.answer)
        assertEquals(2_400L, finalTurn.workMillis)
        assertEquals(
            listOf(FluidAskAriaNoteKind.Done, FluidAskAriaNoteKind.Uncertain, FluidAskAriaNoteKind.Failed),
            finalTurn.notes.map { it.kind },
        )
    }

    @Test
    fun `regola R3 retryable falso dopo scrittura eseguita e vero su timeout pulito`() = runTest {
        val backend = FakeBackend(
            askHandler = { req ->
                flow {
                    if (req.task.text.contains("scrittura")) {
                        emit(
                            AiAssistProgress(
                                receipts = listOf(AiAssistReceipt("Routine creata", outcome = AiAssistReceipt.OutcomeDone)),
                                error = AiAssistError(AiAssistError.Timeout),
                            ),
                        )
                    } else {
                        emit(AiAssistProgress(error = AiAssistError(AiAssistError.Timeout)))
                    }
                }
            },
        )
        val controller = TransitAriaController(backend, TestScope(StandardTestDispatcher(testScheduler)))

        // Caso 1: timeout dopo ricevuta Done -> retryable MUST be false e retry() non reinvia!
        controller.ask(FluidAskAriaRequest("w-1", "Fai una scrittura"), page = null)
        advanceUntilIdle()
        assertEquals(false, controller.turn.value?.retryable)
        val countBefore = backend.requests.size
        controller.retry()
        advanceUntilIdle()
        assertEquals("retry() non deve mai ripetere una domanda dopo una scrittura", countBefore, backend.requests.size)

        // Caso 2: timeout senza scritture -> retryable vero e retry(includePage = false) toglie la pagina
        val stopPage = buildTransitAriaPage(panel = Panel.Stop(StopTap("ab12", "Soderini")))
        controller.ask(FluidAskAriaRequest("r-1", "Solo lettura"), page = stopPage)
        advanceUntilIdle()
        assertEquals(stopPage, backend.requests.last().page)
        assertEquals(true, controller.turn.value?.retryable)
        controller.retry(includePage = false)
        advanceUntilIdle()
        assertEquals(countBefore + 2, backend.requests.size)
        assertNull("Riprova con chip pagina spento non deve inviare la pagina", backend.requests.last().page)
        assertTrue(controller.turn.value?.id != "r-1")
    }

    @Test
    fun `un flusso che si rompe conserva risposta e ricevute e non riprova una scrittura`() = runTest {
        var outcome: String? = null
        val backend = FakeBackend(
            askHandler = {
                flow {
                    outcome?.let {
                        emit(
                            AiAssistProgress(
                                text = "Ho creato la routine",
                                receipts = listOf(AiAssistReceipt("Routine creata", outcome = it)),
                            ),
                        )
                    }
                    throw IllegalStateException("ponte caduto")
                }
            },
        )
        val controller = TransitAriaController(backend, TestScope(StandardTestDispatcher(testScheduler)))

        for (written in listOf(AiAssistReceipt.OutcomeDone, AiAssistReceipt.OutcomeUncertain)) {
            outcome = written
            controller.ask(FluidAskAriaRequest("req-$written", "Crea la routine"), page = null)
            advanceUntilIdle()
            val turn = controller.turn.value!!
            assertEquals(FluidAriaState.Error, turn.state)
            assertNotNull(turn.error)
            assertEquals("Ho creato la routine", turn.answer)
            assertEquals(listOf("Routine creata"), turn.notes.map { it.text })
            assertFalse(turn.retryable)
            val sent = backend.requests.size
            controller.retry()
            advanceUntilIdle()
            assertEquals("Una scrittura fatta o incerta non si rimanda", sent, backend.requests.size)
        }

        // Caduto prima di fare qualcosa: la risposta di prima non c'entra, e riprovare e' giusto.
        outcome = null
        controller.ask(FluidAskAriaRequest("req-vuota", "Quando passa il 12?"), page = null)
        advanceUntilIdle()
        assertEquals("req-vuota", controller.turn.value!!.id)
        assertTrue(controller.turn.value!!.notes.isEmpty())
        assertTrue(controller.turn.value!!.retryable)
    }

    @Test
    fun `revoca consenso a domanda gia ammessa conserva ricevute e non reinvia scritture`() = runTest {
        val stream = MutableSharedFlow<AiAssistProgress>(extraBufferCapacity = 8)
        val backend = FakeBackend(askHandler = { stream })
        val controller = TransitAriaController(backend, TestScope(StandardTestDispatcher(testScheduler)))
        val page = buildTransitAriaPage(panel = Panel.Stop(StopTap("ab12", "Soderini")))

        controller.ask(FluidAskAriaRequest("rev-1", "Crea routine"), page = page)
        advanceUntilIdle()

        // Prima emissione senza errore -> la richiesta e' stata ammessa da PampAI.
        stream.tryEmit(AiAssistProgress())
        // Poi arriva una ricevuta di scrittura e una revoca del consenso pagina in corso d'opera.
        stream.tryEmit(
            AiAssistProgress(
                receipts = listOf(AiAssistReceipt("Routine creata", outcome = AiAssistReceipt.OutcomeDone)),
                error = AiAssistError(AiAssistError.ConsentRequired, needs = setOf(AiAssistError.NeedsPage)),
            ),
        )
        advanceUntilIdle()

        assertNull("Revoca a domanda ammessa non deve aprire il reinvio automatico", controller.pendingConsent.value)
        val shown = controller.turn.value
        assertNotNull(shown)
        assertEquals(1, shown!!.notes.size)
        assertEquals(FluidAskAriaNoteKind.Done, shown.notes.first().kind)
        assertFalse("Dopo una scrittura retryable deve restare falso", shown.retryable)
    }

    @Test
    fun `consenso pre ammissione e idempotente su ricreazione e conserva pending page`() = runTest {
        val backend = FakeBackend(
            askHandler = {
                flow {
                    emit(
                        AiAssistProgress(
                            error = AiAssistError(
                                AiAssistError.ConsentRequired,
                                needs = setOf(AiAssistError.NeedsApp, AiAssistError.NeedsPage),
                            ),
                        ),
                    )
                }
            },
        )
        val controller = TransitAriaController(backend, TestScope(StandardTestDispatcher(testScheduler)))
        val page = buildTransitAriaPage(panel = Panel.Stop(StopTap("ab12", "Soderini")))
        controller.ask(FluidAskAriaRequest("c-1", "Quando passa il 12?"), page = page)
        advanceUntilIdle()

        assertNull("Su ConsentRequired pre-ammissione non deve comparire un errore come risposta", controller.turn.value)
        val pending = controller.pendingConsent.value
        assertNotNull(pending)
        assertTrue(pending!!.askPage)
        assertTrue(pending.needsApp)

        // claimConsentLaunch restituisce l'Intent una sola volta: una ricreazione non rilancia l'Activity.
        assertNotNull(controller.claimConsentLaunch(pending.id))
        assertNull(controller.claimConsentLaunch(pending.id))

        // Esito con consentId diverso non consuma la richiesta corrente.
        val mismatched = controller.handleConsentAnswer(
            consentId = "altro-id",
            answer = AiAssistConsentAnswer(app = AiAssistConsentState.Allowed, page = AiAssistConsentState.Allowed),
        )
        assertNull(mismatched.resendText)
        assertEquals(pending.id, controller.pendingConsent.value?.id)

        // L'utente sceglie «Consenti» -> reinvia con esattamente la `pending.page` originale.
        val withPage = controller.handleConsentAnswer(
            consentId = pending.id,
            answer = AiAssistConsentAnswer(app = AiAssistConsentState.Allowed, page = AiAssistConsentState.Allowed),
        )
        assertEquals("Quando passa il 12?", withPage.resendText)
        assertEquals(page, withPage.resendPage)
        assertEquals(true, withPage.includePageOverride)

        // L'utente sceglie «Senza la pagina» -> reinvia la domanda ma spegne il chip pagina e azzera resendPage.
        controller.ask(FluidAskAriaRequest("c-2", "Altra domanda"), page = page)
        advanceUntilIdle()
        val p2 = controller.pendingConsent.value!!
        val withoutPage = controller.handleConsentAnswer(
            consentId = p2.id,
            answer = AiAssistConsentAnswer(app = AiAssistConsentState.Allowed, page = AiAssistConsentState.Denied),
        )
        assertEquals("Altra domanda", withoutPage.resendText)
        assertNull(withoutPage.resendPage)
        assertEquals(false, withoutPage.includePageOverride)

        // L'utente rifiuta l'app -> nessun reinvio.
        controller.ask(FluidAskAriaRequest("c-3", "Terza domanda"), page = page)
        advanceUntilIdle()
        val p3 = controller.pendingConsent.value!!
        val refused = controller.handleConsentAnswer(
            consentId = p3.id,
            answer = AiAssistConsentAnswer(app = AiAssistConsentState.Denied, page = AiAssistConsentState.NotAsked),
        )
        assertNull(refused.resendText)
    }

    @Test
    fun `canContinue attivo solo con chatId reale e contratto AiAssistConsent di engine-ai-bridge`() = runTest {
        val backend = FakeBackend(
            askHandler = { req ->
                flow {
                    val cid = if (req.task.text.contains("chat")) "chat-42" else null
                    emit(AiAssistProgress(text = "Ecco.", done = true, chatId = cid))
                }
            },
        )
        val controller = TransitAriaController(backend, TestScope(StandardTestDispatcher(testScheduler)))

        // Protocollo 3 senza chatId -> canContinue() falso (niente capsula fuorviante)
        controller.ask(FluidAskAriaRequest("p3", "Quando passa il 12?"), page = null)
        advanceUntilIdle()
        assertFalse(controller.canContinue())

        // Con chatId reale -> canContinue() vero e openContinue usa openChatIntent
        controller.ask(FluidAskAriaRequest("p4", "Apri chat"), page = null)
        advanceUntilIdle()
        assertTrue(controller.canContinue())
        var launched = false
        assertTrue(controller.openContinue { launched = true; true })
        assertTrue(launched)

        // Round-trip reale con AiAssistHost + InMemoryAiAssistConsentStore + AiAssistConsent
        val store = InMemoryAiAssistConsentStore()
        val host = AiAssistHost(
            executor = AiAssistExecutor { _, _ -> },
            consents = store,
            policy = AiAssistPolicy(devBuild = true),
        )
        val consent = AiAssistConsent(host)
        val step = consent.begin("dev.antigravity.fluidtransit", withPage = true)
        assertTrue(step is AiAssistConsent.Step.Ask)
        val ask = step as AiAssistConsent.Step.Ask
        assertTrue(ask.askApp && ask.askPage)
        val withoutPageChoice = ask.choices(FluidLanguage.Italian).first { it.allowApp && !it.allowPage }
        val decided = consent.answer(ask, withoutPageChoice)
        val parsed = AiAssistConsent.resultOf(android.app.Activity.RESULT_OK, AiAssistConsent.resultIntent(decided))
        assertEquals(AiAssistConsentState.Allowed, parsed?.app)
        assertEquals(AiAssistConsentState.Denied, parsed?.page)
    }

    @Test
    fun `stati unavailableFor rispettano F9 11 e nessuna azione su NotAuthorized`() = runTest {
        var missingHint: String? = null
        val backend = FakeBackend(installIntentValue = null)
        val controller = TransitAriaController(backend, TestScope(StandardTestDispatcher(testScheduler)))

        // NotInstalled senza Pampa Store -> etichetta «Installa PampAI» e fallback installHint
        val notInstalled = controller.unavailableFor(
            status = AiAssistStatus(ready = false, error = AiAssistError(AiAssistError.NotInstalled)),
            onStartActivity = { false },
            onMissingStore = { missingHint = it },
        )
        assertNotNull(notInstalled)
        assertEquals("PampAI non c'è", notInstalled!!.note)
        assertEquals("Installa PampAI", notInstalled.actionLabel)
        notInstalled.onAction!!.invoke()
        assertEquals(AiAssistTexts.installHint("it"), missingHint)

        // NotAuthorized -> ZERO azione (regola F9.1b / F9.11b: non rivela PampAI)
        val notAuth = controller.unavailableFor(
            status = AiAssistStatus(ready = false, error = AiAssistError(AiAssistError.NotAuthorized)),
            onStartActivity = { true },
            onMissingStore = {},
        )
        assertNotNull(notAuth)
        assertEquals("Aria non è autorizzata per quest'app", notAuth!!.note)
        assertNull("NotAuthorized non deve avere actionLabel", notAuth.actionLabel)
        assertNull("NotAuthorized non deve avere onAction", notAuth.onAction)

        // Ready -> null (goccia accesa)
        assertNull(
            controller.unavailableFor(
                status = AiAssistStatus(ready = true),
                onStartActivity = { true },
                onMissingStore = {},
            ),
        )
    }

    // --------------------------------------------------- AiAssistPage & Deeplink

    @Test
    fun `buildTransitAriaPage genera contesto canonico e privo di coordinate GPS`() {
        val nowEpoch = 1_790_750_000L
        val board = DepartureBoard(
            stopIndex = 1,
            stopName = "Soderini",
            computedAtEpoch = nowEpoch,
            rows = listOf(
                NextDeparture(
                    tripIndex = 1, patternIndex = 0, routeIndex = 1, stopIndex = 1, positionInPattern = 0,
                    scheduledEpoch = nowEpoch + 300, delaySeconds = 60, certainty = Certainty.DECLARED,
                    ageSeconds = 10, canceled = false, skipped = false, monitored = true,
                    line = "12", destination = "Stazione SMN", colorRgb = 0xE67E22, stopName = "Soderini",
                ),
            ),
        )
        val stopPage = buildTransitAriaPage(
            panel = Panel.Stop(StopTap("AB12CD", "Soderini")),
            stopBoard = board,
        )
        assertNotNull(stopPage)
        assertEquals("Fermata Soderini", stopPage!!.title)
        assertEquals("fluidtransit://stop/ab12cd", stopPage.address)
        assertTrue(stopPage.lines.first().contains("Linea 12"))
        assertFalse(stopPage.preview().contains("43."))

        val routePage = buildTransitAriaPage(
            panel = Panel.RouteFull(3),
            routeInfo = RouteInfo(
                routeIndex = 3, shortName = "6", longName = "Novoli - Soffiano", agency = "Autolinee Toscane",
                category = "Urbano", colorRgb = 0x2980B9,
                directions = listOf(RouteInfo.Direction("Novoli", emptyList(), 25)),
                firstDepToday = "05:30", lastDepToday = "23:40", headwayMinutes = 10,
            ),
            routeHashHex = "00ff99",
        )
        assertEquals("fluidtransit://route/00ff99", routePage?.address)

        val navPage = buildTransitAriaPage(
            panel = null,
            navState = NavState("journey", "Careggi", "ride", "Scendi a Careggi", "3 fermate · 7 min", 3, 6, nowEpoch + 420),
            navPlan = NavPlan("journey", "Careggi", listOf(NavLeg.Walk(120, "Soderini", nowEpoch))),
        )
        assertEquals("fluidtransit://nav", navPage?.address)
        assertTrue(navPage!!.title.contains("Careggi"))

        // Mappa nuda -> nessuna pagina da allegare
        assertNull(buildTransitAriaPage(panel = null, navState = null))

        // Verifica deep link canonico emesso dalle Tool Card v1 (senza ?name=)
        val parsed = Deeplink.parse("fluidtransit://stop/ab12cd")
        assertTrue(parsed is Deeplink.Stop)
        assertEquals("ab12cd", (parsed as Deeplink.Stop).idHashHex)
        assertEquals("", parsed.name)

        // Redazione dati personali: luogo salvato, civico e contatti personali non escono in AiAssistPage
        val savedPlacePage = buildTransitAriaPage(
            panel = Panel.Place(PlaceRef("Casa di Mario", "Via Bolognese 42/A, Firenze", 43.80, 11.25, savedId = 7L)),
            savedPlaceLabels = setOf("Casa di Mario"),
        )!!
        assertEquals("Luogo salvato", savedPlacePage.title)
        assertTrue(savedPlacePage.lines.isEmpty())
        assertFalse(savedPlacePage.preview().contains("Mario"))
        assertFalse(savedPlacePage.preview().contains("42"))

        val civicPlacePage = buildTransitAriaPage(
            panel = Panel.Place(PlaceRef("Via Bolognese 42/A", "Scrivi a mario@example.com o 3331234567", 43.80, 11.25)),
        )!!
        assertEquals("Via Bolognese", civicPlacePage.title)
        assertFalse(civicPlacePage.preview().contains("42/A"))
        assertFalse(civicPlacePage.preview().contains("mario@example.com"))
        assertFalse(civicPlacePage.preview().contains("3331234567"))

        val personalNavPage = buildTransitAriaPage(
            panel = null,
            navState = NavState("journey", "Casa", "ride", "Scendi vicino a Casa", "2 fermate", 2, 4, nowEpoch + 300),
            savedPlaceLabels = setOf("Casa"),
        )!!
        assertEquals("Viaggio verso Luogo salvato", personalNavPage.title)
        assertFalse(personalNavPage.preview().contains("Casa"))

        // Fasi "Preparo il viaggio..." e "Arrivato": navState.detail contiene p.destName
        val arrivedSavedNav = buildTransitAriaPage(
            panel = null,
            navState = NavState("journey", "Casa di Mario", "arrived", "Sei arrivato", "Casa di Mario", 0, 4, nowEpoch),
            savedPlaceLabels = setOf("Casa di Mario", "Casa"),
        )!!
        assertEquals("Viaggio verso Luogo salvato", arrivedSavedNav.title)
        assertFalse(arrivedSavedNav.preview().contains("Mario"))
        assertFalse(arrivedSavedNav.preview().contains("Casa"))

        val prepCivicNav = buildTransitAriaPage(
            panel = null,
            navState = NavState("journey", "Via Bolognese 42/A", "prep", "Preparo il viaggio…", "Via Bolognese 42/A", 0, 4, nowEpoch + 600),
        )!!
        assertEquals("Viaggio verso Via Bolognese", prepCivicNav.title)
        assertFalse(prepCivicNav.preview().contains("42/A"))
    }

    // --------------------------------------------------- Compose UI (200%, RTL, Light/Dark)

    @Test
    fun `FluidAskAria spenta mostra perche e azione senza aprire il campo`() {
        val state = FluidAskAriaState()
        val backend = FakeBackend()
        val controller = TransitAriaController(backend, TestScope())
        var actionClicked = false
        val unavailable = controller.unavailableFor(
            status = AiAssistStatus(ready = false, error = AiAssistError(AiAssistError.NotInstalled)),
            onStartActivity = { actionClicked = true; true },
            onMissingStore = {},
        )

        compose.setContent {
            FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT)) {
                val backdrop = rememberGlassBackdrop()
                Box(Modifier.fillMaxSize()) {
                    FluidAskAriaHome(
                        state = state,
                        backdrop = backdrop,
                        strings = FluidAskAriaStrings.of(FluidLanguage.Italian),
                        unavailable = unavailable,
                        modifier = Modifier.align(Alignment.TopEnd),
                    )
                    FluidAskAria(
                        state = state,
                        turn = null,
                        backdrop = backdrop,
                        onSend = {},
                        strings = FluidAskAriaStrings.of(FluidLanguage.Italian),
                    )
                }
            }
        }

        compose.onNodeWithTag(FluidAskAriaTags.Home).assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertFalse("Con goccia spenta il campo non deve mai aprirsi", state.isOpen)
        compose.onNodeWithTag(FluidAskAriaTags.Unavailable).assertIsDisplayed()
        compose.onNodeWithText("PampAI non c'è").assertIsDisplayed()
        compose.onNodeWithTag(FluidAskAriaTags.UnavailableAction).assertIsDisplayed().performClick()
        assertTrue(actionClicked)
    }

    @Test
    fun `FluidAskAria con FluidComposerPagePill e WhatAriaSeesDialog a 200 percento RTL scuro`() {
        val state = FluidAskAriaState()
        val page = buildTransitAriaPage(panel = Panel.Stop(StopTap("ab12", "Soderini")))!!
        var showDialog by mutableStateOf(false)
        var included by mutableStateOf(true)

        compose.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = 2.0f),
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.DARK)) {
                    val backdrop = rememberGlassBackdrop()
                    Box(Modifier.fillMaxSize()) {
                        FluidAskAriaHome(
                            state = state,
                            backdrop = backdrop,
                            strings = FluidAskAriaStrings.of(FluidLanguage.Italian),
                            modifier = Modifier.align(Alignment.TopEnd),
                        )
                        FluidAskAria(
                            state = state,
                            turn = null,
                            backdrop = backdrop,
                            onSend = {},
                            tray = {
                                FluidComposerPagePill(
                                    title = page.title,
                                    included = included,
                                    onIncludedChange = { included = it },
                                    onShowContents = { showDialog = true },
                                    strings = FluidPageContextStrings.of(FluidLanguage.Italian),
                                )
                            },
                            strings = FluidAskAriaStrings.of(FluidLanguage.Italian),
                        )
                        if (showDialog) {
                            WhatAriaSeesDialog(
                                page = page,
                                included = included,
                                onIncludedChange = { included = it },
                                onDismiss = { showDialog = false },
                            )
                        }
                    }
                }
            }
        }

        compose.onNodeWithTag(FluidAskAriaTags.Home).performClick()
        compose.waitForIdle()
        assertTrue(state.isOpen)
        compose.onNodeWithContentDescription("Questa pagina: Fermata Soderini").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertTrue(showDialog)
        compose.onNodeWithText("Cosa vede Aria").assertIsDisplayed()
        compose.onNodeWithText("Non mandare la pagina").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertFalse(included)
        assertFalse(showDialog)
    }

    @Test
    fun `AriaSettingsSection non espone chiavi locali e mostra installHint se manca Pampa Store`() {
        var status by mutableStateOf<AiAssistStatus?>(
            AiAssistStatus(ready = false, error = AiAssistError(AiAssistError.NotInstalled)),
        )
        compose.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 2.0f)) {
                FluidTransitTheme(settings = EngineSettings(themeMode = ThemeMode.LIGHT)) {
                    AriaSettingsSection(
                        status = status,
                        onRunAction = { _, onMissingStore -> onMissingStore(AiAssistTexts.installHint("it")) },
                        onOpenPampai = {},
                    )
                }
            }
        }

        compose.onNodeWithText("PampAI non c'è").assertIsDisplayed()
        compose.onNodeWithText("Installa PampAI").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithText(AiAssistTexts.installHint("it")).assertIsDisplayed()

        // Passaggio a NotAuthorized -> scompare ogni azione E ogni menzione di PampAI (F9.1b / F9.11b)
        compose.runOnIdle {
            status = AiAssistStatus(ready = false, error = AiAssistError(AiAssistError.NotAuthorized))
        }
        compose.waitForIdle()
        compose.onNodeWithText("Aria non è autorizzata per quest'app").assertIsDisplayed()
        assertEquals(0, compose.onAllNodesWithText("Installa PampAI").fetchSemanticsNodes().size)
        assertEquals(
            "In NotAuthorized nessun nodo deve rivelare PampAI",
            0,
            compose.onAllNodesWithText("PampAI", substring = true, ignoreCase = true).fetchSemanticsNodes().size,
        )
        assertEquals(0, compose.onAllNodesWithText("Chiave API", substring = true).fetchSemanticsNodes().size)
    }
}
