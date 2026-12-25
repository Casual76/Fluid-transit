package dev.antigravity.fluidtransit.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.antigravity.fluidengine.account.AccountState
import dev.antigravity.fluidengine.account.BackupInfo
import dev.antigravity.fluidengine.account.PlacesAccess
import dev.antigravity.fluidengine.account.ui.PampaAccountAction
import dev.antigravity.fluidengine.account.ui.PampaAccountLabels
import dev.antigravity.fluidengine.account.ui.PampaAccountRow
import dev.antigravity.fluidengine.foundation.FluidLanguage
import dev.antigravity.fluidengine.foundation.SyncState
import dev.antigravity.fluidengine.foundation.SyncStatus
import dev.antigravity.fluidengine.ui.fluid.FluidAlert
import dev.antigravity.fluidengine.ui.fluid.FluidAlertAction
import dev.antigravity.fluidengine.ui.fluid.FluidIcon
import dev.antigravity.fluidengine.ui.fluid.FluidSectionHeader
import dev.antigravity.fluidengine.ui.fluid.icons.CloudUpload
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Home
import dev.antigravity.fluidengine.ui.fluid.icons.Sync
import dev.antigravity.fluidengine.ui.theme.FluidListDivider
import dev.antigravity.fluidengine.ui.theme.FluidListGroup
import dev.antigravity.fluidengine.ui.theme.FluidListRow
import dev.antigravity.fluidengine.ui.theme.FluidSyncAction
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Il posto della sezione nell'elenco, e quando non c'e'.
 *
 * Con l'account chiuso la riga dell'engine sparisce da sola, ma il titolo e la
 * richiesta dei luoghi sono nostri: restavano sopra il vuoto, a promettere una
 * cosa che non si puo' avere. Si toglie l'elemento intero, non il suo
 * contenuto: uno vuoto lascerebbe comunque lo spazio fra due sezioni.
 */
internal fun LazyListScope.accountSyncItem(
    showAccount: Boolean,
    content: @Composable () -> Unit,
) {
    if (showAccount) item(key = "account-sync-section") { content() }
}

/**
 * Sezione «Account e sincronizzazione» nelle Impostazioni (D-03, F10.4 / F10.8):
 * - riga [PampaAccountRow] nei quattro stati (`NoStore`, `StoreTooOld`, `SignedOut`, `SignedIn`)
 *   con avatar neutro quando nessuno e' entrato (F8.79) e parole italiane coerenti (D-06);
 * - stato e sincronizzazione cifrata E2E (fermate, linee, posti salvati, routine) con
 *   [FluidSyncAction], mostrata solo con account collegato;
 * - backup cifrato di produzione (`TransitBackupManager` / `PampaBackupSource`) con creazione
 *   e ripristino su conferma esplicita;
 * - richiesta trasparente dei luoghi condivisi (`Casa`, `Lavoro`, `Scuola`) solo quando
 *   [placesAccess] e' `NOT_ASKED`, o stato attivo quando `READ`/`READ_WRITE` (mai riproposta
 *   dopo un rifiuto, scelta B8).
 */
