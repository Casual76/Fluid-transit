# Piano di migrazione e rinnovamento — Fluid Transit su Fluid Engine 4.0 (R35)

**Stato:** Approvato da Alessio (2026-12-07) — in esecuzione dalla Fase 0  
**Ramo di lavoro:** `t3/fluid-engine-r35-migration` (da `main` `7784e99`)  
**Versione attuale app:** `1.4.2` (`versionCode = 11`, Engine `3.0.5`)  
**Target Fluid Engine:** `4.0.0-dev` R35 — commit `5616b73c29e1872aaee6a30436ce9ab4d1bf52db` (`origin/t3/liquid-glass-engine`)

---

## 1. Sintesi dell'audit

### 1.1 Architettura e dimensioni del repository

| Modulo | LOC main | LOC test | File test | Stato e vincoli |
|---|---:|---:|---:|---|
| `:app` | 29.366 | 7.909 | 62 | Compose + MapLibre `11.11.0` + Glance + Foreground Service; solo test JVM (`isReturnDefaultValues = true`), **0 test UI / Robolectric** |
| `:core-routing` | ~9.500 | ~5.700 | 43 | **Kotlin/JVM puro, zero Android**: `.ftb` mmap, RAPTOR, `LiveTimes`, vocabolario unico (`DepartureText`, `Times`, `Words`, `AlertText`, `TripProgress`). Intatto e solidissimo |
| `:core-ai` | ~2.900 | ~1.100 | 6 | 27 strumenti di trasporto, prompt, sessione sopra `engine-ai` (BYOK interno) |
| `:bundler` (`tools/bundler`) | ~3.900 | ~300 | 3 | Pipeline GTFS → `.ftb` + PMTiles + Valhalla + luoghi (gira di notte in CI **senza submodule `engine/`**) |
| `worker/` | JS | JS | 5 | Proxy Cloudflare GTFS-RT → record binari R2; contratto hash FNV-1a 64-bit bloccato da `HashCompatTest` e `snapshot.test.js` |

**Invarianti critici da preservare in ogni fase** (da `CLAUDE.md` e `APERTO.md`):
1. `:core-routing` resta Kotlin/JVM puro; la guardia `if (file("engine/engine-ui").exists())` in `settings.gradle.kts` resta intatta per il job notturno.
2. Contratto FNV-1a 64-bit, `LiveTimes`/`DepartureBoards`/`UiClock` come sorgente unica di orari e battito, vocabolario unico in `:core-routing`, colori semaforici di puntualità (verde/ambra/rosso) + pallino pulsante per la provenienza.
3. Firma di release (`keystore.properties`) e Crashlytics (`app/google-services.json`) restano **condizionali** e mai tracciati (`SECRET_HITS=0` prima di ogni commit/push). Licenza **GPL-3.0** con `fluidLicensesSection()`.
4. Nessun version catalog (`libs.versions.toml`): versioni allineate a mano a `engine/versions.gradle` (AGP `8.13.2`, Kotlin `2.2.20`, `compileSdk = 36`, `minSdk = 29`, Java 17 — già allineati!).

### 1.2 Esito verifica compatibilità verso Fluid Engine 4.0 R35

- **API esistenti**: delle **158** importazioni da `dev.antigravity.fluidengine.*` in `:app` e `:core-ai`, **nessuna è stata rimossa** nella 4.0 R35 (solo 2 simboli deprecati da sostituire: `FluidHeroMotif` e un overload di `FluidListRow`).
- **Dipendenza modulo obbligatoria nuova**: dalla 4.0 **`engine-ai` dipende da `engine-vault`**, oggi assente in `settings.gradle.kts` → va aggiunto subito in Fase 0.
- **MapLibre**: `:app` oggi usa `org.maplibre.gl:android-sdk:11.11.0`, mentre `engine-map` porta **`org.maplibre.gl:android-sdk-opengl:13.7.1`** (OpenGL ES, allineato a MyCloud Gallery 2 e FluidWeather). Adottando `engine-map` va rimossa la `11.11.0` per evitare classi/librerie native duplicate e verificare le API MapLibre 13 in `TransitMapHost.kt` (guadagnando anche `setMaximumFps` per limitare il `TextureView` al refresh rate dello schermo invece di 220+ FPS).
- **Contratti ecosistema già pronti nell'engine per `dev.antigravity.fluidtransit`**:
  - `engine-account-host/AppPolicy.kt:96`: autorizzata a `sync.data`, `sync.backup` e `Places.ASK` (luoghi condivisi Casa/Lavoro/Scuola).
  - `engine-ai-bridge/AiAssistPolicy.kt:144`: autorizzata ad `Answering` (`answer`, `tools`, `page`).
  - `engine-ai/ToolCard.kt:57`: scheda strutturata `bus/departures` v1 già definita con apertura canonica `fluidtransit://stop/<hash>` (F8.124).
  - `engine-notify/FluidLiveUpdates.kt`: `FluidLiveKind.Navigation` progettato espressamente sul modello di `NavigationService` di Fluid Transit (tappe colorate `stages`, fermate `points`, chip ETA, promozione Android 16 `ProgressStyle`).

