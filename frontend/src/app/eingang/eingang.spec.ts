import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  type TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, RouterOutlet, provideRouter } from '@angular/router';
import { routes } from '../app.routes';

const vorschlag = (nummer: number, titel: string, mehr: object = {}) => ({
  dokument: {
    id: `d${nummer}`,
    nummer,
    titel,
    gemeinsam: false,
    erstelltAm: '2026-01-02T10:00:00Z',
    besitzer: ['Erika'],
    original: { zustand: 'UNBEKANNT', fragen: false, ort: [], ortEntfernt: false },
  },
  ordner: ['Erika', 'Bank', '2025'],
  einordnung: {
    id: `e${nummer}`,
    zustand: 'VORGESCHLAGEN',
    fristBis: '2026-01-09T10:00:00Z',
    unsicher: false,
    teilweiseGelesen: false,
    gruende: [],
    alternativen: [],
    ...mehr,
  },
});
const unsicher = vorschlag(7, 'Police', {
  unsicher: true,
  gruende: [{ art: 'LLM_UNSICHER' }],
  alternativen: [{ besitzerId: 'p2', besitzer: 'Max', kategorie: 'Versicherung' }],
});
const bank = { id: 'o1', ordner: ['Erika', 'Bank', '2025'], offen: 2 };
const steuern = { id: 'o2', ordner: ['Erika', 'Steuern', '2024'], offen: 1 };
const liste = {
  anzahl: { offen: 2, unsicher: 1 },
  ordner: [bank],
  vorschlaege: [unsicher, vorschlag(8, 'Kontoauszug')],
};
const leer = { anzahl: { offen: 0, unsicher: 0 }, ordner: [], vorschlaege: [] };

@Component({ imports: [RouterOutlet], template: '<router-outlet />' })
class Rahmen {}

