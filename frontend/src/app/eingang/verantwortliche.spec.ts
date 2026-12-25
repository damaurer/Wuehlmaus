import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component, signal } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, RouterOutlet, provideRouter } from '@angular/router';
import { Anmeldung } from '../anmeldung/anmeldung';
import { routes } from '../app.routes';

@Component({ imports: [RouterOutlet], template: '<router-outlet />' })
class Rahmen {}

const KEINE = { personen: [], gruppen: [] };
const ordner = [
  { id: 'o1', pfad: ['Erika'], regel: { personen: ['p1'], gruppen: ['g1'] }, ohneZugriff: ['Max'] },
  { id: 'o2', pfad: ['Erika', 'Bank'], regel: KEINE, ohneZugriff: [] },
  { id: 'o3', pfad: ['Max'], regel: KEINE, ohneZugriff: [] },
];
const arten = [
  { id: 'a1', art: 'Brief', regel: KEINE, ohneZugriff: [] },
  { id: 'a2', art: 'Rechnung', regel: { personen: ['p2'], gruppen: [] }, ohneZugriff: [] },
];
const WARNUNG = {
  text: {
    schluessel: 'verantwortung.ohneZugriff',
    werte: { anzahl: 1, namen: 'Max', ziel: 'ordner' },
  },
};

describe('Verantwortliche', () => {
  let http: HttpTestingController;
  let bild: ComponentFixture<unknown>;
  const seite = () => bild.nativeElement as HTMLElement;
  const text = () => seite().textContent!.replace(/\s+/g, ' ');
  const abschnitt = (nr: number) => seite().querySelectorAll('section')[nr];
  const knopf = (name: string) =>
    [...seite().querySelectorAll('button')].find(
      (k) => (k.getAttribute('aria-label') ?? k.textContent?.trim()) === name,
    )!;
  const feld = (name: string) =>
    [...seite().querySelectorAll('label')]
      .find((l) => l.textContent?.trim() === name)!
      .querySelector('input')!;

  async function zeichne() {
    await new Promise((weiter) => setTimeout(weiter));
    bild.detectChanges();
  }

  async function beantworte(adresse: string, antwort: object | null, status = 200) {
    const anfrage = await vi.waitFor(() => {
      bild.detectChanges();
      return http.expectOne((a) => a.urlWithParams === adresse);
    });
    anfrage.flush(antwort, { status, statusText: String(status) });
    await zeichne();
    return anfrage.request;
  }

  /** Fragt das Formular genauso wie die Seite. */
  async function beantworteNamen() {
    await zeichne();
    for (const a of http.match('/api/personen/namen')) {
      a.flush([
        { id: 'p1', name: 'Erika' },
        { id: 'p2', name: 'Max' },
      ]);
    }
    for (const a of http.match('/api/gruppen/namen')) {
      a.flush([{ id: 'g1', name: 'Eltern', mitglieder: [{ id: 'p2', name: 'Max' }] }]);
    }
    await zeichne();
  }

  async function oeffne(rolle: 'NUTZER' | 'VERWALTER', inhalt = { ordner, arten }) {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter(routes),
        { provide: Anmeldung, useValue: { person: signal({ id: 'p1', name: 'Erika', rolle }) } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
    bild = TestBed.createComponent(Rahmen);
    await TestBed.inject(Router).navigateByUrl('/eingang/verantwortliche');
    await beantworte('/api/verantwortliche', inhalt);
    await beantworteNamen();
  }

  async function waehle(nr: number, id: string) {
    const wahl = abschnitt(nr).querySelector('select')!;
    wahl.value = id;
    wahl.dispatchEvent(new Event('change'));
    await beantworteNamen();
  }

  it('zeigt, was festgelegt ist und wer nichts davon hat', async () => {
    await oeffne('NUTZER');
    expect(abschnitt(0).querySelectorAll('li')).toHaveLength(1);
    expect(text()).toContain('Kümmert sich: Erika und Eltern');
    expect(text()).toContain('Max darf diesen Ordner nicht sehen und bekommt dazu keine Hinweise.');
    expect(abschnitt(1).textContent).toContain('Kümmert sich: Max');
    expect(abschnitt(1).textContent).toContain('Das legt der Verwalter fest.');
    expect(abschnitt(1).querySelectorAll('button, select')).toHaveLength(0);
  });

  it('sagt, was bisher von oben gilt, und fragt nach, wenn jemand keinen Zugriff hat', async () => {
    await oeffne('NUTZER');
    await waehle(0, 'o3');
    expect(text()).not.toContain('Bisher gilt hier');
    await waehle(0, 'o2');
    expect(text()).toContain('Bisher gilt hier, was für Erika festgelegt ist: Erika und Eltern');
    expect(text()).toContain('Wer kümmert sich um Erika / Bank?');

    feld('Max').click();
    knopf('Speichern').click();
    const nachher = { personen: ['p2'], gruppen: [] };
    const erste = await beantworte('/api/verantwortliche/ordner/o2', WARNUNG, 409);
    expect(erste.body).toEqual({ vorher: KEINE, nachher });
    expect(seite().querySelector('form')!.textContent).toContain('Max darf diesen Ordner nicht');

    // Wer danach noch etwas ändert, wird wieder gefragt.
    feld('Erika').click();
    await zeichne();
    expect(knopf('Trotzdem speichern')).toBeUndefined();
    knopf('Speichern').click();
    await beantworte('/api/verantwortliche/ordner/o2', WARNUNG, 409);
    knopf('Trotzdem speichern').click();
    const letzte = await beantworte('/api/verantwortliche/ordner/o2', null, 204);
    expect(letzte.body).toEqual({
      vorher: KEINE,
      nachher: { personen: ['p2', 'p1'], gruppen: [] },
      bestaetigt: true,
    });
    await beantworte('/api/verantwortliche', { ordner, arten });
    expect(text()).toContain('Gespeichert. Es gilt ab sofort.');
    expect(seite().querySelector('form')).toBeNull();
    expect(document.activeElement?.getAttribute('role')).toBe('status');
  });

  it('lässt den Verwalter auch Arten ändern und lädt neu, wenn jemand schneller war', async () => {
    await oeffne('VERWALTER');
    knopf('Ändern, wer sich um Rechnung kümmert').click();
    await beantworteNamen();
    expect(feld('Max').checked).toBe(true);
    feld('Max').click();
    knopf('Speichern').click();
    const anfrage = await beantworte(
      '/api/verantwortliche/arten/a2',
      { text: { schluessel: 'verantwortung.fehler.inzwischenGeaendert' } },
      412,
    );
    expect(anfrage.body.nachher).toEqual(KEINE);
    await beantworte('/api/verantwortliche', { ordner, arten: [] });
    expect(text()).toContain('Inzwischen hat jemand die Verantwortlichen geändert.');
    expect(text()).toContain('Für keine Art ist etwas festgelegt.');
  });
});
