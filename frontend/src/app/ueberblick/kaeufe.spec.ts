import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, RouterOutlet, provideRouter } from '@angular/router';
import { Anmeldung } from '../anmeldung/anmeldung';
import { routes } from '../app.routes';
import { KaufAbschnitt } from '../dokumente/kauf-abschnitt';

const dokument = (nummer: number, titel: string, absender?: string) => ({
  id: `d${nummer}`,
  nummer,
  titel,
  absender,
  gemeinsam: false,
  erstelltAm: '2024-02-17T10:00:00Z',
  besitzer: ['Erika'],
  original: { zustand: 'UNBEKANNT', fragen: false, ort: [], ortEntfernt: false },
});
const waschmaschine = {
  beleg: dokument(7, 'Rechnung', 'Elektro Beispiel'),
  name: 'Waschmaschine Beispiel 8',
  weitere: ['Stehlampe'],
  gekauftAm: '2024-02-16',
  angaben: {},
  garantie: {
    eingetragenAbgelaufen: false,
    funde: [
      {
        art: 'GARANTIE',
        bis: '2027-02-16',
        monate: 36,
        beginn: 'UNGENANNT',
        abgelaufen: false,
        nummer: 7,
        titel: 'Rechnung',
        seite: 1,
        wortlaut: 'Drei Jahre Garantie.',
        vomBild: true,
      },
    ],
  },
  unterlagen: [{ dokument: dokument(8, 'Bedienungsanleitung'), art: 'ANLEITUNG' }],
  vorschlaege: [{ dokument: dokument(9, 'Garantiekarte'), art: 'GARANTIEKARTE' }],
  reklamierbar: true,
};
const fahrrad = {
  ...waschmaschine,
  beleg: dokument(3, 'Quittung'),
  name: 'Fahrrad',
  weitere: [],
  gekauftAm: undefined,
  garantie: { eingetragenAbgelaufen: false, funde: [] },
  unterlagen: [],
  vorschlaege: [],
  reklamierbar: false,
};

@Component({ imports: [RouterOutlet], template: '<router-outlet />' })
class Rahmen {}

describe('Käufe und Garantien', () => {
  let http: HttpTestingController;
  let rahmen: ComponentFixture<unknown>;
  const seite = () => rahmen.nativeElement as HTMLElement;
  const alles = () => seite().textContent?.replace(/\s+/g, ' ') ?? '';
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
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter(routes)],
    });
    vi.spyOn(TestBed.inject(Anmeldung), 'lade').mockResolvedValue({
      ich: { id: 'e', name: 'Erika', rolle: 'NUTZER' },
    } as never);
    http = TestBed.inject(HttpTestingController);
  });

  async function oeffne(kaeufe: object[]) {
    rahmen = TestBed.createComponent(Rahmen);
    await TestBed.inject(Router).navigateByUrl('/ueberblick/kaeufe');
    await beantworte('/api/kaeufe', kaeufe);
  }

  it('nennt Garantie mit Fundstelle und sagt, wenn sie unbekannt ist', async () => {
    await oeffne([waschmaschine, fahrrad]);
    const [erste, zweite] = [...seite().querySelectorAll('app-kaufkarte')].map((e) =>
      e.textContent!.replace(/\s+/g, ' '),
    );
    expect(erste).toContain('Gekauft am 16. Februar 2024 bei Elektro Beispiel');
    expect(erste).toContain('Außerdem auf dem Beleg: Stehlampe');
    expect(erste).toContain('Garantie bis 16. Februar 2027');
    expect(erste).toContain('„Drei Jahre Garantie.“');
    expect(erste).toContain('Gerechnet ist ab dem Kauf');
    expect(erste).toContain('von einem Bild abgelesen');
    expect(erste).toContain('Anleitung: Bedienungsanleitung');
    expect(zweite).toContain('Gekauft, Tag unbekannt');
    expect(zweite).toContain('Garantieende unbekannt');
    expect(zweite).toContain('Keine Anleitung oder Garantiekarte gefunden.');
    const links = [...seite().querySelectorAll('a')].map((a) => a.getAttribute('href'));
    expect(links).toContain('/dokumente/7/schreiben/reklamation');
    expect(links).toContain('/dokumente/7?seite=1');
    expect(links).not.toContain('/dokumente/3/schreiben/reklamation');
  });

  it('ordnet eine Unterlage zu und meldet es', async () => {
    await oeffne([waschmaschine]);
    knopf('Gehört dazu: Garantiekarte').click();
    await erledige('/api/dokumente/7/kauf/unterlagen/9', { passt: true });
    await beantworte('/api/kaeufe', [waschmaschine]);
    expect(alles()).toContain('„Garantiekarte“ gehört jetzt zu „Waschmaschine Beispiel 8“.');

    knopf('Kein Kauf: Waschmaschine Beispiel 8').click();
    await erledige('/api/dokumente/7/kauf', { wunsch: 'AUSSCHLIESSEN' });
    await beantworte('/api/kaeufe', []);
    expect(alles()).toContain('Hier ist noch kein Kauf.');
  });

  it('speichert das eigene Garantieende', async () => {
    await oeffne([fahrrad]);
    knopf('Angaben ändern: Fahrrad').click();
    rahmen.detectChanges();
    seite().querySelector<HTMLInputElement>('[name=garantieBis]')!.value = '2028-04-01';
    seite()
      .querySelector('form')!
      .dispatchEvent(new Event('submit', { cancelable: true }));
    await erledige('/api/dokumente/3/kauf', { wunsch: 'AUFNEHMEN', garantieBis: '2028-04-01' });
    await beantworte('/api/kaeufe', [
      { ...fahrrad, garantie: { ...fahrrad.garantie, eingetragenBis: '2028-04-01' } },
    ]);
    expect(alles()).toContain('Garantie bis 1. April 2028, selbst eingetragen');
  });

  it('ordnet am Dokument selbst einem Kauf zu', async () => {
    const abschnitt = TestBed.createComponent(KaufAbschnitt);
    rahmen = abschnitt;
    abschnitt.componentRef.setInput('nummer', 9);
    await beantworte('/api/dokumente/9/kauf', {
      ausgeschlossen: false,
      gehoertZu: [{ nummer: 7, name: 'Waschmaschine Beispiel 8', sicher: false }],
    });
    expect(alles()).toContain('Gehört vielleicht zum Kauf Waschmaschine Beispiel 8');
    knopf('Einem Kauf zuordnen').click();
    await beantworte('/api/kaeufe?alle=true', [fahrrad, waschmaschine]);
    expect(seite().querySelector('select')!.value).toBe('7');
    seite()
      .querySelector('form')!
      .dispatchEvent(new Event('submit', { cancelable: true }));
    await erledige('/api/dokumente/7/kauf/unterlagen/9', { passt: true });
    await beantworte('/api/dokumente/9/kauf', {
      ausgeschlossen: false,
      gehoertZu: [{ nummer: 7, name: 'Waschmaschine Beispiel 8', sicher: true }],
    });
    expect(alles()).toContain('Gehört zum Kauf Waschmaschine Beispiel 8');
  });
});
