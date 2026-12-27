package dev.antigravity.fluidtransit.data.account

import android.content.Context
import android.content.Intent
import dev.antigravity.fluidengine.account.AccountState
import dev.antigravity.fluidengine.account.AppKeyResult
import dev.antigravity.fluidengine.account.BackupInfo
import dev.antigravity.fluidengine.account.KeyPurpose
import dev.antigravity.fluidengine.account.PampaAccount
import dev.antigravity.fluidengine.account.Place
import dev.antigravity.fluidengine.account.PlacesAccess
import dev.antigravity.fluidengine.account.PlacesResult
import dev.antigravity.fluidengine.account.TokenResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Porta minimale verso [PampaAccount] per la sincronizzazione E2E, i backup
 * cifrati, i luoghi condivisi e l'uscita da remoto (`onWiped`). Isola il
 * singleton Android dell'engine cosi' sincronizzazione, crittografia, backup
 * e luoghi condivisi si provano in JVM e Robolectric senza dipendere da un
 * Pampa Store installato.
 */
interface TransitAccountGateway {
    val packageName: String
    val state: StateFlow<AccountState>

    /**
     * Ha senso mostrare l'account? Falso finche' Pampa Store lo tiene chiuso e
     * nessuno e' entrato (R39.4). Dice solo che cosa disegnare: chi puo'
     * entrare lo decide lo Store.
     */
    val accountVisible: StateFlow<Boolean>
    suspend fun refresh(): AccountState
    suspend fun token(audience: String, scopes: Set<String>): TokenResult
    suspend fun appKey(purpose: KeyPurpose): AppKeyResult
    suspend fun availableBackups(): List<BackupInfo> = emptyList()
    fun places(): Flow<PlacesResult>
    suspend fun placesAccess(): PlacesAccess

    /** Aggiunge o sposta un luogo comune, se l'utente ha dato il permesso di scrivere. */
    suspend fun putPlace(place: Place): PlacesResult = PlacesResult.NoStore
    fun placesRequestIntent(write: Boolean = false): Intent?
    fun storeIntent(section: String): Intent?
    fun onWiped(handler: suspend () -> Unit)
}

/** Implementazione di produzione sopra [PampaAccount] (zero rete diretta, regola R9). */
class PampaAccountGateway(context: Context) : TransitAccountGateway {
    private val appContext = context.applicationContext

    override val packageName: String
        get() = appContext.packageName

    override val state: StateFlow<AccountState>
        get() = PampaAccount.state(appContext)

    override val accountVisible: StateFlow<Boolean>
        get() = PampaAccount.accountVisible(appContext)

    override suspend fun refresh(): AccountState = PampaAccount.refresh(appContext)

    override suspend fun token(audience: String, scopes: Set<String>): TokenResult =
        PampaAccount.token(appContext, audience, scopes)

    override suspend fun appKey(purpose: KeyPurpose): AppKeyResult =
        PampaAccount.appKey(appContext, purpose)

    override suspend fun availableBackups(): List<BackupInfo> =
        PampaAccount.availableBackups(appContext)

    override fun places(): Flow<PlacesResult> = PampaAccount.places(appContext)

    override suspend fun placesAccess(): PlacesAccess = PampaAccount.placesAccess(appContext)

    override suspend fun putPlace(place: Place): PlacesResult = PampaAccount.putPlace(appContext, place)

    override fun placesRequestIntent(write: Boolean): Intent? =
        PampaAccount.placesRequestIntent(appContext, write)

    override fun storeIntent(section: String): Intent? =
        PampaAccount.storeIntent(appContext, section)

    override fun onWiped(handler: suspend () -> Unit) {
        PampaAccount.onWiped(appContext, handler)
    }
}
