import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, RouterOutlet, provideRouter } from '@angular/router';
import { Anmeldung } from '../anmeldung/anmeldung';
import { routes } from '../app.routes';

const dokument = (nummer: number, titel: string) => ({
  id: `d${nummer}`,
  nummer,
  titel,
  absender: 'Malerbetrieb Beispiel',
  gemeinsam: false,
  erstelltAm: '2025-11-02T10:00:00Z',
  datum: '2025-11-01',
  besitzer: ['Erika'],
  original: { zustand: 'UNBEKANNT', fragen: false, ort: [], ortEntfernt: false },
});
const maler = {
  dokument: dokument(7, 'Malerarbeiten'),
  thema: 'HANDWERKER',
  zustand: 'GESAMMELT',
  betrag: 1234.5,
  abgelesen: true,
};
const gleicher = {
  ...maler,
  dokument: dokument(8, 'Malerarbeiten, Kopie'),
  abgelesen: false,
  doppelt: 7,
};
const laptop = {
  dokument: dokument(9, 'Notebook'),
  thema: 'ARBEIT',
  zustand: 'VORGESCHLAGEN',
  abgelesen: false,
};
const mappe = {
  jahr: 2025,
  jahre: [2026, 2025, 2024],
  themen: [{ thema: 'HANDWERKER', summe: 2469, ohneBetrag: 0, belege: [maler, gleicher] }],
  vorschlaege: [laptop],
  ausgeschlossene: [{ ...laptop, dokument: dokument(10, 'Tastatur'), zustand: 'AUSGESCHLOSSEN' }],
  fehlende: [
    {
      dokument: dokument(3, 'Lohnsteuer 2024'),
      thema: 'EINKOMMEN',
      absender: 'Firma Beispiel',
      erwartet: '2026-01-17',
    },
  ],
};

@Component({ imports: [RouterOutlet], template: '<router-outlet />' })
class Rahmen {}

describe('Steuermappe', () => {
  let http: HttpTestingController;
  let rahmen: ComponentFixture<Rahmen>;
  const seite = () => rahmen.nativeElement as HTMLElement;
  const text = (auswahl: string) =>
    [...seite().querySelectorAll(auswahl)].map((e) => e.textContent?.replace(/\s+/g, ' ').trim());
  const knopf = (name: string) =>
    [...seite().querySelectorAll('button')].find(
      (b) => (b.getAttribute('aria-label') ?? b.textContent?.trim()) === name,
    )!;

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

  async function erledige(adresse: string, inhalt: object) {
    const aufruf = await warte('PUT', adresse);
    expect(aufruf.request.body).toEqual(inhalt);
    aufruf.flush(null);
    await beantworte('/api/steuermappe?jahr=2025', mappe);
  }

  /** So verlinkt der Chat. */
  async function oeffne() {
    await TestBed.inject(Router).navigateByUrl('/ueberblick/steuermappe/2025');
    await beantworte('/api/personen/namen', [{ id: 'e', name: 'Erika' }]);
    await beantworte('/api/steuermappe?jahr=2025', mappe);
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

  it('zeigt Themen mit Summen, was fehlt und Vorschläge', async () => {
    await oeffne();

    expect(text('h2')).toEqual(['In der Mappe', 'Vermutlich fehlt noch', 'Gehört das dazu?']);
    expect(text('summary')).toEqual(['Handwerker und Hilfen im Haushalt2 Belege2.469,00 €']);
    expect(text('p[role=status]')).toContain('2 Belege für 2025 sind in der Mappe.');
    expect(text('details .hinweis')).toEqual([
      'Diesen Betrag hat die Wühlmaus von einem Bild abgelesen. Vergleiche ihn mit dem Dokument.',
      'Vielleicht doppelt: Absender, Tag und Betrag sind gleich wie bei Dokument 7',
    ]);
    expect(text('.beleg .summe').at(-1)).toBe('ohne Betrag');
    expect(seite().querySelector('a[download]')?.getAttribute('href')).toBe(
      '/api/steuermappe/2025/paket?ngsw-bypass',
    );
  });

  it('wechselt Jahr und Person', async () => {
    await oeffne();
    const wahl = seite().querySelector('select')!;
    wahl.value = '2024';
    wahl.dispatchEvent(new Event('change'));
    const leer = { ...mappe, jahr: 2024, themen: [], vorschlaege: [], fehlende: [] };
    await beantworte('/api/steuermappe?jahr=2024', leer);
    expect(text('p[role=status]')).toContain('Für 2024 ist noch nichts in der Mappe.');
    expect(seite().querySelector('a[download]')).toBeNull();

    knopf('Alle').click();
    await beantworte('/api/steuermappe?alle=true&jahr=2024', { ...mappe, jahr: 2024 });
    expect(seite().querySelector('a[download]')?.getAttribute('href')).toBe(
      '/api/steuermappe/2024/paket?alle=true&ngsw-bypass',
    );
  });

  it('schickt jede Entscheidung und lädt danach neu', async () => {
    await oeffne();

    knopf('Aufnehmen: Notebook').click();
    await erledige('/api/dokumente/9/steuerbeleg', { wunsch: 'AUFNEHMEN' });
    expect(text('p[tabindex]')).toEqual(['„Notebook“ ist jetzt in der Mappe.']);

    knopf('Gehört nicht dazu: Malerarbeiten').click();
    await erledige('/api/dokumente/7/steuerbeleg', { wunsch: 'AUSSCHLIESSEN' });

    knopf('Fehlt nicht: Firma Beispiel').click();
    await erledige('/api/dokumente/3/steuerbeleg/nachfolger', { erwartet: false });

    knopf('Ausgeschlossene zeigen (1)').click();
    rahmen.detectChanges();
    expect(knopf('Aufnehmen: Tastatur')).toBeTruthy();
  });

  it.each([
    ['1.000,50', 1000.5],
    ['', undefined],
    ['viel', -1],
  ])('ändert Thema, Jahr und Betrag „%s“', async (eingabe, betrag) => {
    await oeffne();
    knopf('Angaben ändern: Malerarbeiten').click();
    rahmen.detectChanges();
    const formular = seite().querySelector('form')!;
    const feld = formular.querySelector<HTMLInputElement>('[name=betrag]')!;
    expect(feld.value).toBe('1234,50');
    expect(formular.querySelector('select')!.value).toBe('HANDWERKER');
    feld.value = eingabe;
    formular.dispatchEvent(new Event('submit'));
    await erledige('/api/dokumente/7/steuerbeleg', {
      wunsch: 'AUFNEHMEN',
      thema: 'HANDWERKER',
      jahr: 2025,
      ...(betrag === undefined ? {} : { betrag }),
    });
    expect(text('p[tabindex]')).toEqual(['Die Angaben zu „Malerarbeiten“ sind gespeichert.']);
    expect(seite().querySelector('form')).toBeNull();
  });
});
