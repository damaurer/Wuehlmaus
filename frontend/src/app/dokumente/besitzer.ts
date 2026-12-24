import type { components } from '../api/beschreibung';

export type Dokument = components['schemas']['Dokument'];

/** Wessen Dokument es ist, zum Anhängen an einen Satz. */
export function wessen({ gemeinsam, besitzer }: Dokument) {
  return gemeinsam
    ? 'gemeinsames Dokument'
    : besitzer.length
      ? `Dokument von ${aufzaehlung(besitzer)}`
      : 'Dokument ohne Besitzer';
}

export function aufzaehlung(namen: readonly string[]) {
  return new Intl.ListFormat('de').format(namen);
}

/** Wem es gehört, so wie es die Oberfläche nennt. */
export function besitzerVon({ gemeinsam, besitzer }: Dokument) {
  return gemeinsam ? 'Alle gemeinsam' : besitzer.join(', ') || 'Noch nicht zugeordnet';
}
