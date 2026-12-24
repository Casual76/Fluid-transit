package dev.antigravity.fluidtransit.data.sync

import dev.antigravity.fluidengine.account.AccountState
import dev.antigravity.fluidengine.account.AppKeyResult
import dev.antigravity.fluidengine.account.KeyPurpose
import dev.antigravity.fluidengine.account.TokenResult
import dev.antigravity.fluidengine.account.crypto.PampaBase64
import dev.antigravity.fluidengine.account.crypto.PampaCryptoException
import dev.antigravity.fluidengine.account.crypto.PampaRecordCipher
import dev.antigravity.fluidengine.sync.SyncAccepted
import dev.antigravity.fluidengine.sync.SyncFailure
import dev.antigravity.fluidengine.sync.SyncPullResult
import dev.antigravity.fluidengine.sync.SyncPushBatch
import dev.antigravity.fluidengine.sync.SyncPushResult
import dev.antigravity.fluidengine.sync.SyncRelayException
import dev.antigravity.fluidengine.sync.SyncRemoteRow
import dev.antigravity.fluidengine.sync.SyncSealContext
import dev.antigravity.fluidengine.sync.SyncSealException
import dev.antigravity.fluidengine.sync.SyncSealedPayload
import dev.antigravity.fluidengine.sync.SyncSealer
import dev.antigravity.fluidengine.sync.SyncSnapshotRelay
import dev.antigravity.fluidengine.sync.SyncSpaceId
import dev.antigravity.fluidtransit.data.account.TransitAccountGateway
import dev.antigravity.fluidtransit.data.store.Durable
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Sigillo E2E per `engine-sync` sopra [PampaRecordCipher] e `PampaAccount.appKey(KeyPurpose.APP)`.
 *
 * Ogni riga viaggia chiusa con AES-256-GCM nella busta del contratto Pampa v1
 * (`{v:1, e, alg:"A256GCM", n, c}`), legata a `accountId|packageName|raccolta|recordId|versione`
 * (K4) e protetta contro il ritorno a versioni vecchie (M12) salvando in `noBackupFilesDir`
 * l'ultima versione vista per ciascuna riga.
 *
 * - **Legato alla sessione ([sessionAccountId] + [isSessionValid]):** se l'account cambia o la
 *   generazione viene invalidata in volo, rifiuta immediatamente senza mischiare chiavi o dati.
 * - **Persistenza M12 serializzata:** l'aggiornamento e la scrittura su disco di `lastSeen`
 *   avvengono insieme dentro `versionFileLock`; se il salvataggio fallisce, lo stato in memoria viene
 *   invalidato e l'apertura fallisce con [SyncSealException] invece di proseguire silenziosamente.
 * - **Un pavimento per account:** il file tiene le versioni di ogni account passato da questo
 *   telefono. Con un solo account alla volta bastava passare ad un altro e tornare indietro
 *   perche' il server potesse riproporre righe vecchie al primo, e il telefono le accettasse.
 */
