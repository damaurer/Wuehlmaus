import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, RouterOutlet, provideRouter } from '@angular/router';
import { Anmeldung } from '../anmeldung/anmeldung';
import { routes } from '../app.routes';

const eintrag = (nummer: number, name: string, mehr: object = {}, original: object = {}) => ({
  dokument: {
    id: `d${nummer}`,
    nummer,
    titel: name,
    gemeinsam: false,
    erstelltAm: '2025-11-02T10:00:00Z',
    besitzer: ['Erika'],
    original: { zustand: 'UNBEKANNT', fragen: false, ort: [], ortEntfernt: false, ...original },
  },
  thema: 'VOLLMACHTEN',
  zustand: 'GESAMMELT',
  name,
  beschraenkt: false,
  kopie: false,
  ...mehr,
});
const leer = {
  mappe: {
    eingerichtet: false,
    haushalt: false,
    angaben: [],
    themen: [],
    vorschlaege: [],
    zurueckgehaltene: [],
    ausgeschlossene: [],
  },
  imHaushalt: [],
};
const voll = {
  mappe: {
    ...leer.mappe,
    eingerichtet: true,
    zugangsdaten: 'Notizbuch im Schreibtisch',
    angaben: [{ art: 'GEBURTSDATUM', wert: '03.05.1980', ungeprueft: true }],
    themen: [
      {
        thema: 'VOLLMACHTEN',
        eintraege: [
          eintrag(
            7,
            'Vorsorgevollmacht',
            {},
            { zustand: 'VORGESCHLAGEN', ort: ['Büro', 'Ordner'] },
          ),
          eintrag(8, 'Testament', { beschraenkt: true, kopie: true, zustand: 'AUFGENOMMEN' }),
          eintrag(9, 'Verfügung', { neueres: 12 }, { zustand: 'BESTAETIGT', ort: ['Tresor'] }),
        ],
      },
    ],
    vorschlaege: [eintrag(10, 'Alter Auszug', { zustand: 'VORGESCHLAGEN', thema: 'KONTEN' })],
    zurueckgehaltene: [eintrag(11, 'Scheidung', { zustand: 'ZURUECKGEHALTEN', beschraenkt: true })],
  },
  imHaushalt: ['Erika', 'Max'],
};

@Component({ imports: [RouterOutlet], template: '<router-outlet />' })
class Rahmen {}

describe('Notfallmappe', () => {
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

  async function beantworte(antwort: object) {
    (await warte('GET', '/api/notfallmappe')).flush(antwort);
    await new Promise((weiter) => setTimeout(weiter));
    rahmen.detectChanges();
  }

  beforeEach(async () => {
    TestBed.configureTestingModule({
      providers: [provideRouter(routes), provideHttpClient(), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpTestingController);
    vi.spyOn(TestBed.inject(Anmeldung), 'person').mockReturnValue({
      id: 'e',
      name: 'Erika',
    } as never);
    rahmen = TestBed.createComponent(Rahmen);
    void TestBed.inject(Router).navigateByUrl('/ueberblick/notfallmappe');
  });

  afterEach(() => http.verify());

  it('entsteht erst, wenn die Person sie einrichtet', async () => {
    await beantworte(leer);
    expect(text('a[download]')).toEqual([]);
    seite().querySelector<HTMLTextAreaElement>('[name=zugangsdaten]')!.value = 'Im Tresor';
    expect(seite().querySelector<HTMLInputElement>('[name=haushalt]')!.checked).toBe(false);
    knopf('Einrichten').click();
    const senden = await warte('PUT', '/api/notfallmappe');
    expect(senden.request.body).toEqual({
      zugangsdaten: 'Im Tresor',
      hinweise: '',
      haushalt: false,
    });
    senden.flush(null);
    await beantworte(voll);
    expect(text('.eigenes')[0]).toBe('Notizbuch im Schreibtisch');
    expect(seite().querySelector('form')).toBeNull();
  });

  it('nennt den Ort und sagt, wenn er nicht bestätigt ist', async () => {
    await beantworte(voll);
    expect(text('.offen')).toEqual([
      'Original vermutlich: Büro › Ordner. Nicht bestätigt.',
      'Wo das Original liegt, ist nicht bestätigt.',
    ]);
    expect(text('.was span')).toContain('Original: Tresor');
    expect(text('dd')).toEqual(['03.05.1980 (von einem Bild abgelesen)']);
    expect(text('li .hinweis a')).toEqual(['Dokument 12']);
    expect([...seite().querySelectorAll('a[download]')].map((a) => a.getAttribute('href'))).toEqual(
      ['/api/notfallmappe/pdf?ngsw-bypass', '/api/notfallmappe/pdf?haushalt=true&ngsw-bypass'],
    );
    expect(text('p')).toContain('In der Mappe des Haushalts stehen die Teile von: Erika und Max.');
  });

  it('nimmt Beschränktes nur mit eigenem Knopf auf', async () => {
    await beantworte(voll);
    knopf('Aufnehmen: Alter Auszug').click();
    let senden = await warte('PUT', '/api/dokumente/10/notfallmappe');
    expect(senden.request.body).toEqual({
      wunsch: 'AUFNEHMEN',
      thema: 'KONTEN',
      kopie: false,
      beschraenktes: false,
    });
    senden.flush(null);
    await beantworte(voll);
    expect(text('[role=status]')[0]).toBe('„Alter Auszug“ ist jetzt in der Mappe.');
    knopf('Trotz Beschränkung aufnehmen: Scheidung').click();
    senden = await warte('PUT', '/api/dokumente/11/notfallmappe');
    expect(senden.request.body).toMatchObject({ beschraenktes: true });
    senden.flush(null);
    await beantworte(voll);
  });

  it('stellt den Haken zurück, wenn die Kopie nicht geht', async () => {
    await beantworte(voll);
    const feld = seite().querySelector<HTMLInputElement>(
      '[aria-label="Kopie beilegen: Vorsorgevollmacht"]',
    )!;
    feld.click();
    const senden = await warte('PUT', '/api/dokumente/7/notfallmappe');
    expect(senden.request.body).toMatchObject({ wunsch: 'AUFNEHMEN', kopie: true });
    senden.flush(
      { schluessel: 'notfall.fehler.kopieZuLang', werte: { hoechstens: 20 } },
      { status: 400, statusText: 'Bad Request' },
    );
    await vi.waitFor(() => {
      rahmen.detectChanges();
      expect(seite().querySelector('[role=alert] .hinweis')).not.toBeNull();
    });
    expect(feld.checked).toBe(false);
  });

  it('löst die Mappe erst nach einer Rückfrage auf', async () => {
    await beantworte(voll);
    knopf('Mappe auflösen').click();
    rahmen.detectChanges();
    knopf('Ja, auflösen').click();
    (await warte('DELETE', '/api/notfallmappe')).flush(null);
    await beantworte(leer);
    expect(text('[role=status]')[0]).toBe('Deine Notfallmappe ist aufgelöst.');
    expect(knopf('Einrichten')).toBeDefined();
  });
});