@Composable
internal fun AccountSyncSection(
    accountState: AccountState,
    syncStatus: SyncStatus?,
    placesAccess: PlacesAccess,
    sharedPlacesCount: Int,
    onAccountAction: (PampaAccountAction) -> Unit,
    onSyncNow: () -> Unit,
    onRequestPlaces: () -> Unit,
    onOpenStorePlaces: () -> Unit,
    modifier: Modifier = Modifier,
    latestBackup: BackupInfo? = null,
    backupListAvailable: Boolean = true,
    backupBusy: Boolean = false,
    onBackupNow: () -> Unit = {},
    onRestoreLatest: () -> Unit = {},
) {
    var showBackupDialog by remember { mutableStateOf(false) }
    var confirmRestore by remember { mutableStateOf(false) }

    if (showBackupDialog && accountState is AccountState.SignedIn) {
        val actions = buildList {
            add(
                FluidAlertAction(
                    label = "Crea backup ora",
                    emphasis = FluidAlertAction.Emphasis.Preferred,
                    onClick = {
                        showBackupDialog = false
                        onBackupNow()
                    },
                ),
            )
            if (latestBackup != null || !backupListAvailable) {
                add(
                    FluidAlertAction(
                        label = "Ripristina ultimo backup",
                        onClick = {
                            showBackupDialog = false
                            confirmRestore = true
                        },
                    ),
                )
            }
            add(
                FluidAlertAction(
                    label = "Chiudi",
                    onClick = { showBackupDialog = false },
                ),
            )
        }
        FluidAlert(
            onDismissRequest = { showBackupDialog = false },
            title = "Backup cifrato",
            icon = FluidIcons.CloudUpload,
            actions = actions,
        ) {
            Column {
                Text(
                    text = "Salva fermate, linee preferite, posti salvati, routine e modo viaggio " +
                        "cifrati end-to-end sul tuo Account Pampa (orari offline e ricerche recenti restano fuori).",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (latestBackup != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = formatBackupDetails(latestBackup),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (!backupListAvailable) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Impossibile verificare l'elenco dei backup sul server in questo momento.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    if (confirmRestore && (latestBackup != null || !backupListAvailable) && accountState is AccountState.SignedIn) {
        val restoreMessage = if (latestBackup != null) {
            "Sostituisce fermate, linee preferite, posti salvati, routine e modo viaggio " +
                "su questo telefono con il backup del ${formatBackupDate(latestBackup.createdAt)} " +
                "e riallinea la sincronizzazione."
        } else {
            "Sostituisce fermate, linee preferite, posti salvati, routine e modo viaggio " +
                "su questo telefono con l'ultimo backup disponibile sull'account e riallinea la sincronizzazione."
        }
        FluidAlert(
            onDismissRequest = { confirmRestore = false },
            title = "Ripristinare l'ultimo backup?",
            icon = FluidIcons.CloudUpload,
            actions = listOf(
                FluidAlertAction(
                    label = "Ripristina",
                    emphasis = FluidAlertAction.Emphasis.Preferred,
                    onClick = {
                        confirmRestore = false
                        onRestoreLatest()
                    },
                ),
                FluidAlertAction(
                    label = "Annulla",
                    onClick = { confirmRestore = false },
                ),
            ),
        ) {
            Text(
                text = restoreMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }

    Column(modifier = modifier) {
        FluidSectionHeader(title = "Account e sincronizzazione")
        Spacer(Modifier.height(8.dp))
        FluidListGroup(glass = true) {
            PampaAccountRow(
                state = accountState,
                onAction = onAccountAction,
                labels = PampaAccountLabels.of(FluidLanguage.Italian),
            )

            if (accountState is AccountState.SignedIn) {
                FluidListDivider()
                val effectiveSync = syncStatus ?: SyncStatus(state = SyncState.IDLE)
                FluidListRow(
                    title = "Sincronizzazione cifrata",
                    subtitle = syncSubtitle(effectiveSync),
                    leading = { FluidIcon(FluidIcons.Sync, contentDescription = null) },
                    badge = {
                        FluidSyncAction(
                            status = effectiveSync,
                            onRetry = onSyncNow,
                        )
                    },
                    disclosure = false,
                    onClick = onSyncNow,
                )

                FluidListDivider()
                FluidListRow(
                    title = "Backup cifrato",
                    subtitle = backupSubtitle(latestBackup, backupBusy, backupListAvailable),
                    leading = { FluidIcon(FluidIcons.CloudUpload, contentDescription = null) },
                    onClick = if (backupBusy) null else ({ showBackupDialog = true }),
                )
            }

            when (placesAccess) {
                PlacesAccess.NOT_ASKED -> {
                    FluidListDivider()
                    FluidListRow(
                        title = "Luoghi dell'Account Pampa",
                        subtitle = "Usa Casa, Lavoro e Scuola salvati in Pampa Store",
                        leading = { FluidIcon(FluidIcons.Home, contentDescription = null) },
                        onClick = onRequestPlaces,
                    )
                }
                PlacesAccess.READ, PlacesAccess.READ_WRITE -> {
                    FluidListDivider()
                    val detail = when (sharedPlacesCount) {
                        0 -> "Attivi · aggiungi Casa o Lavoro in Pampa Store"
                        1 -> "Attivi · 1 luogo condiviso da Pampa Store"
                        else -> "Attivi · $sharedPlacesCount luoghi condivisi da Pampa Store"
                    }
                    FluidListRow(
                        title = "Luoghi dell'Account Pampa",
                        subtitle = detail,
                        leading = { FluidIcon(FluidIcons.Home, contentDescription = null) },
                        onClick = onOpenStorePlaces,
                    )
                }
                PlacesAccess.DENIED, PlacesAccess.NEVER, PlacesAccess.NO_STORE -> Unit
            }
        }
    }
}

internal fun syncSubtitle(status: SyncStatus): String = when (status.state) {
    SyncState.SYNCING -> "Sincronizzazione in corso…"
    SyncState.OFFLINE -> status.message?.takeIf { it.isNotBlank() }
        ?: "Sei offline: le modifiche restano su questo telefono"
    SyncState.ERROR, SyncState.PARTIAL -> status.message?.takeIf { it.isNotBlank() }
        ?: "Sincronizzazione in attesa · tocca per riprovare"
    SyncState.IDLE -> if (status.pending > 0) {
        if (status.pending == 1) "1 modifica in attesa di invio" else "${status.pending} modifiche in attesa di invio"
    } else {
        "Fermate, linee, posti e routine cifrati end-to-end"
    }
}

private val BACKUP_DATE_FMT = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ITALY)

internal fun formatBackupDate(createdAtMillis: Long): String {
    if (createdAtMillis <= 0L) return "data sconosciuta"
    return runCatching {
        Instant.ofEpochMilli(createdAtMillis).atZone(ZoneId.systemDefault()).format(BACKUP_DATE_FMT)
    }.getOrDefault("data sconosciuta")
}

internal fun formatBackupDetails(info: BackupInfo): String {
    val kb = ((info.size + 1023L) / 1024L).coerceAtLeast(1L)
    return "Ultimo backup n. ${info.n} · ${formatBackupDate(info.createdAt)} · circa $kb KB"
}

internal fun backupSubtitle(
    latest: BackupInfo?,
    busy: Boolean,
    listAvailable: Boolean = true,
): String = when {
    busy -> "Operazione di backup in corso…"
    latest != null -> "Ultimo: ${formatBackupDate(latest.createdAt)} · crea o ripristina"
    !listAvailable -> "Elenco backup non disponibile · tocca per creare o riprovare"
    else -> "Nessun backup sul server · tocca per creare una copia cifrata"
}
