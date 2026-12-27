import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { type ComponentFixture, DeferBlockState, TestBed } from '@angular/core/testing';
import { Router, RouterOutlet, provideRouter } from '@angular/router';
import { Anmeldung } from '../anmeldung/anmeldung';
import { routes } from '../app.routes';

const angabe = (id: string, bezeichnung: string | undefined, wert: string, pruefung = 'TEXT') => ({
  id,
  dokument: 7,
  art: 'FRIST',
  bezeichnung,
  wert,
  pruefung,
  vomBild: pruefung === 'OFFEN',
  personen: [],
  gemeinsam: false,
  zugeordnet: false,
  seite: 2,
  anfang: 10,
  ende: 20,
});
const dokument = (nummer: number, titel: string) => ({
  id: `d${nummer}`,
  nummer,
  titel,
  absender: 'Autohaus Beispiel',
  gemeinsam: false,
  erstelltAm: '2026-01-02T10:00:00Z',
  besitzer: ['Erika'],
  original: { zustand: 'UNBEKANNT', fragen: false, ort: [], ortEntfernt: false },
});
const rechnung = {
  tag: '2026-12-31',
  tage: 6,
  art: 'ZAHLUNG',
  dokument: dokument(7, 'Reifenwechsel'),
  angabe: angabe('a', 'Zahlbar bis', '31.12.2026'),
  betrag: angabe('b', 'Zahlbetrag', '64,00 €', 'OFFEN'),
};
const vorbei = {
  tag: '2026-12-23',
  tage: -2,
  art: 'SONSTIGE',
  dokument: dokument(8, 'Umfrage'),
  angabe: angabe('c', undefined, '23.12.2026'),
};
const einspruch = {
  tag: '2027-01-28',
  tage: 34,
  art: 'EINSPRUCH',
  dokument: dokument(9, 'Steuerbescheid 2025'),
  angabe: { ...angabe('e', undefined, '21.12.2026'), dokument: 9, art: 'BESCHEIDDATUM' },
  rechenweg: {
    bescheid: '2026-12-21',
    elektronisch: true,
    bekanntgabe: '2026-12-25',
    kalendertag: '2027-01-21',
    zweifel: ['BEREITSTELLUNG_FEHLT', 'BUNDESLAND_FEHLT'],
    rechtsstand: '2026-12-25',
  },
};
const buchung = {
  vorgang: 'v1',
  tag: '2026-12-22',
  betrag: -64,
  waehrung: 'EUR',
  name: 'Autohaus Beispiel GmbH',
  iban: 'DE02120300000000202051',
  zweck: 'Reifen',
};
const leer = { fristen: { anzahl: 0, fristen: [] }, bereiche: [] };

@Component({ imports: [RouterOutlet], template: '<router-outlet />' })
class Rahmen {}

