import type { Schluessel } from '../../sprachen/sprachen';
import type { components } from '../api/beschreibung';

export type Schritt = components['schemas']['Schrittstand'];
export type Art = Schritt['art'];

/**
 * Wie die Schritte heißen. Reihenfolge und Stand kommen aus dem Backend, die Ansichten stehen in
 * `einrichtung.html`. Fehlt ein Schritt hier oder dort, scheitert der Build.
 */
export const SCHRITTNAMEN: Record<Art, Schluessel> = {
  GERAET: 'einrichtung.geraet',
  LLM: 'einrichtung.llm',
  PERSONEN: 'einrichtung.personen',
  SICHERUNG: 'einrichtung.sicherung',
};
