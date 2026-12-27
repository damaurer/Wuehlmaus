import {
  type MessageFormatElement,
  isArgumentElement,
  isDateElement,
  isNumberElement,
  isPluralElement,
  isSelectElement,
  isTimeElement,
  parse,
} from '@formatjs/icu-messageformat-parser';
import deutsch from './de.json';
import { PROBESPRACHEN, verlaengere } from './probesprachen';
import { DEUTSCH, SPRACHEN, type Schluessel } from './sprachen';

/** Jeder Platzhalter mit seiner Art, auch in den Fällen für Einzahl und Mehrzahl. */
function platzhalter(muster: string) {
  const funde = new Set<string>();
  const besuche = (teile: MessageFormatElement[]) => {
    for (const teil of teile) {
      if (isArgumentElement(teil)) {
        funde.add(teil.value);
      } else if (isNumberElement(teil) || isDateElement(teil) || isTimeElement(teil)) {
        funde.add(teil.value);
      } else if (isPluralElement(teil) || isSelectElement(teil)) {
        funde.add(`${teil.value} (Fälle)`);
        Object.values(teil.options).forEach((fall) => besuche(fall.value));
      }
    }
  };
  besuche(parse(muster, { ignoreTag: true }));
  return [...funde].sort();
}

describe('Sprachdateien', () => {
  it('sind auf Deutsch vollständig', () => {
    for (const [schluessel, text] of Object.entries(deutsch)) {
      expect(text.trim(), schluessel).not.toBe('');
      expect(() => parse(text, { ignoreTag: true }), schluessel).not.toThrow();
    }
  });

  it('nennen jede Sprache einmal, in der eigenen Schreibweise', () => {
    const codes = SPRACHEN.map(({ code }) => code);
    expect(SPRACHEN[0]).toBe(DEUTSCH);
    expect(new Set(codes).size).toBe(codes.length);
    for (const { code, name } of SPRACHEN) {
      expect(Intl.getCanonicalLocales(code)).toEqual([code]);
      expect(name).not.toBe('');
    }
  });

  for (const sprache of [...SPRACHEN, ...PROBESPRACHEN].filter((eine) => eine !== DEUTSCH)) {
    it(`passen zur deutschen: ${sprache.code}`, async () => {
      const { default: texte } = await sprache.laden();
      expect(texte['sprache.kiHinweis'], 'Hinweis auf KI').toBeTruthy();
      expect(texte['sprache.kiHinweis']).not.toBe(deutsch['sprache.kiHinweis']);
      for (const [schluessel, text] of Object.entries(texte)) {
        const original = deutsch[schluessel as Schluessel];
        expect(original, `${schluessel} gibt es auf Deutsch nicht`).toBeDefined();
        expect(platzhalter(text), schluessel).toEqual(platzhalter(original));
      }
    });
  }

  it('sind in der langen Probesprache rund 40 Prozent länger', () => {
    const texte = Object.values(deutsch).join('');
    const laenger = verlaengere(texte).length / texte.length;
    expect(laenger).toBeGreaterThan(1.38);
    expect(laenger).toBeLessThan(1.5);
  });
});
