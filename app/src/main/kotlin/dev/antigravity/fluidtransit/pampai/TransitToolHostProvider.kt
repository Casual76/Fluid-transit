package dev.antigravity.fluidtransit.pampai

import android.content.Context
import android.content.Intent
import android.location.LocationManager
import dev.antigravity.fluidengine.ai.bridge.AiToolHostProvider
import dev.antigravity.fluidengine.ai.bridge.ReadyState
import dev.antigravity.fluidengine.ai.bridge.RemoteCall
import dev.antigravity.fluidengine.ai.tools.AiTool
import dev.antigravity.fluidengine.ai.tools.AiToolGroup
import dev.antigravity.fluidengine.ai.tools.ConfirmationText
import dev.antigravity.fluidengine.ai.tools.ToolExecution
import dev.antigravity.fluidengine.ai.tools.ToolOutput
import dev.antigravity.fluidengine.ai.tools.ToolRegistry
import dev.antigravity.fluidtransit.FluidTransitApp
import dev.antigravity.fluidtransit.ai.tools.ActionOutcome
import dev.antigravity.fluidtransit.ai.tools.ActionSink
import dev.antigravity.fluidtransit.ai.tools.AllTools
import dev.antigravity.fluidtransit.ai.tools.AssistantAction
import dev.antigravity.fluidtransit.ai.tools.ToolContext
import dev.antigravity.fluidtransit.ai.tools.ToolGroup
import dev.antigravity.fluidtransit.ai.tools.TransitTool
import dev.antigravity.fluidtransit.ai.tools.TransitToolBridgeSupport
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject

/**
 * I gruppi degli autobus come li legge PampAI: stessi id dell'assistente di casa, ma con le righe
 * scritte per il router di un assistente a piu' app.
 */
private enum class BridgeGroup(
  override val id: String,
  override val statusKey: String,
  override val hint: String,
  override val loadsWithCategory: Boolean = false,
) : AiToolGroup {
  PLACES("luogo", "places", "fermate, linee, luoghi e indirizzi, i posti salvati, le fermate vicine"),
  SCHEDULE("orari", "schedule", "quando passa un mezzo: prossimi passaggi, orari di una linea o di una fermata in un giorno, il prossimo bus verso un posto", loadsWithCategory = true),
  LIVE("live", "live", "cosa succede adesso: dov'e' un bus, quanto ritardo ha, avvisi di servizio, stato dei dati dal vivo"),
  JOURNEY("viaggio", "journey", "come si va da un posto a un altro, e a che ora conviene uscire", loadsWithCategory = true),
  APP("app", "app", "azioni nell'app: mostrare sulla mappa, navigazione, posti salvati, stelle, preferiti, stato dei dati offline"),
  ROUTINE("routine", "routine", "le routine: i viaggi ricorrenti dell'utente, con giorni e ora"),
  ;

  companion object {
    fun of(group: ToolGroup): BridgeGroup = entries.first { it.id == group.id }
  }
}

/**
 * Uno strumento di Fluid Transit visto da PampAI: lo stesso, col gruppo del ponte e i metadati
 * che servono a chi lo chiama da fuori (conferma, azione). I ventisette strumenti restano quelli
 * dell'assistente di casa, senza i tetti per gruppo: qui il tetto e' quello del ponte.
 */
private class BridgedTool(private val inner: TransitTool) : AiTool<ToolContext> {
  override val name: String = inner.name
  override val group: AiToolGroup = BridgeGroup.of(inner.group)
  override val description: String = inner.description
  override val parameters: JsonObject = inner.parameters
  override val isAction: Boolean = inner.name in TransitToolBridgeSupport.ACTION_TOOLS
  override val needsConfirmation: Boolean = inner.name in TransitToolBridgeSupport.CONFIRMED_TOOLS

  override suspend fun describe(args: JsonObject, ctx: ToolContext): ConfirmationText? =
    TransitToolBridgeSupport.describe(inner, args, ctx)

  override suspend fun run(args: JsonObject, ctx: ToolContext): ToolOutput =
    TransitToolBridgeSupport.execute(inner, args, ctx, execution = null)

  override suspend fun run(args: JsonObject, ctx: ToolContext, execution: ToolExecution): ToolOutput =
    TransitToolBridgeSupport.execute(inner, args, ctx, execution = execution)
}

/**
 * Gli autobus visti da PampAI/Aria. Il punto delicato e' che l'assistente interno vive dentro la
 * mappa: l'indice di ricerca e la posizione arrivavano da li'. Chiamati da fuori, con l'app
 * chiusa, quelli non ci sono — quindi l'indice si costruisce qui la prima volta che serve, e la
 * posizione la si chiede al sistema.
 */
class TransitToolHostProvider : AiToolHostProvider<ToolContext>() {

  private val app: FluidTransitApp get() = context!!.applicationContext as FluidTransitApp

  private val bridged: ToolRegistry<ToolContext> by lazy {
    val tools = AllTools.tools().map { BridgedTool(it) }
    ToolRegistry(tools, BridgeGroup.entries.toList(), actionGroup = null)
  }

  override fun registry(): ToolRegistry<ToolContext> = bridged

