import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { routes } from '../app.routes';
import { wortlaut } from '../sprache/wortlaut.testhilfe';

class Strom extends EventTarget {
  static readonly CLOSED = 2;
  static readonly alle: Strom[] = [];
  readyState = 1;
  onerror?: () => void;

  constructor(readonly url: string) {
    super();
    Strom.alle.push(this);
  }

  close() {
    this.readyState = Strom.CLOSED;
  }

  schicke(art: string, inhalt: object) {
    this.dispatchEvent(new MessageEvent(art, { data: JSON.stringify(inhalt) }));
  }
}

describe('Assistent', () => {
  const am = '2026-01-02T10:00:00Z';
  const frage = {
    id: 'f1',
    rolle: 'PERSON',
    text: 'Hallo',
    zustand: 'FERTIG',
    erstelltAm: am,
    karten: [],
    unbelegt: [],
    auftrag: false,
    fakten: [],
    umgehaengte: [],
  };
  const offen = {
    id: 'a1',
    rolle: 'WUEHLMAUS',
    text: '',
    zustand: 'LAEUFT',
    erstelltAm: am,
    karten: [],
    unbelegt: [],
    auftrag: false,
    fakten: [],
    umgehaengte: [],
  };
  const gespraech = { id: 'g1', titel: 'Hallo', nachrichten: [frage, offen] };
  let http: HttpTestingController;
  let rahmen: RouterTestingHarness;

  const seite = () => rahmen.routeNativeElement!;
  const text = (auswahl: string) =>
    [...seite().querySelectorAll(auswahl)].map((e) => e.textContent?.replace(/\s+/g, ' ').trim());
  const knopf = (name: string) =>
    [...seite().querySelectorAll('button')].find((k) => k.textContent?.trim() === name);

  async function zeichne() {
    await new Promise((weiter) => setTimeout(weiter));
    rahmen.detectChanges();
  }

  async function beantworte(method: string, url: string, antwort: object | null, status = 200) {
    const anfrage = await vi.waitFor(() => {
      rahmen.detectChanges();
      return http.expectOne({ method, url });
    });
    anfrage.flush(antwort, { status, statusText: String(status) });
    await zeichne();
    return anfrage.request;
  }

  async function oeffne(adresse: string) {
    rahmen = await RouterTestingHarness.create(adresse);
    await beantworte('GET', '/api/gespraeche', []);
  }

  function schreibe(nachricht: string) {
    seite().querySelector('textarea')!.value = nachricht;
    knopf('Senden')!.click();
  }

  beforeEach(() => {
    Strom.alle.length = 0;
    vi.stubGlobal('EventSource', Strom);
    vi.stubGlobal('scrollTo', vi.fn());
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter(routes)],
    });
    http = TestBed.inject(HttpTestingController);
  });
  afterEach(() => vi.unstubAllGlobals());

  it('beginnt ein Gespräch und zeigt die Antwort, während sie entsteht', async () => {
    await oeffne('/assistent');
    schreibe(' Hallo ');
    expect((await beantworte('POST', '/api/gespraeche', gespraech)).body).toEqual({
      text: 'Hallo',
    });
    await vi.waitFor(() => expect(TestBed.inject(Router).url).toBe('/assistent?gespraech=g1'));
    await beantworte('GET', '/api/gespraeche', [{ id: 'g1', titel: 'Hallo', geaendertAm: am }]);
    await zeichne();
    expect(text('nav a')).toEqual(['Hallo 2. Januar 2026'.replace(' ', '')]);
    expect(text('li > p:not(.wer, .hinweis, .neben)')).toEqual(['Hallo', '…']);

    const [strom] = Strom.alle;
    expect(strom.url).toBe('/api/gespraeche/g1/antworten/a1?ngsw-bypass');
    strom.schicke('text', { ab: 0, text: 'Guten ' });
    strom.schicke('text', { ab: 6, text: 'Tag' });
    await zeichne();
    expect(text('li > p:not(.wer, .hinweis, .neben)')).toEqual(['Hallo', 'Guten Tag']);
    expect(knopf('Senden')).toBeUndefined();

    // Nach dem Wiederverbinden kommt alles noch einmal.
    strom.schicke('text', { ab: 0, text: 'Guten Tag, Er' });
    await zeichne();
    expect(text('li > p:not(.wer, .hinweis, .neben)')[1]).toBe('Guten Tag, Er');

    strom.schicke('ende', { ...offen, zustand: 'FERTIG', text: 'Guten Tag, Erika.' });
    await zeichne();
    expect(text('li > p:not(.wer, .hinweis, .neben)')[1]).toBe('Guten Tag, Erika.');
    expect(text('form > [role=status]')).toEqual(['Die Antwort ist da.']);
    expect(strom.readyState).toBe(Strom.CLOSED);
    expect(knopf('Senden')).toBeDefined();
    expect(Strom.alle.length).toBe(1);
  });

  it('behält die fertige Antwort, wenn gleichzeitig ein älterer Stand eintrifft', async () => {
    await oeffne('/assistent');
    schreibe('Hallo');
    await beantworte('POST', '/api/gespraeche', gespraech);
    const geladen = await vi.waitFor(() => {
      rahmen.detectChanges();
      return http.expectOne('/api/gespraeche/g1');
    });
    await vi.waitFor(() => expect(Strom.alle.length).toBe(1));

    // Beides vor dem nächsten Zeichnen: Der Server hat das Gespräch gelesen, bevor die Antwort fertig war.
    Strom.alle[0].schicke('ende', { ...offen, zustand: 'FERTIG', text: 'Guten Tag, Erika.' });
    geladen.flush(gespraech);
    await zeichne();
    await zeichne();
    expect(text('li > p:not(.wer, .hinweis, .neben)')).toEqual(['Hallo', 'Guten Tag, Erika.']);
    expect(knopf('Senden')).toBeDefined();
  });

  it('zeigt gefundene Dokumente, noch bevor das LLM schreibt', async () => {
    await oeffne('/assistent?gespraech=g1');
    await beantworte('GET', '/api/gespraeche/g1', gespraech);
    const dokument = {
      id: 'd1',
      nummer: 7,
      titel: 'Mietvertrag',
      gemeinsam: false,
      erstelltAm: am,
      pfad: 'Wohnen/vertrag.pdf',
      besitzer: ['Erika'],
      original: { zustand: 'UNBEKANNT', fragen: false, ort: [], ortEntfernt: false },
    };
    const karten = [{ nr: 1, dokument, seite: 3, quelle: false }];
    Strom.alle[0].schicke('karten', karten);
    await zeichne();
    expect(text('h3')).toEqual(['Mietvertrag']);
    expect(text('form > [role=status]')[0]).toContain('Ein Dokument gefunden');
    expect(seite().querySelector('a[href="/dokumente/7?frage=Hallo&seite=3"]')).not.toBeNull();
    expect(Strom.alle.length).toBe(1);

    const hinweis = 'Es ist noch kein LLM eingestellt.';
    Strom.alle[0].schicke('ende', {
      ...offen,
      zustand: 'GESCHEITERT',
      hinweis: wortlaut(hinweis),
      karten,
    });
    await zeichne();
    expect(text('h3')).toEqual(['Mietvertrag']);
    expect(text('.hinweis')).toEqual([hinweis]);
  });

  it('zeigt nach der Antwort ihre Quellen und markiert, was nicht belegt ist', async () => {
    await oeffne('/assistent?gespraech=g1');
    await beantworte('GET', '/api/gespraeche/g1', gespraech);
    const karten = [1, 2, 3, 4].map((nr) => ({
      nr,
      dokument: {
        id: `d${nr}`,
        nummer: nr,
        titel: `Brief ${nr}`,
        gemeinsam: true,
        erstelltAm: am,
        besitzer: [],
        original: { zustand: 'UNBEKANNT', fragen: false, ort: [], ortEntfernt: false },
      },
      seite: 1,
      quelle: false,
    }));
    const [strom] = Strom.alle;
    strom.schicke('karten', karten);
    await zeichne();
    expect(text('.karten[aria-label="Gefundene Dokumente"] h3').length).toBe(3);

    strom.schicke('ende', {
      ...offen,
      zustand: 'FERTIG',
      text: 'Es sind 471 EUR [4].',
      karten: karten.map((karte) => ({ ...karte, quelle: karte.nr === 4 })),
      beleglage: 'BELEGT',
      unbelegt: [{ anfang: 8, ende: 11 }],
    });
    await zeichne();
    expect(text('.karten[aria-label="Quellen"] h3')).toEqual(['Brief 4']);
    expect(text('mark')).toEqual(['471 (nicht belegt)']);
    expect(text('.hinweis')[0]).toContain('markierten Angaben');
    const verweis = seite().querySelector('a[aria-label="Quelle 4: Brief 4"]');
    expect(verweis?.getAttribute('href')).toBe('/dokumente/4?frage=Hallo&seite=1');
    expect(text('summary')).toEqual(['Ähnliche Dokumente (3)']);
  });

  it('stellt Dokumente zurück, wenn die Antwort in keinem steht', async () => {
    await oeffne('/assistent?gespraech=g1');
    const dokument = { id: 'd1', nummer: 7, titel: 'Brief', gemeinsam: true, erstelltAm: am };
    const antwort = {
      ...offen,
      zustand: 'FERTIG',
      text: 'Dazu habe ich in deinen Dokumenten nichts gefunden.',
      karten: [
        {
          nr: 1,
          dokument: {
            ...dokument,
            original: { zustand: 'UNBEKANNT', fragen: false, ort: [], ortEntfernt: false },
            besitzer: [],
          },
          seite: 1,
          quelle: false,
        },
      ],
      beleglage: 'NICHTS_GEFUNDEN',
    };
    await beantworte('GET', '/api/gespraeche/g1', { ...gespraech, nachrichten: [frage, antwort] });
    expect(text('section.karten')).toEqual([]);
    expect(seite().querySelector('details')!.open).toBe(false);
    expect(text('summary')).toEqual(['Ähnliche Dokumente (1)']);
  });

  it('bietet die Suche bei allen an, wenn sich bei den eigenen nichts fand', async () => {
    await oeffne('/assistent?gespraech=g1');
    const antwort = {
      ...offen,
      zustand: 'FERTIG',
      text: 'Dazu habe ich nichts gefunden.',
      beleglage: 'NICHTS_GEFUNDEN',
      gesucht: { text: 'Hallo', umfang: 'EIGENE', personen: ['Erika'] },
    };
    await beantworte('GET', '/api/gespraeche/g1', { ...gespraech, nachrichten: [frage, antwort] });
    expect(text('li > .neben')).toContain('Gesucht in deinen und den gemeinsamen Dokumenten.');

    knopf('Bei allen suchen')!.click();
    const neu = { ...frage, id: 'f2', text: 'Suche bei allen' };
    const nachrichten = [frage, antwort, neu, { ...offen, id: 'a2' }];
    const anfrage = await beantworte('POST', '/api/gespraeche/g1/fragen', {
      ...gespraech,
      nachrichten,
    });
    expect(anfrage.body).toEqual({ text: 'Suche bei allen' });
    expect(knopf('Bei allen suchen')).toBeUndefined();

    Strom.alle.at(-1)!.schicke('ende', {
      ...antwort,
      id: 'a2',
      gesucht: { text: 'Hallo', umfang: 'ALLE', personen: [] },
    });
    await zeichne();
    expect(text('li > .neben').at(-1)).toBe('Gesucht in den Dokumenten aller Personen.');
    expect(knopf('Bei allen suchen')).toBeUndefined();
  });

  it('nennt, wessen Dokument die Antwort enthält', async () => {
    await oeffne('/assistent?gespraech=g1');
    const dokument = { id: 'd1', nummer: 7, titel: 'Brief', gemeinsam: false, erstelltAm: am };
    const antwort = {
      ...offen,
      zustand: 'FERTIG',
      text: 'Sie lautet 12 [1].',
      karten: [
        {
          nr: 1,
          dokument: {
            ...dokument,
            original: { zustand: 'UNBEKANNT', fragen: false, ort: [], ortEntfernt: false },
            besitzer: ['Anna'],
          },
          seite: 1,
          quelle: true,
        },
      ],
      beleglage: 'BELEGT',
      gesucht: { text: 'Annas Nummer vom Vorjahr', umfang: 'PERSONEN', personen: ['Anna'] },
    };
    await beantworte('GET', '/api/gespraeche/g1', { ...gespraech, nachrichten: [frage, antwort] });
    expect(text('section .neben')).toEqual(['Quelle 1, Dokument von Anna']);
    expect(text('li > .neben')[0]).toBe('Gesucht in den Dokumenten von Anna und den gemeinsamen.');
    const mehr = seite().querySelector('li > a.neben')!.getAttribute('href');
    expect(mehr).toBe('/dokumente?frage=Annas%20Nummer%20vom%20Vorjahr&wer=alle');
  });

  describe('bei einer vorbereiteten Änderung', () => {
    const aktion = {
      id: 'k1',
      vorschau: {
        titel: wortlaut('Titel ändern'),
        aenderungen: [
          {
            was: wortlaut('Titel'),
            vorher: wortlaut('Scan 004'),
            nachher: wortlaut('Mietvertrag'),
          },
        ],
        hinweis: wortlaut('Danach sieht es auch Max.'),
      },
      dokumente: 1,
      zustand: 'OFFEN',
      gueltigBis: am,
      pruefwert: 'p1',
    };
    const dokument = {
      id: 'd1',
      nummer: 7,
      titel: 'Scan 004',
      gemeinsam: true,
      erstelltAm: am,
      besitzer: [],
      original: { zustand: 'UNBEKANNT', fragen: false, ort: [], ortEntfernt: false },
    };
    const mitAktion = (zustand: string) => ({
      ...gespraech,
      nachrichten: [
        frage,
        {
          ...offen,
          zustand: 'FERTIG',
          text: '',
          eigenerText: wortlaut('Vorbereitet.'),
          karten: [{ nr: 1, dokument, seite: 1, quelle: false }],
          auftrag: true,
          aktion: { ...aktion, zustand },
        },
      ],
    });
    const adresse = '/api/aktionen/k1/';

    beforeEach(async () => {
      await oeffne('/assistent?gespraech=g1');
      await beantworte('GET', '/api/gespraeche/g1', mitAktion('OFFEN'));
    });

    it('ändert erst nach dem Tippen und nur einmal, danach geht es rückgängig', async () => {
      expect(text('app-aktionskarte dt')).toEqual(['Titel bisher', 'Titel neu']);
      expect(text('app-aktionskarte dd')).toEqual(['Scan 004', 'Mietvertrag']);
      expect(text('app-aktionskarte')[0]).toContain('Betrifft ein Dokument.');
      expect(text('app-aktionskarte .hinweis')).toEqual(['Danach sieht es auch Max.']);
      expect(text('li > a.neben')).toEqual([]);

      knopf('Ausführen')!.click();
      knopf('Ausführen')!.click();
      expect((await beantworte('POST', `${adresse}ausfuehrung`, null, 204)).body).toEqual({
        pruefwert: 'p1',
      });
      expect(text('.stand')).toEqual(['Ausgeführt.']);
      expect(text('app-aktionskarte .hinweis')).toEqual([]);
      expect(document.activeElement?.classList).toContain('stand');
      expect(knopf('Ausführen')).toBeUndefined();
      await beantworte('GET', '/api/gespraeche/g1', mitAktion('AUSGEFUEHRT'));

      knopf('Rückgängig machen')!.click();
      await beantworte('POST', `${adresse}ruecknahme`, null, 204);
      expect(text('.stand')).toEqual(['Rückgängig gemacht.']);
      expect(text('app-aktionskarte button')).toEqual([]);
    });

    it('lässt sich verwerfen', async () => {
      knopf('Verwerfen')!.click();
      await beantworte('POST', `${adresse}ablehnung`, null, 204);
      expect(text('.stand')[0]).toContain('Verworfen');
      expect(text('app-aktionskarte button')).toEqual([]);
    });

    it('zeigt, warum es nicht mehr geht, und den neuen Stand', async () => {
      knopf('Ausführen')!.click();
      await beantworte(
        'POST',
        `${adresse}ausfuehrung`,
        { text: wortlaut('Abgelaufen, leider.') },
        409,
      );
      expect(text('app-aktionskarte [role=alert]')).toEqual(['Abgelaufen, leider.']);
      await beantworte('GET', '/api/gespraeche/g1', mitAktion('ABGELAUFEN'));
      expect(text('.stand')[0]).toContain('Es hat sich nichts geändert.');
      expect(text('app-aktionskarte button')).toEqual([]);
    });
  });

  it('nimmt eine laufende Antwort nach dem Neuladen wieder auf und bricht sie ab', async () => {
    await oeffne('/assistent?gespraech=g1');
    await beantworte('GET', '/api/gespraeche/g1', gespraech);
    Strom.alle[0].schicke('text', { ab: 0, text: 'Anfang' });
    await zeichne();

    knopf('Abbrechen')!.click();
    await beantworte('POST', '/api/gespraeche/g1/antworten/a1/abbruch', null, 204);
    Strom.alle[0].schicke('ende', { ...offen, zustand: 'ABGEBROCHEN', text: 'Anfang' });
    await zeichne();
    expect(text('li > p:not(.wer, .hinweis, .neben)')[1]).toBe('Anfang');
    expect(text('.hinweis')[0]).toContain('Abgebrochen');
  });

  it('verbindet sich neu, wenn der Server zwischendurch aus ist', async () => {
    await oeffne('/assistent?gespraech=g1');
    await beantworte('GET', '/api/gespraeche/g1', gespraech);
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'] });
    Strom.alle[0].close();
    Strom.alle[0].onerror!();
    vi.advanceTimersByTime(3_000);
    vi.useRealTimers();
    expect(Strom.alle.length).toBe(2);

    // Scheitert auch das Neuladen, bleibt das Gespräch stehen.
    await beantworte('GET', '/api/gespraeche/g1', {}, 502);
    expect(text('li > p:not(.wer, .hinweis, .neben)')).toEqual(['Hallo', '…']);
    Strom.alle[1].schicke('ende', {
      ...offen,
      zustand: 'GESCHEITERT',
      hinweis: wortlaut('Es ist noch kein LLM eingestellt.'),
    });
    await zeichne();
    expect(text('.hinweis')).toEqual(['Es ist noch kein LLM eingestellt.']);
  });

  it('behält eine abgelehnte Nachricht im Eingabefeld', async () => {
    await oeffne('/assistent');
    schreibe('Noch da?');
    await beantworte('POST', '/api/gespraeche', { text: wortlaut('Gerade nicht.') }, 409);
    expect(text('[role=alert]')).toEqual(['Gerade nicht.']);
    expect(seite().querySelector('textarea')!.value).toBe('Noch da?');
  });

  it('löscht ein Gespräch erst nach einer Rückfrage', async () => {
    await oeffne('/assistent?gespraech=g1');
    await beantworte('GET', '/api/gespraeche/g1', { ...gespraech, nachrichten: [frage] });
    knopf('Löschen')!.click();
    await zeichne();
    http.expectNone({ method: 'DELETE' });
    knopf('Endgültig löschen')!.click();
    await beantworte('DELETE', '/api/gespraeche/g1', null, 204);
    await vi.waitFor(() => expect(TestBed.inject(Router).url).toBe('/assistent'));
    await zeichne();
    expect(text('ol')).toEqual([]);
  });

  it('verrät nicht, ob es ein fremdes Gespräch gibt', async () => {
    await oeffne('/assistent?gespraech=fremd');
    await beantworte('GET', '/api/gespraeche/fremd', {}, 404);
    expect(text('.chat')[0]).toContain('gibt es nicht, oder du hast keinen Zugriff');
    expect(seite().querySelector('form')).toBeNull();
  });

  it('führt zu der Stelle der App, die eine Antwort nennt', async () => {
    const sprung = {
      text: wortlaut('Mein Konto öffnen'),
      adresse: '/einstellungen',
      abschnitt: 'konto',
    };
    const antwort = {
      ...offen,
      zustand: 'FERTIG',
      text: '',
      eigenerText: wortlaut('Dort.'),
      auftrag: true,
      sprung,
    };
    await oeffne('/assistent?gespraech=g1');
    await beantworte('GET', '/api/gespraeche/g1', { ...gespraech, nachrichten: [frage, antwort] });
    const [weg] = [...seite().querySelectorAll('li a')].filter(
      (link) => link.textContent?.trim() === 'Mein Konto öffnen',
    );
    expect(weg.getAttribute('href')).toBe('/einstellungen#konto');
  });

  it('schreibt den Auftrag für eine Antwort nicht in die Adresse', async () => {
    const antwort = {
      ...offen,
      zustand: 'FERTIG',
      text: '',
      eigenerText: wortlaut('Gern.'),
      auftrag: true,
      sprung: {
        text: wortlaut('Antwort schreiben'),
        adresse: '/versand/antwort',
        antwort: { email: 'e1', auftrag: 'dass ich krank bin' },
      },
    };
    await oeffne('/assistent?gespraech=g1');
    await beantworte('GET', '/api/gespraeche/g1', { ...gespraech, nachrichten: [frage, antwort] });
    const weg = [...seite().querySelectorAll<HTMLAnchorElement>('li a')].find(
      (link) => link.textContent?.trim() === 'Antwort schreiben',
    )!;
    expect(weg.getAttribute('href')).toBe(`/versand/antwort?email=e1&nachricht=${offen.id}`);
    const gehe = vi.spyOn(TestBed.inject(Router), 'navigateByUrl').mockResolvedValue(true);
    weg.click();
    expect(gehe.mock.calls[0][1]?.state).toEqual({ auftrag: 'dass ich krank bin' });
  });

  it('stellt den Wert aus den Fakten voran, ältere gibt es auf Wunsch', async () => {
    const angabe = {
      id: 'k1',
      dokument: 7,
      art: 'STEUERNUMMER',
      wert: '198/215/08154',
      pruefung: 'TEXT',
      vomBild: false,
      fremd: false,
      personen: ['Erika'],
      gemeinsam: false,
      seite: 1,
      anfang: 0,
      ende: 13,
    };
    await oeffne('/assistent?gespraech=g1');
    await beantworte('GET', '/api/gespraeche/g1', {
      ...gespraech,
      nachrichten: [
        frage,
        {
          ...offen,
          zustand: 'FERTIG',
          auftrag: true,
          eigenerText: { schluessel: 'chat.fakt.gefunden', werte: { werte: 1, weitere: 1 } },
          gesucht: { text: 'Wie lautet meine Steuernummer?', umfang: 'EIGENE', personen: [] },
          karten: [
            {
              nr: 1,
              seite: 1,
              quelle: true,
              dokument: {
                id: 'd1',
                nummer: 7,
                titel: 'Bescheid',
                gemeinsam: false,
                erstelltAm: am,
                besitzer: ['Erika'],
                original: { zustand: 'UNBEKANNT', fragen: false, ort: [], ortEntfernt: false },
              },
            },
          ],
          fakten: [
            { angabe, weiterer: false, andererPerson: true },
            {
              angabe: { ...angabe, id: 'k2', wert: '198/215/00001' },
              weiterer: true,
              andererPerson: false,
            },
          ],
        },
      ],
    });
    expect(text('.gross .wert')).toEqual(['198/215/08154']);
    expect(text('details .wert')).toEqual(['198/215/00001']);
    expect(text('.gross .hinweis')[0]).toContain('gehört inzwischen nicht mehr zu deiner Frage');
    expect(text('summary')).toEqual(['Weitere Angaben (1)']);
    expect(text('app-dokumentkarte h3')).toEqual(['Bescheid']);
    expect(seite().textContent).toContain('Das ist die neueste Angabe.');
    expect(seite().querySelector('a.neben')?.getAttribute('href')).toBe(
      '/dokumente?frage=Wie%20lautet%20meine%20Steuernummer%3F',
    );
  });

  it('sagt bei einer Antwort des LLM dazu, wem die Nummer darin gehört', async () => {
    const nummer = {
      id: 'k1',
      dokument: 7,
      art: 'IBAN',
      wert: 'DE89 3704 0044 0532 0130 00',
      pruefung: 'PRUEFZIFFER',
      vomBild: false,
      fremd: true,
      personen: [] as string[],
      gemeinsam: false,
      zugeordnet: true,
      seite: 1,
      anfang: 0,
      ende: 27,
    };
    await oeffne('/assistent?gespraech=g1');
    await beantworte('GET', '/api/gespraeche/g1', {
      ...gespraech,
      nachrichten: [
        frage,
        {
          ...offen,
          zustand: 'FERTIG',
          text: 'Deine IBAN ist DE89 3704 0044 0532 0130 00.',
          umgehaengte: [nummer, { ...nummer, id: 'k2', fremd: false, personen: ['Max', 'Erika'] }],
        },
      ],
    });
    expect(text('.hinweis')).toEqual([
      expect.stringContaining('gehört niemandem von euch'),
      expect.stringContaining('gehört Max und Erika'),
    ]);
  });

  it('sagt, dass das Ersatzmodell antwortet, solange es das tut', async () => {
    await oeffne('/assistent?gespraech=g1');
    await beantworte('GET', '/api/gespraeche/g1', gespraech);
    const aktiv = 'Ersatzmodell aktiv: Es ist kein LLM eingestellt.';
    const zustand = { bereit: true, hinweise: [] };
    await beantworte('GET', '/api/zustand', { ...zustand, ersatzmodell: wortlaut(aktiv) });
    expect(text('.ersatz')).toEqual([aktiv]);
    expect(text('li .neben')).not.toContain('Diese Antwort kommt vom Ersatzmodell.');

    const antwort = { ...offen, zustand: 'FERTIG', text: 'Am 3. März.', ersatzmodell: true };
    Strom.alle[0].schicke('ende', antwort);
    await zeichne();
    expect(text('li .neben')).toContain('Diese Antwort kommt vom Ersatzmodell.');

    // Nach jeder Antwort sieht die Seite nach, ob das LLM zurück ist.
    await beantworte('GET', '/api/zustand', zustand);
    expect(text('.ersatz')).toEqual([]);
    expect(text('li .neben')).toContain('Diese Antwort kommt vom Ersatzmodell.');
  });

  it('wartet auf den LLM-PC und bietet so lange eine kurze Antwort an', async () => {
    await oeffne('/assistent?gespraech=g1');
    await beantworte('GET', '/api/gespraeche/g1', gespraech);
    const [strom] = Strom.alle;
    strom.schicke('wecken', { beginn: am, bis: '2026-01-02T10:03:00Z', kurzMoeglich: true });
    await zeichne();
    expect(text('.wecken-titel')).toEqual(['LLM-PC fährt hoch']);
    expect(text('form > [role=status]')).toEqual(['LLM-PC fährt hoch']);
    knopf('Jetzt kurz antworten')!.click();
    await beantworte('POST', '/api/gespraeche/g1/antworten/a1/kurz', null, 204);

    strom.schicke('wecken', { kurzMoeglich: false });
    await zeichne();
    expect(text('.wecken-titel')).toEqual([]);
    expect(text('li > p:not(.wer, .hinweis, .neben)')).toEqual(['Hallo', '…']);
  });

  it('bietet ohne Ersatzmodell keine kurze Antwort an', async () => {
    await oeffne('/assistent?gespraech=g1');
    await beantworte('GET', '/api/gespraeche/g1', gespraech);
    Strom.alle[0].schicke('wecken', { beginn: am, bis: am, kurzMoeglich: false });
    await zeichne();
    expect(text('.wecken-titel')).toHaveLength(1);
    expect(knopf('Jetzt kurz antworten')).toBeUndefined();
  });

  it('sagt vor der Frage, dass sie den schlafenden PC weckt', async () => {
    await oeffne('/assistent');
    await beantworte('GET', '/api/zustand', {
      bereit: true,
      hinweise: [],
      ersatzbetrieb: { llmPc: { faehrtHoch: false } },
    });
    expect(text('.ersatz')[0]).toContain('Deine nächste Frage weckt ihn');
  });
});
