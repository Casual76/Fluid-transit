# Uscita della 2.0.1

**Bozza del 25/12/2026.** Nome: Fluid Transit 2.0.1. Codice: `versionCode = 14`.
Engine: Fluid Engine 4.0.1, tag `engine-4.0.1` (`9d7dfcf2`).
La versione pubblicata adesso è la 2.0.0 (`versionCode = 13`), con la 4.0.0.
Niente si pubblica e niente si installa prima del sì scritto di Alessio.

## Che cosa corregge

Il primo e il sesto punto riguardano **tutti**, il quarto chi cambia telefono.
Gli altri riguardano solo chi è entrato con l'Account Pampa, che per il pubblico
è ancora chiuso: vanno fuori prima di aprirlo.

1. **Archivi che non si leggono.** Se fermate e linee preferite, posti o routine non si leggevano, anche solo per un attimo, l'app li credeva vuoti e la prima modifica li riscriveva. Ora se la lettura non riesce non scrive e riprova; se il file è rovinato ne tiene una copia (`.rotto`) prima di riscriverlo; se è rovinata una voce sola, tiene le altre. Nessuno l'ha segnalato: trovato rileggendo il codice.
2. **Preferiti svuotati.** Se il registro della sincronizzazione si rovinava e Android lo rifaceva vuoto, l'app copiava quel vuoto su fermate, linee, posti e routine. Ora toglie solo ciò che risulta tolto, e gli elementi mai spediti rientrano nel registro.
3. **Sincronizzazione ferma oltre 40 elementi.** Il server accetta 40 modifiche per invio e l'app ne mandava fino a 100. Ora ne manda 40 alla volta. Chi è già fermo si sblocca solo con la correzione dell'engine (R39.6).
4. **Telefono nuovo.** Android copiava tutti i file dell'app, compresa la copia dell'account. Ora passano solo fermate, linee, posti, routine, aspetto e le scelte di mappa, viaggio e aggiornamenti. Prima, orari e luoghi superavano da soli i 25 MB che il backup di Google accetta, quindi quel backup non salvava niente; dedotto dalle regole di Google e dalle dimensioni dei file, non visto su un telefono. A Google si manda solo da un telefono col blocco schermo, cioè cifrato; via cavo sempre.
5. **Telefono perso.** L'uscita chiesta da lontano lasciava le ricerche recenti, l'ultima inquadratura e le tessere della mappa, e la fermata del widget. Ora se ne vanno. Se un archivio non si svuota l'uscita resta in sospeso e l'engine la riprova; una traccia che non si cancella ci riprova da sola al prossimo avvio, senza toccare i preferiti messi nel frattempo e senza far ripartire le schermate. Quel secondo giro toglie però di nuovo ricerche recenti, inquadratura e fermata del widget, anche se sono di dopo.
   **Anche con l'app aperta.** Provandola sull'emulatore il 26/12, i file erano vuoti ma la ricerca mostrava ancora l'ultima fermata cercata, e la mappa restava su quel punto finché non si chiudeva l'app. Ora tutte le schermate ripartono da zero: quella davanti, quelle sotto, quelle in secondo piano e quelle che Android aveva conservato chiudendo l'app. Si fermano anche il viaggio in corso e l'ultima domanda ad Aria, e si dimentica un indirizzo toccato e non ancora aperto. È l'ultimo passo, a pulizia finita.
6. **App che si chiude a ogni apertura.** Con il file delle impostazioni rovinato (basta uno spegnimento mentre si scrive) l'app non si apriva più. La correzione è dell'engine 4.0.1.

## Note di versione (per il Pampa Store)

L'account non si nomina finché è chiuso al pubblico.

> Fermate, linee, posti e routine non si perdono più quando il telefono non riesce a leggerli: se una voce si rovina, le altre restano.
> Passando a un telefono nuovo, il backup di Google adesso li porta con sé, se hai il blocco schermo.
> E se si rovina il file delle impostazioni, l'app si apre lo stesso.

La seconda frase si tiene solo dopo averla vista: finora c'è la prova sulle
regole (`PassaggioDiTelefonoTest`), non un backup vero. La prova è l'ultima dell'elenco qui sotto.

## Da provare prima del sì (sul PC, con l'APK di prova)

- **Uscita da remoto con l'app davanti**, una fermata aperta e una ricerca fatta: i Recenti sono vuoti, la mappa torna alla Toscana, l'app non si chiude. Lo stesso con l'app in secondo piano.
- **Il dito sulla mappa**, prima e dopo l'uscita. Il 26/12 non si è potuto vedere: senza accelerazione l'emulatore impiegava 5-20 secondi a fotogramma.
- **Backup**: con `bmgr` e il trasporto locale, salvare, disinstallare, reinstallare e ritrovare la stella.

## Noto e lasciato com'è

- Se l'uscita da remoto arriva mentre una sveglia sta calcolando l'avviso di una routine, quell'avviso può comparire lo stesso, una volta, e nel ricordo delle sveglie resta il percorso di quella routine. Sono pochi secondi al giorno; la 2.0.2 lo corregge.

## Quando si pubblica

Come per la 2.0.0 (`docs/uscita-2.0.0.md`, «Quando si pubblica»), con
`2.0.1` nel nome, nel tag e nel file. La 2.0.0 va in `history`.
