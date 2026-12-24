# I dati della 1.4.2

Qui dentro c'e' quello che la **1.4.2 pubblicata** lascia sul telefono, scritto dal suo codice: preferiti, posti,
routine e sveglie, ricerche, mappa, impostazioni, manifest in cache, widget e assistente vecchio. I valori sono inventati.
`attesi.txt` e' quello che la 1.4.2 stessa ci rileggeva. Li apre `Aggiornamento142Test`.

**Per rifarli:** in un worktree del tag `stable-fluid-transit-v1.4.2`, col suo `engine/`:

1. copiare `Genera142Test.kt.txt` in `app/src/testDebug/kotlin/dev/antigravity/fluidtransit/Genera142Test.kt`;
2. in `app/build.gradle.kts` aggiungere `testDebugImplementation("org.robolectric:robolectric:4.17")` e
   `unitTests.isIncludeAndroidResources = true`;
3. lanciare `:app:testDebugUnitTest --tests "*Genera142Test"` con la variabile `DATI_142` che dice dove scrivere.

Gli orari, i luoghi e le tile non ci sono: li leggono classi che dalla 1.4.2 non sono cambiate di una riga.
