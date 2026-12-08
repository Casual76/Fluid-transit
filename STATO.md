# Stato della migrazione — Fluid Transit su Fluid Engine 4.0 (R35)

**Ultimo aggiornamento:** 2026-12-08  
**Ramo:** `t3/fluid-engine-r35-migration`  
**Submodule `engine/`:** committato sul commit R35 `5616b73c29e1872aaee6a30436ce9ab4d1bf52db` (`4.0.0-dev`)  
**Stato corrente:** **Fase 5 completata e approvata — Avvio Fase 6 (`engine-account`, `engine-account-ui`, `engine-sync`, `engine-feedback`, `engine-ink`, `engine-diagnostics`)**

---

## Avanzamento fasi

| Fase | Titolo | Stato | Autore | Review indipendente | Note |
|---|---|---|---|---|---|
| **Audit** | Ispezione repo, fetch Engine R35, lettura `SKILL.md` + `CHANGELOG.md` 4.0.0..F8.157, redazione `PIANO.md` e `STATO.md` | **Completata** | Gemini 4 Neon (`xhigh`) | — | Tutte le decisioni D-01..D-08 confermate da Alessio |
| **Fase 0** | Fondamenta build, aggancio R35, `:engine-vault`, `.gitattributes`, `EngineNetwork`, test Robolectric | **Completata** | Gemini 4 Neon (`xhigh`) | GPT-6.2 Sol `xhigh` + Claude Opus 5.5 (**Approvata**) | `ft-f0-full3` verde (503/503 `:app`, `lintDebug` 0 err, release 29 MB, 16 KB ok, `worker` 99/99, `SECRET_HITS=0`) |
| **Fase 1** | Shell adattiva, `FluidIcons` 500, Liquid Glass 4.0, `toolbar` DSL, `FluidAmbient`, `RoutePill` | **Completata** | Gemini 4 Neon (`xhigh`) | GPT-6.2 Sol `xhigh` + Claude Opus 5.5 (**Approvata**) | `ft-f1-full5` verde (`app` 515/515, `core-routing` 479/479, `core-ai` 69/69, `lintDebug` 0 err, release 29 MB, 16 KB ok, `SECRET_HITS=0`) |
| **Fase 2** | Decomposizione `MapScreen`, `engine-map` (MapLibre 13.7.1), Salto Estetico R35 completo | **Completata** | Gemini 4 Neon (`xhigh`) | GPT-6.2 Sol `xhigh` + Claude Opus 5.5 (**Approvata**) | `ft-f2-full9` verde (`app` 520/520 con 13 test Fase 2, `core-routing` 479/479, `core-ai` 69/69, `lintDebug` 0 err, release 28 MB R8, `libmaplibre.so` 16 KB ok, `ICONS_OK`, `SECRET_HITS=0`) |
| **Fase 3** | `engine-notify`: Live Updates Android 16 navigazione, pillola attività, centro notifiche | **Completata** | Gemini 4 Neon (`xhigh`) | GPT-6.2 Sol `xhigh` + Claude Opus 5.5 (**Approvata**) | `ft-f3-full6` + re-check verde (`app` 534/534, `core-routing` 479/479, `lintDebug` 0 err, release 28,07 MB, 16 KB ok, `SECRET_HITS=0`) |
| **Fase 4** | `engine-widget` 4.0: `previewLayout`/`previewImage`, layout `stacked` 2×2, `FluidWidgetShowcase` | **Completata** | Gemini 4 Neon (`xhigh`) | GPT-6.2 Sol `xhigh` + Claude Opus 5.5 (**Approvata**) | `ft-f4-full7` verde (`app` 544/544, `lintDebug` 0 err, release 28,17 MB, 16 KB ok, `SECRET_HITS=0`) |
| **Fase 5** | `engine-ai-bridge` & `engine-ai-ui`: `FluidAskAria` ↔ PampAI/Aria, Tool Card `bus/departures`, `describe()` | **Completata** | Gemini 4 Neon (`xhigh`) | GPT-6.2 Sol `xhigh` + Claude Opus 5.5 (**Approvata**) | `ft-f5-full9` verde (`core-ai` 50/50, `app` 554/554, `lintDebug` 0 err, release 29 MB R8, 16 KB ok, `SECRET_HITS=0`) |
| **Fase 6** | `engine-account`, `engine-account-ui`, `engine-sync` (+ `engine-feedback` / `engine-diagnostics`) | **In corso** | Gemini 4 Neon (`xhigh`) | In attesa | Dipende da D-03, D-04 |
| **Fase 7** | QA finale, R8, verifica su Tab S9 (`R52X50DKRBW`) via PC locale, video README | In attesa | — | — | Richiede prenotazione Tab S9 su `Fluid engine v4` |

