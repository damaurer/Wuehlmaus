import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component, signal } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, RouterOutlet, provideRouter } from '@angular/router';
import { Anmeldung } from '../anmeldung/anmeldung';
import { routes } from '../app.routes';
import { BeschraenkungAbschnitt } from './beschraenkung-abschnitt';

@Component({ imports: [RouterOutlet], template: '<router-outlet />' })
class Rahmen {}

const OFFEN = { beschraenkt: false, personen: [], gruppen: [] };
const NUR_ERIKA = { beschraenkt: true, personen: ['p1'], gruppen: [] };
const DOKUMENT = '/api/dokumente/7/beschraenkung';
const ORDNER = '/api/ordner/o1/beschraenkung';
const vorschau = { alle: false, sehen: ['Erika'], neu: [], nichtMehr: ['Max'], dokumente: 3 };

describe('Beschränkung', () => {
  let http: HttpTestingController;
  let bild: ComponentFixture<unknown>;
  const seite = () => bild.nativeElement as HTMLElement;
  const text = () => seite().textContent!.replace(/\s+/g, ' ');
  const knopf = (name: string) =>
    [...seite().querySelectorAll('button')].find(
      (k) => (k.getAttribute('aria-label') ?? k.textContent?.trim()) === name,
    )!;
  const feld = (name: string) =>
    [...seite().querySelectorAll('label')]
      .find((l) => l.textContent?.trim() === name)!
      .querySelector('input')!;

  async function zeichne() {
    await new Promise((weiter) => setTimeout(weiter));
    bild.detectChanges();
  }

  async function beantworte(adresse: string, antwort: object | null, status = 200) {
    const anfrage = await vi.waitFor(() => {
      bild.detectChanges();
      return http.expectOne((a) => a.urlWithParams === adresse);
    });
    anfrage.flush(antwort, { status, statusText: String(status) });
    await zeichne();
    return anfrage.request;
  }

  /** Fragt das Formular genauso wie der Abschnitt, deshalb gibt es oft mehrere Anfragen. */
  async function beantworteNamen() {
    await zeichne();
    for (const a of http.match('/api/personen/namen')) {
      a.flush([
        { id: 'p1', name: 'Erika' },
        { id: 'p2', name: 'Max' },
      ]);
    }
    for (const a of http.match('/api/gruppen/namen')) {
      a.flush([{ id: 'g1', name: 'Eltern', mitglieder: [{ id: 'p2', name: 'Max' }] }]);
    }
    await zeichne();
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter(routes),
        { provide: Anmeldung, useValue: { person: signal({ id: 'p1', name: 'Erika' }) } },
      ],
    });
    http = TestBed.inject(HttpTestingController);
  });

  async function zeigeAbschnitt(stand: object) {
    const abschnitt = TestBed.createComponent(BeschraenkungAbschnitt);
    abschnitt.componentRef.setInput('nummer', 7);
    bild = abschnitt;
    await beantworte(DOKUMENT, stand);
    await beantworteNamen();
    return abschnitt.componentInstance;
  }

  const ordner = [{ ordner: 'o1', pfad: ['Erika', 'Arbeit'], regel: OFFEN }];
  const offen = { alle: true, sehen: [], imEingang: false, regel: OFFEN, ordner };

  it('sagt, wenn sich die Datei auch ohne die App öffnen lässt', async () => {
    const beschraenkt = {
      alle: false,
      sehen: ['Erika'],
      imEingang: false,
      regel: NUR_ERIKA,
      ordner,
    };
    const ausserhalb = { schluessel: 'beschraenkung.ausserhalb.fremderOrdner', werte: {} };
    await zeigeAbschnitt({ ...beschraenkt, ausserhalb });

    expect(text()).toContain('kann es dort weiterhin öffnen');
  });

  it('sagt, wer es sieht und wo das eingestellt ist', async () => {
    await zeigeAbschnitt({
      alle: false,
      sehen: ['Erika', 'Max'],
      imEingang: false,
      regel: { beschraenkt: true, personen: ['p1'], gruppen: ['g1'] },
      ordner: [{ ...ordner[0], regel: { beschraenkt: true, personen: ['p1', 'p2'], gruppen: [] } }],
    });
    expect(text()).toContain('Nur sichtbar für: Erika und Max');
    expect(text()).toContain('Am Dokument eingestellt: Erika und Eltern');
    expect(text()).toContain('Im Ordner Erika / Arbeit eingestellt: Erika und Max');
  });

  it('zeigt vor dem Speichern, wer danach Zugriff hat', async () => {
    const abschnitt = await zeigeAbschnitt(offen);
    const veraltet = vi.fn();
    abschnitt.veraltet.subscribe(veraltet);
    expect(text()).toContain('Alle im Haushalt können es sehen.');
    knopf('Ändern, wer es sieht').click();
    await beantworteNamen();

    // Wer beschränkt, ist selbst schon dabei.
    feld('Nur bestimmte Personen und Gruppen').click();
    const erste = await beantworte(`${DOKUMENT}/vorschau`, vorschau);
    expect(erste.body).toEqual({ vorher: OFFEN, nachher: NUR_ERIKA });
    await beantworteNamen();
    expect(text()).toContain('Sichtbar nur für: Erika');
    expect(text()).toContain('Sieht es nicht mehr: Max');

    feld('Eltern (Max)').click();
    const grund = { schluessel: 'beschraenkung.hinweis.ordner' };
    await beantworte(`${DOKUMENT}/vorschau`, { ...vorschau, nichtMehr: [], hinweis: grund });
    expect(text()).not.toContain('Sieht es nicht mehr');
    expect(text()).toContain('Wer nicht dabei ist');

    knopf('Speichern').click();
    const gespeichert = await beantworte(DOKUMENT, null, 204);
    expect(gespeichert.body.nachher).toEqual({ ...NUR_ERIKA, gruppen: ['g1'] });
    expect(veraltet).toHaveBeenCalledOnce();
    expect(text()).toContain('Gespeichert. Es gilt ab sofort.');
    expect(document.activeElement?.textContent).toBe('Wer es sieht');
  });

  it('gilt auf Wunsch für den ganzen Ordner', async () => {
    await zeigeAbschnitt(offen);
    knopf('Ändern, wer es sieht').click();
    await beantworteNamen();
    const wahl = seite().querySelector('select')!;
    wahl.value = 'o1';
    wahl.dispatchEvent(new Event('change'));
    await zeichne();
    feld('Nur bestimmte Personen und Gruppen').click();
    await beantworte(`${ORDNER}/vorschau`, vorschau);
    expect(text()).toContain('Betrifft 3 Dokumente und alles, was später dazukommt.');
    knopf('Speichern').click();
    await beantworte(ORDNER, null, 204);
  });

  it('sagt gleich, was nicht geht, und zeigt nur die letzte Vorschau', async () => {
    await zeigeAbschnitt({ ...offen, regel: NUR_ERIKA });
    knopf('Ändern, wer es sieht').click();
    await beantworteNamen();
    feld('Erika').click();
    const langsam = await vi.waitFor(() => http.expectOne(`${DOKUMENT}/vorschau`));
    feld('Max').click();
    await beantworte(
      `${DOKUMENT}/vorschau`,
      { text: { schluessel: 'beschraenkung.fehler.selbstAusgesperrt' } },
      400,
    );
    langsam.flush(vorschau);
    await zeichne();
    expect(text()).toContain('Damit würdest du dich selbst aussperren.');
    expect(text()).not.toContain('Sichtbar nur für');
  });

  it('fragt nach, wenn danach mehr Personen einen Ordner sehen', async () => {
    const rahmen = TestBed.createComponent(Rahmen);
    bild = rahmen;
    await TestBed.inject(Router).navigateByUrl('/dokumente/ordner');
    const zeile = { id: 'o1', pfad: ['Erika', 'Arbeit'], dokumente: 3 };
    await beantworte('/api/ordner', [
      { ...zeile, alle: false, sehen: ['Erika'], regel: NUR_ERIKA },
    ]);
    expect(text()).toContain('Erika / Arbeit');
    expect(text()).toContain('3 Dokumente');
    knopf('Ändern, wer Erika / Arbeit sieht').click();
    await beantworteNamen();
    feld('Nicht beschränken').click();
    await beantworte(`${ORDNER}/vorschau`, {
      ...vorschau,
      alle: true,
      sehen: [],
      neu: ['Max'],
      nichtMehr: [],
    });
    expect(text()).toContain('Alle können diesen Ordner sehen.');
    expect(text()).toContain('Kommt dazu: Max');

    knopf('Speichern').click();
    const frage = {
      schluessel: 'beschraenkung.mehrSichtbarOrdner',
      werte: { anzahl: 1, namen: 'Max' },
    };
    await beantworte(ORDNER, { text: frage }, 409);
    expect(text()).toContain('Danach kann auch Max sehen, was in diesem Ordner liegt');
    knopf('Trotzdem speichern').click();
    const anfrage = await beantworte(ORDNER, null, 204);
    expect(anfrage.body).toEqual({
      vorher: NUR_ERIKA,
      nachher: { ...OFFEN, personen: ['p1'] },
      sichtBestaetigt: true,
    });
    await beantworte('/api/ordner', [{ ...zeile, alle: true, sehen: [], regel: OFFEN }]);
    expect(text()).toContain('Gespeichert. Es gilt ab sofort.');
    expect(document.activeElement?.textContent).toContain('Gespeichert');
  });

  it('lädt neu, wenn jemand schneller war', async () => {
    const abschnitt = await zeigeAbschnitt(offen);
    const veraltet = vi.fn();
    abschnitt.veraltet.subscribe(veraltet);
    knopf('Ändern, wer es sieht').click();
    await beantworteNamen();
    feld('Nur bestimmte Personen und Gruppen').click();
    await beantworte(
      `${DOKUMENT}/vorschau`,
      { text: { schluessel: 'beschraenkung.fehler.inzwischenGeaendert' } },
      412,
    );
    expect(veraltet).toHaveBeenCalledOnce();
    expect(text()).toContain('Inzwischen hat jemand geändert, wer es sieht.');
  });
});
