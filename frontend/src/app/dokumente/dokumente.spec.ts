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

const dokument = {
  id: 'd1',
  nummer: 7,
  titel: 'Mietvertrag',
  gemeinsam: false,
  erstelltAm: '2026-01-02T10:00:00Z',
  pfad: 'Wohnen/mietvertrag.pdf',
  besitzer: ['Erika', 'Max'],
  original: { zustand: 'UNBEKANNT', fragen: false, ort: [], ortEntfernt: false },
};

@Component({ imports: [RouterOutlet], template: '<router-outlet />' })
class Rahmen {}

describe('Dokumente', () => {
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
    await TestBed.inject(Router).navigateByUrl(adresse);
  }

  /** `whenStable` wartet auf alle Anfragen, hier sind oft noch welche offen. */
  async function zeichne() {
    await new Promise((weiter) => setTimeout(weiter));
    rahmen.detectChanges();
  }

  async function beantworte(adresse: string, antwort: unknown): Promise<TestRequest> {
    const anfrage = await vi.waitFor(() => {
      rahmen.detectChanges();
      return http.expectOne((a) => a.urlWithParams === adresse);
    });
    if (typeof antwort === 'number') {
      anfrage.flush({}, { status: antwort, statusText: 'Fehler' });
    } else {
      anfrage.flush(antwort as object);
    }
    await zeichne();
    return anfrage;
  }

  it('zeigen erst die eigenen und auf Wunsch die einer anderen Person', async () => {
    await oeffne('/dokumente');
    await beantworte('/api/personen/namen', [{ id: 'p2', name: 'Max' }]);
    await beantworte('/api/dokumente?seite=0', { gesamt: 120, dokumente: [dokument] });

    expect(text('h2')).toEqual(['Mietvertrag']);
    expect(text('.pfad')).toEqual(['Wohnen/mietvertrag.pdf']);
    expect(text('nav')).toEqual(['Teil 1 von 3Ältere']);

    knopf('Max').click();
    await beantworte('/api/dokumente?besitzer=p2&seite=0', { gesamt: 0, dokumente: [] });
    expect(text('[role=status]')).toEqual(['Hier gibt es noch keine Dokumente.']);

    knopf('Alle Dokumente zeigen').click();
    await beantworte('/api/dokumente?alle=true&seite=0', { gesamt: 1, dokumente: [dokument] });
    expect(knopf('Alle').getAttribute('aria-pressed')).toBe('true');
  });

  it('zeigen nur einen Ordner, bis jemand alle wählt oder sucht', async () => {
    await oeffne('/dokumente?ordner=Wohnen%2F2025&wer=alle');
    await beantworte('/api/dokumente?alle=true&verzeichnis=Wohnen/2025&seite=0', {
      gesamt: 1,
      dokumente: [dokument],
    });
    expect(text('.ordner p')).toEqual(['Ordner Wohnen/2025']);

    knopf('Alle Ordner').click();
    await beantworte('/api/dokumente?alle=true&seite=0', { gesamt: 1, dokumente: [dokument] });
    expect(text('.ordner')).toEqual([]);
  });

  it('zeigen nur, was neu ist, bis jemand auch ältere will', async () => {
    const seit = '2026-01-02T10:00:00Z';
    await oeffne(`/dokumente?neuSeit=${seit}`);
    await beantworte(`/api/dokumente?neuSeit=${seit}&seite=0`, {
      gesamt: 1,
      dokumente: [dokument],
    });
    expect(text('.ordner p')).toEqual([
      'Neu für dich seit 2. Januar 2026. Passt ein Ordner nicht, ändere ihn im Eingang.',
    ]);
    expect(knopf('Für mich').getAttribute('aria-pressed')).toBe('true');

    knopf('Auch ältere zeigen').click();
    await beantworte('/api/dokumente?seite=0', { gesamt: 2, dokumente: [dokument] });
    expect(text('.ordner')).toEqual([]);
    expect(knopf('Meine').getAttribute('aria-pressed')).toBe('true');

    // Was kein Zeitpunkt ist, zählt nicht.
    await TestBed.inject(Router).navigateByUrl('/dokumente?neuSeit=gestern&teil=2');
    await beantworte('/api/dokumente?seite=1', { gesamt: 60, dokumente: [dokument] });
    expect(text('.ordner')).toEqual([]);
  });

  it('finden Text und führen zur Fundstelle', async () => {
    await oeffne('/dokumente?frage=Kaution');
    const stelle = { seite: 3, text: 'Die Kaution beträgt', marken: [{ anfang: 4, ende: 11 }] };
    await beantworte('/api/suche?frage=Kaution', {
      nurWortlaut: true,
      treffer: [{ dokument, stellen: [stelle] }],
    });

    expect(text('mark')).toEqual(['Kaution']);
    expect(text('.hinweis')[0]).toContain('nur Wörter');
    expect(seite().querySelector('h2 a')?.getAttribute('href')).toBe(
      '/dokumente/7?frage=Kaution&seite=3',
    );
  });

  it('sagen, wenn es ein Dokument nicht gibt oder es nicht zu sehen ist', async () => {
    await oeffne('/dokumente/7');
    await beantworte('/api/dokumente/7', 404);
    expect(text('h1')).toEqual(['Dokument nicht gefunden']);
    expect(text('a')).toEqual(['Zurück zur Liste']);

    await TestBed.inject(Router).navigateByUrl('/dokumente/unsinn');
    await zeichne();
    expect(text('h1')).toEqual(['Dokument nicht gefunden']);
    http.expectNone((a) => a.url.includes('unsinn'));
  });

  const einzelheiten = {
    dokument,
    ordner: [] as string[],
    dateien: [{ pfad: dokument.pfad, eigene: false, duplikat: false, groesse: 26_400 }],
    eingaenge: [{ quelle: 'BESTAND', name: 'Bestand', am: '2026-01-02T10:00:00Z' }],
    bewegungen: [],
    vermutlichDasselbe: [],
    verantwortlich: [],
  };
  const inhalt = { ergebnis: 'GELESEN', unvollstaendig: false, seiten: 3, alsBild: true };

  it('zeigen, mit welcher E-Mail ein Dokument kam', async () => {
    await oeffne('/dokumente/7');
    await beantworte('/api/dokumente/7', {
      ...einzelheiten,
      eingaenge: [{ quelle: 'POSTFACH', name: 'erika@example.org', am: '2026-01-02T10:00:00Z' }],
    });
    await beantworte('/api/dokumente/7/inhalt', inhalt);
    await beantworte('/api/dokumente/7/emails', [
      {
        id: 'm1',
        absender: 'Stadtwerke <rechnung@example.com>',
        betreff: 'Deine Rechnung',
        gesendetAm: '2026-01-02T09:00:00Z',
        ausgelassen: 1,
        original: true,
        postfach: 'q4',
        adresse: 'rechnung@example.com',
      },
    ]);
    const seite = rahmen.nativeElement as HTMLElement;
    const text = seite.textContent!.replace(/\s+/g, ' ');
    expect(text).toContain('E-Mail an erika@example.org');
    expect(text).toContain('Stadtwerke <rechnung@example.com>');
    expect(text).toContain('Deine Rechnung');
    expect(text).toContain('Ein weiterer Anhang');
    expect(seite.querySelector('app-email-abschnitt a')?.getAttribute('href')).toBe(
      '/api/dokumente/7/emails/m1/datei?ngsw-bypass',
    );
    seite.querySelector<HTMLButtonElement>('app-email-abschnitt button')!.click();
    expect(http.expectOne('/api/postfaecher/q4/absender').request.body).toEqual({
      adresse: 'rechnung@example.com',
      einlesen: false,
    });
  });

  it('springen in der Ansicht von Fundstelle zu Fundstelle', async () => {
    const ziel = vi.fn();
    Element.prototype.scrollIntoView = ziel;
    await oeffne('/dokumente/7?frage=Kaution&seite=1');
    await beantworte('/api/dokumente/7', einzelheiten);
    await beantworte('/api/dokumente/7/inhalt', inhalt);
    await beantworte('/api/suche/7?frage=Kaution', [
      { seite: 3, anfang: 0, ende: 19, marken: [{ anfang: 4, ende: 11 }] },
      { seite: 2, anfang: 0, ende: 8, marken: [{ anfang: 0, ende: 7 }] },
    ]);
    await beantworte('/api/dokumente/7/seiten/3', {
      text: 'Die Kaution beträgt',
      wartet: false,
      unsicher: false,
      woerter: [
        [0, 3, 1000, 2000, 1500, 2200, 99],
        [4, 11, 1600, 2000, 2600, 2200, 99],
      ],
    });
    const bild = seite().querySelector('img')!;
    expect(bild.src).toContain('/api/dokumente/7/seiten/3/bild');
    expect(ziel).not.toHaveBeenCalled();
    bild.dispatchEvent(new Event('load'));
    await zeichne();

    expect(text('.wort')).toEqual(['Kaution']);
    expect(seite().querySelector<HTMLElement>('.wort')?.style.left).toBe('16%');
    expect(ziel.mock.contexts).toEqual([seite().querySelector('.wort')]);
    expect(text('dd').slice(0, 2)).toEqual(['7', 'Erika, Max']);
    expect(seite().querySelector('a[download]')?.getAttribute('href')).toBe(
      '/api/dokumente/7/datei?ngsw-bypass',
    );

    knopf('Nächste Fundstelle').click();
    await beantworte('/api/dokumente/7/seiten/2', {
      text: 'Kaution.',
      wartet: false,
      unsicher: false,
    });
    expect(seite().querySelector('img')!.src).toContain('/seiten/2/bild');
    knopf('Nur Text').click();
    await zeichne();
    expect(text('.nur-text mark')).toEqual(['Kaution']);
  });

  it('nennen Absender und Datum, sobald sie feststehen', async () => {
    await oeffne('/dokumente');
    await beantworte('/api/dokumente?seite=0', {
      gesamt: 2,
      dokumente: [{ ...dokument, absender: 'Hausverwaltung', datum: '2025-11-03' }, dokument],
    });
    expect(text('li .neben:not(.pfad)')).toEqual([
      'Hausverwaltung, 3. November 2025',
      'Aufgenommen am 2. Januar 2026',
    ]);
  });

  it('zeigen, wohin ein Dokument gehört und warum', async () => {
    await oeffne('/dokumente/7');
    await beantworte('/api/dokumente/7', {
      ...einzelheiten,
      dokument: { ...dokument, absender: 'Finanzamt', datum: '2025-08-03' },
      art: 'Bescheid',
      kategorie: 'Steuern',
      ordner: ['Erika', 'Steuern', '2024'],
      einordnung: {
        id: 'e7',
        zustand: 'VORGESCHLAGEN',
        fristBis: '2026-01-09T10:00:00Z',
        unsicher: true,
        teilweiseGelesen: true,
        gruende: [
          { art: 'TEXTSTELLE', text: 'Bescheid für 2024' },
          { art: 'NENNT_PERSON', text: 'Erika' },
          { art: 'LLM_UNSICHER' },
        ],
        alternativen: [{ besitzer: 'Erika', kategorie: 'Bank' }, { kategorie: 'Wohnen' }],
      },
    });
    expect(text('dd')).toEqual([
      '7',
      'Erika, Max',
      'Alle, die es sehen',
      'Bescheid',
      'Finanzamt',
      '3. August 2025',
      'Steuern',
      'Ordner mit vorhandenen Dokumenten',
    ]);
    const [abschnitt] = text('app-einordnung-abschnitt');
    expect(abschnitt).toContain('Erika / Steuern / 2024');
    expect(abschnitt).toContain('nicht sicher');
    expect(abschnitt).toContain('Im Dokument steht: „Bescheid für 2024“');
    expect(abschnitt).toContain('Aus dem Haushalt nennt es nur Erika.');
    expect(abschnitt).toContain('Nur teilweise gelesen');
    expect(abschnitt).toContain('Auch möglich: Erika / Bank, Gemeinsam / Wohnen');
    expect(abschnitt).toContain('gilt ab 9. Januar 2026 als angenommen');
  });

  it('lassen sich auf ihrer Seite bestätigen und zeigen, wer was entschieden hat', async () => {
    await oeffne('/dokumente/7');
    const einordnung = {
      id: 'e7',
      zustand: 'VORGESCHLAGEN',
      fristBis: '2026-01-09T10:00:00Z',
      unsicher: true,
      teilweiseGelesen: false,
      gruende: [],
      alternativen: [],
    };
    const ordner = ['Erika', 'Bank', '2025'];
    await beantworte('/api/dokumente/7', { ...einzelheiten, ordner, einordnung });
    expect(text('dl div')).toContain('Kümmert sich Alle, die es sehen');
    knopf('Passt so').click();
    const anfrage = await beantworte('/api/vorschlaege/bestaetigung', null);
    expect(anfrage.request.body).toEqual({ dokumente: [{ nummer: 7, einordnung: 'e7' }] });
    await beantworte('/api/dokumente/7', {
      ...einzelheiten,
      ordner,
      einordnung: { ...einordnung, zustand: 'BESTAETIGT', entschiedenVon: 'Max' },
    });
    expect(text('app-einordnung-abschnitt [role=status]')).toEqual(['Bestätigt von Max']);
    expect(text('app-einordnung-abschnitt .hinweis')).toEqual([]);
    expect(knopf('Passt so')).toBeUndefined();
    expect(knopf('Anderen Ordner wählen')).toBeDefined();
  });

  it('zeigen ihren Verlauf, das Neueste zuerst', async () => {
    await oeffne('/dokumente/7');
    await beantworte('/api/dokumente/7', einzelheiten);
    await beantworte('/api/dokumente/7/inhalt', { ...inhalt, gelesenAm: '2026-01-02T10:01:00Z' });
    const eintrag = {
      nummer: 7,
      titel: dokument.titel,
      art: 'dokument_umbenannt',
      ruecknahme: 'NIE',
      text: { schluessel: 'verlauf.umbenannt', werte: { alt: 'A', neu: 'B' } },
    };
    const datei = { schluessel: 'verlauf.datei', werte: { von: 'a.pdf', nach: 'b.pdf' } };
    await beantworte('/api/verlauf?dokument=7', {
      weitere: true,
      letzter: 'v1',
      eintraege: [
        { ...eintrag, id: 'v3', am: '2026-01-04T10:00:00Z' },
        { ...eintrag, id: 'v2', am: '2026-01-03T10:00:00Z', art: 'datei_verschoben', text: datei },
        { ...eintrag, id: 'v1', am: '2026-01-02T10:00:30Z' },
      ],
    });
    // Älteres fehlt noch. Deshalb steht auch nicht da, wann es aufgenommen wurde.
    expect(text('app-verlaufsliste li p:first-child')).toEqual([
      'Umbenannt von „A“ in „B“',
      'Inhalt gelesen',
      'Umbenannt von „A“ in „B“',
    ]);
    const weiter = [...seite().querySelectorAll('a')].find(
      (a) => a.textContent?.trim() === 'Ganzen Verlauf zeigen',
    );
    expect(weiter?.getAttribute('href')).toBe('/dokumente/verlauf?dokument=7');
  });

  it('nennen Duplikate und was vermutlich dasselbe ist', async () => {
    await oeffne('/dokumente/7');
    await beantworte('/api/dokumente/7', {
      ...einzelheiten,
      dateien: [
        { pfad: 'Archiv/a.pdf', eigene: true, duplikat: false, groesse: 26_400 },
        { pfad: 'Duplikate/b.pdf', eigene: true, duplikat: true, groesse: 26_400 },
      ],
      vermutlichDasselbe: [{ nummer: 1234, titel: 'Scan 12' }],
      verantwortlich: ['Erika', 'Max'],
    });
    expect(text('dl div')).toContain('Kümmert sich Erika und Max');
    expect(text('li .neben').filter((zeile) => zeile.startsWith('Duplikat'))).toHaveLength(1);
    expect(text('.hinweis')).toEqual(['Vermutlich dasselbe wie „Scan 12“ (Nummer 1234)']);
    expect(seite().querySelector('.hinweis a')?.getAttribute('href')).toBe('/dokumente/1234');
  });

  it('legen die Datei auf Wunsch zurück', async () => {
    vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] });
    try {
      const weg = { von: 'Intern/scan.pdf', nach: 'Archiv/a.pdf', am: '2026-01-02T10:00:00Z' };
      const davor = {
        ...weg,
        id: 'b0',
        von: 'Eingang/scan.pdf',
        nach: weg.von,
        zustand: 'AUSGEFUEHRT',
        ruecknehmbar: false,
      };
      await oeffne('/dokumente/7');
      await beantworte('/api/dokumente/7', {
        ...einzelheiten,
        bewegungen: [{ ...weg, id: 'b1', zustand: 'AUSGEFUEHRT', ruecknehmbar: true }, davor],
      });
      const umzuege = () => text('app-umzuege li').join(' ');
      expect(umzuege()).toContain('Nach Archiv/a.pdf');
      expect(text('app-umzuege button')).toEqual(['Zurücklegen']);

      const knopfDort = seite().querySelector<HTMLButtonElement>('app-umzuege button')!;
      expect(knopfDort.getAttribute('aria-label')).toBe('Zurücklegen nach Intern/scan.pdf');
      knopfDort.click();
      await beantworte('/api/dokumente/7/bewegungen/b1/ruecknahme', null);
      const geplant = {
        ...weg,
        id: 'b2',
        von: weg.nach,
        nach: weg.von,
        zustand: 'GEPLANT',
        person: 'Erika',
        ruecknehmbar: false,
      };
      const zurueckgenommen = { ...weg, id: 'b1', zustand: 'ZURUECKGENOMMEN', ruecknehmbar: false };
      await beantworte('/api/dokumente/7', {
        ...einzelheiten,
        bewegungen: [geplant, zurueckgenommen, davor],
      });
      expect(document.activeElement?.textContent).toBe('Umzüge der Datei');
      expect(umzuege()).toContain('zurückgelegt von Erika');
      expect(text('app-umzuege [role=status]')).toEqual(['Die Datei zieht gleich um.']);

      // Bis sie dort ist, sieht die Seite von selbst nach, danach nicht mehr.
      vi.advanceTimersByTime(2000);
      await beantworte('/api/dokumente/7', {
        ...einzelheiten,
        bewegungen: [
          { ...geplant, zustand: 'AUSGEFUEHRT', ruecknehmbar: true },
          zurueckgenommen,
          davor,
        ],
      });
      expect(text('app-umzuege [role=status]')).toEqual([]);
      vi.advanceTimersByTime(10_000);
      await zeichne();
      http.expectNone('/api/dokumente/7');

      seite().querySelector<HTMLButtonElement>('app-umzuege button')!.click();
      await beantworte('/api/dokumente/7/bewegungen/b2/ruecknahme', 409);
      expect(text('app-umzuege [role=alert]')).toHaveLength(1);
      await beantworte('/api/dokumente/7', { ...einzelheiten, bewegungen: [davor] });
    } finally {
      vi.useRealTimers();
    }
  });

  it('sagen, was beim Einlesen noch fehlt', async () => {
    await oeffne('/dokumente');
    await beantworte('/api/einlesen/stand', {
      gefunden: 1200,
      gelesen: 1100,
      wartend: 97,
      gescheitert: 3,
      vonHand: 0,
    });
    expect(text('app-seite p').join(' ')).toContain(
      '97 von 1.200 warten noch auf das Einlesen. 3 Dateien ließen sich nicht lesen.',
    );
    expect(seite().querySelector('a[href="/dokumente/einlesen"]')).not.toBeNull();
  });

  describe('beim Einlesen', () => {
    const kaputt = {
      id: 'k1',
      nummer: 8,
      titel: 'scan',
      pfad: 'Wohnen/scan.pdf',
      grund: 'BESCHAEDIGT',
      seit: '2026-01-02T10:00:00Z',
    };
    const gesperrt = {
      id: 'k2',
      titel: 'gesperrt.pdf',
      pfad: 'gesperrt.pdf',
      grund: 'NICHT_GEHOLT',
    };
    const stand = { gefunden: 5, gelesen: 2, wartend: 1, gescheitert: 2, vonHand: 0 };

    beforeEach(async () => {
      vi.useFakeTimers({ toFake: ['setInterval', 'clearInterval'] });
      await oeffne('/dokumente/einlesen');
      await beantworte('/api/einlesen/stand', stand);
      await beantworte('/api/einlesen/gescheitert?seite=0', {
        gesamt: 2,
        eintraege: [kaputt, gesperrt],
      });
    });
    afterEach(() => vi.useRealTimers());

    it('zeigen sie Zähler, die sich von selbst aktualisieren, und dann auch die Liste', async () => {
      expect(text('dd')).toEqual(['5', '2', '1', '2']);
      expect(text('h3')).toEqual(['scan', 'gesperrt.pdf']);

      vi.advanceTimersByTime(5_000);
      await beantworte('/api/einlesen/stand', { ...stand, gelesen: 3, wartend: 0 });
      await beantworte('/api/einlesen/gescheitert?seite=0', { gesamt: 1, eintraege: [kaputt] });
      expect(text('dd')).toEqual(['5', '3', '0', '2']);
      expect(text('h3')).toEqual(['scan']);

      // Wartet nichts mehr, wird seltener gefragt.
      vi.advanceTimersByTime(5_000);
      await zeichne();
      http.expectNone('/api/einlesen/stand');
    });

    it('lassen sich Titel und Kategorie ergänzen, wenn es das Dokument schon gibt', async () => {
      expect(knopf('Titel und Kategorie angeben für gesperrt.pdf')).toBeUndefined();
      knopf('Titel und Kategorie angeben für scan').click();
      await beantworte('/api/kategorien', ['Steuern', 'Wohnen']);
      const [titel, kategorie] = seite().querySelectorAll('input');
      expect(titel.value).toBe('scan');
      expect(kategorie.list?.options.length).toBe(2);
      titel.value = 'Mietvertrag';
      kategorie.value = 'Wohnen';
      knopf('Speichern').click();

      const anfrage = await beantworte('/api/dokumente/8/angaben', null);
      expect(anfrage.request.body).toEqual({
        titel: 'Mietvertrag',
        kategorie: 'Wohnen',
        neueKategorie: false,
      });
      await zeichne();
      expect(text('section [role=status]')).toEqual([
        '„Mietvertrag“ steht jetzt bei den Dokumenten.',
      ]);
      expect(seite().querySelector('form')).toBeNull();
    });

    it('entsteht eine neue Kategorie erst nach einer Bestätigung', async () => {
      knopf('Titel und Kategorie angeben für scan').click();
      await beantworte('/api/kategorien', ['Wohnen']);
      const kategorie = seite().querySelectorAll('input')[1];
      const tippe = async (wert: string) => {
        kategorie.value = wert;
        kategorie.dispatchEvent(new Event('input', { bubbles: true }));
        await zeichne();
      };
      await tippe('Wohnungen');
      knopf('Speichern').click();
      await beantworte('/api/dokumente/8/angaben', 409);
      expect(knopf('Speichern')).toBeUndefined();

      // Wer etwas anderes einträgt, hat das Neue nicht bestätigt.
      await tippe('Haustiere');
      knopf('Speichern').click();
      const ohne = await beantworte('/api/dokumente/8/angaben', 409);
      expect(ohne.request.body).toMatchObject({ kategorie: 'Haustiere', neueKategorie: false });

      knopf('Neue Kategorie anlegen').click();
      const mit = await beantworte('/api/dokumente/8/angaben', null);
      expect(mit.request.body).toMatchObject({ kategorie: 'Haustiere', neueKategorie: true });
    });

    it('lässt sich ein neuer Versuch nur einmal auslösen', async () => {
      knopf('gesperrt.pdf erneut versuchen').click();
      knopf('gesperrt.pdf erneut versuchen').click();
      await beantworte('/api/einlesen/gescheitert/k2/versuch', null);
      expect(text('section [role=status]')[0]).toContain('wird noch einmal gelesen');
      await beantworte('/api/einlesen/gescheitert?seite=0', { gesamt: 1, eintraege: [kaputt] });
      expect(text('h3')).toEqual(['scan']);
    });
  });

  it('zeigen bei E-Rechnungen die Daten und was ihnen auf den Seiten widerspricht', async () => {
    Element.prototype.scrollIntoView = vi.fn();
    await oeffne('/dokumente/7');
    await beantworte('/api/dokumente/7', einzelheiten);
    await beantworte('/api/dokumente/7/inhalt', { ...inhalt, seiten: 2, rechnungsseite: 2 });
    const daten = 'Rechnung\nIBAN: DE02 1203';
    await beantworte('/api/dokumente/7/widersprueche', [
      {
        feld: 'IBAN',
        inDaten: 'DE02 1203',
        seite: 2,
        anfang: 15,
        ende: 24,
        aufSeite: { wert: 'DE89 3704', seite: 1, anfang: 5, ende: 14 },
      },
      { feld: 'RECHNUNGSBETRAG', inDaten: '9,50 EUR', seite: 2, anfang: 0, ende: 8 },
    ]);
    await zeichne();
    expect(text('app-rechnungsabgleich li')).toEqual([
      'IBAN In den Daten: DE02 1203 Auf Seite 1: DE89 3704',
      'Rechnungsbetrag In den Daten: 9,50 EUR Auf den Seiten steht dieser Wert nicht.',
    ]);
    expect(seite().querySelector('app-betrachter img')).not.toBeNull();

    seite().querySelector<HTMLElement>('app-rechnungsabgleich li a')!.click();
    await beantworte('/api/dokumente/7/seiten/2', {
      text: daten,
      wartet: false,
      unsicher: false,
      woerter: [],
    });
    await zeichne();
    expect(text('app-rechnungsansicht mark')).toEqual(['DE02 1203']);
    // Zu dieser Seite gibt es kein Bild, also auch nichts zu vergrößern.
    expect(seite().querySelector('app-betrachter img')).toBeNull();
    expect(knopf('Größer')).toBeUndefined();
    expect(knopf('Nur Text')).toBeUndefined();
  });

  it('nennen den Grund, wenn sich ein Dokument nicht lesen lässt', async () => {
    await oeffne('/dokumente/7');
    await beantworte('/api/dokumente/7', einzelheiten);
    await beantworte('/api/dokumente/7/inhalt', { ...inhalt, ergebnis: 'PASSWORT', seiten: 0 });
    expect(text('.hinweis')[0]).toContain('mit einem Passwort geschützt');
    expect(seite().querySelector('app-betrachter')).toBeNull();
    expect(seite().querySelector('a[download]')).not.toBeNull();
  });
});