---

## Inventario tecnico baseline (2026-12-07)

- **Commit base Fluid Transit:** `7784e99` (`main` / `v1.4.2`, `versionCode = 11`)
- **Submodule `engine/` precedente:** `a055257f` (`3.0.5`)
- **Submodule `engine/` attuale (working tree):** `5616b73c` (`4.0.0-dev`, R35)
- **`gradlew` EOL:** `i/lf w/lf` su Linux; da fissare esplicitamente `gradlew text eol=lf` in `.gitattributes` nel primo commit tecnico (Fase 0).
- **Test presenti al baseline:**
  - `:core-routing`: 43 file test JVM
  - `:app`: 62 file test JVM (0 Robolectric / Compose UI)
  - `:core-ai`: 6 file test JVM
  - `:bundler`: 3 file test JVM
  - `worker/`: 5 suite test Node (`node --test`)
- **Metriche statiche UI al baseline (`app/src/main/kotlin`):**
  - `RoundedCornerShape`: 0
  - `fontSize =` hardcoded: 0
  - `spring(` / `tween(` / `keyframes(` grezze: 0
  - `Icons.Rounded.*` / `AutoMirrored`: 67 occorrenze in 15 file → **0 `FluidIcons`**
  - `LocalLifecycleOwner` deprecato (`ui.platform`): 3 occorrenze
  - `isNavigationBarContrastEnforced`: 0 occorrenze in Kotlin
  - `FluidAmbient` su schermate: solo 1 (`WelcomeScreen.kt`)
  - `toolbar =` DSL: 0
  - Componenti Salto Estetico R35: 0
  - `NotificationCompat` / `NotificationManager` diretti: 32 occorrenze in 4 file
  - File più grandi: `MapScreen.kt` (3.430 LOC), `TransitMapHost.kt` (1.624 LOC), `NavigationService.kt` (1.470 LOC), `JourneyPanel.kt` (1.280 LOC)

---

## Decisioni confermate da Alessio (2026-12-07)

| ID | Tema | Scelta confermata | Stato |
|---|---|---|---|
| D-01 | Assistente in-app: `FluidAskAria` (PampAI/Aria) vs BYOK locale | **Solo PampAI / Aria** via `FluidAskAria` + `AiAssistClient` (rimozione BYOK/chiavi locali; 27 tool + Tool Card `bus/departures` nel ponte) | Confermata |
| D-02 | Mappa: `engine-map` (MapLibre 13.7.1 + `FluidMapPostcard`) + `TransitMapHost` specializzato | **Ibrida pulita** (`:engine-map` + `TransitMapHost` su MapLibre 13.7.1 OpenGL ES) | Confermata |
| D-03 | `engine-account` + `engine-sync` | **Sync E2E** (fermate, linee, posti, routine) + **Luoghi condivisi** + **Tema condiviso** + **4 alias icone adattive** | Confermata |
| D-04 | `engine-feedback` e `engine-diagnostics` | **Entrambi** (`engine-feedback` con `engine-ink` + `engine-diagnostics`) | Confermata |
| D-05 | Supporto Tablet (`>= 600 dp`) | **Layout a colonne (`fluidColumns`)**, **navigazione sempre a pillola in basso** (`FluidFloatingTabBar`, niente rail) | Confermata |
| D-06 | Lingue app (F8.53) | **Italiano coerente** (`LocalFluidLanguage = Italian`) | Confermata |
| D-07 | Aperti `APERTO.md`: contrasto `RoutePill` (3/12 WCAG) e vetro su etichette mappa | **Scurire leggermente solo pastiglie UI/widget** (`>= 4,5:1` con bianco, tratte mappa invariate); valutare vetro R35 su Tab S9 | Confermata |
| D-08 | Notifiche proattive nuovi avvisi di servizio critici | **No**: Fase 3 limitata a Live Update navigazione Android 16 + routine + centro notifiche | Confermata |

