import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { KontoexportAbschnitt } from './kontoexport-abschnitt';

const ADRESSE = '/api/dokumente/7/kontoexport';
const wartet = {
  lage: 'ZUORDNUNG_FEHLT',
  spalten: ['Tag', 'Wert', 'Wer', 'Text'],
  beispiele: [
    ['02.11.2026', '-89,50', '', 'Abschlag'],
    ['03.11.2026', '12,00', 'Stadtwerke', ''],
  ],
  wahl: { tag: 0, betrag: 1, zweck: [3] },
};
const vorschau = {
  anzahl: 2,
  uebersprungen: 1,
  umsaetze: [
    {
      tag: '2026-11-02',
      betrag: -89.5,
      waehrung: 'EUR',
      name: 'Stadtwerke',
      iban: '',
      konto: '',
      referenz: '',
      zweck: 'Abschlag',
    },
  ],
};
const stand = { anzahl: 2, von: '2026-11-02', bis: '2026-11-03', zustand: 'GELESEN' };

describe('Kontoexport am Dokument', () => {
  let http: HttpTestingController;
  let ansicht: ComponentFixture<KontoexportAbschnitt>;
  const element = () => ansicht.nativeElement as HTMLElement;
  const text = (auswahl: string) =>
    [...element().querySelectorAll(auswahl)].map((e) => e.textContent?.replace(/\s+/g, ' ').trim());

  async function beantworte(method: string, url: string, antwort: object | null) {
    const anfrage = await vi.waitFor(() => {
      ansicht.detectChanges();
      return http.expectOne({ method, url });
    });
    anfrage.flush(antwort);
    await new Promise((weiter) => setTimeout(weiter));
    ansicht.detectChanges();
    return anfrage.request.body;
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    http = TestBed.inject(HttpTestingController);
    ansicht = TestBed.createComponent(KontoexportAbschnitt);
    ansicht.componentRef.setInput('nummer', 7);
  });

  afterEach(() => http.verify());

  it('zeigt bei gewöhnlichen Dokumenten nichts', async () => {
    await beantworte('GET', ADRESSE, { lage: 'KEINER', spalten: [], beispiele: [] });
    expect(element().textContent).toBe('');
  });

  it('fragt nach den Spalten, zeigt eine Vorschau und speichert', async () => {
    await beantworte('GET', ADRESSE, wartet);
    expect(await beantworte('POST', `${ADRESSE}/vorschau`, vorschau)).toEqual(wartet.wahl);
    expect(text('.umsatz')).toEqual(['2. November 2026StadtwerkeAbschlag-89,50 €']);
    expect(text('form')[0]).toContain('2 Buchungen, hier die ersten. 1 Zeile ist ausgelassen');
    const wer = element().querySelector<HTMLSelectElement>('select[name=name]')!;
    expect([...wer.options].map((o) => o.textContent?.trim())).toEqual([
      'Gibt es nicht',
      'Tag · 02.11.2026',
      'Wert · -89,50',
      'Wer · Stadtwerke',
      'Text · Abschlag',
    ]);

    wer.value = '2';
    wer.dispatchEvent(new Event('change', { bubbles: true }));
    const wahl = { tag: 0, betrag: 1, name: 2, zweck: [3] };
    expect(await beantworte('POST', `${ADRESSE}/vorschau`, vorschau)).toEqual(wahl);

    element().querySelector<HTMLElement>('form button')!.click();
    expect(await beantworte('PUT', `${ADRESSE}/spalten`, null)).toEqual(wahl);
    await beantworte('GET', ADRESSE, { ...wartet, wahl, lage: 'GELESEN', stand });
    expect(element().querySelector('form')).toBeNull();
    expect(text('[role=status]')).toEqual(['Gespeichert.']);
    expect(text('p').at(-1)).toBe('2 Buchungen vom 2. November 2026 bis zum 3. November 2026');
  });

  it('lässt sich als gewöhnliches Dokument behandeln', async () => {
    await beantworte('GET', ADRESSE, { lage: 'GELESEN', stand, spalten: [], beispiele: [] });
    expect(text('button')).toEqual(['Kein Kontoexport']);
    element().querySelector<HTMLElement>('button')!.click();
    expect(await beantworte('PUT', ADRESSE, null)).toEqual({ kontoexport: false });
    await beantworte('GET', ADRESSE, { lage: 'VERWORFEN', spalten: [], beispiele: [] });
    expect(text('button')).toEqual(['Doch ein Kontoexport']);
  });
});
