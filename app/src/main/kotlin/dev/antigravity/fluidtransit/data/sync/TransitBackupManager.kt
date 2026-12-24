package dev.antigravity.fluidtransit.data.sync

import dev.antigravity.fluidengine.account.AccountState
import dev.antigravity.fluidengine.account.AppKeyResult
import dev.antigravity.fluidengine.account.BackupInfo
import dev.antigravity.fluidengine.account.KeyPurpose
import dev.antigravity.fluidengine.account.TokenResult
import dev.antigravity.fluidengine.account.backup.BackupPackage
import dev.antigravity.fluidengine.account.backup.PampaBackupFormat
import dev.antigravity.fluidengine.account.crypto.PampaBase64
import dev.antigravity.fluidengine.account.crypto.PampaCryptoException
import dev.antigravity.fluidengine.sync.SyncFailure
import dev.antigravity.fluidengine.sync.SyncRelayException
import dev.antigravity.fluidtransit.data.account.TransitAccountGateway
import dev.antigravity.fluidtransit.data.store.Durable
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Gestore di produzione del backup cifrato dell'Account Pampa (D-03, `b/chiavi.md` § 7):
 * - crea e carica su `/v1/backups/{n}` il pacchetto [PampaBackupFormat] chiuso con
 *   `K_bak(package, epoca)` (`KeyPurpose.BACKUP`, ambito `sync.backup`), evitando di
 *   ricaricare se l'impronta `accountId|epoca|fingerprint` non e' cambiata;
 * - legge i backup disponibili (`availableBackups`) e permette il ripristino esplicito su
 *   conferma dell'utente coordinandolo dentro [TransitSyncCoordinator.restoreUnderLock],
 *   cosi' nessun giro di sincronizzazione concorrente puo' sovrascrivere i dati ripristinati.
 */
