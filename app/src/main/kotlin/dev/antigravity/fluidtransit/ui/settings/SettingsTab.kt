package dev.antigravity.fluidtransit.ui.settings

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.antigravity.fluidengine.account.AccountSections
import dev.antigravity.fluidengine.account.ui.openPampaAccountAction
import dev.antigravity.fluidengine.diagnostics.FluidDiagnosticsLabels
import dev.antigravity.fluidengine.diagnostics.FluidDiagnosticsLicenses
import dev.antigravity.fluidengine.diagnostics.FluidDiagnosticsSettingsGroup
import dev.antigravity.fluidengine.feedback.FluidFeedbackLabels
import dev.antigravity.fluidengine.feedback.FluidFeedbackRow
import dev.antigravity.fluidengine.foundation.EngineBuild
import dev.antigravity.fluidengine.foundation.EngineSettings
import dev.antigravity.fluidengine.foundation.FluidLanguage
import dev.antigravity.fluidengine.map.FluidMapLicenses
import dev.antigravity.fluidengine.ui.fluid.FluidAmbient
import dev.antigravity.fluidengine.ui.fluid.FluidAppearanceStrings
import dev.antigravity.fluidengine.ui.fluid.FluidColumnSection
import dev.antigravity.fluidengine.ui.fluid.FluidColumnsDefaults
import dev.antigravity.fluidengine.ui.fluid.FluidEngineLicenses
import dev.antigravity.fluidengine.ui.fluid.FluidGlassPreference
import dev.antigravity.fluidengine.ui.fluid.FluidHeroTone
import dev.antigravity.fluidengine.ui.fluid.FluidIcon
import dev.antigravity.fluidengine.ui.fluid.FluidNotification
import dev.antigravity.fluidengine.ui.fluid.FluidScreen
import dev.antigravity.fluidengine.ui.fluid.FluidSectionHeader
import dev.antigravity.fluidengine.ui.fluid.FluidSelect
import dev.antigravity.fluidengine.ui.fluid.FluidSelectOption
import dev.antigravity.fluidengine.ui.fluid.FluidUpdateChannelStyle
import dev.antigravity.fluidengine.ui.fluid.FluidUpdateStrings
import dev.antigravity.fluidengine.ui.fluid.LocalFluidNotificationHostState
import dev.antigravity.fluidengine.ui.fluid.fluidAppearanceSection
import dev.antigravity.fluidengine.ui.fluid.fluidColumns
import dev.antigravity.fluidengine.ui.fluid.fluidLicensesSection
import dev.antigravity.fluidengine.ui.fluid.fluidUpdateSection
import dev.antigravity.fluidengine.ui.fluid.icons.FluidIcons
import dev.antigravity.fluidengine.ui.fluid.icons.Info
import dev.antigravity.fluidengine.ui.fluid.icons.MyLocation
import dev.antigravity.fluidengine.ui.fluid.icons.Notifications
import dev.antigravity.fluidengine.ui.fluid.icons.Widgets
import dev.antigravity.fluidengine.ui.fluid.rememberFluidScreenMetrics
import dev.antigravity.fluidengine.ui.theme.FluidListDivider
import dev.antigravity.fluidengine.ui.theme.FluidListGroup
import dev.antigravity.fluidengine.ui.theme.FluidListRow
import dev.antigravity.fluidtransit.BuildConfig
import dev.antigravity.fluidtransit.FluidTransitApp
import dev.antigravity.fluidtransit.data.nav.TravelMode
import dev.antigravity.fluidtransit.data.sync.TransitBackupManager
import dev.antigravity.fluidtransit.ui.theme.TransitBrand
import kotlinx.coroutines.launch

/**
 * Impostazioni: l'aspetto, il modo viaggio, Aria (tramite PampAI), gli
 * aggiornamenti, e in fondo — visibile, non dietro un gesto: deciso cosi' — lo
 * stato dei dati e le licenze.
 *
 * Quasi tutte le sezioni sono dell'engine (`fluidAppearanceSection`,
 * `fluidUpdateSection`, `fluidLicensesSection`: la stessa pagina di ogni app
 * Pampa, quindi con gli stessi bug corretti una volta sola). Qui restano il
 * modo viaggio, che e' di questa app, lo stato di Aria via PampAI (D-01) e i
 * collegamenti.
 *
 * Lo stato dei dati era un `if` qui dentro, e quindi esisteva solo per chi
 * passava da questa schermata: non aveva un nome, non lo poteva aprire un
 * deep link, e non ci si poteva mandare la capsula "Bus live non
 * disponibili", che di quello parla. Adesso e' una destinazione della shell
 * e questa riga si limita a chiederla.
 */
