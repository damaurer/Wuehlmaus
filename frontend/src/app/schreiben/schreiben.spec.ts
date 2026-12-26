import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { Schreiben } from './schreiben';

const ADRESSE = '/api/dokumente/7/schreiben/KUENDIGUNG';
const text = (schluessel: string, werte: object = {}) => ({ schluessel, werte });
const ausDokument = {
  art: 'DOKUMENT',
  text: text('schreiben.herkunft.dokument', { titel: 'Stromvertrag', seite: 2 }),
  stelle: { dokument: 7, seite: 2, anfang: 10, ende: 40 },
};
const ausVorlage = { art: 'VORLAGE', text: text('schreiben.herkunft.vorlage') };
const angabe = (feld: string, form: string, mehr: object = {}) => ({
  feld,
  form,
  geaendert: false,
  ...mehr,
});
const entwurf = {
  art: 'KUENDIGUNG',
  dokument: { nummer: 7, titel: 'Stromvertrag' },
  worum: 'Strom',
  angaben: [
    angabe('NAME', 'ZEILE', {
      wert: 'Erika Beispiel',
      herkunft: { art: 'KONTO', text: text('schreiben.herkunft.konto') },
    }),
    angabe('ANSCHRIFT', 'ABSATZ', {
      wert: 'Ahornweg 7\n12345 Musterstadt',
      herkunft: { art: 'ANGABEN', text: text('schreiben.herkunft.angaben') },
    }),
    angabe('EMPFAENGER', 'ABSATZ', { wert: 'Stadtwerke', herkunft: ausDokument }),
    angabe('KUNDENNUMMER', 'ZEILE'),
    angabe('TERMIN', 'TAG', {
      wert: '28.02.2027',
      herkunft: {
        art: 'VERTRAG',
        text: text('schreiben.herkunft.vertrag'),
        stelle: { dokument: 7, seite: 0, anfang: 0, ende: 0 },
      },
    }),
    angabe('BETREFF', 'ZEILE', {
      wert: 'Schluss damit',
      herkunft: { art: 'SELBST', text: text('schreiben.herkunft.selbst') },
      geaendert: true,
      vorschlag: 'Kündigung Strom',
      vorschlagsherkunft: ausVorlage,
    }),
    angabe('TEXT', 'ABSATZ', { wert: 'Hiermit kündige ich.', herkunft: ausVorlage }),
    angabe('UNTERSCHRIFT', 'JA_ODER_NEIN'),
  ],
  fehlt: [],
  hinweise: [text('schreiben.hinweis.ankommen', { tag: '31.01.2027', tage: 36 })],
  unterschrift: 'BEREIT',
  unterschreiben: true,
  seiten: 1,
  stand: 'a1',
  abgelegte: [],
};

