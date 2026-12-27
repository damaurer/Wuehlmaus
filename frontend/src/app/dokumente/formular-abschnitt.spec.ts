import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { FormularAbschnitt } from './formular-abschnitt';

const ADRESSE = '/api/dokumente/7/formular';
const bereit = {
  lage: 'BEREIT',
  llmFehlt: false,
  fuerMich: true,
  betroffene: ['Jonas Beispiel'],
  frist: '2027-02-15',
  unvollstaendig: false,
  felder: [
    { nr: 1, wert: { wert: 'Beispiel', quelle: 'KONTO' } },
    { nr: 2, wert: { wert: 'BZ 4711', quelle: 'ORIGINAL' } },
    { nr: 3, grund: 'FEHLT' },
  ],
  stand: 'a',
  fassungen: [],
};
const fassung = {
  id: 'f1',
  name: 'Antrag ausgefüllt.pdf',
  groesse: 2048,
  am: '2026-12-26T10:00:00Z',
  person: 'Jonas Beispiel',
  loeschbar: true,
};

describe('Formular am Dokument', () => {
  let http: HttpTestingController;
  let ansicht: ComponentFixture<FormularAbschnitt>;
  const element = () => ansicht.nativeElement as HTMLElement;

  async function beantworte(antwort: object) {
    const anfrage = await vi.waitFor(() => {
      ansicht.detectChanges();
      return http.expectOne({ method: 'GET', url: ADRESSE });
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
    await beantworte({ ...bereit, lage: 'KEINES', felder: [] });
    expect(element().textContent).toBe('');
  });

  it('führt zum Prüfen', async () => {
    await beantworte(bereit);
    expect(element().querySelector('.zeile')?.textContent).toContain(
      'Antwort bis 15. Februar 2027',
    );
    // Was schon im Original stand, hat die App nicht ausgefüllt.
    expect(element().textContent).toContain('1 Feld ist mit deinen Angaben ausgefüllt.');
    expect(element().querySelector('a')?.getAttribute('href')).toBe('/dokumente/7/formular');
  });

  it('setzt eigene Angaben bei anderen nur auf Wunsch ein', async () => {
    await beantworte({ ...bereit, fuerMich: false, felder: [] });
    expect(element().textContent).toContain('Dieses Formular betrifft Jonas Beispiel.');
    expect(element().querySelector('a')?.getAttribute('href')).toBe(
      '/dokumente/7/formular?trotzdem=true',
    );
  });

  it('sagt, wer es erledigt hat, und zeigt die abgelegte Fassung', async () => {
    await beantworte({
      ...bereit,
      erledigt: { person: 'Jonas Beispiel', am: '2026-12-26' },
      fassungen: [fassung],
    });
    const email = {
      empfaenger: 'amt@example.com',
      zustand: 'GESENDET',
      fassungen: ['f1'],
      am: '2026-12-26T09:00:00Z',
    };
    http.expectOne('/api/dokumente/7/versand').flush([
      { ...email, id: 'k1' },
      { ...email, id: 'k2', fassungen: [] },
      { ...email, id: 'k3', zustand: 'WARTET' },
    ]);
    await ansicht.whenStable();
    ansicht.detectChanges();
    const verschickt = [...element().querySelectorAll('a[href^="/versand/k"]')];
    expect(verschickt.map((e) => e.getAttribute('href'))).toEqual(['/versand/k1']);
    expect(verschickt[0].textContent).toContain('Verschickt an amt@example.com am 26. Dezember');
    expect(element().querySelector('a[href^="/versand/formular"]')?.getAttribute('href')).toBe(
      '/versand/formular?dokument=7&fassung=f1',
    );
    expect(element().textContent).toContain('Erledigt von Jonas Beispiel am 26. Dezember 2026');
    expect(element().textContent).not.toContain('Antwort bis');
    expect(element().querySelector('a[download]')?.getAttribute('href')).toBe(
      `${ADRESSE}/fassungen/f1?ngsw-bypass`,
    );
    const knopf = (text: string) =>
      [...element().querySelectorAll<HTMLElement>('button')].find((e) =>
        e.textContent?.includes(text),
      );
    knopf('Fassung löschen')!.click();
    ansicht.detectChanges();
    expect(element().textContent).toContain('endgültig löschen?');
    knopf('Fassung löschen')!.click();
    http.expectOne({ method: 'DELETE', url: `${ADRESSE}/fassungen/f1` }).flush(null);
    await beantworte({ ...bereit, fassungen: [] });
    expect(element().querySelector('app-fassungsliste li')).toBeNull();
  });

  it.each([
    [{ lage: 'WARTET', llmFehlt: true }, 'Dafür braucht sie das LLM'],
    [{ lage: 'WARTET' }, 'sieht noch nach'],
    [{ lage: 'GESPERRT' }, 'lässt sich nicht ausfüllen'],
  ])('erklärt, warum noch nichts ausgefüllt ist: %o', async (lage, erwartet) => {
    await beantworte({ ...bereit, ...lage, felder: [] });
    expect(element().textContent).toContain(erwartet);
    expect(element().querySelector('a')).toBeNull();
  });
});
