import type { components } from '../api/beschreibung';
import type { Texte } from '../sprache/texte';

export type Dokument = components['schemas']['Dokument'];

/** Wessen Dokument es ist, zum Anhängen an einen Satz. */
export function wessen({ gemeinsam, besitzer }: Dokument, { t, aufzaehlung }: Texte) {
  return gemeinsam
    ? t('dokument.gemeinsames')
    : besitzer.length
      ? t('dokument.von', { namen: aufzaehlung(besitzer) })
      : t('dokument.ohneBesitzer');
}

/** Wem es gehört, so wie es die Oberfläche nennt. */
export function besitzerVon({ gemeinsam, besitzer }: Dokument, { t }: Texte) {
  return gemeinsam
    ? t('dokument.alleGemeinsam')
    : besitzer.join(', ') || t('dokument.nochNichtZugeordnet');
}
