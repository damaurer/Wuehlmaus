import { provideHttpClient, withInterceptors } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { TitleStrategy, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { SwUpdate } from '@angular/service-worker';
import { Subject } from 'rxjs';
import { PROBESPRACHEN } from '../sprachen/probesprachen';
import { DEUTSCH } from '../sprachen/sprachen';
import { sitzungBeobachten } from './anmeldung/anmeldung';
import { App } from './app';
import { routes } from './app.routes';
import { OffeneVorschlaege } from './eingang/offene-vorschlaege';
import { heimnetzBeobachten } from './rahmen/heimnetz';
import { Seitentitel } from './rahmen/seitentitel';
import { Texte } from './sprache/texte';

describe('App', () => {
  const offeneVorschlaege = signal(0);
  const versionen = new Subject<{ type: string }>();

  const erika = {
    id: '1',
    name: 'Erika',
    anmeldename: 'erika',
    rolle: 'VERWALTER',
    passwortVorlaeufig: false,
  };

  async function starte(stand: object = { eingerichtet: true, person: erika }, status = 200) {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withInterceptors([heimnetzBeobachten, sitzungBeobachten])),
        provideHttpClientTesting(),
        provideRouter(routes),
        { provide: TitleStrategy, useClass: Seitentitel },
        { provide: OffeneVorschlaege, useValue: { anzahl: offeneVorschlaege } },
        {
          provide: SwUpdate,
          useValue: { versionUpdates: versionen, unrecoverable: new Subject() },
        },
      ],
    });
    const ansicht = TestBed.createComponent(App);
    document.body.append(ansicht.nativeElement);
    ansicht.detectChanges();
    const http = TestBed.inject(HttpTestingController);
    http.expectOne('/api/anmeldung').flush(stand, { status, statusText: String(status) });
    await new Promise((weiter) => setTimeout(weiter));
    await ansicht.whenStable();
    return { ansicht, seite: ansicht.nativeElement as HTMLElement, http };
  }

  function fuelleAus(seite: HTMLElement, werte: Record<string, string>) {
    for (const [feld, wert] of Object.entries(werte)) {
      seite.querySelector<HTMLInputElement>(`input[name=${feld}]`)!.value = wert;
    }
    seite.querySelector<HTMLButtonElement>('button[type=submit]')?.click();
  }

  function knopf(seite: HTMLElement, text: string) {
    return [...seite.querySelectorAll('button')].find((k) => k.textContent?.trim() === text);
  }

  it('zeigt im Menü nur Bereiche mit Inhalt', async () => {
    const { ansicht, seite } = await starte();
    const namen = (form: string) =>
      [...seite.querySelectorAll(`app-navigation.${form} a`)].map((a) => a.textContent?.trim());

    expect(namen('liste')).toEqual(['Assistent', 'Dokumente', 'Eingang', 'Einstellungen']);
    expect(namen('leiste')).toEqual(['Assistent', 'Dokumente', 'Eingang']);

    const eingang = () => seite.querySelector('app-navigation.leiste a[href="/eingang"]')!;
    expect(eingang().getAttribute('aria-label')).toBeNull();
    offeneVorschlaege.set(120);
    await ansicht.whenStable();
    expect(eingang().querySelector('.zaehler')?.textContent).toBe('99+');
    expect(eingang().getAttribute('aria-label')).toBe('Eingang, 120 offene Vorschläge');
    offeneVorschlaege.set(0);
  });

  it('zeigt ohne Anmeldung weder Menü noch Ansicht', async () => {
    const { ansicht, seite, http } = await starte({ eingerichtet: true });
    expect(seite.querySelector('h1')?.textContent).toBe('Anmelden');
    expect(seite.querySelector('nav, router-outlet')).toBeNull();

    fuelleAus(seite, { anmeldename: 'erika', passwort: 'falsch' });
    const versuch = http.expectOne({ method: 'POST', url: '/api/anmeldung' });
    expect(versuch.request.body).toEqual({ anmeldename: 'erika', passwort: 'falsch' });
    versuch.flush(
      { text: { schluessel: 'konto.fehler.anmeldungFalsch', werte: {} } },
      { status: 400, statusText: 'Bad Request' },
    );
    await ansicht.whenStable();
    expect(seite.querySelector('[role=alert]')?.textContent?.trim()).toBe(
      'Anmeldename oder Passwort stimmt nicht.',
    );

    fuelleAus(seite, { passwort: 'richtig' });
    http.expectOne({ method: 'POST', url: '/api/anmeldung' }).flush(null);
    await vi.waitFor(() =>
      http
        .expectOne({ method: 'GET', url: '/api/anmeldung' })
        .flush({ eingerichtet: true, person: erika }),
    );
    await vi.waitFor(async () => {
      await ansicht.whenStable();
      expect(seite.querySelector('nav')).not.toBeNull();
    });
  });

  it('merkt sich die Sprache von vor der Anmeldung im Konto', async () => {
    const { ansicht, seite, http } = await starte({ eingerichtet: true });
    const texte = TestBed.inject(Texte);
    texte.angebot.set([DEUTSCH, ...PROBESPRACHEN]);
    await ansicht.whenStable();
    const wahl = seite.querySelector('select')!;
    expect([...wahl.options].map((o) => o.lang)).toEqual(['de', 'en-XA', 'ar-XB']);
    expect(seite.querySelector('app-ki-hinweis')?.textContent).toBe('');

    wahl.value = 'ar-XB';
    wahl.dispatchEvent(new Event('change'));
    await vi.waitFor(async () => {
      await ansicht.whenStable();
      expect(document.documentElement.dir).toBe('rtl');
    });
    expect(seite.querySelector('app-ki-hinweis')?.textContent).toBe(texte.t('sprache.kiHinweis'));

    fuelleAus(seite, { anmeldename: 'erika', passwort: 'richtig' });
    http.expectOne({ method: 'POST', url: '/api/anmeldung' }).flush(null);
    await vi.waitFor(() =>
      http
        .expectOne({ method: 'GET', url: '/api/anmeldung' })
        .flush({ eingerichtet: true, person: erika }),
    );
    const anfrage = await vi.waitFor(() => http.expectOne('/api/ich/sprache'));
    expect(anfrage.request.body).toEqual({ sprache: 'ar-XB' });
    anfrage.flush(null);
    await vi.waitFor(async () => {
      await ansicht.whenStable();
      expect(seite.querySelector('nav')).not.toBeNull();
    });
    expect(texte.sprache().code).toBe('ar-XB');
    await texte.wechsle('de');
  });

  it('nimmt die Sprache des Kontos', async () => {
    vi.spyOn(navigator, 'languages', 'get').mockReturnValue(['ar-XB']);
    await starte({ eingerichtet: true, person: { ...erika, sprache: 'en-XA' } });
    vi.restoreAllMocks();
    await vi.waitFor(() => expect(document.documentElement.lang).toBe('en-XA'));
    await TestBed.inject(Texte).wechsle('de');
  });

  it('legt beim ersten Start das erste Konto an', async () => {
    const { seite, http } = await starte({ eingerichtet: false });
    expect(seite.querySelector('h1')?.textContent).toBe('Erstes Konto anlegen');

    fuelleAus(seite, { name: 'Erika', anmeldename: 'erika', passwort: 'ganz langes Passwort' });
    expect(http.expectOne('/api/anmeldung/ersteinrichtung').request.body).toEqual({
      name: 'Erika',
      anmeldename: 'erika',
      passwort: 'ganz langes Passwort',
    });
  });

  it('sagt nach dem Zurücksetzen, wer es war, und verlangt ein eigenes Passwort', async () => {
    const { seite } = await starte({
      eingerichtet: true,
      person: {
        ...erika,
        passwortVorlaeufig: true,
        passwortZurueckgesetzt: { am: '2026-01-02T10:00:00Z', von: 'Max' },
      },
    });
    expect(seite.querySelector('h1')?.textContent).toBe('Eigenes Passwort festlegen');
    expect(seite.textContent).toContain('Max hat dein Passwort am 2. Januar 2026');
    expect(seite.querySelector('nav')).toBeNull();
  });

  it('zeigt wieder die Anmeldung, sobald die Sitzung beendet ist', async () => {
    const { ansicht, seite, http } = await starte();
    http.expectOne('/api/zustand').flush({}, { status: 401, statusText: 'Unauthorized' });
    await ansicht.whenStable();
    expect(seite.querySelector('h1')?.textContent).toBe('Anmelden');
    expect(seite.querySelector('nav')).toBeNull();
  });

  it('wartet, solange das Backend noch startet', async () => {
    const { seite, http } = await starte({}, 502);
    expect(seite.querySelector('h1')?.textContent).toBe('Die Wühlmaus ist noch nicht bereit');
    knopf(seite, 'Erneut versuchen')?.click();
    http.expectOne('/api/anmeldung');
  });

  it('sagt ohne Heimnetz Bescheid, bis die Verbindung zurück ist', async () => {
    const { ansicht, seite, http } = await starte();
    http.expectOne('/api/zustand').error(new ProgressEvent('error'));
    await ansicht.whenStable();
    expect(seite.textContent).toContain('Keine Verbindung zur Wühlmaus.');

    knopf(seite, 'Erneut versuchen')?.click();
    http.expectOne('/api/zustand').flush({ bereit: true, hinweise: [] });
    await ansicht.whenStable();
    expect(seite.textContent).not.toContain('Keine Verbindung zur Wühlmaus.');
  });

  it('hält eine Fehlerantwort nicht für ein fehlendes Heimnetz', async () => {
    const { ansicht, seite, http } = await starte();
    const anfrage = http.expectOne('/api/zustand');
    expect(anfrage.request.headers.has('ngsw-bypass')).toBe(true);
    anfrage.flush('', { status: 502, statusText: 'Bad Gateway' });
    await ansicht.whenStable();
    expect(seite.textContent).not.toContain('Keine Verbindung zur Wühlmaus.');
  });

  it('bietet eine neue Version an', async () => {
    const { ansicht, seite } = await starte();
    expect(knopf(seite, 'Neu laden')).toBeUndefined();
    versionen.next({ type: 'VERSION_READY' });
    await ansicht.whenStable();
    expect(knopf(seite, 'Neu laden')).toBeDefined();
  });

  it('gibt jeder Ansicht einen Titel und fängt unbekannte Adressen ab', async () => {
    await starte();
    const harness = await RouterTestingHarness.create('/');
    expect(document.title).toBe('Assistent – Wühlmaus');

    await harness.navigateByUrl('/gibt-es-nicht');
    expect(document.title).toBe('Seite nicht gefunden – Wühlmaus');
  });
});
