import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, RouterOutlet, provideRouter } from '@angular/router';
import { routes } from '../app.routes';

@Component({ imports: [RouterOutlet], template: '<router-outlet />' })
class Rahmen {}

const LAGE = '/api/umsortierung';
const vorschau = {
  id: 'u1',
  phase: 'VORSCHAU',
  angehalten: false,
  erstelltAm: '2026-01-02T10:00:00Z',
  offen: 3,
  ausgenommen: 0,
  verschoben: 0,
  geblieben: 0,
  zurueckgelegt: 0,
  nichtZurueck: 0,
};
const lage = (aktuell?: object, mehr = {}) => ({
  eingestellt: true,
  beschreibbar: true,
  befehle: [],
  ohneOrdner: 0,
  aktuell,
  fruehere: [],
  ...mehr,
});
const ORDNER = '/api/umsortierung/ordner?nach=NEU&seite=0';
const ordner = (ausgenommen = 0) => ({
  gesamt: 1,
  ordner: [{ ordner: 'Archiv/Gemeinsam/Bank/2025', dateien: 3, ausgenommen }],
});
const DATEIEN = '/api/umsortierung/dateien?nach=NEU&ordner=Archiv/Gemeinsam/Bank/2025&seite=0';
const auszug = {
  id: 'd1',
  nummer: 7,
  titel: 'Auszug',
  von: 'Alt/scan1.pdf',
  nach: 'Archiv/Gemeinsam/Bank/2025/Auszug.pdf',
  ausgenommen: false,
};