describe('Überblick', () => {
  let http: HttpTestingController;
  let rahmen: ComponentFixture<Rahmen>;
  const seite = () => rahmen.nativeElement as HTMLElement;
  const text = (auswahl: string) =>
    [...seite().querySelectorAll(auswahl)].map((e) => e.textContent?.replace(/\s+/g, ' ').trim());
  const links = () =>
    [...seite().querySelectorAll('main a, a')].map((a) => a.getAttribute('href') ?? '');

  async function beantworte(adresse: string, antwort: object) {
    const anfrage = await vi.waitFor(() => {
      rahmen.detectChanges();
      return http.expectOne((a) => a.urlWithParams === adresse);
    });
    anfrage.flush(antwort);
    await new Promise((weiter) => setTimeout(weiter));
    rahmen.detectChanges();
  }

  async function oeffne(adresse: string) {
    await TestBed.inject(Router).navigateByUrl(adresse);
    await beantworte('/api/personen/namen', [
      { id: 'e', name: 'Erika' },
      { id: 'm', name: 'Max' },
    ]);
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

  it('zeigt die nächsten Fristen und führt zu ihrer Stelle im Dokument', async () => {
    await oeffne('/ueberblick');
    await beantworte('/api/ueberblick', {
      fristen: { anzahl: 7, fristen: [vorbei, rechnung] },
      bereiche: [
        { art: 'RECHNUNGEN', anzahl: 1 },
        { art: 'ABHEFTEN', anzahl: 12 },
      ],
    });

    expect(text('app-fristenliste li')).toEqual([
      '23. Dezember 2026Seit 2 Tagen vorbeiUmfrageFristAutohaus Beispiel · Erika Erledigt',
      '31. Dezember 2026In 6 TagenReifenwechselZahlbar bis · 64,00 €Autohaus Beispiel · Erika' +
        'Der Betrag ist von einem Bild abgelesen und noch nicht geprüft. Sieh im Dokument nach.' +
        'BezahlenIn den KalenderGoogle Kalender Bezahlt',
    ]);
    expect(links()).toEqual([
      '/ueberblick/kalender',
      '/dokumente/8?seite=2&stelle=10-20',
      '/dokumente/7?seite=2&stelle=10-20',
      '/ueberblick/rechnungen/7',
      // Was vorbei ist, braucht keinen Eintrag mehr.
      '/api/dokumente/7/fristen/a/kalender?ngsw-bypass',
      'https://calendar.google.com/calendar/render?action=TEMPLATE' +
        '&text=Zahlbar+bis%3A+Reifenwechsel&dates=20261231%2F20270101',
      '/ueberblick/fristen',
      '/ueberblick/rechnungen',
      // Diese Liste beginnt sonst mit etwas anderem, und die Zahl stimmte nicht.
      '/eingang/abheften?wer=e',
      '/ueberblick/notfallmappe',
      '/ueberblick/umzug',
      '/ablageorte',
    ]);
    expect(text('section li a .neben')).toEqual([
      '1 Zahlungsfrist',
      '12 Dokumente auf Papier',
      'Für deine Angehörigen',
      'Wem du es mitteilen musst',
      'Räume, Schränke und Ordner',
    ]);
  });

  it('zeigt bei einer Einspruchsfrist den Rechenweg und fragt nach, was fehlt', async () => {
    await oeffne('/ueberblick');
    const stand = { ...leer, fristen: { anzahl: 1, fristen: [einspruch] } };
    await beantworte('/api/ueberblick', stand);
    await beantworte('/api/bundesland', {});
    expect(text('app-einspruch dl div')).toEqual([
      'Datum des Bescheids21. Dezember 2026',
      'Gilt als bekannt gegeben25. Dezember 2026',
      'Letzter Tag für den Einspruch28. Januar 2027',
    ]);
    expect(text('app-einspruch .hinweis li')).toHaveLength(2);
    expect(text('app-einspruch')[0]).toContain(
      'Keine Rechtsauskunft. Rechtsstand 25. Dezember 2026',
    );
    // Eine Woche vor dem Ende, und das Ende steht im Titel.
    expect(links().find((link) => link.includes('google'))).toBe(
      'https://calendar.google.com/calendar/render?action=TEMPLATE' +
        '&text=Einspruch+bis+28.+Januar+2027%3A+Steuerbescheid+2025&dates=20270121%2F20270122',
    );

    const auswahl = seite().querySelector<HTMLSelectElement>('app-bundeslandwahl select')!;
    expect(auswahl.options).toHaveLength(17);
    auswahl.value = 'SACHSEN';
    auswahl.dispatchEvent(new Event('change'));
    const land = http.expectOne({ method: 'PUT', url: '/api/bundesland' });
    expect(land.request.body).toEqual({ land: 'SACHSEN' });
    land.flush(null);
    await beantworte('/api/ueberblick', stand);

    seite().querySelector<HTMLButtonElement>('app-einspruch > button')!.click();
    rahmen.detectChanges();
    const feld = seite().querySelector<HTMLInputElement>('input[type=date]')!;
    feld.value = '2026-12-20';
    seite().querySelector<HTMLButtonElement>('app-einspruch form button')!.click();
    const tag = http.expectOne({ method: 'PUT', url: '/api/dokumente/9/bereitstellung' });
    expect(tag.request.body).toEqual({ tag: '2026-12-20' });
    tag.flush(null);
    await beantworte('/api/ueberblick', {
      ...leer,
      fristen: {
        anzahl: 1,
        fristen: [
          {
            ...einspruch,
            rechenweg: { ...einspruch.rechenweg, bereitgestellt: '2026-12-20', zweifel: [] },
          },
        ],
      },
    });
    expect(text('app-einspruch dl div')[1]).toBe('Zum Abruf bereitgestellt20. Dezember 2026');
    expect(seite().querySelector('app-einspruch .hinweis, app-bundeslandwahl')).toBeNull();
  });

  it('behält die Auswahl der Person in den Bereichen', async () => {
    await oeffne('/ueberblick?wer=verantwortlich');
    const knopf = seite().querySelector('[aria-pressed=true]');
    expect(knopf?.textContent?.trim()).toBe('Für mich');
    await beantworte('/api/ueberblick?verantwortlich=true', {
      ...leer,
      bereiche: [
        { art: 'VERTRAEGE', anzahl: 2 },
        { art: 'ABHEFTEN', anzahl: 1 },
      ],
    });
    expect(links()).toEqual([
      '/ueberblick/kalender?wer=verantwortlich',
      '/ueberblick/vertraege?wer=verantwortlich',
      '/eingang/abheften',
      '/ueberblick/notfallmappe',
      '/ueberblick/umzug',
      '/ablageorte',
    ]);
  });

  it('erklärt, warum nichts dasteht, und bietet alle Dokumente an', async () => {
    await oeffne('/ueberblick');
    await beantworte('/api/ueberblick', leer);
    expect(text('[role=status]')).toEqual(['Hier steht gerade nichts an.', '']);
    // Notfallmappe und Umzug stehen immer da. Den Weg zu den Ablageorten braucht es nur am Handy.
    expect(links()).toEqual([
      '/ueberblick/kalender',
      '/ueberblick/notfallmappe',
      '/ueberblick/umzug',
      '/ablageorte',
    ]);

    [...seite().querySelectorAll('button')]
      .find((k) => k.textContent?.includes('aus allen Dokumenten'))!
      .click();
    await beantworte('/api/ueberblick?alle=true', leer);
    expect(text('button')).not.toContain('Fristen aus allen Dokumenten zeigen');
  });

  it('zeigt in einem Bereich nur dessen Fristen', async () => {
    await oeffne('/ueberblick/rechnungen?wer=m');
    await beantworte('/api/fristen?art=ZAHLUNG&besitzer=m', { anzahl: 1, fristen: [rechnung] });
    await beantworte('/api/kontobewegungen/vorschlaege?besitzer=m', []);
    expect(text('h1')).toEqual(['Rechnungen']);
    expect(text('[role=status]')).toEqual(['', '1 Frist', '']);
    expect(text('app-fristenliste .was > a')).toEqual(['Reifenwechsel']);
    expect(seite().querySelector('app-buchungsvorschlaege')).toBeNull();
  });

  it('fragt bei einer Buchung vom Konto, ob sie zur Rechnung passt', async () => {
    await oeffne('/ueberblick/rechnungen');
    await beantworte('/api/fristen?art=ZAHLUNG', { anzahl: 1, fristen: [rechnung] });
    await beantworte('/api/kontobewegungen/vorschlaege', [
      { rechnung: rechnung.dokument, buchung },
    ]);
    expect(text('app-buchungsvorschlaege .was')).toEqual([
      'Reifenwechsel64,00 € am 22. Dezember 2026 · Autohaus Beispiel GmbHReifen',
    ]);

    seite().querySelector<HTMLElement>('[aria-label="Passt zu Reifenwechsel"]')!.click();
    const anfrage = http.expectOne({ method: 'PUT', url: '/api/dokumente/7/buchungen/v1' });
    expect(anfrage.request.body).toEqual({ passt: true });
    anfrage.flush(null);
    await beantworte('/api/fristen?art=ZAHLUNG', { anzahl: 0, fristen: [] });
    await beantworte('/api/kontobewegungen/vorschlaege', []);
    expect(text('[role=status]')[0]).toBe('Bezahlt: Reifenwechsel');
    expect(document.activeElement).toBe(seite().querySelector('[role=status]'));
    expect(seite().querySelector('app-buchungsvorschlaege')).toBeNull();
  });

  it('führt bei einem ausgerechneten Kündigungstag zum Vertrag', async () => {
    await oeffne('/ueberblick/fristen');
    const frist = { ...vorbei, tage: 3, art: 'KUENDIGUNG', ausVertrag: true };
    await beantworte('/api/fristen', { anzahl: 1, fristen: [frist] });
    expect(text('app-fristenliste .was > p:first-of-type')).toEqual(['Kündigen bis spätestens']);
    expect(links()[0]).toBe('/ueberblick/vertraege/8');
  });

  it('nimmt Erledigtes heraus und holt es auf Wunsch zurück', async () => {
    await oeffne('/ueberblick/fristen');
    await beantworte('/api/fristen', { anzahl: 1, fristen: [rechnung] });
    const setze = async (knopf: string, erledigt: boolean, danach: object[]) => {
      seite().querySelector<HTMLElement>(knopf)!.click();
      const anfrage = http.expectOne('/api/dokumente/7/fristen/a/erledigt');
      expect(anfrage.request.method).toBe('PUT');
      expect(anfrage.request.body).toEqual({ erledigt });
      anfrage.flush(null);
      await beantworte('/api/fristen', { anzahl: danach.length, fristen: danach });
    };

    await setze('[aria-label="Bezahlt: Zahlbar bis, Reifenwechsel"]', true, []);
    expect(text('app-fristenliste [role=status]')).toEqual(['Bezahlt: Reifenwechsel']);
    expect(document.activeElement).toBe(seite().querySelector('app-fristenliste [role=status]'));
    await setze('.gemeldet button', false, [rechnung]);
    expect(text('app-fristenliste [role=status]')).toEqual(['Wieder offen: Reifenwechsel']);
    expect(text('app-fristenliste .was > a')).toEqual(['Reifenwechsel']);
  });

  it('zeigt auch die erledigten', async () => {
    await oeffne('/ueberblick/fristen?erledigt=true');
    const erledigt = { person: 'Max', am: '2026-12-24' };
    await beantworte('/api/fristen?erledigt=true', {
      anzahl: 1,
      fristen: [{ ...rechnung, erledigt }],
    });
    expect(text('app-fristenliste .was')[0]).toContain(
      'Als bezahlt gekennzeichnet am 24. Dezember 2026 von Max',
    );
    expect(text('app-fristenliste button')).toEqual(['Wieder öffnen']);
  });

  it('zeigt nach der Meldung nur, was neu ist', async () => {
    await oeffne('/ueberblick/fristen?wer=verantwortlich&neuSeit=2026-12-20T10:00:00Z');
    await beantworte('/api/fristen?verantwortlich=true&neuSeit=2026-12-20T10:00:00Z', {
      anzahl: 1,
      fristen: [rechnung],
    });
    expect(seite().textContent).toContain('Neu für dich seit 20.');
    const alle = [...seite().querySelectorAll('button')].find((k) =>
      k.textContent?.includes('Alle Fristen zeigen'),
    )!;
    alle.click();
    await beantworte('/api/fristen?verantwortlich=true', { anzahl: 1, fristen: [rechnung] });
  });

  it('zeigt bei einem Scan den Ausschnitt zum Vergleichen', async () => {
    await oeffne('/ueberblick/fristen');
    const scan = {
      ...vorbei,
      angabe: { ...angabe('c', undefined, '23.12.2026', 'OFFEN'), dokument: 8 },
    };
    await beantworte('/api/fristen', { anzahl: 1, fristen: [scan] });
    const [block] = await rahmen.getDeferBlocks();
    await block.render(DeferBlockState.Complete);
    await beantworte('/api/dokumente/8/seiten/2', {
      text: 'Antwort: 23.12.2026 bitte',
      woerter: [[9, 19, 1000, 1000, 2000, 1200]],
    });
    expect(seite().querySelector('app-ausschnitt img')?.getAttribute('src')).toBe(
      '/api/dokumente/8/seiten/2/bild?ngsw-bypass',
    );
    expect(text('app-faktkarte button')).toEqual(['Bestätigen', 'Berichtigen', 'Kopieren']);
  });
});
