# Uscita della 2.0.0

**Bozza del 25/12/2026.** Nome: Fluid Transit 2.0.0. Codice: `versionCode = 13`
(la 12 è delle build di prova, che hanno lo stesso nome).
La versione pubblicata adesso è la 1.4.2 (`versionCode = 11`).
Niente si pubblica e niente si installa prima del sì scritto di Alessio.

## Note di versione (per il Pampa Store)

> Fluid Transit 2.0 ha una grafica tutta nuova e parla con le altre app Pampa.
>
> - **Vetro nuovo ovunque:** barra in alto, schede in basso, pannelli e menu si leggono meglio sopra la mappa, anche col testo grande. Nuove icone e pastiglie delle linee più leggibili.
> - **In viaggio:** su Android 16 il percorso resta nella barra di stato, con i cambi segnati. Nell'app una pillola ti riporta al viaggio da ogni scheda.
> - **Aria:** l'assistente è quello di PampAI. Dalla mappa chiedi fermate, orari e percorsi, senza più chiavi da inserire: quelle che avevi salvato si cancellano dal telefono. In PampAI i prossimi bus arrivano anche come scheda delle partenze.
> - **Widget rifatti:** leggibili anche piccoli, con l'anteprima nella scelta dei widget.
> - **Nelle Impostazioni:** centro notifiche e «Segnala un problema». Il tema può seguire quello scelto in Pampa Store.
>
> Aria richiede il nuovo PampAI. Senza, mappa, orari e percorsi funzionano come sempre.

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

10. In Impostazioni, in cima: se sei dentro l'Account Pampa c'è la riga col tuo nome. Se sei fuori e lo Store nuovo tiene l'account chiuso, la sezione non c'è proprio.
11. Tocca la Perla di Aria: con il PampAI vecchio deve dire che va aggiornato.
12. Sulla Home ci sono ancora l'icona dell'app e il widget, e il widget mostra le partenze. Se prima avevi una 2.0.0 di prova l'icona può mancare: è ancora nell'elenco delle app, basta rimetterla.

Se qualcosa non torna, basta il numero del punto e uno screenshot.

## Quando si pubblica

- La versione è `2.0.0` ovunque, senza suffissi: `versionName`, tag `stable-fluid-transit-v2.0.0`, file `fluid-transit-2.0.0.apk`.
- L'APK firmato si costruisce **senza** `app/google-services.json`: con quel file Crashlytics rientra da solo, e porta librerie Google non libere in un'app GPL. La 1.4.2 pubblicata ce le ha. Prima di consegnare si controlla che nell'APK non ci siano `com.google.firebase` né `com.google.android.gms`.
- In `manifest.json` si aggiornano **tutti e due** i canali, `stable` e `beta`, con gli stessi valori. Se `beta` resta alla 1.4.2, chi lo segue non riceve niente.
- La 1.4.2 va in `history`. L'icona (`iconUrl`) è già pronta. Lo SHA-256 lo aggiunge il publisher.
- L'Account Pampa non si nomina: né nelle note, né in `manifest.json`, né nella schermata di benvenuto. Per il pubblico parte chiuso.
- **Prima il merge, poi il publisher.** Nel manifest del ramo ci sono già l'icona e le note vecchie con gli accenti a posto; il publisher parte da quello che trova su `main` e conserva la cronologia così com'è (controllato nel suo codice il 25/12). Al contrario, il merge andrebbe in conflitto sul manifest.
- Il merge della PR #1 mette in linea il manifest: si fa solo dopo il sì di Alessio.
