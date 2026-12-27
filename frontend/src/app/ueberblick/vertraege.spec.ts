import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, RouterOutlet, provideRouter } from '@angular/router';
import { Anmeldung } from '../anmeldung/anmeldung';
import { routes } from '../app.routes';
import { betragAus, handangaben } from './vertragstexte';

const dokument = (nummer: number, titel: string, besitzer = ['Erika']) => ({
  id: `d${nummer}`,
  nummer,
  titel,
  absender: 'Netz Beispiel',
  gemeinsam: false,
  erstelltAm: '2026-01-02T10:00:00Z',
  datum: '2026-01-02',
  besitzer,
  original: { zustand: 'UNBEKANNT', fragen: false, ort: [], ortEntfernt: false },
});
const internet = {
  dokument: dokument(7, 'Internetvertrag'),
  name: 'Internet',
  zustand: 'LAEUFT',
  kosten: { betrag: 119.85, takt: 'QUARTAL' },
  imMonat: 39.95,
  beginn: '2025-03-01',
  laufzeit: 24,
  verlaengerung: 0,
  frist: { anzahl: 3, einheit: 'MONATE', zeitpunkt: 'LAUFZEITENDE', termine: [] },
  kuendigung: {
    bis: '2026-11-30',
    tage: 12,
    endet: '2027-02-28',
    jederzeit: false,
    laufzeitAngenommen: false,
    ungeprueft: false,
  },
  fehlt: [],
  alsFrist: false,
  dokumente: 2,
};
const verein = {
  dokument: dokument(8, 'Verein'),
  name: 'Verein',
  zustand: 'LAEUFT',
  fehlt: ['KOSTEN', 'FRIST'],
  alsFrist: false,
  dokumente: 1,
};
const abo = { ...verein, name: 'Altes Abo', zustand: 'BEENDET', ende: '2026-01-31' };
const summen = {
  haushalt: 789.95,
  personen: [{ person: 'Erika', imMonat: 39.95 }, { imMonat: 750 }],
  ohneKosten: 1,
};

@Component({ imports: [RouterOutlet], template: '<router-outlet />' })
class Rahmen {}

describe('Verträge', () => {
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

  it('zeigt Kosten und Kündigungstag und kennzeichnet, was fehlt', async () => {
    await TestBed.inject(Router).navigateByUrl('/ueberblick/vertraege');
    await beantworte('/api/personen/namen', [{ id: 'e', name: 'Erika' }]);
    await beantworte('/api/vertraege', { laufend: [internet, verein], beendet: [abo], summen });

    expect(text('dl div')).toEqual(['Erika39,95 €', 'Gemeinsam750,00 €', 'Haushalt789,95 €']);
    expect(text('.hinweis')).toEqual(['Bei 1 Vertrag fehlen die Kosten, er zählt nicht mit.']);
    expect(text('li')).toEqual([
      'InternetNetz Beispiel · Erika Kündigen bis spätestens 30. November 2026 · In 12 Tagen' +
        'Dann endet er am 28. Februar 2027.39,95 € im Monat',
      'VereinNetz Beispiel · Erika Kündigungstag unbekannt Es fehlt: Kosten und Kündigungsfrist',
    ]);
    knopf('Beendete zeigen (1)').click();
    rahmen.detectChanges();
    expect(text('li')).toHaveLength(3);
    expect(text('li').at(-1)).toContain('Beendet am 31. Januar 2026');
    expect(text('li').at(-1)).not.toContain('Es fehlt');
  });

  it('zeigt, woher jede Angabe kommt, und übernimmt den Tag als Frist', async () => {
    const herkunft = [
      { feld: 'KOSTEN', anfang: 0, ende: 0, ungeprueft: false },
      { feld: 'FRIST', dokument: 7, seite: 2, anfang: 10, ende: 20, ungeprueft: false },
    ];
    const einzelheiten = {
      vertrag: internet,
      herkunft,
      dokumente: [
        { dokument: dokument(9, 'Rechnung Mai'), art: 'Rechnung', haupt: false },
        { dokument: dokument(7, 'Internetvertrag'), art: 'Vertrag', haupt: true },
      ],
    };
    await TestBed.inject(Router).navigateByUrl('/ueberblick/vertraege/7');
    await beantworte('/api/vertraege/7', einzelheiten);

    expect(text('dl div')).toEqual([
      'Kosten119,85 € im VierteljahrVon Hand angegeben',
      'Beginn1. März 2025',
      'Laufzeit24 Monate',
      'VerlängerungUnbefristet',
      'Kündigungsfrist3 Monate zum Ende der LaufzeitAus „Internetvertrag“, Seite 2',
    ]);
    knopf('Als Frist übernehmen').click();
    const frist = await warte('PUT', '/api/vertraege/7/frist');
    expect(frist.request.body).toEqual({ alsFrist: true });
    frist.flush(null);
    await beantworte('/api/vertraege/7', {
      ...einzelheiten,
      vertrag: { ...internet, alsFrist: true },
    });
    expect(knopf('Aus den Fristen entfernen')).toBeTruthy();

    knopf('Gehört nicht dazu').click();
    const weg = await warte('PUT', '/api/dokumente/9/vertrag');
    expect(weg.request.body).toEqual({ zuordnung: 'KEINER' });
    weg.flush(null);
    await beantworte('/api/vertraege/7', einzelheiten);
    knopf('Rückgängig').click();
    const zurueck = await warte('PUT', '/api/dokumente/9/vertrag');
    expect(zurueck.request.body).toEqual({ zuordnung: 'MIT', vertrag: 7 });
    zurueck.flush(null);
    await beantworte('/api/vertraege/7', einzelheiten);
  });

  it('füllt das Formular und schickt nur, was darin steht', async () => {
    await TestBed.inject(Router).navigateByUrl('/ueberblick/vertraege/7');
    await beantworte('/api/vertraege/7', { vertrag: internet, herkunft: [], dokumente: [] });
    knopf('Angaben ändern').click();
    rahmen.detectChanges();
    knopf('Speichern').click();
    const anfrage = await warte('PUT', '/api/vertraege/7/angaben');
    expect(anfrage.request.body).toEqual({
      name: 'Internet',
      kosten: { betrag: 119.85, takt: 'QUARTAL' },
      beginn: '2025-03-01',
      laufzeit: 24,
      verlaengerung: 0,
      frist: { anzahl: 3, einheit: 'MONATE', zeitpunkt: 'LAUFZEITENDE', termine: [] },
      ende: undefined,
    });
    anfrage.flush(null);
    await beantworte('/api/vertraege/7', { vertrag: internet, herkunft: [], dokumente: [] });
  });

  it('liest Beträge und feste Tage so, wie man sie schreibt', () => {
    expect(['1.039,95 €', '1039.95', '12', '1.200', '0,5'].map(betragAus)).toEqual([
      1039.95, 1039.95, 12, 1200, 0.5,
    ]);
    expect(betragAus('viel')).toBeNaN();
    const leer = { name: 'x', betrag: ' ', takt: 'MONAT', beginn: '', laufzeit: '', ende: '' };
    const angaben = handangaben({
      ...leer,
      verlaengerung: '',
      anzahl: '6',
      einheit: 'WOCHEN',
      zeitpunkt: 'TERMIN',
      termine: '31.01. und 31.7.',
    });
    expect(angaben.kosten).toBeUndefined();
    expect(angaben.frist?.termine).toEqual([
      { tag: 31, monat: 1 },
      { tag: 31, monat: 7 },
    ]);
  });
});
