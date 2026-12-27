import { ortspfad } from '../ablageorte/orte';
import type { components } from '../api/beschreibung';
import { type Angabe, angabe } from '../sprache/texte';

export type Original = components['schemas']['Papieroriginal'];

/** Ob es das Dokument auf Papier gibt und wo, in wenigen Worten. */
export function beschreibe(original: Original): Angabe {
  switch (original.zustand) {
    case 'UNBEKANNT':
      return angabe(original.fragen ? 'original.unklar' : 'original.unbekannt');
    case 'NUR_DIGITAL':
      return angabe('original.nurDigital');
    case 'VORGESCHLAGEN':
      return angabe('original.vorgeschlagen', { ort: ortVon(original) });
    case 'ZUGEWIESEN':
      return angabe('original.zugewiesen', { ort: ortVon(original) });
    case 'BESTAETIGT':
      return angabe('original.bestaetigt', { ort: ortVon(original) });
    case 'ENTLIEHEN':
      return angabe('original.entliehen', { an: original.entliehenAn ?? '' });
    case 'VERNICHTET':
      return angabe('original.vernichtet');
  }
}

export function ortVon({ ort, ortEntfernt }: Original): Angabe | string {
  const pfad = ortspfad(ort);
  return ortEntfernt ? angabe('original.ortEntfernt', { ort: pfad }) : pfad;
}
