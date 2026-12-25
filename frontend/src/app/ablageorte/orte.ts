import type { Schluessel } from '../../sprachen/sprachen';
import type { components } from '../api/beschreibung';

export type Ort = components['schemas']['Ort'];
export type Ortsart = Ort['art'];

/** In der Reihenfolge, in der sie zur Wahl stehen, von außen nach innen. */
export const ARTEN: Record<Ortsart, Schluessel> = {
  ORT: 'ort.art.ort',
  RAUM: 'ort.art.raum',
  SCHRANK: 'ort.art.schrank',
  FACH: 'ort.art.fach',
  KISTE: 'ort.art.kiste',
  ORDNER: 'ort.art.ordner',
  REGISTER: 'ort.art.register',
  SONSTIGES: 'ort.art.sonstiges',
};

const DARIN: Record<Ortsart, Ortsart> = {
  ORT: 'RAUM',
  RAUM: 'SCHRANK',
  SCHRANK: 'ORDNER',
  FACH: 'ORDNER',
  KISTE: 'ORDNER',
  ORDNER: 'REGISTER',
  REGISTER: 'SONSTIGES',
  SONSTIGES: 'SONSTIGES',
};

/** Was darin am ehesten kommt. Wählen lässt sich alles. */
export function vorschlagFuer(eltern?: Ort): Ortsart {
  return eltern ? DARIN[eltern.art] : 'ORT';
}

/** Welche Orte in welchem liegen, ganz oben die unter `undefined`. */
export function nachEltern(orte: readonly Ort[]) {
  const kinder = new Map<string | undefined, Ort[]>();
  for (const ort of orte) {
    kinder.set(ort.elternId, [...(kinder.get(ort.elternId) ?? []), ort]);
  }
  return kinder;
}

export function ortspfad(namen: readonly string[]) {
  return namen.join(' › ');
}

type Auswahlort = Pick<Ort, 'id' | 'nummer' | 'art'> & { text: string };

/**
 * Alle Orte zur Auswahl, jeder vor denen, die in ihm liegen. Der innerste steht vorn: „Ordner 5, Schrank 2,
 * Zuhause“. Am Handy ist das Ende abgeschnitten.
 */
export function zurAuswahl(orte: readonly Ort[]) {
  const kinder = nachEltern(orte);
  const reihe = (eltern: string | undefined, aussen: string[]): Auswahlort[] =>
    (kinder.get(eltern) ?? []).flatMap(({ id, nummer, art, name }) => {
      const namen = [name, ...aussen];
      return [{ id, nummer, art, text: namen.join(', ') }, ...reihe(id, namen)];
    });
  return reihe(undefined, []);
}
