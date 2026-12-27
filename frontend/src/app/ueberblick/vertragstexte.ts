import type { Schluessel } from '../../sprachen/sprachen';
import type { components } from '../api/beschreibung';
import type { Texte } from '../sprache/texte';

export type Vertrag = components['schemas']['Vertrag'];
export type Handangaben = components['schemas']['Handangaben'];
type Kosten = components['schemas']['Kosten'];
type Frist = components['schemas']['Kuendigungsfrist'];
export type Feld = Vertrag['fehlt'][number];
export type Takt = Kosten['takt'];
export type Zeitpunkt = NonNullable<Frist['zeitpunkt']>;

const KOSTEN: Record<Takt, Schluessel> = {
  WOCHE: 'vertrag.kosten.WOCHE',
  VIER_WOCHEN: 'vertrag.kosten.VIER_WOCHEN',
  MONAT: 'vertrag.kosten.MONAT',
  QUARTAL: 'vertrag.kosten.QUARTAL',
  HALBJAHR: 'vertrag.kosten.HALBJAHR',
  JAHR: 'vertrag.kosten.JAHR',
};

export const FELDER: Record<Feld, Schluessel> = {
  NUMMER: 'vertrag.feld.NUMMER',
  KUNDE: 'vertrag.feld.KUNDE',
  KOSTEN: 'vertrag.feld.KOSTEN',
  EINNAHME: 'vertrag.feld.EINNAHME',
  BEGINN: 'vertrag.feld.BEGINN',
  LAUFZEIT: 'vertrag.feld.LAUFZEIT',
  VERLAENGERUNG: 'vertrag.feld.VERLAENGERUNG',
  FRIST: 'vertrag.feld.FRIST',
  KUENDIGUNGSTAG: 'vertrag.feld.KUENDIGUNGSTAG',
  ENDE: 'vertrag.feld.ENDE',
};

export function kostenText({ betrag, takt }: Kosten, { t, euro }: Texte) {
  return t(KOSTEN[takt], { betrag: euro(betrag) });
}

export function monatlich({ imMonat, einnahme }: Vertrag, { t, euro }: Texte) {
  return imMonat === undefined
    ? einnahme
      ? t('vertrag.feld.EINNAHME')
      : undefined
    : t('vertrag.imMonat', { betrag: euro(imMonat) });
}

export function fristText({ anzahl, einheit, zeitpunkt, termine }: Frist, texte: Texte) {
  const frist = texte.t('vertrag.frist', { anzahl, einheit });
  return zeitpunkt
    ? texte.t('vertrag.fristZum', {
        frist,
        zeitpunkt,
        termine: texte.aufzaehlung(
          termine.map(({ monat, tag }) => texte.jahrestag(monat, tag)),
          'disjunction',
        ),
      })
    : frist;
}

export function fehltText({ fehlt }: Vertrag, { t, aufzaehlung }: Texte) {
  return fehlt.length
    ? t('vertrag.fehlt', { felder: aufzaehlung(fehlt.map((feld) => t(FELDER[feld]))) })
    : undefined;
}

/** Wie es mit dem Kündigen steht: das Wichtigste und dahinter, was dann geschieht. */
export function lage(vertrag: Vertrag, { t, kalendertag }: Texte): [string, string?] {
  const { ende, zustand, kuendigung } = vertrag;
  if (ende) {
    return [
      t(zustand === 'BEENDET' ? 'vertrag.beendetAm' : 'vertrag.endetAm', {
        tag: kalendertag(ende),
      }),
    ];
  }
  if (zustand === 'VERMUTLICH_BEENDET') {
    return [t('vertrag.vermutlichBeendet')];
  }
  if (!kuendigung) {
    return [t('vertrag.tagUnbekannt')];
  }
  const endet = kuendigung.endet && kalendertag(kuendigung.endet);
  const bis = kuendigung.bis && kalendertag(kuendigung.bis);
  if (!kuendigung.jederzeit) {
    return [
      t('vertrag.kuendigenBis', { tag: bis ?? '' }),
      endet && t('vertrag.endetDann', { tag: endet }),
    ];
  }
  return bis
    ? [t('vertrag.jederzeitZum', { bis, tag: endet ?? '' })]
    : [t('vertrag.jederzeit'), endet && t('vertrag.jederzeitEnde', { tag: endet })];
}

/** „1.039,95“, „1039.95“ und „12“. Alles andere lehnt das Backend mit einem Grund ab. */
export function betragAus(text: string) {
  const ohne = text.replace(/[\s€]/g, '');
  const zahl =
    ohne.includes(',') || /^\d{1,3}(\.\d{3})+$/.test(ohne)
      ? ohne.replaceAll('.', '').replace(',', '.')
      : ohne;
  return /^\d+(\.\d+)?$/.test(zahl) ? Number(zahl) : NaN;
}

/** Macht aus den Werten der `app-vertragsfelder`, was die API erwartet. Leere Felder fehlen. */
export function handangaben(werte: Record<string, string>): Handangaben {
  const monate = (wert: string) => (wert ? Number(wert) : undefined);
  const zeitpunkt = (werte['zeitpunkt'] || undefined) as Zeitpunkt | undefined;
  return {
    name: werte['name'] || undefined,
    kosten: werte['betrag'].trim()
      ? { betrag: betragAus(werte['betrag']), takt: werte['takt'] as Takt }
      : undefined,
    beginn: werte['beginn'] || undefined,
    laufzeit: monate(werte['laufzeit']),
    verlaengerung: monate(werte['verlaengerung']),
    frist: werte['anzahl']
      ? {
          anzahl: Number(werte['anzahl']),
          einheit: werte['einheit'] as Frist['einheit'],
          zeitpunkt,
          termine:
            zeitpunkt === 'TERMIN'
              ? [...(werte['termine'] ?? '').matchAll(/(\d{1,2})\s*\.\s*(\d{1,2})/g)].map(
                  ([, tag, monat]) => ({ tag: Number(tag), monat: Number(monat) }),
                )
              : [],
        }
      : undefined,
    ende: werte['ende'] || undefined,
  };
}
