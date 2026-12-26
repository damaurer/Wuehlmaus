import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { Angaben } from './angaben';

const dokument = { nummer: 7, titel: 'Meldebestätigung', gemeinsam: false, besitzer: ['Erika'] };
const alt = {
  id: 'a1',
  wert: 'Ahornweg 7, 12345 Musterstadt',
  herkunft: 'EINGABE',
  eingetragenAm: '2026-01-02',
};
const neu = {
  id: 'a2',
  wert: 'Birkenallee 12, 12346 Musterstadt',
  gueltigAb: '2026-11-01',
  herkunft: 'DOKUMENT',
  eingetragenAm: '2026-11-05',
  dokument,
};
const leer = { abgelaufen: false, kuenftige: [], fruehere: [] };
const vorschlag = {
  art: 'ANSCHRIFT',
  wert: neu.wert,
  bisher: alt.wert,
  gueltigAb: '2026-11-01',
  ungeprueft: true,
  fakt: 'f1',
  dokument,
  seite: 2,
  anfang: 14,
  ende: 50,
};
const vorher = {
  angaben: [
    { ...leer, art: 'ANSCHRIFT', aktuell: alt },
    { ...leer, art: 'GEBURTSDATUM' },
    {
      ...leer,
      art: 'AUSWEISNUMMER',
      aktuell: { ...alt, id: 'p', wert: 'L01X00T47', gueltigBis: '2025-03-01' },
      abgelaufen: true,
    },
  ],
  vorschlaege: [vorschlag],
};
const nachher = {
  angaben: [
    { ...leer, art: 'ANSCHRIFT', aktuell: neu, fruehere: [alt] },
    { ...leer, art: 'GEBURTSDATUM' },
  ],
  vorschlaege: [],
};

describe('Meine Angaben', () => {
  let http: HttpTestingController;
  let ansicht: ComponentFixture<Angaben>;
  const seite = () => ansicht.nativeElement as HTMLElement;
  const text = (auswahl: string) =>
    [...seite().querySelectorAll(auswahl)].map((e) => e.textContent?.replace(/\s+/g, ' ').trim());
  const knopf = (name: string) =>
    [...seite().querySelectorAll('button')].find(
      (b) => (b.getAttribute('aria-label') ?? b.textContent?.trim()) === name,
    )!;

  async function warte(methode: string, adresse: string) {
    return vi.waitFor(() => {
      ansicht.detectChanges();
      return http.expectOne((a) => a.method === methode && a.url === adresse);
    });
  }

  async function beantworte(antwort: object) {
    (await warte('GET', '/api/stammdaten')).flush(antwort);
    await new Promise((weiter) => setTimeout(weiter));
    ansicht.detectChanges();
  }

  beforeEach(async () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])],
    });
    http = TestBed.inject(HttpTestingController);
    ansicht = TestBed.createComponent(Angaben);
    document.body.append(ansicht.nativeElement);
    await beantworte(vorher);
  });

  afterEach(() => http.verify());

  it('zeigt den Vorschlag mit bisherigem Wert und Fundstelle und übernimmt ihn', async () => {
    expect(text('.vorschlaege .was span')).toEqual([
      'Anschrift',
      `Bisher: ${alt.wert}`,
      'Stand 1. November 2026',
    ]);
    expect(seite().querySelector('.vorschlaege a')?.getAttribute('href')).toBe(
      '/dokumente/7?seite=2&stelle=14-50',
    );
    expect(text('.vorschlaege .hinweis')).toHaveLength(1);

    knopf('Stimmt, übernehmen: Anschrift').click();
    const aufruf = await warte('POST', '/api/stammdaten/vorschlaege');
    expect(aufruf.request.body).toEqual({ art: 'ANSCHRIFT', fakt: 'f1', uebernehmen: true });
    aufruf.flush(null);
    await beantworte(nachher);
    expect(seite().querySelector('.vorschlaege')).toBeNull();
    expect(text('p[tabindex]')).toEqual(['Anschrift eingetragen.']);
    expect(text('strong')).toEqual([neu.wert, alt.wert]);
    expect(text('summary')).toEqual(['Frühere Werte (1)']);
  });

  it('meldet, wenn es einen Vorschlag nicht mehr gibt', async () => {
    knopf('Stimmt nicht: Anschrift').click();
    const aufruf = await warte('POST', '/api/stammdaten/vorschlaege');
    expect(aufruf.request.body.uebernehmen).toBe(false);
    aufruf.flush(
      { text: { schluessel: 'stammdaten.fehler.veraltet', werte: {} } },
      { status: 409, statusText: 'Conflict' },
    );
    await vi.waitFor(() => {
      ansicht.detectChanges();
      expect(text('[role=alert] .hinweis')).toHaveLength(1);
    });
  });

  it('trägt einen Wert ein, nach dem Tag fragt sie nur, wo er wechseln kann', async () => {
    knopf('Geburtsdatum eintragen').click();
    ansicht.detectChanges();
    expect(seite().querySelectorAll('form input')).toHaveLength(1);
    expect(seite().querySelector<HTMLInputElement>('form input')!.type).toBe('date');

    knopf('Nummer des Personalausweises ändern').click();
    ansicht.detectChanges();
    const felder = [...seite().querySelectorAll<HTMLInputElement>('form input')];
    expect(felder.map(({ name }) => name)).toEqual(['wert', 'gueltigAb', 'gueltigBis']);
    expect(document.activeElement).toBe(felder[0]);
    felder[0].value = 'L01X00T48';
    felder[2].value = '2036-03-01';
    knopf('Speichern').click();
    const aufruf = await warte('POST', '/api/stammdaten');
    expect(aufruf.request.body).toEqual({
      art: 'AUSWEISNUMMER',
      wert: 'L01X00T48',
      gueltigBis: '2036-03-01',
    });
    aufruf.flush(null);
    await beantworte(nachher);
    expect(seite().querySelector('form')).toBeNull();
  });

  it('entfernt erst nach einer Rückfrage', async () => {
    const entfernen = `Entfernen: Anschrift, ${alt.wert}`;
    knopf(entfernen).click();
    ansicht.detectChanges();
    expect(document.activeElement?.className).toBe('frage');
    knopf('Abbrechen').click();
    ansicht.detectChanges();
    expect(document.activeElement).toBe(knopf(entfernen));

    knopf(entfernen).click();
    ansicht.detectChanges();
    knopf('Ja, entfernen').click();
    (await warte('DELETE', '/api/stammdaten/a1')).flush(null);
    await beantworte(nachher);
    expect(text('p[tabindex]')).toEqual(['Anschrift: Eintrag entfernt.']);
  });
});
