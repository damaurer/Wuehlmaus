import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { type ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, RouterOutlet, provideRouter } from '@angular/router';
import { routes } from '../app.routes';
import { Zwischenablage } from '../bausteine/zwischenablage';

const KARTE = '/api/versand/k1';
const karte = {
  id: 'k1',
  postfach: 'p1',
  absender: 'erika@example.org',
  empfaenger: 'max@example.com',
  betreff: 'Mietvertrag',
  text: 'Hallo Max,\nanbei.',
  anhaenge: [{ dokument: 7, name: 'Mietvertrag.pdf', groesse: 12_300 }],
  warnungen: [
    { schluessel: 'versand.warnung.unbekannt', werte: { adresse: 'max@example.com' } },
    {
      schluessel: 'versand.warnung.angabe',
      werte: { was: 'IBAN', wert: 'DE02 1203 0000 0000 2020 51' },
    },
  ],
  erlaubt: true,
  pruefwert: 'abc',
  zustand: 'OFFEN',
  am: '2026-01-02T10:00:00Z',
  kopie: false,
  wirdGesucht: false,
};
const postfach = (id: string, senden = true) => ({ id, adresse: `${id}@example.org`, senden });

@Component({ imports: [RouterOutlet], template: '<router-outlet />' })
class Rahmen {}

