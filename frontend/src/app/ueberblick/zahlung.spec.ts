import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, RouterOutlet, provideRouter } from '@angular/router';
import { routes } from '../app.routes';
import { Zwischenablage } from '../bausteine/zwischenablage';

const ADRESSE = '/api/dokumente/7/zahlung';
const IBAN = 'DE02120300000000202051';
const ANDERE = 'DE89370400440532013000';
const dokument = (nummer: number, titel: string) => ({
  id: `d${nummer}`,
  nummer,
  titel,
  absender: 'Autohaus Beispiel',
  gemeinsam: false,
  erstelltAm: '2026-01-02T10:00:00Z',
  besitzer: ['Erika'],
  original: { zustand: 'UNBEKANNT', fragen: false, ort: [], ortEntfernt: false },
});
const feld = (wert: string, mehr: object = {}) => ({
  wert,
  stelle: { seite: 2, anfang: 10, ende: 20 },
  weitere: [],
  ...mehr,
});
const frist = {
  tag: '2026-12-31',
  tage: 6,
  art: 'ZAHLUNG',
  dokument: dokument(7, 'Reifenwechsel'),
  angabe: { id: 'a' },
};
const sicher = {
  dokument: dokument(7, 'Reifenwechsel'),
  empfaenger: feld('Autohaus Beispiel GmbH'),
  iban: feld(IBAN),
  betrag: feld('1234.50'),
  zweck: feld('47-11'),
  konto: { art: 'BEKANNT' },
  abbuchung: false,
  frist,
  code: { seite: 45, pfad: 'M4 4h7v1h-7z' },
};
const neuesKonto = {
  ...sicher,
  code: undefined,
  iban: feld(ANDERE, { frage: 'NEUES_KONTO' }),
  konto: { art: 'ABWEICHEND', bisher: IBAN, dokument: dokument(3, 'Ölwechsel') },
};

const buchung = {
  vorgang: 'v1',
  tag: '2026-12-22',
  betrag: -1234.5,
  waehrung: 'EUR',
  name: 'Autohaus Beispiel GmbH',
  iban: 'DE02120300000000202051',
  zweck: '47-11',
};

@Component({ imports: [RouterOutlet], template: '<router-outlet />' })
class Rahmen {}

