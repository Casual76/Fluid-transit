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

## Che cosa resta fuori

La nuova sincronizzazione (`t3/fluid-transit-2.0.2-sincronizzazione`): riguarda
solo chi ha un account, ancora chiuso al pubblico, e la rilettura ha trovato
otto casi da chiudere. Si riprende col disegno del cambio di account.

## Note di versione (per il Pampa Store)

> Quando gli orari finiscono, l'app lo dice invece di rispondere che non ci
> sono bus. Le routine e i viaggi sono più affidabili, e l'app conferma solo
> quello che ha salvato davvero.