describe('Eingang', () => {
  let http: HttpTestingController;
  let rahmen: ComponentFixture<Rahmen>;
  const seite = () => rahmen.nativeElement as HTMLElement;
  const text = (auswahl: string) =>
    [...seite().querySelectorAll(auswahl)].map((e) => e.textContent?.replace(/\s+/g, ' ').trim());
  const knopf = (name: string) =>
    [...seite().querySelectorAll('button')].find(
      (k) => (k.getAttribute('aria-label') ?? k.textContent?.trim()) === name,
    )!;

  async function oeffne(adresse: string) {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter(routes)],
    });
    http = TestBed.inject(HttpTestingController);
    rahmen = TestBed.createComponent(Rahmen);
    document.body.append(rahmen.nativeElement);
    await TestBed.inject(Router).navigateByUrl(adresse);
  }

  async function zeichne() {
    await new Promise((weiter) => setTimeout(weiter));
    rahmen.detectChanges();
  }

  async function beantworte(
    adresse: string,
    antwort: object | null,
    status = 200,
  ): Promise<TestRequest> {
    const anfrage = await vi.waitFor(() => {
      rahmen.detectChanges();
      return http.expectOne((a) => a.urlWithParams === adresse);
    });
    anfrage.flush(antwort, { status, statusText: String(status) });
    await zeichne();
    return anfrage;
  }

  it('zeigt, wohin etwas kam, bis wann es änderbar ist und was unsicher ist', async () => {
    await oeffne('/eingang');
    await beantworte('/api/vorschlaege?seite=0', liste);
    expect(text('.meldung [role=status]')).toEqual([
      '2 offene Vorschläge, bei einem ist sich die Wühlmaus nicht sicher.',
    ]);
    expect(text('h2')).toEqual(['Police', 'Kontoauszug']);
    expect(text('.ordner')[0]).toBe('Erika / Bank / 2025');
    expect(text('li')[0]).toContain('gilt ab 9. Januar 2026 als angenommen');
    expect(text('li .hinweis')).toHaveLength(1);
    expect(text('li .hinweis')[0]).toContain('Das LLM war sich');
  });

  it('lässt sich Ordner für Ordner durchsehen', async () => {
    await oeffne('/eingang');
    await beantworte('/api/vorschlaege?seite=0', { ...liste, ordner: [bank, steuern] });
    const wahl = () => seite().querySelector('select')!;
    expect([...wahl().options].map((o) => o.textContent.trim())).toEqual([
      'Alle Ordner',
      'Erika / Bank / 2025 (2)',
      'Erika / Steuern / 2024 (1)',
    ]);
    wahl().value = 'o2';
    wahl().dispatchEvent(new Event('change'));
    await beantworte('/api/vorschlaege?ordner=o2&seite=0', {
      anzahl: { offen: 1, unsicher: 0 },
      ordner: [bank, steuern],
      vorschlaege: [vorschlag(9, 'Bescheid')],
    });
    expect(wahl().value).toBe('o2');
    expect(text('h2')).toEqual(['Bescheid']);

    // Ist der Ordner durchgesehen, stehen wieder alle da.
    knopf('Passt so: Bescheid').click();
    await beantworte('/api/vorschlaege/bestaetigung', null);
    await beantworte('/api/vorschlaege?ordner=o2&seite=0', { ...leer, ordner: [bank] });
    await beantworte('/api/vorschlaege?seite=0', liste);
    expect(TestBed.inject(Router).url).toBe('/eingang');
    expect(text('h2')).toHaveLength(2);
    expect(seite().querySelector('select')).toBeNull();
  });

  it('sagt, wohin das LLM ein Dokument des Ersatzmodells legen würde, und verschiebt es dorthin', async () => {
    await oeffne('/eingang');
    await beantworte('/api/zustand', {
      bereit: true,
      hinweise: [],
      ersatzbetrieb: {
        fehltSeit: '2026-01-02T10:00:00Z',
        uebernimmtAb: '2026-01-03T10:00:00Z',
        uebernommen: false,
        einordnen: 2,
        auslesen: 0,
        nachpruefen: 1,
      },
    });
    const nachgeprueft = vorschlag(9, 'Bescheid', {
      unsicher: true,
      gruende: [{ art: 'ANDERS_NACHGEPRUEFT' }],
      alternativen: [{ besitzerId: 'p2', besitzer: 'Max', kategorie: 'Steuern', jahr: 2024 }],
    });
    await beantworte('/api/vorschlaege?seite=0', {
      anzahl: { offen: 1, unsicher: 1 },
      ordner: [bank],
      vorschlaege: [nachgeprueft],
    });
    const [stand] = text('app-ersatzbetrieb');
    expect(stand).toContain('Das eingestellte LLM fehlt seit 2. Januar 2026');
    expect(stand).toContain('2 Dokumente warten auf einen Ordner.');
    expect(stand).toContain('Bleibt es länger weg, ordnet ab 3. Januar 2026');
    expect(stand).toContain('1 Dokument vom Ersatzmodell prüft das LLM nach');
    expect(text('li .hinweis')[0]).toContain('Vorschlag des LLM: Max / Steuern / 2024');

    knopf('Ändern: Bescheid').click();
    for (const personen of http.match('/api/personen/namen')) {
      personen.flush([{ id: 'p2', name: 'Max' }]);
    }
    await vi.waitFor(() => {
      rahmen.detectChanges();
      expect(seite().querySelector('form')).not.toBeNull();
    });
    await beantworte('/api/personen/namen', [{ id: 'p2', name: 'Max' }]);
    await beantworte('/api/kategorien', ['Bank', 'Steuern']);
    knopf('Max / Steuern / 2024').click();
    const anfrage = await beantworte('/api/dokumente/verschiebung', null, 204);
    expect(JSON.parse(JSON.stringify(anfrage.request.body))).toEqual({
      dokumente: [{ nummer: 9, einordnung: 'e9' }],
      besitzer: 'p2',
      kategorie: 'Steuern',
      jahr: 2024,
    });
  });

  it('bestätigt einen Vorschlag und lädt neu', async () => {
    await oeffne('/eingang');
    await beantworte('/api/vorschlaege?seite=0', liste);
    knopf('Passt so: Police').click();
    knopf('Passt so: Police').click();
    const anfrage = await beantworte('/api/vorschlaege/bestaetigung', null, 204);
    expect(anfrage.request.body).toEqual({ dokumente: [{ nummer: 7, einordnung: 'e7' }] });
    await beantworte('/api/vorschlaege?seite=0', leer);
    expect(text('.meldung [role=status]')).toEqual([
      'Der Vorschlag ist bestätigt. Gerade ist kein Vorschlag offen.',
    ]);
    expect(document.activeElement?.className).toBe('meldung');

    knopf('Vorschläge zu allen Dokumenten zeigen').click();
    await beantworte('/api/vorschlaege?alle=true&seite=0', liste);
  });

  it('ändert den Ordner für mehrere auf einmal', async () => {
    await oeffne('/eingang');
    await beantworte('/api/vorschlaege?seite=0', liste);
    seite().querySelector<HTMLInputElement>('.auswahl input')!.click();
    await zeichne();
    expect(text('.auswahl label')).toEqual(['2 ausgewählt']);
    knopf('Ändern: alle ausgewählten').click();
    for (const personen of http.match('/api/personen/namen')) {
      personen.flush([{ id: 'p2', name: 'Max' }]);
    }
    await vi.waitFor(() => {
      rahmen.detectChanges();
      expect(seite().querySelector('form')).not.toBeNull();
    });
    await beantworte('/api/personen/namen', [{ id: 'p2', name: 'Max' }]);
    await beantworte('/api/kategorien', ['Bank', 'Versicherung']);
    seite().querySelector<HTMLSelectElement>('select[name=besitzer]')!.value = 'gemeinsam';
    seite().querySelector<HTMLInputElement>('input[name=jahr]')!.value = '2024';
    knopf('Verschieben').click();
    const anfrage = await beantworte('/api/dokumente/verschiebung', null, 204);
    expect(JSON.parse(JSON.stringify(anfrage.request.body))).toEqual({
      dokumente: [
        { nummer: 7, einordnung: 'e7' },
        { nummer: 8, einordnung: 'e8' },
      ],
      gemeinsam: true,
      jahr: 2024,
    });
    await beantworte('/api/vorschlaege?seite=0', leer);
    expect(text('.meldung [role=status]')[0]).toContain('2 Dokumente sind verschoben.');
  });

  it('fragt nach, bevor mehr Personen etwas sehen', async () => {
    await oeffne('/eingang');
    await beantworte('/api/vorschlaege?seite=0', liste);
    http.match('/api/personen/namen').forEach((a) => a.flush([]));
    knopf('Ändern: Police').click();
    await vi.waitFor(() => {
      rahmen.detectChanges();
      expect(seite().querySelector('form')).not.toBeNull();
    });
    await beantworte('/api/personen/namen', [{ id: 'p2', name: 'Max' }]);
    await beantworte('/api/kategorien', ['Bank', 'Versicherung']);

    knopf('Max / Versicherung').click();
    const nachfrage = {
      text: {
        schluessel: 'vorschlag.mehrSichtbar',
        werte: { anzahl: 1, namen: 'Max', dokumente: 1 },
      },
    };
    const erste = await beantworte('/api/dokumente/verschiebung', nachfrage, 409);
    expect(erste.request.body).toMatchObject({ besitzer: 'p2', kategorie: 'Versicherung' });
    expect(erste.request.body.sichtBestaetigt).toBeUndefined();
    expect(text('form [role=alert]')).toEqual(['Danach kann auch Max ein Dokument sehen.']);
    knopf('Trotzdem verschieben').click();
    const zweite = await beantworte('/api/dokumente/verschiebung', nachfrage, 409);
    expect(zweite.request.body.sichtBestaetigt).toBe(true);

    // Ein anderes Ziel ist noch nicht bestätigt.
    const kategorie = seite().querySelector<HTMLSelectElement>('select[name=kategorie]')!;
    kategorie.value = 'Bank';
    kategorie.dispatchEvent(new Event('input', { bubbles: true }));
    await zeichne();
    expect(knopf('Trotzdem verschieben')).toBeUndefined();

    knopf('Verschieben').click();
    const veraltet = { text: { schluessel: 'vorschlag.fehler.inzwischenGeaendert', werte: {} } };
    await beantworte('/api/dokumente/verschiebung', veraltet, 412);
    await beantworte('/api/vorschlaege?seite=0', liste);
    expect(text('.meldung [role=alert]')[0]).toContain('Inzwischen hat sich');
    expect(seite().querySelector('form')).toBeNull();
  });

  it('beginnt vorn, wenn es den gewünschten Teil nicht mehr gibt', async () => {
    await oeffne('/eingang?teil=3');
    await beantworte('/api/vorschlaege?seite=2', { ...liste, vorschlaege: [] });
    await beantworte('/api/vorschlaege?seite=0', liste);
    expect(text('h2')).toHaveLength(2);
  });
});
