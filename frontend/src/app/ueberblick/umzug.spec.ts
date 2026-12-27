import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, RouterOutlet, provideRouter } from '@angular/router';
import { Anmeldung } from '../anmeldung/anmeldung';
import { routes } from '../app.routes';

const grund = (art: string, mehr: object) => ({ art, vermutlichBeendet: false, ...mehr });
const empfaenger = (name: string, stand: string, mehr: object = {}) => ({
  schluessel: `absender:${name}`,
  name,
  stand,
  sicher: true,
  dokument: 7,
  gruende: [grund('VERTRAG', { titel: 'Strom', dokument: 7 })],
  ...mehr,
});
const leer = { angaben: [], empfaenger: [] };
const voll = {
  wechsel: { anschrift: 'Ahornweg 7, 12345 Musterstadt', gueltigAb: '2027-01-15' },
  angaben: [{ art: 'ANSCHRIFT', wert: 'Ahornweg 7, 12345 Musterstadt', eingetragen: false }],
  konten: { von: '2026-01-01', bis: '2026-12-01' },
  empfaenger: [
    empfaenger('Stadtwerke', 'OFFEN'),
    empfaenger('Hamsterfit', 'OFFEN', {
      schluessel: 'zahlung:hamsterfit',
      dokument: undefined,
      gruende: [
        grund('ZAHLUNG', { titel: 'HF Studio', tag: '2026-12-01', betrag: 29.9, waehrung: 'EUR' }),
      ],
    }),
    empfaenger('Altes Abo', 'OFFEN', { sicher: false }),
    empfaenger('Finanzamt', 'VERSCHICKT', { am: '2026-12-20' }),
    empfaenger('Bank', 'ERLEDIGT', { am: '2026-12-21' }),
    empfaenger('Verein', 'NICHT_NOETIG', { am: '2026-12-21' }),
  ],
};

@Component({ imports: [RouterOutlet], template: '<router-outlet />' })
class Rahmen {}

describe('Umzug', () => {
  let http: HttpTestingController;
  let rahmen: ComponentFixture<Rahmen>;
  const seite = () => rahmen.nativeElement as HTMLElement;
  const text = (auswahl: string) =>
    [...seite().querySelectorAll(auswahl)].map((e) => e.textContent?.replace(/\s+/g, ' ').trim());
  const bedienbar = (name: string) =>
    [...seite().querySelectorAll<HTMLElement>('button, a')].find(
      (b) => (b.getAttribute('aria-label') ?? b.textContent?.trim()) === name,
    );

  async function warte(methode: string, adresse: string) {
    return vi.waitFor(() => {
      rahmen.detectChanges();
      return http.expectOne((a) => a.method === methode && a.urlWithParams === adresse);
    });
  }

  async function beantworte(antwort: object) {
    (await warte('GET', '/api/mitteilungen')).flush(antwort);
    await new Promise((weiter) => setTimeout(weiter));
    rahmen.detectChanges();
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideRouter(routes), provideHttpClient(), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpTestingController);
    vi.spyOn(TestBed.inject(Anmeldung), 'person').mockReturnValue({
      id: 'e',
      name: 'Erika',
    } as never);
    rahmen = TestBed.createComponent(Rahmen);
    void TestBed.inject(Router).navigateByUrl('/ueberblick/umzug');
  });

  afterEach(() => http.verify());

  it('fragt zuerst, was sich ändert', async () => {
    await beantworte(leer);
    expect(text('h2')).toEqual(['Was ändert sich?']);
    seite().querySelector<HTMLInputElement>('[name=anschrift]')!.value = 'Ahornweg 7';
    seite().querySelector<HTMLInputElement>('[name=gueltigAb]')!.value = '2027-01-15';
    bedienbar('Liste erstellen')!.click();
    const senden = await warte('PUT', '/api/mitteilungen');
    expect(senden.request.body).toEqual({
      anschrift: 'Ahornweg 7',
      iban: '',
      gueltigAb: '2027-01-15',
    });
    senden.flush(null);
    await beantworte(voll);
    expect(text('h2')).toContain('Noch offen');
  });

  it('zeigt jeden mit Begründung unter seinem Stand', async () => {
    await beantworte(voll);
    expect(text('h2')).toEqual([
      'Was ändert sich?',
      'Noch offen',
      'Vielleicht auch',
      'Verschickt',
      'Erledigt',
      'Nicht nötig',
      'Meine Angaben ändern',
    ]);
    expect(text('h3')).toEqual([
      'Stadtwerke',
      'Hamsterfit',
      'Altes Abo',
      'Finanzamt',
      'Bank',
      'Verein',
    ]);
    expect(text('app-empfaengerkarte ul')[0]).toBe('Vertrag: Strom');
    expect(text('app-empfaengerkarte ul')[1]).toMatch(
      /^Regelmäßige Zahlung an „HF Studio“, zuletzt 29,90\s€ am 1\. Dezember 2026$/,
    );
    expect(text('section')[1]).toContain('2 Empfänger sind noch offen.');
    expect(bedienbar('Schreiben vorbereiten: Stadtwerke')!.getAttribute('href')).toBe(
      '/dokumente/7/schreiben/aenderung',
    );
    // Ohne Dokument gibt es kein Schreiben, der Name steht aber schon im Formular.
    expect(bedienbar('Schreiben vorbereiten: Hamsterfit')).toBeUndefined();
    expect(bedienbar('Vertrag anlegen: Hamsterfit')!.getAttribute('href')).toBe(
      '/ueberblick/vertraege/neu?name=Hamsterfit',
    );
  });

  it('vermerkt jeden einzeln', async () => {
    await beantworte(voll);
    bedienbar('Ist erledigt: Finanzamt')!.click();
    const senden = await warte('PUT', '/api/mitteilungen/stand');
    expect(senden.request.body).toEqual({ empfaenger: 'absender:Finanzamt', stand: 'ERLEDIGT' });
    senden.flush(null);
    await beantworte(voll);
    expect(text('p[tabindex]')).toEqual(['„Finanzamt“ ist erledigt.']);
  });

  it('übernimmt die neuen Werte in „Meine Angaben“ und sagt, wenn Kontobewegungen fehlen', async () => {
    await beantworte({ ...voll, konten: undefined });
    expect(text('.hinweis').join()).toContain('kennt keine Kontobewegungen');
    bedienbar('Ab 15. Januar 2027 übernehmen')!.click();
    (await warte('POST', '/api/mitteilungen/angaben')).flush(null);
    await beantworte({ ...voll, angaben: [{ ...voll.angaben[0], eingetragen: true }] });
    expect(bedienbar('Ab 15. Januar 2027 übernehmen')).toBeUndefined();
    expect(text('section').at(-1)).toContain('stehen schon in „Meine Angaben“');
  });

  it('beendet die Liste erst nach einer Rückfrage', async () => {
    await beantworte(voll);
    bedienbar('Liste beenden')!.click();
    rahmen.detectChanges();
    bedienbar('Ja, beenden')!.click();
    (await warte('DELETE', '/api/mitteilungen')).flush(null);
    await beantworte(leer);
    expect(text('h2')).toEqual(['Was ändert sich?']);
  });
});
