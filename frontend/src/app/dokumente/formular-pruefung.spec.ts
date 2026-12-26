import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { FormularPruefung } from './formular-pruefung';

const ADRESSE = '/api/dokumente/7/formular';
const fakt = {
  id: 'f',
  dokument: 4,
  art: 'ANSCHRIFT',
  bezeichnung: 'Anschrift',
  wert: 'Musterstraße 5, 12345 Musterstadt',
  personen: [],
  vomBild: true,
  seite: 2,
  anfang: 10,
  ende: 40,
  pruefung: 'OFFEN',
};
const feld = (nr: number, beschriftung: string, mehr: object = {}) => ({
  nr,
  seite: 1,
  art: 'TEXT',
  beschriftung,
  geaendert: false,
  andere: [],
  optionen: [],
  mehrzeilig: false,
  lage: [1000, 2000, 3000, 2200],
  ...mehr,
});
const wert = (text: string, quelle: string, mehr: object = {}) => ({
  wert: { wert: text, quelle, pruefen: false, ...mehr },
});
const bereit = {
  lage: 'BEREIT',
  llmFehlt: false,
  fuerMich: true,
  betroffene: ['Jonas Beispiel'],
  frist: '2027-02-15',
  unvollstaendig: false,
  felder: [
    feld(1, 'Name', wert('Beispiel', 'KONTO')),
    feld(2, 'Straße', wert('Musterstraße 5', 'DOKUMENT', { fakt, pruefen: true })),
    feld(3, 'Wohnort', wert('Musterstadt', 'DOKUMENT', { fakt, pruefen: true })),
    feld(4, 'IBAN', {
      ...wert('DE11', 'SELBST'),
      geaendert: true,
      vorschlag: { wert: 'DE22', quelle: 'ANGABE', pruefen: false },
      andere: [{ wert: 'DE33', quelle: 'ANGABE', seit: '2024-03-01' }],
    }),
    feld(5, 'Steuer-ID', { grund: 'FEHLT' }),
    feld(6, '', { art: 'ANKREUZEN', grund: 'ENTSCHEIDUNG' }),
    feld(7, 'Familienstand', {
      seite: 2,
      art: 'AUSWAHL',
      grund: 'ENTSCHEIDUNG',
      optionen: ['ledig', 'verheiratet'],
    }),
    feld(8, 'Aktenzeichen', { seite: 2, ...wert('BZ 4711', 'ORIGINAL') }),
    feld(9, '', { seite: 2, art: 'UNTERSCHRIFT', grund: 'UNTERSCHRIFT' }),
  ],
  stand: 'a1',
  fassungen: [],
};

