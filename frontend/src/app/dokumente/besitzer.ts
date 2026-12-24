import type { components } from '../api/beschreibung';

export type Dokument = components['schemas']['Dokument'];

/** Wem es gehört, so wie es die Oberfläche nennt. */
export function besitzerVon({ gemeinsam, besitzer }: Dokument) {
  return gemeinsam ? 'Alle gemeinsam' : besitzer.join(', ') || 'Noch nicht zugeordnet';
}
