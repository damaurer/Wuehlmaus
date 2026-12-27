import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, RouterOutlet, provideRouter } from '@angular/router';
import { routes } from '../app.routes';

const dokument = (nummer: number, titel: string) => ({
  id: `d${nummer}`,
  nummer,
  titel,
  gemeinsam: false,
  erstelltAm: '2026-01-02T10:00:00Z',
  besitzer: ['Erika'],
  original: { zustand: 'UNBEKANNT', fragen: false, ort: [], ortEntfernt: false },
});
const stadtwerke = {
  vorgang: 'v1',
  tag: '2026-11-02',
  betrag: -89.5,
  waehrung: 'EUR',
  name: 'Stadtwerke Beispiel',
  iban: '',
  zweck: 'Abschlag November',
};
const uebersicht = {
  von: '2026-01-02',
  bis: '2026-12-20',
  anzahl: 3,
  buchungen: [stadtwerke, { ...stadtwerke, vorgang: 'v2', betrag: 12, name: '', waehrung: 'XYZ1' }],
  summen: [
    { waehrung: 'EUR', ausgaben: 179, anzahlAusgaben: 2, einnahmen: 12.3, anzahlEinnahmen: 1 },
  ],
  exporte: [
    { dokument: dokument(3, 'Neue Bank'), anzahl: 0, zustand: 'ZUORDNUNG_FEHLT' },
    {
      dokument: dokument(4, 'Umsätze 2026'),
      anzahl: 3,
      von: '2026-01-02',
      bis: '2026-12-20',
      zustand: 'GELESEN',
    },
  ],
};
const leer = { anzahl: 0, buchungen: [], summen: [], exporte: [] };

@Component({ imports: [RouterOutlet], template: '<router-outlet />' })
class Rahmen {}

describe('Kontobewegungen', () => {
  let http: HttpTestingController;
  let rahmen: ComponentFixture<Rahmen>;
  const seite = () => rahmen.nativeElement as HTMLElement;
  const text = (auswahl: string) =>
    [...seite().querySelectorAll(auswahl)].map((e) => e.textContent?.replace(/\s+/g, ' ').trim());

  async function beantworte(adresse: string, antwort: object) {
    const anfrage = await vi.waitFor(() => {
      rahmen.detectChanges();
      return http.expectOne((a) => a.urlWithParams === adresse);
    });
    anfrage.flush(antwort);
    await new Promise((weiter) => setTimeout(weiter));
    rahmen.detectChanges();
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter(routes)],
    });
    http = TestBed.inject(HttpTestingController);
    rahmen = TestBed.createComponent(Rahmen);
  });

  afterEach(() => http.verify());

  it('beantwortet, wie viel jemand in einem Jahr bekommen hat', async () => {
    await TestBed.inject(Router).navigateByUrl('/ueberblick/konten?wer=alle');
    await beantworte('/api/personen/namen', []);
    await beantworte('/api/kontobewegungen?alle=true', uebersicht);
    expect(text('.hinweis a')).toEqual(['Neue Bank']);

    const jahr = String(new Date().getFullYear() - 1);
    seite().querySelector<HTMLInputElement>('input[type=search]')!.value = ' Stadtwerke ';
    seite().querySelector<HTMLSelectElement>('select')!.value = jahr;
    seite().querySelector<HTMLElement>('form button')!.click();
    await beantworte(
      `/api/kontobewegungen?alle=true&suche=Stadtwerke&von=${jahr}-01-01&bis=${jahr}-12-31`,
      uebersicht,
    );
    expect(text('dl div')).toEqual([
      'Bezahlt mit 2 Buchungen179,00 €',
      'Eingegangen mit 1 Buchung12,30 €',
    ]);
    expect(text('[role=status]')).toEqual([
      '3 Buchungen. Hier stehen die neuesten 2, die Summe zählt alle.',
    ]);
    expect(text('.buchung')).toEqual([
      '2. November 2026Stadtwerke BeispielAbschlag November-89,50 €',
      '2. November 2026Abschlag November+12,00 XYZ1',
    ]);
    expect(text('section li')).toEqual([
      'Neue Bank Wartet: Welche Spalte bedeutet was?',
      'Umsätze 2026 3 Buchungen vom 2. Januar 2026 bis zum 20. Dezember 2026',
    ]);
  });

  it('erklärt ohne Exporte, wie sie hineinkommen', async () => {
    await TestBed.inject(Router).navigateByUrl('/ueberblick/konten');
    await beantworte('/api/personen/namen', []);
    await beantworte('/api/kontobewegungen', leer);
    expect(text('[role=status]')).toEqual(['Hier gibt es noch keinen Kontoexport.']);
    expect(text('.wege a')).toEqual(['Eingang', 'Quellen']);
    seite().querySelector<HTMLElement>('section button')!.click();
    await beantworte('/api/kontobewegungen?alle=true', leer);
    expect(seite().querySelector('section button')).toBeNull();
  });
});