describe('Rechnung bezahlen', () => {
  let http: HttpTestingController;
  let rahmen: ComponentFixture<Rahmen>;
  const seite = () => rahmen.nativeElement as HTMLElement;
  const text = (auswahl: string) =>
    [...seite().querySelectorAll(auswahl)].map((e) => e.textContent?.replace(/\s+/g, ' ').trim());
  const eingabe = (name: string) => seite().querySelector<HTMLInputElement>(`[name=${name}]`)!;

  async function beantworte(antwort: object, buchungen: object = {}) {
    const anfrage = await vi.waitFor(() => {
      rahmen.detectChanges();
      return http.expectOne({ method: 'GET', url: ADRESSE });
    });
    anfrage.flush(antwort);
    http
      .expectOne('/api/dokumente/7/buchungen')
      .flush({ zugeordnet: [], vorschlaege: [], ...buchungen });
    await beruhige();
  }

  async function beruhige() {
    await new Promise((weiter) => setTimeout(weiter));
    rahmen.detectChanges();
  }

  async function oeffne(antwort: object, buchungen?: object) {
    await TestBed.inject(Router).navigateByUrl('/ueberblick/rechnungen/7');
    await beantworte(antwort, buchungen);
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter(routes)],
    });
    http = TestBed.inject(HttpTestingController);
    rahmen = TestBed.createComponent(Rahmen);
  });

  afterEach(() => http.verify());

  it('zeigt den Code und neben jedem Wert, wo er steht', async () => {
    await oeffne(sicher);
    expect(seite().querySelector('svg.code')?.getAttribute('viewBox')).toBe('0 0 45 45');
    expect(seite().querySelector('svg.code path')?.getAttribute('d')).toBe('M4 4h7v1h-7z');
    expect(text('dl div')).toEqual([
      'EmpfängerAutohaus Beispiel GmbH Kopieren Im Dokument, Seite 2',
      'IBANDE02 1203 0000 0000 2020 51 Kopieren Im Dokument, Seite 2',
      'Betrag1.234,50 € Kopieren Im Dokument, Seite 2',
      'Verwendungszweck47-11 Kopieren Im Dokument, Seite 2',
    ]);
    expect(seite().querySelector('dl a')?.getAttribute('href')).toBe(
      '/dokumente/7?seite=2&stelle=10-20',
    );
    expect(seite().querySelector('form, .hinweis')).toBeNull();
  });

  it('kopiert so, wie eine Banking-App es annimmt', async () => {
    const kopiere = vi.spyOn(TestBed.inject(Zwischenablage), 'kopiere').mockResolvedValue(true);
    await oeffne(sicher);
    for (const was of ['IBAN', 'Betrag']) {
      seite().querySelector<HTMLElement>(`[aria-label="Kopieren: ${was}"]`)!.click();
      await beruhige();
      expect(text('[role=status]')).toEqual([`Kopiert: ${was}`]);
    }
    expect(kopiere.mock.calls).toEqual([[IBAN], ['1234,50']]);
  });

  it('warnt vor einem neuen Konto und zeigt den Code erst nach der Bestätigung', async () => {
    await oeffne(neuesKonto);
    expect(seite().querySelector('svg.code')).toBeNull();
    expect(text('.warnung')[0]).toContain('Anderes Konto als bisher');
    expect(text('.warnung')[0]).toContain('Bisher: DE02 1203 0000 0000 2020 51');
    expect(seite().querySelector('.warnung a')?.getAttribute('href')).toBe('/dokumente/3');

    expect(eingabe('iban').value).toBe('DE89 3704 0044 0532 0130 00');
    expect(eingabe('betrag').value).toBe('1234,50');
    eingabe('betrag').value = '1.234,60 €';
    eingabe('neuesKonto').checked = true;
    seite().querySelector<HTMLElement>('form button')!.click();
    const anfrage = http.expectOne({ method: 'PUT', url: ADRESSE });
    expect(anfrage.request.body).toEqual({
      empfaenger: 'Autohaus Beispiel GmbH',
      iban: 'DE89 3704 0044 0532 0130 00',
      betrag: 1234.6,
      zweck: '47-11',
      neuesKonto: true,
    });
    anfrage.flush(null);
    await beantworte({
      ...neuesKonto,
      code: sicher.code,
      bestaetigt: { person: 'Erika', am: '2026-12-25' },
    });
    expect(text('[role=status]')).toEqual(['Die Angaben sind bestätigt.']);
    expect(seite().querySelector('svg.code')).not.toBeNull();
    expect(seite().textContent).toContain('Mit dem Dokument verglichen am 25. Dezember 2026');
    // Bestätigt heißt nicht vergessen.
    expect(text('.warnung')).toHaveLength(1);
  });

  it('fragt auch nach, wenn jemand selbst ein neues Konto eingibt', async () => {
    await oeffne({ ...sicher, code: undefined, iban: feld('', { frage: 'FEHLT' }) });
    expect(eingabe('neuesKonto')).toBeNull();
    eingabe('iban').value = ANDERE;
    seite().querySelector<HTMLElement>('form button')!.click();
    http.expectOne({ method: 'PUT', url: ADRESSE }).flush(
      {
        text: {
          schluessel: 'zahlung.fehler.neuesKonto',
          werte: {},
        },
      },
      { status: 409, statusText: 'Conflict' },
    );
    await beruhige();
    expect(text('form [role=alert]')[0]).toContain('dass du nachgefragt hast');
    expect(eingabe('neuesKonto')).not.toBeNull();
    expect(eingabe('iban').value).toBe(ANDERE);
  });

  it('hakt die Rechnung ab und zeigt dann keinen Code mehr', async () => {
    await oeffne(sicher);
    [...seite().querySelectorAll('button')]
      .find((knopf) => knopf.textContent?.trim() === 'Bezahlt')!
      .click();
    const anfrage = http.expectOne('/api/dokumente/7/fristen/a/erledigt');
    expect(anfrage.request.body).toEqual({ erledigt: true });
    anfrage.flush(null);
    const erledigt = { person: 'Max', am: '2026-12-24' };
    await beantworte({ ...sicher, frist: { ...frist, erledigt } });
    expect(text('.hinweis')).toEqual(['Als bezahlt gekennzeichnet am 24. Dezember 2026 von Max']);
    expect(seite().querySelector('svg.code, dl')).toBeNull();
    expect(text('button')).toEqual(['Wieder öffnen']);
  });

  it('fragt nach einer Buchung, die passen könnte, und zeigt danach, womit bezahlt ist', async () => {
    await oeffne(sicher, { vorschlaege: [buchung] });
    expect(text('app-buchungsvorschlaege .was')).toEqual([
      '1.234,50 € am 22. Dezember 2026 · Autohaus Beispiel GmbH47-11',
    ]);
    expect(text('app-buchungsvorschlaege button')).toEqual(['Passt', 'Passt nicht']);
    seite().querySelector<HTMLElement>('app-buchungsvorschlaege button')!.click();
    const anfrage = http.expectOne('/api/dokumente/7/buchungen/v1');
    expect(anfrage.request.body).toEqual({ passt: true });
    anfrage.flush(null);

    const erledigt = { person: 'Erika', am: '2026-12-25' };
    await beantworte({ ...sicher, frist: { ...frist, erledigt } }, { zugeordnet: [buchung] });
    expect(text('h2')).toEqual(['Bezahlt mit dieser Buchung']);
    expect(text('app-buchungsvorschlaege button')).toEqual(['Passt nicht']);
    seite().querySelector<HTMLElement>('app-buchungsvorschlaege button')!.click();
    const doch = http.expectOne('/api/dokumente/7/buchungen/v1');
    expect(doch.request.body).toEqual({ passt: false });
    doch.flush(null);
    await beantworte(sicher);
    expect(text('[role=status]')).toEqual(['Die Buchung gehört nicht zu Reifenwechsel.']);
    expect(document.activeElement).toBe(seite().querySelector('[role=status]'));
  });

  it('sagt bei einer Gutschrift, dass nichts zu bezahlen ist', async () => {
    await oeffne({ ...sicher, code: undefined, hindernis: 'GUTSCHRIFT' });
    expect(text('.hinweis')).toEqual(['Das ist eine Gutschrift. Hier ist nichts zu bezahlen.']);
    expect(seite().querySelector('form, dl')).toBeNull();
  });
});