describe('E-Mails verschicken', () => {
  let http: HttpTestingController;
  let rahmen: ComponentFixture<Rahmen>;
  const seite = () => rahmen.nativeElement as HTMLElement;
  const inhalt = () => seite().textContent!.replace(/\s+/g, ' ');
  const knoepfe = () =>
    [...seite().querySelectorAll('main button, app-seite button')].map((k) =>
      k.textContent!.trim(),
    );
  const feld = (name: string) =>
    seite().querySelector<HTMLInputElement | HTMLSelectElement>(`[name=${name}]`)!;

  async function beantworte(url: string, antwort: object) {
    const anfrage = await vi.waitFor(() => {
      rahmen.detectChanges();
      return http.expectOne({ method: 'GET', url });
    });
    anfrage.flush(antwort);
    await beruhige();
  }

  async function beruhige() {
    await new Promise((weiter) => setTimeout(weiter));
    rahmen.detectChanges();
  }

  async function klicke(name: string) {
    [...seite().querySelectorAll('button')]
      .find((k) => (k.getAttribute('aria-label') ?? k.textContent!.trim()) === name)!
      .click();
    await beruhige();
  }

  async function oeffne(anders: object = {}) {
    await TestBed.inject(Router).navigateByUrl('/versand/k1');
    await beantworte(KARTE, { ...karte, ...anders });
  }

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter(routes)],
    });
    http = TestBed.inject(HttpTestingController);
    rahmen = TestBed.createComponent(Rahmen);
  });

  afterEach(() => {
    rahmen.destroy();
    http.verify();
  });

  it('beginnt beim Dokument und schickt damit noch nichts hinaus', async () => {
    await TestBed.inject(Router).navigateByUrl('/versand/neu?dokument=7');
    await beantworte('/api/dokumente/7', { dokument: { nummer: 7, titel: 'Mietvertrag' } });
    await beantworte('/api/postfaecher', {
      moeglich: true,
      postfaecher: [postfach('aus', false), postfach('p1')],
    });
    expect(feld('postfach').value).toBe('p1');
    expect(feld('postfach').querySelectorAll('option')).toHaveLength(1);
    expect(feld('betreff').value).toBe('Mietvertrag');
    feld('empfaenger').value = 'max@example.com';
    feld('text').value = 'Hallo Max';
    await klicke('Weiter zur Vorschau');
    const anfrage = http.expectOne({ method: 'POST', url: '/api/versand' });
    expect(anfrage.request.body).toEqual({
      postfach: 'p1',
      empfaenger: 'max@example.com',
      betreff: 'Mietvertrag',
      text: 'Hallo Max',
      dokumente: [7],
    });
    anfrage.flush({ id: 'k1' });
    await beantworte(KARTE, karte);
    expect(knoepfe()).toContain('Jetzt senden');
  });

  it('lässt bei mehreren Postfächern niemanden das falsche übersehen', async () => {
    await TestBed.inject(Router).navigateByUrl('/versand/neu');
    await beantworte('/api/postfaecher', {
      moeglich: true,
      postfaecher: [postfach('p1'), postfach('p2')],
    });
    expect(feld('postfach').value).toBe('');
    expect(feld('postfach').required).toBe(true);
  });

  describe('mit einem Formular', () => {
    const FORMULAR = '/api/dokumente/7/formular';
    const herkunft = [{ schluessel: 'formular.empfaenger.formular', werte: { seite: 1 } }];
    const vorschlag = {
      empfaenger: [
        { adresse: 'amt@stadt.example', herkunft },
        {
          adresse: 'amt@fremd.example',
          herkunft,
          warnung: {
            schluessel: 'versand.warnung.fremd',
            werte: {
              adresse: 'amt@fremd.example',
              absender: 'Stadt',
              quelle: 'Bescheid',
              bekannt: 'amt@stadt.example',
            },
          },
        },
      ],
      betreff: 'Ausgefülltes Formular: Antrag',
      text: 'Guten Tag',
    };

    async function beginne(
      adresse: string,
      empfaenger = vorschlag.empfaenger,
      fassungen?: object[],
    ) {
      await TestBed.inject(Router).navigateByUrl(adresse);
      await beantworte('/api/dokumente/7', { dokument: { nummer: 7, titel: 'Antrag' } });
      await beantworte(`${FORMULAR}/versand`, { ...vorschlag, empfaenger });
      if (fassungen) {
        await beantworte(FORMULAR, { fassungen });
      }
    }

    const postfaecher = () =>
      beantworte('/api/postfaecher', { moeglich: true, postfaecher: [postfach('p1')] });

    it('schlägt Empfänger vor und warnt vor fremden', async () => {
      await beginne('/versand/formular?dokument=7&trotzdem=true');
      await postfaecher();
      expect(feld('empfaenger').value).toBe('amt@stadt.example');
      expect(inhalt()).toContain('Steht im Formular auf Seite 1.');
      expect(inhalt()).toContain('amt@fremd.example passt nicht zu Stadt');
      feld('empfaenger').value = 'getippt';
      await klicke('amt@fremd.example übernehmen');
      expect(feld('empfaenger').value).toBe('amt@fremd.example');
      expect(document.activeElement).toBe(feld('empfaenger'));
      await klicke('Weiter zur Vorschau');
      const anfrage = http.expectOne({
        method: 'POST',
        url: `${FORMULAR}/versand?trotzdem=true`,
      });
      expect(anfrage.request.body).toEqual({
        postfach: 'p1',
        empfaenger: 'amt@fremd.example',
        betreff: vorschlag.betreff,
        text: 'Guten Tag',
        dokumente: [],
      });
      anfrage.flush({ id: 'k1' });
      await beantworte(KARTE, karte);
    });

    it('setzt eine fremde Adresse nicht von selbst ein', async () => {
      await beginne('/versand/formular?dokument=7', vorschlag.empfaenger.slice(1));
      await postfaecher();
      expect(feld('empfaenger').value).toBe('');
    });

    it('verschickt auch eine Fassung, die schon abgelegt ist', async () => {
      await beginne('/versand/formular?dokument=7&fassung=f1', [], [{ id: 'f1', name: 'A.pdf' }]);
      await postfaecher();
      expect(inhalt()).toContain('hat die Wühlmaus nicht gefunden');
      expect(inhalt()).toContain('A.pdf');
      feld('empfaenger').value = 'amt@stadt.example';
      await klicke('Weiter zur Vorschau');
      const anfrage = http.expectOne({ method: 'POST', url: '/api/versand' });
      expect(anfrage.request.body).toMatchObject({ dokumente: [], fassungen: ['f1'] });
      anfrage.flush({ id: 'k1' });
      await beantworte(KARTE, karte);
    });

    it('sagt, wenn es die Fassung nicht mehr gibt', async () => {
      await beginne('/versand/formular?dokument=7&fassung=f1', [], []);
      expect(seite().querySelector('form')).toBeNull();
      expect(seite().querySelector('[role=alert]')?.textContent?.trim()).not.toBe('');
    });

    it('zeigt und behält die ausgefüllte Fassung auf der Karte', async () => {
      await oeffne({
        anhaenge: [
          { dokument: 7, fassung: 'f1', name: 'A.pdf', groesse: 12_300, unterschrieben: true },
        ],
      });
      expect(inhalt()).toContain('Mit deiner Unterschrift');
      expect(seite().querySelector('dl a[download]')?.getAttribute('href')).toBe(
        `${FORMULAR}/fassungen/f1?ngsw-bypass`,
      );
      await klicke('Ändern');
      await postfaecher();
      await klicke('Änderung ansehen');
      const anfrage = http.expectOne({ method: 'PUT', url: KARTE });
      expect(anfrage.request.body).toMatchObject({ dokumente: [], fassungen: ['f1'] });
      anfrage.flush(null);
      await beantworte(KARTE, karte);
    });
  });

  describe('Schreiben', () => {
    const SCHREIBEN = '/api/dokumente/7/schreiben/KUENDIGUNG';
    const abgelegt = { id: 'f1', name: 'Strom Kündigung.pdf' };

    async function beginne(angaben = '') {
      await TestBed.inject(Router).navigateByUrl(
        `/versand/schreiben?dokument=7&art=kuendigung${angaben}`,
      );
      await beantworte(SCHREIBEN, {
        art: 'KUENDIGUNG',
        abgelegte: [abgelegt],
        form: { text: { schluessel: 'schreiben.form.schriftform', werte: {} } },
      });
      await beantworte(`${SCHREIBEN}/versand`, {
        betreff: 'Kündigung Strom',
        text: 'Guten Tag',
        empfaenger: [{ adresse: 'service@strom.example', herkunft: [] }],
      });
      await beantworte('/api/postfaecher', { moeglich: true, postfaecher: [postfach('p1')] });
    }

    it('bereitet die E-Mail nur vor und zeigt dann die Vorschau', async () => {
      await beginne();
      expect(inhalt()).toContain('Brief mit echter Unterschrift');
      expect(feld('empfaenger').value).toBe('service@strom.example');
      await klicke('Weiter zur Vorschau');
      const anfrage = http.expectOne({ method: 'POST', url: `${SCHREIBEN}/versand` });
      expect(anfrage.request.body).toMatchObject({
        empfaenger: 'service@strom.example',
        betreff: 'Kündigung Strom',
        dokumente: [],
      });
      anfrage.flush({ id: 'k1' });
      await beantworte(KARTE, {
        ...karte,
        anhaenge: [
          { ...abgelegt, dokument: 7, fassung: 'f1', groesse: 1, schreiben: 'KUENDIGUNG' },
        ],
      });
      expect(
        seite().querySelector('dl a[href="/dokumente/7/schreiben/kuendigung"]'),
      ).not.toBeNull();
    });

    it('verschickt auch eines, das schon abgelegt ist', async () => {
      await beginne('&fassung=f1');
      expect(inhalt()).toContain(abgelegt.name);
      await klicke('Weiter zur Vorschau');
      const anfrage = http.expectOne({ method: 'POST', url: '/api/versand' });
      expect(anfrage.request.body).toMatchObject({ dokumente: [], fassungen: ['f1'] });
      anfrage.flush({ id: 'k1' });
      await beantworte(KARTE, karte);
    });
  });

  const antwort = {
    email: 'e1',
    postfach: 'p1',
    postfachAdresse: 'erika@example.org',
    senden: true,
    empfaenger: 'amt@example.com',
    betreff: 'Re: Bescheid',
    absender: 'Amt',
    originalBetreff: 'Bescheid',
    text: 'Bitte antworten Sie.',
  };
  const ENTWURF = '/api/emails/e1/entwurf';
  const fertig = {
    zustand: 'FERTIG',
    text: 'Guten Tag,\n\nEs kommt bald. Ich zahle 500 Euro. Meine IBAN ist DE02.\n\nViele Grüße\nErika',
    ergaenzungen: [
      { satz: 'Ich zahle 500 Euro.', herkunft: 'E_MAIL' },
      { satz: 'Meine IBAN ist DE02.', herkunft: 'DOKUMENT', dokument: 7 },
    ],
  };

  function schreibe(text: string) {
    const textfeld = seite().querySelector<HTMLTextAreaElement>('[name=text], #antworttext')!;
    textfeld.value = text;
    textfeld.dispatchEvent(new Event('input'));
    rahmen.detectChanges();
  }

  it('entwirft gleich, was im Chat beauftragt ist, und zeigt, was dazukam', async () => {
    await TestBed.inject(Router).navigateByUrl('/versand/antwort?email=e1', {
      state: { auftrag: 'dass es bald kommt' },
    });
    await beantworte('/api/emails/e1/antwort', antwort);
    const auftrag = http.expectOne({ method: 'POST', url: ENTWURF });
    expect(auftrag.request.body).toEqual({ auftrag: 'dass es bald kommt' });
    auftrag.flush({ zustand: 'LAEUFT', text: '', ergaenzungen: [] });
    await beantworte(ENTWURF, fertig);
    expect(inhalt()).toContain('Das steht nicht in deinem Auftrag');
    expect(inhalt()).toContain('Ich zahle 500 Euro.Aus der E-Mail, auf die du antwortest');
    expect(inhalt()).toContain('Meine IBAN ist DE02.Aus Dokument 7');
    expect(feld('text').value).toBe(fertig.text);
    expect(feld('postfach').type).toBe('hidden');

    // Was die Person löscht, muss sie auch nicht mehr prüfen.
    schreibe(fertig.text.replace(' Meine IBAN ist DE02.', ''));
    expect(inhalt()).not.toContain('Aus Dokument 7');

    seite().querySelector<HTMLInputElement>('#anhangsuche')!.value = 'Vertrag';
    await klicke('Suchen');
    await beantworte('/api/suche?frage=Vertrag&alle=true', {
      treffer: [
        { dokument: { nummer: 7, titel: 'Mietvertrag', pfad: 'a.pdf' }, stellen: [] },
        { dokument: { nummer: 8, titel: 'Nur eine Notiz' }, stellen: [] },
      ],
    });
    expect(inhalt()).not.toContain('Nur eine Notiz');
    await klicke('Mietvertrag anhängen');
    expect(knoepfe()).not.toContain('Mietvertrag anhängen');

    await klicke('Weiter zur Vorschau');
    const anfrage = http.expectOne({ method: 'POST', url: '/api/versand' });
    expect(anfrage.request.body).toEqual({
      postfach: 'p1',
      antwortAuf: 'e1',
      empfaenger: 'amt@example.com',
      betreff: 'Re: Bescheid',
      text: fertig.text.replace(' Meine IBAN ist DE02.', ''),
      ergaenzt: ['Ich zahle 500 Euro.'],
      dokumente: [7],
    });
    anfrage.flush({ id: 'k1' });
    await beantworte(KARTE, karte);
  });

  it('beginnt neu, wenn der Chat daneben zu einer anderen Antwort führt', async () => {
    await TestBed.inject(Router).navigateByUrl('/versand/antwort?email=e1');
    await beantworte('/api/emails/e1/antwort', antwort);
    schreibe('Alter Text');
    await TestBed.inject(Router).navigateByUrl('/versand/antwort?email=e2', {
      state: { auftrag: 'dass es passt' },
    });
    await beantworte('/api/emails/e2/antwort', { ...antwort, email: 'e2' });
    expect(feld('text').value).toBe('');
    http.expectOne({ method: 'POST', url: '/api/emails/e2/entwurf' }).flush({
      zustand: 'GESCHEITERT',
      text: '',
      ergaenzungen: [],
      hinweis: { schluessel: 'antwort.entwurf.unbrauchbar', werte: {} },
    });
    await beruhige();
    expect(inhalt()).toContain('keinen brauchbaren Entwurf');
  });

  it('bietet ohne Sendeerlaubnis und LLM nur einen Text zum Kopieren', async () => {
    await TestBed.inject(Router).navigateByUrl('/versand/antwort?email=e1', {
      state: { auftrag: 'dass es passt' },
    });
    await beantworte('/api/emails/e1/antwort', {
      ...antwort,
      senden: false,
      entwurfHinweis: { schluessel: 'antwort.entwurf.llmNichtEingestellt', werte: {} },
    });
    expect(inhalt()).toContain('Einen Entwurf schreibt nur ein eingestelltes LLM');
    expect(knoepfe()).toEqual([]);
    schreibe('Es passt.');
    const kopiere = vi.spyOn(TestBed.inject(Zwischenablage), 'kopiere').mockResolvedValue(true);
    await klicke('Text kopieren');
    await beruhige();
    expect(kopiere).toHaveBeenCalledWith('Es passt.');
    expect(inhalt()).toContain('Kopiert');
  });

  it('zeigt alles, was hinausgeht, und bestätigt genau diese Fassung', async () => {
    await oeffne();
    for (const teil of [
      'erika@example.org',
      'max@example.com',
      'Mietvertrag.pdf (12 KB)',
      'Hallo Max, anbei.',
      'noch nie Kontakt',
      'IBAN DE02 1203 0000 0000 2020 51',
    ]) {
      expect(inhalt()).toContain(teil);
    }
    await klicke('Jetzt senden');
    const anfrage = http.expectOne({ method: 'POST', url: `${KARTE}/bestaetigung` });
    expect(anfrage.request.body).toEqual({ pruefwert: 'abc' });
    anfrage.flush(null);
    await beantworte(KARTE, { ...karte, zustand: 'WARTET' });
    expect(inhalt()).toContain('Geht gleich hinausBestätigt.');
    expect(knoepfe()).toEqual([]);
  });

  it('zeigt eine Karte neu, die sich inzwischen geändert hat', async () => {
    await oeffne();
    await klicke('Jetzt senden');
    http
      .expectOne(`${KARTE}/bestaetigung`)
      .flush(
        { text: { schluessel: 'versand.fehler.geaendert', werte: {} } },
        { status: 409, statusText: 'Fehler' },
      );
    await beantworte(KARTE, { ...karte, pruefwert: 'neu' });
    expect(seite().querySelector('[role=alert]')?.textContent).toContain('noch einmal an');
    await klicke('Jetzt senden');
    expect(http.expectOne(`${KARTE}/bestaetigung`).request.body).toEqual({ pruefwert: 'neu' });
  });

  it('bietet beim Ändern kein Senden an', async () => {
    await oeffne();
    await klicke('Ändern');
    await beantworte('/api/postfaecher', { moeglich: true, postfaecher: [postfach('p1')] });
    expect(knoepfe()).not.toContain('Jetzt senden');
    await klicke('Anhang Mietvertrag.pdf entfernen');
    await klicke('Änderung ansehen');
    const anfrage = http.expectOne({ method: 'PUT', url: KARTE });
    expect(anfrage.request.body).toMatchObject({ dokumente: [], text: 'Hallo Max,\nanbei.' });
    anfrage.flush(null);
    await beantworte(KARTE, { ...karte, anhaenge: [], pruefwert: 'neu' });
    expect(knoepfe()).toContain('Jetzt senden');
  });

  it('schickt nicht noch einmal, was vielleicht schon draußen ist', async () => {
    await oeffne({ zustand: 'UNKLAR', wirdGesucht: true });
    expect(knoepfe()).toEqual(['Im Postfach nachsehen', 'Als neue E-Mail vorbereiten']);
    await klicke('Im Postfach nachsehen');
    http.expectOne({ method: 'POST', url: `${KARTE}/suche` }).flush(null);
    await beantworte(KARTE, { ...karte, zustand: 'GESENDET', kopie: true });
    expect(inhalt()).toContain('Eine Kopie liegt in deinem Postfach');
    expect(seite().querySelector('[role=status]')?.textContent?.trim()).toBe('Verschickt');
    expect(knoepfe()).toEqual([]);
  });

  it('nennt im Postausgang, was schiefging', async () => {
    await TestBed.inject(Router).navigateByUrl('/versand');
    const eintrag = { ...karte, anhaenge: 1 };
    await beantworte('/api/versand', [
      { ...eintrag, fehler: { schluessel: 'versand.fehler.empfaenger', werte: {} } },
      { ...eintrag, id: 'k2', zustand: 'GESENDET' },
    ]);
    expect(
      [...seite().querySelectorAll('.zustand')].map((e) => [
        e.textContent,
        e.classList.contains('auffaellig'),
      ]),
    ).toEqual([
      ['Nicht verschickt', true],
      ['Verschickt', false],
    ]);
  });
});