describe('Formular prüfen', () => {
  let http: HttpTestingController;
  let geruest: RouterTestingHarness;
  const element = () => geruest.routeNativeElement!;
  const text = (auswahl: string) =>
    [...element().querySelectorAll(auswahl)].map((e) => e.textContent?.replace(/\s+/g, ' ').trim());
  const eines = (nr: number) =>
    element().querySelector(`#feld-${nr}`)!.closest<HTMLElement>('app-formular-feld')!;
  const knopf = (wo: ParentNode, name: string) =>
    [...wo.querySelectorAll<HTMLButtonElement>('button')].find((e) =>
      e.textContent?.includes(name),
    )!;
  const bilder = () =>
    [...element().querySelectorAll('app-formular-seitenbild img')].map((e) =>
      e.getAttribute('src'),
    );

  const beruhige = async () => {
    await new Promise((weiter) => setTimeout(weiter));
    geruest.detectChanges();
  };

  async function beantworte(url: string, antwort: object) {
    const anfrage = await vi.waitFor(() => {
      geruest.detectChanges();
      return http.expectOne({ method: 'GET', url });
    });
    anfrage.flush(structuredClone(antwort)); // wie vom Server jedes Mal neu
    await beruhige();
  }

  async function oeffne(formular: object, { alsBild = true, angaben = '' } = {}) {
    await geruest.navigateByUrl(`/dokumente/7/formular${angaben}`, FormularPruefung);
    await beantworte('/api/dokumente/7', { dokument: { nummer: 7, titel: 'Antrag' } });
    await beantworte('/api/dokumente/7/inhalt', { seiten: 2, alsBild });
    await beantworte(`${ADRESSE}${angaben}`, formular);
  }

  async function speichert(inhalt: object, nr?: number) {
    const anfrage = await vi.waitFor(() =>
      http.expectOne({ method: 'PUT', url: nr ? `${ADRESSE}/felder/${nr}` : ADRESSE }),
    );
    expect(anfrage.request.body).toEqual(inhalt);
    anfrage.flush(null);
    await beruhige();
  }

  beforeEach(async () => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([{ path: 'dokumente/:nummer/formular', component: FormularPruefung }]),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    geruest = await RouterTestingHarness.create();
  });

  afterEach(() => http.verify());

  it('sagt zu jedem Wert, woher er kommt, und was offen ist', async () => {
    await oeffne(bereit);
    expect(text('h1')).toEqual(['Antrag']);
    expect(text('.zeile')[0]).toContain('Antwort bis 15. Februar 2027');
    expect(text('.felder section')[0]).toContain('5 von 9 Feldern ausgefüllt');
    expect(text('.felder section')[0]).toContain('2 Felder bitte prüfen');
    expect(eines(1).textContent).toContain('Name deines Kontos');
    expect(eines(2).querySelector('a')?.getAttribute('href')).toBe(
      '/dokumente/4?seite=2&stelle=10-40',
    );
    expect(eines(4).textContent).toContain('Von dir geändert');
    expect(eines(4).textContent).toContain('Vorschlag der Wühlmaus: DE22');
    expect(eines(5).textContent).toContain('kennt die Wühlmaus nicht von dir');
    expect(eines(8).textContent).toContain('Stand schon im Formular');
    expect(eines(9).querySelector('button')?.textContent).toContain('Auf der Seite zeigen');
    expect(element().querySelectorAll('app-faktkarte')).toHaveLength(1);
    expect(text('h3')).toContain('Seite 2 von 2');
  });

  it('ändert Felder, auch mit einem früheren Wert, und lädt das Bild neu', async () => {
    await oeffne(bereit);
    expect(bilder()).toEqual([`${ADRESSE}/seiten/1/bild?ngsw-bypass&stand=a1`]);
    knopf(eines(4), 'Ändern').click();
    geruest.detectChanges();
    expect(eines(4).querySelector('input')?.value).toBe('DE11');
    knopf(eines(4), 'DE33').click();
    knopf(eines(1), 'Ändern').click();
    await speichert({ wert: 'DE33' }, 4);
    await beantworte(ADRESSE, { ...bereit, stand: 'b2' });
    expect(eines(4).querySelector('.meldung')?.textContent).toBe('IBAN ist geändert.');
    expect(document.activeElement).toBe(eines(4).querySelector('.meldung'));
    expect(bilder()).toEqual([`${ADRESSE}/seiten/1/bild?ngsw-bypass&stand=b2`]);
    expect(eines(4).querySelector('form')).toBeNull();
    // Was daneben schon offen ist, bleibt offen.
    expect(eines(1).querySelector('form')).not.toBeNull();
    knopf(eines(1), 'Abbrechen').click();

    knopf(eines(2), 'Stimmt so').click();
    await speichert({ wert: 'Musterstraße 5' }, 2);
    await beantworte(ADRESSE, bereit);
    expect(eines(2).textContent).toContain('Straße ist geprüft.');

    knopf(eines(4), 'Vorschlag wieder einsetzen').click();
    await speichert({ wert: undefined }, 4);
    await beantworte(ADRESSE, bereit);

    knopf(eines(1), 'Ändern').click();
    geruest.detectChanges();
    eines(1).querySelector('input')!.value = 'Muster';
    knopf(eines(1), 'Übernehmen').click();
    await speichert({ wert: 'Muster' }, 1);
    await beantworte(ADRESSE, bereit);

    eines(6).querySelector<HTMLInputElement>('input[type=checkbox]')!.click();
    await speichert({ wert: 'x' }, 6);
    await beantworte(ADRESSE, bereit);

    const auswahl = eines(7).querySelector('select')!;
    auswahl.value = 'verheiratet';
    auswahl.dispatchEvent(new Event('change'));
    await speichert({ wert: 'verheiratet' }, 7);
    await beantworte(ADRESSE, bereit);
  });

  it('zeigt nach einem Fehler wieder, was gilt', async () => {
    await oeffne(bereit);
    const kasten = eines(6).querySelector<HTMLInputElement>('input[type=checkbox]')!;
    kasten.click();
    const anfrage = await vi.waitFor(() => http.expectOne(`${ADRESSE}/felder/6`));
    anfrage.flush(
      { text: { schluessel: 'formular.fehler.erledigt', werte: {} } },
      { status: 409, statusText: 'Conflict' },
    );
    await beruhige();
    expect(eines(6).querySelector('[role=alert]')?.textContent).toContain('schon erledigt');
    expect(kasten.checked).toBe(false);
  });

  it('zeigt Original und Entwurf und das Feld darauf', async () => {
    await oeffne(bereit);
    knopf(element(), 'Original').click();
    geruest.detectChanges();
    expect(bilder()).toEqual(['/api/dokumente/7/seiten/1/bild?ngsw-bypass']);
    knopf(element(), 'Nebeneinander').click();
    geruest.detectChanges();
    expect(bilder()).toHaveLength(2);
    expect(element().querySelector('.marke')).toBeNull();
    knopf(eines(7), 'Auf der Seite zeigen').click();
    geruest.detectChanges();
    expect(bilder()[0]).toContain('/seiten/2/bild');
    const marke = element().querySelector<HTMLElement>('.marke')!;
    expect([marke.style.left, marke.style.top, marke.style.width]).toEqual(['10%', '20%', '20%']);
  });

  it('legt die fertige Fassung ab und öffnet das Formular wieder', async () => {
    await oeffne(bereit);
    expect(text('.fertig')[0]).toContain('4 Felder sind noch leer.');
    expect(text('.fertig')[0]).toContain('Wer dieses Dokument sehen darf, sieht dann auch sie.');
    knopf(element(), 'Ablegen und als erledigt markieren').click();
    await speichert({ erledigt: true, fassung: true, trotzdem: false });
    const erledigt = { ...bereit, erledigt: { person: 'Jonas Beispiel', am: '2026-12-26' } };
    await beantworte(ADRESSE, erledigt);
    expect(element().querySelector('app-formular-feld')).toBeNull();
    expect(bilder()).toEqual(['/api/dokumente/7/seiten/1/bild?ngsw-bypass']);
    knopf(element(), 'Wieder öffnen').click();
    await speichert({ erledigt: false, fassung: false, trotzdem: false });
    await beantworte(ADRESSE, bereit);
    expect(element().querySelectorAll('app-formular-feld')).toHaveLength(9);
  });

  it('druckt alle Seiten, sobald sie da sind', async () => {
    const drucken = vi.spyOn(window, 'print').mockImplementation(() => undefined);
    await oeffne(bereit);
    knopf(element(), 'Drucken').click();
    geruest.detectChanges();
    const seiten = [...element().querySelectorAll<HTMLImageElement>('.druck img')];
    expect(seiten.map((e) => e.getAttribute('src'))).toEqual([
      `${ADRESSE}/seiten/1/bild?ngsw-bypass&druck=true`,
      `${ADRESSE}/seiten/2/bild?ngsw-bypass&druck=true`,
    ]);
    seiten[0].dispatchEvent(new Event('load'));
    expect(drucken).not.toHaveBeenCalled();
    seiten[1].dispatchEvent(new Event('load'));
    expect(drucken).toHaveBeenCalledOnce();
    window.dispatchEvent(new Event('afterprint'));
    geruest.detectChanges();
    expect(element().querySelector('.druck')).toBeNull();
    drucken.mockRestore();
  });

  it('nimmt bei Formularen anderer die eigenen Angaben nur auf Wunsch', async () => {
    await oeffne({ ...bereit, fuerMich: false, felder: [] });
    expect(element().querySelector('a[download]')).toBeNull();
    knopf(element(), 'Mit meinen Angaben ausfüllen').click();
    await beantworte(`${ADRESSE}?trotzdem=true`, { ...bereit, fuerMich: false });
    expect(element().querySelector('a[download]')?.getAttribute('href')).toBe(
      `${ADRESSE}/datei?ngsw-bypass&trotzdem=true`,
    );
    expect(bilder()[0]).toContain('&trotzdem=true&stand=');
  });
});