  override suspend fun context(call: RemoteCall): ToolContext {
    FluidTransitApp.pinItalianLocale()
    ensureSearchIndex()
    ensureLocation()
    // Verifica sempre il permesso Luoghi prima di esporre `posti_salvati` o percorsi da/verso
    // luoghi dell'Account Pampa: una revoca in Pampa Store ha effetto immediato anche a processo vivo.
    runCatching { app.sharedPlaces.refreshAccess() }
    return ToolContext(
      transit = app.assistantBridge,
      locale = Locale.ITALY,
      // I bus circolano con l'orario italiano, non con quello del telefono.
      // Col fuso di sistema, un telefono impostato su un altro fuso faceva
      // calcolare all'assistente il giorno di servizio sbagliato — e con
      // esso l'intera risposta su cosa passa adesso.
      zone = dev.antigravity.fluidtransit.routing.Ftb.ROME,
      nowMillis = System.currentTimeMillis(),
      actionsEnabled = true,
      actions = BridgeActionSink(app, context!!),
    )
  }

  /**
   * L'indice di fermate e linee.
   *
   * Lo costruiva la mappa, e questo provider — che vive senza mappa, chiamato
   * da un'altra app — se lo ricostruiva per conto suo. Adesso lo costruisce
   * l'Application appena il bundle e' pronto: qui basta aspettarlo, e capita
   * solo su una chiamata arrivata mentre l'app si stava svegliando.
   */
  private suspend fun ensureSearchIndex() {
    if (app.searchIndex.value != null || app.searchIndexFailed.value) return
    // Si aspetta anche il fallimento, non solo l'indice: prima un indice
    // fallito costava otto secondi di attesa a ogni chiamata, perche' da null
    // a null il flusso non emette e l'attesa non si svegliava mai.
    kotlinx.coroutines.withTimeoutOrNull(INDEX_WAIT_MS) {
      kotlinx.coroutines.flow.combine(app.searchIndex, app.searchIndexFailed) { indice, fallito ->
        indice != null || fallito
      }.first { it }
    }
  }

  /**
   * Quanto si aspetta l'indice prima di rispondere senza.
   *
   * Otto secondi come per il bundle nel widget: e' il tempo di aprire un file
   * mappato in memoria e costruire un indice, non di scaricare qualcosa.
   */
  private val INDEX_WAIT_MS = 8_000L

  /**
   * La posizione: la mappa la prende da MapLibre, che qui non c'e'. L'ultima nota del sistema
   * basta per "la fermata piu' vicina", e se manca il permesso resta semplicemente null.
   */
  private fun ensureLocation() {
    if (app.assistantBridge.location != null) return
    val manager = context?.getSystemService(LocationManager::class.java) ?: return
    val ctx = context ?: return
    app.assistantBridge.location = {
      // Il permesso si controlla PRIMA, e a ogni chiamata: si puo' revocare
      // mentre l'app vive. Prima ci si affidava al `runCatching` intorno, che
      // e' peggio di quanto sembri — la SecurityException del primo provider
      // interrompeva la catena, quindi bastava un provider negato per perdere
      // anche quelli che avrebbero risposto.
      val consentito = listOf(
        android.Manifest.permission.ACCESS_COARSE_LOCATION,
        android.Manifest.permission.ACCESS_FINE_LOCATION,
      ).any {
        androidx.core.content.ContextCompat.checkSelfPermission(ctx, it) ==
          android.content.pm.PackageManager.PERMISSION_GRANTED
      }
      if (!consentito) {
        null
      } else {
        runCatching {
          listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .filter { manager.isProviderEnabled(it) }
            .mapNotNull { p -> runCatching { manager.getLastKnownLocation(p) }.getOrNull() }
            .maxByOrNull { it.time }
            ?.let { it.latitude to it.longitude }
        }.getOrNull()
      }
    }
  }

  override fun domain(): String = "bus"

  override fun appLabel(): String = "Fluid Transit"

  override fun routerHint(): String =
    "gli autobus e i mezzi pubblici: quando passa il prossimo, le fermate vicine, dov'e' un bus adesso, come si arriva da un posto a un altro, a che ora uscire, avvisi di servizio"

  /** I posti salvati e le linee preferite: le parole che l'utente dice a voce. */
  override fun vocabulary(): List<String> = runCatching {
    app.assistantBridge.savedPlacesWithId().map { it.label } + app.assistantBridge.starredRoutes().map { it.shortName }
  }.getOrDefault(emptyList())

  // Il provider e' sempre pronto: `stato_dati`, `preferiti_elenco`, `routine_elenco` e `avvisi`
  // funzionano anche mentre il bundle orario manca o si sta scaricando, e gli strumenti di orario
  // rispondono gia' da soli con un errore chiaro quando `reader == null`.
  override fun ready(): ReadyState = ReadyState(true)

  override fun partsAuthority(): String? = null
}

/** Le azioni chieste da fuori: gia' confermate. Quelle che vogliono la mappa la portano davanti. */
private class BridgeActionSink(private val app: FluidTransitApp, private val context: Context) : ActionSink {
  override suspend fun perform(action: AssistantAction): ActionOutcome {
    // Prima si porta l'app davanti, poi si esegue: l'azione della mappa ha bisogno che la mappa
    // sia in ascolto, e il ponte aspetta qualche secondo che lo sia. Fatto dopo, con l'app
    // chiusa, l'azione trovava la mappa assente e falliva sempre.
    if (action is AssistantAction.ShowPlace || action is AssistantAction.ShowStop || action is AssistantAction.ShowRoute ||
      action is AssistantAction.ShowJourneys || action is AssistantAction.StartNavigation
    ) {
      context.packageManager.getLaunchIntentForPackage(context.packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let {
        runCatching { context.startActivity(it) }
      }
    }
    // L'esito vero, con la sua ragione: "fatto" solo se e' stato fatto.
    return app.assistantBridge.execute(action)
  }
}
