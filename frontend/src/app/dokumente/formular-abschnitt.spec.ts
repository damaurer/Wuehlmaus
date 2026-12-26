import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { FormularAbschnitt } from './formular-abschnitt';

const ADRESSE = '/api/dokumente/7/formular';
const fakt = {
  id: 'f',
  dokument: 4,
  art: 'ANSCHRIFT',
  bezeichnung: 'Anschrift',
  wert: 'Musterstraße 5, 12345 Musterstadt',
  personen: [],
  vomBild: true,
  seite: 2,
  anfang: 10,
  ende: 40,
  pruefung: 'OFFEN',
};
const feld = (nr: number, beschriftung: string, wert: object | string) => ({
  nr,
  art: 'TEXT',
  beschriftung,
  ...(typeof wert === 'string' ? { grund: wert } : { wert: { pruefen: false, ...wert } }),
});
const bereit = {
  lage: 'BEREIT',
  llmFehlt: false,
  fuerMich: true,
  betroffene: ['Jonas Beispiel'],
  frist: '2027-02-15',
  unvollstaendig: false,
  felder: [
    feld(1, 'Name', { wert: 'Beispiel', quelle: 'KONTO' }),
    feld(2, 'Straße', { wert: 'Musterstraße 5', quelle: 'DOKUMENT', fakt, pruefen: true }),
    feld(3, 'Wohnort', { wert: 'Musterstadt', quelle: 'DOKUMENT', fakt, pruefen: true }),
    feld(4, 'IBAN', { wert: 'DE00', quelle: 'ANGABE' }),
    feld(5, 'Steuer-ID', 'FEHLT'),
    feld(6, '', 'ENTSCHEIDUNG'),
  ],
};

describe('Formular am Dokument', () => {
  let http: HttpTestingController;
  let ansicht: ComponentFixture<FormularAbschnitt>;
  const element = () => ansicht.nativeElement as HTMLElement;
  const text = (auswahl: string) =>
    [...element().querySelectorAll(auswahl)].map((e) => e.textContent?.replace(/\s+/g, ' ').trim());

  async function beantworte(url: string, antwort: object) {
    const anfrage = await vi.waitFor(() => {
      ansicht.detectChanges();
      return http.expectOne({ method: 'GET', url });
    });
    anfrage.flush(antwort);
    await new Promise((weiter) => setTimeout(weiter));
    ansicht.detectChanges();
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    http = TestBed.inject(HttpTestingController);
    ansicht = TestBed.createComponent(FormularAbschnitt);
    ansicht.componentRef.setInput('nummer', 7);
  });

  afterEach(() => http.verify());

  it('zeigt bei Dokumenten ohne Felder nichts', async () => {
    await beantworte(ADRESSE, { ...bereit, lage: 'KEINES', felder: [] });
    expect(element().textContent).toBe('');
  });

  it('sagt zu jedem Wert, woher er kommt, und was offen ist', async () => {
    await beantworte(ADRESSE, bereit);
    expect(text('.zeile')).toEqual(['Für Jonas BeispielAntwort bis 15. Februar 2027']);
    expect(text('.felder .wert')).toEqual(['Beispiel', 'Musterstraße 5', 'Musterstadt', 'DE00']);
    expect(text('.felder .kopf')).toEqual(['Name', 'StraßePrüfen', 'WohnortPrüfen', 'IBAN']);
    expect(element().querySelector('.felder')?.textContent).toContain('Name deines Kontos');
    const quellen = [...element().querySelectorAll('.felder a')].map((a) => a.getAttribute('href'));
    expect(quellen).toEqual([
      '/dokumente/4?seite=2&stelle=10-40',
      '/dokumente/4?seite=2&stelle=10-40',
      '/einstellungen/angaben',
      '/einstellungen/angaben',
    ]);
    expect(element().querySelectorAll('app-faktkarte')).toHaveLength(1);
    expect(text('summary')).toEqual(['Das füllst du selbst aus (2)']);
    expect(text('details li')).toEqual([
      'Steuer-IDDiese Angabe kennt die Wühlmaus nicht von dir.In „Meine Angaben“ ergänzen',
      'Feld 6Das entscheidest du.',
    ]);
    expect(element().querySelector('a[download]')?.getAttribute('href')).toBe(
      `${ADRESSE}/datei?ngsw-bypass`,
    );
  });

  it('setzt eigene Angaben bei anderen nur auf Wunsch ein', async () => {
    await beantworte(ADRESSE, { ...bereit, fuerMich: false, felder: [] });
    expect(element().textContent).toContain('Dieses Formular betrifft Jonas Beispiel.');
    expect(element().querySelector('a[download]')).toBeNull();
    element().querySelector<HTMLElement>('button')!.click();
    await beantworte(`${ADRESSE}?trotzdem=true`, { ...bereit, fuerMich: false });
    expect(element().querySelector('a[download]')?.getAttribute('href')).toBe(
      `${ADRESSE}/datei?ngsw-bypass&trotzdem=true`,
    );
  });

  it.each([
    [{ lage: 'WARTET', llmFehlt: true }, 'Dafür braucht sie das LLM'],
    [{ lage: 'WARTET' }, 'sieht noch nach'],
    [{ lage: 'GESPERRT' }, 'lässt sich nicht ausfüllen'],
  ])('erklärt, warum noch nichts ausgefüllt ist: %o', async (lage, erwartet) => {
    await beantworte(ADRESSE, { ...bereit, ...lage, felder: [] });
    expect(element().textContent).toContain(erwartet);
    expect(element().querySelector('a')).toBeNull();
  });
});
