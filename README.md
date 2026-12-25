# Fluid Transit

L'app per muoversi coi mezzi pubblici in Toscana: una mappa con i bus che si muovono davvero, le
partenze di ogni fermata con il ritardo detto da chi guida e non solo dall'orario di tabella, gli
itinerari con navigazione a bordo (inclusi i Live Update su Android 16), le routine ("esci tra
dodici minuti"), i widget sulla Home e Aria (tramite PampAI) per chiedere di linee, fermate e
percorsi. Dati di Regione Toscana e Autolinee Toscane (CC-BY), rielaborati.

Android, Kotlin e Jetpack Compose sopra il [Fluid Engine 4.0](engine/) (il design system condiviso
delle app Pampa), mappa con MapLibre (`engine-map`), layout adattivo a colonne per tablet con
barra fluttuante in basso. Si distribuisce dal Pampa Store, non dal Play Store.

## Struttura

| cartella | cosa c'e' |
|---|---|
| `app/` | l'app Android: schermate adattive, mappa, widget Glance e vetrina, navigazione Live Update, Account Pampa, segnalazioni e diagnostica locale |
| `core-routing/` | formato degli orari (`.ftb`), lettore, motore degli itinerari: Kotlin/JVM puro |
| `core-ai/` | il ponte verso PampAI / Aria: i 27 strumenti dei trasporti, la scheda `bus/departures` e le conferme dry-run |
| `tools/bundler/` | costruisce il bundle degli orari dal GTFS, ogni notte in CI |
| `worker/` | il proxy realtime su Cloudflare |
| `engine/` | il Fluid Engine 4.0, submodule (21 moduli, due solo per le prove) |

`CLAUDE.md` raccoglie i vincoli che non si ricavano dal codice e `APERTO.md` quello che e' osservato e
ancora aperto.

## Compilare

```bash
git clone --recurse-submodules https://github.com/Casual76/Fluid-transit.git
cd Fluid-transit
./gradlew :core-routing:test :core-ai:testDebugUnitTest :app:testDebugUnitTest :app:assembleDebug
```

Senza `keystore.properties` e senza `app/google-services.json` la build riesce lo stesso, solo non
firmata e senza Crashlytics. Il Worker si prova con `cd worker && npm test`.

## Licenza

Fluid Transit e' software libero: si distribuisce sotto la **GNU General Public License, versione 3**
(testo completo in [`LICENSE`](LICENSE)). Il repository e' pubblico, e **chi riceve l'APK ha diritto ai
sorgenti**: sono questo repository, <https://github.com/Casual76/Fluid-transit>, all'etichetta della
versione che ha installato. Si possono leggere, modificare e ridistribuire alle condizioni della
GPL-3.0, con la stessa licenza.

**Perche' GPL-3.0.** Dalla versione 3.0 il Fluid Engine contiene codice di
[LibrePods](https://github.com/librepods-org/librepods), GPL-3.0: il comportamento dei pulsanti e delle
pagine non e' piu' riscritto, e' portato. Un'app che distribuisce l'engine e' un'opera derivata, e va
distribuita con la stessa licenza (fino alla 1.3.2 Fluid Transit era Apache-2.0; quelle versioni
restano disponibili con la licenza con cui sono uscite). Vale per tutte le app Pampa che usano l'engine.

Le opere di altri che l'APK porta con se' (il vetro di Kyant, Apache-2.0; i caratteri Inter, SIL OFL
1.1; LibrePods; MapLibre, BSD-2-Clause) sono elencate in fondo a **Impostazioni**, sotto "Licenze e crediti", con gli
avvisi che le loro licenze chiedono; i testi sono in [`engine/LICENSES/`](engine/LICENSES).

I **dati** non sono sotto la GPL: gli orari e le posizioni sono di Regione Toscana e Autolinee Toscane
(CC-BY), la mappa e' di OpenStreetMap, servita da OpenFreeMap (ODbL), e la foto aerea del 2013 e' di
AGEA, pubblicata da Regione Toscana; le attribuzioni si vedono sulla mappa e in Impostazioni. Crashlytics, che e' proprietario, entra nella build solo se esiste
`app/google-services.json`, che non e' nel repository: la build che si ricostruisce da questi
sorgenti ne e' libera.