@Composable
fun SettingsTab(
    app: FluidTransitApp,
    onOpenDataStatus: () -> Unit = {},
    onOpenNotifications: () -> Unit = {},
    onOpenWidgets: () -> Unit = {},
    onOpenDiagnosticsData: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val notifications = LocalFluidNotificationHostState.current
    val settings by app.settingsStore.settings
        .collectAsStateWithLifecycle(initialValue = EngineSettings())
    val appearanceOrigin by app.settingsStore.appearanceOrigin
        .collectAsStateWithLifecycle(initialValue = null)
    val accountState by app.accountGateway.state.collectAsStateWithLifecycle()
    val showAccount by app.accountGateway.accountVisible.collectAsStateWithLifecycle()
    val syncStatus by app.syncCoordinator.syncStatus.collectAsStateWithLifecycle()
    val availableBackups by app.backupManager.available.collectAsStateWithLifecycle()
    val backupBusy by app.backupManager.busy.collectAsStateWithLifecycle()
    val placesAccess by app.sharedPlaces.access.collectAsStateWithLifecycle()
    val sharedPlaces by app.sharedPlaces.places.collectAsStateWithLifecycle()
    val ariaStatus by app.ariaController.status.collectAsStateWithLifecycle()
    val update = rememberUpdateSection(app)
    val ambient = remember { FluidAmbient(tone = FluidHeroTone.Primary) }
    val metrics = rememberFluidScreenMetrics()
    val columns = metrics.columns(minColumn = 260.dp, maxColumns = 2)

    val placesConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) {
        app.sharedPlaces.refreshAccessAsync()
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        app.ariaController.refreshStatus()
        app.sharedPlaces.refreshAccessAsync()
        scope.launch {
            runCatching { app.accountGateway.refresh() }
            runCatching { app.backupManager.refreshAvailable() }
        }
    }

    FluidScreen(
        title = "Impostazioni",
        ambient = ambient,
        metrics = metrics,
        contentMaxWidth = FluidColumnsDefaults.WideContentMaxWidth,
        // Dichiarazione barra in alto cosi' la pillola del viaggio in corso
        // (`FluidActivityHost`) compare anche quando ci si sposta su Impostazioni.
        toolbar = {},
    ) {
        accountSyncItem(showAccount) {
            AccountSyncSection(
                accountState = accountState,
                syncStatus = syncStatus,
                placesAccess = placesAccess,
                sharedPlacesCount = sharedPlaces.size,
                onAccountAction = { action ->
                    openPampaAccountAction(
                        context = context,
                        action = action,
                        storeIntent = { section -> app.accountGateway.storeIntent(section) },
                    )
                },
                onSyncNow = { app.syncNow() },
                onRequestPlaces = {
                    val intent = app.sharedPlaces.requestIntent(write = false)
                    if (intent != null) {
                        runCatching { placesConsentLauncher.launch(intent) }
                    }
                },
                onOpenStorePlaces = {
                    val intent = app.accountGateway.storeIntent(AccountSections.PLACES)
                    if (intent != null) {
                        runCatching { context.startActivity(intent) }
                    }
                },
                latestBackup = availableBackups?.firstOrNull(),
                backupListAvailable = availableBackups != null,
                backupBusy = backupBusy,
                onBackupNow = {
                    scope.launch {
                        val msg = when (val outcome = app.backupManager.backupNow()) {
                            is TransitBackupManager.BackupOutcome.Uploaded ->
                                "Backup cifrato n. ${outcome.n} salvato"
                            TransitBackupManager.BackupOutcome.Unchanged ->
                                "Backup già aggiornato: nessuna modifica dall'ultimo salvataggio"
                            TransitBackupManager.BackupOutcome.Offline ->
                                "Sei offline: riprova quando torna la rete"
                            TransitBackupManager.BackupOutcome.Locked ->
                                "Sblocca l'account in Pampa Store per creare il backup"
                            TransitBackupManager.BackupOutcome.NoE2e ->
                                "Attiva la cifratura dell'Account Pampa in Pampa Store"
                            TransitBackupManager.BackupOutcome.SignedOut ->
                                "Collega prima l'Account Pampa"
                            is TransitBackupManager.BackupOutcome.Failed ->
                                if (outcome.reason == "spazio_pieno") {
                                    "Lo spazio dell'account per quest'app è pieno"
                                } else {
                                    "Backup non riuscito: riprova tra poco"
                                }
                        }
                        notifications?.show(
                            FluidNotification(
                                id = "backup-save",
                                title = "Backup cifrato",
                                message = msg,
                                replaceGroup = "backup-status",
                            ),
                        )
                    }
                },
                onRestoreLatest = {
                    scope.launch {
                        val msg = when (val outcome = app.backupManager.restoreLatest()) {
                            is TransitBackupManager.RestoreOutcome.Restored ->
                                "Ripristinato il backup del ${formatBackupDate(outcome.backup.createdAt)}"
                            TransitBackupManager.RestoreOutcome.NoneAvailable ->
                                "Nessun backup trovato sull'account"
                            TransitBackupManager.RestoreOutcome.Offline ->
                                "Sei offline: riprova quando torna la rete"
                            TransitBackupManager.RestoreOutcome.Locked ->
                                "Sblocca l'account in Pampa Store per aprire il backup"
                            TransitBackupManager.RestoreOutcome.NoE2e ->
                                "Cifratura dell'account non attiva"
                            TransitBackupManager.RestoreOutcome.SignedOut ->
                                "Collega prima l'Account Pampa"
                            is TransitBackupManager.RestoreOutcome.Failed ->
                                when (outcome.reason) {
                                    "backup_illeggibile" -> "Ripristino non riuscito: il backup non è leggibile"
                                    "archivio_non_salvato" ->
                                        "Ripristino non riuscito: libera un po' di spazio sul telefono e riprova"
                                    else -> "Ripristino non riuscito: riprova tra poco"
                                }
                        }
                        notifications?.show(
                            FluidNotification(
                                id = "backup-save",
                                title = "Backup cifrato",
                                message = msg,
                                replaceGroup = "backup-status",
                            ),
                        )
                    }
                },
            )
        }

        // Tema, nero assoluto, accento e aptica. L'accento e' quello di sempre: l'ametista
        // dell'app oppure i colori del telefono (dove ci sono), senza i quattro preset
        // dell'engine, che qui non c'erano. Le stringhe sono fissate in italiano (D-06)
        // perche' la sezione e' su LazyListScope e altrimenti leggerebbe le risorse di sistema.
        // Con Pampa Store (F8.78) il cursore del vetro e ogni scelta fatta qui diventano
        // un'eccezione locale solo per Fluid Transit, con «Torna a seguire Pampa Store».
        fluidAppearanceSection(
            settings = settings,
            onSettingsChange = { next -> scope.launch { app.settingsStore.updateFromApp(settings, next) } },
            brand = TransitBrand,
            presets = emptyList(),
            glassPreference = settings.glassPreference ?: FluidGlassPreference.Default,
            onGlassPreferenceChange = { v ->
                scope.launch { app.settingsStore.updateFromApp(settings, settings.copy(glassPreference = v)) }
            },
            strings = FluidAppearanceStrings.of(FluidLanguage.Italian),
            glass = true,
            dynamicAccent = Build.VERSION.SDK_INT >= 31,
            shared = appearanceOrigin,
            onFollowShared = { scope.launch { app.settingsStore.followShared() } },
        )

        fluidColumns(
            key = "settings-transit-columns",
            columns = columns,
            sections = listOf(
                FluidColumnSection(key = "travel") {
                    Column {
                        FluidSectionHeader(title = "A bordo")
                        Spacer(Modifier.height(8.dp))
                        var mode by remember { mutableStateOf(app.travelMode.mode) }
                        val travelModeOptions = remember {
                            listOf(
                                FluidSelectOption(
                                    value = TravelMode.PRECISO,
                                    label = TravelMode.PRECISO.label,
                                    supportingText = "GPS continuo e aggiornamenti fitti: il massimo, la batteria se ne accorge",
                                    icon = FluidIcons.MyLocation,
                                ),
                                FluidSelectOption(
                                    value = TravelMode.BILANCIATO,
                                    label = TravelMode.BILANCIATO.label,
                                    supportingText = "Preciso quando serve, gentile con la batteria",
                                    icon = FluidIcons.MyLocation,
                                ),
                                FluidSelectOption(
                                    value = TravelMode.RISPARMIO,
                                    label = TravelMode.RISPARMIO.label,
                                    supportingText = "Aggiornamenti radi: quasi zero batteria",
                                    icon = FluidIcons.MyLocation,
                                ),
                            )
                        }
                        FluidSelect(
                            options = travelModeOptions,
                            selected = mode,
                            onSelect = {
                                mode = it
                                app.travelMode.mode = it
                            },
                            label = "Modo viaggio",
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = when (mode) {
                                TravelMode.PRECISO ->
                                    "GPS continuo e aggiornamenti fitti: il massimo, la batteria se ne accorge"
                                TravelMode.BILANCIATO ->
                                    "Preciso quando serve, gentile con la batteria"
                                TravelMode.RISPARMIO ->
                                    "Aggiornamenti radi: quasi zero batteria"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                },
                FluidColumnSection(key = "data") {
                    Column {
                        FluidSectionHeader(title = "Notifiche, widget e dati")
                        Spacer(Modifier.height(8.dp))
                        FluidListGroup(glass = true) {
                            FluidListRow(
                                title = "Notifiche e avvisi",
                                subtitle = "Routine, avvisi del viaggio, Live Update e controlli di sistema",
                                leading = { FluidIcon(FluidIcons.Notifications, contentDescription = null) },
                                onClick = onOpenNotifications,
                            )
                            FluidListDivider()
                            FluidListRow(
                                title = "Widget sulla Home",
                                subtitle = "Partenze di una fermata e routine di oggi",
                                leading = { FluidIcon(FluidIcons.Widgets, contentDescription = null) },
                                onClick = onOpenWidgets,
                            )
                            FluidListDivider()
                            FluidListRow(
                                title = "Stato dei dati",
                                subtitle = "Quanto sono freschi gli orari, e come sta andando",
                                leading = { FluidIcon(FluidIcons.Info, contentDescription = null) },
                                onClick = onOpenDataStatus,
                            )
                        }
                    }
                },
            ),
        )

        item(key = "aria-section") {
            AriaSettingsSection(
                status = ariaStatus,
                onRunAction = { action, onMissingStore ->
                    app.ariaController.runEntryAction(
                        action = action,
                        onStartActivity = { intent -> runCatching { context.startActivity(intent) }.isSuccess },
                        onMissingStore = onMissingStore,
                    )
                },
                onOpenPampai = {
                    app.ariaController.openPampai { intent ->
                        runCatching { context.startActivity(intent) }.isSuccess
                    }
                },
            )
        }

        item(key = "feedback-diagnostics-section") {
            Column {
                FluidSectionHeader(title = "Segnalazioni e diagnostica")
                Spacer(Modifier.height(8.dp))
                FluidListGroup(glass = true) {
                    FluidFeedbackRow(
                        labels = FluidFeedbackLabels.of(FluidLanguage.Italian),
                    )
                }
                app.diagnostics?.let { diag ->
                    Spacer(Modifier.height(14.dp))
                    FluidDiagnosticsSettingsGroup(
                        diagnostics = diag,
                        onOpenData = onOpenDiagnosticsData,
                        labels = FluidDiagnosticsLabels.of(FluidLanguage.Italian),
                    )
                }
            }
        }

        fluidUpdateSection(
            state = update.state,
            onCheck = update.onCheck,
            onInstall = update.onInstall,
            currentVersion = BuildConfig.VERSION_NAME,
            lastCheckedAtMillis = update.lastCheckedAtMillis,
            channel = update.channel,
            onChannelChange = update.onChannelChange,
            channelStyle = FluidUpdateChannelStyle.BetaToggle,
            strings = FluidUpdateStrings.of(FluidLanguage.Italian),
            glass = true,
        )

        // Le licenze: quelle dell'engine (fra cui LibrePods, GPL-3.0, che fa di Fluid Transit
        // un'opera GPL-3.0 con i sorgenti a disposizione), quelle della mappa (:engine-map:
        // MapLibre, OpenStreetMap, OpenFreeMap, OpenMapTiles), quelle della diagnostica
        // (:engine-diagnostics: AndroidX Metrics) e quelle proprie dell'app.
        fluidLicensesSection(
            footnote = "Fluid Transit è software libero (GPL-3.0): chi riceve l'APK ha diritto ai " +
                "sorgenti, che sono su github.com/Casual76/Fluid-transit. Il Fluid Engine " +
                "${EngineBuild.VERSION} include opere di terze parti, fra cui codice GPL-3.0 " +
                "(LibrePods); le licenze complete sono nel repository dell'engine, in LICENSES/. " +
                "Orari e posizioni dei mezzi: Regione Toscana e Autolinee Toscane (CC-BY).",
            licences = TransitLicenses + FluidMapLicenses + FluidDiagnosticsLicenses + FluidEngineLicenses,
            glass = true,
        )
    }
}
