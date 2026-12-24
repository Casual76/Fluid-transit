# Uscita della 2.0.0

**Bozza del 24/12/2026.** Nome: Fluid Transit 2.0.0. Codice: `versionCode = 12`.
La versione pubblicata adesso è la 1.4.2 (`versionCode = 11`).
Niente si pubblica e niente si installa prima del sì scritto di Alessio.

## Note di versione (per il Pampa Store)

> Fluid Transit 2.0 ha una grafica tutta nuova e parla con le altre app Pampa.
>
> - **Vetro nuovo ovunque:** barra in alto, schede in basso, pannelli e menu si leggono meglio sopra la mappa, anche col testo grande. Nuove icone e pastiglie delle linee più leggibili.
> - **In viaggio:** su Android 16 il percorso resta nella barra di stato, con i cambi segnati. Nell'app una pillola ti riporta al viaggio da ogni scheda.
> - **Account Pampa:** fermate, linee, luoghi e routine si sincronizzano fra i tuoi dispositivi, cifrati. Puoi creare e ripristinare un backup.
> - **Aria:** l'assistente è quello di PampAI. Dalla mappa chiedi fermate, orari e percorsi, senza più chiavi da inserire: quelle che avevi salvato si cancellano dal telefono. In PampAI i prossimi bus arrivano anche come scheda delle partenze.
> - **Widget rifatti:** leggibili anche piccoli, con l'anteprima nella scelta dei widget.
> - **Nelle Impostazioni:** centro notifiche e «Segnala un problema». Tema e icona possono seguire quelli scelti in Pampa Store.
>
> Sincronizzazione e backup richiedono il nuovo Pampa Store. Aria richiede il nuovo PampAI. Senza, mappa, orari e percorsi funzionano come sempre.

## Occhiata di 5 minuti sul telefono

Il modo di calcolare gli orari non è cambiato rispetto alla 1.4.2: qui si guarda che si leggano bene.

**Mappa (2 minuti)**

1. Apri l'app sulla mappa. Le strade, le linee colorate e i bus si vedono, i nomi sono in italiano.
2. Sposta e ingrandisci la mappa: è fluida, e la barra in alto si legge sia sul chiaro sia sullo scuro.
3. Tocca il mirino: va dove sei. Tocca un bus: si apre la sua corsa.
4. Apri «Qui intorno» e trascina il pannello su e giù partendo da una riga.

**Barre (1 minuto)**

5. Passa per tutte e quattro le schede, avanti e indietro, veloce. Le barre non restano mai vuote.
6. Scorri forte in Impostazioni, passa a Preferiti e **non toccare niente**: il vetro di card e tasti c'è subito.
7. Apri «Stato dei dati» e torna indietro col gesto dal bordo.

**Orari (1 minuto)**

8. Apri una fermata che conosci: minuti, colore (verde, ambra, rosso) e «dal bus» o «orario da tabella» tornano con la realtà.
9. Cerca un percorso e aprilo: gli orari sono gli stessi della fermata.

**Il resto (1 minuto)**

10. In Impostazioni c'è la riga Account Pampa. Con lo Store vecchio deve dire che va aggiornato.
11. Tocca la Perla di Aria: con il PampAI vecchio deve dire che va aggiornato.
12. Sulla Home ci sono ancora l'icona dell'app e il widget, e il widget mostra le partenze. L'icona è il punto da guardare di più: dalla 2.0.0 è fatta in un altro modo, e qualche launcher all'aggiornamento potrebbe toglierla dalla Home. In quel caso è ancora nell'elenco delle app.

Se qualcosa non torna, basta il numero del punto e uno screenshot.

## Quando si pubblica

- La versione è `2.0.0` ovunque, senza suffissi: `versionName`, tag `stable-fluid-transit-v2.0.0`, file `fluid-transit-2.0.0.apk`.
- In `manifest.json` si aggiornano **tutti e due** i canali, `stable` e `beta`, con gli stessi valori. Se `beta` resta alla 1.4.2, chi lo segue non riceve niente.
- La 1.4.2 va in `history`. L'icona (`iconUrl`) è già pronta. Lo SHA-256 lo aggiunge il publisher.
- Il merge della PR #1 mette in linea il manifest: si fa solo dopo il sì di Alessio.
