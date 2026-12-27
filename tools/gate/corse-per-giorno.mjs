// Gate 3 del bundle orari: le corse di ogni giorno, contro il build precedente.
//
// Intercetta "il feed e' valido ma lunedi' ha zero corse". Sta in un file
// suo, e non nel workflow, perche' sul calendario ha sbagliato tre volte e
// nel workflow non lo poteva provare nessun test.
//
// La regola: si confronta la STESSA DATA. Fino a dicembre 2026 l'indice
// portava solo i primi sette giorni, e quelli fuori dalla finestra vecchia si
// confrontavano con lo stesso giorno della settimana prima. Il 19/12 il gate
// ha messo Natale accanto a un venerdi' di scuola (28.319 -> 3.094, -89%) e ha
// bloccato un feed sano; avrebbe continuato fino all'Epifania. Adesso
// l'indice porta tutta la finestra, quindi la data giusta quasi sempre c'e'.
//
// Ma la stessa data non basta: l'origine mette in calendario le feste anche
// all'ultimo. L'8 dicembre valeva ancora 27.865 corse nel feed del 6 ed e'
// passato a 9.121 in quello del 7. Per questo un giorno festivo puo' calare o
// risalire quanto vuole — lo si dice, non si blocca — purche' non sia vuoto.

import { readFileSync, realpathSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

/** Sotto: un giorno che si svuota e' un guasto. Sopra: un giorno che si riempie e' settembre. */
const MAX_CALO = -20;
const MAX_CRESCITA = 80;

/**
 * I giorni vicini, quelli che chi apre l'app guarda adesso. I piu' lontani
 * l'origine li ritocca ancora, e bloccarli alla stessa soglia terrebbe ferma
 * ogni notte fino a quella data: si controllano, ma con [MAX_CALO_LONTANO].
 * Non controllarli affatto era peggio: il giorno rotto si pubblicava, il
 * giorno dopo diventava il riferimento, e a essere respinta era la correzione.
 */
const GIORNI_VICINI = 7;

/** Vale anche per un giorno senza stessa data, confrontato con un'altra settimana. */
const MAX_CALO_LONTANO = -50;

/**
 * Le corse di tutti i giorni confrontabili insieme. Serve contro il calo
 * spalmato: -15% ogni giorno sta sotto la soglia di ciascuno.
 */
const MAX_CALO_TOTALE = -10;
const MIN_GIORNI_TOTALE = 2;

/**
 * Nessun giorno scende sotto il 5% del piu' pieno. Il minimo vero e' Natale,
 * 3.094 corse su 28.319, cioe' l'11%.
 */
const MIN_QUOTA = 0.05;

/**
 * Un giorno che cresce troppo rispetto a ieri si accetta se supera di poco
 * quello della settimana prima: largo quanto basta alle vacanze (dal 31/12 al
 * 7/1 sono +24%), stretto quanto serve a fermare un raddoppio.
 */
const MAX_RITORNO = 50;

/** Oltre, lo stesso giorno della settimana e' di un'altra stagione: non dice piu' niente. */
const MAX_DISTANZA = 60;

/**
 * Quando un giorno lontano e' rotto ma non c'e' ancora fretta.
 *
 * Il 24/12/2026 l'origine ha dato al 13 gennaio il servizio dell'Epifania: il
 * gate ha fatto bene a tenersi gli orari del giorno prima, ma ogni notte
 * finiva in rosso e GitHub mandava una mail, per un guasto della fonte a tre
 * settimane di distanza e con tutti gli altri giorni identici. Una mail che
 * arriva ogni giorno senza niente da fare e' una mail che non si apre piu'.
 *
 * Finche' gli orari pubblicati coprono ancora una settimana e i giorni vicini
 * sono gli stessi, si aspetta senza fallire. Appena la scorta scende, o nei
 * giorni vicini c'e' qualcosa di nuovo che resterebbe fermo, si torna rossi.
 */
const SCORTA_GIORNI = 7;
const MAX_NOVITA_VICINA = 5;

/** Codice d'uscita di «non si pubblica, ma non c'e' niente da fare stanotte». */
export const ESCE_IN_ATTESA = 3;

const GIORNO_MS = 86_400_000;
const giornoDa = (iso) => Date.parse(`${iso}T00:00:00Z`) / GIORNO_MS;
const isoDa = (giorno) => new Date(giorno * GIORNO_MS).toISOString().slice(0, 10);

/** Le feste nazionali a data fissa. San Francesco (4 ottobre) lo e' di nuovo dal 2026. */
const FISSE = new Set([
  '01-01', '01-06', '04-25', '05-01', '06-02', '08-15',
  '10-04', '11-01', '12-08', '12-25', '12-26',
]);

/** La domenica di Pasqua (algoritmo gregoriano anonimo), come numero di giorno. */
function pasqua(anno) {
  const a = anno % 19;
  const b = Math.floor(anno / 100);
  const c = anno % 100;
  const d = Math.floor(b / 4);
  const e = b % 4;
  const g = Math.floor((8 * b + 13) / 25);
  const h = (19 * a + b - d - g + 15) % 30;
  const i = Math.floor(c / 4);
  const k = c % 4;
  const l = (32 + 2 * e + 2 * i - h - k) % 7;
  const m = Math.floor((a + 11 * h + 22 * l) / 451);
  const mese = Math.floor((h + l - 7 * m + 114) / 31);
  const giorno = ((h + l - 7 * m + 114) % 31) + 1;
  return Date.UTC(anno, mese - 1, giorno) / GIORNO_MS;
}

export function festivo(iso) {
  if (FISSE.has(iso.slice(5))) return true;
  const domenica = pasqua(Number(iso.slice(0, 4)));
  const giorno = giornoDa(iso);
  return giorno === domenica || giorno === domenica + 1;
}

const calo = (corse, prima) => Math.trunc(((corse - prima) * 100) / prima);

/**
 * Lo stesso giorno della settimana, il piu' vicino prima di [giorno] che non
 * sia festivo: `null` se l'indice vecchio non ne ha.
 */
function settimanaPrima(vecchioDa, vecchie, giorno) {
  for (let g = giorno - 7; g >= vecchioDa && giorno - g <= MAX_DISTANZA; g -= 7) {
    const corse = vecchie[g - vecchioDa];
    if (corse > 0 && !festivo(isoDa(g))) return { data: isoDa(g), corse };
  }
  return null;
}

/**
 * Confronta due indici. Ritorna le righe da scrivere nel log, se il gate e'
 * passato, e se il rosso puo' aspettare ([SCORTA_GIORNI]). Senza [vecchio], al
 * primo build, restano i controlli assoluti.
 */
export function confronta(vecchio, nuovo) {
  const righe = [];
  let passato = true;
  let urgente = false;
  const errore = (testo, giorno = 0) => {
    righe.push(`::error::${testo}`);
    passato = false;
    if (giorno < GIORNI_VICINI) urgente = true;
  };

  const vecchioDa = vecchio ? giornoDa(vecchio.validFrom) : 0;
  const nuovoDa = giornoDa(nuovo.validFrom);
  const vecchie = vecchio?.tripsActivePerDay ?? [];
  const nuove = nuovo.tripsActivePerDay ?? [];
  righe.push(vecchio
    ? `finestre: ${vecchio.validFrom} -> ${nuovo.validFrom} (${nuovoDa - vecchioDa} giorni)`
    : `finestra: dal ${nuovo.validFrom}, niente build precedente`);
  // NaN compreso: senza date o senza conteggi il gate non avrebbe guardato
  // niente, e "niente da dire" non deve passare per "va tutto bene".
  if (!Number.isInteger(vecchioDa) || !Number.isInteger(nuovoDa) || nuove.length === 0) {
    errore('indice senza date o senza corse per giorno: confronto impossibile');
    return { righe, passato, attesa: false };
  }

  if (vecchio && vecchie.length === 0) {
    errore('il build precedente non dice le corse per giorno: confronto impossibile');
  }

  const minimo = Math.max(...nuove) * MIN_QUOTA;
  const comuni = { giorni: 0, prima: 0, dopo: 0 };
  let novitaVicina = false;
  nuove.forEach((corse, d) => {
    const data = isoDa(nuovoDa + d);
    if (!(corse > 0) || corse < minimo) {
      errore(`${data}: ${corse} corse, meno del ${MIN_QUOTA * 100}% del giorno piu' pieno`, d);
      return;
    }
    const festa = festivo(data);
    const stessa = vecchie[nuovoDa + d - vecchioDa];
    const settimana = festa ? null : settimanaPrima(vecchioDa, vecchie, nuovoDa + d);

    if (!(stessa > 0)) {
      if (settimana === null) {
        righe.push(`${data}: ${corse} corse, ${festa ? 'festivo, ' : ''}niente con cui confrontarle`);
        return;
      }
      // Un'altra settimana puo' essere un'altra stagione: solo il crollo conta.
      const delta = calo(corse, settimana.corse);
      righe.push(`${data}: ${settimana.corse} -> ${corse} (${delta}%) (contro ${settimana.data})`);
      if (delta < MAX_CALO_LONTANO) {
        errore(`corse del ${data} calate del ${-delta}% rispetto al ${settimana.data}`, d);
      }
      return;
    }

    const delta = calo(corse, stessa);
    if (d < GIORNI_VICINI && Math.abs(delta) > MAX_NOVITA_VICINA) novitaVicina = true;
    const maxCalo = d < GIORNI_VICINI ? MAX_CALO : MAX_CALO_LONTANO;
    righe.push(`${data}: ${stessa} -> ${corse} (${delta}%)`);
    if (festa) {
      if (delta < MAX_CALO || delta > MAX_CRESCITA) {
        righe.push(`::notice::${data} e' festivo: l'origine ha cambiato il servizio del ${delta}%`);
      }
      return;
    }
    if (delta > MAX_CRESCITA) {
      // Se la settimana prima era gia' cosi', il giorno sbagliato era quello
      // pubblicato: questa e' la correzione, non un raddoppio.
      if (settimana !== null && calo(corse, settimana.corse) <= MAX_RITORNO) {
        righe.push(`::notice::corse del ${data} tornate come il ${settimana.data}`);
      } else {
        errore(`corse del ${data} cresciute del ${delta}%: oltre l'${MAX_CRESCITA}% in piu'`, d);
      }
      return;
    }
    comuni.giorni += 1;
    comuni.prima += stessa;
    comuni.dopo += corse;
    if (delta < maxCalo) {
      errore(`corse del ${data} calate del ${-delta}%: oltre il ${-maxCalo}% in meno`, d);
    } else if (delta < MAX_CALO) {
      righe.push(`::notice::corse del ${data} calate del ${-delta}%: e' lontano, ma vale un'occhiata`);
    }
  });

  if (comuni.giorni >= MIN_GIORNI_TOTALE) {
    const delta = calo(comuni.dopo, comuni.prima);
    righe.push(`insieme, ${comuni.giorni} giorni feriali: ${comuni.prima} -> ${comuni.dopo} (${delta}%)`);
    if (delta < MAX_CALO_TOTALE) {
      errore(`corse calate del ${-delta}% su ${comuni.giorni} giorni: oltre il ${-MAX_CALO_TOTALE}% in meno`);
    }
  }

  const scorta = vecchioDa + vecchie.length - 1 - nuovoDa;
  const attesa = !passato && !urgente && !novitaVicina && scorta >= SCORTA_GIORNI;
  if (attesa) {
    righe.push(`::warning::giorni lontani sospetti: restano gli orari pubblicati, validi fino al ${isoDa(nuovoDa + scorta)}`);
  }
  // In attesa l'errore non e' un errore: nel log resta scritto, ma il job non cade.
  return { righe: attesa ? righe.map((r) => r.replace(/^::error::/, '::warning::')) : righe, passato, attesa };
}

// `realpath`, perche' Node risolve i collegamenti simbolici nell'URL del modulo
// e non in argv: col confronto diretto, da un percorso collegato lo script non
// controllava niente e usciva con zero, cioe' "tutto bene".
if (process.argv[1] && realpathSync(process.argv[1]) === fileURLToPath(import.meta.url)) {
  // Un solo argomento: primo build, niente con cui confrontare.
  const indici = process.argv.slice(2).map((f) => JSON.parse(readFileSync(f, 'utf8')));
  const nuovo = indici.pop();
  const [vecchio = null] = indici;
  const { righe, passato, attesa } = confronta(vecchio, nuovo);
  console.log(righe.join('\n'));
  process.exitCode = passato ? 0 : attesa ? ESCE_IN_ATTESA : 1;
}