describe('Schreiben', () => {
  let http: HttpTestingController;
  let geruest: RouterTestingHarness;
  const element = () => geruest.routeNativeElement!;
  const inhalt = (wo: Element = element()) => wo.textContent!.replace(/\s+/g, ' ');
  const eines = (feld: string) =>
    element().querySelector(`#brieffeld-${feld}`)!.closest<HTMLElement>('app-brieffeld')!;
  const knopf = (wo: ParentNode, name: string) =>
    [...wo.querySelectorAll<HTMLElement>('button, a[app-knopf]')].find(
      (e) => e.textContent?.trim() === name,
    )!;

  const beruhige = async () => {
    await new Promise((weiter) => setTimeout(weiter));
    geruest.detectChanges();
  };

  async function beantworte(antwort: object) {
    const anfrage = await vi.waitFor(() => {
      geruest.detectChanges();
      return http.expectOne({ method: 'GET', url: ADRESSE });
    });
    anfrage.flush(structuredClone(antwort));
    await beruhige();
  }

  async function oeffne(anders: object = {}) {
    await geruest.navigateByUrl('/dokumente/7/schreiben/kuendigung', Schreiben);
    await beantworte({ ...entwurf, ...anders });
  }

  async function erwarte(method: string, url: string, body: object | null = null) {
    const anfrage = await vi.waitFor(() => http.expectOne({ method, url }));
    expect(anfrage.request.body ?? null).toEqual(body);
    anfrage.flush(null);
    await beruhige();
    await beantworte(entwurf);
  }

  beforeEach(async () => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([{ path: 'dokumente/:nummer/schreiben/:art', component: Schreiben }]),
      ],
    });
    http = TestBed.inject(HttpTestingController);
    geruest = await RouterTestingHarness.create();
  });

  afterEach(() => http.verify());

  it('sagt zu jeder Angabe, woher sie kommt', async () => {
    await oeffne();
    const weg = (feld: string) => eines(feld).querySelector('a')?.getAttribute('href');
    expect(element().querySelector('h1')?.textContent).toBe('Kündigung: Strom');
    expect(inhalt()).toContain('muss bis 31.01.2027 ankommen');
    expect(inhalt(eines('NAME'))).toContain('Name deines Kontos');
    expect(weg('ANSCHRIFT')).toBe('/einstellungen/angaben');
    expect(weg('EMPFAENGER')).toBe('/dokumente/7?seite=2&stelle=10-40');
    expect(weg('TERMIN')).toBe('/ueberblick/vertraege/7');
    expect(inhalt(eines('TEXT'))).toContain('Vorlage der Wühlmaus');
    expect(inhalt(eines('KUNDENNUMMER'))).toContain('Steht nicht im Schreiben');
    for (const { feld, wert } of entwurf.angaben as { feld: string; wert?: string }[]) {
      if (wert) {
        expect(eines(feld).querySelector('a, .neben:not([id]):not(.meldung)')).not.toBeNull();
      }
    }
    expect(element().querySelector('app-formular-seitenbild img')?.getAttribute('src')).toBe(
      `${ADRESSE}/seiten/1/bild?ngsw-bypass&stand=a1`,
    );
  });

  it('ändert einen Tag, wie er im Brief steht, und lädt den Entwurf neu', async () => {
    await oeffne();
    knopf(eines('TERMIN'), 'Ändern').click();
    geruest.detectChanges();
    const feld = eines('TERMIN').querySelector<HTMLInputElement>('input[type=date]')!;
    expect(feld.value).toBe('2027-02-28');
    feld.value = '2027-03-31';
    eines('TERMIN').querySelector('form')!.dispatchEvent(new Event('submit'));
    await erwarte('PUT', `${ADRESSE}/felder/TERMIN`, { wert: '31.03.2027' });
    expect(inhalt(eines('TERMIN'))).toContain('Vertragsende ist geändert.');
  });

  it('setzt den Vorschlag wieder ein', async () => {
    await oeffne();
    expect(inhalt(eines('BETREFF'))).toContain('Vorschlag der Wühlmaus: Kündigung Strom');
    knopf(eines('BETREFF'), 'Vorschlag wieder einsetzen').click();
    await erwarte('PUT', `${ADRESSE}/felder/BETREFF`, { wert: undefined });
  });

  it('bietet eine Angabe an, die noch nicht im Schreiben steht', async () => {
    const vorschlag = { vorschlag: 'DE02 1203', vorschlagsherkunft: ausDokument };
    await oeffne({ angaben: [angabe('NEUE_IBAN', 'IBAN', vorschlag)] });
    expect(eines('NEUE_IBAN').querySelector('a')?.getAttribute('href')).toContain('/dokumente/7');
    knopf(eines('NEUE_IBAN'), 'Einsetzen').click();
    await erwarte('PUT', `${ADRESSE}/felder/NEUE_IBAN`, { wert: 'DE02 1203' });
  });

  it('unterschreibt nur auf Wunsch', async () => {
    await oeffne();
    knopf(eines('UNTERSCHRIFT'), 'Meine Unterschrift einsetzen').click();
    await erwarte('PUT', `${ADRESSE}/felder/UNTERSCHRIFT`, { wert: 'x' });
  });

  it('lässt erst drucken und verschicken, wenn nichts mehr fehlt', async () => {
    await oeffne({ fehlt: ['EMPFAENGER', 'NEUE_ANSCHRIFT'] });
    expect(inhalt()).toContain('fehlt noch: Empfänger und neue Anschrift oder neue IBAN.');
    expect(inhalt(eines('EMPFAENGER'))).toContain('Fehlt noch');
    expect(element().querySelector('a[download]')).toBeNull();
    expect(knopf(element(), 'Drucken')).toBeUndefined();
    expect(knopf(element(), 'E-Mail vorbereiten')).toBeUndefined();
  });

  it('nennt die verlangte Form mit dem Satz aus dem Dokument', async () => {
    await oeffne({
      form: {
        vorgabe: 'SCHRIFTFORM',
        satz: 'Die Kündigung bedarf der Schriftform.',
        titel: 'Stromvertrag',
        stelle: { dokument: 7, seite: 3, anfang: 5, ende: 42 },
        text: text('schreiben.form.schriftform'),
      },
    });
    const form = element().querySelector('.vorweg section')!;
    expect(inhalt(form)).toContain('Brief mit echter Unterschrift');
    expect(form.querySelector('blockquote')?.textContent?.trim()).toBe(
      'Die Kündigung bedarf der Schriftform.',
    );
    expect(form.querySelector('a')?.getAttribute('href')).toBe('/dokumente/7?seite=3&stelle=5-42');
    expect(knopf(element().querySelector('.fertig')!, 'Drucken').className).toContain('haupt');
  });

  it('druckt, legt ab und führt zur E-Mail', async () => {
    const drucken = vi.spyOn(window, 'print').mockImplementation(() => undefined);
    await oeffne();
    expect(knopf(element(), 'E-Mail vorbereiten').getAttribute('href')).toBe(
      '/versand/schreiben?dokument=7&art=kuendigung',
    );
    knopf(element(), 'Drucken').click();
    geruest.detectChanges();
    const seite = element().querySelector('.druck img')!;
    expect(seite.getAttribute('src')).toBe(`${ADRESSE}/seiten/1/bild?ngsw-bypass&druck=true`);
    seite.dispatchEvent(new Event('load'));
    expect(drucken).toHaveBeenCalledOnce();
    window.dispatchEvent(new Event('afterprint'));
    drucken.mockRestore();
    knopf(element(), 'Zum Dokument legen').click();
    await erwarte('POST', `${ADRESSE}/ablage`);
    expect(inhalt()).toContain('Das Schreiben liegt jetzt beim Dokument.');
  });

  it('ändert nichts mehr, solange eine E-Mail wartet', async () => {
    await oeffne({ email: 'k1' });
    expect(element().querySelector('app-brieffeld')).toBeNull();
    expect(knopf(element(), 'E-Mail prüfen und senden').getAttribute('href')).toBe('/versand/k1');
    knopf(element(), 'E-Mail verwerfen und weiter ändern').click();
    await erwarte('DELETE', '/api/versand/k1');
    expect(inhalt()).toContain('Du kannst das Schreiben wieder ändern.');
  });

  it('kennt nur drei Arten', async () => {
    await geruest.navigateByUrl('/dokumente/7/schreiben/mahnung', Schreiben);
    expect(inhalt()).toContain('gibt es nicht');
  });
});
