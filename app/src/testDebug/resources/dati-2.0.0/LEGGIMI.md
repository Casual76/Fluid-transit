# I dati della 2.0.0

Quello che la **2.0.0 pubblicata** lascia sul telefono, scritto dal suo codice. I valori sono inventati e uguali a quelli
di `dati-1.4.2`; `attesi.txt` e' cio' che la 2.0.0 stessa ci rileggeva. `conto/` e' la parte di chi e' dentro con
l'account: i tre archivi e il file del proprietario. Li aprono `Aggiornamento200Test` e `Fase6SyncAccountBackupTest`.

**Per rifarli:** in un worktree del tag `stable-fluid-transit-v2.0.0`, col suo `engine/`:

1. copiare `Genera200Test.kt.txt` in `app/src/testDebug/kotlin/dev/antigravity/fluidtransit/Genera200Test.kt`;
2. incollare `GeneraConto200.kt.txt` in fondo alla classe `Fase6SyncAccountBackupTest`;
3. lanciare `:app:testDebugUnitTest` su quelle due classi con la variabile `DATI_200` che dice dove scrivere.
