import deutsch from './de.json';
import type { Schluessel, Sprache, Uebersetzung } from './sprachen';

/**
 * Zwei erfundene Sprachen, mit denen sich jede Ansicht prüfen lässt, bevor es eine Übersetzung gibt. Zu
 * sehen sind sie nur, wenn der Browser eine davon nennt, etwa in den Browsertests mit `locale`.
 */
export const PROBESPRACHEN: readonly Sprache[] = [
  {
    code: 'en-XA',
    name: 'Prööbeespraachee',
    laden: async () => ({ default: uebersetze(verlaengere) }),
  },
  {
    code: 'ar-XB',
    name: 'لغة تجريبية',
    richtung: 'rtl',
    laden: async () => ({ default: uebersetze(schreibeArabisch) }),
  },
];

function uebersetze(aendere: (text: string) => string): Uebersetzung {
  const texte = Object.entries(deutsch) as [Schluessel, string][];
  return Object.fromEntries(texte.map(([name, text]) => [name, nurWorte(text, aendere)]));
}

/** Lässt Platzhalter und ihre Regeln stehen: Worte stehen außen und in jeder zweiten Klammer. */
export function nurWorte(text: string, aendere: (text: string) => string) {
  let tiefe = 0;
  return text.replace(/[{}]|[^{}]+/g, (teil) => {
    if (teil === '{') {
      tiefe++;
    } else if (teil === '}') {
      tiefe--;
    } else if (tiefe % 2 === 0) {
      return aendere(teil);
    }
    return teil;
  });
}

/** Rund 40 Prozent länger, so viel brauchen manche Sprachen mehr als Deutsch. */
export function verlaengere(text: string) {
  return text.replace(/[aeiouäöün]/gi, (laut) => laut + laut.toLowerCase());
}

const LATEINISCH = 'abcdefghijklmnopqrstuvwxyzäöüß';
const ARABISCH = 'ابجدهفغحيكقلمنوصرسعتثذخشزضطظةى';

/** Ohne Sinn, aber von rechts nach links. */
export function schreibeArabisch(text: string) {
  return text.replace(
    /[a-zäöüß]/gi,
    (zeichen) => ARABISCH[LATEINISCH.indexOf(zeichen.toLowerCase())],
  );
}
