import { inputBinding } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Dokumentkarte } from './dokumentkarte';

const dokument = {
  id: 'd1',
  nummer: 7,
  titel: 'Mietvertrag',
  gemeinsam: false,
  erstelltAm: '2026-01-02T10:00:00Z',
  pfad: 'Wohnen/Miete & Co/vertrag.pdf',
  absender: 'Hausverwaltung Muster',
  besitzer: ['Erika', 'Max'],
};
const stelle = { seite: 3, text: 'Die Kaution beträgt', marken: [{ anfang: 4, ende: 11 }] };

describe('Dokumentkarte', () => {
  async function zeige(angaben: Record<string, unknown>) {
    TestBed.configureTestingModule({ providers: [provideRouter([])] });
    const karte = TestBed.createComponent(Dokumentkarte, {
      bindings: Object.entries(angaben).map(([name, wert]) => inputBinding(name, () => wert)),
    });
    await karte.whenStable();
    const element = karte.nativeElement as HTMLElement;
    return {
      element,
      angaben: [...element.querySelectorAll('dl div')].map((zeile) =>
        [...zeile.children].map((e) => e.textContent?.replace(/\s+/g, ' ').trim()).join(': '),
      ),
      ziele: [...element.querySelectorAll('a')].map((link) => link.getAttribute('href')),
    };
  }

  it('nennt die Angaben und führt zur Fundstelle, zur Datei und in den Ordner', async () => {
    const karte = await zeige({ dokument, stelle, frage: 'Kaution' });
    expect(karte.element.querySelector('h3')?.textContent).toBe('Mietvertrag');
    expect(karte.element.querySelector('mark')?.textContent).toBe('Kaution');
    expect(karte.angaben).toEqual([
      'Absender: Hausverwaltung Muster',
      'Aufgenommen: 2. Januar 2026',
      'Besitzer: Erika, Max',
      'Datei: Wohnen/Miete & Co / vertrag.pdf',
      'Original auf Papier: Ort nicht erfasst',
    ]);
    expect(karte.ziele).toEqual([
      '/dokumente?ordner=Wohnen%2FMiete%20%26%20Co&wer=alle',
      '/dokumente/7?frage=Kaution&seite=3',
      '/api/dokumente/7/datei?ngsw-bypass',
    ]);
  });

  it('bietet nichts an, was es nicht gibt', async () => {
    const karte = await zeige({
      dokument: { ...dokument, pfad: undefined, absender: undefined, gemeinsam: true },
      papierort: 'Keller, Schrank 2',
    });
    expect(karte.angaben).toEqual([
      'Aufgenommen: 2. Januar 2026',
      'Besitzer: Alle gemeinsam',
      'Datei: Liegt nicht mehr an ihrem Platz',
      'Original auf Papier: Keller, Schrank 2',
    ]);
    expect(karte.ziele).toEqual(['/dokumente/7']);
  });
});
