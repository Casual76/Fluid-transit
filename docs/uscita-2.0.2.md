# Uscita della 2.0.2

**Bozza del 26/12/2026.** Nome: Fluid Transit 2.0.2. Codice: `versionCode = 15`.
Esce dopo la 2.0.1 e **prima del 12 gennaio 2027**: gli orari pubblicati
finiscono quel giorno. Niente si pubblica e niente si installa prima del sì
scritto di Alessio.

## Che cosa corregge

1. **Orari scaduti.** Dal giorno dopo l'ultimo coperto l'app diceva «nessun bus». Ora dice che gli orari mancano e fino a quando ci sono, in tabelloni, itinerari, routine, widget, stato dei dati e assistente. Una routine avvisa una volta sola e riparte quando arrivano quelli nuovi.
2. **Corse cancellate e giorni di festa.** Una corsa cancellata oggi non lo è più anche domani, e una routine non propone il bus del giorno dopo.
3. **Viaggi.** Il dettaglio resta sul viaggio scelto; lo scambio funziona senza posizione; al ritorno nell'app si riparte da dove si è; l'orario confermato non cambia giorno; se il bus salta la fermata, tutte le indicazioni dicono dove scendere.
4. **Conferme.** «Routine creata», «Fermata rimossa» e simili solo se il salvataggio è riuscito; se no, «Non salvato».
5. **Sveglie delle routine.** Una routine tolta o in pausa non avvisa più a calcolo finito; una lettura fallita non le spegne; se è spento solo il loro canale, l'app lo dice.
6. **Primo scaricamento.** Se si interrompe riparte quando torna la rete, e sui dati mobili chiede prima.
7. **Widget.** Le fermate con lo stesso nome si distinguono dalle linee, e la linea toccata è quella giusta anche mentre gli orari cambiano.
8. **Uscita da remoto con l'app aperta.** Visto sull'emulatore il 26/12 provando la 2.0.1: i file erano già vuoti, ma la ricerca mostrava ancora l'ultima fermata cercata e la mappa restava su quel punto, finché non si chiudeva l'app. Ora le schermate ripartono da zero, anche se Android nel frattempo aveva chiuso l'app e conservato la schermata; il viaggio in corso si ferma e l'ultima domanda ad Aria sparisce. Riguarda solo chi ha già un account.

## Che cosa aggiunge (scelto da Alessio il 26/12/2026)

9. **Il ritardo in cifre nel widget piccolo.** «+15» sotto la destinazione, con la stessa soglia che cambia il colore (cinque minuti). Prima lo diceva solo il colore.
10. **Salva un punto sulla mappa.** Nella ricerca e in Preferiti («Aggiungi un posto»). Il segno sta fermo al centro e la mappa si muove sotto. Il tieni-premuto resta.
11. **Luoghi dell'Account Pampa.** Nel modulo «Salva come» c'è «Anche nell'Account Pampa»: chiede il permesso a Pampa Store, sposta un nome già usato invece di farne un secondo e dice se è riuscito. I luoghi dell'account si vedono sulla mappa anche se qui ce n'è un altro con lo stesso nome da un'altra parte. Con l'account chiuso al pubblico tutto questo non si vede.
12. **Testo grande nella scheda di un luogo.** Al 200% «Salva come» poteva chiudere l'app, e «Portami qui» e «Lavoro» si spezzavano a metà parola. Il modulo scorre e i tasti vanno in colonna. Il difetto di partenza è nel campo di testo dell'engine, segnalato il 26/12.

Deciso di no: un avviso sulla mappa prima che finiscano gli orari. L'icona nuova aspetta la prima versione con novità visibili.

## Che cosa resta fuori

La nuova sincronizzazione (`t3/fluid-transit-2.0.2-sincronizzazione`): riguarda
solo chi ha un account, ancora chiuso al pubblico, e la rilettura ha trovato
otto casi da chiudere. Si riprende col disegno del cambio di account.

## Note di versione (per il Pampa Store)

> Quando gli orari finiscono, l'app lo dice invece di rispondere che non ci
> sono bus. Le routine e i viaggi sono più affidabili, e l'app conferma solo
> quello che ha salvato davvero.
> Puoi salvare un punto qualsiasi della mappa, anche senza indirizzo, e il
> widget piccolo dice di quanti minuti è in ritardo il bus.

L'account non si nomina nelle note finché è chiuso al pubblico.

## Noto e lasciato com'è

- Se il telefono ruota nel secondo in cui Pampa Store risponde, il posto resta salvato ma l'avviso «Salvato anche nell'Account Pampa» non si vede.
- «Aggiungi un posto» dai Preferiti, senza orari scaricati, apre la scelta del punto quando gli orari arrivano, come le altre richieste alla mappa.

## Da guardare sull'emulatore

- «Salva un punto sulla mappa» in verticale, in orizzontale e col testo al 200%: la punta del segno deve stare sul punto salvato, e il pannello non deve coprirla.
- Il widget piccolo con un bus in ritardo.
- Uscita da remoto con la mappa davanti, una scheda aperta e una ricerca fatta: la mappa torna alla Toscana, i Recenti sono vuoti e il dito la sposta ancora. Il trascinamento non si è potuto vedere il 26/12, perché senza accelerazione l'emulatore impiegava 5-20 secondi a fotogramma.
- Elenco delle partenze in finestra divisa col testo al 200%, e un viaggio in corso con l'app chiusa a forza.
