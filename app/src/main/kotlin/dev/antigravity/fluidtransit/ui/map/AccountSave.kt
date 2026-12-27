package dev.antigravity.fluidtransit.ui.map

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.antigravity.fluidengine.account.AccountSections
import dev.antigravity.fluidengine.account.PlacesAccess
import dev.antigravity.fluidengine.ui.fluid.FluidNotification
import dev.antigravity.fluidengine.ui.fluid.FluidNotificationHostState
import dev.antigravity.fluidengine.ui.fluid.FluidNotificationTone
import dev.antigravity.fluidtransit.FluidTransitApp
import dev.antigravity.fluidtransit.data.account.AccountPlaceSave
import dev.antigravity.fluidtransit.data.account.offersAccountSave
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** L'interruttore del modulo, e che cosa fare quando il posto e' stato salvato qui. */
internal class AccountSave(
    val option: AccountSaveOption,
    val saveIfChosen: (label: String, ref: PlaceRef) -> Unit,
)

/** Che cosa dice l'interruttore «Anche nell'Account Pampa», permesso per permesso. */
internal fun accountSaveDetail(access: PlacesAccess): String = when (access) {
    PlacesAccess.READ_WRITE -> "Lo vedono anche le altre app Pampa. Un nome già usato si sposta qui"
    PlacesAccess.DENIED -> "Permesso negato: si cambia in Pampa Store"
    else -> "Pampa Store ti chiede il permesso"
}

/** Come si racconta il salvataggio nell'account: quello su questo telefono e' gia' riuscito. */
internal fun accountSaveNotice(outcome: AccountPlaceSave, label: String): FluidNotification = when (outcome) {
    AccountPlaceSave.SAVED -> FluidNotification(
        id = "posto-account",
        title = "Salvato anche nell'Account Pampa",
        message = label,
        tone = FluidNotificationTone.Success,
    )
    AccountPlaceSave.NOT_ALLOWED -> FluidNotification(
        id = "posto-account",
        title = "Salvato solo su questo telefono",
        message = "Fluid Transit non ha il permesso di aggiungere luoghi in Pampa Store.",
        tone = FluidNotificationTone.Warning,
    )
    AccountPlaceSave.NO_STORE -> FluidNotification(
        id = "posto-account",
        title = "Salvato solo su questo telefono",
        message = "Pampa Store non ha risposto. Riprova più tardi.",
        tone = FluidNotificationTone.Warning,
    )
}

/**
 * Salvare un posto anche fra i luoghi dell'Account Pampa (chiesto da Alessio il
 * 26/12/2026: fino ad allora i luoghi dell'account si potevano solo leggere).
 *
 * Spento per ogni posto ([place]): mandare un indirizzo a tutte le app e' una
 * scelta, non un'abitudine da ricordare. Acceso per uno e chiuso senza salvare,
 * restava acceso per il successivo, e "Casa" salva al primo tocco. Null dove
 * non si propone.
 */
@Composable
internal fun rememberAccountSave(
    app: FluidTransitApp,
    scope: CoroutineScope,
    notifications: FluidNotificationHostState?,
    /** Il posto aperto, o null se la scheda e' un'altra. */
    place: PlaceRef?,
): AccountSave? {
    val context = LocalContext.current
    val access by app.sharedPlaces.access.collectAsStateWithLifecycle()
    val visible by app.accountGateway.accountVisible.collectAsStateWithLifecycle()
    var chosen by rememberSaveable(place?.lat, place?.lon) { mutableStateOf(false) }
    // Mandato nella pagina dei luoghi dello Store: se torna col permesso, si accende.
    var awaited by rememberSaveable(place?.lat, place?.lon) { mutableStateOf(false) }
    // Il permesso si chiede qui e non al salvataggio: la richiesta e' una
    // schermata dello Store, e in mezzo a "Salva" sembrerebbe un errore.
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        scope.launch { chosen = app.sharedPlaces.refreshAccess() == PlacesAccess.READ_WRITE }
    }
    // Il permesso si cambia in Pampa Store, cioe' con quest'app in pausa.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (place != null) app.sharedPlaces.refreshAccessAsync()
    }
    LaunchedEffect(awaited, access) {
        if (awaited && access == PlacesAccess.READ_WRITE) {
            awaited = false
            chosen = true
        }
    }
    if (place == null || !offersAccountSave(access, visible)) return null
    return AccountSave(
        option = AccountSaveOption(
            checked = chosen && access == PlacesAccess.READ_WRITE,
            detail = accountSaveDetail(access),
            onChange = { on ->
                when {
                    !on -> chosen = false
                    access == PlacesAccess.READ_WRITE -> chosen = true
                    // Dopo un «no» lo Store non richiede piu': si cambia dalla sua pagina.
                    // Si apre senza aspettare un risultato: e' un'altra attivita' in un altro
                    // task, e Android risponderebbe subito «annullato».
                    access == PlacesAccess.DENIED -> {
                        val page = app.accountGateway.storeIntent(AccountSections.PLACES)
                        awaited = page != null && runCatching { context.startActivity(page) }.isSuccess
                    }
                    else ->
                        app.sharedPlaces.requestIntent(write = true)
                            ?.let { runCatching { consent.launch(it) } }
                }
            },
        ),
        saveIfChosen = { label, ref ->
            if (chosen && access == PlacesAccess.READ_WRITE) {
                chosen = false
                scope.launch {
                    val outcome = app.sharedPlaces.save(label, ref.lat, ref.lon, accountAddress(ref))
                    notifications?.show(accountSaveNotice(outcome, label.trim()))
                }
            }
        },
    )
}

/**
 * L'indirizzo da accompagnare al punto: quello trovato con la ricerca. Un punto
 * toccato sulla mappa non ne ha, e per un posto gia' personale il contesto dice
 * da dove viene («Da Account Pampa»), non dove sta.
 */
internal fun accountAddress(ref: PlaceRef): String? =
    if (ref.isPersonal) null else ref.context.trim().takeIf { it.isNotEmpty() }?.let { "${ref.name}, $it" }
