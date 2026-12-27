// I numeri sono quelli dei log e dei bundle veri di dicembre 2026.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { mkdtempSync, rmSync, symlinkSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { confronta, ESCE_IN_ATTESA, festivo } from './corse-per-giorno.mjs';

const indice = (validFrom, tripsActivePerDay) => ({ validFrom, tripsActivePerDay });

/** Dal 18/12/2026 al 07/01/2027, letti dal bundle a6551741a7664d7c. */
const DAL_18 = [
  28319, 24861, 9068, 28180, 27907, 28115, 24209, 3094, 8824, 8871, 24212,
  24002, 24212, 22404, 4901, 20111, 8865, 24014, 23996, 8865, 27923,
];
const errori = (r) => r.righe.filter((x) => x.startsWith('::error::'));

test('Natale e Santo Stefano non bloccano, nemmeno con l\'indice vecchio di sette giorni', () => {
  const vecchio = indice('2026-12-18', DAL_18.slice(0, 7));
  for (const d of [1, 2, 3, 4]) {
    const r = confronta(vecchio, indice(`2026-12-${18 + d}`, DAL_18.slice(d)));
    assert.deepEqual(errori(r), []);
    assert.equal(r.passato, true);
  }
});

test('con la finestra intera ogni notte delle feste passa, anche dopo notti saltate', () => {
  for (let da = 0; da < 14; da++) {
    for (let a = da; a < 14; a++) {
      const giorno = (n) => new Date(Date.UTC(2026, 11, 18 + n)).toISOString().slice(0, 10);
      const r = confronta(indice(giorno(da), DAL_18.slice(da)), indice(giorno(a), DAL_18.slice(a)));
      assert.equal(r.passato, true, `${giorno(da)} -> ${giorno(a)}: ${errori(r)}`);
    }
  }
});

test('l\'8 dicembre messo in calendario all\'ultimo si nota ma non blocca', () => {
  const vecchio = indice('2026-12-06', [8999, 28117, 27865, 28062, 28079, 28224, 24912]);
  const nuovo = indice('2026-12-07', [25336, 9121, 28168, 28171, 28319, 24875, 9068]);
  const r = confronta(vecchio, nuovo);
  assert.equal(r.passato, true);
  assert.ok(r.righe.some((x) => x.startsWith('::notice::2026-12-08')));
});

test('dopo una festa il giorno normale non si confronta con la festa', () => {
  // Indice di sette giorni che comincia a Natale: il venerdi' dopo e' Capodanno,
  // quello dopo ancora e' normale e nel vecchio indice ha solo Natale accanto.
  const vecchio = indice('2026-12-25', DAL_18.slice(7, 14));
  const r = confronta(vecchio, indice('2027-01-08', [28319, 24861, 9068, 28180, 27907, 28115, 28171]));
  assert.ok(r.righe.some((x) => x.startsWith('2027-01-08: 28319 corse, niente con cui')));
  assert.ok(!errori(r).some((x) => x.includes('2027-01-08')));
});

test('un lunedi\' feriale che si svuota blocca ancora', () => {
  const nuovo = DAL_18.slice(1);
  nuovo[2] = 12000; // lunedi' 21
  const r = confronta(indice('2026-12-18', DAL_18), indice('2026-12-19', nuovo));
  assert.equal(r.passato, false);
  assert.match(errori(r)[0], /2026-12-21 calate del 57%/);
});

test('un giorno a zero blocca sempre, anche se festivo e anche senza confronto', () => {
  const nuovo = DAL_18.slice(1);
  nuovo[6] = 0; // Natale
  assert.equal(confronta(indice('2026-12-18', DAL_18), indice('2026-12-19', nuovo)).passato, false);
  assert.equal(confronta(indice('2026-12-18', DAL_18.slice(0, 7)), indice('2026-12-19', nuovo)).passato, false);
});

