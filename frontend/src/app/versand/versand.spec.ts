import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, RouterOutlet, provideRouter } from '@angular/router';
import { routes } from '../app.routes';

const KARTE = '/api/versand/k1';
const karte = {
  id: 'k1',
  postfach: 'p1',
  absender: 'erika@example.org',
  empfaenger: 'max@example.com',
  betreff: 'Mietvertrag',
  text: 'Hallo Max,\nanbei.',
  anhaenge: [{ dokument: 7, name: 'Mietvertrag.pdf', groesse: 12_300 }],
  warnungen: [
    { schluessel: 'versand.warnung.unbekannt', werte: { adresse: 'max@example.com' } },
    {
      schluessel: 'versand.warnung.angabe',
      werte: { was: 'IBAN', wert: 'DE02 1203 0000 0000 2020 51' },
    },
  ],
  erlaubt: true,
  pruefwert: 'abc',
  zustand: 'OFFEN',
  am: '2026-01-02T10:00:00Z',
  kopie: false,
  wirdGesucht: false,
};
const postfach = (id: string, senden = true) => ({ id, adresse: `${id}@example.org`, senden });

@Component({ imports: [RouterOutlet], template: '<router-outlet />' })
class Rahmen {}

describe('E-Mails verschicken', () => {
  let http: HttpTestingController;
  let rahmen: ComponentFixture<Rahmen>;
  const seite = () => rahmen.nativeElement as HTMLElement;
  const inhalt = () => seite().textContent!.replace(/\s+/g, ' ');
  const knoepfe = () =>
    [...seite().querySelectorAll('main button, app-seite button')].map((k) =>
      k.textContent!.trim(),
    );
  const feld = (name: string) =>
    seite().querySelector<HTMLInputElement | HTMLSelectElement>(`[name=${name}]`)!;

  async function beantworte(url: string, antwort: object) {
    const anfrage = await vi.waitFor(() => {
      rahmen.detectChanges();
      return http.expectOne({ method: 'GET', url });
    });
    anfrage.flush(antwort);
    await beruhige();
  }

  async function beruhige() {
    await new Promise((weiter) => setTimeout(weiter));
    rahmen.detectChanges();
  }

  async function klicke(name: string) {
    [...seite().querySelectorAll('button')]
      .find((k) => (k.getAttribute('aria-label') ?? k.textContent!.trim()) === name)!
      .click();
    await beruhige();
  }

  async function oeffne(anders: object = {}) {
    await TestBed.inject(Router).navigateByUrl('/versand/k1');
    await beantworte(KARTE, { ...karte, ...anders });
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter(routes)],
    });
    http = TestBed.inject(HttpTestingController);
    rahmen = TestBed.createComponent(Rahmen);
  });

  afterEach(() => {
    rahmen.destroy();
    http.verify();
  });

  it('beginnt beim Dokument und schickt damit noch nichts hinaus', async () => {
    await TestBed.inject(Router).navigateByUrl('/versand/neu?dokument=7');
    await beantworte('/api/dokumente/7', { dokument: { nummer: 7, titel: 'Mietvertrag' } });
    await beantworte('/api/postfaecher', {
      moeglich: true,
      postfaecher: [postfach('aus', false), postfach('p1')],
    });
    expect(feld('postfach').value).toBe('p1');
    expect(feld('postfach').querySelectorAll('option')).toHaveLength(1);
    expect(feld('betreff').value).toBe('Mietvertrag');
    feld('empfaenger').value = 'max@example.com';
    feld('text').value = 'Hallo Max';
    await klicke('Weiter zur Vorschau');
    const anfrage = http.expectOne({ method: 'POST', url: '/api/versand' });
    expect(anfrage.request.body).toEqual({
      postfach: 'p1',
      empfaenger: 'max@example.com',
      betreff: 'Mietvertrag',
      text: 'Hallo Max',
      dokumente: [7],
    });
    anfrage.flush({ id: 'k1' });
    await beantworte(KARTE, karte);
    expect(knoepfe()).toContain('Jetzt senden');
  });

  it('lässt bei mehreren Postfächern niemanden das falsche übersehen', async () => {
    await TestBed.inject(Router).navigateByUrl('/versand/neu');
    await beantworte('/api/postfaecher', {
      moeglich: true,
      postfaecher: [postfach('p1'), postfach('p2')],
    });
    expect(feld('postfach').value).toBe('');
    expect(feld('postfach').required).toBe(true);
  });

  it('zeigt alles, was hinausgeht, und bestätigt genau diese Fassung', async () => {
    await oeffne();
    for (const teil of [
      'erika@example.org',
      'max@example.com',
      'Mietvertrag.pdf (12 KB)',
      'Hallo Max, anbei.',
      'noch nie Kontakt',
      'IBAN DE02 1203 0000 0000 2020 51',
    ]) {
      expect(inhalt()).toContain(teil);
    }
    await klicke('Jetzt senden');
    const anfrage = http.expectOne({ method: 'POST', url: `${KARTE}/bestaetigung` });
    expect(anfrage.request.body).toEqual({ pruefwert: 'abc' });
    anfrage.flush(null);
    await beantworte(KARTE, { ...karte, zustand: 'WARTET' });
    expect(inhalt()).toContain('Geht gleich hinausBestätigt.');
    expect(knoepfe()).toEqual([]);
  });

  it('zeigt eine Karte neu, die sich inzwischen geändert hat', async () => {
    await oeffne();
    await klicke('Jetzt senden');
    http
      .expectOne(`${KARTE}/bestaetigung`)
      .flush(
        { text: { schluessel: 'versand.fehler.geaendert', werte: {} } },
        { status: 409, statusText: 'Fehler' },
      );
    await beantworte(KARTE, { ...karte, pruefwert: 'neu' });
    expect(seite().querySelector('[role=alert]')?.textContent).toContain('noch einmal an');
    await klicke('Jetzt senden');
    expect(http.expectOne(`${KARTE}/bestaetigung`).request.body).toEqual({ pruefwert: 'neu' });
  });

  it('bietet beim Ändern kein Senden an', async () => {
    await oeffne();
    await klicke('Ändern');
    await beantworte('/api/postfaecher', { moeglich: true, postfaecher: [postfach('p1')] });
    expect(knoepfe()).not.toContain('Jetzt senden');
    await klicke('Anhang Mietvertrag.pdf entfernen');
    await klicke('Änderung ansehen');
    const anfrage = http.expectOne({ method: 'PUT', url: KARTE });
    expect(anfrage.request.body).toMatchObject({ dokumente: [], text: 'Hallo Max,\nanbei.' });
    anfrage.flush(null);
    await beantworte(KARTE, { ...karte, anhaenge: [], pruefwert: 'neu' });
    expect(knoepfe()).toContain('Jetzt senden');
  });

  it('schickt nicht noch einmal, was vielleicht schon draußen ist', async () => {
    await oeffne({ zustand: 'UNKLAR', wirdGesucht: true });
    expect(knoepfe()).toEqual(['Im Postfach nachsehen', 'Als neue E-Mail vorbereiten']);
    await klicke('Im Postfach nachsehen');
    http.expectOne({ method: 'POST', url: `${KARTE}/suche` }).flush(null);
    await beantworte(KARTE, { ...karte, zustand: 'GESENDET', kopie: true });
    expect(inhalt()).toContain('Eine Kopie liegt in deinem Postfach');
    expect(seite().querySelector('[role=status]')?.textContent?.trim()).toBe('Verschickt');
    expect(knoepfe()).toEqual([]);
  });

  it('nennt im Postausgang, was schiefging', async () => {
    await TestBed.inject(Router).navigateByUrl('/versand');
    const eintrag = { ...karte, anhaenge: 1 };
    await beantworte('/api/versand', [
      { ...eintrag, fehler: { schluessel: 'versand.fehler.empfaenger', werte: {} } },
      { ...eintrag, id: 'k2', zustand: 'GESENDET' },
    ]);
    expect(
      [...seite().querySelectorAll('.zustand')].map((e) => [
        e.textContent,
        e.classList.contains('auffaellig'),
      ]),
    ).toEqual([
      ['Nicht verschickt', true],
      ['Verschickt', false],
    ]);
  });
});