class TransitBackupManager(
    private val gateway: TransitAccountGateway,
    private val source: TransitBackupSource,
    private val syncCoordinator: TransitSyncCoordinator,
    private val appVersion: String,
    private val fingerprintFile: File,
    private val baseUrl: String = PampaAppSyncRelay.DEFAULT_BASE_URL,
    private val http: OkHttpClient = PampaAppSyncRelay.defaultHttpClient(),
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val afterRestore: suspend () -> Unit = {},
) {
    sealed interface BackupOutcome {
        data class Uploaded(val n: Long, val bytes: Int) : BackupOutcome
        data object Unchanged : BackupOutcome
        data object SignedOut : BackupOutcome
        data object NoE2e : BackupOutcome
        data object Locked : BackupOutcome
        data object Offline : BackupOutcome
        data class Failed(val reason: String) : BackupOutcome
    }

    sealed interface RestoreOutcome {
        data class Restored(val backup: BackupInfo) : RestoreOutcome
        data object NoneAvailable : RestoreOutcome
        data object SignedOut : RestoreOutcome
        data object NoE2e : RestoreOutcome
        data object Locked : RestoreOutcome
        data object Offline : RestoreOutcome
        data class Failed(val reason: String) : RestoreOutcome
    }

    // `null` = elenco non ancora letto o non disponibile per errore rete/server (distinto da `emptyList()`,
    // che certifica l'assenza reale di backup: regola "una lista vuota non e' mai una sola cosa" di CLAUDE.md).
    private val _available = MutableStateFlow<List<BackupInfo>?>(null)
    val available: StateFlow<List<BackupInfo>?> = _available.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    // Serializza lettura, scrittura e rimozione di `fingerprintFile` (solo I/O locale,
    // nessun lock esterno) cosi' un cambio account concorrente non puo' cancellare l'impronta di B.
    private val fingerprintLock = Any()

    suspend fun refreshAvailable(): List<BackupInfo>? = withContext(Dispatchers.IO) {
        val accountId = currentSignedInId()
        if (accountId == null) {
            _available.value = null
            return@withContext null
        }
        val fromStore = runCatching { gateway.availableBackups() }.getOrDefault(emptyList())
        if (currentSignedInId() != accountId) {
            return@withContext null
        }
        val list = if (fromStore.isNotEmpty()) {
            fromStore.sortedByDescending { it.n }
        } else {
            fetchListFromServer(accountId)?.sortedByDescending { it.n }
        }
        if (currentSignedInId() != accountId) {
            return@withContext null
        }
        _available.value = list
        list
    }

    suspend fun backupNow(): BackupOutcome = withContext(Dispatchers.IO) {
        val accountId = (gateway.state.value as? AccountState.SignedIn)?.profile?.id
            ?: return@withContext BackupOutcome.SignedOut
        _busy.value = true
        try {
            val keys = when (val k = gateway.appKey(KeyPurpose.BACKUP)) {
                is AppKeyResult.Ok -> k
                AppKeyResult.NoE2e -> return@withContext BackupOutcome.NoE2e
                AppKeyResult.Locked, AppKeyResult.NeedsDoor -> return@withContext BackupOutcome.Locked
                AppKeyResult.SignedOut, AppKeyResult.NoStore -> return@withContext BackupOutcome.SignedOut
                AppKeyResult.NotAllowed -> return@withContext BackupOutcome.Failed("non_consentito")
            }
            val files = syncCoordinator.collectBackupFiles(accountId, source)
            if (files == null) {
                return@withContext if (currentSignedInId() != accountId) BackupOutcome.SignedOut
                else BackupOutcome.Failed("archivi_non_disponibili")
            }
            val pkg = BackupPackage(
                app = gateway.packageName,
                appVersion = appVersion,
                schema = source.schema,
                createdAt = nowMillis(),
                files = files,
            )
            val fp = "$accountId|${keys.current}|" + PampaBase64.encode(PampaBackupFormat.fingerprint(pkg))
            if (matchesSavedFingerprint(fp)) {
                return@withContext BackupOutcome.Unchanged
            }
            val token = when (val t = gateway.token("sync", setOf("sync.backup"))) {
                is TokenResult.Ok -> t.token
                TokenResult.Offline -> return@withContext BackupOutcome.Offline
                TokenResult.SignedOut -> return@withContext BackupOutcome.SignedOut
                else -> return@withContext BackupOutcome.Failed("token_non_disponibile")
            }
            if ((gateway.state.value as? AccountState.SignedIn)?.profile?.id != accountId) {
                return@withContext BackupOutcome.SignedOut
            }
            val existing = try {
                listServerBackupsOrThrow(token)
            } catch (_: IOException) {
                return@withContext BackupOutcome.Offline
            } catch (e: BackupListException) {
                return@withContext BackupOutcome.Failed(e.code)
            } catch (e: BackupHttpException) {
                return@withContext if (e.code >= 500) BackupOutcome.Offline else BackupOutcome.Failed("http_${e.code}")
            }
            if (currentSignedInId() != accountId) {
                return@withContext BackupOutcome.SignedOut
            }
            val nextN = (existing.maxOfOrNull { it.n } ?: 0L) + 1L
            val blob = PampaBackupFormat.seal(
                p = pkg,
                key = keys.currentKey,
                epoch = keys.current,
                accountId = accountId,
                n = nextN,
            )
            if (currentSignedInId() != accountId) {
                return@withContext BackupOutcome.SignedOut
            }
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/v1/backups/$nextN")
                .put(blob.toRequestBody(OCTET_STREAM))
                .header("accept", "application/json")
                .header("authorization", "Bearer $token")
                .header("pampa-backup-epoch", keys.current.toString())
                .build()
            http.newCall(req).execute().use { resp ->
                if (resp.code !in 200..299) {
                    val body = runCatching { Json.parseToJsonElement(resp.body?.string().orEmpty()) as? JsonObject }
                    val error = (body.getOrNull()?.get("error") as? JsonPrimitive)?.content
                    return@withContext when {
                        error == SyncFailure.QuotaExceeded -> BackupOutcome.Failed("spazio_pieno")
                        // Pieno e' il server di tutti: la rete c'e', e fra un po' ci riprova.
                        error == "storage_full" -> BackupOutcome.Failed(error)
                        resp.code >= 500 -> BackupOutcome.Offline
                        else -> BackupOutcome.Failed("http_${resp.code}")
                    }
                }
            }
            if (!writeFingerprintIfSameAccount(accountId, fp)) {
                return@withContext BackupOutcome.SignedOut
            }
            val createdInfo = BackupInfo(n = nextN, createdAt = pkg.createdAt, size = blob.size.toLong(), epoch = keys.current)
            if (currentSignedInId() != accountId) {
                return@withContext BackupOutcome.SignedOut
            }
            _available.value = (listOf(createdInfo) + existing.filter { it.n != nextN }).sortedByDescending { it.n }
            BackupOutcome.Uploaded(nextN, blob.size)
        } catch (_: IOException) {
            BackupOutcome.Offline
        } catch (_: Exception) {
            BackupOutcome.Failed("errore_backup")
        } finally {
            _busy.value = false
        }
    }

    suspend fun restoreLatest(): RestoreOutcome = withContext(Dispatchers.IO) {
        val accountId = currentSignedInId()
            ?: return@withContext RestoreOutcome.SignedOut
        val fromStore = runCatching { gateway.availableBackups() }.getOrDefault(emptyList())
        if (currentSignedInId() != accountId) {
            return@withContext RestoreOutcome.SignedOut
        }
        val list = if (fromStore.isNotEmpty()) {
            fromStore.sortedByDescending { it.n }
        } else {
            val token = when (val t = gateway.token("sync", setOf("sync.backup"))) {
                is TokenResult.Ok -> t.token
                TokenResult.Offline -> return@withContext RestoreOutcome.Offline
                TokenResult.SignedOut -> return@withContext RestoreOutcome.SignedOut
                else -> return@withContext RestoreOutcome.Failed("token_non_disponibile")
            }
            if (currentSignedInId() != accountId) {
                return@withContext RestoreOutcome.SignedOut
            }
            try {
                listServerBackupsOrThrow(token).sortedByDescending { it.n }
            } catch (_: IOException) {
                return@withContext RestoreOutcome.Offline
            } catch (e: BackupListException) {
                return@withContext RestoreOutcome.Failed(e.code)
            } catch (e: BackupHttpException) {
                return@withContext if (e.code >= 500) RestoreOutcome.Offline else RestoreOutcome.Failed("http_${e.code}")
            }
        }
        if (currentSignedInId() != accountId) {
            return@withContext RestoreOutcome.SignedOut
        }
        _available.value = list
        val latest = list.firstOrNull() ?: return@withContext RestoreOutcome.NoneAvailable
        restoreBackup(latest, expectedAccountId = accountId)
    }

    suspend fun restoreBackup(
        info: BackupInfo,
        expectedAccountId: String? = null,
    ): RestoreOutcome = withContext(Dispatchers.IO) {
        val currentId = currentSignedInId()
            ?: return@withContext RestoreOutcome.SignedOut
        if (expectedAccountId != null && currentId != expectedAccountId) {
            return@withContext RestoreOutcome.SignedOut
        }
        val accountId = expectedAccountId ?: currentId
        _busy.value = true
        try {
            val keys = when (val k = gateway.appKey(KeyPurpose.BACKUP)) {
                is AppKeyResult.Ok -> k
                AppKeyResult.NoE2e -> return@withContext RestoreOutcome.NoE2e
                AppKeyResult.Locked, AppKeyResult.NeedsDoor -> return@withContext RestoreOutcome.Locked
                AppKeyResult.SignedOut, AppKeyResult.NoStore -> return@withContext RestoreOutcome.SignedOut
                AppKeyResult.NotAllowed -> return@withContext RestoreOutcome.Failed("non_consentito")
            }
            if (currentSignedInId() != accountId) {
                return@withContext RestoreOutcome.SignedOut
            }
            val token = when (val t = gateway.token("sync", setOf("sync.backup"))) {
                is TokenResult.Ok -> t.token
                TokenResult.Offline -> return@withContext RestoreOutcome.Offline
                TokenResult.SignedOut -> return@withContext RestoreOutcome.SignedOut
                else -> return@withContext RestoreOutcome.Failed("token_non_disponibile")
            }
            if (currentSignedInId() != accountId) {
                return@withContext RestoreOutcome.SignedOut
            }
            val req = Request.Builder()
                .url("${baseUrl.trimEnd('/')}/v1/backups/${info.n}")
                .get()
                .header("authorization", "Bearer $token")
                .build()
            val blob = http.newCall(req).execute().use { resp ->
                if (resp.code !in 200..299) {
                    return@withContext if (resp.code >= 500) RestoreOutcome.Offline else RestoreOutcome.Failed("http_${resp.code}")
                }
                resp.body?.bytes() ?: return@withContext RestoreOutcome.Failed("backup_vuoto")
            }
            if (currentSignedInId() != accountId) {
                return@withContext RestoreOutcome.SignedOut
            }
            val opened = try {
                PampaBackupFormat.open(
                    blob = blob,
                    keyFor = keys.keys::get,
                    accountId = accountId,
                    app = gateway.packageName,
                    n = info.n,
                )
            } catch (_: PampaCryptoException) {
                return@withContext RestoreOutcome.Failed("backup_illeggibile")
            }
            // Il coordinatore aggiorna le raccolte prima di applicare il backup e
            // accoda le rimozioni anche per gli elementi arrivati dal relay.
            val applied = syncCoordinator.restoreUnderLock(
                expectedAccountId = accountId,
                applyBackup = { source.restoreStores(opened) },
                afterRestore = {
                    source.restorePreferences(opened)
                    afterRestore()
                },
            )
            if (!applied) return@withContext RestoreOutcome.SignedOut
            val fp = "$accountId|${keys.current}|" + PampaBase64.encode(PampaBackupFormat.fingerprint(opened))
            if (!writeFingerprintIfSameAccount(accountId, fp)) {
                return@withContext RestoreOutcome.SignedOut
            }
            RestoreOutcome.Restored(info)
        } catch (e: SyncRelayException) {
            if (e.failure == SyncFailure.Offline) RestoreOutcome.Offline
            else RestoreOutcome.Failed("errore_sincronizzazione")
        } catch (_: LocalStoreWriteException) {
            RestoreOutcome.Failed("archivio_non_salvato")
        } catch (_: IOException) {
            RestoreOutcome.Offline
        } catch (_: Exception) {
            RestoreOutcome.Failed("errore_ripristino")
        } finally {
            _busy.value = false
        }
    }

    fun clearOnWipe() {
        _available.value = null
        synchronized(fingerprintLock) {
            runCatching { fingerprintFile.delete() }
        }
    }

    private fun currentSignedInId(): String? =
        (gateway.state.value as? AccountState.SignedIn)?.profile?.id

    private fun matchesSavedFingerprint(fp: String): Boolean = synchronized(fingerprintLock) {
        fingerprintFile.isFile && runCatching { fingerprintFile.readText() }.getOrNull() == fp
    }

    private fun writeFingerprintIfSameAccount(accountId: String, fp: String): Boolean = synchronized(fingerprintLock) {
        if (currentSignedInId() != accountId) return false
        runCatching { Durable.write(fingerprintFile, fp) }
        if (currentSignedInId() != accountId) {
            if (runCatching { fingerprintFile.readText() }.getOrNull() == fp) {
                runCatching { fingerprintFile.delete() }
            }
            return false
        }
        true
    }

    private suspend fun fetchListFromServer(expectedAccountId: String): List<BackupInfo>? {
        val token = (gateway.token("sync", setOf("sync.backup")) as? TokenResult.Ok)?.token ?: return null
        if (currentSignedInId() != expectedAccountId) return null
        return runCatching { listServerBackupsOrThrow(token) }.getOrNull()
    }

    private class BackupHttpException(val code: Int) : RuntimeException("HTTP $code")
    private class BackupListException(val code: String) : RuntimeException(code)

    private fun listServerBackupsOrThrow(token: String): List<BackupInfo> {
        val req = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/v1/backups")
            .get()
            .header("accept", "application/json")
            .header("authorization", "Bearer $token")
            .build()
        return http.newCall(req).execute().use { resp ->
            if (resp.code !in 200..299) {
                throw BackupHttpException(resp.code)
            }
            val raw = resp.body?.string().orEmpty()
            val obj = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
                ?: throw BackupListException("elenco_illeggibile")
            val array = obj["backups"] as? JsonArray
                ?: throw BackupListException("elenco_illeggibile")
            val result = mutableListOf<BackupInfo>()
            var malformed = 0
            for (elem in array) {
                val item = elem as? JsonObject
                if (item == null) {
                    malformed++
                    continue
                }
                val pkgElem = item["package"]
                val pkg = if (pkgElem == null || pkgElem is JsonNull) {
                    null
                } else {
                    val prim = pkgElem as? JsonPrimitive
                    if (prim == null || !prim.isString) {
                        malformed++
                        continue
                    }
                    prim.content
                }
                if (pkg != null && pkg != gateway.packageName) continue
                val n = (item["n"] as? JsonPrimitive)?.longOrNull
                if (n == null || n <= 0L) {
                    malformed++
                    continue
                }
                result.add(
                    BackupInfo(
                        n = n,
                        createdAt = (item["createdAt"] as? JsonPrimitive)?.longOrNull ?: 0L,
                        size = (item["size"] as? JsonPrimitive)?.longOrNull ?: 0L,
                        epoch = (item["epoch"] as? JsonPrimitive)?.intOrNull ?: 0,
                    ),
                )
            }
            if (malformed > 0) {
                throw BackupListException("elenco_illeggibile")
            }
            result
        }
    }

    companion object {
        private val OCTET_STREAM = "application/octet-stream".toMediaType()
    }
}
