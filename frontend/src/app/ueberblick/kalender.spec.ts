import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  type TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, RouterOutlet, provideRouter } from '@angular/router';
import { Anmeldung } from '../anmeldung/anmeldung';
import { routes } from '../app.routes';

const eintrag = (tag: string, titel: string, mehr: object = {}) => ({
  tag,
  tage: 5,
  art: 'SONSTIGE',
  dokument: {
    id: titel,
    nummer: 7,
    titel,
    gemeinsam: false,
    erstelltAm: '2026-01-02T10:00:00Z',
    besitzer: ['Erika'],
    original: { zustand: 'UNBEKANNT', fragen: false, ort: [], ortEntfernt: false },
  },
  angabe: {
    id: titel,
    dokument: 7,
    art: 'DATUM',
    bezeichnung: 'Termin',
    wert: tag,
    pruefung: 'TEXT',
    vomBild: false,
    personen: [],
    gemeinsam: false,
    zugeordnet: false,
    seite: 1,
    anfang: 0,
    ende: 5,
  },
  ...mehr,
});
const kauf = {
  name: 'Waschmaschine',
  beleg: { nummer: 12, titel: 'Beleg' },
  garantie: {
    eingetragenAbgelaufen: false,
    funde: [{ bis: '2027-01-20' }, { bis: '2027-01-20' }, { bis: '2028-01-20' }, {}],
  },
};

@Component({ imports: [RouterOutlet], template: '<router-outlet />' })
class Rahmen {}

describe('Kalender', () => {
  let http: HttpTestingController;
  let rahmen: ComponentFixture<Rahmen>;
  const seite = () => rahmen.nativeElement as HTMLElement;
  const knopf = (tag: string) => seite().querySelector<HTMLElement>(`[data-tag="${tag}"]`)!;
  const text = (auswahl: string) =>
    [...seite().querySelectorAll(auswahl)].map((e) => e.textContent?.replace(/\s+/g, ' ').trim());

  async function warte() {
    await new Promise((weiter) => setTimeout(weiter));
    rahmen.detectChanges();
  }

  async function anfrage(adresse: string): Promise<TestRequest> {
    return vi.waitFor(() => {
      rahmen.detectChanges();
      return http.expectOne((a) => a.urlWithParams === adresse);
    });
  }

  beforeEach(async () => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter(routes)],
    });
    http = TestBed.inject(HttpTestingController);
    vi.spyOn(TestBed.inject(Anmeldung), 'person').mockReturnValue({
      id: 'e',
      name: 'Erika',
    } as never);
    rahmen = TestBed.createComponent(Rahmen);
    document.body.append(rahmen.nativeElement);
    await TestBed.inject(Router).navigateByUrl('/ueberblick/kalender?monat=2027-01');
    (await anfrage('/api/personen/namen')).flush([{ id: 'e', name: 'Erika' }]);
    (await anfrage('/api/kaeufe')).flush([kauf]);
    (await anfrage('/api/kalender?von=2027-01-01&bis=2027-01-31')).flush([
      eintrag('2027-01-07', 'Elternabend', { art: 'TERMIN', uhrzeit: '19:30' }),
      eintrag('2027-01-20', 'Eins'),
      eintrag('2027-01-20', 'Zwei', { erledigt: { am: '2027-01-02' } }),
      eintrag('2027-01-20', 'Drei'),
    ]);
    await warte();
  });

  afterEach(() => {
    rahmen.nativeElement.remove();
    http.verify();
  });

  it('zeigt Fristen, Termine und Garantien an ihrem Tag', async () => {
    expect(text('h2')).toEqual(['Januar 2027']);
    expect(knopf('2027-01-07').textContent?.trim()).toBe('719:30 Elternabend');
    // Eine Garantie, die zweimal gleich dasteht, zählt einmal.
    expect(knopf('2027-01-20').getAttribute('aria-label')).toBe('20. Januar 2027, 4 Einträge');
    expect(knopf('2027-01-20').textContent).toContain('+2');
    expect(text('section [role=status]')).toContain('5 Einträge');
    expect(text('app-fristenliste .tag')[0]).toBe('7. Januar 202719:30 UhrIn 5 Tagen');

    knopf('2027-01-20').click();
    await warte();
    expect(knopf('2027-01-20').getAttribute('aria-pressed')).toBe('true');
    expect(text('app-fristenliste li')).toHaveLength(3);
    expect(text('section > ul li')).toEqual(['20. Januar 2027Garantie endet: Waschmaschine']);
  });

  it('lässt sich mit den Pfeiltasten bedienen, auch in den nächsten Monat', async () => {
    const druecke = (tag: string, key: string) =>
      knopf(tag).dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true }));
    expect(seite().querySelectorAll('td [tabindex="0"]')).toHaveLength(1);
    druecke('2027-01-01', 'ArrowDown');
    await warte();
    expect(document.activeElement).toBe(knopf('2027-01-08'));
    druecke('2027-01-31', 'ArrowRight');
    (await anfrage('/api/kalender?von=2027-02-01&bis=2027-02-28')).flush([]);
    await warte();
    expect(document.activeElement).toBe(knopf('2027-02-01'));
    expect(text('section [role=status]')).toContain('Hier steht nichts.');
  });
});
