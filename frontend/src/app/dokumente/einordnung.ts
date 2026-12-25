import type { components } from '../api/beschreibung';
import { type Angabe, type Texte, angabe } from '../sprache/texte';

type Grund = components['schemas']['Grund'];
type Alternative = components['schemas']['Alternative'];

/** Wohin ein Dokument gehört, vom Besitzer bis zum Jahr, zum Beispiel „Erika / Steuern / 2024“. */
export function ordnerpfad(namen: (string | undefined)[], t: Texte['t']) {
  return namen.map((name) => name ?? t('einordnung.gemeinsam')).join(' / ');
}

/** Das Jahr steht nur dabei, wenn es schon feststeht. */
export function alternativerOrdner({ besitzer, kategorie, jahr }: Alternative, t: Texte['t']) {
  return ordnerpfad([besitzer, kategorie, ...(jahr ? [String(jahr)] : [])], t);
}

/** Wohin das LLM ein Dokument legen würde, das das Ersatzmodell eingeordnet hat. Leer, wenn es dort schon liegt. */
export function llmMeint(
  { gruende, alternativen }: components['schemas']['Einordnung'],
  t: Texte['t'],
): Angabe | undefined {
  return alternativen.length && gruende.some(({ art }) => art === 'ANDERS_NACHGEPRUEFT')
    ? angabe('einordnung.llmMeint', { ordner: alternativerOrdner(alternativen[0], t) })
    : undefined;
}

/** Warum ein Dokument in diesen Ordner kam oder was daran zweifeln lässt. */
export function begruende({ art, text }: Grund): Angabe {
  switch (art) {
    case 'TEXTSTELLE':
      return angabe('einordnung.grund.textstelle', { text: text ?? '' });
    case 'NENNT_PERSON':
      return angabe('einordnung.grund.nenntPerson', { text: text ?? '' });
    case 'AN_MEHRERE':
      return angabe('einordnung.grund.anMehrere');
    case 'AEHNLICHE':
      return angabe('einordnung.grund.aehnliche');
    case 'REGEL':
      return angabe('einordnung.grund.regel');
    case 'QUELLE':
      return text
        ? angabe('einordnung.grund.quelle', { text })
        : angabe('einordnung.grund.postfach');
    case 'LIEBER_BESCHRAENKT':
      return angabe('einordnung.grund.lieberBeschraenkt');
    case 'LLM_UNSICHER':
      return angabe('einordnung.grund.llmUnsicher');
    case 'ERSATZMODELL':
      return angabe('einordnung.grund.ersatzmodell');
    case 'ANDERS_NACHGEPRUEFT':
      return angabe('einordnung.grund.andersNachgeprueft');
    case 'OHNE_LLM':
      return angabe('einordnung.grund.ohneLlm');
    case 'PERSON_FEHLT':
      return angabe('einordnung.grund.personFehlt', { text: text ?? '' });
    case 'DATUM_UNKLAR':
      return angabe('einordnung.grund.datumUnklar');
    case 'JAHR_UNKLAR':
      return angabe('einordnung.grund.jahrUnklar');
    case 'ANWEISUNG':
      return angabe('einordnung.grund.anweisung');
  }
}
