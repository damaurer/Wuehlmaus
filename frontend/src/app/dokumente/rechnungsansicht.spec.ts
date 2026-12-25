import { TestBed } from '@angular/core/testing';
import { Rechnungsansicht, abschnitte } from './rechnungsansicht';

const TEXT =
  'Rechnung\nRechnungsnummer: 4711\n\nZahlung\nIBAN: DE02 1203\nZahlbar in 30 Tagen.\n\nPositionen\n\n1. Strom';

describe('Rechnungsansicht', () => {
  it('trennt Überschriften, Angaben und freien Text', () => {
    expect(
      abschnitte(TEXT).map(({ titel, zeilen }) => [
        titel.text,
        ...zeilen.map(({ name, wert }) => [name?.text, wert.text]),
      ]),
    ).toEqual([
      ['Rechnung', ['Rechnungsnummer:', '4711']],
      ['Zahlung', ['IBAN:', 'DE02 1203'], [undefined, 'Zahlbar in 30 Tagen.']],
      ['Positionen'],
      ['1. Strom'],
    ]);
  });

  it('kennt die Stelle von jedem Stück', () => {
    for (const { titel, zeilen } of abschnitte(TEXT)) {
      for (const stueck of [titel, ...zeilen.flatMap(({ name, wert }) => [name ?? wert, wert])]) {
        expect(TEXT.slice(stueck.ab, stueck.ab + stueck.text.length)).toBe(stueck.text);
      }
    }
  });

  it('markiert nur, was gemeint ist, und merkt sich dessen Stelle auf der Seite', () => {
    const ansicht = TestBed.createComponent(Rechnungsansicht);
    const anfang = TEXT.indexOf('DE02');
    ansicht.componentRef.setInput('text', TEXT);
    ansicht.componentRef.setInput('marken', [{ anfang, ende: anfang + 9 }]);
    ansicht.detectChanges();
    const marken = [...(ansicht.nativeElement as HTMLElement).querySelectorAll('mark')];
    expect(marken.map((marke) => [marke.textContent, marke.dataset['ende']])).toEqual([
      ['DE02 1203', String(anfang + 9)],
    ]);
  });
});
