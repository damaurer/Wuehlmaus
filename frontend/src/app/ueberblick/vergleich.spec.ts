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
  gemeinsam: false,
  erstelltAm: '2026-11-02T10:00:00Z',
  besitzer: ['Erika'],
  original: { zustand: 'UNBEKANNT', fragen: false, ort: [], ortEntfernt: false },
});
const stelle = (nummer: number, wert: number) => ({
  dokument: nummer,
  seite: 2,
  anfang: 5,
  ende: 17,
  wert,
});
const wert = (name: string, jetzt: number, vorher: number, prozent: number, mehr = {}) => ({
  name,
  einheit: 'EUR',
  jetzt: stelle(9, jetzt),
  vorher: stelle(4, vorher),
  prozent,
  hauptwert: false,
  auffaellig: false,
  ...mehr,
});
const abrechnung = {
  dokument: dokument(9, 'Betriebskosten 2025'),
  vorgaenger: dokument(4, 'Betriebskosten 2024'),
  zeitraum: { von: '2025-01-01', bis: '2025-12-31', tage: 365 },
  zeitraumVorher: { von: '2024-01-01', bis: '2024-12-31', tage: 366 },
  verschiedenLang: false,
  werte: [
    wert('Heizung', 1300, 1000, 30, { auffaellig: true }),
    wert('Aufzug', 300, 300, 0),
    { ...wert('Verbrauch', 11310, 10975, 3), einheit: 'kWh' },
    wert('Gesamtkosten', 1600, 1300, 23, { auffaellig: true, hauptwert: true }),
  ],
  abgelesen: false,
  auffaellig: true,
};
const preis = {
  dokument: dokument(3, 'Internetvertrag'),
  name: 'Internet',
  quelle: 'SCHREIBEN',
  seit: '2026-10-05',
  vorher: stelle(3, 39.95),
  jetzt: stelle(8, 44.95),
  takt: 'MONAT',
  prozent: 13,
  kuendbarBis: '2027-01-31',
  abgelesen: false,
};

@Component({ imports: [RouterOutlet], template: '<router-outlet />' })
class Rahmen {}

describe('Vergleich mit dem Vorjahr', () => {
  let http: HttpTestingController;
  let rahmen: ComponentFixture<Rahmen>;
  const seite = () => rahmen.nativeElement as HTMLElement;
  const text = (auswahl: string) =>
    [...seite().querySelectorAll(auswahl)].map((e) => e.textContent?.replace(/\s+/g, ' ').trim());

  async function beantworte(adresse: string, antwort: object) {
    const anfrage = await vi.waitFor(() => {
      rahmen.detectChanges();
      return http.expectOne(adresse);
    });
    anfrage.flush(antwort);
    await new Promise((weiter) => setTimeout(weiter));
    rahmen.detectChanges();
  }

  async function oeffne(liste: object) {
    await TestBed.inject(Router).navigateByUrl('/ueberblick/vergleich');
    await beantworte('/api/personen/namen', [{ id: 'e', name: 'Erika' }]);
    await beantworte('/api/vergleiche', liste);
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

  it('zeigt Auffälliges mit beiden Fundstellen, den Rest auf Wunsch', async () => {
    await oeffne({ abrechnungen: [abrechnung], preise: [] });
    expect(text('[role=status]').join()).toContain('Eines fällt auf.');
    expect(text('app-abrechnungsvergleich .name bdi')).toEqual(['Heizung', 'Gesamtkosten']);
    expect(text('.aenderung')).toEqual(['30 % mehr', '23 % mehr']);
    const links = [...seite().querySelectorAll<HTMLAnchorElement>('.wert a')];
    expect(links.slice(0, 2).map((a) => a.getAttribute('href'))).toEqual([
      '/dokumente/9?seite=2&stelle=5-17',
      '/dokumente/4?seite=2&stelle=5-17',
    ]);
    expect(links[1].getAttribute('aria-label')).toMatch(
      /^Heizung, 1\.000,00\s€: Stelle im Dokument 4 ansehen$/,
    );

    const alle = [...seite().querySelectorAll('button')].find((b) =>
      b.textContent?.includes('Alle 4 Werte zeigen'),
    )!;
    alle.click();
    rahmen.detectChanges();
    expect(text('.aenderung')).toEqual(['30 % mehr', 'gleich', '3 % mehr', '23 % mehr']);
    expect(text('.wert a')).toContain('11.310 kWh');
  });

  it('kennzeichnet verschieden lange Zeiträume', async () => {
    await oeffne({
      abrechnungen: [
        {
          ...abrechnung,
          zeitraumVorher: { von: '2024-07-01', bis: '2024-12-31', tage: 184 },
          verschiedenLang: true,
          auffaellig: false,
          werte: [wert('Kosten', 600, 200, 51)],
        },
      ],
      preise: [],
    });
    expect(text('.hinweis').join()).toContain('Verschieden lange Zeiträume.');
    expect(seite().textContent).toContain('184 Tage');
    expect(text('.aenderung')).toEqual(['51 % mehr am Tag']);
  });

  it('nennt Preiserhöhungen und bis wann sich kündigen lässt', async () => {
    const { seite: _, ...buchung } = stelle(12, 12.99);
    await oeffne({
      abrechnungen: [],
      preise: [
        preis,
        {
          ...preis,
          dokument: dokument(5, 'Streaming'),
          name: 'Streaming',
          quelle: 'BUCHUNGEN',
          jetzt: buchung,
          vorher: { ...buchung, wert: 9.99 },
          kuendbarBis: undefined,
        },
      ],
    });
    expect(text('app-preiserhoehung strong')).toEqual([
      '44,95 € im Monat statt 39,95 € im Monat',
      '12,99 € im Monat statt 9,99 € im Monat',
    ]);
    expect(text('app-preiserhoehung .hinweis').join()).toContain('Kündbar bis 31. Januar 2027');
    expect(text('.wege').at(1)).toContain('Kontoexport ansehen');
  });

  it('sagt, wie etwas hierher kommt', async () => {
    await oeffne({ abrechnungen: [], preise: [] });
    expect(seite().textContent).toContain('Hier steht noch nichts.');
    expect(text('button')).toContain('Vergleiche aus allen Dokumenten zeigen');
  });
});