test('un raddoppio blocca, una crescita di settembre no', () => {
  const vecchio = indice('2026-09-21', [10000, 10000, 10000, 10000, 10000, 10000, 10000]);
  const con = (n) => confronta(vecchio, indice('2026-09-21', Array(7).fill(n))).passato;
  assert.equal(con(20000), false);
  assert.equal(con(15300), true);
});

test('fuori dalla finestra vecchia si usa lo stesso giorno della settimana', () => {
  const vecchio = indice('2026-11-09', [28117, 27865, 28062, 28079, 28224, 24912, 8999]);
  const dopo = [28117, 27865, 28062, 28079, 28224, 24912, 8999];
  assert.equal(confronta(vecchio, indice('2026-11-16', dopo)).passato, true);
  dopo[0] = 9000;
  assert.equal(confronta(vecchio, indice('2026-11-16', dopo)).passato, false);
});

test('dopo due mesi di fermo non si confronta con un\'altra stagione', () => {
  const vecchio = indice('2026-07-06', Array(7).fill(12000));
  assert.equal(confronta(vecchio, indice('2026-09-14', Array(7).fill(28000))).passato, true);
});

test('un giorno lontano che crolla blocca, invece di diventare il riferimento di domani', () => {
  const nuovo = DAL_18.slice(1);
  nuovo[9] = 1500; // lunedi' 28, era 24.212
  const r = confronta(indice('2026-12-18', DAL_18), indice('2026-12-19', nuovo));
  assert.equal(r.passato, false);
  assert.ok(r.righe.some((x) => /2026-12-28 calate del 93%/.test(x)));
});

test('un giorno rotto gia\' pubblicato si puo\' correggere', () => {
  const rotto = [...DAL_18];
  rotto[10] = 5000; // lunedi' 28
  const r = confronta(indice('2026-12-18', rotto), indice('2026-12-19', DAL_18.slice(1)));
  assert.deepEqual(errori(r), []);
  assert.ok(r.righe.some((x) => x.startsWith('::notice::corse del 2026-12-28 tornate')));
});

test('si corregge anche il giorno accanto a una settimana di vacanza', () => {
  const rotto = [...DAL_18];
  rotto[20] = 14000; // giovedi' 7 gennaio; il 31 dicembre ne ha 22.404
  assert.deepEqual(errori(confronta(indice('2026-12-18', rotto), indice('2026-12-19', DAL_18.slice(1)))), []);
});

test('un calo del 15% spalmato su tutti i giorni blocca', () => {
  const nuovo = DAL_18.slice(1).map((n) => Math.round(n * 0.85));
  const r = confronta(indice('2026-12-18', DAL_18), indice('2026-12-19', nuovo));
  assert.equal(r.passato, false);
  assert.match(errori(r)[0], /calate del 14% su/);
});

test('Natale con una manciata di corse blocca', () => {
  const nuovo = DAL_18.slice(1);
  nuovo[6] = 300;
  assert.equal(confronta(indice('2026-12-18', DAL_18), indice('2026-12-19', nuovo)).passato, false);
});

test('al primo build restano i controlli assoluti', () => {
  assert.equal(confronta(null, indice('2026-12-18', DAL_18)).passato, true);
  assert.equal(confronta(null, indice('2026-12-18', [28000, 0, 28000])).passato, false);
});

test('un indice senza conteggi o senza date non passa in silenzio', () => {
  const buono = indice('2026-12-18', DAL_18);
  assert.equal(confronta(buono, indice('2026-12-19', [])).passato, false);
  assert.equal(confronta(buono, { tripsActivePerDay: DAL_18 }).passato, false);
  assert.equal(confronta({ validFrom: '2026-12-18' }, indice('2026-12-19', DAL_18.slice(1))).passato, false);
});

/** Dal 23/12/2026 al 15/01/2027, dai log del 26/12: il 13 gennaio ha il servizio dell'Epifania. */
const DAL_23 = [
  28115, 24209, 3094, 8824, 8871, 24212, 24002, 24212, 22404, 4901, 20111, 8865,
  24014, 23996, 8865, 27923, 27969, 24608, 9062, 24014, 24016, 9516, 27923, 27969,
];
const PUBBLICATO = indice('2026-12-23', DAL_23.slice(0, 21));
const notte = (n, corse = DAL_23) =>
  indice(new Date(Date.UTC(2026, 11, 23 + n)).toISOString().slice(0, 10), corse.slice(n));