class PampaAppSyncSealer(
    private val gateway: TransitAccountGateway,
    private val versionStoreFile: File,
    private val sessionAccountId: String? = null,
    private val isSessionValid: () -> Boolean = { true },
) : SyncSealer {

    private var cipherAccountId: String? = null
    private var cipher: PampaRecordCipher? = null

    override suspend fun seal(context: SyncSealContext, plaintext: ByteArray): SyncSealedPayload {
        validateContext(context)
        val accountId = requireSessionAccountId()
        val rawKey = gateway.appKey(KeyPurpose.APP)
        ensureSessionStillValid(accountId)
        val keyResult = rawKey as? AppKeyResult.Ok
            ?: throw SyncSealException(sealUnavailableMessage(rawKey))
        val field = try {
            synchronized(versionFileLock) {
                cipherFor(accountId).seal(
                    key = keyResult.currentKey,
                    epoch = keyResult.current,
                    collection = context.space.value,
                    recordId = context.recordId,
                    version = context.version,
                    plaintext = plaintext,
                )
            }
        } catch (e: PampaCryptoException) {
            throw SyncSealException("sigillo non riuscito", e)
        }
        return SyncSealedPayload(PampaBase64.decode(field), keyResult.current)
    }

    override suspend fun open(context: SyncSealContext, payload: SyncSealedPayload): ByteArray {
        validateContext(context)
        val accountId = requireSessionAccountId()
        val rawKey = gateway.appKey(KeyPurpose.APP)
        ensureSessionStillValid(accountId)
        val keyResult = rawKey as? AppKeyResult.Ok
            ?: throw SyncSealException(sealUnavailableMessage(rawKey))
        val field = PampaBase64.encode(payload.bytes)
        return try {
            synchronized(versionFileLock) {
                ensureSessionStillValid(accountId)
                val c = cipherFor(accountId)
                val id = "${context.space.value}|${context.recordId}"
                val before = c.lastSeen()[id]
                val opened = c.open(
                    keyFor = keyResult.keys::get,
                    collection = context.space.value,
                    recordId = context.recordId,
                    version = context.version,
                    field = field,
                )
                if (before == null || context.version > before) {
                    if (!persistLastSeen(accountId, c.lastSeen())) {
                        // Invalida il cifrario in memoria: al prossimo giro rilegge il pavimento reale su disco.
                        cipher = null
                        cipherAccountId = null
                        throw SyncSealException("salvataggio pavimento anti-rollback fallito")
                    }
                }
                opened
            }
        } catch (e: SyncSealException) {
            throw e
        } catch (e: PampaCryptoException) {
            throw SyncSealException("riga non apribile o fuori posto", e)
        }
    }

    private fun requireSessionAccountId(): String {
        if (!isSessionValid()) throw SyncSealException("sessione invalidata")
        val active = (gateway.state.value as? AccountState.SignedIn)?.profile?.id
            ?: throw SyncSealException("nessun account collegato")
        if (sessionAccountId != null && active != sessionAccountId) {
            throw SyncSealException("account cambiato in corso d'opera")
        }
        return active
    }

    private fun ensureSessionStillValid(expectedAccountId: String) {
        if (!isSessionValid()) throw SyncSealException("sessione invalidata")
        val active = (gateway.state.value as? AccountState.SignedIn)?.profile?.id
        if (active != expectedAccountId) {
            throw SyncSealException("account cambiato in corso d'opera")
        }
    }

    private fun validateContext(context: SyncSealContext) {
        if ('|' in context.space.value || '|' in context.recordId) {
            throw SyncSealException("identificativo non valido")
        }
    }

    /**
     * Il cifrario dell'account, con le versioni rilette dal file ogni volta: un altro sigillo dello
     * stesso account puo' averle alzate dopo che questo ha caricato le sue.
     */
    private fun cipherFor(accountId: String): PampaRecordCipher {
        val current = cipher?.takeIf { cipherAccountId == accountId }
            ?: PampaRecordCipher(accountId, gateway.packageName)
        current.remember(loadLastSeen(accountId))
        cipherAccountId = accountId
        cipher = current
        return current
    }

    private fun loadLastSeen(expectedAccountId: String): Map<String, Long> {
        val accounts = try {
            readAccounts()
        } catch (e: IOException) {
            throw SyncSealException("versioni gia' viste non leggibili", e)
        }
        val versions = accounts.optJSONObject(expectedAccountId) ?: return emptyMap()
        return buildMap {
            val keys = versions.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = versions.optLong(k, -1L)
                if (v >= 0L) put(k, v)
            }
        }
    }

    private fun persistLastSeen(accountId: String, versions: Map<String, Long>): Boolean = runCatching {
        val accounts = readAccounts()
        val mapObj = accounts.optJSONObject(accountId) ?: JSONObject()
        for ((k, v) in versions) if (v > mapObj.optLong(k, -1L)) mapObj.put(k, v)
        accounts.put(accountId, mapObj)
        Durable.write(versionStoreFile, JSONObject().put("accounts", accounts).toString())
    }.getOrDefault(false)

    /**
     * I pavimenti di tutti gli account, `accountId -> { "raccolta|riga": versione }`. Legge anche il
     * formato con un account solo (`accountId` + `versions`): chi aggiorna l'app non riparte da zero.
     *
     * Un file che c'e' ma non si legge e' un [IOException], non un archivio vuoto: la scrittura dopo
     * cancellerebbe le versioni di tutti. Un JSON rovinato invece riparte da vuoto, perche' li' non
     * c'e' piu' niente da salvare e rifiutare vorrebbe dire non sincronizzare mai piu'.
     */
    private fun readAccounts(): JSONObject {
        if (!versionStoreFile.exists()) return JSONObject()
        val text = versionStoreFile.readText()
        val root = runCatching { JSONObject(text) }.getOrNull() ?: return JSONObject()
        root.optJSONObject("accounts")?.let { return it }
        val legacyAccount = root.optString("accountId")
        val legacyVersions = root.optJSONObject("versions")
        if (legacyAccount.isEmpty() || legacyVersions == null) return JSONObject()
        return JSONObject().put(legacyAccount, legacyVersions)
    }

    private fun sealUnavailableMessage(result: AppKeyResult): String = when (result) {
        AppKeyResult.NoE2e -> "cifratura dell'account non ancora attiva"
        AppKeyResult.Locked -> "telefono non ancora sbloccato"
        AppKeyResult.NeedsDoor -> "apri Pampa Store per sbloccare l'account"
        AppKeyResult.NotAllowed -> "sincronizzazione non consentita per questa app"
        AppKeyResult.SignedOut -> "nessun account collegato"
        AppKeyResult.NoStore -> "Pampa Store non presente"
        is AppKeyResult.Ok -> "chiave non disponibile"
    }

    companion object {
        /**
         * Uno per processo e non uno per sigillo, perche' il file e' uno per tutti gli account e si
         * riscrive intero: la sessione che finisce e quella che comincia non devono cancellarsi le
         * versioni a vicenda. [deleteVersions] usa lo stesso lock: chi sta aprendo una riga o finisce
         * di scrivere prima della cancellazione, o trova la sessione invalidata, e il file non rinasce.
         */
        private val versionFileLock = Any()

        fun deleteVersions(versionStoreFile: File): Boolean =
            synchronized(versionFileLock) {
                // Anche il file di lavoro: una scrittura interrotta a meta' lo lascia in giro.
                File(versionStoreFile.path + Durable.PART_SUFFIX).delete()
                versionStoreFile.delete()
            }
    }
}