### 1.3 Debito tecnico e gap rispetto a 4.0 R35

| Area | Osservato nell'audit | Impatto / rimedio |
|---|---|---|
| **Build & Git** | `engine.properties` fermo a `3.0.5`; manca `gradlew text eol=lf` in `.gitattributes`; manca `:engine-vault` in `settings.gradle.kts` | Fase 0: aggancio per commit `4.0.0-dev` + `engine.commit=5616b73` (F8.40), `.gitattributes`, `:engine-vault` |
| **Window & Regole 4.0** | `MainActivity.kt` non imposta `window.isNavigationBarContrastEnforced = false` dopo `enableEdgeToEdge()` (su Android 15 l'XML da solo non basta con navigazione a 3 tasti); 3 import deprecati di `androidx.compose.ui.platform.LocalLifecycleOwner` | Fase 0: fix in `MainActivity` + migrazione import `androidx.lifecycle.compose.LocalLifecycleOwner` |
| **Design System & Icone** | **67 usi di `Icons.Rounded.*` / `AutoMirrored`** (0 `FluidIcons` peso 500), 19 già in `FluidIcons` + 4 in `engine-map` (`Directions`, `NearMe`) + solo ~6 icone specifiche trasporti; nessuna `FluidScreen` (tranne `WelcomeScreen`) ha `FluidAmbient`; nessuna `toolbar { ... }` DSL; 0 componenti **Salto Estetico R35** | Fasi 1–2: migrazione completa a `FluidIcons` 500 + `FluidAmbient` + `toolbar` DSL + Salto Estetico R35 organico (e rimozione `material-icons-extended` da `:app`) |
| **Monoliti** | `MapScreen.kt` **3.430 LOC**, `TransitMapHost.kt` **1.624 LOC**, `NavigationService.kt` **1.470 LOC**, `JourneyPanel.kt` **1.280 LOC** | Fase 2: estrazione di `MapUiState` / controller modulari (come previsto in `APERTO.md` L382) e decomposizione di `MapScreen`; Fase 3: estrazione notifiche da `NavigationService` |
| **Ricerca e input** | `SearchGlass.kt` (609 LOC) e `PlacePanel.kt` usano `BasicTextField` grezzi e vetro gestito a mano; `CategoryChipsRow` gestisce a mano pesi/scroll | Fase 2: `FluidExpandableSearch` (F8.142), `FluidTextField` con goccia `×` e `FluidInputErrorPill`, `FluidGlassTabs` (F8.135) |
| **Notifiche & Navigazione** | 32 chiamate `NotificationCompat`/`NotificationManager` dirette in `NavigationService.kt` e `RoutineScheduler.kt`; nessun Live Update Android 16; nessuna pagina diagnostica «Le notifiche non arrivano?» | Fase 3: `engine-notify` (`FluidLiveUpdate` Android 16 + pillola in-app `FluidActivityHostState` + `FluidNotificationSettingsPage` + `FluidNotificationHealthPage`) |
| **Widget Glance** | `stop_widget_info.xml` e `routine_widget_info.xml` **senza `previewLayout` né `previewImage`** (su One UI 8.5 il pin fallisce con «Aggiunta del widget non riuscita»); manca supporto `layout.stacked` (`< 170 dp`); manca `FluidWidgetShowcase`; nota età dato assente su widget stretto (`APERTO.md` L212) | Fase 4: `previewLayout` XML + `previewImage` con test di inflation `RemoteViews`, layout `stacked` + `fontScale`, vetrina `FluidWidgetShowcase` in-app |
| **IA & PampAI / Aria** | Assistente in-app ancora su `FluidAssistantDock` BYOK (`engine-ai` con chiavi locali); `TransitToolHostProvider` non emette la Tool Card `bus/departures` (F8.124) né `describe()` per le conferme in PampAI; terminologia mista «assistente / IA» | Fase 5: superficie `FluidAskAria` + `AiAssistClient` (PampAI / Aria, regola F9.11), Tool Card `bus/departures`, `describe()`, protocollo 2/3/5 |
| **Account & Sync** | Preferiti, posti salvati e routine in JSON solo locali (`filesDir`); tema/luoghi non integrati con Pampa Store | Fase 6: `engine-account` + `engine-account-ui` + `engine-sync` (tema condiviso + eccezione locale F8.78, luoghi condivisi Casa/Lavoro/Scuola, sync E2E cifrato + backup) |
| **Rete** | `FluidTransitApp` usa un `ConnectivityManager.NetworkCallback` manuale senza grace period né check `VALIDATED`/VPN | Fase 0: `EngineNetwork.states(this)` (tenuta 2,5 s) + `EngineConditions.install(this)` + `FluidConnectionCapsule` |
| **Copertura test** | Ottima copertura logica pura (119 file test totali), ma **0 test Compose UI / Robolectric** per regressioni visive, 200% fontScale, RTL, TalkBack e inflation `RemoteViews` | Fasi 0–6: introduzione test Robolectric/Compose mirati per ogni fase + review indipendente cross-modello |
| **Aperti in `APERTO.md`** | Contrasto pastiglie linee (bianco WCAG 4,5:1 solo su 3/12 tinte); trasparenza vetro sopra etichette mappa; widget stretto senza età dato | Decisioni esplicite proposte ad Alessio sotto |

---

## 2. Decisioni di prodotto confermate da Alessio (2026-12-07)

Tutte le decisioni `D-01..D-08` sono state confermate:

1. **D-01 — Solo PampAI / Aria (Opzione A):** sostituire `FluidAssistantDock` con **`FluidAskAria` + `AiAssistClient`** (Perla galleggiante, «Cosa vede Aria», `FluidAssistantReasoning`, «Continua in PampAI ↗», stato spento «Installa PampAI») e **rimuovere la duplicazione BYOK locale** (`fluidAiSettingsSection`, chiavi locali, orchestratore locale), mantenendo in `:core-ai` i 27 strumenti + Tool Card `bus/departures` + `describe()` per `TransitToolHostProvider`.
2. **D-02 — Mappa ibrida pulita:** includere `:engine-map`, allineare MapLibre a **`android-sdk-opengl:13.7.1`**, adottare `FluidMapPostcard`, `FluidMapLicenses`, `FluidGeoFormat`, `setMaximumFps` e grammatica controlli, **mantenendo `TransitMapHost`** per PMTiles toscani, ortofoto WMS, bus 60 fps e navigazione 3D.
3. **D-03 — Account Pampa & Sync completo:** adottare `engine-account`, `engine-account-ui` e `engine-sync` con sync E2E cifrato di **fermate preferite, linee preferite, posti salvati e routine**, **Luoghi condivisi** (`Casa`/`Lavoro`/`Scuola`), **Tema condiviso** con eccezione locale per-app (F8.78), backup cifrato `PampaBackupSource`, `onWiped` e **4 `<activity-alias>` per le icone adattive dell'account** (`default`, `tinted`, `dark`, `clear`).
4. **D-04 — Feedback e Diagnostica completi:** includere **`engine-feedback` con `engine-ink`** (segnatura screenshot) + **`engine-diagnostics`** (JankStats per pagina, crash/ANR opt-in, sezione diagnostica custom `transit` senza dati personali).
5. **D-05 — Tablet a colonne con pillola sempre in basso:** layout a colonne (`fluidColumns`) su tablet `>= 600 dp` per Oggi, Preferiti, Avvisi e Impostazioni, **mantenendo sempre la navigazione a pillola flottante in basso** (`FluidFloatingTabBar` + `FluidTabPages`, mai rail/barra laterale).
6. **D-06 — Italiano coerente:** fissare `LocalFluidLanguage provides FluidLanguage.Italian` per evitare testi misti IT/EN su dispositivi in altre lingue.
7. **D-07 — Contrasto pastiglie ed etichette mappa (`APERTO.md`):** scurire leggermente **solo le pastiglie in UI e widget** garantendo contrasto WCAG ≥ 4,5:1 con testo bianco su tutte e 12 le tinte (tratte sulla mappa invariate); valutare sul Tab S9 in Fase 7 la leggibilità del nuovo vetro adattivo R35 sopra le etichette basemap.
8. **D-08 — Perimetro `engine-notify`:** limitare Fase 3 a **Live Update navigazione Android 16** + pillola in-app `FluidActivityHostState` + **notifiche routine** + **centro notifiche / diagnostica** (niente notifiche proattive in background per avvisi di servizio).

---

## 3. Piano dettagliato a fasi

Ogni fase termina con:
- test automatici verdi (TDD rosso → verde, lanciati esclusivamente tramite **`gradle-slots` MCP** con `--max-workers=2`, `-Pkotlin.daemon.jvmargs=-Xmx4096m`, `JAVA_TOOL_OPTIONS="-Duser.language=it -Duser.country=IT"`);
- verifica **accessibilità 200%**, **RTL**, **tema chiaro/scuro**;
- **review indipendente obbligatoria** da un agente fresco di **modello diverso** dall'autore (Claude Opus 5.5 primario / GPT-6.2 Sol `xhigh` / Gemini 4 Neon `xhigh`);
- verifica `SECRET_HITS=0` prima di ogni commit.

---

### Fase 0 — Fondamenta Build, Aggancio Engine 4.0 R35 e Infrastruttura Test/Rete
**Obiettivo:** compilare e far passare tutta la suite esistente su Engine 4.0 R35 (`5616b73c`) senza regressioni, mettendo in sicurezza toolchain, rete e test UI.
- Normalizzazione `gradlew` (LF + `+x`) e aggiunta di `gradlew text eol=lf` in `.gitattributes`.
- Aggiornamento `engine.properties` al formato 4.0 per commit (`engine.version=4.0.0-dev`, `engine.commit=5616b73`, lista moduli aggiornata).
- Aggiornamento `settings.gradle.kts` con `:engine-vault` (richiesto da `:engine-ai` in 4.0) e i moduli ecosistema confermati, preservando intatta la guardia `if (file("engine/engine-ui").exists())` per il job notturno.
- `MainActivity.kt`: aggiungere `if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false` dopo `enableEdgeToEdge()`, e configurare `LocalFluidLanguage` secondo D-06.
- Migrazione dei 3 import deprecati `androidx.compose.ui.platform.LocalLifecycleOwner` → `androidx.lifecycle.compose.LocalLifecycleOwner` (`MapScreen.kt`, `TransitMapHost.kt`, `TodayTab.kt`) e dei 2 simboli engine deprecati (`FluidHeroMotif`, overload `FluidListRow`).
- Migrazione del monitor di rete in `FluidTransitApp.kt` da `ConnectivityManager.NetworkCallback` manuale a `EngineNetwork.states(this)` (tenuta 2,5 s, VPN/captive-portal-aware) + `EngineConditions.install(this)` + aggiornamento `LiveDownCapsule` / `FluidConnectionCapsule`.
- Configurazione dipendenze test Compose UI + Robolectric in `:app` (con `FluidSketchMapEngine` per i test mappa) + smoke test base.
- **Gate di uscita:** `:core-routing:test`, `:bundler:test`, `:core-ai:testDebugUnitTest`, `:app:testDebugUnitTest`, `:app:lintDebug`, `:app:assembleDebug`, `:app:assembleRelease` (R8) e `worker/npm test` tutti verdi; review indipendente.

---

### Fase 1 — Shell Adattiva, `FluidIcons` Peso 500 e Liquid Glass 4.0 sulle Schermate Principali
**Obiettivo:** portare tutte le schermate non-mappa e la shell dell'app al livello completo di Liquid Glass 4.0, rimuovendo tutte le icone Material legacy.
- **Shell `AppRoot.kt`**:
  - Migrazione a `FluidTabPages` (animazione dissolvenza 270 ms M5c, stato salvabile preservato per `MapScreen`, ciclo di vita `CREATED`/`RESUMED` verificato su MapLibre) mantenendo **sempre la navigazione a pillola flottante in basso** (`FluidFloatingTabBar`, decisione D-05: nessun rail/barra laterale su tablet).
  - Tutte le 4 schede su `FluidTabItem` con `icon = FluidIcons.*` e `filledIcon = FluidIcons.Filled.*` (`Map`, `WbSunny`, `Star`, `Settings`) + `FluidTabBadge` dinamico su `Oggi` quando ci sono avvisi attivi sulle tue linee.
- **Icone `FluidIcons` peso 500**:
  - Sostituzione integrale delle **67** occorrenze di `Icons.Rounded.*` / `AutoMirrored` nei 15 file UI con `FluidIcons` (`engine-ui` + `engine-map`) e ~6 vettori peso 500 coerenti per i soli simboli trasporti non presenti nell'engine (`DirectionsBus`, `DirectionsWalk`, `LocationCity`, `Landscape`, `Flag`, `Explore`).
  - Verifica rimozione di `androidx.compose.material:material-icons-extended` da `app/build.gradle.kts` (dipendenza pesante non più necessaria).
- **Schermate `TodayTab`, `FavoritesTab`, `AlertsScreen`, `SettingsTab`, `DataStatusScreen`, `WelcomeScreen`**:
  - Aggiunta `FluidAmbient` (tonalità `TransitBrand`) e gruppi `glass = true` dove appropriato così il vetro rifrange una lavata reale e non un fondo grigio piatto.
  - Adozione della barra dichiarativa **`toolbar { ... }`** su `FluidScreen` (titolo/sottotitolo che si trasformano fra pagine, azione refresh/avvisi/Aria coerenti).
  - Adozione **`FluidNotification`** (F8.106/F8.120) con azione **«Annulla»** in basso vicino al pollice per rimozione preferiti, posti salvati e routine.
  - Adozione **`FluidGlassTabs`** in `AlertsScreen` (filtro «Tue linee / Tutti / In arrivo») e **`FluidGlassBadge`** per conteggi avvisi e stato live.
  - Chiusura scelta contrasto `RoutePill` secondo D-07 (`RoutePillContrastTest` ≥ 4,5:1 su tutte e 12 le tinte).
  - Layout responsive a colonne (`fluidColumns`) su tablet per Oggi, Preferiti, Avvisi e Impostazioni.
- **Gate di uscita:** test Robolectric/Compose per ogni schermata (chiaro/scuro, `fontScale = 2.0`, RTL, TalkBack), contrasto `RoutePill`, review indipendente.

---

### Fase 2 — Rifattorizzazione `MapScreen`, Upgrade `engine-map` (MapLibre 13.7.1) e Salto Estetico R35
**Obiettivo:** smantellare il monolite `MapScreen.kt` (3.430 LOC), allineare la mappa a `engine-map` / MapLibre 13.7.1 OpenGL ES e portare **tutto il Salto Estetico R35** nel cuore dell'app (ricerca, mappa, pannelli, pianificatore, routine).
- **Decomposizione architetturale di `MapScreen.kt`**:
  - Estrazione stato in `MapUiState` + controller dedicati (`MapPanelController`, `MapSearchController`, `MapPlannerController`, `MapPermissionsController`) mantenendo invariata la logica testata (`PanelSaverTest`, `PanelAfterSwapTest`, `MirinoActionTest`, `PlannerGlassTest`, ecc.).
- **Integrazione `engine-map` e MapLibre `13.7.1`**:
  - Rimozione `org.maplibre.gl:android-sdk:11.11.0`, inclusione `:engine-map` (`android-sdk-opengl:13.7.1`).
  - Verifica e adattamento `TransitMapHost.kt` + `FluidTransitApp.kt` (ordine inizializzazione `MapLibre.getInstance` → `HttpRequestUtil.setOkHttpClient`, `TextureView` + `setMaximumFps(FluidMapLibreEngine.screenMaximumFps(context))`, localizzazione etichette `name:it`, lifecycle `onPause`/`onStop`/`onDestroy`, `GeoJsonSource` inizializzate con `FeatureCollection` vuote).
  - Integrazione **`FluidMapPostcard`** in `FavoritesTab` (posti salvati / fermate preferite) e `PlacePanel`, **`FluidMapLicenses`** in `TransitLicenses.kt`, **`FluidGeoFormat`** per copia/mostra coordinate in `PlacePanel`.
- **Salto Estetico R35 organico su tutta la superficie mappa e pannelli**:
  - **`FluidExpandableSearch`** (F8.142): sostituzione di `SearchGlass.kt` con corpo unico `GlassBody8`, goccia `×` liquida, chip filtro categoria (Tutti / Fermate / Linee / Luoghi) con rimbalzo tattile e aptica `Tick`, preservando la logica di `SearchIndex`, `Relevance`, `RecentSearches`, stato `PlacesWait` e la regola orizzontale di `APERTO.md`.
  - **`FluidGlassTabs`** (F8.135): sostituzione di `CategoryChipsRow` («Tutti / Urbani / Extraurbani»), selettore direzioni in `RoutePanel` e tab nel pianificatore con tab adattivi a lente.
  - **`FluidGlassButtonGroup` / `FluidGlassButtonGroups` + tasti 0-lag** (F8.137): raggruppamento dei comandi mappa (Livelli + Posizione + Bussola) in un unico gruppo vetro verticale a singola cattura con angoli concentrici, e pulsanti con larghezza animata al cambio stato («Salva» ↔ «Salvato», «Segui» ↔ «Attivo»).
  - **`FluidTextField` con goccia `×` su `GlassBody8` + `FluidInputErrorPill`** (F8.142): sostituzione dei `BasicTextField` in `PlacePanel` (nome posto) e campi di `RoutineForm` / `PlannerGlass`.
  - **`FluidCheckbox`** (F8.135): selezione multipla giorni della settimana in `RoutineForm` (al posto dei chip custom) e gestione selezioni in `FavoritesTab`.
  - **`FluidSelect` GOOEY** (F8.145) dentro `FluidSelectHost`: selettore tipo mappa (Stradale / Ibrida), **Modo viaggio** in Impostazioni, selettore Partenza/Arrivo o finestra oraria in `JourneyPanel` e selettore fermata in `StopWidgetConfigActivity`.
  - **`FluidDropletActionButton`** (F8.143): azioni stateful chiave — «Avvia navigazione» (`JourneyDetailContent`), «Salva routine» (`RoutineForm`), «Aggiorna orari» (`DataStatusScreen`), «Installa aggiornamento» (`UpdateCapsule`).
  - **`FluidGlassBadge`** (F8.145): badge live veicoli/avvisi su mappa, `StopSheet`, `RoutePanel` e `TodayTab`.
  - **Popover `MORPH` (F8.140) & Dialoghi concentrici (F8.136)**: verifica e rifinitura di `WhyThisNumberPortal`, popover livelli/crediti mappa, `FluidAlert` / `FluidConfirmationDialog` (con `icon` overload: «Termina navigazione», conferme rete mobile, eliminazioni).
  - **`FluidSweep` + `FluidFullScreenConfirmation`** (F8.146): onda e conferma full-screen in vetro sui traguardi principali (creazione routine riuscita, completamento primo download orari in `WelcomeScreen`, arrivo a destinazione in navigazione).
- **Gate di uscita:** tutti i test di `ui/map/*` verdi + nuovi test Robolectric sui componenti R35 (200%, RTL, chiaro/scuro, `reducedMotion`, TalkBack), controllo zero `scaleIn` su antenati vetro, review indipendente.

---

### Fase 3 — `engine-notify`: Live Updates Android 16, Pillola di Navigazione e Centro Notifiche
**Obiettivo:** elevare la navigazione a bordo ai **Live Update nativi di Android 16** (`ProgressStyle`), centralizzare i canali e dare all'utente diagnostica e controllo completi sulle notifiche.
- Installazione **`FluidNotify.install(...)`** in `FluidTransitApp.onCreate` con canali dedicati:
  - `routine` («Routine: quando uscire», `Urgent`);
  - `nav-alerts` («Avvisi a bordo: preparati e scendi», `Urgent`);
  - più i canali integrati dell'engine (`fluid.live`, `fluid.reminders`, `fluid.digest`). (Nessuna notifica proattiva in background per avvisi di servizio, per D-08.)
- Collegamento `FluidNotify.get(this).handleIntent(intent)` in `MainActivity.onCreate` / `onNewIntent` (preservando i deep link `fluidtransit://`).
- **Migrazione `NavigationService.kt`** su `FluidNotify.liveUpdates`:
  - Mappatura pura e testabile `NavState` → `FluidLiveUpdate(kind = FluidLiveKind.Navigation, stages = ..., points = ..., chip = hm(eta), actions = [Termina], open = Deeplink.nav())`.
  - Avvio tramite `startForeground(NOTIFICATION_ID, live.foreground(...), type)`, aggiornamenti rate-limited via `live.publish(...)` (porta 4/s dell'engine), conclusione con `live.finish(...)` («Sei arrivato»).
  - Collegamento pillola in-app **`FluidActivityHostState`** alla radice di `AppShell`: quando l'utente ha una navigazione attiva e apre Oggi/Preferiti/Impostazioni, vede la pillola di attività in vetro con rientro in un tocco sulla mappa.
- **Routine e avvisi**:
  - Pubblicazione notifiche di `RoutineScheduler` tramite `FluidNotify.post(...)` mantenendo invariato il motore di calcolo dinamico RAPTOR + GTFS-RT e la logica testata di `RoutineTiming`/`AdviceFreshness`.
  - (Opzionale) aggiunta di un'azione rapida «Avvisami 10 min prima» su una singola partenza usando `FluidReminders.schedule(...)` (sopravvive a riavvio e cambio d'ora!).
- **Pagine Impostazioni Notifiche**:
  - Aggiunta voce «Notifiche» in `SettingsTab` che apre `FluidNotificationSettingsPage`, con collegamenti a `FluidUpcomingRemindersPage` («Cosa succederà») e `FluidNotificationHealthPage` («Le notifiche non arrivano?» — diagnostica permessi, allarmi esatti, app in sospensione One UI, Live Updates).
- **Gate di uscita:** test JVM su `NavLiveUpdatePlanTest` + test Robolectric (Android 14 e Android 16 `ProgressStyle` / `hasPromotableCharacteristics`, rate limit, azione Termina, canali), `NavAlertsTest`/`NavArrivalTest`/`RoutineTimingTest` verdi, review indipendente.

---

### Fase 4 — `engine-widget` 4.0: Vetrina Widget, Layout `stacked` 2×2 e Anteprime One UI
**Obiettivo:** rendere i due widget Glance di Fluid Transit pienamente conformi a Engine 4.0 e facilmente scopribili dall'app.
- **Anteprime launcher obbligatorie (F8.25c/d)**:
  - Creazione layout XML `res/layout/stop_widget_preview.xml` e `res/layout/routine_widget_preview.xml` (con varianti `values-night`, solo viste ammesse in `RemoteViews`, `FrameLayout` per separatori, `maxLines="1"` + `ellipsize="end"` su ogni testo) e relativi `previewImage` drawable.
  - Registrazione `android:previewLayout` e `android:previewImage` in `stop_widget_info.xml` e `routine_widget_info.xml`.
  - Test automatico di inflation `RemoteViews(packageName, R.layout.*_preview).apply(...)` su JVM/Robolectric per garantire zero errori su One UI 8.5.
- **Miglioramento `StopWidget` e `RoutineWidget`**:
  - Adozione di `layout.stacked` (`< 170 dp`, taglia 2×2) e `resolveEngineWidgetLayout(LocalSize.current, hasFooter = ..., fontScale = ...)` (R3): nessuna destinazione troncata nel 2×2 né righe tagliate a metà a `fontScale = 1.3–2.0`.
  - Chiusura del punto aperto `APERTO.md` L212 (indicazione discreta dell'età di un dato vecchio in testata/riga anche su widget stretto).
  - Riuso dello stesso composable Glance tra widget reale e vetrina (`FluidWidgetPreview.Glance`), leggendo le stesse `EngineSettings` (incluso tema condiviso Pampa Store).
- **Vetrina Widget in-app (`FluidWidgetShowcase`)**:
  - Nuova sottopagina «Widget» raggiungibile da `SettingsTab` (e suggerimento discreto in `FavoritesTab`) con anteprima reale sfogliabile Small / Medium / Large e tasto «Aggiungi alla Home» (`requestPinAppWidget`).
- **Gate di uscita:** test `RemoteViews` inflation, test `EngineWidgetLayout` a 1×/1.3×/2× e `stacked`, test Robolectric su `FluidWidgetShowcase`, tutti i test widget esistenti (`NotaEtaSulWidgetTest`, `OraDelDisegnoTest`, `PastigliaLineaTest`, `WakeMinutesTest`) verdi, review indipendente.

---

### Fase 5 — `engine-ai-bridge` & `engine-ai-ui`: Integrazione Completa con PampAI / Aria
**Obiettivo:** integrare Fluid Transit come cittadino di prima classe di **Aria / PampAI** (sia lato chiamante sia lato fornitore di strumenti), rispettando la regola F9.11 (*«PampAI è l'app, Aria è l'assistente»*).
- **Lato chiamante (Chiedi ad Aria dentro Fluid Transit)**:
  - Nuova superficie **`FluidAskAria`** + **`FluidAskAriaHome`** (Perla di Aria nella barra/mappa, con stato spento `FluidAskAriaUnavailable` quando PampAI non è installata/aggiornata/pronta, con azione «Installa PampAI» / «Apri PampAI»).
  - Integrazione **`AiAssistClient`** (protocollo 3/5):
    - Costruzione `AiAssistPage` contestuale («Cosa vede Aria») in base a ciò che l'utente sta guardando: scheda fermata (nome + prossime partenze), scheda linea, itinerario pianificato, navigazione in corso, avvisi attivi — con toggle «Includi questa pagina» e foglio di consenso PampAI (`consentIntent`).
    - Resa trasparente del ragionamento con **`FluidAssistantReasoning`** (passi, icone app, «Ci ho lavorato X s»), ricevute azioni tipizzate, «Riprova» legato a `progress.retryable` (mai dopo scritture!), «Continua in PampAI ↗» (`openChatIntent`).
    - Stato conservato fuori dalla composizione (`AskAriaController` su scope app/ViewModel con `recovering`) così rotazioni e cambi scheda non perdono mai la risposta.
  - Gestione BYOK legacy (`:core-ai` orchestrator / `AssistantSettings.kt` / `FluidAssistantDock`) secondo la scelta **D-01** di Alessio.
- **Lato ospite (`TransitToolHostProvider` per PampAI)**:
  - **Tool Card v1 `bus/departures`** (F8.124): `prossimi_passaggi` restituisce `ToolOutput(text, result = ToolResultDetails(ToolOutcome.COMPLETED, card = busDeparturesCard))` con `open = "fluidtransit://stop/<hash>"` (validato con `card.validated()`), `source` (`live`/`estimated`/`scheduled`), `lineColor` (`#RRGGBB`), `delayMinutes`, `minutes`.
  - **`describe(args, ctx)`** su tutti i 9 tool con conferma (`avvia_navigazione`, `salva_posto`, `metti_stella`, `crea_routine`, `togli_stella`, `posto_rimuovi`, `routine_modifica`, `routine_rimuovi`, `stato_dati`) riusando le frasi italiane di `ActionText` (così PampAI mostra «Metti fra i preferiti la fermata Soderini?» invece di un testo generico).
  - Supporto esplicito `ToolExecution(requestId)` / flag scrittura `F8.138` e protezione chiamate non fidate (`F8.123`/`F8.157`).
  - Verifica end-to-end dei deep link canonici `fluidtransit://stop/<hash>` senza parametri query (come emessi dalle Tool Card F8.124: `Deeplink.parse("fluidtransit://stop/ab")` funziona già, verificheremo che `MapScreen` risolva il nome dal bundle anche con `name = ""`).
- **Gate di uscita:** test con `AiAssistHostFixtures` (`testFixtures` di `engine-ai-bridge`) per tutti gli stati di `FluidAskAria` (consenso, streaming, ragionamento, errore retryable/non-retryable, PampAI assente, rotazione), test `ToolCard.validate()` su `bus/departures` + protocollo ponte, audit terminologia Aria/PampAI, review indipendente.

---

### Fase 6 — `engine-account`, `engine-sync` (+ `engine-feedback` / `engine-diagnostics`)
**Obiettivo:** collegare Fluid Transit all'Account Pampa per aspetto condiviso, luoghi condivisi e sincronizzazione E2E cifrata tra dispositivi.
- **Account Pampa e Aspetto Condiviso (`engine-account` + `engine-account-ui`)**:
  - Riga **`PampaAccountRow()`** in cima a `SettingsTab`.
  - Aggiornamento `fluidAppearanceSection` con `shared = app.settingsStore.appearanceOrigin`, `onFollowShared = { ... }`, `updateFromApp(...)` (F8.78 / F10.8): tema, accento e chiarezza vetro seguono Pampa Store di serie, con eccezione locale per-app reversibile in un tocco.
  - Gestione uscita da remoto `PampaAccount.onWiped(this)` (pulizia stato sync/chiavi locali in sicurezza senza perdere l'uso offline dell'app).
  - (Se confermato in D-03) 4 `<activity-alias>` nel manifest per `dev.pampa.account.ICON_SET` (`default`, `tinted`, `dark`, `clear`).
- **Luoghi Condivisi (`PampaAccount.places`)**:
  - Lettura reattiva di `Casa`, `Lavoro`, `Scuola` dallo Store (`Places.ASK` già autorizzato), richiesta consenso trasparente tramite `placesRequestIntent` dal pannello Luoghi / Impostazioni, fusione ordinata con `SavedPlaces` locali senza duplicati.
- **Sincronizzazione E2E Cifrata (`engine-sync`) e Backup**:
  - Implementazione `FluidSyncHost` su `FluidTransitApp` con `FluidSync.open(this, relay = ..., sealer = ...)` cifrato con `PampaAccount.appKey(KeyPurpose.APP)` e `PampaRecordCipher` (raccolte senza carattere `|`, es. `favorites.stops`, `favorites.routes`, `places`, `routines`).
  - Adattatori bidirezionali tra gli store esistenti (`Favorites`, `SavedPlaces`, `Routines`) e gli spazi `SyncSpace` di `engine-sync` — mantenendo 100% funzionamento offline-first anche senza Store/account (`NoStore`/`SignedOut`).
  - Esposizione stato sincronizzazione in `SettingsTab` / `FavoritesTab` (`FluidSyncAction` / `FluidConnectionCapsule` con «Offline · N modifiche in attesa»).
  - Implementazione `PampaBackupSource` per backup cifrato delle preferenze/dati piccoli dell'app.
- **Feedback e Diagnostica (se confermati in D-04)**:
  - `FluidFeedbackHost` alla radice + `FluidFeedbackRow()` in Impostazioni + sezione diagnostica custom `FluidReportSections.add("transit", ...)` (buildId bundle, validità, sorgente realtime, età feed, copertura AVL, tutto ripulito da `FluidPrivacyScrubber` senza coordinate né dati personali).
  - `FluidDiagnostics.install(...)` (consenso una volta, `FluidDiagnosticsPage` sulle schermate, `FluidDiagnosticsSettingsGroup` e `FluidDiagnosticsDataPage`).
- **Gate di uscita:** test con `engine-account-testing` + `MemorySyncRelay` / `FakeSyncRelay` (convergenza 2 dispositivi, offline → online, conflitti, `onWiped`, `NoStore` fallback, tema condiviso + eccezione locale, `FluidPrivacyScrubber` su sezione report), review indipendente.

---

### Fase 7 — Collaudo Finale, Ottimizzazione Release (R8) e Verifica Reale su Tab S9 (`R52X50DKRBW`)
**Obiettivo:** garantire qualità da rilascio Pampa Store verificata sul dispositivo reale e documentata con video/README.
- Audit finale completo:
  - `engine/tools/engine-doctor.ps1` (o check equivalente su Linux) verde.
  - Suite completa via `gradle-slots`: `:core-routing:test`, `:bundler:test`, `:core-ai:testDebugUnitTest`, `:app:testDebugUnitTest`, `:app:lintDebug`, `:app:assembleDebug`, `:app:assembleRelease` (R8), `worker/npm test`.
  - Verifica dimensione APK, allineamento 16 KB (`engine/tools/allineamento-16kb.py` su tutte le `.so`, inclusa `libmaplibre.so` 13.7.1), `SECRET_HITS=0` sull'intero diff.
- **Coordinamento Tab S9 (`R52X50DKRBW`) sul PC locale**:
  - Prenotazione finestra Tab S9 sul thread `[Fluid engine v4]`.
  - Delega su PC locale (`environmentId: "0c1f503b-15df-4bc4-b7b1-2a6da10718fe"`) con **GPT-6.2 Sol `xhigh`**:
    - pre-check in sola lettura (mai toccare `OctarineActivity`), installazione APK release firmato,
    - verifica in mano: chiaro/scuro, `fontScale` 200%, RTL, shader AGSL (`adb logcat -s FluidGlass FluidPhysics` → 0 errori), prestazioni `dumpsys gfxinfo framestats` (mappa 120 Hz con `setMaximumFps`, scroll, tab switch M5c), Live Update Android 16 su One UI 8.5, pin widget + anteprima, `FluidAskAria` ↔ PampAI reale, Account Pampa + tema condiviso + sync,
    - registrazione video per il `README.md` + ispezione fotogrammi tramite `google/gemini-4-neon` su OpenRouter,
    - post-check in sola lettura.
- Aggiornamento `README.md`, `APERTO.md`, `STATO.md`, `CLAUDE.md` (se i vincoli cambiano) e preparazione `manifest.json` per rilascio (pubblicazione effettiva solo su conferma esplicita di Alessio).

---

## 4. Segnalazioni e coordinamento con `Fluid engine v4`

Al momento **non emergono blocchi sull'engine**: tutte le API necessarie esistono già in R35 (`5616b73c`), e `dev.antigravity.fluidtransit` è già registrata in `AppPolicy`, `AiAssistPolicy` e `ToolCard`. Eventuali bug, gap o richieste di estensione (es. icone trasporti condivise o hook layer custom in `engine-map`) verranno tracciati in `STATO.md` e comunicati al thread `[Fluid engine v4](t3-thread://v2/0c1f503b-15df-4bc4-b7b1-2a6da10718fe/de03f6aa-4554-40f4-8fd1-abdcf2ed6bd5)`.