test('il 13 gennaio sbagliato non si pubblica, ma non fa cadere il job ogni notte', () => {
  for (let n = 1; n <= 13; n++) {
    const r = confronta(PUBBLICATO, notte(n));
    assert.equal(r.passato, false, `notte ${n}`);
    assert.equal(r.attesa, true, `notte ${n}`);
    assert.deepEqual(errori(r), [], `notte ${n}`);
    assert.ok(r.righe.some((x) => x.startsWith('::warning::corse del 2027-01-13 calate del 60%')));
  }
});

test('quando gli orari pubblicati coprono meno di una settimana il job torna rosso', () => {
  const r = confronta(PUBBLICATO, notte(14)); // 6 gennaio: la copertura finisce il 12
  assert.equal(r.passato, false);
  assert.equal(r.attesa, false);
  assert.match(errori(r)[0], /2027-01-13/);
});

test('se nei giorni vicini c\'e\' una novita\' che resterebbe ferma, il job e\' rosso', () => {
  const cambiato = [...DAL_23];
  cambiato[5] = 26000; // lunedi' 28, era 24.212
  const r = confronta(PUBBLICATO, notte(3, cambiato));
  assert.equal(r.passato, false);
  assert.equal(r.attesa, false);
});

test('un giorno vicino rotto non aspetta mai, nemmeno insieme a uno lontano', () => {
  const rotto = [...DAL_23];
  rotto[5] = 9000;
  const r = confronta(PUBBLICATO, notte(3, rotto));
  assert.equal(r.attesa, false);
  assert.equal(errori(r).length >= 2, true);
});

test('quando la fonte si corregge si pubblica da se\'', () => {
  const corretto = [...DAL_23];
  corretto[21] = 24012;
  const r = confronta(PUBBLICATO, notte(4, corretto));
  assert.equal(r.passato, true);
  assert.equal(r.attesa, false);
});

test('le feste, comprese Pasqua e Pasquetta', () => {
  for (const d of ['2026-04-05', '2026-04-06', '2027-03-28', '2027-03-29', '2028-04-17',
    '2026-12-25', '2027-01-06', '2026-10-04']) assert.ok(festivo(d), d);
  for (const d of ['2027-03-30', '2026-12-24', '2026-12-31', '2026-12-07']) assert.ok(!festivo(d), d);
});

test('da riga di comando esce con 1 quando blocca, anche da un collegamento', () => {
  const dir = mkdtempSync(join(tmpdir(), 'gate-'));
  try {
    const script = fileURLToPath(new URL('./corse-per-giorno.mjs', import.meta.url));
    const collegato = join(dir, 'gate.mjs');
    symlinkSync(script, collegato);
    const scrivi = (nome, dati) => {
      writeFileSync(join(dir, nome), JSON.stringify(dati));
      return join(dir, nome);
    };
    const vecchio = scrivi('vecchio.json', indice('2026-12-18', DAL_18));
    const sano = scrivi('sano.json', indice('2026-12-19', DAL_18.slice(1)));
    const pubblicato = scrivi('pubblicato.json', PUBBLICATO);
    const epifania = scrivi('epifania.json', notte(3));
    const vuoto = scrivi('vuoto.json', indice('2026-12-19', [24861, 9068, 0]));
    for (const s of [script, collegato]) {
      const esce = (nuovo) => spawnSync(process.execPath, [s, vecchio, nuovo], { encoding: 'utf8' });
      assert.equal(esce(sano).status, 0);
      assert.match(esce(sano).stdout, /2026-12-25: 3094 -> 3094/);
      assert.equal(esce(vuoto).status, 1);
      assert.equal(spawnSync(process.execPath, [s, pubblicato, epifania]).status, ESCE_IN_ATTESA);
    }
  } finally {
    rmSync(dir, { recursive: true });
  }
});