---

## Richieste / segnalazioni a `Fluid engine v4`

- **Segnalazione non bloccante (Fase 3, `engine-notify`):** `FluidNotifyMessage` non espone ancora un flag equivalente a `NotificationCompat.Builder.setOnlyAlertOnce(Boolean)`. Per le notifiche routine di affinamento (`RoutineTiming.REFINE`, che aggiornano la stessa notifica in tendina senza risuonare), `RoutineScheduler` usa quindi il canale `"routine"` gestito da `FluidNotify` e verifica `FluidNotify.get(app).canPost(CHANNEL_ID)`, mantenendo `NotificationCompat` solo per `setOnlyAlertOnce`. Quando `FluidNotifyMessage` esporrà `onlyAlertOnce`, anche quell'invio potrà passare al 100% da `FluidNotify.post()`.

---

## Log sessioni

- **2026-12-07** — Audit completo del repository, checkout del submodule `engine/` su R35 (`5616b73c`), lettura integrale di `SKILL.md`, `CHANGELOG.md` (sezione `4.0.0` fino a `F8.157`), `regole.md`, `ADOZIONE.md`, `mappa.md` e schede dei moduli `map`, `widget`, `notify`, `ai-bridge`, `ai-ui-chiedi-ad-aria`, `ai-tool-cards`, `account`, `account-ui`, `sync`, `net`, `feedback`, `diagnostics`. Scritti `PIANO.md` e `STATO.md`; decisioni D-01..D-08 confermate da Alessio.
- **2026-12-07** — **Fase 0 completata e approvata:** aggiornato submodule `engine` a R35 (`5616b73c`), aggiunti `:engine-vault`, `gradlew text eol=lf`, `FluidTransitTheme` italiano coerente (D-06, inclusi `FluidAppearanceStrings` e `FluidUpdateStrings` su `SettingsTab`), `isNavigationBarContrastEnforced = false` (F8.151), rimossi `FluidHeroMotif` e `LocalLifecycleOwner` deprecati, migrata la rete su `EngineConditions`/`FluidDeviceConditions` con `UpdateCheckCoordinator` per retry su micro-cadute e rientro in volo, e aggiunto Robolectric + Compose UI test (`src/testDebug`, `sdk=35`). Suite `ft-f0-full3` verde al 100% (503/503 test `:app`, `:core-routing`, `:bundler`, `:core-ai`, `lintDebug`, `assembleDebug`, `assembleRelease` R8 29 MB con allineamento 16 KB, `worker` 99/99, `SECRET_HITS=0`). Review indipendenti: GPT-6.2 Sol `xhigh` (3 bloccanti risolti) + Claude Opus 5.5 primario (**Approvata**).
- **2026-12-07** — **Fase 1 completata e approvata:** migrate tutte le icone a `FluidIcons` peso 500 (rimosso `material-icons-extended`, generate 8 icone dominio con `gen_fluid_icons.py --app` + cache offline), introdotto `RoutePillColor.forWhiteText` WCAG AA >= 4,5:1 su tutte le 12 tinte UI/widget (D-07, linee mappa intatte), adottata shell `FluidPageHost` + `FluidTabPages` (handover F8.58 pulito senza rimbalzi `MapView`), pillola `FluidFloatingTabBar` sempre in basso con icone piene R6 e badge root su Oggi, colonne tablet `fluidColumns`/`fluidGridItems` da 600 dp (D-05), `FluidAmbient`, `FluidListGroup(glass = true)`, `toolbar` DSL, `FluidGlassTabs` + `FluidGlassBadge` su `AlertsScreen`, Undo in-app in italiano (D-06) con ripristino ordinato e rischedulazione routine, `UpdateCheckCoordinator` atomico sotto `stateLock`, e cicli `MapScreen`/`NearbyPanel` legati a `repeatOnLifecycle(STARTED)`. Suite `ft-f1-full5` verde (`core-routing` 479/479, `core-ai` 69/69, `app` 515/515, `lintDebug` 0 err, release 29 MB R8, 16 KB ok, `SECRET_HITS=0`). Review indipendenti: GPT-6.2 Sol `xhigh` (6 bloccanti risolti) + Claude Opus 5.5 primario (bloccante B-1 commenti + 6 rifiniture risolti, **Approvata**).
- **2026-12-08** — **Fase 2 completata e approvata:** adottato `:engine-map` su MapLibre OpenGL ES `13.7.1` in assetto ibrido pulito (D-02: `setMaximumFps` da `FluidMapLibreEngine.screenMaximumFps`, `FluidMapPostcard` + `FluidGeoFormat` nei Preferiti e `PlacePanel`, licenze unificate `TransitLicenses + FluidMapLicenses + FluidEngineLicenses`, deduplicazione icone `directions`/`near_me`, `pinItalianLocale()` in `FluidTransitApp`/`MainActivity` per toponimi italiani coerenti con D-06), scomposto `MapScreen.kt` (estratti `MapTimeDialog`, `MapTopChrome`, `MapBottomChrome`, `MapBottomPanels` preservando integralmente i commenti «perché»), introdotto il Salto Estetico R35 senza vetro-su-vetro (`LocalFluidCanvasIsGlass` su `BottomGlassPanel`, `FluidGlassTabs`, `FluidGlassButtonGroup`, `FluidExpandableSearch` + `FluidConfirmationDialog` + `FlowRow` + anti focus-bounce, `FluidTextField(glass=false, errorStyle=Inline)`, `FluidInlineMessage`, `FluidCheckbox`, `FluidSelect` GOOEY, `FluidDropletActionButton`, `FluidSweepHost` + `FluidFullScreenConfirmation` con consumo una-tantum per sessione in `NavigationHolder`). Suite `ft-f2-full9` verde (`core-routing` 479/479, `core-ai` 69/69, `app` 520/520 inclusi 13 test dedicati Fase 2, `lintDebug` 0 err, release 28 MB R8, `libmaplibre.so` 16 KB ok, `ICONS_OK`, `SECRET_HITS=0`). Review indipendenti: GPT-6.2 Sol `xhigh` (4 bloccanti + 3 osservazioni risolti) + Claude Opus 5.5 primario (**Approvata**).
- **2026-12-08** — **Fase 3 completata e approvata:** aggiunto `:engine-notify` con modulo centrale `TransitNotify` (canali storici italiani `routine`, `nav-alert` con vibrazione garantita anche a prima installazione, `navigation` + canali engine `fluid.live`, `fluid.reminders`, `fluid.digest`), Live Update Android 16 (`FluidLiveUpdates` con `FluidLiveKind.Navigation`, tappe a colori distinti piedi/linea/cambio, `FluidLivePoint` ai cambi, chip ≤ 7 caratteri, `finish(Silent)` + `stopForeground(STOP_FOREGROUND_REMOVE)` su `arrived`/`lost`, isolamento di sessione `epoch` + `activeSessionId` + conservazione stato/avviso finale su riciclo background del servizio fino a Termina e flag `stopRequested` su `NavigationHolder`), `RoutineScheduler` sui canali `FluidNotify` con gating `canPost` (mantenuto `setOnlyAlertOnce` per `REFINE`), pillola in-app `FluidActivityHost` visibile su tutte le schede fuori mappa (aggiunto `toolbar = {}` a Preferiti e Impostazioni), e centro notifiche completo (`FluidNotificationSettingsPage`, `FluidUpcomingRemindersPage`, `FluidNotificationHealthPage`) su pila `FluidPageHost` multilivello in italiano (D-06, D-08). Suite `ft-f3-full6` + verifica post-rifiniture verde (`app` 534/534 inclusi 13 test Fase 3, `core-routing` 479/479, `lintDebug` 0 err, release 28,07 MB R8, 16 KB ok, `SECRET_HITS=0`). Review indipendenti: GPT-6.2 Sol `xhigh` (4 bloccanti risolti) + Claude Opus 5.5 primario (1 bloccante + 4 rifiniture risolti, **Approvata**).
- **2026-12-08** — **Fase 4 completata e approvata:** aggiornati i widget sulla Home al contratto `engine-widget` 4.0: aggiunti `previewLayout` RemoteViews-safe con `layout_weight="1"` e `includeFontPadding="false"` (`stop_widget_preview.xml`, `routine_widget_preview.xml`) e `previewImage` vettoriali 250×110 dp giorno/notte (`#FFB08AE6` 5,86:1 su scuro), portata la taglia di serie di `RoutineWidget` a 4×2 (`250×110 dp`, ridimensionabile a 2×2), estratti i corpi Glance condivisi `StopWidgetBody` e `RoutineWidgetBody` fra widget reali e vetrina, introdotto il layout `stacked` su 2×2 (con nota breve `"15 min fa"` a 130 dp, adattamento larghezza pastiglia a `fontScale > 1,05`, età sotto la destinazione sul 3×2 e `"bus HH:mm"` su ogni formato compatto della routine, chiudendo `APERTO.md` L212), filtrati sia `FluidTransitApp` sia le sessioni Glance attive con `distinctUntilChangedBy(::widgetAppearanceKey)` (aptica non ridisegna i widget), e aggiunta la vetrina `WidgetsShowcaseScreen` (`FluidWidgetShowcase`, D-05 a 2 colonne già a 600 dp, D-06 italiano, `toolbar = {}`, `FluidBackSwipe.EdgeOnly`). Suite `ft-f4-full7` verde (`app` 544/544 con 10 nuovi test Fase 4, `lintDebug` 0 err, release 28,17 MB R8, 16 KB ok, `SECRET_HITS=0`). Review indipendenti: GPT-6.2 Sol `xhigh` (6 bloccanti + 3 rilievi risolti) + Claude Opus 5.5 primario (**Approvata**).
- **2026-12-08** — **Fase 5 completata e approvata:** completata la migrazione a **Solo PampAI / Aria** (D-01) rimuovendo l'assistente BYOK locale, la gestione chiavi e il permesso `RECORD_AUDIO`. Lato ospite (`TransitToolHostProvider` + `TransitToolBridgeSupport` + `TransitToolCards`): aggiunta la scheda risultati v1 `bus/departures` validata con `ToolCard.validated()` (arrotondamenti `Times.minutesUntil`/`Times.toMinutes`, deep link canonico `fluidtransit://stop/<hex>` senza `?name=`, `live`/`estimated`/`scheduled`, `#RRGGBB`, max 8 righe), implementato `describe()` dry-run senza effetti collaterali sui 9 tool con conferma con blocco TOCTOU del bersaglio (`target_changed`) e rifiuto delle corrispondenze ambigue (`posto_rimuovi`, `routine_modifica`, `routine_rimuovi`), separati i read-only `preferiti_elenco` e `routine_elenco` fuori da `ACTION_TOOLS` (F8.123), aggiunti esiti tipizzati `ToolOutcome` + `ToolExecution` (`stato_dati(aggiorna=true)` onesto, timeout mappa come `UNCERTAIN` non ripetibile con testo coerente e guardia `MapRequest.cancelled`, `ready()` sempre pronto). Lato chiamante (`TransitAriaController`, `TransitAriaPage`, `AriaSettingsSection`, `MapScreen`): `FluidAskAria` sempre montata + singola Perla `FluidAskAriaHome`, pagina contestuale `AiAssistPage` filtrata con `FluidPrivacyScrubber` + redazione civici e luoghi salvati su tutti i campi (incluso `navState.detail`), consenso R3 protetto da revoca in volo (`admitted`), ricreazione Activity (`PendingAriaConsent.id` + `claimConsentLaunch` + `activeConsentId`), `retry(includePage, fallbackPage)`, `Continua in PampAI` solo con `chatId`, e `NotAuthorized` silenzioso su PampAI (F9.11/F9.1b). Suite `ft-f5-full9` verde (`core-ai` 50/50, `app` 554/554, `lintDebug` 0 err, release 29 MB R8, 16 KB ok, `SECRET_HITS=0`). Review indipendenti: GPT-6.2 Sol `xhigh` (8 bloccanti + 2 note risolti) + Claude Opus 5.5 primario (2 residui + 2 rilievi risolti, **Approvata**).
