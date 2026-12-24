import type { components } from '../api/beschreibung';

type Grund = components['schemas']['Grund'];

/** Wohin ein Dokument gehört, vom Besitzer bis zum Jahr, zum Beispiel „Erika / Steuern / 2024“. */
export function ordnerpfad(namen: (string | undefined)[]) {
  return namen.map((name) => name ?? 'Gemeinsam').join(' / ');
}

/** Warum ein Dokument in diesen Ordner kam oder was daran zweifeln lässt. */
export function begruende({ art, text }: Grund): string {
  switch (art) {
    case 'TEXTSTELLE':
      return `Im Dokument steht: „${text}“`;
    case 'NENNT_PERSON':
      return `Aus dem Haushalt nennt es nur ${text}.`;
    case 'AN_MEHRERE':
      return 'Es richtet sich an mehrere aus dem Haushalt.';
    case 'AEHNLICHE':
      return 'Ähnliche Dokumente, die jemand bestätigt hat, liegen auch dort.';
    case 'LIEBER_BESCHRAENKT':
      return 'Auch ein Ordner, den alle sehen, kam infrage. Im Zweifel bleibt es im beschränkten.';
    case 'LLM_UNSICHER':
      return 'Das LLM war sich bei Besitzer oder Kategorie nicht sicher.';
    case 'OHNE_LLM':
      return 'Das LLM hat keine brauchbare Antwort gegeben.';
    case 'PERSON_FEHLT':
      return `Das LLM meinte, es gehört ${text}. Der Name steht aber nicht im Dokument.`;
    case 'DATUM_UNKLAR':
      return 'Das Datum fehlt oder ist nicht sicher zu lesen.';
    case 'JAHR_UNKLAR':
      return 'Für welches Jahr es gilt, steht nicht fest.';
    case 'ANWEISUNG':
      return 'Ein Teil des Textes wendet sich an eine KI. Er blieb unbeachtet.';
  }
}