describe('Umsortieren', () => {
  let http: HttpTestingController;
  let rahmen: ComponentFixture<Rahmen>;
  const seite = () => rahmen.nativeElement as HTMLElement;
  const text = () => seite().textContent!.replace(/\s+/g, ' ');
  const knopf = (name: string) =>
    [...seite().querySelectorAll('button')].find(
      (k) => (k.getAttribute('aria-label') ?? k.textContent?.trim()) === name,
    );
  const haken = (name: string) =>
    seite().querySelector<HTMLInputElement>(`input[aria-label="${name}"]`)!;

  async function zeichne() {
    await new Promise((weiter) => setTimeout(weiter));
    rahmen.detectChanges();
  }

  async function druecke(name: string) {
    knopf(name)!.click();
    await zeichne();
  }

  async function beantworte(adresse: string, antwort: object | null, status = 200) {
    const anfrage = await vi.waitFor(() => {
      rahmen.detectChanges();
      return http.expectOne((a) => decodeURIComponent(a.urlWithParams) === adresse);
    });
    anfrage.flush(antwort, { status, statusText: String(status) });
    await zeichne();
    return anfrage.request;
  }

  async function oeffne(antwort: object) {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter(routes)],
    });
    http = TestBed.inject(HttpTestingController);
    rahmen = TestBed.createComponent(Rahmen);
    await TestBed.inject(Router).navigateByUrl('/dokumente/umsortieren');
    await beantworte(LAGE, antwort);
  }

  it('zeigt alt und neu, nimmt aus und gibt erst nach einer Rückfrage frei', async () => {
    await oeffne(lage(vorschau));
    await beantworte(ORDNER, ordner());
    expect(text()).toContain('3 Dateien sollen umziehen.');

    await druecke('Dateien in Archiv/Gemeinsam/Bank/2025 zeigen');
    await beantworte(DATEIEN, { gesamt: 1, dateien: [auszug] });
    expect([...seite().querySelectorAll('dd')].map((e) => e.textContent!.trim())).toEqual([
      'Alt/scan1.pdf',
      'Archiv/Gemeinsam/Bank/2025/Auszug.pdf',
    ]);

    haken('Auszug umziehen').click();
    const auswahl = await beantworte('/api/umsortierung/auswahl', null, 204);
    expect(auswahl.body).toEqual({ datei: 'd1', nach: 'NEU', ausgenommen: true });
    await beantworte(LAGE, lage({ ...vorschau, offen: 2, ausgenommen: 1 }));
    await beantworte(ORDNER, ordner(1));
    await beantworte(DATEIEN, { gesamt: 1, dateien: [{ ...auszug, ausgenommen: true }] });
    expect(haken('Auszug umziehen').checked).toBe(false);
    expect(haken('Ordner Archiv/Gemeinsam/Bank/2025 umziehen').indeterminate).toBe(true);
    expect(text()).toContain('Eine Datei ist ausgenommen und bleibt, wo sie ist.');

    await druecke('2 Dateien umziehen');
    http.expectNone('/api/umsortierung/u1/freigabe');
    expect(document.activeElement?.textContent).toContain('Sollen diese 2 Dateien umziehen?');
    await druecke('Abbrechen');
    await druecke('2 Dateien umziehen');
    await druecke('Ja, umziehen');
    const freigabe = await beantworte('/api/umsortierung/u1/freigabe', null, 204);
    expect(freigabe.body).toEqual({ dateien: 2 });
    await beantworte(LAGE, lage({ ...vorschau, phase: 'LAEUFT', offen: 1, verschoben: 1 }));
    expect(text()).toContain('1 von 2 erledigt');
    expect(knopf('Anhalten')).toBeDefined();
    http.verify();
  });

  it('nimmt einen ganzen Ordner aus', async () => {
    await oeffne(lage(vorschau));
    await beantworte(ORDNER, ordner());
    haken('Ordner Archiv/Gemeinsam/Bank/2025 umziehen').click();
    const auswahl = await beantworte('/api/umsortierung/auswahl', null, 204);
    expect(auswahl.body).toEqual({
      ordner: 'Archiv/Gemeinsam/Bank/2025',
      nach: 'NEU',
      ausgenommen: true,
    });
  });

  it('sagt, warum es angehalten hat, und nimmt alles zurück', async () => {
    const laeuft = {
      ...vorschau,
      phase: 'LAEUFT',
      angehalten: true,
      grund: { schluessel: 'umsortierung.grund.nichtErreichbar', werte: {} },
      verschoben: 2,
      offen: 1,
    };
    await oeffne(lage(laeuft));
    expect(text()).toContain('ist gerade nicht erreichbar');
    expect(knopf('Fortsetzen')).toBeDefined();
    await druecke('Alles zurücknehmen');
    await druecke('Ja, zurücknehmen');
    await beantworte('/api/umsortierung/u1/ruecknahme', null, 204);
    const zurueck = { ...vorschau, phase: 'ZURUECKGENOMMEN', zurueckgelegt: 1, nichtZurueck: 1 };
    await beantworte(LAGE, lage(zurueck));
    expect(text()).toContain('Eine Datei konnte nicht zurück.');
    expect(knopf('Rest zurücknehmen')).toBeDefined();
    await druecke('Dateien und Gründe zeigen');
    await beantworte('/api/umsortierung/u1/gebliebene?seite=0', {
      gesamt: 1,
      dateien: [{ ...auszug, grund: 'BELEGT' }],
    });
    expect(text()).toContain('Am alten Ort liegt inzwischen eine andere Datei.');
  });

  it('gibt ohne Schreibrechte nichts frei und nennt die Schritte am Gerät', async () => {
    await oeffne(
      lage(vorschau, {
        beschreibbar: false,
        zeile: 'WUEHLMAUS_BESTAND_RECHTE=rw',
        befehle: ['docker compose up -d --wait'],
      }),
    );
    await beantworte(ORDNER, ordner());
    expect(knopf('3 Dateien umziehen')).toBeUndefined();
    expect([...seite().querySelectorAll('code')].map((e) => e.textContent)).toEqual([
      'WUEHLMAUS_BESTAND_RECHTE=rw',
      'docker compose up -d --wait',
    ]);
  });
});