/**
 * Relay HTTP per `engine-sync` verso il contratto v1 dell'Account Pampa
 * (`GET` e `POST /v1/sync/{raccolta}` con token `sync` / `sync.data` e
 * `Idempotency-Key`, speculare ad `AccountSyncRelay` di `engine-account-host`).
 *
 * - Legato a [sessionAccountId] + [isSessionValid] per impedire che una chiamata
 *   in volo legga o scriva usando il token di un account subentrato nel frattempo.
 * - Rifiuta tombstones non cifrate (`deleted == true` o `ciphertext == null`):
 *   tutte e 4 le raccolte Transit usano `active = false` dentro la busta AES-GCM,
 *   chiudendo il bypass M12 delle tombstones in chiaro.
 */
class PampaAppSyncRelay(
    private val gateway: TransitAccountGateway,
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val http: OkHttpClient = defaultHttpClient(),
    private val sessionAccountId: String? = null,
    private val isSessionValid: () -> Boolean = { true },
) : SyncSnapshotRelay {

    @Volatile
    private var lastServerOffsetMillis: Long = 0L

    override suspend fun pull(space: SyncSpaceId, since: Long, limit: Int): SyncPullResult =
        readPage(space, since, limit, rescan = false)

    override suspend fun pullSnapshot(space: SyncSpaceId, since: Long, limit: Int): SyncPullResult =
        readPage(space, since, limit, rescan = true)

    private suspend fun readPage(
        space: SyncSpaceId,
        since: Long,
        limit: Int,
        rescan: Boolean,
    ): SyncPullResult = guard {
        val collection = safeCollection(space)
        val expected = requireSessionAccountId()
        val access = fetchSyncToken(expected)
        val query = "since=$since&limit=$limit" + if (rescan) "&rescan=1" else ""
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/v1/sync/$collection?$query")
            .get()
            .header("accept", "application/json")
            .header("authorization", "Bearer $access")
            .build()
        val response = executeJson(req)
        ensureSessionStillValid(expected)
        val serverNow = serverNow()
        if (response.optionalBoolean("cursorExpired") == true) {
            return@guard SyncPullResult.CursorExpired(serverNow)
        }
        val rows = response.array("records").map(::rowOf)
        val next = response.number("next")
        val checkpoint = maxOf(
            response.number("checkpoint") ?: since,
            rows.maxOfOrNull { it.seq } ?: since,
        )
        SyncPullResult.Rows(
            rows = rows,
            next = next ?: checkpoint,
            hasMore = next != null,
            serverTimeMillis = serverNow,
        )
    }

    override suspend fun push(space: SyncSpaceId, batch: SyncPushBatch): SyncPushResult = guard {
        val collection = safeCollection(space)
        val expected = requireSessionAccountId()
        val access = fetchSyncToken(expected)
        val currentEpoch = (gateway.appKey(KeyPurpose.APP) as? AppKeyResult.Ok)?.current ?: 1
        ensureSessionStillValid(expected)
        val bodyJson = buildJsonObject {
            putJsonArray("changes") {
                for (change in batch.changes) {
                    if ('|' in change.recordId) {
                        throw SyncRelayException(SyncFailure.Rejected("invalid_record_id", "id riga non valido"))
                    }
                    if (change.deleted || change.payload == null) {
                        throw SyncRelayException(SyncFailure.Rejected("unexpected_tombstone", "cancellazione non cifrata non consentita"))
                    }
                    addJsonObject {
                        put("recordId", change.recordId)
                        put("baseVersion", change.baseVersion)
                        put("deleted", false)
                        put("keyVersion", change.payload?.keyVersion ?: currentEpoch)
                        change.payload?.let { payload ->
                            put("ciphertext", PampaBase64.encode(payload.bytes))
                        }
                    }
                }
            }
        }
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/v1/sync/$collection")
            .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("accept", "application/json")
            .header("authorization", "Bearer $access")
            .header("idempotency-key", batch.idempotencyKey)
            .build()
        val response = executeJson(req)
        ensureSessionStillValid(expected)
        val seq = response.number("seq") ?: 0L
        fun parseAccepted(key: String): List<SyncAccepted> = response.optionalArray(key).map { elem ->
            val obj = elem as? JsonObject ?: unreadable()
            val version = obj.number("version")?.takeIf { it > 0 } ?: unreadable()
            SyncAccepted(obj.recordId(), version, seq)
        }
        SyncPushResult(
            accepted = parseAccepted("accepted") + parseAccepted("applied"),
            conflicts = response.optionalArray("conflicts").map(::rowOf),
            serverTimeMillis = serverNow(),
        )
    }

    private fun requireSessionAccountId(): String {
        if (!isSessionValid()) {
            throw SyncRelayException(SyncFailure.Rejected("session_changed", "sessione invalidata"))
        }
        val active = (gateway.state.value as? AccountState.SignedIn)?.profile?.id
            ?: throw SyncRelayException(SyncFailure.Rejected("signed_out", "nessun account collegato"))
        if (sessionAccountId != null && active != sessionAccountId) {
            throw SyncRelayException(SyncFailure.Rejected("session_changed", "account cambiato"))
        }
        return active
    }

    private fun ensureSessionStillValid(expectedAccountId: String) {
        if (!isSessionValid()) {
            throw SyncRelayException(SyncFailure.Rejected("session_changed", "sessione invalidata"))
        }
        val active = (gateway.state.value as? AccountState.SignedIn)?.profile?.id
        if (active != expectedAccountId) {
            throw SyncRelayException(SyncFailure.Rejected("session_changed", "account cambiato"))
        }
    }

    private suspend fun fetchSyncToken(expectedAccountId: String): String {
        val result = gateway.token(audience = "sync", scopes = setOf("sync.data"))
        ensureSessionStillValid(expectedAccountId)
        return when (result) {
            is TokenResult.Ok -> result.token
            TokenResult.Offline -> throw SyncRelayException(SyncFailure.Offline)
            TokenResult.SignedOut -> throw SyncRelayException(SyncFailure.Rejected("signed_out", "nessun account collegato"))
            TokenResult.NotAllowed -> throw SyncRelayException(SyncFailure.Rejected("not_allowed", "sincronizzazione non consentita"))
            TokenResult.Disconnected -> throw SyncRelayException(SyncFailure.Rejected("disconnected", "app scollegata dall'account"))
            is TokenResult.Unavailable -> throw SyncRelayException(SyncFailure.Rejected("unavailable", result.reason))
        }
    }

    private suspend fun executeJson(request: Request): JsonObject = withContext(Dispatchers.IO) {
        http.newCall(request).execute().use { resp ->
            resp.header("date")?.let(::parseHttpDate)?.let { serverMillis ->
                lastServerOffsetMillis = serverMillis - System.currentTimeMillis()
            }
            val raw = resp.body?.string().orEmpty()
            val parsed = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
            if (resp.code in 200..299 && resp.code != 202) {
                return@withContext parsed ?: unreadable()
            }
            val code = (parsed?.get("error") as? JsonPrimitive)?.content
                ?: if (resp.code == 202) "waiting" else "unavailable"
            val reason = (parsed?.get("reason") as? JsonPrimitive)?.content
            val retryAfterSec = (parsed?.get("retryAfter") as? JsonPrimitive)?.longOrNull?.takeIf { it > 0L }
            val message = (parsed?.get("message") as? JsonPrimitive)?.content
            throw SyncRelayException(
                when {
                    resp.code == 429 -> SyncFailure.RetryLater((retryAfterSec ?: 60L) * 1000L)
                    // I due 507 non sono «senza rete»: detti offline, una stella che non parte
                    // resta in coda per sempre e nessuno sa che c'e' da fare spazio.
                    code == SyncFailure.QuotaExceeded -> SyncFailure.Rejected(code, message)
                    code == "storage_full" ->
                        SyncFailure.RetryLater((retryAfterSec ?: STORAGE_FULL_WAIT_SECONDS) * 1000L)
                    code == "unavailable" || resp.code >= 500 -> SyncFailure.Offline
                    else -> SyncFailure.Rejected(reason ?: code, message)
                },
            )
        }
    }

    private fun serverNow(): Long = System.currentTimeMillis() + lastServerOffsetMillis

    private fun safeCollection(space: SyncSpaceId): String {
        val value = space.value
        if ('|' in value || !COLLECTION_PATTERN.matches(value)) {
            throw SyncRelayException(SyncFailure.Rejected("invalid_collection", "raccolta non valida"))
        }
        return value
    }

    private fun rowOf(value: JsonElement): SyncRemoteRow {
        val row = value as? JsonObject ?: unreadable()
        val deleted = row.optionalBoolean("deleted") ?: unreadable()
        // Le raccolte Transit rappresentano ogni rimozione come `active = false` dentro la busta
        // cifrata: una tombstone in chiaro dal server aggirerebbe il controllo M12 di PampaRecordCipher.
        if (deleted) {
            throw SyncRelayException(SyncFailure.Rejected("unexpected_tombstone", "tombstone non cifrata rifiutata"))
        }
        val version = row.number("version")?.takeIf { it > 0 } ?: unreadable()
        val seq = row.number("seq") ?: unreadable()
        val keyVersion = row.number("keyVersion")?.takeIf { it in 1..Int.MAX_VALUE.toLong() } ?: unreadable()
        val id = row.recordId()
        val ciphertext = row["ciphertext"]
        val payload = when {
            row["blob"] != null && row["blob"] !is JsonNull ->
                throw SyncRelayException(SyncFailure.Rejected("blob", "riga grande non prevista"))
            ciphertext == null || ciphertext is JsonNull ->
                throw SyncRelayException(SyncFailure.Rejected("unexpected_tombstone", "riga senza ciphertext rifiutata"))
            ciphertext is JsonPrimitive && ciphertext.isString -> try {
                SyncSealedPayload(PampaBase64.decode(ciphertext.content), keyVersion.toInt())
            } catch (_: IllegalArgumentException) {
                unreadable()
            }
            else -> unreadable()
        }
        return SyncRemoteRow(id, version, deleted = false, payload = payload, seq = seq)
    }

    private fun JsonObject.array(key: String): JsonArray = this[key] as? JsonArray ?: unreadable()

    private fun JsonObject.optionalArray(key: String): JsonArray =
        when (val v = this[key]) {
            null, is JsonNull -> JsonArray(emptyList())
            is JsonArray -> v
            else -> unreadable()
        }

    private fun JsonObject.recordId(): String =
        (this["recordId"] as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.content
            ?: unreadable()

    private fun JsonObject.number(key: String): Long? {
        val value = this[key]
        if (value == null || value is JsonNull) return null
        return (value as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull?.takeIf { it >= 0 }
            ?: unreadable()
    }

    private fun JsonObject.optionalBoolean(key: String): Boolean? {
        val value = this[key] ?: return null
        return (value as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: unreadable()
    }

    private fun unreadable(): Nothing =
        throw SyncRelayException(SyncFailure.Rejected("unreadable_response", "risposta del relay illeggibile"))

    private inline fun <T> guard(block: () -> T): T = try {
        block()
    } catch (e: SyncRelayException) {
        throw e
    } catch (e: IOException) {
        throw SyncRelayException(SyncFailure.Offline, e)
    }

    private fun parseHttpDate(text: String): Long? =
        runCatching { SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).parse(text)?.time }.getOrNull()

    companion object {
        const val DEFAULT_BASE_URL = "https://account.pampa-apps.com"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val COLLECTION_PATTERN = Regex("[a-z0-9._-]{1,64}")

        /** Quanto si aspetta se e' pieno il server di tutti e non dice quanto: come l'engine. */
        private const val STORAGE_FULL_WAIT_SECONDS = 900L

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}
