import type { Schluessel } from '../../sprachen/sprachen';
import type { components } from '../api/beschreibung';

export type Schreibenart = components['schemas']['Schreibenansicht']['art'];

export const SCHREIBEN: Record<Schreibenart, { name: Schluessel; vorbereiten: Schluessel }> = {
  KUENDIGUNG: { name: 'schreiben.art.kuendigung', vorbereiten: 'schreiben.vorbereiten.kuendigung' },
  REKLAMATION: {
    name: 'schreiben.art.reklamation',
    vorbereiten: 'schreiben.vorbereiten.reklamation',
  },
  AENDERUNG: { name: 'schreiben.art.aenderung', vorbereiten: 'schreiben.vorbereiten.aenderung' },
};

/** In Adressen steht die Art klein. Gibt es sie nicht, fehlt sie. */
export function artAus(adresse: string | null): Schreibenart | undefined {
  const art = adresse?.toUpperCase() ?? '';
  return Object.hasOwn(SCHREIBEN, art) ? (art as Schreibenart) : undefined;
}
