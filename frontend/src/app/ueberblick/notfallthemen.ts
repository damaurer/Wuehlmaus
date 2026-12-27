import type { Schluessel } from '../../sprachen/sprachen';
import type { components } from '../api/beschreibung';

export type Notfallthema = components['schemas']['Notfalleintrag']['thema'];

/** In dieser Reihenfolge stehen sie auch in der Mappe. */
export const NOTFALLTHEMEN: Record<Notfallthema, Schluessel> = {
  KONTEN: 'notfall.thema.KONTEN',
  VERSICHERUNGEN: 'notfall.thema.VERSICHERUNGEN',
  VOLLMACHTEN: 'notfall.thema.VOLLMACHTEN',
  VERTRAEGE: 'notfall.thema.VERTRAEGE',
  WICHTIGES: 'notfall.thema.WICHTIGES',
};
