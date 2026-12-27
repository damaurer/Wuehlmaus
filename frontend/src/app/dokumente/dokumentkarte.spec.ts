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
  datum: '2025-11-03',
  pfad: 'Wohnen/Miete & Co/vertrag.pdf',
  absender: 'Hausverwaltung Muster',
  besitzer: ['Erika', 'Max'],
  original: { zustand: 'UNBEKANNT', fragen: false, ort: [], ortEntfernt: false },
};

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
    const karte = await zeige({ dokument, seite: 3, frage: 'Kaution' });
    expect(karte.element.querySelector('h3')?.textContent).toBe('Mietvertrag');
    expect(karte.angaben).toEqual([
      'Absender: Hausverwaltung Muster',
      'Datum: 3. November 2025',
      'Besitzer: Erika, Max',
      'Datei: Wohnen/Miete & Co / vertrag.pdf',
      'Original auf Papier: Ort nicht erfasst',
    ]);
    expect(karte.element.textContent).toContain('Auf Seite 3 öffnen');
    expect(karte.ziele).toEqual([
      '/dokumente?ordner=Wohnen%2FMiete%20%26%20Co&wer=alle',
      '/dokumente/7?frage=Kaution&seite=3',
      '/api/dokumente/7/datei?ngsw-bypass',
    ]);
  });

  it('kennzeichnet eine Notiz und zeigt ihren Text statt einer Datei', async () => {
    const karte = await zeige({
      dokument: {
        ...dokument,
        pfad: undefined,
        absender: undefined,
        datum: undefined,
        notiz: 'Der Fahrzeugbrief liegt im Tresor.',
      },
    });
    expect(karte.element.querySelector('.notiz')?.textContent).toBe(
      'NotizDer Fahrzeugbrief liegt im Tresor.',
    );
    expect(karte.angaben).toEqual(['Geschrieben: 2. Januar 2026', 'Besitzer: Erika, Max']);
    expect(karte.ziele).toEqual(['/dokumente/7']);
  });

  it('bietet nichts an, was es nicht gibt', async () => {
    const karte = await zeige({
      dokument: {
        ...dokument,
        pfad: undefined,
        absender: undefined,
        datum: undefined,
        gemeinsam: true,
        original: {
          zustand: 'BESTAETIGT',
          fragen: false,
          ort: ['Keller', 'Schrank 2', 'Ordner 5'],
          ortEntfernt: false,
          bestaetigtVon: 'Erika',
          bestaetigtAm: '2026-01-03T10:00:00Z',
        },
      },
    });
    expect(karte.angaben).toEqual([
      'Aufgenommen: 2. Januar 2026',
      'Besitzer: Alle gemeinsam',
      'Datei: Liegt nicht mehr an ihrem Platz',
      'Original auf Papier: Keller › Schrank 2 › Ordner 5',
    ]);
    expect(karte.ziele).toEqual(['/dokumente/7']);
  });
});
