import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, RouterOutlet, provideRouter } from '@angular/router';
import { Anmeldung } from '../anmeldung/anmeldung';
import { routes } from '../app.routes';

const auszug = {
  dokument: {
    id: 'd7',
    nummer: 7,
    titel: 'Kontoauszug Oktober',
    absender: 'Bank Beispiel',
    gemeinsam: false,
    erstelltAm: '2026-11-02T10:00:00Z',
    datum: '2026-11-01',
    besitzer: ['Erika'],
    original: { zustand: 'UNBEKANNT', fragen: false, ort: [], ortEntfernt: false },
  },
  art: 'Kontoauszug',
  absender: 'Bank Beispiel',
  nummer: '3000',
  rhythmus: 'MONAT',
  zustand: 'ERWARTET',
  dokumente: 9,
  letztes: '2026-12-01',
  fehlt: ['2026-11-01'],
  entfallen: ['2026-07-01'],
  naechstes: '2027-01-01',
};
const police = {
  ...auszug,
  dokument: { ...auszug.dokument, nummer: 8, gemeinsam: true, besitzer: [] },
  art: 'Beitragsrechnung',
  absender: 'Versicherung Beispiel',
  nummer: undefined,
  rhythmus: 'JAHR',
  zustand: 'VORSCHLAG',
  fehlt: [],
  entfallen: [],
};
const abgeschaltet = { ...police, art: 'Abrechnung', zustand: 'AUS', naechstes: undefined };

@Component({ imports: [RouterOutlet], template: '<router-outlet />' })
class Rahmen {}

describe('Regelmäßige Dokumente', () => {
  let http: HttpTestingController;
  let rahmen: ComponentFixture<Rahmen>;
  const seite = () => rahmen.nativeElement as HTMLElement;
  const text = (auswahl: string) =>
    [...seite().querySelectorAll(auswahl)].map((e) => e.textContent?.replace(/\s+/g, ' ').trim());
  const knopf = (name: string) =>
    [...seite().querySelectorAll('button')].find((b) => b.textContent?.trim() === name)!;

  async function warte(methode: string, adresse: string) {
    return vi.waitFor(() => {
      rahmen.detectChanges();
      return http.expectOne((a) => a.method === methode && a.urlWithParams === adresse);
    });
  }

  async function beantworte(adresse: string, antwort: object) {
    (await warte('GET', adresse)).flush(antwort);
    await new Promise((weiter) => setTimeout(weiter));
    rahmen.detectChanges();
  }

  async function oeffne(...erwartungen: object[]) {
    await TestBed.inject(Router).navigateByUrl('/ueberblick/regelmaessig');
    await beantworte('/api/personen/namen', [{ id: 'e', name: 'Erika' }]);
    await beantworte('/api/erwartungen', erwartungen);
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter(routes)],
    });
    http = TestBed.inject(HttpTestingController);
    vi.spyOn(TestBed.inject(Anmeldung), 'person').mockReturnValue({
      id: 'e',
      name: 'Erika',
    } as never);
    rahmen = TestBed.createComponent(Rahmen);
  });

  afterEach(() => http.verify());

  it('zeigt zuerst, was fehlt, dann Vorschläge und auf Wunsch Abgeschaltetes', async () => {
    await oeffne(auszug, police, abgeschaltet);

    expect(text('h2')).toEqual(['Fehlt gerade', 'Soll die Wühlmaus darauf achten?']);
    expect(text('strong')).toEqual([
      'Kontoauszug · Bank Beispiel',
      'Beitragsrechnung · Versicherung Beispiel',
    ]);
    expect(text('.was .neben')[0]).toBe('Erika · Nummer endet auf 3000');
    expect(text('.fehlt')).toEqual(['Fehlt: etwa vom 1. November 2026']);
    expect(text('p[role=status]')).toContain(
      'Ein erwartetes Dokument fehlt. Vielleicht liegt es noch im Eingang oder auf dem Schreibtisch.',
    );
    knopf('Abgeschaltete zeigen (1)').click();
    rahmen.detectChanges();
    expect(text('strong').at(-1)).toBe('Abrechnung · Versicherung Beispiel');
  });

  it('schickt jede Entscheidung und lädt danach neu', async () => {
    await oeffne(auszug, police);

    knopf('Darauf achten').click();
    const erinnern = await warte('PUT', '/api/erwartungen/8');
    expect(erinnern.request.body).toEqual({ erinnern: true });
    erinnern.flush(null);
    await beantworte('/api/erwartungen', [auszug, { ...police, zustand: 'ERWARTET' }]);
    expect(text('h2')).toEqual(['Fehlt gerade', 'Darauf achtet die Wühlmaus']);

    knopf('Fehlt nicht').click();
    const entfallen = await warte('PUT', '/api/erwartungen/7/entfallen');
    expect(entfallen.request.body).toEqual({ tag: '2026-11-01', entfallen: true });
    entfallen.flush(null);
    await beantworte('/api/erwartungen', [auszug]);

    knopf('Fehlt doch').click();
    const doch = await warte('PUT', '/api/erwartungen/7/entfallen');
    expect(doch.request.body).toEqual({ tag: '2026-07-01', entfallen: false });
    doch.flush(null);
    await beantworte('/api/erwartungen', [auszug]);

    knopf('Kommt nicht mehr').click();
    const ende = await warte('PUT', '/api/erwartungen/7');
    expect(ende.request.body).toEqual({ erinnern: false });
    ende.flush(null);
    await beantworte('/api/erwartungen', [{ ...auszug, zustand: 'AUS', fehlt: [] }]);
    expect(text('p[role=status]')).toContain('Hier steht noch nichts.');
    expect(knopf('Abgeschaltete zeigen (1)')).toBeTruthy();
  });
});
