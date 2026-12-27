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

/** Von wem und von wann es ist. Steht das nicht fest, zählt, wann es in die Wühlmaus kam. */
export function kurzbeschreibung({ absender, datum, erstelltAm, notiz }: Dokument, texte: Texte) {
  if (notiz !== undefined) {
    return texte.t('notiz.vom', { tag: texte.tag(erstelltAm) });
  }
  const zeit = datum
    ? texte.kalendertag(datum)
    : texte.t('dokument.aufgenommenAm', { tag: texte.tag(erstelltAm) });
  return absender ? texte.t('suche.kurz', { absender, zeit }) : zeit;
}
